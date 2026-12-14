import type { PageHelp } from './types'

/** Increment 167, branch access (TOR 1.6, 27.2.10): what a branch user sees, what head office sees, and the demo users to try. */
export const BRANCH_ACCESS_TASKS: Record<string, PageHelp['tasks']> = {
  '/access': [
    {
      title: 'Give a branch its own access',
      steps: [
        'Request the role as usual and choose the branch in **Limit to org unit**. Tick **Include units below the selected org unit** so the branch\'s satellite offices are included; for a region or area head, choose the region or area and tick it too.',
        'Once approved, the user sees and records **only that office\'s** transactions: lists, searches, exports and reports show its records alone, and office pickers offer only its offices.',
        'A link to another office\'s record (a voucher, receipt or purchase request) opens as **not found**, the same as a record that does not exist, so other branches\' records cannot be looked up.',
        'Leave **Limit to org unit** empty for head office staff. They see every office, and they alone have the consolidated reports, the inter-branch entries and the settings that apply to all offices.',
      ],
    },
    {
      title: 'Try branch access in the demo',
      steps: [
        'Sign in as **Cebu Branch Cashier**: **Cash management** shows only Cebu\'s receipts and its bank account VIS-COL-01; nothing of Davao.',
        'Sign in as **Cebu Branch Accountant**: **Accounts payable** lists only Cebu\'s vouchers. A Davao voucher\'s link shows "not found".',
        'Sign in as **Davao Branch Cashier** for the same from Davao\'s side, or as **NCR Region Head** (read-only) for every NCR branch.',
        'Sign in as a head office user such as **Screen Check (all roles)**: both branches appear, and **Ledgers › Branches and consolidation › Consolidated trial balance** shows a column for each branch.',
      ],
    },
  ],
  '/ledgers': [
    {
      title: 'Branch figures and the consolidated trial balance',
      steps: [
        'A branch user\'s ledgers and trial balance hold their own office\'s figures only.',
        'Head office sees every office, and under **Branches and consolidation** the **Consolidated trial balance**: head office and each branch side by side, the reciprocal accounts eliminated, and the consolidated total.',
      ],
    },
  ],
}
