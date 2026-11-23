import { describe, expect, it } from 'vitest'
import type { ApiKeyView } from '../api/types'
import { fileSize } from './AssetPhotos'
import { keyState, plusDays } from './SystemClients'

const key = (k: Partial<ApiKeyView>): ApiKeyView => ({ id: '1', name: 'k', prefix: 'fas_x', status: 'ACTIVE', createdAt: '', expiresAt: '', lastUsedAt: null,
  revokedAt: null, revokeReason: null, expired: false, ...k })

describe('system clients', () => {
  it('names the state of a key', () => {
    expect(keyState(key({})).label).toBe('Active')
    expect(keyState(key({ expired: true })).label).toBe('Expired')
    expect(keyState(key({ status: 'REVOKED', expired: true })).label).toBe('Revoked')
  })

  it('counts expiry days across months and leap years', () => {
    expect(plusDays('2026-10-27', 90)).toBe('2027-01-25')
    expect(plusDays('2028-02-28', 1)).toBe('2028-02-29')
  })
})


describe('property photos', () => {
  it('shows file sizes plainly', () => {
    expect(fileSize(350 * 1024)).toBe('350 KB')
    expect(fileSize(1.25 * 1024 * 1024)).toBe('1.3 MB')
    expect(fileSize(10)).toBe('1 KB')
  })
})

describe('property activity', () => {
  const e = (id: number) => ({ id, at: '', date: '', event: '', propertyNo: null, description: '', document: null, officeCode: null, amount: null, statusAfter: null, by: '' })
  it('puts new entries first without repeats and keeps the latest', async () => {
    const { mergeEntries, KEEP } = await import('./PropertyActivity')
    expect(mergeEntries([e(3), e(2)], [e(5), e(3)]).map((x) => x.id)).toEqual([5, 3, 2])
    expect(mergeEntries(Array.from({ length: KEEP }, (_, i) => e(i)), [e(9999)])).toHaveLength(KEEP)
  })
})

describe('standard item codes', () => {
  it('fills a request line from the item master', async () => {
    const { withCatalogItem } = await import('./ProcurementPage')
    const item = { code: 'PEN-BLK', name: 'Ballpen, black', unit: 'box', active: true, stocked: true, standardCode: null }
    expect(withCatalogItem({ itemCode: 'pen-blk', description: '', unit: 'pc' }, item)).toEqual({ itemCode: 'PEN-BLK', description: 'Ballpen, black', unit: 'box' })
    expect(withCatalogItem({ itemCode: 'pen-blk', description: 'Blue pens', unit: '' }, item).description).toBe('Blue pens')
    expect(withCatalogItem({ itemCode: 'x', description: '', unit: 'pc' }, undefined).unit).toBe('pc')
  })
})

describe('role dashboards', () => {
  it('groups figures by area in menu order', async () => {
    const { byArea } = await import('./HomePage')
    const f = (code: string, area: string) => ({ code, area, label: code, link: '/', value: 1, kind: 'COUNT' as const, note: null, attention: false })
    expect(byArea([f('a', 'Payables'), f('b', 'Accounting'), f('c', 'Payables'), f('d', 'Other')], ['Accounting', 'Payables'])
      .map((x) => `${x.area}:${x.figures.map((y) => y.code).join('')}`)).toEqual(['Accounting:b', 'Payables:ac', 'Other:d'])
  })
})

describe('framework agreements', () => {
  it('offers only approved request lines with the item code and unit', async () => {
    const { callableLines } = await import('./FrameworkAgreements')
    const line = (id: string, itemCode: string | null, unit: string, remaining: number) => ({ id, lineNo: 1, orgUnitCode: '', orgUnitId: '', accountCode: '', itemCode,
      description: '', unit, quantity: 1, unitCost: 1, amount: 1, orderedQty: 0, cancelledQty: 0, remaining })
    const pr = (status: string, lines: ReturnType<typeof line>[]) => ({ status, prNo: 'PR-1', lines }) as never
    const prs = [pr('APPROVED', [line('a', 'PEN', 'box', 5), line('b', 'PEN', 'pc', 5), line('c', 'PEN', 'BOX', 0), line('d', null, 'box', 3)]),
      pr('PENDING_APPROVAL', [line('e', 'PEN', 'box', 5)])]
    expect(callableLines(prs, { itemCode: 'PEN', unit: 'box' }).map((x) => x.line.id)).toEqual(['a'])
    expect(callableLines(prs, { itemCode: null, unit: 'box' }).map((x) => x.line.id)).toEqual(['a', 'd'])
  })
})

describe('account fields', () => {
  it('asks for the accounts that fit each field', async () => {
    const { ACCOUNTS, accountQuery } = await import('../app/AccountField')
    expect(accountQuery(ACCOUNTS.expense)).toBe('types=EXPENSE&detail=true&control=EXCLUDE')
    expect(accountQuery(ACCOUNTS.purchase, '2026-10-27')).toBe('types=EXPENSE&types=ASSET&detail=true&control=EXCLUDE&asOf=2026-10-27')
    expect(accountQuery(ACCOUNTS.control)).toBe('detail=true&control=ONLY')
    expect(accountQuery(ACCOUNTS.report)).toBe('detail=false&control=ANY')
  })
})
