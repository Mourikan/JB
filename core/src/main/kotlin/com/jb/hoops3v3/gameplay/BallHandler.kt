package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

enum class BallState {
    /** Agarrado con dos manos: triple amenaza, finta, tiro, clavada o rebote asegurado. */
    HELD,

    /** En la mano de bote: absorbe la subida y empuja hacia abajo. */
    HAND,

    /** Libre entre el empuje y el regreso a la mano. */
    BOUNCE,

    /** Cruzando por delante del cuerpo. */
    CROSS,

    /** Tiro en vuelo o balón suelto. */
    LOOSE
}

/** Quién y cómo controla el balón. Fuera de las manos manda siempre el motor de 240 Hz. */
class BallHandler(private val world: PhysicsWorld) {
    var state = BallState.LOOSE
        private set
    var owner: Player? = null
        private set
    var looseTime = 0f
        private set

    /** Segundos desde que el dueño actual tiene el balón. */
    var heldClock = 0f
        private set

    val ballFree: Boolean get() = state == BallState.BOUNCE || state == BallState.LOOSE
    val dribbling: Boolean get() = state == BallState.HAND || state == BallState.BOUNCE || state == BallState.CROSS

    /** Momentos en que una mano rival puede tocar el balón. */
    val exposed: Boolean get() = state == BallState.BOUNCE || state == BallState.CROSS

    private val ball get() = world.ball
    private val offset = Vector3()
    private val startOffset = Vector3()
    private val startLocal = Vector3()
    private val ideal = Vector3()
    private val previous = Vector3()
    private val toward = Vector3()
    private var startVelY = 0f
    private var stateTime = 0f
    private var hitsAtPush = 0
    private var handSpan = 0.24f

    /** Paso gradual entre bote normal (0) y protegido (1): el balón nunca salta de sitio. */
    private var shield = 0f

    /** Punto ideal del balón al costado de la mano que bota, relativo a los pies. */
    fun dribbleOffset(p: Player, out: Vector3): Vector3 {
        return out.setZero()
            .mulAdd(p.right, MathUtils.lerp(SIDE_OFFSET, 0.34f, shield) * p.handSide)
            .mulAdd(p.forward, MathUtils.lerp(FRONT_OFFSET + 0.30f * pace(p), 0.40f, shield))
    }

    /** 0 parado, 1 en sprint: marca la altura, la fuerza y el ritmo del bote. */
    private fun pace(p: Player) = MathUtils.clamp(p.speed / Player.MAX_SPEED, 0f, 1f)

    private fun pushHeight(p: Player) = MathUtils.lerp(0.72f + 0.20f * pace(p), 0.62f, shield)

    private fun pushSpeed(p: Player) = MathUtils.lerp(4.4f + 1.0f * pace(p), 4.2f, shield)

    private fun handTime(p: Player) = MathUtils.lerp(0.27f - 0.05f * pace(p), 0.20f, shield)

    /** Coloca el balón directamente en las manos (saques). */
    fun give(p: Player) {
        ball.pos.set(p.pos).mulAdd(p.forward, 0.34f).add(0f, 1.15f, 0f)
        ball.prevPos.set(ball.pos)
        ball.vel.setZero()
        ball.omega.setZero()
        secure(p)
    }

    /** Segundos que el receptor de un pase tarda en amortiguarlo antes de poder botar. */
    private var absorb = 0f

    /** Asegura el balón desde donde esté; si llega de un pase, primero lo amortigua. */
    fun secure(p: Player, passed: Boolean = false) {
        absorb = if (passed) ABSORB_TIME else 0f
        heldClock = 0f
        owner = p
        p.hasDribbled = false
        hold()
    }

    /** Entrega en mano: el nuevo dueño sale botando sin perder la carrera. */
    fun handTo(p: Player) {
        heldClock = 0f
        owner = p
        p.hasDribbled = false
        enterHand()
    }

    fun hold() {
        val p = owner ?: return
        state = BallState.HELD
        offset.set(ball.pos).sub(p.pos)
    }

