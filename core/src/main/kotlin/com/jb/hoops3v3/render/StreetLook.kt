package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color

enum class Gender { MALE, FEMALE }
enum class HairStyle { PONYTAIL, BRAIDS, AFRO, CAP, BANDANA, FADE }
enum class Top { JERSEY, HOODIE, TEE, SPORT_TOP }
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
        private val DENIM: Color = Color.valueOf("4A5C94")

        /** Equipo del usuario: blanco, coral y amarillo. */
        val HOME = listOf(
            StreetLook(Gender.MALE, HairStyle.CAP, Top.JERSEY, Bottom.SHORTS, "B97546", "2E2023", Palette.IVORY, Palette.CORAL, Palette.SUN_YELLOW),
            StreetLook(Gender.FEMALE, HairStyle.PONYTAIL, Top.SPORT_TOP, Bottom.JOGGERS, "E8AD84", "6B3226", Palette.CORAL, Palette.IVORY, Palette.SUN_YELLOW),
            StreetLook(Gender.MALE, HairStyle.AFRO, Top.TEE, Bottom.SHORTS, "84533B", "2B2126", Palette.SUN_YELLOW, Palette.IVORY, Palette.CORAL)
        )

        /** Rivales de cada cancha, con su propia mezcla de chicas y chicos. */
        fun rivals(theme: CourtTheme): List<StreetLook> {
            val a = theme.rivalMain
            val b = theme.rivalAccent
            return when (theme.scenery) {
                Scenery.PARK -> listOf(
                    StreetLook(Gender.MALE, HairStyle.BANDANA, Top.JERSEY, Bottom.SHORTS, "D0946A", "33231F", a, b, Palette.IVORY),
                    StreetLook(Gender.FEMALE, HairStyle.BRAIDS, Top.TEE, Bottom.SHORTS, "8D5840", "2A2028", b, a, Palette.IVORY),
                    StreetLook(Gender.MALE, HairStyle.FADE, Top.HOODIE, Bottom.JOGGERS, "E9B893", "4A3226", a, b, Palette.IVORY)
                )
                Scenery.BRIDGE -> listOf(
                    StreetLook(Gender.FEMALE, HairStyle.AFRO, Top.SPORT_TOP, Bottom.SHORTS, "7E4E3A", "35242B", b, a, Palette.IVORY),
                    StreetLook(Gender.MALE, HairStyle.CAP, Top.TEE, Bottom.JOGGERS, "DCA47A", "33231F", a, b, Palette.IVORY),
                    StreetLook(Gender.MALE, HairStyle.BRAIDS, Top.JERSEY, Bottom.SHORTS, "9A6446", "2A2028", a, b, Palette.IVORY)
                )
                Scenery.ROOFTOP -> listOf(
                    StreetLook(Gender.MALE, HairStyle.FADE, Top.HOODIE, Bottom.JOGGERS, "9A6446", "2A2028", b, a, Palette.IVORY),
                    StreetLook(Gender.FEMALE, HairStyle.PONYTAIL, Top.TEE, Bottom.JOGGERS, "F2C8A4", "C9D2E8", a, b, Palette.IVORY),
                    StreetLook(Gender.FEMALE, HairStyle.CAP, Top.SPORT_TOP, Bottom.SHORTS, "8D5840", "2E2228", a, b, Palette.IVORY)
                )
                Scenery.FINAL -> listOf(
                    StreetLook(Gender.MALE, HairStyle.AFRO, Top.JERSEY, Bottom.SHORTS, "734737", "2A2026", a, b, Palette.SUN_YELLOW),
                    StreetLook(Gender.FEMALE, HairStyle.BRAIDS, Top.SPORT_TOP, Bottom.JOGGERS, "C58560", "3A262A", a, b, DENIM),
                    StreetLook(Gender.MALE, HairStyle.BANDANA, Top.TEE, Bottom.SHORTS, "E9B893", "4A3226", b, a, Palette.IVORY)
                )
            }
        }
    }
}
