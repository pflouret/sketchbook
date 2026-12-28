package growth

import p5.PaperSize
import p5.ProcessingAppK
import processing.core.PApplet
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
 * Keys: `x` new shape, `p` pause, `m` switch force model, `s` split every long edge once, `d` show the
 * vertices, `f` fill (screen only), `R` or `L` SVG with a layer for the outline and one for the vertices, if shown.
 */
class SpringEmbedder : ProcessingAppK() {
    /** [jitter] is how far, at most, a new vertex lands from the middle of the edge it splits. */
    private enum class Model(val repulsionRadius: Float, val jitter: Float) {
        EAMES(30f, 1f),
        FRUCHTERMAN_REINGOLD(18f, 0.3f),
    }

    // only touched in draw(); key events just leave a request
    private val vertices = mutableListOf<TVertex>()
    private var temperature = 1f  // the furthest a vertex can move in a step, times two; fruchterman-reingold only

    private val constrainToSheet = false

    @Volatile private var model = Model.EAMES
    @Volatile private var drawPoints = false
    @Volatile private var fillShape = false
    @Volatile private var resetRequested = true
    @Volatile private var splitRequested = false
    @Volatile private var svgRequested = false

    override fun settings() {
        size(SIZE.width, SIZE.height)
    }

    override fun setup() {
        super.setup()
        noiseDetail(6, 0.45f)
    }

    override fun reset() {
        resetRequested = true
    }

    override fun draw() {
        if (resetRequested) {
            resetRequested = false
            startLoop()
        }
        if (splitRequested) {
            splitRequested = false
            split(force = true)
        }

        background(255)
        stroke(0)
        strokeWeight(STROKE)
        if (fillShape) fill(0, 230f) else noFill()
        withPush {
            translate(w2, h2)
            scale(SCALE)
            drawOutline()
            if (drawPoints) drawPoints()
        }
        if (svgRequested) {
            svgRequested = false
            exportSvg()
        }

        if (isLooping) step()
    }

