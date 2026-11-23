# PCSO FAS: compliance review against the Revised Chart of Accounts (RCA)

Read-only review, 2026-11-20. No project file was edited. Paths are relative to `/home/glenn/Documents/FAS`.

## 0. Which reference applies

| Source | What it is | Applies to PCSO? |
|---|---|---|
| `docs/references/Volume-III-The-Revised-Chart-of-Accounts-Updated-2015.pdf` | GAM for **NGAs**, Vol III: the RCA as the UACS object code (COA Circ. 2013-002, 2014-003; PPSAS-based). Ch.2 is the list of accounts (RCA code, UACS sub-object, 10-digit UACS code, PPSAS reference). Ch.3 gives title, account number, **normal balance** and description for each account. | **Structure: yes. Content: no.** PCSO is a GOCC, so the relevant chart is the *RCA for Government Corporations* (COA Circ. 2015-010, updated by COA Circ. 2020-002 Annex A, which is `docs/chart.pdf`). That chart uses the same 8-digit structure and the same 5 classes. CL-010 is still open. |
| `docs/references/National-Government-Agencies-NGAs-*` (Natl-NGAS Vol I–III, COA Circ. 2002-002) | The 2002 **NGAS** manual for NGAs. Vol III Sec. 9 uses **three-digit** account codes (e.g. 101, 409, 716). | **No.** Superseded by the RCA (COA Circ. 2013-002/2014-003) and never applied to GOCCs. Not used. |
| `docs/references/Local-Government-Units-LGUs-*` (LGU-NGAS Manual, Vol I–III, COA Circ. 2002-003) | The NGAS manual for **local government units** ("To: All Heads of Local Government Units"). It also uses three-digit codes and is superseded by the GAM for LGUs (2015). | **No.** PCSO is not an LGU. |

Cross-check: the NGA RCA lists 701 base 8-digit codes (sub-object 00). The GOCC chart transcribed for the project (`docs/samples/coa-chart/chart-of-accounts-2019.csv`, 1,140 entry-level codes) shares 548 of them. The other codes are GOCC-specific: Retained Earnings 307, Share Capital 308, Income from Gaming Operations 40202300, Prizes Payable 20101120, Charity Expenses 50214120, and others. Where the codes are shared, the titles agree, e.g. 10404010 Office Supplies Inventory, 50203990 Other Supplies and Materials Expenses, 20201010 Due to BIR, 30101010 Accumulated Surplus/(Deficit), 10605021 Accumulated Depreciation-Office Equipment. Some contra codes differ, e.g. the GOCC chart has Allowance for Impairment-AR at 10301012 where the NGA chart has 10301011. This is why the chart must stay data.

## 1. RCA rules a system must support (from the RCA text)

