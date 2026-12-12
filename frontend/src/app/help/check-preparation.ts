import type { PageHelp } from './types'

/** Increment 93 (TOR 15.9, 15.11, 15.13-15.15, 15.18, 15.19): check preparation, controls and banking. */
export const CHECK_PREPARATION_HELP: Record<string, PageHelp> = {
  '/check-preparation': {
    purpose:
      'Prepare checks for approved vouchers in batches, on the bank account PCSO’s assignment rules name; approve and draw manual (hand-written) checks; print checks in runs on the right check stock; report issued and voided checks to the banks (positive pay) and decide the checks a bank flags; keep each bank’s file layouts and delivery; and see the funds available on each account. A check is never issued without sufficient funds, and nobody can override that.',
    who: 'Check preparers, the Treasurer and treasury officers; bank reconcilers for statement files; auditors can read everything.',
    tasks: [
      {
        title: 'Prepare a batch of checks',
        steps: [
          'Open **Batch preparation**. Narrow the approved vouchers by **Payee**, voucher dates or bank account; each voucher shows the account its assignment rule names.',
          'Tick the vouchers (or the box in the header for all). The totals per bank account show the funds available; a shortfall is marked in red and that batch will be refused.',
          'Use **Hold selected for me** while you check them: another preparer sees who holds them and cannot draw them until you prepare them, let go, or the hold expires.',
          'Choose **Prepare checks**. The checks are numbered in order from each account’s booklet, all or none. Sending the same batch twice (a double click, a lost connection) prepares it once.',
          'If the system warns of a **possible duplicate** (same payee and amount recently), check it; if it is genuine, give the reason and prepare again.',
        ],
      },
      {
        title: 'Request and draw a manual check',
        steps: [
          'Open **Manual checks** and choose **Request a manual check**: pick the approved voucher, the ground (emergency, printer unavailable, the bank’s requirement) and say why.',
          'The request goes to the Treasurer, then to the Finance Head and the General Manager for large amounts. The tab shows the levels in force: until PCSO approves its own, the placeholder bands are the Finance Head from ₱500,000 and the General Manager from ₱5,000,000, changed under **Workflow routing** (approved by another person). While it waits its amount is held against the account.',
          'Once approved, a preparer who did not approve it chooses **Draw the check** and writes the check by hand with the number shown. Manual checks are never printed.',
        ],
      },
      {
        title: 'Print checks',
        steps: [
          'Open **Printing** and choose the bank account. The check stock and print alignment come from the account’s bank interface profile.',
          'Run an **Alignment test** first to print a voided sample on the stock; adjust the profile’s alignment if needed.',
          'Tick the checks and choose **Print checks**, then print each check from the run.',
          'Under **Print runs to confirm**, tick any spoiled forms, say what happened and **Confirm the run**. Spoiled checks go to the Treasurer to be voided; their numbers are not reused.',
          'To print a check again, **Ask for a reprint** with the reason; another person approves it and it can be printed once. Every copy is in the **Print log**.',
        ],
      },
      {
        title: 'Positive pay',
        steps: [
          'Every night the checks issued and voided since the last file are reported to each account’s bank. Use **Make the file now** for an account to send them earlier.',
          '**Download** the file (or **Send to the bank** when the profile delivers by API or SFTP), then record whether the bank **accepted** it (with its reference) or **rejected** it (its checks are reported again in the next file).',
          'Record the checks the bank flags under **Checks the bank flagged**: the system compares each with the check issued and suggests pay or return. Another person (the Treasurer) decides.',
        ],
      },
      {
        title: 'Set up a bank interface or an assignment rule',
        steps: [
          'Under **Bank interfaces**, **Propose a profile**: the bank, the positive pay layout (start from a placeholder layout: positive pay CSV or fixed width, statement CSV or MT940 style; use **Show a sample file**), the delivery, the statement layout, the check stock and alignment, and the bank account. The Treasurer approves it.',
          'A profile marked **Placeholder layout** uses FAS’s own complete layouts (described field by field in the technical documentation): replace it with a new version on the bank’s approved specification when the bank sends it. **Placeholder check stock** fills in the blank-stock check layout with its MICR line; the bank routing number (BRSTN) printed in the MICR line is the setting checks.micr-brstn.',
          'Under **Assignment rules**, **Propose a rule**: what it applies to (fund, payee group, kind of claim, amounts) and the bank account that pays. The Treasurer approves it; a new version changes or ends a rule from its date.',
          'To load a bank statement in the bank’s own format, choose the account and the file under **Turn a bank statement file into the statement upload**, then load the result under Uploads.',
        ],
      },
    ],
    tips: [
      '**Funds available** shows each account’s book balance less transfers and manual checks waiting, and every refusal for insufficient funds with who tried and when.',
      'The positive pay, statement and check stock layouts shipped are labelled placeholders, complete enough to use today; each bank’s own specification replaces them through its profile, with no change to FAS.',
      'Each check refused for insufficient funds is audited; if the server stops before the audit entry is written, it is written when the server starts again (marked as written late).',
      'In the demo only, the **Simulated bank (demo)** stands in for a bank: a profile delivering by API on the channel simulated-bank sends its files there; the simulator acknowledges them (reference SIMBANK-…), and under **Positive pay** you can present an altered, unknown or voided check to see it flagged, and download the bank’s statement to convert under **Bank interfaces**. It does not exist in production.',
    ],
  },
}
