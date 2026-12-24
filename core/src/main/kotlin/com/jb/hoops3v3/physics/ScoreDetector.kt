package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.Vector3

/** Canasta válida = cruce descendente de dos planos dentro del cilindro del aro. */
class ScoreDetector {
    private var armed = false

    fun reset() {
        armed = false
    }

    /** Verdadero en el sub-paso exacto en que el balón completa el cruce. */
    fun step(prev: Vector3, now: Vector3): Boolean {
        if (now.y >= Court.HOOP_Y) armed = false
        if (crossesDown(prev, now, Court.HOOP_Y)) armed = insideAt(prev, now, Court.HOOP_Y)
        if (!armed || !crossesDown(prev, now, LOWER_PLANE)) return false
        armed = false
        return insideAt(prev, now, LOWER_PLANE)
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

        /** Puntos según la distancia de los pies al aro en el despegue. */
        fun valueFrom(takeoffDistance: Float) = if (takeoffDistance > Court.THREE_POINT_RADIUS) 2 else 1
    }
}
