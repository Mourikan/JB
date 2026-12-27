package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Robo: un paso explosivo hacia el lado del balón y un barrido del brazo más cercano. Una cápsula real, del antebrazo a la
 * palma, se compara con el balón y con la línea por la que bota. Sin azar: ángulo, distancia y tiempo. Contra una espalda
 * no hay robo, y pegarle a la espalda es falta.
 */
class StealPhysicsSystem(private val session: GameSession) {
    /** [SURE]: ventana real cazada a tiempo; el balón está a la vista y la mano va a él. [BAITED]: picó, y ahí ya no hay balón. */
    enum class Grip { FREE, SURE, BAITED }

    private class Swipe {
        var grip = Grip.FREE

        /** Punto apuntado, en el mundo. */
        val aim = Vector3()

        /** Sentido del barrido sobre la derecha del defensor y brazo que lo da. */
        var side = 1f
        var arm = 1f
        var lastAt = -9f

        /** El intento anterior acabó chocando con el atacante. */
        var bumped = false
        var bumping = false

        /** Lo más cerca que ha pasado el brazo del balón en este barrido. */
        var best = MISS
    }

    private val swipes = Array(session.players.size) { Swipe() }
    private val shoulder = Vector3()
    private val palm = Vector3()
    private val push = Vector3()
    private val elbow = Vector3()
    private val floor = Vector3()
    private val u = Vector3()
    private val v = Vector3()
    private val w = Vector3()
    private var clock = 0f

    /** Punto por el que cruzará el pase leído y si va a ras de suelo. */
    private val meet = Vector3()
    private var lowPass = false

    /** Equipo que dio el último manotazo mientras el balón sigue suelto; -1 si ninguno. */
    private var poker = -1

    /** Telemetría de las pruebas. */
    var pokes = 0
        private set

    /** De ellos, los que acabaron en la mano del ladrón sin que el balón tocara el suelo. */
    var strips = 0
        private set
    var intercepts = 0
        private set
    var whiffs = 0
        private set
    var reachIns = 0
        private set

    fun reset() {
        poker = -1
        for (s in swipes) {
            s.lastAt = -9f
            s.bumped = false
            s.bumping = false
        }
    }

    fun tick(dt: Float) {
        clock += dt
    }

    /** Alguien aseguró el balón: verdadero si es la recompensa de un manotazo de su equipo. */
    fun onSecured(p: Player): Boolean {
        val won = poker == p.team
        poker = -1
        return won
    }

    // ---------------------------------------------------------------- lectura

    /** El balón está vivo y al alcance de una mano: botando, cruzando o dudando. */
    fun careless(v: Player): Boolean {
        if (!session.hasBall(v) || !v.grounded || v.shooting || v.input.body || v.shield) return false
        return session.handler.dribbling && (session.handler.style != DribbleStyle.LOW || v.feinting || session.balance.fatigued(v))
    }

    /** El cuerpo de [v] tapa el balón a [p], o lo lleva por el lado contrario. */
    fun covered(p: Player, v: Player): Boolean {
        val ball = session.world.ball.pos
        val nx = p.pos.x - v.pos.x
        val nz = p.pos.z - v.pos.z
        val gap = max(sqrt(nx * nx + nz * nz), 1e-3f)
        val side = ((ball.x - v.pos.x) * nx + (ball.z - v.pos.z) * nz) / gap
        if (side < NEAR_SIDE) return true
        // Del pecho al balón, contra el cilindro del cuerpo.
        shoulder.set(p.pos).mulAdd(p.forward, 0.18f)
        val sx = ball.x - shoulder.x
        val sz = ball.z - shoulder.z
        val length2 = max(sx * sx + sz * sz, 1e-5f)
        val t = MathUtils.clamp(((v.pos.x - shoulder.x) * sx + (v.pos.z - shoulder.z) * sz) / length2, 0f, 1f)
        val cx = shoulder.x + sx * t - v.pos.x
        val cz = shoulder.z + sz * t - v.pos.z
        return cx * cx + cz * cz < BODY_CYLINDER * BODY_CYLINDER
    }

