# Integration matrix (MP 17-08, 23-27)

Every interface between the FAS and another system, as built: who owns it, how it works, its format, how it is
authenticated, how often and how much, what happens on errors, and how it is reconciled. The design-stage matrix with
the full list of documents needed from each party is [docs/phase0/H-integration-matrix.md](../phase0/H-integration-matrix.md);
the open questions are in [PCSO-questions.md](../PCSO-questions.md) under the CL numbers shown.

**Status** is one of:
- **Built**: works now and is tested;
- **Built, generic**: works with a generic format, and needs the partner's own format or credentials to go live;
- **Simulator**: the FAS side is built and tested against a simulator, which runs only where
  `fas.integrations.allow-simulators` is set (never in production);
- **Waiting**: cannot be built until PCSO or the partner supplies the specification.

| ID | Interface | Direction | Status | Owner |
|---|---|---|---|---|
| INT-01 | Microsoft Entra ID sign-in | Entra ↔ FAS | Built | PCSO ICT (tenant) |
| INT-02 | Lottery sales and prizes | Gaming systems → FAS | Built, generic (CL-033) | PCSO Gaming, system vendor |
| INT-03 | Agents' remittances | Banks, gaming systems → FAS | Built, generic (CL-033) | PCSO Treasury |
| INT-04 | Bank statements | Banks → FAS | Built, generic (CL-032) | PCSO Treasury, each bank |
| INT-05 | Positive Pay | FAS → banks | Built, generic (CL-031, CL-062) | PCSO Treasury, each bank |
| INT-06 | Electronic disbursement files | FAS → banks | Waiting (CL-040) | PCSO Treasury |
| INT-07 | BIR e-invoicing (EIS) | FAS → BIR | Simulator (CL-023) | PCSO Tax, BIR |
| INT-08 | BIR returns and certificates | FAS → BIR (upload by PCSO) | BIR 2307 built from PCSO's template; other formats waiting (CL-025) | PCSO Tax |
| INT-09 | Employee master (HRIS) | HRIS → FAS | Waiting (CL-034); employees are kept in the FAS meanwhile | PCSO HR |
| INT-10 | Charity assistance (CSIS) | CSIS ↔ FAS | Waiting (CL-047) | PCSO Charity Sector |
| INT-11 | Online payment of bills | Gateways ↔ FAS | Simulator (CL-040) | PCSO Treasury, provider |
| INT-12 | E-mail | FAS → SMTP relay | Built | PCSO ICT |
| INT-13 | SMS | FAS → SMS provider | Simulator (CL-041) | PCSO ICT, provider |
| INT-14 | Digital signatures | FAS ↔ signing service | Waiting (CL-039) | PCSO ICT and Legal |
| INT-15 | Malware scanning of uploads | FAS → ClamAV | Built | PCSO ICT Security |
| INT-16 | Data migration from legacy systems | Legacy → FAS | Built, generic (CL-046) | PCSO data owners |
| INT-17 | Asset and stock labels | FAS → printers | Built for printable QR labels; label-printer languages waiting (CL-035) | Supplier (hardware) |
| INT-18 | Security monitoring and logs | FAS → SIEM | Built, generic (CL-007) | PCSO ICT Security |
| INT-19 | Other PCSO systems calling the FAS | Systems → FAS | Built | PCSO ICT |
| INT-20 | The FAS telling other PCSO systems | FAS → systems | Built | PCSO ICT |

## Details

### INT-01 Microsoft Entra ID
- **Method:** OpenID Connect authorization code with PKCE. The FAS holds no passwords.
- **Authentication:** a confidential client (`FAS_ENTRA_CLIENT_ID` / `FAS_ENTRA_CLIENT_SECRET`, from the secret store).
- **Frequency:** every sign-in.
- **Errors:** a refused sign-in is a security event. A user who is inactive in the FAS is refused even if Entra
  accepts them.
- **Reconciliation:** FAS users are matched by their Entra object id. Grants are kept in the FAS and approved by a
  second administrator.

### INT-02 Lottery sales and prizes
- **Method:** file upload through Imports: `SALES`, `PRIZES`, `PRIZE_CLAIMS`.
- **Format:** CSV or Excel in the FAS template, until PCSO gives each system's layout.
- **Authentication:** an FAS user with the upload permission. Another user approves the import.
- **Frequency:** daily.
- **Volume:** up to `FAS_IMPORT_MAX_ROWS` rows per file (50,000 by default).
- **Errors:** the file or individual rows are rejected with a reason per row and a downloadable error report. Nothing
  is committed until the import is approved.
- **Reconciliation:** the control totals of the file are checked against the rows. The revenue allocation report
  reconciles the allocated amounts to the source sales.

### INT-03 Agents' remittances
- **Method:** Imports `REMITTANCE` and `AGENT_MASTER`.
- **Format:** CSV or Excel in the template.
- **Frequency:** daily.
- **Errors:** an unmatched or held remittance goes to **Remittance exceptions** for follow-up.
- **Reconciliation:** remittance monitoring sets the amount due against each bank remittance, with any shortage or
  overage.

### INT-04 Bank statements
- **Method:** Import `BANK_STATEMENT` into bank reconciliation.
- **Format:** a generic CSV, until each bank's format is supplied.
- **Frequency:** daily or monthly, per account.
- **Errors:** duplicate lines and statements are refused. An unmatched line stays open as a reconciling item.
- **Reconciliation:** the bank reconciliation statement checks the statement balances and the adjusted bank balance
  against the book.

