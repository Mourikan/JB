package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.FoulSystem
import com.jb.hoops3v3.gameplay.GameSession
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
 * Inteligencia de los dos equipos: ataque 3-Out con cinco puestos, defensa al hombre con ayudas y lucha por el balón
 * suelto. Solo escribe intenciones sobre [Player.input]: comparte inercia, alcance y motor de tiro con el usuario.
 */
class TeamAI3v3(private val session: GameSession, rivalSkill: AiSkill, seed: Int) {
    private enum class Plan { READ, DRIVE, PULL_UP, POST }

    /** Papel de un atacante sin balón. */
    enum class Role { SPACE, CUT, HANDOFF }

    /** Lo que se percibe de un jugador en un instante. */
    private class Percept {
        var x = 0f
        var z = 0f
        var vx = 0f
        var vz = 0f
        var raising = false
        var airborne = false
        var exposed = false
        var shielding = false
    }

    private inner class Brain(val me: Player, val skill: AiSkill) {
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

        var role = Role.SPACE
        var roleClock = 0f
        var cutCooldown = 2f

        /** Lado al que amaga antes de cortar. */
        var fakeSide = 1f
        var guardedClock = 0f
        var slot = me.index % GameSession.TEAM
        var wander = 0f

        var cueHandled = false
        var jumpDelay = -1f
        var bitten = false
        val type = Archetype.of(me)

        /** Segundos con el balón y cuánto quiere pensárselo esta vez. */
        var ownClock = 0f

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
            role = Role.SPACE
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
    private var random = if (seed == 0) 1 else seed
    private var clock = 0f
    private var planTick = 0

    /** Costumbre reciente de cada jugador de amagar el tiro. */
    private val fakes = FloatArray(players.size)
    private val wasFaking = BooleanArray(players.size)
    private val brains = Array(players.size) { Brain(players[it], if (players[it].team == 0) mateSkill else rivalSkill) }

    fun reset() {
        filled = 0
        for (b in brains) b.clear()
        assignSlots()
        assignMarks()
    }

    fun onControlChanged(p: Player) = brains[p.index].clear()

    fun onPossessionChanged() {
        for (b in brains) {
            b.role = Role.SPACE
            b.jumpDelay = -1f
            choose(b, Plan.READ)
        }
        assignSlots()
        assignMarks()
    }

    fun roleOf(p: Player) = brains[p.index].role

    fun step(dt: Float) {
        clock += dt
        observe(dt)
        val phase = session.match.phase
        for (p in players) {
            p.offBall = OffBall.NONE
            p.face.setZero()
        }
        if (phase != Phase.LIVE_PLAY) {
            for (b in brains) b.pressing = false
            if (phase == Phase.INBOUND_CHECK) checkStance()
            return
        }
        if (planTick++ % PLAN_STEPS == 0) {
            assignSlots()
            assignMarks()
        }
        for (b in brains) {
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

    private fun call(p: Player, owner: Player) {
        p.offBall = OffBall.CALL
        look(p, owner.pos.x, owner.pos.z)
    }

    /** Balón, tú y hombre: el cuerpo se abre para ver a los dos a la vez. */
    private fun deny(p: Player, mark: Player, owner: Player) {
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

    private fun look(p: Player, x: Float, z: Float) {
        p.face.set(x - p.pos.x, 0f, z - p.pos.z)
    }

    private fun think(b: Brain, dt: Float) {
        val owner = session.handler.owner
        if (owner != null && owner.team != swinging) {
            swinging = owner.team
            swings = 0
        }
        if (owner !== b.me && b.ownClock > 0f) settle(b)
        when {
            owner === b.me -> attack(b, dt)
            owner == null -> loose(b, dt)
            owner.team == b.me.team -> support(b, owner, dt)
            else -> defend(b, owner, dt)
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

    private fun seen(b: Brain, p: Player): Percept {
        val steps = min((b.skill.latency / Court.DT).toInt(), MEMORY - 1)
        return memory[p.index][(head - 1 - min(filled - 1, steps) + 2 * MEMORY) % MEMORY]
    }

    // ---------------------------------------------------------------- reparto de puestos y marcas

    /** Reparte los cinco puestos del 3-Out entre los que no llevan el balón, maximizando línea de pase y espacio. */
    private fun assignSlots() {
        val team = session.match.possession
        val owner = session.handler.owner?.takeIf { it.team == team } ?: session.passes.active?.let { players[it.to] }
            ?.takeIf { it.team == team }
        var first: Player? = null
        var second: Player? = null
        for (p in players) if (p.team == team && p.active && p !== owner) {
            if (first == null) first = p else if (second == null) second = p
        }
        val a = first ?: return
        val c = second
        var best = -Float.MAX_VALUE
        var bestA = brains[a.index].slot
        var bestC = c?.let { brains[it.index].slot } ?: 0
        for (i in SLOT_X.indices) {
            val scoreA = slotScore(a, i, owner)
            if (c == null) {
                if (scoreA > best) {
                    best = scoreA
                    bestA = i
                }
                continue
            }
            for (j in SLOT_X.indices) {
                if (i == j) continue
                val dx = SLOT_X[i] - SLOT_X[j]
                val dz = SLOT_Z[i] - SLOT_Z[j]
                val apart = sqrt(dx * dx + dz * dz)
                val total = scoreA + slotScore(c, j, owner) + min(apart, 9f) * 0.12f
                if (total > best) {
                    best = total
                    bestA = i
                    bestC = j
                }
            }
        }
        brains[a.index].slot = bestA
        if (c != null) brains[c.index].slot = bestC
    }

    private fun slotScore(p: Player, slot: Int, owner: Player?): Float {
        val x = SLOT_X[slot]
        val z = SLOT_Z[slot]
        val dx = x - p.pos.x
        val dz = z - p.pos.z
        var score = -0.28f * sqrt(dx * dx + dz * dz)
        if (brains[p.index].slot == slot) score += 0.7f
        // Al tirador le tiran las alas; al grande, la línea de fondo.
        when (brains[p.index].type) {
            Archetype.SHOOTER -> if (slot in 1..2) score += 0.35f
            Archetype.BIG -> if (slot >= 3) score += 0.45f
            Archetype.SLASHER -> if (slot == 0) score += 0.2f
        }
        if (owner != null) {
            val ox = x - owner.pos.x - owner.vel.x * 0.4f
            val oz = z - owner.pos.z - owner.vel.z * 0.4f
            val d = sqrt(ox * ox + oz * oz)
            if (d < 4f) score -= (4f - d) * 1.4f
            if (d > 9.5f) score -= (d - 9.5f) * 0.4f
            score += min(session.passes.laneClearance(owner, x, z), 1.6f) * 0.7f
        }
        return score
    }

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
                total += if (attackers[k] === session.handler.owner) 50f else 6f - 0.3f * attackers[k].hoopDistance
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
            if (d.mark === a) c -= if (session.picks.switched > 0f) 5f else 1.1f
            pick[i] = k
            pairUp(i + 1, used or (1 shl k), cost + c)
        }
    }

    // ---------------------------------------------------------------- ataque con balón

    private fun attack(b: Brain, dt: Float) {
        val me = b.me
        b.planClock += dt
        b.ownClock += dt
        b.passClock -= dt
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
            if (b.passClock <= 0f && gap < 2f && outlet(b)) return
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
        if (session.picks.carrier === me && useScreen(b, d, gap)) return
        if (offerHandOff(b)) return
        if (b.passClock <= 0f && b.ownClock > 0.5f) {
            b.passClock = PASS_PERIOD
            if (considerPass(b, gap, guarded, d)) return
        }
        // Rival en el aire: es el momento de tirar o entrar.
        if (seen.airborne && gap < 2.6f && d < 7.6f) {
            if (d < 5f && d > 1.2f && b.plan != Plan.PULL_UP) {
                if (b.plan != Plan.DRIVE) choose(b, Plan.DRIVE)
            } else if (me.speed < 0.9f) {
                shoot(b)
                return
            }
        }
        when (b.plan) {
            Plan.READ -> read(b, d, gap)
            Plan.DRIVE -> drive(b, d, gap, guarded, hoopX, hoopZ, fx, fz)
            Plan.PULL_UP -> pullUp(b, d, gap)
            Plan.POST -> post(b, d, hoopX, hoopZ)
        }
    }

    /** Bote muerto: da la espalda al defensor, busca a quién dársela y, si no hay nadie, se la juega. */
    private fun pivot(b: Brain, dt: Float, d: Float, gap: Float, fx: Float, fz: Float, airborne: Boolean) {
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
    private fun useScreen(b: Brain, d: Float, gap: Float): Boolean {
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
            Stage.ROLL, Stage.POP -> if (picks.clock < Court.DT * 1.5f) {
                // Ya ha salvado a su par: ataca por el lado de la pantalla.
                val hx = Court.HOOP_X - me.pos.x
                val hz = Court.HOOP_Z - me.pos.z
                choose(b, Plan.DRIVE)
                b.driveSide = if (picks.lane.x * -hz + picks.lane.z * hx >= 0f) 1f else -1f
                b.ownClock = max(b.ownClock, 0.6f)
            }
            Stage.IDLE -> Unit
        }
        return false
    }

    /** Un compañero viene a recoger en mano: se la ofrece en cuanto entra en distancia. */
    private fun offerHandOff(b: Brain): Boolean {
        val me = b.me
        for (m in players) {
            if (m === me || m.team != me.team || brains[m.index].role != Role.HANDOFF) continue
            stop(me)
            if (m.distanceTo(me) < PassSystem.HAND_OFF_RANGE - 0.15f) return session.passTo(me, m)
            return true
        }
        return false
    }

    /** Salida del arco con pase a un compañero que ya está fuera. */
    private fun outlet(b: Brain): Boolean {
        b.passClock = PASS_PERIOD
        val me = b.me
        for (m in players) {
            if (m === me || m.team != me.team || !m.active || m.hoopDistance < Court.THREE_POINT_RADIUS) continue
            if (session.openness(m) > 1.6f && session.passes.laneClearance(me, m) > 0.8f && m.distanceTo(me) > 2f && chance(0.4f)) {
                return session.passTo(me, m)
            }
        }
        return false
    }

    private fun considerPass(b: Brain, gap: Float, guarded: Boolean, d: Float): Boolean {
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
            val rolling = m === session.picks.screener && session.picks.stage == Stage.ROLL
            if (distance < PassSystem.HAND_OFF_RANGE || lane < (if (rolling) 0.45f else safe) || open < 1f) continue
            var value = open * 0.55f + min(lane, 1.4f) * 0.35f - max(0f, distance - 8f) * 0.2f
            if (m === session.picks.screener && session.picks.stage >= Stage.ROLL) value += if (rolling && m.hoopDistance < 4.5f) 1.7f else 0.9f
            if (brains[m.index].role == Role.CUT) value += if (m.hoopDistance < 4f) 1.5f else 0.5f
            if (value > bestValue) {
                bestValue = value
                best = m
            }
        }
        val target = best ?: return false
        // Lo que vale quedársela: hueco propio y cercanía al aro.
        val own = min(gap, 3f) * 0.5f + (if (guarded) 0f else 0.6f) + (if (d < 3f && !guarded) 1.2f else 0f)
        val margin = bestValue - own
        // Tras mover el balón un par de veces, alguien tiene que jugársela.
        val eager = MathUtils.clamp(0.03f + margin * 0.30f, 0f, 0.6f) / (1f + 0.8f * swings)
        if (margin < 0.2f || !chance(eager) || !session.passTo(me, target)) return false
        swings++
        return true
    }

    /** Taponador encima en pleno salto: a veces rectifica y replanea la suelta. */
    private fun airborne(b: Brain) {
        val me = b.me
        if (b.clutchDecided || !b.pressing || me.airTime < 0.10f || me.move == Move.CLUTCH) return
        val foe = session.foeOf(me)
        val seen = seen(b, foe)
        if (!seen.airborne) return
        val dx = seen.x - me.pos.x
        val dz = seen.z - me.pos.z
        if (dx * dx + dz * dz > 1.4f * 1.4f) return
        b.clutchDecided = true
        if (chance(if (me.move == Move.LAYUP) 0.45f else 0.15f) && session.pressClutch(me)) b.touch = human.gauss()
    }

    /** Salida del arco: hacia fuera, esquivando al defensor y protegiendo si aprieta. */
    private fun clearBall(b: Brain, gap: Float, seen: Percept) {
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

    private fun read(b: Brain, d: Float, gap: Float) {
        val me = b.me
        stop(me)
        if (!me.hasDribbled && b.jabPending && b.planClock > b.planLimit * 0.4f) {
            b.jabPending = false
            // Con el stick quieto sería un amago de tiro.
            val side = if (chance(0.5f)) 0.5f else -0.5f
            me.input.moveX = me.right.x * side
            me.input.moveZ = me.right.z * side
            session.pressSecondary(me)
            stop(me)
            return
        }
        val range = d < shotRange(me)
        // Debajo del aro y solo no hay nada que pensar.
        if (d < HumanizedAI.INSIDE && gap > 1.5f && b.ownClock > 0.25f) {
            shoot(b)
            return
        }
        if (b.ownClock < b.think) {
            // Mira, amaga y deja que la defensa se mueva; solo un pasillo claro le hace arrancar antes.
            if (b.ownClock > 0.6f && gap > 1.8f && d > 3f && chance(b.type.drive * 0.004f)) choose(b, Plan.DRIVE)
            else if (range && gap < 1.7f && b.planClock > b.planLimit && chance(b.type.pumpFake * 0.02f)) pumpFake(b)
            return
        }
        if (range && gap > 1.6f && me.speed < 0.8f && chance(if (gap > 2.3f) 0.85f else 0.45f)) {
            shoot(b)
            return
        }
        val roll = next()
        when {
            range && gap < 1.4f && roll < b.type.pumpFake -> pumpFake(b)
            d < 5f && roll < b.type.pumpFake + b.type.post -> choose(b, Plan.POST)
            d > 3f && roll < b.type.pumpFake + b.type.post + b.type.stepBack && me.hasDribbled && range -> stepBack(b)
            else -> {
                b.driveSide = if (chance(0.5f)) 1f else -1f
                choose(b, Plan.DRIVE)
            }
        }
    }

    /** Salto atrás para abrir el tiro. */
    private fun stepBack(b: Brain) {
        val me = b.me
        me.input.moveX = me.pos.x / max(me.hoopDistance, 0.1f)
        me.input.moveZ = (me.pos.z - Court.HOOP_Z) / max(me.hoopDistance, 0.1f)
        session.pressSecondary(me)
        choose(b, Plan.PULL_UP)
    }

    private fun drive(b: Brain, d: Float, gap: Float, guarded: Boolean, hoopX: Float, hoopZ: Float, fx: Float, fz: Float) {
        val me = b.me
        if (!b.lobChecked && session.aerial.canLob(me) && (session.aerial.laneOpen(me) || session.aerial.cutterFor(me) != null)) {
            b.lobChecked = true
            if (chance(if (session.aerial.cutterFor(me) != null) 0.55f else 0.10f)) {
                session.pressLob(me)
                return
            }
        }
        if (d < 2.7f && me.attackingRim() && (d < 2.1f || !guarded)) {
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
                roll < 0.42f -> {
                    // Crossover hacia la mano contraria: ataca el lado al que cambia.
                    session.pressSecondary(me)
                    b.driveSide = if (me.burst.x * -hoopZ + me.burst.z * hoopX >= 0f) 1f else -1f
                    b.planClock = 0f
                }
                roll < 0.42f + b.type.stepBack && d > 3f && me.hasDribbled -> {
                    stepBack(b)
                    return
                }
                roll < 0.60f + b.type.post && d < 4.6f -> {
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
            val bend = MathUtils.clamp(2.4f - gap, 0f, 1.3f)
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

    private fun pullUp(b: Brain, d: Float, gap: Float) {
        val me = b.me
        stop(me)
        if (me.speed > 0.7f && b.planClock < 0.7f) return
        when {
            d > shotRange(me) + 0.1f -> choose(b, Plan.DRIVE)
            gap > 1.45f || d < 1.8f || chance(0.2f) -> shoot(b)
            chance(0.35f) -> pumpFake(b)
            else -> choose(b, if (d < 4.2f) Plan.POST else Plan.DRIVE)
        }
    }

    private fun post(b: Brain, d: Float, hoopX: Float, hoopZ: Float) {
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

    private fun shoot(b: Brain) = press(b, fakeShot = false)

    private fun pumpFake(b: Brain) {
        press(b, fakeShot = true)
        choose(b, Plan.READ)
        b.planLimit = 0.30f + b.skill.latency
        b.jabPending = false
    }

    private fun press(b: Brain, fakeShot: Boolean) {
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
    internal fun shootNow(p: Player) = shoot(brains[p.index])

    /** Suelta el botón como un dedo: la finta enseguida, el tiro cerca del ápice real del gesto. */
    private fun stepPress(b: Brain) {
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
    private fun settle(b: Brain) {
        b.ownClock = 0f
        b.think = human.thinkTime(b.me)
    }

    private fun choose(b: Brain, next: Plan) {
        b.plan = next
        b.planClock = 0f
        b.lobChecked = false
        b.planLimit = 0.30f + 0.55f * next()
        b.jabPending = next == Plan.READ && chance(0.4f)
    }

    // ---------------------------------------------------------------- ataque sin balón

    private fun support(b: Brain, owner: Player, dt: Float) {
        val me = b.me
        choose(b, Plan.READ)
        b.roleClock += dt
        val pending = session.passes.handOff
        if (pending != null && pending.to == me.index) {
            // Cruza por el balón a velocidad, no hacia el cuerpo del compañero.
            val ball = session.world.ball.pos
            b.role = Role.HANDOFF
            go(me, ball.x - me.pos.x, ball.z - me.pos.z)
            return
        }
        if (session.picks.screener === me) {
            screen(b, owner)
            return
        }
        val gap = me.distanceTo(owner)
        when (b.role) {
            Role.SPACE -> {
                if (wantsHandOff(b, owner, gap, dt)) enter(b, Role.HANDOFF)
                else if (wantsCut(b, owner, dt)) {
                    enter(b, Role.CUT)
                    // Amaga hacia fuera o hacia el balón, siempre al lado contrario del corte.
                    b.fakeSide = if (me.pos.x >= 0f) 1f else -1f
                }
            }
            Role.CUT -> if (b.roleClock > CUT_TIME || (me.hoopDistance < 1.5f && b.roleClock > 0.5f)) {
                // No llegó el pase: de vuelta al perímetro.
                enter(b, Role.SPACE)
                b.cutCooldown = 3.5f + 3f * next()
            }
            Role.HANDOFF -> if (b.roleClock > 1.6f || session.match.mustClear) {
                enter(b, Role.SPACE)
                b.cutCooldown = 2f
            }
        }
        when (b.role) {
            Role.CUT -> if (b.roleClock < FAKE_TIME) {
                me.offBall = OffBall.V_CUT
                go(me, b.fakeSide * 0.8f, 0.6f)
                look(me, owner.pos.x, owner.pos.z)
            } else {
                me.offBall = OffBall.V_CUT
                steer(b, MathUtils.clamp(me.pos.x * 0.2f, -0.7f, 0.7f), 2.6f, 0f, 0f, owner)
            }
            Role.HANDOFF -> go(me, owner.pos.x + owner.vel.x * 0.2f - me.pos.x, owner.pos.z + owner.vel.z * 0.2f - me.pos.z)
            Role.SPACE -> {
                // Pequeño vaivén para mantener ocupada a su marca.
                b.wander += dt
                val sway = MathUtils.sin(b.wander * 0.9f + me.index) * 0.35f
                steer(b, SLOT_X[b.slot] * (1f - 0.02f * abs(sway)), SLOT_Z[b.slot] + sway, 0f, 0f, owner, stroll(b))
                stance(b, owner, dt)
            }
        }
    }

    /** Sube a bloquear, aguanta plantado y continúa. */
    private fun screen(b: Brain, owner: Player) {
        val me = b.me
        val picks = session.picks
        b.role = Role.SPACE
        b.cutCooldown = max(b.cutCooldown, 2f)
        when (picks.stage) {
            Stage.COMING -> steer(b, picks.spot.x, picks.spot.z, picks.guard?.vel?.x ?: 0f, picks.guard?.vel?.z ?: 0f, null)
            Stage.SET -> {
                stop(me)
                // De frente a quien se va a estrellar.
                me.face.set(-picks.lane.x, 0f, -picks.lane.z)
            }
            Stage.ROLL -> {
                me.offBall = OffBall.ROLL
                steer(b, picks.spot.x, picks.spot.z, 0f, 0f, null)
            }
            Stage.POP -> {
                steer(b, picks.spot.x, picks.spot.z, 0f, 0f, null)
                call(me, owner)
            }
            Stage.IDLE -> Unit
        }
    }

    /** En su puesto y solo, pide el balón; tapado, amaga y sale; lejos de él, recoloca sin perder de vista la jugada. */
    private fun stance(b: Brain, owner: Player, dt: Float) {
        val me = b.me
        val away = flat(me, SLOT_X[b.slot], SLOT_Z[b.slot])
        val open = session.passes.laneClearance(owner, me) > CALL_LANE && session.openness(me) > CALL_SPACE
        b.guardedClock = if (open || away > 1.6f) 0f else b.guardedClock + dt
        when {
            open && (me.speed < 1.7f || away < 1.1f) -> call(me, owner)
            away > 0.9f || me.speed > 0.9f -> me.offBall = OffBall.REPOSITION
            b.guardedClock > V_CUT_WAIT -> {
                // Paso seco hacia el aro y vuelta: gana el metro que le faltaba.
                val t = b.guardedClock - V_CUT_WAIT
                me.offBall = OffBall.V_CUT
                val k = if (t < V_CUT_IN) 1f else -1f
                go(me, (Court.HOOP_X - me.pos.x) * k, (Court.HOOP_Z - me.pos.z) * k)
                if (t > V_CUT_IN + V_CUT_OUT) b.guardedClock = -1.2f * next()
            }
            else -> look(me, owner.pos.x, owner.pos.z)
        }
    }

    private fun enter(b: Brain, role: Role) {
        b.role = role
        b.roleClock = 0f
    }

    private fun mateBusy(me: Player) = session.picks.stage != Stage.IDLE ||
        players.any { it !== me && it.team == me.team && it.active && brains[it.index].role != Role.SPACE && it !== session.controlled }

    /** Corte por la espalda cuando su defensor mira al balón o se ha despegado. */
    private fun wantsCut(b: Brain, owner: Player, dt: Float): Boolean {
        val me = b.me
        if (b.cutCooldown > 0f || session.match.mustClear || me.hoopDistance < 4.5f || owner.hoopDistance < 3.6f || mateBusy(me)) {
            return false
        }
        val guard = players.firstOrNull { it.mark === me && it.active }
        val distracted = guard == null || guard.distanceTo(me) > 2.1f || run {
            val dx = me.pos.x - guard.pos.x
            val dz = me.pos.z - guard.pos.z
            guard.forward.x * dx + guard.forward.z * dz < 0.25f * guard.distanceTo(me)
        }
        return distracted && chance(0.9f * dt)
    }

    /** Va a por la entrega en mano si el portador bota hacia él o, de vez en cuando, por iniciativa propia. */
    private fun wantsHandOff(b: Brain, owner: Player, gap: Float, dt: Float): Boolean {
        if (session.match.mustClear || owner.move != Move.NONE || mateBusy(b.me) || gap > 4.6f || gap < 1f) return false
        val dx = b.me.pos.x - owner.pos.x
        val dz = b.me.pos.z - owner.pos.z
        val toward = (owner.vel.x * dx + owner.vel.z * dz) / gap
        if (owner === session.controlled) return toward > 1.05f && gap < 3.4f && toward > owner.speed * 0.85f
        return b.cutCooldown <= 0f && owner.hoopDistance > 5f && chance(0.30f * dt)
    }

    // ---------------------------------------------------------------- defensa

    private fun defend(b: Brain, owner: Player, dt: Float) {
        choose(b, Plan.READ)
        b.role = Role.SPACE
        val me = b.me
        val mark = me.mark ?: owner
        if (b.foulHold) {
            // Botón mantenido: la falta dura la lanza el propio motor a los 0.30 s.
            if (me.guardPress < 0f && me.move != Move.FOUL) b.foulHold = false
        }
        val seen = seen(b, owner)
        val dx = seen.x - me.pos.x
        val dz = seen.z - me.pos.z
        val gap = sqrt(dx * dx + dz * dz)
        if (mark === owner) guardBall(b, owner, seen, gap, dt)
        else if (session.balance.helper === me) {
            // Ayuda: corre a plantarse en el carril, entre el balón y el aro, y puntea desde ahí.
            contestShot(b, owner, seen, gap, dt)
            val hx = Court.HOOP_X - owner.pos.x
            val hz = Court.HOOP_Z - owner.pos.z
            val d = max(sqrt(hx * hx + hz * hz), 0.01f)
            val ahead = MathUtils.clamp(0.55f + 0.18f * owner.speed, 0.6f, d * 0.65f) / d
            steer(b, owner.pos.x + hx * ahead, owner.pos.z + hz * ahead, owner.vel.x * 0.6f, owner.vel.z * 0.6f, null)
        } else if (isHelper(me, owner)) {
            contestShot(b, owner, seen, gap, dt)
            val hx = Court.HOOP_X - owner.pos.x
            val hz = Court.HOOP_Z - owner.pos.z
            steer(b, owner.pos.x + owner.vel.x * 0.15f + hx * 0.4f, owner.pos.z + owner.vel.z * 0.15f + hz * 0.4f, owner.vel.x * 0.5f, owner.vel.z * 0.5f, null)
        } else {
            offBall(b, mark, owner)
            if (me.speed < DENY_SPEED) deny(me, mark, owner)
        }
    }

    private fun guardBall(b: Brain, owner: Player, seen: Percept, gap: Float, dt: Float) {
        val me = b.me
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val foeHoop = sqrt(hx * hx + hz * hz)
        contestShot(b, owner, seen, gap, dt)
        maybeSteal(b, owner, seen, gap, dt)
        maybeFoul(b, owner, foeHoop, gap, dt)
        val deny = session.balance.denies(owner) && foeHoop in DENY_FROM..DENY_TO && !session.match.mustClear
        // Balón-tú-aro: punto sobre la línea al aro, anticipando con la velocidad percibida.
        val cushion = when {
            session.match.mustClear -> 1.5f
            // Dos triples seguidos: pegado al pecho en el arco, aunque regale la entrada.
            deny -> 0.80f
            seen.shielding -> 0.72f
            foeHoop > 7.8f -> 1.7f
            // El tirador no se la juega: deja medio paso más.
            b.type == Archetype.SHOOTER -> 1.25f
            else -> 1.05f
        }
        val along = min(cushion, foeHoop * 0.6f)
        val tx = seen.x + seen.vx * LEAD + hx / max(foeHoop, 0.01f) * along
        val tz = seen.z + seen.vz * LEAD + hz / max(foeHoop, 0.01f) * along
        me.input.body = seen.shielding && gap < 1.4f
        // Delante del balón se desliza en guardia; superado o lejos, corre a recuperar.
        val ahead = -(seen.x - me.pos.x) * hx - (seen.z - me.pos.z) * hz > 0.25f * gap * foeHoop
        if (session.picks.route(me, detour)) {
            // Salvando la pantalla: por detrás o por delante, pero sin perder al portador.
            steer(b, detour.x, detour.z, owner.vel.x * 0.4f, owner.vel.z * 0.4f, null)
            return
        }
        if (lured(b, owner, dt)) return
        steer(b, tx, tz, seen.vx, seen.vz, null, if (ahead && gap < (if (deny) 1.2f else 2.2f) && me.beaten <= 0f) Player.STANCE_SPEED else Player.MAX_SPEED)
    }

    /** Lee el engaño con su retraso y, si pica, echa el peso al lado falso hasta que ve el quiebre. */
    private fun lured(b: Brain, owner: Player, dt: Float): Boolean {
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

    /** Lado débil: entre su par y el aro, flotando hacia el balón cuanto más lejos está. */
    private fun offBall(b: Brain, mark: Player, owner: Player) {
        val seen = seen(b, mark)
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val ballGap = mark.distanceTo(owner)
        val sag = MathUtils.clamp(0.9f + (ballGap - 4f) * 0.18f, 0.8f, 1.9f)
        val k = min(sag, d * 0.55f) / d
        val lean = MathUtils.clamp(0.10f + ballGap * 0.008f, 0.1f, 0.18f)
        steer(
            b, seen.x + hx * k + (owner.pos.x - seen.x) * lean, seen.z + hz * k + (owner.pos.z - seen.z) * lean,
            seen.vx * 0.6f, seen.vz * 0.6f, null
        )
    }

    /** El portador ha superado a su marca y este es quien mejor llega a tapar el carril. */
    private fun isHelper(me: Player, owner: Player): Boolean {
        if (owner.hoopDistance > 5f || session.match.mustClear) return false
        val guard = players.firstOrNull { it.mark === owner && it.active }
        if (guard != null && guard.active && guard.hoopDistance < owner.hoopDistance - 0.15f && guard.distanceTo(owner) < 1.9f) return false
        val mine = helpDistance(me, owner)
        if (mine > 4.2f) return false
        return players.none { it !== me && it !== guard && it.team == me.team && it.active && helpDistance(it, owner) < mine }
    }

    private fun helpDistance(p: Player, owner: Player): Float {
        val x = MathUtils.lerp(owner.pos.x, Court.HOOP_X, 0.5f) - p.pos.x
        val z = MathUtils.lerp(owner.pos.z, Court.HOOP_Z, 0.5f) - p.pos.z
        return sqrt(x * x + z * z)
    }

    private fun contestShot(b: Brain, owner: Player, seen: Percept, gap: Float, dt: Float) {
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

    private fun maybeSteal(b: Brain, owner: Player, seen: Percept, gap: Float, dt: Float) {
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
    private fun maybeFoul(b: Brain, owner: Player, foeHoop: Float, gap: Float, dt: Float) {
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

    private fun loose(b: Brain, dt: Float) {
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
                players[pass.from].team == me.team -> toSlot(b)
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
        if (session.shotLive) {
            if (attacking) {
                // Uno al rebote ofensivo; el resto mantiene el equilibrio atrás.
                if (crasher(me)) steer(b, Court.HOOP_X, Court.HOOP_Z + 1.3f, 0f, 0f, null)
                else toSlot(b)
            } else boxOut(b)
            return
        }
        if (!closest(me, landX, landZ)) {
            if (attacking) toSlot(b) else boxOut(b)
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
        return players.none { it !== me && it !== session.controlled && it.team == me.team && it.active && flat(it, x, z) < mine }
    }

    /** Defensor cerca de la línea de un pase en vuelo: se cruza en el punto que alcanza. */
    private fun cutPass(b: Brain, elapsed: Float) {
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

    /** Cuerpo entre su par y el aro hasta que alguien asegure el rebote. */
    private fun boxOut(b: Brain) {
        val mark = b.me.mark ?: return
        val seen = seen(b, mark)
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val step = min(0.8f, d * 0.5f)
        b.me.input.body = d < 5f
        steer(b, seen.x + hx / d * step, max(seen.z + hz / d * step, 2.3f), 0f, 0f, null)
    }

    /** Recolocarse es trotar; solo se corre si el puesto queda lejos. */
    private fun stroll(b: Brain): Float {
        val left = flat(b.me, SLOT_X[b.slot], SLOT_Z[b.slot])
        return MathUtils.clamp(Player.JOG_SPEED + (left - 4f) * 0.5f, Player.JOG_SPEED, Player.MAX_SPEED)
    }

    private fun toSlot(b: Brain) {
        b.role = Role.SPACE
        steer(b, SLOT_X[b.slot], SLOT_Z[b.slot], 0f, 0f, null, stroll(b))
        separate(b.me)
        if (b.me.speed > 0.6f) b.me.offBall = OffBall.REPOSITION
    }

    private fun flat(p: Player, x: Float, z: Float): Float {
        val dx = p.pos.x - x
        val dz = p.pos.z - z
        return sqrt(dx * dx + dz * dz)
    }

    /** Al rebote ofensivo va el más cercano, con ventaja para el reboteador. */
    private fun crasher(me: Player): Boolean {
        fun cost(p: Player) = p.hoopDistance - if (Archetype.of(p) == Archetype.BIG) 2f else 0f
        return players.none { it !== me && it !== session.controlled && it.team == me.team && it.active && cost(it) < cost(me) }
    }

    /** Es quien menos tarda de los suyos en llegar, sin contar al jugador del usuario salvo que ya esté encima. */
    private fun closest(me: Player, x: Float, z: Float): Boolean {
        val mine = flat(me, x, z)
        return players.none {
            it !== me && it.team == me.team && it.active &&
                flat(it, x, z) < (if (it === session.controlled) min(mine, 0.9f) else mine)
        }
    }

    // ---------------------------------------------------------------- movimiento

    private fun stop(me: Player) {
        me.input.moveX = 0f
        me.input.moveZ = 0f
    }

    private fun go(me: Player, x: Float, z: Float) {
        val length = sqrt(x * x + z * z)
        if (length < 1e-4f) {
            stop(me)
            return
        }
        me.input.moveX = x / length
        me.input.moveZ = z / length
    }

    /** Persigue un punto móvil; la inercia la pone el motor. Con [spacedFrom] mantiene distancia con los compañeros. */
    private fun steer(b: Brain, x: Float, z: Float, vx: Float, vz: Float, spacedFrom: Player?, pace: Float = Player.MAX_SPEED) {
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

    private fun next(): Float {
        random = random xor (random shl 13)
        random = random xor (random ushr 17)
        random = random xor (random shl 5)
        return (random ushr 8) / 16777216f
    }

    private fun chance(p: Float) = next() < p

    companion object {
        /** Puestos del 3-Out: frontal, alas y esquinas. */
        val SLOT_X = floatArrayOf(0f, -5.3f, 5.3f, -6.85f, 6.85f)
        val SLOT_Z = floatArrayOf(8.9f, 6.5f, 6.5f, 2.3f, 2.3f)
        private const val PLAN_STEPS = 60
        private const val MEMORY = 96
        private const val LEAD = 0.22f

        /** Franja en torno al arco donde se le niega el triple al que viene caliente. */
        private const val DENY_FROM = 5.4f
        private const val DENY_TO = 8.8f
        private const val GAIN = 3.4f
        private const val SPACING = 3.3f
        private const val REPULSION = 1.5f
        private const val JAB_ILLUSION = 2.2f
        private const val HESITATION = 0.17f
        private const val CATCH_HEIGHT = 2.75f
        private const val FAKE_HOLD = 0.10f
        private const val PASS_PERIOD = 0.22f
        private const val CUT_TIME = 1.9f

        /** Lo más que aguanta con el bote muerto antes de soltarla como sea. */
        private const val DEAD_LIMIT = 2.2f

        /** Por paso de simulación, con el camino cortado y el aro a tiro. */
        private const val EURO_CHANCE = 0.012f
        private const val POST_CHANCE = 0.5f

        /** Hasta dónde rodea al bloqueador. */
        private const val SCREEN_EXIT = 1.0f

        /** Amago antes de cortar. */
        private const val FAKE_TIME = 0.26f
        private const val CALL_LANE = 0.75f
        private const val CALL_SPACE = 1.35f
        private const val V_CUT_WAIT = 0.9f
        private const val V_CUT_IN = 0.32f
        private const val V_CUT_OUT = 0.50f
        private const val DENY_SPEED = 2.5f

        /** Un gesto brusco se ve antes que un desplazamiento; pasado [CUE_FRESH] ya no engaña. */
        private const val CUE_SHARE = 0.45f
        private const val CUE_FRESH = 0.30f
        private const val LURE_TIME = 0.24f
    }
}
