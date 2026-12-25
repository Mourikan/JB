package com.jb.hoops3v3.animation

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.JsonReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Para qué sirve cada toma. */
enum class MocapSet { MOVE, IDLE, DRIBBLE, HOLD, DEFENSE, SPIN, SHOT, LAYUP }

/** Una toma: sus cuadros ocupan [first] hasta [first] + [frames] en la biblioteca. */
class MocapClip(val id: String, val set: MocapSet, val title: String, val first: Int, val frames: Int)

/**
 * Captura de movimiento real (CMU, ver `mocap/MOCAP_LICENSE.txt`) ya trasladada al esqueleto de juego por
 * `tools/mocap/mocap_retarget.py`. Todas las tomas viven en unos pocos arreglos y se leen a cualquier instante sin crear
 * objetos: giros con slerp y posiciones con cúbica entre cuadros de 30 FPS.
 *
 * Giros locales en el marco canónico de [Skeleton18]; posiciones respecto al suelo bajo el cuerpo, +X a la izquierda y +Z al
 * frente, en longitudes de pierna (muslo + tibia), así valen para cualquier estatura.
 */
class MocapLibrary(read: (String) -> ByteArray) {
    val clips: List<MocapClip>
    val frames: Int
    private val turns: FloatArray
    private val body: FloatArray
    private val marks: ByteArray

    /** Lo que compara [MotionMatchingEngine] de cada cuadro, [FEATURES] valores en metros, m/s y radianes. */
    val features: FloatArray

    private val qa = Quaternion()
    private val qb = Quaternion()

    init {
        val index = JsonReader().parse(String(read("index.json"), Charsets.UTF_8)).get("clips")
        val found = ArrayList<MocapClip>()
        val blobs = ArrayList<ByteBuffer>()
        var total = 0
        var entry = index.child
        while (entry != null) {
            val id = entry.getString("id")
            val data = ByteBuffer.wrap(read("$id.mcp")).order(ByteOrder.LITTLE_ENDIAN)
            require(data.int == MAGIC) { "$id no es una toma compilada" }
            val count = data.short.toInt()
            require(data.short.toInt() == FPS && count == entry.getInt("frames") && data.remaining() == count * SHORTS * 2) { "$id está dañada" }
            found.add(MocapClip(id, MocapSet.valueOf(entry.getString("set")), entry.getString("title"), total, count))
            blobs.add(data)
            total += count
            entry = entry.next
        }
        clips = found
        frames = total
        turns = FloatArray(total * BONES * 4)
        body = FloatArray(total * BODY)
        marks = ByteArray(total)
        for ((clip, data) in clips.zip(blobs)) for (n in 0 until clip.frames) unpack(data, clip.first + n, n > 0)
        features = FloatArray(total * FEATURES)
        for (clip in clips) for (n in 0 until clip.frames) describe(clip, n)
    }

    private fun unpack(data: ByteBuffer, frame: Int, follows: Boolean) {
        for (bone in 0 until BONES) {
            val a = data.short.toInt()
            val b = data.short.toInt()
            val c = data.short.toInt()
            val largest = (a and 1) or ((b and 1) shl 1)
            val x = (a shr 1) * SMALL
            val y = (b shr 1) * SMALL
            val z = (c shr 1) * SMALL
            val w = sqrt(max(0f, 1f - x * x - y * y - z * z))
            val at = (frame * BONES + bone) * 4
            when (largest) {
                0 -> put(at, w, x, y, z)
                1 -> put(at, x, w, y, z)
                2 -> put(at, x, y, w, z)
                else -> put(at, x, y, z, w)
            }
            if (follows) {
                // Cuadros vecinos en el mismo hemisferio: interpolar nunca da la vuelta larga.
                val before = at - BONES * 4
                val dot = turns[at] * turns[before] + turns[at + 1] * turns[before + 1] + turns[at + 2] * turns[before + 2] + turns[at + 3] * turns[before + 3]
                if (dot < 0f) for (i in at until at + 4) turns[i] = -turns[i]
            }
        }
        val at = frame * BODY
        for (i in 0 until BODY) body[at + i] = data.short / SCALE[i]
        marks[frame] = data.short.toByte()
    }

    private fun put(at: Int, x: Float, y: Float, z: Float, w: Float) {
        val l = 1f / sqrt(x * x + y * y + z * z + w * w)
        turns[at] = x * l
        turns[at + 1] = y * l
        turns[at + 2] = z * l
        turns[at + 3] = w * l
    }

    /** Pies, velocidad ahora y dentro de 0,2 y 0,4 s vista desde el frente de ahora, y giro del frente en esos plazos. */
    private fun describe(clip: MocapClip, n: Int) {
        val frame = clip.first + n
        val at = frame * BODY
        val out = frame * FEATURES
        for (i in 0 until 6) features[out + i] = body[at + FOOT + i] * LEG
        val next = (clip.first + min(n + 1, clip.frames - 1)) * BODY
        val last = (clip.first + max(n - 1, 0)) * BODY
        val span = max(next - last, BODY) / BODY / FPS.toFloat()
        for (i in 0 until 6) features[out + 6 + i] = (body[next + FOOT + i] - body[last + FOOT + i]) * LEG / span
        features[out + 12] = body[at + HIPS + 1] * LEG
        features[out + 13] = body[at + VELOCITY] * LEG
        features[out + 14] = body[at + VELOCITY + 1] * LEG
        var yaw = 0f
        for (k in 1..12) {
            // Más allá del final se supone que todo sigue igual.
            val i = (clip.first + min(n + k, clip.frames - 1)) * BODY
            yaw += body[i + YAW] / FPS
            if (k != 6 && k != 12) continue
            val o = out + if (k == 6) 15 else 18
            val c = MathUtils.cos(yaw)
            val s = MathUtils.sin(yaw)
            val vx = body[i + VELOCITY] * LEG
            val vz = body[i + VELOCITY + 1] * LEG
            features[o] = vx * c + vz * s
            features[o + 1] = vz * c - vx * s
            features[o + 2] = yaw
        }
    }

