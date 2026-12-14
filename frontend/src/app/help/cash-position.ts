import type { PageHelp } from './types'

// TOR 15.1–15.4, 15.6, 15.16 (increment 91): cash position, cash requirement, sources and application of funds, checks
// per fund and the multi-year cash-flow forecast. Increment 130: the rules of the cash requirement and the cash accounts
// of the sources and application statement are approved settings (placeholders until PCSO's), and the default scenario.
export const CASH_POSITION_HELP: Record<string, PageHelp> = {
  '/cash-position': {
    purpose:
      'Shows the cash of each fund (operating, charity, prize) and each bank account as of any date, what is due for payment against it, where each fund’s cash came from and went to, the checks issued and released per fund, and the cash-flow forecast by month, quarter or year up to five years ahead.',
    who: 'The Treasurer, treasury officers, cashiers, accountants, the Chief Accountant and auditors. Forecast scenarios are prepared by treasury officers or accountants and approved by the Treasurer, the Chief Accountant or the Controller.',
    tasks: [
      {
        title: 'Run the cash balance report as of a date',
        steps: [
          'Open the **Cash balance** tab. Set the **Beginning date** and the **As of** date.',
          'Choose a **Fund** and a **Bank account**, or leave all. To see it per department, branch or sector, choose it in **Group accounts by**; to cover only the offices under one unit, use **Report by**.',
          'Each line shows the beginning balance per books, deposits and transfers in, checks issued or prepared, cancelled checks, checks voided after being recorded as issued (issued before the beginning date, or released, then cancelled), stale checks taken back, transfers out, other entries per books and the ending balance. Beside it are the checks still unreleased and those released but not yet paid by the bank.',
          'Click an amount to list its checks (check number, voucher, payee, office, status at the date, reason). Use **Export** to save the tables as Excel or CSV, or to print them.',
        ],
      },
      {
        title: 'See the cash requirement of vouchers due',
        steps: [
          'Open the **Cash requirement** tab. Choose a **Fund** or all, and the **Required through** date.',
          '**Rules in force** at the top names the due-date rule, the due buckets and whether approved obligations not yet vouchered are counted, and whether each is an approved setting (with its date) or still a placeholder.',
          'Each fund shows what is due in each bucket, the cumulative amount and the cash left after each bucket. A warning says from which bucket cash runs short.',
          'Each voucher shows its due date (by the rule in force; the placeholder is its latest billing’s date plus the supplier’s payment terms), its office and its funding source. Vouchers whose check is prepared or cash is being paid are listed as under way and are not counted again.',
          'When obligations are counted, approved purchase orders not yet vouchered are listed in their own table (ordered, already vouchered, not yet vouchered; due their expected delivery plus the terms) and added to their bucket and the cumulative requirement.',
        ],
      },
      {
        title: 'Replace a placeholder rule with PCSO’s own',
        steps: [
          'Open **Administration > Configuration** and find the setting: **checks.cash-requirement.due-date-rule** (basis BILLING_RECEIVED_PLUS_TERMS, INVOICE_DATE_PLUS_TERMS, VOUCHER_DATE_PLUS_TERMS or VOUCHER_DATE_PLUS_FIXED_DAYS with fixedDays; defaultTermsDays for suppliers without terms), **checks.cash-requirement.buckets** (the buckets in order: code, label, from and to days; the first has no from, the last no to, each starts the day after the one before), **checks.cash-requirement.include-obligations** (true or false) or **checks.fund-sources.cash-accounts** (the account codes counted as cash, each with the accounts under it, and whether every bank account’s cash account is added).',
          'The placeholder is shown beside the setting. Propose PCSO’s value (or the placeholder as it is) with the date it takes effect; a value that does not fit (for example buckets that overlap or leave a gap) is refused with the reason.',
          'Another person approves it. From its date the reports use it and the heading shows it as approved; earlier dates keep the rule then in force.',
        ],
      },
      {
        title: 'Read the sources and application of funds',
        steps: [
          'Open the **Sources and application of funds** tab and set the period, the fund and **Report by** if needed.',
          '**Rules in force** names the accounts counted as cash (placeholder: UACS 101 Cash and Cash Equivalents and the accounts under it, plus every bank account’s cash account) and whether that is an approved setting.',
          'For each fund: cash at the beginning, the sources (accounts credited against cash, such as sales, collections and transfers from other funds), the applications (accounts debited against cash, such as prizes, assistance, suppliers and transfers to other funds) and cash at the end.',
        ],
      },
      {
        title: 'Consolidate the checks of a fund',
        steps: [
          'Open the **Checks per fund** tab and set the period.',
          'Each fund shows the checks issued (with those taken back), released and still outstanding, and under it each bank account. Click a bank account to list its checks.',
        ],
      },
      {
        title: 'Forecast cash flows over several years',
        steps: [
          'Open the **Forecast** tab. Choose the **Fund**, **By** (month, quarter or year), the number of **Years** and a **Scenario**: it opens on the **Default scenario in force**; you may choose another approved scenario or open documents only.',
          'A note says which scenario is used and, when its assumptions are a placeholder, that PCSO replaces it by approving its own default scenario.',
          'Each period shows the opening cash, receipts and payments from open documents and from the scenario’s assumptions, and the closing cash; a year summary follows. A warning shows when cash runs short.',
          'To compare later with what happens, type a **Baseline name** and click **Save this forecast as a baseline**. Under **Actual versus forecast**, choose the baseline: each period begun shows the receipts, payments and closing cash expected and posted, with the variance.',
        ],
      },
      {
        title: 'Prepare and approve a forecast scenario',
        steps: [
          'Click **New scenario**. Give its name, its case (base, optimistic, pessimistic or other) and its basis.',
          'Say how open documents settle: the share of open receipts collected and how many days late receipts and payments come.',
          'Add the assumptions: fund, receipt or payment, what it is, its yearly amount, its yearly change in percent, and the first and last year. Click **Save as draft**, then **Submit**.',
          'To make it the forecast’s default, tick **Default scenario of the forecast once approved** and give the date; tick **Placeholder assumptions** while PCSO has not confirmed them.',
          'Another person with approval rights opens the list and clicks **Approve** (or **Disapprove** with a reason). Only approved scenarios can be chosen for the forecast; an approved scenario is not changed, only retired. The approved default with the latest date not after today is the one in force, so PCSO’s own default replaces the placeholder from its date.',
        ],
      },
    ],
    tips: [
      'Balances are per books: the cash account of each bank account for its fund. When two bank accounts share one cash account, a note says so and the totals count it once.',
      'Checks dated back appear as of their check date, as the books record them.',
    ],
  },
}