| # | Rule | Source (rca text) |
|---|---|---|
| R1 | 8-digit account code: 1 digit **account group/class** (1 Assets, 2 Liabilities, 3 Equity, 4 Revenue, 5 Expenses), 2 digits **major group**, 2 digits **sub-major group**, 3 digits **GL account**, e.g. 1-01-01-010 → 10101010 | Ch.2 list; Ch.3 headings "1 Assets / 01 Cash and Cash Equivalents / 01 Cash on Hand" |
| R2 | An optional 2-digit **UACS sub-object** below the GL account gives a 10-digit code (e.g. 10102020-01 → 1010202001). Sub-objects "follow the description of the RCA account". | Ch.1 Sec.2(b),(c); Ch.2 columns |
| R3 | Five account groups (elements): Assets, Liabilities, Net Assets/Equity, Revenue, Expenses | Ch.2 headings |
| R4 | Each account has an official **title**, **number**, **normal balance** (Debit/Credit) and **description** (when to debit or credit it) | Ch.3, every entry (611 "Debit" occurrences) |
| R5 | **Contra accounts** sit next to their main account, usually with the last digit 1, 2 or 3, and carry the opposite normal balance. Examples: Allowance for Impairment 10202011 (Cr), Accumulated Depreciation/Impairment 10605021/22 (Cr), Discount on Bonds 20102021 (Dr), Premium 20102022, Bond Issue Cost 20102023. Some loss accounts are credit-normal (50504130/50504140). | Ch.2 and Ch.3 |
| R6 | Only GL (8-digit) or sub-object accounts take entries; group, major and sub-major levels are summary headings | Ch.2 layout |
| R7 | Revenue and expense accounts "shall be closed to the Revenue and Expense Summary account" (NGA 30301010; GOCC 30301020), and then to Accumulated Surplus or Retained Earnings | Ch.3, 301 occurrences |
| R8 | Inter- and intra-agency accounts (Due from/to Other Funds 10304050/20301050, Due from/to Central/Branch Offices) need a fund and office dimension. The fund cluster is a UACS segment, not part of the object code. | Ch.2 |
| R9 | The chart is revised by circular (additions, modified codes and descriptions, deletions), so accounts must be effective-dated, deactivated rather than deleted, and replaced by new codes | Ch.1 Sec.1 |
| R10 | The financial statements (SFP, SFPerf, SCF, SCNAE/SCE) are built from groups of RCA accounts. The mapping comes from the prescribed formats (GAM Vol I / COA circular for GOCCs), not from Vol III. | Vol III only implies it through the group and major headings |

## 2. Compliance matrix

Status: **C** Compliant · **P** Partial · **G** Gap · **D** PCSO decision.

### 2.1 Chart master (`acct.account`, `acct.account_version`)

