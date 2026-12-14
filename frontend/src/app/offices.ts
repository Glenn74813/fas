import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import type { MyOffice, UnitNode } from '../api/types'
import { useSession } from './session'

// Where the signed-in user works (Inc 167). A branch user's grants are limited to their offices: the server already
// refuses anything outside them, so the screens offer only those offices and default to the user's only one.

interface Where {
  headOffice: boolean
  offices: MyOffice[]
}

/** True when office pickers should offer only the user's own offices. */
export function isBranchUser({ headOffice, offices }: Where): boolean {
  return !headOffice && offices.length > 0
}

/** The user's offices, one per unit (a unit granted for two funds counts once). */
function distinctUnits(offices: MyOffice[]): MyOffice[] {
  const byId = new Map<string, MyOffice>()
  for (const o of offices) {
    const seen = byId.get(o.id)
    if (!seen || (o.includeDescendants && !seen.includeDescendants)) byId.set(o.id, o)
  }
  return [...byId.values()]
}

/** The header's "where": "Head office", the office's name, or the first office and "+n"; `title` lists them all. */
export function officeLabel(where: Where): { label: string; title: string } | null {
  if (where.headOffice) return { label: 'Head office', title: 'Head office: all offices' }
  const units = distinctUnits(where.offices)
  if (units.length === 0) return null
  const label = units.length === 1 ? units[0]!.name : `${units[0]!.name} +${units.length - 1}`
  const title = where.offices.map((o) => (o.fundCode ? `${o.name} (fund ${o.fundCode})` : o.name)).join(', ')
  return { label, title }
}

/** The offices a picker offers: every office for head office; for a branch user their offices and, where the grant includes them, the offices below. */
export function scopeUnits(units: UnitNode[], where: Where): UnitNode[] {
  if (!isBranchUser(where)) return units
  const children = new Map<string, UnitNode[]>()
  for (const u of units) {
    if (u.parentId) children.set(u.parentId, [...(children.get(u.parentId) ?? []), u])
  }
  const reach = new Set<string>()
  const add = (id: string, below: boolean) => {
    if (reach.has(id)) return
    reach.add(id)
    if (below) (children.get(id) ?? []).forEach((c) => add(c.id, true))
  }
  // grants with offices below first, so a grant naming the same unit alone does not stop the walk
  const ordered = [...where.offices].sort((a, b) => Number(b.includeDescendants) - Number(a.includeDescendants))
  ordered.forEach((o) => add(o.id, o.includeDescendants))
  return units.filter((u) => reach.has(u.id))
}

/** The office a new record starts with: the branch user's only office; none for head office or several offices. */
export function defaultOffice(where: Where): MyOffice | null {
  if (!isBranchUser(where)) return null
  const units = distinctUnits(where.offices)
  return units.length === 1 ? units[0]! : null
}

/**
 * The offices today, for an office picker: `data` is what the user may pick (see {@link scopeUnits}), `all` every
 * office (for showing names), and `defaultId` / `defaultCode` the office a new record starts with ('' when none).
 * Drop-in for `useQuery(['org-units', 'today'])`, sharing its cache.
 */
export function useOfficeUnits() {
  const where = useSession()
  const query = useQuery({ queryKey: ['org-units', 'today'], queryFn: () => api<UnitNode[]>('/api/v1/org/units'), staleTime: 60_000 })
  const mine = defaultOffice(where)
  return {
    data: query.data ? scopeUnits(query.data, where) : undefined,
    all: query.data,
    isError: query.isError,
    isLoading: query.isLoading,
    error: query.error,
    defaultId: mine?.id ?? '',
    defaultCode: mine?.code ?? '',
  }
}
