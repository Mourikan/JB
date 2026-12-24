package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Sección de un [FlatMesh.loft]: altura, semiejes y desplazamiento del centro. */
class Ring(val y: Float, val rx: Float, val rz: Float, val z: Float = 0f, val x: Float = 0f)

/**
 * Geometría con flat shading real: cada triángulo tiene vértices propios
 * y una única normal calculada a partir de su cara. Todos llevan [color] si la malla tiene color por vértice.
 */
class FlatMesh(private val builder: MeshPartBuilder, private val color: Color) {
    private val va = MeshPartBuilder.VertexInfo()
    private val vb = MeshPartBuilder.VertexInfo()
    private val vc = MeshPartBuilder.VertexInfo()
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
        builder.triangle(va.set(a, n, color, null), vb.set(b, n, color, null), vc.set(c, n, color, null))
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

    /** Prisma ahusado a lo largo de +Y desde [y0], con sección aplastable en Z. */
    fun prism(y0: Float, y1: Float, r0: Float, r1: Float, sides: Int, depth: Float = 1f, cx: Float = 0f, cz: Float = 0f) {
        val inside = Vector3(cx, (y0 + y1) / 2, cz)
        val bottom = Array(sides) { ringPoint(it, sides, r0, y0, depth, cx, cz) }
        val top = Array(sides) { ringPoint(it, sides, r1, y1, depth, cx, cz) }
        val cb = Vector3(cx, y0, cz)
        val ct = Vector3(cx, y1, cz)
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            quadOut(bottom[i], bottom[j], top[j], top[i], inside)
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

    /** Icosaedro subdividido, escalable por eje. */
    fun icosphere(center: Vector3, scale: Vector3, subdivisions: Int) {
        val p = icosahedron((1f + sqrt(5f)) / 2f)
        for (f in ICOSAHEDRON.indices step 3) {
            subdivide(p[ICOSAHEDRON[f]], p[ICOSAHEDRON[f + 1]], p[ICOSAHEDRON[f + 2]], subdivisions, center, scale)
        }
    }

    private fun subdivide(a: Vector3, b: Vector3, c: Vector3, depth: Int, center: Vector3, scale: Vector3) {
        if (depth == 0) {
            triOut(
                Vector3(a).scl(scale).add(center),
                Vector3(b).scl(scale).add(center),
                Vector3(c).scl(scale).add(center),
                center
            )
            return
        }
        val ab = Vector3(a).add(b).nor()
        val bc = Vector3(b).add(c).nor()
        val ca = Vector3(c).add(a).nor()
        subdivide(a, ab, ca, depth - 1, center, scale)
        subdivide(b, bc, ab, depth - 1, center, scale)
        subdivide(c, ca, bc, depth - 1, center, scale)
        subdivide(ab, bc, ca, depth - 1, center, scale)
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

    /** Casco a lo largo de +Z con sección trapezoidal: z, semiancho abajo, semiancho arriba, y abajo, y arriba y, opcional, centro en x. */
    fun hull(vararg sections: FloatArray) {
        fun shift(s: FloatArray) = if (s.size > 5) s[5] else 0f
        fun corner(s: FloatArray, i: Int) = when (i % 4) {
            0 -> Vector3(shift(s) - s[1], s[3], s[0])
            1 -> Vector3(shift(s) + s[1], s[3], s[0])
            2 -> Vector3(shift(s) + s[2], s[4], s[0])
            else -> Vector3(shift(s) - s[2], s[4], s[0])
        }
        for (k in 0 until sections.size - 1) {
            val a = sections[k]
            val b = sections[k + 1]
            val inside = Vector3((shift(a) + shift(b)) / 2, (a[3] + a[4] + b[3] + b[4]) / 4, (a[0] + b[0]) / 2)
            for (i in 0..3) quadOut(corner(a, i), corner(a, i + 1), corner(b, i + 1), corner(b, i), inside)
        }
        val middle = Vector3(shift(sections[0]), (sections[0][3] + sections[0][4]) / 2, (sections.first()[0] + sections.last()[0]) / 2)
        for (s in arrayOf(sections.first(), sections.last())) quadOut(corner(s, 0), corner(s, 1), corner(s, 2), corner(s, 3), middle)
    }

    /** Copa de árbol: icosaedro subdividido con los vértices desplazados de forma reproducible. */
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
            val ab = Vector3(a).add(b).nor()
            val bc = Vector3(b).add(c).nor()
            val ca = Vector3(c).add(a).nor()
            face(a, ab, ca)
            face(b, bc, ab)
            face(c, ca, bc)
            face(ab, bc, ca)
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

        /** Sin luz: el color sale directamente por el canal emisivo. */
        fun emissive(color: Color) =
            Material(ColorAttribute.createDiffuse(Color.BLACK), ColorAttribute(ColorAttribute.Emissive, color))
    }
}

/**
 * Construye un [Model] con las piezas iluminadas fundidas en una sola malla con color por vértice:
 * una llamada de dibujo por objeto, sin importar cuántos colores tenga.
 */
class FlatModel(rim: Boolean = false) {
    /** El alfa del vértice indica al shader si la pieza recibe contorno de luz (personajes). */
    private val rimAlpha = if (rim) 1f else 0f

    private val lit = ArrayList<Pair<Color, FlatMesh.() -> Unit>>()
    private val special = ArrayList<Pair<Material, FlatMesh.() -> Unit>>()

    fun lit(color: Color, draw: FlatMesh.() -> Unit): FlatModel {
        lit.add(Color(color.r, color.g, color.b, rimAlpha) to draw)
        return this
    }

    /** Pieza con material propio (emisivo o translúcido). */
    fun part(material: Material, draw: FlatMesh.() -> Unit): FlatModel {
        special.add(material to draw)
        return this
    }

    fun end(): Model {
        val builder = ModelBuilder()
        builder.begin()
        if (lit.isNotEmpty()) {
            val attributes = (Usage.Position or Usage.Normal or Usage.ColorPacked).toLong()
            val part = builder.part("lit", GL20.GL_TRIANGLES, attributes, Material(ColorAttribute.createDiffuse(Color.WHITE)))
            for ((color, draw) in lit) FlatMesh(part, color).draw()
        }
        special.forEachIndexed { i, (material, draw) ->
            val attributes = (Usage.Position or Usage.Normal).toLong()
            FlatMesh(builder.part("special$i", GL20.GL_TRIANGLES, attributes, material), Color.WHITE).draw()
        }
        return builder.end()
    }
}
