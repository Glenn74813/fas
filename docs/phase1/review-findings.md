# Findings from the user-manual review (2026-10-29)

Writing the user manual meant reading every screen and the service behind it. These are the defects that turned up,
numbered for reference. **Status** says what was done: *fixed* (in increment 47), or *open* with the reason. The release
notes list what is still open.

| # | Area | Finding | Status |
|---|---|---|---|
| R01 | Budget | No screen requests a budget override, yet three screens tell users to get one approved; under hard control a short document cannot proceed | fixed (the Overrides list still shows a purchase request, order or requisition by its reference, not its number) |
| R02 | Workflow | No screen reassigns an open approval task, though the workflow administrator may | fixed (new list of every open task for the workflow administrator) |
| R03 | Workflow | Delegations offer only three document types besides "All document types" | fixed |
| R04 | Receivables | Overdue cash-advance statements have no screen | fixed |
| R05 | Inventory | A draft IAR cannot be cancelled from the screen | fixed |
| R06 | Inventory | A physical count cannot be cancelled from the screen, though a refusal message tells users to cancel it | fixed |
| R07 | Property | Draft transfers and disposals cannot be cancelled from the screen | fixed |
| R08 | Payables | A payment request cannot be linked to a purchase order from the screen | fixed |
| R09 | Payables | An expense schedule cannot name its supplier from the screen | fixed |
| R10 | Billing | **Mark sent** cannot take an e-mail address when the customer has none | fixed |
| R11 | Treasury | Bank account requests awaiting approval are not shown | fixed |
| R12 | Treasury | The cash disbursement reports are reachable only from Petty cash, not by a disbursing officer | fixed |
| R13 | Treasury | The Positive Pay file's dates are fixed to this year | fixed |
| R14 | Approvals | Some document types have no name or **Open** link on Approvals | fixed |
| R15 | Accounting | The posting-rule picker lists only 4 of the events the modules post | fixed |
| R16 | Receivables | Read-only roles (the auditor) cannot reach Employee receivables | fixed |
| R17 | Payables | The server lets any AP clerk request cancellation of an approved voucher, not only its preparer | fixed: kept on the server (approval still needed; a clerk who leaves must not strand vouchers), and the screen now matches |
| R18 | Accounting | Stopping a recurring journal does not require a reason on the server | fixed |
| R19 | Treasury | A bank account can be closed with a balance or outstanding checks | fixed |
| R20 | Suppliers | The tax category is free text; a mistyped one withholds nothing, silently | fixed |
| R21 | Reports | An ad hoc CSV export stops at the row limit without telling the user | fixed |
| R22 | Everywhere | Refusals name raw permission codes ("Missing permission acct:journal:approve") | fixed |
| R23 | Everywhere | Banners and messages name raw setting keys, posting-rule codes or clarification numbers | fixed |
| R24 | Everywhere | Status, module, document-type and change-kind codes shown raw or lower-cased | fixed |
| R25 | Notifications | Due times in notices are raw UTC timestamps; some screens use the browser's time zone; Home shows a notice's UTC date | fixed |
| R26 | Property | "My accountability" shows a garbled not-found message | fixed |
| R27 | Accounting | The inter-branch amount message says "centavos" although pesos are entered | fixed |
| R28 | Procurement | The Generate dialog and the framework call-off text describe the wrong behaviour or tab | fixed |
| R29 | Billing | The **Cancel draft** dialog explains the approval of a finalized bill | fixed |
| R30 | Reports | The ad hoc page subtitle omits the property register | fixed |
| R31 | Budget | The Overrides tab ignores the fiscal year chosen above it | fixed |
| R32 | Inventory | Unit cost in the valuation table is not formatted as an amount | fixed |
| R33 | Receivables | **Receipt / invoice no.** in a liquidation is required but not marked | fixed |
| R34 | Payables | The transmittal slip offers only the vouchers on the current page | fixed |
| R35 | Treasury | On Checks › To prepare, one date field feeds three dialogs | fixed |
| R36 | Accounting | Inter-branch entries and foreign-currency revaluations post without approval and cannot be reversed | open: PCSO to decide whether these system postings need a second person, and how a wrong one is undone (question 113) |
| R37 | Treasury | A check may be dated any day | open: PCSO to state the rule on check dates (postdating, back-dating) (question 114) |
| R38 | Budget | A returned amendment or override ends rejected, where a returned proposal goes back to draft | open: kept as built (an amendment or override is re-requested, not corrected); PCSO to confirm (question 115) |
