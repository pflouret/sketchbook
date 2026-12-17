package growth

import gui.LazyGuiControlDelegate
import p5.ProcessingAppK
import processing.core.PApplet
import processing.core.PGraphics
import processing.core.PVector
import processing.event.KeyEvent
import util.Size

// Slop galore

/**
 * Relief prints of tree cross-sections, after Bryan Nash Gill's woodcuts: each ring prints as a dark
 * latewood band, the soft earlywood between them stays white, and rays, checks and cracks cut white
 * through the ink. The tree (rings, cracks, bark) is grown once; three modes fill the dark bands, each
 * with its own sliders:
 *
 * 1. concentric: lines running along the rings (Hemlock, the close-ups of wavy grain), closing up into
 *    heavy patches and spreading apart elsewhere.
 * 2. radial: short strokes across each band, joined into one zigzag per brick (Ash, compression wood).
 * 3. shapes: each band as a closed shape, broken where it thins out or a crack crosses it.
 */
class WoodCut : ProcessingAppK() {
    private var mode: Int by LazyGuiControlDelegate("sliderInt", "", 1, 1, 3)  // 1 concentric, 2 radial, 3 shapes
    private var ink: Int by LazyGuiControlDelegate("sliderInt", "", 0, 0, INKS.size - 1)
    private var exportLayers: Boolean by LazyGuiControlDelegate("button")

    // the tree, shared by every mode
    private var years: Int by LazyGuiControlDelegate("sliderInt", "tree", 80, 5, 200)
    private var zoom: Float by LazyGuiControlDelegate("slider", "tree", 0.9f, 0.1f, 2f)  // fraction of the canvas's shorter side
    private var taper: Float by LazyGuiControlDelegate("slider", "tree", 0.6f, 0f, 1f)  // how much narrower the outer rings get
    private var eccentricity: Float by LazyGuiControlDelegate("slider", "tree", 0.3f, 0f, 0.9f)
    private var lobes: Float by LazyGuiControlDelegate("slider", "tree", 0.15f, 0f, 1f)
    private var folds: Float by LazyGuiControlDelegate("slider", "tree", 0.3f, 0f, 1f)  // V-shaped kinks along radial seams
    private var cracks: Float by LazyGuiControlDelegate("slider", "tree", 0.5f, 0f, 1f)
    private var piths: Int by LazyGuiControlDelegate("sliderInt", "tree", 1, 1, 3)  // stems grown together into one trunk
    private var pithMerge: Float by LazyGuiControlDelegate("slider", "tree", 0.35f, 0.1f, 0.8f)  // share of the years before the stems merge
    private var barkThickness: Float by LazyGuiControlDelegate("slider", "tree", 0.03f, 0f, 0.12f)  // fraction of the radius
    private var angularSamples: Int by LazyGuiControlDelegate("sliderInt", "tree", 1024, 128, 4096)  // ring resolution
    private var noiseOctaves: Int by LazyGuiControlDelegate("sliderInt", "tree", 4, 1, 8)
    private var noiseFalloff: Float by LazyGuiControlDelegate("slider", "tree", 0.5f, 0f, 1f)

    // 1: concentric lines
    private var lineWeight: Float by LazyGuiControlDelegate("slider", "concentric", 1f, 0.2f, 4f)  // pen width
    private var lineSpacing: Float by LazyGuiControlDelegate("slider", "concentric", 1.1f, 0.5f, 6f)  // px between lines in the heavy patches
    private var groove: Float by LazyGuiControlDelegate("slider", "concentric", 0.2f, 0.03f, 0.8f)  // white share of each ring
    private var heavyInk: Float by LazyGuiControlDelegate("slider", "concentric", 0.35f, 0f, 1f)  // how far the lines spread outside the heavy patches
    private var rayLines: Float by LazyGuiControlDelegate("slider", "concentric", 0.3f, 0f, 1f)  // white ray hairlines across the lines
    private var flecking: Float by LazyGuiControlDelegate("slider", "concentric", 0.25f, 0f, 1f)  // white flecks breaking the lines

    // 2: radial strokes
    private var tickWeight: Float by LazyGuiControlDelegate("slider", "radial", 1.2f, 0.3f, 4f)  // pen width, and px between strokes
    private var earlywood: Float by LazyGuiControlDelegate("slider", "radial", 0.35f, 0.05f, 0.8f)  // white share of each ring
    private var fray: Float by LazyGuiControlDelegate("slider", "radial", 0.5f, 0f, 3f)  // ragged inner edge of the dark bands
    private var raySpacing: Float by LazyGuiControlDelegate("slider", "radial", 12f, 3f, 100f)  // px of ring between ray hairlines (brick length)
    private var flecks: Float by LazyGuiControlDelegate("slider", "radial", 0.1f, 0f, 3f)  // lens-shaped white ray flecks, as in oak
    private var speckle: Float by LazyGuiControlDelegate("slider", "radial", 0.3f, 0f, 1f)  // white specks in the ink

    // 3: closed shapes
    private var whiteShare: Float by LazyGuiControlDelegate("slider", "shapes", 0.45f, 0.1f, 0.85f)  // white share of each ring
    private var edgeWobble: Float by LazyGuiControlDelegate("slider", "shapes", 0.4f, 0f, 1f)  // blobby inner edges
    private var minBand: Float by LazyGuiControlDelegate("slider", "shapes", 1.2f, 0f, 6f)  // px, bands thinner than this break off
    private var breaks: Float by LazyGuiControlDelegate("slider", "shapes", 0.25f, 0f, 1f)  // white ray breaks through the bands
    private var outlineWeight: Float by LazyGuiControlDelegate("slider", "shapes", 0f, 0f, 3f)  // stroke round the filled shapes, 0 = none
    private var foldFlow: Float by LazyGuiControlDelegate("slider", "shapes", 0.8f, 0f, 1f)  // 0 = sharp V folds, 1 = wide rounded ones

    private data class TreeParams(
        val years: Int, val zoom: Float, val taper: Float, val eccentricity: Float, val lobes: Float, val folds: Float,
        val cracks: Float, val barkThickness: Float, val samples: Int, val noiseOctaves: Int, val noiseFalloff: Float,
        val piths: Int, val pithMerge: Float,
    )

