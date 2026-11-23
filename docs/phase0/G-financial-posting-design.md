# G. Financial Posting Design

## 1. Rules (non-negotiable invariants)

| # | Invariant |
|---|---|
| P1 | Every posted journal has Σdebit = Σcredit in functional currency, **and in total for each fund** (fund is a balancing dimension; CL-011 may extend this to branch for reciprocal accounting). |
| P2 | Posted journals and lines are never updated or deleted. Corrections are reversals or adjustments, linked to the original. |
| P3 | Posting happens only into a period that is open for the posting module and date. |
| P4 | Every GL movement traces to a source document (`posting_link`) and an authorized approval. |
| P5 | The same business event can post at most once (idempotency). |
| P6 | Subledger control-account balances equal the sum of their subledgers at all times. |
| P7 | GL balances (`gl_balance`) equal the sum of posted lines. They are maintained transactionally and verified by a scheduled checker. |

## 2. Journal lifecycle

```mermaid
stateDiagram-v2
  [*] --> Draft
  Draft --> Validated: validate()
  Validated --> Draft: edit
  Validated --> Submitted: submit()
  Submitted --> PendingApproval: workflow started
  PendingApproval --> ReturnedForCorrection: return
  ReturnedForCorrection --> Draft
  PendingApproval --> Rejected: reject
  PendingApproval --> Approved: final approval
  Approved --> Posted: post() [period open, revalidated]
  Approved --> Failed: post error (e.g. period closed)
  Failed --> Approved: retry after fix
  Draft --> Cancelled
  Validated --> Cancelled
  Posted --> Reversed: reversal journal posted
  Rejected --> [*]
  Cancelled --> [*]
  Reversed --> [*]
```

- System-generated journals follow a **journal approval policy configured per source event type** (versioned config, G §7):
  - **INHERIT:** the journal is created at `Approved` and posted in the same transaction as the source document's final approval. The source workflow is the control (P4). Default for events whose source document already carries the TOR-required approval, e.g. an approved DV, a finalized receipt or an approved allocation run.
  - **REQUIRE_APPROVAL:** the journal is created at `Pending Approval` and posted when its own workflow approves it. **Required by the TOR** for the stale-check JEV (TOR 15.8: *"subject to approval before posting"*) and for matched AP clearing entries (TOR 13.3: *"subject to approval by the Department Manager before being posted"*). Other events are set per CL-012.
  - The policy itself is changed only through maker-checker (SOD-06).
- `Pending Reconciliation` is used by bank and remittance documents, not journals.

## 3. Posting algorithm

```
PostingService.post(PostingRequest req):          // one DB transaction
  1. idempotency: INSERT idempotency_key(scope=req.sourceType, key=req.idempotencyKey)
       → on unique violation: return the existing journal id (no second posting)
  2. lock period row: SELECT … FROM accounting_period WITH (UPDLOCK, ROWLOCK)
       → reject if closed for module/date (P3)
  3. validate lines:
       accounts active, postable (leaf) and valid on posting_date in the effective COA version
       required dimensions per account rule; dimension values effective on date
       currency + rate (rate source/date per policy); functional amounts = round(txn × rate)
       Σdebit = Σcredit overall and per fund (P1). Rounding differences are never
       absorbed silently; FX rounding goes to a configured rounding account within a
       configured tolerance, else reject
       subledger refs present for control accounts
  4. allocate journal number (NumberingApi, same transaction, see §7)
  5. insert journal_header (status POSTED) + journal_line rows
  6. upsert gl_balance rows (account, fund, org_unit, period, currency) with UPDLOCK
  7. insert posting_link(source_type, source_id, event, journal_id)  [unique]
  8. insert subledger_entry rows for control-account lines
  9. audit_event + outbox event JournalPosted
  COMMIT  (any failure rolls back all of the above, including the number; see §7)
```

