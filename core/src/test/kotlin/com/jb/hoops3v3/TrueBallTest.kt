package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.GdxNativesLoader
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.BallMode
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** El balón es físico de verdad: en el bote, en el pase, contra los cuerpos y rodando. */
class TrueBallTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        GdxNativesLoader.load()
        dribble()
        stick()
        pass()
        drop()
        match()
    }

    private fun live(seed: Int): GameSession {
        val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = seed))
        while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) session.step(Court.DT)
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) p.place(-6.5f + 2.6f * p.index, 10.8f)
        return session
    }

    /** 120 cuadros botando parado, en carrera, en zigzag y encadenando fintas. */
    private fun dribble() {
        for (kind in listOf("parado", "carrera", "zigzag", "fintas")) {
            val session = live(9000 + kind.length)
            val p = session.players[0]
            for (q in session.players) if (q !== p) q.place(-6.9f + 0.9f * q.index, 1f)
            p.place(0f, 9.6f)
            session.match.onSecured(p)
            session.handler.give(p)
            session.handler.enterHand()
            val ball = session.world.ball
            val before = Vector3()
            var flying = 0
            var total = 0
            var lows = 0
            var low = 9f
            var worst = 0f
            var hits = session.world.floorHits
            var air = 0
            var pull = 0f
            var spin = 9f
            var lost = 0
            for (frame in 0 until 120) for (n in 0 until 4) {
                val t = (frame * 4 + n) * Court.DT
                p.input.moveX = if (kind == "zigzag") (if ((t / 0.5f).toInt() % 2 == 0) 1f else -1f) else 0f
                p.input.moveZ = if (kind == "carrera") -0.7f else if (kind == "zigzag") -0.4f else 0f
                if (kind == "fintas" && p.move == Move.NONE && p.feintCooldown <= 0f && session.handler.dribbling) session.pressSecondary(p)
                session.match.renewClock()
                before.set(ball.vel)
                val bodyHits = session.world.bodyHits
                session.step(Court.DT, brains = false)
                total++
                if (!session.hasBall(p)) { lost++; continue }
                if (session.world.mode != BallMode.SIMULATED_240HZ) continue
                flying++
                low = min(low, ball.pos.y)
                spin = min(spin, ball.omega.len())
                if (session.world.floorHits != hits) {
                    hits = session.world.floorHits
                    lows++
                    worst = max(worst, min(low, ball.pos.y))
                    low = 9f
                } else if (session.world.bodyHits == bodyHits && session.handler.state == BallState.BOUNCE && before.y * ball.vel.y > 0f && abs(ball.vel.y - before.y) < 0.2f) {
                    air++
                    pull += (ball.vel.y - before.y) / Court.DT
                }
            }
            println("BOTE %s: %.1f %% del tiempo en SIMULATED_240HZ, %d botes con el centro a %.3f m como mucho, aceleración en el aire %.2f m/s², |ω| mínima %.1f rad/s, perdido %d pasos".format(
                kind, 100f * flying / total, lows, worst, pull / air, spin, lost))
            // Encadenando fintas sin parar, la palma retiene el balón en cada carga: ahí basta con la mitad.
            verify(flying > (if (kind == "fintas") 0.5f else 0.75f) * total) { "Bote $kind: solo ${100f * flying / total} % simulado" }
            verify(lows >= 3 && worst <= 0.125f) { "Bote $kind: $lows botes, el peor a $worst m" }
            verify(abs(pull / air + Court.GRAVITY) < 0.45f) { "Bote $kind: aceleración ${pull / air}" }
            verify(kind == "parado" || spin > 0f) { "Bote $kind: balón sin giro" }
            verify(lost == 0) { "Bote $kind: se pierde solo ($lost pasos)" }
        }
    }

    /** Tres minutos de palanca a golpes, giros en seco incluidos, y fintas al azar sin defensa: el bote aguanta a un humano nervioso. */
    private fun stick() {
        val dice = java.util.Random(16)
        var lost = 0
        var pounds = 0
        for (round in 0 until 18) {
            val session = live(9300 + round)
            val p = session.players[0]
            for (q in session.players) if (q !== p) q.place(-6.9f + 0.9f * q.index, 1f)
            p.place(0f, 6.5f)
            session.match.onSecured(p)
            session.handler.give(p)
            session.handler.enterHand()
            var turn = 0f
            var x = 0f
            var z = 0f
            repeat(2400) {
                turn -= Court.DT
                if (turn <= 0f) {
                    turn = 0.15f + 0.6f * dice.nextFloat()
                    val way = dice.nextFloat() * 6.283f
                    val push = if (dice.nextInt(6) == 0) 0f else 1f
                    x = push * kotlin.math.cos(way)
                    z = push * kotlin.math.sin(way)
                    if (dice.nextInt(5) == 0) session.pressSecondary(p)
                }
                p.input.moveX = if (abs(p.pos.x) > 5f) -p.pos.x / 5f else x
                p.input.moveZ = if (p.pos.z > 9.5f) -1f else if (p.pos.z < 4f) 1f else z
                session.match.renewClock()
                session.step(Court.DT, brains = false)
                if (!session.hasBall(p)) {
                    lost++
                    session.passes.reset()
                    session.match.onSecured(p)
                    session.handler.give(p)
                    session.handler.enterHand()
                }
            }
            pounds += session.handler.pounds
        }
        println("PALANCA A GOLPES: $pounds botes en 180 s sin defensa, $lost pérdidas")
        verify(lost <= pounds / 100) { "$lost pérdidas sin nadie delante" }
    }

    /** El mismo pase con la línea libre y con un defensor plantado en ella. */
    private fun pass() {
        for (blocked in listOf(false, true)) {
            var arrived = 0
            var bounced = 0
            var simulated = true
            var pull = 0f
            var air = 0
            var turn = 0f
            for (i in 0 until 10) {
                val session = live(9100 + i)
                val from = session.players[0]
                val to = session.players[1]
                val foe = session.players[3]
                from.place(-2.6f, 6f + 0.2f * i)
                to.place(2.6f, 6f + 0.2f * i)
                session.match.onSecured(from)
                session.handler.give(from)
                session.step(Court.DT, brains = false)
                session.passTo(from, to)
                val ball = session.world.ball
                val v = Vector3()
                val before = Vector3()
                for (n in 0 until 240) {
                    if (blocked && session.handler.owner == null && foe.pos.z > 9.5f) foe.place(0.3f, from.pos.z + if (session.passes.active?.low == true) 0f else 0.02f)
                    before.set(ball.vel)
                    val hits = session.world.bodyHits
                    val floor = session.world.floorHits
                    val was = session.handler.owner
                    session.step(Court.DT, brains = false)
                    if (session.handler.owner == null) {
                        simulated = simulated && session.world.mode == BallMode.SIMULATED_240HZ
                        if (session.world.bodyHits != hits && bounced <= i) {
                            bounced++
                            turn += v.set(before).nor().dot(ball.vel.cpy().nor())
                        } else if (was == null && session.world.floorHits == floor && session.world.bodyHits == hits) {
                            air++
                            pull += (ball.vel.y - before.y) / Court.DT
                        }
                    } else if (session.handler.owner === to) {
                        if (!blocked || bounced <= i) arrived++
                        break
                    } else if (n > 60) break
                }
            }
            println("PASE ${if (blocked) "con un defensor en la línea" else "con la línea libre"}: siempre en SIMULATED_240HZ=$simulated, aceleración %.2f m/s², llegan %d/10, rebotan en el cuerpo %d/10%s".format(
                pull / air, arrived, bounced, if (blocked) ", coseno medio del desvío %.2f".format(turn / max(bounced, 1)) else ""))
            verify(simulated) { "Un pase vuela fuera del motor" }
            verify(abs(pull / air + Court.GRAVITY) < 0.45f) { "Pase: aceleración ${pull / air}" }
            if (blocked) verify(bounced >= 9 && turn / bounced < 0.5f) { "El defensor solo desvía $bounced/10 pases" }
            else verify(arrived == 10 && bounced == 0) { "Llegan $arrived/10 pases libres, $bounced chocan" }
        }
    }

    /** Caída libre, rebote y rodadura. */
    private fun drop() {
        val world = TrueBallPhysics240Hz()
        val ball = world.ball
        ball.pos.set(0f, 1.8f, 6f)
        ball.vel.setZero()
        var down = 0f
        val ratios = ArrayList<Float>()
        for (n in 0 until 2400) {
            val falling = -ball.vel.y
            val hits = world.floorHits
            world.step(Court.DT)
            if (falling > 0f) down = falling
            if (world.floorHits != hits && down > 1f) ratios.add(ball.vel.y / down)
        }
        val mean = ratios.average().toFloat()
        ball.pos.set(-5f, Court.R_BALL, 8f)
        ball.vel.set(2.4f, 0f, 0f)
        ball.omega.setZero()
        var last = 9f
        var jumps = 0
        var match = 0f
        var brake = 0f
        var steps = 0
        for (n in 0 until 960) {
            world.step(Court.DT)
            val v = sqrt(ball.vel.x * ball.vel.x + ball.vel.z * ball.vel.z)
            if (v > last + 1e-4f) jumps++
            if (n >= 120 && v > 0.1f) {
                match = max(match, abs(ball.omega.len() * Court.R_BALL / v - 1f))
                brake += (last - v) / Court.DT
                steps++
            }
            last = v
        }
        println("SUELTO: restitución media %.3f en %d botes; rodando frena %.3f m/s² (mu·g = %.3f), |ω|·R/v se aparta un %.1f %% como mucho, %d acelerones".format(
            mean, ratios.size, brake / steps, TrueBallPhysics240Hz.ROLLING_RESISTANCE * Court.GRAVITY, 100f * match, jumps))
        verify(abs(mean - 0.76f) < 0.02f && ratios.size >= 4) { "Restitución $mean en ${ratios.size} botes" }
        verify(jumps == 0 && match < 0.03f && brake / steps in 0.15f..0.40f) { "Rodadura: $jumps acelerones, desfase $match, frenada ${brake / steps}" }
    }

    /** Partidos enteros: ningún salto de posición, ni en las manos ni en el aire. */
    private fun match() {
        var hops = 0
        var worst = 0f
        val where = HashMap<String, Int>()
        val held = LongArray(2)
        var seconds = 0f
        var strays = 0
        var pounds = 0
        for (seed in 1..6) {
            val session = GameSession(MatchConfig(target = 11, userControlled = false, seed = 40 + seed))
            val ball = session.world.ball
            val before = Vector3()
            val was = Vector3()
            var owner: Player? = null
            var clock = 0f
            while (session.match.phase != Phase.OVER && clock < 240f) {
                before.set(ball.pos)
                was.set(ball.vel)
                val phase = session.match.phase
                val state = session.handler.state
                owner = session.handler.owner
                session.step(Court.DT)
                clock += Court.DT
                // El saque recoloca a los seis: no es una jugada.
                if (session.match.phase == Phase.INBOUND_CHECK && phase != Phase.INBOUND_CHECK) continue
                val d = before.dst(ball.pos)
                val speed = was.len() + ball.vel.len()
                worst = max(worst, d)
                if (d > 0.03f + speed * Court.DT) {
                    hops++
                    where.merge("$state>${session.handler.state} ${owner?.move}", 1, Int::plus)
                }
                if (state == BallState.BOUNCE && session.handler.state == BallState.LOOSE && session.steals.pokes == 0 && session.match.phase == Phase.LIVE_PLAY) strays++
            }
            seconds += clock
            pounds += session.handler.pounds
            for (i in 0..1) held[i] += session.world.steps[i]
        }
        println("PARTIDOS: %.0f s, balón en SIMULATED_240HZ el %.0f %%, mayor avance en un paso %.3f m, %d saltos por encima de lo que da su velocidad %s; %d botes, %d perdidos sin robo".format(
            seconds, 100f * held[1] / (held[0] + held[1]), worst, hops, where, pounds, strays))
        verify(hops == 0) { "$hops teletransportes del balón: $where" }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            TrueBallTest(failures).run()
            failures.forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "BALÓN REAL SUPERADO" else "${failures.size} FALLOS")
        }
    }
}
