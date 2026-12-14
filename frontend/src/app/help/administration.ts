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
        title: 'Set what a unit is reported under (sector, department, region, branch)',
        steps: [
          'Click **Reporting** on the unit\'s row. It lists the sector, department, division, area, region and branch the unit\'s records are reported under.',
          'Each comes from the structure: the nearest unit of that kind above it. Reports chosen by one of these under **Report by** take every office under it.',
          'Set **As of** to see what it was reported under on another date.',
          'To report the unit under another one outside its line, for example a branch under a region, click **Place…**, set **Effective from**, choose the unit, give the **Reason** and click **Save**. The offices below it follow. The placement in force until then ends the day before; nothing is overwritten.',
          'To go back to the structure from a date, click **Use the structure…**, set **From** and the **Reason**, and click **End placement**. A placement that has not begun yet is withdrawn instead.',
          'Read **Placement history** for every placement with its dates, state (in force, ended, from a later date, withdrawn), who set it and who ended it.',
        ],
      },
      {
        title: 'Close a unit and name its successor',
        steps: [
          'Click **Close…** on the unit\'s row and set its **Last day**.',
          'The table lists what stops it closing in every module: balances in the general ledger, journals not yet posted, open vouchers, bills, receipts, requisitions and orders, property, agents, employees, warehouses, units under it and offices placed under it. Clear each as **To clear it** says.',
          'Under **Successor**, choose the unit that takes over, give the **Authority** and click **Name successor**. It takes over from the day after the last day.',
          'If the unit holds balances, an accountant opens the same dialog and clicks **Prepare balance-transfer journal**. The journal moves every balance to the successor on the last day; submit it in **Journals** for approval by another person.',
          'Once the journal is posted and nothing else holds the unit, write the **Reason / authority for closing** and click **Close the unit**.',
          'Closed units and their successors are listed under **Closed units and their successors**.',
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
          'To approve or disapprove, go to **Approvals**. This tab only lists the requests.',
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
      '**Print user master list** lists every user with their roles in force, the offices those roles cover, whether they are active and their last sign-in, as PCSO\'s User Master List. **Print access review** is the periodic review for office heads to sign.',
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
      'Holds PCSO\'s rules (rates, limits, formats, the write-off policy and the BIR details printed on documents) as settings with effective dates, grouped by module. Structured settings are changed on a form, not as code. Each change is proposed by one person and approved by another, and every version stays in the setting\'s history.',
    who: 'Configuration makers and administrators who propose values, and configuration approvers who decide them under Approvals. Anyone with access can read the settings. Raw JSON is shown only to configuration administrators.',
    tasks: [
      {
        title: 'Find a setting',
        steps: [
          'Click a module (for example **AR and write-offs** or **AP and tax**) to see only its settings, or **All modules**. The **Settings** button beside a module page\'s title opens its group here.',
          'Type part of the name, description or law in **Search settings**, e.g. write-off, withholding or penalty.',
          'Each row shows what the setting does, its **Legal basis** (or what PCSO still has to confirm about a placeholder), **Who may change it** and its **Status**.',
        ],
      },
      {
        title: 'Change a setting on its form',
        steps: [
          'Click **Change** on the setting\'s row. The form starts from the version in force; **Copy current version and edit** brings it back after other edits.',
          'Fill in the fields. In a table, **Add row** adds one, the arrows move a row up or down and × removes it. Accounts, funds, games, offices, bank accounts, numbering series and people are chosen from lists by name.',
          'Problems show under the form in plain words, e.g. "Taxes, row 2: Rate must be at most 1". Click **Check** to run the setting\'s own checks, the same ones applied when it is submitted.',
          '**Effect: what changes from the version in force** lists each changed field before and after.',
          'Set **Effective from** (after the current version\'s date) and the **Reason and authority**, then click **Submit for approval**. A different person decides it under **Approvals**.',
        ],
      },
      {
        title: 'Placeholders: settings that work before PCSO decides',
        steps: [
          'A setting whose **Status** is **Placeholder in force** already uses a value taken from the Philippine rule that applies (cited under **Legal basis**).',
          'To adopt or change it, click **Change** and then **Start from the placeholder**. Edit it, set **Effective from** and click **Submit for approval**.',
          'From its effective date the approved value replaces the placeholder.',
        ],
      },
      {
        title: 'Compare versions, export and import',
        steps: [
          'Click **History**, tick two versions and read the field-by-field comparison below the table.',
          '**Copy and edit** on a version opens the form with that version\'s value, to bring back an earlier rule from a new effective date.',
          '**Export** (in History) or **Export to a file** (on the form) saves one setting as a file; **Import from a file** on the form loads it again, for example from a test environment. A file of another setting is refused.',
          'Under **Waiting for approval**, **What changes** compares a proposal with the version in force.',
        ],
      },
      {
        title: 'Define a new setting',
        steps: [
          'Click **Define setting**.',
          'Enter the **Key** as a dotted lower-case name, and **What it controls**.',
          'Choose the **Value type** and what it **Applies per** (whole of PCSO, per office or per fund).',
          'Click **Define**, then change it to give its first value.',
        ],
      },
    ],
    tips: [
      'Approvals happen under **Approvals**, never on this page. The proposer cannot approve their own proposal.',
      'A value applies from its **Effective from** date, so you can enter a change ahead of time; approved history is never rewritten.',
      'The write-off policy (minimum age, grounds, documents, amount bands and approving authorities) is under **AR and write-offs**.',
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
        title: 'Make a field required on any kind of entry',
        steps: [
          'Every kind of entry in the books is listed: journals (manual and those posted by other modules), vouchers, payment requests, checks, receipts and orders of payment, bills, customer payments, petty cash vouchers and replenishments, fund transfers, receivables, remittances, cash advances and liquidations, purchase requests and orders, receiving reports, requisitions, property records, budget lines, customers, agents and suppliers.',
          'Click the kind of entry, then **Change rules** and **Add a rule**.',
          'Choose the **Field** (a field marked as a line field is checked on every line) and the check **Required**.',
          'Submit for approval. From the effective date, an entry without the field is refused with a message naming the rule.',
        ],
      },
      {
        title: 'Change the rules for a kind of record',
        steps: [
          'Select the record kind and click **Change rules**.',
          'To add a check, click **Add a rule**. Give it a **Rule name**, choose the **Field** and the **Check**, then fill in the value the check needs.',
          'To apply a rule only in some cases, use **Only when** and **Condition**. Leave **Only when** on **Always** to apply it every time.',
          'Checks and conditions can test a beginning (**starts with**, e.g. account codes starting with 502), a range (**is within the range**, e.g. accounts 10101010 to 10199999) or another field (e.g. the document date **is not more than (not after) the field** posting date).',
          'Journal rules can also test the account type and group, the sector, department, division, area, region and branch of the office, the currency, the adjustment flag, the entry kind, the PAS 8 tag, the auto-reversal date and the number of attachments.',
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
      'While a change is **Change waiting for approval**, **Change rules** is unavailable. Approve or disapprove it under **Approvals** first.',
      'Without rules, nothing is checked beyond the system\'s own rules.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        intro:
          'These are PCSO\'s own checks, added on top of the system\'s built-in ones.',
        items: [
          '**Journal entries:** manual journal entries are checked when the journal is submitted; uploaded and API journals when validated and again when the upload is approved; journals that other modules post are checked when they are posted, and the document that posts them is refused with them.',
          '**Accounts payable:** disbursement vouchers when submitted, and requests for payment when saved.',
          '**Treasury:** orders of payment and official receipts, checks, petty cash vouchers and replenishments, and fund transfers.',
          '**Billing and receivables:** customers, bills, customer payments, agents, receivables from agents, remittance uploads, cash advances and liquidations.',
          '**Procurement, inventory and property:** purchase requests and orders when submitted, receiving reports, requisitions, and property records.',
          '**Budget:** budget lines when uploaded, proposed or amended.',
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
        title: 'Schedule a version for a later date',
        steps: [
          'Propose the new version as usual and fill in **Takes effect on**.',
          'Once approved it shows as **Scheduled** until that date; documents dated from then on print with it.',
          'An approver can **Retire** a scheduled version, with a reason, before it takes effect.',
        ],
      },
      {
        title: 'Compare two versions',
        steps: [
          'Click **Versions** on the document.',
          'Tick the two versions and click **Compare**.',
          'Changed fields are marked; the template is shown **Side by side** or **Inline**, with removed lines in red and added lines in green.',
        ],
      },
      {
        title: 'Restore an earlier version',
        steps: [
          'Click **Versions**, then **Restore** on the earlier version.',
          'Enter when it takes effect (empty: on approval) and why, on whose authority.',
          'Click **Submit for approval**. A new version copying the old one waits for a second person under **Approvals**; the old version is not changed.',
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
      'A version moves through **Waiting for approval**, **Scheduled** (approved, takes effect later), **In force**, **Superseded**, **Disapproved** or **Retired**. Old versions are never deleted.',
      'A document prints with the version in force on **its own date**, so an old voucher reprinted today still looks as it did. The print log keeps the version used and the document date.',
      'Every print dialog has **Download PDF**: the same document as a PDF made by the system, with its fonts (including the peso sign) and the template\'s page size and margins (A4 with 15 mm margins when the template sets none). Each download is a logged copy like **Print**: the first is the ORIGINAL, later ones say REPRINT — COPY n on the page.',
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

  '/templates': {
    purpose:
      'Lists every kind of template the system uses in one place: document templates (forms, letters, slips, invoices), billing, e-invoice and e-receipt templates, financial statement layouts and the collection letter templates. Shows the version in force, versions scheduled for a later date and versions waiting for approval.',
    who: 'Administrators, billing staff, accounting heads and auditors. Each list shows only what your role can see.',
    tasks: [
      {
        title: 'Check which version is in force',
        steps: [
          'Open **Templates (all kinds)**.',
          'Find the template. **In force** gives the version and the date it took effect; **Scheduled** lists approved versions that take effect later.',
          'Click **Open** to go to the screen where that template is edited.',
        ],
      },
      {
        title: 'Compare or restore a statement layout or letter template',
        steps: [
          'Click **Versions** on the statement or on the letter templates.',
          'Tick two versions and click **Compare** to see what changed.',
          'Click **Restore** on an earlier version, give the date it takes effect and the reason, and submit. Another person approves it under **Approvals**.',
        ],
      },
    ],
    tips: [
      'The banner at the top counts template versions waiting for approval across every kind.',
      'Nothing is restored or retired without a record: proposals, approvals, restores and retirements are in the audit trail.',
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
          'Choose **Restart numbering**: **Every calendar year**, **Every month** (the format must show {YYYY} and {MM}, e.g. JEV-{FUNDPREFIX}-{BOOK}-{YYYY}-{MM}-{SEQ:4}) or **Never**.',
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
          'The table at the top lists each part the series is kept for (for example each fund, book and month) with its first and last number and how many are missing. Choose **Numbers** on one, or type the **Scope key**, for example FUND=CHARITY;YYYY=2027.',
          'Read the summary: how many numbers were issued and voided, and whether any are missing.',
          'Check the table for each number\'s status, date and void reason. Click **Close** when done.',
        ],
      },
    ],
    tips: [
      'A series cannot be used until its format is approved.',
      'The **Kept per** and **Resets** columns show how each series is split and when it restarts.',
      'Which series numbers the journal entry vouchers is the setting **accounting.jev-numbering** (with each fund\'s prefix and each book\'s code, e.g. JEV-CF-GJ-2026-12-0001); which series numbers an office\'s receipts, and each cashier\'s code, is **cash.receipt-numbering**. The demo approves both; PCSO may replace them under Configuration.',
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
          'Enter **Number of rows (control)**: it is required. For money uploads (journals, budgets, sales, remittances, statements, settlements, leave credits) the control total is required too.',
          'Optionally enter the **Hash total** from the template\'s **Control totals** sheet: the sum of the digits of each row\'s key fields. The upload is refused if it does not agree.',
          'Click **Upload and validate**.',
        ],
      },
      {
        title: 'Review the validation result',
        steps: [
          'After uploading, the file opens in a window with the counts: rows, valid, invalid and duplicate.',
          'Use the tabs **All rows**, **Invalid**, **Duplicates** and **Valid** to look at each group.',
          'Read the **Problems** column to see what is wrong with a row.',
          'Under each account or office code the preview shows its name, so you can check you charged the right account. In a journal upload you may type the account\'s exact title instead of its code when only one active account has that title.',
          'Check that the control total matches the one you declared.',
          'For master files (such as agents), the **Change** column says **New** or **Update**, and for an update shows each field\'s value before and after. A row identical to the record on file is a duplicate.',
        ],
      },
      {
        title: 'Check the reconciliation after commit',
        steps: [
          'When an upload is approved and committed, the records are read back and compared with the declared row count and control total.',
          'Open the upload: a green note says it reconciled; a red one gives the difference.',
          'Uploads with a difference are listed under **Reconciliation exceptions** at the bottom of the page.',
          'Investigate, then click **Resolve** and say what was found and done. Your name and the time are kept.',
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
      'Other systems can send the same records through the API instead of a file (for example journal lines from a collection or payroll system). Each batch is checked by the same rules as a file, shows here as an upload named **api-…**, and waits for approval in the same way; a batch sent twice under the same key is kept once.',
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
          '**Bank reconciliation:** bank statements (with the opening and closing balances, checked against the running balance and the previous statement) and the payment gateway\'s settlement reports.',
          '**Financial reporting:** the employees\' leave credits from the HRIS, for the accrued leave liability.',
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
          'Read each level: its **Level name**, **Who approves**, **From amount**, **Fund only**, **SLA (working hours)**, **Escalates at due time to**, **Reminder** and **Escalation tiers**.',
        ],
      },
      {
        title: 'Propose a new routing',
        steps: [
          'Expand the document type and click **Propose a new version**.',
          'For each level, fill in **Level name** and choose **Who approves**: the list shows what each permission allows, and typing part of it narrows the list. Optionally set **From amount (optional)**, **Fund only**, **SLA hours** (working hours), **Escalates to** and **Remind at % of SLA** (for example 75).',
          'To escalate further, click **Add escalation tier**: give **After working hours**, choose **Notify** (optionally **Again every (hours)**) or **Reassign to**, and the **Holders of** permission. Up to five tiers per level.',
          'Click **Add level** for more levels, or the × to remove one.',
          'Set **Effective from** and write the **Reason and authority (required)**.',
          'Click **Submit for approval**.',
        ],
      },
      {
        title: 'Compare two versions side by side',
        steps: [
          'Expand the document type and click **Compare versions**.',
          'Choose the **Left** and **Right** versions; the version in force and the pending proposal are chosen first.',
          'Fields that differ are highlighted; a level present in one version only is marked **(added)** or **(removed)**.',
        ],
      },
      {
        title: 'Approve or disapprove a proposed routing',
        steps: [
          'Expand the document type and find the version marked **PENDING APPROVAL**.',
          'Click **Approve** or **Disapprove**.',
          'Give the reason (required when rejecting) and confirm.',
          'A proposal cannot be approved by the person who made it.',
        ],
      },
    ],
    tips: [
      'A **Change pending** tag on a document means a proposal is waiting for a decision.',
      'Amount limits, time limits and levels are PCSO policy. The baseline approval matrix (up to the General Manager) is proposed for PCSO\'s approval; until it is approved, the routing in force applies.',
      'SLA hours count only office hours on working days of the **Business calendar**, so a level opened on Friday afternoon is due on Monday.',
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
          '**My alerts:** each approver is told in their bell when a task is waiting, when it nears its due time (reminder), when it is overdue and escalated, and at each escalation tier.',
          '**Business calendar:** the holidays and office hours that the SLA hours count.',
          '**Approval turnaround (SLA):** how long each level took and how many were within their SLA.',
          '**Checks, Petty cash, PFRS year-end, Statement notes and disclosures:** check signatures, new petty cash funds, grants, leave accruals, income tax, disclosures and notes are also routed here.',
          '**Delegations:** an approver can lend their authority to someone else for a period.',
          '**Integrations:** the end of an approval can be sent to another system, if PCSO has chosen that.',
          '**Audit log:** every proposed and approved change of routing is recorded.',
        ],
      },
    ],
  },

  '/business-calendar': {
    purpose:
      'Keeps the working hours that approval time limits (SLAs) count: office hours, working days, proclaimed holidays and work suspensions. A level with an 8-hour SLA opened before a holiday falls due after it. Each change is proposed by one person and approved by another.',
    who: 'Workflow administrators propose holidays and office hours; workflow approvers approve them. Everyone who reads approval routing can see the calendar.',
    tasks: [
      {
        title: 'Add a holiday',
        steps: [
          'Open **Business calendar**, tab **Holidays**, and choose the **Year**.',
          'Click **Add a holiday** and give the **Date**, **Name**, **Kind** (regular holiday, special non-working day or work suspension), the **Proclamation or memorandum circular** and a **Reason**.',
          'Click **Submit for approval**. The holiday counts once another person approves it.',
        ],
      },
      {
        title: 'Approve, disapprove or remove a holiday',
        steps: [
          'Holidays **Waiting for approval** show **Approve** and **Disapprove** to an approver other than the one who proposed them.',
          'To take back a holiday (for example a proclamation that was revised), click **Remove** and give the reason; the removal also waits for approval.',
        ],
      },
      {
        title: 'Change the office hours',
        steps: [
          'Open the **Office hours** tab and click **Propose new office hours**.',
          'Set **Effective from**, **Office opens**, **Office closes**, the break, and click the working days.',
          'Give the **Reason and authority** and click **Submit for approval**. Another person approves it on the same tab.',
        ],
      },
      {
        title: 'Check when an approval falls due',
        steps: [
          'Open the **Due time calculator** tab.',
          'Give **Opened at** and **SLA (working hours)**. The due time and the holidays skipped are shown.',
        ],
      },
    ],
    tips: [
      'Holidays are proclaimed each year by the President (for 2026, Proclamation No. 1006, s. 2025). Holidays proclaimed later, such as Eid\'l Fitr and Eid\'l Adha, are added when announced.',
      'A special working day (such as EDSA Anniversary in 2026) is not entered: it is a working day.',
    ],
  },

  '/approval-sla': {
    purpose:
      'Shows how long approvals take and whether they were decided within their time limit: per document type, approval level, approver or office, for a period. Hours are working hours of the business calendar.',
    who: 'Workflow administrators and approvers, the Controller and auditors.',
    tasks: [
      {
        title: 'See the turnaround for a period',
        steps: [
          'Open **Approval turnaround (SLA)**.',
          'Set **From** and **To**; optionally choose a **Document type**, **Approval level**, **Approver** or **Office**.',
          'Choose **Group by**. Each row shows the levels opened, decided and open, the **Average hours** and **Median hours**, the share **Within SLA**, the **Breaches**, and how many were escalated and reminded.',
          'Below, **Breaches** lists each level decided late or still open past its due time.',
        ],
      },
      {
        title: 'Export the report',
        steps: ['Click **Excel** or **CSV**. The file has the same rows, the total and the breaches.'],
      },
    ],
    tips: [
      'A level withdrawn with its document is not counted.',
      'Within SLA counts only levels that have an SLA and are decided or already past due.',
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

  '/notification-delivery': {
    purpose:
      'Every e-mail and SMS FAS sent or will send, with its status, attempts, errors and the SMS gateway\'s delivery report; and the monthly SMS usage and cost, by provider and office, for budgeting the recurring SMS cost (TOR 8.2).',
    who: 'Integration administrators (who may also cancel or resend), workflow administrators, auditors and budget officers.',
    tasks: [
      {
        title: 'Find messages that did not go',
        steps: [
          'Open **Notification delivery**, tab **Delivery log**.',
          'Turn on **Only problems** to list failed, cancelled, retrying and undelivered messages. Narrow by **Channel**, **Status**, **From** and **To**.',
          'Read **Details**: the provider, the SMS segments and cost, the error or the gateway\'s delivery report. Addresses are masked.',
          'The chips at the top count what is waiting, retrying, sent today, failed and not delivered, and name the e-mail and SMS services in use.',
        ],
      },
      {
        title: 'Send a message again, or cancel one',
        steps: [
          'On a failed, cancelled or undelivered message, click **Send again**, give the reason and confirm. It is queued and retried if it fails.',
          'On a message waiting to be sent, click **Cancel**, give the reason and confirm. The notice stays in the recipient\'s bell.',
          'Both are recorded in the audit log with your reason.',
        ],
      },
      {
        title: 'Report SMS usage and cost for the budget',
        steps: [
          'Open the tab **SMS usage and cost** and choose the **Year**.',
          'The top lists the provider, the approved cost per SMS segment, the monthly quota and its alert level, the year\'s total and a projection for the whole year.',
          '**By month** shows SMS sent, segments, messages not sent, cost and the share of the quota used. **By month, provider and office** breaks it down by the office each SMS concerned.',
          'Click **Export** to save the tables as Excel or CSV.',
          'The cost per segment, the quota, the monthly budget, the alert level and whether SMS stop at the quota are settings under **Configuration** (keys starting with notifications.sms), approved by a second person. The demo provider is priced at ₱0.50 per 160-character part.',
          '**Of the budget** shows each month\'s cost as a share of the monthly budget; months at or above the alert level are highlighted.',
        ],
      },
    ],
    tips: [
      'Administrators are told in the bell, once a month, when SMS reach the alert level of the quota or of the budget, and when either is used up.',
      'On the demo simulator, an SMS to a number ending in 99 is reported as not delivered, so the delivery report can be seen.',
      'The SMS gateway, its key and sender name are server settings kept in the environment, never on a screen.',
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

  '/records-retention': {
    purpose:
      'Keeps every kind of financial record for at least ten years, or permanently, under the National Archives\' General Records Disposition Schedule (TOR 1.13; RA 9470). Records past their active period are copied to the archive with a checksum, and are disposed of only with the National Archives\' authority and a second person\'s approval. A record of each disposed record always remains.',
    who: 'Records officers prepare; records disposal approvers approve; COA auditors are told of disposals and can read everything.',
    tasks: [
      {
        title: 'Propose a retention rule for a kind of record',
        steps: [
          'Open the **Retention schedule** tab.',
          'Click **Propose a rule** on the kind of record.',
          'Fill in **Records series**, **GRDS item**, **Years kept** (at least 10) or switch on **Kept permanently**, the years in the active database, **When the period starts** and **Legal basis**.',
          'Choose the date it **Takes effect on** (after the rule in force), give the **Reason and authority**, and click **Propose**.',
          'Someone other than you approves it under **Rules waiting for approval**. Click **History** to see earlier rules.',
        ],
      },
      {
        title: 'Record a year COA has post-audited',
        steps: [
          'On the **Retention schedule** tab, click **Record a post-audited year**.',
          'Give the **Year**, the **COA Annual Audit Report** and its **Report date**, then click **Record**.',
          'Financial records of a year are disposed of only after that year is recorded here.',
        ],
      },
      {
        title: 'Archive records and check the archive',
        steps: [
          'Open the **Archive** tab and choose the **Records to archive**.',
          'Click **Archive records past their active period**. Finally settled records past their active years are copied, each with its SHA-256 checksum.',
          'Click **Check** on a batch to confirm no copy was altered, or **Print list** for the transfer list.',
          'Under **Find archived records**, search by records, number, dates, party or status. Click a record to view its copy.',
          'To bring a record back into use, click **Restore to active use** and give the reason.',
        ],
      },
      {
        title: 'Dispose of records with the National Archives\' authority',
        steps: [
          'Open the **Disposal** tab and click **Prepare a disposal request**.',
          'Choose the **Records**. Tick the records that may be disposed of. Others say why they are kept: retention period, legal hold, open COA notice or not yet post-audited.',
          'Fill in the **National Archives authority no.**, the **Authority date**, the **Method** and the **Reason**, then submit.',
          'Someone other than the requester opens the request and clicks **Approve** or **Disapprove**. Every record is checked again first.',
          'After approval, click **Print the certificate of disposal**. It prints a copy each for the National Archives, COA and the records officer.',
        ],
      },
      {
        title: 'Hold a record or a whole kind of record',
        steps: [
          'Open the **Records by year and legal holds** tab and click **Place a legal hold**.',
          'Name **One record** by its number to hold only that record, or leave it blank to hold the whole kind.',
          'A held record cannot be disposed of. Someone other than the person who placed the hold releases it.',
        ],
      },
    ],
    tips: [
      'The database refuses to delete vouchers, receipts, checks, bills, assets and the other source documents. Only drafts that never got a number can be deleted.',
      'A disposed record keeps its number, date, amount, checksum and the authority. Only its archived copy is cleared.',
      'Kinds of record without an approved rule follow the general retention period (at least 10 years) under Configuration.',
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Every module** lists its own records here, with the date the retention period starts and when a record is finally settled.',
          '**COA audit findings:** a record named on an open notice of suspension, disallowance or charge is not disposed of.',
          '**My alerts:** approvers are told when a request is waiting, and COA auditors when records are disposed of.',
          '**Audit log:** every rule, archive, restore, hold and disposal is recorded.',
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
