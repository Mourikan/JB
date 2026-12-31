package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.atan2
import kotlin.math.max

/** Papel de cada uno mientras un tiro está en el aire o rebotando. */
enum class ReboundRole {
    NONE,

    /** Busca la posición interior y sella a su rival. */
    CRASH,

    /** Se queda en el arco: salida del balón si es de los suyos, freno del contraataque si no. */
    SAFETY
}

/** En cuanto sale un tiro reparte, en cada equipo, dos al rebote y uno al arco. Nunca van los seis debajo del aro. */
class ReboundRoleAllocator(private val session: GameSession) {
    private val roles = Array(session.players.size) { ReboundRole.NONE }

    /** El de seguridad de cada equipo sigue siendo la salida preferida hasta que el balón pisa el arco. */
    private val outlets = arrayOfNulls<Player>(2)
    private var live = false
    private var clock = 0f

    /** Tiros repartidos desde el inicio. */
    var shots = 0
        private set

    fun roleOf(p: Player) = roles[p.index]
    fun outletOf(team: Int): Player? = outlets[team]
    val active: Boolean get() = live

    /** El rebote sigue en disputa: el de seguridad aguanta fuera. Pasado un rato, el balón es de quien llegue. */
    val holding: Boolean get() = live && clock < HOLD_TIME

    fun reset() {
        roles.fill(ReboundRole.NONE)
        outlets.fill(null)
        live = false
    }

    fun step(dt: Float) {
        clock += dt
        if (session.match.phase != Phase.LIVE_PLAY) {
            if (live) reset()
            return
        }
        if (session.handler.owner != null) {
            if (live) roles.fill(ReboundRole.NONE)
            live = false
            if (!session.match.mustClear) outlets.fill(null)
        } else if (session.shotLive && !live) {
            live = true
            clock = 0f
            shots++
            allocate(0)
            allocate(1)
        }
    }

    private fun allocate(team: Int) {
        var safety: Player? = null
        var best = -Float.MAX_VALUE
        var count = 0
        for (p in session.players) {
            roles[p.index] = if (p.team == team && p.active) ReboundRole.CRASH else if (p.team == team) ReboundRole.NONE else roles[p.index]
            if (p.team != team || !p.active) continue
            count++
            // El más alejado, salvo que sea el grande; al usuario no se le puede mandar quedarse.
            val value = p.hoopDistance - (if (Archetype.of(p) == Archetype.BIG_SCREEN) BIG_COST else 0f) -
                (if (p === session.controlled) USER_COST else 0f)
            if (value > best) {
                best = value
                safety = p
            }
        }
        outlets[team] = null
        if (count < 2) return
        val s = safety ?: return
        roles[s.index] = ReboundRole.SAFETY
        outlets[team] = s
    }

    /** Sitio del de seguridad: en su ángulo del arco, y separado del de seguridad rival para poder recibir. */
    fun safetySpot(p: Player, out: Vector3): Vector3 {
        var angle = atan2(max(p.pos.z - Court.HOOP_Z, 0.5f), p.pos.x - Court.HOOP_X)
        val other = outlets[1 - p.team]
        if (other != null && p.team != session.match.possession) {
            val his = atan2(max(other.pos.z - Court.HOOP_Z, 0.5f), other.pos.x - Court.HOOP_X)
            val apart = angle - his
            if (apart > -CLEAR_ANGLE && apart < CLEAR_ANGLE) {
                // Hacia el lado con más cancha.
                angle = his + if (his < MathUtils.PI * 0.5f) CLEAR_ANGLE else -CLEAR_ANGLE
            }
        }
        angle = MathUtils.clamp(angle, EDGE, MathUtils.PI - EDGE)
        return out.set(Court.HOOP_X + SAFETY_RADIUS * MathUtils.cos(angle), 0f, Court.HOOP_Z + SAFETY_RADIUS * MathUtils.sin(angle))
    }

    companion object {
        const val SAFETY_RADIUS = Court.THREE_POINT_RADIUS + 0.35f
        private const val HOLD_TIME = 2.8f
        private const val BIG_COST = 3f
        private const val USER_COST = 6f
        private const val CLEAR_ANGLE = 0.42f
        private const val EDGE = 0.45f
    }
}
