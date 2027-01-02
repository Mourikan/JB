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
import kotlin.math.max
import kotlin.math.min

/**
 * Cámara de retransmisión: detrás del balón, a 3,7 m de altura y siempre de cara al aro, que queda centrado en el cuarto superior del
 * cuadro. Los seis jugadores y el balón caben siempre. Ni la lente ni la inclinación cambian: se acerca o se aleja despacio y sin cortes. Un mate o el punto final la empujan
 * unos centímetros hacia el aro, siempre dentro del margen de seguridad.
 */
class RealisticBasketballCamera {
    val camera = PerspectiveCamera(LENS, 1280f, 720f).apply {
        near = 0.2f
        far = 110f
    }

    /** x: giro alrededor de la canasta; y: distancia a ella. */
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
        // Se coloca detrás del balón y mira siempre al aro; bajo canasta vuelve al eje.
        val depth = MathUtils.clamp(ballPos.z / PAN_DEPTH, 0f, 1f)
        val pan = MathUtils.clamp(ballPos.x * PAN * depth, -MAX_PAN, MAX_PAN)
        val half = MathUtils.sinDeg(LENS / 2f) / MathUtils.cosDeg(LENS / 2f)
        val wide = half * camera.viewportWidth / camera.viewportHeight
        val sin = MathUtils.sin(pan)
        val cos = MathUtils.cos(pan)
        var reach = NEAREST
        for (p in session.players) if (p.active) {
            val at = positions[p.index]
            val x = at.x + p.vel.x * LOOK_AHEAD
            val z = at.z + max(p.vel.z, 0f) * LOOK_AHEAD
            reach = max(reach, need(x, 0f, z, sin, cos, wide, half))
            reach = max(reach, need(x, PLAYER_TOP + at.y, z, sin, cos, wide, half))
        }
        reach = max(reach, need(ballPos.x, min(ballPos.y, HIGHEST), ballPos.z, sin, cos, wide, half))
        wanted.set(pan, min(reach + SPARE, FARTHEST), 0f)
        if (started) rail.step(dt, wanted) else {
            started = true
            rail.snap(wanted)
        }
        val s = MathUtils.sin(rail.value.x)
        val c = MathUtils.cos(rail.value.x)
        recoil(dt, session.match.phase == Phase.OVER)
        val back = rail.value.y - push - close
        wantedPosition.set(Court.HOOP_X + s * back, EYE_Y, Court.HOOP_Z + c * back)
        point.set(-s * COS_TILT, -SIN_TILT, -c * COS_TILT).add(wantedPosition)
        look(wantedPosition, point)
    }

    /** Distancia a la canasta, medida en el suelo, con la que un punto entra justo en la zona segura del cuadro. */
    private fun need(x: Float, y: Float, z: Float, sin: Float, cos: Float, wide: Float, half: Float): Float {
        val dx = x - Court.HOOP_X
        val dz = z - Court.HOOP_Z
        val side = abs(dx * cos - dz * sin)
        val up = y - EYE_Y
        val across = (side / (wide * SAFE_X) + up * SIN_TILT) / COS_TILT
        val low = half * SAFE_BOTTOM
        val high = half * SAFE_TOP
        val vertical = if (up > 0f) up * (COS_TILT + SIN_TILT * high) / (COS_TILT * high - SIN_TILT)
        else -up * (COS_TILT - SIN_TILT * low) / (SIN_TILT + COS_TILT * low)
        return max(across, vertical) + dx * sin + dz * cos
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
        const val LENS = 42.5f
        const val MENU_LENS = 50f

        /** Inclinación hacia abajo y altura del objetivo: con ambas fijas el aro no se mueve de su sitio en el cuadro. */
        const val TILT = 12.7f
        const val EYE_Y = 3.7f
        val SIN_TILT = MathUtils.sinDeg(TILT)
        val COS_TILT = MathUtils.cosDeg(TILT)

        /** Distancia a la canasta. */
        const val NEAREST = 13.6f
        const val FARTHEST = 23f
        const val SPARE = 0.35f

        /** Giro por metro de balón descentrado, tope (10 grados) y profundidad a la que se aplica entero. */
        const val PAN = 0.029f
        const val MAX_PAN = 0.175f
        const val PAN_DEPTH = 6f
        const val LOOK_AHEAD = 0.40f

        /** Fracción del cuadro en la que tiene que caber todo: arriba manda el marcador; abajo, los pies. */
        const val SAFE_X = 0.90f
        const val SAFE_TOP = 0.78f
        const val SAFE_BOTTOM = 0.84f
        const val PLAYER_TOP = 1.95f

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
