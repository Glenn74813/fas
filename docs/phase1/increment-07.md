# Phase 3 · Increment 7: Revenue allocation and accounts receivable from agents

**Date:** 2026-10-22 · **Scope:** I §1 Phase 3, continued: games, sales upload, revenue allocation by fund and by area / region / branch, advance sales, agent master file, agents' receivables, remittances and their distribution over the funds, transfers to fund accounts, write-offs. Also a fix to how the ledger keeps its balances.
**Status:** built and tested on SQL Server 2025 (§2). Not yet built: forfeitures (TOR 19.11), recalculating posted allocation (MP-8.1-10), penalties and fees (TOR 25.1.11), dunning and demand letters (TOR 25.1.17–19), garnishment (TOR 25.3), employee receivables and cash advances (TOR 25.4), Float and Not-on-Us (TOR 25.1.10), requests for payment from purchase orders. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Games (new module `revenueallocation`, schema `rev`) | Games are master data (code, name, product line, active). A new game takes part in allocation as soon as PCSO approves its ratios; no code change is needed. | TOR 19.4, 19.8 · MP-8.1-04 |
| Allocation ratios | One approved, effective-dated setting, `rev.allocation-rules`. Per game it holds funds, the categories within a fund (e.g. a printing-cost share of the Operating Fund), the rates (adding up to exactly 1), the rounding, and who bears the agents' deductions (every share pro rata, or one named share). It is checked when proposed and again at approval, and changed only by maker-checker. Every version keeps its effectivity date, and each sales line records the version it used. **Nothing is seeded.** | TOR 19.2, 19.7, 19.9, 19.10, 19.13 · MP-8.1-02, MP-8.1-05 · CL-002, CL-067 |
| Sales upload | Import type **SALES**: sales date, draw date, game, agency, gross, deductions, net due. A row whose draw is after its sales date is an advance sale. It is loaded only after a checker approves the file (`IMPORT_SALES`). Rows are refused for an unknown or inactive game or agency, for a missing approved ratio, or when deductions exceed the share that bears them. The same agency, game, sales date and draw date cannot be loaded twice, and neither can the same file. | TOR 25.1.1, 25.1.8, 25.1.9 · MP-8.1-09 |
| Allocation and posting | Each line is split over the funds and categories; rounding differences go to the largest share, so the shares always add up to the gross. The agent's receivables open per fund and category (AR-Prize, Charity, Operating, Printing Cost). One journal per sales date per upload, by branch: Dr receivable (net, with the agent as subledger) and Dr deductions / Cr revenue for drawn sales, or advance sales for later draws. All accounts come from approved posting rules (`SALES/RECEIVABLE`, `DEDUCTION`, `REVENUE`, `ADVANCE`). | TOR 19.5, 19.7, 19.12, 20.1, 20.3 · MP-8.1-06, MP-8.1-07 |
| Advance sales | Report by sales date and draw, with status. **Recognize drawn advance sales**: once a draw is held, Dr advance sales / Cr revenue, dated on the draw. | TOR 20.3 · MP-8.1-08 |
| Allocation report | By area, region or branch (from the org structure's AREA / REGION / BRANCH units), game, drawn or advance, fund and category: gross, deductions, net. Totals by fund. **Reconciled** to the source sales, which shows any line not allocated or not posted. | TOR 19.3, 19.7 · MP-8.1-01, MP-8.1-09 |
| Agent master file (new module `accountsreceivable`, schema `ar`) | Agency code and name, branch, agent type, cash or surety bond with amount and expiry, insurance claims, agreement expiry, address, email, contact number, status. Agents are added and edited one by one, with the before and after values audited. Upload **AGENT_MASTER** adds and updates agents after a checker approves it. The list can be filtered by area, region and branch, and shows expired bonds and agreements. | TOR 25.2.1, 25.1.2, 25.1.14, 19.6 |
| Remittances | Upload **REMITTANCE** (from banks' e-payment and ONCOLL reports): collecting bank account, date, bank reference, agency code and name, branch, mode of payment, amount, last sales date covered (e.g. the previous-week agency report, PWAR). It is loaded after a checker approves it. Each remittance is compared with the agent's net amount due:<br>• **Equal:** clears the open items.<br>• **Short or excess:** distributed only by PCSO's approved rule, `ar.remittance-allocation` (pro rata, oldest first, or by fund priority; an excess is kept as the agent's credit). Until that rule is approved, they wait as exceptions.<br>• **Unknown agency:** loaded anyway, as an exception, because the money is already in the bank.<br>Exceptions can be assigned to an agency (with a reason), held as irregular, or applied later. Applying posts per fund: Dr collections not yet transferred / Cr the agent's receivable. | TOR 25.1.3–25.1.6, 25.1.16 · MP-8.2-01–04 · CL-068 |
| Transfers to fund accounts | From a collecting account to a fund's own account, **never more than that fund's untransferred allocation**. Pending requests count against it. Posted only after the treasurer approves (`AR_REMITTANCE_TRANSFER`). | TOR 25.1.7 · MP-8.2-05 |
| Write-offs | Only an agent's whole residual balance, up to the approved `ar.writeoff-threshold`. A supervisor approves (`AR_WRITE_OFF`), and the write-off is re-checked at approval. Posts Dr write-off expense / Cr receivable per fund. | TOR 25.1.20, 25.1.21 · MP-8.3-05 |
| AR reports | AR balance for sales up to a date, per agent, game, fund and area, with totals (TOR 25.1.12). Aging, with the buckets as parameters (TOR 25.1.15(2)). The agent's subsidiary ledger: sales due, remittances, write-offs, running balance (TOR 25.1.15(1)). Daily monitoring: bank, agency, amount due, bank remittance, shortage (overage) (TOR 25.1.13). Exceptions (TOR 25.1.15(4)). | TOR 25.1.12–25.1.15 · MP-8.3-01 |
| Roles | REVENUE_ACCOUNTANT, AR_ACCOUNTANT, AR_SUPERVISOR. Neither accountant role can be held together with the supervisor role (SOD-06). The treasurer approves transfers. | F §4 |
| UI | **Revenue allocation** page: allocation, advance sales, games and ratios. **Accounts receivable** page: agents with ledger and write-off, AR balance, aging, remittances with daily monitoring, exceptions, transfers to funds, write-offs. Approvals link to the new document types. | MP §21 |
| Demo portal | Luzon / NCR / NCR-01, three new demo users (Vic, Wes, Xia), demo accounts and rules, game DEMO_LOTTO with **illustrative** ratios (not PCSO's), two agents, a day of sales. Sample upload files with the current dates are written to `backend/target/demo-samples`. The remittance rule is left unapproved, so the exceptions can be seen. | — |

**Not seeded (PCSO must approve before use):** allocation ratios, the remittance rule, the write-off threshold, the SALES / REMITTANCE / AR_WRITE_OFF posting rules, games, agents.

## 2. Ledger fix found while building

The ledger keeps running totals per account, fund and office. When a journal mixed zero amounts with amounts carrying centavos, one total took **300.00 instead of 299.85**: the journal lines were right, but the stored balance was not. The amounts were sent to SQL Server untyped, with their scale varying between 0, 2 and 4 decimals.

- **Fix:** the amounts are now always sent as DECIMAL(19,4) (`PostingService`).
- **Regression check:** RevenueAndReceivablesIT now checks that every stored balance equals the sum of its posted journal lines.
- **Untested:** a run with the fix removed, to show it was the cause, was interrupted and has not been repeated.
- **Risk:** balances posted by any earlier increment could be affected the same way. There is no production data yet; test and demo databases are rebuilt on every run.

## 3. Test evidence (run on 2026-10-22, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: AllocationRulesTest 4, RemittanceSplitTest 6) | 105 | pass |
| SQL Server ITs from increments 1–6 | 94 | pass |
| **RevenueAndReceivablesIT** (new), sales flow:<br>• Sales allocated 55/30/12/3 to funds and categories, with deductions borne by one share.<br>• Receivables per fund in the GL, drawn sales posted as revenue and advance sales as advance.<br>• Duplicate sales row refused; unknown agency refused.<br>• Advance sales recognized.<br>• Ledger, aging and area filter correct.<br>• Balances match journal lines. | 1 | pass |
| **RevenueAndReceivablesIT** (new), remittance flow:<br>• Exact remittance applied; short remittance waits until the rule is approved, then is distributed pro rata.<br>• Unknown agency waits as an exception; assigned, it becomes the agent's credit.<br>• Monitoring shows the 0.50 shortage.<br>• Charity transfer refused at 1 centavo over its allocation and while another request is pending; posted after approval.<br>• Write-off above the threshold refused; the 0.50 residual written off after approval; ledger closes at zero.<br>• Balances match journal lines. | 1 | pass |
| **Total** | **201** | **pass** |

Frontend: typecheck and 24 tests pass (new: ratio total and percent display, shortage/(overage) display, remittance labels).

**Checked in the portal:**
- Demo sales allocated by LUZON / NCR / NCR-01, reconciled at ₱35,000; the advance sale was recognized.
- A remittance file uploaded by Wes and approved by Xia:
  - AG-0001 applied exactly.
  - AG-0002 waiting for the rule, with a ₱0.50 shortage on the monitoring report.
  - AG-9999 left as "agency unknown".
- The Charity transfer was refused at ₱7,500.01 and accepted at ₱7,500.00 (pending approval).
- AG-0001's ledger closes at zero.

Found in the portal: amounts in some messages showed four decimals ("7500.0000"). Fixed.

## 4. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Ratios | One approved JSON setting for all games; a change to one game is a new version of the setting | CL-067 |
| Printing Cost | A category within a fund until CL-011 says it is a fund | CL-011, CL-067 |
| Deductions | Pro rata or one named share, as the setting says | CL-067 |
| Short and excess remittances | Not distributed until PCSO's rule is approved | TOR 25.1.6, CL-068 |
| Agent credit | Kept as a liability; not yet applied automatically to later dues | CL-068 |
| Collected money | Held per fund as "not yet transferred" until moved to the fund's account | TOR 25.1.7, CL-068 |
| File formats | Proposed templates | CL-069 |
| AR balance "as of" | Open items for sales up to the date, as they stand now (not a historical snapshot) | — |

## 5. Migrations

`V3_3__revenue_receivables.sql`. Only test databases have seen it; from now on it is append-only.

## 6. Next

1. **Rest of AR:** penalties and fees, dunning and demand letters with templates and release approval, garnishment, employee receivables and cash advances (TOR 25.1.11, 25.1.17–19, 25.3, 25.4); forfeitures (TOR 19.11).
2. **Phase 4:** procurement (PR/PO feeding budget pre-commitment and commitment), inventory, PPE.
3. Billing and e-invoicing (TOR 26).
4. Phase 1 leftovers: Entra sign-in test, Playwright E2E, serving the SPA from the backend, OpenAPI client, SCA, outbox relay.
