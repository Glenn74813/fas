import { Alert, MenuItem, Stack } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import type { ReactNode } from 'react'
import { api } from '../api/client'
import { isBranchUser } from './offices'
import { PickField } from './PickField'
import { useSession } from './session'

interface Dimension { code: string; name: string }
interface DimensionValue { id: string; code: string; name: string }

export type ReportBasis = 'REPORT_DATE' | 'CURRENT'

/**
 * "Report by" (TOR 1.2, 1.4): run a report for all offices, or for those under one sector, department, division, area,
 * region or branch, grouped as the structure stood on the report's date (the default) or as it stands now. Returns
 * the filter fields, the chosen unit's ID (empty for all offices) and the query parameters to add
 * ({@code dimensionUnitId}, {@code dimensionAsOf}).
 *
 * @param reportDate the report's date (yyyy-mm-dd), so the units offered are those that stood then; today when absent
 * @param unitWord what the screen calls the units, e.g. 'financial units' on journal entries; 'offices' by default
 */
export function useReportBy(reportDate?: string, unitWord = 'offices'): { field: ReactNode; unitId: string; basis: ReportBasis; param: string; params: Record<string, string> } {
  const branch = isBranchUser(useSession())
  const dims = useQuery({ queryKey: ['org-dimensions'], queryFn: () => api<Dimension[]>('/api/v1/org/dimensions') })
  const [dimension, setDimension] = useState('')
  const [unitId, setUnitId] = useState('')
  const [basis, setBasis] = useState<ReportBasis>('REPORT_DATE')
  const asOf = basis === 'REPORT_DATE' && reportDate && /^\d{4}-\d{2}-\d{2}$/.test(reportDate) ? reportDate : ''
  const values = useQuery({ queryKey: ['org-dimension-values', dimension, asOf], enabled: !!dimension,
    queryFn: () => api<DimensionValue[]>(`/api/v1/org/dimensions/${dimension}/values${asOf ? `?asOf=${asOf}` : ''}`) })
  const name = (dims.data ?? []).find((d) => d.code === dimension)?.name ?? ''
  const field = (
    <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
      <PickField label="Report by" value={dimension} onChange={(e) => { setDimension(e.target.value); setUnitId('') }} sx={{ minWidth: 170 }}>
        {/* the server limits a branch user's report to their offices (Inc 167) */}
        <MenuItem value="">{branch ? `All your ${unitWord}` : `All ${unitWord}`}</MenuItem>
        {(dims.data ?? []).map((d) => <MenuItem key={d.code} value={d.code}>{d.name}</MenuItem>)}
      </PickField>
      {dimension && (
        <PickField label={name} value={unitId} onChange={(e) => setUnitId(e.target.value)} sx={{ minWidth: 240 }}>
          {(values.data ?? []).map((v) => <MenuItem key={v.id} value={v.id}>{v.name}</MenuItem>)}
        </PickField>
      )}
      {dimension && (
        <PickField label={`${unitWord.charAt(0).toUpperCase()}${unitWord.slice(1)} grouped as`} value={basis} onChange={(e) => setBasis(e.target.value as ReportBasis)} sx={{ minWidth: 260 }}>
          <MenuItem value="REPORT_DATE">The structure stood on the report date</MenuItem>
          <MenuItem value="CURRENT">The structure stands now</MenuItem>
        </PickField>
      )}
    </Stack>
  )
  return { field, unitId, basis, param: unitId ? `&dimensionUnitId=${unitId}&dimensionAsOf=${basis}` : '',
    params: unitId ? { dimensionUnitId: unitId, dimensionAsOf: basis } : {} }
}

/** Which offices a report covers, as its heading names them (empty for all offices: nothing shown). */
export function CoverageNote({ coverage }: { coverage?: string | null }) {
  if (!coverage) return null
  return <Alert severity="info" variant="outlined" sx={{ mb: 1.5 }}>Covering {coverage}</Alert>
}
