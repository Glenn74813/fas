import { render } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { QrCode } from './PropertyOps'

describe('QR code', () => {
  it('draws one square per dark module inside a four-module quiet zone', () => {
    const { container } = render(<QrCode rows={['101', '010', '111']} label="QR test" />)
    const svg = container.querySelector('svg')!
    expect(svg.getAttribute('viewBox')).toBe('0 0 11 11')
    const rects = [...svg.querySelectorAll('rect')]
    expect(rects).toHaveLength(1 + 6) // background + dark modules
    expect(rects.slice(1).map((r) => `${r.getAttribute('x')},${r.getAttribute('y')}`)).toEqual(['4,4', '6,4', '5,5', '4,6', '5,6', '6,6'])
  })
})
