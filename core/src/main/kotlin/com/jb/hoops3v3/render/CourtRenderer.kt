package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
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
import kotlin.math.max

/** Media cancha 3x3 y su entorno callejero: reja, muro pintado, gradas, farolas y paisaje de cada [CourtTheme]. */
class CourtRenderer(val theme: CourtTheme, private val textures: ProceduralTextures, paint: CourtPaint) : Disposable {
    private val floorTexture = PaintedTexture(paint.floor, Texture.TextureWrap.MirroredRepeat, 8f)
    private val muralTexture = PaintedTexture(paint.mural, Texture.TextureWrap.ClampToEdge, 4f)
    private val sceneModel = buildScene()
    private val floorModel = buildFloor()
    private val muralModel = buildMural()
    private val glassModel = buildGlass()
    private val casterModel = buildCasters()
    private val backWireModel = buildWire(alongX = true, Court.FENCE_BACK_Z)
    private val sideWireModel = buildWire(alongX = false, Court.FENCE_X)
    private val frontWireModel = buildWire(alongX = true, Court.FENCE_FRONT_Z)
    private val sideModel = buildSide()
    private val frontModel = buildFront()

    private val scene = ModelInstance(sceneModel)
    private val floor = ModelInstance(floorModel)
    private val mural = ModelInstance(muralModel)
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
        batch.render(mural, environment)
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
        muralModel.dispose()
        glassModel.dispose()
        floorTexture.dispose()
        muralTexture.dispose()
        casterModel.dispose()
        backWireModel.dispose()
        sideWireModel.dispose()
        frontWireModel.dispose()
        sideModel.dispose()
        frontModel.dispose()
    }

    private fun buildScene(): Model {
        val model = FlatModel()
            .lit(theme.apron) { floorRect(-70f, -75f, 70f, 40f, -0.02f) }
            .lit(Palette.STEEL) {
                support()
                fence(Court.FENCE_BACK_Z)
                for (x in LAMP_X) lampPost(x)
            }
            .lit(Palette.RIM) { rim() }
            .lit(Palette.IVORY) {
                boardFrame()
                box(0f, WALL_HEIGHT + 0.05f, WALL_Z - 0.12f, WALL_WIDTH + 0.2f, 0.10f, 0.34f)
            }
            .lit(Palette.CONCRETE) { box(0f, WALL_HEIGHT / 2, WALL_Z - 0.13f, WALL_WIDTH, WALL_HEIGHT, 0.24f) }
            .part(FlatMesh.emissive(theme.buildingFar)) { skyline(-66f, 17, 10f, 12f, 71) }
            .part(FlatMesh.emissive(theme.buildingMid)) { skyline(-50f, 15, 9f, 6.5f, 47) }
            .part(FlatMesh.emissive(theme.buildingNear)) { skyline(-36f, 13, 8f, 3.5f, 23) }
            .part(FlatMesh.emissive(Palette.SUN_YELLOW)) { windows() }
            .part(FlatMesh.emissive(Palette.LAMP)) {
                for (x in LAMP_X) box(x * LAMP_INSET, LAMP_Y - 0.10f, LAMP_Z + 0.35f, 0.42f, 0.06f, 0.26f)
                if (theme.scenery == Scenery.ROOFTOP || theme.scenery == Scenery.FINAL) stringLights()
            }
        when (theme.scenery) {
            Scenery.PARK -> grove(model, 1f)
            Scenery.BRIDGE -> {
                grove(model, 0.75f)
                model.part(FlatMesh.emissive(Color(theme.buildingNear).lerp(theme.paintA, 0.18f))) { bridge() }
            }
            Scenery.ROOFTOP -> rooftop(model)
            Scenery.FINAL -> {
                grove(model, 0.9f)
                pennants(model)
            }
        }
        return model.end()
    }

    private fun grove(model: FlatModel, size: Float) {
        model.lit(Palette.TRUNK) { for (i in TREES.indices step 4) trunk(TREES[i], TREES[i + 1], TREES[i + 2] * size) }
            .lit(theme.leaf) { trees(0f, size) }
            .lit(theme.leafAlt) { trees(1f, size) }
    }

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
            val y1 = cable(x + 1.5f)
            box(x + 0.75f, (y0 + y1) / 2, z, 1.55f, abs(y1 - y0) + 0.24f, 0.3f)
            box(x, (y0 + 6.4f) / 2, z, 0.10f, max(y0 - 6.4f, 0.1f), 0.1f)
            x += 1.5f
        }
    }

    private fun cable(x: Float): Float {
        val a = abs(x)
        val t = if (a < 17f) a / 17f else max(0f, 1f - (a - 17f) / 31f)
        return 7.4f + 11.4f * t * t
    }

    /** Azotea: depósito de agua, climatizadores y salida de escalera. */
    private fun rooftop(model: FlatModel) {
        model.lit(Palette.WOOD) {
            loft(10, Ring(3.2f, 1.25f, 1.25f, -6.2f, -9.5f), Ring(5.6f, 1.20f, 1.20f, -6.2f, -9.5f))
        }.lit(theme.buildingNear) {
            loft(10, Ring(5.6f, 1.38f, 1.38f, -6.2f, -9.5f), Ring(6.6f, 0.10f, 0.10f, -6.2f, -9.5f))
            for (dx in -1..1 step 2) for (dz in -1..1 step 2) box(-9.5f + dx * 0.8f, 1.6f, -6.2f + dz * 0.8f, 0.14f, 3.2f, 0.14f)
        }.lit(Palette.CONCRETE) {
            box(8.6f, 1.7f, -6.4f, 4.2f, 3.4f, 3f)
            for (i in 0..3) box(-3.6f + i * 2.6f, 0.65f, -5.6f, 1.6f, 1.3f, 1.2f)
        }.lit(Palette.STEEL) {
            box(8.6f, 3.5f, -6.4f, 4.6f, 0.2f, 3.4f)
            for (i in 0..3) prism(1.3f, 1.38f, 0.5f, 0.5f, 10, cx = -3.6f + i * 2.6f, cz = -5.6f)
        }.lit(theme.paintB) { box(8.6f, 1.2f, -4.88f, 1.1f, 2.3f, 0.06f) }
    }

    /** Guirnalda de bombillas entre las farolas. */
    private fun FlatMesh.stringLights() {
        for (row in 0..1) for (i in 0..18) {
            val t = i / 18f
            val x = (t - 0.5f) * Court.FENCE_X * 1.9f
            val sag = (2f * t - 1f) * (2f * t - 1f)
            prism(4.55f + 1.2f * sag, 4.67f + 1.2f * sag, 0.05f, 0.03f, 5, cx = x, cz = if (row == 0) LAMP_Z + 0.2f else Court.FENCE_FRONT_Z)
        }
    }

    /** Banderines de la final en las tintas de la cancha. */
    private fun pennants(model: FlatModel) {
        val tints = arrayOf(theme.paintA, theme.paintB, Palette.IVORY)
        for ((k, tint) in tints.withIndex()) model.lit(tint) {
            for (i in k until 34 step 3) {
                val x = -Court.FENCE_X + (i + 0.5f) * Court.FENCE_X * 2f / 34f
                val a = Vector3(x - 0.22f, FENCE_HEIGHT - 0.02f, Court.FENCE_BACK_Z + 0.06f)
                val b = Vector3(x + 0.22f, FENCE_HEIGHT - 0.02f, Court.FENCE_BACK_Z + 0.06f)
                val c = Vector3(x, FENCE_HEIGHT - 0.52f, Court.FENCE_BACK_Z + 0.06f)
                tri(a, c, b)
                tri(a, b, c)
            }
        }
    }

    private fun buildMural(): Model = textured(Material(TextureAttribute.createDiffuse(muralTexture.texture))) {
        val x = WALL_WIDTH / 2
        rect(
            corner(-x, 0f, WALL_Z, Vector3.Z, 0f, 1f), corner(x, 0f, WALL_Z, Vector3.Z, 1f, 1f),
            corner(x, WALL_HEIGHT, WALL_Z, Vector3.Z, 1f, 0f), corner(-x, WALL_HEIGHT, WALL_Z, Vector3.Z, 0f, 0f)
        )
    }

    /** Lateral derecho: reja y grada. El izquierdo es el mismo modelo girado. */
    private fun buildSide(): Model = crowd(FlatModel())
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
        .lit(theme.paintA) {
            for (end in -1..1 step 2) box(Court.FENCE_X + 0.395f, 0.21f, SIDE_CENTER + end * 2.4f, 0.02f, 0.20f, 2.0f)
        }
        .end()

    /** Público sentado: siluetas facetadas, casi vacío en el barrio y lleno en la final. */
    private fun crowd(model: FlatModel): FlatModel {
        val density = when (theme.scenery) {
            Scenery.PARK -> 0.24f
            Scenery.BRIDGE -> 0.36f
            Scenery.ROOFTOP -> 0.45f
            Scenery.FINAL -> 0.88f
        }
        val shirts = arrayOf(theme.paintA, theme.paintB, theme.paintC, Palette.IVORY, theme.rivalMain)
        val skins = arrayOf("A8683F", "E0A37A", "6F4331", "C98B62")
        for (step in 0..2) for (seat in 0 until SEATS) {
            val id = step * SEATS + seat
            if (hash(id, 11) > density) continue
            val x = Court.FENCE_X + 0.80f + step * 0.7f
            val y = 0.42f * (step + 1) + 0.05f
            val z = SIDE_CENTER + (seat - (SEATS - 1) / 2f) * 0.74f + (hash(id, 3) - 0.5f) * 0.2f
            val skin = Color.valueOf(skins[(hash(id, 5) * 3.99f).toInt()])
            model.lit(shirts[(hash(id, 7) * 4.99f).toInt()]) {
                loft(6, Ring(y, 0.17f, 0.20f, z, x), Ring(y + 0.36f, 0.15f, 0.22f, z, x), Ring(y + 0.52f, 0.07f, 0.09f, z, x))
            }
            model.lit(skin) { loft(6, Ring(y + 0.52f, 0.07f, 0.07f, z, x), Ring(y + 0.64f, 0.11f, 0.10f, z, x), Ring(y + 0.78f, 0.06f, 0.06f, z, x)) }
            model.lit(Palette.INK) {
                loft(6, Ring(y + 0.66f, 0.115f, 0.105f, z, x + 0.02f), Ring(y + 0.80f, 0.07f, 0.07f, z, x + 0.02f))
                for (leg in -1..1 step 2) box(x - 0.30f, y + 0.02f, z + leg * 0.09f, 0.42f, 0.13f, 0.12f)
            }
        }
        return model
    }

    private fun buildFront(): Model = FlatModel().lit(Palette.STEEL) { fence(Court.FENCE_FRONT_Z) }.end()

    private fun buildFloor(): Model = textured(Material(TextureAttribute.createDiffuse(floorTexture.texture))) {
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

    private fun FlatMesh.trunk(x: Float, z: Float, size: Float) = loft(
        6, Ring(0f, 0.17f * size, 0.17f * size, z, x), Ring(0.5f * size, 0.11f * size, 0.11f * size, z, x),
        Ring(2.4f * size, 0.07f * size, 0.07f * size, z, x + 0.1f)
    )

    /** Copas en tres volúmenes; [kind] separa las verdes de las otoñales. */
    private fun FlatMesh.trees(kind: Float, size: Float) {
        for (i in TREES.indices step 4) {
            if (TREES[i + 3] != kind) continue
            val x = TREES[i]
            val z = TREES[i + 1]
            val s = TREES[i + 2] * size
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
        private const val WALL_Z = -2.75f
        private const val WALL_HEIGHT = 2.3f
        private const val WALL_WIDTH = 18.4f
        private const val SEATS = 10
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
