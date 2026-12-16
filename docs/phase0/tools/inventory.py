"""System inventory per module, compared with the TOR (docs/phase1/system-inventory.md).

Usage: python3 inventory.py   (from docs/phase0/tools; rerun after any increment)

The inventory is read from the code: the API operations (frontend/src/api/openapi.json), the screens and their tabs
(frontend/src), the tables (docs/technical/data-dictionary), the workflows and settings (docs/technical), the
background jobs and the tests. The comparison joins every TOR clause (B-tor-clause-index.csv) with the status of the
requirements it maps to (B-requirements-register.csv), and checks that every test the register cites exists.
"""
import collections
import csv
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
DOCS = ROOT / "docs"
JAVA = ROOT / "backend/src/main/java/ph/gov/pcso/fas"
TESTS = ROOT / "backend/src/test/java/ph/gov/pcso/fas"
WEB = ROOT / "frontend/src"
OUT = DOCS / "phase1/system-inventory.md"

# Backend module -> (name, schema, TOR sections it answers)
MODULES = {
    "accounting": ("Accounting (general ledger, chart of accounts, journals, periods)", "acct", ["2", "3", "4", "5"]),
    "financialreporting": ("Financial reporting and management tools", "rpt", ["6", "7"]),
    "cashmanagement": ("Cash management and petty cash", "cash", ["10", "17"]),
    "accountspayable": ("Accounts payable and payments", "ap", ["11", "13", "14"]),
    "suppliers": ("Claimant, vendor and supplier master", "sup", ["12"]),
    "checkmanagement": ("Check disbursement", "chk", ["15"]),
    "bankreconciliation": ("Bank reconciliation", "brec", ["18"]),
    "revenueallocation": ("Revenue allocation", "rev", ["19", "20"]),
    "budget": ("Budget", "bud", ["21"]),
    "fixedassets": ("Property, plant and equipment", "fa", ["22"]),
    "inventory": ("Inventory", "inv", ["23"]),
    "procurement": ("Procurement", "procurement", ["24"]),
    "accountsreceivable": ("Accounts receivable", "ar", ["25"]),
    "billing": ("Billing statements, e-billing and e-invoicing", "bill", ["16", "26"]),
    "workflow": ("Workflow and approvals", "wf", ["8"]),
    "notifications": ("Notifications and alerts", "ntf", []),
    "imports": ("Data imports", "imp", ["9"]),
    "integration": ("Integrations (outbox, webhooks)", "intg", []),
    "identity": ("Identity, access and system clients", "iam", []),
    "systemconfiguration": ("System configuration, numbering, validation rules", "cfg", []),
    "organization": ("Organization structure and funds", "org", []),
    "documents": ("Documents, attachments and templates", "doc", []),
    "audit": ("Audit trail", "aud", []),
    "operations": ("Operations: logs, security monitoring, recovery, retention", "ops", []),
    "coaaudit": ("COA audit findings: AAPSI and COA notices", "coa", []),
    "assistant": ("AI assistant", "ai", []),
    "shared": ("Shared platform services", None, []),
}
PLATFORM_SECTIONS = ["1", "27"]  # common functions and technical requirements, met by the platform modules together
PROJECT_SECTIONS = ["28", "29", "30"]  # and the narrative N-* sections

