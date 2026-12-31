package com.jb.hoops3v3.ai

import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.sqrt

/** Lo que tiene ahora mismo el portador del balón frente a la defensa. */
enum class Advantage {
    /** Defensor plantado delante: ni se corre contra él ni se tira por tirar. */
    NO_ADVANTAGE,

    /** Aire de sobra para tirar, o un defensor que llega lanzado. */
    SPACE_ADVANTAGE,

    /** El defensor está detrás de la cadera, vencido por una finta o enganchado en una pantalla. */
    ANGLE_ADVANTAGE
}

/** Lee la ventaja del portador cada [PERIOD] segundos, sea de quien sea. */
class AdvantageEvaluator(private val session: GameSession) {
    var state = Advantage.NO_ADVANTAGE
        private set

    /** El defensor corre descontrolado hacia el portador: se le ataca por el lado contrario al que trae. */
    var closeout = false
        private set

    /** Lado libre: +1 a la izquierda del camino al aro, visto por el portador; -1 a la derecha. */
    var side = 1f
        private set

    /** Al defensor que venció ya lo releva otro plantado en el carril. */
    var helped = false
        private set

    /** Lecturas hechas desde el inicio: cambia con cada una, y las decisiones se toman una vez por lectura. */
    var stamp = 0
        private set
    val counts = IntArray(Advantage.entries.size)
    private var clock = 0f
    private var owner: Player? = null

    fun reset() {
        owner = null
        state = Advantage.NO_ADVANTAGE
        closeout = false
        helped = false
    }

    fun step(dt: Float) {
        val p = session.handler.owner
        if (p == null || session.match.phase != Phase.LIVE_PLAY) {
            owner = null
            return
        }
        clock += dt
        // Balón nuevo: la primera mirada es inmediata.
        if (p === owner && clock < PERIOD) return
        owner = p
        refresh()
    }

    /** Lectura en el acto, sin esperar al siguiente turno: al salir de una pantalla, por ejemplo. */
    fun refresh() {
        val p = session.handler.owner ?: return
        clock = 0f
        read(p)
        stamp++
        counts[state.ordinal]++
    }

    private fun read(p: Player) {
        val d = max(p.hoopDistance, 0.01f)
        val hx = (Court.HOOP_X - p.pos.x) / d
        val hz = (Court.HOOP_Z - p.pos.z) / d
        var guard = session.foeOf(p)
        for (q in session.players) if (q.team != p.team && q.active && q.mark === p) {
            guard = q
            break
        }
        // El que tapa el camino, si no es su propio defensor, es la ayuda.
        helped = false
        var nearest = FAR
        for (q in session.players) {
            if (q.team == p.team || !q.active) continue
            val x = q.pos.x - p.pos.x
            val z = q.pos.z - p.pos.z
            val gap = sqrt(x * x + z * z)
            nearest = minOf(nearest, gap)
            if (q !== guard && gap < HELP_GAP && x * hx + z * hz > IN_FRONT * gap) helped = true
        }
        val gx = guard.pos.x - p.pos.x
        val gz = guard.pos.z - p.pos.z
        val gap = max(sqrt(gx * gx + gz * gz), 0.01f)
        val front = (gx * hx + gz * hz) / gap
        val across = gx * -hz + gz * hx
        val drift = guard.vel.x * -hz + guard.vel.z * hx
        side = if (across + DRIFT_WEIGHT * drift >= 0f) -1f else 1f
        val closing = -(guard.vel.x * gx + guard.vel.z * gz) / gap
        closeout = guard.active && closing > CLOSEOUT_SPEED && gap in CLOSEOUT_NEAR..CLOSEOUT_FAR
        val beaten = guard.beaten > 0f || guard.slip > 0f || guard.snagged > 0f || guard.lockLost > 0f || !guard.grounded
        val behind = gap < BEHIND_RANGE && front < HIP
        val open = if (d >= PERIMETER) PERIMETER_SPACE else MID_SPACE
        state = when {
            !guard.active -> Advantage.SPACE_ADVANTAGE
            (beaten || behind) && gap < BEHIND_RANGE && !helped -> Advantage.ANGLE_ADVANTAGE
            nearest > open || closeout && gap > MID_SPACE -> Advantage.SPACE_ADVANTAGE
            else -> Advantage.NO_ADVANTAGE
        }
    }

    companion object {
        const val PERIOD = 0.15f
        const val PERIMETER_SPACE = 1.80f
        const val MID_SPACE = 1.50f
        private const val PERIMETER = 5.8f
        private const val FAR = 9f
        private const val HELP_GAP = 1.7f
        private const val IN_FRONT = 0.55f

        /** Coseno por debajo del cual el defensor ya va por detrás de la cadera. */
        private const val HIP = 0.25f
        private const val BEHIND_RANGE = 2.6f
        private const val DRIFT_WEIGHT = 0.5f
        private const val CLOSEOUT_SPEED = 1.7f
        private const val CLOSEOUT_NEAR = 0.9f
        private const val CLOSEOUT_FAR = 3.6f
    }
}
