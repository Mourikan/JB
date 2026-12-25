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
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Pose.Companion.curve
import com.jb.hoops3v3.animation.Skeleton18
import com.jb.hoops3v3.entities.HairChain
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** Retrato de un jugador preparado fuera del hilo GL: cuerpo esculpido y textura pintada. */
class CharacterPaint(val look: StreetLook, private val number: Int) {
    val shape = BodyLibrary.shape(look)
    val bind = Skeleton18(shape).also { it.bindPose() }
    val body = BodyLibrary.load(look, bind)
    val texture: Pixmap = CharacterAtlas.paint(look, number, CharacterAtlas.SIZE / 2)

    /** La textura a resolución completa, para sustituir a la provisional. */
    fun refined(): Pixmap = CharacterAtlas.paint(look, number)

    fun dispose() = texture.dispose()
}

/** Nivel de detalle de un personaje, en el orden en que [StylizedCharacterMesh] los genera. */
enum class Detail { CLOSE, GAME, SHADOW }

/** Personaje completo: una sola malla continua deformada por el esqueleto y los mechones colgantes. */
class StylizedCharacter(paint: CharacterPaint) : Disposable {
    val animation = AnimationController(paint.shape)
    private val chains = StylizedCharacterMesh.chains(paint.look)
    private val texture = PaintedTexture(paint.texture, Texture.TextureWrap.ClampToEdge, 2f)
    private val levels = paint.body.levels
    private val body: Mesh = paint.body.upload()
    private val headFrame = Matrix4()
    private val skin = Array(BONES) { Matrix4() }
    private val material = Material(TextureAttribute.createDiffuse(texture.texture), FloatAttribute.createShininess(1f))
    private val inverseBind = Array(BONES) { i ->
        if (i < BODY_BONES) Matrix4(paint.bind.world[i]).inv().let { inv ->
            // Manos y zapatillas un punto mayores que en la realidad: se leen mejor de lejos.
            when (Bone.entries[i]) {
                Bone.L_HAND, Bone.R_HAND -> Matrix4().setToScaling(1.06f, 1.04f, 1.06f).mul(inv)
                Bone.L_FOOT, Bone.R_FOOT -> Matrix4().setToScaling(1.10f, 1f, 1.10f).mul(inv)
                else -> inv
            }
        }
        else Matrix4().setToTranslation(0f, -StylizedCharacterMesh.LINK * ((i - BODY_BONES) % HairChain.SEGMENTS), 0f)
    }
    private val providers = Detail.entries.map { detail -> RenderableProvider { renderables, pool -> emit(renderables, pool, levels[detail.ordinal]) } }

    /** Desfase del balón dibujado respecto al simulado (carga del mate). */
    val ballOffset: Vector3 get() = animation.ballOffset

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        animation.update(dt, session, player, playerPos, ballPos)
        val world = animation.skeleton.world
        for (i in 0 until BODY_BONES) skin[i].set(world[i]).mul(inverseBind[i])
        headFrame.set(animation.skeleton[Bone.HEAD])
        for (k in chains.indices) {
            val chain = chains[k]
            chain.update(dt, headFrame)
            for (j in 0 until HairChain.SEGMENTS) {
                val i = BODY_BONES + k * HairChain.SEGMENTS + j
                skin[i].set(chain.bones[j]).mul(inverseBind[i])
            }
        }
    }

    fun refine(paint: Pixmap) = texture.replace(paint)

    /** Lo que se entrega al lote de dibujo para el nivel [detail]. */
    operator fun get(detail: Detail): RenderableProvider = providers[detail.ordinal]

    private fun emit(renderables: GdxArray<Renderable>, pool: Pool<Renderable>, range: IndexRange) {
        val r = pool.obtain()
        r.meshPart.set("cuerpo", body, range.offset, range.count, GL20.GL_TRIANGLES)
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
    }
}

/**
 * Esculpe el cuerpo en la postura de referencia, una vez por nivel de detalle y sin reducir nada después: cada anillo
 * está donde hace falta. Hombros con deltoides redondo encajado en el tronco, trapecio hasta el cuello, ropa con
 * dobladillo y normales suaves dentro de cada pieza.
 */
class StylizedCharacterMesh(private val look: StreetLook, private val shape: BodyShape, bind: Skeleton18) {
    private val out = SkinnedMeshBuilder()
    private val female = look.gender == Gender.FEMALE
    private val form = BodyForm(female)
    private val hips = bind.joint(Bone.PELVIS, Vector3()).y

    /** La base del cráneo queda algo hundida en el cuello: nada de cabeza flotando. */
    private val headY = hips + BodyShape.HEAD_Y - 0.022f
    private val shoulder = Array(2) { bind.joint(Bone.UPPER_ARMS[it], Vector3()) }
    private val thigh = Array(2) { bind.joint(Bone.THIGHS[it], Vector3()) }
    private val tmp = Vector3()
    private var fine = true

    fun sculpt(): SkinnedMeshBuilder {
        for (detail in 0..1) {
            fine = detail == 0
            out.importance = 1f
            torso()
            waist()
            for (side in 0..1) {
                arm(side)
                leg(side)
                out.importance = 0.6f
                hand(side)
                shoe(side)
                out.importance = 1f
            }
            head()
            hair()
            out.level()
        }
        out.finishLevels(SHADOW_TRIANGLES)
        return out
    }

