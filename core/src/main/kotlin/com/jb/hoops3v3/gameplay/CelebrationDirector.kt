package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Lo que hace cada jugador mientras dura el festejo. */
enum class Celebration {
    NONE,

    /** Dos compañeros se encuentran y chocan la mano arriba y abajo. */
    HIGH_FIVE,

    /** Dos compañeros saltan y se dan pecho contra pecho. */
    CHEST_BUMP,

    /** Triple: brazo al cielo con tres dedos. */
    THREE,

    /** Clavada: golpes en el pecho y rugido. */
    ROAR,

    /** Bandeja, gancho o media distancia: puño abajo y dedo al que asistió. */
    POINT,

    /** El tercero del equipo: puño en alto. */
    CHEER,

    /** Los que la encajaron. */
    CONCEDED
}

/**
 * Lleva a los seis durante los 1.35 s que siguen a una canasta. Solo escribe intenciones: carrera, choque y salto los
 * resuelve el motor de 240 Hz. Los que encajan trotan a su sitio del saque, que llega en cuanto termina el festejo.
 */
class CelebrationDirector(private val session: GameSession) {
    private val roles = Array(GameSession.TEAM * 2) { Celebration.NONE }
    private val spot = Vector3()

    /** Segundos desde la canasta. */
    var time = 0f
        private set
    var active = false
        private set

    var scorer: Player? = null
        private set

    /** Con quién se encuentra el anotador. */
    var partner: Player? = null
        private set
    var assister: Player? = null
        private set

    /** Segundos desde que chocaron las manos o los pechos; negativo si aún no. */
    var contactTime = -1f
        private set

    /** Choques desde el inicio del partido y lugar del último: chispazo y palmada. */
    var claps = 0
        private set
    val clapPoint = Vector3()
    private var lowClap = false

    fun roleOf(p: Player): Celebration = if (active) roles[p.index] else Celebration.NONE

    /** Compañero con el que [p] está festejando. */
    fun mateOf(p: Player): Player? = if (p === scorer) partner else if (p === partner) scorer else null

    fun reset() {
        active = false
        scorer = null
        partner = null
        assister = null
        contactTime = -1f
        roles.fill(Celebration.NONE)
        for (p in session.players) {
            p.face.setZero()
            p.rush = 1f
        }
    }

    /** Canasta válida de [by]. [bust]: se pasó de 21 y no hay nada que celebrar. */
    fun begin(by: Player?, assist: Player?, move: Move, value: Int, team: Int, bust: Boolean) {
        reset()
        active = true
        time = 0f
        lowClap = false
        for (p in session.players) roles[p.index] = if (p.team == team && !bust) Celebration.CHEER else Celebration.CONCEDED
        if (bust) {
            // El rival es quien sonríe.
            for (p in session.players) if (p.team != team) roles[p.index] = Celebration.CHEER
            return
        }
        val hero = by ?: return
        scorer = hero
        assister = assist
        partner = mateFor(hero, assist)
        val mate = partner
        if (mate != null) {
            val bump = move == Move.DUNK || move == Move.OOP || value == 2 && session.baskets % 2 == 0
            meet(if (bump) Celebration.CHEST_BUMP else Celebration.HIGH_FIVE, hero, mate)
        } else roles[hero.index] = signature(move, value)
        solo = signature(move, value)
    }

    private var solo = Celebration.POINT

    private fun signature(move: Move, value: Int) = when {
        move == Move.DUNK || move == Move.OOP -> Celebration.ROAR
        value == 2 -> Celebration.THREE
        else -> Celebration.POINT
    }

    private fun meet(kind: Celebration, a: Player, b: Player) {
        roles[a.index] = kind
        roles[b.index] = kind
    }

    /** El que asistió, si llega a tiempo; si no, el compañero más cercano a menos de 4.3 m. */
    private fun mateFor(hero: Player, assist: Player?): Player? {
        if (assist != null && assist.available && assist.distanceTo(hero) < ASSIST_RANGE) return assist
        var best: Player? = null
        var nearest = MATE_RANGE
        for (p in session.players) if (p !== hero && p.team == hero.team && p.available && p.distanceTo(hero) < nearest) {
            nearest = p.distanceTo(hero)
            best = p
        }
        return best
    }

    fun step(dt: Float) {
        if (!active) return
        time += dt
        if (contactTime >= 0f) contactTime += dt
        val hero = scorer
        val mate = partner
        for (p in session.players) {
            p.face.setZero()
            if (!p.active || p.prone) continue
            when (roles[p.index]) {
                Celebration.HIGH_FIVE, Celebration.CHEST_BUMP -> Unit
                Celebration.THREE, Celebration.ROAR -> p.face.set(-p.pos.x * 0.4f, 0f, Court.LENGTH * 0.75f - p.pos.z)
                Celebration.POINT -> assister?.takeIf { it !== p }?.let { p.face.set(it.pos).sub(p.pos) } ?: p.face.set(-p.pos.x * 0.4f, 0f, Court.LENGTH * 0.75f - p.pos.z)
                Celebration.CHEER -> {
                    walk(p, CHEER_PACE)
                    hero?.let { p.face.set(it.pos).sub(p.pos) }
                }
                Celebration.CONCEDED -> walk(p, CONCEDED_PACE)
                Celebration.NONE -> Unit
            }
            p.face.y = 0f
        }
        if (hero != null && mate != null) encounter(hero, mate)
    }

