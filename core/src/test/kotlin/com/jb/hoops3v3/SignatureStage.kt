package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.Signature
import com.jb.hoops3v3.physics.Court

/** Monta cada jugada de autor con los mismos botones del partido. Un [tick] por cuadro de 60 Hz. */
class SignatureStage(val kind: Signature, private val round: Int = 0, val session: GameSession = open(round), tired: Boolean = false) {
    val hero: Player = session.players[0]
    val foe: Player = session.players[3]

    /** Quien hace la jugada: el defensor en el tapón. */
    val star: Player = if (kind == Signature.BLOCK_CHASEDOWN_PIN) foe else hero
    var frame = 0
        private set
    private var pressed = -1
    private var second = -1
    private val side = if (round % 2 == 0) 1f else -1f
    private val nudge = (round / 2) * 0.07f

    init {
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) {
            p.place(-6.5f + 2.6f * p.index, 11.4f)
            p.input.clear()
        }
        hero.place(0f, 9.5f)
        session.match.onSecured(hero)
        session.handler.give(hero)
        session.takeControl(hero)
        session.step(Court.DT, brains = false)
        when (kind) {
            Signature.DUNK_360_SPIN -> hero.place((3.4f + nudge) * side, Court.HOOP_Z + 3.4f)
            Signature.DUNK_WINDMILL_EXTREME -> hero.place(0.35f * side, Court.HOOP_Z + 4.8f + nudge)
            Signature.DUNK_POSTERIZER -> {
                hero.place(0.5f * side, Court.HOOP_Z + 4.6f + nudge)
                foe.place(0.35f * side, Court.HOOP_Z + 1.25f)
            }
            Signature.LAYUP_JELLY_360 -> {
                hero.place((4.0f + nudge) * side, Court.HOOP_Z + 1.9f)
                foe.place(0.75f * side, Court.HOOP_Z + 1.35f)
            }
            Signature.SHAMMGOD_BREAK -> {
                hero.place(1.2f * side, 9.6f + nudge)
                foe.place(1.0f * side, 6.2f)
            }
            Signature.BLOCK_CHASEDOWN_PIN -> {
                hero.place((3.9f + nudge) * side, Court.HOOP_Z + 1.9f)
                // Por detrás y del lado de la mano que lleva el balón.
                foe.place((4.55f + nudge) * side, Court.HOOP_Z + if (side > 0f) 1.35f else 2.75f)
            }
            Signature.STEPBACK_FADE_SIGNATURE -> {
                hero.place(1.2f * side, Court.HOOP_Z + 7.0f + 0.4f * nudge)
                foe.place(1.0f * side, Court.HOOP_Z + 5.7f)
            }
            Signature.NONE -> Unit
        }
        val d = hero.hoopDistance
        hero.yaw = kotlin.math.atan2(-hero.pos.x / d, (Court.HOOP_Z - hero.pos.z) / d)
        foe.yaw = if (star === foe) hero.yaw else hero.yaw + Math.PI.toFloat()
        session.handler.give(hero)
        session.handler.enterHand()
        // Sin aire no hay exhibición: el mismo carril acaba en un mate corriente.
        if (tired) repeat(8) { session.balance.onFeint(hero) }
    }

    private fun toHoop(p: Player, k: Float = 1f) {
        val d = p.hoopDistance.coerceAtLeast(0.01f)
        p.input.moveX = (Court.HOOP_X - p.pos.x) / d * k
        p.input.moveZ = (Court.HOOP_Z - p.pos.z) / d * k
    }

    private fun chase(p: Player, x: Float, z: Float) {
        val dx = x - p.pos.x
        val dz = z - p.pos.z
        val d = kotlin.math.sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
        p.input.moveX = dx / d
        p.input.moveZ = dz / d
    }

    /** Pulsa TIRO en cuanto la situación da el tiro que busca y lo suelta en el punto. */
    private fun shoot(ready: Boolean, bias: Float = 0f) {
        if (pressed < 0 && ready && hero.balanced) {
            session.pressPrimary(hero)
            pressed = frame
        }
        if (pressed >= 0 && hero.shooting && !hero.grounded && hero.holdTime < 0f) session.releasePrimary(hero, GameSession.TAP_TIME + hero.optimalAir + bias)
    }

    fun tick(brains: Boolean = false) {
        frame++
        session.match.renewClock()
        when (kind) {
            Signature.DUNK_360_SPIN, Signature.DUNK_WINDMILL_EXTREME -> {
                toHoop(hero)
                shoot(hero.hoopDistance < 2.9f)
            }
            Signature.DUNK_POSTERIZER -> {
                toHoop(hero)
                foe.input.clear()
                shoot(hero.hoopDistance < 2.9f)
            }
            Signature.LAYUP_JELLY_360 -> {
                toHoop(hero)
                foe.input.clear()
                shoot(hero.hoopDistance < 3.1f)
                if (hero.move == Move.LAYUP && !hero.grounded && hero.airTime > 0.06f && second < 0) {
                    second = frame
                    session.pressSecondary(hero)
                }
            }
            Signature.SHAMMGOD_BREAK -> {
                hero.input.moveZ = -1f
                hero.input.moveX = 0.25f * side
                if (second < 0 && hero.distanceTo(foe) < 3.9f) {
                    session.pressSecondary(hero)
                    second = frame
                } else if (second > 0 && hero.signature == Signature.NONE && session.signatures.started[kind.ordinal] == 0 && hero.move == Move.NONE) session.pressSecondary(hero)
            }
            Signature.BLOCK_CHASEDOWN_PIN -> {
                toHoop(hero, 0.86f)
                shoot(hero.hoopDistance < 3.0f)
                chase(foe, hero.pos.x, hero.pos.z)
                if (second < 0 && hero.move == Move.LAYUP && !hero.grounded && hero.airTime > 0.01f) {
                    second = frame
                    foe.jump(Move.BLOCK)
                }
            }
            Signature.STEPBACK_FADE_SIGNATURE -> {
                foe.input.clear()
                if (second < 0) {
                    toHoop(hero, 0.35f)
                    if (frame == 6) {
                        val d = hero.hoopDistance
                        hero.input.moveX = (hero.pos.x - Court.HOOP_X) / d
                        hero.input.moveZ = (hero.pos.z - Court.HOOP_Z) / d
                        session.pressSecondary(hero)
                        second = frame
                    }
                } else {
                    if (frame > second + 6) hero.input.clear()
                    shoot(frame > second + 10 && hero.move == Move.NONE || hero.move == Move.STEP_BACK && hero.feint > 0.85f)
                }
            }
            Signature.NONE -> Unit
        }
        repeat(4) { session.step(Court.DT, brains) }
    }

    companion object {
        fun open(seed: Int): GameSession {
            val session = GameSession(MatchConfig(target = 999, userControlled = true, seed = 1900 + seed))
            var guard = 0
            while ((session.match.phase != Phase.LIVE_PLAY || session.inbounding) && guard++ < 6000) {
                session.controlled?.let { if (session.match.phase == Phase.INBOUND_CHECK && session.hasBall(it)) session.pressPass(it) }
                session.step(Court.DT)
            }
            return session
        }
    }
}
