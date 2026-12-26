package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.GdxNativesLoader
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Contact
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.InteractionContactSystem
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.StealPhysicsSystem
import com.jb.hoops3v3.physics.Court
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Robo, fintas de suelo y aire y choques emparejados: las tres pruebas del contacto. */
class ContactTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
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
            p.place(-6.5f + 2.6f * p.index, 11.5f)
            p.input.clear()
        }
        return session
    }

    private fun give(session: GameSession, p: Player, dribbling: Boolean) {
        session.handler.give(p)
        session.match.onSecured(p)
        if (dribbling) session.handler.enterHand()
    }

    private fun step(session: GameSession, brains: Boolean = false) {
        session.match.renewClock()
        session.step(Court.DT, brains = brains)
    }

    // ---------------------------------------------------------------- 1. robo

    /** Veinte robos a tiempo contra un balón expuesto y veinte contra la espalda. */
    fun steals() {
        var hits = 0
        var direct = 0
        var lunge = 0f
        var hold = 0f
        val kinds = IntArray(3)
        for (i in 0 until 20) {
            val session = live(1100 + i)
            val thief = session.players[0]
            val victim = session.players[3]
            val gap = 1.05f + 0.05f * (i % 6)
            victim.place(0f, 6f)
            victim.yaw = PI.toFloat()
            give(session, victim, dribbling = true)
            repeat(100 + 17 * i) {
                victim.vel.setZero()
                victim.yaw = PI.toFloat()
                step(session)
            }
            thief.place(0.12f * (i % 3 - 1), 6f - gap)
            thief.yaw = 0f
            val kind = i % 3
            when (kind) {
                0 -> {
                    val side = if (i % 2 == 0) 1f else -1f
                    victim.handSide = -side
                    victim.beginDribble(Dribble.CROSSOVER_FRONT, victim.right.x * side, victim.right.z * side)
                    session.handler.cross()
                    repeat(40) { step(session) }
                }
                1 -> {
                    victim.beginDribble(Dribble.HESI_PULL, victim.forward.x, victim.forward.z)
                    repeat(30) { step(session) }
                }
                // Bote parado: se mete la mano cuando el balón baja.
                else -> while (session.handler.state != BallState.BOUNCE) step(session)
            }
            session.pressSecondary(thief)
            var worked = false
            for (n in 0 until 90) {
                step(session)
                if (!worked && session.steals.pokes > 0) {
                    worked = true
                    hits++
                    kinds[kind]++
                    direct += session.steals.strips
                    hold = max(hold, session.impactHold)
                    verify(!session.hasBall(victim) && session.contacts.count(Contact.STEAL_JOLT) == 1) { "El robo $i no hace perder el control" }
                }
            }
        }
        // El paso entero, sin nada que lo corte.
        val alone = live(1290)
        alone.players[0].place(0f, 6f)
        val from = Vector3(alone.players[0].pos)
        alone.pressSecondary(alone.players[0])
        while (alone.players[0].move == Move.STEAL) step(alone)
        lunge = from.dst(alone.players[0].pos)
        var clean = 0
        var stumbles = 0
        var fouls = 0
        for (i in 0 until 20) {
            val session = live(1300 + i)
            val thief = session.players[0]
            val victim = session.players[3]
            victim.place(0f, 6f)
            give(session, victim, dribbling = true)
            // De espaldas al ladrón, con el balón al otro lado del cuerpo.
            repeat(60 + 13 * i) {
                victim.vel.setZero()
                victim.yaw = 0f
                victim.input.body = true
                step(session)
            }
            thief.place(0f, 6f - 0.85f - 0.03f * (i % 8))
            thief.yaw = 0f
            session.pressSecondary(thief)
            repeat(90) {
                victim.input.body = true
                if (session.hasBall(victim)) victim.yaw = 0f
                step(session)
            }
            clean += session.steals.pokes
            stumbles += session.steals.whiffs
            fouls += session.steals.reachIns
        }
        println("ROBO: $hits/20 conectan con el balón expuesto (cruce ${kinds[0]}/7, duda ${kinds[1]}/7, bote ${kinds[2]}/6; $direct directos a la mano), paso %.2f m, imagen congelada %.0f ms; de espaldas $clean/20 limpios, $stumbles al aire y $fouls faltas".format(lunge, hold * 1000f))
        verify(hits >= 12) { "Solo $hits/20 robos conectan" }
        verify(clean == 0) { "$clean robos limpios contra la espalda" }
        verify(stumbles + fouls == 20) { "Un intento contra la espalda sale gratis" }
        verify(lunge in 0.44f..0.56f) { "El paso de alcance mide $lunge m" }
        verify(abs(hold - StealPhysicsSystem.CLEAN_HOLD) < 1e-4f) { "El golpe limpio congela $hold s" }
        intercepts()
    }

    /** Pases rivales que cruzan a menos de 1.1 m. */
    private fun intercepts() {
        var touched = 0
        var leaps = 0
        var low = 0
        for (i in 0 until 12) {
            val session = live(1500 + i)
            val from = session.players[3]
            val to = session.players[4]
            val thief = session.players[0]
            from.place(-3.2f, 7f)
            to.place(3.2f, 7f)
            thief.place(0f, 7f - 0.4f - 0.05f * i)
            thief.yaw = 0f
            give(session, from, dribbling = false)
            step(session)
            session.passTo(from, to)
            for (n in 0 until 200) {
                step(session)
                if (thief.move == Move.NONE && session.passes.active != null && session.world.ball.pos.x > -1.9f && leaps + low <= i) {
                    session.pressSecondary(thief)
                    if (thief.reaching) leaps++ else low++
                }
                if (session.steals.intercepts > 0) {
                    touched++
                    break
                }
            }
        }
        println("PASES: $leaps saltos a la línea y $low zarpazos a pases picados, $touched/12 cortados o cazados")
        verify(leaps + low >= 10 && leaps > 0 && touched >= 8) { "Intercepciones flojas: $leaps saltos, $low abajo, $touched cortes" }
    }

    // ---------------------------------------------------------------- 2. fintas

    fun feints() {
        ground()
        pump()
        air()
    }

    /** El defensor de la IA recibe la señal y su cuerpo se va al lado falso antes de ver el quiebre. */
    private fun ground() {
        var signals = 0
        var bites = 0
        var shifted = 0
        var drift = 0f
        for (i in 0 until 20) {
            val session = live(1700 + i)
            val me = session.players[0]
            val foe = session.players[3]
            session.players[1].place(-5.5f, 10f)
            session.players[2].place(5.5f, 10f)
            me.place(0f, 7f)
            give(session, me, dribbling = true)
            foe.place(0f, 5.5f)
            // La IA asienta la marca; el atacante sigue quieto.
            repeat(150) {
                me.input.clear()
                me.place(0f, 7f)
                if (!session.hasBall(me)) return@repeat
                step(session, brains = true)
            }
            if (!session.hasBall(me)) continue
            val before = session.finta.sent
            val bitten = session.finta.bites
            me.begin(Move.NONE)
            me.feintCooldown = 0f
            session.handler.enterHand()
            me.input.clear()
            session.pressSecondary(me)
            if (session.finta.sent == before) continue
            signals++
            val s = session.finta.signalTo(foe)
            val start = foe.pos.x * s.falseX + foe.pos.z * s.falseZ
            var most = 0f
            repeat(110) {
                me.input.clear()
                step(session, brains = true)
                most = max(most, foe.pos.x * s.falseX + foe.pos.z * s.falseZ - start)
            }
            if (session.finta.bites > bitten) {
                bites++
                if (most > 0.10f) shifted++
                drift += most
            }
        }
        println("FINTA DE SUELO: $signals/20 señales, el defensor muerde $bites y se va al lado falso en $shifted (%.2f m de media)".format(drift / max(bites, 1)))
        verify(signals >= 18) { "Solo $signals señales de 20 fintas" }
        verify(bites >= 8 && shifted >= bites * 0.8f) { "La IA no muerde: $bites mordidas, $shifted desplazamientos" }
    }

    /** FINTA quieto en triple amenaza: siempre amago de tiro, con los pies en el suelo. */
    private fun pump() {
        var done = 0
        for (i in 0 until 10) {
            val session = live(1900 + i)
            val me = session.players[0]
            me.place(0f, 6f)
            give(session, me, dribbling = false)
            repeat(80) { step(session) }
            session.pressSecondary(me)
            var top = 0f
            var glued = me.move == Move.PUMP_FAKE
            while (me.move == Move.PUMP_FAKE) {
                top = max(top, session.world.ball.pos.y)
                glued = glued && me.grounded && me.speed < 0.3f
                step(session)
            }
            if (glued && top > 1.7f && session.hasBall(me)) done++
        }
        println("AMAGO DE TIRO con FINTA: $done/10 con el balón en la frente y los pies clavados")
        verify(done == 10) { "Amagos de tiro con FINTA: $done/10" }
    }

    /** AJUSTE en el aire frente a un taponador ya lanzado, comparado con el mismo tiro sin ajustar. */
    private fun air() {
        var offered = 0
        var fired = 0
        var blockedPlain = 0
        var blockedAdjusted = 0
        var made = 0
        var hang = 0f
        val shown = HashSet<String>()
        for (i in 0 until 20) for (adjust in listOf(false, true)) {
            val session = live(2100 + i)
            val me = session.players[0]
            val foe = session.players[3]
            me.place(0.5f - 0.05f * i, 4.0f)
            foe.place(0.45f - 0.045f * i, 3.24f - 0.004f * i)
            me.yaw = PI.toFloat()
            foe.yaw = 0f
            give(session, me, dribbling = false)
            repeat(70) { step(session) }
            session.pressPrimary(me)
            var pressed = false
            var flight = 0f
            var blocked = false
            val score = session.baskets
            for (n in 0 until 700) {
                if (!me.grounded && me.airTime > 0.06f && foe.grounded && foe.move == Move.NONE) session.pressPrimary(foe)
                step(session)
                if (!me.grounded && flight >= 0f) flight += Court.DT
                if (adjust && !pressed && !foe.grounded && session.finta.canAdjust(me)) {
                    pressed = true
                    offered++
                    session.pressSecondary(me)
                    if (me.move == Move.CLUTCH) fired++
                    shown.add(session.feedback.text)
                }
                if (session.blocker === foe && session.blockAge < 0.05f) blocked = true
                if (me.grounded && flight > 0f) {
                    if (adjust) hang = max(hang, flight)
                    flight = -1f
                }
            }
            if (blocked) if (adjust) blockedAdjusted++ else blockedPlain++
            if (adjust && session.baskets > score) made++
        }
        println("AJUSTE AÉREO: ofrecido $offered/20, disparado $fired/20, tapones $blockedPlain/20 sin ajustar y $blockedAdjusted/20 ajustando, $made canastas, vuelo hasta %.2f s, aviso $shown".format(hang))
        verify(offered == 20 && fired == 20) { "AJUSTE: ofrecido $offered, disparado $fired" }
        verify(blockedPlain >= 8) { "La comparación no vale: solo $blockedPlain tapones sin ajustar" }
        verify(blockedAdjusted <= blockedPlain / 3) { "AJUSTE no esquiva el tapón: $blockedPlain -> $blockedAdjusted" }
        verify("¡FINTA AÉREA!" in shown) { "Sin aviso de finta aérea: $shown" }
    }

    // ---------------------------------------------------------------- 3. cuerpos

    private fun frame(session: GameSession) = repeat(4) { step(session) }

    /** Pecho contra pecho, en el aire y cerrando el rebote: los dos cuerpos reaccionan y nadie sale despedido. */
    fun bodies() {
        val session = live(2500)
        val me = session.players[0]
        val foe = session.players[3]
        me.place(0f, 8.2f)
        me.yaw = PI.toFloat()
        give(session, me, dribbling = true)
        foe.place(0f, 5.6f)
        foe.yaw = 0f
        var both = false
        repeat(80) {
            foe.input.body = true
            me.input.moveZ = -1f
            frame(session)
            both = both || me.bumped > 0f && foe.bumped > 0f
        }
        val bumps = session.contacts.count(Contact.BUMP_DUEL)
        println("BUMP_DUEL: $bumps choques, los dos reaccionan a la vez: ${if (both) "sí" else "no"}")
        verify(bumps >= 1 && both) { "BUMP_DUEL: $bumps choques, juntos $both" }

        var air = 0
        for (i in 0 until 20) {
            val s = live(2700 + i)
            val p = s.players[0]
            val q = s.players[3]
            p.place(-0.3f + 0.03f * i, 5.6f)
            q.place(2.5f, 2.7f)
            p.yaw = PI.toFloat()
            q.yaw = 0f
            give(s, p, dribbling = true)
            var run = 0
            while (p.hoopDistance > 2.5f && run++ < 90) {
                p.input.moveZ = -1f
                frame(s)
            }
            s.pressPrimary(p)
            repeat(90) {
                if (p.move == Move.GATHER && q.move == Move.NONE && q.grounded) {
                    q.place(p.pos.x + 0.45f, p.pos.z - 0.55f)
                    s.pressPrimary(q)
                }
                frame(s)
                verify(q.jostled <= InteractionContactSystem.JOSTLE_TIME) { "Choque en el aire sin fin" }
            }
            if (s.contacts.count(Contact.AIR_BODY_CONTACT) > 0) air++
        }
        println("AIR_BODY_CONTACT: $air/20 saltos pegados chocan")
        verify(air >= 8) { "AIR_BODY_CONTACT: $air choques" }

        val box = live(2900)
        val seal = box.players[3]
        val out = box.players[0]
        seal.place(0f, 3.4f)
        out.place(0f, 4.3f)
        box.world.ball.pos.set(0.4f, 3.4f, 2.4f)
        box.world.ball.vel.set(0f, 6.5f, 0.2f)
        repeat(50) {
            seal.input.body = true
            out.input.moveZ = -1f
            frame(box)
        }
        val clashes = box.contacts.count(Contact.BOX_OUT_CLASH)
        println("BOX_OUT_CLASH: $clashes")
        verify(clashes >= 1) { "BOX_OUT_CLASH: $clashes" }
    }

    companion object {
        fun all(failures: MutableList<String>) {
            val test = ContactTest(failures)
            test.steals()
            test.feints()
            test.bodies()
        }

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            val test = ContactTest(failures)
            when (args.firstOrNull()) {
                "robo" -> test.steals()
                "fintas" -> test.feints()
                "cuerpos" -> test.bodies()
                else -> all(failures)
            }
            failures.forEach { println("FALLO: $it") }
            println("Contacto: ${failures.size} fallos")
        }
    }
}
