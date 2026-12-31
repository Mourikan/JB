package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.PassEvent
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Papel de cada defensor contra la jugada en curso. */
enum class DefRole {
    NONE,

    /** Entre el balón y el aro. */
    ON_BALL,

    /** A un pase: metido en el hueco, amaga con ayudar y vuelve. */
    GAP,

    /** Rota a cerrar la entrada. */
    HELPER,

    /** Ayuda del que ayuda: a medio camino de los dos atacantes que han quedado abiertos. */
    SPLIT
}

/** Defensa de equipo: los tres se mueven con el balón, no con su hombre. */
class CollectiveDefense3v3(private val brain: Real3v3Brain) {
    private val session = brain.session
    private val players = session.players
    private val roles = Array(players.size) { DefRole.NONE }
    private val detour = Vector3()

    /** Punto medio entre los dos atacantes sin balón mientras hay ayuda. */
    val between = Vector3()

    /** Quien cierra la entrada ahora; nulo si no hace falta. */
    var helper: Player? = null
        private set
    private var seenPass: PassEvent? = null
    private var rotatedAgo = 9f

    // Telemetría desde el inicio.
    var stunts = 0
        private set
    var splits = 0
        private set
    var recoveries = 0
        private set

    fun roleOf(p: Player) = roles[p.index]

    fun reset() {
        roles.fill(DefRole.NONE)
        helper = null
        seenPass = null
        rotatedAgo = 9f
    }

    /** Una vez por paso: quién es quién. */
    fun step(dt: Float) {
        rotatedAgo += dt
        val pass = session.passes.active
        if (pass !== seenPass) {
            seenPass = pass
            // Sale el pase con la defensa girada: cada uno a por el que le pilla más cerca, no a por el suyo de antes.
            if (pass != null && rotatedAgo < SCRAMBLE_TIME && players[pass.from].team == session.match.possession) {
                brain.scramble(players[pass.to])
                recoveries++
            }
        }
        val owner = session.handler.owner
        if (owner == null || session.match.phase != Phase.LIVE_PLAY) {
            helper = null
            roles.fill(DefRole.NONE)
            return
        }
        val team = 1 - owner.team
        helper = session.balance.helper?.takeIf { it.team == team } ?: rotation(owner)
        val h = helper
        if (h != null) {
            rotatedAgo = 0f
            var x = 0f
            var z = 0f
            var n = 0
            for (p in players) if (p.team == owner.team && p.active && p !== owner) {
                x += p.pos.x
                z += p.pos.z
                n++
            }
            if (n > 0) between.set(x / n, 0f, z / n)
        }
        for (p in players) {
            val before = roles[p.index]
            val next = when {
                p.team != team || !p.active -> DefRole.NONE
                p === h -> DefRole.HELPER
                p.mark === owner -> DefRole.ON_BALL
                h != null -> DefRole.SPLIT
                else -> DefRole.GAP
            }
            if (next == DefRole.SPLIT && before != DefRole.SPLIT) splits++
            roles[p.index] = next
        }
    }

    /** El portador ha superado a su marca y este es quien mejor llega a tapar el carril. */
    private fun rotation(owner: Player): Player? {
        if (owner.hoopDistance > HELP_FROM || session.match.mustClear) return null
        val guard = brain.guardOf(owner)
        if (guard != null && guard.hoopDistance < owner.hoopDistance - 0.15f && guard.distanceTo(owner) < 1.9f) return null
        var best: Player? = null
        var nearest = HELP_REACH
        val x = MathUtils.lerp(owner.pos.x, Court.HOOP_X, 0.5f)
        val z = MathUtils.lerp(owner.pos.z, Court.HOOP_Z, 0.5f)
        for (p in players) {
            if (p.team == owner.team || !p.active || p === guard || p === session.controlled) continue
            // El que ya iba, sigue: dos no se cruzan a medio camino.
            val d = brain.flat(p, x, z) - if (roles[p.index] == DefRole.HELPER) 0.8f else 0f
            if (d < nearest) {
                nearest = d
                best = p
            }
        }
        return best
    }

