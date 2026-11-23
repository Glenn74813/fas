# Increment 20: Error and transaction logs, security monitoring and hardening

**Date:** 2026-10-26 · **Scope:** the plan in increment-19.md §5 (1):
- the error and transaction logs (TOR 27.4);
- error detection, recovery handling and alerts (TOR 27.5.4–27.5.6);
- rate limiting, sign-in and suspicious-activity monitoring (MP-16.1-05, MP-17-05);
- audited unmasking and alerts on unauthorized attempts (MP-16.2-03, TOR 27.6.16);
- database roles (TOR 27.6.4).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet:
- authentication and monitoring of inbound machine interfaces (no inbound interface exists yet);
- retention and purging of the logs;
- masking of fields other than bank account numbers.

The open points are in CL-085. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Three logs | The business audit log (since Increment 1), the **error log** and the **transaction log**. All three carry the request's correlation ID, so one ID links what was asked, what changed and what failed. | TOR 27.4.2 |
| Error log | One row per failure, with:<br>• timestamp, severity (warning, error, critical), code and exception type;<br>• message, source component (handler method or job) and stack trace;<br>• affected resource, and the environment (version, host, profiles, Java);<br>• user, session reference and address;<br>• the action taken.<br>It is written for unexpected request errors (the client still gets only Problem Details and the correlation ID) and for failed background jobs: the outbox relay, notification dispatch, auto-reversal, and any scheduled job that does not handle its own failure. | TOR 27.4.4, 27.5.5 |
| Transaction log | One append-only row per state-changing API call, with:<br>• transaction ID (the correlation ID) and timestamp;<br>• user and source address;<br>• destination path, handler, and the route with its identifiers;<br>• HTTP status, outcome (success, rejected or failed) and error code;<br>• duration, and request and response sizes.<br>Bodies are never kept: what changed is in the audit log under the same ID. | TOR 27.4.5 |
| Error handling | Errors are logged as they happen, together with what the system did (rolled back, retried on the next run, dead-lettered). The System Administrator acknowledges an error, then resolves it with a note; both steps are audited. | TOR 27.5.4 |
| Alerts | **Errors:** errors and critical errors alert holders of `ops:error:manage`, once per error code and source per quiet period (`fas.operations.alert-quiet-period`, 15 minutes).<br>**Security:** security patterns alert holders of `iam:security:alert`.<br>Both go in-app, and by e-mail or SMS where configured. | TOR 27.5.6 |
| Rate limiting | Per signed-in user, or per address before sign-in, each minute: 600 API calls and 120 state-changing ones by default (`fas.security.rate-limit.*`). Over the limit the call gets 429 Problem Details with `Retry-After`, and it is logged and signalled. | MP-16.1-05, MP-17-05 |
| Security monitoring | Each signal is audited and counted over 15 minutes (`fas.security.monitor.*`):<br>• **refused sign-ins** (forged or expired token, state mismatch, no object ID), counted per address: 5 raise an alert;<br>• **denied actions**, counted per user: 10 raise an alert;<br>• throttling, a disabled user's session and an unauthorized unmask attempt alert at once.<br>Each alert is a flagged `SECURITY_ALERT` in the audit log. **Security events** shows them to the security administrators, who do not search the whole audit log. | MP-16.1-05, TOR 27.6.6 |
| Unmasking | Bank account numbers (suppliers' and PCSO's) stay masked in every view. The Treasurer's **Reveal** button (`sup:bank:unmask`, `cash:bank:unmask`) shows the full number, and each reveal is audited with high severity. An attempt without the right is refused, audited with the alert flag and alerts the security administrators. | MP-16.2-03, MP-16.2-05, TOR 27.6.16 |
| Database roles | `backend/deploy/sql/database-roles.sql`, run by the DBA after the migrations (idempotent). It creates no logins or passwords. The roles:<br>• `fas_migrator`: DDL;<br>• `fas_app`: business data, with no DDL, and the audit and transaction logs append-only (DENY UPDATE/DELETE);<br>• `fas_readonly`: business data only, with no sessions and no logs;<br>• `fas_auditor`: the logs only. | TOR 27.6.4 |
| UI | **Operations**:<br>• **Errors:** today's counts, filters, the detail with its stack trace, Acknowledge and Resolve;<br>• **Transactions:** filtered by outcome, transaction ID or path;<br>• **Security events:** 1–90 days, alerts only.<br>**Reveal** buttons on the bank-account lists. | MP §21 |
| Demo portal | **Sid System Admin** (System Administrator), and one synthetic demo error to handle. | — |

