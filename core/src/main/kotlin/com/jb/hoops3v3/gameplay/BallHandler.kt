package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.BallMode
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class BallState {
    /** Agarrado: triple amenaza, saque, carga del tiro o rebote asegurado. */
    HELD,

    /** La palma de bote lo recibe en la cresta y lo empuja. */
    HAND,

    /** Bote libre entre el empuje y el regreso a la palma. */
    BOUNCE,

    /** Pase, tiro o balón suelto. */
    LOOSE
}

/** Manera de botar. La elige la situación en cada bote; la animación solo la muestra. */
enum class DribbleStyle(
    /** Altura de la palma, empuje hacia el suelo y lo que el balón descansa en la mano. */
    val height: Float, val push: Float, val rest: Float
) {
    /** Parado midiendo al defensor. */
    SIZE_UP(0.94f, 4.6f, 0.070f),

    /** En carrera: a la cintura y un paso por delante. */
    CRUISE(0.86f, 4.7f, 0.054f),

    /** Atacando la pintura o a un defensor encima: a la rodilla y con violencia. */
    LOW(0.62f, 6.0f, 0.050f),

    /** Corto y al otro lado del cuerpo. */
    PROTECT(0.62f, 5.0f, 0.055f)
}

/**
 * Quién tiene el balón. Con la mano encima lo lleva ella ([BallMode.HELD_IN_HAND]); en cuanto lo empuja, lo pasa, lo tira o
 * lo pierde manda solo [TrueBallPhysics240Hz]: aquí nunca se escribe la posición de un balón libre.
 */
class BallHandler(private val world: TrueBallPhysics240Hz) {
    var state = BallState.LOOSE
        private set
    var owner: Player? = null
        private set
    var looseTime = 0f
        private set

    /** Segundos desde que el dueño actual tiene el balón. */
    var heldClock = 0f
        private set

    val dribbling: Boolean get() = state == BallState.HAND || state == BallState.BOUNCE

    /** Momentos en que una mano rival puede tocar el balón. */
    val exposed: Boolean get() = state == BallState.BOUNCE

    private val ball get() = world.ball
    private val offset = Vector3()
    private val handVel = Vector3()
    private val ideal = Vector3()
    private val previous = Vector3()

    // Recorrido de la palma: cúbica desde donde recibió el balón hasta donde lo suelta, con sus dos velocidades.
    private val from = Vector3()
    private val fromVel = Vector3()
    private val to = Vector3()
    private val toVel = Vector3()
    private val shift = Vector3()
    private var stroke = 0.07f
    private var stateTime = 0f
    private var hitsAtPush = 0

    var style = DribbleStyle.CRUISE
        private set

    /** Sitio del bote respecto a los pies: se desliza de un estilo a otro. */
    private var side = SIDE_OFFSET
    private var front = FRONT_OFFSET
    private var jitter = 0x2F6E2B1

    /** Botes empujados desde el inicio (telemetría de las pruebas). */
    var pounds = 0
        private set

    /** Lado por el que tiene al defensor: +1 a la derecha. */
    private var threat = 1f

    /** Una finta espera a que el balón llegue a la palma para lanzarlo a la otra mano. */
    private var armed = false

    /** El balón va por el aire de una mano a otra en mitad de una finta. */
    var switching = false
        private set

    /** Punto ideal del balón al costado de la mano que bota, relativo a los pies. */
    fun dribbleOffset(p: Player, out: Vector3): Vector3 =
        out.setZero().mulAdd(p.right, side * p.handSide).mulAdd(p.forward, front)

    /** 0 parado, 1 en carrera a tope. */
    private fun pace(p: Player) = MathUtils.clamp(p.speed / Player.BALL_SPEED, 0f, 1f)

    /** Azar propio del bote, de -1 a 1: la simulación sigue siendo determinista. */
    private fun vary(): Float {
        jitter = jitter xor (jitter shl 13)
        jitter = jitter xor (jitter ushr 17)
        jitter = jitter xor (jitter shl 5)
        return (jitter ushr 8) / 8388608f - 1f
    }

