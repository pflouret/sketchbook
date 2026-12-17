package lines

import gui.LazyGuiControlDelegate
import p5.ProcessingAppK
import processing.core.PApplet
import processing.core.PGraphics
import processing.event.KeyEvent
import util.Size

/**
 * Reverse engineering of the January 2017 agent_noise images (~/Genart/sketchout/agent_noise).
 *
 * Agents start at random points and walk until they leave the canvas, drawing a faint line. There is
 * one noise field, and the kinks come from it too: the heading is the noise times [gain], wrapped to
 * [wrap] (1 radian, 57.3°):
 *
 *     heading = (gain * noise(x, y) + offset) mod wrap
 *
 * Along a trail the heading turns smoothly, until the noise crosses a multiple of wrap / gain and
 * the heading snaps back by a whole [wrap]. So every kink line is a contour line of the noise. Where
 * the headings on both sides of a contour point into it, agents can't get away from it and pile up
 * into the black ridges; elsewhere the trails just bend.
 *
 * This was measured on the originals: their file names hold the noise seeds, and stroke direction
 * plotted against the regenerated noise is this sawtooth to within about a degree. Keys 1-3 load
 * the settings of three of them.
 */
class DunesRE : ProcessingAppK() {
    private var octaves: Int by LazyGuiControlDelegate("sliderInt", "field", 3, 1, 8)
    private var falloff: Float by LazyGuiControlDelegate("slider", "field", 0.5f, 0f, 1f)
    private var noiseWidth: Float by LazyGuiControlDelegate("slider", "field", 1200f, 100f, 5000f)  // px per unit of noise
    private var noiseHeight: Float by LazyGuiControlDelegate("slider", "field", 800f, 100f, 5000f)

    private var gain: Float by LazyGuiControlDelegate("slider", "heading", 4 * PI, 0f, 60f)  // radians over the noise's 0..1: more = more kink lines
    private var offset: Float by LazyGuiControlDelegate("slider", "heading", 0f, -7f, 7f)  // radians, slides the kink lines across the contours
    private var wrap: Float by LazyGuiControlDelegate("slider", "heading", 1f, 0.05f, TWO_PI)  // radians, size of the snap; 2π = no kinks
    private var upward: Boolean by LazyGuiControlDelegate("toggle", "heading", true)  // headings from -wrap to 0 instead of 0 to wrap
    private var rotation: Float by LazyGuiControlDelegate("slider", "heading", 0f, -180f, 180f)  // degrees, turns every heading

    private var trailCount: Int by LazyGuiControlDelegate("sliderInt", "trails", 2000, 10, 50000)
    private var trailsPerFrame: Int by LazyGuiControlDelegate("sliderInt", "trails", 30, 1, 2000)
    private var step: Float by LazyGuiControlDelegate("slider", "trails", 1f, 0.2f, 10f)  // px per move
    private var densityCap: Int by LazyGuiControlDelegate("sliderInt", "trails", 20, 1, 500)  // trails through a pixel before agents stop there, about; 500 = no limit
    private var lineWeight: Float by LazyGuiControlDelegate("slider", "trails", 0.8f, 0.1f, 4f)
    private var lineAlpha: Int by LazyGuiControlDelegate("sliderInt", "trails", 12, 1, 255)

    /** Everything that changes where the trails go. */
    private data class Field(
        val octaves: Int, val falloff: Float, val noiseWidth: Float, val noiseHeight: Float,
        val gain: Float, val offset: Float, val wrap: Float, val upward: Boolean, val rotation: Float, val step: Float,
        val densityCap: Int,
        val width: Int, val height: Int,
    )

    /** Settings of one of the originals, found by matching renders to it; the trail counts only match its tone roughly. */
    private class Original(
        val seed: Long, val octaves: Int, val falloff: Float, val noiseWidth: Float, val gain: Float, val offset: Float,
        val upward: Boolean, val trails: Int,
    )

