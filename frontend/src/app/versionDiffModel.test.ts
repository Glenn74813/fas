import { describe, expect, it } from 'vitest'
import { collapse, sideBySide, type DiffLine } from './versionDiffModel'

const same = (n: number, text: string): DiffLine => ({ change: 'SAME', leftNo: n, rightNo: n, text })

describe('template version comparison', () => {
  it('pairs a removed line with the added line that replaces it', () => {
    const rows = sideBySide([same(1, 'a'), { change: 'REMOVED', leftNo: 2, rightNo: null, text: 'old' },
      { change: 'ADDED', leftNo: null, rightNo: 2, text: 'new' }, { change: 'ADDED', leftNo: null, rightNo: 3, text: 'extra' }, same(3, 'z')])
    expect(rows).toHaveLength(4)
    expect(rows[1]!.left?.text).toBe('old')
    expect(rows[1]!.right?.text).toBe('new')
    expect(rows[2]!.left).toBeNull()
    expect(rows[2]!.right?.text).toBe('extra')
  })

  it('hides long unchanged runs but keeps context around changes', () => {
    const lines: DiffLine[] = Array.from({ length: 20 }, (_, i) => same(i + 1, `l${i}`))
    lines[10] = { change: 'ADDED', leftNo: null, rightNo: 11, text: 'x' }
    const out = collapse(lines, (l) => l.change === 'SAME', 2)
    expect(out[0]).toBeNull()
    expect(out.filter((x) => x !== null)).toHaveLength(5)
    expect(out[out.length - 1]).toBeNull()
  })
})