    /** Lo defiende de verdad: de espaldas, con el hombro por medio o con el cuerpo en la línea. */
    private fun protects(p: Player, v: Player) = v.input.body || v.shield || covered(p, v)

    private fun shoulderOf(p: Player): Vector3 =
        shoulder.set(p.pos).mulAdd(p.forward, 0.16f).mulAdd(p.right, 0.17f * swipes[p.index].arm).add(0f, SHOULDER, 0f)

    // ---------------------------------------------------------------- gesto

    fun start(p: Player, grip: Grip = Grip.FREE) {
        val s = swipes[p.index]
        s.grip = grip
        val passing = grip == Grip.FREE && crossing(p)
        if (passing && !lowPass) {
            p.intercept(push.x, push.z)
            return
        }
        val ball = session.world.ball
        p.begin(Move.STEAL)
        val victim = session.handler.owner?.takeIf { it.team != p.team }
        s.aim.set(ball.pos).mulAdd(ball.vel, if (victim == null) ACTIVE_FROM else 0f)
        if (victim != null) s.aim.mulAdd(victim.vel, ACTIVE_FROM)
        // Un pase picado se corta abajo, donde va a cruzar.
        if (passing) s.aim.set(meet)
        s.bumped = s.bumping
        s.bumping = false
        s.best = MISS
        val x = s.aim.x - p.pos.x
        val z = s.aim.z - p.pos.z
        s.arm = if (x * p.right.x + z * p.right.z >= 0f) 1f else -1f
        // Se barre hacia fuera del cuerpo del atacante.
        s.side = if (victim == null) s.arm
        else if ((ball.pos.x - victim.pos.x) * p.right.x + (ball.pos.z - victim.pos.z) * p.right.z >= 0f) 1f else -1f
        val d = max(sqrt(x * x + z * z), 1e-3f)
        // El cebo se lo lleva hacia donde el balón ya no va a estar.
        if (grip == Grip.BAITED) {
            val fake = session.finta.signalTo(p)
            if (fake.attacker === victim && fake.age < 1f) p.lunge(fake.falseX, fake.falseZ, LUNGE) else p.lunge(x / d, z / d, LUNGE * 0.5f)
            return
        }
        // Lejos del balón no hay hacia dónde lanzarse más que al frente.
        if (d < LUNGE_SIGHT) p.lunge(x / d, z / d, LUNGE) else p.lunge(p.forward.x, p.forward.z, LUNGE)
    }

    /** Brazo que roba: +1 derecho, -1 izquierdo. */
    fun armOf(p: Player) = swipes[p.index].arm

    /** El brazo está barriendo. */
    fun sweeping(p: Player) = p.moveTime in ACTIVE_FROM..ACTIVE_TO

    /** Palma de [p] en este instante del manotazo. */
    fun palm(p: Player, out: Vector3): Vector3 {
        val s = swipes[p.index]
        val k = MathUtils.clamp((p.moveTime - ACTIVE_FROM) / ACTIVE_TIME, 0f, 1f)
        shoulderOf(p)
        out.set(s.aim).mulAdd(p.right, s.side * SWEEP * (2f * k - 1f)).sub(shoulder)
        out.limit(REACH)
        return out.add(shoulder)
    }

    fun step(p: Player, dt: Float) {
        val s = swipes[p.index]
        val ball = session.world.ball
        val victim = session.handler.owner
        // La mano corrige sobre la marcha, a velocidad humana.
        if (s.grip == Grip.BAITED) push.setZero()
        else if (victim != null || session.passes.active == null) push.set(ball.pos).sub(s.aim).limit(((if (s.grip == Grip.SURE) SURE_TRACKING else TRACKING) + (victim?.speed ?: 0f)) * dt) else push.setZero()
        s.aim.add(push)
        if (s.grip != Grip.BAITED && p.moveTime in ACTIVE_FROM..ACTIVE_TO) {
            if (victim != null) {
                if (victim.team != p.team && against(p, victim, s)) return
            } else if (cutsPass(p)) {
                cut(p)
                return
            }
        }
        if (p.moveTime > DURATION) {
            // Al aire: vendido un instante.
            whiffs++
            s.lastAt = clock
            p.begin(Move.NONE)
            p.recovery = if (s.grip == Grip.BAITED) StealTrapSystem.STUN - DURATION else WHIFF_RECOVERY
            s.grip = Grip.FREE
        }
    }

