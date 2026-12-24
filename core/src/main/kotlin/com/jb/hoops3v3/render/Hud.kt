package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchManager
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Tone
import com.jb.hoops3v3.input.TouchControls
import kotlin.math.ceil

/** Marcador, reloj, avisos, FPS y controles táctiles. Altura virtual fija de 720. */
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
        val cx = controls.width / 2
        scoreboard(session.match, cx)
        fps()
        if (session.match.phase == Phase.OVER) {
            gameOver(session.match, cx, controls.width)
        } else {
            notices(session, cx)
            controls(session, controls)
        }
        shapes.end()
    }

    private fun scoreboard(match: MatchManager, cx: Float) {
        val y = TouchControls.HEIGHT - 62f
        ink(Palette.ZENITH, 0.55f)
        shapes.rect(cx - 215f, y - 16f, 430f, 62f)
        ink(Palette.CORAL, 1f)
        shapes.rect(cx - 215f, y - 16f, 6f, 62f)
        ink(Palette.TURQUOISE, 1f)
        shapes.rect(cx + 209f, y - 16f, 6f, 62f)

        ink(Palette.CORAL, 1f)
        StrokeFont.draw(shapes, "TÚ", cx - 190f, y + 3f, 20f)
        ink(Palette.TURQUOISE, 1f)
        StrokeFont.draw(shapes, "IA", cx + 190f - StrokeFont.width("IA", 20f), y + 3f, 20f)
        ink(Palette.IVORY, 1f)
        val mine = match.score[0].toString()
        val theirs = match.score[1].toString()
        StrokeFont.draw(shapes, mine, cx - 26f - StrokeFont.width(mine, 30f), y, 30f)
        StrokeFont.draw(shapes, theirs, cx + 26f, y, 30f)
        ink(Palette.IVORY, 0.6f)
        StrokeFont.drawCentered(shapes, "-", cx, y + 2f, 26f)

        // Flecha de posesión junto al equipo que ataca.
        val attackerX = if (match.possession == 0) cx - 122f else cx + 122f
        ink(if (match.possession == 0) Palette.CORAL else Palette.TURQUOISE, 1f)
        shapes.circle(attackerX, y + 13f, 6f, 14)

        // Reloj de posesión: número y barra que se consume.
        val seconds = ceil(match.shotClock).toInt()
        val urgent = match.shotClock < 4f && match.phase == Phase.LIVE
        val clock = if (urgent) Palette.LATE else Palette.IVORY
        val fraction = match.shotClock / MatchManager.SHOT_CLOCK
        ink(clock, 0.9f)
        shapes.rect(cx - 209f * fraction, y - 20f, 418f * fraction, 4f)
        StrokeFont.drawCentered(shapes, seconds.toString(), cx, y - 50f, 20f)
    }

    private fun fps() {
        val text = "${Gdx.graphics.framesPerSecond} FPS"
        ink(Palette.IVORY, 0.5f)
        StrokeFont.draw(shapes, text, right - StrokeFont.width(text, 13f), TouchControls.HEIGHT - 40f, 13f)
    }

    private fun notices(session: GameSession, cx: Float) {
        val feedback = session.feedback
        if (feedback.age < MESSAGE_TIME) {
            val tone = when (feedback.tone) {
                Tone.GOOD -> Palette.GOOD
                Tone.BAD -> Palette.LATE
                Tone.NEUTRAL -> Palette.IVORY
            }
            // Entra con un leve rebote de escala y se desvanece.
            val pop = 1f + 0.35f * (1f - feedback.age / 0.12f).coerceIn(0f, 1f)
            ink(tone, ((MESSAGE_TIME - feedback.age) / 0.35f).coerceAtMost(1f))
            StrokeFont.drawCentered(shapes, feedback.text, cx, 562f, 27f * pop)
        }
        val match = session.match
        when {
            match.phase == Phase.CHECK -> {
                ink(Palette.IVORY, 0.85f)
                StrokeFont.drawCentered(shapes, if (match.possession == 0) "ATACAS" else "DEFIENDES", cx, 60f, 20f)
            }
            match.phase == Phase.MADE && match.possession == 0 -> {
                ink(Palette.WINDOW, 0.9f)
                StrokeFont.drawCentered(shapes, "RECOGE EL BALÓN", cx, 60f, 18f)
            }
            match.mustClear && session.hasBall(session.human) -> {
                ink(Palette.WINDOW, 0.9f)
                StrokeFont.drawCentered(shapes, "SACA EL BALÓN", cx, 60f, 18f)
            }
        }
    }

    private fun gameOver(match: MatchManager, cx: Float, width: Float) {
        ink(Palette.ZENITH, 0.72f)
        shapes.rect(0f, 250f, width, 230f)
        val won = match.winner == 0
        ink(if (won) Palette.GOOD else Palette.LATE, 1f)
        StrokeFont.drawCentered(shapes, if (won) "GANASTE" else "PERDISTE", cx, 380f, 60f)
        ink(Palette.IVORY, 0.9f)
        StrokeFont.drawCentered(shapes, "TOCA PARA LA REVANCHA", cx, 300f, 22f)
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

        val attacking = session.hasBall(session.human)
        val finishing = session.aerial.lob != null && session.aerial.selfOopWindow && session.human.hoopDistance < 4f
        val primary = when {
            !attacking -> if (finishing) "CLAVADA" else "SALTO"
            session.human.canDunk -> "CLAVADA"
            else -> "TIRO"
        }
        val secondary = if (attacking) "FINTA" else "ROBO"
        val busy = session.human.recovery > 0f
        button(c.primaryCenter, TouchControls.PRIMARY_RADIUS, primary, 24f, Palette.RIM, c.primaryPressed, busy)
        button(c.secondaryCenter, TouchControls.SECONDARY_RADIUS, secondary, 17f, Palette.STEEL, c.secondaryPressed, busy)
        button(c.bodyCenter, TouchControls.SECONDARY_RADIUS, if (attacking) "CUERPO" else "MARCA", 15f, Palette.STEEL, c.bodyPressed, false)
        if (session.aerial.canLob(session.human)) {
            button(c.boardCenter, TouchControls.SECONDARY_RADIUS, "TABLERO", 15f, Palette.KEY, false, false)
        }
    }

    private fun button(at: Vector2, radius: Float, label: String, size: Float, base: Color, pressed: Boolean, disabled: Boolean) {
        ink(Palette.IVORY, if (pressed) 0.55f else 0.16f)
        shapes.circle(at.x, at.y, radius + 4f, 44)
        ink(base, if (disabled) 0.35f else if (pressed) 1f else 0.80f)
        shapes.circle(at.x, at.y, if (pressed) radius * 0.95f else radius, 44)
        val height = minOf(size, size * radius * 1.65f / StrokeFont.width(label, size))
        ink(Palette.IVORY, if (disabled) 0.5f else 1f)
        StrokeFont.drawCentered(shapes, label, at.x, at.y - height / 2, height)
    }

    private fun ink(base: Color, alpha: Float) {
        color.set(base).a = alpha.coerceIn(0f, 1f)
        shapes.color = color
    }

    override fun dispose() = shapes.dispose()

    private companion object {
        const val MESSAGE_TIME = 1.3f
    }
}
