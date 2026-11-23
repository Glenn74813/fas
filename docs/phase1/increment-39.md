# Increment 39: API keys, scheduled alerts and property photos

**Date:** 2026-10-27 · **Scope:** three TOR requirements not started before: API keys for system clients (TOR 27.3.3), scheduled notifications and alerts (TOR 22.2.4), and storage and retention controls for property photos (TOR 22.4.6, with 22.4.5).

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-104. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| API keys | **Users and access › System clients.** Another system (for example HRIS, the lottery systems or a bank feed) is registered as a *system client*: an account that never signs in and is given roles through the usual access requests and approvals, so it can do only what it was granted.<br>• **Keys:** issued per client with a name and an expiry date (at most 365 days, set at deployment), shown once, and stored only as a SHA-256 hash with a short visible prefix. A key can be revoked with a reason. Its last use is recorded.<br>• **Calls:** a key is sent in the `X-API-Key` header. Such a call is judged by the key alone: no browser session is used or created, and a key that is wrong, revoked or expired, or whose client is disabled, gets 401 and is reported to security monitoring.<br>• **Rotation:** issue a new key, switch the system over, then revoke the old one.<br>• **Audit and access:** registering a client, issuing a key and revoking it are audited, without the key itself. Managing clients needs the new permission `iam:apikey:manage` (security administrators). | TOR 27.3.3 |
| Scheduled alerts | **Overview › My alerts.** Each user chooses what to be told about and how often: every day, every week on a chosen day, or every month on a chosen date (dates 29–31 fall on the last day of shorter months).<br>• **What can be watched:** property warranties ending; property insurance ending; leases expiring; stock at its reorder or critical level; stock lots expiring or expired. Each needs the matching read permission, and each window is "within N days" where one applies.<br>• **Sending:** a run sends one notice through the bell (and e-mail or SMS for users who get those) listing up to 25 items, and nothing when nothing matches.<br>• **Safeguards:** each alert runs once a day at most, even with several servers. A user who has lost the permission gets nothing.<br>• **Preview:** "See today's list" shows what an alert would list now.<br>Modules add conditions through the shared `AlertSource` interface. | TOR 22.2.4 |
| Property photos | **Property card › Photos.** PNG and JPEG photos with a caption and the date taken, scanned and checked like every upload.<br>• **Limits:** the setting `fa.asset-images` sets how many photos a piece of property may have, how large each may be, and how many years a removed photo is kept. Nothing is seeded; photos can be added once the setting is approved.<br>• **Removing:** removal needs a reason and takes the photo out of the gallery, but its file is kept, marked with the date until which it must be kept. "Show removed" brings removed photos back into view. | TOR 22.4.5, 22.4.6 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 167 | pass |
| of which new: **AlertScheduleTest**: daily, weekly and monthly runs, the last day of short months, schedules in words. | 2 | pass |
| SQL Server ITs from increments 1–38 | 204 | pass |
| **ApiKeysIT** (new), over HTTP:<br>• a key acts as its client with the client's roles only, with no session and no CSRF token;<br>• the key wins over a person's session sent with it;<br>• wrong, malformed, expired and revoked keys, keys of a disabled client, and keys sent outside the API are refused;<br>• keys are stored as hashes and kept out of the audit trail;<br>• expiry limits are enforced, a person cannot be given keys and a client cannot sign in. | 3 | pass |
| **ScheduledAlertsIT** (new):<br>• one notice per due run, listing what matches;<br>• never twice a day, and nothing when nothing matches or the alert is stopped;<br>• nothing for a subscriber without the permission;<br>• bad input and other users' alerts are refused;<br>• the five module conditions run and preview. | 3 | pass |
| **PropertyOpsIT**, new test: photos within the approved limits (count, type, size), a removed photo kept with its date and file, the limits setting checked when proposed. | 1 | pass |
| **Total** | **378** | **pass** |

Frontend: typecheck and 77 tests pass. The API contract covers 432 spec paths.

E2E: 40 tests, all passing. New:
- Ana registers a client and issues a key. A separate HTTP client with no session calls the API with the key, and the key is refused once Ana revokes it.
- Sol sets a weekly alert on stock at its reorder point and previews it.
- Pat adds a photo to the demo projector, sees it shown, removes it, and finds it kept.

The accessibility sweep also covers the new pages.

## 3. Migrations

- `V6_5__api_keys.sql`: the account type on users, `iam.api_key`, and the permission `iam:apikey:manage`.
- `V6_6__scheduled_alerts.sql`: `ntf.alert_subscription`.
- `V6_7__asset_images.sql`: `fa.asset_image` and the setting key `fa.asset-images`.

## 4. Next

Other TOR software items still open:
- framework agreements (MP 12.2-05, pending CL-020);
- a real-time status feed in the property module (TOR 22.2.1);
- pivot analysis of reports (TOR 22.2.2);
- standard item coding across modules (TOR 22.3.2);
- property report downloads (TOR 22.3.4);
- OAuth 2.0 client credentials for system clients;
- backup, recovery and retention tooling (MP 19), and load tests (MP 20).
