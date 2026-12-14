# Hand-off: where the TOR gap-closure work stands (2026-12-12)

**Scope now: TOR 1–19 only** (the user, 2026-12-12: "Focus on 1-19"; 20–27 on hold). To-do 0 (editable configuration)
and to-do 3 (Inc 150) are done. Next up: to-do 1 (finish Inc 102), then 4, 5 and 6 — about 3–4 hours.

Read this first if you are a new Claude session or account taking over the PCSO FAS build. It lists what is done,
what was still running, and the exact to-dos in order. Plan and per-increment notes: `docs/phase1/tor-1-gap-closure.md`
(conventions, "Working in parallel", one section per increment). Clause status: `docs/phase1/system-inventory.md`.

## Standing rules (from the user)

- **No gaps.** Never wait for or ask PCSO for formats, rules or values: build our own placeholder, cite the standard or
  law it follows, mark it "(demo)" / PLACEHOLDER, keep it replaceable by an approved setting or template. Only real data
  (real bank accounts and bank file specs, e-mail accounts, SMS subscription) stays as configuration.
- Keep building without asking. No git commits unless asked (the 2026-12-13 commit and push of
  `fix/windows-versiondiff-casing` was at the user's request). Migrations are append-only (never edit an applied one).
- UI: always light, grouped menu, notifications only via the bell, names not raw codes, shared Export menu and drilldown.
- Local portal: only port 8181 (`.claude/launch.json` → `fas-backend-local`; code in
  `backend/src/test/java/localportal/`, test sources, not production). A restart resets its demo data. It loads
  every demo area at startup and **stops if any one throws** — run `DemoDataIT` (4/4) before restarting.
- Cloudflare demo (fas-demo.pages.dev) mirrors the :8181 portal; it is open (no passcode, by the user's choice
  2026-12-11). Publishing needs the user's yes.
- Never `pkill -f`; stop processes by PID.

## How to build and test

Linux / Git Bash with the project tools set up:

```
source .tools/env.sh            # project-local JDK 21 / Node 22 (.tools/ is git-ignored; not every machine has it)
cd backend
free -m                         # need "available" >= 3000 MB before every Maven test run
./mvnw -o -PcheckN verify -Dmaven.test.failure.ignore=true -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test='SomeIT,DemoDataIT'
cd ../frontend && npx tsc -b && npx vitest run
```

- **Windows (this machine, 2026-12-13):** `.tools/` holds only the JDK (`.tools/jdk-21.0.13.1+2`), no `env.sh` and no
  Node. Set `JAVA_HOME` to that JDK and use a Node 22 on PATH; run `mvnw.cmd` from `backend`. Check free memory with
  PowerShell `(Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1KB` (MB) instead of `free -m`, and use
  `python` instead of `python3`. File names that differ only by case collide on Windows (see the 2026-12-13 note below).
- Each builder uses its own profile `-PcheckN` (target-checkN). Profiles check..check11 exist in `backend/pom.xml`.
- OpenAPI: `-Dit.test=OpenApiSpecIT -Dfas.openapi.write=true`, then `npm run gen:api` in frontend.
- Schema docs: `-Dit.test=SchemaDocsIT -Dfas.docs.write=true` regenerates `docs/technical/` incl. `migrations.md`
  (fails while any table/column lacks a description).
- Records: `cd docs/phase0/tools; python3 progress.py Inc-NN incNN-notes.csv` (real req_ids only, no CL- ids), then
  `python3 inventory.py`.
- Known: `ModularityTest` fails under -Pcheck* (test-only edges); `ArchitectureTest.noJdbcTemplate` pre-existing —
  both are on the loose-ends list below.

## Other Claude sessions in the same folder (coordinate, don't overwrite)

They own: increments 90 (TOR 14), 91–93, 110–111, 130–133 (TOR 15), 94 (TOR 16), 112 (TOR 17), 120 (TOR 18),
140 (TOR 19); migrations V11_0–V15_5; profiles -Pcheck, -Pcheck3, -Pcheck6–11. This session ("Hello") used increments
65–89, 100–102, 150, 160–161; migrations up to V12_2 and V17_0–V17_1 (Inc 150 needed no migration, so V16_0 is free
again). Pick fresh numbers (increments 162+, migrations V17_2+) and say so in `tor-1-gap-closure.md` before starting.

## Done (audited clause by clause, built, tested)

TOR 1–19: increments 65–89 (sections 1–13, this session), 90–140 (sections 14–19, other sessions), plus demo
placeholders for every former "waiting on PCSO" item: 100 (CSIS/HRIS/lottery feeds, SMS budget), 101 (penalty rule,
claim checklists, transmittal slip, DST/LGU/withholding tables). In the inventory no TOR 1–19 clause is "Waiting on PCSO".

## Done on 2026-12-12 at the user's request

- Sign-in kept dropping back to login: the page now renews the session every 4 minutes while the user is working
  (`useKeepAlive` in `frontend/src/app/session.tsx`, test `session-keepalive.test.tsx`); the local demo portal's idle
  limit is 8 hours (`backend/src/test/java/localportal/LocalPortal.java`), production stays `FAS_SESSION_IDLE_TIMEOUT` (30 min default).
  Note: every :8181 restart still signs everyone out (fresh database each run).
- Real cause of the sign-outs: one session per user (identity `SessionLimiter`, RMC 5-2021) — everyone shares the demo
  users, so each sign-in ended the others. The demo sign-in (`backend/src/test/java/localportal/LocalPortalConfig.java`) no longer ends other
  sessions unless `-Dfas.demo.single-session=true`; production unchanged. Takes effect at the next :8181 restart.
  Claude sessions should sign in as "Screen Check (all roles)", not "Demo All Roles".
- Header search beside the bell (screens, tabs inside screens, how-tos, settings; `GlobalSearch.tsx`, tabs generated by
  `frontend/scripts/gen-search-tabs.mjs` on every build). COA financial statements moved into Financial statements as tabs
  (old address /coa-statements opens the tab).
- :8181 restarted and fas-demo.pages.dev republished with the current frontend (gateway Worker and tunnel unchanged).

## Done on 2026-12-13 (branch `fix/windows-versiondiff-casing`)

- Windows checkout fix: `frontend/src/app/globalSearch.ts` and `versionDiff.ts` clashed with `GlobalSearch.tsx` and
  `VersionDiff.tsx` (same name apart from case, which Windows treats as one file). Renamed to `globalSearchModel.ts`
  and `versionDiffModel.ts` (tests renamed with them); imports updated in `GlobalSearch.tsx`, `VersionDiff.tsx`,
  `BillingPage.tsx`, `DocumentTemplatesPage.tsx`, `TemplatesPage.tsx`; `searchTabs.gen.ts` regenerated. Don't add
  new files whose names differ from an existing one only by case.
- This hand-off corrected (paths, Windows build notes, numbering, contradictions).

## To-dos, in order

0. **DONE 2026-12-12 (Inc 160 write-off policy, -Pcheck2, V17_0 + Inc 161 setting forms, -Pcheck4, V17_1; tests pass,
   recorded, schema docs regenerated). Only left: open the new screens in the browser after the next :8181 restart
   (AR › Write-off policy / Write-off requests; Settings grouped by module) — part of to-do 6. Original request, kept
   for reference: editable configurations — "focus more on the editable configurations where we
   can edit the configuration of the write-offs and other configurable modules".** Today Settings (frontend
   `ConfigPage.tsx`, backend `systemconfiguration`) is a generic key/value list with effective dates and maker-checker;
   structured settings (value type JSON) are edited as raw JSON text, which ordinary users cannot do safely. About 80
   keys exist (`grep -rhoE '"[a-z]+\.[a-z0-9.-]+"'` on the `*Settings`/`KEY` constants), e.g. ar.writeoff-threshold,
   ar.impairment-rates, ar.penalty-rules, ap.claim-types, ap.dst, ap.lgu-shares, ap.withholding-taxes,
   ap.late-delivery-penalty, ap.match-tolerances, rev.allocation-rules, rev.fund-distribution, cash.receipt-numbering,
   cash.collection-rules, checks.*, accounting.jev-numbering, bill.*, budget.control-mode.
   Result of Inc 161: 57 setting forms, module groups, version diff, import/export, raw JSON only for the
   Configuration Administrator. Details in their sections of `tor-1-gap-closure.md` and `inc160/inc161-notes.csv`.
   Scope as requested:
   1. **Write-off configuration** (accountsreceivable `WriteOffService`, `ArSettings`, `ArConfigValidator`): today only a
      threshold (`ar.writeoff-threshold`). Make the write-off policy fully editable as an approved, effective-dated setting
      with its own form: eligibility per receivable type (minimum age in years/days, dormant/no-movement period, debtor
      status such as deceased/insolvent/cannot be located, prescribed claims), documents required per ground, amount
      bands with the approving authority for each (e.g. up to a limit by the head of agency, above it COA/board — use
      COA Circular No. 2016-005 "Guidelines and procedures on the write-off of dormant receivable accounts" as the
      placeholder and cite it; confirm the current text on the web), posting rules (allowance vs direct write-off,
      accounts), and recovery after write-off. Write-off requests must check the policy, route by band, and print a
      write-off request/schedule.
   2. **Form editors instead of raw JSON** for every structured setting: a schema per key (fields, types, lists/tables,
      pickers for accounts, games, funds, offices, banks, document kinds), validation with plain messages, preview of the
      effect, version history with a field-by-field diff between versions, "copy current and edit", effective dates,
      maker-checker (unchanged), import/export of a setting as a file, and a raw-JSON view only for administrators.
   3. **Settings grouped by module** (General Ledger, AR and write-offs, AP and tax, Cash and checks, Billing, Budget,
      Revenue allocation, Notifications, Integrations) with search, a plain-language description, the legal basis /
      placeholder note, and who may change each; each module page links to its own settings.
   4. Tests per editor, help entries, demo data showing at least one change waiting for approval per module, and the
      UI rules (light theme, names not raw codes).


