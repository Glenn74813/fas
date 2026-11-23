# D. Database Design — Initial ERD, Boundaries, Entities, Data Dictionary Outline

Target: **Microsoft SQL Server Enterprise** (version per CL-005). One database, one **schema per module** (`acct`, `cash`, `ap`, `ar`, `rev`, `bud`, `proc`, `inv`, `fa`, `bill`, `wf`, `org`, `iam`, `aud`, `cfg`, `imp`, `intg`, `doc`, `rpt`). The schema boundary mirrors the module boundary: a module reads another module's data only through that module's API or a published read view, never by joining its tables (PROP).

## 1. Common column conventions

Every table carries these columns unless noted:

| Column | Type | Purpose |
|---|---|---|
| `id` | `BIGINT IDENTITY` | Internal PK (clustered). |
| `public_id` | `UNIQUEIDENTIFIER` default `NEWSEQUENTIALID()` | External/API identifier; never expose sequential PKs. |
| `row_version` | `BIGINT` (JPA-managed) | Optimistic locking (`@Version`). *Increment 1 decision: BIGINT instead of `ROWVERSION` for reliable Hibernate mapping; same lost-update protection.* |
| `created_at` / `created_by` | `DATETIME2(3)` UTC / `BIGINT` FK `iam.fas_user` | |
| `modified_at` / `modified_by` | same | Not on immutable (posted) rows. |
| `status` | `VARCHAR(30)` + CHECK constraint | Lifecycle state. |

Type rules (MP §4.4):

| Kind | SQL type | Notes |
|---|---|---|
| Money amounts | `DECIMAL(19,4)` | Never `FLOAT`/`REAL`/`MONEY`. Java `BigDecimal`; ArchUnit bans `double`/`float` in domain code. |
| Exchange rates | `DECIMAL(19,10)` | |
| Percentages (allocation, tax) | `DECIMAL(9,6)` | Store 30% as `30.000000`, not `0.3` (PROP; documented per column). |
| Quantities | `DECIMAL(19,6)` | |
| Unit cost | `DECIMAL(19,6)` | |
| Business dates | `DATE` | Document date, posting date, value date. In Asia/Manila business calendar. |
| Event timestamps | `DATETIME2(3)` in UTC | Converted for display. (Alternative: `DATETIMEOFFSET`. CL-014 records the decision.) |
| Currency | `CHAR(3)` ISO 4217, FK `cfg.currency` | |
| Codes | `VARCHAR(n)` | Account codes, item codes (≥20), property numbers (≥30 → `VARCHAR(50)`). |
| Names/descriptions | `NVARCHAR(n)` | Account description ≥500 → `NVARCHAR(1000)`. |
| Sensitive identifiers (TIN, bank account no.) | `VARBINARY` encrypted + `VARCHAR` masked suffix + keyed hash for lookup | See F §6. |

## 2. Core accounting ERD (Phase 1–2 scope)

```mermaid
erDiagram
  ORG_UNIT ||--o{ ORG_UNIT : parent
  ORG_UNIT ||--o{ ORG_UNIT_VERSION : "effective-dated attributes"
  FUND ||--o{ JOURNAL_LINE : dimension
  COST_CENTER ||--o{ JOURNAL_LINE : dimension
  COA_VERSION ||--o{ ACCOUNT : contains
  ACCOUNT ||--o{ ACCOUNT : "parent (multi-level)"
  ACCOUNT ||--o{ ACCOUNT_RULE : "required dims / validation"
  ACCOUNT_MAPPING }o--|| ACCOUNT : "old→new code"
  FISCAL_YEAR ||--|{ ACCOUNTING_PERIOD : "1..12 + adjustment periods"
  ACCOUNTING_PERIOD ||--o{ PERIOD_STATUS_HISTORY : audit
  ACCOUNTING_PERIOD ||--o{ JOURNAL_HEADER : "posted in"
  NUMBER_SERIES ||--o{ NUMBER_ALLOCATION : issues
  NUMBER_ALLOCATION ||--o| JOURNAL_HEADER : "journal no."
  JOURNAL_HEADER ||--|{ JOURNAL_LINE : has
  JOURNAL_HEADER ||--o| JOURNAL_HEADER : "reversal_of"
  JOURNAL_HEADER }o--|| POSTING_BATCH : "posted in"
  JOURNAL_HEADER ||--o{ SOURCE_REFERENCE : "source docs"
  JOURNAL_LINE }o--|| ACCOUNT : debits_credits
  JOURNAL_LINE }o--|| ORG_UNIT : branch
  JOURNAL_LINE }o--|| CURRENCY : "txn currency"
  GL_BALANCE }o--|| ACCOUNT : ""
  GL_BALANCE }o--|| ACCOUNTING_PERIOD : ""
  GL_BALANCE }o--|| FUND : ""
  GL_BALANCE }o--|| ORG_UNIT : ""
  IDEMPOTENCY_KEY ||--o| POSTING_BATCH : guards
  WORKFLOW_INSTANCE ||--|{ APPROVAL_TASK : has
  WORKFLOW_INSTANCE }o--|| JOURNAL_HEADER : "document ref (polymorphic)"
  ATTACHMENT }o--o{ JOURNAL_HEADER : "via attachment_link"
  AUDIT_EVENT }o--|| FAS_USER : actor
```