- Validation is pure domain code (unit-testable). Steps 2–9 are in the application service.
- The posting transaction runs at `READ COMMITTED` with `READ_COMMITTED_SNAPSHOT ON` for readers, plus explicit `UPDLOCK` on the period and balance rows. This serializes concurrent posts to the same balance bucket without table-level locks. To be load-tested (RK-T04).
- **Belt and braces:** a scheduled `LedgerIntegrityJob` recomputes (a) journal balance, (b) per-fund balance, (c) `gl_balance` vs Σlines, (d) control account vs subledger. Any mismatch is a **critical alert**. It is never auto-corrected.

## 4. Real-time subledger posting

Subledgers call `PostingApi.post()` **synchronously inside their own transaction** when the business event happens (DV approved, receipt finalized, check voided, IAR accepted, allocation run approved). Effect: the document state and the GL entry commit together or not at all. There is no "posted in AP but missing in GL" window, which satisfies "real-time approved posting" (MP §5.3).

Posting rules (which accounts each event debits and credits) are **configurable account-determination rules**, versioned and effective-dated, keyed by event type, fund, document subtype, item/asset class and tax code. They are approved under SOD-06. No account codes appear in Java code.

## 5. Subledger-to-GL reconciliation

| Subledger | Control account(s) | Reconciliation |
|---|---|---|
| AP (by supplier, fund) | AP trade, AP clearing, withholding payable | Σ open AP items per fund = control balance |
| AR agents/customers | Receivable from agents, other receivables | Σ open receivables = control |
| Employee advances | Advances to officers/employees | Σ unliquidated = control |
| Inventory | Inventory accounts by category | Σ (qty × cost layers) = control (MP §11.1) |
| PPE / semi-expendable | Asset cost, accumulated depreciation | Asset register Σcost/Σaccum = control |
| Cash in bank | Per bank account | Bank recon: book vs statement |
| Budget | (memorandum, not GL) | Budget ledger stages vs obligations/actuals |
| Reciprocal (HO ↔ branch) | Due to/from | Pairwise net = 0 before consolidation |

- Control accounts are flagged `control_account = 1` and **reject manual journal lines** unless a role with the `acct:control_account:manual_adjust` permission posts them with a subledger reference.
- The reconciliation reports in each module run on demand and in the period-close checklist. **Period hard close is blocked** while any reconciliation shows an unexplained difference (configurable as a warning or a block; CL-012).

**Imports:** a financial import batch (sales, remittances, journal upload) commits **all-or-nothing**, producing one posting batch with an idempotency key `import:<type>:<batch_public_id>` (PROP; MP §18 forbids undocumented partial posting). Very large batches are split upstream into separately approved control-totalled sub-batches. They are not partially committed.

## 6. Budget control model

The budget ledger is memorandum and separate from the GL. It records stage transfers so nothing is double-counted:

```
Approved budget ── PR approved ──▶ Pre-commitment ── PO/NOA ──▶ Commitment (obligation)
     ── IAR/AP invoice ──▶ Actual (accrual) ── DV paid ──▶ Disbursed
```

Each stage movement **moves** the amount out of the previous stage and into the next (a release plus an add, recorded atomically), so each peso sits in exactly one stage at a time. Cancellations reverse the movement. Available = Budget − (pre-commitment + commitment + actual + disbursed). Because amounts move rather than copy, nothing is counted twice. Differences between a PO and its invoice amount are released or added explicitly at the stage transfer. Control modes follow TOR 21.4:
- **Hard:** when available < requested, the transaction **cannot proceed unless an override approval is granted**. The system routes a budget-override task to the configured override approver (role and amount band per CL-029; never the preparer, SOD-01). The transaction stays blocked until that approval, and the approver, reason and amounts are recorded and appear on a budget-override report.
- **Soft:** the system shows a warning and the transaction may proceed with an override. The user's acknowledgement and reason are recorded.

This override exists only for budget control. **Check issuance has no override** of any kind (TOR 15.13). Stage definitions are mapped to PCSO/COA terminology in CL-029.

## 7. Configuration and numbering

**Effective-dated configuration.** `config_version(key, scope, value, effective_from, effective_to, status, maker, approver)`. Status flow: DRAFT → PENDING_APPROVAL → APPROVED (effective at `effective_from`) → SUPERSEDED. Every calculation records **which config version it used** (e.g., `allocation_result.policy_version_id`, `withholding_calc.tax_rule_version_id`), so history is reproducible and never silently changes.

