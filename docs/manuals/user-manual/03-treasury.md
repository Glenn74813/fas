# 3. Treasury

The Treasury area covers the money PCSO holds and moves: orders of payment and official receipts at the
collection counter, deposits, bank accounts and transfers between them, checks for approved vouchers, bank
reconciliation and petty cash. It is used by collecting officers, cashiers, treasury officers, check preparers,
check signatories, disbursing officers, bank reconcilers, petty cash custodians and the Treasurer, who approves
the sensitive steps. Every receipt, deposit, transfer, check and cash payment posts to the ledger as it happens,
using the accounts set in Accounting's posting rules.

The menu section **Treasury** has four items: **Cash management**, **Checks**, **Bank reconciliation** and
**Petty cash**. You see only the items and tabs your role allows.

## Cash management

This screen handles orders of payment, collection at the counter, deposits, bank accounts and fund transfers. It
has up to five tabs, depending on your role:

- **Orders of payment**: for Collecting / Billing Officers, and read-only for anyone who may view cash reports.
- **Cashier**: for Cashiers.
- **Deposits and register**: for Cashiers (to record deposits), and read-only for anyone who may view cash reports.
- **Bank accounts**: for anyone who may view bank accounts. Treasury Officers can also request new accounts and
  closures.
- **Fund transfers**: for Treasury Officers (to request transfers), and read-only for anyone who may view cash
  reports.

Before the first collection, the administrator must set up the number series for orders of payment, official
receipts and deposit slips under **Document numbering**. Accounting must also set up the natures of collection
as posting rules (see **Posting rules** in chapter 2). Until then, the **New order of payment** dialog warns that
there are no natures of collection yet.

### Issue an order of payment

1. Open **Treasury › Cash management** and choose the **Orders of payment** tab.
2. Choose **New order of payment**.
3. Choose the **Fund** and the **Collecting office**.
4. Enter the **Payor name** (required). If you have them, enter the **Payor address**, the **Payor TIN**, the **Payor
   e-mail address** (the receipt is e-mailed there as an electronic invoice) and a **Reference**.
5. For each charge, choose the **Nature of collection** and enter the **Particulars** and the **Amount**. Use
   **Add charge** for more lines, or **×** to remove one. The total shows below the lines.
6. Choose **Issue**.

The order gets the next number in its series (by fund and office) and the status **open**. Give the number to the
payor, who takes it to the cashier.

> **Note:** A fund must be active and an office must be chosen. Each line needs a nature of collection that has an
> approved posting rule and a positive amount in pesos and centavos. You need at least one charge.

### Find an order of payment

The **Orders of payment** tab lists the orders of the last 30 days, with their **Number**, **Date**, **Payor**,
**Fund**, **Charges**, **Amount** and **Status**. Use the **Status** filter (**Any**, **Open**, **Paid**,
**Cancelled**) to narrow the list.

### Cancel an order of payment

1. On the **Orders of payment** tab, find the open order and choose **Cancel**.
2. Enter the reason and choose **Cancel order**.

Only unpaid (open) orders can be cancelled. The number stays on record with the status **cancelled**. An order that
has been paid cannot be cancelled here. Cancel its receipt instead (below), which opens the order again.

### Collect a payment and issue the official receipt

1. Open the **Cashier** tab.
2. Type the **Order of payment number** and press Enter or choose **Find**. The order shows its number, payor,
   amount, status and charges.
3. If the order is open, record how the payor paid. For each payment, choose **Cash** or **Check** and enter the
   **Amount**. For a check, also enter the **Check no.**, the **Bank** and the **Check date**.
4. For a mixed payment, choose **Add payment** to add another line, for example ₱10,000.00 in cash and a check for
   ₱2,500.00. The line **Received … of …** shows how much you have entered against the order's total.
5. Choose **Issue receipt**.

The screen confirms, for example, "Receipt … issued to Demo Office Supplies Corp. for ₱12,500.00". Choose **Print (BIR
format)** to print it as an invoice with what the BIR requires and a QR code of its online copy. The receipt gets
the next number in its series. The order becomes **paid**. The collection posts to the ledger as undeposited
collections against the revenue account of each nature of collection. The receipt then appears under
**Undeposited receipts** on the same tab.

