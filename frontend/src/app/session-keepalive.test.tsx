import { renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.fn(() => Promise.resolve({}))
vi.mock('../api/client', () => ({ api: (...args: unknown[]) => api(...(args as [])) }))

import { KEEP_ALIVE_MS, useKeepAlive } from './session'

describe('session keep-alive', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    api.mockClear()
  })
  afterEach(() => vi.useRealTimers())

  it('renews the session only when the user worked in the page since the last renewal', () => {
    renderHook(() => useKeepAlive(true))
    vi.advanceTimersByTime(KEEP_ALIVE_MS)
    expect(api).not.toHaveBeenCalled() // idle: the server's idle timeout still applies

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'a' }))
    vi.advanceTimersByTime(KEEP_ALIVE_MS)
    expect(api).toHaveBeenCalledTimes(1)
    expect(api).toHaveBeenCalledWith('/api/v1/me')

    vi.advanceTimersByTime(KEEP_ALIVE_MS)
    expect(api).toHaveBeenCalledTimes(1) // no new activity, no renewal
  })

  it('does nothing before the user is signed in', () => {
    renderHook(() => useKeepAlive(false))
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'a' }))
    vi.advanceTimersByTime(KEEP_ALIVE_MS * 2)
    expect(api).not.toHaveBeenCalled()
  })
})
