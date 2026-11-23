# Installation and deployment (MP 23-23, 23-33)

How the FAS is built, installed, configured, upgraded and rolled back. Hardening is in
[secure-configuration.md](secure-configuration.md), backups in [backup-and-recovery.md](backup-and-recovery.md), and
day-to-day running in [operations-manual.md](operations-manual.md).

## 1. What is deployed

| Part | What it is | Runs on |
|---|---|---|
| Application | One Spring Boot application (`fas-backend-*.jar`) holding every module and, when built with `-Pspa`, the web front end | Java 21 (a supported JDK with current security updates), on two or more nodes behind PCSO's load balancer |
| Database | One Microsoft SQL Server database (Enterprise edition in production, TOR 27.1.3), its schema created by the Flyway migrations inside the application | PCSO's SQL Server, with Always On for HA/DR |
| File store | The attachments (`FAS_ATTACHMENT_STORAGE`), a directory shared by every node | PCSO's file server or storage, backed up with the database |
| Sign-in | Microsoft Entra ID (OpenID Connect); the FAS stores no passwords | PCSO's Entra tenant |
| Optional | ClamAV daemon (malware scanning of uploads), SMTP relay (e-mail), webhook endpoints of other PCSO systems | PCSO infrastructure |

The nodes are stateless: sessions are in the database (`SPRING_SESSION`) and background jobs claim their rows
atomically, so any number of nodes can run and any node can be restarted (MP 20-02). The load balancer needs no
sticky sessions.

## 2. Building a release

On the build machine (no internet access is needed once the dependency caches are filled):

```bash
cd frontend && npm ci && npm run build
cd ../backend && ./mvnw -Pspa clean verify
```

`verify` runs every unit test, the SQL Server integration tests (Docker is needed for Testcontainers) and the checks
that the API description and the generated technical documents are current. The release is
`backend/target/fas-backend-<version>.jar`. Run `python3 scripts/sca.py` for the dependency vulnerability check and
`npm run e2e` (in `frontend`) for the browser tests before a release is accepted. Record the test reports with the
release notes (MP 23-28, 23-35).

## 3. First installation

1. **Database.** The DBA creates an empty database (for example `fas`), turns on
   TDE and the backups of [backup-and-recovery.md](backup-and-recovery.md) §1, and creates two principals: a deploy
   principal for migrations and an application principal. No FAS script creates logins or passwords.
2. **Entra ID.** PCSO's Entra administrator registers the FAS as a web application with the redirect URI
   `https://<fas host>/login/oauth2/code/entra`, a client secret (or certificate), and the scopes `openid`, `profile`
   and `email`. For system clients that call the API, an Application ID URI (`api://<app id>`) is also defined.
3. **Secrets and settings.** Put the environment variables of §4 in the platform's secret store, never in files in
   the image. Set `FAS_BOOTSTRAP_ADMIN_OID` to the Entra object ID of the first Security Administrator.
4. **Start one node.** On start, Flyway creates or upgrades the schema under the deploy principal. Wait until
   `GET /actuator/health/readiness` answers 200.
5. **Database roles.** The DBA runs `backend/deploy/sql/database-roles.sql` in the FAS database and maps the
   principals to the roles it creates (`fas_migrator`, `fas_app`, `fas_readonly`, `fas_auditor`).
6. **First administrator.** The person named in `FAS_BOOTSTRAP_ADMIN_OID` signs in; the FAS grants them Security
   Administrator once, as a critical audited alert. Remove `FAS_BOOTSTRAP_ADMIN_OID` and restart. From then on every
   role grant is made by an administrator and approved by a second one.
7. **Start the other nodes** and add them to the load balancer.
8. **Set up PCSO's data**, in order: the organization structure and funds, the chart of accounts (Administration ›
   Imports, *Chart of accounts*; the COA chart is ready in `docs/samples/coa-chart`), the settings of
   [the settings list](../technical/settings.md), the posting rules, workflows and number series, then users and
   roles ([administrator-guide.md](administrator-guide.md)). Opening balances and master files are loaded through the
   other imports with their approvals (MP 23-36).

## 4. Configuration

Every value comes from the environment. Nothing sensitive is in `application.yml` or the image.

### Required

