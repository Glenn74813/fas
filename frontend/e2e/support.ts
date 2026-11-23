import { expect, type Page } from '@playwright/test'

/** Signs in through the local portal's demo sign-in page (the stand-in for Entra ID). */
export async function signIn(page: Page, name: string, path = '/') {
  await page.goto(path)
  await expect(page).toHaveURL(/\/dev-login$/)
  await page.getByRole('button', { name: new RegExp(`^${name}`) }).click()
  await expect(page.getByLabel('Signed-in user')).toContainText(name)
}

export async function signOut(page: Page) {
  // the signed-in user at the foot of the menu opens My profile and Sign out
  await page.getByLabel('Signed-in user').click()
  await page.getByRole('menuitem', { name: 'Sign out' }).click()
  // the server ends the session and sends the browser on to the sign-in page (Entra's logout in production)
  await expect(page).toHaveURL(/\/dev-login$/)
  await expect(page.getByLabel('Signed-in user')).toHaveCount(0)
}

/** Fails the test on any Content-Security-Policy violation or uncaught error in the page. */
export function watchForErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`))
  page.on('console', (m) => {
    if (m.type() === 'error' && /Content Security Policy|Refused to/.test(m.text())) errors.push(`csp: ${m.text()}`)
  })
  return errors
}
