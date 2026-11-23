import type { PageHelp } from './types'

export const ADMINISTRATION_HELP: Record<string, PageHelp> = {
  '/organization': {
    purpose:
      'Shows PCSO\'s organization structure (offices, branches and other units) as a tree, and lets administrators add units or change them. Every change takes effect from a date you choose and never rewrites history, so reports can use the structure as it was on any date.',
    who: 'System administrators who maintain the structure. Others with access can view the tree and each unit\'s history.',
    tasks: [
      {
        title: 'View the structure as of a date',
        steps: [
          'Open **Organization structure**.',
          'Pick a date in **Structure as of**. It starts on today\'s date.',
          'Read the tree: child units are indented under their parent, with **Code**, **Name**, **Type** and **In this version since**.',
        ],
      },
      {
        title: 'Add a new org unit',
        steps: [
          'Click **New unit**.',
          'Enter the **Code**. It is the permanent identifier (for example a branch code) and cannot be changed later.',
          'Enter the **Name** and choose the **Type**.',
          'Choose the **Parent**, or leave it as **(top level)**.',
          'Set **Effective from** and write the **Reason / authority (required)**.',
          'Click **Save**.',
        ],
      },
      {
        title: 'Rename or move a unit',
        steps: [
          'Find the unit and click **Change** on its row.',
          'Update the **Name**, **Type** or **Parent**. To move a unit to the top, choose **(top level)**.',
          'Set **Effective from** to the date the change starts.',
          'Write the **Reason / authority (required)** and click **Save**.',
        ],
      },
      {
        title: 'See how a unit changed over time',
        steps: [
          'Click **History** on the unit\'s row.',
          'Read each version\'s **From** and **To** dates, **Name**, **Parent** and **Reason**.',
          'Click **Close** when done.',
        ],
      },
    ],
    tips: [
      'New funds are requested under **Funds** with their authority and take effect once another person approves them under Approvals.',
      'The unit code is permanent, so check it before you save a new unit.',
      'A reason is required for every change. Cite the order or memo that authorizes it.',
      'If you cannot see **New unit** or **Change**, your role only allows viewing the structure.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Users and access:** an access request can be limited to an org unit and the units below it, and that limit follows this structure.',
          '**Document numbering:** a number series kept separately per office issues its numbers by the unit the document belongs to.',
          '**Journal entries:** entries, like documents in Accounts payable, Cash management, Procurement, Inventory and Property (PPE), carry the org unit they belong to, taken from this structure.',
          '**Budget:** budget lines and checks are kept per org unit.',
          '**Imports:** a list of org units can be loaded from a file; it goes through the usual upload and approval.',
          '**Audit log:** every new unit and every change is recorded with its reason.',
        ],
      },
    ],
  },

  '/access': {
    purpose:
      'Manages who can use the system and what they can do. Access is given per role, optionally limited to an org unit or a fund, and becomes active only after someone other than the requester and the person receiving access approves it.',
    who: 'System administrators and those who request or review access. The tabs you see depend on your role.',
    tasks: [
      {
        title: 'Request a role for a user',
        steps: [
          'Open the **Request access** tab.',
          'Choose the **User** and the **Role**. The role\'s description appears under the field.',
          'Optionally narrow the access with **Limit to org unit** or **Limit to fund**. If you pick an org unit, you can tick **Include units below the selected org unit**.',
          'Set **Valid from** and, if the access is temporary, **Valid to (optional)**.',
          'Write the **Business reason (required)** and click **Submit for approval**.',
        ],
      },
      {
        title: 'Follow requests waiting for approval',
        steps: [
          'Open the **Pending approvals** tab.',
          'Check each request\'s **User**, **Role**, **Scope**, **Period** and **Reason**.',
          'To approve or reject, go to **Approvals**. This tab only lists the requests.',
        ],
      },
      {
        title: 'Add a user ahead of their first sign-in',
        steps: [
          'Open the **Users** tab and click **Add user**.',
          'Enter the **Entra ID object ID** from the user\'s Entra ID profile and their **Display name**.',
          'Optionally fill in **Sign-in name (UPN)** and **Email**.',
          'Click **Add**, then request a role for them. They have no access until a role is approved.',
        ],
      },
      {
        title: 'Disable, enable or change a user',
        steps: [
          'On the **Users** tab, find the person.',
          'Click **Disable** to stop their access. Their sessions end at once and their records are kept. Click **Enable** to restore a disabled user.',
          'Enter the reason when asked and confirm.',
          'Click **Mobile** to set or remove the number used for SMS notifications. A reason is required.',
        ],
      },
      {
        title: 'Review or revoke a user\'s roles',
        steps: [
          'On the **Users** tab, click **Roles** on the person\'s row.',
          'Read each role\'s **Scope**, **Period** and **Status**.',
          'To end an active role, click **Revoke**, give the reason and confirm. The access ends at once and the history stays on record.',
        ],
      },
      {
        title: 'Register another system and issue it a key',
        steps: [
          'Open the **System clients** tab and click **Register a system client**.',
          'Enter the **Name** (for example the payroll interface) and click **Register**.',
          'Click **Issue a key** on the client. Enter a **Key name** and an **Expires on** date, then click **Issue**.',
          'Copy the key from the dialog and pass it securely to the system\'s administrator. Click **Done**.',
          'Give the client its roles through **Request access**, like a person.',
        ],
      },
    ],
    tips: [
      'Nobody can approve a request they made or access for themselves, and conflicting role pairs are refused.',
      'A new key is shown only once. If it is lost, issue a new key and revoke the old one.',
      'To replace a key, issue the new one, switch the other system over, then click **Revoke** on the old key.',
      'Mobile numbers are personal data. They are used only for SMS notifications and are shown masked.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Roles given here decide what each person can see and do in every other module.',
        items: [
          '**Approvals:** each access request waits for a person other than the requester and the user to approve it. This page only lists the requests.',
          '**Organization structure:** a role can be limited to an org unit, with or without the units below it.',
          '**Audit log:** every request, approval, revocation, disabling and key issue is recorded.',
          '**Integrations:** other systems that connect to the FAS sign in with a key issued here and act with the roles given to them.',
          '**My alerts:** approvers of access requests are told in their bell when a request is waiting.',
        ],
      },
    ],
  },

  '/configuration': {
    purpose:
      'Holds PCSO\'s rules (rates, thresholds, formats and the BIR details printed on documents) as settings with effective dates. Each change is proposed by one person and approved by another, and every value stays in the setting\'s history.',
    who: 'Administrators and finance managers who propose values, and defined approvers who decide them under Approvals. Anyone with access can read the settings.',
    tasks: [
      {
        title: 'Propose a new value for a setting',
        steps: [
          'Find the setting in the **Settings** table and click **Propose value** on its row.',
          'If the setting applies per fund or org unit, fill in the **Fund code** or **Org unit ID**.',
          'Enter the **Value**, in the type shown at the top of the dialog.',
          'Set **Effective from**.',
          'Enter the **Reason and authority (e.g. Board Resolution no.)** and click **Submit for approval**.',
          'A different person decides it under **Approvals**.',
        ],
      },
      {
        title: 'Set the BIR details printed on books, reports and invoices',
        steps: [
          'In the **Settings** table, find the settings whose key begins with **bir.**: the taxpayer name, address, TIN line, Acknowledgment Certificate number and date, and invoice series.',
          'Click **Propose value** on each one and enter PCSO\'s registered value exactly as on the BIR documents (the taxpayer name as on BIR Form 2303).',
          'Cite the BIR document in **Reason and authority** and click **Submit for approval**.',
          'Once approved, the values appear on printed books, reports and invoices from the effective date.',
        ],
      },
      {
        title: 'See what is waiting and what changed',
        steps: [
          'Look under **Waiting for approval** for proposals not yet decided, with the **Value**, **Effective from** and **Reason**.',
          'Click **History** on a setting to see every version with its **Status**, dates and reasons.',
          'Click **Close** when done.',
        ],
      },
      {
        title: 'Define a new setting',
        steps: [
          'Click **Define setting**.',
          'Enter the **Key** as a dotted lower-case name, and **What it controls**.',
          'Choose the **Value type** and what it **Applies per** (global, per org unit or per fund).',
          'Click **Define**, then propose its first value.',
        ],
      },
    ],
    tips: [
      'Approvals happen under **Approvals**, never on this page. The proposer cannot approve their own proposal.',
      'A value applies from its **Effective from** date, so you can enter a change ahead of time.',
      'No PCSO values are pre-loaded. If the list is empty, settings must be defined and approved first.',
      'Document number formats are settings too. They are set here for each series created under **Document numbering**.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Most modules read their rates, thresholds and rules from the settings kept here, from the date each value takes effect.',
        items: [
          '**Approvals:** every proposed value waits for a second person to approve it.',
          '**Accounts payable:** takes the input VAT rate, withholding taxes, matching tolerances and late delivery penalty from here.',
          '**Accounts receivable:** takes the penalty rules, write-off limit and remittance allocation from here.',
          '**Billing and e-invoices:** takes the tax rates, late payment penalty and the BIR details printed on invoices from here.',
          '**Budget:** takes the budget control mode and expense classes from here.',
          '**Property (PPE):** takes the capitalization threshold, depreciation policy and disposal modes from here.',
          '**Revenue allocation:** takes the allocation rules and the prize claim period from here.',
          '**Document numbering:** each number series gets its format from a setting approved here.',
          '**Integrations:** which events are sent to other systems is also a setting.',
        ],
      },
    ],
  },

  '/validation-rules': {
    purpose:
      'Lets PCSO add its own checks to records (for example "this field is required" or "the amount is at most...") without changing the system. A change of rules is proposed by one person, approved by another, and applies from its effective date.',
    who: 'Administrators who propose rules. Others with access can read them.',
    tasks: [
      {
        title: 'See the rules for a kind of record',
        steps: [
          'Open **Validation rules**.',
          'In the table, click the kind of record. The table shows when its rules are applied and how many are in force.',
          'Read the **Rules in force** below: each has a **Rule**, a **Check** and the **Message shown**.',
        ],
      },
      {
        title: 'Change the rules for a kind of record',
        steps: [
          'Select the record kind and click **Change rules**.',
          'To add a check, click **Add a rule**. Give it a **Rule name**, choose the **Field** and the **Check**, then fill in the value the check needs.',
          'To apply a rule only in some cases, use **Only when** and **Condition**. Leave **Only when** on **Always** to apply it every time.',
          'Optionally write your own **Message (optional)**. Click the cross on a rule to remove it.',
          'Set **Effective from** and fill in **Reason and authority**.',
          'Click **Submit for approval**.',
        ],
      },
      {
        title: 'Test the rules before submitting',
        steps: [
          'In the editor, find **Try the rules**.',
          'Type sample values. Nothing is saved, and dates go as YYYY-MM-DD.',
          'Click **Try** to see which rules the sample would break.',
          'Adjust the rules until the result is what you expect.',
        ],
      },
      {
        title: 'Review past changes',
        steps: [
          'Scroll to **History** under the rules.',
          'Check each version\'s status, the dates it was in force, who proposed it and who decided it.',
          'Click **Show** on a version to see its rules, and **Hide** to close it.',
        ],
      },
    ],
    tips: [
      'The list you submit replaces the whole set of rules from the effective date, not just the rows you changed.',
      'A blank value passes every check except "is required".',
      'While a change is **Change waiting for approval**, **Change rules** is unavailable. Approve or reject it under **Approvals** first.',
      'Without rules, nothing is checked beyond the system\'s own rules.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'These are PCSO\'s own checks, added on top of the system\'s built-in ones.',
        items: [
          '**Journal entries:** manual journal entries are checked against the rules when the journal is submitted.',
          '**Accounts payable:** disbursement vouchers are checked against the rules.',
          '**Suppliers:** supplier records are checked against the rules.',
          '**Approvals:** a change of rules waits for a second person to approve it.',
          '**Audit log:** every proposed change and decision is recorded.',
        ],
      },
    ],
  },

  '/document-templates': {
    purpose:
      'Controls the forms, letters and slips the system prints. Each is a template in PCSO\'s format (COA-prescribed forms where they apply). Every version stays on record, and a new version needs a second person\'s approval.',
    who: 'Administrators who prepare templates. Others with access can view versions and previews.',
    tasks: [
      {
        title: 'See which template is in use',
        steps: [
          'Open **Document templates**.',
          'Find the document. **Printed from** says where it is printed, and **Template in use** shows its version, or **None yet**.',
          'A **New version waiting** tag means a change is awaiting approval.',
        ],
      },
      {
        title: 'Propose a new version of a template',
        steps: [
          'Click **Versions** on the document, then **New version**.',
          'Edit the **Name** and the **Template (HTML)**. The fields available for this document are listed above the version table.',
          'Click **Preview** to check the layout against sample data.',
          'Enter **What changed, and on whose authority**, such as the COA circular or PCSO memo that prescribes the format.',
          'Click **Submit for approval**. Another person decides it under **Approvals**.',
        ],
      },
      {
        title: 'Preview an existing version',
        steps: [
          'Click **Versions** on the document.',
          'Click **Preview** on the version\'s row.',
          'Check the layout. It is filled with synthetic sample data, not a real document.',
        ],
      },
    ],
    tips: [
      'A version can carry an **Excel layout**: PCSO\'s own workbook of the report with {{field}} where values go and {{rows.field}} on the table\'s one row. Attach it with **Attach workbook (.xlsx)** when proposing the version; once approved, the report\'s print dialog offers **Save as Excel**, which fills a copy of that workbook. **Download** in the version list gets a version\'s layout back.',
      '**New version** is hidden while another version is waiting for approval.',
      'In the template, {{field}} shows a value, {{#lines}}…{{/lines}} repeats for each line, and {{^x}}…{{/x}} shows when a value is empty. Scripts are not allowed.',
      'A version moves through **Waiting for approval**, **In use**, **Superseded** or **Rejected**. Old versions are never deleted.',
      'The BIR header and Acknowledgment Certificate details printed on invoices come from the **bir.** settings under **Configuration**.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Every printed form takes its layout from the template in use here.',
        items: [
          '**Journal entries:** the journal entry voucher is printed from a template, and so are the general journal and general ledger books.',
          '**Accounts payable:** the disbursement voucher, the supplier confirmation, the transmittal slip and the BIR certificates of tax withheld are printed from templates.',
          '**Billing and e-invoices:** printed invoices and adjustment notes use templates.',
          '**Procurement:** the purchase order summary is printed from a template.',
          '**Inventory:** the inspection and acceptance report, requisition and issue slip and stock reports use templates.',
          '**Property (PPE):** the property acknowledgment receipt, inventory custodian slip, property card and the registers use templates.',
          '**Suppliers:** the supplier master list uses a template.',
          '**Approvals:** each new version waits for a second person to approve it.',
          '**Configuration:** the BIR header and Acknowledgment Certificate details printed on invoices come from the bir. settings.',
        ],
      },
    ],
  },

  '/numbering': {
    purpose:
      'Lists the official number series for documents (such as vouchers and invoices). Numbers are never reused, and voided numbers stay on record. Formats are approved as settings under Configuration.',
    who: 'Administrators who set up series. Auditors and finance staff can check for gaps.',
    tasks: [
      {
        title: 'Create a new number series',
        steps: [
          'Click **New series**.',
          'Enter the **Code** (for example DV for disbursement vouchers), the **Name** and the **Document type**.',
          'If numbers should be kept separately (for example per fund), fill in **Kept separately per (comma-separated)**. Leave it empty for a single series.',
          'Choose **Restart numbering**: **Every calendar year** or **Never**.',
          'Click **Create**.',
        ],
      },
      {
        title: 'Get a series ready for use',
        steps: [
          'Find the new series. It shows **Not approved yet** under **Approved format**.',
          'Open **Configuration** and propose the format setting for that series.',
          'Have a second person approve it under **Approvals**.',
          'Return here and check that **Approved format** now shows the format.',
        ],
      },
      {
        title: 'Check a series for missing numbers',
        steps: [
          'Click **Continuity** on the series.',
          'If the series is kept per fund or year, type the **Scope key**, for example FUND=CHARITY;YYYY=2027. Leave it empty for a series without scope.',
          'Read the summary: how many numbers were issued and voided, and whether any are missing.',
          'Check the table for each number\'s status, date and void reason. Click **Close** when done.',
        ],
      },
    ],
    tips: [
      'A series cannot be used until its format is approved.',
      'The **Kept per** and **Resets** columns show how each series is split and when it restarts.',
      'Voided numbers stay on record with their reason, so a gap is flagged as missing only when a number is truly unaccounted for.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Each official document takes its number from a series set up here.',
        items: [
          '**Accounts payable:** payment requests and disbursement vouchers.',
          '**Journal entries:** journal entry vouchers.',
          '**Cash management:** order of payment, official receipts, deposit slips and petty cash vouchers.',
          '**Procurement:** purchase requests and purchase orders.',
          '**Inventory:** inspection and acceptance reports, requisition and issue slips, stock transfers, adjustments, purchase returns and physical counts.',
          '**Property (PPE):** property numbers, acknowledgment receipts, custodian slips, transfers, disposals and counts.',
          '**Billing and e-invoices:** bills, invoices, receipts, and credit and debit notes.',
          '**Accounts receivable:** cash advances to employees and collection letters.',
          '**Configuration:** each series gets its number format from a setting approved there.',
        ],
      },
    ],
  },

  '/imports': {
    purpose:
      'Loads many records at once from an Excel or CSV file. You upload from the template, review the validation, and submit for approval. Nothing is saved until someone else approves; then every row is saved together, or none.',
    who: 'Staff who upload data, and administrators or reviewers who check upload history. Approval is done by a different person under Approvals.',
    tasks: [
      {
        title: 'Upload a file',
        steps: [
          'Choose what you are loading in **What are you uploading?**.',
          'Click **Excel template** or **CSV template**, fill it in and save it. The required columns are marked with * in the list shown.',
          'Click **Choose .xlsx or .csv** and select your file.',
          'Enter **Number of rows (control)**. If a total column is shown, also enter the control total.',
          'Click **Upload and validate**.',
        ],
      },
      {
        title: 'Review the validation result',
        steps: [
          'After uploading, the file opens in a window with the counts: rows, valid, invalid and duplicate.',
          'Use the tabs **All rows**, **Invalid**, **Duplicates** and **Valid** to look at each group.',
          'Read the **Problems** column to see what is wrong with a row.',
          'Check that the control total matches the one you declared.',
        ],
      },
      {
        title: 'Fix errors and upload again',
        steps: [
          'If the upload shows errors, click **Download the error report**.',
          'Correct the rows in your own file.',
          'Upload the corrected file. Uploads with errors cannot be submitted.',
          'Click **Discard** on the old upload if you no longer need it, and give the reason.',
        ],
      },
      {
        title: 'Submit a clean upload for approval',
        steps: [
          'Open the upload from **Upload history** with **Open**.',
          'When there are no errors, click **Submit for approval**.',
          'A different person approves or rejects it under **Approvals**.',
          'Come back to the history to see the status, who decided, and the number of rows committed.',
        ],
      },
    ],
    tips: [
      'Use **Everyone\'s uploads** in the upload history to see other people\'s files, if your role allows it.',
      'You cannot approve your own upload.',
      'The window shows only the first 500 rows. The error report has all of them.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Several modules let you load their records from a file. Each load goes through the same upload, validation and approval.',
        items: [
          '**Chart of accounts:** a list of accounts.',
          '**Journal entries:** a batch of journal entries.',
          '**Budget:** budget lines.',
          '**Procurement:** annual procurement plan items.',
          '**Suppliers:** the supplier list.',
          '**Accounts receivable:** the agent master list and remittances.',
          '**Revenue allocation:** sales, prizes and prize claims.',
          '**Bank reconciliation:** bank statements.',
          '**Organization structure:** org units.',
          '**Approvals:** a clean upload waits for a second person to approve it before anything is saved.',
        ],
      },
    ],
  },

  '/workflow': {
    purpose:
      'Defines who approves each kind of document, in how many levels, above which amounts and within what time. A change takes effect only after a second person approves it. Approvals already running keep the routing they started with.',
    who: 'Administrators who propose routing, and designated approvers who decide proposed versions. Others with access can read the routing.',
    tasks: [
      {
        title: 'See how a document is routed',
        steps: [
          'Open **Approval workflows**.',
          'Click a document type to expand it. The summary shows the version in force and the number of levels.',
          'Read each level: its **Name**, **Approver permission**, **From amount**, **Fund only**, **SLA** and **Escalates to**.',
        ],
      },
      {
        title: 'Propose a new routing',
        steps: [
          'Expand the document type and click **Propose a new version**.',
          'For each level, fill in **Level name** and **Approver permission**. Optionally set **From amount (optional)**, **Fund only**, **SLA hours** and **Escalation permission**.',
          'Click **Add level** for more levels, or the × to remove one.',
          'Set **Effective from** and write the **Reason and authority (required)**.',
          'Click **Submit for approval**.',
        ],
      },
      {
        title: 'Approve or reject a proposed routing',
        steps: [
          'Expand the document type and find the version marked **PENDING APPROVAL**.',
          'Click **Approve** or **Reject**.',
          'Give the reason (required when rejecting) and confirm.',
          'A proposal cannot be approved by the person who made it.',
        ],
      },
    ],
    tips: [
      'A **Change pending** tag on a document means a proposal is waiting for a decision.',
      'Amount limits, time limits and levels are PCSO policy. Enter them as approved; nothing is pre-filled.',
      'Individual documents are approved under **Approvals**. This page only sets the rules for routing them.',
      'To let someone act for an approver while away, use **Delegations**.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'This page sets the routing; the documents themselves are approved under Approvals.',
        items: [
          '**Approvals:** every approval task follows the levels, amount limits and time limits set here.',
          '**Accounting, Accounts payable, Accounts receivable, Billing and e-invoices, Budget, Cash management, Procurement, Inventory and Property (PPE):** the documents that need approval in these modules are routed by the settings here.',
          '**My alerts:** each approver is told in their bell when a task is waiting, and again when it is overdue and escalated.',
          '**Delegations:** an approver can lend their authority to someone else for a period.',
          '**Integrations:** the end of an approval can be sent to another system, if PCSO has chosen that.',
          '**Audit log:** every proposed and approved change of routing is recorded.',
        ],
      },
    ],
  },

  '/delegations': {
    purpose:
      'Lets an approver lend their approval authority to someone else for a period, for example during leave. The delegate acts in the approver\'s name, both names are recorded, and neither can approve a document that either of them submitted.',
    who: 'Approvers who go on leave, and administrators who manage delegations for others.',
    tasks: [
      {
        title: 'Delegate your approvals',
        steps: [
          'Choose the **Delegate**.',
          'In **For**, pick one document type or leave **All document types**.',
          'Set **From** and **Until**. The end date is required.',
          'Write the **Reason (required)**, for example leave.',
          'Click **Delegate**.',
        ],
      },
      {
        title: 'Check current and past delegations',
        steps: [
          'Look at the **Delegations** table.',
          'Read **From**, **To**, **For**, **Period**, **Reason** and **Status**.',
          'Active delegations show **Active**; ended ones show **Revoked**.',
        ],
      },
      {
        title: 'End a delegation early',
        steps: [
          'Find the active delegation in the table.',
          'Click **Revoke**.',
          'Enter the reason and confirm.',
          'The delegate loses the authority at once.',
        ],
      },
    ],
    tips: [
      'You can revoke your own delegations. Administrators can revoke anyone\'s.',
      'If the **Delegate** list is empty, you need the right to view users. Ask your administrator.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'A delegation changes who can act on approval tasks; it does not change the routing.',
        items: [
          '**Approvals:** the delegate can decide the approver\'s tasks, for the document types and period chosen.',
          '**Users and access:** the delegate is chosen from the users registered there.',
          '**Audit log:** each delegation and revocation is recorded, and decisions show both names.',
        ],
      },
    ],
  },

  '/integrations': {
    purpose:
      'Shows the messages the system sends to other systems. They are stored with the change that caused them, delivered with retries, and kept with every attempt. Held and failed messages wait here for an administrator.',
    who: 'System administrators and IT support.',
    tasks: [
      {
        title: 'Find messages that did not get through',
        steps: [
          'Open **Integrations** and stay on the **Outbox** tab.',
          'Use **Status** to filter. Look at **HELD** and **DEAD** messages first.',
          'Read **Attempts** and **Last error / next try** on each row.',
        ],
      },
      {
        title: 'See what happened to one message',
        steps: [
          'Click the message row.',
          'Read its status, source and any error.',
          'Check **Attempts** for each try\'s outcome and response.',
          'Check **Payload** to see exactly what was sent. Click **Close** when done.',
        ],
      },
      {
        title: 'Release a held or failed message',
        steps: [
          'Open the message.',
          'Click **Release for delivery**. The button appears for held and failed messages if your role allows it.',
          'Enter the reason and confirm.',
          'Check the message again later to see if it was delivered.',
        ],
      },
      {
        title: 'Check the outside connections',
        steps: [
          'Open the **Channels** tab.',
          'For each channel, see its **Host**, whether it is **Usable**, and its **Circuit** state.',
          'A channel that has failed repeatedly rests for a while before trying again.',
        ],
      },
    ],
    tips: [
      'Channel addresses and secrets are set when the system is installed, not on this page.',
      'If the Outbox is empty, nothing leaves the system until PCSO approves which events are sent.',
      'You can only release a message after fixing the cause. Releasing does not fix a broken connection.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'This page shows what the system has sent out to other systems.',
        items: [
          '**Approvals:** the end of an approval, for the document types PCSO chooses, can be sent to another system.',
          '**Configuration:** which events go to which channel is a setting that must be approved first.',
          '**My alerts:** administrators are told in their bell when a message fails.',
          '**Users and access:** systems that send data in use keys and roles issued there.',
          '**Audit log:** releasing a message and each attempt are recorded.',
        ],
      },
    ],
  },

  '/operations': {
    purpose:
      'Gives administrators a view of how the system is running: errors, every transaction, security events, recovery checks, and how long records are kept. Each entry has a correlation ID so support can trace it.',
    who: 'System administrators and IT support. The tabs you see depend on your role.',
    tasks: [
      {
        title: 'Review and close an error',
        steps: [
          'Open the **Errors** tab. The chips at the top show today\'s counts.',
          'Filter by **Severity** and **Status**. It starts on **OPEN**.',
          'Click an error to see its details, the action taken and the correlation ID.',
          'Click **Acknowledge** to show someone is looking at it.',
          'When fixed, click **Resolve**, write what was done, and confirm.',
        ],
      },
      {
        title: 'Trace a transaction',
        steps: [
          'Open the **Transactions** tab.',
          'Filter by **Outcome**, **Transaction ID** or **Path contains**.',
          'Read who did it, the operation, the outcome, time taken and size.',
        ],
      },
      {
        title: 'Look at security events',
        steps: [
          'Open the **Security events** tab.',
          'Choose the **Period**.',
          'Switch on **Alerts only** to see only the events that raised an alert, marked with a flag.',
        ],
      },
      {
        title: 'Run the recovery checks after an outage or restore',
        steps: [
          'Open the **Recovery checks** tab.',
          'Click **Run the checks now**.',
          'Read the result of each check: **Passed**, a count of problems found, or **Could not run**.',
          'Follow **What to do** for any check that found something.',
        ],
      },
      {
        title: 'Review retention and place a legal hold',
        steps: [
          'Open the **Retention and legal holds** tab.',
          'Read how long records are kept and which years are held or may be offloaded.',
          'To protect records, click **Place a legal hold**, choose the **Records**, and optionally name **One record (optional; blank holds them all)**.',
          'Fill in **Reason** and **Authority (e.g. COA notice, court order)**, then click **Place hold**.',
          'To lift a hold, click **Release** on it and give a reason. This must be done by someone other than the person who placed it.',
        ],
      },
    ],
    tips: [
      'The recovery checks also run every night. Problems they find appear under **Errors**.',
      'The system never deletes records. Records on legal hold are never offloaded.',
      'If no retention period is approved yet, the 10-year legal minimum applies.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'This page watches how the system is running as a whole.',
        items: [
          '**My alerts:** administrators are told in their bell when an error or security event needs attention.',
          '**Audit log:** security events and legal holds are recorded in it.',
          '**Configuration:** the retention period is a setting, and the 10-year minimum applies until one is approved.',
        ],
      },
    ],
  },

  '/audit': {
    purpose:
      'The permanent record of who did what in the system. It can only be added to, and it is chained so any tampering can be detected. Your own searches are recorded too.',
    who: 'Auditors and administrators.',
    tasks: [
      {
        title: 'Search the audit log',
        steps: [
          'Open **Audit log**.',
          'Fill in any of **Module**, **Action** and **Object ID**.',
          'Click **Search**.',
          'Read each event: when, who (with their address), the module and action, the object, the **Outcome** and any **Reason**.',
        ],
      },
      {
        title: 'Check that the log has not been altered',
        steps: [
          'Click **Verify integrity**.',
          'Wait for the result.',
          'A green message means the chain is intact and says how many events were checked. A red message means tampering was detected and names the first event affected.',
        ],
      },
      {
        title: 'Print the audit trail',
        steps: [
          'In **Print the audit trail**, check that **Audit trail (activity log)** is selected.',
          'Set **From** and **To** dates.',
          'Click **Print** to see the report.',
        ],
      },
    ],
    tips: [
      'Rows shaded as alerts are security-related events.',
      'Outcomes other than success are shown in colour: denied attempts and failures.',
      'The log cannot be edited or deleted by anyone, including administrators.',
      '**Verify integrity** is available only to roles allowed to run it.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'Almost every module writes to this record whenever it saves or decides something.',
        items: [
          '**Journal entries, Accounts payable, Accounts receivable, Cash management, Procurement, Inventory, Property (PPE), Billing and e-invoices, Budget:** changes in these modules are recorded here with who did them and why.',
          '**Users and access:** access requests, approvals and revocations are recorded.',
          '**Approvals:** each decision is recorded.',
          '**Configuration:** each proposed and approved value is recorded.',
          '**Imports:** each upload, approval and discard is recorded.',
          '**Integrations:** each delivery attempt and release is recorded.',
          '**Document templates:** the audit trail can also be printed from a template.',
        ],
      },
    ],
  },
}
