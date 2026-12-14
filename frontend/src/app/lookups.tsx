import { useQuery } from '@tanstack/react-query'
import type { ComponentProps } from 'react'
import { api } from '../api/client'
import type { Agent, Asset, CatalogItem, EmployeeDebtor, InvItem, Ref, Supplier, UnitNode, User } from '../api/types'
import { scopeUnits } from './offices'
import { PickField } from './PickField'
import { useSession } from './session'
import type { PickOption } from './PickField'

/**
 * Searchable dropdowns over the records already in the system, so a form never asks anyone to type a code from memory.
 * Each takes the value the form keeps (a code, a number or an ID) and lists the records by code and name. Where a list
 * cannot be read (no permission to see it), the field takes what is typed, as before.
 */
type Field = Omit<ComponentProps<typeof PickField>, 'options' | 'children'>

function useList<T>(key: string, url: string, enabled = true) {
  return useQuery({ queryKey: ['lookup', key], queryFn: () => api<T[]>(url), staleTime: 60_000, retry: false, enabled })
}

function Lookup<T>({ list, option, ...field }: Field & { list: { data?: T[]; isError: boolean }; option: (row: T) => PickOption | null }) {
  const options = (list.data ?? []).map(option).filter((o): o is PickOption => o !== null)
  return <PickField {...field} options={options} freeSolo={field.freeSolo || list.isError} />
}

export interface Permission {
  code: string
  module: string
  description: string
}

export function usePermissions() {
  return useList<Permission>('permissions', '/api/v1/workflow/permissions')
}

const AREA: Record<string, string> = {
  acct: 'Accounting', ap: 'Payables', ar: 'Receivables', aud: 'Audit trail', bill: 'Billing', brec: 'Bank reconciliation', bud: 'Budget', cash: 'Cash',
  cfg: 'Settings', chk: 'Checks', coa: 'COA audit', doc: 'Documents', fa: 'Property', iam: 'Users and access', imp: 'Uploads', intg: 'Integrations',
  inv: 'Supplies', ops: 'Operations', org: 'Organization', proc: 'Procurement', rev: 'Revenue', rpt: 'Reports', sup: 'Suppliers', wf: 'Approvals',
}

/** A permission, chosen by what it allows ("Approve journal entries and reversals"), not by its code. */
export function PermissionField(field: Field & { blank?: string }) {
  const { blank, ...rest } = field
  const list = usePermissions()
  const area = (p: Permission) => AREA[p.code.split(':')[0] ?? ''] ?? p.module
  const options: PickOption[] = (list.data ?? []).map((p) => ({ value: p.code, label: `${area(p)}: ${p.description}` }))
  return <PickField {...rest} options={blank ? [{ value: '', label: blank }, ...options] : options} freeSolo={list.isError} />
}

/** An office, kept by its code. `types` narrows the list (e.g. only branches); a branch user sees only their offices (Inc 167). */
export function UnitCodeField({ types, blank, ...field }: Field & { types?: string[]; blank?: string }) {
  const session = useSession()
  const list = useList<UnitNode>('units', '/api/v1/org/units')
  const rows = scopeUnits(list.data ?? [], session).filter((u) => !types || types.includes(u.unitType.toUpperCase()))
  const options: PickOption[] = rows.map((u) => ({ value: u.code, label: `${u.code} · ${u.name}` }))
  return <PickField {...field} options={blank ? [{ value: '', label: blank }, ...options] : options} freeSolo={list.isError} />
}

/** An office, kept by its ID; a branch user sees only their offices (Inc 167). */
export function UnitIdField(field: Field) {
  const session = useSession()
  const list = useList<UnitNode>('units', '/api/v1/org/units')
  const scoped = { data: list.data ? scopeUnits(list.data, session) : undefined, isError: list.isError }
  return <Lookup {...field} list={scoped} option={(u) => ({ value: u.id, label: `${u.code} · ${u.name}` })} />
}

export function FundCodeField(field: Field) {
  return <Lookup {...field} list={useList<Ref>('funds', '/api/v1/org/funds')} option={(f) => ({ value: f.code, label: f.name })} />
}

