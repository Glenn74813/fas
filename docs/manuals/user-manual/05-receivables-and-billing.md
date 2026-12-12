# 5. Receivables and billing

This part of the menu covers money owed to PCSO and its collection. **Accounts receivable** keeps what sales agents owe
for their sales and applies the banks' remittance reports against it. **Employee receivables** keeps cash advances to
officers and employees until they are liquidated. **Revenue allocation** splits uploaded sales over the Prize, Charity
and Operating Funds. **Billing and e-invoices** prepares bills to customers, records their payments and issues
e-invoices and e-acknowledgement receipts. The main users are Accounts Receivable Accountants and Supervisors, Revenue
Accountants, Billing Officers and Billing Supervisors. Accountants, the Chief Accountant, the Treasurer and auditors
read these screens and approve some of the documents.

Every request made on these screens that needs approval goes to the approver's **Approvals** list. The approver is
never the person who made the request. Approving, returning and rejecting work the same way everywhere (see
chapter 1).

## Accounts receivable

This screen shows what each agent owes for its sales, by fund. It also shows the remittances the banks reported and how
they were applied, and the transfer of collected money to each fund's own bank account. Anyone allowed to view agents,
receivables and remittances can open it: Accounts Receivable Accountants and Supervisors, Revenue Accountants, the
Chief Accountant, the Treasurer and auditors. It has ten tabs: **Agents**, **AR balance**, **Aging**, **Remittances**,
**Exceptions**, **Transfers to funds**, **Write-offs**, **Penalties and fees**, **Letters** and **Collection cases**.
Users who may upload agents or remittances also see the **Upload agents or remittances** button in the page header.
It opens the **Imports** screen under Administration.

### Upload the agent master file or a remittance report
1. Choose **Upload agents or remittances**.
2. On the **Imports** screen, choose **Agent master file** to load agents, or **Agent remittances (e-payment / ONCOLL)**
   to load a bank's remittance report. Upload the file there.
3. The file is checked row by row. A remittance row is refused if its bank account is unknown or closed, if its amount
   is not positive, or if it is dated in the future.
4. A second person approves the upload through **Approvals**. The Accounts Receivable Supervisor approves both agent
   uploads and remittance uploads. Only approved files are loaded.

When a remittance file is loaded, each remittance is matched to its agent by agency code:
- A remittance equal to the agent's amount due clears the agent's open items. It shows as **applied, exact**.
- A short or excess remittance is distributed over the funds only by the rule PCSO has approved for this. Until that
  rule is approved, the remittance waits and shows as **waiting for rule**.
- A remittance from an agency code that is not in the master file shows as **agency unknown**.

Remittances that wait or are unknown appear on the **Exceptions** tab.

> **Note:** How short and excess remittances are distributed (pro rata, oldest first, or by fund priority), and which
> fund keeps an agent's excess, is a setting the administrator sets after PCSO approves it. It is not decided on this
> screen.

### Agents tab: keep agents
1. Open the **Agents** tab. To find agents, use **Search code or name**, **Area code**, **Region code** or **Branch code**.
2. To add an agent, choose **New agent**. To change one, choose **Edit** on its row.
3. Fill in **Agency code**, **Agency name**, **Branch** and **Agent type** (for example, individual or corporation).
   These are required. You can also fill in **Bond** (**Cash bond** or **Surety bond**), **Bond amount**,
   **Bond expiry**, **Insurance claims amount**, **Agency agreement expiry**, **Address**, **Email** and
   **Contact number**.
4. Choose **Save**.

The agency code cannot be changed after the agent is saved. It may contain letters, digits, ".", "-" or "_", up to 30
characters. The **Branch** list shows only organization units of type Branch. If it is empty, a branch must first be
added under **Organization structure**. When you edit an agent, turn **Active** off to stop using it. Sales for an
inactive agency are refused. The table marks an expired bond or agency agreement with **expired**.

Only an Accounts Receivable Accountant (or another role allowed to manage agents) sees **New agent** and **Edit**.

### Look up an agent's subsidiary ledger
1. On the **Agents** tab, choose **Ledger** on the agent's row.
2. Set **From** and **To**. The ledger shows the **Opening balance**, then each entry with **Date**, **Entry**,
   **Reference**, **Due**, **Paid** and **Balance**, and ends with the **Closing balance**.
3. If the agent remitted more than it owed, the excess is shown below the table as the agent's credit.

