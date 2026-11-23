import type { PageHelp } from './types'

/** Screens added for the controls of the COA references (increment 52). */
export const COA_CONTROLS_HELP: Record<string, PageHelp> = {
  '/coa-findings': {
    purpose: 'Keeps the status of implementation of COA’s audit recommendations (the AAPSI that goes with the annual report) and the notices of suspension, disallowance and charge COA issues, until each is settled, appealed or lifted.',
    who: 'The Chief Accountant and the Controller record and update them; accountants, the Treasurer and COA’s auditors can see them.',
    tasks: [
      {
        title: 'Record an audit recommendation',
        steps: [
          'Open **Audit recommendations** and click **Add recommendation**.',
          'Enter the **audit year**, the **report reference** (e.g. the Annual Audit Report, part and observation number), the **observation** and the **recommendation**.',
          'Choose the **office** responsible, the person responsible and the **target date**, then **Save**.',
        ],
      },
      {
        title: 'Update the status of implementation',
        steps: [
          'Click **Update status** on the recommendation.',
          'Choose **Fully implemented**, **Partially implemented**, **Not implemented** or **No longer applicable**.',
          'Describe the **management action taken**; for partial or no implementation, give the **reason**. **Save**.',
          'The chips above the table count the recommendations by status; **Past target date** counts those not yet fully implemented whose target has passed.',
        ],
      },
      {
        title: 'Record and follow a COA notice',
        steps: [
          'Open **Notices** and click **Record notice**: choose suspension, disallowance or charge, and enter its number, dates, the transaction concerned, the amount and the reason.',
          'Leave **Answer or appeal by** blank to use 90 days from receipt for a suspension and 6 months for a disallowance or charge, or enter the date COA gave.',
          'As it is settled, click **Settle** and enter the amount and the official receipt or notice of settlement; it closes when fully settled.',
          'Click **Appeal** when an appeal is filed, or **Lift** when COA lifts the suspension or sets the disallowance aside.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Notifications (the bell):** subscribe to **COA recommendations due** and **COA notices to answer** under My alerts to be reminded before target and response dates.',
          '**Accounts payable, cash and journals:** the notice names the voucher, check or receipt concerned; settlements are collected through Cash management and recorded here with their receipt number.',
          '**Audit log:** every recommendation, status change and notice action is recorded.',
        ],
      },
    ],
  },
  '/cash-exceptions': {
    purpose: 'Records checks the bank returns unpaid (dishonored), with their Notice of Dishonored Checks and redemption, and overages and shortages found when a collecting officer’s cash is counted (GAM Vol. I ch. 5).',
    who: 'The Treasurer records them; cashiers and accountants can see them.',
    tasks: [
      {
        title: 'Record a dishonored check',
        steps: [
          'Open **Dishonored checks** and click **Record dishonored check**.',
          'Choose the **deposited receipt** and the **check**, the date the bank returned it and the bank’s reason, then **Record**.',
          'The receipt is cancelled, a numbered **Notice of Dishonored Checks** is issued, and the amount moves from the bank account to **Other Receivables** from the drawer.',
        ],
      },
      {
        title: 'Record the redemption',
        steps: [
          'The drawer pays again in cash or by certified check: issue an order of payment and an official receipt in **Cash management**, using the nature PCSO set up for redeemed checks.',
          'Back here, click **Redeemed** on the notice and choose that receipt.',
        ],
      },
      {
        title: 'Record a cash count result',
        steps: [
          'Open **Overages and shortages** and click **Record cash count result**.',
          'Choose **Shortage** or **Overage**, the collecting officer, fund and office, the count date, the amount and the explanation, then **Record**.',
          'A shortage is a receivable from the officer; when restituted on an official receipt, click **Restituted** and choose the receipt. An overage is taken up as income.',
          'The officer counted cannot record their own result.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Cash management:** the dishonored check comes from a deposited receipt; redemptions and restitutions are official receipts issued there.',
          '**Journal entries:** each record posts automatically, with accounts from the posting rules PCSO approved (dishonored check, officer shortage, overage).',
          '**Bank reconciliation:** the bank’s debit memo for the returned check matches the dishonored-check entry.',
        ],
      },
    ],
  },
  '/property-losses': {
    purpose: 'Records property reported lost, stolen, damaged or destroyed (RLSDDP/RLSDDSP) and the accountable officer’s request for relief from accountability (PD 1445 s.73; COA Circular 2022-004).',
    who: 'The property officer and Accounting record losses and relief; anyone with access to property can see them.',
    tasks: [
      {
        title: 'Report a loss',
        steps: [
          'Click **Report loss**, choose the property and what happened, and describe the circumstances.',
          'If the item is in an end-user’s custody, enter its **current replacement cost**: the end-user is charged that amount at once.',
          'If it is in storage, choose the **accountable officer**: they are charged its carrying amount only if no request for relief is filed within **30 days**.',
        ],
      },
      {
        title: 'Record the request for relief and COA’s decision',
        steps: [
          'Click **Relief requested** and enter the date and reference of the request filed with COA.',
          'When COA decides, click **Record decision**: **Relief granted** reverses any charge; **Relief denied** charges the officer if not yet charged.',
        ],
      },
    ],
    sections: [
      {
        title: 'How it connects to other modules',
        items: [
          '**Property (PPE):** the item’s status changes to lost, stolen, damaged or destroyed, and the report shows on its property card and on the RLSDDP/RLSDDSP report.',
          '**Journal entries:** the charge posts Dr Due from Officers and Employees / Cr Other Deferred Credits, from the posting rules PCSO approved; relief reverses it.',
          '**Disposal:** taking the item off the books (Loss of Assets) is still done through a disposal in Property.',
        ],
      },
    ],
    tips: ['A daily run charges losses of property in storage once their 30 days pass without a request for relief.'],
  },
}
