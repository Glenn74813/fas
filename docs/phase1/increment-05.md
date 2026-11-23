# Phase 3 · Increment 5: Cash, payables and checks

**Date:** 2026-10-22 · **Scope:** I §1 Phase 3, first half: account-determination rules, cash management (bank accounts, orders of payment, receipts, deposits, fund transfers), disbursement vouchers, check disbursement. Also: missing create/edit/cancel actions across the UI, and the local demo portal.
**Status:** built and tested on SQL Server 2025 (§2). Not yet built from Phase 3: bank reconciliation, AR/agents, revenue allocation, petty cash, requests for payment from purchase orders (needs procurement), batch check printing. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Posting rules (accounting) | **Account-determination rules** (G §4): which account an event's line goes to, keyed by event type, account role, fund and subtype, effective-dated and approved by someone else (`ACCT_POSTING_RULE`). The most specific rule wins (fund + subtype, then fund, then subtype, then any). A missing rule refuses the document with a message naming the rule. No account code is written in application code. **Control accounts** now refuse manual journal lines unless the preparer holds `acct:control_account:manual_adjust` (G §5). | G §4–5 |
| Cash management (new module, schema `cash`) | **Bank accounts** with fund, owning office and their own cash-in-bank GL account; opened and closed only after approval (`CASH_BANK_ACCOUNT`); one record per bank + account number; numbers masked. **Orders of payment** (pre-numbered, payor name/address/TIN, several charges by nature of collection). **Receipts** by a cashier who is not the issuer (SOD-03), cash/check/both, equal to the order: posts Dr undeposited collections / Cr each nature's revenue account. **Receipt cancellation** with approval before deposit: number voided, journal reversed, order reopened. **Deposits** of undeposited receipts to a bank account of the same fund (deposit slip number, cash/check totals): Dr bank / Cr undeposited. **Register** of collections and deposits with totals per fund and payment method. **Fund transfers** between bank accounts after approval; between funds, each fund still balances through TRANSFER_OUT / TRANSFER_IN rules. | TOR 10.1.15, 10.2.1–10.2.9 · MP-6.1-01…09 |
| Accounts payable (new module, schema `ap`) | **Disbursement vouchers**: payee from the supplier master (must be active), office and fund, several billings (invoice no., date, amount) that must equal the charges. On submission: number from the per-fund series (`DISBURSEMENT_VOUCHER`, scope FUND), **withholding computed** from the approved `ap.withholding-taxes` table and the supplier's tax category (rate, base and rounding all from the table), budget checked (soft excess needs a reason). On approval (`AP_DV`): budget to actual, then Dr charges / Cr each tax withheld / Cr AP control with the supplier as subledger reference. Return sends it back to draft; rejection voids its number. **Cancellation** of an approved, unpaid voucher with approval (`AP_DV_CANCEL`): entries reversed, budget released, number voided. **Reports**: AP aging (buckets as parameters), supplier subsidiary ledger, taxes withheld per code for a period. | TOR 11.2, 11.3, 13.6–13.12, 13.17, 14.1 · MP-7-01, MP-7.2-08…15, MP-7.3-01/02 |
| Check management (new module, schema `chk`) | **Booklets** per bank account, numbers taken in order and never reused. **Preparation** for an approved voucher: same-fund bank account, one live check per voucher, serialized per bank account, and a **hard stop when the book balance does not cover the check, with no override** (TOR 15.13). Posts Dr AP control / Cr bank. **Signatures**: countersignature and principal signature by two different people, neither the preparer (database check and SOD-04 role conflicts); the check is **available** once both have signed (TOR 15.17). **Release** to a named recipient marks the voucher paid and moves its budget to disbursed. **Cancellation** before release and **stale tagging** (after `checks.stale-after-days`) only with approval, each posting its entry (TOR 15.8, 15.10). **Cash position** per bank account. **Positive Pay** file as a generic CSV until bank formats are known (CL-062). | TOR 10.1.6, 15.2–15.18 · MP-6.2-01/02/05/06/07/08/11/12 |
| UI: missing actions | Users: **add user**, **roles** per user with **revoke**. Recurring journals: **edit** (owner; future runs only). New pages: **Posting rules** (new, change), **Cash management** (orders, cashier, deposits and register, bank accounts, transfers), **Accounts payable** (vouchers with editor, preview of taxes and budget, submit, cancel, print; aging; supplier ledger), **Checks** (register with per-role actions, vouchers to prepare, cash position, booklets, Positive Pay file). Approvals link to every new document type. | MP §21 |
| Local demo portal | `localportal.LocalPortal` in the **test sources** (never in the production jar): SQL Server in Docker, synthetic demo data (users in every role, chart, rules, tax table, budget, supplier, bank accounts, booklet), and a "choose a demo user" sign-in instead of Entra ID. `.claude/launch.json`: backend on :8181, frontend on :5181. | — |
| Test infrastructure | `WatchedSqlServer`: SQL Server sometimes crashes or stalls at startup on this host (RK-T08) and Testcontainers' own retry could hang on the dead container. The test suite and the portal now stop waiting when the container dies and retry with a fresh one. | RK-T08 |