    private fun read(p: Player, foe: Player?) {
        val gap = if (foe != null && foe.active) foe.distanceTo(p) else 9f
        style = when {
            p.move == Move.HESI -> DribbleStyle.SIZE_UP
            p.input.body || p.shield -> DribbleStyle.PROTECT
            attacking(p, foe, gap) -> DribbleStyle.LOW
            p.speed > (if (style == DribbleStyle.SIZE_UP) 0.75f else 0.45f) -> DribbleStyle.CRUISE
            else -> DribbleStyle.SIZE_UP
        }
    }

    /** Entra en la pintura o encara a un defensor a menos de 1.8 m. */
    private fun attacking(p: Player, foe: Player?, gap: Float): Boolean {
        val more = if (style == DribbleStyle.LOW) 1f else 0f
        val v = p.speed
        if (v < 1.1f - 0.4f * more) return false
        if (p.hoopDistance < PAINT + 0.5f * more && p.attackingRim()) return true
        if (foe == null || gap > PRESSURE + 0.25f * more) return false
        return (foe.pos.x - p.pos.x) * p.vel.x + (foe.pos.z - p.pos.z) * p.vel.z > 0.25f * gap * v
    }

    private fun enter(next: BallState) {
        state = next
        stateTime = 0f
        world.mode = if (next == BallState.HELD || next == BallState.HAND) BallMode.HELD_IN_HAND else BallMode.SIMULATED_240HZ
    }

    /** Saque: el juego está parado, los seis vuelven a su sitio y el sacador ya tiene el balón en las manos. */
    fun give(p: Player) {
        ball.pos.set(p.pos).mulAdd(p.forward, 0.34f).add(0f, 1.15f, 0f)
        ball.prevPos.set(ball.pos)
        ball.vel.setZero()
        ball.omega.setZero()
        secure(p)
    }

    /** Segundos que el receptor de un pase tarda en amortiguarlo antes de poder botar. */
    private var absorb = 0f

    /** Las manos se cierran sobre el balón donde esté; si llega de un pase, primero lo amortiguan. */
    fun secure(p: Player, passed: Boolean = false) {
        absorb = if (passed) ABSORB_TIME else 0f
        dead = false
        heldClock = 0f
        owner = p
        p.hasDribbled = false
        hold()
    }

    /** Entrega en mano: el nuevo dueño sale botando sin perder la carrera. */
    fun handTo(p: Player) {
        heldClock = 0f
        dead = false
        owner = p
        p.hasDribbled = false
        enterHand()
    }

    fun hold() {
        val p = owner ?: return
        settle(p)
        enter(BallState.HELD)
        offset.set(ball.pos).sub(p.pos)
        // La inercia que traía el balón la frenan los brazos, no desaparece.
        handVel.set(ball.vel).sub(p.vel).limit(CUSHION)
    }

    private fun settle(p: Player) {
        armed = false
        switching = false
        p.armed = true
    }

    /** El dueño ya botó y ha recogido el balón a dos manos: no puede volver a botar. */
    private var dead = false

    /** Bote muerto: pivota protegiéndolo hasta que pase o tire. */
    val pivoting: Boolean get() = state == BallState.HELD && dead

    /** Deja de botar y lo agarra. Solo cuenta si ya había botado. */
    fun pickUp() {
        val p = owner ?: return
        if (state != BallState.HELD) hold()
        dead = p.hasDribbled
    }

    /** Termina un gesto que no llegó a ser nada: sigue botando si iba en marcha. */
    fun resume() {
        val p = owner ?: return
        if (p.hasDribbled && p.speed > PIVOT_SPEED) enterHand()
    }

    /** Finta con cambio de mano o paso atrás: el cuerpo empieza a engañar ya y el quiebre sale con el balón en la palma. */
    fun cross() {
        val p = owner ?: return
        if (dead) return
        if (state == BallState.HELD) enterHand()
        armed = true
        switching = false
        p.armed = false
        // Si la palma ya lo estaba empujando, lo retiene hasta el quiebre.
        if (state == BallState.HAND) carry(p)
    }

    /** La palma toma el balón desde donde esté y empieza a botarlo. */
    fun enterHand() {
        val p = owner ?: return
        if (dead) return
        p.hasDribbled = true
        catchBall(p, fresh = true)
    }

