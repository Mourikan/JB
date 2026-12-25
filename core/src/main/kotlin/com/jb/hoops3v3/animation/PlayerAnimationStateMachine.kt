package com.jb.hoops3v3.animation

import com.jb.hoops3v3.gameplay.Celebration
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.DribbleStyle
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.OffBall
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Estado visible de un jugador: qué clip suena en las piernas y cuál en el tronco y los brazos.
 *
 * Prioridad de la capa superior: acción en curso, festejo, gesto aún bloqueado por [actionLockTimer], balón en las manos,
 * recepción, acompañamiento del tiro, intención sin balón y, por último, la marcha. Un gesto transitorio (pase, recepción,
 * finta, manotazo, festejo) no lo pisa la marcha hasta que se ha visto entero, mientras las piernas siguen a lo suyo.
 */
class PlayerAnimationStateMachine {
    var lower = Clip.IDLE_ATHLETIC_BREATHE
        private set
    var upper = Clip.IDLE_ATHLETIC_BREATHE
        private set

    /** Segundos que el gesto de arriba sigue siendo intocable para la marcha y las esperas. */
    var actionLockTimer = 0f
        private set

    private var hadBall = false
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
        actionLockTimer = 0f
        hadBall = false
        lower = Clip.IDLE_ATHLETIC_BREATHE
        upper = Clip.IDLE_ATHLETIC_BREATHE
    }

    fun update(dt: Float, rig: ClipRig) {
        val s = rig.session
        val p = rig.p
        if (p.move != move || p.moveTime < moveTime) {
            if (p.move == Move.BLOCK) leap = leapFor(s, p)
        }
        move = p.move
        moveTime = p.moveTime
        observe(dt, rig)

        actionLockTimer = max(actionLockTimer - dt, 0f)

        val whole = gesture(rig)
        // Al soltar el pase empieza a contar el acompañamiento.
        if (hadBall && !rig.hasBall && passing(upper)) actionLockTimer = PASS_LOCK
        hadBall = rig.hasBall
        if (whole != null) {
            rig.moveClock = p.moveTime
            raise(whole)
            lower = when {
                // El tiro ya salió y los pies tocaron suelo: las piernas quedan libres.
                whole == Clip.PASS_CHEST_SNAP || whole == Clip.PASS_BOUNCE_LOW -> if (p.grounded) whole else Clip.JUMPER_CLEAN
                p.grounded && !rig.hasBall && whole.number in 20..29 -> stride(rig)
                p.move == Move.GATHER && whole == Clip.LAYUP_FINGER_ROLL -> Clip.SPRINT_LEAN
                else -> whole
            }
            if (whole.number in 20..29) released = whole
            return
        }
        rig.moveClock += dt
        val party = if (p.grounded) celebration(rig) else null
        if (party != null) {
            raise(party)
            lower = party
            return
        }
        lower = if (p.grounded) stride(rig) else Clip.JUMPER_CLEAN
        val next = carry(rig)
        if (next != upper && !(actionLockTimer > 0f && holds(rig, next))) raise(next)
    }

    /** Cambia el gesto de arriba y lo protege el tiempo que necesita para leerse. */
    private fun raise(next: Clip) {
        if (next == upper) return
        upper = next
        actionLockTimer = when (next) {
            Clip.PASS_CHEST_SNAP, Clip.PASS_BOUNCE_LOW, Clip.PASS_OVERHEAD_LOB, Clip.HANDOFF_PITCH -> PASS_LOCK
            Clip.CATCH_ABSORB -> CATCH_TIME
            Clip.STEAL_POKE_LUNGE, Clip.ANKLE_BREAKER_STUMBLE, Clip.STEAL_WHIFF_RECOIL -> 0.30f
            Clip.JAB_STEP_FAKE, Clip.PUMP_FAKE_SELL, Clip.CROSSOVER_KILLER, Clip.BETWEEN_THE_LEGS, Clip.BEHIND_THE_BACK,
            Clip.SHAMMGOD, Clip.HESI_STUTTER, Clip.SPIN_MOVE_360, Clip.STEP_BACK_SNATCH, Clip.CATCH_PREPARE -> 0.26f
            Clip.CALL_FOR_PASS, Clip.OFFBALL_V_CUT, Clip.OFFBALL_REPOSITION_JOG, Clip.OFFBALL_DENY_STANCE -> 0.34f
            else -> if (next.number in 46..52) 0.45f else 0f
        }
    }

    private fun passing(clip: Clip) = clip.number in 40..43

    /** El gesto protegido sigue teniendo sentido frente a [next]: el balón cambió de manos o llega un pase y ya no. */
    private fun holds(rig: ClipRig, next: Clip): Boolean = when (upper) {
        Clip.PASS_CHEST_SNAP, Clip.PASS_BOUNCE_LOW, Clip.PASS_OVERHEAD_LOB, Clip.HANDOFF_PITCH, Clip.STEAL_POKE_LUNGE -> !rig.hasBall
        Clip.CATCH_ABSORB -> rig.hasBall && !rig.session.handler.dribbling
        Clip.JAB_STEP_FAKE, Clip.PUMP_FAKE_SELL -> rig.hasBall && !rig.session.handler.dribbling
        Clip.CROSSOVER_KILLER, Clip.BETWEEN_THE_LEGS, Clip.BEHIND_THE_BACK, Clip.SHAMMGOD, Clip.HESI_STUTTER, Clip.SPIN_MOVE_360,
        Clip.STEP_BACK_SNATCH -> rig.hasBall
        Clip.CATCH_PREPARE -> !rig.hasBall
        Clip.CALL_FOR_PASS, Clip.OFFBALL_V_CUT, Clip.OFFBALL_REPOSITION_JOG, Clip.OFFBALL_DENY_STANCE -> !rig.hasBall && next != Clip.CATCH_PREPARE
        // Terminado el festejo empieza otra jugada.
        else -> upper.number !in 46..52
    }

    private fun celebration(rig: ClipRig): Clip? {
        val party = rig.session.celebration
        return when (party.roleOf(rig.p)) {
            Celebration.NONE -> null
            // Si el partido acabó con esa canasta, el choque da paso al puño en alto.
            Celebration.HIGH_FIVE -> if (party.contactTime > MEET_TIME) Clip.CELEBRATION_STREET else Clip.HIGH_FIVE_DAP
            Celebration.CHEST_BUMP -> if (party.contactTime > MEET_TIME) Clip.CELEBRATION_STREET else Clip.CHEST_BUMP
            Celebration.THREE -> Clip.CELEB_THREE_POINTER
            Celebration.ROAR -> Clip.CELEB_DUNK_ROAR
            Celebration.POINT -> Clip.CELEB_POINT_ASSIST
            Celebration.CHEER -> Clip.CELEBRATION_STREET
            Celebration.CONCEDED -> Clip.REACT_CONCEDED
        }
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
            Move.BUMP -> Clip.CHEST_BUMP
            Move.NONE -> when {
                p.slip > 0f -> Clip.ANKLE_BREAKER_STUMBLE
                !rig.hasBall && (p.jolted > 0f || upper == Clip.STEAL_JOLT && p.recovery > 0f) -> Clip.STEAL_JOLT
                p.boxing > 0f && !rig.hasBall && p.grounded -> Clip.BOX_OUT_SWIM
                p.recovery > 0f -> Clip.STEAL_WHIFF_RECOIL
                p.bumped > 0f && p.grounded && s.match.phase == Phase.LIVE_PLAY && (rig.hasBall || actionLockTimer <= 0f) ->
                    if (!rig.hasBall) Clip.BODY_CHECK_WALL else if (s.handler.dribbling) Clip.BUMP_ABSORB else null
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
            p.reaching || pass != null && s.players[pass.from].team != p.team -> Clip.PASS_INTERCEPT_LEAP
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
        if (!p.grounded || p.prone || p.speed < 1.4f) return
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
            p.heavy > 0f || sinceLanding < 0.30f || p.guardPress >= 0f -> Clip.LANDING_SQUASH
            sinceCut < 0.26f -> Clip.CUT_EXPLOSIVE
            sinceBrake < 0.28f -> Clip.HARD_BRAKE_PLANT
            rig.hasBall && !dribbling -> held(rig)
            p.offBall == OffBall.V_CUT && p.speed < 3.2f -> Clip.OFFBALL_V_CUT
            p.speed > (if (lower == Clip.SPRINT_LEAN) 2.95f else 3.40f) -> Clip.SPRINT_LEAN
            dribbling -> bounce(rig)
            boxingOut(s, p) -> Clip.BOX_OUT_SEAL
            contesting(s, p) -> Clip.CLOSEOUT_CONTEST
            p.offBall == OffBall.DENY -> Clip.OFFBALL_DENY_STANCE
            p.offBall == OffBall.CALL && p.speed < 2.0f -> Clip.CALL_FOR_PASS
            p.offBall == OffBall.REPOSITION && p.speed > 0.35f -> Clip.OFFBALL_REPOSITION_JOG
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
            !s.handler.dribbling -> held(rig)
            else -> bounce(rig)
        }
        val coming = s.passes.active?.to == p.index
        if (coming && incoming(rig) < CATCH_RANGE) return Clip.CATCH_PREPARE
        if (rig.follow < ClipRig.FOLLOW_TIME) return released
        // El pase aún está lejos: sigue con lo que hacía hasta abrir las manos.
        if (coming) return if (upper.number in 55..58 || upper == Clip.CATCH_PREPARE) upper else Clip.CALL_FOR_PASS
        when (p.offBall) {
            OffBall.CALL -> return Clip.CALL_FOR_PASS
            OffBall.V_CUT -> return Clip.OFFBALL_V_CUT
            OffBall.REPOSITION -> if (p.speed > 0.35f) return Clip.OFFBALL_REPOSITION_JOG
            OffBall.DENY -> return Clip.OFFBALL_DENY_STANCE
            OffBall.NONE -> Unit
        }
        val legs = lower
        // Los brazos acompañan a las piernas salvo que estén esperando un pase o acabando un tiro.
        return if (legs == Clip.JUMPER_CLEAN) Clip.LANDING_SQUASH else legs
    }

    /** Balón agarrado: recién recibido, con el bote por gastar o ya gastado. */
    private fun held(rig: ClipRig): Clip = when {
        catching(rig) -> Clip.CATCH_ABSORB
        rig.p.hasDribbled -> Clip.PIVOT_PROTECT_HOLD
        else -> Clip.TRIPLE_THREAT_STANCE
    }

    /** Metros del balón que llega al pecho del receptor. */
    private fun incoming(rig: ClipRig): Float {
        val b = rig.ball
        val y = b.y - 1.25f
        return sqrt(b.x * b.x + y * y + b.z * b.z)
    }

    private fun catching(rig: ClipRig) = rig.session.handler.heldClock < CATCH_TIME && rig.p.grounded && rig.p.move == Move.NONE

    /** El cuerpo bota como bota el balón. */
    private fun bounce(rig: ClipRig): Clip = when (rig.session.handler.style) {
        DribbleStyle.SIZE_UP -> Clip.SIZE_UP_BOUNCE
        DribbleStyle.CRUISE -> Clip.DRIBBLE_CRUISE
        DribbleStyle.LOW -> Clip.DRIBBLE_LOW_ATTACK
        DribbleStyle.PROTECT -> Clip.PROTECT_BODY_DRIBBLE
    }

    private fun boxingOut(s: GameSession, p: Player): Boolean =
        p.input.body && s.handler.owner == null && s.world.ball.pos.y > 1f && p.distanceTo(s.foeOf(p)) < 2.5f

    private fun contesting(s: GameSession, p: Player): Boolean {
        val shooter = s.handler.owner ?: return false
        if (shooter.team == p.team || shooter.distanceTo(p) > 2.7f) return false
        return s.contest.closingOut(p) || shooter.move == Move.GATHER || shooter.move == Move.PUMP_FAKE || shooter.move == Move.JUMP_SHOT
    }

    private companion object {
        const val PASS_LOCK = 0.34f
        const val CATCH_TIME = 0.28f
        const val CATCH_RANGE = 2.5f
        const val MEET_TIME = 0.95f
        const val WINDMILL_FROM = 1.92f
        const val PIN_RANGE = 1.9f
        const val CUT_ACCEL = 6.6f
        const val BRAKE_ACCEL = 7.2f
    }
}
