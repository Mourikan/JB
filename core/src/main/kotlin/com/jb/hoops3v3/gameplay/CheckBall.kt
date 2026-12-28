package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz

/**
 * Check ball del básquet callejero: antes de cada saque el sacador le pasa el balón a su defensor y este se lo devuelve.
 * Son dos pases de verdad, en vuelo libre con el motor de 240 Hz, y dura [DURATION] segundos.
 */
class CheckBall(private val session: GameSession, private val world: TrueBallPhysics240Hz) {
    private enum class Stage { WAITING, OUT, RETURN, BACK, DONE }

    private var stage = Stage.WAITING
    private var clock = 0f
    var giver: Player? = null
        private set
    var taker: Player? = null
        private set

    /** El usuario ya pulsó PASE: el saque sale en cuanto el balón vuelve. */
    var queued = false

    /** Balón yendo o viniendo entre los dos. */
    val active: Boolean get() = stage == Stage.OUT || stage == Stage.RETURN || stage == Stage.BACK
    val done: Boolean get() = stage == Stage.DONE

    /** Saques con el balón entregado y devuelto desde el inicio. */
    var completed = 0
        private set

    private val target = Vector3()

    fun reset(from: Player, to: Player?) {
        stage = if (to == null) Stage.DONE else Stage.WAITING
        clock = 0f
        queued = false
        giver = from
        taker = to
    }

    /** [p] es uno de los dos y el balón va o viene. */
    fun involves(p: Player) = active && (p === giver || p === taker)

    /** Avanza el gesto; verdadero mientras no se pueda sacar. */
    fun step(dt: Float): Boolean {
        val a = giver ?: return false
        val b = taker ?: return false
        if (stage == Stage.DONE) return false
        clock += dt
        when (stage) {
            Stage.WAITING -> if (clock >= WIND_UP) {
                // Alguien dispuso otra cosa con el balón: no hay nada que pedir.
                if (!session.hasBall(a) || a.move != Move.NONE) stage = Stage.DONE else toss(a, b, Stage.OUT)
            }
            Stage.OUT -> if (clock >= WIND_UP + FLIGHT) {
                session.handler.secure(b)
                stage = Stage.RETURN
            }
            Stage.RETURN -> if (clock >= DURATION - FLIGHT) toss(b, a, Stage.BACK)
            Stage.BACK -> if (clock >= DURATION) {
                session.handler.secure(a)
                session.touched(a)
                completed++
                stage = Stage.DONE
            }
            Stage.DONE -> Unit
        }
        return stage != Stage.DONE
    }

    /** Pase de pecho a las manos del otro: tiro parabólico, sin guiar el balón. */
    private fun toss(from: Player, to: Player, next: Stage) {
        val ball = world.ball
        target.set(to.pos).mulAdd(to.forward, HANDS).add(0f, CHEST, 0f)
        session.handler.release()
        ball.vel.set(target).sub(ball.pos).scl(1f / FLIGHT)
        ball.vel.y += 0.5f * Court.GRAVITY * FLIGHT
        ball.omega.set(from.right).scl(-6f)
        stage = next
    }

    companion object {
        const val DURATION = 0.55f
        private const val WIND_UP = 0.04f
        private const val FLIGHT = 0.21f
        private const val HANDS = 0.50f
        private const val CHEST = 1.22f
    }
}
