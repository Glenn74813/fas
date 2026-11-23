"""Reconcile the MP-based register with TOR Section VII (Technical Specifications, §§1-30).

Outputs (written to docs/phase0):
  B-requirements-register.csv  - updated register (tor_ref filled, TOR-only rows added, MP-only rows reclassified)
  B-tor-clause-index.csv       - one row per TOR clause / enumerated sub-item, with coverage and mapped req_ids
"""
import csv, json, re, sys, collections

ITEMS = json.load(open(sys.argv[1]))
REG_IN = sys.argv[2]
OUT_DIR = sys.argv[3]
NARR = json.load(open(sys.argv[4])) if len(sys.argv) > 4 else []  # TOR narrative I-XVI (parse_narrative.py)

def N(module, cls, summary, note=""):
    return {"module": module, "cls": cls, "summary": summary, "note": note}

# ---------------------------------------------------------------------------
# Clause -> list of existing MP req_ids and/or N(...) new-row specs.
# Every non-heading clause must appear here (checked below).
# ---------------------------------------------------------------------------
M = {
# 1 Common functionality and features (shared capabilities; restated per module in 2.1, 10.1)
"1.1": ["MP-2.3-01"],
"1.2": ["MP-5.3-09", "MP-5.6-23"],
"1.3": [N("organization", "MAND", "Support changes to the organizational structure at any time (effective-dated hierarchy versions)", "org_unit_version; prior-period facts keep the dimension values stored on posted lines")],
"1.4": ["MP-5.3-17"],
"1.5": ["MP-5.3-08", "MP-19-04", N("accounting", "MAND", "Transactional integrity controls for subsidiary-to-GL posting: rollback, transaction logging, reconciliation and recovery validation; all errors captured in system logs", "Posting service single transaction (G §3-4); LedgerIntegrityJob; error log per TOR 27.4.4")],
"1.6": ["MP-5.3-09"],
"1.7": ["MP-16.3-01", "MP-4.4-06"],
"1.8": ["MP-5.4-02", "MP-21-07"],
"1.9": ["MP-5.3-04", "MP-4.4-09"],
"1.10": ["MP-5.3-06"],
"1.11": ["MP-5.3-07"],
"1.12": [N("systemconfiguration", "MAND", "User-defined data validation rules, configurable without code changes", "Rule definitions versioned and approved (G §7); applied server-side")],
"1.13": ["MP-19-06"],
"1.14": ["MP-5.3-10"],
"1.15": ["MP-5.3-11"],
"1.16": ["MP-5.6-22", "MP-2.3-02", "MP-5.6-03", "MP-5.6-04", "MP-5.6-05"],
"1.17": ["MP-15-01", "MP-15-05"],
"1.18": ["MP-15-01", "MP-15-07", "MP-15-09"],
"1.19": ["MP-18-02", "MP-18-03", "MP-18-06"],
"1.20": ["MP-8.2-05", N("cashmanagement", "MAND", "Configurable fund-transfer controls with approval hierarchy and exception logging", "Fund-availability service + workflow; exceptions report")],
"1.21": ["MP-14-02", "MP-14-03"],
"1.22": ["MP-13.1-03", N("documents", "MAND", "Configurable template approval and version control for all document templates (forms, letters, bills, invoices, receipts)", "document_template / template_version with maker-checker")],
# 2 General Ledger - 2.1.x restate 1.x for the GL module
"2.1.1": ["MP-2.3-01"],
"2.1.2": ["MP-5.3-09", "MP-5.6-23"],
"2.1.3": ["TOR-1.3"],
"2.1.4": ["MP-5.3-17"],
"2.1.5": ["MP-5.3-08"],
"2.1.6": ["MP-5.3-09"],
"2.1.7": ["MP-16.3-01", "MP-4.4-06"],
"2.1.8": ["MP-5.4-02", "MP-21-07"],
"2.1.9": ["MP-5.3-04"],
"2.1.10": ["MP-5.3-06"],
"2.1.11": ["MP-5.3-07"],
"2.1.12": ["TOR-1.12"],
"2.1.13": ["MP-19-06"],
"2.1.14": ["MP-5.3-10", N("systemconfiguration", "MAND", "Exchange-rate maintenance with approval controls and audit logging", "exchange_rate maker-checker; rate used stored on each line (G §11)")],
"2.1.15": ["MP-5.3-11"],
"2.1.16": ["MP-5.3-08"],
"2.1.17": ["MP-15-08"],
# 3 Chart of Accounts
"3.1": ["MP-5.3-01", "MP-5.3-02"],
"3.2": ["MP-5.3-02"],
"3.3": ["MP-5.3-03"],
"3.4": ["MP-5.3-05", N("governance", "CLAR", "COA changes supported at no additional cost to PCSO during a four (4)-year warranty period; historical COA records kept", "Conflicts with TOR 30.1 (3-year warranty) - CL-049")],
"3.5": [N("accounting", "MAND", "Prevent deletion of accounts without proper authority", "No hard delete of referenced accounts; unused-account delete only by permission + approval, audited")],
"3.6": ["MP-5.3-02"],
"3.7": ["MP-5.3-05", "MP-16.3-01"],
# 4 Journal Entry
"4.1": ["MP-5.3-15", N("accounting", "MAND", "Assign journal entry numbers automatically once posted", "Number allocated in the posting transaction (G §3 step 4); drafts carry a draft reference only")],
"4.2": ["MP-5.1-02"],
"4.3": ["MP-5.1-01"],
"4.4": [N("accounting", "MAND", "Provide reasons for failure of journal entry validation", "Validation result list returned as RFC 9457/7807 problem details with per-line error codes; shown in UI")],
"4.5": ["MP-5.3-13", N("accounting", "MAND", "Copy journal by line item or entire journal entry", "Copy creates a new Draft; source journal referenced")],
"4.6": ["MP-5.3-14"],
"4.7": ["MP-5.3-14"],
"4.8": ["MP-5.4-03"],
"4.9": [N("accounting", "MAND", "View and print newly created journal entries", "Server-generated PDF JEV")],
# 5 Closing
"5.1": ["MP-5.5-01"],
"5.2": ["MP-5.5-02"],
"5.3": ["MP-5.5-04"],
# 6 Querying and reporting
"6.1": ["MP-5.6-23"],
"6.2": ["MP-5.6-21", N("financialreporting", "MAND", "Customizable reports based on PCSO-prescribed formats or data requirements", "Report definitions as data (C §2); PCSO supplies formats (CL-017)")],
"6.3": ["MP-5.6-15"],
"6.4": "SPLIT",
"6.5": ["MP-5.6-14"],
"6.6": ["MP-5.6-23"],
"6.7": ["MP-5.6-19"],
"6.8": ["MP-5.6-17"],
"6.9": ["MP-5.3-12", "MP-5.6-18"],
"6.10": ["MP-5.6-15"],
"6.11": ["MP-5.6-21"],
# 7 Management tools
"7.1": ["MP-5.6-23", N("financialreporting", "MAND", "Inquiry and detailed drill-down of account balances", "GL inquiry screen; balance -> journal -> source via posting_link")],
"7.2": ["MP-5.6-23"],
"7.3": ["MP-5.6-20"],
"7.4": ["MP-5.6-15"],
"7.5": ["MP-5.6-16"],
"7.6": [N("financialreporting", "MAND", "Transaction queries by batch no., transaction no., account name/code/type, transaction date, process owner and other PCSO-defined criteria", "")],
"7.7": ["MP-5.6-23"],
"7.8": ["MP-18-09"],
# 8 Notifications and workflow
"8.1": ["MP-15-09"],
"8.2": ["MP-15-09", "MP-24-02"],
# 9 Data integration
"9.1": ["MP-4.2-02"],
"9.2": ["MP-18-05"],
"9.3": ["MP-18-01", "MP-18-02"],
# 10.1 Cash management general (restates 1.x for cash)
"10.1.1": ["MP-2.3-01"],
"10.1.2": ["MP-5.3-09"],
"10.1.3": ["TOR-1.3"],
"10.1.4": ["MP-5.3-17"],
"10.1.5": ["MP-5.3-09"],
"10.1.6": ["MP-6.2-02"],
"10.1.7": ["MP-16.3-01"],
"10.1.8": ["MP-5.4-02"],
"10.1.9": ["MP-5.3-07"],
"10.1.10": ["MP-5.3-08"],
"10.1.11": ["TOR-1.12"],
"10.1.12": ["MP-19-06"],
"10.1.13": ["MP-5.3-10"],
"10.1.14": "SPLIT",
"10.1.15": ["MP-6.1-09", N("cashmanagement", "MAND", "Breakdown of fund transfers of sales and other collections from HO Main/Branch accounts to HO/Branch Operating, Charity and Prize current accounts", "")],
"10.1.16": ["MP-4.2-02", "MP-6.1-10"],
# 10.2 Collections and deposits
"10.2.1": ["MP-6.1-01", "MP-6.1-02"],
"10.2.2": ["MP-6.1-07"],
"10.2.3": ["MP-6.1-03", "MP-6.1-04"],
"10.2.4": ["MP-6.1-05"],
"10.2.5": ["MP-6.1-06"],
"10.2.6": ["MP-6.1-07"],
"10.2.7": ["MP-6.1-07"],
"10.2.8": ["MP-6.1-08"],
"10.2.9": ["MP-6.1-08"],
# 11 Accounts payable
"11.2": ["MP-7-01"],
"11.3": ["MP-7.2-15"],
"11.4": [N("accountspayable", "CLAR", "Automatic computation of Documentary Stamp Tax based on monthly retail receipts", "Tax base, rate source and legal basis from PCSO Tax (CL-050); rate as effective-dated config")],
"11.5": [N("accountspayable", "CLAR", "Automatic generation of DVs for computed monthly LGU shares (Charity Fund) per area/municipality/province", "Computation basis, legal reference and payee master from PCSO (CL-048)")],
"11.6": ["MP-7.2-10"],
"11.7": ["MP-2.3-04", N("accountspayable", "CLAR", "Generate BIR-required forms and reports monthly, quarterly and annually", "Exact form list (e.g., withholding returns, alphalists) from PCSO Tax (CL-025)")],
"11.8": [N("accountspayable", "CLAR", "Generate remittance reports for various agencies and organizations in their standard formats", "Agency list and formats from PCSO (CL-051)")],
"11.9": ["MP-16.2-03"],
"11.10": ["MP-7.2-03"],
# 12 Claimant/vendor/supplier master
"12.1": ["MP-7.1-02"],
"12.2": ["MP-7.1-01"],
"12.3": ["MP-7.1-01"],
"12.4": ["MP-7.1-01"],
"12.5": ["MP-7.1-02"],
"12.6": ["MP-7.1-01"],
"12.7": ["MP-7.1-04"],
"12.8": ["MP-7.1-04"],
"12.9": ["MP-7.1-01", "MP-7.3-02"],
"12.10": ["MP-7.1-03"],
# 13 Processing of payments
"13.1": ["MP-7.2-01", "MP-7.2-02", "MP-7.2-03"],
"13.2": ["MP-7.2-04"],
"13.3": ["MP-7.2-05", "MP-7.2-06", "MP-7.2-07"],
"13.4": ["MP-7.2-07"],
"13.5": [N("accountspayable", "MAND", "Allow encoding of computed accounts payable amounts", "Manual AP amount entry with validation and audit")],
"13.6": ["MP-7.2-09"],
"13.7": ["MP-7.2-09"],
"13.8": "SPLIT",
"13.9": ["MP-7.2-08", "MP-9-09"],
"13.10": ["MP-7.2-09"],
"13.11": ["MP-7.2-11"],
"13.12": [N("accountspayable", "MAND", "Track and age supporting billings from suppliers", "")],
"13.13": ["MP-7.2-12"],
"13.14": ["MP-7.2-12"],
"13.15": [N("accountspayable", "CLAR", "Transmittal slip with details as defined by PCSO", "Format from PCSO (CL-017)")],
"13.16": ["MP-7.2-10"],
"13.17": [N("checkmanagement", "MAND", "Print DV details including supplier billing (invoice no., date, amount) together with the actual check printing", "")],
# 14 AP entries to GL
"14.1": ["MP-7.3-02"],
"14.2": [N("accounting", "MAND", "View a summary of General Ledger postings", "")],
"14.3": ["MP-7.2-10", N("accountspayable", "MAND", "Supplier confirmation letters in required format, printable or emailed from the system", "")],
# 15 Check disbursement
"15.1": [N("cashmanagement", "MAND", "Cash requirement of transactions due for payment", "")],
"15.2": ["MP-7.2-09"],
"15.3": ["MP-6.2-08"],
"15.4": [N("checkmanagement", "MAND", "Consolidate issued and released checks charged to the same fund", "")],
"15.5": [N("accountspayable", "MAND", "Tag transactions as paid individually", "")],
"15.6": ["MP-6.2-08"],
"15.7": ["MP-6.2-06", N("checkmanagement", "MAND", "Monitor checks from preparation to release; list of stale checks as of a given date", "")],
"15.8": ["MP-6.2-07", N("checkmanagement", "MAND", "Stale tagging auto-generates a Journal Entry Voucher that is subject to approval before posting", "Overrides G §2 'inherit approval' for this event")],
"15.9": ["MP-6.2-03", "MP-6.2-01"],
"15.10": ["MP-6.2-06", "MP-6.2-07"],
"15.11": [N("checkmanagement", "MAND", "Assign checks automatically to the appropriate account based on PCSO predefined rules", "Account-determination rules (G §4)")],
"15.12": ["MP-6.2-06"],
"15.13": ["MP-6.2-11"],
"15.14": ["MP-6.2-09"],
"15.15": ["MP-6.2-09", "MP-6.3-01"],
"15.16": ["MP-6.2-10"],
"15.17": ["MP-6.2-12", N("checkmanagement", "MAND", "Automatically tag a check as available once fully signed by the principal signatory", "")],
"15.18": ["MP-6.2-05"],
"15.19": ["MP-6.2-04"],
# 16 Billing statement
"16.1": ["MP-13.1-01", "MP-13.1-03", "MP-13.1-05"],
"16.2": [N("billing", "MAND", "Account statements for overdue unliquidated employee cash advances, ranges of accounts within a department, ranges of/individual customers, and delinquent accounts", "")],
"16.3": ["MP-13.1-01"],
"16.4": ["MP-13.1-06"],
"16.5": [N("billing", "MAND", "Billing statements with sufficient, flexible text area to describe services", "")],
# 17 Petty cash
"17.1": ["MP-7.2-02", N("cashmanagement", "MAND", "Record and match expenses against petty cash fund using unique PCV number", "")],
"17.2": [N("cashmanagement", "MAND", "Compute petty cash fund balance as of a given date and upon replenishment", "")],
# 18 Bank reconciliation
"18.1": ["MP-6.3-03", "MP-6.3-04", "MP-6.3-01"],
"18.2": ["MP-6.3-02"],
"18.3": ["MP-6.3-02", N("bankreconciliation", "MAND", "Download bank transactions for multiple bank accounts in PCSO's required format", "")],
"18.4": ["MP-6.3-03"],
# 19 Revenue allocation
"19.2": ["MP-2.3-06", "MP-8.1-02"],
"19.3": ["MP-8.1-01", "MP-8.1-03", N("revenueallocation", "MAND", "Distribute allocation daily/monthly by area (Luzon, Visayas, Mindanao), then by region (NCR, STBR, NCL, Visayas, Mindanao), then by branch", "Area/region classification from TOR; branch mapping effective-dated")],
"19.4": ["MP-8.1-04"],
"19.5": ["MP-8.1-03"],
"19.6": [N("revenueallocation", "MAND", "Reports on agent master file details by area, region and branch", "")],
"19.7": ["MP-8.1-01", "MP-8.1-02"],
"19.8": ["MP-8.1-04"],
"19.9": [N("revenueallocation", "MAND", "Further allocate each fund based on the approved distribution", "Sub-allocation rules per fund, effective-dated")],
"19.10": ["MP-8.1-05"],
"19.11": ["MP-8.1-08"],
"19.12": ["MP-8.1-07"],
"19.13": ["MP-8.1-05", "MP-16.3-01"],
# 20 Journal entries (revenue)
"20.1": ["MP-8.1-06"],
"20.2": [N("accounting", "MAND", "Journal entries on actual charges/expenses from the Operating, Prize and Charity fund accounts", "")],
"20.3": ["MP-8.1-08", N("revenueallocation", "MAND", "Daily advance-sales report and corresponding journal entries per area, region and branch", "")],
# 21 Budget
"21.1": ["MP-9-01"],
"21.2": ["MP-9-02"],
"21.3": ["MP-9-08"],
"21.4": ["MP-9-05"],
"21.5": ["MP-9-04", "MP-9-06"],
"21.6": "SPLIT",
"21.7": ["MP-9-01", "MP-9-04"],
"21.8": ["MP-9-06"],
"21.9": ["MP-9-07"],
# 22 PPE
"22.1.1": ["MP-10.1-01", "MP-2.3-03"],
"22.1.2": [N("fixedassets", "MAND", "Summary of all PPE and semi-expendables (Asset Master List)", "")],
"22.1.3": ["MP-10.1-01"],
"22.2.1": [N("fixedassets", "MAND", "Real-time transaction status feed in the property module", "")],
"22.2.2": [N("financialreporting", "MAND", "Interactive slice-and-dice pivot-table analysis and visualization of reports", "Pivot/visualization component; licence review (RK-L02)")],
"22.2.3": ["MP-15-09"],
"22.2.4": [N("notifications", "MAND", "Scheduled notifications and alerts at configured frequency", "")],
"22.2.5": ["MP-21-02"],
"22.3.1": ["MP-4.2-02"],
"22.3.2": [N("inventory", "MAND", "Standard coding of items across systems/modules", "Shared item/standard_item_code master used by inventory, PPE and procurement")],
"22.3.3": [N("fixedassets", "MAND", "Employees can view, download and print their accountabilities from any device", "Responsive self-service view, scoped to the signed-in employee")],
"22.3.4": [N("fixedassets", "MAND", "Management can view, download and print selected reports", "")],
"22.3.5": ["MP-17-01"],
"22.4.1": ["MP-10.2-02", "MP-10.2-03"],
"22.4.2": ["MP-10.2-01"],
"22.4.3": ["MP-10.2-06"],
"22.4.4": ["MP-10.1-02"],
"22.4.5": ["MP-10.1-02"],
"22.4.6": [N("fixedassets", "MAND", "Configurable storage and retention controls for asset images", "")],
"22.4.7": ["MP-10.1-02"],
"22.4.8": ["MP-10.2-05"],
"22.4.9": ["MP-10.2-01"],
"22.4.10": ["MP-10.2-04"],
"22.4.11": [N("fixedassets", "MAND", "Generate unique barcode per item containing defined mandatory-field information; regenerate tags on damage and supersede the old barcode", "Old tag kept in history as superseded, not deleted")],
"22.4.12": [N("fixedassets", "MAND", "Classify items as active/inactive (by movement), for repair, for disposal, for replacement, etc.", "")],
"22.4.13": ["MP-10.1-03"],
"22.4.14": ["MP-10.3-04"],
"22.4.15": ["MP-10.3-08", "MP-10.4-21", N("fixedassets", "MAND", "Per-employee list of items (PAR assignments, returned, lost property, payment on lost property) as of a given date", "")],
"22.4.16": ["MP-10.3-04"],
"22.4.17": ["MP-10.3-03"],
"22.4.18": ["MP-10.3-03"],
"22.5.1": [N("fixedassets", "MAND", "Assign accountability (PAR/ICS) per item or group of items to a selected employee, subject to receiver acceptance", "")],
"22.5.2": [N("fixedassets", "MAND", "Unique transaction number for every PAR/ICS", "Numbering service")],
"22.5.3": [N("fixedassets", "MAND", "Create, cancel or void PAR/ICS", "")],
"22.5.4": [N("fixedassets", "MAND", "View cancelled/voided PAR/ICS", "")],
"22.5.5": [N("fixedassets", "MAND", "Generate, print and reprint PAR/ICS for a transaction or a range of transactions", "")],
"22.6.1": ["MP-10.5-04"],
"22.6.2": ["MP-10.5-04"],
"22.7.1": ["MP-10.3-07"],
"22.8.1": [N("fixedassets", "MAND", "Asset status categories: Issued/Re-issued, Disposed, Returned, Transferred", "")],
"22.9.1": "SPLIT",
"22.9.2": ["MP-10.4-22"],
"22.10.1": [N("fixedassets", "CLAR", "Mobile device/terminal with integrated 1D/2D barcode scanning", "Hardware item; quantity and model not stated (CL-052)")],
"22.11.1": ["MP-10.5-02"], "22.11.2": ["MP-10.5-02"], "22.11.3": ["MP-10.5-02"], "22.11.4": ["MP-10.5-02"],
"22.11.5": ["MP-10.5-02"], "22.11.6": ["MP-10.5-02"], "22.11.7": ["MP-10.5-02"], "22.11.8": ["MP-10.5-02"],
"22.12.1": ["MP-10.5-03"], "22.12.2": ["MP-10.5-03"], "22.12.3": ["MP-10.5-03"], "22.12.4": ["MP-10.5-03"],
# 23 Inventory
"23.1": ["MP-2.3-01"],
"23.2": ["MP-11-10"],
"23.3": ["MP-11-01"],
"23.4": ["MP-11-11"],
"23.5": ["MP-11-11"],
"23.6": ["MP-11-11"],
"23.7": [N("inventory", "MAND", "RIS interface following the approval process", "")],
"23.8": ["MP-11-01"],
"23.9": [N("inventory", "MAND", "Capture preparer and approver of PR/RIS from the user's identification", "")],
"23.10": [N("inventory", "MAND", "Integrate approved PR/PO from purchasing (retaining source PR/PO control numbers) and generate IAR", "")],
"23.11": [N("inventory", "MAND", "View and monitor PR/PO/RIS reports", "")],
"23.12": [N("procurement", "MAND", "Display ending inventory balances while preparing and approving PRs for inventory items", "")],
"23.13": ["MP-11.1-01"],
"23.14": ["MP-11.1-02"],
"23.15": ["MP-11.1-02"],
"23.16": [N("inventory", "MAND", "Group supplies by inventory type, cost group/department, supplier and warehouse (multi-location)", "")],
"23.17": ["MP-11-07", "MP-11.2-10"],
"23.18": ["MP-11.1-04", "MP-11.2-09"],
"23.19": ["MP-11.1-04"],
"23.20": ["MP-11-04", N("inventory", "MAND", "Automate perpetual inventory and physical count using barcodes", "")],
"23.21": ["MP-10.5-01"],
"23.22": "SPLIT",
"23.23": [N("inventory", "MAND", "Generate RIS, IAR and RSMI numbers", "Numbering service")],
"23.24": ["MP-11-02", "MP-11-11"],
"23.25": ["MP-11-02", "MP-11-12", "MP-11.2-08"],
# 24 Procurement
"24.1.1": ["MP-12.1-01"],
"24.1.2": ["MP-12.1-01"],
"24.1.3": ["MP-12.1-02"],
"24.1.4": ["MP-12.1-06"],
"24.1.5": ["MP-12.1-03"],
"24.1.6": ["MP-12.1-04"],
"24.1.7": ["MP-12.1-05"],
"24.2.1": ["MP-12.2-03"],
"24.2.2": ["MP-12.2-04"],
"24.2.3": ["MP-12.2-04"],
"24.2.4": ["MP-12.2-01"],
"24.2.5": ["MP-12.2-05", "MP-12.2-03"],
"24.2.6": ["MP-12.2-06"],
"24.2.7": ["MP-12.2-07"],
"24.2.8": ["MP-12.2-01"],
"24.2.9": ["MP-12.2-01", "MP-12.2-02"],
"24.2.10": ["MP-12.2-07", "MP-9-09"],
"24.2.11": ["MP-12.1-04"],
"24.2.12": ["MP-12.2-08"],
"24.2.13": ["MP-12.2-09"],
"24.2.14": ["MP-12.1-05"],
"24.2.15": ["MP-12.2-03", "MP-12.2-07"],
"24.3": ["MP-12.2-09", "MP-2.3-07"],
"24.4": ["MP-12.3-01", "MP-12.3-02"],
# 25 Accounts receivable
"25.1.1": ["MP-8.2-01"],
"25.1.2": ["MP-8.2-01"],
"25.1.3": ["MP-8.2-01", "MP-8.2-02"],
"25.1.4": ["MP-8.2-03"],
"25.1.5": [N("accountsreceivable", "MAND", "Compute distribution of collected amounts per revenue allocation of sales with advance, for remittance equal to, less than, and more than net amount due", "")],
"25.1.6": ["MP-8.2-04"],
"25.1.7": ["MP-8.2-05"],
"25.1.8": [N("accountsreceivable", "MAND", "Categorize sales per agent, per area/branch and per PCSO game product", "")],
"25.1.9": ["MP-8.1-09", "MP-18-03"],
"25.1.10": ["MP-8.3-02"],
"25.1.11": ["MP-8.3-03"],
"25.1.12": [N("accountsreceivable", "MAND", "Daily AR balance for all game products per area, agency code and agency name", "")],
"25.1.13": [N("accountsreceivable", "MAND", "Daily monitoring report: bank, agency no./name, amount due per Previous Week Agency Report (PWAR) vs actual bank remittance, shortage/(overage)", "PWAR definition to confirm (CL-028)")],
"25.1.14": [N("accountsreceivable", "MAND", "Modify individual agency records when needed", "Maker-checker + audit")],
"25.1.15": "SPLIT",
"25.1.16": ["MP-8.2-03", N("accountsreceivable", "MAND", "Provision for unique/irregular transactions", "Exception transaction type with mandatory reason and approval")],
"25.1.17": ["MP-8.3-04"],
"25.1.18": ["MP-8.3-04", N("accountsreceivable", "MAND", "Configurable dunning templates and release-authorization workflow", "")],
"25.1.19": ["MP-8.3-04"],
"25.1.20": ["MP-8.3-05"],
"25.1.21": ["MP-8.3-05"],
"25.2.1": [N("accountsreceivable", "MAND", "Agent master fields: agency code/name, branch code, cash/surety bond amount and expiry, insurance claims amount, agency agreement expiry, address, email, contact no., agent type", "")],
"25.3.1": ["MP-8.3-08", "MP-8.3-06"],
"25.4.1": ["MP-8.3-07"],
"25.4.2": ["MP-8.3-04"],
"25.4.3": ["MP-8.3-01"],
# 26 E-billing and e-invoice
"26.1.1": ["MP-6.1-06", "MP-13.1-05"],
"26.1.2": ["MP-13.1-05"],
"26.1.3": ["MP-14-01", N("billing", "MAND", "Cashier payment lookup by customer name/number, invoice no., partial name, telephone, address; payment history and aging; barcoded invoices scannable by cashiers; view all outstanding items; apply to multiple items; partial payments; multiple payment forms", "")],
"26.1.4": ["MP-13.2-01"],
"26.2.1.1": ["MP-13.1-01"],
"26.2.1.2": ["MP-13.2-01"],
"26.2.1.3": ["MP-13.2-02"],
"26.2.1.4": ["MP-13.1-02"],
"26.2.2.1": ["MP-13.1-03"],
"26.2.2.2": ["MP-13.1-03"],
"26.2.2.3": ["MP-13.1-03"],
"26.2.2.4": ["MP-13.1-03"],
"26.2.3.1": ["MP-13.1-04"],
"26.2.3.2": ["MP-13.1-04"],
"26.2.4.1": [N("billing", "MAND", "Automatically calculate VAT and other applicable taxes on bills", "")],
"26.2.4.2": [N("billing", "MAND", "Support different tax rates based on PCSO-defined parameters", "Effective-dated tax rules (G §7)")],
"26.2.4.3": ["TOR-26.2.4.2"],
"26.3.1.1": ["MP-13.2-01"],
"26.3.1.2": ["MP-13.2-01"],
"26.3.1.3": ["MP-13.2-02"],
"26.3.1.4": ["MP-13.2-03"],
"26.3.2.1": ["MP-13.1-03"],
"26.3.2.2": ["MP-13.1-03"],
"26.3.2.3": ["MP-13.1-03"],
"26.3.2.4": ["MP-13.1-03"],
"26.3.3.1": ["MP-13.2-04"],
"26.3.3.2": ["MP-13.2-04"],
"26.3.3.3": ["MP-13.2-04"],
"26.3.3.4": ["MP-13.2-05", "MP-13.2-06"],
"26.4.1.1": ["MP-13.3-03"],
"26.4.1.2": ["MP-13.3-04"],
"26.4.1.3": ["MP-13.3-06"],
"26.4.1.4": ["MP-13.3-06"],
"26.4.1.5": ["MP-13.3-03", "MP-13.3-05"],
"26.4.2.1": ["MP-13.3-01"],
"26.4.2.2": ["MP-13.3-01"],
"26.4.2.3": ["MP-13.3-01", "MP-13.3-06"],
"26.4.3.1": ["MP-13.3-03"],
"26.4.3.2": ["MP-13.3-04"],
"26.5.1": [N("billing", "MAND", "Retrieve customer information from the FAS customer master", "")],
"26.5.2": ["MP-13.1-06"],
"26.5.3": ["MP-21-02"],
"26.6.1": ["MP-14-01"],
"26.6.2": ["MP-14-02"],
"26.7.1": [N("billing", "MAND", "Match payments to their corresponding billing statements", "")],
"26.7.2": [N("billing", "MAND", "Notify unpaid billing statements and overdue payments", "")],
"26.8.1": ["MP-2.3-04"],
"26.8.2": [N("governance", "MAND", "Regular updates for ongoing BIR e-billing/e-invoice compliance at no cost to PCSO", "Warranty/support obligation; scope beyond warranty term to confirm (CL-049)")],
# 27.1 Operating environment
"27.1.1": ["MP-3.5-01"],
"27.1.2": ["MP-3.5-01", "MP-24-01", "MP-3.5-06"],
"27.1.3": ["MP-3.3-01"],
"27.1.4": ["MP-3.5-02", "MP-3.3-06"],
"27.1.5": ["MP-3.4-01", "MP-3.4-02", "MP-3.4-03", "MP-3.4-04"],
"27.1.6": ["MP-16.1-01"],
"27.1.7": ["MP-3.1-01", "MP-3.1-02", N("platform", "CLAR", "Use only the latest commercial versions of drivers, licences, services and other components", "Conflicts with master-prompt Java 17 / Spring Boot 3.x baseline (CL-004)")],
"27.1.8": ["MP-24-01"],
# 27.2 Security and secure coding
"27.2.1": ["MP-3.5-03"],
"27.2.2": ["MP-3.5-03"],
"27.2.3": ["MP-16.2-01"],
"27.2.4": ["MP-2.3-09"],
"27.2.5": ["MP-16.1-03"],
"27.2.6": ["MP-3.4-06", "MP-16.1-02"],
"27.2.7": ["MP-3.4-01", "MP-3.4-07"],
"27.2.8": ["MP-16.2-01", "MP-16.2-03"],
"27.2.9": ["MP-16.1-07"],
"27.2.10": ["MP-16.1-01"],
"27.2.11": [N("platform", "MAND", "Follow secure configuration guides for frameworks, servers and other components", "CIS benchmarks / vendor hardening guides; config scanned in CI")],
"27.2.12": ["MP-16.1-03", "MP-16.1-04"],
"27.2.13": ["MP-16.1-07"],
"27.2.14": ["MP-2.3-05"],
"27.2.15": ["MP-2.3-08"],
# 27.3 API
"27.3.1": ["MP-17-07"],
"27.3.2": ["MP-17-07"],
"27.3.3": ["MP-17-05", N("integrations", "MAND", "API authentication via OAuth 2.0, and also via API keys or tokens", "API keys only for system clients; hashed at rest, scoped, rotatable")],
"27.3.4": ["MP-3.5-03"],
"27.3.5": ["MP-17-01", N("integrations", "MAND", "RESTful CRUD endpoints", "Delete on financial records = cancel/void/deactivate, never physical delete (MP-4.4-09)")],
"27.3.6": ["MP-17-03"],
"27.3.7": ["MP-17-01"],
"27.3.8": ["MP-17-01"],
"27.3.9": ["MP-17-01"],
"27.3.10": ["MP-17-05"],
"27.3.11": ["MP-17-05"],
"27.3.12": ["MP-16.1-03"],
"27.3.13": ["MP-20-01"],
"27.3.14": ["MP-17-02"],
"27.3.15": ["MP-17-06"],
"27.3.16": ["MP-17-06"],
"27.3.17": ["MP-17-05", "MP-17-02", "MP-17-03", "MP-17-07"],
"27.3.18": ["MP-3.4-06", "MP-17-05"],
"27.3.19": ["MP-17-08"],
"27.3.20": ["MP-17-06"],
"27.3.21": ["MP-17-01", "MP-17-06"],
# 27.4 Logging
"27.4.1": ["MP-16.1-05"],
"27.4.2": ["MP-16.3-01", N("audit", "MAND", "Three log types: audit logging, error logging, transaction logging", "")],
"27.4.3": ["MP-16.3-02"],
"27.4.4": [N("audit", "MAND", "Error log fields: timestamp, level/severity, code, message, source, stack trace, affected data/resource, environment, user/session", "Stack traces stay in internal logs, never in API responses")],
"27.4.5": [N("audit", "MAND", "Transaction log fields: transaction ID, timestamp, user/entity, affected data, details, status, source, destination, error info, duration, size", "")],
# 27.5 Client environment
"27.5.1": ["MP-3.2-05"],
"27.5.2": ["MP-3.2-05"],
"27.5.3": ["MP-16.1-01"],
"27.5.4": ["MP-19-04", N("platform", "MAND", "Detect errors and failures in real time and start recovery automatically without data loss or corruption", "Transactional rollback, outbox retry, batch restart; measured in failure-injection tests")],
"27.5.5": ["TOR-27.4.4"],
"27.5.6": [N("notifications", "MAND", "Alerts to administrators and users on errors, recovery process and status", "")],
"27.5.7": ["MP-18-02"],
"27.5.8": ["MP-18-01"],
"27.5.9": ["MP-18-04"],
"27.5.10": [N("workflow", "MAND", "Workflow definition page for adopting the system's processes", "Workflow designer screen (C §5)")],
"27.5.11": ["MP-15-08", N("integrations", "EXT", "Digital signature integration in all transactions", "Scope of 'all transactions' and signature provider (CL-039)")],
"27.5.12": [N("integrations", "EXT", "Implement PCSO's current/existing and future digital signature", "Existing PCSO signature solution to be identified (CL-039)")],
# 27.6 Databases, backup and restore
"27.6.1": ["MP-20-01"],
"27.6.2": ["MP-3.3-07"],
"27.6.3": [N("platform", "EXT", "Strong database authentication (e.g., Entra ID) to control database access", "SQL Server Entra authentication; on-prem needs Azure Arc - confirm (CL-005)")],
"27.6.4": [N("platform", "MAND", "Database RBAC restricting privileges by role", "App login INSERT/SELECT/limited UPDATE; separate deploy principal; DBA roles audited")],
"27.6.5": ["MP-16.2-05", N("platform", "MAND", "Detect and flag any data manipulation outside the authorized application interface", "SQL Server Audit + ledger tables/hash verification; alert on non-app principals (F §7)")],
"27.6.6": [N("platform", "MAND", "Interface authentication, access validation and unauthorized-connection monitoring", "")],
"27.6.7": ["MP-19-06", "MP-20-02"],
"27.6.8": ["MP-19-06"],
"27.6.9": ["MP-19-06", "MP-3.3-05"],
"27.6.10": ["MP-3.3-06"],
"27.6.11": ["MP-20-02"],
"27.6.12": ["MP-16.2-01"],
"27.6.13": ["MP-16.2-01"],
"27.6.14": ["MP-3.3-04"],
"27.6.15": ["MP-16.3-01"],
"27.6.16": [N("platform", "MAND", "Alert all authorized personnel on unauthorized attempts to unmask data", "Unmask = permission-checked API; denied attempts raise security alert")],
"27.6.17": ["MP-16.1-07"],
"27.6.18": ["MP-16.1-03"],
"27.6.19": ["MP-19-01"],
"27.6.20": ["MP-20-01", "MP-20-03", "MP-19-06", "MP-16.2-01"],
"27.6.21": ["MP-16.2-02"],
# 27.7 Supplier responsibilities
"27.7.1": ["MP-23-12"],
"27.7.2": ["MP-23-02", "MP-23-03", "MP-23-04", "MP-23-05", "MP-23-06", "MP-23-07", "MP-23-08", "MP-23-09", "MP-23-10", "MP-23-11"],
"27.7.3": ["MP-23-16", "MP-23-17", "MP-23-18", "MP-23-19", "MP-23-20", "MP-23-21"],
"27.7.4": ["MP-23-15"],
"27.7.5": ["MP-23-30"],
"27.7.6": ["MP-23-31"],
"27.7.7": ["MP-23-30", "MP-23-31"],
"27.7.8": [N("governance", "MAND", "Regularly update all components to patched versions", "Patch cadence in support plan; SCA gate in CI")],
"27.7.9": ["MP-23-32"],
"27.7.10": [N("governance", "MAND", "All source code development/modification complies with the Technical Specification or as determined by PCSO", "")],
"27.7.11": ["MP-24-01"],
"27.7.12": [N("governance", "MAND", "Training for all PCSO FAS users", "")],
"27.7.13": [N("governance", "MAND", "Onsite training sessions with end-to-end logistics and training materials included in cost", "")],
"27.7.14": [N("governance", "MAND", "Complete UML, manuals, VA and PT reports before production deployment, with confirmation they meet PCSO specs", "")],
"27.7.15": ["MP-13.3-07", "MP-23-37"],
# 28 Eligibility - bid-stage qualification, not system scope (traced in index only)
"28.1": "BID",
"28.2": "BID",
# 29 Delivery schedule
"29.1": ["MP-24-01"],
"29.2": ["MP-25-02"],
"29.3": ["MP-25-03"],
"29.4": ["MP-25-01"],
"29.5": [N("governance", "MAND", "UAT and Train-the-Trainer in months 7-8 for all rollout team members and alternates", "")],
"29.6": [N("governance", "MAND", "Rollout schedule: Head Office and satellite offices month 9, then departments and 75 named branches plus 7 new-branch slots in two-week slots through month 20", "Plan I §5")],
# 30 Warranty and support
"30.1": [N("governance", "MAND", "Three-year warranty from software acceptance covering functionality, performance and spec compliance", "Acceptance milestone definition (CL-053)")],
"30.2": [N("governance", "MAND", "Three-year Software Assurance co-terminus with warranty: patches, fixes, minor updates, major versions, technical support, compatibility with environment updates; renewal optional", "")],
"30.3": [N("platform", "MAND", "Warranty includes uptime guarantee of at least 99.5%, defect and vulnerability resolution, 24/7 helpdesk and remote assistance", "Drives HA design (C §10); measurement method to agree (CL-038)")],
"30.4": [N("governance", "MAND", "Defect correction, patches, minor updates, security fixes, compliance updates (tax, reporting), remote and on-site support at no additional cost", "")],
"30.5": [N("governance", "MAND", "Service response/resolution times: Critical 1h/4-8h, High 2h/12-24h, Medium 4h/3-5 days, Low 8h/7 days", "")],
"30.6": [N("governance", "MAND", "PCSO remedies on warranty failure: SLA penalties, payment withholding, termination", "Contractual")],
"30.7": [N("governance", "MAND", "Remediate unmet performance metrics within the SLA period, else liquidated damages", "Contractual")],
"30.8": [N("governance", "MAND", "Notify disruption/SLA breach within 24h; RCA within 5 working days; corrective and preventive action", "")],
}

