# TreeCuts session context (updated 2026-11-24)

File: `kotlin/src/main/kotlin/growth/TreeCuts.kt`, a tree-ring growth sketch (rings = polar radius arrays of
`samples` points). Work up to "smoother centers" is committed on `master`; `./gradlew compileKotlin` passes.
The user commits themselves; don't commit unless asked.

## Noise (`yearWidths`, `grow`)
- Climate: `map(noise(1000 + i*0.15), 0.25, 0.75, 0.5, 1.5)`; latewood darkness uses it as is, ring width
  only half of its swing (`1 + 0.5*(climate - 1)`, then the drought factor), ~±25% like the reference slices.
- Age trend (`ageTrend(i, taper)`, replaced the old `pow(t, taper)` taper; measured off a reference slice with
  rings ~85/45/32 px over years 1–6/7–12/13–20): ramp `0.4 + 0.6*min(1, i/2)` (narrow first ring), then
  `floor + (1-floor)*exp(-max(0, i-5)/4)` with `floor = taper³`. In absolute years, so old trees get a small
  wide core and many tight rings. Widths are normalised to maxR afterwards.
- Droughts: `drought = constrain((noise(2000 + i*0.6) - 0.66) / 0.08, 0, 1)`, `climate *= 1 - 0.65*drought`.
- Latewood jitter: `0.3 * (noise(3000 + i*0.7) - 0.5)`.
- Lean: `lean0 + 3 * (noise(4000 + i*0.04) - 0.5)`; `lean0 = random(TWO_PI)`.
- Still `random()`: centre offset, pith count/placement, per-year roughness (`random() * w`, user's change),
  bark stroke jitter, ray placement.
- `noiseDetail(octaves, falloff)` comes from gui sliders, applied in `regrow()`.

## Ring growth (`growRing(old, i, w, eccentricity, lean, off)`)
- New ring = smooth(old) + `w * ecc * lobes + roughness * wobble`, smoothed again, then
  `max(..., old + minGap 0.6)` so rings never cross. `off` shifts the noise per stem.
- Smoothing window is ~8px of arc: `k = constrain(8 / (2π·meanR/samples), 3, samples/8)`, so young/small
  rings get smoothed over a wide angle and old rings stay detailed (the fix for jagged young rings).
- Wobble amplitude scaled by `constrain(meanR / 80, 0.1, 1)`.

## Pinching (wedging) rings
- `growRing`: per year `stall = constrain((noise(7000 + off + i·0.5) − 0.62)/0.1)` (a handful of years); where
  `noise(7100 + 1.5·(cos, sin), i·0.5)` is above 0.53 the year's growth is scaled by `1 − stall·sector`, so the
  ring falls back on the previous one plus `minGap`.
- `pinchCuts(inner, ring, k)` (k ≥ 2) cuts a ring wherever it's within 1 px of the ring inside it, so it pinches
  out instead of being drawn over its neighbour. Seed 5 / 60 years: 4 rings pinched over 15–49% of the circumference
  before narrowing the sectors. Ring shapes change the ray count, so seeds shift again.

## Bark edge
- `growBark`: outer line now has flaky plates, `plates = max(8, circumference / max(6·thickness, 12))`, scallop
  `1 − 0.6·(2·frac(u) − 1)²` with `u = a·plates/2π + 0.8·noise` (cusps where plates meet); subtle at the
  default 1% bark thickness.
- `bareBark(center, inner, outer, SplittableRandom(seed + 41))`: half the trees lose bark over 1–3 arcs of
  `0.12 + 0.5·rand²` rad (kept 0.2 apart); both bark lines are cut there and each arc end gets a short jagged
  edge from the outer line down to the inner one (added to `Tree.outerBark`).

## Medullary rays (ring discontinuities, not drawn lines)
- `Ray(angle, start, end, id)`; `growRays(rings, raySpacing, idBase)` keeps ~one ray per `raySpacing` px of
  circumference; 50% run to the last ring. idBase 6000 for shared rings, 20000 + 5000·p for stems.
- `rayStrength(ray, k)` = `constrain((noise(id, k*0.4) - 0.45) / 0.2, 0, 1)` within [start, end], so rays
  show up intermittently.
- `cutRings(center, rings, outside, rays, firstYear, latewood, extraCuts)` → `List<RingLines>`:
  - bulge outward near the ray: `amp = 3*st * constrain(meanR/80, 0.1, 1)` px, reach `(3 + 8*st)` px, falloff
    `(1-|da|/reach)^2`, per-side skew `2*noise(id+50, k*0.7) - 1`; clamped to `0.45 * gap to next ring`
    (`outside` for the last ring: inner bark, or last stem ring + half a width).
  - cut: half-width `(0.6 + 1.2*st)` px; the faint lines share the cuts.
- Faint lines in each year (`RingLines.early`, the "earlywood" export layer) shade the latewood:
  `latewoodFractions` puts n = round(band·width/1.8) (0..5) lines at `1 - band·(m/n)^1.3` between the
  previous and this (bent) ring, `band = 0.25 + 0.2·latewood`, so they bunch towards the ring line.
- `ringPolylines(center, r, cuts)`: open x,y polylines with interpolated endpoints at cut edges; merges
  overlapping/wrapping cuts.

## Multiple piths (1-3, random per seed; always 1 if years < 4)
- Stems start around the centre at a head-start distance (cumulative width of a random 15-35% of the years);
  all widths scaled by R/(R+headStart) to keep the trunk inside maxR. Each stem grows its own rings (leaning
  away from the centre) until `grownTogether` reports all stems connected.
- `envelope()`: stems' outline as a polar ring around the centre (farthest exit per direction; directions
  that miss every stem are interpolated, leaving a straight-edged gap that shows as a white sliver in some
  3-pith seeds). It is ring 0 (not drawn) of the shared rings for the remaining years.
