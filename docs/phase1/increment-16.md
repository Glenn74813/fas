# Phase 4 · Increment 16: Property completion

**Date:** 2026-10-23 · **Scope:** the rest of property management in module `fixedassets`:
- impairment of PPE;
- property tags with QR codes, and scanning;
- the physical count (RPCPPE / RPCSP), with missing items and items found from other offices;
- repair and maintenance;
- inactive property;
- employees seeing their own accountability.

TOR 22.3.3, 22.4.11, 22.4.12, 22.4.17–18, 22.9.1(9)–(11), (13), (17), (24).

**Status:** built and tested on SQL Server 2025 (§2). Not available yet:
- **Impairment:** reversals, and revising residual values.
- **Improvements and reclassification:** capitalised improvements, and moving items between classes (TOR 22.4.14, 22.4.16).
- **Hardware:** a 1D barcode on the 2 × 1 in. label, RFID, and driving a label printer directly.
- **Payment for lost property:** relief from accountability, and printing a range of PAR/ICS.

All are listed in CL-081 (and CL-078). Nothing is `VERIFIED` in the register.

## 1. What was built

| Area | Delivered | TOR / register |
|---|---|---|
| Impairment | An accountant enters the recoverable amount PCSO has determined and its basis (appraisal, inspection, indication of impairment).<br>• Refused if depreciation is not current up to last month, if the amount does not lower the carrying amount, or if it is below the residual value.<br>• The loss is recomputed when the chief accountant approves it (`FA_IMPAIRMENT`), and approval is refused while a depreciation run is open. It posts Dr `FA/IMPAIRMENT_LOSS` / Cr `FA/ACCUMULATED_IMPAIRMENT` by class, fund and office.<br>• Afterwards, depreciation spreads the remaining depreciable amount (carrying amount less residual value) over the remaining months.<br>• Transfers between offices carry the accumulated impairment with them, and disposal clears it.<br>• The property card, lapsing schedule and asset views show it. | TOR 22.4.17–18 · MP-10.3-03 |
| Tags | Each registered item gets a tag number: its property number plus a version (`…-T1`).<br>• The **QR code** carries the tag number and the fields PCSO approves in `fa.tag-fields` (property no., description, class, serial, model, fund, office, acquisition date and cost, custodian, location).<br>• A damaged or lost tag is **replaced** with a reason. The old number is superseded but still resolves: scanning it says the tag was replaced and by which.<br>• The label is laid out for 2 × 1 in. stock (QR code and tag number) and prints through the browser.<br>• **Scan**: keyboard-wedge scanners, or a typed property number, look an item up anywhere (Code 39 start/stop characters are stripped). | TOR 22.4.11, 22.12 · MP-10.5-01, 10.5-03, 10.5-04 |
| Physical count | **Starting** a count for an office, fund and kind takes the items on the records: in storage, issued, under repair, unserviceable or damaged. It is numbered from `PROPERTY_COUNT`, and only one is open per office, fund and kind.<br>**Scanning:**<br>• an expected item is found;<br>• an item recorded at another office is listed as *found at station*;<br>• an unknown code is *not in the register*.<br>Condition and place found are kept.<br>**Submitting** marks the rest **missing**, with their value. The property approver approves the result (`FA_COUNT`); sending it back reopens the count.<br>The report has per-card and per-count quantities, the shortage and its value, and the custodian of record (RPCPPE / RPCSP). The count posts nothing; it is the evidence for the usual status reports, transfers or registrations. | TOR 22.9.1(9)–(11), (17), (24) · MP-10.4-09, 10.4-13, 10.4-16 |
| Repairs | Sending an item puts it under repair, recording the repairer, problem, job order and estimate. It comes back either repaired (in storage, or back with its custodian) or beyond repair, with the repairer's finding: it is then unserviceable, for the IIRUP.<br>A report for the period shows days out, cost and outcome. Costs are paid and posted through accounts payable. | MP-10.3-06 · TOR 22.9.1(13) · MP-10.4-18 |
| Inactive property | Items with no movement since a date (issues, transfers, returns, statuses, repairs, counts, tags), not counting depreciation or detail edits. | TOR 22.4.12 · MP-10.4-20 |
| My accountability | Every signed-in employee sees, and can print, what they hold and held, with no property permission. The employee master links each employee to their FAS sign-in. The sign-in is found only by its exact name, so AR cannot browse the user list, and one sign-in belongs to one employee. | TOR 22.3.3 |
| UI | The **Property** page has new tabs:<br>• **Scan**;<br>• **Physical counts**, with a scan field, live results, submit and print;<br>• **Impairment**;<br>• **Repairs**.<br>The property card adds **Tag** (label preview, issue, replace, history, print), **Send for repair** and **Impair**. The reports gain *Inactive property*. There is a new menu item, **My accountability**, for everyone, and the employee form gains a **FAS sign-in** link. | MP §21 |
| Demo portal | Opening property at HO: a projector issued on PAR to **Yna** (a new demo user with no roles), and two desktop computers in storage. Demo impairment accounts and rules, the count series, and the tag fields. | — |

