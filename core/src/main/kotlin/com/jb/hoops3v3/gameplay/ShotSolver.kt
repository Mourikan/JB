package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.BackboardSolver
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
    private val base = Vector3()
    private val bankTarget = Vector3(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
    private val backboard = BackboardSolver()

    /** El último lanzamiento apuntó al cuadro del tablero. */
    var banked = false
        private set

    /**
     * Escribe en [ball] el lanzamiento.
     * [timingError] en segundos: negativo = pronto, positivo = tarde.
     * [contest] 0..1: presión del rival con las manos arriba. [contestSide]: signo lateral en que empuja.
     * [touch]: bandeja a tablero desde corta distancia.
     * [handicap]: exigencia extra del gesto (1 = tiro normal). [drift]: parte de la inercia propia que se lleva el balón.
     */
    fun launch(
        ball: BallBody, playerVel: Vector3, timingError: Float, contest: Float, contestSide: Float, handicap: Float = 1f,
        drift: Float = DRIFT_TRANSFER, touch: Boolean = false
    ) {
        val dx = Court.HOOP_X - ball.pos.x
        val dz = Court.HOOP_Z - ball.pos.z
        val distance = sqrt(dx * dx + dz * dz)
        val heading = if (distance > 1e-3f) atan2(dx, dz) else MathUtils.PI
        val dirX = sin(heading)
        val dirZ = cos(heading)
        val hardness = difficulty(distance, contest) * handicap

        val e = timingError * hardness / CLEAN_WINDOW
        val spin = MIN_SPIN + (MAX_SPIN - MIN_SPIN) * exp(-e * e)
        // Backspin: omega = dir x up, de modo que omega x v apunta hacia arriba.
        spinAxis.set(-dirZ, 0f, dirX).scl(spin)

        // La bandeja usa el cuadro desde mucho más cerca y con menos altura que el tiro.
        val bankable = if (touch) isBankAngle(ball.pos, distance, 0.35f) else isBankAngle(ball.pos, distance, BANK_MIN)
        banked = bankable && backboard.solve(ball.pos, spinAxis, if (touch) max(TOUCH_BANK_Y, ball.pos.y + 0.12f) else BANK_Y, bankTarget, base)
        if (!banked) solveDirect(ball.pos, dirX, dirZ, distance)

        val x = MathUtils.clamp(timingError * hardness / Player.APEX_TIME, -1f, 1f)
        val magnitude = abs(x)
        val deviation = LINEAR_ERROR * magnitude + QUADRATIC_ERROR * magnitude * magnitude

        // Desvío lateral: lo causa el error y lo amplifican la carrera lateral y el punteo.
        val lateralSpeed = playerVel.x * -dirZ + playerVel.z * dirX
        val side = when {
            abs(lateralSpeed) > 0.3f -> if (lateralSpeed > 0f) 1f else -1f
            contest > 0f -> contestSide
            else -> if (x < 0f) -1f else 1f
        }
        val sideways = side * LATERAL_ANGLE * MathUtils.degreesToRadians * magnitude *
            (1f + 0.6f * abs(lateralSpeed) + 1.2f * contest)

        val flat = sqrt(base.x * base.x + base.z * base.z)
        var angle = atan2(base.y, flat)
        var speed = base.len()
        if (x < 0f) {
            speed *= 1f + deviation
            angle -= FLATTEN_ANGLE * MathUtils.degreesToRadians * magnitude
        } else {
            speed *= 1f - deviation
        }
        val c = cos(sideways)
        val s = sin(sideways)
        val aimX = (base.x * c - base.z * s) / max(flat, 1e-4f)
        val aimZ = (base.z * c + base.x * s) / max(flat, 1e-4f)
        val horizontal = cos(angle) * speed
        ball.vel.set(
            aimX * horizontal + playerVel.x * drift,
            sin(angle) * speed,
            aimZ * horizontal + playerVel.z * drift
        )
        ball.omega.set(spinAxis)
    }

    /** Media distancia desde 30°-65° respecto al eje del aro: el cuadro da mejor ángulo que el aro. */
    private fun isBankAngle(from: Vector3, distance: Float, nearest: Float): Boolean {
        if (distance !in nearest..BANK_MAX) return false
        val angle = atan2(abs(from.x - Court.HOOP_X), from.z - Court.HOOP_Z) * MathUtils.radiansToDegrees
        return angle in 30f..65f
    }

    /** Tiro directo limpio al centro del aro, escrito en [base]. */
    private fun solveDirect(from: Vector3, dirX: Float, dirZ: Float, distance: Float) {
        val angle = (BASE_ANGLE + STEEP_ANGLE * exp(-distance / STEEP_RANGE)) * MathUtils.degreesToRadians
        val speed = solveSpeed(from, dirX, dirZ, angle, distance)
        val h = cos(angle) * speed
        base.set(dirX * h, sin(angle) * speed, dirZ * h)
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

        private const val BANK_MIN = 1.4f
        private const val BANK_MAX = 5.0f
        private const val BANK_Y = 3.52f
        private const val TOUCH_BANK_Y = 3.42f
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
