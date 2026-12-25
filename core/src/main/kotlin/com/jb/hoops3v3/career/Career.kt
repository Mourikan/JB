package com.jb.hoops3v3.career

import com.badlogic.gdx.Preferences
import com.jb.hoops3v3.ai.AiSkill
import com.jb.hoops3v3.gameplay.Attributes
import com.jb.hoops3v3.render.CourtTheme

/** Atributos mejorables del protagonista. */
enum class Skill(val label: String, val effect: String) {
    SHOT("TIRO", "La franja verde dura más"),
    HANDLE("BOTE / FINTA", "Más aceleración lateral"),
    JUMP("SALTO / CLAVADA", "Más velocidad de despegue"),
    DEFENSE("DEFENSA / CUERPO", "Aguantas mejor el choque")
}

/** Etapa del campeonato: cancha, meta de puntos y nivel del rival. */
class CareerStage(
    val title: String, val theme: CourtTheme, val target: Int, val rivals: Attributes, val skill: AiSkill,
    /** Puntos de Calle por la primera victoria. */
    val reward: Int
) {
    companion object {
        /** SP por repetir una etapa ya ganada. */
        const val REPLAY_REWARD = 2

        val ALL = listOf(
            CareerStage("1. Parque del Barrio", CourtTheme.PARK, 7, Attributes(2, 2, 2, 2), AiSkill(0.45f, 1.7f, 0.32f, 0.86f, 0.9f), 4),
            CareerStage("2. Cancha del Puente", CourtTheme.BRIDGE, 11, Attributes(3, 4, 3, 4), AiSkill(0.60f, 1.12f, 0.29f, 0.94f, 0.65f), 5),
            CareerStage("3. Azotea Nocturna", CourtTheme.ROOFTOP, 11, Attributes(5, 5, 5, 5), AiSkill(0.70f, 0.97f, 0.25f, 1f, 0.45f), 6),
            CareerStage("4. Final del Campeonato", CourtTheme.FINAL, 21, Attributes(7, 7, 7, 7), AiSkill(0.80f, 0.92f, 0.22f, 1f, 0.3f), 10)
        )
    }
}

/** Progreso guardado: se escribe a disco en cada cambio. */
class CareerProgress(private val store: Preferences) {
    private val levels = IntArray(Skill.entries.size) {
        store.getInteger(key(Skill.entries[it]), START_LEVEL).coerceIn(0, Attributes.MAX)
    }

    /** Puntos de Calle disponibles. */
    var points = store.getInteger(POINTS, 0).coerceAtLeast(0)
        private set

    /** Etapas superadas, 0..4. */
    var cleared = store.getInteger(CLEARED, 0).coerceIn(0, CareerStage.ALL.size)
        private set

    val champion: Boolean get() = cleared == CareerStage.ALL.size

    /** Siguiente etapa por ganar, o la final si ya es campeón. */
    val next: Int get() = cleared.coerceAtMost(CareerStage.ALL.size - 1)

    fun unlocked(stage: Int) = stage <= cleared
    fun level(skill: Skill) = levels[skill.ordinal]
    fun cost(skill: Skill) = 1 + level(skill) / 4
    fun canUpgrade(skill: Skill) = level(skill) < Attributes.MAX && points >= cost(skill)

    fun upgrade(skill: Skill): Boolean {
        if (!canUpgrade(skill)) return false
        points -= cost(skill)
        levels[skill.ordinal]++
        save()
        return true
    }

    /** Registra una victoria y devuelve los SP ganados. */
    fun win(stage: Int): Int {
        val first = stage == cleared
        val reward = if (first) CareerStage.ALL[stage].reward else CareerStage.REPLAY_REWARD
        if (first) cleared++
        points += reward
        save()
        return reward
    }

    fun attributes() = Attributes(level(Skill.SHOT), level(Skill.HANDLE), level(Skill.JUMP), level(Skill.DEFENSE))

    private fun save() {
        for (skill in Skill.entries) store.putInteger(key(skill), level(skill))
        store.putInteger(POINTS, points)
        store.putInteger(CLEARED, cleared)
        store.flush()
    }

    private fun key(skill: Skill) = "skill." + skill.name.lowercase()

    companion object {
        const val STORE = "StreetHoopsCareer"
        private const val START_LEVEL = 2
        private const val POINTS = "points"
        private const val CLEARED = "cleared"
    }
}
