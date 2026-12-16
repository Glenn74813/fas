# TOR 1.1–1.22: closing the gaps (increments 65–74)

The bid's Statement of Compliance (docs/TOR, Section VII) answers "Comply" to TOR 1.1–1.22. A code review on
2026-12-10 checked each clause against the code, not the inventory, and found the gaps below. Each work package closes
one group and is ticked off here when its tests pass.

## Conventions for every work package

- Build: `source .tools/env.sh`, then from `backend/`: `./mvnw -o -Pcheck verify -Dtest=<unit tests> -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=<ITs>`.
  `-Pcheck` builds into `target-check`, so the running portal on :8181 is not disturbed. Only one Maven build at a time.
  Never start, stop or call the :8181 portal or the Cloudflare demo.
- `ArchitectureTest.noJdbcTemplate` already fails (SchemaDocsIT); it is not ours. Use `JdbcClient`, never `JdbcTemplate`.
- Migrations are append-only: use only the version assigned to the package. Never edit an applied one (V8_5 and earlier).
- After API changes: run OpenApiSpecIT with `-Dfas.openapi.write=true`, then `npm run gen:api` in `frontend/`.
  Frontend checks: `npx tsc -b`, `npx vitest run`, `npm run build`.
- Bean and JPA entity names are global across modules: prefix new ones. A `ConfigValueValidator` must be its own
  `@Component` (not a `ConfigLookup` consumer). In classes with a field named `org`, import Spring types instead of
  writing `org.springframework...` in full.
- Approvals: preparer and approver are different people; record who and when (DATETIME2) for both.
- UI: always light theme, grouped menu, notifications only through the bell, no raw codes on screen (show names).
  Every new screen or task gets a help entry in `frontend/src/app/help/*.ts`.
- Demo data: add to a `DemoArea` in `backend/src/test/java/localportal` (listed in `DemoData.AREAS`), with `expected()`
  row counts; `DemoDataIT` must pass. Demo values follow the government rule they stand for and say "(demo)".
- Record the work: `docs/phase0/tools/incNN-notes.csv` + `python3 progress.py Inc-NN incNN-notes.csv` + `python3 inventory.py`
  (from `docs/phase0/tools`), a row in `docs/technical/migrations.md`, and tick the items below.

## Working in parallel (six builders at once)

- Memory is shared with the live :8181 portal. Before every Maven run that starts tests, check
  `free -m`: if "available" is under 3000 MB, wait (check again every minute or two) instead of starting. Run few test
  classes per build.
- Each builder uses its own build folder: the profile it is given (`-Pcheck`, `-Pcheck2`, `-Pcheck3`, `-Pcheck4`, `-Pcheck5` or `-Pcheck6`), never another's.
- Other builders are editing other packages in the same checkout at the same time. If the build fails to compile in a
  file you did not touch, wait a few minutes and try again; never edit or revert another package's files to make
  your build pass. Re-read a file before editing it.
- Write a new migration in one step, complete, so a half-written file never breaks the others' tests.
- Shared files (`DemoData.AREAS`, help files, `nav.ts`, `App.tsx`): make small, single-line or single-block edits.
- Frontend: run `npx tsc -b` and `npx vitest run` only; not `npm run build` (the lead runs it at the end).
- Recording: write `docs/phase0/tools/incNN-notes.csv` and tick your boxes here, but do not run `progress.py` or
  `inventory.py` and do not edit `docs/technical/migrations.md`; give the migration description in your report.

## Work packages

### Increment 65 (V8_6): dimensions and structure, TOR 1.2, 1.3, 1.4, 1.6
- [x] `org.v_unit_current` takes the version in force today (not a future one) and leaves out closed units.
- [x] Dimension placements are effective-dated (valid from/to, history kept); `filter(unitId, asOf)`; reports choose
      "as the structure stood at the report date" or "as it stands now"; the Report by control offers the choice.
- [x] Closing a unit is refused while it holds GL balances, open documents, assets, agents or warehouses; a successor
      unit can be named (`org.unit_succession`) and a balance-transfer journal prepared for approval.
- [x] Report by on the remaining reports with an office: cash (CDR, RCD, collections), checks reports, inventory,
      property, revenue (uses dimension placements), the general ledger report, COA financial statements and
      Financial statements; CheckDataset and MovementDataset get the dimension fields.
- [x] Printed reports name the dimension they cover (`Filter.label()` in the heading).

### Increment 66 (V8_7): posting integrity and trail, TOR 1.5, 1.7, 1.8
- [x] Subsidiary-ledger reconciliation as of any month end, with sections for billing receivables, investments, lease
      liabilities, undeposited collections, inter-branch accounts and cash in bank against outstanding checks.
- [x] Recovery check that every approved or issued source document has a posted journal (`ACCT_SOURCE_POSTED`).
- [x] Posting exceptions log with the rule broken and its details, with a screen and export.
- [x] Bank reconciliation prepares the adjusting journal for book-side items.
- [x] Journals posted from a module show the source document's preparer and approver and their times (JEV, GL ad hoc).
- [x] Document history panel on cash, checks, billing, AR, property, procurement, petty cash and revenue screens.
- [x] Approval times where only the approver was kept; approver on billing adjustment notes; initiator on sales lines;
      document date on the general ledger report; approved-on and posted-on columns on transaction lists.

### Increment 67 (V8_8): PFRS, TOR 1.1
- [x] PAS 40 investment property: kind, register, transfers to and from PPE, fair-value disclosure.
- [x] PFRS 5 non-current assets held for sale: classify, stop depreciation, measure at the lower of carrying amount and
      fair value less costs to sell, reclassify on the statement.
- [x] PFRS 9 investments: classification (amortised cost, FVOCI, FVTPL), effective-interest amortisation of discount
      or premium, expected credit losses on investments.
- [x] PFRS 7 and PFRS 13 disclosure schedules: credit risk (aging), liquidity (maturity ladder), fair-value hierarchy.
- [x] PAS 12 net operating loss carry-over (NOLCO, 3 years; RR 14-2001).
- [x] PAS 16 revaluation model as a class policy; PAS 23 borrowing costs (capitalised on qualifying assets).
- [x] PFRS 18 (presentation, effective 1 January 2027) noted in the conformity map with what the statements need.

### Increment 68 (V8_9): accounts, required fields and validations, TOR 1.9–1.12
- [x] Budget lines and budget uploads refuse inactive or header accounts.
      (Inactive: refused everywhere. A summary account may still hold a budget covering its detail accounts, the
      tested roll-up design; it is never charged. Lead to confirm.)
- [x] Settings that hold account codes are chosen with the account picker (name shown); Budget planning's account
      filter uses it too.
- [x] Required-field and validation rules apply to every kind of entry in the books, not only journals, vouchers and
      suppliers: receipts and collections, bills, customer payments, payment requests, checks, petty cash, receivables
      and remittances, employee advances and liquidations, purchase requests and orders, receiving reports, assets,
      issues, budget lines, fund transfers and journals created by other modules.

### Increment 69 (V9_0): records retention, TOR 1.13
- [x] Retention schedule per record series after the NAP General Records Disposition Schedule (years, permanent, legal
      basis), effective-dated and approved; every record family listed.
- [x] Holds on single records block that record's disposal.
- [x] Archive: records past the active period copied to the archive with a checksum; search and restore; a screen.
- [x] Disposal request with the NAP authority, approved by another person, refused while held or within retention;
      certificate of disposal.
- [x] Source-document tables refuse deletes at the database (as journals do).

### Increment 70 (V9_1): foreign currency, TOR 1.14
- [x] Currency, foreign amount and rate on vouchers, bills, receivables, payments and bank accounts; posted through
      PostingApi in pesos with the foreign amounts kept.
- [x] Realized exchange gain or loss computed on settlement.
- [x] Exchange-rate upload (BSP reference rates file), approved by another person.

### Increment 71: books of accounts, TOR 1.16
- [x] Cash Receipts Journal, Cash Disbursements Journal and Check Disbursements Journal (GAM for GOCCs), columnar with
      recapitulation and certification, printable and exportable.
- [x] Subsidiary ledger book per control account, printable and exportable.
- [x] No silent caps: books are produced in full (or say plainly that they are cut short); the General Ledger takes its
      accounts from the chart and balances, including accounts with a balance but no activity.

### Increment 72 (V9_2): approval workflow and SLA, TOR 1.17, 1.18
- [x] Baseline routing matrix seeded (DV, PO, fund transfer, journal: amount bands, levels, SLA, escalation role).
- [x] Working-day calendar (holidays, office hours) for SLA due times.
- [x] Escalation tiers (notify, reassign), reminder before the due time.
- [x] SLA report: turnaround, share within SLA, breaches by step, approver and document type; export.
- [x] Approvals that bypass the engine go through it: PFRS valuations, disclosures, statement notes, petty-cash fund
      creation; check signing with signatories by amount.
- [x] SMS sender over HTTP (provider configurable); comparison of workflow versions.

### Increment 73 (V9_3): uploads, transfers and payment gateway, TOR 1.19, 1.20, 1.21
- [x] Bank statement upload checks opening + credits − debits = closing, and continuity with the last statement.
- [x] Control totals (count and hash or amount total) on every upload type, required for financial ones.
- [x] Agent master upload detects duplicates and keeps before and after.
- [x] Post-commit reconciliation reads back what was written against the file totals.
- [x] Leave credits loaded through the upload pipeline.
- [x] Fund transfer limits (per transaction, per day, accounts allowed, cut-off) as approved settings; exception log
      of refused and breached transfers with a screen and export.
- [x] Gateway refunds approved before they are sent; settlement report upload matched against payments and bank
      credits with fees posted; resolution of mismatched payments; callback allow-list and replay window.

### Increment 74 (V9_4): templates, TOR 1.22
- [x] Effective dates on document and billing templates; restore an earlier version as a new proposal; comparison
      between versions; billing, e-invoice and e-receipt templates versioned like the others; one Templates screen.

### Increment 78: GL inquiry, trail, dimensions and account names, TOR 2.1.2–2.1.4, 2.1.6–2.1.8, 2.1.10
- [x] Report by (as the structure stood on the report date or stands now) on the General Journal, subsidiary ledger and
      its detail, post-closing trial balance, account trend and variance; headings name the dimension (`coverage`).
- [x] Journal inquiry filters: office, Report by, fund, source module, preparer, approver, document-date range; list
      columns for document date, prepared (who, when), approved (who, when) and posted; the dialog shows approval and
      posting times apart.
- [x] General ledger report lines carry source, preparer, approver, approved-at and posted-at, shown and exported
      (`general-ledger.csv`); GL_LINES ad hoc times in Philippine time.
- [x] Account field and journal line picker: first match highlighted, a full code typed and left with Tab is taken and
      its name shown; a name finds the code. Imports preview shows account and office names (`ImportType.describe`);
      journal uploads accept an account's exact name when it names one active account.
- [x] Names instead of bare account, fund and office codes on posting rules, budget amendments, books, ledgers,
      journal lines and the other screens found by a sweep (cost allocation left to package A).

