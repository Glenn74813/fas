import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// The reciprocal reconciliation and the consolidated trial balance (TOR 6.8, 6.9) on the demo's NCR-01 branch.

test('the chief accountant reconciles the reciprocal accounts and consolidates the branch', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Carla Chief Accountant', '/ledgers?tab=branches')
  await page.goto('/ledgers?tab=branches')
  const recon = page.getByRole('table', { name: 'Reciprocal reconciliation' })
  const row = recon.getByRole('row').filter({ hasText: 'NCR-01' })
  await expect(row).toContainText('52,000.00')
  await expect(row).toContainText('50,000.00')
  await expect(row).toContainText('head office only')

  await page.getByRole('combobox', { name: 'Report' }).click()
  await page.getByRole('option', { name: 'Consolidated trial balance' }).click()
  await expect(page.getByText(/reciprocal accounts differ by .*2,000\.00/)).toBeVisible()
  await expect(page.getByRole('table', { name: 'Consolidated trial balance' })).toContainText('NCR-01')
  expect(errors).toEqual([])
})
