"""BIR Forms 2307 and 2306, January 2018 (ENCS), as exact and clear copies for the FAS document templates.

The page is the BIR's own form, taken from its PDF (docs/bir-forms, downloaded from bir-cdn.bir.gov.ph) as a drawing (SVG),
so it prints sharp at any size.
The certificate's data is printed over the form's boxes, at positions measured on the form at 100 dpi.
Digits go one per cell in the boxes for dates, TINs and ZIP codes. Writes BIR_2307.html and BIR_2306.html in
docs/samples/coa-templates.

    python3 docs/phase0/tools/bir_forms.py        (from the repository root; needs pdftocairo)
"""
import os, re, subprocess

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
OUT = os.path.join(ROOT, 'docs', 'samples', 'coa-templates')
HEIGHT_MM = 274.0      # the printed form fits an A4, legal or long bond page within 10 mm margins
SCALE = 2.0            # render pixels (200 dpi) per measured pixel (100 dpi)
FONT = 3.0             # mm, data in the boxes


class Form:
    def __init__(self, pdf, cls, crop):
        """crop: the page on the 200 dpi render (frame, header and the BIR's note below it)."""
        global CROP
        CROP = crop
        # the BIR's page as a drawing (lines and letters, not a picture of them), so it prints sharp at any size
        svg = subprocess.run(['pdftocairo', '-svg', '-f', '1', '-l', '1', pdf, '-'], check=True, capture_output=True, text=True).stdout
        svg = svg[svg.index('<svg'):]
        svg = re.sub(r'-?\d+\.\d{3,}', lambda m: ('%.2f' % float(m.group(0))).rstrip('0').rstrip('.'), svg)
        svg = re.sub(r'>\s+<', '><', svg).strip()
        pt = 72 / 200.0                                     # points per pixel of the 200 dpi measure
        box = '%.2f %.2f %.2f %.2f' % (crop[0] * pt, crop[1] * pt, (crop[2] - crop[0]) * pt, (crop[3] - crop[1]) * pt)
        svg = re.sub(r'<svg([^>]*?)\swidth="[^"]*"\sheight="[^"]*"\sviewBox="[^"]*"', r'<svg\1 viewBox="%s" preserveAspectRatio="none"' % box, svg, count=1)
        svg = svg.replace('id="', 'id="%s-' % cls).replace('href="#', 'href="#%s-' % cls).replace('url(#', 'url(#%s-' % cls)
        self.svg = svg
        self.cw, self.ch = crop[2] - crop[0], crop[3] - crop[1]
        self.width_mm = HEIGHT_MM * self.cw / self.ch
        self.mm = self.width_mm / self.cw * SCALE           # millimetres per measured pixel
        self.cls, self.parts = cls, []

    def X(self, x):
        return x * SCALE - CROP[0]

    def Y(self, y):
        return y * SCALE - CROP[1]

    def pos(self, x0, y0, x1, y1):
        return 'left:%.3f%%;top:%.3f%%;width:%.3f%%;height:%.3f%%' % (self.X(x0) / self.cw * 100, self.Y(y0) / self.ch * 100,
                                                                   (x1 - x0) * SCALE / self.cw * 100, (y1 - y0) * SCALE / self.ch * 100)

    def text(self, x0, y0, x1, y1, expr, align='left', kind='t'):
        just = {'left': 'flex-start', 'center': 'center', 'right': 'flex-end'}[align]
        # data-fit: the box (mm), the size of its type and its font, so an entry longer than the box prints smaller or on two lines
        fit = '' if kind == 'copy' else ' data-fit="%.1f,%.1f,%.2f,%s"' % ((x1 - x0) * self.mm, (y1 - y0) * self.mm, FONT * (0.85 if kind == 's' else 1),
                                                                         'a' if kind == 's' else 'c')
        self.parts.append('<span class="f %s"%s style="%s;justify-content:%s">%s</span>' % (kind, fit, self.pos(x0, y0, x1, y1), just, expr))

    def cells(self, x0, y0, x1, y1, n, expr):
        """Digits one per cell: the box is n cells wide; each character takes one cell's width."""
        cell = (x1 - x0) * self.mm / n
        ls = cell - 0.6 * FONT                                # Courier advance is 0.6 em
        self.parts.append('<span class="f c" style="%s;letter-spacing:%.3fmm;padding-left:%.3fmm">%s</span>'
                          % (self.pos(x0, y0, x1, y1), ls, ls / 2, expr))

    def date(self, boxes, prefix):
        (m0, m1), (d0, d1), (y0_, y1_) = boxes[0]
        top, bottom = boxes[1]
        self.cells(m0, top, m1, bottom, 2, '{{%sMonth}}' % prefix)
        self.cells(d0, top, d1, bottom, 2, '{{%sDay}}' % prefix)
        self.cells(y0_, top, y1_, bottom, 4, '{{%sYyyy}}' % prefix)

    def tin(self, groups, top, bottom, who):
        for (x0, x1), k, n in zip(groups, ['Tin1', 'Tin2', 'Tin3', 'Branch'], [3, 3, 3, 5]):
            self.cells(x0, top, x1, bottom, n, '{{%s%s}}' % (who, k))

    def rows(self, x0, y0, x1, row_px, cols, section, fields):
        widths = ''.join('<col style="width:%.3f%%">' % ((b - a) / (x1 - x0) * 100) for a, b in zip(cols, cols[1:]))
        cells = ''.join('<td class="%s" data-fit="%.1f,%.1f,%.2f,c">{{%s}}</td>'
                        % ('' if f == 'description' else 'c' if f == 'atc' else 'n', (b - a) * self.mm, row_px * self.mm, FONT * 0.8, f)
                        for f, a, b in zip(fields, cols, cols[1:]))
        self.parts.append('<div class="g" style="left:%.3f%%;top:%.3f%%;width:%.3f%%"><table><colgroup>%s</colgroup>'
                          '{{#%s}}<tr style="height:%.3fmm">%s</tr>{{/%s}}</table></div>'
                          % (self.X(x0) / self.cw * 100, self.Y(y0) / self.ch * 100, (x1 - x0) * SCALE / self.cw * 100, widths, section,
                             row_px * self.mm, cells, section))

    def html(self, title):
        c = self.cls
        return f'''<style>
  .{c} {{ position: relative; width: {self.width_mm:.2f}mm; height: {HEIGHT_MM}mm; margin: 0 auto; color: #000; }}
  .{c} > svg {{ position: absolute; left: 0; top: 0; width: 100%; height: 100%; }}
  .{c} .f {{ position: absolute; display: flex; align-items: center; overflow: visible; white-space: nowrap; box-sizing: border-box;
    font-family: "Courier New", monospace; font-weight: bold; font-size: {FONT}mm; padding: 0 0.8mm; }}
  .{c} .f.c {{ padding-right: 0; }}
  .{c} .f.s {{ font-family: Arial, Helvetica, sans-serif; font-size: {FONT * 0.85:.2f}mm; }}
  .{c} .f.copy {{ font-family: Arial, Helvetica, sans-serif; font-weight: normal; font-size: 2mm; }}
  .{c} .g {{ position: absolute; }}
  .{c} .g table {{ width: 100%; border-collapse: collapse; table-layout: fixed; }}
  .{c} .g td {{ padding: 0 0.8mm; overflow: visible; white-space: nowrap; vertical-align: middle; font-family: "Courier New", monospace;
    font-size: {FONT * 0.8:.2f}mm; }}
  .{c} .g td.n {{ text-align: right; }} .{c} .g td.c {{ text-align: center; }}
</style>
<div class="{c}">
  ''' + self.svg.replace('<svg', '<svg role="img" aria-label="%s"' % title, 1) + '\n  ' + '\n  '.join(self.parts) + '\n</div>\n'


