package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.render.CharacterAtlas.HEAD_SPAN
import com.jb.hoops3v3.render.CharacterAtlas.HEAD_TOP
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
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
    val HEAD = AtlasRegion(0, 0, 320, 192)
    val HAIR = AtlasRegion(320, 0, 128, 96)
    val HAND = AtlasRegion(448, 0, 64, 64)
    val SOLID = AtlasRegion(448, 64, 64, 64)
    val SHOE = AtlasRegion(320, 96, 128, 96)
    val TORSO = AtlasRegion(0, 192, 320, 192)
    val ARM = AtlasRegion(320, 192, 96, 192)
    val SLEEVE = AtlasRegion(416, 192, 96, 96)
    val HIPS = AtlasRegion(416, 288, 96, 96)
    val LEG = AtlasRegion(0, 384, 256, 128, along = true)
    val SHORT = AtlasRegion(256, 384, 128, 128)
    val HAT = AtlasRegion(384, 384, 128, 128)

    /** Alturas que cubre cada zona, en metros. */
    const val HEAD_TOP = 0.255f
    const val HEAD_SPAN = 0.277f
    const val ARM_START = -0.06f
    const val ARM_SPAN = 0.70f
    const val LEG_START = -0.08f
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

    /** El hombro es casi horizontal: recibe tres veces más textura que el resto del tronco para que los tirantes salgan nítidos. */
    private val TORSO_HEIGHTS = floatArrayOf(0.62f, 0.515f, 0.435f, -0.14f)
    private val TORSO_LENGTHS = floatArrayOf(0f, 0.05f, 0.36f, 1f)

    /** Avance 0..1 por la zona del tronco a la altura [y], de cuello a cadera, y su inversa. */
    fun torsoLength(y: Float) = remap(y, TORSO_HEIGHTS, TORSO_LENGTHS, -1f)
    fun torsoHeight(length: Float) = remap(length, TORSO_LENGTHS, TORSO_HEIGHTS, 1f)

    private fun remap(x: Float, from: FloatArray, to: FloatArray, sign: Float): Float {
        var i = 0
        while (i < from.size - 2 && (x - from[i + 1]) * sign > 0f) i++
        return MathUtils.lerp(to[i], to[i + 1], MathUtils.clamp((x - from[i]) / (from[i + 1] - from[i]), 0f, 1f))
    }

    fun paint(look: StreetLook, number: Int, side: Int = SIZE): Pixmap =
        PixelPainter.paint(side, side, Pixmap.Format.RGBA8888) { CharacterPainter(look, number) }
}

/**
 * Pinta piel, rostro, pelo, ropa y zapatillas con colores planos y bordes nítidos: sin ruido, trama ni manchas.
 * El alfa guarda el brillo de cada material. Dentro de cada zona se trabaja en metros sobre el propio cuerpo.
 */
private class CharacterPainter(private val look: StreetLook, private val number: Int) : PixelPainter() {
    private val female = look.gender == Gender.FEMALE
    private val form = BodyForm(female)
    private val skinDark = Color(look.skin).mul(0.80f, 0.70f, 0.72f, 1f)
    private val skinWarm = Color(look.skin).lerp(Color.valueOf("FF7A5C"), 0.28f)
    private val lips = Color(look.skin).lerp(Color.valueOf(if (female) "D0425A" else "9A4A44"), if (female) 0.58f else 0.38f)
    private val hairLight = Color(look.hairColor).lerp(Color.WHITE, 0.20f)
    private val hairDark = Color(look.hairColor).mul(0.72f, 0.70f, 0.78f, 1f)
    private val brow = if (look.hairColor.r > 0.6f) Color(look.hairColor).mul(0.62f, 0.60f, 0.62f, 1f) else look.hairColor
    private val line = Color(look.hairColor).lerp(Palette.INK, 0.55f).also { if (look.hairColor.r > 0.6f) it.set(0.25f, 0.18f, 0.22f, 1f) }
    private val iris = Color.valueOf(arrayOf("7A4A2C", "9A6A30", "4F8A66", "6A3E28", "4678A0")[number % 5])
    private val mainShade = Color(look.main).mul(0.84f, 0.84f, 0.90f, 1f)
    private val accentShade = Color(look.accent).mul(0.84f, 0.84f, 0.90f, 1f)
    private val tint = Color()
    private val spot = Vector3()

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
    private fun cover(d: Float, soft: Float = EDGE) = MathUtils.clamp(0.5f - d / soft, 0f, 1f)

