package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.entities.HairChain
import com.jb.hoops3v3.entities.PlayerAnimator
import com.jb.hoops3v3.entities.PlayerProportions.FOREARM
import com.jb.hoops3v3.entities.PlayerProportions.SHIN
import com.jb.hoops3v3.entities.PlayerProportions.THIGH
import com.jb.hoops3v3.entities.PlayerProportions.UPPER_ARM
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player

enum class Gender { MALE, FEMALE }
enum class HairStyle { PONYTAIL, BRAIDS, AFRO, CAP, BANDANA, FADE }
enum class Top { HOODIE, TEE, SPORT_TOP }
enum class Bottom { SHORTS, JOGGERS }

/** Aspecto de un jugador callejero. */
class StreetLook(
    val gender: Gender, val hair: HairStyle, val top: Top, val bottom: Bottom,
    skin: String, hairColor: String,
    val main: Color, val accent: Color, val detail: Color
) {
    val skin: Color = Color.valueOf(skin)
    val hairColor: Color = Color.valueOf(hairColor)

    companion object {
        private val DENIM: Color = Color.valueOf("3B3A55")

        /** Equipo del usuario: blanco, coral y amarillo. */
        val HOME = listOf(
            StreetLook(Gender.MALE, HairStyle.CAP, Top.HOODIE, Bottom.SHORTS, "A8683F", "2B1B1E", Palette.IVORY, Palette.CORAL, Palette.SUN_YELLOW),
            StreetLook(Gender.FEMALE, HairStyle.PONYTAIL, Top.SPORT_TOP, Bottom.JOGGERS, "E0A37A", "5A2A22", Palette.CORAL, Palette.IVORY, Palette.SUN_YELLOW),
            StreetLook(Gender.MALE, HairStyle.AFRO, Top.TEE, Bottom.SHORTS, "6F4331", "231A20", Palette.SUN_YELLOW, Palette.IVORY, Palette.CORAL)
        )

        /** Rivales de cada cancha, con su propia mezcla de chicas y chicos. */
        fun rivals(theme: CourtTheme): List<StreetLook> {
            val a = theme.rivalMain
            val b = theme.rivalAccent
            return when (theme.scenery) {
                Scenery.PARK -> listOf(
                    StreetLook(Gender.MALE, HairStyle.BANDANA, Top.TEE, Bottom.SHORTS, "C98B62", "2A1C1C", a, b, Palette.IVORY),
                    StreetLook(Gender.FEMALE, HairStyle.BRAIDS, Top.HOODIE, Bottom.SHORTS, "7A4A35", "1F1820", b, a, Palette.IVORY),
                    StreetLook(Gender.MALE, HairStyle.FADE, Top.HOODIE, Bottom.JOGGERS, "E2AE88", "3A2620", a, b, DENIM)
                )
                Scenery.BRIDGE -> listOf(
                    StreetLook(Gender.FEMALE, HairStyle.AFRO, Top.SPORT_TOP, Bottom.SHORTS, "6B4030", "2A1B22", b, a, Palette.IVORY),
                    StreetLook(Gender.MALE, HairStyle.CAP, Top.TEE, Bottom.JOGGERS, "D49A70", "2A1C1C", a, b, DENIM),
                    StreetLook(Gender.MALE, HairStyle.BRAIDS, Top.HOODIE, Bottom.SHORTS, "8B563B", "1F1820", a, b, Palette.IVORY)
                )
                Scenery.ROOFTOP -> listOf(
                    StreetLook(Gender.MALE, HairStyle.FADE, Top.HOODIE, Bottom.JOGGERS, "8B563B", "1F1820", b, a, Palette.IVORY),
                    StreetLook(Gender.FEMALE, HairStyle.PONYTAIL, Top.TEE, Bottom.JOGGERS, "EDBE98", "C9D2E8", a, b, Palette.IVORY),
                    StreetLook(Gender.FEMALE, HairStyle.CAP, Top.SPORT_TOP, Bottom.SHORTS, "7A4A35", "231A20", a, b, Palette.IVORY)
                )
                Scenery.FINAL -> listOf(
                    StreetLook(Gender.MALE, HairStyle.AFRO, Top.HOODIE, Bottom.SHORTS, "5E3A2C", "1B1418", a, b, Palette.SUN_YELLOW),
                    StreetLook(Gender.FEMALE, HairStyle.BRAIDS, Top.SPORT_TOP, Bottom.JOGGERS, "B97950", "2B1B1E", a, b, DENIM),
                    StreetLook(Gender.MALE, HairStyle.BANDANA, Top.TEE, Bottom.SHORTS, "E2AE88", "3A2620", b, a, Palette.IVORY)
                )
            }
        }
    }
}

