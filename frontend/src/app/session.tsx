import { useQuery } from '@tanstack/react-query'
import { createContext, useContext, type ReactNode } from 'react'
import { api } from '../api/client'
import type { Me } from '../api/types'

interface Session {
  me: Me
  /** Presentation only: hides UI the user cannot use. The server re-checks every request (MP §3.2). */
  can: (permission: string) => boolean
}

const SessionContext = createContext<Session | null>(null)

export function SessionProvider({ children, fallback }: { children: ReactNode; fallback: ReactNode }) {
  const query = useQuery({ queryKey: ['me'], queryFn: () => api<Me>('/api/v1/me'), staleTime: 60_000 })
  if (!query.data) return <>{fallback}</>
  const me = query.data
  const permissions = new Set(me.permissions)
  return <SessionContext.Provider value={{ me, can: (p) => permissions.has(p) }}>{children}</SessionContext.Provider>
}

export function useSession(): Session {
  const session = useContext(SessionContext)
  if (!session) throw new Error('useSession outside SessionProvider')
  return session
}

/** For tests and storybook-like previews. */
export function StaticSession({ me, children }: { me: Me; children: ReactNode }) {
  const permissions = new Set(me.permissions)
  return <SessionContext.Provider value={{ me, can: (p) => permissions.has(p) }}>{children}</SessionContext.Provider>
}
