# Lottery provider files (demo layout PCSO-LTY-1) — increment 181

**(demo) Replace with the lottery systems provider's approved specification.** PCSO has not sent the provider's file
layouts (questions CL-033, CL-069; question 73 in `docs/PCSO-questions.md`). Until it does, the FAS reads the files
below, built on common practice for batch files between a lottery operator and its back office. The layout lives in
one class (`ProviderFileLayouts`); the provider's own specification replaces it there, and nothing else changes: every
file still becomes an ordinary SALES, REMITTANCE or AGENT_MASTER upload (TOR 25.1.1, 25.1.2) that is validated, approved
by another person, committed all or nothing and read back (TOR 1.19).

Screen: **Imports › Lottery provider files** (layouts field by field, sample files to download, the upload, the files
received). API: `GET /api/v1/ar/provider-files/layouts`, `GET /api/v1/ar/provider-files/layouts/{kind}/sample.txt|.csv`,
`POST /api/v1/ar/provider-files` (multipart `file`), `GET /api/v1/ar/provider-files`, `GET /api/v1/ar/provider-files/{id}/file`.

## Encoding

- UTF-8 (ASCII in practice), no tabs or control characters; lines end in CR LF or LF; a UTF-8 BOM is ignored.
- **Fixed width** (`.txt` or `.dat`): every record exactly its length; text left-aligned and space-padded, numbers
  right-aligned and zero-padded. Trailing spaces dropped in transfer are restored; a record too long is an error.
- **CSV** (`.csv`): the same fields in the same order, comma-separated, no header row, no quoting (no commas in values).
- Dates `yyyyMMdd`; amounts in whole centavos (`1250000` = ₱12,500.00).
- One header record (H) first, detail records (D), one trailer record (T) last.

## Checks on the whole file (any failure refuses the file; nothing is changed)

1. Encoding, record types and lengths (each problem listed by line).
2. Header: known file kind, provider code, business date not in the future, file sequence number from 1, creation time.
3. Trailer: record count equals the number of D records; control total equals the sum of the kind's control field
   (gross sales, remittance amount, bond amount).
4. Sales: each record's sales date is the file's business date; sales type D (draw on the sales date) or A (a later
   draw). Remittances: not dated after the business date.
5. Agent master: action A only for an agency not on file; C, D and R only for one on file; D for an active agency, R
   for an inactive one.
6. Provider numbering: a file number already loaded for the provider and kind is refused; the same bytes twice are
   refused; a gap (earlier numbers not received) or a late file is loaded with a warning shown to the uploader and kept
   with the file.

Then the upload pipeline checks every row as for any upload (games, agencies, bank accounts, allocation ratios,
duplicates against committed data, advance-sales horizon `rev.advance-sales-max-days`, demo 30 days; agent master
effective date not in the past), shows the preview (new, changed, deactivated, reactivated agents), and waits for
approval.

## Agent master changes take effect prospectively

`effective_date` blank: the change applies when the upload is approved. A later date: the change is kept as
**scheduled** and applied on that date by the nightly run (00:05 Manila; `fas.ar.agent-master-cron`) or on demand
(`POST /api/v1/ar/agent-master/apply-due`, agent managers). A later change to the same agency before that date supersedes it.
Every change, from the upload or the screen, is in the agent's **History** (`GET /api/v1/ar/agents/{id}/history`;
scheduled ones at `GET /api/v1/ar/agent-master/scheduled`).

## Samples

`sales-sample-demo.txt`, `remittance-sample-demo.txt`, `agent-master-sample-demo.txt` (fixed width) and
`sales-sample-demo.csv` (CSV): synthetic agencies AG-0101 and AG-0199, business date 2026-12-15. The screen's
**Sample** buttons give the same files dated today.

## Records

### Header (one, first) (record H, 51 characters)

| Field | From | Length | Type | Required | Fills upload column | Description |
|---|---|---|---|---|---|---|
| record_type | 1 | 1 | text | yes |  | H |
| file_kind | 2 | 12 | code | yes |  | SALES, REMITTANCE or AGENT_MASTER |
| provider_code | 14 | 10 | code | yes |  | The provider's code, 2 to 10 letters, digits or '-' |
| business_date | 24 | 8 | date | yes |  | Business date the file covers (yyyyMMdd), not later than today |
| file_seq | 32 | 6 | count | yes |  | File sequence number per provider and kind, from 1, zero-padded; never reused |
| created_at | 38 | 14 | text | yes |  | When the provider created the file (yyyyMMddHHmmss) |

