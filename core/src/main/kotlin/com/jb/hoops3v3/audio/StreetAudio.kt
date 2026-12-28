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

    /** [volume] global: los menús suenan de fondo. */
    fun update(dt: Float, cues: GdxArray<Cue>, volume: Float) {
        ready.poll()?.let { (sfx, file) ->
            try {
                sounds[sfx] = Gdx.audio.newSound(file)
            } catch (e: Exception) {
                Gdx.app.error("StreetHoops", "Carga de $sfx", e)
            }
        }
        for (i in rest.indices) rest[i] -= dt
        for (cue in cues) react(cue, volume)
    }

    private fun react(cue: Cue, volume: Float) {
        val pan = MathUtils.clamp(cue.pos.x / 9f, -0.7f, 0.7f)
        fun play(sfx: Sfx, gain: Float, pitch: Float = 1f, wait: Float = 0.06f) {
            if (rest[sfx.ordinal] > 0f) return
            rest[sfx.ordinal] = wait
            sounds[sfx]?.play(MathUtils.clamp(gain * volume, 0f, 1f), pitch * (0.96f + 0.08f * random.nextFloat()), pan)
        }
        when (cue.kind) {
            CueKind.BOUNCE -> play(Sfx.BOUNCE, 0.06f + 0.74f * cue.power, 0.90f + 0.16f * cue.power)
            CueKind.RIM -> play(Sfx.RIM, 0.14f + 0.70f * cue.power, 1.04f - 0.10f * cue.power)
            CueKind.BOARD -> play(Sfx.BOARD, 0.14f + 0.70f * cue.power)
            CueKind.FENCE -> play(Sfx.FENCE, 0.20f + 0.45f * cue.power, wait = 0.2f)
            CueKind.SWISH -> play(Sfx.SWISH, 0.75f * cue.power, wait = 0.3f)
            CueKind.WHISTLE -> play(Sfx.WHISTLE, 0.55f * cue.power, wait = 0.8f)
            CueKind.CUT -> play(Sfx.SQUEAK, 0.10f + 0.20f * cue.power, 0.85f + 0.35f * random.nextFloat(), 0.22f)
            CueKind.SHUFFLE -> play(Sfx.CHIRP, 0.10f + 0.12f * cue.power, 0.90f + 0.30f * random.nextFloat(), 0.30f)
            CueKind.CLEARED -> play(Sfx.CHIME, 0.22f, wait = 0.5f)
            CueKind.BURST -> play(Sfx.SQUEAK, 0.32f, 1.15f, 0.22f)
            CueKind.BLOCK -> {
                // Seco: palma y balón.
                play(Sfx.BOARD, 0.9f, 1.25f)
                play(Sfx.CLAP, 0.9f, 0.82f)
                play(Sfx.CHEER, 0.45f, wait = 1.5f)
            }
            CueKind.SLAP -> play(Sfx.CLAP, 0.55f + 0.40f * cue.power, 1.18f, 0.10f)
            CueKind.BODY -> play(Sfx.THUD, 0.28f + 0.40f * cue.power, 1.12f, 0.14f)
            CueKind.THUMP -> play(Sfx.THUD, 0.15f + 0.45f * cue.power, 1.5f, 0.10f)
            CueKind.LAND -> play(Sfx.THUD, 0.14f * cue.power, 1.35f)
            CueKind.DUNK_LAND -> play(Sfx.THUD, 0.6f)
            CueKind.DUNK -> {
                rest[Sfx.RIM.ordinal] = 0f
                play(Sfx.RIM, 1f, 0.86f)
                play(Sfx.CHEER, 0.85f, wait = 1.5f)
            }
            CueKind.TRIPLE -> play(Sfx.CHEER, 0.70f, 1.06f, 1.5f)
            CueKind.BASKET -> play(Sfx.CHEER, 0.40f, 1f, 1.5f)
            CueKind.PERFECT -> Unit
        }
    }

    override fun dispose() = sounds.values.forEach { it.dispose() }
}
