# Increment 23: Property forms and the lease register

**Date:** 2026-10-26 · **Scope:** the TOR 22.9.1 property forms not yet built:
- WMR (5);
- RLSDDP (6) and RLSDDSP (25);
- IIRUP (8) and IIRUSP (26);
- Receipt of Returned Property (12) and RRSP (22);
- the Report on Lease of Real Properties (16);
- the Semi-expendable Property Card (18) and SPLC (19);
- RSPI (23).

**Status:** built and tested on SQL Server 2025 (§2). Not built yet: the exact GAM print layouts with signature blocks (CL-088), and billing or paying lease rentals.

The open points are in CL-088. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | Register |
|---|---|---|
| RLSDDP / RLSDDSP | Property reported lost, stolen, damaged or destroyed in a period, PPE or semi-expendable, with:<br>• the custodian at the time and the office;<br>• cost and carrying amount;<br>• the circumstances recorded with the report. | TOR 22.9.1(6), (25) |
| IIRUP / IIRUSP | Unserviceable property as of a date, with:<br>• date acquired, particulars and quantity;<br>• unit cost, accumulated depreciation and impairment, and carrying amount;<br>• the remarks of the inspection;<br>• once disposed in the year, its disposal: number, mode, date, status and proceeds. | TOR 22.9.1(8), (26) |
| WMR | What approved disposals let go in a period, with mode, carrying amount and the record of sale. | TOR 22.9.1(5) |
| RSPI | The ICS issued in a period, by responsibility center and custodian, with unit cost and amount. | TOR 22.9.1(23) |
| RRP / RRSP | Property returned in a period, by return document, with who returned it and its condition. | TOR 22.9.1(12), (22) |
| SPLC | Per semi-expendable class: receipts (acquired, returned, voided ICS) and issues (ICS, disposals), with the balance in store in quantity and amount, from the balance brought forward. The Semi-expendable Property Card is the property card of a semi-expendable item. | TOR 22.9.1(18), (19) |
| Lease register | Leases with PCSO as lessor or lessee:<br>• the property, its location and area, and the other party;<br>• the contract and its term;<br>• monthly and annual rental, deposit and escalation;<br>• fund and office.<br>The report lists the leases in force on a date, flags those ending within 90 days, and totals the monthly income and expense. A lease can be terminated early with a reason. | TOR 22.9.1(16) |
| UI | A **Forms** tab on **Property**, with every form, the period or date, and Print. The lease report has **Register lease** and **Terminate**. | MP §21 |
| Demo portal | Two leases: a canteen space leased out, and a warehouse rented that ends within 90 days. | — |

**Permissions:** the forms need `fa:read`, and registering or terminating leases needs `fa:asset:manage`.

**Design note:** the forms are read straight from the register, the asset history, accountabilities, transfers and disposals, so they need no new records.

## 2. Test evidence (run on 2026-10-26, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring | 143 | pass |
| SQL Server ITs from increments 1–22 | 171 | pass |
| **PropertyOpsIT** (new test):<br>• **RLSDDP:** a printer reported stolen appears with its carrying amount and the police report, and not in the semi-expendable version;<br>• **IIRUP:** a copier reported unserviceable appears with its carrying amount (40,000 less 11,400) and the remarks;<br>• **disposal:** once sold at auction for 2,500, the IIRUP shows the mode, the status and the proceeds, and the WMR the record of sale;<br>• **RSPI, RRSP and SPLC:** a chair issued on an ICS and returned appears in the RSPI with its custodian and in the RRSP with who returned it; its ledger card runs 1, 0, 1; a PPE class is refused;<br>• **leases:** a canteen lease shows its annual rental and ending soon; a duplicate contract is refused; it is in force, then gone after termination; users without the right are refused. | 1 | pass |
| **Total** | **315** | **pass** |

Frontend: typecheck and 52 tests pass (new: the form queries). The API contract covers 358 spec paths.

E2E: 20 tests, all passing. New: Pat sees both demo leases (one ending soon, with the monthly rental income), then opens the RSPI.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Layout | GAM columns on screen and in print; not the exact GAM forms | CL-088 (a) |
| Carrying amounts | As they stand now | CL-088 (b) |
| Lease rentals | Recorded, not billed or paid | CL-088 (c) |

## 4. Migrations

`V5_3__property_forms.sql`: the lease register (`fa.lease`). Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Inventory valuation and ad hoc reports, and multi-warehouse reconciliation (TOR 23.18, 23.22(5), 23.25).
2. The remaining billing items (recurring and consolidated billing, penalties, payment history).
3. A reconciliation pass over the register.