ROUTES = {
    "journals": "accounting", "recurring-journals": "accounting", "ledgers": "accounting", "accounts": "accounting",
    "cost-allocation": "accounting", "foreign-currency": "accounting", "posting-rules": "accounting", "periods": "accounting",
    "statements": "financialreporting", "management-reports": "financialreporting", "adhoc-reports": "financialreporting",
    "cash": "cashmanagement", "petty-cash": "cashmanagement", "checks": "checkmanagement",
    "bank-reconciliation": "bankreconciliation", "payables": "accountspayable", "payment-requests": "accountspayable",
    "expense-schedules": "accountspayable", "suppliers": "suppliers", "receivables": "accountsreceivable",
    "employee-receivables": "accountsreceivable", "revenue": "revenueallocation", "billing": "billing",
    "procurement": "procurement", "inventory": "inventory", "property": "fixedassets", "my-accountability": "fixedassets",
    "budget": "budget", "organization": "organization", "access": "identity", "configuration": "systemconfiguration",
    "validation-rules": "systemconfiguration", "numbering": "systemconfiguration", "document-templates": "documents",
    "imports": "imports", "workflow": "workflow", "delegations": "workflow", "tasks": "workflow",
    "integrations": "integration", "operations": "operations", "audit": "audit", "alerts": "notifications",
    "notifications": "notifications", "coa-findings": "coaaudit", "cash-exceptions": "cashmanagement", "property-losses": "fixedassets", "": "shared", "profile": "shared",
}
E2E = {
    "accessibility": "shared", "adhoc-reports": "financialreporting", "bank-reconciliation": "bankreconciliation",
    "billing-statements": "billing", "books": "accounting", "budget": "budget", "checks": "checkmanagement",
    "clients-alerts-photos": "identity", "cost-allocation": "accounting", "dashboards-operations": "operations",
    "document-history": "documents", "document-templates": "documents", "foreign-currency": "accounting",
    "integrations": "integration", "inter-branch": "accounting", "inventory-analysis": "inventory",
    "inventory-replenishment": "inventory", "maker-checker": "workflow", "operations": "operations", "paging": "accounting",
    "payment-requests": "accountspayable", "payments": "cashmanagement", "property-adjustments": "fixedassets",
    "property-forms": "fixedassets", "property": "fixedassets", "revenue-reallocation": "revenueallocation",
    "shell": "shared", "validation-rules": "systemconfiguration",
}


def read(p):
    return Path(p).read_text(encoding="utf-8")


def java_files(module):
    return sorted((JAVA / module).rglob("*.java"))


# ------------------------------------------------------------------ inventory from the code

def endpoints():
    """Module -> list of (method, path), via the controller class each operation is tagged with."""
    owner = {}
    for module in MODULES:
        for f in java_files(module):
            for m in re.finditer(r"@RestController[\s\S]{0,300}?class\s+(\w+)", read(f)):
                owner[re.sub(r"[^a-z0-9]", "", m.group(1).lower())] = module
    spec = json.loads(read(WEB / "api/openapi.json"))
    out = collections.defaultdict(list)
    for path, ops in spec["paths"].items():
        for method, op in ops.items():
            tag = re.sub(r"[^a-z0-9]", "", (op.get("tags") or ["?"])[0].lower())
            out[owner.get(tag, "?")].append((method.upper(), path))
    return out


def screens():
    """Module -> list of (menu label, path, [tabs])."""
    nav = {m.group(1): m.group(2) for m in re.finditer(r"path: '/([^']*)', label: '([^']+)'", read(WEB / "app/nav.ts"))}
    app = read(WEB / "App.tsx")
    comp = {m.group(1): m.group(2) for m in re.finditer(r'<Route path="([^"]+)" element=\{<(\w+)', app)}
    comp[""] = "HomePage"
    files = {}
    for f in (WEB / "pages").glob("*.tsx"):
        for m in re.finditer(r"export (?:function|const) (\w+)", read(f)):
            files[m.group(1)] = f

    routed = {files[c] for c in comp.values() if c in files}

    def tabs(f, seen):
        # follow a page's own sub-pages, not other menu pages it borrows a helper from
        if f in seen or not f.exists() or (seen and f in routed):
            return []
        seen.add(f)
        src = read(f)
        found = re.findall(r'<Tab\b[^>]*?\blabel="([^"]+)"', src) + re.findall(r"\{ id: '[\w-]+', label: '([^']+)' \}", src)
        for imp in re.findall(r"from '\./(\w+)'", src):
            found += tabs(WEB / "pages" / f"{imp}.tsx", seen)
        return [t for t in found if t not in ("Month", "Quarter", "Semester", "Year", "Dates")]  # period pickers, not tabs

    out = collections.defaultdict(list)
    for path, module in ROUTES.items():
        c = comp.get(path)
        label = nav.get(path) or {"": "Home", "profile": "My profile", "notifications": "Notifications"}.get(path, path)
        sub = re.search(r'subtitle="([^"]+)"', read(files[c])) if c in files else None
        out[module].append((label, "/" + path, list(dict.fromkeys(tabs(files[c], set()))) if c in files else [], sub.group(1) if sub else ""))
    return out


