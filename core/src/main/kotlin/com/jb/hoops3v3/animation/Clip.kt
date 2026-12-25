package com.jb.hoops3v3.animation

import com.jb.hoops3v3.animation.clips.*

/**
 * Catálogo de callejero: 61 clips numerados. El 34 y el 45 llevan además su reacción (robo al aire y derribo).
 * [fade] es la duración del fundido de entrada en segundos.
 */
enum class Clip(val number: Int, val motion: Motion, val fade: Float) {
    IDLE_ATHLETIC_BREATHE(1, IdleAthleticBreathe, 0.22f),
    TRIPLE_THREAT_STANCE(2, TripleThreatStance, 0.18f),
    JOG_OFFBALL(3, JogOffball, 0.20f),
    SPRINT_LEAN(4, SprintLean, 0.22f),
    HARD_BRAKE_PLANT(5, HardBrakePlant, 0.12f),
    CUT_EXPLOSIVE(6, CutExplosive, 0.10f),
    LANDING_SQUASH(7, LandingSquash, 0.10f),

    SIZE_UP_BOUNCE(8, SizeUpBounce, 0.22f),
    DRIBBLE_CRUISE(9, DribbleCruise, 0.20f),
    DRIBBLE_LOW_ATTACK(10, DribbleLowAttack, 0.18f),
    CROSSOVER_KILLER(11, CrossoverKiller, 0.12f),
    BETWEEN_THE_LEGS(12, BetweenTheLegs, 0.12f),
    BEHIND_THE_BACK(13, BehindTheBack, 0.12f),
    SHAMMGOD(14, Shammgod, 0.10f),
    HESI_STUTTER(15, HesiStutter, 0.14f),
    SPIN_MOVE_360(16, SpinMove360, 0.14f),
    STEP_BACK_SNATCH(17, StepBackSnatch, 0.14f),
    JAB_STEP_FAKE(18, JabStepFake, 0.12f),

    PUMP_FAKE_SELL(19, PumpFakeSell, 0.12f),
    JUMPER_CLEAN(20, JumperClean, 0.14f),
    FADEAWAY_JUMPER(21, FadeawayJumper, 0.14f),
    LAYUP_FINGER_ROLL(22, LayupFingerRoll, 0.15f),
    LAYUP_REVERSE(23, LayupReverse, 0.15f),
    DOUBLE_CLUTCH_JELLY(24, DoubleClutchJelly, 0.14f),
    STANDING_HOOK(25, StandingHook, 0.15f),
    DUNK_TOMAHAWK_ONE_HAND(26, DunkTomahawkOneHand, 0.15f),
    DUNK_WINDMILL(27, DunkWindmill, 0.15f),
    DUNK_TWO_HAND_POWER(28, DunkTwoHandPower, 0.15f),
    ALLEY_OOP_CATCH_SLAM(29, AlleyOopCatchSlam, 0.14f),

    DEFENSE_STANCE_SLIDE(30, DefenseStanceSlide, 0.20f),
    CLOSEOUT_CONTEST(31, CloseoutContest, 0.14f),
    BLOCK_SWAT_ONE_HAND(32, BlockSwatOneHand, 0.12f),
    BLOCK_PIN_BACKBOARD(33, BlockPinBackboard, 0.12f),
    STEAL_POKE_LUNGE(34, StealPokeLunge, 0.12f),
    STEAL_WHIFF_RECOIL(34, StealWhiffRecoil, 0.14f),
    PASS_INTERCEPT_LEAP(35, PassInterceptLeap, 0.12f),
    BOX_OUT_SEAL(36, BoxOutSeal, 0.18f),
    REBOUND_SNATCH_TWO_HAND(37, ReboundSnatchTwoHand, 0.14f),
    HUSTLE_DIVE_LAYOUT(38, HustleDiveLayout, 0.16f),
    HARD_FOUL_WRAP(39, HardFoulWrap, 0.14f),

    PASS_CHEST_SNAP(40, PassChestSnap, 0.12f),
    PASS_BOUNCE_LOW(41, PassBounceLow, 0.12f),
    PASS_OVERHEAD_LOB(42, PassOverheadLob, 0.13f),
    HANDOFF_PITCH(43, HandoffPitch, 0.16f),
    CATCH_ABSORB(44, CatchAbsorb, 0.16f),
    ANKLE_BREAKER_STUMBLE(45, AnkleBreakerStumble, 0.14f),
    KNOCKDOWN_NATURAL(45, KnockdownNatural, 0.12f),
    CELEBRATION_STREET(46, CelebrationStreet, 0.18f),

    HIGH_FIVE_DAP(47, HighFiveDap, 0.16f),
    CHEST_BUMP(48, ChestBump, 0.14f),
    CELEB_THREE_POINTER(49, CelebThreePointer, 0.18f),
    CELEB_DUNK_ROAR(50, CelebDunkRoar, 0.16f),
    CELEB_POINT_ASSIST(51, CelebPointAssist, 0.16f),
    REACT_CONCEDED(52, ReactConceded, 0.24f),

    PIVOT_PROTECT_HOLD(53, PivotProtectHold, 0.18f),
    CATCH_PREPARE(54, CatchPrepare, 0.12f),

    CALL_FOR_PASS(55, CallForPass, 0.20f),
    OFFBALL_V_CUT(56, OffballVCut, 0.14f),
    OFFBALL_REPOSITION_JOG(57, OffballRepositionJog, 0.20f),
    OFFBALL_DENY_STANCE(58, OffballDenyStance, 0.20f),

    PROTECT_BODY_DRIBBLE(59, ProtectBodyDribble, 0.18f),
    BUMP_ABSORB(60, BumpAbsorb, 0.07f),
    BODY_CHECK_WALL(61, BodyCheckWall, 0.08f),
    STEAL_JOLT(62, StealJolt, 0.07f),
    BOX_OUT_SWIM(63, BoxOutSwim, 0.12f)
}
