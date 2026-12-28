package growth

import gui.LazyGuiControlDelegate
import p5.PaperSize
import p5.ProcessingAppK
import processing.core.PApplet
import processing.core.PGraphics
import processing.core.PVector
import processing.event.KeyEvent
import java.io.File
import java.util.Locale
import java.util.stream.Collectors

/**
 * A closed loop of vertices grown as a spring embedder: neighbors along the loop pull on each other,
 * vertices that come close push each other away, and long edges keep splitting, so the loop has to fold.
 * The two force models are from https://arxiv.org/abs/1201.3011
 *
 * Every control can be changed while it grows; "regrow" starts over from the same seed with the new values.
 * Lengths are in the growth's own units, which "zoom" turns into px, unless they say px.
 *
 * Keys: `x` new shape, `p` pause, `m` switch force model, `s` split every long edge once, `v` show the
 * vertices, `f` fill (screen only), `R` or `L` SVG with a layer for the outline and one for the vertices, if shown.
 */
class SpringEmbedder : ProcessingAppK() {
    private var newShape: Boolean by LazyGuiControlDelegate("button")
    private var regrow: Boolean by LazyGuiControlDelegate("button")  // from the same seed
    private var splitAll: Boolean by LazyGuiControlDelegate("button")  // every long edge, once
    private var exportSvg: Boolean by LazyGuiControlDelegate("button")

    private var stepsPerFrame: Int by LazyGuiControlDelegate("sliderInt", "growth", 1, 1, 10)
    private var maxVertices: Int by LazyGuiControlDelegate("sliderInt", "growth", 20000, 100, 60000)  // no more splits after this many
    private var splitLength: Float by LazyGuiControlDelegate("slider", "growth", 7f, 1f, 30f)  // only edges longer than this split
    private var splitRate: Float by LazyGuiControlDelegate("slider", "growth", 0.17f, 0f, 1f)  // chance of a split per step where the noise is highest
    private var noiseSize: Float by LazyGuiControlDelegate("slider", "growth", 100f, 5f, 1000f)  // of the bands, across the sheet, that split more or less
    private var keepOnSheet: Boolean by LazyGuiControlDelegate("toggle", "growth", false)
    private var margin: Float by LazyGuiControlDelegate("slider", "growth", 7.5f, 0f, 200f)  // px, with keepOnSheet

    private val eames = Eames()
    private val fruchtermanReingold = FruchtermanReingold()

    private var zoom: Float by LazyGuiControlDelegate("slider", "view", 0.5f, 0.1f, 3f)
    private var penWidth: Float by LazyGuiControlDelegate("slider", "view", 1f, 0.2f, 4f)  // px; 1.13 = 0.3 mm
    private var showVertices: Boolean by LazyGuiControlDelegate("toggle", "view", false)
    private var vertexSize: Float by LazyGuiControlDelegate("slider", "view", 3f, 0.5f, 10f)  // px
    private var fill: Boolean by LazyGuiControlDelegate("toggle", "view", false)  // screen only

    /** What the force models have in common. [jitter] is how far, at most, a new vertex lands from the middle of the edge it splits. */
    private interface Model {
        val repulsionRadius: Float
        val jitter: Float
    }

    private class Eames : Model {
        var attraction: Float by LazyGuiControlDelegate("slider", EAMES, 0.15f, 0f, 1f)
        var restLength: Float by LazyGuiControlDelegate("slider", EAMES, 15f, 2f, 60f)  // neighbors closer than this push instead of pull
        var repulsion: Float by LazyGuiControlDelegate("slider", EAMES, 0.75f, 0f, 3f)
        override var repulsionRadius: Float by LazyGuiControlDelegate("slider", EAMES, 30f, 5f, 100f)
        override var jitter: Float by LazyGuiControlDelegate("slider", EAMES, 1f, 0f, 5f)
    }

