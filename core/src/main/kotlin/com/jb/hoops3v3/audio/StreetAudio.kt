package com.jb.hoops3v3.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.Array as GdxArray
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.render.Cue
import com.jb.hoops3v3.render.CueKind
import java.util.EnumMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.math.exp
import kotlin.math.min
import kotlin.random.Random

/** Sintetiza los efectos en segundo plano y los dispara con los sucesos del partido. Sin audio, el juego sigue en silencio. */
class StreetAudio : Disposable {
    private val ready = ConcurrentLinkedQueue<Pair<Sfx, FileHandle>>()
    private val sounds = EnumMap<Sfx, Sound>(Sfx::class.java)
    private val rest = FloatArray(Sfx.entries.size)
    private val random = Random(5)

    init {
        thread(name = "sintetizador", isDaemon = true) {
            for (sfx in Sfx.entries) try {
                // SoundPool solo abre ficheros: el sonido generado en RAM pasa por el almacenamiento privado.
                val file = Gdx.files.local("sfx/${sfx.name.lowercase()}.wav")
                file.writeBytes(StreetAudioSynth.wav(sfx), false)
                ready.add(sfx to file)
            } catch (e: Exception) {
                Gdx.app.error("StreetHoops", "Efecto $sfx", e)
            }
        }
    }

    /** Segundos de sonido fuerte recién lanzado: lo siguiente entra más bajo para que la suma no sature. */
    private var load = 0f
    private var volume = 0f
    private var pan = 0f
    private var ambient = -1L

    /** [volume] global: los menús suenan de fondo. [excitement]: euforia de la grada, que levanta el murmullo. */
    fun update(dt: Float, cues: GdxArray<Cue>, volume: Float, excitement: Float) {
        val next = ready.poll()
        if (next != null) try {
            sounds[next.first] = Gdx.audio.newSound(next.second)
        } catch (e: Exception) {
            Gdx.app.error("StreetHoops", "Carga de ${next.first}", e)
        }
        this.volume = volume
        load *= exp(-dt * LOAD_FADE)
        for (i in rest.indices) rest[i] -= dt
        murmur(volume, excitement)
        for (i in 0 until cues.size) react(cues[i])
    }

    /** El parque de fondo: una sola voz en bucle, muy por debajo de todo lo demás. */
    private fun murmur(volume: Float, excitement: Float) {
        val park = sounds[Sfx.AMBIENT] ?: return
        val level = volume * (AMBIENT_LEVEL + 0.07f * min(excitement, 1f))
        if (ambient < 0L) ambient = park.loop(level) else park.setVolume(ambient, level)
    }

    /** Calla el fondo y corta las colas: pausa, segundo plano o carga. Vuelve solo con el siguiente [update]. */
    fun hush() {
        if (ambient < 0L) return
        ambient = -1L
        for (sound in sounds.values) sound.stop()
    }

    private fun play(sfx: Sfx, gain: Float, pitch: Float = 1f, wait: Float = 0.06f) {
        if (rest[sfx.ordinal] > 0f) return
        rest[sfx.ordinal] = wait
        val level = MathUtils.clamp(gain, 0f, 1f) * HEADROOM / (1f + 0.55f * load)
        load += gain
        sounds[sfx]?.play(level * volume, pitch * (0.96f + 0.08f * random.nextFloat()), pan)
    }

    private fun react(cue: Cue) {
        pan = MathUtils.clamp(cue.pos.x / 9f, -0.7f, 0.7f)
        when (cue.kind) {
            CueKind.BOUNCE -> play(Sfx.BOUNCE, 0.06f + 0.74f * cue.power, 0.90f + 0.16f * cue.power)
            CueKind.RIM -> play(Sfx.RIM, 0.14f + 0.70f * cue.power, 1.04f - 0.10f * cue.power)
            CueKind.BOARD -> play(Sfx.BOARD, 0.14f + 0.70f * cue.power)
            CueKind.FENCE -> play(Sfx.FENCE, 0.20f + 0.45f * cue.power, wait = 0.2f)
            CueKind.SWISH -> play(Sfx.SWISH, 0.80f * cue.power, wait = 0.3f)
            CueKind.WHISTLE -> play(Sfx.WHISTLE, 0.55f * cue.power, wait = 0.8f)
            CueKind.CUT -> play(Sfx.SQUEAK, 0.10f + 0.20f * cue.power, 0.85f + 0.35f * random.nextFloat(), 0.22f)
            CueKind.SHUFFLE -> play(Sfx.CHIRP, 0.10f + 0.12f * cue.power, 0.90f + 0.30f * random.nextFloat(), 0.30f)
            CueKind.CLEARED -> play(Sfx.CHIME, 0.22f, wait = 0.5f)
            CueKind.BURST -> play(Sfx.SQUEAK, 0.32f, 1.15f, 0.22f)
            CueKind.BLOCK -> {
                // Seco: palma y balón.
                play(Sfx.CLAP, 0.85f, 0.82f)
                crowd(0.40f)
            }
            CueKind.PIN -> {
                // La palma, el balón y el cristal, todo a la vez.
                rest[Sfx.BOARD.ordinal] = 0f
                play(Sfx.PIN, 1f, wait = 0.3f)
                roar(0.75f)
            }
            CueKind.SLAP -> play(Sfx.CLAP, 0.55f + 0.40f * cue.power, 1.18f, 0.10f)
            CueKind.CLAP -> play(Sfx.CLAP, 0.42f, 1.05f, 0.10f)
            CueKind.BODY -> play(Sfx.THUD, 0.28f + 0.40f * cue.power, 1.12f, 0.14f)
            CueKind.THUMP -> play(Sfx.THUD, 0.15f + 0.45f * cue.power, 1.5f, 0.10f)
            CueKind.LAND -> play(Sfx.THUD, 0.14f * cue.power, 1.35f)
            CueKind.DUNK_LAND -> play(Sfx.THUD, 0.55f)
            CueKind.DUNK -> {
                rest[Sfx.RIM.ordinal] = 0f
                play(Sfx.RIM, 0.95f, 0.86f)
                crowd(0.70f)
            }
            CueKind.SHOWTIME -> roar(0.75f)
            CueKind.POSTER -> roar(1f)
            CueKind.VICTORY -> roar(1f)
            CueKind.TRIPLE -> crowd(0.62f * cue.power, 1.06f)
            CueKind.BASKET -> crowd(0.34f)
            CueKind.PERFECT -> Unit
        }
    }

    private fun crowd(gain: Float, pitch: Float = 1f) {
        if (rest[Sfx.ROAR.ordinal] > 0f) return
        play(Sfx.CHEER, gain, pitch, 1.5f)
    }

    /** Ovación de jugadón: sustituye a la corriente, no se le suma. */
    private fun roar(gain: Float) {
        if (rest[Sfx.ROAR.ordinal] > 0f) return
        play(Sfx.ROAR, gain, 1f, 2.0f)
        rest[Sfx.CHEER.ordinal] = 1.5f
    }

    override fun dispose() {
        hush()
        sounds.values.forEach { it.dispose() }
        sounds.clear()
    }

    private companion object {
        /** Margen de la mezcla y rapidez con que se olvida lo que acaba de sonar. */
        const val HEADROOM = 0.82f
        const val LOAD_FADE = 9f
        const val AMBIENT_LEVEL = 0.13f
    }
}
