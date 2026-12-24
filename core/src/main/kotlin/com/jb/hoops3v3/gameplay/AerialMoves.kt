package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.BackboardSolver
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pase contra el tablero en vuelo. No presupone quién lo remata: cualquier jugador que llegue
 * a [targetPoint] dentro de la ventana puede atraparlo y clavarla.
 */
class BackboardLobEvent(val throwerId: Int, targetPoint: Vector3) {
    val targetPoint = Vector3(targetPoint)
    var elapsed = 0f
        internal set
    var boardHit = false
        internal set
    var catcherId = NOBODY
        internal set

    val isSelfOop: Boolean get() = catcherId == throwerId

    companion object {
        const val NOBODY = -1
    }
}

/** Double-clutch en el aire, autopase al tablero y remate de alley-oop. */
class AerialMoves(private val session: GameSession, private val world: PhysicsWorld) {
    var lob: BackboardLobEvent? = null
        private set

    private val solver = BackboardSolver()
    private val probe = PhysicsWorld()
    private val target = Vector3()
    private val launch = Vector3()
    private val spin = Vector3()
    private val hand = Vector3()
    private var boardHitsAtThrow = 0
    private var floorHitsAtThrow = 0

    // Plan de salto calculado por la última previsión.
    private var planTime = 0f
    private var planX = 0f
    private var planZ = 0f

    /** Desfase vertical mano-balón del mejor encuentro posible si se despegase ahora. */
    var interceptError = Float.MAX_VALUE
        private set

    /** Ventana aérea abierta: el balón está a punto de salir del tablero o ya viene de vuelta. */
    val selfOopWindow: Boolean
        get() {
            val event = lob ?: return false
            if (event.boardHit) return world.ball.pos.y > 2.2f
            val vz = world.ball.vel.z
            return vz < 0f && (world.ball.pos.z - Court.BOARD_Z) / -vz < PRE_WINDOW
        }

    fun reset() {
        lob = null
    }

    // ---------------------------------------------------------------- double-clutch

    /** Recoge el balón en pleno salto para soltarlo en el descenso. Una vez por salto. */
    fun clutch(p: Player, foe: Player): Boolean {
        if (p.grounded || p.clutched || !p.shooting) return false
        if (p.airTime < 0.04f || p.airTime > 2f * p.apexTime - CLUTCH_MIN_REMAINING) return false
        val fromDunk = p.move == Move.DUNK || p.move == Move.LAYUP
        val optimal = max(p.airTime + CLUTCH_DELAY, p.apexTime + 0.10f)
        p.beginClutch(minOf(optimal, 2f * p.apexTime - 0.14f), sideAwayFrom(p, foe))
        if (fromDunk) dodge(p) else {
            // En el tiro en suspensión el cuerpo se desplaza hacia el lado libre.
            p.vel.mulAdd(p.right, p.clutchSide * JUMPER_DODGE_SPEED)
        }
        return true
    }

    private fun sideAwayFrom(p: Player, foe: Player): Float {
        val lateral = (foe.pos.x - p.pos.x) * p.right.x + (foe.pos.z - p.pos.z) * p.right.z
        return if (lateral > 0f) -1f else 1f
    }

    /** Sale de la vertical del aro hacia el costado libre, con un cambio de velocidad acotado. */
    private fun dodge(p: Player) {
        val rx = p.pos.x - Court.HOOP_X
        val rz = max(p.pos.z - Court.HOOP_Z, 0.15f)
        val r = sqrt(rx * rx + rz * rz)
        val gx = Court.HOOP_X + rx / r * 0.75f + p.right.x * p.clutchSide * 0.55f
        val gz = Court.HOOP_Z + rz / r * 0.75f + p.right.z * p.clutchSide * 0.55f
        val t = max(p.optimalAir - p.airTime, 0.1f)
        val dvx = (gx - p.pos.x) / t - p.vel.x
        val dvz = (gz - p.pos.z) / t - p.vel.z
        val dv = sqrt(dvx * dvx + dvz * dvz)
        val k = if (dv > CLUTCH_DODGE_SPEED) CLUTCH_DODGE_SPEED / dv else 1f
        p.vel.x += dvx * k
        p.vel.z += dvz * k
    }

    // ---------------------------------------------------------------- pase al tablero

    /** Compañero cortando al aro que podría rematar un pase al tablero. */
    fun cutterFor(p: Player): Player? = session.players.firstOrNull {
        it !== p && it.team == p.team && it.available && it.grounded && it.hoopDistance < 4.2f && it.pos.z > Court.HOOP_Z &&
            (it.vel.x * -it.pos.x + it.vel.z * (Court.HOOP_Z - it.pos.z)) > 1.2f * it.hoopDistance
    }

    /** Atacando hacia la pintura, a la distancia justa y con el carril abierto o un compañero cortando. */
    fun canLob(p: Player): Boolean {
        if (!session.hasBall(p) || !p.balanced || lob != null || session.match.mustClear) return false
        if (session.match.phase != Phase.LIVE) return false
        if (p.move != Move.NONE && p.move != Move.CROSSOVER) return false
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (d !in LOB_MIN..LOB_MAX || -dz / d < 0.35f) return false
        if (cutterFor(p) != null) return true
        if (p.vel.x * dx + p.vel.z * dz < LOB_MIN_SPEED * d) return false
        // Carril: nadie entre el atacante y el aro.
        for (foe in session.players) {
            if (foe.team == p.team || !foe.available) continue
            val fx = foe.pos.x - p.pos.x
            val fz = foe.pos.z - p.pos.z
            val along = (fx * dx + fz * dz) / d
            if (along > 0.2f && along < d && abs(fx * dz - fz * dx) / d < LANE_WIDTH) return false
        }
        return true
    }

