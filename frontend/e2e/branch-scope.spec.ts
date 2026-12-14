import { expect, test, type Page } from '@playwright/test'
import { signIn, signOut, watchForErrors } from './support'

// Branch-scoped access (Inc 167; TOR 1.6, 27.2.10) on the demo's Cebu (VIS-01) and Davao (MIN-01) branches
// (localportal/BranchScopeDemo): a Cebu user sees Cebu's records only and a Davao record's link is not found; head
// office sees both branches and the consolidated trial balance.

const CEBU_DV = 'Electricity of the Cebu Branch office (demo)'
const DAVAO_DV = 'Electricity of the Davao Branch office (demo)'

/** The id of the demo voucher with these particulars, read as the signed-in user. */
async function voucherId(page: Page, particulars: string): Promise<string> {
  const response = await page.request.get('/api/v1/ap/vouchers', { headers: { Accept: 'application/json' } })
  expect(response.ok()).toBe(true)
  const found = ((await response.json()) as { id: string; particulars: string }[]).find((v) => v.particulars === particulars)
  expect(found, particulars).toBeDefined()
  return found!.id
}

test('a Cebu user sees only Cebu; head office sees both branches and the consolidated trial balance', async ({ page }) => {
  const errors = watchForErrors(page)

  // head office: both branches' bank accounts and vouchers, and a column per branch in the consolidated trial balance
  await signIn(page, 'Screen Check', '/cash?tab=banks')
  await page.goto('/cash?tab=banks')
  const allBanks = page.getByRole('table', { name: 'Bank accounts' })
  await expect(allBanks).toContainText('VIS-COL-01')
  await expect(allBanks).toContainText('MIN-COL-01')
  const cebuDv = await voucherId(page, CEBU_DV)
  const davaoDv = await voucherId(page, DAVAO_DV)
  await page.goto(`/payables?id=${davaoDv}`)
  await expect(page.getByRole('dialog')).toContainText(DAVAO_DV)
  await page.goto(`/payables?id=${cebuDv}`)
  await expect(page.getByRole('dialog')).toContainText(CEBU_DV)
  await page.goto('/ledgers?tab=branches')
  await page.getByRole('combobox', { name: 'Report' }).click()
  await page.getByRole('option', { name: 'Consolidated trial balance' }).click()
  const consolidated = page.getByRole('table', { name: 'Consolidated trial balance' })
  await expect(consolidated).toContainText('VIS-01')
  await expect(consolidated).toContainText('MIN-01')
  await signOut(page)

  // the Cebu cashier: Cebu's bank account and undeposited receipt only
  await signIn(page, 'Cebu Branch Cashier', '/cash?tab=banks')
  await page.goto('/cash?tab=banks')
  const banks = page.getByRole('table', { name: 'Bank accounts' })
  await expect(banks).toContainText('VIS-COL-01')
  await expect(banks).not.toContainText('MIN-COL-01')
  await expect(banks).not.toContainText('HO-OPR-01')
  await page.goto('/cash?tab=cashier')
  const undeposited = page.getByRole('table', { name: 'Receipts' })
  await expect(undeposited).toContainText('Cebu Branch Demo Payor 3')
  await expect(undeposited).not.toContainText('Davao Branch')
  await signOut(page)

  // the Cebu accountant: Cebu's voucher in the list, Davao's not; Davao's link is not found
  await signIn(page, 'Cebu Branch Accountant', '/payables')
  await page.goto('/payables')
  const vouchers = page.getByRole('table', { name: 'Disbursement vouchers' })
  await expect(vouchers).toContainText(CEBU_DV)
  await expect(vouchers).not.toContainText(DAVAO_DV)
  await page.goto(`/payables?id=${davaoDv}`)
  await expect(page.getByText(/not found/i).first()).toBeVisible()
  await expect(page.getByText(DAVAO_DV)).toHaveCount(0)
  expect(errors).toEqual([])
})
