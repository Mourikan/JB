package com.jb.hoops3v3.render

import com.badlogic.gdx.math.Vector3
import kotlin.math.sin

/** Micro-sacudida de 0.15 s para clavadas y tapones. */
class CameraShake {
    private var remaining = 0f
    private var power = 1f

    fun trigger(power: Float) {
        this.power = power
        remaining = DURATION
    }

    fun step(dt: Float) {
        remaining = (remaining - dt).coerceAtLeast(0f)
    }

    /** Suma el desplazamiento actual a [position]. */
    fun apply(position: Vector3) {
        if (remaining <= 0f) return
        val strength = remaining / DURATION * AMPLITUDE * power
        val t = DURATION - remaining
        position.add(sin(t * 190f) * strength, sin(t * 240f + 1f) * strength, 0f)
    }

    private companion object {
        const val DURATION = 0.15f
        const val AMPLITUDE = 0.075f
    }
}
