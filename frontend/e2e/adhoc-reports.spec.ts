import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Ad hoc reports and the GL variance report (MP-5.6-20, 5.6-21).

test('the accountant builds, runs and saves an ad hoc report on journal lines', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Ben Accountant', '/adhoc-reports')
  await page.goto('/adhoc-reports')
  await page.getByRole('combobox', { name: 'Records' }).click()
  await page.getByRole('option', { name: 'General ledger: posted journal lines' }).click()
  await page.getByRole('button', { name: 'Add filter' }).click()
  await page.getByRole('combobox', { name: 'Filter 1 field' }).click()
  await page.getByRole('option', { name: 'Journal description' }).click()
  await page.getByRole('combobox', { name: 'Filter 1 condition' }).click()
  await page.getByRole('option', { name: 'contains', exact: true }).click()
  await page.getByRole('textbox', { name: 'Filter 1 value' }).fill('Demo opening balance')
  await page.getByRole('button', { name: 'Run report' }).click()
  const result = page.getByRole('table', { name: 'Report result' })
  await expect(result.getByRole('row').filter({ hasText: 'Total' })).toContainText('₱1,000,000.00')

  // summarise: total debit by fund
  await page.getByRole('combobox', { name: 'Column 6 summary' }).click()
  await page.getByRole('option', { name: 'Total' }).click()
  for (const n of [7, 4, 3, 2, 1]) await page.getByRole('button', { name: `Remove column ${n}` }).click()
  await page.getByRole('button', { name: 'Run report' }).click()
  await expect(result.getByRole('columnheader', { name: 'Total debit' })).toBeVisible()
  await expect(result.getByRole('row', { name: /OPERATING/ })).toContainText('₱1,000,000.00')

  // the same summary as a bar chart (TOR 22.2.2), then back to the table
  await page.getByRole('button', { name: 'Chart' }).click()
  await expect(page.getByRole('list', { name: 'Total debit by fund' })).toContainText('OPERATING')
  await page.getByRole('button', { name: 'Table' }).click()
  await expect(result).toBeVisible()

  const name = `Opening balances ${Date.now()}`
  await page.getByRole('button', { name: 'Save as…' }).click()
  await page.getByRole('dialog').getByRole('textbox', { name: 'Name' }).fill(name)
  await page.getByRole('dialog').getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByRole('table', { name: 'Saved reports' }).getByRole('row', { name: new RegExp(name) })).toContainText('You')
  await expect(page.getByText(`Editing ${name} (version 1)`)).toBeVisible()
  expect(errors).toEqual([])
})

test('the accountant compares this month with the same month last year', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Ben Accountant', '/ledgers?tab=variance')
  await page.goto('/ledgers?tab=variance')
  await page.getByRole('button', { name: 'Show' }).click()
  const table = page.getByRole('table', { name: 'Variance' })
  await expect(table.getByRole('columnheader', { name: 'Change %' })).toBeVisible()
  await expect(table.getByRole('row').nth(1)).toBeVisible()
  await expect(page.getByText(/compared with/)).toBeVisible()
  expect(errors).toEqual([])
})