    /** Manotazo contra el portador. Verdadero si el gesto ha terminado. */
    private fun against(p: Player, victim: Player, s: Swipe): Boolean {
        if (!victim.grounded || victim.shooting) return false
        if (s.grip == Grip.SURE) {
            if (!session.handler.dribbling) return false
            val d = armGap(p)
            val closing = d < s.best
            s.best = min(s.best, d)
            // Mientras la mano se siga acercando se espera; al alejarse o al agotar el gesto, toca lo que haya alcanzado.
            if (d > CLEAN && closing && p.moveTime < ACTIVE_TO - 0.01f || s.best > SURE_REACH) return false
            s.best = min(s.best, CLEAN * 0.9f)
            connect(p, victim, s)
            return true
        }
        val near = p.distanceTo(victim)
        if (near < BODY_TOUCH) s.bumping = true
        if (protects(p, victim) || !session.handler.dribbling) {
            palm(p, palm)
            val dx = palm.x - victim.pos.x
            val dz = palm.z - victim.pos.z
            val slap = protects(p, victim) && near < SMOTHER_RANGE && dx * dx + dz * dz < SLAP * SLAP
            if (!slap && !(s.bumped && s.bumping && clock - s.lastAt < SPAM_TIME)) return false
            reachIns++
            s.lastAt = clock
            s.bumping = false
            p.begin(Move.NONE)
            session.fouls.call(p, victim, "FALTA DEFENSIVA")
            return true
        }
        val scale = sqrt(session.balance.stealRisk(victim)) * grip()
        val d = armGap(p) / scale
        // Se espera al mejor instante del barrido: el roce solo cuenta si la mano ya se aleja.
        if (d < s.best) {
            s.best = d
            if (d > CLEAN && p.moveTime < ACTIVE_TO - 0.01f) return false
        }
        if (s.best > GRAZE) return false
        connect(p, victim, s)
        return true
    }

    /** Lo que se deja tocar: suelto o cruzando, del todo; bien agarrado en la palma o a ras de suelo, menos. */
    private fun grip() = when (session.handler.state) {
        BallState.HAND -> if (session.handler.style == DribbleStyle.SIZE_UP) 1f else 0.85f
        else -> if (session.handler.style == DribbleStyle.LOW) 0.85f else 1f
    }

    /** Distancia entre el eje del brazo, de medio antebrazo a la palma, y el balón o la línea de su bote. */
    private fun armGap(p: Player): Float {
        val ball = session.world.ball.pos
        // De espaldas al balón no hay manotazo.
        if ((ball.x - p.pos.x) * p.forward.x + (ball.z - p.pos.z) * p.forward.z < -0.05f) return MISS
        palm(p, palm)
        elbow.set(palm).sub(shoulder).scl(0.55f).add(shoulder)
        floor.set(ball)
        if (session.handler.dribbling) floor.y = max(Court.R_BALL, ball.y - DRIBBLE_LINE)
        return segments(elbow, palm, ball, floor)
    }

    /** Distancia mínima entre los segmentos [a]-[b] y [c]-[d]. */
    private fun segments(a: Vector3, b: Vector3, c: Vector3, d: Vector3): Float {
        u.set(b).sub(a)
        v.set(d).sub(c)
        w.set(a).sub(c)
        val uu = u.len2()
        val vv = v.len2()
        val uw = u.dot(w)
        val vw = v.dot(w)
        var s: Float
        var t: Float
        if (vv < 1e-7f) {
            t = 0f
            s = if (uu < 1e-7f) 0f else MathUtils.clamp(-uw / uu, 0f, 1f)
        } else if (uu < 1e-7f) {
            s = 0f
            t = MathUtils.clamp(vw / vv, 0f, 1f)
        } else {
            val uv = u.dot(v)
            val det = uu * vv - uv * uv
            s = if (det > 1e-7f) MathUtils.clamp((uv * vw - uw * vv) / det, 0f, 1f) else 0f
            t = (uv * s + vw) / vv
            if (t < 0f || t > 1f) {
                t = MathUtils.clamp(t, 0f, 1f)
                s = MathUtils.clamp((uv * t - uw) / uu, 0f, 1f)
            }
        }
        return w.mulAdd(u, s).mulAdd(v, -t).len()
    }

