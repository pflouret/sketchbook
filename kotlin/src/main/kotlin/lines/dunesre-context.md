# DunesRE context (2026-12-16)

File: `kotlin/src/main/kotlin/lines/DunesRE.kt`. Reverse engineers the January 2017 agent_noise images in
`~/Genart/sketchout/agent_noise` (the code that drew them is lost). Uncommitted when this was written.

## The algorithm
Agents start at random points and walk 1 px at a time until they leave the canvas, each drawing a faint line.
There is a single noise field, and it drives the kinks too:

    heading = (gain * noise(x / noiseWidth, y / noiseHeight) + offset) mod wrap      (wrap = 1 radian, 57.3°)

- Kinks: the heading turns smoothly until the noise crosses a multiple of wrap / gain, then snaps back by a whole
  `wrap`. Every kink line is a contour line of the noise; there's no second field.
- Black ridges: contours where the headings on both sides point into the line, so agents can't leave and pile up.
- Tone: only overlapping faint trails.
- `upward`: headings run from -wrap to 0 instead of 0 to wrap (images 2 and 3).

## The originals (keys 1-3)
| Key | File | Seed | Octaves | Falloff | Gain | Offset | Upward | Size |
|---|---|---|---|---|---|---|---|---|
| 1 | `2017-01-07_153520_s96955_f02561.png` | 96955 | 3 | 0.50 | 4π | 0 | no | 1200×800 |
| 2 | `2017-01-07_153126_s21925_f02143.png` | 21925 | 2 | 0.61 | 6.9 | 0.1 | yes | 800×800 |
| 3 | `2017-01-07_152922_s65608_f17124.png` | 65608 | 2 | 0.36 | 7 | 0 | yes | 800×800 |

- One unit of noise spans the original canvas (x / width, y / height), hence `noiseWidth` 1200 or 800.
- In the 1200×800 window, the left 800 px of 2 and 3 are the original; the rest carries the field on.
- 1 and 3 land on round values. 2 is the least certain: gain 6.93, offset 0.083 fits about as well (slightly
  better), and a few of its kinks are still some px off.
- Trail counts (9000, 28000, 14000 at alpha 12) only match the overall tone; individual trails differ.

## How it was found
- The file names hold the noise seed (`s96955`), and Processing's `noiseSeed` still gives the same field.
- `ruby/src/agent_noise/agent_noise.rb` (committed 2017-01-09) has the field setup: 3 octaves, falloff 0.5,
  `noise(x / width, y / height)`. It has no wrap, so what the original line looked like is unknown.
- Stroke direction measured from the images (structure tensor), plotted against the regenerated noise, is a sawtooth
  to within about a degree. Image 1 breaks at exact multiples of 1/4π.
- Octaves and falloff: the pair that makes direction depend most cleanly on the noise value. Final constants:
  rendering candidates and maximising the correlation with the (slightly blurred) image.
- `lines/Agents.kt` was an earlier attempt, with separate noise waves rotating the headings by area.

## The sketch
- Folders: "field" (the noise), "heading" (`gain` = how many kink lines, `offset` slides them, `wrap` = size of the
  snap, 2π = no kinks, `rotation`), "trails" (count, step, pen).
- `Field` holds everything that moves the trails: a change regrows them from the same seed. Pen changes only redraw.
- `densityCap` (default 20; 500 = off, as in the originals): a per-pixel count of the trails crossing it (each trail
  once); an agent stops on reaching a pixel at its own cap, 0.4-1.6 × `densityCap`. Softens the hard black lines where
  trails converge and run side by side, leaving a fringe of line ends. Lowering `trailCount` regrows, since the
  density left by the removed trails would be stale. Stopping agents that zigzag along a kink contour after a set
  ride length was tried first and barely changed anything: most of the black is smooth convergence, not trapping.
- Trails are polylines simplified with Douglas-Peucker (0.1 px), added `trailsPerFrame` at a time to a cached JAVA2D
  canvas (it strokes a whole path at once, so alpha doesn't double up at the joints).
- Key events only leave volatile requests; `draw()` does the work.
- Keys: `1`-`3` originals, `x` new seed, `R` SVG with a path per trail (14000 trails ≈ 9 MB).

## Known issues
- `R` in `ProcessingAppK` only exports while a sketch is paused: when looping, `post()` clears
  `exportNextFrameSvg` before the next `pre()` sees it. DunesRE handles `R` itself; the shared class isn't fixed.
- One test launch quit right after starting with no error shown; not reproduced in later launches.

## Ideas not done
- Plotter version: far fewer trails, evenly spaced, and something to thin out the ridges, where the pen would go
  over the same line hundreds of times.
