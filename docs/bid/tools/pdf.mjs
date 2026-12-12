// Prints docs/bid/build/statement-of-compliance.html to docs/bid/Statement-of-Compliance-FAS.pdf (A4), with the
// project in the running header and the initials box and page number in every footer.
// Run from the repo root: source .tools/env.sh && PLAYWRIGHT_BROWSERS_PATH=.tools/ms-playwright node docs/bid/tools/pdf.mjs
import { createRequire } from 'node:module'
import path from 'node:path'
import { pathToFileURL } from 'node:url'

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '../../..')
const require = createRequire(path.join(root, 'frontend/package.json'))
const { chromium } = require('@playwright/test')

const src = path.join(root, process.argv[2] ?? 'docs/bid/build/statement-of-compliance.html')
const out = path.join(root, process.argv[3] ?? 'docs/bid/Statement-of-Compliance-FAS.pdf')

const browser = await chromium.launch()
const page = await browser.newPage()
await page.goto(pathToFileURL(src).href, { waitUntil: 'load' })
await page.evaluate(() => Promise.all([...document.images].map((i) => (i.complete ? null : new Promise((r) => (i.onload = i.onerror = r))))))
await page.pdf({
  path: out,
  format: 'A4',
  printBackground: true,
  tagged: true, // a tagged PDF, which Chromium needs for the outline
  outline: true, // PDF bookmarks from the headings (Annex A, B, C)
  preferCSSPageSize: true, // header, footer and page numbers are @page margin boxes in template.html
})
await browser.close()
console.log(out)
