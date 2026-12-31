package com.jb.hoops3v3

import com.jb.hoops3v3.ai.Advantage
import com.jb.hoops3v3.ai.DefRole
import com.jb.hoops3v3.ai.OffAction
import com.jb.hoops3v3.ai.ReadAndReactOffense
import com.jb.hoops3v3.ai.ReboundRole
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.PickAndRollSystem
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Los cinco pilares del cerebro táctico, medidos en partidos de 1000 cuadros sin guion. */
class BrainTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    // Pases.
    private var passes = 0
    private var answered = 0
    private var cuts = 0
    private var aways = 0
    private var frozen = 0

    // Penetraciones.
    private var drives = 0
    private var laneSeen = 0
    private var laneOpen = 0
    private var dunkers = 0
    private var dunkerArrived = 0
    private var helped = 0
    private var helpedDunker = 0

    // Defensa y pantallas.
    private var splitFrames = 0
    private var splitNear = 0
    private var splitGap = 0f
    private var spaced = 0
    private var close = 0
    private var closest = 9f
    private var crowd = 0

    // Rebotes.
    private var shots = 0
    private var wrongSafety = 0
    private var safetyFrames = 0
    private var safetyOut = 0
    private var safetyDistance = 0f
    private var underRim = 0
    private var packed = 0

    // Portador.
    private var scanTime = 0f
    private var scans = 0
    private var early = 0
    private var stuck = 0f
    private var frames = 0

    private val sums = java.util.TreeMap<String, Int>()
    private fun add(k: String, n: Int) = sums.merge(k, n, Int::plus)

    fun run(from: Int = 0, until: Int = GAMES, user: Boolean = false) {
        for (g in from until until) play(g, user)
        report(user)
    }

    private class Watch {
        var pass = -1f
        var x = 0f
        var z = 0f
        var travel = 0f
        var seen = OffAction.SPACE
        var still = 0f
        var dunk = false
        var split = 0f
        var hold = 0f
    }

    private fun play(game: Int, user: Boolean) {
        val s = GameSession(MatchConfig(target = 999, userControlled = user, seed = 9100 + game))
        val watch = Array(6) { Watch() }
        var reads = 0
        var driving = false
        var driveAge = 0f
        var laneAsked = true
        var drifter: Player? = null
        var help = false
        var wasLive = false
        var upTime = 0f
        var stage = PickAndRollSystem.Stage.IDLE
        var team = 0
        for (n in 0 until FRAMES) {
            // El usuario que solo mueve el balón: sus compañeros tienen que jugar solos.
            s.controlled?.let {
                if (s.hasBall(it) && (s.match.phase == Phase.INBOUND_CHECK || s.handler.heldClock > 1.2f)) s.pressPass(it)
                val toward = if (s.hasBall(it) && s.match.mustClear) 1f else 0f
                it.input.moveZ = toward
            }
            for (k in 0 until 4) {
                s.step(Court.DT)
                val o = s.ai.offense
                if (o.reads != reads) {
                    reads = o.reads
                    val from = s.passes.active?.from ?: s.players.firstOrNull { s.ai.actionOf(it) == OffAction.READ_PASS }?.index ?: continue
                    watch[from].apply { pass = 0f; x = s.players[from].pos.x; z = s.players[from].pos.z; travel = 0f; seen = OffAction.READ_PASS }
                    team = s.players[from].team
                }
                for (p in s.players) {
                    val w = watch[p.index]
                    if (w.pass < 0f) continue
                    // La jugada se acabó antes de que pudiera responder: no cuenta.
                    val dead = s.match.phase != Phase.LIVE_PLAY || s.match.possession != team || !p.active || s.shotLive
                    w.pass += Court.DT
                    val a = s.ai.actionOf(p)
                    if (w.seen == OffAction.READ_PASS && (a == OffAction.CUT || a == OffAction.AWAY_SCREEN)) w.seen = a
                    if (dead || s.hasBall(p)) {
                        if (w.pass < 0.35f || w.seen == OffAction.READ_PASS) { w.pass = -1f; continue }
                    }
                    w.travel = max(w.travel, p.distanceTo(w.x, w.z))
                    if (w.pass < 1.2f && !dead) continue
                    passes++
                    if (w.seen == OffAction.CUT) cuts++ else if (w.seen == OffAction.AWAY_SCREEN) aways++
                    if (w.seen != OffAction.READ_PASS) answered++
                    if (w.pass >= 1.2f && w.travel < 0.8f && !p.screening) frozen++
                    w.pass = -1f
                }
            }
            frames++
            val owner = s.handler.owner
            val o = s.ai.offense
            val live = s.match.phase == Phase.LIVE_PLAY
            // ---- penetración
            if (o.driving && !driving) { driveAge = 0f; laneAsked = false; drifter = null; help = false }
            driving = o.driving
            if (driving && owner != null) {
                driveAge += FRAME
                if (owner.hoopDistance < 4.2f && s.balance.helper != null && !help) { help = true; helped++ }
                if (!laneAsked && owner.hoopDistance < 4.2f && driveAge > 0.35f) {
                    laneAsked = true
                    drives++
                    drifter = s.players.firstOrNull { s.ai.actionOf(it) == OffAction.DRIFT && it.team == owner.team }
                    if (drifter != null) laneSeen++
                }
                // Línea limpia en algún momento de la penetración: ahí es cuando sale el pase de vuelta.
                val d = drifter
                if (d != null && laneAsked && d.team == owner.team && d !== owner && s.passes.laneClearance(owner, d) > 0.7f) {
                    laneOpen++
                    drifter = null
                }
            }
            for (p in s.players) {
                val w = watch[p.index]
                if (s.ai.actionOf(p) == OffAction.DUNKER) {
                    if (!w.dunk) { dunkers++; w.dunk = true; w.hold = 9f }
                    val d = min(p.distanceTo(ReadAndReactOffense.DUNKER_X, ReadAndReactOffense.DUNKER_Z), p.distanceTo(-ReadAndReactOffense.DUNKER_X, ReadAndReactOffense.DUNKER_Z))
                    if (w.hold > 1f && d < 1f) { dunkerArrived++; w.hold = 0f }
                } else w.dunk = false
                // ---- ayuda del que ayuda
                if (s.ai.defense.roleOf(p) == DefRole.SPLIT && p !== s.controlled) {
                    w.split += FRAME
                    if (w.split > 0.7f) {
                        val m = s.ai.defense.between
                        splitFrames++
                        val d = p.distanceTo(m.x, m.z)
                        splitGap += d
                        if (d < 1f) splitNear++
                    }
                } else w.split = 0f
                // ---- congelados
                val idle = live && p.active && p !== s.controlled && p !== owner && p.speed < 0.1f && !p.screening && abs(p.pos.x) > 7.6f
                w.still = if (idle) w.still + FRAME else 0f
                stuck = max(stuck, w.still)
            }
            // ---- espaciado de los que atacan, salvo en pantalla, entrega o con el balón en el aire
            if (live && owner != null && !s.match.mustClear) {
                val pick = s.picks.stage != PickAndRollSystem.Stage.IDLE
                for (i in 0..2) for (j in i + 1..2) {
                    val a = s.players[owner.team * 3 + i]
                    val b = s.players[owner.team * 3 + j]
                    if (!a.active || !b.active || pick || near(s, a) || near(s, b)) continue
                    val d = a.distanceTo(b)
                    spaced++
                    if (d < 2f) { close++; if (DEBUG) println("CERCA $game/$n %.2f ${a.index}${s.ai.actionOf(a)} ${b.index}${s.ai.actionOf(b)} o${owner.index} (%.1f %.1f) (%.1f %.1f)".format(d, a.pos.x, a.pos.z, b.pos.x, b.pos.z)) }
                    closest = min(closest, d)
                }
            }
            if (live) {
                val inside = s.players.count { it.active && it.hoopDistance < 2.6f }
                if (inside == 6) { crowd++; if (DEBUG) println("ZONA $game/$n o${owner?.index} " + s.players.joinToString { "%.1f,%.1f ${s.ai.actionOf(it)}".format(it.pos.x, it.pos.z) }) }
            }
            // ---- rebote
            val up = live && s.ai.rebounds.active
            if (up && !wasLive) {
                shots++
                upTime = 0f
            }
            upTime += FRAME
            if (up) {
                for (t in 0..1) {
                    val safe = s.players.filter { it.team == t && s.ai.rebounds.roleOf(it) == ReboundRole.SAFETY }
                    if (safe.size != 1) wrongSafety++
                    // Llega a su sitio en un segundo como mucho.
                    if (upTime > 1f) for (p in safe) {
                        safetyFrames++
                        safetyDistance += p.hoopDistance
                        if (p.hoopDistance > 5.5f) safetyOut++
                    }
                }
                val inside = s.players.count { it.active && it.hoopDistance < 3f }
                underRim = max(underRim, inside)
                if (inside == 6 && upTime > 0.6f) { packed++; if (DEBUG) println("SEIS $game/$n ${s.shotLive} " + s.players.joinToString { "%.1f,%.1f ${s.ai.rebounds.roleOf(it)}".format(it.pos.x, it.pos.z) }) }
            }
            wasLive = up
            // ---- triple amenaza: cuánto tarda en botar quien recibe sin ventaja
            if (live && owner != null && !s.match.mustClear) {
                val w = watch[owner.index]
                if (s.handler.heldClock < FRAME * 1.5f && s.ai.advantage.state == Advantage.NO_ADVANTAGE && !owner.hasDribbled) w.hold = -1f
                if (w.hold == -1f && (owner.hasDribbled || owner.move == Move.PASS || owner.move == Move.GATHER)) {
                    scans++
                    scanTime += s.handler.heldClock
                    if (s.handler.heldClock < 0.45f && s.ai.advantage.state == Advantage.NO_ADVANTAGE) early++
                    w.hold = 9f
                }
            }
            stage = s.picks.stage
        }
        val p = s.picks
        add("pantallas", p.sets); add("roll", p.rolls); add("pop", p.pops); add("slip", p.slips); add("sin usar", p.unused)
        add("cambio", p.coverages[1]); add("por detrás", p.coverages[2]); add("por delante", p.coverages[3])
        add("rotaciones", s.balance.rotations); add("splits", s.ai.defense.splits); add("stunts", s.ai.defense.stunts); add("recuperaciones", s.ai.defense.recoveries)
        add("kicks", s.ai.offense.kicks); add("swing", s.ai.swingPasses); add("closeouts", s.ai.closeouts); add("contra la pared", s.ai.wallDrives)
        add("indirectas plantadas", s.ai.offense.awaysSet); add("lifts", s.ai.offense.lifts); add("drifts", s.ai.offense.drifts); add("canastas", s.baskets)
        add("clears", s.match.clears)
        for (a in Advantage.entries) add(a.name, s.ai.advantage.counts[a.ordinal])
    }

    /** En pantalla indirecta, corte o entrega se cruzan a propósito. */
    private fun near(s: GameSession, p: Player) = p.screening || s.ai.actionOf(p).let { it == OffAction.AWAY_SCREEN || it == OffAction.HANDOFF } ||
        s.passes.handOff != null

    private fun Player.distanceTo(x: Float, z: Float): Float {
        val dx = pos.x - x
        val dz = pos.z - z
        return sqrt(dx * dx + dz * dz)
    }

    private fun report(user: Boolean) {
        println("READ & REACT: $frames cuadros; $passes pases con respuesta posible, $answered respondidos (%.1f %%): $cuts cortes y $aways pantallas indirectas, $frozen congelados".format(100f * answered / max(passes, 1)))
        println("DRIVE & KICK: $drives penetraciones a menos de 4.2 m, línea abierta al del lado del balón $laneOpen/$laneSeen, $helped con ayuda, $dunkers al poste corto ($dunkerArrived llegan)")
        println("DEFENSA: split a %.2f m del punto medio, a menos de 1 m el %.0f %% de $splitFrames cuadros; compañeros a menos de 2 m el %.2f %% (mínimo %.2f m), seis en la zona $crowd cuadros".format(splitGap / max(splitFrames, 1), 100f * splitNear / max(splitFrames, 1), 100f * close / max(spaced, 1), closest))
        println("REBOTE: $shots tiros, $wrongSafety cuadros sin un SAFETY exacto por equipo, SAFETY a %.2f m del aro de media (fuera de 5.5 m el %.0f %%), hasta $underRim jugadores bajo el aro, $packed cuadros con los seis".format(safetyDistance / max(safetyFrames, 1), 100f * safetyOut / max(safetyFrames, 1)))
        println("PORTADOR: mirada media sin ventaja %.2f s en $scans recepciones, $early arranques prematuros; parado en la reja %.2f s".format(scanTime / max(scans, 1), stuck))
        println("TOTALES: $sums")
        fun n(k: String) = sums[k] ?: 0
        verify(answered >= passes * 0.9f && passes > 20) { "Solo $answered de $passes pasadores cortan o bloquean" }
        verify(frozen <= passes * 0.06f) { "$frozen pasadores se quedan parados" }
        verify(cuts > 0 && aways > 0 && n("indirectas plantadas") > 0) { "$cuts cortes, $aways pantallas indirectas" }
        verify(close <= spaced * 0.025f) { "Compañeros amontonados en $close de $spaced cuadros" }
        verify(n("contra la pared") == 0) { "${n("contra la pared")} arrancadas contra un defensor plantado" }
        verify(stuck < 2f) { "Un jugador congelado contra la reja %.1f s".format(stuck) }
        // El usuario del guion ni tira ni entra: el resto solo tiene sentido con las seis inteligencias.
        if (user) return
        verify(drives > 5 && laneOpen >= laneSeen * 0.45f && laneSeen > 0) { "Solo $laneOpen de $laneSeen líneas de pase abiertas en $drives penetraciones" }
        verify(dunkers > 0 && dunkerArrived > 0 && n("kicks") > 0) { "$dunkers cortes al poste corto, $dunkerArrived llegan, ${n("kicks")} pases de vuelta" }
        verify(n("roll") > 0 && n("pop") > 0 && n("slip") > 0) { "Continuaciones: ${n("roll")} roll, ${n("pop")} pop, ${n("slip")} slip" }
        verify(n("cambio") > 0 && n("por detrás") > 0 && n("por delante") > 0) { "Faltan coberturas de pantalla" }
        verify(n("splits") > 0 && splitNear >= splitFrames * 0.6f && n("stunts") > 0) { "La ayuda del que ayuda no llega al medio" }
        verify(shots > 10 && wrongSafety == 0) { "$wrongSafety cuadros sin un SAFETY por equipo en $shots tiros" }
        verify(safetyOut >= safetyFrames * 0.85f) { "El SAFETY abandona el arco" }
        verify(packed <= frames * 0.0005f) { "Los seis bajo el aro en $packed cuadros" }
    }

    companion object {
        private const val GAMES = 200
        private const val FRAMES = 1000
        private const val FRAME = 1f / 60f
        private val DEBUG = System.getenv("DEBUG") != null

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            val from = args.getOrElse(0) { "0" }.toInt()
            BrainTest(failures).run(from, args.getOrElse(1) { "${from + GAMES}" }.toInt(), args.getOrNull(2) == "usuario")
            failures.distinct().take(30).forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "CEREBRO SUPERADO" else "${failures.size} FALLOS")
        }
    }
}