    private fun cutsPass(p: Player): Boolean {
        val pass = session.passes.active ?: return false
        return session.players[pass.from].team != p.team && !session.inbounding && armGap(p) < GRAZE
    }

    // ---------------------------------------------------------------- contacto

    /** En pleno cambio de mano y cerca del punto medio: el instante que hay que cazar. */
    private fun perfect(victim: Player): Boolean {
        if (!session.handler.switching) return false
        val middle = 0.5f * (Dribble.LOAD + Dribble.EXIT)
        return abs(victim.feint - middle) < PERFECT * (Dribble.EXIT - Dribble.LOAD)
    }

    /** Impulso real: el balón sigue exactamente donde estaba y sale según lo centrado del golpe. */
    private fun connect(p: Player, victim: Player, s: Swipe) {
        val ball = session.world.ball
        val clean = s.best < CLEAN
        val timed = clean && perfect(victim)
        val slow = clean && u.set(ball.vel).sub(p.vel).len2() < SLOW * SLOW
        val quality = 1f - min(s.best / GRAZE, 1f)
        session.releaseBall(victim)
        victim.pickupLock = if (clean) LOSS_OF_CONTROL + 0.10f else LOSS_OF_CONTROL
        victim.recovery = if (clean) LOSS_OF_CONTROL else GRAZE_RECOVERY
        if (victim.move != Move.NONE) victim.begin(Move.NONE)
        victim.shield = false
        session.contacts.stealJolt(p, victim, quality)
        when {
            // Al costado del ladrón y mansa: es suya si la va a buscar.
            timed -> ball.vel.set(p.right).scl(s.side * 1.7f).mulAdd(p.forward, -0.7f).add(p.vel.x * 0.4f, 0.8f, p.vel.z * 0.4f)
            clean -> strike(p, s.side, 0.12f, MathUtils.lerp(3.2f, 4.2f, quality))
            // Rozada: se le escapa a los dos.
            else -> strike(p, s.side, 0.55f, MathUtils.lerp(2.3f, 3.0f, quality))
        }
        ball.omega.scl(0.3f)
        done(p)
        if (clean) session.impact(CLEAN_HOLD)
        if (slow) {
            strips++
            session.strip(p)
        } else session.onPoke(p)
    }

    private fun strike(p: Player, side: Float, front: Float, speed: Float) {
        val ball = session.world.ball
        push.setZero().mulAdd(p.right, side).mulAdd(p.forward, front).nor()
        push.add(0f, if (ball.pos.y < 0.55f) 0.24f else -0.16f, 0f).nor()
        ball.vel.set(push).scl(speed)
    }

    private fun cut(p: Player) {
        intercepts++
        session.passes.reset()
        strike(p, swipes[p.index].side, -0.25f, 3.4f)
        done(p)
        session.impact(CLEAN_HOLD)
        session.onPoke(p)
    }

    private fun done(p: Player) {
        session.touched(p)
        p.pickupLock = 0.10f
        p.begin(Move.NONE)
        swipes[p.index].lastAt = -9f
        swipes[p.index].grip = Grip.FREE
        swipes[p.index].bumping = false
        poker = p.team
        pokes++
    }

    // ---------------------------------------------------------------- pases

