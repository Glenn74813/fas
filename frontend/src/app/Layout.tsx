import { AppBar, Avatar, Box, ButtonBase, Divider, Drawer, IconButton, List, ListItemButton, ListItemIcon, ListItemText, ListSubheader, Menu, MenuItem, Paper, Toolbar, Tooltip, Typography, useMediaQuery } from '@mui/material'
import { useEffect, useState } from 'react'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router'
import { api } from '../api/client'
import { NotificationBell } from '../pages/NotificationsPage'
import { GlobalSearch } from './GlobalSearch'
import { Icon } from './icons'
import logo from './pcso-logo.svg'
import { groupedNav } from './nav'
import { officeLabel } from './offices'
import { useSession } from './session'
import { brand } from './theme'

const DRAWER_WIDTH = 256
// The menu panel: a deep shade of the logo's blue beside the blue header, light text, a gold mark on the open page.
const MENU_BG = brand.blueDeep
const MENU_TEXT = 'rgba(255,255,255,0.86)'
const MENU_MUTED = 'rgba(255,255,255,0.55)'
const MENU_HOVER = 'rgba(255,255,255,0.08)'
const MENU_ACTIVE = 'rgba(255,255,255,0.14)'

/** Ends the FAS session (POST + CSRF header), then the Entra ID session at the URL the server returns. */
async function signOut() {
  const { redirectUrl } = await api<{ redirectUrl: string }>('/api/v1/auth/logout', { method: 'POST' })
  window.location.assign(redirectUrl)
}

/** Initials for the user's avatar, e.g. "Carla Chief Accountant" → "CC". */
export function initials(name: string | null | undefined): string {
  const words = (name ?? '').trim().split(/\s+/).filter(Boolean)
  return words.length === 0 ? '?' : (words[0]![0]! + (words.length > 1 ? words[1]![0]! : '')).toUpperCase()
}

/** The signed-in user at the foot of the menu: opens My profile and Sign out. */
function UserMenu({ name, office }: { name: string; office: { label: string; title: string } | null }) {
  const [anchor, setAnchor] = useState<HTMLElement | null>(null)
  const navigate = useNavigate()
  const open = anchor !== null
  return (
    <>
      <ButtonBase onClick={(e) => setAnchor(e.currentTarget)} aria-haspopup="menu" aria-expanded={open} aria-controls={open ? 'user-menu' : undefined}
        sx={{ display: 'flex', alignItems: 'center', gap: 1.25, px: 2, py: 1.5, width: '100%', justifyContent: 'flex-start', textAlign: 'left',
          color: '#fff', '&:hover': { bgcolor: MENU_HOVER } }}>
        <Avatar sx={{ width: 34, height: 34, bgcolor: 'secondary.main', color: 'secondary.contrastText', fontSize: 13, fontWeight: 700 }}>{initials(name)}</Avatar>
        <Box sx={{ flexGrow: 1, minWidth: 0 }}>
          <Typography variant="body2" aria-label="Signed-in user" sx={{ fontWeight: 650 }} noWrap>{name}</Typography>
          {office && (
            <Typography variant="caption" component="div" aria-label="Your office" title={office.title} sx={{ color: MENU_MUTED, lineHeight: 1.3 }} noWrap>
              {office.label}
            </Typography>
          )}
        </Box>
        <Icon name="chevronUp" fontSize="small" sx={{ color: MENU_MUTED, transform: open ? 'none' : 'rotate(180deg)', transition: 'transform 0.15s' }} />
      </ButtonBase>
      <Menu id="user-menu" anchorEl={anchor} open={open} onClose={() => setAnchor(null)}
        anchorOrigin={{ vertical: 'top', horizontal: 'left' }} transformOrigin={{ vertical: 'bottom', horizontal: 'left' }}
        slotProps={{ paper: { sx: { width: DRAWER_WIDTH - 16, mb: 0.5 } } }}>
        <MenuItem onClick={() => { setAnchor(null); navigate('/profile') }}>
          <ListItemIcon><Icon name="person" fontSize="small" /></ListItemIcon>My profile
        </MenuItem>
        <MenuItem onClick={() => { setAnchor(null); void signOut() }}>
          <ListItemIcon><Icon name="logout" fontSize="small" /></ListItemIcon>Sign out
        </MenuItem>
      </Menu>
    </>
  )
}

const MENU_KEY = 'fas.menu.open'

/** What the user last chose for the menu on a wide screen (shown unless they hid it). */
function rememberedOpen(): boolean {
  try {
    return window.localStorage.getItem(MENU_KEY) !== 'false'
  } catch {
    return true
  }
}

