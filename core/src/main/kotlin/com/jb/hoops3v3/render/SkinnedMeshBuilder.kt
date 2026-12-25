package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.FloatArray as GdxFloatArray
import com.badlogic.gdx.utils.ShortArray as GdxShortArray
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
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

/**
 * Malla con dos pesos por vértice y normales suaves: los vértices que coinciden dentro de una pieza comparten normal.
 * [finish] la reduce a los niveles de detalle pedidos sin tocar la GPU, y [upload] la sube con todos ellos.
 */
class SkinnedMeshBuilder {
    private val data = GdxFloatArray(2048 * STRIDE)
    private val indices = GdxShortArray(12000)
    private val groups = GdxShortArray(2048)
    private val weights = GdxFloatArray(2048)
    private var group = 0
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val n = Vector3()

    /** Peso visual de lo que se modela a continuación: más alto conserva más triángulos. */
    var importance = 1f

    /** Niveles de detalle de [finish], del más fino al más ligero. */
    var levels = emptyList<IndexRange>()
        private set

    /** Empieza una pieza: las normales no se suavizan entre piezas distintas. */
    fun piece() {
        group++
    }

    fun vertex(p: Vector3, u: Float, v: Float, bone: Int, next: Int = bone, blend: Float = 0f): Int {
        data.addAll(p.x, p.y, p.z, 0f)
        data.addAll(0f, 0f, u, v)
        data.addAll(bone.toFloat(), 1f - blend, next.toFloat(), blend)
        groups.add(group)
        weights.add(importance)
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
        surface(grid) { center }
    }

    private val marks = ArrayList<IntRange>()
    private var marked = 0

    /** Cierra un nivel de detalle modelado a propósito: lo escrito desde el anterior. */
    fun level() {
        marks.add(marked until indices.size)
        marked = indices.size
    }

    /** Suaviza cada pieza, conserva los niveles de [level] tal como se modelaron y añade el último reducido a [shadow] triángulos. */
    fun finishLevels(shadow: Int) {
        val owner = weld()
        smooth(owner)
        val stages = marks.map { r -> ShortArray(r.count()) { indices[r.first + it] } }
        val simplifier = MeshSimplifier(owner, stages.last(), { v, k -> data[v * STRIDE + k] }, ::bend) { weights[it] }
        compact(stages + simplifier.reduce(shadow))
    }

    /** Calcula las normales y reduce la malla a cada número de triángulos de [targets], de mayor a menor. */
    fun finish(vararg targets: Int) {
        val owner = weld()
        smooth(owner)
        val simplifier = MeshSimplifier(owner, indices.toArray(), { v, k -> data[v * STRIDE + k] }, ::bend) { weights[it] }
        val stages = targets.map { simplifier.reduce(it) }
        compact(stages)
    }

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

    /** Diferencia de huesos entre dos vértices: 0 iguales, 1 sin ninguno en común. */
    private fun bend(p: Int, q: Int): Float {
        var shared = 0f
        for (i in 0..1) for (j in 0..1) {
            if (data[p * STRIDE + 8 + i * 2] == data[q * STRIDE + 8 + j * 2]) {
                shared += minOf(data[p * STRIDE + 9 + i * 2], data[q * STRIDE + 9 + j * 2])
            }
        }
        return 1f - minOf(shared, 1f)
    }

    /** Descarta los vértices que ningún nivel usa y encadena los índices de todos. */
    private fun compact(stages: List<ShortArray>) {
        val place = IntArray(groups.size) { -1 }
        val kept = GdxFloatArray(groups.size * STRIDE)
        val ranges = ArrayList<IndexRange>()
        indices.clear()
        for (stage in stages) {
            ranges.add(IndexRange(indices.size, stage.size))
            for (value in stage) {
                val v = value.toInt()
                if (place[v] < 0) {
                    place[v] = kept.size / STRIDE
                    kept.addAll(data.items, v * STRIDE, STRIDE)
                }
                indices.add(place[v])
            }
        }
        data.clear()
        data.addAll(kept)
        levels = ranges
    }

    /** Primer índice del nivel fino cuya pieza cuelga del hueso [bone] o de uno posterior. */
    fun firstIndex(bone: Int): Int {
        val all = levels[0]
        for (i in 0 until all.count) if (data[indices[i].toInt() * STRIDE + 8] >= bone) return i
        return all.count
    }

    fun write(out: DataOutputStream) {
        out.writeInt(levels.size)
        for (level in levels) out.writeInt(level.count)
        out.writeInt(data.size)
        for (i in 0 until data.size) out.writeFloat(data[i])
        for (i in 0 until indices.size) out.writeShort(indices[i].toInt())
    }

    /** Recupera lo que guardó [write]. Un contenido incoherente lanza [IOException]. */
    fun read(input: DataInputStream) {
        val counts = IntArray(input.readInt().also { if (it !in 1..8) throw IOException("$it niveles") }) { input.readInt() }
        val floats = input.readInt()
        if (floats <= 0 || floats % STRIDE != 0 || floats / STRIDE >= Short.MAX_VALUE || counts.any { it < 0 || it > 200_000 }) throw IOException("Malla incoherente")
        val bytes = ByteArray(floats * 4 + counts.sum() * 2)
        input.readFully(bytes)
        val buffer = ByteBuffer.wrap(bytes)
        data.clear()
        data.ensureCapacity(floats)
        buffer.asFloatBuffer().get(data.items, 0, floats)
        data.size = floats
        buffer.position(floats * 4)
        val total = counts.sum()
        indices.clear()
        indices.ensureCapacity(total)
        buffer.asShortBuffer().get(indices.items, 0, total)
        indices.size = total
        for (i in 0 until total) if (indices[i] !in 0 until floats / STRIDE) throw IOException("Índice fuera de la malla")
        var offset = 0
        levels = counts.map { IndexRange(offset, it).also { range -> offset += range.count } }
    }

    /** Sube a la GPU lo que dejó [finish]. Solo en el hilo GL. */
    fun upload(): Mesh {
        check(levels.isNotEmpty()) { "Falta reducir la malla" }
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