    private data class Concentric(
        val lineWeight: Float, val lineSpacing: Float, val groove: Float, val heavyInk: Float, val rayLines: Float, val flecking: Float,
    )

    private data class Radial(
        val tickWeight: Float, val earlywood: Float, val fray: Float, val raySpacing: Float, val flecks: Float, val speckle: Float,
    )

    private data class Shapes(
        val whiteShare: Float, val edgeWobble: Float, val minBand: Float, val breaks: Float, val outlineWeight: Float, val foldFlow: Float,
    )

    /** Everything that needs a regrow: the tree and the current mode's own parameters. */
    private data class Params(val tree: TreeParams, val style: Any)

    private fun params(): Params {
        // read every mode's sliders, so all the gui folders exist from the start
        val styles = listOf(
            Concentric(lineWeight, lineSpacing, groove, heavyInk, rayLines, flecking),
            Radial(tickWeight, earlywood, fray, raySpacing, flecks, speckle),
            Shapes(whiteShare, edgeWobble, minBand, breaks, outlineWeight, foldFlow),
        )
        return Params(
            TreeParams(
                years, zoom, taper, eccentricity, lobes, folds, cracks, barkThickness, angularSamples, noiseOctaves, noiseFalloff,
                piths, pithMerge,
            ),
            styles[(mode - 1).coerceIn(styles.indices)],
        )
    }

    private var grownWith: Params? = null

    /**
     * The print, swapped in whole. Each mark is a list of x, y polylines: a single open line, or for
     * filled prints a closed outline followed by the outlines of its holes.
     */
    private class Print(val wood: List<List<FloatArray>>, val bark: List<List<FloatArray>>, val weight: Float, val filled: Boolean)

    @Volatile private var print = Print(listOf(), listOf(), 1f, false)
    private var canvas: PGraphics? = null
    private var canvasFor: Pair<Print, Int>? = null

    private enum class Shape { WEDGE, STAR, LENS, CHANNEL }

    /**
     * A white cut through the print, centred on [angle] from radius [r0] to [r1], [width] px across
     * at its widest, round origin [origin] of a [Cuts]. WEDGE: a drying check, widest at the bark.
     * STAR: a check from the pith, widest there. LENS: a ray fleck, widest in the middle. CHANNEL: a
     * wide crack, about even.
     */
    private class Cut(
        val angle: Float, val r0: Float, val r1: Float, val width: Float, val wander: Float, val shape: Shape, val id: Float, val origin: Int,
    )

    /** The cuts, binned by angle round each of their [origins] (the trunk's centre, and each pith with a star of its own). */
    private class Cuts(val origins: List<PVector>, val bins: List<Array<MutableList<Cut>>>)

    /** A ray hairline from year [start] to [end]. */
    private class Ray(val angle: Float, val start: Int, val end: Int, val id: Float)

    /**
     * One dark band to fill: between [inner] and [outer] (radii per angular sample round [cx], [cy]),
     * year [k]. [salt] offsets the noise, so stems growing side by side don't repeat each other.
     */
    private class Band(
        val inner: FloatArray, val outer: FloatArray, val k: Int, val cx: Float, val cy: Float, val salt: Float = 0f, val bark: Boolean = false,
    )

    /**
     * Rings [k0] onwards of one stem, as radii round its pith at [cx], [cy]. A single-pith tree is one
     * stem; with several piths, each grows alone up to the merge, then a last stem round the trunk's
     * centre holds the rings that enclose them all, starting from their outline.
     */
    private class Stem(var cx: Float, var cy: Float, val rings: List<FloatArray>, val k0: Int, val salt: Float)

    // the slice being grown: n angular samples round each ring's centre
    private var n = 1024

    override fun settings() {
        size(SIZE.width, SIZE.height, P2D)
        smooth(4)
    }

    override fun setup() {
        super.setup()
        initGui()
        reset()
    }

    override fun draw() {
        val params = params()
        if (params != grownWith) regrow(params)
        if (exportLayers) exportLayeredSvg(print)
        val print = print
        if (exportNextFrameSvg) {
            drawPrint(g, print)  // recording the frame as SVG: the marks themselves, not the cached image
            return
        }
        if (canvas == null || canvasFor != print to ink) {
            canvas = (canvas ?: createGraphics(width, height, P2D).also { it.smooth(4) }).also {
                it.beginDraw()
                drawPrint(it, print)
                it.endDraw()
            }
            canvasFor = print to ink
        }
        image(canvas, 0f, 0f)
    }

    private fun drawPrint(pg: PGraphics, print: Print) {
        val c = INKS[ink.coerceIn(INKS.indices)]
        pg.background(PAPER)
        pg.strokeCap(ROUND)
        pg.strokeJoin(ROUND)
        if (print.filled) {
            pg.fill(c)
            if (print.weight > 0f) { pg.stroke(c); pg.strokeWeight(print.weight) } else pg.noStroke()
        } else {
            pg.noFill()
            pg.stroke(c)
            pg.strokeWeight(print.weight)
        }
        for (mark in print.wood + print.bark) {
            pg.beginShape()
            for (k in mark[0].indices step 2) pg.vertex(mark[0][k], mark[0][k + 1])
            for (hole in mark.drop(1)) {
                pg.beginContour()
                for (k in hole.indices step 2) pg.vertex(hole[k], hole[k + 1])
                pg.endContour()
            }
            if (print.filled) pg.endShape(CLOSE) else pg.endShape()
        }
    }

    override fun reset() {
        resetSeed(true)
        grownWith = null
    }

    private fun regrow(params: Params) {
        resetSeed(false)
        noiseDetail(params.tree.noiseOctaves, params.tree.noiseFalloff)
        n = params.tree.samples
        print = grow(params)
        grownWith = params
    }