/** Malla facetada por piezas, una por hueso de [PlayerAnimator], con ropa urbana y pelo combinables. */
class StreetPlayerModel(private val look: StreetLook) : Disposable {
    private val female = look.gender == Gender.FEMALE
    private val animator = PlayerAnimator(if (female) 0.182f else 0.222f, if (female) 0.100f else 0.095f)
    private val models = ArrayList<Model>()
    private val parts = ArrayList<ModelInstance>()
    private val bones = ArrayList<Matrix4>()
    private val chains = ArrayList<HairChain>()

    /** Grosor de extremidades. */
    private val limb = if (female) 0.84f else 1f
    private val shade = Color(look.skin).mul(0.86f, 0.80f, 0.82f, 1f)

    init {
        attach(animator.torso) { torso() }
        attach(animator.hips) { hips() }
        attach(animator.head) { head() }
        pair(animator.upperArms) { upperArm() }
        pair(animator.forearms) { forearm() }
        pair(animator.hands) { hand() }
        pair(animator.thighs) { thigh() }
        pair(animator.shins) { shin() }
        pair(animator.feet) { shoe() }
        hairChains()
    }

    // ---------------------------------------------------------------- cuerpo

    /** Silueta desnuda del torso: V marcada en él; cintura estrecha y cadera más ancha en ella. */
    private fun bodyRings(grow: Float, from: Float): Array<Ring> {
        val shape = if (female) floatArrayOf(
            -0.04f, 0.140f, 0.104f, 0.06f, 0.116f, 0.086f, 0.15f, 0.108f, 0.082f, 0.24f, 0.126f, 0.096f,
            0.33f, 0.148f, 0.116f, 0.41f, 0.152f, 0.096f, 0.465f, 0.112f, 0.076f
        ) else floatArrayOf(
            -0.04f, 0.136f, 0.098f, 0.06f, 0.134f, 0.096f, 0.15f, 0.142f, 0.100f, 0.24f, 0.168f, 0.110f,
            0.33f, 0.196f, 0.122f, 0.41f, 0.200f, 0.114f, 0.465f, 0.142f, 0.090f
        )
        val rings = ArrayList<Ring>()
        for (i in shape.indices step 3) {
            if (shape[i] < from) continue
            rings.add(Ring(shape[i], shape[i + 1] + grow, shape[i + 2] + grow, 0.004f))
        }
        return rings.toTypedArray()
    }

