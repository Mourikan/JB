package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.entities.PlayerAnimator
import com.jb.hoops3v3.entities.PlayerProportions.FOREARM
import com.jb.hoops3v3.entities.PlayerProportions.SHIN
import com.jb.hoops3v3.entities.PlayerProportions.THIGH
import com.jb.hoops3v3.entities.PlayerProportions.UPPER_ARM
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player

/** Colores, dorsal y peinado de un equipo. */
class Kit(
    val main: Color, val accent: Color, val skin: Color, val sole: Color, val number: Int,
    /** Bandana anudada; si no, cinta con pelo alto. */
    val bandana: Boolean
) {
    companion object {
        val HOME = Kit(Palette.IVORY, Palette.CORAL, Palette.SKIN, Palette.IVORY, 1, bandana = true)
        val AWAY = Kit(Palette.NAVY, Palette.TURQUOISE, Palette.SKIN_RIVAL, Palette.IVORY, 7, bandana = false)
    }
}

/** Malla del jugador: prismas cónicos facetados, una pieza por hueso de [PlayerAnimator]. */
class LowPolyPlayerModel(kit: Kit) : Disposable {
    private val animator = PlayerAnimator()
    private val models = ArrayList<Model>()
    private val parts = ArrayList<ModelInstance>()
    private val bones = ArrayList<Matrix4>()

    init {
        attach(animator.torso) {
            // Torso en V: cintura estrecha, dorsales y hombros anchos.
            val body = arrayOf(
                Ring(-0.02f, 0.134f, 0.096f), Ring(0.10f, 0.136f, 0.096f), Ring(0.22f, 0.160f, 0.108f, 0.004f),
                Ring(0.33f, 0.190f, 0.120f, 0.008f), Ring(0.41f, 0.192f, 0.112f), Ring(0.465f, 0.135f, 0.088f),
                Ring(0.495f, 0.080f, 0.070f)
            )
            lit(kit.main) { loft(12, *body, square = 2.5f) { !sideFace(it) } }
            lit(kit.accent) {
                loft(12, *body, square = 2.5f, caps = false) { sideFace(it) }
                loft(8, Ring(0.485f, 0.086f, 0.076f), Ring(0.508f, 0.078f, 0.070f))
                number(kit.number, 0.112f)
                number(kit.number, -0.108f)
            }
            lit(kit.skin) {
                loft(8, Ring(0.47f, 0.074f, 0.066f), Ring(0.53f, 0.056f, 0.056f), Ring(0.60f, 0.052f, 0.054f, 0.006f))
                // Trapecios.
                for (side in SIDES) loft(
                    6, Ring(0.395f, 0.060f, 0.066f, 0f, side * 0.180f), Ring(0.455f, 0.050f, 0.052f, 0f, side * 0.150f),
                    Ring(0.505f, 0.022f, 0.030f, 0f, side * 0.075f)
                )
            }
        }
        attach(animator.hips) {
            val shorts = arrayOf(Ring(-0.13f, 0.150f, 0.100f), Ring(-0.07f, 0.182f, 0.126f), Ring(0.02f, 0.160f, 0.112f), Ring(0.055f, 0.142f, 0.102f))
            lit(kit.main) { loft(12, *shorts, square = 2.4f) { !sideFace(it) } }
            lit(kit.accent) {
                loft(12, *shorts, square = 2.4f, caps = false) { sideFace(it) }
                loft(12, Ring(0.040f, 0.151f, 0.110f), Ring(0.075f, 0.143f, 0.105f), square = 2.4f)
            }
        }
        attach(animator.head) { head(kit) }
        pair(animator.upperArms) {
            lit(kit.skin) {
                // Deltoides, bíceps y entrada al codo.
                loft(
                    8, Ring(-0.052f, 0.030f, 0.034f), Ring(-0.022f, 0.062f, 0.066f), Ring(0.040f, 0.069f, 0.073f),
                    Ring(0.105f, 0.054f, 0.058f), Ring(0.175f, 0.052f, 0.059f, 0.006f), Ring(0.250f, 0.043f, 0.047f, 0.002f),
                    Ring(UPPER_ARM + 0.012f, 0.038f, 0.040f)
                )
            }
        }
        pair(animator.forearms) {
            lit(kit.skin) {
                loft(
                    8, Ring(-0.020f, 0.036f, 0.038f), Ring(0.060f, 0.046f, 0.047f), Ring(0.130f, 0.042f, 0.040f),
                    Ring(0.220f, 0.031f, 0.028f), Ring(FOREARM + 0.005f, 0.028f, 0.023f)
                )
            }
            lit(kit.accent) { loft(8, Ring(FOREARM - 0.075f, 0.038f, 0.035f), Ring(FOREARM - 0.020f, 0.036f, 0.032f)) }
        }
        pair(animator.hands) {
            lit(kit.skin) {
                loft(6, Ring(-0.012f, 0.027f, 0.020f), Ring(0.035f, 0.044f, 0.020f), Ring(0.090f, 0.043f, 0.016f), square = 2.6f)
                for (i in 0..3) loft(
                    4, Ring(0.080f, 0.011f, 0.013f, 0f, (i - 1.5f) * 0.0215f),
                    Ring(0.135f, 0.010f, 0.011f, 0.006f, (i - 1.5f) * 0.024f), Ring(0.168f, 0.007f, 0.007f, 0.014f, (i - 1.5f) * 0.025f)
                )
                loft(4, Ring(0.015f, 0.014f, 0.015f, 0.004f, 0.040f), Ring(0.080f, 0.010f, 0.011f, 0.014f, 0.064f))
            }
        }
        pair(animator.thighs) {
            lit(kit.skin) { loft(8, Ring(0.18f, 0.076f, 0.080f), Ring(0.36f, 0.064f, 0.068f), Ring(THIGH + 0.01f, 0.052f, 0.056f)) }
            // Pernera ancha que cae abierta sobre la rodilla.
            val leg = arrayOf(Ring(-0.06f, 0.088f, 0.098f), Ring(0.04f, 0.106f, 0.114f), Ring(0.20f, 0.110f, 0.118f), Ring(0.345f, 0.122f, 0.130f))
            lit(kit.main) { loft(12, *leg) { !sideFace(it) } }
            lit(kit.accent) {
                loft(12, *leg, caps = false) { sideFace(it) }
                loft(12, Ring(0.325f, 0.1235f, 0.1315f), Ring(0.350f, 0.125f, 0.133f))
            }
        }
        pair(animator.shins) {
            lit(kit.skin) {
                // Rótula delante y gemelo detrás.
                loft(
                    8, Ring(-0.035f, 0.050f, 0.054f, 0.004f), Ring(0.020f, 0.053f, 0.058f, 0.006f), Ring(0.090f, 0.054f, 0.060f, -0.010f),
                    Ring(0.170f, 0.060f, 0.068f, -0.018f), Ring(0.280f, 0.045f, 0.050f, -0.008f), Ring(SHIN, 0.034f, 0.038f)
                )
            }
            lit(Palette.IVORY) { loft(8, Ring(SHIN - 0.175f, 0.052f, 0.056f, -0.007f), Ring(SHIN - 0.09f, 0.045f, 0.049f), Ring(SHIN, 0.044f, 0.048f)) }
            lit(kit.accent) { loft(8, Ring(SHIN - 0.155f, 0.0525f, 0.0565f, -0.006f), Ring(SHIN - 0.130f, 0.051f, 0.055f, -0.005f)) }
        }
        pair(animator.feet) { shoe(kit) }
    }