The receipt is also an electronic invoice (RMC 98-2026):
- it is queued for BIR EIS;
- if the order of payment has the **Payor e-mail address**, the payor is e-mailed a private link to it;
- choose **E-invoice** on the receipt's row to see the link, whether the e-mail went out and whether the payor opened
  it, and to **Send again** (to another address if needed);
- the BIR status is also shown there.

> **Note:** The person who issued the order of payment cannot collect it. The system refuses with "You issued this
> order of payment; another person must collect it". The payments must add up exactly to the order's amount. Every
> check payment needs its number, bank and date. Only an open order can be collected.

### Cancel an official receipt

1. On the **Cashier** tab, find the receipt under **Undeposited receipts** and choose **Cancel**.
2. Enter the reason and choose **Request cancellation**.

The receipt becomes **cancel pending**, and the Treasurer decides on it under **Approvals** (see chapter 1). If the
Treasurer approves, the receipt number stays on record as void, its journal is reversed, and the order of payment
opens again so that it can be collected anew. If the Treasurer refuses, the receipt returns to **issued**.

> **Note:** Only an undeposited receipt can be cancelled. The **Cancel** button disappears once a receipt is
> deposited. If the receipt is deposited while the cancellation is waiting, the approval is refused.

### Record a deposit

1. Open the **Deposits and register** tab. The **New deposit** section is at the top.
2. Choose the **Bank account**. Only active accounts are offered, each shown with its fund.
3. Check the **Deposit date**.
4. The undeposited receipts of that bank account's fund are listed. Tick the receipts you are depositing. The line
   below shows how many receipts you have chosen and their cash and check totals.
5. Choose **Record deposit**.

The deposit gets a deposit slip number. It posts cash in bank against undeposited collections, and the chosen
receipts now show the deposit slip number.

> **Note:** All the receipts must belong to the bank account's fund. A deposit cannot be dated in the future or
> before the date of any receipt in it. A closed bank account cannot take deposits.

### View the collections and deposits register

On the **Deposits and register** tab, under **Collections and deposits register**, set **From** and **To**. The
register shows:

- **Totals by fund**: for each fund, the **Cash**, **Checks**, **Collected**, **Deposited** and **Undeposited**
  amounts. Cancelled receipts are not counted.
- The receipts of the period, with their **Receipt**, **Date**, **Order**, **Payor**, **Fund**, **Cash**, **Check**
  and **Status** columns. A deposited receipt also shows its deposit slip number.
- **Deposits**: each deposit's **Deposit slip**, **Date**, **Bank account**, **Fund**, **Receipts** and **Amount**.

### Open a bank account

You need the Treasury Officer role.

1. Open the **Bank accounts** tab and choose **Open bank account**.
2. Enter the **Code** (for example HO-OPR-01), the **Bank**, the **Branch**, the **Account name** and the
   **Account number**, and choose the **Type** (**Current** or **Savings**).
3. Choose the **Fund** and the **Owning office**.
4. Enter the **GL cash-in-bank account**. This must be an active detail asset account used only by this bank
   account.
5. Enter the **Reason / authority**, for example the board resolution or the Treasurer's memo.
6. Choose **Submit for approval**.

The Treasurer approves the request under **Approvals**. Only then does the account appear in the list as
**active**. Until it is decided, the request is listed under **Awaiting approval** below the bank accounts, with
its **Code**, **Request** ("Open the account"), **Reason**, **Requested** and **Status**.

> **Note:** Codes are 2 to 30 characters (letters, digits, "_" and "-"). The account number must be 4 to 40
> letters or digits, and the same number cannot be registered twice at the same bank. The fund must be active. The
> GL account must be an active detail asset account. A code that already exists, or that already has a request
> waiting, is refused.

The list shows each account's **Code**, **Bank**, **Account**, **Type**, **Fund**, **Office**, **GL account** and
**Status**. Account numbers are masked. If your role allows (for example, the Treasurer), choose **Reveal** to see
the full number and **Hide** to mask it again. Every reveal is recorded in the audit trail.