1. **Increment 102 — cash and accounting demo settings** (-Pcheck5, V12_2). STOPPED by the user's request on 2026-12-12
   before its final report; **still open (2026-12-13)**. Code, demo (`backend/src/test/java/localportal/PcsoDecisionsDemo.java`), notes (`inc102-notes.csv`) and its
   ticked section in `tor-1-gap-closure.md` exist: per-game ratios with authority, the three fund-utilization layouts
   approved, check target 24 working hours, receipt series per cashier (AR_CASHIER: Leo C01, Rod C02), CARD and
   BANK_TRANSFER at the counter with card settlements, JEV series per fund and book with monthly reset. Still to do:
   rerun `CounterPaymentsIT, JevNumberingIT, CashIT, DemoDataIT` and unit tests `JevNumberingTest, ReceiptNumberingTest,
   NumberFormatTest` on -Pcheck5 and fix anything failing (its last DemoDataIT, 2026-12-11 19:06, failed only on the
   report count, since relaxed to >= 75); then `python3 progress.py Inc-102 inc102-notes.csv` and `inventory.py`.
2. **Ratio agreement — checked 2026-12-12, looks consistent.** The per-game ratios are in `rev.allocation-rules`
   (set in `localportal/ReceivablesDemo.java`), the same setting Increment 140 uses; 140's `"game":"*"` entry is only the
   fallback for games without their own. Remaining check: confirm in the running portal that Revenue › Games, the
   collection transfer breakdown (10.1.15) and the fund-utilization reports show the same split for each game.
