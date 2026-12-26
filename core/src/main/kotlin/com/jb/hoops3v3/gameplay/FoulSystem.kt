package com.jb.hoops3v3.gameplay

import kotlin.math.sqrt

/** Faltas intencionales y accidentales, con expulsión a la quinta y bonus desde la cuarta de equipo. */
class FoulSystem(private val session: GameSession) {

    /** Rival con balón al alcance de una falta dura. */
    fun victimFor(p: Player): Player? {
        val owner = session.handler.owner ?: return null
        if (owner.team == p.team || !p.balanced || p.distanceTo(owner) > RANGE) return null
        return owner
    }

    fun startHard(p: Player) {
        if (victimFor(p) == null || p.move != Move.NONE) return
        p.begin(Move.FOUL)
    }

    /** Abrazo en marcha: se lanza al cuerpo del rival y pita en el contacto. */
    fun step(p: Player) {
        val victim = session.handler.owner
        if (victim != null && victim.team != p.team && p.moveTime < LUNGE_TIME) {
            val dx = victim.pos.x - p.pos.x
            val dz = victim.pos.z - p.pos.z
            val d = maxOf(sqrt(dx * dx + dz * dz), 0.01f)
            p.wishX = dx / d
            p.wishZ = dz / d
            if (d < CONTACT) {
                // El empujón lo desplaza y le arranca el balón, pero no lo tira al suelo.
                victim.shock(dx / d, dz / d)
                victim.vel.x += dx / d * SHOVE
                victim.vel.z += dz / d * SHOVE
                call(p, victim)
            }
            return
        }
        p.begin(Move.NONE)
        p.recovery = MISS_RECOVERY
    }

    /** Choque contra un tirador en el aire sin haber tocado antes el balón. */
    fun onBodyContact(defender: Player, shooter: Player, closing: Float) {
        if (shooter.grounded || !shooter.shooting || closing < ACCIDENT_SPEED || shooter.contested) return
        if (defender.input.body && defender.grounded) return
        call(defender, shooter)
    }

    fun call(offender: Player, victim: Player, label: String = "FALTA") {
        if (session.match.phase != Phase.LIVE_PLAY) return
        val hard = offender.move == Move.FOUL
        val bonus = session.balance.onFoul(offender.team, hard)
        offender.fouls++
        if (offender.move == Move.FOUL) offender.begin(Move.NONE)
        val tone = session.toneFor(victim.team)
        if (offender.fouls >= LIMIT) {
            offender.ejected = true
            session.feedback.show(if (bonus) "EXPULSADO +1" else "EXPULSADO", tone)
        } else {
            session.feedback.show(if (bonus) "BONUS +1 Y BALÓN" else label, tone)
        }
        session.feedback.shake(0.8f)
        session.stopPlay(victim.team)
        if (bonus) session.match.award(victim.team)
    }

    companion object {
        const val LIMIT = 5
        const val RANGE = 1.6f
        const val HOLD_TIME = 0.30f
        private const val CONTACT = 2f * Player.BODY_RADIUS + 0.06f
        private const val SHOVE = 1.2f
        private const val LUNGE_TIME = 0.38f
        private const val ACCIDENT_SPEED = 2.1f
        private const val MISS_RECOVERY = 0.5f
    }
}