### Subledger-to-GL linkage (pattern used by every module)

```mermaid
erDiagram
  DISBURSEMENT_VOUCHER ||--|{ DV_LINE : has
  DISBURSEMENT_VOUCHER }o--|| SUPPLIER : payee
  DISBURSEMENT_VOUCHER }o--|| FUND : "Operating/Charity/Prize"
  DISBURSEMENT_VOUCHER }o--|| NUMBER_ALLOCATION : "DV no. (series per fund)"
  DISBURSEMENT_VOUCHER ||--o{ CHECK : "paid by"
  CHECK ||--|{ CHECK_SIGNATURE : "≥2 signatories"
  CHECK ||--|{ CHECK_STATUS_HISTORY : lifecycle
  CHECK }o--|| BANK_ACCOUNT : drawn_on
  BANK_ACCOUNT }o--|| FUND : "fund-to-bank mapping"
  DISBURSEMENT_VOUCHER ||--o{ POSTING_LINK : posts
  CHECK ||--o{ POSTING_LINK : "stale/void/cancel JEs"
  POSTING_LINK }o--|| JOURNAL_HEADER : ""
  SUBLEDGER_ENTRY }o--|| JOURNAL_LINE : "reconciles to control acct"
```

`POSTING_LINK (source_type, source_id, event, journal_id)` is the universal trace from any business document to the journals it produced, in both directions. It drives drill-down (MP §5.6) and the subledger-to-GL reconciliation (G §5).

## 3. Entity catalogue by module (initial)

Grouped by owning module and schema. **Bold** entities are Phase 1–2 (built first). The rest are designed in their module's phase. This covers every entity group listed in MP §4.3. Entities may be merged during detailed design when they have no separate business purpose; any merge is recorded in the data dictionary.

