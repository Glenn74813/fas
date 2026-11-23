# Phase 5 · Increment 14: Billing and e-invoicing

**Date:** 2026-10-23 · **Scope:** new module `billing` (schema `bill`), covering:
- customers;
- approved templates;
- billing statements (e-bills) with taxes from PCSO's table;
- customer payments applied to charges by priority;
- e-invoices and e-acknowledgement receipts with gap-free numbers;
- cash sales and voids with approval;
- the BIR EIS submission queue;
- customer, aging and overdue reports.

TOR 26.1–26.7.

**Status:** built and tested on SQL Server 2025 (§2). Not available yet:
- **BIR EIS.** BIR's API, schema and credentials are pending (CL-023). Documents are validated and queued, and with no connection configured they are **held** with that reason. A simulator, labelled "SIMULATOR - NOT VALIDATED", stands in for BIR only in tests and the local portal.
- Credit and debit notes: a bill is corrected by cancelling it (with approval) and billing again.
- E-mailing bills and reminders to customers. "Sent" is recorded, but no e-mail goes out.
- Payment gateways (TOR 26.6.2).
- Linking billing collections to the cash module's deposits and official receipts.
- Customers of other modules: AR agents and employees are not billed from this master.

All are listed in CL-079. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Customers | Number, name, TIN, address, e-mail, telephone, type, status. Search by number, name or part of it, TIN, telephone or address. Each customer has a ledger of bills, payments and e-documents, with balance and advances. | TOR 26.5 · TOR-26.5.1 |
| Templates | For bills, e-invoices and e-receipts: title, header and footer lines (the COA, BIR and PCSO information), the optional fields shown (TIN, address, due date, discount, tax breakdown, barcode, payment details, reference) and a logo. A template is used once approved (`BILL_TEMPLATE`); approving one retires the template it replaces. | TOR 26.2.2, 26.3.2 |
| Bills (e-bills) | Drafted on the page, or asked for by another module through the published `BillingApi`, which returns the same bill when asked twice for the same source. Each line has a description, item or shipping, its charge (principal, interest or penalty), revenue code, quantity, price, discount and tax code.<br>• **Taxes** come from PCSO's `bill.tax-rates` (rate, exclusive or inclusive), computed per line to the centavo.<br>• **Finalize** takes the approved template, numbers the bill from `E_BILL`, posts Dr `BILLING/RECEIVABLE` by customer / Cr `BILLING/REVENUE` per revenue code / Cr `BILLING/OUTPUT_TAX` per tax code, and queues it for EIS.<br>• **Mark sent** records to whom and when.<br>• An unpaid bill is **cancelled only with approval** (`BILL_CANCEL`): the entry is reversed, the number stays on record as cancelled, and the cancellation goes to EIS. | TOR 26.2.1, 26.2.3, 26.2.4 · MP-13.1-02, 13.1-04, 13.2-01, 13.2-02, TOR-26.2.4.1/2 |
| Payments | Cash, check, credit or debit card, bank transfer, direct debit, EFT, e-wallet, online or mixed; a reference is required except for cash.<br>• A payment is applied to the **open charges of the bills chosen, in the priority the cashier gives or PCSO's default** (`bill.payment-priority`), earliest due first within a charge.<br>• Anything left over becomes the customer's advance.<br>• It posts Dr `BILLING/CASH` (per method) / Cr receivable by customer / Cr `BILLING/ADVANCES`. | TOR 26.1.1–26.1.3, 26.6.1, 26.7.1 · MP-14-01, TOR-26.7.1 |
| E-invoices / e-receipts | Each payment gets one e-acknowledgement receipt (default) or e-invoice on the approved template. It is numbered from `E_RECEIPT` / `E_INVOICE` in the same transaction, so there are no gaps, linked to the bills it paid, and queued for EIS.<br>**Voids need approval**: the entry is reversed, the charges reopen, and the document keeps its number marked voided with the reason; the void is reported to EIS.<br>A **cash sale** bills and collects in one step with an e-invoice; voiding it cancels the sale's bill too. | TOR 26.3.1, 26.3.3 · MP-13.2-03…06 |
| BIR EIS queue | One submission per document event (issue, cancel). Each is checked before sending: seller registration (`bill.seller`), number, date, buyer, and lines that add up to the total. It is sent **right after the document commits** when real-time reporting is on.<br>Failures are retried with growing waits up to a limit; rejections and final failures alert the EIS administrators.<br>A submission is **held**, with the reason, when its data fails the checks, real-time reporting is off, or no connection exists; held or failed ones can be released.<br>`bill.eis-realtime` is changed only through the settings' maker-checker, with audit, and **cannot be set off while `bill.eis-mandatory` is true**. | TOR 26.4 · MP-13.3-03, 13.3-05, 13.3-06 |
| Reports | **Cashier lookup** (customers by any of their details; bills and e-documents by number); **aging** of unpaid bills (current, 1–30, 31–60, 61–90, over 90, or other limits); a **daily notice of overdue bills** to the billing officers; the customer ledger. Bills and e-documents print with a **Code 39 barcode** of their number. | TOR 26.1.3, 26.5.2, 26.7.2 · TOR-26.1.3, TOR-26.7.2 |
| Roles | BILLING_OFFICER and BILLING_SUPERVISOR (they cannot be held by the same person, SOD-06). | F §4 |
| UI | **Billing and e-invoices** page with tabs: bills (new bill with a live line preview, printable bill, finalize, mark sent, cancel), payments (record, cash sale, void), e-invoices / e-receipts (printable), customers (ledger), aging, the BIR EIS queue (payload, release) and templates (with logo upload). Approvals label and link the two workflows. | MP §21 |
| Demo portal | Users **Bea** (billing officer) and **Bo** (supervisor). Demo accounts and rules, an illustrative 12% tax (not a BIR table), a demo seller, series, approved demo templates and one customer. The simulator stands in for BIR. | — |

