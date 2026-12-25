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
class PaintedTexture(private var pixmap: Pixmap, wrap: TextureWrap, anisotropy: Float) : Disposable {
    val texture = Texture(PixmapTextureData(pixmap, pixmap.format, true, false, true)).apply {
        setFilter(TextureFilter.MipMapLinearLinear, TextureFilter.Linear)
        setWrap(wrap, wrap)
        setAnisotropicFilter(anisotropy)
    }

    /** Cambia la imagen por otra versión de sí misma, normalmente de más resolución. */
    fun replace(better: Pixmap) {
        texture.load(PixmapTextureData(better, better.format, true, false, true))
        pixmap.dispose()
        pixmap = better
    }

    override fun dispose() {
        texture.dispose()
        pixmap.dispose()
    }
}

/** Texturas comunes a todas las canchas. */
class ProceduralTextures : Disposable {
    private val all = ArrayList<PaintedTexture>()
    val board = add(256, 128, Pixmap.Format.RGBA8888, TextureWrap.ClampToEdge, 4f) { BoardPainter() }
    val ball = add(256, 128, Pixmap.Format.RGB888, TextureWrap.Repeat, 4f) { BallPainter() }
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

/** Ruido de tres octavas precalculado en un azulejo sin costuras: muestrearlo cuesta una fracción de evaluarlo. */
private object TiledNoise {
    private const val CELLS = 32
    private const val SIZE = 512
    private const val PER_CELL = SIZE / CELLS
    private val data = FloatArray(SIZE * SIZE).also { d ->
        var k = 0
        for (j in 0 until SIZE) for (i in 0 until SIZE) {
            val x = i / PER_CELL.toFloat()
            val y = j / PER_CELL.toFloat()
            d[k++] = lattice(x, y, CELLS, 1) * 0.57f + lattice(x * 2f, y * 2f, CELLS * 2, 2) * 0.29f + lattice(x * 4f, y * 4f, CELLS * 4, 3) * 0.14f
        }
    }

    private fun lattice(x: Float, y: Float, period: Int, seed: Int): Float {
        val ix = x.toInt()
        val iy = y.toInt()
        val fx = x - ix
        val fy = y - iy
        val sx = fx * fx * (3f - 2f * fx)
        val sy = fy * fy * (3f - 2f * fy)
        fun h(i: Int, j: Int): Float {
            var v = (i % period) * 374761393 + (j % period) * 668265263 + seed * 1442695041
            v = (v xor (v ushr 13)) * 1274126177
            return ((v xor (v ushr 16)) and 0xFFFF) / 65535f
        }
        return MathUtils.lerp(MathUtils.lerp(h(ix, iy), h(ix + 1, iy), sx), MathUtils.lerp(h(ix, iy + 1), h(ix + 1, iy + 1), sx), sy)
    }

    /** Una unidad equivale a una celda de ruido. */
    fun at(x: Float, y: Float): Float {
        val px = x * PER_CELL
        val py = y * PER_CELL
        val ix = MathUtils.floor(px)
        val iy = MathUtils.floor(py)
        val fx = px - ix
        val fy = py - iy
        val x0 = ix and SIZE - 1
        val x1 = ix + 1 and SIZE - 1
        val y0 = (iy and SIZE - 1) * SIZE
        val y1 = (iy + 1 and SIZE - 1) * SIZE
        val top = data[y0 + x0] + (data[y0 + x1] - data[y0 + x0]) * fx
        val low = data[y1 + x0] + (data[y1 + x1] - data[y1 + x0]) * fx
        return top + (low - top) * fy
    }
}

/** Imágenes propias de una cancha. Se pintan fuera del hilo GL; la versión [draft] sale en una fracción del tiempo. */
class CourtPaint(theme: CourtTheme, draft: Boolean) {
    val floor: Pixmap
    val mural: Pixmap

    init {
        val side = if (draft) 512 else 2048
        floor = PixelPainter.paint(side, side, Pixmap.Format.RGB888) { FloorPainter(theme) }
        mural = PixelPainter.paint(side, side / 8, Pixmap.Format.RGB888) { MuralPainter(theme) }
    }

    fun dispose() {
        floor.dispose()
        mural.dispose()
    }
}

private class FloorPainter(private val theme: CourtTheme) : PixelPainter() {
    private val light = Color(theme.asphalt).lerp(Color.WHITE, 0.10f)
    private val deep = Color(theme.asphalt).lerp(Palette.INK, 0.22f)