    fun release() {
        owner?.let {
            settle(it)
            world.bodies[it.index].immunity = TrueBallPhysics240Hz.THROWER_GRACE
        }
        owner = null
        dead = false
        enter(BallState.LOOSE)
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
        read(p, foe)
        if (foe != null) threat = if ((foe.pos.x - p.pos.x) * p.right.x + (foe.pos.z - p.pos.z) * p.right.z >= 0f) 1f else -1f
        place(dt, p)
        when (state) {
            BallState.HELD -> stepHeld(dt, p)
            BallState.HAND -> stepHand(dt, p, foe)
            BallState.BOUNCE -> stepBounce(p)
            BallState.LOOSE -> Unit
        }
        if (armed && !p.feinting) settle(p)
    }

    private fun place(dt: Float, p: Player) {
        val run = pace(p)
        val x: Float
        val z: Float
        when (style) {
            DribbleStyle.SIZE_UP -> { x = SIDE_OFFSET; z = FRONT_OFFSET }
            // Un paso por delante: el balón espera a la zancada.
            DribbleStyle.CRUISE -> { x = 0.38f; z = 0.27f + 0.15f * run * max(p.vel.dot(p.forward) / max(p.speed, 0.1f), 0f) }
            DribbleStyle.LOW -> { x = 0.36f; z = 0.27f }
            // De espaldas al defensor el balón va delante; con él al costado, detrás de la cadera.
            DribbleStyle.PROTECT -> if (p.input.body) { x = 0.36f; z = 0.24f } else { x = 0.42f; z = -0.02f }
        }
        side += MathUtils.clamp(x - side, -OFFSET_RATE * dt, OFFSET_RATE * dt)
        front += MathUtils.clamp(z - front, -OFFSET_RATE * dt, OFFSET_RATE * dt)
    }

    // ---------------------------------------------------------------- en la mano

    private fun stepHeld(dt: Float, p: Player) {
        val moving = p.input.moveX * p.input.moveX + p.input.moveZ * p.input.moveZ > 0.01f
        if (!dead && p.move == Move.NONE && p.balanced && heldClock >= absorb && p.chin <= CHIN_FREE && (moving || p.input.body)) {
            enterHand()
            return
        }
        previous.set(ball.pos)
        // Triple amenaza: balón a la cadera del lado bueno.
        var height = 1.02f
        var front = 0.34f
        var side = 0.17f * p.handSide
        var rate = 26f
        when (p.move) {
            Move.GATHER, Move.PUMP_FAKE -> {
                // Mismo gesto en finta y tiro: solo el despegue los distingue.
                height = if (p.move == Move.PUMP_FAKE && p.moveTime > PUMP_TIME * 0.6f) 1.35f else 1.88f
                front = 0.28f
                // En el euro-step el balón pasa alto por encima del defensor, al lado por el que se sale.
                side = if (p.euro) -0.24f * p.euroSide else 0.10f
                rate = 25f
            }
            Move.JUMP_SHOT -> {
                height = RELEASE_HEIGHT
                front = 0.26f
                side = 0.10f
                rate = 32f
            }
            Move.DUNK -> if (p.signature.dunk && p.airTime < p.apexTime) {
                showcase(p)
                height = ideal.y
                front = ideal.z
                side = ideal.x
                rate = 38f
            } else {
                height = DUNK_HEIGHT
                // Pasado el ápice el brazo sigue de largo: soltar tarde estrella el balón contra el aro.
                front = p.armReach + max(0f, p.airTime - p.apexTime) * DUNK_ARM_SWING
                side = 0f
                rate = 30f
            }
            Move.CLUTCH -> {
                // Retracción: abajo y al costado, fuera del alcance del taponador; luego muñeca.
                val jelly = p.signature == Signature.LAYUP_JELLY_360
                val tucked = p.airTime < p.optimalAir - if (jelly) 0.22f else 0.17f
                height = if (tucked) (if (jelly) 1.38f else 1.22f) else CLUTCH_RELEASE_HEIGHT
                front = if (tucked) 0.24f else 0.30f
                // Junto al aro el brazo se estira para soltar por el costado.
                side = (if (tucked) 0.26f else if (p.hoopDistance < 1.1f && !jelly) 0.58f else 0.34f) * p.clutchSide
                rate = if (jelly) 27f else 36f
            }
            Move.LAYUP -> {
                // Sube con una mano, del costado a lo más alto.
                height = LAYUP_HEIGHT
                front = 0.32f
                side = 0.12f * p.handSide
                rate = 22f
            }
            Move.HOOK -> {
                height = HOOK_HEIGHT
                front = 0.06f
                side = 0.32f * p.handSide
                rate = 28f
            }
            Move.PASS -> {
                height = 1.32f
                front = 0.46f
                side = 0f
                rate = 40f
            }
            Move.HANDOFF -> {
                height = 1.02f
                front = 0.40f
                side = 0.34f * p.handSide
                rate = 23f
            }
            Move.LOB -> {
                height = 1.95f
                front = 0.36f
                rate = 36f
            }
            Move.JAB -> side = 0.26f * p.jabSide
            Move.DROP_STEP -> {
                height = 1.12f
                front = 0.32f
                side = 0.12f * p.handSide
            }
            else -> when {
                // Rebote cazado: baja bajo el mentón, pegado al pecho.
                p.chin > 0f -> {
                    height = if (p.grounded || p.vel.y < 0f) CHIN_HEIGHT else 1.9f
                    front = 0.27f
                    side = 0f
                    rate = 20f
                }
                !p.grounded -> height = 1.9f
                p.pivoting -> {
                    // Lo pasea de arriba abajo por el lado contrario al defensor.
                    side = -0.24f * threat
                    height = 1.18f + 0.34f * MathUtils.sin(stateTime * PIVOT_SWEEP)
                    front = 0.36f
                    rate = 15f
                }
                // Aún puede botar: lo tiene a un costado de la cadera.
                p.hasDribbled -> {
                    side = 0.20f * p.handSide
                    height = 0.98f
                    front = 0.34f
                }
            }
        }
        ideal.setZero().mulAdd(p.forward, front).mulAdd(p.right, side)
        ideal.y = height
        clearRim(p)
        if (p.twirl != 0f) {
            // El balón gira con el cuerpo que lo abraza: el muelle solo corrige lo demás.
            offset.rotateRad(Vector3.Y, p.twirl)
            handVel.rotateRad(Vector3.Y, p.twirl)
        }
        // Los brazos son un muelle con amortiguamiento crítico: el balón pesa, frena y arranca, nunca salta.
        val limit = if (p.move == Move.NONE) HAND_SPEED else GESTURE_SPEED
        val x = 1f / (1f + 2f * rate * dt + rate * rate * dt * dt)
        handVel.mulAdd(ideal, rate * rate * dt).mulAdd(offset, -rate * rate * dt).scl(x).limit(limit)
        offset.mulAdd(handVel, dt)
        ball.pos.set(p.pos).add(offset)
        if (ball.pos.y < Court.R_BALL) ball.pos.y = Court.R_BALL
        world.keepOffBackboard()
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
    }

