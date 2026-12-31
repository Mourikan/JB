package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.FoulSystem
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchManager
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.OffBall
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.PassSystem
import com.jb.hoops3v3.gameplay.PickAndRollSystem.Stage
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Cerebro de los dos equipos. Lee la ventaja del portador ([AdvantageEvaluator]), mueve a los que no llevan el balón según
 * lo que acaba de pasar ([ReadAndReactOffense]), rota la defensa entera con él ([CollectiveDefense3v3]) y reparte el rebote
 * ([ReboundRoleAllocator]). Solo escribe intenciones sobre [Player.input]: comparte inercia, alcance y motor de tiro con el
 * usuario.
 */
class Real3v3Brain(internal val session: GameSession, rivalSkill: AiSkill, seed: Int) {
    internal enum class Plan { READ, DRIVE, PULL_UP, POST }

    /** Lo que se percibe de un jugador en un instante. */
    internal class Percept {
        var x = 0f
        var z = 0f
        var vx = 0f
        var vz = 0f
        var raising = false
        var airborne = false
        var exposed = false
        var shielding = false
    }

    internal inner class Mind(val me: Player, val skill: AiSkill) {
        // Pulsación de TIRO en curso.
        var pressing = false
        var fake = false
        var fade = false
        /** Desvío normal del pulso en esta pulsación. */
        var touch = 0f

        var plan = Plan.READ
        var planClock = 0f
        var planLimit = 0.6f
        var driveSide = 1f
        var jabPending = false
        var clutchDecided = false
        var lobChecked = false
        var passClock = 0f

        // Sin balón: qué hace, desde cuándo, y adónde va.
        var action = OffAction.SPACE
        var actionClock = 0f
        val spot = Vector3()
        var spotClock = 0f
        var readTime = 0f
        var third: Player? = null
        var plantClock = 0f
        var cutCooldown = 2f
        var guardedClock = 0f
        var wander = 0f

        // En defensa: paso de amago hacia el balón.
        var stunt = 0f
        var stuntCooldown = 0f

        var cueHandled = false
        var jumpDelay = -1f
        var bitten = false
        val type = Archetype.of(me)

        /** Segundos con el balón y cuánto quiere mirar esta vez. */
        var ownClock = 0f

        /** Última lectura de ventaja sobre la que ya decidió, y lo que falta para la próxima iniciativa sin ventaja. */
        var stamp = -1
        var tick = 0f

        /** Se acaba la posesión: entra aunque lo esperen. */
        var forced = false

        /** Segundos con el bote muerto. */
        var deadClock = 0f
        var think = 1f
        var stealCooldown = 1f
        var foulCooldown = 6f
        var foulHold = false

        /** Finta que está leyendo, si la ha mordido y cuánto le queda yéndose al lado falso. */
        var signal = 0
        var lure = 0f

        fun clear() {
            pressing = false
            jumpDelay = -1f
            cueHandled = false
            foulHold = false
            lure = 0f
            stunt = 0f
            offense.release(this)
            settle(this)
            choose(this, Plan.READ)
        }
    }

    private val players = session.players
    private val detour = Vector3()
    private val mateSkill = AiSkill()
    private val human = HumanizedAI(session) { next() }
    private val memory = Array(players.size) { Array(MEMORY) { Percept() } }
    private var head = 0

    /** Pases de la posesión en curso y a quién pertenece. */
    private var swings = 0
    private var swinging = -1
    private var filled = 0

    val advantage = AdvantageEvaluator(session)
    val offense = ReadAndReactOffense(this)
    val defense = CollectiveDefense3v3(this)
    val rebounds = ReboundRoleAllocator(session)

    /** Arrancadas sin ventaja contra un defensor plantado, con reloj de sobra (telemetría: tiene que ser cero). */
    var wallDrives = 0
        private set

    /** Rotaciones de balón y miradas de triple amenaza desde el inicio. */
    var swingPasses = 0
        private set
    var scans = 0
        private set
    var closeouts = 0
        private set
    private var random = if (seed == 0) 1 else seed
    private var clock = 0f
    private var planTick = 0

    /** Costumbre reciente de cada jugador de amagar el tiro. */
    private val fakes = FloatArray(players.size)
    private val wasFaking = BooleanArray(players.size)
    internal val minds = Array(players.size) { Mind(players[it], if (players[it].team == 0) mateSkill else rivalSkill) }

    fun reset() {
        filled = 0
        for (b in minds) b.clear()
        advantage.reset()
        offense.reset()
        defense.reset()
        rebounds.reset()
        assignMarks()
    }

    fun onControlChanged(p: Player) = minds[p.index].clear()

    fun onPossessionChanged() {
        for (b in minds) {
            b.jumpDelay = -1f
            choose(b, Plan.READ)
        }
        offense.onPossessionChanged()
        assignMarks()
    }

    /** Lo que hace ahora [p] sin balón en ataque. */
    fun actionOf(p: Player) = minds[p.index].action

    /** Reloj mental de la posesión: segundos gastados. */
    val possessionTime: Float get() = MatchManager.SHOT_CLOCK - session.match.shotClock

    fun step(dt: Float) {
        clock += dt
        observe(dt)
        val phase = session.match.phase
        for (p in players) {
            p.offBall = OffBall.NONE
            p.face.setZero()
        }
        advantage.step(dt)
        rebounds.step(dt)
        offense.step(dt)
        if (phase != Phase.LIVE_PLAY) {
            defense.step(dt)
            for (b in minds) b.pressing = false
            if (phase == Phase.INBOUND_CHECK) checkStance()
            return
        }
        if (planTick++ % PLAN_STEPS == 0) assignMarks()
        defense.step(dt)
        for (b in minds) {
            val p = b.me
            if (p.active && p === session.controlled) userStance(p)
            if (!p.active || p === session.controlled) continue
            p.input.body = false
            p.input.lock = false
            b.stealCooldown -= dt
            b.foulCooldown -= dt
            b.cutCooldown -= dt
            stepPress(b)
            think(b, dt)
        }
    }

    /** Saque: los abiertos lo piden y sus defensores tapan la línea. */
    private fun checkStance() {
        val owner = session.handler.owner ?: return
        for (p in players) if (p.active && p !== owner) {
            if (p.team == owner.team) call(p, owner) else p.mark?.let { if (it !== owner) deny(p, it, owner) }
        }
    }

    /** El usuario marca a otro que no lleva el balón: su cuerpo lo cuenta igual que el de la IA. */
    private fun userStance(p: Player) {
        val owner = session.handler.owner ?: return
        if (owner.team == p.team || p.input.moveX * p.input.moveX + p.input.moveZ * p.input.moveZ > 0.01f) return
        val mark = p.mark ?: return
        if (mark !== owner && p.distanceTo(owner) > 3f && !p.input.lock) deny(p, mark, owner)
    }

    internal fun call(p: Player, owner: Player) {
        p.offBall = OffBall.CALL
        look(p, owner.pos.x, owner.pos.z)
    }

