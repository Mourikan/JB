package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Intención continua de un jugador. La escriben por igual el táctil y la IA. */
class PlayerInput {
    var moveX = 0f
    var moveZ = 0f

    /** Botón CUERPO mantenido (o postura defensiva). */
    var body = false

    /** MARCA mantenida: el desplazamiento defensivo es automático. */
    var lock = false

    fun clear() {
        moveX = 0f
        moveZ = 0f
        body = false
        lock = false
    }
}

enum class Move {
    NONE,

    /** TIRO pulsado con los pies en el suelo: aún puede ser finta o tiro. */
    GATHER,
    PUMP_FAKE,
    JUMP_SHOT,
    DUNK,

    /** Balón recogido en pleno salto para soltarlo en el descenso. */
    CLUTCH,

    /** Gesto de pase al tablero. */
    LOB,

    /** En el aire hacia un pase para rematarlo. */
    OOP,
    CROSSOVER,
    STEP_BACK,
    JAB,
    STEAL,

    /** Salto vertical con brazos arriba: tapón o rebote. */
    BLOCK
}

/** Cinemática y acciones de un jugador. Humano e IA comparten exactamente estas leyes. */
class Player(val index: Int) {
    /** Posición de los pies; `y` es la altura de salto. */
    val pos = Vector3()
    val prevPos = Vector3()
    val vel = Vector3()
    val accel = Vector3()
    val input = PlayerInput()

    var yaw = MathUtils.PI
        private set
    var grounded = true
        private set
    var airTime = 0f
        private set
    private var jumpSpeed = JUMP_SPEED
    val apexTime: Float get() = jumpSpeed / Court.GRAVITY

    val forward = Vector3(0f, 0f, -1f)
    val right = Vector3(1f, 0f, 0f)

    var move = Move.NONE
        private set
    var moveTime = 0f
        private set

    /** Dirección efectiva de marcha: la del stick o la de la marca automática. */
    var wishX = 0f
    var wishZ = 0f

    /** Marca perdida tras comerse un cambio de dirección o una finta. */
    var lockLost = 0f

    /** Instante óptimo de suelta, medido desde el despegue. */
    var optimalAir = APEX_TIME
        private set
    var clutched = false
        private set
    var clutchSide = 1f
        private set

    /** Mano que bota: +1 derecha, -1 izquierda. */
    var handSide = 1f

    /** Lado del último jab step. */
    var jabSide = 1f

    /** Ya botó en esta posesión: se acabó la triple amenaza. */
    var hasDribbled = false

    /** Tiempo desde que se pulsó TIRO y duración real de la pulsación (-1 = dedo abajo). */
    var pressClock = 0f
    var holdTime = -1f

    /** Instante de [pressClock] en que empezó la pulsación vigente (segundo toque en el aire). */
    var pressBase = 0f

    var shotCooldown = 0f
    var feintCooldown = 0f
    var pickupLock = 0f

    /** Fuera de balance tras fallar un robo. */
    var recovery = 0f

    /** Suela patinando: el cambio de dirección del rival le pilló a contrapié. */
    var slip = 0f

    /** Dirección del último impulso explosivo. */
    val burst = Vector3()

    val speed: Float get() = sqrt(vel.x * vel.x + vel.z * vel.z)
    val hoopDistance: Float get() = Court.distanceToHoop(pos.x, pos.z)
    val balanced: Boolean get() = grounded && recovery <= 0f

    fun distanceTo(other: Player): Float {
        val dx = other.pos.x - pos.x
        val dz = other.pos.z - pos.z
        return sqrt(dx * dx + dz * dz)
    }

    fun place(x: Float, z: Float) {
        pos.set(x, 0f, z)
        prevPos.set(pos)
        vel.setZero()
        accel.setZero()
        input.clear()
        grounded = true
        move = Move.NONE
        moveTime = 0f
        handSide = 1f
        hasDribbled = false
        holdTime = -1f
        shotCooldown = 0f
        feintCooldown = 0f
        pickupLock = 0f
        recovery = 0f
        slip = 0f
        lockLost = 0f
        clutched = false
        wishX = 0f
        wishZ = 0f
        yaw = atan2(Court.HOOP_X - x, Court.HOOP_Z - z)
        updateAxes()
    }

    fun begin(next: Move) {
        move = next
        moveTime = 0f
    }

