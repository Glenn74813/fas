# F. Security Model

## 1. Principles

1. **Authentication by Entra ID only** (MFA by Conditional Access). FAS stores no passwords.
2. **Authorization by FAS RBAC**, enforced server-side on every request and every state transition.
3. **Least privilege, scoped grants.** A role grant is always scoped to org units and funds, and is effective-dated.
4. **Separation of duties (SoD)** is enforced by the system at grant time *and* at action time, not left to policy alone.
5. **Every privileged or financial action is audited**, in the same transaction as the action.

## 2. Permission model

`permission` = `<module>:<resource>:<action>`, e.g. `acct:journal:create`, `acct:journal:approve`, `acct:journal:post`, `chk:check:sign`, `acct:period:reopen`, `cfg:tax_rule:approve`, `aud:audit:read`.

`role` = a named set of permissions. `user_role_grant` = user + role + **scope** (org units with an optional "include descendants" flag, funds) + effective from/to + who requested and who approved.

Authorization check: `can(user, permission, resourceScope)`. It is evaluated in the application layer (method security plus explicit scope checks in queries). Lists are filtered by scope in SQL, so a branch user never receives another branch's rows (tests `SEC-XBRANCH-*`).

Branch scope as built (Inc 162–168, `docs/phase1/branch-scoped-access-plan.md`):

- Each permission has a kind (`V17_2`): SYSTEM permissions (configuration, security, interfaces, entity-wide tax and
  closing work) need an unscoped, head-office grant; SHARED ones (reference data such as suppliers, customers, the
  chart and item catalogue) pass with a grant anywhere; OFFICE permissions are checked against the record's office and
  fund, or the office of the record it belongs to (a check or deposit by its bank account, an agent by its branch,
  a stock document by its warehouse, a child row by its parent).
- A record outside the user's scope answers **404**, not 403, so its existence is not revealed; a user with no grant
  of the permission at all gets 403. Creating a record needs the permission at the office chosen.
- Approvals carry the document's office and fund, so a branch's own approvers act on its documents.
- The unscoped checks are counted per module and may only fall (`UnscopedChecksRatchetTest`).
- Tests: `SEC-XBRANCH-CORE-*` (BranchScopeIT), `-ACCT-*`, `-RPT-*`, `-BUD-*`, `-CASH-*`, `-CHK-*`, `-BREC-*`, `-AP-*`,
  `-AR-*`, `-BILL-*`, `-PROC-*`, `-INV-*`, `-FA-*`, `-WF-*` (one IT class or method per module), and the Playwright
  `branch-scope.spec.ts` (a Cebu user does not see Davao's records; head office sees both and the consolidated
  trial balance).

Role changes go through the workflow engine: requested → approved by the **Security Administrator** → effective. A Security Administrator can't grant roles to themselves.

## 3. Baseline roles (PROP; to be validated with PCSO, CL-008)

These are templates. Final role names, counts and scopes come from PCSO's organizational design.

| Role | Main permissions | Notes |
|---|---|---|
| System Administrator (technical) | System health, job control, non-financial config | **No** financial create/approve/post. **No** role grants. |
| Security Administrator | Role/permission grants, SoD rule maintenance, user lifecycle | No financial transactions. |
| Configuration Approver | Approves effective-dated config (tax rules, allocation %, thresholds, numbering formats, templates) | Paired with a Configuration Maker. |
| Accountant / Bookkeeper | Create and validate journals; prepare subledger documents | |
| Accounting Reviewer / Chief Accountant | Approve journals; post; period soft close | |
| Controller / Finance Head | Hard close, reopen approval, year-end, FS approval | |
| Cashier | Receipts, deposits, cashier session | Per counter/branch |
| Disbursing Officer | Check preparation, release | Cannot sign |
| Check Signatory (level 1, level 2…) | Sign checks within limit bands | Configurable hierarchy (CL-016) |
| AP Processor / AP Reviewer | RFP, invoices, DV prep / review | |
| Department Manager (approver) | Approve RFP, PR, RIS in own department | |
| Budget Officer / Budget Approver | Budget prep, amendments, override approval for soft control | |
| Procurement Officer / BAC Secretariat | PR consolidation, canvass, PO | Award recorded with BAC resolution reference |
| Supply/Property Officer | Receiving, IAR, inventory, PAR/ICS, asset transfers | |
| Inspection Committee member | IAR inspection | |
| AR / Agent Accounts Officer | Imports, remittance recon, dunning | |
| Revenue Allocation Officer / Approver | Allocation runs; approve run | |
| Billing Officer | Statements, e-invoices | |
| Treasury / Bank Recon Officer & Reviewer | Statement import (maker), checker approval, reconciliation | |
| Internal Auditor / COA Auditor (read-only) | Read all in scope, audit log read, report export | No create/approve |
| Data Protection Officer | Access to privacy reports, PII access logs | No financial data edit |

## 4. Separation-of-duties rules (system-enforced)