### Request the write-off of a residual balance
Only a small leftover balance, up to the threshold PCSO has approved, can be written off. A rounding difference is a
typical example.
1. Open the agent's **Ledger** and choose **Write off residual balance…**.
2. Enter the reason and choose **Submit for approval**. The message "Write-off submitted for approval." appears.
3. The Accounts Receivable Supervisor approves it through **Approvals**. On approval, the balance is posted as written
   off. The **Write-offs** tab shows the request as **pending**, then **posted**, **rejected** or **withdrawn**.

> **Note:** The request is refused in these cases:
> - PCSO has not approved a write-off threshold.
> - The agency has no open balance.
> - The balance is above the threshold. The message says it "must be collected".
> - A write-off for the agency is already waiting for approval.
>
> If the agent's balance changes before approval, the approval fails with "The agency's open balance changed since
> the request; request it again".

### AR balance tab
This tab shows what is still owed for sales up to the date in **Sales up to**. It gives totals **By game**, **By area**
and **By fund**, and the **Total open**. Below the totals is one row per agency, game, fund and category, with the
**Open** amount.

### Aging tab
Set **As of** and **Buckets (days)**: the upper limits of the age groups, separated by commas, for example
`30,60,90`. Open receivables are aged by the number of days since their sales date. Each agency gets one row, with
a column per bucket and a **Total**. The last row holds the overall totals.

### Remittances tab: daily monitoring
Choose a **Remittance date**. The first table, **Daily monitoring: amount due against actual bank remittance**, shows
**Bank**, **Agency no.**, **Agency name**, **Amount due**, **Bank remittance** and **Shortage (overage)**. A
shortage is shown as is. An overage is shown in parentheses, for example (₱1,250.00). The second table,
**Remittances and how they were applied**, lists every remittance of that date with its status, for example
**applied, exact**, **agency unknown**, **waiting for rule** or **held**.

### Exceptions tab: resolve remittances not yet applied
This tab lists every remittance not yet applied: unknown agencies, remittances waiting for PCSO's rule, and held
remittances. Users who may upload remittances can act on them:
- **Assign agency** (for **agency unknown**, for example when the bank mistyped the code): enter
  **Agency code it belongs to** and **Why (kept in the audit log)**, then choose **Assign and apply**.
- **Apply**: tries again to apply the remittance, for example once PCSO's rule has been approved. Use it also to
  release a held remittance.
- **Hold**: puts an irregular remittance on hold. You must give the reason. A held remittance is not applied until
  someone applies it again.

### Transfers to funds tab: transfer collected money to a fund's account
1. Choose the **Collecting account**. For each fund, the table shows **Allocated from remittances**, **Transferred**,
   **Awaiting approval** and **May still be transferred**.
2. Choose **Transfer…** on the fund's row.
3. Choose the fund's own bank account, then check the **Amount** (at most what may still be transferred), the
   **Transfer date** and the **Bank reference**.
4. Choose **Submit for approval**.

The Treasurer approves the transfer through **Approvals**. On approval it is posted, and the **Transfers** table shows
it as **posted**. Otherwise it shows **rejected** or **withdrawn**.

> **Note:** The destination must be a different account, and both accounts must be active. You cannot transfer more
> than the fund's collections in that account that are not yet transferred. This is checked again at approval.

### Penalties and fees tab
The **Rules in force** table lists the penalty and fee rules PCSO has approved. If there are none, the table says
"PCSO has not approved penalty or fee rules yet." A penalty or fee becomes an open receivable of the agent. Remittances
pay it like any other amount owed.

**Assess penalties on overdue balances** (Accounts Receivable Accountant):
1. Under **Penalties due**, set **As of**. The table lists each overdue item with the **Rule** that applies and the
   **Charge**.
2. Choose **Assess** (the button shows the total). The penalties are charged and posted at once, without a separate
   approval. A penalty already charged is never charged again. You cannot assess penalties for a future date.

**Charge a fee to an agent:**
1. Under **Fees**, choose **Charge a fee…**.
2. Choose the **Agency** and the **Fee**. If the fee has no fixed amount, enter the **Amount**. Enter the **Reason**.
3. Choose **Submit for approval**. The Accounts Receivable Supervisor approves it through **Approvals**.

### Letters tab: dunning and demand letters
Letters are written from templates PCSO has approved. You draft letters in a batch and review it, discarding any
letters you do not want. A supervisor must authorize the batch before it is released. Each letter gets its number on
release.

