package com.jb.hoops3v3

import com.jb.hoops3v3.gameplay.ClutchKind
import com.jb.hoops3v3.gameplay.ClutchWindow
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.DuelResolver
import com.jb.hoops3v3.gameplay.DuelResult
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.ReboundDuelSystem
import com.jb.hoops3v3.gameplay.StealTrapSystem
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.render.ClutchTimeDirector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Duelos en cámara lenta contra el motor real, con el mismo director que mueve el juego y cuadros de 60 Hz. */
class ClutchDuelTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        rules()
        blocks()
        timing()
        pressure()
        rebounds()
        steals()
        matches()
    }

    /** Partida con el usuario y su director, al ritmo de un móvil. */
    private class Rig(val session: GameSession) {
        val director = ClutchTimeDirector()
        var slowest = 1f
        var closest = 0f

        fun frame(dt: Float = FRAME) {
            session.update(director.advance(dt, dt, session))
            slowest = min(slowest, director.timeScale)
            closest = max(closest, director.closeUp)
        }
    }

    private fun live(seed: Int): Rig {
        val session = GameSession(MatchConfig(seed = seed))
        while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) {
            session.controlled?.let { if (session.hasBall(it)) session.pressPass(it) }
            session.step(Court.DT)
        }
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) p.place(-6.5f + 2.6f * p.index, 10.6f)
        return Rig(session)
    }

    /** Tirador rival a [distance] del aro y defensor del usuario a [gap] entre él y el aro. */
    private fun shootout(seed: Int, distance: Float, gap: Float, angle: Float = 1.4f): Rig {
        val rig = live(seed)
        val s = rig.session
        val shooter = s.players[3]
        shooter.place(0f, 9f)
        s.match.onSecured(shooter)
        s.handler.give(shooter)
        s.takeControl(s.players[0])
        repeat(30) {
            shooter.place(cos(angle) * distance, Court.HOOP_Z + sin(angle) * distance)
            s.players[0].place(cos(angle) * (distance - gap), Court.HOOP_Z + sin(angle) * (distance - gap))
            s.players[0].yaw = shooter.yaw + PI.toFloat()
            rig.frame()
        }
        s.ai.shootNow(shooter)
        return rig
    }

    private class Shot(val result: DuelResult?, val made: Boolean, val rim: Boolean, val kick: Float, val simulated: Boolean, val gap: Float, val rig: Rig)

    /** Juega el tiro con un toque a [error] segundos reales del centro del anillo; nulo, sin tocar. */
    private fun play(rig: Rig, error: Float?, block: Float = -1f, shot: Float = -1f): Shot {
        val s = rig.session
        s.duels.trialBlock = block
        s.duels.trialShot = shot
        val total = s.duels.counts.sum()
        val baskets = s.baskets
        var released = false
        var tapped = false
        var kick = 0f
        var hoop = 0
        for (i in 0 until 400) {
            if (!tapped && error != null && s.clutch.isOpen(ClutchKind.BLOCK) && s.clutch.shown >= ClutchKind.BLOCK.perfect + error - 0.5f * FRAME) {
                s.pressPrimary(s.controlled!!)
                tapped = true
            }
            rig.frame()
            if (System.getProperty("lost") != null && !released && s.handler.owner == null && error == 0f && block < 0f) println("  tiro ${s.duels.shotQuality} tapón ${s.duels.blockQuality} palma ${s.duels.palmGap} ${s.duels.result}")
            if (!released && s.handler.owner == null) {
                released = true
                kick = s.world.ball.vel.len()
                hoop = s.world.hoopHits
            }
            if (released && (s.baskets > baskets || s.handler.owner != null || s.world.ball.pos.y < 0.3f)) break
        }
        val result = if (s.duels.counts.sum() > total) s.duels.result else null
        return Shot(result, s.baskets > baskets, s.world.hoopHits > hoop, kick, s.world.ball.vel.len2() > 0f, s.duels.palmGap, rig)
    }

    private fun rules() {
        verify(DuelResolver.judge(95f, 65f) == DuelResult.BLOCK_CLEAN) { "95 contra 65 no es tapón" }
        verify(DuelResolver.judge(75f, 72f) == DuelResult.CONTEST_HEAVY) { "75 contra 72 no es punteo" }
        verify(DuelResolver.judge(40f, 92f) == DuelResult.SHOT_CLEAN) { "40 contra 92 no es tiro limpio" }
        verify(DuelResolver.judge(77f, 65f) == DuelResult.BLOCK_CLEAN && DuelResolver.judge(53f, 65f) == DuelResult.SHOT_CLEAN) { "Los bordes de 12 no valen" }
        verify(DuelResolver.shotQuality(0.95f, 0.8f, 0f) == 100f) { "La barra perfecta no da 100" }
    }

    private fun blocks() {
        val n = 20
        fun series(block: Float, shot: Float, name: String, want: DuelResult): List<Shot> {
            // Una suelta precipitada de la IA no da tiempo a ningún duelo: esas no cuentan.
            val list = (0 until 40).map { i ->
                play(shootout(4000 + i, 3.6f + 0.085f * i, 0.95f + 0.02f * (i % 5), 0.7f + 0.04f * i), 0f, block, shot)
            }.filter { it.rig.session.clutch.opened[ClutchKind.BLOCK.ordinal] > 0 }.take(n)
            if (System.getProperty("lost") != null) println(list.map { "%.2f/%.2f/%s".format(it.gap, it.rig.slowest, it.result) })
            println("DUELO %.0f contra %.0f: %d/%d %s, salida %.1f-%.1f m/s, dentro %d, al aro o tablero %d, palma a %.2f m (peor %.2f)".format(
                block, shot, list.count { it.result == want }, n, name, list.minOf { it.kick }, list.maxOf { it.kick },
                list.count { it.made }, list.count { it.rim }, list.map { it.gap }.average(), list.maxOf { it.gap }))
            verify(list.all { it.result == want }) { "$name: ${list.map { it.result }}" }
            return list
        }
        val clean = series(95f, 65f, "BLOCK_CLEAN", DuelResult.BLOCK_CLEAN)
        verify(clean.none { it.made } && clean.all { it.kick > 2f }) { "El tapón no despide el balón" }
        val heavy = series(75f, 72f, "CONTEST_HEAVY", DuelResult.CONTEST_HEAVY)
        verify(heavy.none { it.made } && heavy.all { it.rim }) { "Un tiro punteado no acaba en rebote: ${heavy.count { it.made }} dentro, ${heavy.count { it.rim }} al aro" }
        // El tirador de la IA suelta con su pulso; aquí se comprueba que, si su barra era buena, entra limpia.
        val free = series(40f, 92f, "SHOT_CLEAN", DuelResult.SHOT_CLEAN)
        val good = free.filter { it.rig.session.perfectShot || it.made }
        println("    limpios con la barra en 92-98 %: ${good.count { it.made }}/${good.size} dentro")
        val slow = clean.map { it.rig.slowest }
        verify(slow.all { it < 0.26f } && clean.all { it.rig.closest > 0.9f }) { "El duelo no baja a cámara lenta o no hay primer plano" }
        verify(clean.all { it.rig.director.timeScale == 1f }) { "La cámara lenta no vuelve a 1" }
    }

    /** Sin nada impuesto: la puntería del toque decide. */
    private fun timing() {
        val table = StringBuilder()
        val rates = ArrayList<Int>()
        for (error in listOf(null, -0.20f, -0.10f, -0.05f, 0f, 0.05f, 0.10f, 0.16f)) {
            val list = (0 until 30).map { i -> play(shootout(4200 + i, 1.6f + 0.18f * i, 0.9f + 0.03f * (i % 9), 0.6f + 0.06f * i), error) }
            val blocked = list.count { it.result == DuelResult.BLOCK_CLEAN }
            rates += blocked
            table.append("\n    toque %s: tapón %d, punteo %d, limpio %d, sin duelo %d, canastas %d, palma %.2f m".format(
                error?.let { "%+.2f s".format(it) } ?: "ninguno", blocked, list.count { it.result == DuelResult.CONTEST_HEAVY },
                list.count { it.result == DuelResult.SHOT_CLEAN }, list.count { it.result == null }, list.count { it.made }, list.map { it.gap }.average()))
        }
        println("ANILLO DE BLOQUEO, 30 tiros de la IA por fila:$table")
        verify(rates[4] > rates[1] && rates[4] > rates[7] && rates[4] >= 12 && rates[0] == 0) { "La puntería no decide el tapón: $rates" }
    }

    /** Tira el usuario con un rival encima: primer plano sin tocar el ritmo de la barra. */
    private fun pressure() {
        val counts = IntArray(DuelResult.entries.size)
        var made = 0
        var closeUps = 0
        var slowest = 1f
        var none = 0
        for (i in 0 until 40) {
            val rig = live(4600 + i)
            val s = rig.session
            val me = s.players[0]
            val foe = s.players[3]
            s.takeControl(me)
            me.place(0f, 9f)
            s.match.onSecured(me)
            s.handler.give(me)
            repeat(30) {
                me.place(0.4f, 4.6f + 0.05f * i)
                foe.place(0.35f, 3.5f + 0.05f * i - 0.01f * (i % 20))
                foe.yaw = 0f
                rig.frame()
            }
            val before = s.baskets
            s.pressPrimary(me)
            val hold = me.clockAt(0.955f)
            var released = false
            for (n in 0 until 300) {
                if (!released && me.pressClock >= me.clockAt(0.955f) - 0.5f * FRAME) {
                    s.releasePrimary(me, max(me.clockAt(0.955f), hold * 0.5f))
                    released = true
                }
                rig.frame()
                if (s.handler.owner != null && released && !s.hasBall(me)) break
            }
            if (s.duels.counts.sum() == 0) none++
            for (k in counts.indices) counts[k] += s.duels.counts[k]
            if (s.baskets > before) made++
            if (rig.closest > 0.6f) closeUps++
            slowest = min(slowest, rig.slowest)
        }
        println("TIRA EL USUARIO al 95.5 % con un rival a 1.1-1.3 m, 40 tiros: ${counts[0]} tapones, ${counts[1]} punteos, ${counts[2]} limpios, $none sin duelo, $made canastas; primer plano $closeUps/40, ritmo mínimo $slowest")
        verify(closeUps >= 38 && slowest == 1f) { "El primer plano falta o altera la barra: $closeUps, ritmo $slowest" }
        verify(counts[2] > counts[0]) { "Una barra casi perfecta pierde demasiados duelos" }
    }

    // ---------------------------------------------------------------- rebote

    private fun rebound(seed: Int, mine: Float, theirs: Float, error: Float?, user: Float = -1f, rival: Float = -1f): Rig? {
        val rig = live(seed)
        val s = rig.session
        val shooter = s.players[4]
        shooter.place(1.5f - 0.15f * (seed % 20), 7.5f)
        s.match.onSecured(shooter)
        s.handler.give(shooter)
        val ball = s.world.ball
        s.rebound.trialUser = user
        s.rebound.trialRival = rival
        s.ai.shootNow(shooter)
        val me = s.players[0]
        val foe = s.players[3]
        s.takeControl(me)
        var tapped = false
        for (i in 0 until 600) {
            if (!s.rebound.pending && s.handler.owner !== null) {
                me.place(-3f, 6f)
                foe.place(3f, 6f)
            } else if (!s.rebound.pending && s.rebound.left > 0.40f) {
                // Los dos ya están en la pintura cuando el balón pega en el aro.
                val away = max(Court.distanceToHoop(s.rebound.point.x, s.rebound.point.z), 0.3f)
                val x = (Court.HOOP_X - s.rebound.point.x) / away
                val z = (Court.HOOP_Z - s.rebound.point.z) / away
                me.place(s.rebound.point.x + z * mine, max(s.rebound.point.z - x * mine, 0.9f))
                foe.place(s.rebound.point.x - z * theirs, max(s.rebound.point.z + x * theirs, 0.9f))
            }
            s.controlled!!.input.lock = true
            if (!tapped && error != null && s.clutch.isOpen(ClutchKind.REBOUND) && s.clutch.shown >= ClutchKind.REBOUND.perfect + error - 0.5f * FRAME) {
                s.pressPrimary(s.controlled!!)
                tapped = true
            }
            rig.frame()
            if (s.baskets > 0) return null
            if (s.rebound.counts.sum() > 0 && (s.handler.owner != null || s.world.ball.pos.y < 0.25f || i > 590)) return rig
            if (s.rebound.counts.sum() == 0 && ball.pos.y < 0.2f) return null
        }
        return null
    }

    private fun rebounds() {
        val perfect = ReboundDuelSystem.score(100f, 95f, 50f)
        val late = ReboundDuelSystem.score(40f, 55f, 50f)
        println("reboundScore: con box-out y toque perfecto %.1f, rival a destiempo %.1f".format(perfect, late))
        verify(perfect - late >= ReboundDuelSystem.MARGIN) { "La fórmula del rebote no premia sitio y puntería" }

        val won = (0 until 60).mapNotNull { rebound(5000 + it, 0.35f, 1.1f, 0f) }
        val wins = won.count { it.session.rebound.outcome == ReboundDuelSystem.Outcome.USER }
        val held = won.count { it.session.rebound.outcome == ReboundDuelSystem.Outcome.USER && it.session.handler.owner?.team == 0 }
        println("REBOTE con sitio y toque perfecto: %d duelos, %d ganados, %d balones asegurados con la mano (%.0f contra %.0f de media)".format(
            won.size, wins, held, won.map { it.session.rebound.userScore }.average(), won.map { it.session.rebound.rivalScore }.average()))
        verify(won.size >= 15 && wins >= won.size * 0.9f && held >= wins * 0.85f) { "Rebote bien peleado que no se gana: ${won.size}, $wins, $held" }

        val lost = (0 until 60).mapNotNull { rebound(5000 + it, 1.3f, 0.35f, null) }
        val losses = lost.count { it.session.rebound.outcome == ReboundDuelSystem.Outcome.RIVAL }
        println("REBOTE sin tocar y peor colocado: ${lost.size} duelos, $losses perdidos")
        verify(losses >= lost.size * 0.8f) { "Sin tocar también se gana" }

        val tied = (0 until 60).mapNotNull { rebound(5000 + it, 0.5f, 0.5f, 0f, 70f, 66f) }
        val tips = tied.filter { it.session.rebound.outcome == ReboundDuelSystem.Outcome.TIP_OUT }
        println("REBOTE empatado 70-66: ${tied.size} duelos, ${tips.size} palmeos")
        verify(tips.size >= tied.size * 0.9f) { "El empate no palmea: ${tips.size}/${tied.size}" }
        verify(won.all { it.slowest in 0.34f..0.36f }) { "La lenta del rebote no baja a 0.35: ${won.map { it.slowest }}" }
    }

    // ---------------------------------------------------------------- robo

    private enum class Tap { NO, YES }

    private fun duelSteal(seed: Int, gesture: String, tap: Tap): Rig {
        val rig = live(seed)
        val s = rig.session
        val thief = s.players[0]
        val v = s.players[3]
        s.takeControl(thief)
        v.place(0f, 9f)
        s.match.onSecured(v)
        s.handler.give(v)
        val gap = 1.05f + 0.02f * (seed % 15)
        fun pin() {
            v.pos.set(0f, 0f, 8f)
            v.vel.setZero()
            v.yaw = PI.toFloat()
            thief.pos.set(0f, 0f, 8f - gap)
            thief.vel.setZero()
            thief.yaw = 0f
            thief.input.lock = true
        }
        v.hasDribbled = true
        // Lejos hasta que el bote coja ritmo; al acercarse empieza el duelo.
        repeat(50 + seed % 13) {
            pin()
            thief.place(0f, 4f)
            if (gesture != "amago") v.input.moveZ = -0.5f
            s.step(Court.DT, brains = false)
        }
        // Dos pasos ya encarados: el cuerpo tiene que haber girado de verdad. A más de 1.55 m, para que nada empiece aún.
        repeat(2) {
            pin()
            thief.pos.z = 8f - 1.8f
            s.step(Court.DT, brains = false)
        }
        pin()
        when (gesture) {
            "cruce" -> {
                v.beginDribble(Dribble.CROSSOVER_FRONT, 1f, 0f)
                s.handler.cross()
            }
            "duda" -> v.beginDribble(Dribble.HESI_PULL, 0f, -1f)
            "espalda" -> {
                v.beginDribble(Dribble.BEHIND_THE_BACK, 1f, 0f)
                s.handler.cross()
            }
            "amago" -> {
                s.handler.hold()
                s.pumpFake(v)
            }
        }
        if (gesture != "bote" && gesture != "amago") s.finta.trial(v, thief)
        var tapped = false
        for (i in 0 until 90) {
            if (!tapped && s.clutch.kind?.trap != true && s.trap.hits + s.trap.bitten + s.trap.reads == 0) {
                thief.pos.set(0f, 0f, 8f - gap)
                thief.vel.setZero()
                v.pos.x = 0f
                v.pos.z = 8f
                v.vel.setZero()
            }
            if (tap == Tap.YES && !tapped && s.clutch.kind?.trap == true && s.clutch.shown > 0.22f) {
                s.pressSecondary(thief)
                tapped = true
            }
            s.players[0].input.lock = true
            rig.frame()
            if (System.getProperty("lost") != null && seed % 20 == 3 && i < 4) println("$gesture $i kind=${s.clutch.kind} own=${s.hasBall(v)} mv=${v.move} d=${v.distanceTo(thief)} me=${thief.move}/${thief.balanced} yaw=${thief.yaw} ctl=${s.controlled?.index} ph=${s.match.phase} cd=${s.clutch.cooldown} id=${s.finta.signalTo(thief).id} age=${s.finta.signalTo(thief).age} care=${s.steals.careless(v)} cov=${s.steals.covered(thief, v)} op=${s.clutch.opened.toList()} rest=${s.trap.javaClass.getDeclaredField("rest").also { it.isAccessible = true }.get(s.trap)} style=${s.handler.style} drib=${s.handler.dribbling}")
            if (s.steals.pokes > 0) break
        }
        return rig
    }

    private fun steals() {
        for (gesture in listOf("cruce", "bote")) {
            val list = (0 until 20).map { duelSteal(6000 + it, gesture, Tap.YES) }
            val real = list.count { it.session.clutch.opened[ClutchKind.STEAL_WINDOW_REAL.ordinal] > 0 }
            val hit = list.count { it.session.steals.pokes > 0 }
            println("VENTANA REAL ($gesture): $real/20 avisos, $hit/20 robos o desvíos físicos, ritmo ${"%.2f".format(list.minOf { it.slowest })}")
            verify(real == 20 && hit >= 19) { "Tocar en la ventana real ($gesture) conecta $hit de $real" }
            verify(list.all { it.closest == 0f }) { "El robo no debe acercar la cámara" }
        }
        for (gesture in listOf("amago", "duda", "espalda")) {
            var stunned = 0
            var longest = 0f
            var shortest = 9f
            var baits = 0
            var touched = 0
            for (i in 0 until 20) {
                val rig = duelSteal(6100 + i, gesture, Tap.YES)
                val s = rig.session
                if (s.clutch.opened[ClutchKind.STEAL_WINDOW_BAIT.ordinal] > 0) baits++
                if (s.trap.bitten > 0) stunned++
                if (s.steals.pokes > 0) touched++
            }
            // El castigo se mide aparte, paso a paso.
            val probe = duelSteal(6140, gesture, Tap.NO).session
            val held = (0 until 20).map { duelSteal(6160 + it, gesture, Tap.NO) }
            val firm = held.count { it.session.trap.reads > 0 && it.session.players[0].let { p -> p.slip == 0f && p.recovery == 0f && p.beaten == 0f } }
            verify(probe.trap.bitten == 0) { "Sin tocar también pica" }
            for (i in 0 until 10) {
                val t = stunTime(6200 + i, gesture)
                longest = max(longest, t)
                shortest = min(shortest, t)
            }
            println("CEBO ($gesture): $baits/20 avisos, $stunned/20 picados con $touched balones tocados, fuera %.2f-%.2f s; sin tocar $firm/20 firmes".format(shortest, longest))
            verify(baits == 20 && stunned == 20 && touched == 0) { "Cebo $gesture: $baits avisos, $stunned picados, $touched tocados" }
            verify(abs(shortest - StealTrapSystem.STUN) < 0.02f && abs(longest - StealTrapSystem.STUN) < 0.02f) { "STUNNED_BY_FAKE dura $shortest-$longest s" }
            verify(firm == 20) { "Aguantar la finta ($gesture) no mantiene la posición: $firm/20" }
        }
    }

    /** Segundos de juego que el picado está sin poder hacer nada. */
    private fun stunTime(seed: Int, gesture: String): Float {
        val s = GameSession(MatchConfig(seed = seed))
        while (s.match.phase != Phase.LIVE_PLAY || s.inbounding) {
            s.controlled?.let { if (s.hasBall(it)) s.pressPass(it) }
            s.step(Court.DT)
        }
        s.handler.owner?.let { s.dropBall(it) }
        s.passes.reset()
        for (p in s.players) p.place(-6.5f + 2.6f * p.index, 10.6f)
        val me = s.players[0]
        val v = s.players[3]
        s.takeControl(me)
        v.place(0f, 8f)
        s.match.onSecured(v)
        s.handler.give(v)
        me.place(0f, 6.9f)
        me.yaw = 0f
        s.step(Court.DT, brains = false)
        s.clutch.begin(ClutchKind.STEAL_WINDOW_BAIT, v, me, s.world.ball.pos)
        s.pressSecondary(me)
        check(s.trap.stunned(me)) { "No pica en $gesture" }
        var clock = 0f
        while (!me.balanced || me.move != Move.NONE) {
            s.step(Court.DT)
            clock += Court.DT
            if (clock > 2f) break
        }
        return clock
    }

    // ---------------------------------------------------------------- partidos

    /** Usuario mecánico: marca, responde a los anillos con pulso humano y ataca sin florituras. */
    private class Bot(private val s: GameSession, seed: Int, private val taps: Boolean) {
        private val random = java.util.Random(seed.toLong())
        private var plan = 0f
        private var answered = false
        private var seen: ClutchKind? = null
        private var holding = 0f
        private var clock = 0f

        fun act(dt: Float) {
            val me = s.controlled ?: return
            clock += dt
            if (s.match.phase == Phase.INBOUND_CHECK && s.hasBall(me)) {
                s.pressPass(me)
                return
            }
            val kind = s.clutch.kind
            if (kind != seen) {
                seen = kind
                answered = kind == null || kind == ClutchKind.PRESSURE || !taps ||
                    // Al cebo pica dos de cada cinco veces.
                    kind == ClutchKind.STEAL_WINDOW_BAIT && random.nextFloat() > 0.4f
                if (kind != null) plan = if (kind.trap) 0.26f + 0.05f * random.nextGaussian().toFloat() else kind.perfect + 0.07f * random.nextGaussian().toFloat()
            }
            if (!answered && s.clutch.shown >= plan) {
                answered = true
                s.tapClutch()
                return
            }
            me.input.lock = !s.attacking(0)
            me.input.body = me.input.lock
            me.input.moveX = 0f
            me.input.moveZ = 0f
            if (!s.hasBall(me)) return
            if (me.move == Move.GATHER || me.shooting) {
                if (me.holdTime < 0f && me.pressClock >= me.clockAt(holding)) s.releasePrimary(me, me.clockAt(holding))
                return
            }
            val d = max(me.hoopDistance, 0.1f)
            if (s.match.mustClear) {
                me.input.moveZ = 1f
                return
            }
            val x = (Court.HOOP_X - me.pos.x) / d
            val z = (Court.HOOP_Z - me.pos.z) / d
            me.input.moveX = x + 0.6f * sin(clock * 1.7f)
            me.input.moveZ = z
            if (me.move != Move.NONE) return
            val open = s.openness(me)
            if (d < 6.4f && (open > 1.5f && random.nextFloat() < 0.05f || random.nextFloat() < 0.012f) || d < 1.8f || s.match.shotClock < 2f) {
                holding = (0.95f + 0.05f * random.nextGaussian().toFloat()).coerceIn(0.6f, 1.08f)
                s.pressPrimary(me)
            } else if (random.nextFloat() < 0.006f) s.pressPass(me)
            else if (open < 1.4f && random.nextFloat() < 0.02f) s.pressSecondary(me)
        }
    }

    private fun matches(taps: Boolean = true) {
        val opened = IntArray(ClutchKind.entries.size)
        val duels = IntArray(DuelResult.entries.size)
        val boards = IntArray(ReboundDuelSystem.Outcome.entries.size)
        var seconds = 0f
        var slow = 0f
        var longest = 0f
        var shortestRest = 9f
        var rescues = 0
        var sequences = 0
        var stuck = 0
        var dead = 0
        var hits = 0
        var bites = 0
        var reads = 0
        val score = IntArray(2)
        var over = 0
        for (game in 1..MATCHES) {
            val session = GameSession(MatchConfig(target = 21, seed = game * 733))
            val rig = Rig(session)
            val bot = Bot(session, game, taps)
            var clock = 0f
            var lastSlow = -9f
            var was = false
            while (session.match.phase != Phase.OVER && clock < 1200f) {
                bot.act(FRAME)
                rig.frame()
                clock += FRAME
                val now = session.clutch.kind?.slow == true
                if (now && !was && lastSlow > 0f) shortestRest = min(shortestRest, clock - lastSlow)
                if (was && !now) lastSlow = clock
                was = now
                if (rig.director.timeScale < 1f) slow += FRAME
                longest = max(longest, rig.director.clutchTimer)
                dead = if (session.match.phase == Phase.LIVE_PLAY) 0 else dead + 1
                // Parado el juego, la lenta tiene lo que dura la rampa para irse.
                if (dead > 8 && rig.director.timeScale != 1f) stuck++
            }
            if (session.match.phase == Phase.OVER) over++
            seconds += clock
            for (i in opened.indices) opened[i] += session.clutch.opened[i]
            for (i in duels.indices) duels[i] += session.duels.counts[i]
            for (i in boards.indices) boards[i] += session.rebound.counts[i]
            rescues += rig.director.rescues
            sequences += rig.director.sequences
            hits += session.trap.hits
            bites += session.trap.bitten
            reads += session.trap.reads
            for (t in 0..1) score[t] += session.match.score[t]
        }
        println("PARTIDOS a 21 con usuario mecánico: $over/$MATCHES acabados, ${seconds.toInt()} s reales, marcador total ${score[0]}-${score[1]}")
        println("    ventanas ${ClutchKind.entries.joinToString { "${it.name} ${opened[it.ordinal]}" }}; $sequences lentas, una cada %.0f s, %.1f %% del tiempo; la más larga %.2f s, descanso mínimo %.2f s, seguro $rescues veces".format(
            seconds / max(sequences, 1), 100f * slow / seconds, longest, shortestRest))
        println("    duelos ${DuelResult.entries.joinToString { "${it.name} ${duels[it.ordinal]}" }}; rebotes ${ReboundDuelSystem.Outcome.entries.joinToString { "${it.name} ${boards[it.ordinal]}" }}; robos en ventana $hits, picados $bites, leídos $reads")
        verify(over == MATCHES) { "Partidos sin acabar" }
        verify(longest <= ClutchTimeDirector.LIMIT && rescues == 0 && stuck == 0) { "Lenta atascada: $longest s, $rescues rescates, $stuck cuadros" }
        verify(shortestRest >= ClutchWindow.COOLDOWN - 0.04f) { "Dos lentas a $shortestRest s" }
        verify(ClutchKind.entries.all { opened[it.ordinal] > 0 }) { "Alguna ventana nunca aparece: ${opened.toList()}" }
    }

    companion object {
        private const val FRAME = 1f / 60f
        private const val MATCHES = 8

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            val test = ClutchDuelTest(failures)
            when (args.firstOrNull()) {
                "tiro" -> { test.rules(); test.blocks() }
                "anillo" -> { test.timing(); test.pressure() }
                "rebote" -> test.rebounds()
                "robo" -> test.steals()
                "partidos" -> test.matches()
                "pasivo" -> test.matches(taps = false)
                else -> test.run()
            }
            failures.forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "DUELOS SUPERADOS" else "DUELOS FALLIDOS")
        }
    }
}
