"""Check the TOR Statement of Compliance (docs/TOR/*.pdf) against the system as it stands.

Usage: python3 soc_check.py [statement.pdf]   (from docs/phase0/tools; needs pdftotext; rerun after any change)

For each of the items ticked "Comply" in the Statement of Compliance it joins:
  - the TOR clause and its status from the requirements register (same rules as inventory.py),
  - the Annex A screenshots it cites, checked against the current menu (frontend/src/app/nav.ts) and the tabs of
    each screen (frontend/src/app/searchTabs.gen.ts),
  - the module written beside it, checked against the current menu sections and screens,
  - the Annex B diagrams it cites, checked against docs/bid/build/diagrams.json.
It also lists TOR clauses that have no item in the statement, and items with no TOR clause.
Writes docs/phase1/tor-compliance-check.md.
"""
import collections
import csv
import json
import re
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import inventory  # noqa: E402

ROOT = inventory.ROOT
DOCS = ROOT / "docs"
PDF = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else next((DOCS / "TOR").glob("*.pdf"))
OUT = DOCS / "phase1/tor-compliance-check.md"
WEB = ROOT / "frontend/src"


# Items numbered differently on the scanned TOR page from the clause they belong to
ALIAS = {f"12.12.{n}": f"22.12.{n}" for n in range(1, 5)}  # TOR p. 113 prints 12.12.x under 22.12 Barcode labels


def pdf_text():
    return subprocess.run(["pdftotext", "-layout", str(PDF), "-"], capture_output=True, text=True, check=True).stdout


def nav():
    src = (WEB / "app/nav.ts").read_text(encoding="utf-8")
    items = re.findall(r"\{ path: '([^']+)', label: '([^']+)',[^}]*group: '([^']+)' \}", src)
    return [{"path": p, "label": l, "group": g} for p, l, g in items]


def screen_tabs():
    src = (WEB / "app/searchTabs.gen.ts").read_text(encoding="utf-8")
    body = src[src.index("= {") + 2:]
    body = body[: body.rindex("}") + 1]
    return {p: {t["label"] for t in tabs} for p, tabs in json.loads(body).items()}


def norm(s):
    return re.sub(r"[^a-z0-9]+", " ", s.lower()).strip()