    private fun at(x: Float, y: Float, z: Float) = Vector3(x, y, z)
    private fun solid(i: Int): (Float, Float) -> Pair<Float, Float> = { _, _ -> CharacterAtlas.solidU(i) to CharacterAtlas.solidV(i) }

    /** Lados de un tubo en cada nivel. */
    private fun sides(close: Int, game: Int) = if (fine) close else game

    /** Anillos: en juego solo los que marcan la forma; de cerca, uno más entre cada dos. */
    private fun stops(vararg s: Float): FloatArray {
        if (!fine) return s
        return FloatArray(s.size * 2 - 1) { if (it % 2 == 0) s[it / 2] else (s[it / 2] + s[it / 2 + 1]) / 2f }
    }

    // ---------------------------------------------------------------- tronco

    /** Reparto vertical entre pelvis, columna, pecho y cuello para una altura sobre la pelvis. */
    private fun spine(center: Vector3, y: Float, w: Float, f: Float, b: Float, length: Float, square: Float = 2f): Section {
        val (from, to, blend) = spineWeight(y)
        return Section(center, w, f, b, length, from.ordinal, to.ordinal, blend, square)
    }

    private fun spineWeight(y: Float) = when {
        y < 0.165f -> Triple(Bone.PELVIS, Bone.SPINE, smooth(0.00f, 0.15f, y))
        y < 0.42f -> Triple(Bone.SPINE, Bone.CHEST, smooth(0.18f, 0.32f, y))
        else -> Triple(Bone.CHEST, Bone.NECK, smooth(0.47f, 0.55f, y))
    }

    private fun torso() {
        val puff = when (look.top) {
            Top.HOODIE -> 0.016f
            Top.TEE -> 0.010f
            Top.JERSEY -> 0.008f
            Top.SPORT_TOP -> 0f
        }
        val hem = when (look.top) {
            Top.HOODIE -> -0.070f
            Top.TEE -> -0.085f
            Top.JERSEY -> -0.075f
            Top.SPORT_TOP -> 0.03f
        }
        val bare = look.top == Top.SPORT_TOP
        val heights = stops(*(if (bare) floatArrayOf(hem) else floatArrayOf(hem, 0.0f)), 0.11f, 0.22f, 0.315f, *BodyForm.SHOULDER_RINGS)
        // Dobladillo vuelto hacia dentro: el borde tiene grosor y no se ve hueco.
        val rows = if (bare) heights else floatArrayOf(hem + 0.004f) + heights
        val around = sides(BodyForm.COLUMNS, 10)
        out.piece()
        val grid = Array(rows.size) { j ->
            val y = rows[j]
            val tucked = !bare && j == 0
            // La tela cae recta desde el pecho y se cierra al llegar al cuello.
            val drape = if (bare) 0f else (if (look.top == Top.HOODIE) 0.012f else 0.024f) * (1f - smooth(-0.02f, 0.24f, y))
            val loose = (puff + drape) * (1f - smooth(0.43f, 0.50f, y)) - if (tucked) 0.035f else 0f
            val (from, to, blend) = spineWeight(y)
            IntArray(around + 1) { i ->
                val u = i / around.toFloat()
                form.torso(u, y, loose, tmp)
                val length = CharacterAtlas.torsoLength(y)
                // La parte alta del costado sigue a la clavícula cuando el hombro sube.
                val pull = 0.85f * smooth(0.07f, 0.16f, abs(tmp.x)) * smooth(0.35f, 0.42f, y) * (1f - smooth(0.49f, 0.52f, y))
                val x = tmp.x
                // El bajo de la camiseta descansa sobre el muslo y sube con él en vez de dejarse atravesar.
                val ride = if (bare) 0f else 0.55f * smooth(0.01f, -0.07f, y) * smooth(0.02f, 0.09f, abs(x)) * (if (tmp.z > 0f) 1f else 0.35f)
                tmp.y += hips
                if (pull > 0.04f) out.vertex(tmp, CharacterAtlas.TORSO.u(u, length), CharacterAtlas.TORSO.v(u, length), Bone.CHEST.ordinal, Bone.SHOULDERS[if (x > 0f) 0 else 1].ordinal, pull)
                else if (ride > 0.02f) out.vertex(tmp, CharacterAtlas.TORSO.u(u, length), CharacterAtlas.TORSO.v(u, length), Bone.PELVIS.ordinal, Bone.THIGHS[if (x > 0f) 0 else 1].ordinal, ride)
                else out.vertex(tmp, CharacterAtlas.TORSO.u(u, length), CharacterAtlas.TORSO.v(u, length), from.ordinal, to.ordinal, blend)
            }
        }
        val inside = Vector3()
        out.surface(grid) { k -> inside.set(0f, hips + (rows[k] + rows[k + 1]) / 2f, 0f) }
        if (look.top == Top.HOODIE) hood()
    }

