package com.jb.hoops3v3.gameplay

import com.jb.hoops3v3.physics.Court

enum class Phase {
    /** Saque desde arriba: jugadores colocados y controles en espera. */
    CHECK,
    LIVE,

    /** Tras canasta: solo el equipo que la encajó puede recoger el balón. */
    MADE,

    /** Juego parado por falta, fuera o violación; al terminar se saca desde arriba. */
    DEAD,
    OVER
}

/** Reglas por equipos: puntos hasta la meta, posesión, salida del arco y reloj de posesión. */
class MatchManager(val target: Int) {
    val score = IntArray(2)
    var phase = Phase.CHECK
        private set
    var phaseTime = 0f
        private set

    /** Equipo atacante. */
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

    /** Equipo que saca cuando termine [Phase.DEAD]. */
    var nextAttack = 0
        private set

    fun restart(first: Int) {
        score.fill(0)
        winner = -1
        startCheck(first)
    }

    fun startCheck(team: Int) {
        possession = team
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
        if (inboundProtected && owner.hoopDistance > Court.NO_CHARGE_RADIUS + 0.6f) inboundProtected = false
    }

    val clockExpired: Boolean get() = phase == Phase.LIVE && shotClock <= 0f

    fun mayPickUp(player: Player) = when (phase) {
        Phase.LIVE -> true
        Phase.MADE -> player.team == possession
        else -> false
    }

    val pickupOverdue: Boolean get() = phase == Phase.MADE && phaseTime > PICKUP_LIMIT
    val deadOver: Boolean get() = phase == Phase.DEAD && phaseTime > DEAD_TIME

    /** Alguien aseguró el balón. Devuelve verdadero si cambia la posesión. */
    fun onSecured(player: Player): Boolean {
        if (phase == Phase.MADE) {
            enter(Phase.LIVE)
            shotClock = SHOT_CLOCK
            inboundProtected = true
            mustClear = player.hoopDistance <= Court.THREE_POINT_RADIUS
            return false
        }
        if (player.team == possession) return false
        possession = player.team
        shotClock = SHOT_CLOCK
        mustClear = player.hoopDistance <= Court.THREE_POINT_RADIUS
        return true
    }

    /** Rebote ofensivo: reloj nuevo sin cambio de posesión. */
    fun renewClock() {
        shotClock = SHOT_CLOCK
    }

    /** Canasta. Devuelve los puntos concedidos: 0 si el balón no se había sacado del arco. */
    fun onBasket(value: Int): Int {
        val points = if (mustClear) 0 else value
        score[possession] += points
        if (score[possession] >= target) {
            finish(possession)
            return points
        }
        possession = 1 - possession
        mustClear = true
        shotClock = SHOT_CLOCK
        enter(Phase.MADE)
        return points
    }

    /** Para el juego; saca [team] desde arriba del arco. */
    fun stop(team: Int) {
        nextAttack = team
        enter(Phase.DEAD)
    }

    fun finish(team: Int) {
        winner = team
        enter(Phase.OVER)
    }

    private fun enter(next: Phase) {
        phase = next
        phaseTime = 0f
    }

    companion object {
        const val SHOT_CLOCK = 14f
        private const val CHECK_TIME = 0.9f
        private const val DEAD_TIME = 1.5f
        private const val PICKUP_LIMIT = 6f
    }
}
