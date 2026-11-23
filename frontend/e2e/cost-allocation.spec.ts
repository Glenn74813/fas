import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Cost allocation (TOR 1.15, 2.1.15) on the demo: the head office's ₱120,000 rent shared 60/40 by the approved RENT rule.

test('the accountant previews the rent allocation and submits it for approval', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Ben Accountant', '/cost-allocation')
  await page.goto('/cost-allocation')
  const rules = page.getByRole('table', { name: 'Allocation rules' })
  await expect(rules.getByRole('row').filter({ hasText: 'RENT' })).toContainText('Approved')
  await expect(rules.getByRole('row').filter({ hasText: 'IT-SVC' })).toContainText('Waiting for approval')
  await expect(rules.getByRole('row').filter({ hasText: 'IT-SVC' })).toContainText('By Headcount')

  await page.getByRole('tab', { name: 'Allocation runs' }).click()
  await page.getByRole('button', { name: 'New allocation run' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox', { name: 'Rule' }).click()
  await page.getByRole('option', { name: /^RENT/ }).click()
  await dialog.getByRole('button', { name: 'Preview' }).click()
  const lines = dialog.getByRole('table', { name: 'Allocation' })
  await expect(lines.getByRole('row').filter({ hasText: 'HO-FIN' })).toContainText('72,000.00')
  await expect(lines.getByRole('row').filter({ hasText: 'HO-OPS' })).toContainText('48,000.00')
  await expect(lines).toContainText('120,000.00')
  await dialog.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByRole('table', { name: 'Allocation runs' }).getByRole('row').filter({ hasText: 'RENT' })).toContainText('Waiting for approval')
  expect(errors).toEqual([])
})
