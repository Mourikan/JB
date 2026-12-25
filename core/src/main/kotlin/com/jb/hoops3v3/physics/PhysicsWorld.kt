package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Colisiones del balón contra suelo, tablero, aro y poste, más la red. */
class PhysicsWorld {
    val ball = BallBody()
    val net = NetPhysics()

    /** Contador monótono de impactos contra el suelo. */
    var floorHits = 0
        private set

    /** Contador monótono de impactos contra aro o tablero. */
    var hoopHits = 0
        private set

    /** Contador monótono de impactos contra la reja. */
    var fenceHits = 0
        private set

    /** Contador monótono de impactos solo contra el tablero. */
    var boardHits = 0
        private set

    private val before = Vector3()
    private var stuckTime = 0f
    private val normal = Vector3()
    private val arm = Vector3()
    private val tangent = Vector3()
    private val spinDelta = Vector3()

    /** Un bote guiado por la mano también suena y levanta polvo. */
    fun tapFloor() {
        floorHits++
    }

    /** Avanza un sub-paso. Con [ballFree] = false el balón es cinemático (en la mano). */
    fun step(dt: Float, ballFree: Boolean) {
        if (ballFree) {
            before.set(ball.pos)
            ball.integrate(dt)
            sweepBackboard()
            collideBackboard()
            collideRim()
            collidePole()
            collideFence()
            collideFloor(dt)
            freeStuckBall(dt)
        } else {
            keepOffBackboard()
            ball.omega.scl(HELD_SPIN_DECAY)
            stuckTime = 0f
        }
        ball.integrateOrientation(dt)
        net.step(dt, ball, ballFree)
    }

    /** Sub-paso reducido para predecir trayectorias: mismo integrador y tablero, sin red. */
    fun stepProbe(dt: Float, withRim: Boolean, withFloor: Boolean = false) {
        before.set(ball.pos)
        ball.integrate(dt)
        sweepBackboard()
        collideBackboard()
        if (withRim) collideRim()
        if (withFloor) collideFloor(dt)
    }

    private fun collideFloor(dt: Float) {
        val penetration = Court.R_BALL - ball.pos.y
        if (penetration < 0f) return
        val impactSpeed = -ball.vel.y
        normal.set(0f, 1f, 0f)
        var e = FLOOR_E
        if (impactSpeed > GRAIN_SPEED) {
            // El asfalto tiene grano: cada punto devuelve el balón un poco a su manera.
            val p = ball.pos
            roughen(FLOOR_GRAIN, p.x, p.z)
            e *= 1f + 0.018f * grain(p.x * 9.1f, p.z * 7.7f)
        }
        resolve(normal, penetration, e, FLOOR_MU)
        if (impactSpeed > REST_SPEED) {
            floorHits++
        } else {
            val speed = sqrt(ball.vel.x * ball.vel.x + ball.vel.z * ball.vel.z)
            if (speed > 1e-4f) {
                val k = (1f - ROLLING_RESISTANCE * Court.GRAVITY * dt / speed).coerceAtLeast(0f)
                ball.vel.x *= k
                ball.vel.z *= k
                ball.omega.scl(k)
            }
        }
    }

    private fun collideBackboard() {
        val p = ball.pos
        val cx = MathUtils.clamp(p.x, -Court.BOARD_HALF_WIDTH, Court.BOARD_HALF_WIDTH)
        val cy = MathUtils.clamp(p.y, Court.BOARD_MIN_Y, Court.BOARD_MAX_Y)
        // El centro del cuadro está rígido; hacia los cantos y las esquinas la tabla flexa y se come el golpe.
        val edge = max(abs(cx) / Court.BOARD_HALF_WIDTH, abs(cy - SQUARE_Y) / (Court.BOARD_MAX_Y - SQUARE_Y))
        val e = BOARD_E * (1.03f - 0.15f * min(edge * edge, 1f)) * (1f + 0.02f * grain(cx * 6.3f, cy * 7.1f))
        if (collidePoint(cx, cy, Court.BOARD_Z, Court.R_BALL, e, BOARD_MU, BOARD_GRAIN)) {
            hoopHits++
            boardHits++
        }
    }

