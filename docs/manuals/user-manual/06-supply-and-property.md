# 6. Supply and property

This area covers what PCSO buys, keeps in stock and owns. **Procurement** takes a need from purchase request to
purchase order. **Inventory** receives the delivery, keeps stock in the warehouses and issues it to offices.
**Property (PPE)** registers equipment and semi-expendable property, assigns it to employees and follows it until it
is disposed. Requisitioners, procurement, supply, inspection and property officers use it every day. Approvers,
accountants and auditors use it to decide documents and to read the records.

Each document here follows the same pattern. You save a draft, then you submit it. An approver decides it under
**Approvals** (see chapter 1). You never approve a document you prepared yourself. Numbers are given when a document
is submitted.

## Procurement

Use this screen to request goods and services, compare the suppliers' quotations, award each item and issue purchase
orders. Anyone allowed to view procurement can open it. Requisitioners and supply officers prepare purchase
requests. Procurement officers record quotations, award lines and prepare purchase orders. Procurement approvers
approve requests and orders. The screen has five tabs: **Purchase requests**, **Canvass and award**,
**Purchase orders**, **Framework agreements** and **Reports**.

A purchase request (PR) pre-commits the budget when it is approved. A purchase order (PO) commits the budget when it
is approved, and releases the PR's pre-commitment for what it orders.

### Prepare a purchase request

1. Open the **Purchase requests** tab and choose **New purchase request**.
2. Choose the **Fund** and the **Requesting office**. If PCSO has set up PR categories, choose the **Category**.
3. Optionally give the **Needed by** date. It cannot be in the past.
4. Type the **Purpose**.
5. Under **Items**, fill in one line per item:
   - **Office charged**: the office whose budget pays for the line. It starts as the requesting office. Each line
     may charge a different office.
   - **Account**: the expense or asset account charged.
   - **Item code**: the standard code from the item master. When you leave the field, the system fills in the
     item's unit and, if you typed no description, its name. Leave the code blank for an item that is not
     catalogued.
   - **Description**, **Unit**, **Qty** and **Est. unit cost**. The line amount is worked out for you.
6. Choose **Add item** for more lines, or **Remove** to drop one. The **Estimate** total shows at the bottom.
7. Choose **Save draft**.

The draft opens. While it is a draft, only you can **Edit** it from the list.

> **Note:** An item code must be an active code in the item master, and the unit must be the item's own unit
> (for example "Line 1: OS-001 is counted in ream"). The account must be postable and active, and it cannot be a
> control account. Quantities and unit costs must be positive.

### Submit a purchase request

1. In the list, choose **Open** on the draft.
2. Read the **Budget** section. It shows, line by line, the amount against what is available and whether the fund
   is under hard or soft control. The **On hand** column shows the stock already held of each coded item.
3. If a soft-controlled budget is exceeded, type the **Reason for exceeding the budget**.
4. Attach the supporting files with **Attach a file (Word, Excel, PowerPoint, PDF)** if needed.
5. Choose **Submit for approval**.

The PR gets its number and goes to the procurement approver. When it is approved, each line's estimate is
pre-committed against its office's budget. A rejected PR keeps its number, which is voided. A returned PR comes back
to you as a draft.

If a hard-controlled budget is short, the **Budget** section warns you that approval will be refused unless a budget
override for this PR is approved. Users whose role lets them request budget overrides (for example AP clerks and
accountants) see **Request budget override…** under the warning. Choose it, then in the **Request budget override**
dialog choose the **Budget line** that is short, check the **Amount beyond the budget** (it starts at the
shortfall), enter **Why the budget must be exceeded** and choose **Submit for approval**. Others see a line asking
them to ask the accounting staff to request the override (**Budget** › **Overrides**). The override is approved
under **Approvals**, and then lets this PR's charge go beyond what is available, by up to the amount asked, once
(see the Budget and reports chapter).

> **Note:** Whether a fund is under hard or soft control is set by the administrator.

### Cancel a purchase request

- **A draft:** open it and choose **Cancel draft…**, then give the reason. Only the person who prepared it can do
  this.
- **An approved PR:** an approver opens it and chooses **Cancel what is not ordered…**, then gives the reason. The
  pre-commitment of every unordered quantity is released. Lines already on purchase orders stay ordered.

> **Note:** An approved PR cannot be cancelled while one of its purchase orders is a draft or waiting for approval:
> "A purchase order for this PR is in draft or awaiting approval; decide it first". A reason is always required.

When every line of an approved PR is ordered or cancelled, its status becomes **completed**. The **POs** column of
the list shows the purchase orders made from it. Use the **Status** filter to see one status only.

