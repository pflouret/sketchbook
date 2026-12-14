# Woodcuts session context (2026-11-30)

File: `kotlin/src/main/kotlin/growth/Woodcuts.kt`, written from scratch (not based on TreeCuts.kt) after the book
`~/Downloads/Woodcut Bryan Nash Gill.pdf` (Trees chapter and the full-page close-ups; lumber/offcuts ignored).
Uncommitted; compiled and rendered offscreen only.

Page numbers: the user's tree pages match PDF page numbers (32/33 Hemlock, 25 Ash, 57 Compression Wood,
64/65 lobed green + grey slice). Their close-up numbers 122–128 are 3 lower than the PDF's (122 = PDF 125, wavy
concentric; 123 = 126 crack channel; 124 = 127 oak; 125–127 = 128–130 ash bricks/pith/bark; 128 = 131 bark).
Their 8–10 = PDF 8–10 (concentric close-ups).

## Structure
- The tree is grown once and shared (gui folder "tree"); a `mode` slider (1–3, key `m`) picks how the dark
  bands are filled, each mode with its own folder and data class (`Concentric`, `Radial`, `Shapes`).
  `Params(tree: TreeParams, style)`; all folders' sliders are read every frame so the gui shows them all.
- `Band(inner, outer, k, bark)`: ring k-1 → ring k, or the bark band (white gap line → blobby outer edge).
  `darkStart(b, t, share)`: where the dark part starts (share of the ring, varying by noise; bark: at inner).
- `Print(wood, bark, weight, filled)`: marks are lists of polylines (open line, or closed outline + holes).
  Filled prints draw with fill (contours for holes) and export with `fill-rule: evenodd`.

## Tree (`growRings`)
Additive growth per angular sample: `width_i · max(0.12, g)`, g = eccentric lean × lobes × wobble × folds.
- Lobes: noise on a circle, slowly varying by year, smoothed round the ring (`circularBlur` twice, n/40) —
  unsmoothed, the finer octaves drift slowly and pile up into a jagged star round the pith.
- Wobble: fresh each year, capped at ~3% of the radius (`min(1, 0.2·prev/width)`).
- Folds: inward V kinks along radial seams starting at 15–70% of the years (outward ones grew into spikes).
  `growRings(tree, foldFlow)`: foldFlow comes from the shapes mode (0 in the line modes, which keep the sharp
  V's of the close-ups). It blends the V into a raised cosine up to 3× as wide and smooths every new ring
  (`circularBlur` twice, k = foldFlow·n·0.006, ~2°), clamped to stay 0.12·width outside the previous ring; a
  rounded dip alone still deepens into a crease, since its depth grows each year at a fixed angular width.
  The smoothing also calms the yearly wobble and the outline. Default 0.8.
- Several piths (`piths` 1–3, `pithMerge` = share of the years before the merge; `growTree`): each pith grows its
  own `Stem` (rings as radii round its own centre, vigor 0.65–1, piths placed so the stems just touch at the
  merge) against a weighted Voronoi wall, minus a 0.4 seam: growth near the wall is soft-capped
  (`room·(1−e^(−inc/room))`), so rings crowd up flat without touching. The trunk's rings then start from the
  stems' `outline` (max radius per angle round the trunk centre) and grow with `fill`: pulled towards a wide blur
  (fills the notches) and smoothed (rounds the steps where the outline jumps stem to stem, which otherwise ran
  out as a crease), both decaying over ~20% of the remaining years. Bands carry their centre and a noise
  `salt`; rays turn by salt per stem; cuts are binned per origin (trunk centre + each pith with a star) and
  `hit` converts to that origin's polar coords. One pith keeps the old random order, so old seeds still match.
- Widths: age taper × climate noise × narrow first rings. Slice scaled to `zoom`, bounding box centred.
- Cuts (`growCuts`, binned by angle): bark checks (WEDGE), CHANNEL, pith STAR, oak LENS flecks (radial mode only).

## Modes
1. concentric (`concentric`): lines along the ring from the crisp outer edge inwards, spacing
   `lineSpacing·(1 + 1.6·heavyInk·(1 − heavy))` with `heavy` a slow 2D noise (blotches where lines close up),
   kept while outside the dark start; ray hairlines (`rayMask`), flecks and cuts break them. Full-circle runs are
   closed loops. Defaults: lineWeight 1, lineSpacing 1.1, groove 0.2, heavyInk 0.35, rayLines 0.3, flecking 0.25.
   Hemlock look: years ~110, lobes ~0.3, folds ~0.5.
2. radial (`radial`): short strokes across the band a pen width apart, joined into zigzags (`strokesAround`),
   comb fray on the inner end, ray gaps make bricks, specks/cuts cut strokes. Defaults: tickWeight 1.2,
   earlywood 0.35, fray 0.5, raySpacing 12, flecks 0, speckle 0.3. Ash: years ~70; compression wood: ecc ~0.85.
3. shapes (`shapes`): each band's dark part as closed polygons (outer edge crisp with slight wobble, inner edge
   blobby), split where thinner than `minBand`, at ray breaks and cuts (tested at mid-band); a whole ring is an
   outline + hole. Defaults: whiteShare 0.45, edgeWobble 0.4, minBand 1.2, breaks 0.25, outlineWeight 0.
   Pages 64/65 look: years ~45–50, lobes 0.3–0.45. Plotter: closed outlines (would need hatching to fill).

## Checking without a window
Scratchpad harness `tc/Wood3.java`: `Wood3 out.svg seed mode [param=value ...] [ink=i]` (tree and mode params by
name), reflectively builds the param classes, sets `seed`/`n`, calls `grow`; `rsvg-convert` to PNG.
Mode 1 reads grey at overview size (antialiased 1 px lines) but matches the hemlock close-ups zoomed in.

## Ideas not done
- Mode 3 hatch fill for the plotter; mode 1 heavier blotches; knots, split slices, rot holes; included bark
  (dark line) along the seams between piths.
