package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.RenderableProvider
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Array as GdxArray
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.Pool
import com.jb.hoops3v3.animation.AnimationController
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.Pose.Companion.curve
import com.jb.hoops3v3.animation.Pose.Companion.smooth
import com.jb.hoops3v3.animation.Skeleton18
import com.jb.hoops3v3.entities.HairChain
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** Personaje completo: una sola malla continua deformada por el esqueleto y los mechones colgantes. */
class StylizedCharacter(private val look: StreetLook, paint: Pixmap) : RenderableProvider, Disposable {
    private val shape = if (look.gender == Gender.FEMALE) BodyShape(0.178f, 0.096f) else BodyShape(0.216f, 0.100f)
    val animation = AnimationController(shape)
    private val chains = StylizedCharacterMesh.chains(look)
    private val texture = PaintedTexture(paint, Texture.TextureWrap.ClampToEdge, 4f)
    private val body: Mesh
    private val fineCount: Int
    private val inverseBind: Array<Matrix4>
    private val headFrame = Matrix4()
    private val skin = Array(BONES) { Matrix4() }
    private val material = Material(TextureAttribute.createDiffuse(texture.texture), FloatAttribute.createShininess(1f))

    init {
        val bind = Skeleton18(shape)
        bind.bindPose()
        val sculpt = StylizedCharacterMesh(look, shape, bind)
        body = sculpt.build()
        fineCount = sculpt.fineCount
        inverseBind = Array(BONES) { i ->
            if (i < BODY_BONES) Matrix4(bind.world[i]).inv().let { inv ->
                // Proporción de cómic: cabeza, manos y zapatillas algo mayores que en la realidad.
                when (Bone.entries[i]) {
                    Bone.HEAD -> Matrix4().setToScaling(HEAD_SCALE, HEAD_SCALE, HEAD_SCALE).mul(inv)
                    Bone.L_HAND, Bone.R_HAND -> Matrix4().setToScaling(1.10f, 1.10f, 1.10f).mul(inv)
                    Bone.L_FOOT, Bone.R_FOOT -> Matrix4().setToScaling(1.16f, 1f, 1.14f).mul(inv)
                    else -> inv
                }
            }
            else Matrix4().setToTranslation(0f, -StylizedCharacterMesh.LINK * ((i - BODY_BONES) % HairChain.SEGMENTS), 0f)
        }
    }

    /** Desfase del balón dibujado respecto al simulado (carga del mate). */
    val ballOffset: Vector3 get() = animation.ballOffset

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        animation.update(dt, session, player, playerPos, ballPos)
        val world = animation.skeleton.world
        for (i in 0 until BODY_BONES) skin[i].set(world[i]).mul(inverseBind[i])
        headFrame.set(animation.skeleton[Bone.HEAD]).scale(HEAD_SCALE, HEAD_SCALE, HEAD_SCALE)
        chains.forEachIndexed { k, chain ->
            chain.update(dt, headFrame)
            for (j in 0 until HairChain.SEGMENTS) {
                val i = BODY_BONES + k * HairChain.SEGMENTS + j
                skin[i].set(chain.bones[j]).mul(inverseBind[i])
            }
        }
    }

    /** Silueta ligera para el mapa de sombras. */
    val caster = RenderableProvider { renderables, pool -> emit(renderables, pool, fineCount, body.numIndices - fineCount) }

    override fun getRenderables(renderables: GdxArray<Renderable>, pool: Pool<Renderable>) = emit(renderables, pool, 0, fineCount)

    private fun emit(renderables: GdxArray<Renderable>, pool: Pool<Renderable>, offset: Int, count: Int) {
        val r = pool.obtain()
        r.meshPart.set("cuerpo", body, offset, count, GL20.GL_TRIANGLES)
        animation.skeleton.root.getTranslation(r.meshPart.center)
        r.worldTransform.idt()
        r.material = material
        r.bones = skin
        renderables.add(r)
    }

    override fun dispose() {
        body.dispose()
        texture.dispose()
    }

    companion object {
        val BODY_BONES = Bone.entries.size
        val BONES = BODY_BONES + 2 * HairChain.SEGMENTS
        private const val HEAD_SCALE = 1.13f
    }
}

/**
 * Esculpe el cuerpo en la postura de referencia: miembros de doce lados con músculo, esferas en las articulaciones,
 * cabeza modelada, pelo por capas, ropa holgada y zapatillas.
 */
class StylizedCharacterMesh(private val look: StreetLook, private val shape: BodyShape, bind: Skeleton18) {
    private val out = SkinnedMeshBuilder()
    val fineCount: Int get() = out.fineCount
    private val female = look.gender == Gender.FEMALE
    private val hips = bind.joint(Bone.PELVIS, Vector3()).y
    private val headY = hips + BodyShape.HEAD_Y
    private val shoulder = Array(2) { bind.joint(Bone.UPPER_ARMS[it], Vector3()) }
    private val thigh = Array(2) { bind.joint(Bone.THIGHS[it], Vector3()) }
    private val tmp = Vector3()

    fun build(): Mesh {
        torso()
        waist()
        for (side in 0..1) {
            arm(side)
            hand(side)
            leg(side)
            shoe(side)
        }
        head()
        hair()
        return out.build()
    }

    private fun at(x: Float, y: Float, z: Float) = Vector3(x, y, z)
    private fun solid(i: Int): (Float, Float) -> Pair<Float, Float> = { _, _ -> CharacterAtlas.solidU(i) to CharacterAtlas.solidV(i) }

    // ---------------------------------------------------------------- tronco