**Draft dunning letters:**
1. Choose **To** (**Agents** or **Employees**) and **As of**, then choose **Draft dunning letters**.
2. A letter is drafted for every debtor whose oldest debt has reached a template's age. A letter already sent for the
   same debt is not drafted again.

**Draft demand letters:**
1. Choose **Draft demand letters…**.
2. Choose the **Template**. You can narrow the debtors with **Owing at least**, **Oldest debt from** and **to**, and
   **Under org unit (code)**. Leave a field blank to include everyone.
3. Choose **Draft**.

**Review and release a batch:**
1. Choose **Open** on the batch. Choose **Read** to see a letter, or **Discard** to remove a letter from the draft.
2. Choose **Submit for release**. The batch shows **pending release** and the message "Waiting for release
   authorization under Approvals."
3. The Accounts Receivable Supervisor authorizes the release through **Approvals**. The letters are numbered and show
   **released**. Choose **Print** on a released letter to print it.

> **Note:** If no debtor needs a letter on the terms you chose, or every letter in the batch was discarded, nothing is
> drafted or submitted.

### Collection cases tab
A collection case records what was done to collect from one agent or employee.
1. Choose **Open a case**. Choose the **Debtor** (**Agent** or **Employee**), enter the **Agency code** or
   **Employee number**, and choose **Open**. Only one case per debtor can be open at a time.
2. In the case, under **Record an activity**, choose the **Activity** (**Call**, **Visit**, **Letter**,
   **Payment arrangement**, **Other**). Then fill in the **Date**, and the **Amount** and
   **Reference (e.g. writ no.)** if they apply. **Notes** are required. You can add a **Supporting document**.
3. Choose **Record**. The activity is added to the table. Letters released to the debtor are listed below it.
4. To close the case, choose **Close case…** and give the reason, for example "paid in full".

> **Note:** **Wage garnishment**, **Bank garnishment** and **Endorse for legal action** appear only to users
> authorized for legal recovery, such as the Accounts Receivable Supervisor. Endorsing a case for legal action changes
> its status to **under legal action**. After that, only an authorized user can close it. An activity cannot be dated in
> the future.

### Reports on this screen
- **Agent's subsidiary ledger** (Agents tab, **Ledger**): sales due, remittances applied and write-offs, for a date range.
- **AR balance**: open receivables up to a date, by game, area and fund.
- **Aging of receivables** (Aging tab): open receivables by age, with bucket limits you choose.
- **Remittance monitoring** (Remittances tab): amount due, bank remittance and shortage (overage) per agency for a day.
- **Remittance exceptions** (Exceptions tab): remittances not yet applied, for follow-up.

None of these has a CSV export. Use your browser's print to print them (see chapter 1).

## Employee receivables

This screen keeps cash advances to officers and employees. An advance is paid through a disbursement voucher. It is
then liquidated with supporting receipts and any cash refunded, after approval. Accounts Receivable Accountants, who
keep employee debtors, can open the screen, and so can those who approve liquidations: the Accounts Receivable
Supervisor and the Chief Accountant. Users who may read receivables, such as auditors, can also open it to view the
advances, employees, schedule and statements; they see no buttons that change anything. It has four tabs: **Cash
advances**, **Employees**, **Schedule** and **Overdue statements**.

### Employees tab: record an employee
Employees are kept here until PCSO's HRIS employee master is connected. To receive a cash advance, an employee needs
a payee record in the supplier master (see **Suppliers**, chapter 4).
1. Choose **New employee**, or **Edit** on the employee's row.
2. Fill in **Employee number**, **Name** and **Office** (required), and **Position** and **Email** if known. Choose
   the **Employment**: **Plantilla**, **Contract of service** or **Job order**. Contract-of-service and job-order
   workers sign a letter of undertaking for the property issued to them (chapter 6).
3. Choose the **Payee record (supplier master)**.
4. You can also link the employee to a sign-in: type their sign-in name in **FAS sign-in** and choose **Find**. The
   employee can then see their own property accountability. Choose **Unlink** to remove the link.
5. Choose **Save**. When editing, turn **Active** off for an employee who has left.

The employee number cannot be changed later, and it must not already be recorded. A sign-in can be linked to only one
employee.

Choose **Ledger** on an employee's row to see the **Receivable ledger**. It shows advances granted, expenses
liquidated and cash refunded, with the running **Balance**.

