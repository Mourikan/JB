package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.GdxNativesLoader
import com.jb.hoops3v3.animation.AnimationController
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.Clip
import com.jb.hoops3v3.gameplay.Attributes
import com.jb.hoops3v3.gameplay.Celebration
import com.jb.hoops3v3.gameplay.CelebrationDirector
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.max

/**
 * Partido 3v3 de verdad con los seis cuerpos animados: cada pase, recepción, canasta y espera tiene que verse. Se sigue
 * suceso a suceso, no solo por conteo.
 */
class LiveMotionTest(private val failures: MutableList<String>) {
    private val seen = EnumMap<Clip, Int>(Clip::class.java)
    private var passes = 0
    private var passShown = 0
    private var shortest = 9f
    private var received = 0
    private var prepared = 0
    private var absorbed = 0
    private var baskets = 0
    private var celebrated = 0
    private var conceded = 0
    private var meetings = 0
    private var contacts = 0
    private var latest = 0f
    private var lateWhy = ""
    private var lastMove = ""
    private var handGap = 0f
    private var chestGap = 0f
    private var checks = 0
    private var longest = 0f
    private var stands = 0
    private var alive = 0
    private var flicker = 0
    private var frames = 0
    private var off = 0
    private var offShown = 0

    private inner class Follow(val passer: Player, val clip: Clip) {
        var time = 0f
        var broken = false
    }