    /** Recorrido del balón en los mates de autor, en [ideal]: x al costado derecho, y de altura, z por delante. */
    private fun showcase(p: Player) {
        // El brazo llega con unas centésimas de retraso: se le manda ya adónde tiene que estar.
        val u = MathUtils.clamp((p.airTime + SHOW_LEAD) / p.apexTime, 0f, 1f)
        val hand = p.handSide
        when (p.signature) {
            Signature.DUNK_360_SPIN -> {
                // Recogido contra el pecho mientras gira y arriba al abrirse.
                val k = MathUtils.clamp((u - 0.56f) / 0.38f, 0f, 1f).let { it * it * (3f - 2f * it) }
                ideal.set(MathUtils.lerp(0.02f, 0.10f, k) * hand, MathUtils.lerp(1.40f, DUNK_HEIGHT, k), MathUtils.lerp(0.30f, p.armReach, k))
            }
            Signature.DUNK_WINDMILL_EXTREME -> {
                // Círculo entero en el plano del costado: baja por delante, pasa junto a la cadera, sube por detrás y remata.
                val s = 0.30f * u + 0.70f * u * u * (3f - 2f * u)
                val angle = MathUtils.lerp(WINDMILL_FROM, WINDMILL_TO, s)
                val r = if (s < 0.7f) MathUtils.lerp(0.48f, 0.60f, s / 0.7f) else MathUtils.lerp(0.60f, 1.02f, (s - 0.7f) / 0.3f)
                // Por detrás del hombro el brazo se abre: ahí no llega más allá.
                val back = max(0f, -cos(angle))
                ideal.set((MathUtils.lerp(0.20f, 0.40f, sin(MathUtils.PI * s)) + 0.06f * back) * hand, WINDMILL_HEIGHT + r * sin(angle), r * cos(angle) * (1f - 0.42f * back))
            }
            else -> {
                // Póster: el balón, armado atrás y arriba con una sola mano, cae por encima del que está debajo.
                val k = MathUtils.clamp((u - 0.62f) / 0.36f, 0f, 1f).let { it * it * (3f - 2f * it) }
                val load = MathUtils.clamp(u / 0.40f, 0f, 1f)
                ideal.set(MathUtils.lerp(0.26f, 0.08f, k) * hand, MathUtils.lerp(MathUtils.lerp(1.85f, 2.18f, load), DUNK_HEIGHT, k), MathUtils.lerp(MathUtils.lerp(0.24f, -0.10f, load), p.armReach, k))
            }
        }
    }