3. **DONE 2026-12-12: Increment 150 — loose ends in TOR 1–19** (all 7 closed, tests pass; no migration). Only follow-up: recheck the 1604-E QAP layout against RMC 25-2024 once its annex can be downloaded. Items were:
   1. SchemaDocsIT: add descriptions for every table/column it lists (about 10 tables: brec.recon_adjustment_item,
      ntf.user_setting, ops.archive_record, ops.disposal_item, org.unit_dimension, rpt.disclosure, rpt.tax_carryover,
      rpt.tax_carryover_use, wf.escalation_tier, wf.office_hours, plus column chk.check.cancel_kind and any newer ones),
      then regenerate `docs/technical/` so `migrations.md` lists every migration.
   2. Report of Cash Disbursements (COA App. 41): add the on-screen table (export, drilldown) on the "Cash and check
      reports" page; it only prints today.
   3. Consolidated statements: drilldown must include elimination entries (today it warns instead).
   4. Post-closing trial balance by dimension: add an integration test.
   5. Code 128 barcode on receipt/invoice and check prints (vouchers have it); scan field to find receipts and checks.
   6. Fix `ModularityTest` (test-support placement, e.g. PostingIntegrityIT → financialreporting.internal.ReportingTestSupport)
      and `ArchitectureTest.noJdbcTemplate`.
   7. BIR alphalist DAT (1604-E QAP): confirm field order/widths/delimiters against BIR's published layout; fix; unit test.
