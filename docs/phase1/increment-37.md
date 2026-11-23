# Increment 37: user-defined validation rules

**Date:** 2026-10-27 · **Scope:** validation rules that PCSO users define without code changes (TOR 1.12), and a register pass on templates (TOR 1.22, MP 13.1-03). This is item 7 of the gap list in increment 29 §5.

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-102. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Rules | **Administration › Validation rules.** For each kind of record a user writes rules on its fields:<br>• **Checks:** is required; has at least / at most N characters; matches a format; is one of / none of a list; is at least / at most an amount; is not in the future; is not older than N days.<br>• **Conditions:** a rule can apply only when another field is, is not, is blank, is filled in, or is more or less than an amount. A rule on a line field is applied to each line, and its condition may test the same line or the record.<br>• **Messages:** each rule can carry its own message; otherwise a plain one is written from the rule.<br>• **Trying:** rules can be tried on sample values before they are proposed; nothing is saved.<br>A blank value passes every check except "is required". A format that runs too long counts as not matching, so a rule cannot stall a save. | TOR 1.12 |
| Approval and history | The rules of a kind of record are one setting, `validation.<kind>`. A change is proposed by a configuration maker for a date, approved by someone else on the approval task (the proposer cannot approve it), and checked again at approval. Each version is kept, with who proposed and decided it and why; a record is judged by the rules in force on its own date. The approval task names the change in words, not as stored data. | TOR 1.12, G §7 |
| Where rules apply | • **Manual journals:** shown as problems while the draft is prepared, and the journal cannot be submitted until they pass.<br>• **Disbursement vouchers:** when submitted for approval.<br>• **Suppliers:** when a new supplier or a change is requested, when imported, and again at approval.<br>A module offers its records through the `ValidationTarget` interface and applies the rules through `DataValidation`; no other module's tables are read. | TOR 1.12 |
| Templates (register pass) | Bills, e-invoices and e-receipts already have approved templates with PCSO's logo (increment 14); approving one retires the one in use and keeps it on record. Printed forms use the document template registry (increment 31). Whether one screen for both is needed is asked in CL-102. | MP 13.1-03, TOR 1.22 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 163 | pass |
| of which new: **ValidationRulesTest**: every check on the record; line rules with conditions on the line or the record; blank and excluded values; bad rules refused with reasons; a runaway format fails in time; violations carry the rule code. | 6 | pass |
| SQL Server ITs from increments 1–36 | 199 | pass |
| **ValidationRulesIT** (new): supplier rules apply only once approved by another person and from their date, a later version keeps rule identifiers and numbers new ones, old records keep their rules; voucher line rules with a condition, ended by an empty version; kinds of record, trials and refusals, including through the general configuration page. | 3 | pass |
| **JournalValidationIT** (new): a draft journal shows the broken rules, cannot be submitted, and goes through once corrected. | 1 | pass |
| **Total** | **366** | **pass** |

Frontend: typecheck and 71 tests pass (new: checks and conditions per kind of field, rules in words, inputs kept per check). The API contract covers 422 spec paths.

E2E: 36 tests, all passing (§4).

## 3. Migrations

None. Rules are kept as configuration values in the existing `cfg.config_key` / `cfg.config_version` tables, and the existing permissions (`cfg:config:read`, `cfg:config:propose`, `cfg:config:approve`) are used.

## 4. E2E

36 tests, all passing. New: Ivan (configuration maker) writes a rule on manual journals, tries it on a short and a long description, and proposes it from 1 January 2190; Joy (configuration approver) approves it on her task, and the rule shows as approved in its history. The far-future date keeps the other tests' journals out of its reach.

## 5. Next

The gap list continues with item 8, the smaller items: the inventory aging report, framework agreements, the approval date shown in the UI, exports, asset images, property alerts and downloads, and an automated accessibility check.