    private fun fill(color: Color, gloss: Float) {
        ink.set(color).a = gloss
    }

    private fun coat(color: Color, amount: Float, gloss: Float) {
        if (amount <= 0f) return
        val a = ink.a + (gloss - ink.a) * amount
        mix(color, amount)
        ink.a = a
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
        val x = BodyForm.faceX(turn)
        val y = HEAD_TOP - b * HEAD_SPAN
        val m = abs(x)
        fill(look.skin, 0.14f)
        coat(skinWarm, 0.45f * (1f - smooth(0.006f, 0.030f, sqrt((m - 0.050f).let { it * it } + (y - 0.080f).let { it * it }))), 0.14f)
        // Barba perfilada en algunos.
        if (!female) {
            val mouth = cover(max(m - 0.021f, abs(y - 0.050f) - 0.009f), 0.005f)
            if (look.hair == HairStyle.AFRO || look.hair == HairStyle.BANDANA) {
                // Corrida de patilla a patilla.
                val edge = 0.034f + 0.055f * smooth(0.045f, 0.105f, m)
                coat(look.hairColor, 0.82f * cover(y - edge, 0.004f) * cover(m - 0.125f, 0.006f) * (1f - mouth), 0.06f)
                coat(look.hairColor, 0.82f * cover(max(m - 0.026f, abs(y - 0.0635f + 6f * x * x) - 0.0028f), 0.003f), 0.06f)
            } else if (look.hair == HairStyle.CAP) {
                coat(look.hairColor, 0.82f * cover(max(m - 0.017f + 0.2f * (0.03f - y).coerceAtLeast(0f), y - 0.034f), 0.004f), 0.06f)
            }
        }
        eye(x, y)
        // Nariz: solo la sombra bajo la punta.
        coat(skinDark, 0.75f * cover(max(m - 0.0125f, abs(y - 0.0705f + m * 0.18f) - 0.0020f), 0.003f), 0.10f)
        // Boca con media sonrisa.
        val smile = 0.0490f + 9f * x * x + x * 0.05f
        val width = if (female) 0.0205f else 0.0235f
        coat(lips, cover(max(m - width, abs(y - smile) - (if (female) 0.0064f else 0.0050f) * (1f - m / width * 0.75f))), 0.26f)
        coat(line, 0.80f * cover(max(m - width * 1.06f, abs(y - smile) - 0.0010f), 0.0022f), 0.1f)
        // Pelo pintado bajo la malla: si el casco deja ver algo, es pelo y no piel.
        val root = form.hairline(turn)
        if (look.hair == HairStyle.FADE) {
            val side = smooth(root - 0.004f, root + 0.075f, y) * smooth(0.066f, 0.078f, m)
            coat(look.hairColor, max(side, cover(0.186f - y, 0.003f)), 0.12f)
        } else coat(look.hairColor, cover(root + 0.002f - y, 0.003f), 0.12f)
    }

