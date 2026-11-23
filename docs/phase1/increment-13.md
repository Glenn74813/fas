# Phase 4 · Increment 13: PPE and semi-expendable property

**Date:** 2026-10-23 · **Scope:** new module `fixedassets` (schema `fa`) covering:
- asset classes;
- the property register with property cards;
- registration from accepted deliveries and of opening property;
- PAR/ICS accountability;
- transfers and returns;
- monthly depreciation and the lapsing schedule;
- status reports and disposal by an approved mode;
- employee accountability.

TOR 22.1, 22.4.2–22.4.4, 22.4.13, 22.4.15, 22.5, 22.7.1, 22.8.1, 22.9.

**Status:** built and tested on SQL Server 2025 (§2). Not yet built:
- Barcodes and label printing, and mobile scanning (TOR 22.4.11, 22.6, 22.10–22.12).
- Impairment (22.4.17–18), capitalised repairs and reclassification (22.4.14, 22.4.16).
- Physical count of PPE (RPCPPE) and found/missing lists; leased real property; relief from accountability and payment for lost property.
- Configurable mandatory fields (22.4.4).
- Editing an asset's details from the screen. The API exists; the UI only shows the details.
- The COA layouts of the PAR, ICS, PC/SEPC, PTR/ITR, IIRUP, RLSDDP and WMR.

