package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max

/** Modela la cancha con color liso: fondo, laterales y frente en secciones separadas para poder ocultarlas. */
class CourtSculptor(private val theme: CourtTheme) {
    fun sculpt(): FlatGeometry {
        val out = FlatGeometry()
        backdrop(out)
        out.section()
        for (side in 1 downTo -1 step 2) {
            stand(out, side.toFloat())
            out.section()
        }
        out.lit(Palette.STEEL) { fence(Court.FENCE_FRONT_Z) }.section()
        return out
    }

    /** Aro y su placa, aparte: es lo único de la canasta que se mueve ([com.jb.hoops3v3.physics.BreakawayRim]). */
    fun rim(): FlatGeometry = FlatGeometry().lit(Palette.RIM) { rim(16, 4) }.section()

    /** Silueta de tablero y soporte para el mapa de sombras. */
    fun casters(): FlatGeometry = FlatGeometry().lit(Palette.STEEL) {
        support()
        box(0f, (Court.BOARD_MIN_Y + Court.BOARD_MAX_Y) / 2, Court.BOARD_Z, Court.BOARD_HALF_WIDTH * 2f, Court.BOARD_MAX_Y - Court.BOARD_MIN_Y, 0.04f)
    }.section()

    private fun backdrop(out: FlatGeometry) {
        out.lit(theme.apron) { floorRect(-70f, -75f, 70f, 40f, -0.02f) }
            .lit(Color(theme.paintA).lerp(Palette.INK, 0.25f)) { support() }
            .lit(Palette.STEEL) {
                fence(Court.FENCE_BACK_Z)
                for (x in LAMP_X) lampPost(x)
            }
            .lit(Palette.LINE) {
                boardFrame()
                beam(0f, WALL_HEIGHT + 0.05f, WALL_Z - 0.12f, WALL_WIDTH + 0.2f, 0.10f, 0.34f)
            }
            .glow(theme.buildingFar) { skyline(-66f, 17, 10f, 12f, 71) }
            .glow(theme.buildingMid) { skyline(-50f, 15, 9f, 6.5f, 47) }
            .glow(theme.buildingNear) { skyline(-36f, 13, 8f, 3.5f, 23) }
            .glow(Palette.SUN_YELLOW) { windows() }
            .glow(Palette.LAMP) {
                for (x in LAMP_X) box(x * LAMP_INSET, LAMP_Y - 0.11f, LAMP_Z + 0.35f, 0.44f, 0.05f, 0.30f)
                if (theme.scenery == Scenery.ROOFTOP || theme.scenery == Scenery.FINAL) stringLights()
            }
        when (theme.scenery) {
            Scenery.PARK -> grove(out, 1f)
            Scenery.BRIDGE -> {
                grove(out, 0.75f)
                out.glow(Color(theme.buildingNear).lerp(theme.paintA, 0.18f)) { bridge() }
            }
            Scenery.ROOFTOP -> rooftop(out)
            Scenery.FINAL -> {
                grove(out, 0.9f)
                pennants(out)
            }
        }
    }

    /** Lateral [s] (1 derecha, -1 izquierda): postes de la reja y grada de tres escalones. */
    private fun stand(out: FlatGeometry, s: Float) {
        val length = Court.FENCE_FRONT_Z - Court.FENCE_BACK_Z
        out.lit(Palette.STEEL) {
            for (i in 0..6) prism(0f, FENCE_HEIGHT, 0.05f, 0.05f, 4, cx = s * Court.FENCE_X, cz = Court.FENCE_BACK_Z + length * i / 6f)
            for (y in RAILS) beam(s * Court.FENCE_X, y, SIDE_CENTER, 0.05f, 0.05f, length)
        }.lit(Palette.CONCRETE) {
            for (step in 0..2) {
                val h = 0.42f * (step + 1)
                box(s * (Court.FENCE_X + 0.75f + step * 0.7f), h / 2, SIDE_CENTER, 0.7f, h, 7.5f)
            }
        }.lit(Palette.WOOD) {
            for (step in 0..2) beam(s * (Court.FENCE_X + 0.73f + step * 0.7f), 0.42f * (step + 1) + 0.025f, SIDE_CENTER, 0.42f, 0.05f, 7.3f)
        }.lit(theme.paintA) {
            for (end in -1..1 step 2) beam(s * (Court.FENCE_X + 0.395f), 0.21f, SIDE_CENTER + end * 2.4f, 0.02f, 0.20f, 2.0f)
        }
    }

