package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.math.MathUtils
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** Copia en memoria de la máscara de equipación que trae el `.glb`, para leerla desde los hilos pintores. */
class KitMask(source: Pixmap) {
    val size = source.width
    private val texels = IntArray(size * size) { source.getPixel(it % size, it / size) }

    fun at(u: Float, v: Float): Int =
        texels[MathUtils.clamp((v * size).toInt(), 0, size - 1) * size + MathUtils.clamp((u * size).toInt(), 0, size - 1)]
}

/**
 * Tiñe la equipación de un jugador. La máscara guarda la luz de la tela en rojo, los ribetes en verde y la franja lateral en
 * azul; el ojo va en color y las piezas lisas (zapatilla, suela, calcetín, banda, cordones) en celdas.
 */
class KitPainter(private val look: StreetLook, private val number: Int, private val mask: KitMask) : PixelPainter() {
    private val sock = if (StreetLook.luma(look.side) > 0.8f) look.main else Palette.IVORY
    private val sole = if (StreetLook.luma(look.shoe) > 0.8f) look.side else Palette.IVORY
    private val band = if (StreetLook.luma(look.main) > 0.8f) look.side else look.main

    override fun pixel(u: Float, v: Float) {
        val texel = mask.at(u, v)
        val light = (texel ushr 24 and 255) / 255f
        val trim = (texel ushr 16 and 255) / 255f
        val side = (texel ushr 8 and 255) / 255f
        when {
            v >= CELLS -> {
                ink.set(
                    when ((u * 16f).toInt()) {
                        0 -> look.shoe
                        1 -> sole
                        2 -> sock
                        3 -> look.trim
                        4 -> band
                        else -> if (StreetLook.luma(look.shoe) > 0.8f) look.side else Palette.IVORY
                    }
                )
            }
            u >= 0.75f && v >= 0.5f && v < 0.75f -> ink.set(light, trim, side, 1f)
            else -> {
                ink.set(look.main)
                mix(look.side, side)
                if (v < 0.5f) {
                    val back = u >= 0.5f
                    // Metros sobre el pecho o la espalda.
                    val x = ((if (back) u - 0.5f else u) * 2f - 0.5f) * 0.62f
                    val y = (if (back) BACK_NUMBER else FRONT_NUMBER) - v * 1.48f
                    digits(x, y, if (back) 0.105f else 0.072f)
                }
                mix(look.trim, trim)
                ink.r *= light
                ink.g *= light
                ink.b *= light
            }
        }
        ink.a = 1f
    }

    private fun cover(d: Float) = MathUtils.clamp(0.5f - d / 0.0024f, 0f, 1f)

    /** Dorsal: cifras de trazo grueso con filete exterior. */
    private fun digits(x: Float, y: Float, h: Float) {
        if (abs(y) > h * 1.5f || abs(x) > h * 2f) return
        val pair = number >= 10
        var d = 1f
        for (i in 0..1) {
            if (i == 0 && !pair) continue
            val cx = if (pair) (i - 0.5f) * h * 1.62f else 0f
            d = min(d, digit(if (i == 0) number / 10 else number % 10, (x - cx) / h, y / h))
        }
        d *= h
        mix(look.trim, cover(d - h * 0.30f))
        mix(look.number, cover(d - h * 0.21f))
    }

    /** Distancia a la cifra [n] trazada en la caja -0.55..0.55 por -1..1. */
    private fun digit(n: Int, x: Float, y: Float): Float {
        val s = STROKES[n]
        var d = 9f
        for (i in 0 until s.size / 2 - 1) {
            if (s[2 * i + 2] > 8f || s[2 * i] > 8f) continue
            d = min(d, segment(x, y, s[2 * i] * 0.55f, s[2 * i + 1], s[2 * i + 2] * 0.55f, s[2 * i + 3]))
        }
        return d
    }

    private fun segment(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0
        val dy = y1 - y0
        val t = MathUtils.clamp(((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy), 0f, 1f)
        val ex = x - x0 - dx * t
        val ey = y - y0 - dy * t
        return sqrt(ex * ex + ey * ey)
    }

    companion object {
        fun paint(look: StreetLook, number: Int, mask: KitMask): Pixmap =
            PixelPainter.paint(mask.size, mask.size, Pixmap.Format.RGB888) { KitPainter(look, number, mask) }

        private const val CELLS = 0.875f
        private const val FRONT_NUMBER = 0.335f
        private const val BACK_NUMBER = 0.300f

        /** Trazos de cada cifra; el par 9, 9 levanta el pincel. */
        private val STROKES = arrayOf(
            floatArrayOf(-1f, .55f, -.55f, 1f, .55f, 1f, 1f, .55f, 1f, -.55f, .55f, -1f, -.55f, -1f, -1f, -.55f, -1f, .55f),
            floatArrayOf(-.6f, .55f, .15f, 1f, .15f, -1f, 9f, 9f, -.6f, -1f, .9f, -1f),
            floatArrayOf(-1f, .55f, -.55f, 1f, .55f, 1f, 1f, .60f, 1f, .15f, -1f, -1f, 1f, -1f),
            floatArrayOf(-1f, .65f, -.55f, 1f, .55f, 1f, 1f, .60f, 1f, .35f, .5f, .02f, -.3f, .02f, 9f, 9f, .5f, .02f, 1f, -.35f, 1f, -.60f, .55f, -1f, -.55f, -1f, -1f, -.65f),
            floatArrayOf(.55f, -1f, .55f, 1f, -1f, -.35f, 1f, -.35f),
            floatArrayOf(.95f, 1f, -.9f, 1f, -.95f, .15f, .5f, .15f, 1f, -.2f, 1f, -.6f, .55f, -1f, -.55f, -1f, -1f, -.65f),
            floatArrayOf(.9f, 1f, -.35f, 1f, -1f, .4f, -1f, -.55f, -.55f, -1f, .55f, -1f, 1f, -.6f, 1f, -.25f, .55f, .1f, -.95f, .1f),
            floatArrayOf(-1f, 1f, 1f, 1f, -.25f, -1f),
            floatArrayOf(-.5f, .05f, -.9f, .4f, -.9f, .7f, -.5f, 1f, .5f, 1f, .9f, .7f, .9f, .4f, .5f, .05f, -.5f, .05f, -1f, -.35f, -1f, -.65f, -.55f, -1f, .55f, -1f, 1f, -.65f, 1f, -.35f, .5f, .05f),
            floatArrayOf(-.9f, -1f, .35f, -1f, 1f, -.4f, 1f, .55f, .55f, 1f, -.55f, 1f, -1f, .6f, -1f, .25f, -.55f, -.1f, .95f, -.1f)
        )
    }
}

/** Color de pantalla llevado a la luz lineal en la que trabaja el sombreado PBR. */
fun Color.linear(): Color = Color(channel(r), channel(g), channel(b), a)

private fun channel(v: Float) = Math.pow(v.toDouble(), 2.2).toFloat()