    /** Bote muerto: recogió el balón tras botar y pivota protegiéndolo hasta que arranque de nuevo. */
    val pivoting: Boolean get() = state == BallState.HELD && owner?.hasDribbled == true

    /** Termina el amago: botando si va en marcha y, si está parado, con el balón protegido entre las manos. */
    fun resume() {
        val p = owner ?: return
        if (p.hasDribbled && p.speed > PIVOT_SPEED) enterHand()
    }

    fun cross() {
        val p = owner ?: return
        startOffset.set(ball.pos).sub(p.pos)
        startLocal.set(startOffset.dot(p.right), startOffset.y, startOffset.dot(p.forward))
        if (p.dribble != Dribble.SPIN_MOVE) p.handSide = -p.handSide
        state = BallState.CROSS
        stateTime = 0f
    }

    fun enterHand() {
        val p = owner ?: return
        p.hasDribbled = true
        state = BallState.HAND
        startOffset.set(ball.pos).sub(p.pos)
        handSpan = handTime(p)
        startVelY = MathUtils.clamp(ball.vel.y - p.vel.y, -2f, 3.5f)
        stateTime = 0f
    }

    fun release() {
        owner = null
        state = BallState.LOOSE
        looseTime = 0f
    }

    /** Antes de integrar la física. */
    fun step(dt: Float, foe: Player?) {
        stateTime += dt
        heldClock += dt
        val p = owner
        if (p == null) {
            looseTime += dt
            return
        }
        val goal = if (p.input.body) 1f else 0f
        shield += MathUtils.clamp(goal - shield, -SHIELD_RATE * dt, SHIELD_RATE * dt)
        when (state) {
            BallState.HELD -> stepHeld(dt, p)
            BallState.HAND -> stepHand(dt, p, foe)
            BallState.BOUNCE -> stepBounce(dt, p)
            BallState.CROSS -> stepCross(dt, p)
            BallState.LOOSE -> Unit
        }
    }

    private fun stepHeld(dt: Float, p: Player) {
        val moving = p.input.moveX * p.input.moveX + p.input.moveZ * p.input.moveZ > 0.01f
        if (p.move == Move.NONE && p.balanced && heldClock >= absorb && (moving || p.input.body)) {
            enterHand()
            return
        }
        previous.set(ball.pos)
        // Triple amenaza: balón a la cadera del lado bueno.
        var height = 1.02f
        var front = 0.32f
        var side = 0.17f * p.handSide
        var rate = 16f
        when (p.move) {
            Move.GATHER, Move.PUMP_FAKE -> {
                // Mismo gesto en finta y tiro: solo el despegue los distingue.
                height = if (p.move == Move.PUMP_FAKE && p.moveTime > PUMP_TIME * 0.6f) 1.35f else 1.88f
                front = 0.28f
                side = 0.10f
                rate = 15f
            }
            Move.JUMP_SHOT -> {
                height = RELEASE_HEIGHT
                front = 0.26f
                side = 0.10f
                rate = 20f
            }
            Move.DUNK -> {
                height = DUNK_HEIGHT
                // Pasado el ápice el brazo sigue de largo: soltar tarde estrella el balón contra el aro.
                front = p.armReach + max(0f, p.airTime - p.apexTime) * DUNK_ARM_SWING
                side = 0f
                rate = 18f
            }
            Move.CLUTCH -> {
                // Retracción: abajo y al costado, fuera del alcance del taponador; luego muñeca.
                val tucked = p.airTime < p.optimalAir - 0.17f
                height = if (tucked) 1.22f else CLUTCH_RELEASE_HEIGHT
                front = if (tucked) 0.20f else 0.30f
                // Junto al aro el brazo se estira para soltar por el costado.
                side = (if (tucked) 0.26f else if (p.hoopDistance < 1.1f) 0.58f else 0.34f) * p.clutchSide
                rate = 22f
            }
            Move.LAYUP -> {
                // Sube con una mano, del costado a lo más alto.
                height = LAYUP_HEIGHT
                front = 0.32f
                side = 0.12f * p.handSide
                rate = 13f
            }
            Move.HOOK -> {
                height = HOOK_HEIGHT
                front = 0.06f
                side = 0.32f * p.handSide
                rate = 17f
            }
            Move.PASS -> {
                height = 1.32f
                front = 0.44f
                side = 0f
                rate = 26f
            }
            Move.HANDOFF -> {
                height = 1.02f
                front = 0.40f
                side = 0.34f * p.handSide
                rate = 14f
            }
            Move.LOB -> {
                height = 1.95f
                front = 0.36f
                rate = 22f
            }
            Move.JAB -> side = 0.26f * p.jabSide
            else -> when {
                !p.grounded -> height = 1.9f
                p.hasDribbled -> {
                    // Pivota: el balón viaja de cadera a cadera por delante del cuerpo.
                    side = 0.27f * sin(heldClock * 4.6f)
                    height = 0.98f + 0.10f * sin(heldClock * 9.2f)
                    front = 0.38f
                    rate = 11f
                }
                else -> {
                    // Vivo en la triple amenaza: nunca una estatua.
                    side += 0.035f * sin(heldClock * 3.4f)
                    height += 0.035f * sin(heldClock * 5.1f)
                }
            }
        }
        ideal.setZero().mulAdd(p.forward, front).mulAdd(p.right, side)
        ideal.y = height
        clearRim(p)
        toward.set(ideal).sub(offset).scl(1f - exp(-rate * dt))
        // Las manos recogen el balón a velocidad humana: nunca salta hasta ellas.
        toward.limit((if (p.move == Move.NONE) HAND_SPEED else GESTURE_SPEED) * dt)
        offset.add(toward)
        ball.pos.set(p.pos).add(offset)
        if (ball.pos.y < Court.R_BALL) ball.pos.y = Court.R_BALL
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
    }

