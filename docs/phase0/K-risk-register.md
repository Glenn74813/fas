# K. Risk Register

Likelihood (L) and Impact (I): H/M/L. Owners are roles; named owners are assigned at kickoff.

## Schedule

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-S01 | Six-month customization cannot cover all MAND scope at production quality | H | H | Critical-path-first plan (E §3); parallel teams; report factory; agreed R1/R2 split as fallback (I §2 F1); weekly burn-up from the register | Supplier PM + PCSO PM |
| RK-S02 | Posting engine/workflow slip delays every module | M | H | Built first; API contracts frozen early; dedicated senior team; ADRs | Lead architect |
| RK-S03 | Clarifications not answered in time | H | H | Clarification board with dated, owner-assigned questions; escalation to the steering committee; documented assumptions with explicit risk acceptance | PCSO PM |
| RK-S04 | 12-month branch rollout (TOR 29.6, months 9–20, ~4 sites per 2-week slot) strains field capacity and overlaps warranty support; HO consolidates a mixed legacy/FAS estate until month 20 | H | M | Dedicated rollout crews; regional trainers from train-the-trainer; per-slot readiness checklist; legacy-feed import for not-yet-rolled-out branches (I §5); clarify acceptance and warranty start (CL-053) | Training lead + PCSO PM |
| RK-S06 | Digital signature "in all transactions" (TOR 27.5.11) adds an external dependency to every approval path | M | H | Settle the scope and provider early (CL-039); signature step behind an adapter in the workflow engine from Phase 1 | Lead architect |
| RK-S05 | UAT tester availability during the business year (e.g., year-end close) | M | M | Agree the UAT calendar at NTP; backfill testers | PCSO PM |

## Regulatory / compliance

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-R01 | Wrong accounting framework assumption (PFRS vs GAM; RCA for GOCCs) | M | H | CL-010 answered before COA/FS design freeze; COA auditor consulted | PCSO Accounting |
| RK-R02 | BIR EIS specs/onboarding unavailable or changing | H | H | Adapter + simulator; R2 fallback; track BIR issuances; never claim certification without BIR confirmation | PCSO Tax + supplier |
| RK-R03 | BIR CAS registration (PTU/ACK) not obtained before go-live | M | H | Map the required BIR deliverables in M1 (CL-024); prepare system documentation early | PCSO Tax |
| RK-R04 | Procurement workflow follows a superseded law/IRR (RA 9184 vs RA 12009) | M | H | Confirm with BAC (CL-020); forms are templates, not hard-coded | PCSO BAC |
| RK-R05 | Tax rule changes (e.g., TRAIN/CREATE/EOPT updates) mid-project | M | M | All rates effective-dated config; no code change needed | PCSO Tax |
| RK-R06 | Data Privacy Act non-compliance (claimant/agent/employee PII) | M | H | PIA in Phase 1 with the DPO; masking; access logging | DPO |
| RK-R07 | Retention rules conflict (10-year/offload vs permanent records) | M | M | Archive-not-delete; legal holds; CL-030 | PCSO Records |

## Technical

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-T01 | Master-prompt Java 17 / Spring Boot 3.x baseline conflicts with TOR 27.1.7 ("only the latest commercial versions") and may lose OSS support during the contract; risk of a non-compliance finding at evaluation or audit | H | H | Verify support dates at kickoff; commercial support or TOR-approved upgrade path (Boot 4.x on Java 17, or Java 21); quarterly patching | Lead architect |
| RK-T02 | SQL Server feature assumptions (ledger tables, temporal, Always Encrypted) not available in the licensed version/edition, or conflicting with Hibernate | M | M | Phase 1 spike per feature; fallback designs (hash-chain audit, trigger-based immutability) documented | DBA lead |
| RK-T03 | Report volume and accuracy (100+ formats) | H | H | Report factory; golden datasets; early format sign-off | Reporting lead |
| RK-T04 | Lock contention on hot balance rows/number series at peak (draw-day imports) | M | M | Load test with PCSO volumes; set-based posting for batches; per-series locks | Lead architect |
| RK-T05 | Browser printing of government forms renders inconsistently | M | M | Server-generated PDF for all official forms | Frontend lead |
| RK-T06 | Label printer/RFID integration from the browser | M | L | Local print agent; certified device list (CL-035) | Supplier |
| RK-T08 | SQL Server 2025 on Linux aborts intermittently at startup (`AppLoader: Failed to load LSA 0xc0070102`) on kernels Microsoft doesn't support; seen on the dev host (Linux 7.0) | M | H | Production and staging on a Microsoft-supported OS/kernel for the chosen SQL Server version (CL-005, CL-007); test containers retry startup | Infrastructure lead |
| RK-T07 | Integration partner test environments unstable | M | M | Simulators; contract tests; recorded fixtures | Integration lead |

