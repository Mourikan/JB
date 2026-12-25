package com.jb.hoops3v3

import com.jb.hoops3v3.gameplay.FallCause
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Observa un partido desde fuera y comprueba con sus propias medidas, no con las del juego, que cada caída tiene motivo
 * y que el control del usuario va a donde debe. Hay que llamar a [before] y [after] alrededor de cada avance.
 */
class MatchAudit(private val session: GameSession) {
    private class Snapshot(var move: Move = Move.NONE, var x: Float = 0f, var z: Float = 0f, var vx: Float = 0f, var vz: Float = 0f, var air: Boolean = false, var fouls: Int = 0)

    private val old = Array(session.players.size) { Snapshot() }
    private val ankles = FloatArray(session.players.size) { -99f }
    private var clock = 0f
    private var current = session.controlled
    private var previous: Player? = null
    private var switchedAt = -9f
    private var passedAt = -9f

    var falls = 0
        private set
    var spontaneous = 0
        private set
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

    fun before() {
        for (p in session.players) old[p.index].let {
            it.move = p.move
            it.x = p.pos.x
            it.z = p.pos.z
            it.vx = p.vel.x
            it.vz = p.vel.z
            it.air = !p.grounded
            it.fouls = p.fouls
        }
    }

    fun after(dt: Float) {
        clock += dt
        for (p in session.players) if (p.move == Move.FALLEN && old[p.index].move != Move.FALLEN) {
            falls++
            if (!explained(p)) spontaneous++
        }
        watchControl()
    }

    private fun explained(p: Player): Boolean {
        val rivals = session.players.filter { it.team != p.team }
        if (rivals.any { it.fouls > old[it.index].fouls }) return true
        val was = old[p.index]
        if (was.air) return rivals.any {
            val r = old[it.index]
            r.air && hypot(r.vx - was.vx, r.vz - was.vz) > 4.6f - TOLERANCE
        }
        val fresh = clock - ankles[p.index] >= 7f - TOLERANCE
        ankles[p.index] = clock
        return fresh && hypot(was.vx, was.vz) > 2.5f - TOLERANCE && rivals.any {
            (it.move == Move.CROSSOVER || it.move == Move.STEP_BACK) && hypot(old[it.index].x - was.x, old[it.index].z - was.z) < 1.5f + 0.05f
        }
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

    private fun hypot(x: Float, z: Float) = sqrt(x * x + z * z)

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
                        if (p.move == Move.FALLEN) failures.add("Caída por contacto normal: rival=$rival quieto=$standing salto=$jumping ángulo=$step")
                        if (p.speed > speed + 0.5f && p.move != Move.DIVE) failures.add("Jugador despedido a ${p.speed} m/s: rival=$rival quieto=$standing salto=$jumping ángulo=$step")
                    }
                    if (failures.size > 5) return
                }
                crashes++
            }
            println("Choques normales: $crashes sin caídas ni rebotes")
        }

        /** Partidos completos entre IA a 240 Hz: todas las caídas deben tener uno de los tres motivos. */
        fun matches(count: Int, failures: MutableList<String>) {
            var falls = 0
            var spontaneous = 0
            var seconds = 0f
            val causes = IntArray(FallCause.entries.size)
            for (game in 1..count) {
                val session = GameSession(MatchConfig(target = 11, userControlled = false, seed = game * 131))
                val audit = MatchAudit(session)
                while (session.match.phase != Phase.OVER && seconds < count * 900f) {
                    audit.before()
                    session.step(Court.DT)
                    audit.after(Court.DT)
                    seconds += Court.DT
                }
                falls += audit.falls
                spontaneous += audit.spontaneous
                session.knockdown.falls.forEachIndexed { i, n -> causes[i] += n }
            }
            val detail = FallCause.entries.joinToString { "${it.name} ${causes[it.ordinal]}" }
            println("$count partidos completos (${seconds.toInt()} s): $falls caídas ($detail), $spontaneous espontáneas")
            if (spontaneous > 0 || causes.sum() != falls) failures.add("$spontaneous caídas espontáneas de $falls")
        }
    }
}