    /** Balón, tú y hombre: el cuerpo se abre para ver a los dos a la vez. */
    internal fun deny(p: Player, mark: Player, owner: Player) {
        p.offBall = OffBall.DENY
        val mx = mark.pos.x - p.pos.x
        val mz = mark.pos.z - p.pos.z
        val bx = owner.pos.x - p.pos.x
        val bz = owner.pos.z - p.pos.z
        val m = max(sqrt(mx * mx + mz * mz), 0.1f)
        val b = max(sqrt(bx * bx + bz * bz), 0.1f)
        p.face.set(mx / m + bx / b * 1.15f, 0f, mz / m + bz / b * 1.15f)
        if (p.face.len2() < 0.05f) p.face.set(bx, 0f, bz)
    }

    internal fun look(p: Player, x: Float, z: Float) {
        p.face.set(x - p.pos.x, 0f, z - p.pos.z)
    }

    private fun think(b: Mind, dt: Float) {
        val owner = session.handler.owner
        if (owner != null && owner.team != swinging) {
            swinging = owner.team
            swings = 0
        }
        if (owner !== b.me && b.ownClock > 0f) settle(b)
        when {
            owner === b.me -> attack(b, dt)
            owner == null -> loose(b, dt)
            owner.team == b.me.team -> {
                choose(b, Plan.READ)
                offense.play(b, owner, dt)
            }
            else -> {
                choose(b, Plan.READ)
                defense.play(b, owner, dt)
            }
        }
    }

    // ---------------------------------------------------------------- percepción

    private fun observe(dt: Float) {
        for (p in players) {
            val now = memory[p.index][head]
            now.x = p.pos.x
            now.z = p.pos.z
            now.vx = p.vel.x
            now.vz = p.vel.z
            if (p.move == Move.JAB) {
                // El jab vende un arranque que no existe.
                now.vx += p.right.x * p.jabSide * JAB_ILLUSION
                now.vz += p.right.z * p.jabSide * JAB_ILLUSION
            }
            now.raising = p.shooting || p.move == Move.GATHER || p.move == Move.PUMP_FAKE
            now.airborne = !p.grounded
            now.exposed = session.steals.careless(p)
            now.shielding = p.input.body || p.shield
            val faking = p.move == Move.PUMP_FAKE
            fakes[p.index] = max(0f, fakes[p.index] - 0.05f * dt)
            if (faking && !wasFaking[p.index]) fakes[p.index] = min(fakes[p.index] + 1f, 3f)
            wasFaking[p.index] = faking
        }
        if (filled < MEMORY) filled++
        head = (head + 1) % MEMORY
    }

    internal fun seen(b: Mind, p: Player): Percept {
        val steps = min((b.skill.latency / Court.DT).toInt(), MEMORY - 1)
        return memory[p.index][(head - 1 - min(filled - 1, steps) + 2 * MEMORY) % MEMORY]
    }

    // ---------------------------------------------------------------- reparto de marcas

    /** Defensor que marca ahora a [p]. */
    internal fun guardOf(p: Player): Player? {
        for (q in players) if (q.team != p.team && q.active && q.mark === p) return q
        return null
    }

    /** Defensa descolocada con el balón volando hacia [target]: se reparte de cero, sin respetar lo de antes. */
    internal fun scramble(target: Player) {
        fresh = true
        ballAt = target
        assignMarks()
        fresh = false
        ballAt = null
    }

    private var fresh = false
    private var ballAt: Player? = null

    /** Marca al hombre con coste mínimo; en inferioridad, el portador nunca queda libre. */
    private fun assignMarks() {
        val attackTeam = session.handler.owner?.team ?: session.match.possession
        defenderCount = 0
        attackerCount = 0
        for (p in players) {
            if (!p.active) continue
            if (p.team == attackTeam) attackers[attackerCount++] = p else defenders[defenderCount++] = p
        }
        if (defenderCount == 0 || attackerCount == 0) return
        bestCost = Float.MAX_VALUE
        pairUp(0, 0, 0f)
        for (i in 0 until defenderCount) defenders[i].mark = attackers[bestPick[i]]
        for (k in 0 until attackerCount) attackers[k].mark = null
    }

    // Mesa de trabajo del reparto de marcas: se usa varias veces por segundo y no debe dejar basura.
    private val defenders = Array(GameSession.TEAM) { players[it] }
    private val attackers = Array(GameSession.TEAM) { players[it] }
    private var defenderCount = 0
    private var attackerCount = 0
    private val pick = IntArray(GameSession.TEAM)
    private val bestPick = IntArray(GameSession.TEAM)
    private var bestCost = 0f

    /** Prueba todas las parejas desde el defensor [i] y guarda la más barata. */
    private fun pairUp(i: Int, used: Int, cost: Float) {
        if (cost >= bestCost) return
        if (i == defenderCount) {
            var total = cost
            for (k in 0 until attackerCount) if (used and (1 shl k) == 0) {
                total += if (attackers[k] === (ballAt ?: session.handler.owner)) 50f else 6f - 0.3f * attackers[k].hoopDistance
            }
            if (total < bestCost) {
                bestCost = total
                pick.copyInto(bestPick)
            }
            return
        }
        val d = defenders[i]
        for (k in 0 until attackerCount) {
            if (used and (1 shl k) != 0 && attackerCount >= defenderCount) continue
            val a = attackers[k]
            // Se compara la posición defensiva ideal, un paso hacia el aro desde el atacante.
            val hd = max(a.hoopDistance, 0.1f)
            val gx = a.pos.x - a.pos.x / hd
            val gz = a.pos.z + (Court.HOOP_Z - a.pos.z) / hd
            val dx = gx - d.pos.x
            val dz = gz - d.pos.z
            var c = sqrt(dx * dx + dz * dz)
            // Un cambio de marca en un bloqueo se respeta hasta que se ordenan.
            if (d.mark === a && !fresh) c -= if (session.picks.switched > 0f) 5f else 1.1f
            // A quien va a recibir se llega antes que a nadie.
            if (a === ballAt) c *= 1.6f
            pick[i] = k
            pairUp(i + 1, used or (1 shl k), cost + c)
        }
    }

    // ---------------------------------------------------------------- ataque con balón