# Enumerated report / form lists split into one index row each.
SPLITS = {
"6.4": [("Pre-Closing Trial Balance", ["MP-5.6-01"]), ("Post-Closing Trial Balance", ["MP-5.6-02"]), ("Cash Flows", ["MP-5.6-06"]),
        ("Financial Position", ["MP-5.6-07"]), ("Comprehensive Income", ["MP-5.6-08"]), ("Prize Fund Utilization", ["MP-5.6-10"]),
        ("Charity Fund Utilization", ["MP-5.6-11"]), ("Operating Fund Utilization", ["MP-5.6-12"]), ("Changes in Equity", ["MP-5.6-09"])],
"10.1.14": [(t, None) for t in ["Monthly Accomplishment Report", "Report of Collections and Deposits", "Reports of Check Issued/Prepared",
        "Report of Checks Disbursed", "Report of Cash Disbursed", "Report of Checks Spoiled/Returned/Cancelled",
        "Report of Checks Available for Release", "Report of Checks Not Yet Available for Release",
        "Report on the various status of checks (prepared, released, unreleased/on hand, stale, negotiated and others)",
        "Report on time monitoring of check preparation on a per-user basis",
        "Time monitoring report of check preparation per user / Cash Receipts and Deposits Record (item text merged in TOR)",
        "Petty Cash Fund Record", "Cash Disbursement Record", "Check Disbursement Record"]],
"13.8": [("Schedule of Ageing of Accounts Payable", ["MP-7.2-14"]), ("Subsidiary Ledger per payee/supplier", ["MP-7.2-14"]),
         ("Schedules of Prepaid/Accrued expenses", ["MP-7.2-13"]), ("Schedule of processed Petty Cash Fund", ["MP-7.2-02"]),
         ("Ad Hoc Reports (AP)", None)],
"21.6": [("Monthly Budget Utilization - Operating, Charity, Printing Cost and Prize Fund", ["MP-9-10"]),
         ("Cumulative Budget Utilization - Operating, Charity, Printing Cost and Prize Fund", ["MP-9-10"]),
         ("Registry of Budget Utilization - PS, MOOE and Capital Expenses of Operating, Charity and Printing Cost Fund", ["MP-9-10"]),
         ("Budget Monitoring per Item, per fund for MOOE and Capital Expenses of Operating, Charity and Printing Cost Fund", ["MP-9-10"]),
         ("Comparative report of all budget utilization and budget monitoring", ["MP-9-10"]),
         ("Ad Hoc Reports (budget)", None)],
"22.9.1": [("Inspection and Acceptance Report (IAR)", ["MP-10.4-01"]), ("Property Card (PC)", ["MP-10.4-02"]),
           ("Inventory Custodian Slip (ICS)", ["MP-10.4-03"]), ("Property Acknowledgement Receipt (PAR)", ["MP-10.4-04"]),
           ("Waste Material Report (WMR)", ["MP-10.4-05"]), ("Report of Lost, Stolen, Damaged or Destroyed Property (RLSDDP)", ["MP-10.4-06"]),
           ("Property Transfer Report (PTR)", ["MP-10.4-07"]), ("Inventory and Inspection Report of Unserviceable Property (IIRUP)", ["MP-10.4-08"]),
           ("Report on the Physical Count of PPE (RPCPPE)", ["MP-10.4-09"]), ("List of PPEs Found at Station", None),
           ("List of Non-Existing/Missing PPEs", ["MP-10.4-16"]), ("Receipt of Returned Property", ["MP-10.4-15"]),
           ("List of Properties for Repair and Maintenance", ["MP-10.4-18"]), ("List of Properties with Valid Service Warranty", ["MP-10.4-17"]),
           ("Ad Hoc Reports (property)", ["MP-10.4-20"]), ("Report on Lease of Real Properties", ["MP-10.4-19"]),
           ("Report on Physical Count of Semi-Expendable", ["MP-10.4-13"]), ("Semi-expendable Property Card (SEPC)", ["MP-10.4-10"]),
           ("Semi-Expendable Property Ledger Card (SPLC)", ["MP-10.4-11"]), ("Registry of Semi-expendable Property Issued (RegSPI)", ["MP-10.4-12"]),
           ("Inventory Transfer Report (ITR)", ["MP-10.4-14"]), ("Receipt of Returned Semi-expendable Property (RRSP)", None),
           ("Report on Semi-expendable Property Issued (RSPI)", None), ("Report on the Physical Count of Semi-expendable Property (RPCSP)", ["MP-10.4-13"]),
           ("Report on Lost, Stolen, Damaged or Destroyed Semi-expendable Property (RLSDDSP)", None),
           ("Inventory and Inspection Report on Unserviceable Semi-expendable Property (IIRUSP)", None)],
"23.22": [("Report on Physical Count of Inventories (RPCI)", ["MP-11.2-01"]), ("Stock Card (SC) per inventory type, responsibility code, warehouse location", ["MP-11.2-02"]),
          ("Requisition and Issue Slip (RIS)", ["MP-11.2-03"]), ("Inspection and Acceptance Report (IAR)", ["MP-11.2-04"]),
          ("Ad-Hoc Report (inventory)", ["MP-11.2-07"]), ("Report on Supplies and Materials Issued (RSMI)", ["MP-11.2-05"]),
          ("Perpetual Bin Card (PBC)", ["MP-11.2-06"])],
"25.1.15": [("Subsidiary Ledger of Agents (per area, branch) and employees", ["MP-8.3-01"]),
            ("Schedule for Aging of Accounts Receivable - Agents and Employees", ["MP-8.3-01"]),
            ("Ad Hoc Reports (AR)", None), ("Exception Reports (AR)", None)],
}
SPLIT_MODULE = {"6.4": "financialreporting", "10.1.14": "cashmanagement", "13.8": "accountspayable", "21.6": "budget",
                "22.9.1": "fixedassets", "23.22": "inventory", "25.1.15": "accountsreceivable"}

