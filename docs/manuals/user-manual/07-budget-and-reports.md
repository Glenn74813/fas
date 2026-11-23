# 7. Budget and reports

This part of the menu holds the agency budget and the reports that cut across modules. Budget officers use
**Budget** to prepare the year's budget, follow how it is used, and request changes to it. Budget approvers decide
proposals, amendments and overrides through **Approvals**. Accountants, auditors, managers and other staff use
**Management reports** for the accomplishment report and the cash-flow forecast, and **Ad hoc reports** to build
their own reports from the records they are allowed to read.

## Budget

**Budget** shows the approved budget of a fiscal year per fund, org unit (office) and account, and how much of it
sits in each stage of use. Each peso is in only one stage at a time, so nothing is counted twice. Anyone allowed to
view budgets can open it, for example the Budget Officer, Budget Approver, Accountant, AP Clerk and Auditor. Only
a user allowed to manage budgets (the Budget Officer) sees the buttons that create proposals and amendments.

At the top of the screen, type the **Fiscal year**. Every tab shows that year. The tabs are:

- **Preparation**: budget proposals for the year, phased by month.
- **Utilization**: the budget of each line and how much is pre-committed, committed, actual and disbursed.
- **Amendments**: supplemental budgets, reductions and realignments.
- **Overrides**: requests to go beyond a hard-controlled budget, and their decisions; also where an override is
  requested.
- **Reports**: the budget utilization reports, the revenue budget report and the five-year report.
- **APP vs actual**: the annual procurement plan against what was actually ordered.

> **Note:** Before the budget can control spending, the administrator must set, for each fund, whether budget
> control is hard or soft. The administrator may also set the expense classes (PS, MOOE, CO) used by some
> reports. See the administrator's guide. Until control is set for a fund, documents that charge that fund's
> budget are refused.

### How the budget is used: the stages

Documents in other modules move the budget from one stage to the next as they progress:

| Stage | Moved there by |
|---|---|
| **Pre-committed** | a purchase request (or a requisition, where the administrator has turned this on for the fund) |
| **Committed** | a purchase order |
| **Actual** | the expense being incurred: a matched supplier invoice, delivery or issue of stock, an approved voucher or cash advance |
| **Disbursed** | the payment |

**Available** is the budget less everything in the four stages.

When a document would take more than what is available:

- **Soft control**: the system warns that the budget will be exceeded and asks for a reason. The document goes
  ahead once you give one, and the reason is recorded against the budget line.
- **Hard control**: the system refuses the document with the message "Insufficient budget: … The budget is
  hard-controlled; request an override for this document." It goes ahead only after an override for that
  document, covering the shortfall, has been approved (see **Overrides** below).

Every time a budget is exceeded, by a reason or by an override, it is recorded in the audit trail.

The system finds the budget line that covers a charge from the fiscal year of the document date, the fund, the
nearest account up the chart of accounts that has a budget, and the nearest office up the organization structure.

### Prepare a budget proposal (Preparation tab)

The year's budget is proposed from the planned expenditures and the planned sales and other income per account,
office and fund, phased by month. Once it is approved, the expenditure lines come under budget control and the
revenue lines become the revenue budget.

1. Open **Budget**, type the **Fiscal year** and choose the **Preparation** tab.
2. Choose **New proposal**. The dialog **New budget proposal for FY …** opens.
3. Check the **Title** (it starts as "FY *year* budget") and fill in **Basis (approved sales and expenditure
   plans)**, for example "Board-approved operating plan 2027".
4. For the first line, fill in:
   - **Kind**: **Expenditure** or **Revenue**.
   - **Fund** and **Office**.
   - **Account (expense)** or **Account (income)**: type part of the code or name and choose from the list. Only
     active accounts that can be posted to, and are not control accounts, are listed: expense accounts for an
     expenditure line, income accounts for a revenue line.
   - **Phasing**: how the annual amount is spread over the twelve months (see below).
   - **Annual amount**, for example ₱1,200,000.00.
   - **Basis** of the line, if you wish.
5. Choose **Add line** for each further line. Remove a line with **×**.
6. Choose **Save draft**. The proposal opens, showing each line with its twelve monthly amounts and the totals
   of expenditures and revenue.

**Phasing** choices:

- **Evenly by month**: the annual amount is divided by twelve. Any centavos left over from rounding go to
  December.
- **By percentage**: type the share of each month in the boxes **Jan %** to **Dec %**. The twelve percentages
  must add up to 100, and none may be negative.