### Increment 76 (V9_6): journal entry, TOR 4.1–4.9
- [x] 4.1: JEV number only at posting, inside the posting transaction (no gaps, no reuse); the series can be kept per
      fund or journal type (scope values FUND, TYPE offered to PCSO's approved series); drafts carry a temporary
      reference (DRAFT-xxxxxxxx) on screen and on a draft JEV.
- [x] 4.2: acceptable values per line field on screen, check API and uploads: a control account's subsidiary ledger
      must be the chart's (blank is taken from the account), lengths, an open period; uploads and API batches also run
      the user-defined journal validation rules. (Segment values and account–segment rules: increment 75.)
- [x] 4.3: debit = credit in total and per fund checked before saving (Check entries), at submission and at posting.
- [x] 4.4: every reason at once with the field or line (`POST /journals/check`), lines concerned shaded in the editor;
      row reasons on uploads and API batches.
- [x] 4.5: copy by line item (chosen lines of one or more journals into a new draft or one of my drafts) and entire
      entry; new dates; links kept both ways (`acct.journal_copy_source`).
- [x] 4.6: reversal date checked against an open period before it goes for approval; approval by another person;
      linked both ways; never twice; module journals reversed at their source.
- [x] 4.7: auto-reversal cleared as chosen on the accrual (posted under its approval, or prepared on the date and sent
      for approval); every job run logged; Accruals to reverse list; First day of next month helper.
- [x] 4.8: `POST /api/v1/imports/batches` for system clients (API key or OAuth client credentials, Idempotency-Key,
      rate limited) through the same import pipeline as Excel/CSV, with per-row reasons and a results query.
- [x] 4.9: every journal can be viewed and printed; before approval the JEV prints watermarked and is logged as a draft
      copy apart from the original and reprints.

### Increment 77 (V9_7): cost allocation, TOR 2.1.15 / 1.15
- [x] Statistics master (headcount, floor area, number of transactions …) with figures per office and month, approved
      by another person or uploaded through the import pipeline (`ALLOC_STATISTICS`, approved before it takes effect).
- [x] Criteria: a statistic, an account or account range, or several weighted criteria (weights to 100%).
- [x] Pool: several accounts, allocated whole, as a fixed amount or as a percentage.
- [x] Targets by reporting dimension (sector … branch) as well as offices; cross-fund through the inter-fund accounts,
      balanced per fund.
- [x] Step-down sequence: later steps include what earlier steps of the period charge to them; earlier steps first.
- [x] Reversal approved by another person; a listener on journal reversal marks the run REVERSED and frees the period.
- [x] Monthly schedule: the job prepares runs after the month ends and routes them for approval (never posts).
- [x] Allocation report (run, rule, office, basis, share, amount) with CSV and Excel export; screens show names.

### Increment 80 (V10_0): closing, TOR 5.1–5.3
- [x] 5.1: adjustment periods carry a purpose (year-end adjustments, COA audit adjustments after the AAR, closing
      entries), changeable with a reason; more added to an open year only up to a newly approved count.
- [x] 5.1: only adjusting, audit-adjustment and closing entries post to an adjustment period; a module's routine
      document is refused there (`ADJUSTMENT_PERIOD_RESTRICTED`).
- [x] 5.1/5.3: after the closing entries, adjustment periods not hard-closed still take late and COA audit adjustments;
      each is closed again by a supplementary closing entry, so next year's opening balances stay right; the year is
      hard-closed when every period is (stages Open, Closing entries posted, Hard-closed).
- [x] 5.1: year-end worksheet (before adjustments, each adjustment period, after adjustments, closing entries, after
      closing; CSV); statements leave the year's own closing entries out, so month 12 = before and an adjustment period =
      after adjustments (COA statements offer adjustment periods).
- [x] 5.2: soft close by module (a subledger closed for an open month while the ledger stays open), reopen with reason.
- [x] 5.2: closing checklist from every module (`PeriodCloseCheck`: journals pending, accruals due, refused postings,
      unposted source documents, subledgers vs ledger, FX revaluation, allocation runs, bank reconciliations,
      depreciation) before each soft/hard close; items not met overridden only with a reason by
      `acct:period:close_override`; results and overrides kept (`acct.period_close_check`).
- [x] 5.2: close and reopen history per year (status changes, module closes, overrides, reopening requests and
      decisions, year-end closing, moved postings), CSV.
- [x] 5.3: several months and years open at once; a document dated in a month that no longer takes it is refused or,
      under the approved setting `accounting.closed-period-posting` = NEXT_OPEN_PERIOD, posted on the first day of the
      first open month with the document date kept and the move recorded (`acct.posting_date_shift`).
- [x] Periods screen: tabs Periods / Year-end worksheet / Close and reopen history; checklist, module and purpose
      dialogs; help; demo (last year hard-closed by month with overrides, period 13 with an accrual and COA audit
      adjustments, closing entries and a re-close, this year open; Accounts payable closed for a month).

### Increment 79 (V9_9): GL validation and foreign-exchange controls, TOR 2.1.1, 2.1.11, 2.1.12, 2.1.14, 2.1.16
- [x] 2.1.11/2.1.12: uploaded and API journals checked against the user-defined JOURNAL rules when validated and again
      at commit (`DataValidation.enforce` per journal, as on the screen).
- [x] 2.1.11: rule checks and conditions STARTS_WITH, BETWEEN (account ranges) and field against field (same as, not
      same as, not after / not before); journal fields account type and group, reporting dimension, currency,
      adjustment, entry kind, PAS 8 tag, auto-reversal date, number of attachments; rule editor and help updated.
- [x] 2.1.14: adding, activating and deactivating a currency approved by another person (`ACCT_FX_CURRENCY`,
      `acct.currency_change`, audited).
- [x] 2.1.14: approved settings with their own validators: allowed rate sources, rate type per use (closing for
      revaluation, transaction for documents), tolerance % (warning kept on the rate, refusal above the hard limit),
      revaluation auto-reversal; Settings in force tab.
- [x] 2.1.14/2.1.16: FX revaluation previewed, prepared as a PENDING run, approved by someone other than the preparer
      (`ACCT_FX_REVALUATION`) and posted only then; reversed on the first day of the next period when set.
- [x] 2.1.16: bank reconciliation adjustments approved by another person (`BREC_ADJUSTMENT`) and posted at once on
      that approval, preparer and approver on the journal; peso and foreign accounts.
- [x] 2.1.1: journal tags CHANGE_IN_ACCOUNTING_POLICY (retrospective) and CHANGE_IN_ESTIMATE (prospective), on the
      journal, filterable and in the PAS 8 schedule; entry kind REGULAR / ADJUSTING / CLOSING on journal lists and the
      General Journal.
- [x] Help, demo (`GlControlsDemo`), FxControlsIT, JournalKindsAndRulesIT, ValidationRulesTest, BankReconAndPettyCashIT.

### Increment 75 (V9_5): chart of accounts, TOR 3.1–3.7
- [x] 3.1: multi-level chart kept (any depth, summary/detail, code-structure setting); administrator-defined segments
      (`acct.coa_segment`) after fund, office and account, with lengths, order, validity and "required on entered
      journals"; segment values on journal lines (editor, upload column `segments`, module postings); ledger by segment
      with CSV and titles as at the report date or today.
- [x] 3.2: alphanumeric codes verified; Excel templates format code and text columns as text (leading zeros kept);
      chart export to Excel with codes as text.
- [x] 3.3: titles up to 1,000 characters verified end to end (screen, API, upload, history, export).
- [x] 3.4: changes by approved request at no cost to PCSO; history as at any date; deleted accounts archived
      (`acct.account_deleted`). The four-year warranty wording is contractual (CL-049).
- [x] 3.5: deletion only by request (`acct:coa:delete`) approved by another person (`ACCT_COA_DELETE`), refused while
      the account is used anywhere; the database refuses any other delete of accounts, versions or change records.
- [x] 3.6: value lists per segment (effective-dated, approved, before/after kept); account–segment rules Required,
      Not allowed, Only listed values (nearest account up the tree wins; entered journals or all journals); enforced at
      entry, upload and posting.
- [x] 3.7: versions never rewritten (triggers); scheduled changes; compare the chart between two dates; change log
      with requester and approver; back-dated changes over a hard-closed period refused; chart revision upload shows
      before and after; every request and decision audited.

### Increment 81: querying and reporting, TOR 6.1–6.11
- [x] 6.1: statements, fund utilization and trial balance for any from/to dates from posting dates
      (`LedgerApi.balancesBetween`, `cashFlowsBetween`), not only period picks; Budget and reports > Financial reports by date.
- [x] 6.2, 6.11: PCSO formats stay approved layouts (now also for the fund reports); saved ad hoc reports run on a schedule
      as their user, the CSV kept and announced through the bell (and e-mail) (`rpt.adhoc_schedule`, V10_1).
- [x] Drilldown (increment 82) from every amount, report filters kept; the shared Export menu.
- [x] 6.3, 6.5, 6.10: daily, monthly, quarterly, semi-annual and yearly columns side by side with a total; comparisons as
      of up to four other dates with variance amount and percent; print and CSV.
- [x] 6.4(1): pre-closing trial balance (closing entries left out); 6.4(2)–(5), (9) also by date, the statement of
      changes in equity with its components of equity side by side (COA matrix).
- [x] 6.4(6)–(8): Prize, Charity and Operating Fund utilization in a default format from RA 1169 Sec. 6 as amended by
      BP 42 and the COA chart, share against the legal share (`fr.fund-utilization`); PCSO's format replaces it as an
      approved layout `FUND_UTIL_*` (CL-017 updated); demo data `FundUtilizationDemo`.
- [x] 6.6: fund, office with the offices below it and Report by on every report by date, statements included.
- [x] 6.7: trial balance rolled up to any chart level and grouped by fund, office, area, region, branch or a chosen
      chart segment with its value names.
- [x] 6.8 (existing reconciliation) and 6.9: the consolidated statements and trial balance by date offset the
      reciprocal accounts, showing the elimination entries and the reciprocal difference.

### Increment 82: management tools, TOR 7.1–7.8
- [x] 7.1, 7.2, 7.7: every amount on Financial statements and COA financial statements (each comparative year too) opens
      its components: the accounts of a line (computed as the statement is, adding up to it) or the lines of a total,
      opened in turn; by period or by dates (dated reports), for approved layouts, COA statements and fund utilization.
- [x] Each account opens its general ledger with the report's dates, fund, office and Report by kept; the trial
      balance keeps them too; the breakdown exports to Excel or CSV.
- [x] A posted journal shows its source document (voucher, receipt, deposit, bill, check, IAR, RIS: number, date,
      party, amount, status, Open the document), every journal posted from it, and its upload batch.
- [x] 7.3, 7.4: the statements show the change and change % against the year before beside up to four earlier years.
- [x] 7.5: cumulative balance of an account (and below) over any range of periods across fiscal years: brought in,
      debits, credits, cumulative per period, chart, ledger per period; fund, office, Report by.
- [x] 7.6: Transaction inquiry screen: batch number, transaction number, source document number, account code, name
      and type, posting and document dates, fund, office, source, preparer, approver, party, description, amount range,
      status; saved and shared queries; Excel and CSV.
- [x] 7.8: Export on every screen (all tables as an Excel workbook or CSV, or print/PDF; numbers as numbers, codes as
      text, audited); ad hoc reports export to Excel.

### Increment 83: notifications, TOR 8.1–8.2
- [x] 8.1: every approval notifies its approvers and their active delegates (as delegates) when the task opens, on
      reminder, on escalation and each escalation tier, and on reassignment (the new holder; the previous holder is told
      it moved from them); the initiator is told at each level passed and at the outcome (approved, returned for
      correction, rejected) with the document's name, the decider and the comment.
- [x] Approvals kept outside the task list (approval routings, holidays and office hours, investment valuations, PFRS
      property measurements, retention rules) tell their approvers and the preparer the same way.
- [x] When the initiator cancels an approval, or its module withdraws it (deleted, or changed and submitted again),
      the approvers of the open level and their delegates are told, with the document's name and the reason.
- [x] Every maker-checker approval of financial reporting and accounting (statement layouts, PFRS valuations,
      disclosures and notes, chart changes and deletions, segments, posting rules, FX currencies, rates and
      revaluation, cost allocation rules, runs, reversals and statistics, settings such as fund utilization) runs
      through the task list, so it carries the same notices.
- [x] Each notice links to the task itself (highlighted on Approvals; says so if it no longer waits).
- [x] Bell, e-mail (text and HTML with an Open in FAS button) and SMS (one segment, only to a mobile number the user
      verified with a one-time code, consent recorded; only for the kinds PCSO approves for SMS).
- [x] Notification settings per user: e-mail and SMS per kind of notice, e-mail mandatory for approvals waiting and
      overdue; quiet hours holding SMS; a morning e-mail summary of waiting approvals (working days, once a day).
- [x] E-mail and SMS wording in approved, versioned templates (listed under Templates).
- [x] Notification delivery screen for administrators: status, attempts, errors, the gateway's delivery report,
      masked addresses, cancel and send again with a reason (audited), export.
- [x] 8.2: SMS gateway settings from the server's environment (endpoint, key, sender ID, delivery-report token);
      approved cost per SMS segment, monthly quota, alert level and stop-at-quota; each SMS records its segments,
      provider, price and office; SMS usage and cost report by month, provider and office with a yearly projection;
      administrators alerted at the alert level and at the quota.
- [ ] 8.2 commercial side: the SMS licence and recurring cost are covered in the bid price for the contract term
      (CL-041); the contracted price per segment is entered as an approved setting once known.

### Increment 84: data integration, TOR 9.1–9.3
- [x] 9.1 audit: the modules already hand data over through published APIs and events (PostingApi journals with their
      source module, budget ledger entries, workflow events, the outbox to other systems, API batches with idempotency
      keys); kept as they are.
- [x] 9.1: Integrations > Integration map lists 16 flows between the modules (Payables, Procurement, Inventory,
      Property, Cash, Checks, Revenue, Receivables, Billing, Bank reconciliation, Uploads, Budget, HR, master data,
      COA audit to the ledger and budget). Each flow shows its mechanism, last run, runs and errors over 30 days (with
      the last error), and whether its subsidiary ledger agrees with the general ledger on a chosen date. This reuses
      the subsidiary ledger reconciliation.
- [x] 9.1: the other systems PCSO named are listed with direction, method, activity, errors, messages waiting and
      state (in use, simulator, awaiting PCSO): lottery systems, banks, payment gateway, BIR EIS, HRIS, CSIS, e-mail
      and SMS, and other PCSO systems (webhooks). Retries and monitoring stay with the outbox and channels (AD-02).
- [x] 9.2: every upload, file or API batch, is kept with uploader, time, file, SHA-256, rows, control and hash totals,
      status, row errors, decision, reconciliation, the stated details and the format version. The original file can
      be downloaded under the type's permission, and each upload links to the records it created (17 types).
- [x] 9.2: Upload history tab: filters by type, status, channel, dates, text and uploader (everyone's for readers of
      all uploads); Excel and CSV export, audited. Other uploaded files (attachments) are listed with uploader, time and
      SHA-256. Retention stays with family IMPORTS.
- [x] 9.3: a published format for each type (Required formats tab and GET /imports/types/{code}/format): columns,
      required flag, data type, maximum length, code list, description, sample rows and the details that can be
      stated. The Excel template adds Sample, Code lists and Format sheets; a CSV sample is also offered.
- [x] 9.3: format versions are recorded whenever a type's columns change (imp.import_format, kept unchanged), and
      every upload stores the version it was checked against.
- [x] 9.3: upload details (reference, period, fund, office, remarks) are checked (form, fund and office in use), kept
      on the upload, shown to the approver and in the history, and propagated. The fund and office fill blank cells,
      so those columns may be left out, and any other value is a row error naming the column. Every row's date must
      fall in the stated period.
- [ ] 9.1 external interfaces whose specifications PCSO has not yet given (CSIS, HRIS, lottery systems' live feeds)
      run on the existing simulators or file uploads until PCSO supplies them (CL-033, CL-034, CL-047).

### Increment 86: collections and deposits, TOR 10.2
- [x] 10.2.1: collection only against a pre-numbered order of payment, by someone other than its issuer; cash, several
      checks, or both on one receipt for the whole amount (partial payments refused); cash tendered and change kept on
      the receipt; postdated and stale checks refused (`cash.collection-rules`, default 180 days).
- [x] 10.2.2: every cash receipt listed with the bank account its collection is assigned to (Receipts and bank
      accounts); reassignment before deposit only with a reason, each assignment kept and audited; a deposit refuses
      receipts assigned to another account.
- [x] 10.2.3: invoice for sales or acknowledgment receipt for non-sales collections, by the natures PCSO lists
      (RA 11976, RR 7-2024); one order cannot mix the two; payor name, address, TIN, amount and nature as before.
- [x] 10.2.4: the cashier's session (V10_6): change fund, receipts, cash and checks on hand, closing cash count by bill
      and coin, shortage or overage with an explanation, kept as counted; printed count.
- [x] 10.2.5: several charges per payment, each to its nature's account (as built); the summary by nature adds up.
- [x] 10.2.6, 10.2.7: deposit slip print (bank, account name and number, date, cash by denomination, checks with bank,
      number and date, receipts, total in words); the bank's validation reference and date; deposits in transit.
- [x] 10.2.8, 10.2.9: the register for any dates (as built) and a Collection summary per fund, by nature and by type,
      with deposits per bank account, undeposited at the end, Report by and Export.
- [x] 10.2.4 follow-up: a closing shortage or overage is posted only on the supervisor's approval (workflow
      CASH_COUNT_VARIANCE; the cashier cannot approve): a shortage as a receivable from the cashier (posting rule
      COLLECTION / OFFICER_SHORTAGE), an overage to COLLECTION / OVERAGE (default Miscellaneous Income); kept as a cash
      variance for restitution or relief, linked to the session and shown on the session and the cash count print.
- [ ] Open with PCSO: card and bank-transfer payments at the counter, and receipt series per cashier (CL-021, CL-022).

### Increment 85: cash management general, TOR 10.1
- [x] 10.1.1–10.1.5, 10.1.7–10.1.9, 10.1.11–10.1.13: restatements of TOR 1.x for cash; verified against the TOR 1
      closures above (PFRS, branches, structure changes, history, audit trail, validation rules, retention, currencies).
- [x] 10.1.6: two signatory levels by amount band, signed in order by different people, never the preparer (as built);
      the check printed with both signatories in signing order (document type CHECK); signatories on the check register
      and on the Checks and ADA Disbursements Record.
- [x] 10.1.10: real time verified: receipts, deposits, checks and transfers post on issue or approval; reports read
      the posted records.
- [x] 10.1.14(1)–(4): accomplishment report, RCD, RCI and checks disbursed verified (as built).
- [x] 10.1.14(5), (12), (13), (14): COA's RCDisb, PCFRec, CDRec and CkADADRec (GAM Vol. II App. 41, 50, 40, 34),
      each for any period, printable and with its Excel copy; the cash records close on the balance per books.
- [x] 10.1.14(6): checks taken back as spoiled, returned or cancelled (V10_5 `chk.check.cancel_kind`), with a report
      for any period showing reason, requester and approver.
- [x] 10.1.14(7)–(9): checks available and not yet available for release (with the reason), and the status of every
      check at the period's end (prepared, on hand, released, negotiated, stale, spoiled, returned, cancelled).
- [x] 10.1.14(10), (11): time per user and per check against a target (V10_5 `checks.preparation-sla-hours`), and
      COA's Cash Receipts and Deposits Record (App. 29) per accountable officer; CL-054 updated.
- [x] 10.1.15: breakdown of transfers of collections per collecting account and fund at the approved shares
      (`fr.fund-utilization`), with what was transferred, pending and still to transfer, and the documents and journals.
- [x] 10.1.16: integration with budget, GL, AR, AP and cashiering verified.
- [x] Every report filters by bank account, fund and Report by where it applies; one page, Cash and check reports.
- [ ] Open with PCSO: the 55/30/15 shares stand until PCSO confirms the ratio per game (CL-011); the target hours
      for checks (CL-083).

### Increment 88: supplier master data, TOR 12
Audit (in code, as COA and PCSO's AP and procurement staff would): increment 4 had maker-checker, TIN uniqueness, masked
bank accounts and four statuses, but statuses were all-or-nothing, mandatory fields and groups were fixed in code, codes
were typed by hand, changes rewrote the record (old DVs and 2307s reprinted with new details), and there was no
schedule, no supplier-level reconciliation and no claimants.
- [x] 12.1 Active switch plus Reactivate, Put on hold, Block, Deactivate: reason, effective date (today or later,
      applied on its date by a nightly job), approved by another person; status history with approver and dates.
- [x] 12.2 Mandatory fields set per account group (setting `sup.account-groups`, approved and effective-dated) and
      enforced alike on screen, upload and API; TIN format with branch code; email format.
- [x] 12.3 Blank code takes the next number of the group's numbering series (voided if the request is rejected);
      duplicate warnings by TIN (other branch) and normalized name; a second pending request with the same TIN refused.
- [x] 12.4 Groups regular, one-time (name, address, TIN; one voucher) and claimant; PCSO may add groups.
- [x] 12.5 On hold: documents allowed, checks and cash payments held; blocked or inactive: nothing new; claimants never
      on quotations or purchase orders.
- [x] 12.6 Tax category per supplier, effective-dated with the other details; flagged when not in the withholding table
      (exemption certificates with validity are increment 87's).
- [x] 12.7 Field-level change log (before and after) shown to the approver with duplicate and override warnings;
      new bank accounts need a stated verification.
- [x] 12.8 Effective-dated versions (`sup.supplier_version`, never rewritten); backdating only as a flagged correction;
      the DV print, BIR 2307 and the master list use the version in force on their date.
- [x] 12.9 Control account from the group unless overridden (flagged to the approver); supplier subledger
      reconciliation per supplier and account, with untagged control-account postings.
- [x] 12.10 Supplier schedule: monthly and year-to-date totals, balance with aging, open items, purchase and payment
      history, month drilldown, links and Export.
- [x] Claimants (prize winners, beneficiaries) in the same master, visible only to payables, accounting and audit staff.

### Increment 91 (V11_1, -Pcheck): cash position, funds and forecast, TOR 15.1–15.4, 15.6, 15.16
Audit (2026-12-11, in code, as COA and PCSO's cashiers would): the "cash position" (`CheckService.position`) was one bank
account's book balance today with unreleased and outstanding checks: no as-of date, no beginning balance, no checks
issued, cancelled, void or stale for a period, no ending balance, no fund totals, no Report by and no grouping by
department, branch or sector. The cash requirement listed approved vouchers per fund against today's balance, without
due dates, aging or buckets, horizon, Report by or export. Each voucher and bank account carries its fund (and a check's
fund must match its voucher's, FUND_MISMATCH), but there was no statement of sources and application per fund. Checks
per fund gave counts only, with no checks behind them and no bank-account split. The forecast ran weeks or months, at
most 26 periods, with no quarters or years, no multi-year horizon, no assumptions or scenarios and no actual versus forecast.
- [x] 15.3, 15.6 Cash balance report (Cash position and forecast > Cash balance): for any beginning date and as-of date,
      per bank account and per fund, with all funds: beginning balance per books, deposits, transfers in, checks issued /
      prepared, cancelled checks, checks voided after being recorded as issued (issued before the period or released,
      then cancelled), stale (or lost) checks taken back, transfers out, other entries per books, ending balance per
      books; unreleased and outstanding checks at the date; each figure opens its checks (status as at the date, reason,
      voucher's office); grouped by sector, department, division, area, region or branch of the holding office, and
      Report by; shared cash accounts flagged and counted once; Export / print with headings naming the coverage.
- [x] 15.1 Cash requirement: approved unpaid vouchers per fund with a due date (latest billing received/invoice date or
      voucher date plus the supplier's payment terms), days to due, seven due buckets (overdue 31+, 1–30, due 0–7, 8–30,
      31–60, 61–90, later), cumulative requirement and cash left after each bucket against the fund's open bank accounts'
      book balance, the first bucket cash does not cover, required through a chosen date and the shortfall; payments
      under way listed apart; funding source of each voucher (TOR 13.6); Report by; Export.
- [x] 15.2 Statement of sources and application of funds per fund (operating, charity, prize): cash at the beginning,
      sources and applications by counterpart account (direct method, from the posted journals; cash = accounts under
      UACS 101 and the bank accounts' cash accounts), cash at the end, any unexplained difference flagged; Report by; Export.
- [x] 15.4 Checks per fund: issued (with those taken back), net, released and outstanding, per fund and bank account,
      every check listed under its bank account; Report by; Export.
- [x] 15.16 Forecast by month, quarter or year, 1–5 calendar years ahead, per fund, with document and assumption flows
      shown apart and a year summary; scenarios (base, optimistic, pessimistic, other) with yearly assumptions per fund
      growing by a rate and the settlement of open documents (share collected, days late), prepared and approved by
      different people (`rpt.cash_forecast_scenario`, approver ≠ preparer by constraint and service, audit trail);
      baselines saved (`rpt.cash_forecast_baseline*`) and actual versus forecast per period (receipts, payments and
      closing, variance and percent) from the posted journals.
- [x] Screens (Treasury > Cash position and forecast), help, demo (CashPositionForecastDemo: a check voided after
      issue, an approved and a pending scenario, a monthly baseline), unit tests (MultiYearCashForecastTest,
      CashPositionMathTest) and ITs (CashPositionIT, CashForecastScenariosIT).
- [ ] Open with PCSO: the due date rule (billing date plus supplier terms) and the buckets; whether cash requirement
      should also count approved but not yet vouchered obligations; the forecast assumptions per fund (the demo figures
      are illustrative); which accounts are cash for the sources and application statement (UACS 101 assumed).

### Increment 92 (V11_2, -Pcheck9): check status life cycle and journals, TOR 15.5, 15.7, 15.8, 15.10, 15.12, 15.17
Audit (2026-12-11, in code, as COA and PCSO's cashiers would): increment 5 had the statuses prepared, partly signed,
available, released, cancel/stale pending, cancelled and stale with a status history; cancellation and stale tagging went
through the treasurer's approval. But the stale or cancelling entry was only computed at the moment of approval, so the
approver never saw a Journal Entry Voucher and none existed "upon tagging" (15.8); the stale list used today's status and
clearing for any past date and a fixed day count (15.7); there was no timeline per check nor dwell times; no on hand tag,
no "reported as disbursed" tag, and the release kept only a name (no ID, no payee's receipt) (15.12); a blank form spoiled
before use could not be voided, so booklet numbers went unaccounted, and "void" did not appear as such (15.10); the
voucher's paid tag kept no tagger (15.5); a check became available whenever its signing routing ended, even a routing
without the principal signatory, and the proposed 2027 routing put the third signatory after the principal (15.17).
- [x] 15.8 The JEV is generated the moment a check is tagged stale or lost (`chk.check_jev`, lines included), held unposted
      with the CHK_STALE approval; the approver's approval posts exactly those lines (approver and preparer on the
      journal, who and when on the JEV); rejection, return or withdrawal posts nothing; several checks tagged from the stale
      list at once, each with its own JEV and approval. CheckLifeCycleIT.staleTaggingGeneratesAJevHeldForApprovalBeforePosting.
- [x] 15.10 Cancel, return and void (spoiled, written wrongly) after issue generate the reversing JEV on tagging (Dr cash in
      bank / Cr the voucher's payable with the supplier), posted on approval; a blank form spoiled before use is voided by
      number with the treasurer's approval (CHK_FORM_VOID), nothing posted, and the number is never used. "Void" shown as
      such. CheckLifeCycleIT.voidAndCancelGenerateTheirJournalsAndSpoiledFormsPostNothing.
- [x] 15.7 Monitor as of any date (stage rebuilt from the history, days in stage, on hand, reported, stale due, over the
      target time), totals per stage, CSV; timeline per check with every step, who, and hours per stage; stale list as of
      any date as the checks stood that day, with tagging and JEV, totals per bank account, CSV; stale period in months
      (`checks.stale-after-months`, approved setting, six by banking practice) used instead of the days when approved.
      CheckLifeCycleIT, StalePeriodTest.
- [x] 15.12 On hand (custodian, place; one or many; history); release with the receiver's ID, the representative's
      authority and the payee's official receipt (now or later); reports of checks disbursed (numbered, per bank account
      and period) tagging checks reported as disbursed, received or returned by accounting (another person, SOD); tags on
      the timeline and monitor. CheckLifeCycleIT.tagsFollowTheCheckFromPreparationToReleaseAndReport,
      aReportIsReceivedByAnotherPersonOrReturned.
- [x] 15.5 Paid tag per voucher (`chk.paid_tag`: who, when, check or cash, reference; earlier payments backfilled); the
      Paid tags register (paid and unpaid, each billing, receiver and payee's receipt) with CSV. CheckLifeCycleIT.
- [x] 15.17 A check becomes available automatically only once fully signed with the principal signature; a routing that
      ends without the principal leaves it waiting (noted on its history); the pending 2027 routing proposal puts the
      principal last (after the third signatory above the band). CheckLifeCycleIT.availableOnlyOnThePrincipalSignature.
- [x] Screens (Checks > Life cycle and tags; Timeline on each check; release with ID), help, demo (CheckLifeCycleDemo).
- [ ] Open with PCSO: the stale period (six months proposed) and the account of the stale-checks rule (GAM: accounts
      payable or other payables); a released check returned uncashed is handled as lost/stale plus replacement (a
      reversal reinstating the voucher would undo the paid voucher's follow-ups); payments made outside FAS (ADA,
      auto-debit) are not tagged paid by hand here (increment 93 / CL-062 bank formats); printed (template) forms of
      the stale list and the report of checks disbursed (CSV only now).

### Increment 93 (V11_3, -Pcheck3): check preparation, controls and banking, TOR 15.9, 15.11, 15.13–15.15, 15.18, 15.19
Audit (2026-12-11, in code, as COA and PCSO's treasury would): checks were drawn only by printing for an approved voucher
with the CHK_SIGN signatures; there was no manual (hand-written) check with its own approval levels (15.9). The preparer
picked the bank account freely, checked only against the voucher's fund; no rule said which account pays what (15.11).
The funds hard stop ran at preparation against the GL book balance only: no earmark for transfers out or other approved
commitments waiting, no log of refusals, and nothing at release (15.13). Positive pay was one generic CSV of available and
released checks in a date range: no per-bank layout, no file log, no voids, no acknowledgement, no exception decisions
(15.14). Bank statements loaded only through FAS's own CSV template; no bank profiles, no API/SFTP delivery (15.15).
Concurrency rested on the booklet row lock and a unique live check per voucher: no reservations, no durable batch key
against a resubmitted batch, no same-payee/same-amount duplicate check, and no test with real concurrent preparers
(15.18). Batch preparation took a list of vouchers for one account: no filters, totals or select-all, no print queue or
runs, no alignment test, reprints unrestricted, print history only in the generic print log (15.19).
- [x] 15.9 Manual check requests (`chk.manual_check_request`, MC-nnnnn) for an approved voucher with a ground and reason;
      workflow CHK_MANUAL by amount: Treasurer, then Finance Head from 500,000, then GM from 5,000,000 (bands to confirm,
      CL-016); the requester cannot approve; while open the voucher cannot be paid otherwise and its amount is earmarked;
      funds rechecked at approval; drawn only after the last approval by a preparer who approved no level (SOD), taking the
      next booklet number and posting like any check; never printed. CheckPreparationIT.aManualCheckIsApproved…,
      aSmallManualCheck….
- [x] 15.11 Assignment rules (`chk.assignment_rule`, CAR-nnn, versioned, effective-dated, CHK_ASSIGN_RULE approval):
      fund, payee group, kind of claim, office (and those under it), currency, amount band → bank account, by priority.
      Preparation on another account is refused (RULE_ASSIGNS_OTHER_ACCOUNT); batch/one-check preparation and manual
      requests take the account from the rule; the rule used is kept with the check (`chk.check_origin`).
      CheckPreparationRulesTest (pick), CheckPreparationIT.anApprovedRuleAssigns….
- [x] 15.13 Funds available = book balance − transfers out pending approval − open manual check requests (and remittance
      transfers pending), checked at preparation, batch (per account, whole batch), manual request, manual approval,
      replacement and release (no release from an overdrawn account); every refusal logged in its own transaction
      (`chk.funds_refusal`, HIGH audit) and listed; no request carries an override (reflection test).
      CheckPreparationIT.theFundsHardStopHolds…, CheckPreparationRulesTest.noCheckRequestCarriesAFundsOverride.
- [x] 15.14 Positive pay per bank account through its interface profile's layout (CSV or fixed width, header, trailer,
      codes, date and amount formats); issues and voids since the last file, items kept so nothing is sent twice; nightly
      job (`fas.checks.positive-pay-cron`) and on request; file log with SHA-256; download, or send through the outbound
      gateway (bank API channel or SFTP); bank acknowledgement or rejection (rejected items re-sent); exceptions recorded
      with a finding against the issued check and a suggested pay/return, decided by another person.
      CheckPreparationIT.positivePayReports…, CheckPreparationRulesTest.
- [x] 15.15 Bank interface profiles (`chk.bank_interface`, CHK_BANK_INTERFACE approval): bank, spec status DEMO or
      BANK_APPROVED with the bank's reference, positive pay layout, delivery DOWNLOAD/API/SFTP, statement layout (converted
      to FAS's bank statement upload), check stock and print alignment; one profile per account; sample file preview.
      The shipped layouts are labelled demo layouts, not any bank's specification.
- [x] 15.18 Voucher reservations per preparer with expiry (`checks.reservation-minutes`), shown to others and enforced;
      batch request key per preparer (a resubmitted batch returns the same batch); possible duplicates (same payee and
      amount within `checks.duplicate-window-days`) need a reason, kept with the check; concurrent preparers tested with
      real threads (same voucher → one check; different vouchers → consecutive numbers).
      CheckPreparationIT.twoPreparersAtOnce…, reservationsKeysAndDuplicateDetection….
- [x] 15.19 Batch screen with filters, select all, totals per account against funds available, multi-account batches
      (`chk.check_batch`); print queue per account; print runs in number order on the profile's stock and alignment;
      alignment test (voided sample, no number used); confirmation with spoiled forms sent for voiding; reprint only with
      an approved CHK_REPRINT request, used once; print log of originals, reprints (reason, approver) and alignment tests.
      CheckPreparationIT.checksPrintInRunsAndAReprintNeedsApprovalOnce.
- [x] Screen Treasury > Check preparation and banking (7 tabs), help, task links, demo (CheckPreparationDemo).
- [x] Follow-up: simulated bank (demo and tests only, `fas.integrations.allow-simulators`) on outbox channel
      simulated-bank via a new `LocalChannel` extension point: reads the file with the profile's layout, acknowledges it
      (SIMBANK-…) or rejects a malformed one, flags altered/unknown/voided presented checks as exceptions, writes the
      statement in the profile's layout; demo profile BI-DEMO-01 delivers to it.
      CheckPreparationIT.theSimulatedBankAcknowledgesTheFileFlagsAnAlteredCheckAndWritesTheStatement.
- [ ] Open with PCSO: each bank's positive pay and statement specifications, API/SFTP onboarding and credentials
      (CL-031, CL-032, CL-062) to replace the demo layouts; check stock and printers per account (CL-036); the amount
      bands of the manual check levels (CL-016); PCSO's actual assignment rules.

### Increment 90 (V11_0, -Pcheck8): A/P entries to the general ledger, TOR 14.1–14.3
Audit (2026-12-11, in code): vouchers, matched invoices, expense schedules, cancellations, checks and cash payments post
to the GL the moment they are approved or issued, with the supplier on the AP line (subledger SUPPLIER), and the supplier
schedule/reconciliation of increment 88 exists. Missing: no day-by-day AP ledger or proof that each day's AP postings
reached the GL; no summary of GL postings; the confirmation letter counts only approved unpaid vouchers (not the balance
per books), goes to one supplier at a time, cannot be e-mailed, and replies are not recorded.
- [x] 14.1 AP ledger by day (Accounts payable > AP ledger): every posting to the payables control and clearing accounts
      for a day or range (journal, source document with its screen link, supplier, account, fund, debit, credit), day
      totals, the supplier-tagged AP ledger beside the GL movement of the same accounts, and untagged lines flagged.
- [x] 14.1 Daily posting proof: a nightly job (and "Run now") records per business day the AP documents finalised that
      day, their journals, any finalised document without a posted journal, and AP ledger vs GL; kept in
      `ap.daily_posting` with the accountant's review (reviewer different from the system run; who and when); an alert
      (AlertSource) to payables when a day does not agree or is not reviewed.
- [x] 14.2 Summary of GL postings: for a period, fund, Report by and source (payables documents, or every module),
      totals by GL account (debit, credit, net), by day and by source document type, with drill-down to the journals;
      print (document template) and CSV export.
- [x] 14.3 Supplier confirmation: balance per books (GL control accounts for the supplier as of the date) with its open
      items (unpaid vouchers and unvouchered invoices) and reconciling difference; letters prepared in batch (selected
      suppliers or all with a balance over an amount), numbered, printed or e-mailed (private online copy link, like the
      e-invoice) to the supplier's e-mail; the supplier's reply (agree, or their balance with explanation) recorded online
      or by the clerk; differences listed for follow-up; a register of letters sent, replied and outstanding; second
      requests. Format stays PCSO's to confirm (CL-096).
- [x] Screens, help, demo (a reviewed day, a day with a difference, letters sent, one agreed, one disputed), ITs.

### Increment 87: accounts payable, TOR 11
- [x] 11.1: restatement of TOR 1.x for payables; verified against the TOR 1 closures (as built).
- [x] 11.2: payables per fund: voucher number series per fund through `{FUNDPREFIX}` (`ap.dv-fund-prefixes`, default
      CF/PF/OF), numbers taken on submission and voided, never reused; Payables > By fund (unpaid, aging, approved, paid,
      withheld per fund; each fund's series with issued, void and missing counts); aging and supplier ledger by fund.
- [x] 11.3: withholding from the approved table, or the legal default until PCSO approves one (RR 2-98 as amended by
      RR 11-2018; NIRC Sec. 114(C) and RR 4-2021 for 5% VAT; Sec. 116 for 3% percentage tax); base net of VAT for VAT
      payees; entries per supplier VAT status; exemptions by certificate (V10_7 `ap.tax_exemption`), recorded by one
      person and approved by another, remove the taxes they cover; the voucher keeps the exemption used.
- [x] 11.4: DST per month from uploaded sales per game (NIRC Sec. 190 as amended by RA 10963: P0.20 per peso or
      fraction of the ticket price), prepared and approved by different people, one voucher to the BIR, Form 2000 view,
      due five days after the month (Sec. 200(B)); setting `ap.dst`.
- [x] 11.5: LGU shares of the Charity Fund by the outlet's LGU (V10_7 `ap.lgu`, `ap.lgu_agent`): EO 357 s. 1996 for lotto
      (city 5%, municipality 3% + province 2%), 2020 STL Revised IRR for STL; refused while an outlet has no LGU;
      maker-checker; one voucher per LGU; setting `ap.lgu-shares`.
- [x] 11.6: BIR 2307 per voucher (print from the voucher) besides the quarterly certificate; 2306 as built.
- [x] 11.7: BIR returns and remittances page: 0619-E/F, 1600-VT/PT, 1601-EQ/FQ, 1604-E with ATC rows and due dates,
      calendar, QAP alphalist (DAT and CSV), Form 2000.
- [x] 11.8: remittance reports for BIR, GSIS, Pag-IBIG, PhilHealth, SSS, LGUs, NGAs and others from the posted credits
      to each agency's accounts, columns per agency (`ap.remittance-agencies`), CSV.
- [x] 11.9: payee TINs masked unless `ap:tax:confidential`; alphalist and remittance downloads need it and are audited.
- [x] 11.10: Code 128 barcode of the voucher number on screen and on the printed voucher; scan field finds a voucher,
      supplier invoice, request for payment or PO.
- [x] Help, demo (`TaxComplianceDemo`), TaxComplianceIT, TaxDefaultsTest, tax-compliance.test.ts; CL-021, 024, 025,
      048, 050, 051 updated in PCSO-questions.md.
- [ ] Open with PCSO: confirm the legal defaults (ticket prices, LGU base and payout period, ATCs and accounts), each
      agency's upload layout; validate the alphalist DAT with the BIR Alphalist DEVM; 2550Q and SAWT do not arise in AP.

### Increment 94 (V11_4): billing statements, TOR 16.1–16.5
Audit (2026-12-11, in code): one-time bills, recurring schedules, internal customers, grouped accounts, a computed
late-payment penalty the officer may change with a reason, corrections by a replacement bill, a 4,000-character
narrative and statements of account (one customer, number range, billing office, delinquent, consolidated) exist
(increment 57, V5_4). Missing: "templates" are print layouts only, no saved bill content to generate bills from;
recurring schedules cannot be changed; fees are not billed; a penalty changed from the computed amount needs no
approval; bills print with window.print (no logged original/reprint, no correction or revision mark); issued bills'
wording cannot be corrected; no collection instructions; the statement of account is a screen with open items only
(no period activity, running balance, aging buckets, print through a template); "accounts within a department" is
not a filter. Schema for all packages is in V11_4 (written by the lead; builders do not add migrations).
- [x] 16.1 Saved bill templates (`bill.content_template`): customer (optional), fund, office, particulars, narrative,
      collection instructions, lines, due days; kept by billing staff, retired not deleted; one-time bills and recurring
      schedules generated from one (`BillInput.contentTemplateId`, times used). (Builder T, -Pcheck6)
- [x] 16.1 Recurring schedules editable (lines, wording, instructions, end date, due days, auto-finalize) with a reason,
      before/after kept in `bill.recurring_change`; the next bill dates previewed; the bills raised listed. (T)
- [x] 16.1 Penalties and fees: the approved `bill.late-payment-penalty` may list fees (code, name, revenue code, fixed
      amount or rate); the penalty bill carries the penalty and the fees chosen, each adjustable; any amount other than
      the computed is a `bill.charge_adjustment` approved by another person (workflow BILL_CHARGE_ADJUST,
      `bill:charge:approve`, Billing Supervisor) before the bill can be finalized; a billed penalty or fee is reduced or
      waived by a credit note. Internal customers checked. (T)
- [x] 16.2, 16.3 Statement of account: period activity (opening balance, bills, payments, credit and debit notes,
      running balance), open items, aging buckets, consolidated accounts, collection instructions; filters one customer,
      a number range, a department (internal customers of an office and its sub-offices, or the billing office),
      delinquent only; printed through the ACCOUNT_STATEMENT template (one or many customers, logged as originals and
      reprints); 16.2(a) the employees' overdue cash advance statement printed. (Builder S, -Pcheck7)
- [x] 16.4 The bill printed through the BILLING_STATEMENT template: ORIGINAL then REPRINT — COPY n (doc.print_log);
      a replacement names the bill it corrects; an issued bill's wording (particulars, narrative, collection
      instructions) is revised with a reason (`bill.bill_revision`) and reprinted as a revised copy. (Lead, -Pcheck5)
- [x] 16.5 Narrative up to 20,000 characters, paragraphs kept on print; collection instructions on the bill, defaulting
      from the customer, then the setting `bill.collection-instructions`, fixed at finalization. (Lead)
- [x] Screens, help, demo, ITs; notes `inc94-notes.csv`.
- [x] Placeholders for what PCSO has not decided (2026-12-11): the Settings screen shows a placeholder beside each
      billing setting (`ConfigPlaceholders`, `BillingPlaceholders`: penalty and fees, collection instructions, payment
      priority, taxes, seller, BIR real-time), marked PLACEHOLDER and in force only once proposed and approved; the
      statement wording is marked PLACEHOLDER in the sample layouts; a department covers BOTH / INTERNAL / RAISED
      (`departmentScope`). CL-109 to CL-114 filled, see next item.
- [x] Open items built (V12_5): **Change and resubmit** of a penalty bill whose adjustment is waiting, rejected or
      withdrawn (draft cancelled, approval withdrawn, new penalty bill linked; CL-114); statements of account e-mailed
      to customers and kept with their outcome (`bill.statement_mail`; CL-079). Demo: a rejected waiver left to
      resubmit, a statement e-mailed.
- [x] No gaps (V14_3, 2026-12-11): billing placeholders are in force until PCSO approves its own
      (`ConfigPlaceholders.inForceUntilApproved`, `ConfigLookup.effective` falls back to them; Settings says
      "Placeholder in force"). Values from Philippine rules: penalty at the legal rate 6% a year (Civil Code Art. 1169,
      2209; BSP MB Circular 799), no fees; credited to Fines and Penalties; payment order Civil Code Art. 1253; VAT 12%
      (NIRC Sec. 108); EIS within three days (RR 8-2022); seller block with TIN and permit left as zeros (real data).
      Statement wording is our own, no longer marked placeholder. Penalty lines keep their charge code
      (`billing_line.charge_code`) instead of being found by wording. Statements of account e-mailed monthly
      (`bill.statement-email-monthly`, the 5th, last month, customers with a balance and an address; kept as automatic).
      Cash journal print reads journals 1,000 at a time (SQL Server 2,100-parameter limit). Nothing open.

### Increment 89 (V10_9, -Pcheck2): processing of payments, TOR 13
Audit (2026-12-11, in code): already built were the PO retrieval into the RFP (13.2), computed AP lines (13.5), the
three-way match with tolerances, exception report and Department Manager approval (13.3, 13.4), voucher approval by
amount band (V9_2), budget checks with hard/soft control (13.9), several billings per DV (13.10), automatic reversal on
cancellation (13.11), per-fund DV series (13.7, increment 87), aging, supplier ledger, prepaid/accrued schedules and the
AP_VOUCHERS dataset (13.8). Missing: a default document checklist, typed RFP and PCV attachments, ORS/BURS on the DV,
sources and application of funds, billing receipt dates and tracking, a penalty with no PCSO rule, extensions and a
penalty report, recorded transmittal slips, a payment register beyond checks, the DV printed with its check, a
processed petty cash schedule.
- [x] 13.1 Kind of claim per RFP; COA Circular 2012-001 checklist built in until `ap.claim-types` is approved; scanned
      documents per kind (owner PAYMENT_REQUEST and PETTY_CASH_VOUCHER); submission refused with what is missing.
- [x] 13.3 Unmatched data by reason (summary endpoint, deliveries not invoiced included); AP_INVOICES dataset.
- [x] 13.6 `ap.dv_funding` (BURS number, allotment class, funding source) until approval; on the DV print; sources and
      application of funds per fund with vouchers lacking a BURS flagged.
- [x] 13.7 Per-fund series of increment 87 verified (as built).
- [x] 13.9 The DV preview reports a missing budget line or allotment on the line instead of failing (availability read
      in its own transaction, so the read-only preview is not marked rollback-only); ProcessingOfPaymentsIT.
- [x] 13.8(4) Schedule of processed petty cash fund; 13.8(5) AP_BILLINGS dataset.
- [x] 13.12 Billing received dates; billings tracked across RFP, invoice and DV with stage and age buckets.
- [x] 13.13, 13.14 Statutory default (IRR of RA 12009 Sec. 71.1.4), extensions/force majeure/suspensions approved by
      another officer (`ap.delivery_extension`) moving the due date, cap cumulative per PO, penalty report with
      accruing damages and contracts at the rescission threshold.
- [x] 13.15 Transmittal slips TS-yyyy-nnnnn (`ap.transmittal`, `ap.transmittal_item`) with receipt; default
      TRANSMITTAL_SLIP template.
- [x] 13.16 Payment register, every method. 13.17 DV_WITH_CHECK print (billings, charges, taxes, BURS, check).
- [x] Screen Payables > Processing of payments; RFP checklist, PCV receipts, DV funding and print buttons; help;
      demo `PaymentProcessingDemo`; ProcessingOfPaymentsIT; notes `inc89-notes.csv`; CL-017/018/096 updated.
- [ ] Open with PCSO: its penalty rule and income account, checklists per kind of claim, the transmittal slip layout.

### Increment 101 (no migration, -Pcheck4): PCSO rules as approved demo versions, CL-017/018/021/024/025/048/050/051/086/096
Audit (2026-12-11, in code): the penalty rule had no approved version and no `AP_VOUCHER / PENALTY` posting rule in the
demo (the statutory default applied, and no demo voucher carried a penalty); `ap.claim-types` was not approved (the
built-in COA list showed "until PCSO approves"); the demo withholding table was a two-line placeholder ("not a BIR
rate"); `ap.dst` and `ap.lgu-shares` were approved but did not cover the digit games (no LGU rule); the remittance
agencies and fund prefixes showed "Built-in default"; the transmittal slip was the default "PCSO may replace" layout.
- [x] Late-delivery penalty: approved demo rule (IRR of RA 12009 Sec. 71.1.4) and posting rule to 40202230 Fines and
      Penalties-Business Income; a demo PO delivered 25 days late, penalty P750.00 set by Olga, approved by Dina,
      deducted on the DV and posted when Carla approves it (`PcsoRulesDemo`).
- [x] Kinds of claim: approved demo `ap.claim-types` (15 kinds incl. infrastructure, consultancy, professional services,
      salaries, prizes, charity/medical assistance, cash advances, petty cash) with COA Circular 2012-001 documents;
      approved after every other area (`PcsoRulesDemo.afterAllAreas`), so the portal now requires them on requests
      and vouchers; e2e payment-requests spec chooses the kind and files its documents.
- [x] Transmittal slip: PCSO-style demo layout approved as a new template version (the pending restore rejected).
- [x] Tax tables: approved demo withholding table with BIR ATCs and its posting rules; DST and LGU tables built over
      every game in the demo; remittance agencies and fund prefixes approved; all by a second person. Tax settings
      shows no default; the basis reads "PCSO's approved version" instead of the setting code.
- [x] Wording: "until PCSO approves" removed from Tax settings, the request checklist and help; CL entries in
      `docs/PCSO-questions.md` marked "Demo built; PCSO may replace". `PcsoRulesDemoIT` (4 tests), DemoDataIT.

### Increment 102 (V12_2, -Pcheck5): PCSO decisions as approved demo versions, CL-011/017/021/022/054/057/083
Audit (2026-12-11, in code): per-game ratios existed for lotto and digit games only, with no authority shown and no STL
or instant game, and the transfer breakdown showed the legal 55/30/15 only; the fund utilization reports ran on the
built-in default format; `checks.preparation-sla-hours` had no approved value ("No target time is approved yet") and
counted elapsed hours only; receipts were numbered per fund and office, not per cashier, and the counter took cash and
checks only; JEVs came from one yearly series with no fund or book in the number and no monthly reset.
- [x] Per-game ratios: approved demo table for every game with its authority (lotto, digit, STL, instant; RA 1169 base
      with demo variations), driving the allocation postings; listed per game and fund in the breakdown of fund
      transfers of collections and on Revenue > Games.
- [x] Fund utilization: the three FUND_UTIL layouts approved as demo statement layouts (proposed and approved by two people).
- [x] Check target: 24 working hours approved (`checks.preparation-sla-hours`, new `checks.preparation-sla-basis`
      WORKING_HOURS on the workflow calendar); working hours per check shown; two demo checks over the target.
- [x] Receipts per cashier (`cash.receipt-numbering`, per office; demo AR_CASHIER: Leo C01, Rod C02); card payments
      (last 4 digits only) and bank transfers with split tenders, posted to card clearing or the bank credited;
      acquiring-bank settlements (`cash.card_settlement`, net to the bank, fee to Bank Charges) on a Card settlements
      tab; collection summary, receipts and ad hoc dataset show card and transfer amounts; neither goes on a deposit slip.
- [x] JEV numbering per fund and book (`accounting.jev-numbering`, monthly reset added to number series), demo
      JEV-CF-GJ-2026-12-0001 style; Numbering > Continuity lists every scope with first, last and missing numbers.
- [x] Wording and docs: help updated; CL entries in `docs/PCSO-questions.md` marked "Demo built (Inc 102); PCSO may
      replace". Tests: CounterPaymentsIT, JevNumberingIT, JevNumberingTest, ReceiptNumberingTest, NumberFormatTest.

### Increment 110 (V13_0, -Pcheck9): TOR 15 remaining gaps in the check life cycle, 15.5, 15.7, 15.10, 15.12
Audit (2026-12-11, in code, after increment 92): a released check could only be tagged stale or lost and replaced; there
was no way to void one returned uncashed and put its voucher back to awaiting payment (the paid tag could not be lifted,
the budget stayed disbursed, and a second payment's budget move would have been skipped as a duplicate key). The stale
list and the report of checks disbursed were CSV only. A voucher paid outside FAS (ADA, auto-debit, bank debit) could not
be tagged paid at all: the voucher's payment method allowed only CHECK and CASH, and nothing read the bank statement's
debit lines for it. Found on the way: chk.check_status_history.changed_at (and check_replacement.replaced_at) were
written in the JVM's zone while every reader treats them as UTC, so after 16:00 Manila on a +08:00 JVM a day's status
changes dropped out of "as of today" reports (CheckLifeCycleIT, PayablesAndChecksIT); the two writers now write UTC.
- [x] 15.10 Void after release: a released check returned uncashed (to the cashier, or reported by the bank) is voided
      through CHK_RELEASED_VOID, approved by someone other than the requester; the reversing JEV (event VOIDED) is
      generated on tagging and posts on approval, reinstating the payable; the voucher goes back to awaiting payment
      (DisbursementApi.paymentVoided: budget disbursed back to actual, paid tag lifted with who, when and why); the
      number stays voided; refused once the bank paid it (cleared, or on a bank statement) and for replacement checks;
      on the timeline and in Life cycle and tags > Voided after release. CheckLifeCycleGapsIT
      .aReleasedCheckReturnedUncashedIsVoidedAndItsVoucherAwaitsPaymentAgain, aCheckTheBankPaidIsNotVoidedAndTheRequesterCannotApprove.
- [x] 15.7, 15.12 Printed forms through the document templates: STALE_CHECKS_LIST (as of a date, bank, fund) and
      CHECKS_DISBURSED_REPORT (each report), demo layouts labelled as such, PCSO heading, certification and signature
      blocks, original/reprint print log; Print (PDF) beside the CSV and on each report. CheckLifeCycleGapsIT
      .theStaleListAndTheReportOfChecksDisbursedPrintThroughTheTemplates, CheckLifeCycleDocumentsTest.
- [x] 15.5 Payments made outside FAS (ADA, auto-debit, bank-initiated debit): tagged paid by hand (method, bank
      reference, date) or confirmed from a bank statement debit line (FAS upload or a bank's file through its interface
      profile's statement layout) with vouchers suggested by amount, payee and reference; one voucher at a time,
      approved by another person (CHK_OUTSIDE_PAY); the approval posts Dr payable / Cr bank (as a cash payment posts),
      writes the paid tag, matches the statement line (BOOKED) and marks the voucher paid. CheckLifeCycleGapsIT
      .paymentsMadeOutsideFasAreTaggedOneByOneApprovedAndPosted.
- [x] Demo (CheckLifeCycleGapsDemo; DemoDataIT 4/4), help, screens (Checks: Void after release; Life cycle and tags: Voided after
      release, Paid outside FAS, Print (PDF)); pcso-decisions.md rows 8–10 updated.

### Increment 111 (V13_1 only if needed, -Pcheck3): TOR 15 remaining gaps in check preparation, 15.9, 15.13, 15.19
Audit (2026-12-11): the profile's offsets were stored and shown but not applied to the print; no test reached the GM level
of a manual check; a funds refusal raised while the attempt's own transaction held the audit chain was audited inside that
transaction and lost with its rollback. No migration was needed.
- [x] 15.19 Printer alignment offsets of the bank interface profile applied to the printed check (and the alignment test):
      new document data key `PRINT_OFFSET`; the template service shifts the filled form (relative position, mm) on screen
      and on paper; the alignment test uses the offsets recorded with its run. Checks print as HTML in the browser; there is
      no server-side PDF. CheckPreparationIT.positivePayReportsIssuesAndVoids… (shifted), checksPrintInRunsAndAReprint… (no
      profile, unshifted).
- [x] 15.9 Test reaching the General Manager level (amount from 5,000,000) of a manual check request: 5,000,000.00 through
      Treasurer, Finance Head and GM (three people) and drawn; 4,999,999.99 approved without a GM task.
      CheckPreparationIT.aManualCheckOfFiveMillionGoesThroughAllThreeLevelsAndOneCentavoLessSkipsTheGeneralManager.
- [x] 15.13 A funds refusal's audit entry is never lost, even when the audit chain is held by the attempt's own transaction:
      written in its own transaction at once, or after the attempt's transaction ends (afterCompletion, commit or rollback)
      in its own transaction; the entry names the refusal row. CheckPreparationIT.aSmallManualCheckNeeds… (rolled-back
      approval: refusal row and HIGH audit entry kept). Residual: a JVM crash between the rollback and that write loses it.

### Increment 112 (V13_2, -Pcheck6): petty cash, TOR 17.1–17.2
Audit (2026-12-11, in code): vouchers were numbered from a series and unique (17.1), but "matching expenses" had no
receipts behind it: a voucher was one amount on one account, with no receipt number, supplier or date, no cash
advances and no liquidation, and nothing stopped one receipt being claimed twice. The balance "as of a date" (17.2) was
worked out from the vouchers' status today, so a past date showed today's replenishments as if they had happened then;
nothing was kept of the balance upon each replenishment, and the custodian's cash count had nowhere to go.
- [x] 17.1 Receipts recorded against the voucher's PCV number (`cash.petty_cash_expense`): kind (official receipt, sales
      or cash invoice, certification in lieu), number, date, supplier and TIN, particulars, account, amount; a voucher
      paid against receipts must total them; a receipt (kind, number, supplier by name or TIN) matched to another live
      voucher is refused with that voucher's number.
- [x] 17.1 Cash advances from petty cash, liquidated with their receipts by the custodian: change returned to the fund,
      an overspend paid out of it (within the cash on hand and the limit per voucher); advances are replenished only once
      liquidated; the replenishment voucher lists each PCV number with its receipts' total and charges their accounts.
- [x] 17.1 Matching: a voucher found by its PCV number (receipts, change or top-up, replenishment that reimbursed it,
      scanned documents, days open); per fund and period every voucher with its match (open or overdue advance, matched,
      in a replenishment, replenished, does not match).
- [x] 17.2 Balance as of any date from dates kept on each voucher (liquidated, replenished, cancelled): imprest less
      advances out less matched vouchers not yet replenished, as the fund stood on that date; replenishment point and
      overdue advances flagged; the Petty Cash Fund Record shows refunds and overspends and agrees with it.
- [x] 17.2 Upon replenishment: the computation shown before submitting (cash on hand, vouchers and accounts, advances left
      out, balance upon replenishment) and kept (`cash.petty_cash_replenishment`) with the custodian's cash count and its
      difference (explained above the tolerance), and the balance when the check is released.
- [x] Placeholder setting `cash.petty-cash-liquidation` (advances allowed, 5 days to liquidate, replenish at 25%, no
      count tolerance) and a placeholder for `cash.petty-cash-rules` (15,000.00 a voucher, GAM): shown on Settings, not in
      force (`PettyCashPlaceholders`); recorded as placeholders in use, nothing asked of PCSO (CL-115, question 123).
- [x] Screens (Petty cash: Find voucher, Match, Liquidate, receipts on a new voucher, tabs Matching by PCV number, Balance
      as of a date, Replenishments; Replenish dialog with the cash count), help, demo `PettyCashMatchingDemo`,
      `PettyCashMatchingIT` (2), `PettyCashPlaceholdersTest`; `BankReconAndPettyCashIT` unchanged and passing; notes
      `inc112-notes.csv`.
- [x] Open items closed with placeholders: the printed Petty Cash Voucher carries the receipts matched to it, their
      total and the liquidation of an advance in a schedule under the COA form (layout marked PLACEHOLDER;
      `CashDocumentsTest`, PettyCashMatchingIT); in the demo both petty cash settings run as approved demo versions of
      their placeholders (an overdue advance and the replenishment point show); decisions table
      `docs/evidence/tor-17/pcso-decisions.md`.
- [x] Placeholders sourced from Philippine rules and filled, not open (V15_3 puts the sources in the settings'
      descriptions): advances through a PCV (GAM Vol. I ch. 6 Sec. 38); liquidation as soon as the purpose is served (Sec.
      14; 5 days placeholder); replenishment at 75% disbursed (Sec. 35); 15,000.00 a transaction (Sec. 35); shortages a
      receivable from the custodian (Sec. 42-43; PD 1445 Sec. 105); certification in lieu of a receipt up to 300.00
      (COA Circular 2017-001), now enforced (`CERTIFICATION_LIMIT`; PettyCashMatchingIT, PettyCashPlaceholdersTest).

### Increment 100 (V12_0, -Pcheck2): PCSO system feeds and SMS budget, CL-033/034/041/047

Demo built without waiting for PCSO; every value is marked (demo) and stays configurable.

- [x] 27.3.1/27.3.2, CL-033 Lottery sales feed: daily message (JSON or CSV, record count and control total) from the simulator behind the same adapter as PCSO's HTTPS endpoint; sales and prizes become SALES and PRIZES uploads for approval.
- [x] 27.3.2, CL-034 HRIS feed: employee master changes compared with the FAS list; payroll per period and office and remittances of deductions become a JOURNALS upload for approval.
- [x] 27.3.2, CL-047 CSIS feed: approved guarantee letters become one Charity Fund disbursement voucher per hospital (DisbursementApi), with the demo limit per letter.
- [x] 9.1/9.2 Scheduled and on-demand pull, idempotency by the sender's record ID, format and business checks, rejected queue with retry and close-with-reason, reconciliation of counts and totals per run, audit, status on Integrations (PCSO system feeds tab and the integration map).
- [x] 8.2, CL-041 SMS: approved demo provider profile (₱0.50 per 160-character part, quota, 80% alert), monthly SMS budget (₱600.00 demo) with bell alerts at 80% and when used up, simulated delivery receipts, usage and cost per month and office against the budget (completes increment 83).
- [x] Demo (PcsoFeedsDemo): interface account, four outlets, three hospitals, feeds on and pulled for four days, earlier uploads approved, a closed rejection, an SMS campaign crossing 80% of the budget.
- [x] Tests: PcsoFeedsIT (4), NotificationCenterIT (8), DataIntegrationIT (4), DemoDataIT.

### Increment 120 (V14_0, -Pcheck): bank reconciliation, TOR 18.1–18.4
Audit (2026-12-11, in code): statement upload with checker approval (IMPORT_BANK_STATEMENT), automatic and manual
matching of checks and deposits, the reconciliation as of a date per account with its outstanding checks, kept
reconciliations with review, and bank interface profiles converting a bank's file (increment 93) exist. Missing: the
outstanding checks list is computed on request for one account, never generated daily for all accounts; issued versus
cleared is not compared per account and day; investment accounts have no bank data upload; no schedule says which
files are expected daily or otherwise, and a missing file goes unnoticed; bank transactions cannot be downloaded for
several accounts at once in PCSO's format; no daily reconciliation across funds and accounts of checks issued, checks
disbursed and the uploaded statements. PCSO's formats are not known: placeholders and demo values, marked as such.
- [x] 18.1 Daily run (nightly job and on demand) over every bank account, no limit: checks issued, released and cleared
      that day, and the outstanding checks list kept per account and day (`brec.daily_run`, `brec.daily_run_account`,
      `brec.daily_outstanding`); downloadable as CSV.
- [x] 18.2 Investment account statements: upload type INVESTMENT_STATEMENT, loaded only after a checker approves
      (IMPORT_INVESTMENT_STATEMENT), compared with the investments on file (`brec.investment_statement_line`).
      Statement schedules per account (DAILY, WEEKLY on chosen days, MONTHLY on a day; cash or investment file)
      proposed by one person and approved by another (`brec.statement_schedule`); a late file is flagged in the daily run
      and as an alert.
- [x] 18.3 Download of bank transactions for several accounts at once in PCSO's format (setting `brec.download-format`,
      placeholder until PCSO gives its format; built-in layout until one is approved); audited.
- [x] 18.4 Daily reconciliation per account and fund: issued, released (disbursed), cleared by the uploaded statement,
      outstanding, statement balance against book balance, difference and status; reviewed by someone with
      `brec:recon:review`.
- [x] Screens (Bank reconciliation: Daily reconciliation, Investment statements, Schedules, Download), help, demo, IT;
      notes `inc120-notes.csv`. Tests: BankReconDailyIT (4), BankReconAndPettyCashIT (5), DailyReconRulesTest (3), DemoDataIT.
- [x] Placeholders and samples for what PCSO and the banks have not sent: `docs/samples/bank-files` (download format,
      bank and investment statements, schedules); questions 124–127 in `docs/PCSO-questions.md`.

### Increment 130 (V15_0 if needed, -Pcheck10): TOR 15 placeholders instead of PCSO decisions, 15.1, 15.2
Audit (2026-12-11, in code): increment 91 left four PCSO decisions as fixed code. The due-date rule was in the SQL of
`CashRequirementReport` (latest billing's received or invoice date, else the voucher date, plus the supplier's terms;
none = 0). The seven due buckets were a constant list. Obligations not yet vouchered were never counted. The cash
accounts of the sources and application statement were hard-wired as UACS "101" plus the bank accounts' GL accounts.
The forecast's assumptions were demo scenarios with nothing marking them as placeholders, and no default scenario.
`fr.cash-accounts` exists (statement of cash flows) but has no value in force until approved and names exact accounts
only, so 15.2 gets its own setting rather than reusing it. The obligations come from approved purchase orders
(`procurement.purchase_order`) less what is on a voucher through `ap.supplier_invoice`. The budget keeps no ORS or BURS
document of its own, only commitment stages in `bud.budget_ledger_entry`.
- [x] 15.1 Due-date rule (`checks.cash-requirement.due-date-rule`: BILLING_RECEIVED_PLUS_TERMS, INVOICE_DATE_PLUS_TERMS,
      VOUCHER_DATE_PLUS_TERMS, VOUCHER_DATE_PLUS_FIXED_DAYS with fixedDays; defaultTermsDays), due buckets
      (`checks.cash-requirement.buckets`, checked contiguous and not overlapping) and obligations
      (`checks.cash-requirement.include-obligations`): approved, effective-dated settings (V15_0 keys,
      `CashRequirementSettings`, `CashRequirementSettingsValidator`). Today's values are placeholders in force until approved
      (`CashRequirementPlaceholders`, shown on Configuration). The report heading lists each rule in force as placeholder
      or approved with its date (`CashRequirementSettingsTest`, `CashPositionMathTest`).
- [x] 15.1 When switched on, approved POs not yet vouchered (ordered less vouchered, due their expected delivery plus the
      terms) are their own section and count in each bucket and the cumulative requirement. The IT covers the switch off,
      then on with a fixed-days rule and three custom buckets, then off from tomorrow (`CashPositionIT`).
- [x] 15.2 Accounts counted as cash come from the approved setting `checks.fund-sources.cash-accounts` (placeholder
      {"accounts":["101"],"includeBankAccounts":true}; each code with the accounts under it; checked against the chart).
      The statement names the basis in force (`FundSourcesCashAccounts`, unit test and `CashPositionIT`).
- [x] 15.16 Default scenario: a scenario may be marked placeholder and default from a date (V15_0 columns). The forecast
      opens on the approved default in force (the latest date not after today) and labels a placeholder. PCSO's own
      default replaces it from its date. The demo base case is "Placeholder base case (demo)" (`CashForecastScenariosIT`).
- [x] Screens: "Rules in force" on the cash requirement and sources tabs, the obligations table, the "Default scenario in
      force" choice, and the placeholder and default fields in the scenario editor. Help: cash-position.ts. Demo:
      CashPositionForecastDemo approves the four settings with their placeholder values. Decisions:
      docs/evidence/tor-15/pcso-decisions.md rows 1–5.

### Increment 131 (V15_1, -Pcheck9): TOR 15 loose ends in the check life cycle, 15.5, 15.10
Audit (2026-12-11, in code, after increment 110): a check's History button asked only for CHK_CHECK, CHK_CANCEL and
CHK_STALE under the check's ID and number, so approvals kept under their own request's ID (CHK_RELEASED_VOID,
CHK_REPRINT, CHK_FORM_VOID) and the signing approvals (CHK_SIGN) never showed; the shared timeline took at most five
workflow types and had no way for a module to add related references. A payment tagged paid by hand stayed unlinked to
its statement debit for ever: nothing ran when a statement arrived, so the line sat unmatched in the reconciliation.
OutsidePayments refused every foreign-currency voucher (FOREIGN_CURRENCY_VOUCHER) and the suggestions filtered them
out, and a foreign-currency bank account could be picked for a peso voucher. The returned-uncashed handling (row 8 of
pcso-decisions) had both ways but no default; the stale-checks account in the demo was Unclaimed Balances (29999050), not
Other Payables; the two printed forms were labelled "Demo layout: PCSO to confirm the format".
- [x] 15.10 A check's History lists the approval of its void after release, and its signing, reprint, spoiled-form,
      cancellation and stale approvals: DocumentDataSource.relatedRefs lets a module add the IDs of requests approved
      under their own ID (CheckDocuments: void after release, reprints, a spoiled-form void of the same number and
      account); the timeline takes up to 8 workflow types; ChecksPage asks for CHECK_HISTORY_TYPES
      (CheckLifeCycleGapsIT.aChecksHistoryListsItsVoidAfterReleaseApproval).
- [x] 15.5 A payment tagged paid by hand is linked to its bank statement line automatically when the statement arrives:
      StatementImport calls checkmanagement.StatementDebitLinks after its lines are matched to checks; OutsidePaymentLinks
      links an approved, unlinked payment to an unmatched debit of the same account and amount, dated within
      checks.outside-payment-link-days (placeholder 5) of the payment, carrying its bank reference, when neither side has
      another such fit; the line is marked MATCHED/BOOKED to the payment's journal, nothing is posted again; how, by whom
      and when are kept (line_linked_how AUTO/CONFIRMED/REQUEST). Fits by amount and date alone, or several by reference,
      wait for a person (GET outside-payments/to-link, POST outside-payments/{id}/link); a line that arrives before the
      approval is linked on approval (CheckLifeCycleGapsIT.aHandTaggedPaymentIsLinkedToItsStatementLineWhenTheStatementArrives).
- [x] 15.5 Peso ADA, auto-debit or bank debit paying a foreign-currency voucher: the pesos at the day's approved rate, the
      bank's rate given on the request (with its reason), or the rate the statement debit implies; on approval the payable
      is cleared at its carrying amount and the realized exchange gain or loss posted through ForeignExchangeApi.settle,
      as a check's (increments 70, 79); a foreign-currency bank account pays only vouchers in its currency
      (CheckLifeCycleGapsIT.aForeignCurrencyVoucherIsPaidByAPesoAdaWithTheExchangeDifferenceRealized).
- [x] 15.10 The default way a released check returned uncashed is handled is the setting
      checks.returned-uncashed-handling (VOID_AFTER_RELEASE, placeholder; or LOST_STALE_REPLACE), validated, approved by two
      people; the checks screen offers the default first and keeps the other (GET life-cycle/returned-uncashed-handling).
- [x] 15.8 The demo's stale-checks posting rule is a labelled placeholder: Other Payables (29999990) per the GAM.
- [x] 15.7, 15.12 STALE_CHECKS_LIST and CHECKS_DISBURSED_REPORT are FAS's own complete placeholder layouts (forms
      FAS-CHK-S01 and FAS-CHK-D01: form number, repeated column headings, signature over printed name and date blocks,
      a note on each column and how to replace the layout), labelled "Placeholder layout"
      (CheckLifeCycleGapsIT.theStaleListAndTheReportOfChecksDisbursedPrintThroughTheTemplates, DemoDataIT).

### Increment 132 (V15_2, -Pcheck3): TOR 15 loose ends in check preparation, 15.9, 15.13
- [x] 15.13 A sweep writes the audit entry of any funds refusal that has none, so none is lost even after a crash:
      chk.funds_refusal.audited_at / audit_late (V15_2) set in the same transaction as the entry (written once); the
      sweep runs at startup and every 5 minutes when scheduling is on, marks the entry written late
      (CheckPreparationIT.theSweepWritesTheAuditEntryOfARefusalLeftWithoutOneAndOnlyOnce).
- [x] 15.9 Manual-check amount bands and levels kept as approved, effective-dated settings, not built-in values: the
      engine reads only the approved routing of CHK_MANUAL; the shipped version (Treasurer; Finance Head from 500,000;
      GM from 5,000,000) is shown as the placeholder on the Manual checks tab (GET /api/v1/checks/manual/levels)
      (CheckPreparationIT.changingTheApprovedRoutingChangesTheManualCheckLevels).
- [x] 15.14, 15.15 Complete placeholder bank file layouts labelled "Placeholder layout", documented field by field in
      docs/technical/bank-file-layouts.md: positive pay PP-CSV-01 and PP-FIX-01 (fixed width), statements ST-CSV-01
      and ST-940-01 (MT940 style); offered in the profile dialog (GET /api/v1/checks/bank-interfaces/placeholder-layouts)
      (PlaceholderLayoutsTest).
- [x] 15.19 Placeholder check stock CS-BLK-01: blank stock with the E-13B MICR line, the CHECK document's built-in
      placeholder template; BRSTN per account in setting checks.micr-brstn (V15_2)
      (CheckPreparationIT.theMicrLineCarriesTheApprovedBrstnOrThePlaceholder).
- [ ] 15.11 A complete placeholder assignment rule set approved in the demo: operating (head office, NCR-01), charity,
      prize (CheckPreparationDemo, DemoDataIT).
- [x] docs/evidence/tor-15/pcso-decisions.md rows 11–16: the placeholder in force and how to replace each; only the
      real bank connections and credentials stay open.

### Increment 133 (no migration unless V15_3, -Pcheck11): server-side PDF of every printed form
- [ ] Every document the template engine prints (CHECK, DV, JEV, ORs, COA forms, reports such as the stale list and the
      report of checks disbursed) can be downloaded as a PDF made on the server, with the same print log
      (ORIGINAL / REPRINT — COPY n) as the browser print; page size and margins per template; fonts embedded.

### Increment 140 (V15_5, -Pcheck7): revenue allocation, TOR 19.1–19.13
Audit (2026-12-11, in code): increment 7 built the allocation of uploaded sales by game ratios (fund and category), the
agents' receivables per fund (19.12), effective-dated ratios with maker-checker (19.10, 19.13), the allocation report by
area, region or branch over a date range (19.3, 19.7), the agents list filtered by office (19.6), the forfeiture report
(19.11) and recalculation (increment 30). Missing: no ratios at all until PCSO approves some, so a new game is never
allocated (19.2, 19.4, 19.8); no daily or monthly breakdown (19.3); no further distribution of a fund (19.9); no history of
a game's ratios on the revenue screen (19.10); forfeitures reported but never booked (19.11; CL-073); no report on the
agents' master file by office (19.6); the demo had only Luzon/NCR, not the TOR's areas and regions. All of it built
below with FAS's own formats as placeholders, no gap left waiting for PCSO.
- [x] 19.2, 19.4, 19.8 An entry for every game (`"game":"*"`) in `rev.allocation-rules`: a game without ratios of its own
      (existing or added later) is allocated at once by it. Placeholder: RA 1169 Sec. 6 as amended by BP 42 (55/30/15,
      printing cost 3% within operating, marked PLACEHOLDER).
- [x] 19.3, 19.5 Allocation report with Period (whole range, daily, monthly) by area, region or branch; CSV download.
- [x] 19.6 Agents by office (area, region, branch): agents, active, bonds, expired bonds and agreements; master file CSV.
- [x] 19.7 Unchanged (three funds by office), now also per day and month.
- [x] 19.9 Further distribution of each fund: setting `rev.fund-distribution` (fund → parts with rates adding to 1),
      report and CSV by period and office. Placeholder: charity 30% mandated contributions / 50% medical / 20% other
      programs, operating 40/50/10, prize 100% to prizes.
- [x] 19.10, 19.13 Ratio history per game: each span of dates the same ratios were in force, authority, proposer, approver,
      reason (from the approved config versions; `ConfigLookup.approvedHistory`).
- [x] 19.11 Forfeitures booked once each (`rev.prize.forfeiture_journal_id`): setting `rev.forfeiture-treatment`
      (placeholder PRIZE → CHARITY, RA 1169 Sec. 6), posting rules PRIZE_FORFEITURE (PRIZE, DUE_TO, DUE_FROM, FORFEITED);
      placeholder claim period 365 days.
- [x] 19.12 Unchanged.
- [x] Screens (Revenue allocation: Period and Download on Allocation, Fund distribution tab, Ratio history, Book forfeited
      prizes; Accounts receivable: Agents by office), help, demo (Visayas and Mindanao areas, STBR, NCL, Visayas and
      Mindanao regions with a branch, agents, sales and prizes each), notes `inc140-notes.csv`. Tests:
      RevenueAllocationGapsIT (4), FundDistributionRulesTest (4), DemoDataIT.

### Increment 150 (V16_0 if needed, -Pcheck4): loose ends in TOR 1–19
Audit (2026-12-12, in code): SchemaDocsIT failed on 16 tables whose migration comment is separated from CREATE TABLE
(and could not read column comments on `ALTER TABLE x.[name] ADD`); the RCDisb only printed; the drilldown of a
consolidated statement showed the accounts as booked, so it did not agree with the consolidated amount; the post-closing
trial balance by dimension had no test; Increment 87 put `barcodeImage` in the DV data but no template printed it, and
receipts and checks had none; ModularityTest and ArchitectureTest.noJdbcTemplate failed only because ArchUnit's
`DoNotIncludeTests` knows `target/test-classes`, not `target-check*/test-classes`; the 1604-E and 1601-FQ alphalist DAT
did not follow BIR's layout. No migration was needed (no V16_0).
- [x] SchemaDocsIT: descriptions for the 16 tables in `backend/src/test/resources/schema-notes.properties`, which now also
      takes columns (`schema.table.column`; `chk.check.cancel_kind`); bracketed ALTER TABLE names read; `docs/technical`
      regenerated, `migrations.md` lists every migration up to V15_5 (purposes come from each script's header).
- [x] RCDisb (COA App. 41) on screen on Cash and check reports, as printed (cancelled left out), with Export; the DV
      number opens the voucher, the account its general ledger (`CashReports.DisbursementRow.dvId`); help.
- [x] Consolidated drilldown: `eliminate` on the statement-line drilldown; each reciprocal account is followed by its
      elimination entry (`AccountPart.elimination`, "Consolidation" chip, no ledger button), so the parts equal the
      consolidated amount; one office is never consolidated; the Dated reports page keeps `eliminate` on the way down.
- [x] Post-closing trial balance by dimension: PostClosingByDimensionIT (region, its branch, another region; FY 2134).
- [x] Barcodes: shared `Barcodes.code128`; `barcodeImage` on the cashier receipt (CASH_RECEIPT_BIR), the e-invoice
      (BIR_INVOICE), the check (CHECK, on the stub, not the face) and DV_WITH_CHECK (`checkBarcodeImage` too); printed by
      the sample templates (DISBURSEMENT_VOUCHER, DV_WITH_CHECK, CASH_RECEIPT_BIR, BIR_INVOICE, CHECK) and the built-in
      CHECK placeholder. The scan field also finds receipts (opens the receipts of that date) and checks (opens the
      check's life cycle), each only for users who may see them, and is on Cash management and Checks too; help.
- [x] ModularityTest: test classes are left out in every build folder (`DoNotIncludeTestsInAnyBuildFolder`, also used by
      ArchitectureTest and UmlDocsTest); the rules are unchanged. It then found one real violation, field injection in
      `CheckPrinting` (Increment 132), now constructor injection. ArchitectureTest.noJdbcTemplate: no production class
      breaks it; the failures were SchemaDocsIT and ArchitectureTest analysed as production in -Pcheck builds. The rule
      was kept, not narrowed.
- [x] Alphalist DAT checked against BIR RMC 7-2021 Annex A/B (Alphalist Data Entry and Validation Module v7.0): 1601-EQ
      unchanged; 1601-FQ D1 puts the sequence after the return period; 1604-E is `H1604E,TIN,BRANCH,12/31/YYYY`, `D3`
      (rate after the income payment) and `C3` (total tax), file `TIN BRANCH 1231YYYY 1604E.DAT`; names cut to 50/30,
      a missing rate is 0.00. Not confirmed: RMC 25-2024, 61-2024 and 15-2025 annexes (module 7.3–7.4) could not be read;
      re-check the QAP layout against them when the BIR copy is available. AlphalistDatTest (4).
- [x] Notes `inc150-notes.csv`. Tests: SchemaDocsIT, ModularityTest (2), ArchitectureTest (6), AlphalistDatTest (4),
      ConsolidatedDrilldownIT, PostClosingByDimensionIT, CashIT (7), PayablesAndChecksIT (13), TaxComplianceIT (5),
      DatedReportsIT (7), ManagementToolsIT (6), CheckPreparationIT (13), OpenApiSpecIT, DemoDataIT; tsc, vitest (145).

### Increment 160 (V17_0, -Pcheck2): editable write-off policy
Owns V17_0, -Pcheck2, `accountsreceivable` WriteOffPolicy*, WriteOffRequest*, WriteOffDocuments, `pages/WriteOffPolicy.tsx`,
`localportal/WriteOffPolicyDemo.java`. Done 2026-12-12.

- [x] Setting `ar.writeoff-policy` (approved, effective-dated, maker-checker): per kind of debtor (agents, officers and
      employees, billing customers, other debtors) minimum age (years and days), years without movement, allowed grounds
      and receivable accounts; grounds (prescribed, deceased, insolvent, cannot locate, records lost, uneconomical below
      an amount) with the documents each needs; amount bands with approving authority, COA or internal, and PCSO approval
      levels; booking against the allowance or direct; optional residual limit. Placeholder (offered, not in force):
      COA Circular No. 2016-005 (19 Dec 2016) as amended by 2023-008, recovery per 2022-001, bands per the COA Citizen's
      Charter 2024 (up to P100,000 Audit Team Leader and Supervising Auditor; to P1,000,000 Cluster or Regional Director;
      above, Assistant Commissioner), ten years age and dormancy (demo). `ArConfigValidator` checks it and its accounts in
      plain words. `ar.writeoff-threshold` keeps working (used when the policy sets no residual limit).
- [x] Form on AR › Write-off policy (no raw JSON): tables of documents, grounds with document pickers, per-debtor rules with
      account pickers, bands; plain checks while typing plus "Check the policy" (server); "Try a sample receivable"
      preview (`POST /api/v1/ar/write-off-policy/preview`); propose with effective date and reason; approved history with
      "Copy and edit". The same key also has 161's Settings form (`WriteOffPolicySchema`, kept as the only schema; fields match).
- [x] Write-off requests (AR › Write-off requests): agents bring their open receivables (last movement from remittances),
      others are entered per receivable; check against the policy with what is missing; a refused submission stays a draft
      with the list; routed by band through `AR_WRITE_OFF_REQUEST` (AR Supervisor, Chief Accountant; Legal and General Manager
      above P100,000; refused if the route is shorter than the band); COA decision recorded by the Chief Accountant for
      external bands; posting from AR_WRITE_OFF rules (ALLOWANCE per kind of debtor or EXPENSE); print request and schedule.
- [x] Recoveries (`AR_WRITE_OFF_RECOVERY`, AR Supervisor): reinstatement (Dr receivable, Cr allowance or RECOVERY_INCOME) and
      collection (Dr COLLECTION, Cr receivable); over-recovery refused; agent ledger shows both. Report and print
      "Accounts written off and recovered" for a period.
- [x] Help (receivables page), posting-rule roles, task links; demo: policy approved, WOR-0001 posted after COA decision with a
      5,000 recovery, WOR-0002 refused for missing documents, WOR-0003 above P100,000 waiting for the Chief Accountant.
- [x] Tests: WriteOffPolicyTest 4/4, WriteOffPolicyIT 3/3, RevenueAndReceivablesIT 2/2, ConfigSchemaIT 3/3,
      ConfigSchemaCompletenessTest 5/5, OpenApiSpecIT, DemoDataIT 4/4; tsc; vitest 157/157. SchemaDocsIT reports only that
      the generated schema docs need regenerating (`-Dfas.docs.write=true`, left to the docs owner).
- Migration V17_0 `V17_0__writeoff_policy_requests_recoveries.sql`: write-off policy setting, requests with lines,
  recoveries, certify/legal/authorize permissions and the two approval routes.

### Increment 161 (V17_1 if needed, -Pcheck4): settings form editors grouped by module
Owns V17_1, -Pcheck4, `systemconfiguration` ConfigSchema*, the `*ConfigSchemas` contributors in each module, `ConfigPage.tsx`,
`SettingForm.tsx`, `settingSchema.ts`, `SettingsLink.tsx`, `localportal/SettingsFormsDemo.java`. Done 2026-12-12.

- [x] Schema per structured setting, served by the backend: `ConfigSchema` (fields with kind, required, min/max, unit,
      choices, picker, table columns, list item, two-column table key/value, max length, pattern, distinct) and
      `ConfigSchemaContributor`, one per module next to its validator: accounting, accountsreceivable (incl.
      `WriteOffPolicySchema` for Increment 160's `ar.writeoff-policy`), accountspayable, suppliers, procurement,
      cashmanagement, checkmanagement, bankreconciliation, billing, budget, inventory, revenueallocation,
      financialreporting, fixedassets, notifications, integration: 57 forms, every JSON key of the migrations
      (allow-list of keys without a form: empty). `GET /api/v1/config/schemas`, `GET /api/v1/config/catalog`,
      `POST /api/v1/config/check` (the module's own checks without proposing, plus the form's field-by-field advice).
      Pickers: accounts (detail or groups), funds, games and product lines, offices, office types, bank accounts,
      workflow document kinds, users, roles, numbering series, suppliers, natures of collection, bill tax codes.
- [x] Generic form editor on Configuration replacing the raw-JSON box: groups of fields, tables with add / remove /
      move up / move down, lists, two-column tables; plain messages ("Taxes, row 2: Rate must be at most 1") and
      **Check**; **Copy current version and edit**, **Start from the placeholder / example**; effective date; reason;
      **Submit for approval** (maker-checker unchanged); **Effect** (field-by-field change from the version in force);
      **History** compares any two versions field by field and **Copy and edit** brings one back; **What changes** on a
      pending proposal; export / import of one setting as a JSON file (another setting's file is refused); raw JSON
      only for configuration administrators (V17_1: permission `cfg:config:raw`, role CONFIG_ADMIN, SOD-06 with
      CONFIG_APPROVER). Non-JSON settings get the field of their type (yes/no switch, date, number, account picker).
- [x] Grouped by module (General ledger and closing, AR and write-offs, AP and tax, Cash and checks, Billing, Budget,
      Revenue allocation, Notifications, Integrations, System) with search, plain description, legal basis (from the
      form, else the placeholder note, else the law cited in the description, else "PCSO policy") and who may change
      it (roles holding cfg:config:propose / approve, read through `PermissionCatalog.rolesHolding`). Keys without a
      form are grouped by prefix (fa.* under the general ledger, proc.*/sup.* under AP, inv.* under Budget, bir.* under
      Billing, numbering/ops/rpt under System). A **Settings** button beside each module page's title (PageHeader,
      route map in `settingSchema.ts`) opens `/configuration?group=…`.
- [x] Increment 160 plug-in: a module adds a form by adding a `ConfigSchemaContributor` bean; a key without a setting
      yet is not shown; a second form for the same key is logged and ignored (the completeness test fails on it), so
      160 may replace `WriteOffPolicySchema` by deleting it.
- [x] Demo: `SettingsFormsDemo` proposes one change per module group (10), waiting for Joy Config Approver.
- [x] Help (Configuration), e2e `maker-checker.spec.ts` updated to the grouped screen, notes `inc161-notes.csv`.
      Tests: ConfigSchemaCompletenessTest (5: every JSON key has a form, one form per key, groups, forms well built and
      their examples fit, plain wording), ConfigSchemaIT (3: catalogue, every example passes its module's validator,
      plain messages), vitest settingSchema.test.ts (7) and SettingForm.test.tsx (2).

### Increments 162–168 (V17_2+, -Pcheck2 for 162): branch-scoped access

Reserved 2026-12-13 by the session that wrote `docs/phase1/branch-scoped-access-plan.md` (plan, TOR basis, design).
162 core; 163 accounting, reporting, budget; 164 cash, checks, bank reconciliation; 165 AP, AR, billing, revenue,
suppliers; 166 procurement, inventory, fixed assets, documents, workflow, notifications, search, imports; 167 frontend
and demo branch users; 168 regression and records. Migrations V17_3 onward for 163–167 as each needs (pick the next
free number when starting).

- [x] Increment 162 core (2026-12-13, -Pcheck2, V17_2):
  - `iam.permission.scope_kind` (V17_2): SYSTEM (head office only: configuration, chart of accounts, users and grants,
    period close, cost allocation, inter-branch entries, entity tax returns, imports and feeds, games and national
    sales), SHARED (reference data every office reads: chart of accounts, offices, suppliers, settings, numbering,
    templates, workflow definitions), OFFICE (everything else, and the default for new permissions).
  - `AccessGuard.scopeOf` / `requireAny` / `requireRecord` and `Scope.of`; `DataScope` (one reach per grant, never
    merged across grants) and `OfficeFilter` (SQL condition, offices as one STRING_SPLIT parameter) in `shared.security`;
    `OrgScopeResolver.reach` and `OrgHierarchy.selfAndDescendants` expand a grant to the units below it on today's
    structure. `require(permission)` / `Scope.ANY` keep meaning head office only, except SHARED permissions, which any
    grant now satisfies; OFFICE data stays closed to branch users until its module converts (safe by default).
  - `UnscopedChecksRatchetTest` + `src/test/resources/unscoped-checks-baseline.properties` (1,065 unscoped checks in
    26 modules): a module may not add unscoped checks; 163–166 lower the numbers.
  - Tests (2026-12-14, Windows, SQL Server 2025 image, WSL capped at 4 GB): DataScopeTest, OrgHierarchyTest (4),
    UnscopedChecksRatchetTest (1), ArchitectureTest (6), BranchScopeIT (8, `SEC-XBRANCH-CORE-*`), OrgStructureIT (5),
    GrantWorkflowIT (9), MigrationIT (4), SchemaDocsIT (1, docs/technical regenerated), DemoDataIT (4) pass.
    Recorded: `progress.py Inc-162` (2 rows), `inventory.py`.
- [x] Increment 163 accounting, financial reporting, budget (2026-12-14, -Pcheck2, no migration):
  - Accounting: `JournalScope` (a journal is visible when a line is in the user's offices and fund, or the user
    prepared it; report SQL carries `/*scope:lines:alias*/` / `/*scope:journals:alias*/` marks filled by
    `JournalScope.apply`). Journal inquiry, journal, details, tags, supporting documents, recurring templates, trial
    balance, general ledger, general/subsidiary/special journals, post-closing, trend and variance are scoped; a
    journal of another office gives 404; create / copy / templates require the permission at every line's office and
    fund; a reversal needs every line in scope (422 JOURNAL_OUTSIDE_SCOPE).
  - Financial reporting: `StatementService.narrow` (`DataScope.narrow`) intersects the asked offices with the user's
    (fund-limited grants fix the fund, or CHOOSE_FUND); statements, dated reports, fund utilization, the dated trial
    balance and the drill-downs use it; source-document drill-down shows only journals in scope.
  - Budget: utilization, line ledgers, amendments, overrides, availability, proposals (preparer or a line in scope),
    utilization / revenue / five-year reports by office; proposals, amendments and override requests for own offices.
  - Stay head office (no branch view yet, nothing leaks): posting exceptions, unit balance transfers, MANUAL_CONTROL,
    chart, periods, FX, cost allocation, inter-branch, year-end, consolidation; dashboards, accomplishment report,
    ad-hoc reports, PFRS valuations, notes, disclosures, cash forecasts, tax carry-overs, layout versions.
  - Ratchet: accounting 113 → 79, financialreporting 66 → 59, budget 15 → 0 (1,065 → 1,009).
  - Tests: BranchJournalScopeIT (4, `SEC-XBRANCH-ACCT-01..04`), BranchReportScopeIT (2, `-RPT-01..02`),
    BranchBudgetScopeIT (3, `-BUD-01..03`), BranchScopeIT (8), DataScopeTest (11), ratchet, ArchitectureTest pass;
    the 35 existing accounting / budget / reporting ITs pass (116 in one batch, of which FxControlsIT, JournalEntryIT,
    YearEndAndRecurringIT, DatedReportsIT and StatementIT clash on each other's fiscal years when run together in that
    combination: 21/21 on a fresh database). Recorded: `progress.py Inc-163` (2 rows), `inventory.py`.
- [x] Increment 164 cash, checks, bank reconciliation (2026-12-14, -Pcheck2 with -Pcheck3/-Pcheck5 compiles, no migration):
  - Placement: a record's own office and fund (receipts, orders of payment, petty cash funds, variances, vouchers),
    otherwise its bank account's (`cash.bank_account.org_unit_id` / `fund_code` are NOT NULL): new published
    `BankAccountDirectory.inScope(scope, column, prefix)` and `checkmanagement.internal.CheckScope`.
  - Cash: orders of payment, receipts, deposits, cashier sessions (own, or charged to / holding a receipt of the
    user's offices), bank accounts and requests, card settlements, dishonored checks, variances, petty cash funds,
    vouchers and replenishment, cash records and reports, fund transfers, transfer limits and exceptions, investments,
    supporting documents, account-number reveal.
  - Checks: booklets, preparation (bank account's office AND the voucher's office), batches, signing, release,
    tagging, printing and reprints, manual checks, outside payments, released-check voids, form voids, controls and
    refusals, JEVs of checks, the life-cycle, status and treasury reports, cash balance, cash requirement, fund
    consolidation, sources and application of funds, check documents. Check approvals (signing, cancellation, lost,
    stale, released-check void, form void) now start with the check's bank-account office and fund, so a branch's own
    signatories and approvers act on them (before: head office only).
  - Bank reconciliation: statement lines, matching, reconciliations and their history, adjusting entries, statement
    schedules, transaction downloads, investment statement comparison, by the bank account.
  - Stay head office: the daily reconciliation run (every account, agency totals), payment-gateway settlements and
    payouts, statement uploads (imports, Inc 166), investment valuations (PFRS, entity-wide), the cash book (cash
    payments carry no office; ledger balance by account and fund), transfer limits over every account, bank interface,
    positive pay and assignment-rule management (SYSTEM).
  - Known limits, for Inc 166–168: the ad-hoc dataset CHECKS and the CHK_RCI_DUE alert are not office-filtered
    (no hook in `shared/reporting` / `AlertSource`); a GL cash account shared by bank accounts of different offices
    shows its shared book balance; a cashier session visible through one receipt shows all its receipts;
    head office's cashier/custodian pickers list unscoped holders only, a branch's miss fund-limited ones.
  - Fixed on the way: 32 text-block SQL fragments lost their space before an office filter (`AND1 = 1`); the
    CounterPaymentsIT card-number assertion (Inc 102) now reads the violations, where the code has always put it.
  - Ratchet: cashmanagement 95 → 10, checkmanagement 103 → 11, bankreconciliation 26 → 9 (1,009 → 815).
  - Tests: BranchCashScopeIT (3, `SEC-XBRANCH-CASH-01..03`), BranchCheckScopeIT (3, `-CHK-01..03`), BranchReconScopeIT
    (2, `-BREC-01..02`), BranchScopeIT (8), ratchet, ArchitectureTest pass; the existing cash, check, reconciliation,
    billing, collections and cash-forecast ITs pass (86, then the 53 that had failed rerun after the fix).
- [x] Increment 165 payables, receivables, billing, revenue allocation, suppliers (2026-12-14, -Pcheck2, no migration):
  - Accounts payable: payment requests, supplier invoices and matching, vouchers (search and paging in SQL for branch
    users), expense schedules, payment processing (funding, sources and uses, register), transmittals (a slip is
    visible when all its vouchers are), delivery penalties and extensions (by the PO's office), AP scan, fund
    reports, the AP ledger and payables controls, supporting documents, the voucher's BIR 2307.
  - Receivables: agents (by branch), employees (by office), remittances (by collecting bank account), allocated
    transfers, receivable balance, aging and ledger, collection cases, dunning letters, penalties and fees, cash
    advances and liquidations, fidelity bonds, write-off requests and write-offs, impairment list.
  - Billing: bills, recurring bills and changes, statements of account, adjustment notes, charge adjustments,
    payments and cash sales, online payment links, e-invoices/e-receipts and EIS submissions (by their payment or
    bill, `BillScope`), the billing ledger, lookup and aging; branch billing officers get their own offices'
    overdue reminder. Customers and shared content templates stay reference data for every office.
  - Revenue allocation: the sales allocation report, advance sales and forfeited prizes by branch; games and ratio
    history are reference. Suppliers: reference for every office; a supplier's schedule counts only the user's
    offices' purchase orders, inspections, invoices and vouchers.
  - Workflow: write-off requests carry their single fund, dunning-letter batches their office.
  - Stay head office: BIR returns, remittances of taxes, DST/LGU computations, tax exemptions, the quarterly 2307,
    supplier confirmations, the daily posting proof (`ap:ledger:review` is OFFICE in V17_2 but has no office:
    reclassify in Inc 168), impairment preview/proposal (fund-wide matrix with the ledger balance), the gateway's
    rejected-callback log, game and sales/prize uploads, reallocations, forfeiture booking, advance recognition,
    supplier maintenance, bank-detail unmasking and the payables-to-ledger reconciliation.
  - Known limits, for Inc 168: the ad-hoc datasets (vouchers, AP billing, AP invoices, receivables), dashboard
    figures, the payables and receivables subsidiary ledgers, the AR fidelity-bond alert and two receivable totals
    (open total in a collection case and remittance monitoring, unliquidated total in the employee view) still cover
    every office or fund; their interfaces take no scope.
  - Fixed on the way: `BrecUploadedRecords` now lists investment statement uploads (DataIntegrationIT had failed
    since the investment statement upload was added).
  - Ratchet: accountspayable 122 → 47, accountsreceivable 74 → 2, billing 74 → 7, revenueallocation 13 → 8,
    suppliers 17 → 6.
  - Tests: BranchPayablesScopeIT (2, `SEC-XBRANCH-AP-01..02`), BranchReceivablesScopeIT (1, `-AR-01`, agents and the
    sales allocation), BillingIT `aBranchSeesItsOwnBillsOnly` (`-BILL-01`); the existing AP, AR, billing, supplier,
    check, cash-position and FX suites pass (115, the one failure being the investment-statement listing above).
- [x] Increment 166 procurement, inventory, fixed assets, documents, workflow, notifications, imports (2026-12-14):
  - Procurement: purchase requests (the requesting office and every line's charged office), canvasses and awards,
    CNAS, purchase orders, framework call-offs, the APP comparison, attachments. Framework agreements stay entity-wide.
  - Inventory: deliveries (IAR, by warehouse and the PO's office), requisitions (RIS, the requesting office or the
    issuing warehouse's), stock transfers and adjustments (sending or receiving warehouse), counts, write-downs,
    stock cards, summaries, RSMI, aging and valuation. The item catalogue and warehouse list stay reference; on-hand
    figures count the user's warehouses only. Item and warehouse maintenance and the stock-to-ledger reconciliation
    stay head office.
  - Fixed assets: register, PAR/ICS, adjustments, impairments, measures, photos, gate passes, repairs, tags, losses,
    leases, counts, disposals (when all its assets are the user's), transfers (start at the source office; the
    receiving office sees them), the property forms and feed. Depreciation runs, asset classes, measurement models and
    the PPE roll-forward stay head office.
  - Workflow: another office's approval is not found; the open-tasks monitor, document approvals and the SLA report
    count the user's offices; branch approvers may delegate within their own authority. Definitions and calendars stay
    SYSTEM. Document timelines answer not found outside the reader's offices (a never-submitted draft has no office
    yet, so a branch reader gets not found too).
  - Notifications and imports: unchanged on purpose. Alerts stay head office (an alert item has no office); every
    upload stays head office (`imp:job:*` is SYSTEM).
  - Ratchet: procurement 40 → 3, inventory 45 → 6, fixedassets 87 → 11, workflow 22 → 17, documents 12 → 10.
  - Tests: ProcurementIT `aBranchSeesAndRaisesItsOwnPurchaseRequestsOnly` (`SEC-XBRANCH-PROC-01`), InventoryIT
    `aBranchCountsItsOwnWarehousesOnly` (`-INV-01`), FixedAssetsIT `aBranchSeesItsOwnPropertyOnly` (`-FA-01`),
    WorkflowIT `aBranchOpensItsOwnOfficesApprovalsOnly` (`-WF-01`); the procurement, inventory, fixed-asset,
    workflow, document-template, data-integration and core scope suites pass (12 classes, 72 tests).
- [x] Increment 167 frontend and demo (2026-12-14):
  - `/api/v1/me` gives `headOffice` and `offices` (unit, code, name, fund, includes the units below); the menu footer
    and top bar show "Head office" or the office; office pickers (`UnitIdField`, `UnitCodeField`,
    `useOfficeUnits`) offer a branch user its offices and default to the only one on the voucher, order of payment,
    bank account, payment request, petty cash, purchase request, lease, warehouse, tax voucher, expense schedule and
    budget amendment forms; Report by reads "All your offices"; any 404 reads "Not found, or outside your offices".
  - Demo: "Cebu Branch Cashier", "Cebu Branch Accountant", "Davao Branch Cashier", "NCR Region Head" (scoped grants);
    `BranchScopeDemo` gives Cebu, Davao and NCR Branch 1 budget lines, bank accounts, receipts and a deposit, a
    voucher, a purchase request and a bill each. Help: Access › "Give a branch its own access", "Try branch access in
    the demo"; Ledgers › branch figures and the consolidated trial balance. Playwright `branch-scope.spec.ts`.
- [ ] Increment 168: regression and records.

### Increment 180 (V18_0, -Pcheck2): APP and PPMP as of a date, TOR 24.2.13, 24.3
Register row MP-12.2-09 was BLOCKED on CL-020 ("current GPPB formats"); closed with our own placeholder after the GPPB
forms under RA 12009 (New Government Procurement Act) and its 2025 IRR, marked "(demo) — replace with the approved GPPB
template". MP-2.3-07 (prescribed forms, RA 12009) recorded with the same placeholder answer.
- [x] V18_0: `procurement.app_item` gains the GPPB columns (PAP code, type of project, MOOE/CO, early procurement,
      pre-procurement conference, start and end of activity, expected delivery, posting / bid opening / award / contract
      schedule, supporting documents, remarks), all optional, and `plan_kind` (ORIGINAL, SUPPLEMENTAL, AMENDMENT) with
      `revision_no`; the unique key becomes (year, fund, office, item, revision). Earlier uploads stay valid.
- [x] Upload `APP_ITEMS`: the new optional columns; an AMENDMENT must name a planned item (else "add it as
      SUPPLEMENTAL") and takes the next revision; the same amendment uploaded twice is a duplicate.
- [x] `ProcurementPlanForms`: PPMP per end-user office and fund and the consolidated APP (totals per fund, MOOE and CO)
      as of a date: rows approved on or before it, each item in its latest revision by then; INDICATIVE before
      1 January of the plan year, FINAL from then. Placeholder defaults for blank columns: Goods; CO for asset accounts
      (code starting with 1), else MOOE; start/end from the schedule; pre-procurement conference for bidding above PHP
      2M goods / 5M infrastructure / 1M consulting (2016 IRR of RA 9184 Sec. 20.1, kept until PCSO sets its own).
      Reader's offices and funds only (Inc 166). The TOR 21.3 comparison now uses each item's latest revision.
- [x] `GET /api/v1/procurement/app/ppmp` and `/app/plan` (year, asOf, office, fund).
- [x] Printed forms: document types PROC_PPMP and PROC_APP with built-in placeholder templates
      (`documents/placeholders/PROC_PPMP.html`, `PROC_APP.html`, legal landscape), replaced by an approved version under
      Document templates; server-side PDF as every template (Inc 133).
- [x] Screen: Procurement › PPMP and APP (form, plan year, as-of date, office, fund, Export, Print the GPPB form); help
      entry "Print the PPMP and the APP as of a date" and a tip on the placeholder layout.
- [x] Demo: an amendment of the laptops (CO, bidding, schedule filled) and a supplemental consulting item.
- [x] Tests: `ProcurementPlanFormsIT` (as-of with amendment and supplemental, defaults, APP MOOE/CO, comparison,
      printed forms, refused amendment, duplicate, branch reader sees its own office only), `procurementPlans.test.tsx`.
- Doubts on the layout (for PCSO's BAC): the GPPB forms under the 2025 IRR were not available to check line by line;
  the columns follow the GPPB PPMP and APP forms as commonly published (APP with Code (PAP), PMO/end-user, early
  procurement, mode, schedule of four activities, source of funds, estimated budget total/MOOE/CO, remarks). The
  INDICATIVE/FINAL rule and the conference thresholds are placeholders.

### Increment 182 (V18_2, -Pcheck5): short and excess remittances, TOR 25.1.6, register MP-8.2-04, CL-027/CL-068
Audit (2026-12-16, in code): `ar.remittance-allocation` had a form and a working engine (pro rata, oldest first, fund
priority; excess kept whole as the agent's credit), but no approved version anywhere, so every short or excess
remittance waited as "waiting for rule"; an agent's credit was never applied to later dues, an inactive agent's
excess had nowhere to go, and the screens did not say which rule a remittance was applied by.
- [x] Rule (PLACEHOLDER, "(demo)"): a short remittance pays the **oldest draw first** and shares the day it can only
      pay in part **pro rata over that day's funds** (new `OLDEST_DRAW_PRO_RATA`), so each fund keeps its RA 1169 Sec. 6
      share of the day; the unpaid part stays the agent's receivable and falls under the late remittance penalty
      (`ar.penalty-rules`). An excess pays the agent's **later open receivables**, oldest first (new
      `LATER_DUES_THEN_CREDIT`), and the rest is kept as the **agent's credit** in the Operating Fund
      (`REMITTANCE/AGENT_CREDIT`) or, for an agent no longer active, is **refundable** (`inactiveExcess: REFUND`,
      `REMITTANCE/AGENT_REFUND`; demo account 20401050 Customers' Deposits Payable). Why: the agency agreement makes the
      agent liable for the net amount due per draw, so the oldest unpaid draw is collected first and aging, penalties
      and dunning stay meaningful; sharing the partly paid day keeps the funds in their legal proportions; an excess
      belongs to the agent, so it settles what the agent owes next and is refunded only when there is no next. Basis
      cited: PCSO agency agreement (as we read it, demo), GAM for GCs Vol. I, RA 1169 Sec. 6.
- [x] Settings form (Inc 161): name and basis shown with the remittances, the short method, fund priority, the excess
      method, the excess fund and the inactive-agent excess; older versions without the new fields still read (credit).
      Versioned and approved by maker-checker like every setting; `ArConfigSchemas.DEFAULT_REMITTANCE_RULE` is the demo.
- [x] Exception path kept: on a date with no approved version in force, a short or excess remittance waits in
      Exceptions (`PENDING_RULE`, note names the setting); "Apply" tries again under the rule in force on its date.
- [x] Screens: AR › Remittances and Exceptions show the rule in force (`GET /api/v1/ar/remittances/rule?date=`, plain
      words, fund names) or a warning that none is; each applied short or excess remittance shows "By rule: …" and what
      its excess became (`RemittanceView.rule`, `excessKind`; V18_2 `ar.remittance.excess_kind`). Help updated.
- [x] Demo: `ReceivablesDemo` approves the demo rule (Ivan proposes, Joy approves, from a year ago) after the remittance
      upload and applies AG-0005's short remittance by it; AG-0006's excess stays held as an exception by choice.
- [x] Tests: `RemittanceAllocationIT` (shortage oldest draw first; excess to later dues then credit; refund for an
      inactive agent; no rule → exception), `RemittanceSplitTest` (+3), vitest `accounting.test.ts`.
- Found, not fixed (revenue allocation, outside this increment): `SalesService.post` posts one journal per business
  date but gives each the same posting link (SALES_UPLOAD, job, ALLOCATED), so `PostingService` skips every date after
  the first: a sales upload spanning several dates leaves the later dates' sales out of the GL (receivables are still
  recognised). `RemittanceAllocationIT` uploads one date per job until it is fixed. → Fixed in Increment 184.

### Increment 184 (no migration, -Pcheck): a sales upload spanning several dates posts every date, TOR 20.1, MP-8.1-09
Defect (found in Inc 182): `SalesService.post` sent each business date's journal with the same posting link
(`SALES_UPLOAD`, job id, `ALLOCATED`). `PostingService` looks a link up before posting and, finding the first date's
journal, returned it for every later date, so those dates' receivable, revenue and deduction lines never reached the GL
while AR still recognised the receivables, and their sales lines carried the first date's journal (so neither the
allocation report's "not posted" count nor `ACCT_SOURCE_POSTED` could see it).
- [x] Fix: the event names the date (`ALLOCATED_yyyy-mm-dd`, `SalesService.allocatedEvent`); the source ref stays the
      upload job. Why the event and not the ref: the drilldown (`ReportDrilldown.source/journalsOf`, journal "Source
      documents") finds journals by source type and ref, so with the job as ref the upload still opens to all its
      dates' journals and each journal still leads back to its upload job; the event is shown per journal ("Allocated
      2026-12-14"). `ACCT_SOURCE_POSTED` reads `rev.sales_line.journal_id` (now each line's own date's journal);
      reallocation posts under its own link (`REV_REALLOCATION`) and is unaffected. Idempotency key unchanged
      (`sales:<job>:<date>`).
- [x] Tests: `RevenueAndReceivablesIT.anUploadSpanningTwoSalesDatesPostsEachDate` (one upload, two dates: both dates'
      GL balances, GL receivable = AR ledger, one posted journal per date linked to the job, each line its own
      journal); `RemittanceAllocationIT` back to one upload with two dates (shortage and excess cases).
- Data already posted before the fix (dev and demo databases only; not in production): re-seed the demo. Uploads
      with one business date were never affected.

### Increment 183 (V18_3, -Pcheck10): float and Not-on-Us report, TOR 25.1.10 (MP-8.3-02, CL-028)
PCSO never defined "float" and "Not-on-Us" (CL-028). Demo definitions following Philippine banking practice, in the
approved setting `ar.float-policy`, its placeholder in force until PCSO approves its own (maker-checker on Settings).
- [x] Definitions (`FloatPolicy`): per mode of payment in the banks' remittance reports a channel with its instrument
      (cash, check, e-payment, other), whether it is paid at the depository bank (on-us), from another bank (Not-on-Us)
      or as the check's drawee bank says, its clearing period in banking days, and whether float ends only on the bank's
      advice; `*` covers any other mode. Demo: ONCOLL cash and EPAY on-us, same day; CHECK by drawee bank, 1 banking day
      (on-us checks the same day) — PCHC Check Image Clearing System, returns by the next banking day (BSP Circular
      No. 705 s. 2010); INSTAPAY from another bank, at once; PESONET from another bank, next banking day (BSP Circular
      No. 980 s. 2017). Ageing columns 0–1, 2, 3–5, over 5 days. Banking days = working days of the approved workflow
      calendar (`WorkingHours.workingDays()`, new default method; `BusinessCalendar` uses its holidays).
- [x] Float: credited by the bank and not yet cleared as of the report date — "in float" within the clearing period,
      "in float past the clearing date" while the advice is awaited — with days in float; a returned check is listed on
      its own (not float). Not-on-Us: the drawee bank (or the channel) is not the bank of the PCSO account it was paid into
      (names compared without case and punctuation); a check with no drawee bank recorded counts as Not-on-Us.
- [x] Clearing advices (`ar.remittance_clearing`, V18_3): per remittance the instrument when it differs from the
      channel's (a check over the counter), drawee bank, check number, pending / cleared / returned with date and reason;
      `POST /api/v1/ar/remittances/{id}/clearing` (ar:remittance:upload, audited, scope of the collecting account).
- [x] Report `GET /api/v1/ar/float-report` (`FloatNotOnUsReport`): remittances of a period (default the last 7 days),
      status as of a date; summary by channel, on-us/Not-on-Us, depository bank account, area, branch or date; per line
      count, amount, on-us, Not-on-Us, in float, past clearing date, cleared, returned, Not-on-Us still in float, ageing;
      total line; filters; every transaction for the drilldown. Branch-scoped by the collecting bank account (as
      remittances, Inc 165).
- [x] UI: AR › **Float and Not-on-Us** tab (`FloatNotOnUs.tsx`): definitions panel marked as demo, filters, summary with
      clickable amounts → remittance list → **Bank advice…**, shared Export menu; help task on `/receivables`.
- [x] Demo `FloatNotOnUsDemo`: AG-0201..0204 (Demo Float Outlet Alpha–Delta, NCR-01), a week of sales remitted exactly
      to NCR-COL-01 by check (other banks and on-us), InstaPay, PESONet and ONCOLL; advices: one cleared, one returned
      (DAIF), a check over the counter, others pending.
- [x] Tests: `FloatNotOnUsIT` (classification, totals, ageing, groupings, filters, earlier status date, validation,
      branch scope), `FloatPolicyTest`, `floatNotOnUs.test.tsx`; `ConfigSchemaIT`, `ConfigSchemaCompletenessTest`, `DemoDataIT`.
- Doubts for PCSO (CL-028 in `docs/PCSO-questions.md`): the real modes of payment in the banks' files, whether the banks
  can report drawee bank and clearing/return per check in the file (then an upload replaces the manual advice), and the
  ageing wanted. A returned check is reported only; reversing the remittance stays with the returned-check fee process.

## Reference facts for the packages (looked up 2026-12-10)

- Liquidated damages (increment 89): IRR of RA 12009, New Government Procurement Act (GPPB Resolution No. 02-2025,
  effective 25 Feb 2025), Sec. 71.1.4: at least 1/10 of 1% of the cost of the delayed goods per day; delivery period
  inclusive of duly granted extensions; at 10% of the contract price the procuring entity may rescind. Formerly 2016
  Revised IRR of RA 9184, Sec. 68 and Annex D.

- PFRS 18, Presentation and Disclosure in Financial Statements (IFRS 18), replaces PAS 1 for periods beginning on or
  after 1 January 2027 (FSRSC, formerly FRSC; PRC Board of Accountancy approval). It adds the operating, investing and
  financing categories in the income statement with "operating profit" and "profit before financing and income
  taxes" subtotals, disclosure of management-defined performance measures, and stricter aggregation rules.
- Records disposal: NAP General Records Disposition Schedule (GRDS), NAP General Circular No. 5, series of 2023, for
  records common to all government agencies. Disbursement vouchers and supporting papers: 10 years, provided
  post-audited and finally settled (also the reading in PAGBA's NAP training material). Disposal is approved by NAP,
  witnessed by NAP and COA, with the COA auditor informed; copies of the disposal report to NAP, COA and the records
  officer. Books of accounts and the general ledger are commonly kept permanently; treat permanence per series as a
  setting with the demo values citing the GRDS.
- NOLCO: NIRC Sec. 34(D)(3) and RR 14-2001: carried over for the next three consecutive taxable years; the three
  years keep running in years the corporation pays MCIT. Losses of 2020 and 2021: five years (RR 25-2020, Bayanihan
  II). Excess MCIT over the regular tax is carried forward and credited against the regular tax of the next three
  years (NIRC Sec. 27(E)(2)).

### Increment 181 (V18_1, -Pcheck4): lottery provider files and the agent master file, TOR 25.1.1, 25.1.2
Audit (2026-12-16, in code): increment 7 built SALES, REMITTANCE and AGENT_MASTER uploads (CSV/Excel templates, column
and reference checks, duplicates against committed data, declared row count and control total, hash total, preview with
the agent master's before values, approval by another person, all-or-nothing commit, read-back reconciliation, original
file kept); increment 100 a simulated lottery sales feed. Missing for the clauses to be honestly built: the provider's
own file (CL-033, CL-069) could not be loaded — only our CSV template; no header/trailer control record or file
numbering, so a file loaded twice under another name or a missing file went unnoticed; the sales upload did not take the
provider's drawn/advance flag and accepted an advance sale for a draw years ahead; agent master changes applied at once
with no effective date and no history apart from the audit trail; the preview showed a deactivation as a plain update.
- [x] 25.1.1/25.1.2 Demo provider file layout PCSO-LTY-1 (`ProviderFileLayouts`, labelled "(demo)", replaced by the
      provider's approved specification): H header (file kind, provider, business date, file sequence, creation time),
      D records per kind, T trailer (record count, control total in centavos); fixed width (.txt/.dat) or CSV; UTF-8.
      Documented with samples in `docs/samples/lottery-files`; layouts field by field and sample downloads on
      Imports › Lottery provider files.
- [x] Whole-file integrity before anything loads: encoding, record lengths (each problem by line), header and trailer,
      record count and control total, sales dated the business date, remittances not after it, agent master actions
      against the agents on file (add only new, change/deactivate/reactivate only known), the provider's numbering
      (`ar.provider_file`: a number or the same bytes never load twice; gaps and late files are warned). Refusals audited
      (PROVIDER_FILE_REFUSED). The file then becomes a SALES, REMITTANCE or AGENT_MASTER upload through `BatchIngestion`
      (preview, approval by another person, commit, read-back) and its original is kept (download from the list).
- [x] Sales upload: optional `sales_type` (DRAWN/ADVANCE) checked against the dates; advance sales at most
      `rev.advance-sales-max-days` after the sales date (new config key, demo 30 until PCSO approves its own).
- [x] Agent master: optional `effective_date` (today or later, never earlier); later dates kept as scheduled and applied
      on the date (`AgentMasterScheduleJob` 00:05 Manila, `POST /api/v1/ar/agent-master/apply-due`), superseded by a
      later change; every change from the upload or the screen kept in `ar.agent_master_change` with before and after
      (Agents › History, `/api/v1/ar/agents/{id}/history`, `/api/v1/ar/agent-master/scheduled`); the read-back counts the
      recorded changes; the preview names deactivations, reactivations and the effective date.
- [x] Tests: ProviderFilesIT (3), UploadControlsIT, providerFiles.test.tsx (4), DemoDataIT. Help on Imports and
      Receivables. Notes `inc181-notes.csv`; MP-8.2-01 moved from BLOCKED to IN_PROGRESS (built on a demo placeholder).
- Migration description: V18_1 — lottery provider files (`ar.provider_file`), agent master history
  (`ar.agent_master_change`), config key `rev.advance-sales-max-days`.
