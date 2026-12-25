package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.LayeredPoseBlender.Companion.damp
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.BodyContactSystem
import com.jb.hoops3v3.gameplay.Celebration
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.OffBall
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/** Observa a un jugador, mantiene el estado físico que leen los clips y hace sonar los elegidos en [LayeredPoseBlender]. */
class AnimationController(shape: BodyShape) {
    val skeleton = Skeleton18(shape)

    /** Desfase del balón dibujado para que siga a la mano que lo lleva. */
    val ballOffset = Vector3()

    /** Clips que suenan en piernas y en tronco. */
    val lower: Clip get() = states.lower
    val upper: Clip get() = states.upper

    val actionLockTimer: Float get() = states.actionLockTimer

    /** La mano que remata o tapona va lanzada: deja estela. */
    var streaking = false
        private set

    private val rig = ClipRig(skeleton)

    /** La mano [side] va pegada al balón en este cuadro. */
    fun grips(side: Int): Boolean = rig.hasBall && rig.grip[side]
    private val states = PlayerAnimationStateMachine()
    private val blender = LayeredPoseBlender(skeleton, rig)
    private val stride = Vector3(0f, 0f, 1f)
    private val gaze = Vector3()
    private val a = Vector3()
    private var started = false

    /** Veces que el cuerpo se ha recolocado de golpe. */
    var cuts = 0
        private set
    private var following = false

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        observe(dt, session, player, playerPos, ballPos)
        // Saque o cambio de campo: corte de plano, sin arrastrar el cuerpo por el camino.
        val aligned = skeleton.root.`val`.let { it[8] * player.forward.x + it[10] * player.forward.z }
        val moved = playerPos.dst(skeleton.root.getTranslation(a))
        if (!started || moved > 0.25f + MAX_TRAVEL * dt || aligned < MathUtils.cos(min(0.12f + MAX_TURN * dt, 1.5f))) {
            started = true
            cuts++
            blender.reset(player)
            states.reset(player)
            ballOffset.setZero()
        }
        states.update(dt, rig)
        look(session, player, ballPos)
        blender.play(dt, states.lower, states.upper, playerPos, gaze)
        stepBallOffset(dt, session, player)
        val dunking = player.move == Move.DUNK && player.airTime > player.apexTime * 0.35f
        streaking = !player.grounded && (dunking || session.blocker === player && session.blockAge < 0.30f)
    }

    private fun observe(dt: Float, session: GameSession, p: Player, at: Vector3, ballPos: Vector3) {
        rig.session = session
        rig.p = p
        rig.clock += dt
        rig.hasBall = session.hasBall(p)
        val releasing = p.shooting || p.move == Move.PASS || p.move == Move.LOB || p.move == Move.HANDOFF
        if (releasing && rig.hasBall) {
            rig.follow = 0f
            following = true
        } else {
            rig.follow += dt
            // Recuperar el balón corta el acompañamiento.
            if (rig.hasBall) following = false
            if (!following) rig.follow = max(rig.follow, 9f)
        }
        val early = p.move == Move.DUNK && p.holdTime >= 0f && p.holdTime - GameSession.TAP_TIME < p.optimalAir - 0.08f
        rig.rush = if (early) min(rig.rush + dt / RUSH_TIME, 1f) else 0f
        local(ballPos.x - at.x, ballPos.y - at.y, ballPos.z - at.z, p, rig.ball)
        val v = session.world.ball.vel
        local(v.x, v.y, v.z, p, rig.ballVelocity)
        rig.shock = BodyContactSystem.BUMP_TIME - p.bumped
        rig.shockRight = p.bumpX * p.right.x + p.bumpZ * p.right.z
        rig.shockFront = p.bumpX * p.forward.x + p.bumpZ * p.forward.z
        rig.watch()
        stepStride(dt, p)
    }

    private fun local(x: Float, y: Float, z: Float, p: Player, out: Vector3) {
        out.set(x * p.right.x + z * p.right.z, y, x * p.forward.x + z * p.forward.z)
    }

    /** Cadencia y amplitud tales que el pie apoyado queda quieto en el suelo a la velocidad real. */
    private fun stepStride(dt: Float, p: Player) {
        val speed = p.speed
        if (speed > 0.15f) {
            // Gira hacia la marcha real: con una mezcla recta, invertir el sentido dejaba las piernas corriendo hacia atrás.
            val x = p.vel.x / speed
            val z = p.vel.z / speed
            val off = atan2(stride.z * x - stride.x * z, stride.x * x + stride.z * z)
            stride.rotateRad(Vector3.Y, off * damp(14f, dt)).nor()
        }
        rig.strideRight = stride.dot(p.right)
        rig.strideFront = stride.dot(p.forward)
        val pace = min(speed / Player.MAX_SPEED, 1f)
        rig.duty = 0.58f - 0.22f * pace
        // De lado los pasos son más cortos.
        val length = strideLength(speed) * (1f - 0.38f * abs(rig.strideRight))
        rig.amplitude += (0.5f * rig.duty * length * min(speed / 0.5f, 1f) - rig.amplitude) * damp(18f, dt)
        val run = if (p.grounded && !p.prone) pace else 0f
        rig.run += (run - rig.run) * damp(10f, dt)
        if (p.grounded && speed > 0.05f) {
            val rate = rig.duty * speed / max(2f * rig.amplitude, 0.05f)
            rig.cycle += dt * min(rate, MAX_CADENCE)
            rig.cycle -= MathUtils.floor(rig.cycle)
        }
    }

    private fun look(session: GameSession, p: Player, ballPos: Vector3) {
        val carrier = session.handler.owner
        val party = session.celebration
        when {
            party.active -> when (party.roleOf(p)) {
                Celebration.HIGH_FIVE, Celebration.CHEST_BUMP -> party.mateOf(p)?.let { gaze.set(it.pos.x, it.pos.y + 1.6f, it.pos.z) } ?: ahead(p, 1.7f)
                Celebration.POINT -> party.assister?.let { gaze.set(it.pos.x, it.pos.y + 1.6f, it.pos.z) } ?: ahead(p, 2.6f)
                Celebration.CHEER -> party.scorer?.let { gaze.set(it.pos.x, it.pos.y + 1.6f, it.pos.z) } ?: ahead(p, 1.7f)
                Celebration.CONCEDED -> ahead(p, if (p.index % 3 == 1) 1.9f else 0.7f)
                else -> ahead(p, 2f)
            }
            // Le han tocado el balón: los ojos se van a él.
            p.jolted > 0f -> gaze.set(ballPos)
            // La cabeza alterna entre su marca y el balón.
            p.offBall == OffBall.DENY && MathUtils.sin(rig.clock * 2.7f + p.index * 1.4f) > 0.15f ->
                p.mark?.let { gaze.set(it.pos.x, it.pos.y + 1.4f, it.pos.z) } ?: gaze.set(ballPos)
            carrier === p -> gaze.set(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
            carrier != null -> gaze.set(carrier.pos.x, carrier.pos.y + 1.5f, carrier.pos.z)
            else -> gaze.set(ballPos)
        }
    }

    private fun ahead(p: Player, height: Float) {
        gaze.set(p.pos).mulAdd(p.forward, 4f).add(0f, height, 0f)
    }

    /**
     * El balón agarrado se dibuja en la mano aunque el brazo aún esté llegando; al cargar el mate acompaña a la mano. Al
     * soltarlo vuelve enseguida a la trayectoria simulada.
     */
    private fun stepBallOffset(dt: Float, session: GameSession, p: Player) {
        val state = session.handler.state
        val held = rig.hasBall && state == BallState.HELD
        if (held || rig.hasBall && (state == BallState.HAND || state == BallState.CROSS)) {
            a.set(blender.slack).limit(if (held) HELD_SLACK else DRIBBLE_SLACK)
            if (held) a.mulAdd(p.right, rig.load.x).mulAdd(p.forward, rig.load.z).add(0f, rig.load.y, 0f)
            ballOffset.lerp(a, damp(if (held) 60f else 35f, dt))
        } else ballOffset.lerp(Vector3.Zero, damp(14f, dt))
    }

    companion object {
        /** Metros de una zancada completa: 1.45 al trote y 1.85 a la carrera. */
        fun strideLength(speed: Float) = max(1.45f + (speed - Player.JOG_SPEED) * 0.4f / (Player.MAX_SPEED - Player.JOG_SPEED), 0.7f)

        private const val MAX_CADENCE = 2.6f

        /** Por encima de esta velocidad (m/s, rad/s) no es un movimiento sino una recolocación. */
        private const val MAX_TRAVEL = 10f
        private const val MAX_TURN = 21f
        private const val RUSH_TIME = 0.10f
        private const val HELD_SLACK = 0.32f
        private const val DRIBBLE_SLACK = 0.12f
    }
}
