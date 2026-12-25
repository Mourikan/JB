package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Mezcla por inercia: al cambiar de toma, la nueva manda desde el primer cuadro y solo se conserva la diferencia con la
 * postura que se veía y la velocidad que traía, que se apaga con un polinomio de quinto grado sin tirones ni rebotes.
 */
class Inertializer(turns: Int, scalars: Int) {
    private val size = turns + scalars
    private val turnCount = turns
    private val axis = Array(turns) { Vector3() }
    private val start = FloatArray(size)
    private val c1 = FloatArray(size)
    private val c2 = FloatArray(size)
    private val c3 = FloatArray(size)
    private val c4 = FloatArray(size)
    private val c5 = FloatArray(size)
    private val life = FloatArray(size)
    private var clock = 9f
    private val q = Quaternion()

    val active: Boolean get() = clock < LONGEST

    fun reset() {
        clock = 9f
        life.fill(0f)
    }

    fun begin() {
        clock = 0f
    }

    fun step(dt: Float) {
        clock += dt
    }

    /** Giro [i]: se veía [shown] y un cuadro antes [before]; la toma nueva da [now] y habría dado [previous]. */
    fun turn(i: Int, shown: Quaternion, before: Quaternion, now: Quaternion, previous: Quaternion, dt: Float, time: Float) {
        offset(shown, now)
        val s = sqrt(q.x * q.x + q.y * q.y + q.z * q.z)
        if (s < 1e-5f) {
            life[i] = 0f
            return
        }
        axis[i].set(q.x, q.y, q.z).scl(1f / s)
        val x0 = 2f * atan2(s, q.w)
        offset(before, previous)
        var last = 2f * atan2(axis[i].dot(q.x, q.y, q.z), q.w)
        if (last > MathUtils.PI) last -= MathUtils.PI2 else if (last < -MathUtils.PI) last += MathUtils.PI2
        fit(i, x0, (x0 - last) / dt, time)
    }

    private fun offset(a: Quaternion, b: Quaternion) {
        q.set(b).conjugate().mulLeft(a)
        if (q.w < 0f) q.set(-q.x, -q.y, -q.z, -q.w)
    }

    /** Lo mismo con un número suelto, canal [k]. */
    fun scalar(k: Int, shown: Float, before: Float, now: Float, previous: Float, dt: Float, time: Float) {
        val x0 = shown - now
        fit(turnCount + k, x0, (x0 - (before - previous)) / dt, time)
    }

    private fun fit(i: Int, from: Float, rate: Float, time: Float) {
        val sign = if (from < 0f) -1f else 1f
        val x0 = abs(from)
        // Solo cuenta la velocidad que ya cierra la diferencia; alejarse más sería un latigazo.
        val v0 = min(rate * sign, 0f)
        var t = time
        if (v0 < -1e-4f) t = min(t, -5f * x0 / v0)
        if (x0 < 1e-6f || t < 1e-3f) {
            life[i] = 0f
            return
        }
        val a0 = MathUtils.clamp((-8f * v0 * t - 20f * x0) / (t * t), 0f, 1e6f)
        val t2 = t * t
        start[i] = sign * x0
        c1[i] = sign * v0
        c2[i] = sign * a0 * 0.5f
        c3[i] = -sign * (3f * a0 * t2 + 12f * v0 * t + 20f * x0) / (2f * t2 * t)
        c4[i] = sign * (3f * a0 * t2 + 16f * v0 * t + 30f * x0) / (2f * t2 * t2)
        c5[i] = -sign * (a0 * t2 + 6f * v0 * t + 12f * x0) / (2f * t2 * t2 * t)
        life[i] = t
    }

    private fun value(i: Int): Float {
        val t = clock
        if (t >= life[i]) return 0f
        return start[i] + t * (c1[i] + t * (c2[i] + t * (c3[i] + t * (c4[i] + t * c5[i]))))
    }

    /** Suma a [pose] lo que queda de la diferencia. */
    fun apply(i: Int, pose: Quaternion) {
        val angle = value(i)
        if (angle != 0f) pose.mulLeft(q.setFromAxisRad(axis[i], angle)).nor()
    }

    fun rest(k: Int): Float = value(turnCount + k)

    companion object {
        const val SHORTEST = 0.14f
        const val LONGEST = 0.20f
    }
}
