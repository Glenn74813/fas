import { expect, test, type Page } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Evidence walkthrough for TOR 15.1–15.19 (check disbursement and payment of accounts payable), increments 91–93.
// Opens every screen that answers a clause, checks that it loads without errors, and saves a full-page screenshot per
// clause into docs/evidence/tor-15/ for the Statement of Compliance. Signs in as "Screen Check (all roles)" so the
// demo user's own session is not ended.

const OUT = '../docs/evidence/tor-15'

async function shot(page: Page, name: string) {
  await page.waitForLoadState('networkidle')
  await expect(page.getByRole('progressbar')).toHaveCount(0, { timeout: 20_000 })
  await page.screenshot({ path: `${OUT}/${name}.png`, fullPage: true })
}

async function tab(page: Page, label: string | RegExp) {
  await page.getByRole('tab', { name: label }).click()
}

test.describe.configure({ mode: 'serial' })
// wide enough that the cash balance report shows every column through the ending balance
test.use({ viewport: { width: 2200, height: 1200 } })

test('TOR 15.1–15.4, 15.6, 15.16: cash position and forecast', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Screen Check', '/cash-position')
  await page.goto('/cash-position')
  await tab(page, 'Cash balance')
  await shot(page, '15.03-15.06-cash-balance-per-fund-and-bank-account')
  await tab(page, 'Cash requirement')
  await shot(page, '15.01-cash-requirement-of-items-due')
  await tab(page, 'Sources and application of funds')
  await shot(page, '15.02-sources-and-application-of-funds')
  await tab(page, 'Checks per fund')
  await shot(page, '15.04-issued-and-released-checks-per-fund')
  await tab(page, 'Forecast')
  await shot(page, '15.16-multi-year-cash-forecast')
  expect(errors).toEqual([])
})

test('TOR 15.5, 15.7, 15.8, 15.10, 15.12, 15.17: check life cycle and tags', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Screen Check', '/checks?tab=life-cycle')
  await page.goto('/checks?tab=life-cycle')
  await tab(page, 'Monitor')
  await expect(page.getByRole('table', { name: 'Check monitor' })).toBeVisible()
  await shot(page, '15.07-15.17-check-monitor-preparation-to-release')
  await tab(page, 'Stale checks')
  await expect(page.getByRole('table', { name: 'Stale checks' })).toBeVisible()
  await shot(page, '15.07-15.08-stale-checks-as-of-a-date')
  await tab(page, 'Journal entry vouchers')
  await shot(page, '15.08-15.10-check-jevs-held-for-approval')
  await tab(page, 'On hand and reported')
  await shot(page, '15.12-on-hand-released-reported-as-disbursed')
  await tab(page, 'Spoiled forms')
  await shot(page, '15.10-void-spoiled-check-forms')
  await tab(page, 'Paid tags')
  await expect(page.getByRole('table', { name: 'Paid tags' })).toBeVisible()
  await shot(page, '15.05-transactions-tagged-paid')
  expect(errors).toEqual([])
})

test('TOR 15.9, 15.11, 15.13–15.15, 15.18, 15.19: check preparation, controls and banking', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Screen Check', '/check-preparation')
  await page.goto('/check-preparation')
  const steps: [string, string][] = [
    ['Batch preparation', '15.18-15.19-batch-preparation-with-reservations'],
    ['Manual checks', '15.09-manual-checks-multi-level-approval'],
    ['Printing', '15.19-check-printing-queue'],
    ['Positive pay', '15.14-positive-pay-per-bank-account'],
    ['Bank interfaces', '15.15-configurable-bank-interfaces'],
    ['Assignment rules', '15.11-automatic-account-assignment-rules'],
    ['Funds available', '15.13-funds-available-hard-stop'],
  ]
  for (const [label, name] of steps) {
    await tab(page, label)
    await shot(page, name)
  }
  expect(errors).toEqual([])
})