    private fun grow(p: Params): Print {
        val tp = p.tree
        val maxR = min(width, height) * tp.zoom / 2
        val barkPx = maxR * tp.barkThickness
        // the folds are sharp V's in the line modes, as in the close-ups, and can flow in the shapes mode
        val stems = growTree(tp, (p.style as? Shapes)?.foldFlow ?: 0f)
        val trunk = stems.last()
        // fit the wood (plus bark) to the zoom and centre its bounding box
        val last = trunk.rings.last()
        val xs = FloatArray(n) { last[it] * cos(angle(it)) }
        val ys = FloatArray(n) { last[it] * sin(angle(it)) }
        val scale = 2 * (maxR - barkPx) / max(xs.max() - xs.min(), ys.max() - ys.min(), 1e-6f)
        val ox = w2 - scale * (xs.max() + xs.min()) / 2
        val oy = h2 - scale * (ys.max() + ys.min()) / 2
        for (s in stems) {
            s.rings.forEach { r -> for (j in r.indices) r[j] *= scale }
            s.cx = ox + scale * s.cx
            s.cy = oy + scale * s.cy
        }
        val trunkR = last.average().toFloat()
        val earlyOff = random(1000f)

        // the bark: from a thin white line outside the last ring to a blobby, bitten outer edge
        val gapOff = random(1000f)
        val barkInner = FloatArray(n) { j ->
            last[j] + 1.2f + 1.5f * noise(gapOff + cos(angle(j)) * 12f, gapOff + sin(angle(j)) * 12f)
        }
        val barkOuter = FloatArray(n) { j ->
            val c = cos(angle(j))
            val s = sin(angle(j))
            val blobs = 0.45f + 0.9f * noise(600 + c * 5f, 600 + s * 5f)
            val rough = 0.35f * (noise(700 + c * 30f, 700 + s * 30f) - 0.5f)
            val bite = 0.8f * constrain((noise(800 + c * 8f, 800 + s * 8f) - 0.63f) / 0.08f, 0f, 1f)
            last[j] + barkPx * max(0.15f, blobs + rough - bite)
        }

        val cuts = growCuts(tp.cracks, (p.style as? Radial)?.flecks ?: 0f, stems, trunkR, barkPx)
        val bands = stems.flatMap { s -> (1 until s.rings.size).map { Band(s.rings[it - 1], s.rings[it], s.k0 + it, s.cx, s.cy, s.salt) } }
        val bark = if (barkPx > 1f) Band(barkInner, barkOuter, tp.years + 1, trunk.cx, trunk.cy, bark = true) else null
        // each year's mean radius (the widest stem's, before the merge), for spacing the rays
        val radii = FloatArray(tp.years + 1) { k ->
            stems.filter { k - it.k0 in it.rings.indices }.maxOf { it.rings[k - it.k0].average().toFloat() }
        }
        return when (val s = p.style) {
            is Concentric -> concentric(s, radii, bands, bark, cuts, earlyOff)
            is Radial -> radial(s, radii, bands, bark, cuts, earlyOff)
            is Shapes -> shapes(s, radii, bands, bark, cuts, earlyOff)
            else -> error("unknown mode")
        }
    }

    private fun angle(j: Int) = TWO_PI * j / n

    /** Where the dark part of band [b] starts at angle [t]: [share] of the way out, varying round the ring and year to year. */
    private fun darkStart(b: Band, t: Float, share: Float, earlyOff: Float): Float {
        val rIn = ringAt(b.inner, t)
        if (b.bark) return rIn
        val rOut = ringAt(b.outer, t)
        val e = constrain(share * (0.7f + 0.6f * noise(earlyOff + b.salt + cos(t) * 3f, earlyOff + sin(t) * 3f, b.k * 0.5f)), 0.02f, 0.92f)
        return max(rIn + e * (rOut - rIn), if (b.k == 1) 2f else 0f)
    }

    /** Angles round band [b], about [step] px apart along its widest part. */
    private fun bandAngles(b: Band, step: Float): FloatArray {
        val m = max(16, (TWO_PI * b.outer.max() / step).toInt())
        return FloatArray(m) { TWO_PI * it / m }
    }

    /**
     * The runs of true in the circular [mask], as index ranges that may run past its end (take them
     * mod its size). All true: one range covering it exactly, meaning a closed loop.
     */
    private fun runs(mask: BooleanArray): List<IntRange> {
        val m = mask.size
        if (mask.all { it }) return listOf(0 until m)
        val first = mask.indexOfFirst { !it }
        val out = mutableListOf<IntRange>()
        var start = -1
        for (s in first + 1..first + m) {
            val on = mask[s % m]
            if (on && start < 0) start = s
            if (!on && start >= 0) { out.add(start until s); start = -1 }
        }
        if (start >= 0) out.add(start until first + m)
        return out
    }

    /** The angle of [ray] round band [b]'s centre: each stem turns the rays its own way, so they don't line up. */
    private fun rayAngle(ray: Ray, b: Band) = (ray.angle + b.salt * 0.618f).mod(TWO_PI)

    /** Samples of [ts] that a ray hairline [halfWidth] px either side of a ray crosses in band [b]. */
    private fun rayMask(rays: List<Ray>, b: Band, ts: FloatArray, radii: FloatArray, halfWidth: Float, stagger: Float): BooleanArray {
        val m = ts.size
        val k = b.k
        val mask = BooleanArray(m)
        for (ray in rays) {
            if (k !in ray.start..ray.end || noise(ray.id, k * 0.7f) <= 0.5f) continue
            val angle = rayAngle(ray, b)
            val c = (angle / TWO_PI * m).toInt()
            val r = max(radii[c.mod(m)], 1f)
            val a = angle + stagger * 2 * (noise(ray.id + 5, k * 0.8f) - 0.5f) / r
            val ci = Math.round(a / TWO_PI * m)
            val span = (halfWidth * m / (TWO_PI * r)).toInt()
            for (i in ci - span..ci + span) mask[i.mod(m)] = true
        }
        return mask
    }

    // ---- mode 1: concentric lines

