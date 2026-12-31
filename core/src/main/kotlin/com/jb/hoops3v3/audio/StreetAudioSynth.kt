package com.jb.hoops3v3.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Efectos del juego, sintetizados muestra a muestra. */
enum class Sfx { BOUNCE, SWISH, RIM, BOARD, SQUEAK, WHISTLE, CHEER, FENCE, THUD, CLAP, CHIRP, CHIME, PIN, ROAR, AMBIENT }

/** Genera cada efecto en memoria como un `.wav` PCM de 16 bits mono. */
object StreetAudioSynth {
    const val RATE = 32000
    private const val PARK_SECONDS = 8f

    fun wav(sfx: Sfx): ByteArray = encode(render(sfx))

    /** Onda normalizada en -1..1, sin clics al principio ni al final. */
    fun render(sfx: Sfx): FloatArray {
        val wave = when (sfx) {
            Sfx.BOUNCE -> bounce()
            Sfx.SWISH -> swish()
            Sfx.RIM -> rim()
            Sfx.BOARD -> board()
            Sfx.SQUEAK -> squeak()
            Sfx.WHISTLE -> whistle()
            Sfx.CHEER -> cheer(26, 2.3f, 61)
            Sfx.ROAR -> cheer(40, 3.1f, 67)
            Sfx.PIN -> pin()
            Sfx.AMBIENT -> park()
            Sfx.FENCE -> fence()
            Sfx.THUD -> thud()
            Sfx.CLAP -> clap()
            Sfx.CHIRP -> chirp()
            Sfx.CHIME -> chime()
        }
        val peak = wave.maxOf { abs(it) }.coerceAtLeast(1e-4f)
        // El bucle ya casa consigo mismo: abrirlo y cerrarlo a cero lo delataría en cada vuelta.
        if (sfx == Sfx.AMBIENT) return FloatArray(wave.size) { wave[it] / peak * 0.92f }
        val attack = RATE / 1000
        val release = RATE / 80
        return FloatArray(wave.size) { i ->
            wave[i] / peak * 0.92f * min(1f, i / attack.toFloat()) * min(1f, (wave.size - 1 - i) / release.toFloat())
        }
    }

    private inline fun synth(seconds: Float, sample: (Float) -> Float): FloatArray =
        FloatArray((seconds * RATE).toInt()) { sample(it / RATE.toFloat()) }

    /** Fase acumulada: permite barrer la frecuencia sin saltos. */
    private class Oscillator {
        private var phase = 0.0
        fun next(hz: Float): Float {
            phase += hz / RATE
            phase -= phase.toInt()
            return sin(phase * 2.0 * PI).toFloat()
        }
    }

    /** Filtro de estado variable de dos polos sobre ruido blanco. */
    private class Noise(seed: Int) {
        private val random = Random(seed)
        private var low = 0f
        private var band = 0f
        fun band(hz: Float, q: Float): Float {
            step(hz, q)
            return band
        }

        fun low(hz: Float): Float {
            step(hz, 0.8f)
            return low
        }

        private fun step(hz: Float, q: Float) {
            val f = 2f * sin(PI.toFloat() * min(hz, RATE / 6.5f) / RATE)
            low += f * band
            val high = random.nextFloat() * 2f - 1f - low - band / q
            band += f * high
        }
    }

    /** Bote en asfalto: el aire del balón suena hueco, con la goma golpeando encima y un grano corto del suelo. */
    private fun bounce(): FloatArray {
        val body = Oscillator()
        val hollow = Oscillator()
        val ring = Oscillator()
        val slap = Noise(3)
        val grit = Noise(5)
        return synth(0.28f) { t ->
            val low = body.next(72f + 105f * exp(-t * 60f)) * exp(-t * 16f)
            // La cavidad del balón: dos modos que se apagan deprisa.
            val air = hollow.next(236f - 30f * min(t * 9f, 1f)) * exp(-t * 26f) * 0.42f + ring.next(492f) * exp(-t * 46f) * 0.16f
            tanh((low + air) * 1.7f) + slap.band(1500f, 0.9f) * exp(-t * 135f) * 0.60f + grit.band(3900f, 0.7f) * exp(-t * 210f) * 0.22f
        }
    }