### Request a cash advance
1. On the **Cash advances** tab, choose **New cash advance**.
2. Choose the **Employee**. Employees without a payee record are listed but cannot be chosen.
3. Fill in **Fund**, **Purpose**, **Amount** and **Liquidate by**, then choose **Submit**.

The advance gets its number at once. A disbursement voucher to the employee is submitted for approval in
**Accounts payable** (chapter 4). Until the voucher is paid, the advance shows **voucher not yet paid**, and its
**Voucher** button opens the voucher. Once the voucher is paid, the advance is **outstanding**. After the
**Liquidate by** date it shows how many days it is overdue. If the voucher is withdrawn, the advance is cancelled and
its number is voided.

> **Note:** The employee must be active and have a payee record. The amount must be positive, and the
> **Liquidate by** date must be today or later.

### Liquidate a cash advance (expenses and refund)
1. On an outstanding advance, choose **Liquidate…**. The dialog shows the unliquidated amount and what this
   liquidation accounts for.
2. For each expense, fill in the **Expense account**, **Description**, **Receipt / invoice no.** and **Amount**.
   Choose **Add expense** for more lines.
3. If the employee returned cash, enter **Cash refunded** and the **Refund receipt no.**.
4. If an expense goes over a budget line that has a soft control, explain why in
   **Reason if an expense exceeds a soft-controlled budget**.
5. Choose **Submit for approval**. The advance shows **liquidation awaiting approval**.

The Accounts Receivable Supervisor or the Chief Accountant approves the liquidation through **Approvals**. On
approval, the expenses are charged to the budget and posted, the refund is recorded, and the advance's unliquidated
amount goes down. When nothing is left, it shows **liquidated**.

> **Note:** Each expense line needs a postable, active expense account (not a control account), a positive amount and
> a receipt or invoice number. A refund needs its receipt number. Expenses and refund together cannot exceed the
> unliquidated amount. Claim any excess through a separate voucher. Only one liquidation of an advance can wait for
> approval at a time.

### Schedule tab: unliquidated and overdue advances
Set **As of**. The tab shows the totals **Unliquidated** and **Past due**, then every unliquidated advance. Each row
shows **Employee**, **Office**, **No.**, **Granted**, **Liquidate by**, **Amount**, **Liquidated**, **Refunded**,
**Unliquidated** and **Days overdue**.

To follow up overdue advances, print the statements on the **Overdue statements** tab (below), draft dunning or
demand letters to **Employees** on the **Letters** tab of **Accounts receivable**, or open a collection case for the
employee there.

### Overdue statements tab: print statements of overdue cash advances
1. Open the **Overdue statements** tab.
2. Set **As of**, and choose an **Office** to limit the statements to one office, or keep **All offices**.
3. One statement appears for each employee with an advance past its **Liquidate by** date, headed "Statement of
   overdue cash advances as of …" with the employee's number, name, position and office. It lists each overdue
   advance with **No.**, **Granted**, **Liquidate by**, **Amount**, **Liquidated**, **Refunded**, **Unliquidated**
   and **Days overdue**, and ends with the **Total unliquidated** and the age of the oldest.
4. Choose **Print**. Each statement prints on its own page, to hand to the employee or their office.

If no advance is overdue, the tab says "No employee has an overdue cash advance as of …" and **Print** is not
available.

### Reports on this screen
- **Schedule of unliquidated cash advances** (Schedule tab): outstanding advances per employee with days overdue.
- **Employee receivable ledger** (Employees tab, **Ledger**): advances, liquidations and refunds of one employee.
- **Statements of overdue cash advances** (Overdue statements tab): one statement per employee with overdue
  advances, by office, printable with **Print**.

## Revenue allocation

This screen shows how uploaded sales are split over the Prize, Charity and Operating Funds. The split uses the ratios
approved for each game on the sales date. The sales are posted by branch, together with each agent's receivable.
Revenue Accountants, Accounts Receivable Supervisors, the Chief Accountant and auditors can open it. It has five tabs:
**Allocation**, **Advance sales**, **Games and ratios**, **Forfeitures** and **Recalculations**.

### Upload sales
1. Choose **Upload sales** (Revenue Accountant). This opens the **Imports** screen. Choose
   **Sales (drawn and advance)** and upload the file. Each row holds the sales date, draw date, game, agency, gross
   sales and, if any, the agent's deductions and net amount due.
