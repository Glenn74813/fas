import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Late-payment penalties, statements of account and recurring bills (TOR 16.1-16.3) on the demo's overdue canteen rent.

test('the billing officer bills the late-payment penalty and prints the statement of account', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Bea Billing Officer', '/billing?tab=penalties')
  await page.goto('/billing?tab=penalties')
  const penalties = page.getByRole('table', { name: 'Late-payment penalties' })
  const row = penalties.getByRole('row').filter({ hasText: 'CUST-0001' })
  await expect(row).toContainText('600.00') // 15,000 x 2% x 2 months
  await row.getByRole('button', { name: 'Raise penalty bill' }).click()
  const bill = page.getByRole('dialog', { name: /Bill \(draft\)/ })
  await expect(bill).toContainText(/Penalty on bill EB-OPERATING-/)
  await expect(bill.getByLabel('Narrative')).toContainText('computed 600.00')
  await bill.getByRole('button', { name: 'Close' }).click()

  await page.goto('/billing?tab=statements')
  await page.getByRole('combobox', { name: 'Customer' }).click()
  await page.getByRole('option', { name: /CUST-0001/ }).click()
  const statement = page.getByRole('table', { name: 'Statement CUST-0001' })
  await expect(statement).toContainText('Canteen space rent (demo)')
  await expect(page.getByText(/Balance .*15,000\.00 · overdue .*15,000\.00/)).toBeVisible()

  await page.goto('/billing?tab=recurring')
  await expect(page.getByRole('table', { name: 'Recurring bills' })).toContainText('monthly')
  expect(errors).toEqual([])
})
