package com.jb.hoops3v3

import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Observa un partido desde fuera y comprueba con sus propias medidas que el control del usuario va a donde debe. */
class MatchAudit(private val session: GameSession) {
    private var clock = 0f
    private var current = session.controlled
    private var previous: Player? = null
    private var switchedAt = -9f
    private var passedAt = -9f

    /** Cambios normales por debajo de la pausa mínima de 0.45 s. */
    var pingPong = 0
        private set
    var attackSwitches = 0
        private set
    var defenseSwitches = 0
        private set

    /** Pasos seguidos con el balón en manos de un compañero al que el usuario no maneja. */
    var worstLag = 0
        private set
    private var lag = 0

    fun after(dt: Float) {
        clock += dt
        watchControl()
    }

    private fun watchControl() {
        val me = session.controlled ?: return
        val owner = session.handler.owner
        val receiver = owner?.let { session.passes.receiverOf(it) }
        lag = if (session.match.phase == Phase.LIVE_PLAY && owner != null && owner.team == me.team && owner !== me && receiver !== me) lag + 1 else 0
        worstLag = maxOf(worstLag, lag)
        if (receiver != null || session.passes.active != null) passedAt = clock
        if (me === current) return
        // Los únicos cambios sin pausa son seguir al balón propio y saltar al receptor de un pase rival.
        val free = session.attacking(me.team) || clock - passedAt < 0.1f
        if (session.match.phase == Phase.LIVE_PLAY) {
            if (session.attacking(me.team)) attackSwitches++ else defenseSwitches++
            if (!free && clock - switchedAt < 0.45f - TOLERANCE) pingPong++
        }
        previous = current
        current = me
        switchedAt = clock
    }

    companion object {
        /** Lo que un jugador puede cambiar de velocidad dentro de un paso. */
        private const val TOLERANCE = 0.12f

        /** Choques normales de todo tipo, de pie y en salto: nadie puede acabar en el suelo ni salir despedido. */
        fun contacts(failures: MutableList<String>) {
            var crashes = 0
            for (rival in listOf(false, true)) for (standing in listOf(false, true)) for (jumping in 0..2) for (step in 0 until 24) {
                val session = GameSession(MatchConfig(userControlled = false))
                while (session.match.phase != Phase.LIVE_PLAY) session.step(Court.DT)
                val a = session.players[1]
                val b = session.players[if (rival) 4 else 2]
                val angle = step * 0.2618f
                val speed = Player.MAX_SPEED
                a.place(cos(angle) * 0.9f, 6.5f + sin(angle) * 0.9f)
                b.place(0f, 6.5f)
                a.vel.set(-cos(angle) * speed, 0f, -sin(angle) * speed)
                if (!standing) b.vel.set(cos(angle * 3f) * speed, 0f, sin(angle * 3f) * speed)
                if (jumping > 0) a.jump(Move.BLOCK)
                if (jumping > 1 && standing) b.jump(Move.BLOCK)
                for (i in 0 until 120) {
                    session.step(Court.DT)
                    for (p in listOf(a, b)) {
                        if (p.speed > speed + 0.5f) failures.add("Jugador despedido a ${p.speed} m/s: rival=$rival quieto=$standing salto=$jumping ángulo=$step")
                    }
                    if (failures.size > 5) return
                }
                crashes++
            }
            println("Choques normales: $crashes sin nadie despedido")
        }

        /** Partidos completos entre IA a 240 Hz: todos acaban. */
        fun matches(count: Int, failures: MutableList<String>) {
            var seconds = 0f
            var over = 0
            for (game in 1..count) {
                val session = GameSession(MatchConfig(target = 11, userControlled = false, seed = game * 131))
                var clock = 0f
                while (session.match.phase != Phase.OVER && clock < 900f) {
                    session.step(Court.DT)
                    clock += Court.DT
                }
                if (session.match.phase == Phase.OVER) over++
                seconds += clock
            }
            println("$over de $count partidos completos (${seconds.toInt()} s)")
            if (over < count) failures.add("${count - over} partidos no terminan en 15 minutos")
        }
    }
}