    override fun pixel(u: Float, v: Float) {
        val x = MathUtils.lerp(-Court.FENCE_X, Court.FENCE_X, u)
        val z = MathUtils.lerp(Court.FENCE_BACK_Z, Court.FENCE_FRONT_Z, v)
        val m = abs(x)
        val inside = m < Court.HALF_WIDTH && z > 0f && z < Court.LENGTH
        val hoop = Court.distanceToHoop(x, z)
        ink.set(if (inside) theme.asphalt else theme.apron)
        if (inside) {
            mix(light, coverage(hoop - Court.THREE_POINT_RADIUS))
            perimeter(m, z, hoop)
            if (hoop < Court.THREE_POINT_RADIUS + 0.02f) mural(x, z, hoop)
            key(m, z)
        }

        // Asfalto: manchas anchas, poro fino, árido claro suelto y rozaduras de goma.
        val patches = TiledNoise.at(x * 0.9f + 40f, z * 0.9f + 40f)
        val pore = hash((u * 2048f).toInt(), (v * 2048f).toInt())
        val coarse = TiledNoise.at(x * 26f, z * 26f)
        val swirl = TiledNoise.at(x * 1.3f + 71f, z * 1.3f + 51f) * 9f
        val streak = TiledNoise.at(x * 1.7f + swirl, z * 7f - swirl)
        val traffic = MathUtils.clamp(1.1f - hoop / 7.5f, 0f, 1f)
        val rubber = MathUtils.clamp((streak - 0.66f) * 2.6f, 0f, 1f) * traffic * 0.24f
        val shade = (0.93f + 0.13f * patches) * (0.955f + 0.05f * pore + 0.05f * coarse) * (1f - rubber)
        ink.mul(shade, shade, shade, 1f)
        if (pore > 0.985f) mix(Color.WHITE, 0.10f)
        // Grietas finas selladas con brea.
        val crack = abs(TiledNoise.at(x * 0.55f + 13f, z * 0.55f + 90f) - 0.5f)
        if (!inside || hoop > Court.THREE_POINT_RADIUS) mix(Palette.INK, 0.30f * MathUtils.clamp(1f - crack / 0.0035f, 0f, 1f))

        val line = lines(m, z)
        if (line > 0f) {
            val chipped = MathUtils.clamp((TiledNoise.at(x * 5f, z * 5f + 3f) - 0.60f) * 1.8f, 0f, 0.26f)
            mix(Palette.IVORY, line * (1f - chipped) * (0.93f + 0.07f * pore))
        }
    }

    /** Pintura que se descascarilla donde más se pisa y deja ver el asfalto. */
    private fun wear(x: Float, z: Float, traffic: Float) =
        1f - MathUtils.clamp((TiledNoise.at(x * 3.4f + 7f, z * 3.4f) * 0.7f + TiledNoise.at(x * 13f, z * 13f) * 0.3f - 0.60f) * 6f, 0f, 1f) * traffic * 0.75f

    /** Zona: base plana, cuña central y galones que apuntan al aro, desgastados bajo el aro. */
    private fun key(x: Float, z: Float) {
        val fz = z - Court.KEY_LENGTH
        val circle = sqrt(x * x + fz * fz)
        if (fz > 0f && circle < Court.FREE_THROW_RADIUS + 0.02f) {
            // Semicírculo de tiros libres: rayos de sol.
            val ray = (atan2(fz, x) / MathUtils.PI * 10f).toInt()
            val cover = coverage(circle - Court.FREE_THROW_RADIUS) * wear(x, z, 0.45f)
            mix(if (ray % 2 == 0) theme.paintB else theme.paintA, cover)
            mix(theme.paintC, coverage(circle - 0.72f) * wear(x, z, 0.45f))
        }
        val shape = coverage(max(x - Court.KEY_HALF_WIDTH, max(z - Court.KEY_LENGTH, -z)))
        if (shape <= 0f) return
        val tip = Court.distanceToHoop(x, z)
        val area = shape * wear(x, z, MathUtils.clamp(0.95f - tip * 0.10f, 0.35f, 0.9f))
        mix(theme.paintA, area)
        val chevron = (z + x * 0.85f) / 1.45f
        val stripe = abs(chevron - floor(chevron) - 0.5f) * 1.45f
        mix(theme.paintB, area * coverage(stripe - 0.20f))
        mix(theme.paintC, area * coverage((x - (Court.KEY_LENGTH - z) * 0.20f) * 0.98f))
        mix(theme.paintB, area * coverage(tip - 0.92f))
    }