    private fun FlatModel.torso() {
        lit(look.skin) {
            loft(8, Ring(0.44f, 0.074f * limb, 0.068f), Ring(0.53f, 0.056f * limb, 0.056f), Ring(0.60f, 0.052f * limb, 0.054f, 0.006f))
        }
        when (look.top) {
            Top.TEE -> {
                // Camiseta ancha que cae recta por debajo de la cintura.
                val w = if (female) 0.022f else 0.026f
                val hem = if (female) 0.168f else 0.182f
                val shirt = arrayOf(Ring(-0.13f, hem + 0.012f, 0.142f), Ring(0.04f, hem, 0.132f), *bodyRings(w, 0.20f), Ring(0.500f, 0.086f, 0.078f))
                lit(look.main) { loft(12, *shirt, square = 2.6f) }
                lit(look.accent) {
                    loft(12, Ring(-0.140f, hem + 0.015f, 0.145f), Ring(-0.105f, hem + 0.013f, 0.143f), square = 2.6f)
                    loft(8, Ring(0.490f, 0.092f, 0.084f), Ring(0.514f, 0.080f, 0.074f))
                }
                lit(look.detail) { graphic(0.150f) }
            }
            Top.HOODIE -> {
                val body = arrayOf(Ring(-0.07f, if (female) 0.150f else 0.158f, 0.124f), *bodyRings(0.020f, 0.02f), Ring(0.500f, 0.090f, 0.084f))
                lit(look.main) {
                    loft(12, *body, square = 2.5f)
                    // Capucha poligonal caída sobre la espalda.
                    loft(
                        7, Ring(0.335f, 0.070f, 0.022f, -0.150f), Ring(0.400f, 0.128f, 0.062f, -0.138f),
                        Ring(0.470f, 0.136f, 0.078f, -0.108f), Ring(0.530f, 0.104f, 0.052f, -0.088f), square = 2.3f
                    )
                    loft(8, Ring(0.462f, 0.126f, 0.116f, -0.012f), Ring(0.520f, 0.094f, 0.090f, -0.010f))
                }
                lit(look.accent) {
                    loft(12, Ring(-0.082f, if (female) 0.146f else 0.154f, 0.121f), Ring(-0.040f, if (female) 0.153f else 0.161f, 0.127f), square = 2.5f)
                    // Bolsillo canguro.
                    val z = 0.126f
                    hull(floatArrayOf(z - 0.03f, 0.100f, 0.066f, 0.015f, 0.120f), floatArrayOf(z + 0.006f, 0.098f, 0.062f, 0.018f, 0.116f))
                    loft(7, Ring(0.455f, 0.078f, 0.030f, -0.170f), Ring(0.505f, 0.074f, 0.026f, -0.150f), square = 2.3f)
                }
                lit(look.detail) {
                    for (side in SIDES) box(side * 0.040f, 0.385f, 0.132f, 0.010f, 0.120f, 0.010f)
                    graphic(0.145f, 0.27f)
                }
            }
            Top.SPORT_TOP -> {
                lit(look.skin) { loft(12, *bodyRings(0f, -1f), square = 2.5f) }
                val top = bodyRings(0.009f, 0.20f)
                lit(look.main) {
                    loft(12, Ring(0.205f, 0.124f, 0.098f, 0.004f), *top, square = 2.5f)
                    for (side in SIDES) box(side * 0.074f, 0.482f, 0f, 0.034f, 0.030f, 0.130f)
                }
                lit(look.accent) {
                    loft(12, Ring(0.196f, 0.128f, 0.101f, 0.004f), Ring(0.228f, 0.134f, 0.106f, 0.004f), square = 2.5f)
                    box(0f, 0.345f, 0.127f, 0.120f, 0.020f, 0.010f)
                }
            }
        }
    }

    /** Emblema geométrico del pecho y la espalda: dos rombos cruzados por una barra. */
    private fun FlatMesh.graphic(z: Float, y: Float = 0.30f) {
        for (side in SIDES) {
            for (k in -1..1 step 2) {
                val cx = k * 0.034f
                val inside = Vector3(cx, y, 0f)
                val a = Vector3(cx - 0.040f, y, z * side)
                val b = Vector3(cx, y - 0.044f, z * side)
                val c = Vector3(cx + 0.040f, y, z * side)
                val d = Vector3(cx, y + 0.044f, z * side)
                quadOut(a, b, c, d, inside)
            }
        }
    }

    private fun FlatModel.hips() {
        val w = if (female) 0.010f else 0f
        if (look.bottom == Bottom.SHORTS) {
            lit(look.accent) {
                loft(
                    12, Ring(-0.13f, 0.156f + w, 0.108f), Ring(-0.07f, 0.186f + w, 0.130f), Ring(0.02f, 0.164f, 0.116f),
                    Ring(0.055f, 0.142f, 0.104f), square = 2.4f
                )
            }
            lit(look.detail) { loft(12, Ring(0.036f, 0.156f, 0.113f), Ring(0.070f, 0.145f, 0.107f), square = 2.4f) }
        } else {
            lit(look.accent) {
                loft(
                    12, Ring(-0.12f, 0.142f + w, 0.100f), Ring(-0.06f, 0.168f + w, 0.122f), Ring(0.02f, 0.152f, 0.110f),
                    Ring(0.055f, 0.136f, 0.100f), square = 2.3f
                )
            }
            lit(look.detail) {
                loft(12, Ring(0.036f, 0.147f, 0.109f), Ring(0.070f, 0.138f, 0.103f), square = 2.3f)
                for (side in SIDES) box(side * 0.026f, 0.015f, 0.118f, 0.010f, 0.060f, 0.008f)
            }
        }
    }

