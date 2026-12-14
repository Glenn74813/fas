import { describe, expect, it } from 'vitest'
import { HELP } from '../app/help'
import { NAV } from '../app/nav'
import { lookupsLine } from './AssistantPage'

describe('AI assistant', () => {
  it('is listed under Overview for holders of its permission, with help', () => {
    const item = NAV.find((n) => n.path === '/assistant')
    expect(item?.group).toBe('Overview')
    expect(item?.anyOf).toEqual(['ai:assistant:use'])
    expect(HELP['/assistant']?.tasks.length).toBeGreaterThan(0)
  })

  it('says in words what was looked up, leaving out the list of datasets', () => {
    expect(lookupsLine(null)).toBeNull()
    expect(lookupsLine('list_report_datasets')).toBeNull()
    expect(lookupsLine('list_report_datasets, run_report')).toBe('Looked up an ad hoc report.')
    expect(lookupsLine('run_report, my_dashboard')).toBe('Looked up an ad hoc report and your dashboard figures.')
  })
})
