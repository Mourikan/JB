package com.jb.hoops3v3.entities

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3

/** Muelle amortiguado: [omega] en rad/s, [damping] 1 = crítico. Estable con cualquier paso de frame. */
class SpringVector(private val omega: Float, private val damping: Float) {
    val value = Vector3()
    private val velocity = Vector3()

    fun snap(target: Vector3) {
        value.set(target)
        velocity.setZero()
    }

    fun step(dt: Float, target: Vector3) {
        if (dt <= 0f) return
        val steps = MathUtils.ceil(dt / MAX_STEP).coerceAtLeast(1)
        val h = dt / steps
        val k = omega * omega * h
        val c = 1f / (1f + 2f * damping * omega * h)
        repeat(steps) {
            velocity.x = (velocity.x + (target.x - value.x) * k) * c
            velocity.y = (velocity.y + (target.y - value.y) * k) * c
            velocity.z = (velocity.z + (target.z - value.z) * k) * c
            value.mulAdd(velocity, h)
        }
    }

    private companion object {
        const val MAX_STEP = 1f / 120f
    }
}
