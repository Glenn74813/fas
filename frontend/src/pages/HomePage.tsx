import { Box, Button, Card, CardActionArea, CardContent, Chip, Stack, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { DashboardFigureView, DashboardTrendView, Notice, Task } from '../api/types'
import { formatManilaDate, readableCode } from '../app/components'
import { Icon } from '../app/icons'
import { HelpButton } from '../app/HelpButton'
import { groupedNav } from '../app/nav'
import { useSession } from '../app/session'
import { TrendChart } from '../app/TrendChart'
import { docLabel, documentLink, formatAmount } from './TasksPage'

/** Greeting by the time of day in Manila. */
export function greeting(hour: number): string {
  return hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening'
}

function Stat({ label, value, to, tone, icon }: { label: string; value: string | number; to: string; tone: 'primary' | 'warning' | 'success'; icon: string }) {
  return (
    <Card variant="outlined" sx={{ flex: '1 1 220px', borderTop: 3, borderTopColor: `${tone}.main` }}>
      <CardActionArea component={RouterLink} to={to} sx={{ height: '100%' }}>
        <CardContent sx={{ display: 'flex', alignItems: 'center', gap: 2 }}>
          <Box aria-hidden sx={{ width: 44, height: 44, borderRadius: '50%', display: 'grid', placeItems: 'center', flexShrink: 0,
            bgcolor: (t) => `${t.palette[tone].main}14`, color: `${tone}.main` }}>
            <Icon name={icon} />
          </Box>
          <Box>
            <Typography variant="body2" color="text.secondary" sx={{ fontWeight: 600 }}>{label}</Typography>
            <Typography variant="h4" sx={{ fontWeight: 700, color: `${tone}.main`, lineHeight: 1.2 }}>{value}</Typography>
          </Box>
        </CardContent>
      </CardActionArea>
    </Card>
  )
}

function figureValue(f: DashboardFigureView): string {
  return f.kind === 'AMOUNT' ? formatAmount(f.value, 'PHP') : Number(f.value).toLocaleString('en-PH')
}

/** One dashboard area (a menu section) as a panel: a header with the section's icon, then its figures side by side. */
function AreaPanel({ area, figures, icon }: { area: string; figures: DashboardFigureView[]; icon: string }) {
  const attention = figures.filter((f) => f.attention).length
  return (
    <Card variant="outlined" component="section" aria-label={area}>
      <Stack direction="row" sx={{ alignItems: 'center', gap: 1.25, px: 2, py: 1.25, bgcolor: '#f4f7fd', borderBottom: 1, borderColor: 'divider' }}>
        <Box aria-hidden sx={{ width: 30, height: 30, borderRadius: 1.5, display: 'grid', placeItems: 'center', bgcolor: 'primary.main', color: '#fff' }}>
          <Icon name={icon} sx={{ fontSize: 18 }} />
        </Box>
        <Typography variant="subtitle2" component="h4" sx={{ flexGrow: 1 }}>{area}</Typography>
        {attention > 0 && <Chip size="small" color="warning" variant="outlined" label={attention === 1 ? '1 needs action' : `${attention} need action`} />}
      </Stack>
      <Box sx={{ display: 'grid', gridTemplateColumns: { xs: 'repeat(2, minmax(0, 1fr))', sm: `repeat(${figures.length}, minmax(0, 1fr))` } }}>
        {figures.map((f) => (
          <CardActionArea key={f.code} component={RouterLink} to={f.link}
            sx={{ px: 2, py: 1.75, borderRight: 1, borderBottom: 1, borderColor: 'divider', mr: '-1px', mb: '-1px', display: 'flex', flexDirection: 'column',
              alignItems: 'flex-start', justifyContent: 'flex-start', gap: 0.5 }}>
            <Typography variant="body2" color="text.secondary" sx={{ lineHeight: 1.3, minHeight: '2.6em' }}>{f.label}</Typography>
            <Typography variant="h5" component="p" sx={{ fontWeight: 700, lineHeight: 1.2, color: f.attention ? 'warning.main' : 'text.primary',
              fontVariantNumeric: 'tabular-nums' }}>
              {figureValue(f)}
            </Typography>
            <Typography variant="caption" color="text.secondary" sx={{ minHeight: '1.66em' }}>{f.note ?? ''}</Typography>
          </CardActionArea>
        ))}
      </Box>
    </Card>
  )
}

/** Figures grouped by dashboard area, areas in menu order. */
export function byArea(figures: DashboardFigureView[], order: string[]): { area: string; figures: DashboardFigureView[] }[] {
  const areas = [...new Set(figures.map((f) => f.area))].sort((a, b) => (order.indexOf(a) + 1 || 99) - (order.indexOf(b) + 1 || 99))
  return areas.map((area) => ({ area, figures: figures.filter((f) => f.area === area) }))
}

/** The signed-in user's start page: what waits for them, their dashboard and recent notices. */
export function HomePage() {
  const { me, can } = useSession()
  const tasks = useQuery({ queryKey: ['tasks'], queryFn: () => api<Task[]>('/api/v1/workflow/tasks'), refetchInterval: 60_000 })
  const notices = useQuery({ queryKey: ['notifications', 'inbox'], queryFn: () => api<Notice[]>('/api/v1/notifications?limit=100') })
  const now = new Date()
  const hour = Number(new Intl.DateTimeFormat('en-PH', { hour: 'numeric', hour12: false, timeZone: 'Asia/Manila' }).format(now))
  const open = tasks.data ?? []
  const unread = (notices.data ?? []).filter((n) => !n.read)
  const modules = groupedNav(can).filter((g) => g.name !== 'Overview')
  const figures = useQuery({ queryKey: ['dashboard-figures'], queryFn: () => api<DashboardFigureView[]>('/api/v1/dashboard/figures'), refetchInterval: 120_000 })
  const areas = byArea(figures.data ?? [], modules.map((m) => m.name))
  const trends = useQuery({ queryKey: ['dashboard-trends'], queryFn: () => api<DashboardTrendView[]>('/api/v1/dashboard/trends'), refetchInterval: 300_000 })
  return (
    <>
      <Box sx={{ mb: 3 }}>
        <Stack direction="row" sx={{ alignItems: 'center' }}>
          <Typography variant="h5" component="h2">{greeting(hour)}{me.displayName ? `, ${me.displayName}` : ''}</Typography><HelpButton />
        </Stack>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
          {new Intl.DateTimeFormat('en-PH', { weekday: 'long', year: 'numeric', month: 'long', day: 'numeric', timeZone: 'Asia/Manila' }).format(now)}
        </Typography>
      </Box>

      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap', mb: 3 }}>
        <Stat label="Waiting for your approval" value={tasks.isLoading ? '…' : open.length} to="/tasks" tone={open.length ? 'warning' : 'success'} icon="person" />
        <Stat label="Escalated" value={tasks.isLoading ? '…' : open.filter((t) => t.escalated).length} to="/tasks" tone="warning" icon="outgoing" />
        <Stat label="Unread notifications" value={notices.isLoading ? '…' : unread.length} to="/notifications" tone="primary" icon="bell" />
      </Stack>

      {(trends.data ?? []).length > 0 && (
        <Box sx={{ mb: 3 }} aria-label="Charts">
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))' }}>
            {(trends.data ?? []).map((t) => <TrendChart key={t.code} trend={t} />)}
          </Box>
        </Box>
      )}

      <Stack direction={{ xs: 'column', lg: 'row' }} sx={{ gap: 2, mb: 3 }}>
        <Card variant="outlined" sx={{ flex: 3 }}>
          <CardContent>
            <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
              <Typography variant="subtitle1" component="h3">Approvals waiting for you</Typography>
              <Button size="small" component={RouterLink} to="/tasks">Open approvals</Button>
            </Stack>
            {open.length === 0 && <Typography variant="body2" color="text.secondary">Nothing is waiting for you.</Typography>}
            {open.slice(0, 6).map((t) => {
              const link = documentLink(t.documentType, t.documentRef)
              return (
                <Stack key={t.taskId} direction="row" sx={{ alignItems: 'center', gap: 1.5, py: 1, borderTop: 1, borderColor: 'divider' }}>
                  <Chip size="small" label={docLabel(t.documentType)} />
                  <Typography variant="body2" sx={{ flex: 1, minWidth: 0 }} noWrap>
                    {link ? <RouterLink to={link} style={{ color: 'inherit' }}>{t.summary}</RouterLink> : t.summary}
                  </Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ whiteSpace: 'nowrap' }}>{t.amount !== null ? formatAmount(t.amount, t.currency) : ''}</Typography>
                  {t.escalated && <Chip size="small" color="warning" label="Escalated" />}
                </Stack>
              )
            })}
          </CardContent>
        </Card>
        <Card variant="outlined" sx={{ flex: 2 }}>
          <CardContent>
            <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
              <Typography variant="subtitle1" component="h3">Recent notifications</Typography>
              <Button size="small" component={RouterLink} to="/notifications">View all</Button>
            </Stack>
            {(notices.data ?? []).length === 0 && <Typography variant="body2" color="text.secondary">No notifications.</Typography>}
            {(notices.data ?? []).slice(0, 5).map((n) => (
              <Box key={n.id} sx={{ py: 1, borderTop: 1, borderColor: 'divider' }}>
                <Typography variant="body2" sx={{ fontWeight: n.read ? 400 : 650 }} noWrap>{n.subject}</Typography>
                <Typography variant="caption" color="text.secondary">{formatManilaDate(n.createdAt)} · {readableCode(n.category)}</Typography>
              </Box>
            ))}
          </CardContent>
        </Card>
      </Stack>

      {areas.length > 0 && (
        <Box sx={{ mb: 1 }} aria-label="Your dashboard">
          <Typography variant="subtitle1" component="h3" sx={{ mb: 1.5 }}>Your dashboard</Typography>
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', xl: 'repeat(2, minmax(0, 1fr))' } }}>
            {areas.map((a) => <AreaPanel key={a.area} area={a.area} figures={a.figures} icon={modules.find((m) => m.name === a.area)?.icon ?? 'chart'} />)}
          </Box>
        </Box>
      )}
    </>
  )
}
