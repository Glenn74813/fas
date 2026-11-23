# PCSO FAS — Phase 0 Initial Response (Master Prompt §28)

**Status:** DRAFT v0.2, for PCSO review. **No application code has been written.** Phase 1 starts only after written approval.
**Prepared:** 2026-10-22 · **v0.2:** register reconciled against TOR §§1–30 · **v0.3:** TOR narrative sections I–XVI traced as well.
**Baseline:** the PCSO TOR. This is `docs/TOR.pdf` (Section VII Technical Specifications, §§1–30) plus the TOR narrative sections I–XVI from the earlier full bidding document, kept verbatim in `tools/tor-narrative-I-XVI.txt`. The master development prompt supplies the project owner's engineering requirements.

## What v0.2 changed

- **Traceability:** every TOR clause is traced in [B-tor-clause-index.csv](B-tor-clause-index.csv). That covers 553 requirement and report entries, plus 78 headings and 2 bid-eligibility clauses that are recorded as out of system scope. Each entry maps to rows in [B-requirements-register.csv](B-requirements-register.csv), which had 583 rows at v0.2 (now 593; see below). See [B-register-guide.md](B-register-guide.md).
- **Design changes driven by the TOR:**
  - The budget hard control gets an override-approval path (21.4; G §6).
  - Stale-check JEVs and AP clearing entries need approval before posting (13.3, 15.8; G §2).
  - Every upload needs approval (27.5.9).
  - E-invoice numbering must be gap-free (26.3.3.3).
  - Rollout runs months 9–20 (29.6; I §5).
- **New conflicts for PCSO:** Java 17 vs "latest commercial versions" (27.1.7, CL-004); 4-year vs 3-year warranty (3.4 vs 30.1, CL-049); perpetual vs subscription wording (CL-044); digital signature in all transactions (CL-039); acceptance timing vs a rollout running to month 20 (CL-053). See [L](L-clarification-register.md).
- **v0.3, narrative traced:** 80 narrative clauses were added to the clause index, which now has 720 rows. The register now has 593 rows:
  - 10 new `TOR-N-…` rows, e.g. implementation plan, business process assessment, project manager, turnover, ABC price ceiling and payment milestones.
  - 11 master-prompt rows became mandatory: testing types, UAT, migration validation, manuals and configurability for legal changes.
  - Objectives (IV) are traced but don't make anything mandatory.
  - PCSO's own obligations (XIV) are recorded as dependencies.
- **New finding:** the PHP 180M budget is "inclusive of all applicable taxes, fees, and licenses" (VIII), which raises whether SQL Server and other licences are in the fixed price (CL-005, RK-L01).

## Package contents

| Ref | Artifact | File |
|---|---|---|
| A | TOR analysis (scope of all major sections and dependencies) | [A-tor-analysis.md](A-tor-analysis.md) |
| B | Requirements register / traceability matrix (TOR-reconciled) | [B-requirements-register.csv](B-requirements-register.csv) · [B-tor-clause-index.csv](B-tor-clause-index.csv) · [B-register-guide.md](B-register-guide.md) · [tools/](tools/) |
| C | Architecture proposal | [C-architecture.md](C-architecture.md) |
| D | Database design (ERD, entities, data dictionary outline) | [D-database-design.md](D-database-design.md) |
| E | Module dependency map | [E-module-dependencies.md](E-module-dependencies.md) |
| F | Security model (roles, SoD, approval authority, audit, sensitive data) | [F-security-model.md](F-security-model.md) |
| G | Financial posting design | [G-financial-posting-design.md](G-financial-posting-design.md) |
| H | Integration matrix | [H-integration-matrix.md](H-integration-matrix.md) |
| I | Implementation plan (6-month customization, month-8 production) | [I-implementation-plan.md](I-implementation-plan.md) |
| J | Acceptance test strategy | [J-acceptance-test-strategy.md](J-acceptance-test-strategy.md) |
| K | Risk register | [K-risk-register.md](K-risk-register.md) |
| L | Clarification register | [L-clarification-register.md](L-clarification-register.md) |

Diagrams are written in Mermaid, so they render on GitHub, GitLab, and in VS Code with a Mermaid extension, and they stay under version control.

## Conventions used throughout

- **Classification codes** (master prompt §2.2): `MAND` = mandatory, explicitly specified · `DER` = derived technical requirement · `PROP` = proposed implementation decision · `CLAR` = clarification required from PCSO · `EXT` = external dependency requiring confirmation.
- **Status values:** `NOT_STARTED`, `DESIGNED`, `IN_PROGRESS`, `IMPLEMENTED`, `VERIFIED`, `ACCEPTED`, `BLOCKED`. Every row in this package is `DESIGNED` or `NOT_STARTED`. Nothing is implemented.
- **"Configurable" means** stored in versioned, effective-dated, approval-controlled settings (see G §7). It never means a hardcoded default. No tax rate, fund percentage, approval threshold, numbering format or signatory has been assumed anywhere in this package.

## Approval requested

PCSO is asked to review and decide on:

1. The architecture (C), including AD-09 to AD-11 and the decisions marked `PROP`.
2. The clarification register (L), especially the Phase 1 blockers: **CL-004, CL-039**, CL-003, CL-005 and CL-007.
3. The reconciled register (B), in particular the 139 TOR-only rows and the reclassification of master-prompt-only rows.
4. The phase and rollout plan (I), and the schedule risks in K.
