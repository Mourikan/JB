package com.jb.hoops3v3.gameplay

/** Estado de la barra de tiro del usuario: lo escribe la simulación y solo lo lee la interfaz. */
class ShotMeter {
    /** Tirador al que acompaña la barra; nulo si no hay nada que enseñar. */
    var player: Player? = null
        private set
    var fill = 0f
        private set
    var released = false
        private set

    /** Segundos desde que se soltó. */
    var age = 0f
        private set
    val perfect: Boolean get() = released && ShotSolver.green(fill)

    fun clear() {
        player = null
        released = false
        fill = 0f
    }

    internal fun release(at: Float) {
        fill = at
        released = true
        age = 0f
    }

    internal fun step(dt: Float, session: GameSession) {
        age += dt
        val me = session.controlled
        val loading = me != null && session.hasBall(me) && session.aerial.lob == null && me.holdTime < 0f &&
            (me.move == Move.GATHER || me.shooting && !me.grounded)
        if (loading) {
            player = me
            released = false
            fill = me!!.fillAt(me.pressClock)
        } else if (player != null && !(released && age < LINGER)) {
            // El dedo ya se levantó pero el balón aún no sale: la barra se queda donde quedó.
            val waiting = player!!.holdTime >= 0f && session.hasBall(player!!)
            if (!waiting) clear()
        }
    }

    private companion object {
        const val LINGER = 0.55f
    }
}