    /** Capucha caída: rollo que rodea el cuello, fino delante y con cuerpo en la espalda, y dos cordones. */
    private fun hood() {
        val u = CharacterAtlas.solidU(CharacterAtlas.ACCENT)
        val v = CharacterAtlas.solidV(CharacterAtlas.ACCENT)
        out.piece()
        val count = sides(16, 8)
        val tube = sides(8, 4)
        val inside = Vector3()
        val b = Vector3()
        fun center(i: Int, to: Vector3): Vector3 {
            val a = MathUtils.PI2 * i / count
            val rear = 0.5f - 0.5f * cos(a)
            return to.set(sin(a) * 0.098f, hips + 0.488f - 0.014f * rear, cos(a) * MathUtils.lerp(0.080f, 0.098f, rear))
        }
        val grid = Array(count + 1) { i ->
            val a = MathUtils.PI2 * i / count
            val rear = 0.5f - 0.5f * cos(a)
            center(i, inside)
            val thick = 0.018f + 0.022f * rear * rear
            val tall = 0.020f + 0.036f * rear * rear
            IntArray(tube + 1) { j ->
                val t = MathUtils.PI2 * j / tube
                tmp.set(inside).add(sin(a) * cos(t) * thick, sin(t) * tall - 0.018f * rear * rear, cos(a) * cos(t) * thick)
                out.vertex(tmp, u, v, Bone.CHEST.ordinal)
            }
        }
        for (i in 0 until count) {
            center(i, inside).add(center(i + 1, b)).scl(0.5f)
            for (j in 0 until tube) out.quad(grid[i][j], grid[i + 1][j], grid[i + 1][j + 1], grid[i][j + 1], inside)
        }
        if (fine) for (s in -1..1 step 2) strand(
            listOf(at(s * 0.034f, hips + 0.470f, 0.100f), at(s * 0.040f, hips + 0.415f, 0.142f), at(s * 0.043f, hips + 0.345f, 0.158f)),
            floatArrayOf(0.005f, 0.005f, 0.006f), Bone.CHEST.ordinal, CharacterAtlas.IVORY
        )
    }

    /** Pantalón de cintura a ingle. */
    private fun waist() {
        val top = if (look.top == Top.SPORT_TOP) 0.078f else 0.0f
        val puff = if (look.bottom == Bottom.SHORTS || top > 0f) 0.013f else 0.007f
        val rows = if (top > 0f) stops(top, 0.045f, -0.04f, -0.11f, -0.165f) else stops(top, -0.09f, -0.135f, -0.165f)
        out.loft(CharacterAtlas.HIPS, sides(16, 8), rows.map { y ->
            val close = 1f - 0.90f * smooth(-0.115f, -0.165f, y)
            spine(at(0f, hips + y, 0f), y, (form.width(y) + puff) * MathUtils.lerp(1f, close, 0.92f), (form.front(y) + puff) * close, (form.back(y) + puff) * close, (0.085f - y) / 0.26f, BodyForm.SQUARE)
        })
    }

    // ---------------------------------------------------------------- miembros

    private fun arm(side: Int) {
        val k = if (female) 0.80f else 1f
        val o = shoulder[side]
        val upper = Bone.UPPER_ARMS[side].ordinal
        val fore = Bone.FOREARMS[side].ordinal
        val hand = Bone.HANDS[side].ordinal
        val long = look.top == Top.HOODIE
        fun radius(s: Float): Float {
            val skin = k * curve(
                s, -0.050f, 0f, -0.038f, 0f, -0.026f, 0.034f, 0.002f, 0.0585f, 0.035f, 0.0645f, 0.07f, 0.0635f, 0.12f, 0.0565f, 0.18f, 0.0505f, 0.25f, 0.0445f, 0.31f, 0.0410f,
                0.37f, 0.0415f, 0.43f, 0.0395f, 0.52f, 0.0320f, 0.58f, 0.0280f, 0.63f, 0.0275f
            )
            if (!long) return skin
            // Manga larga con el puño ceñido.
            return skin + curve(s, -0.042f, 0f, -0.026f, 0.010f, 0.20f, 0.012f, 0.50f, 0.016f, 0.545f, 0.015f, 0.560f, 0.007f, 0.592f, 0.006f, 0.594f, 0f)
        }
        val rows = if (long && !fine) floatArrayOf(-0.042f, -0.028f, 0.002f, 0.06f, 0.28f, 0.36f, 0.556f, 0.592f, 0.63f)
        else if (long) stops(-0.042f, -0.028f, 0.002f, 0.06f, 0.18f, 0.28f, 0.35f, 0.42f, 0.556f, 0.592f, 0.63f)
        else if (look.top == Top.TEE) stops(0.10f, 0.21f, 0.28f, 0.35f, 0.42f, 0.52f, 0.62f)
        else if (fine) stops(-0.038f, -0.026f, 0.002f, 0.07f, 0.28f, 0.35f, 0.42f, 0.52f, 0.62f) else floatArrayOf(-0.038f, -0.026f, 0.002f, 0.07f, 0.28f, 0.36f, 0.50f, 0.62f)
        out.loft(CharacterAtlas.ARM, sides(10, 6), rows.map { s ->
            val r = radius(s)
            // Bíceps delante, tríceps detrás.
            val biceps = 0.006f * k * exp(-((s - 0.17f) / 0.07f).let { it * it })
            val length = (s - CharacterAtlas.ARM_START) / CharacterAtlas.ARM_SPAN
            // El hombro va metido hacia el tronco; el codo ya cae en su sitio.
            val center = at(o.x - tuckIn(side, s), o.y - s, o.z)
            if (s < 0.50f) Section(center, r, r + biceps, r + biceps * 0.8f, length, upper, fore, smooth(0.255f, 0.375f, s))
            else Section(center, r * 1.10f, r * 0.94f, r * 0.94f, length, fore, hand, smooth(0.575f, 0.635f, s))
        })
        if (look.top == Top.TEE) sleeve(o, upper, k, side)
    }

