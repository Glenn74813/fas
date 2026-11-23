import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Role dashboards and home page charts (MP 21-01), recovery checks and retention (MP 19-04, 19-06), and framework agreements (MP 12.2-05).
test('each role sees its own dashboard figures', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Olga AP Clerk')
  const board = page.getByLabel('Your dashboard')
  await expect(board).toContainText('Approved vouchers not yet paid')
  await expect(board).not.toContainText('Book value of property held')
  // the home page charts: the clerk's own series only, twelve months each
  const charts = page.getByLabel('Charts')
  await expect(charts.getByRole('link', { name: 'Vouchers paid, last 12 months' })).toBeVisible()
  await expect(charts).not.toContainText('Journals posted')
  await expect(charts.getByRole('table', { name: 'Vouchers paid by month' }).getByRole('row')).toHaveCount(12)
  await signOut(page)
  await signIn(page, 'Pat Property Officer')
  await expect(page.getByLabel('Your dashboard')).toContainText('Book value of property held')
  expect(errors).toEqual([])
})

test('the system administrator runs the recovery checks and sees the retention schedule', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Sid System Admin', '/operations?tab=recovery')
  await page.goto('/operations?tab=recovery')
  await page.getByRole('button', { name: 'Run the checks now' }).click()
  const checks = page.getByRole('table', { name: 'Recovery checks' })
  await expect(checks).toContainText('Every posted journal balances')
  await expect(page.getByText(/checks (passed|found something)/)).toBeVisible()
  await page.getByRole('tab', { name: 'Retention and legal holds' }).click()
  await expect(page.getByText(/Records are kept 10 years/)).toBeVisible()
  await expect(page.getByRole('table', { name: 'Retention schedule' })).toContainText('Journal entries')
  expect(errors).toEqual([])
})

test('the procurement officer records a framework agreement and submits it', async ({ page }) => {
  const errors = watchForErrors(page)
  const ref = `FA-E2E-${Date.now() % 1_000_000}`
  await signIn(page, 'Ken Procurement Officer', '/procurement?tab=frameworks')
  await page.goto('/procurement?tab=frameworks')
  await page.getByRole('button', { name: 'Record an agreement' }).click()
  const d = page.getByRole('dialog')
  await d.getByRole('textbox', { name: 'Contract or award reference' }).fill(ref)
  await d.getByRole('textbox', { name: 'Title' }).fill('Ballpens for the year (synthetic)')
  await d.getByRole('combobox', { name: 'Supplier' }).click()
  await page.getByRole('option').first().click()
  await d.getByLabel('To').fill('2030-12-31')
  await d.getByRole('textbox', { name: 'Ceiling' }).fill('50000')
  await d.getByRole('textbox', { name: 'Item code' }).fill('PEN-BLK')
  await d.getByRole('textbox', { name: 'Description' }).fill('Ballpen, black, 12 per box')
  await d.getByRole('textbox', { name: 'Unit', exact: true }).fill('box')
  await d.getByRole('textbox', { name: 'Unit price' }).fill('110')
  await d.getByRole('button', { name: 'Save draft' }).click()
  await expect(d).toBeHidden()
  await page.getByRole('table', { name: 'Framework agreements' }).getByRole('row').filter({ hasText: ref }).click()
  const fa = page.getByRole('dialog')
  await fa.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(fa).toContainText('Waiting for approval')
  expect(errors).toEqual([])
})

// Online payment of a bill (MP 14): a payment link to the (simulated) gateway's hosted page.
test('the billing officer creates a payment link for an open bill', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Bea Billing Officer', '/billing')
  await page.goto('/billing')
  await page.getByRole('table', { name: 'Bills' }).getByRole('row').filter({ hasText: /finalized|sent|partially paid/i }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Create payment link' }).click()
  await expect(dialog.getByRole('table', { name: 'Payment links' })).toContainText('Waiting for the customer')
  await expect(dialog.getByRole('table', { name: 'Payment links' })).toContainText('SIM-')
  expect(errors).toEqual([])
})
