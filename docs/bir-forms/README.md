# BIR forms used by the FAS printouts

The BIR's own forms that the FAS prints certificates on, in the current edition (January 2018 ENCS, circularized by
RMC 74-2019). Page 1 is the form; page 2 is the BIR's guidelines.

| File | Form | Downloaded from the BIR (2026-11-10) |
|---|---|---|
| `BIR-2307-Jan2018-ENCS.pdf` | BIR Form No. 2307, Certificate of Creditable Tax Withheld at Source, January 2018 (ENCS) | https://bir-cdn.bir.gov.ph/local/pdf/2307%20Jan%202018%20ENCS%20v3.pdf |
| `BIR-2306-Jan2018-ENCS.pdf` | BIR Form No. 2306, Certificate of Final Tax Withheld at Source, January 2018 (ENCS) | https://bir-cdn.bir.gov.ph/local/pdf/2306%20Jan%202018%20ENCS%20v4.pdf |

`docs/phase0/tools/bir_forms.py` renders page 1 at 200 dpi and writes the templates `BIR_2307.html` and `BIR_2306.html`
in `docs/samples/coa-templates`. The rendered form is the page, and the certificate's data is printed over its boxes,
one digit per box for dates, TINs and ZIP codes. If the BIR issues a new edition, replace the PDF and measure the boxes
again in the script.

PCSO's scans of the older September 2005 edition (`docs/2307.jpg`, `docs/2306.png`) are kept for reference.
