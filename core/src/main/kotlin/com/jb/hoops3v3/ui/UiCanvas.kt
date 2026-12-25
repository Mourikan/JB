package com.jb.hoops3v3.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.Texture.TextureFilter
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.PixmapPacker
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Array as GdxArray
import com.badlogic.gdx.utils.Disposable
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class Align { LEFT, CENTER, RIGHT }

/**
 * Lienzo 2D de altura virtual fija ([HEIGHT]). Letras de todos los tamaños y formas comparten una sola textura, así que
 * la interfaz entera sale en una llamada de dibujo. El texto se rasteriza al tamaño exacto en píxeles de la pantalla.
 */
class UiCanvas : Disposable {
    private val sprites = SpriteBatch(1200)
    private val projection = Matrix4()
    private val layout = GlyphLayout()
    private val ink = Color()
    private var fonts = emptyList<BitmapFont>()
    private var atlas: PixmapPacker? = null
    private var white: Texture? = null
    private var whiteU = 0f
    private var whiteV = 0f
    private var fontHeight = 0
    private val quad = kotlin.FloatArray(20)
    private var tint = 0f

    var width = 1280f
        private set

    /** Márgenes seguros por recortes de pantalla, en unidades virtuales. */
    var insetLeft = 0f
        private set
    var insetRight = 0f
        private set

    /** Píxeles por unidad virtual. */
    private var scale = 1f

    fun resize(pixelWidth: Int, pixelHeight: Int) {
        scale = pixelHeight / HEIGHT
        width = pixelWidth / scale
        insetLeft = Gdx.graphics.safeInsetLeft / scale
        insetRight = Gdx.graphics.safeInsetRight / scale
        projection.setToOrtho2D(0f, 0f, width, HEIGHT)
        if (fontHeight != pixelHeight) {
            fontHeight = pixelHeight
            buildFonts()
        }
    }

    private fun buildFonts() {
        disposeFonts()
        val generator = FreeTypeFontGenerator(Gdx.files.classpath("fonts/LilitaOne.ttf"))
        // Empaquetador propio: conserva los píxeles y la textura se recupera si Android pierde el contexto GL.
        val packer = PixmapPacker(PAGE, PAGE, Pixmap.Format.RGBA8888, 2, false)
        val dot = Pixmap(8, 8, Pixmap.Format.RGBA8888)
        dot.setColor(Color.WHITE)
        dot.fill()
        packer.pack(DOT, dot)
        dot.dispose()
        // En pantallas muy densas la letra se amplía un poco en vez de desbordar la textura.
        val density = min(scale, MAX_SCALE)
        val sheets = SIZES.map { size ->
            FreeTypeFontGenerator.FreeTypeBitmapFontData().also { data ->
                generator.generateData(FreeTypeFontGenerator.FreeTypeFontParameter().apply {
                    this.size = MathUtils.round(size * density).coerceAtLeast(8)
                    characters = if (size > 60f) HEADLINES else GLYPHS
                    this.packer = packer
                    hinting = FreeTypeFontGenerator.Hinting.Slight
                }, data)
            }
        }
        generator.dispose()
        // Una sola subida a la GPU con las letras de todos los tamaños.
        val regions = GdxArray<TextureRegion>()
        packer.updateTextureRegions(regions, TextureFilter.Linear, TextureFilter.Linear, false)
        fonts = sheets.map { BitmapFont(it, regions, false) }
        val place = checkNotNull(packer.getRect(DOT))
        white = packer.pages.first().texture
        whiteU = (place.x + 4f) / PAGE
        whiteV = (place.y + 4f) / PAGE
        atlas = packer
    }

    fun begin() {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        sprites.projectionMatrix = projection
        sprites.enableBlending()
        sprites.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        sprites.begin()
    }

    fun end() = sprites.end()

    private fun shape(color: Color, alpha: Float) {
        tint = pack(color, alpha)
    }

    private fun pack(color: Color, alpha: Float): Float {
        ink.set(color).a = alpha.coerceIn(0f, 1f)
        return ink.toFloatBits()
    }

    private fun corner(k: Int, x: Float, y: Float, color: Float) {
        quad[k * 5] = x
        quad[k * 5 + 1] = y
        quad[k * 5 + 2] = color
        quad[k * 5 + 3] = whiteU
        quad[k * 5 + 4] = whiteV
    }

