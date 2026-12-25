package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.FloatArray as GdxFloatArray
import com.badlogic.gdx.utils.ShortArray as GdxShortArray
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Sección de un tubo: centro, semiancho, semifondos delantero y trasero, posición a lo largo de la textura 0..1
 * y reparto entre dos huesos ([blend] = peso del segundo).
 */
class Section(
    val center: Vector3, val width: Float, val front: Float, val back: Float, val length: Float,
    val bone: Int, val next: Int = bone, val blend: Float = 0f, val square: Float = 2f
)

/** Tramo de índices de una malla con varios niveles de detalle. */
class IndexRange(val offset: Int, val count: Int)

/** Zona de un atlas de 512x512 en píxeles. */
class AtlasRegion(private val x: Int, private val y: Int, private val w: Int, private val h: Int) {
    /** [around] y [length] en 0..1 a coordenadas de textura, con margen contra el sangrado de los mipmaps. */
    fun u(around: Float) = (x + 2f + around * (w - 4f)) / SIZE
    fun v(length: Float) = (y + 2f + length * (h - 4f)) / SIZE

    private companion object {
        const val SIZE = 512f
    }
}

/**
 * Malla con dos pesos por vértice y normales suaves: los vértices que coinciden dentro de una pieza comparten normal.
 * [finish] la cierra sin tocar la GPU y [upload] la sube.
 */
class SkinnedMeshBuilder {
    private val data = GdxFloatArray(2048 * STRIDE)
    private val indices = GdxShortArray(12000)
    private val groups = GdxShortArray(2048)
    private var group = 0
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val n = Vector3()

    /** Índices de toda la malla. */
    val count: Int get() = indices.size

    /** Empieza una pieza: las normales no se suavizan entre piezas distintas. */
    fun piece() {
        group++
    }

    fun vertex(p: Vector3, u: Float, v: Float, bone: Int, next: Int = bone, blend: Float = 0f): Int {
        data.addAll(p.x, p.y, p.z, 0f)
        data.addAll(0f, 0f, u, v)
        data.addAll(bone.toFloat(), 1f - blend, next.toFloat(), blend)
        groups.add(group)
        return groups.size - 1
    }

    private fun position(i: Int, out: Vector3): Vector3 =
        out.set(data[i * STRIDE], data[i * STRIDE + 1], data[i * STRIDE + 2])

    /** Triángulo orientado para que mire en sentido contrario a [inside]. */
    fun triangle(i: Int, j: Int, k: Int, inside: Vector3) {
        position(i, a)
        position(j, b)
        position(k, c)
        n.set(b).sub(a).crs(c.x - a.x, c.y - a.y, c.z - a.z)
        if (n.len2() < 1e-13f) return
        val facing = n.x * (a.x + b.x + c.x - 3f * inside.x) + n.y * (a.y + b.y + c.y - 3f * inside.y) + n.z * (a.z + b.z + c.z - 3f * inside.z)
        indices.add(i)
        indices.add(if (facing >= 0f) j else k)
        indices.add(if (facing >= 0f) k else j)
    }

    /**
     * Tubo suave por [rings]. El contorno empieza y acaba detrás: a = 0.5 cae sobre [front], con el sentido
     * creciente hacia [side].
     */
    fun loft(region: AtlasRegion, sides: Int, rings: List<Section>, side: Vector3 = Vector3.X, front: Vector3 = Vector3.Z) {
        piece()
        val grid = Array(rings.size) { k ->
            val r = rings[k]
            IntArray(sides + 1) { i ->
                val around = i / sides.toFloat()
                val angle = (around - 0.5f) * MathUtils.PI2
                val s = shape(sin(angle), r.square) * r.width
                val f = shape(cos(angle), r.square)
                a.set(r.center).mulAdd(side, s).mulAdd(front, f * if (f > 0f) r.front else r.back)
                vertex(a, region.u(around), region.v(r.length), r.bone, r.next, r.blend)
            }
        }
        val inside = Vector3()
        surface(grid) { k -> inside.set(rings[k].center).add(rings[k + 1].center).scl(0.5f) }
    }

    /** Cose una rejilla de filas cerradas; [inside] da un punto interior entre una fila y la siguiente. */
    fun surface(grid: Array<IntArray>, inside: (Int) -> Vector3) {
        for (k in 0 until grid.size - 1) {
            val center = inside(k)
            for (i in 0 until grid[k].size - 1) quad(grid[k][i], grid[k][i + 1], grid[k + 1][i + 1], grid[k + 1][i], center)
        }
    }

    fun quad(i: Int, j: Int, k: Int, l: Int, inside: Vector3) {
        triangle(i, j, k, inside)
        triangle(i, k, l, inside)
    }

    /** Calcula las normales suaves de todo lo modelado. */
    fun finish() = smooth(weld())

    /** Primer vértice de cada posición dentro de su pieza: los que coinciden comparten normal. */
    private fun weld(): IntArray {
        val count = groups.size
        check(count < Short.MAX_VALUE) { "Malla de $count vértices" }
        val owner = IntArray(count)
        val known = HashMap<List<Int>, Int>(count * 2)
        for (i in 0 until count) {
            position(i, a)
            val key = listOf(groups[i].toInt(), MathUtils.round(a.x * 20000f), MathUtils.round(a.y * 20000f), MathUtils.round(a.z * 20000f))
            owner[i] = known.getOrPut(key) { i }
        }
        return owner
    }

    private fun smooth(owner: IntArray) {
        val sum = Array(owner.size) { Vector3() }
        for (t in 0 until indices.size step 3) {
            val i = indices[t].toInt()
            val j = indices[t + 1].toInt()
            val k = indices[t + 2].toInt()
            position(i, a)
            position(j, b)
            position(k, c)
            // El módulo del producto es el área: las caras grandes pesan más.
            n.set(b).sub(a).crs(c.x - a.x, c.y - a.y, c.z - a.z)
            sum[owner[i]].add(n)
            sum[owner[j]].add(n)
            sum[owner[k]].add(n)
        }
        for (i in owner.indices) {
            n.set(sum[owner[i]])
            if (n.len2() < 1e-20f) n.set(Vector3.Y) else n.nor()
            data[i * STRIDE + 3] = n.x
            data[i * STRIDE + 4] = n.y
            data[i * STRIDE + 5] = n.z
        }
    }

    /** Primer índice cuya pieza cuelga del hueso [bone] o de uno posterior. */
    fun firstIndex(bone: Int): Int {
        for (i in 0 until indices.size) if (data[indices[i].toInt() * STRIDE + 8] >= bone) return i
        return indices.size
    }

    /** Sube a la GPU lo que dejó [finish]. Solo en el hilo GL. */
    fun upload(): Mesh {
        return Mesh(
            true, data.size / STRIDE, indices.size,
            VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute.TexCoords(0),
            VertexAttribute.BoneWeight(0), VertexAttribute.BoneWeight(1)
        ).apply {
            setVertices(data.items, 0, data.size)
            setIndices(indices.items, 0, indices.size)
        }
    }

    companion object {
        private const val STRIDE = 12

        /** Seno o coseno de una elipse que con [square] mayor que 2 se vuelve cuadrada. */
        fun shape(t: Float, square: Float): Float =
            if (square == 2f) t else abs(t).pow(2f / square) * if (t < 0f) -1f else 1f
    }
}
