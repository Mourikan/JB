package com.jb.hoops3v3

import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.min

/** Robo físico e IA humana contra el motor real de 240 Hz. */
class DefenseTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        covered()
        exposed()
        cutPass()
        penalties()
        human()
    }

    private fun live(seed: Int): GameSession {
        val session = GameSession(MatchConfig(userControlled = false, seed = seed))
        while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) session.step(Court.DT)
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) p.place(-6.5f + 2.6f * p.index, 10.6f)
        return session
    }

    /** Un paso con los dos protagonistas clavados y mirando a donde se pide; solo se mueven manos y balón. */
    private fun hold(session: GameSession, p: Player, x: Float, z: Float, yaw: Float) {
        p.pos.set(x, 0f, z)
        p.vel.setZero()
        p.yaw = yaw
        p.input.moveX = 0f
        p.input.moveZ = 0f
    }

    /** Treinta manotazos contra un balón tapado: por la espalda, por el lado contrario y con el cuerpo puesto. */
    private fun covered() {
        var stolen = 0
        var fouls = 0
        var whiffs = 0
        for (i in 0 until 30) {
            val session = live(100 + i)
            val thief = session.players[0]
            val victim = session.players[3]
            val gap = 0.76f + 0.05f * (i / 3)
            victim.place(0f, 6f)
            session.handler.give(victim)
            // Defensor en el eje z; el atacante le da la espalda o el hombro contrario a la mano que bota.
            val turn = floatArrayOf(Math.PI.toFloat(), Math.PI.toFloat() * 0.75f, -Math.PI.toFloat() * 0.75f)[i % 3]
            val toThief = Math.PI.toFloat()
            repeat(90 + i * 7) {
                hold(session, victim, 0f, 6f, toThief + turn)
                victim.input.body = i % 2 == 0
                // Siempre con la mano lejana: el defensor llega por -z.
                victim.handSide = if (victim.right.z >= 0f) 1f else -1f
                session.step(Court.DT, brains = false)
            }
            thief.place(0f, 6f - gap)
            hold(session, thief, 0f, 6f - gap, 0f)
            val before = thief.fouls
            session.pressSecondary(thief)
            verify(thief.move == Move.STEAL) { "El manotazo $i no sale" }
            for (step in 0 until 70) {
                hold(session, victim, 0f, 6f, toThief + turn)
                victim.input.body = i % 2 == 0
                session.step(Court.DT, brains = false)
                if (session.match.phase != Phase.LIVE_PLAY) break
            }
            if (session.steals.pokes > 0 || session.handler.owner?.team == 0) stolen++
            if (thief.fouls > before) fouls++ else whiffs++
        }
        println("Robo con balón tapado: $stolen/30 con éxito ($fouls faltas, $whiffs al aire)")
        verify(stolen == 0) { "$stolen robos a través del cuerpo" }
        verify(fouls > 0) { "Ningún manotazo pegado al cuerpo fue falta" }
    }

    /** Cambio de mano por delante en las narices del defensor: el balón sale despedido desde donde estaba. */
    private fun exposed() {
        var pokes = 0
        var slowest = 99f
        var fastest = 0f
        var jump = 0f
        var taken = 0
        for (i in 0 until 30) {
            val session = live(300 + i)
            val thief = session.players[0]
            val victim = session.players[3]
            val gap = 1.0f + 0.03f * (i % 6)
            victim.place(0f, 6f)
            session.handler.give(victim)
            val toThief = Math.PI.toFloat()
            repeat(120 + 11 * i) {
                hold(session, victim, 0f, 6f, toThief)
                victim.input.body = false
                victim.handSide = if (i % 2 == 0) 1f else -1f
                session.step(Court.DT, brains = false)
            }
            thief.place(0f, 6f - gap)
            // Cruza el balón y el defensor mete la mano al verlo salir.
            victim.beginDribble(Dribble.CROSSOVER_FRONT, if (i % 2 == 0) 1f else -1f, 0f)
            session.handler.cross()
            for (step in 0 until 110) {
                if (step == 18) session.pressSecondary(thief)
                val x = session.world.ball.pos.x
                val y = session.world.ball.pos.y
                val z = session.world.ball.pos.z
                hold(session, thief, 0f, 6f - gap, 0f)
                if (session.hasBall(victim)) hold(session, victim, 0f, 6f, toThief)
                session.step(Court.DT, brains = false)
                if (session.steals.pokes == 0) continue
                val ball = session.world.ball
                val speed = ball.vel.len()
                pokes++
                slowest = min(slowest, speed)
                fastest = max(fastest, speed)
                jump = max(jump, ball.pos.dst(x, y, z))
                if (session.handler.owner != null || session.handler.state != BallState.LOOSE) taken++
                verify(!session.hasBall(victim) && victim.recovery > 0.2f) { "El atacante no pierde el control" }
                break
            }
        }
        println("Robo en crossover expuesto: $pokes/30 desvíos, balón a %.2f-%.2f m/s, salto máximo %.3f m por paso, $taken directos a la mano".format(slowest, fastest, jump))
        verify(pokes >= 15) { "Solo $pokes desvíos en 30 crossovers descuidados" }
        verify(pokes == 0 || slowest > 2f && fastest < 5.6f) { "Desvíos fuera de rango: $slowest-$fastest m/s" }
        verify(jump < 0.08f && taken <= 3) { "El balón se teletransporta: $jump m, $taken a la mano" }
    }

    /** Pase rival que pasa al alcance de la mano. */
    private fun cutPass() {
        var cut = 0
        for (i in 0 until 12) {
            val session = live(700 + i)
            val from = session.players[3]
            val to = session.players[4]
            val thief = session.players[0]
            from.place(-3f, 7f)
            to.place(3f, 7f)
            session.handler.give(from)
            session.step(Court.DT)
            session.passTo(from, to)
            for (step in 0 until 240) {
                if (thief.grounded) hold(session, thief, 0f, 7f - 0.35f - 0.06f * i, 0f)
                session.step(Court.DT)
                val ball = session.world.ball.pos
                if (session.passes.active != null && ball.x > -1.4f && thief.move == Move.NONE && thief.recovery <= 0f) session.pressSecondary(thief)
                if (session.steals.intercepts + session.steals.pokes > 0) {
                    cut++
                    break
                }
                if (session.handler.owner != null && session.handler.owner !== from) break
            }
        }
        println("Pases cortados con la mano: $cut/12")
        verify(cut > 0) { "Ningún pase se puede desviar" }
    }

    /** Fallar vende al defensor 0.42 s; insistir contra el cuerpo es falta. */
    private fun penalties() {
        val session = live(900)
        val thief = session.players[0]
        thief.place(0f, 5f)
        session.pressSecondary(thief)
        while (thief.move == Move.STEAL) session.step(Court.DT)
        verify(thief.recovery > 0.40f) { "Un manotazo al aire solo cuesta ${thief.recovery} s" }
        var steps = 0
        while (!thief.balanced && steps++ < 400) session.step(Court.DT)
        verify(steps in 97..105) { "La penalización dura ${steps * Court.DT} s" }
    }

    private fun human() {
        val open = HumanShots.shoot(150, 6.95f, false, 5000)
        val hard = HumanShots.shoot(150, 6.95f, true, 5000)
        println("IA humana, triples: ${open.made}/150 solo, ${hard.made}/150 punteado (${open.rim + hard.rim} fallos tocan el aro)")
        verify(open.rate in 30f..45f) { "La IA mete el ${open.rate}% de los triples solo" }
        verify(hard.rate in 10f..25f) { "La IA mete el ${hard.rate}% de los triples punteados" }
        // Bajo el aro el defensor salta a la vez y desde debajo: con mano y antebrazo físicos, casi todo lo que cambia es tapón.
        val list = listOf(Triple("bajo aro", 1.2f, 68f..84f to 12f..48f), Triple("media", 4.5f, 48f..64f to 18f..32f))
        for ((name, distance, range) in list) {
            val alone = HumanShots.shoot(450, distance, false, 9000)
            val guarded = HumanShots.shoot(450, distance, true, 9000)
            println("IA humana, $name: %.0f%% solo, %.0f%% punteado".format(alone.rate, guarded.rate))
            verify(alone.rate in range.first && guarded.rate in range.second) { "Porcentajes de $name fuera de lo humano: ${alone.rate} / ${guarded.rate}" }
        }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            DefenseTest(failures).run()
            failures.forEach { println("FALLO: $it") }
            println("Fallos: ${failures.size}")
        }
    }
}
