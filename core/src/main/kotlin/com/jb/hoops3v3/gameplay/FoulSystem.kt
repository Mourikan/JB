package com.jb.hoops3v3.gameplay

import kotlin.math.sqrt

/** Faltas intencionales y accidentales, con expulsión a la quinta. */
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
                val closing = maxOf(0f, ((p.vel.x - victim.vel.x) * dx + (p.vel.z - victim.vel.z) * dz) / d)
                session.knockdown.impact(victim, HARD_IMPACT + closing, dx / d, dz / d)
                victim.vel.scl(0.35f)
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

    fun call(offender: Player, victim: Player) {
        if (session.match.phase != Phase.LIVE) return
        offender.fouls++
        if (offender.move == Move.FOUL) offender.begin(Move.NONE)
        val tone = session.toneFor(victim.team)
        if (offender.fouls >= LIMIT) {
            offender.ejected = true
            session.feedback.show("EXPULSADO", tone)
        } else {
            session.feedback.show("FALTA", tone)
        }
        session.feedback.shake(0.8f)
        session.stopPlay(victim.team)
    }

    companion object {
        const val LIMIT = 5
        const val RANGE = 1.6f
        const val HOLD_TIME = 0.30f
        private const val CONTACT = 0.74f
        private const val LUNGE_TIME = 0.38f
        private const val HARD_IMPACT = 4.0f
        private const val ACCIDENT_SPEED = 2.7f
        private const val MISS_RECOVERY = 0.5f
    }
}