    /**
     * Each band filled with lines following the ring, from the crisp outer edge inwards, each kept
     * only while it's outside where the dark part starts, so lines run out where the band narrows.
     * Spacing varies with a slow 2D noise: closed up to [Concentric.lineSpacing] in the heavy
     * patches, spread apart elsewhere, so the print darkens and lightens in blotches. White ray
     * hairlines, flecks and cracks break the lines.
     */
    private fun concentric(
        s: Concentric, radii: FloatArray, bands: List<Band>, bark: Band?, cuts: Cuts, earlyOff: Float,
    ): Print {
        val rays = if (s.rayLines > 0f) growRays(radii, lerp(300f, 15f, s.rayLines)) else listOf()
        fun fill(b: Band): List<List<FloatArray>> {
            val out = mutableListOf<List<FloatArray>>()
            val ts = bandAngles(b, 1.5f)
            val m = ts.size
            val rOut = FloatArray(m) { ringAt(b.outer, ts[it]) }
            val start = FloatArray(m) { darkStart(b, ts[it], s.groove, earlyOff) }
            val spacing = FloatArray(m) { i ->
                val x = b.cx + rOut[i] * cos(ts[i])
                val y = b.cy + rOut[i] * sin(ts[i])
                val heavy = constrain((noise(x * 0.004f + 1500, y * 0.004f + 1500) - 0.35f) / 0.3f, 0f, 1f)
                s.lineSpacing * (1 + 1.6f * s.heavyInk * (1 - heavy))
            }
            val gap = if (b.bark) BooleanArray(m) else rayMask(rays, b, ts, rOut, 0.5f, 4f)
            val fleck = s.flecking * if (b.bark) 1.8f else 1f
            for (line in 0 until 200) {
                val r = FloatArray(m) { rOut[it] - s.lineWeight / 2 - line * spacing[it] }
                if ((0 until m).none { r[it] > start[it] }) break
                val mask = BooleanArray(m) { i ->
                    r[i] > start[i] && !gap[i] && !hit(cuts, b, ts[i], r[i]) &&
                        !(fleck > 0f && noise(ts[i] * r[i] * 0.08f + 300, r[i] * 0.7f + b.k * 13f) > 1 - 0.4f * fleck)
                }
                for (run in runs(mask)) {
                    if (run.last - run.first < 1) continue
                    val closed = run.last - run.first + 1 == m
                    val pts = FloatArray(2 * (run.last - run.first + 1 + if (closed) 1 else 0))
                    var q = 0
                    for (i in run) {
                        val j = i % m
                        pts[q++] = b.cx + r[j] * cos(ts[j]); pts[q++] = b.cy + r[j] * sin(ts[j])
                    }
                    if (closed) { pts[q++] = pts[0]; pts[q] = pts[1] }
                    out.add(listOf(pts))
                }
            }
            return out
        }
        return Print(bands.flatMap(::fill), bark?.let(::fill) ?: listOf(), s.lineWeight, false)
    }

    // ---- mode 2: radial strokes

    /**
     * Each band filled with short strokes across it, a pen width apart, joined into one zigzag per
     * unbroken run, so ray hairlines cut the bands into bricks. The inner end of each stroke frays
     * back into the earlywood like a comb; specks and cracks cut strokes short.
     */
    private fun radial(
        s: Radial, radii: FloatArray, bands: List<Band>, bark: Band?, cuts: Cuts, earlyOff: Float,
    ): Print {
        val rays = growRays(radii, s.raySpacing)
        val wood = mutableListOf<FloatArray>()
        for (b in bands) {
            val gaps = rayGaps(rays, b, s.tickWeight)
            strokesAround(b, s.tickWeight, gaps, wood, { t ->
                val dark0 = darkStart(b, t, s.earlywood, earlyOff)
                val rOut = ringAt(b.outer, t)
                // the comb: fibres of latewood reaching back into the earlywood by different amounts
                val comb = constrain((noise(t * rOut * 0.45f + b.k * 7.3f + b.salt, b.k * 1.7f) - 0.35f) * 1.8f, 0f, 1f) * 0.7f
                val fibre = if (random(1f) < 0.015f * s.fray) random(0.3f, 0.9f) else 0f
                val start = dark0 + s.fray * (rOut - dark0) * min(0.95f, comb + fibre)
                val end = rOut - 0.2f
                if (end - start < 0.4f) null else start to end
            }) { t, r -> hit(cuts, b, t, r) || speckled(t, r, b.k, s.speckle) }
        }
        val barkLines = mutableListOf<FloatArray>()
        if (bark != null) {
            strokesAround(bark, s.tickWeight, listOf(), barkLines, { t ->
                val start = ringAt(bark.inner, t)
                val end = ringAt(bark.outer, t)
                if (end - start < 0.5f) null else start to end
            }) { t, r ->
                val x = bark.cx + r * cos(t)
                val y = bark.cy + r * sin(t)
                noise(x * 0.3f + 900, y * 0.3f + 900) > 0.66f - 0.12f * s.speckle || hit(cuts, bark, t, r)
            }
        }
        return Print(wood.map { listOf(it) }, barkLines.map { listOf(it) }, s.tickWeight, false)
    }

    /** Band [b]'s ray gaps as sorted angular intervals, about a stroke wide, staggered a little year to year. */
    private fun rayGaps(rays: List<Ray>, b: Band, pen: Float): List<Pair<Float, Float>> =
        rays.filter { b.k in it.start..it.end && noise(it.id, b.k * 0.7f) > 0.5f }.map {
            val angle = rayAngle(it, b)
            val r = max(ringAt(b.outer, angle), 1f)
            val k = b.k
            val a = angle + 6f * (noise(it.id + 5, k * 0.8f) - 0.5f) * 2 / r
            val hw = (0.5f * pen + 0.3f) / r
            (a - hw).mod(TWO_PI) to (a - hw).mod(TWO_PI) + 2 * hw
        }.sortedBy { it.first }

