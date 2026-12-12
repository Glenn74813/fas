"""Report catalogue and source-to-report lineage (MP 23-01, 23-15), read from the code.

Usage: python3 reports.py   (from docs/phase0/tools; rerun after any change to a report)

Writes docs/technical/reports.md (every report: purpose, permission, filters, fields, totals, source tables, other
modules used, screen and export) and docs/technical/lineage.md (each source table → the reports and screens that read
it). A report is a read-only GET operation of the API whose path names a report (see REPORT_PATH); its details come
from the controller method, the service method it calls (and that class's methods it calls in turn), the OpenAPI
description (frontend/src/api/openapi.json) and the screens (frontend/src). The script fails when a report has no
purpose or no permission, so a new report cannot go undocumented.
"""
import collections
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import inventory as inv  # noqa: E402  (shared paths, module names, routes)

OUT = inv.DOCS / "technical/reports.md"
LINEAGE = inv.DOCS / "technical/lineage.md"

# Paths that are reports. Everything else that is GET is a list, a record or a lookup.
REPORT_PATH = re.compile(
    r"/reports?/|/ledger$|/ledger/|/aging$|/register$|/forms/|/analysis/(?!adhoc)|/statements/\{code\}$|/bir-2307/\{|"
    r"/trial-balance|/general-journal|/cash-advances/(schedule|overdue-statements)|/utilization$|/summary$|/forecast|"
    r"/consolidated-trial-balance|/accomplishment$")
NOT_REPORTS = {
    "/api/v1/accounting/reports/subledger-types", "/api/v1/reports/statements", "/api/v1/ops/summary",
    "/api/v1/reports/adhoc/datasets", "/api/v1/reports/adhoc/saved", "/api/v1/reports/adhoc/saved/{id}/versions",
}
# Ad hoc reports are user-built from datasets; documented as one entry (POST, read only).
EXTRA = [("POST", "/api/v1/reports/adhoc/run")]
# Reports whose path does not say so.
EXTRA += [("GET", p) for p in (
    "/api/v1/accounting/inter-branch/reconciliation", "/api/v1/accounting/fx/balances", "/api/v1/ar/monitoring",
    "/api/v1/ar/remittances/exceptions", "/api/v1/bank-reconciliation/reconciliation", "/api/v1/checks/positive-pay.csv",
    "/api/v1/inventory/stock-card", "/api/v1/revenue/allocation", "/api/v1/revenue/forfeitures")]

