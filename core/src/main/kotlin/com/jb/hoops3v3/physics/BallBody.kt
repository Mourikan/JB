package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import kotlin.math.PI
import kotlin.math.sqrt

/** Cuerpo rígido esférico: posición, velocidad, spin y orientación. */
class BallBody {
    val pos = Vector3(0f, Court.R_BALL, 5f)
    val prevPos = Vector3(pos)
    val vel = Vector3()
    val omega = Vector3()
    val orientation = Quaternion()

    private val a0 = Vector3()
    private val a1 = Vector3()
    private val predicted = Vector3()

    /** Velocity Verlet con gravedad, arrastre cuadrático y Magnus. */
    fun integrate(dt: Float) {
        acceleration(vel, a0)
        pos.mulAdd(vel, dt).mulAdd(a0, 0.5f * dt * dt)
        predicted.set(vel).mulAdd(a0, dt)
        acceleration(predicted, a1)
        vel.mulAdd(a0, 0.5f * dt).mulAdd(a1, 0.5f * dt)
        omega.scl(SPIN_DECAY)
    }

    fun integrateOrientation(dt: Float) {
        val h = 0.5f * dt
        val q = orientation
        val x = q.x
        val y = q.y
        val z = q.z
        val w = q.w
        q.x = x + h * (omega.x * w + omega.y * z - omega.z * y)
        q.y = y + h * (omega.y * w + omega.z * x - omega.x * z)
        q.z = z + h * (omega.z * w + omega.x * y - omega.y * x)
        q.w = w - h * (omega.x * x + omega.y * y + omega.z * z)
        q.nor()
    }

    private fun acceleration(v: Vector3, out: Vector3) {
        val speed = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        val drag = -DRAG_K * speed / Court.M_BALL
        val magnus = MAGNUS_K / Court.M_BALL
        out.set(
            drag * v.x + magnus * (omega.y * v.z - omega.z * v.y),
            drag * v.y + magnus * (omega.z * v.x - omega.x * v.z) - Court.GRAVITY,
            drag * v.z + magnus * (omega.x * v.y - omega.y * v.x)
        )
    }

    companion object {
        const val SPIN_DECAY = 0.9995f
        const val MAGNUS_K = 0.00045f
        const val DRAG_K = 0.5f * 1.225f * 0.54f * PI.toFloat() * Court.R_BALL * Court.R_BALL
    }
}