    private class FruchtermanReingold : Model {
        var spread: Float by LazyGuiControlDelegate("slider", FRUCHTERMAN_REINGOLD, 1f, 0.01f, 5f)  // more = weaker pull and stronger push
        var coolingSteps: Int by LazyGuiControlDelegate("sliderInt", FRUCHTERMAN_REINGOLD, 10000, 100, 50000)  // until nothing moves
        override var repulsionRadius: Float by LazyGuiControlDelegate("slider", FRUCHTERMAN_REINGOLD, 18f, 5f, 100f)
        override var jitter: Float by LazyGuiControlDelegate("slider", FRUCHTERMAN_REINGOLD, 0.3f, 0f, 5f)
    }

    // only touched in draw(); key events just leave a request
    private val vertices = mutableListOf<TVertex>()
    private var temperature = 1f  // the furthest a vertex can move in a step, times two; fruchterman-reingold only
    private var canvas: PGraphics? = null

    @Volatile private var newShapeRequested = true
    @Volatile private var splitRequested = false
    @Volatile private var modelSwitchRequested = false
    @Volatile private var svgRequested = false
    @Volatile private var screenshotRequested = false

    override fun settings() {
        size(SIZE.width, SIZE.height, P2D)
        smooth(4)
    }

    override fun setup() {
        super.setup()
        noiseDetail(6, 0.45f)
        initGui()
    }

    override fun reset() {
        newShapeRequested = true
    }

    // opengl only lets draw() save the frame
    override fun screenshot() {
        screenshotRequested = true
    }

    override fun draw() {
        val model = selectedModel()
        // read every button, every frame: a click only shows up once
        val newShape = newShape || newShapeRequested
        val regrow = regrow
        val splitAll = splitAll || splitRequested
        val export = exportSvg || svgRequested
        newShapeRequested = false
        splitRequested = false
        svgRequested = false

        if (newShape || regrow) startLoop(newShape)
        if (splitAll) split(model, force = true)
        image(updatedCanvas(), 0f, 0f)
        if (export) writeSvg()
        if (screenshotRequested) {
            screenshotRequested = false
            super.screenshot()
        }

        if (isLooping) repeat(stepsPerFrame) { step(model) }
    }

    private fun selectedModel(): Model {
        var name = gui.radio("model", MODELS, EAMES)
        if (modelSwitchRequested) {
            modelSwitchRequested = false
            name = MODELS[(MODELS.indexOf(name) + 1) % MODELS.size]
            gui.radioSet("model", name)
        }
        return if (name == EAMES) eames else fruchtermanReingold
    }

    /** Back to a small diamond in the middle of the sheet. */
    private fun startLoop(newSeed: Boolean) {
        resetSeed(newSeed)
        temperature = 1f
        vertices.clear()
        for ((x, y) in listOf(1 to 0, 0 to 1, -1 to 0, 0 to -1)) {
            vertices.add(TVertex(x * START_RADIUS, y * START_RADIUS))
        }
        vertices.forEachIndexed { i, v ->
            v.next = vertices[(i + 1) % vertices.size]
            v.next!!.prev = v
        }
    }

    // ---- growth

    private fun step(model: Model) {
        when (model) {
            is Eames -> moveEames(model)
            is FruchtermanReingold -> {
                if (temperature <= 0) return
                moveFruchtermanReingold(model)
                temperature -= 1f / model.coolingSteps
            }
        }
        split(model, force = false)
    }

    private fun moveEames(model: Eames) {
        // read once: asking the gui is slow, and the forces are worked out on several threads
        val restLength = model.restLength
        val pull = model.attraction
        val push = model.repulsion
        val near = Nearby(model.repulsionRadius)
        fun spring(a: TVertex, b: TVertex) = PVector.sub(b, a).withMag(log(a.dist(b) / restLength))
        val deltas = deltas { a ->
            val attraction = spring(a, a.prev!!).add(spring(a, a.next!!))
            val repulsion = near.repulsion(a) { d -> 1 / sqrt(d) }
            attraction.mult(pull).add(repulsion.mult(push))
        }
        val sheet = sheet()
        vertices.forEachIndexed { i, a ->
            val b = PVector.add(a, deltas[i])
            if (sheet == null || sheet.contains(b)) a.set(b)
            else if (!sheet.contains(a)) a.set(sheet.nearest(a))  // it was already off when keepOnSheet was turned on
        }
    }

