package com.jb.hoops3v3.ui

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.AntiExploitBalancer
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.FoulSystem
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.PassSystem
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.Tone
import com.jb.hoops3v3.input.DefenseSwipeController
import com.jb.hoops3v3.input.TouchControls
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.render.Palette
import kotlin.math.ceil
import kotlin.math.min

/** Marcador de retransmisión, faltas, avisos breves y botones táctiles del partido. */
class StreetHud(private val ui: UiCanvas) {
    private val meter = ShotMeterRenderer(ui)

    // Textos ya hechos: el marcador se dibuja en cada cuadro y no debe crear cadenas.
    private val numbers = Array(100) { it.toString() }
    private var goal = 0
    private var goalText = ""
    private fun number(n: Int) = if (n in numbers.indices) numbers[n] else n.toString()
    private fun goalText(target: Int): String {
        if (goal != target) {
            goal = target
            goalText = "A $target"
        }
        return goalText
    }

    /** [feet]: posición dibujada de cada jugador. */
    fun render(session: GameSession, controls: TouchControls, rivalColor: Color, camera: Camera, feet: (Int) -> Vector3) {
        val cx = ui.width / 2
        scoreboard(session, cx, rivalColor)
        // Un aviso de regla ocupa el centro: la barra ya soltada y las etiquetas se retiran para no pisarlo.
        val ruling = session.feedback.life > RULE_LIFE && session.feedback.age < session.feedback.life
        val shooter = session.meter.player
        if (shooter != null && !(ruling && session.meter.released)) meter.render(session, camera, feet(shooter.index))
        val contested = session.contest.shooter
        if (contested != null && contested !== shooter && !ruling) meter.tag(session, camera, feet(contested.index))
        if (session.match.phase == Phase.OVER) return
        notices(session, cx)
        controls(session, controls)
        pauseButton(controls)
    }

    /** Solo el marcador, bajo los menús de pausa y resultado. */
    fun score(session: GameSession, rivalColor: Color) = scoreboard(session, ui.width / 2, rivalColor)

