"""Highlights, on each Annex A screenshot, the terms that answer the Technical Specification items citing it, and tags
each highlight with those item numbers.

PCSO's pre-bid conference (minutes, slides 13, 14 and 27): "The bidder shall highlight or mark the specific parameter
in the reference document corresponding to the compliance in the technical specification"; "No attached reference
document to evidence compliance ... highlight the required parameters" is a common cause of rejection.

The words on screen and their positions come from capture.mjs / extras.mjs (collect.mjs, shots.json "els"). An item is
matched to the on-screen labels sharing the most specific words with it (tab, heading, column, button, field label,
then other text). When no label shares a word, the screen's own selected tab or heading is marked: the screen itself is
the evidence. Used by form.py; writes docs/bid/build/marked/*.jpg.
"""
import math
import re
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
TAG_PX = 19  # about 6.5 pt when the 1440-px screenshot prints 157 mm wide
NAV_W = 256  # the menu on the left of every screen
HL_FILL = (255, 235, 0, 92)
HL_LINE = (220, 30, 30, 255)
TAG_BG = (200, 20, 20, 255)

STOP = set("""a an the and or of to in on for by with from at as is are be been being it its this that these those
which who whom whose any all each every other such same into onto via per than then there their them they will shall
should must may can could would able ability allow allows allowing provide provides providing support supports
supporting capable capability capabilities system systems feature features function functions functionality user users
data information including include includes e g i ie etg not no only also well both either between within without
based using use used through upon where when while if so but more most least has have had do does done like etc
appropriate necessary required requirement requirements specified specific following following automatically
automatic manage management managing process processing handle handling generate generation generating""".split())
# words too common on every screen of the system to identify a feature by themselves
WEAK = set("""pcso fas financial accounting report reports print view list search filter date amount status total
new add edit save cancel close all record records entry entries transaction transactions page""".split())
KIND_BONUS = {"tab-selected": 1.35, "tab": 1.25, "heading": 1.3, "column": 1.2, "button": 1.15, "label": 1.15,
              "chip": 1.0, "text": 0.9, "cell": 0.75}


def stem(w):
    w = w.lower()
    for suf in ("ization", "isation", "ations", "ation", "ments", "ment", "ings", "ing", "ies", "ed", "es", "s"):
        if len(w) > len(suf) + 3 and w.endswith(suf):
            w = w[: -len(suf)] + ("y" if suf == "ies" else "")
            break
    if len(w) > 4 and w.endswith("e"):
        w = w[:-1]  # balance / balances, issue / issued
    return w[:7]


def words(text):
    return [w for w in re.findall(r"[A-Za-z][A-Za-z0-9]+", text) if w.lower() not in STOP and len(w) > 1]


def stems(text):
    return {stem(w) for w in words(text)}


def candidates(shot):
    els = [e for e in shot.get("els") or [] if e["zone"] in ("main", "dialog", "nav")]
    if any(e["zone"] == "dialog" for e in els):  # a dialog is open: its fields are the evidence
        els = [e for e in els if e["zone"] in ("dialog", "nav")]
    for e in els:
        e["_st"] = stems(e["text"])
    return [e for e in els if e["_st"]]


def score(e, cst, idf):
    shared = e["_st"] & cst
    if not shared:
        return 0.0, shared
    s = sum(idf.get(w, 1.0) * (0.35 if w in {stem(x) for x in WEAK} else 1.0) * (1.0 + min(len(w), 7) / 7) for w in shared)
    s *= KIND_BONUS.get(e["kind"], 1.0) * (0.55 if e["zone"] == "nav" else 1.0)
    s /= 1.0 + 0.06 * max(0, len(e["_st"]) - 3)  # prefer a concise label to a long sentence
    return s, shared


def plan(shot, items):
    """items: [(ref, clause text)] -> [(element, [refs])] in drawing order, and {ref: [matched label texts]}."""
    els = candidates(shot)
    n = max(1, len(els))
    df = {}
    for e in els:
        for w in e["_st"]:
            df[w] = df.get(w, 0) + 1
    idf = {w: math.log(1 + n / c) for w, c in df.items()}
    fallback = (next((e for e in els if e["kind"] == "tab-selected" and e["zone"] != "nav"), None)
                or next((e for e in els if e["kind"] == "heading" and e["zone"] in ("main", "dialog")), None)
                or next((e for e in els if e["zone"] == "nav" and e["text"].lower() in shot.get("screen", "").lower()), None))
    marks, terms = {}, {}
    for ref, text in items:
        cst = stems(text)
        ranked = sorted(((score(e, cst, idf), e) for e in els), key=lambda t: -t[0][0])
        ranked = [(s, e) for (s, sh), e in ranked if e["zone"] != "nav" and s >= 1.2 and any(len(w) >= 4 and stem(w) not in {stem(x) for x in WEAK} for w in sh)]
        chosen = []
        for s, e in ranked:
            if len(chosen) == 2 or (chosen and s < 0.75 * chosen[0][0]):
                break
            if any(e["text"] == c["text"] or overlap(e["box"], c["box"]) for _, c in chosen):
                continue
            chosen.append((s, e))
        picked = [e for _, e in chosen] or ([fallback] if fallback else [])
        terms[ref] = [e["text"] for e in picked]
        for e in picked:
            marks.setdefault(id(e), (e, []))[1].append(ref)
    return list(marks.values()), terms