- `overlapCuts`: a stem's ring is cut where it runs into another stem's same-year ring.
- `Tree(rings: List<RingLines(latewood, lines, early, ticks)>, innerBark, outerBark, cracks, checks, knots, heartwood)`; the bark strokes (radial hatching in the bark) were removed.
- The pith-count `random()` call changed the random sequence: seeds from before it give different trees.

## Drying cracks (`growCracks`, last in the random sequence)
- 0–3 per tree (35% none, 40% one, 20% two, 5% three), kept ≥0.6 rad apart. Each is a wedge around the
  trunk centre from `r0 = trunkR * random(0.05, 0.35)` out through the bark; half-width at the bark
  `random(3, 9) * maxR/400` px with `pow(t, 1.5)` taper; centre line wanders by noise (`crackSide`,
  `wander = 20 * maxR/400` px plus a fine zigzag).
- `clipToCracks` removes the inside parts of every ring, earlywood, bark line and bark stroke, bisecting
  crossings so pieces end exactly on the edges (closed rings cut once stay one piece). `crackOutline` draws
  the two edges as one V-shaped open polyline. `Tree` now holds bark/cracks as polyline lists (no
  `center`; `drawRing` was removed).

## Hairline checks and torn edges
- `growChecks(center, piths, trunkR, outerBark, maxR)`, called last (after the ticks) so the rest of the random
  sequence is unchanged: per pith with p=0.7 a star of 3–6 hairlines from r=1.5 out to `trunkR·(0.03..0.12)`;
  2–9 checks in from the outer bark, length `trunkR·(0.05 + 0.22·random²)`. Single polylines with a noise wander
  (6 px·scale, faded in near the pith), clipped to the big cracks. `Tree.checks`, drawn at weight 0.6, exported
  in the "5 cracks" layer.
- Big cracks have torn edges: `edgeHalfWidth(c, r, sign)` gives each side its own jitter (±35% plus a
  ±0.6 px splinter noise); used by both `inCrack` and `crackOutline` (now stepped every 0.75 px).

## Knots
- `growKnots` (own `SplittableRandom(seed + 17)`, so the main random sequence is untouched; `java.util.Random`
  gave near-identical first values for nearby seeds): 60% of trees get a whorl of 2–5 (25% each missing) at
  `rc0 = max(trunkR·(0.15..0.4), envelope max + trunkR·(0.1..0.2))` ±7%, ovals `a = trunkR·(0.018..0.04)` along the
  radius, `b = a·(0.55..0.85)` across. Dropped if inside the stems' envelope or past 0.85 of the last ring in its
  direction, or if its bend overlaps another knot's.
- `bendRoundKnots` runs on every ring/earlywood line before crack clipping: subdivides near knots to 0.75 px,
  then remaps the radius within `2.5a` (tapering over `b + 1.5a` across) into the band between the knot edge and
  the reach, monotonic on each side so rings don't cross; the ring through the knot splits round both sides and
  `clipOut` removes what's inside. Ticks with an end inside a knot are dropped (`dropTicksInKnots`).
- `knotLines`: outline + 2–3 inner rings (shifted a bit towards the pith), `Tree.knots`, drawn at 0.8, exported
  as layer "6 knots". `clipToCracks` is now `clipOut(p, inside)` with a crack predicate.