    private fun grove(out: FlatGeometry, size: Float) {
        out.lit(Palette.TRUNK) { for (i in TREES.indices step 4) trunk(TREES[i], TREES[i + 1], TREES[i + 2] * size) }
            .lit(deep(theme.leaf)) { trees(0f, size, 0) }
            .lit(theme.leaf) { trees(0f, size, 1) }
            .lit(deep(theme.leafAlt)) { trees(1f, size, 0) }
            .lit(theme.leafAlt) { trees(1f, size, 1) }
    }

    private fun deep(color: Color) = Color(color).lerp(theme.shade, 0.30f)

    /** Puente colgante al fondo: dos torres, tablero y cables. */
    private fun FlatMesh.bridge() {
        val z = -28f
        box(0f, 6.4f, z, 110f, 0.9f, 1.2f)
        for (side in -1..1 step 2) {
            val x = side * 17f
            for (leg in -1..1 step 2) box(x + leg * 1.7f, 9.5f, z, 0.9f, 19f, 1.2f)
            for (y in floatArrayOf(9.5f, 14f, 18.4f)) box(x, y, z, 3.6f, 0.8f, 1.0f)
        }
        var x = -48f
        while (x < 48f) {
            val y0 = cable(x)
            val y1 = cable(x + 3f)
            val low = Vector3(x, y0 - 0.14f, z + 0.15f)
            val high = Vector3(x + 3f, y1 + 0.14f, z + 0.15f)
            tri(low, Vector3(x + 3f, y1 - 0.14f, z + 0.15f), high)
            tri(low, high, Vector3(x, y0 + 0.14f, z + 0.15f))
            card(x - 0.05f, 6.4f, x + 0.05f, max(y0, 6.5f), z)
            x += 3f
        }
    }

    private fun cable(x: Float): Float {
        val a = abs(x)
        val t = if (a < 17f) a / 17f else max(0f, 1f - (a - 17f) / 31f)
        return 7.4f + 11.4f * t * t
    }

    /** Azotea: depósito de agua, climatizadores y salida de escalera. */
    private fun rooftop(out: FlatGeometry) {
        out.lit(Palette.WOOD) {
            loft(8, Ring(3.2f, 1.25f, 1.25f, -6.2f, -9.5f), Ring(5.6f, 1.20f, 1.20f, -6.2f, -9.5f))
        }.lit(theme.buildingNear) {
            loft(8, Ring(5.6f, 1.38f, 1.38f, -6.2f, -9.5f), Ring(6.6f, 0.10f, 0.10f, -6.2f, -9.5f))
            for (dx in -1..1 step 2) for (dz in -1..1 step 2) box(-9.5f + dx * 0.8f, 1.6f, -6.2f + dz * 0.8f, 0.14f, 3.2f, 0.14f)
        }.lit(Palette.CONCRETE) {
            box(8.6f, 1.7f, -6.4f, 4.2f, 3.4f, 3f)
            for (i in 0..3) box(-3.6f + i * 2.6f, 0.65f, -5.6f, 1.6f, 1.3f, 1.2f)
        }.lit(Palette.STEEL) {
            box(8.6f, 3.5f, -6.4f, 4.6f, 0.2f, 3.4f)
            for (i in 0..3) prism(1.3f, 1.38f, 0.5f, 0.5f, 6, caps = true, cx = -3.6f + i * 2.6f, cz = -5.6f)
        }.lit(theme.paintB) { box(8.6f, 1.2f, -4.88f, 1.1f, 2.3f, 0.06f) }
    }

    /** Guirnalda de bombillas entre las farolas. */
    private fun FlatMesh.stringLights() {
        for (row in 0..1) for (i in 0..14) {
            val t = i / 14f
            val x = (t - 0.5f) * Court.FENCE_X * 1.9f
            val sag = (2f * t - 1f) * (2f * t - 1f)
            prism(4.55f + 1.2f * sag, 4.67f + 1.2f * sag, 0.06f, 0.03f, 3, cx = x, cz = if (row == 0) LAMP_Z + 0.2f else Court.FENCE_FRONT_Z)
        }
    }

