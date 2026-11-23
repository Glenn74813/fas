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
33. ★ **Periods.** There are 12 months plus PCSO's number of adjustment periods (at least 15 in all, TOR 5.1). To
    confirm:
    - Adjustment periods share the last month's dates.
    - A soft-closed period accepts only manual, imported and reversal journals, by a holder of the special
      permission.
    - Journals made by a module are reversed only by cancelling their source document.
    - The fiscal year is the calendar year.
    - May hard close be blocked while a subledger is not reconciled?

    (CL-012, CL-056)
34. Journal numbers come from one series (for example JEV-2026-000001), reset yearly. Does PCSO need separate series
    per fund, journal type or office? (CL-057)
35. ★ Year-end:
    - Which equity account receives the year's net result? The demo uses Retained Earnings/(Deficit).
    - Is closing per fund and office, as built, or per fund only?
    - May a closed year ever be reopened? This is not built.

    (CL-059)
36. Rounding: half-up or half-even, for taxes and for fund allocation? Shares are rounded to centavos, and the
    difference goes to the largest share. (CL-014)
37. ★ Please send the formats of the Statements of Prize, Charity and Operating Fund Utilization and the Printing
    Cost Fund report, and samples of the reports you produce today. (CL-017, CL-082)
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

    (CL-086, CL-096)
47. Returns of goods already invoiced or paid need a debit memo or supplier receivable, which is not built. Is it
    needed? (CL-077)
48. Validation rules (user-defined checks without code) work on journals, vouchers and suppliers. Which other records
    need them? Should some rules only warn? Who may propose them? (CL-102)
49. Ad hoc reports cover journal lines, vouchers and agents' receivables. Which other records are needed
    (collections, checks, budget)? Do exports need approval? Who may share saved reports? (CL-101)
50. Each module's statuses are mapped onto one common lifecycle, and a document's history is read from its approvals
    and the audit trail. Is a separate status-history table per document type also required? (CL-097)
51. ★ Data migration: which legacy systems, how much history, what cut-over date, and which open items move?
    (CL-046)

## 4. Tax

52. ★ Under the Ease of Paying Taxes Act, which document does PCSO issue for each transaction (sales invoice,
    service invoice, acknowledgment receipt, collection receipt)? What is the "e-acknowledgment receipt"? Today, bill
    payments get an e-acknowledgment receipt and cash sales an e-invoice. (CL-021, CL-079)
53. ★ Is PCSO covered by BIR EIS? For which transactions, from when, and with which API and schema? Who requests the
    BIR onboarding and sandbox credentials? The EIS link is a simulator until then. (CL-023)
54. ★ Which BIR registration applies to the system (CAS PTU or the current acknowledgment certificate), who files,
    and when relative to go-live? (CL-024)
55. ★ What is PCSO's tax status per transaction type (VAT, exemptions, expanded and final withholding, DST)? Which BIR
    returns and attachments must the FAS produce? Which remittance reports go to other agencies (for example GSIS,
    SSS, Pag-IBIG, PhilHealth, LGUs), and in which formats? (CL-025, CL-051)
56. ★ Withholding taxes: please send the ATCs PCSO uses with their rates, bases (gross or net of VAT), rounding,
    supplier categories and any thresholds or exemptions. Please also send PCSO's registration as withholding agent
    and its authorized signatory. (CL-061, CL-084)
57. BIR Form 2307 follows the September 2005 template you supplied. Must a later revision be used? Is the income
    payment dated by the voucher date or the payment date? (CL-084)
58. ★ DST on "monthly retail receipts" (TOR 11.4): which receipts, legal basis, rate, and who files? (CL-050)
59. A number that is spoiled after issue (print failure, BIR rejection) is voided with a reason and never reused.
    Does BIR accept this? Does gap-free numbering also apply to receipts, DVs and JEVs? (CL-022)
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
69. Please define the "Float" and "Not-on-Us" reports and their data sources. Is item 11 of TOR 10.1.14 the Cash
    Receipts and Deposits Record? (CL-028, CL-054)
70. Should the check-preparation time report count business hours, and against what targets? (CL-083)
71. Online payments: which gateways (bank or aggregator), with their APIs and callback signing? Who may create payment
    links and refunds? Bills only, or also receivables and collections? A simulator is used until then. (CL-040,
    CL-107)

## 6. Finance, revenue and gaming operations

72. ★ **Revenue allocation:** please send the ratio of each fund and category for every game, with its legal basis.
    Nothing is assumed. Are agents' deductions (for example commission) borne by every share pro rata, or by one
    share? (CL-011, CL-067)
73. ★ Please send the interfaces of the lottery systems: sales, advance sales, agent master, remittances, e-payments
    and ONCOLL. For each, the system and owner, the file layout or API, and sample files with control totals. Do sales
    arrive per draw or per day? (CL-033, CL-069)
74. ★ Remittances:
    - How are short and excess remittances distributed: pro rata, oldest first, or by fund priority?
    - Should an agent's credit be applied automatically to later dues? This is not built.
    - What is the residual balance that may be written off as rounding?

    (CL-027, CL-068)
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

## 13. Charity sector

109. ★ CSIS: which charity transactions flow to the FAS (approvals, payables, guarantee letters), in which direction
     and how often? (CL-047)

## 14. Records management

110. Which records are permanent under the NAP/COA schedule? What does "offload in year 11" mean: an archive tier, an
     export, or deletion after approval? Records are kept at least 10 years (`ops.retention-years`). Who may place and
     release legal holds? Today, the Chief Accountant and the System Administrator. (CL-030, CL-106)

## 15. COA audit team and internal audit

111. ★ Please confirm the layouts, signatories and GAM appendix numbers of the sample forms in
     `docs/samples/coa-templates` (JEV, DV, IAR, supplier confirmation, transmittal slip). Should the supplier
     confirmation be e-mailed? (CL-096)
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