| Rule | What the system does | Status | Evidence |
|---|---|---|---|
| R1/R2 Code holds 8- and 10-digit codes | `code NVARCHAR(50)` is unique and immutable. The pattern allows A-Z, 0-9, `.` and `-`, so 10101010, 1010202001 and 1-01-01-010 all fit. | C | `backend/src/main/resources/db/migration/V2_0__accounting.sql:11`; `accounting/internal/ChartService.java:40,260`; `AccountingEntities.java:37` |
| R1 The code must follow the RCA mask (digits per level, child code = parent code + digits) | Nothing in the system enforces it. Any code under any same-type parent is accepted (e.g. 50203010 under 101). Only the test `CoaChartFileTest` checks the sample CSV (1/3/5/8 digits, prefix parent). There is no configurable code-structure or mask setting. | **G** | `ChartService.java:258-289`; `docs/phase1/increment-44.md` §2 |
| R1 Levels (class/major/sub-major/GL/sub-object) | There is unlimited parent→child depth with cycle checks, but no level number or level name is stored. The TOR asks for "five levels … or as defined by PCSO". A level is derivable only from the tree. | P | `V2_0__accounting.sql:23,36`; `ChartService.java:314-345` |
| R3 Account group/type | `account_type` is checked against ASSET, LIABILITY, EQUITY, INCOME and EXPENSE, and cannot change after creation. A child must have its parent's type. The first digit is not checked against the type (only the test file is). | C / P | `V2_0__accounting.sql:12`; `AccountingEntities.java:35-42`; `ChartService.java:283-285,311` |
| R4 Title and official description | One `name NVARCHAR(1000)` field holds "title / description". There is no separate RCA description (the debit/credit guidance). The sample CSV loads titles only. | P | `V2_0__accounting.sql:22`; `AccountingImports.java:261` |
| R4/R5 Normal balance per account | Not stored. `Account.debitNormal()` derives it from the type (ASSET/EXPENSE = Dr) and is **never called**. So a contra account (Accumulated Depreciation = ASSET, Cr) cannot be shown as credit-normal, and an abnormal balance cannot be flagged. | **G** | `AccountingEntities.java:68-71` (unused; grep finds no caller) |
| R5 Contra accounts | There is no contra flag or contra-of link. Contra accounts are created as ordinary children of the same sub-group (e.g. 10605021 under 10605). Because balances are debit-positive and FS lines sum descendants, the net figure on the SFP comes out right. Showing gross amount less accumulated depreciation needs separate layout lines. | P | sample CSV (333 contra-style rows); `StatementLayout.java:11-15,110-113` |
| R6 Postable vs header | `postable` is a column. Only summary accounts can be parents, an account with postings cannot become a summary, and a summary with children cannot become postable. Posting and import reject summary or inactive accounts. | C | `V2_0__accounting.sql:24`; `ChartService.java:280-282,319-324`; `AccountingImports.java:106-111` |
| R9 Active/inactive with effective dating | Versions run from `valid_from` to `valid_to`, no history is rewritten, changes are future-dated only, `active` is a flag, and accounts are never deleted. | C | `V2_0__accounting.sql:27-35,39`; `ChartService.java:232-253,295-302` |
| R9 Maker-checker on chart changes | Changes go through `acct.account_change` and the ACCT_COA_CHANGE workflow. A DB check stops the requester from approving their own change, and a reason is required. | C | `V2_0__accounting.sql:41-56`; `ChartService.java:147-217` |
| R9 Code renumbering / conversion (old→new code map, as in Circ. 2020-002 Annex A) | There is no mapping table for converting accounts. The process is: create the new account, reclassify the balance by journal, deactivate the old one. That works, but nothing records the official conversion pair. | P / D | — |
| Subsidiary ledger linkage | `control_account` and `subledger_type` exist, with a DB check that a control account has a subledger type. Journal lines carry `subledger_type`/`subledger_ref`, and a control account requires a reference. | C | `V2_0__accounting.sql:25-26,37,167-168`; `AccountingImports.java:112-118` |
| Which accounts are control accounts | Only 20101010 (SUPPLIER) and 10301260 (AGENT) are flagged in the sample. | D | CL-108(c) |
| R8 Fund / fund-cluster dimension | `fund_code` is required on every journal line and on `gl_balance`, statements run per fund, and forms print the "Fund Cluster" box from the fund. `org.fund` holds PCSO's funds (OPERATING, CHARITY, PRIZE), not UACS fund clusters (01–07), which fits a GOCC. **No endpoint exists to add or maintain funds**: the three are seeded by a migration, with GET only. | P | `V2_0__accounting.sql:160,175-180`; `V1_2__organization.sql:21-31`; `organization/internal/OrgController.java:78`; `accountspayable/internal/PayablesDocuments.java:80` |
| Accounts allowed per fund | There is no account×fund restriction (e.g. Prizes Payable only in the Prize Fund). Posting rules can be fund-specific, but a manual journal can post any account to any fund. | P / D | `accounting/AccountDetermination.java:7-14` |
| UACS sub-object (10-digit) | Supported as a child account (by the hierarchy) under an 8-digit account that is then made a summary account. This works if PCSO wants it. | C / D | CL-108(b) |

### 2.2 Chart import

| Check | What the system does | Status | Evidence |
|---|---|---|---|
| Bulk load of a chart | The ACCOUNTS import has columns code, type, name, parent_code, postable, control_account, subledger_type, effective_from and reason. A parent may be an earlier row. Every row is validated, and the whole file goes to IMPORT approval and is committed all-or-nothing. | C | `accounting/internal/AccountingImports.java:230-307`; `imports/internal/ImportService.java:40-41` |
| A real GOCC chart ready to load | The COA Circ. 2020-002 chart (1,332 rows, 1,140 postable) is in import layout. No migration loads a chart. | C (data) / D (to verify) | `docs/samples/coa-chart/chart-of-accounts-2019.csv`; `docs/samples/coa-chart/README.md`; CL-108(a,d) |
| Import of updates (rename, deactivate, re-parent) | Not possible: the import only creates, and existing codes are rejected as duplicates. A COA chart revision means changing accounts one by one. | **G** | `AccountingImports.java:286-294` |
| Import of normal balance, contra and description | No columns exist for them, which follows from the master gaps above. | G | `AccountingImports.java:259-267` |

### 2.3 Financial statement line mapping (`rpt`, financialreporting)

