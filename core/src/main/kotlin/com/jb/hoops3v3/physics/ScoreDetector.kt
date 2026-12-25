package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.Vector3

/** Canasta válida = cruce descendente de dos planos dentro del cilindro del aro. Cada enceste cuenta una sola vez. */
class ScoreDetector {
    private var armed = false

    /** El balón se coló en el aro desde abajo: lo que caiga después no vale hasta que alguien lo juegue de nuevo. */
    private var fromBelow = false
    private var cooldown = 0f

    fun reset() {
        armed = false
        fromBelow = false
    }

    /** La pausa entre canastas corre siempre, también con el balón en las manos. */
    fun tick(dt: Float) {
        cooldown = (cooldown - dt).coerceAtLeast(0f)
    }

    /** Verdadero en el sub-paso exacto en que el balón completa el cruce. */
    fun step(prev: Vector3, now: Vector3): Boolean {
        if (prev.y < Court.HOOP_Y && now.y >= Court.HOOP_Y && insideAt(prev, now, Court.HOOP_Y)) fromBelow = true
        if (now.y >= Court.HOOP_Y) armed = false
        if (crossesDown(prev, now, Court.HOOP_Y)) armed = !fromBelow && cooldown <= 0f && insideAt(prev, now, Court.HOOP_Y)
        if (!armed || !crossesDown(prev, now, LOWER_PLANE)) return false
        armed = false
        if (!insideAt(prev, now, LOWER_PLANE)) return false
        cooldown = COOLDOWN
        return true
    }

    private fun crossesDown(prev: Vector3, now: Vector3, plane: Float) = prev.y >= plane && now.y < plane

    private fun insideAt(prev: Vector3, now: Vector3, plane: Float): Boolean {
        val t = (prev.y - plane) / (prev.y - now.y)
        val x = prev.x + (now.x - prev.x) * t
        val z = prev.z + (now.z - prev.z) * t
        return Court.distanceToHoop(x, z) < Court.R_RIM
    }

    companion object {
        const val LOWER_PLANE = 2.75f
        const val COOLDOWN = 1f

        /** Puntos según la distancia de los pies al aro en el despegue. */
        fun valueFrom(takeoffDistance: Float) = if (takeoffDistance > Court.THREE_POINT_RADIUS) 2 else 1
    }
}