    /** Ojo de dibujo: almendra grande, iris de color, pupila y dos brillos. */
    private fun eye(x: Float, y: Float) {
        val ex = abs(x) - 0.0340f
        val ey = y - 0.1175f
        val rx = if (female) 0.0215f else 0.0200f
        val ry = if (female) 0.0160f else 0.0130f
        // El borde externo sube un poco.
        val tilt = ey - ex * 0.14f
        val e = (sqrt((ex / rx).let { it * it } + (tilt / ry).let { it * it }) - 1f) * ry
        val seen = cover(e)
        coat(EYE_WHITE, seen, 0.10f)
        val ix = abs(x) - 0.0325f
        val i = sqrt(ix * ix + ey * ey)
        coat(line, seen * cover(i - 0.0115f), 0.1f)
        coat(iris, seen * cover(i - 0.0098f), 0.1f)
        coat(line, seen * cover(i - 0.0054f), 0.1f)
        // El brillo cae del mismo lado en los dos ojos: es una sola luz.
        val gx = (if (x < 0f) -ix else ix) - 0.0038f
        coat(Color.WHITE, seen * cover(sqrt(gx * gx + (ey - 0.0046f).let { it * it }) - 0.0034f), 0.1f)
        coat(Color.WHITE, 0.7f * seen * cover(sqrt((gx + 0.0070f).let { it * it } + (ey + 0.0046f).let { it * it }) - 0.0016f), 0.1f)
        // Párpado superior.
        if (tilt > -0.001f) coat(line, cover(abs(e) - if (female) 0.0024f else 0.0019f), 0.1f)
        if (female) coat(line, cover(segment(ex, ey, rx * 0.82f, 0.0085f, rx + 0.0075f, 0.0155f) - 0.0017f), 0.1f)
        // Ceja gruesa y expresiva.
        val arch = 0.0275f + (if (female) 0.0025f else 0f) + 0.12f * ex - 9f * ex * ex
        val thick = (if (female) 0.0024f else 0.0042f) * (1f - MathUtils.clamp((ex + 0.01f) / 0.05f, 0f, 0.65f))
        coat(brow, cover(max(abs(ex - 0.001f) - 0.0215f, abs(ey - arch) - thick)), 0.08f)
    }

    private fun hand(a: Float, b: Float) {
        fill(look.skin, 0.12f)
        coat(skinWarm, 0.35f * smooth(0.55f, 0.95f, b), 0.12f)
    }

    private fun arm(a: Float, b: Float) {
        val s = CharacterAtlas.ARM_START + b * CharacterAtlas.ARM_SPAN
        val x = (a - 0.5f) * 0.34f
        if (look.top == Top.HOODIE) {
            // Manga larga con franja al hombro y puño.
            fill(look.main, 0.05f)
            coat(look.accent, cover(abs(abs(x) - 0.085f) - 0.016f), 0.05f)
            coat(look.accent, cover(0.556f - s), 0.05f)
            coat(look.skin, cover(0.593f - s), 0.12f)
            return
        }
        fill(look.skin, 0.15f)
        if (number % 3 == 1 && look.top != Top.TEE) {
            // Tatuaje geométrico: banda de triángulos entre dos filetes.
            val k = (x + 0.17f) / 0.0425f
            val f = abs(k - MathUtils.floor(k) - 0.5f) * 2f
            val band = max(abs(s - 0.205f) - 0.018f, (s - 0.189f) - 0.034f * f)
            coat(TATTOO, 0.70f * max(cover(band), max(cover(abs(s - 0.177f) - 0.0026f), cover(abs(s - 0.233f) - 0.0026f))), 0.12f)
        }
        // Muñequera.
        coat(look.accent, cover(max(0.508f - s, s - 0.562f)), 0.05f)
        coat(look.detail, cover(abs(s - 0.535f) - 0.007f), 0.05f)
    }

    // ---------------------------------------------------------------- ropa