    /**
     * La palma recibe el balón con la velocidad que trae. En un bote normal lo frena, lo acompaña un instante y lo empuja;
     * recién cogido de las dos manos ([fresh]) antes lo lleva a su costado.
     */
    private fun catchBall(p: Player, fresh: Boolean) {
        enter(BallState.HAND)
        from.set(ball.pos).sub(p.pos)
        fromVel.set(ball.vel).sub(p.vel)
        if (fresh) fromVel.limit(CUSHION)
        switching = false
        if (armed) {
            carry(p)
            return
        }
        stroke = style.rest * (1f + CADENCE_SWING * vary())
        val push = style.push * (1f + 0.08f * vary())
        val far = from.y > style.height + 0.30f || from.y < 0.40f || sqrt(from.x * from.x + from.z * from.z) < CLOSE_BODY
        if (!fresh && !far) {
            // Frenada y empuje seguidos, con aceleración constante: la mano cede unos centímetros y baja con él.
            to.y = from.y + 0.5f * (fromVel.y - push) * stroke
            aimPush(p, push, style.height)
        } else {
            dribbleOffset(p, to)
            to.y = style.height - 0.12f
            stroke = max(max(stroke, 0.07f), to.dst(from) / CARRY_SPEED)
            val x = to.x
            val z = to.z
            aimPush(p, push, style.height)
            to.x = x
            to.z = z
        }
    }

    /** Finta: la palma se queda el balón y lo lleva al punto desde el que lo cruzará. */
    private fun carry(p: Player) {
        from.set(ball.pos).sub(p.pos)
        fromVel.set(ball.vel).sub(p.vel)
        stateTime = 0f
        val d = p.dribble
        armPoint(p, d, p.handSide, to)
        // En la de autor el brazo se estira del todo: se le ve ofrecer el balón.
        if (p.signature == Signature.SHAMMGOD_BREAK) to.mulAdd(p.right, 0.10f * p.handSide).mulAdd(p.forward, 0.08f)
        toVel.set(0f, 0f, 0f)
        stroke = max((loadOf(d) - p.feint) * d.time / p.pace, to.dst(from) / CARRY_SPEED).coerceIn(0.05f, 0.26f)
    }

    /** Sitio del balón antes de cruzar ([hand]: la mano que lo tiene) y, reflejado, donde lo espera la otra. */
    private fun armPoint(p: Player, d: Dribble, hand: Float, out: Vector3) {
        val x: Float
        val z: Float
        var y = 0.60f
        when (d) {
            // Entre las piernas: justo bajo la cadera. Por la espalda: por detrás de ella.
            Dribble.BETWEEN_THE_LEGS -> { x = 0.38f; z = 0.05f }
            Dribble.BEHIND_THE_BACK -> { x = 0.38f; z = -0.30f; y = 0.68f }
            Dribble.SHAMMGOD -> { x = 0.38f; z = 0.36f }
            Dribble.STEP_BACK, Dribble.HESI_PULL -> { x = side; z = front; y = 0.72f }
            Dribble.CROSSOVER_FRONT -> { x = 0.44f; z = 0.36f }
        }
        out.setZero().mulAdd(p.right, x * hand).mulAdd(p.forward, z)
        out.y = y
    }

