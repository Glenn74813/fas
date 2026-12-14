/** Two versions of a template compared by the backend (TOR 1.22): describing fields and the text line by line. */
export interface VersionComparison {
  left: string
  right: string
  fields: { field: string; left: string; right: string; changed: boolean }[]
  lines: DiffLine[]
  added: number
  removed: number
  approximate: boolean
}

export interface DiffLine { change: 'SAME' | 'ADDED' | 'REMOVED'; leftNo: number | null; rightNo: number | null; text: string }

/** One row of the side-by-side view: the left line, the right line, or both. */
export interface SideRow { left: DiffLine | null; right: DiffLine | null }

/** Pairs removed lines with the added lines that follow them, so a changed line shows next to its replacement. */
export function sideBySide(lines: DiffLine[]): SideRow[] {
  const out: SideRow[] = []
  let i = 0
  while (i < lines.length) {
    const l = lines[i]!
    if (l.change === 'SAME') { out.push({ left: l, right: l }); i++; continue }
    const removed: DiffLine[] = []
    const added: DiffLine[] = []
    while (i < lines.length && lines[i]!.change !== 'SAME') {
      const x = lines[i]!
      if (x.change === 'REMOVED') removed.push(x)
      else added.push(x)
      i++
    }
    for (let k = 0; k < Math.max(removed.length, added.length); k++) out.push({ left: removed[k] ?? null, right: added[k] ?? null })
  }
  return out
}

/** Hides long runs of unchanged lines, keeping `context` lines around each change; null marks a hidden run. */
export function collapse<T extends { left: DiffLine | null; right: DiffLine | null } | DiffLine>(rows: T[], isSame: (r: T) => boolean, context = 3): (T | null)[] {
  const keep = rows.map(() => false)
  rows.forEach((r, i) => {
    if (!isSame(r)) for (let k = Math.max(0, i - context); k <= Math.min(rows.length - 1, i + context); k++) keep[k] = true
  })
  if (!keep.some(Boolean)) return rows.length <= context * 2 ? rows : [...rows.slice(0, context), null]
  const out: (T | null)[] = []
  rows.forEach((r, i) => {
    if (keep[i]) out.push(r)
    else if (out[out.length - 1] !== null) out.push(null)
  })
  return out
}

/** Status of a template version in plain words. */
export const VERSION_STATUS: Record<string, { label: string; color: 'default' | 'success' | 'warning' | 'error' | 'info' }> = {
  PENDING: { label: 'Waiting for approval', color: 'warning' },
  PENDING_APPROVAL: { label: 'Waiting for approval', color: 'warning' },
  APPROVED: { label: 'In force', color: 'success' },
  SCHEDULED: { label: 'Scheduled', color: 'info' },
  SUPERSEDED: { label: 'Superseded', color: 'default' },
  REJECTED: { label: 'Disapproved', color: 'error' },
  RETIRED: { label: 'Retired', color: 'default' },
  WITHDRAWN: { label: 'Withdrawn', color: 'default' },
}
