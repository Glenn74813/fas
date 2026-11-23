import type { PageHelp } from './types'

export const TREASURY_PAYABLES_HELP: Record<string, PageHelp> = {
  '/cash': {
    purpose:
      'Handles orders of payment, collection at the counter, deposits, bank accounts and transfers between accounts. Every receipt, deposit and transfer posts to the ledger as it happens.',
    who: 'Collecting and billing officers issue orders of payment, cashiers collect and deposit, treasury officers request bank accounts and transfers, and the Treasurer approves the sensitive steps. You see only the tabs your role allows.',
    tasks: [
      {
        title: 'Issue an order of payment',
        steps: [
          'Open the **Orders of payment** tab and choose **New order of payment**.',
          'Choose the **Fund** and the **Collecting office**.',
          'Enter the **Payor name**, and the **Payor address**, **Payor TIN** and **Reference** if you have them.',
          'For each charge, choose the **Nature of collection** and enter the **Particulars** and the **Amount**. Use **Add charge** for more lines.',
          'Choose **Issue**, then give the order number to the payor, who takes it to the cashier.',
        ],
      },
      {
        title: 'Collect a payment and issue the official receipt',
        steps: [
          'Open the **Cashier** tab.',
          'Type the **Order of payment number** and choose **Find**.',
          'For each payment, choose **Cash** or **Check** and enter the **Amount**. For a check, also enter the **Check no.**, the **Bank** and the **Check date**. Use **Add payment** for a mixed payment.',
          'Make sure the amounts received add up exactly to the order total.',
          'Choose **Issue receipt**. The receipt then appears under **Undeposited receipts**.',
        ],
      },
      {
        title: 'Cancel an official receipt',
        steps: [
          'On the **Cashier** tab, find the receipt under **Undeposited receipts** and choose **Cancel**.',
          'Enter the reason and choose **Request cancellation**.',
          'The Treasurer decides under **Approvals**. If approved, the receipt is voided and the order of payment opens again.',
        ],
      },
      {
        title: 'Record a deposit',
        steps: [
          'Open the **Deposits and register** tab. The **New deposit** section is at the top.',
          'Choose the **Bank account** and check the **Deposit date**.',
          'Tick the undeposited receipts you are depositing. The totals of your selection show below the list.',
          'Choose **Record deposit**. The deposit gets a deposit slip number.',
        ],
      },
      {
        title: 'Request a new bank account or a fund transfer',
        steps: [
          'To open an account, go to the **Bank accounts** tab and choose **Open bank account**. Fill in the account details, the **GL cash-in-bank account** and the **Reason / authority**, then choose **Submit for approval**.',
          'To move money, open the **Fund transfers** tab and choose **Request transfer**.',
          'Choose the **From** and **To** accounts, enter the **Amount**, the **Transfer date** and the **Purpose**, then choose **Submit for approval**.',
          'The Treasurer approves under **Approvals**. Requests wait under **Awaiting approval** or show as pending until decided.',
        ],
      },
      {
        title: 'View the collections and deposits register',
        steps: [
          'Open the **Deposits and register** tab.',
          'Under **Collections and deposits register**, set **From** and **To**.',
          'Read the **Totals by fund**, the receipts of the period and the **Deposits** list.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Cash management is where money enters and moves between bank accounts, and it feeds the ledger and the payment screens.',
        items: [
          '**Journal entries:** posts a journal entry for each official receipt, each deposit, each fund transfer and each cash payment of a voucher. Cancelling a receipt reverses its entry.',
          '**Chart of accounts:** a new bank account is tied to a cash-in-bank account from the chart, and the posting accounts come from the approved posting rules.',
          '**Accounts payable:** takes approved vouchers that are to be paid in cash and marks them paid once the cash is given out.',
          '**Suppliers:** takes the payee of a cash payment from the supplier list.',
          '**Checks:** shares the bank accounts, and the checks screen uses them for check booklets and the cash position.',
          '**Bank reconciliation:** shares the deposits and bank accounts, and deposits in transit are matched to the bank statement there.',
          '**Accounts receivable:** the bank accounts here are the ones used when remittances and transfers are recorded.',
          '**Approvals:** sends receipt cancellations, new bank accounts and fund transfers to the Treasurer for a decision.',
          '**Document numbering:** order of payment, receipt and deposit slip numbers come from the numbering series.',
        ],
      },
    ],
    tips: [
      'The **Investments** tab keeps time deposits, treasury bills and bonds: a placement is approved by the treasurer, interest is accrued at each month-end, and **Record maturity** enters the proceeds.',
      'Under **Deposits and register**, print the COA **Report of Collections and Deposits** for a period.',
      'The person who issued an order of payment cannot collect it; another person must.',
      'Only an unpaid order can be cancelled. A paid order is reopened by cancelling its receipt.',
      'Only an undeposited receipt can be cancelled. The Cancel button disappears once the receipt is deposited.',
      'A deposit must use receipts of the same fund as the bank account and cannot be dated in the future.',
      'Bank account numbers are shown masked. Users allowed to see them can choose **Reveal**, and each reveal is recorded.',
      'New bank accounts and transfers take effect only after the Treasurer approves them.',
    ],
  },

  '/checks': {
    purpose:
      'Pays approved disbursement vouchers by check, or in cash through the disbursing officer, and controls check signing, release, cancellation, stale checks, booklets and the treasury reports.',
    who: 'Check preparers, the two check signatories, disbursing officers, bank reconcilers, accountants, the Treasurer and auditors. You see only the actions your role allows.',
    tasks: [
      {
        title: 'Register a check booklet',
        steps: [
          'Open the **Cash position and booklets** tab and choose the **Bank account**.',
          'Enter the **First no.**, the **Last no.** and the **Digits** (the printed length of the number).',
          'Choose **Register booklet**.',
          'Check that the booklet appears in the list with its **From**, **To** and **Next** numbers.',
        ],
      },
      {
        title: 'Prepare a check for an approved voucher',
        steps: [
          'Open the **To prepare** tab. It lists approved vouchers that do not yet have a check.',
          'Choose **Prepare check** on the voucher.',
          'Choose the **Bank account** and check the **Check date**.',
          'Choose **Prepare**. The check takes the next number in the booklet and shows as prepared.',
          'To prepare several at once, tick two or more vouchers of the same fund and choose **Prepare checks for N selected**.',
        ],
      },
      {
        title: 'Pay a voucher in cash',
        steps: [
          'On the **To prepare** tab, choose **Pay in cash** on the voucher.',
          'Check the payee, the amount and the **Payment date**.',
          'Enter **Received by**, the name of the person who received the cash.',
          'Choose **Pay**.',
        ],
      },
      {
        title: 'Sign and release a check',
        steps: [
          'Open the **Checks** tab and use the **Status** filter to find prepared or partly signed checks.',
          'Choose **Countersign** or **Sign (principal)** on the check. The **Signatures** column shows a tick for each signature.',
          'When both signatures are given the check is available. A disbursing officer chooses **Release**.',
          'Enter **Received by** and choose **Release**.',
        ],
      },
      {
        title: 'Cancel a check or tag it stale',
        steps: [
          'On the **Checks** tab, choose **Cancel** on a check that has not been released, or **Tag stale** on a released check.',
          'Enter the reason and choose **Submit for approval**.',
          'The Treasurer decides under **Approvals**. A cancelled check returns its voucher to **To prepare**.',
        ],
      },
      {
        title: 'See the cash position or print a report',
        steps: [
          'Open **Cash position and booklets**, choose the **Bank account** and read the book balance and the checks not yet released.',
          'To send the bank a Positive Pay file, set **From** and **To** beside **Positive Pay file of checks dated** and choose **Positive Pay file (generic CSV)**.',
          'For reports, open the **Reports** tab, choose the report and its filters, then choose **Print**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Checks turn approved vouchers into payments and hand the result back to Accounts payable and the ledger.',
        items: [
          '**Accounts payable:** takes approved disbursement vouchers to pay, and marks the voucher paid when the check is released or the cash is paid. A cancelled check returns the voucher to the list to prepare.',
          '**Cash management:** takes the bank accounts and their balances, and a check is refused when the balance does not cover the voucher.',
          '**Journal entries:** posts a journal entry when a check is prepared and another when a stale check is tagged. Cancelling a check reverses its entry.',
          '**Bank reconciliation:** shows released checks as outstanding until the bank statement clears them, and clearing a check there marks it cleared here.',
          '**Approvals:** sends check cancellations and stale-check tagging to the Treasurer for a decision.',
          '**Configuration:** the number of days after which a check is stale is read from the settings.',
          '**Chart of accounts:** the cash and payable accounts used in the entries come from the approved posting rules.',
        ],
      },
    ],
    tips: [
      'A released check the payee lost: once the bank confirms the stop-payment order, click **Report lost**. After approval its amount returns to the bank balance, and **Issue replacement** prepares a new check for the same payee and amount, signed and released like any check.',
      'A stale check can be replaced the same way: **Issue replacement** on the stale check.',
      'Under **Reports**, print the COA **Report of Checks Issued** of a bank account and the **Report of Accountability for Accountable Forms** for the check booklets.',
      'A check is refused when the bank account balance does not cover the voucher. There is no override.',
      'A check needs two signatures from two different people, and neither may be the preparer.',
      'Only a fully signed check can be released. A released check cannot be cancelled; tag it stale instead.',
      'Cancelling a check and tagging a check stale both need the Treasurer\'s approval under **Approvals**.',
      'Check numbers are used in order and are never reused.',
      'The Positive Pay file carries full account numbers, and every download is recorded.',
    ],
  },

  '/bank-reconciliation': {
    purpose:
      'Reconciles each bank account statement with the books, clears outstanding checks and deposits in transit, and keeps the signed-off reconciliation.',
    who: 'The bank reconciler prepares it. Reviewers such as the Treasurer or Chief Accountant approve it, and accountants and auditors can view it.',
    tasks: [
      {
        title: 'Load a bank statement',
        steps: [
          'Choose the **Bank account** at the top of the screen.',
          'Choose **Upload a statement**. This opens the Imports screen.',
          'Choose the import type **Bank statement** and upload the file.',
          'A second person approves the upload under **Imports**. The lines are loaded only after that approval.',
        ],
      },
      {
        title: 'Read the reconciliation statement',
        steps: [
          'Choose the **Bank account** and the **As of** date.',
          'On the **Reconcile** tab, read the balance per bank, the outstanding checks and the deposits in transit.',
          'Read the balance per books and the bank items not yet booked.',
          'Check the **Difference**. It shows in red when it is not zero.',
        ],
      },
      {
        title: 'Match a statement line',
        steps: [
          'Under **Statement lines**, find an unmatched line and choose **Match…**.',
          'Choose the outstanding check or the deposit in transit of the same amount, and add a **Note** if you wish.',
          'For a bank charge, interest or error, choose the option that says the item is booked another way and enter where it is booked, such as the journal number. Record that journal first.',
          'Choose **Match**.',
        ],
      },
      {
        title: 'Undo a match',
        steps: [
          'On a matched line, choose **Undo match**.',
          'Enter the reason.',
          'Choose **Undo match** to confirm. The check becomes outstanding again or the deposit goes back in transit.',
        ],
      },
      {
        title: 'Send a reconciliation for review',
        steps: [
          'Choose the **Bank account** and the **As of** date and check the statement on the **Reconcile** tab.',
          'Choose **Send for review**. The button appears only once the bank balance is known.',
          'If there is a difference, explain it for the reviewer.',
          'Choose **Send for review** again to confirm.',
          'The reviewer decides under **Approvals**. A returned reconciliation can be corrected and sent again.',
        ],
      },
      {
        title: 'Look up kept reconciliations',
        steps: [
          'Open the **Reconciliations kept** tab.',
          'Find the **As of** date and read its **Status**: **Waiting for review**, **Completed** or **Returned**.',
          'Choose **View** to open it, then **Print** to print the statement.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Bank reconciliation compares the bank\'s statement with the books kept by Cash management, Checks and the ledger.',
        items: [
          '**Imports:** takes the bank statement lines from the Bank statement import once a second person approves it.',
          '**Cash management:** takes the bank accounts and the deposits, and marks a deposit as cleared when it is matched to a statement line.',
          '**Checks:** takes the released checks as outstanding checks, and marks a check as cleared when it is matched.',
          '**Ledgers:** takes the cash-in-bank balance per the books to compare with the bank balance.',
          '**Journal entries:** a bank charge, interest or error is not booked here; you record that journal first and then point the statement line to it.',
          '**Approvals:** sends a finished reconciliation to a reviewer for a decision.',
        ],
      },
    ],
    tips: [
      'Checks and single-candidate deposits are matched automatically when the statement lines load. The rest you match here.',
      'You cannot review your own reconciliation.',
      'Only one reconciliation per bank account can wait for review at a time.',
      'Lines dated on or before the latest completed reconciliation cannot be unmatched.',
    ],
  },

  '/petty-cash': {
    purpose:
      'Runs the imprest petty cash funds. The custodian pays small expenses with numbered petty cash vouchers, and replenishment restores the fund through one disbursement voucher.',
    who: 'Petty cash custodians work on their own fund. The Treasurer sets up funds. Anyone who may view cash reports sees the cash disbursement reports.',
    tasks: [
      {
        title: 'Set up a petty cash fund',
        steps: [
          'The Treasurer chooses **New fund**.',
          'Enter the **Code** and the **Name**, and choose the **Fund** and the **Office**.',
          'Choose the **Custodian** and the **Custodian as payee (supplier master)**.',
          'Enter the **Petty cash GL account** and the **Imprest amount**.',
          'Choose **Create**.',
        ],
      },
      {
        title: 'Issue a petty cash voucher',
        steps: [
          'Open your fund from the list.',
          'Choose **New petty cash voucher**.',
          'Check the **Date** and enter **Paid to** and the **Purpose**.',
          'Choose the **Account charged** and enter the **Amount**.',
          'Choose **Issue**. The cash on hand drops by the amount.',
        ],
      },
      {
        title: 'Cancel a petty cash voucher',
        steps: [
          'Open your fund.',
          'Choose **Cancel** on an issued voucher.',
          'Enter the reason and choose **Cancel voucher**.',
        ],
      },
      {
        title: 'Replenish the fund',
        steps: [
          'Open your fund and choose **Replenish (N)**, where N is the number of issued vouchers.',
          'The screen confirms that a replenishment voucher was submitted for approval.',
          'Choose **Open it** to follow the voucher under **Accounts payable**.',
          'Once its check is released, the vouchers show as replenished and the fund is whole again.',
        ],
      },
      {
        title: 'Print the cash disbursement reports',
        steps: [
          'Go to the **Cash disbursements** section below the fund list.',
          'Set **From** and **To**.',
          'Choose **Print** for the Cash Disbursement Record or the Report of Cash Disbursed.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Petty cash pays small expenses on the spot and is topped up through the normal voucher and check route.',
        items: [
          '**Accounts payable:** replenishment creates one disbursement voucher for the issued petty cash vouchers, which follows the usual approval there.',
          '**Checks:** the check for the replenishment voucher is prepared and released there. Once released, the vouchers show as replenished and the fund is whole again.',
          '**Suppliers:** the custodian is paid through a supplier record, chosen as the custodian\'s payee.',
          '**Chart of accounts:** the petty cash account and the accounts charged on each petty cash voucher come from the chart.',
          '**Document numbering:** petty cash voucher numbers come from the numbering series.',
          '**Approvals:** the replenishment voucher is approved under Approvals like any other voucher.',
        ],
      },
    ],
    tips: [
      'Print each **Petty Cash Voucher** from its row, and the **Report of Paid Petty Cash Vouchers** of a fund for a period at the top of the page.',
      'Once PCSO sets its petty cash limits (cash.petty-cash-rules), a voucher above the ceiling, vouchers to the same payee for the same account that together pass it (splitting), and excluded accounts are refused; pay those through a disbursement voucher.',
      'Only the fund\'s custodian can issue, cancel or replenish. A voucher cannot exceed the cash on hand.',
      'A voucher can be cancelled only while it is issued, before it is replenished.',
      'Replenishment goes through the usual voucher approval under **Approvals**, then a check is prepared and released under **Checks**.',
      'Money is put into a new fund through an ordinary disbursement voucher charged to the petty cash account.',
      'This screen cannot change the custodian or the imprest amount of a fund.',
    ],
  },

  '/payables': {
    purpose:
      'Holds the disbursement vouchers per fund, the supplier invoices with their three-way match against the purchase order and deliveries, and the payables reports and BIR certificates.',
    who: 'AP clerks prepare vouchers and invoices. Accountants, the Department Manager (AP), the Chief Accountant, the Controller, treasury staff and auditors can view them. Approvers decide under **Approvals**.',
    tasks: [
      {
        title: 'Prepare a disbursement voucher',
        steps: [
          'On the **Vouchers** tab, choose **New voucher**.',
          'Choose the **Fund**, the **Office charged** and the **Payee (supplier)**, and check the **Voucher date**.',
          'Enter the **Particulars**.',
          'Under **Billings (supplier invoices)**, enter the **Invoice no.**, **Date**, **Description** and **Amount**. Use **Add billing** for more.',
          'Under **Charged to (accounts)**, enter the **Account**, **Description** and **Amount** of each charge. The billings and charges must total the same amount.',
          'Choose **Save draft**.',
        ],
      },
      {
        title: 'Submit a voucher for approval',
        steps: [
          'Open the draft voucher and review the withholding taxes, the totals and the **Budget check**.',
          'If a line exceeds a soft-controlled budget, enter the **Reason for exceeding the budget (soft control)**.',
          'Choose **Submit for approval**. The voucher gets its number and goes to the Chief Accountant or Controller under **Approvals**.',
          'If a line exceeds a hard-controlled budget, choose **Request budget override…** first and wait for it to be approved.',
        ],
      },
      {
        title: 'Cancel a voucher or print a transmittal slip',
        steps: [
          'To cancel a draft, open it and choose **Cancel draft**, enter the reason and confirm.',
          'To cancel an approved voucher that is not yet paid, choose **Request cancellation** and give a reason. It goes to **Approvals**.',
          'To print the voucher itself, open it and choose **Print DV**.',
          'To send vouchers to another office, choose **Transmittal slip**, enter **To (receiving office)** and the **Purpose**, tick the vouchers, and choose **Print slip**.',
        ],
      },
      {
        title: 'Enter and match a supplier invoice',
        steps: [
          'Open the **Supplier invoices** tab and choose **New invoice from a PO**.',
          'Choose **Enter invoice** on the purchase order.',
          'Enter the supplier\'s invoice number, the invoice date, the date received and the total stated on the invoice. Adjust quantities and prices to match the invoice.',
          'Choose **Save and match** and read the result. A red **Does not match:** box lists any exceptions.',
          'For a matched draft, choose **Submit to the Department Manager**. After approval, choose **Prepare voucher**.',
        ],
      },
      {
        title: 'Review aging and the supplier ledger',
        steps: [
          'Use **Match exceptions** to see unmatched invoices and deliveries not yet invoiced.',
          'Use **Billing age** and **Aging** to see unpaid invoices and vouchers by age.',
          'Open **Supplier ledger**, choose a **Supplier**, and read the vouchers.',
          'To print a balance confirmation, set **Balance as of** and choose **Confirmation letter**.',
        ],
      },
      {
        title: 'Issue a BIR 2307 or 2306 certificate',
        steps: [
          'Open the **BIR 2307** tab.',
          'Choose the **Form**: **BIR Form 2307** for creditable tax withheld, or **BIR Form 2306** for final tax withheld.',
          'Set the **Year** and the **Quarter**. The table lists each payee with their **Income payments** and **Tax withheld**.',
          'Choose **Certificate** on a payee, read the notes above the form, then choose **Print**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Accounts payable sits between Procurement, Suppliers and Budget on one side and Checks, Cash management and the ledger on the other.',
        items: [
          '**Procurement:** takes the approved purchase order that an invoice is matched against, and the price and quantities ordered.',
          '**Inventory:** takes the deliveries received, so an invoice is matched against what was actually delivered.',
          '**Suppliers:** takes the payee, the payment terms and the tax category from the supplier list, and needs an active supplier.',
          '**Budget:** checks the available budget when a voucher is prepared and submitted, and takes the amount as spent once the voucher is approved. Cancelling a voucher frees the amount, and payment moves it to disbursed.',
          '**Journal entries:** posts a journal entry when a voucher is approved and when an invoice is matched. Cancelling an approved voucher reverses its entry.',
          '**Checks:** sends approved vouchers to be paid by check and takes back the payment when the check is released.',
          '**Cash management:** sends vouchers paid in cash, and takes back the payment once the cash is given out. It also uses vouchers for petty cash replenishment.',
          '**Employee receivables:** cash advances are paid through a voucher raised here.',
          '**Payment requests:** an approved request is turned into a draft voucher here.',
          '**Approvals:** sends vouchers, invoices, cancellations and budget overrides for a decision.',
        ],
      },
    ],
    tips: [
      'Once PCSO lists the kinds of claim and their documents (setting ap.claim-types), choose the voucher\'s **kind of claim** and attach each required document under **Supporting documents**; the voucher cannot be submitted or approved until all are filed.',
      'Vouchers show as (draft) until submitted. Only the preparer can edit or cancel a draft.',
      'Taxes withheld come from the approved tax table and the supplier\'s tax category.',
      'A voucher becomes paid when Treasury releases the check or pays it in cash.',
      'A voucher prepared from an invoice cannot be edited. Cancel it and prepare it again.',
      'Only approved vouchers dated in the quarter count in the BIR certificates.',
      'No one can approve a document they prepared themselves.',
    ],
  },

  '/payment-requests': {
    purpose:
      'An office uses a Request for Payment to ask Accounts Payable to pay a payee, with the charges, the supplier\'s billings and the scanned supporting documents.',
    who: 'Requisitioners and AP clerks create requests. A requester sees their own requests. AP clerks, the Department Manager (AP), the Chief Accountant and auditors see all of them.',
    tasks: [
      {
        title: 'Prepare a Request for Payment',
        steps: [
          'Choose **New request**.',
          'Choose the **Fund**, the **Requesting office** and the **Payee**, and check the **Date**.',
          'Enter the **Purpose**.',
          'Under **Charges, with how each amount was computed**, enter the **Account**, **Description**, **Computation** and **Amount**. Use **Add charge** for more.',
          'Under **Supplier billings**, enter the **Invoice / SOA no.**, **Date** and **Billing amount**. Use **Add billing** for more.',
          'Choose **Save draft**.',
        ],
      },
      {
        title: 'Fill the charges from a purchase order',
        steps: [
          'In the new request, choose the **Purchase order (optional)**.',
          'Choose **Fill charges from the PO**. This also sets the payee and fund from the order.',
          'Check the charges and change them as needed before saving.',
        ],
      },
      {
        title: 'Attach documents and submit',
        steps: [
          'Open your draft request.',
          'Choose **Attach a scanned document** and pick the file. Repeat for each document.',
          'Check the files under **Supporting documents**.',
          'Choose **Submit for approval**. The department approves it under **Approvals**.',
        ],
      },
      {
        title: 'Prepare the voucher of an approved request',
        steps: [
          'An AP clerk opens the approved request.',
          'Choose **Prepare voucher**. A draft voucher is created from the request.',
          'Open the voucher from the link in the request, review it and submit it under **Accounts payable**.',
        ],
      },
      {
        title: 'Edit or cancel a draft request',
        steps: [
          'Open your draft request.',
          'Choose **Edit** to change it, or **Cancel request**.',
          'For a cancellation, enter the reason and confirm.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'A Request for Payment is the office\'s way into Accounts payable; it ends as a voucher.',
        items: [
          '**Accounts payable:** an approved request becomes a draft voucher there, and a cancelled or rejected voucher returns the request to approved.',
          '**Procurement:** takes the charges, the payee and the fund from a chosen purchase order.',
          '**Suppliers:** takes the payee from the supplier list.',
          '**Chart of accounts:** the account of each charge is chosen from the chart.',
          '**Approvals:** sends the submitted request to the department for a decision.',
          '**Document numbering:** the request number comes from the numbering series.',
        ],
      },
    ],
    tips: [
      'Submission needs at least one billing and one attached document. Billings must total the same as the charges.',
      'A returned request comes back as a draft with the reason shown. A rejected request is closed.',
      'Use the **Status** filter to find drafts, approved or vouchered requests.',
      'If the voucher is cancelled or rejected, the request returns to approved and can be vouchered again.',
    ],
  },

  '/expense-schedules': {
    purpose:
      'Keeps schedules that spread an expense evenly over months: prepaid expenses paid in advance, and accrued expenses incurred but not yet billed.',
    who: 'Accountants prepare schedules and the Chief Accountant approves them. AP clerks, the Controller and auditors can view them.',
    tasks: [
      {
        title: 'Create a schedule',
        steps: [
          'Choose **New schedule**.',
          'Choose the **Kind** (**Prepaid** or **Accrued**), the **Fund** and the **Office charged**. Choose a **Supplier (optional)** if it applies.',
          'Enter the **Description** and the **Reference (contract, policy, voucher)**.',
          'Choose the balance account and the **Expense account**.',
          'Enter the **Total amount**, the **First month** and the number of **Months**.',
          'Choose **Submit for approval**.',
        ],
      },
      {
        title: 'Read the schedules',
        steps: [
          'Set the **As of** date and the **Fund** at the top.',
          'Read **Schedule of prepaid expenses** and **Schedule of accrued expenses**.',
          'Check **Recognized**, the balance, the next month to post and the **Status** of each schedule.',
          'Click a schedule to see its months and whether each entry is posted.',
        ],
      },
      {
        title: 'Post the monthly entries',
        steps: [
          'Choose **Post ended months** to post right away. Otherwise the system posts ended months every day.',
          'Read the message telling you how many months were posted and for how much.',
          'A month in a closed period waits and is listed with the reason.',
        ],
      },
      {
        title: 'Record a settlement of an accrued expense',
        steps: [
          'Open an active or completed accrued schedule.',
          'Choose the **Voucher that pays it** and enter the **Amount settled**.',
          'Choose **Record settlement**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Prepaid and accrued schedules spread an expense over months and post it to the ledger each month.',
        items: [
          '**Journal entries:** posts a journal entry for each month of a schedule, automatically every day or when you choose Post ended months.',
          '**Fiscal periods:** a month in a closed period waits and is not posted.',
          '**Chart of accounts:** the balance account and the expense account are chosen from the chart.',
          '**Suppliers:** a schedule can name the supplier it relates to.',
          '**Accounts payable:** the voucher that pays an accrued expense is recorded against the schedule as its settlement.',
          '**Approvals:** sends a new schedule to the Chief Accountant for a decision.',
        ],
      },
    ],
    tips: [
      'The amount is split equally per month. The last month takes any rounding difference.',
      'A new schedule goes to the Chief Accountant under **Approvals** and is active only once approved.',
      'A returned or rejected schedule must be created again.',
      'A voucher can be recorded only once against a schedule.',
    ],
  },

  '/suppliers': {
    purpose:
      'The supplier master shared by procurement, payables and property. New suppliers and every change take effect only after approval.',
    who: 'Everyone who works with suppliers can view it. Supplier maintenance staff propose changes, and a different supplier approver decides them under **Approvals**.',
    tasks: [
      {
        title: 'Find a supplier',
        steps: [
          'Type in **Name, code or TIN**.',
          'Use the **Status** filter to narrow the list.',
          'Look for **change pending** beside a supplier with a request waiting.',
          'Click a supplier to open its details.',
        ],
      },
      {
        title: 'Add a supplier',
        steps: [
          'Choose **New supplier**.',
          'Enter the **Code**, **Registered name** and **Trade name**, and choose the **Type**.',
          'Enter the **TIN and branch code** and choose the **VAT status**.',
          'Enter the **Address**, **Contact person**, **Email**, **Phone** and **Payment terms (days)**, and choose the **Account group**.',
          'Enter the **Tax category**. It decides the taxes withheld on vouchers.',
          'Enter the **Reason** and choose **Submit for approval**.',
        ],
      },
      {
        title: 'Change a supplier\'s details or status',
        steps: [
          'Click the supplier to open it.',
          'Choose **Change details**, or **Put on hold**, **Block**, **Deactivate** or **Reactivate**.',
          'Make the change and give the reason.',
          'Choose **Submit for approval**.',
        ],
      },
      {
        title: 'Add or retire a bank account',
        steps: [
          'Open the supplier and choose **Add bank account**.',
          'Enter the **Bank**, **Branch**, **Account name**, **Account number** and the **Reason / supporting document**.',
          'Choose **Submit for approval**.',
          'To stop using an account, choose **Retire** on its row, give the reason and submit.',
        ],
      },
      {
        title: 'Print the master list',
        steps: [
          'Choose a **Status** filter if you want only suppliers with that status.',
          'Choose **Print master list**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'The supplier list is shared by many modules, and every change goes through Approvals.',
        items: [
          '**Procurement:** purchase orders and canvassing use suppliers from this list.',
          '**Inventory:** deliveries received are recorded against the supplier.',
          '**Property (PPE):** repairs and asset records refer to the supplier.',
          '**Accounts payable:** vouchers, invoices and the BIR certificates use the supplier\'s details and tax category, and need an active supplier.',
          '**Cash management:** cash payments and the petty cash custodian\'s payee use supplier records.',
          '**Employee receivables:** cash advances are paid to the employee through a supplier record.',
          '**Chart of accounts:** the account group of a supplier is checked against the chart.',
          '**Imports:** suppliers can be loaded in bulk through the Supplier import, with approval.',
          '**Approvals:** sends new suppliers, changes, status changes and bank account changes for a decision.',
        ],
      },
    ],
    tips: [
      'A supplier can have only one change waiting at a time.',
      'Vouchers, payment requests and matched invoices need an active supplier.',
      'Enter the tax category exactly as in the withholding tax table. Leave it empty only for an exempt supplier.',
      'Bank detail changes are a common fraud route, so the approver should confirm them with the supplier through a known contact.',
      'Bank account numbers are shown masked. Users allowed to see them can choose **Reveal**, and each reveal is recorded.',
    ],
  },
}
