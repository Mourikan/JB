package com.jb.hoops3v3.render

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Reduce una malla cerrada por contracción de aristas con error cuadrático. Cada contracción lleva un punto hasta otro
 * ya existente, así que todos los niveles de detalle comparten los mismos vértices. Las costuras de textura solo se
 * contraen a lo largo de sí mismas y las zonas donde cambian los huesos pagan un coste extra para que doblen bien.
 *
 * [owner] agrupa los vértices que ocupan el mismo punto de la misma pieza; [position] da x, y, z de un vértice;
 * [bend] mide de 0 a 1 cuánto difieren los huesos de dos vértices; [importance] pondera cada vértice.
 */
class MeshSimplifier(
    private val owner: IntArray, source: ShortArray, private val position: (Int, Int) -> Float,
    private val bend: (Int, Int) -> Float, importance: (Int) -> Float
) {
    private class Collapse(val from: Int, val to: Int, val cost: Double, val stamp: Int)

    private val corners = IntArray(source.size) { source[it].toInt() and 0xFFFF }
    private val alive = BooleanArray(source.size / 3) { true }
    private val points = owner.size
    private val at = Array(points) { v -> DoubleArray(3) { position(v, it).toDouble() } }
    private val quadric = Array(points) { DoubleArray(10) }
    private val area = DoubleArray(points)
    private val faces = Array(points) { ArrayList<Int>(8) }
    private val stamp = IntArray(points)
    private val gone = BooleanArray(points)
    private val queue = PriorityQueue<Collapse>(1024) { p, q -> p.cost.compareTo(q.cost) }
    private val normal = DoubleArray(3)
    private val before = DoubleArray(3)
    private val ring = IntArray(MAX_RING)
    private val other = IntArray(MAX_RING)
    private val around = IntArray(MAX_RING)
    private val mark = IntArray(points)
    private var tags = 0

    /** Triángulos vivos. */
    var count = alive.size
        private set

    init {
        val edges = HashMap<Long, Int>()
        for (t in alive.indices) {
            val p = IntArray(3) { owner[corners[t * 3 + it]] }
            if (p[0] == p[1] || p[1] == p[2] || p[0] == p[2]) {
                alive[t] = false
                count--
                continue
            }
            val size = cross(at[p[0]], at[p[1]], at[p[2]], normal)
            val weight = size * 0.5 * importance(p[0])
            for (g in p) {
                faces[g].add(t)
                area[g] += weight / 3.0
                if (size > 1e-12) plane(quadric[g], normal, at[p[0]], weight)
            }
            for (i in 0..2) edges.merge(key(p[i], p[(i + 1) % 3]), 1) { a, b -> a + b }
        }
        // Un borde abierto se sujeta con un plano perpendicular a su cara.
        for (t in alive.indices) if (alive[t]) {
            val p = IntArray(3) { owner[corners[t * 3 + it]] }
            for (i in 0..2) {
                val a = p[i]
                val b = p[(i + 1) % 3]
                if (edges[key(a, b)] != 1) continue
                cross(at[a], at[b], at[p[(i + 2) % 3]], normal)
                val ex = at[b][0] - at[a][0]
                val ey = at[b][1] - at[a][1]
                val ez = at[b][2] - at[a][2]
                val side = doubleArrayOf(ey * normal[2] - ez * normal[1], ez * normal[0] - ex * normal[2], ex * normal[1] - ey * normal[0])
                val length = sqrt(side[0] * side[0] + side[1] * side[1] + side[2] * side[2])
                if (length < 1e-12) continue
                for (k in 0..2) side[k] /= length
                val weight = (ex * ex + ey * ey + ez * ez) * importance(a)
                plane(quadric[a], side, at[a], weight)
                plane(quadric[b], side, at[a], weight)
            }
        }
        for (g in 0 until points) if (owner[g] == g) offer(g)
    }

    private fun key(a: Int, b: Int) = if (a < b) a.toLong() shl 32 or b.toLong() else b.toLong() shl 32 or a.toLong()

    /** Normal unitaria en [out]; devuelve el doble del área. */
    private fun cross(a: DoubleArray, b: DoubleArray, c: DoubleArray, out: DoubleArray): Double {
        val ux = b[0] - a[0]
        val uy = b[1] - a[1]
        val uz = b[2] - a[2]
        val vx = c[0] - a[0]
        val vy = c[1] - a[1]
        val vz = c[2] - a[2]
        out[0] = uy * vz - uz * vy
        out[1] = uz * vx - ux * vz
        out[2] = ux * vy - uy * vx
        val length = sqrt(out[0] * out[0] + out[1] * out[1] + out[2] * out[2])
        if (length > 1e-14) for (k in 0..2) out[k] /= length
        return length
    }

    private fun plane(q: DoubleArray, n: DoubleArray, p: DoubleArray, w: Double) {
        val d = -(n[0] * p[0] + n[1] * p[1] + n[2] * p[2])
        q[0] += w * n[0] * n[0]
        q[1] += w * n[0] * n[1]
        q[2] += w * n[0] * n[2]
        q[3] += w * n[0] * d
        q[4] += w * n[1] * n[1]
        q[5] += w * n[1] * n[2]
        q[6] += w * n[1] * d
        q[7] += w * n[2] * n[2]
        q[8] += w * n[2] * d
        q[9] += w * d * d
    }

    private fun error(q: DoubleArray, p: DoubleArray): Double {
        val x = p[0]
        val y = p[1]
        val z = p[2]
        return q[0] * x * x + 2 * q[1] * x * y + 2 * q[2] * x * z + 2 * q[3] * x + q[4] * y * y + 2 * q[5] * y * z + 2 * q[6] * y +
            q[7] * z * z + 2 * q[8] * z + q[9]
    }

    /** Vecinos de [g] sin repetir en [out]; devuelve cuántos son y los deja marcados con [tag]. */
    private fun neighbours(g: Int, out: IntArray, tag: Int): Int {
        var n = 0
        val list = faces[g]
        for (f in 0 until list.size) {
            val t = list[f]
            if (!alive[t]) continue
            for (i in 0..2) {
                val o = owner[corners[t * 3 + i]]
                if (o == g || mark[o] == tag || n == out.size) continue
                mark[o] = tag
                out[n++] = o
            }
        }
        return n
    }

    /** Encola las contracciones que parten de [g] hacia cada vecino. */
    private fun offer(g: Int) {
        val n = neighbours(g, ring, ++tags)
        val p = at[g]
        for (k in 0 until n) {
            val to = ring[k]
            val q = at[to]
            val dx = p[0] - q[0]
            val dy = p[1] - q[1]
            val dz = p[2] - q[2]
            val fold = bend(g, to).toDouble()
            // Una arista nueva que salte una articulación (de muslo a pantorrilla) la cortaría en línea recta al doblarse.
            var skip = 0.0
            for (m in 0 until n) if (m != k) {
                val o = at[ring[m]]
                val b = bend(to, ring[m]).toDouble()
                val far = (o[0] - q[0]) * (o[0] - q[0]) + (o[1] - q[1]) * (o[1] - q[1]) + (o[2] - q[2]) * (o[2] - q[2])
                skip = maxOf(skip, b * b * far)
            }
            val cost = abs(error(quadric[g], q)) + area[g] * (dx * dx + dy * dy + dz * dz) * (0.004 + 0.12 * fold * fold) + area[g] * skip * SKIP
            queue.add(Collapse(g, to, cost, stamp[g]))
        }
    }

    private fun allowed(from: Int, to: Int): Boolean {
        val tag = ++tags
        neighbours(from, ring, tag)
        if (mark[to] != tag) return false
        var shared = 0
        val beside = neighboursOf(to)
        for (k in 0 until beside) if (mark[other[k]] == tag) shared++
        var bridges = 0
        val list = faces[from]
        for (f in 0 until list.size) {
            val t = list[f]
            if (!alive[t]) continue
            val a = owner[corners[t * 3]]
            val b = owner[corners[t * 3 + 1]]
            val c = owner[corners[t * 3 + 2]]
            if (a == to || b == to || c == to) {
                bridges++
                continue
            }
            cross(at[a], at[b], at[c], before)
            if (cross(at[if (a == from) to else a], at[if (b == from) to else b], at[if (c == from) to else c], normal) < 1e-9) return false
            if (normal[0] * before[0] + normal[1] * before[1] + normal[2] * before[2] < 0.25) return false
        }
        return shared == bridges
    }

    /** Vecinos de [g] en [other] sin tocar las marcas. */
    private fun neighboursOf(g: Int): Int {
        var n = 0
        val list = faces[g]
        for (f in 0 until list.size) {
            val t = list[f]
            if (!alive[t]) continue
            for (i in 0..2) {
                val o = owner[corners[t * 3 + i]]
                if (o == g || n == other.size) continue
                var seen = false
                for (k in 0 until n) if (other[k] == o) seen = true
                if (!seen) other[n++] = o
            }
        }
        return n
    }

    /** Vértice de [to] que continúa la textura de cada vértice de [from], o null si se rompería una costura. */
    private fun wedges(from: Int, to: Int): Map<Int, Int>? {
        val map = HashMap<Int, Int>()
        for (t in faces[from]) if (alive[t]) {
            var source = -1
            var target = -1
            for (i in 0..2) {
                val v = corners[t * 3 + i]
                if (owner[v] == from) source = v
                if (owner[v] == to) target = v
            }
            if (target >= 0) {
                val known = map[source]
                if (known != null && known != target) return null
                map[source] = target
            }
        }
        for (t in faces[from]) if (alive[t]) for (i in 0..2) {
            val v = corners[t * 3 + i]
            if (owner[v] == from && v !in map) return null
        }
        return map
    }

    /** Contrae aristas hasta quedarse con [target] triángulos y devuelve los índices resultantes. */
    fun reduce(target: Int): ShortArray {
        while (count > target) {
            val c = queue.poll() ?: break
            if (gone[c.from] || gone[c.to] || c.stamp != stamp[c.from] || !allowed(c.from, c.to)) continue
            val map = wedges(c.from, c.to) ?: continue
            for (t in faces[c.from]) if (alive[t]) {
                var dies = false
                for (i in 0..2) if (owner[corners[t * 3 + i]] == c.to) dies = true
                if (dies) {
                    alive[t] = false
                    count--
                    continue
                }
                for (i in 0..2) map[corners[t * 3 + i]]?.let { corners[t * 3 + i] = it }
                faces[c.to].add(t)
            }
            gone[c.from] = true
            for (k in 0..9) quadric[c.to][k] += quadric[c.from][k]
            area[c.to] += area[c.from]
            faces[c.to].removeAll { !alive[it] }
            // Todo lo que rodea al punto cambia de coste.
            val n = neighbours(c.to, around, ++tags)
            stamp[c.to]++
            offer(c.to)
            for (k in 0 until n) {
                stamp[around[k]]++
                offer(around[k])
            }
        }
        val out = ShortArray(count * 3)
        var k = 0
        for (t in alive.indices) if (alive[t]) for (i in 0..2) out[k++] = corners[t * 3 + i].toShort()
        return out
    }

    private companion object {
        /** Más vecinos que los de cualquier punto de estas mallas: el polo de un tubo tiene tantos como lados. */
        const val MAX_RING = 128

        /** Precio de cruzar una articulación con una arista larga. */
        const val SKIP = 0.12
    }
}
