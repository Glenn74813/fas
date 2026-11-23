# Increment 30: Recalculation of revenue allocation

**Date:** 2026-10-26 · **Scope:** recalculation of posted revenue allocation only through a controlled, approved procedure (MP 8.1-10; TOR 19.10, 19.13).

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-095. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| When it applies | Ratios are an approved, effective-dated setting (`rev.allocation-rules`), and approved history is never rewritten. A correction is a new version effective from a past date, approved after some sales of that date were already allocated. Those sales can then be recalculated. | MP 8.1-10 |
| Request | A request names the game, the sales date, the posting date for the differences and the reason with its authority (`rev:realloc:request`, held by those who upload sales). *Preview* shows each fund and category's ratio before and after and its share before and after.<br>• A request is refused when the sales already use the approved ratios.<br>• It is also refused when any agent's receivables on those sales were already partly collected or written off; the preview names those agents.<br>• Only one request may wait per game and date. | MP 8.1-10 |
| Approval | Someone other than the requester approves it (workflow **REV_REALLOCATION**, `rev:realloc:approve`, held by those who approve sales uploads). Approval runs in one transaction:<br>• it checks that the allocation did not change since the request and that nothing was collected since;<br>• it splits each agent's receivables anew, with the same total;<br>• it replaces the sales lines' shares and records the ratio version they now use;<br>• it posts one journal of the differences per branch, fund and category: receivable (with the agent), deduction, and revenue, or advance sales not yet drawn.<br>The old and new shares of every line stay on record. | MP 8.1-10, TOR 19.13 |
| Audit | Requests, approvals and rejections are audited at high severity with the reason. | MP §9 |
| UI | A **Recalculations** tab on **Revenue allocation** lists requests with their status. *Recalculate* opens a dialog with game, sales date, posting date, *Preview*, the reason and *Submit for approval*. Funds are named in words. Requests appear in **Approvals**. | MP §21 |
| Demo portal | Corrected DEMO_LOTTO ratios (Prize 55% → 50%, Charity 30% → 35%) approved effective yesterday, after yesterday's sales were allocated. | — |

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–29 | 181 | pass |
| **RevenueReallocationIT** (new), on its own game RLIT_GAME:<br>• ₱14,000 of sales allocated at 55% Prize have nothing to recalculate until corrected ratios (50/35) are approved effective ten days ago;<br>• a collection on agent B's receivable blocks the request, naming B;<br>• a blank reason and a user without the right are refused; a second request waits behind the first; the requester cannot approve;<br>• after the AR supervisor approves, Prize receivables are ₱7,000 and Charity ₱4,900, Operating stays ₱1,100 and Prize revenue is ₱7,000. Agent A's receivables are ₱5,000 Prize and ₱3,500 Charity, still ₱9,000 in total;<br>• there is nothing more to recalculate, and the GL balances equal their journal lines. | 1 | pass |
| **Total** | **325** | **pass** |

Frontend: typecheck and 61 tests pass. The API contract covers 395 spec paths.

E2E: 28 tests, all passing. New: Vic previews yesterday's DEMO_LOTTO recalculation (Prize 55% → 50%, Charity 30% → 35%) and submits it; Xia approves it under Approvals; it shows as posted.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Trigger | Corrected ratios approved for a past date | CL-095 (a) |
| Rights | Requesters upload sales; approvers approve sales uploads | CL-095 (b) |
| Collected sales | Refused until the collections or write-offs are reversed | CL-095 (c) |
| Journal | One journal of the differences on a chosen date, not a reversal of the day's journal | CL-095 (d) |
| Advance sales | Differences stay in advance sales until drawn | CL-095 (e) |

## 4. Migrations

`V5_9__revenue_reallocation.sql` adds:
- `rev.reallocation`, with one pending per game and date;
- `rev.reallocation_line`, holding the old and new shares;
- the permissions `rev:realloc:request` and `rev:realloc:approve`, granted to the roles that upload and approve sales;
- workflow REV_REALLOCATION.

Only test databases have seen it; from now on it is append-only.

## 5. Next

The gap list in increment 29 §5, continuing with item 2: a shared document lifecycle and status history (MP-5.2-01/02).
