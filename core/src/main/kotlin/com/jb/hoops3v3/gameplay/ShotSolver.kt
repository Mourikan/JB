package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.BallBody
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Convierte el timing del release en velocidad, dirección y spin del balón. Sin aleatoriedad:
 * el mismo estado y el mismo timing dan siempre el mismo tiro.
 */
class ShotSolver {
    private val probe = BallBody()
    private val spinAxis = Vector3()

    /**
     * Escribe en [ball] el lanzamiento.
     * [timingError] en segundos: negativo = pronto, positivo = tarde.
     * [contest] 0..1: presión del rival con las manos arriba. [contestSide]: signo lateral en que empuja.
     */
    fun launch(ball: BallBody, playerVel: Vector3, timingError: Float, contest: Float, contestSide: Float) {
        val dx = Court.HOOP_X - ball.pos.x
        val dz = Court.HOOP_Z - ball.pos.z
        val distance = sqrt(dx * dx + dz * dz)
        val heading = if (distance > 1e-3f) atan2(dx, dz) else MathUtils.PI
        var dirX = sin(heading)
        var dirZ = cos(heading)

        val e = timingError * difficulty(distance, contest) / CLEAN_WINDOW
        val spin = MIN_SPIN + (MAX_SPIN - MIN_SPIN) * exp(-e * e)
        // Backspin: omega = dir x up, de modo que omega x v apunta hacia arriba.
        spinAxis.set(-dirZ, 0f, dirX).scl(spin)

        var angle = (BASE_ANGLE + STEEP_ANGLE * exp(-distance / STEEP_RANGE)) * MathUtils.degreesToRadians
        var speed = solveSpeed(ball.pos, dirX, dirZ, angle, distance)

        val x = MathUtils.clamp(timingError * difficulty(distance, contest) / Player.APEX_TIME, -1f, 1f)
        val magnitude = abs(x)
        val deviation = LINEAR_ERROR * magnitude + QUADRATIC_ERROR * magnitude * magnitude
        if (x < 0f) {
            speed *= 1f + deviation
            angle -= FLATTEN_ANGLE * MathUtils.degreesToRadians * magnitude
        } else {
            speed *= 1f - deviation
        }

        // Desvío lateral: lo causa el error y lo amplifican la carrera lateral y el punteo.
        val lateralSpeed = playerVel.x * -dirZ + playerVel.z * dirX
        val side = when {
            abs(lateralSpeed) > 0.3f -> if (lateralSpeed > 0f) 1f else -1f
            contest > 0f -> contestSide
            else -> if (x < 0f) -1f else 1f
        }
        val sideways = side * LATERAL_ANGLE * MathUtils.degreesToRadians * magnitude *
            (1f + 0.6f * abs(lateralSpeed) + 1.2f * contest)
        val c = cos(sideways)
        val s = sin(sideways)
        val aimX = dirX * c - dirZ * s
        dirZ = dirZ * c + dirX * s
        dirX = aimX

        val horizontal = cos(angle) * speed
        ball.vel.set(
            dirX * horizontal + playerVel.x * DRIFT_TRANSFER,
            sin(angle) * speed,
            dirZ * horizontal + playerVel.z * DRIFT_TRANSFER
        )
        ball.omega.set(spinAxis)
    }

    /** Bisección sobre el integrador real (arrastre y Magnus incluidos). */
    private fun solveSpeed(from: Vector3, dirX: Float, dirZ: Float, angle: Float, distance: Float): Float {
        var lo = 1f
        var hi = 20f
        repeat(BISECTIONS) {
            val mid = 0.5f * (lo + hi)
            if (rangeAtRim(from, dirX, dirZ, angle, mid) < distance) lo = mid else hi = mid
        }
        return 0.5f * (lo + hi)
    }

    /** Alcance horizontal al cruzar en descenso la altura del aro; -1 si no la alcanza. */
    private fun rangeAtRim(from: Vector3, dirX: Float, dirZ: Float, angle: Float, speed: Float): Float {
        val h = cos(angle) * speed
        probe.pos.set(from)
        probe.vel.set(dirX * h, sin(angle) * speed, dirZ * h)
        probe.omega.set(spinAxis)
        repeat(MAX_STEPS) {
            val prevY = probe.pos.y
            val prevX = probe.pos.x
            val prevZ = probe.pos.z
            probe.integrate(Court.DT)
            if (probe.vel.y < 0f) {
                if (prevY < Court.HOOP_Y) return -1f
                if (probe.pos.y < Court.HOOP_Y) {
                    val t = (prevY - Court.HOOP_Y) / (prevY - probe.pos.y)
                    val x = prevX + (probe.pos.x - prevX) * t - from.x
                    val z = prevZ + (probe.pos.z - prevZ) * t - from.z
                    return x * dirX + z * dirZ
                }
            }
        }
        return Float.MAX_VALUE
    }

    companion object {
        /** Multiplicador del error: crece con la distancia y con el punteo. */
        fun difficulty(distance: Float, contest: Float) = 1f + 0.07f * max(0f, distance - 3f) + 1.1f * contest

        /** Media ventana verde en segundos. */
        fun greenHalf(distance: Float, contest: Float) = BASE_GREEN / difficulty(distance, contest)

        private const val BASE_GREEN = 0.034f
        private const val MIN_SPIN = 12f
        private const val MAX_SPIN = 18f
        private const val CLEAN_WINDOW = 0.07f
        private const val BASE_ANGLE = 51f
        private const val STEEP_ANGLE = 27f
        private const val STEEP_RANGE = 1.3f
        private const val LINEAR_ERROR = 0.06f
        private const val QUADRATIC_ERROR = 0.30f
        private const val FLATTEN_ANGLE = 14f
        private const val LATERAL_ANGLE = 4f
        private const val DRIFT_TRANSFER = 0.22f
        private const val BISECTIONS = 22
        private const val MAX_STEPS = 960
    }
}