    private fun FlatModel.head(kit: Kit) {
        lit(kit.skin) {
            loft(
                10, Ring(-0.002f, 0.034f, 0.036f, 0.040f), Ring(0.030f, 0.060f, 0.074f, 0.022f), Ring(0.080f, 0.078f, 0.094f, 0.008f),
                Ring(0.145f, 0.084f, 0.104f), Ring(0.205f, 0.078f, 0.098f, -0.004f), Ring(0.245f, 0.048f, 0.062f, -0.008f), square = 2.3f
            )
            // Nariz, orejas.
            hull(floatArrayOf(0.085f, 0.013f, 0.008f, 0.085f, 0.135f), floatArrayOf(0.122f, 0.013f, 0.007f, 0.088f, 0.108f))
            for (side in SIDES) loft(5, Ring(0.095f, 0.008f, 0.014f, -0.006f, side * 0.084f), Ring(0.140f, 0.012f, 0.020f, -0.008f, side * 0.088f))
        }
        lit(Palette.HAIR) {
            for (side in SIDES) {
                loft(4, Ring(0.122f, 0.013f, 0.008f, 0.096f, side * 0.034f), Ring(0.134f, 0.011f, 0.007f, 0.096f, side * 0.034f))
                loft(4, Ring(0.146f, 0.020f, 0.008f, 0.097f, side * 0.035f), Ring(0.154f, 0.018f, 0.007f, 0.096f, side * 0.036f))
            }
            // Perilla.
            loft(5, Ring(0.004f, 0.018f, 0.010f, 0.070f), Ring(0.030f, 0.024f, 0.010f, 0.086f))
            if (!kit.bandana) {
                loft(
                    10, Ring(0.105f, 0.070f, 0.054f, -0.054f), Ring(0.190f, 0.089f, 0.106f, -0.008f), Ring(0.270f, 0.094f, 0.110f, -0.010f),
                    Ring(0.305f, 0.080f, 0.094f, -0.010f), square = 2.6f
                )
            }
        }
        lit(kit.accent) {
            if (kit.bandana) {
                loft(
                    10, Ring(0.158f, 0.092f, 0.112f, -0.002f), Ring(0.205f, 0.091f, 0.110f, -0.006f), Ring(0.248f, 0.066f, 0.080f, -0.010f),
                    Ring(0.268f, 0.026f, 0.032f, -0.012f), square = 2.3f
                )
                // Nudo y dos puntas al viento.
                loft(5, Ring(0.160f, 0.018f, 0.014f, -0.118f), Ring(0.188f, 0.016f, 0.012f, -0.118f))
                for (side in SIDES) loft(4, Ring(0.070f, 0.016f, 0.005f, -0.150f, side * 0.030f), Ring(0.172f, 0.010f, 0.007f, -0.122f, side * 0.006f))
            } else {
                loft(10, Ring(0.163f, 0.093f, 0.113f, -0.002f), Ring(0.198f, 0.093f, 0.113f, -0.004f), square = 2.3f)
            }
        }
    }

