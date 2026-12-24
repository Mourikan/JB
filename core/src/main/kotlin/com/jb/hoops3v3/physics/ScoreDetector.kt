package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.Vector3

/** Canasta válida = cruce descendente de dos planos dentro del cilindro del aro. */
class ScoreDetector {
    var onePointers = 0
        private set
    var twoPointers = 0
        private set
    val points: Int get() = onePointers + 2 * twoPointers

    private var armed = false
    private var pendingValue = 1

    /** Fija el valor del tiro según la distancia de los pies al aro en el despegue. */
    fun beginShot(takeoffDistance: Float) {
        pendingValue = if (takeoffDistance > Court.THREE_POINT_RADIUS) 2 else 1
        armed = false
    }

    fun cancel() {
        armed = false
    }

    /** Devuelve los puntos anotados en este sub-paso (0, 1 o 2). */
    fun step(prev: Vector3, now: Vector3): Int {
        if (now.y >= Court.HOOP_Y) armed = false
        if (crossesDown(prev, now, Court.HOOP_Y)) armed = insideAt(prev, now, Court.HOOP_Y)
        if (!armed || !crossesDown(prev, now, LOWER_PLANE)) return 0
        armed = false
        if (!insideAt(prev, now, LOWER_PLANE)) return 0
        if (pendingValue == 2) twoPointers++ else onePointers++
        return pendingValue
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
    }
}
