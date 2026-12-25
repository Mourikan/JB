package com.jb.hoops3v3

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.GdxNativesLoader
import com.jb.hoops3v3.animation.AnimationController
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.Clip
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Contest
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.DribbleStyle
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.ShotSolver
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import com.jb.hoops3v3.physics.ScoreDetector
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Ritmo, bote, cuerpo, punteo y carrera medidos sobre el motor real. */
class SpecTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        GdxNativesLoader.load()
        contestedShots()
        contestLevels()
        rebounds()
        pace()
        bounces()
        feints()
        wall()
        shield()
        running()
    }

    private fun live(seed: Int, user: Boolean = false): GameSession {
        val session = GameSession(MatchConfig(target = 999, userControlled = user, seed = seed))
        while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) {
            session.controlled?.let { if (session.match.phase == Phase.INBOUND_CHECK && session.hasBall(it)) session.pressPass(it) }
            session.step(Court.DT)
        }
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) p.place(-6.5f + 2.6f * p.index, 10.6f)
        return session
    }

    private fun solo(seed: Int, x: Float, z: Float): Pair<GameSession, Player> {
        val session = live(seed, user = true)
        val p = session.players[0]
        p.place(x, z)
        session.handler.give(p)
        session.takeControl(p)
        return session to p
    }

    private class Shot(val scored: Boolean, val swish: Boolean, val through: Boolean)

    private fun fly(x: Float, z: Float, fill: Float, contest: Float, side: Float): Shot {
        val world = PhysicsWorld()
        world.ball.pos.set(x, 2.95f, z)
        ShotSolver().launch(world.ball, fill, contest, side)
        val detector = ScoreDetector()
        var scored = false
        var through = false
        val front = z > Court.BOARD_Z
        for (i in 0 until 1200) {
            world.ball.prevPos.set(world.ball.pos)
            world.step(Court.DT, true)
            val b = world.ball.pos
            if (front && b.z < Court.BOARD_Z - 0.02f && abs(b.x) < Court.BOARD_HALF_WIDTH - 0.05f && b.y in 2.95f..3.9f && world.ball.prevPos.z > Court.BOARD_Z) through = true
            if (detector.step(world.ball.prevPos, b)) scored = true
            if (world.floorHits > 0) break
        }
        return Shot(scored, scored && world.hoopHits == 0, through)
    }

    private fun contestedShots() {
        var open = 0
        var warm = 0
        var smothered = 0
        var green = 0
        var through = 0
        val steps = 20
        for (i in 0 until steps) {
            val a = 0.28f + 2.58f * ((i * 7) % steps) / (steps - 1f)
            val d = 2.6f + 4.9f * i / (steps - 1f)
            val x = MathUtils.cos(a) * d
            val z = Court.HOOP_Z + MathUtils.sin(a) * d
            // Toda la franja verde de ABIERTO, no solo su centro.
            val sweet = fly(x, z, MathUtils.lerp(0.872f, 0.988f, i / (steps - 1f)), 0.05f, 1f)
            if (sweet.swish) open++
            if (fly(x, z, 0.835f, 0f, 1f).scored) warm++
            val side = if (i % 2 == 0) 1f else -1f
            // Pulso imperfecto alrededor de la franja: 0.80 a 1.06 sin tocar el verde.
            val off = if (i % 2 == 0) 0.945f - 0.0075f * i else 0.99f + 0.0035f * i
            val hard = fly(x, z, off, 0.95f, side)
            if (hard.scored) smothered++
            if (hard.through || sweet.through) through++
            if (fly(x, z, ShotSolver.SWEET, 1f, side).scored) green++
        }
        println("Balística y punteo: ABIERTO perfecto $open/20 limpios, ABIERTO rozando el verde $warm/20, OBSTACULIZADO imperfecto $smothered/20, OBSTACULIZADO clavado $green/20, tablero atravesado $through")
        verify(open == steps) { "Solo $open/20 perfectos abiertos entran limpios" }
        verify(green == steps) { "Solo $green/20 clavados con la mano en la cara" }
        verify(smothered in 1..8) { "$smothered/20 obstaculizados imperfectos: ni bajo ni realista" }
        verify(warm > smothered) { "El tirador solo no tiene más margen que el tapado" }
        verify(through == 0) { "$through tiros atraviesan el tablero" }
    }

    /** Punteo según sitio, distancia y manos con el tiro cargado de verdad. */
    private fun contestLevels() {
        fun level(gap: Float, behind: Boolean = false, beaten: Boolean = false, hands: Boolean = false): Float {
            val (session, p) = solo(31, 0f, 6.5f)
            val foe = session.players[3]
            session.pressPrimary(p)
            repeat(70) {
                foe.place(0f, p.pos.z + if (behind) gap else -gap)
                foe.yaw = if (behind) MathUtils.PI else 0f
                if (beaten) foe.beaten = 1f
                if (!hands) foe.slip = if (beaten) 0.2f else 0f
                session.contest.step(Court.DT)
                p.step(Court.DT, true, false, foe, session.world.ball.pos, false)
            }
            return session.contest.level(p)
        }
        val tight = level(0.85f)
        val middle = level(1.7f)
        val far = level(2.4f)
        val back = level(0.85f, behind = true)
        val lost = level(0.85f, beaten = true)
        println("Punteo: a 0.85 m %.2f, a 1.7 m %.2f, a 2.4 m %.2f, por detrás %.2f, vencido %.2f".format(tight, middle, far, back, lost))
        verify(Contest.of(tight) == Contest.SMOTHERED && Contest.of(middle) == Contest.CONTESTED && far < 0.01f) { "Punteo por distancia: $tight $middle $far" }
        verify(back < 0.20f && lost < 0.20f) { "Un defensor detrás o vencido puntea: $back $lost" }
    }

    /** Tiros casi iguales contra hierro, cristal y suelo: ningún rebote repite al anterior y el giro cambia de verdad. */
    private fun rebounds() {
        val exits = ArrayList<Vector3>()
        var spins = 0
        for (i in 0 until 24) {
            val world = PhysicsWorld()
            val side = i % 3
            world.ball.pos.set(if (side == 0) 0.02f * i - 0.2f else 0.22f + 0.002f * i, 4f, if (side == 2) Court.BOARD_Z + 0.5f else Court.HOOP_Z + 0.24f - 0.001f * i)
            world.ball.vel.set(0f, -1f, if (side == 2) -5f else 0f)
            world.ball.omega.set(-10f, 0f, 0f)
            var hits = 0
            for (k in 0 until 700) {
                world.step(Court.DT, true)
                if (world.hoopHits + world.floorHits > hits) hits = world.hoopHits + world.floorHits
                if (hits >= 2) break
            }
            if (world.ball.omega.dst(-10f, 0f, 0f) > 1f) spins++
            exits.add(Vector3(world.ball.vel))
        }
        var clones = 0
        for (i in exits.indices) for (j in 0 until i) if (exits[i].dst(exits[j]) < 0.002f) clones++
        println("Rebotes: 24 contra aro, cristal y suelo, $clones clonados, el giro se transfiere en $spins")
        verify(clones == 0 && spins == 24) { "Rebotes clonados $clones, giros vivos $spins/24" }
    }

    private fun pace() {
        fun top(ball: Boolean, body: Boolean, stick: Float): Float {
            val (session, p) = solo(41, -5f, 9.4f)
            if (!ball) session.dropBall(p) else session.handler.enterHand()
            p.input.body = body
            var best = 0f
            repeat(420) {
                p.input.moveX = stick
                p.input.moveZ = 0f
                p.input.body = body
                if (!ball) session.world.ball.pos.set(6.5f, 0.12f, 3f)
                session.step(Court.DT, brains = false)
                if (session.match.phase == Phase.LIVE_PLAY && abs(p.pos.x) < 6f) best = max(best, p.speed)
            }
            return best
        }
        val sprint = top(ball = false, body = false, stick = 1f)
        val cruise = top(ball = true, body = false, stick = 1f)
        val stance = top(ball = false, body = true, stick = 1f)
        println("Velocidades: sprint %.2f, botando %.2f, marcando %.2f, trote %.2f, primer paso %.2f m/s".format(sprint, cruise, stance, Player.JOG_SPEED, Player.FIRST_STEP_SPEED))
        verify(abs(sprint - 4.05f) < 0.1f && abs(cruise - 3.30f) < 0.1f && abs(stance - 2.95f) < 0.1f) { "Velocidades: $sprint $cruise $stance" }
        for (d in Dribble.entries) verify(d.time >= 0.48f) { "${d.name} dura ${d.time}" }
    }

    /** Altura de cada cresta y segundos entre botes de un estilo. */
    private fun bounces() {
        for ((style, low, high) in listOf(Triple(DribbleStyle.SIZE_UP, 0.93f, 1.17f), Triple(DribbleStyle.CRUISE, 0.79f, 0.91f), Triple(DribbleStyle.LOW, 0.56f, 0.70f), Triple(DribbleStyle.PROTECT, 0.55f, 0.70f))) {
            val (session, p) = solo(52, 0f, 9.7f)
            session.handler.enterHand()
            val crests = ArrayList<Float>()
            val beats = ArrayList<Float>()
            var crest = 0f
            var last = -1f
            var hits = session.world.floorHits
            var clock = 0f
            var fastest = 0f
            var phase = 0f
            repeat(240 * 20) {
                val foe = session.players[3]
                p.input.body = style == DribbleStyle.PROTECT
                when (style) {
                    DribbleStyle.CRUISE -> { foe.place(-6.9f, 1.6f); phase -= Court.DT * 2.2f; p.input.moveX = MathUtils.cos(phase); p.input.moveZ = MathUtils.sin(phase) }
                    DribbleStyle.LOW -> { phase -= Court.DT * 2.2f; p.input.moveX = MathUtils.cos(phase); p.input.moveZ = MathUtils.sin(phase); foe.place(p.pos.x + p.input.moveX * 1.35f, p.pos.z + p.input.moveZ * 1.35f); foe.pos.y = 0f }
                    else -> { p.input.moveX = 0f; p.input.moveZ = 0f }
                }
                if (style == DribbleStyle.LOW) foe.lockLost = 1f
                session.match.renewClock()
                session.step(Court.DT, brains = false)
                clock += Court.DT
                if (!session.hasBall(p)) return@repeat
                val ball = session.world.ball
                crest = max(crest, ball.pos.y)
                fastest = min(fastest, ball.vel.y)
                if (session.world.floorHits != hits) {
                    hits = session.world.floorHits
                    if (last >= 0f && session.handler.style == style) {
                        beats.add(clock - last)
                        crests.add(crest)
                    }
                    last = clock
                    crest = 0f
                }
            }
            crests.removeFirstOrNull()
            beats.removeFirstOrNull()
            println("Bote ${style.name}: ${beats.size} botes, altura %.2f-%.2f m (desv. %.3f), compás %.2f-%.2f s (desv. %.3f), bajada %.1f m/s".format(
                crests.minOrNull() ?: 0f, crests.maxOrNull() ?: 0f, deviation(crests), beats.minOrNull() ?: 0f, beats.maxOrNull() ?: 0f, deviation(beats), fastest))
            verify(crests.size > 12) { "${style.name}: solo ${crests.size} botes" }
            verify(crests.all { it in low..high }) { "${style.name}: alturas ${crests.minOrNull()}-${crests.maxOrNull()}" }
            verify(deviation(crests) > 0.005f && deviation(beats) > 0.004f) { "${style.name}: botes clonados" }
        }
    }

    private fun deviation(v: List<Float>): Float {
        if (v.isEmpty()) return 0f
        val mean = v.average().toFloat()
        return sqrt(v.map { (it - mean) * (it - mean) }.average()).toFloat()
    }

    /** Cada cambio de mano toca el suelo una vez y acaba en la mano contraria; ningún salto del balón entre pasos. */
    private fun feints() {
        val line = StringBuilder()
        for (d in listOf(Dribble.CROSSOVER_FRONT, Dribble.BETWEEN_THE_LEGS, Dribble.BEHIND_THE_BACK, Dribble.SHAMMGOD)) for (wait in 0 until 12) {
            val (session, p) = solo(60 + wait, 0f, 7.5f)
            session.handler.enterHand()
            repeat(60 + 13 * wait) { session.step(Court.DT) }
            val side = p.handSide
            p.beginDribble(d, p.right.x * -side, p.right.z * -side)
            session.handler.cross()
            var hits = 0
            var floor = 9f
            var jump = 0f
            val before = Vector3(session.world.ball.pos)
            var last = session.world.floorHits
            var time = 0f
            var where = 0f
            while (p.move == Move.CROSSOVER && time < 1f) {
                session.step(Court.DT)
                time += Court.DT
                val b = session.world.ball.pos
                if (session.handler.state == BallState.CROSS && p.feint > 0.26f) {
                    if (b.y < floor) {
                        floor = b.y
                        where = (b.x - p.pos.x) * p.forward.x + (b.z - p.pos.z) * p.forward.z
                    }
                    if (session.world.floorHits != last) hits++
                }
                last = session.world.floorHits
                jump = max(jump, b.dst(before))
                before.set(b)
            }
            val end = (session.world.ball.pos.x - p.pos.x) * p.right.x + (session.world.ball.pos.z - p.pos.z) * p.right.z
            if (wait == 0) line.append("${d.name} %.2f s, suelo a %.2f m del frente; ".format(time, where))
            verify(hits == 1 && floor < Court.R_BALL + 0.02f) { "${d.name}: $hits toques de suelo, mínimo $floor" }
            verify(end * -side > 0.1f) { "${d.name}: el balón no cambia de lado ($end)" }
            verify(abs(time - d.time) < 0.02f) { "${d.name} dura $time s" }
            verify(jump < 0.075f) { "${d.name}: el balón salta $jump m en un paso" }
        }
        println("Fintas en V: $line")
    }

    /** Atacante a la carrera contra un defensor plantado, comparado con el carril libre. */
    private fun wall() {
        fun charge(guarded: Boolean, user: Boolean, offset: Float = 0f): FloatArray {
            val session = live(77, user = true)
            val me = session.players[0]
            val foe = session.players[3]
            val attacker = if (user) foe else me
            val defender = if (user) me else foe
            session.takeControl(me)
            attacker.place(0f, 9f)
            session.match.onSecured(attacker)
            session.handler.give(attacker)
            session.handler.enterHand()
            if (guarded) defender.place(offset, 6.6f) else defender.place(-6.5f, 10.4f)
            var worst = 9f
            var best = 0f
            var overlap = 9f
            var falls = 0
            var travel = 0f
            var start = -1f
            for (i in 0 until 300) {
                attacker.input.body = false
                attacker.input.moveX = 0f
                attacker.input.moveZ = -1f
                defender.input.moveX = 0f
                defender.input.moveZ = 0f
                if (user) defender.input.body = true
                if (guarded) defender.yaw = 0f
                session.step(Court.DT, brains = false)
                if (attacker.move == Move.FALLEN || defender.move == Move.FALLEN) falls++
                val v = -attacker.vel.z
                if (guarded) {
                    overlap = min(overlap, attacker.distanceTo(defender))
                    if (start < 0f && attacker.distanceTo(defender) < 0.95f) start = i * Court.DT
                    if (start >= 0f && i * Court.DT in start + 0.15f..start + 0.65f) {
                        travel += max(v, 0f) * Court.DT
                    }
                }
                best = max(best, v)
                worst = min(worst, v)
            }
            // Rodearlo: con el stick en diagonal se despega.
            var free = 0f
            if (guarded) {
                val from = attacker.pos.x
                for (i in 0 until 240) {
                    attacker.input.moveX = 1f
                    attacker.input.moveZ = -0.2f
                    defender.input.moveX = 0f
                    defender.input.moveZ = 0f
                    if (user) defender.input.body = true
                    session.step(Court.DT, brains = false)
                }
                free = attacker.pos.x - from
            }
            return floatArrayOf(best, travel / 0.5f, overlap, falls.toFloat(), free, session.bodies.bumps.toFloat())
        }
        val open = charge(guarded = false, user = false)
        for ((name, user) in listOf("IA" to false, "usuario con MARCA" to true)) for (offset in floatArrayOf(0f, 0.25f)) {
            val r = charge(guarded = true, user = user, offset = offset)
            val cut = 100f * (1f - r[1] / open[0])
            println("Muro (%s, desvío %.2f): penetración %.2f -> %.2f m/s (-%.0f %%), distancia mínima %.2f m, %.0f choques, sale %.2f m al lado".format(name, offset, open[0], r[1], cut, r[2], r[5], r[4]))
            verify(cut in 55f..75f) { "El muro ($name) reduce el $cut %" }
            verify(r[2] > 0.5f) { "Los cuerpos se atraviesan: ${r[2]} m" }
            verify(r[3] == 0f) { "Caída falsa contra el muro" }
            verify(r[4] > 0.8f) { "Atascado contra el muro: ${r[4]} m" }
            verify(r[5] >= 1f) { "Sin BUMP_ABSORB" }
        }
    }

    /** Presión de costado: el balón pasa a la mano lejana y el manotazo no lo encuentra. */
    private fun shield() {
        var protectedTime = 0f
        var far = 0f
        var total = 0f
        for (side in -1..1 step 2) {
            val (session, p) = solo(88 + side, 0f, 9.2f)
            session.handler.enterHand()
            p.handSide = side.toFloat()
            val foe = session.players[3]
            for (i in 0 until 300) {
                p.input.moveX = 0f
                p.input.moveZ = -0.5f
                foe.place(p.pos.x - side * 0.95f, p.pos.z)
                foe.yaw = atan2(p.pos.x - foe.pos.x, p.pos.z - foe.pos.z)
                session.step(Court.DT, brains = false)
                if (i < 120 || !session.hasBall(p)) continue
                total += Court.DT
                if (p.shield) protectedTime += Court.DT
                val b = session.world.ball.pos
                if ((b.x - p.pos.x) * (foe.pos.x - p.pos.x) + (b.z - p.pos.z) * (foe.pos.z - p.pos.z) < 0f) far += Court.DT
            }
        }
        println("Escudo de costado: protegido %.0f %% del tiempo, balón en el lado lejano %.0f %%".format(100f * protectedTime / total, 100f * far / total))
        verify(protectedTime > 0.8f * total && far > 0.8f * total) { "No protege: $protectedTime / $far de $total" }
    }

    /** Carrera en línea recta: rodilla, tronco, codos, cadera y zancada con el cuerpo animado. */
    private fun running() {
        for ((name, stick, speed, knee, lean) in listOf(Gait("trote", Player.JOG_SPEED / Player.MAX_SPEED, 2.55f, 42f, 10f), Gait("sprint", 1f, 4.05f, 62f, 18f))) {
            val (session, p) = solo(95, 0f, 10.6f)
            session.dropBall(p)
            for (q in session.players) if (q !== p) q.place(-6.9f, 1.6f + q.index * 1.1f)
            val body = AnimationController(BodyShape(0.19f, 0.10f))
            val a = Vector3()
            val b = Vector3()
            val c = Vector3()
            val at = Vector3()
            var raised = 0f
            var low = 9f
            var high = 0f
            var tilt = 0f
            var roll = 0f
            var elbow = 0f
            var twist = 0f
            var frames = 0
            var steps = 0
            var travelled = 0f
            var measured = 0f
            var ahead = true
            var sole = 9f
            for (i in 0 until 230) {
                // Carrera infinita: cada paso devuelve al jugador al mismo sitio sin que el cuerpo lo note.
                p.input.moveX = 0f
                p.input.moveZ = -stick
                repeat(4) {
                    session.world.ball.pos.set(0f, 0.12f, 2f)
                    session.world.ball.vel.setZero()
                    p.pos.z = 6f
                    session.step(Court.DT, brains = false)
                    at.add(0f, 0f, p.vel.z * Court.DT)
                }
                body.update(1f / 60f, session, p, at, session.world.ball.pos)
                if (i < 90) continue
                frames++
                travelled += p.speed / 60f
                val s = body.skeleton
                val pelvis = s[Bone.PELVIS].`val`
                low = min(low, pelvis[13])
                high = max(high, pelvis[13])
                val chest = s[Bone.CHEST].`val`
                tilt += atan2(chest[4] * p.forward.x + chest[6] * p.forward.z, chest[5]) * MathUtils.radiansToDegrees
                roll = max(roll, abs(atan2(chest[4] * p.right.x + chest[6] * p.right.z, chest[5]) * MathUtils.radiansToDegrees))
                twist = max(twist, abs(atan2(chest[8] * p.right.x + chest[10] * p.right.z, chest[8] * p.forward.x + chest[10] * p.forward.z) * MathUtils.radiansToDegrees))
                for (side in 0..1) {
                    s.joint(Bone.THIGHS[side], a)
                    s.joint(Bone.SHINS[side], b)
                    val front = (b.x - a.x) * p.forward.x + (b.z - a.z) * p.forward.z
                    raised = max(raised, atan2(front, a.y - b.y) * MathUtils.radiansToDegrees)
                    s.joint(Bone.UPPER_ARMS[side], a)
                    s.joint(Bone.FOREARMS[side], b)
                    s.joint(Bone.HANDS[side], c)
                    a.sub(b).nor()
                    c.sub(b).nor()
                    elbow += acos(MathUtils.clamp(a.dot(c), -1f, 1f)) * MathUtils.radiansToDegrees / 2f
                    sole = min(sole, a.set(0f, -0.078f, 0.19f).mul(s[Bone.FEET[side]]).y)
                }
                s.joint(Bone.FEET[1], a)
                s.joint(Bone.FEET[0], b)
                val lead = (a.x - b.x) * p.forward.x + (a.z - b.z) * p.forward.z > 0f
                if (lead && !ahead) {
                    if (steps++ == 0) travelled = 0f else measured = travelled
                }
                ahead = lead
            }
            val stride = measured / max(steps - 1, 1)
            println("Carrera $name (${body.lower}): %.2f m/s, zancada %.2f m, rodilla %.0f°, tronco %.1f°, codos %.0f°, hombros ±%.0f°, lateral ±%.1f°, cadera ±%.3f m, suela %.3f".format(
                p.speed, stride, raised, tilt / frames, elbow / frames, twist, roll, (high - low) / 2f, sole))
            verify(abs(p.speed - speed) < 0.12f) { "$name a ${p.speed} m/s" }
            verify(abs(stride - AnimationController.strideLength(speed)) < 0.08f) { "$name: zancada de $stride m" }
            verify(raised <= knee + 2f && raised > knee * 0.6f) { "$name: rodilla a $raised°" }
            verify(abs(tilt / frames - lean) < 2.5f) { "$name: tronco a ${tilt / frames}°" }
            verify(abs(elbow / frames - 85f) < 12f) { "$name: codos a ${elbow / frames}°" }
            verify(twist < 13f && roll < 4f) { "$name: hombros $twist°, lateral $roll°" }
            verify((high - low) / 2f <= 0.037f) { "$name: cadera ±${(high - low) / 2f} m" }
            verify(sole > -0.02f) { "$name: pie bajo el suelo $sole" }
        }
        verify(Clip.entries.size == 65) { "Clips ${Clip.entries.size}" }
    }

    private data class Gait(val name: String, val stick: Float, val speed: Float, val knee: Float, val lean: Float)

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            SpecTest(failures).run()
            failures.take(40).forEach { println("FALLO: $it") }
            println(if (failures.isEmpty()) "ESPECIFICACIÓN SUPERADA" else "${failures.size} FALLOS")
        }
    }
}