    // ---------------------------------------------------------------- cada defensor

    internal fun play(m: Real3v3Brain.Mind, owner: Player, dt: Float) {
        val me = m.me
        if (m.foulHold) {
            // Botón mantenido: la falta dura la lanza el propio motor a los 0.30 s.
            if (me.guardPress < 0f && me.move != com.jb.hoops3v3.gameplay.Move.FOUL) m.foulHold = false
        }
        val seen = brain.seen(m, owner)
        val dx = seen.x - me.pos.x
        val dz = seen.z - me.pos.z
        val gap = sqrt(dx * dx + dz * dz)
        when (roles[me.index]) {
            DefRole.HELPER -> help(m, owner, seen, gap, dt)
            DefRole.SPLIT -> split(m, owner)
            DefRole.GAP -> gap(m, me.mark ?: owner, owner, dt)
            else -> guardBall(m, owner, seen, gap, dt)
        }
    }

    /** Corre a plantarse en el carril, entre el balón y el aro, y puntea desde ahí con los brazos arriba. */
    private fun help(m: Real3v3Brain.Mind, owner: Player, seen: Real3v3Brain.Percept, gap: Float, dt: Float) {
        brain.contestShot(m, owner, seen, gap, dt)
        val hx = Court.HOOP_X - owner.pos.x
        val hz = Court.HOOP_Z - owner.pos.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val ahead = MathUtils.clamp(0.55f + 0.18f * owner.speed, 0.6f, max(d * 0.65f, 0.6f)) / d
        brain.steer(m, owner.pos.x + hx * ahead, owner.pos.z + hz * ahead, owner.vel.x * 0.6f, owner.vel.z * 0.6f, null)
    }

    /** Ni en la esquina ni a ciegas a la pintura: en medio de los dos abiertos y con la vista en el balón. */
    private fun split(m: Real3v3Brain.Mind, owner: Player) {
        val me = m.me
        brain.steer(m, between.x, between.z, 0f, 0f, null)
        if (me.speed < WATCH_SPEED) brain.look(me, owner.pos.x, owner.pos.z)
    }

    /**
     * A un pase, un paso metido hacia el camino del portador; más lejos, más hundido. Si el portador ataca su lado, un paso
     * seco hacia el balón y vuelta.
     */
    private fun gap(m: Real3v3Brain.Mind, mark: Player, owner: Player, dt: Float) {
        val me = m.me
        val seen = brain.seen(m, mark)
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val ballGap = mark.distanceTo(owner)
        val near = ballGap < ONE_PASS
        val sag = if (near) NEAR_SAG else MathUtils.clamp(0.9f + (ballGap - 4f) * 0.18f, 0.8f, 1.9f)
        val k = min(sag, d * 0.55f) / d
        val lean = if (near) NEAR_LEAN else MathUtils.clamp(0.10f + ballGap * 0.010f, 0.1f, 0.2f)
        val x = seen.x + hx * k + (owner.pos.x - seen.x) * lean
        val z = seen.z + hz * k + (owner.pos.z - seen.z) * lean
        m.stuntCooldown -= dt
        if (m.stunt > 0f) {
            m.stunt -= dt
            brain.steer(m, x + (owner.pos.x - x) * STUNT_REACH, z + (owner.pos.z - z) * STUNT_REACH, owner.vel.x * 0.4f, owner.vel.z * 0.4f, null)
            brain.look(me, owner.pos.x, owner.pos.z)
            return
        }
        if (near && m.stuntCooldown <= 0f && attacksSide(me, owner)) {
            m.stunt = STUNT_TIME
            m.stuntCooldown = STUNT_REST
            stunts++
        }
        brain.steer(m, x, z, seen.vx * 0.6f, seen.vz * 0.6f, null)
        if (me.speed < WATCH_SPEED) brain.deny(me, mark, owner)
    }