    private fun play(session: GameSession, count: Int) {
        val bodies = Array(6) { AnimationController(BodyShape(0.19f, 0.10f)) }
        val at = Array(6) { Vector3() }
        val ball = Vector3()
        val a = Vector3()
        val b = Vector3()
        val last = arrayOfNulls<Clip>(6)
        val held = FloatArray(6)
        val still = FloatArray(6)
        val skeletons = Array(6) { FloatArray(16) }
        var follow: Follow? = null
        var incoming = -1
        var ready = false
        var catchClock = -1f
        var catcher = -1
        var scored = session.baskets
        var phase = session.match.phase
        var since = -1f
        var claps = session.celebration.claps
        var pending = ""
        var greeted = BooleanArray(6)
        for (n in 0 until count) {
            session.update(FRAME)
            frames++
            ball.set(session.world.ball.prevPos).lerp(session.world.ball.pos, session.alpha)
            for (p in session.players) {
                val i = p.index
                at[i].set(p.prevPos).lerp(p.pos, session.alpha)
                bodies[i].update(FRAME, session, p, at[i], ball)
                val clip = bodies[i].upper
                seen.merge(clip, 1, Int::plus)
                // Un gesto transitorio nunca dura un cuadro; solo recibir un pase tiene derecho a cortarlo.
                val before = last[i]
                if (before != clip) {
                    if (before != null && before in TRANSIENT && held[i] < 0.09f && clip != Clip.CATCH_PREPARE && clip != Clip.ANKLE_BREAKER_STUMBLE && p.move == Move.NONE && session.match.phase == Phase.LIVE_PLAY && !session.hasBall(p)) {
                        flicker++
                        failures.add("Parpadeo: $before duró ${held[i]} s y entró $clip (${p.offBall}, velocidad ${p.speed})")
                    }
                    held[i] = 0f
                    last[i] = clip
                } else held[i] += FRAME
                // El esqueleto cambia todos los cuadros: nadie se queda de estatua.
                val m = bodies[i].skeleton[Bone.CHEST].`val`
                var moved = 0f
                for (k in 0 until 16) {
                    moved = max(moved, abs(m[k] - skeletons[i][k]))
                    skeletons[i][k] = m[k]
                }
                still[i] = if (moved < 1e-6f) still[i] + FRAME else 0f
                if (still[i] > 0.1f) {
                    failures.add("Jugador $i de estatua en $clip")
                    still[i] = -99f
                }
            }
            val owner = session.handler.owner
            // Pase: el gesto se ve entero en el pasador.
            for (p in session.players) if (p.move == Move.PASS || p.move == Move.HANDOFF || p.move == Move.LOB) {
                if (follow?.passer !== p || follow?.broken == true) {
                    follow = Follow(p, bodies[p.index].upper)
                    passes++
                    if (bodies[p.index].upper.number in 40..43) passShown++
                }
            }
            follow?.let { f ->
                if (!f.broken) {
                    if (bodies[f.passer.index].upper.number in 40..43) f.time += FRAME else {
                        f.broken = true
                        // Si le cortan el gesto otra acción, un choque o el propio balón de vuelta, no cuenta.
                        val p = f.passer
                        if (p.move == Move.NONE && !session.hasBall(p) && p.slip <= 0f && !session.celebration.active) shortest = minOf(shortest, f.time)
                    }
                }
            }
            // Recepción: manos fuera antes del contacto y amortiguación después.
            val pass = session.passes.active
            if (pass != null && owner == null) {
                if (incoming != pass.to) ready = false
                incoming = pass.to
                if (bodies[pass.to].upper == Clip.CATCH_PREPARE) ready = true
            } else if (incoming >= 0) {
                if (owner != null && owner.index == incoming) {
                    received++
                    if (ready) prepared++
                    catcher = incoming
                    catchClock = 0f
                }
                incoming = -1
            }
            if (catcher >= 0) {
                if (bodies[catcher].upper == Clip.CATCH_ABSORB) {
                    absorbed++
                    catcher = -1
                } else if (catchClock > 0.05f) {
                    if (session.players[catcher].move != Move.NONE) absorbed++ else failures.add("Recepción sin CATCH_ABSORB: ${bodies[catcher].upper}")
                    catcher = -1
                }
                catchClock += FRAME
            }
            // Canasta: festejan los suyos y bajan los hombros los otros.
            if (session.baskets != scored) {
                scored = session.baskets
                since = 0f
                greeted = BooleanArray(6)
                if (!session.match.busted && session.scorer != null) baskets++ else since = -1f
                if (since >= 0f) session.celebration.partner?.let { m ->
                    meetings++
                    val h = session.celebration.scorer!!
                    pending = "${session.celebration.roleOf(h)} a ${h.distanceTo(m)} m, anotador en ${h.move} suelo=${h.grounded}"
                }
            } else if (since >= 0f) since += FRAME
            val party = session.celebration
            if (party.active && since >= 0f && session.match.phase == Phase.SCORE_CELEBRATION) {
                val hero = party.scorer!!
                if (!greeted[hero.index] && bodies[hero.index].upper !in CHEERS) lastMove = "${bodies[hero.index].upper} en ${hero.move}"
                for (p in session.players) {
                    val clip = bodies[p.index].upper
                    if (greeted[p.index]) continue
                    if (p === hero && clip in CHEERS) {
                        greeted[p.index] = true
                        celebrated++
                        if (since > latest) lateWhy = lastMove
                        latest = max(latest, since)
                    }
                    if (p.team != hero.team && clip == Clip.REACT_CONCEDED) {
                        greeted[p.index] = true
                        conceded++
                    }
                }
                if (party.claps != claps) {
                    val mate = party.partner
                    if (mate != null) {
                        if (pending != "") contacts++
                        pending = ""
                        if (party.roleOf(hero) == Celebration.HIGH_FIVE) {
                            palm(bodies[hero.index], a)
                            palm(bodies[mate.index], b)
                            handGap = max(handGap, a.dst(b))
                        } else chestGap = max(chestGap, hero.distanceTo(mate))
                    }
                }
            }
            claps = party.claps
            val now = session.match.phase
            if (phase == Phase.SCORE_CELEBRATION && now != phase && now != Phase.OVER) {
                checks++
                if (now != Phase.INBOUND_CHECK || session.handler.owner == null) failures.add("Tras el festejo queda $now sin sacador")
                if (since > 0f) longest = max(longest, abs(since - CelebrationDirector.DURATION))
            }
            if (pending != "" && now != Phase.SCORE_CELEBRATION) {
                failures.add("Encuentro sin choque: $pending")
                pending = ""
            }
            phase = now
            if (now == Phase.LIVE_PLAY && owner != null) for (p in session.players) {
                if (p === owner) {
                    if (p.speed < 0.3f && p.move == Move.NONE && p.grounded) {
                        stands++
                        if (bodies[p.index].upper in STANDS) alive++
                    }
                } else if (p !== session.controlled && p.move == Move.NONE && p.grounded && p.slip <= 0f && p.recovery <= 0f) {
                    off++
                    if (bodies[p.index].upper != Clip.IDLE_ATHLETIC_BREATHE) offShown++
                }
            }
        }
    }