# What each report is called on screen and in this catalogue. A report missing here fails the script.
TITLES = {
    "/api/v1/accounting/inter-branch/consolidated-trial-balance": "Consolidated trial balance (head office and branches)",
    "/api/v1/accounting/inter-branch/reconciliation": "Inter-branch reciprocal accounts reconciliation",
    "/api/v1/accounting/fx/balances": "Foreign-currency balances and revaluation",
    "/api/v1/accounting/reports/account-trend": "Account trend by period",
    "/api/v1/accounting/reports/general-journal": "General Journal",
    "/api/v1/accounting/reports/general-ledger": "General Ledger",
    "/api/v1/accounting/reports/post-closing-trial-balance": "Post-closing trial balance",
    "/api/v1/accounting/reports/subsidiary-ledger": "Subsidiary ledger summary",
    "/api/v1/accounting/reports/subsidiary-ledger/detail": "Subsidiary ledger of one party",
    "/api/v1/accounting/reports/trial-balance": "Trial balance",
    "/api/v1/accounting/reports/trial-balance.csv": "Trial balance (CSV file)",
    "/api/v1/accounting/reports/variance": "General ledger variance report",
    "/api/v1/reports/accomplishment": "Accomplishment Report",
    "/api/v1/reports/cash-forecast": "Cash-flow forecast",
    "/api/v1/reports/statements/{code}": "Financial statements",
    "/api/v1/reports/adhoc/run": "Ad hoc reports",
    "/api/v1/cash/register": "Collections and deposits register",
    "/api/v1/cash/reports/cash-disbursed": "Cash disbursed",
    "/api/v1/cash/reports/cash-disbursement-record": "Cash Disbursement Record",
    "/api/v1/ap/bir-2307/{supplierId}": "BIR Form 2307 certificate",
    "/api/v1/ap/reports/aging": "Aging of accounts payable",
    "/api/v1/ap/reports/billing-age": "Unpaid supplier billings by age",
    "/api/v1/ap/reports/match-exceptions": "Three-way match exceptions",
    "/api/v1/ap/reports/supplier-ledger": "Supplier subsidiary ledger",
    "/api/v1/ap/reports/withheld": "Taxes withheld by tax code",
    "/api/v1/checks/reports/by-fund": "Checks by fund",
    "/api/v1/checks/reports/cash-requirement": "Cash requirement for approved vouchers",
    "/api/v1/checks/reports/disbursed": "Checks disbursed",
    "/api/v1/checks/reports/disbursement-record": "Check Disbursement Record",
    "/api/v1/checks/reports/not-yet-available": "Checks awaiting signature",
    "/api/v1/checks/reports/preparation-times": "Check preparation times",
    "/api/v1/checks/reports/stale": "Stale checks monitor",
    "/api/v1/checks/positive-pay.csv": "Positive Pay file (CSV)",
    "/api/v1/budget/lines/{id}/ledger": "Budget line ledger",
    "/api/v1/budget/reports/multi-year": "Five-year budget view",
    "/api/v1/budget/reports/revenue": "Revenue budget against income",
    "/api/v1/budget/reports/utilization": "Budget utilization reports (monthly, cumulative, registry, monitoring)",
    "/api/v1/budget/utilization": "Budget availability by line",
    "/api/v1/property/forms/leases": "Report on Lease of Real Properties",
    "/api/v1/property/forms/ledger-card": "Semi-expendable Property Ledger Card (SPLC)",
    "/api/v1/property/forms/losses": "Report of Lost, Stolen, Damaged or Destroyed Property (RLSDDP/RLSDDSP)",
    "/api/v1/property/forms/returned": "Receipt of Returned Property (RRP/RRSP)",
    "/api/v1/property/forms/semi-expendable-issued": "Report on Semi-expendable Property Issued (RSPI)",
    "/api/v1/property/forms/unserviceable": "Inventory and Inspection Report of Unserviceable Property (IIRUP/IIRUSP)",
    "/api/v1/property/forms/waste-materials": "Waste Material Report (WMR)",
    "/api/v1/property/reports/employee/{id}": "Property accountability of an employee",
    "/api/v1/property/reports/inactive": "Inactive property",
    "/api/v1/property/reports/lapsing": "Lapsing schedule",
    "/api/v1/property/reports/repairs": "Property under repair",
    "/api/v1/property/reports/warranty": "Property under warranty",
    "/api/v1/inventory/analysis/aging": "Inventory aging",
    "/api/v1/inventory/analysis/reconciliation": "Inventory reconciliation",
    "/api/v1/inventory/analysis/valuation": "Inventory valuation",
    "/api/v1/inventory/summary": "Stock on hand",
    "/api/v1/inventory/stock-card": "Stock card",
    "/api/v1/procurement/requests/register": "Purchase request register",
    "/api/v1/ar/agents/{id}/ledger": "Agent's subsidiary ledger",
    "/api/v1/ar/aging": "Aging of receivables",
    "/api/v1/ar/monitoring": "Remittance monitoring",
    "/api/v1/ar/remittances/exceptions": "Remittance exceptions",
    "/api/v1/ar/cash-advances/overdue-statements": "Statements of overdue cash advances",
    "/api/v1/ar/cash-advances/schedule": "Schedule of unliquidated cash advances",
    "/api/v1/ar/employees/{id}/ledger": "Employee receivable ledger",
    "/api/v1/billing/customers/{id}/ledger": "Customer billing ledger",
    "/api/v1/billing/reports/aging": "Aging of unpaid bills",
    "/api/v1/bank-reconciliation/reconciliation": "Bank reconciliation statement",
    "/api/v1/revenue/allocation": "Revenue allocation report",
    "/api/v1/revenue/forfeitures": "Forfeited and claimable prizes",
}

