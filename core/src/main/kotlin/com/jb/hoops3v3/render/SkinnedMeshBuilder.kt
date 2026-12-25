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

/** Malla con dos pesos por vértice y normales suaves: los vértices que coinciden dentro de una pieza comparten normal. */
class SkinnedMeshBuilder {
    private val data = GdxFloatArray(4096 * STRIDE)
    private val fine = GdxShortArray(8192)
    private val coarse = GdxShortArray(4096)
    private var indices = fine

    /** Índices de la malla completa; los siguientes hasta el final son la versión ligera para la sombra. */
    val fineCount: Int get() = fine.size
    private val groups = GdxShortArray(4096)
    private var group = 0
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val n = Vector3()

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
                vertex(a, region.u(around, r.length), region.v(around, r.length), r.bone, r.next, r.blend)
            }
        }
        val inside = Vector3()
        for (k in 0 until rings.size - 1) {
            inside.set(rings[k].center).add(rings[k + 1].center).scl(0.5f)
            for (i in 0 until sides) quad(grid[k][i], grid[k][i + 1], grid[k + 1][i + 1], grid[k + 1][i], inside)
        }
        simplify(grid) { k, l -> inside.set(rings[k].center).add(rings[l].center).scl(0.5f) }
    }

    /** Misma rejilla con la mitad de lados y de anillos, sobre los vértices ya creados. */
    private fun simplify(grid: Array<IntArray>, inside: (Int, Int) -> Vector3) {
        indices = coarse
        val sides = grid[0].size - 1
        for (k in 0 until grid.size - 1 step 2) {
            val l = minOf(k + 2, grid.size - 1)
            val center = inside(k, l)
            for (i in 0 until sides step 2) {
                val j = minOf(i + 2, sides)
                quad(grid[k][i], grid[k][j], grid[l][j], grid[l][i], center)
            }
        }
        indices = fine
    }

    private fun shape(t: Float, square: Float): Float =
        if (square == 2f) t else abs(t).pow(2f / square) * if (t < 0f) -1f else 1f

    fun quad(i: Int, j: Int, k: Int, l: Int, inside: Vector3) {
        triangle(i, j, k, inside)
        triangle(i, k, l, inside)
    }

    /** Elipsoide; [uv] recibe la vuelta 0..1 y la altura 0..1 (arriba 0) y devuelve las coordenadas de textura. */
    fun ellipsoid(center: Vector3, radius: Vector3, bone: Int, sides: Int, stacks: Int, uv: (Float, Float) -> Pair<Float, Float>) {
        piece()
        val grid = Array(stacks + 1) { j ->
            val lat = MathUtils.PI * j / stacks
            IntArray(sides + 1) { i ->
                val around = i / sides.toFloat()
                val angle = (around - 0.5f) * MathUtils.PI2
                a.set(sin(lat) * sin(angle), cos(lat), sin(lat) * cos(angle)).scl(radius).add(center)
                val (u, v) = uv(around, j / stacks.toFloat())
                vertex(a, u, v, bone)
            }
        }
        for (j in 0 until stacks) for (i in 0 until sides) quad(grid[j][i], grid[j][i + 1], grid[j + 1][i + 1], grid[j + 1][i], center)
        simplify(grid) { _, _ -> center }
    }

    fun build(): Mesh {
        val count = groups.size
        check(count < Short.MAX_VALUE) { "Malla de $count vértices" }
        val owner = IntArray(count)
        val known = HashMap<List<Int>, Int>(count * 2)
        for (i in 0 until count) {
            position(i, a)
            val key = listOf(groups[i].toInt(), MathUtils.round(a.x * 20000f), MathUtils.round(a.y * 20000f), MathUtils.round(a.z * 20000f))
            owner[i] = known.getOrPut(key) { i }
        }
        val sum = Array(count) { Vector3() }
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
        for (i in 0 until count) {
            n.set(sum[owner[i]])
            if (n.len2() < 1e-20f) n.set(Vector3.Y) else n.nor()
            data[i * STRIDE + 3] = n.x
            data[i * STRIDE + 4] = n.y
            data[i * STRIDE + 5] = n.z
        }
        return Mesh(
            true, count, fine.size + coarse.size,
            VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute.TexCoords(0),
            VertexAttribute.BoneWeight(0), VertexAttribute.BoneWeight(1)
        ).apply {
            setVertices(data.items, 0, data.size)
            fine.addAll(coarse)
            setIndices(fine.items, 0, fine.size)
            fine.size -= coarse.size
        }
    }

    private companion object {
        const val STRIDE = 12
    }
}