    private fun attack(b: Mind, dt: Float) {
        val me = b.me
        b.planClock += dt
        b.ownClock += dt
        b.passClock -= dt
        b.tick -= dt
        if (!me.grounded) {
            airborne(b)
            return
        }
        b.clutchDecided = false
        if (me.move == Move.GATHER || me.move == Move.PUMP_FAKE || me.move == Move.LOB || me.move == Move.PASS) return
        if (me.move == Move.HANDOFF) {
            stop(me)
            return
        }
        val foe = session.foeOf(me)
        val seen = seen(b, foe)
        val d = me.hoopDistance
        val hoopX = (Court.HOOP_X - me.pos.x) / max(d, 0.01f)
        val hoopZ = (Court.HOOP_Z - me.pos.z) / max(d, 0.01f)
        val fx = seen.x - me.pos.x
        val fz = seen.z - me.pos.z
        val gap = sqrt(fx * fx + fz * fz)
        val inFront = (fx * hoopX + fz * hoopZ) / max(gap, 0.01f)
        val guarded = gap < 1.5f && inFront > 0.45f

        if (session.handler.pivoting) {
            pivot(b, dt, d, gap, fx, fz, seen.airborne)
            return
        }
        b.deadClock = 0f
        if (session.match.mustClear) {
            if (b.passClock <= 0f && outlet(b, gap)) return
            clearBall(b, gap, seen)
            return
        }
        if (me.move != Move.NONE) return
        val late = session.match.shotClock
        if (late < 2.6f) {
            if (d > 7.6f && late > 0.9f) {
                go(me, hoopX, hoopZ)
                return
            }
            stop(me)
            if (me.speed < 0.9f || late < 1.1f || me.attackingRim()) shoot(b)
            return
        }
        val fresh = b.stamp != advantage.stamp
        b.stamp = advantage.stamp
        val urgent = advantage.state == Advantage.ANGLE_ADVANTAGE && d > 2.2f && b.plan != Plan.POST
        if (urgent && b.plan != Plan.DRIVE && fresh) {
            // Ventaja ganada: adentro sin pensarlo.
            b.driveSide = advantage.side
            choose(b, Plan.DRIVE)
        }
        if (session.picks.carrier === me && !urgent && useScreen(b, d, gap)) return
        if (offerHandOff(b)) return
        if (b.passClock <= 0f && !urgent && (b.ownClock > SCAN_MIN || cutterOpen(me))) {
            b.passClock = PASS_PERIOD
            if (considerPass(b, gap, guarded, d)) return
        }
        // Rival en el aire: es el momento de tirar o entrar.
        if (seen.airborne && gap < 2.6f && d < 7.6f) {
            if ((d >= 5f || d <= 1.2f || b.plan == Plan.PULL_UP) && me.speed < 0.9f) {
                shoot(b)
                return
            }
        }
        when (b.plan) {
            Plan.READ -> read(b, d, gap, fresh)
            Plan.DRIVE -> drive(b, d, gap, guarded, fresh, hoopX, hoopZ, fx, fz)
            Plan.PULL_UP -> pullUp(b, d, gap)
            Plan.POST -> post(b, d, hoopX, hoopZ)
        }
    }

    /** Bote muerto: da la espalda al defensor, busca a quién dársela y, si no hay nadie, se la juega. */
    private fun pivot(b: Mind, dt: Float, d: Float, gap: Float, fx: Float, fz: Float, airborne: Boolean) {
        val me = b.me
        b.deadClock += dt
        val range = d < shotRange(me) + 0.4f && !session.match.mustClear
        // El amago ha colado: arriba antes de que caiga.
        if (range && (airborne && gap < 2.2f || gap > 1.7f && b.deadClock > 0.25f || b.deadClock > 1.0f && chance(0.05f))) {
            stop(me)
            shoot(b)
            return
        }
        go(me, -fx, -fz)
        if (b.deadClock < 0.35f) return
        if (b.passClock <= 0f) {
            b.passClock = PASS_PERIOD
            val patience = MathUtils.clamp(b.deadClock / DEAD_LIMIT, 0f, 1f)
            var best: Player? = null
            var bestValue = 0f
            for (m in players) {
                if (m === me || m.team != me.team || !m.active) continue
                val lane = session.passes.laneClearance(me, m)
                val open = min(session.openness(m), 3f)
                if (lane < 0.75f - 0.6f * patience || open < 1.2f - patience) continue
                val value = lane + open
                if (value > bestValue) {
                    bestValue = value
                    best = m
                }
            }
            val target = best
            if (target != null && session.passTo(me, target)) return
        }
        if (b.deadClock > DEAD_LIMIT || session.match.shotClock < 1.2f) {
            if (!session.match.mustClear && d < 9f) {
                stop(me)
                shoot(b)
            } else session.passes.targetFor(me)?.let { session.passTo(me, it) }
        }
    }

    /** Con la pantalla en camino espera botando; plantada, sale rozando el hombro del bloqueador. */
    private fun useScreen(b: Mind, d: Float, gap: Float): Boolean {
        val me = b.me
        val picks = session.picks
        val s = picks.screener ?: return false
        when (picks.stage) {
            Stage.COMING -> {
                stop(me)
                me.input.body = gap < 0.9f && me.hasDribbled
                choose(b, Plan.READ)
                return true
            }
            Stage.SET -> {
                // El defensor se fue por detrás: tiro abierto.
                if (gap > 1.9f && d < shotRange(me) && chance(0.03f)) {
                    stop(me)
                    shoot(b)
                    return true
                }
                val away = me.distanceTo(s)
                val x = s.pos.x + picks.lane.x * SCREEN_EXIT - me.pos.x
                val z = s.pos.z + picks.lane.z * SCREEN_EXIT - me.pos.z
                // Por delante del bloqueador, nunca a través de él.
                val out = if (away < 1.1f) 0.55f else 0f
                go(me, x + (me.pos.x - s.pos.x) / max(away, 0.1f) * out, z + (me.pos.z - s.pos.z) / max(away, 0.1f) * out)
                choose(b, Plan.READ)
                return true
            }
            Stage.ROLL, Stage.POP, Stage.SLIP -> if (picks.clock < Court.DT * 1.5f) {
                // Ya ha salvado a su par: ataca por el lado de la pantalla.
                val hx = Court.HOOP_X - me.pos.x
                val hz = Court.HOOP_Z - me.pos.z
                advantage.refresh()
                // Lo esperaban al otro lado: ahí no se entra, se lee al que continúa.
                choose(b, if (advantage.state == Advantage.NO_ADVANTAGE) Plan.READ else Plan.DRIVE)
                b.driveSide = if (picks.lane.x * -hz + picks.lane.z * hx >= 0f) 1f else -1f
                b.ownClock = max(b.ownClock, 0.6f)
            }
            Stage.IDLE -> Unit
        }
        return false
    }

    /** Un compañero viene a recoger en mano: se la ofrece en cuanto entra en distancia. */
    private fun offerHandOff(b: Mind): Boolean {
        val me = b.me
        for (m in players) {
            if (m === me || m.team != me.team || minds[m.index].action != OffAction.HANDOFF) continue
            stop(me)
            if (m.distanceTo(me) < PassSystem.HAND_OFF_RANGE - 0.15f) return session.passTo(me, m)
            return true
        }
        return false
    }

    /** Salida del arco con pase: primero al de seguridad, que para eso se quedó fuera. */
    private fun outlet(b: Mind, gap: Float): Boolean {
        b.passClock = PASS_PERIOD
        val me = b.me
        val safety = rebounds.outletOf(me.team)
        for (pass in 0..1) for (m in players) {
            if (m === me || m.team != me.team || !m.active || m.hoopDistance < Court.THREE_POINT_RADIUS || (m === safety) != (pass == 0)) continue
            if (m !== safety && gap > 2f) continue
            if (session.openness(m) > 1.5f && session.passes.laneClearance(me, m) > 0.8f && m.distanceTo(me) > 2f && chance(if (m === safety) 0.6f else 0.4f)) {
                return session.passTo(me, m)
            }
        }
        return false
    }

    /** Un compañero corta con línea limpia: ese pase no espera a que termine de mirar. */
    private fun cutterOpen(me: Player): Boolean {
        for (m in players) if (m !== me && m.team == me.team && m.active && minds[m.index].action == OffAction.CUT &&
            m.hoopDistance < 3.4f && session.passes.laneClearance(me, m) > 0.7f) return true
        return false
    }

