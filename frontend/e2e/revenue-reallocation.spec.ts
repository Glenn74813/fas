import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Recalculation of posted revenue allocation (MP 8.1-10) on the demo: yesterday's DEMO_LOTTO sales were allocated at
// 55% Prize before corrected ratios (50% Prize, 35% Charity) were approved effective yesterday.

test('the revenue accountant requests a recalculation and the AR supervisor approves it', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Vic Revenue Accountant', '/revenue?tab=recalculations')
  await page.goto('/revenue?tab=recalculations')
  await page.getByRole('button', { name: 'Recalculate' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox', { name: 'Game' }).click()
  await page.getByRole('option', { name: /^DEMO_LOTTO/ }).click()
  const yesterday = new Date(Date.now() - 86_400_000 + 8 * 3_600_000).toISOString().slice(0, 10) // Manila
  await dialog.getByLabel('Sales date').fill(yesterday)
  await dialog.getByRole('button', { name: 'Preview' }).click()
  const changes = dialog.getByRole('table', { name: 'Changes by fund' })
  await expect(changes.getByRole('row').filter({ hasText: 'Prize' })).toContainText('55% → 50%')
  await expect(changes.getByRole('row').filter({ hasText: 'Charity' })).toContainText('30% → 35%')
  await dialog.getByLabel(/Reason and authority/).fill('Corrected ratios approved effective ' + yesterday + ' (synthetic)')
  await dialog.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const row = page.getByRole('table', { name: 'Recalculations' }).getByRole('row').filter({ hasText: 'DEMO_LOTTO' })
  await expect(row).toContainText('Waiting for approval')
  await signOut(page)

  await signIn(page, 'Xia AR Supervisor', '/tasks')
  await page.goto('/tasks')
  const task = page.getByRole('table', { name: 'Tasks waiting for me' }).getByRole('row').filter({ hasText: /Revenue reallocation/ })
  await task.getByRole('button', { name: 'Approve' }).click()
  const approve = page.getByRole('dialog')
  await approve.getByRole('textbox').first().fill('Checked against the corrected ratios (synthetic)')
  await approve.getByRole('button', { name: /^Approve/ }).click()
  await expect(approve).toBeHidden()
  await page.goto('/revenue?tab=recalculations')
  await expect(page.getByRole('table', { name: 'Recalculations' }).getByRole('row').filter({ hasText: 'DEMO_LOTTO' })).toContainText('Posted')
  expect(errors).toEqual([])
})