    /** Palmada: chasquido seco de dos palmas con el aire que escapa detrás. */
    private fun clap(): FloatArray {
        val skin = Noise(17)
        val air = Noise(23)
        val cup = Oscillator()
        return synth(0.16f) { t ->
            tanh((skin.band(1450f, 1.4f) * exp(-t * 62f) * 2.2f + air.band(2900f, 0.8f) * exp(-t * 110f) * 0.8f + cup.next(330f) * exp(-t * 70f) * 0.35f) * 1.4f)
        }
    }

    /** Red limpia: el nailon restalla, silba al abrirse y cae con un segundo latigazo más flojo. */
    private fun swish(): FloatArray {
        val a = Noise(11)
        val b = Noise(12)
        val snap = Noise(13)
        return synth(0.44f) { t ->
            val first = exp(-((t - 0.055f) / 0.036f).let { it * it })
            val second = exp(-((t - 0.19f) / 0.070f).let { it * it }) * 0.42f
            a.band(3500f + 2600f * t, 1.3f) * (first + second) + b.band(1500f, 1.4f) * first * 0.30f + snap.band(4600f, 0.8f) * exp(-t * 95f) * 0.45f
        }
    }

    /** Aro: parciales inarmónicos de un anillo de acero que se queda vibrando en su bisagra. */
    private fun rim(): FloatArray {
        val hz = floatArrayOf(287f, 548f, 871f, 1287f, 1934f, 2710f, 3620f)
        val decay = floatArrayOf(3.8f, 5.2f, 7.4f, 11f, 16f, 24f, 34f)
        val gain = floatArrayOf(0.62f, 1f, 0.74f, 0.50f, 0.32f, 0.20f, 0.12f)
        val tones = Array(hz.size) { Oscillator() }
        val twin = Array(hz.size) { Oscillator() }
        val hit = Noise(21)
        return synth(0.85f) { t ->
            var sum = hit.band(2300f, 0.8f) * exp(-t * 170f) * 0.8f
            for (i in hz.indices) {
                // Cada modo son dos casi iguales que baten entre sí: el temblor del hierro.
                val f = hz[i] * (1f + 0.004f * exp(-t * 30f))
                sum += (tones[i].next(f) + 0.55f * twin[i].next(f * 1.011f)) * exp(-t * decay[i]) * gain[i]
            }
            sum * (1f + 0.34f * sin(t * 2f * PI.toFloat() * 4.6f) * exp(-t * 5f))
        }
    }

    /** Tablero acrílico: golpe seco y apagado de la lámina, sin cola. */
    private fun board(): FloatArray {
        val a = Oscillator()
        val b = Oscillator()
        val c = Oscillator()
        val hit = Noise(31)
        return synth(0.24f) { t ->
            a.next(128f + 55f * exp(-t * 80f)) * exp(-t * 27f) + b.next(343f) * exp(-t * 38f) * 0.55f + c.next(905f) * exp(-t * 62f) * 0.26f +
                hit.band(1050f, 0.9f) * exp(-t * 150f) * 0.95f
        }
    }

    /** Suela que patina: la goma se engancha y se suelta cientos de veces por segundo mientras el pie frena. */
    private fun squeak(): FloatArray = rubber(0.20f, 1620f, 760f, 0.075f, 41)

    /** Paso lateral en guardia: el mismo roce, corto y más agudo. */
    private fun chirp(): FloatArray = rubber(0.09f, 2150f, 420f, 0.024f, 43)

    private fun rubber(seconds: Float, from: Float, rise: Float, hold: Float, seed: Int): FloatArray {
        val a = Oscillator()
        val b = Oscillator()
        val c = Oscillator()
        val scrape = Noise(seed)
        val wobble = Noise(seed + 1)
        return synth(seconds) { t ->
            val env = min(1f, t / 0.007f) * exp(-(t - hold).coerceAtLeast(0f) * 42f)
            // El tono sube mientras el pie se clava y tiembla sin regularidad, como la goma de verdad.
            val hz = from + rise * min(t / (hold * 1.6f), 1f) + 120f * wobble.low(70f)
            val grain = 0.62f + 0.38f * sin(t * 2f * PI.toFloat() * 172f)
            (tanh((a.next(hz) + 0.48f * b.next(hz * 2.003f) + 0.22f * c.next(hz * 3.01f)) * 1.5f) * grain + scrape.band(4200f, 1.2f) * 0.42f) * env
        }
    }

