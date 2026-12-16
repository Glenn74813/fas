# Questions for PCSO

**PCSO Financial Accounting System (FAS) · 28 October 2026**

The FAS is built and tested. Where PCSO had not yet given a rule, the system holds the rule as a setting PCSO approves,
or runs on a default described below, so nothing has to be rebuilt when the answers come. These questions collect
every open item of the clarification register (`docs/phase0/L-clarification-register.md`), brought up to date and
grouped by the office that should answer. Each question gives its register number, for example (CL-011).

**★ = needed before go-live.** The others can be answered during UAT.

Please answer in writing. Where a question asks for a rate, a list or a format, please attach the source document
(circular, board resolution, memorandum or sample).

---

## 1. Legal, BAC and project management

1. ★ Which provisions of the PCSO Charter, board resolutions and internal policies govern fund allocation,
   approvals and disbursements? Please send copies. (CL-002)
2. ★ TOR 27.1.7 requires "the latest commercial versions" of all components. The system runs on Java 21 and Spring
   Boot 3.5. Please confirm in writing that this satisfies 27.1.7. Spring Framework 6.2 has two advisories without an
   open-source fix, which we have waived until 31 January 2027. Do you approve a move to Spring Boot 4 before then,
   or a commercially supported 6.2 line? (CL-004, CL-080)
3. TOR 27.1.8, 27.7.11 and 29.1 require perpetual licences, while 27.1.2 mentions SaaS and subscription models.
   Please confirm that perpetual licensing is mandatory and that 27.1.2 is for information only. (CL-044)
4. TOR 3.4 gives a **four-year** warranty for COA-required changes, while 30.1–30.2 give **three years**. Which
   applies? Does TOR 26.8.2 (BIR updates at no cost) run beyond the warranty? (CL-049)
5. ★ Is there one acceptance at month 8 (production), or a phased acceptance up to the last branch in month 20?
   Which deliverables trigger the Capital Outlay payment? (CL-053)
6. ★ Rollout (TOR 29.6):
   - Is our grouping of about four sites per two-week slot correct?
   - When are the NCL and STBR departments trained?
   - Who names the seven "[New Branch]" slots?

   (CL-045)
7. Please send the templates or contents expected for the "Participation Manual" and the "Evaluation Manual".
   (CL-043)
8. Please send any bid bulletins or amendments to the TOR, and confirm that the narrative Schedule of Requirements
   (sections I–XVI of the earlier bidding document) is still current. (CL-001, CL-055)
9. ★ Prizes: what is the legal basis and the claim period for forfeiting unclaimed prizes, per game if it differs?
   How are forfeited prizes accounted for, for example as a transfer from the Prize Fund to the Charity Fund, and
   when? (CL-026, CL-073)
10. ★ LGU shares from the Charity Fund (TOR 11.5): what are the legal basis and the computation (base, percentage,
    distribution by area, municipality or province), the LGU payee list with bank details, and the approval chain?
    (CL-048)
    *Default built (Inc 87):* EO 357 s. 1996 for lotto: 5% of the Charity Fund share of the outlet's sales to a
    city, or 3% to a municipality and 2% to its province; for STL, the 2020 Revised IRR (10% city or municipality,
    5% province). One computation a month, approved by a second person, then one voucher per LGU. PCSO confirms the
    base (net or gross Charity share), the rates, the payout period (EO 357 says semestral), and the LGU list and
    outlet assignments; each is a setting (ap.lgu-shares) or master record PCSO can change.
    *Demo built (Inc 101); PCSO may replace:* an approved demo `ap.lgu-shares` (proposed and approved by two people)
    covering every game in the demo (lotto EO 357, STL IRR, the lotto rates applied to digit games and keno), with ten
    NCR cities, a municipality and its province as demo LGUs and every outlet assigned.

## 2. ICT and information security

11. ★ Please send the PCSO Secure Coding Policy and your standards for patching, logging and sessions. (CL-003)
12. ★ Hosting: cloud (provider and region), PCSO data centre or hybrid? Which secrets store, file storage,
    monitoring/SIEM and container platform are approved? (CL-007)
13. ★ SQL Server:
    - Confirm the version (SQL Server 2025 is used in all tests) and the licensing model.
    - Confirm the HA topology.
    - Are SQL Server Enterprise, operating-system and other third-party licences within the PHP 180M ABC?
    - Is Azure Arc acceptable for Entra sign-in to an on-premises SQL Server (TOR 27.6.3)?

    (CL-005)
14. Must a second identity provider (SAML, LDAP) work at go-live, or is the capability enough? Sign-in uses Entra
    ID. (CL-006)
15. ★ Please give a test app registration in PCSO's Entra tenant, with MFA, so that sign-in can be tested against
    the real tenant. (CL-080)
16. ★ Performance (TOR 27.6.1, 27.3.13, 27.6.20):
    - concurrent users;
    - transactions per hour, and the peak on draw days;
    - largest file sizes;
    - report response targets;
    - RPO and RTO;
    - backup windows;
    - yearly growth.

    How is the 99.5% uptime of TOR 30.3 measured (window, exclusions, planned maintenance)? The load test uses our own
    assumptions until then. (CL-038, CL-106)
17. ★ Digital signatures (TOR 27.5.11–27.5.12): what is PCSO's current solution (for example PNPKI, tokens or an
    HSM)? Does "all transactions" mean every approval, or specific documents such as DV, check, JEV, PO and IAR?
    (CL-039)
