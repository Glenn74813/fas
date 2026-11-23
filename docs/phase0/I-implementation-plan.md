# I. Implementation Plan

Measured from the **Notice to Proceed (NTP)**. Customization delivered by end of month 6, production in month 8 (TOR 29.4), UAT and train-the-trainer in months 7–8 (TOR 29.5), nationwide rollout in months 9–20 (TOR 29.6). Months below are NTP-relative; the master prompt's own phases overlap (e.g., "Months 2–3"), so the overlaps are kept.

## 1. Phase map

| Phase | Months | Scope (module tiers from E) | Exit gate (MP §26 package plus) |
|---|---|---|---|
| **0 — Initial response** | pre-NTP / M1 wk 1–2 | This package · TOR reconciliation of the register · clarification workshop | Approved architecture; register reconciled to TOR; blocking clarifications answered or dated |
| **1 — Foundation** | M1–M2 | T0 platform: repo, CI/CD, environments, Flyway baseline, error model, OpenAPI, Testcontainers on SQL Server · T1: audit, identity (Entra OIDC, RBAC, scoped grants, SoD engine), organization (effective-dated), systemconfiguration (versioned config, numbering, currency/rates, calendar) · T2: workflow engine + notifications (in-app, email adapter; SMS simulator), attachments, import framework, integration/outbox skeleton · UI shell, design system, login, My Tasks, admin screens | Demonstrate: Entra login with MFA; role grant through approval; SoD rejection; config change with maker-checker and effective date; generic document through 5-level workflow with delegation; import with errors and preview; audit trail of all of the above. Security review #1. |
| **2 — Core accounting** | M2–M3 | T3: COA (versions, segments, rules), fiscal years and ≥15 periods, journal engine (manual/import/recurring/system), posting service, reversals, auto-reversal, GL balances, period soft/hard close and reopen, TB (pre/post-close), GL/GJ reports, FS framework (line mappings) and first statements · T4: budget ledger with hard/soft control, fund availability, bank accounts and fund mapping, supplier master | All 7 posting invariants (G §1) demonstrated with tests; golden-dataset TB reviewed by PCSO Accounting; closed-period rejection; duplicate import cannot post twice. |
| **3 — Financial operations** | M3–M4 | T5: collections (OP, receipts, cashier), deposits, fund transfers · checks (signatories, statuses, hard stop, auto JEs, batch print) · bank statement import and reconciliation · AP (RFP, petty cash, invoices, DV per fund, tax computation, certificates, aging, prepaid/accrual) · AR/agents (imports, remittance recon, aging, dunning, write-offs, cash advances) · revenue allocation · FS expansion, fund utilization statements (once formats arrive) | End-to-end: sale import → allocation → agent receivable → remittance → deposit → bank recon; AP invoice → DV → check (2 signatures) → Positive Pay simulator → bank recon. Subledger = control reconciliations pass. |
| **4 — Procurement, inventory, property** | M4–M5 | T6: PPMP/APP, PR (5-level), canvass, PO, call-offs, delivery monitoring · receiving, IAR, inventory (multi-warehouse, FIFO/WAC, RIS, stock card, RPCI, RSMI, PBC, reorder alerts) · PPE and semi-expendable (register, depreciation, impairment, transfers, disposal, PAR/ICS/PTR/IIRUP/RPCPPE/SEPC/SPLC/RegSPI/RPCSP) · AP 3-way match goes live · barcode labels via print agent | PR → PO → delivery → IAR → inventory/asset → AP invoice → DV, with budget stages reconciling; inventory valuation = GL; depreciation run posts correctly. |
| **5 — Billing, integrations, completion** | M5–M6 | T7: billing, e-invoice/e-receipt, numbering continuity report, payment abstraction and gateway sandbox · BIR EIS adapter (real only if specs and sandbox are available; otherwise simulator) · digital signatures · SMS provider · HRIS/CSIS adapters · T8: complete report set, consolidation, records retention/archive, backup/restore drill · data migration rehearsal #1 and #2 · performance tests · **independent VAPT on the release candidate** | **Functional completion (end of M6).** All MAND rows at `VERIFIED` or holding an approved exception; migration rehearsal reconciles; VAPT critical/high findings fixed or formally accepted. |
| **6 — UAT & train-the-trainer** | M7–M8 (TOR 29.5) | UAT execution and defect fixing · train-the-trainer for all rollout team members and alternates · manuals · migration rehearsal #3 (dress rehearsal) · deployment readiness review | UAT sign-off; go/no-go criteria met |
| **7 — Production** | M8 (TOR 29.4) | Production deploy · cutover migration · hypercare | Production go-live; acceptance per CL-053 |
| **8 — Nationwide rollout** | M9–M20 (TOR 29.6) | Head Office + satellite offices (M9), then departments and branches in two-week slots: 1 week onsite training + 1 week onsite parallel run (TOR 29.3) · parallel-run reconciliation per site | Site sign-off per slot; final rollout report |

