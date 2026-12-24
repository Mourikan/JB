package com.jb.hoops3v3.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.Vector2
import com.jb.hoops3v3.gameplay.FoulSystem
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Tone
import com.jb.hoops3v3.input.TouchControls
import com.jb.hoops3v3.render.Palette
import kotlin.math.ceil

/** Marcador minimalista, faltas, avisos breves y botones táctiles del partido. */
class StreetHud(private val ui: UiCanvas) {
    fun render(session: GameSession, controls: TouchControls, rivalColor: Color) {
        val cx = ui.width / 2
        scoreboard(session, cx, rivalColor)
        if (session.match.phase == Phase.OVER) return
        notices(session, cx)
        controls(session, controls)
        pauseButton(controls)
    }

    private fun scoreboard(session: GameSession, cx: Float, rivalColor: Color) {
        val match = session.match
        val y = UiCanvas.HEIGHT - 78f
        val half = 262f
        ui.panel(cx - half, y, half * 2, 60f, 30f, Palette.INK, 0.62f)
        ui.border(cx - half, y, half * 2, 60f, 30f, 2f, Palette.IVORY, 0.26f)
        val mid = y + 30f
        ui.text("TÚ", cx - 158f, mid, 26f, Palette.CORAL, 1f, Align.CENTER)
        ui.text("RIVAL", cx + 158f, mid, 26f, readable(rivalColor), 1f, Align.CENTER)
        ui.text(match.score[0].toString(), cx - 26f, mid, 46f, Palette.IVORY, 1f, Align.RIGHT)
        ui.text("-", cx, mid, 34f, Palette.IVORY, 0.6f, Align.CENTER)
        ui.text(match.score[1].toString(), cx + 26f, mid, 46f, Palette.IVORY, 1f, Align.LEFT)

        for (p in session.players) {
            if (p.index % GameSession.TEAM >= session.config.teamSize) continue
            foulDots(
                if (p.team == 0) cx - half + 20f else cx + half - 20f - 4 * 9f, y + 45f - (p.index % GameSession.TEAM) * 15f,
                p.fouls, p.ejected, p === session.controlled, if (p.team == 0) Palette.CORAL else readable(rivalColor)
            )
        }
        // Balón: quién ataca.
        val bx = if (match.possession == 0) cx - 112f else cx + 100f
        ui.circle(bx + if (match.possession == 0) 0f else 6f, y + 9f, 4f, Palette.SUN_YELLOW, 0.95f)

        val urgent = match.phase == Phase.LIVE && match.shotClock < 5f
        ui.panel(cx - 62f, y - 26f, 124f, 24f, 12f, if (urgent) Palette.BAD else Palette.INK, if (urgent) 0.95f else 0.55f)
        if (urgent) ui.text("TIRO ${ceil(match.shotClock).toInt()}", cx, y - 14f, 17f, Palette.IVORY, 1f, Align.CENTER)
        else ui.text("A ${match.target} PTS", cx, y - 14f, 17f, Palette.IVORY, 0.9f, Align.CENTER)
    }

    /** Cinco puntos por jugador; se encienden con cada falta. */
    private fun foulDots(x: Float, y: Float, fouls: Int, ejected: Boolean, mine: Boolean, color: Color) {
        for (i in 0 until FoulSystem.LIMIT) {
            val on = i < fouls
            val tint = if (ejected) Palette.BAD else if (on) color else Palette.IVORY
            ui.circle(x + i * 9f, y, if (on) 3.6f else 2.8f, tint, if (on) 1f else if (mine) 0.55f else 0.24f)
        }
    }

    /** Los colores casi negros de algunos rivales se aclaran para leerse sobre el panel oscuro. */
    private val readableInk = Color()
    private fun readable(c: Color): Color {
        val light = 0.30f * c.r + 0.59f * c.g + 0.11f * c.b
        return if (light > 0.50f) c else readableInk.set(c).lerp(Color.WHITE, 0.90f * (0.68f - light))
    }

    private fun notices(session: GameSession, cx: Float) {
        val feedback = session.feedback
        if (feedback.age < MESSAGE_TIME && feedback.text.isNotEmpty()) {
            val tone = when (feedback.tone) {
                Tone.GOOD -> Palette.SUN_YELLOW
                Tone.BAD -> Palette.BAD
                Tone.NEUTRAL -> Palette.IVORY
            }
            // Entra con un leve rebote de escala y se desvanece.
            val pop = 1f + 0.30f * (1f - feedback.age / 0.12f).coerceIn(0f, 1f)
            val alpha = ((MESSAGE_TIME - feedback.age) / 0.30f).coerceAtMost(1f)
            ui.text(feedback.text, cx + 2.5f, 109.5f, 42f * pop, Palette.INK, 0.6f * alpha, Align.CENTER)
            ui.text(feedback.text, cx, 112f, 42f * pop, tone, alpha, Align.CENTER)
        }
        val match = session.match
        val me = session.controlled ?: return
        val hint = when {
            match.phase == Phase.CHECK -> if (match.possession == 0) "ATACAS" else "DEFIENDES"
            match.phase == Phase.MADE && match.possession == 0 -> "RECOGE EL BALÓN"
            match.mustClear && session.hasBall(me) -> "SACA EL BALÓN DEL ARCO"
            else -> return
        }
        val w = ui.measure(hint, 20f) + 44f
        ui.panel(cx - w / 2, 36f, w, 38f, 19f, Palette.INK, 0.48f)
        ui.text(hint, cx, 55f, 20f, Palette.IVORY, 1f, Align.CENTER)
    }

