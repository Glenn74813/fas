import { expect, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

test('the integration administrator watches the outbox and channels', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Iris Integration Admin')
  await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Integrations' }).click()
  await expect(page.getByRole('heading', { name: 'Integrations' })).toBeVisible()
  // nothing is subscribed in the demo, so nothing leaves the FAS
  await expect(page.getByRole('table', { name: 'Outbox messages' })).toContainText('intg.event-subscriptions')
  await page.getByRole('tab', { name: 'Channels' }).click()
  await expect(page.getByRole('table', { name: 'Channels' })).toContainText('No channels are configured')
  expect(errors).toEqual([])
})