    /**
     * Walks once round band [b]'s outer ring in steps of [pen] px, asking [stroke] for the radial extent of the ink
     * at each angle (null for none) and leaving out the angles in [gaps]. [white] says where a
     * stroke is cut short. Unbroken runs of strokes are joined into zigzags, one polyline each,
     * going out along one stroke, a step along the edge, back in along the next.
     */
    private fun strokesAround(
        b: Band, pen: Float, gaps: List<Pair<Float, Float>>, out: MutableList<FloatArray>,
        stroke: (Float) -> Pair<Float, Float>?, white: (Float, Float) -> Boolean,
    ) {
        val ring = b.outer
        var zig = mutableListOf<Float>()
        var outward = true
        fun flush() {
            if (zig.size >= 4) out.add(zig.toFloatArray())
            zig = mutableListOf()
            outward = true
        }
        fun add(t: Float, r: Float) {
            zig.add(b.cx + r * cos(t)); zig.add(b.cy + r * sin(t))
        }
        // gaps that wrap past 2π also cover the start of the circle
        val allGaps = gaps + gaps.filter { it.second > TWO_PI }.map { it.first - TWO_PI to it.second - TWO_PI }
        var t = 0f
        while (t < TWO_PI) {
            val r = max(ringAt(ring, t), 0.5f)
            val inGap = allGaps.any { (lo, hi) -> t in lo..hi }
            val extent = if (inGap) null else stroke(t)
            if (extent == null) {
                flush()
            } else {
                val pieces = split(t, extent.first, extent.second, white)
                if (pieces.size == 1 && pieces[0].second - pieces[0].first > 0.3f) {
                    val (lo, hi) = pieces[0]
                    if (outward) { add(t, lo); add(t, hi) } else { add(t, hi); add(t, lo) }
                    outward = !outward
                } else {
                    // cut by something white: these pieces stand alone
                    flush()
                    for ((lo, hi) in pieces) if (hi - lo > 0.3f) out.add(floatArrayOf(
                        b.cx + lo * cos(t), b.cy + lo * sin(t), b.cx + hi * cos(t), b.cy + hi * sin(t)))
                }
            }
            t += pen / r
        }
        flush()
    }

    /** The parts of the radial stroke at angle [t] from [a] to [b] where [white] doesn't hold, sampled every 0.6 px. */
    private fun split(t: Float, a: Float, b: Float, white: (Float, Float) -> Boolean): List<Pair<Float, Float>> {
        val steps = max(1, ceil((b - a) / 0.6f))
        val out = mutableListOf<Pair<Float, Float>>()
        var start = Float.NaN
        for (s in 0..steps) {
            val r = lerp(a, b, s / steps.toFloat())
            val w = white(t, r)
            if (!w && start.isNaN()) start = r
            if (w && !start.isNaN()) { out.add(start to r); start = Float.NaN }
        }
        if (!start.isNaN()) out.add(start to b)
        return out
    }

    /** White specks in the ink, stretched along the rings so they line up into faint streaks. */
    private fun speckled(t: Float, r: Float, k: Int, speckle: Float): Boolean =
        speckle > 0f && noise(t * r * 0.06f + 300, r * 0.9f + k * 13f) > 1 - 0.42f * speckle

    // ---- mode 3: closed shapes

    /**
     * Each band's dark part as closed shapes: a crisp outer edge, a blobby inner one, broken where
     * the band is thinner than [Shapes.minBand], where a ray break or a crack crosses it. A band
     * that's whole all the way round is an outline with a hole.
     */
    private fun shapes(
        s: Shapes, radii: FloatArray, bands: List<Band>, bark: Band?, cuts: Cuts, earlyOff: Float,
    ): Print {
        val rays = if (s.breaks > 0f) growRays(radii, lerp(500f, 25f, s.breaks)) else listOf()
        fun fill(b: Band): List<List<FloatArray>> {
            val ts = bandAngles(b, 1f)
            val m = ts.size
            val mean = b.outer.average().toFloat()
            val wobble = s.edgeWobble * if (b.bark) 2f else 1f
            val outer = FloatArray(m) { i ->
                ringAt(b.outer, ts[i]) - 0.3f - wobble * 0.8f * noise(ts[i] * mean * 0.15f + b.k * 5.1f, b.k * 1.3f)
            }
            val inner = FloatArray(m) { i ->
                val d0 = darkStart(b, ts[i], s.whiteShare, earlyOff)
                val w = outer[i] - d0
                d0 + wobble * 0.3f * w * (noise(ts[i] * mean * 0.05f + 99 + b.k * 3.3f, b.k * 0.9f) - 0.35f)
            }
            val gap = if (b.bark) BooleanArray(m) else rayMask(rays, b, ts, outer, 0.7f, 3f)
            val mask = BooleanArray(m) { i ->
                outer[i] - inner[i] > max(s.minBand, 0.3f) && !gap[i] && !hit(cuts, b, ts[i], (outer[i] + inner[i]) / 2)
            }
            fun point(r: Float, t: Float, pts: FloatArray, q: Int) {
                pts[q] = b.cx + r * cos(t); pts[q + 1] = b.cy + r * sin(t)
            }
            return runs(mask).mapNotNull { run ->
                val len = run.last - run.first + 1
                if (len < 2) return@mapNotNull null
                if (len == m) {
                    // whole ring: outline plus a hole going the other way round
                    val o = FloatArray(2 * m)
                    val h = FloatArray(2 * m)
                    for (i in 0 until m) {
                        point(outer[i], ts[i], o, 2 * i)
                        point(inner[m - 1 - i], ts[m - 1 - i], h, 2 * i)
                    }
                    listOf(o, h)
                } else {
                    // out along the outer edge, back along the inner one
                    val pts = FloatArray(4 * len + 2)
                    var q = 0
                    for (i in run) { point(outer[i % m], ts[i % m], pts, q); q += 2 }
                    for (i in run.reversed()) { point(inner[i % m], ts[i % m], pts, q); q += 2 }
                    pts[q] = pts[0]; pts[q + 1] = pts[1]
                    listOf(pts)
                }
            }
        }
        return Print(bands.flatMap(::fill), bark?.let(::fill) ?: listOf(), s.outlineWeight, true)
    }

    // ---- the tree

