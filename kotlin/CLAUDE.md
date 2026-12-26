# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Generative-art sketches built on Processing, written in Kotlin. See `../CLAUDE.md` for the rest of the repo, the
plotter output rules and the commit message format.

## Build / run

- Compile: `./gradlew compileKotlin`
- There is no application plugin, test suite, or linter. Each sketch is launched from its own top-level `main()`
  (usually run from the IDE), e.g. `PApplet.runSketch(arrayOf("growth.WoodCut"), null)` — the string must be the
  fully qualified class name.
- Processing core, LazyGui, VideoExport, themidibus, toxiclibs etc. are vendored jars in `lib/` (pulled in via
  `fileTree`), not Maven dependencies. JavaFX 17 comes from Maven Central and JOGL from `jogamp.org`, so a first build
  needs network access to both.

## Architecture

Class hierarchy for every sketch: `PApplet` → `ProcessingApp` (Java, `src/main/java/.../p5/ProcessingApp.java`) →
`ProcessingAppK` (`src/main/kotlin/p5/ProcessingAppK.kt`) → the sketch.

- `ProcessingApp` holds `seed`, `redrawOnEvent`, `saveVideo`, `makeSketchFilename()` (outputs go to
  `~/Genart/sketchout/<sketchname>/`), and drawing helpers (`humanline`, `noiseline`, `stripedTexture`, ...).
- `ProcessingAppK` adds the conventions sketches rely on:
  - `reset()` hook; `resetSeed(newSeed)` reseeds both `random` and `noise` from `seed`, so regenerating with
    `resetSeed(false)` reproduces the same piece after a parameter tweak.
  - Built-in keys: `x` reset, `p`/space toggle loop, `R` export next frame as SVG (via `pre()`/`post()`
    `beginRecord`), `S` PNG screenshot, `V` stop video. Sketches override `keyTyped` and call `super.keyTyped`.
  - Kotlin-friendly overloads (`random(Number)`, `prob`, `PVector` variants of `vertex`/`curveVertex`/`noise`),
    `withShape {}` / `withPush {}`, `w2`/`h2`/`widthf`/`heightf`.
  - `PaperSize` enum (pixel sizes at ~96dpi) for plotter paper; sketches pick a `SIZE` in their companion object.
  - Optional MIDI (`initMidi(MidiController.FIGHTER)`, mappings in `midi/` and `midi-maps/`) and LazyGui
    (`initGui()`).
- `gui/LazyGuiControlDelegate` binds a Kotlin property to a LazyGui control by property name
  (`var x: Boolean by LazyGuiControlDelegate("button")`). LazyGui autosaves state under `data/gui/<SketchName>/`.

## SVG layers

`R` records whatever `draw()` does, so its SVG has no named layers. For a layered file, keep the geometry as data and
write the SVG directly: `exportLayeredSvg` in `growth/WoodCut.kt` (key `L`) is the reference, with one Inkscape layer
per part, which vpype also reads.

## Design notes

Larger sketches keep a `<name>-context.md` beside the `.kt` file (e.g. `growth/woodcut-context.md`) covering the
algorithm, parameter defaults, references and untried ideas. Read it before changing the sketch, and update it after.

## Gotchas

- With `noLoop()`, Processing's `postEvent` dispatches key/mouse events immediately on the window thread, concurrently
  with `draw()` on the animation thread. Don't let `draw()` read fields that event handlers mutate mid-update — build
  new state and swap it in as one immutable object (see `Print` in `growth/WoodCut.kt`).
- `R` records the live frame, so a sketch that caches its drawing in a `PGraphics` or skips unchanged frames must draw
  the marks themselves when `exportNextFrameSvg` is set (see `draw()` in `growth/WoodCut.kt` and `moire/Moire.kt`).
