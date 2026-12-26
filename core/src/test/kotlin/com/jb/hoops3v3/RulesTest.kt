package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Contest
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.MatchManager
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.ShotSolver
import com.jb.hoops3v3.physics.BallisticShotSolver
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import com.jb.hoops3v3.physics.ScoreDetector
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Comprobaciones numéricas de balística, reglas y estados contra el motor real de 240 Hz. */
class RulesTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        ballistics()
        gestures()
        twentyOne()
        detector()
        backboard()
        stoppages()
        cancelled()
        inbounds()
    }

    /** Veinte puntos de tiro: esquinas, alas y frontal de tres, media distancia y pintura. */
    private val spots = listOf(
        -6.95f to 1.7f, 6.95f to 1.7f, -6.6f to 4.2f, 6.6f to 4.2f, -5.0f to 6.7f, 5.0f to 6.7f, -2.5f to 8.2f, 2.5f to 8.2f, 0f to 8.5f, 0f to 9.6f,
        -4.5f to 2.2f, 4.5f to 2.2f, -3.2f to 5.0f, 3.2f to 5.0f, 0f to 6.0f, 0f to 4.8f, -1.5f to 3.2f, 1.5f to 3.2f, 0f to 3.0f, 1.0f to 2.4f
    )

    private class Flight(val scored: Boolean, val rim: Boolean, val board: Boolean, val fence: Boolean, val top: Float, val miss: Float, val entry: Float)

    /** Vuela un tiro con ese llenado desde ahí en el mundo completo. [miss]: metros largos (+) o cortos (-) al cruzar el aro. */
    private fun fly(x: Float, z: Float, fill: Float, height: Float = 2.95f): Flight {
        val world = TrueBallPhysics240Hz()
        val ball = world.ball
        ball.pos.set(x, height, z)
        ShotSolver().launch(ball, fill, 0f, 1f)
        val detector = ScoreDetector()
        val distance = Court.distanceToHoop(x, z)
        var scored = false
        var top = 0f
        var miss = Float.NaN
        var entry = 0f
        for (i in 0 until 1200) {
            ball.prevPos.set(ball.pos)
            world.step(Court.DT)
            top = maxOf(top, ball.pos.y)
            // Tras tocar aro o tablero el cruce ya no mide la fuerza del tiro.
            if (miss.isNaN() && world.hoopHits == 0 && ball.vel.y < 0f && ball.prevPos.y >= Court.HOOP_Y && ball.pos.y < Court.HOOP_Y) {
                miss = ((ball.pos.x - x) * (Court.HOOP_X - x) + (ball.pos.z - z) * (Court.HOOP_Z - z)) / distance - distance
                entry = Math.toDegrees(kotlin.math.atan2(-ball.vel.y.toDouble(), kotlin.math.hypot(ball.vel.x, ball.vel.z).toDouble())).toFloat()
            }
            if (detector.step(ball.prevPos, ball.pos)) scored = true
            if (world.floorHits > 0) break
        }
        return Flight(scored, world.hoopHits - world.boardHits > 0, world.boardHits > 0, world.fenceHits > 0, top, miss, entry)
    }

    private fun ballistics() {
        var clean = 0
        var worst = 0f
        var entries = 0
        val solver = BallisticShotSolver()
        for ((x, z) in spots) {
            solver.solvePerfectShot(Vector3(x, 2.95f, z), ShotSolver.RIM, ShotSolver.BACKSPIN)
            worst = maxOf(worst, solver.error)
            if (solver.entry in 48f..53f) entries++
            val shot = fly(x, z, ShotSolver.SWEET)
            if (shot.scored && !shot.rim && !shot.board) clean++
            else failures.add("Tiro perfecto fallado desde ($x, $z): ${shot.scored} aro=${shot.rim} tablero=${shot.board}")
        }
        println("Balística: $clean/${spots.size} perfectos limpios, error máximo ${"%.4f".format(worst)} m, entrada 48-53° en $entries/${spots.size}")
        verify(worst < BallisticShotSolver.TOLERANCE) { "El solver no converge: $worst m" }
        verify(entries == spots.size) { "Ángulo de entrada fuera de 48-53°" }

        var short = 0
        var long = 0
        var lucky = 0
        for ((x, z) in spots) {
            val weak = fly(x, z, 0.50f)
            if (!weak.scored && (weak.miss.isNaN() || weak.miss < 0f)) short++ else failures.add("El 50 % no se queda corto desde ($x, $z): ${weak.miss}")
            val strong = fly(x, z, 1.08f)
            if (strong.scored) lucky++
            if ((strong.rim || strong.board) && strong.top < 8f && (strong.miss.isNaN() || strong.miss > 0f)) long++
            else failures.add("El 108 % no golpea aro o tablero desde ($x, $z): aro=${strong.rim} tablero=${strong.board} techo=${strong.top}")
        }
        println("Temprano 0.50: $short/${spots.size} cortos. Sobrecarga 1.08: $long/${spots.size} largos contra aro o tablero ($lucky entran de rebote)")
    }

    private fun live(config: MatchConfig = MatchConfig(userControlled = false)): GameSession {
        val session = GameSession(config)
        begin(session)
        return session
    }

    private fun begin(session: GameSession) {
        var left = 2400
        while (session.match.phase != Phase.LIVE_PLAY && left-- > 0) {
            if (session.match.phase == Phase.INBOUND_CHECK && session.controlled?.let { session.hasBall(it) } == true) session.pressPass(session.controlled!!)
            session.step(Court.DT)
        }
        verify(left > 0) { "El partido no arranca: ${session.match.phase}" }
    }

    /** Aparta a todos menos al tirador, que queda en juego vivo con el balón. */
    private fun alone(session: GameSession, x: Float, z: Float): Player {
        var spot = 0
        for (p in session.players) if (p !== session.players[0]) p.place(-7f + 2.8f * spot++, 10.6f)
        val p = session.players[0]
        session.passes.reset()
        p.place(x, z)
        session.handler.give(p)
        if (session.controlled != null) session.takeControl(p)
        return p
    }

    /** Suelta en la franja verde con el jugador de verdad: salto, manos, dejadas y ganchos incluidos. */
    private fun gestures() {
        var made = 0
        var total = 0
        val over = StringBuilder()
        for (i in 0 until 60) {
            val session = live(MatchConfig(userControlled = true))
            val angle = 0.12f + (i % 12) * 0.264f
            val distance = floatArrayOf(0.75f, 1.3f, 2.4f, 4.5f, 7.2f)[i / 12]
            val x = cos(angle) * distance
            val z = Court.HOOP_Z + sin(angle) * distance
            if (abs(x) > 7.2f || z > 10.4f) continue
            val p = alone(session, x, z)
            if (distance == 2.4f) p.vel.set(-x * 1.3f, 0f, (Court.HOOP_Z - z) * 1.3f)
            session.pressPrimary(p)
            var kind = Move.NONE
            var guard = 0
            while (session.handler.owner === p && guard++ < 400) {
                if (p.holdTime < 0f && p.shooting && p.pressClock >= p.clockAt(ShotSolver.SWEET)) session.releasePrimary(p, p.clockAt(ShotSolver.SWEET))
                if (p.shooting) kind = p.move
                session.step(Court.DT)
            }
            var top = 0f
            val before = session.baskets
            for (k in 0 until 700) {
                if (session.baskets != before || session.match.phase != Phase.LIVE_PLAY) break
                session.step(Court.DT)
                top = maxOf(top, session.world.ball.pos.y)
                if (session.handler.owner != null || session.world.floorHits > 0 && session.world.ball.pos.y < 0.5f) break
            }
            total++
            if (session.baskets == before + 1) made++ else over.append(" $kind(%.1f,%.1f)".format(x, z))
        }
        println("Suelta perfecta con jugador real (media, triples, dejadas y ganchos): $made/$total")
        verify(made == total) { "Sueltas perfectas falladas:$over" }
    }

    private fun twentyOne() {
        val bust = MatchManager(21).apply { restart(0); goLive(); score[0] = 20; onBasket(2) }
        verify(bust.score[0] == 15 && bust.busted && bust.winner < 0 && bust.possession == 1) { "20+2 deja ${bust.score[0]}" }
        val win = MatchManager(21).apply { restart(0); goLive(); score[0] = 20; onBasket(1) }
        verify(win.score[0] == 21 && win.winner == 0 && win.phase == Phase.OVER) { "20+1 no gana: ${win.score[0]}" }
        val pair = MatchManager(21).apply { restart(0); goLive(); score[0] = 19; onBasket(2) }
        verify(pair.score[0] == 21 && pair.winner == 0) { "19+2 no gana" }
        val short = MatchManager(11).apply { restart(0); goLive(); score[0] = 10; onBasket(2) }
        verify(short.score[0] == 12 && short.winner == 0) { "La regla de 21 se cuela en partidos a 11" }
        println("Regla 21: 20+2 -> ${bust.score[0]}, 20+1 -> ${win.score[0]} y victoria")
    }

    private fun detector() {
        val d = ScoreDetector()
        val a = Vector3(0f, 3.2f, Court.HOOP_Z)
        val b = Vector3(0f, 3.0f, Court.HOOP_Z)
        val c = Vector3(0f, 2.7f, Court.HOOP_Z)
        verify(!d.step(a, b) && d.step(b, c)) { "Una canasta limpia no cuenta" }
        verify(!d.step(a, b) && !d.step(b, c)) { "La misma canasta cuenta dos veces" }
        repeat(260) { d.tick(Court.DT) }
        d.step(c, b)
        d.step(b, a)
        verify(!d.step(a, b) && !d.step(b, c)) { "Cuenta un balón que entró por debajo" }
        d.reset()
        verify(!d.step(a, b) && d.step(b, c)) { "Tras reiniciar no cuenta" }
    }

    /** Balonazos a todo tipo de velocidades contra las dos caras y balones posados sobre el hierro. */
    private fun backboard() {
        var through = 0
        for (speed in 5..60 step 5) for (row in 0 until 6) for (column in 0 until 7) for (face in -1..1 step 2) {
            val world = TrueBallPhysics240Hz()
            val x = -0.78f + column * 0.26f
            val y = 3.02f + row * 0.16f
            world.ball.pos.set(x, y, Court.BOARD_Z + face * 0.6f)
            world.ball.vel.set(0f, 0f, -face * speed.toFloat())
            for (i in 0 until 60) {
                world.step(Court.DT)
                val p = world.ball.pos
                if ((p.z - Court.BOARD_Z) * face < 0f && abs(p.x) < 0.9f && p.y in 2.9f..3.95f) {
                    through++
                    break
                }
            }
        }
        verify(through == 0) { "$through balonazos atraviesan el tablero" }
        var stuck = 0
        for (i in 0 until 120) {
            val world = TrueBallPhysics240Hz()
            val a = i * 0.0524f
            val r = if (i % 2 == 0) 0.23f else 0.30f
            world.ball.pos.set(sin(a) * r, 3.05f + 0.131f, Court.HOOP_Z + cos(a) * r)
            if (i % 5 == 0) world.ball.pos.set(-0.5f + i * 0.008f, 4.08f, Court.BOARD_Z)
            if (i % 7 == 0) world.ball.pos.set(0f, 3.17f, Court.BOARD_Z + 0.125f)
            for (k in 0 until 240 * 6) world.step(Court.DT)
            if (world.ball.pos.y > 2f) stuck++
        }
        verify(stuck == 0) { "$stuck balones se quedan encima del aro o el tablero" }
        println("Tablero: 1008 balonazos hasta 60 m/s, $through lo atraviesan; $stuck/120 balones atascados")
    }

    /** Fuera, expulsión y falta: el partido siempre vuelve a un saque limpio. */
    private fun stoppages() {
        for ((x, z, vx, vz) in listOf(listOf(7f, 5f, 9f, 0f), listOf(-7f, 5f, -9f, 0f), listOf(5f, 0.5f, 0f, -9f), listOf(0f, 10.5f, 0f, 9f))) {
            val session = live()
            val p = alone(session, 0f, 6f)
            session.dropBall(p)
            session.world.ball.pos.set(x, 1.6f, z)
            session.world.ball.vel.set(vx, 3f, vz)
            var far = 0f
            for (i in 0 until 240 * 2) {
                session.step(Court.DT)
                if (session.match.phase == Phase.DEAD) break
                far = maxOf(far, abs(session.world.ball.pos.x))
            }
            verify(session.match.phase == Phase.DEAD && session.match.nextAttack == 1) { "Balón fuera por ($x, $z) sin pitar" }
            begin(session)
            verify(session.match.possession == 1) { "Tras FUERA no saca el rival" }
        }
        val session = live(MatchConfig(userControlled = true))
        repeat(5) {
            begin(session)
            alone(session, 0f, 6f)
            session.fouls.call(session.players[0], session.players[3])
            session.step(Court.DT)
        }
        begin(session)
        verify(!session.players[0].active && session.controlled!!.active && session.activeCount(0) == 2) { "La quinta falta no expulsa bien" }
        for (p in session.players) verify(p.holdTime < 0f && p.guardPress < 0f) { "Estado sucio tras la expulsión en ${p.index}" }
        println("Fuera por las cuatro líneas, 5 faltas y expulsión: saque limpio siempre")
    }

    /** Pausa o gesto del sistema con TIRO apretado: nadie se queda cargando ni con el balón pegado. */
    private fun cancelled() {
        for (steps in intArrayOf(10, 30, 60, 100)) {
            val session = live(MatchConfig(userControlled = true))
            val p = alone(session, 0f, 6f)
            session.pressPrimary(p)
            repeat(steps) { session.step(Court.DT) }
            session.cancelPress(p)
            repeat(240) { session.step(Court.DT) }
            verify(p.move != Move.GATHER && !p.shooting || p.grounded.not()) { "TIRO pegado tras cancelar a los $steps pasos: ${p.move}" }
        }
        // Nunca soltar: la barra llega a la sobrecarga y tira sola.
        val session = live(MatchConfig(userControlled = true))
        val p = alone(session, 0f, 6f)
        session.pressPrimary(p)
        var clock = 0f
        while (session.hasBall(p) && clock < 2f) {
            session.step(Court.DT)
            clock += Court.DT
        }
        verify(clock < 1f && session.meter.fill >= 1.09f) { "La sobrecarga no suelta sola: $clock s, ${session.meter.fill}" }
        println("Barra: verde a los ${"%.3f".format(p.clockAt(Contest.OPEN.greenFrom))}-${"%.3f".format(p.clockAt(Contest.OPEN.greenTo))} s, tope a ${"%.3f".format(p.clockAt(1f))} s, suelta sola a ${"%.3f".format(clock)} s")
    }

    /** Partidos enteros: detrás de cada canasta hay festejo y saque del que la encajó, sin atascos. */
    private fun inbounds() {
        var baskets = 0
        var served = 0
        var seconds = 0f
        for (seed in 1..4) {
            val session = GameSession(MatchConfig(target = 21, userControlled = false, seed = seed * 977))
            var last = session.match.phase
            var phaseClock = 0f
            var expected = -1
            var seen = 0
            while (session.match.phase != Phase.OVER && phaseClock < 60f) {
                session.step(Court.DT)
                seconds += Court.DT
                phaseClock += Court.DT
                val now = session.match.phase
                if (now == Phase.INBOUND_CHECK && last != now) {
                    if (expected >= 0) {
                        verify(last == Phase.SCORE_CELEBRATION && session.match.possession == expected) { "Saque equivocado tras canasta" }
                        served++
                        expected = -1
                    }
                    formation(session)
                }
                if (session.baskets != seen) {
                    seen = session.baskets
                    if (now != Phase.OVER) {
                        baskets++
                        expected = session.match.possession
                        verify(now == Phase.SCORE_CELEBRATION) { "Tras la canasta la fase es $now" }
                    }
                }
                if (now != last || now == Phase.LIVE_PLAY && session.handler.state != BallState.LOOSE) phaseClock = 0f
                last = now
            }
            verify(session.match.phase == Phase.OVER) { "Partido $seed atascado en ${session.match.phase}" }
            verify(session.match.score.max() == 21) { "Partido a 21 terminado ${session.match.score.toList()}" }
        }
        verify(baskets == served && baskets > 0) { "$served saques para $baskets canastas" }
        println("Saques: $served/$baskets tras canasta en 4 partidos a 21 (${seconds.toInt()} s de juego), 0 atascos")
    }

    private fun formation(session: GameSession) {
        val server = session.handler.owner ?: return failures.add("Saque sin balón").let { }
        for (p in session.players) for (q in session.players) if (p.index < q.index && p.active && q.active) {
            verify(p.distanceTo(q) >= 1.5f) { "Amontonados en el saque: ${p.index} y ${q.index} a ${p.distanceTo(q)}" }
        }
        verify(server.hoopDistance > Court.THREE_POINT_RADIUS) { "El sacador está dentro del arco" }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            RulesTest(failures).run()
            failures.take(30).forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "REGLAS SUPERADAS" else "${failures.size} FALLOS")
        }
    }
}
