# Increment 28: Cost allocation

**Date:** 2026-10-26 · **Scope:** cost allocation by user-defined criteria, standard ratio or variable figures (TOR 1.15, 2.1.15).

**Status:** built and tested on SQL Server 2025 (§2). Also in this increment: compact input fields across the UI.

The open points are in CL-093, which answers part of CL-018. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Allocation rules | A rule names a **cost pool** (an account at an office, in a fund) and its **targets** (offices and the accounts they are charged to), with one of three bases:<br>• **standard ratio:** fixed shares in percent, adding up to exactly 100;<br>• **variable figures:** a figure per target entered for each run (the rule says what it is, e.g. headcount);<br>• **user-defined criterion:** each target's balance of a criterion account over the period (e.g. its salaries).<br>A rule is approved by someone other than its proposer (workflow **ACCT_ALLOC_RULE**). It is changed by proposing a replacement with the same code, which supersedes it on approval. A target cannot be the pool itself or repeat another. | TOR 1.15, 2.1.15 |
| Allocation runs | A run allocates the pool's net debit for a period:<br>• *Preview* shows each target's basis, share and amount;<br>• shares are rounded to centavos, with the difference on the largest share;<br>• the run is approved by someone else (**ACCT_ALLOC_RUN**) and then posts one journal crediting the pool and debiting the targets;<br>• a rule allocates a period once (overlapping runs are refused);<br>• approval is refused if the pool changed after the run was prepared, and the run is then rejected and prepared again. | TOR 1.15, 2.1.15 |
| Audit | Proposals, replacements, approvals, rejections, submissions and postings are in the audit trail. | MP §9 |
| UI | **Cost allocation** in the Accounting menu, with two tabs:<br>• **Rules:** list, *View*, *New rule* and *Replace*. The editor shows the shares' total and whether it is 100%.<br>• **Allocation runs:** list, *View*, and *New allocation run* with figures per office for variable rules, *Preview* and *Submit for approval*.<br>Rules and runs appear in **Approvals**. | MP §21 |
| UI (all pages) | Input boxes are compact (about two inches) in filter bars and side-by-side forms instead of each filling a whole row. They still fill a column in stacked forms, and they fit their table cell in line editors, so the journal editor's lines fit the dialog. | MP §21 |
| Demo portal | Offices HO-FIN and HO-OPS under HO. ₱120,000 of rent this month in the pool 5-30, shared 60/40 by the approved rule **RENT** into 5-31. An IT-services rule **IT-SVC** by headcount waits for Carla's approval. | — |

**Permissions:**
- `acct:alloc:read`: accountant, chief accountant, controller and auditor;
- `acct:alloc:manage`: accountant;
- `acct:alloc:approve`: chief accountant.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–27 | 179 | pass |
| **CostAllocationIT** (new), FY 2186:<br>• shares of 99% and an AP clerk are refused, a target that is the pool is refused, and the proposer cannot approve;<br>• ₱10,000 of rent at 50/30/20 posts 5,000/3,000/2,000 and empties the pool; an overlapping period is refused, and March has nothing left;<br>• ₱100 over three equal headcounts gives 33.34/33.33/33.33, and the wrong number of figures is refused;<br>• ₱1,000 of administration by salaries of 6,000/3,000/1,000 gives 600/300/100. After ₱50 more is posted, approval is refused; the run is rejected, prepared again for ₱1,050 and posted;<br>• a replacement supersedes the rule and keeps its runs. | 1 | pass |
| **Total** | **323** | **pass** |

Frontend: typecheck and 60 tests pass, including the ratio total (exact to 1/10,000 of a percent) and the basis wording. The API contract covers 389 spec paths.

E2E: 26 tests, all passing. New: Ben previews the RENT run (₱72,000 to HO-FIN and ₱48,000 to HO-OPS) and submits it for approval. Three existing tests now pick the office "HO" exactly, because the demo has offices whose codes start with HO.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Pools, bases and targets | Maintained by PCSO, nothing seeded | CL-093 (a) |
| Pool | One account at one office in one fund, net debit for the period | CL-093 (b) |
| Rounding | Centavos, the difference to the largest share | CL-093 (c) |
| Control | One run per rule and period; approval by someone else; refused if the pool changed | CL-093 (d) |
| Scheduling | Prepared by hand, not automatically at period end | CL-093 (e) |

## 4. Migrations

`V5_7__cost_allocation.sql` adds:
- `acct.allocation_rule`, with one approved and one pending version per code;
- `acct.allocation_target`;
- `acct.allocation_run`, with one waiting or posted run per rule and period;
- `acct.allocation_run_line`;
- the three `acct:alloc:*` permissions;
- the workflows ACCT_ALLOC_RULE and ACCT_ALLOC_RUN.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. A reconciliation pass over the register: rows still `NOT_STARTED` or `DESIGNED` that the code already covers, and the rows that remain.
2. Foreign currency on subledger documents, if PCSO confirms they occur (CL-092 (e)).
