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
        val optimal = max(p.airTime + CLUTCH_DELAY, p.apexTime + 0.10f)
        p.beginClutch(minOf(optimal, 2f * p.apexTime - 0.14f), sideAwayFrom(p, foe))
        // En el aire no hay de dónde empujarse: el cuerpo sigue su inercia y solo el brazo aparta el balón.
        return true
    }

    private fun sideAwayFrom(p: Player, foe: Player): Float {
        val lateral = (foe.pos.x - p.pos.x) * p.right.x + (foe.pos.z - p.pos.z) * p.right.z
        return if (lateral > 0f) -1f else 1f
    }

    // ---------------------------------------------------------------- pase al tablero

    /** Compañero cortando al aro que podría rematar un pase al tablero. */
    fun cutterFor(p: Player): Player? = session.players.firstOrNull {
        it !== p && it.team == p.team && it.available && it.grounded && it.hoopDistance < 4.2f && it.pos.z > Court.HOOP_Z &&
            (it.vel.x * -it.pos.x + it.vel.z * (Court.HOOP_Z - it.pos.z)) > 1.2f * it.hoopDistance
    }

    /** Atacando hacia la pintura entre 2.6 y 5.8 m del aro: la zona en la que existe el botón TABLERO. */
    fun canLob(p: Player): Boolean {
        if (!session.hasBall(p) || !p.balanced || lob != null || session.match.mustClear) return false
        if (session.match.phase != Phase.LIVE_PLAY) return false
        if (p.move != Move.NONE && p.move != Move.CROSSOVER && p.move != Move.HESI) return false
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (d !in LOB_MIN..LOB_MAX || -dz / d < 0.35f) return false
        return p.vel.x * dx + p.vel.z * dz > LOB_MIN_SPEED * d
    }

    /** Carril sin nadie entre [p] y el aro. */
    fun laneOpen(p: Player): Boolean {
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val d = max(sqrt(dx * dx + dz * dz), 0.01f)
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
        val fastest = leapSpeed(p)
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
            val cost = abs(b.pos.y - handY) + max(0f, speed - fastest) * 0.4f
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

    /** Velocidad horizontal con la que puede despegar: la que trae más la última zancada. */
    private fun leapSpeed(p: Player) = MathUtils.clamp(p.speed + Player.LAST_STRIDE, 2.4f, Player.MAX_SPEED)

    /** TIRO sin balón durante la ventana: despega en carrera hacia el balón. */
    fun tryOop(p: Player): Boolean {
        val event = lob ?: return false
        if (session.players[event.throwerId].team != p.team || !forecast(p)) return false
        val speed = sqrt(planX * planX + planZ * planZ)
        val fastest = leapSpeed(p)
        val k = if (speed > fastest) fastest / speed else 1f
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
        private const val LOB_MIN = 2.6f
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
        private const val CLUTCH_DELAY = 0.24f
        private const val CLUTCH_MIN_REMAINING = 0.38f

        /** La ventana verde del tiro rectificado es más estrecha. */
        const val CLUTCH_DIFFICULTY = 1.35f
    }
}
