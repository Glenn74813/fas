import { expect, test, type Page } from '@playwright/test'
import { signIn, signOut } from './support'

// Automated accessibility sweep (MP-21-09): every page in the menu of a spread of roles is opened, and the browser's
// own accessibility tree is checked for controls a screen reader could not name (fields, lists, buttons, links),
// images without a text alternative, and the page language. It complements, and does not replace, a manual audit.
const ROLES = ['Ana Administrator', 'Carla Chief Accountant', 'Olga AP Clerk', 'Noel Treasurer', 'Wes AR Accountant', 'Bea Billing Officer',
  'Sol Supply Officer', 'Pat Property Officer', 'Ella Budget Officer', 'Ivan Config Maker', 'Sid System Admin', 'Iris Integration Admin']

const UNNAMED = /^\s*- (textbox|combobox|button|checkbox|radio|spinbutton|link|slider|switch|searchbox|listbox|tab)(\s*\[[^\]]*\])*\s*:?\s*$/

async function problems(page: Page): Promise<string[]> {
  const found: string[] = []
  const tree = await page.locator('body').ariaSnapshot()
  for (const line of tree.split('\n')) {
    if (UNNAMED.test(line)) found.push(`unnamed control: ${line.trim()}`)
  }
  const images = await page.locator('img:not([alt])').count()
  if (images) found.push(`${images} image(s) without alt text`)
  const lang = await page.locator('html').getAttribute('lang')
  if (!lang) found.push('no page language')
  return found
}

test('every menu page and tab names its controls for assistive technology', async ({ page }) => {
  test.setTimeout(600_000)
  const report: string[] = []
  const seen = new Set<string>()
  let tabsSeen = 0
  for (const role of ROLES) {
    await signIn(page, role)
    const links = await page.getByRole('navigation', { name: 'Modules' }).getByRole('link').evaluateAll((as) => as.map((a) => a.getAttribute('href') ?? ''))
    for (const href of links.filter((h) => h.startsWith('/'))) {
      if (seen.has(href)) continue
      seen.add(href)
      await page.goto(href)
      await page.waitForLoadState('networkidle')
      await expect(page.locator('h2').first()).toBeVisible()
      for (const p of await problems(page)) report.push(`${href} (${role}): ${p}`)
      // and each tab of the page
      const tabs = page.getByRole('main').getByRole('tab')
      const count = await tabs.count()
      for (let t = 0; t < count; t++) {
        const name = (await tabs.nth(t).textContent()) ?? `tab ${t + 1}`
        if (await tabs.nth(t).isDisabled()) continue
        await tabs.nth(t).click()
        await page.waitForLoadState('networkidle')
        for (const p of await problems(page)) report.push(`${href} › ${name} (${role}): ${p}`)
        tabsSeen++
      }
    }
    await signOut(page)
  }
  expect(seen.size).toBeGreaterThan(20)
  expect(tabsSeen).toBeGreaterThan(20)
  expect(report).toEqual([])
})
