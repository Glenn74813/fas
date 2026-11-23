import { describe, expect, it } from 'vitest'
import { draftTotals, pesoEquivalent } from './JournalsPage'
import { foreignAmount, rateText } from './ForeignCurrencyPage'

describe('peso equivalent of a foreign amount', () => {
  it('is exact to the centavo, as the server books it', () => {
    expect(pesoEquivalent('1000.00', 56.1)).toBe('56100.00')
    expect(pesoEquivalent('0.1', 56.123)).toBe('5.61')
    expect(pesoEquivalent('1', 0.005)).toBe('0.01') // half up
    expect(pesoEquivalent('1', 0.00499999)).toBe('0.00')
    expect(pesoEquivalent('12345', 0.37125)).toBe('4583.08')
  })
  it('is empty for what is not an amount or a rate', () => {
    expect(pesoEquivalent('abc', 56)).toBe('')
    expect(pesoEquivalent('10', 0)).toBe('')
  })
  it('feeds the balance check in pesos', () => {
    expect(draftTotals([{ debit: pesoEquivalent('1000', 56.1), credit: '' }, { debit: '', credit: '56100.00' }]).balanced).toBe(true)
  })
})

describe('foreign amounts and rates on screen', () => {
  it('show the currency code and the rate without needless zeros', () => {
    expect(foreignAmount(1250, 'USD')).toBe('USD 1,250.00')
    expect(foreignAmount(500, 'JPY', 0)).toBe('JPY 500')
    expect(rateText(56.1)).toBe('56.10')
    expect(rateText(0.37125)).toBe('0.37125')
  })
})
