import { Alert, Box, Button, Card, CardActions, CardContent, CardMedia, FormControlLabel, Stack, Switch, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { api, upload } from '../api/client'
import type { AssetGallery, AssetImage } from '../api/types'
import { ErrorAlert, ReasonDialog, formatDate, today, useAction } from '../app/components'
import { useSession } from '../app/session'

/** "1.2 MB", "350 KB". */
export function fileSize(bytes: number): string {
  return bytes >= 1 << 20 ? `${(bytes / (1 << 20)).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`
}

/** Photos of a piece of property (TOR 22.4.5, 22.4.6), within the approved limits; removed photos are kept and can be shown. */
export function AssetPhotos({ assetId, propertyNo }: { assetId: string; propertyNo: string | null }) {
  const { can } = useSession()
  const [withRemoved, setWithRemoved] = useState(false)
  const gallery = useQuery({ queryKey: ['fa-images', assetId, withRemoved],
    queryFn: () => api<AssetGallery>(`/api/v1/property/assets/${assetId}/images?withRemoved=${withRemoved}`) })
  const [caption, setCaption] = useState('')
  const [takenOn, setTakenOn] = useState(today())
  const [removing, setRemoving] = useState<AssetImage | null>(null)
  const input = useRef<HTMLInputElement>(null)
  const add = useAction((file: File) => {
    const form = new FormData()
    form.append('file', file)
    const q = new URLSearchParams({ ...(caption.trim() ? { caption: caption.trim() } : {}), ...(takenOn ? { takenOn } : {}) })
    return upload(`/api/v1/property/assets/${assetId}/images?${q}`, form)
  }, [['fa-images', assetId]])
  const remove = useAction(({ image, reason }: { image: AssetImage; reason: string }) =>
    api(`/api/v1/property/images/${image.id}/remove`, { method: 'POST', body: { reason } }), [['fa-images', assetId]])
  const g = gallery.data
  const active = g?.images.filter((i) => !i.removed).length ?? 0
  const full = g?.maxPerAsset != null && active >= g.maxPerAsset

  return (
    <Box sx={{ mt: 2 }}>
      <Stack direction="row" sx={{ alignItems: 'center', gap: 2, mb: 1, flexWrap: 'wrap' }}>
        <Typography variant="subtitle2" sx={{ flexGrow: 1 }}>Photos</Typography>
        {g?.settingsInForce && <Typography variant="caption" color="text.secondary">
          Up to {g.maxPerAsset} photos of {g.maxMegabytes} MB each; removed photos are kept {g.retainYears} years.
        </Typography>}
        <FormControlLabel control={<Switch size="small" checked={withRemoved} onChange={(e) => setWithRemoved(e.target.checked)} />} label="Show removed" />
      </Stack>
      <ErrorAlert error={gallery.error ?? add.error} />
      {g && !g.settingsInForce && <Alert severity="info" sx={{ mb: 1 }}>Photos can be added once the photo limits are approved (Administration › Configuration).</Alert>}
      <Stack direction="row" sx={{ gap: 2, flexWrap: 'wrap' }}>
        {(g?.images ?? []).map((i) => (
          <Card key={i.id} variant="outlined" sx={{ width: 220, opacity: i.removed ? 0.6 : 1 }}>
            <CardMedia component="img" height="140" image={`/api/v1/attachments/${i.fileId}/content`}
              alt={i.caption ?? `Photo of ${propertyNo ?? 'the property'}`} sx={{ objectFit: 'cover' }} />
            <CardContent sx={{ py: 1 }}>
              <Typography variant="body2">{i.caption ?? i.fileName}</Typography>
              <Typography variant="caption" color="text.secondary" component="div">
                {i.takenOn ? `Taken ${formatDate(i.takenOn)} · ` : ''}{fileSize(i.sizeBytes)} · {i.uploadedBy}
              </Typography>
              {i.removed && <Typography variant="caption" color="text.secondary" component="div">
                Removed: {i.removeReason} · kept until {formatDate(i.retainUntil)}
              </Typography>}
            </CardContent>
            {!i.removed && can('fa:asset:manage') && <CardActions><Button size="small" color="error" onClick={() => setRemoving(i)}>Remove</Button></CardActions>}
          </Card>
        ))}
        {g?.images.length === 0 && <Typography variant="body2" color="text.secondary">No photos.</Typography>}
      </Stack>
      {can('fa:asset:manage') && g?.settingsInForce && (
        <Stack direction="row" sx={{ gap: 1, mt: 1.5, alignItems: 'center', flexWrap: 'wrap' }}>
          <TextField size="small" label="Caption" value={caption} onChange={(e) => setCaption(e.target.value)} sx={{ width: 190 }} />
          <TextField size="small" type="date" label="Taken on" value={takenOn} onChange={(e) => setTakenOn(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} sx={{ width: 190 }} />
          <input ref={input} type="file" accept="image/png,image/jpeg" hidden aria-label="Photo file"
            onChange={(e) => { const f = e.target.files?.[0]; if (f) add.mutate(f, { onSuccess: () => setCaption('') }); e.target.value = '' }} />
          <Button variant="outlined" disabled={full || add.isPending} onClick={() => input.current?.click()}>{full ? 'Photo limit reached' : 'Add a photo'}</Button>
        </Stack>
      )}
      {removing && (
        <ReasonDialog open title="Remove the photo" description="It leaves the gallery; the file is kept for the retention period." confirmLabel="Remove" danger
          busy={remove.isPending} error={remove.error} onClose={() => { remove.reset(); setRemoving(null) }}
          onConfirm={(reason) => remove.mutate({ image: removing, reason }, { onSuccess: () => setRemoving(null) })} />
      )}
    </Box>
  )
}
