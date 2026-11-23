"""Semi-expendable property forms of COA Circular 2022-004 (Annexes A.5, A.9 and A.10) as exact copies for the FAS
document templates: the Inventory Transfer Report (ITR), the Report of Lost, Stolen, Damaged or Destroyed
Semi-expendable Property (RLSDDSP) and the Inventory and Inspection Report of Unserviceable Semi-expendable Property
(IIRUSP).

COA issues these forms only as a scan (docs/references/COA_C2022-004_AnnexesA1-A10*.pdf), so the page is the scan
itself, rendered at its own 200 dpi and cropped to the form (the initials of the signing officials under it are left
out). The document's data is printed over the form's lines and boxes, at positions measured on that 200 dpi render
(the table lines were found by scanning the image for long dark runs). Writes INVENTORY_TRANSFER_REPORT.html,
RLSDDSP.html and IIRUSP.html in docs/samples/coa-templates.

    python3 docs/phase0/tools/annex_forms.py        (from the repository root; needs pdftoppm and Pillow)
"""
import base64, glob, io, os, subprocess, tempfile
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
OUT = os.path.join(ROOT, 'docs', 'samples', 'coa-templates')
PDF = glob.glob(os.path.join(ROOT, 'docs', 'references', 'COA_C2022-004_AnnexesA1-A10*.pdf'))[0]
FONT = 2.6           # mm, data on the form
COPY = '{{copyLabel}} · printed {{printedAt}} by {{printedBy}}'


class Form:
    def __init__(self, page, cls, crop, width_mm):
        """page: the PDF page; crop: the form on the 200 dpi render; width_mm: the printed width of the crop."""
        tmp = tempfile.mkdtemp()
        subprocess.run(['pdftoppm', '-r', '200', '-gray', '-png', '-f', str(page), '-l', str(page), PDF, os.path.join(tmp, 'r')], check=True)
        im = Image.open(glob.glob(os.path.join(tmp, 'r-*.png'))[0]).convert('L').crop(crop)
        b = io.BytesIO(); im.point(lambda v: 255 if v > 165 else 0).convert('1').save(b, 'PNG', optimize=True)  # black on white, as scanned
        self.b64 = base64.b64encode(b.getvalue()).decode()
        self.crop = crop
        self.cw, self.ch = im.size
        self.width_mm = width_mm
        self.height_mm = width_mm * self.ch / self.cw
        self.mm = width_mm / self.cw                          # millimetres per pixel of the render
        self.cls, self.parts = cls, []

    def pos(self, x0, y0, x1, y1):
        X0, Y0 = x0 - self.crop[0], y0 - self.crop[1]
        return 'left:%.3f%%;top:%.3f%%;width:%.3f%%;height:%.3f%%' % (X0 / self.cw * 100, Y0 / self.ch * 100, (x1 - x0) / self.cw * 100,
                                                                   (y1 - y0) / self.ch * 100)

    def text(self, x0, y0, x1, y1, expr, align='left', kind=''):
        just = {'left': 'flex-start', 'center': 'center', 'right': 'flex-end'}[align]
        self.parts.append('<span class="f %s" style="%s;justify-content:%s">%s</span>' % (kind, self.pos(x0, y0, x1, y1), just, expr))

    def tick(self, x0, y0, x1, y1, flag):
        self.text(x0, y0, x1, y1, '{{#%s}}&#10003;{{/%s}}' % (flag, flag), 'center', 't')

    def lines(self, x0, y0, x1, y1, pitch, expr):
        """Text written on ruled lines: wraps from line to line, each line one ruling high."""
        self.parts.append('<span class="w" style="%s;line-height:%.3fmm">%s</span>' % (self.pos(x0, y0, x1, y1), pitch * self.mm, expr))

    def rows(self, cols, top, pitch, section, fields):
        """The table's rows from its first ruled line; cols are the column lines, fields one per column (None blank)."""
        x0, x1 = cols[0], cols[-1]
        widths = ''.join('<col style="width:%.3f%%">' % ((b - a) / (x1 - x0) * 100) for a, b in zip(cols, cols[1:]))
        cells = ''.join('<td class="%s">%s</td>' % (kind, '' if f is None else '{{%s}}' % f) for f, kind in fields)
        self.parts.append('<div class="g" style="left:%.3f%%;top:%.3f%%;width:%.3f%%"><table><colgroup>%s</colgroup>'
                          '{{#%s}}<tr style="height:%.3fmm">%s</tr>{{/%s}}</table></div>'
                          % ((x0 - self.crop[0]) / self.cw * 100, (top - self.crop[1]) / self.ch * 100, (x1 - x0) / self.cw * 100, widths, section,
                             pitch * self.mm, cells, section))

    def html(self, title, landscape=False):
        c = self.cls
        page = '@page { size: A4 %s; }\n  ' % ('landscape' if landscape else 'portrait')
        return f'''<!-- Sample template: {title}, COA Circular 2022-004. The page is COA's own form (a scan); the data is printed over it.
     Regenerate with docs/phase0/tools/annex_forms.py. -->
<style>
  {page}.{c} {{ position: relative; width: {self.width_mm:.2f}mm; height: {self.height_mm:.2f}mm; margin: 0 auto; color: #000; }}
  .{c} > img {{ position: absolute; left: 0; top: 0; width: 100%; height: 100%; }}
  .{c} .f {{ position: absolute; display: flex; align-items: flex-end; overflow: visible; white-space: nowrap; box-sizing: border-box;
    font-family: Arial, Helvetica, sans-serif; font-size: {FONT}mm; padding: 0 0.6mm 0.3mm; }}
  .{c} .f.t {{ align-items: center; font-size: {FONT * 1.2:.2f}mm; font-weight: bold; padding: 0; }}
  .{c} .f.copy {{ font-size: 2mm; color: #333; }}
  .{c} .w {{ position: absolute; overflow: hidden; font-family: Arial, Helvetica, sans-serif; font-size: {FONT}mm; padding: 0 0.6mm; box-sizing: border-box; }}
  .{c} .g {{ position: absolute; }}
  .{c} .g table {{ width: 100%; border-collapse: collapse; table-layout: fixed; }}
  .{c} .g td {{ padding: 0 0.6mm; overflow: hidden; white-space: nowrap; vertical-align: middle; font-family: Arial, Helvetica, sans-serif;
    font-size: {FONT * 0.9:.2f}mm; }}
  .{c} .g td.n {{ text-align: right; }} .{c} .g td.c {{ text-align: center; }}
</style>
<div class="{c}">
  <img alt="{title}" src="data:image/png;base64,{self.b64}">
  ''' + '\n  '.join(self.parts) + '\n</div>\n'