# TOR narrative sections I-XVI (Schedule of Requirements, earlier full bidding document).
# Value: (clause_type, targets, note). clause_type: CONTEXT, LIST_INTRO, OBJECTIVE, REQUIREMENT, CONTRACTUAL,
# BID_ELIGIBILITY, PCSO_OBLIGATION. Objectives are not separately testable: they are verified through the mapped rows.
OBJ = "Objective: verified through the mapped requirement rows, not tested on its own"
PCSO_OBL = "PCSO obligation, not a supplier deliverable; traced as a project dependency"
NM = {
"N-I": ("CONTEXT", [], "Project title"),
"N-II": ("CONTEXT", [], "End-user: Accounting and Budget Department (ABD) - primary process owner for UAT sign-off"),
"N-III": ("CONTEXT", [], "Background; restated as objectives in IV"),
"N-IV": ("LIST_INTRO", [], ""),
"N-IV.1": ("OBJECTIVE", ["MP-5.3-08", "MP-18-01"], OBJ),
"N-IV.2": ("OBJECTIVE", ["MP-5.1-01", "MP-5.1-02"], OBJ),
"N-IV.3": ("OBJECTIVE", ["MP-5.6-18", "MP-5.6-23"], OBJ),
"N-IV.4": ("OBJECTIVE", ["MP-15-04", "MP-16.3-01", "MP-5.1-02"], OBJ),
"N-IV.5": ("OBJECTIVE", ["MP-16.1-01", "MP-5.6-14"], OBJ),
"N-IV.6": ("OBJECTIVE", ["MP-9-09", "MP-7.2-08"], OBJ),
"N-IV.7": ("OBJECTIVE", ["MP-5.3-08", "MP-4.2-02"], OBJ),
"N-IV.8": ("OBJECTIVE", ["MP-6.3-03", "MP-5.3-12"], OBJ),
"N-IV.9": ("OBJECTIVE", ["MP-16.1-01", "MP-16.2-03"], OBJ),
"N-IV.10": ("OBJECTIVE", ["MP-19-01", "MP-19-03"], OBJ),
"N-IV.11": ("OBJECTIVE", ["MP-2.3-02", "MP-2.3-05"], OBJ),
"N-IV.12": ("OBJECTIVE", ["MP-5.6-20", "MP-5.6-15"], OBJ),
"N-V": ("REQUIREMENT", [N("governance", "MAND", "Deliver, install, configure, implement, commission, warranty-support and maintain the FAS per the approved Technical Specifications", "Umbrella scope; warranty/maintenance per TOR 30")], ""),
"N-VI": ("CONTRACTUAL", ["MP-25-01"], "Contract period reckoned from receipt of NTP; follows the delivery schedule (TOR 29)"),
"N-VII": ("CONTRACTUAL", ["MP-2.3-07"], "This procurement is by competitive bidding under RA 12009 and its 2026 IRR"),
"N-VIII": ("CONTRACTUAL", [N("governance", "MAND", "Contract price within the ABC of PHP 180,000,000 inclusive of all taxes, fees and licences: FAS PHP 144M (Capital Outlay) and warranty, maintenance and support PHP 36M (MOOE)", "'Inclusive of all applicable ... licenses' bears on who supplies SQL Server and other licences (CL-005, RK-L01)"), "MP-24-02"], ""),
"N-IX": ("LIST_INTRO", ["MP-2.3-10"], ""),
"N-IX.1": ("REQUIREMENT", ["MP-2.3-01", "MP-2.3-02"], ""),
"N-IX.2": ("REQUIREMENT", ["MP-2.3-02", "MP-16.3-01"], ""),
"N-IX.3": ("REQUIREMENT", ["MP-9-01", "MP-9-05"], ""),
"N-IX.4": ("REQUIREMENT", ["MP-2.3-07"], ""),
"N-IX.5": ("REQUIREMENT", ["MP-2.3-05"], ""),
"N-IX.6": ("REQUIREMENT", ["MP-2.3-09", "MP-2.3-10"], ""),
"N-IX.7": ("REQUIREMENT", ["MP-19-06", "MP-2.3-10"], ""),
"N-IX.8": ("REQUIREMENT", ["MP-15-08", N("governance", "MAND", "Comply with electronic transactions and records laws where applicable (e.g., RA 8792 Electronic Commerce Act) for electronic documents, records and signatures", "Applicability with PCSO Legal, together with CL-039")], ""),
"N-IX.9": ("REQUIREMENT", ["MP-2.3-06"], ""),
"N-IX.p1": ("REQUIREMENT", ["MP-2.1-04", "MP-4.4-05", "TOR-1.12"], ""),
"N-X": ("REQUIREMENT", [N("governance", "MAND", "Prepare and submit a detailed implementation plan covering at minimum the eleven phases listed in TOR X", "Plan I is the draft")], ""),
"N-X.1": ("REQUIREMENT", ["TOR-N-X"], "Requirements validation uses the traceability register (MP-2.1-01)"),
"N-X.2": ("REQUIREMENT", [N("governance", "MAND", "Business process assessment (current and target processes) as a project phase and deliverable", "")], ""),
"N-X.3": ("REQUIREMENT", ["TOR-N-X", "MP-23-02"], ""),
"N-X.4": ("REQUIREMENT", ["TOR-N-X", "MP-23-36"], ""),
"N-X.5": ("REQUIREMENT", ["TOR-N-X", "MP-17-07"], ""),
"N-X.6": ("REQUIREMENT", ["TOR-N-X", "MP-23-28"], ""),
"N-X.7": ("REQUIREMENT", ["TOR-N-X", "MP-23-29"], ""),
"N-X.8": ("REQUIREMENT", ["TOR-N-X", "TOR-27.7.12"], ""),
"N-X.9": ("REQUIREMENT", ["TOR-N-X"], "Detailed in the deployment and rollback plan (MP-23-33)"),
"N-X.10": ("REQUIREMENT", ["TOR-N-X", "TOR-30.4"], ""),
"N-X.11": ("REQUIREMENT", [N("governance", "MAND", "Project completion and turnover", "Turnover contents to agree with PCSO; master-prompt source-code and ownership terms are MP-24-03")], ""),
"N-X.p1": ("REQUIREMENT", [N("governance", "MAND", "Designated supplier Project Manager coordinating with PCSO's authorized project team throughout implementation", "")], ""),
"N-XI": ("LIST_INTRO", ["MP-23-28"], "Testing before deployment"),
"N-XI.1": ("REQUIREMENT", ["MP-22-01"], ""),
"N-XI.2": ("REQUIREMENT", ["MP-22-02"], ""),
"N-XI.3": ("REQUIREMENT", ["MP-22-03"], ""),
"N-XI.4": ("REQUIREMENT", ["MP-23-36"], ""),
"N-XI.5": ("REQUIREMENT", ["MP-20-03"], ""),
"N-XI.6": ("REQUIREMENT", ["MP-23-29"], ""),
"N-XI.p1": ("REQUIREMENT", [N("governance", "MAND", "Production deployment only after successful UAT and acceptance/approval by authorized PCSO representatives", "Go/no-go gate (J §5)")], ""),
"N-XII": ("REQUIREMENT", [N("governance", "MAND", "Comprehensive training for system administrators, accounting personnel, budget personnel, end-users, supervisors and approving authorities, and other PCSO-identified users", "Curricula per audience")], ""),
"N-XII.1": ("REQUIREMENT", ["TOR-N-XII"], ""), "N-XII.2": ("REQUIREMENT", ["TOR-N-XII"], ""), "N-XII.3": ("REQUIREMENT", ["TOR-N-XII"], ""),
"N-XII.4": ("REQUIREMENT", ["TOR-N-XII"], ""), "N-XII.5": ("REQUIREMENT", ["TOR-N-XII"], ""), "N-XII.6": ("REQUIREMENT", ["TOR-N-XII"], ""),
"N-XII.p1": ("REQUIREMENT", ["MP-23-34", "MP-23-22", "MP-23-26"], "Training materials, user manuals and administrator manuals are explicit deliverables"),
"N-XIII": ("BID_ELIGIBILITY", [], ""),
**{f"N-XIII.{k}": ("BID_ELIGIBILITY", [], "Same as TOR 28.1" if k == 7 else ("Same as TOR 28.2" if k == 8 else "")) for k in range(1, 9)},
"N-XIV": ("PCSO_OBLIGATION", [], PCSO_OBL),
"N-XIV.1": ("PCSO_OBLIGATION", [], PCSO_OBL + "; needed for the governance cadence (I §4)"),
"N-XIV.2": ("PCSO_OBLIGATION", [], PCSO_OBL + "; source of answers to the clarification register (L)"),
"N-XIV.3": ("PCSO_OBLIGATION", [], PCSO_OBL + "; data migration and integrations depend on it (CL-046, H)"),
"N-XIV.4": ("PCSO_OBLIGATION", [], PCSO_OBL + "; phase-gate sign-off"),
"N-XIV.5": ("PCSO_OBLIGATION", [], PCSO_OBL + "; UAT testers (J §5, RK-S05)"),
"N-XIV.6": ("PCSO_OBLIGATION", [], PCSO_OBL + "; training rosters (I §5)"),
"N-XIV.7": ("PCSO_OBLIGATION", [], PCSO_OBL + "; clarification turnaround (RK-S03)"),
"N-XIV.8": ("PCSO_OBLIGATION", [], PCSO_OBL),
"N-XV": ("CONTRACTUAL", [N("governance", "MAND", "Payments only on submitted and accepted deliverables; warranty/maintenance/support paid at FAS acceptance, year 2 and year 3 after acceptance", "Acceptance definition (CL-053)")], ""),
"N-XVI": ("CONTRACTUAL", ["TOR-30.6", "TOR-30.7"], "Liquidated damages for delay per contract and procurement rules"),
}

