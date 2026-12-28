package com.jb.hoops3v3.gameplay

enum class Tone { GOOD, BAD, NEUTRAL }

/** Mensajes breves que la simulación emite para el render. */
class Feedback {
    var text = ""
        private set
    var tone = Tone.NEUTRAL
        private set
    var age = 1e3f
        private set

    /** Segundos en pantalla. */
    var life = 1.25f
        private set

    fun show(message: String, tone: Tone, life: Float = 1.25f) {
        this.life = life
        text = message
        this.tone = tone
        age = 0f
    }

    fun step(dt: Float) {
        age += dt
    }
}
