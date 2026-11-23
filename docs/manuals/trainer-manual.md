# PCSO FAS Trainer Manual (MP 23-17)

For the trainers who teach PCSO staff to use the Financial Accounting System. It sets out the courses, who attends
each, the session plans with their exercises, and how to assess and record the training. The content of each lesson
is in the [user manual](user-manual/README.md); this manual says how to teach it. How trainers themselves are prepared
is in the [train-the-trainer manual](train-the-trainer-manual.md).

The TOR asks for training of all FAS users (TOR 27.7.12): system administrators, accounting and budget personnel, end
users, supervisors and managers (TOR XII). It is given onsite at Head Office, NCL, STBR, Visayas, Mindanao and the
active branches and satellites (TOR 25.02), as one week of onsite training followed by one week of onsite parallel
run (TOR 25.03).

## 1. Principles

- **Teach the job, not the screen.** Each session follows a real piece of work from start to finish: a voucher from
  preparation to the released check, a collection from order of payment to the deposit.
- **Every learner does it.** Demonstrate once, then the learners do the exercise themselves under their own training
  sign-in. Watching is not enough to pass.
- **Maker and checker are different people.** Exercises run in pairs, one preparing and one approving, so learners
  see that the system refuses a maker who tries to approve their own document.
- **Synthetic data only.** The training environment holds invented suppliers, agents and documents (§4). Never bring
  real payees, account numbers or personal data into a session.
- **PCSO's own settings.** Teach with the settings PCSO approved for production (rates, limits, workflows,
  numbering), loaded into the training environment, so that what learners see is what they will meet.

## 2. Courses

Every learner takes the **Foundation** course, then the courses of their role. One course day is about 6 hours of
teaching, in sessions of 60–90 minutes.

| Code | Course | For (roles in the system) | Length |
|---|---|---|---|
| F1 | Foundation: signing in, the screen, Home, approvals, notifications, history, printing | everyone | 0.5 day |
| A1 | Journals, ledgers and statements | Accountant, Chief Accountant, Controller | 1 day |
| A2 | Periods, year-end, chart of accounts, posting rules, cost allocation, foreign currency | Chief Accountant, Controller | 0.5 day |
| T1 | Collections: orders of payment, official receipts, deposits | Collecting Officer, Cashier, Treasurer | 0.5 day |
| T2 | Checks and disbursement: preparation, signing, release, stale and cancelled checks | Check Preparer, signatories, Disbursing Officer, Treasurer | 0.5 day |
| T3 | Bank reconciliation | Bank Reconciler, Treasurer | 0.5 day |
| T4 | Petty cash | Petty Cash Custodian | 0.25 day |
| P1 | Payables: vouchers, taxes withheld, supplier invoices and the three-way match, BIR 2307 | AP Clerk, Department Manager (AP), Chief Accountant | 1 day |
| P2 | Suppliers, payment requests, prepaid and accrued expenses | Supplier Maintenance, Supplier Approver, AP Clerk | 0.5 day |
| R1 | Agents' receivables, remittances, sales and revenue allocation | AR Accountant, AR Supervisor, Revenue Accountant, Legal / Collection Officer | 1 day |
| R2 | Employee receivables and cash advances | AR Accountant | 0.25 day |
| R3 | Billing and e-invoices | Billing Officer, Billing Supervisor | 0.5 day |
| S1 | Procurement | Requisitioner, Procurement Officer, Procurement Approver | 0.5 day |
| S2 | Inventory | Supply Officer, Inspection Officer, Inventory Approver | 0.5 day |
| S3 | Property | Property Officer, Property Approver | 0.5 day |
| B1 | Budget, management and ad hoc reports | Budget Officer, Budget Approver, managers | 0.5 day |
| M1 | For supervisors and managers: approving, dashboards, reports, delegating | every approver role, managers | 0.5 day |
| X1 | Administration: users and grants, configuration, workflows, numbering, templates, imports | Security, Configuration, Workflow and Organization Structure Administrators | 1 day |
| X2 | Operations: health, logs, recovery checks, integrations, audit | System Administrator, Integration Administrator, Auditor | 0.5 day |

X1 and X2 follow the [administrator guide](../ops/administrator-guide.md) and the
[operations manual](../ops/operations-manual.md).

### The onsite week

A typical week at one site. Learners attend the days of their courses, so each one comes for 1 to 3 days.

| Day | Morning | Afternoon |
|---|---|---|
| 1 | F1 (everyone, in groups) | M1; X1 begins |
| 2 | A1 | A2, X1 ends |
| 3 | T1, T2 | T3, T4, X2 |
| 4 | P1 | P2, R2 |
| 5 | R1, R3 | S1–S3, B1; assessment of the open exercises |

In the parallel-run week that follows, the learners do their real day's work in the FAS alongside the current
system. Trainers stay on site, and the results of the two are compared every day (§6).

## 3. Session plans

Each course in §2 has a plan with the same parts. Two are written out in full below as models (F1 and P1). The others
follow the same pattern, using the tasks of their user-manual chapter.

### The parts of a session plan
1. **Objectives:** what the learner can do at the end, as tasks.
2. **Before the session:** sign-ins ready, the data the exercise needs, the user-manual chapter to hand.
3. **Demonstration** (15–20 minutes): the trainer does the task once, saying why at each step.
4. **Exercise** (30–45 minutes): each learner, or each maker-checker pair, does it with their own data.
5. **Check:** the expected result the learner must reach, which the trainer verifies on screen.
6. **Questions and common mistakes** (10 minutes).

