package com.jb.hoops3v3.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Efectos del juego, sintetizados muestra a muestra. */
enum class Sfx { BOUNCE, SWISH, RIM, BOARD, SQUEAK, WHISTLE, CHEER, FENCE, THUD, CLAP }

/** Genera cada efecto en memoria como un `.wav` PCM de 16 bits mono. */
object StreetAudioSynth {
    const val RATE = 32000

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
            Sfx.CHEER -> cheer()
            Sfx.FENCE -> fence()
            Sfx.THUD -> thud()
            Sfx.CLAP -> clap()
        }
        val peak = wave.maxOf { abs(it) }.coerceAtLeast(1e-4f)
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

    /** Golpe hueco de goma: grave que cae de tono y chasquido del asfalto. */
    private fun bounce(): FloatArray {
        val body = Oscillator()
        val ring = Oscillator()
        val slap = Noise(3)
        return synth(0.26f) { t ->
            val low = body.next(78f + 95f * exp(-t * 55f)) * exp(-t * 17f)
            val air = ring.next(410f - 90f * min(t * 8f, 1f)) * exp(-t * 34f) * 0.20f
            tanh((low + air) * 1.6f) + slap.band(1700f, 0.9f) * exp(-t * 120f) * 0.55f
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

    /** Red: roce de nailon que sube y se apaga en dos latigazos. */
    private fun swish(): FloatArray {
        val a = Noise(11)
        val b = Noise(12)
        return synth(0.46f) { t ->
            val first = exp(-((t - 0.07f) / 0.045f).let { it * it })
            val second = exp(-((t - 0.20f) / 0.075f).let { it * it }) * 0.55f
            a.band(3200f + 2400f * t, 1.1f) * (first + second) + b.band(1400f, 1.3f) * first * 0.35f
        }
    }

    /** Aro: parciales inarmónicos de un anillo de acero. */
    private fun rim(): FloatArray {
        val hz = floatArrayOf(312f, 548f, 871f, 1287f, 1934f, 2710f)
        val decay = floatArrayOf(5.5f, 7f, 9f, 12f, 17f, 24f)
        val gain = floatArrayOf(0.55f, 1f, 0.75f, 0.50f, 0.32f, 0.20f)
        val tones = Array(hz.size) { Oscillator() }
        val hit = Noise(21)
        return synth(0.62f) { t ->
            var sum = hit.band(2300f, 0.8f) * exp(-t * 160f) * 0.7f
            for (i in hz.indices) sum += tones[i].next(hz[i] * (1f + 0.004f * exp(-t * 30f))) * exp(-t * decay[i]) * gain[i]
            // El soporte vibra al volver a su sitio.
            sum * (1f + 0.28f * sin(t * 2f * PI.toFloat() * 23f) * exp(-t * 6f))
        }
    }

    /** Tablero: golpe seco de vidrio con marco metálico. */
    private fun board(): FloatArray {
        val a = Oscillator()
        val b = Oscillator()
        val c = Oscillator()
        val hit = Noise(31)
        return synth(0.32f) { t ->
            a.next(146f + 40f * exp(-t * 60f)) * exp(-t * 20f) + b.next(392f) * exp(-t * 28f) * 0.5f + c.next(1130f) * exp(-t * 40f) * 0.22f +
                hit.band(1200f, 0.8f) * exp(-t * 130f) * 0.8f
        }
    }

    /** Suela que patina: goma excitada por fricción, con armónicos y vibrato. */
    private fun squeak(): FloatArray {
        val a = Oscillator()
        val b = Oscillator()
        val c = Oscillator()
        val scrape = Noise(41)
        return synth(0.17f) { t ->
            val env = min(1f, t / 0.012f) * exp(-((t - 0.05f).coerceAtLeast(0f)) * 26f)
            val hz = 1850f + 620f * sin(t * 24f) + 45f * sin(t * 2f * PI.toFloat() * 58f)
            (a.next(hz) + 0.40f * b.next(hz * 2.01f) + 0.16f * c.next(hz * 3.02f) + scrape.band(3600f, 1.5f) * 0.30f) * env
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
    private fun cheer(): FloatArray {
        val random = Random(61)
        val seconds = 2.3f
        val out = FloatArray((seconds * RATE).toInt())
        repeat(26) { k ->
            val pitch = (if (k % 2 == 0) 135f else 225f) * (0.85f + 0.4f * random.nextFloat())
            val delay = 0.22f * random.nextFloat() * random.nextFloat()
            val length = 1.1f + 0.9f * random.nextFloat()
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
        repeat(34) { k ->
            val from = ((0.25f + 1.7f * random.nextFloat()) * RATE).toInt()
            val clap = Noise(100 + k)
            val hz = 1100f + 900f * random.nextFloat()
            val gain = 2.2f * random.nextFloat()
            for (i in 0 until RATE / 25) if (from + i < out.size) out[from + i] += clap.band(hz, 1.4f) * exp(-i / RATE.toFloat() * 150f) * gain
        }
        for (i in out.indices) out[i] = tanh(out[i] * 0.16f)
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
