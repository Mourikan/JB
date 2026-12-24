package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.input.TouchControls
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.roundToInt

/** Marcador, distancia, FPS y controles táctiles. Altura virtual fija de 720. */
class Hud : Disposable {
    private val shapes = ShapeRenderer()
    private val projection = Matrix4()
    private var left = 0f
    private var right = 0f
    private val color = Color()

    fun resize(pixelHeight: Int, controls: TouchControls) {
        val scale = TouchControls.HEIGHT / pixelHeight
        left = Gdx.graphics.safeInsetLeft * scale + 36f
        right = controls.width - Gdx.graphics.safeInsetRight * scale - 36f
        projection.setToOrtho2D(0f, 0f, controls.width, TouchControls.HEIGHT)
    }

    fun render(session: GameSession, controls: TouchControls) {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        shapes.projectionMatrix = projection
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        scoreboard(session)
        info(session)
        feedback(session, controls.width / 2)
        controls(session, controls)
        shapes.end()
    }

    private fun scoreboard(session: GameSession) {
        val top = TouchControls.HEIGHT - 66f
        ink(Palette.IVORY, 1f)
        val total = session.score.points.toString()
        StrokeFont.draw(shapes, total, left, top, 38f)
        val x = left + StrokeFont.width(total, 38f) + 30f
        ink(Palette.IVORY, 0.8f)
        StrokeFont.draw(shapes, "1PT ${session.score.onePointers}", x, top + 23f, 15f)
        ink(Palette.CORAL, 1f)
        StrokeFont.draw(shapes, "2PT ${session.score.twoPointers}", x, top, 15f)
    }

    private fun info(session: GameSession) {
        val top = TouchControls.HEIGHT - 52f
        val centimeters = (session.distanceToHoop * 100f).roundToInt()
        val fraction = centimeters % 100
        val distance = "${centimeters / 100}.${if (fraction < 10) "0" else ""}$fraction M"
        val beyondArc = session.distanceToHoop > Court.THREE_POINT_RADIUS
        ink(if (beyondArc) Palette.CORAL else Palette.IVORY, 1f)
        StrokeFont.draw(shapes, distance, right - StrokeFont.width(distance, 24f), top, 24f)
        val fps = "${Gdx.graphics.framesPerSecond} FPS"
        ink(Palette.IVORY, 0.55f)
        StrokeFont.draw(shapes, fps, right - StrokeFont.width(fps, 13f), top - 28f, 13f)
    }

    private fun feedback(session: GameSession, cx: Float) {
        if (session.timeSinceScore < 1.4f) {
            ink(Palette.GOOD, ((1.4f - session.timeSinceScore) / 0.4f).coerceAtMost(1f))
            StrokeFont.drawCentered(shapes, "+${session.lastPoints}", cx, 560f, 56f)
        }
        if (session.attempts == 0 || session.timeSinceRelease > 1.6f) return
        val ms = (session.lastTiming * 1000f).roundToInt()
        val clean = abs(ms) <= CLEAN_MS
        val label = if (clean) "LIMPIO" else if (ms < 0) "PRONTO" else "TARDE"
        val sign = if (ms > 0) "+" else ""
        ink(
            if (clean) Palette.GOOD else if (ms < 0) Palette.IVORY else Palette.LATE,
            ((1.6f - session.timeSinceRelease) / 0.4f).coerceAtMost(1f)
        )
        StrokeFont.drawCentered(shapes, "$label $sign$ms MS", cx, 660f, 20f)
    }

    private fun controls(session: GameSession, c: TouchControls) {
        if (c.stickActive) {
            ink(Palette.IVORY, 0.12f)
            shapes.circle(c.stickOrigin.x, c.stickOrigin.y, TouchControls.STICK_RADIUS, 40)
            ink(Palette.IVORY, 0.55f)
            shapes.circle(c.stickKnob.x, c.stickKnob.y, 36f, 28)
        } else {
            ink(Palette.IVORY, 0.07f)
            shapes.circle(left + 145f, 165f, TouchControls.STICK_RADIUS, 40)
            ink(Palette.IVORY, 0.16f)
            shapes.circle(left + 145f, 165f, 36f, 28)
        }

        val enabled = session.handler.hasBall
        ink(Palette.RIM, if (c.shootPressed) 0.95f else if (enabled) 0.72f else 0.30f)
        shapes.circle(c.shootCenter.x, c.shootCenter.y, TouchControls.SHOOT_RADIUS * if (c.shootPressed) 0.93f else 1f, 44)
        ink(Palette.IVORY, 1f)
        StrokeFont.drawCentered(shapes, "TIRO", c.shootCenter.x, c.shootCenter.y - 14f, 28f)

        ink(Palette.STEEL, if (c.resetPressed) 1f else 0.75f)
        shapes.circle(c.resetCenter.x, c.resetCenter.y, TouchControls.RESET_RADIUS, 32)
        ink(Palette.IVORY, 0.95f)
        StrokeFont.drawCentered(shapes, "RESET", c.resetCenter.x, c.resetCenter.y - 7f, 14f)
    }

    private fun ink(base: Color, alpha: Float) {
        color.set(base).a = alpha.coerceIn(0f, 1f)
        shapes.color = color
    }

    override fun dispose() = shapes.dispose()

    private companion object {
        const val CLEAN_MS = 40
    }
}