2. The Accounts Receivable Supervisor approves the upload through **Approvals**.
3. On approval, the whole file is allocated and posted, or none of it is. Each agent's receivable is recorded by fund
   at the same time.

A row is refused if any of these applies:
- The game is unknown or inactive.
- The agency is not in the agent master file, or is inactive.
- The draw date is before the sales date, or the sales date is in the future.
- The amounts are not positive, or the deductions are more than the gross.
- The net amount due given is not gross less deductions.
- No ratios are approved for the game on the sales date.

A row already loaded (same agency, game, sales date and draw date) is not loaded twice. Prizes won and prize claims are
uploaded the same way, as **Prizes won** and **Prize claims**.

### Allocation tab
Set **Sales from** and **to**, choose **By** (**Area**, **Region** or **Branch**), and choose **Sales** (**All**,
**Drawn** or **Advance**). The chips at the top show the gross by fund and a reconciliation:
- **Reconciled** means every sales line was allocated in full.
- **Not reconciled** shows the sales, the amount allocated and how many lines are not posted.

The table shows, per row, the **Game**, **Sales** type, **Fund**, **Category**, **Gross share**, **Deductions** and
**Net due**.

### Advance sales tab: recognize drawn advance sales
Sales for a draw later than the sales date are advance sales. They are held until their draw is held.
1. Set **Sold from** and **to** to list them. The tab shows how many are waiting for their draw, and their total.
2. Set **Recognize draws up to** (today or earlier) and choose **Recognize drawn advance sales** (Revenue Accountant).
3. The advance sales whose draw has been held are recognized as revenue. The message shows how many sales were
   recognized and their total. Each one's status changes from **waiting for draw** to **recognized** with the date.

### Games and ratios tab
The table lists each game with its **Product line**, the **Ratios in force today** and who bears the deductions. A
game with **no approved ratios** takes no part in allocation.
1. To add a game, choose **New game** (Revenue Accountant). Fill in **Code**, **Name** and **Product line**, then
   choose **Save**. The code is used in sales files and in the ratios, and it cannot be changed.
2. To change a game, choose **Edit**. Turn **Active (accepts new sales)** off to stop new sales for it.

> **Note:** Ratios are not entered on this screen. They are a setting that one person changes under **Configuration**
> and another person approves. Each version keeps its effective date. The ratios of a game must add up to 100%.

### Forfeitures tab
Set **As of**. The tab lists prizes still unclaimed after the claim period PCSO approved. The chips show the total
**Forfeited**, the forfeited amount by game, and what is **Still claimable**. For each prize, the table shows
**Prize**, **Game**, **Draw**, **Tier**, **Branch**, **Forfeited on** and **Amount**. A claim uploaded after the claim
period is refused, because the prize is forfeited.

> **Note:** This tab is a report only. PCSO has yet to confirm how forfeited prizes are accounted for, so nothing is
> posted from it.

### Recalculations tab: recalculate posted allocation
Posted allocation is never edited. If corrected ratios are approved for a past date, the sales of that date are
recalculated through a request that someone else approves.
1. Choose **Recalculate** (Revenue Accountant).
2. Choose the **Game**, the **Sales date** and **Post the differences on**, then choose **Preview**.
3. The preview shows how many sales lines are split anew, and from which ratios. For each fund it shows the
   **Ratio** before and after, the **Share before**, the **Share after** and the **Difference**.
4. Enter the **Reason and authority**, for example the Board resolution or memo that corrected the ratios. Choose
   **Submit for approval**.
5. The Accounts Receivable Supervisor approves it through **Approvals**. On approval, the agents' unpaid receivables
   are split anew and the differences are posted. The list shows **Waiting for approval**, **Posted** or **Rejected**.
   Choose **View** to see the details and who decided.

> **Note:** The request is refused in these cases:
> - The sales are already allocated by the ratios approved for that date.
> - Collections or write-offs have already been applied for some agencies. The preview names them. Reverse those first.
> - The posting date is before the sales date.
> - A recalculation of the same game and date is already waiting.
>
> If something is collected on those sales before approval, the request must be rejected.

### Reports on this screen
- **Revenue allocation report** (Allocation tab): allocation by area, region or branch, game, fund and category,
  reconciled to the source sales.
- **Forfeited and claimable prizes** (Forfeitures tab).

