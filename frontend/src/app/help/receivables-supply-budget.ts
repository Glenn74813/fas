import type { PageHelp } from './types'

export const RECEIVABLES_SUPPLY_BUDGET_HELP: Record<string, PageHelp> = {
  '/receivables': {
    purpose:
      "Shows what each sales agent owes by fund, the bank remittances applied against it, and the transfer of collected money to each fund's own bank account.",
    who: 'Accounts Receivable Accountants and Supervisors, Revenue Accountants, the Chief Accountant, the Treasurer and auditors. Only those allowed to manage agents or upload files see the buttons that change things.',
    tasks: [
      {
        title: 'Keep an agent and look at its ledger',
        steps: [
          'Open the **Agents** tab and use **Search code or name**, **Area**, **Region** or **Branch** to find the agent.',
          'To add an agent, click **New agent**. To change one, click **Edit** on its row.',
          'Fill in **Agency code**, **Agency name**, **Branch** and **Agent type**. Add the bond, expiry dates, address, e-mail and contact number if known, then save. The agency code cannot be changed later.',
          'Click **Ledger** on the agent\'s row and set **From** and **To** to see the opening balance, each entry, and the closing balance.',
          'To stop using an agent, edit it and turn **Active** off. Sales for an inactive agency are refused.',
          'Click **History** on the agent\'s row to see every change to it since increment 181, from the screen or the master file upload: what changed, from when, and whether it is in effect or still waits for its date. A master file change dated later is applied on that date (shortly after midnight).',
        ],
      },
      {
        title: 'Report on agents by area, region and branch',
        steps: [
          'Open the **Agents by office** tab and choose **By** (**Area**, **Region** or **Branch**).',
          'Each row shows the number of agents, how many are active, their bonds, and the bonds and agreements that have expired.',
          'Click **Download the master file** for every agent\'s details as a CSV file.',
        ],
      },
      {
        title: 'Load agents or remittance reports',
        steps: [
          'Click **Upload agents or remittances** at the top of the page. This opens the **Imports** screen.',
          'Choose **Agent master file** or **Agent remittances (e-payment / ONCOLL)** and upload the file.',
          'The file is checked row by row. A second person (the Accounts Receivable Supervisor) approves it under **Approvals**. Only approved files are loaded.',
          'Each remittance is matched to its agent by agency code. An exact amount clears the open items and shows as **applied, exact**.',
        ],
      },
      {
        title: 'Resolve remittances that were not applied',
        steps: [
          'Open the **Exceptions** tab. It lists unknown agencies, remittances waiting for a rule, and held remittances.',
          'For an unknown agency, click **Assign agency**, choose the **Agent it belongs to** and **Why (kept in the audit log)**, then assign.',
          'Click **Apply** to try again, for example after PCSO\'s rule is approved, or to release a held remittance.',
          'Click **Hold** on an irregular remittance and give the reason. It is not applied until someone applies it again.',
        ],
      },
      {
        title: 'Report float and Not-on-Us remittances',
        steps: [
          'Open the **Float and Not-on-Us** tab. A remittance is **in float** from the day the depository bank credits it until it clears; it is **Not-on-Us** when it was paid through another bank (a check drawn on another bank, an InstaPay or PESONet transfer). Click **Definitions** to see how each channel is treated and how many banking days it takes to clear.',
          'Set **Remitted from** and **to**, and **Status as of** to see the float on an earlier or later date. Choose **Summarise by** (channel, on-us or Not-on-Us, depository bank account, area, branch or date) and narrow it with **Depository bank account**, **Channel**, **Area**, **Branch**, **Paid through** and **Clearing**.',
          'Each line shows the remittances, on-us and Not-on-Us amounts, what is in float (and past its clearing date), cleared and returned, and the float by age; the last line is the total. Click any amount to see its remittances; **Export** saves the summary or the list.',
          'To record the bank\'s clearing advice, click **Bank advice…** on a remittance: give the bank the check was drawn on (or the transfer came from), the check number, and whether it **Cleared** or was **Returned**, with the date and the reason for a return. A check stays in float until its advice is recorded.',
          'The definitions are demo values until PCSO approves its own under **Settings › AR and write-offs › Float and Not-on-Us definitions** (a second person approves them).',
        ],
      },
      {
        title: 'Check balances, aging and daily remittances',
        steps: [
          'On **AR balance**, set **Sales up to** to see what is still owed by game, area and fund.',
          'On **Aging**, set **As of** and **Buckets (days)**, for example 30,60,90, to see each agency by age.',
          'On either, choose a sector, area, region or branch under **Report by** to see only the agents of the offices under it.',
          'On **Remittances**, choose a **Remittance date** to compare the amount due with the bank remittance and see any shortage or overage.',
          'Use your browser\'s print to print any of these.',
        ],
      },
      {
        title: 'Transfer collected money to a fund account',
        steps: [
          'Open **Transfers to funds** and choose the **Collecting account**.',
          'Click **Transfer…** on the fund\'s row.',
          'Choose the fund\'s own bank account, check the **Amount**, **Transfer date** and **Bank reference**.',
          'Click **Submit for approval**. The Treasurer approves it under **Approvals**, and it then shows as posted.',
        ],
      },
      {
        title: 'Write off a small balance, charge penalties and fees, or send letters',
        steps: [
          'To write off a small leftover balance, open the agent\'s **Ledger**, click **Write off residual balance…**, give the reason and submit. Track it on the **Write-offs** tab.',
          'On **Penalties and fees**, set **As of** under **Penalties due** and click **Assess** to charge overdue penalties. Use **Charge a fee…** for a fee, which goes for approval.',
          'On **Letters**, choose who the letters are **To** and **As of**, then click **Draft dunning letters**, or click **Draft demand letters…** to narrow by template and amount.',
          'Click **Open** on the batch, discard any letter you do not want, then click **Submit for release**. The supervisor releases it under **Approvals**, and you can then click **Print**.',
          'On **Collection cases**, click **Open a case**, choose the **Debtor**, and record each call, visit or letter. Click **Close case…** when it is settled.',
        ],
      },
      {
        title: 'Edit the write-off policy',
        steps: [
          'Open the **Write-off policy** tab. It shows the approved policy and its earlier versions; if none is approved yet, click **Start from the COA Circular 2016-005 placeholder**, otherwise **Copy current and edit**.',
          'Under **General**, say what the policy is **Based on**, choose how write-offs are **Booked** (against the allowance for impairment, or directly as an expense) and, if wanted, a **Residual balance limit** for small leftover agent balances (empty: the write-off threshold setting applies).',
          'Under **Documents**, list the documents by code and name. Under **Grounds**, tick each ground allowed and choose the **Documents required** for it; give the largest amount for **Uneconomical to collect**.',
          'Under **Who may be written off**, switch each kind of debtor on or off and give the minimum **Age**, the years with **No movement**, the **Grounds** and the **Receivable accounts** (agents use the posting rules).',
          'Under **Amount bands**, give each band\'s upper limit (the last has none), its **Approving authority**, whether it is **Outside PCSO (COA)**, and the approval **Levels** inside PCSO in order.',
          'Use **Try a sample receivable** to see whether a receivable qualifies, what is missing and which band approves it. Click **Check the policy**, then **Propose for approval…**, choose when it takes effect and give the reason and authority. A Configuration Approver approves it under **Approvals**.',
        ],
      },
      {
        title: 'Request the write-off of dormant receivables, and record a recovery',
        steps: [
          'Open the **Write-off requests** tab and click **New write-off request**. Choose the **Debtor** (an agent brings all its open receivables; for others, add each receivable with its fund, account, dates and amount), the **Ground** and the facts, then **Save draft**.',
          'Open the request and file the **Supporting documents** the policy asks for (the missing ones are offered as buttons). **Check against the policy now** lists anything else that stops it.',
          'Click **Submit for approval**. If something is missing the request is refused and stays a draft with the list of what to add. Otherwise it goes through the levels of its amount band under **Approvals**.',
          'When the band\'s authority is COA, the Chief Accountant clicks **Record COA decision…** with the reference and date; approved write-offs are then posted. Click **Print request and schedule** for the request and schedule of accounts.',
          'If a written-off account is later paid, open the posted request, click **Record a recovery…**, give the amount, date and receipt. Once the AR Supervisor approves it, the account is reinstated and the collection recorded. **Accounts written off and recovered** below the list reports both for a period.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Agents, remittances and transfers sit between the sales that create what is owed and the journals and bank accounts that record the money.',
        items: [
          "**Revenue allocation:** sends each allocated sale here, where it becomes the agent's receivable by fund.",
          '**Imports:** takes the agent master file and the remittance reports from the upload screen; nothing is loaded until it is approved.',
          '**Approvals:** sends write-offs, fees, transfers to funds, letters for release and uploads to the approver, and carries on once they are approved.',
          '**Journal entries:** posts a journal entry when a remittance is applied, a transfer to a fund is approved, a residual balance is written off, and when penalties or fees are charged.',
          "**Cash management:** takes the fund's own bank account from here to receive each transfer of collected money.",
          "**Employee receivables:** its overdue advances are followed up with the letters and collection cases kept here.",
          '**Posting rules:** decides which accounts those journal entries use.',
          "**Ad hoc reports:** offers agents' receivables as a set of records you can report on.",
          "**Management reports:** feeds the cash-flow forecast with expected receipts from agents' open balances and the accomplishment report with the period's activity.",
        ],
      },
    ],
    tips: [
      'Click **History** on a row to see who prepared, submitted, approved and posted it, and when. The list also shows when each was approved (or issued, or signed) and the journal that posted it.',
      '**Allowance for impairment** ages the open receivables of a fund by days since the sales date and applies the loss rates PCSO approved (ar.impairment-rates); the difference from the allowance in the ledger is posted once another person approves it.',
      'A residual write-off is allowed only up to the limit PCSO has approved. Larger dormant balances are written off only through a write-off request under the approved write-off policy (COA Circular No. 2016-005: no movement for ten years or more in the placeholder).',
      'A short or excess remittance is distributed by the approved **rule for short and excess remittances** (Settings › AR and write-offs), shown above the Remittances list and with each remittance it was applied by. The demo rule pays the oldest draw first (the partly paid day shared over its funds), applies an excess to the agent\'s later dues and keeps the rest as the agent\'s credit, or as a refundable amount when the agent is no longer active. On a date with no approved rule, the remittance waits in Exceptions as **waiting for rule**.',
      'Some collection actions, such as wage or bank garnishment and legal endorsement, appear only to users authorized for legal recovery.',
    ],
  },

  '/employee-receivables': {
    purpose:
      'Keeps cash advances given to officers and employees until they are liquidated with receipts and any cash refunded.',
    who: 'Accounts Receivable Accountants keep the employees and advances. The Accounts Receivable Supervisor and the Chief Accountant approve liquidations. Auditors can view but not change.',
    tasks: [
      {
        title: 'Record an employee',
        steps: [
          'Open the **Employees** tab and click **New employee**, or **Edit** on a row.',
          'Fill in **Employee number**, **Name** and **Office**. Add **Position** and **Email** if known.',
          'Choose the **Payee record (supplier master)**. An employee needs a payee record to receive an advance.',
          'Optionally choose the person in **FAS sign-in** and click **Find**, so they can see their own property accountability.',
          'Click **Save**. Turn **Active** off for an employee who has left.',
        ],
      },
      {
        title: 'Request a cash advance',
        steps: [
          'On the **Cash advances** tab, click **New cash advance**.',
          'Choose the **Employee**. Employees without a payee record cannot be chosen.',
          'Fill in **Fund**, **Purpose**, **Amount** and **Liquidate by**, then click **Submit**.',
          'A disbursement voucher is sent for approval in accounts payable. Until it is paid, the advance shows **voucher not yet paid**. Use **Voucher** to open it.',
        ],
      },
      {
        title: 'Liquidate a cash advance',
        steps: [
          'On an outstanding advance, click **Liquidate…**.',
          'For each expense, fill in the **Expense account**, **Description**, **Receipt / invoice no.** and **Amount**. Click **Add expense** for more lines.',
          'If the employee returned cash, enter **Cash refunded** and the **Refund receipt no.**.',
          'If an expense goes over a soft-controlled budget, explain why in **Reason if an expense exceeds a soft-controlled budget**.',
          'Click **Submit for approval**. The supervisor or Chief Accountant approves it under **Approvals**.',
        ],
      },
      {
        title: 'Follow up overdue advances',
        steps: [
          'Open the **Schedule** tab and set **As of** to see the unliquidated and past-due totals and every open advance with its days overdue.',
          'Open the **Overdue statements** tab, set **As of**, and choose an **Office** or keep **All offices**.',
          'Click **Print** on an employee\'s statement, or **Print all** for every employee listed. Each prints in the approved statement template, one employee a page with an acknowledgment slip. The first copy is the original; later copies are marked as reprints.',
          'For further follow-up, draft letters or open a collection case from **Accounts receivable**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'A cash advance runs through payment as a voucher, then comes back here to be liquidated.',
        items: [
          '**Accounts payable:** receives the disbursement voucher for each cash advance, and shows it as not yet paid until it is.',
          "**Suppliers:** takes the employee's payee record, which is needed before an advance can be given.",
          '**Budget:** when a liquidation is approved, records the expenses against the budget as actual and disbursed, and asks for a reason if a soft-controlled budget is exceeded.',
          '**Journal entries:** posts a journal entry when a liquidation is approved.',
          '**Chart of accounts:** checks the expense accounts you choose on a liquidation.',
          '**Approvals:** sends each liquidation to the supervisor or Chief Accountant before anything is posted.',
          '**Property (PPE):** gives it the list of employees, so property can be assigned to them.',
        ],
      },
    ],
    tips: [
      'Click **History** on a row to see who prepared, submitted, approved and posted it, and when. The list also shows when each was approved (or issued, or signed) and the journal that posted it.',
      'Each liquidation prints as a COA **Liquidation Report** under **Liquidation documents**.',
      'A new cash advance is refused while the employee still has one to liquidate (PD 1445 s.89).',
      'Record each accountable officer\'s **fidelity bond** under **Employees › Bonds**; subscribe to **Fidelity bonds ending** under My alerts. When PCSO turns on the bond setting, an advance needs a bond in force for at least its amount.',
      'File the receipts of a liquidation under **Liquidation documents** on the advance.',
      'Click **Ledger** on an employee to see advances, expenses liquidated and cash refunded with the running balance.',
      'Expenses and refund together cannot exceed what is still unliquidated. Claim any excess through a separate voucher.',
      'Only one liquidation of an advance can wait for approval at a time.',
    ],
  },

  '/revenue': {
    purpose:
      'Shows how uploaded sales are split over the Prize, Charity and Operating Funds using the ratios approved for each game on the sales date.',
    who: 'Revenue Accountants, Accounts Receivable Supervisors, the Chief Accountant and auditors.',
    tasks: [
      {
        title: 'Upload sales',
        steps: [
          'Click **Upload sales**. This opens the **Imports** screen.',
          'Choose **Sales (drawn and advance)** and upload the file.',
          'The Accounts Receivable Supervisor approves the upload under **Approvals**.',
          'On approval the whole file is allocated and posted, or none of it is. Each agent\'s receivable is recorded by fund at the same time.',
        ],
      },
      {
        title: 'Read the allocation',
        steps: [
          'Open the **Allocation** tab and set **Sales from** and **to**.',
          'Choose **By** (**Area**, **Region** or **Branch**) and **Sales** (**All**, **Drawn** or **Advance**).',
          'Check the chip at the top: **Reconciled** means every sales line was allocated in full. **Not reconciled** shows what is missing.',
          'Read each row\'s **Gross share**, **Deductions** and **Net due** by game and fund.',
          'Set **Period** to **Daily** or **Monthly** to get a row per day or per month. Click **Download** for the same table as a CSV file.',
        ],
      },
      {
        title: 'See how each fund is distributed further',
        steps: [
          'Open the **Fund distribution** tab and set **Sales from**, **to**, **By** and **Period**.',
          'Each fund\'s share is split into the parts in the approved distribution (Administration › Settings, Further distribution of each fund).',
          'A fund with no approved distribution shows **no approved distribution** and is counted whole.',
          'Click **Download** for the table as a CSV file.',
        ],
      },
      {
        title: 'Look at a game\'s ratio history',
        steps: [
          'Open **Games and ratios** and click **Ratio history** on the game.',
          'Each row is a span of dates when the same ratios were in force, with the authority, who proposed and approved the change, and the reason.',
          'A game with no ratios of its own shows **ratios for every game**: it is allocated by the entry for every game.',
        ],
      },
      {
        title: 'Book forfeited prizes',
        steps: [
          'Open the **Forfeitures** tab and set **As of**.',
          'Prizes still unclaimed after the claim period are listed. **Booked** shows **not yet** until their forfeiture is booked.',
          'Click **Book forfeited prizes**. One journal moves them from the prize fund to the fund in the approved forfeiture treatment. Each prize is booked once only.',
        ],
      },
      {
        title: 'Recognize drawn advance sales',
        steps: [
          'Open the **Advance sales** tab and set **Sold from** and **to** to list advance sales.',
          'Set **Recognize draws up to** (today or earlier).',
          'Click **Recognize drawn advance sales**. Sales whose draw has been held change from **waiting for draw** to **recognized**.',
        ],
      },
      {
        title: 'Keep games',
        steps: [
          'Open **Games and ratios**. Each game shows its product line and the ratios in force today.',
          'Click **New game**, fill in **Code**, **Name** and **Product line**, and save. The code cannot be changed later.',
          'Click **Edit** on a game and turn **Active (accepts new sales)** off to stop new sales.',
        ],
      },
      {
        title: 'Recalculate a past allocation',
        steps: [
          'Open **Recalculations** and click **Recalculate**.',
          'Choose the **Game**, the **Sales date** and **Post the differences on**, then click **Preview**.',
          'Check the ratios and the **Share before**, **Share after** and **Difference** for each fund.',
          'Enter the **Reason and authority**, such as the Board resolution, and click **Submit for approval**. The supervisor approves it under **Approvals**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Sales upload here and are split into funds; the receivable and the journal are created from the same approved upload.',
        items: [
          '**Imports:** takes the sales file from the upload screen. It is allocated only after approval.',
          "**Accounts receivable:** receives each agent's receivable by fund when sales are allocated, and takes the agent list to match sales to agents.",
          '**Journal entries:** posts a journal entry for each allocated upload, each drawn advance sale and each recalculation.',
          '**Posting rules:** decides which accounts those entries use.',
          '**Approvals:** sends sales uploads and recalculations to the supervisor before they are posted.',
          '**Configuration:** takes the approved ratios for each game from here; this screen does not keep them.',
        ],
      },
    ],
    tips: [
      'A recalculation shows its approval history under **Show history**; sales lines keep who entered or uploaded them.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'On **Allocation**, **Report by** takes the sales of the branches under the chosen unit; with the report-date basis each sale is grouped as the structure stood on the sale\'s date.',
      'A game with **no approved ratios** takes no part in allocation. Ratios are not entered on this screen.',
      'The **Forfeitures** tab is a report only. Set **As of** to see unclaimed prizes past the claim period. Nothing is posted from it.',
      'Posted allocation is never edited. Corrections go through a recalculation that someone else approves.',
    ],
  },

  '/billing': {
    purpose:
      'Prepares bills to customers, records payments, and issues BIR-compliant e-invoices and e-acknowledgement receipts, with credit and debit notes, statements and the BIR EIS queue.',
    who: 'Billing Officers prepare and issue. Billing Supervisors approve cancellations, voids, notes and templates. Accountants, the Chief Accountant and auditors can view.',
    tasks: [
      {
        title: 'Refund or resolve an online payment',
        steps: [
          'To refund a paid online payment, open the bill and click **Request refund** beside the payment link, and give the reason. Another person approves it; only then does the gateway refund the customer and the payment get voided.',
          'Payments the gateway reports for a different amount, or reverses later (a chargeback), are listed on the **Online payment checks** tab.',
          'Click **Resolve**, choose **Accept the amount paid**, **Refund through the gateway**, **Write off** or (for a reversed payment) **Void the recorded payment**, give the reason and submit. A Billing Supervisor approves it under **Approvals**.',
        ],
      },
      {
        title: 'Check the gateway settlement and refused callbacks',
        steps: [
          'Upload the gateway\'s settlement report under **Imports** (Payment gateway settlement report). Each payment is matched to the online payment, the fees are posted, and the payout is matched to the bank credit.',
          'On the **Online payment checks** tab, **Settlement reports** lists the payments not matched; click **Resolve** and say how each was cleared. **Payouts** shows which ones are on a bank statement.',
          '**Callbacks refused** lists the gateway notifications refused: from an address not allowed, with a bad signature, too old, or replayed.',
        ],
      },
      {
        title: 'Prepare, finalize and print a bill',
        steps: [
          'On the **Bills** tab, click **New bill**. Choose the **Customer**, **Fund** and **Billing office**, set the **Bill date** and **Due** date, and enter the **Particulars**.',
          'For each line fill in **Description**, **Kind**, **Charge**, **Revenue**, **Qty**, **Price**, **Discount** and **Tax**. Click **Add line** for more.',
          'Describe the services in **Narrative (services provided)**: up to 20,000 characters; paragraphs and numbered lists are kept on the printed bill.',
          'In **How to pay**, give where and how the customer pays, the contact person and the terms. Leave it empty to use the customer\'s own instructions (on the customer record) or PCSO\'s default (setting bill.collection-instructions).',
          'Click **Save draft**. The bill shows **(draft)** until it is finalized. **Print draft** prints a copy marked as a draft.',
          'Open the bill and click **Finalize**. It gets its number and is posted, and normally goes to the BIR EIS queue. The collection instructions are fixed on the bill, so its reprints read the same.',
          'Click **Send to customer**, or **Print**. The first print is the ORIGINAL; later prints are marked REPRINT with their copy number.',
        ],
      },
      {
        title: 'Cancel or correct a bill',
        steps: [
          'For a draft, click **Cancel draft** and give a reason. It is cancelled at once with no approval.',
          'For a finalized or sent bill, click **Request cancellation** and give the reason. The Billing Supervisor approves it under **Approvals**.',
          'To fix a bill that has no payment, click **Correct** and say what is being corrected. A corrected draft is prepared with the same lines for you to change and finalize. Printed, it says which bill it corrects; the cancelled bill reprints as CANCELLED with the bill that replaced it.',
        ],
      },
      {
        title: 'Revise the wording of an issued bill and reprint it',
        steps: [
          'Open the bill and click **Revise wording**. Change the **Particulars**, the **Narrative** or **How to pay**, and give the **Reason for the revision**.',
          'Amounts, dates and the customer cannot be changed this way; use **Correct** for those.',
          'Click **Save revision**. The bill lists its revisions (who, when, why, what changed), and its next print is marked REVISED COPY with the revision number and the list of revisions.',
        ],
      },
      {
        title: 'Record a payment and issue the receipt or invoice',
        steps: [
          'Open the **Payments** tab and click **Record payment**.',
          'Fill in **Customer**, **Method**, **Reference no.**, **Amount**, **Date**, **Fund** and **Collecting office**.',
          'Choose the **Document**: **e-acknowledgement receipt** or **e-invoice**.',
          'Under **Bills paid**, tick the open bills the payment covers. Check the order in which charges are settled.',
          'Click **Record and issue**.',
          'To undo a payment, click **Void…**, give the reason and click **Request void**. The supervisor approves it under **Approvals**.',
        ],
      },
      {
        title: 'Bill and collect in a foreign currency',
        steps: [
          'In **New bill**, choose the currency in **Billed in** and enter the prices in it. The approved rate and the peso equivalent are shown.',
          'The bill and its e-invoice are in pesos, as the BIR requires; the foreign amount and rate are shown with them and in the EIS data.',
          'Record the payment with the same currency in **Received in**. Only that currency\'s bills are listed.',
          'If received at a rate other than the bill\'s, the difference is posted at once as a realized exchange gain or loss.',
          'A cash sale at the counter is always in pesos.',
        ],
      },
      {
        title: 'Print an e-invoice or receipt in BIR format',
        steps: [
          'Open the **E-invoices / e-receipts** tab.',
          'Click a row to see the document.',
          'Click **Print (BIR format)**. It prints with the seller and buyer details, the VAT breakdown and the acknowledgment certificate wording. A second print is marked as a reprint.',
        ],
      },
      {
        title: 'Issue a credit or debit note',
        steps: [
          'Open the **Credit and debit notes** tab and click **New credit or debit note**.',
          'Choose the **Kind**: **Credit note** (reduces what the customer owes) or **Debit note** (charges more).',
          'Choose the **Bill**, enter the **Amount, including VAT** and the **Reason**, then click **Submit for approval**.',
          'A billing supervisor approves it under **Approvals** and it gets its own number. Click **Print** on the note.',
          'Click **Print a book of accounts (BIR)** to print the Sales Journal for a period.',
        ],
      },
      {
        title: 'Save a bill template and bill from it',
        steps: [
          'Open the **Bill templates** tab and click **New bill template**. Give it a name and the content of a bill you issue again and again: customer (or any customer), fund, billing office, particulars, narrative, collection instructions, lines and days until due. Click **Save**.',
          'Click **Make a bill** on a template, choose the bill date (and the customer, fund or office it leaves open) and click **Make draft bill**. Review the draft and finalize it.',
          'Or, in **New bill** on the **Bills** tab, choose it under **Start from a saved template**: the form is filled in and you can change it before saving.',
          'In **New recurring bill**, **Start from a saved template** fills the schedule the same way.',
          'Click **Edit** to change a template, or **Retire** (with a reason) when it is no longer used. A retired template is kept, with the bills made from it; tick **Show retired templates** to see it.',
        ],
      },
      {
        title: 'Change a recurring schedule',
        steps: [
          'On **Recurring bills**, click **Change** on the schedule.',
          'Change the particulars, narrative, collection instructions, lines, last bill date, days until due or **Finalize at once**, and give the **Reason for the change**. Click **Save change**.',
          'The change applies from the next bill; bills already raised are not touched. **Pause**, **Resume** and **End** are recorded too.',
          'Click **Details** to see the next twelve bill dates, the bills the schedule raised (click one to open it) and every change with who made it, when, why, and the values before and after.',
        ],
      },
      {
        title: 'Bill a late-payment penalty with fees, and approve an adjustment',
        steps: [
          'On **Late-payment penalties**, set **As of** and click **Raise penalty bill** on an overdue bill.',
          'The computed penalty is filled in. Tick the fees of the approved rule to bill with it (for example a demand letter fee); each shows its computed amount.',
          'To bill a different amount (reduce or waive the penalty, change a fee), type it and give the reason. Click **Raise penalty bill**.',
          'If an amount differs from the computed one, the draft waits for a Billing Supervisor, who approves or rejects the adjustment under **Approvals**. It can be finalized only after it is approved. The person who set the amounts cannot approve them.',
          'The **Adjusted penalties and fees** list shows each adjustment, who asked and who decided, and when.',
          'If the adjustment is disapproved, or you want to change the amounts while it waits, open the draft and click **Change and resubmit**. Enter the amounts and the reason, then click **Resubmit**: the draft is cancelled, any waiting approval is withdrawn, and a new penalty bill is raised. If its amounts still differ from the computed ones, it goes for approval again.',
          'To reduce or waive a penalty or fee already billed, click **Waive or reduce a billed penalty or fee** and issue a credit note on the penalty bill.',
        ],
      },
      {
        title: 'Follow up customers and other tabs',
        steps: [
          'On **Customers**, search, click **New customer** or **Edit**, and use **Ledger** for a customer\'s balance and documents.',
          'On **Aging**, set **As of** to see each unpaid bill by days past due. Choose a unit under **Report by** to see only the bills of the offices under it.',
          'On **Statements of account**, choose **A customer and its accounts** or **Customers (a range, or all)**. You can also pick a **Department**: this shows the PCSO offices of that department and its sub-offices that are billed as customers, and the bills that department raised for other customers. Use **The department covers** to show only its own accounts or only the bills it raised. Tick **Delinquent only** and enter **Overdue at least (days)** to list only overdue accounts.',
          'Set **Period from** and **Statement date**. Each statement shows the balance brought forward and every bill, payment, voided payment, credit or debit note and cancellation in the period with a running balance. It also shows the unpaid bills with days overdue, the aging (current, 1–30, 31–60, 61–90 and over 90 days) and how to pay. For a customer with accounts grouped under it, each account has its own totals.',
          'Click **Print this statement**, or **Print all listed** for a range. Each statement prints in the approved template, one customer a page with a remittance stub. The first copy for a statement date is the original; later copies are marked as reprints.',
          'To send statements by e-mail, click **E-mail this statement** or **E-mail all listed**. Each customer gets its statement for the period, its unpaid bills, the aging and how to pay, at the e-mail address on its customer record. For one customer you can type another address. Customers with no address are listed and skipped.',
          'Statements also go out by themselves every month: on the day set in the setting **bill.statement-email-monthly** (the 5th unless changed), each customer with a balance and an e-mail address gets its statement for the month before. These are listed with the others, sent by **Monthly run**.',
          'On **Late-payment penalties**, set **As of** and click **Raise penalty bill** on an overdue bill (see the task above). Finalize the draft it creates.',
          'On **BIR EIS queue**, filter by **Status** and view **Payload**. A Billing Supervisor can click **Release** on a held or failed document.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Bills, payments and notes each post to the books when they are issued, and everything is also sent to the BIR queue.',
        items: [
          '**Journal entries:** posts a journal entry when a bill is finalized, when a payment is recorded, and when a credit or debit note is approved.',
          '**Posting rules:** decides which accounts those entries use.',
          '**Approvals:** sends cancellations, voids, notes, templates and adjusted penalties and fees to the Billing Supervisor.',
          '**Document numbering:** gives each bill, payment, e-invoice and note its number.',
          '**Organization structure:** takes the billing and collecting offices you choose.',
          '**Notifications (the bell):** tells billing users about overdue bills, and the administrator when a document sent to the BIR queue fails or is held.',
          "**Management reports:** feeds the cash-flow forecast with expected receipts from unpaid bills and the accomplishment report with the period's activity.",
        ],
      },
    ],
    tips: [
      'Templates (tab **Templates**) are numbered per kind. A version takes effect on its date once a second person approves it; a bill or e-document is issued with the version in force on its date and keeps it. Tick two versions and click **Compare** to see the differences; **Restore** brings an earlier version back as a new version for approval; an approver can **Retire** a scheduled version before it takes effect.',
      'The bill list shows **Finalized on** and **Posted on**; a bill\'s history is under **Show history** in the bill. Credit and debit notes show who decided them and when, and their **History**.',
      'Only the person who prepared a draft can edit its narrative and collection instructions and finalize it.',
      'A bill with payments cannot be cancelled. Void the payments first.',
      'Use **Cash sale** on the **Payments** tab to record a bill and its payment in one step with an e-invoice.',
      'Use **Bill templates** for the content of bills you issue often, **Recurring bills** for regular charges and **Templates** to submit a new bill or invoice layout (the printed form) for approval.',
      'Until the BIR connection is set up by the administrator, documents are held in the queue with the reason.',
    ],
  },

  '/procurement': {
    purpose:
      'Takes a need from purchase request through canvass and award to purchase order, and checks each step against the budget.',
    who: 'Requisitioners and supply officers prepare purchase requests. Procurement officers record quotations, award lines and prepare purchase orders. Procurement approvers approve requests and orders.',
    tasks: [
      {
        title: 'Prepare and submit a purchase request',
        steps: [
          'On **Purchase requests**, click **New purchase request**.',
          'Choose the **Fund** and **Requesting office**, optionally **Needed by**, and type the **Purpose**.',
          'Under **Items**, fill in **Office charged**, **Account**, **Item**, **Description**, **Unit**, **Qty** and **Est. unit cost** for each line. Click **Add item** for more.',
          'Click **Save draft**, then **Open** the draft and read the **Budget** section.',
          'Click **Submit for approval**. A procurement approver decides it under **Approvals**.',
        ],
      },
      {
        title: 'Record quotations and award',
        steps: [
          'Open **Canvass and award** and choose the **Approved purchase request**.',
          'On a line, click **Record quotation**, choose the **Supplier**, enter the **Unit price**, and save. Repeat for each supplier.',
          'The cheapest is marked **lowest**. Click **Award** on the quotation you accept.',
          'If you award one that is not the lowest, give the reason when asked.',
        ],
      },
      {
        title: 'Create and submit a purchase order',
        steps: [
          'Open **Purchase orders** and click **Generate from awards…**.',
          'Tick the approved purchase requests, give the **Expected delivery** date, and click **Generate drafts**.',
          'Click **Open** on a draft and check the lines and the **Budget on approval** section.',
          'Click **Submit for approval**. Use **Discard draft** to throw away a draft you prepared.',
        ],
      },
      {
        title: 'Follow, print or cancel an order',
        steps: [
          'Read the **Status** column: **open**, **partially served**, **served**, or late.',
          'Click **Print** on any order that is not a draft.',
          'To cancel an approved order with nothing delivered, open it, click **Request cancellation…**, give the reason and submit. An approver decides it.',
        ],
      },
      {
        title: 'Record a CNAS from PS-DBM',
        steps: [
          'Open the **CNAS (PS-DBM)** tab and click **Record a CNAS**.',
          'Choose the approved purchase request, and type the **CNAS no.**, its date, the **APR no.** and the APR date as PS-DBM wrote them.',
          'Tick the items the certificate covers. Change the quantity only if PS-DBM certified fewer than requested.',
          'Click **Record**. Click **Print** on the certificate for the file copy.',
        ],
      },
      {
        title: 'Use a framework agreement',
        steps: [
          'Open **Framework agreements** and click **Record an agreement**.',
          'Fill in the reference, **Title**, **Supplier**, **From**, **To**, **Ceiling**, and the items with agreed prices. Click **Save draft**.',
          'Open the agreement and click **Submit for approval**.',
          'Once it is in force, open it, choose the **Request line** on an item and click **Call off**. Then generate the purchase order as usual.',
        ],
      },
      {
        title: 'Print the PPMP and the APP as of a date',
        steps: [
          'Open the **PPMP and APP** tab.',
          'Choose **PPMP per office** (one plan per end-user office and fund) or **APP (consolidated)** (the whole agency, with totals per fund and MOOE / CO).',
          'Set the **Plan year** and the **As of** date: the plan shows the rows approved on or before that date, each item as last amended by then, with supplemental items added during the year.',
          'Optionally choose an **Office (end-user)** and a **Fund**. A branch user sees only their own offices.',
          'Use **Export** for Excel, or **Print the GPPB form** for the printed form and its PDF.',
          'To add the GPPB columns (PAP code, type of project, pre-procurement conference, schedule of each activity, MOOE or CO, supporting documents, remarks) or to amend the plan, upload the **Annual procurement plan** under **Imports** with **plan_kind** SUPPLEMENTAL for a new item or AMENDMENT for a change to a planned item.',
        ],
      },
      {
        title: 'Print procurement reports',
        steps: [
          'Open the **Reports** tab.',
          'Use **Print a COA report** at the top, set **From** and **To**, and click **Print** for the Summary of purchase orders.',
          'View the register of processed purchase requests by category for the same dates.',
          'To compare prices, choose an item, or type its exact description, in **Item, or its exact description** and click **Show** for the ten lowest quotations.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Procurement hands approved orders to receiving and keeps the budget informed at each step.',
        items: [
          '**Budget:** pre-commits the budget when a request is approved, commits it when an order is approved, and releases it when an order is cancelled. A hard-controlled shortage waits for an override.',
          '**Suppliers:** takes the suppliers you choose for quotations, orders and agreements.',
          '**Inventory:** the item master kept there supplies the item codes and units a request must use.',
          '**Inventory:** sends the approved purchase order to receiving, to record deliveries against.',
          '**Property (PPE):** sends the order so accepted deliveries can be registered as property.',
          '**Accounts payable:** sends the order for the supplier invoice to be matched against it and the delivery.',
          '**Chart of accounts:** takes the account each request line is charged to.',
          '**Imports:** takes the annual procurement plan from the upload screen.',
          '**Approvals:** sends requests, orders, cancellations and agreements to a procurement approver.',
        ],
      },
    ],
    tips: [
      'A purchase request or order shows its history (submissions, approvals, changes) under **Show history**.',
      'The PPMP and APP follow the columns of the GPPB forms under RA 12009 and its 2025 IRR in a placeholder layout marked "(demo)". PCSO replaces it with the approved GPPB template under **Document templates** (Project Procurement Management Plan, Annual Procurement Plan), without a program change. The plan is **Indicative** before 1 January of its year and **Final** from then on.',
      'Every COA report opens in a print dialog with **Print**, **Save as CSV** and **Save as Excel**. The Excel file is a copy of PCSO\'s own workbook of the report, filled with the data.',
      'An approved request pre-commits the budget and an approved order commits it.',
      'If a hard-controlled budget is short, click **Request budget override…** under the warning. It is approved under **Approvals** first.',
      'If a soft-controlled budget is exceeded, you must type a reason before submitting.',
      'To cancel a draft request, open it and click **Cancel draft…**. Only its preparer can do this.',
    ],
  },

  '/inventory': {
    purpose:
      'Keeps the item master and warehouses, receives deliveries, issues stock to offices, and keeps stock records, counts and valuation right.',
    who: 'Supply officers keep items and issue stock. Inspection and acceptance officers accept deliveries. Requisitioners prepare requisitions. Inventory approvers and the Chief Accountant approve movements, adjustments and counts.',
    tasks: [
      {
        title: 'Keep items, categories and warehouses',
        steps: [
          'On **Items**, click **New item** or **Edit**. Fill in **Item code**, **Name**, **Category** and **Unit**.',
          'Leave **Kept in stock** on for supplies and give the **Reorder point** and **Critical level (safety stock)**. Click **Save**.',
          'Open **Categories and warehouses** to add a category (**Code**, **Name**, **Costing**) or a warehouse (**Code**, **Name**, **Office**).',
          'To change a category\'s costing method, click **Change method…** and submit it. The Chief Accountant approves it under **Approvals**.',
        ],
      },
      {
        title: 'Set an item\'s reorder point',
        steps: [
          'Open the **Items** tab and click **Edit** on the item.',
          'Make sure **Kept in stock** is on.',
          'Enter the **Reorder point**: the quantity at which the item should be ordered again.',
          'Enter the **Critical level (safety stock)**: the lowest quantity the office should ever hold.',
          'Click **Save**. The **Stock at its reorder point** alert (under **My alerts**) and the reorder report use the new levels from then on.',
        ],
      },
      {
        title: 'Receive a delivery',
        steps: [
          'Open **Receiving (IAR)**. **Purchase orders awaiting delivery** lists the approved orders.',
          'Click **Record delivery…** on the order. Choose the **Warehouse**, **Delivered** date and **Delivery receipt no.**',
          'For each line enter the quantity **Delivered** and **Accepted after inspection**, plus **Batch** and **Expiry** if they apply.',
          'Type the **Inspection remarks** and click **Save IAR draft**.',
          'Click **Submit for acceptance**. The inspection officer accepts it under **Approvals**, and the stock then enters the warehouse. Use **Print IAR** to print it.',
        ],
      },
      {
        title: 'Requisition and issue stock',
        steps: [
          'Open **Requisitions (RIS)** and click **New requisition**.',
          'Choose the **Requesting office**, **From warehouse** and **Fund**, type the **Purpose**, then choose each **Item** and **Quantity**.',
          'Click **Save draft**, then **Submit…** and confirm. The inventory approver approves it under **Approvals**.',
          'On an approved requisition, another person clicks **Issue…**, checks the quantities and clicks **Issue**.',
          'Click **Print RIS** to print the Requisition and Issue Slip.',
        ],
      },
      {
        title: 'Transfer, adjust or return stock',
        steps: [
          'Open **Transfers, adjustments, returns** and choose **Transfers**, **Adjustments** or **Purchase returns**.',
          'Click **New transfer**, **New adjustment** or **New purchase return** and fill in the form. For an adjustment choose the **Change**: **Remove (lost, damaged)** or **Add (found, correction)**.',
          'Click **Save draft**, then **Submit**. Stock moves only after approval under **Approvals**.',
        ],
      },
      {
        title: 'Count the stock',
        steps: [
          'Open **Physical counts** and click **Open a count**. Choose the **Warehouse**, **Fund** and **Count date**.',
          'Click **Print count sheet (RPCI)** to count from, then type each **Counted** quantity.',
          'Click **Save counts**. Use **Found an item not on the sheet** for extras.',
          'When all items are counted, click **Submit for approval**. The Chief Accountant approves it and the differences are posted.',
          'Click **Print RPCI** for the Report on the Physical Count of Inventories.',
        ],
      },
      {
        title: 'Print COA reports and analyse stock',
        steps: [
          'Open the **Reports** tab and use **Print a COA report** at the top.',
          'Choose the report, such as RSMI, Stock card, Supplies ledger card, Reordering point, IAR monitoring, RIS monitoring or Physical counts of inventories.',
          'Choose the **Item** if asked, set **From** and **To** or **As of**, and click **Print**.',
          'For valuation, aging or reconciliation, open **Valuation and reconciliation**, choose the **Analysis**, set the dates and **Fund**, and click **Print**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Receiving, issuing and counting stock are where deliveries become books entries and where the budget is used.',
        items: [
          '**Procurement:** takes the approved purchase order to receive against, and supplies the item master that requests use.',
          '**Suppliers:** takes the supplier shown on each delivery.',
          '**Budget:** moves the budget to actual when a delivery is accepted, and checks and uses it when a requisition is approved and when stock is issued.',
          '**Journal entries:** posts a journal entry when a delivery is accepted, when stock is issued, and when transfers, adjustments, returns and count differences are approved.',
          '**Posting rules:** decides which accounts those entries use.',
          '**Ledgers:** takes the book balance of the stock accounts, to reconcile against the stock records.',
          '**Property (PPE):** sends accepted deliveries here to be registered as property.',
          '**Accounts payable:** sends the accepted delivery for matching with the supplier invoice.',
          '**My alerts:** tells storekeepers on the bell about stock at its reorder point or critical level.',
        ],
      },
    ],
    tips: [
      'Click **History** on a row to see who prepared, submitted, approved and posted it, and when. The list also shows when each was approved (or issued, or signed) and the journal that posted it.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'The inventory summary, valuation and aging go by the office of each warehouse; the RSMI by the requesting office.',
      '**Write-downs** reduce the value of stock worth less than its cost to its net realizable value, after approval; the quantity stays, the stock card shows a revaluation line, and the loss is posted.',
      'Every COA report opens in a print dialog with **Print**, **Save as CSV** and **Save as Excel**. The Excel file is a copy of PCSO\'s own workbook of the report, filled with the data.',
      'Use **Draft purchase request for low stock** on **Items** to start a request from items at or below reorder point.',
      'You cannot issue a requisition you requested yourself.',
      'A draft IAR or a count in progress can be set aside with **Cancel draft…** or **Cancel count…**. Only the person who saved it can do so.',
      'A costing method can change only when no item of that category is in stock.',
    ],
  },

  '/property': {
    purpose:
      'Keeps the register of property, plant and equipment and semi-expendable property, from registration and assignment through depreciation to disposal.',
    who: 'Property officers register, tag, assign, count and dispose of property. Property approvers approve transfers, counts and disposals. The Chief Accountant approves classes, depreciation, impairments and reclassifications.',
    tasks: [
      {
        title: 'Register property',
        steps: [
          'Open **Classes** first if needed. Type the **Code** and **Name**, choose the **Kind**, and click **Request class**. The Chief Accountant approves it.',
          'On **Register**, find the delivery under **Accepted deliveries to register as property** and click **Register…**.',
          'Choose the **Class**, then type the **Serial no.**, **Model** and **Location** for each unit.',
          'Click **Register N unit(s)**. For property held before the system, click **Register opening property…** and submit it for approval.',
        ],
      },
      {
        title: 'Assign property on a PAR or ICS',
        steps: [
          'On **Register**, tick the items in storage (one kind and one fund).',
          'Click **Assign on PAR…** or **Assign on ICS…**.',
          'Choose the **Employee**, **Issue date** and any **Remarks**, then click **Issue PAR** or **Issue ICS**.',
          'On **PAR / ICS**, click **Acknowledged…** when the employee signs, and **Open** then **Print PAR** or **Print ICS** to print.',
        ],
      },
      {
        title: 'Tag, scan and read a property card',
        steps: [
          'Click a property number on **Register** to open its card.',
          'Click **Tag**, then **Issue tag** or **Replace tag**, and **Print label**.',
          'Click **Property card** to print it, or **PPE ledger card** for PPE.',
          'On **Scan**, scan the tag or type the property number and click **Open property card**.',
        ],
      },
      {
        title: 'Transfer or return property',
        steps: [
          'Open **Transfers and returns** and click **New transfer or return**.',
          'Choose the **Type**, **From (holder)** and, for a transfer, **To**. Give the **Date** and **Reason**.',
          'Tick the items and type each **Condition**. Click **Save draft**, then **Submit**.',
          'The property approver approves it under **Approvals**. Click **Print PTR** to print it.',
        ],
      },
      {
        title: 'Run depreciation and record an impairment',
        steps: [
          'Open **Depreciation**, choose the **Month** and click **Prepare run**.',
          'Click **Open** to check the amounts, then **Submit**. The Chief Accountant approves it under **Approvals**.',
          'For an impairment, open **Impairment** and click **Record an impairment**.',
          'Choose the **Property**, then enter the **Date**, **Recoverable amount** and **Basis**, then click **Submit for approval**.',
        ],
      },
      {
        title: 'Count property and dispose of it',
        steps: [
          'Open **Physical counts**, click **Start a count**, choose **Property** (**PPE (RPCPPE)** or **Semi-expendable (RPCSP)**), the **Office**, **Fund**, **Count date** and **Inventory committee**.',
          'Scan each tag in **Scan item**, then click **Submit for approval**. Click **Print RPCPPE** or **Print RPCSP** for the report.',
          'To dispose, open **Disposals**, click **New disposal**, choose the **Mode of disposal**, **Date** and **Basis**, and tick the items.',
          'Click **Save draft**, then **Submit**. The property approver approves it under **Approvals**.',
        ],
      },
      {
        title: 'Print COA reports and forms',
        steps: [
          'Open **Reports** and use **Print a COA report** at the top for the Lapsing schedule, Asset master list, Property inventory form, PARs issued, ICSs issued and other period reports.',
          'Open **Forms** and use **Print a COA report** for RLSDDP, RLSDDSP, IIRUP, IIRUSP, WMR, RSPI, RegSPI, SPC and SPLC.',
          'Choose the report, any **Accountable officer** or class it asks for, and the dates, then click **Print**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Property is registered from accepted deliveries and then posts to the books at each change in its life.',
        items: [
          '**Inventory:** takes accepted deliveries to register as property.',
          '**Procurement:** takes the purchase order behind a delivery, for its supplier, price and account.',
          '**Employee receivables:** takes the employee list, to assign property and show what each person holds.',
          '**Journal entries:** posts a journal entry for depreciation, impairment, transfers, adjustments, disposals and semi-expendable issues on an ICS.',
          '**Posting rules:** decides which accounts those entries use.',
          '**Approvals:** sends classes, depreciation, impairments, transfers, counts and disposals for approval.',
          '**Document numbering:** gives each PAR, ICS, PTR and disposal its number.',
          '**My alerts:** tells property users on the bell when warranties, insurance or leases are ending.',
        ],
      },
    ],
    tips: [
      'The property card shows when each event was recorded, and the asset\'s history under **Show history**.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'The asset master list and the lapsing schedule go by the office each asset belongs to.',
      'Computer software and other intangible assets are a class of kind **Intangible asset (amortized)**: they are amortized monthly like PPE and issued on a PAR.',
      'A lease where PCSO is the lessee is measured under PFRS 16 from **Forms and reports › Report on lease of real properties › Right-of-use (PFRS 16)**: the liability is the present value of the rentals; each month-end posts its interest and the depreciation.',
      'Property not received on an IAR is registered with how it was acquired: held before the system (nothing posted), donated (at fair value), transferred in from another agency (at its carrying amount) or construction completed (out of construction in progress).',
      'A PPE class can be **Not depreciated** (land, construction in progress). With the depreciation policy MID_MONTH, property acquired on or before the 15th is depreciated from that month, otherwise from the next (GAM).',
      '**Revise estimate** changes the useful life and residual value from now on, after approval. **Impair** with a recoverable amount above the book value reverses an earlier impairment, up to the losses recognized.',
      'Semi-expendable classes need an estimated useful life. Once PCSO sets the low-valued limit (₱5,000 under COA Circular 2022-004), low- and high-valued items go on separate ICSs, and a low-valued item\'s accountability ends by itself when its useful life runs out.',
      'Report lost, stolen or damaged property under **Lost property and relief**, so the relief from accountability is followed.',
      'Every COA report opens in a print dialog with **Print**, **Save as CSV** and **Save as Excel**. The Excel file is a copy of PCSO\'s own workbook of the report, filled with the data.',
      'Each employee can see and print what they hold under **My accountability**.',
      'Repairs are tracked on **Repairs**: send an item from its card, then click **Returned** when it is back.',
      'Property taken out of the premises goes on a gate pass: click **Gate pass** on its card, give who carries it out, why and when it comes back. **Gate passes** lists them, flags the overdue ones and prints the register; click **Returned** when the item is back. The item stays with its accountable officer.',
      'Contract-of-service and job-order workers are not regular accountable officers. Mark them in the employee master (**Employment**), and print their **Letter of undertaking** from **Reports**.',
      '**Activity** refreshes every 10 seconds. Turn off **Update every 10 seconds** to pause it.',
      'The lease register is kept under **Forms**, in **Report on lease of real properties**.',
    ],
  },

  '/budget': {
    purpose:
      'Shows the approved budget of a fiscal year by fund, office and account, and how much is pre-committed, committed, actual and disbursed. It is also where proposals, amendments and overrides are requested.',
    who: 'Budget Officers prepare proposals and amendments. Budget Approvers decide them under Approvals. Accountants, AP Clerks, auditors and others can view, and some can request overrides.',
    tasks: [
      {
        title: 'Prepare a budget proposal',
        steps: [
          'Type the **Fiscal year** at the top and open the **Preparation** tab.',
          'Click **New proposal**, check the **Title** and fill in **Basis (approved sales and expenditure plans)**.',
          'For each line choose the **Kind**, **Fund**, **Office**, account, **Phasing** and **Annual amount**. Click **Add line** for more.',
          'Click **Save draft**. Open it and click **Submit for approval**. The Budget Approver decides it under **Approvals**.',
        ],
      },
      {
        title: 'Follow how the budget is used',
        steps: [
          'Open the **Utilization** tab and choose a **Fund**, or leave **All funds**. To see one sector, department or branch, choose it under **Report by**.',
          'Read each line\'s **Budget**, **Pre-committed**, **Committed**, **Actual**, **Disbursed**, **Available** and **Used**.',
          'Click a row to open its **Budget ledger** with every entry and the document behind it.',
        ],
      },
      {
        title: 'Request a budget amendment',
        steps: [
          'Open **Amendments** and click **Request amendment**.',
          'Choose the **Kind**: supplemental, reduction or realignment, and enter the **Authority (e.g. board resolution)**.',
          'On each line choose **Fund**, **Org unit** and **Account** and type the **Change (+/−)**.',
          'Type the **Reason** and click **Submit for approval**. The Budget Approver decides it under **Approvals**.',
        ],
      },
      {
        title: 'Request a budget override',
        steps: [
          'Open **Overrides** and click **Request override**.',
          'Choose the **Document type** and the **Document** that is waiting for its budget check.',
          'Choose the **Budget line**, check the **Amount beyond the budget**, and enter **Why the budget must be exceeded**.',
          'Click **Submit for approval**. Once approved, the document can go ahead once.',
        ],
      },
      {
        title: 'Print budget reports and compare with the procurement plan',
        steps: [
          'Open **Reports**, choose the **Report** and fill in the month choices it shows.',
          'Choose a **Fund**, or **All**, and click **Print**.',
          'Open **APP vs actual** and choose a **Fund** to compare the procurement plan with what was ordered.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'The budget is the limit that other modules check before they commit or spend.',
        items: [
          '**Procurement:** pre-commits and commits the budget as requests and orders are approved.',
          '**Inventory:** uses the budget when deliveries are accepted and stock is issued.',
          '**Accounts payable:** checks and uses the budget for supplier invoices and disbursement vouchers.',
          '**Employee receivables:** records the expenses of an approved liquidation against the budget.',
          '**Chart of accounts:** takes the accounts a budget line can use.',
          '**Ledgers:** takes actual income, for the budget reports.',
          '**Approvals:** sends proposals, amendments and overrides to the Budget Approver.',
          '**Imports:** takes the approved budget when it is loaded in bulk.',
        ],
      },
    ],
    tips: [
      'An approved budget is never edited in place. Changes go through an amendment.',
      'Under soft control the system asks for a reason when a budget is exceeded. Under hard control the document is refused until an override is approved.',
      'The **Overrides** tab lists requests for the fiscal year shown at the top.',
      'The approved budget can also be loaded in bulk under **Imports**.',
    ],
  },

  '/coa-statements': {
    purpose:
      'Shows the four financial statements TOR 6.4 requires: financial position, comprehensive income, changes in equity and cash flows. They are laid out on the account groups of the COA chart for government corporations and need nothing set up. The statement of comprehensive income ends with other comprehensive income (revaluation surplus; fair value changes of investments at FVOCI). A fifth, the statement of profit or loss in the PFRS 18 categories, shows operating profit and profit before financing and income taxes, using the investing and financing accounts in setting fr.pfrs18-categories.',
    who: 'Accountants, the Chief Accountant, the Controller, management and auditors.',
    tasks: [
      {
        title: 'See a statement',
        steps: [
          'Choose the **Statement**: **Complete set** shows all four, one after another; or pick one, such as the **Statement of Financial Position** (the balance sheet).',
          'In **Up to the end of**, choose the month the figures run to. The page starts on the current month.',
          'Choose a **Fund**, or leave **All funds**.',
          'In **Compare with**, choose how many earlier years to show beside this one.',
        ],
      },
      {
        title: 'Record a provision, contingency, related party or later event',
        steps: [
          'Open the **Disclosures (PAS 10, 24, 37)** tab and choose the **Year**.',
          'Click **Record a disclosure** and choose **What is disclosed**. The window explains each kind.',
          'Fill in the details. A provision needs its amount; a related party needs the party and its relationship; an event after the reporting period needs its date (after December 31) and whether it is adjusting.',
          'Click **Save**. Someone other than you approves it with **Approve**.',
          'Approved items print as schedules: in **Financial statements**, **Notes to the statements**, write a note and choose the schedule.',
        ],
      },
      {
        title: 'Print or save a statement',
        steps: [
          'For all four: choose **Complete set** and click **Print the complete set**. Each statement prints on its own page.',
          'For one statement: click **Print** under its title. It prints with the agency name and address, beside last year\'s figures.',
          'In the print window, click **Save as CSV** to keep a copy you can open in Excel.',
        ],
      },
    ],
    sections: [
      {
        title: 'How the figures are made',
        items: [
          'Every figure comes from posted journals; drafts and journals waiting for approval are left out.',
          'Lines add up the account groups of the Revised Chart of Accounts for Government Corporations (COA Circular 2020-002), for example **Receivables, net** is every account under 103.',
          'Until the year is closed, its income and expenses are shown inside **Retained earnings/(deficit)**, so the statement of financial position still balances.',
          'The statement of cash flows uses the direct method: each line is the cash that journals with those accounts brought in or paid out. Cash is the chart\'s group 101 (Cash and Cash Equivalents), the same accounts as the cash line of the statement of financial position, so the two agree.',
          'Lines with nothing in every year shown are left out.',
        ],
      },
      {
        title: 'How it differs from Financial statements',
        items: [
          '**Financial statements** shows the layouts PCSO approves itself, line by line, with their authority. This page needs no layout and follows the chart\'s groups.',
          'Both read the same posted journals, so the same accounts give the same figures.',
        ],
      },
    ],
    tips: [
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'If a yellow warning lists accounts, those accounts have amounts but sit outside the chart\'s groups; ask for them to be moved under the right group in **Chart of accounts**.',
      'The Prize, Charity and Operating Fund utilization statements will follow once PCSO gives their format.',
    ],
  },

  '/management-reports': {
    purpose:
      'Gives system-wide reports: the accomplishment report of what every module did in a period, and a cash-flow forecast for each fund.',
    who: 'Accountants, the Chief Accountant, the Controller, the Treasurer and auditors.',
    tasks: [
      {
        title: 'Run the accomplishment report',
        steps: [
          'Stay on the **Accomplishment report** tab.',
          'Choose the **Period**: **Month**, **Quarter**, **Semester**, **Year** or **Dates**.',
          'For the first four, pick a month in **Containing**. For **Dates**, fill in **From** and **To**.',
          'Choose a **Fund**, or leave **All funds**.',
          'Read the report, then click **Print** to print it.',
        ],
      },
      {
        title: 'Run the cash-flow forecast',
        steps: [
          'Open the **Cash-flow forecast** tab.',
          'Choose a **Fund**, or leave **All funds**.',
          'In **By**, choose **Week** or **Month**, and choose **Periods ahead**.',
          'Read the opening, receipts expected, payments expected and closing for each period. A warning shows where cash runs short.',
          'Click **Print** to print the forecast.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'This screen only reads; every figure comes from the module that keeps it.',
        items: [
          "**Journal entries:** reports the period's journals and ledger activity.",
          '**Financial statements:** reports the statement layouts approved in the period.',
          '**Cash management:** reports collections, deposits and transfers, and supplies the cash position for the forecast.',
          '**Checks:** reports checks prepared, released and stale.',
          '**Accounts payable:** reports vouchers and invoices, and supplies approved vouchers as expected payments for the forecast.',
          '**Accounts receivable:** reports remittances and agent balances, and supplies expected receipts for the forecast.',
          '**Billing and e-invoices:** reports bills and payments, and supplies unpaid bills as expected receipts.',
          '**Procurement:** reports requests and orders.',
          '**Inventory:** reports deliveries and issues.',
          '**Property (PPE):** reports registrations, transfers and disposals.',
          '**Budget:** reports budget changes and use.',
        ],
      },
    ],
    tips: [
      'A report covers at most one year, and **From** must not be after **To**.',
      'The forecast counts only open documents, such as unpaid bills and approved vouchers. It does not guess collections nobody has billed yet.',
    ],
  },

  '/financial-reports': {
    purpose:
      'Runs the financial statements, the Prize, Charity and Operating Fund utilization reports and the trial balance for any dates (TOR 6.1-6.10): one column for the dates, or daily, monthly, quarterly, semi-annual or yearly columns side by side, with comparisons as of other dates and the variance in pesos and percent. Filters: fund, office (with the offices below it) and Report by (sector, region, branch …). For the whole agency the head office and branch reciprocal accounts can be offset, with the elimination entries shown.',
    who: 'Accountants, the Chief Accountant, the Controller, management and auditors.',
    tasks: [
      {
        title: 'Run a statement for any dates',
        steps: [
          'On **Financial statements**, choose the **Statement**: a COA statement, a fund utilization report or one of PCSO\'s approved layouts.',
          'Pick a shortcut under **Dates** or fill in **From** and **To (as of)**.',
          'In **Columns**, choose **Monthly**, **Quarterly**, **Semi-annual**, **Yearly** or **Daily** to see the periods side by side, with a total for the dates.',
          'The Statement of Changes in Equity also shows each component of equity (government equity, retained earnings, other components) side by side for the whole dates, as COA prints it.',
          'Click **Add a comparison date** to compare with the same dates a year earlier (change the date if needed); the variance and percentage appear beside it.',
          'Choose a **Fund**, an **Office** or **Report by** to narrow the report; leave them for the whole agency.',
          'Click an amount to see the accounts (or, for a total, the lines) that make it up for that column\'s dates, with your fund, office and Report by kept; from an account, **General ledger** opens its entries.',
          'Click **Export** at the top to save the report as an Excel workbook or CSV, or to print it or save it as PDF.',
        ],
      },
      {
        title: 'See how a fund was used',
        steps: [
          'Open **Fund utilization** and choose the Prize, Charity or Operating Fund report.',
          'Choose the dates. The report shows the fund balance at the start, its allocation, its utilization by purpose and the balance at the end.',
          'Below it, the fund\'s share of the net receipts is compared with the share the law sets (RA 1169 as amended by BP 42: 55%, 30% and 15%). The Operating Fund\'s share is a limit, so its spending is checked against it.',
          'The format in use is an approved statement layout (FUND_UTIL_PRIZE, FUND_UTIL_CHARITY or FUND_UTIL_OPERATING), built on the charter and the COA chart; the demo approves one for each fund. PCSO may replace it by proposing a new version of the layout under Financial statements, effective from a later date. Without an approved layout the built-in default format is used. The legal shares and the accounts that hold the allocation are the setting fr.fund-utilization.',
        ],
      },
      {
        title: 'Run the trial balance at any level',
        steps: [
          'Open **Trial balance** and choose the dates; with **From** and **To** on the same day it is the daily trial balance.',
          'Under **Level**, keep **Posting accounts** or roll up to a level of the chart (level 1 is the account classes).',
          'Under **Group by**, show it per fund, office (cost centre), area, region or branch, or choose **Chart segment** and the **Segment** (a program or project, for example) to show it per value of that segment; lines without a value are together.',
          'Tick **Pre-closing** for the trial balance before the year\'s closing entries; the post-closing trial balance is under Ledgers.',
          'With **Posting accounts**, click an account to open its general ledger for the same dates, fund and office.',
          'For the whole agency, tick **Consolidated** to offset the reciprocal accounts; the elimination entries and any reciprocal difference not yet reconciled are listed below (the reconciliation itself is under Ledgers, Branches and consolidation).',
          'Click an amount of a consolidated statement to see its accounts: each reciprocal account is shown as booked with its elimination entry (marked **Consolidation**) under it, so the accounts add up to the consolidated amount.',
        ],
      },
    ],
    tips: [
      'Figures come from the posting dates of posted journals, so a report as of any day is possible, not only month ends.',
      'Balance-sheet statements show the balance at the end of each column; income statements and fund reports show the movement within each column.',
    ],
  },
  '/adhoc-reports': {
    purpose:
      'Lets you build your own report: choose a set of records, columns, filters and a period, run it, and view it as a table, pivot or chart, export it to CSV, print it, or save it.',
    who: 'Any user allowed to run ad hoc reports. You see only the records you may also read in their own module.',
    tasks: [
      {
        title: 'Build and run a report',
        steps: [
          'Choose the **Records**, for example disbursement vouchers, agents\' receivables, posted journal lines or the property register.',
          'Under **Period**, fill in **From** and **To**.',
          'Under **Columns**, choose the field for each column. Leave **Show** to list values, or choose a summary such as **Total** or **Count**. Click **Add column** for more.',
          'Under **Filters**, click **Add filter** and choose the field, the condition and the value.',
          'Click **Run report**. Click a column heading to sort.',
        ],
      },
      {
        title: 'Summarise by group',
        steps: [
          'Give at least one column a summary such as **Total**. Columns without a summary then become the groups.',
          'For a date column, choose **By day**, **By month**, **By quarter** or **By year**.',
          'Click **Run report**.',
          'Use **Table**, **Pivot** or **Chart** above the result to change the view.',
        ],
      },
      {
        title: 'Have a saved report run on a schedule',
        steps: [
          'Save the report first (see below), or use one shared with you.',
          'Under **Scheduled reports**, choose the **Saved report**, how often it **Runs** (daily, weekly, monthly, quarterly, semi-annually or yearly) and the dates it is **Covering** (for example the month before).',
          'Click **Schedule**. Each run is made as you, so it holds only the records you may read; the bell tells you when it is ready (and an e-mail if your address is on file).',
          'Click **Runs** to download a run as CSV, **Run now** to run it at once, or **Cancel** to stop the schedule.',
        ],
      },
      {
        title: 'Export or print',
        steps: [
          'Click **Export CSV** to download the report for a spreadsheet. You do not need to run it first.',
          'After running, click **Print** to print the result.',
        ],
      },
      {
        title: 'Save and reuse a report',
        steps: [
          'Click **Save…** (or **Save as…** for a new or someone else\'s report) and type a **Name**.',
          'If allowed, tick **Share with others who may read these records**, then click **Save**.',
          'In **Saved reports**, click **Open** to load one, set the period and click **Run report**.',
          'Click **History** to see earlier versions, **Remove** to take your own report out of the list, or **Start over** to clear the builder.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Ad hoc reports read the records of other modules; they do not store or change anything there.',
        items: [
          '**Journal entries:** offers posted journal lines as a set of records to report on.',
          '**Accounts payable:** offers disbursement vouchers as a set of records.',
          "**Accounts receivable:** offers agents' receivables as a set of records.",
          '**Property (PPE):** offers the property register as a set of records.',
          '**Audit log:** records every CSV export, and every save or removal of a saved report.',
        ],
      },
    ],
    tips: [
      'For the COA audit team\'s data extraction: the journal lines carry who prepared and approved each entry and when; there are also datasets of official receipts, checks, stock movements and the audit log. PCSO can raise the export limit (rpt.export-row-limit).',
      'The period is not saved with a report. Choose it each time you run it.',
      'The screen shows at most 5,000 rows; the totals always cover every row. Narrow the period or add filters if there are more.',
      'Each CSV export is recorded in the audit trail.',
    ],
  },
}
