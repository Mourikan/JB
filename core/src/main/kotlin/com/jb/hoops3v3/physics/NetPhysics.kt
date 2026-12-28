package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Red de 8 columnas x 4 anillos de partículas Verlet. El anillo 0 cuelga del aro y se mueve con él ([BreakawayRim]).
 * Las cuerdas solo trabajan a tracción; la malla diagonal forma los rombos de una red real.
 */
class NetPhysics {
    val x = FloatArray(NODES)
    val y = FloatArray(NODES)
    val z = FloatArray(NODES)
    private val px = FloatArray(NODES)
    private val py = FloatArray(NODES)
    private val pz = FloatArray(NODES)

    /** Pares (a, b) de las cuerdas diagonales; son las que se dibujan. */
    val cords = IntArray((RINGS - 1) * COLUMNS * 2 * 2)
    private val cordLength = FloatArray(cords.size / 2)

    private val hoops = IntArray((RINGS - 1) * COLUMNS * 2)
    private val hoopLength = FloatArray(hoops.size / 2)

    /** Los ocho ganchos con el aro en reposo. */
    private val anchorX = FloatArray(COLUMNS) { Court.HOOP_X + cos(it * 2f * PI.toFloat() / COLUMNS) * RING_RADIUS[0] }
    private val anchorZ = FloatArray(COLUMNS) { Court.HOOP_Z + sin(it * 2f * PI.toFloat() / COLUMNS) * RING_RADIUS[0] }
    private val anchor = Vector3()

    init {
        for (r in 0 until RINGS) {
            for (c in 0 until COLUMNS) {
                val a = (c + 0.5f * r) * 2f * PI.toFloat() / COLUMNS
                val i = index(r, c)
                x[i] = Court.HOOP_X + cos(a) * RING_RADIUS[r]
                y[i] = Court.HOOP_Y - RING_DROP * r
                z[i] = Court.HOOP_Z + sin(a) * RING_RADIUS[r]
                px[i] = x[i]
                py[i] = y[i]
                pz[i] = z[i]
            }
        }
        var k = 0
        for (r in 0 until RINGS - 1) {
            for (c in 0 until COLUMNS) {
                cords[k++] = index(r, c)
                cords[k++] = index(r + 1, c)
                cords[k++] = index(r, c)
                cords[k++] = index(r + 1, (c + COLUMNS - 1) % COLUMNS)
            }
        }
        k = 0
        for (r in 1 until RINGS) {
            for (c in 0 until COLUMNS) {
                hoops[k++] = index(r, c)
                hoops[k++] = index(r, (c + 1) % COLUMNS)
            }
        }
        for (i in cordLength.indices) cordLength[i] = distance(cords[2 * i], cords[2 * i + 1])
        for (i in hoopLength.indices) hoopLength[i] = distance(hoops[2 * i], hoops[2 * i + 1])
    }

    /** Cuelga el anillo de arriba del aro, esté como esté. */
    fun hang(rim: BreakawayRim) {
        for (c in 0 until COLUMNS) {
            rim.place(anchorX[c], anchorZ[c], anchor)
            x[c] = anchor.x
            y[c] = anchor.y
            z[c] = anchor.z
        }
    }

    fun step(dt: Float, ball: BallBody, ballFree: Boolean) {
        val g = Court.GRAVITY * dt * dt
        for (i in COLUMNS until NODES) {
            val nx = x[i] + (x[i] - px[i]) * DAMPING
            val ny = y[i] + (y[i] - py[i]) * DAMPING - g
            val nz = z[i] + (z[i] - pz[i]) * DAMPING
            px[i] = x[i]
            py[i] = y[i]
            pz[i] = z[i]
            x[i] = nx
            y[i] = ny
            z[i] = nz
        }

        val nearBall = ballFree && isNear(ball)
        if (nearBall) collideBall(dt, ball)
        for (pass in 0 until ITERATIONS) {
            solveTension(cords, cordLength)
            solveTension(hoops, hoopLength)
        }
    }

