package com.jb.hoops3v3.physics

/** Dimensiones y constantes físicas en Sistema Internacional (m, kg, s). */
object Court {
    const val DT = 1f / 240f
    const val MAX_FRAME_TIME = 0.05f
    const val GRAVITY = 9.81f

    const val HALF_WIDTH = 7.5f
    const val LENGTH = 11.0f

    /** Reja perimetral: el balón rebota en ella y nunca sale del juego. */
    const val FENCE_X = 8.7f
    const val FENCE_BACK_Z = -1.5f
    const val FENCE_FRONT_Z = 12.3f

    const val HOOP_X = 0f
    const val HOOP_Y = 3.05f
    const val HOOP_Z = 1.575f
    const val R_RIM = 0.225f
    const val R_TUBE = 0.010f

    const val BOARD_Z = 1.20f
    const val BOARD_HALF_WIDTH = 0.90f
    const val BOARD_MIN_Y = 2.90f
    const val BOARD_MAX_Y = 3.95f

    const val POLE_Z = 0.40f
    const val POLE_RADIUS = 0.10f
    const val POLE_HEIGHT = 3.55f

    const val R_BALL = 0.120f
    const val M_BALL = 0.620f
    const val I_BALL = (2f / 3f) * M_BALL * R_BALL * R_BALL

    const val THREE_POINT_RADIUS = 6.75f
    const val NO_CHARGE_RADIUS = 1.25f
    const val KEY_HALF_WIDTH = 2.45f
    const val KEY_LENGTH = 5.80f
    const val FREE_THROW_RADIUS = 1.80f

    /** Fuera de bandas o fondos, con [margin] de tolerancia. */
    fun outside(x: Float, z: Float, margin: Float) =
        kotlin.math.abs(x) > HALF_WIDTH + margin || z < -margin || z > LENGTH + margin

    /** Balón perdido: salió del todo por encima de las líneas, aunque aún no haya botado. */
    fun lost(x: Float, z: Float) = x < -7.8f || x > 7.8f || z < -0.5f || z > 11.5f

    /** Distancia horizontal al centro del aro. */
    fun distanceToHoop(x: Float, z: Float): Float {
        val dx = x - HOOP_X
        val dz = z - HOOP_Z
        return kotlin.math.sqrt(dx * dx + dz * dz)
    }
}