    private fun stepHand(dt: Float, p: Player, foe: Player?) {
        previous.set(ball.pos)
        if (stateTime <= dt * 1.5f) chooseHand(p, foe)
        dribbleOffset(p, ideal)
        val low = pushHeight(p)
        val span = handSpan
        val u = MathUtils.clamp(stateTime / span, 0f, 1f)
        val s = u * u * (3f - 2f * u)
        val u2 = u * u
        val u3 = u2 * u
        val y = (2f * u3 - 3f * u2 + 1f) * startOffset.y +
            (u3 - 2f * u2 + u) * startVelY * span +
            (-2f * u3 + 3f * u2) * low +
            (u3 - u2) * -pushSpeed(p) * span
        placeAround(p, s, y)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
        if (u >= 1f) pushDown(p)
    }

    /** Protegiendo, la mano lejana al defensor; en marcha, la del lado hacia el que se ataca. */
    private fun chooseHand(p: Player, foe: Player?) {
        if (p.input.body && foe != null) {
            val lateral = (foe.pos.x - p.pos.x) * p.right.x + (foe.pos.z - p.pos.z) * p.right.z
            if (lateral * p.handSide > 0.15f) p.handSide = -p.handSide
            return
        }
        val hx = Court.HOOP_X - p.pos.x
        val hz = Court.HOOP_Z - p.pos.z
        val d = sqrt(hx * hx + hz * hz)
        if (d < 0.5f) return
        val lateral = (p.vel.x * -hz + p.vel.z * hx) / d
        if (lateral * p.handSide < -HAND_SWITCH_SPEED) p.handSide = -p.handSide
    }

    /** Interpola hacia [ideal] rodeando el cuerpo por delante si el camino lo atraviesa. */
    private fun placeAround(p: Player, s: Float, y: Float) {
        var ox = MathUtils.lerp(startOffset.x, ideal.x, s)
        var oz = MathUtils.lerp(startOffset.z, ideal.z, s)
        val radial = sqrt(ox * ox + oz * oz)
        if (radial < BODY_CLEARANCE) {
            // Entra gradual: un rebote atrapado sobre la cabeza no salta de golpe hacia delante.
            val push = (BODY_CLEARANCE - radial) * MathUtils.clamp(s * 3f, 0f, 1f)
            ox += p.forward.x * push
            oz += p.forward.z * push
        }
        ball.pos.set(p.pos.x + ox, (p.pos.y + y).coerceAtLeast(Court.R_BALL), p.pos.z + oz)
    }

