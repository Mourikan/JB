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

    /** Postura baja: defensiva, o protegiendo el balón con el cuerpo. */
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

    /** Bandeja en carrera. */
    LAYUP,

    /** Gancho corto sin carrera bajo el aro. */
    HOOK,

    /** Balón recogido en pleno salto para soltarlo en el descenso. */
    CLUTCH,

    /** Gesto de pase al tablero. */
    LOB,

    /** En el aire hacia un pase para rematarlo. */
    OOP,
    PASS,

    /** Ofrece el balón a un compañero que cruza. */
    HANDOFF,
    CROSSOVER,
    STEP_BACK,
    JAB,
    STEAL,

    /** Salto vertical con brazos arriba: tapón o rebote. */
    BLOCK,

    /** Plancha por un balón suelto. */
    DIVE,

    /** Falta dura: se abraza al rival. */
    FOUL,

    /** En el asfalto tras perder el equilibrio. */
    FALLEN
}

/** Cinemática y acciones de un jugador. Humano e IA comparten exactamente estas leyes. */
class Player(val index: Int, val team: Int, var attributes: Attributes = Attributes()) {
    /** Falso si no juega este partido o ya fue retirado de la cancha. */
    var active = true
    var fouls = 0
    var ejected = false

    /** Rival asignado en defensa. */
    var mark: Player? = null

    /** Duración de la pulsación de SALTO pendiente de decidir entre salto y falta; -1 = ninguna. */
    var guardPress = -1f

    /** Un defensor ya tocó el balón en este tiro: el contacto posterior es limpio. */
    var contested = false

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

    /** Extensión horizontal del brazo que clava. */
    var armReach = DUNK_BODY_OFFSET
        private set

    /** Tiempo a salvo de otro ankle breaker; sobrevive a los saques. */
    var ankleCooldown = 0f

    /** Suela patinando: el cambio de dirección del rival le pilló a contrapié. */
    var slip = 0f

    /** Hacia dónde mira al pasar. */
    var aimX = 0f
    var aimZ = 0f

    /** Dirección del último impulso explosivo. */
    val burst = Vector3()

    val speed: Float get() = sqrt(vel.x * vel.x + vel.z * vel.z)
    val hoopDistance: Float get() = Court.distanceToHoop(pos.x, pos.z)
    val prone: Boolean get() = move == Move.FALLEN || move == Move.DIVE
    val balanced: Boolean get() = grounded && recovery <= 0f && !prone
    val available: Boolean get() = active && !prone

    /** Gesto de tiro con el balón ya en el aire o subiendo. */
    val shooting: Boolean
        get() = move == Move.JUMP_SHOT || move == Move.DUNK || move == Move.LAYUP || move == Move.HOOK || move == Move.CLUTCH

