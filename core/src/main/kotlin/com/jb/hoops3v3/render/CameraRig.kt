package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.exp

/** Cámara callejera: detrás del jugador sobre la línea al aro, con el aro siempre encuadrado. */
class CameraRig {
    val camera = PerspectiveCamera(50f, 1280f, 720f).apply {
        near = 0.2f
        far = 110f
    }
    private val position = Vector3()
    private val target = Vector3()
    private val wantedPosition = Vector3()
    private val wantedTarget = Vector3()
    private val away = Vector3()
    private var started = false

    fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    fun update(dt: Float, playerPos: Vector3, ballPos: Vector3, ballInFlight: Boolean) {
        // El sesgo en +Z mantiene la cámara dentro de la cancha aunque el jugador esté bajo el aro.
        away.set(playerPos.x - Court.HOOP_X, 0f, playerPos.z - Court.HOOP_Z + 2.6f)
        if (away.z < 0.8f) away.z = 0.8f
        away.nor()

        wantedPosition.set(playerPos.x, HEIGHT + 0.25f * playerPos.y, playerPos.z)
            .mulAdd(away, DISTANCE)
            .add(away.z * SIDE_OFFSET, 0f, -away.x * SIDE_OFFSET)
        wantedTarget.set(playerPos.x, 1.35f + 0.4f * playerPos.y, playerPos.z)
            .lerp(HOOP, HOOP_WEIGHT)
        if (ballInFlight && ballPos.y > 1f) wantedTarget.lerp(ballPos, 0.16f)

        if (started) {
            position.lerp(wantedPosition, 1f - exp(-4.5f * dt))
            target.lerp(wantedTarget, 1f - exp(-6f * dt))
        } else {
            started = true
            position.set(wantedPosition)
            target.set(wantedTarget)
        }
        camera.position.set(position)
        camera.up.set(0f, 1f, 0f)
        camera.direction.set(target).sub(position).nor()
        camera.update()
    }

    /** Convierte el joystick (x derecha, y adelante) a dirección en el suelo relativa a la vista. */
    fun toWorld(stick: Vector2, out: Vector2): Vector2 {
        val length = Vector2.len(camera.direction.x, camera.direction.z)
        if (length < 1e-4f) return out.set(stick.x, -stick.y)
        val fx = camera.direction.x / length
        val fz = camera.direction.z / length
        return out.set(-fz * stick.x + fx * stick.y, fx * stick.x + fz * stick.y)
    }

    private companion object {
        val HOOP = Vector3(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
        const val DISTANCE = 5.4f
        const val HEIGHT = 2.9f
        const val SIDE_OFFSET = 1.1f
        const val HOOP_WEIGHT = 0.45f
    }
}
