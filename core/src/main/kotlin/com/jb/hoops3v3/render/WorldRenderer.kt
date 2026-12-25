package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.shaders.DepthShader
import com.badlogic.gdx.graphics.g3d.utils.DepthShaderProvider
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.gameplay.GameSession
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.concurrent.thread

/**
 * Dibuja la cancha y los seis jugadores. Las texturas de cada [CourtTheme] y de sus
 * personajes se pintan en segundo plano antes de montarse.
 */
class WorldRenderer : Disposable {
    val rig = CameraRig()
    private val light = ToonLight()
    private val sky = SkyRenderer()
    private val textures = ProceduralTextures()
    private val batch = ModelBatch(ToonLowPolyShader.Provider(light))
    private val shadowBatch = ModelBatch(DepthShaderProvider(DepthShader.Config().apply {
        numBones = StylizedCharacter.BONES
        numBoneWeights = 2
    }))
    private val glaze = GlazeBatch()
    private val overlay = OverlayRenderer(glaze)
    private val vfx = VfxRenderer(glaze)
    private val watcher = GameWatcher()
    private val ballModel = BallModel.build(textures.ball)
    private val ball = ModelInstance(ballModel)

    private var court: CourtEnvironmentRenderer? = null

    /** Los tres locales y los tres rivales, y para qué cancha se vistió cada rival. Se montan según van llegando. */
    private val cast = arrayOfNulls<StylizedCharacter>(GameSession.TEAM * 2)
    private val dressed = arrayOfNulls<CourtTheme>(GameSession.TEAM * 2)
    @Volatile
    private var requested: CourtTheme? = null

    /** Locales ya encargados: se pintan una sola vez y sirven en todas las canchas. */
    private val hired: MutableSet<Int> = Collections.synchronizedSet(HashSet())

    /** Pieza terminada por el hilo pintor. [theme] nulo vale para cualquier cancha. */
    private class Delivery(val theme: CourtTheme?, val mount: () -> Unit, val discard: () -> Unit)

    /** Se leen y se escriben con [painting] tomado. */
    private val deliveries = ArrayDeque<Delivery>()
    private var disposed = false
    private val painting = Any()

    @Volatile
    private var paintFailure: Throwable? = null

    /** Sucesos del último cuadro, para el sonido. */
    val cues get() = watcher.cues

    /** Sol bajo que cubre toda la media cancha. */
    @Suppress("DEPRECATION")
    private val sun = SunShadow(SHADOW_SIZE, 21f, 48f).apply {
        set(Palette.SUN, Vector3(SHADOW_CENTER).sub(SUN_POSITION).nor())
    }

    private val fog = ColorAttribute(ColorAttribute.Fog, Palette.INK)
    private val environment = Environment().apply {
        set(fog)
        add(sun)
        shadowMap = sun
    }

    private val positions = Array(GameSession.TEAM * 2) { Vector3() }

    /** Pies de un jugador tal como se dibujaron en el último cuadro. */
    fun position(index: Int): Vector3 = positions[index]

    private val ballPos = Vector3()
    private val drawnBall = Vector3()
    private val handPos = Vector3()
    private var shakesSeen = 0
    private var lastSession: GameSession? = null

    /** Verdadero mientras falta la cancha pedida o alguno de los jugadores de [session]. */
    fun loading(session: GameSession): Boolean {
        val theme = requested
        return court?.theme !== theme || session.players.any {
            it.active && (cast[it.index] == null || (it.index >= GameSession.TEAM && dressed[it.index] !== theme))
        }
    }

    fun request(theme: CourtTheme) {
        if (requested === theme) return
        synchronized(painting) { requested = theme }
        thread(name = "pintor", isDaemon = true) {
            try {
                paint(theme)
            } catch (t: Throwable) {
                paintFailure = t
            }
        }
    }