| Module (schema) | Entities |
|---|---|
| iam | **fas_user** (Entra oid, status), **user_profile**, **role**, **permission**, **role_permission**, **user_role_grant** (scope: org units, funds; effective dates; approval ref), **idp_group_mapping**, **session** (Spring Session), **sod_rule** |
| org | **org_unit** (type: sector, department, region, area, branch, office, satellite), **org_unit_version** (effective-dated name/parent/classification), **cost_center**, **fund**, **dimension**, **dimension_value**, **approval_assignment** |
| cfg | **config_item**, **config_version** (effective-dated, approved), **currency**, **exchange_rate**, **number_series**, **number_allocation**, **tax_rule** (+ versions), **calendar/holiday** |
| aud | **audit_event** (append-only; ledger table candidate), **security_event**, **application_error** |
| wf | **workflow_definition**, **workflow_version**, **workflow_step**, **routing_rule**, **workflow_instance**, **approval_task**, **delegation**, **escalation_rule**, **sla_definition**, **document_status_history** |
| doc | **attachment**, **attachment_link**, **digital_signature_ref**, **document_template**, **template_version**, **document_print_log** |
| imp | **import_job**, **import_file**, **import_row**, **import_error**, **export_job** |
| intg | **outbox_event** (Modulith registry), **integration_endpoint**, **integration_event**, **idempotency_key**, **integration_attempt** |
| acct | **coa_version**, **account**, **account_segment**, **segment_value**, **account_rule**, **account_mapping**, **fiscal_year**, **accounting_period**, **period_status_history**, **close_checklist**, **close_task**, **journal_header**, **journal_line**, **source_reference**, **posting_batch**, **posting_link**, **gl_balance**, **recurring_journal**, **recurring_journal_line**, **accrual_reversal_schedule**, **cost_allocation_rule**, **reciprocal_account_pair**, **consolidation_batch**, **reconciliation_record** |
| rpt | **report_definition**, **fs_line**, **fs_line_mapping** (versioned account → statement line), report_run |
| cash | bank, **bank_account**, **fund_bank_mapping**, order_of_payment, cash_receipt, receipt_line, receipt_payment (method split), cashier_session, deposit, deposit_slip, deposit_line, fund_transfer, petty_cash_fund, petty_cash_voucher, cash_advance, liquidation, cash_forecast |
| chk | check_stock, check, check_signatory_rule, check_signature, check_status_history, check_batch, positive_pay_export, positive_pay_ack |
| brec | bank_statement_import, bank_statement_txn, recon_session, recon_match, recon_match_item, outstanding_item |
| ap | supplier, supplier_version, supplier_status_history, supplier_tax_profile, supplier_bank_account, supplier_document, request_for_payment, ap_invoice, ap_invoice_line, three_way_match, match_exception, disbursement_voucher, dv_line, dv_billing_link, payment_batch, withholding_calc, tax_certificate, prepaid_schedule, accrual_schedule, penalty_calc, subledger_entry |
| ar | customer, lottery_agent, agency, agent_agreement, surety_bond, agency_sales_import, advance_sale, drawn_sale, remittance_import, remittance_line, oncoll_record, remittance_recon, receivable, receivable_allocation, payment_application, penalty_interest, dunning_schedule, dunning_notice, demand_letter, write_off, collection_activity |
| rev | game, game_version, sales_batch, allocation_policy, allocation_policy_version, allocation_rate (fund, category, % effective-dated), allocation_run, allocation_result (area/region/branch/fund), forfeiture, allocation_recon |
| bud | budget_version, budget_line (fund, cost center, account/object, item, month), budget_amendment, budget_ledger_entry (stage: allotment/commitment/obligation/actual/payment), ppmp, ppmp_line, app, app_line |
| proc | purchase_request, pr_line, canvass, supplier_quotation, quotation_line, purchase_order, po_line, call_off_order, delivery_schedule, noa_reference, procurement_approval |
| inv | item, item_category, standard_item_code, warehouse, storage_location, stock_balance, inventory_txn, inventory_lot, inventory_serial, cost_layer (FIFO), wac_history, costing_method_assignment, reorder_rule, reservation, ris, ris_line, receiving, receiving_line, iar, iar_line, physical_count, physical_count_line |
| fa | asset_class, asset, asset_version, asset_tag (barcode/RFID), asset_attachment, depreciation_policy, depreciation_run, depreciation_line, impairment, improvement, asset_transfer (PTR), accountability (PAR/ICS), disposal, waste_material_report, loss_report, warranty, insurance_policy, maintenance_record, physical_count_asset |
| bill | billing_account, billing_statement, billing_line, recurring_billing_plan, penalty_rule, e_invoice, e_invoice_line, e_ack_receipt, document_cancellation, payment_method, payment_intent, gateway_txn, gateway_callback, refund, payment_recon |
| bir | eis_submission, eis_attempt, eis_response, eis_error |
| rec (records) | retention_policy, retention_assignment, legal_hold, archive_batch, archive_index, backup_execution, restore_test |

## 4. Key integrity constraints (Phase 1–2)

| Constraint | Mechanism |
|---|---|
| Journal balanced | `journal_header.total_debit = total_credit` (CHECK), totals maintained by the posting service, **and** a deferred verification in the posting stored procedure / service that recomputes from lines before commit (G §3). |
| Line is debit xor credit | CHECK `(debit_amount > 0 AND credit_amount = 0) OR (credit_amount > 0 AND debit_amount = 0)` |
| Posted rows immutable | INSTEAD OF UPDATE/DELETE triggers reject changes where `status='POSTED'` (except setting `reversed_by_id` once). The app login has no DELETE permission. *Option:* SQL Server **append-only ledger tables** for `journal_line` and `audit_event` (2022+) for cryptographic tamper evidence. To be evaluated in Phase 1 for Hibernate compatibility and performance (PROP). |
| One reversal per journal | Unique filtered index on `reversal_of_id WHERE reversal_of_id IS NOT NULL` |
| Document number unique per scope | Unique index `(series_id, number)`. Series scoped by doc type + fund + fiscal year (+ branch if PCSO requires; CL-019). |
| No duplicate posting | Unique `idempotency_key(scope, key)`. Unique `posting_link(source_type, source_id, event)`. |
| Posting only into open periods | Enforced in the posting service with `UPDLOCK` on the period row inside the posting transaction (G §4). |
| Fund on every GL line | NOT NULL FK. Per-fund balance check (G §3). |
| Dimension values valid on posting date | Validation against effective-dated `org_unit_version`/`dimension_value`. |

