package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.Texture.TextureFilter
import com.badlogic.gdx.graphics.Texture.TextureWrap
import com.badlogic.gdx.graphics.glutils.PixmapTextureData
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.concurrent.thread

/** Tinta y ruido de un hilo de pintado. */
abstract class PixelPainter {
    protected val ink = Color()

    /** Escribe en [ink] el color del punto (u, v), ambos 0..1. */
    abstract fun pixel(u: Float, v: Float)

    fun row(target: ByteArray, width: Int, v: Float, alpha: Boolean) {
        var k = 0
        for (i in 0 until width) {
            pixel((i + 0.5f) / width, v)
            target[k++] = channel(ink.r)
            target[k++] = channel(ink.g)
            target[k++] = channel(ink.b)
            if (alpha) target[k++] = channel(ink.a)
        }
    }

    private fun channel(value: Float) = (MathUtils.clamp(value, 0f, 1f) * 255f + 0.5f).toInt().toByte()

    protected fun mix(color: Color, t: Float) {
        ink.r += (color.r - ink.r) * t
        ink.g += (color.g - ink.g) * t
        ink.b += (color.b - ink.b) * t
    }

    protected fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    protected fun noise(x: Float, y: Float): Float {
        val ix = MathUtils.floor(x)
        val iy = MathUtils.floor(y)
        val fx = x - ix
        val fy = y - iy
        val sx = fx * fx * (3f - 2f * fx)
        val sy = fy * fy * (3f - 2f * fy)
        return MathUtils.lerp(
            MathUtils.lerp(hash(ix, iy), hash(ix + 1, iy), sx),
            MathUtils.lerp(hash(ix, iy + 1), hash(ix + 1, iy + 1), sx), sy
        )
    }

    protected fun fbm(x: Float, y: Float) =
        noise(x, y) * 0.57f + noise(x * 2.03f + 5f, y * 2.03f) * 0.29f + noise(x * 4.1f, y * 4.1f + 9f) * 0.14f

    companion object {
        /** Reparte las filas entre hilos; cada uno usa su propio pintor. */
        fun paint(width: Int, height: Int, format: Pixmap.Format, painter: () -> PixelPainter): Pixmap {
            val pixmap = Pixmap(width, height, format)
            val alpha = format == Pixmap.Format.RGBA8888
            val stride = width * if (alpha) 4 else 3
            val rows = Array(height) { ByteArray(stride) }
            (0 until THREADS).map { t ->
                thread {
                    val brush = painter()
                    for (j in t until height step THREADS) brush.row(rows[j], width, (j + 0.5f) / height, alpha)
                }
            }.forEach { it.join() }
            val buffer = pixmap.pixels
            for (row in rows) buffer.put(row)
            buffer.rewind()
            return pixmap
        }

        private const val THREADS = 4
    }
}

/**
 * Textura gestionada cuyo [Pixmap] se conserva: Android puede perder el contexto GL en segundo plano y libGDX la
 * vuelve a subir desde ahí.
 */
class PaintedTexture(private val pixmap: Pixmap, wrap: TextureWrap, anisotropy: Float) : Disposable {
    val texture = Texture(PixmapTextureData(pixmap, pixmap.format, true, false, true)).apply {
        setFilter(TextureFilter.MipMapLinearLinear, TextureFilter.Linear)
        setWrap(wrap, wrap)
        setAnisotropicFilter(anisotropy)
    }

    override fun dispose() {
        texture.dispose()
        pixmap.dispose()
    }
}

/** Texturas comunes a todas las canchas. */
class ProceduralTextures : Disposable {
    private val all = ArrayList<PaintedTexture>()
    val board = add(512, 256, Pixmap.Format.RGBA8888, TextureWrap.ClampToEdge, 4f) { BoardPainter() }
    val ball = add(512, 256, Pixmap.Format.RGB888, TextureWrap.Repeat, 4f) { BallPainter() }
    val chain = add(64, 64, Pixmap.Format.RGBA8888, TextureWrap.Repeat, 8f) { ChainPainter() }