    /** El centro del balón cruzó el plano del tablero dentro de su rectángulo: vuelve a la cara por la que llegaba. */
    private fun sweepBackboard() {
        val p = ball.pos
        val from = before.z - Court.BOARD_Z
        val to = p.z - Court.BOARD_Z
        if (from * to >= 0f) return
        val t = from / (from - to)
        val x = before.x + (p.x - before.x) * t
        val y = before.y + (p.y - before.y) * t
        if (x !in -Court.BOARD_HALF_WIDTH..Court.BOARD_HALF_WIDTH || y !in Court.BOARD_MIN_Y..Court.BOARD_MAX_Y) return
        p.set(x, y, Court.BOARD_Z + if (from > 0f) CONTACT_SKIN else -CONTACT_SKIN)
    }

    /** Las manos tampoco meten el balón en el tablero. */
    private fun keepOffBackboard() {
        val p = ball.pos
        if (p.x !in -Court.BOARD_HALF_WIDTH..Court.BOARD_HALF_WIDTH || p.y !in Court.BOARD_MIN_Y..Court.BOARD_MAX_Y) return
        val depth = p.z - Court.BOARD_Z
        if (abs(depth) >= Court.R_BALL) return
        val front = ball.prevPos.z >= Court.BOARD_Z
        val outZ = if (front) Court.R_BALL - depth else Court.R_BALL + depth
        val outX = Court.BOARD_HALF_WIDTH - abs(p.x)
        val outY = p.y - Court.BOARD_MIN_Y
        // Sale por donde menos se mueva: si entró por un canto, por ese canto.
        when {
            outX < outZ && outX < outY -> p.x = if (p.x > 0f) Court.BOARD_HALF_WIDTH else -Court.BOARD_HALF_WIDTH
            outY < outZ -> p.y = Court.BOARD_MIN_Y
            else -> p.z = Court.BOARD_Z + if (front) Court.R_BALL else -Court.R_BALL
        }
    }

    /** Un balón dormido entre el aro y el tablero, o encima, acaba venciéndose hacia la cancha. */
    private fun freeStuckBall(dt: Float) {
        val p = ball.pos
        val perched = p.y > Court.BOARD_MIN_Y - Court.R_BALL && Court.distanceToHoop(p.x, p.z) < STUCK_RANGE
        val still = p.dst2(before) < STUCK_SPEED * STUCK_SPEED * dt * dt
        if (!perched || !still) {
            stuckTime = max(0f, stuckTime - 2f * dt)
            if (!perched) stuckTime = 0f
            return
        }
        stuckTime += dt
        if (stuckTime < STUCK_TIME) return
        stuckTime = 0f
        ball.vel.set(if (p.x >= Court.HOOP_X) 0.35f else -0.35f, 0.9f, 1.1f)
    }

    private fun collideRim() {
        val dx = ball.pos.x - Court.HOOP_X
        val dz = ball.pos.z - Court.HOOP_Z
        val radial = sqrt(dx * dx + dz * dz)
        if (radial < 1e-5f) return
        val k = Court.R_RIM / radial
        // 1 en el hierro de delante, que cede; -1 en el de atrás, atornillado al tablero, que escupe el balón.
        val front = dz / radial
        val e = RIM_E * (1f - 0.09f * front) * (1f + 0.04f * grain(dx * 11f, dz * 13f))
        val hit = collidePoint(
            Court.HOOP_X + dx * k, Court.HOOP_Y, Court.HOOP_Z + dz * k,
            Court.R_BALL + Court.R_TUBE, e, RIM_MU * (1f + 0.12f * abs(dx) / radial), RIM_GRAIN
        )
        if (hit) hoopHits++
    }

    private fun collideFence() {
        val p = ball.pos
        collidePlane(1f, 0f, p.x + Court.FENCE_X)
        collidePlane(-1f, 0f, Court.FENCE_X - p.x)
        collidePlane(0f, 1f, p.z - Court.FENCE_BACK_Z)
        collidePlane(0f, -1f, Court.FENCE_FRONT_Z - p.z)
    }

    private fun collidePlane(nx: Float, nz: Float, distance: Float) {
        if (distance >= Court.R_BALL) return
        fenceHits++
        normal.set(nx, 0f, nz)
        resolve(normal, Court.R_BALL - distance, FENCE_E, FENCE_MU)
    }