18. Session timeouts: idle (30 minutes today) and absolute. Is there a policy for exceptions to segregation of
    duties? (CL-008)
19. ★ Which malware scanner is approved for uploads? ClamAV is supported, and uploads are refused until a scanner is
    configured. (CL-042)
20. E-mail and SMS: which SMTP relay? Who procures the SMS gateway and registers the sender ID, and who pays its
    recurring cost? (CL-041)
    - Our position: the SMS gateway licence and the recurring messaging cost for the contract term are covered in
      our bid price (TOR 8.2); we assume no price in FAS. Please confirm the provider and sender ID registration,
      and the monthly SMS quota PCSO wants.
    - FAS side (increment 83): the gateway is set in the server's environment (FAS_SMS_* variables; the delivery-report
      token in FAS_NOTIFICATIONS_SMS_DLR_TOKEN), never on a screen. The contracted price per SMS segment, the
      monthly quota, its alert level and whether SMS stop at the quota are approved settings. The SMS usage and cost
      report (Notification delivery) gives the monthly totals by office for budgeting.
    *Demo built (Inc 100); PCSO may replace:* an approved demo provider profile, "SMS gateway provider (demo)", at ₱0.50 per 160-character part, a monthly quota of 2,000 parts, a monthly SMS budget of ₱600.00 (`notifications.sms.monthly-budget`) and an alert at 80%. The simulated sender returns delivery receipts; the usage and cost report shows each month against the budget by office, and administrators are alerted in the bell at 80% and when the budget is used up. All are settings PCSO may change.
21. Which FAS events do other PCSO systems need, and over which channel? Signed webhooks are ready, but nothing is
    subscribed until each system has an interface agreement. Are the retry defaults acceptable (10 attempts, from 1
    minute up to 6 hours)? (CL-080)
22. Which browsers must be certified? The tests run on Chromium; Edge, Firefox and Safari need your supported list
    and test machines. (CL-080)
23. Security defaults, to confirm:
    - Rate limits: 600 requests and 120 changes per user per minute. Does the reverse proxy also limit?
    - Alerts: 5 failed sign-ins or 10 denied actions within 15 minutes.
    - Only the Treasurer may reveal full bank account numbers, and each reveal is audited. Should TINs also be masked?
    - How long are the error and transaction logs kept?
    - Which PCSO accounts are mapped to the four database roles (fas_migrator, fas_app, fas_readonly, fas_auditor)?

    (CL-085)
24. System clients:
    - Which systems will call the FAS API, and with API keys or Entra client-credential tokens?
    - Is 365 days the right maximum key life?
    - Does a new key need a second approval?

    (CL-104, CL-106)
25. Must integrations always send an Idempotency-Key, so that a retried request is not processed twice? (CL-100)
26. Backups: weekly full, daily differential and 15-minute log backups, with an off-site copy and a test restore every
    week (`docs/ops/backup-and-recovery.md`). Does this meet PCSO's RPO/RTO? (CL-106)
27. Which accessibility standard applies (for example WCAG 2.1 AA), and who performs the manual audit? (CL-103)
28. The property activity page refreshes every 10 seconds. Is that "real time" enough? Pivot tables and charts are
    built into the FAS; does PCSO expect a separate BI product? (CL-105)
29. Who is PCSO's Data Protection Officer, and what is the privacy impact assessment process? How is claimant data
    from CSIS classified? (CL-009)

## 3. Accounting

30. ★ **Chart of accounts.** The chart from `docs/chart.pdf` (COA Circular 2020-002, Annex A, the chart for government
    corporations updated in 2019) is ready to import, with 1,332 accounts.
    - Please check our transcription against the signed circular; it was read from a scan.
    - Does PCSO use sub-accounts of its own below the 8-digit accounts?
    - Which accounts are kept by subledger (today only Accounts Payable by supplier and Receivable-Collecting
      Banks/Agents by agent)?
    - From what date does the chart apply?

    (CL-010, CL-108)
31. ★ Which COA circulars set the financial statement formats, the semi-expendable threshold and depreciation
    (method, residual value, useful lives)? (CL-010)
32. ★ **Funds.** Are Operating, Charity and Prize separate self-balancing funds in one ledger? Is Printing Cost a fund,
    a sub-fund or a cost centre? It is a cost category within a fund today. (CL-011, CL-087)
    *Demo built (Inc 102); PCSO may replace:* every game has an approved demo ratio table (`rev.allocation-rules`) on the RA 1169 base of 55/30/15 with demo variations and its authority shown: lotto, digit games (60/25/15), STL (50/30/20) and instant tickets (50/35/15); Printing Cost stays a 3% category within the Operating Fund share. The ratios drive the revenue allocation postings and are listed in the breakdown of fund transfers of collections.
33. ★ **Periods.** There are 12 months plus PCSO's number of adjustment periods (at least 15 in all, TOR 5.1). To
    confirm:
    - Adjustment periods share the last month's dates.
    - A soft-closed period accepts only manual, imported and reversal journals, by a holder of the special
      permission.
    - Journals made by a module are reversed only by cancelling their source document.
    - The fiscal year is the calendar year.
    - May hard close be blocked while a subledger is not reconciled? (Built: the closing checklist stops a close while
      an item is not met unless the Chief Accountant or Controller overrides it with a reason.)
    - A document dated in a closed month: refuse it (the default) or post it to the first open month? This is the
      approved setting accounting.closed-period-posting.
    - Purposes of the adjustment periods (13 year-end, 14 COA audit after the AAR, 15 closing entries, as built)?

    (CL-012, CL-056)