    private fun add(
        width: Int, height: Int, format: Pixmap.Format, wrap: TextureWrap, anisotropy: Float, painter: () -> PixelPainter
    ): Texture {
        val painted = PaintedTexture(PixelPainter.paint(width, height, format, painter), wrap, anisotropy)
        all.add(painted)
        return painted.texture
    }

    override fun dispose() = all.forEach { it.dispose() }
}

private class BoardPainter : PixelPainter() {
    override fun pixel(u: Float, v: Float) {
        val x = (u - 0.5f) * 2f * Court.BOARD_HALF_WIDTH
        val y = MathUtils.lerp(Court.BOARD_MAX_Y, Court.BOARD_MIN_Y, v)
        ink.set(Palette.GLASS).a = 0.24f
        // Reflejo diagonal: dos bandas anchas y tenues.
        val band = x * 0.8f + (y - 3.4f)
        val glare = max(0f, 1f - abs(band + 0.25f) / 0.16f) * 0.7f + max(0f, 1f - abs(band - 0.12f) / 0.05f) * 0.5f
        ink.lerp(Color.WHITE, glare * 0.6f).a = 0.24f + glare * 0.16f

        fun frame(halfWidth: Float, y0: Float, y1: Float, thick: Float, color: Color) {
            val outer = max(abs(x) - halfWidth, max(y0 - y, y - y1))
            val c = MathUtils.clamp(0.5f - max(outer, -thick - outer) / 0.005f, 0f, 1f)
            if (c <= 0f) return
            val alpha = MathUtils.lerp(ink.a, 0.96f, c)
            mix(color, c)
            ink.a = alpha
        }
        frame(Court.BOARD_HALF_WIDTH + 0.01f, Court.BOARD_MIN_Y - 0.01f, Court.BOARD_MAX_Y + 0.01f, 0.06f, Palette.IVORY)
        frame(0.315f, 3.05f, 3.52f, 0.018f, Palette.IVORY)
        frame(0.295f, 3.07f, 3.50f, 0.045f, Palette.RIM)
    }
}

private class BallPainter : PixelPainter() {
    /** Proyección equirrectangular con las cuatro costuras clásicas. */
    override fun pixel(u: Float, v: Float) {
        val lon = u * MathUtils.PI2
        val lat = v * MathUtils.PI
        val x = sin(lat) * cos(lon)
        val y = cos(lat)
        val z = sin(lat) * sin(lon)
        val seam = min(abs(z), min(abs(x), abs(abs(x) - 0.62f) * 0.9f))
        val grain = hash((u * 512).toInt(), (v * 256).toInt())
        val pebble = 0.94f + 0.08f * grain + 0.04f * noise(x * 9f + 20f, (y + z) * 9f + 20f)
        ink.set(Palette.BALL).mul(pebble, pebble, pebble, 1f)
        mix(Palette.BALL_SEAM, MathUtils.clamp(0.5f + (0.030f - seam) / 0.016f, 0f, 1f))
    }
}

private class ChainPainter : PixelPainter() {
    /** Malla romboidal de la reja. */
    override fun pixel(u: Float, v: Float) {
        fun diagonal(t: Float): Float {
            val f = t - floor(t)
            return min(f, 1f - f)
        }
        val d = min(diagonal(u + v), diagonal(u - v))
        ink.set(Palette.CONCRETE).a = MathUtils.clamp(0.5f + (0.045f - d) / 0.035f, 0f, 1f) * 0.75f
    }
}

/** Imágenes propias de una cancha. Se pintan fuera del hilo GL. */
class CourtPaint(theme: CourtTheme) {
    /** Media cancha en espejo sobre el eje del aro: dobla la definición de las líneas. */
    val floor: Pixmap = PixelPainter.paint(FLOOR, FLOOR, Pixmap.Format.RGB888) { FloorPainter(theme) }
    val mural: Pixmap = PixelPainter.paint(1024, 128, Pixmap.Format.RGB888) { MuralPainter(theme) }

    private companion object {
        const val FLOOR = 1024
    }
}

private class FloorPainter(private val theme: CourtTheme) : PixelPainter() {
    private val light = Color(theme.asphalt).lerp(Color.WHITE, 0.10f)