| ID | Rule | Enforcement point |
|---|---|---|
| SOD-01 | Preparer ≠ approver of the same document, at any level | Workflow action time |
| SOD-02 | One person cannot hold two approval steps on the same instance | Workflow assignment and action |
| SOD-03 | Journal preparer ≠ poster (where posting is a separate step) | Posting service |
| SOD-04 | Check preparer ≠ check signatory; signatory 1 ≠ signatory 2 | Check module |
| SOD-05 | Bank statement uploader ≠ upload approver ≠ reconciliation reviewer | Bank recon |
| SOD-06 | Config maker ≠ config approver (tax, allocation, threshold, COA, workflow definitions) | Config service |
| SOD-07 | Supplier/bank-account master change maker ≠ approver; a person who changed supplier bank details within N days cannot approve payment to that supplier (N configurable) | AP |
| SOD-08 | Security Administrator cannot grant to self or perform financial transactions | IAM |
| SOD-09 | Delegation cannot route a task back to the preparer or to someone who already acted | Workflow |
| SOD-10 | Toxic role combinations (e.g., AP Processor + Check Signatory; Cashier + Bank Recon Reviewer) blocked at grant time | IAM `sod_rule` matrix |
| SOD-11 | Inventory custodian ≠ physical count approver for the same warehouse | Inventory |
| SOD-12 | Write-off requester ≠ write-off approver | AR |

Exception handling: none by default. If PCSO policy allows emergency exceptions for specific rules, they are configured explicitly with approver, reason and audit, and appear on an exceptions report (CL-008).

## 5. Approval authority

- Approval authority is **data**: `routing_rule` rows with document type, amount bands, fund, org scope, role per level, and effective dates. Configured under SOD-06 approval.
- Up to five levels (or exactly five, per CL-016). Check signatories need at least two levels.
- **Delegation** *(revised in Phase 1 increment 2)*: date-bounded and optionally limited to one document type. The delegate acts with the **delegator's** authority, so they don't need the same role; that matches the officer-in-charge practice and is to be confirmed under CL-016. Separation of duties applies to both people, delegations can't be passed on, and the audit shows both identities.
- **No approval on behalf of another user** without an active delegation. Tested (`SEC-APPROVE-OBO-*`).

## 6. Sensitive data

| Class | Examples | Controls |
|---|---|---|
| Restricted – financial identifiers | Bank account numbers, check MICR data | Column encryption, masked display (last 4), permission `*:bank_account:view_full`, access logged |
| Restricted – tax | TIN | Encrypted + masked, keyed hash for search/dedupe, access logged |
| Restricted – personal (RA 10173) | Payee addresses, contact info, employee advances, claimant data from CSIS | Need-to-know scope, masking in exports unless permitted, export logged, retention per policy |
| Confidential | Financial transactions, budgets | RBAC scope |
| Internal | Reference data | Authenticated users |

- Masking is applied server-side in DTOs and exports. Unmasking needs a specific permission and creates a `data_access` audit event.
- Exports: each report has a permission and a masking profile. Every export is logged with row count and filter.
- A Privacy Impact Assessment is a Phase 1 deliverable, with the DPO (CL-009).

## 7. Audit controls

- **`aud.audit_event`** is written **in the same DB transaction** as the business action, so a business change and its audit record either both commit or both roll back. Fields follow MP §16.3: UTC timestamp, actor (user id + delegate id), client IP, user agent, session id, module, submodule, action, object type and id, transaction reference, outcome, reason, severity, and before/after JSON with secrets and unnecessary PII stripped.
- **Tamper evidence** (PROP): SQL Server **ledger (append-only) table** for `audit_event` if confirmed in Phase 1. Otherwise a hash chain (`hash = SHA-256(prev_hash ‖ canonical_event)`) with periodic digests exported to WORM storage. The app login has INSERT and SELECT only.
- Separate stores: business audit (long retention, auditor access), security events (SIEM export), technical logs (short retention, no PII).
- Auditor role can query and export audit with filters. Every audit query is itself audited.
- Auth events (login, logout, MFA failure from Entra sign-in logs, session revocation) are captured from the app and correlated with Entra logs.

## 8. Application security controls (OWASP ASVS L2 target, PROP)

| Threat | Control |
|---|---|
| Broken access control / IDOR | Public UUIDs; scope check on every load; list queries scope-filtered; tests per endpoint |
| Bypass of workflow | State transitions only through command endpoints that check state, permissions and SoD. No generic PATCH of `status`. DB triggers block updates to posted rows. |
| Injection | JPA/JdbcClient parameter binding only. No string-built SQL (static analysis rule). |
| XSS | React escaping; no `dangerouslySetInnerHTML`; strict CSP; sanitized rich text if any |
| CSRF | Synchronizer token for cookie sessions |
| XXE | Hardened XML parsers (DTDs disabled) for bank, BIR and other XML |
| Insecure deserialization | No Java native serialization; Jackson with default typing off |
| File upload | Allow-list by extension **and** magic bytes, size limits, AV scan, stored outside the web root, downloaded with `Content-Disposition: attachment` and the correct type |
| Rate limiting / abuse | Edge plus per-user/client buckets; stricter limits on auth, export and import endpoints |
| Secrets | Key Vault; gitleaks; no secrets in logs |
| Dependency risk | SCA in CI; build fails on critical CVEs; SBOM (CycloneDX) per release |
| Session | Server-side sessions, idle and absolute timeout (values: CL-008), revocation on role change or disablement |
