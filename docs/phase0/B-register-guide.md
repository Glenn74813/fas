# B. Requirements Register — Guide

**Version 0.4: reconciled with the re-bid TOR (`docs/TOR1.pdf`, 2026-11-27).** This covers Section VII Technical Specifications §§1–30 **and the TOR narrative sections I–XVI** (Section VI). Both match the earlier TOR word for word except for two clauses that now say FAS instead of CAS (19.12, 26.1.4); no clause was added, removed or renumbered.

Two files make up the traceability matrix:

| File | One row per | Use it to answer |
|---|---|---|
| [B-tor-clause-index.csv](B-tor-clause-index.csv) | **TOR clause** (and each enumerated report/form in a list) | "Is every TOR clause traced, and to what?" |
| [B-requirements-register.csv](B-requirements-register.csv) | **Requirement we implement and test** | "What do we build, how is it verified, and which TOR clauses does it satisfy?" |

The relationship is many-to-many. A shared capability is one register row cited by several clauses: e.g., `TOR-1.3` (org structure changes) satisfies TOR 1.3, 2.1.3 and 10.1.3. A long clause can need several rows.

## 1. Baseline used

| Part | Source | Clause labels |
|---|---|---|
| Technical Specifications §§1–30 | `docs/TOR1.pdf`, the scanned 176-page re-bid bidding documents (First Edition, May 2025; Section VII on pp. 75–150), checked clause by clause on 2026-11-27. Its text is identical to `docs/TOR.pdf` (75 pages, Section VII only, the machine-readable copy used for parsing) except that 19.12 and 26.1.4 now say FAS where the earlier text said CAS; the index carries the TOR1 wording. `docs/TOR.pdf` in turn matched the earlier 175-page bidding document. | `1.1` … `30.8`; report items `6.4(3)` |
| TOR narrative I–XVI (Project Title through Penalties) | The Terms of Reference part of Section VI (Schedule of Requirements), `docs/TOR1.pdf` pp. 69–74, checked clause by clause on 2026-11-27 and identical in text to the **earlier 175-page bidding document** it was first traced from. That text is kept verbatim in [tools/tor-narrative-I-XVI.txt](tools/tor-narrative-I-XVI.txt) (pdftotext extract of the earlier edition). | `N-<section>` for opening prose, `N-<section>.<k>` for the k-th list item, `N-<section>.p<k>` for prose after a list |

Labels use position within each section. TOR1 numbers each list from 1; the earlier edition continued the numbering (XI's items were printed 12–17 and XIII's 18–25), and `notes` records both.

Not traced: the bid process (Instructions to Bidders, Bid Data Sheet), the General/Special Conditions of Contract, the lot table of the Schedule of Requirements and the bid forms. They govern the procurement, not the system. They can be added the same way if PCSO wants them.

Technical Specifications parsing notes:
- **569 numbered entries.** Of these, 78 are section headings. Two headings with no children (11.1, 19.1) are treated as headings.
- The TOR numbers the label items under 22.12 as `12.12.1`–`12.12.4`. They are traced as **22.12.1–22.12.4**.
- Seven enumerated report/form lists are split into one index row per item, labelled `clause(n)`: 6.4, 10.1.14, 13.8, 21.6, 22.9.1, 23.22, 25.1.15. That gives 78 report rows in total.
- TOR 10.1.14 items 10 and 11 run together in the source ("…per User Basis Cash Receipts and Deposits Record"), so item 11 is traced as written and flagged (CL-054).

## 2. Clause index results (720 rows)

| Coverage | §§1–30 | Narrative I–XVI | Meaning |
|---|---|---|---|
| COVERED | 414 | 36 | Fully satisfied by existing register rows (MP-derived or a shared TOR row). |
| EXTENDED | 31 | 2 | Existing rows cover part of it; new `TOR-` row(s) added for the rest. |
| NEW_ROW | 108 | 8 | Not anticipated by the master prompt; new `TOR-` row(s) added. |
| OBJECTIVE | — | 12 | IV.1–IV.12 project objectives. Mapped to the rows that achieve them, but **not tested on their own** and they **don't make a row mandatory**. |
| SEE_SUB_ITEMS | 7 | 1 | List parent; traced through its items. |
| HEADING / CONTEXT | 78 | 3 | Heading, or narrative context (I title, II end-user, III background). |
| OUT_OF_SYSTEM_SCOPE | 2 | 9 | Bidder eligibility (28.1–28.2; XIII and its 8 items), verified at post-qualification. XIII.7–8 repeat 28.1–28.2. |
| PCSO_OBLIGATION | — | 9 | XIV: PCSO's own responsibilities. Traced as project dependencies (clarification turnaround, data access, UAT testers, training rosters), not supplier deliverables. |