    /** Gran pieza de arte urbano que llena el interior del arco: estallido desde el aro, discos partidos, rayo y dientes de sierra. */
    private fun mural(x: Float, z: Float, hoop: Float) {
        val arc = coverage(hoop - Court.THREE_POINT_RADIUS)
        val paint = arc * wear(x, z, 0.40f)
        val angle = atan2(z - Court.HOOP_Z, x) / MathUtils.PI
        val ray = angle * 18f
        val split = abs(ray - floor(ray) - 0.5f) * 2f
        val width = MathUtils.PI / 18f * hoop
        // Rayos alternos que se abren desde el aro.
        mix(deep, paint * 0.85f * MathUtils.clamp(0.5f - (split - 0.5f) * width * 0.5f / 0.012f, 0f, 1f))
        // Ala izquierda: discos concéntricos partidos por una diagonal que invierte las tintas.
        val lx = x + 4.45f
        val lz = z - 3.55f
        val disc = sqrt(lx * lx + lz * lz)
        val flip = lx + lz * 0.6f > 0f
        mix(if (flip) theme.paintC else theme.paintB, paint * coverage(disc - 1.62f))
        mix(if (flip) theme.paintA else theme.paintC, paint * coverage(disc - 1.18f))
        mix(if (flip) theme.paintB else theme.paintA, paint * coverage(disc - 0.70f))
        mix(Palette.IVORY, paint * coverage(disc - 0.24f))
        // Ala derecha: rombo grande con un rayo que lo cruza.
        val rx = x - 4.45f
        val rz = z - 3.55f
        val diamond = (abs(rx) + abs(rz)) * 0.7071f
        mix(theme.paintA, paint * coverage(diamond - 1.36f))
        mix(theme.paintC, paint * coverage(abs(diamond - 1.08f) - 0.07f))
        mix(theme.paintB, paint * coverage(bolt(rx, rz)))
        // Corona central entre la zona y el arco: dientes que apuntan a la cancha.
        val crown = z - Court.KEY_LENGTH - 0.55f
        val tooth = x * 0.95f + 0.5f
        val saw = 0.62f - 1.15f * abs(tooth - floor(tooth) - 0.5f)
        mix(theme.paintC, paint * coverage(max(max(-crown, crown - 0.55f - saw * 0.9f), abs(x) - 3.68f)))
        mix(theme.paintB, paint * coverage(max(max(-crown, crown - 0.28f), abs(x) - 3.68f)))
        mix(Palette.IVORY, paint * coverage(max(abs(crown - 0.36f) - 0.035f, abs(x) - 3.68f)))
        // Triángulos sueltos en los costados altos.
        for (s in -1..1 step 2) {
            val tx = x * s - 4.7f
            val tz = z - 5.95f
            mix(if (s > 0) theme.paintB else theme.paintA, paint * coverage(max(-tz - 0.45f, tz * 0.55f + abs(tx) * 0.835f - 0.42f)))
        }
    }

    /** Rayo de seis lados: distancia aproximada con signo. */
    private fun bolt(x: Float, z: Float): Float {
        val upper = max(max(-z - 1.05f, z - 0.16f), abs(x + z * 0.52f + 0.16f) - 0.27f - 0.10f * -z)
        val lower = max(max(-z - 0.16f, z - 1.12f), abs(x + z * 0.52f - 0.14f) - 0.30f + 0.26f * z)
        return min(upper, lower)
    }

    /** Formas planas repartidas por fuera del arco, simétricas. */
    private fun perimeter(x: Float, z: Float, hoop: Float) {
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
    private fun coverage(distance: Float) = MathUtils.clamp(0.5f - distance / 0.010f, 0f, 1f)

    private companion object {
        const val LINE = 0.06f
    }
}

/** Muro de fondo: ladrillo pintado con un mural geométrico y una pieza de graffiti con el nombre de la plaza. */
private class MuralPainter(private val theme: CourtTheme) : PixelPainter() {
    private val dark = Color(theme.apron).lerp(Palette.INK, 0.45f)
    private val word = when (theme.scenery) {
        Scenery.PARK -> "BARRIO"
        Scenery.BRIDGE -> "PUENTE"
        Scenery.ROOFTOP -> "AZOTEA"
        Scenery.FINAL -> "FINAL"
    }