## Heartwood edge
- `growHeartwood(center, rings, trunkR, SplittableRandom(seed + 29))`: 70% of trees; ring k nearest
  `max(trunkR·(0.22..0.4), stems' envelope max)` (skipped if k < 2 or within 2 of the last), then a closed line
  at fractional ring index `k + 2.5·(noise on 1.2·(cos, sin) − 0.5) + 0.6·(noise on 6·(cos, sin) − 0.5)`, so it
  drifts across a ring or so. Bent round knots, clipped to cracks. `Tree.heartwood`, drawn at 0.6 / alpha 120,
  layer "7 heartwood".

## Ring ticks
- `ticks(paths, spacing, length, cracks, center, trunkR)`: short segments from each (clipped) ring line inwards
  (normal (-dy, dx), since ring polylines run by increasing angle), every `tickSpacing` px of arc (±40% jitter),
  dropped if the inner end is in a crack or the tick is under 0.3 px. Stored per ring as `RingLines.ticks`
  (x0,y0,x1,y1…), drawn with `beginShape(LINES)` at weight 0.5. Computed after the cracks.
- Length = `tickLength * stain(x, y, center, trunkR)` (0..2), modelled on blue stain / resin flecks: radial
  streaks (3D noise on `trunkR/10 * (cos a, sin a)`, `r/100`, threshold 0.45..0.65) times wedge-shaped sectors
  (same on `1.3 * (cos a, sin a)`, `r/250`, 0.42..0.58), times 2; elsewhere a sprinkle `0.5 * noise(xy * 0.05)`.
- Sliders: tick spacing 1–50 (6), tick length 0–10 (2.5; 0 = off). ~11k ticks on a 60-year tree at defaults.

## Layered SVG export
- `exportLayeredSvg(tree)`, key `L` or the gui `export layers` button. Writes by hand (not the Processing
  recorder) to `~/Genart/sketchout/treecuts/treecuts_<date>_<frame>_layers.svg`: top-level
  `<g inkscape:groupmode="layer">` groups (Inkscape and vpype layers) "1 earlywood", "2 latewood" (the ring
  lines), "3 ticks", "4 bark" (inner + outer lines), "5 cracks"; polylines as `<path d="M… L…">`, ticks as one multi-subpath path per
  ring; canvas px coordinates, 2 decimals. (An earlier version with hatched latewood bands was reverted.)

## GUI (LazyGui)
- `LazyGuiControlDelegate` properties; the delegate gained optional `min`/`max` for `slider`/`sliderInt`.
- Sliders: zoom (trunk diameter as a fraction of the canvas's shorter side; sets `maxR`), years, bark thickness, eccentricity, taper, ray spacing, noise octaves (1–8), noise falloff
  (0–1), ring samples (10–800). The user has edited some ranges/defaults; check the file.
- The rays/earlywood toggles were removed; both are always drawn.
- Taper slider step is 0.01 via the new `gui.sliderPrecision(path, step)` in `gui/LazyGuiExtension.kt`
  (reflection on `SliderNode.precisionRange` / `setPrecisionIndexAndValue`; only steps 0.0001…100). The
  control must be read once first so its node exists.
- The sketch loops (the gui needs it). `draw()` builds a `Params` data class each frame and regrows only when
  it differs from `grownWith`; `reset()` (x key) sets `grownWith = null`. `samples` is a plain var set in
  `regrow()` from `params.samples`; `drawRing` uses `r.size`.

## Keys (besides ProcessingAppK's x/p/space/R/S/V/c)
`1/2` eccentricity, `3/4` years, `5/6` taper (±0.05), `7/8` bark, `9/0` ray spacing. They set the gui values.

## Checking output without opening a window
A throwaway Java harness (scratchpad, not the repo) reflectively called `grow(Params)` on a `TreeCuts` with
width/height = 1000, wrote SVGs, and rendered them with `rsvg-convert`. The classpath came from a gradle init
script printing `sourceSets.main.runtimeClasspath.asPath`.

## Conventions
- Output must stay SVG-path friendly (plotter).
- draw() reads only the immutable `Tree` snapshot.
- Commit messages prefixed `[growth] ...`.

## Improvements from the reference photos (`~/Downloads/woodcut images`, 64 pine slices), doing 1–4 one at a time
1. Age trend in ring widths: done (above).
2. Latewood gradient: done (`latewoodFractions`).
3. Ticks as sectoral stain streaks: done (`stain`), noise-based rather than tied to the ray positions.
4. Small checks: done (pith stars, bark checks, torn edges). Surface hairlines all over were left out.
5. Knots: done. 6. Heartwood edge: done. 7. Pinching rings: done. 8. Broken bark edge: done.

## Possible next steps
- Tune ray threshold/range (0.45/0.2), bulge amp/reach/gap, drought threshold, climate range.
- Better handling of the gap between 3 stems (currently a straight bridge).
- Optional pith-count control (random / 1 / 2 / 3).