    /** Banderines de la final en las tintas de la cancha. */
    private fun pennants(out: FlatGeometry) {
        val tints = arrayOf(theme.paintA, theme.paintB, Palette.IVORY)
        for ((k, tint) in tints.withIndex()) out.lit(tint) {
            for (i in k until 34 step 3) {
                val x = -Court.FENCE_X + (i + 0.5f) * Court.FENCE_X * 2f / 34f
                val a = Vector3(x - 0.22f, FENCE_HEIGHT - 0.02f, Court.FENCE_BACK_Z + 0.06f)
                val b = Vector3(x + 0.22f, FENCE_HEIGHT - 0.02f, Court.FENCE_BACK_Z + 0.06f)
                val c = Vector3(x, FENCE_HEIGHT - 0.52f, Court.FENCE_BACK_Z + 0.06f)
                tri(a, b, c)
            }
        }
    }

    /** Tronco curvado con una horquilla. */
    private fun FlatMesh.trunk(x: Float, z: Float, size: Float) = loft(
        5, Ring(0f, 0.22f * size, 0.22f * size, z, x), Ring(0.4f * size, 0.13f * size, 0.13f * size, z, x), Ring(2.7f * size, 0.07f * size, 0.07f * size, z, x + 0.08f), caps = false
    )

    /** Copas de cuatro volúmenes facetados: [layer] 0 la masa en sombra y 1 los penachos al sol; [kind] el tipo de hoja. */
    private fun FlatMesh.trees(kind: Float, size: Float, layer: Int) {
        for (i in TREES.indices step 4) {
            if (TREES[i + 3] != kind) continue
            val x = TREES[i]
            val z = TREES[i + 1]
            val s = TREES[i + 2] * size
            if (layer == 0) {
                foliage(Vector3(x - 0.25f * s, 2.95f * s, z), 1.30f * s, i)
                foliage(Vector3(x + 0.80f * s, 3.05f * s, z + 0.20f * s), 0.78f * s, i + 1)
            } else {
                foliage(Vector3(x + 0.30f * s, 3.72f * s, z + 0.22f * s), 0.84f * s, i + 3)
                foliage(Vector3(x - 0.48f * s, 3.80f * s, z + 0.12f * s), 0.70f * s, i + 5)
            }
        }
    }

    private fun FlatMesh.support() {
        prism(0f, Court.POLE_HEIGHT, Court.POLE_RADIUS, Court.POLE_RADIUS, 6, cz = Court.POLE_Z)
        val back = Court.BOARD_Z - 0.05f
        val length = back - Court.POLE_Z
        beam(0f, 3.42f, Court.POLE_Z + length / 2, 0.10f, 0.12f, length)
        beam(0f, 3.08f, Court.POLE_Z + length / 2, 0.08f, 0.08f, length)
        box(0f, 3.25f, back + 0.01f, 0.50f, 0.50f, 0.04f)
    }

    private fun FlatMesh.rim(segments: Int, sides: Int) {
        torus(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z, Court.R_RIM, Court.R_TUBE * 1.15f, segments, sides)
        val ringBack = Court.HOOP_Z - Court.R_RIM
        box(0f, Court.HOOP_Y - 0.005f, (Court.BOARD_Z + ringBack) / 2, 0.14f, 0.015f, ringBack - Court.BOARD_Z)
        box(0f, Court.HOOP_Y - 0.05f, Court.BOARD_Z + 0.012f, 0.16f, 0.12f, 0.02f)
    }

    private fun FlatMesh.boardFrame() {
        rectFrame(-Court.BOARD_HALF_WIDTH, Court.BOARD_MIN_Y, Court.BOARD_HALF_WIDTH, Court.BOARD_MAX_Y, 0.05f, 0.03f)
    }

    private fun FlatMesh.rectFrame(x0: Float, y0: Float, x1: Float, y1: Float, t: Float, depth: Float) {
        val z = Court.BOARD_Z
        val cx = (x0 + x1) / 2
        val cy = (y0 + y1) / 2
        box(cx, y0 + t / 2, z, x1 - x0, t, depth)
        box(cx, y1 - t / 2, z, x1 - x0, t, depth)
        box(x0 + t / 2, cy, z, t, y1 - y0 - 2 * t, depth)
        box(x1 - t / 2, cy, z, t, y1 - y0 - 2 * t, depth)
    }