    private fun FlatModel.upperArm() {
        val k = limb
        lit(look.skin) {
            loft(
                8, Ring(-0.050f, 0.030f * k, 0.034f * k), Ring(-0.020f, 0.060f * k, 0.064f * k), Ring(0.040f, 0.066f * k, 0.070f * k),
                Ring(0.105f, 0.053f * k, 0.057f * k), Ring(0.175f, 0.051f * k, 0.057f * k, 0.005f), Ring(0.250f, 0.042f * k, 0.046f * k),
                Ring(UPPER_ARM + 0.012f, 0.037f * k, 0.039f * k)
            )
        }
        if (look.top == Top.TEE) {
            lit(look.main) {
                loft(8, Ring(-0.062f, 0.050f, 0.056f), Ring(-0.015f, 0.080f * k, 0.090f * k), Ring(0.095f, 0.090f * k, 0.098f * k), Ring(0.215f, 0.098f * k, 0.106f * k))
            }
            lit(look.accent) { loft(8, Ring(0.195f, 0.099f * k, 0.107f * k), Ring(0.222f, 0.101f * k, 0.109f * k)) }
        } else if (look.top == Top.HOODIE) {
            lit(look.accent) { loft(8, Ring(-0.048f, 0.052f * k, 0.060f * k), Ring(-0.012f, 0.073f * k, 0.080f * k), Ring(0.018f, 0.071f * k, 0.078f * k)) }
        }
    }

    private fun FlatModel.forearm() {
        val k = limb
        lit(look.skin) {
            loft(
                8, Ring(-0.020f, 0.036f * k, 0.038f * k), Ring(0.060f, 0.045f * k, 0.046f * k), Ring(0.130f, 0.041f * k, 0.039f * k),
                Ring(0.220f, 0.031f * k, 0.028f * k), Ring(FOREARM + 0.005f, 0.028f * k, 0.023f * k)
            )
        }
        lit(look.detail) { loft(8, Ring(FOREARM - 0.085f, 0.040f * k, 0.037f * k), Ring(FOREARM - 0.030f, 0.037f * k, 0.034f * k)) }
    }

    private fun FlatModel.hand() {
        lit(look.skin) {
            loft(6, Ring(-0.012f, 0.027f, 0.020f), Ring(0.035f, 0.043f * limb, 0.020f), Ring(0.090f, 0.042f * limb, 0.016f), square = 2.6f)
            // Dedos en dos bloques: lectura limpia a distancia y la mitad de triángulos.
            for (i in 0..1) loft(4, Ring(0.080f, 0.021f * limb, 0.014f, 0f, (i - 0.5f) * 0.042f), Ring(0.165f, 0.016f * limb, 0.009f, 0.012f, (i - 0.5f) * 0.044f))
            loft(4, Ring(0.015f, 0.014f, 0.015f, 0.004f, 0.040f), Ring(0.080f, 0.010f, 0.011f, 0.014f, 0.062f))
        }
    }

    private fun FlatModel.thigh() {
        val k = if (female) 0.94f else 1f
        if (look.bottom == Bottom.SHORTS) {
            lit(look.skin) { loft(8, Ring(0.18f, 0.076f * k, 0.080f * k), Ring(0.36f, 0.062f * k, 0.066f * k), Ring(THIGH + 0.01f, 0.050f * k, 0.055f * k)) }
            val hem = if (female) 0.285f else 0.350f
            lit(look.accent) { loft(10, Ring(-0.06f, 0.090f, 0.100f), Ring(0.04f, 0.108f, 0.116f), Ring(0.20f, 0.114f, 0.122f), Ring(hem, 0.128f, 0.136f)) }
            lit(look.detail) { loft(10, Ring(hem - 0.034f, 0.1275f, 0.1355f), Ring(hem + 0.006f, 0.131f, 0.139f)) }
        } else {
            lit(look.accent) {
                loft(
                    9, Ring(-0.06f, 0.084f, 0.094f), Ring(0.04f, 0.100f * k, 0.108f * k), Ring(0.20f, 0.090f * k, 0.096f * k),
                    Ring(0.36f, 0.072f * k, 0.076f * k), Ring(THIGH + 0.015f, 0.062f * k, 0.066f * k)
                )
            }
            lit(look.main) { box(0f, 0.20f, 0f, 0.205f * k, 0.44f, 0.022f) }
        }
    }