## 2. Feasibility assessment (flagged, not concealed)

The master prompt requires these conflicts to be raised in writing. Our assessment:

| # | Concern | Why | Mitigation proposed |
|---|---|---|---|
| F1 | **Six months of customization for ~20 functional areas, ~100+ reports/forms and 10+ integrations is very aggressive** | Every subledger depends on the posting engine and workflow (critical path in E). Reports alone are a large body of work (each needs a spec, golden data and sign-off). | (a) Parallel module teams from M2, once the posting API contract is frozen. (b) Report factory: one engine, data-driven definitions, a dedicated report team from M2. (c) **Release plan option B (needs PCSO agreement):** R1 at month 8 = finance core (GL, cash, checks, bank recon, AP, AR, revenue allocation, budget, procurement, inventory, PPE, billing); R2 = BIR EIS live mode, Positive Pay live mode, CSIS, payment gateways, ad-hoc report builder, if their external dependencies are not ready by M5. |
| F2 | **External integrations depend on third parties** (BIR, banks, lottery vendors, HRIS, CSIS) | Specs and test environments aren't under the supplier's control | Request all specs at NTP (CL-023, 031–034, 047). Build simulators. Each integration gets a "spec received by" date, and a slip moves it to R2 or a documented exception rather than silently delaying go-live. |
| F3 | ~~Nationwide training inside month 8~~ **Resolved by TOR 29.6**: rollout runs months 9–20. New concern: **a 12-month rollout of ~4 sites per two-week slot needs a sustained field team, and it overlaps the warranty start** (CL-053). Production support and bug fixing run in parallel with rollout. | Dedicated rollout teams (two crews per slot, PROP), trained regional trainers from the M7–M8 train-the-trainer sessions, per-slot readiness checklist, and a release freeze window during each parallel-run week. |
| F4 | **Data migration** scope unknown | Legacy sources, history depth and data quality are unknown | Migration discovery in M1–M2 (CL-046). Three rehearsals. Cutover at period start. Minimum migration = opening balances + open items + masters; history kept in the legacy archive if PCSO agrees. |
| F5 | **Clarification turnaround** | ~45 open questions, many blocking | Weekly clarification board with PCSO decision owners. Unanswered blocking items past their date are escalated to the Project Steering Committee. |
| F6 | **VAPT on the final candidate before production** | Needs an independent assessor slot and fix time | Book the assessor at NTP; VAPT in M6, retest in M7. |

## 3. Workstreams and team (PROP; illustrative, to be sized in the proposal)

Architecture & platform · Core accounting · Treasury (cash/checks/recon) · AP/AR/revenue · Budget & procurement · Inventory & PPE · Billing & integrations · Reporting · Frontend/design system · QA & test automation · Security · Data migration · Training & documentation · PMO. Each module team owns its module end to end: DB, domain, API, UI, permissions, audit, tests.

## 4. Cadence and governance

- Two-week iterations with a demo to PCSO process owners at the end of each.
- Phase gates as in MP §26, signed by the PCSO Project Manager. A phase is not complete on mocks or placeholders.
- The register (B) is updated every iteration, and a status report is generated from it.
- Change control: any change to a MAND requirement or a mandatory technology needs PCSO's formal approval.

## 5. Rollout schedule (TOR 29.2–29.6)

Each two-week slot is **1 week onsite training followed by 1 week onsite parallel run** (TOR 29.3). Production goes live in month 8 (29.4). UAT and train-the-trainer for rollout team members and alternates take place in months 7–8 (29.5).

The TOR table lists 83 sites. Which sites belong to which slot is **inferred from the table layout**: each slot label sits beside roughly four sites. PCSO must confirm this grouping (CL-045).