    fun beginLob(p: Player): Boolean {
        if (!canLob(p)) return false
        session.handler.hold()
        p.begin(Move.LOB)
        return true
    }

    /** Fin del gesto: lanza el pase resuelto con el propio motor de 240 Hz. */
    fun throwLob(p: Player): Boolean {
        val ball = world.ball
        target.set(MathUtils.clamp(p.pos.x * 0.15f, -0.25f, 0.25f), LOB_TARGET_Y, LOB_TARGET_Z)
        spin.set(p.right).scl(LOB_BACKSPIN)
        if (!solver.solve(ball.pos, spin, LOB_BOARD_Y, target, launch)) return false
        ball.vel.set(launch)
        ball.omega.set(spin)
        lob = BackboardLobEvent(p.index, target)
        boardHitsAtThrow = world.boardHits
        floorHitsAtThrow = world.floorHits
        return true
    }

    fun step(dt: Float) {
        val event = lob ?: return
        event.elapsed += dt
        if (world.boardHits != boardHitsAtThrow) event.boardHit = true
        val caught = event.catcherId != BackboardLobEvent.NOBODY
        if (!caught && (world.floorHits != floorHitsAtThrow || session.handler.owner != null || event.elapsed > 3f)) lob = null
        if (caught && session.handler.owner == null) lob = null
    }

    // ---------------------------------------------------------------- remate

    /** Prevé el encuentro mano-balón si [p] despegase ahora. Rellena el plan de salto. */
    fun forecast(p: Player): Boolean {
        interceptError = Float.MAX_VALUE
        if (!selfOopWindow || !p.balanced || p.hoopDistance > OOP_RANGE || p.pos.z < Court.HOOP_Z) return false
        val b = probe.ball
        b.pos.set(world.ball.pos)
        b.vel.set(world.ball.vel)
        b.omega.set(world.ball.omega)
        var best = Float.MAX_VALUE
        val steps = (OOP_LATEST / Court.DT).toInt()
        for (i in 1..steps) {
            probe.stepProbe(Court.DT, withRim = true)
            val t = i * Court.DT
            if (t < OOP_EARLIEST) continue
            if (Court.distanceToHoop(b.pos.x, b.pos.z) < Court.R_RIM + Court.R_BALL) continue
            val dx = b.pos.x - p.pos.x
            val dz = b.pos.z - p.pos.z
            val d = sqrt(dx * dx + dz * dz)
            val travel = max(0f, d - 0.32f)
            val speed = travel / t
            val handY = Player.HAND_REACH_Y + Player.DUNK_JUMP_SPEED * p.attributes.spring * t - 0.5f * Court.GRAVITY * t * t
            val cost = abs(b.pos.y - handY) + max(0f, speed - OOP_SPEED) * 0.4f
            if (cost < best) {
                best = cost
                planTime = t
                planX = if (d > 1e-3f) dx / d * speed else 0f
                planZ = if (d > 1e-3f) dz / d * speed else 0f
            }
        }
        interceptError = best
        return best < Float.MAX_VALUE
    }

    /** TIRO sin balón durante la ventana: despega en carrera hacia el balón. */
    fun tryOop(p: Player): Boolean {
        val event = lob ?: return false
        if (session.players[event.throwerId].team != p.team || !forecast(p)) return false
        val speed = sqrt(planX * planX + planZ * planZ)
        val k = if (speed > OOP_SPEED) OOP_SPEED / speed else 1f
        p.jumpToCatch(planX * k, planZ * k)
        return true
    }

    /** Hitbox real de las manos contra el balón mientras vuela al remate. */
    fun stepCatch(p: Player): Boolean {
        val event = lob ?: return false
        if (p.move != Move.OOP || p.grounded || session.handler.owner != null) return false
        if (session.players[event.throwerId].team != p.team) return false
        val reach = Player.HAND_RADIUS + Court.R_BALL
        val ball = world.ball.pos
        if (p.raisedHand(1f, hand).dst(ball) > reach && p.raisedHand(-1f, hand).dst(ball) > reach) return false
        event.catcherId = p.index
        return true
    }

    companion object {
        const val LOB_GESTURE = 0.15f
        private const val LOB_MIN = 2.8f
        private const val LOB_MAX = 5.8f
        private const val LOB_MIN_SPEED = 1.5f
        private const val LANE_WIDTH = 0.75f
        private const val LOB_TARGET_Y = 2.9f
        private const val LOB_TARGET_Z = 2.2f
        private const val LOB_BOARD_Y = 3.40f
        private const val LOB_BACKSPIN = -6f
        private const val PRE_WINDOW = 0.22f
        private const val OOP_RANGE = 3.8f
        private const val OOP_EARLIEST = 0.10f
        private const val OOP_LATEST = 0.48f
        private const val OOP_SPEED = 6.0f
        private const val CLUTCH_DELAY = 0.24f
        private const val CLUTCH_MIN_REMAINING = 0.38f
        private const val JUMPER_DODGE_SPEED = 1.35f
        private const val CLUTCH_DODGE_SPEED = 3.0f

        /** La ventana verde del tiro rectificado es más estrecha. */
        const val CLUTCH_DIFFICULTY = 1.35f
    }
}
