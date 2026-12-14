# Plan: branch-scoped access (head office sees all, each branch sees its own)

Written 2026-12-13. Status: **Inc 162 (core) built 2026-12-13; its database tests not yet run; 163–168 not started.**
Increments 162–168 reserved in `tor-1-gap-closure.md`. V17_2 (permission scope kinds) is used by 162; columns that
are missing on some tables are added by the module increment that needs them (V17_3 onward).

## 1. Why

The flow PCSO expects: **head office** works in the portal with its own transactions and reports, and also sees every
branch's figures and the consolidated statements. **Each branch** (75 named branches + 7 new-branch slots, satellite
offices; TOR 29.6) signs in to the same portal and sees and records only its own transactions and reports. Branch
figures reach head office at once, since everyone uses one database.

TOR basis:

| TOR | Says | Today |
|---|---|---|
| 1.6, 2.1.6, 10.1.5 | Process transactions of multiple branches with proper identification | Built: records carry their office |
| 1.2, 6.6, 19.3, 19.6, 20.1, 20.3, 22.9.2, 25.1.8 | Reports by branch / region / area | Built: office filter on reports |
| 6.8, 6.9, 10.1.15 | Head office ↔ branch reciprocal reconciliation, offsetting at consolidation, HO/branch fund transfers | Built: Ledgers › Branches and consolidation |
| 27.2.10, 27.1.6, 27.5.3 | RBAC and **least privilege** | **Gap:** a branch-limited user is locked out instead of seeing only their branch |
| 11.9 | Confidential data restricted | **Gap** for cross-branch data |
| 29.2, 29.6 | Rollout to head office, satellites and branches | Needs branch users to work |

Our own design already promises this: `docs/phase0/F-security-model.md` §1 rule 3 (grants scoped to org units and
funds), line 17 ("Lists are filtered by scope in SQL, so a branch user never receives another branch's rows (tests
`SEC-XBRANCH-*`)"), Cashier "per counter/branch", and the IDOR row ("scope check on every load; list queries
scope-filtered"). None of the `SEC-XBRANCH-*` tests exist. The register rows above marked Built/Covered are right for
tagging and consolidation but overstate access control; correct them when this lands.

## 2. Where the code stands

- `iam.role_grant` already holds `org_unit_id`, `include_descendants`, `fund_code` (`RoleGrant.java`), and
  `AccessControlService.covers` checks them against an `AccessGuard.Scope(orgUnitId, fundCode)`.
- But almost every check calls `access.require(permission)` = `Scope.ANY`, which **only unscoped grants satisfy**.
  About 1,060 checks across 26 modules; only ~6 pass an office (`JournalService`, `WorkflowEngine`,
  `WorkflowNotifier`). About 590 GET endpoints; lists and reports return every office's rows.
- Most transaction tables already carry the office (`org_unit_id`: receipts, DVs, payment requests, invoices, bills,
  bank accounts, budget lines, assets, PRs/POs, RIS, journal lines, workflow instances; `ar.agent.branch_unit_id`).
  Some get it through a parent: journal header → its lines; deposit → bank account; check → DV / bank account;
  cashier session → cashier's office. A few may have none (to list in Inc 162).
- Workflow routing and notifications already use the org scope, so approvers per branch work once grants are scoped.

## 3. Design

**One portal, one database, scope per user.** No separate branch portals or data sync; TOR 27.5 asks for one
browser-based system and the consolidation reports already read one ledger.

1. **Who sees what.**
   - Head office staff: grant with no office (as today), or at the root unit with descendants → everything, plus
     consolidation, inter-branch and configuration screens.
   - Region/area staff: grant at the region with descendants → its branches.
   - Branch staff: grant at their branch (with descendants for its satellite offices) → only that branch.
   - Funds work the same way (a grant may be limited to a fund).
2. **Two kinds of permission**, marked in the permission catalogue:
   - *System-wide* (configuration, chart of accounts, users and grants, period close of the whole entity,
     consolidation, inter-branch eliminations, imports of national feeds): keep `Scope.ANY` → head office only.
   - *Office data* (everything else): new `AccessGuard.unitsFor(permission)` returns `ALL` or the set of office ids the
     user holds it for today (grant units expanded through the org tree as of today, cached per request).
     - Screen/list entry: `requireAny(permission)` = held for at least one office.
     - Loading or acting on one record: `require(permission, Scope.of(record.orgUnit, record.fund))`; outside the scope
       answers **404** (not 403), so ids of other branches cannot be probed.
     - Creating: the chosen office must be in scope; the office picker only offers those.