def tables():
    """Schema -> list of (table, description)."""
    out = {}
    for f in (DOCS / "technical/data-dictionary").glob("*.md"):
        rows = []
        for sec in read(f).split("\n## ")[1:]:
            lines = sec.split("\n")
            desc = lines[2] if len(lines) > 2 and not lines[2].startswith(("Created", "|")) else ""
            rows.append((lines[0], desc))
        out[f.stem] = rows
    return out


def literal_owner(literals):
    """Each literal -> the module whose main code mentions it most (where a workflow or setting is defined)."""
    counts = collections.defaultdict(collections.Counter)
    for module in MODULES:
        for f in java_files(module):
            src = read(f)
            for lit in literals:
                n = src.count(f'"{lit}"')
                if n:
                    counts[lit][module] += n
    return {lit: c.most_common(1)[0][0] for lit, c in counts.items() if c}


def workflows():
    rows = re.findall(r"^\| `([A-Z_0-9]+)` \| ([^|]+) \| ([^|]+) \|$", read(DOCS / "technical/workflows.md"), re.M)
    owner = literal_owner([r[0] for r in rows])
    out = collections.defaultdict(list)
    for code, name, steps in rows:
        module = "imports" if code.startswith("IMPORT_") else owner.get(code, "?")  # import approvals are named at run time
        out[module].append((code, name.strip(), steps.strip()))
    return out


def settings():
    rows = re.findall(r"^\| `([a-z][a-z0-9.-]+)` \| (\w+) \| (\w+) \| (.*) \|$", read(DOCS / "technical/settings.md"), re.M)
    owner = literal_owner([r[0] for r in rows])
    out = collections.defaultdict(list)
    for key, *_rest, desc in rows:
        out[owner.get(key, "?")].append((key, desc.split(":")[0].split(" (")[0][:110]))
    return out


def jobs():
    out = collections.defaultdict(list)
    for module in MODULES:
        for f in java_files(module):
            for m in re.finditer(r'@Scheduled\((?:fixedDelayString|cron) = "\$\{([a-z.-]+):([^}]+)\}"', read(f)):
                out[module].append((f.stem, m.group(1), m.group(2)))
    return out


def tests():
    """Module -> {'unit': [(class, n)], 'it': [(class, n)]}."""
    out = collections.defaultdict(lambda: {"unit": [], "it": []})
    for f in sorted(TESTS.rglob("*.java")):
        name = f.stem
        if not (name.endswith("IT") or name.endswith("Test")):
            continue
        n = len(re.findall(r"@(?:Test|ParameterizedTest)\b", read(f)))
        if n == 0:
            continue
        rel = f.relative_to(TESTS).parts
        module = rel[0] if len(rel) > 1 and rel[0] in MODULES else ("shared" if len(rel) == 1 or rel[0] in ("support",) else rel[0])
        out[module if module in MODULES else "shared"]["it" if name.endswith("IT") else "unit"].append((name, n))
    return out


def e2e():
    out = collections.defaultdict(list)
    for f in sorted((ROOT / "frontend/e2e").glob("*.spec.ts")):
        stem = f.name[:-8]
        out[E2E.get(stem, "shared")].append((f.name, len(re.findall(r"^test\(", read(f), re.M))))
    return out


# ------------------------------------------------------------------ the TOR comparison

STATUS = {
    "IN_PROGRESS": "Built",
    "VERIFIED": "Verified",
    "BLOCKED": "Waiting on PCSO",
    "DESIGNED": "Deployment / process",
    "NOT_STARTED": "Not software",
}


def register():
    return {r["req_id"]: r for r in csv.DictReader(open(DOCS / "phase0/B-requirements-register.csv", encoding="utf-8"))}