    private fun torso(a: Float, b: Float) {
        val y = CharacterAtlas.torsoHeight(b)
        form.mesh(a, y, spot)
        val x = spot.x
        val m = abs(x)
        val back = spot.z < 0f
        // Costado: 0 en el centro del pecho o la espalda y 1 en la costura lateral.
        val flank = m / form.width(y)
        // Sobre el hombro cada píxel abarca más tela: borde más ancho o saldría en escalera.
        val soft = EDGE + 0.007f * smooth(0.43f, 0.46f, y)
        when (look.top) {
            Top.SPORT_TOP -> {
                fill(look.skin, 0.15f)
                // Escote redondo y tirantes; espalda de nadadora.
                val neck = if (back) 0.455f - 0.10f * smooth(0.02f, 0.08f, m) else 0.388f + 11f * min(m * m, 0.0052f)
                val strap = max(abs(m - (if (back) 0.052f else 0.080f)) - 0.018f - 0.055f * (1f - smooth(0.365f, 0.440f, y)), y - 0.52f)
                val hole = m - (0.146f - 0.030f * smooth(0.36f, 0.42f, y)) + if (y < 0.355f) -1f else 0f
                val body = max(y - neck, hole)
                val cloth = max(0.222f - y, if (y > 0.38f) max(min(body, strap), hole) else body)
                coat(look.main, cover(cloth, soft), 0.10f)
                coat(look.accent, cover(max(cloth, max(abs(y - neck) - 0.007f, m - 0.075f))), 0.10f)
                coat(look.accent, cover(max(0.222f - y, y - 0.254f)), 0.10f)
                coat(look.accent, cover(max(cloth, 0.86f * 0.15f - flank * 0.15f)) * cover(y - 0.355f), 0.10f)
                if (!back) digits(x, y - 0.318f, 0.026f, look.accent, null)
            }
            Top.JERSEY -> {
                fill(look.main, 0.10f)
                // Laterales a contraste y bajo ribeteado.
                val side = 0.80f + 0.06f * smooth(0.0f, 0.3f, y)
                coat(look.accent, cover((side - flank) * 0.17f), 0.10f)
                coat(look.detail, cover(abs((side - flank) * 0.17f) - 0.0045f), 0.10f)
                coat(look.accent, cover(y + 0.083f), 0.10f)
                if (back) digits(-x, y - 0.235f, 0.082f, look.accent, look.detail) else {
                    digits(x, y - 0.205f, 0.050f, look.accent, look.detail)
                    // Palabra del pecho resumida en una banda en arco.
                    coat(look.accent, cover(max(abs(y - 0.318f + 1.6f * x * x) - 0.0125f, m - 0.098f)), 0.10f)
                }
                // Cuello en pico suave y sisas.
                val neck = if (back) 0.462f + 0.35f * m else 0.405f + 0.9f * m
                val hole = m - (0.166f - 0.044f * smooth(0.37f, 0.43f, y) - 0.012f * smooth(0.43f, 0.47f, y))
                val skin = min(-(y - neck).let { if (m < 0.105f) it else -1f }, if (y > 0.345f) -hole else 1f)
                coat(look.accent, cover(skin - 0.011f, soft), 0.10f)
                coat(look.skin, cover(skin, soft), 0.15f)
                if (y > 0.507f) coat(look.skin, 1f, 0.15f)
            }
            Top.TEE -> {
                fill(look.main, 0.05f)
                // Canesú y bajo a contraste.
                coat(look.accent, cover(0.388f + 0.10f * (0.10f - min(m, 0.10f)) - y), 0.05f)
                coat(look.detail, cover(abs(0.380f + 0.10f * (0.10f - min(m, 0.10f)) - y) - 0.0055f), 0.05f)
                coat(look.accent, cover(y + 0.094f), 0.05f)
                if (back) digits(-x, y - 0.225f, 0.080f, look.accent, look.detail) else digits(x, y - 0.255f, 0.062f, look.accent, look.detail)
                coat(look.detail, cover(0.478f - y), 0.05f)
                coat(look.skin, cover(0.503f - y), 0.15f)
            }
            Top.HOODIE -> {
                fill(look.main, 0.05f)
                // Franja ancha en el pecho.
                coat(look.accent, cover(abs(y - 0.300f) - 0.040f), 0.05f)
                coat(look.detail, cover(abs(abs(y - 0.300f) - 0.050f) - 0.0055f), 0.05f)
                if (back) digits(-x, y - 0.140f, 0.066f, look.accent, null) else {
                    // Bolsillo canguro con las bocas en diagonal.
                    val pocket = max(max(y - 0.170f, 0.005f - y), m - 0.120f + (y - 0.05f).coerceAtLeast(0f) * 0.45f)
                    coat(mainShade, cover(pocket), 0.05f)
                    digits(x, y - 0.300f, 0.024f, look.main, null)
                }
                coat(look.accent, cover(y + 0.045f), 0.05f)
                coat(look.accent, cover(0.462f - y), 0.05f)
                coat(look.skin, cover(0.510f - y), 0.15f)
            }
        }
    }