    // only touched in draw(); key events just leave a request
    private val trails = mutableListOf<FloatArray>()  // x, y, x, y...
    private var density = IntArray(0)  // how many of the trails cross each pixel
    private var densityStamp = IntArray(0)  // the last trail to count in each pixel, so it counts once
    private var grownWith: Field? = null
    private var drawnWith: Pair<Float, Int>? = null
    private var drawn = 0  // how many of the trails are on the canvas
    private var canvas: PGraphics? = null

    @Volatile private var newSeedRequested = false
    @Volatile private var svgRequested = false
    @Volatile private var originalRequested: Original? = null

    override fun settings() {
        size(SIZE.width, SIZE.height, P2D)
        smooth(4)
    }

    override fun setup() {
        super.setup()
        initGui()
    }

    override fun reset() {
        newSeedRequested = true
    }

    override fun draw() {
        originalRequested?.let { originalRequested = null; load(it) }
        if (newSeedRequested) {
            newSeedRequested = false
            resetSeed(true)
            grownWith = null
        }
        val field = Field(
            octaves, falloff, noiseWidth, noiseHeight, gain, offset, wrap, upward, rotation, step, densityCap, width, height,
        )
        if (field != grownWith) {
            resetSeed(false)
            noiseDetail(field.octaves, field.falloff)
            trails.clear()
            density = IntArray(width * height)
            densityStamp = IntArray(width * height) { -1 }
            drawnWith = null
            grownWith = field
        }
        val count = trailCount
        if (trails.size > count) {
            // the trails left would be the same, but not the density they leave for new ones: start over
            grownWith = null
            return
        }
        repeat(min(trailsPerFrame, count - trails.size)) {
            trails.add(trail(field, random(widthf), random(heightf)))
        }

        image(updatedCanvas(), 0f, 0f)
        if (svgRequested) {
            svgRequested = false
            exportSvg()
        }
    }

    /** The canvas with any new trails added, redrawn from scratch if the pen or the window changed. */
    private fun updatedCanvas(): PGraphics {
        var pg = canvas
        if (pg == null || pg.width != width || pg.height != height) {
            // java2d strokes a whole path at once, so a trail's alpha doesn't double up at its joints
            pg = createGraphics(width, height, JAVA2D)
            canvas = pg
            drawnWith = null
        }
        val pen = lineWeight to lineAlpha
        if (pen == drawnWith && drawn == trails.size) return pg
        pg.beginDraw()
        pg.hint(ENABLE_STROKE_PURE)
        if (pen != drawnWith) {
            pg.background(255)
            drawn = 0
            drawnWith = pen
        }
        drawTrails(pg, drawn)
        pg.endDraw()
        drawn = trails.size
        return pg
    }

    private fun drawTrails(pg: PGraphics, from: Int) {
        pg.noFill()
        pg.stroke(0f, lineAlpha.toFloat())
        pg.strokeWeight(lineWeight)
        for (i in from until trails.size) {
            val t = trails[i]
            if (t.size < 4) continue
            pg.beginShape()
            for (k in t.indices step 2) pg.vertex(t[k], t[k + 1])
            pg.endShape()
        }
    }

    /** The trails as an SVG, one path each. */
    private fun exportSvg() {
        val file = makeSketchFilename("%s_####.svg")
        val svg = createGraphics(width, height, SVG, file)
        svg.beginDraw()
        drawTrails(svg, 0)
        svg.endDraw()
        svg.dispose()
        println(file)
    }

    private fun heading(f: Field, x: Float, y: Float): Float {
        val a = (f.gain * noise(x / f.noiseWidth, y / f.noiseHeight) + f.offset).mod(f.wrap)
        return (if (f.upward) a - f.wrap else a) + radians(f.rotation)
    }

