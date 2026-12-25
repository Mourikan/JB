package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import kotlin.math.max
import kotlin.math.min

/**
 * Masa, muelle y amortiguador sobre los canales de una postura: y + k1·y' + k2·y'' = x + k3·x'. El cuerpo no llega al
 * objetivo a la vez que se lo piden: arranca con inercia, se pasa un poco y se asienta.
 *
 * [frequency]: rapidez en hercios. [damping]: 1 no rebasa nunca. [response]: 0 arranca despacio, 1 sale de inmediato.
 * Estable con cualquier paso de cuadro y sin objetos nuevos.
 */
class SecondOrderDynamics(private val size: Int, frequency: Float, damping: Float, response: Float) {
    private val k1 = damping / (MathUtils.PI * frequency)
    private val k2 = 1f / (MathUtils.PI2 * frequency * MathUtils.PI2 * frequency)
    private val k3 = response * damping / (MathUtils.PI2 * frequency)

    private val before = FloatArray(size)
    private val value = FloatArray(size)
    private val speed = FloatArray(size)
    private var fresh = true

    /** Olvida la inercia: el siguiente paso sale del objetivo tal cual. */
    fun reset() {
        fresh = true
    }

    /**
     * Avanza [dt] y escribe en [v], desde [at], el objetivo pasado por el muelle con peso [mix]. Con [turn] el canal de
     * ese índice es un giro completo y nunca da la vuelta larga.
     */
    fun step(dt: Float, v: FloatArray, at: Int, mix: Float, turn: Int = -1) {
        if (fresh) {
            fresh = false
            for (i in 0 until size) {
                before[i] = v[at + i]
                value[i] = v[at + i]
                speed[i] = 0f
            }
            return
        }
        if (dt < 1e-5f) return
        // Un cuadro largo se parte: el muelle nunca salta de un lado a otro.
        val steps = MathUtils.clamp(MathUtils.ceil(dt / MAX_STEP), 1, MOST_STEPS)
        val h = min(dt / steps, MAX_STEP)
        val stable = max(k2, max(h * h * 0.5f + h * k1 * 0.5f, h * k1))
        for (i in 0 until size) {
            val x = v[at + i]
            if (i == turn) {
                val jump = x - before[i]
                val lap = if (jump > 180f) 360f else if (jump < -180f) -360f else 0f
                before[i] += lap
                value[i] += lap
            }
            val from = before[i]
            val rate = (x - from) / (h * steps)
            for (n in 1..steps) {
                speed[i] += h * (MathUtils.lerp(from, x, n.toFloat() / steps) + k3 * rate - value[i] - k1 * speed[i]) / stable
                value[i] += h * speed[i]
            }
            before[i] = x
            if (!value[i].isFinite() || !speed[i].isFinite()) {
                value[i] = x
                speed[i] = 0f
            }
            v[at + i] = MathUtils.lerp(x, value[i], mix)
        }
    }

    private companion object {
        const val MAX_STEP = 1f / 120f
        const val MOST_STEPS = 12
    }
}