    /**
     * The stems, unscaled, the trunk's centre at the origin; the last one holds the outer rings. With
     * one pith that's all of them. With several, each pith grows its own stem up to the merge year,
     * pressed against the others: a wall halfway between two piths (nearer the weaker one) that its
     * rings crowd up against without touching, leaving a white seam. Then the trunk's rings grow
     * round the outline of them all, filling the notches between the stems over the first years.
     */
    private fun growTree(p: TreeParams, foldFlow: Float): List<Stem> {
        val widths = FloatArray(p.years) { i ->
            val age = lerp(1f, exp(-3f * i / p.years), p.taper)
            val climate = max(0.25f, 1 + 1.2f * (noise(1000 + i * 0.25f) - 0.5f))
            val start = 0.5f + 0.5f * min(1f, i / 3f)  // the first rings round the pith are narrow
            age * climate * start
        }
        if (p.piths <= 1) return listOf(Stem(0f, 0f, growRings(p, foldFlow, FloatArray(n), 0, p.years, widths, 0f, null, false), 0, 0f))

        val merge = (p.years * p.pithMerge).toInt().coerceIn(2, p.years - 2)
        val reach = widths.take(merge).sum()  // about a stem's radius at the merge
        val vigor = FloatArray(p.piths) { if (it == 0) 1f else random(0.65f, 1f) }
        val a0 = random(TWO_PI)
        val piths = List(p.piths) { i ->
            val a = a0 + TWO_PI * i / p.piths + if (p.piths > 2) random(-0.3f, 0.3f) else 0f
            // close enough that the stems press together a little before the merge
            val d = reach * vigor[i] * if (p.piths == 2) 0.9f else 1.05f
            PVector(d * cos(a), d * sin(a))
        }
        val seam = 0.4f
        val stems = piths.mapIndexed { i, c ->
            val wall = FloatArray(n) { j ->
                var w = Float.POSITIVE_INFINITY
                for (q in piths.indices) {
                    if (q == i) continue
                    val dx = piths[q].x - c.x
                    val dy = piths[q].y - c.y
                    val facing = cos(angle(j) - atan2(dy, dx))
                    if (facing > 1e-3f) w = min(w, sqrt(dx * dx + dy * dy) * vigor[i] / (vigor[i] + vigor[q]) / facing)
                }
                w - seam
            }
            val salt = 137f * (i + 1)
            val own = FloatArray(merge) { widths[it] * vigor[i] }
            Stem(c.x, c.y, growRings(p, foldFlow, FloatArray(n), 0, merge, own, salt, wall, false), 0, salt)
        }
        val trunk = growRings(p, foldFlow, outline(stems), merge, p.years, widths, 911f, null, true)
        return stems + Stem(0f, 0f, trunk, merge, 911f)
    }

    /** The outer outline of [stems] as radii round the origin: the furthest ring point in each direction. */
    private fun outline(stems: List<Stem>): FloatArray {
        val out = FloatArray(n) { -1f }
        val sub = 4
        for (s in stems) {
            val r = s.rings.last()
            for (j in 0 until n * sub) {
                val t = TWO_PI * j / (n * sub)
                val rr = ringAt(r, t)
                val x = s.cx + rr * cos(t)
                val y = s.cy + rr * sin(t)
                val bin = Math.round(atan2(y, x) / TWO_PI * n).mod(n)
                out[bin] = max(out[bin], sqrt(x * x + y * y))
            }
        }
        // any direction no stem reached: between its neighbours
        for (j in 0 until n) {
            if (out[j] >= 0f) continue
            var a = 1
            while (out[(j - a).mod(n)] < 0f) a++
            var b = 1
            while (out[(j + b).mod(n)] < 0f) b++
            out[j] = lerp(out[(j - a).mod(n)], out[(j + b).mod(n)], a / (a + b).toFloat())
        }
        return out
    }

    /**
     * Years [from] until [to] of rings, unscaled, round [start] (ring 0: the pith, or the outline of
     * the stems for the trunk's rings), each year's outer edge after it. Each year adds [widths] at
     * that year times a growth factor per direction (eccentric lean, lobes, a little wobble, folds)
     * that is never below 0.12, so rings never touch and every shape builds up year on year: a fold
     * that slows growth along a line becomes a kink in every ring after it. With [foldFlow] 0 a fold
     * slows growth in a V, which piles up into a sharp crease; towards 1 it's a raised cosine up to
     * three times as wide, with no corners, and every new ring is smoothed over up to ~2° of arc, so
     * the rings dip in a smooth trough instead. [salt] offsets the noise. Rings crowd up against
     * [wall] (radii, infinite where open) without reaching it; with [fill], the first rings fill in
     * the notches of [start].
     */
    private fun growRings(
        p: TreeParams, foldFlow: Float, start: FloatArray, from: Int, to: Int, widths: FloatArray, salt: Float, wall: FloatArray?, fill: Boolean,
    ): List<FloatArray> {
        val lean0 = random(TWO_PI)
        val lobeOff = random(1000f)
        class Fold(val angle: Float, val from: Int, val depth: Float, val halfWidth: Float)
        // only inward: an outward one grows into a spike over the years
        val foldList = List((p.folds * 3 * random(0.5f, 1.3f) * (to - from) / p.years).toInt()) {
            Fold(random(TWO_PI), from + ((to - from) * random(0.15f, 0.7f)).toInt(), random(0.3f, 0.85f) * p.folds, random(0.025f, 0.08f))
        }
        val rings = mutableListOf(start)
        for (i in from until to) {
            val lean = lean0 + 3f * (noise(4000 + salt + i * 0.03f) - 0.5f)
            val prev = rings.last()
            // the noise's finer octaves would add small bumps that drift slowly, so they'd pile up year on
            // year into a jagged star: smooth them out round the ring, keeping only the broad lobes
            val lobe = circularBlur(circularBlur(FloatArray(n) { j ->
                2 * noise(lobeOff + cos(angle(j)) * 2.2f, lobeOff + sin(angle(j)) * 2.2f, i * 0.01f) - 1
            }, n / 40), n / 40)
            val ring = FloatArray(n) { j ->
                val t = angle(j)
                val c = cos(t)
                val s = sin(t)
                var g = (1 + p.eccentricity * cos(t - lean)) *
                    (1 + p.lobes * 1.5f * lobe[j]) *
                    // fresh each year so it averages out; at most ~3% of the radius, so the bumps (~40 round
                    // the ring) stay gentle on the small rings round the pith, which every later ring inherits
                    (1 + 0.3f * min(1f, 0.2f * prev[j] / widths[i]) * (noise(50 + salt + c * 6f, 50 + s * 6f, i * 0.9f) - 0.5f))
                for (f in foldList) {
                    if (i < f.from) continue
                    val d = abs((t - f.angle + PI).mod(TWO_PI) - PI)
                    val v = max(0f, 1 - d / f.halfWidth)
                    val u = d / (f.halfWidth * (1 + 2 * foldFlow))
                    val round = if (u < 1) 0.5f * (1 + cos(PI * u)) else 0f
                    g *= 1 - f.depth * lerp(v, round, foldFlow)
                }
                prev[j] + widths[i] * max(0.12f, g)
            }
            // flowing folds: smooth every new ring a little, so creases round off as they build up
            // instead of sharpening, never letting it touch the ring before
            val k = (foldFlow * n * 0.006f).toInt()
            if (k > 0) {
                val smooth = circularBlur(circularBlur(ring, k), k)
                for (j in 0 until n) ring[j] = max(smooth[j], prev[j] + widths[i] * 0.12f)
            }
            if (fill) {
                // grow faster in the notches, less so each year
                // and round off the steps where the outline jumps from one stem to the next, which would
                // otherwise run out through every ring as a crease
                val rate = 0.7f * exp(-(i - from) / max(4f, 0.2f * (to - from)))
                val hull = circularBlur(circularBlur(ring, n / 20), n / 20)
                val ks = max(1, (n * 0.02f * rate).toInt())
                val soft = circularBlur(circularBlur(ring, ks), ks)
                for (j in 0 until n) ring[j] = max(max(soft[j], prev[j] + widths[i] * 0.12f), lerp(ring[j], hull[j], rate))
            }
            if (wall != null) {
                // the closer to the wall, the less of the growth gets through
                for (j in 0 until n) {
                    val room = wall[j] - prev[j]
                    if (!room.isFinite()) continue
                    ring[j] = prev[j] + if (room > 0f) room * (1 - exp(-(ring[j] - prev[j]) / room)) else 0.01f * widths[i]
                }
            }
            rings.add(ring)
        }
        return rings
    }

