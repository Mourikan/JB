package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils

/**
 * Canales de una postura en el marco del jugador (derecha, arriba, frente; pies en el origen). Los ángulos van en
 * grados: inclinación al frente, giro a la izquierda, inclinación a la derecha. Manos y pies son objetivos de IK.
 */
class Pose {
    val v = FloatArray(SIZE)

    fun set(other: Pose) = other.v.copyInto(v)

    fun pelvis(right: Float, up: Float, front: Float) {
        v[PELVIS_POS] = right
        v[PELVIS_POS + 1] = up
        v[PELVIS_POS + 2] = front
    }

    fun turn(at: Int, pitch: Float, yaw: Float = 0f, roll: Float = 0f) {
        v[at] = pitch
        v[at + 1] = yaw
        v[at + 2] = roll
    }

    fun bend(at: Int, pitch: Float, yaw: Float = 0f, roll: Float = 0f) {
        v[at] += pitch
        v[at + 1] += yaw
        v[at + 2] += roll
    }

    fun shrug(side: Int, lift: Float, reach: Float) {
        v[SHRUG + side * 2] = lift
        v[SHRUG + side * 2 + 1] = reach
    }

    fun wrist(side: Int, right: Float, up: Float, front: Float) = put(ARMS + side * ARM, right, up, front)
    fun fingers(side: Int, right: Float, up: Float, front: Float) = put(ARMS + side * ARM + 3, right, up, front)
    fun elbow(side: Int, right: Float, up: Float, front: Float) = put(ARMS + side * ARM + 6, right, up, front)

    /** Giro de la palma sobre el eje de la mano, en grados: 0 mira abajo o al frente; positivo, hacia dentro. */
    fun palm(side: Int, inward: Float) {
        v[ARMS + side * ARM + 9] = if (side == 0) -inward else inward
    }

    fun foot(side: Int, right: Float, up: Float, front: Float, pitch: Float, kneeOut: Float) {
        val k = LEGS + side * LEG
        put(k, right, up, front)
        v[k + 3] = pitch
        v[k + 4] = kneeOut
    }

    private fun put(k: Int, a: Float, b: Float, c: Float) {
        v[k] = a
        v[k + 1] = b
        v[k + 2] = c
    }

    companion object {
        const val PELVIS_POS = 0
        const val PELVIS = 3
        const val SPINE = 6
        const val CHEST = 9
        const val NECK = 12
        const val HEAD = 15
        const val SHRUG = 18
        const val ARMS = 22
        const val ARM = 10
        const val LEGS = ARMS + 2 * ARM
        const val LEG = 5
        const val SIZE = LEGS + 2 * LEG

        /** Interpolación cúbica de Hermite por claves (t, valor), con tangentes suaves y extremos en reposo. */
        fun curve(t: Float, vararg keys: Float): Float {
            val n = keys.size / 2
            if (t <= keys[0]) return keys[1]
            if (t >= keys[2 * n - 2]) return keys[2 * n - 1]
            var i = 0
            while (t > keys[2 * i + 2]) i++
            val t0 = keys[2 * i]
            val t1 = keys[2 * i + 2]
            val span = t1 - t0
            val u = (t - t0) / span
            return hermite(keys[2 * i + 1], tangent(keys, i, n) * span, keys[2 * i + 3], tangent(keys, i + 1, n) * span, u)
        }

        private fun tangent(keys: FloatArray, i: Int, n: Int): Float {
            if (i == 0 || i == n - 1) return 0f
            val before = (keys[2 * i + 1] - keys[2 * i - 1]) / (keys[2 * i] - keys[2 * i - 2])
            val after = (keys[2 * i + 3] - keys[2 * i + 1]) / (keys[2 * i + 2] - keys[2 * i])
            // En un pico la tangente es nula: nunca se pasa de la clave.
            return if (before * after <= 0f) 0f else 2f * before * after / (before + after)
        }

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