    /** Reparto vertical entre pelvis, columna, pecho y cuello para una altura sobre la pelvis. */
    private fun spine(center: Vector3, y: Float, w: Float, f: Float, b: Float, length: Float, square: Float = 2f): Section {
        val low = y < 0.165f
        val mid = y < 0.42f
        val (from, to, blend) = when {
            low -> Triple(Bone.PELVIS, Bone.SPINE, smooth(0.00f, 0.15f, y))
            mid -> Triple(Bone.SPINE, Bone.CHEST, smooth(0.18f, 0.32f, y))
            else -> Triple(Bone.CHEST, Bone.NECK, smooth(0.47f, 0.55f, y))
        }
        return Section(center, w, f, b, length, from.ordinal, to.ordinal, blend, square)
    }

    private fun torso() {
        val bare = look.top == Top.SPORT_TOP
        val puff = when (look.top) {
            Top.HOODIE -> 0.016f
            Top.TEE -> 0.009f
            Top.SPORT_TOP -> 0f
        }
        val hem = when (look.top) {
            Top.HOODIE -> -0.085f
            Top.TEE -> -0.125f
            Top.SPORT_TOP -> -0.02f
        }
        fun section(y: Float, extra: Float = puff): Section {
            val w: Float
            val f: Float
            val b: Float
            if (female) {
                w = curve(y, -0.14f, 0.192f, 0.0f, 0.160f, 0.12f, 0.120f, 0.24f, 0.134f, 0.36f, 0.156f, 0.415f, 0.166f, 0.455f, 0.156f, 0.485f, 0.105f, 0.51f, 0.062f, 0.54f, 0.049f, 0.66f, 0.046f)
                f = curve(y, -0.14f, 0.122f, 0.0f, 0.106f, 0.12f, 0.090f, 0.24f, 0.106f, 0.325f, 0.138f, 0.41f, 0.104f, 0.46f, 0.074f, 0.49f, 0.058f, 0.52f, 0.048f, 0.66f, 0.046f)
                b = curve(y, -0.14f, 0.138f, 0.0f, 0.116f, 0.12f, 0.086f, 0.24f, 0.098f, 0.36f, 0.108f, 0.44f, 0.096f, 0.49f, 0.066f, 0.52f, 0.052f, 0.66f, 0.050f)
            } else {
                w = curve(y, -0.14f, 0.196f, 0.0f, 0.168f, 0.12f, 0.154f, 0.25f, 0.178f, 0.35f, 0.202f, 0.415f, 0.208f, 0.455f, 0.194f, 0.485f, 0.136f, 0.51f, 0.082f, 0.54f, 0.064f, 0.66f, 0.060f)
                f = curve(y, -0.14f, 0.126f, 0.0f, 0.116f, 0.12f, 0.108f, 0.25f, 0.124f, 0.35f, 0.142f, 0.42f, 0.116f, 0.46f, 0.090f, 0.49f, 0.072f, 0.52f, 0.060f, 0.66f, 0.057f)
                b = curve(y, -0.14f, 0.138f, 0.0f, 0.118f, 0.12f, 0.106f, 0.25f, 0.120f, 0.36f, 0.130f, 0.44f, 0.116f, 0.49f, 0.082f, 0.52f, 0.068f, 0.66f, 0.063f)
            }
            // La holgura se cierra al llegar al cuello.
            val e = extra * (1f - smooth(0.42f, 0.50f, y))
            val loose = if (bare) 0f else 0.012f * (1f - smooth(-0.05f, 0.20f, y))
            return spine(at(0f, hips + y, 0f), y, w + e + loose, f + e + loose, b + e + loose * 1.9f, (CharacterAtlas.TORSO_TOP - y) / CharacterAtlas.TORSO_SPAN, 2.25f)
        }
        val rings = ArrayList<Section>()
        if (!bare) {
            // Dobladillo vuelto: el borde tiene grosor y no se ve hueco.
            rings.add(section(hem + 0.03f, puff - 0.022f))
            rings.add(section(hem, puff - 0.010f))
        }
        var y = hem + 0.012f
        if (look.top == Top.HOODIE) {
            // Puño elástico más ceñido que la tela que cae encima.
            rings.add(section(hem + 0.005f, puff - 0.004f))
            rings.add(section(-0.030f, puff - 0.004f))
            rings.add(section(-0.012f, puff + 0.012f))
            y = 0.03f
        }
        while (y < 0.66f) {
            rings.add(section(y))
            y += if (y < 0.42f) 0.042f else 0.022f
        }
        out.loft(CharacterAtlas.TORSO, 20, rings)
        if (look.top == Top.HOODIE) hood() else collar()
    }

    /** Capucha caída: anillo grueso alrededor del cuello, más alto por detrás, y dos cordones. */
    private fun hood() {
        val c = CharacterAtlas
        ringAround(0.492f, 0.088f, 0.027f, 0.030f, c.ACCENT, 0.022f)
        out.ellipsoid(at(0f, hips + 0.425f, -0.122f), at(0.112f, 0.092f, 0.052f), Bone.CHEST.ordinal, 12, 8, solid(c.MAIN))
        for (s in -1..1 step 2) strand(
            listOf(at(s * 0.036f, hips + 0.470f, 0.108f), at(s * 0.040f, hips + 0.415f, 0.137f), at(s * 0.042f, hips + 0.340f, 0.166f)),
            floatArrayOf(0.005f, 0.005f, 0.007f), Bone.CHEST.ordinal, c.IVORY
        )
    }

    private fun collar() = ringAround(
        if (look.top == Top.TEE) 0.497f else 0.47f, if (female) 0.068f else 0.082f, 0.011f, 0.011f,
        if (look.top == Top.TEE) CharacterAtlas.DETAIL else CharacterAtlas.SKIN, 0.010f
    )

