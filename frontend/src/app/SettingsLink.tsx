import { Button } from '@mui/material'
import { Link as RouterLink, useLocation } from 'react-router'
import { useSession } from './session'
import { SETTINGS_GROUP_OF_PAGE } from './settingSchema'

/** "Settings" beside a module page's title (Increment 161): opens Configuration at the module's own group of settings. */
export function SettingsLink() {
  const { pathname } = useLocation()
  const { can } = useSession()
  const group = SETTINGS_GROUP_OF_PAGE[pathname]
  if (!group || !can('cfg:config:read')) return null
  return (
    <Button size="small" variant="text" component={RouterLink} to={`/configuration?group=${group}`} sx={{ displayPrint: 'none', whiteSpace: 'nowrap' }}>
      Settings
    </Button>
  )
}