### Close a bank account

1. Make sure the account holds nothing in the books. Its book balance (see **Checks** › **Cash position and
   booklets**) must be nil, and that balance includes checks issued but not yet presented. Transfer any balance to
   another account (see "Request a fund transfer" below) and wait for the outstanding checks to clear first.
2. On the **Bank accounts** tab, choose **Close** on the active account.
3. Enter the reason and choose **Request closing**.

The request is listed under **Awaiting approval** ("Close the account") until the Treasurer decides on it under
**Approvals**. The account and its history stay on record with the status **closed**. After that, it can no longer
take deposits, transfers or checks.

> **Note:** A closing request for an account that still has a book balance is refused, with a message giving the
> balance and asking you to transfer it or clear the outstanding checks before closing the account.

### Request a fund transfer

1. Open the **Fund transfers** tab and choose **Request transfer**.
2. In the **Request fund transfer** dialog, choose the **From** and **To** bank accounts. Only active accounts are
   offered.
3. Enter the **Amount** and the **Transfer date**. Optionally, enter a **Reference (e.g. bank advice no.)**.
4. Enter the **Purpose** (required).
5. Choose **Submit for approval**.

The transfer is listed as **pending approval** until the Treasurer decides on it under **Approvals**. Once it is
approved, it posts on the transfer date and shows **posted**. If it is refused or returned, it shows **rejected**,
and if it is withdrawn, it shows **withdrawn**.

When the two accounts belong to different funds, the dialog tells you that each fund's books still balance. The
transfer is booked as a transfer out of one fund and a transfer into the other, using the accounts Accounting has
set in the posting rules.

> **Note:** The two accounts must be different and both active, also at the moment of approval. The amount must be
> positive, in pesos and centavos.

The **Fund transfers** list shows each transfer's **Requested**, **Date**, **From**, **To**, **Amount**,
**Purpose** and **Status**.

### Reports on this screen

- **Collections and deposits register** (**Deposits and register** tab): receipts, deposits and totals by fund for
  a date range.
- **Orders of payment** list (last 30 days, filtered by status).
- The cash disbursement reports for petty cash and vouchers paid in cash are on the **Petty cash** screen and, for
  disbursing officers and others who may view cash reports, on the **Reports** tab of **Checks**. The check and
  cash-requirement reports are on the **Reports** tab of **Checks**.

This screen has no **Print** button. To print, use the printing described in chapter 1.

## Checks

This screen pays approved disbursement vouchers by check, or in cash through the disbursing officer. It also
controls check signing and release, cancellations, stale checks, check booklets and the treasury reports. Anyone
who may view checks can open it: check preparers, both check signatories, disbursing officers, accountants, bank
reconcilers, the Treasurer and auditors. It has four tabs: **Checks**, **To prepare**, **Cash position and
booklets** and **Reports**.

A check is never issued without sufficient funds. Before it is released, it needs a countersignature and the
principal signature, from two different people, neither of them the preparer.

### Register a check booklet

You need the Check Preparer role. A bank account needs a registered booklet before any check can be prepared on
it.

1. Open the **Cash position and booklets** tab and choose the **Bank account**.
2. Under the booklet list, enter the **First no.**, the **Last no.** and the **Digits** (the printed length of the
   number, 6 by default).
3. Choose **Register booklet**.

The booklet list shows each booklet's **From**, **To**, **Next** and **Status**. Numbers are used in order and are
never reused. When one booklet is used up, the next registered booklet is used.

> **Note:** The last number must not be less than the first. A booklet may hold up to 100,000 numbers, and the
> digits must be enough for the last number. A range that overlaps a booklet already registered for the account is
> refused.

### Prepare a check

1. Open the **To prepare** tab. It lists the approved vouchers that do not yet have a check, with their
   **Voucher**, **Date**, **Payee**, **Fund** and **Net payable**.
2. Choose **Prepare check** on the voucher.
3. In the **Prepare check for …** dialog, choose the **Bank account**. Only active accounts of the voucher's fund
   are offered.
4. Check the **Check date**. Each dialog (single check, batch and cash payment) has its own date, which starts at
   today; changing it in one dialog does not change the others.