    private fun collidePole() {
        val cy = MathUtils.clamp(ball.pos.y, 0f, Court.POLE_HEIGHT)
        collidePoint(0f, cy, Court.POLE_Z, Court.R_BALL + Court.POLE_RADIUS, POLE_E, POLE_MU)
    }

    /** Relieve del material, de -1 a 1: el mismo punto responde siempre igual y ninguno como su vecino. */
    private fun grain(a: Float, b: Float) = 0.6f * sin(a + 1.7f * sin(b)) + 0.4f * sin(2.3f * b + a + 0.9f)

    /** Inclina [normal] hasta [tilt] radianes según el relieve del punto de contacto. */
    private fun roughen(tilt: Float, a: Float, b: Float) {
        tangent.set(grain(a * 8.3f, b * 6.9f), grain(b * 9.7f, a * 5.3f), grain(b * 7.9f + 2f, a * 8.9f)).scl(tilt)
        normal.add(tangent.mulAdd(normal, -tangent.dot(normal))).nor()
    }

    private fun collidePoint(cx: Float, cy: Float, cz: Float, minDist: Float, e: Float, mu: Float, tilt: Float = 0f): Boolean {
        normal.set(ball.pos).sub(cx, cy, cz)
        val d2 = normal.len2()
        if (d2 >= minDist * minDist) return false
        val d = sqrt(d2)
        if (d > 1e-5f) {
            normal.scl(1f / d)
        } else {
            normal.set(ball.vel).scl(-1f)
            if (normal.isZero(1e-6f)) normal.set(0f, 0f, 1f) else normal.nor()
        }
        if (tilt > 0f && -ball.vel.dot(normal) > GRAIN_SPEED) roughen(tilt, ball.pos.x + cz, ball.pos.y + ball.pos.z)
        resolve(normal, minDist - d, e, mu)
        return true
    }

    /** Impulso normal con restitución + fricción de Coulomb con transferencia velocidad/spin. */
    private fun resolve(n: Vector3, penetration: Float, e: Float, mu: Float) {
        val v = ball.vel
        ball.pos.mulAdd(n, penetration)
        val vn = v.dot(n)
        if (vn >= 0f) return

        arm.set(n).scl(-Court.R_BALL)
        tangent.set(ball.omega).crs(arm).add(v).mulAdd(n, -vn)

        val restitution = if (-vn < REST_SPEED) 0f else e
        val jn = -(1f + restitution) * vn * Court.M_BALL
        v.mulAdd(n, jn / Court.M_BALL)

        val slip = tangent.len()
        if (slip > 1e-6f) {
            // Masa efectiva tangencial: 1/m + R²/I = 2.5/m para una esfera hueca.
            val jt = min(mu * jn, slip * Court.M_BALL / 2.5f)
            tangent.scl(-jt / slip)
            v.mulAdd(tangent, 1f / Court.M_BALL)
            spinDelta.set(arm).crs(tangent).scl(1f / Court.I_BALL)
            ball.omega.add(spinDelta)
        }
    }

    companion object {
        const val FLOOR_E = 0.76f
        const val FLOOR_MU = 0.65f
        const val BOARD_E = 0.62f
        const val BOARD_MU = 0.45f
        const val RIM_E = 0.52f
        const val RIM_MU = 0.55f
        const val POLE_E = 0.55f
        const val POLE_MU = 0.45f
        const val FENCE_E = 0.45f
        const val FENCE_MU = 0.30f

        /** Relieve de cada superficie, en radianes, y desde qué golpe se nota. */
        private const val FLOOR_GRAIN = 0.016f
        private const val BOARD_GRAIN = 0.008f
        private const val RIM_GRAIN = 0.022f
        private const val GRAIN_SPEED = 0.6f
        private const val SQUARE_Y = 3.30f

        /** Por debajo de esta velocidad normal el contacto es de reposo (sin rebote). */
        const val REST_SPEED = 0.15f
        const val ROLLING_RESISTANCE = 0.015f
        const val HELD_SPIN_DECAY = 0.97f
        private const val CONTACT_SKIN = 0.001f
        private const val STUCK_RANGE = 1.1f
        private const val STUCK_SPEED = 0.15f
        private const val STUCK_TIME = 0.6f
    }
}
