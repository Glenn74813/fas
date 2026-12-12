# Bank file layouts and check stock: the placeholders FAS ships

TOR 15.14 (positive pay), 15.15 (bank interfaces), 15.19 (check stock and printing). Increment 132.

FAS does not wait for each bank's specification. It ships complete layouts of its own, each labelled
**"Placeholder layout"**, which it can write and read today. The simulated bank (local portal and tests only) uses them
end to end. Each placeholder is replaced, with no code change, by a new version of the bank interface profile carrying
the bank's own specification: *Check preparation and banking > Bank interfaces > Propose a profile*, proposed by a
treasury officer and approved by the Treasurer (`CHK_BANK_INTERFACE`), effective from its date. Only the real bank
connection (API endpoint or SFTP host) and its credentials stay outside FAS (outbound gateway, CL-031, CL-032, CL-062).

| Code | Kind | Format | Where it is used |
|---|---|---|---|
| PP-CSV-01 | Positive pay | CSV | Profile BI-DEMO-01 (HO-DSB-01, simulated bank) |
| PP-FIX-01 | Positive pay | Fixed width | Profile BI-DEMO-02 (HO-PRZ-01, download) |
| ST-CSV-01 | Bank statement | CSV | Profile BI-DEMO-01 |
| ST-940-01 | Bank statement | MT940 style | Profile BI-DEMO-02 |
| CS-BLK-01 | Check stock | Blank stock with MICR line | Both profiles; the CHECK print until PCSO approves its own template |

The layouts are JSON held on the profile (`chk.bank_interface.positive_pay_layout`, `statement_layout`); the list is
served by `GET /api/v1/checks/bank-interfaces/placeholder-layouts` and offered in the profile dialog
("Start the ... layout from"). Code: `BankFileLayouts`, `Mt940`, `PlaceholderLayouts` (package `checkmanagement.internal`).

## Common rules of positive pay layouts

- One record per check **issued** (action I) or **voided** (action V) since the account's last file, in check-number order.
- `ACCOUNT_NUMBER` is the bank account number of the profile's account (never shown on screen).
- Amounts: `DECIMAL` = `12345.60` (two decimals, no thousands separator); `CENTS` = whole centavos (`1234560`).
- Trailer: `COUNT` = number of records (issues and voids); `TOTAL` = sum of the **issued** amounts only.
- FAS reads a file back with the same layout (the simulated bank does) and refuses it if a record has the wrong number
  of fields or characters, an unknown issue/void code, or a trailer count or total that does not match.
- Layout JSON keys: `format` (CSV or FIXED), `delimiter`, `header`, `dateFormat` (Java pattern), `amountFormat`,
  `issueCode`, `voidCode`, `fields` and `trailer` (each `{field, width, pad, align, title, value}`), `label`.
  Record fields: ACCOUNT_NUMBER, CHECK_NO, CHECK_DATE, AMOUNT, PAYEE, ACTION, LITERAL. Trailer fields: COUNT, TOTAL, LITERAL.

## PP-CSV-01

Placeholder layout PP-CSV-01: positive pay, CSV. Comma-separated, CRLF line ends, values with a comma or quote in
double quotes (quotes doubled). First line: the titles.

| # | Column title | Field | Content | Example |
|---|---|---|---|---|
| 1 | Account number | ACCOUNT_NUMBER | The account's number | 000123450001 |
| 2 | Check number | CHECK_NO | As printed on the check | 000123 |
| 3 | Issue date | CHECK_DATE | yyyy-MM-dd | 2026-12-11 |
| 4 | Amount | AMOUNT | DECIMAL | 12345.60 |
| 5 | Payee | PAYEE | Payee name | Juan dela Cruz |
| 6 | Issue or void | ACTION | I = issued, V = voided | I |

Trailer (last line): `TOTAL`, count of records, total of issued amounts (DECIMAL), e.g. `TOTAL,2,12345.60`.

## PP-FIX-01

Placeholder layout PP-FIX-01: positive pay, fixed width. No header; CRLF line ends; every record exactly 84 characters.

| Pos. | Width | Field | Content | Padding |
|---|---|---|---|---|
| 1–12 | 12 | ACCOUNT_NUMBER | Account number | Zeros on the left |
| 13–22 | 10 | CHECK_NO | Check number | Spaces on the left |
| 23–30 | 8 | CHECK_DATE | yyyyMMdd | — |
| 31–43 | 13 | AMOUNT | Whole centavos (CENTS) | Zeros on the left |
| 44 | 1 | ACTION | I = issued, V = voided | — |
| 45–84 | 40 | PAYEE | Payee name, cut at 40 | Spaces on the right |

Trailer (last line, 25 characters): positions 1–3 `TRL`; 4–10 record count, zeros on the left; 11–25 total of issued
amounts in centavos, zeros on the left. Example: `TRL0000002000000001234560`.

