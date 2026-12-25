package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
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

/** Manera de botar. La elige la situación en cada bote; la animación solo la muestra. */
enum class DribbleStyle {
    /** Parado midiendo al defensor: alto, cadencioso y con el balón dormido un instante en la palma. */
    SIZE_UP,

    /** En carrera: a la cintura y un paso por delante. */
    CRUISE,

    /** Atacando la pintura o a un defensor encima: a la rodilla y con violencia. */
    LOW,

    /** Corto y al otro lado del cuerpo. */
    PROTECT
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

    var style = DribbleStyle.CRUISE
        private set

    /** Sitio del bote respecto a los pies: se desliza de un estilo a otro, el balón nunca salta. */
    private var side = SIDE_OFFSET
    private var front = FRONT_OFFSET

    /** Plan del bote en curso: ningún bote repite la altura ni el compás del anterior. */
    var crest = 0.85f
        private set
    private var push = 4f
    private var catchHeight = 0.7f
    private var riseTime = 0.1f
    private var hangTime = 0f
    private var pushTime = 0.08f
    private var returnTime = 0.33f
    private var jitter = 0x2F6E2B1

    /** Botes empujados desde el inicio (telemetría de las pruebas). */
    var pounds = 0
        private set

    /** Altura y velocidad libres del balón que la finta recoge en pleno bote. */
    private var looseY = 0f
    private var looseV = 0f
    private var tapped = false

    /** El balón va por el aire de una mano a otra en mitad de una finta. */
    val switching: Boolean
        get() = state == BallState.CROSS && owner?.let { it.dribble != Dribble.SPIN_MOVE && it.feint > loadOf(it.dribble) } == true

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
        val gap = if (foe != null && foe.available) foe.distanceTo(p) else 9f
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

