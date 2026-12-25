package com.jb.hoops3v3.render

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Pose.Companion.curve
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Medidas del tronco y de la cabeza, compartidas por el escultor y el pintor: lo que se pinta cae en su sitio del
 * cuerpo sin deformarse. Alturas sobre la pelvis en el tronco y sobre la base del cráneo en la cabeza.
 */
class BodyForm(private val female: Boolean) {
    /** Semiancho del tronco: V marcada en ellos, reloj de arena en ellas, y trapecio que baja del cuello al hombro. */
    fun width(y: Float) = if (female) curve(
        y, -0.17f, 0.150f, -0.09f, 0.158f, 0.0f, 0.140f, 0.10f, 0.115f, 0.20f, 0.126f, 0.31f, 0.146f, 0.39f, 0.155f, 0.430f, 0.160f,
        0.466f, 0.146f, 0.492f, 0.086f, 0.515f, 0.055f, 0.54f, 0.047f, 0.62f, 0.045f
    ) else curve(
        y, -0.17f, 0.150f, -0.09f, 0.152f, 0.0f, 0.144f, 0.10f, 0.143f, 0.20f, 0.164f, 0.31f, 0.193f, 0.39f, 0.204f, 0.430f, 0.205f,
        0.466f, 0.188f, 0.492f, 0.120f, 0.515f, 0.074f, 0.54f, 0.061f, 0.62f, 0.057f
    )

    fun front(y: Float) = if (female) curve(
        y, -0.17f, 0.094f, -0.09f, 0.100f, 0.0f, 0.092f, 0.10f, 0.083f, 0.20f, 0.092f, 0.30f, 0.124f, 0.37f, 0.110f, 0.435f, 0.082f, 0.475f, 0.062f,
        0.512f, 0.050f, 0.54f, 0.046f, 0.62f, 0.045f
    ) else curve(
        y, -0.17f, 0.098f, -0.09f, 0.102f, 0.0f, 0.098f, 0.10f, 0.098f, 0.20f, 0.110f, 0.33f, 0.134f, 0.40f, 0.120f, 0.44f, 0.100f, 0.475f, 0.078f,
        0.512f, 0.062f, 0.54f, 0.055f, 0.62f, 0.054f
    )

    fun back(y: Float) = if (female) curve(
        y, -0.17f, 0.116f, -0.09f, 0.122f, 0.0f, 0.098f, 0.10f, 0.079f, 0.20f, 0.090f, 0.33f, 0.104f, 0.42f, 0.098f, 0.475f, 0.076f, 0.512f, 0.056f,
        0.54f, 0.050f, 0.62f, 0.049f
    ) else curve(
        y, -0.17f, 0.114f, -0.09f, 0.118f, 0.0f, 0.100f, 0.10f, 0.095f, 0.20f, 0.108f, 0.33f, 0.128f, 0.42f, 0.122f, 0.475f, 0.094f, 0.512f, 0.070f,
        0.54f, 0.061f, 0.62f, 0.059f
    )

    /** Punto del tronco a la altura [y] y en la vuelta [around] 0..1 (0.5 delante), separado [puff] de la piel. */
    fun torso(around: Float, y: Float, puff: Float, to: Vector3): Vector3 {
        val angle = (around - 0.5f) * MathUtils.PI2
        val s = SkinnedMeshBuilder.shape(sin(angle), SQUARE)
        val c = SkinnedMeshBuilder.shape(cos(angle), SQUARE)
        return to.set(s * (width(y) + puff), y, c * ((if (c > 0f) front(y) else back(y)) + puff))
    }