5. Choose **Prepare**.

The check takes the next number of the account's booklet and gets the status **prepared**. It posts the payment
from the bank account against the supplier's payable. The voucher leaves the **To prepare** list.

> **Note:** The check is refused if the bank account's book balance does not cover the voucher's net amount. There
> is no override. The voucher must be approved and unpaid, and charged to the same fund as the bank account. A
> voucher can have only one check that is not cancelled. If no booklet is registered, the system asks you to
> register one first. Only one check is prepared at a time on a bank account, so two preparers never get the same
> number.

### Prepare checks in a batch

1. On the **To prepare** tab, tick two or more vouchers of the same fund.
2. Choose **Prepare checks for N selected**. If you have ticked vouchers of different funds, the button is not
   available, and the screen reminds you that a batch is paid from one bank account.
3. In the **Prepare N checks** dialog, choose the **Bank account** and check the **Check date**. The dialog lists
   the vouchers and their total.
4. Choose **Prepare**.

The checks are numbered consecutively in the order shown. The dialog lists the new check numbers and reminds you
that they now need their signatures. Choose **Close**. If any one voucher cannot be paid, for example because the
funds run short, no check in the batch is prepared.

### Pay a voucher in cash

You need the Disbursing Officer role.

1. On the **To prepare** tab, choose **Pay in cash** on the voucher.
2. In the **Pay … in cash** dialog, check the payee and amount, and the **Payment date**.
3. Enter **Received by**: the name of the person who received the cash.
4. Choose **Pay**.

The payment comes out of the fund's cash on hand and posts against the supplier's payable. The voucher becomes paid
and can no longer be paid by check.

> **Note:** The cash on hand of the fund must cover the net amount, and the payment date cannot be in the future.
> Which vouchers may be paid in cash, and up to what amount, is PCSO policy. The system enforces only the balance
> check.

### Sign a check

You need the Check Signatory (countersign) role or the Check Signatory (principal) role.

1. Open the **Checks** tab. Use the **Status** filter to show **prepared** or **partly signed** checks.
2. On the check, choose **Countersign** (first signature) or **Sign (principal)**.

The **Signatures** column shows ✓ for each signature given. After the first signature, the check is **partly
signed**. After both signatures, it is **available** for release. The two signatures can be given in either order.

> **Note:** The preparer of a check cannot sign it, and the two signatures must be given by different people. The
> buttons do not appear on checks you prepared. A check that is already signed at a level cannot be signed at that
> level again.

### Release a check

You need the Disbursing Officer role.

1. On the **Checks** tab, find the **available** check and choose **Release**.
2. In the **Release check …** dialog, enter **Received by**: the name of the person who collected the check. The
   payee and amount appear below the field.
3. Choose **Release**.

The check becomes **released**, with "to …" under its status. The voucher is marked paid. Only a fully signed check
can be released.

### Cancel a check

You need the Check Preparer role.

1. On the **Checks** tab, choose **Cancel** on a check that is **prepared**, **partly signed** or **available**.
2. Enter the reason and choose **Submit for approval**.

The check becomes **cancel pending**, and the Treasurer decides under **Approvals**. If the Treasurer approves, the
check is **cancelled**, its entry is reversed, and the voucher returns to **To prepare** so that it can be paid with
a new check. The cancelled check keeps its number. If the Treasurer refuses, the check returns to the status it had
before.

> **Note:** A released check cannot be cancelled. Tag it stale instead, once the stale period has passed.

### Tag a check stale

You need the Check Preparer role.

1. On the **Checks** tab, choose **Tag stale** on a **released** check.
2. Enter the reason and choose **Submit for approval**.

The check becomes **stale pending**, and the Treasurer decides under **Approvals**. If the Treasurer approves, the
check is **stale**, and its amount returns to the bank balance against the stale-checks account. If the Treasurer
refuses, it returns to **released**. To find the checks that are due, use the **Stale checks** report.

> **Note:** The stale period, the number of days after its date when an unencashed check may be tagged stale, is
> set by PCSO in **Configuration** and must be approved there first. Until then, tagging is refused. A check is also
> refused if its stale period has not yet passed, and the message gives the date from which it can be tagged.