## Integration / data

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-I01 | Lottery sales/remittance/ONCOLL formats undefined or inconsistent across systems | H | H | Early sample files; strict control totals; exception queue | PCSO Gaming |
| RK-I02 | Banks can't provide Positive Pay/statement interfaces in time | M | H | Bank-by-bank onboarding plan; file-based fallback; R2 for Positive Pay live | PCSO Treasury |
| RK-D01 | Legacy data quality poor; opening balances don't reconcile | H | H | Discovery in M1–M2; three rehearsals; reconciliation sign-off per ledger; cutover at a period boundary | PCSO data owners |
| RK-D02 | Use of real personal/financial data in non-prod | M | H | Synthetic data by default; authorized masked extracts only | Security lead |

## Security

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-SEC01 | Broken access control across branches/funds | M | H | Scope-filtered queries; automated cross-scope tests on every endpoint | Security lead |
| RK-SEC02 | Insider fraud via master-data change (supplier bank account) then payment | M | H | SOD-07; change alerts; approval of master changes; payment hold window | PCSO Internal Audit |
| RK-SEC03 | Critical VAPT findings late in the schedule | M | H | Continuous SAST/DAST; early pen-test of foundation in M3 (PROP) | Security lead |
| RK-SEC04 | Supply-chain vulnerability in dependencies | M | M | SCA gating, SBOM, pinned versions, update cadence | DevOps |

## Licensing / commercial

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-L01 | "Unlimited perpetual" claim conflicts with per-core SQL Server, OS, cloud, SMS and gateway costs. The ABC of PHP 180M (narrative VIII) is "inclusive of all applicable ... licenses", so those costs may fall within the fixed price (CL-005) | H | H | Separate cost schedule (MP §24); legal review of wording (CL-044) | Supplier commercial + PCSO Legal |
| RK-L02 | Copyleft/commercial component inadvertently included | M | M | Licence allow-list in CI (no AGPL/commercial without approval) | DevOps |
| RK-L03 | SMS recurring costs unfunded after go-live | M | M | Document in the contract (CL-041) | PCSO Procurement |
| RK-L04 | Contract inconsistencies: 4-year vs 3-year warranty (TOR 3.4 vs 30.1); perpetual vs subscription wording (27.1.2 vs 27.1.8); "no cost" compliance updates (26.8.2, 30.4) with no end date | M | M | Raise in a pre-bid/contract clarification (CL-044, CL-049) | Supplier commercial + PCSO Legal |

## Service levels (TOR 30)

| ID | Risk | L | I | Mitigation | Owner |
|---|---|---|---|---|---|
| RK-SL01 | 99.5% uptime guarantee (30.3) missed because of infrastructure outside the supplier's control (hosting, network, Entra ID, SQL licences) | M | H | Agree the measurement method and exclusions (CL-038); HA design (C §10); monitoring with SLA reporting | Supplier ops |
| RK-SL02 | Critical-severity resolution within 4–8 h (30.5) across 80+ sites during rollout | M | H | 24/7 helpdesk staffing plan; runbooks; feature flags and rollback (expand/contract migrations); RCA within 5 working days (30.8) | Supplier support lead |
