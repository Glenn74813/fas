import { expect, test } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// The error and transaction logs, audited reveal of masked numbers and the alert on an unauthorized attempt
// (TOR 27.4, 27.5.4-27.5.6, 27.6.16; MP-16.2-03).

test('the system administrator handles the demo error and finds the transactions', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Sid System Admin')
  await page.getByRole('navigation', { name: 'Modules' }).getByRole('link', { name: 'Operations' }).click()
  await expect(page.getByRole('heading', { name: 'Operations' })).toBeVisible()
  const log = page.getByRole('table', { name: 'Error log' })
  await log.getByRole('row').filter({ hasText: 'DEMO_ERROR' }).click()
  const dialog = page.getByRole('dialog', { name: 'DEMO_ERROR in demo-data' })
  await expect(dialog.getByLabel('Stack trace')).toContainText('IllegalStateException')
  await expect(dialog.getByRole('table', { name: 'Error details' })).toContainText('None: a demonstration entry')
  await dialog.getByRole('button', { name: 'Acknowledge' }).click()
  await expect(dialog).toContainText('ACKNOWLEDGED')
  await dialog.getByRole('button', { name: 'Resolve' }).click()
  const resolve = page.getByRole('dialog', { name: 'Resolve error' })
  await resolve.getByRole('textbox').fill('Demo entry reviewed')
  await resolve.getByRole('button', { name: 'Resolve' }).click()
  await expect(dialog).toContainText('Demo entry reviewed')
  await dialog.getByRole('button', { name: 'Close' }).click()

  await page.getByRole('tab', { name: 'Transactions' }).click()
  await page.getByLabel('Path contains').fill('/resolve')
  const tx = page.getByRole('table', { name: 'Transaction log' })
  await expect(tx).toContainText('OperationsController.resolve')
  await expect(tx).toContainText('200 SUCCESS')
  expect(errors).toEqual([])
})

test('the treasurer reveals a bank number; an attempt without the right alerts the security administrator', async ({ page }) => {
  const errors = watchForErrors(page)
  await signIn(page, 'Noel Treasurer', '/cash?tab=banks')
  await page.goto('/cash?tab=banks')
  const banks = page.getByRole('table', { name: 'Bank accounts' })
  await expect(banks.getByLabel('number of HO-OPR-01', { exact: true })).not.toContainText('000111222333')
  await banks.getByRole('button', { name: 'Reveal number of HO-OPR-01' }).click()
  await expect(banks.getByLabel('number of HO-OPR-01', { exact: true })).toHaveText('000111222333')
  await signOut(page)

  // the treasury officer sees bank accounts but may not reveal them: no button, and a forged call is refused
  await signIn(page, 'Mia Treasury Officer', '/cash?tab=banks')
  await page.goto('/cash?tab=banks')
  await expect(banks.getByLabel('number of HO-OPR-01', { exact: true })).toBeVisible()
  await expect(banks.getByRole('button', { name: 'Reveal number of HO-OPR-01' })).toHaveCount(0)
  const status = await page.evaluate(async () => {
    const list = (await (await fetch('/api/v1/cash/bank-accounts')).json()) as { id: string; code: string }[]
    const id = list.find((b) => b.code === 'HO-OPR-01')!.id
    const token = decodeURIComponent(document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))!.split('=')[1])
    return (await fetch(`/api/v1/cash/bank-accounts/${id}/reveal`, { method: 'POST', headers: { 'X-XSRF-TOKEN': token } })).status
  })
  expect(status).toBe(403)
  await signOut(page)

  await signIn(page, 'Ana Administrator', '/operations?tab=security')
  await page.goto('/operations?tab=security')
  await page.getByLabel('Alerts only').check()
  const events = page.getByRole('table', { name: 'Security events' })
  await expect(events).toContainText('UNMASK_DENIED')
  await expect(events).toContainText('an unauthorized attempt to reveal a masked value by user Mia Treasury Officer')
  expect(errors).toEqual([])
})
