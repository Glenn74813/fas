import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// Capitalized improvements and reclassification of PPE (MP 10.3-04): the request waits for depreciation to be current.

test('the property officer requests an improvement of the projector and is told to run depreciation first', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Pat Property Officer', '/property')
  await page.goto('/property')
  // the property number opens the card
  await page.getByRole('row').filter({ hasText: 'Projector, 4000 lumens (demo)' }).first().getByRole('cell').nth(1).click()
  const card = page.getByRole('dialog').filter({ hasText: 'Property card' })
  await card.getByRole('button', { name: 'Improvement' }).click()
  const dialog = page.getByRole('dialog').filter({ hasText: 'Capitalized improvement' })
  await expect(dialog).toContainText('Routine repairs and maintenance are expenses')
  await dialog.getByLabel('Cost of the improvement').fill('8000')
  await dialog.getByLabel('Months added to the useful life').fill('12')
  await dialog.getByLabel(/What was improved/).fill('Lamp and optics upgrade (synthetic)')
  await dialog.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(dialog.getByText(/Run depreciation up to .* first/)).toBeVisible()
  await dialog.getByRole('button', { name: 'Cancel' }).click()
  await card.getByRole('button', { name: 'Reclassify' }).click()
  await expect(page.getByRole('dialog').filter({ hasText: 'Reclassify' })).toContainText('move to the new class')
  expect(errors).toEqual([])
})
