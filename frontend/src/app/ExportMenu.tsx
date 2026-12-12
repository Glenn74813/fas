import { Alert, Button, Menu, MenuItem } from '@mui/material'
import { useRef, useState } from 'react'
import { describeError, downloadPost } from '../api/client'
import { collectSheets } from './exportTables'

/**
 * "Export" (TOR 7.8): saves every table the screen (or dialog) shows as an Excel workbook, one sheet per table, or as
 * CSV, or prints it (the browser's print dialog also saves as PDF). Amounts stay numbers and codes stay text.
 *
 * @param scope where to look for tables: the page's main area by default, or a dialog's content
 */
export function ExportMenu({ title, subtitle, scope, size = 'medium' }: { title: string; subtitle?: string; scope?: () => ParentNode | null; size?: 'small' | 'medium' }) {
  const anchor = useRef<HTMLButtonElement>(null)
  const [open, setOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<{ text: string } | null>(null)
  const root = () => scope?.() ?? anchor.current?.closest('main') ?? document
  const save = async (format: 'xlsx' | 'csv') => {
    setOpen(false)
    const sheets = collectSheets(root(), title)
    if (sheets.length === 0) {
      setMessage({ text: 'There is no table on the screen yet. Run the report or list first.' })
      return
    }
    setBusy(true)
    try {
      await downloadPost('/api/v1/reports/export-table', { title, subtitle, format, sheets }, `export.${format}`)
    } catch (e) {
      setMessage({ text: describeError(e) })
    } finally {
      setBusy(false)
    }
  }
  return (
    <>
      <Button ref={anchor} size={size} variant="outlined" disabled={busy} onClick={() => setOpen(true)} aria-haspopup="menu" sx={{ displayPrint: 'none' }}>
        Export
      </Button>
      <Menu anchorEl={anchor.current} open={open} onClose={() => setOpen(false)}>
        <MenuItem onClick={() => void save('xlsx')}>Excel workbook (.xlsx)</MenuItem>
        <MenuItem onClick={() => void save('csv')}>CSV file (.csv)</MenuItem>
        <MenuItem onClick={() => { setOpen(false); window.print() }}>Print or save as PDF</MenuItem>
      </Menu>
      {message && <Alert severity="warning" onClose={() => setMessage(null)} sx={{ py: 0, displayPrint: 'none' }}>{message.text}</Alert>}
    </>
  )
}
