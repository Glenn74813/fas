"""Builds the bid's Statement of Compliance with the Technical Specifications (TOR1 Section VII) as HTML,
laid out like the TOR's own compliance form, with every clause's reference documents pointing at
Annex A (manuals and documents) and Annex B (screenshots of the system).

Inputs: docs/phase0/B-tor-clause-index.csv, the register (status, via inventory.py), docs/bid/build/shots.json
(from capture.mjs and extras.mjs). Output: docs/bid/build/statement-of-compliance.html; pdf.mjs prints it.
Usage (repo root): python3 docs/bid/tools/build.py
"""
import csv
import collections
import html
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
BUILD = ROOT / "docs/bid/build"
sys.path.insert(0, str(ROOT / "docs/phase0/tools"))
import inventory as inv  # noqa: E402

# ------------------------------------------------------------------ Annex A: documents submitted with the statement
DOCS = [
    ("A-1", "User Manual, Chapter 1: Getting started and everyday use", "docs/manuals/user-manual/01-getting-started.md"),
    ("A-2", "User Manual, Chapter 2: Accounting", "docs/manuals/user-manual/02-accounting.md"),
    ("A-3", "User Manual, Chapter 3: Treasury", "docs/manuals/user-manual/03-treasury.md"),
    ("A-4", "User Manual, Chapter 4: Payables", "docs/manuals/user-manual/04-payables.md"),
    ("A-5", "User Manual, Chapter 5: Receivables and billing", "docs/manuals/user-manual/05-receivables-and-billing.md"),
    ("A-6", "User Manual, Chapter 6: Supply and property", "docs/manuals/user-manual/06-supply-and-property.md"),
    ("A-7", "User Manual, Chapter 7: Budget and reports", "docs/manuals/user-manual/07-budget-and-reports.md"),
    ("A-8", "Technical Manual", "docs/manuals/technical-manual.md"),
    ("A-9", "Administrator Guide", "docs/ops/administrator-guide.md"),
    ("A-10", "Operations Manual", "docs/ops/operations-manual.md"),
    ("A-11", "Installation and Deployment Guide", "docs/ops/installation-and-deployment.md"),
    ("A-12", "Backup and Recovery Procedures", "docs/ops/backup-and-recovery.md"),
    ("A-13", "Secure Configuration Guide", "docs/ops/secure-configuration.md"),
    ("A-14", "Test Plan and Acceptance Criteria", "docs/manuals/test-plan.md"),
    ("A-15", "Trainer Manual", "docs/manuals/trainer-manual.md"),
    ("A-16", "Train-the-Trainer Manual", "docs/manuals/train-the-trainer-manual.md"),
    ("A-17", "UML Diagrams", "docs/technical/uml/README.md"),
    ("A-18", "BIR CAS Compliance Matrix (Annex B of RR 9-2009)", "docs/technical/bir-annex-b.md"),
    ("A-19", "Integration Matrix", "docs/technical/integration-matrix.md"),
]

# Menu labels of the screens (as the system shows them).
SCREEN = {
    "/": "Home", "/journals": "Journal entries", "/recurring-journals": "Recurring journals", "/ledgers": "Ledgers",
    "/statements": "Financial statements", "/accounts": "Chart of accounts", "/periods": "Fiscal periods",
    "/posting-rules": "Posting rules", "/foreign-currency": "Foreign currency", "/cost-allocation": "Cost allocation",
    "/cash": "Cash management", "/checks": "Checks", "/bank-reconciliation": "Bank reconciliation",
    "/petty-cash": "Petty cash", "/payables": "Accounts payable", "/payment-requests": "Payment requests",
    "/expense-schedules": "Prepaid and accrued", "/ap-ledger": "AP ledger and GL postings",
    "/supplier-confirmations": "Supplier confirmations", "/suppliers": "Suppliers", "/receivables": "Accounts receivable",
    "/employee-receivables": "Employee receivables", "/billing": "Billing", "/revenue": "Revenue allocation",
    "/budget": "Budget", "/procurement": "Procurement", "/inventory": "Inventory", "/property": "Property (PPE)",
    "/property-losses": "Property losses", "/my-accountability": "My accountability",
    "/management-reports": "Management reports", "/adhoc-reports": "Ad hoc reports", "/tasks": "Approvals",
    "/workflow": "Workflow definitions", "/delegations": "Delegations", "/notifications": "Notifications",
    "/alerts": "My alerts", "/imports": "Data imports", "/organization": "Organization", "/access": "Users and access",
    "/configuration": "Configuration", "/numbering": "Document numbering", "/validation-rules": "Validation rules",
    "/document-templates": "Document templates", "/integrations": "Integrations", "/audit": "Audit trail",
    "/operations": "Operations", "/coa-findings": "COA audit findings", "/cash-exceptions": "Cash exceptions",
    "/profile": "My profile",
}