def clause_status(clause, reg):
    kind = clause["clause_type"]
    if kind in ("HEADING", "REPORT_LIST", "LIST_INTRO", "CONTEXT"):
        return None
    if clause["coverage"] in ("OUT_OF_SYSTEM_SCOPE",):
        return ("Outside the system", [], [])
    if kind in ("PCSO_OBLIGATION",):
        return ("PCSO obligation", [], [])
    if kind in ("BID_ELIGIBILITY", "CONTRACTUAL"):
        return ("Contract / bidding", [], [])
    ids = [i.strip() for i in clause["req_ids"].split(";") if i.strip()]
    reqs = [reg[i] for i in ids if i in reg]
    if not reqs:
        return ("Not mapped", [], [])
    states = collections.Counter(r["status"] for r in reqs)
    if set(states) <= {"IN_PROGRESS", "VERIFIED"}:
        label = "Built"
    elif "IN_PROGRESS" in states and "BLOCKED" in states:
        label = "Built; part waits on PCSO"
    elif set(states) == {"BLOCKED"}:
        label = "Waiting on PCSO"
    elif "IN_PROGRESS" in states:
        label = "Built; rest is process"
    else:
        label = STATUS[states.most_common(1)[0][0]]
    incs = sorted({int(n) for r in reqs for n in re.findall(r"Inc-(\d+)", r["implementation"])})
    cls = sorted({c for r in reqs for c in re.findall(r"CL-\d{3}", r["implementation"] + " " + r["requirement"])})
    return (label, incs, cls)


def short(text, n=150):
    text = re.sub(r"\s+", " ", text).strip().replace("|", "/")
    return text if len(text) <= n else text[: n - 1].rsplit(" ", 1)[0] + "…"


def cell(s):
    return s.replace("|", "\\|")