### Record quotations and award a line

1. Open the **Canvass and award** tab.
2. Choose the **Approved purchase request**. The **Summary of canvass, lowest first** appears, one box per line.
3. On a line, choose **Record quotation**. Choose the **Supplier**, type the **Unit price** and, if known, the
   **Delivery (days)** and **Remarks**. Choose **Save**. Repeat for each supplier.
4. The quotations are ranked. The cheapest is marked **lowest**.
5. Choose **Award** on the quotation you accept.

If you award the lowest quotation, the award is made at once. If you award another one, a dialog asks for the
reason. The reason shows under the line as **Award reason**, and the audit log records it.

> **Note:** Only an approved PR is canvassed. Only active suppliers in the supplier master can quote or be awarded.
> A line with nothing left to order cannot be quoted. You must record a supplier's quotation before you award it.

### Generate purchase orders from awards

1. Open the **Purchase orders** tab and choose **Generate from awards…**.
2. Tick one or more approved PRs. Each shows how many awarded lines are left to order.
3. Give the **Expected delivery** date (today or later), and optionally the **Delivery place** and
   **Payment terms**.
4. Choose **Generate drafts**.

The awarded lines are put together into draft purchase orders: one for each supplier and fund. The message tells you
how many were created.

### Submit a purchase order

1. Choose **Open** on the draft order.
2. Check the lines, the total and the **Budget on approval** section. For each line it shows what the order commits,
   what it releases from the PR's pre-commitment, and any amount needed beyond the PR estimate.
3. If a soft-controlled budget is exceeded, type the **Reason for exceeding the budget**.
4. Attach the supporting files if needed.
5. Choose **Submit for approval**.

The PO gets its number and goes to the procurement approver. When it is approved, the budget is committed. If it is
rejected, the PR quantity becomes free to order again.

To throw away a draft order you prepared, choose **Discard draft**.

If a hard-controlled budget is exceeded, the **Budget on approval** section warns you that approval will be refused
unless a budget override for this PO is approved. Request it with **Request budget override…** under the warning, in
the same way as for a purchase request (see "Submit a purchase request" above).

> **Note:** The supplier must still be active when you submit. The PR must still be approved. You cannot order more
> than the PR has left.

### Follow deliveries on a purchase order

The **Status** column shows how far the order has been delivered:

- **open**: approved, nothing delivered yet;
- **not served, N days late**: the expected date has passed with nothing delivered (shown in red);
- **partially served** (or **partially served, N days late**);
- **served**: everything delivered.

The **Delivered** column of an opened order shows the quantity accepted so far. Deliveries are recorded in
**Inventory** (see "Receive a delivery" below). Choose **Print** on any order that is not a draft.

### Cancel a purchase order

1. Open an approved order on which nothing has been delivered.
2. Choose **Request cancellation…** and give the reason. Choose **Submit**.

The order shows **cancel pending** while a procurement approver decides the request. If it is approved, the
commitment is reversed, the PR quantity is cancelled and the PO number is voided. If it is refused, the order is
**open** again.

> **Note:** If goods are delivered while the request is waiting, the approval is refused: "Goods were delivered on
> PO … meanwhile".

### Record a CNAS from PS-DBM

Common-use supplies are asked of the Procurement Service - DBM first, by Agency Procurement Request (APR). When PS-DBM
cannot supply them, it issues a Certificate of Non-Availability of Stock (CNAS), and PCSO can buy them through another
mode of procurement.

1. Open **CNAS (PS-DBM)** and choose **Record a CNAS**.
2. Choose the **Purchase request (approved)**. Type the **CNAS no.**, **CNAS date**, **APR no.** and **APR date** as
   PS-DBM wrote them, and **Certified by (PS-DBM officer)**.
3. Tick the items the certificate covers. Change **Quantity not available** only if PS-DBM certified fewer than
   requested, and the **Remarks** if it wrote something other than "Not available".
4. Choose **Record**. **Print** on the line prints PCSO's file copy.

The certificate is refused for a PR that is not approved, for a CNAS number already recorded, for a date before the
APR, and for a quantity above the PR's.

### Use a framework agreement

A framework agreement fixes a supplier's prices for a period, up to a ceiling. Once it is approved, approved PR
lines are awarded against it by call-off, without a new canvass.

**Record an agreement**

1. Open the **Framework agreements** tab and choose **Record an agreement**.
2. Fill in **Contract or award reference**, **Title**, **Supplier**, **From**, **To** and **Ceiling**.
3. Under **Items and agreed prices**, give each item's **Item code** (optional), **Description**, **Unit**,
   **Unit price** and, if limited, **Max quantity**. Use **Add item** and **Remove** as needed.