### See the cash position and download the Positive Pay file

On the **Cash position and booklets** tab, choose the **Bank account**. Three figures appear:

- **Book balance**: the balance of the account's cash-in-bank account in the ledger.
- **Checks not yet released**: prepared, partly signed, available or cancel-pending checks.
- **Released, not yet stale**: released checks, including those waiting for stale approval.

If you have the Check Preparer role, you can download the Positive Pay file of the account:

1. Beside **Positive Pay file of checks dated**, set **From** and **To**. They start at 1 January of the current
   year and today.
2. Choose **Positive Pay file (generic CSV)**. The button is not available while a date is missing or **From** is
   after **To**.

The file holds the available and released checks of the account dated in that range. It lists the account
number, check number, check date, amount and payee, for the bank's Positive Pay check. It carries the full account
number, and every download is recorded in the audit trail. Each bank's own file format is still to be agreed with
the banks, so this is a generic format.

### Reports on this screen

Open the **Reports** tab and choose the **Report**. The filters change with the report. Choose **Print** to print
the report as shown.

- **Check Disbursement Record**: for one **Bank account** (required) and a **From**–**To** range, every check in
  date order with **Check no.**, **DV no.**, **Payee**, **Nature of payment**, **Amount** and a **Cumulative**
  total. Cancelled checks are shown faded and marked "(cancelled)".
- **Checks disbursed (payment register)**: checks released in the period, by **Bank account** (or all accounts) and
  **Fund** (or all funds), with **Gross**, **Taxes withheld**, **Net (check)** and **Received by**.
- **Checks not yet available for release**: prepared checks still waiting for a signature, by bank account, with
  **Waiting for**, **Days** since preparation and **Prepared by**.
- **Check preparation time per user**: for a date range, each preparer's number of checks and amount, the average
  hours from voucher approval to check, from check to signed, and from signed to released, and the number not yet
  released.
- **Stale checks**: as of a date, the released checks past the stale period (**Due for stale tagging**), and those
  **Tagged or awaiting approval as stale**. If PCSO has not yet approved the stale period, the report says so and
  lists no check as due.
- **Checks per fund**: for a date range, per fund, the number and amount of checks **Issued**, **Released**,
  **Cancelled**, **Stale** and **Outstanding at period end**.
- **Cash requirement**: per fund (or all funds), the amount required for approved vouchers that have no check yet,
  compared with the bank book balance. A warning shows any shortfall. Each voucher is listed with its **Net
  payable**, **Days waiting** and whether a check is prepared.

If you may view cash reports (for example, the Disbursing Officer), the **Reports** tab also shows the **Cash
disbursements** section below the chosen report: set **From** and **To**, and choose **Print**. It holds the **Cash
Disbursement Record** and the **Report of Cash Disbursed**, the same reports as on the **Petty cash** screen (see
"Reports on this screen" under **Petty cash**).

## Bank reconciliation

This screen reconciles each bank account's statement with the books. It is used by the Bank Reconciler, who uploads
statements, matches lines and sends the reconciliation for review. Reviewers (for example, the Treasurer or the
Chief Accountant), accountants and auditors can view it. Choose the **Bank account** and the **As of** date at the
top. The screen then shows two tabs: **Reconcile** and **Reconciliations kept**.

### Import a bank statement

1. On the **Bank reconciliation** screen, choose **Upload a statement**. This opens **Imports** (see chapter 8).
2. Choose the import type **Bank statement** and upload the file. The file has one row per statement line, with
   these columns: the FAS bank account code, the transaction date, the bank's unique reference for the line, the
   narration, the reference (the check number, for checks paid), the debit, the credit and the running balance
   printed by the bank.
3. A second person approves the upload under **Imports**. The lines are loaded only after that approval.

When the lines are loaded, the system matches what it can. A debit that carries a check number and has the same
amount clears that check. A credit clears a deposit in transit of the same amount when it is the only such deposit.