# Where the code's comment describes a whole class of reports, the report's own purpose, from the same code.
PURPOSES = {
    "/api/v1/accounting/reports/trial-balance": "Debit and credit balance of every account for a period, optionally for one fund or organization unit; with sub-units included, an organization unit is a cost centre covering everything below it as the structure stood at the period end (MP-5.6-19).",
    "/api/v1/accounting/reports/trial-balance.csv": "The trial balance as a CSV file for spreadsheets, with values that could be read as formulas neutralized.",
    "/api/v1/budget/lines/{id}/ledger": "Every movement of one budget line: pre-commitments, commitments, obligations, disbursements and their reversals, with the source document of each (TOR 21.2).",
    "/api/v1/budget/reports/revenue": "The revenue budget of a month range against the income posted, per fund and the chosen grouping (TOR 21.2).",
    "/api/v1/budget/reports/utilization": "Utilization of a month range from the budget ledger: allotment, obligations, utilization, disbursements, year to date and balance. Grouped by fund, office, account or expense class, it gives the Monthly and Cumulative Budget Utilization, the Registry by PS / MOOE / CO and the Monitoring per item (TOR 21.2, 21.5, 21.6); expense classes come from the approved setting bud.expense-classes.",
    "/api/v1/property/forms/losses": "Report of Lost, Stolen, Damaged or Destroyed Property, and of Semi-expendable Property (GAM; TOR 22.9.1(6), (25)), at carrying amount (cost less accumulated depreciation and impairment).",
    "/api/v1/property/forms/returned": "Receipt of Returned Property and of Returned Semi-expendable Property (GAM; TOR 22.9.1(12), (22)) for a period.",
    "/api/v1/property/forms/semi-expendable-issued": "Report on Semi-expendable Property Issued: the inventory custodian slips issued in a period (GAM; TOR 22.9.1(23)).",
    "/api/v1/property/forms/unserviceable": "Inventory and Inspection Report of Unserviceable Property, and of Semi-expendable Property, with the disposal of each (GAM; TOR 22.9.1(8), (26)).",
    "/api/v1/property/forms/waste-materials": "Waste Material Report: what approved disposals let go, and the record of sale (GAM; TOR 22.9.1(5)).",
    "/api/v1/inventory/analysis/reconciliation": "Per item, the running stock balances against the stock records and the sum of movements; the stock value per fund and inventory account against the general ledger; totals per warehouse rolled up its hierarchy; and stock documents still awaiting approval (TOR 23.22(5), 23.25).",
    "/api/v1/inventory/analysis/valuation": "Quantity and value per item, warehouse and fund as of a date from the stock ledger, with subtotals per category and costing method; for today, also the cost layers still on hand with supplier, invoice, delivery receipt and expiry (TOR 23.18).",
    "/api/v1/accounting/inter-branch/reconciliation": "As of a date, the head office's due-from-branches account against each branch's due-to-head-office account, per branch and fund, with the difference left to reconcile (TOR 6.8, 6.9).",
    "/api/v1/cash/register": "The receipts issued and the deposits made in a period, with totals per fund (TOR 10.2.8, 10.2.9, 10.1.14(2)).",
    "/api/v1/inventory/stock-card": "The stock card (bin card) of one item as of a date: every receipt, issue, transfer and adjustment with its document, supplier, batch and expiry, and the quantity and cost balance after each (TOR 23.19, 23.22(2), 23.22(7)).",
    "/api/v1/accounting/fx/balances": "Foreign-currency balances as of a date per account, fund and subsidiary party: the foreign amount, its carrying amount in pesos, the closing rate approved for the date and the revalued amount, with the unrealized gain or loss per currency (MP-5.6-12).",
    "/api/v1/billing/customers/{id}/ledger": "One customer's bills, payments and e-documents with the balance (TOR 26.5.2).",
}

TABLE = re.compile(r"\b(?:FROM|JOIN|APPLY|INTO)\s+([a-z]+)\.\[?([a-z_][a-z_0-9]*)\]?", re.I)
SCHEMAS = {m[1] for m in inv.MODULES.values() if m[1]}


def java_classes():
    """Simple class name -> (module, file, source) for every main class (top-level and nested names)."""
    out = {}
    for module in inv.MODULES:
        for f in inv.java_files(module):
            src = inv.read(f)
            for m in re.finditer(r"(?:class|interface|record|enum)\s+(\w+)", src):
                out.setdefault(m.group(1), (module, f, src))
                out.setdefault((module, m.group(1)), (module, f, src))
    return out