**Permissions and roles:**
- the new **System Administrator** role (`SYSTEM_ADMIN`): `ops:log:read` and `ops:error:manage`. It has no financial, configuration or user rights.
- the Security Administrator: `ops:log:read` and `iam:security:alert`;
- the auditor: `ops:log:read`;
- the Treasurer: `sup:bank:unmask`, `cash:bank:unmask` and `sup:supplier:read`.

**Design notes:**
- `ErrorRecorder` and `SecurityEvents` are shared interfaces implemented by the new **operations** module, so no business module depends on it.
- Log writes and alerts run in their own transaction after the caller's transaction ends. They survive its rollback and never wait on its locks.
- The two filters run right after Spring Security. They are registered as beans so web-slice tests do not load them.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–19 | 156 | pass |
| **OperationsIT** (new), through HTTP with a probe controller:<br>• an unexpected error: the client sees no internals; the error log has every field; one alert for a burst; the transaction log has the same ID, 500, `INTERNAL_ERROR`, sizes and duration, and refuses deletion; acknowledge and resolve (a resolution is required, a resolved error cannot be reopened); others cannot read the logs;<br>• a successful change logs its route and identifiers; reads are not logged;<br>• the sixth change in a minute (limit lowered to 5) gets 429 with `Retry-After`; it is logged as `REJECTED:RATE_LIMITED`, audited once, and alerts once;<br>• five refused sign-in callbacks from one address are audited with the OAuth error and alert once; ten denials by one user alert once, and more do not; another address is counted apart;<br>• a supplier admin's reveal is refused, flagged and alerts; the Treasurer's reveal returns the number with `no-store` and is audited. | 5 | pass |
| **DatabaseRolesIT** (new): the script is applied twice, then exercised through real logins with random synthetic passwords:<br>• the application cannot delete or update the logs, create or drop tables;<br>• reporting cannot write, read sessions or read the audit log;<br>• auditors read only the logs. | 1 | pass |
| **Total** | **305** | **pass** |

Frontend: typecheck and 47 tests pass (new: the log filters). The API contract covers 330 spec paths.

E2E (16 tests, all passing; run against a fresh demo portal on :8182). New:
1. Sid acknowledges and resolves the demo error, and finds the resolve call in the transaction log.
2. Noel reveals HO-OPR-01's number. Mia gets no button, and her forged call is refused with 403. Ana's security events show the `UNMASK_DENIED` alert naming Mia.

**Dependency scan:** three new advisories against `undici` 8.11.2, a dev-only dependency of jsdom used by the frontend tests. The fix (8.12.2, released 2026-10-15) is newer than the npm cooldown in `frontend/.npmrc`. They are waived until 2026-11-30, to be removed by bumping once the cooldown allows.

**Found while testing:**
- The supplier and cash `BankAccountReveal` beans clashed by name; they are now `SupplierBankAccountReveal` and `PcsoBankAccountReveal`.
- The Treasurer could not see suppliers (`sup:supplier:read` missing); it is granted.
- Supplier bank numbers are stored without separators.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Log retention | Kept indefinitely; the transaction log is append-only | CL-085 (a) |
| Rate limits | 600 calls and 120 changes per minute, per user, per node | CL-085 (b) |
| Alert thresholds | 5 refused sign-ins per address and 10 denials per user in 15 minutes | CL-085 (c) |
| Who may unmask | The Treasurer; every reveal audited | CL-085 (d) |
| Database roles | Four roles; PCSO maps its principals | CL-085 (e) |
| Stack traces | Kept, readable by administrators and auditors only | CL-085 (f) |

## 4. Migrations

`V5_0__operations_logs.sql`:
- the `ops` schema, with `ops.error_log` and the append-only `ops.transaction_log`;
- the permissions `ops:log:read`, `ops:error:manage`, `iam:security:alert`, `sup:bank:unmask` and `cash:bank:unmask`;
- the System Administrator role and the grants above.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. The remaining AP items: Requests for Payment, prepaid and accrued schedules, late-delivery penalties, and supplier confirmation letters once their format is supplied.
2. A reconciliation pass over the register.
3. Inbound interface authentication (TOR 27.6.6) when the first inbound interface is agreed.
