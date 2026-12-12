// Captures every screen and tab of the running local portal (:8181) for the bid's Statement of Compliance annexes.
// Read-only: it opens screens and tabs, never saves. Run from the repo root:
//   source .tools/env.sh && PLAYWRIGHT_BROWSERS_PATH=.tools/ms-playwright node docs/bid/tools/capture.mjs
// Output: docs/bid/build/shots/*.jpg and docs/bid/build/shots.json
import { createRequire } from 'node:module'
import { mkdirSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { fillParameters, textBoxes } from './collect.mjs'

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '../../..')
const require = createRequire(path.join(root, 'frontend/package.json'))
const { chromium } = require('@playwright/test')

const BASE = process.env.FAS_BASE ?? 'http://localhost:8181'
const OUT = process.env.SHOTS_OUT ?? path.join(root, 'docs/bid/build/shots')
mkdirSync(OUT, { recursive: true })

const ONLY = process.env.ONLY ? new RegExp(process.env.ONLY) : null // e.g. ONLY='^(ledgers|checks)$' for a trial run
const ROUTES = ['', 'journals', 'recurring-journals', 'ledgers', 'statements', 'accounts', 'periods', 'posting-rules',
  'foreign-currency', 'cost-allocation', 'cash', 'checks', 'bank-reconciliation', 'petty-cash', 'payables',
  'payment-requests', 'expense-schedules', 'ap-ledger', 'supplier-confirmations', 'suppliers', 'receivables', 'employee-receivables', 'billing', 'revenue',
  'budget', 'procurement', 'inventory', 'property', 'property-losses', 'my-accountability', 'management-reports',
  'adhoc-reports', 'tasks', 'workflow', 'delegations', 'notifications', 'alerts', 'imports', 'organization', 'access',
  'configuration', 'numbering', 'validation-rules', 'document-templates', 'integrations', 'audit', 'operations',
  'coa-findings', 'cash-exceptions', 'profile']

const settle = async (page) => {
  await page.waitForLoadState('networkidle', { timeout: 20000 }).catch(() => {})
  await page.waitForTimeout(700)
}

const browser = await chromium.launch()
const context = await browser.newContext({ viewport: { width: 1440, height: 900 }, colorScheme: 'light' })
const page = await context.newPage()
// Demo sign-in keeps one session per user: if someone else signs in as Demo All Roles meanwhile, this session ends and
// pages fall back to the sign-in page, so sign in again before taking the screen.
const signIn = async () => {
  await page.goto(`${BASE}/dev-login`)
  await page.getByRole('button', { name: /^Demo All Roles/ }).click()
  await page.waitForURL(`${BASE}/`)
  await settle(page)
}
await signIn()

const shots = []
let n = 0
const take = async (route, tab) => {
  n += 1
  const file = `s${String(n).padStart(3, '0')}.jpg`
  if (page.url().includes('/dev-login')) console.log('SIGNED OUT at', route, tab ?? '')
  const heading = (await page.locator('main h1, h1').first().textContent({ timeout: 2000 }).catch(() => ''))?.trim() ?? ''
  await page.screenshot({ path: path.join(OUT, file), type: 'jpeg', quality: 82 })
  shots.push({ file, route: `/${route}`, tab, heading, els: await textBoxes(page) })
  console.log(file, `/${route}`, tab ?? '', heading)
}

for (const route of ROUTES) {
  if (ONLY && !ONLY.test(route)) continue
  try {
    await page.goto(`${BASE}/${route}`)
    await settle(page)
    if (page.url().includes('/dev-login')) {
      console.log('signed out; signing in again')
      await signIn()
      await page.goto(`${BASE}/${route}`)
      await settle(page)
    }
    const tabs = page.locator('main [role=tab]')
    const count = await tabs.count()
    if (count === 0) {
      await fillParameters(page, settle)
      await take(route, null)
      continue
    }
    for (let i = 0; i < count; i++) {
      const tab = tabs.nth(i)
      const name = ((await tab.textContent()) ?? '').trim()
      if (!(await tab.isEnabled())) continue
      await tab.click()
      await settle(page)
      await fillParameters(page, settle)
      await page.mouse.move(0, 0)
      await take(route, name)
    }
  } catch (e) {
    console.log('skip', route, String(e).split('\n')[0])
  }
}

if (!ONLY) writeFileSync(path.join(root, 'docs/bid/build/shots.json'), JSON.stringify(shots, null, 2))
else if (process.env.SHOTS_MANIFEST) writeFileSync(process.env.SHOTS_MANIFEST, JSON.stringify(shots, null, 2)) // a partial re-capture, merged by hand
await browser.close()
console.log(`${shots.length} screenshots`)
