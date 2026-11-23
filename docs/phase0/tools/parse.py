"""Split TOR Section VII (pdftotext -layout output) into numbered clauses.

Usage: python3 -I parse.py <tor.txt> <items.json>
"""
import json, re, sys

src, out = sys.argv[1], sys.argv[2]

# Strip the bid compliance-form boilerplate and page numbers.
lines = []
for ln in open(src, encoding="utf-8").read().split("\n"):
    if ln.strip().startswith("Section VIII"):
        break
    ln = re.sub(r"\(\s*\)\s*(Not )?Comply", "", ln)
    ln = re.sub(r"Reference Document:?|_{3,}|Statement of", "", ln).rstrip()
    if re.match(r"^\s*(\d{1,3}|Compliance|SPECIFICATIONS)?\s*$", ln):
        continue
    lines.append(ln)

start = next(i for i, l in enumerate(lines) if l.startswith("1. COMMON"))
items, cur = [], None
pat = re.compile(r"^\s{0,4}(\d{1,2}(?:\.\d{1,2}){0,3})\.?\s+(\S.*)$")
for ln in lines[start:]:
    m = pat.match(ln)
    if m:
        cid = re.sub(r"^12\.12\.", "22.12.", m.group(1))  # TOR typo: label items printed as 12.12.x under 22.12
        cur = {"id": cid, "text": m.group(2).strip()}
        items.append(cur)
    elif cur:
        cur["text"] += " " + ln.strip()
for it in items:
    it["text"] = re.sub(r"\s+", " ", it["text"]).strip()
json.dump(items, open(out, "w", encoding="utf-8"), indent=0, ensure_ascii=False)
print(len(items), file=sys.stderr)