    private fun isNear(ball: BallBody): Boolean {
        val reach = Court.R_RIM + Court.R_BALL + 0.1f
        return ball.pos.y < Court.HOOP_Y + Court.R_BALL &&
            ball.pos.y > Court.HOOP_Y - RING_DROP * RINGS - Court.R_BALL - 0.1f &&
            Court.distanceToHoop(ball.pos.x, ball.pos.z) < reach
    }

    private fun collideBall(dt: Float, ball: BallBody) {
        val minDist = Court.R_BALL + CORD_RADIUS
        var contacts = 0
        var rx = 0f
        var rz = 0f
        for (i in COLUMNS until NODES) {
            val dx = x[i] - ball.pos.x
            val dy = y[i] - ball.pos.y
            val dz = z[i] - ball.pos.z
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 >= minDist * minDist || d2 < 1e-8f) continue
            val d = sqrt(d2)
            val push = (minDist - d) / d
            // Empuje normal + arrastre por fricción de la cuerda contra el cuero.
            x[i] += dx * push + (ball.vel.x * dt - (x[i] - px[i])) * GRIP
            y[i] += dy * push + (ball.vel.y * dt - (y[i] - py[i])) * GRIP
            z[i] += dz * push + (ball.vel.z * dt - (z[i] - pz[i])) * GRIP
            rx -= dx * push
            rz -= dz * push
            contacts++
        }
        if (contacts == 0) return

        // Reacción horizontal de las cuerdas sobre el balón: J = m_nodo * dx / dt.
        val k = NODE_MASS / (dt * Court.M_BALL)
        val dvx = rx * k
        val dvz = rz * k
        val mag = sqrt(dvx * dvx + dvz * dvz)
        val limit = if (mag > MAX_REACTION_DV) MAX_REACTION_DV / mag else 1f
        ball.vel.x += dvx * limit
        ball.vel.z += dvz * limit

        val inside = Court.distanceToHoop(ball.pos.x, ball.pos.z) < Court.R_RIM && ball.pos.y < Court.HOOP_Y
        if (inside) {
            val grip = min(1f, contacts / COLUMNS.toFloat()) * dt
            if (ball.vel.y < 0f) ball.vel.y *= max(0f, 1f - VERTICAL_DAMP * grip)
            // La bolsa de la red frena lo lateral en cuanto la tensan unas pocas cuerdas.
            val lateral = max(0f, 1f - LATERAL_DAMP * min(1f, contacts / 3f) * dt)
            ball.vel.x *= lateral
            ball.vel.z *= lateral
            ball.omega.scl(max(0f, 1f - SPIN_DAMP * grip))
        }
    }

    private fun solveTension(links: IntArray, lengths: FloatArray) {
        for (l in lengths.indices) {
            val a = links[2 * l]
            val b = links[2 * l + 1]
            val dx = x[b] - x[a]
            val dy = y[b] - y[a]
            val dz = z[b] - z[a]
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d <= lengths[l]) continue
            val wa = if (a < COLUMNS) 0f else 1f
            val wb = if (b < COLUMNS) 0f else 1f
            val s = (d - lengths[l]) / (d * (wa + wb))
            x[a] += dx * s * wa
            y[a] += dy * s * wa
            z[a] += dz * s * wa
            x[b] -= dx * s * wb
            y[b] -= dy * s * wb
            z[b] -= dz * s * wb
        }
    }

    private fun distance(a: Int, b: Int): Float {
        val dx = x[a] - x[b]
        val dy = y[a] - y[b]
        val dz = z[a] - z[b]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun index(ring: Int, column: Int) = ring * COLUMNS + column

    companion object {
        const val COLUMNS = 8
        const val RINGS = 4
        const val NODES = COLUMNS * RINGS
        private const val RING_DROP = 0.14f
        private val RING_RADIUS = floatArrayOf(Court.R_RIM, 0.185f, 0.150f, 0.128f)
        private const val ITERATIONS = 5
        private const val DAMPING = 0.990f
        private const val GRIP = 0.25f
        private const val CORD_RADIUS = 0.006f
        private const val NODE_MASS = 0.004f
        private const val MAX_REACTION_DV = 0.12f
        private const val VERTICAL_DAMP = 12f
        private const val LATERAL_DAMP = 45f
        private const val SPIN_DAMP = 6f
    }
}
