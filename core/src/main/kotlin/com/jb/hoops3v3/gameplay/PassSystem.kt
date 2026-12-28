package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import kotlin.math.max
import kotlin.math.sqrt

/** Pase en vuelo hacia la trayectoria futura de un compañero. */
class PassEvent(val from: Int, val to: Int, target: Vector3, val arrival: Float, val low: Boolean) {
    val target = Vector3(target)
    var time = 0f
        internal set
}

/** Entrega en mano: el portador ofrece el balón y el receptor lo recoge en carrera. */
class HandOff(val from: Int, val to: Int) {
    var time = 0f
        internal set
}

/** Pases tensos o picados resueltos con el motor de 240 Hz, y hand-offs a corta distancia. */
class PassSystem(private val session: GameSession, private val world: TrueBallPhysics240Hz) {
    var active: PassEvent? = null
        private set
    var handOff: HandOff? = null
        private set

    /** Hand-offs y pases completados desde el inicio (telemetría de la IA y de las pruebas). */
    var completed = 0
        internal set
    var handOffs = 0
        private set

    private val probe = TrueBallPhysics240Hz()
    private val aim = Vector3()
    private val velocity = Vector3()
    private var receiver = -1

    /** El pase que se está armando será picado. */
    var low = false
        private set

    fun reset() {
        active = null
        handOff = null
        receiver = -1
    }

    /** Compañero al que iría el pase: el que mejor encaja con el stick o, sin stick, el más libre. */
    fun targetFor(p: Player): Player? {
        val sx = p.input.moveX
        val sz = p.input.moveZ
        val aiming = sx * sx + sz * sz > 0.09f
        val length = max(sqrt(sx * sx + sz * sz), 1e-3f)
        var best: Player? = null
        var bestScore = -Float.MAX_VALUE
        for (m in session.players) {
            if (m === p || m.team != p.team || !m.active) continue
            val dx = m.pos.x - p.pos.x
            val dz = m.pos.z - p.pos.z
            val d = max(sqrt(dx * dx + dz * dz), 0.01f)
            var score = MathUtils.clamp(laneClearance(p, m), 0f, 1.5f) + 0.5f * MathUtils.clamp(session.openness(m), 0f, 3f)
            if (aiming) score += 5f * (dx * sx + dz * sz) / (d * length)
            if (score > bestScore) {
                bestScore = score
                best = m
            }
        }
        return best
    }

    /** Distancia del defensor más próximo a la línea de pase (grande = línea abierta). */
    fun laneClearance(from: Player, to: Player): Float = laneClearance(from, to.pos.x, to.pos.z)

    fun laneClearance(from: Player, x: Float, z: Float): Float {
        val dx = x - from.pos.x
        val dz = z - from.pos.z
        val length2 = max(dx * dx + dz * dz, 0.01f)
        var nearest = 9f
        for (foe in session.players) {
            if (foe.team == from.team || !foe.active) continue
            val fx = foe.pos.x - from.pos.x
            val fz = foe.pos.z - from.pos.z
            val t = (fx * dx + fz * dz) / length2
            if (t < 0.08f || t > 1.05f) continue
            val ex = fx - dx * t
            val ez = fz - dz * t
            nearest = minOf(nearest, sqrt(ex * ex + ez * ez))
        }
        return nearest
    }

    /** Compañero al que [p] está entregando o pasando el balón en este gesto. */
    fun receiverOf(p: Player): Player? = when {
        !session.hasBall(p) -> null
        p.move == Move.PASS -> session.players[receiver]
        p.move == Move.HANDOFF -> handOff?.let { session.players[it.to] }
        else -> null
    }

    /**
     * Punto al que debe acudir [p] para recibir, en [out]. El usuario ya lo maneja mientras el balón viaja: el stick solo
     * matiza la carrera hacia el encuentro.
     */
    fun meeting(p: Player, out: Vector3): Boolean {
        val ball = world.ball
        val event = active
        when {
            handOff?.to == p.index -> out.set(ball.pos)
            event != null && event.to == p.index ->
                if (event.arrival - event.time > 0.05f) out.set(event.target) else out.set(ball.pos).mulAdd(ball.vel, 0.12f)
            else -> {
                val owner = session.handler.owner ?: return false
                if (receiverOf(owner) !== p) return false
                out.set(p.pos)
            }
        }
        return true
    }

    /** Por debajo de 1.9 m nunca hay pase aéreo: siempre entrega en mano. */
    fun request(from: Player, to: Player): Boolean {
        if (!session.hasBall(from) || !to.active || to.team != from.team || handOff != null) return false
        val airborne = !from.grounded && from.shooting && from.holdTime < 0f
        if (!airborne && (!from.balanced || (from.move != Move.NONE && from.move != Move.CROSSOVER && from.move != Move.HESI))) return false
        session.handler.hold()
        if (from.distanceTo(to) < HAND_OFF_RANGE && from.grounded) {
            from.begin(Move.HANDOFF)
            handOff = HandOff(from.index, to.index)
        } else {
            receiver = to.index
            from.begin(Move.PASS)
            low = picked(from, to.pos.x, to.pos.z)
        }
        return true
    }

