package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import kotlin.math.sqrt

enum class BallState {
    /** En la mano: absorbe la subida y empuja hacia abajo. */
    HAND,

    /** Libre entre el empuje y el regreso a la mano. */
    BOUNCE,

    /** Sujeto con ambas manos durante el salto. */
    SHOT,

    /** Tiro en vuelo o balón suelto. */
    LOOSE
}

/** Control del balón: bote por impulsos de la mano, armado de tiro y recogida. */
class BallHandler(private val world: PhysicsWorld, private val player: Player) {
    var state = BallState.HAND
        private set
    val hasBall: Boolean get() = state != BallState.LOOSE

    /** Tiempo desde el último lanzamiento. */
    var looseTime = 0f
        private set

    private val ball get() = world.ball
    private val startOffset = Vector3()
    private val idealOffset = Vector3()
    private val previous = Vector3()
    private var startVelY = 0f
    private var handTime = 0f
    private var shotTime = 0f
    private var hitsAtPush = 0

    init {
        giveToPlayer()
    }

    /** Punto ideal del balón al costado derecho, relativo a los pies. */
    fun dribbleOffset(out: Vector3): Vector3 =
        out.setZero().mulAdd(player.right, SIDE_OFFSET).mulAdd(player.forward, FRONT_OFFSET)

    fun giveToPlayer() {
        dribbleOffset(idealOffset)
        ball.pos.set(player.pos).add(idealOffset)
        ball.pos.y += CATCH_HEIGHT
        ball.prevPos.set(ball.pos)
        ball.vel.setZero()
        ball.omega.setZero()
        enterHand()
    }

    fun beginShot() {
        startOffset.set(ball.pos).sub(player.pos)
        shotTime = 0f
        state = BallState.SHOT
    }

    /** Aterrizó sin soltar: vuelve al bote. */
    fun cancelShot() {
        if (state == BallState.SHOT) enterHand()
    }

    fun release() {
        state = BallState.LOOSE
        looseTime = 0f
    }

    /** Antes de integrar la física. */
    fun step(dt: Float) {
        when (state) {
            BallState.HAND -> stepHand(dt)
            BallState.BOUNCE -> stepBounce()
            BallState.SHOT -> stepShot(dt)
            BallState.LOOSE -> stepLoose(dt)
        }
    }

    val ballFree: Boolean get() = state == BallState.BOUNCE || state == BallState.LOOSE

    private fun enterHand() {
        state = BallState.HAND
        startOffset.set(ball.pos).sub(player.pos)
        startVelY = MathUtils.clamp(ball.vel.y, -2f, 3.5f)
        handTime = 0f
    }

    private fun stepHand(dt: Float) {
        previous.set(ball.pos)
        dribbleOffset(idealOffset)
        if (!player.grounded) {
            // En el aire no se bota: el balón acompaña al cuerpo hasta aterrizar.
            handTime = 0f
            startVelY = 0f
        } else {
            handTime += dt
        }
        val u = MathUtils.clamp(handTime / HAND_TIME, 0f, 1f)
        val s = u * u * (3f - 2f * u)
        val u2 = u * u
        val u3 = u2 * u
        val y = (2f * u3 - 3f * u2 + 1f) * startOffset.y +
            (u3 - 2f * u2 + u) * startVelY * HAND_TIME +
            (-2f * u3 + 3f * u2) * PUSH_HEIGHT +
            (u3 - u2) * -PUSH_SPEED * HAND_TIME
        var ox = MathUtils.lerp(startOffset.x, idealOffset.x, s)
        var oz = MathUtils.lerp(startOffset.z, idealOffset.z, s)
        val radial = sqrt(ox * ox + oz * oz)
        if (radial < BODY_CLEARANCE) {
            // Cambio de mano: el balón pasa por delante del cuerpo, no a través de él.
            val push = BODY_CLEARANCE - radial
            ox += player.forward.x * push
            oz += player.forward.z * push
        }
        ball.pos.set(player.pos.x + ox, (player.pos.y + y).coerceAtLeast(Court.R_BALL), player.pos.z + oz)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
        if (u >= 1f) pushDown()
    }

    /** La mano suelta el balón con velocidad hacia abajo y spin de rodadura para no frenarse al botar. */
    private fun pushDown() {
        val vx = player.vel.x + 0.5f * player.accel.x * RETURN_TIME
        val vz = player.vel.z + 0.5f * player.accel.z * RETURN_TIME
        ball.vel.set(vx, -PUSH_SPEED, vz)
        ball.omega.set(vz, 0f, -vx).scl(1f / Court.R_BALL)
        hitsAtPush = world.floorHits
        state = BallState.BOUNCE
    }

    private fun stepBounce() {
        val hits = world.floorHits - hitsAtPush
        if (hits >= 2) {
            release()
            return
        }
        if (hits == 1 && player.grounded && ball.pos.y >= CATCH_HEIGHT) {
            val dx = ball.pos.x - player.pos.x
            val dz = ball.pos.z - player.pos.z
            if (dx * dx + dz * dz < HAND_REACH * HAND_REACH) enterHand() else release()
        }
    }

    private fun stepShot(dt: Float) {
        shotTime += dt
        previous.set(ball.pos)
        val gather = MathUtils.clamp(shotTime / GATHER_TIME, 0f, 1f)
        val g = gather * gather * (3f - 2f * gather)
        val lift = MathUtils.clamp(shotTime / LIFT_TIME, 0f, 1f)
        val l = lift * lift * (3f - 2f * lift)
        idealOffset.setZero().mulAdd(player.forward, SHOT_FRONT).mulAdd(player.right, SHOT_SIDE)
        idealOffset.y = MathUtils.lerp(POCKET_HEIGHT, RELEASE_HEIGHT, l)
        ball.pos.set(startOffset).lerp(idealOffset, g).add(player.pos)
        ball.vel.set(ball.pos).sub(previous).scl(1f / dt)
    }

    private fun stepLoose(dt: Float) {
        looseTime += dt
        if (looseTime < PICKUP_DELAY || !player.grounded || ball.pos.y > PICKUP_HEIGHT) return
        val dx = ball.pos.x - player.pos.x
        val dz = ball.pos.z - player.pos.z
        if (sqrt(dx * dx + dz * dz) < PICKUP_RADIUS) enterHand()
    }

    companion object {
        const val SIDE_OFFSET = 0.40f
        const val FRONT_OFFSET = 0.28f
        const val GATHER_TIME = 0.12f
        const val RELEASE_HEIGHT = 2.28f
        private const val CATCH_HEIGHT = 0.80f
        private const val PUSH_HEIGHT = 0.82f
        private const val PUSH_SPEED = 5.0f
        private const val HAND_TIME = 0.24f
        private const val RETURN_TIME = 0.33f
        private const val HAND_REACH = 1.30f
        private const val BODY_CLEARANCE = 0.36f
        private const val POCKET_HEIGHT = 1.35f
        private const val LIFT_TIME = 0.30f
        private const val SHOT_FRONT = 0.26f
        private const val SHOT_SIDE = 0.10f
        private const val PICKUP_DELAY = 0.45f
        private const val PICKUP_RADIUS = 0.80f
        private const val PICKUP_HEIGHT = 1.9f
    }
}