def overlap(a, b, pad=0):
    return not (a[2] + pad <= b[0] or b[2] + pad <= a[0] or a[3] + pad <= b[1] or b[3] + pad <= a[1])


def tag_text(refs):
    return ", ".join(dict.fromkeys(refs))


def wrap(draw, font, text, width):
    lines, line = [], ""
    for part in text.split(", "):
        nxt = f"{line}, {part}" if line else part
        if line and draw.textlength(nxt, font=font) > width:
            lines.append(line + ",")
            line = part
        else:
            line = nxt
    lines.append(line)
    return lines


CELL = 6


def ink_table(im):
    """How much of a rectangle is covered by text or lines, from the screenshot itself (summed-area table of dark or
    coloured pixels in 6-px cells), so a tag goes on empty background."""
    g = im.convert("L")
    w, h = g.size[0] // CELL, g.size[1] // CELL
    mask = g.point(lambda v: 255 if v < 215 else 0).resize((w, h), Image.BOX)
    px = list(mask.getdata())
    sat = [[0] * (w + 1) for _ in range(h + 1)]
    for y in range(h):
        row = 0
        for x in range(w):
            row += px[y * w + x] / 255
            sat[y + 1][x + 1] = sat[y][x + 1] + row

    def ink(r):
        x0, y0 = max(0, r[0] // CELL), max(0, r[1] // CELL)
        x1, y1 = min(w, -(-r[2] // CELL)), min(h, -(-r[3] // CELL))
        if x1 <= x0 or y1 <= y0:
            return 0
        return (sat[y1][x1] - sat[y0][x1] - sat[y1][x0] + sat[y0][x0]) * CELL * CELL
    return ink


def area(a, b):
    w = min(a[2], b[2]) - max(a[0], b[0])
    h = min(a[3], b[3]) - max(a[1], b[1])
    return w * h if w > 0 and h > 0 else 0


def draw(src, dst, marks, els=()):
    im = Image.open(src).convert("RGBA")
    W, H = im.size
    layer = Image.new("RGBA", im.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    font = ImageFont.truetype(FONT, TAG_PX)
    text = [e["box"] for e in els if e.get("zone") != "nav"
            and e["box"][3] - e["box"][1] <= 60 and e["box"][2] - e["box"][0] <= 1100]  # runs of words, not panels
    ink = ink_table(im)
    boxes = []
    for e, _ in marks:
        x0, y0, x1, y1 = e["box"]
        b = (max(0, x0 - 3), max(0, y0 - 2), min(W - 1, x1 + 3), min(H - 1, y1 + 2))
        d.rectangle(b, fill=HL_FILL)
        d.rectangle(b, outline=HL_LINE, width=3)
        boxes.append(b)
    placed = []
    for (e, refs), b in sorted(zip(marks, boxes), key=lambda t: (t[1][1], t[1][0])):
        lines = wrap(d, font, tag_text(refs), 300)
        tw = max(d.textlength(t, font=font) for t in lines) + 12
        th = len(lines) * (TAG_PX + 3) + 6
        x0, y0, x1, y1 = b
        best, best_cost = None, None
        cx0, cy0 = (x0 + x1) / 2, (y0 + y1) / 2
        for dx in range(-600, 601, 30):  # a grid of places around the highlight; the cheapest wins
            for dy in range(-420, 421, 16):
                r = (int(cx0 + dx - tw / 2), int(cy0 + dy - th / 2), int(cx0 + dx + tw / 2), int(cy0 + dy + th / 2))
                if r[0] < 0 or r[1] < 0 or r[2] > W or r[3] > H or overlap(r, b, 2):
                    continue
                if any(overlap(r, p, 4) for p in placed) or any(overlap(r, o, 2) for o in boxes if o != b):
                    continue
                cost = ink(r) * 40 + sum(area(r, t) for t in text) * 2 + area(r, (0, 0, NAV_W, H)) * 2  # covering words or the menu
                gap = max(0, max(b[0] - r[2], r[0] - b[2])) + max(0, max(b[1] - r[3], r[1] - b[3]))
                cost += gap * 10 + (0 if r[0] >= b[2] or r[1] >= b[3] or r[3] <= b[1] else 400)  # near, right or above/below
                if best_cost is None or cost < best_cost:
                    best, best_cost = r, cost
        if best is None:
            bx = min(max(0, int(x1 + 6)), W - int(tw))
            by = min(max(0, int(y0)), H - int(th))
            best = (bx, by, bx + int(tw), by + int(th))
        placed.append(best)
        # a leader from the tag to the highlight when they do not touch
        if not overlap(best, b, 8):
            mx, my = (best[0] + best[2]) / 2, (best[1] + best[3]) / 2
            cx, cy = min(max(mx, x0), x1), min(max(my, y0), y1)  # nearest point of the highlight
            tx, ty = min(max(cx, best[0]), best[2]), min(max(cy, best[1]), best[3])  # nearest point of the tag
            d.line([(tx, ty), (cx, cy)], fill=HL_LINE, width=3)
        d.rounded_rectangle(best, radius=5, fill=TAG_BG, outline=(255, 255, 255, 255), width=2)
        for i, t in enumerate(lines):
            d.text((best[0] + 6, best[1] + 4 + i * (TAG_PX + 3)), t, font=font, fill=(255, 255, 255, 255))
    Path(dst).parent.mkdir(parents=True, exist_ok=True)
    Image.alpha_composite(im, layer).convert("RGB").save(dst, quality=88)
