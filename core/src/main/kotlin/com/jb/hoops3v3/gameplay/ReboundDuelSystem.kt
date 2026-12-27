package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.ai.Archetype
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Rebote disputado: el propio motor adelanta dónde y cuándo bajará el balón a la altura de las manos. Si el usuario y un
 * rival están cerca, se decide por puntería, posición y alcance. Quien gana tiene que llegar al balón con la mano; si están
 * igualados, los dos lo palmean hacia fuera.
 */
class ReboundDuelSystem(private val session: GameSession) {
    enum class Outcome { NONE, USER, RIVAL, TIP_OUT }

    private val probe = TrueBallPhysics240Hz()
    private val hand = Vector3()
    private val push = Vector3()

    /** Punto de atrapada previsto y segundos de juego que faltan; negativo si no hay previsión. */
    val point = Vector3()
    var left = -1f
        private set
    private var hits = 0

    private var me: Player? = null
    private var foe: Player? = null
    private var tapped = -1f
    private var foeTiming = 0f

    /** El único que puede cogerlo hasta que se acabe el plazo. */
    private var claimer: Player? = null
    private var claim = 0f

    var outcome = Outcome.NONE
        private set
    var userScore = 0f
        private set
    var rivalScore = 0f
        private set
    val counts = IntArray(Outcome.entries.size)

    /** Puntuaciones impuestas al próximo duelo por las pruebas; negativas, las de verdad. */
    internal var trialUser = -1f
    internal var trialRival = -1f

    /** Rebote en juego: nadie más lo toca hasta que se decida. */
    val pending: Boolean get() = me != null

    internal fun reset() {
        left = -1f
        me = null
        foe = null
        tapped = -1f
        claimer = null
        claim = 0f
        hits = session.world.hoopHits
    }

    fun contests(p: Player) = p === me || p === foe || p === claimer

    /** [p] puede coger ahora el balón suelto. */
    internal fun mayTake(p: Player) = if (pending) false else claimer == null || claimer === p

    /** Hacia dónde va quien lo disputa. */
    internal fun route(p: Player, out: Vector3): Boolean {
        if (!contests(p) || !p.grounded) return false
        val ball = session.world.ball.pos
        val x = if (claimer != null) ball.x else point.x
        val z = if (claimer != null) ball.z else point.z
        out.set(x - p.pos.x, 0f, z - p.pos.z).scl(PULL)
        out.limit(1f)
        return true
    }

    /** Un paso con el balón suelto tras un tiro. */
    internal fun step(dt: Float) {
        if (claimer != null) {
            claim -= dt
            if (claim <= 0f || session.world.ball.pos.y < 0.5f) claimer = null
        }
        if (left > 0f) left -= dt
        val now = session.world.hoopHits
        if (now != hits) {
            hits = now
            forecast()
            if (pending && left < 0f) abandon()
        }
        if (session.match.phase != Phase.LIVE_PLAY) {
            reset()
            return
        }
        if (pending) contest() else if (left in 0.2f..LEAD) open()
    }

    /** Vuela una copia del balón con el motor real hasta la altura de atrapada. */
    private fun forecast() {
        val b = probe.ball
        val real = session.world.ball
        b.pos.set(real.pos)
        b.vel.set(real.vel)
        b.omega.set(real.omega)
        left = -1f
        for (i in 1..HORIZON) {
            val y = b.pos.y
            probe.stepProbe(Court.DT, withRim = true)
            if (b.vel.y >= 0f) continue
            // Va dentro: no hay rebote que pelear.
            if (y >= Court.HOOP_Y && b.pos.y < Court.HOOP_Y && Court.distanceToHoop(b.pos.x, b.pos.z) < Court.R_RIM) return
            if (b.pos.y > CATCH_HEIGHT) continue
            if (Court.outside(b.pos.x, b.pos.z, 0f)) return
            point.set(b.pos)
            left = i * Court.DT
            return
        }
    }

    private fun flat(p: Player): Float {
        val dx = p.pos.x - point.x
        val dz = p.pos.z - point.z
        return sqrt(dx * dx + dz * dz)
    }

    private fun nearest(team: Int): Player? {
        var best: Player? = null
        for (p in session.players) {
            if (p.team != team || !p.active || !p.balanced || p.move != Move.NONE || flat(p) >= RANGE) continue
            if (best == null || flat(p) < flat(best)) best = p
        }
        return best
    }

    private fun open() {
        if (!session.clutch.ready(ClutchKind.REBOUND)) return
        val mine = nearest(session.controlled!!.team) ?: return
        val rival = nearest(1 - mine.team) ?: return
        if (mine !== session.controlled) session.takeControl(mine)
        if (!session.clutch.begin(ClutchKind.REBOUND, rival, mine, point)) return
        me = mine
        foe = rival
        tapped = -1f
        outcome = Outcome.NONE
        foeTiming = session.ai.reboundTiming(rival, flat(rival))
    }