    private fun scoreboard(session: GameSession, cx: Float, rivalColor: Color) {
        val match = session.match
        // Barra de retransmisión: equipo y tanteo, equipo y tanteo, meta y reloj de posesión. Mide la mitad del ancho de pantalla.
        val width = MathUtils.clamp(ui.width * 0.49f, 600f, 800f)
        val left = cx - width / 2f
        val y = UiCanvas.HEIGHT - BAR_TOP - BAR
        val mid = y + BAR / 2f
        val team = width * 0.365f
        val meta = width * 0.17f
        val clock = width - 2f * team - meta
        ui.rect(left - 2f, y - 2f, width + 4f, BAR + 4f, BAR_BLACK, 0.92f)
        for (t in 0..1) {
            val x = left + t * team
            val color = if (t == 0) Palette.CORAL else rivalColor
            barInk.set(color).lerp(BAR_BLACK, 0.38f)
            ui.rect(x, y, team - 3f, BAR, barInk, 0.96f)
            // La casilla del tanteo, un punto más oscura.
            barInk.lerp(BAR_BLACK, 0.45f)
            ui.rect(x + team * 0.68f, y, team * 0.32f - 3f, BAR, barInk, 0.96f)
            // Balón: quién ataca.
            if (match.possession == t && match.phase != Phase.OVER) ui.circle(x + 15f, mid, 5.5f, Palette.SUN_YELLOW, 1f)
            ui.text(if (t == 0) "TÚ" else "RIVAL", x + 30f, mid + 5f, 27f, Palette.LINE, 1f, Align.LEFT)
            ui.text(number(match.score[t]), x + team * 0.84f - 1f, mid, 38f, Palette.LINE, 1f, Align.CENTER)
            // Faltas del equipo hacia el bonus: cuatro rayas que se encienden.
            val fouls = session.balance.teamFouls[t]
            for (i in 0 until AntiExploitBalancer.BONUS_FOULS) {
                val on = i < fouls
                ui.rect(x + 31f + i * (PIP + PIP_GAP), y + 5f, PIP, 4f, if (on) Palette.SUN_YELLOW else Palette.LINE, if (on) 1f else 0.28f)
            }
            // Con el otro equipo cargado, la próxima intencional vale un punto y el balón.
            if (session.balance.inBonus(1 - t)) tag("BONUS", x + team / 2f, y - 16f, Palette.SUN_YELLOW, Palette.INK)
        }
        val goalX = left + 2f * team
        ui.rect(goalX, y, meta - 3f, BAR, PLATE, 0.96f)
        ui.text(goalText(match.target), goalX + meta / 2f - 1f, mid, 22f, BAR_BLACK, 1f, Align.CENTER, maxWidth = meta - 14f)
        // Reloj de posesión: rojo apagado, y encendido en los cinco últimos segundos.
        val clockX = goalX + meta
        val urgent = match.phase == Phase.LIVE_PLAY && match.shotClock < 5f
        ui.rect(clockX, y, clock, BAR, if (urgent) CLOCK_HOT else CLOCK_RED, 0.98f)
        if (match.phase != Phase.OVER) ui.text(number(ceil(match.shotClock).toInt().coerceAtLeast(0)), clockX + clock / 2f, mid, 36f, if (urgent) Palette.LINE else CLOCK_INK, 1f, Align.CENTER)
        if (match.exact) tag("A 21 EXACTOS", goalX + meta / 2f, y - 16f, Palette.INK, Palette.IVORY)
        // Las faltas propias solo aparecen cuando de verdad importan.
        val me = session.controlled ?: return
        if (me.fouls >= FoulSystem.LIMIT - 2 && match.phase != Phase.OVER) {
            tag(if (me.fouls >= FoulSystem.LIMIT - 1) "4 FALTAS: ¡CUIDADO!" else "3 FALTAS", cx, y - 44f, if (me.fouls >= FoulSystem.LIMIT - 1) Palette.BAD else Palette.INK, Palette.IVORY)
        }
    }

    /** Etiqueta pequeña bajo el marcador, del ancho de su texto. */
    private fun tag(text: String, x: Float, y: Float, base: Color, ink: Color) {
        val w = ui.measure(text, 16f) + 26f
        ui.panel(x - w / 2f, y - 12f, w, 24f, 12f, base, if (base === Palette.INK) 0.62f else 0.95f)
        ui.text(text, x, y, 16f, ink, 0.95f, Align.CENTER)
    }

    private val barInk = Color()

    private fun notices(session: GameSession, cx: Float) {
        val feedback = session.feedback
        if (feedback.age < feedback.life && feedback.text.isNotEmpty()) {
            val tone = when (feedback.tone) {
                Tone.GOOD -> Palette.SUN_YELLOW
                Tone.BAD -> Palette.BAD
                Tone.NEUTRAL -> Palette.IVORY
            }
            // Entra con un leve rebote de escala y se desvanece.
            val pop = 1f + 0.30f * (1f - feedback.age / 0.12f).coerceIn(0f, 1f)
            val alpha = ((feedback.life - feedback.age) / 0.30f).coerceAtMost(1f)
            // Los avisos de regla son largos y se leen con el juego parado: arriba y más grandes.
            val rule = feedback.life > RULE_LIFE
            val y = if (rule) 560f else 112f
            val size = (if (rule) 40f else 38f) * pop
            val room = ui.width * if (rule) 0.7f else 0.46f
            if (!rule) {
                // Placa oscura: el parqué claro se come las letras.
                val wide = min(ui.measure(feedback.text, size), room) + 52f
                ui.panel(cx - wide / 2f, y - 29f, wide, 58f, 10f, BAR_BLACK, 0.66f * alpha)
            }
            ui.text(feedback.text, cx + 2.5f, y - 2.5f, size, Palette.INK, (if (rule) 0.9f else 0.6f) * alpha, Align.CENTER, maxWidth = room)
            ui.text(feedback.text, cx, y, size, tone, alpha, Align.CENTER, maxWidth = room)
        }
        val match = session.match
        val me = session.controlled ?: return
        val hint = when {
            match.phase == Phase.INBOUND_CHECK -> if (match.possession == 0) "TOCA PASE PARA SACAR" else "SACA EL RIVAL: DEFIENDE"
            match.onEdge(0) && session.hasBall(me) -> if (me.hoopDistance > Court.THREE_POINT_RADIUS) "DESDE AQUÍ VALE 2: BAJARÍAS A 15" else "UN PUNTO Y GANAS"
            else -> return
        }
        val w = ui.measure(hint, 20f) + 44f
        ui.panel(cx - w / 2, 36f, w, 38f, 19f, Palette.INK, 0.48f)
        ui.text(hint, cx, 55f, 20f, Palette.IVORY, 1f, Align.CENTER)
    }

