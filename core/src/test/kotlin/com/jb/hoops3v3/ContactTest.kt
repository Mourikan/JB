package com.jb.hoops3v3

import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.GdxNativesLoader
import com.jb.hoops3v3.animation.AnimationController
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.Clip
import com.jb.hoops3v3.animation.SecondOrderDynamics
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

/** Robo, fintas de suelo y aire, choques emparejados y cuerpo con inercia: las cuatro pruebas del contacto. */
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

    /** Un cuerpo animado a 60 cuadros sobre la simulación. */
    private inner class Actor(private val session: GameSession, private val p: Player) {
        val body = AnimationController(BodyShape(0.19f, 0.09f))
        private val at = Vector3()
        private val v = Vector3()

        fun update() = body.update(FRAME, session, p, p.pos, session.world.ball.pos)

        /** Altura de la cadera sobre los pies. */
        fun hips() = body.skeleton.joint(Bone.PELVIS, at).y - p.pos.y

        /** Flexión de la rodilla y lo que el muslo se aparta de la vertical, en grados. */
        fun knee(side: Int) = bend(Bone.THIGHS[side], Bone.SHINS[side], Bone.FEET[side])

        private fun bend(a: Bone, b: Bone, c: Bone): Float {
            val hip = Vector3(body.skeleton.joint(a, v))
            val knee = Vector3(body.skeleton.joint(b, v))
            val foot = Vector3(body.skeleton.joint(c, v))
            return knee.cpy().sub(hip).nor().let { up -> Math.toDegrees(kotlin.math.acos(up.dot(foot.sub(knee).nor()).coerceIn(-1f, 1f)).toDouble()).toFloat() }
        }

        /** Inclinación del pecho al frente, en grados. */
        fun chest(): Float {
            val m = body.skeleton[Bone.CHEST].`val`
            return Math.toDegrees(kotlin.math.atan2((m[4] * p.forward.x + m[6] * p.forward.z).toDouble(), m[5].toDouble())).toFloat()
        }

        fun finite() = Bone.entries.all { b -> body.skeleton[b].`val`.all { it.isFinite() } }
    }

    private fun frame(session: GameSession, vararg actors: Actor) {
        repeat(4) { step(session) }
        for (a in actors) a.update()
    }

    fun bodies() {
        GdxNativesLoader.load()
        dynamics()
        val session = live(2500)
        val me = session.players[0]
        val foe = session.players[3]
        val man = Actor(session, me)
        val guard = Actor(session, foe)

        // De pie, sin nadie cerca.
        give(session, session.players[1], dribbling = false)
        repeat(90) { frame(session, guard) }
        session.dropBall(session.players[1])
        val tall = guard.hips()

        // Guardia.
        me.place(0f, 7f)
        me.yaw = PI.toFloat()
        give(session, me, dribbling = true)
        foe.place(0f, 5.6f)
        foe.yaw = 0f
        var low = 0f
        var chest = 0f
        var knee = 0f
        repeat(90) {
            foe.input.body = true
            frame(session, man, guard)
            if (it >= 60) {
                low += (guard.hips() - tall) / 30f
                chest += guard.chest() / 30f
                knee += (guard.knee(0) + guard.knee(1)) / 60f
            }
        }
        println("GUARDIA: cadera %.3f m, rodilla %.0f° entre muslo y tibia (%.0f° cada una con la vertical), pecho %.0f° al frente".format(low, knee, knee / 2f, chest))
        verify(low <= -0.14f) { "La cadera en defensa solo baja $low m" }
        verify(knee / 2f in 33f..50f && chest in 14f..28f) { "Guardia fuera de postura: rodilla $knee, pecho $chest" }

        // Choque de pechos: el atacante coge carrera.
        me.place(0f, 8.2f)
        var deepest = 0f
        var both = false
        repeat(80) {
            foe.input.body = true
            me.input.moveZ = -1f
            frame(session, man, guard)
            deepest = min(deepest, guard.hips() - tall)
            both = both || man.body.upper == Clip.BUMP_ABSORB && guard.body.upper == Clip.BODY_CHECK_WALL
        }
        val bumps = session.contacts.count(Contact.BUMP_DUEL)
        println("BUMP_DUEL: $bumps choques, los dos reaccionan a la vez: ${if (both) "sí" else "no"}, cadera del muro %.3f m".format(deepest))
        verify(bumps >= 1 && both && deepest <= -0.14f) { "BUMP_DUEL: $bumps choques, juntos $both, cadera $deepest" }
        contacts(tall)
        boxOut()
    }

    /** Tapón en sus cuatro fases y cuerpos que se encuentran en el aire. */
    private fun contacts(tall: Float) {
        val session = live(2600)
        val me = session.players[0]
        val foe = session.players[3]
        me.place(0f, 4.2f)
        foe.place(0f, 3.45f)
        me.yaw = PI.toFloat()
        foe.yaw = 0f
        val guard = Actor(session, foe)
        give(session, me, dribbling = false)
        repeat(20) { frame(session, guard) }
        session.pressPrimary(me)
        var load = 0f
        var landing = 0f
        var tallest = -1f
        var jumped = false
        var swat = false
        for (n in 0 until 110) {
            if (me.move == Move.GATHER && me.moveTime > 0.15f && foe.move == Move.NONE && foe.grounded && !jumped) session.pressPrimary(foe)
            frame(session, guard)
            val h = guard.hips() - tall
            if (foe.move == Move.BLOCK && foe.grounded) load = min(load, h)
            if (!foe.grounded) {
                jumped = true
                tallest = max(tallest, h)
            }
            if (jumped && foe.grounded) landing = min(landing, h)
            swat = swat || session.blocker === foe
        }
        println("BLOCK_SWAT: tapón ${if (swat) "conectado" else "fallado"}, carga %.3f m, estirón %.3f m, caída %.3f m, imagen congelada %.0f ms".format(load, tallest, landing, session.impactHold * 1000f))
        verify(swat && load < -0.08f && landing <= -0.14f && tallest > -0.03f) { "BLOCK_SWAT sin fases: tapón $swat, $load $tallest $landing" }
        verify(!swat || abs(session.impactHold - GameSession.BLOCK_HOLD) < 1e-4f) { "El tapón congela ${session.impactHold} s" }

        var air = 0
        var landed = 0f
        var turned = 0f
        for (i in 0 until 20) {
            val s = live(2700 + i)
            val p = s.players[0]
            val q = s.players[3]
            p.place(-0.3f + 0.03f * i, 5.6f)
            q.place(2.5f, 2.7f)
            p.yaw = PI.toFloat()
            q.yaw = 0f
            give(s, p, dribbling = true)
            val a = Actor(s, p)
            val b = Actor(s, q)
            var run = 0
            while (p.hoopDistance > 2.5f && run++ < 90) {
                p.input.moveZ = -1f
                frame(s, a, b)
            }
            s.pressPrimary(p)
            for (n in 0 until 90) {
                if (p.move == Move.GATHER && q.move == Move.NONE && q.grounded) {
                    q.place(p.pos.x + 0.45f, p.pos.z - 0.55f)
                    s.pressPrimary(q)
                }
                val before = b.chest()
                frame(s, a, b)
                if (s.contacts.count(Contact.AIR_BODY_CONTACT) > 0) {
                    if (q.jostled > 0f) turned = max(turned, abs(b.chest() - before))
                    if (q.grounded) landed = min(landed, b.hips() - tall)
                    verify(q.jostled <= InteractionContactSystem.JOSTLE_TIME) { "Choque en el aire sin fin" }
                }
            }
            if (s.contacts.count(Contact.AIR_BODY_CONTACT) > 0) air++
        }
        println("AIR_BODY_CONTACT: $air/20 saltos pegados chocan, caída a %.3f m".format(landed))
        verify(air >= 8 && landed <= -0.14f) { "AIR_BODY_CONTACT: $air choques, caída $landed" }
    }

    /** Rebote con uno sellando y otro que quiere pasar. */
    private fun boxOut() {
        val session = live(2900)
        val seal = session.players[3]
        val out = session.players[0]
        seal.place(0f, 3.4f)
        out.place(0f, 4.3f)
        val a = Actor(session, seal)
        val b = Actor(session, out)
        session.world.ball.pos.set(0.4f, 3.4f, 2.4f)
        session.world.ball.vel.set(0f, 6.5f, 0.2f)
        var seen = false
        repeat(50) {
            seal.input.body = true
            out.input.moveZ = -1f
            frame(session, a, b)
            seen = seen || a.body.upper == Clip.BOX_OUT_SEAL && b.body.upper == Clip.BOX_OUT_SWIM
        }
        val clashes = session.contacts.count(Contact.BOX_OUT_CLASH)
        println("BOX_OUT_CLASH: $clashes, sello y nado a la vez: ${if (seen) "sí" else "no"}")
        verify(clashes >= 1 && seen) { "BOX_OUT_CLASH: $clashes, visto $seen" }
    }

    /** Escalón, ruido y pasos de cuadro absurdos: se pasa un poco, se asienta y nunca revienta. */
    private fun dynamics() {
        val s = SecondOrderDynamics(1, 5.6f, 0.72f, 1f)
        val v = FloatArray(1)
        s.step(FRAME, v, 0, 1f)
        var peak = 0f
        repeat(60) {
            v[0] = 1f
            s.step(FRAME, v, 0, 1f)
            peak = max(peak, v[0])
        }
        val rest = v[0]
        var wild = 0f
        for (i in 0 until 2000) {
            v[0] = if (i % 7 < 3) 90f else -90f
            s.step(if (i % 11 == 0) 0.25f else 0.002f + 0.03f * (i % 5) / 5f, v, 0, 1f)
            verify(v[0].isFinite()) { "Muelle roto en el paso $i" }
            wild = max(wild, abs(v[0]))
        }
        println("SecondOrderDynamics: sobrepaso %.1f %%, reposo %.4f, máximo %.0f con objetivos de ±90".format((peak - 1f) * 100f, rest, wild))
        verify(peak in 1.005f..1.25f && abs(rest - 1f) < 0.002f && wild < 260f) { "Muelle: pico $peak, reposo $rest, máximo $wild" }
    }

    /** Cuarenta segundos de 3v3 con los seis cuerpos. */
    fun match() {
        GdxNativesLoader.load()
        val session = GameSession(MatchConfig(target = 21, userControlled = false, seed = 3131))
        val actors = session.players.map { Actor(session, it) }
        var broken = 0
        var frames = 0
        repeat(2400) {
            repeat(4) { session.step(Court.DT) }
            for (a in actors) {
                a.update()
                if (!a.finite()) broken++
            }
            frames++
        }
        println("3v3: $frames cuadros con 6 cuerpos, $broken matrices con NaN o infinito, contactos ${Contact.entries.joinToString { "$it=${session.contacts.count(it)}" }}")
        verify(broken == 0) { "$broken cuerpos rotos en el 3v3" }
    }

    companion object {
        private const val FRAME = 4f * Court.DT

        fun all(failures: MutableList<String>) {
            val test = ContactTest(failures)
            test.steals()
            test.feints()
            test.bodies()
            test.match()
        }

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            val test = ContactTest(failures)
            when (args.firstOrNull()) {
                "robo" -> test.steals()
                "fintas" -> test.feints()
                "cuerpos" -> { test.bodies(); test.match() }
                else -> all(failures)
            }
            failures.forEach { println("FALLO: $it") }
            println("Contacto: ${failures.size} fallos")
        }
    }
}
