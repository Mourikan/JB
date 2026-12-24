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

class WorldRenderer : Disposable {
    val rig = CameraRig()
    private val sky = SkyRenderer()

    private val textures = ProceduralTextures()
    private val batch = ModelBatch(StylizedShaderProvider())
    private val shadowBatch = ModelBatch(DepthShaderProvider(DepthShader.Config().apply { numBones = 0 }))
    private val overlay = OverlayRenderer()
    private val court = CourtRenderer(textures)
    private val humanModel = LowPolyPlayerModel(Kit.HOME)
    private val rivalModel = LowPolyPlayerModel(Kit.AWAY)
    private val ballModel = BallModel.build(textures.ball)
    private val ball = ModelInstance(ballModel)

    /** Sol bajo de atardecer que cubre toda la media cancha. */
    @Suppress("DEPRECATION")
    private val sun = DirectionalShadowLight(1024, 1024, 18f, 18f, 1f, 45f).apply {
        val aim = Vector3(SHADOW_CENTER).sub(SUN_POSITION).nor()
        set(Palette.SUN, aim)
    }

    private val environment = Environment().apply {
        set(ColorAttribute(ColorAttribute.Fog, Palette.HORIZON))
        add(sun)
        shadowMap = sun
    }

    private val humanPos = Vector3()
    private val rivalPos = Vector3()
    private val ballPos = Vector3()
    private var shakesSeen = 0

    fun resize(width: Int, height: Int) = rig.resize(width, height)

    fun render(dt: Float, session: GameSession) {
        val body = session.world.ball
        humanPos.set(session.human.prevPos).lerp(session.human.pos, session.alpha)
        rivalPos.set(session.rival.prevPos).lerp(session.rival.pos, session.alpha)
        ballPos.set(body.prevPos).lerp(body.pos, session.alpha)
        ball.transform.set(ballPos, body.orientation)

        if (session.feedback.shakes != shakesSeen) {
            shakesSeen = session.feedback.shakes
            rig.shake.trigger(session.feedback.shakePower)
        }
        rig.update(dt, session, humanPos, rivalPos, ballPos)
        humanModel.update(dt, session, session.human, humanPos, ballPos)
        rivalModel.update(dt, session, session.rival, rivalPos, ballPos)

        sun.begin(SHADOW_CENTER, sun.direction)
        shadowBatch.begin(sun.camera)
        court.renderCasters(shadowBatch)
        humanModel.render(shadowBatch)
        rivalModel.render(shadowBatch)
        shadowBatch.render(ball)
        shadowBatch.end()
        sun.end()

        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        sky.render(rig.camera)

        batch.begin(rig.camera)
        court.renderOpaque(batch, environment)
        humanModel.render(batch, environment)
        rivalModel.render(batch, environment)
        batch.render(ball, environment)
        batch.end()

        overlay.render(dt, rig.camera, session, humanPos, rivalPos, ballPos)

        // El vidrio va al final para que red y balón se vean a través de él.
        batch.begin(rig.camera)
        court.renderGlass(batch, environment)
        batch.end()

        overlay.renderShotBar(rig.camera, session, humanPos)
    }

    override fun dispose() {
        sky.dispose()
        batch.dispose()
        shadowBatch.dispose()
        sun.dispose()
        overlay.dispose()
        court.dispose()
        humanModel.dispose()
        rivalModel.dispose()
        ballModel.dispose()
        textures.dispose()
    }

    private companion object {
        val SUN_POSITION = Vector3(12f, 16f, 10f)
        val SHADOW_CENTER = Vector3(0f, 0f, 4f)
    }
}
