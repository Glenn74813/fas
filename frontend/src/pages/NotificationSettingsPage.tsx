import { Alert, Box, Button, Checkbox, Chip, FormControlLabel, Stack, Switch, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { Link as RouterLink } from 'react-router'
import { api } from '../api/client'
import type { KindChoice, MyNotificationSettings } from '../api/types'
import { ErrorAlert, PageHeader, useAction } from '../app/components'

type Choice = { category: string; channel: 'EMAIL' | 'SMS'; enabled: boolean }

/** What changed between the saved choices and the screen, as the server takes them. */
export function changedChoices(saved: KindChoice[], current: KindChoice[]): Choice[] {
  const out: Choice[] = []
  for (const k of current) {
    const before = saved.find((s) => s.category === k.category)
    if (!before) continue
    if (!k.email.mandatory && k.email.enabled !== before.email.enabled) out.push({ category: k.category, channel: 'EMAIL', enabled: k.email.enabled })
    if (k.sms.available && k.sms.enabled !== before.sms.enabled) out.push({ category: k.category, channel: 'SMS', enabled: k.sms.enabled })
  }
  return out
}

/** "21:00:00" → "21:00" for a time field; null → "". */
export function timeField(value: string | null): string {
  return value ? value.slice(0, 5) : ''
}

/** The user's own notification settings (TOR 8.1), reached from the bell's Notifications page. */
export function NotificationSettingsPage() {
  const settings = useQuery({ queryKey: ['notification-settings'], queryFn: () => api<MyNotificationSettings>('/api/v1/notifications/settings') })
  const [kinds, setKinds] = useState<KindChoice[]>([])
  const [quietStart, setQuietStart] = useState('')
  const [quietEnd, setQuietEnd] = useState('')
  const [digest, setDigest] = useState(true)
  const [code, setCode] = useState('')
  useEffect(() => {
    if (!settings.data) return
    setKinds(settings.data.kinds)
    setQuietStart(timeField(settings.data.quietStart))
    setQuietEnd(timeField(settings.data.quietEnd))
    setDigest(settings.data.digest)
  }, [settings.data])
  const keys = [['notification-settings']]
  const save = useAction(() => api<MyNotificationSettings>('/api/v1/notifications/settings', {
    method: 'PUT',
    body: { quietStart: quietStart || null, quietEnd: quietEnd || null, digest, choices: changedChoices(settings.data?.kinds ?? [], kinds) },
  }), keys)
  const sendCode = useAction(() => api('/api/v1/notifications/settings/mobile/send-code', { method: 'POST' }), keys)
  const confirm = useAction((c: string) => api('/api/v1/notifications/settings/mobile/confirm', { method: 'POST', body: { code: c } }), keys)
  const withdraw = useAction(() => api('/api/v1/notifications/settings/mobile/withdraw', { method: 'POST' }), keys)
  const s = settings.data
  const set = (category: string, channel: 'email' | 'sms', enabled: boolean) =>
    setKinds((ks) => ks.map((k) => (k.category === category ? { ...k, [channel]: { ...k[channel], enabled } } : k)))

  return (
    <>
      <PageHeader title="Notification settings"
        subtitle="Every notice reaches you in the bell. Choose which ones also come by e-mail and by SMS, when SMS may wait, and the morning summary."
        actions={<Button component={RouterLink} to="/notifications">Back to notifications</Button>} />
      <ErrorAlert error={settings.error ?? save.error ?? sendCode.error ?? confirm.error ?? withdraw.error} />
      {save.isSuccess && <Alert severity="success" sx={{ mb: 2 }}>Your settings are saved.</Alert>}
      {s && (
        <>
          <Typography variant="h6" component="h3">Where notices go</Typography>
          <Stack direction="row" sx={{ gap: 4, flexWrap: 'wrap', mb: 2 }}>
            <Box>
              <Typography variant="body2" color="text.secondary">E-mail</Typography>
              <Typography>{s.email ?? 'No e-mail address on your record'}{!s.emailChannel && ' (no e-mail service is set up yet)'}</Typography>
            </Box>
            <Box>
              <Typography variant="body2" color="text.secondary">Mobile number</Typography>
              <Typography component="div">
                {s.mobile ?? 'None on your record; ask your security administrator to add it'}
                {s.mobile && (s.mobileVerified ? <Chip size="small" color="success" label="Verified" sx={{ ml: 1 }} /> : <Chip size="small" label="Not verified" sx={{ ml: 1 }} />)}
              </Typography>
            </Box>
          </Stack>
          {s.mobile && s.smsChannel && !s.mobileVerified && (
            <Box sx={{ mb: 3 }}>
              <Typography variant="body2" sx={{ mb: 1 }}>
                SMS go only to a number you have verified. Verifying also records that you agree to receive approval notices by SMS (Data Privacy Act).
                {s.smsChannelSimulated && ' This server uses an SMS simulator: the code appears in the delivery log, not on a phone.'}
              </Typography>
              <Stack direction="row" sx={{ gap: 1, alignItems: 'center', flexWrap: 'wrap' }}>
                <Button variant="outlined" onClick={() => sendCode.mutate(undefined)} disabled={sendCode.isPending}>
                  {s.verificationPending ? 'Send a new code' : 'Send me a code'}
                </Button>
                {s.verificationPending && (
                  <>
                    <TextField size="small" label="Code from the SMS" value={code} onChange={(e) => setCode(e.target.value)} slotProps={{ htmlInput: { maxLength: 6, inputMode: 'numeric' } }} />
                    <Button variant="contained" disabled={code.trim().length !== 6 || confirm.isPending} onClick={() => confirm.mutate(code.trim(), { onSuccess: () => setCode('') })}>Verify</Button>
                  </>
                )}
              </Stack>
            </Box>
          )}
          {s.mobileVerified && (
            <Button size="small" sx={{ mb: 2 }} onClick={() => withdraw.mutate(undefined)} disabled={withdraw.isPending}>Stop SMS to this number</Button>
          )}

          <Typography variant="h6" component="h3">What comes by e-mail and SMS</Typography>
          <Table size="small" aria-label="Notice choices" sx={{ mb: 3 }}>
            <TableHead>
              <TableRow><TableCell>Notice</TableCell><TableCell>In the bell</TableCell><TableCell>E-mail</TableCell><TableCell>SMS</TableCell></TableRow>
            </TableHead>
            <TableBody>
              {kinds.map((k) => (
                <TableRow key={k.category}>
                  <TableCell>
                    <Typography variant="body2" sx={{ fontWeight: 600 }}>{k.label}</Typography>
                    <Typography variant="caption" color="text.secondary">{k.description}</Typography>
                  </TableCell>
                  <TableCell><Checkbox checked disabled slotProps={{ input: { 'aria-label': `${k.label} in the bell (always)` } }} /></TableCell>
                  <TableCell>
                    <Checkbox checked={k.email.enabled} disabled={k.email.mandatory || !k.email.available}
                      onChange={(e) => set(k.category, 'email', e.target.checked)} slotProps={{ input: { 'aria-label': `${k.label} by e-mail` } }} />
                    {k.email.mandatory && <Typography variant="caption" color="text.secondary">Always</Typography>}
                  </TableCell>
                  <TableCell>
                    {k.sms.available
                      ? <Checkbox checked={k.sms.enabled} disabled={!s.mobileVerified} onChange={(e) => set(k.category, 'sms', e.target.checked)}
                          slotProps={{ input: { 'aria-label': `${k.label} by SMS` } }} />
                      : <Typography variant="caption" color="text.secondary">Not by SMS</Typography>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>

          <Typography variant="h6" component="h3">Quiet hours and the morning summary</Typography>
          <Typography variant="body2" sx={{ mb: 1 }}>SMS that arrive during your quiet hours wait until they end (Philippine time). E-mail and the bell are not held.</Typography>
          <Stack direction="row" sx={{ gap: 2, mb: 2, flexWrap: 'wrap' }}>
            <TextField size="small" type="time" label="Quiet from" value={quietStart} onChange={(e) => setQuietStart(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField size="small" type="time" label="Quiet until" value={quietEnd} onChange={(e) => setQuietEnd(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
            {(quietStart || quietEnd) && <Button size="small" onClick={() => { setQuietStart(''); setQuietEnd('') }}>No quiet hours</Button>}
          </Stack>
          <FormControlLabel control={<Switch checked={digest} onChange={(e) => setDigest(e.target.checked)} />}
            label="Each working morning, e-mail me a summary of the approvals waiting for me" sx={{ mb: 2, display: 'flex' }} />
          <Button variant="contained" onClick={() => save.mutate(undefined)} disabled={save.isPending}>Save settings</Button>
        </>
      )}
    </>
  )
}
