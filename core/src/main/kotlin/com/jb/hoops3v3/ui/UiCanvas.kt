package com.jb.hoops3v3.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture.TextureFilter
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.PixmapPacker
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Disposable
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class Align { LEFT, CENTER, RIGHT }

/**
 * Lienzo 2D de altura virtual fija ([HEIGHT]) con formas redondeadas y texto rasterizado al tamaño exacto en píxeles
 * de la pantalla.
 */
class UiCanvas : Disposable {
    private val shapes = ShapeRenderer(8000)
    private val sprites = SpriteBatch(400)
    private val projection = Matrix4()
    private val layout = GlyphLayout()
    private val ink = Color()
    private var fonts = emptyList<BitmapFont>()
    private var packers = emptyList<PixmapPacker>()
    private var fontHeight = 0
    private var drawingShapes = false
    private var drawingText = false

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
        val generator = FreeTypeFontGenerator(Gdx.files.internal("fonts/LilitaOne.ttf"))
        val made = ArrayList<BitmapFont>()
        val atlases = ArrayList<PixmapPacker>()
        for (size in SIZES) {
            val pixels = MathUtils.round(size * scale).coerceIn(8, 220)
            val page = if (pixels > 90) 1024 else 512
            // Empaquetador propio: conserva los píxeles y la textura se recupera si Android pierde el contexto GL.
            val packer = PixmapPacker(page, page, Pixmap.Format.RGBA8888, 2, false)
            val font = generator.generateFont(FreeTypeFontGenerator.FreeTypeFontParameter().apply {
                this.size = pixels
                characters = GLYPHS
                this.packer = packer
                minFilter = TextureFilter.Linear
                magFilter = TextureFilter.Linear
                hinting = FreeTypeFontGenerator.Hinting.Slight
            })
            font.setUseIntegerPositions(false)
            made.add(font)
            atlases.add(packer)
        }
        generator.dispose()
        fonts = made
        packers = atlases
    }

    fun begin() {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shapes.projectionMatrix = projection
        sprites.projectionMatrix = projection
    }

    fun end() {
        if (drawingShapes) shapes.end()
        if (drawingText) sprites.end()
        drawingShapes = false
        drawingText = false
    }

    private fun shape(color: Color, alpha: Float) {
        if (drawingText) {
            sprites.end()
            drawingText = false
        }
        if (!drawingShapes) {
            Gdx.gl.glEnable(GL20.GL_BLEND)
            Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
            shapes.begin(ShapeRenderer.ShapeType.Filled)
            drawingShapes = true
        }
        ink.set(color).a = alpha.coerceIn(0f, 1f)
        shapes.color = ink
    }

    fun circle(x: Float, y: Float, r: Float, color: Color, alpha: Float = 1f) {
        shape(color, alpha)
        shapes.circle(x, y, r, segments(r))
    }

    fun ring(x: Float, y: Float, r: Float, thickness: Float, color: Color, alpha: Float = 1f, from: Float = 0f, sweep: Float = 1f) {
        shape(color, alpha)
        val n = MathUtils.ceil(segments(r) * sweep).coerceAtLeast(2)
        for (i in 0 until n) {
            strip(x, y, r, thickness, MathUtils.PI2 * (from + sweep * i / n), MathUtils.PI2 * (from + sweep * (i + 1) / n))
        }
    }

    private fun strip(x: Float, y: Float, r: Float, t: Float, a: Float, b: Float) {
        val q = r - t
        shapes.triangle(x + cos(a) * r, y + sin(a) * r, x + cos(b) * r, y + sin(b) * r, x + cos(b) * q, y + sin(b) * q)
        shapes.triangle(x + cos(a) * r, y + sin(a) * r, x + cos(b) * q, y + sin(b) * q, x + cos(a) * q, y + sin(a) * q)
    }

    fun rect(x: Float, y: Float, w: Float, h: Float, color: Color, alpha: Float = 1f) {
        shape(color, alpha)
        shapes.rect(x, y, w, h)
    }

    fun triangle(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, color: Color, alpha: Float = 1f) {
        shape(color, alpha)
        shapes.triangle(x0, y0, x1, y1, x2, y2)
    }

    /** Rectángulo de esquinas redondeadas sin solapes, apto para transparencias. */
    fun panel(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Color, alpha: Float = 1f) {
        val r = min(radius, min(w, h) / 2)
        shape(color, alpha)
        shapes.rect(x + r, y, w - 2 * r, h)
        shapes.rect(x, y + r, r, h - 2 * r)
        shapes.rect(x + w - r, y + r, r, h - 2 * r)
        val n = segments(r) / 4 + 1
        shapes.arc(x + r, y + r, r, 180f, 90f, n)
        shapes.arc(x + w - r, y + r, r, 270f, 90f, n)
        shapes.arc(x + w - r, y + h - r, r, 0f, 90f, n)
        shapes.arc(x + r, y + h - r, r, 90f, 90f, n)
    }

    fun border(x: Float, y: Float, w: Float, h: Float, radius: Float, thickness: Float, color: Color, alpha: Float = 1f) {
        val r = min(radius, min(w, h) / 2)
        val t = thickness
        shape(color, alpha)
        shapes.rect(x + r, y, w - 2 * r, t)
        shapes.rect(x + r, y + h - t, w - 2 * r, t)
        shapes.rect(x, y + r, t, h - 2 * r)
        shapes.rect(x + w - t, y + r, t, h - 2 * r)
        corner(x + r, y + r, r, t, 0.5f)
        corner(x + w - r, y + r, r, t, 0.75f)
        corner(x + w - r, y + h - r, r, t, 0f)
        corner(x + r, y + h - r, r, t, 0.25f)
    }

    private fun corner(x: Float, y: Float, r: Float, t: Float, from: Float) {
        val n = segments(r) / 4 + 1
        for (i in 0 until n) strip(x, y, r, t, MathUtils.PI2 * (from + 0.25f * i / n), MathUtils.PI2 * (from + 0.25f * (i + 1) / n))
    }

    private fun segments(r: Float) = MathUtils.clamp((r * scale * 0.9f).toInt() + 12, 16, 72)

    /** Texto centrado verticalmente en [y]. [size] es la altura nominal de la letra. Devuelve su anchura. */
    fun text(value: String, x: Float, y: Float, size: Float, color: Color, alpha: Float = 1f, align: Align = Align.LEFT, maxWidth: Float = 0f): Float {
        val font = pick(size)
        var k = size / SIZES[fonts.indexOf(font)] / scale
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
        if (drawingShapes) {
            shapes.end()
            drawingShapes = false
        }
        if (!drawingText) {
            sprites.enableBlending()
            sprites.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
            sprites.begin()
            drawingText = true
        }
        font.setColor(color.r, color.g, color.b, alpha.coerceIn(0f, 1f))
        font.draw(sprites, value, left, y + font.capHeight / 2)
        return layout.width
    }

    fun measure(value: String, size: Float): Float {
        val font = pick(size)
        font.data.setScale(size / SIZES[fonts.indexOf(font)] / scale)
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
        packers.forEach { it.dispose() }
    }

    override fun dispose() {
        shapes.dispose()
        sprites.dispose()
        disposeFonts()
    }

    companion object {
        const val HEIGHT = 720f
        private val SIZES = floatArrayOf(18f, 24f, 34f, 52f, 104f)
        private const val GLYPHS =
            "ABCDEFGHIJKLMNÑOPQRSTUVWXYZabcdefghijklmnñopqrstuvwxyzÁÉÍÓÚÜáéíóúü0123456789 .,:;-+/%¡!¿?()x·"
    }
}
