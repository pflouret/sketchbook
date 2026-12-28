package growth

import gui.LazyGuiControlDelegate
import p5.PaperSize
import p5.ProcessingAppK
import processing.core.PApplet
import processing.core.PGraphics
import processing.event.KeyEvent
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

/**
 * Viscous fingering: air pushed into the middle of a drop of honey between two glass plates. The
 * edge of the bubble is unstable, so it breaks into fingers that widen, split at their tips and
 * shade each other, with thin fjords of honey left standing between them. [HeleShawCell] is the
 * physics; this grows one, keeps every step of it, and draws the outlines.
 *
 * Changing anything in "cell" starts over from the same seed. "view" picks what is drawn of the
 * growth so far. See heleshaw-context.md.
 */
class HeleShaw : ProcessingAppK() {
    private var fingers: Int by LazyGuiControlDelegate("sliderInt", "cell", 13, 3, 24)  // in the first split, about; more = thinner everywhere
    private var unevenness: Float by LazyGuiControlDelegate("slider", "cell", 0.04f, 0f, 0.25f)  // of the gap between the plates: more = more splits and side lobes
    private var grain: Float by LazyGuiControlDelegate("slider", "cell", 30f, 8f, 150f)  // px, size of the uneven patches
    private var dropWobble: Float by LazyGuiControlDelegate("slider", "cell", 0.02f, 0f, 0.8f)  // how far from round the drop is
    private var rim: Float by LazyGuiControlDelegate("slider", "cell", 0.1f, 0.03f, 0.6f)  // growth stops when the honey is this thin somewhere, share of the drop's radius
    private var step: Float by LazyGuiControlDelegate("slider", "cell", 2.5f, 0.5f, 5f)  // px the fastest finger moves per step

    private var dropSize: Float by LazyGuiControlDelegate("slider", "view", 0.9f, 0.3f, 0.97f)  // share of the sheet the drop fills, at any age
    private var age: Float by LazyGuiControlDelegate("slider", "view", 1f, 0f, 1f)  // which moment of the growth to show, 1 = the latest
    private var dropOutline: Boolean by LazyGuiControlDelegate("toggle", "view", true)
    private var stages: Int by LazyGuiControlDelegate("sliderInt", "view", 0, 0, 30)  // earlier outlines of the air inside the last one
    private var stageGap: Float by LazyGuiControlDelegate("slider", "view", 2.5f, 0f, 12f)  // px, earlier outlines break off where they'd run closer than this to a later one
    private var penWidth: Float by LazyGuiControlDelegate("slider", "view", 1.13f, 0.2f, 4f)  // px; 1.13 = 0.3 mm

    /** Everything that changes the growth. */
    private data class Cell(
        val fingers: Int, val unevenness: Float, val grain: Float, val dropWobble: Float, val rim: Float, val step: Float,
    )

    /** One moment of the growth: the two outlines, closed, x, y, x, y... round the inlet at 0, 0. */
    private class Moment(val air: FloatArray, val drop: FloatArray, val last: Boolean) {
        val size = sqrt(abs(area(air).toFloat()))
    }

    /** The growth of one seed and [Cell]: only [next] runs off the animation thread, one step at a time. */
    private class Growth(val sim: HeleShawCell, val moments: MutableList<Moment>) {
        var next: Future<Moment?>? = null
        var done = false
    }

    /** What to draw, one entry per layer, each a list of lines. */
    private class Layer(val name: String, val lines: List<Line>)
    private class Line(val pts: FloatArray, val closed: Boolean)

    /** What the current [layers] were made from. */
    private data class View(
        val moment: Moment, val dropSize: Float, val dropOutline: Boolean, val stages: Int, val stageGap: Float, val width: Int, val height: Int,
    )

    // only touched in draw(); key events just leave a request
    private var growth: Growth? = null
    private var grownWith: Cell? = null
    private var layers = listOf<Layer>()
    private var layersFor: View? = null
    private var canvas: PGraphics? = null
    private var canvasFor: Pair<List<Layer>, Float>? = null

