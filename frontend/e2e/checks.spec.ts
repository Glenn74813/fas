import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Batch check preparation and the treasury reports (MP-6.2-04; TOR 10.1.14(8), (14), 15.1) on the demo's two approved vouchers.

test('the check preparer pays two vouchers in one batch and the reports follow the checks', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Pia Check Preparer', '/checks?tab=prepare')
  await page.goto('/checks?tab=prepare')
  const waiting = page.getByRole('table', { name: 'Vouchers awaiting a check' })
  await expect(waiting).toContainText('Demo Office Supplies Corp.')

  // the cash requirement lists them before any check exists
  await page.goto('/checks?tab=reports')
  await page.getByRole('combobox', { name: 'Report', exact: true }).click()
  await page.getByRole('option', { name: 'Cash requirement' }).click()
  await expect(page.getByRole('table', { name: 'Cash requirement OPERATING' })).toContainText('Bond paper and toner (demo)')

  await page.goto('/checks?tab=prepare')
  // the demo's bond paper (5,550 net) and printer ink (3,330 net); the courier voucher is left for payment in cash
  for (const net of ['5,550.00', '3,330.00']) await waiting.getByRole('row').filter({ hasText: net }).getByRole('checkbox').check()
  await page.getByRole('button', { name: /Prepare checks for 2 selected/ }).click()
  const dialog = page.getByRole('dialog', { name: 'Prepare 2 checks' })
  await dialog.getByRole('combobox', { name: 'Bank account' }).click()
  await page.getByRole('option', { name: /HO-OPR-01/ }).click()
  await dialog.getByRole('button', { name: 'Prepare' }).click()
  await expect(dialog).toContainText('Prepared checks 0001001, 0001002')
  await dialog.getByRole('button', { name: 'Close' }).click()

  await page.goto('/checks?tab=reports')
  await page.getByRole('combobox', { name: 'Report', exact: true }).click()
  await page.getByRole('option', { name: 'Checks not yet available for release' }).click()
  const pending = page.getByRole('table', { name: 'Checks not yet available for release' })
  await expect(pending).toContainText('0001001')
  await expect(pending).toContainText('Both signatures')

  await page.getByRole('combobox', { name: 'Report', exact: true }).click()
  await page.getByRole('option', { name: 'Check Disbursement Record' }).click()
  await page.getByLabel('Bank account *').click()
  await page.getByRole('option', { name: /HO-OPR-01/ }).click()
  const record = page.getByRole('table', { name: 'Check disbursement record' })
  await expect(record).toContainText('0001002')
  await expect(record).toContainText('Printer ink (demo)')
  expect(errors).toEqual([])
})
