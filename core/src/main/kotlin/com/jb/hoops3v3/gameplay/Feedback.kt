package com.jb.hoops3v3.gameplay

enum class Tone { GOOD, BAD, NEUTRAL }

/** Mensajes breves y golpes de cámara que la simulación emite para el render. */
class Feedback {
    var text = ""
        private set
    var tone = Tone.NEUTRAL
        private set
    var age = 1e3f
        private set

    /** Contador monótono de micro-sacudidas solicitadas. */
    var shakes = 0
        private set

    /** Intensidad de la última sacudida (1 = normal). */
    var shakePower = 1f
        private set

    fun show(message: String, tone: Tone) {
        text = message
        this.tone = tone
        age = 0f
    }

    fun shake(power: Float = 1f) {
        shakePower = power
        shakes++
    }

    fun step(dt: Float) {
        age += dt
    }
}
