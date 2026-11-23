# State diagrams (MP 23-08)

How the main documents change status, as the code does it. Each module's statuses are its own; the document
history shows them in the shared lifecycle vocabulary (Draft, Submitted, Pending approval, Approved, Posted, …).
"Approver" always means a holder of the workflow step's permission who is not the document's maker; every change
is audited. The allowed values are enforced by the tables' check constraints (see the
[data dictionary](../data-dictionary/)).

Written from the code on 2026-10-29. When a status or transition changes, update this page in the same change.

## Journal entry (`acct.journal`)

Manual journals go through approval. Journals that the modules post (vouchers, receipts, bills and so on) are
`SYSTEM` journals: they are created and posted in one transaction, and are reversed only when their source document
is cancelled.

```mermaid
stateDiagram-v2
  [*] --> DRAFT : create, or copy a journal
  DRAFT --> PENDING_APPROVAL : submit
  DRAFT --> CANCELLED : maker cancels (reason)
  PENDING_APPROVAL --> POSTED : approver approves
  PENDING_APPROVAL --> REJECTED : approver rejects
  PENDING_APPROVAL --> DRAFT : approver returns for correction
  PENDING_APPROVAL --> CANCELLED : maker withdraws
  POSTED --> REVERSED : its reversal journal is posted
  [*] --> POSTED : module posting (SYSTEM journal)
  REVERSED --> [*]
  REJECTED --> [*]
  CANCELLED --> [*]
```

A reversal is requested as a new `REVERSAL` journal that goes through its own approval; when it is posted, the
original becomes `REVERSED`. A reversal that is returned is rejected instead, since it has nothing to correct.

## Disbursement voucher (`ap.disbursement_voucher`)

```mermaid
stateDiagram-v2
  [*] --> DRAFT : prepare (or from a three-way match)
  DRAFT --> PENDING_APPROVAL : submit (number assigned, budget checked)
  DRAFT --> CANCELLED : maker cancels the draft
  PENDING_APPROVAL --> APPROVED : approver approves (journal posted)
  PENDING_APPROVAL --> REJECTED : approver rejects (number voided)
  PENDING_APPROVAL --> DRAFT : returned, or withdrawn by the maker
  APPROVED --> PAID : check released, or cash payment made
  APPROVED --> CANCEL_PENDING : cancellation requested (no payment in progress)
  CANCEL_PENDING --> CANCELLED : cancellation approved (journal and budget reversed)
  CANCEL_PENDING --> APPROVED : cancellation refused, returned or withdrawn
  PAID --> [*]
  REJECTED --> [*]
  CANCELLED --> [*]
```

## Check (`chk.check`)

Every change is also kept in `chk.check_status_history`. Clearing in bank reconciliation records the cleared date
without changing the status.

```mermaid
stateDiagram-v2
  [*] --> PREPARED : prepare for an approved voucher (claims its payment)
  PREPARED --> PARTLY_SIGNED : first signature
  PARTLY_SIGNED --> AVAILABLE : second signature
  AVAILABLE --> RELEASED : released to the payee (voucher becomes PAID)
  PREPARED --> CANCEL_PENDING : cancellation requested
  PARTLY_SIGNED --> CANCEL_PENDING : cancellation requested
  AVAILABLE --> CANCEL_PENDING : cancellation requested
  CANCEL_PENDING --> CANCELLED : approved (journal reversed, voucher payment released)
  CANCEL_PENDING --> PREPARED : refused (back to the status it had)
  RELEASED --> STALE_PENDING : stale after the configured period
  STALE_PENDING --> STALE : approved (stale journal posted)
  STALE_PENDING --> RELEASED : refused
  STALE --> [*]
  CANCELLED --> [*]
```

A refused cancellation returns the check to whatever status it had before (prepared, partly signed or available),
read from its history.

## Order of payment and official receipt (`cash.order_of_payment`, `cash.receipt`)

```mermaid
stateDiagram-v2
  state "Order of payment" as op {
    [*] --> OPEN : issue
    OPEN --> PAID : receipt issued
    OPEN --> CANCELLED : cancel (reason)
    PAID --> OPEN : its receipt's cancellation approved
  }
  state "Official receipt" as or {
    [*] --> ISSUED : issue against an open order (journal posted)
    ISSUED --> CANCEL_PENDING : cancellation requested (undeposited only)
    CANCEL_PENDING --> CANCELLED : approved (journal reversed, number voided)
    CANCEL_PENDING --> ISSUED : refused
  }
```

