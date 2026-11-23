# 1. Getting started and everyday use

This chapter is for everyone who uses the PCSO Financial Accounting System (FAS). It explains how to sign in and
out, how the screen is laid out, and the **Overview** section of the menu: your home page, your approvals, your
property accountability, your alerts, your notifications and your profile. It also explains the functions that
every other chapter relies on: tables, printing, document history, attachments, amounts and dates, error messages,
and the maker-checker rule with the document stages shared by all modules.

## Signing in and out

FAS uses PCSO's Microsoft Entra ID single sign-on. You use the same PCSO account and password that you use for
your other Microsoft services; FAS has no password of its own.

### Sign in

1. Open the FAS address given to you by PCSO's ICT office in your web browser.
2. If you are not yet signed in to Microsoft, the Microsoft sign-in page opens. Enter your PCSO account and
   password, and complete any extra verification your organization asks for.
3. FAS opens on **Home**.

The first time you sign in, FAS creates your user record from your Microsoft account (your name, sign-in name and
e-mail). You can open FAS straight away, but you see only the **Overview** section until a Security
Administrator gives you roles (see "My profile" below).

> **Note:** A user who has been disabled in FAS cannot open it, even if their Microsoft session is still valid.
> If FAS refuses you after you sign in to Microsoft, ask your Security Administrator whether your FAS account is
> active.

### Sessions and idle time-out

Your FAS session ends after a period without activity. The length of this idle time-out is set by PCSO (the system
is delivered with 30 minutes). When your session has ended and you click something, FAS shows the message
"Your session has ended. Signing you in again…" and takes you through the Microsoft sign-in again. Anything you
had typed but not saved on the screen is lost, so save drafts before you leave your desk.

You can be signed in on one computer at a time (a BIR requirement for registered accounting systems). Signing in on
another computer or browser ends your session on the first, which then asks you to sign in again.

### Sign out

1. At the foot of the menu, on the left, click your name.
2. Choose **Sign out**.

Signing out ends your FAS session and also your Microsoft sign-in session in that browser. Always sign out on a
shared computer.

## The screen

- **Header (top).** The PCSO logo, the title "PCSO Financial Accounting System", and on the right the notification
  bell with the number of unread notifications.
- **Menu (left).** The menu is grouped into sections: **Overview**, **Accounting**, **Treasury**, **Payables**,
  **Receivables and billing**, **Supply and property**, **Budget and reports** and **Administration**. You see
  only the items your roles allow, and a section with no items for you is left out. The open page is marked in
  the menu. Hiding an item is only a convenience: FAS checks your authority again on every action, so a screen
  reached by a saved link still refuses what your roles do not allow.
- **Your name (foot of the menu).** Click it to open **My profile** or to **Sign out**.
- **Work area (right).** Each page starts with its title, a short line saying what the page is for, and the
  page's main buttons (for example **New alert**) on the right. Many pages have tabs under the title.

Notifications are shown only through the bell; FAS does not show pop-up messages.

## Home

**Home** is your start page. Everyone can open it. What it shows depends on your roles.

- **Greeting.** "Good morning", "Good afternoon" or "Good evening" with your name, and today's date. The time of
  day and the date are Philippine time.
- **Top tiles.** Three tiles: **Waiting for your approval** (the number of approval tasks you can act on now),
  **Escalated** (how many of those are past their due time) and **Unread notifications**. Click a tile to open
  **Approvals** or **Notifications**.
- **Charts.** Month-by-month charts for the last 12 months, for the areas you may see, for example
  **Collections** (Treasury), **Vouchers paid** (Payables) and **Journals posted** (Accounting). Click a chart to
  open the related module.
- **Approvals waiting for you.** Up to six of your waiting tasks, with the kind of document, its summary, the
  amount and an **Escalated** mark where it applies. Click a summary to open the document, or **Open approvals**
  for the full list. If there is none, the panel says "Nothing is waiting for you."
- **Recent notifications.** Your five latest notifications; unread ones are in bold. **View all** opens the
  **Notifications** page.
- **Your dashboard.** One panel per menu section you can use, each with key figures, for example counts of
  documents waiting or amounts for the month. A figure that needs action is shown in orange, and the panel's
  header says how many figures need action (for example "2 need action"). Click a figure to open the screen
  behind it.

The tiles and panels refresh by themselves every few minutes.

