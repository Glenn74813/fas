// Runs for every request to the Pages site.
//  1. Site passcode: the local portal lets anyone choose a demo user (including administrators), so the
//     whole site sits behind a passcode (HTTP Basic, any user name). DEMO_PASSCODE is a Pages secret set by
//     cloudflare/deploy.sh; without it the site is open.
//     A buyer's e-invoice link (/e-invoice/<token>) and a supplier's confirmation link
//     (/supplier-confirmation/<token>) are the exceptions.
//  2. Backend paths go to the gateway Worker (service binding GATEWAY); everything else is the built frontend.

const BACKEND = /^\/(api\/|oauth2\/|login(\/|$)|dev-login$|e-invoice\/|supplier-confirmation\/)/;
// A buyer's link to an e-invoice (and its BIR JSON). The buyer has no passcode; the link's random token is the key,
// and the page shows only that one document. Only these two GET paths skip the passcode.
const BUYER_LINK = /^\/e-invoice\/[A-Za-z0-9_-]{40,64}(\/data\.json)?$/;
// A supplier's link to its balance confirmation letter (TOR 14.3): opened (GET) and answered (POST, a plain form) without
// the passcode; the random token is the key and the page shows only that one letter.
const SUPPLIER_LINK = /^\/supplier-confirmation\/[A-Za-z0-9_-]{40,64}$/;

export async function onRequest(context) {
  const { request, env } = context;
  const passcode = (env.DEMO_PASSCODE || '').trim();
  const path = new URL(request.url).pathname;
  const buyerLink = (request.method === 'GET' && BUYER_LINK.test(path))
    || ((request.method === 'GET' || request.method === 'POST') && SUPPLIER_LINK.test(path));
  if (passcode && !buyerLink && !(await authorized(request, passcode))) {
    return new Response('The FAS demo needs a passcode. Ask the person who shared this link.', {
      status: 401,
      headers: {
        'WWW-Authenticate': 'Basic realm="PCSO FAS demo", charset="UTF-8"',
        'content-type': 'text/plain; charset=utf-8',
        'cache-control': 'no-store',
      },
    });
  }
  const url = new URL(request.url);
  if (BACKEND.test(url.pathname)) {
    return env.GATEWAY.fetch(request);
  }
  // The SPA has its own routes (/journals/123 …): unknown paths get index.html, as the backend does.
  const response = await context.next();
  if (response.status === 404 && request.method === 'GET' && !url.pathname.includes('.')) {
    return env.ASSETS.fetch(new Request(new URL('/', url), request));
  }
  return response;
}

async function authorized(request, passcode) {
  const header = request.headers.get('Authorization') || '';
  if (!header.startsWith('Basic ')) return false;
  let decoded;
  try {
    decoded = atob(header.slice(6));
  } catch {
    return false;
  }
  const given = decoded.slice(decoded.indexOf(':') + 1);
  return equal(given, passcode);
}

// Compares two strings without returning early, so response time does not reveal the passcode.
async function equal(a, b) {
  const enc = new TextEncoder();
  const [ha, hb] = await Promise.all([crypto.subtle.digest('SHA-256', enc.encode(a)), crypto.subtle.digest('SHA-256', enc.encode(b))]);
  const x = new Uint8Array(ha);
  const y = new Uint8Array(hb);
  let diff = 0;
  for (let i = 0; i < x.length; i++) diff |= x[i] ^ y[i];
  return diff === 0;
}
