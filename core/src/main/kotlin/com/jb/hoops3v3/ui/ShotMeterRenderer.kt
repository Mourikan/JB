package com.jb.hoops3v3.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.Contest
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.render.Palette
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Barra de tiro: arco vertical a la derecha del tirador que se llena de abajo arriba. El tope es el tiro perfecto: franja
 * verde neón con muescas blancas, más ancha cuanto más solo está el tirador, y su etiqueta encima; mantener de más la pone en rojo intermitente.
 */
class ShotMeterRenderer(private val ui: UiCanvas) {
    private val feet = Vector3()
    private val head = Vector3()
    private val ink = Color()

    /** Bordes dibujados de la franja: se deslizan al cambiar el punteo, no saltan. */
    private var from = Contest.OPEN.greenFrom
    private var to = Contest.OPEN.greenTo

    /** [at]: pies del tirador tal como se dibuja en este cuadro. */
    fun render(session: GameSession, camera: Camera, at: Vector3) {
        val meter = session.meter
        meter.player ?: return
        project(camera, at, 0.1f, feet)
        project(camera, at, 1.95f, head)
        val tall = MathUtils.clamp((head.y - feet.y) * 1.12f, MIN_HEIGHT, MAX_HEIGHT)
        val radius = tall * CURVE
        val half = tall * 0.5f / radius
        val thickness = MathUtils.clamp(tall * 0.095f, 20f, 26f)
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
        val grade = meter.grade
        val follow = if (meter.released || meter.fill < 0.02f) 1f else 1f - exp(-GLIDE * Gdx.graphics.deltaTime)
        from += (meter.greenFrom - from) * follow
        to += (meter.greenTo - to) * follow
        val burnt = meter.fill > meter.greenTo
        if (perfect) {
            // Destello que se abre al clavar la suelta.
            val flash = 1f - meter.age / RELEASED_TIME
            slice(-0.03f, 1.03f, 10f + 26f * (1f - flash), NEON, 0.55f * flash)
        }
        // Mismo acabado que el anillo del suelo: filo blanco fino sobre fondo negro.
        slice(-edge * 2f, 1f + edge * 2f, BORDER * 2f, TRACK, 0.55f)
        slice(-edge, 1f + edge, BORDER, Palette.LINE, 0.95f)
        slice(0f, 1f, 0f, TRACK, 1f)
        slice(from, to, 0f, NEON, 0.55f)
        val fill = min(meter.fill, 1f)
        if (fill > 0.004f) when {
            perfect -> slice(0f, fill, 0f, NEON, 1f)
            burnt -> slice(0f, fill, 0f, if (meter.released || (meter.fill * BLINK).toInt() % 2 == 0) RED else HOT, 1f)
            else -> {
                slice(0f, min(fill, CLOSE), 0f, ink.set(ORANGE).lerp(Palette.SUN_YELLOW, min(fill / CLOSE, 1f)), 1f)
                if (fill > CLOSE) slice(CLOSE, min(fill, from), 0f, LIME, 1f)
                if (fill > from) slice(from, fill, 0f, NEON, 1f)
            }
        }
        // La zona perfecta sobresale de la barra: se ve sin mirarla.
        val notch = 1.6f / tall
        slice(from - notch, from + notch, 7f, Color.WHITE, 1f)
        slice(to - notch, to + notch, 7f, Color.WHITE, 1f)
        // Aguja en el punto exacto del llenado.
        slice(fill - notch * 1.6f, fill + notch * 1.6f, 4f, Color.WHITE, 0.95f)
        label(grade, x, cy + tall * 0.5f + 26f, fade)
    }

    /** Cómo sale el tiro de un rival o un compañero de la IA, sobre su cabeza. */
    fun tag(session: GameSession, camera: Camera, at: Vector3) {
        val age = session.contest.age
        val fade = MathUtils.clamp((TAG_TIME - age) / 0.2f, 0f, 1f)
        if (fade <= 0f) return
        project(camera, at, 2.35f, head)
        if (head.z > 1f) return
        label(session.contest.grade, MathUtils.clamp(head.x, 90f, ui.width - 90f), min(head.y, UiCanvas.HEIGHT - 110f), fade)
    }

    private fun label(grade: Contest, x: Float, y: Float, fade: Float) {
        val color = when (grade) {
            Contest.OPEN -> NEON
            Contest.CONTESTED -> Palette.SUN_YELLOW
            Contest.SMOTHERED -> HEAVY
        }
        val w = ui.measure(grade.label, LABEL) + 26f
        val cx = MathUtils.clamp(x, w * 0.5f + 8f, ui.width - w * 0.5f - 8f)
        ui.panel(cx - w * 0.5f, y - 15f, w, 30f, 15f, Palette.INK, 0.78f * fade)
        ui.text(grade.label, cx, y, LABEL, color, fade, Align.CENTER)
    }

    private fun project(camera: Camera, at: Vector3, up: Float, out: Vector3) {
        out.set(at).add(0f, up, 0f).prj(camera.combined)
        out.set((out.x * 0.5f + 0.5f) * ui.width, (out.y * 0.5f + 0.5f) * UiCanvas.HEIGHT, out.z)
    }

    private companion object {
        const val MIN_HEIGHT = 180f
        const val MAX_HEIGHT = 260f
        const val CURVE = 1.15f
        const val BORDER = 3f
        const val STEPS = 24
        const val CLOSE = 0.75f
        const val BLINK = 60f
        const val RELEASED_TIME = 0.80f
        const val TAG_TIME = 0.95f
        const val LABEL = 21f

        /** Rapidez con que la franja se desliza a su nuevo ancho, por segundo. */
        const val GLIDE = 15f
        val TRACK = Color(0.04f, 0.045f, 0.06f, 1f)
        val ORANGE = Color(1f, 0.42f, 0.12f, 1f)
        val LIME = Color(0.80f, 0.95f, 0.18f, 1f)
        val NEON = Color(0.16f, 1f, 0.36f, 1f)
        val HEAVY = Color(1f, 0.36f, 0.16f, 1f)
        val RED = Color(1f, 0.10f, 0.14f, 1f)
        val HOT = Color(0.52f, 0.02f, 0.07f, 1f)
    }
}
