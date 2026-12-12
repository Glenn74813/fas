// The visible words of a screen and where they are, so that build/mark.py can highlight, on each screenshot, the
// terms that answer a Technical Specification item (PCSO pre-bid conference: "The bidder shall highlight or mark the
// specific parameter in the reference document corresponding to the compliance in the technical specification").
// Coordinates are CSS pixels of the 1440 x 900 viewport, which are the screenshot's pixels.
export async function textBoxes(page) {
  return page.evaluate(() => {
    const W = window.innerWidth
    const H = window.innerHeight
    const out = []
    const seen = new Set()
    const zone = (el) => (el.closest('[role=dialog]') ? 'dialog' : el.closest('nav, aside, .MuiDrawer-root') ? 'nav'
      : el.closest('header, .MuiAppBar-root') ? 'bar' : 'main')
    const kind = (el) => {
      const t = el.closest('[role=tab]')
      if (t) return t.getAttribute('aria-selected') === 'true' ? 'tab-selected' : 'tab'
      if (el.closest('h1, h2, h3, h4, h5, h6, .MuiTypography-h4, .MuiTypography-h5, .MuiTypography-h6')) return 'heading'
      if (el.closest('th, [role=columnheader]')) return 'column'
      if (el.closest('button, [role=button], a')) return 'button'
      if (el.closest('label, legend, .MuiFormLabel-root, .MuiInputLabel-root')) return 'label'
      if (el.closest('.MuiChip-root')) return 'chip'
      if (el.closest('td, [role=cell]')) return 'cell'
      return 'text'
    }
    const add = (el, text) => {
      const r = el.getBoundingClientRect()
      if (r.width < 4 || r.height < 6 || r.bottom <= 0 || r.top >= H || r.right <= 0 || r.left >= W) return
      const st = getComputedStyle(el)
      if (st.visibility === 'hidden' || Number(st.opacity) === 0) return
      text = text.replace(/\s+/g, ' ').trim()
      if (text.length < 2 || text.length > 160) return
      const box = [Math.max(0, r.left), Math.max(0, r.top), Math.min(W, r.right), Math.min(H, r.bottom)].map(Math.round)
      const key = box.join(',') + text
      if (seen.has(key)) return
      seen.add(key)
      out.push({ text, box, kind: kind(el), zone: zone(el) })
    }
    // the smallest element around each run of text, so the highlight sits on the words
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT)
    const parents = new Set()
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      if (n.textContent.trim() && n.parentElement && !n.parentElement.closest('script, style, svg')) parents.add(n.parentElement)
    }
    for (const el of parents) {
      const own = [...el.childNodes].filter((c) => c.nodeType === 3).map((c) => c.textContent).join(' ')
      add(el, own)
    }
    // form fields: their label, placeholder or value
    for (const el of document.querySelectorAll('input, textarea, [role=combobox]')) {
      const label = el.getAttribute('aria-label') || el.getAttribute('placeholder') || ''
      if (label) add(el, label)
    }
    return out
  })
}

// Screens that show nothing until a period, account or bank account is chosen: choose the first real option of each
// empty choice in the main area (and an account for an account picker), then press "Show" where the screen has one.
// Read-only: it only makes choices; it presses no button that saves.
const OPTIONAL = /fund|org unit|office|type|status|source|compare|module|show|flag|category|warehouse|role/i
const THIS_MONTH = new Date().toLocaleString('en-US', { month: 'long', year: 'numeric' }) // e.g. "December 2026"
const ACCOUNT_WITH_POSTINGS = '10102020' // Cash in Bank - Local Currency, Savings Account: the demo data posts to it

export async function fillParameters(page, settle) {
  const main = page.locator('main')
  if ((await main.locator('td, [role=cell]').count()) >= 4) return false // already shows data: leave its filters
  let changed = false
  const selects = main.locator('[role=combobox]:not(input)')
  for (let i = 0; i < (await selects.count()); i++) {
    const sel = selects.nth(i)
    if (!(await sel.isVisible().catch(() => false))) continue
    const shown = ((await sel.textContent()) ?? '').replace(/[​\s]/g, '')
    if (shown) continue
    const label = await sel.evaluate((e) => (e.getAttribute('aria-labelledby') ?? '').split(' ')
      .map((id) => document.getElementById(id)?.textContent ?? '').join(' ') || (e.closest('.MuiFormControl-root')?.querySelector('label')?.textContent ?? ''))
    if (OPTIONAL.test(label)) continue // an optional filter: left blank, so the screen shows everything
    await sel.click().catch(() => {})
    const opts = page.locator('[role=listbox] [role=option]')
    await opts.first().waitFor({ timeout: 2000 }).catch(() => {})
    const n = await opts.count()
    let picked = false
    const texts = []
    for (let k = 0; k < n; k++) texts.push(((await opts.nth(k).textContent()) ?? '').trim())
    const current = texts.findIndex((t) => (/period/i.test(label) && t.includes(THIS_MONTH))
      || (/account/i.test(label) && t.startsWith(ACCOUNT_WITH_POSTINGS)))
    for (let k = current >= 0 ? current : 0; k < n; k++) {
      const t = texts[k]
      if (t && !/^(all|any|none|—|-|\(none\)|all funds|all offices)$/i.test(t)) {
        await opts.nth(k).click()
        picked = true
        break
      }
    }
    if (!picked) await page.keyboard.press('Escape')
    changed ||= picked
    await page.waitForTimeout(300)
  }
  const pickers = main.locator('input[role=combobox]')
  for (let i = 0; i < (await pickers.count()); i++) {
    const inp = pickers.nth(i)
    if (!(await inp.isVisible().catch(() => false)) || (await inp.inputValue())) continue
    const label = (await inp.getAttribute('aria-label')) ?? (await inp.evaluate((e) => e.closest('.MuiFormControl-root')?.querySelector('label')?.textContent ?? ''))
    if (!/account|supplier|customer|agent|employee|item|bank/i.test(label)) continue
    await inp.click()
    if (/account/i.test(label)) await inp.fill(ACCOUNT_WITH_POSTINGS)
    const opt = page.locator('[role=listbox] [role=option]').first()
    if (await opt.waitFor({ timeout: 2500 }).then(() => true).catch(() => false)) {
      await opt.click()
      changed = true
    } else await page.keyboard.press('Escape')
    await page.waitForTimeout(300)
  }
  const show = main.getByRole('button', { name: /^(Show|View|Preview)$/ })
  if (await show.count()) {
    await show.first().click().catch(() => {})
    changed = true
  }
  if (changed) await settle(page)
  return changed
}
