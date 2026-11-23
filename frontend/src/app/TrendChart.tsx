import { Box, Card, CardActionArea, CardContent, Stack, Typography } from '@mui/material'
import { useEffect, useRef, useState } from 'react'
import { Link as RouterLink } from 'react-router'
import type { DashboardTrendView } from '../api/types'
import { brand } from './theme'

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const BAR = '#6f8fd6' // a lighter step of the logo's blue
const BAR_CURRENT = brand.blue
const GRID = '#e8ecf2'
const AXIS_TEXT = '#56627a'

/** "2026-03" → "Mar 2026"; short: "Mar", or "Jan '26" at a year start. */
export function monthLabel(month: string, short = false): string {
  const [y, m] = month.split('-').map(Number)
  const name = MONTHS[(m ?? 1) - 1]!
  if (!short) return `${name} ${y}`
  return m === 1 ? `${name} '${String(y).slice(2)}` : name
}

/** A round axis top and step for values up to `max`, about four gridlines. */
export function niceScale(max: number, whole = false): { top: number; step: number } {
  if (!(max > 0)) return { top: 4, step: 1 }
  const raw = max / 4
  const mag = 10 ** Math.floor(Math.log10(raw))
  const step = Math.max(whole ? 1 : 0, ([1, 2, 2.5, 5, 10].find((f) => f * mag >= raw && (!whole || Number.isInteger(f * mag))) ?? 10) * mag)
  return { top: step * Math.ceil(max / step), step }
}

/** Compact axis figure: 1,500 → "1.5K", 2,300,000 → "2.3M"; amounts get the peso sign. */
export function compact(value: number, amount: boolean): string {
  const abs = Math.abs(value)
  const [d, s] = abs >= 1e9 ? [1e9, 'B'] : abs >= 1e6 ? [1e6, 'M'] : abs >= 1e3 ? [1e3, 'K'] : [1, '']
  const n = (value / (d as number)).toLocaleString('en-PH', { maximumFractionDigits: s ? 1 : 0 })
  return `${amount ? '₱' : ''}${n}${s}`
}

function full(value: number, amount: boolean): string {
  return amount ? `₱${value.toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}` : value.toLocaleString('en-PH')
}

/** Width of the element, following resizes (a fixed width where ResizeObserver is missing, as in tests). */
function useWidth<T extends HTMLElement>(fallback: number) {
  const ref = useRef<T>(null)
  const [width, setWidth] = useState(fallback)
  useEffect(() => {
    const el = ref.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const ro = new ResizeObserver(([e]) => e && setWidth(Math.max(240, Math.round(e.contentRect.width))))
    ro.observe(el)
    return () => ro.disconnect()
  }, [])
  return [ref, width] as const
}

