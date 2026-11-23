import { Avatar, Box, Card, CardContent, Stack, Typography } from '@mui/material'
import { Link as RouterLink } from 'react-router'
import { PageHeader } from '../app/components'
import { Icon } from '../app/icons'
import { initials } from '../app/Layout'
import { groupedNav } from '../app/nav'
import { useSession } from '../app/session'

/** The signed-in user's profile: who they are and the modules their roles open. */
export function ProfilePage() {
  const { me, can } = useSession()
  const name = me.displayName ?? me.upn ?? 'Signed in'
  const modules = groupedNav(can).filter((g) => g.name !== 'Overview')
  return (
    <>
      <PageHeader title="My profile" subtitle="Your sign-in and the modules your roles give you. Roles are requested and approved under Users and access." />
      <Stack direction="row" sx={{ alignItems: 'center', gap: 2, mb: 3 }}>
        <Avatar sx={{ width: 56, height: 56, bgcolor: 'primary.main', fontSize: 20, fontWeight: 700 }}>{initials(name)}</Avatar>
        <Box>
          <Typography variant="h6" component="p">{name}</Typography>
          {me.upn && <Typography variant="body2" color="text.secondary">{me.upn}</Typography>}
          <Typography variant="body2" color="text.secondary">{me.permissions.length} permission(s) through your approved roles</Typography>
        </Box>
      </Stack>

      <Typography variant="subtitle1" component="h3" sx={{ mb: 1.5 }}>Your modules</Typography>
      {modules.length === 0 && (
        <Typography variant="body2" color="text.secondary">
          You have no roles yet. Ask your Security Administrator to request access for you; it becomes active once someone other than the requester
          approves it.
        </Typography>
      )}
      <Box aria-label="Your modules" sx={{ display: 'grid', gap: 2, gridTemplateColumns: 'repeat(auto-fill, minmax(240px, 1fr))' }}>
        {modules.map((g) => (
          <Card key={g.name} variant="outlined">
            <CardContent>
              <Stack direction="row" sx={{ alignItems: 'center', gap: 1, mb: 1 }}>
                <Box sx={{ width: 30, height: 30, borderRadius: 1.5, bgcolor: 'action.selected', color: 'primary.main', display: 'grid', placeItems: 'center' }}>
                  <Icon name={g.icon} fontSize="small" />
                </Box>
                <Typography variant="subtitle2">{g.name}</Typography>
              </Stack>
              {g.items.map((i) => (
                <Typography key={i.path} variant="body2" sx={{ py: 0.25 }}>
                  <RouterLink to={i.path} style={{ color: 'inherit', textDecoration: 'none' }}>{i.label}</RouterLink>
                </Typography>
              ))}
            </CardContent>
          </Card>
        ))}
      </Box>
    </>
  )
}
