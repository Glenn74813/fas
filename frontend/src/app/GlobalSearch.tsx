import { Autocomplete, Box, InputAdornment, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { api } from '../api/client'
import { searchAll, type SearchHit } from './globalSearchModel'
import { Icon } from './icons'
import { visibleNav } from './nav'
import { useSession } from './session'
import type { SettingsCatalog } from './settingSchema'

/**
 * The search box in the header, beside the bell: finds screens, how-tos from the help and settings by name or by what
 * they are for, and opens the one chosen. Ctrl+K (or / outside a text field) moves the cursor to it.
 */
export function GlobalSearch() {
  const { can } = useSession()
  const navigate = useNavigate()
  const input = useRef<HTMLInputElement>(null)
  const [text, setText] = useState('')
  const [used, setUsed] = useState(false)
  const screens = useMemo(() => visibleNav(can), [can])
  const catalog = useQuery({
    queryKey: ['config-catalog'],
    queryFn: () => api<SettingsCatalog>('/api/v1/config/catalog'),
    enabled: used && can('cfg:config:read'),
    staleTime: 5 * 60_000,
  })
  const hits = useMemo(() => searchAll(text, screens, catalog.data?.settings), [text, screens, catalog.data])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const typing = e.target instanceof HTMLElement && (e.target.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName))
      if ((e.key === 'k' && (e.ctrlKey || e.metaKey)) || (e.key === '/' && !typing)) {
        e.preventDefault()
        input.current?.focus()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  const open = (hit: SearchHit | null) => {
    if (!hit) return
    navigate(hit.to)
    setText('')
    input.current?.blur()
  }

  return (
    <Autocomplete<SearchHit, false, false, false>
      size="small"
      options={hits}
      filterOptions={(o) => o}
      groupBy={(h) => h.kind}
      getOptionLabel={(h) => h.label}
      isOptionEqualToValue={(a, b) => a.kind === b.kind && a.label === b.label && a.to === b.to}
      value={null}
      inputValue={text}
      onInputChange={(_, v, reason) => { if (reason !== 'reset') setText(v) }}
      onChange={(_, h) => open(h)}
      onFocus={() => setUsed(true)}
      open={text.trim().length > 0}
      noOptionsText="Nothing found. Try another word, e.g. a screen, a form or a setting."
      blurOnSelect
      clearOnEscape
      sx={{ width: { xs: 150, sm: 280, md: 360 }, flexShrink: 1 }}
      slotProps={{ popper: { sx: { minWidth: 360 } } }}
      renderOption={({ key, ...props }, h) => (
        <Box component="li" key={key} {...props} sx={{ display: 'block !important' }}>
          <Typography variant="body2" sx={{ fontWeight: 600 }}>{h.label}</Typography>
          <Typography variant="caption" color="text.secondary">{h.detail}</Typography>
        </Box>
      )}
      renderInput={(params) => (
        <TextField
          {...params}
          inputRef={input}
          placeholder="Search screens, how-tos, settings"
          slotProps={{
            ...params.slotProps,
            htmlInput: { ...params.slotProps.htmlInput, 'aria-label': 'Search the system' },
            input: {
              ...params.slotProps.input,
              startAdornment: (
                <InputAdornment position="start" sx={{ color: 'text.secondary', ml: 0.5 }}>
                  <Icon name="search" fontSize="small" />
                </InputAdornment>
              ),
            },
          }}
          sx={{
            '& .MuiOutlinedInput-root': { bgcolor: 'common.white', borderRadius: 2 },
            '& .MuiOutlinedInput-notchedOutline': { border: 'none' },
          }}
        />
      )}
    />
  )
}