# TOR clauses that change the interpretation of an existing MP row: (row, note to append, new classification or None)
OVERRIDES = {
"MP-3.1-01": ("TOR 27.1.7 requires the latest commercial versions of components; Java 17 is not the latest LTS - CL-004", "CLAR"),
"MP-3.1-02": ("TOR 27.1.7 latest-versions clause - CL-004", "CLAR"),
"MP-3.3-01": ("TOR 27.1.3: most recent version of SQL Server Enterprise", None),
"MP-3.4-03": ("TOR 27.1.5 lists SAML 2.0 among supported standards", None),
"MP-3.4-04": ("TOR 27.1.5 lists LDAP among supported standards ('or')", None),
"MP-6.2-11": ("TOR 15.13 confirms: hard stop, no override allowed (CL-015 closed)", None),
"MP-9-05": ("REPLACE: TOR 21.4: hard control prevents processing *without override approval*; an approved override path is required (G §6 updated; CL-029)", None),
"MP-13.2-04": ("TOR 26.3.3.3: system-controlled, sequential, gap-free numbering is mandatory (CL-022 narrowed)", None),
"MP-17-02": ("TOR 27.3.14 cites RFC 7807; RFC 9457 obsoletes it with a compatible format", None),
"MP-18-04": ("TOR 27.5.9: every upload is reviewed and approved before commit (not only 'where required')", None),
"MP-15-08": ("TOR 27.5.11: digital signature in all transactions", None),
"MP-24-01": ("TOR 27.1.8, 27.7.11, 29.1 require perpetual unlimited licences; 27.1.2 asks bidders to define allowable models incl. subscription - CL-044", None),
"MP-25-01": ("TOR 29.4: delivery in 6 months, production in month 8", None),
"MP-25-02": ("TOR 29.2 + 29.6: branch rollout runs months 9-20", None),
"MP-25-03": ("TOR 29.3: 1 week training then 1 week parallel run per site (CL-045 narrowed)", "MAND"),
"MP-2.3-01": ("TOR 1.1, 2.1.1, 10.1.1, 23.1 explicitly require PFRS conformity (CL-010 narrowed to COA chart/statement formats)", "MAND"),
"MP-2.3-03": ("TOR 22.1.1 and 22.9.1 explicitly require GAM compliance for PPE/semi-expendables and property forms", "MAND"),
"MP-14-01": ("TOR 26.1.3 and 26.6.1 list the payment channels explicitly; gateway provider still external (CL-040)", "MAND"),
"MP-10.5-02": ("TOR 22.11.1-22.11.8", None),
"MP-17-08": ("TOR 27.3.19: PCSO provides the integration matrix; H is the supplier's draft input", None),
"MP-2.3-07": ("TOR narrative VII: this procurement itself is under RA 12009 and its 2026 IRR; confirm the same rules govern the procurement module (CL-020)", None),
}

