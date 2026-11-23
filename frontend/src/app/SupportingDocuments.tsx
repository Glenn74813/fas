import { Box, Button, Stack, Table, TableBody, TableCell, TableHead, TableRow, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api, upload } from '../api/client'
import { ErrorAlert, formatDateTime, useAction } from './components'

interface Listing {
  ownerName: string
  canAttach: boolean
  documents: { attachmentId: string; kind: string; fileName: string; uploadedBy: string | null; uploadedAt: string }[]
}

/**
 * The supporting documents filed with a voucher, journal, invoice, receipt or liquidation (PD 1445 s.4(6)). Files are
 * checked and scanned when added and cannot be removed afterwards. {@code suggested} lists the kinds the document still
 * needs, offered as quick choices.
 */
export function SupportingDocuments({ ownerType, ownerRef, suggested = [] }: { ownerType: string; ownerRef: string; suggested?: string[] }) {
  const key = ['supporting-documents', ownerType, ownerRef]
  const list = useQuery({ queryKey: key, queryFn: () => api<Listing>(`/api/v1/supporting-documents/${ownerType}/${ownerRef}`) })
  const [kind, setKind] = useState('')
  const add = useAction((p: { kind: string; file: File }) => {
    const form = new FormData()
    form.append('file', p.file)
    return upload(`/api/v1/supporting-documents/${ownerType}/${ownerRef}?kind=${encodeURIComponent(p.kind)}`, form)
  }, [key, ['voucher-document-check']])
  const docs = list.data?.documents ?? []
  return (
    <Box sx={{ mt: 2 }}>
      <Typography variant="subtitle2" gutterBottom>Supporting documents</Typography>
      <ErrorAlert error={list.error ?? add.error} />
      {docs.length > 0 ? (
        <Table size="small" aria-label="Supporting documents">
          <TableHead><TableRow><TableCell>Document</TableCell><TableCell>File</TableCell><TableCell>Added by</TableCell><TableCell>Added</TableCell></TableRow></TableHead>
          <TableBody>
            {docs.map((d) => (
              <TableRow key={d.attachmentId}>
                <TableCell>{d.kind}</TableCell>
                <TableCell><a href={`/api/v1/attachments/${d.attachmentId}/content`}>{d.fileName}</a></TableCell>
                <TableCell>{d.uploadedBy ?? ''}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(d.uploadedAt)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      ) : list.data && <Typography variant="body2" color="text.secondary">None filed yet.</Typography>}
      {list.data?.canAttach && (
        <Stack direction="row" sx={{ gap: 1, mt: 1, alignItems: 'center', flexWrap: 'wrap' }}>
          {suggested.filter((s) => !docs.some((d) => d.kind.toLowerCase() === s.toLowerCase())).map((s) =>
            <Button key={s} size="small" variant={kind === s ? 'contained' : 'outlined'} onClick={() => setKind(s)}>{s}</Button>)}
          <TextField size="small" label="Document" placeholder="e.g. Sales invoice" value={kind} onChange={(e) => setKind(e.target.value)} sx={{ minWidth: 240 }} />
          <Button size="small" component="label" disabled={!kind.trim() || add.isPending}>
            Attach file…
            <input hidden type="file" accept=".pdf,.png,.jpg,.jpeg,.doc,.docx,.xls,.xlsx,.csv,.txt"
              onChange={(e) => { const f = e.target.files?.[0]; e.target.value = ''; if (f) add.mutate({ kind: kind.trim(), file: f }, { onSuccess: () => setKind('') }) }} />
          </Button>
        </Stack>
      )}
    </Box>
  )
}
