# 2. Accounting

The Accounting area holds the books of PCSO: journal entries, the general ledger and subsidiary ledgers, the
financial statements, and the records that control them (the chart of accounts, posting rules, exchange rates,
cost allocation rules and the fiscal periods). Accountants prepare journals and changes here. The Chief
Accountant reviews and approves them and manages the periods. The Controller approves changes to the chart of
accounts, posting rules, statement layouts, period reopening and the year-end closing. Auditors can read
everything but change nothing.

Most documents here are approved through **Approvals**. The approver is never the person who prepared the
document (see chapter 1 for approvals, printing, paging and sorting tables, and document history).

## Journal entries

This screen lists every journal in the books. That includes the manual journals accountants prepare and the
journals that other modules post on their own, such as disbursements, collections and depreciation. You can open
it if you may read or prepare journals (the Accountant, Chief Accountant, Controller and Auditor roles).

Filter the list by **Status**, **From** and **To** dates, **Number, description or reference**, and **Account**.
The columns are **Number**, **Date**, **Type**, **Source**, **Description**, **Amount** and **Status**. A journal
has no number until it is posted; until then the list shows "(unposted)". Click a row to open the journal.

The statuses are:

| Status | Meaning |
|---|---|
| draft | Being prepared. Only the preparer sees the edit buttons. |
| pending approval | Submitted; waiting in the approver's **Approvals**. |
| posted | Approved and in the ledger, with its journal number. |
| reversed | Posted, then cancelled out by a posted reversal journal. |
| rejected | Turned down by the approver. Final; copy it to start again. |
| cancelled | Withdrawn by the preparer before posting. |

### Record a journal entry

1. Choose **New journal**.
2. Fill in the header:
   - **Posting date**: the date the entry goes into the books. It decides the period.
   - **Document date**: the date of the supporting document.
   - **Adjustment period**: tick this for a year-end adjustment. The journal then goes to the first adjustment
     period of the year that is not hard-closed, not to a monthly period.
   - **Auto-reverse on (accruals)**: optional. For an accrual, give the date on which the system should reverse it.
   - **Description**: required, up to 2,000 characters.
