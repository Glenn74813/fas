# Increment 35: Retry-safe calls, paging and sorting

**Date:** 2026-10-27 · **Scope:** idempotency for retryable state-changing API calls (MP 17-04), and server-side paging and sorting of long lists with sortable, paged tables (MP 17-03, 21-02). This is item 5 of the gap list in increment 29 §5.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-100. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Idempotency-Key | A POST, PUT or PATCH under `/api/` may carry an `Idempotency-Key` (1–100 letters, digits or `. _ : -`).<br>• **First call:** it runs, and if it succeeds its status, type and body are kept for that user and key.<br>• **Retry with the same method, path and body:** it gets the same response with `Idempotency-Replayed: true`, and nothing runs again.<br>• **Refused:** another request under a used key (422 `IDEMPOTENCY_KEY_REUSED`), a retry while the first is still running (409 `REQUEST_IN_PROGRESS`) and a malformed key (400).<br>• A failed call keeps nothing, so it can be retried.<br>• Keys are per user and forgotten after 24 hours (hourly purge).<br>• File uploads are left to the import pipeline's own duplicate-file check.<br>The filter runs after Spring Security and inside the rate limiter and transaction log, so replays are counted and logged. Calls without the header behave as before. Postings, budget movements and the outbox stay idempotent on their own keys. | MP 17-04 |
| Paging and sorting | A shared `PageView` (rows, total, page, size, sort, direction). Each list names its sort keys, mapped to its own columns, so no column name ever comes from the request. A page holds 1–200 rows (default 50). Two new endpoints page and sort in the database:<br>• `GET /api/v1/accounting/journals/page`: postingDate, journalNo, amount, status, type, preparedAt;<br>• `GET /api/v1/ap/vouchers/page`: dvDate, dvNo, payee, netAmount, grossAmount, status, fund.<br>The existing list endpoints are unchanged. | MP 17-03 |
| UI | Shared sort headers and a pager (rows per page, previous/next, total). **Journal entries** and **Accounts payable › Vouchers** use them; changing a filter or the sort returns to the first page. Journals had been cut off at the latest 500, which no longer applies. | MP 21-02 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 150 | pass |
| of which new: **PageViewTest**. Defaults to the first 50 newest; a chosen column sorts ascending; a size of 0 or 201, a negative page, an unknown sort (including an injection attempt) and a bad direction are refused. | 2 | pass |
| SQL Server ITs from increments 1–34 | 187 | pass |
| **OperationsIT**, new test (through HTTP):<br>• a call with a key runs once, and its retry returns the same body, marked replayed, with nothing run again;<br>• the key with another body gets 422, and a malformed key gets 400;<br>• a failing call with a key runs again on retry;<br>• another user's same key is a separate request;<br>• keys older than a day are purged. | 1 | pass |
| **JournalPagingIT** (new): three journals of ₱100, ₱200 and ₱300 come 2 to a page sorted by amount (100, 200, then 300), or 300 first descending, with a total of 3. | 1 | pass |
| **Total** | **339** | **pass** |

Frontend: typecheck and 63 tests pass, including the sort toggle and the page query. The API contract covers 410 spec paths.

E2E: 33 tests, all passing. New: Ben sorts the journal list by amount ascending, then descending, and the rows follow; the pager is shown.

## 3. Migrations

`V6_3__idempotency_keys.sql` adds `ops.idempotency_key`, unique per user and key. Only test databases have seen it; from now on it is append-only.

## 4. Next

The gap list continues with item 6: GL trend and variance reports, a GL ad hoc report builder (MP-5.6-20/21), and ad hoc reports for AP and AR (TOR-13.8-05, TOR-25.1.15-03).
