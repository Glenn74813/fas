import { ACCOUNTS } from './AccountField'
import type { AccountRule } from './AccountField'

/** Settings whose values hold account codes (TOR 1.10): reading and writing the account parts of a value. */
export type AccountSlot = { field: string; kind: string }

/** What each account part of a setting is called on screen. */
export const SLOT_LABELS: Record<string, string> = {
  dueFromBranches: "Due from branches (the head office's account)",
  dueToHeadOffice: "Due to head office (each branch's account)",
  excludedAccounts: 'Accounts petty cash may not be charged to',
  investing: 'Investing income and expenses (accounts or groups)',
  financing: 'Financing income and expenses (accounts or groups)',
  PS: 'Personnel services (account groups)',
  MOOE: 'Maintenance and other operating expenses (account groups)',
  CO: 'Capital outlay (account groups)',
}

/** Detail accounts for single accounts and lists; any account (groups too) where summaries or prefixes are allowed. */
export function slotRule(kind: string): AccountRule {
  return kind === 'SUMMARY_ACCOUNTS' || kind === 'PREFIXES' ? ACCOUNTS.report : ACCOUNTS.entry
}

export function parseValue(value: string): unknown {
  try {
    return JSON.parse(value)
  } catch {
    return undefined
  }
}

/** The codes one part of a setting holds. */
export function slotCodes(value: string, slot: AccountSlot): string[] {
  if (slot.field === '') {
    if (slot.kind === 'ACCOUNT') return value.trim() ? [value.trim()] : []
    const list = parseValue(value)
    return Array.isArray(list) ? list.map(String) : []
  }
  const obj = parseValue(value)
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) return []
  const v = (obj as Record<string, unknown>)[slot.field]
  return Array.isArray(v) ? v.map(String) : typeof v === 'string' && v ? [v] : []
}

/** The value with one part replaced by {@code codes}; other parts of a JSON value are kept. */
export function withSlot(value: string, slot: AccountSlot, codes: string[]): string {
  if (slot.field === '') return slot.kind === 'ACCOUNT' ? (codes[0] ?? '') : JSON.stringify(codes)
  const parsed = parseValue(value)
  const obj = parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? { ...(parsed as Record<string, unknown>) } : {}
  obj[slot.field] = slot.kind === 'ACCOUNT' ? (codes[0] ?? '') : codes
  return JSON.stringify(obj)
}

