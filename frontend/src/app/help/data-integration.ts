import type { PageHelp } from './types'

// Data integration (TOR 9.1–9.3; increment 84): the upload details, history, required formats and other uploaded
// files on Imports, and the integration map on Integrations, added to the help those screens already had.

export const DATA_INTEGRATION_TASKS: Record<string, PageHelp['tasks']> = {
  '/imports': [
    {
      title: 'State the details of an upload',
      steps: [
        'Under **Details of this upload**, enter **Your reference** (for example the transmittal or batch number) and **Remarks** if you have them. Both are kept with the upload, shown in the history and to the approver.',
        'Choose the **Period covered** (a month): every row\'s date (for example the posting date of a journal or the remittance date) must fall in it, or the row is an error.',
        'Choose the **Fund** and **Office** the file is for: blank fund and office cells take them, and any other fund or office in the file is an error. You may then leave those columns out of the file.',
        'Upload as usual. A fund or office that is not in use is refused at once.',
      ],
    },
    {
      title: 'Find an upload in the history and export it',
      steps: [
        'On the **Upload history** tab, filter by **Type**, **Status**, **Received as** (file or API batch), **From** and **To** dates, or text in the file name, reference or remarks.',
        'Readers of every upload can turn on **Everyone\'s uploads** and filter by **Uploaded by**.',
        'Click **Excel** or **CSV** to save the uploads found, with their details, control figures, decisions and the file\'s SHA-256. The export is recorded in the audit trail.',
        'Click **Open** on an upload to see its details, its rows and errors, **Download the original file**, and, once committed, the **Records written**: each one opens its own screen.',
      ],
    },
    {
      title: 'See the required format of an upload',
      steps: [
        'Open the **Required formats** tab and choose the **Upload type**.',
        'The columns are listed with whether they are required, their data type, maximum length, the list their codes come from, and a description; then the details you can state, a sample and the codes allowed.',
        'Download the **Excel template** (with Instructions, Sample, Code lists and Format sheets), the **CSV template** or the **Sample (CSV)**.',
        'Each change to a type\'s columns becomes a new **format version**; every upload keeps the version it was checked against.',
      ],
    },
    {
      title: 'See other files uploaded to the system',
      steps: ['Open **Other uploaded files** (readers of every upload): supporting documents, procurement papers, property images and other attachments, with who uploaded them, when, their size and SHA-256. **Download** applies the access rules of the record the file belongs to.'],
    },
    {
      title: 'Load a file from the lottery systems provider (sales, remittances, agent master)',
      steps: [
        'Open the **Lottery provider files** tab. Under **File layouts**, choose the file to see its header, detail and trailer records field by field, and download a **Sample** in fixed width or CSV. The layout is a demo until PCSO approves the provider\'s own specification.',
        'Click **Choose the provider\'s file…**, pick the .txt, .dat or .csv file exactly as the provider sent it, and click **Load file**.',
        'The whole file is checked first: record lengths, the header and trailer, the record count and control total, sales and remittance dates against the business date, and for the agent master file that adds are new agencies and changes, deactivations and reactivations are agencies on file. Any problem refuses the whole file, listed by line; nothing is changed.',
        'Each provider numbers its files: a number already loaded is refused, and a gap (a file not received) is loaded with a warning.',
        'The file then becomes an ordinary upload: click **Review the upload** to see its rows, submit it, and have someone else approve it. **Original** downloads the file as received.',
      ],
    },
  ],
  '/integrations': [
    {
      title: 'Check how the modules and other systems exchange data',
      steps: [
        'Open **Integrations**; the **Integration map** tab comes first.',
        'Under **Between the modules**, each row is a flow, for example Payables to the general ledger: how the data is handed over, when it last ran, how many times and with how many errors in the last 30 days, and whether the module\'s subsidiary ledger agrees with the general ledger on the date chosen.',
        'Rows marked **Needs attention** have errors or a difference: the last error is shown under the count. Click the module to open its screen.',
        'Under **With other systems**, each system PCSO named (lottery systems, banks, the payment gateway, BIR, the HR system, the Charity Services Information System, e-mail and SMS, other PCSO systems) shows how it is connected, its activity, errors and messages waiting, and whether it is in use or runs on the demo simulator.',
      ],
    },
    {
      title: 'Pull a PCSO system feed (CSIS, HRIS, lottery sales)',
      steps: [
        'Open **Integrations** and the **PCSO system feeds** tab. Each feed shows its source (the demo simulator or PCSO\'s endpoint), what it posts to, whether it is pulled every day, the last business date received, the last run and the records waiting in the rejected queue.',
        'Click **Pull**, choose the **From** and **To** business dates (at most 31 days) and click **Pull**. One message is read per date; records already received are skipped, so pulling a date again posts nothing twice.',
        'Each run shows the records received, posted and rejected, with their amounts, and whether the message\'s own record count and control total agree with what was received.',
        'Lottery sales and prizes become a sales and a prize upload, the HRIS payroll and remittances a journal upload, and each CSIS guarantee letter a line of a disbursement voucher for its hospital. They wait for approval on **Imports** and **Payables** as usual: click the reference under **Posted as** to open it.',
      ],
    },
    {
      title: 'Work the rejected queue',
      steps: [
        'Under **Rejected queue**, each record shows why it was refused, for example an outlet or hospital the system does not have, a net amount that does not add up, or a letter above the limit.',
        'Correct the master data (add the outlet or the supplier) and click **Retry after correction**. Records that now pass are posted; the rest stay in the queue.',
        'A record that should not be posted is closed: click **Close**, give the reason and confirm. Click **Data** to see the record as it was received.',
      ],
    },
    {
      title: 'Change a feed\'s settings',
      steps: [
        'Click **Settings** (integration administrators). Turn **Pull every day** on or off, choose the **Source** (the demo simulator or PCSO\'s HTTPS endpoint and its address), the **Message format** (JSON or CSV), the time it is pulled from and how many days it catches up.',
        'Choose the **Interface account** that posts the records. Its roles decide what it may post; a missing permission is shown in red on the feed. Approvals stay with people.',
        'Give the reason and click **Save**. The change is recorded in the audit trail.',
        'Click **Message formats** to see each record\'s fields and download an example message in JSON or CSV.',
      ],
    },
  ],
}
