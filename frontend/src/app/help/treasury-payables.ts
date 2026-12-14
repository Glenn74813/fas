import type { PageHelp } from './types'

export const TREASURY_PAYABLES_HELP: Record<string, PageHelp> = {
  '/cash': {
    purpose:
      'Handles orders of payment, collection at the counter, deposits, bank accounts and transfers between accounts. Every receipt, deposit and transfer posts to the ledger as it happens.',
    who: 'Collecting and billing officers issue orders of payment, cashiers collect and deposit, treasury officers request bank accounts and transfers, and the Treasurer approves the sensitive steps. You see only the tabs your role allows.',
    tasks: [
      {
        title: 'Set a transfer limit',
        steps: [
          'Open the **Transfer controls** tab and choose **Propose a limit** (Treasurer).',
          'Choose what it **Applies to**: one bank account, every account of a fund, or every bank account.',
          'Enter any of: the **Most per transfer**, the **Most per day out of one account**, the **Accounts allowed to receive**, and the **Cut-off time** after which transfers dated today are refused.',
          'Set **Effective from** and give the **Reason**, then **Submit for approval**. The limit applies only after another person (the Controller) approves it; the earlier limit stays on record.',
        ],
      },
      {
        title: 'Review refused transfers',
        steps: [
          'Every transfer request that was refused (over a limit, to an account not allowed, after the cut-off, or any other rule) is listed under **Refused transfers** on the **Transfer controls** tab.',
          'Filter by status, transfer kind, rule broken, account or dates, and use **Export CSV** or **Export Excel** for the auditors.',
          'Click **Resolve** and say what was done. Your name and the time are kept; entries are never deleted.',
        ],
      },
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
        title: 'Open a foreign-currency bank account',
        steps: [
          'On the **Bank accounts** tab choose **Open bank account** and fill it in as usual.',
          'Choose its **Currency**, e.g. US dollar, and a GL account kept only for it (e.g. 10103020 Cash in Bank-Foreign Currency, Current Account).',
          'Fund it with a journal whose bank line is in that currency. Checks drawn on it are in that currency; fund transfers and deposits of collections stay in pesos.',
          'At period end its balance is revalued under **Foreign currency**.',
        ],
      },
      {
        title: 'Collect a payment and issue the official receipt',
        steps: [
          'Open the **Cashier** tab.',
          'Type the **Order of payment number** and choose **Find**.',
          'For each payment, choose **Cash** or **Check** and enter the **Amount**. For a check, also enter the **Check no.**, the **Bank** and the **Check date**. Use **Add payment** for a mixed payment.',
          'Make sure the amounts received add up exactly to the order total. When the payor hands over more cash, enter it in **Cash tendered**: the change is shown.',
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
      'Click **History** on a row to see who prepared, submitted, approved and posted it, and when. The list also shows when each was approved (or issued, or signed) and the journal that posted it.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'Under **Deposits**, the register and the printed Report of Collections and Deposits can be run by a unit: receipts by the collecting office, deposits by the bank account\'s office.',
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
    who: 'Check preparers, the check signatories (a third signatory above the amount PCSO sets), disbursing officers, bank reconcilers, accountants, the Treasurer and auditors. You see only the actions your role allows.',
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
        title: 'Sign a check',
        steps: [
          'Signatures come in the order of the check-signing routing under **Approval workflows**: the countersignature, the principal signature and, above the amount PCSO sets, a third signature.',
          'The check shows only the button of the signature it needs next: **Countersign**, **Sign (principal)** or **Sign (third signatory)**. Signatories may also sign from **Approvals**.',
          'Each signature is by a different person, never the preparer. The check becomes available for release automatically when it is fully signed with the principal signature; without the principal signature it never becomes available.',
        ],
      },
      {
        title: 'Pay a voucher in a foreign currency',
        steps: [
          'Choose **Prepare check** on the voucher; the list shows its amount in the currency under the pesos.',
          'Choose a peso bank account, or one in the voucher\'s currency (shown with its currency).',
          'The approved rate on the check date is used; type the **Bank\'s own rate** with its reason if the bank converted at another rate.',
          'The window shows what the check costs in pesos. The difference from the voucher\'s booked amount is posted as a realized exchange gain or loss with the check.',
          'A check on a foreign-currency account is drawn, cleared and reconciled in that currency.',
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
          'Enter **Received by**, the **ID presented** and its **ID number** (and the representative\'s authority, if any). The payee\'s official receipt can be entered now or later. Choose **Release**: the check is tagged released and its voucher paid.',
        ],
      },
      {
        title: 'Cancel a check or tag it stale',
        steps: [
          'On the **Checks** tab, choose **Cancel** on a check that has not been released, or **Tag stale** on a released check.',
          'Enter the reason and choose **Submit for approval**.',
          'The Treasurer decides under **Approvals**. A cancelled check returns its voucher to **To prepare**.',
          'The Journal Entry Voucher is generated the moment you submit and posts only when the Treasurer approves: open **Life cycle and tags** > **Journal entry vouchers** to see its lines. A refusal posts nothing.',
          'To void a check already prepared (misprinted, written wrongly), choose **Cancel…** > **Void**: its entry is reversed on approval.',
        ],
      },
      {
        title: 'Follow checks from preparation to release',
        steps: [
          'Open **Life cycle and tags** > **Monitor**, set **As of** (any past date) and the **Bank account**.',
          'Read the checks per stage and how many days each has been in it, with the tags on hand, reported as disbursed, stale and over the target time.',
          'Choose **Timeline** on a check (also on the **Checks** tab) to see every step, who did it and how long each stage took. **Export (CSV)** saves the list.',
        ],
      },
      {
        title: 'List and tag stale checks as of a date',
        steps: [
          'Open **Life cycle and tags** > **Stale checks** and set **Stale as of**.',
          'The list shows the released checks not paid by the bank by that date whose stale period (six months, as approved) had run, and whether each was tagged.',
          'Tick the checks to tag and choose **Tag N selected as stale**, with the reason. Each check\'s JEV is generated and waits for the Treasurer\'s approval.',
          'Choose **Print (PDF)** beside **Export (CSV)** for the printed list, with the certification and signature blocks. The first print is the original; later prints say reprint.',
        ],
      },
      {
        title: 'Tag checks on hand and report checks disbursed',
        steps: [
          'Open **Life cycle and tags** > **On hand and reported**.',
          'Tick the checks in your custody, enter the **Custodian** and **Place**, and choose **Tag N on hand**.',
          'To report released checks, choose the **Bank account** and the period and choose **Report the released checks**. They are tagged reported as disbursed.',
          'In accounting, another person chooses **Receive**, or **Return** with the reason (the checks can then be reported again).',
          'Choose **Print (PDF)** on a report for the printed report of checks disbursed, signed by the disbursing officer and by accounting on receipt.',
        ],
      },
      {
        title: 'Void a spoiled blank check form',
        steps: [
          'Open **Life cycle and tags** > **Spoiled forms**, choose the **Bank account** and **Void the next blank form**, with the reason.',
          'The next number of the booklet is voided and never used; nothing is posted. The Treasurer approves under **Approvals** on receiving the spoiled form.',
        ],
      },
      {
        title: 'Void a released check that came back uncashed',
        steps: [
          'On the **Checks** tab, choose **Void after release** on the released check.',
          'Say whether it was returned to the cashier or reported by the bank (with the bank\'s reference), the date it came back and the reason, and choose **Void and submit for approval**.',
          'The reversing Journal Entry Voucher is generated now. Another person (the Treasurer) approves under **Approvals**; you cannot approve your own request.',
          'On approval the entry posts, the payable is owed again, the voucher goes back to **To prepare** and its paid tag is lifted (kept in **Paid tags** with who and why). The check number stays voided.',
          'A check the bank has paid (cleared, or on a bank statement) cannot be voided. Follow requests in **Life cycle and tags** > **Voided after release**.',
        ],
      },
      {
        title: 'Tag a voucher paid outside FAS (ADA, auto-debit)',
        steps: [
          'Open **Life cycle and tags** > **Paid outside FAS**.',
          'Under **Bank statement debits to match**, each unmatched debit of the uploaded bank statements lists the vouchers it may pay (same amount, payee or reference). Choose **Confirm** on the right one.',
          'Or choose **Tag a payment by hand**: pick the voucher, the bank account, how it was paid, the bank\'s reference and the date.',
          'Each voucher is tagged on its own and waits for another person\'s approval. The approval posts the payment (payable against cash in bank), tags the voucher paid and matches the statement line.',
        ],
      },
      {
        title: 'Link a payment tagged by hand to its bank statement line',
        steps: [
          'Nothing to do in most cases: when the bank statement arrives, a payment tagged by hand is linked to its debit automatically when exactly one line has the same bank account and amount, its bank reference, and a date within the days of the setting **checks.outside-payment-link-days** (placeholder 5).',
          'Otherwise open **Life cycle and tags** > **Paid outside FAS**. **Statement lines to link to payments tagged by hand** lists each payment with the lines that fit it. Choose **Link** on the right line.',
          'Linking matches the line to the payment\'s journal in the bank reconciliation; nothing is posted again. **Payments tagged** shows how each line was linked and by whom.',
        ],
      },
      {
        title: 'Tag a foreign-currency voucher paid in pesos by ADA or bank debit',
        steps: [
          'Tag it as any payment outside FAS. When the voucher is payable in a foreign currency, the dialog asks for the **Bank\'s rate** (pesos per unit), optional, with where it comes from.',
          'Left blank, the day\'s approved rate is used, or, when you confirm from a statement line, the rate the bank\'s peso debit implies.',
          'On approval the payable is cleared at its booked amount and the difference is posted as a realized exchange gain or loss, as for a check. **Payments tagged** shows the foreign amount, the rate and the gain or loss.',
        ],
      },
      {
        title: 'Choose how a check returned uncashed is handled',
        steps: [
          'The default way is the setting **checks.returned-uncashed-handling**: **Void after release** (reverse and reopen the voucher; the placeholder) or **Tag lost or stale, then replace**.',
          'On the **Checks** tab the default way\'s button comes first and is outlined; the other way stays offered for the cases it suits.',
          'To change the default, propose the setting under **Administration** > **Configuration**; another person approves it.',
          'A check\'s **History** lists every approval about it: signing, cancellation, stale or lost tagging, void after release, reprints and spoiled forms.',
        ],
      },
      {
        title: 'See which vouchers are paid',
        steps: [
          'Open **Life cycle and tags** > **Paid tags** and set the dates.',
          'Each voucher is tagged paid on its own payment, with its billings, who tagged it, when, how and the reference, and the payee\'s receipt. Unpaid approved vouchers are listed too.',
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
          '**Approvals:** sends check cancellations, stale-check tagging, voids after release and payments made outside FAS to the Treasurer for a decision.',
          '**Configuration:** the stale period (months, or days while no month count is approved) is read from the settings.',
          '**Chart of accounts:** the cash and payable accounts used in the entries come from the approved posting rules.',
        ],
      },
    ],
    tips: [
      'Click **History** on a row to see who prepared, submitted, approved and posted it, and when. The list also shows when each was approved (or issued, or signed) and the journal that posted it.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'On **Reports**, the check disbursement record, checks disbursed, checks not yet available, stale checks and checks per fund can be run by a unit, by the office of each check\'s voucher. So can the printed Report of Checks Issued.',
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
        title: 'Book bank charges, interest and bank errors',
        steps: [
          'On an unmatched statement line, click **Book…**.',
          'In **What is it**, choose **Bank charge** (a debit), **Interest earned** (a credit) or **Bank error or other item**, and for an error choose the **Account**.',
          'Click **Prepare adjustment**. The adjustment is dated **As of** and waits for approval by someone other than you under **Approvals**; the line shows it is waiting.',
          'When it is approved, its journal is posted at once, naming you as preparer and the approver; the line then shows the journal number.',
          'On a foreign-currency account the bank line keeps the amount in the account\'s currency and the other side is its peso equivalent at the approved rate of the date.',
        ],
      },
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
        title: 'Read the daily reconciliation of all accounts',
        steps: [
          'Open the **Daily reconciliation** tab. FAS runs it every night after midnight for the day just ended, over every bank account.',
          'Choose **View** on a day. **By fund** totals the checks issued, disbursed (released to payees), cleared by the bank and still outstanding.',
          '**By bank account** shows the same per account with the balance per bank and per books and the **Status**: **Reconciled**, **Difference**, **No statement on file**, **Bank\'s file awaited** or **Bank\'s file late** (by the account\'s schedule).',
          'Choose **Outstanding list** for an account\'s outstanding checks of that day, or **Download outstanding checks** for all accounts.',
          'After a late statement is loaded, choose the **Day** and **Run the daily reconciliation** again; the latest run of a day replaces the earlier one.',
          'The Treasurer or Chief Accountant chooses **Mark reviewed**, with remarks when some accounts do not reconcile. You cannot review a run you ran yourself.',
        ],
      },
      {
        title: 'Load and check an investment statement',
        steps: [
          'Open **Imports**, choose the import type **Investment account statement** and upload the bank\'s report of the placements it holds.',
          'A second person approves the upload under **Imports**; nothing is loaded before that.',
          'On the **Investment statements** tab, choose the **Bank account** and the **As of** date.',
          'Each placement shows **Agrees**, **Differs** (with what differs: principal, rate or maturity) or **Not on file**. Placements on file the bank did not report are listed below.',
        ],
      },
      {
        title: 'Set when the bank sends its files',
        steps: [
          'Open the **Statement schedules** tab and choose **Propose a schedule**.',
          'Choose the **Bank account**, the **File** (bank statement or investment statement) and **How often**: every working day, on chosen weekdays, or monthly on a day.',
          'Enter the **Grace** in working days, the date it applies **From** and the **Reason**, then choose **Propose**.',
          'Someone else (the Treasurer or Chief Accountant) approves or rejects it on the same tab.',
          'A file not received by the end of the grace period is listed at the top of the tab, flagged in the daily reconciliation and sent as the alert **Bank files not received on schedule** to subscribers.',
        ],
      },
      {
        title: 'Download bank transactions of several accounts',
        steps: [
          'Open the **Download transactions** tab.',
          'Check the format in use. Until PCSO\'s format is approved under **Administration > Settings** (Download format of bank transactions), the built-in FAS layout is used.',
          'Choose the **From** and **To** dates and tick the accounts, or **Choose all accounts**.',
          'Choose **Download**. One file holds every account\'s transactions in the format; account numbers show only their last four digits.',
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
      'A bank charge, interest earned or a bank error is booked with **Book…**: the adjustment is approved by someone else and posted on that approval, and the item then no longer shows as not yet booked.',
      'Checks and single-candidate deposits are matched automatically when the statement lines load. The rest you match here.',
      'You cannot review your own reconciliation.',
      'Only one reconciliation per bank account can wait for review at a time.',
      'Lines dated on or before the latest completed reconciliation cannot be unmatched.',
    ],
  },

  '/petty-cash': {
    purpose:
      'Runs the imprest petty cash funds. The custodian pays small expenses with numbered petty cash vouchers, against receipts or as cash advances liquidated later. Every receipt is recorded against its voucher\'s unique PCV number. The cash on hand can be worked out for any date and at each replenishment. Replenishment restores the fund through one disbursement voucher.',
    who: 'Petty cash custodians work on their own fund. The Treasurer sets up funds. Anyone who may view cash reports sees the cash disbursement reports.',
    tasks: [
      {
        title: 'Set up a petty cash fund',
        steps: [
          'The Treasurer chooses **New fund**.',
          'Enter the **Code** and the **Name**, and choose the **Fund** and the **Office**.',
          'Choose the **Custodian** and the **Custodian as payee (supplier master)**.',
          'Enter the **Petty cash GL account** and the **Imprest amount**.',
          'Choose **Create**. The fund waits for approval (Finance Head) under **Approvals**; it can be used once another person approves it, and is marked disapproved if refused.',
        ],
      },
      {
        title: 'Pay an expense against its receipts',
        steps: [
          'Open your fund from the list and choose **New petty cash voucher**.',
          'Leave **Paid against receipts** chosen. Check the **Date** and enter **Paid to** and the **Purpose**.',
          'For each receipt, choose the kind (official receipt, sales invoice, cash invoice, or certification in lieu of a receipt). Enter its number and date, the **Supplier** and its TIN, **What was bought**, the **Account charged** and the **Amount**. Choose **Add a receipt** for more.',
          'Choose **Issue**. The voucher\'s amount is the total of its receipts, and the cash on hand drops by it.',
          'A receipt already matched to another live voucher, with the same kind, number and supplier, is refused with that voucher\'s PCV number.',
        ],
      },
      {
        title: 'Give a cash advance and liquidate it',
        steps: [
          'Choose **New petty cash voucher**, then **Cash advance, liquidated later**. Enter the payee, purpose, account to be charged and **Amount advanced**, then choose **Issue**.',
          'When the receipts come back, choose **Liquidate** on the voucher. Record each receipt (a number is needed, except for a certification), then choose **Liquidate**. A certification in lieu of a receipt covers an expense of up to 300.00 only (COA Circular 2017-001).',
          'Unspent cash is returned to the fund. Anything spent above the advance is paid out of the fund, within the cash on hand and PCSO\'s limit per voucher.',
          'Advances are not replenished until they are liquidated. Once PCSO sets the days allowed to liquidate, a late one is marked **Liquidation overdue**.',
        ],
      },
      {
        title: 'Find a voucher by its PCV number',
        steps: [
          'Enter the number in **PCV number** at the top of the page and choose **Find voucher**. Inside a fund, you can also choose **Match** on a row.',
          'The voucher shows its receipts, the cash returned or paid on top, the replenishment voucher that reimbursed it, how many scanned documents it has and how many days it has been open.',
          'The **Matching by PCV number** tab lists every voucher of the fund dated in a period, with its match: advance to liquidate, liquidation overdue, matched to receipts, in a replenishment, replenished, or does not match. A voucher does not match when its receipts do not add up, or when the replenishment reimbursed a different amount.',
        ],
      },
      {
        title: 'See the balance of a fund as of a date',
        steps: [
          'Open the fund and choose the **Balance as of a date** tab. Choose the date.',
          'The cash on hand per books is the imprest less the advances not yet liquidated, less the vouchers matched to receipts but not yet replenished. Vouchers count from their date until the day they are cancelled or their replenishment check is released, so a past date shows the balance as it was then.',
          'The latest replenishment on or before the date is shown, with the balance upon it. Once PCSO sets a replenishment point, the fund is marked **Due for replenishment** when its cash falls to that point.',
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
          'Open your fund and choose **Replenish (N)**, where N is the number of vouchers matched to receipts that wait for replenishment.',
          'The screen shows the computation: the cash on hand per books today, plus the replenishment, gives the balance upon replenishment. It also shows the advances left out until they are liquidated, and the accounts that will be charged.',
          'Optionally enter the **Cash counted**. A difference from the books above PCSO\'s tolerance (any difference until PCSO sets one) needs an explanation.',
          'Choose **Submit replenishment**. The screen confirms that a replenishment voucher was submitted for approval.',
          'The **Replenishments** tab keeps each computation: cash on hand, amount, balance upon replenishment, the cash counted and its difference, and the balance when the check was released.',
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
          '**Accounts payable:** replenishment creates one disbursement voucher for the vouchers matched to receipts. It lists each by its PCV number and charges the accounts of their receipts, and follows the usual approval there.',
          '**Settings:** the petty cash advances and replenishment setting holds whether advances are allowed, the days to liquidate one, the replenishment point and the cash count tolerance. Until PCSO approves a value, a marked placeholder is shown there and none applies.',
          '**Checks:** the check for the replenishment voucher is prepared and released there. Once released, the vouchers show as replenished and the fund is whole again.',
          '**Suppliers:** the custodian is paid through a supplier record, chosen as the custodian\'s payee.',
          '**Chart of accounts:** the petty cash account and the accounts charged on each petty cash voucher come from the chart.',
          '**Document numbering:** petty cash voucher numbers come from the numbering series.',
          '**Approvals:** the replenishment voucher is approved under Approvals like any other voucher.',
        ],
      },
    ],
    tips: [
      'Click **History** on a row to see who prepared, submitted, approved and posted it, and when. The list also shows when each was approved (or issued, or signed) and the journal that posted it.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'Print each **Petty Cash Voucher** from its row, and the **Report of Paid Petty Cash Vouchers** of a fund for a period at the top of the page.',
      'Once PCSO sets its petty cash limits (cash.petty-cash-rules), a voucher above the ceiling, vouchers to the same payee for the same account that together pass it (splitting), and excluded accounts are refused; pay those through a disbursement voucher.',
      'Only the fund\'s custodian can issue, cancel or replenish. A voucher cannot exceed the cash on hand.',
      'A voucher can be cancelled only while it is issued, before it is replenished. From that day it no longer counts against the cash on hand.',
      'Vouchers recorded before receipts were kept show one receipt made of the voucher itself, marked as not recorded.',
      'Replenishment goes through the usual voucher approval under **Approvals**, then a check is prepared and released under **Checks**.',
      'Money is put into a new fund through an ordinary disbursement voucher charged to the petty cash account.',
      'This screen cannot change the custodian or the imprest amount of a fund.',
    ],
  },

  '/tax-compliance': {
    purpose:
      'BIR withholding tax returns and alphalists from the taxes withheld on approved vouchers, the monthly documentary stamp tax and LGU shares of the Charity Fund (computed, approved, then vouchered), tax exemptions of suppliers, and remittance reports for BIR, GSIS, Pag-IBIG, PhilHealth, SSS, LGUs and others.',
    who: 'AP clerks prepare the DST and LGU computations, record exemptions and keep the LGU list. The Chief Accountant or Controller approves them and alone sees full TINs and downloads alphalist and agency files; every download is logged. Accountants and auditors can view everything else.',
    tasks: [
      {
        title: 'See what is due to BIR',
        steps: [
          'On **Filing calendar**, choose the **Year**. Each return is listed with its due date and tax; past-due and this-week items are marked.',
          'Choose a row to open the return (monthly remittance, quarterly return or DST).',
        ],
      },
      {
        title: 'Prepare a monthly remittance or quarterly return',
        steps: [
          'On **Monthly remittance**, choose the **Taxes** (expanded, final, or VAT and percentage tax withheld), the **Year** and the **Month**: this gives BIR Form 0619-E, 0619-F or 1600-VT/PT by ATC.',
          'On **Quarterly returns**, choose the quarter: 1601-EQ or 1601-FQ, less what the monthly forms remitted.',
          'Choose **Alphalist DAT file** for the eFPS/eBIRForms attachment (quarterly alphalist of payees), or **CSV**. Use **Export** to save or print the return.',
        ],
      },
      {
        title: 'Compute the documentary stamp tax for a month',
        steps: [
          'On **Documentary stamp tax**, choose the **Month** (after it has ended). The receipts of each game, the tickets at the ticket price and the tax per ticket are shown.',
          'Choose **Prepare for approval**. The Chief Accountant or Controller opens it and chooses **Approve** (or **Disapprove** with a reason).',
          'Once approved, open it, choose the **Office of the vouchers** and **Generate vouchers**: one voucher to BIR is drafted. Choose **BIR Form 2000** to print the return; it is due five days after the month.',
        ],
      },
      {
        title: 'Compute and pay the LGU shares',
        steps: [
          'Under **LGUs and outlets**, add each province, city and municipality with the supplier it is paid through, and list the outlets (agent codes) selling in each city or municipality.',
          'On **LGU shares**, choose the **Month**, check the shares per LGU and choose **Prepare for approval**. Outlets with no LGU must be assigned first.',
          'After approval, choose **Generate vouchers**: one voucher per LGU, charged to the Charity Fund, drafted for the AP clerk to submit.',
        ],
      },
      {
        title: 'Record a supplier\'s tax exemption',
        steps: [
          'On **Tax exemptions**, choose **Record an exemption** and enter the supplier, certificate number, issuer, legal basis, the tax codes covered (empty for all) and the validity.',
          'Another person approves it. Vouchers dated within its validity then withhold none of the taxes it covers.',
        ],
      },
      {
        title: 'Prepare an agency remittance report',
        steps: [
          'On **Agency remittances**, choose the **Agency** and the **Month**. The amounts withheld for it, the payee and voucher of each, what was remitted and what is still to remit are shown in the agency\'s columns.',
          'Holders of the confidential tax data right choose **Agency file (CSV)** for the full TINs and member numbers.',
        ],
      },
    ],
    sections: [
      {
        title: 'Approved tax settings',
        intro: 'The tax settings in force are approved versions (in the demo, PCSO-style versions marked "demo"), listed under Tax settings with the date each took effect. PCSO changes one by proposing a new version under Settings, approved by another person. They follow:',
        items: [
          'Withholding: RR 2-98 as amended by RR 11-2018 (1% goods, 2% services, 5% rentals, 5%/10% and 10%/15% professional fees); 5% VAT (NIRC Sec. 114(C)) and 3% percentage tax (Sec. 116) withheld; each line carries its BIR ATC (for example WC158, WC160, WV010), printed on BIR Form 2307 and the alphalist.',
          'Documentary stamp tax: NIRC Sec. 190 as amended by RA 10963, P0.20 per ticket of P1.00 and P0.20 for every further peso, on the ticket price of each game (lotto P20, digit games and keno P12, STL P10 in the demo); BIR Form 2000 within five days after the month.',
          'LGU shares: EO 357 s. 1996 (5% of the Lotto Charity Fund: city 5%, municipality 3% and its province 2%); STL Revised IRR (10% city or municipality, 5% province); the demo applies the lotto rates to the digit games and keno. The LGUs and the outlets assigned to them are kept under LGUs.',
          'Agencies: BIR, GSIS, Pag-IBIG, PhilHealth, SSS, LGUs, other NGAs, cooperatives and loans, with their liability accounts.',
        ],
      },
    ],
  },

  '/payment-processing': {
    purpose:
      'Follows payments from the supplier\'s billing to the payment: the payment register, billings tracked and aged until paid, where each payment\'s money came from and what it paid for, late-delivery penalties with time extensions, transmittal slips, the petty cash fund\'s processed vouchers and unmatched invoice data by reason.',
    who: 'AP clerks record funding sources, transmittal slips and time extensions. The Department Manager (AP) approves extensions. Accountants, the Chief Accountant, treasury staff and auditors view the reports.',
    tasks: [
      {
        title: 'Record a voucher\'s source of funds',
        steps: [
          'Open the voucher under **Accounts payable** and, under **Source of funds**, choose **Edit**.',
          'Enter the **BURS number**, the **Allotment class** and the **Funding source**, then **Save**. It can be changed until the voucher is approved.',
          'The **Sources and application of funds** tab shows, per fund, the sources (funding source, allotment class, budget line) and what they paid for (accounts, taxes withheld, penalties, payees), and warns of vouchers without a BURS number.',
        ],
      },
      {
        title: 'Track supplier billings until they are paid',
        steps: [
          'Enter the date each billing was **Received** on the request for payment (blank means the request date).',
          'On **Billings tracking**, choose **As of** and a **Fund**. Each unpaid billing shows where it is (request, invoice or voucher) and its age from receipt; click an age bucket to show only those.',
        ],
      },
      {
        title: 'Record a time extension and see the penalty report',
        steps: [
          'On **Penalties and extensions**, choose **Record a time extension**, pick the **Purchase order**, the **Kind** (time extension, force majeure or suspension), the **Days**, the **Reference** and the **Reason**.',
          'Another officer with penalty approval chooses **Approve** or **Disapprove** (with a reason). Approved days move the delivery date used for liquidated damages.',
          'The report shows penalties set on invoices and the voucher that deducted them, late deliveries still accruing, and contracts whose penalties reached the rescission threshold. The approved late-delivery penalty rule (in the demo, the rule of the IRR of RA 12009 Sec. 71.1.4) is one tenth of one percent of the value of the delayed goods per day, at most ten percent of the contract. The voucher deducts the approved penalty and credits Fines and Penalties - Business Income (40202230).',
        ],
      },
      {
        title: 'Transmit vouchers with a transmittal slip',
        steps: [
          'On **Transmittal slips**, choose **New transmittal slip**, check **From**, **To** and **Purpose**, and tick the approved vouchers to send.',
          'Choose **Transmit**: the slip gets its number (TS-year-number) and counts each voucher\'s attachments. Choose **Print** for the slip, in the approved layout (the demo\'s PCSO-style slip: agency header, form number, transmitted, noted and received signatures, copy distribution; replaced under Document templates).',
          'When the receiving office signs for it, choose **Record receipt** and enter who received it.',
        ],
      },
      {
        title: 'Print a voucher with its check',
        steps: [
          'Open an approved or paid voucher and choose **Print DV with check**, or choose it beside a signed check under **Checks**. It prints the voucher with every supplier billing it pays, then the check.',
        ],
      },
    ],
    tips: [
      'Click a voucher number in any report to open the voucher; click an account under **Application of funds** to open its general ledger.',
      'The **Payment register** lists every voucher paid in the period by any method; filter by **Fund** and **Method**.',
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
        title: 'Find a document by its barcode',
        steps: [
          'On the **Vouchers** tab, click **Scan a barcode** and scan the barcode printed on a voucher, supplier invoice, request for payment or purchase order (or type its number and press Enter).',
          'The document opens; if several share the number, choose one from the list. Every voucher shows and prints its number as a barcode.',
          'Receipts (invoices) and checks print their number as a barcode too. The same **Scan a barcode** field is at the top of **Cash management** and **Checks**: a scanned receipt opens the receipts of its date, a scanned check opens its life cycle. Each user finds only the documents they may see.',
        ],
      },
      {
        title: 'See payables per fund and print a voucher\'s BIR 2307',
        steps: [
          'On **By fund**, see what each of the Charity, Prize and Operating Funds owes by age, what was approved, paid and withheld in the period, and whether each fund\'s voucher numbers run without gaps. **Aging** and **Supplier ledger** also filter by **Fund**.',
          'Open an approved voucher that withheld tax and choose **BIR 2307 for this voucher** for the certificate of that payment; the **BIR 2307** tab gives each payee\'s quarterly certificate.',
        ],
      },
      {
        title: 'Prepare a voucher in a foreign currency',
        steps: [
          'In the new voucher, choose the currency in **Billed in** (shown when foreign currencies are kept under **Foreign currency**).',
          'Enter the billings and charges in that currency. The approved rate of the voucher date and the peso equivalent are shown.',
          'To use another rate, type it in **Own rate** and give the reason.',
          'Withholding is computed in pesos; the voucher keeps the amount payable in the currency, which the check later pays.',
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
          'Use **Billing age** and **Aging** to see unpaid invoices and vouchers by age. To see one sector, department, division, area, region or branch only, choose it under **Report by**, then the unit.',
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
      'The voucher list shows **Approved on** and **Posted on** with the journal number.',
      'Choose the voucher\'s **kind of claim** (the approved list, setting ap.claim-types: supplies and goods, repairs, infrastructure, consulting, professional and general services, salaries, travel, prizes, charity and medical assistance, utilities, rentals, cash advances, petty cash and remittances, each with its COA Circular 2012-001 documents) and attach each required document under **Supporting documents**; the voucher cannot be submitted or approved until all are filed.',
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
          '**Accounts payable:** an approved request becomes a draft voucher there, and a cancelled or disapproved voucher returns the request to approved.',
          '**Procurement:** takes the charges, the payee and the fund from a chosen purchase order.',
          '**Suppliers:** takes the payee from the supplier list.',
          '**Chart of accounts:** the account of each charge is chosen from the chart.',
          '**Approvals:** sends the submitted request to the department for a decision.',
          '**Document numbering:** the request number comes from the numbering series.',
        ],
      },
    ],
    tips: [
      'The list shows **Approved on**, and **Posted on** with the journal number once the request\'s voucher is posted.',
      'Submission needs at least one billing and one attached document. Billings must total the same as the charges.',
      'A returned request comes back as a draft with the reason shown. A disapproved request is closed.',
      'Use the **Status** filter to find drafts, approved or vouchered requests.',
      'If the voucher is cancelled or disapproved, the request returns to approved and can be vouchered again.',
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
      'A returned or disapproved schedule must be created again.',
      'A voucher can be recorded only once against a schedule.',
    ],
  },

  '/suppliers': {
    purpose:
      'One master for suppliers and claimants (prize winners, beneficiaries and other payees), shared by procurement, payables and property. New records and every change take effect only after approval, on the date the change states; documents of earlier dates keep the details then in force.',
    who: 'Everyone who works with suppliers can view it; claimants only those who pay or audit them. Supplier maintenance staff propose changes, and a different supplier approver decides them under **Approvals**.',
    tasks: [
      {
        title: 'Find a supplier or claimant',
        steps: [
          'Type in **Name, code or TIN**, and narrow by **Status** or **Account group**.',
          'Look for **change pending** or **change scheduled** beside a record.',
          'Click a record to open its details, its schedule and its history.',
        ],
      },
      {
        title: 'Add a supplier or claimant',
        steps: [
          'Choose **New supplier or claimant** and pick the **Account group** first: it marks which details are required.',
          'Leave **Code** blank to take the next number of the group\'s series, or enter one if the group allows it.',
          'Fill in the details. A warning shows any record with the same TIN or name.',
          'Leave **Control account** blank to use the group\'s. Another account is shown to the approver.',
          'Enter the **Reason** and choose **Submit for approval**.',
        ],
      },
      {
        title: 'Change details from a date',
        steps: [
          'Open the record and choose **Change details**.',
          'Make the change and set **Takes effect on** (today or later). Vouchers and certificates of earlier dates keep the old details.',
          'To fix a recorded error, tick **Correction of a recorded error**; it may be dated back.',
          'Give the reason and choose **Submit for approval**. The approver sees each field before and after.',
        ],
      },
      {
        title: 'Activate, hold, block or deactivate',
        steps: [
          'Open the record and use the **Active** switch, or choose **Put on hold**, **Block**, **Deactivate** or **Reactivate**.',
          'Set the date it takes effect and the reason, and submit for approval.',
          '**On hold:** orders, invoices and vouchers are still allowed, but checks and cash payments are held. **Blocked** or **inactive:** no new transactions.',
        ],
      },
      {
        title: 'Add or retire a bank account',
        steps: [
          'Open the record and choose **Add bank account**.',
          'Enter the bank details and **How it was verified** (e.g. bank certificate and a call-back to the contact on file).',
          'Choose **Submit for approval**. To stop using an account, choose **Retire** on its row.',
        ],
      },
      {
        title: 'See a supplier\'s schedule',
        steps: [
          'Open the record and choose **Schedule and history of transactions**.',
          'Choose the **Year** and **As of** date. The table shows each month\'s orders, invoices, vouchers, taxes withheld and payments, with the year to date.',
          'Click an amount to list that month\'s documents; click a document to open it.',
          'Below are the balance with its aging, the open invoices and vouchers, the purchase history and the payment history. Use **Export** to save them.',
        ],
      },
      {
        title: 'Review a change and its history',
        steps: [
          'Open **Changes awaiting approval** and choose **Review** to see the fields changed, the date and any warnings.',
          'For one record, open **Versions and change log**: the versions with their dates, the status history and every request.',
        ],
      },
      {
        title: 'Reconcile the supplier subledger',
        steps: [
          'Open **Subledger reconciliation** and choose the **As of** date.',
          'Each line compares what the payables records owe a supplier with the ledger lines posted to it on its control account.',
          'Postings to the control accounts that name no supplier are listed separately. Tick **Only differences** to see what to explain.',
        ],
      },
      {
        title: 'Print the master list',
        steps: ['Choose **Print master list**. As of a past date, each record shows the details then in force.'],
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
          '**Chart of accounts:** the control account of a record or its group must be an active control account in the chart.',
          '**Imports:** suppliers can be loaded in bulk through the Supplier import, with approval.',
          '**Approvals:** sends new suppliers, changes, status changes and bank account changes for a decision.',
        ],
      },
    ],
    tips: [
      'A record can have only one change waiting at a time. A change dated later waits for its date and is applied that night.',
      'Account groups (required details, code series, control account, one-time limit, confidentiality) are a setting changed under Administration › Configuration and approved there.',
      'A one-time payee may have only as many vouchers as its group allows; add it as a regular supplier to pay it again.',
      'Claimants never appear on quotations or purchase orders, and only payables, accounting and audit staff see them.',
      'Enter the tax category exactly as in the withholding tax table. Leave it empty only for an exempt supplier.',
      'Bank detail changes are a common fraud route, so the approver should confirm them with the supplier through a known contact.',
      'Bank account numbers are shown masked. Users allowed to see them can choose **Reveal**, and each reveal is recorded.',
    ],
  },
}
