# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Generative-art sketches, mostly built on Processing. There is no top-level build: each directory below is independent.
Code here is exploratory, and the README says up front that pretty code isn't the aim.

## Where things are

- `kotlin/`: the active project, and where new sketches go. Read `kotlin/CLAUDE.md` before working in it: it has the
  build command, the sketch class hierarchy and the threading gotchas.
- `java/`: the older Processing 3 sketches that `kotlin/` grew out of (`growth/`, `lines/`, `bluenoise/`). Legacy. Its
  Gradle 4.6 wrapper needs JDK 8 or 9. It has its own `ProcessingApp`, separate from the one in `kotlin/`, and the
  two have diverged (e.g. reset is `r` here and `x` in Kotlin).
- `ruby/`: JRubyArt sketches on top of `src/_lib/pflib/pflib.rb`. Legacy.
- `projects/`: standalone experiments. `svg-maps` (Overpass queries plus Ruby scripts) and `offset-lines` (Ruby) write
  SVG through mustache templates; `generative-design-book` is Processing.py. The `offset-lines` Gemfile points at a
  gem by absolute local path, so `bundle install` only works on the author's machine.
- `templates/Python`: starting point for a Processing.py sketch.

## Output

Unless told otherwise, a sketch's real output is an SVG for a pen plotter (AxiDraw V3), not the picture on screen:

- Draw with strokes and paths. Avoid pixel effects, and anything that relies on fill or transparency to look right.
- Export clean, named layers and groups, one layer per pen or logical part.

`scripts/svglint.sh file.svg ...` pretty-prints SVGs with `xmllint`, overwriting them in place.

## Commits

Prefix messages with the sketch or package in brackets: `[woodcut] More piths.`, `[p5] ...`.
