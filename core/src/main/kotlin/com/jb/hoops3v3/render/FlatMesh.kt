package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.RenderableProvider
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Array as GdxArray
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.FloatArray as GdxFloatArray
import com.badlogic.gdx.utils.Pool
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Sección de un [FlatMesh.loft]: altura, semiejes y desplazamiento del centro. */
class Ring(val y: Float, val rx: Float, val rz: Float, val z: Float = 0f, val x: Float = 0f)

/**
 * Geometría con flat shading real: cada triángulo tiene vértices propios y una única normal calculada a partir de su
 * cara. Todos llevan [color]; el alfa 1 marca lo que emite luz propia y no recibe sombreado.
 */
class FlatMesh(private val out: GdxFloatArray, color: Color, glow: Boolean) {
    private val packed = Color(color.r, color.g, color.b, if (glow) 1f else 0f).toFloatBits()
    private val e1 = Vector3()
    private val e2 = Vector3()
    private val n = Vector3()

    /** Triángulo antihorario visto desde fuera. */
    fun tri(a: Vector3, b: Vector3, c: Vector3) {
        e1.set(b).sub(a)
        e2.set(c).sub(a)
        n.set(e1).crs(e2)
        if (n.len2() < 1e-14f) return
        n.nor()
        corner(a)
        corner(b)
        corner(c)
    }

    private fun corner(p: Vector3) {
        out.addAll(p.x, p.y, p.z)
        out.addAll(n.x, n.y, n.z, packed)
    }

    /** Triángulo cuya normal se orienta alejándose de [inside]. */
    fun triOut(a: Vector3, b: Vector3, c: Vector3, inside: Vector3) {
        e1.set(b).sub(a)
        e2.set(c).sub(a)
        n.set(e1).crs(e2)
        val facing = n.x * (a.x + b.x + c.x - 3f * inside.x) +
            n.y * (a.y + b.y + c.y - 3f * inside.y) +
            n.z * (a.z + b.z + c.z - 3f * inside.z)
        if (facing >= 0f) tri(a, b, c) else tri(a, c, b)
    }

    fun quadOut(a: Vector3, b: Vector3, c: Vector3, d: Vector3, inside: Vector3) {
        triOut(a, b, c, inside)
        triOut(a, c, d, inside)
    }

    fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float) =
        frustum(cx, cy - sy / 2, cz, sx, sz, sy, sx, sz)

    /** Caja ahusada con base en [y0]: secciones (x, z) distintas abajo y arriba. */
    fun frustum(
        cx: Float, y0: Float, cz: Float, bottomX: Float, bottomZ: Float,
        height: Float, topX: Float, topZ: Float
    ) {
        fun corner(sx: Float, sz: Float, top: Boolean) = Vector3(
            cx + sx * (if (top) topX else bottomX) / 2,
            if (top) y0 + height else y0,
            cz + sz * (if (top) topZ else bottomZ) / 2
        )
        val inside = Vector3(cx, y0 + height / 2, cz)
        val b = arrayOf(corner(-1f, -1f, false), corner(1f, -1f, false), corner(1f, 1f, false), corner(-1f, 1f, false))
        val t = arrayOf(corner(-1f, -1f, true), corner(1f, -1f, true), corner(1f, 1f, true), corner(-1f, 1f, true))
        quadOut(b[0], b[1], b[2], b[3], inside)
        quadOut(t[0], t[1], t[2], t[3], inside)
        for (i in 0..3) {
            val j = (i + 1) % 4
            quadOut(b[i], b[j], t[j], t[i], inside)
        }
    }

    /** Caja sin tapas en los extremos, tendida a lo largo de X o de Z. */
    fun beam(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float) {
        val inside = Vector3(cx, cy, cz)
        val alongX = sx >= sz
        fun at(end: Float, k: Int): Vector3 {
            val p = if (k == 0 || k == 3) -0.5f else 0.5f
            val q = if (k < 2) -0.5f else 0.5f
            return if (alongX) Vector3(cx + end * sx / 2, cy + q * sy, cz + p * sz) else Vector3(cx + p * sx, cy + q * sy, cz + end * sz / 2)
        }
        for (k in 0..3) quadOut(at(-1f, k), at(1f, k), at(1f, (k + 1) % 4), at(-1f, (k + 1) % 4), inside)
    }

    /** Rectángulo vertical que mira a +Z. */
    fun card(x0: Float, y0: Float, x1: Float, y1: Float, z: Float) {
        val a = Vector3(x0, y0, z)
        val c = Vector3(x1, y1, z)
        tri(a, Vector3(x1, y0, z), c)
        tri(a, c, Vector3(x0, y1, z))
    }

    /** Prisma ahusado a lo largo de +Y desde [y0], con sección aplastable en Z. */
    fun prism(y0: Float, y1: Float, r0: Float, r1: Float, sides: Int, depth: Float = 1f, cx: Float = 0f, cz: Float = 0f, caps: Boolean = false) {
        val inside = Vector3(cx, (y0 + y1) / 2, cz)
        val bottom = Array(sides) { ringPoint(it, sides, r0, y0, depth, cx, cz) }
        val top = Array(sides) { ringPoint(it, sides, r1, y1, depth, cx, cz) }
        val cb = Vector3(cx, y0, cz)
        val ct = Vector3(cx, y1, cz)
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            quadOut(bottom[i], bottom[j], top[j], top[i], inside)
            if (!caps) continue
            triOut(cb, bottom[i], bottom[j], inside)
            triOut(ct, top[i], top[j], inside)
        }
    }

    private fun ringPoint(i: Int, sides: Int, r: Float, y: Float, depth: Float, cx: Float, cz: Float): Vector3 {
        val a = MathUtils.PI2 * (i + 0.5f) / sides
        return Vector3(cx + cos(a) * r, y, cz + sin(a) * r * depth)
    }

    /** Toroide horizontal. */
    fun torus(cx: Float, cy: Float, cz: Float, radius: Float, tube: Float, segments: Int, sides: Int) {
        fun point(i: Int, j: Int): Vector3 {
            val a = MathUtils.PI2 * i / segments
            val b = MathUtils.PI2 * j / sides
            val r = radius + tube * cos(b)
            return Vector3(cx + cos(a) * r, cy + tube * sin(b), cz + sin(a) * r)
        }
        for (i in 0 until segments) {
            val mid = MathUtils.PI2 * (i + 0.5f) / segments
            val inside = Vector3(cx + cos(mid) * radius, cy, cz + sin(mid) * radius)
            for (j in 0 until sides) quadOut(point(i, j), point(i + 1, j), point(i + 1, j + 1), point(i, j + 1), inside)
        }
    }

    /**
     * Prisma cónico facetado a través de varias secciones a lo largo de +Y.
     * [square] > 2 aplana los costados; [faces] elige qué caras laterales se emiten (franjas de color).
     */
    fun loft(sides: Int, vararg rings: Ring, square: Float = 2f, caps: Boolean = true, faces: (Int) -> Boolean = { true }) {
        fun point(ring: Ring, i: Int): Vector3 {
            val a = MathUtils.PI2 * (i + 0.5f) / sides
            val c = cos(a)
            val s = sin(a)
            val x = abs(c).pow(2f / square) * (if (c < 0f) -1f else 1f)
            val z = abs(s).pow(2f / square) * (if (s < 0f) -1f else 1f)
            return Vector3(ring.x + x * ring.rx, ring.y, ring.z + z * ring.rz)
        }
        for (k in 0 until rings.size - 1) {
            val a = rings[k]
            val b = rings[k + 1]
            val inside = Vector3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2)
            for (i in 0 until sides) if (faces(i)) quadOut(point(a, i), point(a, i + 1), point(b, i + 1), point(b, i), inside)
        }
        if (!caps) return
        val first = rings.first()
        val last = rings.last()
        val middle = Vector3(first.x, (first.y + last.y) / 2, first.z)
        for (i in 0 until sides) {
            triOut(Vector3(first.x, first.y, first.z), point(first, i), point(first, i + 1), middle)
            triOut(Vector3(last.x, last.y, last.z), point(last, i), point(last, i + 1), middle)
        }
    }

    /** Copa de árbol: icosaedro con los vértices desplazados de forma reproducible. */
    fun foliage(center: Vector3, radius: Float, seed: Int) {
        val jitter = { p: Vector3 ->
            val n = sin(p.x * 12.9f + p.y * 78.2f + p.z * 37.7f + seed) * 43758.547f
            p.scl(radius * (0.82f + 0.32f * (n - floor(n))))
        }
        fun face(a: Vector3, b: Vector3, c: Vector3) =
            triOut(jitter(Vector3(a)).add(center), jitter(Vector3(b)).add(center), jitter(Vector3(c)).add(center), center)
        val t = (1f + sqrt(5f)) / 2f
        val p = icosahedron(t)
        for (f in ICOSAHEDRON.indices step 3) {
            val a = p[ICOSAHEDRON[f]]
            val b = p[ICOSAHEDRON[f + 1]]
            val c = p[ICOSAHEDRON[f + 2]]
            face(a, b, c)
        }
    }

    private fun icosahedron(t: Float): Array<Vector3> {
        val p = arrayOf(
            Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
            Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
            Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f)
        )
        p.forEach { it.nor() }
        return p
    }

    /** Rectángulo horizontal mirando hacia arriba. */
    fun floorRect(x0: Float, z0: Float, x1: Float, z1: Float, y: Float) {
        val a = Vector3(x0, y, z1)
        val b = Vector3(x1, y, z1)
        val c = Vector3(x1, y, z0)
        val d = Vector3(x0, y, z0)
        tri(a, b, c)
        tri(a, c, d)
    }

    companion object {
        private val ICOSAHEDRON = intArrayOf(
            0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
            1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
            3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
            4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1
        )
    }
}