def block(src, start):
    """The text from `start` to the brace that closes the first brace after it."""
    i = src.find("{", start)
    semi = src.find(";", start)
    if i < 0 or (0 <= semi < i):
        return ""  # abstract or interface method: no body
    depth = 0
    for j in range(i, len(src)):
        if src[j] == "{":
            depth += 1
        elif src[j] == "}":
            depth -= 1
            if depth == 0:
                return src[i:j + 1]
    return src[i:]


def javadoc_before(src, pos):
    head = src[:pos].rstrip()
    while head.endswith(")") or re.search(r"@\w+(\([^)]*\))?$", head):  # annotations between the Javadoc and the method
        m = re.search(r"@\w+(\([^()]*(\([^()]*\))*[^()]*\))?\s*$", head)
        if not m:
            break
        head = head[:m.start()].rstrip()
    if head.endswith("*/"):
        doc = head[head.rindex("/**") + 3:-2]
        doc = re.sub(r"^\s*\* ?", "", doc, flags=re.M)
        doc = re.sub(r"\{@(?:code|link) ([^}]*)\}", r"\1", doc)
        doc = re.sub(r"<[^>]+>", "", doc)
        return " ".join(doc.split("@")[0].split())
    return ""


def methods(src, name):
    """Start offsets of the declarations of method `name` in a class source."""
    return [m.start() for m in re.finditer(r"(?m)^\s+(?:public |protected |private |static |final |synchronized )*[\w<>\[\],.? ]+\s" + name + r"\s*\(", src)
            if not re.match(r"\s*(return|new|else|throw)\b", m.group(0))]


def constants(module, cls_src):
    """Static final String constants visible to the class: its own and every class's in the module (Class.NAME)."""
    out = {}
    for f in inv.java_files(module):
        src = inv.read(f)
        for cm in re.finditer(r"(?:class|interface|record)\s+(\w+)", src):
            pass
        for m in re.finditer(r"static final String (\w+) = \"([^\"]+)\"", src):
            cls = re.findall(r"(?:class|interface|record|enum)\s+(\w+)", src[:m.start()])
            out.setdefault(m.group(1), m.group(2))
            if cls:
                out[cls[-1] + "." + m.group(1)] = m.group(2)
    for m in re.finditer(r"static final String (\w+) = \"([^\"]+)\"", cls_src):
        out[m.group(1)] = m.group(2)
    return out


def entity_tables():
    """Repository simple name -> table of its entity (JPA), per module."""
    entity, repo = {}, {}
    for module in inv.MODULES:
        for f in inv.java_files(module):
            src = inv.read(f)
            for m in re.finditer(r'@Table\(name = "([a-z_0-9]+)", schema = "([a-z]+)"[^)]*\)[\s\S]{0,400}?class\s+(\w+)', src):
                entity[(module, m.group(3))] = f"{m.group(2)}.{m.group(1)}"
            for m in re.finditer(r"interface\s+(\w+)\s+extends\s+JpaRepository<(\w+)", src):
                repo[(module, m.group(1))] = (module, m.group(2))
    return {k: entity[v] for k, v in repo.items() if v in entity}


REPOS = {}
SPI_TABLES = {}


def spi_tables():
    """Shared extension point (e.g. MonthlyActivity) -> {module: tables its implementations read}."""
    out = collections.defaultdict(lambda: collections.defaultdict(list))
    for module in inv.MODULES:
        for f in inv.java_files(module):
            src = inv.read(f)
            for m in re.finditer(r"class\s+\w+[^{]*\bimplements\s+([\w, .]+)\{", src):
                for spi in [x.strip().split(".")[-1] for x in m.group(1).split(",")]:
                    for sch, t in TABLE.findall(block(src, m.start())):
                        if sch.lower() in SCHEMAS:
                            name = f"{sch.lower()}.{t.lower()}"
                            if name not in out[spi][module]:
                                out[spi][module].append(name)
    return out


