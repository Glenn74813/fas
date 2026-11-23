import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

test('a deep link without a session goes to sign-in, then to the page asked for', async ({ page }) => {
  const errors = watchForErrors(page)
  const response = await page.goto('/audit')
  // the backend serves the SPA for browser routes; the SPA's first API call finds no session and starts sign-in
  expect(response?.status()).toBe(200)
  await expect(page).toHaveURL(/\/dev-login$/)
  await page.getByRole('button', { name: /^Ana Administrator/ }).click()
  await expect(page.getByLabel('Signed-in user')).toContainText('Ana Administrator')
  await page.goto('/audit')
  await expect(page.getByRole('heading', { name: 'Audit log' })).toBeVisible()
  expect(errors).toEqual([])
})

test('the server sends the security headers and keeps the session cookie from scripts', async ({ page, context }) => {
  const response = await page.goto('/')
  const headers = response!.headers()
  expect(headers['content-security-policy']).toContain("script-src 'self'")
  expect(headers['content-security-policy']).toContain("frame-ancestors 'none'")
  expect(headers['x-content-type-options']).toBe('nosniff')
  await page.getByRole('button', { name: /^Ben Accountant/ }).click()
  await expect(page.getByLabel('Signed-in user')).toContainText('Ben Accountant')
  const session = (await context.cookies()).find((c) => c.name === 'SESSION')
  expect(session?.httpOnly).toBe(true)
  expect(await page.evaluate(() => document.cookie)).not.toContain('SESSION')
})

test('the menu shows only what the role may use, and the API refuses the rest', async ({ page }) => {
  await signIn(page, 'Ben Accountant')
  const nav = page.getByRole('navigation', { name: 'Modules' })
  await expect(nav.getByRole('link', { name: 'Journals' })).toBeVisible()
  await expect(nav.getByRole('link', { name: 'Users and access' })).toHaveCount(0)
  await expect(nav.getByRole('link', { name: 'Integrations' })).toHaveCount(0)
  const status = await page.evaluate(async () => (await fetch('/api/v1/iam/users')).status)
  expect(status).toBe(403)
})

test('signing out ends the session on the server', async ({ page }) => {
  await signIn(page, 'Ben Accountant')
  await signOut(page)
  const status = await page.evaluate(async () => (await fetch('/api/v1/me')).status)
  expect(status).toBe(401)
})