    private fun FlatModel.shoe(kit: Kit) {
        // Secciones de talón a puntera: z, semiancho abajo/arriba, altura abajo/arriba.
        lit(kit.accent) {
            hull(
                floatArrayOf(-0.095f, 0.034f, 0.028f, -0.050f, 0.050f), floatArrayOf(-0.060f, 0.046f, 0.040f, -0.050f, 0.085f),
                floatArrayOf(0.020f, 0.048f, 0.042f, -0.050f, 0.070f), floatArrayOf(0.085f, 0.052f, 0.037f, -0.050f, 0.028f),
                floatArrayOf(0.160f, 0.053f, 0.036f, -0.050f, 0.002f), floatArrayOf(0.205f, 0.038f, 0.026f, -0.048f, -0.020f)
            )
        }
        lit(kit.main) {
            // Lengüeta con cordones y banda lateral.
            hull(floatArrayOf(0.022f, 0.022f, 0.018f, 0.050f, 0.098f), floatArrayOf(0.095f, 0.022f, 0.016f, 0.005f, 0.034f))
            hull(
                floatArrayOf(-0.050f, 0.050f, 0.046f, -0.020f, 0.012f), floatArrayOf(0.030f, 0.0525f, 0.048f, -0.024f, 0.000f),
                floatArrayOf(0.080f, 0.0545f, 0.051f, -0.032f, -0.022f)
            )
        }
        lit(kit.sole) {
            hull(
                floatArrayOf(-0.108f, 0.036f, 0.040f, -0.076f, -0.044f), floatArrayOf(-0.060f, 0.050f, 0.053f, -0.080f, -0.044f),
                floatArrayOf(0.040f, 0.050f, 0.053f, -0.080f, -0.046f), floatArrayOf(0.150f, 0.056f, 0.060f, -0.080f, -0.046f),
                floatArrayOf(0.222f, 0.036f, 0.042f, -0.070f, -0.040f)
            )
        }
    }

    /** Dorsal geométrico, legible desde fuera por ambas caras. */
    private fun FlatMesh.number(value: Int, z: Float) {
        val front = if (z > 0f) 1f else -1f
        fun bar(x: Float, y: Float, w: Float, h: Float) = box(x * front, y, z, w, h, 0.028f)
        if (value == 1) {
            bar(0f, 0.29f, 0.035f, 0.17f)
            bar(-0.028f, 0.355f, 0.03f, 0.03f)
            bar(0f, 0.20f, 0.09f, 0.025f)
        } else {
            bar(0f, 0.36f, 0.12f, 0.032f)
            bar(0.043f, 0.315f, 0.034f, 0.07f)
            bar(0.018f, 0.235f, 0.034f, 0.10f)
        }
    }

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        animator.update(dt, session, player, playerPos, ballPos)
        for (i in parts.indices) parts[i].transform.set(bones[i])
    }

    fun render(batch: ModelBatch, environment: Environment? = null) {
        for (i in parts.indices) batch.render(parts[i], environment)
    }

    override fun dispose() = models.forEach { it.dispose() }

    private fun attach(bone: Matrix4, define: FlatModel.() -> Unit) {
        val model = FlatModel().apply(define).end()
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

        /** En un loft de 12 caras, las que miran a ±X. */
        fun sideFace(i: Int) = i % 6 == 5
    }
}
