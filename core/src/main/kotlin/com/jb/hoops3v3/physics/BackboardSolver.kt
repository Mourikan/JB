package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.Vector3
import kotlin.math.abs

/**
 * Busca la velocidad con la que el balón, tras rebotar en el tablero, cae por un punto dado.
 * Dispara contra el motor real, así que fricción, arrastre y backspin ya están incluidos.
 */
class BackboardSolver {
    private val probe = TrueBallPhysics240Hz()
    private var hitY = 0f
    private var hitTime = 0f
    private var endX = 0f
    private var endZ = 0f
    private var endTime = 0f
    private var touched = false

    /**
     * [boardY]: altura de impacto. [target]: punto de paso en descenso.
     * Devuelve falso si no hay solución limpia desde [from].
     */
    fun solve(from: Vector3, spin: Vector3, boardY: Float, target: Vector3, out: Vector3): Boolean {
        val depth = from.z - CONTACT_Z
        if (depth < 0.25f) return false
        // Barrido grueso: desde ángulos muy abiertos solo un tramo de velocidades toca el tablero.
        var slow = 0f
        var fast = 0f
        var vz = MIN_SPEED
        while (vz <= MAX_SPEED) {
            aim(from, spin, boardY, target, vz, depth, out)
            if (touched) {
                if (endZ < target.z) slow = vz
                else if (slow > 0f) {
                    fast = vz
                    break
                }
            }
            vz *= SWEEP
        }
        if (fast == 0f) return false
        repeat(BISECTIONS) {
            val mid = 0.5f * (slow + fast)
            aim(from, spin, boardY, target, mid, depth, out)
            if (endZ < target.z) slow = mid else fast = mid
        }
        if (!touched) return false
        return abs(endZ - target.z) < TOLERANCE && abs(endX - target.x) < TOLERANCE && abs(hitY - boardY) < 0.10f
    }

    /** Con el avance [vz] fijo, corrige altura de impacto y deriva lateral por tiro. */
    private fun aim(from: Vector3, spin: Vector3, boardY: Float, target: Vector3, vz: Float, depth: Float, out: Vector3) {
        val t = depth / vz
        out.set((target.x - from.x) / (t + 0.3f), (boardY - from.y) / t + 0.5f * Court.GRAVITY * t, -vz)
        repeat(CORRECTIONS) {
            fly(from, spin, out, target.y)
            out.y += (boardY - hitY) / hitTime
            out.x += (target.x - endX) / endTime
        }
        fly(from, spin, out, target.y)
    }

    private fun fly(from: Vector3, spin: Vector3, velocity: Vector3, floorY: Float) {
        val ball = probe.ball
        ball.pos.set(from)
        ball.vel.set(velocity)
        ball.omega.set(spin)
        var crossed = false
        val hits = probe.boardHits
        touched = false
        hitY = from.y
        hitTime = MAX_TIME
        for (i in 1..MAX_STEPS) {
            probe.stepProbe(Court.DT, withRim = false)
            val time = i * Court.DT
            if (!crossed && ball.pos.z <= CONTACT_Z + 0.002f) {
                crossed = true
                hitY = ball.pos.y
                hitTime = time
            }
            if (probe.boardHits != hits) touched = true
            endX = ball.pos.x
            endZ = ball.pos.z
            endTime = time
            if (crossed && ball.vel.y < 0f && ball.pos.y <= floorY) return
            if (ball.pos.y < 0.5f && ball.vel.y < 0f) break
        }
        if (!crossed) {
            // Se quedó corto: fuerza a la búsqueda a tirar más fuerte.
            hitY = ball.pos.y
            endZ = CONTACT_Z
        }
    }

    private companion object {
        const val CONTACT_Z = Court.BOARD_Z + Court.R_BALL
        const val MIN_SPEED = 1.2f
        const val MAX_SPEED = 11f
        const val SWEEP = 1.22f
        const val BISECTIONS = 11
        const val CORRECTIONS = 4
        const val MAX_STEPS = 480
        const val MAX_TIME = MAX_STEPS * Court.DT
        const val TOLERANCE = 0.05f
    }
}
