import type { StepSpec, TierSpec, WorkflowVersion } from '../api/types'

/** One level of two routing versions side by side: each field in plain words, and whether it changed. */
export interface LevelComparison {
  stepNo: number
  left: string[] | null
  right: string[] | null
  changed: boolean[]
}

export const LEVEL_FIELDS = ['Level name', 'Who approves', 'From amount', 'Fund only', 'SLA (working hours)', 'Escalates at due time to', 'Reminder', 'Escalation tiers'] as const

export function tierText(t: TierSpec, allows: (code: string) => string): string {
  const who = t.targetUserId ? (t.targetUserName ?? 'a named person') : t.targetPermission ? allows(t.targetPermission) : 'nobody'
  const what = t.action === 'REASSIGN' ? 'reassign to' : 'notify'
  return `after ${t.afterHours} h ${what} ${who}${t.repeatHours ? `, again every ${t.repeatHours} h` : ''}`
}

export function levelCells(s: StepSpec, allows: (code: string) => string): string[] {
  return [
    s.name,
    allows(s.approverPermission),
    s.minAmount == null ? 'any' : Number(s.minAmount).toLocaleString('en-PH', { minimumFractionDigits: 2 }),
    s.fundCode ?? 'all',
    s.slaHours ? `${s.slaHours}` : '—',
    s.escalationPermission ? allows(s.escalationPermission) : '—',
    s.reminderPercent ? `at ${s.reminderPercent}% of the SLA` : '—',
    (s.tiers ?? []).length === 0 ? '—' : (s.tiers ?? []).map((t) => `${t.tierNo}: ${tierText(t, allows)}`).join('; '),
  ]
}

/** Compares two versions level by level (a level present in one only shows as added or removed). */
export function compareVersions(left: WorkflowVersion, right: WorkflowVersion, allows: (code: string) => string = (c) => c): LevelComparison[] {
  const n = Math.max(left.steps.length, right.steps.length)
  const out: LevelComparison[] = []
  for (let i = 1; i <= n; i++) {
    const l = left.steps.find((s) => s.stepNo === i)
    const r = right.steps.find((s) => s.stepNo === i)
    const lc = l ? levelCells(l, allows) : null
    const rc = r ? levelCells(r, allows) : null
    out.push({ stepNo: i, left: lc, right: rc, changed: LEVEL_FIELDS.map((_, k) => (lc?.[k] ?? null) !== (rc?.[k] ?? null)) })
  }
  return out
}
