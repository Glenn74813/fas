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
          'Open the **Agents** tab and use **Search code or name**, **Area code**, **Region code** or **Branch code** to find the agent.',
          'To add an agent, click **New agent**. To change one, click **Edit** on its row.',
          'Fill in **Agency code**, **Agency name**, **Branch** and **Agent type**. Add the bond, expiry dates, address, e-mail and contact number if known, then save. The agency code cannot be changed later.',
          'Click **Ledger** on the agent\'s row and set **From** and **To** to see the opening balance, each entry, and the closing balance.',
          'To stop using an agent, edit it and turn **Active** off. Sales for an inactive agency are refused.',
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
          'For an unknown agency, click **Assign agency**, enter **Agency code it belongs to** and **Why (kept in the audit log)**, then assign.',
          'Click **Apply** to try again, for example after PCSO\'s rule is approved, or to release a held remittance.',
          'Click **Hold** on an irregular remittance and give the reason. It is not applied until someone applies it again.',
        ],
      },
      {
        title: 'Check balances, aging and daily remittances',
        steps: [
          'On **AR balance**, set **Sales up to** to see what is still owed by game, area and fund.',
          'On **Aging**, set **As of** and **Buckets (days)**, for example 30,60,90, to see each agency by age.',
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
      '**Allowance for impairment** ages the open receivables of a fund by days since the sales date and applies the loss rates PCSO approved (ar.impairment-rates); the difference from the allowance in the ledger is posted once another person approves it.',
      'A write-off is allowed only up to the limit PCSO has approved. Anything larger must be collected.',
      'A short or excess remittance waits as **waiting for rule** until PCSO approves how it is distributed.',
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
          'Optionally type the person\'s sign-in name in **FAS sign-in** and click **Find**, so they can see their own property accountability.',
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
          'Click **Print** to print one statement per employee to hand over.',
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
        title: 'Prepare, finalize and print a bill',
        steps: [
          'On the **Bills** tab, click **New bill**. Choose the **Customer**, **Fund** and **Billing office**, set the **Bill date** and **Due** date, and enter the **Particulars**.',
          'For each line fill in **Description**, **Kind**, **Charge**, **Revenue**, **Qty**, **Price**, **Discount** and **Tax**. Click **Add line** for more.',
          'Click **Save draft**. The bill shows **(draft)** until it is finalized.',
          'Open the bill and click **Finalize**. It gets its number and is posted, and normally goes to the BIR EIS queue.',
          'Click **Mark sent** once it goes to the customer, then **Print** to print it.',
        ],
      },
      {
        title: 'Cancel or correct a bill',
        steps: [
          'For a draft, click **Cancel draft** and give a reason. It is cancelled at once with no approval.',
          'For a finalized or sent bill, click **Request cancellation** and give the reason. The Billing Supervisor approves it under **Approvals**.',
          'To fix a bill that has no payment, click **Correct** and say what is being corrected. A corrected draft is prepared with the same lines for you to change and finalize.',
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
        title: 'Follow up customers and other tabs',
        steps: [
          'On **Customers**, search, click **New customer** or **Edit**, and use **Ledger** for a customer\'s balance and documents.',
          'On **Aging**, set **As of** to see each unpaid bill by days past due.',
          'On **Statements of account**, choose who the statements are for, set **As of** and click **Print**.',
          'On **Late-payment penalties**, set **As of** and click **Raise penalty bill** on an overdue bill. Finalize the draft it creates.',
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
          '**Approvals:** sends cancellations, voids, notes and templates to the Billing Supervisor.',
          '**Document numbering:** gives each bill, payment, e-invoice and note its number.',
          '**Organization structure:** takes the billing and collecting offices you choose.',
          '**Notifications (the bell):** tells billing users about overdue bills, and the administrator when a document sent to the BIR queue fails or is held.',
          "**Management reports:** feeds the cash-flow forecast with expected receipts from unpaid bills and the accomplishment report with the period's activity.",
        ],
      },
    ],
    tips: [
      'Only the person who prepared a draft can edit its narrative and finalize it.',
      'A bill with payments cannot be cancelled. Void the payments first.',
      'Use **Cash sale** on the **Payments** tab to record a bill and its payment in one step with an e-invoice.',
      'Use **Recurring bills** for regular charges and **Templates** to submit a new bill or invoice layout for approval.',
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
          'Under **Items**, fill in **Office charged**, **Account**, **Item code**, **Description**, **Unit**, **Qty** and **Est. unit cost** for each line. Click **Add item** for more.',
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
        title: 'Use a framework agreement',
        steps: [
          'Open **Framework agreements** and click **Record an agreement**.',
          'Fill in the reference, **Title**, **Supplier**, **From**, **To**, **Ceiling**, and the items with agreed prices. Click **Save draft**.',
          'Open the agreement and click **Submit for approval**.',
          'Once it is in force, open it, choose the **Request line** on an item and click **Call off**. Then generate the purchase order as usual.',
        ],
      },
      {
        title: 'Print procurement reports',
        steps: [
          'Open the **Reports** tab.',
          'Use **Print a COA report** at the top, set **From** and **To**, and click **Print** for the Summary of purchase orders.',
          'View the register of processed purchase requests by category for the same dates.',
          'To compare prices, type an **Item code or exact description** and click **Show** for the ten lowest quotations.',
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
          'Enter the **Property number**, **Date**, **Recoverable amount** and **Basis**, then click **Submit for approval**.',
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
          'Open the **Utilization** tab and choose a **Fund**, or leave **All funds**.',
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
