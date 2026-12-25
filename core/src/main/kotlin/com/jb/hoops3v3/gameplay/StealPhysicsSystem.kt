package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Manotazo: la palma barre un arco corto hacia donde estaba el balón al lanzarlo y solo cuenta si de verdad lo toca. Un
 * balón tocado sale despedido y queda suelto; nunca aparece en las manos del defensor. Sin azar: lectura, ángulo y tiempo.
 */
class StealPhysicsSystem(private val session: GameSession) {
    private class Swipe {
        /** Punto apuntado, relativo a los pies del defensor. */
        val aim = Vector3()

        /** Sentido del barrido sobre la derecha del defensor. */
        var side = 1f
        var lastAt = -9f
        var bumped = false
    }

    private val swipes = Array(session.players.size) { Swipe() }
    private val shoulder = Vector3()
    private val palm = Vector3()
    private val push = Vector3()
    private var clock = 0f

    /** Equipo que dio el último manotazo mientras el balón sigue suelto; -1 si ninguno. */
    private var poker = -1

    /** Telemetría de las pruebas. */
    var pokes = 0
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

    /** El portador lo lleva descuidado: cambio de mano por delante o bote alto y tranquilo sin cuerpo de por medio. */
    fun careless(v: Player): Boolean {
        if (!session.hasBall(v) || !v.grounded || v.input.body || v.shield) return false
        return when (session.handler.state) {
            // Agotado, ni la pierna ni la espalda llegan a taparlo a tiempo.
            BallState.CROSS -> v.move == Move.CROSSOVER && session.handler.switching &&
                (v.dribble == Dribble.CROSSOVER_FRONT || session.balance.fatigued(v))
            BallState.HAND, BallState.BOUNCE -> v.move == Move.NONE && v.speed < CARELESS_SPEED * session.balance.stealRisk(v) && session.handler.style != DribbleStyle.LOW
            else -> false
        }
    }

    /** El cuerpo de [v] tapa el balón a [p], o lo lleva por el lado contrario. */
    fun covered(p: Player, v: Player): Boolean {
        val ball = session.world.ball.pos
        val nx = p.pos.x - v.pos.x
        val nz = p.pos.z - v.pos.z
        val gap = max(sqrt(nx * nx + nz * nz), 1e-3f)
        val side = ((ball.x - v.pos.x) * nx + (ball.z - v.pos.z) * nz) / gap
        if (side < NEAR_SIDE) return true
        // Del hombro al balón, contra el cilindro del cuerpo.
        shoulderOf(p)
        val sx = ball.x - shoulder.x
        val sz = ball.z - shoulder.z
        val length2 = max(sx * sx + sz * sz, 1e-5f)
        val t = MathUtils.clamp(((v.pos.x - shoulder.x) * sx + (v.pos.z - shoulder.z) * sz) / length2, 0f, 1f)
        val cx = shoulder.x + sx * t - v.pos.x
        val cz = shoulder.z + sz * t - v.pos.z
        return cx * cx + cz * cz < BODY_CYLINDER * BODY_CYLINDER
    }

    private fun shoulderOf(p: Player) = shoulder.set(p.pos).mulAdd(p.forward, 0.18f).add(0f, 1.15f, 0f)

    // ---------------------------------------------------------------- gesto

    fun start(p: Player) {
        val s = swipes[p.index]
        val ball = session.world.ball
        p.begin(Move.STEAL)
        val victim = session.handler.owner?.takeIf { it.team != p.team }
        // Se apunta a donde estará cuando llegue la mano; en un pase, al punto de la trayectoria más cercano al hombro.
        val lead = if (victim == null && session.passes.active != null) passLead(p) else ACTIVE_FROM + 0.02f
        s.aim.set(ball.pos).mulAdd(ball.vel, lead).sub(p.pos)
        s.side = 1f
        s.bumped = false
        if (victim != null) {
            // Se barre hacia fuera del cuerpo del atacante.
            val out = (ball.pos.x - victim.pos.x) * p.right.x + (ball.pos.z - victim.pos.z) * p.right.z
            s.side = if (out >= 0f) 1f else -1f
        }
    }

    private fun passLead(p: Player): Float {
        val ball = session.world.ball
        shoulderOf(p).sub(ball.pos)
        val v2 = max(ball.vel.len2(), 1e-3f)
        return MathUtils.clamp(shoulder.dot(ball.vel) / v2, ACTIVE_FROM, ACTIVE_TO)
    }

    /** Palma de [p] en este instante del manotazo. */
    fun palm(p: Player, out: Vector3): Vector3 {
        val s = swipes[p.index]
        val u = MathUtils.clamp((p.moveTime - ACTIVE_FROM) / ACTIVE_TIME, 0f, 1f)
        shoulderOf(p)
        out.set(p.pos).add(s.aim).mulAdd(p.right, s.side * SWEEP * (2f * u - 1f)).sub(shoulder)
        val length = out.len()
        if (length > REACH) out.scl(REACH / length)
        return out.add(shoulder)
    }

