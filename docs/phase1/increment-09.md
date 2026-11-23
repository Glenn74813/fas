# Phase 4 · Increment 9: Procurement (purchase requests and purchase orders)

**Date:** 2026-10-23 · **Scope:** I §1 Phase 4, first part: purchase requests feeding budget pre-commitment; canvass and award; purchase orders feeding commitment (TOR 24.1, 24.2).
**Status:** built and tested on SQL Server 2025 (§2). Not yet built:
- Delivery, inspection and acceptance (IAR): this increment's POs show what is delivered, but nothing records deliveries yet. They come next with inventory, together with three-way matching and requests for payment.
- APP / PPMP (TOR 24.1.1, 24.2.13, 24.3; CL-020, CL-074).
- Framework agreements beyond several POs per PR.
- Ending inventory shown on PRs (TOR 23.12).

Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Purchase requests (new module `procurement`, schema `procurement`) | Fund, requesting office, PCSO category (approved `proc.pr-categories`, if set), purpose, date needed. Lines carry item code and description, unit, quantity and estimated unit cost, and the account and **office whose budget is charged**, so one PR can draw on several departments' budgets.<br>• **Before submitting:** the preparer sees each line's available budget, added up per budget line.<br>• **On submission:** the PR is numbered (`PURCHASE_REQUEST`) and goes to approval (`PROC_PR`). A SOFT-controlled excess needs a reason.<br>• **On approval:** each line's estimate is **pre-committed**. A HARD-controlled excess is refused unless a budget override for that PR was approved.<br>• **Statuses:** draft, pending, approved, rejected (number voided), cancelled, completed.<br>• **Cancellation:** a draft by its preparer; the unordered remainder of an approved PR by an approver, which releases its pre-commitment.<br>• **Attachments** (Word, Excel, PowerPoint, PDF) go through the documents module. | TOR 24.1.1–24.1.7, 24.4 · MP-12.1-01…06 |
| Canvass and award | Quotations from active suppliers per PR line (price, delivery days, remarks). The summary of canvass ranks them lowest first, flags the lowest, and totals by supplier. **A person awards each line.** Awarding to anyone but the lowest needs a reason, which is audited. A report shows the top-N lowest prices for an item across canvasses. | TOR 24.2.4, 24.2.8, 24.2.9 · MP-12.2-01, 12.2-02 |
| Purchase orders | **Generated** from the awarded, unordered lines of one or more approved PRs: one draft per supplier and fund (consolidating PRs), or built by hand with partial quantities. Several POs can come from one PR.<br>• **Terms:** expected delivery, place, payment terms.<br>• **On submission:** the quantities are reserved on the PRs (no over-ordering) and the PO is numbered (`PURCHASE_ORDER`).<br>• **On approval (`PROC_PO`):** the PR line's estimated share of the pre-commitment is released (all of it once the line closes, so no centavo is stranded) and the **PO amount is committed**. A PO above the estimate draws on the budget under its control mode.<br>• **Rejection or return:** the reserved quantity goes back to the PR.<br>• **Cancellation** of an approved, undelivered PO needs approval (`PROC_PO_CANCEL`); it releases the commitment.<br>• **Monitoring:** open, partially served, served or cancelled, and "not served" with days late once the expected date passes. Attachments; print. | TOR 24.2.1–24.2.3, 24.2.5, 24.2.6, 24.2.10–24.2.12, 24.2.14, 24.2.15 · MP-12.2-03, 04, 06, 07, 08 |
| Roles | REQUISITIONER, PROCUREMENT_OFFICER, PROCUREMENT_APPROVER. The approver role can't be held with either of the other two (SOD-06). Budget officer, chief accountant and auditor can read. | F §4 |
| UI | **Procurement** page: purchase requests (editor with lines per office, budget check, submit, cancel, attachments), canvass and award, purchase orders (generate, submit, discard, cancellation, print, attachments), reports (PR register by category, lowest prices). Approvals link to the new document types. | MP §21 |
| Demo portal | Users **Ria** (requisitioner), **Ken** (procurement officer), **Lou** (approver); illustrative PR categories; a second supplier; one approved PR; budget control SOFT for the Operating fund (demo). | — |

**Not seeded (PCSO must approve before use):** the PR and PO number series and formats, PR categories, and the approval levels beyond the single baseline level.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: ProcurementRulesTest 4) | 116 | pass |
| SQL Server ITs from increments 1–8 | 99 | pass |
| **ProcurementIT** (new), full flow:<br>• A PR across two offices pre-commits 5,000 and 2,000 on approval.<br>• Quotations are ranked; an award to the non-lowest bidder needs a reason.<br>• Two POs are generated, one per supplier; approval releases the 5,000 pre-commitment and commits 4,800.<br>• A partial PO of 6 of 10 commits 1,140 and keeps 800 pre-committed; over-ordering is refused.<br>• Cancelling the remainder completes the PR and releases the 800.<br>• Cancelling the PO with approval releases the commitment. | 1 | pass |
| **ProcurementIT** (new), HARD limit: an over-budget PR is refused at approval and stays pending with nothing pre-committed; only the preparer can edit a draft; attachments work. | 1 | pass |
| **ProcurementIT** (new), regression: a PO rejected while the PR's other PO was approved returns its quantity and its pre-commitment to the still-open PR. | 1 | pass |
| **ProcurementIT** (new): the setting keys exist for the code. | 1 | pass |
| **Total** | **219** | **pass** |

Frontend: typecheck and 29 tests pass (new: PO delivery-status wording, line amount rounding).

**Checked in the portal:** the demo PR **PR-OPERATING-2026-00001** canvassed with two suppliers and ranked; both lines awarded to the lowest bidder; two POs generated and submitted; **PO-OPERATING-2026-00001** approved by Lou and shown as open.

**Found while building and checking:**
1. `PROC` is a reserved word in T-SQL, so the schema is named `procurement`.
2. Renaming the schema also renamed a configuration key in the migration. Fixed, and an IT now checks the keys exist.
3. The award dialog asked for a reason even for the lowest bid. Fixed: a reason is asked only for a non-lowest award.
4. **A PR was marked completed while one of its POs was still pending.** A rejection would then have stranded that PO's quantity and pre-commitment. Fixed: a PR completes only when no PO for it is pending. Unit and integration regression tests cover it.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| PR basis | Budget availability (not PPMP) | CL-074, CL-020 |
| Approval levels | Workflow definitions, one baseline level | CL-016 |
| Award | Lowest flagged; person decides; reason when not lowest | CL-074 |
| Commitment | PO amount committed; PR share released at estimate | G §6, CL-074 |
| Cancelled PO | Quantity not re-orderable from the same PR | CL-074 |
| Numbers | Assigned on first submission; voided on rejection or cancellation | TOR 24.1.2, 24.2.3 |

## 4. Migrations

`V4_0__procurement.sql`. Only test databases have seen it; from now on it is append-only.

## 5. Next

1. **Inventory and receiving:** deliveries against POs, inspection and acceptance (IAR, duplicate prevention), partial deliveries updating PO status, stock cards, issues, and ending balances on PRs (TOR 23, 22.4.1–22.4.3).
2. **Three-way match** of PO, IAR and invoice into a request for payment / voucher (TOR 13.2–13.4).
3. **PPE and semi-expendable property** (TOR 22), then billing and e-invoicing (TOR 26).