    /** Variación reproducible de la silueta urbana. */
    private fun hash(i: Int, seed: Int): Float {
        var h = i * 374761393 + seed * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    private fun FlatMesh.skyline(z: Float, count: Int, spacing: Float, minHeight: Float, seed: Int) {
        for (i in 0 until count) {
            val height = minHeight + hash(i, seed) * 9f
            val width = spacing * (0.62f + 0.33f * hash(i, seed + 1))
val x = (i - (count - 1) / 2f) * spacing
            card(x - width / 2, 0f, x + width / 2, height, z + 2.5f)
        }
    }

    private fun FlatMesh.windows() {
        for (i in 0 until 13) {
            val height = 3.5f + hash(i, 23) * 9f
            val cx = (i - 6f) * 8f
            var y = 2.2f
            var row = 0
            while (y < height - 1f) {
                for (c in -1..1) {
                    if (hash(i * 31 + row * 7 + c, 5) > 0.62f) card(cx + c * 1.5f - 0.35f, y - 0.4f, cx + c * 1.5f + 0.35f, y + 0.4f, -33.4f)
                }
                y += 1.7f
                row++
            }
        }
    }

    /** Postes y travesaños de un frente de la jaula. */
    private fun FlatMesh.fence(z: Float) {
        val width = Court.FENCE_X * 2f
        for (i in 0..8) prism(0f, FENCE_HEIGHT + 0.06f, 0.052f, 0.052f, 4, cx = -Court.FENCE_X + width * i / 8f, cz = z)
        for (y in RAILS) beam(0f, y, z, width, 0.05f, 0.05f)
    }

    /** Farola urbana: base con anillos, mástil ahusado, brazo curvo y pantalla acampanada. */
    private fun FlatMesh.lampPost(x: Float) {
        loft(6, Ring(0f, 0.20f, 0.20f, LAMP_Z, x), Ring(0.55f, 0.11f, 0.11f, LAMP_Z, x), caps = false)
        prism(0.5f, LAMP_Y - 0.15f, 0.085f, 0.055f, 5, cx = x, cz = LAMP_Z)
        val head = x * LAMP_INSET
        box((x + head) / 2f, LAMP_Y - 0.02f, LAMP_Z + 0.18f, abs(head - x) + 0.10f, 0.08f, 0.40f)
        loft(6, Ring(LAMP_Y - 0.08f, 0.34f, 0.24f, LAMP_Z + 0.35f, head), Ring(LAMP_Y + 0.12f, 0.09f, 0.07f, LAMP_Z + 0.35f, head))
    }

    companion object {
        const val FENCE_HEIGHT = 3.4f
        const val WALL_Z = -2.75f
        const val WALL_HEIGHT = 2.3f
        const val WALL_WIDTH = 18.4f
        private const val SIDE_CENTER = (Court.FENCE_BACK_Z + Court.FENCE_FRONT_Z) / 2f
        private val RAILS = floatArrayOf(0.12f, 1.7f, FENCE_HEIGHT)

        /** x, z, tamaño, tipo de copa. */
        private val TREES = floatArrayOf(
            -11.5f, -4.4f, 1.25f, 0f, -6.4f, -5.2f, 1.05f, 1f, -2.9f, -6.0f, 1.2f, 0f, 3.6f, -5.6f, 1.1f, 0f,
            6.9f, -4.8f, 1.2f, 1f, 11.8f, -4.2f, 1.3f, 0f, -13.4f, 1.5f, 1.2f, 1f, -13.8f, 7.5f, 1.35f, 0f,
            13.6f, 2.2f, 1.25f, 0f, 14.0f, 8.4f, 1.3f, 1f
        )

        const val LAMP_Y = 6.2f
        const val LAMP_Z = Court.FENCE_BACK_Z - 0.6f
        const val LAMP_INSET = 0.94f
        val LAMP_X = floatArrayOf(-Court.FENCE_X + 0.3f, Court.FENCE_X - 0.3f)
    }
}