    /** Back to a small diamond in the middle of the sheet, with a new seed. */
    private fun startLoop() {
        resetSeed(true)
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

    private fun step() {
        when (model) {
            Model.EAMES -> eames()
            Model.FRUCHTERMAN_REINGOLD -> {
                if (temperature <= 0) return
                fruchtermanReingold()
                temperature -= 0.0001f
            }
        }
        split(force = false)
    }

    private fun eames() {
        fun spring(a: TVertex, b: TVertex) = PVector.sub(b, a).withMag(log(a.dist(b) / 15))
        val deltas = deltas { a ->
            val attraction = spring(a, a.prev!!).add(spring(a, a.next!!))
            val repulsion = repulsion(a) { d -> 1 / sqrt(d) }
            attraction.mult(0.15f).add(repulsion.mult(0.75f))
        }
        vertices.forEachIndexed { i, a ->
            val b = PVector.add(a, deltas[i])
            if (!constrainToSheet || (abs(b.x) < reachX && abs(b.y) < reachY)) a.set(b)
        }
    }

    private fun fruchtermanReingold() {
        val areaPerVertex = widthf * heightf / vertices.size
        fun spring(a: TVertex, b: TVertex) = PVector.sub(b, a).let { it.withMag(it.magSq() / sqrt(areaPerVertex)) }
        val deltas = deltas { a ->
            spring(a, a.prev!!).add(spring(a, a.next!!)).add(repulsion(a) { d -> areaPerVertex / d })
        }
        vertices.forEachIndexed { i, a ->
            a.add(deltas[i].let { it.withMag(0.5f * min(it.mag(), temperature)) })
            if (constrainToSheet) a.set(constrain(a.x, -reachX, reachX), constrain(a.y, -reachY, reachY))
        }
    }

    /** The move [force] gives each vertex, in the order of [vertices], all worked out before any of them moves. */
    private fun deltas(force: (TVertex) -> PVector): List<PVector> =
        vertices.parallelStream().map(force).collect(Collectors.toList())

    /** The push on [a] from every vertex nearby but its neighbours, each [strength] of the distance to it. */
    private fun repulsion(a: TVertex, strength: (Float) -> Float): PVector {
        val sum = PVector()
        for (b in vertices) {
            if (b === a || b === a.prev || b === a.next) continue
            val dx = a.x - b.x
            val dy = a.y - b.y
            val d = sqrt(dx * dx + dy * dy)
            if (d == 0f || d >= model.repulsionRadius) continue
            val k = strength(d) / d
            sum.add(dx * k, dy * k)
        }
        return sum
    }

    /** Splits the edges longer than [SPLIT_DISTANCE]: all of them with [force], else at random, more often where the noise is high. */
    private fun split(force: Boolean) {
        val jitter = model.jitter
        vertices.addAll(vertices.mapNotNull { v ->
            val next = v.next!!
            if ((force || prob(0.17f * noise(v.x * NOISE_SCALE))) && v.dist(next) > SPLIT_DISTANCE) {
                TVertex((v.x + next.x) / 2 + random(-jitter, jitter), (v.y + next.y) / 2 + random(-jitter, jitter))
                    .also { v.setBefore(it) }
            } else {
                null
            }
        })
    }

    /** Like setMag, but a vector of length 0 stays that way whatever [len] is, infinite included. */
    private fun PVector.withMag(len: Float): PVector = mag().let { if (it > 0) mult(len / it) else this }

    // how far from the middle a vertex can go with constrainToSheet
    private val reachX get() = w2 / SCALE - PADDING
    private val reachY get() = h2 / SCALE - PADDING

    // ---- drawing

    /** The vertices in the order they come along the loop, unlike [vertices], where new ones go last. */
    private fun loopVertices(): List<TVertex> {
        val first = vertices.first()
        return generateSequence(first) { v -> v.next.takeIf { it !== first } }.toList()
    }

    private fun drawOutline() {
        val loop = loopVertices()
        withShape {
            for (i in -1..loop.size + 1) curveVertex(loop[i.mod(loop.size)])
        }
    }

    private fun drawPoints() {
        withPush {
            strokeWeight(POINT_SIZE)
            vertices.forEach(::point)
        }
    }

    /** The shape as strokes at the sheet's real size, with an Inkscape layer for the outline and one for the vertices, if shown. */
    private fun exportSvg() {
        fun f(v: Float) = String.format(Locale.ROOT, "%.2f", v)
        fun mm(px: Int) = f(px / 96f * 25.4f)
        fun xy(x: Float, y: Float) = "${f(x * SCALE + w2)} ${f(y * SCALE + h2)}"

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
        if (drawPoints) {
            layers.add("vertices" to loop.joinToString("") {
                "<circle cx=\"${f(it.x * SCALE + w2)}\" cy=\"${f(it.y * SCALE + h2)}\" r=\"${f(POINT_SIZE * SCALE / 2)}\"/>\n"
            })
        }

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            .append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:inkscape=\"http://www.inkscape.org/namespaces/inkscape\" ")
            .append("width=\"${mm(width)}mm\" height=\"${mm(height)}mm\" viewBox=\"0 0 $width $height\">\n")
        layers.forEachIndexed { i, (name, marks) ->
            sb.append("<g inkscape:groupmode=\"layer\" inkscape:label=\"${i + 1} $name\" id=\"layer${i + 1}\" ")
                .append("style=\"fill:none;stroke:#000000;stroke-width:${f(STROKE * SCALE)};stroke-linecap:round;stroke-linejoin:round\">\n")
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
            'm' -> model = Model.entries[(model.ordinal + 1) % Model.entries.size].also { println(it) }
            's' -> splitRequested = true
            'd' -> drawPoints = !drawPoints
            'f' -> fillShape = !fillShape
        }
        super.keyTyped(event)
    }

    companion object {
        val SIZE = PaperSize.US_LETTER.landscape()  // 279 x 216 mm, just inside the axidraw v3's 300 x 218

        // the growth's own units are half a px; the rest are in those
        const val SCALE = 0.5f
        const val START_RADIUS = 10f
        const val SPLIT_DISTANCE = 7f
        const val NOISE_SCALE = 0.01f
        const val PADDING = 15f  // from the edge of the sheet, with constrainToSheet
        const val STROKE = 2f
        const val POINT_SIZE = 6f
    }
}

fun main() {
    PApplet.runSketch(arrayOf("growth.SpringEmbedder"), null)
}
