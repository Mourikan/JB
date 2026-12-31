package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.entities.SpringVector
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Cámara de retransmisión: desde detrás del perímetro, alta y mirando a canasta, con los seis jugadores, el balón y el aro
 * siempre dentro. La lente no cambia nunca: se acerca o se aleja sobre raíles, despacio y sin cortes. Un mate o el punto final la empujan
 * unos centímetros hacia el aro, siempre dentro del margen de seguridad.
 */
class RealisticBasketballCamera {
    val camera = PerspectiveCamera(LENS, 1280f, 720f).apply {
        near = 0.2f
        far = 110f
    }

    /** x: panorámica; y: metros de raíl; z: punto del suelo al que mira, de lado. */
    private val rail = SpringVector(3.0f, 1f)
    private val wanted = Vector3()
    private val position = SpringVector(4.6f, 0.95f)
    private val target = SpringVector(8f, 0.95f)
    private val wantedPosition = Vector3()
    private val wantedTarget = Vector3()
    private val away = Vector3()
    private val point = Vector3()
    private var started = false
    private var orbiting = false
    private var orbitClock = 0f

    /** Empujón hacia la jugada, en metros, con su velocidad; y acercamiento sostenido al terminar el partido. */
    private var push = 0f
    private var pushSpeed = 0f
    private var close = 0f

    fun react(cue: Cue) {
        val kick = when (cue.kind) {
            CueKind.POSTER, CueKind.VICTORY -> 1f
            CueKind.SHOWTIME, CueKind.PIN -> 0.8f
            CueKind.DUNK -> 0.55f
            else -> return
        }
        pushSpeed = max(pushSpeed, kick * KICK)
    }

    private fun recoil(dt: Float, ended: Boolean) {
        pushSpeed += (-PUSH_OMEGA * PUSH_OMEGA * push - 2f * PUSH_DAMP * PUSH_OMEGA * pushSpeed) * dt
        push = MathUtils.clamp(push + pushSpeed * dt, -0.05f, MAX_PUSH)
        close += ((if (ended) END_CLOSE else 0f) - close) * min(1f, 1.4f * dt)
    }

    fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    /** Olvida la posición anterior: el siguiente encuadre entra directo. */
    fun cut() {
        started = false
        push = 0f
        pushSpeed = 0f
        close = 0f
    }

    /** Órbita lenta de los menús alrededor de la jugada, con la acción desplazada hacia la derecha. */
    fun orbit(dt: Float, ballPos: Vector3) {
        if (!orbiting) started = false
        orbiting = true
        orbitClock += dt
        val angle = MathUtils.sin(orbitClock * 0.085f + 0.35f) * 1.35f
        wantedPosition.set(MathUtils.sin(angle) * 7.4f, 2.5f + 0.7f * MathUtils.sin(orbitClock * 0.13f), 3.4f + MathUtils.cos(angle) * 7.4f)
        wantedTarget.set(ballPos.x * 0.35f, 1.55f, 2.4f + ballPos.z * 0.22f)
        away.set(wantedTarget).sub(wantedPosition)
        away.y = 0f
        away.nor()
        // Mira a la izquierda de la acción para dejarla fuera del panel.
        wantedTarget.add(away.z * ORBIT_SHIFT, 0f, -away.x * ORBIT_SHIFT)
        if (started) {
            position.step(dt, wantedPosition)
            target.step(dt, wantedTarget)
        } else {
            started = true
            position.snap(wantedPosition)
            target.snap(wantedTarget)
        }
        camera.fieldOfView = MENU_LENS
        look(position.value, target.value)
    }

