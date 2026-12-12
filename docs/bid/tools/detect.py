"""Finds, on each scanned page of TOR1 Section VII (docs/TOR1.pdf pp. 75–150, rendered at 150 dpi), the cells of the
"Statement of Compliance" column that hold "( ) Comply / ( ) Not Comply / Reference Document: ____", and in each:
the position of the "(" of Comply (where the tick goes) and of the Reference Document underline (where the
references are written). Pure PIL, no numpy.

Usage: python3 detect.py <dir with p-075.png … p-150.png>  →  prints JSON to stdout.
"""
import json
import sys
from pathlib import Path

from PIL import Image

DARK = 170


def runs(values, threshold, min_gap=4):
    """Groups indexes whose value exceeds threshold into (start, end) runs."""
    out, start, last = [], None, None
    for i, v in enumerate(values):
        if v >= threshold:
            if start is None or i - last > min_gap:
                if start is not None:
                    out.append((start, last))
                start = i
            last = i
    if start is not None:
        out.append((start, last))
    return out


def page_cells(path):
    im = Image.open(path).convert("L")
    w, h = im.size
    px = im.load()
    cols = [sum(1 for y in range(150, h - 150, 2) if px[x, y] < DARK) for x in range(w)]
    vlines = [(a + b) // 2 for a, b in runs(cols, 120) if b - a < 12]
    right = [x for x in vlines if x > w * 0.6]
    if len(right) < 2:
        return {"cells": [], "continuation_underline": None}
    left_edge, right_edge = right[0], right[-1]
    x0, x1 = left_edge + 4, right_edge - 4
    width = x1 - x0
    rowsum = [sum(1 for x in range(x0, x1, 2) if px[x, y] < DARK) for y in range(h)]
    hlines = [(a + b) // 2 for a, b in runs(rowsum, width * 0.5 / 2, min_gap=3)]
    cells = []
    for idx, (top, bottom) in enumerate(zip(hlines, hlines[1:])):
        if bottom - top < 60:
            continue
        text_rows = [y for y in range(top + 4, min(bottom - 4, top + 90)) if
                     sum(1 for x in range(x0 + 4, x0 + width // 2) if px[x, y] < DARK) > 2]
        if not text_rows:
            continue
        y_first = text_rows[0]
        band = range(y_first, min(y_first + 22, bottom))
        xs = [x for x in range(x0 + 2, x0 + width // 2) if any(px[x, y] < DARK for y in band)]
        if not xs:
            continue
        paren_x = xs[0]
        # a real compliance box has "( ) Not Comply" right below, starting with "(" at the same x
        below = any(px[x, y] < DARK for x in range(paren_x - 3, paren_x + 4) for y in range(y_first + 24, y_first + 46))
        if not below:
            continue
        # "bottom" is the "Reference Document:" text row; the underline is the next line below it
        under = next((y for y in hlines[idx + 2: idx + 4] if 0 < y - bottom < 130), None)
        cells.append({"top": top, "text_y": y_first, "paren_x": paren_x, "ref_y": bottom, "underline_y": under,
                      "x0": x0, "x1": x1})
    # a row split across pages: "( ) Comply" on the last line of this page, the rest continues on the next page
    table_bottom = hlines[-1] if hlines else h
    paren_xs = [c["paren_x"] for c in cells] or [x0 + 60]
    px_ref = sorted(paren_xs)[len(paren_xs) // 2]
    covered = [c["text_y"] for c in cells]
    for y in range(max(0, table_bottom - 40), min(h - 12, table_bottom - 6)):
        if any(abs(y - c) < 40 for c in covered):
            continue
        hit = any(px[x, y] < DARK for x in range(px_ref - 3, px_ref + 4))
        left = any(px[x, yy] < DARK for x in range(x0 + 2, px_ref - 5) for yy in range(y, min(y + 12, h)))
        if hit and not left:
            cells.append({"top": None, "text_y": y, "paren_x": px_ref, "ref_y": None, "underline_y": None,
                          "x0": x0, "x1": x1, "split": True})
            break
    # the continuation of a split row at the top of this page: its Reference Document underline
    first = hlines[0] if hlines else 0
    cont = [y for y in hlines[1:4] if y - first < 200]
    return {"cells": cells, "continuation_underline": cont[1] if len(cont) > 1 else (cont[0] if cont else None)}


def main():
    folder = Path(sys.argv[1])
    out = {}
    for p in sorted(folder.glob("p-*.png")):
        out[p.stem] = page_cells(p)
    json.dump(out, sys.stdout)


if __name__ == "__main__":
    main()
