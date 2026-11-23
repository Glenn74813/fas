# Administrator guide (MP 23-26)

For PCSO's Security Administrators, configuration makers and approvers, and the owners of workflows, numbering,
templates and imports. Everything here is done in the FAS under **Administration**; nothing needs the database or a
code change. The catalogues this guide refers to are generated from the system itself, so they are always current:

- [roles and permissions](../technical/roles-and-permissions.md), with the segregation-of-duties pairs;
- [settings](../technical/settings.md): every PCSO policy value the FAS needs;
- [workflows](../technical/workflows.md): every kind of document that is approved, and its steps.

## 1. Principles

- **Maker and checker.** Every change an administrator makes (a role grant, a setting, a workflow, a posting rule,
  a template, an import) is proposed by one person and approved by another. Nobody approves their own request, and
  the person a grant is for cannot approve it.
- **Effective dates.** Settings, workflows, posting rules, accounts and organization units change from a date. The
  past is never overwritten: reports and documents use the version that was in force on their date.
- **Everything is audited.** Every request, approval, rejection and change is in the hash-chained audit log
  (Administration › Audit log), with who, when, from where, and the values before and after.

## 2. Users and access

People sign in with their PCSO Microsoft account (Entra ID); the FAS keeps no passwords. A person appears in
**Users and access** after their first sign-in, or can be added beforehand with their Entra object ID.

**Granting a role:**

1. Choose the user and the role ([what each role allows](../technical/roles-and-permissions.md)).
2. Optionally limit it to a fund, or to an organization unit (with or without the units below it). A grant limited
   to the Visayas branch lets the user see and act only on that branch's records.
3. Give the validity: from a date, and an end date for temporary assignments.
4. Give the business reason. The request goes to a second Security Administrator's approval queue.

On approval the FAS checks the segregation-of-duties pairs again. A grant that would let one person hold two
conflicting roles over the same period is refused, naming the rule (for example SOD-04: a voucher preparer cannot
also prepare checks). End a grant early with a reason; disable a user who leaves PCSO, which also ends their sessions.

**System clients** (other PCSO systems calling the FAS API) are service accounts. Create the client, grant it roles
like a person, and issue an API key: the key is shown once, only its hash is kept, it expires within a year, and it
can be revoked at any time. A client registered in Entra can use client-credential tokens instead
(`FAS_API_AUDIENCE`, see [installation-and-deployment.md](installation-and-deployment.md) §4).

## 3. Configuration (settings)

PCSO's policies are settings, never code: tax and withholding rates, fund shares, approval limits, budget control,
account mappings, numbering formats, retention periods, letter templates and more
([the full list](../technical/settings.md)). A new installation has no values. A function that needs a value refuses
with a message naming the setting until one is approved.

To change a setting, a configuration maker proposes the new value with its effective date and reason. A
configuration approver approves it, and it applies from that date. The previous value stays in the history, and
anything dated before the change keeps using it. To undo a change, propose the old value with a new date. Most
structured settings (lists of accounts, rates, templates) are checked for format, ranges and the accounts they name
before they can be proposed.

**Validation rules** (Administration › Validation rules) add PCSO's own checks to journals, vouchers and suppliers,
for example "a voucher of the Charity fund needs a particulars text", or "a journal line over ₱1,000,000 must name
an organization unit". A rule tests one field, optionally only when another field has a given value. Try a rule on sample data first, then propose it. It
takes effect when it is approved.

## 4. Workflows and delegations

**Approval workflows** lists each kind of document with its steps
([current steps](../technical/workflows.md)). A step names the permission its approver needs, and optionally a
minimum amount, a fund and a time limit after which it escalates. To change a workflow, propose a new version with
an effective date; documents already in progress finish on the version they started with.

**Delegations** let an approver hand their approvals to a colleague for a period (leave, travel), for every document
type or one. The delegate acts in their own name and the audit log shows the delegation. A delegate cannot approve
their own documents.

## 5. Organization structure, funds and the chart of accounts

- **Organization structure:** units (head office, departments, branches, satellite offices) and their parents are
  effective-dated. A reorganization is entered as new versions from its date, so earlier reports still show the old
  structure.
- **Chart of accounts** (Accounting › Chart of accounts): the COA chart for government corporations is ready to import
  from `docs/samples/coa-chart`. Later additions and changes are requests approved by the Controller. An account
  that has entries is deactivated, never deleted.
- **Posting rules** (Accounting › Posting rules) map each event (a collection, a voucher, depreciation) to its
  accounts. No account is fixed in code.

## 6. Numbering and document templates

**Document numbering** defines each series (receipts, vouchers, checks, journal entry vouchers, purchase orders),
for example `JEV-{YYYY}-{SEQ:6}`, optionally per fund or office. Numbers are gap-free and never reused: a cancelled
document keeps its number, marked void.

**Document templates** hold the layout of printed and PDF documents. The COA-format samples in
`docs/samples/coa-templates` are loaded as drafts to adapt to PCSO's approved formats. Each template version is
approved before use, and reprints are logged.

## 7. Imports

**Imports** loads files in bulk: the chart of accounts, opening balances, budgets, suppliers, agents, procurement
plans and others. The page shows the columns each type expects. An upload is validated row by row: errors and
duplicates are listed and nothing is saved. A clean file goes to a second person's approval and is committed only
when approved, all rows or none.

## 8. Integrations, operations and audit

- **Integrations:** messages to other PCSO systems, and their delivery attempts. A failed message can be sent again
  once the partner is fixed.
- **Operations:**
  - the error log, the transaction log and security events;
  - the recovery checks;
  - the retention schedule and legal holds. A legal hold keeps records past their retention period for an audit or a
    case, with its authority.

  See [operations-manual.md](operations-manual.md).
- **Audit log:** read-only for everyone, including administrators. Auditors (COA and internal audit) get the AUDITOR
  role, which can read everything and change nothing.
