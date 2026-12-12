# Bank files for reconciliation (TOR 18.1–18.4): placeholders and samples

PCSO and its banks have not yet given these (questions 124–127 in `docs/PCSO-questions.md`, CL-032, CL-062, CL-065).
FAS runs on the placeholders below until then. Every file here is marked **PLACEHOLDER** or **SAMPLE**. Replace each one
when the real format arrives. Nothing here is read by a migration.

| File | What it stands for | How it is used in FAS | Replace when |
|---|---|---|---|
| `pcso-download-format.PLACEHOLDER.json` | PCSO's required format for downloading bank transactions (TOR 18.3) | Proposed and approved as setting `brec.download-format` (Administration > Settings). Offered on the Settings screen as a placeholder; approved in the demo | PCSO sends its format (question 124) |
| `bank-statement.SAMPLE.csv` | A bank's daily statement file, in the FAS upload layout (TOR 18.2) | Imports > Bank statement; loaded after a checker approves | Each bank's own layout arrives: map it in its bank interface profile (Check preparation > Bank interfaces) |
| `investment-statement.SAMPLE.csv` | A bank's or custodian's report of placements held (TOR 18.2) | Imports > Investment account statement; loaded after a checker approves, then compared with the investments on file | The banks send a sample (question 126) |
| `statement-schedules.DEMO.csv` | When each bank sends each file (TOR 18.2) | Entered on Bank reconciliation > Statement schedules; proposed by the reconciler, approved by the Treasurer (the demo loads these) | The banks confirm their schedules (question 125) |