    internal fun tap() {
        val p = me ?: return
        tapped = session.clutch.precision()
        session.clutch.close()
        leap(p)
    }

    private fun leap(p: Player) {
        p.guardPress = -1f
        p.jump(Move.BLOCK)
        p.leapFor(point, max(left, Court.DT))
    }

    private fun contest() {
        val p = me!!
        val q = foe!!
        if (session.clutch.isOpen(ClutchKind.REBOUND)) session.clutch.point.set(point)
        // El rival salta con su propio reloj: cuanto peor lo lee, más tarde.
        if (q.balanced && q.move == Move.NONE && left < 0.27f - 0.12f * (1f - foeTiming / 100f)) leap(q)
        for (r in arrayOf(p, q)) if (r.move == Move.BLOCK) r.leapFor(point, max(left, Court.DT))
        if (left > 0f) return
        decide(p, q)
    }

    private fun abandon() {
        me = null
        foe = null
        if (session.clutch.isOpen(ClutchKind.REBOUND)) session.clutch.close()
    }

    private fun decide(p: Player, q: Player) {
        userScore = if (trialUser >= 0f) trialUser else score(if (tapped >= 0f) tapped else UNTIMED, position(p, q), reach(p))
        rivalScore = if (trialRival >= 0f) trialRival else score(foeTiming, position(q, p), reach(q))
        trialUser = -1f
        trialRival = -1f
        left = -1f
        abandon()
        val diff = userScore - rivalScore
        if (abs(diff) < MARGIN) {
            outcome = if (tipOut(p, q)) Outcome.TIP_OUT else Outcome.NONE
        } else {
            outcome = if (diff > 0f) Outcome.USER else Outcome.RIVAL
            claimer = if (diff > 0f) p else q
            claim = CLAIM_TIME
            val loser = if (diff > 0f) q else p
            loser.pickupLock = max(loser.pickupLock, CLAIM_TIME)
        }
        counts[outcome.ordinal]++
    }

    /** Asegurado por quien lo ganó. */
    internal fun onSecured(p: Player): Boolean {
        val won = claimer === p
        claimer = null
        left = -1f
        if (pending) abandon()
        return won
    }

    /** Las dos manos a la vez: el balón sale empujado fuera de la pintura. */
    private fun tipOut(p: Player, q: Player): Boolean {
        val ball = session.world.ball
        val a = palm(p)
        val b = palm(q)
        if (min(a, b) > TIP_REACH) return false
        push.set(ball.pos.x - Court.HOOP_X, 0f, max(ball.pos.z - Court.HOOP_Z, 0.35f)).nor()
        ball.vel.scl(0.2f).mulAdd(push, TIP_SPEED).add(0f, TIP_LIFT, 0f)
        ball.omega.scl(0.4f)
        session.touched(if (a <= b) p else q)
        p.pickupLock = TIP_LOCK
        q.pickupLock = TIP_LOCK
        session.feedback.show("¡PALMEO!", Tone.NEUTRAL)
        return true
    }

    private fun palm(p: Player) =
        min(p.raisedHand(1f, hand).dst(session.world.ball.pos), p.raisedHand(-1f, hand).dst(session.world.ball.pos))

    /** Sitio: cerca de la caída, más cerca que el otro y con el cuerpo sellando. */
    private fun position(p: Player, other: Player): Float {
        val mine = flat(p)
        val near = 1f - mine / RANGE
        val edge = MathUtils.clamp(0.5f + (flat(other) - mine) / 1.2f, 0f, 1f)
        return positionScore(near, edge, p.input.body || p.input.lock)
    }

    private fun reach(p: Player) =
        MathUtils.clamp(40f + 400f * (p.attributes.spring - 0.97f) + if (Archetype.of(p) == Archetype.BIG) 20f else 0f, 0f, 100f)

    companion object {
        const val RANGE = 2.6f
        const val CATCH_HEIGHT = 2.42f
        const val MARGIN = 6f
        const val TIP_SPEED = 3.4f
        private const val TIP_LIFT = 2.4f
        private const val TIP_REACH = 0.60f
        private const val TIP_LOCK = 0.45f

        /** Segundos de juego antes de la atrapada en que se abre la ventana. */
        private const val LEAD = 0.42f
        private const val HORIZON = 400
        private const val PULL = 3f
        private const val CLAIM_TIME = 0.8f

        /** Puntería de quien no llegó a saltar. */
        private const val UNTIMED = 15f

        fun score(timing: Float, position: Float, reach: Float) = 0.45f * timing + 0.35f * position + 0.20f * reach

        fun positionScore(near: Float, edge: Float, sealing: Boolean) =
            MathUtils.clamp(45f * near + 40f * edge + if (sealing) 15f else 0f, 0f, 100f)
    }
}