**Document numbering.** `number_series(code, scope_key, format_pattern, next_value, reset_policy)` is configured per PCSO format (CL-019).

- Allocation uses `UPDATE number_series SET next_value = next_value + 1 OUTPUT inserted… WITH (UPDLOCK)` inside the document's transaction. **SQL Server `SEQUENCE` objects are not used for official numbers** because cached sequences can skip values.
- If the business transaction rolls back, the number allocation rolls back too, so no gap appears.
- After commit, a number is never reused. Cancelled or voided documents keep their number with status and reason (`number_allocation.status = VOID`).
- **E-invoice / e-acknowledgment receipt series are gap-free by TOR 26.3.3.3**, and other series may be too (CL-022). Gap-free series are allocated **as late as possible**, at final approval or issuance, to keep failure windows small. Gaps can still arise from post-commit failures (e.g., a printer jam) and are preserved as voids. A **sequence-continuity report** lists all numbers, voids and reasons for auditors.
- Numbering throughput: per-series row locks serialize allocation within a series only. Measured in load tests.

## 8. Reversals

- `reverse(journalId, reversalDate, reason)` creates a new journal with lines negated by swapping Dr and Cr (not negative amounts). It sets `reversal_of_id` on the new journal and `reversed_by_id` on the original (the only permitted update to a posted row, via a guarded procedure).
- Reversal date defaults to the original posting date if that period is open, otherwise the first open period. Configurable per policy.
- Reversals need approval unless system-triggered by an approved source event (DV cancellation, check void). In that case the source event's approval is the control.
- **Automatic accrual reversals**: journals marked `auto_reverse_on = <date>` generate scheduled reversals, posted by a job on that date after confirming the period is open. Failures are surfaced, never skipped.

## 9. Financial periods

- `fiscal_year` → `accounting_period` rows with `period_type` (REGULAR / ADJUSTMENT / CLOSING), `sequence`, `start_date`, `end_date` (adjustment periods may share the date range of the last regular month) and a status **per module group** (e.g., AP closed while GL is still open). Supports ≥15 periods. Exact structure: CL-012.
- Status: `FUTURE → OPEN → SOFT_CLOSED → HARD_CLOSED`, with `REOPENED` as a recorded transition back to OPEN.
  - **Soft close**: subledger posting is blocked, while users with `acct:period:post_soft_closed` (adjustments) can still post.
  - **Hard close**: nobody can post. Reopening needs a request, approval by the Controller (SOD-06 style) and a reason, is audited, and appears on the restatement history report.
- **Close checklist**: configurable tasks (subledger reconciliations, unposted documents = 0, accrual run, depreciation run, FX revaluation, allocation run, intercompany/reciprocal match), each with an owner, evidence attachment and sign-off. Hard close is blocked until mandatory tasks are complete.
- **Year-end**: closing entries to retained earnings / fund balance per account-determination rules, posted to the CLOSING period. Opening balances for the new year are derived, not posted as journals (PROP; COA practice to confirm in CL-012).

## 10. Idempotency (API and integrations)

- Every API that creates a financial effect accepts an `Idempotency-Key` header (required for integrations, optional for UI, which generates one per form submission).
- `idempotency_key(scope, key, request_hash, response_ref, created_at)`. A retry with the same key and hash returns the original result. The same key with a different hash returns `409 Conflict` (Problem Details).
- Imports: file hash + business duplicate key + batch idempotency key.
- Outbound integrations (BIR, Positive Pay, gateways) use a deterministic message id per business document and attempt, so partners can deduplicate.

## 11. Multi-currency

- Functional currency PHP (CL-013). Transaction currency and rate on each line; functional amounts stored.
- Rate source and type (spot, BSP reference, bank buying/selling) configured. The rate used is stored on the line.
- Period-end revaluation of monetary foreign-currency balances is a system journal with auto-reversal if the policy says so (CL-013).