> **Note:** Each line must be either a debit or a credit, with a positive amount. The bank account code must exist,
> and the transaction date cannot be in the future. Rows with errors are listed, and nothing is loaded until the
> file is clean. Each bank's own export format is still to be agreed and is mapped to this template meanwhile.

### Read the reconciliation statement

On the **Reconcile** tab, the reconciliation statement as of the chosen date shows:

- **Balance per bank**, with the date of the last statement line that carries a balance. It shows "no statement
  yet" if there is no such line.
- **Less: outstanding checks** and **Add: deposits in transit**, which give the **Adjusted bank balance**.
- **Balance per books**: the ledger balance of the account's cash-in-bank account.
- **Less: bank debits not yet booked** and **Add: bank credits not yet booked**, which give the **Adjusted book
  balance**.
- **Difference**, shown in red when it is not zero.

Beside the statement are the lists of **Outstanding checks** and **Deposits in transit**. Below it, **Statement
lines** lists every line up to the date, with **Date**, **Bank ref**, **Description**, **Reference**, **Debit**,
**Credit**, **Balance** and **Match**. The **Match** column shows how a line was matched (check, deposit or booked,
with its note) or **unmatched**.

### Match a statement line

1. On an **unmatched** line, choose **Match…**.
2. In the **Match debit of …** or **Match credit of …** dialog, choose the **Outstanding check of the same amount**
   (for a debit) or the **Deposit in transit of the same amount** (for a credit), and optionally add a **Note**.
3. If the item is not a check or deposit, for example a bank charge, interest or a bank error, choose **— none: the
   item is booked another way —**. Then enter **Where it is booked (e.g. journal no. for a bank charge)**. Record
   the journal first (see chapter 2), then note its number here.
4. Choose **Match**.

The matched check is no longer outstanding, or the deposit is no longer in transit, and the statement updates.

### Undo a match

1. On a matched line, choose **Undo match**.
2. Enter the reason (required, up to 500 characters) and choose **Undo match**.

The check becomes outstanding again, the deposit goes back in transit, or the line becomes unbooked, and the line is
unmatched. The reason is kept.

> **Note:** Lines dated on or before the latest completed reconciliation of the account cannot be unmatched.

### Send a reconciliation for review

1. Choose the **Bank account** and the **As of** date, and check the statement on the **Reconcile** tab.
2. Choose **Send for review**. The button appears only once the bank's balance is known.
3. If there is a difference, the dialog states it. Explain the difference for the reviewer (required, up to 1,000
   characters). If there is no difference, an explanation is optional.
4. Choose **Send for review**.

The screen confirms that the reconciliation as of the date is waiting for review. The reconciliation is kept exactly
as it is now, with its items. A reviewer who may approve bank reconciliations decides on it under **Approvals** (see
chapter 1). The preparer cannot review their own reconciliation. Once it is approved, it is **Completed**. If it is
returned, it shows **Returned**, and you can correct the matches and send it again.

> **Note:** Only one reconciliation per bank account can wait for review at a time. A new reconciliation must be
> dated after the latest completed one. A statement line that carries the bank's balance must exist on or before the
> date.

### Look up kept reconciliations

Open the **Reconciliations kept** tab. Each reconciliation shows its **As of** date, **Adjusted bank**, **Adjusted
books**, **Difference**, **Status** (**Waiting for review**, **Completed** or **Returned**), **Prepared by** and
**Reviewed by**. Choose **View** to open it. The dialog shows who prepared and reviewed it, the reviewer's reason,
the explanation, the full reconciliation statement and the count of outstanding checks, deposits in transit and bank
items not yet booked. Choose **Print** to print the reconciliation statement.

### Reports on this screen

- **Reconciliation statement** (**Reconcile** tab): as of any date, with the outstanding checks and deposits in
  transit.
- **Kept reconciliation** (**Reconciliations kept** › **View**): the statement exactly as it was sent for review,
  printable with **Print**.

## Petty cash

This screen runs the imprest petty cash funds. The custodian pays small expenses with numbered petty cash vouchers.
Replenishment submits one disbursement voucher for them, which restores the fund when its check is released. Petty
cash custodians and the Treasurer, who sets up funds, can open the screen. The screen lists the funds, with **Fund**,
**Office**, **Custodian** (marked "you" for your own fund), **Imprest**, **Not yet replenished** and **Cash on hand**.
Choose a fund, or its **Open** button, to work on it.