    /** Toro horizontal en torno al cuello; [tilt] sube la parte trasera. */
    private fun ringAround(y: Float, radius: Float, tube: Float, high: Float, color: Int, tilt: Float) {
        val u = CharacterAtlas.solidU(color)
        val v = CharacterAtlas.solidV(color)
        out.piece()
        val sides = 16
        val around = 7
        val inside = Vector3()
        fun center(i: Int, to: Vector3): Vector3 {
            val a = MathUtils.PI2 * i / sides
            return to.set(sin(a) * radius * 1.12f, hips + y - cos(a) * tilt, cos(a) * radius)
        }
        val grid = Array(sides + 1) { i ->
            val a = MathUtils.PI2 * i / sides
            center(i, inside)
            IntArray(around + 1) { j ->
                val t = MathUtils.PI2 * j / around
                tmp.set(inside).add(sin(a) * cos(t) * tube, sin(t) * high, cos(a) * cos(t) * tube)
                out.vertex(tmp, u, v, Bone.CHEST.ordinal)
            }
        }
        val b = Vector3()
        for (i in 0 until sides) {
            center(i, inside).add(center(i + 1, b)).scl(0.5f)
            for (j in 0 until around) out.quad(grid[i][j], grid[i + 1][j], grid[i + 1][j + 1], grid[i][j + 1], inside)
        }
    }

    /** Pantalón de cintura a ingle. */
    private fun waist() {
        val loose = if (look.bottom == Bottom.SHORTS) 0.012f else 0.007f
        val wide = if (female) 1.03f else 1f
        out.loft(CharacterAtlas.HIPS, 20, listOf(0.085f, 0.075f, 0.035f, 0.0f, -0.04f, -0.08f, -0.115f, -0.135f, -0.150f, -0.165f).mapIndexed { i, y ->
            val w = curve(y, -0.165f, 0.010f, -0.150f, 0.150f, -0.115f, 0.194f, -0.06f, 0.190f, 0.0f, 0.168f, 0.085f, if (female) 0.128f else 0.154f) * wide + loose
            val d = curve(y, -0.165f, 0.010f, -0.150f, 0.085f, -0.115f, 0.117f, -0.05f, 0.120f, 0.02f, 0.108f, 0.085f, 0.098f) + loose
            val shrink = if (i == 0) 0.025f else 0f
            spine(at(0f, hips + y, 0f), y, w - shrink, d - shrink, d * (if (y < 0.02f) 1.14f else 1.02f) - shrink, (0.085f - y) / 0.26f, 2.2f)
        })
    }

    // ---------------------------------------------------------------- miembros

    private fun arm(side: Int) {
        val k = if (female) 0.80f else 1f
        val o = shoulder[side]
        val upper = Bone.UPPER_ARMS[side].ordinal
        val fore = Bone.FOREARMS[side].ordinal
        val hand = Bone.HANDS[side].ordinal
        fun radius(s: Float) = k * curve(
            s, -0.046f, 0.002f, -0.041f, 0.022f, -0.026f, 0.043f, 0.008f, 0.060f, 0.055f, 0.065f, 0.12f, 0.055f, 0.19f, 0.055f,
            0.27f, 0.044f, 0.32f, 0.043f, 0.385f, 0.048f, 0.45f, 0.042f, 0.54f, 0.031f, 0.60f, 0.0285f, 0.64f, 0.028f
        )
        val stops = floatArrayOf(-0.046f, -0.041f, -0.026f, -0.005f, 0.022f, 0.055f, 0.09f, 0.13f, 0.17f, 0.21f, 0.25f, 0.28f, 0.30f, 0.32f, 0.34f, 0.36f, 0.39f, 0.43f, 0.48f, 0.53f, 0.58f, 0.605f, 0.63f)
        out.loft(CharacterAtlas.ARM, 12, stops.map { s ->
            val r = radius(s)
            // Bíceps delante, tríceps detrás.
            val biceps = 0.006f * k * exp(-((s - 0.18f) / 0.06f).let { it * it })
            val length = (s - CharacterAtlas.ARM_START) / CharacterAtlas.ARM_SPAN
            val center = at(o.x, o.y - s, o.z)
            if (s < 0.50f) Section(center, r, r + biceps, r + biceps * 0.7f, length, upper, fore, smooth(0.265f, 0.375f, s))
            else Section(center, r * 1.08f, r * 0.92f, r * 0.92f, length, fore, hand, smooth(0.575f, 0.635f, s))
        })
        joint(at(o.x, o.y - BodyShape.UPPER_ARM, o.z), 0.0435f * k, fore, CharacterAtlas.ARM, (0.32f - CharacterAtlas.ARM_START) / CharacterAtlas.ARM_SPAN)
        if (look.top == Top.TEE) sleeve(o, upper, k)
    }

    /** Rótula interior: rellena el pliegue cuando la articulación se dobla. */
    private fun joint(center: Vector3, r: Float, bone: Int, region: AtlasRegion, length: Float) =
        out.ellipsoid(center, at(r, r, r), bone, 12, 8) { a, _ -> region.u(a, length) to region.v(a, length) }

    /** Manga ancha hasta medio brazo con el borde vuelto. */
    private fun sleeve(o: Vector3, bone: Int, k: Float) {
        val stops = floatArrayOf(-0.058f, -0.052f, -0.034f, -0.005f, 0.04f, 0.09f, 0.14f, 0.185f, 0.187f, 0.165f)
        out.loft(CharacterAtlas.SLEEVE, 14, stops.mapIndexed { i, s ->
            val r = curve(s, -0.058f, 0.002f, -0.052f, 0.027f, -0.034f, 0.052f, 0.004f, 0.072f, 0.06f, 0.081f, 0.187f, 0.090f) * (0.35f + 0.65f * k) - if (i == 9) 0.030f else if (i == 8) 0.006f else 0f
            Section(at(o.x, o.y - s, o.z), r, r, r, (s + 0.076f) / 0.263f, bone)
        })
    }

