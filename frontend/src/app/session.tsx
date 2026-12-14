import { useQuery } from '@tanstack/react-query'
import { createContext, useContext, useEffect, type ReactNode } from 'react'
import { api } from '../api/client'
import type { Me, MyOffice } from '../api/types'

interface Session {
  me: Me
  /** Presentation only: hides UI the user cannot use. The server re-checks every request (MP §3.2). */
  can: (permission: string) => boolean
  /** True when a grant covers every office; office pickers then offer every office (Inc 167). */
  headOffice: boolean
  /** The offices the user's scoped grants name, by name. */
  offices: MyOffice[]
}

/** The session value for a user: permissions, and where they work (Inc 167). */
export function sessionOf(me: Me): Session {
  const permissions = new Set(me.permissions)
  return { me, can: (p) => permissions.has(p), headOffice: me.headOffice ?? true, offices: me.offices ?? [] }
}

const SessionContext = createContext<Session | null>(null)

/** How often a working user's session is renewed. Well under the server's idle timeout (30 min by default). */
export const KEEP_ALIVE_MS = 4 * 60_000

/**
 * Keeps the server session alive while the user is working in the page (typing, clicking, scrolling, moving the
 * mouse) even if nothing is sent to the server, e.g. while filling a long form or reading a report. A user who does
 * nothing for the server's idle timeout is still signed out, as the security policy requires.
 */
export function useKeepAlive(enabled: boolean) {
  useEffect(() => {
    if (!enabled) return
    let active = false
    const mark = () => { active = true }
    const events = ['keydown', 'pointerdown', 'pointermove', 'wheel', 'scroll', 'touchstart'] as const
    events.forEach((e) => window.addEventListener(e, mark, { passive: true, capture: true }))
    const timer = window.setInterval(() => {
      if (!active || document.visibilityState !== 'visible') return
      active = false
      api<Me>('/api/v1/me').catch(() => undefined) // a 401 here sends the user to sign in, as any other call does
    }, KEEP_ALIVE_MS)
    return () => {
      window.clearInterval(timer)
      events.forEach((e) => window.removeEventListener(e, mark, { capture: true }))
    }
  }, [enabled])
}

export function SessionProvider({ children, fallback }: { children: ReactNode; fallback: ReactNode }) {
  const query = useQuery({ queryKey: ['me'], queryFn: () => api<Me>('/api/v1/me'), staleTime: 60_000 })
  useKeepAlive(!!query.data)
  if (!query.data) return <>{fallback}</>
  return <SessionContext.Provider value={sessionOf(query.data)}>{children}</SessionContext.Provider>
}

export function useSession(): Session {
  const session = useContext(SessionContext)
  if (!session) throw new Error('useSession outside SessionProvider')
  return session
}

/** For tests and storybook-like previews. */
export function StaticSession({ me, children }: { me: Me; children: ReactNode }) {
  return <SessionContext.Provider value={sessionOf(me)}>{children}</SessionContext.Provider>
}