/** A lotto agent, kept by its agency code. */
export function AgentField(field: Field) {
  return <Lookup {...field} list={useList<Agent>('agents', '/api/v1/ar/agents')} option={(a) => ({ value: a.agencyCode, label: `${a.agencyCode} · ${a.agencyName}` })} />
}

/** An employee, kept by employee number. */
export function EmployeeField(field: Field) {
  return <Lookup {...field} list={useList<EmployeeDebtor>('employees', '/api/v1/ar/employees')} option={(e) => ({ value: e.employeeNo, label: `${e.employeeNo} · ${e.name}` })} />
}

/** An active supplier, kept by its code. */
export function SupplierField(field: Field) {
  return <Lookup {...field} list={useList<Supplier>('suppliers-active', '/api/v1/suppliers?q=&status=ACTIVE')}
    option={(x) => ({ value: x.code, label: `${x.code} · ${x.name ?? x.tradeName ?? ''}` })} />
}

/** What each Trans Code (an account's subledger type) is called on a voucher. */
export const TRANS_CODE_NAMES: Record<string, string> = { SUPPLIER: 'Supplier', EMPLOYEE: 'Employee', AGENT: 'Lotto agent' }

/**
 * The Trans Party of a journal line on a control account, listed from the records its Trans Code (the account's
 * subledger type) names: suppliers, employees or lotto agents. Any other code takes what is typed.
 */
export function TransPartyField({ code, ...field }: Field & { code?: string | null }) {
  switch (code) {
    case 'SUPPLIER': return <SupplierField {...field} />
    case 'EMPLOYEE': return <EmployeeField {...field} />
    case 'AGENT': return <AgentField {...field} />
    default: return <PickField {...field} freeSolo options={[]} />
  }
}

/** A supply item from the item master, kept by its code. `onPick` gives the whole item, to fill the rest of a line. */
export function ItemField({ onPick, onChange, ...field }: Field & { onPick?: (item: InvItem) => void }) {
  const list = useList<InvItem>('items', '/api/v1/inventory/items')
  return (
    <Lookup {...field} list={list} option={(i) => ({ value: i.itemCode, label: `${i.itemCode} · ${i.name}` })}
      onChange={(e) => {
        onChange?.(e)
        const item = (list.data ?? []).find((i) => i.itemCode === e.target.value)
        if (item) onPick?.(item)
      }} />
  )
}

/** An item of the procurement catalogue, kept by its code; what is typed is kept too, for an item not yet in it. */
export function CatalogItemField({ onPick, onChange, ...field }: Field & { onPick?: (item: CatalogItem) => void }) {
  const list = useList<CatalogItem>('catalog-items', '/api/v1/procurement/items?q=')
  return (
    <Lookup {...field} freeSolo list={list} option={(i) => (i.active ? { value: i.code, label: `${i.code} · ${i.name}` } : null)}
      onChange={(e) => {
        onChange?.(e)
        const item = (list.data ?? []).find((i) => i.code === e.target.value)
        if (item) onPick?.(item)
      }} />
  )
}

/** A person who signs in, kept by sign-in name. */
export function SignInField(field: Field) {
  // only someone who may see the user list is offered it; anyone else types the sign-in name, as before
  const { can } = useSession()
  return (
    <Lookup {...field} freeSolo list={useList<User>('users', '/api/v1/iam/users', can('iam:user:read'))}
      option={(u) => (u.upn && u.status === 'ACTIVE' && u.accountType === 'USER' ? { value: u.upn, label: `${u.displayName ?? u.upn} · ${u.upn}` } : null)} />
  )
}

/** A property item, kept by its property number. */
export function PropertyNoField(field: Field) {
  return (
    <Lookup {...field} list={useList<Asset>('assets', '/api/v1/property/assets')}
      option={(a) => (a.propertyNo ? { value: a.propertyNo, label: `${a.propertyNo} · ${a.description}` } : null)} />
  )
}

/** A box that takes any text and suggests what other records already use (a unit of measure, a bank, a product line). */
export function SuggestField({ values, ...field }: Field & { values: (string | null | undefined)[] }) {
  const seen = [...new Set(values.map((v) => (v ?? '').trim()).filter(Boolean))].sort((a, b) => a.localeCompare(b))
  return <PickField {...field} freeSolo options={seen.map((v) => ({ value: v, label: v }))} />
}