    /** Palma, cuatro dedos levemente curvados y pulgar. El dorso mira a +Z. */
    private fun hand(side: Int) {
        val o = shoulder[side]
        val bone = Bone.HANDS[side].ordinal
        val k = if (female) 0.86f else 1f
        val wrist = o.y - BodyShape.UPPER_ARM - BodyShape.FOREARM
        val inner = if (side == 0) -1f else 1f
        val rows = arrayOf(floatArrayOf(-0.012f, 0.024f, 0.020f), floatArrayOf(0.02f, 0.030f, 0.020f), floatArrayOf(0.05f, 0.040f, 0.019f), floatArrayOf(0.082f, 0.043f, 0.017f), floatArrayOf(0.100f, 0.038f, 0.013f), floatArrayOf(0.106f, 0.010f, 0.004f))
        out.loft(CharacterAtlas.HAND, 12, rows.map { (s, w, d) ->
            Section(at(o.x, wrist - s * k, o.z - 0.004f * smooth(0.02f, 0.1f, s)), w * k, d * k, d * k, MathUtils.clamp(s / 0.2f, 0f, 1f), bone, bone, 0f, 2.4f)
        })
        val lengths = floatArrayOf(0.070f, 0.080f, 0.076f, 0.060f)
        for (i in 0..3) {
            // El índice queda del lado del pulgar.
            val x = inner * (0.031f - i * 0.0205f) * k
            val l = lengths[i] * k
            finger(at(o.x + x, wrist - 0.092f * k, o.z - 0.003f), at(x * 0.25f, -1f, -0.10f), at(x * 0.1f, -1f, -0.62f), l, 0.0108f * k, bone)
        }
        finger(at(o.x + inner * 0.028f * k, wrist - 0.028f * k, o.z - 0.004f), at(inner * 0.85f, -0.75f, -0.18f), at(inner * 0.30f, -1f, -0.30f), 0.068f * k, 0.0128f * k, bone)
    }

    private fun finger(from: Vector3, first: Vector3, second: Vector3, length: Float, r: Float, bone: Int) {
        first.nor()
        second.nor()
        val knuckle = Vector3(from).mulAdd(first, length * 0.52f)
        val tip = Vector3(knuckle).mulAdd(second, length * 0.48f)
        val points = listOf(Vector3(from).mulAdd(first, -0.012f), from, knuckle, Vector3(knuckle).lerp(tip, 0.72f), tip)
        val radii = floatArrayOf(r * 0.8f, r, r * 0.96f, r * 0.82f, r * 0.10f)
        out.loft(CharacterAtlas.HAND, 7, points.mapIndexed { i, p -> Section(p, radii[i], radii[i], radii[i], 0.5f + 0.125f * i, bone) })
    }

    private fun leg(side: Int) {
        val o = thigh[side]
        val upper = Bone.THIGHS[side].ordinal
        val shin = Bone.SHINS[side].ordinal
        val foot = Bone.FEET[side].ordinal
        val joggers = look.bottom == Bottom.JOGGERS
        val k = if (female) 0.94f else 1f
        fun radius(s: Float): Float = if (joggers) k * curve(
            s, -0.075f, 0.004f, -0.066f, 0.040f, -0.04f, 0.074f, 0.0f, 0.094f, 0.08f, 0.099f, 0.22f, 0.089f, 0.40f, 0.073f, 0.47f, 0.071f,
            0.60f, 0.071f, 0.74f, 0.062f, 0.800f, 0.066f, 0.828f, 0.060f, 0.836f, 0.046f, 0.872f, 0.044f, 0.93f, 0.034f
        ) else k * curve(
            s, -0.075f, 0.004f, -0.066f, 0.036f, -0.04f, 0.068f, 0.0f, 0.084f, 0.08f, 0.087f, 0.22f, 0.077f, 0.38f, 0.058f, 0.46f, 0.055f,
            0.52f, 0.052f, 0.60f, 0.054f, 0.70f, 0.045f, 0.80f, 0.036f, 0.93f, 0.034f
        )
        val stops = floatArrayOf(
            -0.075f, -0.066f, -0.04f, 0.0f, 0.05f, 0.12f, 0.20f, 0.28f, 0.35f, 0.40f, 0.43f, 0.46f, 0.49f, 0.52f, 0.56f, 0.62f, 0.68f, 0.74f,
            0.79f, 0.815f, 0.832f, 0.842f, 0.872f, 0.90f, 0.93f
        )
        out.loft(CharacterAtlas.LEG, 12, stops.map { s ->
            val r = radius(s)
            val calf = (if (joggers) 0.004f else 0.014f) * k * exp(-((s - 0.60f) / 0.085f).let { it * it })
            val quad = 0.010f * k * exp(-((s - 0.18f) / 0.12f).let { it * it })
            val cap = 0.006f * exp(-((s - 0.455f) / 0.035f).let { it * it })
            val length = (s - CharacterAtlas.LEG_START) / CharacterAtlas.LEG_SPAN
            val center = at(o.x, o.y - s, o.z)
            if (s < 0.10f) Section(center, r, r + quad, r + quad * 0.5f, length, Bone.PELVIS.ordinal, upper, smooth(-0.06f, 0.06f, s))
            else if (s < 0.70f) Section(center, r, r + quad + cap, r + calf + quad * 0.5f, length, upper, shin, smooth(0.395f, 0.525f, s))
            else Section(center, r, r, r + calf, length, shin, foot, smooth(0.88f, 0.94f, s))
        })
        joint(at(o.x, o.y - BodyShape.THIGH, o.z), (if (joggers) 0.070f else 0.0555f) * k, shin, CharacterAtlas.LEG, (0.46f - CharacterAtlas.LEG_START) / CharacterAtlas.LEG_SPAN)
        if (!joggers) shorts(o, upper, side)
    }