**Not seeded (PCSO must approve before use):** posting rules, the withholding tax table, the stale-check period, the order-of-payment / receipt / deposit-slip / voucher number series and formats, bank accounts, booklets.

## 2. Test evidence (run on 2026-10-22, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: WithholdingTaxesTest, 4) | 95 | pass |
| SQL Server ITs from increments 1–4 | 82 | pass |
| **CashIT** (new): bank account approval; order → receipt (issuer can't collect; short payment refused) → deposit with GL effects; deposited receipt can't be re-deposited or cancelled; cancelled receipt voided, reversed, order reopened and paid again; deposit only to same-fund account; duplicate bank account number refused; transfer between funds balances each fund | 5 | pass |
| **PayablesAndChecksIT** (new): voucher with computed withholding, GL and budget effects → check → preparer can't sign, one person can't sign twice, unsigned check can't be released → release pays the voucher and moves budget to disbursed; one check per voucher; **hard stop** with no number consumed; voucher cancellation reverses and releases budget; check cancellation reverses and the next check takes the next number; stale check posts only after approval | 5 | pass |
| **Total** | **187** | **pass** |

Found while building: registering a bank account number that already existed failed with a database error instead of a message (fixed, tested).

Frontend: typecheck, 20 tests (new: aging totals, check actions per role and state) and build pass.

**Checked in the portal:** order of payment issued and collected; voucher `DV-OPERATING-2026-00001` drafted (withholding ₱100 on ₱11,200 with the demo table), submitted, approved; check `0001001` prepared, countersigned, signed, released; book balance down by exactly the net ₱11,100.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Delete | Financial records are not deleted: drafts and unpaid orders are cancelled, bank accounts closed, suppliers deactivated, posted entries reversed | TOR 3.5; audit (MP §16.3) |
| Withholding table | One approved JSON setting holds every code's rate, base, rounding and categories | CL-061 |
| When a check posts | Cash is credited when the check is prepared, so the hard stop always sees it; release only marks payment and moves budget | CL-063 |
| Signatories | Always two (countersign + principal) | CL-063 |
| Stale checks | Dr bank / Cr the CHECK/STALE rule's account, after approval | CL-063 |
| Positive Pay | Generic CSV | CL-062 |
| Natures of collection | Subtypes of approved COLLECTION/REVENUE rules | CL-064 |

## 4. Migrations

`V2_5__posting_rules.sql`, `V3_0__cash.sql`, `V3_1__payables_checks.sql`. Only test databases have seen them; from now on they are append-only.

## 5. Next

1. **Rest of Phase 3:** bank statement import and reconciliation (formats per bank, CL-062), AR/agents (sales imports, remittances, aging, dunning), revenue allocation (rates per PCSO Charter/Board, CL-002), petty cash, requests for payment.
2. **Phase 4:** procurement (PR/PO feeding budget pre-commitment and commitment), inventory, PPE.
3. Phase 1 leftovers: Entra sign-in test, Playwright E2E, serving the SPA from the backend, OpenAPI client, SCA, outbox relay.