    private fun considerPass(b: Mind, gap: Float, guarded: Boolean, d: Float): Boolean {
        val me = b.me
        var best: Player? = null
        var bestValue = 0f
        for (m in players) {
            if (m === me || m.team != me.team || !m.active) continue
            val distance = m.distanceTo(me)
            val open = min(session.openness(m), 3.2f)
            val lane = session.passes.laneClearance(me, m)
            // Agobiado, a veces arriesga un pase que un defensor atento puede cortar.
            val safe = if (gap < 1.2f && chance(0.15f)) 0.32f else 0.7f
            val rolling = m === session.picks.screener && (session.picks.stage == Stage.ROLL || session.picks.stage == Stage.SLIP)
            if (distance < PassSystem.HAND_OFF_RANGE || lane < (if (rolling) 0.45f else safe) || open < 1f) continue
            var value = open * 0.55f + min(lane, 1.4f) * 0.35f - max(0f, distance - 8f) * 0.2f
            if (m === session.picks.screener && session.picks.stage >= Stage.ROLL) value += if (rolling && m.hoopDistance < 4.5f) 1.7f else 0.9f
            when (minds[m.index].action) {
                OffAction.CUT -> value += if (m.hoopDistance < 4f) 1.5f else 0.4f
                OffAction.DUNKER -> value += if (m.hoopDistance < 3f) 1.3f else 0f
                OffAction.DRIFT -> value += 0.5f
                else -> Unit
            }
            if (value > bestValue) {
                bestValue = value
                best = m
            }
        }
        val target = best ?: return false
        // Lo que vale quedársela: hueco propio y cercanía al aro.
        val ahead = when (advantage.state) {
            Advantage.NO_ADVANTAGE -> 0f
            Advantage.SPACE_ADVANTAGE -> if (d < shotRange(me)) 0.9f else 0.3f
            Advantage.ANGLE_ADVANTAGE -> 1f
        }
        val own = min(gap, 3f) * 0.4f + ahead + (if (guarded) 0f else 0.3f) + (if (d < 3f && !guarded) 1.2f else 0f) +
            // Lanzado y sin nadie delante, el pase sería regalar la ventaja.
            (if (b.plan == Plan.DRIVE && !advantage.helped && !guarded) 1.1f else 0f)
        val margin = bestValue - own
        // Tras mover el balón un par de veces, alguien tiene que jugársela.
        val eager = MathUtils.clamp(0.03f + margin * 0.30f, 0f, 0.6f) / (1f + 0.8f * swings)
        if (margin < 0.2f || !chance(eager) || !session.passTo(me, target)) return false
        swings++
        if (target.hoopDistance > 5.5f) swingPasses++
        return true
    }

    /** Rotación de balón sin que nadie esté regalado: la defensa tiene que moverse. */
    private fun swingPass(b: Mind): Boolean {
        val me = b.me
        var best: Player? = null
        var bestValue = 0.9f
        for (m in players) {
            if (m === me || m.team != me.team || !m.active || m.distanceTo(me) < PassSystem.HAND_OFF_RANGE + 0.6f) continue
            val lane = session.passes.laneClearance(me, m)
            if (lane < 0.75f || session.openness(m) < 1.15f) continue
            val value = min(lane, 1.5f) + 0.4f * min(session.openness(m), 3f)
            if (value > bestValue) {
                bestValue = value
                best = m
            }
        }
        val target = best ?: return false
        if (!session.passTo(me, target)) return false
        swings++
        swingPasses++
        return true
    }

    /** Llegó la ayuda: alguien se ha quedado solo. Al tirador abierto, al del poste corto o al que cae al ala. */
    private fun kickOut(b: Mind, gap: Float): Boolean {
        val me = b.me
        var best: Player? = null
        var bestValue = 0f
        for (m in players) {
            if (m === me || m.team != me.team || !m.active || m.distanceTo(me) < PassSystem.HAND_OFF_RANGE + 0.2f) continue
            val lane = session.passes.laneClearance(me, m)
            val open = session.openness(m)
            if (lane < 0.7f || open < 1.4f) continue
            val a = minds[m.index].action
            val value = min(lane, 1.5f) + min(open, 3.5f) * 0.6f + (if (Archetype.of(m) == Archetype.SHOOTER) 0.4f else 0f) +
                (if (a == OffAction.DUNKER) 0.8f else if (a == OffAction.DRIFT) 0.4f else 0f)
            if (value > bestValue) {
                bestValue = value
                best = m
            }
        }
        val target = best ?: return false
        val willing = when (b.type) {
            Archetype.SLASHER -> 0.60f
            Archetype.SHOOTER -> 0.55f
            Archetype.BIG_SCREEN -> 0.45f
        }
        if (!chance(if (gap < 1f) willing else willing * 0.6f) || !session.passTo(me, target)) return false
        return true
    }

    /** Taponador encima en pleno salto: a veces rectifica y replanea la suelta. */
    private fun airborne(b: Mind) {
        val me = b.me
        if (b.clutchDecided || !b.pressing || me.airTime < 0.10f || me.move == Move.CLUTCH) return
        val foe = session.foeOf(me)
        val seen = seen(b, foe)
        if (!seen.airborne) return
        val dx = seen.x - me.pos.x
        val dz = seen.z - me.pos.z
        if (dx * dx + dz * dz > 1.4f * 1.4f) return
        b.clutchDecided = true
        if (chance(if (me.move == Move.LAYUP) 0.80f else 0.15f) && session.pressClutch(me)) b.touch = human.gauss()
    }

    /** Salida del arco: hacia fuera, esquivando al defensor y protegiendo si aprieta. */
    private fun clearBall(b: Mind, gap: Float, seen: Percept) {
        val me = b.me
        val ox = me.pos.x - Court.HOOP_X
        val oz = max(me.pos.z - Court.HOOP_Z, 1.2f) + 0.5f
        val length = sqrt(ox * ox + oz * oz)
        val fx = seen.x - me.pos.x
        val fz = seen.z - me.pos.z
        val blocked = gap < 1.3f && (fx * ox + fz * oz) > 0.5f * gap * length
        var x = ox / length
        var z = oz / length
        // Cerca de la banda ya no se sale por el lado: se busca la frontal.
        if (abs(me.pos.x) > 5.6f) {
            x = -0.15f * MathUtils.clamp(me.pos.x, -1f, 1f)
            z = 1f
        }
        if (blocked) {
            val side = if (fx * -z + fz * x > 0f) -1f else 1f
            val px = -z * side * 1.3f
            val pz = x * side * 1.3f
            x += px
            z += pz
        }
        me.input.body = blocked && gap < 0.85f && me.hasDribbled && clock % 1.6f < 0.7f
        go(me, x, z)
        choose(b, Plan.READ)
    }