| Check | What the system does | Status | Evidence |
|---|---|---|---|
| FS formats are data, not code | `rpt.statement` and `rpt.statement_version` hold layouts as JSON with HEADER, ACCOUNTS and TOTAL lines. Layouts are effective-dated and maker-checker approved (SoD check). No COA format is seeded (CL-010). | C | `V2_4__financial_reporting.sql:1-35`; `financialreporting/internal/StatementService.java:95-151` |
| Account→line mapping by group | An ACCOUNTS line maps account codes and includes all their descendants, so mapping RCA groups such as 101 or 10605 works. | C | `StatementLayout.java:34-36,110-113`; `StatementService.java:194-207` |
| SFP | BALANCE basis gives closing balances, with `negate` for credit-normal lines. | C | `StatementLayout.java:25-27`; `StatementService.java:202-210` |
| SFPerf | ACTIVITY basis gives year-to-date movement. | C | same |
| SCF | CASH_FLOW basis uses the direct method by counterpart, with the cash accounts in approved config `fr.cash-accounts`. The codes are validated to exist. | C | `V4_8__financial_reporting_bases.sql:1-7`; `StatementService.java:217-235`; `CashAccountsValidator.java` |
| SCNAE / SCE | Lines can mix OPENING, ACTIVITY and CLOSING bases. | C | `StatementLayout.java:16-19,25` |
| Completeness | Unmapped accounts with balances are listed in the report. | C | `StatementLayout.java:122-128` |
| Integrity of a proposed mapping | The layout check does **not** confirm that mapped account codes exist. It also does **not** catch an account mapped to two lines on the same basis (double counting, e.g. mapping 10605 and 10605021 separately). | **G** | `StatementLayout.java:47-91`; `StatementService.java:105` |
| Comparatives, per fund | Supported: compare-years and fund filter. | C | `StatementService.java:158-191` |
| Prescribed COA/GOCC FS formats loaded | Not loaded, by design. | D | CL-010 |
| R7 Closing via Revenue/Income and Expense Summary | Year-end posts one journal that closes INCOME and EXPENSE straight to the single configured equity account (`accounting.year-end-equity-account`). There is no intermediate step through 30301020 followed by a transfer to Retained Earnings 30701010 (or 30101010). The net result is the same, but the RCA's two-step closing is not reproduced. | P / D | `accounting/internal/YearEndService.java:22-31,104-106,143-170` |

### 2.4 Demo and test data

| Check | Result | Status | Evidence |
|---|---|---|---|
| Demo loads a real chart | It loads the GOCC CSV, an identical copy at `backend/src/test/resources/localportal/chart-of-accounts-2019.csv`. | C | `docs/samples/coa-chart/README.md`; increment-44 |
| Demo account codes are RCA codes | All 86 distinct 8-digit literals in `backend/src/test/java/localportal/*.java` exist in the GOCC chart, e.g. 10102020, 30101020, 40201990, 50203010, 10101030. There are no "1-01" placeholder codes left in the demo. | C | `backend/src/test/java/localportal/DemoData.java:131-146` |
| Demo FS layouts | Only a demo cash-flow layout is seeded (`StatementTestSupport.demoCashFlow`). There is no demo SFP, SFPerf or SCNAE on the RCA groups. | P | `DemoData.java:141-144` |
| Integration tests | Their own synthetic accounts, by design. | C (n/a) | increment-44 §2 |

### 2.5 Hard-coded account codes in main (non-test) code