    private fun FlatModel.shin() {
        val k = if (female) 0.90f else 1f
        if (look.bottom == Bottom.SHORTS) {
            lit(look.skin) {
                // Rótula delante y gemelo detrás.
                loft(
                    8, Ring(-0.035f, 0.050f * k, 0.054f * k, 0.004f), Ring(0.020f, 0.052f * k, 0.057f * k, 0.006f),
                    Ring(0.090f, 0.053f * k, 0.059f * k, -0.010f), Ring(0.170f, 0.058f * k, 0.066f * k, -0.018f),
                    Ring(0.280f, 0.045f * k, 0.050f * k, -0.008f), Ring(SHIN, 0.034f, 0.038f)
                )
            }
            lit(Palette.IVORY) { loft(8, Ring(SHIN - 0.175f, 0.053f, 0.057f, -0.007f), Ring(SHIN - 0.09f, 0.046f, 0.050f), Ring(SHIN, 0.045f, 0.049f)) }
            lit(look.detail) { loft(8, Ring(SHIN - 0.150f, 0.0545f, 0.0585f, -0.006f), Ring(SHIN - 0.120f, 0.052f, 0.056f, -0.005f)) }
        } else {
            lit(look.accent) {
                loft(
                    9, Ring(-0.035f, 0.060f * k, 0.064f * k, 0.002f), Ring(0.080f, 0.062f * k, 0.068f * k, -0.006f),
                    Ring(0.180f, 0.062f * k, 0.070f * k, -0.012f), Ring(0.330f, 0.050f * k, 0.055f * k, -0.004f)
                )
            }
            lit(look.main) { box(0f, 0.15f, -0.006f, 0.132f * k, 0.31f, 0.020f) }
            lit(look.detail) { loft(9, Ring(0.318f, 0.053f, 0.058f, -0.003f), Ring(0.366f, 0.047f, 0.051f)) }
            lit(look.skin) { loft(7, Ring(0.35f, 0.037f, 0.041f), Ring(SHIN, 0.034f, 0.038f)) }
        }
    }

    /** Zapatilla de caña alta a dos tonos. Secciones de talón a puntera. */
    private fun FlatModel.shoe() {
        lit(look.main) {
            hull(
                floatArrayOf(-0.098f, 0.036f, 0.030f, -0.050f, 0.062f), floatArrayOf(-0.058f, 0.048f, 0.042f, -0.050f, 0.098f),
                floatArrayOf(0.022f, 0.050f, 0.043f, -0.050f, 0.076f)
            )
        }
        lit(look.detail) {
            hull(
                floatArrayOf(0.022f, 0.050f, 0.043f, -0.050f, 0.074f), floatArrayOf(0.088f, 0.054f, 0.038f, -0.050f, 0.030f),
                floatArrayOf(0.165f, 0.055f, 0.037f, -0.050f, 0.004f), floatArrayOf(0.212f, 0.040f, 0.027f, -0.048f, -0.018f)
            )
        }
        lit(look.accent) {
            hull(floatArrayOf(0.024f, 0.023f, 0.019f, 0.050f, 0.108f), floatArrayOf(0.098f, 0.023f, 0.017f, 0.005f, 0.038f))
            hull(floatArrayOf(-0.052f, 0.0525f, 0.048f, -0.018f, 0.020f), floatArrayOf(0.070f, 0.0565f, 0.052f, -0.034f, -0.014f))
        }
        lit(Palette.IVORY) {
            hull(
                floatArrayOf(-0.112f, 0.038f, 0.042f, -0.078f, -0.042f), floatArrayOf(-0.060f, 0.052f, 0.056f, -0.080f, -0.042f),
                floatArrayOf(0.150f, 0.058f, 0.062f, -0.080f, -0.044f), floatArrayOf(0.228f, 0.038f, 0.044f, -0.068f, -0.038f)
            )
        }
    }

    // ---------------------------------------------------------------- cabeza y pelo