    fun step(p: Player, dt: Float) {
        val s = swipes[p.index]
        val ball = session.world.ball
        // La mano corrige un poco sobre la marcha, a velocidad humana.
        push.set(ball.pos).sub(p.pos).sub(s.aim).limit(TRACKING * dt)
        s.aim.add(push)
        if (p.moveTime in ACTIVE_FROM..ACTIVE_TO) {
            val victim = session.handler.owner
            if (victim != null) {
                if (victim.team != p.team && against(p, victim, s)) return
            } else if (cutsPass(p)) {
                poke(p, null, s.side)
                return
            }
        }
        if (p.moveTime > DURATION) {
            // Al aire: vendido un instante.
            whiffs++
            s.lastAt = clock
            p.begin(Move.NONE)
            p.recovery = WHIFF_RECOVERY
        }
    }

    /** Manotazo contra el portador. Verdadero si el gesto ha terminado. */
    private fun against(p: Player, victim: Player, s: Swipe): Boolean {
        val hidden = covered(p, victim)
        if (hidden || !careless(victim)) {
            if (!victim.grounded || victim.shooting) return false
            palm(p, palm)
            val dx = palm.x - victim.pos.x
            val dz = palm.z - victim.pos.z
            if (dx * dx + dz * dz < (BODY_CYLINDER + PALM) * (BODY_CYLINDER + PALM)) s.bumped = true
            val smothered = hidden && p.distanceTo(victim) < SMOTHER_RANGE
            val spamming = s.bumped && clock - s.lastAt < SPAM_TIME
            if (!smothered && !spamming) return false
            reachIns++
            s.lastAt = clock
            p.begin(Move.NONE)
            session.fouls.call(p, victim, "FALTA DEFENSIVA")
            return true
        }
        if (!touches(p, sqrt(session.balance.stealRisk(victim)))) return false
        poke(p, victim, s.side)
        return true
    }

    /** [reach]: cuánto crece el blanco; al cansado se le toca un 35 % más de superficie. */
    private fun touches(p: Player, reach: Float = 1f): Boolean {
        val ball = session.world.ball.pos
        // De espaldas al balón no hay manotazo.
        if ((ball.x - p.pos.x) * p.forward.x + (ball.z - p.pos.z) * p.forward.z < 0f) return false
        return palm(p, palm).dst2(ball) < CONTACT * CONTACT * reach * reach
    }

    private fun cutsPass(p: Player): Boolean {
        val pass = session.passes.active ?: return false
        return session.players[pass.from].team != p.team && !session.inbounding && touches(p)
    }

    /** Impulso real: cuanto más centrado el golpe, más sale; el balón sigue exactamente donde estaba. */
    private fun poke(p: Player, victim: Player?, side: Float) {
        val ball = session.world.ball
        val clean = 1f - min(palm(p, palm).dst(ball.pos) / CONTACT, 1f)
        val speed = MathUtils.lerp(POKE_MIN, POKE_MAX, clean)
        push.setZero().mulAdd(p.right, side).mulAdd(p.forward, if (victim == null) -0.25f else 0.12f)
        push.nor().add(0f, if (ball.pos.y < 0.55f) 0.24f else -0.16f, 0f).nor()
        if (victim != null) {
            session.releaseBall(victim)
            victim.pickupLock = LOSS_OF_CONTROL
            victim.recovery = LOSS_OF_CONTROL
            if (victim.move != Move.NONE) victim.begin(Move.NONE)
            victim.shield = false
        } else session.passes.reset()
        ball.vel.set(push).scl(speed)
        ball.omega.scl(0.3f)
        session.touched(p)
        p.pickupLock = 0.12f
        p.begin(Move.NONE)
        swipes[p.index].lastAt = -9f
        poker = p.team
        pokes++
        session.onPoke(p)
    }

    companion object {
        const val PALM = 0.14f
        const val ACTIVE_TIME = 0.16f
        const val WHIFF_RECOVERY = 0.50f
        const val LOSS_OF_CONTROL = 0.35f
        const val SMOTHER_RANGE = 0.85f
        private const val ACTIVE_FROM = 0.05f
        private const val ACTIVE_TO = ACTIVE_FROM + ACTIVE_TIME
        private const val DURATION = 0.24f
        private const val CONTACT = PALM + Court.R_BALL
        private const val BODY_CYLINDER = 0.34f
        private const val NEAR_SIDE = 0.12f
        private const val REACH = 0.70f
        private const val SWEEP = 0.16f
        private const val TRACKING = 0.9f
        private const val CARELESS_SPEED = 2.4f
        private const val SPAM_TIME = 1.8f
        private const val POKE_MIN = 3.2f
        private const val POKE_MAX = 5.0f
    }
}