    /**
     * Triple amenaza. Con ventaja decide en el acto; sin ella mira, y cuando ha mirado bastante mueve el balón, pide pantalla
     * o prepara la suya. Nunca arranca contra un defensor plantado mientras quede reloj.
     */
    private fun read(b: Mind, d: Float, gap: Float, fresh: Boolean) {
        val me = b.me
        stop(me)
        val range = d < shotRange(me)
        // Debajo del aro y solo no hay nada que pensar.
        if (d < HumanizedAI.INSIDE && gap > 1.5f && b.ownClock > REACTION) {
            shoot(b)
            return
        }
        if (d < PAINT && b.ownClock > REACTION) {
            // Con un pie en la zona ya no se vuelve a leer: a hombros o arriba.
            choose(b, if (gap < 1.4f && chance(0.25f + b.type.post)) Plan.POST else Plan.DRIVE)
            b.driveSide = advantage.side
            b.forced = true
            return
        }
        val spent = possessionTime
        val pressure = MathUtils.clamp((spent - CALM_UNTIL) / (URGENT_FROM - CALM_UNTIL), 0f, 1f)
        when (advantage.state) {
            Advantage.ANGLE_ADVANTAGE -> if (fresh) {
                b.driveSide = advantage.side
                choose(b, Plan.DRIVE)
                return
            }
            Advantage.SPACE_ADVANTAGE -> if (fresh) {
                if (advantage.closeout && d > 2.7f && !chance(if (range) b.type.trigger else 0.15f)) {
                    // Viene lanzado: por el lado contrario al que trae, a veces con el amago por delante.
                    closeouts++
                    b.driveSide = advantage.side
                    if (range && gap in 1.2f..2.2f && chance(0.30f)) pumpFake(b) else choose(b, Plan.DRIVE)
                    return
                }
                if (range && me.speed < 0.9f && chance(b.type.trigger + 0.3f * pressure)) {
                    shoot(b)
                    return
                }
                if (!range && chance(b.type.drive * 0.6f)) {
                    b.driveSide = advantage.side
                    choose(b, Plan.DRIVE)
                    return
                }
            }
            Advantage.NO_ADVANTAGE -> Unit
        }
        if (b.ownClock < b.think) {
            if (!me.hasDribbled && b.jabPending && b.ownClock > b.think * 0.45f) {
                b.jabPending = false
                jab(b)
            }
            return
        }
        if (b.tick > 0f) return
        b.tick = INITIATIVE * (0.75f + 0.5f * next())
        scans++
        val roll = next()
        // El que sabe irse prefiere el duelo; los demás, mover el balón.
        val swing = 0.50f - 0.35f * b.type.drive
        when {
            spent > URGENT_FROM -> lastResort(b, d, gap, range)
            // Desajuste o pantalla: hay que crear algo.
            spent > CALM_UNTIL -> when {
                roll < 0.55f && session.picks.request(me) -> Unit
                d < 5.5f && roll < 0.55f + b.type.post -> choose(b, Plan.POST)
                else -> sizeUp(b, gap)
            }
            roll < swing && swingPass(b) -> Unit
            roll < swing + b.type.screen && session.picks.request(me) -> Unit
            d < 4.6f && roll > 1f - b.type.post -> choose(b, Plan.POST)
            range && gap < 1.4f && roll > 0.94f -> pumpFake(b)
            else -> sizeUp(b, gap)
        }
    }

    /** Amago de arranque sin gastar el bote. */
    private fun jab(b: Mind) {
        val me = b.me
        // Con el stick quieto sería un amago de tiro.
        val side = if (chance(0.5f)) 0.5f else -0.5f
        me.input.moveX = me.right.x * side
        me.input.moveZ = me.right.z * side
        session.pressSecondary(me)
        stop(me)
    }

    /** Duelo parado: una finta de verdad. Si el defensor pica, la próxima lectura ya es ventaja. */
    private fun sizeUp(b: Mind, gap: Float) {
        val me = b.me
        if (gap > 2.1f || me.feintCooldown > 0f || session.balance.fatigued(me)) return
        if (b.type == Archetype.SHOOTER && me.hasDribbled && me.hoopDistance < b.type.range && chance(b.type.stepBack * 0.6f)) {
            stepBack(b)
            return
        }
        val side = if (chance(0.5f)) 0.7f else -0.7f
        val d = max(me.hoopDistance, 0.1f)
        me.input.moveX = me.right.x * side + (Court.HOOP_X - me.pos.x) / d * 0.4f
        me.input.moveZ = me.right.z * side + (Court.HOOP_Z - me.pos.z) / d * 0.4f
        session.pressSecondary(me)
        stop(me)
    }

    /** Diez segundos gastados: el mejor tiro que haya. */
    private fun lastResort(b: Mind, d: Float, gap: Float, range: Boolean) {
        when {
            range && gap > 1.15f -> shoot(b)
            range && b.me.hasDribbled && d > 3f && chance(0.4f) -> stepBack(b)
            d < 4.2f && chance(0.4f) -> choose(b, Plan.POST)
            else -> {
                b.driveSide = advantage.side
                choose(b, Plan.DRIVE)
                b.forced = true
            }
        }
    }

    /** Salto atrás para abrir el tiro. */
    private fun stepBack(b: Mind) {
        val me = b.me
        me.input.moveX = me.pos.x / max(me.hoopDistance, 0.1f)
        me.input.moveZ = (me.pos.z - Court.HOOP_Z) / max(me.hoopDistance, 0.1f)
        session.pressSecondary(me)
        choose(b, Plan.PULL_UP)
    }

    private fun drive(b: Mind, d: Float, gap: Float, guarded: Boolean, fresh: Boolean, hoopX: Float, hoopZ: Float, fx: Float, fz: Float) {
        val me = b.me
        if (fresh) {
            if (advantage.state == Advantage.NO_ADVANTAGE && !b.forced && d > 2.7f) {
                // El carril se ha cerrado: se para, la suelta o vuelve a leer. Contra la pared no se corre.
                if (d < 5f && kickOut(b, gap)) return
                if (d > COMMIT && (guarded && b.planClock > 0.9f && me.feintCooldown > 0f || advantage.helped && b.planClock > 0.5f)) {
                    choose(b, Plan.READ)
                    b.tick = 0.25f
                    stop(me)
                    return
                }
            }
            // Dos defensores encima: alguien está solo.
            if (advantage.helped && d < 4.8f && d > 2.4f && kickOut(b, gap)) return
        }
        if (!b.lobChecked && session.aerial.canLob(me) && (session.aerial.laneOpen(me) || session.aerial.cutterFor(me) != null)) {
            b.lobChecked = true
            if (chance(if (session.aerial.cutterFor(me) != null) 0.35f else 0.10f)) {
                session.pressLob(me)
                return
            }
        }
        // Con carrera y el carril limpio, un paso más: desde ahí ya la clava.
        val step = if (me.speed > 2.1f && !guarded) DUNK_STEP else 2.7f
        if (d < step && me.attackingRim() && (d < 2.1f || !guarded)) {
            if (guarded && gap < 1.1f && me.speed < 1.15f && chance(b.type.pumpFake)) pumpFake(b) else shoot(b)
            return
        }
        if (d < 3.3f && me.balanced && me.grounded && session.post.euroSide(me) != 0f && chance(EURO_CHANCE)) {
            // Ayuda plantada delante: se la salta en dos pasos.
            shoot(b)
            return
        }
        if (d < 3.5f && d > 1.3f && guarded && gap < 1.2f && me.speed < 2.1f && chance(b.type.post * POST_CHANCE)) {
            // Frenado contra el cuerpo cerca del aro: se gira y lo mete para dentro.
            choose(b, Plan.POST)
            return
        }
        if (d < 1.7f) {
            if (gap < 1.2f && chance(0.3f)) pumpFake(b) else choose(b, Plan.PULL_UP)
            return
        }
        if (guarded && gap < 1.25f && me.feintCooldown <= 0f && b.planClock > 0.35f) {
            val roll = next()
            when {
                roll < CROSS + 0.25f * b.type.drive -> {
                    // Crossover hacia la mano contraria: ataca el lado al que cambia.
                    session.pressSecondary(me)
                    b.driveSide = if (me.burst.x * -hoopZ + me.burst.z * hoopX >= 0f) 1f else -1f
                    b.planClock = 0f
                }
                roll < CROSS + 0.25f * b.type.drive + b.type.stepBack && d > 3f && me.hasDribbled -> {
                    stepBack(b)
                    return
                }
                roll < 0.70f + b.type.post && d < 4.6f -> {
                    choose(b, Plan.POST)
                    return
                }
                else -> {
                    b.driveSide = -b.driveSide
                    b.planClock = 0f
                }
            }
        }
        if (b.planClock > 3.1f) {
            choose(b, Plan.PULL_UP)
            return
        }
        var x = hoopX
        var z = hoopZ
        if (gap < 2.2f && fx * hoopX + fz * hoopZ > 0f) {
            // Rodea al defensor por el lado elegido.
            // Ya vencido, en línea recta: rodearlo es esperarlo.
            val bend = MathUtils.clamp(2.4f - gap, 0f, 1.3f) * if (advantage.state == Advantage.ANGLE_ADVANTAGE) 0.35f else 1f
            x += -hoopZ * b.driveSide * bend
            z += hoopX * b.driveSide * bend
        }
        // Nunca por detrás del tablero.
        if (me.pos.z < Court.HOOP_Z + 0.6f && d > 1f) z += 0.9f
        go(me, x, z)
    }