**Not seeded (PCSO must approve before use):**
- `fa.tag-fields`;
- the `PROPERTY_COUNT` series and its format;
- the `FA/IMPAIRMENT_LOSS` and `FA/ACCUMULATED_IMPAIRMENT` posting rules.

## 2. Test evidence (run on 2026-10-23, SQL Server 2025 in Testcontainers)

```bash
cd backend && ./mvnw verify
```

| Suite | Tests | Result |
|---|---|---|
| Unit, web, architecture, modularity and wiring. New: after an impairment, 562.50 a month and the asset ends at its residual value. | 139 | pass |
| SQL Server ITs from increments 1–15 | 138 | pass |
| **PropertyOpsIT** (new), impairment:<br>• refused for the property officer, below the residual value and above the carrying amount;<br>• 60,000 less 11,400 depreciation, recoverable 30,000: a loss of 18,600 is posted to loss and accumulated impairment;<br>• lapsing shows 562.50 for 48 months;<br>• destroyed: a loss of 30,000, with the accumulated impairment cleared. | 1 | pass |
| **PropertyOpsIT** (new), tags:<br>• the QR code decodes (ZXing) to the tag number with the approved fields;<br>• a replacement needs a reason;<br>• the superseded tag resolves to the item and names the current tag;<br>• a scan with `*…*` and Enter is accepted. | 1 | pass |
| **PropertyOpsIT** (new), count:<br>• 3 expected, and a second open count is refused;<br>• a double scan is counted once;<br>• an item from another office is found at station, an unknown code is reported;<br>• on submit, one is missing (42,000), and the frozen result refuses scans;<br>• approved, the items found get `COUNTED` on their cards. | 1 | pass |
| **PropertyOpsIT** (new), repairs: under repair; a second send is refused; repaired returns it to storage; beyond repair needs the finding and makes it unserviceable; the report lists both. | 1 | pass |
| **PropertyOpsIT** (new), inactive property and self-service:<br>• an untouched item is inactive and an item issued today is not;<br>• a staff member with no roles sees their PAR but not another employee's report;<br>• the sign-in lookup is exact and needs AR rights;<br>• a sign-in cannot be linked twice. | 1 | pass |
| **PropertyOpsIT** (new), the workflows, setting and validator are registered. | 1 | pass |
| **Total** | **283** | **pass** |

**Frontend:** typecheck and 45 tests pass. New: the QR renderer, and the API contract over 300 spec paths.

**E2E** (`npm run e2e`, cold start): **9 pass**. New:
- Yna, with no roles, sees and prints her accountability.
- Pat scans a desktop computer, issues a tag (QR code shown), replaces it, and scanning the old tag says it was replaced.
- Pat counts HO's PPE by scanning the two desktop computers: 2 of 3 found, the projector missing. Ray approves the count.

**SCA:** 177 Maven and 227 npm packages, with 0 findings and the 2 waivers (ZXing 3.5.4 has no advisories).

**Found while testing:**
1. Code 39 cannot fit a tag number this long on a 2-inch label at 203 dpi (it needs about 2.7 in.). The label carries the QR code only, and the question is in CL-081.
2. Inventory already had beans and entities named `CountService` and `PhysicalCount`; the property ones are now `PropertyCountService` and `PropertyCount`.
3. Sign-in names (UPNs) are not unique in the user table, so the lookup returns an account only when exactly one active user matches.

## 3. Decisions and deviations

| Item | Decision | Note |
|---|---|---|
| Recoverable amount | Entered by Accounting with its basis; not computed | CL-081 |
| Depreciation after impairment | Remaining depreciable amount spread evenly over the remaining months | DepreciationTest |
| Tag number | Property number + version; QR code on the label | CL-081 |
| Count effect | Evidence only; no automatic status or posting | CL-081 |
| Employee link | Kept in the AR employee master; exact sign-in name lookup | CL-081 (HRIS, INT-09) |

## 4. Migrations

`V4_7__property_completion.sql`:
- `fa.asset.accumulated_impairment`, and the asset and event CHECK constraints widened;
- new tables `fa.impairment`, `fa.asset_tag`, `fa.physical_count` with lines, and `fa.repair`;
- `ar.employee.fas_user_id`, with a unique filtered index;
- three permissions, the `FA_COUNT` and `FA_IMPAIRMENT` workflows, and the `fa.tag-fields` setting.

Only test databases have seen it; from now on it is append-only.

## 5. Next

1. Billing: credit and debit notes, e-mail delivery, payment gateways, and linking collections to the cash module (CL-079).
2. Property: improvements and reclassification, relief from accountability and payment for lost property, impairment reversal, once PCSO confirms (CL-078, CL-081).
3. Late-delivery penalties, and debit memos for returns after invoicing.