    // ---------------------------------------------------------------- lectura

    fun clipOf(frame: Int): MocapClip {
        var low = 0
        var high = clips.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (clips[mid].first <= frame) low = mid else high = mid - 1
        }
        return clips[low]
    }

    fun clip(id: String): MocapClip = clips.first { it.id == id }

    fun marks(frame: Int): Int = marks[frame].toInt()

    /** Giro local de [bone] en [clip] al cuadro fraccionario [time]; [mirrored] cambia izquierda por derecha. */
    fun turn(clip: MocapClip, time: Float, mirrored: Boolean, bone: Int, out: Quaternion): Quaternion {
        val t = MathUtils.clamp(time, 0f, clip.frames - 1f)
        val n = min(t.toInt(), clip.frames - 2)
        val source = if (mirrored) TWIN[bone] else bone
        val at = ((clip.first + n) * BONES + source) * 4
        val to = at + BONES * 4
        qa.set(turns[at], turns[at + 1], turns[at + 2], turns[at + 3])
        qb.set(turns[to], turns[to + 1], turns[to + 2], turns[to + 3])
        out.set(qa).slerp(qb, t - n).nor()
        if (mirrored) out.set(out.x, -out.y, -out.z, out.w)
        return out
    }

    /** Centro de las caderas en longitudes de pierna. */
    fun hips(clip: MocapClip, time: Float, mirrored: Boolean, out: Vector3): Vector3 = point(clip, time, HIPS, mirrored, out)

    /** Tobillo de [side], 0 izquierdo. La altura cuenta desde el tobillo apoyado. */
    fun foot(clip: MocapClip, time: Float, mirrored: Boolean, side: Int, out: Vector3): Vector3 =
        point(clip, time, FOOT + 3 * (if (mirrored) 1 - side else side), mirrored, out)

    private fun point(clip: MocapClip, time: Float, channel: Int, mirrored: Boolean, out: Vector3): Vector3 {
        out.set(cubic(clip, time, channel), cubic(clip, time, channel + 1), cubic(clip, time, channel + 2))
        if (mirrored) out.x = -out.x
        return out
    }

    /** Velocidad del cuerpo en m/s, x a la izquierda y z al frente, en ([out].x, [out].y). */
    fun velocity(clip: MocapClip, time: Float, mirrored: Boolean, out: com.badlogic.gdx.math.Vector2): com.badlogic.gdx.math.Vector2 =
        out.set(cubic(clip, time, VELOCITY) * (if (mirrored) -LEG else LEG), cubic(clip, time, VELOCITY + 1) * LEG)

    /** Catmull-Rom entre cuadros. */
    private fun cubic(clip: MocapClip, time: Float, channel: Int): Float {
        val t = MathUtils.clamp(time, 0f, clip.frames - 1f)
        val n = min(t.toInt(), clip.frames - 2)
        val u = t - n
        fun at(k: Int) = body[(clip.first + MathUtils.clamp(k, 0, clip.frames - 1)) * BODY + channel]
        val a = at(n - 1)
        val b = at(n)
        val c = at(n + 1)
        val d = at(n + 2)
        return b + 0.5f * u * (c - a + u * (2f * a - 5f * b + 4f * c - d + u * (3f * (b - c) + d - a)))
    }

    /** El pie [side] pisa en el cuadro más cercano a [time]. */
    fun planted(clip: MocapClip, time: Float, mirrored: Boolean, side: Int): Boolean =
        marks(clip.first + MathUtils.clamp(MathUtils.round(time), 0, clip.frames - 1)) and (1 shl (if (mirrored) 1 - side else side)) != 0

    companion object {
        const val FPS = 30
        const val FOLDER = "mocap/compiled"

        /** Metros de la pierna del juego. */
        const val LEG = BodyShape.THIGH + BodyShape.SHIN
        const val FEATURES = 21
        val BONES = Bone.entries.size

        private const val MAGIC = 0x3250434D
        private const val BODY = 12
        private const val HIPS = 0
        private const val VELOCITY = 3
        private const val YAW = 5
        private const val FOOT = 6
        private val SHORTS = BONES * 3 + BODY + 1
        private const val SMALL = 0.70710678f / 16383f
        private val SCALE = FloatArray(BODY) { if (it == 3 || it == 4) 2000f else if (it == YAW) 1000f else 8000f }

        /** Hueso del otro lado. */
        val TWIN = IntArray(Bone.entries.size) { i ->
            val name = Bone.entries[i].name
            when {
                name.startsWith("L_") -> Bone.valueOf("R_" + name.drop(2)).ordinal
                name.startsWith("R_") -> Bone.valueOf("L_" + name.drop(2)).ordinal
                else -> i
            }
        }

        /** La biblioteca del APK. Son solo números: sirve para todos los jugadores y sobrevive al contexto GL. */
        val shared: MocapLibrary by lazy { MocapLibrary { Gdx.files.internal("$FOLDER/$it").readBytes() } }
    }
}
