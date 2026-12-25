package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.render.CharacterAtlas.HEAD_TOP
import com.jb.hoops3v3.render.CharacterAtlas.HEAD_SPAN
import com.jb.hoops3v3.render.CharacterAtlas.TORSO_SPAN
import com.jb.hoops3v3.render.CharacterAtlas.TORSO_TOP
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Zona del atlas en píxeles. [along] indica que el largo de la pieza corre en horizontal. */
class AtlasRegion(val x: Int, val y: Int, val w: Int, val h: Int, val along: Boolean = false) {
    /** [around] y [length] en 0..1 a coordenadas de textura, con margen contra el sangrado de los mipmaps. */
    fun u(around: Float, length: Float) = (x + 2f + (if (along) length else around) * (w - 4f)) / CharacterAtlas.SIZE
    fun v(around: Float, length: Float) = (y + 2f + (if (along) around else length) * (h - 4f)) / CharacterAtlas.SIZE
    fun holds(px: Float, py: Float) = px >= x && px < x + w && py >= y && py < y + h
}

/** Reparto de la textura de 512x512 de cada personaje. */
object CharacterAtlas {
    const val SIZE = 512
    val HEAD = AtlasRegion(0, 0, 256, 160)
    val HAIR = AtlasRegion(256, 0, 128, 96)
    val HAND = AtlasRegion(256, 96, 64, 64)
    val SOLID = AtlasRegion(320, 96, 64, 64)
    val SHOE = AtlasRegion(384, 0, 128, 160)
    val TORSO = AtlasRegion(0, 160, 320, 192)
    val SLEEVE = AtlasRegion(320, 160, 96, 96)
    val ARM = AtlasRegion(416, 160, 96, 192)
    val HIPS = AtlasRegion(320, 256, 96, 96)
    val LEG = AtlasRegion(0, 352, 256, 160, along = true)
    val SHORT = AtlasRegion(256, 352, 160, 160)
    val HAT = AtlasRegion(416, 352, 96, 160)

    /** Alturas que cubre cada zona, en metros. */
    const val HEAD_TOP = 0.264f
    const val HEAD_SPAN = 0.286f
    const val TORSO_TOP = 0.68f
    const val TORSO_SPAN = 0.82f
    const val ARM_START = -0.07f
    const val ARM_SPAN = 0.71f
    const val LEG_START = -0.07f
    const val LEG_SPAN = 1.01f

    const val IVORY = 0
    const val INK = 1
    const val MAIN = 2
    const val ACCENT = 3
    const val DETAIL = 4
    const val SKIN = 5
    const val HAIR_COLOR = 6
    const val SHADE = 7
    const val SOLE = 8

    /** Centro de una muestra de color liso. */
    fun solidU(i: Int) = (SOLID.x + (i % 4) * 16 + 8f) / SIZE
    fun solidV(i: Int) = (SOLID.y + (i / 4) * 16 + 8f) / SIZE

    /** La cara ocupa el 70 % del contorno de la cabeza: [turn] es el ángulo desde el frente, en vueltas -0.5..0.5. */
    fun faceU(turn: Float): Float {
        val t = abs(turn) * 2f
        val g = if (t < 0.5f) 1.4f * t else 0.7f + 0.6f * (t - 0.5f)
        return 0.5f + (if (turn < 0f) -0.5f else 0.5f) * g
    }

    /** Inversa de [faceU]. */
    fun faceTurn(u: Float): Float {
        val g = abs(u - 0.5f) * 2f
        val t = if (g < 0.7f) g / 1.4f else 0.5f + (g - 0.7f) / 0.6f
        return if (u < 0.5f) -t / 2f else t / 2f
    }

    fun paint(look: StreetLook, number: Int, side: Int = SIZE): Pixmap =
        PixelPainter.paint(side, side, Pixmap.Format.RGBA8888) { CharacterPainter(look, number) }
}

/**
 * Pinta piel, rostro, pelo, ropa y zapatillas. El alfa guarda el brillo de cada material.
 * Dentro de cada zona se trabaja en metros sobre la prenda extendida.
 */