    private fun stepHand(dt: Float, p: Player, foe: Player?) {
        if (stateTime <= dt * 1.5f && !armed) chooseHand(p, foe)
        // Un paso es de la mano o del motor, nunca de los dos: lo suelta donde lo dejó en el anterior.
        if (stateTime - dt >= stroke) {
            if (!armed) {
                launch(p)
                return
            }
            p.armed = true
            if (p.feint >= loadOf(p.dribble) - 1e-3f) {
                crossOver(p)
                return
            }
        }
        previous.set(ball.pos)
        val u = MathUtils.clamp(stateTime / stroke, 0f, 1f)
        val u2 = u * u
        val u3 = u2 * u
        shift.set(from).scl(2f * u3 - 3f * u2 + 1f).mulAdd(fromVel, (u3 - 2f * u2 + u) * stroke)
            .mulAdd(to, 3f * u2 - 2f * u3).mulAdd(toVel, (u3 - u2) * stroke)
        // Rodea el cuerpo: un balón que venía por encima de la cabeza baja por delante.
        val radial = sqrt(shift.x * shift.x + shift.z * shift.z)
        if (radial < CLOSE_BODY && !armed) shift.mulAdd(p.right, (CLOSE_BODY - radial) * p.handSide * 16f * u2 * (1f - u) * (1f - u))
        ball.pos.set(p.pos).add(shift)
        ball.pos.y = max(ball.pos.y, Court.R_BALL)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
    }

    /** Protegiendo, la mano lejana al defensor; en marcha, la del lado hacia el que se ataca. */
    private fun chooseHand(p: Player, foe: Player?) {
        val before = p.handSide
        if (style == DribbleStyle.PROTECT && foe != null) {
            val lateral = (foe.pos.x - p.pos.x) * p.right.x + (foe.pos.z - p.pos.z) * p.right.z
            if (lateral * p.handSide > 0.15f) p.handSide = -p.handSide
        } else {
            val hx = Court.HOOP_X - p.pos.x
            val hz = Court.HOOP_Z - p.pos.z
            val d = sqrt(hx * hx + hz * hz)
            if (d < 0.5f) return
            val lateral = (p.vel.x * -hz + p.vel.z * hx) / d
            if (lateral * p.handSide < -HAND_SWITCH_SPEED) p.handSide = -p.handSide
        }
        if (p.handSide != before) aimPush(p, -toVel.y, style.height, moved = false)
    }

    // ---------------------------------------------------------------- empuje

    /** Segundos que un balón empujado hacia abajo a [push] desde [y] tarda en botar y volver a subir a [height]. */
    private fun flight(y: Float, push: Float, height: Float): Float {
        val g = Court.GRAVITY
        val hit = sqrt(push * push + 2f * g * max(y - Court.R_BALL, 0f))
        val up = TrueBallPhysics240Hz.FLOOR_E * hit
        val left = up * up - 2f * g * (height - Court.R_BALL)
        return (hit - push) / g + if (left > 0f) (up - sqrt(left)) / g else up / g
    }

    /**
     * Velocidad de salida relativa al jugador con la que el balón, solo, vuelve al costado de la mano: 1.05 veces la carrera
     * más el adelanto que pide lo que el cuerpo va a hacer mientras tanto. Con [moved], fija también dónde se suelta.
     */
    private fun aimPush(p: Player, push: Float, height: Float, moved: Boolean = true) {
        val time = flight(to.y, push, height - 0.04f)
        dribbleOffset(p, ideal).rotateRad(Vector3.Y, p.turning * time)
        // Cambio de lado en marcha: el balón rodea el cuerpo por delante, no lo atraviesa.
        if (from.x * p.right.x * p.handSide + from.z * p.right.z * p.handSide < -0.1f) ideal.mulAdd(p.forward, 0.26f)
        dodge(p, time)
        p.predict(time, shift)
        val vx: Float
        val vz: Float
        if (moved) {
            vx = (ideal.x + shift.x - from.x - 0.5f * fromVel.x * stroke) / (time + 0.5f * stroke)
            vz = (ideal.z + shift.z - from.z - 0.5f * fromVel.z * stroke) / (time + 0.5f * stroke)
            to.x = from.x + 0.5f * (fromVel.x + vx) * stroke
            to.z = from.z + 0.5f * (fromVel.z + vz) * stroke
        } else {
            vx = (ideal.x + shift.x - to.x) / time
            vz = (ideal.z + shift.z - to.z) / time
        }
        toVel.set(vx, -push, vz)
    }

