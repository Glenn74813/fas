# Sequence diagrams (MP 23-06)

The main interactions between the user, the modules and outside systems, as the code does them. Module names are
those of the [component diagram](components.md); every request passes the security filters first (session or API
token, CSRF, permission check), and every change writes an audit entry, which the diagrams leave out.

Written from the code on 2026-10-29.

## 1. A manual journal: submit, approve, post

```mermaid
sequenceDiagram
  actor Maker as Accountant (maker)
  actor Approver as Approver
  participant UI as Web screens
  participant ACCT as Accounting
  participant WF as Workflow
  participant NTF as Notifications
  participant DB as SQL Server

  Maker->>UI: Journal entries › New, lines, Submit
  UI->>ACCT: POST /api/v1/accounting/journals (then /submit)
  ACCT->>ACCT: validate: balanced, open period, postable accounts, validation rules
  ACCT->>DB: journal DRAFT → PENDING_APPROVAL
  ACCT->>WF: start JOURNAL workflow (amount, fund)
  WF->>DB: instance and first step's task
  WF->>NTF: "Approval needed" to holders of the step's permission
  NTF-->>Approver: bell notice (and e-mail when configured)
  Approver->>UI: Approvals › open task › Approve
  UI->>WF: POST /api/v1/workflow/tasks/{id}/approve
  WF->>WF: refuse if the approver is the maker, next step or finish
  WF-->>ACCT: InstanceCompleted(APPROVED)
  ACCT->>DB: number the journal, post lines to the ledger, status POSTED (one transaction)
  WF->>NTF: the outcome to the maker
```

## 2. Paying a supplier: voucher, check, release

```mermaid
sequenceDiagram
  actor Clerk as AP clerk
  actor Approver as Approver
  actor Cashier as Disbursing officer
  actor Signatory as Signatories
  participant AP as Accounts payable
  participant BUD as Budget
  participant WF as Workflow
  participant ACCT as Accounting
  participant CHK as Check management

  Clerk->>AP: prepare and submit the voucher
  AP->>BUD: check available budget (soft warning or hard stop by setting)
  AP->>WF: start DV workflow
  Approver->>WF: approve
  WF-->>AP: InstanceCompleted(APPROVED)
  AP->>ACCT: post the voucher journal (expense, taxes withheld, payable)
  AP->>BUD: record the obligation
  Cashier->>CHK: prepare the check for the approved voucher
  CHK->>AP: claim the voucher's payment (no second payment can start)
  Signatory->>CHK: first and second signature
  Cashier->>CHK: release to the payee
  CHK->>ACCT: post the payment journal (payable, cash in bank)
  CHK->>AP: released: voucher becomes PAID
```

## 3. Collecting: order of payment, receipt, deposit

```mermaid
sequenceDiagram
  actor Unit as Requesting unit
  actor Cashier as Collecting officer
  participant CASH as Cash management
  participant ACCT as Accounting
  participant BREC as Bank reconciliation

  Unit->>CASH: issue an order of payment (payor, nature, amount)
  Cashier->>CASH: issue the official receipt against the open order
  CASH->>CASH: next number from the receipt series (allocated, never reused)
  CASH->>ACCT: post the collection journal
  CASH-->>Cashier: printable receipt
  Cashier->>CASH: deposit the day's undeposited receipts
  CASH->>ACCT: post the deposit journal
  Note over BREC: later, the bank statement is imported and the deposit matched
```

## 4. An online payment of a bill

```mermaid
sequenceDiagram
  actor Customer
  participant BILL as Billing
  participant GW as Payment gateway
  participant ACCT as Accounting

  Customer->>BILL: opens the payment link of an open bill
  BILL->>GW: create the payment intent (amount, reference)
  BILL-->>Customer: redirect to the gateway
  Customer->>GW: pays
  GW->>BILL: POST /api/v1/payments/callbacks/{gateway} (no session)
  BILL->>BILL: verify the gateway's signature before touching the database
  alt signature not valid
    BILL-->>GW: 401, and a security event is recorded
  else valid
    BILL->>GW: ask the payment's status, server to server
    alt paid for the right amount, not yet settled
      BILL->>ACCT: post the collection, apply it to the bill
    else amount differs
      BILL->>BILL: hold as MISMATCH for a person to review
    end
    BILL-->>GW: 204 (repeated callbacks change nothing)
  end
```

## 5. Sending a message to another system (the outbox)

```mermaid
sequenceDiagram
  participant MOD as A module
  participant INTG as Integration (outbox)
  participant DB as SQL Server
  participant RELAY as Outbox relay (each node)
  participant EXT as Other system

  MOD->>INTG: enqueue(channel, message) in the module's own transaction
  INTG->>DB: outbox row (sent only if the business change commits)
  loop every few seconds
    RELAY->>DB: claim due messages (short transaction, nodes never claim the same row)
    RELAY->>EXT: deliver, signed, outside any transaction
    alt accepted
      RELAY->>DB: SENT, with the attempt recorded
    else failed
      RELAY->>DB: retry later (exponential back-off with jitter), after the last attempt DEAD
      RELAY-->>INTG: dead letter: integration administrators alerted
    end
  end
```

## 6. A bulk import

```mermaid
sequenceDiagram
  actor Uploader
  actor Approver
  participant IMP as Imports
  participant MOD as Owning module
  participant WF as Workflow

  Uploader->>IMP: upload the file (type, size and row limit checked)
  IMP->>MOD: validate each row with the module's own rules
  IMP-->>Uploader: preview: valid rows and errors per row
  Uploader->>IMP: submit (only when valid)
  IMP->>WF: start the import's workflow
  Approver->>WF: approve
  WF-->>IMP: InstanceCompleted(APPROVED)
  IMP->>MOD: commit the rows in one transaction
```
