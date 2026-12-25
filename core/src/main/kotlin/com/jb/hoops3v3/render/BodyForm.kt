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
        y, -0.17f, 0.172f, -0.09f, 0.182f, 0.0f, 0.158f, 0.10f, 0.121f, 0.20f, 0.129f, 0.31f, 0.148f, 0.39f, 0.157f, 0.430f, 0.162f,
        0.466f, 0.148f, 0.492f, 0.086f, 0.515f, 0.055f, 0.54f, 0.048f, 0.62f, 0.047f
    ) else curve(
        y, -0.17f, 0.168f, -0.09f, 0.172f, 0.0f, 0.158f, 0.10f, 0.152f, 0.20f, 0.168f, 0.31f, 0.193f, 0.39f, 0.203f, 0.430f, 0.204f,
        0.466f, 0.186f, 0.492f, 0.118f, 0.515f, 0.074f, 0.54f, 0.063f, 0.62f, 0.060f
    )

    fun front(y: Float) = if (female) curve(
        y, -0.17f, 0.104f, -0.09f, 0.112f, 0.0f, 0.102f, 0.10f, 0.088f, 0.20f, 0.096f, 0.30f, 0.134f, 0.37f, 0.114f, 0.435f, 0.082f, 0.475f, 0.062f,
        0.512f, 0.050f, 0.54f, 0.046f, 0.62f, 0.045f
    ) else curve(
        y, -0.17f, 0.106f, -0.09f, 0.114f, 0.0f, 0.108f, 0.10f, 0.106f, 0.20f, 0.114f, 0.33f, 0.138f, 0.40f, 0.122f, 0.44f, 0.100f, 0.475f, 0.078f,
        0.512f, 0.062f, 0.54f, 0.057f, 0.62f, 0.056f
    )

    fun back(y: Float) = if (female) curve(
        y, -0.17f, 0.134f, -0.09f, 0.140f, 0.0f, 0.108f, 0.10f, 0.082f, 0.20f, 0.092f, 0.33f, 0.106f, 0.42f, 0.098f, 0.475f, 0.076f, 0.512f, 0.056f,
        0.54f, 0.050f, 0.62f, 0.049f
    ) else curve(
        y, -0.17f, 0.130f, -0.09f, 0.134f, 0.0f, 0.110f, 0.10f, 0.102f, 0.20f, 0.112f, 0.33f, 0.130f, 0.42f, 0.122f, 0.475f, 0.094f, 0.512f, 0.070f,
        0.54f, 0.063f, 0.62f, 0.061f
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

    /** Superficie de la cabeza: óvalo con mandíbula. [turn] en vueltas desde el frente. */
    fun skull(turn: Float, y: Float, to: Vector3): Vector3 {
        val angle = turn * MathUtils.PI2
        val slim = if (female) 0.955f - 0.07f * (1f - smooth(0.005f, 0.085f, y)) else 1f
        val w = slim * curve(
            y, -0.022f, 0.030f, -0.010f, 0.041f, 0.008f, 0.050f, 0.030f, 0.060f, 0.058f, 0.0695f, 0.090f, 0.0755f, 0.125f, 0.0790f, 0.160f, 0.0795f,
            0.190f, 0.0760f, 0.216f, 0.0665f, 0.236f, 0.0500f, 0.249f, 0.0290f, 0.255f, 0f
        )
        val f = curve(
            y, -0.022f, 0.030f, -0.010f, 0.058f, 0.008f, 0.0755f, 0.030f, 0.0835f, 0.058f, 0.0870f, 0.090f, 0.0885f, 0.125f, 0.0875f, 0.160f, 0.0890f,
            0.190f, 0.0840f, 0.216f, 0.0720f, 0.236f, 0.0540f, 0.249f, 0.0310f, 0.255f, 0f
        )
        val b = curve(
            y, -0.022f, 0.044f, 0.008f, 0.055f, 0.058f, 0.0740f, 0.10f, 0.0900f, 0.145f, 0.0980f, 0.185f, 0.0935f, 0.216f, 0.0780f, 0.236f, 0.0570f,
            0.249f, 0.0320f, 0.255f, 0f
        )
        val c = cos(angle)
        to.set(sin(angle) * w, y, c * if (c > 0f) f else b)
        if (c > 0f) {
            val x = faceX(turn)
            val m = abs(x)
            fun bump(cx: Float, cy: Float, sx: Float, sy: Float) = exp(-((m - cx) / sx).let { it * it } - ((y - cy) / sy).let { it * it })
            // Nariz, cuencas, pómulos, labios y barbilla.
            val ridge = exp(-(x / 0.0125f).let { it * it }) * curve(y, 0.062f, 0f, 0.076f, 1f, 0.098f, 0.60f, 0.130f, 0.10f, 0.142f, 0f)
            to.z += (if (female) 0.0125f else 0.0165f) * ridge
            to.z -= 0.0035f * bump(0.034f, 0.119f, 0.022f, 0.020f)
            to.z += (if (female) 0.001f else 0.0035f) * bump(0.032f, 0.146f, 0.024f, 0.010f)
            to.z += 0.0030f * bump(0.050f, 0.088f, 0.020f, 0.016f)
            to.z += 0.0040f * bump(0f, 0.050f, 0.020f, 0.012f)
            to.z += (if (female) 0.002f else 0.005f) * bump(0f, 0.014f, 0.024f, 0.014f)
        }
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
