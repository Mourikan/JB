package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color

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