    /** Con 20 puntos en un partido a 21 nadie tira de dos: volvería a 15. */
    private fun shotRange(me: Player): Float {
        val range = Archetype.of(me).range
        return if (session.match.onEdge(me.team)) min(range, Court.THREE_POINT_RADIUS - 0.35f) else range
    }

    private fun pullUp(b: Mind, d: Float, gap: Float) {
        val me = b.me
        stop(me)
        if (me.speed > 0.7f && b.planClock < 0.7f) return
        when {
            d > shotRange(me) + 0.1f -> choose(b, Plan.READ)
            gap > 1.45f || d < 1.8f || chance(0.2f) -> shoot(b)
            chance(0.35f) -> pumpFake(b)
            else -> choose(b, if (d < 4.2f) Plan.POST else Plan.READ)
        }
    }

    private fun post(b: Mind, d: Float, hoopX: Float, hoopZ: Float) {
        val me = b.me
        me.input.body = true
        go(me, hoopX, hoopZ)
        if (b.planClock <= b.planLimit + 0.9f && d >= 1.6f) return
        if (!me.posting) {
            me.input.body = false
            if (chance(0.25f)) pumpFake(b) else choose(b, Plan.PULL_UP)
            return
        }
        // Las cuatro salidas del poste: gancho, fadeaway, drop step o amago.
        val roll = next()
        when {
            roll < 0.30f && me.feintCooldown <= 0f -> session.pressSecondary(me)
            roll < 0.42f -> pumpFake(b)
            else -> {
                shoot(b)
                b.fade = b.pressing && roll > 0.72f
            }
        }
    }

    private fun shoot(b: Mind) = press(b, fakeShot = false)

    private fun pumpFake(b: Mind) {
        press(b, fakeShot = true)
        choose(b, Plan.READ)
        b.planLimit = 0.30f + b.skill.latency
        b.jabPending = false
    }

    private fun press(b: Mind, fakeShot: Boolean) {
        if (b.pressing || b.me.shotCooldown > 0f) return
        session.pressPrimary(b.me)
        if (b.me.move != Move.GATHER) return
        b.pressing = true
        b.fake = fakeShot
        val foe = session.foeOf(b.me)
        // Con el defensor encima, el especialista se deja caer hacia atrás.
        b.fade = !fakeShot && b.me.hoopDistance > 2.4f && foe.distanceTo(b.me) < 1.7f && chance(0.15f + b.type.stepBack)
        b.touch = human.gauss()
    }

    /** Orden directa de tirar ya; el pulso sigue siendo el suyo. */
    internal fun shootNow(p: Player) = shoot(minds[p.index])

    /** Suelta el botón como un dedo: la finta enseguida, el tiro cerca del ápice real del gesto. */
    private fun stepPress(b: Mind) {
        if (!b.pressing) return
        val me = b.me
        if (!session.hasBall(me) || (me.move != Move.GATHER && !me.shooting)) {
            b.pressing = false
            return
        }
        if (b.fade && me.move == Move.GATHER) go(me, me.pos.x * 2f - Court.HOOP_X, me.pos.z * 2f - Court.HOOP_Z)
        // La finta llegó tarde y ya despegó: la termina como tiro.
        if (me.shooting) b.fake = false
        if (!b.fake && me.move == Move.GATHER) return
        val hold = if (b.fake) FAKE_HOLD else me.clockAt(human.fill(me, b.skill, b.touch))
        if (me.pressClock >= hold) {
            session.releasePrimary(me, hold)
            b.pressing = false
        }
    }

    /** Balón nuevo: otra vez a mirar la cancha. */
    private fun settle(b: Mind) {
        b.ownClock = 0f
        b.tick = 0f
        b.forced = false
        b.think = human.thinkTime(b.me)
    }

    private fun choose(b: Mind, next: Plan) {
        b.plan = next
        b.planClock = 0f
        b.lobChecked = false
        b.planLimit = 0.30f + 0.55f * next()
        b.forced = false
        if (next == Plan.DRIVE && session.hasBall(b.me) && advantage.state == Advantage.NO_ADVANTAGE && possessionTime < CALM_UNTIL &&
            session.openness(b.me) < AdvantageEvaluator.MID_SPACE && b.me.hoopDistance > PAINT) wallDrives++
        b.jabPending = next == Plan.READ && chance(0.4f)
    }

    // ---------------------------------------------------------------- defensa: manos y engaños

    /** Lee el engaño con su retraso y, si pica, echa el peso al lado falso hasta que ve el quiebre. */
    internal fun lured(b: Mind, owner: Player, dt: Float): Boolean {
        val s = session.finta.signalTo(b.me)
        if (s.attacker === owner && s.id != b.signal && s.age >= b.skill.latency * CUE_SHARE) {
            b.signal = s.id
            if (s.age < CUE_FRESH && chance(human.commitChance(b.me, b.skill, s.sell))) {
                b.lure = LURE_TIME
                session.finta.onBite()
            }
        }
        if (b.lure <= 0f) return false
        b.lure -= dt
        go(b.me, s.falseX, s.falseZ)
        return true
    }

