package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Las dos únicas maneras de existir que tiene el balón. */
enum class BallMode {
    /** En la palma: sigue a la mano y hereda su velocidad al soltarse. */
    HELD_IN_HAND,

    /** Libre: gravedad, arrastre, Magnus, giro y choques. Nadie más escribe su posición. */
    SIMULATED_240HZ
}

/** Cuerpo de un jugador para el balón libre: una cápsula vertical y las manos que estén activas. */
class BodyCapsule {
    val foot = Vector3()
    val vel = Vector3()
    var active = false

    /** Segundos en que el balón que acaba de soltar no choca con él. */
    var immunity = 0f

    /** Es quien bota: el balón pasa entre sus piernas y por su espalda, que un cilindro macizo no representa. */
    var dribbler = false
    val hands = Array(2) { Vector3() }
    val handVel = Array(2) { Vector3() }
    val handOn = BooleanArray(2)
}

/**
 * Motor único del balón, a paso fijo de 240 Hz: integra la trayectoria y resuelve los choques contra suelo, tablero, aro,
 * poste, reja, cuerpos y manos, más la red. En [BallMode.SIMULATED_240HZ] es el único que mueve el balón.
 */
class TrueBallPhysics240Hz {
    var mode = BallMode.SIMULATED_240HZ

    /** Una cápsula por jugador; las escribe la sesión antes de cada paso. */
    val bodies = Array(BODIES) { BodyCapsule() }

    /** Contador monótono de choques contra jugadores y con quién fue el último. */
    var bodyHits = 0
        private set
    var lastBody = -1
        private set

    /** Pasos dados en cada modo desde el inicio (telemetría de las pruebas). */
    val steps = LongArray(BallMode.entries.size)

    val ball = BallBody()
    val net = NetPhysics()
    val rim = BreakawayRim()

    /** Velocidad normal del último choque contra el suelo y contra aro o tablero, en m/s: el sonido sale de aquí. */
    var floorImpact = 0f
        private set
    var hoopImpact = 0f
        private set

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

    /** Velocidad normal que traía el balón en el último choque resuelto. */
    private var impact = 0f
    private val normal = Vector3()
    private val arm = Vector3()
    private val tangent = Vector3()
    private val spinDelta = Vector3()
    private val surface = Vector3()

