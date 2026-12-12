# 4. Payables

The Payables area is where PCSO records what it owes and gets it ready for payment. Offices ask for payment with a
Request for Payment, Accounts Payable enters supplier invoices and matches them with the purchase order and the
accepted deliveries, and disbursement vouchers are prepared, checked against the budget and approved before Treasury
pays them. The area also keeps the supplier master and the monthly schedules of prepaid and accrued expenses. Its
users are AP clerks, accountants, the Department Manager (AP), the Chief Accountant and Controller, supplier
maintenance staff and their approvers, and requesting offices.

All approvals in this chapter are made in **Approvals** (see chapter 1). No one can approve a document they prepared
themselves. Each document's **Show history** button shows its stages and decisions (see chapter 1).

## Accounts payable

This screen holds the disbursement vouchers per fund, the supplier invoices with their three-way match, and the
payables reports. Anyone whose role lets them read vouchers can open it: AP clerks, accountants, the Department
Manager (AP), the Chief Accountant, the Controller, check preparers, check signatories, disbursing officers, petty
cash custodians and auditors. Only AP clerks prepare vouchers and invoices. The screen has seven tabs: **Vouchers**,
**Supplier invoices**, **Match exceptions**, **Billing age**, **Aging**, **Supplier ledger** and **BIR 2307**.

### The Vouchers tab

The table lists the vouchers with **Number**, **Date**, **Payee**, **Fund**, **Particulars**, **Gross**, **Net** and
**Status**. A voucher has no number until it is submitted; until then it shows **(draft)**. Use the **Status** filter
to narrow the list (draft, pending approval, approved, paid, cancel pending, cancelled, rejected). Click a row to open
the voucher.

### Prepare a disbursement voucher

Use this for a payment that does not come from a matched supplier invoice. A voucher for a purchase order is prepared
from its invoice instead (see "Prepare the voucher of an approved invoice" below). A voucher for an approved Request
for Payment is prepared from the request (see "Payment requests").

1. On the **Vouchers** tab, choose **New voucher**. The **New disbursement voucher** dialog opens.
2. Choose the **Fund**, the **Office charged** and the **Payee (supplier)**. Only active suppliers are offered.
3. Check the **Voucher date** (today by default).
4. Enter the **Particulars**: what the payment is for, up to 2,000 characters.
5. Under **Billings (supplier invoices)**, enter each billing being paid: **Invoice no.**, **Date**, **Description**
   and **Amount**. Choose **Add billing** for more than one; one voucher can pay several billings.
6. Under **Charged to (accounts)**, enter each charge: **Account**, **Description** and **Amount**. Choose
   **Add charge** for more lines. Use **×** to remove a billing or a charge.
7. Choose **Save draft**.

The voucher opens as a draft. You can change it with **Edit** (the dialog is then called **Edit draft voucher**) as
long as it is a draft and you prepared it.

> **Note:** The billings and the charges must total the same amount; the editor warns you while they differ, and
> saving is refused. Each charge must use an active detail account that is not a control account. Amounts are in
> pesos and centavos and must be positive. The payee must be an active supplier.

### Check the taxes and the budget, then submit

When you open a draft voucher, the system shows what submission will compute:

- **Withholding** lines: each tax withheld, its rate, the base and the amount. Taxes come from the approved
  withholding tax table and the supplier's tax category in the supplier master. A supplier with no tax category has
  nothing withheld.
- The totals: **Gross**, **tax** and **net** (what the payee receives).
- **Budget check**: for each charge, the amount and what is available in the budget of that fund, office and
  account, and whether the budget is under soft or hard control. A line may instead say it is not budget-controlled,
  or that it was charged to the budget when the goods were accepted. Lines that exceed the budget are shown in red.

To submit:

1. If a line exceeds a soft-controlled budget, enter the **Reason for exceeding the budget (soft control)**.
2. Choose **Submit for approval**.

On submission the voucher gets its number from the fund's voucher series, its taxes are fixed, and it goes to the
**Voucher approval** step, taken by the Chief Accountant or the Controller in **Approvals**. Its status becomes
**pending approval**.

