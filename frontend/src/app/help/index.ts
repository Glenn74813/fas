import { ADMINISTRATION_HELP } from './administration'
import { COA_CONTROLS_HELP } from './coa-controls'
import { OVERVIEW_ACCOUNTING_HELP } from './overview-accounting'
import { RECEIVABLES_SUPPLY_BUDGET_HELP } from './receivables-supply-budget'
import { TREASURY_PAYABLES_HELP } from './treasury-payables'
import type { PageHelp } from './types'

/** How to use each screen, by its menu path. */
export const HELP: Record<string, PageHelp> = {
  ...OVERVIEW_ACCOUNTING_HELP,
  ...TREASURY_PAYABLES_HELP,
  ...RECEIVABLES_SUPPLY_BUDGET_HELP,
  ...ADMINISTRATION_HELP,
  ...COA_CONTROLS_HELP,
}