    private fun controls(session: GameSession, c: TouchControls) {
        val k = c.size
        if (c.stickActive) {
            ui.circle(c.stickOrigin.x, c.stickOrigin.y, c.stickRadius, Palette.INK, 0.30f)
            ui.ring(c.stickOrigin.x, c.stickOrigin.y, c.stickRadius, 4f * k, Palette.IVORY, 0.6f)
            ui.circle(c.stickKnob.x, c.stickKnob.y, 40f * k, Palette.IVORY, 0.85f)
        } else {
            ui.circle(c.stickHome.x, c.stickHome.y, c.stickRadius, Palette.INK, 0.26f)
            ui.ring(c.stickHome.x, c.stickHome.y, c.stickRadius, 3f * k, Palette.IVORY, 0.55f)
            ui.circle(c.stickHome.x, c.stickHome.y, 36f * k, Palette.IVORY, 0.50f)
        }

        val me = session.controlled ?: return
        val mine = session.hasBall(me)
        val attacking = c.attacking
        // Durante el saque solo cuenta el pase.
        val inbound = session.match.phase == Phase.INBOUND_CHECK
        val busy = me.recovery > 0f || inbound
        // La acción concreta que saldrá del botón principal va en pequeño bajo su nombre.
        val detail = when {
            attacking && !mine -> "AL RECIBIR"
            attacking -> when (session.shotKind(me)) {
                Move.DUNK -> "CLAVADA"
                Move.LAYUP -> "DEJADA"
                Move.HOOK -> "GANCHO"
                else -> if (me.posting) "FADEAWAY" else "SUSPENSIÓN"
            }
            session.aerial.lob != null && session.aerial.selfOopWindow && me.hoopDistance < 4f -> "CLAVADA"
            session.fouls.victimFor(me) != null -> if (session.balance.inBonus(0)) "FALTA: +1 RIVAL" else "MANTÉN: FALTA"
            else -> "TAPÓN"
        }
        button(c.actionCenter, c.actionRadius, if (attacking) "TIRO" else "SALTO", detail, 30f * k, Palette.CORAL, Palette.IVORY, c.actionPressed, busy || mine && session.match.mustClear)
        // Barrido que avisa de que mantener pulsado será falta dura.
        if (me.guardPress >= 0f) {
            ui.ring(
                c.actionCenter.x, c.actionCenter.y, c.actionRadius + 15f * k, 8f * k, Palette.BAD, 1f, 0.25f,
                (me.guardPress / FoulSystem.HOLD_TIME).coerceIn(0.02f, 1f)
            )
        }
        if (attacking) button(c.anchorCenter, c.anchorRadius, "PASE", if (c.oopReady) "2 TOQUES: OOP" else passDetail(session, me, mine), 38f * k, Palette.SUN_YELLOW, Palette.INK, c.anchorPressed, !mine)
        else button(c.anchorCenter, c.anchorRadius, "MARCA", guardDetail(session), 35f * k, GUARD_BLUE, Palette.IVORY, c.guardHeld, false)
        if (c.defense.active && !attacking) guides(c)
        val small = c.satelliteRadius
        val adjust = attacking && session.finta.canAdjust(me)
        if (adjust) {
            // En el aire late en oro y verde: aún se puede rectificar.
            val beat = 0.5f + 0.5f * MathUtils.sin(me.airTime * ADJUST_BEAT)
            glow.set(Palette.SUN_YELLOW).lerp(Palette.GOOD, beat)
            ui.ring(c.feintCenter.x, c.feintCenter.y, small * (1.25f + 0.22f * beat), small * 0.14f, glow, 0.85f - 0.35f * beat)
            button(c.feintCenter, small * (1.04f + 0.08f * beat), "AJUSTE", "", 21f * k, glow, Palette.INK, c.feintPressed, false)
        } else button(c.feintCenter, small, if (attacking) "FINTA" else "ROBO", if (mine && me.posting) "GIRO" else "", 22f * k, Palette.INK, Palette.IVORY, c.feintPressed, busy || attacking && !mine)
        if (c.screenVisible || c.screenPressed) button(c.screenCenter, c.screenRadius, "PANTALLA", "", 17f * k, Palette.INK, Palette.IVORY, c.screenPressed, false)
    }