def controller_gets(classes):
    """(method, path) -> (module, controller source, offset of the handler) for every controller handler."""
    out = {}
    for name, (module, f, src) in classes.items():
        if not isinstance(name, str):
            continue
        if "@RestController" not in src or name not in re.findall(r"@RestController[\s\S]{0,400}?class\s+(\w+)", src):
            continue
        cpos = src.index("class " + name)
        head = src[max(0, cpos - 400):cpos]
        prefix = re.findall(r'@RequestMapping\("([^"]+)"\)', head)
        prefix = prefix[-1] if prefix else ""
        body = block(src, cpos)
        boff = src.index(body, cpos)
        for m in re.finditer(r'@(Get|Post)Mapping\((?:value = |path = )?\{?"([^"]+)"', body):
            out[(m.group(1).upper(), prefix + m.group(2))] = (module, src, boff + m.start())
    return out


def analyse(module, src, at, classes):
    """Purpose, permissions, source tables and other modules of the handler at `at` and what it calls."""
    sig = re.search(r"public\s+[\w<>\[\],.? ]+\s+(\w+)\s*\(", src[at:])
    hstart = at + sig.start()
    handler = block(src, hstart)
    purpose = javadoc_before(src, at)
    fields = dict((m.group(2), m.group(1)) for m in re.finditer(r"private final ([\w.<>]+) (\w+);", src))
    seen, tables, perms, apis = set(), collections.OrderedDict(), [], []

    def visit(cls_name, cls_src, body, depth):
        consts = constants(classes.get(cls_name, (module,))[0], cls_src)
        for p in re.findall(r"access\.require(?:Any)?\(([\w.]+(?:,\s*[\w.]+)*)", body):
            for c in [x.strip() for x in p.split(",")]:
                c = c.replace("AccessGuard.Scope.ANY", "")
                if c and c in consts:
                    perms.append(consts[c])
                elif c.startswith('"'):
                    perms.append(c.strip('"'))
        for p in re.findall(r'access\.require(?:Any)?\("([^"]+)"', body):
            perms.append(p)
        for s, t in TABLE.findall(body):
            if s.lower() in SCHEMAS:
                tables.setdefault(f"{s.lower()}.{t.lower()}", None)
        cfields = dict((m.group(2), m.group(1)) for m in re.finditer(r"private final ([\w.<>]+) (\w+);", cls_src))
        for fld, typ in cfields.items():
            spi = re.fullmatch(r"List<(\w+)>", typ)
            if spi and spi.group(1) in SPI_TABLES and re.search(r"\b" + fld + r"\b", body):
                for other, ts in SPI_TABLES[spi.group(1)].items():
                    for t in ts:
                        tables.setdefault(t, None)
                    if other != module:
                        apis.append(other)
            mod = classes.get(cls_name, (module,))[0]
            if (mod, typ) in REPOS and re.search(r"\b" + fld + r"\.\w+\(", body):
                tables.setdefault(REPOS[(mod, typ)], None)
        imports = dict((m.group(2), m.group(1)) for m in re.finditer(r"import ph\.gov\.pcso\.fas\.(\w+)\.(?:[\w.]+\.)?(\w+);", cls_src))
        for fld, typ in cfields.items():
            if re.search(r"\b" + fld + r"\.\w+\(", body):
                other = imports.get(typ.split(".")[0])
                if other and other not in (module, "shared", "identity") and other in inv.MODULES:
                    apis.append(other)
        if depth > 2:
            return
        # same-class calls and calls on the class's collaborators in the same module
        for m in re.finditer(r"(?<![.\w])(\w+)\(", body):
            name = m.group(1)
            if (cls_name, name) in seen:
                continue
            for p in methods(cls_src, name):
                seen.add((cls_name, name))
                visit(cls_name, cls_src, block(cls_src, p), depth + 1)
        for m in re.finditer(r"\b(\w+)\.(\w+)\(", body):
            fld, name = m.groups()
            typ = cfields.get(fld)
            if not typ or (module, typ) not in classes or (typ, name) in seen:
                continue
            seen.add((typ, name))
            tsrc = classes[(module, typ)][2]
            for p in methods(tsrc, name):
                if not purpose_box[0] and depth == 0:
                    purpose_box[0] = javadoc_before(tsrc, p)
                visit(typ, tsrc, block(tsrc, p), depth + 1)

    purpose_box = [purpose]
    cname = re.findall(r"(?:class)\s+(\w+)", src[:at])[-1]
    visit(cname, src, handler, 0)
    if not purpose_box[0]:
        purpose_box[0] = type_doc(module, src[at:at + 400], classes)
    return purpose_box[0], list(dict.fromkeys(perms)), list(tables), list(dict.fromkeys(apis))