    private fun FlatModel.head() {
        val jaw = if (female) 0.86f else 1f
        lit(look.skin) {
            loft(
                10, Ring(-0.002f, 0.036f * jaw, 0.038f * jaw, 0.040f), Ring(0.030f, 0.064f * jaw, 0.078f * jaw, 0.022f),
                Ring(0.080f, 0.084f * jaw, 0.099f, 0.008f), Ring(0.145f, 0.090f, 0.108f), Ring(0.205f, 0.084f, 0.102f, -0.004f),
                Ring(0.250f, 0.052f, 0.066f, -0.008f), square = 2.3f
            )
            hull(floatArrayOf(0.092f, 0.012f, 0.007f, 0.088f, 0.132f), floatArrayOf(0.126f, 0.012f, 0.006f, 0.090f, 0.106f))
            for (side in SIDES) loft(5, Ring(0.095f, 0.008f, 0.014f, -0.006f, side * 0.089f), Ring(0.140f, 0.012f, 0.020f, -0.008f, side * 0.093f))
        }
        lit(Palette.IVORY) {
            for (side in SIDES) box(side * 0.036f, 0.130f, 0.1045f, 0.030f, 0.022f, 0.008f)
        }
        lit(Palette.INK) {
            for (side in SIDES) box(side * 0.033f, 0.129f, 0.1075f, 0.015f, 0.021f, 0.008f)
        }
        lit(look.hairColor) {
            for (side in SIDES) box(side * 0.037f, 0.158f, 0.105f, 0.040f, 0.009f, 0.010f)
        }
        lit(shade) { box(0f, 0.056f, 0.1005f * jaw + 0.004f, 0.036f, 0.008f, 0.008f) }
        when (look.hair) {
            HairStyle.PONYTAIL -> {
                skullCap(0.006f, 0.182f)
                lit(look.detail) { loft(7, Ring(0.232f, 0.034f, 0.034f, -0.090f), Ring(0.262f, 0.030f, 0.030f, -0.098f)) }
            }
            HairStyle.BRAIDS -> {
                skullCap(0.004f, 0.176f)
                // Surcos trenzados de la frente a la nuca.
                lit(look.hairColor) {
                    for (i in -2..2) hull(
                        floatArrayOf(-0.105f, 0.010f, 0.006f, 0.205f, 0.236f).shifted(i * 0.030f),
                        floatArrayOf(-0.010f, 0.011f, 0.006f, 0.245f, 0.274f - 0.006f * i * i).shifted(i * 0.030f),
                        floatArrayOf(0.078f, 0.010f, 0.006f, 0.205f, 0.232f - 0.005f * i * i).shifted(i * 0.028f)
                    )
                }
            }
            HairStyle.AFRO -> lit(look.hairColor) {
                foliage(Vector3(0f, 0.236f, -0.030f), if (female) 0.186f else 0.172f, 5)
            }
            HairStyle.CAP -> {
                lit(look.hairColor) { loft(10, Ring(0.080f, 0.080f, 0.050f, -0.058f), Ring(0.170f, 0.093f, 0.108f, -0.006f), square = 2.5f) }
                lit(look.accent) {
                    loft(
                        10, Ring(0.168f, 0.098f, 0.117f, -0.002f), Ring(0.225f, 0.097f, 0.114f, -0.004f), Ring(0.262f, 0.078f, 0.092f, -0.006f),
                        Ring(0.282f, 0.034f, 0.040f, -0.008f), square = 2.3f
                    )
                    // Visera hacia atrás.
                    hull(
                        floatArrayOf(-0.200f, 0.052f, 0.050f, 0.150f, 0.158f), floatArrayOf(-0.160f, 0.078f, 0.076f, 0.158f, 0.168f),
                        floatArrayOf(-0.100f, 0.086f, 0.084f, 0.170f, 0.182f)
                    )
                }
                lit(look.detail) { box(0f, 0.288f, -0.008f, 0.022f, 0.012f, 0.022f) }
            }
            HairStyle.BANDANA -> {
                lit(look.hairColor) { loft(10, Ring(0.085f, 0.076f, 0.050f, -0.056f), Ring(0.165f, 0.092f, 0.108f, -0.006f), square = 2.4f) }
                lit(look.accent) {
                    loft(
                        10, Ring(0.160f, 0.098f, 0.116f, -0.002f), Ring(0.208f, 0.096f, 0.114f, -0.006f), Ring(0.254f, 0.070f, 0.084f, -0.010f),
                        Ring(0.274f, 0.028f, 0.034f, -0.012f), square = 2.3f
                    )
                    loft(5, Ring(0.160f, 0.020f, 0.015f, -0.122f), Ring(0.190f, 0.017f, 0.013f, -0.122f))
                    for (side in SIDES) loft(4, Ring(0.060f, 0.018f, 0.005f, -0.160f, side * 0.034f), Ring(0.172f, 0.011f, 0.007f, -0.128f, side * 0.007f))
                }
            }
            HairStyle.FADE -> {
                val faded = Color(look.skin).lerp(look.hairColor, 0.45f)
                lit(faded) { loft(10, Ring(0.110f, 0.074f, 0.054f, -0.054f), Ring(0.198f, 0.093f, 0.110f, -0.006f), square = 2.5f) }
                lit(look.hairColor) {
                    loft(10, Ring(0.196f, 0.094f, 0.112f, -0.004f), Ring(0.262f, 0.094f, 0.114f, -0.002f), Ring(0.300f, 0.080f, 0.098f, 0.002f), square = 3f)
                }
            }
        }
        if (!female && look.hair != HairStyle.FADE) lit(look.hairColor) {
            loft(5, Ring(0.000f, 0.022f, 0.012f, 0.070f), Ring(0.034f, 0.028f, 0.010f, 0.092f))
        }
    }