    /** Suelta el balón hacia abajo con spin de rodadura para no frenarse al botar. */
    private fun pushDown(p: Player) {
        val vx = p.vel.x + 0.5f * p.accel.x * RETURN_TIME
        val vz = p.vel.z + 0.5f * p.accel.z * RETURN_TIME
        ball.vel.set(vx, -pushSpeed(p), vz)
        ball.omega.set(vz, 0f, -vx).scl(1f / Court.R_BALL)
        hitsAtPush = world.floorHits
        stateTime = 0f
        state = BallState.BOUNCE
    }

    /** Efecto del bote: si el botador frena o gira, el balón se curva hacia donde estará su mano en vez de irse lejos. */
    private fun steer(dt: Float, p: Player) {
        val left = max(RETURN_TIME - stateTime, 0.06f)
        dribbleOffset(p, ideal)
        val ax = (p.pos.x + ideal.x - ball.pos.x) / left + p.vel.x - ball.vel.x
        val az = (p.pos.z + ideal.z - ball.pos.z) / left + p.vel.z - ball.vel.z
        val a = sqrt(ax * ax + az * az)
        if (a < 1e-4f) return
        val k = minOf(1f, STEER * dt / a)
        ball.vel.x += ax * k
        ball.vel.z += az * k
    }

    private fun stepBounce(dt: Float, p: Player) {
        val hits = world.floorHits - hitsAtPush
        if (hits >= 2) {
            release()
            return
        }
        if (p.grounded) steer(dt, p)
        val catchHeight = pushHeight(p) - 0.03f
        if (hits == 1 && p.grounded && ball.pos.y >= catchHeight) {
            val dx = ball.pos.x - p.pos.x
            val dz = ball.pos.z - p.pos.z
            if (dx * dx + dz * dz < HAND_REACH * HAND_REACH) enterHand() else release()
        }
    }

    private fun stepCross(dt: Float, p: Player) {
        previous.set(ball.pos)
        val u = MathUtils.clamp(stateTime / p.dribble.time, 0f, 1f)
        if (p.dribble != Dribble.CROSSOVER_FRONT) {
            carry(p, u)
            ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
            if (u >= 1f) enterHand()
            return
        }
        dribbleOffset(p, ideal)
        val y = MathUtils.lerp(startOffset.y, 0.62f, u) - 0.28f * sin(MathUtils.PI * u)
        placeAround(p, u * u * (3f - 2f * u), y)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
        if (u >= 1f) enterHand()
    }