    /** Pernera ancha hasta la rodilla, abierta por debajo con el borde vuelto. */
    private fun shorts(o: Vector3, bone: Int, side: Int) {
        val out0 = if (side == 0) 1f else -1f
        val stops = floatArrayOf(-0.088f, -0.080f, -0.055f, -0.015f, 0.04f, 0.10f, 0.17f, 0.24f, 0.31f, 0.375f, 0.385f, 0.370f, 0.33f)
        this.out.loft(CharacterAtlas.SHORT, 16, stops.mapIndexed { i, s ->
            val r = curve(s, -0.088f, 0.004f, -0.080f, 0.044f, -0.055f, 0.080f, 0.0f, 0.103f, 0.08f, 0.109f, 0.24f, 0.114f, 0.385f, 0.121f) -
                when (i) {
                    10 -> 0.003f
                    11 -> 0.014f
                    12 -> 0.055f
                    else -> 0f
                }
            Section(at(o.x + out0 * 0.012f * smooth(0f, 0.38f, s), o.y - s, o.z), r * 0.95f, r, r, (s + 0.088f) / 0.473f, Bone.PELVIS.ordinal, bone, smooth(-0.06f, 0.06f, s))
        })
    }

    private fun shoe(side: Int) {
        val o = thigh[side]
        val y = o.y - BodyShape.THIGH - BodyShape.SHIN
        val bone = Bone.FEET[side].ordinal
        val k = if (female) 0.93f else 1f
        val down = Vector3(0f, -1f, 0f)
        val heel = -0.092f
        val toe = 0.200f
        // z, semiancho, suela y empeine respecto al tobillo.
        val rows = arrayOf(
            floatArrayOf(-0.092f, 0.004f, -0.045f, -0.020f), floatArrayOf(-0.088f, 0.024f, -0.066f, 0.012f), floatArrayOf(-0.072f, 0.038f, -0.076f, 0.040f),
            floatArrayOf(-0.040f, 0.0455f, -0.077f, 0.050f), floatArrayOf(-0.005f, 0.0470f, -0.077f, 0.050f), floatArrayOf(0.030f, 0.0475f, -0.077f, 0.034f),
            floatArrayOf(0.065f, 0.0490f, -0.077f, 0.010f), floatArrayOf(0.100f, 0.0520f, -0.077f, -0.010f), floatArrayOf(0.135f, 0.0525f, -0.077f, -0.024f),
            floatArrayOf(0.165f, 0.0470f, -0.075f, -0.032f), floatArrayOf(0.187f, 0.0330f, -0.071f, -0.040f), floatArrayOf(0.198f, 0.0060f, -0.062f, -0.052f)
        )
        out.loft(CharacterAtlas.SHOE, 14, rows.map { (z, w, low, high) ->
            val mid = low * 0.55f + high * 0.45f
            Section(at(o.x, y + mid, o.z + z * k), w * k, mid - low, high - mid, (z - heel) / (toe - heel), bone, bone, 0f, 2.35f)
        }, Vector3.X, down)
        // Suela: labio ancho con puntera levantada.
        val u = AtlasPatch(CharacterAtlas.SOLE)
        out.loft(u.region, 14, listOf(-0.100f, -0.092f, -0.070f, -0.02f, 0.03f, 0.075f, 0.12f, 0.158f, 0.188f, 0.205f, 0.210f).map { z ->
            val w = curve(z, -0.100f, 0.004f, -0.092f, 0.030f, -0.06f, 0.047f, 0.02f, 0.050f, 0.12f, 0.0585f, 0.165f, 0.052f, 0.200f, 0.026f, 0.210f, 0.003f)
            val lift = 0.012f * smooth(0.13f, 0.21f, z)
            Section(at(o.x, y - 0.0665f + lift, o.z + z * k), w * k, 0.0135f, 0.0135f, 0.5f, bone, bone, 0f, 3.4f)
        }, Vector3.X, down)
        // Cuello acolchado y lengüeta.
        val collar = AtlasPatch(CharacterAtlas.INK)
        out.loft(collar.region, 14, listOf(0.018f to 0.040f, 0.045f to 0.0465f, 0.062f to 0.0475f, 0.072f to 0.043f, 0.066f to 0.034f).map { (h, r) ->
            Section(at(o.x, y + h, o.z - 0.012f), r * k, r * k, r * k * 1.05f, 0.5f, bone)
        })
        strand(
            listOf(at(o.x, y + 0.010f, o.z + 0.058f), at(o.x, y + 0.055f, o.z + 0.036f), at(o.x, y + 0.092f, o.z + 0.036f), at(o.x, y + 0.100f, o.z + 0.040f)),
            floatArrayOf(0.018f, 0.021f, 0.019f, 0.003f), bone, CharacterAtlas.DETAIL, 0.42f
        )
    }

    /** Zona mínima de color liso para tubos. */
    private class AtlasPatch(color: Int) {
        val region = AtlasRegion(CharacterAtlas.SOLID.x + (color % 4) * 16 + 4, CharacterAtlas.SOLID.y + (color / 4) * 16 + 4, 8, 8)
    }

    /** Tubo liso por varios puntos; [flat] aplana el fondo. */
    private fun strand(points: List<Vector3>, radii: kotlin.FloatArray, bone: Int, color: Int, flat: Float = 1f) =
        out.loft(AtlasPatch(color).region, 8, points.mapIndexed { i, p -> Section(p, radii[i], radii[i] * flat, radii[i] * flat, 0.5f, bone) })

    // ---------------------------------------------------------------- cabeza

