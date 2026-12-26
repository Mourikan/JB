package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.sqrt

/** Lo que hace cada jugador mientras dura el festejo. */
enum class Celebration {
    NONE,

    /** Equipo que anotó: lo celebra donde está. */
    CELEBRATE,

    /** Los que la encajaron: vuelven a su sitio. */
    CONCEDED
}

/** Los 1.2 s que siguen a una canasta. Solo escribe intenciones de marcha y mirada; el saque llega en cuanto termina. */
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

    fun roleOf(p: Player): Celebration = if (active) roles[p.index] else Celebration.NONE

    fun reset() {
        active = false
        scorer = null
        roles.fill(Celebration.NONE)
        for (p in session.players) p.face.setZero()
    }

    /** Canasta válida de [by] para [team]. [bust]: se pasó de 21 y es el rival quien sonríe. */
    fun begin(by: Player?, team: Int, bust: Boolean) {
        reset()
        active = true
        time = 0f
        val happy = if (bust) 1 - team else team
        for (p in session.players) roles[p.index] = if (p.team == happy) Celebration.CELEBRATE else Celebration.CONCEDED
        if (!bust) scorer = by
    }

    fun step(dt: Float) {
        if (!active) return
        time += dt
        for (p in session.players) {
            p.face.setZero()
            if (!p.active) continue
            when (roles[p.index]) {
                Celebration.CELEBRATE -> p.face.set(-p.pos.x * 0.4f, 0f, Court.LENGTH * 0.75f - p.pos.z)
                Celebration.CONCEDED -> walk(p)
                Celebration.NONE -> Unit
            }
        }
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
    }
}