    private fun tuckIn(side: Int, s: Float) = (if (side == 0) 0.034f else -0.034f) * (1f - smooth(0.02f, 0.26f, s))

    /** Manga corta con vuelo y el borde vuelto. */
    private fun sleeve(o: Vector3, bone: Int, k: Float, side: Int) {
        val rows = stops(-0.045f, -0.030f, 0.005f, 0.07f, 0.175f)
        fun ring(s: Float, less: Float = 0f): Section {
            val r = curve(s, -0.045f, 0f, -0.030f, 0.042f, 0.005f, 0.070f, 0.04f, 0.0755f, 0.10f, 0.0790f, 0.175f, 0.0850f) * (0.30f + 0.70f * k) - less
            return Section(at(o.x - tuckIn(side, s), o.y - s, o.z), r, r, r, (s + 0.060f) / 0.24f, bone)
        }
        out.loft(CharacterAtlas.SLEEVE, sides(12, 6), rows.map { ring(it) } + ring(0.172f, 0.022f))
    }

    /** Mano de dibujo: palma, tres dedos separados que se leen de lejos y pulgar. El dorso mira a +Z. */
    private fun hand(side: Int) {
        val o = shoulder[side]
        val bone = Bone.HANDS[side].ordinal
        val k = if (female) 0.90f else 1f
        val wrist = o.y - BodyShape.UPPER_ARM - BodyShape.FOREARM
        val inner = if (side == 0) -1f else 1f
        val palm = if (fine) arrayOf(floatArrayOf(-0.018f, 0.026f, 0.023f), floatArrayOf(0.02f, 0.034f, 0.022f), floatArrayOf(0.055f, 0.042f, 0.021f), floatArrayOf(0.088f, 0.044f, 0.018f), floatArrayOf(0.106f, 0.041f, 0.012f), floatArrayOf(0.110f, 0f, 0f))
        else arrayOf(floatArrayOf(-0.018f, 0.026f, 0.023f), floatArrayOf(0.060f, 0.043f, 0.021f), floatArrayOf(0.108f, 0.038f, 0.014f))
        out.loft(CharacterAtlas.HAND, sides(10, 6), palm.map { (s, w, d) ->
            Section(at(o.x, wrist - s * k, o.z), w * k, d * k, d * k, MathUtils.clamp(s / 0.2f, 0f, 1f), bone, bone, 0f, 2.4f)
        })
        for (i in 0..2) {
            val x = inner * (0.029f - i * 0.029f) * k
            val l = floatArrayOf(0.084f, 0.092f, 0.080f)[i] * k
            finger(at(o.x + x, wrist - 0.096f * k, o.z - 0.001f), at(x * 4.5f, -1f, -0.08f), at(x * 2.5f, -1f, -0.42f), l, 0.0142f * k, bone)
        }
        finger(at(o.x + inner * 0.026f * k, wrist - 0.026f * k, o.z - 0.004f), at(inner * 0.85f, -0.75f, -0.18f), at(inner * 0.28f, -1f, -0.30f), 0.070f * k, 0.0145f * k, bone)
    }

    private fun finger(from: Vector3, first: Vector3, second: Vector3, length: Float, r: Float, bone: Int) {
        first.nor()
        second.nor()
        val knuckle = Vector3(from).mulAdd(first, length * 0.52f)
        val tip = Vector3(knuckle).mulAdd(second, length * 0.48f)
        val points = if (fine) listOf(Vector3(from).mulAdd(first, -0.012f), knuckle, Vector3(knuckle).lerp(tip, 0.75f), tip) else listOf(Vector3(from).mulAdd(first, -0.012f), knuckle, tip)
        val radii = if (fine) floatArrayOf(r, r, r * 0.86f, 0f) else floatArrayOf(r * 1.05f, r, 0f)
        out.loft(CharacterAtlas.HAND, sides(6, 3), points.mapIndexed { i, p -> Section(p, radii[i], radii[i], radii[i], 0.35f + 0.6f * i / points.size, bone) })
    }

