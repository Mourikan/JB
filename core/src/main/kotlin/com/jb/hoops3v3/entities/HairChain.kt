package com.jb.hoops3v3.entities

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import kotlin.math.sqrt

/** Mechón colgante de [SEGMENTS] eslabones resuelto con Verlet: coleta y trenzas con inercia propia. */
class HairChain(private val length: Float, anchor: Vector3, exit: Vector3) {
    val bones = Array(SEGMENTS) { Matrix4() }
    private val localAnchor = Vector3(anchor)
    private val localExit = Vector3(exit).nor()
    private val points = Array(SEGMENTS + 1) { Vector3() }
    private val previous = Array(SEGMENTS + 1) { Vector3() }
    private val center = Vector3()
    private val outward = Vector3()
    private val x = Vector3()
    private val y = Vector3()
    private val z = Vector3()
    private var started = false

    fun update(dt: Float, head: Matrix4) {
        points[0].set(localAnchor).mul(head)
        outward.set(localExit).rot(head)
        center.set(0f, 0.13f, 0f).mul(head)
        if (!started || points[1].dst2(points[0]) > 1f) {
            started = true
            for (i in 1..SEGMENTS) points[i].set(points[i - 1]).mulAdd(outward, length)
            for (i in 0..SEGMENTS) previous[i].set(points[i])
        }
        val steps = MathUtils.clamp(MathUtils.ceil(dt * RATE), 1, 6)
        val h = min(dt / steps)
        repeat(steps) { substep(h) }
        for (i in 0 until SEGMENTS) place(bones[i], points[i], points[i + 1], head)
    }

    private fun min(h: Float) = h.coerceIn(1e-4f, 1f / 60f)

    private fun substep(h: Float) {
        for (i in 1..SEGMENTS) {
            val p = points[i]
            val q = previous[i]
            x.set(p).sub(q).scl(DAMPING)
            q.set(p)
            p.add(x)
            p.y -= 9.81f * h * h
            // La raíz sale firme del coletero; la punta cae libre.
            if (i == 1) p.mulAdd(outward, STIFFNESS * h * h)
        }
        repeat(3) {
            for (i in 1..SEGMENTS) {
                val a = points[i - 1]
                val b = points[i]
                x.set(b).sub(a)
                val d = sqrt(x.len2()).coerceAtLeast(1e-4f)
                b.set(a).mulAdd(x, length / d)
                // Nunca atraviesa la cabeza ni el cuello.
                x.set(b).sub(center)
                val r = x.len()
                if (r < HEAD_RADIUS) b.set(center).mulAdd(x, HEAD_RADIUS / r.coerceAtLeast(1e-3f))
            }
        }
    }

    private fun place(bone: Matrix4, from: Vector3, to: Vector3, head: Matrix4) {
        y.set(to).sub(from).nor()
        x.set(head.`val`[0], head.`val`[1], head.`val`[2])
        z.set(x).crs(y)
        if (z.len2() < 1e-5f) z.set(0f, 0f, 1f)
        z.nor()
        x.set(y).crs(z).nor()
        val m = bone.`val`
        m[0] = x.x; m[1] = x.y; m[2] = x.z; m[3] = 0f
        m[4] = y.x; m[5] = y.y; m[6] = y.z; m[7] = 0f
        m[8] = z.x; m[9] = z.y; m[10] = z.z; m[11] = 0f
        m[12] = from.x; m[13] = from.y; m[14] = from.z; m[15] = 1f
    }

    companion object {
        const val SEGMENTS = 3
        private const val RATE = 120f
        private const val DAMPING = 0.975f
        private const val STIFFNESS = 26f
        private const val HEAD_RADIUS = 0.135f
    }
}
