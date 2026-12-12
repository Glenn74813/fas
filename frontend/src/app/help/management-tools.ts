import type { PageHelp } from './types'

// Management tools (TOR 7.1–7.8; increment 82): the transaction inquiry screen, and the drilldown, comparison,
// cumulative-balance and export tasks added to the screens that already had help.

export const MANAGEMENT_TOOLS_HELP: Record<string, PageHelp> = {
  '/transaction-inquiry': {
    purpose: 'Finds posted transactions (journal lines) by any combination of criteria: upload batch number, transaction (journal) number, source document number, account code, name and type, posting and document dates, fund, office, source, who prepared and approved it, payee or party, description and amount.',
    who: 'Accountants, the Chief Accountant, the Controller and auditors (anyone who may run ad hoc reports and read the ledgers).',
    tasks: [
      {
        title: 'Find transactions',
        steps: [
          'Choose the **Posted from** and **Posted to** dates.',
          'Fill in any other criteria. Only those filled in are applied, and all of them must hold. **Account code (and below)** takes the account and every account under it; **Amount from** and **Amount to** look at the line amount, debit or credit.',
          'Click **Find**. Click a journal number to open the journal, and from there its source document.',
        ],
      },
      {
        title: 'Save a query and run it again',
        steps: [
          'Click **Save the query**, give it a name and tick **Share** if others should see it. Each save is kept as a version.',
          'Next time, pick it under **Saved query**, choose the dates and click **Find**.',
        ],
      },
      {
        title: 'Export the results',
        steps: ['Click **Excel** or **CSV**. Amounts are numbers and account codes stay text, so leading zeros are kept. The export is recorded in the audit trail.'],
      },
    ],
    tips: ['The batch number is the number of the upload (Imports) a journal came in; journals entered on screen or posted by a module have none.'],
  },
}

/** Tasks added to existing screens' help. */
export const MANAGEMENT_TOOLS_TASKS: Record<string, PageHelp['tasks']> = {
  '/statements': [
    {
      title: 'See what makes up an amount (drilldown)',
      steps: [
        'Click any amount of a statement line. A line of accounts lists each account with its amount; a total lists the lines it adds or takes away, and each can be opened in turn.',
        'Click **General ledger** beside an account to see its postings for the same period, fund and offices, then a journal number to open the journal and **Source document** to reach the voucher, receipt, bill or check.',
        'Click **Export** in the window to save the breakdown as Excel or CSV.',
      ],
    },
    {
      title: 'Compare years',
      steps: ['Choose **Compare with** up to four earlier years (five in all), then tick **Show the change** to add the change in pesos and per cent against the year before.'],
    },
  ],
  '/coa-statements': [
    {
      title: 'See what makes up an amount (drilldown)',
      steps: [
        'Click any amount (this year or an earlier year). The window lists the COA accounts in the line, or the lines in a total.',
        'Click **General ledger** to see the account\'s postings with the same fund and Report by, then open a journal and its source document.',
      ],
    },
    {
      title: 'Compare up to five years',
      steps: ['Choose **Compare with** up to four earlier years and tick **Show the change** for the change in pesos and per cent.'],
    },
  ],
  '/ledgers': [
    {
      title: 'Cumulative balance of an account over a range of periods',
      steps: [
        'Open **Cumulative balance**. Choose the account (it takes the accounts below it), **From the period** and **To the period**; the range can span fiscal years.',
        'Optionally choose a fund, an office or **Report by**, and click **Show**.',
        'Each period shows the balance brought in, the debits and credits, and the cumulative balance after it, with a chart; **Ledger** opens that period\'s postings.',
      ],
    },
    {
      title: 'From the trial balance to the transactions',
      steps: ['Click an account code in the trial balance: the general ledger opens for the same period, fund, office and Report by. Click a journal number to open it.'],
    },
  ],
  '/journals': [
    {
      title: 'See the source document of a posted journal',
      steps: [
        'Open the journal and click **Source document**. It shows the document (voucher, receipt, bill, check, inspection report …) with its date, party, amount and status, every journal posted from it, and the upload batch for an imported journal.',
        'Click **Open the document** to go to it on its own screen.',
      ],
    },
  ],
}

/** On every screen: the Export button of the page heading. */
export const EXPORT_TASK: PageHelp['tasks'][number] = {
  title: 'Save this screen as Excel, CSV or PDF',
  steps: [
    'Click **Export** at the top right and choose **Excel workbook**, **CSV file** or **Print or save as PDF**.',
    'Every table on the screen is saved (one sheet each in Excel) as it is shown, with the filters applied. Amounts are numbers, dates are dates and codes stay text.',
  ],
}
