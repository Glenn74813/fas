// Extra screenshots of key dialogs for the Statement of Compliance (read-only: dialogs are opened, never saved).
// Run after capture.mjs, from the repo root (same environment). Appends to docs/bid/build/shots.json.
import { createRequire } from 'node:module'
import { readFileSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { textBoxes } from './collect.mjs'

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '../../..')
const require = createRequire(path.join(root, 'frontend/package.json'))
const { chromium } = require('@playwright/test')
const BASE = process.env.FAS_BASE ?? 'http://localhost:8181'
const OUT = path.join(root, 'docs/bid/build/shots')
const manifest = path.join(root, 'docs/bid/build/shots.json')
const shots = JSON.parse(readFileSync(manifest, 'utf8')).filter((s) => !s.file.startsWith('x'))

const settle = async (page) => {
  await page.waitForLoadState('networkidle', { timeout: 20000 }).catch(() => {})
  await page.waitForTimeout(800)
}
const browser = await chromium.launch()
const page = await (await browser.newContext({ viewport: { width: 1440, height: 900 }, colorScheme: 'light' })).newPage()
await page.goto(`${BASE}/dev-login`)
await page.getByRole('button', { name: /^Demo All Roles/ }).click()
await page.waitForURL(`${BASE}/`)

let n = 0
const take = async (route, tab) => {
  n += 1
  const file = `x${String(n).padStart(2, '0')}.jpg`
  await page.screenshot({ path: path.join(OUT, file), type: 'jpeg', quality: 82 })
  shots.push({ file, route, tab, els: await textBoxes(page) })
  console.log(file, route, tab)
}
const step = async (label, fn) => {
  try {
    await fn()
  } catch (e) {
    console.log('skip', label, String(e).split('\n')[0])
  }
  await page.keyboard.press('Escape').catch(() => {})
  await page.keyboard.press('Escape').catch(() => {})
}

await step('new journal', async () => {
  await page.goto(`${BASE}/journals`); await settle(page)
  await page.getByRole('button', { name: 'New journal' }).click(); await settle(page)
  await take('/journals', 'New journal entry form')
})
await step('posted journal', async () => {
  await page.goto(`${BASE}/journals`); await settle(page)
  const row = page.getByRole('row').filter({ hasText: 'Manual' }).filter({ hasText: 'Posted' }).first()
  await row.getByRole('cell').first().click(); await settle(page)
  await take('/journals', 'Posted journal: lines, approvals, reverse, copy, print, history')
})
await step('new voucher', async () => {
  await page.goto(`${BASE}/payables?tab=vouchers`); await settle(page)
  await page.getByRole('button', { name: /New voucher|Prepare|New disbursement/ }).first().click(); await settle(page)
  await take('/payables', 'Disbursement voucher form (fund, taxes, budget)')
})
await step('new supplier', async () => {
  await page.goto(`${BASE}/suppliers`); await settle(page)
  await page.getByRole('button', { name: /Add supplier|New supplier/ }).first().click(); await settle(page)
  await take('/suppliers', 'Supplier master form')
})
await step('new account', async () => {
  await page.goto(`${BASE}/accounts`); await settle(page)
  await page.getByRole('button', { name: /Add account|New account/ }).first().click(); await settle(page)
  await take('/accounts', 'Chart of accounts: add an account')
})

writeFileSync(manifest, JSON.stringify(shots, null, 2))
await browser.close()
