// FAS demo gateway Worker. The Pages site (https://<project>.pages.dev) hands it every request for the
// backend: /api/*, the sign-in paths (/oauth2/*, /login/*) the local portal's demo sign-in page (/dev-login),
// buyers' e-invoice links (/e-invoice/<token>) and suppliers' confirmation links (/supplier-confirmation/<token>).
// It forwards them to the backend on the host PC, reached through a Cloudflare quick tunnel, so the browser
// only ever talks to one origin and the frontend needs no changes.
//
// BACKEND_ORIGIN (the tunnel address) and GATEWAY_KEY are secrets set by cloudflare/demo-backend.sh. The key
// goes to the backend on every request; the local portal refuses requests that arrive through Cloudflare
// without it, so the tunnel address cannot be used to bypass the site's passcode.

const FORWARDED = /^\/(api\/|oauth2\/|login(\/|$)|dev-login$|e-invoice\/|supplier-confirmation\/)/;
// Cloudflare returns these when the tunnel behind BACKEND_ORIGIN is gone or the PC is off.
const BACKEND_DOWN = new Set([502, 503, 504, 521, 522, 523, 524, 530]);
const DOWN = 'The demo backend is not reachable. Is the host PC on and cloudflare/demo-backend.sh running?';

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (!FORWARDED.test(url.pathname)) {
      return problem(404, 'Not Found', 'Not found.');
    }
    const origin = (env.BACKEND_ORIGIN || '').trim().replace(/\/+$/, '');
    if (!origin) {
      return problem(503, 'Service Unavailable', 'The demo backend address is not set. Run cloudflare/demo-backend.sh on the host PC.');
    }

    const headers = new Headers(request.headers);
    const clientIp = request.headers.get('CF-Connecting-IP');
    if (clientIp) headers.set('X-Forwarded-For', clientIp);
    headers.set('X-Forwarded-Proto', 'https');
    headers.set('X-Forwarded-Host', url.host);
    headers.delete('Authorization'); // the site passcode (Basic) is for Cloudflare only, never for the backend
    if (env.GATEWAY_KEY) headers.set('X-FAS-Gateway-Key', env.GATEWAY_KEY);

    const hasBody = !['GET', 'HEAD'].includes(request.method);
    let response;
    try {
      response = await fetch(origin + url.pathname + url.search, {
        method: request.method,
        headers,
        body: hasBody ? request.body : undefined,
        redirect: 'manual',
      });
    } catch {
      return problem(503, 'Service Unavailable', DOWN);
    }
    if (BACKEND_DOWN.has(response.status) && !response.headers.get('content-type')?.includes('json')) {
      return problem(503, 'Service Unavailable', DOWN);
    }

    // The backend builds absolute redirects (sign-in, sign-out) with its own host, the tunnel's.
    // Point them back at the site so the browser never leaves it.
    const location = response.headers.get('Location');
    if (location) {
      try {
        const target = new URL(location, origin);
        if (target.origin === new URL(origin).origin) {
          const rewritten = new Response(response.body, response);
          rewritten.headers.set('Location', `${url.origin}${target.pathname}${target.search}${target.hash}`);
          return rewritten;
        }
      } catch {
        // a malformed Location is passed on unchanged
      }
    }
    return response;
  },
};

function problem(status, title, detail) {
  return new Response(JSON.stringify({ status, title, detail }), {
    status,
    headers: { 'content-type': 'application/problem+json', 'cache-control': 'no-store' },
  });
}
