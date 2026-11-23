import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Bank reconciliation records (MP 6.3) on the demo's HO-OPR-01 statement: a match is undone with a reason, and the
// reconciliation is sent for review with its difference explained.

test('the bank reconciler books, undoes and re-books a line, then sends the reconciliation for review', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Tess Bank Reconciler', '/bank-reconciliation')
  await page.goto('/bank-reconciliation')
  await page.getByRole('combobox', { name: 'Bank account' }).click()
  await page.getByRole('option', { name: /^HO-OPR-01/ }).click()
  const lines = page.getByRole('table', { name: 'Statement lines' })
  const opening = lines.getByRole('row').filter({ hasText: 'DEMO-ST-1' })

  const book = async (note: string) => {
    await opening.getByRole('button', { name: 'Match…' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.getByLabel(/Where it is booked/).fill(note)
    await dialog.getByRole('button', { name: 'Match' }).click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
  }
  await book('Wrong journal')
  await expect(opening).toContainText('Booked: Wrong journal')
  await opening.getByRole('button', { name: 'Undo match' }).click()
  const undo = page.getByRole('dialog')
  await undo.getByLabel(/Reason/).fill('Booked against the wrong journal (synthetic)')
  await undo.getByRole('button', { name: 'Undo match' }).click()
  await expect(opening).toContainText('Unmatched')
  await book('Demo opening balance journal')
  await expect(opening).toContainText('Booked: Demo opening balance journal')

  await page.getByRole('button', { name: 'Send for review' }).click()
  const send = page.getByRole('dialog')
  await send.getByRole('textbox').fill('Differences are demo vouchers not yet presented (synthetic)')
  await send.getByRole('button', { name: 'Send for review' }).click()
  await expect(page.getByText(/is waiting for review/)).toBeVisible()
  await page.getByRole('tab', { name: 'Reconciliations kept' }).click()
  await expect(page.getByRole('table', { name: 'Reconciliations kept' }).getByRole('row').nth(1)).toContainText('Waiting for review')
  expect(errors).toEqual([])
})