    /**
     * The walk of an agent from [x0], [y0] until it leaves the canvas (or goes round in circles for too
     * long), or reaches a pixel that already has its share of trails through it: about
     * [Field.densityCap], 0.4-1.6 of it for each agent. Where trails converge they would otherwise
     * run on side by side and build up hard black lines; this way the agents drop out one by one and
     * leave a soft fringe of line ends instead.
     */
    private fun trail(f: Field, x0: Float, y0: Float): FloatArray {
        val maxSteps = (3 * (f.width + f.height) / f.step).toInt()
        val pts = FloatArray(2 * (maxSteps + 1))
        val cap = if (f.densityCap >= 500) Int.MAX_VALUE else max(1, (f.densityCap * random(0.4f, 1.6f)).toInt())
        val id = trails.size
        var x = x0
        var y = y0
        var n = 0
        while (n <= maxSteps) {
            pts[2 * n] = x
            pts[2 * n + 1] = y
            n++
            if (x < 0 || x >= f.width || y < 0 || y >= f.height) break
            val cell = y.toInt() * f.width + x.toInt()
            if (densityStamp[cell] != id) {
                if (density[cell] >= cap) break
                density[cell]++
                densityStamp[cell] = id
            }
            val a = heading(f, x, y)
            x += f.step * cos(a)
            y += f.step * sin(a)
        }
        return simplify(pts, n, 0.1f)
    }

    /** Douglas-Peucker: the first [n] points of [pts], less those within [tolerance] px of the line without them. */
    private fun simplify(pts: FloatArray, n: Int, tolerance: Float): FloatArray {
        if (n < 3) return pts.copyOf(2 * n)
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = ArrayDeque(listOf(0 to n - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            val dx = pts[2 * b] - pts[2 * a]
            val dy = pts[2 * b + 1] - pts[2 * a + 1]
            val len2 = max(dx * dx + dy * dy, 1e-9f)
            var worst = tolerance * tolerance
            var at = -1
            for (i in a + 1 until b) {
                val px = pts[2 * i] - pts[2 * a]
                val py = pts[2 * i + 1] - pts[2 * a + 1]
                val u = constrain((px * dx + py * dy) / len2, 0f, 1f)
                val d = sq(px - u * dx) + sq(py - u * dy)
                if (d > worst) { worst = d; at = i }
            }
            if (at < 0) continue
            keep[at] = true
            stack.addLast(a to at)
            stack.addLast(at to b)
        }
        val out = FloatArray(2 * keep.count { it })
        var q = 0
        for (i in 0 until n) if (keep[i]) { out[q++] = pts[2 * i]; out[q++] = pts[2 * i + 1] }
        return out
    }

    private fun load(o: Original) {
        seed = o.seed
        octaves = o.octaves
        falloff = o.falloff
        noiseWidth = o.noiseWidth
        noiseHeight = 800f
        gain = o.gain
        offset = o.offset
        wrap = 1f
        upward = o.upward
        rotation = 0f
        trailCount = o.trails
        grownWith = null
    }

    override fun keyTyped(event: KeyEvent) {
        when (event.key) {
            in '1'..'3' -> originalRequested = ORIGINALS[event.key - '1']
            // not through exportNextFrameSvg: while looping, post() clears it before the next frame sees it
            'R' -> { svgRequested = true; redraw(); return }
        }
        super.keyTyped(event)
    }

    companion object {
        val SIZE = Size(1200, 800)

        // 2 and 3 were 800 x 800: in a wider window the left 800 px are the original, the rest carries on
        private val ORIGINALS = listOf(
            Original(96955, 3, 0.5f, 1200f, 4 * PI, 0f, false, 9000),  // 2017-01-07_153520
            Original(21925, 2, 0.61f, 800f, 6.9f, 0.1f, true, 28000),  // 2017-01-07_153126
            Original(65608, 2, 0.36f, 800f, 7f, 0f, true, 14000),  // 2017-01-07_152922
        )
    }
}

fun main() {
    PApplet.runSketch(arrayOf("lines.DunesRE"), null)
}
