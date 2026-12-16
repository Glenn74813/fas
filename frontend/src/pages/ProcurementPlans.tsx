import { Alert, Chip, MenuItem, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { AppReport, PlanRow, PpmpReport, Ref } from '../api/types'
import { ExportMenu } from '../app/ExportMenu'
import { PickField } from '../app/PickField'
import { PrintButton } from '../app/PrintDocument'
import { ErrorAlert, formatDate, today } from '../app/components'
import { useOfficeUnits } from '../app/offices'
import { peso } from './JournalsPage'

const TYPE: Record<PlanRow['projectType'], string> = { GOODS: 'Goods', INFRASTRUCTURE: 'Infrastructure', CONSULTING: 'Consulting services' }

/** "Amendment 1, <date>: …" — the remarks with the amendment or supplemental the row comes from. */
export function planRemarks(r: Pick<PlanRow, 'planKind' | 'revisionNo' | 'approvedOn' | 'remarks'>): string {
  const d = r.approvedOn ? formatDate(r.approvedOn) : ''
  const kind = r.planKind === 'AMENDMENT' ? `Amendment ${r.revisionNo}, ${d}` : r.planKind === 'SUPPLEMENTAL' ? `Supplemental, ${d}` : ''
  const text = r.remarks ?? ''
  return kind && text ? `${kind}: ${text}` : kind || text
}

function query(year: number, asOf: string, office: string, fund: string): string {
  const q = new URLSearchParams({ year: String(year), asOf })
  if (office) q.set('office', office)
  if (fund) q.set('fund', fund)
  return q.toString()
}

/**
 * The PPMP of each office and fund and the consolidated APP as of a date (Inc 180, TOR 24.2.13, 24.3): plan rows approved
 * on or before the date, each item in its latest amendment, in the columns of the GPPB forms (placeholder layout).
 */
export function ProcurementPlans() {
  const [form, setForm] = useState<'ppmp' | 'app'>('ppmp')
  const [asOf, setAsOf] = useState(today())
  const [year, setYear] = useState(Number(today().slice(0, 4)))
  const units = useOfficeUnits()
  const [office, setOffice] = useState('')
  const [fund, setFund] = useState('')
  const funds = useQuery({ queryKey: ['funds'], queryFn: () => api<Ref[]>('/api/v1/org/funds') })
  const q = query(year, asOf, office, fund)
  const ppmp = useQuery({ queryKey: ['ppmp', q], enabled: form === 'ppmp' && !!asOf, queryFn: () => api<PpmpReport>(`/api/v1/procurement/app/ppmp?${q}`) })
  const app = useQuery({ queryKey: ['app-plan', q], enabled: form === 'app' && !!asOf, queryFn: () => api<AppReport>(`/api/v1/procurement/app/plan?${q}`) })
  const data = form === 'ppmp' ? ppmp.data : app.data
  const params: Record<string, string> = { year: String(year) }
  if (office) params.office = office
  if (fund) params.fund = fund
  const title = `${form === 'ppmp' ? 'Project Procurement Management Plan' : 'Annual Procurement Plan'} FY ${year} as of ${asOf}`
  return (
    <>
      <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap', alignItems: 'center' }}>
        <ToggleButtonGroup size="small" exclusive value={form} onChange={(_, v) => v && setForm(v)} aria-label="Form">
          <ToggleButton value="ppmp">PPMP per office</ToggleButton>
          <ToggleButton value="app">APP (consolidated)</ToggleButton>
        </ToggleButtonGroup>
        <TextField size="small" type="number" label="Plan year" value={year} onChange={(e) => setYear(Number(e.target.value))} sx={{ width: 110 }} />
        <TextField size="small" type="date" label="As of" value={asOf} onChange={(e) => setAsOf(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        <PickField size="small" label="Office (end-user)" value={office} onChange={(e) => setOffice(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All offices</MenuItem>
          {(units.data ?? []).map((u) => <MenuItem key={u.id} value={u.code}>{u.name}</MenuItem>)}
        </PickField>
        <PickField size="small" label="Fund" value={fund} onChange={(e) => setFund(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All funds</MenuItem>
          {(funds.data ?? []).map((f) => <MenuItem key={f.code} value={f.code}>{f.name}</MenuItem>)}
        </PickField>
        <ExportMenu title={title} size="small" />
        <PrintButton type={form === 'ppmp' ? 'PROC_PPMP' : 'PROC_APP'} docRef={asOf} params={params} label="Print the GPPB form" title={title} />
      </Stack>
      <ErrorAlert error={ppmp.error ?? app.error} />
      {data && (
        <Alert severity="info" sx={{ mb: 2 }}>
          <Chip size="small" color={data.status === 'FINAL' ? 'success' : 'warning'} label={data.status === 'FINAL' ? 'Final' : 'Indicative'} sx={{ mr: 1 }} />
          Plan rows approved on or before {asOf}, each item in its latest amendment ({data.amendments} amendment(s), {data.supplementals} supplemental item(s)). {data.layout}.
        </Alert>
      )}
      {form === 'ppmp' && ppmp.data && <Ppmp report={ppmp.data} />}
      {form === 'app' && app.data && <App report={app.data} />}
    </>
  )
}

function Ppmp({ report }: { report: PpmpReport }) {
  if (report.plans.length === 0) return <Typography>No plan rows approved on or before this date.</Typography>
  return (
    <>
      {report.plans.map((p) => (
        <div key={`${p.officeCode}|${p.fundCode}`}>
          <Typography variant="subtitle2" sx={{ mt: 2 }}>{p.officeName} — {p.fundName}</Typography>
          <Table size="small" aria-label={`PPMP ${p.officeName} ${p.fundName}`}>
            <TableHead>
              <TableRow>
                <TableCell>Procurement project</TableCell><TableCell>Type of project</TableCell><TableCell>Quantity and size</TableCell><TableCell>Recommended mode</TableCell>
                <TableCell>Pre-procurement conference</TableCell><TableCell>Start of activity</TableCell><TableCell>End of activity</TableCell><TableCell>Expected delivery</TableCell>
                <TableCell>Source of funds</TableCell><TableCell align="right">Estimated budget</TableCell><TableCell>Supporting documents</TableCell><TableCell>Remarks</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {p.rows.map((r) => (
                <TableRow key={r.itemCode}>
                  <TableCell>{r.project}</TableCell><TableCell>{TYPE[r.projectType]}</TableCell><TableCell>{r.quantitySize}</TableCell><TableCell>{r.mode ?? ''}</TableCell>
                  <TableCell>{r.preProcurementConference ? 'Yes' : 'No'}</TableCell><TableCell>{r.procurementStart ?? ''}</TableCell><TableCell>{r.procurementEnd ?? ''}</TableCell>
                  <TableCell>{r.deliveryPeriod ?? ''}</TableCell><TableCell>{r.fundName}</TableCell><TableCell align="right">{peso(r.estimatedBudget)}</TableCell>
                  <TableCell>{r.supportingDocuments ?? ''}</TableCell><TableCell>{planRemarks(r)}</TableCell>
                </TableRow>
              ))}
              <TableRow><TableCell colSpan={9}><b>Total</b></TableCell><TableCell align="right"><b>{peso(p.total)}</b></TableCell><TableCell colSpan={2} /></TableRow>
            </TableBody>
          </Table>
        </div>
      ))}
    </>
  )
}

function App({ report }: { report: AppReport }) {
  return (
    <Table size="small" aria-label="Annual procurement plan">
      <TableHead>
        <TableRow>
          <TableCell>Code (PAP)</TableCell><TableCell>Procurement project</TableCell><TableCell>End-user</TableCell><TableCell>Early procurement</TableCell><TableCell>Mode</TableCell>
          <TableCell>Posting of invitation</TableCell><TableCell>Opening of bids</TableCell><TableCell>Notice of award</TableCell><TableCell>Contract signing</TableCell>
          <TableCell>Source of funds</TableCell><TableCell align="right">Total</TableCell><TableCell align="right">MOOE</TableCell><TableCell align="right">CO</TableCell><TableCell>Remarks</TableCell>
        </TableRow>
      </TableHead>
      <TableBody>
        {report.rows.map((r) => (
          <TableRow key={`${r.fundCode}|${r.officeCode}|${r.itemCode}`}>
            <TableCell>{r.papCode ?? ''}</TableCell><TableCell>{r.project}</TableCell><TableCell>{r.officeName}</TableCell><TableCell>{r.earlyProcurement ? 'Yes' : 'No'}</TableCell>
            <TableCell>{r.mode ?? ''}</TableCell><TableCell>{r.postingSchedule ?? ''}</TableCell><TableCell>{r.bidOpeningSchedule ?? ''}</TableCell><TableCell>{r.awardSchedule ?? ''}</TableCell>
            <TableCell>{r.contractSchedule ?? ''}</TableCell><TableCell>{r.fundName}</TableCell><TableCell align="right">{peso(r.estimatedBudget)}</TableCell>
            <TableCell align="right">{r.mooe ? peso(r.mooe) : ''}</TableCell><TableCell align="right">{r.co ? peso(r.co) : ''}</TableCell><TableCell>{planRemarks(r)}</TableCell>
          </TableRow>
        ))}
        {report.rows.length === 0 && <TableRow><TableCell colSpan={14}>No plan rows approved on or before this date.</TableCell></TableRow>}
        {report.funds.map((f) => (
          <TableRow key={f.fundCode}><TableCell colSpan={10}><b>Total, {f.fundName}</b></TableCell><TableCell align="right"><b>{peso(f.total)}</b></TableCell>
            <TableCell align="right">{peso(f.mooe)}</TableCell><TableCell align="right">{peso(f.co)}</TableCell><TableCell /></TableRow>
        ))}
        <TableRow><TableCell colSpan={10}><b>Grand total</b></TableCell><TableCell align="right"><b>{peso(report.total)}</b></TableCell>
          <TableCell align="right">{peso(report.mooe)}</TableCell><TableCell align="right">{peso(report.co)}</TableCell><TableCell /></TableRow>
      </TableBody>
    </Table>
  )
}