    private fun leg(side: Int) {
        val o = thigh[side]
        val upper = Bone.THIGHS[side].ordinal
        val shin = Bone.SHINS[side].ordinal
        val foot = Bone.FEET[side].ordinal
        val joggers = look.bottom == Bottom.JOGGERS
        val k = if (female) 0.92f else 1f
        fun radius(s: Float): Float = if (joggers) k * curve(
            s, -0.080f, 0f, -0.055f, 0.060f, 0.0f, 0.0850f, 0.10f, 0.0860f, 0.24f, 0.0770f, 0.40f, 0.0660f, 0.48f, 0.0625f, 0.60f, 0.0620f, 0.72f, 0.0560f, 0.795f, 0.0530f,
            0.820f, 0.0440f, 0.858f, 0.0430f, 0.862f, 0.0360f, 0.94f, 0.0350f
        ) else k * curve(
            s, 0.20f, 0.0740f, 0.30f, 0.0650f, 0.40f, 0.0555f, 0.475f, 0.0510f, 0.54f, 0.0500f, 0.61f, 0.0505f, 0.71f, 0.0430f, 0.80f, 0.0360f, 0.87f, 0.0345f, 0.94f, 0.0350f
        )
        // Con pantalón corto el muslo empieza bajo la tela.
        val rows = if (joggers && !fine) floatArrayOf(-0.080f, -0.045f, 0.05f, 0.40f, 0.50f, 0.64f, 0.78f, 0.822f, 0.859f, 0.94f)
        else if (joggers) stops(-0.080f, -0.045f, 0.05f, 0.24f, 0.42f, 0.50f, 0.62f, 0.78f, 0.822f, 0.859f, 0.94f)
        else stops(0.28f, 0.42f, 0.50f, 0.61f, 0.73f, 0.84f, 0.94f)
        out.loft(CharacterAtlas.LEG, sides(12, 6), rows.map { s ->
            val r = radius(s)
            val calf = (if (joggers) 0.002f else 0.011f) * k * exp(-((s - 0.60f) / 0.090f).let { it * it })
            val quad = 0.009f * k * exp(-((s - 0.18f) / 0.12f).let { it * it })
            val length = (s - CharacterAtlas.LEG_START) / CharacterAtlas.LEG_SPAN
            val center = at(o.x, o.y - s, o.z)
            if (s < 0.10f) Section(center, r, r + quad, r + quad * 0.5f, length, Bone.PELVIS.ordinal, upper, smooth(-0.06f, 0.06f, s))
            else if (s < 0.70f) Section(center, r, r + quad, r + calf + quad * 0.5f, length, upper, shin, smooth(0.395f, 0.525f, s))
            else Section(center, r, r, r + calf, length, shin, foot, smooth(0.88f, 0.94f, s))
        }, outward(side))
        if (!joggers) shorts(o, upper, side)
    }

    /** Costado de fuera: con las piernas en espejo, la franja pintada cae siempre por el exterior. */
    private fun outward(side: Int) = Vector3(if (side == 0) 1f else -1f, 0f, 0f)

    /** Pernera ancha hasta la rodilla, con caída limpia y el borde vuelto. */
    private fun shorts(o: Vector3, bone: Int, side: Int) {
        val out0 = if (side == 0) 1f else -1f
        fun ring(s: Float, less: Float = 0f): Section {
            val r = curve(s, -0.088f, 0f, -0.060f, 0.074f, 0.0f, 0.0880f, 0.10f, 0.0930f, 0.24f, 0.0980f, 0.385f, 0.1040f) - less
            return Section(at(o.x + out0 * 0.010f * smooth(0f, 0.38f, s), o.y - s, o.z), r * 0.95f, r, r, (s + 0.088f) / 0.473f, Bone.PELVIS.ordinal, bone, smooth(-0.06f, 0.06f, s))
        }
        out.loft(CharacterAtlas.SHORT, sides(14, 8), stops(-0.088f, -0.050f, 0.05f, 0.385f).map { ring(it) } + ring(0.381f, 0.034f), outward(side))
    }

