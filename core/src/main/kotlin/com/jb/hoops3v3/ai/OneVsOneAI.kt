package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Rival 1v1. Solo escribe intenciones (stick, CUERPO, pulsaciones) sobre su [Player]: comparte aceleración,
 * inercia, alcance y motor de tiro con el humano. Ve al oponente con [LATENCY] segundos de retraso.
 */
class OneVsOneAI(
    private val session: GameSession,
    private val me: Player,
    private val foe: Player,
    seed: Int,
    private val aggression: Float = 0.6f
) {
    private enum class Plan { READ, DRIVE, PULL_UP, POST }

    /** Lo que la IA percibe del oponente en un instante. */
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

    private val memory = Array(MEMORY) { Percept() }
    private var head = 0
    private var filled = 0
    private lateinit var seen: Percept

    private var random = if (seed == 0) 1 else seed
    private var clock = 0f

    // Pulsación de TIRO en curso.
    private var pressPlan = -1f
    private var pressClock = 0f

    // Ataque.
    private var plan = Plan.READ
    private var planClock = 0f
    private var planLimit = 0.6f
    private var driveSide = 1f
    private var jabPending = false
    private var clutchDecided = false
    private var lobChecked = false
    private var oopTicks = 0

    // Defensa.
    private var cueHandled = false
    private var jumpDelay = -1f
    private var bitten = false
    private var stealCooldown = 1f
    private var foeFakes = 0f
    private var foeJumps = 0f
    private var foeWasAirborne = false
    private var foeWasFaking = false

    fun reset() {
        filled = 0
        pressPlan = -1f
        jumpDelay = -1f
        cueHandled = false
        choose(Plan.READ)
    }

    fun step(dt: Float) {
        clock += dt
        observe()
        val phase = session.match.phase
        if (phase == Phase.CHECK || phase == Phase.OVER) {
            me.input.clear()
            pressPlan = -1f
            return
        }
        learn(dt)
        stepPress(dt)
        stealCooldown -= dt
        me.input.body = false
        when (session.handler.owner) {
            me -> attack(dt)
            foe -> defend(dt)
            else -> chase()
        }
    }

    // ---------------------------------------------------------------- percepción

    private fun observe() {
        val now = memory[head]
        now.x = foe.pos.x
        now.z = foe.pos.z
        now.vx = foe.vel.x
        now.vz = foe.vel.z
        if (foe.move == Move.JAB) {
            // El jab vende un arranque que no existe.
            now.vx += foe.right.x * foe.jabSide * JAB_ILLUSION
            now.vz += foe.right.z * foe.jabSide * JAB_ILLUSION
        }
        now.raising = foe.move == Move.CLUTCH || foe.move == Move.GATHER || foe.move == Move.PUMP_FAKE || foe.move == Move.JUMP_SHOT || foe.move == Move.DUNK
        now.airborne = !foe.grounded
        now.exposed = session.handler.owner === foe && session.handler.exposed
        now.shielding = foe.input.body
        if (filled < MEMORY) filled++
        seen = memory[(head - minOf(filled - 1, LATENCY_STEPS) + MEMORY) % MEMORY]
        head = (head + 1) % MEMORY
    }

    /** Memoria a medio plazo de las costumbres del oponente. */
    private fun learn(dt: Float) {
        foeFakes = max(0f, foeFakes - 0.05f * dt)
        foeJumps = max(0f, foeJumps - 0.05f * dt)
        val faking = foe.move == Move.PUMP_FAKE
        if (faking && !foeWasFaking) foeFakes = minOf(foeFakes + 1f, 3f)
        foeWasFaking = faking
        val jumping = foe.move == Move.BLOCK && !foe.grounded
        if (jumping && !foeWasAirborne && session.hasBall(me)) foeJumps = minOf(foeJumps + 1f, 3f)
        foeWasAirborne = jumping
    }

    // ---------------------------------------------------------------- ataque

    private fun attack(dt: Float) {
        planClock += dt
        if (!me.grounded) {
            airborne()
            return
        }
        clutchDecided = false
        if (me.move == Move.GATHER || me.move == Move.PUMP_FAKE || me.move == Move.LOB) return
        val d = me.hoopDistance
        val hoopX = (Court.HOOP_X - me.pos.x) / max(d, 0.01f)
        val hoopZ = (Court.HOOP_Z - me.pos.z) / max(d, 0.01f)
        val fx = seen.x - me.pos.x
        val fz = seen.z - me.pos.z
        val gap = sqrt(fx * fx + fz * fz)
        val inFront = (fx * hoopX + fz * hoopZ) / max(gap, 0.01f)
        val guarded = gap < 1.5f && inFront > 0.45f

        if (session.match.mustClear) {
            clearBall(gap)
            return
        }
        if (me.move != Move.NONE) return
        if (session.match.shotClock < 1.9f) {
            stop()
            if (me.speed < 1.2f || session.match.shotClock < 1f) shoot()
            return
        }
        // Rival en el aire: es el momento de tirar o entrar.
        if (seen.airborne && gap < 2.4f && d < 7.6f) {
            if (d < 3.6f && d > 1.2f && plan != Plan.PULL_UP) choose(Plan.DRIVE)
            else if (me.speed < 1.2f) {
                shoot()
                return
            }
        }

        when (plan) {
            Plan.READ -> read(d, gap)
            Plan.DRIVE -> drive(d, gap, guarded, hoopX, hoopZ, fx, fz)
            Plan.PULL_UP -> pullUp(d, gap)
            Plan.POST -> post(d, hoopX, hoopZ)
        }
    }

    /** Taponador encima en pleno salto: a veces rectifica y replanea la suelta. */
    private fun airborne() {
        if (clutchDecided || pressPlan < 0f || !seen.airborne || me.airTime < 0.10f) return
        val dx = seen.x - me.pos.x
        val dz = seen.z - me.pos.z
        if (dx * dx + dz * dz > 1.4f * 1.4f) return
        clutchDecided = true
        if (chance(0.45f) && session.pressClutch(me)) {
            pressPlan = GameSession.TAP_TIME + me.optimalAir + spread() * SHOT_SPREAD
        }
    }

    /** Salida del arco: hacia fuera, esquivando al defensor y protegiendo si aprieta. */
    private fun clearBall(gap: Float) {
        val ox = me.pos.x - Court.HOOP_X
        val oz = max(me.pos.z - Court.HOOP_Z, 1.2f)
        val length = sqrt(ox * ox + oz * oz)
        val fx = seen.x - me.pos.x
        val fz = seen.z - me.pos.z
        val blocked = gap < 1.3f && (fx * ox + fz * oz) > 0.5f * gap * length
        var x = ox / length
        var z = oz / length
        if (blocked) {
            val side = if (fx * -z + fz * x > 0f) -1f else 1f
            x += -z * side * 1.3f
            z += ox / length * side * 1.3f
        }
        me.input.body = blocked && gap < 0.85f && me.hasDribbled && clock % 1.6f < 0.7f
        go(x, z)
        choose(Plan.READ)
    }

    private fun read(d: Float, gap: Float) {
        stop()
        if (!me.hasDribbled && jabPending && planClock > planLimit * 0.4f) {
            jabPending = false
            session.pressSecondary(me)
            return
        }
        if (planClock < planLimit) return
        val range = d < 7.7f
        if (range && gap > 1.7f && me.speed < 1f && chance(if (gap > 2.3f) 0.9f else 0.6f)) {
            shoot()
        } else if (range && gap < 1.4f && chance(0.15f + 0.2f * foeJumps)) {
            pumpFake()
        } else if (d < 4.2f && gap < 1.3f && chance(0.4f)) {
            choose(Plan.POST)
        } else {
            driveSide = if (chance(0.5f)) 1f else -1f
            choose(Plan.DRIVE)
        }
    }

    private fun drive(d: Float, gap: Float, guarded: Boolean, hoopX: Float, hoopZ: Float, fx: Float, fz: Float) {
        // Entrada: con carril abierto y ritmo, busca la clavada.
        val lane = !guarded || gap > 1.25f
        if (!lobChecked && session.aerial.canLob(me)) {
            // Carril limpio: de vez en cuando se la pasa a sí misma por el tablero.
            lobChecked = true
            if (chance(0.16f)) {
                session.pressLob(me)
                return
            }
        }
        if (d in 1.2f..3.1f && lane && me.drivingToHoop()) {
            press(GameSession.TAP_TIME + Player.DUNK_APEX_TIME + spread() * DUNK_SPREAD)
            return
        }
        if (d < 1.7f) {
            if (gap < 1.2f && chance(0.35f + 0.15f * foeJumps)) pumpFake() else choose(Plan.PULL_UP)
            return
        }
        if (guarded && gap < 1.25f && me.feintCooldown <= 0f && planClock > 0.35f) {
            val roll = next()
            when {
                roll < 0.42f -> {
                    // Crossover hacia la mano contraria: ataca el lado al que cambia.
                    session.pressSecondary(me)
                    driveSide = if (me.burst.x * -hoopZ + me.burst.z * hoopX >= 0f) 1f else -1f
                    planClock = 0f
                }
                roll < 0.62f && d > 3f && me.hasDribbled -> {
                    me.input.moveX = -hoopX
                    me.input.moveZ = -hoopZ
                    session.pressSecondary(me)
                    choose(Plan.PULL_UP)
                    return
                }
                roll < 0.80f && d < 4.6f -> {
                    choose(Plan.POST)
                    return
                }
                else -> {
                    driveSide = -driveSide
                    planClock = 0f
                }
            }
        }
        if (planClock > 2.4f) {
            choose(Plan.PULL_UP)
            return
        }
        var x = hoopX
        var z = hoopZ
        if (gap < 2.2f && fx * hoopX + fz * hoopZ > 0f) {
            // Rodea al defensor por el lado elegido.
            val bend = MathUtils.clamp(2.4f - gap, 0f, 1.3f)
            x += -hoopZ * driveSide * bend
            z += hoopX * driveSide * bend
        }
        // Nunca por detrás del tablero.
        if (me.pos.z < Court.HOOP_Z + 0.6f && d > 1f) z += 0.9f
        go(x, z)
    }

    private fun pullUp(d: Float, gap: Float) {
        stop()
        if (me.speed > 0.7f && planClock < 0.7f) return
        when {
            d > 7.8f -> choose(Plan.DRIVE)
            gap > 1.45f || chance(0.2f) -> shoot()
            chance(0.35f + 0.2f * foeJumps) -> pumpFake()
            else -> choose(if (d < 4.2f) Plan.POST else Plan.DRIVE)
        }
    }

    private fun post(d: Float, hoopX: Float, hoopZ: Float) {
        me.input.body = true
        go(hoopX, hoopZ)
        if (planClock > planLimit + 0.9f || d < 1.5f) {
            me.input.body = false
            if (chance(0.3f + 0.15f * foeJumps)) pumpFake() else choose(Plan.PULL_UP)
        }
    }

    private fun shoot() = press(GameSession.TAP_TIME + Player.APEX_TIME + spread() * SHOT_SPREAD)

    private fun pumpFake() {
        press(0.10f)
        choose(Plan.READ)
        planLimit = 0.30f + LATENCY
        jabPending = false
    }

    private fun press(hold: Float) {
        if (pressPlan >= 0f || me.shotCooldown > 0f) return
        session.pressPrimary(me)
        if (me.move != Move.GATHER) return
        pressPlan = hold
        pressClock = 0f
    }

    /** Suelta el botón tras mantenerlo lo planeado, igual que un dedo. */
    private fun stepPress(dt: Float) {
        if (pressPlan < 0f) return
        pressClock += dt
        if (pressClock >= pressPlan) {
            session.releasePrimary(me, pressPlan)
            pressPlan = -1f
        }
    }

    private fun choose(next: Plan) {
        plan = next
        planClock = 0f
        lobChecked = false
        planLimit = 0.35f + 0.6f * next()
        jabPending = next == Plan.READ && chance(0.5f)
    }

    // ---------------------------------------------------------------- defensa

    private fun defend(dt: Float) {
        choose(Plan.READ)
        val hx = Court.HOOP_X - seen.x
        val hz = Court.HOOP_Z - seen.z
        val foeHoop = sqrt(hx * hx + hz * hz)
        val dx = seen.x - me.pos.x
        val dz = seen.z - me.pos.z
        val gap = sqrt(dx * dx + dz * dz)

        contestShot(dt, gap)
        maybeSteal(dt, gap)

        // Balón-tú-aro: punto sobre la línea al aro, anticipando con la velocidad percibida.
        val cushion = when {
            session.match.mustClear -> 1.5f
            seen.shielding -> 0.72f
            foeHoop > 7.8f -> 1.7f
            else -> 1.05f
        }
        val along = minOf(cushion, foeHoop * 0.6f)
        val tx = seen.x + seen.vx * LEAD + hx / max(foeHoop, 0.01f) * along
        val tz = seen.z + seen.vz * LEAD + hz / max(foeHoop, 0.01f) * along
        me.input.body = seen.shielding && gap < 1.4f
        steer(tx, tz, seen.vx, seen.vz)
    }

    private fun contestShot(dt: Float, gap: Float) {
        if (!seen.raising) {
            cueHandled = false
        } else if (!cueHandled && gap < 1.9f) {
            // El gesto de finta y el de tiro son idénticos: decide una vez, a ciegas.
            cueHandled = true
            val closeness = MathUtils.clamp((1.9f - gap) / 0.9f, 0f, 1f)
            val bite = 0.30f + 0.45f * aggression + 0.25f * closeness - 0.13f * foeFakes
            bitten = chance(bite)
            jumpDelay = if (bitten) 0.02f + 0.05f * next() else HESITATION
        }
        if (jumpDelay >= 0f) {
            jumpDelay -= dt
            if (jumpDelay < 0f) {
                // Quien dudó solo salta si el tirador está de verdad en el aire.
                if ((bitten || seen.airborne) && gap < 2.1f) session.pressPrimary(me)
            }
        }
    }

    private fun maybeSteal(dt: Float, gap: Float) {
        if (stealCooldown > 0f || !seen.exposed || seen.shielding || gap > 1.15f || !me.balanced) return
        // Tasa por segundo de bote descuidado delante de sus manos.
        if (chance(1.3f * aggression * dt)) {
            session.pressSecondary(me)
            stealCooldown = 1.6f + 1.4f * next()
        }
    }

    // ---------------------------------------------------------------- balón suelto

    private fun chase() {
        choose(Plan.READ)
        val ball = session.world.ball
        if (!session.match.mayPickUp(me.index)) {
            // Tras encajarle canasta al humano: a defender entre él y el aro.
            steer(seen.x * 0.5f, max(seen.z * 0.5f, Court.HOOP_Z) + 2.0f, 0f, 0f)
            return
        }
        val lob = session.aerial.lob
        if (lob != null && lob.throwerId == me.index) {
            finishLob()
            return
        }
        val catchTime = session.timeToHeight(CATCH_HEIGHT)
        val landX = ball.pos.x + ball.vel.x * catchTime
        val landZ = ball.pos.z + ball.vel.z * catchTime
        val dx = landX - me.pos.x
        val dz = landZ - me.pos.z
        val distance = sqrt(dx * dx + dz * dz)

        if (session.shotLive) {
            // Box-out: cuerpo entre el rival y el aro hasta que toque hierro.
            val hx = Court.HOOP_X - seen.x
            val hz = Court.HOOP_Z - seen.z
            val d = max(sqrt(hx * hx + hz * hz), 0.01f)
            val step = minOf(0.8f, d * 0.5f)
            me.input.body = d < 5f
            steer(seen.x + hx / d * step, max(seen.z + hz / d * step, 2.3f), 0f, 0f)
            return
        }
        if (ball.pos.y > 2.2f || ball.vel.y > 2f) {
            steer(landX, landZ, 0f, 0f)
            // Despega para que el ápice coincida con el balón a la altura de las manos.
            if (distance < 0.6f && catchTime in 0.18f..0.36f && me.balanced && me.move == Move.NONE) {
                session.pressPrimary(me)
            }
        } else {
            steer(ball.pos.x + ball.vel.x * 0.25f, ball.pos.z + ball.vel.z * 0.25f, ball.vel.x, ball.vel.z)
        }
    }

    /** Sigue su propio pase y despega cuando la previsión de alcance cuadra. */
    private fun finishLob() {
        val target = session.aerial.lob!!.targetPoint
        steer(target.x, target.z + 1.3f, 0f, 0f)
        if (++oopTicks % 6 != 0) return
        if (session.aerial.forecast(me) && session.aerial.interceptError < 0.06f) session.pressPrimary(me)
    }

    // ---------------------------------------------------------------- movimiento

    private fun stop() {
        me.input.moveX = 0f
        me.input.moveZ = 0f
    }

    private fun go(x: Float, z: Float) {
        val length = sqrt(x * x + z * z)
        if (length < 1e-4f) {
            stop()
            return
        }
        me.input.moveX = x / length
        me.input.moveZ = z / length
    }

    /** Persigue un punto móvil; la inercia la pone el motor, no la IA. */
    private fun steer(x: Float, z: Float, vx: Float, vz: Float) {
        var wx = vx + (x - me.pos.x) * GAIN
        var wz = vz + (z - me.pos.z) * GAIN
        val length = sqrt(wx * wx + wz * wz)
        if (length > Player.MAX_SPEED) {
            wx *= Player.MAX_SPEED / length
            wz *= Player.MAX_SPEED / length
        }
        me.input.moveX = if (abs(wx) + abs(wz) < 0.15f) 0f else wx / Player.MAX_SPEED
        me.input.moveZ = if (abs(wx) + abs(wz) < 0.15f) 0f else wz / Player.MAX_SPEED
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
        const val LATENCY = 0.16f
        private const val LATENCY_STEPS = 38
        private const val MEMORY = 64
        private const val LEAD = 0.22f
        private const val GAIN = 3.4f
        private const val JAB_ILLUSION = 3.0f
        private const val HESITATION = 0.20f
        private const val CATCH_HEIGHT = 2.75f

        /** Pulso humano: hasta ±85 ms en el tiro, concentrado cerca de cero. */
        private const val SHOT_SPREAD = 0.085f
        private const val DUNK_SPREAD = 0.11f
    }
}
