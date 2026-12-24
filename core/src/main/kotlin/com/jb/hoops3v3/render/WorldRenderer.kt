package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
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

/** Dibuja la cancha y los seis jugadores. Cada [CourtTheme] se pinta en segundo plano antes de montarse. */
class WorldRenderer : Disposable {
    val rig = CameraRig()
    private val light = ToonLight()
    private val sky = SkyRenderer()
    private val textures = ProceduralTextures()
    private val batch = ModelBatch(ToonLowPolyShader.Provider(light))
    private val shadowBatch = ModelBatch(DepthShaderProvider(DepthShader.Config().apply { numBones = 0 }))
    private val overlay = OverlayRenderer()
    private val ballModel = BallModel.build(textures.ball)
    private val ball = ModelInstance(ballModel)
    private val home = StreetLook.HOME.map { StreetPlayerModel(it) }

    private var court: CourtRenderer? = null
    private var rivals = emptyList<StreetPlayerModel>()
    private var requested: CourtTheme? = null

    @Volatile
    private var painted: Pair<CourtTheme, CourtPaint>? = null

    /** Sol bajo que cubre toda la media cancha. */
    @Suppress("DEPRECATION")
    private val sun = DirectionalShadowLight(1024, 1024, 21f, 21f, 1f, 48f).apply {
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
    private var shakesSeen = 0
    private var lastSession: GameSession? = null

    /** Verdadero mientras la cancha pedida no está montada. */
    val loading: Boolean get() = court == null || court?.theme !== requested

    fun request(theme: CourtTheme) {
        if (requested === theme) return
        requested = theme
        thread(name = "pintor") { painted = theme to CourtPaint(theme) }
    }

    /** Monta en el hilo GL la última cancha pintada. */
    private fun install() {
        val (theme, paint) = painted ?: return
        painted = null
        if (theme !== requested) {
            paint.floor.dispose()
            paint.mural.dispose()
            return
        }
        court?.dispose()
        rivals.forEach { it.dispose() }
        court = CourtRenderer(theme, textures, paint)
        rivals = StreetLook.rivals(theme).map { StreetPlayerModel(it) }
        light.shade.set(theme.shade)
        light.middle.set(theme.mid)
        light.lit.set(theme.lit)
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
        ball.transform.set(ballPos, body.orientation)

        if (session.feedback.shakes != shakesSeen) {
            shakesSeen = session.feedback.shakes
            if (!orbiting) rig.shake.trigger(session.feedback.shakePower)
        }
        if (orbiting) rig.orbit(dt, ballPos) else rig.update(dt, session, positions, ballPos)
        for (p in session.players) if (p.active) model(p.index).update(dt, session, p, positions[p.index], ballPos)

        sun.begin(SHADOW_CENTER, sun.direction)
        shadowBatch.begin(sun.camera)
        scene.renderCasters(shadowBatch)
        for (p in session.players) if (p.active) model(p.index).render(shadowBatch)
        shadowBatch.render(ball)
        shadowBatch.end()
        sun.end()

        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        sky.render(rig.camera, scene.theme)

        batch.begin(rig.camera)
        scene.renderOpaque(batch, environment)
        for (p in session.players) if (p.active) model(p.index).render(batch, environment)
        batch.render(ball, environment)
        batch.end()

        overlay.render(dt, rig.camera, session, scene.theme, positions, ballPos)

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
        court?.dispose()
        home.forEach { it.dispose() }
        rivals.forEach { it.dispose() }
        ballModel.dispose()
        textures.dispose()
    }

    private companion object {
        val SUN_POSITION = Vector3(12f, 16f, 10f)
        val SHADOW_CENTER = Vector3(0f, 0f, 4.6f)
    }
}
