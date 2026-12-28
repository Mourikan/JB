package com.jb.hoops3v3.gameplay

import com.jb.hoops3v3.physics.Court

enum class Phase {
    /** Saque desde arriba del arco: jugadores colocados y el sacador con el balón en las manos. */
    INBOUND_CHECK,
    LIVE_PLAY,

    /** Canasta recién anotada: marcador, festejo y público antes de recolocar a los seis. */
    SCORE_CELEBRATION,

    /** Juego parado por falta, fuera o violación; al terminar se saca desde arriba. */
    DEAD,
    OVER
}

/** Reglas por equipos: puntos hasta la meta, posesión, salida del arco y reloj de posesión. */
class MatchManager(val target: Int) {
    val score = IntArray(2)
    var phase = Phase.INBOUND_CHECK
        private set
    var phaseTime = 0f
        private set

    /** Equipo atacante. */
    var possession = 0
        private set
    var mustClear = false
        private set

    /** Veces que un balón recién ganado ha cruzado el arco hacia fuera. Contador monótono. */
    var clears = 0
        private set
    var shotClock = SHOT_CLOCK
        private set
    var winner = -1
        private set

    /** La última canasta pasó de 21 y devolvió al equipo a 15. */
    var busted = false
        private set

    /** Equipo que saca cuando termine [Phase.DEAD]. */
    var nextAttack = 0
        private set

    /** Partido a 21 con la regla mexicana: hay que clavar 21 exactos. */
    val exact: Boolean get() = target == EXACT_TARGET

    /** Al equipo le queda un punto y un tiro de dos lo devolvería a 15. */
    fun onEdge(team: Int) = exact && score[team] == EXACT_TARGET - 1

    fun restart(first: Int) {
        score.fill(0)
        winner = -1
        busted = false
        startCheck(first)
    }

    fun startCheck(team: Int) {
        possession = team
        mustClear = false
        shotClock = SHOT_CLOCK
        enter(Phase.INBOUND_CHECK)
    }

    /** El saque ya salió de las manos. */
    fun goLive() {
        if (phase == Phase.INBOUND_CHECK) enter(Phase.LIVE_PLAY)
    }

    fun step(dt: Float, owner: Player?) {
        phaseTime += dt
        if (phase != Phase.LIVE_PLAY || owner == null) return
        shotClock = (shotClock - dt).coerceAtLeast(0f)
        if (mustClear && owner.grounded && owner.hoopDistance > Court.THREE_POINT_RADIUS) {
            mustClear = false
            clears++
        }
    }

    val clockExpired: Boolean get() = phase == Phase.LIVE_PLAY && shotClock <= 0f
    val celebrationOver: Boolean get() = phase == Phase.SCORE_CELEBRATION && phaseTime >= CelebrationDirector.DURATION
    val deadOver: Boolean get() = phase == Phase.DEAD && phaseTime > DEAD_TIME

    /** Alguien aseguró el balón. Devuelve verdadero si cambia la posesión. */
    fun onSecured(player: Player): Boolean {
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

    /** Canasta. Devuelve los puntos del tiro: 0 si el balón no se había sacado del arco. Saca siempre el que la encajó. */
    fun onBasket(value: Int): Int {
        busted = false
        if (mustClear) {
            stop(1 - possession)
            return 0
        }
        val total = score[possession] + value
        busted = exact && total > EXACT_TARGET
        score[possession] = if (busted) BUST_SCORE else total
        if (!busted && total >= target) {
            finish(possession)
            return value
        }
        possession = 1 - possession
        enter(Phase.SCORE_CELEBRATION)
        return value
    }

    /** Punto directo por falta en bonus. Nunca se pasa de la meta: con uno menos, gana clavándola. */
    fun award(team: Int) {
        if (winner >= 0) return
        score[team] = minOf(score[team] + 1, target)
        if (score[team] == target) finish(team)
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
        const val EXACT_TARGET = 21
        const val BUST_SCORE = 15
        private const val DEAD_TIME = 1.5f
    }
}