    private fun moveFruchtermanReingold(model: FruchtermanReingold) {
        val areaPerVertex = model.spread * widthf * heightf / vertices.size
        val near = Nearby(model.repulsionRadius)
        fun spring(a: TVertex, b: TVertex) = PVector.sub(b, a).let { it.withMag(it.magSq() / sqrt(areaPerVertex)) }
        val deltas = deltas { a ->
            spring(a, a.prev!!).add(spring(a, a.next!!)).add(near.repulsion(a) { d -> areaPerVertex / d })
        }
        val sheet = sheet()
        vertices.forEachIndexed { i, a ->
            a.add(deltas[i].let { it.withMag(0.5f * min(it.mag(), temperature)) })
            if (sheet != null) a.set(sheet.nearest(a))
        }
    }

    /** The move [force] gives each vertex, in the order of [vertices], all worked out before any of them moves. */
    private fun deltas(force: (TVertex) -> PVector): List<PVector> =
        vertices.parallelStream().map(force).collect(Collectors.toList())

    /** The [vertices] where they are now, on a grid, to find the ones within [radius] of another without going through them all. */
    private inner class Nearby(private val radius: Float) {
        private val left = vertices.minOf { it.x }
        private val top = vertices.minOf { it.y }
        private val extent = max(vertices.maxOf { it.x } - left, vertices.maxOf { it.y } - top)
        private val cell = max(radius, extent / 500)
        private val side = floor(extent / cell) + 1
        private val first = IntArray(side * side) { -1 }  // in each cell, and for each vertex the next one in its cell
        private val next = IntArray(vertices.size)

        init {
            vertices.forEachIndexed { i, v ->
                val c = row(v) * side + column(v)
                next[i] = first[c]
                first[c] = i
            }
        }

        private fun column(v: TVertex) = min(floor((v.x - left) / cell), side - 1)
        private fun row(v: TVertex) = min(floor((v.y - top) / cell), side - 1)

        /** The push on [a] from every vertex nearby but its neighbors, each [strength] of the distance to it. */
        fun repulsion(a: TVertex, strength: (Float) -> Float): PVector {
            val sum = PVector()
            for (r in max(row(a) - 1, 0)..min(row(a) + 1, side - 1)) for (c in max(column(a) - 1, 0)..min(column(a) + 1, side - 1)) {
                var i = first[r * side + c]
                while (i >= 0) {
                    val b = vertices[i]
                    i = next[i]
                    if (b === a || b === a.prev || b === a.next) continue
                    val dx = a.x - b.x
                    val dy = a.y - b.y
                    val d = sqrt(dx * dx + dy * dy)
                    if (d == 0f || d >= radius) continue
                    val k = strength(d) / d
                    sum.add(dx * k, dy * k)
                }
            }
            return sum
        }
    }

    /** Splits the edges longer than [splitLength]: all of them with [force], else at random, more often where the noise is high. */
    private fun split(model: Model, force: Boolean) {
        val jitter = model.jitter
        val splitLength = splitLength
        val splitRate = splitRate
        val noiseSize = noiseSize
        var room = maxVertices - vertices.size
        vertices.addAll(vertices.mapNotNull { v ->
            val next = v.next!!
            if (room > 0 && (force || prob(splitRate * noise(v.x / noiseSize))) && v.dist(next) > splitLength) {
                room--
                TVertex((v.x + next.x) / 2 + random(-jitter, jitter), (v.y + next.y) / 2 + random(-jitter, jitter))
                    .also { v.setBefore(it) }
            } else {
                null
            }
        })
    }

    /** Like setMag, but a vector of length 0 stays that way whatever [len] is, infinite included. */
    private fun PVector.withMag(len: Float): PVector = mag().let { if (it > 0) mult(len / it) else this }

    /** Where the vertices can go: up to [x] and [y] from the middle. */
    private class Sheet(val x: Float, val y: Float) {
        fun contains(v: PVector) = abs(v.x) < x && abs(v.y) < y
        fun nearest(v: PVector) = PVector(constrain(v.x, -x, x), constrain(v.y, -y, y))
    }

    private fun sheet(): Sheet? {
        val margin = margin  // read even if it's not needed, or it wouldn't show in the gui
        return if (keepOnSheet) Sheet(max(w2 - margin, 1f) / zoom, max(h2 - margin, 1f) / zoom) else null
    }

