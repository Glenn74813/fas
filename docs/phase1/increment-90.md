# Increment 90: A/P entries to the general ledger and printing of reports (TOR 14.1–14.3)

Payables documents already posted to the general ledger when approved or issued, with the supplier on the AP line. What
was missing was the proof that each day's postings reached the GL, a summary of GL postings, and supplier confirmation
letters that confirm the balance per books and track the replies.

## What changed

- **AP ledger by day** (Payables › AP ledger and GL postings): every posting to the payables accounts for a day or
  range, with its journal, source document (linked), supplier, account, fund and office; day totals of the AP ledger
  (lines naming a supplier) beside the GL movement of the same accounts; lines naming no supplier flagged. Report by and
  CSV.
- **Daily posting proof** (`ap.daily_posting`, `ap.daily_posting_item`): a nightly job at 00:30 (and **Run now**)
  records per business day the vouchers, matched invoices, expense schedule lines, checks and cash payments finalised
  that day, their journals, any document without a posted journal, voucher amount differences, untagged lines, and AP
  ledger against GL. An accountant other than the one who ran it reviews it (a note is required when the day does not
  agree). The bell warns of days that do not agree and days not reviewed (setting `ap.daily-posting-review-days`).
- **Summary of GL postings**: for a period, fund, Report by and source (payables documents, or every module for holders
  of `acct:journal:read`): totals by account, by day and by source document, each journal linked. Printed through the
  new document type **GL_POSTINGS_SUMMARY** (sample template in `docs/samples/coa-templates`) and CSV.
- **Supplier confirmations** (Payables › Supplier confirmations, `ap.confirmation_letter`, `ap.confirmation_item`):
  balance per books with its open items and reconciling difference; letters prepared in batch (chosen suppliers, or all
  with at least a balance), numbered from series **AP_CONFIRMATION**, printed (SUPPLIER_CONFIRMATION template extended
  with the number, open items, difference, link and QR) or e-mailed with a private link where the supplier agrees or
  gives its balance; replies received otherwise recorded by the clerk; disputed balances followed up until resolved;
  second requests after `ap.confirmation-second-request-days` (default 30); register with filters and CSV.
- **Permissions**: `ap:ledger:review` (Accountant, Chief Accountant); `ap:confirm:manage` (AP Clerk, Accountant, Chief
  Accountant).
- Migration `V11_0__ap_gl_postings_confirmations.sql`.

## Left for PCSO

- Set up the number series **AP_CONFIRMATION** (document type SUPPLIER_CONFIRMATION) before the first batch.
- Approve the GL_POSTINGS_SUMMARY and the revised SUPPLIER_CONFIRMATION templates; the confirmation letter's format stays
  PCSO's to confirm (CL-096).
- The public reply page `/supplier-confirmation/{token}` must be reachable from outside, like the e-invoice copy link
  (gateway and proxy routes in deployment).

## Review fixes

An independent review found the issues below; all are fixed, without a new migration.

- **Online letter**: the supplier's page shows the same open items, total, reconciling difference and reply instructions
  as the printed letter. Showing it again after a reply is not counted as a view. The link works only once the letter
  has gone out, so a letter still PREPARED cannot be answered online.
- **E-mail**: each attempt goes through the mailer bean (its own transaction, letter locked), so a letter cannot be
  e-mailed twice. The e-mail carries the letter itself (balance, open items, difference, how to reply) as well as the
  link. A reply, or withdrawing the letter, stops any e-mail still waiting. Attempts are no longer reset by a new
  request. A failed attempt no longer moves the request date.
- **Private link**: only holders of `ap:confirm:manage` see or print the link. Online replies are audited with the
  client IP address and user agent.
- **As-of open items**: open vouchers and invoices are read from the posted journals by posting date (approval in
  effect, not cancelled, no check or cash payment in effect by then), so a month-end confirmation run later is correct
  and reconciles with the balance per books (`PayablesRecords`).
- **Control**: for each payables account, the AP ledger and each day's proof compare the subsidiary records (open
  vouchers plus unvouchered invoices) with the general ledger balance. A difference counts against "agrees" and is
  listed. The proof also checks amounts for matched invoices, checks, cash payments and expense schedules, not just
  vouchers.
- **Back-dated postings**: the nightly job proves again any day (in a period not hard-closed) with a payables journal
  dated on or before it but posted after its proof ran. A changed result clears the review. A review is kept only
  when the GL debits and credits, the difference and the exceptions are also unchanged.
- **Nits**:
  - A second request for a printed letter is recorded with **Second request printed and sent**, and the letter prints
    as SECOND REQUEST.
  - A withdrawn sent letter's number is kept and marked void.
  - The duplicate-letter check is range-locked.
  - The ledger SQL spacing is fixed; invoice and voucher links match on the journal.
  - Account titles are those in force on the date.
  - Claimant names are masked in GL summary journal descriptions.
  - Every letter action checks the supplier's visibility and takes an optional row version.
  - Review requires the row version.
  - The job runs each day in its own try/catch, under a row/range lock so another node skips a day it has just proved.
  - A bad date or office ID gives a rule error, not a server error.
  - The page escape no longer blanks the text "null".
  - The summary print fills **preparedBy**.
- **Works out of the box (placeholders, no set-up)**: the earlier set-up check is gone. The first batch creates the
  series AP_CONFIRMATION through `NumberingApi.ensureSeries` (by the system, `created_by` empty, audited as
  NUMBER_SERIES_CREATED), named "Supplier confirmation letters (placeholder format)", reset yearly, with its format
  CL-{YYYY}-{SEQ:5} stored as a format version in force from 2000-01-01, set by the system with no approver (each
  number records its format version); PCSO replaces it by proposing and approving a new version under Settings, where
  `ConfirmationPlaceholders` also offers it.
  A document type may now name a built-in placeholder template (`DocumentType.withPlaceholder`, classpath
  `documents/placeholders/*.html`, copies of the COA-style samples): SUPPLIER_CONFIRMATION and GL_POSTINGS_SUMMARY
  opt in. With no approved version in force they print in it, with the small note "Placeholder format — PCSO may
  replace it under Document templates"; an approved version always wins. The placeholder is kept as version 0 of the
  type (status REJECTED, never in force, not listed) so its prints are logged as originals and reprints without a
  migration; PCSO's first version is still version 1. Other document types are unchanged. CL-096 is closed with
  these placeholders. Test: `ApGlPostingsIT.withNothingSetUpLettersAreNumberedAndPrintedInPlaceholderFormats`
  (in a rolled-back transaction).
