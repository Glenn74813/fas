// Renders the project's UML and ER diagrams (Mermaid blocks in docs/technical) to SVG for the bid's Annex B.
// Needs the mermaid package (MERMAID_JS=path/to/mermaid.min.js). Output: docs/bid/build/diagrams.json
// Run from the repo root: source .tools/env.sh && PLAYWRIGHT_BROWSERS_PATH=.tools/ms-playwright MERMAID_JS=… node docs/bid/tools/diagrams.mjs
import { createRequire } from 'node:module'
import { readFileSync, readdirSync, writeFileSync, mkdirSync } from 'node:fs'
import path from 'node:path'

const root = path.resolve(path.dirname(new URL(import.meta.url).pathname), '../../..')
const require = createRequire(path.join(root, 'frontend/package.json'))
const { chromium } = require('@playwright/test')
const tech = path.join(root, 'docs/technical')

// [file, kind, max diagrams] in the order of TOR 27.7.2's list
const SOURCES = [
  ['uml/README.md', 'Architecture, deployment and data flow', 99],
  ['uml/use-cases.md', 'Use case', 99],
  ...readdirSync(path.join(tech, 'uml/classes')).sort().map((f) => [`uml/classes/${f}`, 'Class', 99]),
  ['uml/sequences.md', 'Sequence', 99],
  ['uml/workflow-activities.md', 'Activity (approval workflow)', 6],
  ['uml/states.md', 'State', 99],
  ['uml/components.md', 'Component', 99],
  ...readdirSync(path.join(tech, 'erd')).filter((f) => f.endsWith('.md')).sort().map((f) => [`erd/${f}`, 'Entity-relationship', 99]),
]

const blocks = []
for (const [file, kind, max] of SOURCES) {
  const lines = readFileSync(path.join(tech, file), 'utf8').split('\n')
  let heading = path.basename(file, '.md'), doc = '', taken = 0
  for (let i = 0; i < lines.length && taken < max; i++) {
    const h = lines[i].match(/^(#{1,4})\s+(.*)$/)
    if (h) {
      if (h[1].length === 1 && !doc) doc = h[2].trim()
      heading = h[2].replace(/`/g, '').trim()
      continue
    }
    if (lines[i].trim() === '```mermaid') {
      const body = []
      while (++i < lines.length && lines[i].trim() !== '```') body.push(lines[i])
      blocks.push({ kind, source: file, title: heading === doc || !heading ? doc : heading, doc, code: body.join('\n') })
      taken++
    }
  }
}

const browser = await chromium.launch()
const page = await browser.newPage()
await page.setContent('<html><body></body></html>')
await page.addScriptTag({ path: process.env.MERMAID_JS })
await page.evaluate(() => window.mermaid.initialize({
  startOnLoad: false, theme: 'neutral', securityLevel: 'strict', fontFamily: 'Arial, Liberation Sans, sans-serif',
  flowchart: { htmlLabels: false }, er: { useMaxWidth: false }, sequence: { useMaxWidth: false },
}))
const out = []
for (const [i, b] of blocks.entries()) {
  const svg = await page.evaluate(async ({ id, code }) => {
    try { return (await window.mermaid.render(id, code)).svg } catch (e) { return 'ERROR ' + e.message }
  }, { id: `d${i}`, code: b.code })
  if (svg.startsWith('ERROR')) { console.log('skip', b.source, b.title, svg.slice(0, 120)); continue }
  out.push({ kind: b.kind, source: b.source, title: b.title, doc: b.doc, svg })
}
await browser.close()
mkdirSync(path.join(root, 'docs/bid/build'), { recursive: true })
writeFileSync(path.join(root, 'docs/bid/build/diagrams.json'), JSON.stringify(out))
console.log(`${out.length} of ${blocks.length} diagrams rendered`)
