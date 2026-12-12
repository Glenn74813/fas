# Revenue allocation (TOR 19): FAS's own placeholder formats

FAS designed these formats itself, so nothing in TOR 19 waits for PCSO. Each is offered on Administration › Settings as a
placeholder. A configuration maker proposes it, as it is or changed, and another person approves it. It is in force only
from its approved effectivity date. Values that come from a law cite it; the rest are marked PLACEHOLDER.

| File | Setting | What it does |
|---|---|---|
| `allocation-rules.PLACEHOLDER.json` | `rev.allocation-rules` | Ratios per game. The game `*` covers every game that has no entry of its own, so a new game is allocated at once (TOR 19.4, 19.8). The values follow RA 1169 Sec. 6 as amended by BP 42 (55% prize, 30% charity, 15% operating). The 3% printing cost within operating is a placeholder. |
| `fund-distribution.PLACEHOLDER.json` | `rev.fund-distribution` | How each fund is distributed further (TOR 19.9). The rates of a fund add up to 1. The charity and operating splits are illustrative. |
| `forfeiture-treatment.PLACEHOLDER.json` | `rev.forfeiture-treatment` | Where forfeited prizes go (TOR 19.11): from the prize fund to the charity fund (RA 1169 Sec. 6). Booked with the posting rules PRIZE_FORFEITURE PRIZE, DUE_TO, DUE_FROM and FORFEITED. |
| (value `365`) | `rev.prize-claim-days` | Claim period: one year from the draw (RA 1169 Sec. 6). |