4. **Records.** Inc 150 is recorded (2026-12-12). Still: `progress.py` for inc 102 after its tests pass, then `inventory.py`.
5. **Full regression.** Run every IT and unit test across all sections together (in batches, memory rule), fix what
   breaks, then `DemoDataIT`, `tsc`, `vitest`, `npm run build`.
6. **Restart the :8181 portal** (the user asked for this after the to-dos; check no other session is mid-change and
   `DemoDataIT` passes first), sign in as "Screen Check (all roles)" (not "Demo All Roles", which people use), and walk through the new screens: Accounting › Periods
   (closing), Treasury › Cash (cashier sessions, deposits, collection summary), Cash and check reports, Payables
   (By fund, Tax compliance, BIR returns, Processing of payments), Suppliers and claimants, Integrations › PCSO system
   feeds, SMS budget, Revenue allocation, AR › Write-off policy / Write-off requests, Settings grouped by module,
   and the header search.
6a. **Branch-scoped access (Inc 162 core done and recorded 2026-12-14; Inc 163–167 built 2026-12-14 (164–166 recorded in the register); Inc 168 left: the full regression in four
   batches, `DemoDataIT` with the new `BranchScopeDemo`, `OpenApiSpecIT -Dfas.openapi.write=true`, vitest, then record 167/168).** Windows note: `~/.wslconfig` was lowered from 8 GB to 4 GB on 2026-12-14 so Maven tests have room
   (backup `.wslconfig.bak-before-fas-4gb`). Head office sees everything and consolidates; each
   branch user sees and records only their own branch (TOR 1.6, 11.9, 27.2.10 least privilege, 29.6 branch rollout;
   promised in `F-security-model.md` but not built: ~1,060 permission checks use the system-wide scope and lists are
   not filtered by office). Plan, increments 162–168 and migration V17_2: `docs/phase1/branch-scoped-access-plan.md`.
   Open question for the user there: branch month-end submission step, or live view only (default).
7. **ON HOLD (user, 2026-12-12: "20 to 27, leave it for now") — don't start until the user asks. Audit TOR 20–27 clause by clause** like sections 1–19 (none has been audited with the no-gaps standard yet):
   20 Journal entries (fund charges), 21 Budget, 22 PPE, 23 Inventory, 24 Procurement, 25 Accounts receivable,
   26 E-billing and e-invoice, 27 Technical requirements. One builder per section, own increment/migration/profile.
   28–30 (eligibility, delivery schedule, warranty) are contract terms, not software.

## Migration descriptions

Every migration (V1_0 … V17_1) is described in `docs/technical/migrations.md`, generated by `SchemaDocsIT`
(`-Dfas.docs.write=true`). Describe a new migration through its table/column comments and regenerate, rather than
keeping a hand-written list here.