| Location | What | Breaks the project rule? |
|---|---|---|
| — | No posting, validation or report logic in `backend/src/main/java`, `backend/src/main/resources` (SQL, yml) or `frontend/src` contains an RCA account code. All posting goes through `AccountDetermination` (approved, effective-dated rules by event, role, fund and subtype). No code-prefix logic (`startsWith("5")` and the like) exists. | **No — Compliant** |
| `accounting/internal/JournalDocuments.java:102-104`; `accountspayable/internal/PayablesDocuments.java:202-204` | `sample()` preview data for the JEV/DV print templates uses "5-02-03-010", "1-01-02-020", "2-02-01-010" and "2-01-01-010" in dashed display format. | No, it is only for template preview. Low: the format differs from the 8-digit codes the system stores. |
| `accountspayable/internal/ApConfigValidator.java:39`; `accounting/internal/FxRevaluationService.java:236,239`; `financialreporting/internal/CashAccountsValidator.java:34` | The error-message examples `["1-99"]` and `["1-01"]` are leftover placeholder codes. | No. Cosmetic: change them to RCA-style examples (e.g. `["10102020"]`). |
| `budget/internal/BudgetReports.java:351` | The error-message example `{"PS":["501"],"MOOE":["502"],"CO":["1"]}`. The real class map is config. | No, and it already matches the RCA. |
| `V1_2__organization.sql:28-31` | Funds OPERATING, CHARITY and PRIZE are seeded. | Not an account code, but the fund list is fixed by migration with no maintenance screen (see 2.1). |

## 3. Counts

From the 34 rows of tables 2.1–2.4 (rows with two statuses are counted by the first):

| Status | Count |
|---|---|
| Compliant | 20 |
| Partial | 8 |
| Gap | 5 |
| PCSO decision (primary) | 1 (plus 7 rows with a secondary PCSO decision: CL-010, CL-108) |

Hard-coded account codes in main code: **none** in logic, with 2 sample-preview spots and 4 message examples that are cosmetic.

## 4. Prioritized gaps

1. **High: normal balance and contra not modelled.** Add an effective-dated `normal_balance` (DR/CR) to `account_version`, defaulting from the type and overridable for contra accounts. Optionally add a `contra_of` link. Use it for abnormal-balance warnings in the trial balance and close, for the Dr/Cr display of contra lines, and add it as an import column. `Account.debitNormal()` is dead code today (`AccountingEntities.java:68-71`).
2. **High: no account-code structure validation.** Add a configurable code mask (approved config, e.g. levels 1/3/5/8/10 digits) and check on create, change and import that the code length matches a level, that the child code starts with the parent code, and that the first digit matches the type. Today this is checked only in a test of the sample file.
3. **High: FS mapping integrity.** On proposing a layout, reject account codes that do not exist on `effectiveFrom`. Reject, or warn about, an account covered by two ACCOUNTS lines on the same basis, including overlap through ancestry (double counting).
4. **Medium: the chart import cannot update.** Support CHANGE rows (title, parent, active, effective date) in the ACCOUNTS import, or add a second import type, so a COA chart revision such as Circ. 2020-002's renames and deletions can be loaded as one approved batch. Optionally add an old→new conversion map for the audit trail.
5. **Medium: RCA description field.** Add a separate long `description` (debit/credit guidance) beside the title, versioned and importable. Today title and description share one 1,000-character field.
6. **Medium: fund master is fixed.** Add maker-checker maintenance for `org.fund` so PCSO can add the Printing Cost Fund (CL-011) or other funds without a migration. Consider an optional account×fund applicability rule.
7. **Medium (PCSO decision): two-step closing.** Optionally close revenue and expense to Revenue/Income and Expense Summary (30301020), then transfer to Retained Earnings or Accumulated Surplus as the RCA describes. This needs a second config key.
8. **Low: explicit level.** Store or derive a level number and name (Class/Group/Sub-group/GL/Sub-object) for reports and for "the five levels as defined by PCSO".
9. **Low: demo statements.** Seed demo SFP, SFPerf and SCNAE layouts on the GOCC chart groups so the mapping can be shown end to end. This is demo data only, not production.
10. **Low: cosmetic examples.** Replace the "1-99" and "1-01" examples in validator messages, and consider showing the template samples in the stored 8-digit form.

PCSO decisions still open: which chart (CL-010; the GOCC RCA per Circ. 2020-002 is the likely answer, not the NGA GAM Vol III), checking the transcription, sub-accounts, control accounts and adoption date (CL-108), and the prescribed FS formats and closing method.