    private fun FloatArray.shifted(x: Float): FloatArray = this + x

    /** Pelo ceñido al cráneo con entrada en la frente. */
    private fun FlatModel.skullCap(grow: Float, line: Float) = lit(look.hairColor) {
        loft(
            10, Ring(0.070f, 0.074f + grow, 0.050f, -0.062f), Ring(line, 0.092f + grow, 0.106f + grow, -0.010f),
            Ring(0.225f, 0.086f + grow, 0.104f + grow, -0.008f), Ring(0.262f, 0.054f + grow, 0.068f + grow, -0.010f), square = 2.3f
        )
    }

    private fun hairChains() {
        when (look.hair) {
            HairStyle.PONYTAIL -> chain(0.125f, Vector3(0f, 0.248f, -0.105f), Vector3(0f, 0.35f, -1f), floatArrayOf(0.030f, 0.046f, 0.042f, 0.012f))
            HairStyle.BRAIDS -> for (side in SIDES) {
                chain(0.115f, Vector3(side * 0.055f, 0.120f, -0.100f), Vector3(side * 0.4f, -0.4f, -1f), floatArrayOf(0.022f, 0.024f, 0.021f, 0.010f))
            }
            else -> Unit
        }
    }

    private fun chain(length: Float, anchor: Vector3, exit: Vector3, radius: FloatArray) {
        val chain = HairChain(length, anchor, exit)
        chains.add(chain)
        for (i in 0 until HairChain.SEGMENTS) attach(chain.bones[i]) {
            lit(look.hairColor) {
                val mid = (radius[i] + radius[i + 1]) * 0.56f
                loft(6, Ring(-0.012f, radius[i], radius[i]), Ring(length * 0.5f, mid, mid), Ring(length + 0.008f, radius[i + 1], radius[i + 1]))
            }
            if (i == HairChain.SEGMENTS - 1 && look.hair == HairStyle.BRAIDS) lit(look.detail) {
                loft(6, Ring(length * 0.70f, radius[i] * 1.05f, radius[i] * 1.05f), Ring(length * 0.90f, radius[i] * 0.95f, radius[i] * 0.95f))
            }
        }
    }

    // ---------------------------------------------------------------- ciclo de vida

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        animator.update(dt, session, player, playerPos, ballPos)
        for (chain in chains) chain.update(dt, animator.head)
        for (i in parts.indices) parts[i].transform.set(bones[i])
    }

    fun render(batch: ModelBatch, environment: Environment? = null) {
        for (i in parts.indices) batch.render(parts[i], environment)
    }

    override fun dispose() = models.forEach { it.dispose() }

    private fun attach(bone: Matrix4, define: FlatModel.() -> Unit) {
        val model = FlatModel(rim = true).apply(define).end()
        models.add(model)
        parts.add(ModelInstance(model))
        bones.add(bone)
    }

    /** Pieza simétrica compartida por ambos lados. */
    private fun pair(sides: Array<Matrix4>, define: FlatModel.() -> Unit) {
        attach(sides[0], define)
        parts.add(ModelInstance(models.last()))
        bones.add(sides[1])
    }

    private companion object {
        val SIDES = floatArrayOf(-1f, 1f)
    }
}
