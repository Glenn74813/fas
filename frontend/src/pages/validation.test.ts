import { describe, expect, it } from 'vitest'
import type { ValidationField, ValidationRule } from '../api/types'
import { checksFor, cleanRule, conditionFields, conditionsFor, describeRule, newRule, ruleReady, splitValues } from './validation'

const fields: ValidationField[] = [
  { key: 'description', label: 'Description', kind: 'TEXT', line: false },
  { key: 'totalDebit', label: 'Total debit', kind: 'AMOUNT', line: false },
  { key: 'accountCode', label: 'Account code', kind: 'TEXT', line: true },
  { key: 'particulars', label: 'Line particulars', kind: 'TEXT', line: true },
]

const rule = (r: Partial<ValidationRule>): ValidationRule => ({ ...newRule(fields), name: 'A rule', ...r })

describe('validation rules', () => {
  it('offers the checks and conditions that fit the kind of field', () => {
    expect(checksFor('AMOUNT')).toEqual(['REQUIRED', 'MIN', 'MAX'])
    expect(checksFor('DATE')).toEqual(['REQUIRED', 'NOT_FUTURE', 'MAX_AGE_DAYS'])
    expect(conditionsFor('TEXT')).toEqual(['IS', 'IS_NOT', 'BLANK', 'NOT_BLANK'])
    // a record rule may not depend on a line; a line rule may depend on either
    expect(conditionFields(fields, 'description').map((f) => f.key)).toEqual(['totalDebit'])
    expect(conditionFields(fields, 'particulars').map((f) => f.key)).toEqual(['description', 'totalDebit', 'accountCode'])
  })

  it('puts a rule into words', () => {
    expect(describeRule(rule({ field: 'particulars', when: { field: 'accountCode', op: 'IS', values: ['5020301000', '5029999000'] } }), fields))
      .toBe('Line particulars is required when Account code is 5020301000, 5029999000')
    expect(describeRule(rule({ field: 'totalDebit', check: 'MAX', number: 1000000 }), fields)).toBe('Total debit is at most 1,000,000')
    expect(describeRule(rule({ field: 'description', check: 'MIN_LENGTH', number: 12, when: { field: 'totalDebit', op: 'NOT_BLANK', values: null } }), fields))
      .toBe('Description has at least 12 characters when Total debit is filled in')
  })

  it('keeps only the inputs a rule uses, and says when it is ready', () => {
    const r = rule({ check: 'ONE_OF', number: 5, text: 'x', values: splitValues(' A, ,B ') , message: '  ' })
    expect(cleanRule(r)).toMatchObject({ number: null, text: null, values: ['A', 'B'], message: null, when: null })
    expect(ruleReady(r)).toBe(true)
    expect(ruleReady(rule({ check: 'MAX_LENGTH' }))).toBe(false)
    expect(ruleReady(rule({ name: ' ' }))).toBe(false)
    expect(ruleReady(rule({ when: { field: 'totalDebit', op: 'MORE_THAN', values: [] } }))).toBe(false)
  })
})
