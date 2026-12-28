package growth

import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Air pushed into a flat drop of a thick liquid between two glass plates (a Hele-Shaw cell).
 *
 * The liquid flows down the pressure gradient (Darcy's law, u = -∇p) and doesn't compress, so ∇²p = 0
 * in it. Along both of its edges p is the pressure of the air there plus surface tension times
 * curvature. The air comes in at a steady rate.
 *
 * With p harmonic, only the edges need solving for (a boundary integral). The unknowns are q = ∂p/∂n
 * at every node of the two outlines and the pressure of the injected air, and an edge moves at -q
 * along its normal. So the outlines are the simulation, with no grid behind them to leave a mark on
 * the shapes or to trace afterwards.
 *
 * Surface tension makes that stiff: explicit steps would have to be tiny. Instead the pressure uses
 * the curvature at the end of the step, linearised in q, inside the same linear system.
 *
 * No Processing in here, so that it can run on a worker thread. Lengths are px.
 *
 * @param air first outline of the bubble, x, y, x, y...
 * @param drop first outline of the liquid
 * @param tension surface tension, for air coming in at 1 px² per unit of time
 * @param mobility how easily the liquid moves at x, y; about 1. The unevenness is what splits fingers.
 */
class HeleShawCell(
    air: FloatArray, drop: FloatArray, private val tension: Double, private val step: Double,
    private val mobility: (Double, Double) -> Double,
) {
    /** A closed outline with the liquid on its left (going round, y up): the drop anticlockwise, the air clockwise. */
    private class Outline(var x: DoubleArray, var y: DoubleArray) {
        val size get() = x.size
    }

    private val air = outline(air, false)
    private val drop = outline(drop, true)
    private var speed = 0.0  // of the fastest node in the last step

    fun airOutline() = flat(air)
    fun dropOutline() = flat(drop)

    /** Moves both edges on, the fastest point by about [step] px, less while the bubble is small. */
    fun advance() {
        val radius = sqrt(abs(area(airOutline())) / PI)  // of a round bubble as big
        remesh(air, min(MIN_SPACING, 0.3 * SMALL_BUBBLE_SPACING * radius), min(AIR_SPACING, SMALL_BUBBLE_SPACING * radius))
        remesh(drop, MIN_SPACING, DROP_SPACING)
        val na = air.size
        val n = na + drop.size
        // lengths scaled to well under 1, where a log kernel would turn singular
        val unit = drop.x.max() - drop.x.min() + drop.y.max() - drop.y.min()
        val x = DoubleArray(n) { (if (it < na) air.x[it] else drop.x[it - na]) / unit }
        val y = DoubleArray(n) { (if (it < na) air.y[it] else drop.y[it - na]) / unit }
        val next = IntArray(n) { if (it == na - 1) 0 else if (it == n - 1) na else it + 1 }
        val prev = IntArray(n).also { for (i in 0 until n) it[next[i]] = i }
        val m = DoubleArray(n) { if (it < na) mobility(x[it] * unit, y[it] * unit) else 1.0 }

        val len = DoubleArray(n) { hypot(x[next[it]] - x[it], y[next[it]] - y[it]) }
        val nx = DoubleArray(n)  // normals pointing out of the liquid
        val ny = DoubleArray(n)
        val curvature = DoubleArray(n)
        for (i in 0 until n) {
            val p = prev[i]
            val ax = (x[i] - x[p]) / len[p]
            val ay = (y[i] - y[p]) / len[p]
            val bx = (x[next[i]] - x[i]) / len[i]
            val by = (y[next[i]] - y[i]) / len[i]
            curvature[i] = atan2(ax * by - ay * bx, ax * bx + ay * by) / ((len[p] + len[i]) / 2)
            val l = max(hypot(ax + bx, ay + by), 1e-9)
            nx[i] = (ay + by) / l
            ny[i] = -(ax + bx) / l
        }

        // in scaled units: air comes in at rate 1, so tension scales with one length
        val sigma = tension / unit
        if (speed == 0.0) speed = 1 / (0 until na).sumOf { len[it] }
        val reach = min(step, SMALL_BUBBLE_STEP * radius) / unit
        val dt = reach / speed

        // Curvature after the step, for q: k + dt * (d²/ds² + k²)(m q), three nodes wide
        val kPrev = DoubleArray(n)
        val kSelf = DoubleArray(n)
        val kNext = DoubleArray(n)
        for (i in 0 until n) {
            val a = len[prev[i]]
            val b = len[i]
            kPrev[i] = dt * m[prev[i]] * 2 / (a * (a + b))
            kNext[i] = dt * m[next[i]] * 2 / (b * (a + b))
            kSelf[i] = dt * m[i] * (curvature[i] * curvature[i] - 2 / (a * b))
        }

        // a row per node: c p + ∮ p ∂G/∂n = ∮ G q, with p = [air pressure] + sigma * curvature
        val rows = Array(n + 1) { DoubleArray(n + 2) }
        IntStream.range(0, n).parallel().forEach { i ->
            val g = rows[i]
            val d = DoubleArray(n)
            integrals(i, x, y, len, next, g, d)
            d[i] -= d.sum()  // the liquid at rest under even pressure: fixes the diagonal
            var rhs = 0.0
            var onAir = 0.0
            for (j in 0 until n) {
                rhs += d[j] * curvature[j]
                if (j < na) onAir += d[j]
            }
            for (j in 0 until n) {
                val w = sigma * d[j]
                g[prev[j]] -= w * kPrev[j]
                g[j] -= w * kSelf[j]
                g[next[j]] -= w * kNext[j]
            }
            g[n] = -onAir
            g[n + 1] = sigma * rhs
        }
        // the air edge sweeps out what comes in
        for (j in 0 until na) rows[n][j] = m[j] * (len[prev[j]] + len[j]) / 2
        rows[n][n + 1] = 1.0
        val q = solve(rows)

        speed = (0 until n).maxOf { abs(m[it] * q[it]) }
        val move = min(dt, 1.2 * reach / speed) * unit
        for (i in 0 until n) {
            val o = if (i < na) air else drop
            val k = if (i < na) i else i - na
            o.x[k] -= move * m[i] * q[i] * nx[i]
            o.y[k] -= move * m[i] * q[i] * ny[i]
        }
        pinchOff(air)
    }

    /**
     * Where the two sides of a fjord have met, its end is a droplet cut off from the rest of the
     * liquid: leaves it out, and closes the outline where it was.
     */
    private fun pinchOff(o: Outline) {
        while (true) {
            val (i, j) = crossing(o) ?: return
            val inside = (i + 1..j).toList()
            val outside = (j + 1 until o.size).toList() + (0..i)
            val keep = listOf(inside, outside).maxBy { part ->
                abs(area(FloatArray(2 * part.size) { (if (it % 2 == 0) o.x[part[it / 2]] else o.y[part[it / 2]]).toFloat() }))
            }
            o.x = keep.map { o.x[it] }.toDoubleArray()
            o.y = keep.map { o.y[it] }.toDoubleArray()
        }
    }

    /** Two segments of [o] that cross, by their first nodes, or null. */
    private fun crossing(o: Outline): Pair<Int, Int>? {
        val n = o.size
        fun side(a: Int, b: Int, c: Int) = (o.x[b] - o.x[a]) * (o.y[c] - o.y[a]) - (o.y[b] - o.y[a]) * (o.x[c] - o.x[a])
        for (i in 0 until n - 2) {
            val a = i + 1
            val x0 = min(o.x[i], o.x[a])
            val x1 = max(o.x[i], o.x[a])
            val y0 = min(o.y[i], o.y[a])
            val y1 = max(o.y[i], o.y[a])
            for (j in i + 2 until n) {
                val b = (j + 1) % n
                if (b == i || min(o.x[j], o.x[b]) > x1 || max(o.x[j], o.x[b]) < x0 || min(o.y[j], o.y[b]) > y1 || max(o.y[j], o.y[b]) < y0) continue
                if (side(i, a, j) * side(i, a, b) < 0 && side(j, b, i) * side(j, b, a) < 0) return i to j
            }
        }
        return null
    }

    /** The thinnest the liquid is between the air and the outside, px. */
    fun gap(): Double {
        var best = Double.MAX_VALUE
        for (i in 0 until air.size) for (j in 0 until drop.size) {
            val k = (j + 1) % drop.size
            best = min(best, distance2(air.x[i], air.y[i], drop.x[j], drop.y[j], drop.x[k], drop.y[k]))
        }
        return sqrt(best)
    }

    /**
     * Row [i] of the boundary integrals: with q and p linear along each segment, the weight of each
     * node's q (into [g]) and p (into [d]) at node i. Exact on straight segments however close
     * they pass, which is what lets two edges face each other across a thin fjord.
     */
    private fun integrals(i: Int, x: DoubleArray, y: DoubleArray, len: DoubleArray, next: IntArray, g: DoubleArray, d: DoubleArray) {
        for (j in len.indices) {
            val k = next[j]
            val l = len[j]
            val tx = (x[k] - x[j]) / l
            val ty = (y[k] - y[j]) / l
            val rx = x[i] - x[j]
            val ry = y[i] - y[j]
            val t = rx * tx + ry * ty  // how far along the segment node i is
            val u1 = -t
            val u2 = l - t
            val touching = i == j || i == k
            val h = if (touching) 0.0 else -(rx * ty - ry * tx)  // signed distance from node i to the segment's line
            val r1 = u1 * u1 + h * h
            val r2 = u2 * u2 + h * h
            val ln1 = if (i == j) 0.0 else 0.5 * ln(r1)
            val ln2 = if (i == k) 0.0 else 0.5 * ln(r2)
            val angle = if (touching) 0.0 else atan2(h * (u2 - u1), h * h + u1 * u2)
            val i0 = u2 * ln2 - u1 * ln1 - l + h * angle
            val i1 = 0.5 * (r2 * ln2 - r1 * ln1) - 0.25 * (r2 - r1)
            val gk = (i1 + t * i0) / l
            g[k] -= gk / TAU
            g[j] -= (i0 - gk) / TAU
            if (!touching) {
                val dk = (h * (ln2 - ln1) + t * angle) / l
                d[k] -= dk / TAU
                d[j] -= (angle - dk) / TAU
            }
        }
    }

    /** Gaussian elimination on [a], rows with the right hand side as their last column. */
    private fun solve(a: Array<DoubleArray>): DoubleArray {
        val n = a.size
        for (k in 0 until n) {
            var p = k
            for (i in k + 1 until n) if (abs(a[i][k]) > abs(a[p][k])) p = i
            val pivot = a[p]
            a[p] = a[k]
            a[k] = pivot
            val rows = IntStream.range(k + 1, n)
            (if (n - k > 200) rows.parallel() else rows).forEach { i ->
                val row = a[i]
                val f = row[k] / pivot[k]
                if (f != 0.0) for (j in k + 1..n) row[j] -= f * pivot[j]
            }
        }
        val out = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var s = a[i][n]
            for (j in i + 1 until n) s -= a[i][j] * out[j]
            out[i] = s / a[i][i]
        }
        return out
    }

    /** Adds and drops nodes to keep them close together on tight curves and apart on straights. */
    private fun remesh(o: Outline, minSpacing: Double, maxSpacing: Double) {
        repeat(3) {
            val n = o.size
            // start somewhere else each time: the first node is never dropped, and others would crowd up to it
            o.x = DoubleArray(n) { i -> o.x[(i + n / 3) % n] }
            o.y = DoubleArray(n) { i -> o.y[(i + n / 3) % n] }
            val len = DoubleArray(n) { hypot(o.x[(it + 1) % n] - o.x[it], o.y[(it + 1) % n] - o.y[it]) }
            val want = DoubleArray(n) { i ->
                val p = (i + n - 1) % n
                val k = (i + 1) % n
                val ax = o.x[i] - o.x[p]
                val ay = o.y[i] - o.y[p]
                val bx = o.x[k] - o.x[i]
                val by = o.y[k] - o.y[i]
                val turn = abs(atan2(ax * by - ay * bx, ax * bx + ay * by))
                (NODE_TURN * (len[p] + len[i]) / 2 / max(turn, 1e-9)).coerceIn(minSpacing, maxSpacing)
            }
            // no sudden changes of spacing along the outline
            for (i in 0 until 2 * n) want[(i + 1) % n] = min(want[(i + 1) % n], want[i % n] + 0.3 * len[i % n])
            for (i in 2 * n downTo 1) want[(i - 1) % n] = min(want[(i - 1) % n], want[i % n] + 0.3 * len[(i - 1) % n])

            val xs = ArrayList<Double>(2 * n)
            val ys = ArrayList<Double>(2 * n)
            var changed = false
            var dropped = false
            for (i in 0 until n) {
                val k = (i + 1) % n
                val target = (want[i] + want[k]) / 2
                val before = len[(i + n - 1) % n]
                if (!dropped && i > 0 && n > 24 && before < 0.5 * target && before + len[i] < 1.4 * target) {
                    dropped = true
                    changed = true
                    continue
                }
                dropped = false
                xs.add(o.x[i])
                ys.add(o.y[i])
                if (len[i] > 1.5 * target) {
                    val (x, y) = between(o, i, len)
                    xs.add(x)
                    ys.add(y)
                    changed = true
                }
            }
            if (!changed) return
            o.x = xs.toDoubleArray()
            o.y = ys.toDoubleArray()
        }
    }

    /** The middle of segment [i], on the cubic through the two nodes either side of it. */
    private fun between(o: Outline, i: Int, len: DoubleArray): Pair<Double, Double> {
        val n = o.size
        val nodes = IntArray(4) { (i + n - 1 + it) % n }
        val s = doubleArrayOf(-len[nodes[0]], 0.0, len[i], len[i] + len[nodes[2]])
        val at = len[i] / 2
        var x = 0.0
        var y = 0.0
        for (a in 0..3) {
            var w = 1.0
            for (b in 0..3) if (b != a) w *= (at - s[b]) / (s[a] - s[b])
            x += w * o.x[nodes[a]]
            y += w * o.y[nodes[a]]
        }
        return x to y
    }

    private companion object {
        const val TAU = 2 * PI
        const val MIN_SPACING = 1.5  // px between nodes
        const val AIR_SPACING = 8.0
        const val SMALL_BUBBLE_SPACING = 0.1  // share of the bubble's radius
        const val DROP_SPACING = 16.0
        const val SMALL_BUBBLE_STEP = 0.05  // longest step, as a share of the bubble's radius
        const val NODE_TURN = 0.3  // radians an outline may turn at a node

        fun outline(pts: FloatArray, anticlockwise: Boolean): Outline {
            var idx = (0 until pts.size / 2).toList()
            if ((area(pts) > 0) != anticlockwise) idx = idx.reversed()
            return Outline(DoubleArray(idx.size) { pts[2 * idx[it]].toDouble() }, DoubleArray(idx.size) { pts[2 * idx[it] + 1].toDouble() })
        }

        fun flat(o: Outline) = FloatArray(2 * o.size) { (if (it % 2 == 0) o.x[it / 2] else o.y[it / 2]).toFloat() }

        fun distance2(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
            val dx = bx - ax
            val dy = by - ay
            val t = (((px - ax) * dx + (py - ay) * dy) / max(dx * dx + dy * dy, 1e-12)).coerceIn(0.0, 1.0)
            val ex = ax + t * dx - px
            val ey = ay + t * dy - py
            return ex * ex + ey * ey
        }
    }
}

/** The signed area of the closed outline [pts] (x, y, x, y...). */
internal fun area(pts: FloatArray): Double {
    var a = 0.0
    val n = pts.size / 2
    for (i in 0 until n) {
        val k = (i + 1) % n
        a += pts[2 * i].toDouble() * pts[2 * k + 1] - pts[2 * k].toDouble() * pts[2 * i + 1]
    }
    return a / 2
}