    private fun palm(body: AnimationController, out: Vector3) {
        out.set(0f, 0.09f, 0f).mul(body.skeleton[Bone.R_HAND])
    }

    private fun verdict(title: String) {
        println("$title: $frames cuadros")
        println("  pases $passShown/$passes con gesto (mínimo visto ${"%.2f".format(shortest)} s); recepciones $received: CATCH_PREPARE $prepared, CATCH_ABSORB $absorbed")
        println("  canastas $baskets: festejo del anotador $celebrated (el más tardío a ${"%.2f".format(latest)} s tras $lateWhy), rivales REACT_CONCEDED $conceded; encuentros $meetings, choques $contacts")
        println("  palmas al chocar a ${"%.3f".format(handGap)} m, pechos a ${"%.2f".format(chestGap)} m; saques tras festejo $checks, desvío ${"%.3f".format(longest)} s sobre 1.35")
        println("  portador quieto $alive/$stands vivo; sin balón $offShown/$off cuadros con gesto propio; parpadeos $flicker")
        println("  clips: ${seen.entries.sortedBy { it.key.number }.joinToString { "${it.key}=${it.value}" }}")
    }

    private fun demand(title: String) {
        if (passes == 0 || passShown < passes) failures.add("$title: $passShown de $passes pases con gesto")
        if (shortest < 0.32f) failures.add("$title: un gesto de pase duró $shortest s")
        if (received == 0 || prepared < received * 0.95f) failures.add("$title: CATCH_PREPARE en $prepared de $received recepciones")
        if (absorbed < received) failures.add("$title: CATCH_ABSORB en $absorbed de $received")
        if (alive < stands) failures.add("$title: portador quieto sin clip vivo en ${stands - alive} cuadros")
        if (flicker > 0) failures.add("$title: $flicker gestos pisados en un parpadeo")
    }

    /** Un solo partido de 800 cuadros. */
    fun eight(seed: Int = seedWith(9f) { it.baskets > 0 }): Map<Clip, Int> {
        GdxNativesLoader.load()
        play(match(seed), 800)
        verdict("3v3 de 800 cuadros")
        demand("800 cuadros")
        if (baskets == 0 || celebrated < baskets) failures.add("800 cuadros: $celebrated festejos en $baskets canastas")
        if (checks == 0) failures.add("800 cuadros: ningún saque tras festejo")
        for (clip in listOf(Clip.CALL_FOR_PASS, Clip.OFFBALL_V_CUT, Clip.OFFBALL_REPOSITION_JOG, Clip.OFFBALL_DENY_STANCE, Clip.REACT_CONCEDED)) {
            if (clip !in seen) failures.add("800 cuadros: no sale $clip")
        }
        if (Clip.SIZE_UP_BOUNCE !in seen && Clip.TRIPLE_THREAT_STANCE !in seen) failures.add("800 cuadros: portador quieto sin SIZE_UP_BOUNCE ni TRIPLE_THREAT_STANCE")
        return seen
    }

