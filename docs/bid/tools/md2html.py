"""Minimal Markdown → HTML for printing the project's manuals as bid annexes (no third-party packages).

Covers what the manuals use: ATX headings, paragraphs, nested bullet and numbered lists, pipe tables, fenced code
(Mermaid diagrams print as their source in a framed box), block quotes, rules, and inline bold, italic, code and
links (printed as their text only, since a link cannot be followed on paper). Images are left out.
"""
import html
import re

INLINE_CODE = re.compile(r"`([^`]+)`")


def inline(text):
    parts = INLINE_CODE.split(text)
    out = []
    for i, part in enumerate(parts):
        if i % 2:
            out.append(f"<code>{html.escape(part)}</code>")
            continue
        s = html.escape(part, quote=False)
        s = re.sub(r"!\[[^\]]*\]\([^)]*\)", "", s)                       # images
        s = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", s)                     # links → text
        s = re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", s)
        s = re.sub(r"(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])", r"<i>\1</i>", s)
        s = re.sub(r"(?<![\w_])_(?!\s)(.+?)(?<!\s)_(?![\w_])", r"<i>\1</i>", s)
        out.append(s)
    return "".join(out)


def split_row(line):
    line = line.strip()
    if line.startswith("|"):
        line = line[1:]
    if line.endswith("|") and not line.endswith("\\|"):
        line = line[:-1]
    cells, cur, in_code = [], "", False
    for i, ch in enumerate(line):
        if ch == "`":
            in_code = not in_code
        if ch == "|" and not in_code and (i == 0 or line[i - 1] != "\\"):
            cells.append(cur)
            cur = ""
        else:
            cur += ch
    cells.append(cur)
    return [c.strip().replace("\\|", "|") for c in cells]


LIST_ITEM = re.compile(r"^(\s*)([-*+]|\d+[.)])\s+(.*)$")


def convert(md, heading_offset=0):
    lines = md.replace("\t", "    ").split("\n")
    out, i, n = [], 0, len(lines)

    def heading(level, text):
        level = min(6, level + heading_offset)
        return f"<h{level}>{inline(text)}</h{level}>"

    while i < n:
        line = lines[i]
        stripped = line.strip()
        if not stripped:
            i += 1
            continue
        if stripped.startswith("```"):
            lang = stripped[3:].strip()
            body = []
            i += 1
            while i < n and not lines[i].strip().startswith("```"):
                body.append(lines[i])
                i += 1
            i += 1
            label = '<div class="codelabel">Diagram (Mermaid notation)</div>' if lang == "mermaid" else ""
            out.append(f'<div class="code{" diagram" if lang == "mermaid" else ""}">{label}<pre>{html.escape(chr(10).join(body))}</pre></div>')
            continue
        m = re.match(r"^(#{1,6})\s+(.*?)\s*#*$", stripped)
        if m:
            out.append(heading(len(m.group(1)), m.group(2)))
            i += 1
            continue
        if re.match(r"^(-{3,}|\*{3,}|_{3,})$", stripped):
            out.append("<hr>")
            i += 1
            continue
        if stripped.startswith("|") and i + 1 < n and re.match(r"^\s*\|?\s*:?-{2,}", lines[i + 1]):
            head = split_row(stripped)
            i += 2
            rows = []
            while i < n and lines[i].strip().startswith("|"):
                rows.append(split_row(lines[i]))
                i += 1
            t = ["<table class='md'><thead><tr>", *(f"<th>{inline(c)}</th>" for c in head), "</tr></thead><tbody>"]
            for r in rows:
                t.append("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in r) + "</tr>")
            t.append("</tbody></table>")
            out.append("".join(t))
            continue
        if stripped.startswith(">"):
            body = []
            while i < n and lines[i].strip().startswith(">"):
                body.append(lines[i].strip()[1:].strip())
                i += 1
            out.append(f"<blockquote>{convert(chr(10).join(body))}</blockquote>")
            continue
        if LIST_ITEM.match(line):
            block = []
            while i < n and (LIST_ITEM.match(lines[i]) or (lines[i].startswith("  ") and lines[i].strip())
                             or (not lines[i].strip() and i + 1 < n and (LIST_ITEM.match(lines[i + 1]) or lines[i + 1].startswith("  ")))):
                block.append(lines[i])
                i += 1
            out.append(render_list(block))
            continue
        para = [stripped]
        i += 1
        while i < n and lines[i].strip() and not re.match(r"^(#{1,6}\s|```|\||>|(-{3,})$)", lines[i].strip()) and not LIST_ITEM.match(lines[i]):
            para.append(lines[i].strip())
            i += 1
        out.append(f"<p>{inline(' '.join(para))}</p>")
    return "\n".join(out)


def render_list(block):
    items = []  # (indent, ordered, text lines)
    for line in block:
        m = LIST_ITEM.match(line)
        if m:
            items.append([len(m.group(1)), m.group(2)[0].isdigit(), [m.group(3)]])
        elif items and line.strip():
            items[-1][2].append(line.strip())

    def build(start, indent):
        ordered = items[start][1]
        html_ = [f"<{'ol' if ordered else 'ul'}>"]
        j = start
        while j < len(items) and items[j][0] >= indent:
            if items[j][0] > indent:
                sub, j = build(j, items[j][0])
                html_[-1] = html_[-1][:-5] + sub + "</li>"
                continue
            html_.append(f"<li>{inline(' '.join(items[j][2]))}</li>")
            j += 1
        html_.append(f"</{'ol' if ordered else 'ul'}>")
        return "".join(html_), j

    out, j = [], 0
    while j < len(items):
        s, j = build(j, items[j][0])
        out.append(s)
    return "".join(out)
