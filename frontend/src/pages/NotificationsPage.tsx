import { Badge, Button, IconButton, List, ListItemButton, ListItemText, Tooltip } from '@mui/material'
import { Icon } from '../app/icons'
import { useQuery } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { api } from '../api/client'
import type { Notice } from '../api/types'
import { ErrorAlert, PageHeader, formatDateTime, useAction } from '../app/components'

export function NotificationsPage() {
  const navigate = useNavigate()
  const inbox = useQuery({ queryKey: ['notifications', 'inbox'], queryFn: () => api<Notice[]>('/api/v1/notifications?limit=100') })
  const read = useAction((id: string) => api(`/api/v1/notifications/${id}/read`, { method: 'POST' }), [['notifications']])
  const readAll = useAction(() => api('/api/v1/notifications/read-all', { method: 'POST' }), [['notifications']])
  return (
    <>
      <PageHeader title="Notifications"
        actions={
          <>
            <Button onClick={() => navigate('/notifications/settings')}>Notification settings</Button>
            <Button variant="outlined" onClick={() => readAll.mutate(undefined)} disabled={readAll.isPending}>Mark all read</Button>
          </>
        } />
      <ErrorAlert error={inbox.error ?? read.error} />
      <List aria-label="Notifications">
        {(inbox.data ?? []).map((n) => (
          <ListItemButton key={n.id} selected={!n.read}
            onClick={() => read.mutate(n.id, { onSuccess: () => n.link && navigate(n.link) })}>
            <ListItemText primary={n.subject} secondary={`${formatDateTime(n.createdAt)} · ${n.category} — ${n.body}`}
              slotProps={{ primary: { sx: { fontWeight: n.read ? 400 : 600 } } }} />
          </ListItemButton>
        ))}
        {inbox.data?.length === 0 && <ListItemText primary="No notifications." sx={{ px: 2 }} />}
      </List>
    </>
  )
}

/** App-bar bell with the unread count, refreshed every minute. */
export function NotificationBell() {
  const navigate = useNavigate()
  const unread = useQuery({
    queryKey: ['notifications', 'count'],
    queryFn: () => api<{ count: number }>('/api/v1/notifications/unread-count'),
    refetchInterval: 60_000,
  })
  const count = unread.data?.count ?? 0
  return (
    <Tooltip title={`${count} unread notification${count === 1 ? '' : 's'}`}>
      <IconButton color="inherit" aria-label={`Notifications, ${count} unread`} onClick={() => navigate('/notifications')}>
        <Badge badgeContent={count} color="error" max={99}>
          <Icon name="bell" />
        </Badge>
      </IconButton>
    </Tooltip>
  )
}