Neither report has a CSV export. Print them from your browser.

## Billing and e-invoices

This screen covers billing. You prepare bills to customers, with taxes from PCSO's tax table. You record payments,
which settle the charges in an order of priority, and issue e-invoices and e-acknowledgement receipts. The system
numbers these documents, and they are reported to BIR's electronic invoicing system (EIS). Billing Officers,
Billing Supervisors, Accountants, the Chief Accountant and auditors can open the screen. It has ten tabs:
**Bills**, **Payments**, **E-invoices / e-receipts**, **Customers**, **Aging**, **Statements of account**,
**Recurring bills**, **Late-payment penalties**, **BIR EIS queue** and **Templates**.

> **Note:** Before bills and receipts can be issued, the administrator must set the settings PCSO approves: the tax
> table, PCSO's details as seller, the default order in which payments settle charges, and the late-payment penalty
> rule. Approved templates for bills, e-invoices and e-receipts are also needed (see the **Templates** tab).

### Customers tab: keep customers
1. Search with **Name, number, TIN, phone or address**.
2. Choose **New customer**, or **Edit** on a row (Billing Officer).
3. Fill in **Customer no.** (new customers only, up to 30 letters, digits or "-") and **Name**. Choose the **Type**
   (**Individual**, **Corporation** or **Government**). You can add **TIN** (digits and "-"), **Address**, **E-mail**
   and **Telephone**. Clear **Active** to stop billing the customer.
4. Choose **Save**.

Choose **Ledger** on a customer's row to see the customer's balance and advances, their bills, and their receipts and
invoices.

### Prepare a bill
1. On the **Bills** tab, choose **New bill**.
2. Choose the **Customer**, **Fund** and **Billing office**, then set the **Bill date** and the **Due** date. Enter the
   **Particulars**.
3. For each line, fill in the **Description**, **Kind** (item or shipping), **Charge** (principal, interest or
   penalty), **Revenue**, **Qty**, **Price**, **Discount** and **Tax**. Choose **Add line** for more lines, or × to
   remove one. The tax and the total are shown as you type.
4. Choose **Save draft**. The bill opens, showing **(draft)** instead of a number.
5. You can choose **Edit narrative** to describe the services provided (up to 4,000 characters), then
   **Save narrative**.

A bill must come to more than zero.

### Finalize, send and print a bill
1. Open the bill from the **Bills** tab. Use **Status** to filter the list.
2. Choose **Finalize**. The bill gets its number and is posted. Unless PCSO set BIR reporting to hold, the bill also
   goes to the BIR EIS queue. Its status becomes **finalized**.
3. Choose **Send to customer**. The system e-mails the customer a private link to the bill. The link opens without
   an account, can be printed, and gives the bill's data in the BIR's format. In the dialog, leave **E-mail address
   (optional)** empty to use the customer's address on file, or type another. Choose **Send**. The status becomes
   **sent**, and the bill's **Online copy** box shows where the e-mail went, when, and how often the customer has
   opened it.
4. Choose **Print** to print it with the approved template's logo, header and footer, and a barcode of its number if
   the template includes one.

> **Note:** Only the person who prepared a draft can edit its narrative and finalize it. **Send to customer** needs an
> e-mail address: either the one on the customer record or the one you type in the dialog.

### Correct or cancel a bill
- **Cancel a draft**: choose **Cancel draft**, give a reason and choose **Cancel draft**. As the dialog explains, the
  draft is cancelled at once, without approval: it has no number and no accounting entry, so nothing is reversed.
- **Request cancellation** of a finalized or sent bill: choose **Request cancellation** and give the reason. The bill
  shows **cancel pending**. The Billing Supervisor approves it through **Approvals**. On approval, the bill's entry is
  reversed, its status becomes **cancelled**, and its number stays on record. The cancellation is also reported to
  BIR EIS.
- **Correct** a finalized or sent bill that has no payment: choose **Correct** and say what is being corrected. This
  requests the bill's cancellation and prepares a corrected draft with the same lines. Change the draft, then finalize
  it once the cancellation is approved. The corrected bill shows "Replaces bill …", and a history table links the
  two bills.

> **Note:** A bill with payments cannot be cancelled. Void the payments first.

### Record a payment and issue the receipt or invoice
1. On the **Payments** tab, choose **Record payment**.
2. Fill in the **Customer**, **Method**, **Reference no.**, **Amount**, **Date**, **Fund** and **Collecting office**.
   A reference is needed for every method except cash.
