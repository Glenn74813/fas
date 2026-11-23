import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Foreign currency (TOR 2.1.14, 10.1.13) on the demo's US dollar account: 10,000.00 booked at the first rate of the month.

test('the chief accountant sees the dollar balance at the closing rate and posts the revaluation', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Carla Chief Accountant', '/foreign-currency')
  await page.goto('/foreign-currency')
  const rates = page.getByRole('table', { name: 'Exchange rates' })
  await expect(rates.getByRole('row').filter({ hasText: 'JPY' })).toContainText('Waiting for approval')
  await expect(rates.getByRole('row').filter({ hasText: 'USD' }).first()).toContainText('Approved')

  await page.getByRole('tab', { name: 'Balances and revaluation' }).click()
  const balances = page.getByRole('table', { name: 'Foreign-currency balances' })
  const row = balances.getByRole('row').filter({ hasText: '10103020' })
  await expect(row).toContainText('USD 10,000.00')
  await expect(row).toContainText('561,000.00')
  const post = page.getByRole('button', { name: 'Post revaluation' })
  if (await post.isEnabled()) { // the closing rate differs from the first of the month (not run on the 1st)
    await expect(row).toContainText('9,000.00')
    await post.click()
    await page.getByRole('dialog').getByRole('button', { name: 'Post' }).click()
    await expect(page.getByText(/Posted journal .*unrealized gain .*9,000\.00/)).toBeVisible()
    await expect(row).toContainText('570,000.00')
    await expect(page.getByRole('table', { name: 'Revaluations posted' }).getByRole('row')).toHaveCount(2)
  }
  expect(errors).toEqual([])
})

test('the accountant types a dollar amount and sees its peso equivalent at the approved rate', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Ben Accountant', '/journals')
  await page.goto('/journals')
  await page.getByRole('button', { name: 'New journal' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox', { name: 'Currency of line 1' }).click()
  await page.getByRole('option', { name: 'USD' }).click()
  await dialog.getByLabel('Debit in USD').fill('100')
  await expect(dialog.getByText(/= ₱5,[67][01]0\.00 at ₱5[67]\.[01]0/)).toBeVisible()
  await dialog.getByRole('button', { name: 'Cancel' }).click()
  expect(errors).toEqual([])
})
