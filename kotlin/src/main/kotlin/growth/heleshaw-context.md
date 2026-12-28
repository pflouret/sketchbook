# HeleShaw context (2026-12-28)

Files: `HeleShaw.kt` (the sketch) and `HeleShawCell.kt` (the physics, no Processing in it). Viscous fingering: air
pushed into the middle of a drop of honey between two glass plates. The aim is the character of two photos and a clip
of that experiment (white fingers in a red drop), as line work for the plotter; not a trace of them.

## What the references show
- About 10-15 fingers leave the middle, some split once or twice at the tip, short ones stall in the shade of long ones.
- The honey left between them stands as thin, nearly straight fjords with a round blob at the inner end.
- The drop is finite: it swells as air comes in, and its rim bulges where a finger gets near and speeds up.
- The clip ends with the air covering about a third of the drop.

## The physics
- Darcy flow, u = -∇p, incompressible, so ∇²p = 0 in the honey. On both edges p = air pressure + tension * curvature.
  Air comes in at a steady rate; the drop's outer edge is free and moves too.
- Boundary integral: p harmonic means only the outlines need solving. Unknowns are q = ∂p/∂n at each node and the
  pressure of the air; edges move at -q. Linear elements, integrated exactly, so thin fjords don't need extra nodes.
- Surface tension is stiff, so the pressure uses the curvature at the end of the step, linearised in q, in the same
  dense linear system. That allows steps of px instead of fractions of one.
- Nodes are 1.5-8 px apart on the air (closer while the bubble is small), by curvature. About 1000 by the end.
- Where the sides of a fjord meet, the droplet cut off is dropped (`pinchOff`).
- Splitting needs a disturbance: an uneven gap between the plates (`unevenness`, `grain`), as smooth random noise fixed in
  place, which speeds up or slows down the air edge locally.
- `fingers` sets the surface tension, through the fastest growing wave round a bubble: 3n² - 1 = r / (2π tension), at the
  radius `FIRST_SPLIT`.
- Honey is conserved to about 2% over a whole growth at the default step.

## The sketch
- "cell" sliders restart the growth from the same seed; "view" sliders only change what's drawn.
- A worker thread takes one step at a time; `draw()` collects it. All moments are kept, so `age` scrubs back through the
  growth and any moment can be exported.
- It stops when the honey is thinner than `rim` somewhere, and only then.
- The growth always runs on a drop 290 px in radius. `dropSize` only scales the drawing, so that the drop fills that share
  of the sheet at every age, though it swells by a quarter or more. It used to set the drop's size at the start, and the
  growth had to stop at the edge of the sheet: early for anything above 0.7.
- `stages`: earlier outlines nested in the last, evenly spaced by size. Fjord walls stop moving early, so whole outlines
  would pile up there; each is drawn only where it's `stageGap` px clear of the later ones.
- Keys: `x` new seed, `p` pause, `R` or `L` SVG in mm with a layer for the drop, the air and each stage.
- Letter landscape, 279 x 216 mm, just inside the AxiDraw V3's travel. The pen defaults to 0.3 mm.

## Papers
- Fast and Shelley 2004 (moving overset grids): the model with surface tension and a set inflow. It points to boundary
  integrals for a Newtonian fluid, as here. Its own subject, shear thinning, gives fewer tip splits and more side branches.
- Bensimon et al. 1986 (Viscous flows in two dimensions): the stability analysis, and why noise decides the splitting. It
  blames the film left on the glass for the mismatch with experiments; there's no film here.
- Bazant and Crowdy 2005, and Oust's 2009 thesis: conformal maps. Not used: surface tension and the free outer rim are
  both awkward there.

## Ideas not done
- Hatching or contours in the honey, so that the drop reads as solid.
- Shear thinning, for more dendritic fingers: p is no longer harmonic, so it needs a grid.
- An inlet off the drop's centre, or several.
- The small round air bubbles trapped in the honey in the photos.
