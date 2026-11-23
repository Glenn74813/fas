# Phase 3 · Increment 6: Bank reconciliation and petty cash

**Date:** 2026-10-22 · **Scope:** I §1 Phase 3, continued: bank statement upload with checker approval, matching, reconciliation statement; petty cash funds, vouchers and replenishment.
**Status:** built and tested on SQL Server 2025 (§2). Not yet built from Phase 3: AR/agents, revenue allocation, requests for payment from purchase orders (needs procurement), batch check printing. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Bank statement upload (new module `bankreconciliation`, schema `brec`) | Import type **BANK_STATEMENT** in the import pipeline: a CSV per bank account (code, date, bank ref, description, reference, debit, credit, balance). The file is loaded only after a **checker** who is not the uploader approves it (`IMPORT_BANK_STATEMENT`). Each line is one debit or one credit. A line already loaded (same bank account and bank ref) is refused. | TOR 18.2, 18.3 · MP-6.3-01/02/05 |
| Matching | On loading, a **debit with a check number and the same amount clears that check**, and a **credit clears the oldest deposit in transit of the same amount**. The rest are matched by hand to an outstanding check or deposit of the same amount, or marked **booked** with a note saying where (for example the journal for a bank charge). Every match is audited. Cleared checks and deposits carry the clearing date and statement line. | TOR 18.1, 18.4 · MP-6.3-03, MP-6.1-10 |
| Reconciliation statement | As of a date per bank account: balance per bank (last printed balance) less outstanding checks plus deposits in transit, against balance per books less bank debits and plus bank credits not yet booked; the difference; lists of outstanding checks and deposits in transit. | TOR 18.1 · MP-6.3-04/06 |
| Petty cash (cashmanagement, schema `cash`) | **Funds** on the imprest system: office, fund, custodian (a holder of `cash:pcv:issue`), payee for replenishment, GL account, imprest amount. **Vouchers** numbered from series `PETTY_CASH_VOUCHER`, charged to an account, refused when the fund has too little left; cancellable before replenishment. **Balance** as of a date. **Replenishment** raises one disbursement voucher to the custodian for all unreplenished vouchers (charges per account); its approval and payment mark them replenished, and its withdrawal releases them. | TOR 17.1, 17.2, 10.1.14(12) · MP-7.2-02 |
| UI | **Bank reconciliation** page (statement, outstanding items, statement lines with **Match…**), bank statement under **Imports**, **Petty cash** page (funds, vouchers, balance, replenish). Approvals link to statement uploads. Roles BANK_RECONCILER and PETTY_CASH_CUSTODIAN; the treasurer sets up funds. | MP §21 |
| Demo portal | Petty cash fund PCF-HO-01 (₱10,000) funded by a demo journal; `docs/samples/bank-statement-sample.csv` (four lines for HO-OPR-01). | — |

**Not seeded (PCSO must approve before use):** the petty cash voucher number series and format, petty cash funds, posting rules for replenishment charges.

## 2. Test evidence (run on 2026-10-22, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 95 | pass |
| SQL Server ITs from increments 1–5 | 92 | pass |
| **BankReconAndPettyCashIT** (new): before any statement, the released check is outstanding and the deposit in transit; statement loaded after the treasurer approves the upload; check debit (bank number without leading zeros) and deposit credit matched automatically; opening line booked by hand and cannot be matched twice; unbooked service charge explains the book side; difference zero; the same bank line uploaded again counted as a duplicate. Petty cash: voucher over the remaining balance refused (`PETTY_CASH_SHORT`), non-custodian refused; balance unchanged while replenishment is pending; expenses recognized on the replenishment voucher; once paid, the fund is back to its imprest amount and all vouchers replenished | 2 | pass |
| **Total** | **189** | **pass** |

Frontend: typecheck, 21 tests (new: reconciliation statement rows) and build pass.

**Checked in the portal:** petty cash vouchers `PCV-OPERATING-2026-00001` (₱850) and `00002` (₱1,240), balance ₱7,910, replenishment voucher submitted. Sample statement uploaded by Tess, approved by Noel, three lines booked by hand, service charge left unmatched: bank ₱971,474.50, adjusted book ₱971,474.50, difference ₱0.00.

Found while checking in the portal: a zero total showed as "-₱0.00" in the reconciliation statement (fixed).

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Statement format | Generic CSV until bank formats are known | CL-062, CL-065 |
| Matching rules | Exact amount; check number for checks; oldest deposit first; no tolerance, no grouped matching | CL-065 |
| Bank charges and interest | Booked as a journal first, then the line is marked booked with its number | CL-065 |
| Petty cash limits | Only the fund's remaining balance limits a voucher; no per-voucher cap or threshold yet | CL-066 |
| Replenishment | One disbursement voucher to the custodian per replenishment | CL-066 |

## 4. Migrations

`V3_2__bankrec_pettycash.sql`. Only test databases have seen it; from now on it is append-only.

## 5. Next

1. **Rest of Phase 3:** revenue allocation (rates per PCSO Charter/Board as approved settings, CL-002), AR/agents (sales imports, remittances, aging, dunning), requests for payment.
2. **Phase 4:** procurement (PR/PO feeding budget pre-commitment and commitment), inventory, PPE.
3. Phase 1 leftovers: Entra sign-in test, Playwright E2E, serving the SPA from the backend, OpenAPI client, SCA, outbox relay.