    /** Dos notas suaves: vía libre para atacar. */
    private fun chime(): FloatArray {
        val a = Oscillator()
        val b = Oscillator()
        return synth(0.42f) { t ->
            a.next(587.3f) * exp(-t * 11f) * min(1f, t / 0.012f) +
                (if (t > 0.09f) b.next(880f) * exp(-(t - 0.09f) * 10f) * min(1f, (t - 0.09f) / 0.012f) else 0f) * 0.8f
        }
    }

    /** Silbato de árbitro con bolita: trino entre dos tonos y soplo. */
    private fun whistle(): FloatArray {
        val a = Oscillator()
        val b = Oscillator()
        val breath = Noise(51)
        return synth(0.58f) { t ->
            val gate = when {
                t < 0.13f -> min(1f, t / 0.012f) * min(1f, (0.13f - t) / 0.02f)
                t < 0.18f -> 0f
                else -> min(1f, (t - 0.18f) / 0.012f) * min(1f, (0.58f - t) / 0.08f)
            }
            val pea = sin(t * 2f * PI.toFloat() * 41f)
            (a.next(2650f + 95f * pea) + 0.55f * b.next(3120f + 80f * pea)) * (0.72f + 0.28f * pea) * gate + breath.band(3400f, 1.4f) * 0.16f * gate
        }
    }

    /** Público: muchas voces con formantes de «¡oh!» que se abren, silbidos y palmas dispersas. */
    private fun cheer(voices: Int, seconds: Float, seed: Int): FloatArray {
        val random = Random(seed)
        val out = FloatArray((seconds * RATE).toInt())
        repeat(voices) { k ->
            val pitch = (if (k % 2 == 0) 135f else 225f) * (0.85f + 0.4f * random.nextFloat())
            val delay = 0.22f * random.nextFloat() * random.nextFloat()
            val length = (1.1f + 0.9f * random.nextFloat()) * seconds / 2.3f
            val vibrato = 4.5f + 2f * random.nextFloat()
            val voice = Array(9) { Oscillator() }
            val gain = 0.6f + 0.5f * random.nextFloat()
            val from = (delay * RATE).toInt()
            for (i in from until min(out.size, from + (length * RATE).toInt())) {
                val t = (i - from) / RATE.toFloat()
                val env = min(1f, t / 0.09f) * (1f - t / length).coerceAtLeast(0f).let { it * it * (3f - 2f * it) }
                val hz = pitch * (1f + 0.35f * min(t / 0.25f, 1f) - 0.16f * t + 0.012f * sin(t * 2f * PI.toFloat() * vibrato))
                // La boca se abre de «o» a «a».
                val f1 = 480f + 300f * min(t / 0.4f, 1f)
                val f2 = 900f + 340f * min(t / 0.4f, 1f)
                var s = 0f
                for (h in voice.indices) {
                    val f = hz * (h + 1)
                    s += voice[h].next(f) * (formant(f, f1, 150f) + 0.6f * formant(f, f2, 190f) + 0.18f * formant(f, 2600f, 420f) + 0.03f)
                }
                out[i] += s * env * gain
            }
        }
        val crowd = Noise(62)
        for (i in out.indices) {
            val t = i / RATE.toFloat()
            out[i] += crowd.band(950f + 350f * min(t, 1f), 0.9f) * min(1f, t / 0.12f) * (1f - t / seconds) * 3.0f
        }
        repeat(voices * 13 / 10) { k ->
            val from = ((0.25f + (seconds - 0.6f) * random.nextFloat()) * RATE).toInt()
            val clap = Noise(100 + k)
            val hz = 1100f + 900f * random.nextFloat()
            val gain = 2.2f * random.nextFloat()
            for (i in 0 until RATE / 25) if (from + i < out.size) out[from + i] += clap.band(hz, 1.4f) * exp(-i / RATE.toFloat() * 150f) * gain
        }
        for (i in out.indices) out[i] = tanh(out[i] * 4.2f / voices)
        return out
    }