    fun step(dt: Float) {
        val passer = session.handler.owner
        if (passer != null && passer.move == Move.PASS && passer.moveTime >= GESTURE) {
            throwTo(passer, session.players[receiver])
        }
        stepHandOff(dt)
        val event = active ?: return
        event.time += dt
        if (session.handler.owner != null || event.time > event.arrival + 0.9f) active = null
    }

    private fun stepHandOff(dt: Float) {
        val event = handOff ?: return
        event.time += dt
        val from = session.players[event.from]
        val to = session.players[event.to]
        if (session.handler.owner !== from || from.move != Move.HANDOFF || !to.active) {
            if (from.move == Move.HANDOFF) from.begin(Move.NONE)
            handOff = null
            return
        }
        val ball = world.ball.pos
        val dx = ball.x - to.pos.x
        val dz = ball.z - to.pos.z
        if (dx * dx + dz * dz < GRAB * GRAB && to.balanced) {
            handOff = null
            handOffs++
            from.begin(Move.NONE)
            from.pickupLock = 0.5f
            session.handler.handTo(to)
            session.onFed(from, to)
            session.onTeamReceived(to)
            session.feedback.show("HAND-OFF", session.toneFor(to.team))
        } else if (event.time > HAND_OFF_TIME) {
            handOff = null
            from.begin(Move.NONE)
            // Nadie vino a por él y ya lo tenía a dos manos.
            session.post.pickUp()
        }
    }

    private fun throwTo(from: Player, to: Player) {
        val ball = world.ball
        from.begin(Move.NONE)
        if (!to.active) {
            session.handler.resume()
            return
        }
        // Se acercaron durante el gesto: vuelve a ser una entrega en mano.
        if (from.grounded && from.distanceTo(to) < HAND_OFF_RANGE && session.match.phase == Phase.LIVE_PLAY) {
            from.begin(Move.HANDOFF)
            handOff = HandOff(from.index, to.index)
            return
        }
        val distance = from.distanceTo(to)
        val speed = MathUtils.clamp(8f + 0.55f * distance, 9f, 13f)
        val time = distance / speed
        aim.set(to.pos.x + to.vel.x * time, 1.25f, to.pos.z + to.vel.z * time)
        aim.x = MathUtils.clamp(aim.x, -Court.HALF_WIDTH + 0.3f, Court.HALF_WIDTH - 0.3f)
        aim.z = MathUtils.clamp(aim.z, 0.3f, Court.LENGTH - 0.3f)
        val bounce = picked(from, aim.x, aim.z)
        solve(ball.pos, time, bounce)
        session.releaseBall(from)
        ball.vel.set(velocity)
        ball.omega.setZero()
        from.pickupLock = 0.45f
        active = PassEvent(from.index, to.index, aim, time, bounce)
    }

    /** Con un defensor en la línea y a media distancia, el pase va al suelo. */
    private fun picked(from: Player, x: Float, z: Float): Boolean {
        val dx = x - from.pos.x
        val dz = z - from.pos.z
        return dx * dx + dz * dz in 2.6f * 2.6f..6.5f * 6.5f && laneClearance(from, x, z) < 0.75f
    }

    /** Corrige la velocidad inicial volando el balón en el motor real hasta clavar el punto y el instante. */
    private fun solve(from: Vector3, time: Float, bounce: Boolean) {
        val floorTime = BOUNCE_POINT * time
        val lift = if (bounce) (Court.R_BALL - from.y) / floorTime + 0.5f * Court.GRAVITY * floorTime
        else (aim.y - from.y) / time + 0.5f * Court.GRAVITY * time
        velocity.set((aim.x - from.x) / time, lift, (aim.z - from.z) / time)
        val steps = max(1, MathUtils.round(time / Court.DT))
        repeat(3) {
            val b = probe.ball
            b.pos.set(from)
            b.vel.set(velocity)
            b.omega.setZero()
            for (i in 0 until steps) probe.stepProbe(Court.DT, withRim = false, withFloor = bounce)
            velocity.x += (aim.x - b.pos.x) / time
            velocity.z += (aim.z - b.pos.z) / time
            if (!bounce) velocity.y += (aim.y - b.pos.y) / time
        }
    }

    companion object {
        const val HAND_OFF_RANGE = 1.9f
        private const val GESTURE = 0.09f
        private const val GRAB = 0.62f
        private const val HAND_OFF_TIME = 1.1f
        private const val BOUNCE_POINT = 0.62f
    }
}
