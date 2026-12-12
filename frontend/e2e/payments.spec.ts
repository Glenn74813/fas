import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Other cash payments, the accomplishment report, the forecast and BIR 2307 on the demo portal (TOR 10.1.14(1), (13); MP-6.2-10).

test('a voucher paid in cash shows in the cash disbursement record and the accomplishment report', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Sam Disbursing Officer', '/checks?tab=prepare')
  await page.goto('/checks?tab=prepare')
  const row = page.getByRole('table', { name: 'Vouchers awaiting a check' }).getByRole('row').filter({ hasText: '1,110.00' })
  await row.getByRole('button', { name: 'Pay in cash' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Received by').fill('Courier rider (demo)')
  await dialog.getByRole('button', { name: 'Pay' }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('table', { name: 'Vouchers awaiting a check' }).getByRole('row').filter({ hasText: '1,110.00' })).toHaveCount(0)
  await signOut(page)

  await signIn(page, 'Uma Petty Cash Custodian', '/petty-cash')
  await page.goto('/petty-cash')
  const record = page.getByRole('table', { name: 'Cash disbursement record' })
  await expect(record).toContainText('Cash on hand 19901030')
  await expect(record).toContainText('Courier services (demo)')
  await signOut(page)

  await signIn(page, 'Carla Chief Accountant', '/management-reports')
  await page.goto('/management-reports')
  const report = page.getByRole('table', { name: 'Accomplishment report' })
  for (const area of ['Journal entries and ledgers', 'Financial statements', 'Cash management', 'Checks', 'Accounts payable', 'Procurement', 'Inventory', 'Property']) {
    await expect(report).toContainText(area)
  }
  await expect(report.getByRole('row').filter({ hasText: 'Vouchers paid in cash' })).toContainText('1,110.00')
  await page.getByRole('tab', { name: 'Cash-flow forecast' }).click()
  await expect(page.getByRole('table', { name: 'Forecast OPERATING' })).toBeVisible()
  expect(errors).toEqual([])
})

test('the AP clerk prints the BIR 2307 of the quarter for the demo supplier', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Olga AP Clerk', '/payables?tab=bir2307')
  await page.goto('/payables?tab=bir2307')
  const payees = page.getByRole('table', { name: 'Payees with tax withheld' })
  await payees.getByRole('row').filter({ hasText: 'Demo Office Supplies Corp.' }).getByRole('button', { name: 'Certificate' }).click()
  const printed = page.getByRole('dialog').filter({ hasText: 'BIR Form 2307' })
  const form = printed.frameLocator('iframe[title="Printed document"]')
  // the BIR's own form (January 2018 ENCS) as the page, with the certificate's data printed over its boxes
  await expect(form.getByRole('img', { name: /Certificate of Creditable Tax Withheld at Source/ })).toBeVisible()
  await expect(form.getByText('Demo Office Supplies Corp.')).toBeVisible()
  await expect(form.getByText('Philippine Charity Sweepstakes Office')).toBeVisible()
  await expect(form.getByText('WC158').first()).toBeVisible() // the ATC of the approved withholding table (increment 101)
  await expect(form.getByText(/^(ORIGINAL|REPRINT)\b.* · printed /)).toBeVisible()
  expect(errors).toEqual([])
})
