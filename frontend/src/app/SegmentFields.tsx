import { MenuItem, Stack, Typography } from '@mui/material'
import { useQueries, useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { PickField } from './PickField'

/** An administrator-defined segment of the accounting string (TOR 3.1). */
export interface CoaSegment {
  id: string
  code: string
  name: string
  description: string | null
  seq: number
  minLength: number
  maxLength: number
  required: boolean
  validFrom: string
  validTo: string | null
  requestedBy: string | null
  requestedAt: string | null
  approvedBy: string | null
  approvedAt: string | null
  valueCount: number
}

/** One value on a segment's list (TOR 3.6). */
export interface CoaSegmentValue {
  id: string
  segmentCode: string
  code: string
  name: string
  description: string | null
  parentCode: string | null
  validFrom: string
  validTo: string | null
  requestedBy: string | null
  approvedBy: string | null
  approvedAt: string | null
}

/** Whether something valid from/to is in force on a date (ISO strings compare as dates). */
export function inForce(x: { validFrom: string; validTo: string | null }, date: string): boolean {
  return x.validFrom <= date && (x.validTo === null || x.validTo >= date)
}

/** "Program: AA1 · Title; Game: LOTTO · Lotto" from segment values, with names where known. */
export function segmentText(values: Record<string, string> | null | undefined, segments: CoaSegment[], names: Map<string, string>): string {
  if (!values) return ''
  return Object.entries(values)
    .map(([seg, v]) => {
      const s = segments.find((x) => x.code === seg)
      const n = names.get(`${seg}/${v}`)
      return `${s?.name ?? seg}: ${v}${n ? ` · ${n}` : ''}`
    })
    .join('; ')
}

/** The segments in force on a date and the value lists offered at entry. */
export function useSegments(date: string) {
  const segments = useQuery({ queryKey: ['coa-segments'], retry: false, queryFn: () => api<CoaSegment[]>('/api/v1/accounting/coa/segments') })
  const active = (segments.data ?? []).filter((s) => inForce(s, date))
  const values = useQueries({
    queries: active.map((s) => ({
      queryKey: ['coa-segment-values', s.code, date],
      queryFn: () => api<CoaSegmentValue[]>(`/api/v1/accounting/coa/segments/${encodeURIComponent(s.code)}/values?asOf=${date}`),
    })),
  })
  const names = new Map<string, string>()
  values.forEach((q) => (q.data ?? []).forEach((v) => names.set(`${v.segmentCode}/${v.code}`, v.name)))
  return { all: segments.data ?? [], active, values: active.map((_, i) => values[i]?.data ?? []), names }
}

/** One select per segment in force, each limited to its approved list of values (TOR 3.6). */
export function SegmentFields({ date, value, onChange, line }: {
  date: string
  value: Record<string, string>
  onChange: (v: Record<string, string>) => void
  line: number
}) {
  const { active, values } = useSegments(date)
  if (active.length === 0) return null
  return (
    <Stack sx={{ gap: 0.5, minWidth: 180 }}>
      {active.map((s, i) => (
        <PickField key={s.code} size="small" label={s.name} value={value[s.code] ?? ''} required={s.required}
          slotProps={{ htmlInput: { 'aria-label': `${s.name} of line ${line}` } }}
          onChange={(e) => {
            const next = { ...value }
            if (e.target.value) next[s.code] = e.target.value
            else delete next[s.code]
            onChange(next)
          }}>
          <MenuItem value="">— none —</MenuItem>
          {(values[i] ?? []).map((v) => <MenuItem key={v.code} value={v.code}>{v.code} · {v.name}</MenuItem>)}
        </PickField>
      ))}
    </Stack>
  )
}

/** The segment values of a saved line, with names. */
export function SegmentText({ values, date }: { values: Record<string, string> | null | undefined; date: string }) {
  const { all, names } = useSegments(date)
  const text = segmentText(values, all, names)
  return text ? <Typography variant="caption" color="text.secondary" component="div">{text}</Typography> : null
}