    private fun quad(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        corner(0, x0, y0, tint)
        corner(1, x1, y1, tint)
        corner(2, x2, y2, tint)
        corner(3, x3, y3, tint)
        white?.let { sprites.draw(it, quad, 0, quad.size) }
    }

    private fun box(x: Float, y: Float, w: Float, h: Float) = quad(x, y, x, y + h, x + w, y + h, x + w, y)

    /** Sector circular; cada cuadrilátero cubre dos pasos del abanico. */
    private fun arc(x: Float, y: Float, r: Float, from: Float, sweep: Float, steps: Int) {
        val n = (steps + 1) / 2
        for (i in 0 until n) {
            val a = MathUtils.PI2 * (from + sweep * i / n)
            val b = MathUtils.PI2 * (from + sweep * (i + 0.5f) / n)
            val c = MathUtils.PI2 * (from + sweep * (i + 1) / n)
            quad(x, y, x + cos(a) * r, y + sin(a) * r, x + cos(b) * r, y + sin(b) * r, x + cos(c) * r, y + sin(c) * r)
        }
    }

    fun circle(x: Float, y: Float, r: Float, color: Color, alpha: Float = 1f) {
        shape(color, alpha)
        arc(x, y, r, 0f, 1f, segments(r))
    }

    fun ring(x: Float, y: Float, r: Float, thickness: Float, color: Color, alpha: Float = 1f, from: Float = 0f, sweep: Float = 1f) {
        shape(color, alpha)
        val n = MathUtils.ceil(segments(r) * sweep).coerceAtLeast(2)
        for (i in 0 until n) strip(x, y, r, thickness, MathUtils.PI2 * (from + sweep * i / n), MathUtils.PI2 * (from + sweep * (i + 1) / n))
    }

    /** Arco de anillo con [steps] tramos iguales, para piezas que deben encajar unas sobre otras. */
    fun band(x: Float, y: Float, r: Float, thickness: Float, color: Color, alpha: Float, from: Float, to: Float, steps: Int) {
        shape(color, alpha)
        for (i in 0 until steps) strip(x, y, r, thickness, MathUtils.lerp(from, to, i / steps.toFloat()), MathUtils.lerp(from, to, (i + 1f) / steps))
    }

    private fun strip(x: Float, y: Float, r: Float, t: Float, a: Float, b: Float) {
        val q = r - t
        quad(x + cos(a) * r, y + sin(a) * r, x + cos(b) * r, y + sin(b) * r, x + cos(b) * q, y + sin(b) * q, x + cos(a) * q, y + sin(a) * q)
    }