3. **Lists and reports are filtered in SQL**: a shared helper adds `org_unit_id IN (:units)` (or the parent join) to
   every list, search, export, drilldown and report query when the scope is not `ALL`. Report `orgUnitId` defaults to
   the user's branch; one outside scope is refused. Exports, printed reports, header search and notifications obey the
   same filter.
4. **Shared master data** (chart of accounts, suppliers, games, banks, settings, templates): every office reads; only
   head office maintains (system-wide permissions). Branch-owned masters (customers with an office, agents by branch,
   petty cash funds, warehouses, assets) are filtered like transactions.
5. **Frontend.** The session returns the user's offices and whether they are head office. The header shows the
   branch name ("Cebu Branch"); office pickers and report filters list only the user's offices; head-office-only menu
   entries hide by permission as today. No separate branch app.
6. **Audit.** Denials outside scope are already audited by `AccessControlService`; keep that for the new 404s.

## 4. Increments

Inc 162 comes first; 163–166 can then run in parallel (separate modules, own Maven profiles); 167–168 last.

| Inc | Scope | Done when |
|---|---|---|
| 162 | **Built.** Core: permission scope kinds SYSTEM / SHARED / OFFICE (V17_2), `scopeOf` / `requireAny` / `requireRecord`, `DataScope`, `OfficeFilter` (SQL), org-tree reach; `UnscopedChecksRatchetTest` with a per-module baseline instead of an ArchUnit rule (ArchUnit cannot see which permission a call checks) | DataScopeTest, OrgHierarchyTest, ratchet pass; BranchScopeIT written, to run |
| 163 | **Built 2026-12-14.** Accounting, financial reporting, budget: journals (by lines), ledgers, trial balances, statements, cost allocation, budget lines; consolidation/inter-branch stay head office | `SEC-XBRANCH-ACCT-*`, `-RPT-*`, `-BUD-*` ITs |
| 164 | **Built 2026-12-14.** Cash, checks, bank reconciliation: receipts, cashier sessions, deposits, petty cash, checks, bank accounts, recon | `SEC-XBRANCH-CASH-*`, `-CHK-*`, `-BREC-*` ITs |
| 165 | **Built 2026-12-14.** AP, AR, billing, revenue allocation, suppliers (read): RFP, invoices, DVs, agents, write-offs, bills, sales by branch | `SEC-XBRANCH-AP-*`, `-AR-*`, `-BILL-*`, `-REV-*` ITs |
| 166 | **Built 2026-12-14.** Procurement, inventory, fixed assets, documents, workflow inbox, notifications, header search, imports | `SEC-XBRANCH-PROC-*`, `-INV-*`, `-FA-*`, `-WF-*` ITs |
| 167 | **Built 2026-12-14.** Frontend (branch name in header, scoped pickers and default filters, 404 page for out-of-scope links) + demo users: e.g. "Cebu Branch Cashier", "Cebu Branch Accountant", "Davao Branch Cashier", "NCR Region Head", alongside head-office users; demo transactions in each branch; help entries | vitest per changed screen; Playwright `branch-scope.spec.ts` (Cebu user cannot see Davao, head office sees both and the consolidated TB) |
| 168 | Full regression, records (`progress.py`, `inventory.py`), correct register rows for 1.6/2.1.6/10.1.5/11.9/27.1.6/27.2.10/27.5.3, update `F-security-model.md` test ids | Every IT and unit test, `DemoDataIT`, `tsc`, `vitest`, `npm run build` pass |

**Test pattern for every `SEC-XBRANCH-*` IT:** two branches A and B, users scoped to each, one head-office user.
- A's user lists, searches, exports and reports only A's rows.
- Opening or acting on B's record by id returns 404 and is audited.
- Creating for B is refused.
- The head-office user sees A + B, and the consolidated figures equal A + B + head office less eliminations.

## 5. Risks and decisions

- **Size:** ~1,060 checks and ~590 GET endpoints. The ArchUnit rule in 162 makes the remaining work visible and stops
  new unscoped checks.
- **Performance:** unit sets are resolved once per request; large region scopes use a join to the org-tree view
  instead of a long `IN` list.
- **Existing demo and production grants** are unscoped, so behaviour for current users does not change until
  branch-scoped grants are issued.
- **Decision for the user (not required by the TOR):** should a branch also *submit* its month-end reports to head
  office (a "submitted / accepted" step per period), or is the live, consolidated view enough? Default in this plan:
  live view only. A submission step can be added later as its own increment.