    fun update(dt: Float, session: GameSession, positions: Array<Vector3>, ballPos: Vector3) {
        if (orbiting) started = false
        orbiting = false
        camera.fieldOfView = LENS
        // Panorámica muy corta hacia el lado del balón: el stick sigue significando siempre lo mismo.
        val pan = MathUtils.clamp(ballPos.x * PAN, -MAX_PAN, MAX_PAN)
        val half = MathUtils.sinDeg(LENS / 2f) / MathUtils.cosDeg(LENS / 2f)
        val wide = half * camera.viewportWidth / camera.viewportHeight
        // Ejes de la vista: la inclinación es fija, así que lo que falta por encuadrar se resuelve alejándose.
        val sin = MathUtils.sin(pan)
        val cos = MathUtils.cos(pan)
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (p in session.players) if (p.active) {
            val at = positions[p.index]
            val x = across(at.x + p.vel.x * LOOK_AHEAD, at.z + p.vel.z * LOOK_AHEAD, sin, cos)
            left = min(left, x)
            right = max(right, x)
        }
        val ball = across(ballPos.x, ballPos.z, sin, cos)
        left = min(left, ball)
        right = max(right, ball)
        val middle = MathUtils.lerp((left + right) / 2f, ball, BALL_WEIGHT)
        var reach = NEAREST
        for (p in session.players) if (p.active) {
            val at = positions[p.index]
            reach = max(reach, need(at.x + p.vel.x * LOOK_AHEAD, 0f, at.z + max(p.vel.z, 0f) * LOOK_AHEAD, middle, sin, cos, wide, half))
            reach = max(reach, need(at.x, PLAYER_TOP + at.y, at.z, middle, sin, cos, wide, half))
        }
        reach = max(reach, need(ballPos.x, min(ballPos.y, HIGHEST), ballPos.z, middle, sin, cos, wide, half))
        reach = max(reach, need(Court.HOOP_X, HOOP_TOP, Court.HOOP_Z, middle, sin, cos, wide, half))
        wanted.set(pan, min(reach + SPARE, FARTHEST), middle)
        if (started) rail.step(dt, wanted) else {
            started = true
            rail.snap(wanted)
        }
        val s = MathUtils.sin(rail.value.x)
        val c = MathUtils.cos(rail.value.x)
        // El eje horizontal de la vista es (-sin, -cos); su derecha, (cos, -sin).
        point.set(rail.value.z * c, AIM_Y, AIM_Z - rail.value.z * s)
        recoil(dt, session.match.phase == Phase.OVER)
        val back = rail.value.y - push - close
        wantedPosition.set(point.x + s * back * COS_TILT, point.y + back * SIN_TILT, point.z + c * back * COS_TILT)
        look(wantedPosition, point)
    }

    /** Coordenada horizontal en pantalla de un punto del suelo, en metros desde el eje de la canasta. */
    private fun across(x: Float, z: Float, sin: Float, cos: Float) = x * cos - (z - AIM_Z) * sin

    /** Metros de raíl con los que un punto entra justo en la zona segura del cuadro. */
    private fun need(x: Float, y: Float, z: Float, middle: Float, sin: Float, cos: Float, wide: Float, half: Float): Float {
        val side = across(x, z, sin, cos) - middle
        val ahead = -(x * sin + (z - AIM_Z) * cos)
        val up = y - AIM_Y
        // Profundidad y altura respecto a la mira, ya con la inclinación.
        val depth = ahead * COS_TILT - up * SIN_TILT
        val lift = ahead * SIN_TILT + up * COS_TILT
        val vertical = if (lift > 0f) lift / (half * SAFE_TOP) else -lift / (half * SAFE_BOTTOM)
        return max(abs(side) / (wide * SAFE_X), vertical) - depth
    }

    private fun look(from: Vector3, at: Vector3) {
        camera.position.set(from)
        camera.up.set(0f, 1f, 0f)
        camera.direction.set(at).sub(from).nor()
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
        /** Lente fija del partido y de los menús, en grados verticales. */
        const val LENS = 36f
        const val MENU_LENS = 50f

        /** Inclinación hacia abajo: 21 grados. */
        const val TILT = 21f
        val SIN_TILT = MathUtils.sinDeg(TILT)
        val COS_TILT = MathUtils.cosDeg(TILT)

        /** Punto al que apunta cuando nadie tira del encuadre: por delante de la bombilla. */
        const val AIM_Y = 1.75f
        const val AIM_Z = 4.6f
        const val NEAREST = 9.5f
        const val FARTHEST = 19f
        const val SPARE = 0.6f
        const val PAN = 0.022f
        const val MAX_PAN = 0.15f
        const val BALL_WEIGHT = 0.12f
        const val LOOK_AHEAD = 0.45f

        /** Fracción del cuadro en la que tiene que caber todo: arriba manda el marcador; abajo, los pies. */
        const val SAFE_X = 0.90f
        const val SAFE_TOP = 0.76f
        const val SAFE_BOTTOM = 0.84f
        const val PLAYER_TOP = 1.95f
        const val HOOP_TOP = 3.75f

        /** Empujón: arranque en m/s, muelle y tope. Queda por debajo de [SPARE]: nadie se sale. */
        const val KICK = 5.2f
        const val PUSH_OMEGA = 9f
        const val PUSH_DAMP = 0.85f
        const val MAX_PUSH = 0.30f
        const val END_CLOSE = 0.25f

        /** Un balón muy alto puede salirse un instante: no se aleja la cámara por él. */
        const val HIGHEST = 4.2f
        const val ORBIT_SHIFT = 2.1f
    }
}