### F1 Foundation (all users)

**Objectives:** the learner can:
- sign in and out;
- find the screens of their role;
- read Home;
- approve, return and reject a task with a reason;
- find a notice;
- see a document's history;
- print a document;
- say what each document stage means.

| Step | Content (user manual chapter 1) | Exercise | Expected result |
|---|---|---|---|
| 1 | Signing in, the idle time-out, signing out | Sign in with the training account; leave it idle; sign in again | The learner reaches Home and sees their name |
| 2 | The screen: header, bell, menu by section | Name the menu sections the learner sees, and say why others don't see the same | Only their role's items are listed |
| 3 | Home: tiles, charts, dashboard panels | Open the item a dashboard panel says "needs action" | The linked screen opens |
| 4 | Approvals | In pairs, A submits the prepared journal and B approves it; A then tries to approve one of their own | B's approval succeeds; A is refused |
| 5 | Return for correction | B returns a document with a reason; A corrects and resubmits | The reason reaches A; the document comes back to B |
| 6 | Notifications, history, printing | Open the bell; open **Show history** on the approved document; print it | The history shows submit, return, resubmit and approve |

### P1 Payables (model of a role course)

**Objectives:** the learner can:
- prepare and submit a disbursement voucher with taxes withheld;
- deal with a budget warning;
- enter a supplier invoice and match it to the order and the delivery;
- approve a voucher (approvers);
- cancel an approved voucher through approval;
- print the voucher and BIR Form 2307.

**Before the session:**
- one supplier per learner, with an approved purchase order and an accepted delivery;
- a budget line with little left, for the warning in step 3;
- training sign-ins: an AP Clerk for each learner, and a Department Manager and a Chief Accountant per pair.

| Step | Content (user manual chapter 4) | Exercise | Expected result |
|---|---|---|---|
| 1 | The voucher: payee, particulars, lines, taxes | Prepare a voucher of ₱12,500.00 for "Demo Office Supplies Corp." with expanded withholding tax | The net amount is computed; the voucher is a draft |
| 2 | Submit | Submit it | It gets its number and waits for approval |
| 3 | Budget control | Submit one that exceeds the low budget line | A soft control asks for a reason; a hard control refuses (which one applies depends on PCSO's setting) |
| 4 | Supplier invoice and the three-way match | Enter the supplier's invoice and match it to the PO and the delivery | A matched invoice; a voucher drafted from it |
| 5 | Approval | The approver opens the task and approves | The voucher is approved and its journal posted (see it in **Ledgers**) |
| 6 | Cancellation | Request cancellation of an approved, unpaid voucher; the approver approves | Cancelled; journal and budget reversed |
| 7 | Prints and reports | Print the voucher; print BIR Form 2307 for the supplier; open the aging of payables | The printouts match the screen |

## 4. The training environment

- A separate installation of the release that will go live, with its own database. It is never production, and never
  holds production data.
- **Data:** the chart of accounts PCSO adopted, PCSO's approved settings and workflows, and invented records for the
  exercises: suppliers, agents, customers, items, property, budgets and open documents. The demo data set used to test
  the system (`backend/src/test/java/localportal/DemoData.java`) is a ready starting point. It has the real COA chart
  and one sign-in per role, named after the role (for example *Olga AP Clerk*, *Carla Chief Accountant*).
- **Sign-ins:** one training account per learner, with the roles of their course only, so the menu looks as it will
  at work. Pairs need different people for maker and checker.
- **Reset:** restore the environment from its prepared backup before each course, so every group starts from the
  same data. The [backup guide](../ops/backup-and-recovery.md) has the restore steps.
- **Equipment:** one computer per learner with a current browser; a projector; the printers and scanners PCSO uses,
  for the printing and receiving exercises.

## 5. Assessment

A learner passes a course when, without help, they complete its final exercise and reach the expected result. The
trainer checks the result on screen and records it. A learner who does not pass repeats the exercise, the next day if
necessary. At the end of each course every learner fills in the evaluation form (§7). Results go to PCSO's training
coordinator.

## 6. Parallel run

During the parallel-run week, each office processes its real transactions in both the current system and the FAS.
At the end of each day:

| Check | Compare |
|---|---|
| Collections | receipts issued and deposits in both systems; totals per fund |
| Disbursements | vouchers approved and checks released; totals per fund |
| Books | the day's journals and the trial balance |
| Subsidiary ledgers | payables, receivables and stock balances |

Each difference is explained and logged: a learner's error to retrain, a setting to correct, or a defect for the
supplier (logged as in the [test plan](test-plan.md), §7).

## 7. Records

| Record | When | Kept by |
|---|---|---|
| Attendance sheet: course, date, site, trainer, learner name, position, office, signature | every session | trainer, then PCSO's training coordinator |
| Exercise results: learner, course, exercise, passed or repeated, trainer's initials | every course | trainer |
| Evaluation form: content, pace, materials, trainer, environment (scale of 1 to 5), comments | end of each course | learner, collected by the trainer |
| Parallel-run log: date, office, check, difference, cause, action | every day of the parallel run | site lead trainer |
| Training summary per site: courses held, learners trained and passed, open issues | end of the week | lead trainer |

These records are the evidence for MP 23-34 (training materials, attendance and evaluation records).