**Every requirement, report and contractual entry maps to at least one register row**: 553 in §§1–30 and 46 in the narrative. The tool fails if any clause is unmapped or references an unknown row.

## 3. Register results (593 rows)

| Source | Rows | Meaning |
|---|---|---|
| TOR+MP | 330 | Master-prompt row confirmed by ≥1 TOR clause (`tor_ref` lists them). 2 of these trace only to an objective and keep their DER class. |
| TOR | 149 | New row created from the TOR: 139 from §§1–30 and 10 from the narrative (`TOR-N-…`). |
| MP | 114 | Master-prompt row with no TOR clause. `tor_ref = NONE`. |

| Classification | Rows |
|---|---|
| MAND | 432 (all tied to a TOR clause) |
| DER | 95 |
| CLAR | 28 |
| PROP | 25 |
| EXT | 13 |

| Status | Rows |
|---|---|
| DESIGNED | 161 |
| NOT_STARTED | 391 |
| BLOCKED | 41 (CLAR/EXT) |

Nothing is IMPLEMENTED or VERIFIED.

### Reclassification rule (master prompt §2.2)

"Mandatory" means **explicitly specified by the TOR**. The 114 master-prompt rows without a TOR clause are reclassified:
- **DER (89):** needed to implement an explicit TOR requirement correctly, e.g., immutable posting, lifecycle states, idempotency, ERDs, the traceability register, the Definition-of-Done checklist.
- **PROP (23):** owner-mandated by the master prompt or a design decision, not required by the TOR. This includes **the whole technology stack (Java/Spring/React/Vite/Flyway…)**: the TOR prescribes SQL Server Enterprise, Entra ID, browser support and security controls, but names no language or framework. Also the extra guides (installation, backup, security configuration) and the source-code/ownership terms.
- The remaining 2 keep their CLAR/EXT class.

