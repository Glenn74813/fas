# Increment 26: Inter-branch accounting and consolidation

**Date:** 2026-10-26 · **Scope:** multi-branch accounting (TOR 1.6, 2.1.6, 10.1.5), the reciprocal accounts reconciliation (TOR 6.8) and automatic offsetting at consolidation (TOR 6.9).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet: consolidated financial statements on the approved statement layouts (CL-091 (c)).

The open points are in CL-091. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Branches | An org unit belongs to a branch when it is a unit of an approved branch type (`acct.reciprocal-accounts`, e.g. BRANCH), or sits under one. Every other unit keeps the head office's books. | TOR 1.6, 2.1.6 |
| Inter-branch entries | One journal posts both sides, from the head office to a branch or back:<br>• **head office's books:** "due from branches" (kept per branch as subledger BRANCH) against the head office's account;<br>• **branch's books:** the branch's account against "due to head office".<br>The units must be on the right sides, and the reciprocal accounts cannot be used as the other account. | TOR 1.6, 6.9 |
| Reciprocal reconciliation | Per branch, as of a date: the head office's balance due from the branch against the branch's balance due to the head office, and the difference. It lists the entries without a counterpart (head office only, branch only, or the sides differ), e.g. items in transit. | TOR 6.8 |
| Consolidated trial balance | Per account, as of a date: the head office's books, each branch, the elimination of the reciprocal accounts and the consolidated balance. Any reciprocal difference is shown, not hidden. | TOR 6.9 |
| UI | A **Branches and consolidation** tab on **Ledgers**, with both reports, Print and **Inter-branch entry**. | MP §21 |
| Demo portal | • Reciprocal accounts 1-20 and 2-20.<br>• A ₱50,000 fund from the head office to NCR-01.<br>• ₱2,000 of supplies the branch has not yet booked. | — |

**Permissions:** `acct:interbranch:post` for the accountant and the chief accountant; the reports need `acct:report:read`.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–25 | 177 | pass |
| **InterBranchIT** (new), FY 2188:<br>• a fund of 10,000 posts four lines on the right units, with the branch on the head office's side; a remittance of 2,500 posts back;<br>• a head-office unit inside a branch, a branch unit outside one, a reciprocal account as the other account, and a user without the right are all refused;<br>• a one-sided 300 makes the reconciliation show 7,800 against 7,500 with that entry, where the day before it agreed;<br>• consolidation keeps the head office's and the branch's cash, takes both reciprocal accounts to zero, and shows the 300 difference. | 1 | pass |
| **Total** | **321** | **pass** |

Frontend: typecheck and 54 tests pass. The API contract covers 376 spec paths.

E2E: 23 tests, all passing. New: Carla sees NCR-01 with ₱52,000 against ₱50,000 and the head-office-only entry, and the ₱2,000 difference in the consolidated trial balance.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Reciprocal accounts | One pair, kept per branch through the subledger | CL-091 (a) |
| Approval | Posted at once by holders of `acct:interbranch:post`, audited | CL-091 (b) |
| Consolidation | Trial balance per fund or all funds | CL-091 (c) |

## 4. Migrations

`V5_5__inter_branch.sql`: the permission `acct:interbranch:post` and the setting `acct.reciprocal-accounts`. Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Foreign currency: exchange rates with approval, foreign-currency entries and revaluation (TOR 1.14, 2.1.14, 10.1.13).
2. Cost allocation by user-defined criteria, standard ratio or variable figures (TOR 1.15, 2.1.15).
3. A reconciliation pass over the register.