### INT-05 Positive Pay
- **Method:** a CSV file of a bank account's released and available checks, downloaded from **Checks** (audited)
  and sent to the bank by PCSO.
- **Format:** generic: account, check number, date, amount and payee. Each bank's own format is CL-062.
- **Frequency:** per check batch, or daily.
- **Reconciliation:** cleared checks are matched in bank reconciliation.

### INT-06 Electronic disbursement
Not built. It needs the scope decision and the banks' file specifications (CL-040).

### INT-07 BIR EIS
- **Method:** each finalized or cancelled bill is queued for EIS transmission, with its status shown on the bill.
- **Errors:** retries with back-off; failures are visible on the bill.
- **Status:** no real transport exists until BIR's current EIS specification and PCSO's accreditation are available
  (CL-023, CL-024). The simulated transport is test-only.

### INT-08 BIR returns and certificates
- **Built:** BIR Form 2307, laid out as PCSO's template (`docs/2307.jpg`); the taxes-withheld report per tax code;
  the books.
- **Waiting:** the alphalists, SAWT, QAP and the other return formats (CL-025).
- **Reconciliation:** return totals against the general ledger, through the withheld report and the trial balance.

### INT-09 HRIS
Waiting for the HRIS interface specification (CL-034). Until then, employees and custodians are kept in the FAS
(employee receivables, property accountability).

### INT-10 CSIS
Waiting for the interface specification and data ownership (CL-047).

### INT-11 Online payment gateways
- **Method:** the customer pays through the provider's hosted checkout, opened from the bill's payment link.
- **Callbacks:** the provider calls `POST /api/v1/payments/callbacks/{gateway}`. The FAS verifies the signature
  before touching the database, then asks the provider for the status, server to server, and acts only on that
  answer.
- **Errors:** an invalid signature is refused and recorded as a security event. A wrong amount is held as a mismatch
  for a person to review. Repeated callbacks change nothing.
- **Reconciliation:** the provider's settlement report against the payments recorded.
- **Status:** built against the simulator. Live use needs the provider and merchant onboarding (CL-040).

### INT-12 E-mail
- **Method:** SMTP with STARTTLS required, sender `FAS_NOTIFICATIONS_EMAIL_FROM`.
- **Frequency:** event-driven. Notices are queued in the business transaction and sent by a background job.
- **Errors:** retries with back-off. Failures are counted on **Operations** (recovery check `NTF_STUCK`).
- **Pending:** the relay details and sender domain (SPF, DKIM, DMARC) come from PCSO ICT (CL-041).

### INT-13 SMS
The FAS queues SMS for the categories PCSO selects and the users who have a mobile number. Delivery needs a provider
(CL-041). Until then only the test simulator sends.

### INT-14 Digital signatures
Waiting for the signature policy, the certificate authority and the legal basis (CL-039). Approvals are meanwhile
recorded with the user, the time and the audit trail.

### INT-15 ClamAV
- **Method:** the clamd protocol to `FAS_ATTACHMENTS_CLAMD_HOST`, for every upload.
- **Errors:** an infected or unscannable file is refused. Until a scanner is configured, uploads are refused
  (CL-042).

### INT-16 Data migration
- **Method:** the same import pipeline, one import type per kind of record: `ACCOUNTS`, `ORG_UNITS`, `SUPPLIERS`,
  `AGENT_MASTER`, `JOURNALS` (opening balances), `BUDGET_LINES`, `FA_ASSETS`, `FA_LEASE`, `APP_ITEMS` and others.
- **Reconciliation:** the legacy trial balance and subsidiary ledgers against the FAS's. This is the data migration
  report, which PCSO produces at cutover (CL-046).

### INT-17 Labels
Property QR tags are printed from the FAS as printable labels. Driving a particular label printer's language waits
for the hardware specification (CL-035).

### INT-18 Security monitoring and logs
- **Method:** application logs to standard output, with a correlation id per request. The deployment's log agent
  forwards them.
- **Also kept in the database:** security events, the transaction log and the error log, shown on **Operations**.
- **Pending:** the target SIEM (CL-007).

### INT-19 Other PCSO systems calling the FAS
- **Method:** REST `/api/v1`, JSON, documented in `frontend/src/api/openapi.json`.
- **Authentication:** an API key or an OAuth client-credentials token (`FAS_API_ISSUER`, `FAS_API_AUDIENCE`), for a
  service account whose roles are granted and approved like a person's.
- **Errors:** problem-details responses with a stable code. An `Idempotency-Key` makes retries safe. Rate limiting
  applies.
- **Agreement:** one per system (owner, scope, volume), recorded under **Administration › Users and access ›
  System clients**.

### INT-20 The FAS telling other PCSO systems
- **Method:** signed webhooks through the transactional outbox, one channel per system, configured per deployment
  (`FAS_INTEGRATIONS_WEBHOOKS_CHANNELS_<NAME>_URL` and `_SECRET`).
- **Errors:** retries with exponential back-off and jitter, then the dead-letter state with an alert to the
  integration administrators. A circuit breaker rests a failing channel.
- **Reconciliation:** every message and attempt is listed under **Administration › Integrations**. Dead letters can
  released for delivery again there (**Release for delivery**, with a reason).