    /** Los dos corren al encuentro, frenan a la distancia justa y chocan a la vez. */
    private fun encounter(a: Player, b: Player) {
        val dx = b.pos.x - a.pos.x
        val dz = b.pos.z - a.pos.z
        val gap = max(sqrt(dx * dx + dz * dz), 0.01f)
        a.face.set(dx, 0f, dz)
        b.face.set(-dx, 0f, -dz)
        a.rush = RUSH
        b.rush = RUSH
        val bump = roles[a.index] == Celebration.CHEST_BUMP
        if (contactTime >= 0f) {
            if (!bump && !lowClap && contactTime >= DAP_TIME) {
                lowClap = true
                clap(a, b, LOW_CLAP)
            }
            return
        }
        if (bump && a.move == Move.BUMP) {
            if (a.airTime >= a.apexTime * 0.92f || gap < BUMP_GAP) {
                contactTime = 0f
                clap(a, b, CHEST_CLAP)
                // El pecho del otro los devuelve hacia atrás.
                for (p in arrayOf(a, b)) p.vel.set(p.face).nor().scl(-REBOUND).add(0f, p.vel.y, 0f)
            }
            return
        }
        val ready = a.balanced && b.balanced && a.move == Move.NONE && b.move == Move.NONE
        val closing = -((b.vel.x - a.vel.x) * dx + (b.vel.z - a.vel.z) * dz) / gap
        if (bump && ready && gap < BUMP_FROM) {
            if (time < BUMP_UNTIL) {
                // Despegan a la vez con la carrera exacta para juntar los pechos arriba.
                a.hop()
                b.hop()
                val v = max(gap - BUMP_GAP, 0f) / 2f / a.apexTime
                a.vel.set(dx / gap * v, a.vel.y, dz / gap * v)
                b.vel.set(-dx / gap * v, b.vel.y, -dz / gap * v)
                return
            }
            meet(Celebration.HIGH_FIVE, a, b)
        }
        if (!bump && ready && gap < CLAP_GAP + max(closing, 0f) * REACTION) {
            contactTime = 0f
            clap(a, b, HIGH_CLAP)
            return
        }
        if (time > GIVE_UP && time + (gap - CLAP_GAP) / max(closing, 0.5f) > LAST_CLAP) {
            // No llegan: cada uno lo celebra donde está.
            roles[a.index] = solo
            roles[b.index] = Celebration.CHEER
            a.rush = 1f
            b.rush = 1f
            partner = null
            return
        }
        // Velocidad máxima desde la que aún se frena a la distancia del choque.
        val left = max(gap - if (bump) 0.9f else CLAP_GAP - 0.08f, 0f) / 2f
        val pace = MathUtils.clamp(sqrt(2f * BRAKING * left) / Player.MAX_SPEED, 0f, 1f)
        val side = clearPath(a, b, dx / gap, dz / gap, gap)
        val ux = dx / gap
        val uz = dz / gap
        a.input.moveX = (ux - uz * side) * pace
        a.input.moveZ = (uz + ux * side) * pace
        b.input.moveX = (-ux - uz * side) * pace
        b.input.moveZ = (-uz + ux * side) * pace
    }

    /** Quien esté en medio se aparta y los dos lo rodean por el mismo lado. Devuelve cuánto se abren. */
    private fun clearPath(a: Player, b: Player, ux: Float, uz: Float, gap: Float): Float {
        var open = 0f
        for (q in session.players) {
            if (q === a || q === b || !q.active) continue
            val x = q.pos.x - a.pos.x
            val z = q.pos.z - a.pos.z
            val along = x * ux + z * uz
            if (along < -0.3f || along > gap + 0.3f) continue
            val across = -x * uz + z * ux
            if (abs(across) > PATH_WIDTH) continue
            val side = if (across >= 0f) 1f else -1f
            q.input.moveX = -uz * side * STEP_ASIDE
            q.input.moveZ = ux * side * STEP_ASIDE
            open = -side * 0.55f * (1f - abs(across) / PATH_WIDTH)
        }
        return open
    }

    private fun clap(a: Player, b: Player, height: Float) {
        clapPoint.set(a.pos).add(b.pos).scl(0.5f)
        clapPoint.y = (a.pos.y + b.pos.y) / 2f + height
        claps++
    }

    /** Trote hacia su sitio del próximo saque. */
    private fun walk(p: Player, pace: Float) {
        if (!session.checkSpot(p, session.match.possession, spot)) return
        val dx = spot.x - p.pos.x
        val dz = spot.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (d < 0.25f) return
        val k = pace * MathUtils.clamp(d, 0.2f, 1f) / d
        p.input.moveX = dx * k
        p.input.moveZ = dz * k
    }

    companion object {
        /** Duración exacta del festejo: ni un segundo de más antes del saque. */
        const val DURATION = 1.35f
        const val HIGH_CLAP = 1.80f
        const val LOW_CLAP = 1.12f
        const val CHEST_CLAP = 1.36f

        /** Del choque alto al bajo. */
        const val DAP_TIME = 0.26f

        /** Separación de los cuerpos al chocar las manos. */
        const val CLAP_GAP = 1.02f
        const val BUMP_GAP = 0.40f
        private const val MATE_RANGE = 4.3f
        private const val ASSIST_RANGE = 5.2f
        private const val BUMP_FROM = 1.45f

        /** Más tarde ya no daría tiempo a caer antes del saque. */
        private const val BUMP_UNTIL = 0.85f
        private const val GIVE_UP = 0.95f

        /** Un choque más tardío ya no se vería antes del saque. */
        private const val LAST_CLAP = 1.25f
        private const val RUSH = 1.7f
        private const val PATH_WIDTH = 0.95f
        private const val STEP_ASIDE = 0.7f
        private const val REACTION = 0.012f
        private const val REBOUND = 1.1f
        private const val BRAKING = 12f
        private const val CONCEDED_PACE = 0.42f
        private const val CHEER_PACE = 0.38f
    }
}
