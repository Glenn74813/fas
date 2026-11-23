# Increment 43: online payments, post-restore checks, and the last register passes

**Date:** 2026-10-27 · **Scope:**
- the payment gateway layer (MP 14-01 to 14-04; TOR 26.1.3);
- the recovery demonstration of documents and the audit trail (MP 19-07);
- register passes for scaling (MP 20-02), detail pages (MP 21-04), validation feedback, exceptions, export and print (MP 21-05), and the test strategy (MP 22-01 to 22-05).

**Status:** built and tested on SQL Server 2025 (§2). The open points are in CL-107. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| Online payment of bills | A bill with a balance gets a **payment link** to the gateway's own hosted page, so no card number or CVV ever reaches the FAS.<br>• **Confirmation:** a payment is recorded against the bill only after the gateway's own status, asked server to server, says it is paid for the expected amount. The gateway's callback must carry a valid signature, and even then it only prompts that question. A forged callback gets 401 and is reported to security monitoring.<br>• **Once only:** each gateway reference is recorded once, however many callbacks arrive.<br>• **Reconciliation:** a job asks about every pending link every five minutes.<br>• **Exceptions:** a different amount, or a payment that cannot be recorded (for example with no approved payment order), is held as "needs checking" for a person.<br>• **Refunds:** refunds go back through the gateway, and the recorded payment then goes for voiding through its usual approval.<br>Gateways are adapters of the new `billing.PaymentGateway` interface. Until PCSO names its providers, only a simulator exists, on test servers. | MP 14-01 to 14-04 |
| Post-restore checks | The recovery checks now also verify:<br>• the audit trail's hash chain, so no entry is missing or altered;<br>• every attached document is in the file store with the SHA-256 recorded at upload.<br>With the database restore test (increment 42) and the balance, stock and queue checks, this demonstrates recovery of the database, documents, audit logs and queues. | MP 19-07 |
| Register passes | Recorded what was already built:<br>• **Scaling (MP 20-02):** stateless nodes with sessions in the database; background jobs that claim their rows atomically across nodes; pooled connections; indexed queries; reference data deliberately not cached per node, so approved changes apply everywhere at once.<br>• **Detail views and source documents (MP 21-04).**<br>• **Validation feedback, exception reports, export and print (MP 21-05).** | MP 20-02, 21-04, 21-05 |

## 2. Test evidence (run on 2026-10-27, SQL Server 2025 in Testcontainers)

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 170 | pass |
| SQL Server ITs from increments 1–42 | 222 | pass |
| **BillingIT**, new test:<br>• a forged callback is refused;<br>• a genuine callback for an unpaid link changes nothing;<br>• the paid link is recorded once though the callback is repeated, and the bill is paid;<br>• a different amount is held for a person with nothing recorded;<br>• a refund, and no refund twice;<br>• no card column exists anywhere in billing. | 1 | pass |
| **Total** | **393** | **pass** |

The recovery checks test also runs the new audit-chain and documents checks.

Frontend: typecheck and 83 tests pass. The API contract covers 449 spec paths.

E2E: the full run passed 43 of 44 tests. The new payment-link test failed because it checked for the button before the bill dialog had loaded. The test was corrected to open the open bill and wait, and its spec file then passed 4 of 4 on a fresh portal.

## 3. Migrations

`V7_2__online_payments.sql`: `bill.payment_intent`.

## 4. State of the system

Every TOR and master-prompt requirement that can be built without PCSO's input is now built:

| Register status | Rows |
|---|---|
| Built, waiting for acceptance testing | 451 |
| Not started (all non-software: deliverables, training, rollout, warranty, contract) | 69 |
| Blocked on PCSO information | 38 |
| Designed (infrastructure, compliance confirmations) | 35 |

The blocked rows wait for:
- report formats;
- file specifications;
- tax computations;
- the digital signature provider;
- workload figures and the HA set-up.

The not-started rows are project deliverables: UML and manuals, the independent vulnerability assessment and penetration test, acceptance testing, training and rollout.