    /** Aparta el punto de recogida [ideal] de cualquier cuerpo que vaya a estar encima: nadie bota contra el defensor. */
    private fun dodge(p: Player, time: Float) {
        for (b in world.bodies.indices) {
            val body = world.bodies[b]
            if (b == p.index || !body.active) continue
            // El rival es el que se ve ahora; lo que vaya a hacer, solo a medias.
            val x = body.foot.x - p.pos.x + (body.vel.x - p.vel.x) * time * 0.5f
            val z = body.foot.z - p.pos.z + (body.vel.z - p.vel.z) * time * 0.5f
            val dx = ideal.x - x
            val dz = ideal.z - z
            val d = sqrt(dx * dx + dz * dz)
            if (d >= DODGE || d < 1e-3f) continue
            ideal.add(dx / d * (DODGE - d), 0f, dz / d * (DODGE - d))
        }
        val far = sqrt(ideal.x * ideal.x + ideal.z * ideal.z)
        if (far > DODGE_REACH) ideal.scl(DODGE_REACH / far)
    }

    /** Suelta el balón: desde aquí es del motor. Sale rodando sobre su propio giro para que el suelo no lo frene. */
    private fun launch(p: Player) {
        // Última corrección con lo que el cuerpo hace de verdad en este instante.
        val push = if (toVel.y < -1f) -toVel.y else style.push
        to.set(ball.pos).sub(p.pos)
        aimPush(p, push, style.height, moved = false)
        ball.vel.set(p.vel.x, -push, p.vel.z).add(toVel.x, 0f, toVel.z)
        sail(p)
    }

    private fun sail(p: Player) {
        pounds++
        ball.omega.set(ball.vel.z, 0f, -ball.vel.x).scl(1f / Court.R_BALL)
        // El giro de muñeca al empujar.
        ball.omega.y = WRIST_SPIN * p.handSide
        hitsAtPush = world.floorHits
        world.bodies[p.index].immunity = TrueBallPhysics240Hz.THROWER_GRACE
        enter(BallState.BOUNCE)
    }

    private fun loadOf(d: Dribble) = if (d == Dribble.SHAMMGOD) Player.SHAMMGOD_LOAD else Dribble.LOAD

    /** Quiebre: la mano vieja estrella el balón contra el suelo hacia donde estará la nueva. */
    private fun crossOver(p: Player) {
        val d = p.dribble
        armed = false
        to.set(ball.pos).sub(p.pos)
        val push = if (d == Dribble.SHAMMGOD) 4.6f else 5.2f
        val time = flight(to.y, push, 0.56f)
        when (d) {
            // Se escapa hacia delante; la otra mano irá a por él.
            Dribble.SHAMMGOD -> {
                ideal.setZero().mulAdd(p.right, 0.10f * p.handSide).mulAdd(p.forward, 0.52f)
                p.handSide = -p.handSide
            }
            Dribble.STEP_BACK, Dribble.HESI_PULL -> dribbleOffset(p, ideal)
            else -> {
                p.handSide = -p.handSide
                armPoint(p, d, p.handSide, ideal)
            }
        }
        p.predict(time, shift)
        ball.vel.set(p.vel).add((ideal.x + shift.x - to.x) / time, 0f, (ideal.z + shift.z - to.z) / time)
        ball.vel.y = -push
        switching = d != Dribble.STEP_BACK && d != Dribble.HESI_PULL
        sail(p)
    }

    /**
     * Bote libre: solo se mira. La palma lo recoge cuando sube y le llega; si se escapa del brazo o bota dos veces fuera de
     * alcance, es un balón suelto.
     */
    private fun stepBounce(p: Player) {
        val hits = world.floorHits - hitsAtPush
        if (hits == 0) return
        val dx = ball.pos.x - p.pos.x
        val dz = ball.pos.z - p.pos.z
        val radial = sqrt(dx * dx + dz * dz)
        if (hits >= 3 || radial > LOST_RANGE || hits >= 2 && radial > ARM_RANGE) {
            release()
            return
        }
        if (!p.grounded) return
        val rising = ball.vel.y > 0f
        val height = if (armed || p.move == Move.CROSSOVER) CROSS_HEIGHT else style.height
        // Sube hasta la palma o se queda sin fuerza cerca de ella: la mano baja a por él.
        val ready = if (rising) ball.pos.y >= height - 0.04f || ball.vel.y < APEX_SPEED && ball.pos.y > 0.34f else ball.pos.y > 0.34f
        if (!ready || palmGap(radial, height) > CATCH_REACH) return
        val lateral = dx * p.right.x + dz * p.right.z
        // Lo coge la mano que le queda cerca: ningún brazo cruza el cuerpo.
        if (lateral * p.handSide < -0.18f && !switching && p.move != Move.CROSSOVER) p.handSide = -p.handSide
        catchBall(p, fresh = false)
    }

