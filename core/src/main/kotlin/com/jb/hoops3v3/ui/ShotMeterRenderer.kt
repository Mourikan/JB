package com.jb.hoops3v3.ui

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.ShotSolver
import com.jb.hoops3v3.render.Palette
import kotlin.math.max
import kotlin.math.min

/**
 * Barra de tiro: arco vertical a la derecha del tirador que se llena de abajo arriba. El tope es el tiro perfecto: franja
 * verde neón con muescas blancas; mantener de más la pone en rojo intermitente.
 */
class ShotMeterRenderer(private val ui: UiCanvas) {
    private val feet = Vector3()
    private val head = Vector3()
    private val ink = Color()

    /** [at]: pies del tirador tal como se dibuja en este cuadro. */
    fun render(session: GameSession, camera: Camera, at: Vector3) {
        val meter = session.meter
        meter.player ?: return
        project(camera, at, 0.1f, feet)
        project(camera, at, 1.95f, head)
        val tall = MathUtils.clamp((head.y - feet.y) * 1.12f, MIN_HEIGHT, MAX_HEIGHT)
        val radius = tall * CURVE
        val half = tall * 0.5f / radius
        val thickness = MathUtils.clamp(tall * 0.12f, 24f, 32f)
        val x = min(feet.x + max(tall * 0.36f, 62f), ui.width - 60f)
        val cx = x - radius + thickness
        val cy = MathUtils.clamp((feet.y + head.y) * 0.5f, tall * 0.5f + 20f, UiCanvas.HEIGHT - 110f - tall * 0.5f)
        val fade = if (meter.released) MathUtils.clamp((RELEASED_TIME - meter.age) / 0.18f, 0f, 1f) else 1f
        if (fade <= 0f) return

        fun angle(fill: Float) = MathUtils.lerp(-half, half, fill)
        fun slice(from: Float, to: Float, grow: Float, color: Color, alpha: Float) =
            ui.band(cx, cy, radius + grow, thickness + 2f * grow, color, alpha * fade, angle(from), angle(to), max(2, ((to - from) * STEPS).toInt()))

        val edge = BORDER / tall
        val perfect = meter.perfect
        val burnt = meter.fill > ShotSolver.GREEN_TO
        if (perfect) {
            // Destello que se abre al clavar la suelta.
            val flash = 1f - meter.age / RELEASED_TIME
            slice(-0.03f, 1.03f, 10f + 26f * (1f - flash), NEON, 0.55f * flash)
        }
        slice(-edge, 1f + edge, BORDER, Color.BLACK, 1f)
        slice(0f, 1f, 0f, TRACK, 1f)
        slice(ShotSolver.GREEN_FROM, ShotSolver.GREEN_TO, 0f, NEON, 0.55f)
        val fill = min(meter.fill, 1f)
        if (fill > 0.004f) when {
            perfect -> slice(0f, fill, 0f, NEON, 1f)
            burnt -> slice(0f, fill, 0f, if (meter.released || (meter.fill * BLINK).toInt() % 2 == 0) RED else HOT, 1f)
            else -> {
                slice(0f, min(fill, CLOSE), 0f, ink.set(ORANGE).lerp(Palette.SUN_YELLOW, min(fill / CLOSE, 1f)), 1f)
                if (fill > CLOSE) slice(CLOSE, min(fill, ShotSolver.GREEN_FROM), 0f, LIME, 1f)
                if (fill > ShotSolver.GREEN_FROM) slice(ShotSolver.GREEN_FROM, fill, 0f, NEON, 1f)
            }
        }
        // La zona perfecta sobresale de la barra: se ve sin mirarla.
        val notch = 1.6f / tall
        for (mark in MARKS) slice(mark - notch, mark + notch, 7f, Color.WHITE, 1f)
        // Aguja en el punto exacto del llenado.
        slice(fill - notch * 1.6f, fill + notch * 1.6f, 4f, Color.WHITE, 0.95f)
    }

    private fun project(camera: Camera, at: Vector3, up: Float, out: Vector3) {
        out.set(at).add(0f, up, 0f).prj(camera.combined)
        out.set((out.x * 0.5f + 0.5f) * ui.width, (out.y * 0.5f + 0.5f) * UiCanvas.HEIGHT, out.z)
    }

    private companion object {
        const val MIN_HEIGHT = 210f
        const val MAX_HEIGHT = 300f
        const val CURVE = 1.15f
        const val BORDER = 5f
        const val STEPS = 24
        const val CLOSE = 0.75f
        const val BLINK = 60f
        const val RELEASED_TIME = 0.55f
        val MARKS = floatArrayOf(ShotSolver.GREEN_FROM, ShotSolver.GREEN_TO)
        val TRACK = Color(0.10f, 0.09f, 0.16f, 1f)
        val ORANGE = Color(1f, 0.42f, 0.12f, 1f)
        val LIME = Color(0.80f, 0.95f, 0.18f, 1f)
        val NEON = Color(0.16f, 1f, 0.36f, 1f)
        val RED = Color(1f, 0.10f, 0.14f, 1f)
        val HOT = Color(0.52f, 0.02f, 0.07f, 1f)
    }
}