| Variable | What it is |
|---|---|
| `FAS_DB_URL` | JDBC URL, e.g. `jdbc:sqlserver://db-host:1433;databaseName=fas;encrypt=true;trustServerCertificate=false` |
| `FAS_DB_USERNAME`, `FAS_DB_PASSWORD` | Application principal (member of `fas_app`) |
| `FAS_DB_MIGRATION_USERNAME`, `FAS_DB_MIGRATION_PASSWORD` | Deploy principal for Flyway (member of `fas_migrator`); defaults to the application principal, which production must not use |
| `FAS_ENTRA_TENANT_ID`, `FAS_ENTRA_CLIENT_ID`, `FAS_ENTRA_CLIENT_SECRET` | The Entra registration of §3 |
| `FAS_PUBLIC_BASE_URL` | Public URL of the FAS, used in e-mail links |
| `FAS_ATTACHMENT_STORAGE` | Shared directory of the attachments (every node must see the same one) |
| `FAS_ATTACHMENTS_CLAMD_HOST` (and `_PORT`, default 3310) | Malware scanner; uploads are refused until it is set |

### Optional

| Variable | Default | What it does |
|---|---|---|
| `FAS_DB_POOL_SIZE` | 20 | Database connections per node |
| `FAS_SESSION_IDLE_TIMEOUT` | 30m | Idle time before a session ends (PCSO policy, CL-008) |
| `FAS_COOKIE_SECURE` | true | Keep true; false only for local development over HTTP |
| `FAS_FORWARD_HEADERS` | none | `framework` only behind the approved reverse proxy, so the FAS sees the original host and client address |
| `FAS_ATTACHMENT_MAX_SIZE`, `FAS_ATTACHMENT_MAX_BYTES` | 25MB | Largest upload |
| `FAS_IMPORT_MAX_ROWS` | 50000 | Largest import file |
| `SPRING_MAIL_HOST`, `FAS_NOTIFICATIONS_EMAIL_FROM` (and `FAS_SMTP_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`) | off | E-mail notifications through the SMTP relay (STARTTLS required); off unless the host and sender are both set |
| `FAS_API_AUDIENCE` (and `FAS_API_ISSUER`) | off | OAuth client-credential tokens from Entra for system clients |
| `FAS_INTEGRATIONS_WEBHOOKS_CHANNELS_<NAME>_URL`, `..._SECRET` | none | A webhook channel to another PCSO system (HTTPS; the secret signs each message) |
| `FAS_SCHEDULING_ENABLED` | true | Background jobs; they are safe on every node, so leave on |
| `FAS_API_DOCS` | false | API description and Swagger UI; true only on development and test servers |
| `FAS_ALLOW_SIMULATORS` | false | Simulated e-mail, SMS, scanner, BIR EIS and payment gateway, labelled "SIMULATOR - NOT VALIDATED". **Never true in production** |

Job intervals and security limits have defaults that suit production (`fas.*` properties, for example
`FAS_SECURITY_RATE_LIMIT_PER_MINUTE`); change them only with a recorded reason.

## 5. Upgrades: the production deployment plan

Deployments go to production only after UAT acceptance and PCSO's written approval (TOR XI). For each release:

| Step | Who | What |
|---|---|---|
| 1. Approve | PCSO change board | The release, its notes, test evidence and the window; users told in advance |
| 2. Rehearse | Supplier + PCSO ICT | The same upgrade on staging restored from a recent production backup; time it; run the recovery checks |
| 3. Back up | DBA | A full backup and a copy of the attachments just before the window (the restore point) |
| 4. Drain | ICT | Put the maintenance page on the load balancer; wait for running requests to end |
| 5. Upgrade | ICT | Stop every node; start one node on the new release (Flyway applies the new migrations); wait for readiness 200 |
| 6. Check | Supplier + PCSO | Operations › Recovery checks: every check passes; a smoke test of sign-in, a ledger inquiry and one approval queue per module |
| 7. Open | ICT | Start the other nodes, remove the maintenance page, watch errors and response times for an hour |

## 6. Rollback

Migrations are append-only and change the schema forward. A release is therefore rolled back by **restoring**, not by
running old code on the new schema:

1. If the problem is found **before users are let back in** (step 6): stop the nodes, restore the database from the
   step 3 backup and the attachments from their copy, start the previous release, and run the recovery checks.
2. If it is found **after users have worked**: restoring would lose their work. Prefer a corrective release (a new
   migration and fix) through the same plan. If PCSO decides to restore anyway, record the time of the restore point
   and have each office re-enter what was done since; the audit log of the lost period is exported first for the
   record.
3. A configuration change (a setting, a workflow, a posting rule) is never rolled back by restoring: propose and
   approve the previous value with a new effective date.

Record every deployment and rollback (date, release, who, outcome) in the release notes and known-issues register
(MP 23-35).