# MP rows with no TOR clause: DER = needed to implement an explicit TOR requirement; PROP = owner-mandated in the
# master prompt or our design decision (not explicitly specified by the TOR). Anything not listed keeps its class.
MP_ONLY_CLASS = {
 "DER": ["MP-2.1-02", "MP-2.1-03", "MP-2.1-04", "MP-3.3-03", "MP-4.4-01", "MP-4.4-02", "MP-4.4-03", "MP-4.4-04", "MP-4.4-05",
         "MP-4.4-07", "MP-4.4-08", "MP-4.4-10", "MP-5.1-03", "MP-5.1-04", "MP-5.2-01", "MP-5.2-02", "MP-5.2-03", "MP-5.3-16",
         "MP-5.4-01", "MP-5.5-03", "MP-5.5-05", "MP-5.5-06", "MP-5.5-07", "MP-5.6-13", "MP-5.6-24", "MP-6.1-10", "MP-6.3-05",
         "MP-6.3-06", "MP-6.3-07", "MP-6.3-08", "MP-7.3-01", "MP-8.1-10", "MP-9-03", "MP-9-11", "MP-10.3-01", "MP-10.3-02",
         "MP-10.3-05", "MP-10.3-06", "MP-10.3-09", "MP-11-03", "MP-11-06", "MP-11-08", "MP-11-09", "MP-11.1-03", "MP-12.2-02",
         "MP-13.1-02", "MP-14-04", "MP-15-02", "MP-15-03", "MP-15-04", "MP-15-06", "MP-15-10", "MP-16.1-06", "MP-16.2-04",
         "MP-16.2-06", "MP-16.3-03", "MP-17-04", "MP-17-09", "MP-18-07", "MP-18-08", "MP-19-02", "MP-19-03", "MP-19-05",
         "MP-19-07", "MP-21-03", "MP-21-05", "MP-21-08", "MP-22-01", "MP-22-02", "MP-22-03", "MP-22-04", "MP-22-05",
         "MP-23-01", "MP-23-13", "MP-23-14", "MP-23-27", "MP-23-28", "MP-23-29", "MP-23-33", "MP-23-36", "MP-26-01",
         "MP-26-02", "MP-29-01", "MP-2.1-01", "MP-4.1-02", "MP-4.2-01", "MP-4.3-01", "MP-4.3-02", "MP-4.3-03", "MP-4.3-04",
         "MP-4.3-05", "MP-4.3-06", "MP-4.3-07", "MP-4.3-08", "MP-4.3-09", "MP-4.3-10", "MP-12.3-02", "MP-25-04",
         "MP-23-34", "MP-3.5-05", "MP-11.2-11", "MP-3.5-04", "MP-3.3-02", "MP-21-09", "MP-11-12", "MP-8.2-02"],
 "PROP": ["MP-3.1-03", "MP-3.1-04", "MP-3.1-05", "MP-3.1-06", "MP-3.1-07", "MP-3.1-08", "MP-3.1-09", "MP-3.1-10", "MP-3.1-11",
          "MP-3.2-01", "MP-3.2-02", "MP-3.2-03", "MP-3.2-04", "MP-3.3-05", "MP-4.1-01", "MP-3.4-05", "MP-21-01", "MP-21-04", "MP-21-06",
          "MP-23-22", "MP-23-23", "MP-23-24", "MP-23-25", "MP-23-26", "MP-23-35", "MP-24-03", "MP-14-03", "MP-11-05"],
}

