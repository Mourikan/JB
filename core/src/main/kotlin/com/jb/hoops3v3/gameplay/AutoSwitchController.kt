package com.jb.hoops3v3.gameplay

import kotlin.math.sqrt

/**
 * Decide en cada instante a quién maneja el usuario, sin ningún botón. En ataque, siempre a quien tiene el balón o va a
 * recibirlo; en defensa, al que mejor puede parar al portador, con histéresis y pausa mínima para que nunca baile.
 */
class AutoSwitchController(private val session: GameSession) {
    /** Segundos desde el último cambio: el anillo bajo los pies lo celebra. */
    var sinceSwitch = 9f
        private set

    /** Cambios desde el inicio (telemetría de las pruebas). */
    var switches = 0
        private set

    /** Rival vigilado: el portador o quien va a recibir su pase. */
    private var threat = NOBODY

    /** Un pase rival acaba de salir: el cambio no espera ni exige margen. */
    private var urgent = false

    /** Rebote o balón suelto recién abierto: gana el mejor colocado, sin exigir margen. */
    private var scramble = true

    fun reset() {
        threat = NOBODY
        urgent = false
        scramble = true
    }

    /** El usuario acaba de tocar el balón: la pelea por él es suya salvo que otro llegue mucho antes. */
    internal fun hold() {
        scramble = false
        sinceSwitch = 0f
    }

    internal fun onSwitched() {
        sinceSwitch = 0f
        switches++
    }

    fun step(dt: Float) {
        sinceSwitch += dt
        val me = session.controlled ?: return
        val phase = session.match.phase
        if (phase != Phase.LIVE_PLAY) {
            reset()
            return
        }
        val owner = session.handler.owner
        val pass = session.passes.active
        when {
            owner != null && owner.team == me.team -> {
                reset()
                // Mientras dura el gesto del pase el usuario ya maneja al receptor.
                if (owner !== me && session.passes.receiverOf(owner) !== me) session.takeControl(owner)
            }
            owner != null -> defend(me, owner)
            pass != null && session.players[pass.from].team == me.team -> {
                reset()
                session.takeControl(session.players[pass.to])
            }
            pass != null -> defend(me, session.players[pass.to])
            // Pase al tablero propio o ajeno, y tiro que aún no ha tocado nada: cada uno sigue con lo suyo.
            session.aerial.lob != null || session.shotLive -> {
                threat = NOBODY
                scramble = true
            }
            else -> chase(me)
        }
    }

    // ---------------------------------------------------------------- defensa

    private fun defend(me: Player, foe: Player) {
        if (threat != foe.index) {
            urgent = threat != NOBODY
            threat = foe.index
            scramble = true
        }
        if (busy(me)) return
        if (urgent) {
            // Dos pases encadenados no marean al usuario: el segundo cambio espera a que asiente el primero.
            if (me.active && sinceSwitch < COOLDOWN) return
            urgent = false
            session.takeControl(stopper(me, foe))
            return
        }
        if (sinceSwitch < COOLDOWN || me.input.lock && me.distanceTo(foe) < LOCK_RANGE) return
        closer(me, foe)?.let { session.takeControl(it) }
    }

    /** Gesto que no se puede abandonar a medias. */
    private fun busy(me: Player) = me.active && (!me.grounded || me.guardPress >= 0f || me.recovery > 0f ||
        me.move == Move.FOUL || me.move == Move.STEAL || me.move == Move.BLOCK)

    /** Tras un pase: el defensor asignado al receptor si está tan cerca como el que más; si no, el más cercano. */
    private fun stopper(me: Player, foe: Player): Player {
        var best = me
        var bestCost = if (me.active) cost(me, foe) else Float.MAX_VALUE
        for (p in session.players) {
            if (p === me || p.team != me.team || !p.active) continue
            val c = cost(p, foe) - if (p.mark === foe) ASSIGNED_BONUS else 0f
            if (c < bestCost) {
                bestCost = c
                best = p
            }
        }
        return best
    }

    /** Compañero al menos [MARGIN] metros más cerca del portador que [me], mejor cuanto más tape el aro. */
    private fun closer(me: Player, foe: Player): Player? {
        val limit = if (me.active) me.distanceTo(foe) - MARGIN else Float.MAX_VALUE
        var best: Player? = null
        // Más cerca pero ya superado no mejora lo que hay.
        var bestCost = if (me.active) cost(me, foe) else Float.MAX_VALUE
        for (p in session.players) {
            if (p === me || p.team != me.team || !p.active || p.distanceTo(foe) > limit) continue
            val c = cost(p, foe)
            if (c < bestCost) {
                bestCost = c
                best = p
            }
        }
        return best
    }

    /** Distancia al atacante, con recargo para quien no está entre el balón y el aro. */
    private fun cost(p: Player, foe: Player) =
        p.distanceTo(foe) + if (p.hoopDistance > foe.hoopDistance - 0.1f) BEATEN_COST else 0f

    // ---------------------------------------------------------------- balón suelto

    /** Al jugador que antes llega al punto de caída. */
    private fun chase(me: Player) {
        threat = NOBODY
        urgent = false
        if (busy(me) || sinceSwitch < COOLDOWN) return
        val ball = session.world.ball
        val t = if (ball.pos.y > CATCH_HEIGHT) session.timeToHeight(CATCH_HEIGHT) else 0.2f
        val x = ball.pos.x + ball.vel.x * t
        val z = ball.pos.z + ball.vel.z * t
        val limit = when {
            !me.active -> Float.MAX_VALUE
            scramble -> reach(me, x, z)
            else -> reach(me, x, z) - MARGIN
        }
        scramble = false
        var closest: Player? = null
        var shortest = limit
        for (p in session.players) {
            if (p === me || p.team != me.team || !p.active) continue
            val d = reach(p, x, z)
            if (d < shortest) {
                shortest = d
                closest = p
            }
        }
        closest?.let { session.takeControl(it) }
    }

    private fun reach(p: Player, x: Float, z: Float): Float {
        val dx = x - p.pos.x
        val dz = z - p.pos.z
        return sqrt(dx * dx + dz * dz)
    }

    companion object {
        const val MARGIN = 0.85f
        const val COOLDOWN = 0.45f
        const val LOCK_RANGE = 2.0f
        private const val ASSIGNED_BONUS = 0.5f
        private const val BEATEN_COST = 1f
        private const val CATCH_HEIGHT = 2.3f
        private const val NOBODY = -1
    }
}