    /** El portador bota con intención hacia el lado de [me]. */
    private fun attacksSide(me: Player, owner: Player): Boolean {
        if (owner.speed < STUNT_SPEED || owner.hoopDistance > 7.6f || session.match.mustClear) return false
        val x = me.pos.x - owner.pos.x
        val z = me.pos.z - owner.pos.z
        val d = sqrt(x * x + z * z)
        if (d > STUNT_RANGE || d < 1.2f) return false
        val inward = owner.vel.x * (Court.HOOP_X - owner.pos.x) + owner.vel.z * (Court.HOOP_Z - owner.pos.z)
        return inward > 0.4f * owner.speed * owner.hoopDistance && owner.vel.x * x + owner.vel.z * z > 0.55f * owner.speed * d
    }

    // ---------------------------------------------------------------- el del balón

    private fun guardBall(m: Real3v3Brain.Mind, owner: Player, seen: Real3v3Brain.Percept, gap: Float, dt: Float) {
        val me = m.me
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val foeHoop = sqrt(hx * hx + hz * hz)
        brain.contestShot(m, owner, seen, gap, dt)
        brain.maybeSteal(m, owner, seen, gap, dt)
        brain.maybeFoul(m, owner, foeHoop, gap, dt)
        val deny = session.balance.denies(owner) && foeHoop in DENY_FROM..DENY_TO && !session.match.mustClear
        // Balón-tú-aro: punto sobre la línea al aro, anticipando con la velocidad percibida.
        val cushion = when {
            session.match.mustClear -> 1.5f
            // Dos triples seguidos: pegado al pecho en el arco, aunque regale la entrada.
            deny -> 0.80f
            seen.shielding -> 0.72f
            foeHoop > 7.8f -> 1.7f
            // El tirador no se la juega: deja medio paso más.
            m.type == Archetype.SHOOTER -> 1.25f
            else -> 1.05f
        }
        val along = min(cushion, foeHoop * 0.6f)
        val tx = seen.x + seen.vx * LEAD + hx / max(foeHoop, 0.01f) * along
        val tz = seen.z + seen.vz * LEAD + hz / max(foeHoop, 0.01f) * along
        me.input.body = seen.shielding && gap < 1.4f
        // Delante del balón se desliza en guardia; superado o lejos, corre a recuperar.
        val ahead = -(seen.x - me.pos.x) * hx - (seen.z - me.pos.z) * hz > 0.25f * gap * foeHoop
        if (session.picks.route(me, detour)) {
            // Salvando la pantalla: por detrás o por delante, pero sin perder al portador.
            brain.steer(m, detour.x, detour.z, owner.vel.x * 0.4f, owner.vel.z * 0.4f, null)
            return
        }
        if (brain.lured(m, owner, dt)) return
        brain.steer(m, tx, tz, seen.vx, seen.vz, null, if (ahead && gap < (if (deny) 1.2f else 2.2f) && me.beaten <= 0f) Player.STANCE_SPEED else Player.MAX_SPEED)
    }

    companion object {
        private const val LEAD = 0.22f

        /** Franja en torno al arco donde se le niega el triple al que viene caliente. */
        private const val DENY_FROM = 5.4f
        private const val DENY_TO = 8.8f

        private const val HELP_FROM = 5f
        private const val HELP_REACH = 4.2f

        /** Tras una rotación, lo que tardan las marcas en volver a ser las de siempre. */
        private const val SCRAMBLE_TIME = 0.9f
        private const val ONE_PASS = 6.6f
        private const val NEAR_SAG = 1.15f
        private const val NEAR_LEAN = 0.20f
        private const val STUNT_TIME = 0.28f
        private const val STUNT_REST = 1.1f
        private const val STUNT_REACH = 0.5f
        private const val STUNT_RANGE = 4.4f
        private const val STUNT_SPEED = 1.5f
        private const val WATCH_SPEED = 2.5f
    }
}