    /** Impulso explosivo de crossover o step-back en la dirección dada. */
    fun beginBurst(next: Move, dirX: Float, dirZ: Float) {
        begin(next)
        burst.set(dirX, 0f, dirZ).nor()
    }

    fun jump(next: Move) {
        begin(next)
        launch(JUMP_SPEED)
        vel.x *= PLANT_FACTOR
        vel.z *= PLANT_FACTOR
    }

    /** Despega en parábola para que el balón llegue sobre el aro justo en el ápice. */
    fun jumpToDunk() {
        begin(Move.DUNK)
        launch(DUNK_JUMP_SPEED)
        val d = max(hoopDistance, 1e-3f)
        val k = (d - DUNK_BODY_OFFSET) / d / apexTime
        vel.x = (Court.HOOP_X - pos.x) * k
        vel.z = (Court.HOOP_Z - pos.z) * k
    }

    /** Despega en carrera hacia un balón que viene del tablero. */
    fun jumpToCatch(vx: Float, vz: Float) {
        begin(Move.OOP)
        launch(DUNK_JUMP_SPEED)
        vel.x = vx
        vel.z = vz
    }

    /** Balón atrapado en el aire: reconduce el vuelo hacia el aro y clava en el ápice. */
    fun catchToDunk(tapTime: Float) {
        begin(Move.DUNK)
        val slam = max(apexTime, airTime + 0.12f)
        val d = max(hoopDistance, 1e-3f)
        val speed = min((d - DUNK_BODY_OFFSET) / (slam - airTime), 5f)
        vel.x = (Court.HOOP_X - pos.x) / d * speed
        vel.z = (Court.HOOP_Z - pos.z) / d * speed
        pressClock = tapTime + airTime
        holdTime = tapTime + slam
    }

    fun beginClutch(optimal: Float, side: Float) {
        begin(Move.CLUTCH)
        clutched = true
        optimalAir = optimal
        clutchSide = side
    }

    /** El dedo se levantó en el mismo instante del despegue: era una finta. */
    fun abortJump() {
        grounded = true
        pos.y = 0f
        vel.y = 0f
    }

    private fun launch(speed: Float) {
        grounded = false
        airTime = 0f
        jumpSpeed = speed
        optimalAir = apexTime
        clutched = false
        vel.y = speed
    }

    fun step(dt: Float, hasBall: Boolean, dribbling: Boolean, foe: Player, ball: Vector3, ballLoose: Boolean) {
        prevPos.set(pos)
        moveTime += dt
        shotCooldown = max(0f, shotCooldown - dt)
        feintCooldown = max(0f, feintCooldown - dt)
        pickupLock = max(0f, pickupLock - dt)
        recovery = max(0f, recovery - dt)
        slip = max(0f, slip - dt)
        lockLost = max(0f, lockLost - dt)

        if (grounded) stepGround(dt, hasBall, dribbling) else stepAir(dt)
        stepYaw(dt, hasBall, foe, ball, ballLoose)
        constrain()
    }

    private fun stepGround(dt: Float, hasBall: Boolean, dribbling: Boolean) {
        var wantX = wishX
        var wantZ = wishZ
        var maxSpeed = if (hasBall) BALL_SPEED else MAX_SPEED
        var agility = if (dribbling) DRIBBLE_AGILITY else 1f
        when {
            move == Move.GATHER || move == Move.PUMP_FAKE -> {
                // Gather en carrera hacia el aro conserva la inercia (entrada); si no, se planta.
                if (move == Move.GATHER && drivingToHoop()) agility = 0f
                wantX = 0f
                wantZ = 0f
            }
            move == Move.JAB || move == Move.STEP_BACK && moveTime > BURST_TIME -> {
                wantX = 0f
                wantZ = 0f
                agility = 1f
            }
            recovery > 0f -> {
                maxSpeed *= 0.35f
                agility = 0.6f
            }
            input.body && hasBall -> maxSpeed = POST_SPEED
            input.body -> {
                maxSpeed = STANCE_SPEED
                agility = STANCE_AGILITY
            }
        }
        if (slip > 0f) agility = min(agility, SLIP_AGILITY)

        accel.setZero()
        if ((move == Move.CROSSOVER || move == Move.STEP_BACK) && moveTime < BURST_TIME) {
            val target = if (move == Move.CROSSOVER) CROSS_SPEED else STEP_BACK_SPEED
            val along = vel.dot(burst)
            val gain = min(BURST_ACCEL * dt, max(0f, target - along))
            accel.set(burst).scl(gain / dt)
            vel.mulAdd(burst, gain)
            if (move == Move.STEP_BACK) {
                // Elimina la deriva lateral para salir limpio hacia atrás.
                val lateral = 1f - 8f * dt
                val keep = vel.dot(burst)
                vel.x = burst.x * keep + (vel.x - burst.x * keep) * lateral
                vel.z = burst.z * keep + (vel.z - burst.z * keep) * lateral
            }
        } else {
            val dx = wantX * maxSpeed - vel.x
            val dz = wantZ * maxSpeed - vel.z
            val diff = sqrt(dx * dx + dz * dz)
            if (diff > 1e-5f && agility > 0f) {
                val pushing = dx * vel.x + dz * vel.z >= 0f
                val limit = min(diff, (if (pushing) DRIVE_ACCEL else SHOE_FRICTION_ACCEL) * agility * dt)
                val ax = dx / diff * limit
                val az = dz / diff * limit
                vel.x += ax
                vel.z += az
                accel.set(ax / dt, 0f, az / dt)
            }
        }
        brakeAtBounds()
        pos.x += vel.x * dt
        pos.z += vel.z * dt
    }