    /** Letras colocadas: segmentos en metros, con giro y altura propios. */
    private val letters: List<Letter> = buildList {
        fun put(text: String, x0: Float, y0: Float, scale: Float, step: Float) = text.forEachIndexed { i, c ->
            val tilt = (hash(i * 7 + text.length, 5) - 0.5f) * 0.30f
            val bounce = (hash(i + 3, 9) - 0.5f) * 0.16f
            add(Letter(GLYPHS.getValue(c), x0 + i * step, y0 + bounce, scale, tilt))
        }
        put(word, -7.6f, 0.42f, 0.235f, 1.12f)
        put("3V3", 2.4f, 0.42f, 0.235f, 1.20f)
        put("JB", 6.55f, 0.42f, 0.235f, 1.12f)
    }

    private class Letter(glyph: String, x: Float, y: Float, scale: Float, tilt: Float) {
        val segments: FloatArray
        val minX: Float
        val maxX: Float

        init {
            val list = ArrayList<Float>()
            val c = cos(tilt)
            val s = sin(tilt)
            for (stroke in glyph.split('|')) {
                val points = stroke.trim().split(' ').map { p ->
                    val (a, b) = p.split(',').map { it.toFloat() }
                    // Inclinación de rotulador hacia la derecha.
                    val lx = (a - 2f + (b - 3f) * 0.16f) * scale
                    val ly = (b - 3f) * scale
                    (x + 2f * scale + lx * c - ly * s) to (y + 3f * scale + lx * s + ly * c)
                }
                for (i in 0 until points.size - 1) list.addAll(listOf(points[i].first, points[i].second, points[i + 1].first, points[i + 1].second))
            }
            segments = list.toFloatArray()
            minX = segments.filterIndexed { i, _ -> i % 2 == 0 }.min() - 0.6f
            maxX = segments.filterIndexed { i, _ -> i % 2 == 0 }.max() + 0.6f
        }

        fun distance(x: Float, y: Float): Float {
            var best = 9f
            for (k in segments.indices step 4) {
                val dx = segments[k + 2] - segments[k]
                val dy = segments[k + 3] - segments[k + 1]
                val t = MathUtils.clamp(((x - segments[k]) * dx + (y - segments[k + 1]) * dy) / (dx * dx + dy * dy), 0f, 1f)
                val ex = x - segments[k] - dx * t
                val ey = y - segments[k + 1] - dy * t
                best = min(best, ex * ex + ey * ey)
            }
            return sqrt(best)
        }
    }

    private fun cover(d: Float, soft: Float = 0.014f) = MathUtils.clamp(0.5f - d / soft, 0f, 1f)

    private fun nearest(x: Float, y: Float): Float {
        var d = 9f
        for (l in letters) if (x > l.minX && x < l.maxX) d = min(d, l.distance(x, y))
        return d
    }

    override fun pixel(u: Float, v: Float) {
        val x = (u - 0.5f) * WIDTH
        val y = (1f - v) * HEIGHT
        backdrop(x, y)
        val d = nearest(x, y)
        // Nube de color, sombra desplazada, contorno, relleno en degradado y brillo.
        val puff = 0.40f + 0.07f * sin(x * 5.1f) + 0.05f * sin(x * 9.7f + y * 4f)
        mix(theme.paintC, cover(d - puff))
        mix(Palette.IVORY, cover(abs(d - puff) - 0.018f) * 0.9f)
        mix(Palette.INK, cover(nearest(x - 0.075f, y + 0.075f) - 0.150f))
        mix(Palette.INK, cover(d - 0.165f))
        if (d < 0.14f) {
            val fill = MathUtils.clamp((y - 0.45f) / 1.3f, 0f, 1f)
            val step = MathUtils.floor(fill * 5f + 0.35f * TiledNoise.at(x * 6f, y * 6f)) / 5f
            tint.set(theme.paintA).lerp(theme.paintB, step)
            mix(tint, cover(d - 0.125f))
            mix(Color.WHITE, 0.75f * cover(nearest(x + 0.035f, y - 0.035f) - 0.026f, 0.02f))
        }
        // Chorretones de spray bajo las letras.
        val column = MathUtils.floor(x * 9f)
        val fx = abs(x * 9f - column - 0.5f) / 9f
        val length = hash(column, 77)
        if (length > 0.62f && y < 0.50f) mix(Palette.INK, 0.8f * cover(max(fx - 0.011f, 0.50f - y - length * 0.42f)))

        // Ladrillo encalado: juntas y desgaste.
        val row = MathUtils.floor(y / 0.115f)
        val bx = x / 0.29f + 0.5f * (row % 2)
        val joint = min(abs(y / 0.115f - row - 0.5f).let { (0.5f - it) * 0.115f }, abs(bx - MathUtils.floor(bx) - 0.5f).let { (0.5f - it) * 0.29f })
        val brick = 0.96f + 0.07f * hash(MathUtils.floor(bx), row)
        val shade = (0.93f + 0.13f * TiledNoise.at(x * 2.3f + 60f, y * 2.3f + 60f)) * brick * (1f - 0.20f * cover(joint - 0.006f, 0.008f)) * (0.84f + 0.16f * MathUtils.clamp(y / 0.5f, 0f, 1f))
        ink.mul(shade, shade, shade, 1f)
    }

