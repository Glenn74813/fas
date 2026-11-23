import { expect, request, test } from '@playwright/test'
import { signIn, watchForErrors } from './support'

// A 1x1 white PNG (synthetic test image).
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4//8/AAX+Av4N70a4AAAAAElFTkSuQmCC', 'base64')

// API keys for system clients (TOR 27.3.3): the security administrator registers a client and issues a key, which is
// shown once; the key works on the API without a browser session until it is revoked.
test('a system client is registered, its key calls the API, and a revoked key is refused', async ({ page, baseURL }) => {
  const errors = watchForErrors(page)
  const name = `E2E interface ${Date.now() % 1_000_000} (synthetic)`
  await signIn(page, 'Ana Administrator', '/access')
  await page.goto('/access')
  await page.getByRole('tab', { name: 'System clients' }).click()
  await page.getByRole('button', { name: 'Register a system client' }).click()
  const reg = page.getByRole('dialog')
  await reg.getByRole('textbox', { name: 'Name' }).fill(name)
  await reg.getByRole('button', { name: 'Register' }).click()
  await expect(reg).toBeHidden()
  // the client's own card: the innermost paper that names it (the list around it holds every client)
  const client = page.getByRole('main').locator('div.MuiPaper-root').filter({ hasText: name }).last()
  await client.getByRole('button', { name: 'Issue a key' }).click()
  const issue = page.getByRole('dialog')
  await issue.getByRole('textbox', { name: 'Key name' }).fill('test server')
  await issue.getByRole('button', { name: 'Issue' }).click()
  const shown = page.getByRole('dialog').filter({ hasText: 'cannot be shown again' })
  const key = (await shown.getByLabel('New API key').textContent())!.trim()
  expect(key).toMatch(/^fas_[A-Za-z0-9]{10}_[A-Za-z0-9]{40}$/)
  await shown.getByRole('button', { name: 'Done' }).click()

  // another system, with no browser session
  const other = await request.newContext({ baseURL })
  const me = await other.get('/api/v1/me', { headers: { 'X-API-Key': key } })
  expect(me.status()).toBe(200)
  expect((await me.json()).displayName).toBe(name)
  expect((await other.get('/api/v1/me')).status()).toBe(401)

  await expect(client.getByRole('table')).toContainText('test server')
  await client.getByRole('button', { name: 'Revoke' }).click()
  const revoke = page.getByRole('dialog')
  await revoke.getByRole('textbox').first().fill('Rotated (synthetic)')
  await revoke.getByRole('button', { name: 'Revoke' }).click()
  await expect(revoke).toBeHidden()
  await expect(client.getByRole('table')).toContainText('Revoked')
  expect((await other.get('/api/v1/me', { headers: { 'X-API-Key': key } })).status()).toBe(401)
  await other.dispose()
  expect(errors).toEqual([])
})

// Scheduled alerts (TOR 22.2.4): the supply officer asks to be told every Monday about stock at its reorder point.
test('the supply officer sets a weekly alert and sees what it would list today', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Sol Supply Officer', '/alerts')
  await page.goto('/alerts')
  await page.getByRole('button', { name: 'New alert' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox', { name: 'Tell me about' }).click()
  await page.getByRole('option', { name: 'Stock at its reorder point' }).click()
  await expect(dialog.getByRole('spinbutton', { name: 'Days ahead' })).toHaveCount(0)
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(dialog).toBeHidden()
  const row = page.getByRole('table', { name: 'My alerts' }).getByRole('row').filter({ hasText: 'Stock at its reorder point' }).first()
  await expect(row).toContainText('Every Monday')
  await row.getByRole('button', { name: "See today's list" }).click()
  await expect(page.getByRole('dialog').filter({ hasText: /today's list/i })).toBeVisible()
  expect(errors).toEqual([])
})

// Property photos (TOR 22.4.5, 22.4.6): added to the card within the approved limits; a removed photo is kept.
test('the property officer adds a photo to the projector and removes it', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Pat Property Officer', '/property')
  await page.goto('/property')
  await page.getByRole('row').filter({ hasText: 'Projector, 4000 lumens (demo)' }).first().getByRole('cell').nth(1).click()
  const card = page.getByRole('dialog').filter({ hasText: 'Property card' })
  await expect(card).toContainText('Up to 6 photos of 5 MB each')
  await card.getByRole('textbox', { name: 'Caption' }).fill('Front view (E2E)')
  await card.getByLabel('Photo file').setInputFiles({ name: 'front.png', mimeType: 'image/png', buffer: PNG })
  const photo = card.getByRole('img', { name: 'Front view (E2E)' })
  await expect(photo).toBeVisible()
  expect(await photo.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(1)
  await card.locator('.MuiCard-root').filter({ hasText: 'Front view (E2E)' }).getByRole('button', { name: 'Remove' }).click()
  const remove = page.getByRole('dialog').filter({ hasText: 'Remove the photo' })
  await remove.getByRole('textbox').first().fill('Test photo (synthetic)')
  await remove.getByRole('button', { name: 'Remove' }).click()
  await expect(card.getByRole('img', { name: 'Front view (E2E)' })).toHaveCount(0)
  await card.getByLabel('Show removed').check()
  await expect(card).toContainText('kept until')
  await card.getByRole('button', { name: 'Close' }).click()

  // the live activity of the property module (TOR 22.2.1)
  await page.getByRole('tab', { name: 'Activity' }).click()
  await expect(page.getByText(/^Live · updated/)).toBeVisible()
  await expect(page.getByRole('table', { name: 'Property activity' }).getByRole('row').nth(1)).toBeVisible()
  expect(errors).toEqual([])
})
