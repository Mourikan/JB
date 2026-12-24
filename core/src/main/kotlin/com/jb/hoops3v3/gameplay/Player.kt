package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Cinemática del jugador: aceleración limitada por la fricción de la suela, giro finito y salto balístico. */
class Player {
    /** Posición de los pies; `y` es la altura de salto. */
    val pos = Vector3(0f, 0f, 6.2f)
    val prevPos = Vector3(pos)
    val vel = Vector3()
    val accel = Vector3()

    /** Rumbo: 0 mira hacia +Z, PI mira hacia el aro desde la cabecera. */
    var yaw = MathUtils.PI
        private set
    var grounded = true
        private set

    /** Tiempo desde el despegue. */
    var airTime = 0f
        private set

    val forward = Vector3(0f, 0f, -1f)
    val right = Vector3(1f, 0f, 0f)

    val speed: Float get() = sqrt(vel.x * vel.x + vel.z * vel.z)

    fun jump() {
        if (!grounded) return
        grounded = false
        airTime = 0f
        vel.y = JUMP_SPEED
        vel.x *= PLANT_FACTOR
        vel.z *= PLANT_FACTOR
    }

    /** [moveX], [moveZ]: dirección deseada en el mundo, magnitud 0..1. */
    fun step(dt: Float, moveX: Float, moveZ: Float, faceHoop: Boolean, dribbling: Boolean) {
        prevPos.set(pos)
        if (grounded) stepGround(dt, moveX, moveZ, if (dribbling) DRIBBLE_AGILITY else 1f) else stepAir(dt)
        stepYaw(dt, moveX, moveZ, faceHoop)
        constrain()
    }

    private fun stepGround(dt: Float, moveX: Float, moveZ: Float, agility: Float) {
        val dx = moveX * MAX_SPEED - vel.x
        val dz = moveZ * MAX_SPEED - vel.z
        val diff = sqrt(dx * dx + dz * dz)
        accel.setZero()
        if (diff > 1e-5f) {
            // Empujar en la dirección de marcha rinde menos que frenar o cortar con la suela plantada.
            val pushing = dx * vel.x + dz * vel.z >= 0f
            val limit = min(diff, (if (pushing) DRIVE_ACCEL else SHOE_FRICTION_ACCEL) * agility * dt)
            val ax = dx / diff * limit
            val az = dz / diff * limit
            vel.x += ax
            vel.z += az
            accel.set(ax / dt, 0f, az / dt)
        }
        brakeAtBounds()
        pos.x += vel.x * dt
        pos.z += vel.z * dt
    }

    /** Frena antes del límite con la distancia de frenado de la suela, para no perder el bote en seco. */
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
        pos.x += vel.x * dt
        pos.z += vel.z * dt
        pos.y = JUMP_SPEED * airTime - 0.5f * Court.GRAVITY * airTime * airTime
        vel.y = JUMP_SPEED - Court.GRAVITY * airTime
        if (pos.y <= 0f) {
            pos.y = 0f
            vel.y = 0f
            grounded = true
        }
    }

    private fun stepYaw(dt: Float, moveX: Float, moveZ: Float, faceHoop: Boolean) {
        val moving = moveX * moveX + moveZ * moveZ > 0.01f
        val target: Float
        val rate: Float
        if (faceHoop) {
            target = atan2(Court.HOOP_X - pos.x, Court.HOOP_Z - pos.z)
            rate = SHOT_TURN_RATE
        } else if (moving && grounded) {
            target = atan2(moveX, moveZ)
            rate = TURN_RATE
        } else if (grounded && speed < 0.4f) {
            target = atan2(Court.HOOP_X - pos.x, Court.HOOP_Z - pos.z)
            rate = IDLE_TURN_RATE
        } else {
            return
        }
        var delta = (target - yaw) % MathUtils.PI2
        if (delta > MathUtils.PI) delta -= MathUtils.PI2
        if (delta < -MathUtils.PI) delta += MathUtils.PI2
        yaw += MathUtils.clamp(delta, -rate * dt, rate * dt)
        if (abs(yaw) > MathUtils.PI2) yaw %= MathUtils.PI2
        forward.set(sin(yaw), 0f, cos(yaw))
        right.set(-forward.z, 0f, forward.x)
    }

    private fun constrain() {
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

    companion object {
        const val JUMP_SPEED = 4.2f
        const val APEX_TIME = JUMP_SPEED / Court.GRAVITY
        const val FLIGHT_TIME = 2f * APEX_TIME
        const val MAX_SPEED = 5.5f
        private const val DRIVE_ACCEL = 9.0f
        private const val SHOE_FRICTION_ACCEL = 10.5f

        /** Botando se corta menos que sin balón: la mano tiene que llegar al rebote. */
        private const val DRIBBLE_AGILITY = 0.75f
        private const val PLANT_FACTOR = 0.7f
        private const val TURN_RATE = 8f
        private const val SHOT_TURN_RATE = 14f
        private const val IDLE_TURN_RATE = 4f
        private const val BODY_RADIUS = 0.30f
        private const val BOUNDS_BRAKING = 6f
        private const val MAX_X = Court.HALF_WIDTH + 0.4f
        private const val MIN_Z = -0.6f
        private const val MAX_Z = Court.LENGTH + 0.4f
    }
}
