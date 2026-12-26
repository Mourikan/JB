package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Tiro exacto por el método de disparo: parte de la parábola ideal y la corrige volando el mismo integrador de 240 Hz del
 * partido, con su gravedad, su arrastre y su Magnus, hasta que el balón cae por el centro del aro con el ángulo pedido.
 */
class BallisticShotSolver {
    private val probe = BallBody()
    private val world = TrueBallPhysics240Hz()
    private val spin = Vector3()
    private val virtual = Vector3()
    private val velocity = Vector3()

    /** Distancia horizontal al centro del aro en el cruce de la última solución. */
    var error = Float.MAX_VALUE
        private set

    /** Ángulo de entrada de la última solución, en grados. */
    var entry = 0f
        private set

    private var crossX = 0f
    private var crossZ = 0f
    private var crossSlope = 0f

    /** Backspin puro alrededor del eje horizontal perpendicular al tiro. */
    fun backspin(releasePos: Vector3, rimCenter: Vector3, radS: Float, out: Vector3): Vector3 {
        val dx = rimCenter.x - releasePos.x
        val dz = rimCenter.z - releasePos.z
        val d = max(sqrt(dx * dx + dz * dz), 1e-4f)
        return out.set(-dz / d, 0f, dx / d).scl(radS)
    }

    /** Velocidad con la que el balón cruza en descenso el centro del aro entrando a [entryAngleDeg]. */
    fun solvePerfectShot(releasePos: Vector3, rimCenter: Vector3, backspinRadS: Float, entryAngleDeg: Float = 50f): Vector3 {
        backspin(releasePos, rimCenter, backspinRadS, spin)
        val wanted = MathUtils.sinDeg(entryAngleDeg) / MathUtils.cosDeg(entryAngleDeg)
        virtual.set(rimCenter)
        var slope = wanted
        parabola(releasePos, virtual, slope)
        error = Float.MAX_VALUE
        repeat(ITERATIONS) {
            if (!fly(releasePos, rimCenter.y)) {
                // Ni siquiera llegó a la altura del aro: más arco.
                slope *= 1.25f
                parabola(releasePos, virtual, slope)
                return@repeat
            }
            val ex = crossX - rimCenter.x
            val ez = crossZ - rimCenter.z
            error = sqrt(ex * ex + ez * ez)
            // Lo que se desvió del centro y del ángulo se descuenta del objetivo ideal del siguiente disparo.
            virtual.x -= ex
            virtual.z -= ez
            slope = max(slope + wanted - crossSlope, 0.2f)
            parabola(releasePos, virtual, slope)
        }
        if (fly(releasePos, rimCenter.y)) {
            val ex = crossX - rimCenter.x
            val ez = crossZ - rimCenter.z
            error = sqrt(ex * ex + ez * ez)
        }
        entry = atan2(crossSlope, 1f) * MathUtils.radiansToDegrees
        return Vector3(velocity)
    }

    /**
     * Como [solvePerfectShot], pero comprueba el vuelo contra aro y tablero reales. Desde muy cerca o desde detrás del
     * tablero 50° rozaría el hierro: sube el arco lo justo para entrar limpio.
     */
    fun solveCleanShot(releasePos: Vector3, rimCenter: Vector3, backspinRadS: Float, entryAngleDeg: Float = 50f): Vector3 {
        var angle = entryAngleDeg
        while (angle <= STEEPEST) {
            val shot = solvePerfectShot(releasePos, rimCenter, backspinRadS, angle)
            if (error < TOLERANCE && scores(releasePos, shot, spin, clean = true)) return shot
            angle += 4f
        }
        return solvePerfectShot(releasePos, rimCenter, backspinRadS)
    }

    /** El vuelo real termina dentro del aro; con [clean], sin tocar nada. */
    fun scores(from: Vector3, shot: Vector3, omega: Vector3, clean: Boolean): Boolean {
        load(from, shot, omega)
        val detector = ScoreDetector()
        val hits = world.hoopHits
        val ball = world.ball
        for (i in 0 until MAX_STEPS) {
            ball.prevPos.set(ball.pos)
            world.stepProbe(Court.DT, withRim = true)
            if (clean && world.hoopHits != hits) return false
            if (detector.step(ball.prevPos, ball.pos)) return true
            if (ball.vel.y < 0f && ball.pos.y < ScoreDetector.LOWER_PLANE) return false
        }
        return false
    }

    /** El vuelo toca el aro o el tablero antes de caer. */
    fun touchesHoop(from: Vector3, shot: Vector3, omega: Vector3): Boolean {
        load(from, shot, omega)
        val hits = world.hoopHits
        for (i in 0 until MAX_STEPS) {
            world.stepProbe(Court.DT, withRim = true)
            if (world.hoopHits != hits) return true
            if (world.ball.vel.y < 0f && world.ball.pos.y < Court.BOARD_MIN_Y - Court.R_BALL) return false
        }
        return false
    }

    private fun load(from: Vector3, shot: Vector3, omega: Vector3) {
        world.ball.pos.set(from)
        world.ball.vel.set(shot)
        world.ball.omega.set(omega)
    }

    /** Parábola sin aire desde [from] que cae por [to] con pendiente [slope]. */
    private fun parabola(from: Vector3, to: Vector3, slope: Float) {
        val dx = to.x - from.x
        val dz = to.z - from.z
        val d = max(sqrt(dx * dx + dz * dz), 0.05f)
        val rise = max(2f * (to.y - from.y) / d + slope, 0.05f - slope)
        val flat = sqrt(Court.GRAVITY * d / (rise + slope))
        velocity.set(dx / d * flat, rise * flat, dz / d * flat)
    }

    /** Vuela con el integrador del partido y anota dónde y con qué pendiente cruza [height] en descenso. */
    private fun fly(from: Vector3, height: Float): Boolean {
        probe.pos.set(from)
        probe.vel.set(velocity)
        probe.omega.set(spin)
        for (i in 0 until MAX_STEPS) {
            val x = probe.pos.x
            val y = probe.pos.y
            val z = probe.pos.z
            probe.integrate(Court.DT)
            if (probe.vel.y >= 0f) continue
            if (y < height) return false
            if (probe.pos.y >= height) continue
            val t = (y - height) / (y - probe.pos.y)
            crossX = x + (probe.pos.x - x) * t
            crossZ = z + (probe.pos.z - z) * t
            crossSlope = abs(probe.vel.y) / max(sqrt(probe.vel.x * probe.vel.x + probe.vel.z * probe.vel.z), 1e-3f)
            return true
        }
        return false
    }

    companion object {
        const val ITERATIONS = 6
        const val TOLERANCE = 0.015f
        private const val STEEPEST = 82f
        private const val MAX_STEPS = 960
    }
}
