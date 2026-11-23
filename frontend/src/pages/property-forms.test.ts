import { describe, expect, it } from 'vitest'
import { FORMS, formQuery } from './PropertyForms'

describe('property forms', () => {
  it('asks each form for its kind and period', () => {
    expect(formQuery(FORMS.RLSDDSP!, '2026-01-01', '2026-10-26')).toBe('kind=SEMI_EXPENDABLE&from=2026-01-01&to=2026-10-26')
    expect(formQuery(FORMS.IIRUP!, '2026-01-01', '2026-10-26')).toBe('kind=PPE&asOf=2026-10-26')
    expect(formQuery(FORMS.WMR!, '2026-01-01', '2026-10-26')).toBe('from=2026-01-01&to=2026-10-26')
  })

  it('shares the columns of the PPE and semi-expendable versions', () => {
    expect(FORMS.RRSP!.columns).toBe(FORMS.RRP!.columns)
    expect(FORMS.IIRUSP!.columns.length).toBeGreaterThan(5)
  })
})
