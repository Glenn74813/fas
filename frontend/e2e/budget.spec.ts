import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Budget preparation, the utilization registry and the APP comparison (TOR 21.1, 21.3, 21.6, 21.7).

test('the budget officer proposes a revenue budget; the approver approves it; the reports show it', async ({ page }) => {
  const errors = watchForErrors(page)
  const title = `Rental income (e2e ${Date.now() % 1_000_000})`
  await signIn(page, 'Ella Budget Officer', '/budget?tab=preparation')
  await page.goto('/budget?tab=preparation')
  // the demo's approved proposal is listed
  await expect(page.getByRole('table', { name: 'Budget proposals' })).toContainText("Demo sales and agents' deductions")
  await page.getByRole('button', { name: 'New proposal' }).click()
  const editor = page.getByRole('dialog', { name: /New budget proposal/ })
  await editor.getByLabel('Title').fill(title)
  const line = editor.getByLabel('Budget line 1')
  await line.getByRole('combobox', { name: 'Kind' }).click()
  await page.getByRole('option', { name: 'Revenue' }).click()
  await line.getByRole('combobox', { name: 'Fund' }).click()
  await page.getByRole('option', { name: /Operating/ }).click()
  await line.getByRole('combobox', { name: 'Office' }).click()
  await page.getByRole('option', { name: /^HO / }).click()
  // the account list follows the kind: income accounts for revenue
  await line.getByRole('combobox', { name: 'Account (income)' }).fill('40202050')
  await page.getByRole('option', { name: /^40202050 / }).click()
  await line.getByLabel('Annual amount').fill('120000.00')
  await editor.getByRole('button', { name: 'Save draft' }).click()
  const dialog = page.getByRole('dialog', { name: `Budget proposal · ${title}` })
  await expect(dialog.getByRole('table', { name: 'Proposal lines' })).toContainText('10,000.00')
  await dialog.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(dialog).toContainText('pending approval')
  await dialog.getByRole('button', { name: 'Close' }).click()
  await signOut(page)

  await signIn(page, 'Fe Budget Approver', '/tasks')
  await page.goto('/tasks')
  await page.getByRole('table', { name: 'Tasks waiting for me' }).getByRole('row').filter({ hasText: title }).getByRole('button', { name: 'Approve' }).click()
  const approve = page.getByRole('dialog')
  await approve.getByRole('textbox').first().fill('Within the approved projection (synthetic)')
  await approve.getByRole('button', { name: /^Approve/ }).click()
  await expect(approve).toBeHidden()

  await page.goto('/budget?tab=reports')
  await page.getByRole('combobox', { name: 'Report' }).click()
  await page.getByRole('option', { name: 'Revenue budget against actual' }).click()
  await expect(page.getByRole('table', { name: 'Revenue budget' })).toContainText('120,000.00')
  await page.getByRole('combobox', { name: 'Report' }).click()
  await page.getByRole('option', { name: /Registry of Budget Utilization/ }).click()
  const registry = page.getByRole('table', { name: 'Budget utilization' })
  await expect(registry).toContainText('MOOE')
  await expect(registry).toContainText('1,350,000.00')

  await page.goto('/budget?tab=app')
  const app = page.getByRole('table', { name: 'APP against actual procurement' })
  await expect(app).toContainText('Laptop computers')
  await expect(app).toContainText('not in plan')
  expect(errors).toEqual([])
})
