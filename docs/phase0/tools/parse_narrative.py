"""Split the TOR narrative (sections I-XVI) into clauses.

Clause ids: N-<roman> for a section's opening prose, N-<roman>.<k> for its k-th list item
(numbered or bulleted, by position: the TOR's printed numbers restart or run on between
sections, so the printed number is kept in 'printed'), N-<roman>.p<k> for prose after a list.

Usage: python3 -I parse_narrative.py <tor-narrative-I-XVI.txt> <narrative.json>
"""
import json, re, sys

src, out = sys.argv[1], sys.argv[2]
ROMAN = "I II III IV V VI VII VIII IX X XI XII XIII XIV XV XVI".split()
head = re.compile(r"^\s*(" + "|".join(ROMAN) + r")\.\s+([A-Z][A-Z ()/,-]+?)\s*$")
item = re.compile(r"^\s*(?:(\d{1,2})\.|•)\s+(\S.*)$")

sections, cur = [], None
for ln in open(src, encoding="utf-8").read().split("\n"):
    if ln.startswith("#") or ln.strip().startswith("I hereby undertake"):
        if ln.strip().startswith("I hereby undertake"):
            break
        continue
    m = head.match(ln)
    if m:
        cur = {"roman": m.group(1), "title": re.sub(r"\s+", " ", m.group(2)), "blocks": []}
        sections.append(cur)
        continue
    if cur is None or re.match(r"^\s*\d{1,3}\s*$", ln):  # page numbers
        continue
    m = item.match(ln)
    if m:
        cur["blocks"].append({"kind": "item", "printed": m.group(1) or "•", "text": m.group(2).strip()})
    elif not ln.strip():
        if cur["blocks"] and cur["blocks"][-1]["kind"] == "item":
            cur["blocks"][-1]["closed"] = True  # a blank line ends a list item
        elif cur["blocks"] and cur["blocks"][-1]["text"]:
            cur["blocks"].append({"kind": "prose", "text": ""})  # paragraph break
    else:
        last = cur["blocks"][-1] if cur["blocks"] else None
        if not cur["blocks"] and ln.strip().isupper():  # heading wrapped onto a second line
            cur["title"] += " " + ln.strip()
        elif last and last["kind"] == "item" and not last.get("closed"):
            last["text"] += " " + ln.strip()  # wrapped list item
        elif last and last["kind"] == "prose":
            last["text"] += (" " if last["text"] else "") + ln.strip()
        else:
            cur["blocks"].append({"kind": "prose", "text": ln.strip()})

items = []
for s in sections:
    k = p = 0
    intro, seen_item = [], False
    for b in s["blocks"]:
        t = re.sub(r"\s+", " ", b["text"]).strip()
        if not t:
            continue
        if b["kind"] == "item":
            seen_item = True; k += 1
            items.append({"id": f"N-{s['roman']}.{k}", "section": f"{s['roman']}. {s['title']}", "printed": b["printed"], "text": t})
        elif not seen_item:
            intro.append(t)
        else:
            p += 1
            items.append({"id": f"N-{s['roman']}.p{p}", "section": f"{s['roman']}. {s['title']}", "printed": "", "text": t})
    items.insert(next(i for i, x in enumerate(items) if x["section"].startswith(s["roman"] + ".")) if any(x["section"].startswith(s["roman"] + ".") for x in items) else len(items),
                 {"id": f"N-{s['roman']}", "section": f"{s['roman']}. {s['title']}", "printed": "", "text": " ".join(intro)})
json.dump(items, open(out, "w", encoding="utf-8"), indent=0, ensure_ascii=False)
print(len(sections), "sections,", len(items), "clauses", file=sys.stderr)
