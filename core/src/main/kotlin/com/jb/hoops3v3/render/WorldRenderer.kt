package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalShadowLight
import com.badlogic.gdx.graphics.g3d.shaders.DepthShader
import com.badlogic.gdx.graphics.g3d.utils.DepthShaderProvider
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.GameSession
import kotlin.concurrent.thread

/**
 * Dibuja la cancha y los seis jugadores en dos pasadas (tinta y color). Las texturas de cada [CourtTheme] y de sus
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
    private val outline = CelOutlineRenderer()
    private val overlay = OverlayRenderer()
    private val vfx = VfxRenderer()
    private val watcher = GameWatcher()
    private val ballModel = BallModel.build(textures.ball)
    private val ball = ModelInstance(ballModel)

    private var court: CourtEnvironmentRenderer? = null
    private var home = emptyList<StylizedCharacter>()
    private var rivals = emptyList<StylizedCharacter>()
    private var requested: CourtTheme? = null

    /** Resultado del hilo pintor: imágenes listas para subir a la GPU. */
    private class Painted(val theme: CourtTheme, val court: CourtPaint, val home: List<Pixmap>, val rivals: List<Pixmap>) {
        fun dispose() {
            court.floor.dispose()
            court.mural.dispose()
            home.forEach { it.dispose() }
            rivals.forEach { it.dispose() }
        }
    }

    /** Se escribe y se lee con [painting] tomado. */
    private var painted: Painted? = null
    private val painting = Any()

    @Volatile
    private var paintFailure: Throwable? = null

    /** Sucesos del último cuadro, para el sonido. */
    val cues get() = watcher.cues

    /** Sol bajo que cubre toda la media cancha. */
    @Suppress("DEPRECATION")
    private val sun = DirectionalShadowLight(SHADOW_SIZE, SHADOW_SIZE, 21f, 21f, 1f, 48f).apply {
        set(Palette.SUN, Vector3(SHADOW_CENTER).sub(SUN_POSITION).nor())
    }

    private val fog = ColorAttribute(ColorAttribute.Fog, Palette.INK)
    private val environment = Environment().apply {
        set(fog)
        add(sun)
        shadowMap = sun
    }

    private val positions = Array(GameSession.TEAM * 2) { Vector3() }
    private val ballPos = Vector3()
    private val drawnBall = Vector3()
    private var shakesSeen = 0
    private var lastSession: GameSession? = null

    /** Verdadero mientras la cancha pedida no está montada. */
    val loading: Boolean get() = court == null || court?.theme !== requested

    fun request(theme: CourtTheme) {
        if (requested === theme) return
        synchronized(painting) { requested = theme }
        val first = home.isEmpty()
        thread(name = "pintor") {
            try {
                val ready = Painted(
                    theme, CourtPaint(theme),
                    if (first) StreetLook.HOME.mapIndexed { i, look -> CharacterAtlas.paint(look, HOME_NUMBERS[i]) } else emptyList(),
                    StreetLook.rivals(theme).mapIndexed { i, look -> CharacterAtlas.paint(look, RIVAL_NUMBERS[i]) }
                )
                // Un encargo antiguo que acaba tarde no debe pisar al vigente.
                synchronized(painting) {
                    if (theme === requested) {
                        painted?.dispose()
                        painted = ready
                    } else ready.dispose()
                }
            } catch (t: Throwable) {
                paintFailure = t
            }
        }
    }

    /** Monta en el hilo GL la última cancha pintada. */
    private fun install() {
        paintFailure?.let { throw IllegalStateException("Fallo al pintar la cancha", it) }
        val ready = synchronized(painting) { painted.also { painted = null } } ?: return
        val theme = ready.theme
        if (theme !== requested || theme === court?.theme) {
            ready.dispose()
            return
        }
        if (home.isEmpty()) home = StreetLook.HOME.mapIndexed { i, look -> StylizedCharacter(look, ready.home[i]) }
        else ready.home.forEach { it.dispose() }
        court?.dispose()
        rivals.forEach { it.dispose() }
        court = CourtEnvironmentRenderer(theme, textures, ready.court)
        rivals = StreetLook.rivals(theme).mapIndexed { i, look -> StylizedCharacter(look, ready.rivals[i]) }
        light.shade.set(theme.shade)
        light.middle.set(theme.mid)
        light.lit.set(theme.lit)
        light.rim.set(theme.horizon).lerp(Palette.LAMP, 0.35f)
        light.neon.set(theme.paintC).lerp(theme.zenith, 0.25f)
        fog.color.set(theme.horizon).lerp(theme.middle, 0.35f)
    }

    fun resize(width: Int, height: Int) = rig.resize(width, height)

    /** [orbiting]: cámara de menú en lugar de la de juego. */
    fun render(dt: Float, session: GameSession, orbiting: Boolean) {
        install()
        val scene = court
        if (scene == null) {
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
        watcher.update(dt, session)
        for (cue in watcher.cues) {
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
        for (p in session.players) if (p.active) model(p.index).update(dt, session, p, positions[p.index], ballPos)
        drawnBall.set(ballPos)
        session.players.firstOrNull { it.active && session.hasBall(it) }?.let { drawnBall.add(model(it.index).ballOffset) }
        ball.transform.set(drawnBall, body.orientation)

        sun.begin(SHADOW_CENTER, sun.direction)
        shadowBatch.begin(sun.camera)
        scene.renderCasters(shadowBatch)
        for (p in session.players) if (p.active) shadowBatch.render(model(p.index).caster)
        shadowBatch.render(ball)
        shadowBatch.end()
        sun.end()

        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        sky.render(dt, rig.camera, scene.theme)

        outline.begin(rig.camera)
        for (p in session.players) if (p.active) outline.render(model(p.index))
        outline.render(ball)
        outline.end()

        batch.begin(rig.camera)
        scene.renderOpaque(batch, environment)
        for (p in session.players) if (p.active) batch.render(model(p.index), environment)
        batch.render(ball, environment)
        batch.end()

        overlay.render(rig.camera, session, scene.theme, positions, drawnBall)
        vfx.render(rig.camera, scene.theme, drawnBall)

        // El vidrio va al final para que red y balón se vean a través de él.
        batch.begin(rig.camera)
        scene.renderGlass(batch, environment)
        batch.end()

        if (!orbiting) overlay.renderShotBar(rig.camera, session, positions)
    }

    private fun model(index: Int) = if (index < GameSession.TEAM) home[index] else rivals[index - GameSession.TEAM]

    override fun dispose() {
        sky.dispose()
        batch.dispose()
        shadowBatch.dispose()
        sun.dispose()
        overlay.dispose()
        outline.dispose()
        vfx.dispose()
        court?.dispose()
        home.forEach { it.dispose() }
        rivals.forEach { it.dispose() }
        ballModel.dispose()
        textures.dispose()
    }

    private companion object {
        const val SHADOW_SIZE = 2048
        val HOME_NUMBERS = intArrayOf(23, 7, 34)
        val RIVAL_NUMBERS = intArrayOf(10, 3, 91)
        val SUN_POSITION = Vector3(12f, 16f, 10f)
        val SHADOW_CENTER = Vector3(0f, 0f, 4.6f)
    }
}
