package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color

enum class Gender(val file: String) { MALE("baller_male"), FEMALE("baller_female") }

/** Peinados del `.glb`: cada uno es un nodo del modelo y solo se dibuja el elegido. */
enum class HairStyle(val node: String) {
    BUZZED("Hair_Buzzed"), PARTED("Hair_SimpleParted"), BEARD("Hair_Buzzed_Beard"),
    BUNS("Hair_Buns"), LONG("Hair_Long"), SHAVED("Hair_BuzzedFemale")
}

/** Aspecto de un jugador callejero: modelo, tonos de piel y pelo, equipación y corpulencia. Todos miden [STATURE]. */
class StreetLook(
    val gender: Gender, val hair: HairStyle, val headband: Boolean, val build: Float,
    skin: String, hairColor: String,
    val main: Color, val side: Color, val trim: Color, val number: Color, val shoe: Color
) {
    val skin: Color = Color.valueOf(skin)
    val hairColor: Color = Color.valueOf(hairColor)

    companion object {
        /** Estatura de todos, en metros. */
        const val STATURE = 1.92f

        /** Lo que mide la malla del cuerpo en el `.glb`, sin pelo. */
        const val MODEL_HEIGHT = 1.927f

        private val NIGHT: Color = Color.valueOf("262B3D")

        private fun home(
            gender: Gender, hair: HairStyle, headband: Boolean, build: Float, skin: String, hairColor: String, shoe: Color
        ) = StreetLook(gender, hair, headband, build, skin, hairColor, Palette.IVORY, Palette.CORAL, Palette.SUN_YELLOW, Palette.CORAL, shoe)

        /** Equipo del usuario: marfil con costados coral y ribetes dorados. */
        val HOME = listOf(
            home(Gender.MALE, HairStyle.PARTED, true, 1.00f, "C08055", "2E2023", Palette.CORAL),
            home(Gender.FEMALE, HairStyle.BUNS, false, 1.02f, "E8B08A", "6B3226", Palette.SUN_YELLOW),
            home(Gender.MALE, HairStyle.BEARD, true, 1.00f, "84533B", "2B2126", Palette.IVORY)
        )

        /** Rivales de cada cancha, con la paleta del barrio y su propia mezcla de chicas y chicos. */
        fun rivals(theme: CourtTheme): List<StreetLook> {
            val a = theme.rivalMain
            val b = theme.rivalAccent
            val number = if (luma(a) > 0.55f) NIGHT else Palette.IVORY
            fun look(gender: Gender, hair: HairStyle, headband: Boolean, build: Float, skin: String, hairColor: String, shoe: Color) =
                StreetLook(gender, hair, headband, build, skin, hairColor, a, b, if (theme.scenery == Scenery.FINAL) Palette.SUN_YELLOW else Palette.IVORY, number, shoe)
            return when (theme.scenery) {
                Scenery.PARK -> listOf(
                    look(Gender.MALE, HairStyle.BUZZED, true, 1.00f, "D0946A", "33231F", Palette.IVORY),
                    look(Gender.FEMALE, HairStyle.LONG, false, 1.00f, "9A6446", "2A2028", b),
                    look(Gender.MALE, HairStyle.PARTED, false, 0.99f, "E9B893", "5A3A28", a)
                )
                Scenery.BRIDGE -> listOf(
                    look(Gender.FEMALE, HairStyle.SHAVED, true, 1.04f, "7E4E3A", "35242B", b),
                    look(Gender.MALE, HairStyle.BEARD, false, 0.96f, "DCA47A", "33231F", Palette.IVORY),
                    look(Gender.MALE, HairStyle.BUZZED, true, 0.99f, "8D5840", "2A2028", a)
                )
                Scenery.ROOFTOP -> listOf(
                    look(Gender.MALE, HairStyle.BEARD, true, 1.02f, "9A6446", "2A2028", a),
                    look(Gender.FEMALE, HairStyle.LONG, false, 0.97f, "F2C8A4", "C9D2E8", Palette.IVORY),
                    look(Gender.FEMALE, HairStyle.BUNS, false, 1.00f, "8D5840", "2E2228", a)
                )
                Scenery.FINAL -> listOf(
                    look(Gender.MALE, HairStyle.BUZZED, true, 1.01f, "734737", "2A2026", b),
                    look(Gender.FEMALE, HairStyle.BUNS, true, 1.01f, "C58560", "3A262A", Palette.SUN_YELLOW),
                    look(Gender.MALE, HairStyle.BEARD, false, 1.00f, "E9B893", "4A3226", a)
                )
            }
        }

        fun luma(c: Color) = 0.30f * c.r + 0.59f * c.g + 0.11f * c.b
    }
}