All are listed in CL-078. Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Classes | Each class is **PPE** (capitalised and depreciated, with its useful life in months and residual value as a percentage of cost) or **semi-expendable** (expensed when issued on an ICS). Classes are approved by the chief accountant (`FA_CLASS`). The class code is the subtype of the `FA/…` posting rules and can appear in property numbers. | TOR 22.1.1, 22.1.3 · MP-10.1-01, 10.3-01 |
| Register from deliveries | Accepted deliveries charged to an account (not stock items) are listed for registration. The property officer registers them per unit, with serial, model and location, numbered from `PROPERTY_NUMBER` (scoped by fund, office and class).<br>• Cost is the delivery's value at the PO price, split per unit to the centavo.<br>• **The class's `FA/ASSET` account must be the account the delivery was charged to**, so the register and the GL agree; registration itself posts nothing.<br>• A delivery cannot be registered twice.<br>• If PCSO sets `fa.capitalization-threshold`, the class kind is checked against the unit cost. | TOR 22.4.2–22.4.4, 22.4.13 · MP-10.1-02, 10.1-03 |
| Opening property | Property held before the system can be registered with the depreciation already recorded, approved by the property approver (`FA_REGISTER`). It posts nothing; its balances come from the opening journal. | MP-10.3-09 |
| Status | An asset can be reported for repair, unserviceable, lost, stolen, damaged or destroyed, with the report it is based on (RLSDDP, IIRUP), and put back in service after repair. Lost or destroyed property stays on the custodian's accountability until it is disposed. | TOR 22.4.12, 22.8.1 · MP-10.3-07 |
| PAR / ICS | Property in storage is assigned to an active employee, per item or as a group: PPE on a **PAR**, semi-expendables on an **ICS**, one kind and fund per document. Issuing numbers it and records the end-user's acceptance.<br>Semi-expendables are **charged to expense on their first ICS** (Dr `FA/SEMI_EXPENSE` / Cr `FA/ASSET`).<br>A PAR/ICS can be voided with a reason while none of its items has moved on: the items return to storage and the ICS expense is reversed. Voided documents stay listed. | TOR 22.5.1–22.5.5 · MP-10.2-06, 10.4-03, 10.4-04 |
| Transfers and returns | **PTR/ITR** to another employee (and office), or return to storage (**RRP/RRSP**), with each item's condition. Numbered `PROPERTY_TRANSFER` and approved by the property approver (`FA_TRANSFER`).<br>On approval the items leave the holder's PAR/ICS, which closes once empty, and a transfer issues a new PAR/ICS to the receiver. When PPE moves to another office, the GL moves its cost and accumulated depreciation with it. | TOR 22.7, 22.8.1, 22.9.1(7), (12), (21), (22) · MP-10.3-05, 10.4-07, 10.4-14, 10.4-15 |
| Depreciation | A monthly run straight-line depreciates every PPE not disposed, catching up any months not yet run, and ends each asset exactly at its residual value. The first month comes from PCSO's `fa.depreciation-policy` (same month or next).<br>The chief accountant approves the run (`FA_DEPRECIATION`); it then posts Dr `FA/DEPRECIATION_EXPENSE` / Cr `FA/ACCUMULATED_DEPRECIATION` per class, fund and office. A month cannot be run twice. A posted run is never recomputed, and approval is refused if an asset changed after the run was prepared. | MP-10.3-02, 10.3-09 |
| Disposal | By a mode from PCSO's `fa.disposal-modes`; modes that bring no proceeds refuse them. Property in storage, or reported unserviceable, lost or destroyed, can be disposed; issued property must be returned first. Numbered `PROPERTY_DISPOSAL` and approved (`FA_DISPOSAL`). Per asset it posts:<br>• Dr accumulated depreciation;<br>• Dr proceeds (`FA/DISPOSAL_PROCEEDS`);<br>• Cr asset at cost;<br>• the difference to `FA/DISPOSAL_GAIN` or `FA/DISPOSAL_LOSS`.<br>Semi-expendables already expensed record only proceeds. | TOR 22.7.1 · MP-10.3-07 |
| Reports | • **Asset master list** with search and totals.<br>• **Property card / SEPC**: every event with document, custodian, office, amounts and status.<br>• **Lapsing schedule**: cost, monthly charge, accumulated, book value and months left, filtered by class, office, custodian, supplier or location.<br>• **Employee accountability** as of a date, with the history of items held.<br>• **Under warranty**.<br>• **ICS register** (RegSPI) through the PAR/ICS list. | TOR 22.1.2, 22.4.15, 22.9.1(2), (14), (18), (20), 22.9.2 · MP-10.4-02, 10.4-12, 10.4-17, 10.4-21, 10.4-22 |
| Employees | Accounts receivable's employee master is now published (`EmployeeDirectory`) for assignments. | TOR 22.5.1 |
| Roles | PROPERTY_OFFICER and PROPERTY_APPROVER (they cannot be held by the same person, SOD-06). The chief accountant approves classes and depreciation. | F §4 |
| UI | **Property (PPE)** page with tabs: register (deliveries to register, master list, property card with status reports, assign on PAR/ICS, opening property), PAR/ICS (acceptance, void, print), transfers and returns, depreciation, disposals, reports, classes. Approvals label and link the five new workflows. | MP §21 |
| Demo portal | Users **Pat** (property officer) and **Ray** (property approver). Demo classes ICT (PPE: 60 months, 5%) and FURN (semi-expendable), with accounts and rules; demo series, depreciation start and disposal modes; a second employee; an approved PO of laptops and chairs. | — |

**Not seeded (PCSO must approve before use):** classes, useful lives and residual values; `fa.depreciation-policy`, `fa.disposal-modes` and `fa.capitalization-threshold`; the five number series and their formats; all `FA/…` posting rules.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring (new: DepreciationTest 5) | 131 | pass |
| SQL Server ITs from increments 1–12 | 117 | pass |
| **FixedAssetsIT** (new), deliveries to property:<br>• 2 laptops at 60,000 and 3 chairs at 4,000 accepted; the wrong class is refused (account mismatch).<br>• Laptops registered with numbers `YYYY-CLASS-FUND-…`, residual 3,000, depreciation from next month; a second registration of the same delivery is refused.<br>• A PAR posts nothing and is acknowledged; PPE and semi-expendables cannot share a document.<br>• An ICS for 2 chairs expenses 8,000. Voided, it reverses and the chairs return to storage; issued again, it expenses again.<br>• The laptop is transferred to an employee of another office: a new PAR is issued, the old one closes, and 60,000 moves between the offices. The preparer cannot approve.<br>• Property card: acquired → issued → transferred → issued.<br>• Employee accountability: the chairs held (8,000), the laptop in history. The warranty list includes the laptop. | 1 | pass |
| **FixedAssetsIT** (new), opening property, depreciation and disposal:<br>• A printer bought a year earlier (24,000) is approved. This month's run catches up 12 months, 4,560; a second run while one is open and a second run of the month are both refused. Posted: book value 19,440; lapsing shows 380.00 a month and 48 months left.<br>• Reported unserviceable. Destruction refuses proceeds. A public auction for 5,000 posts loss 14,440, clears accumulated depreciation, records proceeds 5,000 and credits the asset 24,000.<br>• Card: acquired → depreciated → status → disposed. | 1 | pass |
| **FixedAssetsIT** (new), return before disposal: issued property cannot be disposed. Returned to storage, the PAR closes; destroyed without proceeds, the whole cost is a loss. | 1 | pass |
| **FixedAssetsIT** (new), the workflows and setting keys are registered. | 1 | pass |
| **Total** | **252** | **pass** |

