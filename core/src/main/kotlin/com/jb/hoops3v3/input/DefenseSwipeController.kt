package com.jb.hoops3v3.input

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2

/**
 * Defensa de un solo pulgar: MARCA mantenida y, sin levantar el dedo, un deslizamiento hacia SALTO o hacia ROBO. Sigue
 * únicamente al dedo que pulsó MARCA. Volver al centro recupera la marca y rearma el gesto.
 */
class DefenseSwipeController {
    enum class Gesture { NONE, BLOCK, STEAL }

    var pointer = NONE
        private set

    /** Gesto ya disparado y aún con el dedo puesto. */
    var fired = Gesture.NONE
        private set

    /** Hacia dónde apunta el dedo antes de llegar al umbral. */
    var leaning = Gesture.NONE
        private set

    /** Recorrido hasta el umbral, 0..1. */
    var progress = 0f
        private set

    val origin = Vector2()
    val finger = Vector2()
    private val toBlock = Vector2()
    private val toSteal = Vector2()
    private val shift = Vector2()
    private var threshold = 1f

    val active: Boolean get() = pointer != NONE

    /** MARCA sigue mantenida: el dedo está puesto y no ha disparado nada. */
    val guarding: Boolean get() = active && fired == Gesture.NONE

    fun begin(id: Int, x: Float, y: Float, anchor: Vector2, radius: Float, block: Vector2, steal: Vector2) {
        pointer = id
        fired = Gesture.NONE
        origin.set(x, y)
        finger.set(origin)
        toBlock.set(block).sub(anchor).nor()
        toSteal.set(steal).sub(anchor).nor()
        threshold = radius * DEAD_ZONE
        leaning = Gesture.NONE
        progress = 0f
    }

    /** Devuelve el gesto justo en el movimiento que cruza el umbral. El recorrido cuenta desde donde se posó el dedo. */
    fun drag(id: Int, x: Float, y: Float): Gesture {
        if (id != pointer || !active) return Gesture.NONE
        finger.set(x, y)
        shift.set(finger).sub(origin)
        val length = shift.len()
        progress = MathUtils.clamp(length / threshold, 0f, 1f)
        leaning = aim(length)
        if (fired != Gesture.NONE) {
            if (length < threshold * REARM) fired = Gesture.NONE
            return Gesture.NONE
        }
        if (length <= threshold || leaning == Gesture.NONE) return Gesture.NONE
        fired = leaning
        return fired
    }

    private fun aim(length: Float): Gesture {
        if (length < threshold * 0.2f) return Gesture.NONE
        val up = shift.dot(toBlock) / length
        val left = shift.dot(toSteal) / length
        return when {
            up >= left && up > SECTOR -> Gesture.BLOCK
            left > SECTOR -> Gesture.STEAL
            else -> Gesture.NONE
        }
    }

    fun reset() {
        pointer = NONE
        fired = Gesture.NONE
        leaning = Gesture.NONE
        progress = 0f
    }

    companion object {
        /** Fracción del radio de MARCA que el pulgar puede moverse sin disparar nada. */
        const val DEAD_ZONE = 0.65f
        private const val REARM = 0.55f

        /** Coseno del semiángulo de cada sector. */
        private const val SECTOR = 0.55f
        private const val NONE = -1
    }
}