    /** Con MARCA mantenida: dos arcos hacia SALTO y ROBO y una goma que sigue al pulgar. */
    private fun guides(c: TouchControls) {
        val d = c.defense
        guide(c, c.actionCenter, c.actionRadius, 0.16f, Palette.CORAL, DefenseSwipeController.Gesture.BLOCK)
        guide(c, c.feintCenter, c.satelliteRadius, -0.16f, Palette.SUN_YELLOW, DefenseSwipeController.Gesture.STEAL)
        val k = c.size
        val glow = if (d.fired != DefenseSwipeController.Gesture.NONE) 1f else d.progress
        ui.line(d.origin.x, d.origin.y, d.finger.x, d.finger.y, 20f * k, 9f * k, Palette.IVORY, 0.25f + 0.45f * glow)
        ui.circle(d.finger.x, d.finger.y, (30f + 16f * glow) * k, Palette.IVORY, 0.12f + 0.16f * glow)
        ui.ring(d.finger.x, d.finger.y, (36f + 14f * glow) * k, 4f * k, Palette.IVORY, 0.35f + 0.55f * glow)
    }

    private fun guide(c: TouchControls, to: Vector2, radius: Float, bow: Float, color: Color, gesture: DefenseSwipeController.Gesture) {
        val d = c.defense
        val chosen = d.fired == gesture
        val lit = if (chosen) 1f else if (d.leaning == gesture && d.fired == DefenseSwipeController.Gesture.NONE) d.progress else 0f
        val from = c.anchorCenter
        val dx = to.x - from.x
        val dy = to.y - from.y
        val length = kotlin.math.sqrt(dx * dx + dy * dy)
        val start = c.anchorRadius * 0.62f / length
        val end = 1f - (radius + 12f * c.size) / length
        // Arco cuadrático de borde a borde, un punto más ancho cuanto más se acerca el pulgar.
        fun x(t: Float) = from.x + dx * t - dy * bow * 4f * t * (1f - t)
        fun y(t: Float) = from.y + dy * t + dx * bow * 4f * t * (1f - t)
        val width = (5f + 7f * lit) * c.size
        val alpha = 0.45f + 0.55f * lit
        for (i in 0 until GUIDE_STEPS) {
            val a = start + (end - start) * i / GUIDE_STEPS
            val b = start + (end - start) * (i + 1) / GUIDE_STEPS
            ui.line(x(a), y(a), x(b), y(b), width, width, if (lit > 0f) color else Palette.IVORY, alpha)
        }
        val back = end - 26f * c.size / length
        ui.line(x(back), y(back), x(end) + (x(end) - x(back)) * 0.35f, y(end) + (y(end) - y(back)) * 0.35f, (26f + 12f * lit) * c.size, 0f, if (lit > 0f) color else Palette.IVORY, alpha)
    }