### Trailer (one, last) (record T, 27 characters)

| Field | From | Length | Type | Required | Fills upload column | Description |
|---|---|---|---|---|---|---|
| record_type | 1 | 1 | text | yes |  | T |
| record_count | 2 | 9 | count | yes |  | Number of D records, zero-padded |
| control_total | 11 | 17 | centavos | yes |  | Sum of the control field of the D records in centavos, zero-padded |

### Sales record (record D, 88 characters)

| Field | From | Length | Type | Required | Fills upload column | Description |
|---|---|---|---|---|---|---|
| record_type | 1 | 1 | text | yes |  | D |
| business_date | 2 | 8 | date | yes | business_date | Sales date; equal to the header's business date |
| draw_date | 10 | 8 | date | yes | draw_date | Draw the sales are for |
| sales_type | 18 | 1 | flag | yes | sales_type | D drawn (draw on the sales date), A advance (a later draw) |
| game_code | 19 | 10 | code | yes | game_code | FAS game code |
| agency_code | 29 | 15 | code | yes | agency_code | Agency code in the agent master file |
| gross_sales | 44 | 15 | centavos | yes | gross_sales | Gross sales in centavos |
| deductions | 59 | 15 | centavos | no | deductions | The agent's deductions in centavos (e.g. commission) |
| net_due | 74 | 15 | centavos | no | net_due | Net due from the agent in centavos: gross less deductions |

### Remittance record (record D, 152 characters)

| Field | From | Length | Type | Required | Fills upload column | Description |
|---|---|---|---|---|---|---|
| record_type | 1 | 1 | text | yes |  | D |
| remittance_date | 2 | 8 | date | yes | remittance_date | Date the bank received it; not after the header's business date |
| bank_account_code | 10 | 15 | code | yes | bank_account_code | FAS code of the collecting bank account |
| bank_ref | 25 | 30 | text | yes | bank_ref | The bank's unique reference |
| agency_code | 55 | 15 | code | yes | agency_code | Agency code |
| payment_mode | 70 | 10 | code | yes | payment_mode | ONCOLL, EPAY or another mode of payment |
| amount | 80 | 15 | centavos | yes | amount | Amount in centavos |
| sales_date_to | 95 | 8 | date | no | sales_date_to | Last sales date the remittance covers (blank: none) |
| branch_code | 103 | 10 | code | no | branch_code | Branch as the bank reports it |
| agency_name | 113 | 40 | text | no | agency_name | Agency name as the bank reports it |

### Agent record (record D, 327 characters)

| Field | From | Length | Type | Required | Fills upload column | Description |
|---|---|---|---|---|---|---|
| record_type | 1 | 1 | text | yes |  | D |
| action | 2 | 1 | flag | yes |  | A add (a new agency), C change, D deactivate, R reactivate (an agency on file) |
| agency_code | 3 | 15 | code | yes | agency_code | Agency code |
| agency_name | 18 | 60 | text | yes | agency_name | Agency name |
| branch_code | 78 | 10 | code | yes | branch_code | FAS office code of the agent's branch |
| agent_type | 88 | 15 | code | yes | agent_type | e.g. INDIVIDUAL, CORPORATION |
| bond_type | 103 | 6 | code | no | bond_type | CASH or SURETY |
| bond_amount | 109 | 15 | centavos | no | bond_amount | Bond amount in centavos |
| bond_expiry | 124 | 8 | date | no | bond_expiry | Surety bond expiry |
| agreement_expiry | 132 | 8 | date | no | agreement_expiry | Agency agreement expiry |
| effective_date | 140 | 8 | date | no | effective_date | Date the change takes effect (blank: on approval); not in the past |
| email | 148 | 60 | text | no | email | Email |
| contact_no | 208 | 20 | text | no | contact_no | Contact number |
| address | 228 | 100 | text | no | address | Address |
