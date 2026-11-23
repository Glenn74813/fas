# Operations manual (MP 23-19)

Day-to-day running of the FAS for PCSO's ICT operations team. Installation and upgrades are in
[installation-and-deployment.md](installation-and-deployment.md), backups and restores in
[backup-and-recovery.md](backup-and-recovery.md).

## 1. Health and monitoring

| Check | How | Expect |
|---|---|---|
| Node ready | `GET /actuator/health/readiness` on each node (the load balancer's health check) | 200; a node that answers otherwise is taken out of rotation |
| Node alive | `GET /actuator/health/liveness` | 200; restart the node if not |
| Errors | Administration › Operations › Errors: every unhandled error, with its correlation ID, path and user | No new critical errors; a user quoting the reference on an error message finds the entry here |
| Security events | Operations › Security events: denied access, sign-in failures, rate-limit hits, bank-number reveals, break-glass grants | Alerts are raised by the FAS itself (§3) |
| Integrations | Administration › Integrations: the outbox per channel (pending, delivered, failed) and each attempt | Nothing failed; a channel whose circuit is open rests for 5 minutes and then retries |
| BIR EIS | Billing and e-invoices: each e-document's transmission status | None held after its retries |
| Logs | The application log (stdout), one line per event with `[correlation ID]` | Shipped to PCSO's central logging (MP 3.5-04); never contains secrets, tokens or full bank numbers |

The business transaction log (Operations › Transactions) records every change request with its outcome and time,
for tracing a user's complaint.

## 2. Background jobs

The jobs run on every node; each claims its rows atomically, so none runs twice. They need no external scheduler.

| Job | When | What it does | If it fails |
|---|---|---|---|
| Notification dispatch | every 30 s | Sends queued e-mail and SMS | Retried; failures show in the notification's status |
| Integration outbox relay | every 15 s | Delivers messages to other PCSO systems with retries and back-off (1 min to 6 h, 10 attempts) | Message marked failed; resend from Integrations |
| BIR EIS transmission | every minute | Sends finalized e-documents (up to 8 attempts) | Held for a person |
| Online payment reconciliation | every 5 min | Asks the gateway about every pending payment link | Held as "needs checking" |
| Workflow escalation | every 5 min | Escalates approval tasks past their time limit | Retried next run |
| Alerts | every 15 min, sent from 07:00 | Users' scheduled alerts (My alerts) | Retried next run |
| Recurring and auto-reversing journals | hourly | Posts due recurring journals and reversals | The journal stays due; see the error log |
| Prepaid and accrued expenses | every 6 h | Recognises the months that are due | Stays due |
| Recurring bills | every 6 h | Raises due bills | Stays due |
| Overdue bills | 07:00 daily | Marks bills overdue and notifies | Retried next day |
| Idempotency keys | hourly | Removes expired request keys | Harmless |
| Recovery checks | 01:30 daily (Asia/Manila) | Runs every integrity check (§4) and alerts on any failure | See §4 |

Each interval is a `fas.*` property (for example `fas.integrity.cron`); change it only with a recorded reason.

## 3. Alerts to act on

| Alert | Meaning | Action |
|---|---|---|
| Repeated sign-in failures, access denials | Five failed sign-ins or ten denials by one user within 15 minutes | Check with the user; if it is not them, disable the account (Users and access) and report the incident to PCSO's security officer |
| Break-glass administrator grant | `FAS_BOOTSTRAP_ADMIN_OID` was used | Expected once at installation; otherwise treat as an incident and remove the variable |
| Recovery check failed | An integrity check found a difference | §4 |
| Integration channel failing | A partner system refuses or is down | Contact the partner; messages wait and are not lost |
| Malware found in an upload | The scanner rejected a file | The file was not stored; inform the uploader and PCSO's security officer |

## 4. Recovery checks

Operations › Recovery checks runs every check on demand; the nightly job runs them too. Each check compares two
independent records of the same fact, or looks for work that is stuck:

| Check | Area | Confirms |
|---|---|---|
| ACCT_BALANCED | Accounting | Every posted journal balances, and its lines add up to its totals |
| ACCT_GL_BALANCE | Accounting | The ledger balances equal the posted entries, per account, fund, office and period |
| INV_BALANCE | Inventory | Each stock balance equals the running balance of its stock card |
| AUDIT_CHAIN | Audit | The audit trail's hash chain is unbroken: no entry is missing or altered |
| DOC_FILES | Documents | Every attached file is in the file store with the checksum recorded at upload |
| INTG_STUCK, INTG_DEAD | Integrations | No outbound message is stuck in sending or has failed for good |
| NTF_STUCK | Notifications | No e-mail or SMS is stuck in sending |
| OPS_IDEMPOTENCY | Operations | No retry-safe request was left unfinished |

A failed check names the records involved. Do not correct data in the database: report it to the supplier's
support (severity by TOR 30.5), who fixes the cause and corrects the data through the application with an audited
entry. After any restore, run every check before users are let back in.

## 5. Routine tasks

| Frequency | Task |
|---|---|
| Daily | Review the error log, security events, failed integration messages and the nightly recovery checks |
| Weekly | Confirm the backups ran and the weekly test restore passed ([backup-and-recovery.md](backup-and-recovery.md) §2) |
| Monthly | Review users who have not signed in for 90 days and grants nearing their end date with the Security Administrator; run `python3 scripts/sca.py` against the release in use |
| Quarterly | Restore test of the full system on staging; review the API keys of system clients (they expire within a year) |
| Yearly | Rotate the Entra client secret and webhook secrets before they expire; review the retention schedule (Operations › Retention and legal holds) |
| Yearly | Save the books of accounts for the BIR as CSV (Ledgers › Print a book of accounts › Save as CSV) and submit them as the BIR requires; report any upgrade of the FAS version, change of location or retirement to the RDO ([bir-annex-b.md](../technical/bir-annex-b.md)) |

### Database change logging

`backend/deploy/sql/database-audit.sql` turns on SQL Server Audit for the FAS database: every INSERT, UPDATE and
DELETE by any login, changes to schemas, permissions, roles and users, and sign-ins to SQL Server, in audit files
outside the database (RMC 5-2021 Annex B item 11.s). Run it as a sysadmin after the migrations and
`database-roles.sql`, with `@path` set to a folder that is backed up and kept for ten years. To read it:

```sql
SELECT event_time, server_principal_name, action_id, object_name, statement
FROM sys.fn_get_audit_file('<folder>/fas_change_audit*.sqlaudit', DEFAULT, DEFAULT)
WHERE event_time >= '2026-11-01' ORDER BY event_time;
```

## 6. Common problems

| Symptom | Likely cause | What to do |
|---|---|---|
| Every page answers 503 | No node is ready: database unreachable or migrations failed | Check the database and the node log for the Flyway message |
| Users are sent back to sign in | Session idle timeout, or the Entra registration changed | Check `FAS_SESSION_IDLE_TIMEOUT` and the Entra secret's expiry |
| "Uploads are disabled" | No malware scanner configured or reachable | Check `FAS_ATTACHMENTS_CLAMD_HOST` and the ClamAV daemon |
| A function says a setting is not approved | A PCSO setting it needs has no approved value in force | The configuration maker proposes it and the approver approves it (Administration › Configuration) |
| No e-mail arrives | SMTP not configured, or the relay refuses | Check `SPRING_MAIL_HOST`, `FAS_NOTIFICATIONS_EMAIL_FROM` and the notification's status |
| "Too many requests" | The user passed the rate limit (600 requests, 120 changes per minute) | Usually a script or a stuck browser tab; the limit resets within a minute |