4. Choose **Save draft**.
5. Choose the agreement in the list to open it, then choose **Submit for approval**. Only the person who recorded
   it can submit it.

The status shows as **Draft**, **Waiting for approval**, **Approved**, **Not approved** or **Ended early**. An
approved agreement within its period shows **In force**.

**Call off a request line**

1. Open an agreement that is in force.
2. On an item, choose the **Request line** from the list. The list shows only approved lines with quantity left,
   the same unit and, if the item has a code, the same item code.
3. Choose **Call off**.

The whole quantity left on the line is awarded to the agreement's supplier at the agreed price. It appears under
**Call-offs**. Then generate the purchase order as usual on the **Purchase orders** tab.

> **Note:** A call-off is refused outside the agreement's period, above an item's maximum quantity, or when it would
> pass the ceiling (the message tells you how much remains). To stop an agreement, open it and choose
> **End early**, then give the reason.

### Upload and compare the annual procurement plan

The annual procurement plan (APP) is not entered on this screen. A budget or procurement officer uploads it under
**Imports**, as the **Annual procurement plan** import. It has one row per year, fund, office and item, with the
estimated cost and, optionally, the quantity, mode of procurement and schedule. The upload is approved by a budget
approver (see the Administration chapter for imports).

To compare the plan with what was ordered, open **Budget**, tab **APP vs actual**, and choose the fiscal year and,
optionally, the **Fund**. Each row shows the planned quantity and cost against what approved POs of the year ordered,
the variance, and a status: **within plan**, **over plan**, **not yet procured** or **not in plan**.

### Reports on this screen

The **Reports** tab has two reports, and **Print a COA report** at the top prints the **Summary of purchase
orders** for the **From** and **To** dates in its approved template:

- **Processed purchase requests by category** (the PR register): the number of PRs and their estimate, by category
  and status, for the **From** and **To** dates.
- **Lowest quotations for an item (top 10)**: type an **Item code or exact description** and choose **Show**. The
  ten lowest quoted unit prices appear, with the supplier and the PR.

## Inventory

Use this screen to keep the item master, receive deliveries, issue stock to offices and keep the stock records
right. Anyone allowed to view inventory can open it. Supply officers keep the items and warehouses, record
deliveries and issue stock. Inspection and acceptance officers accept deliveries. Requisitioners prepare
requisitions. Inventory approvers approve requisitions, transfers and returns. The chief accountant approves stock
adjustments, physical counts and changes of costing method. The tabs are **Items**, **Receiving (IAR)**,
**Requisitions (RIS)**, **Transfers, adjustments, returns**, **Physical counts**, **Reports**,
**Valuation and reconciliation** and **Categories and warehouses**.

### Set up categories and warehouses

Open **Categories and warehouses**.

- **Add a category:** type the **Code** and **Name**, choose **Costing** (**Weighted average** or **FIFO**) and
  choose **Add category**.
- **Change a category's costing method:** choose **Change method…**, give the reason and choose
  **Submit for approval**. The row shows the change as awaiting approval until the chief accountant decides it.
- **Add a warehouse:** type the **Code** and **Name**, choose the **Office** and, for a sub-warehouse, the warehouse
  it is **Under**. Choose **Add warehouse**.

> **Note:** A costing method can change only when no item of the category is in stock. If stock is received while
> the change waits, the approval is refused.

### Keep the item master

Open **Items**. The list shows each item's code, category, costing method, quantity **On hand**, **Value**,
**Reorder / critical** levels and **Level** (**ok**, **reorder** or **critical**, or **not stocked**).

1. Choose **New item**, or **Edit** on an item.
2. Fill in the **Item code** (as PCSO prescribes, up to 50 characters; it cannot be changed later), **Name**,
   **Description**, **Category** and **Unit**.
3. Optionally give a **Standard code**: an outside classification PCSO adopts for the item.
4. Leave **Kept in stock** on for supplies. Turn it off for property and services that are catalogued only for their
   code.
5. For stocked items, give the **Reorder point** and **Critical level (safety stock)**.
6. When editing, turn **Active** off to stop using the item.
7. Choose **Save**.

These item codes are the standard item codes used on purchase requests.

> **Note:** While an item is in stock, its category cannot change and it cannot stop being stocked: issue or adjust
> its stock first.

### Draft a purchase request for low stock

1. On **Items**, choose **Draft purchase request for low stock**. The button works only when some item is at its
   reorder point or below.
2. Choose the **Warehouse**, the **Fund**, the **PR category** (if PCSO uses categories) and, optionally, the
   **Purpose**.