def type_doc(module, signature, classes):
    """The Javadoc of the handler's result type (e.g. VarianceReport.Report), else of the class that declares it."""
    m = re.search(r"public\s+(?:List<|ResponseEntity<)?([\w.]+)", signature)
    if not m:
        return ""
    parts = m.group(1).split(".")
    owner = classes.get((module, parts[0])) or classes.get(parts[0])
    if not owner:
        return ""
    src = owner[2]
    for name in reversed(parts):
        d = re.search(r"(?:record|class|interface)\s+" + name + r"\b", src)
        if d:
            doc = javadoc_before(src, d.start())
            if doc:
                return doc
    return ""


def record_components(src, name):
    """(component name, type) of `record name(...)` in a source, or None."""
    m = re.search(r"record\s+" + name + r"\s*\(", src)
    if not m:
        return None
    i, depth = m.end(), 1
    j = i
    while j < len(src) and depth:
        depth += {"(": 1, ")": -1}.get(src[j], 0)
        j += 1
    body = re.sub(r"@\w+(\([^)]*\))?\s*", "", src[i:j - 1])
    parts, cur, d = [], "", 0
    for ch in body:
        d += {"<": 1, ">": -1}.get(ch, 0)
        if ch == "," and d == 0:
            parts.append(cur)
            cur = ""
        else:
            cur += ch
    parts.append(cur)
    out = []
    for p_ in parts:
        p_ = " ".join(p_.split())
        if p_:
            typ, _, nm = p_.rpartition(" ")
            out.append((nm, typ))
    return out


def java_fields(module, signature, classes):
    """Fields of the handler's result record, nested records of the same source one level down."""
    m = re.search(r"public\s+(?:List<|ResponseEntity<)?([\w.]+)", signature)
    if not m:
        return None
    parts = m.group(1).split(".")
    owner = classes.get((module, parts[0])) or classes.get(parts[0])
    if not owner:
        return None
    src = owner[2]
    comps = record_components(src, parts[-1])
    if comps is None:
        return None
    out = []
    for nm, typ in comps:
        inner = re.sub(r"^(?:List|Collection|Set)<(.+)>$", r"\1", typ).split(".")[-1]
        sub = record_components(src, inner) if inner[:1].isupper() and inner not in ("String", "BigDecimal", "LocalDate", "UUID", "Instant") else None
        out.append(f"{nm} ({', '.join(n for n, _ in sub)})" if sub else nm)
    return out


def schema_fields(spec, schema, depth=0):
    """Field names of a response schema; nested row types one level down as `rows(a, b)`."""
    comps = spec["components"]["schemas"]
    if "$ref" in schema:
        schema = comps[schema["$ref"].split("/")[-1]]
    if schema.get("type") == "array":
        return schema_fields(spec, schema.get("items", {}), depth)
    out = []
    for k, v in (schema.get("properties") or {}).items():
        inner = v.get("items", v) if v.get("type") == "array" else v
        if depth == 0 and "$ref" in inner:
            sub = schema_fields(spec, inner, depth + 1)
            out.append(f"{k} ({', '.join(sub)})" if sub else k)
        else:
            out.append(k)
    return out


def screens_for(path):
    """Menu labels of the pages that call the report."""
    pattern = re.escape(path).replace(r"\{", "{").replace(r"\}", "}")
    pattern = re.sub(r"\{\w+\}", r"\\$\\{[^}]+\\}", pattern)
    nav = {m.group(1): m.group(2) for m in re.finditer(r"path: '/([^']*)', label: '([^']+)'", inv.read(inv.WEB / "app/nav.ts"))}
    app = inv.read(inv.WEB / "App.tsx")
    comp = {m.group(2): m.group(1) for m in re.finditer(r'<Route path="([^"]+)" element=\{<(\w+)', app)}
    pages = {}
    for f in (inv.WEB / "pages").glob("*.tsx"):
        src = inv.read(f)
        pages[f.stem] = (src, [m.group(1) for m in re.finditer(r"export (?:function|const) (\w+)", src)])
    importers = collections.defaultdict(set)
    for stem, (src, _) in pages.items():
        for imp in re.findall(r"from '\./(\w+)'", src):
            importers[imp].add(stem)
    found = []
    for stem, (src, exported) in pages.items():
        if not re.search(r"['`]" + pattern + r"(?:[`'?]|\$\{)", src):
            continue
        todo, seen = [stem], set()
        while todo:
            s = todo.pop()
            if s in seen:
                continue
            seen.add(s)
            routes = [comp[e] for e in pages.get(s, ("", []))[1] if e in comp]
            if routes:
                found += [nav.get(r, r) for r in routes]
            else:
                todo += list(importers[s])
    return sorted(set(found))