    /** Altura, fuerza y compás del próximo bote según [style], con la variación humana de cada uno. */
    private fun plan(p: Player) {
        val run = pace(p)
        val spare: Float
        val mid: Float
        when (style) {
            DribbleStyle.SIZE_UP -> {
                mid = 1.05f
                crest = mid + 0.10f * vary()
                hangTime = 0.13f
                spare = 1.6f
            }
            DribbleStyle.CRUISE -> {
                mid = 0.85f
                crest = mid + 0.035f * vary()
                hangTime = 0.06f - 0.02f * run
                spare = 1.8f + 0.6f * run
            }
            DribbleStyle.LOW -> {
                mid = 0.63f
                crest = mid + 0.05f * vary()
                hangTime = 0.035f
                spare = 0f
            }
            DribbleStyle.PROTECT -> {
                mid = 0.62f
                crest = mid + 0.04f * vary()
                hangTime = 0.05f
                spare = 2.4f
            }
        }
        catchHeight = crest - 0.15f
        val from = crest - PUSH_DROP
        val climb = 2f * Court.GRAVITY * (catchHeight - Court.R_BALL)
        push = if (style == DribbleStyle.LOW) LOW_PUSH
        else sqrt(max((climb + spare * spare) / (PhysicsWorld.FLOOR_E * PhysicsWorld.FLOOR_E) - 2f * Court.GRAVITY * (from - Court.R_BALL), 1f))
        pushTime = 2f * PUSH_DROP / push
        val fall = (sqrt(push * push + 2f * Court.GRAVITY * (from - Court.R_BALL)) - push) / Court.GRAVITY
        val up = PhysicsWorld.FLOOR_E * (push + Court.GRAVITY * fall)
        returnTime = fall + (up - sqrt(max(up * up - climb, 0f))) / Court.GRAVITY
        // La palma frena la subida sin tirón; si el balón viene de lejos, con el tiempo que pide el brazo.
        dribbleOffset(p, ideal)
        val dx = ideal.x - startOffset.x
        val dz = ideal.z - startOffset.z
        val gap = crest - startOffset.y
        riseTime = max(if (gap > 0f && startVelY > 0.8f) 1.7f * gap / startVelY else 0.06f + abs(gap) / 2.6f, sqrt(dx * dx + dz * dz) / CARRY_SPEED)
        riseTime = MathUtils.clamp(riseTime, 0.05f, 0.30f)
        val beat = riseTime + hangTime + pushTime + returnTime
        // El compás se mide sobre el bote medio del estilo: la altura sola no lo mueve.
        hangTime = max(hangTime + beat * (sqrt(mid / crest) * (1f + CADENCE_SWING * vary()) - 1f), 0f)
    }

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
        looseY = startLocal.y
        looseV = if (ballFree) ball.vel.y else 0f
        tapped = false
        state = BallState.CROSS
        stateTime = 0f
    }

    fun enterHand() {
        val p = owner ?: return
        p.hasDribbled = true
        state = BallState.HAND
        startOffset.set(ball.pos).sub(p.pos)
        startVelY = MathUtils.clamp(ball.vel.y - p.vel.y, -2f, 5f)
        stateTime = 0f
        plan(p)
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
        read(p, foe)
        place(dt, p)
        when (state) {
            BallState.HELD -> stepHeld(dt, p)
            BallState.HAND -> stepHand(dt, p, foe)
            BallState.BOUNCE -> stepBounce(dt, p)
            BallState.CROSS -> stepCross(dt, p)
            BallState.LOOSE -> Unit
        }
    }

    private fun place(dt: Float, p: Player) {
        val run = pace(p)
        val x: Float
        val z: Float
        when (style) {
            DribbleStyle.SIZE_UP -> { x = SIDE_OFFSET; z = FRONT_OFFSET }
            // Un paso por delante: el balón espera a la zancada.
            DribbleStyle.CRUISE -> { x = 0.38f; z = 0.27f + 0.17f * run * max(p.vel.dot(p.forward) / max(p.speed, 0.1f), 0f) }
            DribbleStyle.LOW -> { x = 0.31f; z = 0.32f }
            // De espaldas al defensor el balón va delante; con él al costado, detrás de la cadera.
            DribbleStyle.PROTECT -> if (p.input.body) { x = 0.36f; z = 0.24f } else { x = 0.41f; z = -0.06f }
        }
        side += MathUtils.clamp(x - side, -OFFSET_RATE * dt, OFFSET_RATE * dt)
        front += MathUtils.clamp(z - front, -OFFSET_RATE * dt, OFFSET_RATE * dt)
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
        val t = stateTime
        val span = riseTime + hangTime + pushTime
        val u = MathUtils.clamp(t / span, 0f, 1f)
        val y = when {
            t < riseTime -> {
                // Acompaña la subida hasta la cresta y ahí el balón se duerme en la palma.
                val k = t / riseTime
                val k2 = k * k
                val k3 = k2 * k
                (2f * k3 - 3f * k2 + 1f) * startOffset.y + (k3 - 2f * k2 + k) * startVelY * riseTime + (3f * k2 - 2f * k3) * crest
            }
            t < riseTime + hangTime -> crest
            else -> {
                val k = min((t - riseTime - hangTime) / pushTime, 1f)
                crest - PUSH_DROP * k * k
            }
        }
        placeAround(p, u * u * (3f - 2f * u), y)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
        if (u >= 1f) pushDown(p)
    }

    /** Protegiendo, la mano lejana al defensor; en marcha, la del lado hacia el que se ataca. */
    private fun chooseHand(p: Player, foe: Player?) {
        if (style == DribbleStyle.PROTECT && foe != null) {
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
        val vx = p.vel.x + 0.5f * p.accel.x * returnTime
        val vz = p.vel.z + 0.5f * p.accel.z * returnTime
        ball.vel.set(vx, -push, vz)
        pounds++
        ball.omega.set(vz, 0f, -vx).scl(1f / Court.R_BALL)
        hitsAtPush = world.floorHits
        stateTime = 0f
        state = BallState.BOUNCE
    }

    /** Efecto del bote: si el botador frena o gira, el balón se curva hacia donde estará su mano en vez de irse lejos. */
    private fun steer(dt: Float, p: Player) {
        val left = max(returnTime - stateTime, 0.06f)
        dribbleOffset(p, ideal)
        val ax = (p.pos.x + ideal.x - ball.pos.x) / left + p.vel.x - ball.vel.x
        val az = (p.pos.z + ideal.z - ball.pos.z) / left + p.vel.z - ball.vel.z
        val a = sqrt(ax * ax + az * az)
        if (a < 1e-4f) return
        val k = min(1f, STEER * dt / a)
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
        // Un bote flojo se recoge donde muere: la mano baja a por él.
        if (hits == 1 && p.grounded && (ball.pos.y >= catchHeight || ball.vel.y < 0f)) {
            val dx = ball.pos.x - p.pos.x
            val dz = ball.pos.z - p.pos.z
            if (dx * dx + dz * dz < HAND_REACH * HAND_REACH) enterHand() else release()
        }
    }

    private fun loadOf(d: Dribble) = if (d == Dribble.SHAMMGOD) SHAMMGOD_LOAD else Dribble.LOAD

    /**
     * Finta: la mano vieja carga el balón, lo estrella contra el suelo y sube solo hasta la mano nueva. Cada tramo de la V
     * es una parábola real; se calcula en el marco del jugador, que puede ir girando.
     */
    private fun stepCross(dt: Float, p: Player) {
        previous.set(ball.pos)
        val u = p.feint
        if (p.dribble == Dribble.SPIN_MOVE) spin(p, u) else {
            val armed = loadOf(p.dribble)
            if (u < armed) load(dt, p, u / armed) else swing(p, u)
        }
        // Si venía de muy arriba baja a la velocidad de un brazo, no de golpe.
        val floor = max(Court.R_BALL, previous.y - CARRY_DROP * dt)
        ball.pos.set(p.pos).add(offset)
        ball.pos.y = max(ball.pos.y, floor)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
        if (u >= (if (p.dribble == Dribble.SPIN_MOVE) SPIN_HOLD else Dribble.EXIT)) enterHand()
    }

    private fun carry(p: Player, right: Float, y: Float, front: Float) {
        offset.setZero().mulAdd(p.right, right).mulAdd(p.forward, front)
        offset.y = y
    }

    /** Anticipación: el balón que venía botando llega a la mano vieja y esta lo arma. [k]: 0..1. */
    private fun load(dt: Float, p: Player, k: Float) {
        looseV -= Court.GRAVITY * dt
        looseY += looseV * dt
        if (looseY < Court.R_BALL) {
            looseY = Court.R_BALL
            looseV = abs(looseV) * PhysicsWorld.FLOOR_E
        }
        val s = k * k * (3f - 2f * k)
        val out = -p.handSide
        carry(p, MathUtils.lerp(startLocal.x, armX(p.dribble) * out, s), MathUtils.lerp(looseY, armY(p.dribble), s * s), MathUtils.lerp(startLocal.z, armZ(p.dribble), s))
    }

    private fun armX(d: Dribble) = when (d) {
        Dribble.BETWEEN_THE_LEGS -> 0.38f
        Dribble.BEHIND_THE_BACK -> 0.37f
        Dribble.SHAMMGOD -> 0.38f
        else -> 0.50f
    }

    private fun armY(d: Dribble) = if (d == Dribble.BEHIND_THE_BACK) 0.70f else 0.63f

    private fun armZ(d: Dribble) = when (d) {
        Dribble.BETWEEN_THE_LEGS -> 0.16f
        Dribble.BEHIND_THE_BACK -> -0.22f
        else -> 0.34f
    }

    /** Quiebre: la V contra el suelo por delante, bajo el muslo o por detrás de la espalda. */
    private fun swing(p: Player, u: Float) {
        val d = p.dribble
        val out = -p.handSide
        if (d == Dribble.SHAMMGOD) {
            val yank = Player.SHAMMGOD_YANK / d.time
            if (u < yank) {
                // Se escapa hacia fuera...
                val k = (u - SHAMMGOD_LOAD) / (yank - SHAMMGOD_LOAD)
                carry(p, MathUtils.lerp(armX(d), SHAMMGOD_OUT, k) * out, vee(k, (yank - SHAMMGOD_LOAD) * d.time, armY(d), SHAMMGOD_UP), MathUtils.lerp(armZ(d), SHAMMGOD_FRONT, k))
            } else {
                // ...y la otra mano lo arranca a ras de suelo hasta su lado.
                val k = min((u - yank) / (Dribble.EXIT - yank), 1f)
                val e = k * k * (3f - 2f * k)
                carry(p, MathUtils.lerp(SHAMMGOD_OUT * out, 0.42f * p.handSide, e), MathUtils.lerp(SHAMMGOD_UP, 0.58f, e) - 0.16f * sin(MathUtils.PI * k), MathUtils.lerp(SHAMMGOD_FRONT, 0.32f, e))
            }
            return
        }
        val k = min((u - Dribble.LOAD) / (Dribble.EXIT - Dribble.LOAD), 1f)
        // Entre las piernas el balón pasa justo bajo la cadera.
        val dip = if (d == Dribble.BETWEEN_THE_LEGS) 0.16f * 4f * k * (1f - k) else 0f
        carry(p, armX(d) * MathUtils.lerp(out, p.handSide, k), vee(k, (Dribble.EXIT - Dribble.LOAD) * d.time, armY(d), armY(d) - 0.03f), armZ(d) - dip)
    }

    /** Altura de una V de [time] segundos: cae lanzada desde [from], pega en el suelo y sube sola hasta [to]. */
    private fun vee(k: Float, time: Float, from: Float, to: Float): Float {
        val down = VEE_SPLIT * time
        val up = time - down
        val t = k * time
        if (t < down) {
            val v = (from - Court.R_BALL) / down - 0.5f * Court.GRAVITY * down
            return from - v * t - 0.5f * Court.GRAVITY * t * t
        }
        if (!tapped) {
            tapped = true
            world.tapFloor()
        }
        val h = t - down
        val v = (to - Court.R_BALL) / up + 0.5f * Court.GRAVITY * up
        return Court.R_BALL + v * h - 0.5f * Court.GRAVITY * h * h
    }

    /** Giro: el balón viaja pegado a la cadera, arrastrado por la mano. */
    private fun spin(p: Player, u: Float) {
        val s = min(u / Dribble.LOAD, 1f).let { it * it * (3f - 2f * it) }
        val sweep = 0.10f * sin(MathUtils.PI * MathUtils.clamp((u - Dribble.LOAD) / 0.6f, 0f, 1f))
        carry(p, MathUtils.lerp(startLocal.x, 0.31f * p.handSide, s), MathUtils.lerp(startLocal.y, 0.82f, s) - sweep, MathUtils.lerp(startLocal.z, 0.24f, s))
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
        private const val SHAMMGOD_LOAD = 0.16f
        private const val SHAMMGOD_OUT = 0.56f
        private const val SHAMMGOD_FRONT = 0.58f
        private const val SHAMMGOD_UP = 0.44f
        const val PUMP_TIME = 0.46f

        /** Desde aquí hasta el aro se bota a la rodilla, y a esta distancia del defensor también. */
        private const val PAINT = 3.9f
        private const val PRESSURE = 1.8f
        private const val LOW_PUSH = 6.2f

        /** Metros que la palma acompaña al balón al empujarlo. */
        private const val PUSH_DROP = 0.16f

        /** Variación del compás entre un bote y el siguiente. */
        const val CADENCE_SWING = 0.14f
        private const val CARRY_SPEED = 3.2f
        private const val OFFSET_RATE = 1.6f
        private const val VEE_SPLIT = 0.47f

        /** Fracción del giro en que el balón vuelve al bote. */
        private const val SPIN_HOLD = 0.90f
        const val ABSORB_TIME = 0.28f
        private const val PIVOT_SPEED = 0.7f
        const val RELEASE_HEIGHT = 2.28f
        private const val DUNK_HEIGHT = 2.44f
        private const val DUNK_ARM_SWING = 3.4f
        private const val CLUTCH_RELEASE_HEIGHT = 2.24f
        private const val HAND_SWITCH_SPEED = 1.2f
        private const val SIDE_OFFSET = 0.40f
        private const val FRONT_OFFSET = 0.24f
        private const val LAYUP_HEIGHT = 2.42f
        private const val HOOK_HEIGHT = 2.46f
        private const val CARRY_DROP = 9f
        private const val RIM_CLEARANCE = 0.52f
        private const val HAND_SPEED = 7f
        private const val GESTURE_SPEED = 13f
        private const val HAND_REACH = 1.30f
        private const val BODY_CLEARANCE = 0.36f
    }
}
