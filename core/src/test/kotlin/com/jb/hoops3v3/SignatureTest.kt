package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.Cheer
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.PickAndRollSystem
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.Signature
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import java.util.Random
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Auditoría de fallos en partidos reales, balones dormidos o que atraviesan, y las jugadas de autor de punta a punta. */
class SignatureTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        signatures()
        balls()
        repeat(3) { zeroBugs(it) }
    }

    /** Las siete, dieciséis veces cada una y por los dos lados, con los botones del partido. */
    fun signatures() {
        for (kind in Signature.entries.drop(1)) {
            var began = 0
            var done = 0
            var scored = 0
            var flex = 0f
            var glass = 0
            var shifted = 0f
            var low = 0f
            var stuck = 0
            var turned = 0f
            for (round in 0 until ROUNDS) {
                val stage = SignatureStage(kind, round)
                val session = stage.session
                val star = stage.star
                val points = session.baskets
                var glassAt = -1
                var finishedAt = -1
                var yaw = star.yaw
                var spin = 0f
                val stood = Vector3()
                for (n in 0 until 200) {
                    val hits = session.world.boardHits
                    stage.tick()
                    for (p in session.players) {
                        low = min(low, p.pos.y)
                        verify(p.pos.x.isFinite() && p.yaw.isFinite() && p.vel.y.isFinite()) { "$kind: NaN en ${p.index}" }
                    }
                    if (finishedAt < 0 && session.signatures.finished[kind.ordinal] > 0) {
                        finishedAt = n
                        stood.set(stage.foe.pos)
                    }
                    if (star.signature == kind && !star.grounded) {
                        var d = star.yaw - yaw
                        while (d > Math.PI) d -= 2f * Math.PI.toFloat()
                        while (d < -Math.PI) d += 2f * Math.PI.toFloat()
                        spin += d
                    }
                    yaw = star.yaw
                    if (finishedAt >= 0) flex = max(flex, abs(session.world.rim.degrees))
                    if (finishedAt >= 0 && glassAt < 0 && session.world.boardHits > hits && n - finishedAt < 12) glassAt = n
                    if (finishedAt >= 0 && n == finishedAt + 24) shifted += stage.foe.pos.dst(stood.x, stage.foe.pos.y, stood.z)
                }
                turned = max(turned, abs(spin))
                if (session.signatures.started[kind.ordinal] > 0) began++
                if (finishedAt >= 0) done++
                if (glassAt >= 0) glass++
                scored += session.baskets - points
                if (star.signature != Signature.NONE && star.grounded && star.move == Move.NONE) stuck++
            }
            println("$kind: dispara $began/$ROUNDS, conecta $done/$ROUNDS, $scored canastas, aro %.1f°, cristal $glass, giro %.0f°, defensor desplazado %.2f m, suelo %.3f m".format(
                flex, turned * 57.2958f, shifted / max(done, 1), low))
            verify(began == ROUNDS) { "$kind solo se dispara $began/$ROUNDS" }
            verify(done >= if (kind == Signature.BLOCK_CHASEDOWN_PIN) 10 else ROUNDS) { "$kind solo conecta $done/$ROUNDS" }
            verify(low >= -0.02f) { "$kind hunde los pies $low" }
            verify(stuck == 0) { "$kind no termina $stuck veces" }
            when (kind) {
                Signature.DUNK_360_SPIN, Signature.LAYUP_JELLY_360 -> verify(turned > 5.2f) { "$kind gira solo $turned rad" }
                Signature.BLOCK_CHASEDOWN_PIN -> verify(glass == done) { "Solo $glass de $done tapones llegan al cristal" }
                Signature.SHAMMGOD_BREAK -> verify(shifted / max(done, 1) > 0.25f) { "El Shammgod no mueve al defensor" }
                else -> Unit
            }
            if (kind.dunk) verify(flex > if (kind == Signature.DUNK_POSTERIZER) 9.5f else 8f) { "$kind dobla el aro $flex" }
        }
        celebrations()
    }

    /** Cada festejo sale con su canasta, choca con el compañero cercano y no retrasa el saque. */
    private fun celebrations() {
        val seen = HashSet<Cheer>()
        var claps = 0
        var longest = 0f
        for (kind in arrayOf(Signature.DUNK_POSTERIZER, Signature.DUNK_WINDMILL_EXTREME, Signature.STEPBACK_FADE_SIGNATURE, Signature.LAYUP_JELLY_360)) for (round in 0 until 4) {
            val stage = SignatureStage(kind, round)
            val session = stage.session
            session.players[1].place(1.6f, Court.HOOP_Z + if (kind == Signature.STEPBACK_FADE_SIGNATURE) 6.6f else 2.4f)
            var time = 0f
            for (n in 0 until 420) {
                stage.tick()
                if (session.celebration.active) {
                    time += FRAME
                    seen.add(session.celebration.cheerOf(stage.hero))
                }
            }
            claps += session.celebration.claps
            longest = max(longest, time)
        }
        println("FESTEJOS: $seen, $claps choques, %.2f s el más largo".format(longest))
        verify(seen.containsAll(listOf(Cheer.CHEST_POUND, Cheer.THREE_FINGERS, Cheer.ROAR, Cheer.HIGH_FIVE, Cheer.CHEST_BUMP))) { "Faltan festejos: $seen" }
        verify(claps >= 6 && longest < 1.35f) { "$claps choques y $longest s de festejo" }
    }

    /** Balones dormidos por todo lo alto del aro y los rincones, y balonazos contra tablero y suelo desde cualquier lado. */
    fun balls() {
        val at = ArrayList<Vector3>()
        for (x in -10..10) for (z in 0..26) for (y in intArrayOf(0, 1, 2)) at.add(Vector3(x * 0.1f, floatArrayOf(3.18f, 3.67f, 4.07f)[y], z * 0.1f))
        var slowest = 0f
        var frozen = 0
        var rescued = 0
        for (from in at) {
            val world = TrueBallPhysics240Hz()
            world.ball.pos.set(from)
            world.ball.vel.setZero()
            var time = 0f
            while (time < 5f && world.ball.pos.y > 2f) {
                world.step(Court.DT)
                time += Court.DT
            }
            if (world.ball.pos.y > 2f) frozen++
            rescued += world.rescues
            slowest = max(slowest, time)
        }
        val random = Random(19)
        var crossed = 0
        var buried = 0
        var corners = 0
        repeat(4000) {
            val world = TrueBallPhysics240Hz()
            val front = it % 2 == 0
            val b = world.ball
            b.pos.set(random.nextFloat() * 1.4f - 0.7f, 3.1f + 0.6f * random.nextFloat(), Court.BOARD_Z + if (front) 1f else -0.75f)
            b.vel.set(random.nextFloat() * 4f - 2f, random.nextFloat() * 3f, (if (front) -1f else 1f) * (6f + 24f * random.nextFloat()))
            repeat(90) {
                val z = b.pos.z - Court.BOARD_Z
                val before = b.pos.z
                world.step(Court.DT)
                val inside = abs(b.pos.x) < Court.BOARD_HALF_WIDTH - 0.02f && b.pos.y > Court.BOARD_MIN_Y + 0.02f && b.pos.y < Court.BOARD_MAX_Y - 0.02f
                if (inside && z * (b.pos.z - Court.BOARD_Z) < 0f && abs(b.pos.z - before) < 1f) crossed++
                if (b.pos.y < Court.R_BALL - 0.005f) buried++
            }
        }
        // Rincones: rueda, rebota y acaba siempre al alcance de los jugadores.
        for (sx in intArrayOf(-1, 1)) for (front in 0..1) repeat(10) {
            val world = TrueBallPhysics240Hz()
            world.ball.pos.set(sx * (Court.FENCE_X - 0.3f), 1f + 0.2f * it, if (front == 1) Court.FENCE_FRONT_Z - 0.3f else Court.FENCE_BACK_Z + 0.3f)
            world.ball.vel.set(sx * 6f, 0f, if (front == 1) 6f else -6f)
            repeat(960) { world.step(Court.DT) }
            if (world.ball.pos.y > 1.6f || abs(world.ball.pos.x) > Court.FENCE_X || !world.ball.pos.z.isFinite()) corners++
        }
        println("BALÓN: ${at.size} apoyos en alto, $frozen congelados, el más lento cae en %.2f s ($rescued empujones); 4000 balonazos, $crossed atraviesan el tablero, $buried pasos bajo el suelo; $corners atascos en 40 rincones".format(slowest))
        verify(frozen == 0) { "$frozen balones congelados en alto" }
        verify(crossed == 0) { "$crossed atraviesan el tablero" }
        verify(buried == 0) { "$buried pasos bajo el suelo" }
        verify(corners == 0) { "$corners balones atascados en rincones" }
    }

    private fun simulated(session: GameSession) = (session.world.steps.sum() + session.alpha.toDouble()) * Court.DT

    /** 1000 cuadros por partido, con usuario que pulsa de todo y sin él. */
    fun zeroBugs(seed: Int) {
        var clock = 0f
        var real = 0f
        var nan = 0
        var invalid = 0
        var check = 0f
        var pingPong = 0
        var switches = 0
        var walled = 0f
        var crowded = 0
        var attacks = 0
        var frames = 0
        var loose = 0f
        var finished = 0
        val fired = IntArray(Signature.entries.size)
        for (game in 0 until GAMES) {
            val random = Random(seed * 1000L + game)
            val user = game % 2 == 0
            val session = GameSession(MatchConfig(target = 11, userControlled = user, seed = 77 + seed * 100 + game))
            val still = FloatArray(6)
            var last: Player? = session.controlled
            var before: Player? = null
            var since = 9f
            var free = 0f
            var held: Player? = null
            var heldFor = 0f
            var mx = 0f
            var mz = 0f
            for (n in 0 until 1000) {
                if (session.match.phase == Phase.OVER) {
                    finished++
                    break
                }
                session.controlled?.let { me ->
                    if (random.nextInt(24) == 0) {
                        mx = random.nextFloat() * 2f - 1f
                        mz = random.nextFloat() * 2f - 1f
                    }
                    me.input.moveX = mx
                    me.input.moveZ = mz
                    if (session.match.phase == Phase.INBOUND_CHECK && session.hasBall(me)) session.pressPass(me)
                    if (held == null) when (random.nextInt(60)) {
                        0 -> { session.pressPrimary(me); held = me; heldFor = 0f }
                        1 -> session.pressSecondary(me)
                        2 -> if (session.hasBall(me)) session.pressPass(me)
                    } else {
                        heldFor += FRAME
                        if (random.nextInt(24) == 0) {
                            session.releasePrimary(held!!, heldFor)
                            held = null
                        }
                    }
                }
                val t0 = simulated(session)
                session.update(FRAME)
                clock += (simulated(session) - t0).toFloat()
                real += FRAME
                frames++
                val b = session.world.ball
                if (!b.pos.x.isFinite() || !b.pos.y.isFinite() || !b.vel.z.isFinite() || !b.omega.x.isFinite()) nan++
                if (session.match.phase == Phase.INBOUND_CHECK) check = max(check, session.match.phaseTime)
                free = if (session.match.phase == Phase.LIVE_PLAY && session.handler.owner == null) free + FRAME else 0f
                loose = max(loose, free)
                since += FRAME
                val now = session.controlled
                if (now !== last) {
                    switches++
                    // Vuelve al de antes en menos de medio segundo sin que el balón haya cambiado de manos: vaivén.
                    if (now === before && since < 0.4f && session.handler.owner?.team != 0 && session.match.phase == Phase.LIVE_PLAY) pingPong++
                    before = last
                    last = now
                    since = 0f
                }
                val owner = session.handler.owner
                for (p in session.players) {
                    if (!p.active) continue
                    if (!p.pos.x.isFinite() || !p.yaw.isFinite()) nan++
                    if (p.pos.y < -0.02f || p.signature != Signature.NONE && p.move == Move.NONE) invalid++
                    if (p.signature.dunk && p.move != Move.DUNK || p.grounded && p.move == Move.NONE && p.spinning) invalid++
                    // IA parada de cara a la reja con el balón en juego.
                    val out = p.pos.x * p.forward.x > 0f && abs(p.pos.x) > Court.FENCE_X - 0.9f && abs(p.forward.x) > 0.8f ||
                        p.pos.z > Court.FENCE_FRONT_Z - 0.9f && p.forward.z > 0.8f || p.pos.z < Court.FENCE_BACK_Z + 0.9f && p.forward.z < -0.8f
                    still[p.index] = if (p !== now && session.match.phase == Phase.LIVE_PLAY && p.speed < 0.15f && out) still[p.index] + FRAME else 0f
                    walled = max(walled, still[p.index])
                }
                if (owner != null && session.match.phase == Phase.LIVE_PLAY && session.picks.stage == PickAndRollSystem.Stage.IDLE && !session.inbounding) {
                    attacks++
                    for (i in 0..2) for (j in i + 1..2) {
                        val a = session.players[owner.team * 3 + i]
                        val c = session.players[owner.team * 3 + j]
                        if (a.active && c.active && a !== now && c !== now && a.distanceTo(c) < 1.3f) crowded++
                    }
                }
            }
            for (i in fired.indices) fired[i] += session.signatures.started[i]
        }
        println("CERO FALLOS $seed: $frames cuadros en $GAMES partidos, ${CrashGuard.incidents.size} incidentes, escala de tiempo %.5f, $nan NaN, $invalid estados inválidos, saque hasta %.2f s, balón suelto hasta %.1f s, $switches cambios ($pingPong de ida y vuelta), IA mirando a la reja %.2f s, atacantes juntos %.1f %%, jugadas de autor ${fired.sum()}".format(
            clock / real, check, loose, walled, 100f * crowded / max(attacks, 1)))
        verify(CrashGuard.incidents.isEmpty()) { "${CrashGuard.incidents.size} incidentes" }
        verify(abs(clock / real - 1f) < 0.002f) { "El tiempo corre a ${clock / real}" }
        verify(nan == 0 && invalid == 0) { "$nan NaN y $invalid estados inválidos" }
        verify(check < 3f) { "Un saque tarda $check s" }
        verify(loose < 7f) { "Balón suelto $loose s" }
        verify(pingPong == 0) { "$pingPong cambios de ida y vuelta" }
        verify(walled < 1.5f) { "IA $walled s mirando a la reja" }
        verify(crowded < attacks * 0.06f) { "Atacantes amontonados $crowded de $attacks" }
    }

    companion object {
        private const val ROUNDS = 16
        private const val GAMES = 24
        private const val FRAME = 1f / 60f

        fun all(failures: MutableList<String>) = SignatureTest(failures).run()

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            val test = SignatureTest(failures)
            when (args.firstOrNull()) {
                "autor" -> test.signatures()
                "balon" -> test.balls()
                "cero" -> test.zeroBugs(args.getOrElse(1) { "0" }.toInt())
                else -> test.run()
            }
            failures.distinct().take(30).forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "AUTOR SUPERADO" else "${failures.size} FALLOS")
        }
    }
}