3. Fill in one row per line:
   - **Account**: type a code or part of the title and pick from the list. Only detail accounts that are active on
     the posting date are offered.
   - **Fund** and **Org unit**.
   - **Particulars**: optional text for the line.
   - **Subledger ref**: required when the account is a control account (for example a supplier or agent code).
     The field shows the kind of reference it needs.
   - **Currency**: shown only when foreign currencies are kept. Leave it at PHP for peso amounts (see "Record an
     entry in a foreign currency" below).
   - **Debit** or **Credit**: type the amount on one side only. Typing on one side clears the other.
4. Use **Add line** for more lines and **×** to remove a line. The footer shows the totals and a **Balanced** or
   **Not balanced** tag.
5. Choose **Save draft**. The journal opens, showing any problems that would stop it from being submitted.

Example: debit Office Supplies Expense ₱12,500.00 and credit Accounts Payable ₱12,500.00, with subledger reference
"Demo Office Supplies Corp." on the payable line.

> **Note:** The system checks every journal before it can be submitted:
> - at least two lines, each with either a debit or a credit (never both, never negative), at most two decimal places;
> - total debits equal total credits, and **each fund balances on its own**. A journal cannot move value from one
>   fund to another unless both funds balance;
> - every account exists and is active on the posting date and is a detail account, not a summary account
>   ("…is a summary account; post to one of its detail accounts");
> - every control account line has a subledger reference;
> - every fund is active and every org unit exists on the posting date;
> - a period covers the posting date and it is not Future or Hard-closed;
> - any validation rules PCSO has set up for journals (Administration › Validation rules).
>
> Manual lines on a control account (an account kept by a subsidiary ledger, such as Accounts Payable) need a
> special right that the Chief Accountant role holds. Without it the journal is "not ready to submit".
>
> You must have the right to prepare journals for every org unit that appears on the lines.

### Record an entry in a foreign currency

When an administrator has added foreign currencies (see **Foreign currency**), each line has a **Currency** field.

1. Choose the currency on the line, for example USD.
2. Type the debit or credit **in that currency**. The field shows the peso equivalent and the rate used, for
   example "= ₱56,100.00 at ₱56.10".
3. The rate is the latest approved rate on or before the posting date. If there is none, the field says
   "No approved USD rate on or before …". Have a rate entered and approved first.

The books stay in pesos. The journal keeps the foreign amount and the rate on each line and shows them under
**Particulars**.

### Correct and submit a draft

1. Open your draft from the list.
2. If a red box says **Not ready to submit**, read the problems listed, choose **Edit**, fix them and choose
   **Save draft** again.
3. Choose **Submit for approval**. The button is disabled while problems remain.

The journal becomes **pending approval** and goes to the Accounting review step (holders of the journal approval
right, normally the Chief Accountant). The approver acts on it in **Approvals**:

- **Approve**: the journal is posted. It receives its journal number and its period, and the approver's name is
  shown under **Approved**.
- **Return**: the journal goes back to **draft** with a yellow note "Returned for correction: …". Edit and submit
  it again.
- **Reject**: the journal becomes **rejected** and cannot be used again. Use **Copy** to start a new one.

> **Note:** Only the preparer can edit, submit or cancel a journal. A soft-closed period accepts a manual journal
> only if its approver has the right to post into soft-closed periods (the Chief Accountant role). A hard-closed
> period, a Future period and a closed fiscal year accept nothing.

### Cancel a journal

You can withdraw your own journal while it is **draft** or **pending approval**.

1. Open the journal and choose **Cancel journal**.
2. Type the reason and choose **Cancel journal**.

A pending journal's approval is withdrawn as well. Posted journals cannot be cancelled; reverse them instead.

### Reverse a posted journal

Posted journals are never edited. To undo one, post a reversal; to replace it, copy it and enter it again.

1. Open the posted journal.
2. Set the **Reversal date**. It cannot be earlier than the original's posting date.
3. Choose **Reverse…**, type the reason and choose **Submit reversal**.

A reversal journal, with debits and credits swapped, goes to the approver. When it is approved, it posts and the
original shows **Reversed by** with the reversal's number; the reversal shows **Reverses** with the original's
number. If the approver returns a reversal, it is rejected and you must request it again.

> **Note:** You need the right to request reversals (the Accountant role). Reversal is offered only for manual and
> imported journals. A journal posted by another module (type "system") is refused with "reverse it by cancelling
> its source document there", so that the subsidiary ledger stays in step. A reversal cannot itself be reversed,
> and a journal can have only one reversal.

### Accruals that reverse themselves

If a posted journal has an **Auto-reverses on** date, the system posts its reversal on that date without
approval, described as "Automatic reversal (accrual)". If it cannot, for example because the period is closed,
it tries again later and the failure is recorded for the system administrator.

### Copy a journal

Open any journal and choose **Copy**. A new draft in your name opens, dated today, with the same lines and the
description "Copy of …". Change what you need and submit it as usual.

### Print and look up history

- **Print JEV** prints the Journal Entry Voucher. It is available once the journal has left draft.
- **Show history** lists who did what and when (see chapter 1).
- **Source documents** at the foot of a system journal names the documents it was posted from.

## Recurring journals

Use this screen for entries that repeat, such as monthly rent or amortization. A template prepares a draft
journal for its owner on each run date. Nothing posts by itself: you review the draft and submit it like any
journal. The screen is open to those who may prepare journals.

The list shows **Name**, **Frequency**, **Next run**, **Ends**, **Amount** and **Status** (active or stopped).
**Last draft** opens the most recent draft the template made.

### Create a recurring journal

1. Choose **New template**.
2. Fill in **Name**, **Journal description**, **Frequency** (Monthly, Quarterly or Annually), **First run** and,
   if it has one, **Ends**.
3. Fill in the lines: **Account code**, **Fund**, **Org unit**, **Debit** or **Credit**. Use **Add line** as
   needed. The tag beside it shows the debit and credit totals.
4. Choose **Create**.

Each run creates a draft in your name, dated the run date, with the run date added to the description. Submit it
from **Journal entries**.

> **Note:** The first run date must fall on day 1 to 28 of a month, so that every month has it, and it cannot be
> in the past. The end date cannot be before the first run. The lines are checked as a journal would be on the
> first run date. If a run fails (for example, an account was closed), no draft is made and the failure is
> recorded; correct the template.

### Change or stop a template

Only the owner sees **Edit** and **Stop**.

- **Edit**: change the details and choose **Save**. Changes apply to future runs; drafts already created stay as
  they are.
- **Stop**: type the reason (required; FAS refuses to stop a template without one) and choose **Stop**. The
  template makes no more drafts.

## Ledgers

The **Ledgers and books** screen shows the books drawn from posted journals. Anyone who may read accounting
reports can open it (Accountant, Chief Accountant, Controller, Auditor). Wherever a journal number appears, you
can select it to open the journal. The screen has eight tabs.

### Trial balance

1. Choose the **Period**. Its status is shown in brackets.
2. Optionally choose a **Fund** and an **Org unit**. With an org unit chosen, tick **Include offices below (cost
   centre)** to include its sub-units.

The table shows each account's **Opening** balance, the period's **Debits** and **Credits**, and the closing
**Debit balance** or **Credit balance**, with totals. A green bar says the trial balance is in balance. A red bar
says "OUT OF BALANCE — report this to the system administrator". Select an account code to open its general
ledger for the period. **Export CSV** downloads the trial balance.

### General ledger

1. Choose the **Account** (required), the **From** and **To** dates and, optionally, the **Fund** and **Org unit**.
2. Choose **Show**.

The ledger starts with the **Opening balance**. Then it lists each posted line with **Date**, **Journal**,
**Particulars**, **Fund**, **Unit**, **Debit**, **Credit** and the running **Balance**, and ends with the totals
and closing balance. Balances show "Dr" or "Cr". At most 20,000 lines are shown; narrow the dates if you see the
warning.

### General journal

The book of original entry: posted journals in date order with their lines.

**Print a book of accounts (BIR)** at the top prints the books the BIR requires (RR 9-2009; RMC 5-2021 Annex B):

- the **General Journal**, **General Ledger**, **Sales Journal** and **Purchase Journal** for a period;
- the **Inventory Book** as of a date;
- the **Audit trail** of a period.

Each shows PCSO's registered name, address and TIN, the software name and version, and who printed it and when. In
the print preview, **Save as CSV** saves the same book as a CSV file with the same header, for the BIR's electronic
copy of the books.

1. Set **From** and **To**. Optionally choose **Fund** and **Type** (manual, imported, system, reversal), and
   type a **Source module**.
2. Choose **Show**. **Print** prints the result.

Each journal shows its date, number, description and source, followed by its lines. Credit lines are indented.
At most 2,000 journals are shown.

### Subsidiary ledgers

1. Choose the **Subledger** type (for example supplier or agent) and, optionally, a **Control account (optional)**,
   the dates and the **Fund**.
2. Choose **Show**.

The summary lists each party's **Reference**, **Opening**, **Debits**, **Credits** and **Closing**. The total row
equals the control account in the general ledger. Click a party to see its detail lines with a running balance.

### Account trend

Shows balances period by period across a fiscal year.

1. Choose the **Fiscal year**, optionally a **Fund** and an **Account and below (optional)**. The account may be a
   summary account; its sub-accounts are included.
2. Under **Show**, choose **Cumulative balance** or **Movement in the period**.
3. Choose **Show**.

### Variance

Compares each account in one period with another period and flags large changes.

1. Set **From** and **To**.
2. Under **Compare with**, choose **Same dates a year earlier**, **The period before**, or **Dates I choose** (then
   fill in **Compare from** and **Compare to**).
3. Under **Compare**, choose **Movement in each period** or **Balance at each period end**.
4. Optionally narrow by **Fund**, **Account type** or **Account and below (optional)**.
5. To flag changes, fill in **Flag changes of at least ₱** and/or **and at least %**. Tick **Flagged only** to hide
   the rest.
6. Choose **Show**. **Print** prints the result.

Amounts are on each account's normal side, so a rise is positive. Flagged rows are shaded and tagged "flagged".
Totals are given per account type.

### Post-closing trial balance

Choose a **Closed fiscal year** and, optionally, a **Fund**. The table shows each account's debit or credit
balance after the year-end closing journal. The bar confirms whether it is in balance and whether income and
expense are closed. If an earlier year was never closed, its income or expense will still show. If no year has
been closed, the tab says so. **Print** prints the result.

### Branches and consolidation

This tab works with the reciprocal accounts between the head office and the branches. An administrator must first
set which accounts are "Due from branches" and "Due to head office" and which org unit types count as branches.
Until then the tab is refused.

Choose a **Report**, the **As of** date and, optionally, a **Fund**. **Print** prints either report.

- **Reciprocal accounts reconciliation**: for each branch, the head office's balance due from the branch beside
  the branch's balance due to the head office, and the **Difference** ("agrees" when it is nil). Under **Entries
  without a counterpart** it lists the entries that appear on one side only, or on both sides with different
  amounts.
- **Consolidated trial balance**: each account's balance for the head office and for each branch, the
  **Eliminations** of the reciprocal accounts, and the **Consolidated** balance. A warning shows if the reciprocal
  accounts do not agree.

#### Post an inter-branch entry

Those with the inter-branch posting right (Accountant, Chief Accountant) see **Inter-branch entry**.

1. Choose **Inter-branch entry**.
2. Fill in **Date**, **Fund**, **Direction** (**Head office to branch** or **Branch to head office**) and
   **Amount**, for example ₱25,000.00.
3. Choose the **Head-office unit** and **Head-office account**, then the **Branch unit** and **Branch account**.
4. Type a **Description** and choose **Post both sides**.

One journal is posted at once, with both sides: the head-office account against "Due from branches", and the
branch account against "Due to head office". The screen shows "Posted journal … , both sides."

> **Note:** The head-office unit must not belong to a branch, and the branch unit must belong to one. The two
> accounts must be active detail accounts and cannot be the reciprocal accounts themselves. This entry posts
> without going through **Approvals**, so check it before you choose **Post both sides**.

## Financial statements

This screen produces the financial statements from statement layouts that have been approved and that carry an
effective date. No layout is built in: PCSO sets them up in the formats PCSO and COA prescribe. Anyone who may
read accounting reports can view statements. The Chief Accountant may propose layouts and the Controller approves
them.

### View a statement

1. Choose the **Statement** and the **Period**.
2. Optionally choose a **Fund** (or **All funds**).
3. Under **Compare with**, choose **This year only** or one to four earlier years. Each earlier year gets its own
   column.
4. **Print** prints the statement.

The heading says whether the amounts are balances as of the period end, year-to-date activity or year-to-date cash
flows, and which layout version was used. If any account with a balance is not included in any line, a warning
lists those accounts so the layout can be corrected.

### Propose a statement layout

1. Choose **New layout**, or select a statement and choose **New version of layout** to start from its latest
   version.
2. For a new layout, fill in **Code**, **Name** and **Basis**: **Balances as of the period end**, **Year-to-date
   activity**, or **Cash flows by counterpart account**. These cannot be changed in a later version.
3. Set **Effective from**.
4. Build the lines. For each line give **No.**, **Label** and **Kind**:
   - **Header**: a heading with no amount.
   - **Accounts**: choose the accounts under **Accounts (with sub-accounts)**. Optionally change the **Amount**
     (opening balance, year's activity, closing balance or cash flow) from the statement's basis.
   - **Total**: list the line numbers to add under **Adds lines**, for example "10, 20".
   - Tick **Show credit as +** for lines whose normal balance is a credit, such as income or liabilities.
5. Use **Add line** and **×** as needed.
6. Fill in **Authority (e.g. COA circular, PCSO memo)** and choose **Submit for approval**.

The Controller approves the layout in **Approvals**. From its effective date it is used for that statement.

> **Note:** Line numbers must be unique and ascending. Each Accounts line needs at least one account. A Total line
> can add only earlier lines. Only one layout per statement can wait for approval at a time, and two approved
> versions cannot start on the same date. Which accounts count as cash for the cash flow statement is set by the
> administrator.

## Chart of accounts

This screen shows PCSO's accounts as they stood on a chosen date, in tree order. Summary accounts are in bold
with their detail accounts beneath. Anyone who may read the chart can open it. Accountants propose new accounts
and changes; the Controller approves them. Nothing takes effect until it is approved, and earlier versions are
kept, never rewritten.

Use **As of** to see the chart on another date and **Find code or title** to search. Each row shows **Code**,
**Title**, **Type**, **Kind** (Detail or Summary, a Control tag with its subledger type, Inactive) and **Since**.
A blue note lists any changes awaiting approval. If the chart is empty, it can be loaded in bulk under
Administration › Imports.

### Add an account

1. Choose **New account**.
2. Fill in **Code**. It may contain letters, digits, "." and "-", and never changes once created.
3. Choose the **Type** (asset, liability, equity, income or expense) and type the **Title / description** (up to
   1,000 characters).
4. Choose the **Parent (summary account)**, or "— top level —". Only summary accounts of the same type are
   offered.
5. Tick **Detail account (takes entries)** for an account that receives postings. Leave it unticked for a summary
   account.
6. Tick **Control account (entries need a subledger reference)** if a subsidiary ledger keeps it, and fill in the
   **Subledger type** (for example SUPPLIER, AGENT, EMPLOYEE).
7. Set **Effective from**, fill in **Reason / authority** and choose **Submit for approval**.

### Change an account

1. Choose **Change** on the account's row.
2. Change the title, parent, the detail and control settings, or untick **Active** to close the account. The code
   and type cannot be changed.
3. Set **Effective from**, fill in **Reason / authority** and choose **Submit for approval**.

> **Note:** A change must take effect after the account's current version started. An account that has postings
> cannot become a summary account, and a summary account with sub-accounts cannot take entries until they are
> moved. An account cannot be placed under itself or one of its own sub-accounts, and must have the same type as
> its parent. Only one change per account can wait for approval at a time.

### See an account's history

Choose **History** on the row. Each version shows **From**, **To**, **Title**, **Parent**, **Status** and the
**Reason** given.

### Choosing accounts on other screens

Wherever a screen asks for an account, you can type part of the code or the title and pick from the list. Each
field offers only the accounts that fit it; for example, journal lines offer detail accounts only, and reports
also offer summary accounts. If nothing fits, the list says "No account in the chart fits this field".

## Cost allocation

Cost allocation spreads a cost pool over other offices and accounts. A cost pool is the balance of one account at
one office, in one fund. Accountants prepare rules and runs. Someone else, normally the Chief Accountant, approves
them, and an approved run posts its journal. Anyone who may read cost allocation can open the screen. It has two
tabs: **Rules** and **Allocation runs**.

### Create an allocation rule

1. On **Rules**, choose **New rule**.
2. Fill in **Code** (up to 30 characters), **Name** and **Fund**.
3. Under **Cost pool**, choose the **Pool account** and the **Office holding the pool**.
4. Under **Basis**, choose **Allocate by**:
   - **Standard ratio**: fixed shares. Give each target a **Share (%)**; the shares must add up to exactly 100%.
   - **Variable figures**: figures entered on each run. Fill in **What the figures are**, for example Headcount.
   - **User-defined criterion**: each office's share is its balance of a **Criterion account** over the run's
     period, for example its salaries.
5. Under the targets, choose each **Office** and the account it is **Charged to**. Use **Add target** as needed.
6. Choose **Submit for approval**.

The rule shows **Waiting for approval** until it is approved in **Approvals**. **View** shows its details and
targets.

> **Note:** A rule has 1 to 200 targets. A target cannot be the cost pool itself, and no office and account pair
> may repeat. All accounts must be active detail accounts. Only one version of a rule can wait for approval at a
> time.

### Replace a rule

An approved rule is not edited. Choose **Replace**, change it and choose **Submit for approval**. The new version
is tagged "Replacement". When it is approved, the old version is shown as **Superseded**.

### Run an allocation

1. On **Allocation runs**, choose **New allocation run**.
2. Choose an approved **Rule** and the **From** and **To** dates.
3. For a variable-figures rule, type each office's figure.
4. Choose **Preview**. The table shows each office's basis, share and amount, and the total allocated.
5. Choose **Submit for approval**.

When the run is approved, its journal is posted. The list then shows the run as **Posted** with its **Journal**
number.

> **Note:** The run allocates the net debit of the pool account at the pool office for the period. It is refused
> if the pool has no debit balance, if the basis adds up to zero, if a criterion account has a credit balance, or
> if the rule already has a run waiting or posted for an overlapping period. If postings change the pool before
> approval, approval is refused ("The cost pool … is now …"). The approver should then reject the run so that you
> can prepare it again.

## Foreign currency

This screen keeps the currencies PCSO deals in, their exchange rates to the peso, and the foreign-currency
balances with their revaluation at period end. The books stay in pesos. Anyone who may read foreign currency can
open it. It has three tabs.

### Exchange rates

The list shows **Date**, **Currency**, **Pesos per unit**, **Source**, **Status**, **Entered by** and **Decided
by**. Filter it by **Currency**.

#### Enter an exchange rate

1. Choose **Enter rate** (Accountant role).
2. Choose the **Currency** and **Rate date**, and type the pesos per one unit, for example 56.10 for one USD.
3. Fill in the **Source**, for example the reference rate PCSO adopts for the day.
4. Choose **Submit for approval**.

The rate shows **Waiting for approval** and is used only after someone else approves it (rate verification,
normally the Chief Accountant). If an approved rate already exists for that date, the new one is tagged
"Correction"; on approval it replaces the old rate, which becomes **Superseded**.

> **Note:** The rate must be positive, with up to 8 decimal places. Only one rate per currency and date can wait for
> approval at a time. The peso always has a rate of 1.

### Balances and revaluation

Choose **As of** and, optionally, a **Fund**. The table lists each foreign-currency balance: **Foreign balance**,
**Carrying amount** in pesos, **Closing rate**, the amount **At closing rate**, and the **Unrealized gain (loss)**.
Accounts the administrator has excluded from revaluation (non-monetary items kept at historical rates) show "Not
revalued". **Print** prints the table. **Revaluations posted** lists the revaluation journals already posted.

#### Post a revaluation

1. Check that every currency has an approved rate on or before the date. A warning lists those that do not.
2. Choose **Post revaluation** (Chief Accountant role).
3. Read the totals and choose **Post**.

One journal is posted at once, without going through **Approvals**. It carries the unrealized gains and losses,
against the accounts set in the posting rules for foreign-exchange revaluation. The screen shows the journal
number.

> **Note:** The button is disabled when nothing needs revaluing or a rate is missing. Posting again on the same
> date finds nothing more to post.

### Currencies

The list shows each currency's **Code**, **Name**, **Decimal places** and **Status**. PHP is marked "Functional
currency".

To add a currency (Accountant role), type the three-letter ISO **Code**, the **Name** and the **Decimal places**,
then choose **Add currency**. Use **Deactivate** to stop offering a currency on new entries, and **Activate** to
offer it again. The peso cannot be deactivated.

## Posting rules

Posting rules tell the system which account each kind of transaction debits or credits, by fund and subtype, from
a given date. Other modules use them when they post. For example, a collection debits the "undeposited
collections" account, and a revaluation credits the "unrealized gain" account. The Chief Accountant proposes
rules and the Controller approves them. Both can open the screen.

The list shows **Event**, **Role**, **Fund** ("any" if not limited), **Subtype**, **Account**, **Effective** dates
and **Status**. Filter it by **Event**. Until a rule exists, any document that needs it is refused with a message
naming the missing rule.

### Add a posting rule

1. Choose **New rule**.
2. In **Event and role**, pick the event and the account role. The list names every event and role the modules
   post with, each with what it is used for (for example "Debit when a receipt is issued; credit when it is
   deposited"). Only for an event of a new module that is not in the list, choose **Other (a new module's event,
   typed in)** and type the **Event type** and **Account role** given by PCSO's setup notes.
3. Optionally limit it to a **Fund** and a **Subtype** (left empty, it applies to any).
4. Choose the **Account**, add a **Description**, set **Effective from** and fill in **Reason / authority**.
5. Choose **Submit for approval**.

### Change a posting rule

Choose **Change** on an approved, open-ended rule, choose the new **Account**, set **Effective from** and give the
reason. Once the new rule is approved, the current rule ends the day before the new one starts, so history is
kept.

> **Note:** The account must be an active detail account on the effective date. A new rule cannot start on or
> before the start of an approved rule for the same event, role, fund and subtype ("history is not rewritten").

## Fiscal periods

The **Fiscal years and periods** screen shows each fiscal year with its periods: twelve monthly periods, plus the
number of adjustment periods set by the administrator. Anyone who may read periods can open it. The Chief
Accountant manages the periods. The Controller approves reopening a hard-closed period and the year-end closing.

A period's status controls what can post into it:

| Status | What can post |
|---|---|
| Future | Nothing yet. |
| Open | Everything. |
| Soft-closed | Postings from other modules stop. Manual journals, imported journals and reversals still post if their approver has the right to post into soft-closed periods. |
| Hard-closed | Nothing. Reopening needs an approved request. |

### Create a fiscal year

1. Choose **New fiscal year**.
2. Type the **Year** and a **Reason**, then choose **Create**.

The year starts on 1 January. All its periods start as **Future**.

### Open, close and reopen a period

On the period's row, choose the move you need:

- **Open**: a Future period becomes Open.
- **Soft-close**: an Open period becomes Soft-closed.
- **Reopen**: a Soft-closed period becomes Open again.
- **Hard-close**: a Soft-closed period becomes Hard-closed.
- **Request reopening**: for a Hard-closed period.

Each move asks for a reason. A hard close takes effect at once and warns that nobody can post afterwards. A
reopening request goes to the Controller in **Approvals**; until it is decided, the period shows "Reopening
requested".

> **Note:** A period cannot be hard-closed while journals dated in it are still draft or awaiting approval. Post,
> reject or cancel them first. A period moves only one step at a time; for example, an Open period must be
> soft-closed before it can be hard-closed.

### Close the fiscal year

1. Hard-close every monthly period, and open an adjustment period to receive the closing journal.
2. Choose **Year-end closing…** beside the year.
3. Type the reason and choose **Submit for approval**.

When the Controller approves, the system posts the closing journal. It brings every income and expense balance to
zero, per fund and office, against the equity account the administrator has set for the purpose. The year then
shows "closed" with the date and accepts no more postings. Check the result under **Ledgers** › **Post-closing
trial balance**.

> **Note:** The request is refused if any monthly period is not hard-closed, no adjustment period is open, any
> journal of the year is still draft or pending, the equity account has not been set (or is not an active detail
> equity account), or a request for the year is already pending.

### Reports on these screens

| Report | Where | What it shows | Output |
|---|---|---|---|
| Journal Entry Voucher | Journal entries › open a journal | One journal with its lines | **Print JEV** |
| Trial balance | Ledgers › Trial balance | Opening, period movements and closing balance per account for a period; by fund and office | Screen, **Export CSV** |
| General ledger | Ledgers › General ledger | One account's posted lines with running balance | Screen |
| General journal | Ledgers › General journal | Posted journals in date order | **Print** |
| Subsidiary ledger | Ledgers › Subsidiary ledgers | Balances per party, with detail | Screen |
| Account trend | Ledgers › Account trend | Balances or movements per period over a year | Screen |
| Variance | Ledgers › Variance | Change per account against a comparison period, with flags | **Print** |
| Post-closing trial balance | Ledgers › Post-closing trial balance | Balances after year-end closing | **Print** |
| Reciprocal accounts reconciliation | Ledgers › Branches and consolidation | Head office against each branch, with unmatched entries | **Print** |
| Consolidated trial balance | Ledgers › Branches and consolidation | Head office, branches, eliminations, consolidated | **Print** |
| Financial statements | Financial statements | Statements from approved layouts, with up to four comparative years | **Print** |
| Foreign-currency balances | Foreign currency › Balances and revaluation | Foreign balances, closing rates and unrealized gain or loss | **Print** |