3. For each item you want, type the **Quantity to request** and, optionally, the **Estimated unit cost**. A line
   without an estimate uses the item's average cost in the warehouse.
4. Choose **Save draft PR**.

A draft PR is saved in **Procurement**. Review, price and submit it there.

### Receive a delivery (IAR)

1. Open **Receiving (IAR)**. **Purchase orders awaiting delivery** lists the approved POs with lines left to
   receive.
2. Choose **Record delivery…** on the PO.
3. Choose the **Warehouse**, the **Delivered** date, the **Delivery receipt no.** and, if any, the
   **Sales invoice no.**
4. For each line, type the quantity **Delivered** and the quantity **Accepted after inspection**. Add the **Batch**
   and **Expiry** where they apply. Lines marked **non-stock** are charged to their account, not to stock.
5. Type the **Inspection remarks** and choose **Save IAR draft**.
6. In **Inspection and Acceptance Reports**, choose **Submit for acceptance** on your draft.

The IAR gets its number and goes to the inspection and acceptance officer under **Approvals**. When it is accepted,
the accepted stock enters the warehouse at the PO price, the PO's delivered quantities are updated, the budget moves
from committed to actual, and the entry is posted to the general ledger. Choose **Open** on an IAR to see it and its
history, and **Print IAR** to print it.

To drop a draft IAR you saved, choose **Cancel draft…** on it in **Inspection and Acceptance Reports**. Give a reason
if you wish (it is optional) and choose **Cancel draft**. The draft is set aside; nothing has been received into
stock yet. Only the person who saved the draft sees the button.

> **Note:** A delivery receipt can have only one IAR for a PO. The delivery date must be between the PO date and
> today. A line accepted at zero receives nothing.

### Prepare and submit a requisition (RIS)

1. Open **Requisitions (RIS)** and choose **New requisition**.
2. Choose the **Requesting office**, the **From warehouse** and the **Fund**, and type the **Purpose**.
3. Choose each **Item** and type the **Quantity**. The quantity on hand shows beside it. Use **Add item** for more.
4. Choose **Save draft**.
5. Choose **Submit…** on your draft. The dialog shows the budget check if the fund's requisitions are checked item
   by item. Otherwise it says so.
6. If a soft-controlled budget is exceeded, type the **Reason to proceed over budget**. Choose **Submit**.

The RIS goes to the inventory approver. While it waits and after approval, its estimated cost (at average cost) is
held against the office's budget until the items are issued.

If the budget is hard-controlled and short, the **Submit…** dialog says that submission is refused unless a budget
override for this requisition is approved. Request it with **Request budget override…** under the message, in the
same way as for a purchase request (see "Submit a purchase request" under **Procurement**), and submit the
requisition once the override is approved.

> **Note:** Which funds check requisitions against the budget item by item is set by the administrator.

**Stock held for approved requisitions**, below the list, shows for a **Warehouse** and **Fund** what is on hand,
what is held for approved RIS and what is free.

### Issue stock on an approved RIS

1. Choose **Issue…** on an approved RIS.
2. Check or lower the quantity to **Issue** of each item. It cannot be more than the approved quantity or what is
   on hand.
3. Choose **Issue**.

Each item is issued at its category's cost (FIFO or weighted average) and charged to the requesting office. The
entry is posted to the general ledger.