private class CharacterPainter(private val look: StreetLook, private val number: Int) : PixelPainter() {
    private val female = look.gender == Gender.FEMALE
    private val skinDark = Color(look.skin).mul(0.74f, 0.62f, 0.64f, 1f)
    private val skinWarm = Color(look.skin).lerp(Color.valueOf("FF6A4D"), 0.32f)
    private val lips = Color(look.skin).lerp(Color.valueOf(if (female) "C8324A" else "8A3A3A"), if (female) 0.62f else 0.40f)
    private val hairLight = Color(look.hairColor).lerp(Color.WHITE, 0.24f)
    private val hairDark = Color(look.hairColor).mul(0.62f, 0.60f, 0.70f, 1f)
    private val iris = Color.valueOf(arrayOf("5A3420", "7A5224", "3E6B4F", "4A2A1C", "35607F")[number % 5])
    private val tint = Color()

    override fun pixel(u: Float, v: Float) {
        val px = u * CharacterAtlas.SIZE
        val py = v * CharacterAtlas.SIZE
        fun inside(r: AtlasRegion, draw: (Float, Float) -> Unit): Boolean {
            if (!r.holds(px, py)) return false
            val a = MathUtils.clamp((px - r.x - 2f) / (r.w - 4f), 0f, 1f)
            val b = MathUtils.clamp((py - r.y - 2f) / (r.h - 4f), 0f, 1f)
            if (r.along) draw(b, a) else draw(a, b)
            return true
        }
        ink.set(look.skin).a = 0.12f
        inside(CharacterAtlas.HEAD, ::head) || inside(CharacterAtlas.HAIR, ::hair) || inside(CharacterAtlas.HAND, ::hand) ||
            inside(CharacterAtlas.SOLID, ::solid) || inside(CharacterAtlas.SHOE, ::shoe) || inside(CharacterAtlas.TORSO, ::torso) ||
            inside(CharacterAtlas.SLEEVE, ::sleeve) || inside(CharacterAtlas.ARM, ::arm) || inside(CharacterAtlas.HIPS, ::hips) ||
            inside(CharacterAtlas.LEG, ::leg) || inside(CharacterAtlas.SHORT, ::short) || inside(CharacterAtlas.HAT, ::hat)
    }

    /** Cobertura con borde suavizado: [d] distancia con signo en metros. */
    private fun cover(d: Float, soft: Float = 0.0022f) = MathUtils.clamp(0.5f - d / soft, 0f, 1f)

    private fun fill(color: Color, gloss: Float) {
        ink.set(color).a = gloss
    }

    private fun coat(color: Color, amount: Float, gloss: Float) {
        if (amount <= 0f) return
        val a = ink.a + (gloss - ink.a) * amount
        mix(color, amount)
        ink.a = a
    }

    private fun darken(amount: Float) {
        val k = 1f - amount
        ink.r *= k
        ink.g *= k * 0.985f + 0.015f * k
        ink.b *= 1f - amount * 0.80f
    }