    /** Avanza hacia el aro, de frente y a ritmo de entrada. */
    fun drivingToHoop(): Boolean {
        val dx = Court.HOOP_X - pos.x
        val dz = Court.HOOP_Z - pos.z
        val d = sqrt(dx * dx + dz * dz)
        val v = speed
        if (d > DRIVE_RANGE || d < 0.45f || v < DUNK_MIN_SPEED) return false
        // Ángulo frontal: nunca desde detrás del tablero.
        if (-dz / d < DUNK_FRONTAL_COS) return false
        return (vel.x * dx + vel.z * dz) / (d * v) > DUNK_AIM_COS
    }

    val canDunk: Boolean get() = hoopDistance < DUNK_RANGE && drivingToHoop()

    private fun brakeAtBounds() {
        val exitX = if (vel.x > 0f) MAX_X - pos.x else MAX_X + pos.x
        val exitZ = if (vel.z > 0f) MAX_Z - pos.z else pos.z - MIN_Z
        val maxX = sqrt(2f * BOUNDS_BRAKING * exitX.coerceAtLeast(0f))
        val maxZ = sqrt(2f * BOUNDS_BRAKING * exitZ.coerceAtLeast(0f))
        vel.x = MathUtils.clamp(vel.x, -maxX, maxX)
        vel.z = MathUtils.clamp(vel.z, -maxZ, maxZ)
    }

    private fun stepAir(dt: Float) {
        accel.setZero()
        airTime += dt
        if (move == Move.DUNK && airTime > apexTime) {
            vel.x = 0f
            vel.z = 0f
        }
        pos.x += vel.x * dt
        pos.z += vel.z * dt
        pos.y = jumpSpeed * airTime - 0.5f * Court.GRAVITY * airTime * airTime
        vel.y = jumpSpeed - Court.GRAVITY * airTime
        if (pos.y <= 0f && airTime > 0.05f) {
            pos.y = 0f
            vel.y = 0f
            grounded = true
            if (move == Move.BLOCK || move == Move.OOP) begin(Move.NONE)
        }
    }

    private fun stepYaw(dt: Float, hasBall: Boolean, foe: Player, ball: Vector3, ballLoose: Boolean) {
        val moving = wishX * wishX + wishZ * wishZ > 0.01f
        var tx = Court.HOOP_X - pos.x
        var tz = Court.HOOP_Z - pos.z
        var rate = 9f
        when {
            move == Move.CROSSOVER -> return
            move == Move.JUMP_SHOT || move == Move.DUNK || move == Move.CLUTCH || move == Move.LOB ||
                move == Move.OOP || move == Move.GATHER ||
                move == Move.PUMP_FAKE || move == Move.STEP_BACK -> rate = 14f
            hasBall && input.body -> {
                // Espalda contra el defensor.
                tx = pos.x - foe.pos.x
                tz = pos.z - foe.pos.z
            }
            hasBall && moving && grounded -> {
                tx = wishX
                tz = wishZ
                rate = 8f
            }
            hasBall -> rate = 5f
            input.body && ballLoose && ball.y > 1f && distanceTo(foe) < 2.5f -> {
                // Box-out: la espalda contra el rival.
                tx = pos.x - foe.pos.x
                tz = pos.z - foe.pos.z
            }
            ballLoose -> {
                tx = ball.x - pos.x
                tz = ball.z - pos.z
            }
            !input.lock && moving && speed > 3f && distanceTo(foe) > 3.5f -> {
                tx = wishX
                tz = wishZ
            }
            else -> {
                tx = foe.pos.x - pos.x
                tz = foe.pos.z - pos.z
            }
        }
        if (tx * tx + tz * tz < 1e-4f) return
        var delta = (atan2(tx, tz) - yaw) % MathUtils.PI2
        if (delta > MathUtils.PI) delta -= MathUtils.PI2
        if (delta < -MathUtils.PI) delta += MathUtils.PI2
        yaw += MathUtils.clamp(delta, -rate * dt, rate * dt)
        if (abs(yaw) > MathUtils.PI2) yaw %= MathUtils.PI2
        updateAxes()
    }

