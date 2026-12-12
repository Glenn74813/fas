import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// A configuration change through the UI (TOR 27.3; MP §16.3): one person proposes, another approves, and the proposer
// cannot approve their own change.
test('a setting is proposed by the maker and takes effect only after the checker approves it', async ({ page }) => {
  const errors = watchForErrors(page)
  const key = `e2e.demo.limit-${Date.now() % 1_000_000}`

  await signIn(page, 'Ivan Config Maker', '/configuration')
  await page.goto('/configuration')
  await page.getByRole('button', { name: 'Define setting' }).click()
  const define = page.getByRole('dialog')
  await define.getByLabel('Key').fill(key)
  await define.getByLabel('What it controls').fill(`End-to-end test setting ${key} (synthetic)`)
  await define.getByRole('button', { name: 'Define' }).click()
  await expect(define).toBeHidden()

  // Settings are grouped by module (Increment 161); a new setting outside the modules is under System
  await page.getByLabel('Search settings').fill(key)
  const row = page.getByRole('table', { name: 'System settings' }).getByRole('row').filter({ hasText: key })
  await row.getByRole('button', { name: /^Change/ }).click()
  const propose = page.getByRole('dialog')
  await propose.getByLabel('Value').fill('42')
  await propose.getByLabel(/Reason and authority/).fill('E2E test: synthetic value')
  await propose.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(propose).toBeHidden()
  await expect(page.getByRole('table', { name: 'Pending configuration changes' })).toContainText(key)

  // the maker has no approval task for their own proposal
  await page.goto('/tasks')
  await expect(page.getByRole('table', { name: 'Tasks waiting for me' })).not.toContainText(key)
  await signOut(page)

  await signIn(page, 'Joy Config Approver', '/tasks')
  await page.goto('/tasks')
  const task = page.getByRole('table', { name: 'Tasks waiting for me' }).getByRole('row').filter({ hasText: key })
  await task.getByRole('button', { name: 'Approve' }).click()
  const approve = page.getByRole('dialog')
  await approve.getByRole('textbox').first().fill('Checked against the (synthetic) authority')
  await approve.getByRole('button', { name: /^Approve/ }).click()
  await expect(approve).toBeHidden()
  await expect(page.getByRole('table', { name: 'Tasks waiting for me' })).not.toContainText(key)

  await page.goto('/configuration')
  await expect(page.getByRole('table', { name: 'Pending configuration changes' })).not.toContainText(key)
  await page.getByLabel('Search settings').fill(key)
  await page.getByRole('table', { name: 'System settings' }).getByRole('row').filter({ hasText: key }).getByRole('button', { name: 'History' }).click()
  const history = page.getByRole('dialog')
  await expect(history.getByRole('table', { name: 'Versions' })).toContainText('Approved')
  expect(errors).toEqual([])
})
