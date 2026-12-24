package com.jb.hoops3v3

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.math.Vector2
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.input.TouchControls
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.render.Hud
import com.jb.hoops3v3.render.WorldRenderer
import kotlin.math.min

class HoopsGame : ApplicationAdapter() {
    val session = GameSession(System.nanoTime().toInt() or 1)
    private lateinit var controls: TouchControls
    private lateinit var world: WorldRenderer
    private lateinit var hud: Hud
    private val move = Vector2()

    override fun create() {
        controls = TouchControls(session)
        world = WorldRenderer()
        hud = Hud()
        Gdx.input.inputProcessor = controls
    }

    override fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        Gdx.gl.glViewport(0, 0, width, height)
        controls.resize(width, height)
        world.resize(width, height)
        hud.resize(height, controls)
    }

    override fun render() {
        val dt = min(Gdx.graphics.deltaTime, Court.MAX_FRAME_TIME)
        world.rig.toWorld(controls.stick, move)
        val input = session.human.input
        input.moveX = move.x
        input.moveZ = move.y
        input.body = controls.bodyPressed
        input.lock = controls.bodyPressed
        session.update(dt)
        world.render(dt, session)
        hud.render(session, controls)
    }

    override fun pause() = controls.releaseAll()

    override fun dispose() {
        world.dispose()
        hud.dispose()
    }
}