    /** Superficie de la cabeza: [turn] vueltas desde el frente y [y] sobre la articulación. */
    private fun skull(turn: Float, y: Float, to: Vector3): Vector3 {
        val angle = turn * MathUtils.PI2
        val jaw = if (female) 0.93f - 0.05f * (1f - smooth(0f, 0.07f, y)) else 1f
        val w = jaw * curve(
            y, -0.03f, 0.044f, 0.0f, 0.050f, 0.022f, 0.064f, 0.05f, 0.075f, 0.085f, 0.083f, 0.125f, 0.0885f, 0.17f, 0.0895f, 0.205f, 0.082f, 0.232f, 0.063f, 0.252f, 0.036f, 0.262f, 0.012f, 0.264f, 0.001f
        )
        val f = curve(
            y, -0.03f, 0.040f, 0.0f, 0.066f, 0.022f, 0.090f, 0.05f, 0.093f, 0.085f, 0.0955f, 0.125f, 0.0945f, 0.17f, 0.099f, 0.205f, 0.088f, 0.232f, 0.066f, 0.252f, 0.037f, 0.262f, 0.012f, 0.264f, 0.001f
        )
        val b = curve(
            y, -0.03f, 0.052f, 0.0f, 0.058f, 0.05f, 0.076f, 0.10f, 0.098f, 0.15f, 0.108f, 0.19f, 0.103f, 0.225f, 0.080f, 0.252f, 0.040f, 0.262f, 0.013f, 0.264f, 0.001f
        )
        val c = cos(angle)
        to.set(sin(angle) * w, y, c * if (c > 0f) f else b)
        if (c > 0f) {
            val x = turn * MathUtils.PI2 * 0.092f
            val m = abs(x)
            fun bump(cx: Float, cy: Float, sx: Float, sy: Float) = exp(-((m - cx) / sx).let { it * it } - ((y - cy) / sy).let { it * it })
            // Nariz, cuencas, arco de las cejas, pómulos, labios y barbilla.
            val ridge = exp(-(x / 0.0105f).let { it * it }) * curve(y, 0.076f, 0f, 0.090f, 1f, 0.112f, 0.62f, 0.150f, 0.12f, 0.165f, 0f)
            to.z += (if (female) 0.0165f else 0.0205f) * ridge + 0.005f * bump(0.012f, 0.0885f, 0.007f, 0.008f)
            to.z -= 0.0045f * bump(0.036f, 0.136f, 0.022f, 0.022f)
            to.z += (if (female) 0.002f else 0.0045f) * bump(0.032f, 0.160f, 0.022f, 0.009f)
            to.z += 0.0040f * bump(0.052f, 0.100f, 0.018f, 0.016f)
            to.z += (if (female) 0.0065f else 0.0050f) * bump(0f, 0.0615f, 0.020f, 0.011f)
            to.z += (if (female) 0.004f else 0.008f) * bump(0f, 0.020f, 0.022f, 0.014f)
        }
        return to
    }

    private fun head() {
        val rows = floatArrayOf(
            -0.03f, -0.012f, 0.002f, 0.012f, 0.022f, 0.034f, 0.046f, 0.056f, 0.066f, 0.077f, 0.087f, 0.097f, 0.110f, 0.122f, 0.134f, 0.146f, 0.158f, 0.172f,
            0.190f, 0.208f, 0.225f, 0.240f, 0.252f, 0.260f, 0.264f
        )
        out.piece()
        grid(rows, HEAD_SIDES, Bone.HEAD.ordinal, CharacterAtlas.HEAD, { turn, y, to -> skull(turn, y, to) }) { u, y ->
            u to MathUtils.clamp((CharacterAtlas.HEAD_TOP - y) / CharacterAtlas.HEAD_SPAN, 0f, 1f)
        }
        for (s in -1..1 step 2) {
            out.ellipsoid(at(s * 0.090f * (if (female) 0.95f else 1f), headY + 0.116f, -0.006f), at(0.011f, 0.029f, 0.018f), Bone.HEAD.ordinal, 8, 6, solid(CharacterAtlas.SKIN))
            out.ellipsoid(at(s * 0.0985f * (if (female) 0.95f else 1f), headY + 0.117f, -0.003f), at(0.0045f, 0.017f, 0.010f), Bone.HEAD.ordinal, 6, 4, solid(CharacterAtlas.SHADE))
            if (female) out.ellipsoid(at(s * 0.092f, headY + 0.080f, -0.002f), at(0.007f, 0.007f, 0.007f), Bone.HEAD.ordinal, 6, 4, solid(CharacterAtlas.DETAIL))
        }
    }

    /** Superficie de revolución sobre la cabeza con más densidad en el rostro. */
    private fun grid(
        rows: kotlin.FloatArray, sides: Int, bone: Int, region: AtlasRegion,
        point: (Float, Float, Vector3) -> Unit, uv: (Float, Float) -> Pair<Float, Float>
    ) {
        val lines = Array(rows.size) { j ->
            IntArray(sides + 1) { i ->
                val u = i / sides.toFloat()
                point(CharacterAtlas.faceTurn(u), rows[j], tmp)
                tmp.y += headY
                val (a, b) = uv(u, rows[j])
                out.vertex(tmp, region.u(a, b), region.v(a, b), bone)
            }
        }
        val inside = Vector3()
        for (j in 0 until rows.size - 1) {
            inside.set(0f, headY + MathUtils.clamp((rows[j] + rows[j + 1]) / 2f, 0.02f, 0.17f), 0f)
            for (i in 0 until sides) out.quad(lines[j][i], lines[j][i + 1], lines[j + 1][i + 1], lines[j + 1][i], inside)
        }
    }

    // ---------------------------------------------------------------- pelo