    /** Trazo recto que puede afinarse de [w0] a [w1]. */
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, w0: Float, w1: Float, color: Color, alpha: Float) {
        val dx = x1 - x0
        val dy = y1 - y0
        val length = kotlin.math.sqrt(dx * dx + dy * dy)
        if (length < 1e-3f) return
        val nx = -dy / length * 0.5f
        val ny = dx / length * 0.5f
        shape(color, alpha)
        quad(x0 + nx * w0, y0 + ny * w0, x1 + nx * w1, y1 + ny * w1, x1 - nx * w1, y1 - ny * w1, x0 - nx * w0, y0 - ny * w0)
    }

    fun rect(x: Float, y: Float, w: Float, h: Float, color: Color, alpha: Float = 1f) {
        shape(color, alpha)
        box(x, y, w, h)
    }

    /** Degradado horizontal entre dos opacidades del mismo color. */
    fun fade(x: Float, y: Float, w: Float, h: Float, color: Color, alphaLeft: Float, alphaRight: Float) {
        val l = pack(color, alphaLeft)
        val r = pack(color, alphaRight)
        corner(0, x, y, l)
        corner(1, x, y + h, l)
        corner(2, x + w, y + h, r)
        corner(3, x + w, y, r)
        white?.let { sprites.draw(it, quad, 0, quad.size) }
    }

    /** Rectángulo de esquinas redondeadas sin solapes, apto para transparencias. */
    fun panel(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Color, alpha: Float = 1f) {
        val r = min(radius, min(w, h) / 2)
        shape(color, alpha)
        box(x + r, y, w - 2 * r, h)
        box(x, y + r, r, h - 2 * r)
        box(x + w - r, y + r, r, h - 2 * r)
        val n = segments(r) / 4
        arc(x + r, y + r, r, 0.5f, 0.25f, n)
        arc(x + w - r, y + r, r, 0.75f, 0.25f, n)
        arc(x + w - r, y + h - r, r, 0f, 0.25f, n)
        arc(x + r, y + h - r, r, 0.25f, 0.25f, n)
    }

    fun border(x: Float, y: Float, w: Float, h: Float, radius: Float, thickness: Float, color: Color, alpha: Float = 1f) {
        val r = min(radius, min(w, h) / 2)
        val t = thickness
        shape(color, alpha)
        box(x + r, y, w - 2 * r, t)
        box(x + r, y + h - t, w - 2 * r, t)
        box(x, y + r, t, h - 2 * r)
        box(x + w - t, y + r, t, h - 2 * r)
        corner(x + r, y + r, r, t, 0.5f)
        corner(x + w - r, y + r, r, t, 0.75f)
        corner(x + w - r, y + h - r, r, t, 0f)
        corner(x + r, y + h - r, r, t, 0.25f)
    }

    private fun corner(x: Float, y: Float, r: Float, t: Float, from: Float) {
        val n = segments(r) / 4
        for (i in 0 until n) strip(x, y, r, t, MathUtils.PI2 * (from + 0.25f * i / n), MathUtils.PI2 * (from + 0.25f * (i + 1) / n))
    }

    private fun segments(r: Float) = MathUtils.clamp((r * scale * 0.18f).toInt() + 8, 8, 24) / 4 * 4

    /** Texto centrado verticalmente en [y]. [size] es la altura nominal de la letra. Devuelve su anchura. */
    fun text(value: String, x: Float, y: Float, size: Float, color: Color, alpha: Float = 1f, align: Align = Align.LEFT, maxWidth: Float = 0f): Float {
        // Sin superficie todavía no hay letras.
        if (fonts.isEmpty()) return 0f
        val font = pick(size)
        var k = size / SIZES[fonts.indexOf(font)] / min(scale, MAX_SCALE)
        font.data.setScale(k)
        layout.setText(font, value)
        if (maxWidth > 0f && layout.width > maxWidth) {
            k *= maxWidth / layout.width
            font.data.setScale(k)
            layout.setText(font, value)
        }
        val left = when (align) {
            Align.LEFT -> x
            Align.CENTER -> x - layout.width / 2
            Align.RIGHT -> x - layout.width
        }
        font.setColor(color.r, color.g, color.b, alpha.coerceIn(0f, 1f))
        font.draw(sprites, value, left, y + font.capHeight / 2)
        return layout.width
    }

    fun measure(value: String, size: Float): Float {
        if (fonts.isEmpty()) return 0f
        val font = pick(size)
        font.data.setScale(size / SIZES[fonts.indexOf(font)] / min(scale, MAX_SCALE))
        layout.setText(font, value)
        return layout.width
    }

    /** La menor fuente rasterizada que no obliga a ampliar. */
    private fun pick(size: Float): BitmapFont {
        for (i in SIZES.indices) if (SIZES[i] >= size - 0.5f) return fonts[i]
        return fonts.last()
    }

    private fun disposeFonts() {
        fonts.forEach { it.dispose() }
        fonts = emptyList()
        atlas?.dispose()
        atlas = null
        white = null
    }

    override fun dispose() {
        sprites.dispose()
        disposeFonts()
    }

    companion object {
        const val HEIGHT = 720f
        private val SIZES = floatArrayOf(18f, 24f, 34f, 52f, 104f)
        private const val PAGE = 2048
        private const val MAX_SCALE = 1.5f
        private const val DOT = "punto"
        private const val HEADLINES = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZÁÉÍÓÚ0123456789 -+¡!"
        private const val GLYPHS =
            "ABCDEFGHIJKLMNÑOPQRSTUVWXYZabcdefghijklmnñopqrstuvwxyzÁÉÍÓÚÜáéíóúü0123456789 .,:;-+/%¡!¿?()x·"
    }
}