    @Volatile private var newSeedRequested = false
    @Volatile private var svgRequested = false

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "heleshaw").apply { isDaemon = true } }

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
        if (newSeedRequested) {
            newSeedRequested = false
            resetSeed(true)
            grownWith = null
        }
        val cell = Cell(fingers, unevenness, grain, dropWobble, rim, step)
        val growth = growth.takeIf { cell == grownWith } ?: start(cell).also { growth = it; grownWith = cell }
        grow(growth, cell)
        updateLayers(growth)

        if (exportNextFrameSvg) {
            drawLayers(g)  // recording the frame as SVG: the lines themselves, not the cached image
        } else {
            image(updatedCanvas(), 0f, 0f)
        }
        if (svgRequested) {
            svgRequested = false
            exportSvg()
        }
    }

    private fun start(c: Cell): Growth {
        resetSeed(false)
        val drop = blob(DROP_RADIUS, c.dropWobble, 6, 160) { 1f / it }
        val air = blob(DROP_RADIUS * INLET, 0.01f, 16, 64) { 1f }
        // the wave that grows fastest round a bubble of radius r has n waves, 3n² - 1 = r / (2π tension)
        val tension = FIRST_SPLIT * DROP_RADIUS / (TWO_PI * (3 * sq(c.fingers.toFloat()) - 1))
        val lattice = Array(LATTICE) { FloatArray(LATTICE) { randomGaussian() } }
        val sim = HeleShawCell(air, drop, tension.toDouble(), c.step.toDouble()) { x, y ->
            max(0.2f, 1 + c.unevenness * valueNoise(lattice, x.toFloat() / c.grain, y.toFloat() / c.grain)).toDouble()
        }
        return Growth(sim, mutableListOf(Moment(air, drop, false)))
    }

    /** Takes in the step the worker has finished, if it has, and sets it off on the next one unless paused. */
    private fun grow(growth: Growth, cell: Cell) {
        growth.next?.let {
            if (!it.isDone) return
            growth.next = null
            val moment = it.get()
            if (moment == null) println("heleshaw: the growth broke down, stopped at the last good step")
            else growth.moments.add(moment)
            growth.done = moment == null || moment.last
        }
        if (!growth.done && isLooping) growth.next = worker.submit<Moment?> { moment(growth.sim, cell) }
    }

    /** One step of [sim], or null if it went wrong. */
    private fun moment(sim: HeleShawCell, c: Cell): Moment? {
        sim.advance()
        val air = sim.airOutline()
        val drop = sim.dropOutline()
        if (!(air + drop).all { it.isFinite() }) return null
        return Moment(air, drop, sim.gap() < c.rim * DROP_RADIUS)
    }

    /**
     * A closed outline round 0, 0: a circle with [waves] - 1 waves of random sizes round it, about [wobble]
     * times the radius times [falloff] of the wave number. However large, they never reach the middle.
     */
    private fun blob(radius: Float, wobble: Float, waves: Int, points: Int, falloff: (Int) -> Float): FloatArray {
        val a = FloatArray(waves + 1) { if (it < 2) 0f else randomGaussian() * falloff(it) }
        val b = FloatArray(waves + 1) { if (it < 2) 0f else randomGaussian() * falloff(it) }
        val out = FloatArray(2 * points)
        for (i in 0 until points) {
            val t = TWO_PI * i / points
            var s = 0f
            for (k in 2..waves) s += a[k] * cos(k * t) + b[k] * sin(k * t)
            val r = radius * exp(wobble * s)
            out[2 * i] = r * cos(t)
            out[2 * i + 1] = r * sin(t)
        }
        return out
    }

    /** Smooth noise through the values of [lattice], repeating past its edges. Unlike noise(), safe on the worker. */
    private fun valueNoise(lattice: Array<FloatArray>, x: Float, y: Float): Float {
        val i = kotlin.math.floor(x).toInt()
        val j = kotlin.math.floor(y).toInt()
        val u = (x - i).let { it * it * (3 - 2 * it) }
        val v = (y - j).let { it * it * (3 - 2 * it) }
        fun at(a: Int, b: Int) = lattice[a.mod(LATTICE)][b.mod(LATTICE)]
        return (at(i, j) * (1 - u) + at(i + 1, j) * u) * (1 - v) + (at(i, j + 1) * (1 - u) + at(i + 1, j + 1) * u) * v
    }

    // ---- drawing

    private fun updateLayers(growth: Growth) {
        val moments = growth.moments
        val shown = (age * (moments.size - 1)).roundToInt().coerceIn(moments.indices)
        val view = View(moments[shown], dropSize, dropOutline, stages, stageGap, width, height)
        if (view == layersFor) return
        val drop = moments[shown].drop
        // the drop swells as air comes in: fitted to the sheet at every age, it can't outgrow it
        val reachX = drop.indices.filter { it % 2 == 0 }.maxOf { abs(drop[it]) }
        val reachY = drop.indices.filter { it % 2 == 1 }.maxOf { abs(drop[it]) }
        val scale = dropSize * min(w2 / reachX, h2 / reachY)
        val onSheet = { pts: FloatArray -> FloatArray(pts.size) { pts[it] * scale + if (it % 2 == 0) w2 else h2 } }
        val air = Line(smoothed(onSheet(moments[shown].air)), true)
        val earlier = stageLines(moments.subList(0, shown), moments[shown].size, view, air, onSheet)
        layers = listOfNotNull(
            Layer("drop", listOf(Line(smoothed(onSheet(drop)), true))).takeIf { view.dropOutline },
            Layer("air", listOf(air)),
        ) + earlier.mapIndexed { i, lines -> Layer("stage-%02d".format(i + 1), lines) }
        layersFor = view
    }

    /**
     * The earlier outlines, oldest first, evenly spaced by the size of the bubble. Fjord walls hardly
     * move once the fingers are past them, so the outlines run together there; to keep the pen from
     * going over the same line again and again, only the last one is drawn whole, and each earlier
     * one just where it's at least [View.stageGap] from all the later ones.
     */
    private fun stageLines(moments: List<Moment>, size: Float, view: View, air: Line, onSheet: (FloatArray) -> FloatArray): List<List<Line>> {
        val near = Nearby(max(view.stageGap, 0.01f))
        near.add(air.pts)
        return (view.stages downTo 1).mapNotNull { s ->
            moments.firstOrNull { it.size >= size * s / (view.stages + 1) }
        }.distinct().map { moment ->
            val lines = apart(smoothed(onSheet(moment.air)), near)
            lines.forEach { near.add(it.pts) }
            lines
        }.reversed()
    }

    /** The parts of the closed outline [pts] with nothing in [near] too close, less the odd crumbs. */
    private fun apart(pts: FloatArray, near: Nearby): List<Line> {
        val n = pts.size / 2
        val free = BooleanArray(n) { !near.any(pts[2 * it], pts[2 * it + 1]) }
        if (free.all { it }) return listOf(Line(pts, true))
        val first = free.indexOfFirst { !it }
        val out = mutableListOf<Line>()
        var run = mutableListOf<Float>()
        for (k in first + 1..first + n) {
            val i = k % n
            if (free[i]) {
                run.add(pts[2 * i])
                run.add(pts[2 * i + 1])
            } else {
                if (run.size * DETAIL / 2 >= SHORTEST_LINE) out.add(Line(run.toFloatArray(), false))
                run = mutableListOf()
            }
        }
        return out
    }

    /** Points on a grid, to ask if any is within [distance]. */
    private inner class Nearby(private val distance: Float) {
        private val cell = max(distance, 1f)
        private val cells = HashMap<Pair<Int, Int>, MutableList<Float>>()

        fun add(pts: FloatArray) {
            for (i in pts.indices step 2) cells.getOrPut(key(pts[i], pts[i + 1])) { mutableListOf() }.apply { add(pts[i]); add(pts[i + 1]) }
        }

        fun any(x: Float, y: Float): Boolean {
            val (cx, cy) = key(x, y)
            for (a in cx - 1..cx + 1) for (b in cy - 1..cy + 1) {
                val c = cells[a to b] ?: continue
                for (i in c.indices step 2) if (sq(c[i] - x) + sq(c[i + 1] - y) < distance * distance) return true
            }
            return false
        }

        private fun key(x: Float, y: Float) = floor(x / cell) to floor(y / cell)
    }

    /** The closed outline [pts] as a smooth curve through its points, a point every [DETAIL] px or so. */
    private fun smoothed(pts: FloatArray): FloatArray {
        val n = pts.size / 2
        val out = ArrayList<Float>()
        for (i in 0 until n) {
            val p = IntArray(4) { 2 * ((i + n - 1 + it) % n) }
            val len = FloatArray(3) { max(dist(pts[p[it]], pts[p[it] + 1], pts[p[it + 1]], pts[p[it + 1] + 1]), 1e-4f) }
            val steps = max(1, (len[1] / DETAIL).roundToInt())
            for (s in 0 until steps) {
                val t = s / steps.toFloat()
                for (axis in 0..1) {
                    val (a, b, c, d) = FloatArray(4) { pts[p[it] + axis] }.toList()
                    // Hermite, with the slope at each point from the segments either side of it
                    val m1 = ((b - a) / len[0] * len[1] + (c - b) / len[1] * len[0]) / (len[0] + len[1]) * len[1]
                    val m2 = ((c - b) / len[1] * len[2] + (d - c) / len[2] * len[1]) / (len[1] + len[2]) * len[1]
                    val t2 = t * t
                    val t3 = t2 * t
                    out.add((2 * t3 - 3 * t2 + 1) * b + (t3 - 2 * t2 + t) * m1 + (3 * t2 - 2 * t3) * c + (t3 - t2) * m2)
                }
            }
        }
        return out.toFloatArray()
    }

    /** The sheet, redrawn only when the lines or the pen have changed. */
    private fun updatedCanvas(): PGraphics {
        val pg = canvas?.takeIf { it.width == width && it.height == height }
            ?: createGraphics(width, height, JAVA2D).also { canvas = it; canvasFor = null }
        if (canvasFor?.first === layers && canvasFor?.second == penWidth) return pg
        pg.beginDraw()
        pg.hint(ENABLE_STROKE_PURE)
        drawLayers(pg)
        pg.endDraw()
        canvasFor = layers to penWidth
        return pg
    }

    private fun drawLayers(pg: PGraphics) {
        pg.background(255)
        pg.noFill()
        pg.stroke(0)
        pg.strokeWeight(penWidth)
        for (line in layers.flatMap { it.lines }) {
            pg.beginShape()
            for (k in line.pts.indices step 2) pg.vertex(line.pts[k], line.pts[k + 1])
            if (line.closed) pg.endShape(CLOSE) else pg.endShape()
        }
    }

    /** The lines as an SVG at the sheet's real size, with an Inkscape layer for the drop, the air and each earlier stage. */
    private fun exportSvg() {
        fun f(v: Float) = String.format(Locale.ROOT, "%.2f", v)
        fun mm(px: Int) = f(px / 96f * 25.4f)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            .append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" ")
            .append("width=\"${mm(width)}mm\" height=\"${mm(height)}mm\" viewBox=\"0 0 $width $height\">\n")
        layers.forEachIndexed { i, layer ->
            sb.append("<g inkscape:groupmode=\"layer\" inkscape:label=\"${i + 1} ${layer.name}\" id=\"layer${i + 1}\" ")
                .append("style=\"fill:none;stroke:#000000;stroke-width:${f(penWidth)};stroke-linecap:round;stroke-linejoin:round\">\n")
                .append("<g id=\"${layer.name}\">\n")
            for (line in layer.lines) {
                sb.append("<path d=\"M")
                for (k in line.pts.indices step 2) {
                    if (k > 0) sb.append(" L")
                    sb.append(f(line.pts[k])).append(' ').append(f(line.pts[k + 1]))
                }
                sb.append(if (line.closed) " Z\"/>\n" else "\"/>\n")
            }
            sb.append("</g>\n</g>\n")
        }
        sb.append("</svg>\n")
        val file = makeSketchFilename("%s_####.svg")
        File(file).writeText(sb.toString())
        println(file)
    }

    override fun keyTyped(event: KeyEvent) {
        when (event.key) {
            // R would record the frame without layers
            'R', 'L' -> { svgRequested = true; redraw(); return }
        }
        super.keyTyped(event)
    }

    companion object {
        val SIZE = PaperSize.US_LETTER.landscape()  // 279 x 216 mm, just inside the axidraw v3's 300 x 218

        const val DROP_RADIUS = 290f  // px at the start of the growth, whatever size it's drawn at
        const val INLET = 0.033f  // the bubble's radius at the start, share of the drop's
        const val FIRST_SPLIT = 0.15f  // and when it has the number of fingers asked for
        const val LATTICE = 64
        const val DETAIL = 1.5f  // px between points of a drawn line
        const val SHORTEST_LINE = 12f  // px, of an earlier stage's broken outline
    }
}

fun main() {
    PApplet.runSketch(arrayOf("growth.HeleShaw"), null)
}
