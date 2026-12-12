import { Autocomplete, TextField, createFilterOptions } from '@mui/material'
import type { SxProps, TextFieldProps, Theme } from '@mui/material'
import { Children, Fragment, isValidElement } from 'react'
import type { ReactNode } from 'react'

/** The most choices a list shows at once; typing narrows the list to the ones that match. */
export const PICK_LIMIT = 100

export interface PickOption {
  value: string | number
  /** What is searched and what shows in the box once chosen. */
  label: string
  /** What shows in the list, when it is more than the label. */
  node?: ReactNode
  disabled?: boolean
}

function text(node: ReactNode): string {
  if (node === null || node === undefined || typeof node === 'boolean') return ''
  if (typeof node === 'string' || typeof node === 'number') return String(node)
  if (Array.isArray(node)) return node.map(text).join('')
  if (isValidElement<{ children?: ReactNode }>(node)) return text(node.props.children)
  return ''
}

/** The choices written as `<MenuItem value=…>` children, as every dropdown here writes them. */
function fromChildren(children: ReactNode, out: PickOption[] = []): PickOption[] {
  Children.forEach(children, (child) => {
    if (!isValidElement<{ value?: unknown; children?: ReactNode; disabled?: boolean }>(child)) return
    if (child.type === Fragment) {
      fromChildren(child.props.children, out)
    } else if (child.props.value !== undefined && child.props.value !== null) {
      const value = child.props.value as string | number
      out.push({ value, label: text(child.props.children).trim() || String(value), node: child.props.children, disabled: child.props.disabled })
    }
  })
  return out
}

const narrow = createFilterOptions<PickOption>({ limit: PICK_LIMIT, stringify: (o) => `${o.label} ${o.value}` })

type Changed = { target: { value: string; name?: string } }

/**
 * A searchable dropdown: click to see the choices, or type part of a name or code to find one. It takes the same
 * properties and `<MenuItem>` children as a `TextField select`, or a list of `options`, and reports a choice the same
 * way (`e.target.value`), so a form reads it as before. At most {@link PICK_LIMIT} choices show at once; typing brings
 * up the rest. A value already on a record that the list no longer offers still shows, so editing never loses it.
 */
export function PickField({ children, options, value, onChange, sx, label, required, error, helperText, disabled, size, placeholder, name, slotProps, noOptionsText, freeSolo, fullWidth: _fullWidth, ...rest }: Omit<TextFieldProps, 'onChange' | 'select' | 'value'> & {
  options?: PickOption[]
  value: unknown
  onChange?: (e: Changed) => void
  noOptionsText?: string
  /** Also takes what is typed when it is not on the list: the list then suggests what is already on record. */
  freeSolo?: boolean
}) {
  const list = options ?? fromChildren(children)
  const current = value === null || value === undefined ? '' : (value as string | number)
  const blank = list.find((o) => o.value === '')
  const selected = list.find((o) => String(o.value) === String(current)) ?? (current === '' ? null : { value: current, label: String(current) })
  const slots = (slotProps ?? {}) as { htmlInput?: Record<string, unknown>; input?: Record<string, unknown>; inputLabel?: Record<string, unknown>; select?: { SelectDisplayProps?: Record<string, unknown> } }
  const aria = { ...(slots.input ?? {}), ...(slots.select?.SelectDisplayProps ?? {}), ...(slots.htmlInput ?? {}) }
  const dataTestId = (rest as Record<string, unknown>)['data-testid'] as string | undefined
  return (
    <Autocomplete<PickOption, false, boolean, boolean> size={size ?? 'small'} options={list} value={selected} sx={sx as SxProps<Theme>} disabled={disabled}
      autoHighlight selectOnFocus handleHomeEndKeys blurOnSelect={!freeSolo} filterOptions={narrow} disableClearable={!blank && Boolean(required)}
      freeSolo={freeSolo} getOptionLabel={(o) => (typeof o === 'string' ? o : o.label)} getOptionDisabled={(o) => Boolean(o.disabled)} isOptionEqualToValue={(a, b) => String(a.value) === String(typeof b === 'string' ? b : b.value)}
      onChange={(_, o) => onChange?.({ target: { value: typeof o === 'string' ? o : o ? (o.value as string) : ((blank?.value ?? '') as string), name } })}
      onInputChange={freeSolo ? (_, typed, reason) => { if (reason === 'input') onChange?.({ target: { value: typed, name } }) } : undefined}
      // the list is as wide as its longest choice needs (never narrower than the box), so a long name reads on one line
      slotProps={{ popper: { placement: 'bottom-start', style: { width: 'max-content', minWidth: 220, maxWidth: 'min(560px, 92vw)' } } }}
      noOptionsText={noOptionsText ?? 'Nothing matches'} data-testid={dataTestId}
      renderOption={({ key, ...props }, o) => <li key={`${key}-${o.value}`} {...props}>{o.node ?? o.label}</li>}
      renderInput={(params) => (
        <TextField {...params} label={label} required={required} error={error} helperText={helperText} placeholder={placeholder} name={name}
          slotProps={{ ...params.slotProps, inputLabel: { ...params.slotProps.inputLabel, ...(slots.inputLabel ?? {}) }, htmlInput: { ...params.slotProps.htmlInput, ...aria } }} />
      )} />
  )
}
