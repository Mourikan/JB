package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.FoulSystem
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.PassSystem
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Carácter de un equipo. Solo cambia decisiones y pulso; la física es la misma para todos. */
class AiSkill(
    /** Tendencia a saltar, robar y cometer faltas, 0..1. */
    val aggression: Float = 0.6f,
    /** Error máximo de pulso en el tiro, en segundos. */
    val shotSpread: Float = 0.085f,
    /** Retraso con el que ve a los rivales, en segundos. */
    val latency: Float = 0.16f,
    /** Fracción de la velocidad máxima que usa sin balón. */
    val hustle: Float = 1f
)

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
        var pressError = 0f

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
        var slot = me.index % GameSession.TEAM
        var wander = 0f

        var cueHandled = false
        var jumpDelay = -1f
        var bitten = false
        var stealCooldown = 1f
        var foulCooldown = 6f
        var foulHold = false

        fun clear() {
            pressing = false
            jumpDelay = -1f
            cueHandled = false
            foulHold = false
            role = Role.SPACE
            choose(this, Plan.READ)
        }
    }

    private val players = session.players
    private val mateSkill = AiSkill(shotSpread = 0.08f)
    private val memory = Array(players.size) { Array(MEMORY) { Percept() } }
    private var head = 0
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
        if (phase != Phase.LIVE && phase != Phase.MADE) {
            for (b in brains) b.pressing = false
            return
        }
        if (planTick++ % PLAN_STEPS == 0) {
            assignSlots()
            assignMarks()
        }
        for (b in brains) {
            val p = b.me
            if (!p.active || p === session.controlled) continue
            p.input.body = false
            p.input.lock = false
            b.stealCooldown -= dt
            b.foulCooldown -= dt
            b.cutCooldown -= dt
            if (p.prone) {
                b.pressing = false
                stop(p)
                continue
            }
            stepPress(b)
            think(b, dt)
        }
    }

    private fun think(b: Brain, dt: Float) {
        val owner = session.handler.owner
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
            now.exposed = session.handler.owner === p && session.handler.exposed
            now.shielding = p.input.body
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
        val defenders = players.filter { it.team != attackTeam && it.active }
        val attackers = players.filter { it.team == attackTeam && it.active }
        if (defenders.isEmpty() || attackers.isEmpty()) return
        val owner = session.handler.owner
        val pick = IntArray(defenders.size)
        val bestPick = IntArray(defenders.size)
        var best = Float.MAX_VALUE
        fun search(i: Int, used: Int, cost: Float) {
            if (cost >= best) return
            if (i == defenders.size) {
                var total = cost
                for (k in attackers.indices) if (used and (1 shl k) == 0) {
                    total += if (attackers[k] === owner) 50f else 6f - 0.3f * attackers[k].hoopDistance
                }
                if (total < best) {
                    best = total
                    pick.copyInto(bestPick)
                }
                return
            }
            val d = defenders[i]
            for (k in attackers.indices) {
                if (used and (1 shl k) != 0 && attackers.size >= defenders.size) continue
                val a = attackers[k]
                // Se compara la posición defensiva ideal, un paso hacia el aro desde el atacante.
                val hd = max(a.hoopDistance, 0.1f)
                val gx = a.pos.x - a.pos.x / hd
                val gz = a.pos.z + (Court.HOOP_Z - a.pos.z) / hd
                val dx = gx - d.pos.x
                val dz = gz - d.pos.z
                var c = sqrt(dx * dx + dz * dz) + if (d.prone) 3f else 0f
                if (d.mark === a) c -= 1.1f
                pick[i] = k
                search(i + 1, used or (1 shl k), cost + c)
            }
        }
        search(0, 0, 0f)
        for ((i, d) in defenders.withIndex()) d.mark = attackers[bestPick[i]]
        for (a in attackers) a.mark = null
    }

    // ---------------------------------------------------------------- ataque con balón

    private fun attack(b: Brain, dt: Float) {
        val me = b.me
        b.planClock += dt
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
        val gap = sqrt(fx * fx + fz * fz) + if (foe.prone) 1.5f else 0f
        val inFront = (fx * hoopX + fz * hoopZ) / max(gap, 0.01f)
        val guarded = gap < 1.5f && inFront > 0.45f

        if (session.match.mustClear) {
            if (b.passClock <= 0f && gap < 2f && outlet(b)) return
            clearBall(b, gap, seen)
            return
        }
        if (me.move != Move.NONE) return
        val late = session.match.shotClock
        if (late < 2.2f) {
            if (d > 7.6f && late > 0.9f) {
                go(me, hoopX, hoopZ)
                return
            }
            stop(me)
            if (me.speed < 1.2f || late < 1.1f || me.attackingRim()) shoot(b)
            return
        }
        if (offerHandOff(b)) return
        if (b.passClock <= 0f) {
            b.passClock = PASS_PERIOD
            if (considerPass(b, gap, guarded, d)) return
        }
        // Rival en el aire o en el suelo: es el momento de tirar o entrar.
        if ((seen.airborne || foe.prone) && gap < 2.6f && d < 7.6f) {
            if (d < 5f && d > 1.2f && b.plan != Plan.PULL_UP) {
                if (b.plan != Plan.DRIVE) choose(b, Plan.DRIVE)
            } else if (me.speed < 1.2f) {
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
            if (m === me || m.team != me.team || !m.available || m.hoopDistance < Court.THREE_POINT_RADIUS) continue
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
            if (m === me || m.team != me.team || !m.available) continue
            val distance = m.distanceTo(me)
            val open = min(session.openness(m), 3.2f)
            val lane = session.passes.laneClearance(me, m)
            if (distance < PassSystem.HAND_OFF_RANGE || lane < 0.7f || open < 1f) continue
            var value = open * 0.55f + min(lane, 1.4f) * 0.35f - max(0f, distance - 8f) * 0.2f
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
        if (margin < 0.2f || !chance(MathUtils.clamp(0.03f + margin * 0.30f, 0f, 0.6f))) return false
        return session.passTo(me, target)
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
        if (chance(0.4f) && session.pressClutch(me)) b.pressError = spread() * b.skill.shotSpread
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
            session.pressSecondary(me)
            return
        }
        val range = d < 7.7f
        // Recibe solo: tira sin pensarlo.
        if (range && gap > 2.3f && me.speed < 1f && b.planClock > 0.18f && chance(0.02f)) {
            shoot(b)
            return
        }
        if (b.planClock < b.planLimit) return
        if (range && gap > 1.7f && me.speed < 1f && chance(if (gap > 2.3f) 0.85f else 0.5f)) {
            shoot(b)
        } else if (range && gap < 1.4f && chance(0.18f)) {
            pumpFake(b)
        } else if (d < 4.2f && gap < 1.3f && chance(0.4f)) {
            choose(b, Plan.POST)
        } else {
            b.driveSide = if (chance(0.5f)) 1f else -1f
            choose(b, Plan.DRIVE)
        }
    }

    private fun drive(b: Brain, d: Float, gap: Float, guarded: Boolean, hoopX: Float, hoopZ: Float, fx: Float, fz: Float) {
        val me = b.me
        if (!b.lobChecked && session.aerial.canLob(me)) {
            b.lobChecked = true
            if (chance(if (session.aerial.cutterFor(me) != null) 0.55f else 0.10f)) {
                session.pressLob(me)
                return
            }
        }
        if (d < 2.7f && me.attackingRim() && (d < 2.1f || !guarded)) {
            shoot(b)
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
                roll < 0.62f && d > 3f && me.hasDribbled -> {
                    me.input.moveX = -hoopX
                    me.input.moveZ = -hoopZ
                    session.pressSecondary(me)
                    choose(b, Plan.PULL_UP)
                    return
                }
                roll < 0.80f && d < 4.6f -> {
                    choose(b, Plan.POST)
                    return
                }
                else -> {
                    b.driveSide = -b.driveSide
                    b.planClock = 0f
                }
            }
        }
        if (b.planClock > 2.4f) {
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

    private fun pullUp(b: Brain, d: Float, gap: Float) {
        val me = b.me
        stop(me)
        if (me.speed > 0.7f && b.planClock < 0.7f) return
        when {
            d > 7.8f -> choose(b, Plan.DRIVE)
            gap > 1.45f || d < 1.8f || chance(0.2f) -> shoot(b)
            chance(0.35f) -> pumpFake(b)
            else -> choose(b, if (d < 4.2f) Plan.POST else Plan.DRIVE)
        }
    }

    private fun post(b: Brain, d: Float, hoopX: Float, hoopZ: Float) {
        val me = b.me
        me.input.body = true
        go(me, hoopX, hoopZ)
        if (b.planClock > b.planLimit + 0.9f || d < 1.6f) {
            me.input.body = false
            if (chance(0.25f)) pumpFake(b) else choose(b, Plan.PULL_UP)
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
        b.pressError = spread() * b.skill.shotSpread
    }

    /** Suelta el botón como un dedo: la finta enseguida, el tiro cerca del ápice real del gesto. */
    private fun stepPress(b: Brain) {
        if (!b.pressing) return
        val me = b.me
        if (!session.hasBall(me) || (me.move != Move.GATHER && !me.shooting)) {
            b.pressing = false
            return
        }
        val hold = if (b.fake) FAKE_HOLD else GameSession.TAP_TIME + me.optimalAir + b.pressError
        if (!b.fake && me.move == Move.GATHER) return
        if (me.pressClock >= hold) {
            session.releasePrimary(me, hold)
            b.pressing = false
        }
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
        val gap = me.distanceTo(owner)
        when (b.role) {
            Role.SPACE -> {
                if (wantsHandOff(b, owner, gap, dt)) enter(b, Role.HANDOFF)
                else if (wantsCut(b, owner, dt)) enter(b, Role.CUT)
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
            Role.CUT -> steer(b, MathUtils.clamp(me.pos.x * 0.2f, -0.7f, 0.7f), 2.6f, 0f, 0f, owner)
            Role.HANDOFF -> go(me, owner.pos.x + owner.vel.x * 0.2f - me.pos.x, owner.pos.z + owner.vel.z * 0.2f - me.pos.z)
            Role.SPACE -> {
                // Pequeño vaivén para mantener ocupada a su marca.
                b.wander += dt
                val sway = MathUtils.sin(b.wander * 0.9f + me.index) * 0.35f
                steer(b, SLOT_X[b.slot] * (1f - 0.02f * abs(sway)), SLOT_Z[b.slot] + sway, 0f, 0f, owner)
            }
        }
    }

    private fun enter(b: Brain, role: Role) {
        b.role = role
        b.roleClock = 0f
    }

    private fun mateBusy(me: Player) =
        players.any { it !== me && it.team == me.team && it.active && brains[it.index].role != Role.SPACE && it !== session.controlled }

    /** Corte por la espalda cuando su defensor mira al balón o se ha despegado. */
    private fun wantsCut(b: Brain, owner: Player, dt: Float): Boolean {
        val me = b.me
        if (b.cutCooldown > 0f || session.match.mustClear || me.hoopDistance < 4.5f || owner.hoopDistance < 3.6f || mateBusy(me)) {
            return false
        }
        val guard = players.firstOrNull { it.mark === me && it.active }
        val distracted = guard == null || guard.prone || guard.distanceTo(me) > 2.1f || run {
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
        if (owner === session.controlled) return toward > 1.4f && gap < 3.4f && toward > owner.speed * 0.85f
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
        else if (isHelper(me, owner)) {
            contestShot(b, owner, seen, gap, dt)
            val hx = Court.HOOP_X - owner.pos.x
            val hz = Court.HOOP_Z - owner.pos.z
            steer(b, owner.pos.x + owner.vel.x * 0.15f + hx * 0.4f, owner.pos.z + owner.vel.z * 0.15f + hz * 0.4f, owner.vel.x * 0.5f, owner.vel.z * 0.5f, null)
        } else {
            offBall(b, mark, owner)
        }
    }

    private fun guardBall(b: Brain, owner: Player, seen: Percept, gap: Float, dt: Float) {
        val me = b.me
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val foeHoop = sqrt(hx * hx + hz * hz)
        contestShot(b, owner, seen, gap, dt)
        maybeSteal(b, seen, gap, dt)
        maybeFoul(b, owner, foeHoop, gap, dt)
        // Balón-tú-aro: punto sobre la línea al aro, anticipando con la velocidad percibida.
        val cushion = when {
            session.match.mustClear -> 1.5f
            seen.shielding -> 0.72f
            foeHoop > 7.8f -> 1.7f
            else -> 1.05f
        }
        val along = min(cushion, foeHoop * 0.6f)
        val tx = seen.x + seen.vx * LEAD + hx / max(foeHoop, 0.01f) * along
        val tz = seen.z + seen.vz * LEAD + hz / max(foeHoop, 0.01f) * along
        me.input.body = seen.shielding && gap < 1.4f
        steer(b, tx, tz, seen.vx, seen.vz, null)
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
        if (guard != null && guard.available && guard.hoopDistance < owner.hoopDistance - 0.15f && guard.distanceTo(owner) < 1.9f) return false
        val mine = helpDistance(me, owner)
        if (mine > 4.2f) return false
        return players.none { it !== me && it !== guard && it.team == me.team && it.available && helpDistance(it, owner) < mine }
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
            val bite = 0.30f + 0.45f * b.skill.aggression + 0.25f * closeness - 0.13f * fakes[owner.index]
            b.bitten = chance(bite)
            b.jumpDelay = if (b.bitten) 0.02f + 0.05f * next() else HESITATION
        }
        if (b.jumpDelay >= 0f) {
            b.jumpDelay -= dt
            // Quien dudó solo salta si el tirador está de verdad en el aire.
            if (b.jumpDelay < 0f && (b.bitten || seen.airborne) && gap < 2.1f) jump(b.me)
        }
    }

    private fun maybeSteal(b: Brain, seen: Percept, gap: Float, dt: Float) {
        if (b.stealCooldown > 0f || !seen.exposed || seen.shielding || gap > 1.15f || !b.me.balanced) return
        // Tasa por segundo de bote descuidado delante de sus manos.
        if (chance(1.1f * b.skill.aggression * dt)) {
            session.pressSecondary(b.me)
            b.stealCooldown = 1.8f + 1.4f * next()
        }
    }

    /** Superado en la zona: a veces prefiere parar la entrada con una falta. */
    private fun maybeFoul(b: Brain, owner: Player, foeHoop: Float, gap: Float, dt: Float) {
        val me = b.me
        if (b.foulCooldown > 0f || b.foulHold || me.fouls >= FoulSystem.LIMIT - 1 || !owner.grounded) return
        val beaten = me.hoopDistance > owner.hoopDistance - 0.1f && owner.speed > 2.2f
        if (!beaten || foeHoop > 5f || gap > 1.4f || !chance(1.6f * b.skill.aggression * dt)) return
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
        if (match.phase == Phase.MADE) {
            if (attacking) {
                if (closest(me, ball.pos.x, ball.pos.z)) {
                    steer(b, ball.pos.x + ball.vel.x * 0.25f, ball.pos.z + ball.vel.z * 0.25f, ball.vel.x, ball.vel.z, null)
                } else toSlot(b)
            } else retreat(b)
            return
        }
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
                if (closest(me, Court.HOOP_X, Court.HOOP_Z + 1f)) steer(b, Court.HOOP_X, Court.HOOP_Z + 1.3f, 0f, 0f, null)
                else toSlot(b)
            } else boxOut(b)
            return
        }
        if (session.hustle.available(me) && (session.hustle.leaving() || rivalCloser(me)) && chance(DIVE_RATE * dt)) {
            session.pressPrimary(me)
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
            if (dx * dx + dz * dz < 0.36f && catchTime in 0.18f..0.36f && me.balanced && me.move == Move.NONE) jump(me)
        } else {
            steer(b, ball.pos.x + ball.vel.x * 0.25f, ball.pos.z + ball.vel.z * 0.25f, ball.vel.x, ball.vel.z, null)
        }
    }

    private fun lobRunner(me: Player, thrower: Player, x: Float, z: Float): Boolean {
        val mine = flat(me, x, z)
        if (me !== thrower && (mine > 3.6f || !me.available)) return false
        return players.none { it !== me && it !== session.controlled && it.team == me.team && it.available && flat(it, x, z) < mine }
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

    /** Tras encajar o anotar: a colocarse entre su par y el aro. */
    private fun retreat(b: Brain) {
        val mark = b.me.mark ?: return
        steer(b, mark.pos.x * 0.6f, max(mark.pos.z * 0.6f, Court.HOOP_Z + 1.4f), 0f, 0f, null)
    }

    private fun toSlot(b: Brain) {
        b.role = Role.SPACE
        steer(b, SLOT_X[b.slot], SLOT_Z[b.slot], 0f, 0f, null)
        separate(b.me)
    }

    private fun flat(p: Player, x: Float, z: Float): Float {
        val dx = p.pos.x - x
        val dz = p.pos.z - z
        return sqrt(dx * dx + dz * dz)
    }

    /** Es quien menos tarda de los suyos en llegar, sin contar al jugador del usuario salvo que ya esté encima. */
    private fun closest(me: Player, x: Float, z: Float): Boolean {
        val mine = flat(me, x, z)
        return players.none {
            it !== me && it.team == me.team && it.available &&
                flat(it, x, z) < (if (it === session.controlled) min(mine, 0.9f) else mine)
        }
    }

    private fun rivalCloser(me: Player): Boolean {
        val ball = session.world.ball.pos
        val mine = flat(me, ball.x, ball.z)
        return players.any { it.team != me.team && it.available && flat(it, ball.x, ball.z) < mine }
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
    private fun steer(b: Brain, x: Float, z: Float, vx: Float, vz: Float, spacedFrom: Player?) {
        val me = b.me
        var wx = vx + (x - me.pos.x) * GAIN
        var wz = vz + (z - me.pos.z) * GAIN
        val limit = Player.MAX_SPEED * b.skill.hustle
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

    /** Error de pulso triangular en -1..1. */
    private fun spread() = next() - next()

    companion object {
        /** Puestos del 3-Out: frontal, alas y esquinas. */
        val SLOT_X = floatArrayOf(0f, -5.3f, 5.3f, -6.85f, 6.85f)
        val SLOT_Z = floatArrayOf(8.9f, 6.5f, 6.5f, 2.3f, 2.3f)
        private const val PLAN_STEPS = 60
        private const val MEMORY = 80
        private const val LEAD = 0.22f
        private const val GAIN = 3.4f
        private const val SPACING = 3.3f
        private const val REPULSION = 1.5f
        private const val JAB_ILLUSION = 3.0f
        private const val HESITATION = 0.20f
        private const val CATCH_HEIGHT = 2.75f
        private const val FAKE_HOLD = 0.10f
        private const val PASS_PERIOD = 0.22f
        private const val CUT_TIME = 1.5f
        private const val DIVE_RATE = 6f
    }
}
