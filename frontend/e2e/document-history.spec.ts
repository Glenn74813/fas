import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// A document's history in the shared lifecycle (MP 5.2): the demo's approved vouchers went through AP_DV.

test('the AP clerk opens a voucher and reads its history: drafted, sent for approval, approved', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Olga AP Clerk', '/payables')
  await page.goto('/payables')
  await page.getByRole('row').filter({ hasText: 'DV-OPERATING' }).filter({ hasText: 'Demo Office Supplies Corp.' }).filter({ hasText: 'Approved' }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Show history' }).click()
  const history = dialog.getByRole('list', { name: 'Document history' })
  await expect(history).toContainText('DV drafted')
  await expect(history).toContainText('Sent for approval')
  await expect(history.getByText(/Step 1 .*approved/)).toBeVisible()
  await expect(dialog.getByText(/Stage now:/)).toBeVisible()
  expect(errors).toEqual([])
})