    override fun pixel(u: Float, v: Float) {
        val x = u * Court.FENCE_X
        val z = MathUtils.lerp(Court.FENCE_BACK_Z, Court.FENCE_FRONT_Z, v)
        val inside = x < Court.HALF_WIDTH && z > 0f && z < Court.LENGTH
        val hoop = Court.distanceToHoop(x, z)
        ink.set(if (inside) theme.asphalt else theme.apron)
        if (inside) {
            mix(light, coverage(hoop - Court.THREE_POINT_RADIUS))
            graffiti(x, z, hoop)
            key(x, z)
        }

        // Pintura gastada y asfalto fino: textura sin ensuciar el color plano.
        val patches = fbm(x * 0.9f, z * 0.9f)
        val grain = hash((u * 1024f).toInt(), (v * 1024f).toInt())
        val swirl = fbm(x * 1.3f + 31f, z * 1.3f + 11f) * 9f
        val streak = noise(x * 1.7f + swirl, z * 7f - swirl)
        val traffic = MathUtils.clamp(1.1f - hoop / 7.5f, 0f, 1f)
        val rubber = MathUtils.clamp((streak - 0.76f) * 2.2f, 0f, 1f) * traffic * 0.20f
        val shade = (0.95f + 0.10f * patches) * (0.975f + 0.05f * grain) * (1f - rubber)
        ink.mul(shade, shade, shade, 1f)

        val line = lines(x, z)
        if (line > 0f) {
            val chipped = MathUtils.clamp((fbm(x * 5f, z * 5f + 3f) - 0.66f) * 1.5f, 0f, 0.18f)
            mix(Palette.IVORY, line * (1f - chipped))
        }
    }

    /** Zona: base plana, cuña central y galones que apuntan al aro. */
    private fun key(x: Float, z: Float) {
        val fz = z - Court.KEY_LENGTH
        val circle = sqrt(x * x + fz * fz)
        if (fz > 0f && circle < Court.FREE_THROW_RADIUS + 0.02f) {
            // Semicírculo de tiros libres: rayos de sol.
            val ray = (atan2(fz, x) / MathUtils.PI * 10f).toInt()
            val cover = coverage(circle - Court.FREE_THROW_RADIUS)
            mix(if (ray % 2 == 0) theme.paintB else theme.paintA, cover)
            mix(theme.paintC, coverage(circle - 0.72f))
        }
        val area = coverage(max(x - Court.KEY_HALF_WIDTH, max(z - Court.KEY_LENGTH, -z)))
        if (area <= 0f) return
        mix(theme.paintA, area)
        val chevron = (z + x * 0.85f) / 1.45f
        val stripe = abs(chevron - floor(chevron) - 0.5f) * 1.45f
        mix(theme.paintB, area * coverage(stripe - 0.20f))
        mix(theme.paintC, area * coverage((x - (Court.KEY_LENGTH - z) * 0.20f) * 0.98f))
        val tip = Court.distanceToHoop(x, z)
        mix(theme.paintB, area * coverage(tip - 0.92f))
    }

    /** Formas geométricas planas repartidas por el perímetro. */
    private fun graffiti(x: Float, z: Float, hoop: Float) {
        // Corona rota siguiendo el arco de triple.
        val angle = atan2(z - Court.HOOP_Z, x) / MathUtils.PI2 * 26f
        val block = MathUtils.floor(angle)
        val band = max(Court.THREE_POINT_RADIUS + 0.10f - hoop, hoop - Court.THREE_POINT_RADIUS - 0.62f)
        if (block % 3 != 0) mix(if (block % 2 == 0) theme.paintA else theme.paintC, coverage(band) * 0.92f)
        // Medio disco de fondo de cancha.
        val top = sqrt(x * x + (z - Court.LENGTH) * (z - Court.LENGTH))
        mix(theme.paintC, coverage(top - 1.75f))
        mix(theme.paintB, coverage(top - 1.15f))
        mix(theme.paintA, coverage(top - 0.55f))
        // Triángulos en las esquinas del fondo.
        val corner = (Court.HALF_WIDTH - x) + (Court.LENGTH - z)
        mix(theme.paintB, coverage(corner - 2.6f))
        mix(theme.paintA, coverage(corner - 1.5f))
        // Cuadrante y rombo junto a la línea de fondo.
        val quarter = sqrt((x - Court.HALF_WIDTH) * (x - Court.HALF_WIDTH) + z * z)
        mix(theme.paintC, coverage(abs(quarter - 1.45f) - 0.22f))
        val diamond = abs(x - 4.35f) + abs(z - 3.6f)
        mix(theme.paintA, coverage(diamond - 0.62f) * 0.9f)
        mix(theme.paintB, coverage(diamond - 0.28f))
    }

