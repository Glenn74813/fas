# A. TOR Analysis — Scope, Dependencies, Contradictions

> v0.1 was written from the master development prompt (MP), and section references in §1 are **MP sections**. **v0.2 update (2026-10-22): the TOR has been received** (`docs/TOR.pdf`, Section VII §§1–30) and reconciled clause by clause in [B-tor-clause-index.csv](B-tor-clause-index.csv). §0 below summarizes what the TOR changed.

## 0. TOR structure and effect on this analysis (v0.2)

| TOR § | Title | MP § |
|---|---|---|
| 1 | Common functionality and features (shared; restated in 2.1 and 10.1) | 5, 15, 18 |
| 2–7 | General Ledger, Chart of Accounts, Journal Entry, Closing, Querying & Reporting, Management Tools | 5 |
| 8–9 | Notifications & Workflow, Data Integration | 15, 18 |
| 10, 15, 17, 18 | Cash Management, Check Disbursement, Petty Cash, Bank Reconciliation | 6 |
| 11–14 | Accounts Payable, Claimant/Vendor/Supplier Master, Processing of Payments, AP entries to GL | 7 |
| 16, 26 | Billing Statement; E-Billing and E-Invoice (incl. BIR EIS) | 13, 14 |
| 19–20 | Revenue Allocation; Journal Entries (revenue) | 8.1 |
| 21 | Budget | 9 |
| 22 | Property, Plant and Equipment (incl. printer and label hardware) | 10 |
| 23 | Inventory | 11 |
| 24 | Procurement | 12 |
| 25 | Accounts Receivable | 8.2–8.3 |
| 27 | Technical requirements (environment, security, API, logging, client, database, supplier deliverables) | 3, 16, 17, 19, 23 |
| 28 | Eligibility of supplier (bid stage) | — |
| 29 | Delivery schedule (incl. rollout to month 20) | 25 |
| 30 | Warranty and support (3 years, 99.5% uptime, SLAs) | — (new) |
| N-I…N-XVI | **TOR narrative** (earlier full document): title, end-user (ABD), background, 12 objectives, scope, contract period, mode of procurement (RA 12009), ABC PHP 180M, compliance areas, implementation-plan contents, testing types, training audiences, bidder qualifications, PCSO responsibilities, payment terms, liquidated damages | 2, 22, 23, 24, 25 |

Effect on the §4 list below:
- **Resolved by the TOR:** #4 (check hard stop: no override, 15.13). #7 is partly resolved: rollout is months 9–20 per 29.6, not inside month 8.
- **Narrowed:** #1 (PFRS for accounting/inventory and GAM for property are both explicit, so only the COA chart and statement formats remain). #5 (gap-free e-invoice numbering is mandatory, 26.3.3.3). #14 ("five levels … or as may be defined by PCSO").
- **Now a TOR conflict:** #2 (TOR 27.1.7 requires the latest commercial versions of all components) and #9 (27.1.2 vs 27.1.8).
- **New:** budget hard control *requires* an override-approval path (21.4). Some system journals need approval before posting (13.3, 15.8). Digital signature in all transactions (27.5.11). 4-year vs 3-year warranty (3.4 vs 30.1). PCSO provides the integration matrix (27.3.19). Performance benchmarks referred to but not defined (27.6.1). **The TOR does not prescribe the Java/Spring/React stack.** It is the project owner's choice and is classified PROP in the register.

## 1. Scope summary by section