The master-prompt stack is still the plan of record (it is the project owner's instruction). It is labelled PROP so it isn't mistaken for a TOR obligation, and TOR 27.1.7 bears on it (see §4).

### What the narrative added (v0.3)

- **11 master-prompt rows became mandatory** because the narrative requires them explicitly:
  - unit, integration and security testing (XI.1–XI.3)
  - the test plan and UAT (X.6–X.7, XI.6)
  - data-migration validation (X.4, XI.4)
  - training materials, user manuals and administrator manuals (XII)
  - configurability for changes in laws and policies (IX, last paragraph)
- **10 new rows** (`TOR-N-…`):
  - umbrella scope of work (V)
  - contract price within the PHP 180M ABC, inclusive of all licences (VIII)
  - electronic-transactions law compliance (IX.8)
  - detailed implementation plan (X)
  - business process assessment (X.2)
  - project completion and turnover (X.11)
  - designated project manager (X, last paragraph)
  - production only after UAT and PCSO acceptance (XI, last paragraph)
  - training per audience (XII)
  - deliverable-based payments and warranty payment schedule (XV)
- **Notes**: RA 12009 and its 2026 IRR govern this procurement (VII; see CL-020). Liquidated damages (XVI) trace to TOR 30.6–30.7.

## 4. Where the TOR changed an earlier interpretation

| Register row | TOR | Change |
|---|---|---|
| MP-9-05 | 21.4 | **Hard budget control permits processing with override approval.** v0.1 assumed no exception. G §6 updated. |
| TOR-15.8, MP-7.2-07 | 15.8, 13.3 | **System-generated JEVs for stale checks, and AP clearing entries, need approval before posting.** v0.1 assumed system journals inherit the source approval. G §2 updated. |
| MP-6.2-11 | 15.13 | Check hard stop with **no override**: confirmed (CL-015 closed). |
| MP-13.2-04 | 26.3.3.3 | **Gap-free** e-invoice/e-AR numbering is mandatory, not optional (CL-022 narrowed to spoiled-number handling). |
| MP-18-04 | 27.5.9 | **Every** upload is reviewed and approved before commit. |
| MP-3.1-01/02 → CLAR | 27.1.7 | "Only the latest commercial versions of … components" conflicts with the Java 17 / Spring Boot 3.x baseline (CL-004 is now a TOR conflict). |
| MP-3.3-01 | 27.1.3 | SQL Server Enterprise **most recent version**. |
| MP-25-01/02/03 | 29.3–29.6 | Production in month 8. Then **branch rollout months 9–20**, in two-week slots of 1 week training + 1 week parallel run (I §5). |
| MP-2.3-01, MP-2.3-03 → MAND | 1.1, 23.1, 22.1.1, 22.9.1 | PFRS for accounting and inventory, **GAM** for PPE/semi-expendable property and forms. Both are explicit (CL-010 narrowed). |
| MP-14-01 → MAND | 26.1.3, 26.6.1 | Payment channels listed explicitly. |
| MP-17-02 | 27.3.14 | TOR cites RFC 7807. RFC 9457 obsoletes it with a compatible format, so no change in design. |
| MP-17-08 | 27.3.19 | **PCSO** provides the integration matrix. Our H is a draft input to it. |
| MP-24-01 | 27.1.2 vs 27.1.8 / 27.7.11 / 29.1 | Licensing wording conflict (CL-044). |

## 5. Notable TOR requirements the master prompt did not include

Each has its own `TOR-` row:
- **11.4** DST on monthly retail receipts. **11.5** automatic DVs for monthly LGU shares (Charity Fund) per area/municipality/province. **11.8** remittance reports to various agencies. Each needs PCSO rules (CL-048, CL-050, CL-051).
- **13.15** transmittal slip; **13.17** DV detail printed with the check; **15.1** cash requirement; **15.4** check consolidation per fund; **15.11** automatic check-to-account assignment; **15.17** auto-"available" on principal signatory.
- **16.2** employee, department, customer and delinquent account statements; **17.1–17.2** PCV matching and petty cash balance.
- **19.3** area → region (NCR, STBR, NCL, Visayas, Mindanao) → branch distribution; **19.9** sub-allocation of each fund.
- **22.2.2** pivot-table slice-and-dice and visualization; **22.3.3** employee self-service accountabilities from any device; **22.4.11** barcode regeneration; **22.5.x** PAR/ICS lifecycle; **22.10.1** mobile barcode terminals (hardware, quantity unstated: CL-052).
- **25.1.13** daily PWAR monitoring report; **25.2.1** agent master fields (surety bond, insurance claims, agreement expiry).
- **26.1.3** cashier lookup, barcoded invoices and partial payments.
- **27.4.4 / 27.4.5** error-log and transaction-log field sets.
- **27.6.3** database authentication via Entra ID; **27.6.5** detection of data changes made outside the application; **27.6.16** alerts on unauthorized unmask attempts.
- **30.x warranty and support:** 3-year warranty and software assurance, **99.5% uptime**, 24/7 helpdesk, response/resolution SLAs, RCA in 5 working days.

## 6. Columns

Register: as in v0.1, plus **`source`** (TOR / TOR+MP / MP). `tor_ref` holds semicolon-separated clause labels (`22.9.1(18)` = item 18 of clause 22.9.1), or `NONE`.

Clause index: `tor_ref`, `section`, `clause_type` (HEADING / REQUIREMENT / REPORT_LIST / REPORT / BID_ELIGIBILITY), `clause_text` (full TOR wording, normalized whitespace), `coverage`, `req_ids`, `notes`.

## 7. Regenerating

The mapping is code-reviewed data in [tools/reconcile.py](tools/reconcile.py):
- `M`: clause mapping for §§1–30
- `SPLITS`: report lists
- `NM`: narrative mapping
- `OVERRIDES`: interpretation changes
- `MP_ONLY_CLASS`: reclassification of MP-only rows

To rebuild:

```bash
pdftotext -layout docs/TOR.pdf /tmp/tor.txt
```

```bash
python3 -I docs/phase0/tools/parse.py /tmp/tor.txt /tmp/items.json
```

```bash
python3 -I docs/phase0/tools/parse_narrative.py docs/phase0/tools/tor-narrative-I-XVI.txt /tmp/narrative.json
```

```bash
python3 -I docs/phase0/tools/reconcile.py /tmp/items.json docs/phase0/tools/register-v0.1.csv /tmp/out /tmp/narrative.json
```

This was checked to reproduce both CSVs byte for byte. Without the last argument it produces §§1–30 only. **From now on the CSVs are the source of truth.** Regenerating overwrites manual edits, so the tool is only for re-checking coverage if the TOR is amended (e.g., by a bid bulletin).
