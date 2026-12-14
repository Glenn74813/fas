import type { PageHelp } from './types'

export const OVERVIEW_ACCOUNTING_HELP: Record<string, PageHelp> = {
  '/': {
    purpose: 'Your start page. It shows what is waiting for you, your latest notifications and a dashboard of figures for the areas you work in.',
    who: 'Every signed-in user. What you see on the dashboard depends on your roles.',
    tasks: [
      {
        title: 'See what needs your attention',
        steps: [
          'Open **Home** from the menu. The three tiles at the top show **Waiting for your approval**, **Escalated** and **Unread notifications**.',
          'Click a tile to go straight to **Approvals** or **Notifications**.',
          'Under **Approvals waiting for you**, the first few tasks are listed with the kind of document, its summary and amount. Click a summary to open the document.',
          'Click **Open approvals** to see the full list and decide on each task.',
        ],
      },
      {
        title: 'Read your latest notifications',
        steps: [
          'Look at **Recent notifications** on the right. Unread ones are in bold.',
          'Click **View all** to open the full list of notifications.',
        ],
      },
      {
        title: 'Use your dashboard',
        steps: [
          'Scroll to **Your dashboard**. Each panel is one area of the system, such as Accounting or Treasury, with its key figures.',
          'A figure shown in orange needs action, and the panel header says how many do.',
          'Click any figure to open the screen behind it.',
          'Charts above the panels show how key figures are moving over time.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Approvals:** the three tiles and the list of waiting tasks come from here. Every module that needs a second person sends its documents to Approvals, and decisions go back to the module and to the bell.',
          '**My alerts:** your notifications, including scheduled alerts, arrive through the bell, and the unread count on Home comes from the same list.',
          '**Management reports:** the dashboard figures and charts are prepared there, from the posted books.',
          '**Accounting, Cash management, Accounts payable, Procurement, Inventory, Property (PPE), Budget and the other modules:** each has a dashboard panel of key figures for the roles you hold, and a click opens the matching screen.',
        ],
      },
    ],
    tips: [
      'Approvals themselves are decided under **Approvals**; Home only shows you the first few.',
      'Notifications come through the bell in the header, which shows how many are unread. FAS does not show pop-up messages.',
      'The tiles and dashboard refresh on their own, so you do not need to reload the page.',
    ],
  },

  '/tasks': {
    purpose: 'Decide on documents other people have submitted, and follow the progress of the documents you submitted yourself.',
    who: 'Everyone who approves or submits documents. Workflow administrators also see the **All open tasks** tab and can reassign tasks.',
    tasks: [
      {
        title: 'Approve a document',
        steps: [
          'Open **Approvals**. The **Waiting for me** tab opens first.',
          'Click **Open** on a task to look at the document itself, including its attachments and history.',
          'Click **History** to see who submitted it and which approval steps are done.',
          'Click **Approve**. You may add a comment, then click **Approve** again to confirm.',
        ],
      },
      {
        title: 'Return or disapprove a document',
        steps: [
          'In **Waiting for me**, click **Return** if the preparer can fix it, or **Disapprove** if it must not go ahead.',
          'Enter the **Reason (required)**. The submitter sees it.',
          'Confirm with **Return** or **Disapprove**.',
          'A returned document goes back to its preparer to correct and submit again. A disapproved one ends there.',
        ],
      },
      {
        title: 'Follow or withdraw what you submitted',
        steps: [
          'Open the **My submissions** tab.',
          'Check the **Status** and the **Outcome note**, which holds the approver\'s reason or comment.',
          'Click **History** to see each approval step.',
          'To stop an approval that is still in progress, click **Withdraw**, enter the reason and confirm.',
        ],
      },
      {
        title: 'Reassign a task (workflow administrators)',
        steps: [
          'Open the **All open tasks** tab to see every open approval in the system.',
          'Click **Reassign** on the task.',
          'In **Assign to**, choose the person, or **Everyone who may approve this step** to open it to all eligible approvers.',
          'Enter the **Reason (required)** and click **Reassign**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro: 'Approvals is the one place where documents from every module wait for a decision.',
        items: [
          '**Journal entries, Recurring journals and Fiscal periods:** manual journals, reversals, reopening of periods and year-end closing come here for approval. An approved journal is posted and numbered.',
          '**Chart of accounts, Posting rules and Cost allocation:** changes to accounts, posting rules, allocation rules and allocation runs wait here before they take effect.',
          '**Accounts payable, Payment requests, Accounts receivable and Employee receivables:** vouchers, payment requests, write-offs and cash advance liquidations are approved here.',
          '**Procurement, Inventory, Property (PPE), Budget, Billing and e-invoices and Revenue allocation:** their documents that need a second person are sent here, and the module acts on your decision.',
          '**Financial statements, Foreign currency and Bank reconciliation:** statement layouts, exchange rates and reconciliations are decided here too.',
          '**My alerts:** when a task opens for you, is escalated or is decided, a notification arrives through the bell.',
          '**Audit log:** every decision and reassignment is recorded.',
        ],
      },
    ],
    tips: [
      'You never see your own documents in **Waiting for me**: the person who prepares a document cannot approve it.',
      'The same person cannot approve two levels of the same document.',
      'A task past its due time is marked **Escalated** and is also opened to the people named for escalation.',
      'When a task opens for you, a notification arrives through the bell. The submitter is also notified of your decision.',
      'Tasks you receive as someone\'s delegate are marked in the summary.',
    ],
  },

  '/my-accountability': {
    purpose: 'Shows the government property issued to you on a PAR or ICS, and what you held before, so you can check it against what you actually have.',
    who: 'Every employee. The page works only if your sign-in is linked to your employee record.',
    tasks: [
      {
        title: 'Check what is issued to you',
        steps: [
          'Open **My accountability**.',
          'Read the summary above the table: your name, position and employee number, and the number and total cost of the items you hold.',
          'In the table, check each item\'s **Property no.**, **Description**, **Document**, **Issued** date, **Cost** and **Status**.',
          'Items you no longer hold are shown faded, with the date and person under **Released**. Items still with you show "held".',
        ],
      },
      {
        title: 'See what you held on another date',
        steps: [
          'Change the **As of** date at the top of the page.',
          'The summary and the table update to that date.',
        ],
      },
      {
        title: 'Print your accountability',
        steps: [
          'Set **As of** to the date you want.',
          'Click **Print**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Property (PPE):** the items, issue documents (PAR or ICS) and returns come from Property. This page only reads them; changes are made there.',
          '**Employee receivables:** your employee record, position and employee number come from the employee records kept there.',
          '**Users and access:** your sign-in must be linked to your employee record for this page to find your items.',
        ],
      },
    ],
    tips: [
      'Report any difference between this list and what you hold to the property office.',
      'If the page says no employee record is linked to your sign-in, ask the keeper of the employee records to link it.',
      'The page is read-only: you cannot change anything here.',
    ],
  },

  '/notifications': {
    purpose:
      'Everything FAS tells you, newest first: approvals waiting for you, reminders and escalations, the outcome of what you submitted, and your scheduled alerts. The bell in the top bar shows how many you have not read.',
    who: 'Every user.',
    tasks: [
      {
        title: 'Open what a notice is about',
        steps: [
          'Click the **bell** in the top bar.',
          'Click a notice. It is marked read and opens the page it is about; an approval opens **Approvals** with that approval highlighted.',
          'If the approval was decided or moved meanwhile, **Approvals** says it no longer waits for you.',
        ],
      },
      { title: 'Mark everything read', steps: ['Click **Mark all read**. The bell count goes to zero.'] },
      {
        title: 'Choose what also comes by e-mail or SMS',
        steps: ['Click **Notification settings**. See the help on that page.'],
      },
    ],
    tips: ['Notices never contain amounts or personal data; open them in FAS, where your permissions apply.'],
  },

  '/notifications/settings': {
    purpose:
      'Choose which notices also come by e-mail and by SMS, verify your mobile number, set quiet hours for SMS and turn the morning summary of waiting approvals on or off. Every notice always reaches you in the bell.',
    who: 'Every user, for their own notices.',
    tasks: [
      {
        title: 'Turn e-mail or SMS on or off for a kind of notice',
        steps: [
          'Open the bell, then **Notification settings**.',
          'In **What comes by e-mail and SMS**, tick or clear **E-mail** or **SMS** on the row of the notice.',
          '**Approval waiting for you** and **Overdue or escalated approval** always come by e-mail (marked **Always**): approvers must know what waits for them.',
          'SMS is offered only for the kinds PCSO approved for SMS, and only after your mobile number is verified.',
          'Click **Save settings**.',
        ],
      },
      {
        title: 'Verify your mobile number',
        steps: [
          'Your number is recorded by your security administrator under **Users and access**.',
          'Click **Send me a code**. An SMS with a six-digit code is sent to your number; it is valid for 10 minutes.',
          'Type it in **Code from the SMS** and click **Verify**. The number shows **Verified**, and you agree to receive approval notices by SMS.',
          'If your number changes, SMS stop until you verify the new one. To stop SMS, click **Stop SMS to this number**.',
        ],
      },
      {
        title: 'Set quiet hours',
        steps: [
          'Enter **Quiet from** and **Quiet until** (Philippine time), for example 21:00 to 07:00.',
          'SMS that come during those hours are sent when they end. E-mail and the bell are not held.',
          'Click **Save settings**. To remove them, click **No quiet hours** and save.',
        ],
      },
      {
        title: 'Get a morning summary of what waits for you',
        steps: [
          'Turn on **Each working morning, e-mail me a summary of the approvals waiting for me** and save.',
          'Each working day at 7:00 AM you receive one e-mail listing every approval waiting for you, overdue ones first, including those you may approve as a delegate.',
        ],
      },
    ],
  },

  '/assistant': {
    purpose: 'Ask the AI assistant how to do something in FAS. Where your installation allows it, you can also ask about the records you may already see, such as totals by month or what is waiting on your dashboard.',
    who: 'Users whose roles include the AI assistant. It is available only when the system administrator has turned it on.',
    tasks: [
      {
        title: 'Ask a question',
        steps: [
          'Type your question in **Your question**, for example how to reverse a posted journal entry.',
          'Press **Enter** or click **Ask**. Use **Shift+Enter** for a new line.',
          'Read the answer. If the assistant looked anything up, a line under the answer says what.',
          'Ask a follow-up question in the same box; the assistant remembers the conversation.',
        ],
      },
      {
        title: 'Start again or find an earlier conversation',
        steps: [
          'Click **New conversation** to start on a new subject.',
          'Click a conversation under **Your conversations** to see it again and continue it.',
          'Click **Remove from list** to take a conversation off your list. It stays on record.',
        ],
      },
    ],
    tips: [
      'The assistant cannot post, approve, pay or change anything. It tells you which screen to use instead.',
      'It sees only what your roles allow you to see. If it says you are not allowed, ask for the access through your supervisor.',
      'Answers are written by an AI model and can be wrong. Check figures against the report or screen before you rely on them, and open **Budget and reports > Ad hoc reports** to see or export a full report.',
      'Your questions, and any figures looked up to answer them, are sent to the model provider. Do not type passwords or personal data that the question does not need.',
    ],
  },
  '/alerts': {
    purpose: 'Choose which things you want to be told about on a schedule, such as warranties or leases ending or stock running low.',
    who: 'Every user. The alerts offered depend on your roles.',
    tasks: [
      {
        title: 'Set up an alert',
        steps: [
          'Click **New alert**.',
          'In **Tell me about**, choose the alert. A line under it explains what it lists.',
          'If the alert looks ahead, set **Days ahead**.',
          'In **How often**, choose **Every day**, **Every week** or **Every month**. For weekly, pick the day in **On**; for monthly, enter the **Day of the month**.',
          'Click **Save**.',
        ],
      },
      {
        title: 'See what an alert would list today',
        steps: [
          'Find the alert in the table.',
          'Click **See today\'s list**.',
          'Read the matching items. The window says "Nothing matches today." when there is nothing to report.',
        ],
      },
      {
        title: 'Change or stop an alert',
        steps: [
          'Click **Change** on the alert.',
          'Adjust **Days ahead**, **How often** or the day.',
          'To pause it, set **Status** to **Stopped**. Set it back to **On** to restart it.',
          'Click **Save**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Inventory:** stock alerts, such as low stock, are offered here when your roles cover Inventory.',
          '**Property (PPE):** property alerts, such as warranties or leases ending, are offered here when your roles cover Property.',
          '**Users and access:** the alerts offered to you depend on your roles.',
        ],
      },
    ],
    tips: [
      'Each alert arrives through the bell, and also by e-mail or SMS if you receive those.',
      'Nothing is sent when nothing matches.',
      'The table shows when each alert last ran and how many items it found under **Last run**.',
      'If the page says no alerts are offered for your roles, there is nothing to set up.',
    ],
  },

  '/journals': {
    purpose: 'Lists every journal in the books, both the manual journals accountants prepare and those other modules post automatically, and is where manual journals are prepared, submitted and reversed.',
    who: 'Accountants prepare and submit journals; the Chief Accountant approves them under **Approvals**. Controllers and auditors can read.',
    tasks: [
      {
        title: 'Record a journal entry',
        steps: [
          'Click **New journal**.',
          'Fill in **Posting date** (this decides the period), **Document date** and a **Description**. Tick **Adjustment period** for a year-end adjustment, or set **Auto-reverse on (accruals)** if an accrual should reverse itself.',
          'On each line, choose the **Account** (type a code or part of the title), the **Fund** and the **Financial unit**. Add **Particulars** and, for a control account, the **Trans Code / Trans Party**.',
          'Enter the amount in **Debit** or **Credit**, one side only. Click **Add line** for more lines.',
          'Check that the tag beside the totals says **Balanced**, then click **Check entries**: every problem is listed at once (account, fund, office, subsidiary ledger, balance, open period and your office\'s validation rules) and the lines concerned are shaded. Fix them, then click **Save draft**.',
        ],
      },
      {
        title: 'Set up an accrual that reverses itself',
        steps: [
          'In the new journal, set **Auto-reverse on (accruals)**, or click **First day of next month** under it.',
          'Under **The reversal**, choose **Posts on its date (approved with this accrual)**, or **Prepared on its date and sent for approval** if the reversal must be approved again.',
          'Submit the accrual as usual. On the date the system reverses it, or prepares the reversal in your name for someone else to approve under **Approvals**.',
          'Click **Accruals to reverse** above the list to see every accrual waiting for its reversal: scheduled, due, waiting for approval, or one that could not be reversed (for example its period is closed) and will be tried again.',
        ],
      },
      {
        title: 'Find adjusting and closing entries, and PAS 8 changes',
        steps: [
          'Each journal is a regular entry, an adjusting entry (an accrual that reverses itself, an adjustment-period entry, or a period-end entry posted by the system such as depreciation, cost allocation or revaluation) or a closing entry (the year-end close). The list shows it beside the type, and the journal under **Entry**.',
          'Use **Entry** above the list to show only adjusting or only closing entries; the General Journal marks them too.',
          'To tag a journal, open it and click **Tag as a PAS 8 change, prior-period correction or COA adjustment**: a change in accounting policy (applied retrospectively: name the earliest year it restates), a change in an accounting estimate (applied from this period on), the correction of a prior-period error, or an adjustment the COA auditor asked for.',
          'Use **Tag** above the list to find tagged journals. Policy changes, estimate changes and error corrections of the year are listed in the PAS 8 schedule of the notes to the financial statements.',
        ],
      },
      {
        title: 'Copy lines from earlier journals',
        steps: [
          'Open the journal whose lines you need and click **Copy lines…**.',
          'Tick the lines to copy. Under **Copy into**, keep **A new draft** (and set its posting date) or choose one of your drafts to add the lines to.',
          'Click **Copy**. The draft opens; repeat from other journals to gather more lines, then edit, check and submit it.',
          'The draft shows **Copied from** with a link to each journal and line it came from; the earlier journal shows **Copied into**.',
        ],
      },
      {
        title: 'Submit a draft for approval',
        steps: [
          'Open your draft from the list.',
          'If a red box says **Not ready to submit**, read the problems, click **Edit**, fix them and **Save draft**.',
          'Click **Submit for approval**. The button stays disabled while problems remain.',
          'The Chief Accountant decides under **Approvals**. On approval the journal is posted and numbered.',
        ],
      },
      {
        title: 'Reverse a posted journal',
        steps: [
          'Open the posted journal.',
          'Set the **Reversal date**.',
          'Click **Reverse…**, type the reason and click **Submit reversal**.',
          'The reversal goes for approval. When approved, the original shows **Reversed by** with the reversal\'s number.',
        ],
      },
      {
        title: 'Find, copy, cancel or print a journal',
        steps: [
          'Filter the list by **Status**, **From**, **To**, **Number, description or reference**, or **Account**, then click a row to open it.',
          'Click **Copy entry** to start a new draft from a whole journal, for example to replace a disapproved or reversed one. The copy is dated today and keeps a link to the journal it came from.',
          'Click **Cancel journal** to withdraw your own draft or pending journal, and give the reason.',
          'Click **Print JEV** to print the Journal Entry Voucher. Before the journal is posted, **Print draft JEV** (a draft) or **Print JEV (not posted)** (waiting for approval, disapproved or cancelled) prints it with its REF- reference and marked across the page with its status, e.g. **DRAFT — NOT APPROVED** or **PENDING APPROVAL — NOT POSTED**; these copies are logged apart from the original and reprints.',
        ],
      },
      {
        title: 'Search journals by office, fund, preparer or document date',
        steps: [
          'Use the second row of filters: **Document date from** and **Document date to** (the date of the source document, beside the posting date), **Fund**, **Financial unit**, **Source module**, **Prepared by** and **Approved by** (type part of the name).',
          'To see the journals of every office under a sector, department, division, area, region or branch, choose it under **Report by**, then the unit, and whether offices are grouped as the structure stood on the **To** date or as it stands now.',
          'The list shows each journal\'s posting and document dates, who prepared it and when, who approved it and when, and when it was posted. For a journal posted from another module these are the source document\'s preparer and approver.',
          'In the account picker, type the full account code and press Tab to take it (its title then shows), or type part of the title to find the code.',
        ],
      },
    ],
    sections: [
      {
        title: 'Journals other modules post automatically',
        intro: 'These are posted by the system the moment their document is finished, in the same step, so a document never exists without its journal. They appear in this list with a link to the document that made them. The accounts each one charges come from **Posting rules**.',
        items: [
          '**Cash management:** official receipts when issued, deposits when recorded, fund transfers between bank accounts when approved.',
          '**Checks:** checks when prepared, stale checks when set aside, and vouchers paid in cash (**Pay in cash**).',
          '**Accounts payable:** disbursement vouchers when approved, supplier invoices when they pass the three-way match.',
          '**Prepaid and accrued:** each scheduled amortization or accrual when it falls due.',
          '**Accounts receivable:** agents\' remittances when applied, penalties and fees, write-offs when approved, allocated transfers.',
          '**Employee receivables:** cash advance liquidations when approved.',
          '**Revenue allocation:** sales uploads when allocated, advance sales when the draw is held, reallocations when approved.',
          '**Billing and e-invoices:** bills when finalized, payments when recorded, credit notes when approved (a debit note becomes a new bill).',
          '**Inventory:** deliveries accepted on an IAR, issues on a requisition (RIS), stock transfers, adjustments and returns.',
          '**Property (PPE):** semi-expendable items issued on an ICS, the monthly depreciation run, impairments, adjustments such as improvements, property transfers and disposals.',
          '**Accounting:** cost allocation runs, foreign currency revaluation, inter-branch entries, year-end closing, and journals brought in through **Imports** (such as opening balances).',
        ],
      },
      {
        title: 'How it connects to other modules',
        items: [
          '**Approvals:** a manual journal, a reversal or a recurring-journal draft is decided there; on approval it is posted and numbered.',
          '**Chart of accounts:** each line must use an active detail account that is open on the posting date.',
          '**Fiscal periods:** a journal posts only into an open period.',
          '**Organization structure:** the office on each line comes from the office structure.',
          '**Document numbering:** the journal number is given from the numbering set up there.',
          '**Ledgers and Financial statements:** posted journals feed the trial balance, ledgers and statements.',
        ],
      },
    ],
    tips: [
      'A journal posted from a module shows **Document prepared** and **Document approved**: who prepared and who approved the source document (voucher, receipt, bill…), and when. The printed JEV and the GL ad hoc report carry them too.',
      'A journal that corrects a prior-period error, or that the COA auditor asked for, is tagged in its details (**Tag as prior-period correction or COA adjustment**), with the year it restates or the audit observation memorandum.',
      'Attach the documents supporting a journal under **Supporting documents** in the journal\'s detail; they cannot be removed afterwards.',
      'Petty cash posts nothing on its own: the fund is set up and replenished through disbursement vouchers, which post as vouchers.',
      'A journal has no number until it is posted; until then it goes by a reference such as **REF-1A2B3C4D**, the same while it is a draft, waiting for approval, disapproved or cancelled; the **Status** column says which. Numbers are given only at posting, in one unbroken series, so journals that are cancelled leave no gaps.',
      'Other systems can send journals through the API (a batch of journal lines with its own key). They are checked exactly like an uploaded file and wait for approval under **Approvals**; see them under **Imports**.',
      'Debits must equal credits, and each fund must balance on its own.',
      'Only the preparer can edit, submit or cancel a journal, and the preparer cannot approve it.',
      'Posted journals are never edited. Reverse them, then copy to re-enter.',
      'Journals posted by other modules cannot be reversed here; cancel the source document in its own module.',
      'When foreign currencies are in use, a **Currency** column appears and the peso equivalent and rate are shown under the amount.',
      'The preparer is notified through the bell if the journal is approved, returned or disapproved.',
    ],
  },

  '/recurring-journals': {
    purpose: 'Set up templates for entries that repeat, such as monthly rent. On each run date the template prepares a draft journal for you.',
    who: 'Accountants who prepare journals. Only the owner of a template can edit or stop it.',
    tasks: [
      {
        title: 'Create a recurring journal',
        steps: [
          'Click **New template**.',
          'Enter the **Name** and the **Journal description**.',
          'Choose the **Frequency** (Monthly, Quarterly or Annually), the **First run** date, and the **Ends** date if there is one.',
          'Fill in each line with the account, **Fund**, **Financial unit**, and **Debit** or **Credit**. For a control account, the **Trans Code** comes from the account; pick the **Trans Party** from its list. Click **Add line** as needed.',
          'Check that the debit and credit totals agree, then click **Create**.',
        ],
      },
      {
        title: 'Review the draft a run creates',
        steps: [
          'On the run date, a draft journal is created in your name.',
          'Click **Last draft** on the template to open it in **Journal entries**.',
          'Check the amounts and click **Submit for approval**.',
        ],
      },
      {
        title: 'Change or stop a template',
        steps: [
          'To change one, click **Edit**, adjust the details and click **Save**. Changes apply to future runs only.',
          'To stop one, click **Stop**, enter the reason and confirm with **Stop**.',
          'A stopped template shows "stopped" and makes no more drafts.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro: 'A template only prepares drafts; the draft then follows the normal path of a journal.',
        items: [
          '**Journal entries:** each run creates a draft journal there in your name, ready to review and submit.',
          '**Approvals:** you submit the draft and the Chief Accountant decides on it here; only then is it posted.',
          '**Chart of accounts:** the accounts on each line must be active and open to entries on the run date, or the run makes no draft.',
          '**Organization structure:** the office on each line is taken from the offices set up there.',
          '**Fiscal periods:** the draft can be posted only into an open period.',
        ],
      },
    ],
    tips: [
      'Nothing posts by itself: every draft is reviewed and submitted for approval like any journal, and approved under **Approvals**.',
      'The first run date must fall on day 1 to 28 of a month, and cannot be in the past.',
      'If a run fails, for example because an account was closed, no draft is made. Correct the template.',
      'Drafts already created are not changed when you edit a template.',
    ],
  },

  '/ledgers': {
    purpose: 'Reports from the books: trial balances, the general ledger, the General Journal, subsidiary ledgers, trends, variances and branch consolidation, all from posted journals.',
    who: 'Accountants, the Chief Accountant, the Controller and auditors. Nothing here changes the books, except the inter-branch entry on the last tab.',
    tasks: [
      {
        title: 'Review postings the ledger refused',
        steps: [
          'Open the **Posting exceptions** tab. **Show** **Open** lists the postings still waiting; set **From** and **To** to narrow them.',
          'Each row names the source document, the **Rule broken** (e.g. period closed, account inactive, no posting rule) and its details.',
          'Fix the cause (reopen the period, add the posting rule, correct the account) and post the document again.',
          'Click **Resolve**, write **What was done** and click **Resolve**. Click **Export CSV** to download the list.',
        ],
      },
      {
        title: 'Run a trial balance',
        steps: [
          'Open the **Trial balance** tab.',
          'Choose the **Period**. Optionally narrow by **Fund** and **Org unit**.',
          'Tick **Include offices below (cost centre)** to include the offices under the one you chose.',
          'To see one sector, department, division, area, region or branch only, choose it under **Report by**, then the unit.',
          'Read the banner for whether the debits and credits agree. Click **Export CSV** to download it.',
        ],
      },
      {
        title: 'Look at an account\'s general ledger',
        steps: [
          'Open the **General ledger** tab.',
          'Choose the **Account**, the **From** and **To** dates, and optionally the **Fund** and **Org unit**.',
          'Optionally choose a unit under **Report by** for the offices under a sector, region, branch or other unit.',
          'Click **Show**. Each line shows its posting and document dates, fund and office names, the source, who prepared and approved the entry and when, and when it was posted.',
          'Click **Export CSV** to download the ledger with these columns (times are Philippine time).',
          'Click a journal number in the list to open that journal.',
        ],
      },
      {
        title: 'Review the General Journal or a subsidiary ledger',
        steps: [
          'For the General Journal, open the **General journal** tab, set **From** and **To** (and optionally **Type** and **Source module**), and click **Show**. Click **Print** to print it.',
          'For a subsidiary ledger, open **Subsidiary ledgers**, choose the **Subledger** (and optionally a **Control account (optional)**), set the dates and click **Show**.',
          'Select a line to see the detail behind it.',
          'Click **Print or save the ledgers** for the Subsidiary Ledger book of what is shown (one ledger per party, with the balance brought forward and a running balance), or **Print or save this ledger** for the party you selected.',
        ],
      },
      {
        title: 'Print a book of accounts',
        steps: [
          'Open the **General journal** tab.',
          'In **Print a book of accounts**, choose the book: **General Journal (every entry)**, **General Journal (entries not in the cash journals)**, **Cash Receipts Journal**, **Cash Disbursements Journal**, **Check Disbursements Journal**, **General Ledger (every account with a balance or entries)**, **Subsidiary Ledger**, **Sales Journal**, **Purchase Journal**, **Inventory Book** or **Audit trail (activity log)**.',
          'Set **From** and **To** (or **As of**). Optionally choose the **Fund**, and under **Report by** the sector, region, branch or other unit whose offices it covers.',
          'For the **General Ledger** you may choose **One account (optional)**; for the **Subsidiary Ledger** choose the **Control account**, the **Subledger**, or both.',
          'Click **Print or save**, then **Print**, **Save as CSV** or **Save as Excel** (the cash journals and the Subsidiary Ledger come out on COA\'s own forms).',
        ],
      },
      {
        title: 'Compare periods and check the year-end',
        steps: [
          'Open **Account trend** to see balances or movements over a **Fiscal year**; choose **Show** to switch between **Cumulative balance** and **Movement in the period**.',
          'Open **Variance**, choose the dates and what to **Compare with**, optionally set **Flag changes of at least ₱** and **and at least %**, then click **Show**. Tick **Flagged only** to see just the big changes.',
          'Open **Post-closing trial balance**, choose the **Closed fiscal year**, and check it balances after year-end closing.',
          'On each of these tabs, and on **General journal** and **Subsidiary ledgers**, **Report by** limits the report to the offices under a sector, department, division, area, region or branch; the note above the report names what it covers.',
        ],
      },
      {
        title: 'Reconcile or consolidate branches',
        steps: [
          'Open **Branches and consolidation**.',
          'In **Report**, choose **Reciprocal accounts reconciliation** or **Consolidated trial balance**, then set **As of** and **Fund**.',
          'Click **Print** to print the report.',
          'To record a transfer between head office and a branch, click **Inter-branch entry**, fill it in and click **Post both sides**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro: 'Ledgers only read what has been posted; it never records a transaction of its own, except the inter-branch entry.',
        items: [
          '**Journal entries:** every report is built from posted journals, and a journal number in a list opens that journal.',
          '**Chart of accounts:** the accounts, their types and the control account flags decide how balances are grouped and which subsidiary ledgers exist.',
          '**Fiscal periods:** reports are by period, and the post-closing trial balance appears after year-end closing.',
          '**Organization structure:** the office filter and the roll-up of offices below (cost centre) follow the office structure.',
          '**Accounts payable, Accounts receivable and Employee receivables:** their documents post to control accounts, and the subsidiary ledgers show the balance of each supplier, agent or employee.',
          '**Financial statements, Budget and Management reports:** they read the same posted balances.',
          '**Cash management, Checks, Bank reconciliation and Inventory:** they compare their own records with the book balance of their account in the books.',
          '**Document templates:** the printed General Journal and books of accounts use the layouts kept there.',
        ],
      },
    ],
    tips: [
      '**Subsidiary ledgers vs GL** can be run **As of the end of** any date, e.g. a month end; it now also covers billing receivables, investments, lease liabilities, undeposited collections, inter-branch accounts and cash in bank against outstanding checks and deposits in transit. Each section says how its balance is worked out.',
      'The **General ledger** shows each line\'s **Document date** beside its posting date.',
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'On the **General ledger** tab and the **General Ledger** book, **Report by** takes the postings of the offices under the chosen unit only.',
      '**Subsidiary ledgers vs GL** compares what each module holds (agents\' receivables, cash advances, payables, the property register, petty cash, stock) with the ledger, and shows postings to control accounts that name no subledger.',
      'An **Abnormal** mark on the trial balance shows an account whose closing balance is on the side opposite its normal balance (e.g. a credit balance in a cash account).',
      'Only posted journals appear. Drafts and pending journals are not in these reports.',
      'On screen, the general ledger shows at most the first 20,000 lines and the General Journal the first 2,000 journals; narrow the dates if you see the warning. The printed books hold every entry of the period (a book over 500,000 lines says on its face that it is cut short).',
      'The cash journals follow COA\'s forms: the **Cash Receipts Journal** has collections (official receipts, bills paid, remittances, bank credits) and deposits; the **Check Disbursements Journal** has checks issued; the **Cash Disbursements Journal** has cash, petty cash and ADA or other bank payments. Each has its own columns for the accounts most used in the period, sundry columns for the rest, monthly totals, the recapitulation by account and the Chief Accountant\'s certification. Transfers between PCSO\'s own bank accounts, reversals and dishonored checks stay in the General Journal.',
      'The **General Ledger** book takes every account with entries in the period or a balance brought forward, so an account that did not move still shows its balance.',
      'The **Post-closing trial balance** has nothing to show until a fiscal year has been closed.',
      'Books of accounts for COA and BIR are printed from the **General journal** tab, under **Print a book of accounts**.',
    ],
  },

  '/pfrs': {
    purpose:
      'Makes the measurements PFRS asks for that no other module makes: government grants (PAS 20), accrued leave (PAS 19), income tax with losses and credits carried forward (PAS 12), investment property, property held for sale, revaluation and borrowing costs (PAS 40, PFRS 5, PAS 16, PAS 23), and the classification, fair value and expected credit losses of investments (PFRS 9, PFRS 13); and shows the revenue recognition policy (PFRS 15). Each is posted to the COA chart accounts once someone else approves it.',
    who: 'The Chief Accountant prepares; the Controller approves.',
    tasks: [
      {
        title: 'Record a grant and take it to income',
        steps: [
          'On **Grants (PAS 20)**, click **Record a grant received**; give the grantor, purpose, the conditions attached, the amount and date, fund and office.',
          'Someone else clicks **Approve**: the grant is posted as deferred income.',
          'As each condition is met, click **Take to income**, give the amount and the evidence, and have it approved.',
        ],
      },
      {
        title: 'Accrue leave',
        steps: [
          'On **Accrued leave (PAS 19)**, click **Upload leave credits from the HRIS (Imports)**. Under **Imports**, choose **Leave credits (HRIS) for the leave liability**, fill in the template (as of date, employee no., vacation days, sick days, monthly salary, source) with the row count and the total of the monthly salaries, and submit it; the Controller approves the upload.',
          'Check the value of each employee: credits × monthly salary × 0.0481927.',
          'Choose the office and click **Submit for approval**. Someone else approves it to post the adjustment.',
        ],
      },
      {
        title: 'Prepare the income tax',
        steps: [
          'On **Income tax (PAS 12)**, click **Prepare the income tax of a year**, and choose the year, fund and office.',
          'Add the reconciling items: permanent differences (e.g. income already subjected to final tax) and temporary ones with their difference at year end.',
          'Tick the box only if future taxable profit is probable; otherwise no deferred tax asset is recognised.',
          'Click **Compute** to check, then **Submit for approval**. Someone else clicks **Approve and post**.',
          'Net operating losses of the last three years (five for 2020 and 2021 losses) are deducted first, oldest first; excess minimum corporate income tax of the last three years is credited against the regular tax. The table under the tax shows what is carried forward and until when.',
        ],
      },
      {
        title: 'Measure property: held for sale, revaluation, borrowing costs, investment property',
        steps: [
          'On **Property measurement**, find the property (use **Show** to list investment property, property held for sale or classes under the revaluation model) and click **Measure**, or click **Prepare a measurement**.',
          'Choose the entry. To hold property for sale, give the fair value, its level and the costs to sell; depreciation must be run up to last month first.',
          'When the sale is called off, choose **No longer held for sale** and give the recoverable amount: the property returns at the lower of that and its carrying amount less the depreciation it missed, which is caught up; depreciation resumes this month.',
          'For a revaluation, give the fair value and its level; only a class whose approved model is the revaluation model is revalued. Change a model with **Change a class\'s measurement model**.',
          'For borrowing costs on construction in progress, give the loan, the period, the capitalisation rate, the weighted average expenditure and the costs incurred.',
          'Give the basis and evidence and click **Submit for approval**. Someone else clicks **Approve** to post it.',
          'To move property to or from investment property, use **Reclassify** on its card under Property (PPE) and give the change in use as the reason.',
        ],
      },
      {
        title: 'Value investments: fair value and expected credit losses',
        steps: [
          'On **Financial instruments (PFRS 9)**, each active investment shows how it is measured, its nominal and effective rates, carrying amount, fair value and loss allowance. Click **Schedule** for its effective interest schedule.',
          'Click **Fair value**, give the value, its level and its source (e.g. BVAL of the day), and submit. At FVOCI the change goes to equity; at FVTPL to profit or loss; at amortised cost it is only disclosed.',
          'Click **Credit losses**, choose the stage and give the evidence; the approved rates of setting cash.investment-ecl-rates give the allowance.',
          'Someone else clicks **Approve** to post it.',
        ],
      },
    ],
    tips: [
      'The notes take the schedules of investment property, held for sale, revaluation and borrowing costs, the fair value hierarchy, credit risk and the maturity analysis: attach them under Financial statements, Notes to the statements.',
      'The demo rates, useful lives and revenue recognition points follow the NIRC, COA Circular 2017-004 and PFRS 15, and are marked "demo" until PCSO and COA confirm them.',
    ],
  },

  '/statements': {
    purpose: 'Shows the financial statements, laid out from approved layouts that follow the formats PCSO and COA prescribe.',
    who: 'Accountants, the Chief Accountant, the Controller and auditors can view. Those who maintain statement layouts can propose new ones; someone else approves them.',
    tasks: [
      {
        title: 'View a statement',
        steps: [
          'Open **Financial statements**.',
          'Choose the **Statement**, then the **Period**.',
          'Optionally choose a **Fund**; leave it on **All funds** for the whole organisation.',
          'Use **Compare with** to add up to four earlier years next to this year, or leave it at **This year only**.',
          'Read the statement. Click **Print** to print it.',
        ],
      },
      {
        title: 'Check for accounts that are missing from the layout',
        steps: [
          'After the statement loads, look for the warning "Accounts with balances that no line includes".',
          'If it appears, those accounts are not on any line. Ask for the layout to be corrected so the statement is complete.',
        ],
      },
      {
        title: 'Propose a new layout or a new version',
        steps: [
          'Click **New layout** for a new statement, or **New version of layout** to change the one you have selected.',
          'For a new statement, enter the **Code**, **Name** and **Basis**. Set **Effective from**.',
          'Fill in the lines: **Line number**, **Label**, **Kind** (Header, Accounts or Total), the accounts, or the lines a total adds up.',
          'Enter the **Authority** (for example the COA circular or PCSO memo), then click **Submit for approval**.',
        ],
      },
      {
        title: 'Lay out the statement of changes in equity by component',
        steps: [
          'In the layout, under **Columns**, click **Add column** once for each component of equity and choose the accounts that make it up.',
          'On each line, leave **Column** on **By account** to split the line by the column each account falls under.',
          'For a line that belongs wholly to one component (the net income for the year goes to the accumulated surplus, for one), choose that column.',
          'The statement then shows every line per column, with the total at the right.',
        ],
      },
      {
        title: 'Write the notes to the statements',
        steps: [
          'Open the **Notes to the statements** tab and choose the **Year**.',
          'Click **Write a note**. Give its number, title and text; a blank line starts a new paragraph.',
          'Choose a **Schedule**: the balances of chosen accounts this year and last, or a schedule a module provides, such as the property, plant and equipment rolled forward.',
          'Click **Save**. Someone other than the writer clicks **Approve**; changing an approved note makes it a draft again.',
          'Click **Print the notes**, or **Print the PPE schedule** for the property movements of the year.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Ledgers:** the figures on every line are the posted balances from the books.',
          '**Journals:** a journal tagged as the correction of a prior-period error moves into the opening balances, and the comparative year is shown as restated.',
          '**Chart of accounts:** each line adds up accounts of the chart, and the warning about accounts with no line is checked against it.',
          '**Fiscal periods:** the period you choose decides the dates covered.',
          '**Approvals:** a new layout or a new version waits here for someone other than the preparer.',
          '**Configuration:** the cash flow statement takes PCSO\'s cash and cash-equivalent accounts from an approved setting.',
          '**Management reports:** other reports use these posted balances too.',
        ],
      },
    ],
    tips: [
      'Reports with **Report by** can be run for one sector, department, division, area, region or branch: choose it, then the unit. **Offices grouped as** chooses the structure as it stood on the report date (the default) or as it stands now, which differ after a re-categorisation; the report and its printed copy name what they cover.',
      'A layout takes effect only after someone other than the preparer approves it under **Approvals**.',
      'No layout is built in: statements appear only once the prescribed layouts have been approved.',
      'Old versions of a layout are kept, so a past period is shown as it was laid out at the time.',
    ],
  },

  '/accounts': {
    purpose: 'The list of accounts used in the books, as they stood on the date you choose. New accounts and changes take effect only after approval.',
    who: 'Everyone who needs to look up an account. The Chief Accountant proposes changes; the Controller approves them under **Approvals**.',
    tasks: [
      {
        title: 'Find an account',
        steps: [
          'Open **Chart of accounts**.',
          'Type part of the code or name in **Find code or title**.',
          'Change **As of** to see the chart as it stood on another date.',
          'Check the **Type**, the **Kind** (**Detail** accounts take entries, **Summary** accounts only group them) and the **Since** date.',
        ],
      },
      {
        title: 'Add an account',
        steps: [
          'Click **New account**.',
          'Enter the **Code**, choose the **Type**, and write the **Title / description**.',
          'Choose the **Parent (summary account)**, or leave it at top level.',
          'Tick **Detail account (takes entries)** if journals can post to it, and **Control account (entries need a subledger reference)** if a subsidiary ledger keeps it.',
          'Set **Effective from**, enter the **Reason / authority** and click **Submit for approval**.',
        ],
      },
      {
        title: 'Change an account',
        steps: [
          'Click **Change** on the account.',
          'Edit the title, parent or flags. Untick **Active** to retire the account.',
          'Set **Effective from** and enter the **Reason / authority**.',
          'Click **Submit for approval**.',
        ],
      },
      {
        title: 'See an account\'s history',
        steps: [
          'Click **History** on the account.',
          'Read each version with its dates, title, parent, status and reason.',
          'Under **Requests and approvals**, see who asked for each change, who approved or disapproved it, and when.',
        ],
      },
      {
        title: 'Delete an account created in error',
        steps: [
          'Click **Delete** on the account (Chief Accountant only).',
          'If the account was ever used (journal lines, balances, budgets, rules, settings or sub-accounts), the dialog lists why it cannot be deleted: deactivate it instead.',
          'Otherwise enter the **Reason / authority** and click **Submit deletion for approval**. The Controller approves it under **Approvals**.',
          'After approval the account leaves the chart; a copy of it and its versions is kept under **Versions and deletions**, and its code cannot be used again.',
        ],
      },
      {
        title: 'Define a segment of the accounting string',
        steps: [
          'Open the **Segments and value lists** tab and click **New segment** (Chief Accountant).',
          'Enter the **Code** and **Title** (e.g. Program/Activity/Project), its **Order**, the **Shortest value** and **Longest value**, and whether it is **Required on every line of manual and uploaded journals**.',
          'Set **In force from**, enter the **Reason / authority** and click **Submit for approval**. The Controller approves it under **Approvals**.',
        ],
      },
      {
        title: 'Keep a segment\'s list of values',
        steps: [
          'Click **Values** on the segment, then **New value**, or **Change** on a value.',
          'Enter the **Code**, **Title** and, if it groups under another value, **Under (summary value)**.',
          'To retire a value, set **Last day (to end it)**; a value used on later journals cannot be ended before them.',
          'Click **Submit for approval**. Only approved values in force on the posting date can be entered, uploaded or posted.',
        ],
      },
      {
        title: 'Require, forbid or restrict a segment for an account',
        steps: [
          'Click **New rule** under **Account-segment rules**.',
          'Choose the **Account** (the rule covers the accounts below it), the **Segment** and the **Rule**: **Required**, **Not allowed** or **Only the listed values**.',
          'Choose what it **Binds**: manual and uploaded journals, or all journals including module postings.',
          'Enter the **Reason / authority** and click **Submit for approval**. Click **End** on a rule to stop it from a date.',
        ],
      },
      {
        title: 'Report the ledger by segment',
        steps: [
          'Open the **Ledger by segment** tab.',
          'Choose the **Segment**, the **From** and **To** dates and whether **Account titles** are shown as they stood at the report date or as they stand today.',
          'Read the debits, credits and net by value and account, or click **Export CSV**.',
        ],
      },
      {
        title: 'Compare versions of the chart',
        steps: [
          'Open the **Versions and deletions** tab.',
          'Set **Chart as of** and **Compared with the chart as of**: accounts added, removed, retitled, moved or changed between the two dates are listed.',
          'Under **Scheduled changes** see approved changes that take effect on a later date (e.g. a COA revision from 1 January).',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro: 'The chart is the base that every module uses when it names an account.',
        items: [
          '**Approvals:** each new account or change waits here until the Controller decides.',
          '**Journal entries:** journal lines can use only active detail accounts that are open on the posting date; control accounts need a subledger reference.',
          '**Posting rules:** the accounts that automatic postings charge must be active detail accounts.',
          '**Accounts payable, Payment requests and Employee receivables:** the accounts on their lines are checked against the chart.',
          '**Budget:** budget lines are set against chart accounts, and a budget check uses the account of the transaction.',
          '**Financial statements and Ledgers:** account types, parents and the order of accounts decide how reports group balances.',
          '**Imports:** accounts can be loaded in bulk through an import, then follow the same rules.',
        ],
      },
    ],
    tips: [
      'A **contra** account (accumulated depreciation, allowance for impairment, sales discounts) has the opposite normal balance of its type; the chart marks it, and the trial balance flags any account whose balance is on the wrong side.',
      'Once PCSO approves the setting acct.code-structure, new accounts must have a code of an allowed length, start with their parent\'s code, and start with the digit of their type.',
      'To change many accounts at once (a COA revision), upload them with the **Chart of accounts changes** import; blank cells keep the current value.',
      'An account code never changes once created.',
      'Changes waiting for approval are listed in a blue banner at the top.',
      'History is kept and never rewritten: a change applies from its effective date forward. The database itself refuses edits to past versions and deletes that were not approved.',
      'A change dated back over a hard-closed period is refused, so reports already issued for that period stay as they were.',
      'In a journal, each segment in force shows a list of its approved values under **Segments**; uploads take them in the **segments** column, e.g. PAP=100000100001000; GAME=LOTTO.',
      'Click **Export Excel** for the chart as of the chosen date: codes are text, so leading zeros stay, and titles are complete.',
      'A control account needs a subledger type, such as supplier, agent or employee.',
    ],
  },

  '/cost-allocation': {
    purpose: 'Spread a shared cost, such as a pool of common expenses held at one office, over other offices, or over the offices of a sector, department, region or branch, by fixed shares, figures entered per run, account balances, statistics such as headcount or floor area, or several weighted criteria.',
    who: 'The Accountant prepares statistics, figures, rules, runs and reversals; the Chief Accountant approves them under **Approvals**. Nothing is approved by the person who prepared it.',
    tasks: [
      {
        title: 'Set up a statistic and its figures',
        steps: [
          'Open the **Statistics** tab and click **New statistic**: give the **Code**, **Name** (e.g. Headcount) and what it is **Measured in** (e.g. persons). Click **Submit for approval**.',
          'Once approved, click **Enter figures**, choose the **Month**, add each office and its figure, and click **Submit for approval**.',
          'For many offices at once, upload a file under **Imports** (type **Allocation statistics**: statistic, office, month, value); the upload is approved by someone else before the figures take effect.',
          'A figure applies from its month until a later month\'s figure is approved. Click **Figures** to see the figures in force on any date.',
        ],
      },
      {
        title: 'Create an allocation rule',
        steps: [
          'On the **Rules** tab, click **New rule** and enter the **Code**, **Name** and **Fund**.',
          'Under **Cost pool**, choose one or more **Pool accounts** (click **Add pool account**) and the **Office holding the pool**. Under **Allocate**, choose the whole balance, a fixed amount or a percentage of the pool.',
          'Under **Basis**, choose **Allocate by**: **Standard ratio**, **Variable figures**, **User-defined criterion (account)** (one account or a range), **Statistic**, or **Weighted criteria** (statistics and accounts with weights adding up to 100%).',
          'Add a target for each office to charge, or choose **Offices of a region** (or sector, department, division, area, branch) to charge every office under that unit. Pick the account; for a standard ratio enter each **Share (%)**, totalling 100%.',
          'To charge another fund, choose it in the target\'s **Fund** and name the **Due from other funds** and **Due to other funds** accounts: each fund then balances.',
          'Optionally give a **Step-down sequence** and choose **Prepare runs: Every month, for approval** with the **First month**. Click **Submit for approval**.',
        ],
      },
      {
        title: 'Run an allocation',
        steps: [
          'Open the **Allocation runs** tab and click **New allocation run**.',
          'Choose the **Rule** and the **From** and **To** dates; for variable figures, enter the figure of each target.',
          'Click **Preview** to see the pool accounts, and each office\'s basis, share and amount. Click **Submit for approval**. When approved, the journal is posted.',
        ],
      },
      {
        title: 'Run a step-down allocation',
        steps: [
          'Give the rules a **Step-down sequence** (1 runs first). A later step\'s pool includes what earlier steps charge to it.',
          'On the **Allocation runs** tab, click **Step-down run**, choose the period and click **Preview** to see every step.',
          'Click **Submit for approval**: each step becomes a run. Approve the earlier steps first; a later step cannot be approved while an earlier one that charges it still waits.',
        ],
      },
      {
        title: 'Reverse a posted run',
        steps: [
          'Click **View** on a posted run, then **Reverse**. Give the **Reversal date** and the **Reason**, and click **Submit reversal for approval**.',
          'When approved, the run\'s journal is reversed and the run shows **Reversed**: the period can then be allocated again.',
        ],
      },
      {
        title: 'See and export the allocation report',
        steps: [
          'Open the **Report** tab, set **From**, **To** and, if you like, the **Rule**.',
          'Each line shows the run, rule, office, account, fund, basis, share and amount. Click **Export CSV** or **Export Excel**.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Approvals:** statistics, figures, rules, runs and reversals wait here for the Chief Accountant.',
          '**Imports:** figures of statistics can be uploaded and are approved there before they take effect.',
          '**Journal entries:** an approved run posts a journal; an approved reversal posts its reversal.',
          '**Chart of accounts:** pool, target, criterion and inter-fund accounts must be valid accounts.',
          '**Organization structure:** offices, and the sectors, departments, regions and branches they fall under, come from the office structure as it stood at the end of the period.',
          '**Fiscal periods:** the journal posts only if the period of the run is open.',
          '**Ledgers:** criterion balances are read from posted journals.',
        ],
      },
    ],
    tips: [
      'A rule set to prepare runs monthly prepares each month\'s run after the month ends and sends it for approval; it never posts by itself. Variable-figure rules cannot be scheduled: base them on a statistic.',
      'With **Variable figures**, you enter the figures for each run, so the shares can change period to period.',
      'With a ratio or variable figures given to a region or other unit, choose the statistic its offices share it by.',
      'Shares are rounded to centavos; the difference goes to the largest share.',
      'Only approved rules appear when you start a run, and a rule allocates a period once unless its run is reversed.',
    ],
  },

  '/foreign-currency': {
    purpose: 'Keep exchange rates, see foreign-currency balances and revalue them at period end. The books stay in pesos while entries keep their foreign amount and rate.',
    who: 'The Chief Accountant enters rates, requests currency changes and prepares revaluations; someone else approves each under **Approvals**. Other accountants can read.',
    tasks: [
      {
        title: 'Enter an exchange rate',
        steps: [
          'On the **Exchange rates** tab, click **Enter rate**.',
          'Choose the **Currency** and the **Rate date**.',
          'Enter the pesos for one unit of that currency, and choose the **Rate type**: transaction (spot) rate, average rate or closing rate.',
          'Enter the **Source**, such as the reference rate PCSO adopts for the day. When approved sources are set, choose one of them; any other is refused.',
          'Click **Submit for approval**. A rate far from the previous approved rate of the same type is refused above the approved limit, or marked **Above tolerance** for the approver above the warning level.',
        ],
      },
      {
        title: 'Check rates and their status',
        steps: [
          'Use **Currency** at the top of the **Exchange rates** tab to filter the list.',
          'Read each rate\'s **Status** and who entered and decided it.',
          'A rate marked **Correction** replaces an approved rate for the same date.',
        ],
      },
      {
        title: 'Revalue balances at period end',
        steps: [
          'Open the **Balances and revaluation** tab.',
          'Set **As of** to the period-end date and optionally pick a **Fund**.',
          'Check the balances. If a warning says an approved closing rate is missing, enter and approve it first.',
          'Click **Prepare revaluation…**. The lines it would post, the unrealized gain and loss and, when the setting is on, the date it will be reversed are shown; nothing is saved yet.',
          'Click **Send for approval**. Someone other than you approves it under **Approvals**; only then is the journal posted, naming you and the approver.',
          'The run appears under **Revaluations** with its status, journal and reversal date. When the setting is on, the revaluation is reversed on the first day of the next period.',
        ],
      },
      {
        title: 'Upload the BSP reference rates',
        steps: [
          'Open **Imports** and choose **Exchange rates (BSP reference rates)**.',
          'Fill in the template: **rate_date**, **currency** (e.g. USD), **rate** (pesos for one unit) and, if not the BSP, the **source**.',
          'Enter the number of rows and the total of the rates as the control total, then click **Upload and validate**.',
          'An optional **rate_type** column takes CLOSING, AVERAGE or TRANSACTION (the default).',
          'Rows for an unknown currency, a future date, the peso, a source that is not an approved one, a rate already waiting for approval or one that moves more than the approved limit (20% when none is set) from the last approved rate are refused. A rate already approved for that date shows as a duplicate.',
          'Submit the upload. The Chief Accountant (not the uploader) approves it under **Approvals**; only then are the rates used. A row for a date that already has a different approved rate corrects it.',
        ],
      },
      {
        title: 'Foreign currency on vouchers, checks, bills and payments',
        steps: [
          'A voucher, bill or customer payment can be in a foreign currency: choose it in **Billed in** or **Received in** and type the amounts in that currency. The peso equivalent shows as you type.',
          'The approved rate on the document date is used. To use another rate (e.g. the bank\'s actual rate), type it in **Own rate** and give the reason; it is recorded in the audit trail.',
          'The payable or receivable keeps its foreign amount, so it is revalued at period end with the bank accounts in that currency.',
          'When it is paid or collected at a different rate, the difference is posted at once as a realized gain or loss to the accounts set in **Posting rules** under **Realized foreign exchange** (e.g. 40501010 and 50504010).',
        ],
      },
      {
        title: 'Add or switch off a currency',
        steps: [
          'Open the **Currencies** tab.',
          'Enter the three-letter **Code**, the **Name** and the **Decimal places**, then click **Request currency**.',
          'Click **Deactivate…** or **Activate…** on a currency and give the reason.',
          'Each request waits for someone else\'s approval under **Approvals**; the currency shows **Waiting for approval** until then. **Currency changes** lists every request and decision.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Approvals:** each exchange rate, and each year-end closing rate, is approved here before use.',
          '**Journal entries:** a journal line in a foreign currency keeps its foreign amount and uses the latest approved rate on or before its posting date.',
          '**Posting rules:** the unrealized gain and loss from revaluation go to the accounts set there for foreign-exchange revaluation.',
          '**Fiscal periods:** the revaluation journal posts into the period-end date you choose, which must be open.',
          '**Settings:** the approved rate sources, the rate type each use takes, the tolerance against the previous rate and the revaluation reversal are kept there, effective from a date; the **Settings in force** tab shows them.',
        ],
      },
      {
        title: 'Settings in force',
        intro: 'Each is an approved setting, changed by one person and approved by another, effective from a date.',
        items: [
          '**Allowed rate sources:** a rate entered or uploaded must name one of them; none set means any source.',
          '**Rate type per use:** documents and journals use the transaction or average rate; the period-end revaluation uses the closing rate (PAS 21). A use with no type takes the latest approved rate of any type.',
          '**Tolerance:** a change from the previous approved rate above the warning level is marked for the approver; above the refusal level the rate is refused.',
          '**Revaluation reversal:** when on, an approved revaluation is reversed on the first day of the next period.',
        ],
      },
    ],
    tips: [
      'A rate, a currency change and a revaluation take effect only after someone other than the person who entered it approves it.',
      'A journal line in a foreign currency uses the latest approved rate on or before its posting date.',
      'The peso is the functional currency and cannot be switched off.',
      'The gain and loss go to the accounts set in **Posting rules** for foreign-exchange revaluation.',
    ],
  },

  '/posting-rules': {
    purpose: 'Decide which account each kind of automatic transaction debits or credits, by fund and subtype, from a given date. Other modules use these rules when they post.',
    who: 'The Chief Accountant proposes rules; the Controller approves them under **Approvals**.',
    tasks: [
      {
        title: 'Add a posting rule',
        steps: [
          'Click **New rule**.',
          'In **Event and role**, pick the transaction and the account it uses. The list explains each one.',
          'Optionally limit it to a **Fund** or a **Subtype**; leave them empty to apply to any.',
          'Choose the **Account**, add a **Description** and set **Effective from**.',
          'Enter the **Reason / authority** and click **Submit for approval**.',
        ],
      },
      {
        title: 'Change a rule',
        steps: [
          'Click **Change** on an approved rule that has no end date.',
          'Choose the new **Account** and set **Effective from**.',
          'Enter the **Reason / authority** and click **Submit for approval**.',
          'Once approved, the current rule ends the day before the new one starts.',
        ],
      },
      {
        title: 'Find the rule behind a posting',
        steps: [
          'Use **Event** at the top to show only the rules for one kind of transaction.',
          'Read the **Fund**, **Subtype**, **Account**, **Effective** dates and **Status** of each rule.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Approvals:** each new rule or change waits here until someone other than the proposer decides.',
          '**Chart of accounts:** the account of a rule must be an active detail account on its effective date.',
          '**Journal entries:** every automatic journal takes its accounts from these rules.',
          '**Cash management, Checks, Accounts payable, Accounts receivable, Billing and e-invoices, Revenue allocation, Inventory and Property (PPE):** each looks up its accounts here when it posts. If no rule exists, the document is refused.',
          '**Foreign currency:** the revaluation gains and losses use the rules kept here.',
        ],
      },
    ],
    tips: [
      'If no rule exists for a transaction, the document that needs it is refused with a message naming the missing rule.',
      'The account must be an active detail account on the effective date.',
      'A new rule cannot start on or before the start of an approved rule for the same event, role, fund and subtype, so history is kept.',
      'Rules take effect only after someone other than the proposer approves them.',
    ],
  },

  '/periods': {
    purpose: 'Shows each fiscal year and its periods, and controls what may be posted in each period: open, soft-closed or hard-closed.',
    who: 'Anyone who can read periods can open it. The Chief Accountant manages periods; the Controller approves reopening and year-end closing under **Approvals**.',
    tasks: [
      {
        title: 'Create a fiscal year',
        steps: [
          'Click **New fiscal year**.',
          'Enter the **Year** and the **Reason**.',
          'Click **Create**. The year starts on 1 January and its periods start as Future.',
        ],
      },
      {
        title: 'Open and close a period',
        steps: [
          'Find the period in its fiscal year.',
          'Click the move you need on its row: **Open**, **Soft-close**, **Hard-close** or **Reopen**.',
          'For a soft or hard close the **closing checklist** opens: journals still pending, accruals due for reversal, refused postings, source documents without a journal, subledgers against the ledger, bank reconciliations, depreciation, foreign-currency revaluation and cost allocation runs. Each shows **Met**, **Not met** or **Not applicable** (a period that has not ended).',
          'An item **Not met** stops the close. Someone allowed to override the checklist (Chief Accountant, Controller) may type why under **Close anyway because…**; the override is kept and shown in the history. Journals still pending can never be overridden at a hard close.',
          'Enter the reason and confirm with the same button.',
          'A period moves one step at a time, so an open period must be soft-closed before it can be hard-closed.',
        ],
      },
      {
        title: 'Reopen a hard-closed period',
        steps: [
          'Click **Request reopening** on the period.',
          'Enter the reason and confirm.',
          'The period shows "Reopening requested" until the Controller decides under **Approvals**.',
        ],
      },
      {
        title: 'Close the fiscal year',
        steps: [
          'Hard-close every monthly period and make sure an adjustment period is open.',
          'Click **Year-end closing…** beside the year.',
          'Enter the reason and click **Submit for approval**.',
          'When approved, income and expense balances are closed into equity and the year shows **Closing entries posted; awaiting hard close**. Check it under **Ledgers**, in the **Post-closing trial balance** tab.',
          'Until every adjustment period is hard-closed, late and COA audit adjustments (manual journals marked as adjustments) still post to the first adjustment period that is not hard-closed; a supplementary closing entry follows each one automatically, so the balances carried into the next year stay right.',
        ],
      },
      {
        title: 'Close one module for a month (soft close by module)',
        steps: [
          'On an open month click **Modules…**.',
          'Pick the **Module to close** (e.g. Accounts payable), enter the reason and click **Close module**. Its documents can no longer post to that month; general-ledger adjustments still can.',
          'To let it post again, enter a reason and click **Reopen** beside the module.',
        ],
      },
      {
        title: 'Name an adjustment period, or add one',
        steps: [
          'Adjustment periods 13, 14 and 15 come with a purpose: year-end adjustments, COA audit adjustments after the Annual Audit Report, and closing entries. Click **Purpose…** to change it.',
          'Only adjusting, audit-adjustment and closing entries post to an adjustment period; a module\'s ordinary documents post to their month.',
          'To have more adjustment periods, have a larger number approved in the setting on adjustment periods (System settings), then click **Add adjustment periods…** beside the year.',
        ],
      },
      {
        title: 'See the year before and after adjustments',
        steps: [
          'Open the **Year-end worksheet** tab and choose the **Fiscal year** and **Fund**.',
          'Each account shows the balance **Before adjustments** (the twelve months), each adjustment period\'s entries, **After adjustments**, the **Closing entries** and **After closing** (what the next year opens with). **Export CSV** saves it.',
          'The financial statements of the year leave its closing entries out: choose the last month for the figures before adjustments, or an adjustment period for the figures after them.',
        ],
      },
      {
        title: 'Review the close and reopen history',
        steps: [
          'Open the **Close and reopen history** tab and choose the year: every open, close and reopening, module close, checklist override, reopening request and decision, year-end closing, and every posting moved out of a closed month, with who, when and why. **Export CSV** saves it.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Journal entries:** a journal posts only into an open period; a soft close stops other modules\' postings and a hard close stops all posting.',
          '**Approvals:** reopening a hard-closed period and year-end closing wait here for the Controller.',
          '**Ledgers:** reports are by period, and the post-closing trial balance appears after year-end closing.',
          '**Financial statements and Budget:** they use the fiscal year and its periods.',
          '**Recurring journals:** drafts it creates can be posted only into an open period.',
          '**Every module that posts:** a document dated in a month that no longer takes it is refused, or, if PCSO approves the setting on postings dated in a closed period, posted on the first day of the first open month with the document date kept and the move recorded.',
          '**Several open periods:** the new month, or the new year, can be open while the previous one is still being closed.',
        ],
      },
    ],
    tips: [
      '**Year-end adjustments** lists the petty cash vouchers not yet replenished (to expense) and the checks not yet released (to restore to cash) as of the year-end, for the journal entries the GAM requires.',
      'Soft close stops postings from other modules. Hard close stops all posting.',
      'A period cannot be hard-closed while journals dated in it are still draft or awaiting approval; post, disapprove or cancel them first.',
      'The hard-close warning is real: nobody can post to that period afterwards unless a reopening request is approved.',
      'A closed fiscal year accepts no more postings.',
    ],
  },
}
