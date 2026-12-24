package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs

/** Media cancha 3x3 y su entorno callejero: reja, gradas, farolas y ciudad de fondo. */
class CourtRenderer(private val textures: ProceduralTextures) : Disposable {
    private val sceneModel = buildScene()
    private val floorModel = buildFloor()
    private val glassModel = buildGlass()
    private val casterModel = buildCasters()
    private val backWireModel = buildWire(alongX = true, Court.FENCE_BACK_Z)
    private val sideWireModel = buildWire(alongX = false, Court.FENCE_X)
    private val frontWireModel = buildWire(alongX = true, Court.FENCE_FRONT_Z)
    private val sideModel = buildSide()
    private val frontModel = buildFront()

    private val scene = ModelInstance(sceneModel)
    private val floor = ModelInstance(floorModel)
    private val glass = ModelInstance(glassModel)
    private val casters = ModelInstance(casterModel)
    private val backWire = ModelInstance(backWireModel)
    private val rightWire = ModelInstance(sideWireModel)
    private val leftWire = ModelInstance(sideWireModel).apply { transform.setToRotation(Vector3.Y, 180f).setTranslation(0f, 0f, SIDE_CENTER * 2f) }
    private val frontWire = ModelInstance(frontWireModel)
    private val right = ModelInstance(sideModel)
    private val left = ModelInstance(sideModel).apply { transform.setToRotation(Vector3.Y, 180f).setTranslation(0f, 0f, SIDE_CENTER * 2f) }
    private val front = ModelInstance(frontModel)

    /** Las caras de la jaula que quedan entre la cámara y la cancha no se dibujan. */
    fun renderOpaque(batch: ModelBatch, environment: Environment) {
        val eye = batch.camera.position
        batch.render(scene, environment)
        batch.render(floor, environment)
        batch.render(backWire, environment)
        if (eye.x < Court.FENCE_X - CULL_MARGIN) {
            batch.render(right, environment)
            batch.render(rightWire, environment)
        }
        if (eye.x > -Court.FENCE_X + CULL_MARGIN) {
            batch.render(left, environment)
            batch.render(leftWire, environment)
        }
        if (eye.z < Court.FENCE_FRONT_Z - CULL_MARGIN && batch.camera.direction.z > -0.2f) {
            batch.render(front, environment)
            batch.render(frontWire, environment)
        }
    }

    /** Aro, tablero y soporte para el mapa de sombras. */
    fun renderCasters(batch: ModelBatch) = batch.render(casters)

    fun renderGlass(batch: ModelBatch, environment: Environment) = batch.render(glass, environment)

    override fun dispose() {
        sceneModel.dispose()
        floorModel.dispose()
        glassModel.dispose()
        casterModel.dispose()
        backWireModel.dispose()
        sideWireModel.dispose()
        frontWireModel.dispose()
        sideModel.dispose()
        frontModel.dispose()
    }