    /**
     * Hilo pintor. Primero la cancha provisional y los dos jugadores que salen en el menú, luego el resto de la
     * plantilla y al final, sin prisa, las imágenes a resolución completa.
     */
    private fun paint(theme: CourtTheme) {
        val crew = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 6)) { Thread(it, "pincel").apply { isDaemon = true } }
        val portraits = ConcurrentLinkedQueue<Pair<Int, CharacterPaint>>()
        try {
            val jobs = ArrayList<Future<*>>()
            val scenery = crew.submit(Callable { CourtScenery(theme) })
            jobs += crew.submit {
                val draft = CourtPaint(theme, draft = true)
                val ready = scenery.get()
                deliver(Delivery(theme, { mount(theme, ready, draft) }, draft::dispose))
            }
            for (i in 0 until GameSession.TEAM) for (slot in intArrayOf(i, i + GameSession.TEAM)) {
                val local = slot < GameSession.TEAM
                if (local && !hired.add(slot)) continue
                jobs += crew.submit {
                    val portrait = if (local) CharacterPaint(StreetLook.HOME[i], HOME_NUMBERS[i]) else CharacterPaint(StreetLook.rivals(theme)[i], RIVAL_NUMBERS[i])
                    portraits.add(slot to portrait)
                    deliver(Delivery(if (local) null else theme, { dress(slot, theme, portrait) }, portrait::dispose))
                }
            }
            jobs.forEach { it.get() }
        } finally {
            crew.shutdown()
        }
        Thread.currentThread().priority = Thread.MIN_PRIORITY
        for ((slot, portrait) in portraits) {
            val local = slot < GameSession.TEAM
            if (!local && theme !== requested) continue
            val image = portrait.refined()
            deliver(Delivery(if (local) null else theme, { cast[slot]?.refine(image) ?: image.dispose() }, image::dispose))
        }
        if (theme !== requested) return
        val final = CourtPaint(theme, draft = false)
        deliver(Delivery(theme, { court?.refine(final) ?: final.dispose() }, final::dispose))
    }

    private fun deliver(delivery: Delivery) {
        val late = synchronized(painting) {
            if (!disposed) deliveries.addLast(delivery)
            disposed
        }
        if (late) delivery.discard()
    }

    /** Monta en el hilo GL lo que ha llegado: todo mientras se carga, una pieza por cuadro mientras se juega. */
    private fun install(session: GameSession) {
        paintFailure?.let { throw IllegalStateException("Fallo al pintar la cancha", it) }
        do {
            val next = synchronized(painting) { deliveries.removeFirstOrNull() } ?: return
            // Un encargo antiguo que acaba tarde no debe pisar al vigente.
            if (next.theme != null && next.theme !== requested) next.discard() else next.mount()
        } while (loading(session))
    }

    private fun dress(slot: Int, theme: CourtTheme, portrait: CharacterPaint) {
        cast[slot]?.dispose()
        cast[slot] = StylizedCharacter(portrait)
        dressed[slot] = theme
    }

    private fun mount(theme: CourtTheme, scenery: CourtScenery, paint: CourtPaint) {
        court?.dispose()
        court = CourtEnvironmentRenderer(theme, textures, scenery, paint)
        light.shade.set(theme.shade)
        light.middle.set(theme.mid)
        light.lit.set(theme.lit)
        // Los jugadores se ven limpios en todas las canchas: el ambiente solo se tiñe un poco con la de turno.
        light.ambient.set(LAVENDER).lerp(theme.shade, 0.15f)
        light.sun.set(SUNLIGHT).lerp(theme.lit, 0.30f)
        fog.color.set(theme.horizon).lerp(theme.middle, 0.35f)
    }

    fun resize(width: Int, height: Int) = rig.resize(width, height)

    /** [bodyTime]: tiempo que avanzan los cuerpos, cero durante un impacto. [orbiting]: cámara de menú en lugar de la de juego. */
    fun render(dt: Float, bodyTime: Float, session: GameSession, orbiting: Boolean) {
        install(session)
        val scene = court
        if (scene == null || loading(session)) {
            Gdx.gl.glClearColor(Palette.INK.r, Palette.INK.g, Palette.INK.b, 1f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
            return
        }
        if (session !== lastSession) {
            lastSession = session
            shakesSeen = session.feedback.shakes
            rig.cut()
        }
        val body = session.world.ball
        for (p in session.players) positions[p.index].set(p.prevPos).lerp(p.pos, session.alpha)
        ballPos.set(body.prevPos).lerp(body.pos, session.alpha)
        watcher.update(bodyTime, session)
        for (i in 0 until watcher.cues.size) {
            val cue = watcher.cues[i]
            vfx.react(cue, scene.theme)
            scene.crowd.react(cue)
        }
        scene.crowd.update(dt)
        vfx.update(dt, session, ballPos)

        if (session.feedback.shakes != shakesSeen) {
            shakesSeen = session.feedback.shakes
            if (!orbiting) rig.shake.trigger(session.feedback.shakePower)
        }
        if (orbiting) rig.orbit(dt, ballPos) else rig.update(dt, session, positions, ballPos)
        for (p in session.players) if (p.active) model(p.index).update(bodyTime, session, p, positions[p.index], ballPos)
        drawnBall.set(ballPos)
        var hand: Vector3? = null
        for (p in session.players) if (p.active) {
            val body = model(p.index)
            // Tras soltarlo, el balón dibujado vuelve poco a poco a su trayectoria en vez de saltar.
            drawnBall.add(body.ballOffset)
            if (body.animation.streaking) hand = body.animation.skeleton.joint(Bone.R_HAND, handPos)
        }
        if (bodyTime > 0f) vfx.swing(hand)
        ball.transform.set(drawnBall, body.orientation)

        sun.begin(SHADOW_CENTER, sun.direction)
        shadowBatch.begin(sun.camera)
        scene.renderCasters(shadowBatch)
        for (p in session.players) if (p.active) shadowBatch.render(model(p.index)[Detail.SHADOW])
        shadowBatch.render(ball)
        shadowBatch.end()
        sun.end()

        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        sky.render(dt, rig.camera, scene.theme)

        batch.begin(rig.camera)
        scene.renderOpaque(batch, environment)
        // En los menús la cámara se acerca y hay menos que dibujar: el más próximo lleva la malla de primer plano.
        var nearest = -1
        var closest = CLOSE_UP * CLOSE_UP
        if (orbiting) for (p in session.players) if (p.active) {
            val d = positions[p.index].dst2(rig.camera.position)
            if (d < closest) {
                closest = d
                nearest = p.index
            }
        }
        for (p in session.players) if (p.active) {
            batch.render(model(p.index)[if (p.index == nearest) Detail.CLOSE else Detail.GAME], environment)
        }
        batch.render(ball, environment)
        batch.end()

        glaze.begin(rig.camera, depth = true)
        overlay.render(rig.camera, session, scene.theme, positions, drawnBall)
        vfx.render(rig.camera, scene.theme, drawnBall)
        glaze.end()

        // El vidrio va al final para que red y balón se vean a través de él.
        batch.begin(rig.camera)
        scene.renderGlass(batch, environment)
        batch.end()

    }

    private fun model(index: Int) = checkNotNull(cast[index]) { "Falta el jugador $index" }

    /** Tras volver de segundo plano: rehace el mapa de sombras si Android destruyó el contexto GL. */
    fun revive() = sun.revive()

    override fun dispose() {
        synchronized(painting) {
            disposed = true
            deliveries.forEach { it.discard() }
            deliveries.clear()
        }
        sky.dispose()
        batch.dispose()
        shadowBatch.dispose()
        sun.dispose()
        glaze.dispose()
        court?.dispose()
        cast.forEach { it?.dispose() }
        ballModel.dispose()
        textures.dispose()
    }

    private companion object {
        const val SHADOW_SIZE = 1024
        const val CLOSE_UP = 9f
        val LAVENDER: Color = Color(0.74f, 0.69f, 0.88f, 1f)
        val SUNLIGHT: Color = Color(1.09f, 1.02f, 0.94f, 1f)
        val HOME_NUMBERS = intArrayOf(23, 7, 34)
        val RIVAL_NUMBERS = intArrayOf(10, 3, 91)
        val SUN_POSITION = Vector3(12f, 16f, 10f)
        val SHADOW_CENTER = Vector3(0f, 0f, 4.6f)
    }
}
