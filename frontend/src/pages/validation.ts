import type { ValidationField, ValidationKind, ValidationRule } from '../api/types'

export type CheckInput = 'number' | 'whole' | 'text' | 'values' | 'range' | 'field' | null

export const CHECKS: Record<string, { label: string; kinds: ValidationKind[]; needs: CheckInput }> = {
  REQUIRED: { label: 'is required', kinds: ['TEXT', 'AMOUNT', 'DATE'], needs: null },
  MIN_LENGTH: { label: 'has at least … characters', kinds: ['TEXT'], needs: 'whole' },
  MAX_LENGTH: { label: 'has at most … characters', kinds: ['TEXT'], needs: 'whole' },
  PATTERN: { label: 'matches the format', kinds: ['TEXT'], needs: 'text' },
  ONE_OF: { label: 'is one of', kinds: ['TEXT'], needs: 'values' },
  NOT_ONE_OF: { label: 'is none of', kinds: ['TEXT'], needs: 'values' },
  MIN: { label: 'is at least', kinds: ['AMOUNT'], needs: 'number' },
  MAX: { label: 'is at most', kinds: ['AMOUNT'], needs: 'number' },
  NOT_FUTURE: { label: 'is not in the future', kinds: ['DATE'], needs: null },
  MAX_AGE_DAYS: { label: 'is not older than … days', kinds: ['DATE'], needs: 'whole' },
  STARTS_WITH: { label: 'starts with', kinds: ['TEXT'], needs: 'values' },
  BETWEEN: { label: 'is within the range', kinds: ['TEXT', 'AMOUNT', 'DATE'], needs: 'range' },
  SAME_AS_FIELD: { label: 'is the same as the field', kinds: ['TEXT', 'AMOUNT', 'DATE'], needs: 'field' },
  NOT_SAME_AS_FIELD: { label: 'is not the same as the field', kinds: ['TEXT', 'AMOUNT', 'DATE'], needs: 'field' },
  AT_MOST_FIELD: { label: 'is not more than (not after) the field', kinds: ['AMOUNT', 'DATE'], needs: 'field' },
  AT_LEAST_FIELD: { label: 'is not less than (not before) the field', kinds: ['AMOUNT', 'DATE'], needs: 'field' },
}

/** {@code input}: what the condition compares with besides a list of values: a range or another field. */
export const CONDITIONS: Record<string, { label: string; kinds: ValidationKind[]; values: boolean; input?: 'range' | 'field' }> = {
  IS: { label: 'is', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: true },
  IS_NOT: { label: 'is not', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: true },
  BLANK: { label: 'is blank', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: false },
  NOT_BLANK: { label: 'is filled in', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: false },
  MORE_THAN: { label: 'is more than', kinds: ['AMOUNT'], values: true },
  LESS_THAN: { label: 'is less than', kinds: ['AMOUNT'], values: true },
  AT_LEAST: { label: 'is at least', kinds: ['AMOUNT'], values: true },
  AT_MOST: { label: 'is at most', kinds: ['AMOUNT'], values: true },
  STARTS_WITH: { label: 'starts with', kinds: ['TEXT'], values: true },
  BETWEEN: { label: 'is within the range', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: true, input: 'range' },
  SAME_AS_FIELD: { label: 'is the same as the field', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: false, input: 'field' },
  NOT_SAME_AS_FIELD: { label: 'is not the same as the field', kinds: ['TEXT', 'AMOUNT', 'DATE'], values: false, input: 'field' },
  MORE_THAN_FIELD: { label: 'is more than (after) the field', kinds: ['AMOUNT', 'DATE'], values: false, input: 'field' },
  LESS_THAN_FIELD: { label: 'is less than (before) the field', kinds: ['AMOUNT', 'DATE'], values: false, input: 'field' },
}

export const STATUS_LABELS: Record<string, string> = {
  PENDING_APPROVAL: 'Waiting for approval',
  APPROVED: 'Approved',
  REJECTED: 'Not approved',
  WITHDRAWN: 'Withdrawn',
}

export function checksFor(kind: ValidationKind | undefined): string[] {
  return Object.keys(CHECKS).filter((c) => kind && CHECKS[c]?.kinds.includes(kind))
}

export function conditionsFor(kind: ValidationKind | undefined): string[] {
  return Object.keys(CONDITIONS).filter((c) => kind && CONDITIONS[c]?.kinds.includes(kind))
}

/** Fields a rule's condition may test: a rule on the record cannot depend on a line. */
export function conditionFields(fields: ValidationField[], ruleField: string): ValidationField[] {
  const own = fields.find((f) => f.key === ruleField)
  return fields.filter((f) => f.key !== ruleField && (own?.line || !f.line))
}

/**
 * Fields a value may be compared with (the *_FIELD checks and conditions, TOR 2.1.12): of the same kind, not the field
 * itself, and no line field when the rule is on the record.
 */
