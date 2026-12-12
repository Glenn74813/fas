// Export of what a screen shows (TOR 7.8; increment 82). Every table on the page becomes a sheet of an Excel
// workbook (or a section of a CSV file). The cells are read as the user sees them and typed here: amounts, counts and
// percentages become numbers, dates become dates, and codes stay text (so 0012 or 10101010 keep their digits).

export type ColumnKind = 'TEXT' | 'AMOUNT' | 'NUMBER' | 'PERCENT' | 'DATE'

export interface ExportColumn { label: string; kind: ColumnKind }
export interface ExportSheet { name: string; columns: ExportColumn[]; rows: (string | number | null)[][] }

export interface Cell { value: string | number | null; kind: ColumnKind }

/** Headers whose plain digit values are codes, not quantities. */
const CODE_HEADER = /(code|account|number|no\.?$|#|ref|reference|tin|id$|year|period|series|batch|check|receipt|voucher|journal|jev|or\b|dv\b)/i

const AMOUNT = /^(\()?(-|−)?\s*(?:₱|PHP\s?)?\s*(\d{1,3}(?:,\d{3})+|\d+)(\.\d+)?(\))?(?:\s*(Dr|Cr))?$/i
const PERCENT = /^(-|−)?(\d+(?:\.\d+)?)\s*%$/
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/
const US_DATE = /^(\d{2})\/(\d{2})\/(\d{4})$/

/**
 * One cell as text → its value and kind. {@code codeColumn}: the column holds codes (its header says so), so plain
 * digits are kept as text. "1,234.50 Cr" is a credit: −1234.50; "(1,234.50)" is negative.
 */
export function parseCell(raw: string, codeColumn = false): Cell {
  const text = raw.replace(/\s+/g, ' ').trim()
  if (text === '' || text === '—' || text === '-') return { value: null, kind: 'TEXT' }
  const pct = PERCENT.exec(text)
  if (pct) {
    const n = Number(pct[2]) / 100
    return { value: pct[1] ? -n : n, kind: 'PERCENT' }
  }
  if (ISO_DATE.test(text)) return { value: text, kind: 'DATE' }
  const us = US_DATE.exec(text)
  if (us) return { value: `${us[3]}-${us[1]}-${us[2]}`, kind: 'DATE' }
  const m = AMOUNT.exec(text)
  if (m) {
    const [, open, minus, whole, fraction, close, side] = m
    if (!!open !== !!close) return { value: text, kind: 'TEXT' }
    const formatted = whole!.includes(',') || !!fraction || !!open || !!side || text.includes('₱')
    if (!formatted) {
      // plain digits: a count, unless the column holds codes or the digits look like one (a leading zero, or long)
      if (codeColumn || whole!.startsWith('0') && whole!.length > 1 || whole!.length > 6) return { value: text, kind: 'TEXT' }
      const n = Number(whole)
      return { value: minus ? -n : n, kind: 'NUMBER' }
    }
    let n = Number(`${whole!.replace(/,/g, '')}${fraction ?? ''}`)
    if (open || minus) n = -n
    if (side && side.toLowerCase() === 'cr') n = -n
    return { value: n, kind: 'AMOUNT' }
  }
  return { value: text, kind: 'TEXT' }
}

/** A column's kind from its cells: the kind most of its non-empty cells have (text if none). */
export function columnKind(cells: Cell[]): ColumnKind {
  const counts = new Map<ColumnKind, number>()
  for (const c of cells) if (c.value !== null) counts.set(c.kind, (counts.get(c.kind) ?? 0) + 1)
  let best: ColumnKind = 'TEXT'
  let most = 0
  for (const [k, n] of counts) if (n > most) { best = k; most = n }
  return best
}

/** The visible text of a cell, without buttons and icons (screen-reader-only text and hidden parts are left out). */
function cellText(el: Element): string {
  const clone = el.cloneNode(true) as Element
  clone.querySelectorAll('button, svg, input, [aria-hidden="true"], .MuiTouchRipple-root').forEach((n) => n.remove())
  return (clone.textContent ?? '').trim()
}

/** A table on the page as a sheet: its header row, then its body and footer rows; colspans are padded. */
export function tableToSheet(table: HTMLTableElement, fallbackName: string): ExportSheet {
  const rows = Array.from(table.rows)
  const headRows = table.tHead ? Array.from(table.tHead.rows) : []
  const header = headRows.at(-1) ?? null
  const width = Math.max(1, ...rows.map((r) => Array.from(r.cells).reduce((s, c) => s + (c.colSpan || 1), 0)))
  const labels: string[] = []
  if (header) for (const c of Array.from(header.cells)) { labels.push(cellText(c)); for (let k = 1; k < (c.colSpan || 1); k++) labels.push('') }
  while (labels.length < width) labels.push(labels.length === 0 ? '' : '')
  const codeColumn = labels.map((l) => CODE_HEADER.test(l))
  const parsed: Cell[][] = []
  for (const r of rows) {
    if (headRows.includes(r)) continue
    const line: Cell[] = []
    for (const c of Array.from(r.cells)) {
      line.push(parseCell(cellText(c), codeColumn[line.length] ?? false))
      for (let k = 1; k < (c.colSpan || 1); k++) line.push({ value: null, kind: 'TEXT' })
    }
    if (line.every((x) => x.value === null)) continue
    while (line.length < width) line.push({ value: null, kind: 'TEXT' })
    parsed.push(line)
  }
  const columns = labels.map((label, i) => ({ label: label || (i === 0 ? '' : `Column ${i + 1}`), kind: columnKind(parsed.map((l) => l[i]!).filter(Boolean)) }))
  const name = table.getAttribute('aria-label') || table.querySelector('caption')?.textContent || fallbackName
  return { name, columns, rows: parsed.map((l) => l.map((c) => c.value)) }
}

/** Every visible table inside {@code root}, in page order, each as a sheet. */
export function collectSheets(root: ParentNode, pageTitle: string): ExportSheet[] {
  const tables = Array.from(root.querySelectorAll('table')).filter((t) => !t.closest('[aria-hidden="true"]') && t.rows.length > 0)
  return tables.map((t, i) => tableToSheet(t, tables.length > 1 ? `${pageTitle} ${i + 1}` : pageTitle)).filter((s) => s.rows.length > 0 || s.columns.some((c) => c.label))
}