| Month (NTP-relative) | Weeks | Sites (TOR 29.6 numbering) |
|---|---|---|
| 9 | — | 1 Head Office and Satellite Offices |
| 10 | 1–2 | 2 Visayas Department · 3 Cebu · 4 Mindanao Department · 5 Davao del Sur |
| 10 | 3–4 | 6 Leyte · 7 Bukidnon · 8 Cagayan · 9 Oriental Mindoro |
| 11 | 1–2 | 10 Agusan del Norte · 11 Nueva Ecija · 12 Occidental Mindoro · 13 Negros Oriental |
| 11 | 3–4 | 14 Apayao · 15 Western Samar · 16 South Cotabato · 17 Isabela |
| 12 | 1–2 | 18 Iloilo · 19 Negros Occidental · 20 Zamboanga del Sur · 21 Palawan |
| 12 | 3–4 | 22 Bohol · 23 Bulacan · 24 Pampanga · 25 Bataan |
| 13 | 1–2 | 26 La Union · 27 Cavite · 28 Rizal · 29 Tarlac |
| 13 | 3–4 | 30 Laguna · 31 Misamis Oriental · 32 Quezon · 33 Batangas |
| 14 | 1–2 | 34 Benguet · 35 Pangasinan · 36 Albay · 37 Camarines Sur |
| 14 | 3–4 | 38 Southern Leyte · 39 Zambales · 40 Marinduque · 41 Camarines Norte |
| 15 | 1–2 | 42 Ilocos Norte · 43 Sultan Kudarat · 44 Catanduanes · 45 North Cotabato |
| 15 | 3–4 | 46 Surigao del Sur · 47 Nueva Vizcaya · 48 Sorsogon · 49 Misamis Occidental |
| 16 | 1–2 | 50 Zamboanga del Norte · 51 Lanao del Norte · 52 Aklan · 53 Antique |
| 16 | 3–4 | 54 Capiz · 55 Kalinga · 56 Quirino · 57 Siquijor |
| 17 | 1–2 | 58 Eastern Samar · 59 Davao de Oro · 60 Davao Oriental · 61 Northern Samar |
| 17 | 3–4 | 62 Ilocos Sur · 63 Masbate · 64 Guimaras · 65 Agusan del Sur |
| 18 | 1–2 | 66 Surigao del Norte · 67 Biliran · 68 Mountain Province · 69 Zamboanga Sibugay |
| 18 | 3–4 | 70 Ifugao · 71 Aurora · 72 Abra · 73 Romblon |
| 19 | 1–2 | 74 Dinagat Islands · 75 Davao del Norte · 76 Sarangani · 77 [New Branch] |
| 19 | 3–4 | 78–81 [New Branch] |
| 20 | 1–2 | 82–83 [New Branch] |

Open points (CL-045, CL-053):
- **NCL and STBR Departments** are training locations in 29.2 but don't appear in the 29.6 list. Are they covered by "Head Office" in month 9?
- Who identifies the seven **[New Branch]** sites, and when?
- **Acceptance and warranty start:** a single acceptance at month 8, or phased by rollout?
- Branches go live one slot at a time. Until a branch's slot, its transactions stay in the legacy process. **Head Office consolidation must handle a mixed estate for up to a year.** Options are (a) branch transactions keyed centrally until rollout, or (b) a legacy-feed import per branch. To be decided with PCSO Accounting (PROP: option b through the standard import pipeline).

Parallel-run reconciliation: each parallel-run week runs a daily comparison of legacy vs FAS for collections, deposits, disbursements, allocations and the branch trial balance. Discrepancies are logged and explained before the site is signed off.

## 6. Phase 1 detailed plan (first 8 weeks after approval)

| Wk | Deliverable |
|---|---|
| 1 | TOR reconciliation of the register; clarification workshop; repo, coding standards, CI skeleton; dev environment with SQL Server container |
| 2 | Flyway baseline; error model (RFC 9457); OpenAPI pipeline; audit module; Entra login on a test app registration |
| 3 | RBAC (roles, permissions, scoped grants), SoD engine, `/me` endpoint; UI shell + design system |
| 4 | Organization (effective-dated hierarchy); systemconfiguration (config versions with maker-checker); numbering service |
| 5 | Workflow engine (definitions, versions, routing, tasks, delegation) |
| 6 | Workflow SLA/escalation; notifications (in-app, email adapter); attachments with AV hook |
| 7 | Import framework end to end (template → reconcile) on a non-financial sample type; outbox + integration skeleton + first simulator |
| 8 | Hardening, security review #1, phase-gate package, demo |