| MP § | Area | Scope in one paragraph | Depends on |
|---|---|---|---|
| 1 | Objective | One integrated, browser-based FAS/ERP covering 20 capability areas, delivered incrementally with tests, migrations and acceptance evidence. | — |
| 2 | Requirements & compliance | A traceability register for every TOR requirement. Requirements classified MAND/DER/PROP/CLAR/EXT. "Complete" means persistence, API, permissions, workflow, validation, audit and tests, not just a screen. Alignment with PFRS, COA, GAM, BIR, RA 10173, the PCSO Charter, procurement law and OWASP. | TOR document |
| 3 | Technology stack | Java 17, Spring Boot 3.x, JPA/Hibernate, Flyway, Spring Batch, OpenAPI. React + TypeScript + Vite. **MS SQL Server Enterprise (mandatory).** Entra ID (OIDC/OAuth2, SAML where needed). Cloud, on-prem or hybrid deployment. Modular monolith. | — |
| 4 | Architecture & data | 8 layers, ~31 domain modules, and a full entity catalogue across organization, accounting, cash, AP, AR/agents, revenue allocation, budget/procurement, inventory/property, billing/e-invoicing and governance. Rules for data modeling (decimals, effective dating, soft deactivation, optimistic locking). | §3 |
| 5 | Accounting control framework | Double entry, immutable postings, a lifecycle from Draft to Posted with reversal states, multi-level COA with effective-dated versions, multi-branch and multi-currency, a journal engine (manual, imported, recurring, system), **15 adjustment periods**, soft and hard close, reopening, and the full financial statement set including PCSO fund-utilization statements. | §4, workflow, audit |
| 6 | Cash & banking | Collections, Orders of Payment, receipts, deposits, checks (**at least 2 signatories, a hard stop on insufficient funds with no override**), check status lifecycle with automatic journals, Positive Pay, cash forecasting, and bank reconciliation with import approval. | §5, workflow, AR/AP |
| 7 | AP & suppliers | Separate Operating, Charity and Prize Fund AP with a separate DV series for each, supplier master, RFP and petty cash, 3-way match, budget check, tax computation from effective-dated rules, certificates, penalties, prepaid/accrual schedules and aging. | §5, §9 budget, §12 procurement |
| 8 | Revenue allocation & AR | Allocation of drawn and advance sales by game, date, area, region, branch, agent and fund under effective-dated rules. Sales, remittance and ONCOLL imports, remittance reconciliation classes, caps on fund transfers, aging, dunning, write-offs and employee cash advances. | §5, imports (§18), lottery-system integration |
| 9 | Budget | Preparation, versions and amendments, fund and cost-center dimensions, hard and soft controls, commitments (PR, PO, NOA), utilization including accruals, and an RBU/MBU-style report family. | §5, §12 |
| 10 | PPE & semi-expendable | Registration, receiving/IAR, capitalization, depreciation, impairment, transfer and disposal, the GAM form set (PC, PAR, ICS, PTR, IIRUP, RPCPPE, SEPC, SPLC, RegSPI, RPCSP …), barcode/RFID and thermal printer hardware. | §5, §11, §12, AP |
| 11 | Inventory & warehouse | Item master (codes of 20+ characters), multiple warehouses, perpetual inventory, FIFO and weighted-average costing, RIS, stock card, RSMI, PBC, RPCI, reorder points, five-level approvals, email and SMS. | §5, §12, workflow |
| 12 | Procurement | PPMP, APP, PR with five-level approval, canvass and quotations, PO, call-offs, delivery monitoring, attachment security. **Lowest price ≠ automatic award.** | §9, §15, suppliers |
| 13 | E-billing / e-invoicing | Billing (one-time and recurring), templates, e-invoice and e-acknowledgment receipt, sequential numbering, cancel/void with preserved history, **BIR EIS adapter** (specs not supplied), PTU deliverables. | §5, AR, integration |
| 14 | E-payments | A payment abstraction layer, gateway callbacks, idempotency, reconciliation, no card data stored. | §13, §6 |
| 15 | Workflow & notifications | A configurable workflow engine (role, amount, fund and org routing, up to five levels, delegation, SoD, SLA, escalation), plus in-app, email and SMS notification and digital signatures. | identity, org |
| 16 | Security & privacy | Entra ID with MFA, RBAC, OWASP controls, encryption at rest and in transit, masking, secrets management, and a tamper-resistant audit log of a prescribed set of events. | §3.4 |
| 17 | API & integration | Versioned REST, OpenAPI, RFC 9457 errors, idempotency, rate limits. Integrations with CSIS, HRIS, lottery systems, banks, BIR and gateways. An integration matrix. **No invented specs:** adapters and simulators first. | §16 |
| 18 | Imports/exports | A 15-step standard upload pipeline (template → reconciliation), batch IDs, idempotency, checkpointed large imports, export permissions and masking. | §17, audit |
| 19 | Backup & retention | Full, differential and log backups, encryption, restore tests, RPO/RTO, HA/DR, **10-year active retention, offload in year 11**, legal holds, no automatic deletion. | infrastructure |
| 20 | Performance | No invented benchmarks. PCSO to supply workload assumptions. Load, stress, endurance and failover testing. | PCSO input |
| 21 | UI/UX | Role dashboards, approval queues, drill-down, document/approval/posting date distinction, accessibility, drafts. | all modules |
| 22 | Testing | Unit, integration, security and financial acceptance tests (12 named invariants). | all |
| 23 | Reports & documentation | All reports in the TOR, each with a documented spec. **36 technical and training deliverables**, including UML, manuals, VAPT and the PTU record. | all |
| 24 | Licensing | Perpetual and unlimited application licence. Third-party, SQL Server, hosting, SMS and other costs disclosed separately. | procurement/legal |
| 25 | Implementation schedule | Months 1–2 foundation · 2–3 core accounting · 3–4 financial operations · 4–5 procurement/inventory/property · 5–6 billing/integrations · 7 UAT/training · 8 rollout with training and parallel run across Head Office, NCL, STBR, Visayas, Mindanao and branches. | all |
| 26 | Phase gates | 15 required outputs per phase. No "complete" on mocks. | — |
| 27 | AI agent rules | Process rules for this delivery team (incremental, migrations, no invented specs, no claims without evidence). | — |
| 28 | Initial response | This package (A–L). | — |
| 29 | Definition of done | 17 production-acceptance conditions. | all |