## 5. History, partitioning, retention

- **System-versioned temporal tables** for master data whose past state matters: supplier, account, org_unit, item, asset, config_version, role grants. This gives "as-of" queries for audit.
- **Transactional facts are never updated after posting.** History is the set of rows itself, plus status history tables.
- Partition `journal_line`, `inventory_txn`, `audit_event` and `bank_statement_txn` by fiscal year once volumes are confirmed (CL-038). This supports archiving older years to a read-only filegroup and the year-11 offload (MP §19).

## 6. Data dictionary outline

Delivered as generated documentation (Phase 1). Source: Flyway migrations plus `sys.extended_properties` descriptions on every table and column. A CI job renders it to HTML/Markdown. Structure:

1. Conventions (this document §1).
2. Per schema/module: purpose, owner, tables.
3. Per table: business purpose · classification (financial / master / config / operational / audit) · data sensitivity (public / internal / confidential / restricted-PII) · retention class · PK/FK/unique/check constraints · indexes · temporal/ledger flags.
4. Per column: name · type · nullability · default · description · allowed values/enum · source (user / system / import / integration) · sensitivity · masking rule · validation rule ref · TOR requirement IDs.
5. Enumerations (status sets, document types, check statuses …).
6. Lineage: source-to-screen and source-to-report mappings (MP §23 #14), generated from report definitions.

### Sample entries (journal core)

**acct.journal_header** · financial · internal · retention: permanent-or-per-policy (CL-030)

| Column | Type | Null | Description |
|---|---|---|---|
| journal_no | VARCHAR(40) | Y until approved | From `number_series`. Format configurable (CL-019). |
| journal_type | VARCHAR(20) | N | MANUAL, IMPORTED, RECURRING, SYSTEM, REVERSAL, ADJUSTMENT, CLOSING |
| source_module | VARCHAR(30) | N | e.g. `ap`, `cash`, `rev` |
| document_date | DATE | N | Date on the source document |
| approval_date | DATE | Y | Set when the workflow approves |
| posting_date | DATE | Y | GL date; determines `period_id` |
| period_id | BIGINT FK | Y | Accounting period (incl. adjustment periods) |
| currency_code | CHAR(3) | N | Transaction currency |
| explanation | NVARCHAR(2000) | N | |
| total_debit / total_credit | DECIMAL(19,4) | N | Functional currency totals |
| status | VARCHAR(30) | N | DRAFT…POSTED, REVERSED, CANCELLED, FAILED |
| reversal_of_id / reversed_by_id | BIGINT FK | Y | Reversal chain |
| posting_batch_id | BIGINT FK | Y | |
| idempotency_key | VARCHAR(100) | Y | For system/imported journals |
| prepared_by / approved_by / posted_by | BIGINT FK | | SoD checked |

**acct.journal_line**

| Column | Type | Null | Description |
|---|---|---|---|
| journal_id | BIGINT FK | N | |
| line_no | INT | N | Unique within journal |
| account_id | BIGINT FK | N | Must be active, postable (leaf), valid on posting date |
| fund_id | BIGINT FK | N | Mandatory balancing dimension |
| org_unit_id | BIGINT FK | N | Branch/office |
| cost_center_id | BIGINT FK | per account rule | |
| other dims (project, game, agent…) | BIGINT FK | per account rule | Required-dimension rules per account |
| txn_debit / txn_credit | DECIMAL(19,4) | N | In transaction currency |
| exchange_rate | DECIMAL(19,10) | N | 1 for PHP |
| debit_amount / credit_amount | DECIMAL(19,4) | N | Functional currency (PHP) |
| line_description | NVARCHAR(1000) | Y | |
| subledger_type / subledger_ref | VARCHAR(20) / BIGINT | Y | Supplier, agent, employee, asset… for control-account reconciliation |
