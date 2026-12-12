// HD screenshots (2880 x 1800) of the system's BIR features, from the running local portal (:8181). Read-only: it opens
// screens and print previews, never saves. Run from the repo root:
//   source .tools/env.sh && PLAYWRIGHT_BROWSERS_PATH="$PWD/.tools/ms-playwright" node docs/bid/tools/bir-shots.mjs
// Output: docs/bid/bir/*.png
import { createRequire } from 'node:module'
import { mkdirSync } from 'node:fs'
import path from 'node:path'

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '../../..')
const require = createRequire(path.join(root, 'frontend/package.json'))
const { chromium } = require('@playwright/test')
const BASE = process.env.FAS_BASE ?? 'http://localhost:8181'
const OUT = path.join(root, 'docs/bid/bir')
mkdirSync(OUT, { recursive: true })

const settle = async (page) => {
  await page.waitForLoadState('networkidle', { timeout: 20000 }).catch(() => {})
  await page.waitForTimeout(900)
}
const browser = await chromium.launch()
const page = await (await browser.newContext({ viewport: { width: 1440, height: 900 }, deviceScaleFactor: 2, colorScheme: 'light' })).newPage()
await page.goto(`${BASE}/dev-login`)
await page.getByRole('button', { name: /^Demo All Roles/ }).click()
await page.waitForURL(`${BASE}/`)

const shot = async (name) => {
  await page.mouse.move(0, 0)
  await page.screenshot({ path: path.join(OUT, `${name}.png`) })
  console.log(name)
}
const printed = async () => {
  await page.locator('iframe[title="Printed document"]').waitFor({ timeout: 20000 })
  await settle(page)
}
const step = async (name, fn) => {
  try {
    await fn()
    await shot(name)
  } catch (e) {
    console.log('skip', name, String(e).split('\n')[0])
  }
  await page.keyboard.press('Escape').catch(() => {})
  await page.keyboard.press('Escape').catch(() => {})
}

// 1. BIR Form 2307, printed on the BIR's own form (January 2018 ENCS)
await step('1-bir-form-2307', async () => {
  await page.goto(`${BASE}/payables`); await settle(page)
  await page.getByRole('tab', { name: 'BIR 2307' }).click(); await settle(page)
  const cert = page.getByRole('button', { name: 'Certificate' })
  if (!(await cert.count())) { // no tax withheld in the current quarter: go back a quarter at a time
    for (const q of ['3', '2', '1']) {
      await page.getByLabel('Quarter').click()
      await page.getByRole('option', { name: new RegExp(q) }).first().click(); await settle(page)
      if (await cert.count()) break
    }
  }
  await cert.first().click()
  await printed()
})

// 2. The list of payees behind it
await step('2-bir-2307-payees', async () => {
  await page.goto(`${BASE}/payables`); await settle(page)
  await page.getByRole('tab', { name: 'BIR 2307' }).click(); await settle(page)
})

// 3. An e-invoice printed in the BIR format (RMC 5-2021 Annex B 1-2)
await step('3-bir-invoice', async () => {
  await page.goto(`${BASE}/billing`); await settle(page)
  await page.getByRole('tab', { name: /E-invoices/ }).click(); await settle(page)
  await page.locator('main tbody tr').first().locator('td').first().click(); await settle(page)
  await page.getByRole('button', { name: 'Print (BIR format)' }).click()
  await printed()
})

// 4. The General Journal printed as a BIR book of accounts, with the BIR header (Annex B 3-4)
await step('4-bir-book-general-journal', async () => {
  await page.goto(`${BASE}/ledgers`); await settle(page)
  await page.getByRole('tab', { name: 'General journal' }).click(); await settle(page)
  await page.getByRole('button', { name: 'Print', exact: true }).first().click()
  await printed()
})

// 5. The BIR EIS queue for e-invoices (Annex B 6)
await step('5-bir-eis-queue', async () => {
  await page.goto(`${BASE}/billing`); await settle(page)
  await page.getByRole('tab', { name: /BIR EIS/ }).click(); await settle(page)
})

await browser.close()