**Not seeded (PCSO and BIR):**
- `bill.tax-rates`, `bill.payment-priority`, `bill.seller`, `bill.eis-realtime`, `bill.eis-mandatory`;
- the three series and their formats;
- the templates;
- all `BILLING/…` posting rules.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: BillRulesTest 4 — taxes, payment priority, settings, EIS checks) | 135 | pass |
| SQL Server ITs from increments 1–13 | 121 | pass |
| **BillingIT** (new), payments by priority:<br>• A bill of rent 10,000 + VAT, a 500 penalty and 250 shipping with tax included totals 11,950 (tax 1,226.79). Posted, and accepted by EIS right after commit.<br>• A payment without a priority is refused when there is no default. 1,000 pays the penalty, then the rent, on an e-receipt.<br>• A partly paid bill cannot be cancelled. 11,000 settles the rest and leaves 50 as an advance.<br>• The void needs a second person. The receipt keeps its number, marked voided with the reason; the bill reopens, the entries reverse, and the void goes to EIS. The next receipt takes the next number.<br>• Lookup by telephone and by bill number. | 1 | pass |
| **BillingIT** (new), cancelling an unpaid bill with approval: number kept, GL reversed, cancellation reported. | 1 | pass |
| **BillingIT** (new), cash sale: an e-invoice of 1,120 with VAT 120; the sale's bill is not reported separately. Its void undoes cash, revenue and tax, and cancels the bill. | 1 | pass |
| **BillingIT** (new), other modules and the queue:<br>• A bill from another module is issued once for the same source.<br>• A simulated timeout leaves it queued; when retried it is accepted after 2 attempts.<br>• A simulated rejection stops retrying and alerts the supervisor.<br>• Real-time reporting cannot be switched off once marked mandatory. | 1 | pass |
| **BillingIT** (new), an overdue bill appears in the aging and is notified once a day. | 1 | pass |
| **Total** | **261** | **pass** |

Frontend: typecheck and 40 tests pass (new: Code 39 encoding, the line preview matching the server).

**Checked in the portal:**
1. Bea drafted a lease bill: rent ₱25,000 less ₱1,000 discount plus VAT, and a ₱750 penalty. In the UI it showed ₱24,000 net + ₱2,880 VAT + ₱750 = ₱27,630.
2. Finalized in the UI as **EB-OPERATING-2026-000001**, printed from the demo template with its barcode.
3. A ₱10,000 bank transfer (scripted) used the approved default priority: penalty ₱750 first, then ₱9,250 rent. It was issued as **ER-OPERATING-2026-000001**, which the UI shows with the template, barcode, reference, the bill paid and its tax share of ₱991.07.
4. The EIS queue tab shows both documents accepted by the simulator.

**Found while testing:** the payload hash column was `CHAR(64)`, which the JDBC driver cannot read with the project's nationalised strings, so nothing was ever sent. It is now `NVARCHAR(64)`.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Document per transaction | Payments of bills → e-receipt (default); cash sale → e-invoice | CL-021, CL-079 |
| EIS format and transport | Our own JSON, validated; held until BIR's connection exists | CL-023, CL-079 |
| Real-time reporting | On only when approved; cannot be switched off while mandatory | TOR 26.4.1.4 |
| Payment application | Priority by charge, then due date; leftover kept as an advance | CL-027, CL-079 |
| Corrections | Cancel with approval and re-bill; no credit/debit notes | CL-079 |
| Collections and cash | Posted to `BILLING/CASH` per method; not yet linked to deposits and official receipts | CL-079 |

## 4. Migrations

`V4_5__billing.sql`:
- schema `bill`: customers, templates, bills with lines, payments with applications, e-documents, EIS submissions;
- permissions, the two roles with their SOD rule, the two workflows, and the five setting keys.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Phase 1 leftovers before UAT: the Entra sign-in test, Playwright end-to-end tests, serving the SPA from the backend, an OpenAPI client, SCA, the outbox relay.
2. Credit/debit notes, customer e-mail delivery and payment gateways once PCSO confirms them (CL-079), and linking billing collections to the cash module.
3. Remaining property and inventory items (barcodes, PPE counts, impairment), late-delivery penalties, and debit memos for returns after invoicing.