    /** Dorsal: cifras de trazo grueso con filete exterior opcional. */
    private fun digits(x: Float, y: Float, h: Float, color: Color, rim: Color?) {
        if (abs(y) > h * 1.5f) return
        val pair = number >= 10
        var d = 1f
        for (i in 0..1) {
            if (i == 0 && !pair) continue
            val cx = if (pair) (i - 0.5f) * h * 1.62f else 0f
            d = min(d, digit(if (i == 0) number / 10 else number % 10, (x - cx) / h, y / h))
        }
        d *= h
        if (rim != null) coat(rim, cover(d - h * 0.31f), 0.08f)
        coat(color, cover(d - h * 0.21f), 0.08f)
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

    private fun sleeve(a: Float, b: Float) {
        val s = b * 0.24f - 0.060f
        fill(look.accent, 0.05f)
        coat(look.detail, cover(max(0.135f - s, s - 0.150f)), 0.05f)
        coat(look.main, cover(0.150f - s), 0.05f)
    }

    private fun hips(a: Float, b: Float) {
        val angle = (a - 0.5f) * MathUtils.PI2
        val y = 0.085f - b * 0.26f
        val x = MathUtils.sin(angle) * 0.18f
        fill(look.accent, 0.05f)
        coat(sideColor, cover((0.90f - abs(MathUtils.sin(angle))) * 0.18f), 0.05f)
        coat(look.detail, cover(0.040f - y), 0.05f)
        if (MathUtils.cos(angle) > 0f) for (side in -1..1 step 2) coat(Palette.IVORY, cover(segment(x, y, side * 0.008f, 0.050f, side * 0.022f, -0.020f) - 0.0034f), 0.10f)
    }

    /** Franja lateral del pantalón: el color principal, salvo que se confunda con la tela. */
    private val sideColor: Color get() = look.main

    private fun short(a: Float, b: Float) {
        val s = b * 0.473f - 0.088f
        val side = MathUtils.sin((a - 0.5f) * MathUtils.PI2)
        fill(look.accent, 0.06f)
        // Franja lateral que se abre hacia el bajo.
        val edge = 0.86f - 0.16f * smooth(0.05f, 0.38f, s)
        coat(look.main, cover((edge - side) * 0.11f), 0.06f)
        coat(look.detail, cover(abs((edge - side) * 0.11f) - 0.0035f), 0.06f)
        coat(look.detail, cover(0.350f - s), 0.06f)
        coat(look.main, cover(0.366f - s), 0.06f)
    }

    private fun leg(a: Float, b: Float) {
        val s = CharacterAtlas.LEG_START + b * CharacterAtlas.LEG_SPAN
        val side = MathUtils.sin((a - 0.5f) * MathUtils.PI2)
        if (look.bottom == Bottom.SHORTS) {
            fill(look.skin, 0.15f)
            // Calcetín blanco de caña media con dos aros.
            coat(Palette.IVORY, cover(0.700f - s), 0.05f)
            coat(sockColor, cover(abs(s - 0.727f) - 0.0085f), 0.05f)
            coat(sockColor, cover(abs(s - 0.752f) - 0.0060f), 0.05f)
        } else {
            fill(look.accent, 0.05f)
            coat(look.main, cover((0.84f - side) * 0.09f), 0.05f)
            coat(look.detail, cover(abs((0.84f - side) * 0.09f) - 0.0040f), 0.05f)
            coat(accentShade, cover(0.812f - s), 0.05f)
            coat(Palette.IVORY, cover(0.860f - s), 0.05f)
        }
    }

    private val sockColor: Color get() = if (look.main === Palette.IVORY) look.accent else look.main

    // ---------------------------------------------------------------- calzado y cabeza

    /** [a] = 0.5 mira a la suela y 0/1 al empeine; [b] va del talón a la puntera. */
    private fun shoe(a: Float, b: Float) {
        val top = abs(a - 0.5f) * 2f
        fill(look.main, 0.55f)
        // Puntera y talonera a contraste, y una franja lateral ancha.
        coat(look.accent, cover((0.20f + 0.10f * top - b) * -0.3f) * 0f + cover((b - 0.20f - 0.10f * top) * 0.3f), 0.55f)
        coat(look.accent, cover((0.80f - 0.10f * top - b) * 0.3f), 0.55f)
        val sweep = b - 0.34f - 0.50f * (top - 0.42f)
        coat(look.detail, cover(max(abs(sweep) * 0.3f - 0.0165f, (abs(top - 0.52f) - 0.25f) * 0.2f)), 0.60f)
        // Empeine con cordones.
        val tongue = max((0.80f - top) * 0.2f, (abs(b - 0.53f) - 0.20f) * 0.3f)
        coat(accentShade, cover(tongue), 0.20f)
        val lace = b * 14f
        coat(Palette.IVORY, cover(tongue - 0.003f) * cover((abs(lace - MathUtils.floor(lace) - 0.5f) - 0.26f) * 0.025f), 0.20f)
    }

    private fun hair(a: Float, b: Float) {
        fill(look.hairColor, if (look.hair == HairStyle.AFRO) 0.02f else 0.35f)
        when (look.hair) {
            HairStyle.AFRO -> Unit
            HairStyle.BRAIDS -> {
                // Trenzas pegadas: surcos limpios de delante atrás y espiga marcada.
                val row = a * 11f
                val f = abs(row - MathUtils.floor(row) - 0.5f) * 2f
                val k = b * 11f + f * 0.9f
                val g = abs(k - MathUtils.floor(k) - 0.5f) * 2f
                coat(hairLight, 0.55f * smooth(0.35f, 0.75f, g) * (1f - smooth(0.55f, 0.85f, f)), 0.35f)
                coat(hairDark, smooth(0.72f, 0.92f, f), 0.1f)
            }
            else -> {
                // Mechones anchos peinados hacia atrás.
                val f = 0.5f + 0.5f * MathUtils.sin(a * MathUtils.PI2 * 9f + 0.9f * MathUtils.sin(b * 5f))
                coat(hairLight, 0.45f * smooth(0.62f, 0.95f, f), 0.45f)
                coat(hairDark, 0.45f * (1f - smooth(0.05f, 0.30f, f)), 0.25f)
            }
        }
    }

    /** Gorra o bandana. */
    private fun hat(a: Float, b: Float) {
        fill(look.accent, 0.08f)
        val x = (a - 0.5f) * 0.60f
        if (look.hair == HairStyle.CAP) {
            // Casco con cinta y parche al frente: la visera va atrás.
            coat(look.main, cover((0.90f - b) * 0.12f), 0.08f)
            coat(look.detail, cover(max(abs(x) - 0.036f, abs(b - 0.62f) * 0.12f - 0.017f)), 0.08f)
            coat(look.accent, cover(abs(x) * 0.8f + abs(b - 0.62f) * 0.12f - 0.013f), 0.08f)
        } else {
            // Lunares ordenados y ribete.
            val u = a * 14f
            val v = b * 6f
            val i = MathUtils.floor(v)
            val shift = u + 0.5f * (i % 2)
            val fx = shift - MathUtils.floor(shift) - 0.5f
            val fy = v - i - 0.5f
            coat(look.main, cover((sqrt(fx * fx + fy * fy) - 0.20f) * 0.035f), 0.08f)
            coat(look.main, cover((0.90f - b) * 0.12f), 0.08f)
        }
    }

    private fun solid(a: Float, b: Float) {
        val i = (a * 3.999f).toInt() + (b * 3.999f).toInt() * 4
        when (i) {
            CharacterAtlas.IVORY -> fill(Palette.IVORY, 0.10f)
            CharacterAtlas.INK -> fill(Palette.INK, 0.10f)
            CharacterAtlas.MAIN -> fill(look.main, 0.08f)
            CharacterAtlas.ACCENT -> fill(look.accent, 0.08f)
            CharacterAtlas.DETAIL -> fill(look.detail, 0.08f)
            CharacterAtlas.SKIN -> fill(look.skin, 0.14f)
            CharacterAtlas.HAIR_COLOR -> fill(look.hairColor, 0.35f)
            CharacterAtlas.SHADE -> fill(tint.set(look.skin).lerp(skinDark, 0.5f), 0.10f)
            else -> fill(Color.WHITE, 0.30f)
        }
    }

    private companion object {
        /** Borde algo mayor que un píxel: nítido y sin escalones. */
        const val EDGE = 0.0034f
        val EYE_WHITE: Color = Color.valueOf("FDFBF7")
        val TATTOO: Color = Color.valueOf("2B2440")

        /** Trazos de cada cifra en -1..1; un 9 separa dos trazos. */
        val STROKES = arrayOf(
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
