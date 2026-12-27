package com.jb.hoops3v3.render

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.ClutchKind
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase

/**
 * Ritmo y encuadre de los duelos. Convierte el tiempo real en tiempo de juego con rampas suaves y dice a la cámara cuánto
 * acercarse y a qué. No decide nada: sigue la ventana abierta en la partida y, pase lo que pase, vuelve a la normalidad.
 */
class ClutchTimeDirector {
    var timeScale = 1f
        private set

    /** Acercamiento de la cámara, 0..1, ya suavizado. */
    var closeUp = 0f
        private set

    /** Punto medio entre los dos que se la juegan y el balón. */
    val focus = Vector3()

    /** Segundos reales que lleva la secuencia lenta en curso. */
    var clutchTimer = 0f
        private set

    /** Secuencias lentas y veces que ha tenido que saltar el seguro. */
    var sequences = 0
        private set
    var rescues = 0
        private set

    private var slowness = 0f
    private var floor = 1f
    private var zoom = 0f
    private var zoomGoal = 0f
    private var session: GameSession? = null
    private val wanted = Vector3()

    /** Pausa, cambio de pantalla o de partido: todo a su sitio en el acto. */
    fun reset() {
        session?.let {
            it.dropClutch()
            it.timeScale = 1f
        }
        timeScale = 1f
        slowness = 0f
        closeUp = 0f
        zoom = 0f
        zoomGoal = 0f
        clutchTimer = 0f
    }

    /** Avanza [realDt] segundos de reloj y devuelve los de juego que caben en [held], el cuadro ya descontada la imagen congelada. */
    fun advance(realDt: Float, held: Float, now: GameSession): Float {
        if (now !== session) {
            reset()
            session = now
        }
        val clutch = now.clutch
        val kind = clutch.kind.takeIf { now.match.phase == Phase.LIVE_PLAY }
        val slow = kind != null && kind.slow
        if (slow) floor = kind!!.scale
        if (slow && slowness == 0f) sequences++
        slowness = if (slow) minOf(1f, slowness + realDt / RAMP_IN) else maxOf(0f, slowness - realDt / RAMP_OUT)
        clutchTimer = if (slowness > 0f) clutchTimer + realDt else 0f
        if (clutchTimer > LIMIT) {
            rescues++
            now.dropClutch()
            slowness = 0f
            clutchTimer = 0f
        }
        timeScale = if (slowness == 0f) 1f else 1f + (floor - 1f) * smooth(slowness)
        now.timeScale = timeScale

        zoomGoal = kind?.closeUp ?: 0f
        zoom = if (zoom < zoomGoal) minOf(zoomGoal, zoom + realDt / ZOOM_IN) else maxOf(zoomGoal, zoom - realDt / ZOOM_OUT)
        closeUp = smooth(zoom)
        if (kind != null && kind.closeUp > 0f) follow(realDt, now, kind)
        return held * timeScale
    }

    private fun follow(dt: Float, now: GameSession, kind: ClutchKind) {
        val a = now.clutch.attacker ?: return
        val b = now.clutch.defender ?: return
        wanted.set(a.pos).add(b.pos).scl(0.5f).add(0f, CHEST, 0f)
        val ball = if (kind == ClutchKind.REBOUND) now.clutch.point else now.world.ball.pos
        wanted.lerp(ball, BALL_SHARE)
        if (closeUp < 0.02f) focus.set(wanted) else focus.lerp(wanted, minOf(1f, 9f * dt))
    }

    private fun smooth(k: Float) = k * k * (3f - 2f * k)

    companion object {
        private const val RAMP_IN = 0.12f
        private const val RAMP_OUT = 0.10f
        private const val ZOOM_IN = 0.18f
        private const val ZOOM_OUT = 0.35f

        /** Seguro: más de esto en lenta es un atasco. */
        const val LIMIT = 0.75f
        private const val CHEST = 1.25f
        private const val BALL_SHARE = 0.30f
    }
}
