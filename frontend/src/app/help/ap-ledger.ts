import type { PageHelp } from './types'

// TOR 14.1–14.3 (increment 90): A/P entries to the general ledger, the daily posting proof, the summary of GL postings and
// supplier confirmation letters.
export const AP_LEDGER_HELP: Record<string, PageHelp> = {
  '/ap-ledger': {
    purpose:
      'Shows what the payables documents posted to the general ledger: the AP ledger day by day, the daily proof that every voucher, matched invoice, expense schedule, check and cash payment finalised that day has its posted journal and that the AP ledger agrees with the general ledger, and the summary of GL postings by account, day and source document.',
    who: 'AP clerks and accountants read the ledger and the summary. Accountants and the Chief Accountant review each day’s proof; the person who ran a proof cannot review it.',
    tasks: [
      {
        title: 'Read the AP ledger by day',
        steps: [
          'Open the **AP ledger by day** tab and set the **From** and **To** dates, a **Fund** if needed, and **Report by** to cover the offices under one unit.',
          'The day totals show the debits and credits to the payables accounts, the AP ledger (lines naming a supplier) and the general ledger. A difference means a line names no supplier; such lines are highlighted in the list below.',
          'Below them, **Payables records against the control accounts** compares, for each payables account at the end of the last day, the vouchers not yet paid and the matched invoices not yet vouchered (read from the posted journals by their posting dates) with the account’s general ledger balance. A difference is an entry the payables records do not explain, such as a manual journal to the account.',
          'Click a journal number to open the journal, or a source document to open the voucher, invoice or check. Use **Export CSV** to save the lines.',
        ],
      },
      {
        title: 'Review the daily posting proof',
        steps: [
          'The nightly job proves each day after it ends. To prove a day now, open **Daily posting proof**, pick the **Day to run** and click **Run now**.',
          'Click a day to see its figures and anything found: a document without a posted journal, a journal whose amount differs from its document (voucher, matched invoice, check, cash payment or expense schedule), a posting that names no supplier, or a payables account whose balance differs from its open vouchers and invoices. Click a document to open it.',
          'A journal posted later but dated on or before a proved day makes the nightly job prove that day again; when the figures change, the review is cleared and the day is reviewed again.',
          'Check the figures and click **Mark reviewed**. When the day does not agree, write what was found and what is being done. Someone other than the person who ran the proof must review it; the bell reminds reviewers of days not yet reviewed and of days that do not agree.',
        ],
      },
      {
        title: 'Print the summary of GL postings',
        steps: [
          'Open **Summary of GL postings** and set the period, **Fund**, **Source** (payables documents, or every module for those who may read all journals) and **Report by**.',
          'Totals are listed by account, by day and by source document, with each journal below; click a journal number to open it.',
          'Click **Print** to print it through its approved template, or **Export CSV** to save it.',
        ],
      },
    ],
    tips: ['A day that agrees but is not reviewed stays on the bell for the number of days set in **ap.daily-posting-review-days** (Settings).'],
  },
  '/supplier-confirmations': {
    purpose:
      'Prepares numbered letters asking suppliers to confirm the balance PCSO owes them per its books, with the open items that make it up, sends them by e-mail with a private link where the supplier replies, records replies received any other way, follows up differences and keeps the register of letters.',
    who: 'AP clerks and accountants with the confirmation permission prepare and follow up the letters; auditors and other AP users read the register. Claimants with confidential records show only as a confidential payee to those who may not see them.',
    tasks: [
      {
        title: 'Prepare a batch of letters',
        steps: [
          'Click **Prepare letters** and set the **Balance as of** date.',
          'Choose **Every supplier with a balance of at least** an amount (the list shows each balance per books, the open items and the difference), or **Chosen suppliers**.',
          'Leave **E-mail each letter’s private link** ticked to send them now, or untick it to print them. Click **Prepare**. Each letter gets the next number; a supplier already confirmed for the same date is skipped and named.',
        ],
      },
      {
        title: 'Send, print and record replies',
        steps: [
          'Click a letter in the register. **E-mail the link** sends it (to another address if typed), **Print letter** prints it with its link and QR code, and **Mark sent (printed)** records a letter sent by mail.',
          'A supplier who opens the link sees the balance and open items and answers **agree** or gives its own balance with an explanation; the reply is recorded at once.',
          'For a reply received by e-mail, mail, phone or in person, fill **Record a reply**: agrees or gives another balance, how and when it was received, who replied and the supplier’s reference.',
        ],
      },
      {
        title: 'Follow up differences and unanswered letters',
        steps: [
          'Letters whose supplier gives another balance show **Disputed, to follow up**; the bell lists them. Investigate, write how it was resolved and click **Mark resolved**.',
          'Letters without a reply after the days set in **ap.confirmation-second-request-days** show **Second request due**. A morning job e-mails them again; **Send second requests** does it now. For a supplier without an e-mail address, print the letter (it prints as a SECOND REQUEST), send it, and click **Second request printed and sent**.',
          'A reply stops any e-mail still waiting to go out. Only staff who send letters see and print the private link; the supplier’s online reply is recorded with the address and browser it came from.',
          'To withdraw a letter, write the reason and click **Withdraw**; a letter not yet sent gives back its number.',
          'Filter the register by status and dates, and use **Export CSV** to save it for the auditors.',
        ],
      },
    ],
    tips: ['Letters work without any set-up: until PCSO approves its own letter under **Document templates** they print in a placeholder format (marked so on the page), and the first batch creates the letter number series with the placeholder format CL-year-number, which an administrator may change under **Settings**.'],
  },
}