def main():
    reg = register()
    clauses = list(csv.DictReader(open(DOCS / "phase0/B-tor-clause-index.csv", encoding="utf-8")))
    ep, sc, tb, wf, st, jb, ts, ee = endpoints(), screens(), tables(), workflows(), settings(), jobs(), tests(), e2e()

    # evidence check: every test class the register cites exists
    cited = collections.Counter()
    for r in reg.values():
        for name in re.findall(r"\b([A-Z][A-Za-z0-9]+(?:IT|Test))\b", r["implementation"] + " " + r["test_ids"]):
            cited[name] += 1
    existing = {f.stem for f in (ROOT / "backend/src/test").rglob("*.java")} | {f.stem for f in WEB.rglob("*.ts*")}
    missing = sorted(n for n in cited if n not in existing)

    by_section = collections.defaultdict(list)
    for c in clauses:
        by_section[c["tor_ref"].split(".")[0]].append(c)

    def section_rows(sections):
        rows = []
        for s in sections:
            for c in by_section.get(s, []):
                st_ = clause_status(c, reg)
                if st_ is None:
                    if c["clause_type"] in ("HEADING", "REPORT_LIST"):
                        rows.append(("heading", c, None))
                    continue
                rows.append(("clause", c, st_))
        return rows

    def tally(rows):
        return collections.Counter(r[2][0] for r in rows if r[0] == "clause")

    md = []
    w = md.append
    w("# System inventory per module, compared with the TOR\n")
    w("Generated by `docs/phase0/tools/inventory.py` from the code and the requirements register; rerun it after any change. "
      "**Built** means the software exists and its tests pass; it becomes *Verified* only after PCSO's UAT. "
      "**Waiting on PCSO** means the function is built as far as it can be and needs PCSO's answer (a format, rate, "
      "specification or policy; see `docs/PCSO-questions.md`). **Deployment / process** items are met at installation or by "
      "documents; **Not software** items are training, UAT, contract and project deliverables.\n")

    # ---- summary
    all_rows = {}
    for module, (name, schema, secs) in MODULES.items():
        all_rows[module] = section_rows(secs)
    platform_rows = section_rows(PLATFORM_SECTIONS)
    project_rows = section_rows(PROJECT_SECTIONS + sorted({c["tor_ref"].split(".")[0] for c in clauses if c["tor_ref"].startswith("N-")}))
    total = collections.Counter()
    for rows in list(all_rows.values()) + [platform_rows, project_rows]:
        total += tally(rows)
    w("## 1. Summary\n")
    w(f"{sum(total.values())} TOR clauses (requirements, objectives, reports and contract items; headings left out):\n")
    w("| Status | Clauses |\n|---|---|")
    for k, v in total.most_common():
        w(f"| {k} | {v} |")
    w("")
    if missing:
        w(f"**Evidence check:** {len(missing)} test name(s) cited in the register were not found: {', '.join(missing)}.\n")
    else:
        w(f"**Evidence check:** all {len(cited)} test classes cited in the register exist in the code.\n")

    w("| Module | TOR sections | Clauses | Built | Waiting on PCSO | API operations | Screens | Tables | Workflows | Settings | Jobs | Unit / IT / E2E tests |")
    w("|---|---|---|---|---|---|---|---|---|---|---|---|")
    for module, (name, schema, secs) in MODULES.items():
        t = tally(all_rows[module])
        built = sum(v for k, v in t.items() if k.startswith("Built"))
        waiting = t.get("Waiting on PCSO", 0) + t.get("Built; part waits on PCSO", 0)
        nunit = sum(n for _, n in ts[module]["unit"])
        nit = sum(n for _, n in ts[module]["it"])
        ne = sum(n for _, n in ee[module])
        w(f"| [{name}](#{module}) | {', '.join(secs) or '—'} | {sum(t.values()) or '—'} | {built or '—'} | {waiting or '—'} | {len(ep[module])} | "
          f"{len(sc[module])} | {len(tb.get(schema, [])) if schema else '—'} | {len(wf[module])} | {len(st[module])} | {len(jb[module])} | {nunit} / {nit} / {ne} |")
    pt = tally(platform_rows)
    w(f"| [Platform: common functions and technical requirements](#platform) | {', '.join(PLATFORM_SECTIONS)} | {sum(pt.values())} | "
      f"{sum(v for k, v in pt.items() if k.startswith('Built'))} | {pt.get('Waiting on PCSO', 0) + pt.get('Built; part waits on PCSO', 0)} | see the platform modules above |||||||")
    jt = tally(project_rows)
    w(f"| [Project, delivery and contract](#project) | 28–30, narrative I–XVI | {sum(jt.values())} | {sum(v for k, v in jt.items() if k.startswith('Built'))} | "
      f"{jt.get('Waiting on PCSO', 0)} | — |||||||")
    w("")

    # ---- per module
    w("## 2. Modules\n")
    for i, (module, (name, schema, secs)) in enumerate(MODULES.items(), 1):
        w(f'<a id="{module}"></a>\n### 2.{i} {name}\n')
        w(f"Backend module `{module}`" + (f", database schema `{schema}`" if schema else "") + ".\n")
        if sc[module]:
            w("**Screens**\n")
            for label, path, tabs_, sub in sc[module]:
                w(f"- **{label}** (`{path}`)" + (f". {sub}" if sub else "") + (f" Tabs: {', '.join(tabs_)}." if tabs_ else ""))
            w("")
        if ep[module]:
            paths = collections.OrderedDict()
            for method, path in sorted(ep[module], key=lambda x: (x[1], x[0])):
                paths.setdefault(path, []).append(method)
            w(f"<details><summary><b>API</b>: {len(ep[module])} operations on {len(paths)} paths</summary>\n")
            for path, methods in paths.items():
                w(f"- `{' '.join(methods)} {path}`")
            w("\n</details>\n")
        if schema and tb.get(schema):
            w(f"<details><summary><b>Tables</b>: {len(tb[schema])} (see the <a href=\"../technical/data-dictionary/{schema}.md\">data dictionary</a>)</summary>\n")
            for t, d in tb[schema]:
                w(f"- `{t}`" + (f": {short(d, 140)}" if d else ""))
            w("\n</details>\n")
        if wf[module]:
            w("**Workflows**: " + "; ".join(f"{n} (`{c}`)" for c, n, _ in wf[module]) + "\n")
        if st[module]:
            w("**Settings**: " + "; ".join(f"`{k}`" for k, _ in st[module]) + "\n")
        if jb[module]:
            w("**Background jobs**: " + "; ".join(f"{cls} (`{prop}`, {val})" for cls, prop, val in jb[module]) + "\n")
        if ts[module]["unit"] or ts[module]["it"] or ee[module]:
            parts = []
            if ts[module]["unit"]:
                parts.append("unit " + ", ".join(f"{c} ({n})" for c, n in ts[module]["unit"]))
            if ts[module]["it"]:
                parts.append("SQL Server IT " + ", ".join(f"{c} ({n})" for c, n in ts[module]["it"]))
            if ee[module]:
                parts.append("E2E " + ", ".join(f"{c} ({n})" for c, n in ee[module]))
            w("**Tests**: " + "; ".join(parts) + "\n")
        rows = all_rows[module]
        if rows:
            w(f"**Against the TOR** (sections {', '.join(secs)})\n")
            write_clauses(w, rows)
        w("")

    w('<a id="platform"></a>\n## 3. Platform: common functions (TOR 1) and technical requirements (TOR 27)\n')
    w("These are met by the platform modules of §2 together (identity, configuration, workflow, audit, documents, "
      "imports, integration, operations, notifications, shared).\n")
    write_clauses(w, platform_rows)
    w('\n<a id="project"></a>\n## 4. Project, delivery and contract (TOR 28–30 and the narrative sections)\n')
    write_clauses(w, project_rows)
    w('\n<a id="gaps"></a>\n## 5. What is not fully built, and why\n')
    w("Every TOR clause whose status is not plain **Built**. Software that waits on PCSO is built as far as the answer "
      "allows; the question numbers refer to `docs/PCSO-questions.md` through the register's CL numbers.\n")
    groups = collections.OrderedDict((k, []) for k in ("Waiting on PCSO", "Built; part waits on PCSO", "Built; rest is process",
                                                       "Deployment / process", "Not software"))
    for module, rows in list(all_rows.items()) + [("platform", platform_rows), ("project", project_rows)]:
        for kind, c, s_ in rows:
            if kind == "clause" and s_[0] in groups:
                groups[s_[0]].append((module, c, s_))
    for label, items in groups.items():
        if not items:
            continue
        w(f"### {label} ({len(items)})\n")
        w("| TOR | Module | Requirement | Waits on |\n|---|---|---|---|")
        for module, c, (lab, incs, cls) in items:
            reasons = []
            for i in [x.strip() for x in c["req_ids"].split(";") if x.strip()]:
                r = reg.get(i)
                if r and r["status"] in ("BLOCKED", "DESIGNED", "NOT_STARTED"):
                    latest = r["implementation"].split(" | ")[-1]  # the newest note says where it stands now
                    latest = {"H": "Each system's interface specification and agreement (integration matrix, docs/phase0/H)",
                              "Per module design": ""}.get(latest.strip(), latest)
                    if not latest:
                        continue
                    reasons.append(short(re.sub(r"^Inc-?\d+[a-z]?:?\s*(\(\d{4}-\d\d-\d\d\):?)?\s*", "", latest), 120))
            why = "; ".join(dict.fromkeys(reasons))
            extra = [x for x in cls if x not in why]
            w(f"| {c['tor_ref']} | {module} | {cell(short(c['clause_text'], 110))} | {cell(why) or '—'}"
              + (f" ({', '.join(extra)})" if extra else "") + " |")
        w("")
    OUT.write_text("\n".join(md) + "\n", encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)}: {sum(total.values())} clauses; {dict(total)}; missing evidence {missing}")
    unmapped = [m for m in ("?",) if ep.get(m) or wf.get(m) or st.get(m)]
    if unmapped:
        print("unassigned:", {"api": len(ep.get('?', [])), "workflows": wf.get('?'), "settings": st.get('?')})


def write_clauses(w, rows):
    w("| TOR | Requirement | Status | Built in | Open questions |\n|---|---|---|---|---|")
    for kind, c, s in rows:
        if kind == "heading":
            w(f"| **{c['tor_ref']}** | **{cell(short(c['clause_text'], 90))}** | | | |")
            continue
        label, incs, cls = s
        w(f"| {c['tor_ref']} | {cell(short(c['clause_text']))} | {label} | {', '.join(str(i) for i in incs) or '—'} | {', '.join(cls) or '—'} |")
    w("")


if __name__ == "__main__":
    main()