T, N, C = '', 'n', 'c'

# ---------------- Annex A.5, Inventory Transfer Report (ITR) ----------------
f = Form(9, 'itr', (190, 180, 1470, 1580), 190)
f.text(336, 318, 650, 345, '{{taxpayerName}}')
f.text(1206, 322, 1446, 349, '{{fundCluster}}')
f.text(615, 368, 1000, 392, '{{fromOfficer}}')
f.text(588, 394, 1000, 416, '{{toOfficer}}')
f.text(1180, 370, 1440, 393, '{{ptrNo}}')
f.text(1160, 395, 1440, 417, '{{date}}')
f.tick(388, 466, 412, 490, 'isDonation')
f.tick(388, 492, 412, 516, 'isReassignment')
f.tick(768, 466, 792, 490, 'isRelocate')
f.tick(768, 492, 792, 516, 'isOthers')
f.text(935, 486, 1105, 509, '{{othersLabel}}')
f.rows([207, 390, 574, 715, 1088, 1256, 1443], 570, (1194 - 570) / 24, 'lines',
       [('dateAcquired', C), ('propertyNo', C), ('icsNo', C), ('description', T), ('amount', N), ('condition', T)])
f.lines(450, 1219, 1205, 1350, 26, '{{reason}}')
f.text(392, 1457, 765, 1479, '{{approvedBy}}', 'center')
f.text(392, 1508, 765, 1530, '{{approvedOn}}', 'center')
f.text(792, 1457, 1066, 1479, '{{fromOfficer}}', 'center')
f.text(1090, 1457, 1446, 1479, '{{toOfficer}}', 'center')
f.text(900, 1548, 1446, 1574, COPY, 'right', 'copy')
open(os.path.join(OUT, 'INVENTORY_TRANSFER_REPORT.html'), 'w').write(f.html('Inventory Transfer Report (ITR), Annex A.5'))

# ---------------- Annex A.9, Report of Lost, Stolen, Damaged or Destroyed Semi-expendable Property ----------------
f = Form(18, 'rlsddsp', (300, 170, 1420, 1720), 175)
f.text(456, 380, 736, 404, '{{taxpayerName}}')
f.text(515, 417, 1040, 440, '{{office}}')
f.text(527, 445, 1040, 468, '{{custodian}}')
f.text(1212, 415, 1404, 438, '{{rlsddpNo}}')
f.text(1222, 443, 1404, 466, '{{date}}')
f.tick(594, 618, 618, 642, 'isLost')
f.tick(594, 644, 618, 668, 'isStolen')
f.tick(900, 618, 924, 642, 'isDamaged')
f.tick(900, 644, 924, 668, 'isDestroyed')
f.rows([315, 521, 1043, 1406], 729, (925 - 729) / 7, 'rows', [('propertyNo', C), ('description', T), ('cost', N)])
f.lines(435, 952, 1297, 1064, 27.7, '{{circumstances}}')
f.text(410, 1188, 863, 1213, '{{custodian}}', 'center')
f.text(900, 1690, 1406, 1716, COPY, 'right', 'copy')
open(os.path.join(OUT, 'RLSDDSP.html'), 'w').write(f.html('Report of Lost, Stolen, Damaged or Destroyed Semi-expendable Property (RLSDDSP), Annex A.9'))

# ---------------- Annex A.10, Inventory and Inspection Report of Unserviceable Semi-expendable Property ----------------
f = Form(21, 'iirusp', (420, 200, 2030, 1450), 277)
f.text(1071, 296, 1433, 321, '{{asOf}}')
f.text(566, 357, 954, 382, '{{taxpayerName}}')
f.rows([436, 522, 667, 784, 846, 907, 989, 1105, 1202, 1310, 1380, 1457, 1556, 1654, 1734, 1821, 1912, 2000], 666, (1112 - 666) / 17, 'rows',
       [('acquired', C), ('description', T), ('propertyNo', C), ('quantity', N), ('unitCost', N), ('totalCost', N), ('accumulatedImpairment', N),
        ('carryingAmount', N), ('remarks', T), ('isSale', C), ('isTransfer', C), ('isDestruction', C), ('others', T), ('disposalTotal', N),
        ('appraised', N), ('orNo', C), ('saleAmount', N)])
f.text(1400, 1420, 2004, 1446, COPY, 'right', 'copy')
open(os.path.join(OUT, 'IIRUSP.html'), 'w').write(f.html('Inventory and Inspection Report of Unserviceable Semi-expendable Property (IIRUSP), Annex A.10',
                                                         landscape=True))
print('ok')