### Set up a petty cash fund

You need the Treasurer role.

1. Choose **New fund**.
2. In the **New petty cash fund** dialog, enter the **Code** (required) and the **Name**.
3. Choose the **Fund** and the **Office**.
4. Choose the **Custodian**. Only active users who may issue petty cash vouchers are offered. If nobody has that
   role yet, the dialog says so; request the Petty Cash Custodian role under **Users and access** first (see
   chapter 8).
5. Choose **Custodian as payee (supplier master)**: the custodian's payee record among the suppliers, to whom the
   replenishment vouchers are paid.
6. Enter the **Petty cash GL account** (an active detail asset account) and the **Imprest amount**.
7. Choose **Create**.

The fund is created at once. To put money into it, prepare an ordinary disbursement voucher, charged to the petty
cash GL account, for the imprest amount (see chapter 4).

> **Note:** The code must be new, 2 to 30 characters (letters, digits, "_" and "-"). The fund must be active, and the
> custodian an active user. The GL account must be an active detail asset account that is not a control account. The
> imprest must be a positive amount in pesos and centavos. The custodian is set when the fund is created. This screen
> has no way to change the custodian or the imprest amount.

### Issue a petty cash voucher

Only the fund's custodian can do this.

1. Open your fund. The dialog shows the **Imprest**, **Not yet replenished**, **Cash on hand** and the fund's GL
   account.
2. Choose **New petty cash voucher**.
3. Check the **Date**, and enter **Paid to** and the **Purpose**.
4. Choose the **Account charged**, for example the office supplies expense account, and enter the **Amount**, for
   example ₱850.00. The cash on hand shows under the amount.
5. Choose **Issue**.

The voucher gets the next petty cash voucher number and the status **issued**. The cash on hand drops by the amount.

> **Note:** The fund must have enough cash on hand. If it does not, the system tells you how much is left and asks
> you to replenish first. The account charged must be an active detail account, not a control account. Paid to and
> purpose are required.

### Cancel a petty cash voucher

1. In your fund, choose **Cancel** on an **issued** voucher.
2. Enter the reason and choose **Cancel voucher**.

The voucher is **cancelled** and its number is voided, and the amount is back in cash on hand. Only the custodian can
cancel a voucher, and only while it is **issued**, that is, before it is replenished.

### Replenish the fund

1. In your fund, choose **Replenish (N)**, where N is the number of issued vouchers waiting.
2. The screen confirms that the replenishment voucher has been submitted for approval. Choose **Open it** to see it
   under **Accounts payable**.

One disbursement voucher is submitted for all the issued vouchers. It is made out to the custodian, and it charges
the expense accounts of the vouchers, so the budget and taxes are dealt with on that voucher. The petty cash vouchers
become **replenishment pending**. The voucher follows the usual approval, and a check is then prepared and released
(see **Checks**). When the check is released, the vouchers become **replenished** and the fund is whole again. If
the replenishment voucher is withdrawn, the petty cash vouchers go back to **issued**.

> **Note:** Only the custodian can replenish, and only when at least one voucher is **issued**. A closed fund
> accepts no vouchers and no replenishment.

### Reports on this screen

The **Cash disbursements** section below the fund list is shown to anyone who may view cash reports. Set **From** and
**To**, and choose **Print** to print it. The same section is also on **Checks** › **Reports**, so a disbursing
officer who does not open **Petty cash** can print it there.

- **Cash Disbursement Record**: every cash payment of the period, both petty cash vouchers per fund and vouchers the
  disbursing officer paid in cash, in date order. It shows **Paid from**, **Date**, **PCV / DV no.**, **Payee**,
  **Purpose**, **Account**, **Amount** and a **Cumulative** total. Cancelled vouchers are shown faded and marked
  "(cancelled)".
- **Report of Cash Disbursed**: the same payments summarized by book and account, with the number of **Vouchers**,
  the **Amount** and the **Total**.
