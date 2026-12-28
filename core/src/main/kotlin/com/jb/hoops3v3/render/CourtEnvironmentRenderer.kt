package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.FloatArray as GdxFloatArray
import com.jb.hoops3v3.physics.BreakawayRim
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.sin

/** Todo lo de una cancha que se puede preparar sin GPU: geometría, público y texturas. */
class CourtScenery(val theme: CourtTheme) {
    val solid = CourtSculptor(theme).sculpt()
    val casters = CourtSculptor(theme).casters()
    val rim = CourtSculptor(theme).rim()
    val crowd = CrowdPaint(theme)
}

/** Cancha montada en la GPU: una llamada para todo el color liso, una por textura y una para las rejas. */
class CourtEnvironmentRenderer(val theme: CourtTheme, textures: ProceduralTextures, scenery: CourtScenery, paint: CourtPaint) : Disposable {
    private val floorTexture = PaintedTexture(paint.floor, Texture.TextureWrap.ClampToEdge, 4f)
    private val muralTexture = PaintedTexture(paint.mural, Texture.TextureWrap.ClampToEdge, 2f)
    private val boardTexture = textures.board
    private val chainTexture = textures.chain
    private val solid = SectionMesh(
        scenery.solid.vertices, scenery.solid.sections, Material(ColorAttribute.createDiffuse(Color.WHITE)),
        VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute.ColorPacked()
    )
    private val casters = SectionMesh(
        scenery.casters.vertices, scenery.casters.sections, Material(ColorAttribute.createDiffuse(Color.WHITE)),
        VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute.ColorPacked()
    ).apply { show(1) }
    private val rim = SectionMesh(
        scenery.rim.vertices, scenery.rim.sections, Material(ColorAttribute.createDiffuse(Color.WHITE)),
        VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute.ColorPacked()
    ).apply { show(1) }
    private val wires = buildWires()
    private val floorModel = buildFloor()
    private val muralModel = buildMural()
    private val glassModel = buildGlass()
    val crowd = CrowdStand(theme, scenery.crowd)
    private val floor = ModelInstance(floorModel)
    private val mural = ModelInstance(muralModel)
    private val glass = ModelInstance(glassModel)

    /** Sustituye el suelo y el muro provisionales por los de resolución completa. */
    fun refine(paint: CourtPaint) {
        floorTexture.replace(paint.floor)
        muralTexture.replace(paint.mural)
    }

    /** Dobla el aro por su bisagra lo que diga la física. */
    fun flex(state: BreakawayRim) {
        rim.transform.setToTranslation(0f, Court.HOOP_Y, BreakawayRim.HINGE_Z)
            .rotateRad(Vector3.X, state.angle).translate(0f, -Court.HOOP_Y, -BreakawayRim.HINGE_Z)
    }

    /** Las caras de la jaula que quedan entre la cámara y la cancha no se dibujan. */
    fun renderOpaque(batch: ModelBatch, environment: Environment) {
        val eye = batch.camera.position
        val right = eye.x < Court.FENCE_X - CULL_MARGIN
        val left = eye.x > -Court.FENCE_X + CULL_MARGIN
        val front = eye.z < Court.FENCE_FRONT_Z - CULL_MARGIN && batch.camera.direction.z > -0.2f
        val mask = 1 or (if (right) 2 else 0) or (if (left) 4 else 0) or (if (front) 8 else 0)
        solid.show(mask)
        wires.show(mask)
        crowd.showRight = right
        crowd.showLeft = left
        batch.render(solid, environment)
        batch.render(rim, environment)
        batch.render(floor, environment)
        batch.render(mural, environment)
        batch.render(crowd, environment)
        batch.render(wires, environment)
    }

    /** Aro, tablero y soporte para el mapa de sombras. */
    fun renderCasters(batch: ModelBatch) {
        batch.render(casters)
        batch.render(rim)
    }

    fun renderGlass(batch: ModelBatch, environment: Environment) = batch.render(glass, environment)

    override fun dispose() {
        solid.dispose()
        casters.dispose()
        rim.dispose()
        wires.dispose()
        floorModel.dispose()
        muralModel.dispose()
        glassModel.dispose()
        floorTexture.dispose()
        muralTexture.dispose()
        crowd.dispose()
    }