## Approvals

**Approvals** is where you decide on documents other people have submitted, and where you follow what you
submitted yourself. Everyone can open it. It has two tabs: **Waiting for me** and **My submissions**. A Workflow
Administrator (or anyone else whose role lets them reassign approval tasks) also sees a third tab, **All open
tasks** (see "Reassignment" below).

Every document that needs approval follows the approval workflow set up for its kind of document (see
"Maker-checker and document stages" below). Each step of a workflow is taken by a person who holds that step's
approval authority for the document's office and fund. A task is offered to everyone who may take it; the first
eligible person to act decides it.

### See what is waiting for you

1. Open **Approvals**. The **Waiting for me** tab opens.
2. The table shows, for each task: **Document** (the kind of document, for example "Disbursement voucher"),
   **Summary**, **Amount**, **Step** (for example "1 of 2: Voucher approval"), **Submitted by**, **Due** (with an
   **Escalated** mark if it is overdue) and the **Decision** buttons.
3. If you are acting for someone who delegated their approvals to you, the summary says "As delegate of" and
   their name.

The list refreshes every minute. You also receive a notification "Approval needed: …" when a task opens for you.

### Review and approve a document

1. In **Waiting for me**, click **Open** on the task to see the document itself in its own screen (the journal,
   voucher, purchase order and so on). Every kind of document has a readable name in the **Document** column and
   an **Open** link. Check the document there, including its attachments and its **Show history**.
2. Click **History** on the task to see the **Approval history**: who submitted it and when, the levels required,
   and each level's status, who acted (and for whom, if by a delegate), when, and their comment.
3. Back in **Waiting for me**, click **Approve**.
4. In the dialog, you may enter a **Comment (optional)**. Click **Approve**.

If there is another level, the next task opens for its approvers. If yours was the last level, the approval is
complete and the module carries out the result: for example the journal is posted, or the voucher becomes
approved. The submitter is notified ("Your submission was approved").

### Return a document for correction

Use **Return** when the document can be fixed by the person who prepared it.

1. Click **Return** on the task.
2. Enter the **Reason (required)**, saying what must be corrected.
3. Click **Return**.

The approval ends, the document goes back to its preparer for correction, and the preparer is notified with your
reason ("Your submission was returned"). They can correct and submit it again, which starts a new approval.

### Reject a document

Use **Reject** when the document must not go ahead at all.

1. Click **Reject** on the task.
2. Enter the **Reason (required)**.
3. Click **Reject**.

This ends the approval. The submitter is notified with your reason ("Your submission was rejected"). What becomes
of the rejected document depends on its module; each chapter says so.