def main():
    spec = json.loads(inv.read(inv.WEB / "api/openapi.json"))
    classes = java_classes()
    REPOS.update(entity_tables())
    SPI_TABLES.update(spi_tables())
    handlers = controller_gets(classes)
    reports = [("GET", p) for p, ops in spec["paths"].items() if "get" in ops and REPORT_PATH.search(p) and p not in NOT_REPORTS]
    reports += EXTRA
    rows, problems = [], []
    for method, path in sorted(reports):
        key = (method, path[len(""):])
        h = handlers.get(key)
        if not h:
            problems.append(f"{method} {path}: controller handler not found")
            continue
        module, src, at = h
        purpose, perms, tables, apis = analyse(module, src, at, classes)
        op = spec["paths"][path][method.lower()]
        params = [(p["name"], p.get("required", False)) for p in op.get("parameters", []) if p.get("in") == "query"]
        resp = (op.get("responses", {}).get("200", {}).get("content") or {})
        media = list(resp.keys())
        schema = next(iter(resp.values()), {}).get("schema", {})
        fields = java_fields(module, src[at:at + 400], classes)
        mapped = re.search(r"public\s+Map<(\w+),\s*(\w+)>", src[at:at + 400])
        if mapped:
            fields = [f"one {mapped.group(2)} per {mapped.group(1)} key"]
        if path.endswith(".csv"):
            base = path[:-4]
            fields = [f"the columns of [{TITLES.get(base, base)}](#{anchor(TITLES.get(base, base))}), as a CSV file"] if base in spec["paths"] \
                else ["one row per record, the columns named in the purpose"]
        if fields is None:
            fields = schema_fields(spec, schema) if schema else []
        csv = path.endswith(".csv") or any("csv" in m for m in media) or f"{path}.csv" in spec["paths"]
        totals = [f.split(" ")[0] for f in fields
                  if re.search(r"^(total|sum|grand|net|opening|closing|balance)|(Total|Balance|Totals)$", f.split(" ")[0])]
        purpose = PURPOSES.get(path, purpose)
        if path not in TITLES:
            problems.append(f"{method} {path}: no title in TITLES")
        if not purpose:
            problems.append(f"{method} {path}: no Javadoc on the controller or service method")
        if not perms:
            problems.append(f"{method} {path}: no permission check found")
        rows.append(dict(method=method, path=path, module=module, purpose=purpose, perms=perms, tables=tables, apis=apis,
                         params=params, fields=fields, totals=totals, csv=csv, screens=screens_for(path)))
    write(rows)
    print(f"{len(rows)} reports documented; {len(problems)} problems")
    for p in problems:
        print("  " + p)
    return 1 if problems else 0


def name_of(path):
    if path in TITLES:
        return TITLES[path]
    tail = [s for s in path.split("/")[3:] if not s.startswith("{") and s not in ("reports", "report")]
    return " ".join(tail).replace("-", " ").replace(".csv", " (CSV)").strip().capitalize()