def main():
    text = pdf_text()
    form, _, annexes = text.partition("Annex A. Screenshots of the offered system")

    # Items in order: each "Module:" line closes one item; the reference line(s) above it start with "Annex".
    lines = form.splitlines()
    items_refs, items_mod = [], []
    for i, ln in enumerate(lines):
        if ln.strip().startswith("Module:"):
            mod = ln.strip()[len("Module:"):].strip()
            j = i + 1
            while j < len(lines) and lines[j].strip() and not lines[j].strip().startswith(("Annex", "✓", "Module:")):
                mod += " " + lines[j].strip()
                j += 1
            k = i - 1
            ref = []
            while k >= 0 and lines[k].strip() and not lines[k].strip().startswith("✓"):
                ref.insert(0, lines[k].strip())
                k -= 1
            items_refs.append(" ".join(ref))
            items_mod.append(mod)

    tsv = list(csv.DictReader(open(DOCS / "bid/build/modules.tsv", encoding="utf-8"), delimiter="\t"))
    if len(tsv) != len(items_refs):
        sys.exit(f"PDF has {len(items_refs)} items, modules.tsv has {len(tsv)}: rebuild the bid first")
    soc = [{"ref": t["item"], "page": t["page"], "module": items_mod[n], "annex": items_refs[n]} for n, t in enumerate(tsv)]

    # Annex A captions
    captions = dict(re.findall(r"^\s*Annex (A-\d{3}) (.+?)\s*$", annexes, re.M))
    # Annex B is numbered B-01, B-02 ... in the order of diagrams.json
    dpath = DOCS / "bid/build/diagrams.json"
    diagrams = {f"B-{n:02d}" for n in range(1, len(json.load(open(dpath, encoding="utf-8"))) + 1)} if dpath.exists() else set()

    menu = nav()
    by_label = {norm(m["label"]): m for m in menu}
    tabs = screen_tabs()
    groups = {norm(m["group"]) for m in menu}

    # Annex A captions use the screen names in docs/bid/tools/build.py (SCREEN, route -> name)
    build_src = (DOCS / "bid/tools/build.py").read_text(encoding="utf-8")
    screen_names = dict(re.findall(r'"(/[a-z-]*)": "([^"]+)"', build_src[build_src.index("SCREEN = {"):build_src.index("}", build_src.index("SCREEN = {"))]))
    route_of = {norm(n): r for r, n in screen_names.items()}
    app_src = (WEB / "App.tsx").read_text(encoding="utf-8")
    app_routes = {"/"} | {"/" + p for p in re.findall(r'<Route path="([a-z0-9-]+)"', app_src)}
    label_of = {m["path"]: m["label"] for m in menu}
    page_src = "\n".join(p.read_text(encoding="utf-8") for p in (WEB / "pages").rglob("*.tsx") if ".test." not in p.name)
    renamed = {}

    def tab_exists(route, tab):
        have = {norm(t) for t in tabs.get(route, set())}
        t = norm(tab)
        if t in have or any(t.startswith(h) or h.startswith(t) for h in have):
            return True
        # tabs the search index does not list: look for the label in the page sources
        return re.search(r'(label=["\']|>|[\'"])' + re.escape(tab.split(" / ")[0]) + r'(["\']|<)', page_src) is not None

    def check_caption(no):
        cap = captions.get(no)
        if cap is None:
            return f"{no}: not in Annex A"
        screen = re.split(r"[›:]", cap, maxsplit=1)[0].strip()
        tab = cap.split("›", 1)[1].strip() if "›" in cap else None
        route = route_of.get(norm(screen))
        if route is None:
            return f"{no} “{cap}”: screen name not known"
        if route not in app_routes:
            return f"{no} “{cap}”: screen {route} no longer exists"
        if route in label_of and norm(label_of[route]) != norm(screen):
            renamed[screen] = label_of[route]
        if tab and not tab_exists(route, tab):
            return f"{no} “{cap}”: tab “{tab}” not found on {route}"
        return None

    def check_module(mod):
        if mod.startswith(("System platform", "Bidder commitment")):
            return None
        bad = []
        for part in re.split(r";", mod):
            if "›" not in part:
                continue
            grp, screens = part.split("›", 1)
            if norm(grp) in ("user menu", "notification bell"):  # reached from the header, not the side menu
                continue
            if norm(grp) not in groups:
                bad.append(f"menu section “{grp.strip()}” not in the menu")
            for s in screens.split(","):
                s = s.strip()
                if s and norm(s) not in by_label and not any(norm(l).startswith(norm(s)) for l in by_label):
                    bad.append(f"screen “{s}” not in the menu")
        return "; ".join(bad) or None

    # TOR clauses and their status
    reg = inventory.register()
    clauses = {c["tor_ref"]: c for c in csv.DictReader(open(DOCS / "phase0/B-tor-clause-index.csv", encoding="utf-8"))}

    rows, problems = [], collections.Counter()
    cap_issue_cache = {}
    for it in soc:
        c = clauses.get(ALIAS.get(it["ref"], it["ref"]))
        st = inventory.clause_status(c, reg) if c else None
        if c is not None and c["clause_type"] == "REPORT_LIST":
            # a list of reports: its status is that of the reports it lists, 6.4(1), 6.4(2) ...
            subs = [inventory.clause_status(x, reg) for r, x in clauses.items() if r.startswith(c["tor_ref"] + "(")]
            labels = {x[0] for x in subs if x}
            st = (labels.pop() if len(labels) == 1 else ("Built; part waits on PCSO" if "Built" in labels and
                  "Waiting on PCSO" in labels else ("Built; rest is process" if "Built" in labels else "Mixed")),) if labels else None
        status = st[0] if st else ("No TOR clause" if c is None else c["clause_type"].title())
        issues = []
        for no in sorted(set(re.findall(r"A-\d{3}", it["annex"]))):
            if no not in cap_issue_cache:
                cap_issue_cache[no] = check_caption(no)
            if cap_issue_cache[no]:
                issues.append(cap_issue_cache[no])
        for b in re.findall(r"B-\d{2}", it["annex"]):
            if diagrams and b not in diagrams:
                issues.append(f"{b}: not in Annex B")
        mi = check_module(it["module"])
        if mi:
            issues.append(mi)
        if status not in ("Built", "Verified"):
            problems[status] += 1
        if issues:
            problems["Evidence no longer matches the system"] += 1
        rows.append((it, c, status, issues))

    soc_refs = {ALIAS.get(it["ref"], it["ref"]) for it in soc}
    soc_refs |= {r for r in clauses if any(r.startswith(x + "(") for x in soc_refs)}  # reports inside a listed report list
    skip = ("HEADING", "REPORT_LIST", "LIST_INTRO", "CONTEXT")
    unlisted = [c for r, c in clauses.items() if r not in soc_refs and c["clause_type"] not in skip and c["clause_type"] != "clause_type"]

    status_count = collections.Counter(r[2] for r in rows)
    sections = collections.defaultdict(collections.Counter)
    for it, c, status, issues in rows:
        sec = it["ref"].split(".")[0]
        sections[sec]["items"] += 1
        sections[sec]["built"] += status in ("Built", "Verified")
        sections[sec]["other"] += status not in ("Built", "Verified")
        sections[sec]["evidence"] += bool(issues)

    w = []
    w.append("# TOR Statement of Compliance compared with the system\n")
    w.append(f"Generated by `docs/phase0/tools/soc_check.py` from `docs/TOR/{PDF.name}` (the bid's Section VII, "
             f"{len(soc)} items ticked “Comply”), the requirements register and the current code; rerun it after any change. "
             "The per-module inventory (API operations, screens, tables, workflows, settings, jobs, tests) is "
             "[system-inventory.md](system-inventory.md).\n")
    w.append("## 1. Summary\n")
    w.append("| Check | Result |\n|---|---|")
    w.append(f"| Items in the Statement of Compliance | {len(soc)} |")
    w.append(f"| Items whose TOR clause is built | {status_count['Built'] + status_count['Verified']} |")
    w.append(f"| Items ticked “Comply” whose clause is not (only) software built | {sum(v for k, v in status_count.items() if k not in ('Built', 'Verified'))} |")
    w.append(f"| Items whose cited screenshot or module no longer matches the menu | {problems['Evidence no longer matches the system']} |")
    w.append(f"| TOR clauses with no item in the statement | {len(unlisted)} |")
    w.append(f"| Annex A screenshots cited | {len(cap_issue_cache)} (of {len(captions)} in Annex A) |\n")

    w.append("Status of the TOR clause behind each item:\n")
    w.append("| Status | Items |\n|---|---|")
    for k, v in status_count.most_common():
        w.append(f"| {k} | {v} |")
    w.append("")

    w.append("## 2. By TOR section\n")
    w.append("| Section | Items | Built | Not (only) software built | Evidence to refresh |\n|---|---|---|---|---|")
    for sec in sorted(sections, key=lambda s: int(s) if s.isdigit() else 999):
        s = sections[sec]
        w.append(f"| {sec} | {s['items']} | {s['built']} | {s['other'] or '—'} | {s['evidence'] or '—'} |")
    w.append("")

    w.append("## 3. Items ticked “Comply” whose clause is not built in software\n")
    w.append("These are honest “Comply” answers only if the commitment is met another way (deployment, process, contract, "
             "PCSO's own action) or the PCSO-dependent part is a configurable placeholder. Check each before submission.\n")
    w.append("| Item | Status | Clause | Module written |\n|---|---|---|---|")
    for it, c, status, issues in rows:
        if status not in ("Built", "Verified"):
            txt = inventory.short(c["clause_text"], 140) if c else ""
            w.append(f"| {it['ref']} | {status} | {inventory.cell(txt)} | {inventory.cell(it['module'])} |")
    w.append("")

    w.append("## 4. Evidence that no longer matches the system\n")
    bad = [r for r in rows if r[3]]
    if not bad:
        w.append("None: every cited screen, tab, menu section and diagram exists in the current system.\n")
    else:
        w.append("| Item | Problem |\n|---|---|")
        for it, c, status, issues in bad:
            w.append(f"| {it['ref']} | {inventory.cell('; '.join(issues))} |")
        w.append("")

    if renamed:
        w.append("Screens whose Annex A caption uses a different name from the current menu (the screen exists; the "
                 "caption comes from `SCREEN` in `docs/bid/tools/build.py`):\n")
        w.append("| Caption name | Menu label now |\n|---|---|")
        for a, b in sorted(renamed.items()):
            w.append(f"| {a} | {b} |")
        w.append("")

    w.append("## 5. TOR clauses with no item in the statement\n")
    w.append("Section VII lists only the Technical Specifications items; clauses from the TOR narrative, objectives, "
             "reports lists and contract sections are answered elsewhere in the bid.\n")
    w.append("| Clause | Type | Status | Text |\n|---|---|---|---|")
    for c in unlisted:
        st = inventory.clause_status(c, reg)
        w.append(f"| {c['tor_ref']} | {c['clause_type'].title()} | {st[0] if st else '—'} | {inventory.cell(inventory.short(c['clause_text'], 120))} |")
    w.append("")

    w.append("## 6. All items\n")
    w.append("| Item | Page | Status | Evidence | Module written | Clause |\n|---|---|---|---|---|---|")
    for it, c, status, issues in rows:
        txt = inventory.short(c["clause_text"], 110) if c else "(no TOR clause)"
        flag = " ⚠" if issues else ""
        w.append(f"| {it['ref']} | {it['page'][2:]} | {status}{flag} | {inventory.cell(it['annex'])} | "
                 f"{inventory.cell(it['module'])} | {inventory.cell(txt)} |")
    OUT.write_text("\n".join(w) + "\n", encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)}: {len(soc)} items; {dict(status_count)}; "
          f"evidence issues {problems['Evidence no longer matches the system']}; unlisted clauses {len(unlisted)}")


if __name__ == "__main__":
    main()