# ------------------------------------------------------------------ clause → evidence rules
# (clause-number regex, clause-text regex or None, [screens], [document refs]).
# Screens are "route" (first tab), "route:tab text" or "x:dialog caption text". Rules with a text regex win;
# when none matches, the rules without one (the section defaults) apply.
R = [
    # 1 / 2.1 / 10.1 common functions
    (r"^(1|2\.1|10\.1)\.", r"Financial Reporting Standards|PFRS", ["/statements:Statements", "/accounts"], ["A-2 §Financial statements", "A-8"]),
    (r"^(1|2\.1|10\.1)\.", r"categori[sz]ation|dimension|organi[sz]ational structure", ["/organization", "/ledgers:Trial balance"], ["A-9", "A-2 §Ledgers"]),
    (r"^(1|2\.1|10\.1)\.", r"subsidiary|post all transactions|real[- ]time|integrat", ["/posting-rules", "/journals", "/ledgers:Subsidiary ledgers vs GL"], ["A-2 §Posting rules"]),
    (r"^(1|2\.1|10\.1)\.", r"[Bb]ranch", ["/ledgers:Branches and consolidation", "/organization"], ["A-2 §Branches and consolidation"]),
    (r"^(1|2\.1|10\.1)\.", r"trail|initiator|approver", ["x:Posted journal", "/audit"], ["A-1 §Document history (Show history)"]),
    (r"^(1|2\.1|10\.1)\.", r"transaction date|record date|posting date", ["x:New journal entry form", "x:Posted journal"], ["A-2 §Record a journal entry"]),
    (r"^(1|2\.1|10\.1)\.", r"inactive", ["/accounts", "x:Chart of accounts"], ["A-2 §Change an account"]),
    (r"^(1|2\.1|10\.1)\.", r"account name|vice versa", ["x:New journal entry form", "/accounts"], ["A-2 §Choosing accounts on other screens"]),
    (r"^(1|2\.1|10\.1)\.", r"required fields|data validation", ["/validation-rules", "/configuration"], ["A-9"]),
    (r"^(1|2\.1|10\.1)\.", r"ten years|10 years|records for", ["/operations:Retention and legal holds"], ["A-10", "A-12"]),
    (r"^(1|2\.1|10\.1)\.", r"foreign currency", ["/foreign-currency:Exchange rates", "/foreign-currency:Balances and revaluation"], ["A-2 §Foreign currency"]),
    (r"^(1|2\.1|10\.1)\.", r"cost allocation", ["/cost-allocation:Rules", "/cost-allocation:Allocation runs"], ["A-2 §Cost allocation"]),
    (r"^(1|2\.1|10\.1)\.", r"workflow|route", ["/tasks:Waiting for me", "/workflow"], ["A-1 §Approvals"]),
    (r"^(1|2\.1|10\.1)\.", r"[Bb]ooks of [Aa]ccounts|General Journal", ["/ledgers:General journal", "/ledgers:General ledger"], ["A-2 §Ledgers"]),
    (r"^(1|2\.1|10\.1)\.", r"signatory|checks", ["/checks:Checks", "/checks:Reports"], ["A-3 §Checks"]),
    (r"^(1|2\.1|10\.1)\.", r"[Rr]eport|register|[Rr]ecord", ["/checks:Reports", "/cash:Deposits and register", "/management-reports:Accomplishment report"], ["A-3 §Reports on this screen"]),
    (r"^(1|2\.1|10\.1)\.", r"fund transfer|Operating, Charity and Prize", ["/cash:Fund transfers", "/cash:Bank accounts"], ["A-3 §Request a fund transfer"]),
    (r"^(1|2\.1|10\.1)\.", r"[Bb]udget|[Cc]ashiering", ["/posting-rules", "/budget:Utilization", "/cash:Cashier"], ["A-2 §Posting rules"]),
    (r"^(1|2\.1|10\.1)\.", r"[Ss]ecur|access|role", ["/access:Users", "/audit"], ["A-9"]),
    (r"^(1|2\.1|10\.1)\.", r"[Aa]ttach|document", ["x:Posted journal", "/document-templates"], ["A-1 §Attachments"]),
    (r"^(1|2\.1|10\.1)\.", r"[Pp]rint|template|form", ["/document-templates", "x:Posted journal"], ["A-1 §Print a document"]),
    (r"^(1|2\.1|10\.1)\.", None, ["/", "/journals", "/audit"], ["A-1", "A-2"]),
    # 3 chart of accounts
    (r"^3\.", r"version|effective|historical", ["/accounts", "x:Chart of accounts"], ["A-2 §See an account's history"]),
    (r"^3\.", r"delet", ["/accounts", "/audit"], ["A-2 §Change an account"]),
    (r"^3\.", None, ["/accounts", "x:Chart of accounts"], ["A-2 §Chart of accounts"]),
    # 4 journal entry
    (r"^4\.", r"API|Excel|CSV|ingestion", ["/imports", "/access:System clients"], ["A-1 §Common functions", "A-19"]),
    (r"^4\.", r"revers", ["x:Posted journal", "/journals"], ["A-2 §Reverse a posted journal", "A-2 §Accruals that reverse themselves"]),
    (r"^4\.", r"copy", ["x:Posted journal", "x:New journal entry form"], ["A-2 §Copy a journal"]),
    (r"^4\.", r"print", ["x:Posted journal", "/document-templates"], ["A-2 §Print and look up history"]),
    (r"^4\.", r"numbers", ["/journals", "/numbering"], ["A-2 §Journal entries"]),
    (r"^4\.", None, ["x:New journal entry form", "/journals"], ["A-2 §Record a journal entry", "A-2 §Correct and submit a draft"]),
    # 5 closing
    (r"^5\.", None, ["/periods"], ["A-2 §Ledgers", "A-9"]),
    # 6 querying and reporting / 7 management tools
    (r"^6\.4", r"[Tt]rial", ["/ledgers:Trial balance", "/ledgers:Post-closing trial balance"], ["A-2 §Trial balance", "A-2 §Post-closing trial balance"]),
    (r"^6\.4", None, ["/statements:Statements", "/statements:Notes to the statements"], ["A-2 §Financial statements"]),
    (r"^6\.", r"ad[- ]hoc", ["/adhoc-reports"], ["A-7"]),
    (r"^6\.", r"reciprocal|head office and branch|consolidation", ["/ledgers:Branches and consolidation"], ["A-2 §Branches and consolidation"]),
    (r"^6\.", r"trial balance", ["/ledgers:Trial balance"], ["A-2 §Trial balance"]),
    (r"^6\.", r"comparative|multiple months|years", ["/statements:Statements", "/ledgers:Account trend"], ["A-2 §View a statement"]),
    (r"^6\.", None, ["/statements:Statements", "/ledgers:Trial balance", "/adhoc-reports"], ["A-2 §Financial statements", "A-7"]),
    (r"^7\.", r"import|export|EXCEL", ["/imports", "/adhoc-reports"], ["A-1 §Tables: paging, sorting and filters"]),
    (r"^7\.", r"quer|filter", ["/journals", "/adhoc-reports"], ["A-1 §Tables: paging, sorting and filters"]),
    (r"^7\.", r"trend|comparative|5 years", ["/ledgers:Account trend", "/ledgers:Variance", "/statements:Statements"], ["A-2 §Account trend", "A-2 §Variance"]),
    (r"^7\.", None, ["/ledgers:General ledger", "/ledgers:Trial balance", "/statements:Statements"], ["A-2 §General ledger"]),
    # 8 notifications and workflow, 9 data integration
    (r"^8\.", None, ["/notifications", "/alerts", "/tasks:Waiting for me"], ["A-1 §The notification bell and the Notifications page", "A-9"]),
    (r"^9\.", None, ["/imports", "/integrations:Outbox"], ["A-1 §Common functions", "A-19"]),
    # 10.2 collections and deposits
    (r"^10\.2", r"deposit", ["/cash:Deposits and register", "/cash:Bank accounts"], ["A-3 §Record a deposit"]),
    (r"^10\.2", r"summari[sz]e|record of collection", ["/cash:Deposits and register", "/checks:Reports"], ["A-3 §View the collections and deposits register"]),
    (r"^10\.2", None, ["/cash:Orders of payment", "/cash:Cashier"], ["A-3 §Issue an order of payment", "A-3 §Collect a payment and issue the official receipt"]),
    # 11 accounts payable
    (r"^11\.", r"[Tt]ax certificate|BIR|withh", ["/payables:BIR 2307", "x:Disbursement voucher form"], ["A-4 §Issue BIR Form 2307 and 2306 certificates", "A-18"]),
    (r"^11\.", r"LGU|Documentary", ["/payables:Vouchers", "/configuration"], ["A-4 §Accounts payable"]),
    (r"^11\.", r"remittance", ["/payables:BIR 2307", "/adhoc-reports"], ["A-4 §Reports on this screen"]),
    (r"^11\.", r"confidential", ["/access:Users", "/operations:Security events"], ["A-9", "A-13"]),
    (r"^11\.", r"barcode", ["/property:Scan", "/payables:Vouchers"], ["A-6"]),
    (r"^11\.", None, ["x:Disbursement voucher form", "/payables:Vouchers", "/numbering"], ["A-4 §Prepare a disbursement voucher"]),
    # 12 supplier master
    (r"^12\.", r"schedule|history|balance", ["/payables:Supplier ledger", "/payables:Aging"], ["A-4 §Reports on this screen"]),
    (r"^12\.", None, ["/suppliers", "x:Supplier master form"], ["A-4 §Suppliers"]),
    # 13 processing of payments / 14 AP to GL
    (r"^13\.", r"Request for Payment|Petty Cash Voucher|purchase order details", ["/payment-requests", "/petty-cash"], ["A-4 §Payment requests"]),
    (r"^13\.", r"three-way|match", ["/payables:Supplier invoices", "/payables:Match exceptions"], ["A-4 §Read the match result and correct it"]),
    (r"^13\.", r"penalt", ["/payables:Supplier invoices", "/configuration"], ["A-4 §Assess a late-delivery penalty"]),
    (r"^13\.", r"[Pp]repaid|[Aa]ccrued", ["/expense-schedules"], ["A-4 §Prepaid and accrued"]),
    (r"^13\.", r"[Aa]ge|[Aa]geing|[Aa]ging", ["/payables:Billing age", "/payables:Aging"], ["A-4 §Reports on this screen"]),
    (r"^13\.", r"[Ss]ubsidiary [Ll]edger", ["/payables:Supplier ledger"], ["A-4 §Reports on this screen"]),
    (r"^13\.", r"budget", ["x:Disbursement voucher form", "/budget:Utilization"], ["A-4 §Check the taxes and the budget, then submit"]),
    (r"^13\.", r"transmittal|print", ["/payables:Vouchers", "/document-templates"], ["A-4 §Print a voucher or a transmittal slip"]),
    (r"^13\.", r"[Pp]etty [Cc]ash", ["/petty-cash"], ["A-3 §Petty cash"]),
    (r"^13\.", r"[Aa]d [Hh]oc", ["/adhoc-reports"], ["A-7"]),
    (r"^13\.", None, ["/payables:Vouchers", "x:Disbursement voucher form"], ["A-4 §Accounts payable"]),
    (r"^14\.", r"confirmation letter", ["/supplier-confirmations", "/document-templates"], ["A-4 §Supplier confirmations"]),
    (r"^14\.", r"summary of General Ledger", ["/ap-ledger:Summary of GL postings", "/ledgers:General journal"], ["A-4 §Print the summary of GL postings"]),
    (r"^14\.", None, ["/ap-ledger:AP ledger by day", "/ap-ledger:Daily posting proof"], ["A-4 §AP ledger and GL postings", "A-4 §What happens on approval, return or rejection"]),
    # 15 check disbursement
    (r"^15\.", r"cash position|cash balance|cash requirement|consolidate", ["/checks:Cash position and booklets", "/checks:Reports"], ["A-3 §See the cash position and download the Positive Pay file"]),
    (r"^15\.", r"positive pay|banking integration", ["/checks:Cash position and booklets", "/integrations:Channels"], ["A-3 §See the cash position and download the Positive Pay file", "A-19"]),
    (r"^15\.", r"forecast", ["/management-reports:Cash-flow forecast"], ["A-7"]),
    (r"^15\.", r"stale|cancel|void", ["/checks:Checks", "/checks:Reports"], ["A-3 §Tag a check stale", "A-3 §Cancel a check"]),
    (r"^15\.", r"batch|multiple users|prepare", ["/checks:To prepare", "/checks:Checks"], ["A-3 §Prepare checks in a batch"]),
    (r"^15\.", None, ["/checks:Checks", "/checks:To prepare"], ["A-3 §Checks"]),
    # 16 billing statement, 17 petty cash, 18 bank reconciliation
    (r"^16\.", r"cash advance|Overdue", ["/employee-receivables:Overdue statements", "/billing:Statements of account"], ["A-5"]),
    (r"^16\.", r"[Rr]ecurring|template", ["/billing:Recurring bills", "/billing:Templates"], ["A-5"]),
    (r"^16\.", r"statement", ["/billing:Statements of account", "/billing:Bills"], ["A-5"]),
    (r"^16\.", None, ["/billing:Bills", "/billing:Late-payment penalties"], ["A-5"]),
    (r"^17\.", None, ["/petty-cash"], ["A-3 §Petty cash"]),
    (r"^18\.", None, ["/bank-reconciliation", "/imports"], ["A-3 §Bank reconciliation"]),
    # 19 revenue allocation, 20 journal entries
    (r"^19\.", r"[Mm]asterfile|[Aa]ccounts [Rr]eceivable", ["/receivables:Agents", "/receivables:AR balance"], ["A-5"]),
    (r"^19\.", r"forfeit", ["/revenue:Forfeitures"], ["A-5"]),
    (r"^19\.", r"ratio|percentage|version|games|changes", ["/revenue:Games and ratios", "/revenue:Recalculations"], ["A-5"]),
    (r"^19\.", None, ["/revenue:Allocation", "/revenue:Games and ratios"], ["A-5"]),
    (r"^20\.", r"advance sales", ["/revenue:Advance sales"], ["A-5"]),
    (r"^20\.", None, ["/revenue:Allocation", "/journals"], ["A-5", "A-2 §Journal entries"]),
    # 21 budget
    (r"^21\.", r"procurement plan|APP", ["/budget:APP vs actual"], ["A-7"]),
    (r"^21\.", r"[Rr]eport|[Ss]tatement|schedule", ["/budget:Reports", "/budget:Utilization"], ["A-7"]),
    (r"^21\.", r"amend|realign|override", ["/budget:Amendments", "/budget:Overrides"], ["A-7"]),
    (r"^21\.", None, ["/budget:Preparation", "/budget:Utilization"], ["A-7"]),
    # 22 property
    (r"^22\.", r"[Mm]obile|[Bb]arcode|QR|scan|tag", ["/property:Scan", "/property:Register"], ["A-6"]),
    (r"^22\.", r"[Dd]eprecia", ["/property:Depreciation"], ["A-6"]),
    (r"^22\.", r"[Dd]ispos|[Uu]nserviceable", ["/property:Disposals"], ["A-6"]),
    (r"^22\.", r"[Tt]ransfer|[Rr]eturn", ["/property:Transfers and returns"], ["A-6"]),
    (r"^22\.", r"PAR|ICS|[Aa]ccountab|issu", ["/property:PAR / ICS", "/my-accountability"], ["A-6"]),
    (r"^22\.", r"[Cc]ount|inventory of|RPCPPE", ["/property:Physical counts"], ["A-6"]),
    (r"^22\.", r"[Rr]epair|[Mm]aintenance", ["/property:Repairs"], ["A-6"]),
    (r"^22\.", r"[Ii]mpair", ["/property:Impairment"], ["A-6"]),
    (r"^22\.", r"[Ll]oss|[Ss]tolen|[Dd]amage", ["/property-losses"], ["A-6"]),
    (r"^22\.", r"[Rr]eport|[Ff]orm", ["/property:Reports", "/property:Forms"], ["A-6"]),
    (r"^22\.", None, ["/property:Register", "/property:Activity"], ["A-6"]),
    # 23 inventory
    (r"^23\.", r"[Rr]eceiv|IAR|[Ii]nspect", ["/inventory:Receiving (IAR)"], ["A-6"]),
    (r"^23\.", r"[Rr]equisition|RIS|[Ii]ssu", ["/inventory:Requisitions (RIS)"], ["A-6"]),
    (r"^23\.", r"[Cc]ount", ["/inventory:Physical counts"], ["A-6"]),
    (r"^23\.", r"[Vv]alu|FIFO|[Aa]verage|cost", ["/inventory:Valuation and reconciliation"], ["A-6"]),
    (r"^23\.", r"[Rr]eport|[Ss]tock card|[Ll]edger", ["/inventory:Reports"], ["A-6"]),
    (r"^23\.", r"[Tt]ransfer|[Aa]djust|[Rr]eturn", ["/inventory:Transfers, adjustments, returns"], ["A-6"]),
    (r"^23\.", None, ["/inventory:Items", "/inventory:Categories and warehouses"], ["A-6"]),
    # 24 procurement
    (r"^24\.", r"APP|PPMP|[Pp]rocurement [Pp]lan", ["/budget:APP vs actual", "/procurement:Reports"], ["A-6", "A-7"]),
    (r"^24\.", r"[Pp]urchase [Oo]rder|PO\b", ["/procurement:Purchase orders"], ["A-6"]),
    (r"^24\.", r"[Cc]anvass|[Aa]ward|[Qq]uotation", ["/procurement:Canvass and award"], ["A-6"]),
    (r"^24\.", r"[Rr]eport", ["/procurement:Reports"], ["A-6"]),
    (r"^24\.", None, ["/procurement:Purchase requests", "/procurement:Purchase orders"], ["A-6"]),
    # 25 accounts receivable
    (r"^25\.", r"[Uu]pload|master file", ["/imports", "/receivables:Agents"], ["A-5"]),
    (r"^25\.", r"[Rr]emittance|[Ss]hort|[Ee]xcess|float|Not-on-Us", ["/receivables:Remittances", "/receivables:Exceptions"], ["A-5"]),
    (r"^25\.", r"[Aa]g(e)?ing", ["/receivables:Aging"], ["A-5"]),
    (r"^25\.", r"[Ww]rite[- ]off|[Aa]llowance|[Ii]mpairment", ["/receivables:Write-offs", "/receivables:Allowance for impairment"], ["A-5"]),
    (r"^25\.", r"[Pp]enalt|[Ll]etter|[Dd]emand|[Cc]ollection", ["/receivables:Penalties and fees", "/receivables:Letters", "/receivables:Collection cases"], ["A-5"]),
    (r"^25\.", r"[Ee]mployee|[Cc]ash advance", ["/employee-receivables:Cash advances", "/employee-receivables:Schedule"], ["A-5"]),
    (r"^25\.", r"[Nn]on-trade|[Bb]ill", ["/billing:Bills", "/billing:Customers"], ["A-5"]),
    (r"^25\.", None, ["/receivables:AR balance", "/receivables:Agents"], ["A-5"]),
    # 26 e-billing and e-invoice
    (r"^26\.", r"[Tt]emplate", ["/billing:Templates"], ["A-5"]),
    (r"^26\.", r"[Rr]eal-time|transmi|XML|JSON|queue|retry|error|EIS", ["/billing:BIR EIS queue", "/integrations:Outbox"], ["A-5", "A-19"]),
    (r"^26\.", r"[Cc]ustomer", ["/billing:Customers"], ["A-5"]),
    (r"^26\.", r"[Pp]ayment", ["/billing:Payments"], ["A-5"]),
    (r"^26\.", r"[Ii]nvoice|[Rr]eceipt|[Aa]cknowledg", ["/billing:E-invoices / e-receipts"], ["A-5", "A-18"]),
    (r"^26\.", None, ["/billing:Bills", "/billing:E-invoices / e-receipts"], ["A-5", "A-18"]),
    # 27 technical requirements
    (r"^27\.", r"Entra|[Aa]uthenticat|[Ss]ingle [Ss]ign|MFA|[Pp]assword|[Ss]ession", ["/access:Users", "/profile"], ["A-13", "A-9"]),
    (r"^27\.", r"[Rr]ole|[Aa]ccess|[Pp]rivilege|[Ss]egregation", ["/access:Users", "/access:Pending approvals"], ["A-9", "A-13"]),
    (r"^27\.", r"[Aa]udit|[Ll]og", ["/audit", "/operations:Errors", "/operations:Security events"], ["A-10", "A-13"]),
    (r"^27\.", r"API|[Ii]ntegrat|interface|[Ww]ebhook", ["/integrations:Outbox", "/access:System clients"], ["A-19", "A-8"]),
    (r"^27\.", r"[Bb]ackup|[Rr]ecover|[Ff]ailover|[Rr]edundan|availab", ["/operations:Recovery checks"], ["A-12", "A-11"]),
    (r"^27\.", r"[Aa]rchiv|[Rr]etention|[Rr]etain", ["/operations:Retention and legal holds"], ["A-10", "A-12"]),
    (r"^27\.", r"[Ee]ncrypt|TLS|HTTPS|OWASP|[Ss]ecur|[Pp]rivacy|[Kk]ey", ["/operations:Security events"], ["A-13", "A-11"]),
    (r"^27\.", r"[Mm]anual|UML|[Dd]ocument", [], ["A-8", "A-17", "A-15", "A-16"]),
    (r"^27\.", r"[Bb]rowser|[Rr]esponsive|[Cc]lient|[Uu]ser interface", ["/", "/journals"], ["A-8", "A-1"]),
    (r"^27\.", r"[Dd]atabase|SQL", ["/operations:Transactions"], ["A-8", "A-11"]),
    (r"^27\.", None, [], ["A-8", "A-11"]),
    # 28-30 project, warranty and support
    (r"^(28|29|30)\.", None, [], ["A-14", "A-15", "A-16"]),
]
COMPILED = [(re.compile(p), re.compile(t) if t else None, s, d) for p, t, s, d in R]