    private fun shoe(side: Int) {
        val o = thigh[side]
        val y = o.y - BodyShape.THIGH - BodyShape.SHIN
        val bone = Bone.FEET[side].ordinal
        val k = if (female) 0.93f else 1f
        val down = Vector3(0f, -1f, 0f)
        val heel = -0.092f
        val toe = 0.200f
        // z, semiancho, base y empeine respecto al tobillo: bota de media caña.
        fun width(z: Float) = curve(z, heel, 0f, -0.084f, 0.030f, -0.05f, 0.0440f, 0f, 0.0465f, 0.06f, 0.0475f, 0.115f, 0.0520f, 0.160f, 0.0465f, 0.188f, 0.0280f, toe, 0f)
        fun high(z: Float) = curve(z, heel, 0.020f, -0.084f, 0.046f, -0.05f, 0.060f, 0.0f, 0.058f, 0.035f, 0.036f, 0.07f, 0.008f, 0.115f, -0.014f, 0.160f, -0.028f, 0.188f, -0.038f, toe, -0.052f)
        val rows = if (fine) stops(heel, -0.076f, 0.0f, 0.055f, 0.140f, toe) else floatArrayOf(heel, -0.070f, 0.040f, 0.140f, toe)
        out.loft(CharacterAtlas.SHOE, sides(12, 7), rows.map { z ->
            val low = -0.066f
            val mid = low * 0.55f + high(z) * 0.45f
            Section(at(o.x, y + mid, o.z + z * k), width(z) * k, mid - low, high(z) - mid, (z - heel) / (toe - heel), bone, bone, 0f, 2.35f)
        }, Vector3.X, down)
        // Suela: labio ancho y blanco con la puntera levantada.
        out.loft(AtlasPatch(CharacterAtlas.SOLE).region, sides(10, 6), (if (fine) stops(-0.101f, -0.080f, 0.06f, 0.155f, 0.212f) else floatArrayOf(-0.101f, -0.074f, 0.150f, 0.212f)).map { z ->
            val w = curve(z, -0.101f, 0f, -0.088f, 0.036f, -0.05f, 0.0490f, 0.02f, 0.0505f, 0.115f, 0.0580f, 0.160f, 0.0520f, 0.195f, 0.030f, 0.212f, 0f)
            val lift = 0.012f * smooth(0.13f, 0.21f, z)
            Section(at(o.x, y - 0.0640f + lift, o.z + z * k), w * k, 0.0155f, 0.0155f, 0.5f, bone, bone, 0f, 3.0f)
        }, Vector3.X, down)
        if (!fine) return
        // Cuello acolchado y lengüeta.
        out.loft(AtlasPatch(CharacterAtlas.ACCENT).region, 10, listOf(0.030f to 0.042f, 0.052f to 0.0480f, 0.068f to 0.0475f, 0.074f to 0.042f, 0.066f to 0.034f).map { (h, r) ->
            Section(at(o.x, y + h, o.z - 0.012f), r * k, r * k, r * k * 1.05f, 0.5f, bone)
        })
        strand(
            listOf(at(o.x, y + 0.010f, o.z + 0.056f), at(o.x, y + 0.055f, o.z + 0.037f), at(o.x, y + 0.092f, o.z + 0.037f), at(o.x, y + 0.099f, o.z + 0.040f)),
            floatArrayOf(0.018f, 0.021f, 0.019f, 0.003f), bone, CharacterAtlas.DETAIL, 0.42f
        )
    }

    /** Zona mínima de color liso para tubos. */
    private class AtlasPatch(color: Int) {
        val region = AtlasRegion(CharacterAtlas.SOLID.x + (color % 4) * 16 + 4, CharacterAtlas.SOLID.y + (color / 4) * 16 + 4, 8, 8)
    }

    /** Tubo liso por varios puntos; [flat] aplana el fondo. */
    private fun strand(points: List<Vector3>, radii: FloatArray, bone: Int, color: Int, flat: Float = 1f) =
        out.loft(AtlasPatch(color).region, 6, points.mapIndexed { i, p -> Section(p, radii[i], radii[i] * flat, radii[i] * flat, 0.5f, bone) })

    // ---------------------------------------------------------------- cabeza

    private fun head() {
        val rows = HEAD_ROWS
        out.piece()
        val around = HEAD_SIDES
        val lines = Array(rows.size) { j ->
            IntArray(around + 1) { i ->
                val u = i / around.toFloat()
                form.skull(CharacterAtlas.faceTurn(u), rows[j], tmp)
                tmp.y += headY
                val v = MathUtils.clamp((CharacterAtlas.HEAD_TOP - rows[j]) / CharacterAtlas.HEAD_SPAN, 0f, 1f)
                out.vertex(tmp, CharacterAtlas.HEAD.u(u, v), CharacterAtlas.HEAD.v(u, v), Bone.HEAD.ordinal)
            }
        }
        val inside = Vector3()
        for (j in 0 until rows.size - 1) {
            inside.set(0f, headY + MathUtils.clamp((rows[j] + rows[j + 1]) / 2f, 0.03f, 0.17f), 0f)
            for (i in 0 until around) {
                // Lo que cubre por completo el pelo o la gorra no se dibuja en juego.
                val hidden = max(rim(CharacterAtlas.faceTurn(i / around.toFloat())), rim(CharacterAtlas.faceTurn((i + 1f) / around)))
                if (!fine && rows[j] > hidden + 0.006f) continue
                out.quad(lines[j][i], lines[j][i + 1], lines[j + 1][i + 1], lines[j + 1][i], inside)
            }
        }
        // Orejas pegadas al cráneo; el afro y la bandana las tapan.
        if (!fine || look.hair == HairStyle.AFRO) return
        for (s in -1..1 step 2) out.ellipsoid(at(s * 0.0865f * (if (female) 0.96f else 1f), headY + 0.103f, -0.008f), at(0.011f, 0.027f, 0.017f), Bone.HEAD.ordinal, sides(8, 4), sides(6, 3), solid(CharacterAtlas.SKIN))
    }

    // ---------------------------------------------------------------- pelo

    /** Altura a la que el pelo o la gorra toca la cabeza según el giro. */
    private fun rim(turn: Float) = when (look.hair) {
        HairStyle.AFRO -> form.hairline(turn) - 0.006f
        HairStyle.FADE -> max(form.hairline(turn), 0.180f)
        HairStyle.CAP -> 0.168f - 0.034f * smooth(0.12f, 0.45f, abs(turn))
        HairStyle.BANDANA -> 0.166f - 0.060f * smooth(0.12f, 0.46f, abs(turn))
        else -> form.hairline(turn)
    }

