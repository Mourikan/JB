package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.max

/** Cada momento táctico: ritmo del juego mientras dura, segundos reales de vida, cierre exacto del anillo y acercamiento de cámara. */
enum class ClutchKind(val scale: Float, val life: Float, val perfect: Float, val closeUp: Float, val label: String) {
    /** Un rival tira delante del jugador del usuario. */
    BLOCK(0.25f, 0.60f, 0.42f, 1f, "¡BLOQUEA!"),
    REBOUND(0.35f, 0.50f, 0.36f, 1f, "¡REBOTE!"),
    STEAL_WINDOW_REAL(0.55f, 0.42f, 0.42f, 0f, "¡ROBAR!"),

    /** El mismo indicador, pero el balón es un cebo. */
    STEAL_WINDOW_BAIT(0.55f, 0.42f, 0.42f, 0f, "¡ROBAR!"),

    /** Tira el usuario con un rival encima: solo cámara, la barra va a su ritmo de siempre. */
    PRESSURE(1f, 0.60f, 0.60f, 0.8f, "");

    val slow: Boolean get() = scale < 1f
    val trap: Boolean get() = this == STEAL_WINDOW_REAL || this == STEAL_WINDOW_BAIT
}

/**
 * La única ventana de cámara lenta que puede haber abierta. Vive en la simulación pero cuenta segundos reales: cada paso
 * dura `dt / timeScale`. Un toque o el tiempo la cierran, y entre dos lentas pasan siempre [COOLDOWN] segundos.
 */
class ClutchWindow(private val session: GameSession) {
    var kind: ClutchKind? = null
        private set

    /** Segundos reales abierta. */
    var clock = 0f
        private set

    /** Segundos reales que faltan para poder abrir otra lenta. */
    var cooldown = 0f
        private set

    /** Los dos que se la juegan. */
    var attacker: Player? = null
        private set
    var defender: Player? = null
        private set

    /** Donde va el anillo. */
    val point = Vector3()

    /** Ventanas abiertas de cada clase desde el inicio. */
    val opened = IntArray(ClutchKind.entries.size)

    val open: Boolean get() = kind != null

    fun isOpen(which: ClutchKind) = kind == which

    /** Segundos reales abierta en el instante que se dibuja. */
    val shown: Float get() = clock + session.pendingReal

    internal fun ready(which: ClutchKind) = kind == null && session.controlled != null && (!which.slow || cooldown <= 0f)

    internal fun begin(which: ClutchKind, attacker: Player, defender: Player, at: Vector3): Boolean {
        if (!ready(which)) return false
        kind = which
        clock = 0f
        this.attacker = attacker
        this.defender = defender
        point.set(at)
        opened[which.ordinal]++
        return true
    }

    /** Puntería del toque en este instante, 0..100. */
    fun precision(): Float = kind?.let { precision(shown - it.perfect) } ?: 0f

    internal fun close() {
        val was = kind ?: return
        if (was.slow) cooldown = COOLDOWN
        kind = null
        attacker = null
        defender = null
    }

    /** Verdadero si la ventana acaba de agotarse sin toque. */
    internal fun step(real: Float): ClutchKind? {
        val now = kind
        if (now == null) {
            cooldown = max(0f, cooldown - real)
            return null
        }
        clock += real
        if (session.match.phase != Phase.LIVE_PLAY) {
            close()
            return null
        }
        if (clock < now.life) return null
        close()
        return now
    }

    companion object {
        const val COOLDOWN = 2.2f

        /** Error de toque, en segundos reales, que ya no vale nada. */
        const val MISS = 0.26f

        /** Un toque que llega con el anillo recién salido iba para otra cosa. */
        const val REFLEX = 0.12f

        fun precision(error: Float) = 100f * MathUtils.clamp(1f - abs(error) / MISS, 0f, 1f)
    }
}