def write(rows):
    by_mod = collections.defaultdict(list)
    for r in rows:
        by_mod[r["module"]].append(r)
    w = ["# Report catalogue (MP 23-01)", "",
         "Generated by `docs/phase0/tools/reports.py` from the code; do not edit. Every report the system produces, with",
         "what it is for, who may run it, its filters, the fields it returns, the tables it reads and where it appears.",
         "All reports read posted or recorded data only and change nothing; amounts are in pesos unless the report says",
         "otherwise. Every screen that shows a report can print it, and tables on screen can be copied to a spreadsheet;",
         "the CSV column says where the API also gives a file. The PCSO-format layouts (COA forms, BIR 2307 and the",
         "statements) are described in [settings](settings.md) and the document templates.",
         "",
         "## Printed forms as PDF (increment 133)",
         "",
         "Every document the template engine prints (checks, DVs, JEVs, ORs, COA forms, books and reports such as the stale",
         "checks list) can also be downloaded as a PDF made on the server: `POST /api/v1/documents/print?format=pdf` (or the same",
         "call with `Accept: application/pdf`), **Download PDF** in every print dialog. The filled template is parsed as HTML5",
         "(jsoup), laid out with its own CSS by openhtmltopdf 1.1.117 and written with Apache PDFBox 3",
         "(`documents/internal/PdfRenderer`). The page size and margins come from the template's `@page` rule (A4 portrait,",
         "15 mm margins when it has none); a check keeps its print offset. DejaVu Sans, Serif and Sans Mono",
         "(`backend/src/main/resources/fonts`, Bitstream Vera licence) are embedded as subsets and stand in for Arial,",
         "Helvetica, Calibri, Times and Courier, so the peso sign prints. Inline SVG (the BIR 2306/2307 forms) is drawn by Batik.",
         "Only `data:` pictures are read; network, `file:` and `jar:` addresses, scripts, frames and links are refused.",
         "Each PDF is a logged copy in `doc.print_log` like the browser print (ORIGINAL, then REPRINT — COPY n, printed on",
         "the page and in the file name) and is audited the same way; the copy is logged only when its PDF was made.",
         "", f"{len(rows)} reports in {len(by_mod)} modules. See also the [lineage](lineage.md) from tables to reports.", ""]
    w += ["| Module | Reports |", "|---|---|"]
    order = list(inv.MODULES)
    mods = sorted(by_mod, key=order.index)
    for m in mods:
        w.append(f"| [{inv.MODULES[m][0]}](#{anchor(inv.MODULES[m][0])}) | {len(by_mod[m])} |")
    for m in mods:
        w += ["", f"## {inv.MODULES[m][0]}", ""]
        for r in by_mod[m]:
            w += [f"### {name_of(r['path'])}", "", f"`{r['method']} {r['path']}`", "",
                  f"**Purpose:** {r['purpose'] or '—'}", "",
                  "| | |", "|---|---|",
                  f"| Permission | {', '.join('`' + p + '`' for p in r['perms']) or '—'} |",
                  f"| Filters | {', '.join(('`' + n + '`' + (' (required)' if req else '')) for n, req in r['params']) or 'none'} |",
                  f"| Fields | {inv.cell(', '.join(r['fields'])) or '—'} |",
                  f"| Totals | {', '.join(r['totals']) or 'per row'} |",
                  f"| Reads | {', '.join('[`' + t + '`](data-dictionary/' + t.split('.')[0] + '.md)' for t in r['tables']) or 'through the modules below'} |",
                  f"| Uses | {', '.join(inv.MODULES[a][0] for a in r['apis']) or '—'} |",
                  f"| Screen | {', '.join(r['screens']) or 'API only'} |",
                  f"| CSV | {'yes' if r['csv'] else 'no'} |", ""]
    OUT.write_text("\n".join(w) + "\n", encoding="utf-8")

    lin = collections.defaultdict(list)
    for r in rows:
        for t in r["tables"]:
            lin[t].append(r)
    w = ["# Source-to-report lineage (MP 23-15)", "",
         "Generated by `docs/phase0/tools/reports.py` from the code; do not edit. For each table, the reports that read it",
         "and the screens that show them. Data reaches a table only through its own module's documents and postings (the",
         "[sequence diagrams](uml/sequences.md) show how), and the general ledger only through the posting API, so a figure",
         "in a report can be traced back: report → table → the document that wrote the row (each row keeps its source",
         "document reference and audit trail). Reports built on another module's API are listed under that module's tables",
         "only where the API reads them directly.", ""]
    for t in sorted(lin):
        w += [f"## `{t}`", "", "| Report | API | Screen |", "|---|---|---|"]
        for r in lin[t]:
            w.append(f"| {name_of(r['path'])} | `{r['path']}` | {', '.join(r['screens']) or 'API only'} |")
        w.append("")
    LINEAGE.write_text("\n".join(w) + "\n", encoding="utf-8")


def anchor(title):
    return re.sub(r"[^a-z0-9 -]", "", title.lower()).replace(" ", "-")


if __name__ == "__main__":
    sys.exit(main())