Frontend: typecheck and 38 tests pass (new: status labels, PAR vs ICS, grouping on one document).

**Checked in the portal:**
1. Sol received the demo PO of 2 laptops at ₱58,000 and 4 chairs at ₱3,500, and Ike accepted it.
2. In the UI, Pat registered the laptops as **2026-ICT-OPERATING-000001/2** and the chairs as **2026-FURN-OPERATING-000001–4**. Pat then selected a laptop and issued **PAR-OPERATING-2026-00001** to Zed.
3. The rest was scripted:
   - **ICS-OPERATING-2026-00001**: 2 chairs to Yna (₱7,000).
   - **PTR-OPERATING-2026-00001**: the laptop from Zed to Yna, approved by Ray, issued as **PAR-OPERATING-2026-00002**.
   - An opening printer of ₱24,000 bought a year earlier, approved by Ray.
   - This month's depreciation: 12 months, ₱4,560, approved by Carla.
   - The printer reported unserviceable and auctioned for ₱3,000 as **DSP-OPERATING-2026-00001**: loss ₱16,440.
4. Trial balance:
   - ICT equipment ₱92,000: ₱116,000 for the laptops less the ₱24,000 printer, whose opening balance would come from the opening journal.
   - Semi-expendables ₱7,000 on hand; semi-expendable expense ₱7,000.
   - Accumulated depreciation cleared to 0; depreciation expense ₱4,560.
   - Proceeds ₱3,000; loss ₱16,440.
5. The printer's card shows acquired → depreciated → status → disposed. The reports tab shows the laptops at ₱918.33 a month for 60 months, under warranty.

**Found while testing:**
1. The test series formats used long names that are not valid number prefixes.
2. My test date was a month off.
3. A depreciation event dated at a month end still in the future sorted after today's events on the property card. Events now carry the posting date.
4. In the portal, serials typed while the class menu was still open were lost. That was input, not code: the next registration saved its serial. The laptops' serials were then set through the details API.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Register and GL | The IAR posts the asset cost; registration posts nothing; the class account must match | CL-078 |
| Semi-expendables | Expensed on first ICS; stay expensed when returned | GAM, CL-078 |
| Office of an asset | Changes only by transfer, which moves cost and accumulated depreciation | CL-078 |
| Depreciation | Straight line monthly to residual value; start month from the approved policy; no budget effect | CL-078 |
| Opening property | Register only, approved; balances from the opening journal | CL-078 |
| Disposal | Approved modes; proceeds as a receivable account; issued property returned first | CL-078 |

## 4. Migrations

`V4_4__fixed_assets.sql`:
- schema `fa`: classes, assets, asset events, PAR/ICS with lines, transfers with lines, depreciation runs with lines, disposals with lines;
- permissions, the two roles with their SOD rule, the five workflows, and the three setting keys.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. **Billing and e-invoice** (TOR 26).
2. **Property, rest:** physical count of PPE and semi-expendables (RPCPPE/RPCSP) with barcodes; impairment; capitalised repairs and reclassification; asset detail editing on screen; COA forms.
3. Late-delivery penalties on matched vouchers; debit memos for returns after invoicing (CL-077).
