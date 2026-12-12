# Bid: Section VII Statement of Compliance

[Section VII - Statement of Compliance (FAS).pdf](<Section VII - Statement of Compliance (FAS).pdf>) is the bid copy of
TOR1's Technical Specifications. It goes in the first (technical) envelope under ITB 12.1(vii).

| Part | What it is |
|---|---|
| Form (76 pages) | The bidding documents' own Section VII pages (TOR1.pdf pp. 75–150), unchanged, with every one of the 490 “( ) Comply” boxes ticked and the reference documents written on each “Reference Document” line |
| Annex A | 128 screenshots of the running system. On each, the part that answers an item is highlighted and tagged with the item number, and the items and highlighted terms are listed below it |
| Annex B | 97 diagrams in standard UML and entity-relationship notation (TOR 27.7.2, 27.7.14): architecture, deployment, data flow, use case, class, sequence, activity, state, component, ER |
| Annex C | Certificate of Compliance under Oath for the 41 commercial, service, warranty, licensing and hardware items a screenshot or diagram cannot show |

Manuals are not attached: ITB 12.1 does not ask for them with the bid; TOR 27.7.3 and Section XII make them
deliverables of the contract.

## Highlighting (pre-bid conference)

PCSO's pre-bid conference (minutes, slides 13, 14 and 27) requires the bidder to "highlight or mark the specific
parameter in the reference document corresponding to the compliance in the technical specification". A missing highlight
is listed as a common cause of rejection. `tools/mark.py` does this for Annex A:
- each item citing a screenshot is matched to the on-screen labels sharing its most specific words (tab, heading,
  column, button, field label);
- when none matches, the screen's selected tab or heading is marked;
- the highlight is tagged with the item numbers, placed on empty background with a leader line.

The words and their positions are recorded at capture time (`tools/collect.mjs`). Screens that show nothing until a
period or account is chosen are filled in first: the current month, account 10102020, and optional filters left blank.

## Before submission

1. Fill in, sign and have Annex C notarized.
2. The Authorized Representative initials every page (TOR1 p. 76).
3. Put labelled tabs on the printed copy, one per annex (Annex A, B, C), and arrange the documents in the order of the
   checklist (pre-bid conference, slides 14 and 17). The PDF has bookmarks for the annexes.
4. The form pages carry their original page numbers (75–150), as issued in the bidding documents.

## Regenerate (after a change to the system)

The local portal must run on :8181 with its demo data. From the repository root:

```bash
source .tools/env.sh && export PLAYWRIGHT_BROWSERS_PATH="$PWD/.tools/ms-playwright"
node docs/bid/tools/capture.mjs && node docs/bid/tools/extras.mjs          # screenshots (read-only)
MERMAID_JS=<path to mermaid.min.js> node docs/bid/tools/diagrams.mjs        # diagrams (needs the mermaid npm package)
pdftoppm -f 75 -l 150 -r 150 -jpeg -jpegopt quality=80 docs/TOR1.pdf docs/bid/build/pages/p
python3 docs/bid/tools/form.py
node docs/bid/tools/pdf.mjs docs/bid/build/form.html "docs/bid/Section VII - Statement of Compliance (FAS).pdf"
```

The box positions on the scanned pages come from `tools/detect.py` (run on a 150-dpi grayscale render of the same
pages) and are aligned to the 490 clauses in TOR order in `build/boxes.json`. The clause-to-screenshot rules are the
`R` list in `tools/build.py`; the clause-to-diagram and certificate rules are in `tools/form.py`.