    internal fun contestShot(b: Mind, owner: Player, seen: Percept, gap: Float, dt: Float) {
        if (!seen.raising) {
            b.cueHandled = false
        } else if (!b.cueHandled && gap < 1.9f) {
            // El gesto de finta y el de tiro son idénticos: decide una vez, a ciegas.
            b.cueHandled = true
            val closeness = MathUtils.clamp((1.9f - gap) / 0.9f, 0f, 1f)
            b.bitten = chance(human.biteChance(b.me, b.skill, closeness, fakes[owner.index]))
            b.jumpDelay = if (b.bitten) 0.02f + 0.06f * next() else HESITATION
        }
        if (b.jumpDelay >= 0f) {
            b.jumpDelay -= dt
            // Quien dudó solo salta si el tirador está de verdad en el aire.
            if (b.jumpDelay < 0f && (b.bitten || seen.airborne) && gap < 2.1f) jump(b.me)
        }
    }

    internal fun maybeSteal(b: Mind, owner: Player, seen: Percept, gap: Float, dt: Float) {
        if (b.stealCooldown > 0f || gap > 1.25f || !b.me.balanced || b.me.move != Move.NONE) return
        // Reacciona a lo que vio hace un instante: a menudo la ventana ya se ha cerrado.
        val rate = when {
            seen.exposed && !seen.shielding -> 0.30f
            // De vez en cuando pierde la paciencia y mete la mano donde no debe.
            gap < 1f -> 0.04f
            else -> 0f
        }
        if (rate > 0f && chance(rate * session.balance.stealRisk(owner) * b.skill.aggression * b.type.steal * dt)) {
            session.pressSecondary(b.me)
            b.stealCooldown = 2.4f + 2f * next()
        }
    }

    /** Superado en la zona: a veces prefiere parar la entrada con una falta. */
    internal fun maybeFoul(b: Mind, owner: Player, foeHoop: Float, gap: Float, dt: Float) {
        val me = b.me
        if (b.foulCooldown > 0f || b.foulHold || me.fouls >= FoulSystem.LIMIT - 1 || !owner.grounded) return
        val beaten = me.hoopDistance > owner.hoopDistance - 0.1f && owner.speed > 1.65f
        if (!beaten || foeHoop > 5f || gap > 1.4f || !chance((if (session.balance.inBonus(me.team)) 0.15f else 1.3f) * b.skill.aggression * b.type.foul * dt)) return
        b.foulCooldown = 12f + 14f * next()
        session.pressPrimary(me)
        b.foulHold = me.guardPress >= 0f
    }

    /** Toque corto de SALTO. */
    private fun jump(p: Player) {
        session.pressPrimary(p)
        session.releasePrimary(p, 0.05f)
    }

    // ---------------------------------------------------------------- balón suelto

    private fun loose(b: Mind, dt: Float) {
        choose(b, Plan.READ)
        val me = b.me
        val ball = session.world.ball
        val match = session.match
        val attacking = me.team == match.possession
        val pass = session.passes.active
        if (pass != null) {
            when {
                pass.to == me.index -> {
                    // Va al encuentro del balón, no a esperarlo.
                    val left = max(pass.arrival - pass.time, 0f)
                    if (left > 0.05f) steer(b, pass.target.x, pass.target.z, 0f, 0f, null)
                    else steer(b, ball.pos.x + ball.vel.x * 0.12f, ball.pos.z + ball.vel.z * 0.12f, ball.vel.x, ball.vel.z, null)
                }
                players[pass.from].team == me.team -> offense.play(b, players[pass.to], dt)
                else -> cutPass(b, pass.time)
            }
            return
        }
        val lob = session.aerial.lob
        if (lob != null) {
            val thrower = players[lob.throwerId]
            if (thrower.team == me.team && lobRunner(me, thrower, lob.targetPoint.x, lob.targetPoint.z)) {
                steer(b, lob.targetPoint.x, lob.targetPoint.z + 1.3f, 0f, 0f, null)
                if (me.grounded && planTick % 6 == 0 && session.aerial.forecast(me) && session.aerial.interceptError < 0.06f) {
                    session.pressPrimary(me)
                }
                return
            }
        }
        val catchTime = session.timeToHeight(CATCH_HEIGHT)
        val landX = ball.pos.x + ball.vel.x * catchTime
        val landZ = ball.pos.z + ball.vel.z * catchTime
        val role = rebounds.roleOf(me)
        val inside = Court.distanceToHoop(landX, landZ) < SAFETY_LEAVES
        val near = closest(me, landX, landZ, inside)
        // El de seguridad solo deja el arco si el balón le cae a él, lejos de la zona, o si nadie lo asegura.
        if (role == ReboundRole.SAFETY && (session.shotLive || !near || inside && rebounds.holding)) {
            hold(b)
            return
        }
        if (session.shotLive || !near) {
            if (role == ReboundRole.CRASH) crash(b, attacking) else if (attacking) hold(b) else boxOut(b)
            return
        }
        val dx = landX - me.pos.x
        val dz = landZ - me.pos.z
        if (ball.pos.y > 2.2f || ball.vel.y > 2f) {
            steer(b, landX, landZ, 0f, 0f, null)
            // Despega para que el ápice coincida con el balón a la altura de las manos.
            if (dx * dx + dz * dz < 0.36f && catchTime in 0.28f..0.46f && me.balanced && me.move == Move.NONE) jump(me)
        } else {
            steer(b, ball.pos.x + ball.vel.x * 0.25f, ball.pos.z + ball.vel.z * 0.25f, ball.vel.x, ball.vel.z, null)
        }
    }

    private fun lobRunner(me: Player, thrower: Player, x: Float, z: Float): Boolean {
        val mine = flat(me, x, z)
        if (me !== thrower && (mine > 3.6f || !me.active)) return false
        for (p in players) if (p !== me && p !== session.controlled && p.team == me.team && p.active && flat(p, x, z) < mine) return false
        return true
    }

    /** Defensor cerca de la línea de un pase en vuelo: se cruza en el punto que alcanza. */
    private fun cutPass(b: Mind, elapsed: Float) {
        val me = b.me
        val mark = me.mark ?: return
        val ball = session.world.ball
        if (elapsed > b.skill.latency) {
            val v2 = ball.vel.x * ball.vel.x + ball.vel.z * ball.vel.z
            val rx = me.pos.x - ball.pos.x
            val rz = me.pos.z - ball.pos.z
            val t = (rx * ball.vel.x + rz * ball.vel.z) / max(v2, 0.1f)
            if (t > 0f) {
                val px = ball.pos.x + ball.vel.x * t
                val pz = ball.pos.z + ball.vel.z * t
                if (flat(me, px, pz) < 1.1f) {
                    go(me, px - me.pos.x, pz - me.pos.z)
                    return
                }
            }
        }
        val hd = max(mark.hoopDistance, 0.1f)
        val k = min(1.1f / hd, 0.6f)
        steer(b, mark.pos.x * (1f - k), mark.pos.z + (Court.HOOP_Z - mark.pos.z) * k, mark.vel.x * 0.5f, mark.vel.z * 0.5f, null)
    }

    /** Al arco, abierto y con la vista en el balón. */
    private fun hold(b: Mind) {
        val spot = rebounds.safetySpot(b.me, b.spot)
        steer(b, spot.x, spot.z, 0f, 0f, null)
        if (b.me.speed > 0.6f) b.me.offBall = OffBall.REPOSITION
        else look(b.me, session.world.ball.pos.x, session.world.ball.pos.z)
    }

