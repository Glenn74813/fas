import { describe, expect, it } from 'vitest'
import type { ValidationField, ValidationRule } from '../api/types'
import { checksFor, cleanRule, comparableFields, conditionFields, conditionsFor, describeRule, newRule, ruleReady, splitValues } from './validation'

const fields: ValidationField[] = [
  { key: 'description', label: 'Description', kind: 'TEXT', line: false },
  { key: 'totalDebit', label: 'Total debit', kind: 'AMOUNT', line: false },
  { key: 'documentDate', label: 'Document date', kind: 'DATE', line: false },
  { key: 'postingDate', label: 'Posting date', kind: 'DATE', line: false },
  { key: 'accountCode', label: 'Account code', kind: 'TEXT', line: true },
  { key: 'particulars', label: 'Line particulars', kind: 'TEXT', line: true },
]

const rule = (r: Partial<ValidationRule>): ValidationRule => ({ ...newRule(fields), name: 'A rule', ...r })

describe('validation rules', () => {
  it('offers the checks and conditions that fit the kind of field', () => {
    expect(checksFor('AMOUNT')).toEqual(['REQUIRED', 'MIN', 'MAX', 'BETWEEN', 'SAME_AS_FIELD', 'NOT_SAME_AS_FIELD', 'AT_MOST_FIELD', 'AT_LEAST_FIELD'])
    expect(checksFor('DATE')).toEqual(['REQUIRED', 'NOT_FUTURE', 'MAX_AGE_DAYS', 'BETWEEN', 'SAME_AS_FIELD', 'NOT_SAME_AS_FIELD', 'AT_MOST_FIELD', 'AT_LEAST_FIELD'])
    expect(checksFor('TEXT')).toContain('STARTS_WITH')
    expect(conditionsFor('TEXT')).toEqual(['IS', 'IS_NOT', 'BLANK', 'NOT_BLANK', 'STARTS_WITH', 'BETWEEN', 'SAME_AS_FIELD', 'NOT_SAME_AS_FIELD'])
    // a record rule may not depend on a line; a line rule may depend on either
    expect(conditionFields(fields, 'description').map((f) => f.key)).toEqual(['totalDebit', 'documentDate', 'postingDate'])
    expect(conditionFields(fields, 'particulars').map((f) => f.key)).toEqual(['description', 'totalDebit', 'documentDate', 'postingDate', 'accountCode'])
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

  it('compares with ranges, prefixes and other fields (TOR 2.1.12)', () => {
    expect(comparableFields(fields, 'documentDate', false).map((f) => f.key)).toEqual(['postingDate'])
    expect(comparableFields(fields, 'particulars', false).map((f) => f.key)).toEqual(['description'])
    expect(comparableFields(fields, 'particulars', true).map((f) => f.key)).toEqual(['description', 'accountCode'])
    expect(describeRule(rule({ field: 'documentDate', check: 'AT_MOST_FIELD', otherField: 'postingDate' }), fields))
      .toBe('Document date is not more than (not after) Posting date')
    expect(describeRule(rule({ field: 'accountCode', check: 'BETWEEN', values: ['10101010', '10199999'] }), fields))
      .toBe('Account code is from 10101010 to 10199999')
    expect(describeRule(rule({ field: 'particulars', when: { field: 'accountCode', op: 'STARTS_WITH', values: ['502'] } }), fields))
      .toBe('Line particulars is required when Account code starts with 502')
    expect(describeRule(rule({ field: 'description', when: { field: 'documentDate', op: 'LESS_THAN_FIELD', values: null, otherField: 'postingDate' } }), fields))
      .toBe('Description is required when Document date is less than (before) Posting date')
    expect(ruleReady(rule({ field: 'accountCode', check: 'BETWEEN', values: ['1'] }))).toBe(false)
    expect(ruleReady(rule({ field: 'documentDate', check: 'AT_MOST_FIELD' }))).toBe(false)
    expect(ruleReady(rule({ field: 'documentDate', check: 'AT_MOST_FIELD', otherField: 'postingDate' }))).toBe(true)
    expect(ruleReady(rule({ when: { field: 'documentDate', op: 'MORE_THAN_FIELD', values: null } }))).toBe(false)
    expect(cleanRule(rule({ check: 'REQUIRED', otherField: 'x', values: ['a'] }))).toMatchObject({ otherField: null, values: null })
    expect(cleanRule(rule({ field: 'accountCode', check: 'BETWEEN', values: ['1', '2'] }))).toMatchObject({ values: ['1', '2'] })
  })
})