    /** Altura del nacimiento del pelo según el giro. */
    private fun hairline(turn: Float): Float {
        val t = abs(turn)
        return 0.196f - 0.100f * smooth(0.095f, 0.215f, t) - 0.066f * smooth(0.27f, 0.42f, t)
    }

    /** Casco que nace pegado a la piel y gana [thick] metros por encima de la línea [edge]. */
    private fun shell(region: AtlasRegion, edge: (Float) -> Float, feather: Float, uv: (Float, Float) -> Pair<Float, Float>, thick: (Float, Float) -> Float, shapeUp: (Vector3) -> Unit = {}) {
        out.piece()
        val rows = kotlin.FloatArray(17) { j -> 0.03f + 0.234f * sin(MathUtils.HALF_PI * j / 16f) }
        val normal = Vector3()
        grid(rows, 30, Bone.HEAD.ordinal, region, { turn, y, to ->
            skull(turn, y, to)
            normal.set(to.x, (to.y - 0.12f) * 0.85f, to.z + 0.004f).nor()
            val above = smooth(-feather * 0.2f, feather, y - edge(turn))
            to.mulAdd(normal, -0.012f + (thick(turn, y) + 0.012f) * above)
            if (above > 0f) shapeUp(to)
        }, uv)
    }

    private val hairUv = { u: Float, y: Float -> u to MathUtils.clamp(1f - (y - 0.03f) / 0.234f, 0f, 1f) }

    private fun hair() {
        val head = Bone.HEAD.ordinal
        when (look.hair) {
            HairStyle.PONYTAIL -> {
                shell(CharacterAtlas.HAIR, ::hairline, 0.018f, hairUv, { _, y -> 0.013f + 0.006f * smooth(0.18f, 0.25f, y) })
                // Mechones sueltos que enmarcan la cara.
                for (s in -1..1 step 2) {
                    lock(s * 0.030f, 0.226f, 0.082f, s * 0.080f, 0.196f, 0.080f, s * 0.099f, 0.120f, 0.044f, s * 0.090f, 0.060f, 0.050f, 0.017f)
                    lock(s * 0.012f, 0.236f, 0.074f, s * 0.052f, 0.216f, 0.098f, s * 0.086f, 0.172f, 0.074f, s * 0.097f, 0.130f, 0.052f, 0.014f)
                }
                out.ellipsoid(at(0f, headY + 0.192f, -0.118f), at(0.034f, 0.034f, 0.026f), head, 12, 8) { a, b -> CharacterAtlas.HAIR.u(a, b) to CharacterAtlas.HAIR.v(a, b) }
                band(at(0f, headY + 0.186f, -0.138f), 0.026f, head)
                tail(0, floatArrayOf(0f, 0.022f, 0.07f, 0.044f, 0.20f, 0.046f, 0.32f, 0.032f, 0.42f, 0.004f), CharacterAtlas.HAIR)
            }
            HairStyle.BRAIDS -> {
                // Trenzas pegadas: surcos de delante atrás.
                shell(CharacterAtlas.HAIR, ::hairline, 0.012f, { u, y -> hairUv(u, y) }, { turn, y ->
                    0.010f + 0.006f * abs(sin(turn * MathUtils.PI2 * 5f)) * smooth(0.0f, 0.03f, y - hairline(turn)) * (1f - smooth(0.24f, 0.262f, y))
                })
                val knots = floatArrayOf(0f, 0.018f, 0.03f, 0.026f, 0.06f, 0.018f, 0.09f, 0.026f, 0.12f, 0.018f, 0.15f, 0.025f, 0.18f, 0.017f, 0.21f, 0.024f, 0.24f, 0.016f, 0.27f, 0.022f, 0.30f, 0.015f, 0.33f, 0.019f, 0.36f, 0.013f, 0.39f, 0.017f, 0.42f, 0.003f)
                for (k in 0..1) tail(k, knots, CharacterAtlas.HAIR)
            }
            HairStyle.AFRO -> shell(CharacterAtlas.HAIR, { hairline(it) + 0.004f }, 0.050f, hairUv, { turn, y ->
                val lump = sin(turn * 44f) * sin(y * 95f) + 0.6f * sin(turn * 75f + 1.3f) * sin(y * 150f + 0.7f)
                (0.064f + 0.012f * smooth(0.16f, 0.25f, y)) + 0.0045f * lump * (1f - smooth(0.245f, 0.262f, y))
            })
            HairStyle.FADE -> shell(CharacterAtlas.HAIR, { max(hairline(it), 0.186f) }, 0.016f, hairUv, { turn, y ->
                0.012f + 0.0025f * sin(turn * 90f) * sin(y * 260f)
            }) { p ->
                // Corte recto por arriba con cantos vivos.
                val lift = smooth(0.205f, 0.235f, p.y)
                p.x *= 1f + 0.22f * lift
                p.z *= 1f + 0.16f * lift
                p.y += (0.296f - 0.10f * p.z - p.y) * lift * 0.80f
            }
            HairStyle.CAP -> {
                val rim = 0.176f
                shell(CharacterAtlas.HAT, { rim - 0.020f * smooth(0.10f, 0.45f, abs(it)) }, 0.005f, { u, y -> u to MathUtils.clamp((y - 0.150f) / 0.114f, 0f, 1f) }, { _, y ->
                    0.015f + 0.010f * smooth(0.20f, 0.25f, y)
                })
                visor(rim)
                out.ellipsoid(at(0f, headY + 0.291f, 0f), at(0.012f, 0.007f, 0.012f), head, 8, 5, solid(CharacterAtlas.DETAIL))
            }
            HairStyle.BANDANA -> {
                shell(CharacterAtlas.HAIR, ::hairline, 0.010f, hairUv, { _, _ -> 0.005f })
                shell(CharacterAtlas.HAT, { 0.172f - 0.055f * smooth(0.12f, 0.48f, abs(it)) }, 0.005f, { u, y -> u to MathUtils.clamp((y - 0.115f) / 0.149f, 0f, 1f) }, { turn, _ ->
                    0.0135f + 0.0022f * sin(turn * 60f)
                })
                out.ellipsoid(at(0f, headY + 0.128f, -0.126f), at(0.026f, 0.020f, 0.018f), head, 10, 6, solid(CharacterAtlas.ACCENT))
                for (k in 0..1) tail(k, floatArrayOf(0f, 0.010f, 0.05f, 0.026f, 0.20f, 0.034f, 0.32f, 0.036f, 0.42f, 0.003f), CharacterAtlas.HAT, 0.20f)
            }
        }
    }

