interface Env {
  BACKEND_ORIGIN?: string
}

const PROXIED_PATHS = ['/api', '/oauth2', '/login', '/dev-login']

export const onRequest: PagesFunction<Env> = async (context) => {
  const url = new URL(context.request.url)
  const isProxied = PROXIED_PATHS.some(
    (path) => url.pathname === path || url.pathname.startsWith(`${path}/`),
  )

  if (!isProxied) return context.next()

  const origin = context.env.BACKEND_ORIGIN?.trim()
  if (!origin) {
    return new Response('BACKEND_ORIGIN is not configured', { status: 503 })
  }

  let backend: URL
  try {
    backend = new URL(origin)
  } catch {
    return new Response('BACKEND_ORIGIN is invalid', { status: 500 })
  }

  backend.pathname = `${backend.pathname.replace(/\/$/, '')}${url.pathname}`
  backend.search = url.search

  const headers = new Headers(context.request.headers)
  headers.set('X-Forwarded-Host', url.host)
  headers.set('X-Forwarded-Proto', url.protocol.replace(':', ''))
  headers.set('X-Forwarded-Port', url.port || (url.protocol === 'https:' ? '443' : '80'))

  const response = await fetch(new Request(backend, {
    method: context.request.method,
    headers,
    body: context.request.body,
    redirect: 'manual',
  }))

  const responseHeaders = new Headers(response.headers)
  const location = responseHeaders.get('Location')
  if (location) {
    try {
      const redirected = new URL(location, backend)
      if (
        redirected.origin === backend.origin ||
        location.startsWith(backend.origin)
      ) {
        redirected.protocol = url.protocol
        redirected.host = url.host
        responseHeaders.set('Location', redirected.toString())
      }
    } catch {
      // Relative and malformed locations do not need rewriting.
    }
  }

  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers: responseHeaders,
  })
}
