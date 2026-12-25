package com.jb.hoops3v3.animation

import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.sqrt

/** Elige qué clip suena en las piernas y cuál en el tronco y los brazos a partir de lo que ocurre en el partido. */
class ClipSelector {
    var lower = Clip.IDLE_ATHLETIC_BREATHE
        private set
    var upper = Clip.IDLE_ATHLETIC_BREATHE
        private set

    private var move = Move.NONE
    private var moveTime = 0f
    private var grounded = true

    /** Variante decidida al empezar el salto: no cambia a mitad de vuelo. */
    private var leap = Clip.BLOCK_SWAT_ONE_HAND
    private var released = Clip.JUMPER_CLEAN
    private var sinceLanding = 9f
    private var sinceBrake = 9f
    private var sinceCut = 9f

    fun reset(p: Player) {
        move = Move.NONE
        moveTime = 0f
        grounded = p.grounded
        sinceLanding = 9f
        sinceBrake = 9f
        sinceCut = 9f
    }

    fun select(dt: Float, rig: ClipRig) {
        val s = rig.session
        val p = rig.p
        if (p.move != move || p.moveTime < moveTime) {
            if (p.move == Move.BLOCK) leap = leapFor(s, p)
        }
        move = p.move
        moveTime = p.moveTime
        observe(dt, rig)

        val whole = gesture(rig)
        if (whole != null) {
            upper = whole
            lower = when {
                // El tiro ya salió y los pies tocaron suelo: las piernas quedan libres.
                whole == Clip.PASS_CHEST_SNAP || whole == Clip.PASS_BOUNCE_LOW -> if (p.grounded) whole else Clip.JUMPER_CLEAN
                p.grounded && !rig.hasBall && whole.number in 20..29 -> stride(rig)
                p.move == Move.GATHER && whole == Clip.LAYUP_FINGER_ROLL -> Clip.SPRINT_LEAN
                else -> whole
            }
            if (whole.number in 20..29 || whole.number in 40..42) released = whole
            return
        }
        lower = if (p.grounded) stride(rig) else Clip.JUMPER_CLEAN
        upper = carry(rig)
    }

    /** Gestos de cuerpo entero dictados por la acción en curso. */
    private fun gesture(rig: ClipRig): Clip? {
        val s = rig.session
        val p = rig.p
        return when (p.move) {
            Move.FALLEN -> Clip.KNOCKDOWN_NATURAL
            Move.DIVE -> Clip.HUSTLE_DIVE_LAYOUT
            Move.GATHER -> if (p.attackingRim()) Clip.LAYUP_FINGER_ROLL else Clip.JUMPER_CLEAN
            Move.PUMP_FAKE -> Clip.PUMP_FAKE_SELL
            Move.JUMP_SHOT -> if (p.fading) Clip.FADEAWAY_JUMPER else Clip.JUMPER_CLEAN
            Move.LAYUP -> if (p.reverse) Clip.LAYUP_REVERSE else Clip.LAYUP_FINGER_ROLL
            Move.CLUTCH -> Clip.DOUBLE_CLUTCH_JELLY
            Move.HOOK -> Clip.STANDING_HOOK
            Move.DUNK -> dunkFor(s, p)
            Move.OOP -> Clip.ALLEY_OOP_CATCH_SLAM
            Move.BLOCK -> {
                if (rig.hasBall && leap != Clip.PASS_INTERCEPT_LEAP) leap = Clip.REBOUND_SNATCH_TWO_HAND
                leap
            }
            Move.LOB -> Clip.PASS_OVERHEAD_LOB
            Move.PASS -> if (s.passes.low) Clip.PASS_BOUNCE_LOW else Clip.PASS_CHEST_SNAP
            Move.HANDOFF -> Clip.HANDOFF_PITCH
            Move.CROSSOVER -> when (p.dribble) {
                Dribble.BETWEEN_THE_LEGS -> Clip.BETWEEN_THE_LEGS
                Dribble.BEHIND_THE_BACK -> Clip.BEHIND_THE_BACK
                Dribble.SHAMMGOD -> Clip.SHAMMGOD
                else -> Clip.CROSSOVER_KILLER
            }
            Move.HESI -> Clip.HESI_STUTTER
            Move.SPIN -> Clip.SPIN_MOVE_360
            Move.STEP_BACK -> Clip.STEP_BACK_SNATCH
            Move.JAB -> Clip.JAB_STEP_FAKE
            Move.STEAL -> Clip.STEAL_POKE_LUNGE
            Move.FOUL -> Clip.HARD_FOUL_WRAP
            Move.NONE -> when {
                p.slip > 0f -> Clip.ANKLE_BREAKER_STUMBLE
                p.recovery > 0f -> Clip.STEAL_WHIFF_RECOIL
                p.grounded && s.match.phase == Phase.SCORE_CELEBRATION && s.scorer === p -> Clip.CELEBRATION_STREET
                else -> null
            }
        }
    }

    private fun dunkFor(s: GameSession, p: Player): Clip = when {
        s.aerial.lob?.catcherId == p.index || upper == Clip.ALLEY_OOP_CATCH_SLAM && p.moveTime > 0f -> Clip.ALLEY_OOP_CATCH_SLAM
        p.index % 3 == 2 -> Clip.DUNK_TWO_HAND_POWER
        p.leapDistance > WINDMILL_FROM -> Clip.DUNK_WINDMILL
        else -> Clip.DUNK_TOMAHAWK_ONE_HAND
    }