## 2. Capability dependency chain (summary)

The full map is in [E](E-module-dependencies.md). The critical path is:

```
Identity/RBAC → Org structure → Audit → Config/versioning → Workflow → Numbering
  → COA → Periods → Journal/Posting engine → (Budget control) → Subledgers:
       Cash/Collections · AP · AR/Revenue allocation · Procurement → Inventory → PPE · Billing → BIR EIS
  → Financial reporting (needs every subledger) → Migration → UAT
```

Nothing that posts money can be built correctly before the posting engine, period control, numbering and workflow exist. The cost of a late change grows with every module that depends on them.

## 3. Shared capabilities (built once, verified in every module)

The master prompt requires duplicated requirements to be implemented once. These are the shared services:

| Shared service | Used by | Requirement examples |
|---|---|---|
| Workflow & approval engine | Journals, DV, check, PR, PO, RIS, IAR, budget, allocation rules, write-off, config changes | 5-level approval, 2-level signatories, SoD, delegation |
| Posting service | Every module that touches the GL | Balanced, immutable, idempotent posting |
| Document numbering service | JV, DV (×3 funds), OR/AR, invoice, PR, PO, IAR, RIS, PAR, ICS, check | Unique, scoped, controlled cancellation |
| Effective-dated configuration | Tax rules, allocation %, approval thresholds, COA mapping, costing method, templates | "Never hardcode" rules |
| Import pipeline | Journals, bank statements, sales, remittances, ONCOLL, agents, opening balances, migration | 15-step pipeline (MP §18) |
| Attachment service | AP, procurement, PPE, billing, journals | File validation, hashing, malware scan |
| Notification service | Workflow, inventory alerts, dunning, BIR errors | In-app, email, SMS |
| Audit service | Everything | MP §16.3 event list |
| Report engine | ~100+ reports and forms | Printable output, export, drill-down |
| Budget availability service | PR, PO, DV, check, journal | Hard and soft control |
| Fund-availability service | Check issuance, fund transfers | Hard stop, allocation caps |

## 4. Contradictions, ambiguities and assumptions found

These are logged in detail in [K](K-risk-register.md) and [L](L-clarification-register.md). The ones that matter most:

1. **Accounting framework.** The MP cites both **PFRS** and the **Government Accounting Manual (GAM)**. PCSO is a GOCC. GOCCs generally report under PFRS and the COA-prescribed Revised Chart of Accounts for GOCCs, while GAM is primarily the NGA framework. The property forms the MP lists (PAR, ICS, RPCPPE, SPLC, RegSPI …) come from the GAM and COA property circulars. **We need PCSO and COA to confirm which framework governs the COA structure, the statements, and the property forms.** (CL-010)
2. **Runtime currency.** Java 17 plus Spring Boot **3.x** is mandated. As of Q4 2026, verify whether the Spring Boot 3.x line PCSO would deploy still has OSS support. If it doesn't, commercial support is needed or the TOR must allow Boot 4.x (which still runs on Java 17). Running an unsupported framework in a financial system is a security finding waiting to happen. (CL-004, RK-T01)
3. **LDAP with Entra ID.** Entra ID does not expose LDAP natively. LDAP needs Entra Domain Services or on-prem AD DS. (CL-006)
4. **Check hard stop with "no unauthorized override"** versus the general emergency payment practices of a government office. We will implement no override path unless the TOR says otherwise. (CL-015)
5. **Gap-free numbering.** BIR and COA rules for e-invoices and receipts may demand strictly sequential numbers, but distributed failures can create gaps. The design keeps the sequence and documents voids. "Gap-free" is not promised until confirmed. (CL-022)
6. **Retention.** "Offload in year 11" conflicts with records that COA, the National Archives (RA 9470) schedules or legal holds may require to keep longer or permanently. The design archives and never deletes automatically. (CL-030)
7. **Schedule.** Twenty functional areas, ~100+ reports and forms, BIR EIS, Positive Pay and 6+ integrations in **six months of customization**, with nationwide training and parallel run inside month 8. This is the largest delivery risk. (RK-S01–S04)
8. **Thermal printer spec.** Thermal transfer support, a double-wall frame, 128 MB Flash/SDRAM and **≤ 2.6 lbs** together may match no or very few models. Market verification is needed before procurement. (CL-035)
9. **"Unlimited perpetual licences"** versus SQL Server Enterprise (per-core licensing), the Microsoft OS, any commercial UI or reporting component, SMS gateways and cloud hosting, all of which are recurring or metered. (RK-L01)
10. **Procurement law currency.** The MP refers to "applicable government procurement laws". RA 9184 has been superseded by **RA 12009 (New Government Procurement Act, 2024)** and its IRR. Forms and workflows (PPMP, APP, canvass/RFQ, NOA) must follow the version PCSO's BAC applies. (CL-020)
11. **Invoice vs. receipt terminology.** Under **RA 11976 (Ease of Paying Taxes Act)** and its implementing regulations, the BIR shifted the primary evidence document from the official receipt to the invoice. "E-acknowledgment receipt" must be mapped to the document types BIR currently recognizes. (CL-021)
12. **BIR EIS applicability.** EIS coverage depends on taxpayer classification and on BIR's onboarding. Specs, sandbox and credentials are external. We cannot certify compliance without them. (CL-023)
13. **15 adjustment periods.** The structure (12 + 3? per-month adjustment? a "13th" year-end period?) and the posting rules per period are not defined. (CL-012)
14. **"Five-level approval"**: whether it means *up to five configurable levels* or *exactly five levels always*. (CL-016)
15. **Fund set.** Operating, Charity and Prize Funds, plus a Printing Cost Fund "where applicable". Whether Printing Cost is a fund, a cost category or a reserve affects the ledger design. (CL-011)

## 5. Assumptions made in this package (all marked PROP or CLAR)

- One legal entity (PCSO) with funds as a **mandatory balancing dimension**, not separate companies. Each fund produces its own balanced trial balance. (PROP, CL-011)
- Philippine Peso functional currency. Multi-currency for foreign transactions. (CLAR, CL-013)
- Timezone Asia/Manila for business dates. Timestamps stored in UTC. (PROP)
- All amounts DECIMAL(19,4) in storage, presented at 2 decimals. Rounding mode configurable per rule. (PROP, CL-014)
