# TOR 17: our placeholder rules and layouts in use

Every TOR 17 feature works today. In the demo the settings run as approved demo versions (proposed by Ivan Config
Maker, approved by Joy Config Approver, `PettyCashMatchingDemo`); in a new installation each is shown on the Settings
screen as a marked PLACEHOLDER and is not in force until a maker proposes it and another person approves it. None needs
a code change, and nothing is asked of PCSO: PCSO may replace any of them. Register: CL-115 and CL-066 in
docs/phase0/L-clarification-register.md.

| # | Item | Value in use (placeholder, filled) | Source |
|---|---|---|---|
| a | Cash advances from the fund allowed | Allowed, through a petty cash voucher | GAM 2016 Vol. I ch. 6 Sec. 38 (utilization and liquidation of cash advances from the PCF) |
| b | Days to liquidate an advance | 5 days | GAM Sec. 14 and COA Circular 97-002: liquidated as soon as the purpose is served; no number of days is fixed, so 5 days is our placeholder |
| c | Replenishment point | Cash on hand at 25% of the imprest | GAM Sec. 35: replenished as soon as disbursements reach at least 75% of the fund |
| d | Cash count difference without explanation; who settles a shortage | 0.00: every difference explained; the custodian settles a shortage | GAM Sec. 42-43: a shortage is a receivable from the custodian, an overage miscellaneous income; PD 1445 Sec. 105: the accountable officer is liable |
| e | Certification in lieu of a receipt | Accepted for an expense of up to 300.00 (enforced) | COA Circular 2017-001 (Certification of Expenses not Requiring Receipts) |
| f | Layout of the receipts schedule on the PCV | Our own schedule under the COA form: receipt, number, date, supplier/TIN, particulars, account, amount, total, liquidation | The COA PCV form has no receipts table; the schedule follows the PCV and receipts kept under GAM Sec. 36-38 |
| g | Ceiling per transaction; splitting; excluded accounts | 15,000.00; 1 day; salaries (50101010) | GAM Sec. 35: not exceeding 15,000.00 for each transaction unless allowed by law or COA |

Each is filled and in use: in the demo as an approved demo version, in a new installation as the marked placeholder
on the Settings screen (cash.petty-cash-liquidation, cash.petty-cash-rules) or the sample layout, for PCSO to confirm
or replace under Settings or Document templates. Sources are cited in the placeholder notes and in the settings'
descriptions (migration V15_3). Sources read: GAM 2016 Vol. I ch. 6 (a third-party copy, not COA's own page),
COA Circular 2017-001 (agency-hosted copies); the PD 1445 Sec. 105 reference is from the decree as commonly cited.
