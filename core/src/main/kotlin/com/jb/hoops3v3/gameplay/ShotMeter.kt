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

    /** Lo tapado que está el tiro: de aquí salen la etiqueta y el ancho de la franja verde. */
    var grade = Contest.OPEN
        private set

    /** Bordes de la franja verde, ya con el cansancio del tirador. */
    var greenFrom = grade.greenFrom
        private set
    var greenTo = grade.greenTo
        private set
    val perfect: Boolean get() = released && fill in greenFrom..greenTo

    fun clear() {
        player = null
        released = false
        fill = 0f
    }

    private fun band(how: Contest, scale: Float) {
        grade = how
        greenFrom = how.from(scale)
        greenTo = how.to(scale)
    }

    internal fun release(at: Float, how: Contest, scale: Float) {
        band(how, scale)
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
            band(session.contest.gradeOf(me), session.balance.greenScale(me))
        } else if (player != null && !(released && age < LINGER)) {
            // El dedo ya se levantó pero el balón aún no sale: la barra se queda donde quedó.
            val waiting = player!!.holdTime >= 0f && session.hasBall(player!!)
            if (!waiting) clear()
        }
    }

    private companion object {
        const val LINGER = 0.85f
    }
}