    /** Del balón a la palma, que lo busca a cualquier lado del cuerpo dentro de lo que da el brazo. */
    private fun palmGap(radial: Float, height: Float): Float {
        val out = max(radial - ARM_STRETCH, 0f)
        val up = max(abs(ball.pos.y - height) - CROUCH, 0f)
        return sqrt(out * out + up * up)
    }

    /**
     * Con el balón en el aire no se puede cortar más deprisa de lo que el brazo lo alcanza: le deja a [p] dónde quedará el
     * balón respecto a él al subir, y cuánto falta.
     */
    fun tether(p: Player) {
        p.tetherTime = 0f
        if (state != BallState.BOUNCE || owner !== p) return
        val h = if (p.move == Move.CROSSOVER) CROSS_HEIGHT else style.height - 0.04f
        val vy = ball.vel.y
        val time = if (world.floorHits == hitsAtPush) flight(ball.pos.y, -vy, h) else {
            val left = vy * vy - 2f * Court.GRAVITY * (h - ball.pos.y)
            (if (left > 0f && vy > 0f) vy - sqrt(left) else vy) / Court.GRAVITY
        }
        if (time <= 0.02f) return
        p.tetherTime = time
        p.tether.set(ball.pos).sub(p.pos).mulAdd(shift.set(ball.vel).sub(p.vel), time)
        p.tether.y = 0f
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
        const val PUMP_TIME = 0.46f

        /** Balón bajo el mentón tras un rebote, y desde cuándo se puede arrancar a botar. */
        const val CHIN_TIME = 0.50f
        private const val CHIN_FREE = 0.24f
        private const val CHIN_HEIGHT = 1.36f
        private const val PIVOT_SWEEP = 3.1f

        /** Desde aquí hasta el aro se bota a la rodilla, y a esta distancia del defensor también. */
        private const val PAINT = 3.9f
        private const val PRESSURE = 1.8f

        /** Variación del compás entre un bote y el siguiente. */
        const val CADENCE_SWING = 0.14f

        /** La palma cierra a menos de 28 cm del balón, y el brazo la mueve hasta 62 cm del eje del cuerpo. */
        const val CATCH_REACH = 0.28f
        private const val ARM_STRETCH = 0.62f
        private const val CROUCH = 0.36f
        private const val ARM_RANGE = 0.95f
        private const val LOST_RANGE = 1.7f
        private const val APEX_SPEED = 0.35f
        private const val CROSS_HEIGHT = 0.54f
        private const val CARRY_SPEED = 3.4f
        private const val CUSHION = 6f
        private const val OFFSET_RATE = 1.6f
        const val ABSORB_TIME = 0.24f
        private const val PIVOT_SPEED = 0.7f
        const val RELEASE_HEIGHT = 2.28f
        private const val DUNK_HEIGHT = 2.44f
        private const val SHOW_LEAD = 0.05f

        /** Molino: centro del círculo y ángulos desde el frente, en radianes. */
        private const val WINDMILL_HEIGHT = 1.46f
        private const val WINDMILL_FROM = 1.00f
        private const val WINDMILL_TO = 1.22f - MathUtils.PI2
        private const val DUNK_ARM_SWING = 3.4f
        private const val CLUTCH_RELEASE_HEIGHT = 2.24f
        private const val HAND_SWITCH_SPEED = 1.2f
        private const val SIDE_OFFSET = 0.40f
        private const val FRONT_OFFSET = 0.24f
        private const val LAYUP_HEIGHT = 2.42f
        private const val HOOK_HEIGHT = 2.46f
        private const val RIM_CLEARANCE = 0.52f
        private const val HAND_SPEED = 7f
        private const val GESTURE_SPEED = 13f
        private const val DODGE = 0.62f
        private const val DODGE_REACH = 0.62f
        private const val WRIST_SPIN = 2.5f
        private const val CLOSE_BODY = 0.36f
    }
}