    /** Dirección en la que cae o se lanza. */
    var fallX = 0f
        private set
    var fallZ = 1f
        private set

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
        guardPress = -1f
        contested = false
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
        // La carrera que llevaba al despegar se conserva entera hasta el aterrizaje.
        launch(JUMP_SPEED * attributes.spring)
    }

    /** Despega en parábola para que el balón llegue sobre el aro justo en el ápice. */
    fun jumpToDunk() {
        begin(Move.DUNK)
        launch(DUNK_JUMP_SPEED * attributes.spring)
        val d = max(hoopDistance, 1e-3f)
        val k = (d - DUNK_BODY_OFFSET) / d / apexTime
        vel.x = (Court.HOOP_X - pos.x) * k
        vel.z = (Court.HOOP_Z - pos.z) * k
    }

    /** Bandeja: conserva la carrera y llega en el ápice al costado del aro por el que entra. */
    fun jumpToLayup() {
        begin(Move.LAYUP)
        launch(JUMP_SPEED * attributes.spring)
        val rx = pos.x - Court.HOOP_X
        val rz = max(pos.z - Court.HOOP_Z, 0.35f)
        val r = sqrt(rx * rx + rz * rz)
        val gx = Court.HOOP_X + rx / r * LAYUP_RADIUS
        val gz = Court.HOOP_Z + rz / r * LAYUP_RADIUS
        val limit = MathUtils.clamp(speed + 0.6f, 2.2f, 5f)
        val vx = (gx - pos.x) / apexTime
        val vz = (gz - pos.z) / apexTime
        val v = sqrt(vx * vx + vz * vz)
        val k = if (v > limit) limit / v else 1f
        vel.x = vx * k
        vel.z = vz * k
    }

    /** Gancho rápido: salto corto casi vertical. */
    fun jumpToHook() {
        begin(Move.HOOK)
        launch(HOOK_JUMP_SPEED * attributes.spring)
    }

    /** Pierde el equilibrio hacia (dirX, dirZ), unitario, con un empujón extra. */
    fun fall(dirX: Float, dirZ: Float, push: Float) {
        begin(Move.FALLEN)
        fallX = dirX
        fallZ = dirZ
        vel.x += dirX * push
        vel.z += dirZ * push
        resetAction()
    }

    /** Plancha horizontal con salida explosiva. */
    fun dive(dx: Float, dz: Float) {
        val d = max(sqrt(dx * dx + dz * dz), 0.01f)
        begin(Move.DIVE)
        fallX = dx / d
        fallZ = dz / d
        vel.x = fallX * DIVE_SPEED
        vel.z = fallZ * DIVE_SPEED
        yaw = atan2(fallX, fallZ)
        updateAxes()
        resetAction()
    }

    private fun resetAction() {
        holdTime = -1f
        guardPress = -1f
        slip = 0f
        recovery = 0f
        hasDribbled = false
    }

    /** Despega en carrera hacia un balón que viene del tablero. */
    fun jumpToCatch(vx: Float, vz: Float) {
        begin(Move.OOP)
        launch(DUNK_JUMP_SPEED * attributes.spring)
        vel.x = vx
        vel.z = vz
    }

    /** Balón atrapado en el aire: el cuerpo sigue su inercia y el brazo se estira para clavar al pasar junto al aro. */
    fun catchToDunk(tapTime: Float) {
        begin(Move.DUNK)
        val dx = Court.HOOP_X - pos.x
        val dz = Court.HOOP_Z - pos.z
        val v = max(speed, 0.5f)
        val nearest = (dx * vel.x + dz * vel.z) / (v * v) - DUNK_BODY_OFFSET / v
        val slam = MathUtils.clamp(airTime + nearest, airTime + 0.10f, max(apexTime + 0.06f, airTime + 0.12f))
        val left = slam - airTime
        val ex = dx - vel.x * left
        val ez = dz - vel.z * left
        armReach = MathUtils.clamp(sqrt(ex * ex + ez * ez), 0.20f, MAX_ARM_REACH)
        pressClock = tapTime + airTime
        holdTime = tapTime + slam
        optimalAir = slam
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
        armReach = DUNK_BODY_OFFSET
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
        ankleCooldown = max(0f, ankleCooldown - dt)

        when {
            !grounded -> stepAir(dt)
            prone -> stepSlide(dt)
            else -> stepGround(dt, hasBall, dribbling)
        }
        stepYaw(dt, hasBall, foe, ball, ballLoose)
        constrain()
    }

    /** Cuerpo contra el asfalto: solo fricción, hasta que se incorpora. */
    private fun stepSlide(dt: Float) {
        accel.setZero()
        val v = speed
        if (v > 1e-4f) {
            val k = max(0f, 1f - SLIDE_FRICTION * dt / v)
            vel.x *= k
            vel.z *= k
        }
        pos.x += vel.x * dt
        pos.z += vel.z * dt
        if (moveTime > (if (move == Move.DIVE) DIVE_TIME else FALL_TIME)) begin(Move.NONE)
    }

    private fun stepGround(dt: Float, hasBall: Boolean, dribbling: Boolean) {
        var wantX = wishX
        var wantZ = wishZ
        var maxSpeed = if (hasBall) BALL_SPEED else MAX_SPEED
        var agility = if (dribbling) DRIBBLE_AGILITY * attributes.agility else 1f
        when {
            move == Move.GATHER || move == Move.PUMP_FAKE -> {
                // Gather en carrera hacia el aro conserva la inercia (entrada); si no, se planta.
                if (move == Move.GATHER && attackingRim()) agility = 0f
                wantX = 0f
                wantZ = 0f
            }
            move == Move.JAB || move == Move.STEP_BACK && moveTime > BURST_TIME -> {
                wantX = 0f
                wantZ = 0f
                agility = 1f
            }
            move == Move.PASS || move == Move.HANDOFF || move == Move.LOB -> maxSpeed *= 0.45f
            move == Move.FOUL -> agility = 1.6f
            recovery > 0f -> {
                maxSpeed *= 0.35f
                agility = 0.6f
            }
            input.body && hasBall -> maxSpeed = POST_SPEED
            input.body -> {
                maxSpeed = STANCE_SPEED * attributes.stance
                agility = STANCE_AGILITY * attributes.stance
            }
        }
        if (slip > 0f) agility = min(agility, SLIP_AGILITY)

        accel.setZero()
        if ((move == Move.CROSSOVER || move == Move.STEP_BACK) && moveTime < BURST_TIME) {
            val target = if (move == Move.CROSSOVER) CROSS_SPEED else STEP_BACK_SPEED
            val along = vel.dot(burst)
            val gain = min(BURST_ACCEL * attributes.agility * dt, max(0f, target - along))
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
        brakeAtBounds(hasBall)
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

    /** Llega al aro con la carrera que ya trae y la fuerza de la última zancada. */
    val canDunk: Boolean
        get() = hoopDistance < DUNK_RANGE && drivingToHoop() && (hoopDistance - DUNK_BODY_OFFSET) / DUNK_APEX_TIME < speed + LAST_STRIDE

    /** Se acerca al aro con ritmo desde cualquier ángulo: la carrera se conserva para bandeja o clavada. */
    fun attackingRim(): Boolean {
        val d = hoopDistance
        val v = speed
        if (d > DRIVE_RANGE || v < LAYUP_MIN_SPEED || pos.z < Court.HOOP_Z - 0.3f) return false
        return (vel.x * (Court.HOOP_X - pos.x) + vel.z * (Court.HOOP_Z - pos.z)) / (max(d, 0.01f) * v) > LAYUP_AIM_COS
    }

    /** Con balón nadie pisa la línea; sin él se puede salir a salvar un balón hasta la reja. */
    private fun brakeAtBounds(hasBall: Boolean) {
        val maxAbsX = if (hasBall) Court.HALF_WIDTH - LINE_MARGIN else MAX_X
        val minZ = if (hasBall) LINE_MARGIN else MIN_Z
        val maxAbsZ = if (hasBall) Court.LENGTH - LINE_MARGIN else MAX_Z
        val exitX = if (vel.x > 0f) maxAbsX - pos.x else maxAbsX + pos.x
        val exitZ = if (vel.z > 0f) maxAbsZ - pos.z else pos.z - minZ
        val maxX = sqrt(2f * BOUNDS_BRAKING * exitX.coerceAtLeast(0f))
        val maxZ = sqrt(2f * BOUNDS_BRAKING * exitZ.coerceAtLeast(0f))
        vel.x = MathUtils.clamp(vel.x, -maxX, maxX)
        vel.z = MathUtils.clamp(vel.z, -maxZ, maxZ)
    }

    private fun stepAir(dt: Float) {
        accel.setZero()
        airTime += dt
        if (move == Move.DUNK && airTime > apexTime) {
            // Las manos en el aro frenan el cuerpo.
            val v = speed
            val k = if (v > 1e-4f) max(0f, 1f - RIM_GRIP * dt / v) else 0f
            vel.x *= k
            vel.z *= k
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
            if (move == Move.FALLEN) moveTime = 0f
        }
    }

    private fun stepYaw(dt: Float, hasBall: Boolean, foe: Player, ball: Vector3, ballLoose: Boolean) {
        val moving = wishX * wishX + wishZ * wishZ > 0.01f
        var tx = Court.HOOP_X - pos.x
        var tz = Court.HOOP_Z - pos.z
        var rate = 9f
        when {
            move == Move.CROSSOVER || move == Move.HANDOFF || prone -> return
            move == Move.LAYUP -> rate = 6f
            move == Move.PASS && aimX * aimX + aimZ * aimZ > 0.01f -> {
                tx = aimX
                tz = aimZ
                rate = 16f
            }
            move == Move.FOUL -> {
                tx = ball.x - pos.x
                tz = ball.z - pos.z
                rate = 16f
            }
            move == Move.JUMP_SHOT || move == Move.HOOK || move == Move.DUNK || move == Move.CLUTCH || move == Move.LOB ||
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
            !input.body && moving && speed > 2.6f && sqrt((ball.x - pos.x).let { it * it } + (ball.z - pos.z).let { it * it }) > 3.2f -> {
                tx = wishX
                tz = wishZ
            }
            else -> {
                tx = ball.x - pos.x
                tz = ball.z - pos.z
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
        const val MAX_SPEED = 5.2f
        const val BODY_RADIUS = 0.36f
        const val HAND_RADIUS = 0.24f
        const val HAND_REACH_Y = 2.34f

        /** Distancia horizontal cuerpo-aro en el ápice de la clavada. */
        const val DUNK_BODY_OFFSET = 0.36f
        const val DUNK_RANGE = 2.4f
        private const val DRIVE_RANGE = 3.5f
        private const val DUNK_MIN_SPEED = 2.3f
        private const val DUNK_FRONTAL_COS = 0.10f
        private const val DUNK_AIM_COS = 0.80f

        /** Alcance de la bandeja y del gancho, medidos en el despegue. */
        const val LAYUP_RANGE = 2.9f
        const val HOOK_RANGE = 1.85f
        private const val LAYUP_MIN_SPEED = 1.5f
        private const val LAYUP_AIM_COS = 0.45f
        private const val LAYUP_RADIUS = 0.78f
        private const val HOOK_JUMP_SPEED = 3.5f
        const val FALL_TIME = 1.1f
        const val DIVE_TIME = 1.15f
        private const val DIVE_SPEED = 6.6f
        const val LAST_STRIDE = 1.2f
        private const val RIM_GRIP = 22f
        private const val MAX_ARM_REACH = 0.72f
        private const val SLIDE_FRICTION = 5.5f
        private const val LINE_MARGIN = 0.25f

        const val BURST_TIME = 0.18f
        private const val BURST_ACCEL = 24f
        private const val CROSS_SPEED = 3.6f
        private const val STEP_BACK_SPEED = 3.6f

        private const val BALL_SPEED = 4.6f
        private const val POST_SPEED = 1.9f
        const val STANCE_SPEED = 3.9f
        private const val DRIVE_ACCEL = 9.5f
        private const val SHOE_FRICTION_ACCEL = 12f
        private const val DRIBBLE_AGILITY = 0.9f
        private const val STANCE_AGILITY = 1.1f
        private const val SLIP_AGILITY = 0.55f
        private const val HAND_FORWARD = 0.34f

        private const val BOUNDS_BRAKING = 6f
        private const val MAX_X = Court.FENCE_X - 0.4f
        private const val MIN_Z = Court.FENCE_BACK_Z + 0.4f
        private const val MAX_Z = Court.FENCE_FRONT_Z - 0.4f
    }
}
