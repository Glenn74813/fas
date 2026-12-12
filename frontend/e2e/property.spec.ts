import { expect, test, type Page } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Property tags, the physical count and the employee's own accountability (TOR 22.3.3, 22.4.11, 22.9.1(9)-(11)) on the
// demo portal's opening property: a projector issued to Yna and two desktop computers in storage, all at office HO.

async function propertyNumbers(page: Page, description: string): Promise<string[]> {
  return page.evaluate(async (d) => {
    const list = await (await fetch('/api/v1/property/assets?q=' + encodeURIComponent(d))).json()
    return list.rows.map((r: { propertyNo: string }) => r.propertyNo)
  }, description)
}

test('an employee without roles sees and prints her own accountability', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Yna Records Clerk')
  await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'My accountability' }).click()
  const table = page.getByRole('table', { name: 'My accountability' })
  await expect(table).toContainText('Projector, 4000 lumens (demo)')
  await expect(table).toContainText('held')
  await expect(page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Property (PPE)' })).toHaveCount(0)
  expect(errors).toEqual([])
})

test('the property officer tags an item, replaces the tag, and scanning the old tag still finds it', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Pat Property Officer', '/property?tab=scan')
  await page.goto('/property?tab=scan')
  const [desktop] = await propertyNumbers(page, 'Desktop computer')
  const scan = page.getByLabel('Scan or look up')
  await scan.fill(desktop!)
  await scan.press('Enter')
  await page.getByRole('button', { name: 'Open property card' }).click()
  await page.getByRole('button', { name: 'Tag', exact: true }).click()
  const tagDialog = page.getByRole('dialog').filter({ hasText: `Tag · ${desktop}` })
  await tagDialog.getByRole('button', { name: 'Issue tag' }).click()
  await expect(tagDialog.getByRole('img', { name: `QR code ${desktop}-T1` })).toBeVisible()

  await tagDialog.getByRole('button', { name: 'Replace tag' }).click()
  const reason = page.getByRole('dialog').filter({ hasText: 'Replace tag' }).last()
  await reason.getByRole('textbox').fill('Label peeled off')
  await reason.getByRole('button', { name: 'Replace' }).click()
  await expect(tagDialog.getByRole('table', { name: 'Tag history' })).toContainText('superseded')
  await expect(tagDialog.getByRole('img', { name: `QR code ${desktop}-T2` })).toBeVisible()
  await page.keyboard.press('Escape')
  await page.keyboard.press('Escape')

  await scan.fill(`${desktop}-T1`)
  await scan.press('Enter')
  await expect(page.getByText(`Tag ${desktop}-T1 was replaced by ${desktop}-T2`)).toBeVisible()
  expect(errors).toEqual([])
})

test('a physical count finds the items scanned and lists the one not found as missing', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Pat Property Officer', '/property?tab=counts')
  await page.goto('/property?tab=counts')
  const desktops = await propertyNumbers(page, 'Desktop computer')
  await page.getByRole('button', { name: 'Start a count' }).click()
  const start = page.getByRole('dialog').filter({ hasText: 'Start a physical count' })
  await start.getByLabel('Office').click()
  await page.getByRole('option', { name: /^HO / }).click()
  await start.getByLabel('Fund').click()
  await page.getByRole('option', { name: /^OPERATING/ }).click()
  await start.getByRole('button', { name: 'Start' }).click()

  const count = page.getByRole('dialog').filter({ hasText: 'Report on the Physical Count of PPE' })
  // other specs add property to HO's operating fund, so the count covers however many items the office holds
  await expect(count).toContainText(/0 of \d+ found/)
  const total = Number((await count.textContent())!.match(/0 of (\d+) found/)![1])
  expect(total).toBeGreaterThanOrEqual(3)
  const field = count.getByLabel('Scan item')
  for (const no of desktops) {
    await field.fill(no)
    await field.press('Enter')
    await expect(count.getByRole('table', { name: 'Count result' }).getByRole('row').filter({ hasText: no })).toContainText('found')
  }
  await expect(count).toContainText(`2 of ${total} found`)
  await count.getByRole('button', { name: 'Submit for approval' }).click()
  await expect(count).toContainText(`${total - 2} missing`)
  await expect(count.getByRole('table', { name: 'Count result' }).getByRole('row').filter({ hasText: 'Projector' })).toContainText('missing')
  await page.keyboard.press('Escape')
  await signOut(page)

  // the property approver approves the result
  await signIn(page, 'Ray Property Approver', '/tasks')
  await page.goto('/tasks')
  const task = page.getByRole('table', { name: 'Tasks waiting for me' }).getByRole('row').filter({ hasText: /Physical count/ })
  await task.getByRole('button', { name: 'Approve' }).click()
  const approve = page.getByRole('dialog')
  await approve.getByRole('textbox').first().fill('Count checked (synthetic)')
  await approve.getByRole('button', { name: /^Approve/ }).click()
  await expect(approve).toBeHidden()
  expect(errors).toEqual([])
})
