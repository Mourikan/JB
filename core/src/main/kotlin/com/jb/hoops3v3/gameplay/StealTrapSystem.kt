package com.jb.hoops3v3.gameplay

import kotlin.math.max

/**
 * Lectura del balón en la defensa pegada. Un cruce por delante o un bote sin tapar abren una ventana de robo de verdad;
 * un amago de tiro, una duda o un cambio por detrás del cuerpo enseñan casi el mismo aviso y castigan a quien pica.
 */
class StealTrapSystem(private val session: GameSession) {
    private var signal = 0
    private var wasFaking = false
    private var exposed = 0f
    private var rest = 0f
    private var held = 0f
    private var holding: Player? = null

    /** Segundos que le quedan al que se comió la finta. */
    private var stun = 0f
    private var victim: Player? = null

    /** Desde el inicio: robos en ventana, fintas tragadas y fintas leídas. */
    var hits = 0
        private set
    var bitten = 0
        private set
    var reads = 0
        private set

    fun stunned(p: Player) = victim === p && stun > 0f

    /** El atacante sigue con el gesto que ha abierto la ventana hasta que se resuelve. */
    internal fun holds(p: Player) = holding === p && held > 0f

    /** [p] está aguantando un cebo: de momento la finta no le descoloca. */
    internal fun steady(p: Player) = session.clutch.isOpen(ClutchKind.STEAL_WINDOW_BAIT) && session.clutch.defender === p

    internal fun reset() {
        exposed = 0f
        held = 0f
        holding = null
        stun = 0f
        victim = null
        wasFaking = false
    }

    internal fun step(dt: Float, real: Float) {
        stun = max(0f, stun - dt)
        held = max(0f, held - dt)
        val clutch = session.clutch
        if (clutch.kind == null) rest = max(0f, rest - real)
        val me = session.controlled ?: return
        val v = session.handler.owner
        val s = session.finta.signalTo(me)
        val fresh = s.id != signal
        signal = s.id
        val faking = v != null && v.move == Move.PUMP_FAKE
        val pumped = faking && !wasFaking
        wasFaking = faking
        if (clutch.kind?.trap == true) {
            if (v == null || v !== clutch.attacker || v.distanceTo(me) > LOST || me !== clutch.defender || v.shooting) {
                clutch.close()
                held = 0f
            } else {
                clutch.point.set(session.world.ball.pos)
                held = max(held, HOLD)
            }
            return
        }
        val close = v != null && v.team != me.team && session.match.phase == Phase.LIVE_PLAY && v.grounded &&
            v.distanceTo(me) < RANGE && facing(v, me) && me.balanced && me.move == Move.NONE
        if (!close) {
            exposed = 0f
            return
        }
        exposed = if (session.steals.careless(v!!) && !session.steals.covered(me, v) && !v.feinting) exposed + dt else 0f
        val kind = when {
            pumped -> ClutchKind.STEAL_WINDOW_BAIT
            fresh && s.attacker === v && s.age < 0.05f -> read(v)
            exposed >= EXPOSED -> ClutchKind.STEAL_WINDOW_REAL
            else -> null
        } ?: return
        if (rest > 0f || !clutch.begin(kind, v, me, session.world.ball.pos)) return
        rest = REST
        exposed = 0f
        holding = v
        held = HOLD
    }

    /** Por delante del cuerpo el balón se puede tocar; por detrás, entre las piernas o en la duda, es un cebo. */
    private fun read(v: Player): ClutchKind? = when {
        v.move == Move.HESI -> ClutchKind.STEAL_WINDOW_BAIT
        v.move != Move.CROSSOVER -> null
        v.dribble == Dribble.CROSSOVER_FRONT || v.dribble == Dribble.SHAMMGOD -> ClutchKind.STEAL_WINDOW_REAL
        else -> ClutchKind.STEAL_WINDOW_BAIT
    }

    private fun facing(v: Player, me: Player): Boolean {
        val dx = v.pos.x - me.pos.x
        val dz = v.pos.z - me.pos.z
        return dx * me.forward.x + dz * me.forward.z > 0.5f * v.distanceTo(me)
    }

    /** ROBO o el propio indicador, dentro de la ventana. */
    internal fun tap() {
        val clutch = session.clutch
        val me = clutch.defender ?: return
        val v = clutch.attacker ?: return
        val bait = clutch.isOpen(ClutchKind.STEAL_WINDOW_BAIT)
        clutch.close()
        if (!bait) {
            hits++
            holding = v
            held = GRAB
            session.steals.start(me, StealPhysicsSystem.Grip.SURE)
            return
        }
        bitten++
        held = 0f
        victim = me
        stun = STUN
        session.steals.start(me, StealPhysicsSystem.Grip.BAITED)
        me.lockLost = max(me.lockLost, STUN)
        me.beaten = max(me.beaten, STUN + 0.25f)
        session.feedback.show("¡CAÍSTE EN LA FINTA!", Tone.BAD)
        v.opened = true
        session.ai.breakFree(v)
    }

    /** Aguantó hasta el final sin picar. */
    internal fun onExpired(kind: ClutchKind) {
        held = 0f
        if (kind != ClutchKind.STEAL_WINDOW_BAIT) return
        val me = session.controlled ?: return
        reads++
        me.slip = 0f
        me.lockLost = 0f
        me.beaten = 0f
        session.handler.owner?.let {
            if (it.team == me.team) return@let
            it.opened = false
            session.ai.stall(it)
        }
        session.feedback.show("¡BUENA LECTURA!", Tone.GOOD)
    }

    companion object {
        const val RANGE = 1.55f
        const val STUN = 0.65f

        /** Balón a la vista este tiempo seguido. */
        const val EXPOSED = 0.42f

        /** Segundos reales entre dos avisos: es una oportunidad, no un metrónomo. */
        const val REST = 5f
        private const val LOST = 2.1f
        private const val HOLD = 0.05f
        private const val GRAB = 0.34f
    }
}