- **By month**: type the amount of each month in **Jan** to **Dec**. You may leave **Annual amount** blank, and
  the system takes the sum of the months. If you do fill it in, the months must add up to it exactly.

> **Note:** The system refuses a line when the account is of the wrong kind ("an expenditure is budgeted on an
> EXPENSE account"), when the same account, fund and office appears twice in the proposal, or when that account,
> fund and office already has a budget for the year. A line already budgeted is changed by an amendment, not by
> another proposal. Amounts are in pesos and centavos, never negative.

### Change, submit or cancel a proposal

Choose a proposal in the list to open it. While it is a draft, its preparer sees these buttons:

- **Edit**: opens **Edit budget proposal**. Change the title, basis or lines and choose **Save draft**.
- **Submit for approval**: sends the proposal to the Budget Approver. The system first checks again that no line
  has been budgeted for the year in the meantime. A proposal with no lines cannot be submitted.
- **Cancel proposal**: asks for the reason, then cancels the draft. A cancelled proposal stays in the list with
  the status cancelled.

Only the person who prepared a proposal can edit, submit or cancel it, and only while it is a draft.

**What happens next.** The proposal shows as pending approval. A Budget Approver decides it in **Approvals** (see
chapter 1); the maker of a document never approves it.

- **Approved**: each expenditure line becomes an original budget line with its monthly allotment and is under
  budget control from then on. It shows on the **Utilization** tab. Each revenue line becomes part of the
  revenue budget, which the **Revenue budget against actual** report compares with the income posted. If any line
  cannot be applied (for example, it was budgeted in the meantime), the approval is refused and nothing changes.
- **Returned** or withdrawn: the proposal goes back to draft, so the preparer can correct and submit it again.
  The approver's reason is shown at the top of the proposal.
- **Rejected**: the proposal is closed with the status rejected.

> **Note:** The approved budget can also be loaded in bulk from a file under **Imports** (**Approved budget**),
> which is approved the same way. See the Administration chapter.

### Follow budget utilization (Utilization tab)

1. Choose the **Utilization** tab.
2. Choose a **Fund**, or leave **All funds**.

Each row is one budget line with the columns **Fund**, **Org unit**, **Account**, **Control** (hard, soft, or
not set), **Budget** (original budget plus approved amendments), **Pre-committed**, **Committed**, **Actual**,
**Disbursed**, **Available** and **Used** (the share of the budget already in any stage). A negative
**Available** is shown in red. The **Totals** row adds up every column. The figures are as of today, or as of
the last day of the year for a past year.

If the year has no budget, the screen says "No budget for this year. Load the approved budget under Imports
(Approved budget)."

**See the history of a line.** Choose a row. The dialog **Budget ledger** lists every entry on the line: the
**Date**, the **Entry** (original, amendment or movement), the **Movement** from one stage to another, the
**Document** that caused it, the **Amount** and a **Note**. The note shows "exceeded" with the reason given
under soft control, or "exceeded (override)" when an approved override was used. Choose **Close** to return.

### Request a budget amendment (Amendments tab)

Every change to an approved budget is an amendment. Nothing is edited in place. There are three kinds:

- **Supplemental (adds)**: every line adds budget.
- **Reduction (subtracts)**: every line takes budget away.
- **Realignment (nets to zero per fund)**: moves budget between lines. Within each fund, the increases and
  decreases must add up to zero.

1. Choose the **Amendments** tab and then **Request amendment**. The dialog **Budget amendment — FY …** opens.
2. Choose the **Kind**.
3. Fill in **Authority (e.g. board resolution)**, for example "Board Resolution No. 123, s. 2026".
4. On each line choose the **Fund**, **Org unit** and **Account**, and type the **Change (+/−)**: a positive
   amount to add, a negative amount (for example −250,000.00) to take away. Choose **Add line** for more lines.
   A new line copies the fund and org unit of the line above it.
5. Type the **Reason**. It is required.
6. Choose **Submit for approval**.

The amendment appears in the list with the status pending approval. The list shows **Requested**, **Kind**,
**Authority**, **Reason**, **Lines** and **Status**.

> **Note:** A change cannot be zero or have more than two decimal places. A supplemental budget may only add and a
> reduction may only subtract. A decrease needs an existing budget line, and it cannot take the line below what
> it has already used (pre-committed, committed, actual or disbursed). An increase on an account, fund and office
> with no budget line yet creates the line when the amendment is approved.

**What happens next.** A Budget Approver decides the amendment in **Approvals**. Choosing it there opens this
tab.

- **Approved**: the system checks again that every decrease still fits, because the line may have been used
  since the request. If it still fits, the change is applied, the amendment shows as applied, and it appears on
  the line's **Budget ledger**. If it no longer fits, the approval is refused with "The amendment no longer fits
  the budget" and nothing changes.
- **Returned** or **rejected**: the amendment shows as rejected. To try again, request a new amendment.
- Withdrawn: the amendment shows as withdrawn.

### Request and follow budget overrides (Overrides tab)

An override lets one document go beyond a hard-controlled budget by a stated amount. It is requested by a user
allowed to request budget overrides (for example the Accountant or the AP Clerk) for one document, with the
amount of the excess and a reason. A Budget Approver decides it in **Approvals**; choosing it there opens this
tab.

**Request an override.** You can request it from the document itself: the voucher, purchase request, purchase
order and requisition screens show **Request budget override…** under their hard-control warning (see the Payables
and the Supply and property chapters). Or, from this tab:

1. Choose **Request override**. The **Request budget override** dialog opens.
2. Choose the **Document type**: **Voucher**, **Purchase request**, **Purchase order** or **Requisition**.
3. Choose the **Document**. Only documents still waiting for their budget check are offered: vouchers awaiting
   approval (a voucher must be submitted first, so that it has its number), draft or pending purchase requests and
   purchase orders, and draft requisitions. If there is none, the field says "No document of this type is waiting
   for its budget check."
4. Choose the **Budget line**. Lines over the budget are offered first, each with the amount it is short by.
5. Check the **Amount beyond the budget**. It starts at the shortfall; you may change it.
6. Enter **Why the budget must be exceeded** (required).
7. Choose **Submit for approval**.

The **Request override** button is shown only to users allowed to request budget overrides. On a document, other
users see "Ask the accounting staff to request a budget override for this document (Budget › Overrides)."

**Follow overrides.** The tab lists the override requests of the **Fiscal year** chosen at the top of the screen
(an override counts in the year it was requested), with **Requested**, **Document**, **Budget line**, **Excess**, **Available
then** (what was available when it was requested), **Reason**, **Requested by**, **Decided by** and **Status**:

- **pending approval**: waiting for the Budget Approver.
- **approved**: the document can now go ahead, once, for up to the approved excess. The override is tied to that
  one document and budget line.
- **used**: the document has gone ahead using the override.
- **rejected** (also when returned) or **withdrawn**: the document stays blocked.

If no override was requested in the year, the tab says "No overrides requested in FY …".

The vouchers, purchase requests, purchase orders and requisitions screens warn before submission or approval when a
hard-controlled budget is short and no override has been approved.

### Reports on this screen (Reports tab)

1. Choose the **Reports** tab.
2. Choose the **Report** and fill in the choices that appear for it (below).
3. Choose a **Fund**, or **All**.
4. Choose **Print** to print the report (see chapter 1).

The **utilization reports** all have the columns **Annual budget**, **Allotment** (the budget of the months
chosen: the approved monthly phasing, or the annual budget spread evenly, plus amendments in the month they took
effect), **Obligations** (committed, actual or paid in the months), **Utilized** (actual or paid in the months),
**Disbursed**, **Utilized to date** (from January), **Balance** (annual budget less utilized to date) and **%**
(utilized to date as a share of the annual budget), with a **Total** row.

- **Monthly Budget Utilization**: one **Month**, by fund and account.
- **Cumulative Budget Utilization**: January **Through month**, by fund and account.
- **Registry of Budget Utilization (PS, MOOE, CO)**: January through the month, by fund and expense class,
  Personnel Services, MOOE and Capital Outlay only.
- **Budget Monitoring per Item (MOOE, CO)**: January through the month, by fund, expense class and account, MOOE
  and Capital Outlay only.
- **Comparative report (all funds)**: January through the month, by expense class and fund.
- **Ad hoc**: choose a **From month**, a **Through month** and one or more **Group by** values (fund, office,
  account, class).

Two more reports:

- **Revenue budget against actual**: for one **Month**, per fund and income account: **Annual budget**, **Month
  budget**, **Month actual** (income posted), **Variance** (actual less budget) and **Year to date** income.
- **Five years per account**: per fund and account, **FY … budget / used** for the three years before the chosen
  year, the year itself and the next year. Type an **Account (prefix)** to limit it, for example 502 for every
  account starting with 502. A dash means there was no budget that year.

> **Note:** Expense classes come from a setting the administrator keeps (account code prefixes for PS, MOOE and
> CO). Without it, the reports grouped by class show every account as unclassified, and the screen says so.

### Compare the procurement plan with actual orders (APP vs actual tab)

1. Choose the **APP vs actual** tab.
2. Choose a **Fund**, or **All**.

The plan is the annual procurement plan uploaded under **Imports** (**Annual procurement plan**); the actual is
what the year's approved purchase orders ordered. The columns are **Fund · office**, **Item**, **Mode ·
schedule**, **Planned qty**, **Planned cost**, **Ordered qty**, **Ordered**, **Variance** and **Status**:

- **within plan**: ordered for no more than planned.
- **over plan**: ordered for more than planned.
- **not yet procured**: planned, nothing ordered yet.
- **not in plan**: ordered, but the item is not in the plan.

The last row gives the planned total, what was ordered against the plan, and what was ordered outside it.

## Management reports

**Management reports** gives the reports that cover the whole system. It can be opened by users allowed to view
the accomplishment report, for example the Accountant, Chief Accountant, Controller, Treasurer and Auditor. It
has two tabs: **Accomplishment report** and **Cash-flow forecast**.

### Run the accomplishment report

The accomplishment report shows what every module did in a period, gathered from each module: Journal entries
and ledgers, Financial statements, Cash management, Checks, Accounts payable, Procurement, Inventory, Property,
Billing, Receivables and Budget. Each section lists its activities with a **Number** and, where it applies, an
**Amount**.

1. Open **Management reports**. The **Accomplishment report** tab opens.
2. Choose the **Period**: **Month**, **Quarter**, **Semester**, **Year** or **Dates**.
3. For a month, quarter, semester or year, choose a month in **Containing**. The report covers the whole period
   that contains that month. For example, a **Quarter** containing August 2026 covers 1 July to 30 September 2026.
   For **Dates**, fill in **From** and **To**.
4. Choose a **Fund**, or leave **All funds**.
5. The report appears under the heading **Accomplishment report · *from* – *to***. Choose **Print** to print it.

> **Note:** A report covers at most one year. **From** must not be after **To**.

### Run the cash-flow forecast

The forecast starts from the book balance of each fund's bank accounts and adds, period by period, the
receipts expected (open orders of payment, unpaid bills by their due date, and agents' open receivables) and the
payments expected (approved vouchers not yet being paid). Items already overdue fall in the first period. Only
open documents are counted: the forecast does not guess collections that nobody has billed yet.

1. Choose the **Cash-flow forecast** tab.
2. Choose a **Fund**, or leave **All funds**.
3. In **By**, choose **Week** or **Month**. The first period starts today; a week ends on a Sunday, a month on
   its last day.
4. Choose **Periods ahead**: 4, 8, 12 or 26.

For each fund the screen shows its **bank balance**, then a table with **Period**, **Opening**, **Receipts
expected**, **Payments expected** and **Closing**. A negative closing balance is shown in red, and a warning says
"Cash runs short in the period starting …". A **Later** row adds up the receipts and payments expected after the
last period. A second table lists each expected item: **Expected** date (marked "overdue" where it applies),
**In / out**, **Source**, **Reference**, **From / to** and **Amount**. Choose **Print** to print the forecast.

## Ad hoc reports

**Ad hoc reports** lets you build your own report: choose a set of records, the columns to show or summarise,
filters and a period, then run it, view it as a table, pivot table or chart, export it to CSV, print it and save
it for later or for others. Any user allowed to run ad hoc reports can open it, and many roles may. You only see
the sets of records you are also allowed to read in their own module.

The sets of records (**Records**) are:

| Records | One row is | Period by |
|---|---|---|
| **Accounts payable: disbursement vouchers** | one disbursement voucher: payee, fund, office, amounts, status and dates | DV date |
| **Accounts receivable: agents' receivables** | one amount an agent owes for a business day, fund and category, with what is still open | business date |
| **General ledger: posted journal lines** | one line of a posted journal: account, fund, office, debit and credit | posting date |
| **Property: the property register** | one registered piece of property: class, office, status, cost, depreciation and book value | acquisition date |

### Build and run a report

1. Open **Ad hoc reports** and choose the **Records**. A short description of the records appears, and the
   builder opens with a starting set of columns.
2. Under **Period**, fill in **From** and **To**. The period applies to the date shown in brackets, for example
   "Period (dv date)". It starts as 1 January of this year to today.
3. Under **Columns**, set each column:
   - Choose the field, for example **Supplier** or **Net amount**. Choose **Number of records** for a column that
     counts records.
   - Next to the field, leave **Show** to list the value, or choose a summary: **Total**, **Average**,
     **Lowest**, **Highest** or **Count** for amounts; **Earliest**, **Latest** or **Count** for dates; **Count**
     for other fields.
   - For a date column without a summary, choose **By day**, **By month**, **By quarter** or **By year**.
   - Use **↑** and **↓** to move a column and **×** to remove it. Choose **Add column** to add one.
4. Under **Filters**, choose **Add filter** for each condition. Choose the field, the condition, and the value.
   The conditions depend on the field: for text, for example **is**, **is not**, **is one of**, **is none of**,
   **contains**, **starts with**, **is blank**, **is not blank**; for amounts, **more than**, **at least**,
   **less than**, **at most**, **between**; for dates, **is on**, **on or after**, **on or before**,
   **between**. For **is one of** and **is none of**, type the values separated by commas, or tick them from the
   list where the field has fixed choices (such as **Status**). With no filters, the screen says "Every record in
   the period."
5. Choose **Run report**.

**Grouping and summaries.** As soon as one column has a summary, the report is grouped: each column without a
summary becomes a group, and the summaries are worked out per group. The screen reminds you: "columns without a
summary group the report". For example, to see the total paid per supplier per month, choose **Supplier**
(**Group by**), **Payment date** (**Group by**, **By month**) and **Net amount** (**Total**).

**The result.** The heading shows the records and the period, then how many records or groups there are. A
**Total** row adds up the amounts and counts. Choose a column heading to sort by it; choose it again to reverse
the order. If nothing matches, the table says "Nothing matches."

> **Note:** A report has 1 to 20 columns and at most 20 filters; one filter takes at most 100 values. The period
> is at most 5 years (100 years for the property register). The screen shows at most 5,000 rows; when there are
> more, it says so: narrow the period or add filters. The totals always cover every row.

### View a summary as a pivot table or chart

When the report is grouped and has a total or count, buttons appear above the result:

- **Table**: the result as rows.
- **Pivot** (when there are at least two group columns): one group column goes **Across**, the others stay down,
  and the chosen **Value** fills the cells, with row and column totals. When there are more than 24 values
  across, the smaller ones are added under "Other".
- **Chart**: a bar chart of the chosen **Value** **By** one group column, largest first. Past 12 bars the rest are
  added under "Others".

### Export, print and save

- **Export CSV** downloads the report as a CSV file that a spreadsheet opens, with up to 50,000 rows and the
  **Total** row. You do not need to run the report first; the export uses the columns, filters and period on the
  screen. When the report has more rows than the limit, the file holds the first 50,000 and its last line says
  "Only the first 50,000 rows are included; narrow the filters to export the rest". Every export is recorded in
  the audit trail with the records, the period and the number of rows.
- **Print** prints the result shown (see chapter 1). It is available after you run the report.
- **Save…** (on your own report) or **Save as…** (on a new report or on someone else's) opens the save dialog:
  1. Type the **Name**. You cannot have two reports with the same name.
  2. If you are allowed to share reports (for example the Chief Accountant, Controller, AP Department Manager or
     AR Supervisor), tick **Share with others who may read these records**.
  3. Choose **Save**. On your own report, **Save as new** keeps the old report and saves a new one.

  The period is not saved; it is chosen each time the report is run. Each save is kept as a version. A saved
  report keeps its records; to use other records, start a new report.

### Open, look up versions of, or remove a saved report

The **Saved reports** list shows your own reports and the reports others have shared, for the records you may
read. It shows the **Name** (with "shared" where it is shared), **Records**, **Owner** ("You" for your own),
**Version** and **Saved** date.

- **Open** loads the report into the builder ("Editing *name* (version *n*)"). Set the period and choose **Run
  report**. If it is someone else's report, you can change it on screen and save your own copy with **Save as…**;
  only the owner can change the original.
- **History** opens ***name*: saved versions**: each **Version**, its **Name**, who saved it (**Saved by**) and
  when (**Saved**). Choose **Open** to load an earlier version. Saving it then creates a new version; the older
  versions are kept.
- **Remove** (your own reports only) takes the report out of the lists. Its versions stay on record.
- **Start over** clears the builder back to the starting columns of the chosen records.
