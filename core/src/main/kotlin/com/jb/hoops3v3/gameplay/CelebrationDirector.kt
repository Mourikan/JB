package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.sqrt

/** Lo que hace cada jugador mientras dura el festejo. */
enum class Celebration {
    NONE,

    /** Equipo que anotó: lo celebra donde está. */
    CELEBRATE,

    /** Los que la encajaron: vuelven a su sitio. */
    CONCEDED
}

/** Gesto concreto de quien celebra. */
enum class Cheer {
    /** Brazos arriba. */
    CHEER,

    /** Grito tras un mate. */
    ROAR,

    /** Tres dedos en alto: triple. */
    THREE_FINGERS,

    /** Puño al pecho: póster. */
    CHEST_POUND,

    /** Choca la mano con un compañero. */
    HIGH_FIVE,

    /** Choca el pecho con un compañero. */
    CHEST_BUMP
}

/** Los 1.2 s que siguen a una canasta. Solo escribe intenciones de marcha y mirada; el saque llega en cuanto termina. */
class CelebrationDirector(private val session: GameSession) {
    private val roles = Array(GameSession.TEAM * 2) { Celebration.NONE }
    private val solo = Array(GameSession.TEAM * 2) { Cheer.CHEER }
    private val spot = Vector3()

    /** Segundos desde la canasta. */
    var time = 0f
        private set
    var active = false
        private set
    var scorer: Player? = null
        private set

    /** Compañero que se acerca a chocarla, con qué y desde cuándo. */
    var partner: Player? = null
        private set
    private var duo = Cheer.HIGH_FIVE
    private var duoFrom = 0f
    private var clapped = false

    /** Choques de manos o de pecho desde el inicio y dónde fue el último. */
    var claps = 0
        private set
    val clapPoint = Vector3()

    fun roleOf(p: Player): Celebration = if (active) roles[p.index] else Celebration.NONE

    /** Gesto de [p] en este instante. */
    fun cheerOf(p: Player): Cheer = if (together(p)) duo else solo[p.index]

    private fun together(p: Player) = partner != null && time >= duoFrom && (p === scorer || p === partner)

    /** Metros entre los dos que se van a chocar. */
    val duoGap: Float get() = scorer?.let { s -> partner?.distanceTo(s) } ?: 9f

    fun reset() {
        active = false
        scorer = null
        partner = null
        clapped = false
        roles.fill(Celebration.NONE)
        for (p in session.players) p.face.setZero()
    }

    /** Canasta válida de [by] para [team]. [bust]: se pasó de 21 y es el rival quien sonríe. */
    fun begin(by: Player?, team: Int, bust: Boolean) {
        reset()
        active = true
        time = 0f
        solo.fill(Cheer.CHEER)
        val happy = if (bust) 1 - team else team
        for (p in session.players) roles[p.index] = if (p.team == happy) Celebration.CELEBRATE else Celebration.CONCEDED
        if (bust) return
        scorer = by ?: return
        val dunk = session.basketMove == Move.DUNK || session.basketMove == Move.OOP
        val own = when {
            session.basketSignature == Signature.DUNK_POSTERIZER -> Cheer.CHEST_POUND
            session.basketValue == 2 -> Cheer.THREE_FINGERS
            dunk -> Cheer.ROAR
            else -> Cheer.CHEER
        }
        solo[by.index] = own
        duo = if (dunk) Cheer.CHEST_BUMP else Cheer.HIGH_FIVE
        // El gesto propio se ve entero antes de que llegue el compañero.
        duoFrom = if (own == Cheer.CHEER) 0.10f else SOLO_TIME
        var nearest = if (own == Cheer.CHEER) NEAR_MATE else CLOSE_MATE
        for (p in session.players) {
            if (p === by || p.team != by.team || !p.active) continue
            val d = p.distanceTo(by)
            if (d < nearest) {
                nearest = d
                partner = p
            }
        }
    }

    fun step(dt: Float) {
        if (!active) return
        time += dt
        for (p in session.players) {
            p.face.setZero()
            if (!p.active) continue
            when (roles[p.index]) {
                Celebration.CELEBRATE -> if (!meet(p)) p.face.set(-p.pos.x * 0.4f, 0f, Court.LENGTH * 0.75f - p.pos.z)
                Celebration.CONCEDED -> walk(p)
                Celebration.NONE -> Unit
            }
        }
    }

    /** Los dos se buscan, chocan y se quedan de frente. */
    private fun meet(p: Player): Boolean {
        val s = scorer ?: return false
        val m = partner ?: return false
        if (p !== s && p !== m) return false
        val other = if (p === s) m else s
        val dx = other.pos.x - p.pos.x
        val dz = other.pos.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (p === m || time >= duoFrom) p.face.set(dx, 0f, dz)
        // El compañero arranca ya hacia él; el anotador, cuando acaba su gesto.
        val gap = if (duo == Cheer.CHEST_BUMP) BUMP_GAP else FIVE_GAP
        if (!clapped && d > gap && p.grounded && (p === m || time >= duoFrom)) {
            val k = MathUtils.clamp((d - gap) * 1.6f, 0.25f, MEET_PACE) / max(d, 0.01f)
            p.input.moveX = dx * k
            p.input.moveZ = dz * k
        }
        if (p === s && !clapped && time > duoFrom + 0.08f && d < gap + 0.12f && s.grounded && m.grounded) {
            clapped = true
            claps++
            clapPoint.set(s.pos).add(m.pos).scl(0.5f).add(0f, if (duo == Cheer.CHEST_BUMP) 1.3f else 1.8f, 0f)
            if (duo == Cheer.CHEST_BUMP) {
                s.shock(-dx / d, -dz / d)
                m.shock(dx / d, dz / d)
            }
        }
        return p === m || time >= duoFrom
    }

    /** Trote hacia su sitio del próximo saque. */
    private fun walk(p: Player) {
        if (!session.checkSpot(p, session.match.possession, spot)) return
        val dx = spot.x - p.pos.x
        val dz = spot.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (d < 0.25f) return
        val k = CONCEDED_PACE * MathUtils.clamp(d, 0.2f, 1f) / d
        p.input.moveX = dx * k
        p.input.moveZ = dz * k
        p.face.set(dx, 0f, dz)
    }

    companion object {
        /** Duración exacta del festejo: ni un segundo de más antes del saque. */
        const val DURATION = 1.2f
        private const val CONCEDED_PACE = 0.42f
        private const val SOLO_TIME = 0.62f
        private const val NEAR_MATE = 4.2f
        private const val CLOSE_MATE = 3.0f
        const val FIVE_GAP = 0.98f
        const val BUMP_GAP = 0.80f
        private const val MEET_PACE = 0.85f
    }
}
