import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Inventory valuation and reconciliation (TOR 23.18, 23.25) on the demo's accepted ballpens.

test('the supply officer values the stock and reconciles it with the ledger', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Sol Supply Officer', '/inventory?tab=analysis')
  await page.goto('/inventory?tab=analysis')
  const valuation = page.getByRole('table', { name: 'Inventory valuation' })
  await expect(valuation).toContainText('PEN-BLK')
  await expect(valuation).toContainText('2,800.00')
  await expect(page.getByRole('table', { name: 'Cost layers' })).toContainText('DR-DEMO-PEN1')

  await page.getByRole('combobox', { name: 'Analysis' }).click()
  await page.getByRole('option', { name: /Reconciliation/ }).click()
  await expect(page.getByText(/item balance\(s\) checked against their movements; 0 difference/)).toBeVisible()
  await expect(page.getByRole('table', { name: 'Warehouse totals' })).toContainText('HO-WH2')
  await expect(page.getByRole('table', { name: 'Stock against the ledger' })).toBeVisible()

  // aging (MP-11.2-11): the ballpens received today are in the first bucket; the limits can be changed
  await page.getByRole('combobox', { name: 'Analysis' }).click()
  await page.getByRole('option', { name: 'Inventory aging' }).click()
  const aging = page.getByRole('table', { name: 'Inventory aging' })
  await expect(aging.getByRole('columnheader', { name: '0–30 days' })).toBeVisible()
  await expect(aging.getByRole('row').filter({ hasText: 'PEN-BLK' }).first()).toContainText('2,800.00')
  await page.getByRole('textbox', { name: 'Age limits (days)' }).fill('7, 60')
  await expect(aging.getByRole('columnheader', { name: 'Over 60 days' })).toBeVisible()
  expect(errors).toEqual([])
})
