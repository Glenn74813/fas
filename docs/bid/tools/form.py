"""Builds the bid copy of TOR1 Section VII: the bidding documents' own form pages (TOR1.pdf pp. 75–150, as scanned),
with "( ) Comply" ticked and the reference documents written on each "Reference Document" line, followed by
Annex A (screenshots of the system), Annex B (UML and ER diagrams) and Annex C (Certificate of Compliance under Oath
for the commitments a screenshot or diagram cannot show).

Inputs (docs/bid/build): pages/p-075.png … p-150.png (TOR1 rendered at 150 dpi), boxes.json (detect.py + alignment),
shots.json and shots/ (capture.mjs, extras.mjs), diagrams.json (diagrams.mjs).
Output: docs/bid/build/form.html, printed by pdf.mjs.
"""
import html
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
BUILD = ROOT / "docs/bid/build"
sys.path.insert(0, str(HERE))
import build  # noqa: E402  (clause → screen rules and screen names)
import mark  # noqa: E402  (highlights on the screenshots)

PAGE_W, PAGE_H = 1238, 1761  # pixels of the 150-dpi page images
MM = lambda v, total, mm: f"{v / total * mm:.2f}mm"  # noqa: E731


def esc(s):
    return html.escape(s, quote=True)


# Diagram citations (Annex B), by clause number and text
DIAGRAM_RULES = [
    (r"^27\.7\.(2|14)$", None, "ALL"),
    (r"^27\.7\.1$", None, "Entity-relationship"),
    (r"^27\.6\.", None, "Entity-relationship"),
    (r"^27\.1\.(1|2|4)$", None, "Deployment"),
    (r"^27\.1\.", None, "System architecture"),
    (r"^27\.2\.", None, "System architecture"),
    (r"^27\.3\.", None, "Sequence"),
    (r"^27\.4\.", None, "System architecture"),
    (r"^27\.5\.", None, "Deployment"),
    (r"^(1|2\.1|10\.1)\.", r"subsidiary|integrat|real[- ]time", "Data flow"),
    (r"^9\.1$", None, "Data flow"),
    (r"^(1|2\.1)\.", r"workflow|route", "Activity"),
    (r"^(8\.1|2\.1\.17)$", None, "Activity"),
    (r"^22\.3\.", None, "Data flow"),
    (r"^26\.4\.", None, "Sequence"),
]
CERT_ONLY = re.compile(r"^(22\.10\.|22\.11\.|22\.12\.|26\.8\.2$|27\.1\.8$|27\.7\.(5|6|7|11)$)")
COMPILED_D = [(re.compile(a), re.compile(b) if b else None, k) for a, b, k in DIAGRAM_RULES]