    /** Moving average of [a] over [k] samples either side, wrapping round. */
    private fun circularBlur(a: FloatArray, k: Int): FloatArray {
        val m = a.size
        val out = FloatArray(m)
        var sum = 0f
        for (i in -k..k) sum += a[i.mod(m)]
        for (j in 0 until m) {
            out[j] = sum / (2 * k + 1)
            sum += a[(j + k + 1).mod(m)] - a[(j - k).mod(m)]
        }
        return out
    }

    /**
     * Ray hairlines: enough of them that there's one every [spacing] px round each year's mean radius [radii], new ones
     * starting as the rings grow, each living 2–12 years and showing in only some of them.
     */
    private fun growRays(radii: FloatArray, spacing: Float): List<Ray> {
        val rays = mutableListOf<Ray>()
        for (k in 1 until radii.size) {
            val need = (TWO_PI * radii[k] / spacing).toInt()
            val alive = rays.count { it.end >= k }
            repeat(need - alive) {
                rays.add(Ray(random(TWO_PI), k, k + random(2f, 12f).toInt(), 20000f + rays.size * 3.7f))
            }
        }
        return rays
    }

    /**
     * The white cuts, more of them with [cracks]: drying checks from the bark (some deep), the odd
     * wide channel, a star at each pith, and lens-shaped ray flecks with [flecks]. The flecks come
     * last, so they don't change the rest.
     */
    private fun growCuts(cracks: Float, flecks: Float, stems: List<Stem>, trunkR: Float, barkPx: Float): Cuts {
        val trunk = stems.last()
        val origins = mutableListOf(PVector(trunk.cx, trunk.cy))
        val cuts = mutableListOf<Cut>()
        var id = 30000f
        fun add(angle: Float, r0: Float, r1: Float, width: Float, wander: Float, shape: Shape, origin: Int = 0) {
            cuts.add(Cut(angle.mod(TWO_PI), r0, r1, width, wander, shape, id, origin))
            id += 17f
        }
        val edge = trunk.rings.last().max() + barkPx * 2 + 4f
        repeat((cracks * random(4f, 14f)).toInt()) {
            val deep = prob(0.2f)
            val len = trunkR * if (deep) random(0.3f, 0.9f) else random(0.04f, 0.2f)
            add(random(TWO_PI), trunkR - len, edge, (if (deep) random(4f, 12f) else random(2f, 6f)) * trunkR / 400f, trunkR * 0.02f, Shape.WEDGE)
        }
        if (prob(cracks * 0.35f)) {
            add(random(TWO_PI), trunkR * random(0f, 0.3f), edge, random(6f, 16f) * trunkR / 400f, trunkR * 0.06f, Shape.CHANNEL)
        }
        // the piths: the trunk's own with one stem, else each stem's
        for (s in if (stems.size == 1) stems else stems.dropLast(1)) {
            if (!prob(0.3f + 0.6f * cracks)) continue
            val origin = if (s === trunk) 0 else origins.size.also { origins.add(PVector(s.cx, s.cy)) }
            val r = s.rings.last().average().toFloat()
            val count = 2 + random(4f).toInt()
            val a0 = random(TWO_PI)
            repeat(count) { i ->
                add(a0 + TWO_PI * i / count + random(-0.5f, 0.5f), 0f, r * random(0.05f, 0.5f), random(1f, 2.5f), r * 0.01f, Shape.STAR, origin)
            }
        }
        repeat((flecks * trunkR * trunkR / 300f).toInt()) {
            val rc = trunkR * sqrt(random(0.02f, 0.95f))
            val len = random(6f, 45f) * trunkR / 400f
            add(random(TWO_PI), rc - len / 2, rc + len / 2, random(1.2f, 4f) * trunkR / 400f, 0.5f, Shape.LENS)
        }
        return Cuts(origins, origins.indices.map { o -> binCuts(cuts.filter { it.origin == o }) })
    }

