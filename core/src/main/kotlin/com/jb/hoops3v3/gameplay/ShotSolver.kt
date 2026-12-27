package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.BackboardSolver
import com.jb.hoops3v3.physics.BallBody
import com.jb.hoops3v3.physics.BallisticShotSolver
import com.jb.hoops3v3.physics.Court
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * Convierte el llenado de la barra en el lanzamiento. En la franja verde sale el tiro exacto de [BallisticShotSolver];
 * antes, el mismo tiro con menos fuerza; después, con más. Sin azar: mismo estado y mismo llenado, mismo tiro.
 */
class ShotSolver {
    private val ballistic = BallisticShotSolver()
    private val backboard = BackboardSolver()
    private val shot = Vector3()
    private val scaled = Vector3()
    private val spin = Vector3()

    /**
     * Escribe en [ball] el lanzamiento. [contest] 0..1: lo tapado que está, que estrecha la franja verde, fuerza el arco y
     * empuja hacia [contestSide] lo mal soltado. [green]: ancho de la franja que deja el cansancio. [sway]: velocidad lateral del tirador. [touch]: dejada, busca el cuadro.
     * En la franja verde el tiro es exacto siempre; solo y cerca de ella, la muñeca aún lo deja sobre el aro.
     */
    fun launch(ball: BallBody, fill: Float, contest: Float, contestSide: Float, sway: Float = 0f, touch: Boolean = false, green: Float = 1f) {
        val grade = Contest.of(contest)
        val from = grade.from(green)
        val to = grade.to(green)
        aim(ball.pos, touch, 50f + FORCED_ARC * MathUtils.clamp((contest - 0.65f) / 0.35f, 0f, 1f))
        scaled.set(shot)
        val early = MathUtils.clamp((from - fill) / from, 0f, 1f)
        val late = MathUtils.clamp((fill - to) / (OVERLOAD - to), 0f, 1f)
        val off = max(from - fill, fill - to)
        var sideways = 0f
        if (off > 0f) {
            // Suavidad en la muñeca: sin nadie encima, lo que se escapa por poco se escapa a la mitad.
            val soft = if (grade == Contest.OPEN) MathUtils.lerp(OPEN_TOUCH, 1f, min(off / TOUCH_WINDOW, 1f)) else 1f + ROUGH * contest
            if (early > 0f) scaled.scl(1f - 0.16f * early * soft) else {
                spin.scl(1f - LATE_SPIN_LOSS * late)
                overload(ball.pos, late * min(soft, 1f))
            }
            sideways = contestSide * CONTEST_ANGLE * contest * (0.15f + 0.85f * min(off / ROUGH_WINDOW, 1f)) +
                MathUtils.clamp(sway, -4f, 4f) * SWAY_ANGLE * max(early, late) * soft
        }
        ball.vel.set(scaled)
        ball.omega.set(spin)
        if (sideways != 0f) {
            ball.vel.rotate(Vector3.Y, sideways)
            ball.omega.rotate(Vector3.Y, sideways)
        }
    }

    /**
     * Tiro rozado o forzado por una mano: el arco sube y la fuerza y la dirección se desvían lo justo, en pasos fijos, para
     * que el propio motor lo lleve a pegar en aro o tablero y salir. Deja el rebote vivo.
     */
    fun graze(ball: BallBody, side: Float, touch: Boolean) {
        aim(ball.pos, touch, 50f + FORCED_ARC)
        spin.scl(GRAZED_SPIN)
        for (i in 1..GRAZE_TRIES) {
            // Se alternan corto y largo, cada vez más abiertos.
            val power = 1f + (if (i % 2 == 1) -0.012f else 0.010f) * (1f + 0.5f * i)
            scaled.set(shot).scl(power).rotate(Vector3.Y, side * (0.6f + 0.35f * i))
            if (ballistic.touchesHoop(ball.pos, scaled, spin) && !ballistic.scores(ball.pos, scaled, spin, clean = false)) break
        }
        ball.vel.set(scaled)
        ball.omega.set(spin)
    }

    /** Tiro perfecto en [shot] y su efecto en [spin]. */
    private fun aim(from: Vector3, touch: Boolean, arc: Float) {
        ballistic.backspin(from, RIM, BACKSPIN, spin)
        if (touch && bankable(from) && backboard.solve(from, spin, maxOf(BANK_Y, from.y + 0.12f), RIM, shot) &&
            ballistic.scores(from, shot, spin, clean = false)
        ) return
        shot.set(ballistic.solveCleanShot(from, RIM, BACKSPIN, arc))
    }

    /** Pasado de fuerza, pero nunca tanto como para volar por encima de aro y tablero sin tocarlos. */
    private fun overload(from: Vector3, late: Float) {
        var extra = 0.14f * late
        repeat(OVERLOAD_CHECKS) {
            scaled.set(shot).scl(1f + extra)
            if (ballistic.touchesHoop(from, scaled, spin)) return
            extra *= 0.82f
        }
    }

    /** Cerca y en diagonal: el cuadro da mejor ángulo que el aro. */
    private fun bankable(from: Vector3): Boolean {
        val dx = from.x - Court.HOOP_X
        val dz = from.z - Court.HOOP_Z
        return dx * dx + dz * dz < BANK_MAX * BANK_MAX && atan2(kotlin.math.abs(dx), dz) * MathUtils.radiansToDegrees in 25f..65f
    }

    companion object {
        /** Punto dulce de la barra: cae en la franja verde de cualquier [Contest]. */
        const val SWEET = 0.97f

        /** Llenado en el que el tiro sale solo. */
        const val OVERLOAD = 1.10f

        val RIM = Vector3(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
        const val BACKSPIN = 15f
        private const val LATE_SPIN_LOSS = 0.6f
        private const val CONTEST_ANGLE = 2.4f

        /** Grados que sube el arco con una mano en la cara. */
        private const val FORCED_ARC = 8f
        private const val OPEN_TOUCH = 0.45f
        private const val TOUCH_WINDOW = 0.08f
        private const val ROUGH = 0.25f
        private const val ROUGH_WINDOW = 0.14f
        private const val SWAY_ANGLE = 1.2f
        private const val BANK_MAX = 3f
        private const val BANK_Y = 3.42f
        private const val OVERLOAD_CHECKS = 16
        private const val GRAZE_TRIES = 18
        private const val GRAZED_SPIN = 0.7f
    }
}
