# Increment 47: the manuals, and the defects found while writing them

**Date:** 2026-10-29 · **Scope:**
- the remaining written deliverables: the user manual (MP 23-22), the trainer and train-the-trainer manuals (MP 23-17,
  23-18), the technical manual (MP 23-20), the integration matrix (MP 17-08, 23-27), the test plan (MP 23-28) and the
  release notes (MP 23-35);
- the defects that writing the user manual turned up.

**Status:** built and tested (§2). Nothing is `VERIFIED` in the register. The manuals need PCSO's review, and the user
acceptance scripts are PCSO's to write from them.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| User manual | `docs/manuals/user-manual/`: an index and seven chapters, one per menu section, about 34,000 words. Every menu item and tab is covered, each task is given step by step with the screens' exact labels, and the rules and refusals were checked against the services. Administration points to the administrator guide | MP 23-22 |
| Trainer manuals | `trainer-manual.md`: 19 courses by role, the onsite week and the parallel run, model session plans with exercises and expected results, the training environment, assessment and the record layouts. `train-the-trainer-manual.md`: selecting and preparing PCSO's trainers, the teaching method, qualifying by observed teaching, and first-line support after go-live | MP 23-17, 23-18, 23-34 (layouts) |
| Technical manual | `technical-manual.md`: architecture, source layout, the coding rules and the tests that enforce them, the shared kernel and platform services, a request end to end, data and migrations, security, the front end, the commands, and a checklist for changes | MP 23-20 |
| Integration matrix | `docs/technical/integration-matrix.md`: 20 interfaces as built, each with owner, method, format, authentication, frequency, errors, reconciliation and status | MP 17-08, 23-27 |
| Test plan | `test-plan.md`: test levels and counts, traceability, commands, test data, entry and exit criteria per stage, and who does UAT, the VAPT and the migration reconciliation | MP 23-28 |
| Release notes | `release-notes.md`: the contents of release 1.0, the documents, the latest changes and the known issues. The root README is brought up to date | MP 23-35 |
| Defects fixed | Writing the manual meant reading every screen and the service behind it; 38 findings came up (`review-findings.md`). 35 are fixed and 3 are put to PCSO (questions 113–115). The main fixes:<br>• screens for actions the server already had: requesting a budget override, reassigning approvals (with a new list of every open task), cancelling draft IARs, counts, transfers and disposals, the overdue cash-advance statements, linking a payment request to its purchase order;<br>• server guards: a bank account with a balance cannot be closed; a voucher whose supplier's tax category is not in the tax table is refused instead of withholding nothing; stopping a recurring journal needs a reason; a truncated ad hoc export says so;<br>• words instead of codes: refusals name what a missing permission allows and what a setting is, through one wording step where every refusal leaves the server (`shared.error.MessageWording`, implemented by identity and system configuration); statuses, modules and document types are shown in words on every screen; times in Philippine time, including in notices | MP 21-05, 17-02 and the rows of each screen |

## 2. Test evidence

| Suite | Tests | Result |
|---|---|---|
| Backend unit, web, architecture and modularity tests, including the new `MessageWordingTest` | 176 | pass |
| Backend SQL Server integration tests, including the new `MessageWordingIT`, the open-task list, bank account closing and the tax-category refusal | 231 | pass |
| Frontend unit tests (Vitest), including the new budget-override helpers | 90 | pass |
| Typecheck and the API contract test | — | pass |
| Browser tests (Playwright) | 44 | pass (4.4 minutes, against the :8181 portal restarted on this build) |

## 3. Migrations

None.

## 4. What remains

**Software:** nothing that does not wait on PCSO or a partner (release notes, "Known issues").

**Deliverables held by others:**
- **PCSO:** the UAT scripts and results, the data migration report, the BIR PTU;
- **independent testers:** the vulnerability assessment and penetration test;
- **the contract:** training delivery, the rollout, the warranty and the SLA.