    private fun leapFor(s: GameSession, p: Player): Clip {
        val ball = s.world.ball
        val pass = s.passes.active
        return when {
            pass != null && s.players[pass.from].team != p.team -> Clip.PASS_INTERCEPT_LEAP
            s.handler.owner == null && !s.shotLive -> Clip.REBOUND_SNATCH_TWO_HAND
            // En carrera junto al tablero: a por la bandeja contra el cristal.
            p.hoopDistance < PIN_RANGE && p.speed > 1.4f && ball.pos.z < Court.HOOP_Z + 1.6f -> Clip.BLOCK_PIN_BACKBOARD
            else -> Clip.BLOCK_SWAT_ONE_HAND
        }
    }

    /** Apoyos bruscos que las piernas acusan durante un instante. */
    private fun observe(dt: Float, rig: ClipRig) {
        val p = rig.p
        sinceLanding += dt
        sinceBrake += dt
        sinceCut += dt
        if (p.grounded && !grounded) sinceLanding = 0f
        grounded = p.grounded
        if (!p.grounded || p.prone || p.speed < 1.8f) return
        val v = p.speed
        val a = p.accel
        val along = (a.x * p.vel.x + a.z * p.vel.z) / v
        val ax = a.x - p.vel.x / v * along
        val az = a.z - p.vel.z / v * along
        val across = sqrt(ax * ax + az * az)
        if (across > CUT_ACCEL && sinceCut > 0.55f) {
            sinceCut = 0f
            val l = max(a.len(), 1e-3f)
            rig.cutRight = a.dot(p.right) / l
            rig.cutFront = a.dot(p.forward) / l
        } else if (along < -BRAKE_ACCEL && across < 0.5f * -along && v > 2.4f && sinceBrake > 0.6f) sinceBrake = 0f
    }

    private fun guarding(rig: ClipRig): Boolean {
        val owner = rig.session.handler.owner
        return rig.p.input.body || owner != null && owner.team != rig.p.team && rig.p.distanceTo(owner) < 4.5f
    }

    /** Marcha de las piernas cuando ningún gesto las reclama. Histéresis en cada frontera. */
    private fun stride(rig: ClipRig): Clip {
        val s = rig.session
        val p = rig.p
        val dribbling = rig.hasBall && s.handler.dribbling
        return when {
            sinceLanding < 0.30f || p.guardPress >= 0f -> Clip.LANDING_SQUASH
            sinceCut < 0.26f -> Clip.CUT_EXPLOSIVE
            sinceBrake < 0.28f -> Clip.HARD_BRAKE_PLANT
            rig.hasBall && !dribbling -> if (catching(rig)) Clip.CATCH_ABSORB else Clip.TRIPLE_THREAT_STANCE
            dribbling && attackingLow(p) -> Clip.DRIBBLE_LOW_ATTACK
            p.speed > (if (lower == Clip.SPRINT_LEAN) 3.6f else 4.2f) -> Clip.SPRINT_LEAN
            dribbling -> if (p.speed > (if (lower == Clip.SIZE_UP_BOUNCE) 0.7f else 0.4f)) Clip.DRIBBLE_CRUISE else Clip.SIZE_UP_BOUNCE
            boxingOut(s, p) -> Clip.BOX_OUT_SEAL
            contesting(s, p) -> Clip.CLOSEOUT_CONTEST
            guarding(rig) -> Clip.DEFENSE_STANCE_SLIDE
            p.speed > (if (lower == Clip.JOG_OFFBALL) 0.3f else 0.5f) -> Clip.JOG_OFFBALL
            else -> Clip.IDLE_ATHLETIC_BREATHE
        }
    }

    /** Tronco y brazos cuando no hay gesto. */
    private fun carry(rig: ClipRig): Clip {
        val s = rig.session
        val p = rig.p
        if (rig.hasBall) return when {
            !s.handler.dribbling -> if (catching(rig)) Clip.CATCH_ABSORB else Clip.TRIPLE_THREAT_STANCE
            attackingLow(p) -> Clip.DRIBBLE_LOW_ATTACK
            p.speed > (if (upper == Clip.SIZE_UP_BOUNCE) 0.7f else 0.4f) -> Clip.DRIBBLE_CRUISE
            else -> Clip.SIZE_UP_BOUNCE
        }
        if (s.passes.active?.to == p.index) return Clip.CATCH_ABSORB
        if (rig.follow < ClipRig.FOLLOW_TIME) return released
        val legs = lower
        // Los brazos acompañan a las piernas salvo que estén esperando un pase o acabando un tiro.
        return if (legs == Clip.JUMPER_CLEAN) Clip.LANDING_SQUASH else legs
    }

    private fun catching(rig: ClipRig) = rig.session.handler.heldClock < 0.28f && rig.p.grounded && rig.p.move == Move.NONE

    /** Balón protegido o entrando en la pintura. */
    private fun attackingLow(p: Player): Boolean =
        p.input.body || p.hoopDistance < (if (upper == Clip.DRIBBLE_LOW_ATTACK) 4.4f else 3.9f) && p.speed > 1.6f && p.attackingRim()

    private fun boxingOut(s: GameSession, p: Player): Boolean =
        p.input.body && s.handler.owner == null && s.world.ball.pos.y > 1f && p.distanceTo(s.foeOf(p)) < 2.5f

    private fun contesting(s: GameSession, p: Player): Boolean {
        val shooter = s.handler.owner ?: return false
        if (shooter.team == p.team || shooter.distanceTo(p) > 2.7f) return false
        return shooter.move == Move.GATHER || shooter.move == Move.PUMP_FAKE || shooter.move == Move.JUMP_SHOT
    }

    private companion object {
        const val WINDMILL_FROM = 1.92f
        const val PIN_RANGE = 1.9f
        const val CUT_ACCEL = 8.5f
        const val BRAKE_ACCEL = 8f
    }
}