> **Note:** Segregation of duties: you cannot issue a requisition you requested ("You requested these items;
> another person issues them"). The **Issue…** button does not appear on your own requisitions.

Choose **Print RIS** on a submitted requisition to print its Requisition and Issue Slip.

To cancel a requisition, choose **Cancel** and give the reason. The person who requested it can cancel a draft. A
person who issues stock can cancel an approved RIS.

### Transfer, adjust or return stock

Open **Transfers, adjustments, returns** and choose **Transfers**, **Adjustments** or **Purchase returns**. Each
document is saved as a draft, then submitted with **Submit** and approved before stock moves. You can **Cancel** a
draft you prepared. Choose **Open** to see a document, and **Print** once it is submitted.

**Transfer between warehouses**

1. Choose **New transfer**.
2. Choose **From**, **To**, **Fund** and **Date**, and type the **Purpose**.
3. Add the items and quantities with **Add line**. Choose **Save draft**, then **Submit**.

Stock moves at its cost, and FIFO layers keep their receipt dates. Between offices, the value is moved in the general
ledger too. The inventory approver approves transfers.

**Stock adjustment**

1. Choose **New adjustment**.
2. Choose the **Warehouse**, **Fund** and **Date**, and type the reason (for example, "damaged in storage").
3. For each line, choose the item and the **Change**: **Remove (lost, damaged)** or **Add (found, correction)**,
   and type the **Quantity**. For an addition you may give the **Unit cost (blank = average)**.
4. Choose **Save draft**, then **Submit**.

Losses leave at cost. Findings enter at the stated cost or the average cost. The chief accountant approves
adjustments.

**Purchase return to a supplier**

1. Choose **New purchase return**.
2. Choose the **Accepted delivery (IAR)**, the **Date** and the reason (for example, "defective").
3. Type the quantity to **Return** on each line, up to what is shown.
4. Choose **Save draft**, then **Submit**.

On approval the goods leave stock, the goods-received entry is reversed and the PO line waits for a replacement.

> **Note:** Only goods not yet invoiced can be returned. The return is refused when it is submitted if the
> supplier's invoice for those goods was already matched.

### Count the stock

1. Open **Physical counts** and choose **Open a count**.
2. Choose the **Warehouse**, **Fund** and **Count date**, and type the **Remarks (count team, scope)**. Choose
   **Open count**. The count sheet lists what the system holds.
3. Type each **Counted** quantity (0 for what was not found) and any **Remarks**. For an item not on the sheet, use
   **Found an item not on the sheet**, and give its **Counted** quantity and **Unit cost**.
4. Choose **Save counts**. The sheet shows the difference and its value, and lists what is **Still to count**.
5. When every item is counted and saved, choose **Submit for approval**.

When the chief accountant approves the count, the differences are posted as one stock adjustment. Its number shows
in the **Adjustment** column. Choose **Print RPCI** for the Report on the Physical Count of Inventories. While a
count is in progress, **Print count sheet (RPCI)** prints the same form to count from.

To set a count aside, open it while it is in progress and choose **Cancel count…**. Give a reason if you wish (it is
optional) and choose **Cancel count**. The count is set aside and nothing is adjusted; its number, if it has one, is
voided. Open a new count to count again. Only the person who opened the count can save, submit or cancel it.

> **Note:** Only one count of a warehouse and fund can be in progress at a time. If stock of a counted item moves
> after the count is opened, the count cannot be approved: "Stock of … moved after the count opened; return the
> count, cancel it and count again". When the approver returns it, open the count and choose **Cancel count…**.

### Reports on this screen

At the top of the **Reports** tab, **Print a COA report** prints a report in its approved template (GAM format).
Choose the report, then the **Item** if it asks for one, and the dates (**From** and **To**, or **As of**), and choose
**Print**:

- **RSMI**: the report of supplies and materials issued, with its recapitulation;
- **Stock card** and **Supplies ledger card** of one item;
- **Item master list**, **Available and commonly-used supplies** and **Reordering point**;
- **Stock card movements**, **IAR monitoring**, **RIS monitoring** and **Physical counts of inventories** for the
  period.

The **Reports** tab also shows, for the **As of** date:

- **Inventory summary (weighted-average cost)**: quantity, unit cost and total cost per item, warehouse and fund,
  with the last supplier, sales invoice and delivery receipt.
- **Stock card**: choose an **Item** to see every receipt and issue, with the references, batch and expiry, and the
  running balance and its cost.
- **Supplies and materials issued (RSMI)**: the items issued on RIS from the **From** date to the **As of** date.

The **Valuation and reconciliation** tab. Choose the **Analysis**, the date or dates and the **Fund**:

- **Inventory valuation**: quantity, unit cost and value per item, with category totals. For FIFO items it also
  shows the **Cost layers on hand**, with items whose expiry is near marked **expires soon**.
- **Inventory aging**: stock on hand by how long it has been held, using the **Age limits (days)** you type. Items
  not issued for longer than **Non-moving after (days)** are marked **Non-moving**. Choose **Non-moving only** to
  list just those.
- **Reconciliation (warehouses and ledger)**: checks each item's balance against its movements, compares stock
  value with the inventory account in the general ledger, totals each warehouse with its sub-warehouses, and lists
  documents not yet approved.
- **Ad hoc movements**: the quantity and value in and out between **From** and **To**, grouped as you choose under
  **Group by** (item, category, warehouse, office, type, fund, month) and limited to the **Movement types** you
  choose.

Choose **Print** to print the analysis on screen.

## Property (PPE)

Use this screen to keep the register of property, plant and equipment (PPE) and of semi-expendable property, from
registration to disposal. Anyone allowed to view property can open it. Property officers register, tag, assign,
transfer, repair, count and dispose of property and prepare depreciation. Property approvers approve opening
registrations, transfers, returns, counts and disposals. The chief accountant approves asset classes, depreciation,
impairments, improvements and reclassifications. Accountants prepare impairments. The tabs are **Register**,
**Activity**, **PAR / ICS**, **Transfers and returns**, **Depreciation**, **Disposals**, **Scan**,
**Physical counts**, **Impairment**, **Repairs**, **Reports**, **Forms** and **Classes**.

PPE is held on a Property Acknowledgement Receipt (PAR). Semi-expendable property is held on an Inventory Custodian
Slip (ICS).

### Request an asset class

1. Open **Classes**.
2. Type the **Code** and **Name**, and choose the **Kind**: **PPE** or **Semi-expendable**.
3. For PPE, type the **Useful life (months)** and **Residual value (%)**.
4. Choose **Request class**.

The class goes to the chief accountant. Only approved classes can be used. Useful lives and residual values are
PCSO's, as the Government Accounting Manual (GAM) sets them.

### Register property from an accepted delivery

When a delivery charged to an account (not to stock) is accepted on an IAR, it appears on **Register** under
**Accepted deliveries to register as property**.

1. Choose **Register…** on the delivery.
2. Choose the **Class**. Choose the class kept in the account the delivery was charged to.
3. Optionally choose the **Office accountable** (blank means the PO's office), the **Warranty until** date, and
   change the **Description**.
4. For each unit, type the **Serial no.**, **Model** and **Location**.
5. Choose **Register N unit(s)**.

Each unit becomes one asset with its own property number, in storage. No journal entry is posted, because the IAR
already charged the asset account.

> **Note:** If the class's asset account is not the account the delivery was charged to, registration is refused,
> and the message names the right account. If PCSO has set a capitalisation threshold, a unit cost below it needs a
> semi-expendable class, and a cost at or above it needs a PPE class. Property is registered in whole units. A
> delivery that went into stock is issued from **Inventory** instead.

### Register property held before the system

1. On **Register**, choose **Register opening property…**.
2. Choose the **Class**, **Fund** and **Office**, and type the **Description**.
3. Fill in **Model**, **Serial no.**, **Unit**, **Acquisition cost**, **Acquired**, **Depreciation recorded** and
   **…up to**, **Location** and **Reference (count sheet, PAR)**.
4. Choose **Submit for approval**.

The property approver approves it. An opening registration posts nothing: its balances come from the opening
journal.

### Find property and read its card

On **Register**, search by number, description or serial, and filter by **Status** (the default is **Not
disposed**). The totals of cost, accumulated depreciation and book value show under the list. Choose a property
number to open its property card. On **Scan**, scan the tag, or type the property number and press Enter, then
choose **Open property card**. A replaced tag still finds the item, and a warning tells you to remove the old label.

The card shows the item's details, every event with its document, custodian, office and amounts, its photos, and any
improvements and reclassifications. Choose **Property card** to print its Property Card, or, for PPE, **PPE ledger
card** for its ledger card with depreciation.

### Tag property

1. On the property card, choose **Tag**.
2. Choose **Issue tag** for a first tag. To replace a damaged or lost tag, choose **Replace tag** and give the
   reason.
3. Choose **Print label** to print the 2 × 1 inch label with its QR code.

The QR code carries the tag number and the fields PCSO has approved for tags. Which fields are carried is set by the
administrator.

### Add photos

At the bottom of the property card, under **Photos**, type a **Caption** and the **Taken on** date, then choose
**Add a photo** and pick a PNG or JPEG file. To take a photo out of the gallery, choose **Remove** and give the
reason. Removed photos are kept for the retention period. Turn on **Show removed** to see them.

> **Note:** The number of photos, their size and how long removed photos are kept are set by the administrator.
> Until those limits are approved, photos cannot be added.

### Assign property on a PAR or ICS

1. On **Register**, tick the items in storage to assign. They must be of one kind (PPE or semi-expendable) and one
   fund.
2. Choose **Assign on PAR…** or **Assign on ICS…**.
3. Choose the **Employee**, the **Issue date** and any **Remarks**.
4. Choose **Issue PAR** or **Issue ICS**.

The document is numbered and the items go into the employee's custody. Semi-expendables are charged to expense when
first issued on an ICS.

On **PAR / ICS**, filter by **Type**. When the end-user signs for the items, choose **Acknowledged…**, check
**Received by** and choose **Record**. Choose **Open**, then **Print PAR** or **Print ICS**, to print the document.

To void a PAR or ICS, choose **Void** and give the reason. The items return to storage, and an ICS's expense is
reversed. The voided document stays on record.

> **Note:** A PAR or ICS can be voided only while none of its items has moved on.

Every employee can see and print what they hold under **My accountability** in the menu.

### Transfer property or return it to storage

1. Open **Transfers and returns** and choose **New transfer or return**.
2. Choose the **Type**: **Transfer to an employee (PTR/ITR)** or **Return to storage (RRP/RRSP)**.
3. Choose **From (holder)**. For a transfer, choose **To** and, optionally, the **Receiving office** (blank means
   the employee's office).
4. Give the **Date** and **Reason**.
5. Tick the items and, for each, type its **Condition**.
6. Choose **Save draft**, then **Submit** on the draft.

The property approver approves it. The items leave the holder's PAR or ICS. A transfer issues a new PAR or ICS to
the receiving employee, and its number shows under **New PAR/ICS**. When PPE moves to another office, its cost and
depreciation move with it in the general ledger.

To drop a draft you saved, choose **Cancel draft…** on it, give a reason if you wish (it is optional) and choose
**Cancel draft**. The draft is set aside; the property stays where it is. Only the person who saved the draft sees
the button.

Choose **Print PTR** on a submitted transfer or return to print its Property Transfer Report.

> **Note:** PPE and semi-expendables go on separate documents.

### Run depreciation

1. Open **Depreciation**.
2. Choose the **Month** and choose **Prepare run**. Months not yet run are caught up.
3. Choose **Open** to check the amount per asset.
4. Choose **Submit** on your draft run, or **Cancel** to drop it.

The chief accountant approves the run. It posts on the month's last day, straight line over each class's useful
life to its residual value. A posted run is never recomputed.

> **Note:** A month that has not started cannot be depreciated. Only one run can be prepared or waiting at a time. If
> an asset changed after the run was prepared, approval is refused. The month in which depreciation starts is set by
> the administrator.

### Record an impairment

1. On **Impairment**, choose **Record an impairment** and type the **Property number**. You can also choose
   **Impair** on the property card.
2. Give the **Date**, the **Recoverable amount** and the **Basis (appraisal, inspection report, indication)**.
3. Check the loss shown and choose **Submit for approval**.

The loss is the carrying amount less the recoverable amount. It is computed again when the chief accountant
approves. Later depreciation spreads the reduced carrying amount over the remaining life.

> **Note:** Only PPE is impaired. Depreciation must be run up to the month before the impairment date first. The
> recoverable amount cannot be below the residual value.

### Record an improvement or reclassify PPE

On the property card of a PPE item:

- **Improvement**: give the **Date**, the **Cost of the improvement**, the **Months added to the useful life**,
  **What was improved, and why it is capitalized** and the **Reference (voucher, contract or job order)**. Choose
  **Submit for approval**. Routine repairs and maintenance are expenses, not improvements.
- **Reclassify**: give the **Date**, the **New class** and the **Reason and authority**. Choose
  **Submit for approval**. The cost, accumulated depreciation and any impairment move to the new class's accounts.

The chief accountant approves both. Depreciation must be up to date first, and no depreciation run may be open.

### Send property for repair, and report its status

1. On the property card, choose **Send for repair**.
2. Give the **Sent** date, the **Repairer**, the **Problem** and, if any, the
   **Job order / pre-repair inspection no.** and **Estimated cost**. Choose **Send**.
3. When it comes back, open **Repairs** and choose **Returned** on the line.
4. Give the **Returned** date, the **Outcome** (**Repaired: back in service** or **Beyond repair:
   unserviceable**), the **Cost** and the remarks. For beyond repair, the **Repairer's finding (required)** supports
   the IIRUP.
5. Choose **Record**.

The cost is recorded for the report. It is paid and posted through accounts payable like any other service.

To report an item lost, stolen, damaged, destroyed, unserviceable or for repair, use **Report…** on its card. Choose
the status, state what happened and the report it is based on, and choose **Record**. Lost or destroyed property
stays on its custodian's accountability until it is disposed.

### Take property out on a gate pass

1. On the property card, choose **Gate pass**. Only property in storage or issued can go out.
2. Give the **Released** date and the **Purpose**. Under **Carried out by**, give who takes it out, or leave it blank
   for its accountable officer. Give **Expected back**, or leave it blank if the item does not come back on this pass.
   Choose **Issue gate pass**.
3. When the item is back, open **Gate passes** and choose **Returned** on the line. Give the date and choose
   **Record**.

The item stays with its accountable officer and keeps its status. Its property card shows it going out and coming
back. An item can be on only one open gate pass: "… is already out on a gate pass". **Gate passes** lists the passes
of a period, filtered by **Status**, and marks a pass still out after its expected return as **Overdue**. **Print a
COA report** at the top of the tab prints **Gate passes issued**.

### Count property

1. Open **Physical counts** and choose **Start a count**.
2. Choose **Property**: **PPE (RPCPPE)** or **Semi-expendable (RPCSP)**. Choose the **Office**, **Fund**,
   **Count date** and **Inventory committee**. Choose **Start**.
3. In the count, type the **Condition** and **Where found** if needed, then scan each tag (or type the property
   number and press Enter) in **Scan item**.
4. Each row shows its result: **found**, **missing**, **recorded elsewhere**, **not in the register** or **not yet
   counted**.
5. Choose **Submit for approval**. Only the officer who started the count can submit or cancel it.

Whatever was not found is reported as missing, with its value. The property approver approves the result. The count
changes no balance. You then report, transfer or register the missing or extra items with the usual documents, and
the count is the evidence. Choose **Print RPCPPE** or **Print RPCSP** for the report.

> **Note:** Only one count of an office's PPE or semi-expendables for a fund can be open at a time.

### Dispose of property

1. Open **Disposals** and choose **New disposal**.
2. Choose the **Mode of disposal** and the **Date**, and give the **Basis (IIRUP, committee resolution, RLSDDP)**.
3. Tick the items. The list shows property in storage or reported unserviceable, lost, stolen, damaged or destroyed.
   Issued property must be returned first.
4. If the mode can bring proceeds (for example, a sale), type the **Proceeds** per item.
5. Choose **Save draft**, then **Submit**.

The property approver approves it. On approval, each item leaves the books, and the gain or loss is posted. It shows
in the **Gain / loss** column. The approved modes of disposal are set by the administrator.

To drop a draft disposal you saved, choose **Cancel draft…** on it, give a reason if you wish (it is optional) and
choose **Cancel draft**. The draft is set aside; the property stays where it is. Only the person who saved the draft
sees the button.

> **Note:** Property of different funds is disposed on separate documents.

### Watch property activity

**Activity** shows the work now open, the decisions made in the last seven days, and every property card entry as it
is recorded. It updates every 10 seconds. Turn off **Update every 10 seconds** to pause it. New entries are
highlighted. The latest 200 entries are shown, and each card keeps its full history.

### Keep the lease register

1. Open **Forms** and choose **Report on lease of real properties**.
2. Choose **Register lease**. Choose whether **PCSO is the** lessor or lessee, and fill in the **Property**,
   **Location**, **Area (sq m)**, the other party, **Contract no.**, **Start**, **End**, **Monthly rental**,
   **Deposit**, **Escalation**, **Fund** and **Office**. Choose **Register**.
3. To end a lease early, choose **Terminate** and give the reason.

The report lists the leases in force as of the date, with PCSO as lessor and as lessee. It marks leases
**ending soon** and gives the monthly rental income and expense.

### Reports on this screen

At the top of the **Reports** tab, **Print a COA report** prints, in its approved template:

- the **Lapsing schedule** (schedule of depreciation, by class with subtotals) and the **Asset master list**, as of
  a date;
- the **Property inventory form** of one **Accountable officer**;
- the **Letter of undertaking (contract of service / job order)** of one **Worker**: the property issued to a worker
  who is not a plantilla employee, for them to sign. Only workers whose **Employment** is contract of service or job
  order are listed (chapter 5, **Employees tab**);
- for a period: **PARs issued**, **ICSs issued**, **Property card transactions**, **Transfers of accountability**,
  **Unserviceable property inspected and disposed**, **Lost, stolen, damaged or destroyed property** and
  **Physical counts of property**.

The **Reports** tab also shows:

- **Lapsing schedule**: each PPE item's cost, monthly depreciation, accumulated depreciation, book value and months
  left. Filter by **Class**.
- **Employee accountability**: what an **Employee** holds and held, **As of** a date.
- **Under warranty**: property still under warranty.
- **Inactive property**: items with no movement since the date you choose.

The **Forms** tab gives the GAM property forms. **Print a COA report** at the top prints the RLSDDP, RLSDDSP, IIRUP,
IIRUSP, WMR, RSPI and RegSPI for the dates you choose, and the **SPC** and **SPLC** of a **Semi-expendable class**.
On the RLSDDP and RLSDDSP lists, **Print form** prints the report of one item. Below, choose the **Form** and the
dates (**From** and **To**, or **As of**) to see it on screen:

- **RLSDDP** and **RLSDDSP**: lost, stolen, damaged or destroyed property, and semi-expendable property, at carrying
  amount;
- **IIRUP** and **IIRUSP**: unserviceable property, with its disposal;
- **WMR**: waste materials disposed, with the record of sale;
- **RSPI**: semi-expendable property issued on ICS;
- **RRP** and **RRSP**: property returned;
- **SPLC**: the semi-expendable property ledger card of a class;
- **Report on lease of real properties** (see above).
