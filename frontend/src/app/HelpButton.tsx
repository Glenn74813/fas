import { Box, Divider, Drawer, IconButton, Stack, Tooltip, Typography } from '@mui/material'
import { Fragment, useState, type ReactNode } from 'react'
import { useLocation } from 'react-router'
import { HELP } from './help'
import { Icon } from './icons'
import { NAV } from './nav'

/** **label** in help text is an on-screen label, shown bold. */
function rich(text: string): ReactNode {
  return text.split(/\*\*(.+?)\*\*/g).map((part, i) => (i % 2 === 1 ? <strong key={i}>{part}</strong> : <Fragment key={i}>{part}</Fragment>))
}

/** The (i) beside a page's title: opens how to use the module on the current screen. Nothing shows for a screen without help. */
export function HelpButton() {
  const { pathname } = useLocation()
  const [open, setOpen] = useState(false)
  const help = HELP[pathname]
  if (!help) return null
  const title = NAV.find((n) => n.path === pathname)?.label ?? 'This screen'
  return (
    <>
      <Tooltip title="How to use this module">
        <IconButton aria-label="How to use this module" size="small" onClick={() => setOpen(true)}
          sx={{ color: 'primary.main', displayPrint: 'none', ml: 0.5 }}>
          <Icon name="info" fontSize="small" />
        </IconButton>
      </Tooltip>
      <Drawer anchor="right" open={open} onClose={() => setOpen(false)} sx={{ zIndex: (t) => t.zIndex.modal }}
        slotProps={{ paper: { sx: { width: { xs: '100%', sm: 480 }, p: 3 }, role: 'dialog', 'aria-label': `How to use ${title}` } }}>
        <Stack direction="row" sx={{ alignItems: 'center', justifyContent: 'space-between', mb: 1 }}>
          <Typography variant="overline" color="text.secondary">How to use</Typography>
          <IconButton aria-label="Close help" size="small" onClick={() => setOpen(false)}>×</IconButton>
        </Stack>
        <Typography variant="h5" component="h2" sx={{ mb: 1 }}>{title}</Typography>
        <Typography sx={{ mb: help.who ? 1 : 2 }}>{rich(help.purpose)}</Typography>
        {help.who && <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}><strong>Who uses it:</strong> {rich(help.who)}</Typography>}
        <Divider sx={{ mb: 2 }} />
        {help.tasks.map((t) => (
          <Box key={t.title} sx={{ mb: 2.5 }}>
            <Typography variant="subtitle1" sx={{ mb: 0.5, color: 'primary.dark' }}>{t.title}</Typography>
            <Box component="ol" sx={{ m: 0, pl: 3, '& li': { mb: 0.5, lineHeight: 1.5 } }}>
              {t.steps.map((s, i) => <li key={i}><Typography variant="body2" component="span">{rich(s)}</Typography></li>)}
            </Box>
          </Box>
        ))}
        {help.sections?.map((sec) => (
          <Box key={sec.title} sx={{ mb: 2.5 }}>
            <Typography variant="subtitle1" sx={{ mb: 0.5, color: 'primary.dark' }}>{sec.title}</Typography>
            {sec.intro && <Typography variant="body2" sx={{ mb: 0.75, lineHeight: 1.5 }}>{rich(sec.intro)}</Typography>}
            <Box component="ul" sx={{ m: 0, pl: 2.5, '& li': { mb: 0.5, lineHeight: 1.5 } }}>
              {sec.items.map((s, i) => <li key={i}><Typography variant="body2" component="span">{rich(s)}</Typography></li>)}
            </Box>
          </Box>
        ))}
        {help.tips && help.tips.length > 0 && (
          <Box sx={{ bgcolor: '#f4f7fd', border: 1, borderColor: 'divider', borderRadius: 2, p: 2 }}>
            <Typography variant="subtitle2" sx={{ mb: 0.5 }}>Good to know</Typography>
            <Box component="ul" sx={{ m: 0, pl: 2.5, '& li': { mb: 0.5, lineHeight: 1.5 } }}>
              {help.tips.map((s, i) => <li key={i}><Typography variant="body2" component="span">{rich(s)}</Typography></li>)}
            </Box>
          </Box>
        )}
      </Drawer>
    </>
  )
}