    /**
     * Casco que nace pegado a la piel en la línea [edge] y sigue el cráneo hasta la coronilla: sin huecos ni piel asomando.
     * [thick] da el grosor según el giro y el avance 0..1.
     */
    private fun shell(region: AtlasRegion, rows: FloatArray, thick: (Float, Float) -> Float, shapeUp: (Vector3) -> Unit = {}) {
        out.piece()
        val steps = stops(*rows)
        val around = sides(2 * HEAD_SIDES, HEAD_SIDES)
        val normal = Vector3()
        val lines = Array(steps.size) { j ->
            IntArray(around + 1) { i ->
                val u = i / around.toFloat()
                val turn = CharacterAtlas.faceTurn(u)
                val t = steps[j]
                val from = rim(turn)
                val y = MathUtils.lerp(from, TOP, t)
                form.skull(turn, y, tmp)
                normal.set(tmp.x, (y - 0.115f) * 0.85f, tmp.z + 0.004f).nor()
                tmp.mulAdd(normal, if (j == 0) -0.005f else thick(if (t < 1f) turn else 0f, t) * if (t < 1f) 1f else 0.86f)
                shapeUp(tmp)
                tmp.y += headY
                out.vertex(tmp, region.u(u, 1f - t), region.v(u, 1f - t), Bone.HEAD.ordinal)
            }
        }
        val inside = Vector3(0f, headY + 0.12f, 0f)
        out.surface(lines) { inside }
    }

    private fun hair() {
        val head = Bone.HEAD.ordinal
        val rows = floatArrayOf(0f, 0.03f, 0.50f, 0.86f, 1f)
        when (look.hair) {
            HairStyle.PONYTAIL -> {
                // Peinado hacia atrás con volumen arriba.
                shell(CharacterAtlas.HAIR, rows, { _, t -> 0.010f + 0.007f * smooth(0.1f, 0.7f, t) })
                if (fine) for (s in -1..1 step 2) lock(s * 0.040f, 0.206f, 0.076f, s * 0.078f, 0.180f, 0.066f, s * 0.089f, 0.110f, 0.044f, s * 0.080f, 0.056f, 0.052f, 0.012f)
                out.ellipsoid(at(0f, headY + 0.186f, -0.116f), at(0.026f, 0.026f, 0.019f), head, sides(8, 5), sides(6, 4), solid(CharacterAtlas.DETAIL))
                tail(0, floatArrayOf(0f, 0.018f, 0.06f, 0.040f, 0.18f, 0.044f, 0.30f, 0.031f, 0.42f, 0f), CharacterAtlas.HAIR)
            }
            HairStyle.BRAIDS -> {
                // Trenzas pegadas de delante atrás: los surcos van en la textura.
                shell(CharacterAtlas.HAIR, rows, { _, _ -> 0.010f })
                for (k in 0..1) tail(k, floatArrayOf(0f, 0.020f, 0.05f, 0.025f, 0.20f, 0.023f, 0.34f, 0.018f, 0.42f, 0f), CharacterAtlas.HAIR, 1f)
            }
            // Bola limpia que arranca justo en la frente y en la nuca.
            HairStyle.AFRO -> shell(CharacterAtlas.HAIR, floatArrayOf(0f, 0.02f, 0.16f, 0.50f, 0.86f, 1f), { turn, t ->
                val rear = smooth(0.08f, 0.24f, abs(turn))
                (0.012f + 0.046f * smooth(0f, 0.22f, t)) * MathUtils.lerp(0.80f, 1.08f, rear)
            }) { p ->
                // Hacia una esfera: ni pico arriba ni escalón a los lados.
                p.y += 0.004f
            }
            HairStyle.FADE -> shell(CharacterAtlas.HAIR, floatArrayOf(0f, 0.04f, 0.40f, 0.74f, 1f), { _, _ -> 0.010f }) { p ->
                // Parte alta plana y con cantos suaves.
                val lift = smooth(0.190f, 0.228f, p.y)
                p.x *= 1f + 0.12f * lift
                p.z *= 1f + 0.10f * lift
                p.y += (0.283f - 0.05f * p.z - p.y) * lift * 0.75f
            }
            HairStyle.CAP -> {
                shell(CharacterAtlas.HAT, floatArrayOf(0f, 0.02f, 0.50f, 0.86f, 1f), { _, t -> 0.010f + 0.012f * smooth(0f, 0.6f, t) })
                visor()
            }
            HairStyle.BANDANA -> {
                shell(CharacterAtlas.HAT, rows, { _, t -> 0.009f + 0.003f * t })
                out.ellipsoid(at(0f, headY + 0.112f, -0.106f), at(0.024f, 0.018f, 0.016f), head, sides(8, 5), sides(6, 4), solid(CharacterAtlas.ACCENT))
                for (k in 0..1) tail(k, floatArrayOf(0f, 0.010f, 0.05f, 0.024f, 0.20f, 0.031f, 0.32f, 0.030f, 0.42f, 0f), CharacterAtlas.HAT, 0.20f)
            }
        }
    }