## Common rules of statement layouts

FAS turns the bank's statement file into its own statement upload (`BANK_STATEMENT`: bank_account_code, txn_date,
bank_ref, description, reference, debit, credit, balance, opening_balance on the first line, closing_balance on the
last) under *Bank interfaces > Turn a bank statement file into the statement upload*. Layout JSON keys: `format`
(CSV, the default, or MT940), `delimiter`, `skipLines`, `dateFormat`, `columns` (CSV: name → column number from 1),
`currency` (MT940), `label`.

## ST-CSV-01

Placeholder layout ST-CSV-01: statement, CSV. One header line (skipped), comma-separated, dates MM/dd/yyyy.

| Column | Name | Content | Required |
|---|---|---|---|
| 1 | txn_date | Transaction date, MM/dd/yyyy | Yes |
| 2 | bank_ref | The bank's reference of the line | Yes |
| 3 | description | Narration | No |
| 4 | reference | PCSO's reference (check number, deposit slip) | No |
| 5 | debit | Withdrawal, blank if none | Debit and credit, or one signed `amount` column |
| 6 | credit | Deposit, blank if none | (as above) |
| 7 | balance | Running balance after the line | Yes |

The opening balance is worked back from the first line (balance − credit + debit); the closing balance is the last line's.

## ST-940-01

Placeholder layout ST-940-01: statement, MT940 style (the SWIFT MT940 tags most Philippine banks offer). One tag per
line, CRLF line ends; amounts with a decimal comma; dates YYMMDD.

| Tag | Content | Example |
|---|---|---|
| `:20:` | Transaction reference of the file (max 16) | `:20:STMT261211` |
| `:25:` | Account number | `:25:000123450005` |
| `:28C:` | Statement number / sequence | `:28C:00001/1` |
| `:60F:` | Opening balance: C (credit) or D (debit), date, currency, amount | `:60F:C261211PHP1000000,00` |
| `:61:` | One per transaction: value date YYMMDD, optional entry date MMDD, D/C (RD, RC reversals), amount, `N` + 3-letter type (CHK check, TRF other), PCSO's reference (NONREF if none), `//` the bank's reference | `:61:261211D12345,60NCHK000123//SIM000001` |
| `:86:` | Narration of the `:61:` above (continuation lines without a tag are joined) | `:86:Check encashed` |
| `:62F:` | Closing balance, same form as `:60F:` | `:62F:C261212PHP988654,40` |

FAS computes the running balance from `:60F:` and the lines, and refuses the file if `:62F:` differs from it, if
`:60F:` is missing, or if a `:61:` line does not follow the form above.

## CS-BLK-01

Placeholder layout CS-BLK-01: blank check stock with MICR line. Used as the profile's check stock and as the CHECK
document's placeholder template (`backend/src/main/resources/documents/placeholders/CHECK.html`) while PCSO has
approved no CHECK template under *Administration > Document templates*. The profile's print alignment (mm down, mm
right) moves the whole check; the alignment test prints the same layout, voided.

Paper: blank check security paper, 203.2 × 76.2 mm (8 × 3 in), check voucher stub printed below it.

| Field | Position (mm from the top-left corner of the check) | Width |
|---|---|---|
| bankName | top 5, left 8 | — |
| fundCluster, bankAccount (code) | top 10, left 8 | — |
| checkNo | top 5, right 8 | — |
| checkDate | top 14, right 8 | — |
| payee (after "PAY TO THE ORDER OF") | top 26, left 40 | 110 |
| amount (boxed) | top 25, right 8 | 40 |
| amountInWords (after "PESOS") | top 36, left 20 | 170 |
| signatures (countersignature, signature, third signatory) | top 48, right 8 | 120 |

**MICR line**: E-13B characters in magnetic ink toner, in the clear band of the bottom 15.9 mm (5/8 in); baseline
4.8 mm (3/16 in) from the bottom edge; ending 7.9 mm (5/16 in) from the right edge; 8 characters per inch. Order:
on-us symbol ⑈, check number, ⑈, space, transit symbol ⑆, the bank's routing number (BRSTN, 9 digits), ⑆, space,
account number (digits only), ⑈. Printed from the document field `micrLine`. The BRSTN of each bank account is the
approved setting `checks.micr-brstn` (JSON `{"HO-DSB-01": "010330123"}`); while an account has none, `000000000` is
printed with the red note "Placeholder layout CS-BLK-01 · BRSTN not set ... not for deposit" (`micrPlaceholder`).

Replacing it: the bank's check stock description and alignment on a new profile version; the bank's own check layout
as a CHECK template under Document templates (proposed and approved); each account's BRSTN in `checks.micr-brstn`.