    /**
     * Lo mismo sobre los triángulos de la malla de cerca: en el hombro el contorno cambia tan deprisa que pintar sobre
     * la curva ideal dentaría los tirantes.
     */
    fun mesh(around: Float, y: Float, to: Vector3): Vector3 {
        if (y <= SHOULDER_RINGS.first() || y >= SHOULDER_RINGS.last()) return torso(around, y, 0f, to)
        var i = 0
        while (y > SHOULDER_RINGS[i + 1]) i++
        var low = SHOULDER_RINGS[i]
        var high = SHOULDER_RINGS[i + 1]
        val middle = (low + high) / 2f
        if (y < middle) high = middle else low = middle
        val column = MathUtils.clamp((around * COLUMNS).toInt(), 0, COLUMNS - 1)
        val left = column / COLUMNS.toFloat()
        val right = (column + 1f) / COLUMNS
        val u = around * COLUMNS - column
        val v = (y - low) / (high - low)
        // Cada cuadro se parte por la diagonal que une la esquina baja izquierda con la alta derecha.
        torso(left, low, 0f, to)
        var x = to.x * (1f - max(u, v))
        var z = to.z * (1f - max(u, v))
        if (u >= v) torso(right, low, 0f, to) else torso(left, high, 0f, to)
        x += to.x * abs(u - v)
        z += to.z * abs(u - v)
        torso(right, high, 0f, to)
        val w = min(u, v)
        return to.set(x + to.x * w, y, z + to.z * w)
    }

    /** Superficie de la cabeza: óvalo liso que se estrecha en una mandíbula limpia. [turn] en vueltas desde el frente. */
    fun skull(turn: Float, y: Float, to: Vector3): Vector3 {
        val angle = turn * MathUtils.PI2
        val slim = if (female) 0.965f - 0.075f * (1f - smooth(0.005f, 0.085f, y)) else 1f
        val w = slim * curve(
            y, -0.022f, 0.034f, -0.004f, 0.0540f, 0.016f, 0.0670f, 0.040f, 0.0770f, 0.066f, 0.0830f, 0.095f, 0.0865f, 0.130f, 0.0880f, 0.162f, 0.0860f,
            0.190f, 0.0800f, 0.216f, 0.0680f, 0.236f, 0.0505f, 0.249f, 0.0290f, 0.255f, 0f
        )
        val f = curve(
            y, -0.022f, 0.034f, -0.004f, 0.0690f, 0.016f, 0.0810f, 0.040f, 0.0870f, 0.066f, 0.0900f, 0.095f, 0.0915f, 0.130f, 0.0920f, 0.162f, 0.0910f,
            0.190f, 0.0850f, 0.216f, 0.0725f, 0.236f, 0.0540f, 0.249f, 0.0310f, 0.255f, 0f
        )
        val b = curve(
            y, -0.022f, 0.044f, 0.008f, 0.055f, 0.058f, 0.0760f, 0.10f, 0.0920f, 0.145f, 0.0985f, 0.185f, 0.0935f, 0.216f, 0.0780f, 0.236f, 0.0570f,
            0.249f, 0.0320f, 0.255f, 0f
        )
        val c = cos(angle)
        to.set(sin(angle) * w, y, c * if (c > 0f) f else b)
        // Prisma nasal pequeño y liso, del mismo tono que la piel.
        if (c > 0f) to.z += (if (female) 0.0085f else 0.0110f) * exp(-(faceX(turn) / 0.0120f).let { it * it }) * curve(y, 0.060f, 0f, 0.079f, 1f, 0.120f, 0f)
        return to
    }

    /** Altura del nacimiento del pelo según el giro: frente, patilla y nuca. */
    fun hairline(turn: Float): Float {
        val t = abs(turn)
        return max(0.200f - 0.012f * smooth(0f, 0.10f, t) - 0.084f * smooth(0.095f, 0.205f, t) - 0.062f * smooth(0.27f, 0.40f, t), 0.03f)
    }

    companion object {
        const val SQUARE = 2.3f

        /** Columnas del tronco de cerca. */
        const val COLUMNS = 18

        /** Alturas de los anillos de pecho a cuello; de cerca hay otro en cada punto medio. */
        val SHOULDER_RINGS = floatArrayOf(0.390f, 0.435f, 0.466f, 0.492f, 0.515f, 0.585f)

        /** Coordenada horizontal del rostro en metros. */
        fun faceX(turn: Float) = turn * MathUtils.PI2 * 0.086f
    }
}