    /** Un pase rival va a pasar a menos de [INTERCEPT_RANGE]: deja en [push] hacia dónde saltar. */
    private fun crossing(p: Player): Boolean {
        val pass = session.passes.active ?: return false
        if (session.players[pass.from].team == p.team || session.inbounding) return false
        val ball = session.world.ball
        val rx = p.pos.x - ball.pos.x
        val rz = p.pos.z - ball.pos.z
        val flat = max(ball.vel.x * ball.vel.x + ball.vel.z * ball.vel.z, 1e-3f)
        val t = (rx * ball.vel.x + rz * ball.vel.z) / flat
        if (t < -0.02f || t > INTERCEPT_AHEAD) return false
        val x = ball.vel.x * t - rx
        val z = ball.vel.z * t - rz
        if (x * x + z * z > INTERCEPT_RANGE * INTERCEPT_RANGE) return false
        val height = ball.pos.y + ball.vel.y * t - 0.5f * Court.GRAVITY * t * t
        if (height > INTERCEPT_HEIGHT) return false
        lowPass = pass.low || height < LOW_PASS
        meet.set(ball.pos.x + ball.vel.x * t, MathUtils.clamp(height, 0.35f, 1.1f), ball.pos.z + ball.vel.z * t)
        // Llega con el cuerpo justo cuando pasa el balón.
        val reach = max(t, 0.12f)
        push.set(x / reach, 0f, z / reach).limit(INTERCEPT_SPEED)
        return true
    }

    /** Brazo estirado hacia el pase: si llega de lleno se lo queda y si lo roza lo desvía. */
    fun stepIntercept(p: Player) {
        val pass = session.passes.active
        if (pass == null || session.players[pass.from].team == p.team) return
        if (p.airTime < 0.05f) return
        val ball = session.world.ball
        shoulder.set(p.pos).add(0f, 1.42f, 0f)
        val d = shoulder.dst(ball.pos)
        if (d > ARM + PALM + Court.R_BALL) return
        // Aún se acerca: se espera a tenerlo en la mano.
        if (d > CATCH && (ball.pos.x - p.pos.x) * (ball.vel.x - p.vel.x) + (ball.pos.z - p.pos.z) * (ball.vel.z - p.vel.z) < 0f) return
        intercepts++
        session.impact(CLEAN_HOLD)
        if (d <= CATCH) session.intercept(p, pass) else {
            swipes[p.index].side = if ((ball.pos.x - p.pos.x) * p.right.x + (ball.pos.z - p.pos.z) * p.right.z >= 0f) 1f else -1f
            session.passes.reset()
            ball.vel.scl(0.25f).mulAdd(p.vel, 0.6f).add(0f, 0.8f, 0f)
            session.touched(p)
            poker = p.team
            pokes++
            session.onPoke(p)
        }
    }

    companion object {
        const val PALM = 0.14f

        /** Paso de alcance y radio del brazo que barre. */
        const val LUNGE = 0.48f
        const val CLEAN = 0.24f
        const val ACTIVE_TIME = 0.24f
        const val WHIFF_RECOVERY = 0.45f
        const val LOSS_OF_CONTROL = 0.42f
        const val SMOTHER_RANGE = 0.85f
        const val INTERCEPT_RANGE = 1.1f

        /** Imagen congelada en una palmada limpia. */
        const val CLEAN_HOLD = 0.035f
        private const val GRAZE_RECOVERY = 0.24f
        private const val GRAZE = CLEAN + Court.R_BALL
        private const val MISS = 9f
        private const val ACTIVE_FROM = 0.05f
        private const val ACTIVE_TO = ACTIVE_FROM + ACTIVE_TIME
        private const val DURATION = 0.33f
        private const val BODY_CYLINDER = 0.34f
        private const val SLAP = 0.27f
        private const val BODY_TOUCH = 0.80f
        private const val NEAR_SIDE = 0.12f
        private const val SHOULDER = 1.02f
        private const val REACH = 0.66f
        private const val SWEEP = 0.12f
        private const val TRACKING = 2.4f

        /** Con la ventana cazada la mano sabe a dónde va y le basta con rozar el balón con los dedos. */
        private const val SURE_TRACKING = 5f
        private const val SURE_REACH = 0.40f
        private const val DRIBBLE_LINE = 0.45f
        private const val LUNGE_SIGHT = 2.2f
        private const val SPAM_TIME = 1.4f

        /** Semiancho de la ventana perfecta, en fracción del cambio de mano. */
        private const val PERFECT = 0.30f
        private const val SLOW = 2.0f
        private const val INTERCEPT_AHEAD = 0.45f
        private const val INTERCEPT_HEIGHT = 2.35f
        private const val LOW_PASS = 0.75f
        private const val INTERCEPT_SPEED = 3.4f
        private const val ARM = 0.62f
        private const val CATCH = 0.66f
    }
}
