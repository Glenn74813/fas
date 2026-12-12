import { HELP } from './help'
import type { NavItem } from './nav'
import { SCREEN_TABS } from './searchTabs.gen'
import type { SettingInfo } from './settingSchema'

/** One thing the header search can open: a screen or a tab in it, a how-to on a screen, or a setting. */
export interface SearchHit {
  kind: 'Screens' | 'How to' | 'Settings'
  label: string
  /** Where it is, shown under the label (menu section, screen or settings group). */
  detail: string
  /** The address opened when the hit is chosen. */
  to: string
  score: number
}

const norm = (s: string) => s.toLowerCase().replace(/\*\*/g, '')

/**
 * Scores a text against the typed words: every word must appear; a match at the start of the label or of a word in it
 * counts most, so "jour" finds Journal entries before screens that only mention journals in their help.
 */
function score(words: string[], label: string, rest: string): number {
  const l = norm(label)
  const all = `${l} ${norm(rest)}`
  let total = 0
  for (const w of words) {
    if (!all.includes(w)) return 0
    if (l.startsWith(w)) total += 6
    else if (l.includes(` ${w}`)) total += 4
    else if (l.includes(w)) total += 3
    else total += 1
  }
  return total
}

/**
 * Searches the screens the user can open (with their help: purpose and tasks) and, when given, the settings catalog.
 * Only screens in `screens` are searched, so nothing the user cannot open is offered.
 */
export function searchAll(query: string, screens: NavItem[], settings: SettingInfo[] = [], limit = 12): SearchHit[] {
  const words = norm(query).trim().split(/\s+/).filter(Boolean)
  if (words.length === 0) return []
  const hits: SearchHit[] = []
  for (const s of screens) {
    const help = HELP[s.path]
    const sc = score(words, s.label, `${s.group} ${help?.purpose ?? ''}`)
    if (sc) hits.push({ kind: 'Screens', label: s.label, detail: s.group, to: s.path, score: sc + 2 })
    // tabs inside the screen (e.g. Ledgers > Trial balance) open that tab directly
    for (const t of SCREEN_TABS[s.path] ?? []) {
      const tc = score(words, t.label, s.label)
      if (tc) hits.push({ kind: 'Screens', label: t.label, detail: `${s.label} · ${s.group}`, to: `${s.path}?tab=${t.tab}`, score: tc + 3 })
    }
    for (const t of help?.tasks ?? []) {
      const tc = score(words, t.title, s.label)
      if (tc) hits.push({ kind: 'How to', label: t.title.replace(/\*\*/g, ''), detail: s.label, to: s.path, score: tc })
    }
  }
  for (const s of settings) {
    const sc = score(words, s.title, `${s.groupLabel} ${s.description} ${s.legalBasis}`)
    if (sc) hits.push({ kind: 'Settings', label: s.title, detail: `Settings · ${s.groupLabel}`,
      to: `/configuration?group=${encodeURIComponent(s.group)}&q=${encodeURIComponent(s.title)}`, score: sc })
  }
  const order = { Screens: 0, 'How to': 1, Settings: 2 }
  // best first, at most `limit`, then listed by kind so the groups in the list stay together
  return hits.sort((a, b) => b.score - a.score).slice(0, limit)
    .sort((a, b) => order[a.kind] - order[b.kind] || b.score - a.score)
}