# ---------------------------------------------------------------------------
rows = list(csv.DictReader(open(REG_IN, encoding="utf-8")))
cols = list(rows[0].keys())
if "source" not in cols:
    cols.insert(cols.index("tor_ref") + 1, "source")
by_id = {r["req_id"]: r for r in rows}
tor_refs = collections.defaultdict(list)
new_rows, index = [], []
EVID = {"MAND": "Automated test report + UAT sign-off", "DER": "Automated test report + design review",
        "PROP": "Approved design decision record", "CLAR": "PCSO written clarification, then tests",
        "EXT": "Interface spec + external test-environment results"}
headings = {it["id"]: it["text"] for it in ITEMS if it["text"].upper() == it["text"]}
title_of = lambda cid: headings.get(cid.split(".")[0], "")

def add_new(rid, clause_label, spec):
    st = "BLOCKED" if spec["cls"] in ("CLAR", "EXT") else "NOT_STARTED"
    new_rows.append({"req_id": rid, "mp_section": "", "tor_ref": clause_label, "source": "TOR", "requirement": spec["summary"],
                     "classification": spec["cls"], "module": spec["module"], "implementation": spec["note"] or "Per module design",
                     "key_entities": "", "api_endpoints": "", "ui_screens": "", "controls": "", "test_ids": f"TC-{rid}-*",
                     "uat_id": f"UAT-{rid}", "evidence": EVID[spec["cls"]], "status": st})