> **Note:** Submission is refused when:
> - a line exceeds a soft-controlled budget and no reason is given;
> - a line has no budget, or the budget cannot be checked;
> - the supplier has a tax category but no withholding tax table is approved for the voucher date (the administrator
>   sets the table);
> - the supplier's tax category is not in the approved withholding tax table. FAS does not treat an unknown
>   category as exempt: the message asks you to correct the supplier's tax category, or clear it if the supplier is
>   exempt, before submitting (see "Change a supplier's details or status" below);
> - the voucher breaks one of the validation rules PCSO has set up (see the Administration chapter).
>
> Accounts that PCSO has declared not budget-controlled (for example advances to officers and employees) are set by
> the administrator.

### Request a budget override for a voucher

If a line exceeds a **hard**-controlled budget, the voucher shows a warning that approval will be refused unless a
budget override for this voucher is approved. The voucher needs its number first, so submit it (the warning says so
while it is still an unnumbered draft); then:

1. Open the voucher. Under the warning, choose **Request budget override…**.
2. In the **Request budget override** dialog, choose the **Budget line** that is short. Lines over the budget are
   offered first, each with the amount it is short by.
3. Check the **Amount beyond the budget**. It starts at the shortfall; you may change it.
4. Enter **Why the budget must be exceeded** (required).
5. Choose **Submit for approval**.

The request goes to its approvers in **Approvals** and is listed on **Budget** › **Overrides**. Once approved, it
lets this voucher's charge to that budget line go beyond what is available, by up to the amount asked, once; the
voucher's own approval can then go through.

Only users whose role lets them request budget overrides (for example AP clerks and accountants) see the button.
Others see "Ask the accounting staff to request a budget override for this document (Budget › Overrides)." The
override can also be requested from **Budget** › **Overrides** (see the Budget and reports chapter).

### What happens on approval, return or rejection

- **Approved:** the budget of each charge moves to actual, and the voucher posts to the books: each charge is
  debited, each tax withheld is credited, and the net amount is credited to the supplier's payable account. The
  status becomes **approved** and the approval date shows under the title. Approval is refused if the supplier is no
  longer active.
- **Returned:** the voucher goes back to you as a draft and keeps its number. The approver's reason shows at the top
  of the voucher. Correct it and submit again.
- **Rejected:** the voucher is closed with the reason shown, and its number is voided.

The voucher becomes **paid** when Treasury releases the check or pays it in cash (see the Treasury chapter). The
dialog then shows the payment date.

### Cancel a voucher

- **A draft:** open it and choose **Cancel draft**. Give a reason in the **Cancel voucher** dialog and confirm with
  **Cancel draft**. If the draft already had a number (a returned voucher), the number is voided.
- **An approved voucher not yet paid:** open it and choose **Request cancellation**. Give a reason and confirm with
  **Request cancellation**. The status becomes **cancel pending** and the request goes to **Voucher approval** in
  **Approvals**. When approved, the voucher's entries are reversed, its budget is released and its number is voided;
  the status becomes **cancelled**. If the cancellation is refused, the voucher returns to **approved**.

When a voucher that came from a supplier invoice or a Request for Payment is cancelled or rejected, that invoice or
request can be vouchered again.

> **Note:** Only the voucher's preparer sees **Cancel draft**. **Request cancellation** is offered to any AP clerk
> (anyone who may prepare vouchers), not only the preparer, so a voucher is never stranded when its preparer has
> left; the cancellation still needs approval. A cancellation is refused while a check or cash payment of the
> voucher is in progress; cancel that payment first in Treasury.

### Print a voucher or a transmittal slip

- Open a voucher and choose **Print DV** to print the Disbursement Voucher in PCSO's approved layout (see chapter 1
  for printing).
- To send vouchers to another office, choose **Transmittal slip** on the **Vouchers** tab. In the **Transmittal
  slip** dialog:
  1. Enter **To (receiving office)** and the **Purpose** (default "For payment").
  2. Use the dialog's own **Status** filter (it starts at **approved**; choose **Any** for every status) and the
     paging under its table to find the vouchers. Every numbered voucher can be chosen, whatever the table behind
     the dialog shows.
  3. Tick the vouchers to send. Your choice is kept when you change the filter or the page; the dialog shows how
     many vouchers are chosen.
  4. Choose **Print slip**.

### The Supplier invoices tab

