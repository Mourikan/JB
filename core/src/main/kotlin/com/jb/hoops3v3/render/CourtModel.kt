package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.acos

/** Media cancha 3x3, soporte, aro y ciudad de fondo. */
object CourtModel {
    private const val LINE = 0.05f
    private const val Y_COURT = 0f
    private const val Y_KEY = 0.004f
    private const val Y_LINE = 0.008f

    fun buildScene(): Model = FlatModel()
        .part(FlatMesh.diffuse(Palette.APRON)) { apron() }
        .part(FlatMesh.diffuse(Palette.ASPHALT)) {
            floorRect(-Court.HALF_WIDTH - 1.2f, -1.6f, Court.HALF_WIDTH + 1.2f, Court.LENGTH + 1.2f, Y_COURT)
        }
        .part(FlatMesh.diffuse(Palette.KEY)) {
            floorRect(-Court.KEY_HALF_WIDTH, 0f, Court.KEY_HALF_WIDTH, Court.KEY_LENGTH, Y_KEY)
        }
        .part(FlatMesh.diffuse(Palette.IVORY)) { lines() }
        .part(FlatMesh.diffuse(Palette.STEEL)) { support() }
        .part(FlatMesh.diffuse(Palette.RIM)) { rim() }
        .part(FlatMesh.diffuse(Palette.IVORY)) { boardFrame() }
        .part(FlatMesh.emissive(Palette.BUILDING_FAR)) { skyline(-52f, 15, 9f, 7f, 71) }
        .part(FlatMesh.emissive(Palette.BUILDING_NEAR)) { skyline(-36f, 13, 8f, 3.5f, 23) }
        .part(FlatMesh.emissive(Palette.WINDOW)) { windows() }
        .part(FlatMesh.diffuse(Palette.STEEL)) { fence() }
        .end()

    fun buildGlass(): Model {
        val material = Material(
            ColorAttribute.createDiffuse(Palette.GLASS),
            BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, 0.28f),
            IntAttribute.createCullFace(GL20.GL_NONE)
        )
        return FlatModel().part(material) {
            val z = Court.BOARD_Z
            val a = Vector3(-Court.BOARD_HALF_WIDTH, Court.BOARD_MIN_Y, z)
            val b = Vector3(Court.BOARD_HALF_WIDTH, Court.BOARD_MIN_Y, z)
            val c = Vector3(Court.BOARD_HALF_WIDTH, Court.BOARD_MAX_Y, z)
            val d = Vector3(-Court.BOARD_HALF_WIDTH, Court.BOARD_MAX_Y, z)
            tri(a, b, c)
            tri(a, c, d)
        }.end()
    }

    /** Teselado porque la niebla de libGDX se evalúa por vértice. */
    private fun FlatMesh.apron() {
        val cell = 5f
        for (ix in -14 until 14) {
            for (iz in -14 until 8) floorRect(ix * cell, iz * cell, (ix + 1) * cell, (iz + 1) * cell, -0.02f)
        }
    }

    private fun FlatMesh.lines() {
        val w = Court.HALF_WIDTH
        val l = Court.LENGTH
        val k = Court.KEY_HALF_WIDTH
        floorRect(-w, 0f, w, LINE, Y_LINE)
        floorRect(-w, l - LINE, w, l, Y_LINE)
        floorRect(-w, 0f, -w + LINE, l, Y_LINE)
        floorRect(w - LINE, 0f, w, l, Y_LINE)

        floorRect(-k, 0f, -k + LINE, Court.KEY_LENGTH, Y_LINE)
        floorRect(k - LINE, 0f, k, Court.KEY_LENGTH, Y_LINE)
        floorRect(-k, Court.KEY_LENGTH - LINE, k, Court.KEY_LENGTH, Y_LINE)
        floorArc(0f, Court.KEY_LENGTH, Court.FREE_THROW_RADIUS, LINE, 0f, 180f, 28, Y_LINE)

        // Arco de 6.75 m completo hasta la línea de fondo. El borde exterior marca el límite del triple.
        val r = Court.THREE_POINT_RADIUS - LINE / 2
        val below = 90f - acos(Court.HOOP_Z / r) * MathUtils.radiansToDegrees
        floorArc(Court.HOOP_X, Court.HOOP_Z, r, LINE, -below, 180f + below, 72, Y_LINE)

        val nc = Court.NO_CHARGE_RADIUS
        floorArc(Court.HOOP_X, Court.HOOP_Z, nc, LINE, 0f, 180f, 24, Y_LINE)
        floorRect(-nc - LINE / 2, Court.BOARD_Z, -nc + LINE / 2, Court.HOOP_Z, Y_LINE)
        floorRect(nc - LINE / 2, Court.BOARD_Z, nc + LINE / 2, Court.HOOP_Z, Y_LINE)
    }

    private fun FlatMesh.support() {
        prism(0f, Court.POLE_HEIGHT, Court.POLE_RADIUS, Court.POLE_RADIUS, 8, cz = Court.POLE_Z)
        val back = Court.BOARD_Z - 0.05f
        val length = back - Court.POLE_Z
        box(0f, 3.42f, Court.POLE_Z + length / 2, 0.10f, 0.12f, length)
        box(0f, 3.08f, Court.POLE_Z + length / 2, 0.08f, 0.08f, length)
        box(0f, 3.25f, back + 0.01f, 0.50f, 0.50f, 0.04f)
    }

    private fun FlatMesh.rim() {
        torus(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z, Court.R_RIM, Court.R_TUBE, 24, 6)
        val ringBack = Court.HOOP_Z - Court.R_RIM
        box(0f, Court.HOOP_Y - 0.005f, (Court.BOARD_Z + ringBack) / 2, 0.14f, 0.015f, ringBack - Court.BOARD_Z)
        box(0f, Court.HOOP_Y - 0.05f, Court.BOARD_Z + 0.012f, 0.16f, 0.12f, 0.02f)
    }

    private fun FlatMesh.boardFrame() {
        rectFrame(-Court.BOARD_HALF_WIDTH, Court.BOARD_MIN_Y, Court.BOARD_HALF_WIDTH, Court.BOARD_MAX_Y, 0.05f, 0.03f)
        rectFrame(-0.295f, 3.05f, 0.295f, 3.50f, 0.05f, 0.012f)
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
            box((i - (count - 1) / 2f) * spacing, height / 2, z, width, height, 5f)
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
                    if (hash(i * 31 + row * 7 + c, 5) > 0.62f) box(cx + c * 1.5f, y, -33.48f, 0.7f, 0.8f, 0.04f)
                }
                y += 1.7f
                row++
            }
        }
    }

    private fun FlatMesh.fence() {
        val z = -5f
        for (i in -8..8) prism(0f, 3.2f, 0.04f, 0.04f, 5, cx = i * 2f, cz = z)
        for (y in floatArrayOf(0.15f, 1.65f, 3.2f)) box(0f, y, z, 32f, 0.05f, 0.05f)
    }
}
