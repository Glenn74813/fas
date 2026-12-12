# Increment 60: e-invoices as the BIR defines them, and cashier receipts as e-invoices

**Date:** 2026-12-07.

**Scope.** Under RMC 98-2026, an e-invoice must be:
- generated in a structured format;
- transmitted to the buyer electronically;
- extractable and transmittable to the BIR.

Three gaps stood between the FAS and that definition:
1. Invoices were only printed for the buyer.
2. The EIS queue held the FAS's own JSON and had no real transport.
3. Cashier receipts were outside BIR reporting.

This increment closes all three. The connection was built from the BIR's EIS e-invoice API Development Guide and JSON
file format 2.1. The technical guide is [docs/technical/bir-eis.md](../technical/bir-eis.md), which also sets out what
the developer and PCSO each file to register.

## 1. Changes

| Gap | What the system now does | Where |
|---|---|---|
| **Sent to the buyer electronically** | Every e-bill, e-invoice, e-receipt and cashier receipt gets a private online copy (`bill.e_delivery`, `EDeliveryService`). Its link is a 256-bit random token. The page opens without an account and has no scripts. It can be printed, is not indexed, and offers the data in the BIR's JSON format. The online copy is used as follows:<br>• E-invoices, e-receipts and cashier receipts are e-mailed to the buyer once they commit, if an address is on record. Failed e-mails are retried every 5 minutes, up to 5 attempts.<br>• Bills are e-mailed when the officer chooses **Send to customer**; this replaces "Mark sent", which only recorded an address.<br>• The printed invoice and receipt carry the link as a QR code.<br>• Views are counted.<br>• A cancelled or voided document's copy says so.<br>The e-mail goes through a new published port of the notifications module, `OutboundMail` (SMTP relay, or the simulator where allowed). | **Online copy** box on bills and e-documents; **E-invoice** on each cashier receipt; buyer's page `/e-invoice/{token}` |
| **The BIR's format and transmission** | `BirEis` writes each document in the BIR's JSON:<br>• CAS format: one JSON per transaction classification (VATable, zero-rated, VAT-exempt), with items and a 24-character EIS unique ID each.<br>• POS/CRM format: one JSON per document, chosen by the accreditation ID.<br>A cancellation becomes a credit memo (03) or adjust document (06) that names the invoice's EIS unique IDs. `BirEisTransport` implements the API: RSA-encrypted sign-in, 6-hour token, JWS RS256 signature of each document, AES-256-CBC encryption with the session key, the HMAC `authorization` header, submit IDs, and the result inquiry.<br>The queue gains the status **Sent, awaiting the BIR** (SENT). It keeps the BIR JSON, the EIS unique IDs and the submit ID. When the real connection is on, receipts for bills already invoiced are held as supplementary documents. Credentials come from the server configuration (`fas.billing.eis.*`), never the database. | Billing › BIR EIS queue (**EIS unique ID** column, **BIR format**) |
| **Cashier receipts BIR-ready** | Issuing a receipt calls billing's new published API `EInvoicing`: the receipt goes to the EIS queue as `CASH_RCPT` and gets its online copy. Its cancellation sends a credit memo. Orders of payment take the **payor's e-mail address**, which is copied to the receipt.<br>The new print `CASH_RECEIPT_BIR` (Invoice, cashier receipt, BIR format) has the seller's name, address and TIN, the Permit to Issue number, the payor's name, address and TIN, the natures of collection, VATable, VAT-exempt and zero-rated sales and VAT, the amount in words, the payment, the Acknowledgment Certificate footer and the QR code.<br>Which natures carry VAT is the new setting `bill.cashier-tax-codes`; the rest are VAT-exempt. Cashier windows certified separately (e.g. as CRM/POS) use `fas.billing.eis.cashier.*`. | Treasury › Cash management: **Payor e-mail address**, **Print (BIR format)**, **E-invoice**; `POST /api/v1/cash/receipts/{id}/send` |