def resolve(clause_label, targets, newbase):
    ids, n = [], 0
    for t in targets:
        if isinstance(t, dict):
            n += 1
            rid = newbase if sum(isinstance(x, dict) for x in targets) == 1 else f"{newbase}-{n:02d}"
            add_new(rid, clause_label, t); ids.append(rid)
        else:
            ids.append(t)
            if t in by_id: tor_refs[t].append(clause_label)
    return ids

seen = set()
for it in ITEMS:
    cid, text = it["id"], it["text"]
    seen.add(cid)
    if cid in headings or cid in ("11.1", "19.1"):
        index.append({"tor_ref": cid, "section": title_of(cid), "clause_type": "HEADING", "clause_text": text,
                      "coverage": "HEADING", "req_ids": "", "notes": ""})
        continue
    spec = M.get(cid)
    if spec is None:
        sys.exit(f"unmapped clause {cid}")
    if spec == "BID":
        index.append({"tor_ref": cid, "section": title_of(cid), "clause_type": "BID_ELIGIBILITY", "clause_text": text,
                      "coverage": "OUT_OF_SYSTEM_SCOPE", "req_ids": "",
                      "notes": "Bidder qualification evaluated at post-qualification; no system requirement. Supporting evidence goes in the bid."})
        continue
    if spec == "SPLIT":
        index.append({"tor_ref": cid, "section": title_of(cid), "clause_type": "REPORT_LIST", "clause_text": text,
                      "coverage": "SEE_SUB_ITEMS", "req_ids": "", "notes": f"{len(SPLITS[cid])} enumerated items below"})
        for k, (name, mp) in enumerate(SPLITS[cid], 1):
            lab = f"{cid}({k})"
            if mp:
                ids = resolve(lab, mp, None); cov = "COVERED"
            else:
                cls, note = ("CLAR", "TOR text merges items 10 and 11 - confirm intended report (CL-054)") if "merged" in name else ("MAND", "Format from PCSO (CL-017)")
                ids = resolve(lab, [N(SPLIT_MODULE[cid], cls, f"Report: {name}", note)], f"TOR-{cid}-{k:02d}")
                cov = "NEW_ROW"
            index.append({"tor_ref": lab, "section": title_of(cid), "clause_type": "REPORT", "clause_text": name,
                          "coverage": cov, "req_ids": "; ".join(ids), "notes": ""})
        continue
    has_new = any(isinstance(t, dict) for t in spec)
    has_old = any(not isinstance(t, dict) for t in spec)
    ids = resolve(cid, spec, f"TOR-{cid}")
    cov = "COVERED" if not has_new else ("EXTENDED" if has_old else "NEW_ROW")
    index.append({"tor_ref": cid, "section": title_of(cid), "clause_type": "REQUIREMENT", "clause_text": text,
                  "coverage": cov, "req_ids": "; ".join(ids), "notes": ""})

