package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Balón icosaédrico con costuras en relieve. */
object BallModel {
    private const val SEGMENTS = 36
    private const val HALF_WIDTH = 0.0045f
    private const val SEAM_RADIUS = Court.R_BALL * 1.006f

    fun build(): Model = FlatModel()
        .part(FlatMesh.diffuse(Palette.BALL)) {
            icosphere(Vector3(), Vector3(Court.R_BALL, Court.R_BALL, Court.R_BALL), 2)
        }
        .part(FlatMesh.diffuse(Palette.BALL_SEAM)) {
            seam { a, out -> out.set(cos(a), sin(a), 0f) }
            seam { a, out -> out.set(0f, sin(a), cos(a)) }
            // Curvas laterales: círculos menores a cada lado del meridiano.
            val offset = 0.62f
            val r = sqrt(1f - offset * offset)
            seam { a, out -> out.set(offset, sin(a) * r, cos(a) * r) }
            seam { a, out -> out.set(-offset, sin(a) * r, cos(a) * r) }
        }
        .end()

    private fun FlatMesh.seam(curve: (Float, Vector3) -> Unit) {
        val here = Vector3()
        val next = Vector3()
        val left = Array(SEGMENTS) { Vector3() }
        val right = Array(SEGMENTS) { Vector3() }
        for (i in 0 until SEGMENTS) {
            val a = MathUtils.PI2 * i / SEGMENTS
            curve(a, here)
            curve(a + 0.01f, next)
            val side = next.sub(here).crs(here).nor().scl(HALF_WIDTH)
            left[i].set(here).scl(SEAM_RADIUS).add(side)
            right[i].set(here).scl(SEAM_RADIUS).sub(side)
        }
        val origin = Vector3()
        for (i in 0 until SEGMENTS) {
            val j = (i + 1) % SEGMENTS
            quadOut(left[i], left[j], right[j], right[i], origin)
        }
    }
}
