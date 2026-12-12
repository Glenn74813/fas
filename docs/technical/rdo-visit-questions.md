# Questions for the BIR (RDO or LTS): registering the FAS's e-invoicing and cashiering

For the supplier's visit. Write down each answer, the officer's name and the date, and ask for written confirmation of
the answers to sections B and C. Background: [bir-eis.md](bir-eis.md) section 4, [bir-annex-b.md](bir-annex-b.md).

## A. Which office, and who files

1. Which office has jurisdiction over PCSO's system registration and its Permit to Issue (PTI) electronic invoices:
   this RDO, or the Large Taxpayers Service (LTS)?
2. Is PCSO, as the taxpayer, the one that files the system registration through ORUS, with the supplier signing the
   joint sworn statement (Annex A-2)?
3. Can the supplier follow up the application for PCSO? What authorization is needed: a letter or an SPA from PCSO?

## B. Supplier accreditation under RMC 110-2026

4. The FAS is licensed software installed on PCSO's own servers and operated by PCSO only. Please confirm it falls
   under section I "Non-coverage", so the supplier needs no Electronic Invoicing Solutions Accreditation.
5. If the FAS runs in a cloud or government data-centre account contracted in PCSO's own name, with the supplier only
   as administrator under a support contract, is that still "the taxpayer's own infrastructure"?
6. If the supplier hosts the FAS on its own servers for PCSO only, is it treated as an ESP service? If so, can an
   exemption be requested in writing (section I)? What form, what documents, and how long does it take?
7. Does any of these make the supplier an ESP: remote support and maintenance; running the EIS test transmissions on
   PCSO's behalf; managing the EIS connection for PCSO (section III)?
8. Can we get the BIR's signed copy of RMC 110-2026 and its Annex A checklist?

## C. Cashiering

9. Can PCSO's cashier windows be registered as a module of the FAS (one system registration), instead of as POS or
   cash register terminals? With one system for billing and cashiering, is one PTI enough for the head office and all
   branches (RMC 98-2026, item 13)?
10. RMO 24-2023's table requires supplier accreditation for "POS as component of CAS", but not for an
    "e-invoicing/e-receipting system as component of CAS". The FAS cashier issues receipts for orders of payment, with
    no sales machine or merchandise. Is it an e-receipting component (no accreditation), or a POS (accreditation
    through eAccReg, with machine numbers and a permit for each terminal)?
11. ORUS showed that suppliers should register before deploying. Which rule is that, and does it apply to licensed
    software that PCSO runs on its own servers?
12. Are PCSO's cashier receipts invoices (RR 7-2024), or supplementary documents? Which collections need an invoice
    (sales of goods and services), and which only an acknowledgment receipt (deposits, refunds, collections that are
    not sales)?

## D. Order of filing and requirements

13. In what order are the filings made: system registration (Acknowledgment Certificate), then PTI, then EIS
    certification? Can any run at the same time?
14. Is RMC 5-2021 still the current checklist for registering a computerized accounting system? Which versions of the
    sworn statement and the Annex B form are current?
15. Does the BIR need a system demonstration or evaluation before issuing the Acknowledgment Certificate?
16. PCSO is under the LTS, so the 31 December 2026 deadline applies (RMC 98-2026, items III.2 and IV.1). A PTI takes up
    to 20 working days and needs a registered system first. If PCSO files now, what applies from 1 January until the
    PTI is issued: manual invoices under an Authority to Print, or another transition?
17. The PTI names the approved software, and a change in its "core software/system details" needs a new or amended
    PTI (RMC 98-2026, item 12). Does a new FAS version need an amended PTI, a new registration, or only a notice? What
    counts as core?

## E. EIS certification and technical points

18. Which EIS certification type applies: 20 (CAS) only, or also 31/32 for the cashier windows?
19. Who creates the account on the EIS certification portal, PCSO or the supplier? Can the supplier be PCSO's
    technical contact for testing?
20. Which JSON format version should be used (API guide v2.3)? What `CorrectionCd` should a cancellation use?
21. Is a posting date different from the entry date acceptable, within an open period (Annex B 10.b)?
22. Is a separate invoice series for each fund acceptable, with a letter prefix (e.g. `EI-OPERATING-2026-000001`)?
23. During downtime, manual invoices "duly authorized by the Bureau" are issued and later replaced by e-invoices bearing
    their numbers (RMC 98-2026, item 11). Do they need their own Authority to Print? Where must the manual invoice's
    number appear on the replacement e-invoice?
24. Sales reporting to the BIR is required only once the BIR issues its rules and a Permit to Transmit (item 15). Until
    then, is the EIS certification (within six months of the PTI) all that is needed for the connection?

## Bring

- A letter of introduction or authorization from PCSO (if available).
- The supplier's DTI or SEC registration and BIR Form 2303.
- Sample printouts: invoice, e-receipt, cashier receipt, credit note, the books of accounts, Forms 2306 and 2307, the
  audit trail.
- Annex B: [bir-annex-b.md](bir-annex-b.md), printed.
- A one-page system description: what the FAS is, where it runs, and who operates it.