    /** Cobertura 0..1 de las líneas reglamentarias en un punto del suelo. */
    private fun lines(x: Float, z: Float): Float {
        val h = LINE / 2
        if (z < -h || z > Court.LENGTH + h || x > Court.HALF_WIDTH + h) return 0f
        var d = min(abs(x - Court.HALF_WIDTH + h), min(abs(z - h), abs(z - Court.LENGTH + h)))
        val k = Court.KEY_HALF_WIDTH
        if (z < Court.KEY_LENGTH) d = min(d, abs(x - k + h))
        if (x < k) d = min(d, abs(z - Court.KEY_LENGTH + h))
        val fz = z - Court.KEY_LENGTH
        if (fz > 0f) d = min(d, abs(sqrt(x * x + fz * fz) - Court.FREE_THROW_RADIUS))
        val hoop = Court.distanceToHoop(x, z)
        d = min(d, abs(hoop - Court.THREE_POINT_RADIUS + h))
        if (z > Court.HOOP_Z) d = min(d, abs(hoop - Court.NO_CHARGE_RADIUS))
        else if (z > Court.BOARD_Z) d = min(d, abs(x - Court.NO_CHARGE_RADIUS))
        return coverage(d - h)
    }

    /** Borde suavizado a partir de la distancia con signo (negativa dentro). */
    private fun coverage(distance: Float) = MathUtils.clamp(0.5f - distance / 0.012f, 0f, 1f)

    private companion object {
        const val LINE = 0.06f
    }
}

/** Muro de fondo: retícula de cuartos de círculo, triángulos y barras con las tintas de la cancha. */
private class MuralPainter(private val theme: CourtTheme) : PixelPainter() {
    private val dark = Color(theme.apron).lerp(Palette.INK, 0.35f)

    override fun pixel(u: Float, v: Float) {
        val x = u * COLUMNS
        val y = v * ROWS
        val i = MathUtils.floor(x)
        val j = MathUtils.floor(y)
        val pick = (hash(i + 7, j + 3) * 997f).toInt()
        var fx = x - i
        var fy = y - j
        if (pick and 1 != 0) fx = 1f - fx
        if (pick and 2 != 0) fy = 1f - fy
        ink.set(tone(pick / 4))
        val over = tone(pick / 4 + 1 + pick / 64 % 2)
        val edge = 0.014f
        fun cover(d: Float) = MathUtils.clamp(0.5f - d / edge, 0f, 1f)
        when (pick / 16 % 4) {
            0 -> {
                val r = sqrt(fx * fx + fy * fy)
                mix(over, cover(r - 0.95f))
                mix(tone(pick / 4 + 3), cover(r - 0.5f))
            }
            1 -> mix(over, cover(fx + fy - 1f))
            2 -> {
                val r = sqrt((fx - 0.5f) * (fx - 0.5f) + (fy - 0.5f) * (fy - 0.5f))
                mix(over, cover(abs(r - 0.32f) - 0.09f))
            }
            else -> mix(over, cover(abs(fx - 0.5f) - 0.18f))
        }
        val shade = 0.94f + 0.10f * fbm(u * 60f, v * 7f)
        ink.mul(shade, shade, shade, 1f)
    }

    private fun tone(i: Int) = when ((i % 5 + 5) % 5) {
        0 -> theme.paintA
        1 -> dark
        2 -> theme.paintB
        3 -> theme.paintC
        else -> dark
    }

    private companion object {
        const val COLUMNS = 16f
        const val ROWS = 2f
    }
}
