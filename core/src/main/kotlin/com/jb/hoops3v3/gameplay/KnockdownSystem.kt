package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.sqrt

/** Desequilibrios: decide a partir del impacto real si un jugador acaba en el asfalto. */
class KnockdownSystem(private val session: GameSession) {

    /**
     * Impacto recibido en m/s de velocidad de choque ya repartida por peso.
     * Devuelve verdadero si [p] cae hacia (dirX, dirZ).
     */
    fun impact(p: Player, speed: Float, dirX: Float, dirZ: Float): Boolean {
        if (p.prone || speed < threshold(p)) return false
        fall(p, dirX, dirZ, speed * 0.55f)
        return true
    }

    private fun threshold(p: Player): Float {
        val base = if (p.grounded) GROUND_LIMIT else AIR_LIMIT
        return base * p.attributes.balance * if (p.input.body && p.grounded) 1.4f else 1f
    }

    /**
     * Ankle breaker: el cambio va contra [against] m/s de inercia del defensor. Si la suela no lo aguanta, cae
     * en la dirección que llevaba.
     */
    fun ankleBreaker(attacker: Player, defender: Player, against: Float): Boolean {
        if (defender.prone || !defender.grounded) return false
        if (against < ANKLE_LIMIT * defender.attributes.balance / attacker.attributes.agility) return false
        val v = defender.speed
        fall(defender, defender.vel.x / v, defender.vel.z / v, 0.4f)
        session.feedback.show("¡TOBILLOS ROTOS!", session.toneFor(attacker.team))
        return true
    }

    fun fall(p: Player, dirX: Float, dirZ: Float, push: Float) {
        val length = sqrt(dirX * dirX + dirZ * dirZ)
        val x = if (length > 1e-3f) dirX / length else -p.forward.x
        val z = if (length > 1e-3f) dirZ / length else -p.forward.z
        if (session.hasBall(p)) {
            session.dropBall(p)
            session.world.ball.vel.set(x * 1.6f, 1.2f, z * 1.6f).mulAdd(p.vel, 0.5f)
        }
        p.fall(x, z, push)
    }

    private companion object {
        const val GROUND_LIMIT = 6.3f
        const val AIR_LIMIT = 3.9f
        const val ANKLE_LIMIT = 3.0f
    }
}

/** Plancha por un balón suelto que se escapa. */
class HustleDive(private val session: GameSession) {
    private val hand = Vector3()
    private val aim = Vector3()

    /** El balón rueda lejos o se va a ir fuera, y está a distancia de plancha. */
    fun available(p: Player): Boolean {
        if (session.handler.state != BallState.LOOSE || session.shotLive || !p.balanced) return false
        if (session.passes.active?.let { session.players[it.from].team == p.team } == true) return false
        val ball = session.world.ball
        val dx = ball.pos.x - p.pos.x
        val dz = ball.pos.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (d !in MIN_RANGE..MAX_RANGE || ball.pos.y > 1.7f) return false
        return ball.pos.y < 0.7f || leaving()
    }

    /** Trayectoria hacia fuera de banda o fondo en menos de un segundo. */
    fun leaving(): Boolean {
        val ball = session.world.ball
        return Court.outside(ball.pos.x + ball.vel.x * 0.9f, ball.pos.z + ball.vel.z * 0.9f, 0f)
    }

    fun start(p: Player) {
        val ball = session.world.ball
        // Apunta a donde estará el balón cuando lleguen las manos.
        val t = 0.28f
        p.dive(ball.pos.x + ball.vel.x * t - p.pos.x, ball.pos.z + ball.vel.z * t - p.pos.z)
    }

    /** Manos al frente del cuerpo tendido. */
    fun hands(p: Player, out: Vector3): Vector3 =
        out.set(p.pos.x + p.fallX * HAND_AHEAD, 0.22f, p.pos.z + p.fallZ * HAND_AHEAD)

    fun step(p: Player) {
        if (p.move != Move.DIVE || p.moveTime > ACTIVE_TIME || p.pickupLock > 0f) return
        if (session.handler.state != BallState.LOOSE || session.match.phase != Phase.LIVE) return
        val ball = session.world.ball
        hands(p, hand)
        val dx = ball.pos.x - hand.x
        val dz = ball.pos.z - hand.z
        if (dx * dx + dz * dz > REACH * REACH || ball.pos.y > 1.3f) return
        // Manotazo de vuelta: al compañero más cercano o, en su defecto, al centro de la cancha.
        aim.set(0f, 0f, 5.5f)
        var best = 7f
        for (m in session.players) {
            if (m === p || m.team != p.team || !m.available) continue
            val d = m.distanceTo(p)
            if (d < best) {
                best = d
                aim.set(m.pos)
            }
        }
        val wasLeaving = leaving()
        aim.sub(ball.pos)
        aim.y = 0f
        val distance = aim.len()
        val time = 0.45f + 0.07f * distance
        ball.vel.set(aim.x / time, 0.5f * Court.GRAVITY * time + 0.6f, aim.z / time)
        ball.omega.setZero()
        p.pickupLock = 1.2f
        session.touched(p)
        if (wasLeaving) session.feedback.show("¡SALVADA!", session.toneFor(p.team))
    }

    private companion object {
        const val MIN_RANGE = 1.4f
        const val MAX_RANGE = 3.2f
        const val HAND_AHEAD = 1.0f
        const val REACH = 0.52f
        const val ACTIVE_TIME = 0.75f
    }
}