# TOR narrative sections I-XVI
nseen, WEAK = set(), set()  # WEAK: objective clauses - traced in tor_ref but never promote a row to MAND
for it in NARR:
    cid, text = it["id"], it["text"]
    nseen.add(cid)
    if cid not in NM:
        sys.exit(f"unmapped narrative clause {cid}")
    ctype, targets, note = NM[cid]
    if it["printed"] not in ("", "•") and it["printed"] != cid.rsplit(".", 1)[-1]:
        note = (note + "; " if note else "") + f"printed as item {it['printed']} in the TOR"
    ids = resolve(cid, targets, f"TOR-{cid}") if targets else []
    if ctype == "OBJECTIVE": WEAK.add(cid)
    if ctype == "CONTEXT": cov = "CONTEXT"
    elif ctype == "BID_ELIGIBILITY": cov = "OUT_OF_SYSTEM_SCOPE"
    elif ctype == "PCSO_OBLIGATION": cov = "PCSO_OBLIGATION"
    elif ctype == "OBJECTIVE": cov = "OBJECTIVE"
    elif not targets: cov = "SEE_SUB_ITEMS"
    else:
        has_new = any(isinstance(t, dict) for t in targets)
        cov = "COVERED" if not has_new else ("EXTENDED" if any(not isinstance(t, dict) for t in targets) else "NEW_ROW")
    index.append({"tor_ref": cid, "section": it["section"], "clause_type": ctype, "clause_text": text,
                  "coverage": cov, "req_ids": "; ".join(ids), "notes": note})
assert not NARR or not set(NM) - nseen, f"narrative mapping keys not in TOR: {set(NM) - nseen}"

# validation
missing = set(M) - seen
assert not missing, f"mapping keys not in TOR: {missing}"
all_ids = set(by_id) | {r["req_id"] for r in new_rows}
for row in index:
    for rid in filter(None, row["req_ids"].split("; ")):
        assert rid in all_ids, f"{row['tor_ref']} -> unknown {rid}"
for rid in list(OVERRIDES) + MP_ONLY_CLASS["DER"] + MP_ONLY_CLASS["PROP"]:
    assert rid in by_id, f"unknown override/class row {rid}"
dup = [r for r, c in collections.Counter(MP_ONLY_CLASS["DER"] + MP_ONLY_CLASS["PROP"]).items() if c > 1]
assert not dup, dup

# references TOR-x rows reused from other clauses (e.g. 2.1.3 -> TOR-1.3)
for row in index:
    for rid in filter(None, row["req_ids"].split("; ")):
        if rid.startswith("TOR-"):
            nr = next(r for r in new_rows if r["req_id"] == rid)
            if row["tor_ref"] not in nr["tor_ref"].split("; "):
                nr["tor_ref"] += "; " + row["tor_ref"]

STILL = []
for r in rows:
    refs = tor_refs.get(r["req_id"], [])
    r["tor_ref"] = "; ".join(dict.fromkeys(refs)) if refs else "NONE"
    r["source"] = "TOR+MP" if refs else "MP"
    if r["req_id"] in OVERRIDES:
        note, cls = OVERRIDES[r["req_id"]]
        if note.startswith("REPLACE:"):
            r["implementation"] = note[len("REPLACE:"):].strip()
        else:
            r["implementation"] = (r["implementation"] + " | " if r["implementation"] else "") + note
        if cls: r["classification"] = cls
    if not [l for l in refs if l not in WEAK]:
        for cls, lst in MP_ONLY_CLASS.items():
            if r["req_id"] in lst and r["classification"] == "MAND":
                r["classification"] = cls
        if r["classification"] == "MAND":
            STILL.append(f"{r['req_id']} {r['requirement'][:90]}")
    r["evidence"] = EVID[r["classification"]]
    if r["classification"] in ("CLAR", "EXT"): r["status"] = "BLOCKED"
    elif r["status"] == "BLOCKED": r["status"] = "DESIGNED" if r["mp_section"].split(".")[0] in ("2","3","4","5","15","16","17","18") else "NOT_STARTED"

if STILL: sys.exit("MP-only rows still MAND:\n" + "\n".join(STILL))
with open(f"{OUT_DIR}/B-requirements-register.csv", "w", newline="", encoding="utf-8") as f:
    w = csv.DictWriter(f, fieldnames=cols, lineterminator="\n"); w.writeheader(); w.writerows(rows + new_rows)
with open(f"{OUT_DIR}/B-tor-clause-index.csv", "w", newline="", encoding="utf-8") as f:
    w = csv.DictWriter(f, fieldnames=["tor_ref", "section", "clause_type", "clause_text", "coverage", "req_ids", "notes"], lineterminator="\n")
    w.writeheader(); w.writerows(index)

allr = rows + new_rows
print("register rows", len(allr), collections.Counter(r["source"] for r in allr))
print("classification", collections.Counter(r["classification"] for r in allr))
print("status", collections.Counter(r["status"] for r in allr))
print("index", len(index), collections.Counter(r["coverage"] for r in index))
print("unmapped MP rows (source=MP):", sum(1 for r in rows if r["source"] == "MP"))