    /** Rebote: en defensa, cuerpo entre su rival y el aro; en ataque, el lado al que suele caer y a ganarle la espalda. */
    private fun crash(b: Mind, attacking: Boolean) {
        if (!attacking) {
            boxOut(b)
            return
        }
        val me = b.me
        var mate: Player? = null
        for (p in players) if (p !== me && p.team == me.team && p.active && rebounds.roleOf(p) == ReboundRole.CRASH) mate = p
        // Uno a cada lado del aro: el que está más a la derecha, a la derecha.
        val side = if (mate == null) (if (me.pos.x >= 0f) 1f else -1f) else if (me.pos.x > mate.pos.x || me.pos.x == mate.pos.x && me.index > mate.index) 1f else -1f
        me.input.body = me.hoopDistance < 3f && session.openness(me) < 1.3f
        steer(b, side * CRASH_X, Court.HOOP_Z + CRASH_Z, 0f, 0f, null)
    }

    /** Cuerpo entre su par y el aro hasta que alguien asegure el rebote. */
    private fun boxOut(b: Mind) {
        val me = b.me
        var mark = me.mark ?: return
        if (rebounds.roleOf(mark) == ReboundRole.SAFETY) {
            // Su par se ha quedado fuera: sella al que va dentro y nadie tiene.
            for (q in players) if (q.team != me.team && q.active && rebounds.roleOf(q) == ReboundRole.CRASH) {
                val guard = guardOf(q)
                if (guard == null || rebounds.roleOf(guard) == ReboundRole.SAFETY) mark = q
            }
        }
        val seen = seen(b, mark)
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val step = min(0.8f, d * 0.5f)
        me.input.body = d < 5f
        steer(b, seen.x + hx / d * step, max(seen.z + hz / d * step, 2.3f), 0f, 0f, null)
    }

    internal fun flat(p: Player, x: Float, z: Float): Float {
        val dx = p.pos.x - x
        val dz = p.pos.z - z
        return sqrt(dx * dx + dz * dz)
    }

    /** Es quien menos tarda de los suyos en llegar, sin contar al jugador del usuario salvo que ya esté encima. */
    private fun closest(me: Player, x: Float, z: Float, inside: Boolean): Boolean {
        val mine = flat(me, x, z)
        for (p in players) {
            if (p === me || p.team != me.team || !p.active) continue
            // Con el de seguridad clavado en el arco no se cuenta: si no, nadie iría.
            if (inside && rebounds.holding && rebounds.roleOf(p) == ReboundRole.SAFETY) continue
            if (flat(p, x, z) < (if (p === session.controlled) min(mine, 0.9f) else mine)) return false
        }
        return true
    }

    // ---------------------------------------------------------------- movimiento

    internal fun stop(me: Player) {
        me.input.moveX = 0f
        me.input.moveZ = 0f
    }

    internal fun go(me: Player, x: Float, z: Float) {
        val length = sqrt(x * x + z * z)
        if (length < 1e-4f) {
            stop(me)
            return
        }
        me.input.moveX = x / length
        me.input.moveZ = z / length
    }

    /** Persigue un punto móvil; la inercia la pone el motor. Con [spacedFrom] mantiene distancia con los compañeros. */
    internal fun steer(b: Mind, x: Float, z: Float, vx: Float, vz: Float, spacedFrom: Player?, pace: Float = Player.MAX_SPEED) {
        val me = b.me
        var wx = vx + (x - me.pos.x) * GAIN
        var wz = vz + (z - me.pos.z) * GAIN
        val limit = pace * b.skill.hustle
        val length = sqrt(wx * wx + wz * wz)
        if (length > limit) {
            wx *= limit / length
            wz *= limit / length
        }
        val idle = abs(wx) + abs(wz) < 0.15f
        me.input.moveX = if (idle) 0f else wx / Player.MAX_SPEED
        me.input.moveZ = if (idle) 0f else wz / Player.MAX_SPEED
        if (spacedFrom != null) separate(me)
    }

    /** Repulsión entre compañeros: crece al bajar de [SPACING] y manda sobre el destino por debajo de 2.5 m. */
    private fun separate(me: Player) {
        var x = me.input.moveX
        var z = me.input.moveZ
        for (m in players) {
            if (m === me || m.team != me.team || !m.active) continue
            val dx = me.pos.x + me.vel.x * 0.25f - m.pos.x - m.vel.x * 0.25f
            val dz = me.pos.z + me.vel.z * 0.25f - m.pos.z - m.vel.z * 0.25f
            val d = max(sqrt(dx * dx + dz * dz), 0.05f)
            if (d >= SPACING) continue
            val push = (SPACING - d) * REPULSION
            x += dx / d * push
            z += dz / d * push
        }
        val length = sqrt(x * x + z * z)
        me.input.moveX = if (length > 1f) x / length else x
        me.input.moveZ = if (length > 1f) z / length else z
    }

    // ---------------------------------------------------------------- decisiones (nunca afectan a la física)

    internal fun next(): Float {
        random = random xor (random shl 13)
        random = random xor (random ushr 17)
        random = random xor (random shl 5)
        return (random ushr 8) / 16777216f
    }

    internal fun chance(p: Float) = next() < p

    companion object {
        private const val PLAN_STEPS = 60
        private const val MEMORY = 96
        private const val GAIN = 3.4f
        private const val SPACING = 3.3f
        private const val REPULSION = 1.5f
        private const val JAB_ILLUSION = 2.2f
        private const val HESITATION = 0.17f
        private const val CATCH_HEIGHT = 2.75f
        private const val FAKE_HOLD = 0.10f
        private const val PASS_PERIOD = 0.22f

        /** Reloj mental: hasta aquí se lee con calma; desde aquí, el mejor tiro que haya. */
        const val CALM_UNTIL = 7f
        const val URGENT_FROM = 10f

        /** Mirada mínima antes de mover el balón, y cada cuánto intenta algo quien no tiene ventaja. */
        private const val SCAN_MIN = 0.5f
        private const val INITIATIVE = 0.55f
        private const val PAINT = 3.4f
        private const val DUNK_STEP = 2.35f

        /** Quien recibe en la zona tarda esto en hacerse con la situación. */
        private const val REACTION = 0.38f

        /** Más cerca que esto la entrada ya no se aborta. */
        private const val COMMIT = 4.1f
        private const val CROSS = 0.35f

        /** Sitio del reboteador ofensivo a cada lado del aro. */
        private const val SAFETY_LEAVES = 4.2f
        private const val CRASH_X = 1.25f
        private const val CRASH_Z = 1.0f

        /** Lo más que aguanta con el bote muerto antes de soltarla como sea. */
        private const val DEAD_LIMIT = 2.2f

        /** Por paso de simulación, con el camino cortado y el aro a tiro. */
        private const val EURO_CHANCE = 0.012f
        private const val POST_CHANCE = 0.5f

        /** Hasta dónde rodea al bloqueador. */
        private const val SCREEN_EXIT = 1.0f

        /** Un gesto brusco se ve antes que un desplazamiento; pasado [CUE_FRESH] ya no engaña. */
        private const val CUE_SHARE = 0.45f
        private const val CUE_FRESH = 0.30f
        private const val LURE_TIME = 0.24f
    }
}