    private fun updateAxes() {
        forward.set(sin(yaw), 0f, cos(yaw))
        right.set(-forward.z, 0f, forward.x)
    }

    /** Límites de la reja y poste del aro. También se llama tras empujones entre cuerpos. */
    fun constrain() {
        if (abs(pos.x) > MAX_X) {
            pos.x = MathUtils.clamp(pos.x, -MAX_X, MAX_X)
            vel.x = 0f
        }
        if (pos.z < MIN_Z || pos.z > MAX_Z) {
            pos.z = MathUtils.clamp(pos.z, MIN_Z, MAX_Z)
            vel.z = 0f
        }
        val dx = pos.x
        val dz = pos.z - Court.POLE_Z
        val d = sqrt(dx * dx + dz * dz)
        val minDist = Court.POLE_RADIUS + BODY_RADIUS
        if (d < minDist) {
            val nx = if (d > 1e-4f) dx / d else 0f
            val nz = if (d > 1e-4f) dz / d else 1f
            pos.x = nx * minDist
            pos.z = Court.POLE_Z + nz * minDist
            val vn = vel.x * nx + vel.z * nz
            if (vn < 0f) {
                vel.x -= vn * nx
                vel.z -= vn * nz
            }
        }
    }

    /** Centro del hitbox de cada mano con los brazos arriba. [side]: -1 izquierda, +1 derecha. */
    fun raisedHand(side: Float, out: Vector3): Vector3 =
        out.set(pos).mulAdd(forward, HAND_FORWARD).mulAdd(right, 0.17f * side).add(0f, HAND_REACH_Y, 0f)

    companion object {
        const val JUMP_SPEED = 4.2f
        const val DUNK_JUMP_SPEED = 4.6f
        const val APEX_TIME = JUMP_SPEED / Court.GRAVITY
        const val DUNK_APEX_TIME = DUNK_JUMP_SPEED / Court.GRAVITY
        const val MAX_SPEED = 5.5f
        const val BODY_RADIUS = 0.32f
        const val HAND_RADIUS = 0.24f
        const val HAND_REACH_Y = 2.34f

        /** Distancia horizontal cuerpo-aro en el ápice de la clavada. */
        const val DUNK_BODY_OFFSET = 0.36f
        const val DUNK_RANGE = 2.4f
        private const val DRIVE_RANGE = 3.5f
        private const val DUNK_MIN_SPEED = 2.5f
        private const val DUNK_FRONTAL_COS = 0.10f
        private const val DUNK_AIM_COS = 0.80f

        const val BURST_TIME = 0.18f
        private const val BURST_ACCEL = 24f
        private const val CROSS_SPEED = 3.6f
        private const val STEP_BACK_SPEED = 3.6f

        private const val BALL_SPEED = 5.2f
        private const val POST_SPEED = 1.9f
        const val STANCE_SPEED = 4.6f
        private const val DRIVE_ACCEL = 9.0f
        private const val SHOE_FRICTION_ACCEL = 10.5f
        private const val DRIBBLE_AGILITY = 0.75f
        private const val STANCE_AGILITY = 1.3f
        private const val SLIP_AGILITY = 0.35f
        private const val PLANT_FACTOR = 0.6f
        private const val HAND_FORWARD = 0.34f

        private const val BOUNDS_BRAKING = 6f
        private const val MAX_X = Court.FENCE_X - 0.4f
        private const val MIN_Z = Court.FENCE_BACK_Z + 0.4f
        private const val MAX_Z = Court.FENCE_FRONT_Z - 0.4f
    }
}
