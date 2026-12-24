package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color

/** Elementos del entorno propios de cada cancha. */
enum class Scenery { PARK, BRIDGE, ROOFTOP, FINAL }

/** Identidad visual de una cancha: pintura, cielo, luz y colores del equipo local. */
class CourtTheme(
    val name: String,
    val scenery: Scenery,
    asphalt: String, apron: String,
    /** Tres tintas para la zona, el suelo y el mural. */
    paintA: String, paintB: String, paintC: String,
    horizon: String, middle: String, zenith: String,
    leaf: String, leafAlt: String,
    buildingNear: String, buildingMid: String, buildingFar: String,
    val stars: Float,
    val shade: Color, val mid: Color, val lit: Color,
    rivalMain: String, rivalAccent: String
) {
    val asphalt: Color = Color.valueOf(asphalt)
    val apron: Color = Color.valueOf(apron)
    val paintA: Color = Color.valueOf(paintA)
    val paintB: Color = Color.valueOf(paintB)
    val paintC: Color = Color.valueOf(paintC)
    val horizon: Color = Color.valueOf(horizon)
    val middle: Color = Color.valueOf(middle)
    val zenith: Color = Color.valueOf(zenith)
    val leaf: Color = Color.valueOf(leaf)
    val leafAlt: Color = Color.valueOf(leafAlt)
    val buildingNear: Color = Color.valueOf(buildingNear)
    val buildingMid: Color = Color.valueOf(buildingMid)
    val buildingFar: Color = Color.valueOf(buildingFar)
    val rivalMain: Color = Color.valueOf(rivalMain)
    val rivalAccent: Color = Color.valueOf(rivalAccent)

    companion object {
        val PARK = CourtTheme(
            "Parque del Barrio", Scenery.PARK, "4E7488", "3E5A70", "FF7A59", "FFC857", "2EC4B6",
            "FFC58A", "F5836B", "5B4B9A", "6FA35A", "E8A04C", "5C4B7D", "8A5F86", "C47A80", 0f,
            Color(0.44f, 0.41f, 0.70f, 1f), Color(0.82f, 0.73f, 0.80f, 1f), Color(1.12f, 1.00f, 0.84f, 1f),
            "1FC9B7", "20232E"
        )
        val BRIDGE = CourtTheme(
            "Cancha del Puente", Scenery.BRIDGE, "5B5390", "433C6E", "FFB23E", "FF6F91", "6C4AB6",
            "FF9E7A", "C95D92", "35306E", "4F8A6E", "B95F8A", "3C3568", "604A86", "9A5F92", 0.25f,
            Color(0.40f, 0.36f, 0.70f, 1f), Color(0.80f, 0.68f, 0.82f, 1f), Color(1.10f, 0.95f, 0.84f, 1f),
            "7B3FE4", "FFC233"
        )
        val ROOFTOP = CourtTheme(
            "Azotea Nocturna", Scenery.ROOFTOP, "39477A", "2A335C", "28E0A0", "FF5FA2", "3D7BFF",
            "5B4A9E", "2F2F72", "14163F", "3E7F6A", "4B6FA8", "272A58", "35356E", "4A4488", 1f,
            Color(0.34f, 0.35f, 0.70f, 1f), Color(0.68f, 0.67f, 0.90f, 1f), Color(1.08f, 1.00f, 0.92f, 1f),
            "7DFF3A", "3A3F4B"
        )
        val FINAL = CourtTheme(
            "Final del Campeonato", Scenery.FINAL, "7A3E55", "4C2B49", "FFD166", "F25C54", "2D1E4F",
            "FFB070", "E0567A", "3B1F5C", "5C8F62", "F28A4B", "3E2454", "6B3565", "B0506E", 0.45f,
            Color(0.42f, 0.35f, 0.66f, 1f), Color(0.83f, 0.70f, 0.78f, 1f), Color(1.13f, 1.00f, 0.86f, 1f),
            "E5383B", "FFF1D6"
        )
        val ALL = listOf(PARK, BRIDGE, ROOFTOP, FINAL)
    }
}
