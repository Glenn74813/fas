import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Books and statements over the demo portal's three posted journals (MP-5.6-03, 5.6-06, 5.6-15).

test('the General Journal lists the posted journals with their lines', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Carla Chief Accountant', '/ledgers?tab=gj')
  await page.goto('/ledgers?tab=gj')
  await page.getByLabel('From').last().fill(`${new Date().getFullYear()}-01-01`) // the first From is the BIR books' print
  await page.getByRole('button', { name: 'Show' }).click()
  const gj = page.getByRole('table', { name: 'General journal' })
  await expect(gj).toContainText('Demo opening balance')
  await expect(gj).toContainText('Demo office supplies')
  await expect(gj.getByRole('row').filter({ hasText: '1,000,000.00' }).first()).toBeVisible()
  expect(errors).toEqual([])
})

test('the demo cash flow statement shows opening and closing cash, compared with an earlier year', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Carla Chief Accountant', '/statements')
  await page.goto('/statements')
  await page.getByLabel('Statement').click()
  await page.getByRole('option', { name: /CF-DEMO/ }).click()
  await page.getByLabel('Period').click()
  await page.getByRole('option').last().click()
  await page.getByLabel('Compare with').click()
  await page.getByRole('option', { name: '1 earlier year' }).click()
  const statement = page.getByRole('table', { name: 'Statement' })
  await expect(statement).toContainText('Cash at the beginning of the year')
  await expect(statement).toContainText('Cash per books')
  await expect(page.getByText(/Cash flows, year to date/)).toBeVisible()
  expect(errors).toEqual([])
})