## Purchase request and purchase order (`procurement`)

```mermaid
stateDiagram-v2
  state "Purchase request" as pr {
    [*] --> DRAFT
    DRAFT --> PENDING : submit
    DRAFT --> CANCELLED : maker cancels
    PENDING --> APPROVED : approved (budget pre-committed)
    PENDING --> REJECTED : rejected
    PENDING --> DRAFT : returned or withdrawn
    APPROVED --> COMPLETED : every line ordered or cancelled
    APPROVED --> CANCELLED : cancelled with nothing ordered
  }
  state "Purchase order" as po {
    [*] --> PO_DRAFT : from an approved request
    PO_DRAFT --> PO_PENDING : submit
    PO_DRAFT --> PO_CANCELLED : discarded
    PO_PENDING --> PO_APPROVED : approved (budget committed)
    PO_PENDING --> PO_REJECTED : rejected (request quantity freed)
    PO_PENDING --> PO_DRAFT : returned or withdrawn
    PO_APPROVED --> PARTIALLY_SERVED : part delivered
    PARTIALLY_SERVED --> SERVED : rest delivered
    PARTIALLY_SERVED --> PO_APPROVED : deliveries returned
    SERVED --> PARTIALLY_SERVED : part returned
    PO_APPROVED --> CANCEL_PENDING : cancellation requested (nothing delivered)
    CANCEL_PENDING --> PO_CANCELLED : approved (commitment reversed)
    CANCEL_PENDING --> PO_APPROVED : refused
  }
```

The order's statuses carry a `PO_` prefix here only to keep the two diagrams apart; in the system they are
`DRAFT`, `PENDING`, `APPROVED`, `REJECTED` and `CANCELLED`. The served statuses are recomputed from the delivered
quantities whenever goods are received or returned.

## Bill (`bill.bill`)

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> CANCELLED : cancel the draft
  DRAFT --> FINALIZED : finalize (number, receivable journal; a cash sale is also paid at once)
  FINALIZED --> SENT : sent to the customer
  FINALIZED --> PARTIALLY_PAID : part paid
  SENT --> PARTIALLY_PAID : part paid
  FINALIZED --> PAID : paid in full
  SENT --> PAID : paid in full
  PARTIALLY_PAID --> PAID : rest paid
  PAID --> PARTIALLY_PAID : a payment voided
  PARTIALLY_PAID --> SENT : every payment voided (FINALIZED if never sent)
  FINALIZED --> CANCEL_PENDING : cancellation requested
  SENT --> CANCEL_PENDING : cancellation requested
  CANCEL_PENDING --> CANCELLED : approved, no payments (journal reversed, EIS told)
  CANCEL_PENDING --> SENT : refused (FINALIZED if it was never sent)
  PAID --> [*]
  CANCELLED --> [*]
```

## Import (`imp.import_job`)

```mermaid
stateDiagram-v2
  [*] --> FILE_REJECTED : the file cannot be read
  [*] --> HAS_ERRORS : rows have errors
  [*] --> VALIDATED : every row valid
  VALIDATED --> PENDING_APPROVAL : submit
  VALIDATED --> CANCELLED : uploader cancels
  HAS_ERRORS --> CANCELLED : uploader cancels
  PENDING_APPROVAL --> COMMITTED : approved (rows written)
  PENDING_APPROVAL --> REJECTED : rejected, or returned for correction
  PENDING_APPROVAL --> CANCELLED : uploader withdraws
  FILE_REJECTED --> [*]
  COMMITTED --> [*]
```

A returned import ends `REJECTED` with the reason "Returned for correction": the corrected file is uploaded as a new
import.

## Budget proposal (`bud.budget_proposal`)

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> CANCELLED : maker cancels (reason)
  DRAFT --> PENDING_APPROVAL : submit (has lines, none already budgeted)
  PENDING_APPROVAL --> APPROVED : approved (budget lines created)
  PENDING_APPROVAL --> REJECTED : rejected
  PENDING_APPROVAL --> DRAFT : returned or withdrawn
  APPROVED --> [*]
```

Budget amendments go from `PENDING_APPROVAL` to `APPLIED`, `REJECTED` or `WITHDRAWN`; budget overrides from
`PENDING_APPROVAL` to `APPROVED`, `REJECTED` or `WITHDRAWN`, and an approved override becomes `USED` when the
document it was for goes through.