    /** Cuts by angular bin, each in every bin it can reach, for a quick lookup. */
    private fun binCuts(cuts: List<Cut>): Array<MutableList<Cut>> {
        val bins = Array(CUT_BINS) { mutableListOf<Cut>() }
        for (c in cuts) {
            val reach = (c.width + c.wander + 2f) / max(c.r0, 3f)
            if (reach >= PI) { bins.forEach { it.add(c) }; continue }
            val b0 = floor((c.angle - reach) / TWO_PI * CUT_BINS)
            val b1 = floor((c.angle + reach) / TWO_PI * CUT_BINS)
            for (b in b0..b1) bins[b.mod(CUT_BINS)].add(c)
        }
        return bins
    }

    /** Whether the point at angle [t], radius [r] round band [b]'s centre is inside a cut. */
    private fun hit(cuts: Cuts, b: Band, t: Float, r: Float): Boolean {
        for (o in cuts.origins.indices) {
            val org = cuts.origins[o]
            if (org.x == b.cx && org.y == b.cy) {
                if (hit(cuts.bins[o], t, r)) return true
                continue
            }
            val dx = b.cx + r * cos(t) - org.x
            val dy = b.cy + r * sin(t) - org.y
            if (hit(cuts.bins[o], atan2(dy, dx), sqrt(dx * dx + dy * dy))) return true
        }
        return false
    }

    /** Whether the point at angle [t], radius [r] round the bins' origin is inside a cut. */
    private fun hit(bins: Array<MutableList<Cut>>, t: Float, r: Float): Boolean {
        for (c in bins[floor(t.mod(TWO_PI) / TWO_PI * CUT_BINS).mod(CUT_BINS)]) {
            if (r < c.r0 || r > c.r1) continue
            val u = (r - c.r0) / (c.r1 - c.r0)
            val w = when (c.shape) {
                Shape.WEDGE -> c.width * pow(u, 1.3f)
                Shape.STAR -> c.width * pow(1 - u, 0.8f)
                Shape.LENS -> c.width * sqrt(max(0f, 1 - sq(2 * u - 1)))
                Shape.CHANNEL -> c.width * (0.6f + 0.6f * noise(c.id + 3, r * 0.02f)) * min(1f, 10 * u)
            }
            if (w <= 0f) continue
            val side = c.wander * 2 * (noise(c.id, r * 0.012f) - 0.5f) + 0.3f * c.wander * (noise(c.id + 9, r * 0.2f) - 0.5f)
            val d = r * ((t - c.angle + PI).mod(TWO_PI) - PI) - side
            // each edge torn on its own
            val torn = w / 2 * (1 + 0.5f * (noise(c.id + if (d < 0) 40f else 60f, r * 0.4f) - 0.5f))
            if (abs(d) < torn) return true
        }
        return false
    }

    private fun ringAt(r: FloatArray, t: Float): Float {
        val u = (t / TWO_PI * n).mod(n.toFloat())
        val j = u.toInt()
        return lerp(r[j % n], r[(j + 1) % n], u - j)
    }

    /**
     * The print as an SVG with Inkscape layers "1 wood" and "2 bark" (vpype reads them too), in the
     * ink colour: stroked lines, or for the shapes mode filled closed paths (even-odd, so a whole
     * ring keeps its hole).
     */
    private fun exportLayeredSvg(print: Print) {
        val sb = StringBuilder()
        fun f(v: Float) = (Math.round(v * 100) / 100f).toString()
        val inkHex = String.format("#%06x", INKS[ink.coerceIn(INKS.indices)] and 0xffffff)
        val style = if (print.filled) {
            "fill:$inkHex;fill-rule:evenodd;" + if (print.weight > 0f) "stroke:$inkHex;stroke-width:${f(print.weight)}" else "stroke:none"
        } else "fill:none;stroke:$inkHex;stroke-width:${f(print.weight)};stroke-linecap:round;stroke-linejoin:round"
        var id = 0
        fun layer(name: String, marks: List<List<FloatArray>>) {
            id++
            sb.append("<g inkscape:groupmode=\"layer\" inkscape:label=\"$id $name\" id=\"layer$id\" style=\"$style\">\n")
            sb.append("<g id=\"$name\">\n")
            for (mark in marks) {
                sb.append("<path d=\"")
                for (p in mark) {
                    sb.append("M")
                    for (k in p.indices step 2) {
                        if (k > 0) sb.append(" L")
                        sb.append(f(p[k])).append(' ').append(f(p[k + 1]))
                    }
                    if (print.filled) sb.append(" Z ")
                }
                sb.append("\"/>\n")
            }
            sb.append("</g>\n</g>\n")
        }
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            .append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" ")
            .append("width=\"${width}px\" height=\"${height}px\" viewBox=\"0 0 $width $height\">\n")
        layer("wood", print.wood)
        layer("bark", print.bark)
        sb.append("</svg>\n")
        val file = makeSketchFilename("%s_####_layers.svg")
        java.io.File(file).writeText(sb.toString())
        println(file)
    }

    override fun keyTyped(event: KeyEvent) {
        super.keyTyped(event)
        when (event.key) {
            'i' -> ink = (ink + 1) % INKS.size
            'm' -> mode = mode % 3 + 1
            'L' -> exportLayeredSvg(print)
        }
    }

    companion object {
        val SIZE = Size(1000, 1000)
        const val CUT_BINS = 720
        const val PAPER = 0xffe9e6dc.toInt()  // off-white printmaking paper

        /** Relief inks: black, red, leaf green, yellow ochre, orange, sepia. */
        val INKS = intArrayOf(
            0xff1e1e1d.toInt(), 0xffbf2a2c.toInt(), 0xff7d982f.toInt(),
            0xffd2bf2e.toInt(), 0xffe27a22.toInt(), 0xff6a4b31.toInt(),
        )
    }
}

fun main() {
    PApplet.runSketch(arrayOf("growth.WoodCut"), null)
}
