package com.jb.hoops3v3.animation

import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.g3d.utils.AnimationController
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.max

/** Papeles que cubren los clips horneados del `.glb`, con los nombres habituales de cada pack por orden de preferencia. */
enum class BakedClip(vararg val names: String) {
    IDLE("Idle_Loop", "Idle"),
    WALK("Walk_Loop", "Walk", "Walking"),
    JOG("Jog_Fwd_Loop", "Jog", "Run", "Running"),
    SPRINT("Sprint_Loop", "Sprint", "Run", "Running"),
    JUMP("Jump_Loop", "Jump_Idle", "Jump"),
    LAND("Jump_Land", "Jump"),
    CHEER("Dance_Loop", "Dance", "Cheer", "Wave"),
    ROAR("Chest_Open", "Cheer", "Wave", "ThumbsUp"),
    CONCEDE("Idle_No_Loop", "No", "Defeat", "Idle");

    /** Marcha en bucle, que avanza con los pasos y no con el reloj. */
    val gait: Boolean get() = this == WALK || this == JOG || this == SPRINT
}

/** Un ciclo de marcha medido sobre el propio clip: cuándo pisa, cuánto dura el apoyo y a qué velocidad se queda quieto el pie. */
class Gait(val duration: Float, val contact: Float, val duty: Float, val speed: Float, val sink: Float) {
    /** Metros por ciclo completo. */
    val stride: Float get() = speed * duration

    /** Parte del ciclo que dura cada apoyo en juego: una carrera lenta pisa más tiempo que la del clip. */
    fun played(jog: Boolean) = if (duty >= 0.45f) duty else max(duty, if (jog) 0.36f else 0.30f)

    /** Segundo del clip para la [phase] 0..1 del paso, con el pie izquierdo cayendo en 0. */
    fun time(phase: Float, played: Float): Float {
        val u = phase - MathUtils.floor(phase)
        val half = if (u < 0.5f) 0f else 0.5f
        val t = u - half
        val warped = if (played >= 0.45f) t else if (t < played) t * duty / played else duty + (t - played) * (0.5f - duty) / (0.5f - played)
        val p = contact + half + warped
        return (p - MathUtils.floor(p)) * duration
    }

    companion object {
        private const val SAMPLES = 96

        fun measure(model: Model, id: String): Gait {
            val body = ModelInstance(model)
            val bones = BoneMapper.of(body.nodes)
            val soles = Array(2) { bones.toe[it] ?: bones[Bone.FEET[it]] }
            body.calculateTransforms()
            val rest = height(soles[0])
            val controller = AnimationController(body)
            controller.setAnimation(id, -1)
            val duration = controller.current.duration
            val y = Array(2) { FloatArray(SAMPLES) }
            val z = Array(2) { FloatArray(SAMPLES) }
            val at = Vector3()
            for (i in 0 until SAMPLES) {
                controller.current.time = duration * i / SAMPLES
                controller.update(0f)
                for (side in 0..1) {
                    soles[side].globalTransform.getTranslation(at)
                    y[side][i] = at.y
                    z[side][i] = at.z
                }
            }
            val step = duration / SAMPLES
            val low = minOf(y[0].min(), y[1].min())
            val back = ArrayList<Float>()
            for (side in 0..1) for (i in 0 until SAMPLES) if (y[side][i] < low + 0.02f) back.add((z[side][i] - z[side][(i + 1) % SAMPLES]) / step)
            back.sort()
            val speed = back[back.size / 2]
            // Apoyo: baja y arrastra hacia atrás a la velocidad de la marcha.
            fun planted(i: Int): Boolean {
                val k = i.mod(SAMPLES)
                return y[0][k] < low + 0.055f && (z[0][k] - z[0][(k + 1) % SAMPLES]) / step > 0.70f * speed
            }
            var best = 0
            var length = 0
            for (i in 0 until SAMPLES) if (planted(i) && !planted(i - 1)) {
                var n = 0
                while (n < SAMPLES && planted(i + n)) n++
                if (n > length) {
                    length = n
                    best = i
                }
            }
            return Gait(duration, best / SAMPLES.toFloat(), MathUtils.clamp(length / SAMPLES.toFloat(), 0.12f, 0.62f), max(speed, 0.1f), low - rest)
        }

        private fun height(node: Node) = node.globalTransform.`val`[13]
    }
}

/** Lo que comparten todos los jugadores de un mismo `.glb`: nombre real de cada clip y medidas de sus marchas. */
class BakedMoves(model: Model) {
    private val ids = Array(BakedClip.entries.size) { i ->
        val clip = BakedClip.entries[i]
        val all = model.animations
        clip.names.firstNotNullOfOrNull { name -> all.firstOrNull { it.id.equals(name, true) || it.id.substringAfterLast('|').equals(name, true) } }?.id
            ?: all.first().id
    }
    private val gaits = Array(BakedClip.entries.size) { i -> if (BakedClip.entries[i].gait) Gait.measure(model, ids[i]) else null }

    fun id(clip: BakedClip): String = ids[clip.ordinal]
    fun gait(clip: BakedClip): Gait? = gaits[clip.ordinal]
}