    private fun buildScene(): Model = FlatModel()
        .lit(Palette.APRON) { apron() }
        .lit(Palette.STEEL) {
            support()
            fence(Court.FENCE_BACK_Z)
            for (x in LAMP_X) lampPost(x)
        }
        .lit(Palette.RIM) { rim() }
        .lit(Palette.IVORY) { boardFrame() }
        .lit(Palette.TRUNK) { for (i in TREES.indices step 4) trunk(TREES[i], TREES[i + 1], TREES[i + 2]) }
        .lit(Palette.LEAF) { trees(0f) }
        .lit(Palette.LEAF_WARM) { trees(1f) }
        .part(FlatMesh.emissive(Palette.BUILDING_FAR)) { skyline(-66f, 17, 10f, 12f, 71) }
        .part(FlatMesh.emissive(Palette.BUILDING_MID)) { skyline(-50f, 15, 9f, 6.5f, 47) }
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
        }
        .lit(Palette.CONCRETE) {
            val x = Court.FENCE_X + 0.75f
            for (step in 0..2) {
                val h = 0.42f * (step + 1)
                box(x + step * 0.7f, h / 2, SIDE_CENTER, 0.7f, h, 7.5f)
            }
        }
        .lit(Palette.WOOD) {
            // Tablones de asiento en cada escalón.
            for (step in 0..2) {
                val x = Court.FENCE_X + 0.75f + step * 0.7f
                for (plank in 0..1) box(x - 0.14f + plank * 0.24f, 0.42f * (step + 1) + 0.025f, SIDE_CENTER, 0.19f, 0.05f, 7.3f)
            }
        }
        .lit(Palette.CORAL) {
            for (end in -1..1 step 2) box(Court.FENCE_X + 0.395f, 0.21f, SIDE_CENTER + end * 2.4f, 0.02f, 0.20f, 2.0f)
        }
        .end()

    private fun buildFront(): Model = FlatModel().lit(Palette.STEEL) { fence(Court.FENCE_FRONT_Z) }.end()

    private fun buildFloor(): Model = textured(Material(TextureAttribute.createDiffuse(textures.court))) {
        val x = Court.FENCE_X
        // u de -1 a 1: el envoltorio en espejo refleja la mitad izquierda.
        rect(
            corner(-x, 0f, Court.FENCE_FRONT_Z, Vector3.Y, -1f, 1f),
            corner(x, 0f, Court.FENCE_FRONT_Z, Vector3.Y, 1f, 1f),
            corner(x, 0f, Court.FENCE_BACK_Z, Vector3.Y, 1f, 0f),
            corner(-x, 0f, Court.FENCE_BACK_Z, Vector3.Y, -1f, 0f)
        )
    }

    private fun buildGlass(): Model = textured(translucent(textures.board)) {
        val x = Court.BOARD_HALF_WIDTH
        val z = Court.BOARD_Z
        rect(
            corner(-x, Court.BOARD_MIN_Y, z, Vector3.Z, 0f, 1f),
            corner(x, Court.BOARD_MIN_Y, z, Vector3.Z, 1f, 1f),
            corner(x, Court.BOARD_MAX_Y, z, Vector3.Z, 1f, 0f),
            corner(-x, Court.BOARD_MAX_Y, z, Vector3.Z, 0f, 0f)
        )
    }

    /** Paño de malla romboidal entre los postes. */
    private fun buildWire(alongX: Boolean, at: Float): Model = textured(translucent(textures.chain)) {
        val a = if (alongX) -Court.FENCE_X else Court.FENCE_FRONT_Z
        val b = if (alongX) Court.FENCE_X else Court.FENCE_BACK_Z
        val u = abs(b - a) / LINK
        val v = FENCE_HEIGHT / LINK
        val normal = if (alongX) Vector3.Z else Vector3(-1f, 0f, 0f)
        fun point(t: Float, y: Float, tu: Float, tv: Float) =
            if (alongX) corner(t, y, at, normal, tu, tv) else corner(at, y, t, normal, tu, tv)
        rect(point(a, 0f, 0f, 0f), point(b, 0f, u, 0f), point(b, FENCE_HEIGHT, u, v), point(a, FENCE_HEIGHT, 0f, v))
    }

    private fun buildCasters(): Model = FlatModel().lit(Palette.STEEL) {
        support()
        rim()
        box(0f, (Court.BOARD_MIN_Y + Court.BOARD_MAX_Y) / 2, Court.BOARD_Z, Court.BOARD_HALF_WIDTH * 2f, Court.BOARD_MAX_Y - Court.BOARD_MIN_Y, 0.04f)
    }.end()

    private fun translucent(texture: Texture) = Material(
        TextureAttribute.createDiffuse(texture),
        BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, 1f),
        DepthTestAttribute(GL20.GL_LEQUAL, false),
        IntAttribute.createCullFace(GL20.GL_NONE)
    )

    private fun textured(material: Material, draw: MeshPartBuilder.() -> Unit): Model {
        val builder = ModelBuilder()
        builder.begin()
        val attributes = (Usage.Position or Usage.Normal or Usage.TextureCoordinates).toLong()
        builder.part("textured", GL20.GL_TRIANGLES, attributes, material).draw()
        return builder.end()
    }

    private fun corner(x: Float, y: Float, z: Float, normal: Vector3, u: Float, v: Float) =
        MeshPartBuilder.VertexInfo().set(Vector3(x, y, z), normal, null, Vector2(u, v))

    /** Terreno exterior alrededor de la losa de la cancha. */
    private fun FlatMesh.apron() = floorRect(-70f, -75f, 70f, 40f, -0.02f)

    private fun FlatMesh.trunk(x: Float, z: Float, size: Float) = loft(
        6, Ring(0f, 0.17f * size, 0.17f * size, z, x), Ring(0.5f * size, 0.11f * size, 0.11f * size, z, x),
        Ring(2.4f * size, 0.07f * size, 0.07f * size, z, x + 0.1f)
    )

    /** Copas en tres volúmenes; [kind] separa las verdes de las otoñales. */
    private fun FlatMesh.trees(kind: Float) {
        for (i in TREES.indices step 4) {
            if (TREES[i + 3] != kind) continue
            val x = TREES[i]
            val z = TREES[i + 1]
            val s = TREES[i + 2]
            foliage(Vector3(x, 2.9f * s, z), 1.25f * s, i)
            foliage(Vector3(x + 0.75f * s, 3.5f * s, z + 0.25f), 0.85f * s, i + 1)
            foliage(Vector3(x - 0.65f * s, 3.7f * s, z - 0.2f), 0.90f * s, i + 2)
        }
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
    }

    private fun FlatMesh.lampPost(x: Float) {
        prism(0f, 0.5f, 0.16f, 0.12f, 6, cx = x, cz = LAMP_Z)
        prism(0.5f, LAMP_Y, 0.08f, 0.055f, 6, cx = x, cz = LAMP_Z)
        box(x * (1f + LAMP_INSET) / 2f, LAMP_Y, LAMP_Z + 0.17f, 0.6f, 0.07f, 0.40f)
        box(x * LAMP_INSET, LAMP_Y - 0.02f, LAMP_Z + 0.35f, 0.52f, 0.12f, 0.34f)
    }

    companion object {
        private const val FENCE_HEIGHT = 3.4f
        private const val LINK = 0.17f
        private const val CULL_MARGIN = 0.3f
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
