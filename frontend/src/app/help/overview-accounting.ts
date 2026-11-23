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
        title: 'Return or reject a document',
        steps: [
          'In **Waiting for me**, click **Return** if the preparer can fix it, or **Reject** if it must not go ahead.',
          'Enter the **Reason (required)**. The submitter sees it.',
          'Confirm with **Return** or **Reject**.',
          'A returned document goes back to its preparer to correct and submit again. A rejected one ends there.',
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
          'On each line, choose the **Account** (type a code or part of the title), the **Fund** and the **Org unit**. Add **Particulars** and, for a control account, the **Subledger ref**.',
          'Enter the amount in **Debit** or **Credit**, one side only. Click **Add line** for more lines.',
          'Check that the tag beside the totals says **Balanced**, then click **Save draft**.',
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
          'Click **Copy** to start a new draft from any journal, for example to replace a rejected or reversed one.',
          'Click **Cancel journal** to withdraw your own draft or pending journal, and give the reason.',
          'Click **Print JEV** to print the Journal Entry Voucher once the journal has left draft.',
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
      'A journal that corrects a prior-period error, or that the COA auditor asked for, is tagged in its details (**Tag as prior-period correction or COA adjustment**), with the year it restates or the audit observation memorandum.',
      'Attach the documents supporting a journal under **Supporting documents** in the journal\'s detail; they cannot be removed afterwards.',
      'Petty cash posts nothing on its own: the fund is set up and replenished through disbursement vouchers, which post as vouchers.',
      'A journal has no number until it is posted; until then the list shows "(unposted)".',
      'Debits must equal credits, and each fund must balance on its own.',
      'Only the preparer can edit, submit or cancel a journal, and the preparer cannot approve it.',
      'Posted journals are never edited. Reverse them, then copy to re-enter.',
      'Journals posted by other modules cannot be reversed here; cancel the source document in its own module.',
      'When foreign currencies are in use, a **Currency** column appears and the peso equivalent and rate are shown under the amount.',
      'The preparer is notified through the bell if the journal is approved, returned or rejected.',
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
          'Fill in each line with the account, **Fund**, **Org unit**, and **Debit** or **Credit**. Click **Add line** as needed.',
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
        title: 'Run a trial balance',
        steps: [
          'Open the **Trial balance** tab.',
          'Choose the **Period**. Optionally narrow by **Fund** and **Org unit**.',
          'Tick **Include offices below (cost centre)** to include the offices under the one you chose.',
          'Read the banner for whether the debits and credits agree. Click **Export CSV** to download it.',
        ],
      },
      {
        title: 'Look at an account\'s general ledger',
        steps: [
          'Open the **General ledger** tab.',
          'Choose the **Account**, the **From** and **To** dates, and optionally the **Fund** and **Org unit**.',
          'Click **Show**.',
          'Click a journal number in the list to open that journal.',
        ],
      },
      {
        title: 'Review the General Journal or a subsidiary ledger',
        steps: [
          'For the General Journal, open the **General journal** tab, set **From** and **To** (and optionally **Type** and **Source module**), and click **Show**. Click **Print** to print it.',
          'For a subsidiary ledger, open **Subsidiary ledgers**, choose the **Subledger** (and optionally a **Control account (optional)**), set the dates and click **Show**.',
          'Select a line to see the detail behind it.',
        ],
      },
      {
        title: 'Compare periods and check the year-end',
        steps: [
          'Open **Account trend** to see balances or movements over a **Fiscal year**; choose **Show** to switch between **Cumulative balance** and **Movement in the period**.',
          'Open **Variance**, choose the dates and what to **Compare with**, optionally set **Flag changes of at least ₱** and **and at least %**, then click **Show**. Tick **Flagged only** to see just the big changes.',
          'Open **Post-closing trial balance**, choose the **Closed fiscal year**, and check it balances after year-end closing.',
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
      '**Subsidiary ledgers vs GL** compares what each module holds (agents\' receivables, cash advances, payables, the property register, petty cash, stock) with the ledger, and shows postings to control accounts that name no subledger.',
      'An **Abnormal** mark on the trial balance shows an account whose closing balance is on the side opposite its normal balance (e.g. a credit balance in a cash account).',
      'Only posted journals appear. Drafts and pending journals are not in these reports.',
      'The general ledger shows at most the first 20,000 lines and the General Journal the first 2,000 journals; narrow the dates if you see the warning.',
      'The **Post-closing trial balance** has nothing to show until a fiscal year has been closed.',
      'Books of accounts for BIR can be printed from the **General journal** tab.',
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
      'History is kept and never rewritten: a change applies from its effective date forward.',
      'A control account needs a subledger type, such as supplier, agent or employee.',
    ],
  },

  '/cost-allocation': {
    purpose: 'Spread a shared cost, such as a pool of common expenses held at one office, over other offices and accounts by a fixed rule.',
    who: 'The Chief Accountant prepares rules and runs; the Controller approves them under **Approvals**. Rules and runs are never approved by their preparer.',
    tasks: [
      {
        title: 'Create an allocation rule',
        steps: [
          'On the **Rules** tab, click **New rule**.',
          'Enter the **Code**, **Name** and **Fund**.',
          'Under **Cost pool**, choose the **Pool account** and the **Office holding the pool**.',
          'Under **Basis**, choose **Allocate by**: **Standard ratio**, **Variable figures** or **User-defined criterion**.',
          'Click **Add target** for each office to charge, and pick the account it is charged to. For a standard ratio, enter each **Share (%)**; they must total 100%.',
          'Click **Submit for approval**.',
        ],
      },
      {
        title: 'Look at or replace a rule',
        steps: [
          'Click **View** on a rule to see its pool, basis and targets.',
          'To change an approved rule, click **Replace**, adjust it and click **Submit for approval**.',
          'Once the replacement is approved, the old rule is marked as superseded.',
        ],
      },
      {
        title: 'Run an allocation',
        steps: [
          'Open the **Allocation runs** tab and click **New allocation run**.',
          'Choose the **Rule** and the **From** and **To** dates.',
          'For variable figures, enter the figure for each office, such as headcount.',
          'Click **Preview** to see how much each office would be charged.',
          'Click **Submit for approval**. When approved, the journal is posted.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Approvals:** rules, replacement rules and runs wait here for the Controller.',
          '**Journal entries:** an approved run posts a journal that appears there with a link back to the run.',
          '**Chart of accounts:** the pool account and the account each office is charged must be valid accounts.',
          '**Organization structure:** the offices holding the pool and receiving shares come from the office structure.',
          '**Fiscal periods:** the journal posts only if the period of the run is open.',
          '**Ledgers:** the criterion balances used for a user-defined share are read from posted journals.',
        ],
      },
    ],
    tips: [
      'With **Variable figures**, you enter the figures for each run, so the shares can change period to period.',
      'With **User-defined criterion**, each office\'s share is its own balance of a criterion account, for example its salaries, over the period of the run.',
      'Only approved rules appear when you start a run.',
      'A run\'s journal number appears in the **Journal** column once it has posted.',
    ],
  },

  '/foreign-currency': {
    purpose: 'Keep exchange rates, see foreign-currency balances and revalue them at period end. The books stay in pesos while entries keep their foreign amount and rate.',
    who: 'The Chief Accountant enters rates and revalues balances; someone else approves rates under **Approvals**. Other accountants can read.',
    tasks: [
      {
        title: 'Enter an exchange rate',
        steps: [
          'On the **Exchange rates** tab, click **Enter rate**.',
          'Choose the **Currency** and the **Rate date**.',
          'Enter the pesos for one unit of that currency.',
          'Enter the **Source**, such as the reference rate PCSO adopts for the day.',
          'Click **Submit for approval**.',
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
          'Click **Post revaluation**, read the unrealized gain and loss shown, and click **Post**.',
          'The posted journal appears under **Revaluations posted**.',
        ],
      },
      {
        title: 'Add or switch off a currency',
        steps: [
          'Open the **Currencies** tab.',
          'Enter the three-letter **Code**, the **Name** and the **Decimal places**, then click **Add currency**.',
          'Click **Deactivate** or **Activate** on a currency to change whether it can be used.',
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
        ],
      },
    ],
    tips: [
      'A rate is used only after someone other than the person who entered it approves it.',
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
          'When approved, income and expense balances are closed into equity and the year shows "closed". Check it under **Ledgers**, in the **Post-closing trial balance** tab.',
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
        ],
      },
    ],
    tips: [
      '**Year-end adjustments** lists the petty cash vouchers not yet replenished (to expense) and the checks not yet released (to restore to cash) as of the year-end, for the journal entries the GAM requires.',
      'Soft close stops postings from other modules. Hard close stops all posting.',
      'A period cannot be hard-closed while journals dated in it are still draft or awaiting approval; post, reject or cancel them first.',
      'The hard-close warning is real: nobody can post to that period afterwards unless a reopening request is approved.',
      'A closed fiscal year accepts no more postings.',
    ],
  },
}