def main():
    boxes = json.loads((BUILD / "boxes.json").read_text())
    clause_text = {}
    import csv
    for r in csv.DictReader(open(ROOT / "docs/phase0/B-tor-clause-index.csv", encoding="utf-8")):
        clause_text[r["tor_ref"]] = r["clause_text"]

    # ---------------- Annex A: screenshots (only those cited), in menu order
    shots = json.loads((BUILD / "shots.json").read_text())
    screens = [s for s in shots if s["file"].startswith("s")]
    dialogs = [s for s in shots if s["file"].startswith("x")]
    ordered = []
    for i, s in enumerate(screens):
        ordered.append(s)
        if i + 1 == len(screens) or screens[i + 1]["route"] != s["route"]:
            ordered.extend(x for x in dialogs if x["route"] == s["route"])
    for s in ordered:
        name = build.SCREEN.get(s["route"], s["route"])
        s["title"] = (f"{name} › {s['tab']}" if s["file"].startswith("s") else f"{name}: {s['tab']}") if s["tab"] else name
        s["clauses"] = []

    def find(ref):
        if ref.startswith("x:"):
            return next((s for s in ordered if s["file"].startswith("x") and s["tab"].startswith(ref[2:])), None)
        route, _, tab = ref.partition(":")
        c = [s for s in ordered if s["route"] == route and s["file"].startswith("s")]
        if tab:
            c = [s for s in c if (s["tab"] or "").startswith(tab)]
        return c[0] if c else None

    def screens_for(ref, text):
        hits = [c for c in build.COMPILED if c[0].search(ref) and c[1] and c[1].search(text)][:1]
        if not hits:
            hits = [c for c in build.COMPILED if c[0].search(ref) and not c[1]]
        out = []
        for _, _, sc, _ in hits:
            for x in sc:
                s = find(x)
                if s and s not in out:
                    out.append(s)
        return out[:3]

    # ---------------- Annex B: diagrams
    diagrams = json.loads((BUILD / "diagrams.json").read_text())
    for i, d in enumerate(diagrams, 1):
        d["no"] = f"B-{i:02d}"
        if d["kind"].startswith("Architecture"):
            d["kind"] = {"System architecture": "System architecture", "Deployment": "Deployment"}.get(
                d["title"], "Data flow" if "level" in d["title"] else "Activity (end-to-end process)")
        d["clauses"] = []

    def diagrams_for(ref, text):
        for p, t, kind in COMPILED_D:
            if p.search(ref) and (t is None or t.search(text)):
                if kind == "ALL":
                    return diagrams, f"Annex B-01 to {diagrams[-1]['no']}"
                sel = [d for d in diagrams if d["kind"].startswith(kind) or d["title"] == kind]
                if not sel:
                    return [], ""
                label = f"Annex {sel[0]['no']}" if len(sel) == 1 else (
                    f"Annex {sel[0]['no']} to {sel[-1]['no']}" if len(sel) > 3 else "Annex " + ", ".join(d["no"] for d in sel))
                return sel, label
        return [], ""

    # ---------------- the references written on each Reference Document line
    certificate_items = []
    for b in boxes:
        ref = b["ref"]
        key = re.sub(r"^12\.12\.", "22.12.", ref)  # the TOR misnumbers 22.12.1–22.12.4 as 12.12.x
        text = clause_text.get(key, "")
        if CERT_ONLY.match(key):  # hardware, licence and service commitments: shown by the sworn certificate
            sc, dg, dlabel = [], [], ""
        else:
            sc = screens_for(key, text)
            dg, dlabel = diagrams_for(key, text)
        for s in sc:
            s["clauses"].append(ref)
        for d in dg:
            d["clauses"].append(ref)
        b["_screens"], b["_dlabel"] = sc, dlabel
        if not sc and not dg:
            certificate_items.append(ref)

    cited = [s for s in ordered if s["clauses"]]
    for i, s in enumerate(cited, 1):
        s["no"] = f"A-{i:03d}"
    for b in boxes:
        dl = b["_dlabel"].replace("Annex ", "")
        shots_ids = [s["no"] for s in b["_screens"]][: (2 if dl else 3)]
        if dl and "," in dl:
            dl = ", ".join(dl.split(", ")[:2])
        parts = [", ".join(shots_ids)] if shots_ids else []
        if dl:
            parts.append(dl)
        b["refs"] = ("Annex " + "; ".join(parts)) if parts else "Annex C, Certificate under Oath"

    # ---------------- the Reference Document underline, measured on the page image
    from PIL import Image
    images = {}

    def underline(page, x0, x1, y_from, y_to):
        if page not in images:
            images[page] = Image.open(BUILD / "pages" / f"{page}.jpg").convert("L")
        im = images[page]
        px = im.load()
        width = x1 - x0
        for y in range(max(0, y_from), min(im.size[1] - 1, y_to)):
            dark = sum(1 for x in range(x0, x1) if px[x, y] < 150)
            if dark > width * 0.6:
                return y
        return None

    for b in boxes:
        if b.get("ref_page"):
            b["line_y"] = underline(b["ref_page"], b["x0"], b["x1"], 150, 420)
            if b["line_y"]:  # the continuation cell's top border comes first: take the next line below it
                nxt = underline(b["ref_page"], b["x0"], b["x1"], b["line_y"] + 6, b["line_y"] + 200)
                b["line_y"] = nxt or b["line_y"] + 80
        else:
            # below "( ) Not Comply" and "Reference Document:", the first solid line
            b["line_y"] = underline(b["page"], b["x0"], b["x1"], b["text_y"] + 75, b["text_y"] + 260)

    # ---------------- form pages with ticks and references
    by_page = {}
    for b in boxes:
        by_page.setdefault(b["page"], []).append(("tick", b))
        by_page.setdefault(b.get("ref_page") or b["page"], []).append(("refs", b))
    pages_html = []
    for img in sorted((BUILD / "pages").glob("p-*.jpg")):
        pg = img.stem
        marks = []
        for kind, b in by_page.get(pg, []):
            if kind == "tick":
                x = b["paren_x"] + 4
                y = b["text_y"] - 5
                marks.append(f'<span class="tick" style="left:{MM(x, PAGE_W, 210)};top:{MM(y, PAGE_H, 297)}">✓</span>')
            else:
                under = b.get("line_y") or (b["text_y"] + 120)
                x0, x1 = b["x0"] + 6, b["x1"] - 4
                marks.append(f'<div class="refs" style="left:{MM(x0, PAGE_W, 210)};width:{MM(x1 - x0, PAGE_W, 210)};'
                             f'bottom:{MM(PAGE_H - under + 3, PAGE_H, 297)}">{esc(b["refs"])}</div>')
        pages_html.append(f'<section class="form"><img src="pages/{img.name}" alt="TOR1 {pg}">{"".join(marks)}</section>')

    # ---------------- annexes
    # every item citing a screenshot is highlighted on it and tagged with its number (pre-bid conference, slide 13)
    annex_a = []
    for s in cited:
        refs = list(dict.fromkeys(s["clauses"]))
        s["screen"] = build.SCREEN.get(s["route"], "")
        items = [(r, clause_text.get(re.sub(r"^12\.12\.", "22.12.", r), "")) for r in refs]
        marks, terms = mark.plan(s, items)
        mark.draw(BUILD / "shots" / s["file"], BUILD / "marked" / s["file"], marks, s.get("els") or [])
        cl = "; ".join(f'<b>{esc(r)}</b> {esc(" / ".join(dict.fromkeys(terms.get(r) or [])))}' for r in refs)
        annex_a.append(f'<figure class="shot"><figcaption><b>Annex {s["no"]}</b> {esc(s["title"])}</figcaption>'
                       f'<img src="marked/{s["file"]}" alt="{esc(s["title"])}"><div class="cites">Highlighted for Technical Specification items: {cl}</div></figure>')
    annex_b = []
    for d in diagrams:
        title = d["title"] if d["kind"] in ("System architecture", "Deployment") else f"{d['kind']} diagram: {d['title']}"
        vb = re.search(r'viewBox="[-\d.]+ [-\d.]+ ([\d.]+) ([\d.]+)"', d["svg"])
        wide = bool(vb) and float(vb.group(1)) > float(vb.group(2)) * 1.15
        annex_b.append(f'<figure class="diagram{" wide" if wide else ""}"><figcaption><b>Annex {d["no"]}</b> {esc(title)}</figcaption>'
                       f'<div class="svg">{d["svg"]}</div></figure>')
    # items by number, consecutive ones of the same section joined as ranges ("29.1 to 29.6")
    groups = []
    for r in certificate_items:
        head, _, last = r.rpartition(".")
        if groups and groups[-1][0] == head and int(last) == groups[-1][2] + 1:
            groups[-1][2] = int(last)
        else:
            groups.append([head, int(last), int(last)])
    cert_rows = ", ".join(f"{h}.{a}" if a == b else (f"{h}.{a} and {h}.{b}" if b == a + 1 else f"{h}.{a} to {h}.{b}")
                          for h, a, b in groups)

    tpl = (HERE / "form-template.html").read_text()
    out = (tpl.replace("{{FORM_PAGES}}", "\n".join(pages_html)).replace("{{ANNEX_A}}", "\n".join(annex_a))
           .replace("{{ANNEX_B}}", "\n".join(annex_b)).replace("{{CERT_ITEMS}}", cert_rows)
           .replace("{{N_SHOTS}}", str(len(cited))).replace("{{N_DIAGRAMS}}", str(len(diagrams))))
    (BUILD / "form.html").write_text(out, encoding="utf-8")
    print(f"{len(boxes)} boxes ticked; {len(cited)} screenshots, {len(diagrams)} diagrams; "
          f"{len(certificate_items)} items under the certificate: {', '.join(certificate_items)}")


if __name__ == "__main__":
    main()
