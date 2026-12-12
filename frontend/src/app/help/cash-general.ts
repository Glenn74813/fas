import type { PageHelp } from './types'

/** Increment 85, cash management general (TOR 10.1): the cash and check reports page, and the check tasks it adds. */
export const CASH_GENERAL_HELP: Record<string, PageHelp> = {
  '/cash-check-reports': {
    purpose:
      'The treasury’s reports for any period: where each check stands, the checks spoiled, returned or cancelled, the checks ready or not yet ready for release, how long each check took per user against PCSO’s target, the COA cash records (Cash Receipts Record, Checks and ADA Disbursements Record, Cash Disbursements Record, Report of Cash Disbursements, Petty Cash Fund Record), and how collections were transferred to each fund.',
    who: 'The Treasurer, treasury officers, cashiers, disbursing officers, accountants and auditors (anyone who can read checks or cash reports).',
    tasks: [
      {
        title: 'Run a report',
        steps: [
          'Choose the **Report**, then the **From** and **To** dates (any period: a day, a month, a quarter or a year).',
          'Narrow it by **Bank account**, **Fund** and **Report by** (a sector, region, branch or office and the offices under it) where the report offers them.',
          'Use **Export** at the top right to save the tables as Excel or CSV, or to print them.',
        ],
      },
      {
        title: 'Print a COA form',
        steps: [
          'For the Cash Receipts Record, the Checks and ADA Disbursements Record, the Cash Disbursements Record, the Report of Cash Disbursements and the Petty Cash Fund Record, choose **Print COA form**.',
          'The form is COA’s own layout (GAM Vol. II appendices 29, 34, 40, 41 and 50), filled for the period and the account chosen, with the certification and the name of the person printing it. Its Excel copy is under the same dialog.',
          'The **Report of Cash Disbursements** also shows on screen: each cash or petty cash voucher paid in the period (cancelled ones left out, as on the form) with its responsibility center, account and amount, and the total. Click the voucher number to open the voucher, or the account to open its general ledger for the period; **Export** saves the table.',
        ],
      },
      {
        title: 'Follow up checks',
        steps: [
          '**Check status report**: every check dated in the period with its status at the end of the period: prepared, on hand, released, negotiated (cleared by the bank), stale, spoiled, returned or cancelled.',
          '**Checks not yet available for release** shows what each is waiting for (which signature, or the cancellation approval); **Checks available for release** shows both signatories in the order they signed.',
          '**Check time monitoring per user** shows, per preparer and per check, the hours from the voucher’s approval to the check, to its signing and to its release, and whether it met the approved target (setting **Target time for a check**, under Administration › Configuration; the demo sets 24 hours). When the setting **How the target time for a check is counted** is WORKING_HOURS, only office hours on working days count (the approved office hours and holidays), and a **Working hours** column is shown.',
        ],
      },
      {
        title: 'Transfer collections to the funds',
        steps: [
          'Choose **Breakdown of fund transfers of collections**. Sales collections allocated from remittances are split by fund at the shares PCSO approved (the prize, charity and operating funds); other collections stay in their own fund unless transferred.',
          'Each line shows what was collected for the fund, what was transferred (posted), what is awaiting approval and what is still to transfer, with the destination account (or the suggested one).',
          'Make the transfer under **Cash management › Fund transfers** (or **Receivables › Transfers of allocated collections** for sales); once approved it is posted and appears here with its journal number.',
        ],
      },
    ],
    tips: [
      'The Checks and ADA Disbursements Record closes on the bank account’s balance per books: entries posted to the account by other means (bank charges, interest, journal entries) are shown on one line, which opens the general ledger.',
    ],
  },
}

export const CASH_GENERAL_TASKS: Record<string, PageHelp['tasks']> = {
  '/checks': [
    {
      title: 'Take back a check as spoiled, returned or cancelled',
      steps: [
        'On an unreleased check choose **Cancel…** and pick **Spoiled** (the form was misprinted or damaged), **Returned unreleased** or **Cancel for another reason**.',
        'Give the reason and **Submit for approval**. Once the Treasurer approves, the check is voided, its entry reversed and the voucher can be paid with a new check; the number is never reused.',
        'The check is listed in **Cash and check reports › Spoiled, returned and cancelled checks** with who asked and who approved.',
      ],
    },
    {
      title: 'Print the check with its signatories',
      steps: [
        'Once both signatures are in, choose **Print check**: the check is printed on PCSO’s approved check layout with the countersignatory and the principal signatory (and the third signatory above the amount PCSO set), in the order they signed.',
      ],
    },
  ],
}