export function Layout() {
  const session = useSession()
  const { me, can } = session
  const name = me.displayName ?? me.upn ?? 'Signed in'
  const office = officeLabel(session)
  // On a phone or a narrow window the menu slides over the page and starts hidden, so the page has the whole screen; on a
  // wide screen it sits beside the page and stays as the user last left it. The header's button hides and shows it.
  const narrow = useMediaQuery('(max-width:899.95px)')
  const [wideOpen, setWideOpen] = useState(rememberedOpen)
  const [narrowOpen, setNarrowOpen] = useState(false)
  const open = narrow ? narrowOpen : wideOpen
  const location = useLocation()
  useEffect(() => setNarrowOpen(false), [location.pathname, narrow])
  const toggle = () => {
    if (narrow) {
      setNarrowOpen((o) => !o)
      return
    }
    setWideOpen((o) => {
      try {
        window.localStorage.setItem(MENU_KEY, String(!o))
      } catch {
        // the choice just is not remembered
      }
      return !o
    })
  }
  return (
    <Box sx={{ display: 'flex', minHeight: '100vh', bgcolor: 'background.default' }}>
      <AppBar position="fixed" color="primary" sx={{ zIndex: (t) => t.zIndex.drawer + 1, displayPrint: 'none',
        borderBottom: `3px solid ${brand.gold}` }}>
        <Toolbar sx={{ gap: { xs: 1, sm: 2 }, minHeight: 60, px: { xs: 1, sm: 2 } }}>
          <Tooltip title={open ? 'Hide the menu' : 'Show the menu'}>
            <IconButton color="inherit" onClick={toggle} aria-label={open ? 'Hide the menu' : 'Show the menu'} aria-expanded={open} aria-controls="module-menu">
              <Icon name={open ? 'menuClose' : 'menu'} />
            </IconButton>
          </Tooltip>
          <Box component="img" src={logo} alt="PCSO" sx={{ width: 40, height: 40, display: 'block', flexShrink: 0 }} />
          <Box sx={{ flexGrow: 1, minWidth: 0 }}>
            <Typography variant="subtitle1" component="h1" sx={{ lineHeight: 1.2, fontWeight: 700 }} noWrap>
              PCSO Financial Accounting System
            </Typography>
            <Typography variant="caption" component="div" sx={{ opacity: 0.8 }} noWrap>
              Philippine Charity Sweepstakes Office
              {office && <Box component="span" title={office.title} aria-label="Working office"> · {office.label}</Box>}
            </Typography>
          </Box>
          <GlobalSearch />
          <NotificationBell />
        </Toolbar>
      </AppBar>
      <Drawer variant={narrow ? 'temporary' : 'persistent'} open={open} onClose={() => setNarrowOpen(false)} id="module-menu"
        sx={{ width: narrow || !open ? 0 : DRAWER_WIDTH, flexShrink: 0, displayPrint: 'none', transition: 'width 0.2s',
          '& .MuiDrawer-paper': { maxWidth: '86vw', width: DRAWER_WIDTH, boxSizing: 'border-box', bgcolor: MENU_BG, color: MENU_TEXT, borderRight: 'none',
            display: 'flex', flexDirection: 'column' } }}>
        <Toolbar sx={{ minHeight: 63 }} />
        <Box component="nav" aria-label="Modules" sx={{ overflowY: 'auto', py: 1, flexGrow: 1, scrollbarColor: 'rgba(255,255,255,0.25) transparent' }}>
          {groupedNav(can).map((group) => (
            <List key={group.name} dense disablePadding sx={{ mb: 1 }}
              subheader={
                <ListSubheader disableSticky sx={{ display: 'flex', alignItems: 'center', gap: 1, px: 2.5, fontSize: '0.7rem', fontWeight: 700,
                  letterSpacing: '0.08em', textTransform: 'uppercase', color: MENU_MUTED }}>
                  <Icon name={group.icon} sx={{ fontSize: 16 }} />{group.name}
                </ListSubheader>
              }>
              {group.items.map((item) => (
                <ListItemButton key={item.path} component={NavLink} to={item.path} end={item.path === '/'}
                  sx={{ mx: 1, pl: 4.5, py: 0.5, borderRadius: 1.5, color: MENU_TEXT, '&:hover': { bgcolor: MENU_HOVER, color: '#fff' },
                    '&.active': { bgcolor: MENU_ACTIVE, color: '#fff', fontWeight: 650,
                      boxShadow: (t) => `inset 3px 0 0 ${t.palette.secondary.main}` },
                    '&.active:hover': { bgcolor: MENU_ACTIVE } }}>
                  <ListItemText primary={item.label} slotProps={{ primary: { sx: { fontSize: '0.875rem', fontWeight: 'inherit' } } }} />
                </ListItemButton>
              ))}
            </List>
          ))}
        </Box>
        <Divider sx={{ borderColor: 'rgba(255,255,255,0.12)' }} />
        <UserMenu name={name} office={office} />
      </Drawer>
      <Box component="main" sx={{ flexGrow: 1, minWidth: 0, p: { xs: 2, md: 3 }, '@media print': { p: 0 } }}>
        <Toolbar sx={{ minHeight: 63, displayPrint: 'none' }} />
        <Paper variant="outlined" sx={{ p: { xs: 2, md: 3 }, borderRadius: 2, overflowX: 'auto', minHeight: 'calc(100vh - 120px)', '@media print': { border: 'none', p: 0 } }}>
          <Outlet />
        </Paper>
      </Box>
    </Box>
  )
}
