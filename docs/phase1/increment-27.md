# Increment 27: Foreign currency

**Date:** 2026-10-26 · **Scope:** foreign-currency transactions (TOR 1.14, 10.1.13), and exchange-rate maintenance with approval controls and audit logging (TOR 2.1.14).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet: foreign currency on subledger documents (AP, AR, billing, cash), which still post in PHP only (CL-092 (e)).

The open points are in CL-092, which answers part of CL-013. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Currencies | Each currency has an ISO 4217 code, a name, a number of decimal places and an active flag. PHP is the functional currency and cannot be deactivated. | MP-5.3-10 |
| Exchange rates | A rate is pesos per one unit, with a date and a source. It is entered by `acct:fx:maintain` and approved through workflow **ACCT_FX_RATE** by someone else (`acct:fx:approve`).<br>• Until approved, it is not used.<br>• A rate for a date that already has an approved rate is a correction: on approval it supersedes the old one. Journals keep the rate they used.<br>• The rate in effect on a date is the latest approved rate dated on or before it.<br>• Entry, correction, approval, rejection and every currency change are in the audit trail. | TOR 2.1.14 |
| Foreign-currency journal lines | A manual journal line can be in a foreign currency: the preparer types the foreign debit or credit.<br>• The PHP book amount is computed from the approved rate on the posting date, to the centavo (half up).<br>• The line keeps the currency, the foreign amount and the rate.<br>• It is refused if no approved rate exists, if both sides are given, or if the amount has more decimals than the currency allows.<br>• Reversals swap the foreign amounts too, and copies keep them. | MP-5.3-10, MP-5.4-02 |
| Posting API | `PostingApi.Line` takes an optional foreign amount and rate, so subledgers can post foreign-currency lines later. | MP-5.3-10 |
| Foreign-currency balances | Per account, fund, org unit, subledger and currency, as of a date: the foreign balance, the PHP carrying amount, the closing rate, the amount at that rate and the unrealized difference. Totals are per currency, and currencies without a closing rate are listed. | MP-5.3-10 |
| Revaluation | Posts each difference against the accounts the posting rules name for **FX_REVALUATION** (UNREALIZED_GAIN, UNREALIZED_LOSS; the currency can be the subtype, so a currency can have its own accounts).<br>• Cumulative: revaluation lines carry the currency with zero foreign amounts, so the next run starts from the revalued carrying amount, and a second run on the same date finds nothing to post.<br>• Accounts in `acct.fx-revaluation-exclusions` (non-monetary items) are not revalued.<br>• It is refused while any currency lacks a closing rate. | MP-5.3-10 |
| UI | **Foreign currency** in the Accounting menu, with three tabs:<br>• **Exchange rates:** list, status, and *Enter rate* for approval;<br>• **Balances and revaluation:** the report, *Post revaluation* with a confirmation, and the revaluations posted;<br>• **Currencies.**<br>In the journal editor a **Currency** column appears once a foreign currency exists. Each amount shows its peso equivalent at the approved rate, or says that there is no rate. The journal view shows the foreign amount and rate per line. Exchange rates appear in **Approvals**. | MP §21 |
| Demo portal | USD and JPY. Approved USD rates of ₱56.10 on the first of the month and ₱57.00 today. A JPY rate waiting for Carla's approval. A US dollar account (1-21) opened with USD 10,000.00 at ₱56.10. Revaluation rules to 4-21 (gain) and 5-21 (loss), so a ₱9,000.00 unrealized gain is ready to post. | — |

**Permissions:**
- `acct:fx:read`: accountant, chief accountant, controller and auditor;
- `acct:fx:maintain`: accountant;
- `acct:fx:approve` and `acct:fx:revalue`: chief accountant.

**Fix on the way:** the inter-branch reconciliation and consolidation counted only `POSTED` journals. A reversed entry (status `REVERSED`) therefore dropped out while its reversal stayed. Both now count `POSTED` and `REVERSED`, like the ledgers.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–26 (InterBranchIT rerun after the status fix) | 178 | pass |
| **ForeignCurrencyIT** (new), FY 2187:<br>• a currency is added by the accountant, refused twice and refused to an AP clerk;<br>• a rate is not used while pending; the preparer cannot approve it; a correction supersedes it; a rejected rate is never used;<br>• a USD 1,000.00 debit is booked at ₱56,100.00 at 56.10, and refused before the first rate and with three decimals;<br>• revaluation needs the posting rules, and the accountant cannot run it; at 57.00 it posts a ₱900 gain; a second run finds nothing; at 55.50 a ₱1,500 loss; the line keeps the currency and rate with zero foreign amounts;<br>• reversing the receipt nets the foreign balance to nil, leaving the PHP revaluations to clear. | 1 | pass |
| **Total** | **322** | **pass** |

Frontend: typecheck and 58 tests pass, including the peso equivalent (exact integer arithmetic, half up) and the amount and rate formats. The API contract covers 384 spec paths.

E2E: 25 tests, all passing. New:
- Carla sees the JPY rate waiting and USD 10,000.00 carried at ₱561,000.00, then posts the ₱9,000.00 gain;
- Ben picks USD in the journal editor and sees the peso equivalent at the approved rate.

SCA: no new findings.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Rate source and type | One rate per currency per day, with its source named | CL-092 (a) |
| Rate age | The latest approved rate on or before the posting date, shown with its date | CL-092 (b) |
| Revaluation | Cumulative instead of post-and-reverse (design G §11 allowed either) | CL-092 (c) |
| Non-monetary accounts and gain/loss accounts | Setting `acct.fx-revaluation-exclusions` and posting rules, nothing seeded | CL-092 (d) |
| Subledgers | Still PHP only; realized differences on settlement are journal lines | CL-092 (e) |

## 4. Migrations

`V5_6__foreign_currency.sql` adds:
- `acct.currency` (PHP seeded);
- `acct.exchange_rate`, with one approved and one pending rate per currency and date;
- the journal-line columns `fc_currency`, `fc_debit`, `fc_credit` and `fx_rate`, which must be all set or all empty;
- the four `acct:fx:*` permissions;
- workflow ACCT_FX_RATE;
- the setting `acct.fx-revaluation-exclusions`.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Cost allocation by user-defined criteria, standard ratio or variable figures (TOR 1.15, 2.1.15).
2. Foreign currency on subledger documents (supplier invoices and vouchers, bills, bank accounts), if PCSO confirms they occur (CL-092 (e)).
3. A reconciliation pass over the register.