    private fun segment(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0
        val dy = y1 - y0
        val t = MathUtils.clamp(((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy), 0f, 1f)
        val ex = x - x0 - dx * t
        val ey = y - y0 - dy * t
        return sqrt(ex * ex + ey * ey)
    }

    // ---------------------------------------------------------------- piel

    private fun head(a: Float, b: Float) {
        val turn = CharacterAtlas.faceTurn(a)
        val x = turn * MathUtils.PI2 * 0.092f
        val y = HEAD_TOP - b * HEAD_SPAN
        val m = abs(x)
        fill(look.skin, 0.14f)
        // Volumen pintado: mejillas cálidas, sienes y mandíbula más frías.
        coat(skinWarm, 0.34f * max(0f, 1f - sqrt((m - 0.050f).let { it * it } + (y - 0.092f).let { it * it }) / 0.030f), 0.14f)
        coat(skinDark, 0.40f * MathUtils.clamp((0.030f - y) / 0.040f, 0f, 1f), 0.10f)
        coat(skinDark, 0.22f * MathUtils.clamp((m - 0.085f) / 0.05f, 0f, 1f), 0.10f)
        // Barba corta en ellos según el estilo.
        if (!female && look.hair != HairStyle.FADE) {
            val jaw = max(0.040f - y, min(m - 0.105f, 0.10f)).let { max(y - 0.044f, -0.2f) }
            val beard = cover(jaw, 0.010f) * (1f - cover(max(abs(x) - 0.022f, abs(y - 0.058f) - 0.010f), 0.008f))
            val goatee = cover(max(m - 0.030f, y - 0.046f), 0.008f)
            coat(look.hairColor, if (look.hair == HairStyle.BANDANA || look.hair == HairStyle.AFRO) 0.62f * beard else 0.70f * goatee, 0.10f)
        }
        eye(x, y)
        // Nariz: sombra bajo la punta y aletas.
        coat(skinDark, 0.60f * cover(max(m - 0.012f, abs(y - 0.0855f + m * 0.15f) - 0.0022f), 0.004f), 0.10f)
        // Boca con media sonrisa.
        val curve = 0.0615f + 1.6f * m * m * 6f + x * 0.05f
        val width = if (female) 0.022f else 0.026f
        coat(lips, cover(max(m - width, abs(y - curve) - (if (female) 0.0066f else 0.0052f) * (1f - m / width * 0.75f)), 0.003f), 0.30f)
        coat(Palette.INK, 0.80f * cover(max(m - width * 1.08f, abs(y - curve) - 0.0012f), 0.0022f), 0.1f)
        // Nacimiento del pelo pintado bajo la malla.
        val line = 0.196f - 0.10f * MathUtils.clamp((m - 0.055f) / 0.09f, 0f, 1f) - 0.05f * MathUtils.clamp((m - 0.16f) / 0.1f, 0f, 1f)
        when (look.hair) {
            HairStyle.FADE -> {
                val side = MathUtils.clamp((y - (line - 0.050f)) / 0.090f, 0f, 1f) * MathUtils.clamp((m - 0.070f) / 0.015f, 0f, 1f)
                coat(look.hairColor, max(side * side, cover(line - y, 0.004f)) * 0.94f, 0.18f)
            }
            else -> coat(look.hairColor, cover(line - y + 0.004f * noise(x * 160f + 40f, 3f), 0.006f), 0.30f)
        }
    }

    private fun eye(x: Float, y: Float) {
        val side = if (x < 0f) -1f else 1f
        val ex = abs(x) - 0.0365f
        val ey = y - 0.134f
        val rx = if (female) 0.0205f else 0.0190f
        val ry = if (female) 0.0142f else 0.0112f
        // Almendra: el borde externo sube un poco.
        val tilt = ey - ex * 0.16f
        val e = (sqrt((ex / rx).let { it * it } + (tilt / ry).let { it * it }) - 1f) * ry
        coat(skinDark, 0.45f * cover(e - 0.004f, 0.006f), 0.12f)
        coat(Color.WHITE, cover(e), 0.35f)
        val ix = abs(x) * 1f - 0.0350f
        val iy = ey - 0.0004f
        val i = sqrt(ix * ix + iy * iy)
        val seen = cover(e)
        coat(Palette.INK, seen * cover(i - 0.0112f), 0.5f)
        coat(iris, seen * cover(i - 0.0093f), 0.5f)
        coat(Palette.INK, seen * cover(i - 0.0048f), 0.5f)
        val glint = sqrt((x * side - 0.0350f + 0.0035f * side).let { it * it } + (iy - 0.0044f).let { it * it })
        coat(Color.WHITE, seen * cover(glint - 0.0028f), 1f)
        // Párpado y pestañas.
        val lid = abs(e) - if (female) 0.0024f else 0.0018f
        if (tilt > -0.002f) coat(Palette.INK, cover(lid), 0.2f)
        if (female) coat(Palette.INK, cover(segment(ex, ey, rx * 0.80f, 0.007f, rx + 0.008f, 0.0135f) - 0.0017f), 0.2f)
        // Ceja con carácter.
        val brow = 0.0265f + (if (female) 0.003f else 0f) + 0.10f * ex - 9f * ex * ex
        val thick = (if (female) 0.0024f else 0.0040f) * (1f - MathUtils.clamp(ex / 0.05f, 0f, 0.7f))
        coat(look.hairColor.let { if (it.r > 0.6f) hairDark else it }, cover(max(abs(ex - 0.001f) - 0.022f, abs(ey - brow) - thick)), 0.15f)
    }

    private fun hand(a: Float, b: Float) {
        fill(look.skin, 0.12f)
        coat(skinWarm, 0.25f * b, 0.12f)
        coat(skinDark, 0.20f * cover(abs(b - 0.62f) - 0.05f, 0.08f), 0.10f)
    }

    private fun arm(a: Float, b: Float) {
        val s = CharacterAtlas.ARM_START + b * CharacterAtlas.ARM_SPAN
        val x = (a - 0.5f) * 0.34f
        fill(look.skin, 0.15f)
        // Deltoides, bíceps y codo sugeridos con tono.
        coat(skinDark, 0.26f * cover(abs(s - 0.115f + abs(x) * 0.35f) - 0.004f, 0.020f), 0.12f)
        coat(skinDark, 0.30f * cover(sqrt((abs(x) - 0.17f).let { it * it } + (s - 0.32f).let { it * it }) - 0.022f, 0.030f), 0.10f)
        coat(skinDark, 0.18f * cover(abs(x) - 0.004f, 0.022f) * cover(abs(s - 0.21f) - 0.06f, 0.05f), 0.12f)
        if (number % 3 == 1) {
            // Tatuaje geométrico: banda de triángulos.
            val k = (x + 0.17f) / 0.0425f
            val f = abs(k - MathUtils.floor(k) - 0.5f) * 2f
            val band = max(abs(s - 0.205f) - 0.020f, (s - 0.187f) - 0.036f * f)
            coat(Palette.INK, 0.62f * max(cover(band), max(cover(abs(s - 0.178f) - 0.0022f), cover(abs(s - 0.232f) - 0.0022f))), 0.15f)
        }
        val band = max(0.505f - s, s - 0.566f)
        coat(look.detail, cover(band), 0.06f)
        coat(look.main, cover(abs(s - 0.5355f) - 0.008f), 0.06f)
        if (band < 0f) darken(0.10f * abs(sin(x * 700f)))
    }

    // ---------------------------------------------------------------- ropa

    /** Pliegues pintados: crestas claras y valles fríos que siguen un ruido estirado. */
    private fun folds(x: Float, y: Float, strength: Float) {
        val warp = noise(x * 7f + 11f, y * 5f + number) * 2.4f
        val n = noise(x * 13f + warp, y * 6.5f - warp * 1.3f)
        val valley = MathUtils.clamp((0.44f - n) * 4f, 0f, 1f)
        val ridge = MathUtils.clamp((n - 0.62f) * 4f, 0f, 1f)
        darken(valley * strength)
        coat(Color.WHITE, ridge * strength * 0.40f, ink.a)
        // Trama fina de la tela.
        val weave = hash((x * 900f).toInt() + 500, (y * 900f).toInt() + 500)
        darken(0.035f * weave)
    }

    private fun stitches(d: Float, run: Float) {
        val dash = run * 70f
        if (dash - MathUtils.floor(dash) < 0.62f) coat(Palette.IVORY, 0.55f * cover(abs(d) - 0.0011f, 0.0018f), 0.05f)
    }

    private fun torso(a: Float, b: Float) {
        val x = (a - 0.5f) * 0.98f
        val y = TORSO_TOP - b * TORSO_SPAN
        val m = abs(x)
        val back = m > 0.245f
        val bx = if (x > 0f) x - 0.49f else x + 0.49f
        when (look.top) {
            Top.SPORT_TOP -> {
                fill(look.skin, 0.15f)
                coat(skinDark, 0.30f * cover(m - 0.003f, 0.020f) * cover(max(y - 0.20f, -y), 0.04f), 0.12f)
                coat(skinDark, 0.75f * cover(sqrt(x * x + (y - 0.085f).let { it * it }) - 0.0045f, 0.004f), 0.10f)
                coat(skinDark, 0.18f * cover(abs(m - 0.066f - (y - 0.1f) * 0.15f) - 0.004f, 0.018f) * cover(max(y - 0.20f, 0.01f - y), 0.03f), 0.12f)
                // Escote curvo y tirantes; espalda de nadadora.
                val scoop = if (back) 0.40f + 2.2f * bx * bx else 0.425f + 5.5f * (m * m).coerceAtMost(0.0042f) * 1.8f
                val arm = if (back) 9f else 0.45f + 0.9f * (0.17f - m).coerceAtLeast(0f)
                val cup = max(0.225f - y, y - min(scoop, arm))
                val strap = if (back) abs(abs(bx) - 0.030f - (y - 0.40f).coerceAtLeast(0f) * 0.42f) - 0.017f else abs(m - 0.082f) - 0.017f
                val cloth = max(cover(cup), cover(max(strap, max(y - 0.62f, 0.38f - y))))
                coat(look.main, cloth, 0.10f)
                if (cloth > 0.5f) {
                    folds(x, y, 0.13f)
                    coat(look.accent, cover(abs(cup) - 0.0050f), 0.10f)
                    // Panel lateral y emblema.
                    coat(look.accent, cover(abs(m - 0.205f) - 0.022f) * cover(cup), 0.10f)
                    if (!back) emblem(x, y - 0.335f, 0.020f, look.detail)
                }
                val band = max(0.205f - y, y - 0.236f)
                coat(look.accent, cover(band), 0.10f)
                if (band < 0f) darken(0.10f * abs(sin(x * 520f)))
            }
            Top.TEE -> {
                fill(look.main, 0.05f)
                // Bloque de color en los hombros y paneles laterales.
                coat(look.accent, cover(0.405f - y + 0.25f * (0.10f - min(m, 0.10f)), 0.003f), 0.05f)
                coat(look.detail, cover(abs(m - 0.245f) - 0.020f) * cover(y - 0.36f), 0.05f)
                folds(x, y, 0.20f)
                if (back) digits(bx, y - 0.24f, 0.070f) else {
                    emblem(x, y - 0.255f, 0.062f, look.accent)
                    bars(x, y - 0.150f)
                }
                coat(look.accent, cover(max(y + 0.080f, -0.2f - y)), 0.05f)
                stitches(y + 0.072f, x)
                stitches(m - 0.215f, y)
                coat(look.detail, cover(0.482f - y), 0.05f)
                if (y > 0.482f) darken(0.12f * abs(sin(x * 420f)))
            }
            Top.HOODIE -> {
                fill(look.main, 0.05f)
                // Franja en pecho y costura central.
                val sash = y - 0.30f - x * 0.0f
                coat(look.accent, cover(abs(sash) - 0.034f), 0.05f)
                coat(look.detail, cover(abs(sash) - 0.007f), 0.05f)
                folds(x, y, 0.22f)
                if (back) digits(bx, y - 0.165f, 0.058f) else {
                    // Bolsillo canguro con bocas en diagonal.
                    val pocket = max(max(y - 0.165f, 0.020f - y), m - 0.118f + (y - 0.05f).coerceAtLeast(0f) * 0.42f)
                    if (pocket < 0f) coat(look.accent, 0.34f, 0.05f)
                    coat(Palette.INK, 0.45f * cover(abs(pocket) - 0.0018f), 0.05f)
                    stitches(pocket + 0.008f, x + y)
                    emblem(x - 0.075f, y - 0.395f, 0.022f, look.detail)
                }
                // Sisa ribeteada: la sudadera no tiene mangas.
                coat(look.accent, cover(max(abs(m - 0.245f) - 0.055f, 0.385f - y)), 0.05f)
                stitches(max(abs(m - 0.245f) - 0.066f, 0.374f - y), y + x)
                val hem = y + 0.020f
                coat(look.accent, cover(hem), 0.05f)
                if (hem < 0f) darken(0.16f * abs(sin(x * 330f)))
                coat(look.accent, cover(0.470f - y), 0.05f)
            }
        }
        // Cuello siempre de piel.
        if (y > 0.500f) coat(look.skin, cover(0.505f - y), 0.12f)
    }

    /** Emblema callejero: rombo partido con barra diagonal. */
    private fun emblem(x: Float, y: Float, r: Float, color: Color) {
        val d = abs(x) * 0.92f + abs(y)
        coat(color, cover(d - r), 0.08f)
        coat(look.main, cover(abs(d - r * 0.66f) - r * 0.09f), 0.08f)
        coat(if (color === look.detail) look.main else look.detail, cover(max(abs(x * 0.8f - y) - r * 0.16f, d - r * 0.50f)), 0.08f)
    }

    private fun bars(x: Float, y: Float) {
        for (i in 0..2) {
            val w = 0.062f - 0.017f * i
            coat(if (i == 1) look.detail else look.accent, cover(max(abs(x) - w, abs(y + i * 0.022f) - 0.0065f)), 0.08f)
        }
    }

    /** Dorsal de dos cifras con trazo recto y sombra desplazada. */
    private fun digits(x: Float, y: Float, h: Float) {
        for (pass in 0..1) {
            val shift = if (pass == 0) 0.008f else 0f
            var d = 1f
            val pair = intArrayOf(number / 10, number % 10)
            for (i in 0..1) if (i == 1 || pair[0] > 0) {
                val cx = if (pair[0] > 0) (i - 0.5f) * h * 1.55f else 0f
                d = min(d, digit(pair[i], x - cx - shift, y + shift, h))
            }
            coat(if (pass == 0) Palette.INK else look.accent, cover(d - h * 0.19f), 0.08f)
        }
    }

    private fun digit(n: Int, x: Float, y: Float, h: Float): Float {
        val w = h * 0.46f
        var d = 1f
        val mask = SEGMENTS[n]
        if (mask and 1 != 0) d = min(d, segment(x, y, -w, h, w, h))
        if (mask and 2 != 0) d = min(d, segment(x, y, w, h, w, 0f))
        if (mask and 4 != 0) d = min(d, segment(x, y, w, 0f, w, -h))
        if (mask and 8 != 0) d = min(d, segment(x, y, -w, -h, w, -h))
        if (mask and 16 != 0) d = min(d, segment(x, y, -w, 0f, -w, -h))
        if (mask and 32 != 0) d = min(d, segment(x, y, -w, h, -w, 0f))
        if (mask and 64 != 0) d = min(d, segment(x, y, -w, 0f, w, 0f))
        return d
    }

    private fun sleeve(a: Float, b: Float) {
        val x = (a - 0.5f) * 0.58f
        val s = b * 0.29f
        fill(look.main, 0.05f)
        coat(look.accent, cover(0.085f - (0.17f - s) - 0.04f, 0.003f) * 0f + cover(s - 0.060f), 0.05f)
        folds(x + 3f, s * 1.4f, 0.22f)
        coat(look.detail, cover(max(0.238f - s, s - 0.252f)), 0.05f)
        coat(look.accent, cover(0.262f - s), 0.05f)
        stitches(s - 0.230f, x)
    }

    private fun hips(a: Float, b: Float) {
        val x = (a - 0.5f) * 0.92f
        val y = b * 0.26f
        fill(look.accent, 0.05f)
        folds(x + 7f, y, 0.20f)
        coat(look.main, cover(abs(abs(x) - 0.23f) - 0.030f), 0.05f)
        coat(look.detail, cover(y - 0.050f), 0.05f)
        if (y < 0.050f) darken(0.16f * abs(sin(x * 300f)))
        for (side in -1..1 step 2) coat(Palette.IVORY, cover(segment(x, y, side * 0.010f, 0.040f, side * 0.026f, 0.115f) - 0.0032f), 0.15f)
        coat(Palette.INK, 0.35f * cover(abs(x) - 0.0014f) * cover(0.12f - y), 0.05f)
    }

    private fun short(a: Float, b: Float) {
        val x = (a - 0.5f) * 0.84f
        val s = b
        fill(look.accent, 0.05f)
        folds(x + 13f, s * 0.42f, 0.24f)
        // Panel lateral con galones: a ambos lados para servir a las dos piernas.
        val panel = abs(abs(x) - 0.21f) - 0.050f * (0.55f + 0.45f * s)
        coat(look.main, cover(panel), 0.05f)
        val k = s * 7f - abs(abs(x) - 0.21f) * 12f
        coat(look.detail, cover(panel + 0.006f) * cover(abs(k - MathUtils.floor(k) - 0.5f) - 0.16f, 0.04f), 0.05f)
        stitches(panel - 0.006f, s * 0.4f)
        coat(look.detail, cover((0.915f - s) * 0.42f), 0.05f)
        stitches((s - 0.885f) * 0.42f, x)
    }

    private fun leg(a: Float, b: Float) {
        val s = CharacterAtlas.LEG_START + b * CharacterAtlas.LEG_SPAN
        val x = (a - 0.5f) * 0.42f
        if (look.bottom == Bottom.SHORTS) {
            fill(look.skin, 0.15f)
            // Rótula, tibia y gemelo.
            coat(skinDark, 0.32f * cover(abs(sqrt(x * x + (s - 0.455f).let { it * it }) - 0.036f) - 0.003f, 0.016f), 0.12f)
            coat(skinDark, 0.22f * cover(abs(abs(x) - 0.12f) - 0.004f, 0.022f) * cover(abs(s - 0.62f) - 0.08f, 0.05f), 0.12f)
            val sock = 0.735f - s
            coat(Palette.IVORY, cover(sock), 0.05f)
            coat(look.main, cover(abs(s - 0.763f) - 0.0085f), 0.05f)
            coat(look.accent, cover(abs(s - 0.788f) - 0.0085f), 0.05f)
            if (sock < 0f) darken(0.10f * abs(sin(x * 330f)))
        } else {
            fill(look.accent, 0.05f)
            folds(x + 17f, s, 0.24f)
            // Arrugas que se acumulan en rodilla y tobillo.
            val bunch = cover(abs(s - 0.47f) - 0.05f, 0.05f) + cover(0.73f - s, 0.06f)
            darken(0.16f * bunch * MathUtils.clamp(sin(s * 190f + x * 30f + noise(x * 20f, s * 9f) * 5f), 0f, 1f))
            val stripe = abs(abs(x) - 0.105f)
            coat(look.main, cover(stripe - 0.017f), 0.05f)
            coat(look.detail, cover(stripe - 0.0045f), 0.05f)
            coat(Palette.INK, 0.30f * cover(segment(abs(x), s, 0.055f, 0.03f, 0.085f, 0.13f) - 0.0016f), 0.05f)
            val cuff = 0.835f - s
            coat(look.detail, cover(cuff), 0.05f)
            if (cuff < 0f) darken(0.16f * abs(sin(x * 360f)))
            coat(look.skin, cover(0.880f - s), 0.12f)
        }
    }

    // ---------------------------------------------------------------- calzado y cabeza

    /** [a] = 0.5 mira a la suela y 0/1 al empeine; [b] va del talón a la puntera. */
    private fun shoe(a: Float, b: Float) {
        val top = abs(a - 0.5f) * 2f
        val z = b
        fill(look.main, 0.55f)
        // Puntera, talonera y franjas laterales.
        coat(look.detail, cover((0.76f - z + 0.10f * top) * 0.33f), 0.70f)
        coat(look.accent, cover((z - 0.16f - 0.08f * top) * 0.33f), 0.60f)
        val sweep = z - 0.30f - 0.55f * (top - 0.42f)
        for (i in 0..1) coat(if (i == 0) look.accent else look.detail, cover(max(abs(sweep - i * 0.13f) * 0.33f - 0.0125f, (abs(top - 0.52f) - 0.24f) * 0.2f)), 0.75f)
        // Empeine con cordones cruzados.
        val tongue = max((0.80f - top) * 0.2f, (abs(z - 0.55f) - 0.23f) * 0.33f)
        coat(Palette.INK, 0.72f * cover(tongue), 0.15f)
        val lace = z * 13f
        coat(Palette.IVORY, cover(tongue - 0.004f) * cover((abs(lace - MathUtils.floor(lace) - 0.5f) - 0.24f) * 0.025f), 0.25f)
        coat(Palette.INK, 0.35f * cover(abs((0.76f - z + 0.10f * top) * 0.33f) - 0.0014f), 0.2f)
        darken(0.18f * MathUtils.clamp(1f - top * 3.2f, 0f, 1f))
    }

    private fun hair(a: Float, b: Float) {
        // Mechones a lo largo y franja de brillo.
        val strand = noise(a * 46f, b * 2.2f + 3f) * 0.6f + noise(a * 96f + 9f, b * 3f) * 0.4f
        fill(look.hairColor, 0.60f)
        coat(hairDark, MathUtils.clamp((0.46f - strand) * 4f, 0f, 1f) * 0.75f, 0.35f)
        coat(hairLight, MathUtils.clamp((strand - 0.60f) * 4.5f, 0f, 1f) * 0.55f, 0.80f)
        if (look.hair == HairStyle.AFRO) {
            val curl = noise(a * 34f + 5f, b * 26f) * 0.6f + noise(a * 70f, b * 54f + 7f) * 0.4f
            fill(look.hairColor, 0.10f)
            coat(hairDark, MathUtils.clamp((0.50f - curl) * 4f, 0f, 1f) * 0.8f, 0.05f)
            coat(hairLight, MathUtils.clamp((curl - 0.58f) * 4f, 0f, 1f) * 0.42f, 0.12f)
        } else if (look.hair == HairStyle.BRAIDS) {
            // Trenza: espiga diagonal repetida.
            val k = b * 9f + abs(a * 4f - MathUtils.floor(a * 4f) - 0.5f) * 1.6f
            val f = abs(k - MathUtils.floor(k) - 0.5f) * 2f
            coat(hairDark, MathUtils.clamp((0.34f - f) * 5f, 0f, 1f), 0.2f)
            coat(hairLight, MathUtils.clamp((f - 0.72f) * 4f, 0f, 1f) * 0.45f, 0.8f)
        }
    }

    /** Gorra o bandana. */
    private fun hat(a: Float, b: Float) {
        fill(look.accent, 0.08f)
        if (look.hair == HairStyle.CAP) {
            val panel = a * 6f
            val seam = abs(panel - MathUtils.floor(panel) - 0.5f)
            coat(Palette.INK, 0.30f * cover((0.485f - seam) * 0.10f), 0.05f)
            folds(a * 0.6f + 21f, b * 0.2f, 0.10f)
            val x = (a - 0.5f) * 0.60f
            // Emblema visible con la visera atrás: en la frente queda el cierre y encima el parche.
            coat(look.detail, cover(max(abs(x) - 0.052f, abs(b - 0.24f) * 0.16f - 0.022f)), 0.10f)
            coat(look.main, cover(abs(x) * 0.9f + abs(b - 0.24f) * 0.16f - 0.020f), 0.10f)
        } else {
            // Estampado de lunares y rombos.
            val u = a * 13f
            val v = b * 8f
            val i = MathUtils.floor(v)
            val fx = u + 0.5f * (i % 2) - MathUtils.floor(u + 0.5f * (i % 2)) - 0.5f
            val fy = v - i - 0.5f
            coat(Palette.IVORY, cover((sqrt(fx * fx + fy * fy) - 0.17f) * 0.04f), 0.08f)
            coat(look.main, cover((abs(fx) + abs(fy) - 0.085f) * 0.04f), 0.08f)
            folds(a * 0.6f + 23f, b * 0.2f, 0.16f)
            coat(look.main, cover((b - 0.06f) * 0.16f), 0.08f)
        }
    }

    private fun solid(a: Float, b: Float) {
        val i = (a * 3.999f).toInt() + (b * 3.999f).toInt() * 4
        when (i) {
            CharacterAtlas.IVORY -> fill(Palette.IVORY, 0.30f)
            CharacterAtlas.INK -> fill(Palette.INK, 0.30f)
            CharacterAtlas.MAIN -> fill(look.main, 0.08f)
            CharacterAtlas.ACCENT -> fill(look.accent, 0.08f)
            CharacterAtlas.DETAIL -> fill(look.detail, 0.08f)
            CharacterAtlas.SKIN -> fill(look.skin, 0.14f)
            CharacterAtlas.HAIR_COLOR -> fill(look.hairColor, 0.45f)
            CharacterAtlas.SHADE -> fill(tint.set(look.skin).lerp(skinDark, 0.5f), 0.10f)
            else -> fill(tint.set(Palette.IVORY).lerp(look.accent, 0.25f), 0.45f)
        }
    }

    private companion object {
        /** Segmentos encendidos de cada cifra: arriba, derecha alta, derecha baja, abajo, izquierda baja, izquierda alta, centro. */
        val SEGMENTS = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)
    }
}