/**
 * Reúne las piezas de color liso de la cancha en secciones: todo se dibuja con una sola llamada y cada sección se
 * puede ocultar por separado. Se construye fuera del hilo GL.
 */
class FlatGeometry {
    val vertices = GdxFloatArray(4096 * STRIDE)
    val sections = ArrayList<IndexRange>()

    fun lit(color: Color, draw: FlatMesh.() -> Unit): FlatGeometry {
        FlatMesh(vertices, color, false).draw()
        return this
    }

    /** Pieza con luz propia. */
    fun glow(color: Color, draw: FlatMesh.() -> Unit): FlatGeometry {
        FlatMesh(vertices, color, true).draw()
        return this
    }

    /** Cierra la sección actual: lo dibujado desde el cierre anterior. */
    fun section(): FlatGeometry {
        val start = sections.lastOrNull()?.let { it.offset + it.count } ?: 0
        sections.add(IndexRange(start, vertices.size / STRIDE - start))
        return this
    }

    companion object {
        const val STRIDE = 7
    }
}

/** Malla por secciones: solo se reescriben los índices cuando cambia lo que se ve. */
class SectionMesh(
    vertices: GdxFloatArray, private val sections: List<IndexRange>, private val material: Material, vararg attributes: VertexAttribute
) : RenderableProvider, Disposable {
    private val stride = attributes.sumOf { it.sizeInBytes } / 4
    private val mesh = Mesh(Mesh.VertexDataType.VertexBufferObject, false, vertices.size / stride, vertices.size / stride, *attributes)
    private val order = ShortArray(vertices.size / stride)
    private var visible = -1

    /** Colocación en el mundo de toda la malla. */
    val transform = Matrix4()
    private var count = 0

    init {
        check(order.size < Short.MAX_VALUE) { "Malla de ${order.size} vértices" }
        mesh.setVertices(vertices.items, 0, vertices.size)
    }

    /** Bit k encendido: la sección k se dibuja. */
    fun show(mask: Int) {
        if (mask == visible) return
        visible = mask
        count = 0
        sections.forEachIndexed { k, section ->
            if (mask and (1 shl k) != 0) for (i in 0 until section.count) order[count++] = (section.offset + i).toShort()
        }
        if (count > 0) mesh.setIndices(order, 0, count)
    }

    override fun getRenderables(renderables: GdxArray<Renderable>, pool: Pool<Renderable>) {
        if (count == 0) return
        val r = pool.obtain()
        r.meshPart.set("cancha", mesh, 0, count, GL20.GL_TRIANGLES)
        r.worldTransform.set(transform)
        r.material = material
        r.bones = null
        renderables.add(r)
    }

    override fun dispose() = mesh.dispose()
}