def esc(s):
    return html.escape(s, quote=True)


def main():
    shots = json.loads((BUILD / "shots.json").read_text())
    # Annex B numbering: screens in menu order, the dialog shots right after their screen.
    screens = [s for s in shots if s["file"].startswith("s")]
    dialogs = [s for s in shots if s["file"].startswith("x")]
    ordered = []
    for i, s in enumerate(screens):
        ordered.append(s)
        if i + 1 == len(screens) or screens[i + 1]["route"] != s["route"]:  # last tab of this screen
            ordered.extend(x for x in dialogs if x["route"] == s["route"])
    for i, s in enumerate(ordered, 1):
        s["no"] = f"B-{i:03d}"
        screen = SCREEN.get(s["route"], s["route"])
        s["title"] = f"{screen} › {s['tab']}" if s["tab"] and s["file"].startswith("s") else (
            f"{screen}: {s['tab']}" if s["tab"] else screen)
        s["clauses"] = []

    def find(ref):
        if ref.startswith("x:"):
            return next((s for s in ordered if s["file"].startswith("x") and s["tab"].startswith(ref[2:])), None)
        route, _, tab = ref.partition(":")
        cands = [s for s in ordered if s["route"] == route and s["file"].startswith("s")]
        if tab:
            cands = [s for s in cands if (s["tab"] or "").startswith(tab)]
        return cands[0] if cands else None

    reg = inv.register()
    rows = [r for r in csv.DictReader(open(ROOT / "docs/phase0/B-tor-clause-index.csv", encoding="utf-8"))
            if not r["tor_ref"].startswith("N-")]
    children = collections.defaultdict(list)
    for r in rows:
        m = re.match(r"^(.*)\((\d+)\)$", r["tor_ref"])
        if m:
            children[m.group(1)].append(r)

    def evidence(ref, text):
        hits = [c for c in COMPILED if c[0].search(ref) and c[1] and c[1].search(text)][:1]  # most specific rule wins
        if not hits:
            hits = [c for c in COMPILED if c[0].search(ref) and not c[1]]
        screens, docs = [], []
        for _, _, s, d in hits:
            for x in s:
                shot = find(x)
                if shot and shot not in screens:
                    screens.append(shot)
            for x in d:
                if x not in docs:
                    docs.append(x)
        return screens[:3], docs[:2]

    HARDWARE = re.compile(r"^22\.(10|11|12)\.|^12\.12\.")
    BIDDER = {"Not software", "Outside the system", "Contract / bidding", "PCSO obligation"}

    def statement(ref, status):
        label = status[0]
        if HARDWARE.match(ref) or label in BIDDER:
            return "comply", ""  # commercial, hardware and service commitments: confirmed by the Bidder (2026-11-27)
        if label == "Waiting on PCSO":
            return "comply", "Provided as a configurable function; finalised to PCSO's prescribed format, rates or interface specification upon receipt during requirements validation."
        if label == "Built; part waits on PCSO":
            return "comply", "Built; the final parameters are confirmed with PCSO during requirements validation."
        if label == "Deployment / process":
            return "comply", "Supported by the system and configured at installation in PCSO's environment (see the cited guides)."
        return "comply", ""

    body, counts = [], collections.Counter()
    for r in rows:
        ref, kind, text = r["tor_ref"], r["clause_type"], r["clause_text"].strip()
        if kind == "REPORT":
            continue
        if kind == "HEADING":
            depth = ref.count(".")
            body.append(f'<tr class="h{min(depth, 2)}"><td>{esc(ref)}</td><td colspan="2">{esc(text.upper() if depth == 0 else text)}</td></tr>')
            continue
        items = children.get(ref, [])
        if kind == "REPORT_LIST" and items:
            intro = re.split(r"\s1\.\s", text, maxsplit=1)[0]
            statuses = [inv.clause_status(c, reg) for c in items]
            screens, docs, notes = [], [], []
            for c, st in zip(items, statuses):
                sc, dc = evidence(c["tor_ref"], c["clause_text"] + " " + intro)
                screens += [x for x in sc if x not in screens]
                docs += [x for x in dc if x not in docs]
                if st and st[0] != "Built":
                    notes.append(c["tor_ref"].split("(")[1].rstrip(")"))
            spec = esc(intro) + '<ol class="items">' + "".join(f"<li>{esc(c['clause_text'])}</li>" for c in items) + "</ol>"
            kind_, remark = "comply", ""
            if notes:
                remark = (f"Item(s) {', '.join(notes)}: provided as configurable reports, finalised to PCSO's prescribed "
                          "format upon receipt during requirements validation.")
            status_items = screens[:3], docs[:2]
        else:
            st = inv.clause_status(r, reg)
            if not st:
                continue
            kind_, remark = statement(ref, st)
            spec = esc(text)
            status_items = evidence(ref, text)
        counts[kind_] += 1
        sc, dc = status_items
        for s in sc:
            s["clauses"].append(ref)
        refs = [f'<span class="ref">Annex {s["no"]}</span>' for s in sc] + [
            f'<span class="ref doc">Annex {esc(d.split(" ", 1)[0])}{(" " + chr(167) + " " + esc(d.split(chr(167), 1)[1])) if chr(167) in d else ""}</span>' for d in dc]
        tick = '<span class="box on">✓</span>' if kind_ == "comply" else '<span class="box"></span>'
        compliance = (f'<div class="opt">{tick} Comply</div><div class="opt"><span class="box"></span> Not Comply</div>'
                      f'<div class="rd">Reference Document:</div><div class="refs">{" ".join(refs) or "—"}</div>')
        if remark:
            compliance += f'<div class="remark{" bidder" if kind_ == "bidder" else ""}">{esc(remark)}</div>'
        body.append(f'<tr class="req{" tbc" if kind_ == "bidder" else ""}"><td class="no">{esc(ref)}</td>'
                    f'<td class="spec">{spec}</td><td class="soc">{compliance}</td></tr>')

    import md2html
    annex_a = "".join(f"<tr><td>{n}</td><td>{esc(t)}</td></tr>" for n, t, _ in DOCS)
    annex_docs = []
    for n, t, p in DOCS:
        printed = md2html.convert((ROOT / p).read_text(encoding="utf-8"), heading_offset=1)
        annex_docs.append(f'<section class="annexdoc"><div class="annexhead"><b>Annex {n}</b> {esc(t)}</div>'
                          f'<div class="doc">{printed}</div></section>')
    annex_b = []
    for s in ordered:
        cl = sorted(set(s["clauses"]), key=lambda x: [int(p) if p.isdigit() else p for p in re.split(r"[.()]", x) if p])
        cited = ", ".join(cl) if cl else "general reference"
        annex_b.append(f'<figure><figcaption><b>Annex {s["no"]}</b> {esc(s["title"])}</figcaption>'
                       f'<img src="shots/{s["file"]}" alt="{esc(s["title"])}"><div class="cites">Cited for TOR items: {esc(cited)}</div></figure>')

    tpl = (ROOT / "docs/bid/tools/template.html").read_text()
    out = (tpl.replace("{{ROWS}}", "\n".join(body)).replace("{{ANNEX_A}}", annex_a).replace("{{ANNEX_A_DOCS}}", "\n".join(annex_docs)).replace("{{ANNEX_B}}", "\n".join(annex_b))
           .replace("{{N_COMPLY}}", str(counts["comply"])).replace("{{N_BIDDER}}", str(counts["bidder"]))
           .replace("{{N_TOTAL}}", str(sum(counts.values()))).replace("{{N_SHOTS}}", str(len(ordered))))
    (BUILD / "statement-of-compliance.html").write_text(out, encoding="utf-8")
    tbc = [r["tor_ref"] for r in rows if r["clause_type"] == "REQUIREMENT" and (lambda st: st and statement(r["tor_ref"], st)[0] == "bidder")(inv.clause_status(r, reg))]
    print(f"{sum(counts.values())} items: {counts['comply']} comply, {counts['bidder']} for the bidder ({', '.join(tbc)}); {len(ordered)} screenshots")


if __name__ == "__main__":
    main()
