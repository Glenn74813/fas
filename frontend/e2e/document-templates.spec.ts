import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Printed documents through approved templates (TOR 1.22): the demo loads the sample COA-format templates.

test('a journal prints as a COA Journal Entry Voucher, and the second print is marked as a reprint', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Ben Accountant', '/journals')
  await page.goto('/journals')
  await page.getByRole('textbox', { name: 'Number, description or reference' }).fill('Demo opening balance')
  await page.getByRole('row').filter({ hasText: 'Demo opening balance' }).first().click()
  const journal = page.getByRole('dialog')
  await journal.getByRole('button', { name: 'Print JEV' }).click()
  const printed = page.getByRole('dialog').filter({ hasText: 'Journal Entry Voucher' }).last()
  const frame = printed.frameLocator('iframe[title="Printed document"]')
  await expect(frame.getByText('JOURNAL ENTRY VOUCHER', { exact: true })).toBeVisible()
  await expect(frame.getByText('Philippine Charity Sweepstakes Office').first()).toBeVisible() // also in the BIR footer
  // the first copy ever printed is the original; an earlier run may have printed this journal already
  const label = (await frame.getByText(/^(ORIGINAL|REPRINT — COPY \d+)$/).textContent()) ?? ''
  const copy = label === 'ORIGINAL' ? 1 : Number(label.replace(/\D/g, ''))
  if (copy === 1) await expect(printed.getByText('Original', { exact: true })).toBeVisible()
  await printed.getByRole('button', { name: 'Close' }).click()
  await journal.getByRole('button', { name: 'Print JEV' }).click()
  const again = page.getByRole('dialog').filter({ hasText: 'Journal Entry Voucher' }).last()
  await expect(again.frameLocator('iframe[title="Printed document"]').getByText(`REPRINT — COPY ${copy + 1}`, { exact: true })).toBeVisible()
  await again.getByRole('button', { name: 'Close' }).click()
  await page.keyboard.press('Escape')
  await signOut(page)

  await signIn(page, 'Ivan Config Maker', '/document-templates')
  await page.goto('/document-templates')
  const types = page.getByRole('table', { name: 'Document types' })
  for (const name of ['Journal Entry Voucher', 'Disbursement Voucher', 'Inspection and Acceptance Report', 'Supplier confirmation letter', 'Transmittal slip']) {
    await expect(types.getByRole('row').filter({ has: page.getByRole('cell', { name, exact: true }) })).toContainText('Version 1')
  }
  expect(errors).toEqual([])
})