**Also changed:**
- `bill.seller` takes the optional `businessName`, `email`, `vatRegistered` and `ptiNumber`. The Permit to Issue number is printed on every e-invoice and cashier receipt, and sent as `PtuNum`.
- `BIR_INVOICE` prints the Permit to Issue number, the online copy's address and its QR code.

**New endpoints:**
- `GET /api/v1/billing/deliveries`;
- `GET /api/v1/billing/deliveries/{docType}/{docId}`;
- `POST /api/v1/billing/deliveries/{docType}/{docId}/send`;
- `POST /api/v1/cash/receipts/{id}/send`.

The buyer's pages `GET /e-invoice/{token}` and `GET /e-invoice/{token}/data.json` are open without sign-in and are not
part of the API.

**Demo data:**
- the demo seller has a demo Permit to Issue number ("PTI-DEMO-0000, not issued by the BIR") and an e-mail address;
- the redemption of a dishonored check has a payor e-mail address, so its receipt is e-mailed (by the simulator).

The local portal's links use `http://localhost:8181`.

## 2. Migration

`V8_2__bir_einvoicing.sql`:
- `bill.eis_submission` gains `bir_json`, `eis_unique_ids` and `submit_id`, and accepts the document type `CASH_RCPT`;
- the new table `bill.e_delivery`;
- `cash.order_of_payment.payor_email` and `cash.receipt.payor_email`;
- the setting `bill.cashier-tax-codes`, and the updated description of `bill.seller`.

## 3. Register

| Rows | Change |
|---|---|
| MP-13.3-01, MP-13.3-02, MP-13.3-04 | From blocked to in progress. Payload in the BIR's JSON format 2.1, secure transport (JWS, AES-256, RSA, HMAC over TLS), acknowledgments and result codes. They stay below verified until EIS certification testing against the BIR's server. |
| MP-13.3-03, MP-13.3-05, MP-13.2-06 | Notes added: submit IDs and result inquiry; online copy and e-mail to the buyer. |
| MP-13.3-07 | Note: the PTI, EIS certification and registration paths are set out in `bir-eis.md` §4. Stays blocked on PCSO's filing. |

## 4. Open points

- **Certification testing.** Run against eis-cert.bir.gov.ph with PCSO's application credentials. The guide v2.3 and the latest JSON file format (posted 15 October 2026) are on the portal's Downloads page, behind sign-in. Compare them with `BirEis`, in particular the `CorrectionCd` values.
- **VAT on collections.** PCSO's tax adviser confirms which natures of collection are VATable (`bill.cashier-tax-codes`), and whether e-acknowledgement receipts for bills stay supplementary.
- **Mail relay.** PCSO's mail relay and `fas.public-base-url` must be set in production, or the links cannot be e-mailed.

## 5. Tests

- `BirEisTest` (unit):
  - the CAS split by classification, the credit memo and the POS format;
  - JWS, AES and HMAC;
  - a stand-in for the BIR's server that checks the HMAC of each request, decrypts the RSA sign-in and the AES submission, and verifies each JWS signature;
  - the pending result, rejections with result codes, and missing settings.
- `BillingIT.anEInvoiceIsInTheBirFormatAndReachesItsBuyerByEMailLinkAndQrCode`:
  - the BIR JSON of a mixed cash sale;
  - the e-mail to the buyer;
  - the online page and JSON without sign-in;
  - the QR code on the print;
  - sending again;
  - the void as a credit memo naming the invoice's IDs;
  - a bill sent by e-mail.
- `CashIT.aReceiptIsQueuedForTheBirAndSentToThePayor`: the payor's e-mail, the receipt in the BIR format, the BIR-format print with its QR code, sending again, and the cancellation.
- `DemoDataIT`: `CASH_RECEIPT_BIR` printed from the demo data (63 reports), and the PTI and QR code on `BIR_INVOICE`.
- The OpenAPI document and the data dictionary are regenerated.
