import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// The property forms of TOR 22.9.1: the lease report and a GAM form over the register.

test('the property officer prints the lease report and the semi-expendable issues', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Pat Property Officer', '/property?tab=forms')
  await page.goto('/property?tab=forms')
  await page.getByRole('combobox', { name: 'Form' }).click()
  await page.getByRole('option', { name: 'Report on lease of real properties' }).click()
  await expect(page.getByRole('table', { name: 'PCSO as lessor' })).toContainText('Demo Caterer Inc.')
  const lessee = page.getByRole('table', { name: 'PCSO as lessee' })
  await expect(lessee).toContainText('LW-DEMO-01')
  await expect(lessee).toContainText('ending soon')
  await expect(page.getByText(/Monthly rental income .*15,000\.00/)).toBeVisible()

  await page.getByRole('combobox', { name: 'Form' }).click()
  await page.getByRole('option', { name: /^RSPI/ }).click()
  await expect(page.getByRole('heading', { name: /Report on Semi-expendable Property Issued/ })).toBeVisible()
  await expect(page.getByRole('table', { name: 'Property form' })).toBeVisible()
  expect(errors).toEqual([])
})
