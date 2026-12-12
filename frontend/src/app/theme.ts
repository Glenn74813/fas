import { createTheme } from '@mui/material'

// A light, government-enterprise look in the colours of the PCSO logo: its blue for identity and actions, its gold as
// the accent and its red for errors, on calm blue-grey surfaces and white cards. Always light: the system is used for
// long sessions of reading tables and forms, and prints the same.
export const brand = {
  blue: '#0038a8', // the logo's blue
  blueDark: '#002a80',
  blueDeep: '#001f5c', // the menu panel
  blueLight: '#3a66c4',
  gold: '#fcd116', // the logo's gold
  goldDark: '#c99a00',
  red: '#ce1126', // the logo's red
}
const ink = '#14213d'
const muted = '#56627a'
const line = '#e0e6f1'

export const theme = createTheme({
  palette: {
    mode: 'light',
    primary: { main: brand.blue, dark: brand.blueDark, light: brand.blueLight, contrastText: '#ffffff' },
    secondary: { main: brand.gold, dark: brand.goldDark, light: '#fde272', contrastText: ink },
    success: { main: '#1e7a46' },
    warning: { main: '#b26a00' },
    error: { main: brand.red },
    info: { main: '#1c5fd4' },
    background: { default: '#f1f4fa', paper: '#ffffff' },
    text: { primary: ink, secondary: muted },
    divider: line,
    action: { hover: '#eef3fc', selected: '#e1e9f8' },
  },
  shape: { borderRadius: 8 },
  typography: {
    fontFamily: '"Segoe UI", system-ui, -apple-system, Roboto, "Helvetica Neue", Arial, sans-serif',
    fontSize: 14,
    h5: { fontWeight: 650, letterSpacing: '-0.01em', color: ink },
    h6: { fontWeight: 600, fontSize: '1.05rem' },
    subtitle1: { fontWeight: 600 },
    subtitle2: { fontWeight: 600, color: ink },
    button: { textTransform: 'none', fontWeight: 600 },
  },
  components: {
    MuiCssBaseline: {
      styleOverrides: {
        body: { backgroundColor: '#f1f4fa' },
        '@media print': { body: { backgroundColor: '#ffffff' }, '.no-print': { display: 'none !important' } },
      },
    },
    MuiButton: {
      defaultProps: { disableElevation: true },
      styleOverrides: { root: { borderRadius: 6, paddingInline: 14 }, sizeSmall: { paddingInline: 10 } },
    },
    // Fields are compact (about two inches) in filter bars and side-by-side forms instead of each taking a whole row;
    // they still fill a column (stacked dialog forms stretch them), a dialog when they sit directly in it, and the table
    // cell they are in. :where() keeps these at the specificity of a component's own sx, which wins.
    MuiTextField: {
      defaultProps: { size: 'small', fullWidth: true },
      styleOverrides: {
        // The context only sets the defaults (CSS variables); the field's own size uses them, so a field's sx width or
        // minWidth always wins over the context.
        root: {
          width: 'var(--fas-field-width, auto)',
          minWidth: 'var(--fas-field-min, 200px)',
          '*:where(.MuiDialogContent-root) > &': { '--fas-field-width': '100%' },
          // Side by side in a dialog's row, fields share the row rather than push past the dialog's edge.
          '*:where(.MuiDialogContent-root .MuiStack-root) > &': { '--fas-field-min': '140px' },
          // In a table the field fills its column, and the column is at least as wide as what the field holds: text (a
          // label, description or particulars) gets room to read, an amount room for millions with centavos, a date its
          // picker, a choice its usual options. The input's built-in size of about 20 characters must not widen it.
          '*:where(.MuiTableCell-root) &': { '--fas-field-width': '100%', '--fas-field-min': '200px', '& input.MuiInputBase-input': { width: 0, minWidth: '100%' } },
          '*:where(.MuiTableCell-root) &:where(:has(input[inputmode="decimal"], input[inputmode="numeric"]))': { '--fas-field-min': '130px' },
          '*:where(.MuiTableCell-root) &:where(:has(input[type="date"]))': { '--fas-field-min': '160px' },
          '*:where(.MuiTableCell-root) &:where(:has(.MuiSelect-select))': { '--fas-field-min': '150px' },
          // In a picker (Autocomplete) the picker's own width governs; the field inside fills it.
          '*:where(.MuiAutocomplete-root) > &': { '--fas-field-width': '100%', '--fas-field-min': '0px' },
        },
      },
    },
    // A searchable dropdown sizes itself as a field does: compact in a filter bar, filling a dialog, a column or a cell.
    // The context only sets the defaults (CSS variables), so a dropdown's own sx width or minWidth wins.
    MuiAutocomplete: {
      styleOverrides: {
        root: {
          width: 'var(--fas-field-width, auto)',
          minWidth: 'var(--fas-field-min, 200px)',
          '*:where(.MuiDialogContent-root) > &': { '--fas-field-width': '100%' },
          '*:where(.MuiDialogContent-root .MuiStack-root) > &': { '--fas-field-min': '140px' },
          '*:where(.MuiTableCell-root) &': { '--fas-field-width': '100%', '--fas-field-min': '170px' },
        },
      },
    },
    MuiPaper: { styleOverrides: { root: { backgroundImage: 'none' }, outlined: { borderColor: line } } },
    MuiAppBar: { defaultProps: { elevation: 0 } },
    MuiDialog: { styleOverrides: { paper: { borderRadius: 12 } } },
    MuiDialogTitle: { styleOverrides: { root: { fontWeight: 650, borderBottom: `1px solid ${line}`, marginBottom: 12 } } },
    // A field placed first in a dialog keeps room for its floating label instead of being cut off by the title's line.
    MuiDialogContent: { styleOverrides: { root: { '.MuiDialogTitle-root + &&': { paddingTop: 8 } } } },
    MuiDialogActions: { styleOverrides: { root: { borderTop: `1px solid ${line}`, padding: '12px 20px' } } },
    MuiTabs: {
      styleOverrides: {
        root: { borderBottom: `1px solid ${line}`, minHeight: 44 },
        indicator: { height: 3, borderRadius: '3px 3px 0 0' },
      },
    },
    MuiTab: { styleOverrides: { root: { textTransform: 'none', fontWeight: 600, minHeight: 44, color: muted } } },
    MuiTable: { styleOverrides: { root: { backgroundColor: '#ffffff' } } },
    MuiTableCell: {
      styleOverrides: {
        root: { borderBottom: `1px solid ${line}`, paddingTop: 9, paddingBottom: 9 },
        head: {
          fontWeight: 650,
          fontSize: '0.75rem',
          letterSpacing: '0.03em',
          textTransform: 'uppercase',
          color: muted,
          backgroundColor: '#f4f7fd',
        },
        footer: { fontWeight: 650, color: ink, fontSize: '0.875rem', backgroundColor: '#f4f7fd' },
      },
    },
    // A row of fields lines up on its first line: a cell that stacks two fields no longer pushes its neighbours to the
    // middle, and plain text, buttons and tick boxes beside the fields sit level with them.
    MuiTableRow: {
      styleOverrides: {
        root: {
          '&.MuiTableRow-hover:hover': { backgroundColor: '#f0f5fe' },
          '&:where(:has(.MuiInputBase-root)) > .MuiTableCell-root': { verticalAlign: 'top' },
          '&:where(:has(.MuiInputBase-root)) > .MuiTableCell-root:where(:not(:has(.MuiInputBase-root)))': { paddingTop: 19 },
          '&:where(:has(.MuiInputBase-root)) > .MuiTableCell-root:where(:not(:has(.MuiInputBase-root)):has(.MuiButtonBase-root, .MuiChip-root))': { paddingTop: 14 },
          '&:where(:has(.MuiInputBase-root)) > .MuiTableCell-root:where(:not(:has(.MuiInputBase-root)):has(.MuiCheckbox-root, .MuiSwitch-root, .MuiRadio-root))': { paddingTop: 9 },
        },
      },
    },
    MuiChip: { styleOverrides: { root: { fontWeight: 600 }, sizeSmall: { height: 22 } } },
    MuiAlert: { styleOverrides: { root: { borderRadius: 8 } } },
    MuiListSubheader: { styleOverrides: { root: { lineHeight: '30px', backgroundColor: 'transparent' } } },
  },
})