This tab lists the supplier invoices entered against purchase orders, with **Invoice**, **Date**, **Supplier**,
**PO**, **Amount**, **Match** (matched or exceptions), **Status** and **Voucher**. Filter by **Status** (draft,
pending approval, approved, vouchered, paid, rejected, cancelled). Click a row to open the invoice.

An invoice is matched with its purchase order and the deliveries accepted on it (the three-way match). A matched
invoice goes to the Department Manager (AP). The approval posts the AP clearing entry, and the voucher is then
prepared from the invoice without charging the budget again.

### Enter a supplier invoice for a purchase order

1. On the **Supplier invoices** tab, choose **New invoice from a PO**. The dialog **Purchase orders with deliveries
   to invoice** lists every PO that has accepted deliveries not yet invoiced, with the value still open
   (**Accepted, not invoiced**).
2. Choose **Enter invoice** on the PO. The **New supplier invoice** dialog opens, filled in from the PO.
3. Enter the **Supplier's invoice no.**, the **Invoice date**, the date it was **Received by PCSO**, and the **Total
   stated on the invoice**. Add **Remarks** if needed.
4. Under **Invoiced lines**, each PO line shows what was **Ordered**, **Accepted**, **Invoiced before** and the **PO
   price**. Lines with something accepted and not yet invoiced are ticked, with that quantity at the PO price. Untick
   lines the invoice does not cover, and change the **Quantity**, **Unit price** or **Discount** to what the invoice
   states.
5. Check the **Lines total**. If it differs from the stated total, the screen tells you the match will report it
   unless the approved tolerance allows it.
6. Choose **Save and match**.

The invoice opens with the match result. Its title shows **matched** or **exceptions**.

> **Note:** The same invoice number of the same supplier cannot be entered twice. The received date cannot be in the
> future. A PO line can appear only once on an invoice.

### Read the match result and correct it

The invoice shows, per line, the **Quantity**, the **Invoiced price** and **PO price**, the **Deliveries matched**
(inspection and acceptance report and delivery receipt numbers), the **Received value**, the **Variance**, the
**Discount** and the **Payable**, then the received and payable totals.

When the invoice does not match, a red box **Does not match:** lists each exception:

- **Not received**: the quantity invoiced is more than was accepted and not yet invoiced.
- **Price differs from PO**: the invoiced price is outside the approved price tolerance.
- **Total does not agree**: the stated total differs from the lines by more than the tolerance.
- **Discount too large**: a line's discount is not less than the line amount.
- **Supplier not active**: the supplier is on hold, blocked or inactive.

To correct a draft you prepared, choose **Edit** (dialog **Edit invoice …**) and save again, or, if more deliveries
have since been accepted, choose **Match again**. To drop the invoice, choose **Cancel draft** and give a reason.

> **Note:** The tolerances for price and total differences are set by the administrator. With no tolerance set,
> prices must equal the PO's and the totals must agree. Quantities above what was accepted are never tolerated.

### Submit an invoice to the Department Manager

1. Open a matched draft invoice.
2. If an invoiced price is above the PO price (within the tolerance), you may be asked for a **Reason if the price
   increase exceeds a soft-controlled budget**. Fill it in when it applies.
3. Choose **Submit to the Department Manager**.

The button is available only when the invoice is matched; submission runs the match once more and is refused if it no
longer matches. The invoice goes to the **Department Manager approval** step in **Approvals** and becomes **pending
approval**.

On approval the invoice posts the AP clearing entry: the value of the matched deliveries is cleared from goods
received not invoiced, and the amount payable is credited to AP clearing for the supplier. A tolerated price
difference is posted as a price variance and adjusts the PO line's budget; a purchase discount is posted as a
discount and released from the budget. The status becomes **approved**. If returned, the invoice comes back to you as
a draft with the reason shown; if rejected, it is closed.

### Assess a late-delivery penalty

