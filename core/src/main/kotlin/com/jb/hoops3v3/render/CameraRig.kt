package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.entities.SpringVector
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.physics.Court
import kotlin.math.exp

/** Cámara streetball: baja, cerca, elástica, con el aro siempre dentro del cuadro. */
class CameraRig {
    val camera = PerspectiveCamera(WIDE, 1280f, 720f).apply {
        near = 0.2f
        far = 110f
    }
    val shake = CameraShake()
    private val position = SpringVector(5.2f, 0.95f)
    private val target = SpringVector(8f, 0.95f)
    private val wantedPosition = Vector3()
    private val wantedTarget = Vector3()
    private val focus = Vector3()
    private val away = Vector3()
    private var started = false
    private var pullBack = 0f
    private var follow = 0f

    fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    fun update(dt: Float, session: GameSession, humanPos: Vector3, rivalPos: Vector3, ballPos: Vector3) {
        val human = session.human
        // Defendiendo, el encuadre se reparte con el portador del balón.
        val defending = session.hasBall(session.rival)
        follow += ((if (defending) 0.40f else 0f) - follow) * (1f - exp(-3f * dt))
        focus.set(humanPos).lerp(rivalPos, follow)

        // El sesgo en +Z mantiene la cámara dentro de la cancha aunque el jugador esté bajo el aro.
        away.set(focus.x - Court.HOOP_X, 0f, focus.z - Court.HOOP_Z + 2.6f)
        if (away.z < 0.8f) away.z = 0.8f
        away.nor()

        val behind = maxOf(
            (rivalPos.x - focus.x) * away.x + (rivalPos.z - focus.z) * away.z,
            (ballPos.x - focus.x) * away.x + (ballPos.z - focus.z) * away.z
        ).coerceIn(0f, MAX_PULL_BACK)
        pullBack += (behind - pullBack) * (1f - exp(-3f * dt))

        wantedPosition.set(focus.x, HEIGHT + 0.25f * focus.y + 0.10f * pullBack, focus.z)
            .mulAdd(away, DISTANCE + pullBack)
            .add(away.z * SIDE_OFFSET, 0f, -away.x * SIDE_OFFSET)
        wantedTarget.set(focus.x, 0.95f + 0.4f * focus.y, focus.z).lerp(HOOP, HOOP_WEIGHT)
        if (session.handler.state == BallState.LOOSE && ballPos.y > 1f) wantedTarget.lerp(ballPos, 0.14f)

        if (started) {
            position.step(dt, wantedPosition)
            target.step(dt, wantedTarget)
        } else {
            started = true
            position.snap(wantedPosition)
            target.snap(wantedTarget)
        }

        // Zoom al atacar el aro; se cierra más en clavadas y alley-oops.
        val finishing = human.move == Move.DUNK || human.move == Move.OOP || session.rival.move == Move.DUNK
        val fov = when {
            finishing -> TIGHT
            session.hasBall(human) && human.drivingToHoop() -> ATTACK
            else -> WIDE
        }
        camera.fieldOfView += (fov - camera.fieldOfView) * (1f - exp(-4f * dt))

        shake.step(dt)
        camera.position.set(position.value)
        shake.apply(camera.position)
        camera.up.set(0f, 1f, 0f)
        camera.direction.set(target.value).sub(position.value).nor()
        camera.update()
        keepHoopInFrame()
    }

    /** Si el aro se acerca al borde, la mira gira lo justo para devolverlo al cuadro. */
    private fun keepHoopInFrame() {
        repeat(3) {
            focus.set(HOOP).prj(camera.combined)
            val overX = focus.x - MathUtils.clamp(focus.x, -SAFE_X, SAFE_X)
            val overY = focus.y - MathUtils.clamp(focus.y, -SAFE_Y, SAFE_Y)
            if (overX == 0f && overY == 0f) return
            val halfV = camera.fieldOfView * 0.5f
            camera.direction.rotate(camera.up, -overX * halfV * camera.viewportWidth / camera.viewportHeight)
            away.set(camera.direction).crs(camera.up).nor()
            camera.direction.rotate(away, overY * halfV)
            camera.update()
        }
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
        const val DISTANCE = 4.9f
        const val HEIGHT = 2.75f
        const val MAX_PULL_BACK = 6f
        const val SIDE_OFFSET = 1.25f
        const val HOOP_WEIGHT = 0.42f
        const val WIDE = 50f
        const val ATTACK = 46f
        const val TIGHT = 42f
        const val SAFE_X = 0.80f
        const val SAFE_Y = 0.62f
    }
}
