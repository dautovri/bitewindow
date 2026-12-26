# Scoring model

`BiteIndex(t) = 100 · σ(3 · Σ wᵢ · zᵢ(t))`, each `zᵢ ∈ [-1, 1]`, 50 = neutral.

| Term | Form (`Sources/BiteCore/Terms.swift`) | Evidence |
|---|---|---|
| Light | `0.7·twilight + 0.3·cloud`; twilight = Gaussian bump (60 min) at sunrise/sunset | Moderate–strong (Escanaba Lake creel census, PLOS ONE 2021) |
| Thermal | Asymmetric performance curve on water temperature; neutral when unknown | Strong physiology, small CPUE effect |
| Wind | `0.6·speed + 0.4·direction`; speed peaks at 18 km/h, −1 above 35 km/h | Moderate (Escanaba; pike studies) |
| Pressure | `0.5·tanh(−Δ6h/3) + 0.35·post-front penalty + 0.15·stability`; proxy for fronts | Weak; absolute pressure is not supported |
| Solunar | Gaussian kernels at lunar transits (45 min) and moonrise/set (30 min, ×0.6), phase-modulated | Contradicted for trout (Quigley et al. 2023, SN Applied Sciences); modest for muskellunge (Vinson & Angradi 2014) |
| Tide | `0.7·(2·|dh/dt| / day max − 1) + 0.3·(2·day max / spring-neap max − 1)`, saltwater only; without a station `0.5·cos(2·moon phase)` (spring tides at new and full moon), and nothing in seas with almost no tide (Black Sea, Marmara, Baltic with the Danish straits, Caspian) | Practitioner consensus |

Stratification drives depth advice only, never the timing score.

## Water temperature

The thermal term uses the angler's own reading when there is one. Otherwise the backend (`/water`) estimates it, and the app says so:

- Sea: NOAA OISST near-real-time sea-surface analysis (0.25°, daily), nearest sea cell within 0.75°.
- Lakes and rivers, and sea cells out of reach: first-order lag of the last 30 days of daily mean air temperature, `T ← T + (air − T)/8` per day, kept to 1–32 °C. No ice, no depth, no inflow: a rough figure, a few degrees off in spring and autumn.

"Any fish" has no thermal term. Every other species (157 since the worldwide fish guide, listed in `tools/fishguide/catalog.tsv`) carries a heuristic thermal curve set from published preferred and optimum-growth temperatures.

## Tide engine check

`testTideEngineTracksNOAAPredictions` compares the engine with NOAA's own hourly predictions at Boston, San Francisco and Key West (fixture from 2026-11-14): RMS error 7 cm of a 2.9 m range, 3 cm of 1.8 m, 2 cm of 0.5 m. The yearly and half-yearly constituents (SA, SSA) were added after Key West showed a 9 cm standing offset without them. Outside the US there are no station constants yet; the moon phase stands in for spring and neap tides.

## Fish for the conditions (map)

Species differ only in the thermal term, so the map ranks them by thermal fit at the measured water temperature, or at an estimate (mean air temperature of the last 72 h, 1–30 °C) labelled as such. Fresh and salt water each rank their own species, and only species found around the spot take part. `tools/ranges/range.py` builds that from open sightings since 1980 (GBIF.org, CC0 and CC BY 4.0) in half-degree cells: at sea by sea area, so the Black Sea never takes fish from the Mediterranean or the Atlantic; inland within about 130 km, farther where sightings are few. Limits set by hand (`review.tsv`, `known.tsv`) correct strays and gaps, and `places.tsv` lists places that must come out right. Inland it says which fish live in the area, not which live in that particular water.

## Heuristic, to be replaced

- All numeric weights in `Profiles.swift`. Only the ordering of factors is evidence-informed.
- Species thermal parameters (optimum, low-side width, critical maximum) for all 157 species in `tools/fishguide/catalog.tsv`.
- The air-mean water estimate and the 0.3 spring-neap share of the tide term.
- Kernel widths and the logistic gain.

## Expected catch

`E[catch] = m · b · ∫ index(t)/50 dt`, with `b = 0.5 fish/h` (heuristic) and `m` the per-spot Gamma–Poisson multiplier, prior Gamma(5, 5), updated with `(catches, b · ∫ index/50 dt)` per finished trip. The linear index-to-rate map is an assumption, not a fitted link.

Refit plan: Poisson model of catch count with log(hours) offset, random intercepts per angler and per water, trained on logged trips including zero-catch trips.

## Forecast check (trip log)

Each fish is stamped with the time it was logged. When a trip ends, the bite curve from the real forecast is filed into four bands (below 35, 35–50, 50–65, 65 and up): hours fished and fish caught in each. A trip gets no record when the forecast did not cover all of it or some fish have no time, so nothing is guessed. The log then compares fish per hour above and below index 50. It gives a verdict only after 3 hours on each side and 5 fish, and calls a difference clear at a ratio of 1.25 (heuristic). Blank hours count. This is a check on one angler's own trips, not a validation of the model.

## Opt-in shared trips

Off by default. With the switch on, each finished trip that has a forecast record is sent to the worker (`POST /trip`, stored in D1): a random id made on the phone, the geohash-5 cell, the month, water type, fish, the water temperature used and its source, whether the bank and a tide station were known, and for each hour the fish caught and the six unweighted factor scores. The band totals of the forecast check are not enough for a refit, because the index has already folded the factors together with the starting weights. No spot name, position, date, time or notes are sent, and the server stores no address. "Delete what I shared" removes every row under the phone's id and makes a new id. Fitting is done offline from an export, never in the worker.
