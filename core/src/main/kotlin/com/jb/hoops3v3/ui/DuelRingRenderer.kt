package com.jb.hoops3v3.ui

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.ClutchKind
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.input.TouchControls
import com.jb.hoops3v3.render.Palette

/**
 * Anillo de los duelos: un aro grueso se cierra sobre un círculo brillante; el instante bueno es cuando coinciden. Corre en
 * tiempo real, ajeno a la cámara lenta. El del cebo es igual que el del robo salvo un parpadeo en su último suspiro.
 */
class DuelRingRenderer(private val ui: UiCanvas) {
    private val at = Vector3()
    private val ink = Color()

    fun render(session: GameSession, controls: TouchControls, camera: Camera) {
        controls.ringRadius = 0f
        val clutch = session.clutch
        val kind = clutch.kind ?: return
        if (kind == ClutchKind.PRESSURE) return
        at.set(clutch.point).prj(camera.combined)
        if (at.z > 1f) return
        val k = controls.size
        val radius = (if (kind.trap) 44f else 58f) * k
        val reach = radius * SPREAD
        val x = MathUtils.clamp((at.x * 0.5f + 0.5f) * ui.width, reach, ui.width - reach)
        val y = MathUtils.clamp((at.y * 0.5f + 0.5f) * UiCanvas.HEIGHT, reach, UiCanvas.HEIGHT - 96f - reach)
        controls.ringCenter.set(x, y)
        controls.ringRadius = radius

        val time = clutch.shown
        val left = (kind.perfect - time) / kind.perfect
        // Pasado el punto perfecto el aro sigue cerrándose por dentro: se ve que ya es tarde.
        val outer = radius * MathUtils.clamp(1f + (SPREAD - 1f) * left, 0.45f, SPREAD)
        val near = 1f - MathUtils.clamp(kotlin.math.abs(left) / 0.22f, 0f, 1f)
        val entry = MathUtils.clamp(time / 0.06f, 0f, 1f)
        ink.set(if (kind.trap) Palette.SUN_YELLOW else GREEN).lerp(Palette.SUN_YELLOW, near)
        var glow = 1f
        if (kind == ClutchKind.STEAL_WINDOW_BAIT && kind.life - time < TELL) glow = if ((time * TELL_RATE).toInt() % 2 == 0) 0.45f else 1f

        ui.circle(x, y, radius, Palette.INK, 0.34f * entry)
        ui.circle(x, y, radius * 0.92f, ink, (0.20f + 0.35f * near) * entry * glow)
        ui.ring(x, y, radius + 3f * k, 10f * k, Palette.INK, 0.65f * entry)
        ui.ring(x, y, radius, 6f * k, ink, entry * glow)
        ui.ring(x, y, outer + 3f * k, 13f * k, Palette.INK, 0.55f * entry)
        ui.ring(x, y, outer, 8f * k, if (left < -0.06f) Palette.BAD else Palette.IVORY, entry * glow)

        val size = (if (kind.trap) 26f else 32f) * k
        val w = ui.measure(kind.label, size) + 30f * k
        val ty = if (y + reach + 26f * k < UiCanvas.HEIGHT - 96f) y + reach * 0.82f + 20f * k else y - reach * 0.82f - 20f * k
        val tx = MathUtils.clamp(x, w * 0.5f + 6f, ui.width - w * 0.5f - 6f)
        ui.panel(tx - w * 0.5f, ty - size * 0.75f, w, size * 1.5f, size * 0.75f, Palette.INK, 0.80f * entry)
        ui.text(kind.label, tx, ty, size, ink, entry, Align.CENTER)
    }

    private companion object {
        /** Tamaño con el que nace el aro exterior respecto al círculo. */
        const val SPREAD = 2.5f

        /** Segundos finales en los que el cebo se delata. */
        const val TELL = 0.13f
        const val TELL_RATE = 32f
        val GREEN = Color(0.20f, 1f, 0.42f, 1f)
    }
}