    // ---- drawing

    /** The vertices in the order they come along the loop, unlike [vertices], where new ones go last. */
    private fun loopVertices(): List<TVertex> {
        val first = vertices.first()
        return generateSequence(first) { v -> v.next.takeIf { it !== first } }.toList()
    }

    /** The sheet with the shape as it is now. */
    private fun updatedCanvas(): PGraphics {
        val pg = canvas?.takeIf { it.width == width && it.height == height }
            ?: createGraphics(width, height, JAVA2D).also { canvas = it }
        val zoom = zoom
        val vertexSize = vertexSize  // read even if it's not needed, or it wouldn't show in the gui
        pg.beginDraw()
        pg.hint(ENABLE_STROKE_PURE)
        pg.background(255)
        pg.stroke(0)
        pg.strokeWeight(penWidth / zoom)
        if (fill) pg.fill(0, 230f) else pg.noFill()
        pg.translate(w2, h2)
        pg.scale(zoom)
        val loop = loopVertices()
        pg.beginShape()
        for (i in -1..loop.size + 1) loop[i.mod(loop.size)].let { pg.curveVertex(it.x, it.y) }
        pg.endShape()
        if (showVertices) {
            pg.strokeWeight(vertexSize / zoom)
            loop.forEach { pg.point(it.x, it.y) }
        }
        pg.endDraw()
        return pg
    }

    /** The shape as strokes at the sheet's real size, with an Inkscape layer for the outline and one for the vertices, if shown. */
    private fun writeSvg() {
        val zoom = zoom
        fun f(v: Float) = String.format(Locale.ROOT, "%.2f", v)
        fun mm(px: Int) = f(px / 96f * 25.4f)
        fun xy(x: Float, y: Float) = "${f(x * zoom + w2)} ${f(y * zoom + h2)}"

        val loop = loopVertices()
        val outline = StringBuilder("<path d=\"M").append(xy(loop[0].x, loop[0].y))
        for (i in loop.indices) {
            // the curve curveVertex() draws from b to c, as a bézier
            val (a, b, c, d) = List(4) { loop[(i - 1 + it).mod(loop.size)] }
            outline.append(" C").append(xy(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6))
                .append(' ').append(xy(c.x - (d.x - b.x) / 6, c.y - (d.y - b.y) / 6))
                .append(' ').append(xy(c.x, c.y))
        }
        outline.append(" Z\"/>\n")
        val layers = mutableListOf("outline" to outline.toString())
        if (showVertices) {
            val radius = f(vertexSize / 2)
            layers.add("vertices" to loop.joinToString("") {
                "<circle cx=\"${f(it.x * zoom + w2)}\" cy=\"${f(it.y * zoom + h2)}\" r=\"$radius\"/>\n"
            })
        }

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            .append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" ")
            .append("width=\"${mm(width)}mm\" height=\"${mm(height)}mm\" viewBox=\"0 0 $width $height\">\n")
        layers.forEachIndexed { i, (name, marks) ->
            sb.append("<g inkscape:groupmode=\"layer\" inkscape:label=\"${i + 1} $name\" id=\"layer${i + 1}\" ")
                .append("style=\"fill:none;stroke:#000000;stroke-width:${f(penWidth)};stroke-linecap:round;stroke-linejoin:round\">\n")
                .append("<g id=\"$name\">\n").append(marks).append("</g>\n</g>\n")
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
            'm' -> modelSwitchRequested = true
            's' -> splitRequested = true
            // not d: lazygui closes its windows with it
            'v' -> showVertices = !showVertices
            'f' -> fill = !fill
        }
        super.keyTyped(event)
    }

    companion object {
        val SIZE = PaperSize.US_LETTER.landscape()  // 279 x 216 mm, just inside the axidraw v3's 300 x 218

        const val START_RADIUS = 10f

        // the force models, by the names of their folders
        const val EAMES = "eames"
        const val FRUCHTERMAN_REINGOLD = "fruchterman-reingold"
        val MODELS = listOf(EAMES, FRUCHTERMAN_REINGOLD)
    }
}

fun main() {
    PApplet.runSketch(arrayOf("growth.SpringEmbedder"), null)
}