> **Note:** Every decision is recorded in the audit trail with your name, the time and your comment or reason.
> FAS refuses a decision, and records the attempt, when:
> - you submitted the document yourself ("The initiator of a document cannot approve it, directly or as a
>   delegate");
> - you already acted on another level of the same document ("One person cannot act on two approval levels of the
>   same document");
> - you are excluded from this document (for example, the person a role is being granted to);
> - the task has been assigned to someone else;
> - you no longer hold the authority the step requires (for example, your role ended after the task opened).
>
> Because of the first rule, your own documents never appear in **Waiting for me**.

### Escalation

Each workflow step has a time limit set in its workflow. When a task passes its due time, FAS marks it
**Escalated**, notifies the people named for escalation on that step ("Overdue approval: …"), and lets them act on
it as well as the original approvers. Escalated tasks are counted on the **Escalated** tile on **Home**.

### Reassignment

A Workflow Administrator can assign an open task to one particular eligible person, or return it to everyone
eligible. Once a task is assigned, only that person (or their delegate) can act on it, and that person is
notified. The person chosen must be allowed to act on it under the rules above. Every reassignment needs a reason
and is recorded.

To reassign a task:

1. Open **Approvals** and choose the **All open tasks** tab. It lists every open approval task in FAS, with
   **Document**, **Summary**, **Amount**, **Step**, **Submitted by**, **Waiting since** and **Due** (with the
   **Escalated** mark). If there is none, it says "No approval is open." A task that is also waiting for you can
   be reassigned from **Waiting for me** in the same way.
2. Click **Reassign** on the task.
3. In **Assign to**, choose the person, or choose **Everyone who may approve this step** to return the task to
   everyone eligible.
4. Enter the **Reason (required)** and click **Reassign**.

FAS refuses a person who cannot act on the step (for example, the person who submitted the document, or someone
who already acted on another level). The **All open tasks** tab is for reassigning only: the decision itself stays
with the step's approvers.

### Follow and withdraw your own submissions

1. Open **Approvals** and choose the **My submissions** tab.
2. The table shows **Document**, **Summary**, **Status**, **Submitted** and **Outcome note** (the approver's reason
   or comment). Statuses are "in progress", "approved", "returned", "rejected" and "cancelled".
3. Click **History** to see the approval history.
4. To stop an approval that is still in progress, click **Withdraw**, enter the **Reason (required)** and click
   **Withdraw**. The approval stops and the document is not applied.

> **Note:** Only the person who submitted a document can withdraw it.

## My accountability

**My accountability** lists the government property issued to you on a Property Acknowledgment Receipt (PAR) or an
Inventory Custodian Slip (ICS), and the property you held before. Every employee can open it.

### Check and print your accountability

1. Open **My accountability**.
2. Change **As of** if you want to see what you held on another date. It starts at today.
3. The line above the table shows your employee number, name and position, and the number and total cost of the
   items you hold.
4. The table shows **Property no.**, **Description**, **Document** (the PAR or ICS number), **Issued**,
   **Released** (the date and the returning document, or "held"), **Cost** and **Status**. Items you no longer
   hold are shown faded.
5. Click **Print** to print the page.

Report any difference to the property office. If the page says that no employee record is linked to your sign-in,
ask the keeper of the employee master to link your employee record to your FAS user.

## My alerts

**My alerts** lets you be told on a schedule about things that need attention, for example **Property warranties
ending**, **Property insurance ending**, **Leases expiring**, **Stock at its reorder point** or **Stock lots
expiring**. Which alerts are offered depends on your roles; if none are, the page says "No alerts are offered for
your roles." Alerts arrive through the bell, and also by e-mail or SMS where PCSO has set those up for you. Nothing
is sent when nothing matches.

### Set up an alert

1. Open **My alerts** and click **New alert**.
2. In **Tell me about**, choose the alert. A line under it says what it lists.
3. If the alert looks ahead, enter **Days ahead** (for example, warranties ending within 30 days). It starts at
   the alert's usual value.
4. In **How often**, choose **Every day**, **Every week** or **Every month**. For a weekly alert, choose the day in
   **On**; for a monthly alert, enter the **Day of the month** (29 to 31 means the last day in shorter months).
5. Click **Save**.

The table shows each alert with **Looking ahead**, **When**, **Last run** (date and number of items) and
**Status** (**On** or **Stopped**).

### Check, change or stop an alert

- Click **See today's list** to see what the alert would list today, without waiting for it to run.
- Click **Change** to change the alert. To stop it without deleting it, set **Status** to **Stopped** and click
  **Save**; set it back to **On** to start it again.

## The notification bell and the Notifications page

The bell in the header shows how many unread notifications you have; it refreshes every minute. Hover over it to
see the count, and click it to open **Notifications**.

FAS sends you notifications when, for example, an approval task opens for you, a task is escalated to you, a
document you submitted is approved, returned or rejected, and when one of your alerts runs. Every notification
appears in FAS; it is also sent by e-mail if you have an e-mail address in FAS and PCSO has set up e-mail, and by
SMS only for the kinds of notice PCSO has approved for SMS and only if you have a mobile number recorded.

### Read your notifications

1. Click the bell, or **View all** on **Home**.
2. The list shows your latest 100 notifications, newest first. Unread ones are highlighted and in bold. Each
   shows its subject, date and time, and text. All dates and times, including the due time quoted in an approval
   or escalation notice, are Philippine time.
3. Click a notification to mark it read. If it refers to something (for example an approval), FAS opens that
   screen.
4. Click **Mark all read** to mark every notification read.

## My profile

**My profile** shows who you are signed in as and what your roles give you. Open it from your name at the foot of
the menu, then **My profile**.

The page shows your name, your sign-in name, the number of permissions you hold through your approved roles, and
**Your modules**: one card per menu section you can use, listing its screens. Click a screen name to open it.

If you have no roles yet, the page says so. Roles are requested by a Security Administrator under **Users and
access** and become active only when someone other than the requester approves them. You cannot change your own
roles.

## Delegations

**Delegations** lets you lend your approval authority to a colleague for a period, for example while you are on
leave or on travel. It is listed under **Administration** and is shown to users whose role lets them delegate
(most approver roles) and to the Workflow Administrator.

While a delegation is active, your delegate sees your approval tasks in their **Waiting for me** list, marked "As
delegate of" with your name, and acts in your name. Both names are recorded on every decision. The separation
rules apply to both of you: neither of you can approve a document that either of you submitted, or act on a second
level of a document that either of you already acted on.

### Delegate your approvals while you are away

1. Open **Delegations**.
2. In **Delegate**, choose the colleague. Only active users are listed.
3. In **For**, keep **All document types**, or choose one kind of document. The list offers every kind of
   document that goes through approval, by its name.
4. Enter **From** (it starts at today) and **Until** (required).
5. Enter the **Reason (required)**, for example "Vacation leave".
6. Click **Delegate**.

The delegation appears in the table with **From**, **To**, **For**, **Period**, **Reason** and **Status**. The
table shows the delegations you gave and those given to you.

> **Note:** FAS refuses a delegation to yourself, one with no reason, one whose end date is before its start, and
> one that would already have ended. Your delegate must also be able to see the documents concerned; the
> delegation lends only your approval authority, nothing else.

### End a delegation early

1. In the table, click **Revoke** on the active delegation.
2. Enter the **Reason (required)** and click **Revoke**.

You can revoke a delegation you gave; the Workflow Administrator can revoke anyone's. A delegation also stops by
itself after its **Until** date.

## Common functions

### Tables: paging, sorting and filters

- **Filters.** Most lists have filter fields above the table, for example **Status**, **From** and **To** dates, a
  search box such as **Number, description or reference**, or an **Account**. The table changes as you fill them
  in, and returns to its first page.
- **Sorting.** Where a column heading can be clicked, clicking it sorts the list by that column, ascending.
  Clicking it again reverses the order. An arrow shows the column and direction in use.
- **Paging.** Long lists (for example journal entries and disbursement vouchers) are shown one page at a time.
  Under the table, choose **Rows per page** (25, 50, 100 or 200) and use the arrows to go to the previous or next
  page. The total number of rows is shown beside them.
- **Export.** Some reports have an **Export CSV** button, which saves the report as a file you can open in a
  spreadsheet. Each chapter says where this is available.

### Print a document

Documents that have a printed form (for example a Journal Entry Voucher, a Disbursement Voucher or an Inspection
and Acceptance Report) have a print button on their screen, such as **Print JEV** or **Print DV**.

1. Click the print button. A preview opens in the document's approved template.
2. Check the preview. Above it, FAS shows **Original** or **Reprint, copy** and the copy number, and the template
   name and version.
3. Click **Print** and choose your printer, or **Save as CSV** to save the document's lines as a file. Click
   **Close** when done.

The names in the signature blocks are filled in for you, with their dates. They are taken from the document's own
history: who prepared it, who sent it for approval, who checked and approved each step, who issued or accepted it,
and who posted it. A block for a step that has not happened yet stays blank, to be signed. On a report or register
that has no approval of its own, such as a register of PARs, **Prepared by** is you, the person printing it.

> **Note:** Every opening of the print preview is recorded as a copy. The first copy is the original; every later
> copy is marked as a reprint on the paper itself, and FAS says "This document was printed before; this copy is
> marked as a reprint." The layout of printed forms is controlled by approved document templates (see the
> Administration chapter). Pages without a printed form, such as **My accountability**, print the screen as it is.

### Document history (Show history)

Most document screens have a **Show history** button under the document.

1. Click **Show history**.
2. FAS shows **Stage now** (the document's current stage) and a timeline: for each event, the date and time
   (Philippine time), the stage, what happened and who did it, and the reason or comment in quotation marks.
3. Click **Hide history** to close it.

The history covers the document's creation, submission, every approval level and decision, posting, cancellation
and reversal, as recorded in the audit trail. If nothing is recorded yet, it says "Nothing recorded yet."

### Attachments

Where a document accepts attachments (for example scanned supporting documents on a request for payment),
the screen has a button such as **Attach a scanned document**. Attached files are listed by name on the document;
click a name to download the file. Usually you can add attachments only while the document is still a draft.

Upload rules, set by the administrator:

- **Allowed file types:** PDF, Word (.docx, .doc), Excel (.xlsx, .xls), PowerPoint (.pptx, .ppt), PNG, JPEG,
  CSV and TXT. Other types are refused ("Allowed: PDF, Word, Excel, PowerPoint, PNG, JPEG, CSV, TXT").
  Macro-enabled Office files are not accepted.
- **Content must match the name.** A file whose content does not match its extension is refused ("The file
  content does not match its extension"). Empty files are refused.
- **Size limit:** set by the administrator (25 MB per file in the standard installation).
- **Malware scanning:** every file is scanned before it is stored. A file the scanner rejects is not stored ("The
  file was rejected by the malware scanner") and the security team is alerted. If no scanner is available,
  uploads are switched off ("Uploads are disabled until a malware scanner is configured").
- Some screens have their own rules, which their chapters describe: uploads for **Imports** take only .csv or
  .xlsx files based on the template, and property photos take only PNG or JPEG within the limits PCSO sets.

You can open only attachments of documents you are allowed to see, and every download is recorded.

### Amounts and dates

- **Amounts** are shown in Philippine pesos with the peso sign, thousands separators and two decimals, for example
  ₱12,500.00. Amounts in another currency show that currency. FAS does all calculations itself; what you see is
  the stored figure.
- **Dates** are shown as year-month-day, for example 2026-10-29. Dates and times are Philippine time; a date and
  time is shown, for example, as 2026-10-29 14:05. Date fields open a calendar picker; business dates start at
  today's Philippine date, which you can change.

### Error messages

When FAS cannot do what you asked, it shows a red message box at the top of the page or dialog. Read it: it says
what is wrong, and for a form it lists each field or rule that failed. Nothing is saved when an error is shown.

| The message says | What it means | What to do |
|---|---|---|
| A rule or a list of fields (for example "A reason is required") | Something is missing or not allowed by a business rule | Correct the fields or the document and try again |
| "The record was changed by someone else. Reload and try again." | Someone saved the same record after you opened it | Reload the page, check their change, and redo yours |
| "Your roles do not allow this: …" (followed by what the action allows, for example "Your roles do not allow this: approve journal entries and reversals.") or "Access denied" | Your roles do not allow this action | Ask your Security Administrator if you need it |
| "Only the … may do this." (for example "Only the preparer of this budget proposal may do this.") | The action is reserved to a particular person on this document | Ask that person to do it |
| "… not found" | The record no longer exists or you may not see it | Refresh the list; ask the owner of the record |
| "An unexpected error occurred. Quote the correlation ID when reporting it." | A fault in the system | Report it to the helpdesk |
| "Your session has ended. Signing you in again…" | Your session timed out | Sign in again and redo the unsaved work |

Most messages end with "(ref …)" and a reference number. When you report a problem to the helpdesk, quote this
reference: it lets them find exactly what happened.

### Maker-checker and document stages

FAS follows the maker-checker principle: the person who prepares a document (the maker) is never the person who
approves it (the checker). Every document that changes the books, the budget, the master files or the settings is
approved by at least one other person who holds the approval authority for it, through the workflow set up for
that kind of document. Some documents need more than one level, depending on the amount or the fund; one person
can act on only one level of a document. Workflows themselves are changed only through an approved new version,
and a document keeps the workflow version it started with.

Each module has its own statuses, but every document's history is shown in one shared set of stages:

| Stage | Meaning |
|---|---|
| **Draft** | Being prepared by the maker. It can be changed, and has no effect on the books yet. |
| **Submitted** | Sent by the maker for checking or approval. |
| **Pending approval** | Waiting for an approver's decision in **Approvals**. Cancellation requests for approved documents also wait here. |
| **Approved** | All approval levels are complete. |
| **Posted** | The document's accounting entry is in the ledger. |
| **Returned for correction** | An approver sent it back with a reason; the maker corrects it and submits it again. |
| **Rejected** | An approver refused it. This is final. |
| **Cancelled** | Stopped before taking effect (a draft cancelled or an approval withdrawn), or cancelled through an approved cancellation. |
| **Reversed** | A posted document whose effect was undone by an approved reversal entry. The original stays on record. |

The usual path is Draft, then Submitted and Pending approval, then Approved and Posted. FAS never deletes a
document that has taken effect: it is cancelled or reversed, with a reason, and both the original and its
reversal stay in the history.