    private val tint = Color()

    /** Retícula grande de cuartos de disco, diagonales y puntos de trama. */
    private fun backdrop(x: Float, y: Float) {
        val cx = (x + WIDTH / 2f) / CELL
        val cy = y / CELL
        val i = MathUtils.floor(cx)
        val j = MathUtils.floor(cy)
        val pick = (hash(i + 7, j + 3) * 997f).toInt()
        var fx = cx - i
        var fy = cy - j
        if (pick and 1 != 0) fx = 1f - fx
        if (pick and 2 != 0) fy = 1f - fy
        ink.set(tone(pick / 4))
        val over = tone(pick / 4 + 1 + pick / 64 % 2)
        when (pick / 16 % 4) {
            0 -> {
                val r = sqrt(fx * fx + fy * fy)
                mix(over, cover(r - 0.95f))
                mix(tone(pick / 4 + 3), cover(r - 0.5f))
            }
            1 -> mix(over, cover(fx + fy - 1f))
            2 -> {
                // Trama de puntos que crece en diagonal.
                val gx = fx * 7f
                val gy = fy * 7f
                val px = gx - floor(gx) - 0.5f
                val py = gy - floor(gy) - 0.5f
                mix(over, cover((sqrt(px * px + py * py) - 0.10f - 0.34f * (fx + fy) / 2f) / 7f))
            }
            else -> mix(over, cover(abs(fx + fy - 1f) - 0.22f))
        }
        ink.lerp(dark, 0.18f)
    }

    private fun tone(i: Int) = when ((i % 5 + 5) % 5) {
        0 -> theme.paintA
        1 -> dark
        2 -> theme.paintB
        3 -> theme.paintC
        else -> dark
    }

    private companion object {
        const val WIDTH = 18.4f
        const val HEIGHT = 2.3f
        const val CELL = 1.15f

        /** Trazos angulosos sobre una retícula de 4x6. */
        val GLYPHS = mapOf(
            'A' to "0,0 1.4,6 2.6,6 4,0|0.7,2.2 3.4,2.2", 'B' to "0.3,0 0.3,6 2.8,6 3.6,5.2 3.6,4 2.7,3.2 0.3,3.2|2.7,3.2 3.9,2.2 3.9,0.9 2.9,0 0.3,0",
            'E' to "3.7,6 0.4,6 0.4,0 3.7,0|0.4,3.1 3.1,3.1", 'F' to "3.8,6 0.4,6 0.4,0|0.4,3.1 3.1,3.1", 'I' to "2,0 2,6|1,6 3,6|1,0 3,0",
            'J' to "1,6 3.5,6 3.5,1 2.5,0 1,0 0.1,1.4", 'L' to "0.5,6 0.5,0 3.7,0", 'N' to "0.2,0 0.2,6 3.8,0 3.8,6",
            'O' to "1,0 0.1,1.2 0.1,4.8 1,6 3,6 3.9,4.8 3.9,1.2 3,0 1,0", 'P' to "0.4,0 0.4,6 3,6 3.9,5 3.9,3.7 3,2.8 0.4,2.8",
            'R' to "0.3,0 0.3,6 2.9,6 3.8,5.1 3.8,3.9 2.9,3 0.3,3|2,3 3.9,0", 'T' to "0,6 4,6|2,6 2,0", 'U' to "0.2,6 0.2,1.1 1.2,0 2.8,0 3.8,1.1 3.8,6",
            'V' to "0,6 2,0 4,6", 'Z' to "0.2,6 3.8,6 0.2,0 3.8,0", '3' to "0.2,5.6 1,6 3,6 3.8,5.1 3.8,4 2.8,3.1 1.4,3.1|2.8,3.1 3.9,2.1 3.9,0.9 3,0 0.9,0 0.1,0.6"
        )
    }
}