    /** Balón estampado contra el cristal: palmada, lámina que se comba y goma aplastada en un solo golpe. */
    private fun pin(): FloatArray {
        val sheet = Oscillator()
        val pane = Oscillator()
        val ball = Oscillator()
        val skin = Noise(91)
        val dust = Noise(92)
        return synth(0.32f) { t ->
            tanh((sheet.next(116f + 70f * exp(-t * 70f)) * exp(-t * 19f) + pane.next(361f) * exp(-t * 30f) * 0.6f + ball.next(224f) * exp(-t * 34f) * 0.4f +
                skin.band(1500f, 1.2f) * exp(-t * 95f) * 1.9f + dust.band(3300f, 0.8f) * exp(-t * 170f) * 0.8f) * 1.3f)
        }
    }

    /** Parque de barrio en bucle: rumor de ciudad, hojas, voces lejanas sin palabras y algún pájaro. */
    private fun park(): FloatArray {
        val size = (PARK_SECONDS * RATE).toInt()
        val over = RATE
        val city = Noise(101)
        val leaves = Noise(102)
        val voices = Noise(103)
        val long = FloatArray(size + over) { i ->
            val t = i / RATE.toFloat()
            // Todas las ondulaciones dan vueltas enteras en el bucle.
            val slow = t * 2f * PI.toFloat() / PARK_SECONDS
            city.low(210f) * (1.0f + 0.25f * sin(slow)) + leaves.band(2400f, 0.6f) * 0.055f * (1f + 0.5f * sin(slow * 2f + 1f)) +
                voices.band(620f + 120f * sin(slow * 3f), 2.2f) * 0.075f * (1f + 0.6f * sin(slow * 5f + 2f))
        }
        val out = FloatArray(size) { i ->
            // El último segundo se funde con lo que venía antes del primero.
            if (i >= over) long[i] else {
                val k = i / over.toFloat()
                long[i] * kotlin.math.sqrt(k) + long[size + i] * kotlin.math.sqrt(1f - k)
            }
        }
        val random = Random(104)
        for (at in floatArrayOf(1.4f, 1.75f, 4.6f, 6.1f, 6.38f)) {
            val tone = Oscillator()
            val base = 2500f + 900f * random.nextFloat()
            val from = (at * RATE).toInt()
            val length = (0.11f * RATE).toInt()
            for (i in 0 until length) if (from + i < size) {
                val u = i / length.toFloat()
                out[from + i] += tone.next(base + 700f * sin(u * PI.toFloat() * 2f)) * sin(u * PI.toFloat()) * 0.10f
            }
        }
        return out
    }

    private fun formant(hz: Float, center: Float, width: Float): Float {
        val d = (hz - center) / width
        return 1f / (1f + d * d)
    }

    /** Reja: malla que tintinea. */
    private fun fence(): FloatArray {
        val random = Random(71)
        val hz = FloatArray(14) { 700f + 3600f * random.nextFloat() }
        val at = FloatArray(14) { 0.16f * random.nextFloat() }
        val tones = Array(14) { Oscillator() }
        val hit = Noise(72)
        return synth(0.50f) { t ->
            var sum = hit.band(1800f, 0.8f) * exp(-t * 45f) * 1.4f
            for (i in hz.indices) {
                val s = tones[i].next(hz[i])
                if (t > at[i]) sum += s * exp(-(t - at[i]) * 15f) * 0.30f
            }
            sum
        }
    }

    /** Cuerpo contra el suelo. */
    private fun thud(): FloatArray {
        val a = Oscillator()
        val scuff = Noise(81)
        return synth(0.34f) { t ->
            tanh(a.next(52f + 60f * exp(-t * 40f)) * exp(-t * 14f) * 1.8f) + scuff.low(900f) * exp(-t * 13f) * 0.9f
        }
    }

    private fun encode(wave: FloatArray): ByteArray {
        val bytes = wave.size * 2
        val out = ByteArray(44 + bytes)
        var k = 0
        fun text(s: String) = s.forEach { out[k++] = it.code.toByte() }
        fun int(v: Int, size: Int) = repeat(size) { out[k++] = (v shr (8 * it)).toByte() }
        text("RIFF")
        int(36 + bytes, 4)
        text("WAVEfmt ")
        int(16, 4)
        int(1, 2)
        int(1, 2)
        int(RATE, 4)
        int(RATE * 2, 4)
        int(2, 2)
        int(16, 2)
        text("data")
        int(bytes, 4)
        for (s in wave) int((s * 32767f).toInt(), 2)
        return out
    }
}