34. Journal numbers come from one series (for example JEV-2026-000001), reset yearly. Does PCSO need separate series
    per fund, journal type or office? (CL-057)
    *Demo built (Inc 102); PCSO may replace:* JEVs are numbered per fund and book of original entry, restarting every month (setting `accounting.jev-numbering`, series JEV_FUND_BOOK: e.g. JEV-CF-GJ-2026-12-0001 for the Charity Fund's first General Journal entry of December; CRJ, CDJ and CKDJ for the cash books, MF for a journal in several funds). Monthly or yearly reset and the format are settings; the gap report lists every fund, book and month.
35. ★ Year-end:
    - Which equity account receives the year's net result? The demo uses Retained Earnings/(Deficit).
    - Is closing per fund and office, as built, or per fund only?
    - May a closed year ever be reopened? As built, after the closing entries the adjustment periods not hard-closed
      still take late and COA audit adjustments (closed again automatically); once every period is hard-closed, a
      period reopens only through an approved reopening request.

    (CL-059)
36. Rounding: half-up or half-even, for taxes and for fund allocation? Shares are rounded to centavos, and the
    difference goes to the largest share. (CL-014)
37. ★ Please send the formats of the Statements of Prize, Charity and Operating Fund Utilization and the Printing
    Cost Fund report, and samples of the reports you produce today. (CL-017, CL-082)
    Built meanwhile (increment 81): the three fund utilization statements in a default format based on the charter
    (RA 1169 Sec. 6 as amended by BP 42: 55% / 30% / 15% of net receipts; unclaimed prizes revert to the Charity
    Fund) and the COA chart for government corporations: fund balance at the start, allocation, utilization by
    purpose (prizes; medical assistance, mandated contributions such as PhilHealth under RA 11223, donations;
    operating expenses by class), fund balance at the end, and the share received against the legal share. PCSO's own
    format can be loaded without code: approve a statement layout named FUND_UTIL_PRIZE, FUND_UTIL_CHARITY or
    FUND_UTIL_OPERATING (it replaces the default from its effective date); the legal shares and allocation accounts
    are setting fr.fund-utilization. Please confirm the lines and the accounts behind them.
    *Demo built (Inc 101); PCSO may replace:* the transmittal slip prints in an approved PCSO-style demo layout (agency
    header, form number, transmitted/noted/received signatures, copy distribution); the fund utilization statements run on
    the demo's approved settings.
    *Demo built (Inc 102); PCSO may replace:* the three fund utilization formats are approved demo statement layouts (FUND_UTIL_PRIZE, FUND_UTIL_CHARITY, FUND_UTIL_OPERATING) with the demo fund utilization setting, so no report runs on the unapproved default. PCSO replaces them by approving its own layout versions.
38. Financial statements:
    - Is the direct-method cash flow statement (as built) the one COA requires, or must the indirect reconciliation
      also be shown?
    - Which accounts are cash and cash equivalents?
    - The statement of changes in equity is one column today. Please send the COA matrix layout.
    - Do comparatives use the current layout?
    - What are the rules for eliminations between funds?

    (CL-082)
39. Foreign currency:
    - Which rate source (BSP reference rate, or a bank's buying or selling rate), and is one rate per currency per day
      enough?
    - Which accounts are not revalued (non-monetary)?
    - Which accounts take unrealized gains and losses?
    - Revaluation is cumulative, not reversed each month. Confirm.

    (CL-013, CL-092)
40. Inter-branch:
    - Which reciprocal accounts are used (the demo uses Due from Regional/Branch Offices and Due to
      Central/Home/Head Office)?
    - Which unit types keep their own books?
    - Do inter-branch entries need journal approval? They post at once today.
    - Is the consolidated trial balance per fund or for all funds?

    (CL-091)
41. Cost allocation:
    - What are PCSO's cost pools, bases (floor area, headcount, a cost account) and targets?
    - Are pools across several accounts or funds needed, or step-down allocation?
    - Should runs happen automatically at period end?

    (CL-018, CL-093)
    *Demo built; PCSO may replace:* demo cost pools and bases are approved and run in the demo (Inc 28, Inc 101 review);
    the late-delivery penalty part of CL-018 is answered by the approved demo rule (see 46).
42. ★ Approval matrices: the levels per document type (up to five, TOR 23.4), amount bands, signatories, time
    limits and escalation. Who is the "principal signatory" of TOR 15.17? (CL-016)
43. Numbering formats for JEV, DV (per fund?), receipts, PR, PO, IAR, RIS, PAR, ICS and property numbers. Do they
    reset per year or per branch? (CL-019)
44. Suppliers:
    - Is a TIN of 9 digits plus a 3- or 5-digit branch code right for all payees, including individual claimants and
      foreign suppliers?
    - What are the tax categories?
    - Is one payable account per supplier enough?

    (CL-060)
45. ★ Three-way match:
    - What are the price and total tolerances? None is set, so amounts must match exactly.
    - Which accounts take AP clearing, price variance and purchase discounts?
    - Which Department Manager approves matched invoices, and at what amounts?
    - May an exception be approved as is, with a credit memo to follow?
    - Does the clearing entry post on the approval date (as built) or on the invoice date?

    (CL-018, CL-076)
46. ★ Requests for payment and other AP items:
    - What is the late-delivery penalty: rate, grace days and cap, on the late delivery's value or on the undelivered
      portion? To which income account?
    - Which documents are required per kind of payment?
    - Who approves requests?
    - Are accruals reversed at month start, or settled by vouchers (as built)?
    - Please send the transmittal slip format.

    Built meanwhile (increment 89): until PCSO approves its rule, the late-delivery penalty follows the IRR of RA 12009
    (GPPB Resolution No. 02-2025), Sec. 71.1.4: one tenth of one percent of the cost of the delayed goods per day, the
    delivery period counting approved time extensions, and rescission possible at ten percent of the contract price;
    extensions are recorded per PO and approved by another officer. Documents per kind of payment follow COA Circular
    2012-001 (goods, repairs, infrastructure, services, utilities, rent, travel, petty cash, remittances) until PCSO
    approves `ap.claim-types`; a request is refused until complete. Transmittal slips are numbered TS-year-number and
    printed in a default format (DV, date, fund, payee, particulars, amount, attachments, receipt) that PCSO may replace.
    Please confirm the penalty rule (or a stricter contract rate), the checklists, and the slip's layout.

    *Demo built (Inc 101); PCSO may replace:* approved demo settings are in force, each proposed by one person and
    approved by another: the RA 12009 IRR penalty rule (`ap.late-delivery-penalty`) posting to 40202230 Fines and
    Penalties - Business Income, shown on a demo voucher that deducts P750.00 for a 25-day delay; fifteen kinds of claim
    with their COA Circular 2012-001 documents (`ap.claim-types`: goods, repairs, infrastructure, consultancy,
    professional and general services, salaries, travel, prizes, charity and medical assistance, utilities, rentals,
    cash advances, petty cash, remittances), now required on every request and voucher; and a PCSO-style transmittal
    slip layout.

    (CL-017, CL-018, CL-086, CL-096)
47. Returns of goods already invoiced or paid need a debit memo or supplier receivable, which is not built. Is it
    needed? (CL-077)
48. Validation rules (user-defined checks without code) now work on 24 kinds of record: journals (manual and those
    posted by modules), vouchers, payment requests, checks, receipts, petty cash, fund transfers, bills, customer
    payments, customers, suppliers, agents, receivables, remittances, employee advances and liquidations, purchase
    requests and orders, receiving reports, issues, fixed assets and budget lines (increment 68). Which rules does PCSO
    want in force? Should some rules only warn? Who may propose them? (CL-102)
49. Ad hoc reports cover journal lines, vouchers and agents' receivables. Which other records are needed
    (collections, checks, budget)? Do exports need approval? Who may share saved reports? (CL-101)
50. Each module's statuses are mapped onto one common lifecycle, and a document's history is read from its approvals
    and the audit trail. Is a separate status-history table per document type also required? (CL-097)
51. ★ Data migration: which legacy systems, how much history, what cut-over date, and which open items move?
    (CL-046)

## 4. Tax

52. ★ Under the Ease of Paying Taxes Act, which document does PCSO issue for each transaction (sales invoice,
    service invoice, acknowledgment receipt, collection receipt)? What is the "e-acknowledgment receipt"? Today, bill
    payments get an e-acknowledgment receipt and cash sales an e-invoice. At the cashier, PCSO lists which natures of
    collection are not sales (setting cash.collection-rules): their receipts print as acknowledgment receipts. Which
    natures are they? Must the counter also take card or bank-transfer payments? (CL-021, CL-079)
    *Inc 87:* the BIR returns of withholding are produced from approved vouchers (see 55); PCSO confirms the forms.
    *Demo built (Inc 101); PCSO may replace:* the cashier's natures of collection that are not sales are an approved
    demo setting (`cash.collection-rules`), and the withholding table behind the returns is an approved demo version.
    *Demo built (Inc 102); PCSO may replace:* the counter takes card payments (brand, last 4 digits only, never the full number; terminal ID and approval code) and bank transfers (bank or e-wallet, reference, date and the PCSO account credited) beside cash and checks, with split tenders. Card payments wait in an Other Receivables account until the acquiring bank's settlement posts the net to the bank and its fee to Bank Charges; transfers post straight to the account credited; neither goes on a deposit slip. Enabled by the two demo posting rules (COLLECTION CARD_CLEARING and CARD_FEES).
53. ★ Is PCSO covered by BIR EIS? For which transactions, from when, and with which API and schema? Who requests the
    BIR onboarding and sandbox credentials? The EIS link is a simulator until then. (CL-023)
54. ★ Which BIR registration applies to the system (CAS PTU or the current acknowledgment certificate), who files,
    and when relative to go-live? (CL-024)
    *Built (Inc 87):* the system produces 0619-E/F, 1601-EQ/FQ, 1604-E, 1600-VT/PT figures, the QAP alphalist (DAT
    and CSV), BIR 2307 per voucher and Form 2000 for DST, for the CAS registration file. PCSO confirms who files.
    *Demo built (Inc 101); PCSO may replace:* the demo runs with a demo BIR registration (Acknowledgment Certificate and
    permit numbers marked demo) and approved tax settings.
55. ★ What is PCSO's tax status per transaction type (VAT, exemptions, expanded and final withholding, DST)? Which BIR
    returns and attachments must the FAS produce? Which remittance reports go to other agencies (for example GSIS,
    SSS, Pag-IBIG, PhilHealth, LGUs), and in which formats? (CL-025, CL-051)
    *Default built (Inc 87):* withholding of 1% goods, 2% services, 5% rentals and 5%/10%/15% professional fees
    (RR 2-98 as amended by RR 11-2018), 5% VAT withheld by government (NIRC Sec. 114(C), RR 4-2021) and 3%
    percentage tax for non-VAT payees (Sec. 116), exemptions by approved certificate. Remittance reports for BIR,
    GSIS, Pag-IBIG, PhilHealth, SSS, LGUs and other agencies list each amount withheld with the columns set in
    ap.remittance-agencies (CSV). PCSO confirms the ATCs and accounts it uses, each agency's upload layout (the
    alphalist DAT must be checked against the BIR Alphalist Data Entry validation module), and whether 2550Q applies.
    *Demo built (Inc 101); PCSO may replace:* an approved demo withholding table with the BIR ATCs (WC158/WI158 goods,
    WC160/WI160 services, WC100/WI100 rentals, WI010/WI011/WC010/WC011 professional fees, WV010/WV020 VAT and WB080
    percentage tax withheld) and its posting rules to Due to BIR, and approved demo remittance agencies and fund
    prefixes. Tax settings shows every setting as approved, none as a default.
56. ★ Withholding taxes: please send the ATCs PCSO uses with their rates, bases (gross or net of VAT), rounding,
    supplier categories and any thresholds or exemptions. Please also send PCSO's registration as withholding agent
    and its authorized signatory. (CL-061, CL-084)
    *Demo built (Inc 101); PCSO may replace:* see 55; the demo withholding agent and signatory are approved demo values.
57. BIR Form 2307 follows the September 2005 template you supplied. Must a later revision be used? Is the income
    payment dated by the voucher date or the payment date? (CL-084)
58. ★ DST on "monthly retail receipts" (TOR 11.4): which receipts, legal basis, rate, and who files? (CL-050)
    *Default built (Inc 87):* NIRC Sec. 190 as amended by RA 10963: P0.20 on each ticket costing up to P1, plus
    P0.20 for each further peso or fraction (P4.00 on a P20 lotto ticket), on the month's uploaded sales by game,
    filed on BIR Form 2000 within five days after the month (Sec. 200(B)); approved by a second person, then one
    voucher to the BIR. PCSO confirms the ticket prices per game, the base, the due date and the accounts (ap.dst).
    *Demo built (Inc 101); PCSO may replace:* an approved demo `ap.dst` with a ticket price for every game in the
    demo (lotto P20, digit games and keno P12, STL P10, instant P20), approved by a second person.
59. A number that is spoiled after issue (print failure, BIR rejection) is voided with a reason and never reused.
    Does BIR accept this? Does gap-free numbering also apply to receipts, DVs and JEVs? Cashier's receipts are numbered
    per fund and office: must each cashier have their own series? (CL-022)
    *Demo built (Inc 102); PCSO may replace:* the Head Office's receipts are numbered per cashier (setting `cash.receipt-numbering`, kept per office: series AR_CASHIER, e.g. AR-OPERATING-HO-C01-2026-00001), each demo cashier (Leo C01, Rod C02) on a series of their own; other offices keep one series per fund and office.
60. ★ Are BIR credit and debit notes required for e-invoiced bills, rather than cancelling and re-billing (as
    built)? (CL-079, CL-090)
61. ★ Please send the tax table, PCSO's seller registration (TIN, registered name, address, branch code), and whether
    real-time EIS reporting is mandatory. (CL-079)

## 5. Treasury

62. ★ Which banks hold PCSO's accounts? For each bank, please send:
    - the Positive Pay format or API;
    - the LDDAP-ADA format;
    - the statement format (MT940, BAI2, a CSV layout or an API).

    Generic CSV files are used until then. (CL-031, CL-032, CL-062, CL-065)
63. Checks:
    - Pre-printed or blank MICR stock? Which check printers? Has each bank approved its layout?
    - After how many days is a check stale, and to which account does it go?
    - Do signatories depend on the amount? Two signatures are required today.
    - Is a check posted when prepared (as built) or when released?

    (CL-036, CL-063)
64. Bank reconciliation:
    - Are amount or date tolerances needed, or one deposit matched to several lines?
    - Who reviews each reconciliation (the Chief Accountant or Treasurer today, one step)?
    - Must a reconciliation balance to zero before it is completed?

    (CL-065, CL-094)
65. Collections: do cashiers need sessions with a cash count and turnover? This is not built. Are receipt
    cancellations allowed on the same day only? (CL-064)
66. Petty cash: what are the maximum per voucher, the replenishment threshold, the allowed expense accounts and the
    liquidation period? (CL-066)
67. Which vouchers may be paid in cash, and up to what amount? From which cash-on-hand account? (CL-084)
68. The cash forecast counts open orders of payment, unpaid bills, agents' receivables and approved vouchers. Should
    it also project expected lottery sales, payroll and remittances? (CL-084)
69. Please define the "Float" and "Not-on-Us" reports and their data sources. Item 11 of TOR 10.1.14 runs two titles
    together; both are built (the per-user check time monitoring and COA's Cash Receipts and Deposits Record,
    App. 29). Please confirm nothing else is meant. (CL-028, CL-054)
    *Demo built (Inc 102); PCSO may replace:* the per-user check time monitoring runs against an approved demo target (see 70).
    *Demo built (Inc 183, TOR 25.1.10); PCSO may replace:* the AR "float and Not-on-Us" report runs on demo definitions in the
    setting `ar.float-policy` (Settings › AR and write-offs › Float and Not-on-Us definitions). **Float**: an agent's remittance
    the depository bank has credited but not yet cleared, with its days in float; checks stay in float until the bank's
    clearing advice is recorded. **Not-on-Us**: paid through a bank other than the depository bank of the PCSO account (a
    check drawn on another bank, an InstaPay or PESONet transfer). Clearing periods: checks on other banks 1 banking day,
    on-us checks the same day (PCHC Check Image Clearing System; returns by the next banking day, BSP Circular No. 705
    s. 2010), InstaPay at once, PESONet the next banking day (BSP Circular No. 980 s. 2017). Please confirm the modes of
    payment in the banks' e-payment/ONCOLL reports (demo: ONCOLL, EPAY, CHECK, INSTAPAY, PESONET), whether the banks can
    report the drawee bank and the clearing or return of each check in the file (today recorded by hand from their
    advices), and the ageing columns wanted (demo: 0–1, 2, 3–5, over 5 days).
70. Should the check-preparation time report count business hours, and against what targets? (CL-083)
    *Demo built (Inc 102); PCSO may replace:* the target is an approved demo setting of 24 working hours (`checks.preparation-sla-hours` 24, `checks.preparation-sla-basis` WORKING_HOURS): office hours on working days by the approved workflow calendar. Two demo checks whose vouchers waited six days show as over the target.
71. Online payments: which gateways (bank or aggregator), with their APIs and callback signing? Who may create payment
    links and refunds? Bills only, or also receivables and collections? A simulator is used until then. (CL-040,
    CL-107)

## 6. Finance, revenue and gaming operations

72. ★ **Revenue allocation:** please send the ratio of each fund and category for every game, with its legal basis.
    Nothing is assumed. Are agents' deductions (for example commission) borne by every share pro rata, or by one
    share? (CL-011, CL-067)
    *Demo built (Inc 102); PCSO may replace:* see 32: an approved demo ratio table for every game with its authority; deductions borne by the Operating Fund.
73. ★ Please send the interfaces of the lottery systems: sales, advance sales, agent master, remittances, e-payments
    and ONCOLL. For each, the system and owner, the file layout or API, and sample files with control totals. Do sales
    arrive per draw or per day? (CL-033, CL-069)
    *Demo built (Inc 100); PCSO may replace:* a working lottery sales feed (Integrations › PCSO system feeds) pulls one message per business day in a published demo JSON/CSV format (sales per outlet, game and draw, advance sales, prizes; record count and control total), from a built-in simulator behind the same adapter as an HTTPS endpoint. Sales and prizes become sales and prize uploads for approval; duplicates are skipped, failures wait in a rejected queue, and each run reconciles counts and totals. PCSO's endpoint and layout replace the simulator in the feed's settings.
    *Demo built (Inc 181); PCSO may replace:* for files the provider sends instead of the feed, a demo file layout PCSO-LTY-1 for sales (drawn and advance, with a D/A flag), remittances (e-payment / ONCOLL) and the agent master file (add, change, deactivate, reactivate, with an effective date): a header with the provider, business date and file sequence number, the records, and a trailer with the record count and control total in centavos, fixed width or CSV (`docs/samples/lottery-files`, Imports › Lottery provider files). Each file is checked as a whole (a file number loads once; gaps are reported) and becomes a sales, remittance or agent master upload for approval. Agent master changes apply from their effective date with a history per agent; advance sales may be for draws up to 30 days ahead (demo setting `rev.advance-sales-max-days`). The provider's approved specification replaces the layout.
74. ★ Remittances:
    - How are short and excess remittances distributed: pro rata, oldest first, or by fund priority?
    - Should an agent's credit be applied automatically to later dues? This is not built.
    - What is the residual balance that may be written off as rounding?

    (CL-027, CL-068)
    *Demo built (Inc 182); PCSO may replace:* an approved demo version of the rule for short and excess remittances
    (Settings › AR and write-offs › Distribution of short and excess remittances, labelled "(demo)"): a short remittance
    pays the oldest draw first and shares the partly paid day over its funds in their legal shares; the unpaid part stays
    the agent's receivable and falls under the late remittance penalty. An excess pays the agent's later dues, oldest
    first (so an agent's credit is now applied automatically to later dues), and the rest is kept as the agent's credit
    in the Operating Fund, or is refundable when the agent is no longer active. Basis: the PCSO agency agreement as we
    read it, GAM for GCs Vol. I, RA 1169 Sec. 6. PCSO replaces it by approving its own version; on dates with no
    approved version, short and excess remittances still wait in Exceptions.
75. ★ Penalties and fees on agents:
    - Which penalties exist, with what rates and grace periods?
    - Are they charged once (as built) or recurring?
    - May penalties be charged on penalties?
    - How is a penalty waived?

    (CL-070)
76. ★ Collection letters: please send the dunning and demand letter texts, the ages that trigger each, the
    signatories and the logo. Should letters also be e-mailed? (CL-071)
77. Recalculating posted revenue allocation is done by an approved request per game and sales date, at the ratios
    approved for that date. Is that PCSO's procedure? (CL-095)

## 7. Budget

78. ★ Who may approve an override of a hard budget control, for which items and up to what amount? Which items are
    hard and which soft? Which stages does PCSO use (allotment, obligation, disbursement)? (CL-029, CL-058)
79. ★ Please classify the accounts into PS, MOOE and Capital Outlay. The demo uses examples only. Must the Board's
    approval and resolution be recorded before a budget proposal is approved? (CL-087)
80. What are the definitions of "utilized", "obligated" and "disbursed" in PCSO's budget reports? (CL-087)
81. ★ Employee cash advances: is the budget obligated when the advance is granted, or when it is liquidated (as
    built)? Are there limits per employee, such as no new advance while one is open, and liquidation periods by
    purpose? (CL-072)
82. For which funds must requisitions (RIS) be checked against the requesting office's budget, item by item? (CL-099)

## 8. Procurement (BAC)

83. ★ Does PCSO's own procurement follow RA 12009 and its 2026 IRR? Which modalities apply? Please send the current
    GPPB formats for PPMP, APP, PR and PO. (CL-020, CL-074)
    *Answered by a demo placeholder (Inc 180); PCSO may replace it:* the module follows RA 12009 and its 2025 IRR.
    The PPMP (per end-user office and fund) and the APP (consolidated, total / MOOE / CO) print as of any date in the
    columns of the GPPB forms, in a placeholder layout marked "(demo) — replace with the approved GPPB template", under
    Document templates (Project Procurement Management Plan, Annual Procurement Plan); amendments and supplemental
    items are uploaded with the plan. The prescribed APP and PPMP formats once listed under CL-087 (f) as CL-071 are
    the same item.
84. ★ Please send the signatories of PR, PO and PO cancellation, up to five levels, by amount, item and inventory
    class. One level is set today. (CL-016, CL-074)
85. Canvass: the lowest quotation is flagged, and a person awards each line with a reason. What other criteria apply
    (delivery time, eligibility)? (CL-074)
86. Framework agreements: who approves them, what is the maximum term, and do call-offs need their own approval?
    (CL-106)
87. What is PCSO's item coding scheme (or an outside standard)? Must every purchase request line carry a catalogue
    code? (CL-105)

## 9. Supply and inventory

88. ★ Costing: FIFO or weighted average, and which categories use which? Is lower of cost and net realizable value
    also needed? (CL-037, CL-075, CL-089)
89. Inventory movements:
    - Who approves transfers, returns, adjustments and counts?
    - Which accounts take losses and overages?
    - Must losses go through custodian accountability before they are written off?

    (CL-077)
90. Physical counts:
    - Should warehouses be frozen during a count? Today a count is refused if stock moved after it opened.
    - Are items found valued at the average cost?
    - Must goods in transit between warehouses be tracked?

    (CL-077, CL-089)
91. Please send the COA formats for the IAR, RIS, RSMI, stock card, RPCI, warehouse transfer report and return slip.
    (CL-075, CL-077)
92. What are PCSO's aging buckets and its definition of slow-moving and non-moving stock? The defaults are 30, 90, 180
    and 365 days, and 180 days without an issue. (CL-103)
93. Hardware:
    - Which label printer model? A printer that meets every TOR item at once may not exist (2.6 lbs with thermal
      transfer and a double-wall frame).
    - Is RFID in scope?
    - Mobile scanning devices: how many, which OS, and are they a deliverable of this contract?

    (CL-035, CL-052)

## 10. Property

94. ★ PPE classes:
    - What are each class's useful life and residual value (GAM), and the capitalization threshold?
    - Does depreciation start in the month of acquisition or the next?
    - What is the property number format, and which fields are mandatory?

    (CL-078)
95. Semi-expendables: are they expensed when first issued on an ICS, and do returned items stay expensed (as built)?
    (CL-078)
96. ★ Disposals: what are the approved modes? Who approves (the disposal committee)? Are proceeds held as a receivable
    until collected? (CL-078)
97. Lost property: relief from accountability and payment for lost property are not built. Are they needed? (CL-078)
98. Impairment:
    - Which indications and standard apply?
    - Who sets the recoverable amount?
    - Are reversals of impairment allowed? This is not built.

    (CL-081)
99. Tags:
    - What must the 2D code carry? The tag carries a QR code, because the number is too long for a 1D barcode on a
      2 × 1 in. label.
    - If 1D scanning is required, please approve a shorter format.
    - How often is the physical count held, and by which committee?

    (CL-081)
100. Improvements and reclassifications: what qualifies as a capitalized improvement under PCSO policy? Who approves
     (the Chief Accountant today)? (CL-098)
101. Must the GAM forms (WMR, RLSDDP, IIRUP, RSPI, RRP, SPLC) be printed on their exact layouts with signature blocks?
     Should leases out raise bills, and leases in raise vouchers? (CL-088)
102. What are the limits on property photos (per asset, per photo size, years kept after removal)? Which further
     scheduled alerts are wanted, and at what hour? 07:00 today. (CL-104)

## 11. Billing

103. ★ What is the late-payment penalty: rate per month and grace days? Is interest also charged? Is a separate
     approval needed to waive or reduce a penalty? (CL-090)
104. A customer's overpayment is kept as an advance. How are advances refunded or applied? (CL-079)
105. Should billing collections and the cash module's receipts share one number series? How do billing collections
     reach deposits and the bank reconciliation? (CL-079)
106. Should agents and employees be billed from the same customer master? Should bills and reminders be e-mailed to
     customers? This is not built. (CL-079)
107. ★ Please send the approved bill, e-invoice and e-receipt contents: COA and BIR fields, logo. (CL-079)

## 12. Human resources

108. Can the HRIS supply the employee master and office assignments? Who keeps the link between an employee and their
     FAS sign-in? Until then, the link is kept in AR. (CL-034, CL-081)
     *Demo built (Inc 100); PCSO may replace:* a working HRIS feed (demo CSV/JSON) brings the employee master changes (compared with the FAS employee list), the payroll per period and office (a journal upload for approval: salaries, PERA, BIR, GSIS, Pag-IBIG, PhilHealth, net pay) and the remittances of deductions, through the same pipeline, rejected queue and reconciliation as the other feeds.

## 13. Charity sector

109. ★ CSIS: which charity transactions flow to the FAS (approvals, payables, guarantee letters), in which direction
     and how often? (CL-047)
     *Demo built (Inc 100); PCSO may replace:* a working CSIS feed (demo, daily, CSIS to FAS) brings approved guarantee letters; each hospital's letters of the day become one Charity Fund disbursement voucher (charge 50214120) for approval in Payables. Letters for a hospital not in the supplier master or above the demo limit (`intg.feeds.csis-max-per-letter`, 500,000.00) wait in the rejected queue for retry or closing with a reason.

## 14. Records management

110. Which records are permanent under the NAP/COA schedule? What does "offload in year 11" mean: an archive tier, an
     export, or deletion after approval? Records are kept at least 10 years (`ops.retention-years`). Who may place and
     release legal holds? Today, the Chief Accountant and the System Administrator. (CL-030, CL-106)

## 15. COA audit team and internal audit

111. ★ Please confirm the layouts, signatories and GAM appendix numbers of the sample forms in
     `docs/samples/coa-templates` (JEV, DV, IAR, supplier confirmation, transmittal slip). Should the supplier
     confirmation be e-mailed? (CL-096)
     *Demo built (Inc 101); PCSO may replace:* the transmittal slip in force is an approved PCSO-style demo layout.
     *Closed (Inc 90) with our placeholder format; PCSO may replace it:* the supplier confirmation letter prints in a
     built-in placeholder format until PCSO approves its own under Document templates, numbered CL-{YYYY}-{SEQ:5}
     (reset yearly) from a series the system creates on first use; it is e-mailed with a private reply link, or printed.
112. Are the defaults for segregation of duties and audit access acceptable? See
     `docs/technical/roles-and-permissions.md`. The AUDITOR role reads everything and changes nothing. (CL-008, CL-097)

## 16. Raised while writing the user manual (2026-10-29)

113. Inter-branch entries and foreign-currency revaluations post at once, as system journals, and are not reversed
     from Journal entries. Should either need a second person's approval before it posts? How should a wrong one be
     undone: by a reversing inter-branch entry, or by a reversal request through approval? (Accounting; finding R36)
114. What is PCSO's rule on check dates: may a check be postdated or back-dated, and by how many days? Today any
     date is accepted. (Treasury; finding R37)
115. A budget amendment or override that the approver returns ends as rejected and is requested again, while a
     returned budget proposal goes back to draft for correction. Is that acceptable? (Budget; finding R38)

## 17. Billing statements (TOR 16; added 2026-12-11)

Nothing to ask: these run on our own placeholders, each from the Philippine rule that applies, in force until PCSO
approves a value of its own under Settings or Document templates (two people), listed here for information.

116. Late-payment penalty: the legal rate for delay, 6% a year (0.5% a month) on the unpaid principal from the due
     date (Civil Code Art. 1169 and 2209; BSP MB Circular 799 s. 2013); no other fees. (CL-109, CL-090)
117. Penalties are credited to Fines and Penalties under the COA Revised Chart of Accounts. (CL-110)
118. "How to pay" text on every bill and statement: our own, following the GAM rules on collections; the deposit bank
     account is entered when known. (CL-111)
119. Statement wording: our own (15-day "examine and report" note; five-working-day demand and salary deduction per
     COA Circular 97-002 on the employee advance statement). (CL-112)
120. A department's statement covers both its own accounts and the bills its offices raised; the screen can narrow it.
     (CL-113)
121. A changed penalty or fee adjustment goes to the Billing Supervisor again, one approval. (CL-114)
122. Statements of account are e-mailed every month on the 5th, for the month before, to each customer with a balance
     and an e-mail address (`bill.statement-email-monthly`); the sending address is the mail server's account. (CL-079)

## 18. Petty cash (TOR 17; added 2026-12-11)

Nothing to ask: these run on our own placeholders, listed here for information. Each is shown on the Settings screen
or in the sample layout marked "PLACEHOLDER", runs in the demo as an approved demo version, and can be replaced under
Settings or Document templates (two people) without a code change.

123. Filled (CL-115), for confirmation only: cash advances allowed through a petty cash voucher (GAM Vol. I ch. 6
     Sec. 38), liquidated within 5 days (GAM Sec. 14 sets "as soon as the purpose is served", no number of days);
     replenishment at 75% disbursed (GAM Sec. 35); every cash count difference explained, shortages charged to the
     custodian (GAM Sec. 42-43; PD 1445 Sec. 105); certifications in lieu of receipts up to 300.00 (COA Circular
     2017-001); 15,000.00 a transaction (GAM Sec. 35); our own receipts schedule printed under the COA PCV form.