    private fun buildMural(): Model = textured(Material(TextureAttribute.createDiffuse(muralTexture.texture))) {
        val x = WALL_WIDTH / 2
        rect(
            corner(-x, 0f, WALL_Z, Vector3.Z, 0f, 1f), corner(x, 0f, WALL_Z, Vector3.Z, 1f, 1f),
            corner(x, WALL_HEIGHT, WALL_Z, Vector3.Z, 1f, 0f), corner(-x, WALL_HEIGHT, WALL_Z, Vector3.Z, 0f, 0f)
        )
    }

    private fun buildFloor(): Model = textured(Material(TextureAttribute.createDiffuse(floorTexture.texture), ColorAttribute.createSpecular(sheen()))) {
        val x = Court.FENCE_X
        rect(
            corner(-x, 0f, Court.FENCE_FRONT_Z, Vector3.Y, 0f, 1f),
            corner(x, 0f, Court.FENCE_FRONT_Z, Vector3.Y, 1f, 1f),
            corner(x, 0f, Court.FENCE_BACK_Z, Vector3.Y, 1f, 0f),
            corner(-x, 0f, Court.FENCE_BACK_Z, Vector3.Y, 0f, 0f)
        )
    }

    /** Reflejo del suelo: sol cálido de tarde y brillo húmedo y frío de noche. */
    private fun sheen() = Color(theme.horizon).lerp(Palette.LAMP, 0.45f).mul(0.30f + 0.08f * theme.stars)

    private fun buildGlass(): Model = textured(translucent(boardTexture)) {
        val x = Court.BOARD_HALF_WIDTH
        val z = Court.BOARD_Z
        rect(
            corner(-x, Court.BOARD_MIN_Y, z, Vector3.Z, 0f, 1f),
            corner(x, Court.BOARD_MIN_Y, z, Vector3.Z, 1f, 1f),
            corner(x, Court.BOARD_MAX_Y, z, Vector3.Z, 1f, 0f),
            corner(-x, Court.BOARD_MAX_Y, z, Vector3.Z, 0f, 0f)
        )
    }

    /** Paños de malla romboidal: fondo, derecha, izquierda y frente, en el mismo orden que las secciones del [CourtSculptor]. */
    private fun buildWires(): SectionMesh {
        val out = GdxFloatArray()
        val sections = ArrayList<IndexRange>()
        fun panel(x0: Float, z0: Float, x1: Float, z1: Float, nx: Float, nz: Float) {
            val u = (abs(x1 - x0) + abs(z1 - z0)) / LINK
            val v = CourtSculptor.FENCE_HEIGHT / LINK
            for (k in intArrayOf(0, 1, 2, 0, 2, 3)) {
                val far = k == 1 || k == 2
                val top = k >= 2
                out.addAll(if (far) x1 else x0, if (top) CourtSculptor.FENCE_HEIGHT else 0f, if (far) z1 else z0)
                out.addAll(nx, 0f, nz)
                out.addAll(if (far) u else 0f, if (top) v else 0f)
            }
            sections.add(IndexRange(sections.size * 6, 6))
        }
        val x = Court.FENCE_X
        panel(-x, Court.FENCE_BACK_Z, x, Court.FENCE_BACK_Z, 0f, 1f)
        panel(x, Court.FENCE_FRONT_Z, x, Court.FENCE_BACK_Z, -1f, 0f)
        panel(-x, Court.FENCE_FRONT_Z, -x, Court.FENCE_BACK_Z, 1f, 0f)
        panel(-x, Court.FENCE_FRONT_Z, x, Court.FENCE_FRONT_Z, 0f, 1f)
        return SectionMesh(out, sections, translucent(chainTexture), VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute.TexCoords(0))
    }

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

    private companion object {
        const val LINK = 0.17f
        const val CULL_MARGIN = 0.3f
        const val WALL_Z = CourtSculptor.WALL_Z
        const val WALL_HEIGHT = CourtSculptor.WALL_HEIGHT
        const val WALL_WIDTH = CourtSculptor.WALL_WIDTH
    }
}
