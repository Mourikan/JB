package com.jb.hoops3v3.gameplay

import com.jb.hoops3v3.physics.Court

enum class Phase {
    /** Saque desde arriba: jugadores colocados y controles en espera. */
    CHECK,
    LIVE,

    /** Tras canasta: solo el que la encajó puede recoger el balón. */
    MADE,
    OVER
}

/** Reglas del 1v1: puntos, posesión, salida del arco y reloj de 12 s. */
class MatchManager {
    val score = IntArray(2)
    var phase = Phase.CHECK
        private set
    var phaseTime = 0f
        private set

    /** Índice del jugador atacante. */
    var possession = 0
        private set
    var mustClear = false
        private set
    var shotClock = SHOT_CLOCK
        private set
    var winner = -1
        private set

    /** El nuevo atacante aún no ha salido del semicírculo tras recoger la canasta. */
    var inboundProtected = false
        private set

    fun restart(first: Int) {
        score.fill(0)
        winner = -1
        startCheck(first)
    }

    fun startCheck(attacker: Int) {
        possession = attacker
        mustClear = false
        inboundProtected = false
        shotClock = SHOT_CLOCK
        enter(Phase.CHECK)
    }

    fun step(dt: Float, owner: Player?) {
        phaseTime += dt
        if (phase == Phase.CHECK && phaseTime >= CHECK_TIME) enter(Phase.LIVE)
        if (phase != Phase.LIVE || owner == null) return
        shotClock = (shotClock - dt).coerceAtLeast(0f)
        if (mustClear && owner.grounded && owner.hoopDistance > Court.THREE_POINT_RADIUS) mustClear = false
        if (inboundProtected && owner.hoopDistance > Court.NO_CHARGE_RADIUS) inboundProtected = false
    }

    val clockExpired: Boolean get() = phase == Phase.LIVE && shotClock <= 0f

    /** Tras canasta solo recoge el nuevo atacante. */
    fun mayPickUp(player: Int) = when (phase) {
        Phase.LIVE -> true
        Phase.MADE -> player == possession
        else -> false
    }

    val pickupOverdue: Boolean get() = phase == Phase.MADE && phaseTime > PICKUP_LIMIT

    /** Alguien aseguró el balón. Devuelve verdadero si cambia la posesión. */
    fun onSecured(player: Player): Boolean {
        shotClock = SHOT_CLOCK
        if (phase == Phase.MADE) {
            enter(Phase.LIVE)
            inboundProtected = true
            mustClear = player.hoopDistance <= Court.THREE_POINT_RADIUS
            return false
        }
        if (player.index == possession) return false
        possession = player.index
        mustClear = player.hoopDistance <= Court.THREE_POINT_RADIUS
        return true
    }

    /** Canasta. Devuelve los puntos concedidos: 0 si el balón no se había sacado del arco. */
    fun onBasket(value: Int): Int {
        val points = if (mustClear) 0 else value
        score[possession] += points
        if (score[possession] >= TARGET) {
            winner = possession
            enter(Phase.OVER)
            return points
        }
        possession = 1 - possession
        mustClear = true
        shotClock = SHOT_CLOCK
        enter(Phase.MADE)
        return points
    }

    private fun enter(next: Phase) {
        phase = next
        phaseTime = 0f
    }

    companion object {
        const val TARGET = 11
        const val SHOT_CLOCK = 12f
        private const val CHECK_TIME = 0.9f
        private const val PICKUP_LIMIT = 6f
    }
}