SIGNATORY = '{{signatoryName}}{{#signatoryTitle}} · {{signatoryTitle}}{{/signatoryTitle}}{{#signatoryTin}} · TIN {{signatoryTin}}{{/signatoryTin}}'
COPY = '{{copyLabel}} · printed {{printedAt}} by {{printedBy}}'

# ---------------- BIR Form 2307, January 2018 (ENCS) ----------------
f = Form(os.path.join(ROOT, 'docs', 'bir-forms', 'BIR-2307-Jan2018-ENCS.pdf'), 'f2307', (30, 20, 1680, 2470))
f.date((((211, 248), (248, 283), (283, 357)), (148, 170)), 'from')
f.date((((555, 591), (591, 627), (627, 700)), (148, 170)), 'to')
TIN = [(287, 341), (360, 413), (432, 485), (503, 605)]
f.tin(TIN, 190, 212, 'payee')
f.text(49, 228, 820, 250, '{{payeeName}}')
f.text(49, 267, 744, 289, '{{payeeAddress}}')
f.cells(752, 267, 821, 289, 4, '{{payeeZip}}')
f.text(49, 306, 820, 329, '{{payeeForeignAddress}}')
f.tin(TIN, 350, 373, 'payor')
f.text(49, 389, 820, 410, '{{payorName}}')
f.text(49, 428, 744, 450, '{{payorAddress}}')
f.cells(752, 428, 821, 450, 4, '{{payorZip}}')
cols = [25, 245, 305, 405, 508, 608, 708, 828]
fields = ['description', 'atc', 'month1', 'month2', 'month3', 'total', 'taxWithheld']
f.rows(25, 507, 828, 19, cols, 'expanded', fields)
f.rows(25, 697, 828, 19, cols, 'expandedTotalRow', fields)
f.rows(25, 742, 828, 19, cols, 'business', fields)
f.rows(25, 932, 828, 19, cols, 'businessTotalRow', fields)
f.text(60, 1016, 790, 1040, SIGNATORY, 'center', 's')
f.text(560, 1212, 828, 1226, COPY, 'right', 'copy')
open(os.path.join(OUT, 'BIR_2307.html'), 'w').write(f.html('BIR Form No. 2307 (January 2018 ENCS), Certificate of Creditable Tax Withheld at Source'))

