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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Texturas generadas en memoria. Los [Pixmap] se conservan porque Android puede perder el contexto GL
 * en segundo plano y libGDX las vuelve a subir desde ahí.
 */
class ProceduralTextures : Disposable {
    private val pixmaps = ArrayList<Pixmap>()
    private val textures = ArrayList<Texture>()
    private val ink = Color()

    /** Media cancha en espejo sobre el eje del aro: dobla la definición de las líneas. */
    val court = texture(paint(COURT, COURT, Pixmap.Format.RGB888, ::courtPixel), TextureWrap.MirroredRepeat, 8f)
    val board = texture(paint(512, 256, Pixmap.Format.RGBA8888, ::boardPixel), TextureWrap.ClampToEdge, 4f)
    val ball = texture(paint(512, 256, Pixmap.Format.RGB888, ::ballPixel), TextureWrap.Repeat, 4f)
    val chain = texture(paint(64, 64, Pixmap.Format.RGBA8888, ::chainPixel), TextureWrap.Repeat, 8f)

    private fun courtPixel(u: Float, v: Float) {
        val x = u * Court.FENCE_X
        val z = MathUtils.lerp(Court.FENCE_BACK_Z, Court.FENCE_FRONT_Z, v)
        val patches = fbm(x * 0.9f, z * 0.9f)
        val grain = hash((u * COURT).toInt(), (v * COURT).toInt())
        val inside = x < Court.HALF_WIDTH && z > 0f && z < Court.LENGTH

        ink.set(if (inside) Palette.ASPHALT else Palette.APRON)
        val hoop = Court.distanceToHoop(x, z)
        if (inside && hoop < Court.THREE_POINT_RADIUS) ink.mul(1.09f, 1.08f, 1.06f, 1f)

        val inKey = coverage(max(x - Court.KEY_HALF_WIDTH, max(z - Court.KEY_LENGTH, -z)))
        if (inKey > 0f) {
            // Pintura gastada: el asfalto asoma donde más se pisa.
            val wear = MathUtils.clamp((fbm(x * 3.1f + 7f, z * 3.1f) - 0.62f) * 2.2f, 0f, 0.35f)
            mix(Palette.KEY, inKey * (1f - wear))
        }

        // Caucho: marcas de derrape cortas y curvas, más densas cerca del aro.
        val swirl = fbm(x * 1.3f + 31f, z * 1.3f + 11f) * 9f
        val streak = noise(x * 1.7f + swirl, z * 7f - swirl)
        val traffic = MathUtils.clamp(1.1f - hoop / 7.5f, 0f, 1f)
        val rubber = MathUtils.clamp((streak - 0.74f) * 2.4f, 0f, 1f) * traffic * 0.30f
        val shade = (0.92f + 0.16f * patches) * (0.955f + 0.09f * grain) * (1f - rubber)
        ink.mul(shade, shade, shade, 1f)

        val line = lines(x, z)
        if (line > 0f) {
            val chipped = MathUtils.clamp((fbm(x * 5f, z * 5f + 3f) - 0.66f) * 1.5f, 0f, 0.22f)
            mix(Palette.IVORY, line * (1f - chipped))
        }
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

    private fun boardPixel(u: Float, v: Float) {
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

    /** Proyección equirrectangular con las cuatro costuras clásicas. */
    private fun ballPixel(u: Float, v: Float) {
        val lon = u * MathUtils.PI2
        val lat = v * MathUtils.PI
        val x = sin(lat) * cos(lon)
        val y = cos(lat)
        val z = sin(lat) * sin(lon)
        val seam = min(abs(z), min(abs(x), abs(abs(x) - 0.62f) * 0.9f))
        val grain = hash((u * 512).toInt(), (v * 256).toInt())
        val pebble = 0.90f + 0.16f * grain + 0.05f * noise(x * 9f + 20f, (y + z) * 9f + 20f)
        ink.set(Palette.BALL).mul(pebble, pebble, pebble, 1f)
        mix(Palette.BALL_SEAM, MathUtils.clamp(0.5f + (0.030f - seam) / 0.016f, 0f, 1f))
    }

    /** Malla romboidal de la reja. */
    private fun chainPixel(u: Float, v: Float) {
        fun diagonal(t: Float): Float {
            val f = t - floor(t)
            return min(f, 1f - f)
        }
        val d = min(diagonal(u + v), diagonal(u - v))
        ink.set(Palette.CONCRETE).a = MathUtils.clamp(0.5f + (0.045f - d) / 0.035f, 0f, 1f) * 0.75f
    }

    private fun mix(color: Color, t: Float) {
        ink.r += (color.r - ink.r) * t
        ink.g += (color.g - ink.g) * t
        ink.b += (color.b - ink.b) * t
    }

    private fun paint(width: Int, height: Int, format: Pixmap.Format, pixel: (Float, Float) -> Unit): Pixmap {
        val pixmap = Pixmap(width, height, format)
        val alpha = format == Pixmap.Format.RGBA8888
        val row = ByteArray(width * if (alpha) 4 else 3)
        val buffer = pixmap.pixels
        for (j in 0 until height) {
            var k = 0
            for (i in 0 until width) {
                pixel((i + 0.5f) / width, (j + 0.5f) / height)
                row[k++] = channel(ink.r)
                row[k++] = channel(ink.g)
                row[k++] = channel(ink.b)
                if (alpha) row[k++] = channel(ink.a)
            }
            buffer.put(row)
        }
        buffer.rewind()
        pixmaps.add(pixmap)
        return pixmap
    }

    private fun channel(value: Float) = (MathUtils.clamp(value, 0f, 1f) * 255f + 0.5f).toInt().toByte()

    private fun texture(pixmap: Pixmap, wrap: TextureWrap, anisotropy: Float): Texture {
        val texture = Texture(PixmapTextureData(pixmap, pixmap.format, true, false, true))
        texture.setFilter(TextureFilter.MipMapLinearLinear, TextureFilter.Linear)
        texture.setWrap(wrap, wrap)
        texture.setAnisotropicFilter(anisotropy)
        textures.add(texture)
        return texture
    }

    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    private fun noise(x: Float, y: Float): Float {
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

    private fun fbm(x: Float, y: Float) =
        noise(x, y) * 0.57f + noise(x * 2.03f + 5f, y * 2.03f) * 0.29f + noise(x * 4.1f, y * 4.1f + 9f) * 0.14f

    override fun dispose() {
        textures.forEach { it.dispose() }
        pixmaps.forEach { it.dispose() }
    }

    private companion object {
        const val COURT = 1024
        const val LINE = 0.05f
    }
}