export function comparableFields(fields: ValidationField[], field: string, lineRule: boolean): ValidationField[] {
  const own = fields.find((f) => f.key === field)
  return fields.filter((f) => own && f.key !== field && f.kind === own.kind && (lineRule || !f.line))
}

export function newRule(fields: ValidationField[]): ValidationRule {
  const first = fields[0]
  return { id: null, name: '', field: first?.key ?? '', check: 'REQUIRED', number: null, text: null, values: null, when: null, message: null, otherField: null }
}

/** Splits a typed list ("A, B") into values. */
export function splitValues(text: string): string[] {
  return text.split(',').map((v) => v.trim()).filter((v) => v.length > 0)
}

const amount = (n: number) => n.toLocaleString('en-PH', { maximumFractionDigits: 2 })

/** One rule in words, e.g. "Line particulars is required when Account code is 5020301000". */
export function describeRule(rule: ValidationRule, fields: ValidationField[]): string {
  const label = (key: string) => fields.find((f) => f.key === key)?.label ?? key
  const c = CHECKS[rule.check]
  let text = `${label(rule.field)} `
  if (!c) return text + rule.check
  if (rule.check === 'MIN_LENGTH' || rule.check === 'MAX_LENGTH' || rule.check === 'MAX_AGE_DAYS') {
    text += c.label.replace('…', String(rule.number ?? '…'))
  } else if (c.needs === 'number') {
    text += `${c.label} ${rule.number == null ? '…' : amount(rule.number)}`
  } else if (c.needs === 'values') {
    text += `${c.label} ${(rule.values ?? []).join(', ')}`
  } else if (c.needs === 'text') {
    text += `${c.label} ${rule.text ?? ''}`
  } else if (c.needs === 'range') {
    text += `is from ${rule.values?.[0] ?? '…'} to ${rule.values?.[1] ?? '…'}`
  } else if (c.needs === 'field') {
    text += `${c.label.replace(' the field', '')} ${rule.otherField ? label(rule.otherField) : '…'}`
  } else {
    text += c.label
  }
  if (rule.when) {
    const w = CONDITIONS[rule.when.op]
    if (w?.input === 'range') {
      text += ` when ${label(rule.when.field)} is from ${rule.when.values?.[0] ?? '…'} to ${rule.when.values?.[1] ?? '…'}`
    } else if (w?.input === 'field') {
      text += ` when ${label(rule.when.field)} ${w.label.replace(' the field', '')} ${rule.when.otherField ? label(rule.when.otherField) : '…'}`
    } else {
      text += ` when ${label(rule.when.field)} ${w?.label ?? rule.when.op}`
      if (w?.values) text += ` ${(rule.when.values ?? []).join(', ')}`
    }
  }
  return text
}

/** Drops the inputs a rule's check or condition does not use, ready to send. */
export function cleanRule(rule: ValidationRule): ValidationRule {
  const needs = CHECKS[rule.check]?.needs
  const when = rule.when && rule.when.field
    ? {
        field: rule.when.field,
        op: rule.when.op,
        values: CONDITIONS[rule.when.op]?.values ? rule.when.values ?? [] : null,
        otherField: CONDITIONS[rule.when.op]?.input === 'field' ? rule.when.otherField ?? null : null,
      }
    : null
  return {
    ...rule,
    name: rule.name.trim(),
    number: needs === 'number' || needs === 'whole' ? rule.number : null,
    text: needs === 'text' ? rule.text : null,
    values: needs === 'values' || needs === 'range' ? rule.values ?? [] : null,
    otherField: needs === 'field' ? rule.otherField ?? null : null,
    when,
    message: rule.message?.trim() ? rule.message.trim() : null,
  }
}

/** A rule is ready to propose once it has a name and every input its check and condition need. */
export function ruleReady(rule: ValidationRule): boolean {
  const needs = CHECKS[rule.check]?.needs
  if (!rule.name.trim() || !rule.field || !CHECKS[rule.check]) return false
  if ((needs === 'number' || needs === 'whole') && (rule.number == null || Number.isNaN(rule.number))) return false
  if (needs === 'text' && !rule.text) return false
  if (needs === 'values' && !(rule.values?.length)) return false
  if (needs === 'range' && !(rule.values?.length === 2 && rule.values.every((v) => v.trim()))) return false
  if (needs === 'field' && !rule.otherField) return false
  if (rule.when && rule.when.field) {
    const w = CONDITIONS[rule.when.op]
    if (w?.input === 'range' && !(rule.when.values?.length === 2 && rule.when.values.every((v) => v.trim()))) return false
    if (w?.input === 'field' && !rule.when.otherField) return false
    if (w?.values && !w.input && !(rule.when.values?.length)) return false
  }
  return true
}
