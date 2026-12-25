package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils

/** Forma de cada tramo entre claves. */
enum class Ease {
    /** Retrocede un poco antes de salir: el cuerpo se carga. */
    EASE_IN_ANTICIPATION,

    /** Llega de golpe y se asienta: zarpazos, manotazos y latigazos. */
    EASE_OUT_SNAP,

    /** Se pasa de la clave y vuelve. */
    OVERSHOOT,

    /** Cúbica de Hermite monótona: nunca rebasa las claves y los extremos quedan en reposo. */
    CUBIC_HERMITE;

    fun shape(u: Float): Float = when (this) {
        EASE_IN_ANTICIPATION -> u * u * ((BACK + 1f) * u - BACK)
        EASE_OUT_SNAP -> (1f - u).let { 1f - it * it * it * it }
        OVERSHOOT -> (u - 1f).let { 1f + it * it * ((BACK + 1f) * it + BACK) }
        CUBIC_HERMITE -> u * u * (3f - 2f * u)
    }

    private companion object {
        const val BACK = 1.4f
    }
}

/** Curva por claves (tiempo, valor) precalculada: evaluarla no crea ningún objeto. */
class KeyframeCurve(private val ease: Ease, vararg keys: Float) {
    constructor(vararg keys: Float) : this(Ease.CUBIC_HERMITE, *keys)

    private val count = keys.size / 2
    private val times = FloatArray(count) { keys[2 * it] }
    private val values = FloatArray(count) { keys[2 * it + 1] }
    private val tangents = FloatArray(count)

    init {
        require(keys.size >= 4 && keys.size % 2 == 0) { "Una curva necesita al menos dos claves" }
        for (i in 1 until count) require(times[i] > times[i - 1]) { "Claves desordenadas" }
        for (i in 1 until count - 1) {
            val before = (values[i] - values[i - 1]) / (times[i] - times[i - 1])
            val after = (values[i + 1] - values[i]) / (times[i + 1] - times[i])
            // En un pico la tangente es nula: nunca se pasa de la clave.
            tangents[i] = if (before * after <= 0f) 0f else 2f * before * after / (before + after)
        }
    }

    fun at(t: Float): Float {
        if (t <= times[0]) return values[0]
        if (t >= times[count - 1]) return values[count - 1]
        var i = 0
        while (t > times[i + 1]) i++
        val span = times[i + 1] - times[i]
        val u = (t - times[i]) / span
        if (ease != Ease.CUBIC_HERMITE) return MathUtils.lerp(values[i], values[i + 1], ease.shape(u))
        return hermite(values[i], tangents[i] * span, values[i + 1], tangents[i + 1] * span, u)
    }

    companion object {
        fun hermite(p0: Float, m0: Float, p1: Float, m1: Float, u: Float): Float {
            val u2 = u * u
            val u3 = u2 * u
            return (2f * u3 - 3f * u2 + 1f) * p0 + (u3 - 2f * u2 + u) * m0 + (3f * u2 - 2f * u3) * p1 + (u3 - u2) * m1
        }

        fun smooth(from: Float, to: Float, t: Float): Float {
            val u = MathUtils.clamp((t - from) / (to - from), 0f, 1f)
            return u * u * (3f - 2f * u)
        }
    }
}