    private fun controls(session: GameSession, c: TouchControls) {
        if (c.stickActive) {
            ui.circle(c.stickOrigin.x, c.stickOrigin.y, TouchControls.STICK_RADIUS, Palette.INK, 0.18f)
            ui.ring(c.stickOrigin.x, c.stickOrigin.y, TouchControls.STICK_RADIUS, 3f, Palette.IVORY, 0.5f)
            ui.circle(c.stickKnob.x, c.stickKnob.y, 38f, Palette.IVORY, 0.75f)
        } else {
            val x = ui.insetLeft + 181f
            ui.ring(x, 165f, TouchControls.STICK_RADIUS, 3f, Palette.IVORY, 0.22f)
            ui.circle(x, 165f, 34f, Palette.IVORY, 0.20f)
        }

        val me = session.controlled ?: return
        val attacking = session.hasBall(me)
        val primary = when {
            !attacking -> when {
                session.aerial.lob != null && session.aerial.selfOopWindow && me.hoopDistance < 4f -> "CLAVADA"
                session.hustle.available(me) -> "PLANCHA"
                session.fouls.victimFor(me) != null -> "BLOQUEO"
                else -> "SALTO"
            }
            else -> when (session.shotKind(me)) {
                Move.DUNK -> "CLAVADA"
                Move.LAYUP -> "DEJADA"
                Move.HOOK -> "GANCHO"
                else -> "TIRO"
            }
        }
        val teammateBall = session.handler.owner.let { it != null && it !== me && it.team == 0 }
        val busy = me.recovery > 0f || me.prone
        button(c.primaryCenter, TouchControls.PRIMARY_RADIUS, primary, 27f, Palette.CORAL, Palette.IVORY, c.primaryPressed, busy)
        // Barrido que avisa de que mantener pulsado será falta dura.
        if (me.guardPress >= 0f) {
            ui.ring(
                c.primaryCenter.x, c.primaryCenter.y, TouchControls.PRIMARY_RADIUS + 14f, 7f, Palette.BAD, 1f, 0.25f,
                (me.guardPress / FoulSystem.HOLD_TIME).coerceIn(0.02f, 1f)
            )
        }
        val small = TouchControls.SECONDARY_RADIUS
        button(c.secondaryCenter, small, if (attacking) "FINTA" else "ROBO", 20f, Palette.INK, Palette.IVORY, c.secondaryPressed, busy)
        button(c.bodyCenter, small, if (attacking) "CUERPO" else "MARCA", 19f, Palette.INK, Palette.IVORY, c.bodyPressed, false)
        val passLabel = if (attacking) "PASE" else if (teammateBall) "PIDE" else "CAMBIO"
        button(c.passCenter, small, passLabel, 20f, Palette.SUN_YELLOW, Palette.INK, c.passPressed, false)
        if (session.aerial.canLob(me)) {
            button(c.boardCenter, small, "TABLERO", 18f, Palette.IVORY, Palette.INK, false, false)
        }
    }

    private fun button(at: Vector2, radius: Float, label: String, size: Float, base: Color, ink: Color, pressed: Boolean, disabled: Boolean) {
        val r = if (pressed) radius * 0.94f else radius
        val alpha = if (disabled) 0.30f else if (pressed) 0.95f else if (base === Palette.INK) 0.50f else 0.82f
        ui.circle(at.x, at.y, r, base, alpha)
        ui.ring(at.x, at.y, r + 5f, 3f, Palette.IVORY, if (pressed) 1f else 0.65f)
        ui.text(label, at.x, at.y, size, ink, if (disabled) 0.5f else 1f, Align.CENTER, maxWidth = radius * 1.72f)
    }

    private fun pauseButton(c: TouchControls) {
        val x = c.pauseCenter.x
        val y = c.pauseCenter.y
        ui.circle(x, y, TouchControls.PAUSE_RADIUS, Palette.INK, 0.42f)
        ui.ring(x, y, TouchControls.PAUSE_RADIUS, 2f, Palette.IVORY, 0.35f)
        for (side in -1..1 step 2) ui.panel(x + side * 7f - 3.5f, y - 10f, 7f, 20f, 3f, Palette.IVORY, 0.95f)
    }

    private companion object {
        const val MESSAGE_TIME = 1.25f
    }
}
