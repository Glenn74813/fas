import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import type { Ref, UnitNode } from '../api/types'

// Names, not codes, on screen (TOR 2.1.10): look up the name of a fund or office kept on a record by its code.

/** Fund names by code; the code itself when the fund is unknown. */
export function useFundNames(): (code: string | null | undefined) => string {
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds'), staleTime: 60_000 })
  const names = new Map((funds.data ?? []).map((f) => [f.code, f.name]))
  return (code) => (code ? names.get(code) ?? code : '')
}

/** Office names by code (the structure as it stands today); the code itself when the office is unknown. */
export function useOfficeNames(enabled = true): (code: string | null | undefined) => string {
  const units = useQuery({ queryKey: ['org-units', 'today'], enabled, queryFn: () => api<UnitNode[]>('/api/v1/org/units'), staleTime: 60_000 })
  const names = new Map((units.data ?? []).map((u) => [u.code, u.name]))
  return (code) => (code ? names.get(code) ?? code : '')
}
