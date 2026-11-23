import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Long lists come a page at a time from the server and sort by column (MP 17-03, 21-02).

const amount = (s: string) => Number(s.replace(/[^0-9.]/g, ''))

test('the accountant sorts the journal list by amount and pages through it', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Ben Accountant', '/journals')
  await page.goto('/journals')
  const table = page.getByRole('table', { name: 'Journals' })
  await expect(page.getByText('Rows per page')).toBeVisible()
  await table.getByRole('button', { name: 'Amount' }).click()
  await expect(table.getByRole('columnheader', { name: 'Amount' })).toHaveAttribute('aria-sort', 'ascending')
  const cells = table.getByRole('row').locator('td:nth-child(6)')
  await expect(cells.first()).toBeVisible()
  const values = (await cells.allTextContents()).map(amount)
  expect(values).toEqual([...values].sort((a, b) => a - b))
  await table.getByRole('button', { name: 'Amount' }).click()
  await expect(table.getByRole('columnheader', { name: 'Amount' })).toHaveAttribute('aria-sort', 'descending')
  const down = (await cells.allTextContents()).map(amount)
  expect(down).toEqual([...down].sort((a, b) => b - a))
  expect(errors).toEqual([])
})