    /** Mechón fijo de cuatro puntos con punta afilada. */
    private fun lock(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, x3: Float, y3: Float, z3: Float, r: Float) {
        val p = arrayOf(at(x0, y0, z0), at(x1, y1, z1), at(x2, y2, z2), at(x3, y3, z3))
        out.loft(CharacterAtlas.HAIR, 6, List(9) { i ->
            val t = i / 8f
            val s = 1f - t
            val q = Vector3().mulAdd(p[0], s * s * s).mulAdd(p[1], 3f * s * s * t).mulAdd(p[2], 3f * s * t * t).mulAdd(p[3], t * t * t)
            val w = r * curve(t, 0f, 0.5f, 0.35f, 1f, 0.7f, 0.70f, 1f, 0f)
            Section(q.add(0f, headY, 0f), w * 0.6f, w, w, 0.1f + 0.8f * t, Bone.HEAD.ordinal)
        })
    }

    /** Tubo que cuelga de la cadena [chain]; [profile] da el radio según la distancia a la raíz. */
    private fun tail(chain: Int, profile: FloatArray, region: AtlasRegion, flat: Float = 0.86f) {
        val first = StylizedCharacter.BODY_BONES + chain * HairChain.SEGMENTS
        val total = LINK * HairChain.SEGMENTS
        val steps = sides(14, 5)
        out.loft(region, sides(8, 5), List(steps + 1) { i ->
            val s = total * i / steps
            val r = curve(s / total * 0.42f, *profile)
            // Mezcla centrada en cada unión de eslabones.
            val x = s / LINK
            val near = MathUtils.clamp(MathUtils.round(x), 1, HairChain.SEGMENTS - 1)
            val blend = smooth(near - 0.38f, near + 0.38f, x)
            Section(at(0f, s, 0f), r, r * flat, r * flat, 0.12f + 0.76f * s / total, first + near - 1, first + near, blend)
        })
    }

    /** Visera curva hacia atrás, unida al borde de la gorra. */
    private fun visor() {
        val u = CharacterAtlas.solidU(CharacterAtlas.ACCENT)
        val v = CharacterAtlas.solidV(CharacterAtlas.ACCENT)
        out.piece()
        val across = sides(10, 6)
        val deep = sides(3, 2)
        val inside = Vector3()
        val layers = Array(2) { layer ->
            Array(deep + 1) { j ->
                IntArray(across + 1) { i ->
                    val a = (i / across.toFloat() - 0.5f) * 2f
                    val t = j / deep.toFloat()
                    val turn = 0.5f + a * 0.175f
                    val y = 0.134f + 0.006f * a * a
                    form.skull(if (turn > 0.5f) turn - 1f else turn, y, tmp)
                    val length = tmp.len2().let { kotlin.math.sqrt(tmp.x * tmp.x + tmp.z * tmp.z) }
                    val reach = (length + 0.004f + t * 0.078f * cos(a * 1.35f)) / length
                    tmp.set(tmp.x * reach, headY + y + 0.006f - 0.022f * t - 0.016f * a * a * t - layer * 0.008f, tmp.z * reach)
                    out.vertex(tmp, u, v, Bone.HEAD.ordinal)
                }
            }
        }
        fun at(layer: Int, j: Int, i: Int) = layers[layer][j][i]
        for (layer in 0..1) for (j in 0 until deep) for (i in 0 until across) {
            inside.set(0f, headY + if (layer == 0) -1f else 1f, -0.15f)
            out.quad(at(layer, j, i), at(layer, j, i + 1), at(layer, j + 1, i + 1), at(layer, j + 1, i), inside)
        }
        inside.set(0f, headY + 0.13f, -0.08f)
        for (i in 0 until across) out.quad(at(0, deep, i), at(0, deep, i + 1), at(1, deep, i + 1), at(1, deep, i), inside)
    }

    companion object {
        /** Longitud de cada eslabón colgante. */
        const val LINK = 0.092f
        private const val TOP = 0.255f

        /** Cabeza de 16 columnas por 12 franjas. */
        private const val HEAD_SIDES = 16
        private val HEAD_ROWS = floatArrayOf(-0.022f, -0.004f, 0.016f, 0.038f, 0.060f, 0.079f, 0.098f, 0.120f, 0.146f, 0.176f, 0.206f, 0.236f, 0.255f)
        private const val SHADOW_TRIANGLES = 100

        /** Cadenas colgantes de cada peinado, en el marco de la cabeza. */
        fun chains(look: StreetLook): List<HairChain> = when (look.hair) {
            HairStyle.PONYTAIL -> listOf(HairChain(LINK, Vector3(0f, 0.174f, -0.128f), Vector3(0f, 0.25f, -1f)))
            HairStyle.BRAIDS -> listOf(
                HairChain(LINK, Vector3(0.044f, 0.040f, -0.082f), Vector3(0.45f, -0.55f, -0.7f)),
                HairChain(LINK, Vector3(-0.044f, 0.040f, -0.082f), Vector3(-0.45f, -0.55f, -0.7f))
            )
            HairStyle.BANDANA -> listOf(
                HairChain(LINK * 1f, Vector3(0.012f, 0.098f, -0.116f), Vector3(0.40f, 0.05f, -1f)),
                HairChain(LINK * 1f, Vector3(-0.012f, 0.094f, -0.116f), Vector3(-0.45f, -0.10f, -1f))
            )
            else -> emptyList()
        }
    }
}
