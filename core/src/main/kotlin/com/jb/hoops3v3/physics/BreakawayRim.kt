package com.jb.hoops3v3.physics

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Aro abatible: un golpe seco o un mate lo doblan hacia abajo por la bisagra del tablero y un muelle amortiguado lo
 * devuelve a la horizontal. Lo siguen el hierro que se dibuja y los ocho anclajes de la red.
 */
class BreakawayRim {
    /** Radianes que cuelga el aro; negativo si rebota por encima de la horizontal. */
    var angle = 0f
        private set
    private var speed = 0f

    val degrees: Float get() = angle * MathUtils.radiansToDegrees

    /** Veces que ha cedido y máximo alcanzado desde el último golpe, en grados (telemetría). */
    var flexes = 0
        private set
    var peak = 0f
        private set

    /** Impulso de un balonazo contra el hierro, en N·s. Por debajo de [THRESHOLD] el muelle no cede. */
    fun hit(impulse: Float) {
        val j = abs(impulse)
        if (j <= THRESHOLD) return
        bend(MIN_FLEX + (j - THRESHOLD) * FLEX_PER_IMPULSE)
    }

    /** Un mate se cuelga de él: [degrees] según con cuánta violencia. */
    fun dunk(degrees: Float = DUNK_FLEX) = bend(degrees)

    /** Le da la velocidad con la que el muelle llega justo a [degrees] grados. */
    private fun bend(degrees: Float) {
        val wanted = min(degrees, MAX_FLEX) * MathUtils.degreesToRadians
        if (wanted <= angle) return
        flexes++
        peak = 0f
        // Lo que ya está doblado se descuenta: dos golpes seguidos nunca pasan del tope.
        speed = max(speed, sqrt(wanted * wanted - max(angle, 0f).let { it * it }) * KICK)
    }

    fun step(dt: Float) {
        if (angle == 0f && speed == 0f) return
        speed += (-OMEGA * OMEGA * angle - 2f * DAMPING * OMEGA * speed) * dt
        angle += speed * dt
        if (angle > LIMIT) {
            angle = LIMIT
            speed = min(speed, 0f)
        }
        if (degrees > peak) peak = degrees
        if (abs(angle) < REST_ANGLE && abs(speed) < REST_ANGLE * OMEGA) {
            angle = 0f
            speed = 0f
        }
    }

    /** Lleva a su sitio un punto del aro en reposo, a [x], [z] en planta y a la altura del hierro. */
    fun place(x: Float, z: Float, out: Vector3): Vector3 {
        val reach = z - HINGE_Z
        return out.set(x, Court.HOOP_Y - sin(angle) * reach, HINGE_Z + cos(angle) * reach)
    }

    companion object {
        const val HINGE_Z = Court.BOARD_Z + 0.02f

        /** Impulso desde el que salta el pestillo, y flexión con el golpe justo, máxima y de un mate, en grados. */
        const val THRESHOLD = 1.8f
        const val MIN_FLEX = 3f
        const val MAX_FLEX = 12f
        const val DUNK_FLEX = 9.5f

        /** Mates de exhibición y póster: este último llega al tope del muelle. */
        const val SHOW_FLEX = 11f
        const val POSTER_FLEX = MAX_FLEX
        private const val FLEX_PER_IMPULSE = 2.6f

        /** Frecuencia del muelle, 4.6 Hz, y amortiguamiento: oscila tres o cuatro veces y se para. */
        private const val OMEGA = 28.9f
        private const val DAMPING = 0.16f
        private val LIMIT = MAX_FLEX * MathUtils.degreesToRadians
        private const val REST_ANGLE = 0.0006f

        /** Velocidad inicial por radián de pico de un oscilador con ese amortiguamiento. */
        private val KICK = run {
            val root = sqrt(1f - DAMPING * DAMPING)
            OMEGA * exp(DAMPING / root * kotlin.math.atan2(root, DAMPING).coerceAtMost(PI.toFloat() / 2f))
        }
    }
}
