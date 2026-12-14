import { ADMINISTRATION_HELP } from './administration'
import { COA_CONTROLS_HELP } from './coa-controls'
import { OVERVIEW_ACCOUNTING_HELP } from './overview-accounting'
import { RECEIVABLES_SUPPLY_BUDGET_HELP } from './receivables-supply-budget'
import { TREASURY_PAYABLES_HELP } from './treasury-payables'
import { EXPORT_TASK, MANAGEMENT_TOOLS_HELP, MANAGEMENT_TOOLS_TASKS } from './management-tools'
import { DATA_INTEGRATION_TASKS } from './data-integration'
import { COLLECTIONS_TASKS } from './collections'
import { CASH_GENERAL_HELP, CASH_GENERAL_TASKS } from './cash-general'
import { CASH_POSITION_HELP } from './cash-position'
import { AP_LEDGER_HELP } from './ap-ledger'
import { CHECK_PREPARATION_HELP } from './check-preparation'
import { BRANCH_ACCESS_TASKS } from './branch-access'
import type { PageHelp } from './types'

/** How to use each screen, by its menu path. */
export const HELP: Record<string, PageHelp> = {
  ...OVERVIEW_ACCOUNTING_HELP,
  ...TREASURY_PAYABLES_HELP,
  ...RECEIVABLES_SUPPLY_BUDGET_HELP,
  ...ADMINISTRATION_HELP,
  ...COA_CONTROLS_HELP,
  ...MANAGEMENT_TOOLS_HELP,
  ...CASH_GENERAL_HELP,
  ...CASH_POSITION_HELP,
  ...AP_LEDGER_HELP,
  ...CHECK_PREPARATION_HELP,
}

// TOR 7.x (increment 82): the drilldown, comparison and cumulative-balance tasks, and on every screen its Export
for (const [path, tasks] of Object.entries(MANAGEMENT_TOOLS_TASKS)) {
  const page = HELP[path]
  if (page) HELP[path] = { ...page, tasks: [...page.tasks, ...tasks] }
}
// TOR 9.1–9.3 (increment 84): upload details, history, formats and the integration map
for (const [path, tasks] of Object.entries(DATA_INTEGRATION_TASKS)) {
  const page = HELP[path]
  if (page) HELP[path] = { ...page, tasks: [...page.tasks, ...tasks] }
}
// TOR 10.2 (increment 86): the cashier's session, bank account assignment, deposit slips and the summary
for (const [path, tasks] of Object.entries(COLLECTIONS_TASKS)) {
  const page = HELP[path]
  if (page) HELP[path] = { ...page, tasks: [...page.tasks, ...tasks] }
}
// TOR 10.1 (increment 85): spoiled and returned checks, the printed check
for (const [path, tasks] of Object.entries(CASH_GENERAL_TASKS)) {
  const page = HELP[path]
  if (page) HELP[path] = { ...page, tasks: [...page.tasks, ...tasks] }
}
// branch access (increment 167): what a branch user sees, head office's consolidated view, the demo users to try
for (const [path, tasks] of Object.entries(BRANCH_ACCESS_TASKS)) {
  const page = HELP[path]
  if (page) HELP[path] = { ...page, tasks: [...page.tasks, ...tasks] }
}
// The COA financial statements are tabs of Financial statements: their help is listed there, and /coa-statements
// (kept only as an old address that opens the tab) has none of its own.
{
  const coa = HELP['/coa-statements']
  const fs = HELP['/statements']
  if (coa && fs) {
    HELP['/statements'] = {
      ...fs,
      purpose: `${fs.purpose} The **COA financial statements** and **Disclosures** tabs: ${coa.purpose}`,
      tasks: [...coa.tasks, ...fs.tasks.filter((t) => !coa.tasks.some((c) => c.title === t.title))],
      sections: [...(coa.sections ?? []), ...(fs.sections ?? [])],
      tips: [...(coa.tips ?? []), ...(fs.tips ?? [])],
    }
  }
  delete HELP['/coa-statements']
}
for (const [path, page] of Object.entries(HELP)) {
  if (!page.tasks.some((t) => t.title === EXPORT_TASK.title)) HELP[path] = { ...page, tasks: [...page.tasks, EXPORT_TASK] }
}
