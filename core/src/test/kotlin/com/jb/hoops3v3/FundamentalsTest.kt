package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.PickAndRollSystem.Stage
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.BreakawayRim
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Tiempo real, pantallas, poste y pivote, sacar el balón, interferencia, aro flexible y check-ball. */
class FundamentalsTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        clock()
        pickAndRoll()
        clear()
        goaltending()
        rim()
        post()
        pivot()
        checkBall()
        boxOut()
        matches()
    }

    private fun live(seed: Int, user: Boolean = false): GameSession {
        val session = GameSession(MatchConfig(target = 999, userControlled = user, seed = seed))
        var guard = 0
        while ((session.match.phase != Phase.LIVE_PLAY || session.inbounding) && guard++ < 6000) {
            session.controlled?.let { if (session.match.phase == Phase.INBOUND_CHECK && session.hasBall(it)) session.pressPass(it) }
            session.step(Court.DT)
        }
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) {
            p.place(-6.5f + 2.6f * p.index, 11.2f)
            p.input.clear()
        }
        return session
    }

    private fun give(session: GameSession, p: Player, dribbling: Boolean) {
        session.passes.reset()
        session.match.onSecured(p)
        if (session.match.mustClear) {
            // Lo saca del arco y vuelve: ya puede atacar.
            val at = Vector3(p.pos)
            session.handler.give(p)
            p.place(0f, 9.5f)
            session.step(Court.DT, brains = false)
            p.place(at.x, at.z)
        }
        session.handler.give(p)
        if (dribbling) session.handler.enterHand()
    }

    private fun flat(a: Vector3, b: Vector3) = sqrt((a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z))

    /** 800 cuadros de 3v3: el tiempo simulado es el de reloj, cuadro a cuadro, pase lo que pase en la cancha. */
    private fun clock() {
        val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = 18))
        var worst = 0f
        var last = 0.0
        val before = session.impacts
        repeat(FRAMES) {
            session.update(FRAME)
            val now = (session.world.steps.sum() + session.alpha.toDouble()) * Court.DT
            worst = max(worst, abs((now - last) / FRAME - 1.0).toFloat())
            last = now
        }
        println("TIEMPO REAL: $FRAMES cuadros, escala media %.4f, desvío máximo por cuadro %.5f, %d impactos por medio".format(last / (FRAMES * FRAME), worst, session.impacts - before))
        verify(worst < 0.002f) { "La escala de tiempo se aparta $worst de 1" }
    }

    // ---------------------------------------------------------------- pantallas

    private fun pickAndRoll() {
        var sets = 0
        var hits = 0
        var rolls = 0
        var pops = 0
        var auto = 0
        var drift = 0f
        var closest = 9f
        var freed = 0f
        val coverages = IntArray(4)
        var held = 0f
        // La IA puede mover el balón antes de que suba nadie: cuentan las jugadas en que la pantalla llega a pedirse.
        var plays = 0
        var round = -1
        while (plays < 24 && ++round < 80) {
            val session = live(1800 + round)
            val picks = session.picks
            val p = session.players[0]
            p.place(if (round % 2 == 0) 1.2f else -1.2f, 7.9f)
            session.players[1].place(-4.4f, 5f)
            session.players[2].place(4.6f, 5.4f)
            session.players[3].place(p.pos.x * 0.9f, 6.7f)
            session.players[4].place(-3.4f, 4.2f)
            session.players[5].place(3.6f, 4.4f)
            give(session, p, true)
            val button = round % 3 == 0
            if (button && !session.pressScreen(p)) failures.add("El botón PANTALLA no llama a nadie")
            var planted: Vector3? = null
            var done = false
            var time = 0
            while (!done && time++ < 240 * 6) {
                val was = picks.stage
                session.match.renewClock()
                session.step(Court.DT)
                val s = picks.screener
                if (was == Stage.IDLE && picks.stage == Stage.COMING && !button) auto++
                if (picks.stage == Stage.SET && s != null) {
                    if (planted == null) {
                        planted = Vector3(s.pos)
                        sets++
                    }
                    drift = max(drift, flat(planted, s.pos))
                    closest = min(closest, flat(s.pos, picks.guard!!.pos))
                    held = max(held, picks.clock)
                }
                if (picks.stage == Stage.ROLL || picks.stage == Stage.POP) {
                    freed += picks.guard!!.distanceTo(p)
                    done = true
                }
                if (was != Stage.IDLE && picks.stage == Stage.IDLE) done = true
            }
            if (picks.called > 0 && (planted != null || session.hasBall(p))) plays++
            hits += picks.hits
            rolls += picks.rolls
            pops += picks.pops
            for (i in 0..3) coverages[i] += picks.coverages[i]
        }
        println("PICK & ROLL: $plays jugadas, $sets SCREEN_SET ($auto automáticas), $hits choques con el defensor, $rolls roll y $pops pop, cambio ${coverages[1]} / por detrás ${coverages[2]} / por delante ${coverages[3]}; el bloqueador se mueve %.3f m, defensor a %.2f m como mínimo, plantado hasta %.2f s, separación al salir %.2f m".format(
            drift, closest, held, freed / max(rolls + pops, 1)))
        verify(sets >= 18) { "Solo $sets/24 pantallas plantadas" }
        verify(hits >= 8) { "Solo $hits pantallas frenan al defensor" }
        verify(rolls + pops >= sets * 3 / 4 && rolls > 0 && pops > 0) { "$rolls roll y $pops pop de $sets pantallas" }
        verify(auto > 0) { "La pantalla automática no salta" }
        verify(drift < 0.05f) { "La pantalla se mueve $drift m" }
        verify(closest > 2f * Player.BODY_RADIUS - 0.06f) { "El defensor atraviesa la pantalla: $closest m" }
        verify(coverages[1] > 0 && coverages[2] + coverages[3] > 0) { "La defensa siempre responde igual" }
    }

    // ---------------------------------------------------------------- reglas

    /** Rebote defensivo dentro del arco: no se puede tirar hasta pisar fuera de 6.75 m; después, sí. */
    private fun clear() {
        val session = live(71)
        val p = session.players[3]
        val shooter = session.players[0]
        for (q in session.players) if (q !== p) q.place(-6.5f + 2.4f * q.index, 12.4f)
        session.match.onSecured(shooter)
        p.place(0.4f, 3.2f)
        session.match.onSecured(p)
        session.handler.give(p)
        session.handler.enterHand()
        verify(session.match.mustClear) { "El rebote defensivo no obliga a sacar el balón" }
        session.pressPrimary(p)
        repeat(60) { session.step(Court.DT, brains = false) }
        verify(!p.shooting && session.hasBall(p)) { "Se puede tirar sin sacar el balón" }
        // Aunque entrara por accidente, no suma.
        val scored = session.match.score[1]
        var out = 0f
        var time = 0
        while (session.match.mustClear && time++ < 240 * 5) {
            p.input.moveZ = 1f
            session.match.renewClock()
            session.step(Court.DT, brains = false)
            out = p.hoopDistance
        }
        p.input.clear()
        verify(out in Court.THREE_POINT_RADIUS..Court.THREE_POINT_RADIUS + 0.2f && session.match.clears == 1) { "La salida cuenta a $out m" }
        repeat(60) { session.step(Court.DT, brains = false) }
        session.pressPrimary(p)
        repeat(6) { session.step(Court.DT, brains = false) }
        verify(p.move == Move.GATHER) { "Tras sacarlo no puede tirar: ${p.move}" }
        println("CLEAR: tiro bloqueado dentro, vía libre al pisar %.2f m, y tiro permitido (marcador previo $scored)".format(out))
    }

    /** Tiro que baja al aro y un defensor lo toca dentro del cilindro; y el mismo toque cuando aún sube: tapón legal. */
    private fun goaltending() {
        var called = 0
        var points = 0
        var legal = 0
        for (round in 0 until 20) {
            val session = live(400 + round)
            val shooter = session.players[0]
            val p = session.players[3]
            shooter.place(0.3f, 6f)
            give(session, shooter, false)
            val rising = round >= 10
            session.pressPrimary(shooter)
            var air = 0
            // El tapón legal salta con el tirador, no después.
            if (rising) p.place(shooter.pos.x, shooter.pos.z - 0.75f)
            while (session.handler.owner === shooter && air++ < 400) {
                if (shooter.airTime >= shooter.optimalAir) session.releasePrimary(shooter, 0.68f)
                if (rising && !shooter.grounded && shooter.airTime < 0.09f && p.move == Move.NONE) session.pressPrimary(p)
                session.step(Court.DT, brains = false)
            }
            val ball = session.world.ball
            val score = session.match.score[0]
            // Salta delante de donde va a pasar el balón: en su bajada junto al aro, o recién salido de la mano.
            if (!rising) p.place(0.1f * (round % 3 - 1), Court.HOOP_Z + 0.35f + 0.02f * round)
            var pressed = rising
            var time = 0
            while (session.goaltends == 0 && session.blockAge > 0.2f && time++ < 400 && session.match.score[0] == score) {
                val soon = !rising && ball.vel.y < 0f && session.timeToHeight(3.42f) < 0.34f
                if (!pressed && soon) {
                    pressed = true
                    session.pressPrimary(p)
                }
                // El salto ya va: se adelanta para que coincida con el balón.
                session.step(Court.DT, brains = false)
            }
            if (session.goaltends > 0) {
                called++
                points += session.match.score[0] - score
                verify(ball.pos.y > GameSession.GOALTEND_HEIGHT - 0.1f) { "Interferencia a ${ball.pos.y} m" }
                verify(session.feedback.text == "INTERFERENCIA (GOALTENDING)") { "Aviso: ${session.feedback.text}" }
                verify(!rising) { "Interferencia con el balón subiendo" }
            } else if (rising && session.blockAge <= 0.2f) {
                legal++
                verify(ball.vel.len() > 1f) { "El tapón no mueve el balón" }
            }
        }
        println("GOALTENDING: $called/10 bloqueos en bajada sobre el cilindro pitados, $points puntos concedidos; $legal/10 tapones al salir de la mano, legales")
        verify(called >= 7 && points >= called) { "$called interferencias y $points puntos" }
        verify(legal >= 3) { "Solo $legal tapones legales" }
    }

    /** Clavada, golpe fuerte y roce: dobla, vibra y vuelve exactamente a cero. */
    private fun rim() {
        val rim = BreakawayRim()
        fun ring(): Pair<Float, Float> {
            var peak = 0f
            var time = 0f
            while (time < 4f) {
                rim.step(Court.DT)
                peak = max(peak, abs(rim.degrees))
                time += Court.DT
                if (rim.angle == 0f && time > 0.1f) break
            }
            return peak to time
        }
        rim.dunk()
        val (dunk, calm) = ring()
        verify(dunk in 8f..12.5f) { "La clavada dobla el aro $dunk grados" }
        verify(rim.degrees == 0f) { "El aro no vuelve a cero: ${rim.degrees}" }
        rim.hit(1.2f)
        verify(ring().first == 0f) { "Un roce dobla el aro" }
        rim.hit(3f)
        val (hard, _) = ring()
        verify(hard in 2.5f..12.5f && rim.degrees == 0f) { "Un golpe fuerte lo dobla $hard grados" }
        // Con el balón de verdad y la red colgando.
        val world = TrueBallPhysics240Hz()
        world.ball.pos.set(0f, Court.HOOP_Y + 1.6f, Court.HOOP_Z + Court.R_RIM)
        world.ball.vel.set(0f, -8f, 0f)
        var real = 0f
        repeat(960) {
            world.step(Court.DT)
            real = max(real, abs(world.rim.degrees))
        }
        verify(real >= 2.5f && world.rim.degrees == 0f) { "Un balonazo real lo dobla $real y queda en ${world.rim.degrees}" }
        println("ARO FLEXIBLE: clavada %.1f°, impulso de 3 N·s %.1f°, balonazo real %.1f°; vuelve a 0.0° en %.2f s".format(dunk, hard, real, calm))
    }

    // ---------------------------------------------------------------- poste, pivote, saque y rebote

    private fun post() {
        var posted = 0
        var gained = 0f
        var hooks = 0
        var fades = 0
        var drops = 0
        for (round in 0 until 15) {
            val session = live(900 + round)
            val p = session.players[0]
            val foe = session.players[3]
            p.place(1.2f, Court.HOOP_Z + 2.9f)
            foe.place(0.95f, Court.HOOP_Z + 2.05f)
            give(session, p, true)
            val from = p.hoopDistance
            repeat(240) {
                val d = p.hoopDistance
                p.input.moveX = (Court.HOOP_X - p.pos.x) / d
                p.input.moveZ = (Court.HOOP_Z - p.pos.z) / d
                foe.input.moveX = (p.pos.x - foe.pos.x) * 0.5f
                foe.input.moveZ = (p.pos.z - foe.pos.z) * 0.5f
                session.match.renewClock()
                session.step(Court.DT, brains = false)
            }
            if (!p.posting) continue
            posted++
            gained += from - p.hoopDistance
            when (round % 3) {
                0 -> {
                    session.pressPrimary(p)
                    repeat(8) { session.step(Court.DT, brains = false) }
                    p.input.clear()
                    repeat(90) { session.step(Court.DT, brains = false); if (p.move == Move.HOOK) { hooks++; return@repeat } }
                }
                1 -> {
                    p.input.moveX = 0f
                    p.input.moveZ = 1f
                    session.pressPrimary(p)
                    var jumped = false
                    repeat(90) { session.step(Court.DT, brains = false); jumped = jumped || p.move == Move.JUMP_SHOT }
                    if (jumped) fades++
                }
                else -> {
                    val at = Vector3(p.pos)
                    session.pressSecondary(p)
                    verify(p.move == Move.DROP_STEP) { "FINTA en el poste da ${p.move}" }
                    repeat(90) { session.step(Court.DT, brains = false) }
                    verify(flat(at, p.pos) > 0.45f) { "El drop step avanza ${flat(at, p.pos)} m" }
                    verify(session.handler.pivoting) { "Tras el drop step sigue pudiendo botar" }
                    drops++
                }
            }
        }
        println("POSTE: $posted/15 entran en POST_UP_BACKDOWN y ganan %.2f m en 1 s contra el cuerpo; salidas: gancho ${min(hooks, 5)}, fadeaway $fades, drop step $drops".format(gained / max(posted, 1)))
        verify(posted >= 12) { "Solo $posted/15 posteos" }
        verify(gained / max(posted, 1) in 0.15f..1.3f) { "Empujando gana ${gained / max(posted, 1)} m" }
        verify(hooks > 0 && fades > 0 && drops > 0) { "Salidas del poste: $hooks ganchos, $fades fadeaways, $drops drop steps" }
    }

    /** Recoger el bote en carrera: pie clavado, sin volver a botar ni aunque se empuje el stick; pasar y tirar, sí. */
    private fun pivot() {
        val session = live(55)
        val p = session.players[0]
        for (q in session.players) if (q !== p) q.place(-6.5f + 2.4f * q.index, 12.4f)
        p.place(0f, 9f)
        give(session, p, true)
        repeat(200) {
            p.input.moveZ = -1f
            session.step(Court.DT, brains = false)
        }
        p.input.clear()
        session.pressSecondary(p)
        verify(p.move == Move.PUMP_FAKE) { "Soltar y FINTA en carrera da ${p.move}" }
        var bounced = 0
        var slid = 0f
        var turned = 0f
        val foot = Vector3()
        repeat(720) { n ->
            if (n > 150) {
                val a = (n - 150) / 90f
                p.input.moveX = kotlin.math.sin(a)
                p.input.moveZ = kotlin.math.cos(a)
            }
            session.match.renewClock()
            session.step(Court.DT, brains = false)
            if (session.handler.state != BallState.HELD) bounced++
            if (p.pivotSide != 0f) {
                if (foot.isZero) foot.set(p.pivotFoot)
                val x = p.pos.x + p.right.x * Player.PIVOT_HALF * p.pivotSide - foot.x
                val z = p.pos.z + p.right.z * Player.PIVOT_HALF * p.pivotSide - foot.z
                if (n > 190) slid = max(slid, sqrt(x * x + z * z))
                turned = max(turned, 1f - p.forward.z)
            }
        }
        verify(session.handler.pivoting && p.pivoting) { "No queda en bote muerto" }
        verify(bounced == 0) { "Vuelve a botar tras recogerlo" }
        verify(slid < 0.03f) { "El pie pivote se mueve $slid m" }
        verify(turned > 1.2f) { "El pivote no gira" }
        session.pressPrimary(p)
        repeat(5) { session.step(Court.DT, brains = false) }
        verify(p.move == Move.GATHER) { "Desde el pivote no puede tirar" }
        println("PIVOTE: bote muerto, 0 botes nuevos en 3 s de stick, pie clavado (%.3f m), puede tirar".format(slid))
    }

    private fun checkBall() {
        var worst = 0f
        var done = 0
        var flights = 0
        for (seed in 0 until 12) {
            val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = 60 + seed))
            var time = 0f
            var start = -1f
            var last = session.handler.state
            while (session.match.phase == Phase.INBOUND_CHECK && time < 6f || session.check.completed == 0 && time < 6f) {
                session.step(Court.DT)
                time += Court.DT
                if (session.check.active && start < 0f) start = time
                if (session.handler.state == BallState.LOOSE && last != BallState.LOOSE && session.check.active) flights++
                last = session.handler.state
                if (session.check.completed == 1) {
                    done++
                    worst = max(worst, abs(time - start - 0.51f))
                    verify(session.handler.owner === session.check.giver) { "El check-ball no vuelve al sacador" }
                    break
                }
            }
        }
        println("CHECK BALL: $done/12 saques con ida y vuelta ($flights vuelos libres), 0.55 s cada uno (desvío %.3f s)".format(worst))
        verify(done == 12 && flights == 24) { "$done check-balls con $flights vuelos" }
        verify(worst < 0.03f) { "El check-ball se desvía $worst s" }
    }

    /** Rival que quiere entrar a la pintura con el balón en el aire, con y sin MARCA delante. */
    private fun boxOut() {
        val depth = FloatArray(2)
        var sealed = 0
        for (mode in 0..1) for (round in 0 until 8) {
            val session = live(700 + round)
            val p = session.players[0]
            val foe = session.players[3]
            p.place(0.2f, Court.HOOP_Z + 2.4f)
            foe.place(0.25f + 0.1f * (round - 4), Court.HOOP_Z + 3.4f)
            session.world.ball.pos.set(0f, 5f, 6f)
            var seen = false
            repeat(360) {
                // El balón sigue arriba durante la pelea.
                session.world.ball.pos.set(0f, 4.2f, 2.4f)
                session.world.ball.vel.setZero()
                foe.input.moveX = (Court.HOOP_X - foe.pos.x) / foe.hoopDistance
                foe.input.moveZ = (Court.HOOP_Z - foe.pos.z) / foe.hoopDistance
                p.input.body = mode == 1
                p.input.lock = mode == 1
                session.step(Court.DT, brains = false)
                seen = seen || p.sealing
            }
            if (seen) sealed++
            depth[mode] += foe.hoopDistance / 8f
        }
        println("BOX OUT: $sealed/8 sellados; el rival se queda a %.2f m del aro (a %.2f m sin MARCA)".format(depth[1], depth[0]))
        verify(sealed == 8) { "Solo $sealed sellados" }
        verify(depth[1] > depth[0] + 0.25f) { "El sellado no retiene: ${depth[1]} frente a ${depth[0]}" }
    }

    /** Partidos enteros entre IA: todo aparece jugando, no solo en el laboratorio. */
    private fun matches() {
        var picks = 0
        var hits = 0
        var continued = 0
        var posts = 0
        var pickups = 0
        var clears = 0
        var chins = 0
        var euros = 0
        var checks = 0
        var goaltends = 0
        var flexes = 0
        var longest = 0f
        var illegal = 0
        var dribble = 0
        var bouncing = 0
        for (seed in 1..3) {
            val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = 4400 + seed))
            var dead = 0f
            var chin = false
            var euro = false
            var score = 0
            var pivoting = false
            var pivoter: Player? = null
            repeat(240 * 240) {
                val clearing = session.match.mustClear
                session.step(Court.DT)
                val total = session.match.score.sum()
                if (total > score && clearing) illegal++
                score = total
                val owner = session.handler.owner
                if (owner != null && session.handler.dribbling) {
                    if (pivoting && pivoter === owner) illegal++
                    dribble++
                    if (session.handler.state == BallState.BOUNCE) bouncing++
                }
                pivoting = session.handler.pivoting
                pivoter = owner
                dead = if (pivoting) dead + Court.DT else 0f
                longest = max(longest, dead)
                val c = session.players.any { it.chin > 0f }
                if (c && !chin) chins++
                chin = c
                val e = session.players.any { it.euro }
                if (e && !euro) euros++
                euro = e
            }
            picks += session.picks.sets
            hits += session.picks.hits
            continued += session.picks.rolls + session.picks.pops
            posts += session.post.posts
            pickups += session.post.pickups + session.post.dropSteps
            clears += session.match.clears
            checks += session.check.completed
            goaltends += session.goaltends
            flexes += session.world.rim.flexes
        }
        println("EN 12 MIN DE IA: $picks pantallas ($hits con choque, $continued continuaciones), $posts posteos, $pickups botes muertos (el más largo %.1f s), $clears salidas del arco, $chins rebotes al mentón, $euros euro-steps, $checks check-balls, $goaltends interferencias, $flexes flexiones del aro, balón en BOUNCE %.0f %% del bote".format(longest, 100f * bouncing / max(dribble, 1)))
        verify(picks >= 9 && posts > 0 && pickups > 0 && clears > 3 && chins > 5 && euros > 0 && checks > 5) { "Alguna mecánica no aparece jugando" }
        verify(illegal == 0) { "$illegal canastas sin sacar o dobles" }
        verify(longest < 4.5f) { "Se queda $longest s con el bote muerto" }
    }

    companion object {
        private const val FRAMES = 800
        private const val FRAME = 1f / 60f

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = mutableListOf<String>()
            FundamentalsTest(failures).run()
            failures.forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "FUNDAMENTOS SUPERADOS" else "FUNDAMENTOS FALLIDOS")
            kotlin.system.exitProcess(if (failures.isEmpty()) 0 else 1)
        }
    }
}
