package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.BackboardSolver
import com.jb.hoops3v3.physics.BallBody
import com.jb.hoops3v3.physics.BallisticShotSolver
import com.jb.hoops3v3.physics.Court
import kotlin.math.atan2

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
     * Escribe en [ball] el lanzamiento. [contest] 0..1: manos rivales encima, que empujan hacia [contestSide].
     * [sway]: velocidad lateral del tirador, que solo desvía los tiros mal soltados. [touch]: dejada, busca el cuadro.
     */
    fun launch(ball: BallBody, fill: Float, contest: Float, contestSide: Float, sway: Float = 0f, touch: Boolean = false) {
        aim(ball.pos, touch)
        scaled.set(shot)
        val late = MathUtils.clamp((fill - GREEN_TO) / (OVERLOAD - GREEN_TO), 0f, 1f)
        var sideways = PERFECT_CONTEST * contest * contestSide
        when {
            fill < GREEN_FROM -> {
                scaled.scl(0.84f + 0.16f * MathUtils.clamp(fill, 0f, 1f) / GREEN_FROM)
                val miss = 1f - fill / GREEN_FROM
                sideways = contestSide * CONTEST_ANGLE * contest + MathUtils.clamp(sway, -4f, 4f) * SWAY_ANGLE * miss
            }
            fill > GREEN_TO -> {
                spin.scl(1f - LATE_SPIN_LOSS * late)
                overload(ball.pos, late)
                sideways = contestSide * CONTEST_ANGLE * contest + MathUtils.clamp(sway, -4f, 4f) * SWAY_ANGLE * late
            }
        }
        ball.vel.set(scaled)
        ball.omega.set(spin)
        if (sideways != 0f) {
            ball.vel.rotate(Vector3.Y, sideways)
            ball.omega.rotate(Vector3.Y, sideways)
        }
    }

    /** Tiro perfecto en [shot] y su efecto en [spin]. */
    private fun aim(from: Vector3, touch: Boolean) {
        ballistic.backspin(from, RIM, BACKSPIN, spin)
        if (touch && bankable(from) && backboard.solve(from, spin, maxOf(BANK_Y, from.y + 0.12f), RIM, shot) &&
            ballistic.scores(from, shot, spin, clean = false)
        ) return
        shot.set(ballistic.solveCleanShot(from, RIM, BACKSPIN))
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
        /** Franja verde de la barra. */
        const val GREEN_FROM = 0.92f
        const val GREEN_TO = 0.98f
        const val SWEET = 0.95f

        /** Llenado en el que el tiro sale solo. */
        const val OVERLOAD = 1.10f

        val RIM = Vector3(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
        const val BACKSPIN = 15f
        private const val LATE_SPIN_LOSS = 0.6f
        private const val PERFECT_CONTEST = 0.5f
        private const val CONTEST_ANGLE = 2.6f
        private const val SWAY_ANGLE = 1.2f
        private const val BANK_MAX = 3f
        private const val BANK_Y = 3.42f
        private const val OVERLOAD_CHECKS = 16

        fun green(fill: Float) = fill in GREEN_FROM..GREEN_TO
    }
}