3. Choose the **Document**: **e-acknowledgement receipt** or **e-invoice**.
4. Under **Bills paid**, tick the customer's open bills that the payment covers. If the customer has no open bills, the
   payment is kept as an advance.
5. Check **Charges are settled in this order**. The default is penalty, interest, then principal. Choose → on a charge
   to move it later.
6. Choose **Record and issue**.

The payment is posted and the receipt or invoice is numbered and issued. It is also queued for BIR EIS. Any amount
left over shows in the **Advance** column. The **Paid** column shows how much went to each bill and charge.

> **Note:** Only open bills of the same customer and the same fund can be paid. A payment cannot be dated in the future.

### Make a cash sale with an e-invoice
1. On the **Payments** tab, choose **Cash sale**.
2. Fill in the **Customer**, **Method**, **Reference no.**, **Fund**, **Office** and **Particulars**, then the lines as
   for a bill.
3. Choose **Collect and issue e-invoice**. The bill and the payment are recorded in one step, and an e-invoice is issued.

### Void a payment
1. On the **Payments** tab, choose **Void…** on a recorded payment.
2. Give the reason and choose **Request void**. The payment shows **void pending**.
3. The Billing Supervisor approves it through **Approvals**. On approval, the payment's entry is reversed and the bills
   it paid are open again. Its receipt or invoice keeps its number and shows **voided**, and the voiding is reported
   to BIR EIS. Voiding a cash sale also cancels the sale's bill.

### Take a payment online (payment links)
When PCSO has set up a payment gateway, a finalized bill with a balance shows an **Online payment** section.
1. Open the bill and choose the **Gateway**.
2. Choose **Create payment link**. The link appears in the table with **Gateway reference**, **Amount** and status
   **Waiting for the customer**. Give the link to the customer.
3. The customer pays on the gateway's own page. No card details reach the FAS.
4. The payment is recorded against the bill only when the gateway confirms it for the right amount. The link then shows
   **Paid and recorded**. A link can also end as **Failed** or **Expired**.
5. A payment that does not match the amount shows **Needs checking**. Check it against the gateway's records; nothing
   is recorded until then.
6. To refund an online payment, choose **Refund** on a paid link and give the reason. The gateway refunds the customer.
   The recorded payment then goes for voiding through its approval, as above.

### E-invoices / e-receipts tab
This tab lists every e-invoice and e-receipt with its **Number**, **Kind**, **Date**, **Customer**, **Bills**, **Total**
and **Status** (**issued** or **voided**). Choose a row to see the document, then choose **Print (BIR format)**. The
invoice prints in its approved template with what the BIR requires: PCSO's registered name, address and TIN, the
buyer's name, address and TIN, the items, the VATable, VAT-exempt and zero-rated sales and the VAT, and at the bottom
the Acknowledgment Certificate number and date, the series range and "This invoice shall be valid for five (5) years
from the date of Acknowledgment Certificate". A second print is marked as a reprint. As an electronic invoice
(RMC 98-2026), it also carries the Permit to Issue number and a QR code that opens its online copy.

Each e-invoice and e-receipt is e-mailed to the customer as soon as it is issued, if the customer record has an e-mail
address. The document's **Online copy** box shows:
- the link (**open**);
- whether the e-mail went out, to whom and when;
- how often the customer has opened it.

Choose **Send** or **Send again** to e-mail the link, to the address on file or another one. A voided document's online
copy says that it was cancelled.

### Credit and debit notes tab
A credit or debit note adjusts a finalized bill (RMC 5-2021 Annex B item 12).

1. Choose **New credit or debit note**.
2. Choose the **Kind**:
   - a **Credit note** reduces what the customer owes;
   - a **Debit note** charges more.
3. Choose the **Bill**, type the **Amount, including VAT** and the **Reason**, and choose **Submit for approval**. A
   credit note cannot be more than the bill's open balance.
4. A billing supervisor approves it under **Approvals**. On approval the note gets its number from its own series.
   - A credit note settles that much of the bill, as a payment would. Its revenue and VAT are reversed in the general
     ledger.
   - A debit note is billed as a new bill, linked to the original, which the customer pays like any bill.

Choose **Print** on a note to print it with "This document is not valid for claim of input tax". **Print a book of
accounts (BIR)** on this tab prints the **Sales Journal**: the bills issued in a period less the credit notes approved
in it, with each customer's TIN and address, the VAT and the net sales.