    /** Mechón fijo de cuatro puntos con punta afilada. */
    private fun lock(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, x3: Float, y3: Float, z3: Float, r: Float) {
        val p = arrayOf(at(x0, y0, z0), at(x1, y1, z1), at(x2, y2, z2), at(x3, y3, z3))
        out.loft(CharacterAtlas.HAIR, 8, List(9) { i ->
            val t = i / 8f
            val s = 1f - t
            val q = Vector3().mulAdd(p[0], s * s * s).mulAdd(p[1], 3f * s * s * t).mulAdd(p[2], 3f * s * t * t).mulAdd(p[3], t * t * t)
            val w = r * curve(t, 0f, 0.5f, 0.35f, 1f, 0.7f, 0.70f, 1f, 0.005f)
            Section(q.add(0f, headY, 0f), w * 0.6f, w, w, 0.1f + 0.8f * t, Bone.HEAD.ordinal)
        })
    }

    /** Goma del pelo. */
    private fun band(center: Vector3, r: Float, bone: Int) =
        out.ellipsoid(center, at(r * 1.05f, r * 1.05f, r * 0.55f), bone, 12, 6, solid(CharacterAtlas.DETAIL))

    /** Tubo que cuelga de la cadena [chain]; [profile] da el radio según la distancia a la raíz. */
    private fun tail(chain: Int, profile: kotlin.FloatArray, region: AtlasRegion, flat: Float = 0.86f) {
        val first = StylizedCharacter.BODY_BONES + chain * HairChain.SEGMENTS
        val total = LINK * HairChain.SEGMENTS
        val steps = 21
        out.loft(region, 10, List(steps + 1) { i ->
            val s = total * i / steps
            val r = curve(s / total * 0.42f, *profile)
            // Mezcla centrada en cada unión de eslabones.
            val x = s / LINK
            val near = MathUtils.clamp(MathUtils.round(x), 1, HairChain.SEGMENTS - 1)
            val blend = smooth(near - 0.38f, near + 0.38f, x)
            Section(at(0f, s, 0f), r, r * flat, r * flat, s / total, first + near - 1, first + near, blend)
        })
    }

    /** Visera curva hacia atrás. */
    private fun visor(rim: Float) {
        val u = CharacterAtlas.solidU(CharacterAtlas.ACCENT)
        val v = CharacterAtlas.solidV(CharacterAtlas.ACCENT)
        out.piece()
        val across = 10
        val deep = 4
        val inside = Vector3()
        val layers = Array(2) { layer ->
            Array(deep + 1) { j ->
                IntArray(across + 1) { i ->
                    val a = (i / across.toFloat() - 0.5f) * 2f
                    val t = j / deep.toFloat()
                    val angle = a * 1.12f
                    val r = 0.108f + t * 0.088f * cos(a * 1.35f)
                    tmp.set(
                        sin(angle) * r * 0.94f,
                        headY + rim - 0.022f - 0.030f * t - 0.030f * a * a * (0.4f + 0.6f * t) - layer * 0.009f,
                        -cos(angle) * r
                    )
                    out.vertex(tmp, u, v, Bone.HEAD.ordinal)
                }
            }
        }
        fun at(layer: Int, j: Int, i: Int) = layers[layer][j][i]
        for (layer in 0..1) for (j in 0 until deep) for (i in 0 until across) {
            inside.set(0f, headY + if (layer == 0) -1f else 1f, -0.15f)
            out.quad(at(layer, j, i), at(layer, j, i + 1), at(layer, j + 1, i + 1), at(layer, j + 1, i), inside)
        }
        inside.set(0f, headY + rim - 0.05f, -0.10f)
        for (i in 0 until across) out.quad(at(0, deep, i), at(0, deep, i + 1), at(1, deep, i + 1), at(1, deep, i), inside)
    }

    companion object {
        /** Longitud de cada eslabón colgante. */
        const val LINK = 0.092f
        private const val HEAD_SIDES = 34

        /** Cadenas colgantes de cada peinado, en el marco de la cabeza. */
        fun chains(look: StreetLook): List<HairChain> = when (look.hair) {
            HairStyle.PONYTAIL -> listOf(HairChain(LINK, Vector3(0f, 0.188f, -0.142f), Vector3(0f, 0.25f, -1f)))
            HairStyle.BRAIDS -> listOf(
                HairChain(LINK, Vector3(0.052f, 0.066f, -0.098f), Vector3(0.45f, -0.55f, -0.7f)),
                HairChain(LINK, Vector3(-0.052f, 0.066f, -0.098f), Vector3(-0.45f, -0.55f, -0.7f))
            )
            HairStyle.BANDANA -> listOf(
                HairChain(LINK * 1f, Vector3(0.012f, 0.126f, -0.136f), Vector3(0.40f, 0.05f, -1f)),
                HairChain(LINK * 1f, Vector3(-0.012f, 0.122f, -0.136f), Vector3(-0.45f, -0.10f, -1f))
            )
            else -> emptyList()
        }
    }
}
