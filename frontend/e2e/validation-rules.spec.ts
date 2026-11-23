import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// User-defined validation rules (TOR 1.12): the maker writes and tries a rule, another person approves it, and the
// rule shows as in force from its date. The date is far in the future so other tests' records are never judged by it.
test('a validation rule is tried, proposed by the maker and approved by the checker', async ({ page }) => {
  const errors = watchForErrors(page)
  const reason = `E2E rules ${Date.now() % 1_000_000} (synthetic)`

  await signIn(page, 'Ivan Config Maker', '/validation-rules')
  await page.goto('/validation-rules')
  await page.getByRole('table', { name: 'Kinds of record' }).getByRole('row').filter({ hasText: 'Manual journal entries' }).click()
  await page.getByRole('button', { name: 'Change rules' }).click()
  const editor = page.getByRole('dialog')
  await editor.getByRole('button', { name: 'Add a rule' }).click()
  const rule = editor.getByRole('textbox', { name: 'Rule name' }).last()
  await rule.fill('Descriptions say enough')
  await editor.getByRole('combobox', { name: 'Field' }).last().click()
  await page.getByRole('option', { name: 'Description', exact: true }).click()
  await editor.getByRole('combobox', { name: 'Check' }).last().click()
  await page.getByRole('option', { name: 'has at least … characters' }).click()
  await editor.getByRole('spinbutton', { name: 'Characters' }).fill('12')

  await editor.getByRole('textbox', { name: 'Description', exact: true }).fill('Fuel')
  await editor.getByRole('button', { name: 'Try' }).click()
  await expect(editor.getByRole('alert')).toContainText('Description needs at least 12 characters')
  await editor.getByRole('textbox', { name: 'Description', exact: true }).fill('Fuel for the field audit')
  await editor.getByRole('button', { name: 'Try' }).click()
  await expect(editor.getByRole('alert')).toContainText('The sample passes every rule')

  await editor.getByLabel('Effective from').fill('2190-01-01')
  await editor.getByRole('textbox', { name: 'Reason and authority' }).fill(reason)
  await page.waitForTimeout(400)
  await page.screenshot({ path: process.env.FAS_SHOT_DIR ? `${process.env.FAS_SHOT_DIR}/validation-editor.png` : 'test-results/validation-editor.png' })
  await editor.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(editor).toBeHidden()
  const history = page.getByRole('table', { name: 'History of the rules' })
  await expect(history.getByRole('row').filter({ hasText: reason })).toContainText('Waiting for approval')
  await expect(page.getByRole('button', { name: 'Change rules' })).toBeDisabled()
  await signOut(page)

  await signIn(page, 'Joy Config Approver', '/tasks')
  await page.goto('/tasks')
  const task = page.getByRole('table', { name: 'Tasks waiting for me' }).getByRole('row').filter({ hasText: 'Validation rules for manual journal entries' })
  await task.getByRole('button', { name: 'Approve' }).first().click()
  const approve = page.getByRole('dialog')
  await approve.getByRole('textbox').first().fill('Checked against the (synthetic) memorandum')
  await approve.getByRole('button', { name: /^Approve/ }).click()
  await expect(approve).toBeHidden()

  await page.goto('/validation-rules')
  await page.getByRole('table', { name: 'Kinds of record' }).getByRole('row').filter({ hasText: 'Manual journal entries' }).click()
  const approved = page.getByRole('table', { name: 'History of the rules' }).getByRole('row').filter({ hasText: reason })
  await expect(approved).toContainText('Approved')
  await expect(approved).toContainText('Joy Config Approver')
  await approved.getByRole('button', { name: 'Show' }).click()
  await expect(page.getByRole('table', { name: /^Rules from/ })).toContainText('Description has at least 12 characters')
  expect(errors).toEqual([])
})
