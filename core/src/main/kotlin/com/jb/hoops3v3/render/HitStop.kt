package com.jb.hoops3v3.render

import com.jb.hoops3v3.gameplay.GameSession

/** Congela la imagen un instante en cada tapón limpio o mate. La simulación no lo nota: solo recibe menos tiempo de cuadro. */
class HitStop {
    private var session: GameSession? = null
    private var seen = 0
    private var remaining = 0f

    /** Parte de [dt] que avanza el juego en este cuadro. */
    fun filter(dt: Float, now: GameSession): Float {
        if (now !== session) {
            session = now
            seen = now.impacts
            remaining = 0f
        }
        if (now.impacts != seen) {
            seen = now.impacts
            remaining = DURATION
        }
        if (remaining <= 0f) return dt
        val held = minOf(remaining, dt)
        remaining -= held
        return dt - held
    }

    companion object {
        const val DURATION = 0.045f
    }
}
