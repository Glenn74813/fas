import { describe, expect, it } from 'vitest'
import { PESOS, foreignBody, rateInUse } from './ForeignCurrencyFields'

describe('foreign currency on documents (TOR 1.14)', () => {
  it('sends no currency for pesos', () => {
    expect(foreignBody(PESOS)).toEqual({ currency: null, fxRate: null, fxRateReason: null })
    expect(foreignBody({ currency: 'PHP', fxRate: '50', fxRateReason: 'x' })).toEqual({ currency: null, fxRate: null, fxRateReason: null })
  })

  it('sends an own rate only with the currency, and its reason with it', () => {
    expect(foreignBody({ currency: 'USD', fxRate: '', fxRateReason: 'ignored' })).toEqual({ currency: 'USD', fxRate: null, fxRateReason: null })
    expect(foreignBody({ currency: 'USD', fxRate: ' 57.25 ', fxRateReason: " Bank's rate " })).toEqual({ currency: 'USD', fxRate: '57.25', fxRateReason: "Bank's rate" })
  })

  it('uses the own rate when typed, else the approved one', () => {
    expect(rateInUse({ currency: 'USD', fxRate: '', fxRateReason: '' }, 56.3)).toBe(56.3)
    expect(rateInUse({ currency: 'USD', fxRate: '57', fxRateReason: '' }, 56.3)).toBe(57)
    expect(rateInUse({ currency: 'USD', fxRate: 'abc', fxRateReason: '' }, undefined)).toBeUndefined()
  })
})