An approved, vouchered or paid invoice shows a **Late-delivery penalty** section. It states the approved rule (the
percentage of the late delivery's value charged per day after the grace days, and the most that can be charged) and
a table per delivery: **Delivery**, **Due**, **Delivered**, **Days late**, **Value** and **Penalty**, then the
**Computed penalty**.

If the invoice is **approved** and deliveries were late:

1. Enter the **Final penalty**. Leave it blank to use the computed amount.
2. If the final amount differs from the computed one, enter the **Reason (if it differs)**.
3. Choose **Submit penalty for approval**.

The penalty goes to the Department Manager (AP) in **Approvals**. Its status and final amount then show in the
section. If it is returned or rejected, propose it again.

> **Note:** The final penalty is from zero up to the invoice amount. The voucher cannot be prepared while a computed
> penalty has not been submitted or is still awaiting approval. When no penalty rule has been approved, the section
> says so and no penalty is computed; the rule (rate per day, grace days and cap) is set by the administrator.

### Prepare the voucher of an approved invoice

1. Open an approved invoice and choose **Prepare voucher**.
2. Check the **Voucher date** and, if you wish, enter **Particulars (optional)**. Without particulars, the voucher
   says it pays the invoice for the PO.
3. Choose **Submit voucher**.

The voucher is created and submitted for approval in one step. It has one billing (the invoice) and one line per
invoice line, clearing the AP clearing account. An approved penalty is withheld from the payment and credited to the
penalty income account. The invoice becomes **vouchered** and shows a link to the voucher. On the voucher, a note says
it pays a matched supplier invoice (with **open the match**) and that the budget is not charged again. When the
voucher is paid, the invoice becomes **paid**.

> **Note:** A voucher prepared from an invoice cannot be edited. If it is wrong, cancel it (after it is returned to
> you, with **Cancel draft**; or, once approved, with **Request cancellation**) and prepare it again from the
> invoice.

### Reports on this screen

Each report tab works with an **As of** date (today by default) or another filter shown on the tab. Use the
browser's print or **Ad hoc reports** (see the Budget and reports chapter) when you need a file.

- **Match exceptions**: two lists as of the date. **Invoices that do not match** shows the unmatched draft invoices
  with the date received, days waiting, stated total and the exceptions; click one to open it. **Received and not
  invoiced** shows accepted deliveries (PO, inspection and acceptance report, delivery receipt, item, quantity, value)
  that no submitted invoice covers yet, with their age in days.
- **Billing age**: every supplier invoice not yet paid, with invoice and received dates, the days since PCSO received
  it, its status and match, and the amount.
- **Aging**: approved, unpaid vouchers by days since the voucher date, with totals per age bracket at the top (0-30,
  31-60, 61-90 and over 90 days). Shows supplier, voucher, date, fund, days, bracket and unpaid net amount.
- **Supplier ledger**: choose a **Supplier** to see its approved, paid, cancel-pending and cancelled vouchers with
  gross, withheld, net and the date paid. Confirmation letters are prepared, sent and followed up
  on **Supplier confirmations** (below).
- **BIR 2307**: see the next task.

### Issue BIR Form 2307 and 2306 certificates

1. On the **BIR 2307** tab, choose the **Form**: **BIR Form 2307** for creditable tax withheld (expanded and business
   tax), or **BIR Form 2306** for final tax withheld (tax codes the tax table marks as final). Set the **Year** and the
   **Quarter** (Q1 to Q4).
2. The table lists each payee from whom tax was withheld in the quarter, with **TIN**, **Income payments** and **Tax
   withheld**.
3. Choose **Certificate** on a payee. The Certificate of Creditable Tax Withheld at Source opens as BIR Form 2307
   (January 2018 ENCS), in the approved template under **Administration › Document templates**. It shows the
   period, the payee and PCSO as payor with their TINs in the form's boxes, and per tax code the income payments of
   each month of the quarter, their total and the tax withheld.
4. Read the notes above the form (for example, a payee without a TIN, or that ZIP codes and foreign addresses must be
   filled in by hand), then choose **Print**. The first copy of a payee's certificate for a quarter is marked
   **ORIGINAL**; opening it again prints a reprint, numbered. Both forms print on the BIR's own form, January 2018
   (ENCS), with the figures in its boxes. 

> **Note:** Only vouchers dated in the quarter and approved (paid or not) count; drafts, rejected and cancelled
> vouchers do not. PCSO's own details as withholding agent (TIN, registered name, address and signatory) are set by
> the administrator; until they are, the certificate cannot be produced. Until a BIR Form 2307 template is approved,
> the certificate cannot be printed either; a sample of the form is supplied with the system.

## AP ledger and GL postings

**Accounts payable > AP ledger and GL postings** (TOR 14.1, 14.2) shows what the payables documents posted to the
general ledger. Vouchers, matched invoices, expense schedules, voucher cancellations, checks and cash payments post the
moment they are approved or issued; this screen proves it day by day.

### Read the AP ledger by day

1. Open **AP ledger by day** and set **From** and **To**, a **Fund** if needed, and **Report by** to cover the offices
   under one unit.
2. Each day shows the debits and credits to the payables control and clearing accounts, the AP ledger (lines naming a
   supplier) and the general ledger movement of the same accounts. A difference means a posting names no supplier; such
   lines are highlighted.
3. Click a journal number or source document to open it. **Export CSV** saves the lines.

### Review the daily posting proof

1. A nightly job proves each day after it ends. To prove a day now, open **Daily posting proof**, pick the day and
   click **Run now**.
2. Click a day to see its figures and anything found: a document finalised without a posted journal, a journal whose
   amount differs from its document, or a posting that names no supplier.
3. Click **Mark reviewed**, with a note of what was found when the day does not agree. The reviewer must be someone
   other than the person who ran the proof. The bell reminds reviewers of days that do not agree or are not reviewed
   within the days set in **ap.daily-posting-review-days**.

### Print the summary of GL postings

1. Open **Summary of GL postings** and set the period, **Fund**, **Source** (payables documents, or every module) and
   **Report by**.
2. Totals are listed by GL account (debit, credit, net), by day and by source document, with the journals below.
3. Click **Print** to print it through its approved template (a built-in placeholder format until PCSO approves one), or **Export CSV**.

## Supplier confirmations

**Accounts payable > Supplier confirmations** (TOR 14.3) prepares numbered letters asking suppliers to confirm the
balance PCSO owes them per its books, sends them by e-mail or print, and keeps the replies. It works out of the box:
until PCSO approves its own letter under **Administration › Document templates**, letters print in a built-in
placeholder format marked "Placeholder format — PCSO may replace it under Document templates", and the first batch
creates the number series **AP_CONFIRMATION** with the placeholder format CL-{YYYY}-{SEQ:5}, restarting each year,
which an administrator may change under **Settings** (CL-096).

### Prepare and send letters

1. Click **Prepare letters** and set **Balance as of**.
2. Choose **Every supplier with a balance of at least** an amount, or **Chosen suppliers**. The list shows each balance
   per books, the open items (unpaid vouchers and invoices not yet vouchered) and any difference from the payables
   records.
3. Leave **E-mail each letter's private link** ticked to send them now, or untick it to print them. Click **Prepare**.
4. From a letter in the register, **E-mail the link** sends it again or to another address, **Print letter** prints it
   with its link and QR code, and **Mark sent (printed)** records a letter sent by mail.

### Record replies and follow up differences

1. A supplier who opens the link sees the balance and open items and either agrees or gives its own balance with an
   explanation; the reply is recorded at once.
2. For a reply received another way, fill **Record a reply**: agrees or another balance, how and when received, who
   replied and the supplier's reference.
3. Disputed letters show **Disputed, to follow up** and are on the bell. Investigate, write how it was resolved and
   click **Mark resolved**.
4. Letters unanswered after **ap.confirmation-second-request-days** show **Second request due**; a morning job e-mails
   them again, or click **Send second requests**.
5. Filter the register by status and dates and use **Export CSV** for the auditors.

## Payment requests

An office uses a Request for Payment to ask Accounts Payable to pay a payee: the charges with how each amount was
computed, the supplier's billings and the scanned supporting documents. Once the department approves it, an AP clerk
prepares the voucher. Requisitioners and AP clerks can create requests. Users who may read all requests (AP clerks,
the Department Manager (AP), the Chief Accountant and auditors) see everyone's; a requester sees only their own. The
table shows **Number**, **Date**, **Office**, **Payee**, **Purpose**, **Amount**, **Status** and **Voucher**; filter
by **Status** (draft, pending approval, approved, vouchered, rejected, cancelled).

### Prepare a Request for Payment

1. Choose **New request**. The **New Request for Payment** dialog opens.
2. Choose the **Fund**, the **Requesting office** and the **Payee** (active suppliers only), and check the **Date**.
3. Enter the **Purpose**.
4. Under **Charges, with how each amount was computed**, enter for each charge the **Account**, a **Description**,
   the **Computation** (for example "3 days x 1,500") and the **Amount**. Use **Add charge** for more.
5. Under **Supplier billings**, enter each **Invoice / SOA no.**, its **Date** and the **Billing amount**. Use **Add
   billing** for more.
6. Choose **Save draft**.

If the payment is for a purchase order, name it in **Purchase order (optional)** before you enter the charges.
Approved, partly delivered and fully delivered purchase orders are offered; once a payee is chosen, only that
payee's purchase orders are offered. Choose **Fill charges from the PO** to fill the charges from the PO's lines
(what was delivered, or what was ordered if nothing is delivered yet, at the PO price, with the computation filled
in). This also sets the payee and the fund from the PO. Check and change the charges as needed. If your role
cannot list purchase orders, the field says "Purchase orders cannot be listed with your access."

### Attach documents and submit

1. Open your draft request. Choose **Attach a scanned document** and pick the file. Repeat for each document; they
   are listed under **Supporting documents**.
2. Choose **Submit for approval**.

The request gets its number and goes to the **Department approval** step in **Approvals** (the Department Manager
(AP) by default). While it is a draft you can still **Edit** it or **Cancel request** (a reason is required).

> **Note:** Submission is refused until the request has at least one billing and at least one attached document.
> When billings are entered, they must total the same as the charges. Charges must use active detail accounts that
> are not control accounts.

What happens next:

- **Approved:** the status becomes **approved**.
- **Returned:** it comes back to you as a draft, keeping its number, with the reason shown.
- **Rejected:** it is closed and its number is voided.

### Prepare the voucher of an approved request

1. An AP clerk opens the approved request and chooses **Prepare voucher**.
2. A draft voucher is created with today's date, the request's fund, office, payee, billings and charges (each
   charge's description includes its computation), and particulars starting with the request number and purpose. The
   request becomes **vouchered** and links to the voucher.
3. Open the voucher (the link in the request, or **Accounts payable › Vouchers**), review it, and submit it as
   described in "Check the taxes and the budget, then submit".

If that voucher is cancelled or rejected, the request returns to **approved** and can be vouchered again.

## Prepaid and accrued

This screen (title **Prepaid and accrued expenses**) keeps schedules that spread an expense evenly over months.
A **prepaid** schedule expenses an amount paid in advance (insurance, rent, subscriptions) month by month; what is
left is the unexpired prepayment. An **accrued** schedule recognizes, month by month, an expense incurred but not yet
billed; the vouchers that pay it are recorded against it, and what is left is the accrued expense still unpaid.
Accountants prepare schedules; the Chief Accountant approves them. AP clerks, the Controller and auditors can view
them.

The screen shows two tables, **Schedule of prepaid expenses** and **Schedule of accrued expenses**, as of the **As
of** date and for the chosen **Fund** (or all). Each row shows the **Description**, **Fund · office**, **Accounts**
(balance account / expense account), **Months** (first month and number of months), **Amount**, **Recognized**,
**Settled** (accrued only), the balance (**Unexpired** or **Unpaid**), the **Next** month to post and the **Status**
(pending approval, active, completed, rejected). Each table ends with a total.

### Create a schedule

1. Choose **New schedule**.
2. Choose the **Kind** (**Prepaid** or **Accrued**), the **Fund** and the **Office charged**. If the schedule is
   for one supplier (for example the insurer or the lessor), choose it in **Supplier (optional)**; the supplier's
   name then shows under the description in the schedule tables.
3. Enter the **Description** and, if any, the **Reference (contract, policy, voucher)**.
4. Choose the **Prepaid asset account** (for a prepaid) or the **Accrued liability account** (for an accrual), and
   the **Expense account**.
5. Enter the **Total amount**, the **First month** and the number of **Months**.
6. Choose **Submit for approval**.

The amount is split equally per month; the last month takes the rounding difference. The schedule goes to the
**Chief Accountant approval** step in **Approvals**. Once approved it becomes **active**; if it is returned or
rejected it becomes **rejected**, and you create a new one.

> **Note:** Months run from 1 to 120, and the amount must be at least one centavo a month. The balance account must be
> an asset account for a prepaid and a liability account for an accrual; the expense account must be an expense
> account.

### Post the monthly entries

Each month of an active schedule posts once the month has ended, dated the month's last day: debit the expense,
credit the prepaid asset (or the accrued liability). The system does this every day by itself. To post at once,
choose **Post ended months**; the screen reports how many months were posted and for how much. A month whose period is
closed waits and is listed with the reason; it posts on a later run once the period allows it. When every month has
posted, the schedule becomes **completed**.

Click a schedule to see its months (**#**, **Month**, **Amount**, and **Entry**: posted or not yet) and its
recognized, settled and balance amounts.

### Record a settlement of an accrued expense

1. Open an active or completed accrued schedule.
2. Choose the **Voucher that pays it** (approved or paid vouchers) and enter the **Amount settled**.
3. Choose **Record settlement**.

> **Note:** The voucher must be approved or paid, must pay the schedule's supplier (when the schedule names one), and
> must have a line charged to the schedule's accrued liability account. The amount cannot exceed what is left of the
> accrual nor what the voucher charged to that account. A voucher can be recorded only once against a schedule.

## Suppliers

The supplier master is shared by procurement, payables and property. Everyone who works with suppliers can view it.
Supplier maintenance staff propose new suppliers and every change (details, bank accounts, status); a supplier
approver, who must be someone else, approves them in **Approvals**. Nothing takes effect until approved.

Search with **Name, code or TIN** and filter by **Status** (active, on hold, blocked, inactive). The table shows
**Code**, **Name** (with the trade name below), **TIN**, **Type**, **VAT** and **Status**; a supplier with a request
waiting shows **change pending**. A note above the table counts the supplier changes awaiting approval. To load many
suppliers at once, use **Imports** (see the Administration chapter).

### Add a supplier

1. Choose **New supplier**.
2. Enter the **Code**, the **Registered name** and, if any, the **Trade name**. Choose the **Type**.
3. Enter the **TIN and branch code** (for example 123-456-789-00000) and choose the **VAT status** (**VAT-registered**,
   **Non-VAT** or **Exempt**).
4. Enter the **Address**, **Contact person**, **Email**, **Phone** and **Fax**.
5. Enter the **Payment terms (days)** and choose the **Account group** (**Regular** or **One-time**).
6. Enter the **Tax category** (it decides the taxes withheld on vouchers) and, if the supplier's payables are kept in
   a particular account, the **Reconciliation (control) account**.
7. Enter the **PhilGEPS registration no.**, if any.
8. Enter the **Reason** and choose **Submit for approval**.

> **Note:** The code is 2 to 30 characters: letters, digits, "_" and "-". A TIN (9 digits, optionally with a 3- or
> 5-digit branch code) is required except for foreign suppliers, and two suppliers cannot share a TIN and branch code.
> An email address, a phone or fax number, the address, the contact person and payment terms of 0 to 365 days are
> required. The reconciliation account must be an active control account. Enter the tax category exactly as it appears in
> the withholding tax table set by the administrator; leave it empty for a supplier that is exempt. A category that is not
> in the table is not taken as exempt: vouchers for the supplier are refused at submission until the category is
> corrected. Validation rules set by PCSO also apply.

### Change a supplier's details or status

1. Click the supplier. The dialog shows its details, **Bank accounts** and **Change history**.
2. Choose **Change details** to correct the details (the code cannot be changed), or choose **Put on hold**,
   **Block**, **Deactivate** or **Reactivate** to change its status.
3. Give the reason and choose **Submit for approval**.

> **Note:** A supplier can have only one change waiting at a time; until it is decided, the change buttons are hidden
> and a note says so. Vouchers, payment requests and matched invoices need an active supplier; an approval of a voucher
> for a supplier that is no longer active is refused.

### Add or retire a bank account

1. In the supplier's dialog, choose **Add bank account**.
2. Enter the **Bank**, **Branch**, **Account name** and **Account number**, and the **Reason / supporting document**.
3. Choose **Submit for approval**.

To stop using an account, choose **Retire** on its row, give the reason and choose **Submit for approval**. Retired
accounts stay in the list, greyed, marked **retired**.

> **Note:** The account number is 4 to 40 letters or digits. Bank detail changes are a common fraud route: as the
> screen reminds you, the approver should confirm them with the supplier through a known contact.

### See a full bank account number

Account numbers are always shown masked. Users allowed to see full bank account numbers (the Treasurer, by default)
see a **Reveal** button next to the number; **Hide** masks it again. Every reveal is recorded in the audit log, and an
attempt by someone without that right is refused and reported to the security administrators.