    /** Muchos partidos: todas las variantes de festejo y ninguna canasta sin celebrar. */
    fun many(seeds: List<Int>, count: Int) {
        GdxNativesLoader.load()
        for (seed in seeds) play(match(seed), count)
        verdict("${seeds.size} partidos de $count cuadros")
        demand("Partidos")
        if (celebrated < baskets) failures.add("Partidos: $celebrated festejos en $baskets canastas")
        if (conceded < baskets * 3 - baskets / 5) failures.add("Partidos: solo $conceded reacciones de los rivales en $baskets canastas")
        if (contacts < meetings) failures.add("Partidos: $contacts choques en $meetings encuentros")
        if (handGap > 0.10f) failures.add("Partidos: las palmas chocan a $handGap m")
        if (chestGap > 0.62f) failures.add("Partidos: los pechos chocan a $chestGap m")
        if (longest > 0.03f) failures.add("Partidos: el saque se desvía $longest s")
        for (clip in Clip.entries) if (clip.number in 47..52 && clip !in seen) failures.add("Partidos: no sale $clip")
    }

    companion object {
        private const val FRAME = 1f / 60f

        private fun match(seed: Int) = Attributes(6, 6, 6, 6).let {
            GameSession(MatchConfig(target = 999, userControlled = false, hero = it, mates = it, rivals = it, seed = seed * 131 + 7))
        }

        /** Primera semilla cuyo partido cumple [wanted] antes de [seconds]: la jugada que se quiere ver tiene que darse. */
        private fun seedWith(seconds: Float, wanted: (GameSession) -> Boolean) = (1..200).first {
            val session = match(it)
            var t = 0f
            while (t < seconds && !wanted(session)) {
                session.update(FRAME)
                t += FRAME
            }
            t < seconds
        }
        private val CHEERS = setOf(
            Clip.HIGH_FIVE_DAP, Clip.CHEST_BUMP, Clip.CELEB_THREE_POINTER, Clip.CELEB_DUNK_ROAR, Clip.CELEB_POINT_ASSIST
        )
        private val STANDS = setOf(
            Clip.SIZE_UP_BOUNCE, Clip.TRIPLE_THREAT_STANCE, Clip.PIVOT_PROTECT_HOLD, Clip.CATCH_ABSORB, Clip.DRIBBLE_LOW_ATTACK, Clip.DRIBBLE_CRUISE,
            Clip.PROTECT_BODY_DRIBBLE, Clip.BUMP_ABSORB
        )
        private val TRANSIENT = setOf(
            Clip.PASS_CHEST_SNAP, Clip.PASS_BOUNCE_LOW, Clip.PASS_OVERHEAD_LOB, Clip.HANDOFF_PITCH, Clip.STEAL_POKE_LUNGE,
            Clip.CALL_FOR_PASS, Clip.OFFBALL_V_CUT, Clip.OFFBALL_REPOSITION_JOG, Clip.OFFBALL_DENY_STANCE
        )

        fun all(failures: MutableList<String>) {
            LiveMotionTest(failures).eight()
            val shows = listOf(Celebration.ROAR, Celebration.CHEST_BUMP).map { kind ->
                seedWith(120f) { g -> g.players.any { g.celebration.roleOf(it) == kind } }
            }
            LiveMotionTest(failures).many((shows + listOf(23, 25, 26, 28)).distinct(), 9000)
        }

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            if (args.firstOrNull() == "semillas") {
                for (seed in args[1].toInt()..args[2].toInt()) {
                    val own = ArrayList<String>()
                    LiveMotionTest(own).eight(seed)
                    println("semilla $seed: ${own.size} $own")
                }
                return
            }
            if (args.isEmpty()) LiveMotionTest(failures).eight() else LiveMotionTest(failures).many(args[0].split(",").map { it.toInt() }, args[1].toInt())
            failures.take(20).forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "SUPERADA" else "FALLIDA ${failures.size}")
        }
    }
}
