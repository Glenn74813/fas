import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Procurement demand from the reorder list (MP 11-08): the demo has no bond paper on hand, below its critical level.

test('the supply officer drafts a purchase request for low stock and checks what is held for requisitions', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Sol Supply Officer', '/inventory')
  await page.goto('/inventory')
  await page.getByRole('button', { name: 'Draft purchase request for low stock' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox', { name: 'Warehouse' }).click()
  await page.getByRole('option', { name: /^HO-WH1/ }).click()
  await dialog.getByRole('combobox', { name: 'Fund' }).click()
  await page.getByRole('option', { name: /Operating/ }).click()
  const category = dialog.getByRole('combobox', { name: 'PR category' })
  if (await category.count()) {
    await category.click()
    await page.getByRole('option').first().click()
  }
  await expect(dialog.getByRole('table', { name: 'Items to request' })).toContainText('PAPER-A4')
  await dialog.getByLabel('Quantity of PAPER-A4').fill('50')
  await dialog.getByLabel('Unit cost of PAPER-A4').fill('250')
  await dialog.getByRole('button', { name: 'Save draft PR' }).click()
  await expect(page.getByText(/A draft purchase request was saved/)).toBeVisible()

  await page.getByRole('tab', { name: 'Requisitions (RIS)' }).click()
  await page.getByRole('combobox', { name: 'Warehouse' }).click()
  await page.getByRole('option', { name: /^HO-WH2/ }).click()
  await page.getByRole('combobox', { name: 'Fund' }).click()
  await page.getByRole('option', { name: /Operating/ }).click()
  await expect(page.getByRole('table', { name: 'Stock availability' }).getByRole('row').filter({ hasText: 'PEN-BLK' })).toContainText('25')
  expect(errors).toEqual([])
})
