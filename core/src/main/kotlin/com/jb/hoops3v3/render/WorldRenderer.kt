package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.environment.DirectionalLight
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession

class WorldRenderer : Disposable {
    val rig = CameraRig()
    private val sky = SkyRenderer()
    private val batch = ModelBatch()
    private val overlay = OverlayRenderer()
    private val playerModel = LowPolyPlayerModel()

    private val sceneModel = CourtModel.buildScene()
    private val glassModel = CourtModel.buildGlass()
    private val ballModel = BallModel.build()
    private val scene = ModelInstance(sceneModel)
    private val glass = ModelInstance(glassModel)
    private val ball = ModelInstance(ballModel)

    private val environment = Environment().apply {
        set(ColorAttribute(ColorAttribute.AmbientLight, Palette.AMBIENT))
        set(ColorAttribute(ColorAttribute.Fog, Palette.HORIZON))
        add(DirectionalLight().set(Palette.SUN, Palette.SUN_X, Palette.SUN_Y, Palette.SUN_Z))
    }

    private val playerPos = Vector3()
    private val ballPos = Vector3()

    fun resize(width: Int, height: Int) = rig.resize(width, height)

    fun render(dt: Float, session: GameSession) {
        val player = session.player
        val body = session.world.ball
        playerPos.set(player.prevPos).lerp(player.pos, session.alpha)
        ballPos.set(body.prevPos).lerp(body.pos, session.alpha)
        ball.transform.set(ballPos, body.orientation)

        rig.update(dt, playerPos, ballPos, session.handler.state == BallState.LOOSE)
        playerModel.update(dt, session, playerPos, ballPos)

        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        sky.render(rig.camera)

        batch.begin(rig.camera)
        batch.render(scene, environment)
        playerModel.render(batch, environment)
        batch.render(ball, environment)
        batch.end()

        overlay.render(rig.camera, session, playerPos, ballPos)

        // El vidrio va al final para que red y balón se vean a través de él.
        batch.begin(rig.camera)
        batch.render(glass, environment)
        batch.end()
    }

    override fun dispose() {
        sky.dispose()
        batch.dispose()
        overlay.dispose()
        playerModel.dispose()
        sceneModel.dispose()
        glassModel.dispose()
        ballModel.dispose()
    }
}