    private fun passDetail(session: GameSession, me: Player, mine: Boolean): String {
        val target = (if (mine) session.passes.targetFor(me) else null) ?: return ""
        return if (target.distanceTo(me) < PassSystem.HAND_OFF_RANGE) "EN MANO" else "TENSO"
    }

    private fun guardDetail(session: GameSession) = if (session.handler.state == BallState.LOOSE) "REBOTE" else "MANTÉN"

    /** Pulsado: se hunde, se aclara y suelta un doble halo que no tapa el dedo. */
    private fun button(
        at: Vector2, radius: Float, label: String, detail: String, size: Float, base: Color, ink: Color, pressed: Boolean, disabled: Boolean
    ) {
        val r = if (pressed) radius * 0.92f else radius
        val alpha = if (disabled) 0.26f else if (pressed) 1f else if (base === Palette.INK) 0.50f else 0.80f
        if (pressed) {
            ui.ring(at.x, at.y, radius * 1.22f, radius * 0.12f, Palette.IVORY, 0.60f)
            ui.ring(at.x, at.y, radius * 1.40f, radius * 0.16f, base, 0.35f)
        }
        ui.circle(at.x, at.y, r, if (pressed) pressedInk.set(base).lerp(Color.WHITE, 0.28f) else base, alpha)
        ui.ring(at.x, at.y, r + 4f, 4f, Palette.IVORY, if (pressed) 1f else if (disabled) 0.30f else 0.70f)
        val shown = if (disabled) 0.5f else 1f
        val lift = if (detail.isEmpty()) 0f else radius * 0.12f
        ui.text(label, at.x, at.y + lift, size, ink, shown, Align.CENTER, maxWidth = radius * 1.68f)
        if (detail.isNotEmpty()) ui.text(detail, at.x, at.y - radius * 0.36f, size * 0.5f, ink, 0.9f * shown, Align.CENTER, maxWidth = radius * 1.4f)
    }

    private val pressedInk = Color()
    private val glow = Color()

    private fun pauseButton(c: TouchControls) {
        val x = c.pauseCenter.x
        val y = c.pauseCenter.y
        val k = c.size
        ui.circle(x, y, c.pauseRadius, Palette.INK, 0.50f)
        ui.ring(x, y, c.pauseRadius, 2.5f, Palette.IVORY, 0.45f)
        for (side in -1..1 step 2) ui.rect(x + (side * 7.5f - 3.5f) * k, y - 11f * k, 7f * k, 22f * k, Palette.IVORY, 0.95f)
    }

    private companion object {
        const val GUIDE_STEPS = 6

        /** Los avisos de regla duran más que los de jugada. */
        const val RULE_LIFE = 2f

        /** Raya de falta de equipo: ancho y separación. */
        const val PIP = 15f
        const val PIP_GAP = 4f

        /** Alto de la barra del marcador y margen superior, sobre 720. */
        const val BAR = 46f
        const val BAR_TOP = 18f
        val BAR_BLACK = Color(0.03f, 0.03f, 0.045f, 1f)
        val PLATE = Color(0.83f, 0.86f, 0.91f, 1f)
        val CLOCK_RED = Color(0.47f, 0.01f, 0.02f, 1f)
        val CLOCK_HOT = Color(0.90f, 0.06f, 0.08f, 1f)
        val CLOCK_INK = Color(1f, 0.30f, 0.25f, 1f)

        /** Latido del AJUSTE, en radianes por segundo. */
        const val ADJUST_BEAT = 17f
        val GUARD_BLUE = Color(0.16f, 0.42f, 0.78f, 1f)
    }
}
