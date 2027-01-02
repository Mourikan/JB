package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color

/** Elementos del entorno propios de cada cancha. */
enum class Scenery { PARK, BRIDGE, ROOFTOP, FINAL }

/**
 * Identidad visual de una cancha: pintura, cielo, luz y colores del rival. Todas comparten parqué claro, zona oscura y saturada, banda
 * viva y alrededores en penumbra: lo que se juega es lo único iluminado.
 */
class CourtTheme(
    val name: String,
    val scenery: Scenery,
    asphalt: String, apron: String,
    /** Zona y arco; las otras dos tintas son del círculo central y del mural. */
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
            "Parque del Barrio", Scenery.PARK, "FFEACC", "FFC310", "704A91", "FFC857", "2EC4B6",
            "1C1712", "0D0B0A", "030303", "6FA35A", "E8A04C", "5C4B7D", "8A5F86", "C47A80", 1f,
            Color(0.44f, 0.41f, 0.70f, 1f), Color(0.82f, 0.73f, 0.80f, 1f), Color(1.12f, 1.00f, 0.84f, 1f),
            "1FC9B7", "20232E"
        )
        val BRIDGE = CourtTheme(
            "Cancha del Puente", Scenery.BRIDGE, "FFEACC", "FF9E5E", "2C6E8F", "FF6F91", "6C4AB6",
            "1A1520", "0D0A12", "030305", "4F8A6E", "B95F8A", "3C3568", "604A86", "9A5F92", 1f,
            Color(0.40f, 0.36f, 0.70f, 1f), Color(0.80f, 0.68f, 0.82f, 1f), Color(1.10f, 0.95f, 0.84f, 1f),
            "7B3FE4", "FFC233"
        )
        val ROOFTOP = CourtTheme(
            "Azotea Nocturna", Scenery.ROOFTOP, "FFEACC", "4FD6C0", "3558B8", "FF5FA2", "28E0A0",
            "141A2C", "0A0E1A", "030408", "3E7F6A", "4B6FA8", "272A58", "35356E", "4A4488", 1f,
            Color(0.34f, 0.35f, 0.70f, 1f), Color(0.68f, 0.67f, 0.90f, 1f), Color(1.08f, 1.00f, 0.92f, 1f),
            "7DFF3A", "3A3F4B"
        )
        val FINAL = CourtTheme(
            "Final del Campeonato", Scenery.FINAL, "FFEACC", "F2C14E", "8E2F3C", "FFD166", "2D1E4F",
            "201512", "100A0A", "040303", "5C8F62", "F28A4B", "3E2454", "6B3565", "B0506E", 1f,
            Color(0.42f, 0.35f, 0.66f, 1f), Color(0.83f, 0.70f, 0.78f, 1f), Color(1.13f, 1.00f, 0.86f, 1f),
            "E5383B", "FFF1D6"
        )
        val ALL = listOf(PARK, BRIDGE, ROOFTOP, FINAL)
    }
}
