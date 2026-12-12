import { describe, expect, it } from 'vitest'
import { checkValue, diffTexts, display, emptyValue, readSettingFile, settingFile, tidy, toText, SETTINGS_GROUP_OF_PAGE } from './settingSchema'
import type { SchemaField } from './settingSchema'

const f = (name: string, label: string, kind: SchemaField['kind'], extra: Partial<SchemaField> = {}): SchemaField => ({
  name, label, kind, required: false, min: null, max: null, unit: null, help: null, options: [], picker: null, fields: [], item: null, key: null,
  maxLength: null, pattern: null, unique: false, ...extra,
})

/** Like the withholding tax table: a table of rows with a distinct code, a fraction, a choice and a list. */
const taxes = f('', 'Taxes', 'TABLE', {
  required: true,
  fields: [
    f('code', 'Code', 'TEXT', { required: true, unique: true }),
    f('rate', 'Rate', 'NUMBER', { required: true, min: 0, max: 1, unit: 'fraction' }),
    f('base', 'Base', 'ENUM', { required: true, options: [{ value: 'GROSS', label: 'Gross amount' }, { value: 'NET_OF_VAT', label: 'Net of VAT' }] }),
    f('categories', 'Categories', 'LIST', { required: true, item: f('', 'Category', 'TEXT') }),
  ],
})

const policy = f('', '', 'OBJECT', {
  fields: [
    f('method', 'Charged to', 'ENUM', { required: true, options: [{ value: 'ALLOWANCE', label: 'Allowance for impairment' }, { value: 'DIRECT', label: 'Directly to expense' }] }),
    f('residualLimit', 'Residual limit', 'NUMBER', { min: 0, unit: 'pesos' }),
    f('prefixes', 'Fund prefixes', 'MAP', { key: f('', 'Fund', 'PICK', { picker: 'FUND' }), item: f('', 'Prefix', 'TEXT', { pattern: '[A-Z]{1,3}' }) }),
    f('enabled', 'Enabled', 'BOOLEAN'),
  ],
})

describe('setting forms', () => {
  it('starts a new value with empty lists and tables and no for yes/no', () => {
    expect(emptyValue(policy)).toEqual({ prefixes: {}, enabled: false })
    expect(emptyValue(taxes)).toEqual([])
  })

  it('words problems by label and row, like the server', () => {
    const problems = checkValue(taxes, [
      { code: 'A', rate: 1.5, base: 'GROSS', categories: ['GOODS'] },
      { code: 'a', base: 'X', categories: [] },
    ])
    expect(problems).toEqual(expect.arrayContaining([
      'Taxes, row 1: Rate must be at most 1',
      'Taxes, row 2: Rate is required',
      'Taxes, row 2: Base must be one of: Gross amount, Net of VAT',
      'Taxes, row 2: Categories needs at least one entry',
      'Taxes: Code: a appears in more than one row',
    ]))
    expect(checkValue(taxes, [])).toEqual(['Taxes needs at least one entry'])
    expect(checkValue(policy, { method: 'DIRECT', prefixes: { CHARITY: 'cf1' } })).toEqual(['Fund prefixes, CHARITY: Prefix is not in the expected form'])
  })

  it('drops empty optional fields and keeps fields the form does not know', () => {
    expect(tidy(policy, { method: 'DIRECT', residualLimit: undefined as never, prefixes: { '': 'X', OPERATING: 'OF' }, enabled: true, extra: 1 }))
      .toEqual({ method: 'DIRECT', prefixes: { OPERATING: 'OF' }, enabled: true, extra: 1 })
    expect(toText(taxes, [{ code: 'WC158', rate: 0.01, base: 'GROSS', categories: ['GOODS', ''] }]))
      .toBe('[{"code":"WC158","rate":0.01,"base":"GROSS","categories":["GOODS"]}]')
  })

  it('shows choices by name, yes/no and fractions as percentages', () => {
    expect(display(policy.fields[0], 'DIRECT')).toBe('Directly to expense')
    expect(display(policy.fields[3], true)).toBe('Yes')
    expect(display(taxes.fields[1], 0.05)).toBe('0.05 (5%)')
  })

  it('compares two versions field by field, matching rows by their code', () => {
    const a = JSON.stringify([{ code: 'WC158', rate: 0.01, base: 'GROSS', categories: ['GOODS'] }, { code: 'WC160', rate: 0.02, base: 'GROSS', categories: ['SERVICES'] }])
    const b = JSON.stringify([{ code: 'WC160', rate: 0.02, base: 'NET_OF_VAT', categories: ['SERVICES'] }, { code: 'WB080', rate: 0.03, base: 'GROSS', categories: ['GOODS'] }])
    expect(diffTexts(taxes, a, b)).toEqual([
      { field: 'Taxes › WC158', before: 'Code: WC158; Rate: 0.01 (1%); Base: Gross amount; Categories: GOODS', after: '(removed)' },
      { field: 'Taxes › WC160 › Base', before: 'Gross amount', after: 'Net of VAT' },
      { field: 'Taxes › WB080', before: '(not there)', after: 'Code: WB080; Rate: 0.03 (3%); Base: Gross amount; Categories: GOODS' },
    ])
    expect(diffTexts(policy, '{"method":"ALLOWANCE","prefixes":{"CHARITY":"CF"}}', '{"method":"DIRECT","prefixes":{"CHARITY":"CF","PRIZE":"PF"}}')).toEqual([
      { field: 'Charged to', before: 'Allowance for impairment', after: 'Directly to expense' },
      { field: 'Fund prefixes › PRIZE', before: '(not there)', after: 'PF' },
    ])
    expect(diffTexts(undefined, '5', '7')).toEqual([{ field: 'Value', before: '5', after: '7' }])
  })

  it('exports a setting to a file and imports it back, refusing another setting\'s file', () => {
    const file = JSON.stringify(settingFile('ap.dst', 'Documentary stamp tax', '{"rate":0.2}', '', '2027-01-01'))
    expect(readSettingFile(file, 'ap.dst')).toEqual({ value: '{"rate":0.2}', effectiveFrom: '2027-01-01' })
    expect(() => readSettingFile(file, 'ap.lgu-shares')).toThrow('This file holds the setting “ap.dst”, not this one.')
    expect(() => readSettingFile('{"x":1}', 'ap.dst')).toThrow('not a settings file')
  })

  it('links each module page to its group of settings', () => {
    expect(SETTINGS_GROUP_OF_PAGE['/receivables']).toBe('AR')
    expect(SETTINGS_GROUP_OF_PAGE['/tax-compliance']).toBe('AP')
    expect(SETTINGS_GROUP_OF_PAGE['/checks']).toBe('CASH')
    expect(SETTINGS_GROUP_OF_PAGE['/revenue']).toBe('REVENUE')
  })
})
