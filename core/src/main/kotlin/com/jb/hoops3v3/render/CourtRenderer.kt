package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.physics.Court
import kotlin.math.acos

/** Media cancha 3x3 y su entorno callejero: reja, gradas, farolas y ciudad de fondo. */
class CourtRenderer : Disposable {
    private val sceneModel = buildScene()
    private val glassModel = buildGlass()
    private val sideModel = buildSide()
    private val frontModel = buildFront()

    private val scene = ModelInstance(sceneModel)
    private val glass = ModelInstance(glassModel)
    private val right = ModelInstance(sideModel)
    private val left = ModelInstance(sideModel).apply { transform.setToRotation(Vector3.Y, 180f).setTranslation(0f, 0f, SIDE_CENTER * 2f) }
    private val front = ModelInstance(frontModel)

    /** Las caras de la jaula que quedan entre la cámara y la cancha no se dibujan. */
    fun renderOpaque(batch: ModelBatch, environment: Environment) {
        val eye = batch.camera.position
        batch.render(scene, environment)
        if (eye.x < Court.FENCE_X - CULL_MARGIN) batch.render(right, environment)
        if (eye.x > -Court.FENCE_X + CULL_MARGIN) batch.render(left, environment)
        if (eye.z < Court.FENCE_FRONT_Z - CULL_MARGIN) batch.render(front, environment)
    }

    fun renderGlass(batch: ModelBatch, environment: Environment) = batch.render(glass, environment)

    override fun dispose() {
        sceneModel.dispose()
        glassModel.dispose()
        sideModel.dispose()
        frontModel.dispose()
    }

    private fun buildScene(): Model = FlatModel()
        .lit(Palette.APRON) { apron() }
        .lit(Palette.ASPHALT) {
            floorRect(-Court.FENCE_X, Court.FENCE_BACK_Z, Court.FENCE_X, Court.FENCE_FRONT_Z, Y_COURT)
        }
        .lit(Palette.KEY) {
            floorRect(-Court.KEY_HALF_WIDTH, 0f, Court.KEY_HALF_WIDTH, Court.KEY_LENGTH, Y_KEY)
        }
        .lit(Palette.IVORY) { lines() }
        .lit(Palette.STEEL) {
            support()
            fence(Court.FENCE_BACK_Z)
            for (x in LAMP_X) lampPost(x)
        }
        .lit(Palette.RIM) { rim() }
        .lit(Palette.IVORY) { boardFrame() }
        .part(FlatMesh.emissive(Palette.BUILDING_FAR)) { skyline(-52f, 15, 9f, 7f, 71) }
        .part(FlatMesh.emissive(Palette.BUILDING_NEAR)) { skyline(-36f, 13, 8f, 3.5f, 23) }
        .part(FlatMesh.emissive(Palette.WINDOW)) { windows() }
        .part(FlatMesh.emissive(Palette.LAMP)) {
            for (x in LAMP_X) box(x * LAMP_INSET, LAMP_Y - 0.10f, LAMP_Z + 0.35f, 0.42f, 0.06f, 0.26f)
        }
        .end()

    /** Lateral derecho: reja y grada. El izquierdo es el mismo modelo girado. */
    private fun buildSide(): Model = FlatModel()
        .lit(Palette.STEEL) {
            val length = Court.FENCE_FRONT_Z - Court.FENCE_BACK_Z
            val x = Court.FENCE_X
            for (i in 0..6) prism(0f, FENCE_HEIGHT, 0.045f, 0.045f, 5, cx = x, cz = Court.FENCE_BACK_Z + length * i / 6f)
            for (y in RAILS) box(x, y, SIDE_CENTER, 0.05f, 0.05f, length)
            val wires = (length / WIRE_SPACING).toInt()
            for (i in 1 until wires) {
                box(x, FENCE_HEIGHT / 2, Court.FENCE_BACK_Z + length * i / wires, WIRE, FENCE_HEIGHT, WIRE)
            }
        }
        .lit(Palette.CONCRETE) {
            val x = Court.FENCE_X + 0.75f
            for (step in 0..2) {
                val h = 0.42f * (step + 1)
                box(x + step * 0.7f, h / 2, SIDE_CENTER, 0.7f, h, 7.5f)
            }
        }
        .lit(Palette.CORAL) { box(Court.FENCE_X + 0.75f, 0.43f, SIDE_CENTER, 0.55f, 0.03f, 7.3f) }
        .end()

    private fun buildFront(): Model = FlatModel().lit(Palette.STEEL) { fence(Court.FENCE_FRONT_Z) }.end()

    private fun buildGlass(): Model {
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

    private fun FlatMesh.fence(z: Float) {
        val width = Court.FENCE_X * 2f
        for (i in 0..8) prism(0f, FENCE_HEIGHT, 0.045f, 0.045f, 5, cx = -Court.FENCE_X + width * i / 8f, cz = z)
        for (y in RAILS) box(0f, y, z, width, 0.05f, 0.05f)
        val wires = (width / WIRE_SPACING).toInt()
        for (i in 1 until wires) box(-Court.FENCE_X + width * i / wires, FENCE_HEIGHT / 2, z, WIRE, FENCE_HEIGHT, WIRE)
    }

    private fun FlatMesh.lampPost(x: Float) {
        prism(0f, 0.5f, 0.16f, 0.12f, 6, cx = x, cz = LAMP_Z)
        prism(0.5f, LAMP_Y, 0.08f, 0.055f, 6, cx = x, cz = LAMP_Z)
        box(x * (1f + LAMP_INSET) / 2f, LAMP_Y, LAMP_Z + 0.17f, 0.6f, 0.07f, 0.40f)
        box(x * LAMP_INSET, LAMP_Y - 0.02f, LAMP_Z + 0.35f, 0.52f, 0.12f, 0.34f)
    }

    companion object {
        private const val LINE = 0.05f
        private const val Y_COURT = 0f
        private const val Y_KEY = 0.004f
        private const val Y_LINE = 0.008f

        private const val FENCE_HEIGHT = 3.4f
        private const val WIRE_SPACING = 0.55f
        private const val WIRE = 0.012f
        private const val CULL_MARGIN = 0.3f
        private const val SIDE_CENTER = (Court.FENCE_BACK_Z + Court.FENCE_FRONT_Z) / 2f
        private val RAILS = floatArrayOf(0.12f, 1.7f, FENCE_HEIGHT)

        const val LAMP_Y = 6.2f
        const val LAMP_Z = Court.FENCE_BACK_Z - 0.6f
        const val LAMP_INSET = 0.94f
        val LAMP_X = floatArrayOf(-Court.FENCE_X + 0.3f, Court.FENCE_X - 0.3f)
    }
}