# ---------------- BIR Form 2306, January 2018 (ENCS) ----------------
f = Form(os.path.join(ROOT, 'docs', 'bir-forms', 'BIR-2306-Jan2018-ENCS.pdf'), 'f2306', (30, 20, 1680, 2596))
f.date((((205, 243), (243, 279), (279, 351)), (148, 170)), 'from')
f.date((((551, 589), (589, 625), (625, 698)), (148, 170)), 'to')
TIN = [(279, 333), (352, 405), (424, 479), (497, 598)]
f.tin(TIN, 189, 212, 'payee')
f.text(49, 227, 820, 250, '{{payeeName}}')
f.text(49, 266, 744, 288, '{{payeeAddress}}')
f.cells(752, 266, 821, 288, 4, '{{payeeZip}}')
f.text(49, 305, 642, 328, '{{payeeForeignAddress}}')
f.text(651, 305, 820, 328, '{{payeeIcrNo}}')
f.tin(TIN, 350, 372, 'payor')
f.text(49, 387, 820, 409, '{{payorName}}')
f.text(49, 427, 744, 449, '{{payorAddress}}')
f.cells(752, 427, 821, 449, 4, '{{payorZip}}')
cols = [25, 365, 468, 648, 828]
fields = ['description', 'atc', 'total', 'taxWithheld']
f.rows(25, 485, 828, 18, cols, 'finals', fields)
f.rows(25, 665, 828, 18, cols, 'finalsTotalRow', fields)
f.text(40, 744, 660, 768, SIGNATORY, 'center', 's')
f.text(560, 1280, 828, 1294, COPY, 'right', 'copy')
open(os.path.join(OUT, 'BIR_2306.html'), 'w').write(f.html('BIR Form No. 2306 (January 2018 ENCS), Certificate of Final Tax Withheld at Source'))
print('ok')