/** One monthly series of the home page as a column chart: the total for the period, this month, and a hover value per month. */
export function TrendChart({ trend }: { trend: DashboardTrendView }) {
  const amount = trend.kind === 'AMOUNT'
  const values = trend.points.map((p) => Number(p.value))
  const total = values.reduce((s, v) => s + v, 0)
  const current = values[values.length - 1] ?? 0
  const [ref, width] = useWidth<HTMLDivElement>(520)
  const [hover, setHover] = useState<number | null>(null)

  const height = 180
  const pad = { top: 10, right: 4, bottom: 22, left: 48 }
  const plotW = width - pad.left - pad.right
  const plotH = height - pad.top - pad.bottom
  const { top, step } = niceScale(Math.max(...values, 0), !amount)
  const slot = plotW / Math.max(values.length, 1)
  const barW = Math.min(28, Math.max(6, slot * 0.6))
  const y = (v: number) => pad.top + plotH - (v / top) * plotH
  const ticks = Array.from({ length: Math.round(top / step) + 1 }, (_, i) => i * step)
  const r = 4

  return (
    <Card variant="outlined" sx={{ height: '100%' }}>
      <CardActionArea component={RouterLink} to={trend.link} sx={{ height: '100%', alignItems: 'stretch' }} aria-label={`${trend.label}, last 12 months`}>
        <CardContent>
          <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'flex-start', gap: 2, mb: 1 }}>
            <Box>
              <Typography variant="subtitle2" component="h4">{trend.label}</Typography>
              <Typography variant="caption" color="text.secondary">{trend.area} · last 12 months</Typography>
            </Box>
            <Box sx={{ textAlign: 'right' }}>
              <Typography variant="h6" component="p" sx={{ fontWeight: 700, lineHeight: 1.2 }}>{full(total, amount)}</Typography>
              <Typography variant="caption" color="text.secondary">This month: {full(current, amount)}</Typography>
            </Box>
          </Stack>
          {total === 0 && (
            <Box sx={{ height, display: 'grid', placeItems: 'center', bgcolor: '#f7f9fc', borderRadius: 1.5 }}>
              <Typography variant="body2" color="text.secondary">No activity in the last 12 months.</Typography>
            </Box>
          )}
          <Box ref={ref} sx={{ position: 'relative', display: total === 0 ? 'none' : 'block' }} onMouseLeave={() => setHover(null)}>
            <svg width={width} height={height} role="img" aria-hidden style={{ display: 'block' }}>
              {ticks.map((t) => (
                <g key={t}>
                  <line x1={pad.left} x2={width - pad.right} y1={y(t)} y2={y(t)} stroke={GRID} strokeWidth={1} />
                  <text x={pad.left - 8} y={y(t)} dy="0.32em" textAnchor="end" fontSize={11} fill={AXIS_TEXT}>{compact(t, amount)}</text>
                </g>
              ))}
              {values.map((v, i) => {
                const cx = pad.left + slot * i + slot / 2
                const x0 = cx - barW / 2
                const h = Math.max(0, y(0) - y(v))
                const rr = Math.min(r, h, barW / 2)
                const isLast = i === values.length - 1
                const fill = isLast ? BAR_CURRENT : BAR
                return (
                  <g key={trend.points[i]!.month}>
                    {h > 0 && (
                      <path d={`M${x0},${y(0)} V${y(v) + rr} Q${x0},${y(v)} ${x0 + rr},${y(v)} H${x0 + barW - rr} Q${x0 + barW},${y(v)} ${x0 + barW},${y(v) + rr} V${y(0)} Z`}
                        fill={fill} opacity={hover === null || hover === i ? 1 : 0.45} />
                    )}
                    <text x={cx} y={height - 6} textAnchor="middle" fontSize={11} fill={AXIS_TEXT}
                      fontWeight={isLast ? 700 : 400}>{width < 420 && i % 2 === 1 && !isLast ? '' : monthLabel(trend.points[i]!.month, true)}</text>
                    <rect x={pad.left + slot * i} y={pad.top} width={slot} height={plotH} fill="transparent"
                      onMouseEnter={() => setHover(i)} />
                  </g>
                )
              })}
              <line x1={pad.left} x2={width - pad.right} y1={y(0)} y2={y(0)} stroke="#c9d1dd" strokeWidth={1} />
            </svg>
            {hover !== null && (
              <Box role="tooltip" sx={{ position: 'absolute', pointerEvents: 'none', top: Math.max(0, y(values[hover]!) - 52),
                left: Math.min(Math.max(pad.left + slot * hover + slot / 2, 70), width - 70), transform: 'translateX(-50%)',
                bgcolor: '#1b2433', color: '#fff', borderRadius: 1, px: 1.25, py: 0.75, whiteSpace: 'nowrap', boxShadow: 2 }}>
                <Typography variant="caption" sx={{ display: 'block', opacity: 0.8, lineHeight: 1.3 }}>{monthLabel(trend.points[hover]!.month)}</Typography>
                <Typography variant="body2" sx={{ fontWeight: 700, lineHeight: 1.3 }}>{full(values[hover]!, amount)}</Typography>
              </Box>
            )}
          </Box>
          <Box component="table" sx={{ position: 'absolute', width: 1, height: 1, overflow: 'hidden', clip: 'rect(0 0 0 0)', whiteSpace: 'nowrap' }}>
            <caption>{trend.label} by month</caption>
            <tbody>
              {trend.points.map((p) => <tr key={p.month}><th scope="row">{monthLabel(p.month)}</th><td>{full(Number(p.value), amount)}</td></tr>)}
            </tbody>
          </Box>
        </CardContent>
      </CardActionArea>
    </Card>
  )
}
