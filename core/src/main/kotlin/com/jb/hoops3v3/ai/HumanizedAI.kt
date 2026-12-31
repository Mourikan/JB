package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.ShotSolver
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Carácter de un equipo. Solo cambia decisiones y pulso; la física es la misma para todos. */
class AiSkill(
    /** Tendencia a saltar, robar y cometer faltas, 0..1. */
    val aggression: Float = 0.6f,
    /** Multiplica el temblor de la muñeca al tirar: 1 es un jugador callejero corriente. */
    val pulse: Float = 1f,
    /** Retraso con el que ve a los rivales, en segundos. */
    val latency: Float = 0.27f,
    /** Fracción de la velocidad máxima que usa sin balón. */
    val hustle: Float = 1f,
    /** Facilidad para morder una finta, 0..1. */
    val gullible: Float = 0.5f
)

/** Cada equipo lleva uno de cada: cambian qué busca con el balón, qué tiros se le dan y cómo defiende. */
enum class Archetype(
    /** Temblor relativo en triples, media distancia y junto al aro. */
    val three: Float, val mid: Float, val inside: Float,
    /** Hasta dónde se anima a tirar, en metros. */
    val range: Float,
    /** Prisa por decidir con el balón: 1 agota el margen. */
    val patience: Float,
    val drive: Float, val post: Float, val stepBack: Float, val pumpFake: Float,
    /** Facilidad para tirar en cuanto se ve solo, y para pedir pantalla. */
    val trigger: Float, val screen: Float,
    /** Multiplican la agresividad y la credulidad en defensa. */
    val bite: Float, val steal: Float, val foul: Float
) {
    SHOOTER(0.92f, 0.95f, 1.08f, 7.7f, 0.70f, 0.40f, 0.04f, 0.38f, 0.16f, 0.85f, 0.30f, 0.88f, 0.7f, 0.6f),
    SLASHER(1.18f, 1.04f, 0.94f, 6.9f, 0.85f, 0.85f, 0.06f, 0.16f, 0.24f, 0.45f, 0.35f, 1.0f, 1.2f, 1.0f),
    BIG_SCREEN(1.30f, 1.12f, 0.94f, 4.8f, 1f, 0.55f, 0.45f, 0.04f, 0.20f, 0.65f, 0.10f, 1.12f, 0.6f, 1.8f);

    companion object {
        fun of(p: Player) = entries[p.index % GameSession.TEAM]
    }
}

/**
 * Lo que separa a la IA de una máquina: pulso con dispersión gaussiana según distancia, punteo y oficio, reparto del
 * tiempo para pensar y fintas que cuelan. El tiro sale después por el mismo solver que el del usuario.
 */
class HumanizedAI(private val session: GameSession, private val next: () -> Float) {

    /** Desvío normal de media cero y varianza uno (Box-Muller) con el azar propio de la IA. */
    fun gauss(): Float = sqrt(-2f * ln(max(next(), 1e-6f))) * cos(MathUtils.PI2 * next())

    /** Llenado en el que [p] soltará el balón. [touch]: el desvío que le tocó en esta pulsación. */
    fun fill(p: Player, skill: AiSkill, touch: Float): Float {
        val type = Archetype.of(p)
        val d = p.hoopDistance
        val pressure = max(session.contest.level(p), CROWD * MathUtils.clamp((1.1f - session.foeOf(p).distanceTo(p)) / 0.4f, 0f, 1f)) +
            // Cayendo hacia atrás se gana aire, pero se pierde pulso.
            if (p.fading) FADE_STRAIN else 0f
        val craft = skill.pulse * (1f - 0.02f * (p.attributes.shot - 4))
        return when {
            // Colgarse del aro no pide la puntería de una bandeja: basta con llegar arriba.
            p.move == Move.DUNK -> (FAR_AIM + touch * SPREAD_DUNK * craft).coerceIn(0.72f, 1.09f)
            d < INSIDE -> (CLOSE_AIM + touch * (SPREAD_IN - 0.03f * pressure) * type.inside * craft).coerceIn(0.36f, 1.09f)
            d < Court.THREE_POINT_RADIUS -> (FAR_AIM + touch * (SPREAD_MID + 0.01f * pressure) * type.mid * craft).coerceIn(0.72f, 1.09f)
            else -> (FAR_AIM + touch * (SPREAD_THREE - 0.05f * pressure) * type.three * craft).coerceIn(0.74f, 1.09f)
        }
    }

    /** Triple amenaza sin ventaja: entre 0.50 y 1.35 s mirando la cancha antes de decidirse. */
    fun thinkTime(p: Player) = min(0.5f + 0.85f * Archetype.of(p).patience * next(), 1.35f)

    /** Probabilidad de saltar ante un amago de tiro: siempre entre el 40 y el 65 %. */
    fun biteChance(p: Player, skill: AiSkill, closeness: Float, recentFakes: Float): Float {
        val raw = 0.38f + 0.12f * skill.aggression + 0.16f * skill.gullible + 0.06f * closeness - 0.05f * recentFakes
        return (raw * Archetype.of(p).bite).coerceIn(0.40f, 0.65f)
    }

    /** Probabilidad de irse con el engaño de una finta de bote. [sell]: lo fresca que llega. */
    fun commitChance(p: Player, skill: AiSkill, sell: Float): Float {
        val raw = 0.42f + 0.35f * skill.gullible + 0.10f * skill.aggression - 1.4f * (1f - sell)
        return (raw * Archetype.of(p).bite).coerceIn(0.20f, 0.85f)
    }

    companion object {
        /** Por debajo de esta distancia todo son dejadas, ganchos y mates. */
        const val INSIDE = 2.3f
        private const val FAR_AIM = ShotSolver.SWEET - 0.005f

        /** Dispersión del pulso sin nadie delante; tapado ya castiga la franja, que se estrecha. */
        private const val SPREAD_DUNK = 0.09f
        private const val SPREAD_IN = 0.205f
        private const val SPREAD_MID = 0.137f
        private const val SPREAD_THREE = 0.172f
        private const val CLOSE_AIM = 0.92f

        /** Lo que incomoda un defensor pegado aunque no salte. */
        private const val CROWD = 0.35f
        private const val FADE_STRAIN = 0.85f
    }
}