    /** Entre las piernas, por la espalda o pegado al cuerpo en el giro: camino en el marco del jugador, que puede rotar. */
    private fun carry(p: Player, u: Float) {
        dribbleOffset(p, ideal)
        val endRight = ideal.dot(p.right)
        val endFront = ideal.dot(p.forward)
        val s = u * u * (3f - 2f * u)
        val arch = 4f * s * (1f - s)
        val right: Float
        val front: Float
        val y: Float
        when (p.dribble) {
            Dribble.BETWEEN_THE_LEGS -> {
                right = MathUtils.lerp(startLocal.x, endRight, s)
                front = MathUtils.lerp(startLocal.z, endFront, s) * (1f - arch) - 0.02f * arch
                // Bota justo debajo de la cadera.
                y = MathUtils.lerp(MathUtils.lerp(startLocal.y, 0.62f, s), Court.R_BALL + 0.02f, sqrt(arch).let { it * it * it })
            }
            Dribble.BEHIND_THE_BACK -> {
                right = MathUtils.lerp(startLocal.x, endRight, s)
                front = MathUtils.lerp(startLocal.z, endFront, s) * (1f - arch) - 0.36f * arch
                y = MathUtils.lerp(startLocal.y, 0.68f, minOf(s * 3f, 1f)) - 0.08f * arch
            }
            Dribble.SHAMMGOD -> {
                // Un bote largo hacia fuera y otro bote violento de vuelta por delante del cuerpo.
                val out = if (startLocal.x >= 0f) 1f else -1f
                val split = Player.SHAMMGOD_YANK / p.dribble.time
                if (u < split) {
                    val k = u / split
                    val e = k * (2f - k)
                    right = MathUtils.lerp(startLocal.x, SHAMMGOD_OUT * out, e)
                    front = MathUtils.lerp(startLocal.z, SHAMMGOD_FRONT, e)
                    y = MathUtils.lerp(startLocal.y, SHAMMGOD_UP, e) - 0.16f * sin(MathUtils.PI * k)
                } else {
                    val k = (u - split) / (1f - split)
                    val e = k * k * (3f - 2f * k)
                    right = MathUtils.lerp(SHAMMGOD_OUT * out, endRight, e)
                    front = MathUtils.lerp(SHAMMGOD_FRONT, endFront, e)
                    y = MathUtils.lerp(SHAMMGOD_UP, 0.62f, e) - 0.14f * sin(MathUtils.PI * k)
                }
            }
            else -> {
                right = MathUtils.lerp(startLocal.x, 0.30f * p.handSide, minOf(s * 3f, 1f))
                front = MathUtils.lerp(startLocal.z, 0.24f, minOf(s * 3f, 1f))
                y = MathUtils.lerp(startLocal.y, 0.84f, minOf(s * 3f, 1f))
            }
        }
        offset.setZero().mulAdd(p.right, right).mulAdd(p.forward, front)
        // Si venía de muy arriba baja a la velocidad de un brazo, no de golpe.
        val floor = max(Court.R_BALL, previous.y - CARRY_DROP * Court.DT)
        ball.pos.set(p.pos.x + offset.x, (p.pos.y + y).coerceAtLeast(floor), p.pos.z + offset.z)
    }

    /** Bajo el aro el brazo rodea el hierro: nunca suelta el balón desde dentro del cilindro. */
    private fun clearRim(p: Player) {
        if (p.grounded || !p.shooting || p.move == Move.DUNK) return
        val x = p.pos.x + ideal.x - Court.HOOP_X
        val z = p.pos.z + ideal.z - Court.HOOP_Z
        val r = sqrt(x * x + z * z)
        if (r >= RIM_CLEARANCE) return
        val k = if (r > 1e-3f) RIM_CLEARANCE / r - 1f else 0f
        ideal.x += x * k
        ideal.z += if (r > 1e-3f) z * k else RIM_CLEARANCE
    }

    companion object {
        private const val STEER = 26f
        private const val SHAMMGOD_OUT = 0.50f
        private const val SHAMMGOD_FRONT = 0.58f
        private const val SHAMMGOD_UP = 0.46f
        const val PUMP_TIME = 0.30f
        const val ABSORB_TIME = 0.28f
        private const val PIVOT_SPEED = 0.9f
        const val RELEASE_HEIGHT = 2.28f
        private const val DUNK_HEIGHT = 2.44f
        private const val DUNK_ARM_SWING = 3.4f
        private const val CLUTCH_RELEASE_HEIGHT = 2.24f
        private const val HAND_SWITCH_SPEED = 1.6f
        private const val SIDE_OFFSET = 0.40f
        private const val FRONT_OFFSET = 0.24f
        private const val LAYUP_HEIGHT = 2.42f
        private const val HOOK_HEIGHT = 2.46f
        private const val SHIELD_RATE = 7f
        private const val CARRY_DROP = 9f
        private const val RIM_CLEARANCE = 0.52f
        private const val HAND_SPEED = 7f
        private const val GESTURE_SPEED = 13f
        private const val RETURN_TIME = 0.33f
        private const val HAND_REACH = 1.30f
        private const val BODY_CLEARANCE = 0.36f
    }
}
