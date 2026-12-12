import type { PageHelp } from './types'

/** Increment 86, collections and deposits (TOR 10.2): the cashier's session, bank account assignment, deposit slips, the summary. */
export const COLLECTIONS_TASKS: Record<string, PageHelp['tasks']> = {
  '/cash': [
    {
      title: 'Open and close your cashier session (cash count)',
      steps: [
        'On the **Cashier** tab choose **Open session** and enter the **Change fund received**. If you skip this, your first receipt of the day opens a session with no change fund.',
        'The panel shows your receipts, the cash and checks collected, and the **Cash on hand** you should hold: the change fund plus the cash of your receipts not yet deposited.',
        'At the end of the day choose **Close and count cash**, and enter the pieces of each bill and coin. The total is compared with the cash you should hold.',
        'If the count is short or over, give the **Explanation** and choose **Close session**. The shortage or overage goes to your supervisor (the Treasurer) under **Approvals**; on approval a shortage is charged to you as a receivable and an overage is recorded as income (as PCSO maps them in the posting rules). It then shows under **Dishonored checks and cash counts**, where a shortage is restituted.',
        'Choose **Print the count** for the cashier\'s collections and cash count, to be signed with the person who witnessed the count. A closed count cannot be changed.',
      ],
    },
    {
      title: 'Give change',
      steps: [
        'When the payor hands over more cash than is due, enter it in **Cash tendered** before choosing **Issue receipt**. The change is shown and kept on the receipt.',
        'A receipt is for the whole order of payment: partial payments are refused, and change is given only on cash, never on a check.',
        'Postdated checks and stale checks (dated more than 180 days ago, or as PCSO sets in its collection rules) are refused.',
      ],
    },
    {
      title: 'Take a card or bank-transfer payment',
      steps: [
        'In **Cashier**, find the order of payment and set the payment method to **Card** or **Bank transfer**. Use **Add payment** to split the amount across cash, check, card and transfer.',
        '**Card**: choose the card, enter only its **Last 4 digits** (the full card number is refused and never kept), the **Terminal ID** and the **Approval code** from the charge slip.',
        '**Bank transfer**: enter the payor\'s bank or e-wallet, the transfer **Reference no.**, the **Transfer date** and the **PCSO account credited** (an account of the order\'s fund).',
        'The receipt posts each part to its own account: cash and checks to undeposited collections, a card payment to card payments to be settled, and a transfer straight to the bank account credited. Card and transfer payments do not go on a deposit slip.',
        'Receipts are numbered per cashier where the office has its own setting (**cash.receipt-numbering**): each cashier\'s receipts carry the cashier\'s code and run in a series of their own.',
      ],
    },
    {
      title: 'Record the bank\'s settlement of card payments',
      steps: [
        'Open the **Card settlements** tab. **Not yet settled only** lists the card payments waiting for the acquiring bank.',
        'Tick the payments in the bank\'s settlement report (one fund at a time) and choose **Record settlement**.',
        'Choose the **PCSO account credited**, the **Date credited**, the bank\'s settlement reference and its **fee** (merchant discount). The net credited is posted to the bank account, the fee to bank charges, and the card payments are cleared.',
        'A settlement is kept as recorded. A receipt whose card payment was settled cannot be cancelled.',
      ],
    },
    {
      title: 'Assign receipts to a bank account before deposit',
      steps: [
        'Open the **Receipts and bank accounts** tab. Every receipt of the dates chosen is listed with its fund, cashier, cash, check, tendered and change, and its bank account.',
        'Choose **Show: Not yet assigned to a bank account** to see what still needs an account.',
        'Tick the receipts (of one fund), choose **Assign to a bank account** and pick an account of that fund.',
        'To move receipts already assigned, do the same with the other account and give the **Reason**. Each assignment is kept: **History** on the receipt shows who moved it, when and why.',
        'A deposit takes only receipts assigned to its account, or not yet assigned (they are assigned to it as they are deposited).',
      ],
    },
    {
      title: 'Prepare the deposit slip',
      steps: [
        'On the **Deposits and register** tab choose the **Bank account** and the **Deposit date**, and tick the receipts to deposit.',
        'Enter the **Bills and coins** of the cash being deposited (they must add up to the cash), then choose **Record deposit**.',
        'Choose **Print deposit slip**: it shows the bank, account name and number, date, the cash by bill and coin, each check with its bank, number and date, the total in words and the receipts deposited.',
      ],
    },
    {
      title: 'Record the bank\'s validation and follow deposits in transit',
      steps: [
        'Under **Deposit slips**, find the deposit and choose **Record validation**. Enter the validation or transaction reference the bank printed or stamped on the slip, and the date.',
        'Choose **Show: In transit** to list deposits not yet credited on a bank statement. A deposit stops being in transit when the bank reconciler matches it to the statement.',
      ],
    },
    {
      title: 'Summarize collections and deposits per fund and by type',
      steps: [
        'Open the **Collection summary** tab and choose the **From** and **To** dates (and **Report by** for a sector, region or branch).',
        'The first table gives, per fund (operating, charity, prize), the receipts, cash, checks, total collected, deposited and what was still undeposited at the end of the period. Click a fund to open its receipts.',
        'The next tables give the collections by nature of collection and by type (cash, check), the deposits per bank account with the amount in transit, and the cashier sessions with their counts.',
        'Use **Export** to save every table as an Excel workbook or CSV, or to print it.',
      ],
    },
  ],
}