### Aging tab
Set **As of**. The chips show the total unpaid in each age group. The table lists each unpaid bill with its **Due**
date, **Days past due**, **Bucket** and **Balance**. Once a day, the system also tells the billing officers, through the
bell, which bills are past due.

### Statements of account tab
1. Under **Statements for**, choose one of the following, and fill in its field:
   - **A customer and its accounts**: choose the **Customer**.
   - **A range of customers**: enter **From customer no.** and **To customer no.**.
   - **Customers of an office**: choose the **Office**.
   - **Delinquent accounts**: enter **Overdue at least (days)**.
2. Set **As of**. One statement per customer appears. Each lists the open bills, with **Days overdue**, and the
   balance by account. It also shows the payments of the last 90 days and the **Balance**, overdue and current amounts.
3. Choose **Print** to print the statements.

Billing Officers can also choose **Internal customers and accounts**:
- **A PCSO office billed as a customer**: enter the **Customer no.**, the **Name (optional)** and the **Office**, then
  choose **Create**.
- **An account consolidated under a customer**: choose the **Account** and the customer to put it **Under**, then
  choose **Save**. Choose **(none: detach)** to undo the grouping. Groups are only one level deep.

### Recurring bills tab
1. Choose **New recurring bill**.
2. Fill in the **Customer**, **Fund**, **Billing office**, **Particulars** and **Narrative (services provided)**, and one
   line: **Revenue**, **Line description**, **Quantity**, **Unit price** and **Tax**.
3. Choose **Every** (monthly, quarterly, semi-annual or annual), then set the **First bill** date, the
   **Last bill by (optional)** date and **Due in (days)** (0 to 365). Tick **Finalize at once** if each bill should be
   finalized as soon as it is raised. Otherwise each bill is kept as a draft.
4. Choose **Save**.

The system raises the bills that are due several times a day. To raise them at once, choose
**Raise due bills now**. The message shows how many bills were raised and finalized, and any problems. Use **Pause**,
**Resume** or **End** on a schedule's row. An ended schedule cannot be restarted.

### Late-payment penalties tab
1. Set **As of**. The tab lists overdue bills past the grace period. For each, it shows the **Months late**, the
   **Unpaid principal**, the penalties **Already billed** and the **Computed** penalty from PCSO's approved rule.
2. To bill a different amount, enter the **Amount** and a **Reason if adjusted**.
3. Choose **Raise penalty bill**. A penalty bill is drafted and opens on the **Bills** tab, marked "Penalty on bill …".
   Finalize it as usual.

### BIR EIS queue tab
This tab lists the bills, e-invoices, e-receipts and cashier receipts sent or waiting to be sent to BIR EIS. You can
filter it by **Status** (**queued**, **held**, **sent, awaiting the BIR**, **accepted**, **rejected**, **failed**). Each
row shows the document's **EIS unique ID** (one per VATable, zero-rated or VAT-exempt part), the attempts, the next
attempt, and BIR's acknowledgement or the error. Choose **BIR format** to see the document as the BIR receives it, with
its submit ID once transmitted. A Billing Supervisor can choose **Release** on a **held** or **failed** document to send
it again.

> **Note:** The connection to BIR EIS uses PCSO's EIS certificate number, application keys and key pair, set by the
> administrator in the server configuration. Until they are set, documents are held here with the reason, and
> **Release** is refused. Receipts for bills already invoiced stay held as supplementary documents: the bill was the
> invoice.

### Templates tab
Templates carry the logo and the information COA, BIR and PCSO require. A new template is used once it is approved, and
it replaces the one before it.
1. Choose **For** (**Bills**, **E-invoices** or **E-acknowledgement receipts**). Enter the **Template name**, the
   **Title printed**, the **Header lines** and the **Footer lines**.
2. Tick the details to show: tin, address, due date, discount, tax breakdown, barcode, payment details, reference.
3. Choose **Submit for approval**. While the template is **pending**, its preparer can add a logo with **Logo…**.
4. The Billing Supervisor approves it through **Approvals**.

### Reports on this screen
- **Customer billing ledger** (Customers tab, **Ledger**): one customer's bills, payments and e-documents, with the balance.
- **Aging of unpaid bills** (Aging tab).
- **Statements of account** (Statements of account tab), printable.

None of these has a CSV export.