    /** Avanza un sub-paso en el modo vigente. */
    fun step(dt: Float) {
        steps[mode.ordinal]++
        for (b in bodies) b.immunity = max(0f, b.immunity - dt)
        val ballFree = mode == BallMode.SIMULATED_240HZ
        if (ballFree) {
            before.set(ball.pos)
            ball.integrate(dt)
            sweepBackboard()
            collideBackboard()
            collideRim(flexing = true)
            collidePole()
            collideFence()
            collideBodies()
            collideFloor(dt)
            freeStuckBall(dt)
        } else {
            keepOffBackboard()
            ball.omega.scl(HELD_SPIN_DECAY)
            stuckTime = 0f
        }
        ball.integrateOrientation(dt)
        rim.step(dt)
        net.hang(rim)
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
            floorImpact = impactSpeed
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

    /** Piernas, espalda y hombros devuelven el balón; las manos activas lo palmean. */
    private fun collideBodies() {
        val p = ball.pos
        for (i in bodies.indices) {
            val b = bodies[i]
            if (!b.active || b.immunity > 0f || b.dribbler) continue
            var hit = false
            for (side in 0..1) if (b.handOn[side]) {
                val h = b.hands[side]
                hit = strike(h.x, h.y, h.z, HAND_RADIUS, b.handVel[side], HAND_E) || hit
            }
            val y = MathUtils.clamp(p.y, b.foot.y + BODY_RADIUS, b.foot.y + BODY_TOP - BODY_RADIUS)
            hit = strike(b.foot.x, y, b.foot.z, BODY_RADIUS, b.vel, BODY_E) || hit
            if (!hit) continue
            bodyHits++
            lastBody = i
        }
    }

    /** Choque contra una esfera que se mueve a [carry]: se resuelve en su propio marco. */
    private fun strike(x: Float, y: Float, z: Float, radius: Float, carry: Vector3, e: Float): Boolean {
        val reach = radius + Court.R_BALL
        if (ball.pos.dst2(x, y, z) >= reach * reach) return false
        surface.set(carry)
        ball.vel.sub(surface)
        collidePoint(x, y, z, reach, e, BODY_MU, most = BODY_PUSH)
        ball.vel.add(surface)
        return true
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
            hoopImpact = impact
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
    internal fun keepOffBackboard() {
        val p = ball.pos
        if (p.x !in -Court.BOARD_HALF_WIDTH..Court.BOARD_HALF_WIDTH || p.y !in Court.BOARD_MIN_Y - Court.R_BALL..Court.BOARD_MAX_Y) return
        val depth = p.z - Court.BOARD_Z
        if (abs(depth) >= Court.R_BALL) return
        val front = ball.prevPos.z >= Court.BOARD_Z
        val outZ = if (front) Court.R_BALL - depth else Court.R_BALL + depth
        val outX = Court.BOARD_HALF_WIDTH - abs(p.x)
        val outY = p.y - (Court.BOARD_MIN_Y - Court.R_BALL)
        // Sale por donde menos se mueva: si entró por un canto, por ese canto.
        when {
            // Subía por debajo de la tabla: ahí se queda, no aparece por delante.
            ball.prevPos.y <= Court.BOARD_MIN_Y - Court.R_BALL + CONTACT_SKIN -> p.y = Court.BOARD_MIN_Y - Court.R_BALL
            outX < outZ && outX < outY -> p.x = if (p.x > 0f) Court.BOARD_HALF_WIDTH else -Court.BOARD_HALF_WIDTH
            outY < outZ -> p.y = Court.BOARD_MIN_Y - Court.R_BALL
            else -> p.z = Court.BOARD_Z + if (front) Court.R_BALL else -Court.R_BALL
        }
    }

    /**
     * Un balón dormido encima del aro, del canto del tablero, del soporte o del poste acaba venciéndose. Por delante del
     * cristal cae hacia la cancha; por detrás, hacia fuera.
     */
    private fun freeStuckBall(dt: Float) {
        val p = ball.pos
        val perched = p.y > Court.BOARD_MIN_Y - Court.R_BALL && abs(p.x - Court.HOOP_X) < STUCK_SIDE && p.z in STUCK_BACK..STUCK_FRONT
        if (!perched) {
            stuckTime = 0f
            return
        }
        if (p.dst2(before) >= STUCK_SPEED * STUCK_SPEED * dt * dt) {
            stuckTime = max(0f, stuckTime - 2f * dt)
            return
        }
        stuckTime += dt
        if (stuckTime < STUCK_TIME) return
        stuckTime = 0f
        rescues++
        val side = if (p.x >= Court.HOOP_X) 1f else -1f
        if (p.z > Court.BOARD_Z - Court.R_BALL) ball.vel.set(0.30f * side, 0.60f, 1.0f) else ball.vel.set(0.90f * side, 0.60f, -0.35f)
    }

    /** Empujones a balones dormidos desde el inicio (telemetría). */
    var rescues = 0
        private set

    private fun collideRim(flexing: Boolean = false) {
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
        if (!hit) return
        hoopHits++
        hoopImpact = impact
        // El hierro cede con lo que le ha dado el balón: los tanteos del tirador no lo mueven.
        if (flexing) rim.hit(impact * (1f + e) * Court.M_BALL)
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
        collidePoint(0f, cy, Court.POLE_Z, Court.R_BALL + Court.POLE_RADIUS, POLE_E, POLE_MU, most = BODY_PUSH)
    }

    /** Relieve del material, de -1 a 1: el mismo punto responde siempre igual y ninguno como su vecino. */
    private fun grain(a: Float, b: Float) = 0.6f * sin(a + 1.7f * sin(b)) + 0.4f * sin(2.3f * b + a + 0.9f)

    /** Inclina [normal] hasta [tilt] radianes según el relieve del punto de contacto. */
    private fun roughen(tilt: Float, a: Float, b: Float) {
        tangent.set(grain(a * 8.3f, b * 6.9f), grain(b * 9.7f, a * 5.3f), grain(b * 7.9f + 2f, a * 8.9f)).scl(tilt)
        normal.add(tangent.mulAdd(normal, -tangent.dot(normal))).nor()
    }

    private fun collidePoint(cx: Float, cy: Float, cz: Float, minDist: Float, e: Float, mu: Float, tilt: Float = 0f, most: Float = 9f): Boolean {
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
        resolve(normal, min(minDist - d, most), e, mu)
        return true
    }

    /** Impulso normal con restitución + fricción de Coulomb con transferencia velocidad/spin. */
    private fun resolve(n: Vector3, penetration: Float, e: Float, mu: Float) {
        val v = ball.vel
        ball.pos.mulAdd(n, penetration)
        val vn = v.dot(n)
        impact = max(-vn, 0f)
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

        const val BODIES = 6

        /** Cápsula de un jugador, palma activa y lo que devuelven carne y camiseta. */
        const val BODY_RADIUS = 0.34f
        const val BODY_TOP = 1.90f
        const val HAND_RADIUS = 0.10f
        const val BODY_E = 0.38f
        const val HAND_E = 0.45f
        const val BODY_MU = 0.40f

        /** Metros por paso con que un cuerpo se quita de encima un balón que ya tenía dentro: lo aparta, no lo teletransporta. */
        private const val BODY_PUSH = 0.02f

        /** El que suelta el balón no choca con él durante este tiempo. */
        const val THROWER_GRACE = 0.15f

        /** Relieve de cada superficie, en radianes, y desde qué golpe se nota. */
        private const val FLOOR_GRAIN = 0.016f
        private const val BOARD_GRAIN = 0.008f
        private const val RIM_GRAIN = 0.022f
        private const val GRAIN_SPEED = 0.6f
        private const val SQUARE_Y = 3.30f

        /** Por debajo de esta velocidad normal el contacto es de reposo (sin rebote). */
        const val REST_SPEED = 0.15f
        const val ROLLING_RESISTANCE = 0.025f
        const val HELD_SPIN_DECAY = 0.97f
        private const val CONTACT_SKIN = 0.001f
        private const val STUCK_SIDE = 1.15f
        private const val STUCK_BACK = 0f
        private const val STUCK_FRONT = 2.6f
        private const val STUCK_SPEED = 0.15f
        private const val STUCK_TIME = 0.55f
    }
}
