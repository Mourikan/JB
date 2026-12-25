package com.jb.hoops3v3

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.GdxNativesLoader
import com.jb.hoops3v3.animation.AnimationController
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.Clip
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.LayeredPoseBlender
import com.jb.hoops3v3.animation.Skeleton18
import com.jb.hoops3v3.gameplay.Attributes
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.BodyContactSystem
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.ShotSolver
import com.jb.hoops3v3.physics.Court
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min

class AnimationTest(private val failures: MutableList<String>) {
    private val shape = BodyShape(0.19f, 0.10f)

    /** Peores valores vistos y en qué clip. */
    private class Worst(val name: String, val sign: Float) {
        var value = -Float.MAX_VALUE * sign
        var where = ""
        fun see(v: Float, at: String) {
            if (v * sign > value * sign) {
                value = v
                where = at
            }
        }

        override fun toString() = "$name ${"%.3f".format(value)} ($where)"
    }

    private val turn = Worst("giro/cuadro", 1f)
    private val sole = Worst("suela", -1f)
    private val flex = Worst("flexión", 1f)
    private val back = Worst("hiperextensión", 1f)
    private val gap = Worst("unión", 1f)
    private var broken = 0

    /** Archivo opcional donde volcar las posturas del catálogo. */
    private val sketch = System.getProperty("laminas")?.let { java.io.File(it) }

    /** Comparación de un esqueleto con su cuadro anterior. */
    private inner class Probe(private val skeleton: Skeleton18) {
        private val last = Array(Bone.entries.size) { Quaternion() }
        private val now = Quaternion()
        private val a = Vector3()
        private val b = Vector3()
        private val c = Vector3()
        private var primed = false

        fun forget() {
            primed = false
        }

        fun check(at: String) {
            for (bone in Bone.entries) {
                val m = skeleton[bone]
                if (m.`val`.any { !it.isFinite() }) {
                    broken++
                    return
                }
                m.getRotation(now, true)
                val previous = last[bone.ordinal]
                if (primed) turn.see(2f * acos(min(1f, abs(now.dot(previous)))) * MathUtils.radiansToDegrees, "$at ${bone.name}")
                previous.set(now)
            }
            primed = true
            for (side in 0..1) {
                val foot = skeleton[Bone.FEET[side]]
                for (z in floatArrayOf(-0.092f, 0.19f)) sole.see(a.set(0f, -0.078f, z).mul(foot).y, at)
                joint(Bone.UPPER_ARMS[side], Bone.FOREARMS[side], Bone.HANDS[side], BodyShape.UPPER_ARM, BodyShape.FOREARM, -1f, at)
                joint(Bone.THIGHS[side], Bone.SHINS[side], Bone.FEET[side], BodyShape.THIGH, BodyShape.SHIN, 1f, at)
            }
        }

        private fun joint(upper: Bone, lower: Bone, end: Bone, l1: Float, l2: Float, facing: Float, at: String) {
            skeleton.joint(upper, a)
            skeleton.joint(lower, b)
            skeleton.joint(end, c)
            gap.see(max(abs(a.dst(b) - l1), abs(b.dst(c) - l2)), "$at ${lower.name}")
            val m = skeleton[upper].`val`
            // Hacia dónde se dobla el segmento inferior respecto al frente de la bisagra.
            val x = c.x - b.x
            val y = c.y - b.y
            val z = c.z - b.z
            val along = (x * m[4] + y * m[5] + z * m[6]) / l2
            val hinge = -facing * (x * m[8] + y * m[9] + z * m[10]) / l2
            flex.see(acos(MathUtils.clamp(along, -1f, 1f)) * MathUtils.radiansToDegrees, "$at ${lower.name}")
            back.see(-hinge, "$at ${lower.name}")
        }
    }

    private fun verdict(title: String) {
        println("$title: ${listOf(turn, sole, flex, back, gap).joinToString()}, matrices rotas $broken")
        if (broken > 0) failures.add("$title: $broken cuadros con NaN o infinito")
        if (turn.value > 45f) failures.add("$title: $turn supera 45 grados")
        if (sole.value < -0.02f) failures.add("$title: $sole bajo el suelo")
        if (flex.value > 138.5f || back.value > 0.02f) failures.add("$title: $flex, $back fuera de tope")
        if (gap.value > 0.004f) failures.add("$title: $gap desencajada")
    }

    // ---------------------------------------------------------------- catálogo

    /** Un jugador solo que ejecuta la acción de cada clip con su física real. */
    private inner class Stage {
        val session = GameSession(MatchConfig(target = 999, teamSize = 3, userControlled = false, seed = 7))
        val p: Player = session.players[0]
        private val skeleton = Skeleton18(shape)
        private val rig = ClipRig(skeleton)
        private val blender = LayeredPoseBlender(skeleton, rig)
        val probe = Probe(skeleton)
        private val gaze = Vector3(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)

        fun restart() {
            p.begin(Move.NONE)
            if (!p.grounded) p.abortJump()
            p.place(0f, 5f)
            p.slip = 0f
            p.recovery = 0f
            session.handler.give(p)
            blender.reset(p)
            probe.forget()
        }

        /** Deja al jugador al comienzo de la acción de [clip]. */
        fun cue(clip: Clip) {
            if (!p.grounded) p.abortJump()
            p.input.clear()
            p.slip = 0f
            p.recovery = 0f
            p.begin(Move.NONE)
            val ball = when (clip.number) {
                in 2..2, in 8..29, in 40..44, in 53..53, in 59..60 -> true
                else -> false
            }
            if (ball && !session.hasBall(p)) session.handler.give(p) else if (!ball && session.hasBall(p)) {
                session.releaseBall(p)
                session.world.ball.vel.set(1.2f, 3f, -1f)
            }
            val speed = when (clip) {
                Clip.JOG_OFFBALL, Clip.CATCH_ABSORB, Clip.CLOSEOUT_CONTEST -> Player.JOG_SPEED
                Clip.DEFENSE_STANCE_SLIDE, Clip.PROTECT_BODY_DRIBBLE -> Player.STANCE_SPEED
                Clip.DRIBBLE_CRUISE, Clip.DRIBBLE_LOW_ATTACK, Clip.BUMP_ABSORB, Clip.BEHIND_THE_BACK, Clip.SHAMMGOD -> Player.BALL_SPEED
                Clip.SPRINT_LEAN, Clip.HARD_BRAKE_PLANT, Clip.CUT_EXPLOSIVE -> Player.MAX_SPEED
                else -> 0f
            }
            p.vel.set(if (clip == Clip.DEFENSE_STANCE_SLIDE) speed else 0f, 0f, if (clip == Clip.DEFENSE_STANCE_SLIDE) 0f else -speed)
            fun dribble(d: Dribble) {
                p.beginDribble(d, p.right.x, p.right.z)
                session.handler.cross()
            }
            p.pressClock = 0.1f
            p.bumped = 0f
            when (clip) {
                Clip.DRIBBLE_CRUISE, Clip.DRIBBLE_LOW_ATTACK, Clip.SIZE_UP_BOUNCE, Clip.PROTECT_BODY_DRIBBLE -> session.handler.enterHand()
                Clip.BUMP_ABSORB, Clip.BODY_CHECK_WALL -> {
                    p.bumped = BodyContactSystem.BUMP_TIME
                    p.bumpX = 0.4f
                    p.bumpZ = 0.9f
                    if (ball) session.handler.enterHand()
                }
                Clip.CROSSOVER_KILLER -> dribble(Dribble.CROSSOVER_FRONT)
                Clip.BETWEEN_THE_LEGS -> dribble(Dribble.BETWEEN_THE_LEGS)
                Clip.BEHIND_THE_BACK -> dribble(Dribble.BEHIND_THE_BACK)
                Clip.SHAMMGOD -> dribble(Dribble.SHAMMGOD)
                Clip.SPIN_MOVE_360 -> dribble(Dribble.SPIN_MOVE)
                Clip.HESI_STUTTER -> p.beginDribble(Dribble.HESI_PULL, p.forward.x, p.forward.z)
                Clip.STEP_BACK_SNATCH -> p.beginBurst(Move.STEP_BACK, 0f, 1f)
                Clip.JAB_STEP_FAKE -> p.begin(Move.JAB)
                Clip.PUMP_FAKE_SELL -> p.begin(Move.PUMP_FAKE)
                Clip.JUMPER_CLEAN -> p.jumpToShoot()
                Clip.FADEAWAY_JUMPER -> p.jumpToShoot(0f, 1f)
                Clip.LAYUP_FINGER_ROLL, Clip.LAYUP_REVERSE -> p.jumpToLayup()
                Clip.DOUBLE_CLUTCH_JELLY -> {
                    p.jumpToShoot()
                    p.beginClutch(0.4f, 1f)
                }
                Clip.STANDING_HOOK -> p.jumpToHook()
                Clip.DUNK_TOMAHAWK_ONE_HAND, Clip.DUNK_WINDMILL, Clip.DUNK_TWO_HAND_POWER, Clip.ALLEY_OOP_CATCH_SLAM -> p.jumpToDunk()
                Clip.BLOCK_SWAT_ONE_HAND, Clip.BLOCK_PIN_BACKBOARD, Clip.PASS_INTERCEPT_LEAP, Clip.REBOUND_SNATCH_TWO_HAND -> p.jump(Move.BLOCK)
                Clip.STEAL_POKE_LUNGE -> session.steals.start(p)
                Clip.STEAL_WHIFF_RECOIL -> p.recovery = 0.5f
                Clip.ANKLE_BREAKER_STUMBLE -> p.slip = 0.3f
                Clip.STEAL_JOLT -> p.jolted = 0.3f
                Clip.BOX_OUT_SWIM -> p.boxing = 0.3f
                Clip.HUSTLE_DIVE_LAYOUT -> p.dive(0.6f, -1f)
                Clip.HARD_FOUL_WRAP -> p.begin(Move.FOUL)
                Clip.KNOCKDOWN_NATURAL -> p.fall(0.6f, 0.8f, 1.4f)
                Clip.PASS_CHEST_SNAP, Clip.PASS_BOUNCE_LOW -> p.begin(Move.PASS)
                Clip.PASS_OVERHEAD_LOB -> p.begin(Move.LOB)
                Clip.HANDOFF_PITCH -> p.begin(Move.HANDOFF)
                Clip.CHEST_BUMP -> p.hop()
                Clip.PIVOT_PROTECT_HOLD -> p.hasDribbled = true
                else -> Unit
            }
        }

        fun frame(clip: Clip, name: String) {
            repeat(4) {
                val mine = session.hasBall(p)
                p.wishX = 0f
                p.wishZ = if (clip == Clip.HARD_BRAKE_PLANT) 0f else -min(p.speed, 1f)
                p.step(Court.DT, mine, mine && session.handler.dribbling, session.players[3], session.world.ball.pos, !mine)
                session.handler.step(Court.DT, session.players[3])
                session.world.step(Court.DT, session.handler.ballFree)
            }
            rig.session = session
            rig.p = p
            rig.clock += FRAME
            rig.hasBall = session.hasBall(p)
            rig.moveClock = p.moveTime
            rig.follow = if (rig.hasBall) 0f else rig.follow + FRAME
            val ball = session.world.ball
            local(ball.pos.x - p.pos.x, ball.pos.y - p.pos.y, ball.pos.z - p.pos.z, rig.ball)
            local(ball.vel.x, ball.vel.y, ball.vel.z, rig.ballVelocity)
            rig.run = min(p.speed / Player.MAX_SPEED, 1f)
            rig.duty = 0.58f - 0.22f * rig.run
            rig.amplitude = 0.5f * rig.duty * AnimationController.strideLength(p.speed) * min(p.speed / 0.5f, 1f)
            rig.cycle = (rig.cycle + FRAME * p.speed / AnimationController.strideLength(p.speed)) % 1f
            rig.shock = BodyContactSystem.BUMP_TIME - p.bumped
            rig.shockRight = p.bumpX * p.right.x + p.bumpZ * p.right.z
            rig.shockFront = p.bumpX * p.forward.x + p.bumpZ * p.forward.z
            rig.strideRight = if (clip == Clip.DEFENSE_STANCE_SLIDE) 1f else 0f
            rig.strideFront = if (clip == Clip.DEFENSE_STANCE_SLIDE) 0f else 1f
            rig.cutRight = 0.8f
            rig.cutFront = 0.6f
            blender.play(FRAME, clip, clip, p.pos, gaze)
            probe.check(name)
        }

        /** Articulaciones del cuadro en el marco del jugador, para dibujar láminas. */
        fun draw(clip: Clip, frame: Int, file: java.io.File) {
            val v = Vector3()
            val row = StringBuilder("${clip.number}-$clip $frame")
            for (i in 0..Bone.entries.size) {
                if (i < Bone.entries.size) skeleton.joint(Bone.entries[i], v) else v.set(session.world.ball.pos).mulAdd(p.right, rig.load.x).mulAdd(p.forward, rig.load.z).add(0f, rig.load.y, 0f)
                local(v.x - p.pos.x, v.y, v.z - p.pos.z, v)
                row.append(" ${v.x} ${v.y} ${v.z}")
            }
            for (bone in Bone.HANDS + Bone.FEET) {
                v.set(0f, if (bone in Bone.HANDS) 0.17f else -0.06f, if (bone in Bone.HANDS) 0f else 0.19f).mul(skeleton[bone])
                local(v.x - p.pos.x, v.y, v.z - p.pos.z, v)
                row.append(" ${v.x} ${v.y} ${v.z}")
            }
            file.appendText("$row\n")
        }

        private fun local(x: Float, y: Float, z: Float, out: Vector3) {
            out.set(x * p.right.x + z * p.right.z, y, x * p.forward.x + z * p.forward.z)
        }
    }

    /** Los 63 clips enteros y todas las transiciones entre cada par. */
    fun catalogue() {
        GdxNativesLoader.load()
        val numbers = Clip.entries.map { it.number }.toSortedSet()
        if (numbers.toList() != (1..63).toList()) failures.add("El catálogo no tiene los 63 clips: $numbers")
        val stage = Stage()
        for (clip in Clip.entries) {
            stage.restart()
            stage.cue(clip)
            repeat(80) {
                stage.frame(clip, clip.name)
                sketch?.let { file -> stage.draw(clip, it, file) }
            }
        }
        var pairs = 0
        for (from in Clip.entries) for (to in Clip.entries) {
            if (from == to) continue
            val name = "$from>$to"
            stage.restart()
            stage.cue(from)
            repeat(7) { stage.frame(from, name) }
            stage.cue(to)
            repeat(12) { stage.frame(to, name) }
            pairs++
        }
        verdict("Catálogo ${numbers.size} clips (${Clip.entries.size} con variantes), $pairs transiciones")
    }

    // ---------------------------------------------------------------- partidos

    private val used = EnumMap<Clip, Int>(Clip::class.java)
    private val hold = Worst("balón-mano", 1f)
    private val release = Worst("mano en la suelta", 1f)
    private val slide = Worst("pie apoyado m/s", 1f)
    private val misses = HashMap<String, Int>()
    private var slideSum = 0.0
    private var slideCount = 0
    private var off = 0
    private var held = 0
    private var releases = 0

    /** Un partido a 60 cuadros con los seis cuerpos animados y medidos. */
    private inner class Street(val session: GameSession) {
        val bodies = Array(6) { AnimationController(shape) }
        private val probes = Array(6) { Probe(bodies[it].skeleton) }
        private val at = Array(6) { Vector3() }
        private val before = Array(6) { Vector3() }
        private val clips = arrayOfNulls<Clip>(6)
        private val feet = Array(12) { Vector3() }
        private val ankle = Vector3()
        private val ballPos = Vector3()
        private val palm = Vector3()
        private val drawn = Vector3()
        private var holder: Player? = null

        fun frame() {
            session.update(FRAME)
            ballPos.set(session.world.ball.prevPos).lerp(session.world.ball.pos, session.alpha)
            for (p in session.players) {
                val i = p.index
                before[i].set(at[i])
                at[i].set(p.prevPos).lerp(p.pos, session.alpha)
                val body = bodies[i]
                val cuts = body.cuts
                body.update(FRAME, session, p, at[i], ballPos)
                if (body.cuts != cuts) {
                    probes[i].forget()
                    for (side in 0..1) feet[2 * i + side].y = 9f
                }
                val name = "${body.lower}/${body.upper}"
                probes[i].check(name)
                if (body.upper != clips[i]) used.merge(body.upper, 1, Int::plus)
                clips[i] = body.upper
                if (used[body.lower] == null) used[body.lower] = 1
                for (side in 0..1) {
                    body.skeleton.joint(Bone.FEET[side], ankle)
                    val foot = feet[2 * i + side]
                    // Pie plano y a ras de suelo en dos cuadros seguidos: no puede moverse.
                    val flat = ankle.y < 0.0815f && foot.y < 0.0815f
                    if (flat && p.grounded && !p.prone && before[i].dst2(at[i]) < 0.04f) {
                        ankle.y = foot.y
                        val v = ankle.dst(foot) / FRAME
                        slideSum += v
                        slideCount++
                        slide.see(v, name)
                        body.skeleton.joint(Bone.FEET[side], ankle)
                    }
                    foot.set(ankle)
                }
                if (session.hasBall(p) && session.handler.state != BallState.BOUNCE && session.handler.heldClock > 0.25f && ballPos.y - at[i].y > 0.55f) {
                    drawn.set(ballPos).add(body.ballOffset)
                    val d = min(reach(body.skeleton, 0, drawn, palm), reach(body.skeleton, 1, drawn, palm))
                    held++
                    if (d > 0.09f) {
                        off++
                        misses.merge("${session.handler.state} ${p.move} ${if (p.move == Move.NONE) session.handler.style.name else ""}", 1, Int::plus)
                    }
                    hold.see(d, name)
                }
            }
            val owner = session.handler.owner
            val shooter = holder
            if (shooter != null && owner == null && shooter.shooting && session.shotLive && !shooter.grounded) {
                // El balón sale de la mano: distancia entre la palma animada y la trayectoria recién nacida.
                val body = bodies[shooter.index]
                var d = 9f
                // Se rebobina el vuelo hasta un cuadro para dar con el instante exacto de la suelta.
                for (back in 0..4) {
                    drawn.set(ballPos).add(body.ballOffset).mulAdd(session.world.ball.vel, -back * Court.DT)
                    d = min(d, min(reach(body.skeleton, 0, drawn, palm), reach(body.skeleton, 1, drawn, palm)))
                }
                release.see(d, "${body.upper} aire %.2f óptimo %.2f".format(shooter.airTime, shooter.optimalAir))
                releases++
            }
            holder = owner
        }
    }

    /** Partidos de IA contra IA: qué clips salen de verdad y cómo quedan. */
    fun matches(seeds: IntRange, seconds: Float): Set<Clip> {
        GdxNativesLoader.load()
        used.clear()
        for (seed in seeds) {
            val four = Attributes(4, 4, 4, 4)
            val street = Street(GameSession(MatchConfig(target = 21, userControlled = false, hero = four, mates = four, rivals = four, seed = seed * 77 + 1)))
            var t = 0f
            while (t < seconds && street.session.match.phase != Phase.OVER) {
                t += FRAME
                street.frame()
            }
        }
        report("Partidos ${seeds.count()} x ${seconds.toInt()} s")
        return used.keys.toSet()
    }

    private fun report(title: String) {
        verdict(title)
        println("  $hold, fuera de 9 cm ${"%.2f".format(100f * off / max(held, 1))} %; $release en $releases tiros; $slide, media ${"%.3f".format(slideSum / max(slideCount, 1))}")
        println("  manos lejos: $misses de $held")
        println("  clips vistos ${used.size}/${Clip.entries.size}: ${used.entries.joinToString { "${it.key}=${it.value}" }}")
        println("  sin ver: ${Clip.entries.filter { it !in used }}")
        if (off > held * 0.03f) failures.add("$title: el balón se separa de la mano en $off de $held cuadros")
        if (release.value > 0.16f) failures.add("$title: $release fuera de la mano")
    }

    // ---------------------------------------------------------------- jugadas a mano

    /** El usuario provoca cada clip con el stick y los botones reales; la física y las reglas son las del partido. */
    fun scenes(): Set<Clip> {
        GdxNativesLoader.load()
        used.clear()
        val seen = HashSet<Clip>()
        for ((clip, play) in plays) {
            var done = false
            for (attempt in 0 until 6) {
                val session = ready(40 + attempt)
                val street = Street(session)
                val scene = Scene(session, attempt)
                play(scene)
                for (n in 0 until 150) {
                    scene.act(n)
                    street.frame()
                    val body = street.bodies[scene.me.index]
                    if (body.upper == clip || body.lower == clip) done = true
                    if (session.match.phase == Phase.OVER) break
                }
                if (done) break
            }
            if (done) seen.add(clip) else failures.add("$clip no sale con los controles")
        }
        report("Jugadas a mano ${seen.size}/${plays.size}")
        return seen
    }

    /** Veinte tiros perfectos desde veinte sitios con el cuerpo animado: salen de la mano y entran. */
    fun shots() {
        GdxNativesLoader.load()
        var made = 0
        val before = failures.size
        val missed = StringBuilder()
        for (i in 0 until SPOTS) {
            val session = ready(90 + i)
            val street = Street(session)
            val scene = Scene(session, 0)
            val angle = 0.30f + 2.54f * ((i * 7) % SPOTS) / (SPOTS - 1f)
            val distance = 2.4f + 4.9f * i / (SPOTS - 1f)
            scene.start(Court.HOOP_X + kotlin.math.cos(angle) * distance, Court.HOOP_Z + kotlin.math.sin(angle) * distance, true)
            val baskets = session.baskets
            var n = 0
            while (n < 240 && session.baskets == baskets && session.match.phase == Phase.LIVE_PLAY) {
                scene.shoot(n++, 24)
                street.frame()
            }
            if (session.baskets == baskets + 1) made++ else missed.append(" (%.1f, %.1f)".format(angle, distance))
        }
        report("Tiros perfectos con el cuerpo animado $made/$SPOTS")
        if (made != SPOTS) failures.add("Tiros perfectos fallados:$missed")
        if (releases < SPOTS && failures.size == before) failures.add("Solo se midió la mano en $releases de $SPOTS sueltas")
    }

    private fun ready(seed: Int): GameSession {
        val session = GameSession(MatchConfig(target = 999, seed = seed))
        while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) {
            session.controlled?.let { if (session.match.phase == Phase.INBOUND_CHECK && session.hasBall(it)) session.pressPass(it) }
            session.step(Court.DT)
        }
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        for (p in session.players) p.place(-6.5f + 2.6f * p.index, 10.6f)
        return session
    }

    private inner class Scene(val s: GameSession, val attempt: Int) {
        var me: Player = s.players[0]
        val foe: Player = s.players[3]
        var act: (Int) -> Unit = {}

        /** Pone al usuario en juego en ([x], [z]), con o sin balón, corriendo hacia ([vx], [vz]). */
        fun start(x: Float, z: Float, ball: Boolean, vx: Float = 0f, vz: Float = 0f, index: Int = 0, dribbling: Boolean = false) {
            me = s.players[index]
            me.place(x, z)
            me.vel.set(vx, 0f, vz)
            if (vx != 0f || vz != 0f) me.yaw = kotlin.math.atan2(vx, vz)
            if (ball) s.handler.give(me)
            if (dribbling) s.handler.enterHand()
            s.takeControl(me)
        }

        fun stick(x: Float, z: Float) {
            me.input.moveX = x
            me.input.moveZ = z
        }

        /** Hacia el aro desde donde esté. */
        fun drive(power: Float = 1f) {
            val d = max(me.hoopDistance, 0.1f)
            stick((Court.HOOP_X - me.pos.x) / d * power, (Court.HOOP_Z - me.pos.z) / d * power)
        }

        /** Compañeros lejos, o el primero a [near] metros. */
        fun away(near: Float = 0f) {
            if (s.match.phase != Phase.LIVE_PLAY) return
            if (near > 0f) s.players[1].place(me.pos.x + near, me.pos.z + 0.3f) else s.players[1].place(-6.6f, 10.8f)
            s.players[2].place(6.6f, 10.8f)
        }

        fun guard(x: Float, z: Float) = foe.place(x, z)

        /** TIRO pulsado en el cuadro [at] y soltado en la franja verde o a los [held] segundos. */
        fun shoot(n: Int, at: Int, held: Float = -1f) {
            if (n == at) s.pressPrimary(me)
            if (n > at && me.holdTime < 0f && s.hasBall(me)) {
                if (held >= 0f && (n - at) * FRAME >= held) s.releasePrimary(me, held)
                else if (held < 0f && me.shooting) s.releasePrimary(me, me.clockAt(ShotSolver.SWEET))
            }
        }
    }

    /** Cada entrada: lo que haría el pulgar para que salga ese clip. */
    private val plays: Map<Clip, Scene.() -> Unit> = linkedMapOf(
        Clip.TRIPLE_THREAT_STANCE to { start(0f, 7f, true) },
        Clip.SPRINT_LEAN to { start(0f, 9.5f, false, 0f, -2.5f); act = { stick(0f, -1f) } },
        Clip.HARD_BRAKE_PLANT to { start(0f, 9.5f, false); act = { n -> stick(0f, if (n < 40) -1f else 0.6f) } },
        Clip.CUT_EXPLOSIVE to { start(0f, 9.5f, false); act = { n -> if (n < 40) stick(0f, -1f) else stick(1f, 0f) } },
        Clip.SIZE_UP_BOUNCE to { start(0f, 8f, true, dribbling = true) },
        Clip.DRIBBLE_CRUISE to { start(0f, 9.5f, true, dribbling = true); act = { stick(0.6f, -0.3f) } },
        Clip.DRIBBLE_LOW_ATTACK to { start(0.8f, 6.5f, true, dribbling = true); act = { drive() } },
        Clip.PROTECT_BODY_DRIBBLE to { start(0f, 7.5f, true, dribbling = true); act = { n -> stick(0.5f, 0f); if (n in 10..60) guard(me.pos.x, me.pos.z - 1.0f) } },
        Clip.BUMP_ABSORB to { start(0f, 8f, true, dribbling = true); act = { n -> stick(0f, -1f); if (n == 8) guard(0f, me.pos.z - 1.5f) } },
        Clip.BODY_CHECK_WALL to {
            start(0f, 5f, false)
            act = { n -> me.input.body = true; if (n == 10) { foe.place(0f, 6.5f); s.handler.give(foe); s.handler.enterHand() }; if (n in 11..60) { foe.input.moveX = 0f; foe.input.moveZ = -1f; foe.vel.set(0f, 0f, max(-3f, foe.vel.z - 1f)); me.place(0f, me.pos.z); me.yaw = 0f } }
        },
        Clip.CROSSOVER_KILLER to { start(0f, 7.5f, true, dribbling = true); act = { n -> if (n == 30) s.pressSecondary(me) } },
        Clip.BETWEEN_THE_LEGS to {
            start(0f, 7.5f, true, dribbling = true)
            act = { n -> if (n == 20 || n == 65) s.pressSecondary(me) }
        },
        Clip.BEHIND_THE_BACK to {
            start(-2.5f, 7f, true, 3.5f, 0f, dribbling = true)
            act = { n -> stick(1f, 0f); if (n == 14) { guard(me.pos.x + 1.4f, me.pos.z - 0.4f) }; if (n == 15) s.pressSecondary(me) }
        },
        Clip.SHAMMGOD to {
            start(0f, 9f, true, 0f, -3.5f, dribbling = true)
            act = { n -> drive(); if (n == 14) guard(me.pos.x, me.pos.z - 1.8f); if (n == 15) s.pressSecondary(me) }
        },
        Clip.HESI_STUTTER to {
            start(0f, 9f, true, 0f, -3.5f, dribbling = true)
            act = { n -> drive(); if (n == 14) guard(me.pos.x, me.pos.z - 3.2f); if (n == 15) s.pressSecondary(me) }
        },
        Clip.SPIN_MOVE_360 to {
            start(0f, 6.5f, true, 0f, -3f, dribbling = true)
            act = { n -> stick(0.6f, -0.8f); if (n == 9) guard(me.pos.x, me.pos.z - 1.2f); if (n == 10) s.pressSecondary(me) }
        },
        Clip.STEP_BACK_SNATCH to { start(0f, 6.5f, true, dribbling = true); act = { n -> stick(0f, 1f); if (n == 6) s.pressSecondary(me) } },
        Clip.JAB_STEP_FAKE to { start(0f, 7f, true); act = { n -> stick(if (n == 20) 0.6f else 0f, 0f); if (n == 20) s.pressSecondary(me) } },
        Clip.PUMP_FAKE_SELL to { start(0f, 6f, true); act = { n -> shoot(n, 20, 0.06f) } },
        Clip.JUMPER_CLEAN to { start(0f, 6f, true); act = { n -> shoot(n, 20) } },
        Clip.FADEAWAY_JUMPER to { start(1.5f, 5f, true); act = { n -> if (n == 19) guard(1.2f, 4f); if (n > 18) stick(0.3f, 0.9f); shoot(n, 20) } },
        Clip.LAYUP_FINGER_ROLL to { start(3.6f, 4.5f, true, dribbling = true); act = { n -> drive(0.55f); shoot(n, 28 + 4 * attempt) } },
        Clip.LAYUP_REVERSE to { start(4f, 2.2f, true, dribbling = true); act = { n -> stick(-0.8f, -0.1f); shoot(n, 24 + 5 * attempt) } },
        Clip.DOUBLE_CLUTCH_JELLY to { start(0f, 5f, true); act = { n -> shoot(n, 10); if (me.shooting && me.airTime > 0.12f && !me.clutched) s.pressClutch(me) } },
        Clip.STANDING_HOOK to { start(1.2f, 2.6f, true); act = { n -> shoot(n, 20) } },
        Clip.DUNK_TOMAHAWK_ONE_HAND to { start(0.4f, 7f, true, dribbling = true); act = { n -> drive(); if (me.hoopDistance < 1.95f - 0.05f * attempt && !me.shooting && me.move != Move.GATHER) s.pressPrimary(me); shoot(n, -1) } },
        Clip.DUNK_WINDMILL to { start(0.4f, 8f, true, dribbling = true); act = { n -> drive(); if (me.hoopDistance < 2.4f + 0.1f * attempt && !me.shooting && me.move != Move.GATHER) s.pressPrimary(me); shoot(n, -1) } },
        Clip.DUNK_TWO_HAND_POWER to { start(0.4f, 7f, true, index = 2, dribbling = true); act = { n -> drive(); if (me.hoopDistance < 2.2f && !me.shooting && me.move != Move.GATHER) s.pressPrimary(me); shoot(n, -1) } },
        Clip.BLOCK_SWAT_ONE_HAND to { start(0f, 5f, false); act = { n -> if (n == 9) { guard(0f, 7.4f); s.handler.give(foe) }; if (n == 10) s.pressPrimary(me) } },
        Clip.BLOCK_PIN_BACKBOARD to {
            start(1.6f, 5f, false)
            act = { n -> drive(); if (n == 30) { foe.place(-0.6f, 2.6f); s.handler.give(foe); s.pressPrimary(foe) }; if (me.hoopDistance < 1.7f && n > 32) s.pressPrimary(me) }
        },
        Clip.STEAL_POKE_LUNGE to { start(0f, 6f, false); act = { n -> if (n == 10) s.pressSecondary(me) } },
        Clip.STEAL_WHIFF_RECOIL to { start(0f, 6f, false); act = { n -> if (n == 10) s.pressSecondary(me) } },
        Clip.PASS_INTERCEPT_LEAP to {
            start(0f, 6f, false)
            act = { n ->
                if (n == 10) { foe.place(-3f, 6.4f); s.players[4].place(3f, 6.4f); s.handler.give(foe) }
                if (n == 14) s.passTo(foe, s.players[4])
                if (n > 14 && s.passes.active != null && s.handler.owner == null) s.pressPrimary(me)
            }
        },
        Clip.HUSTLE_DIVE_LAYOUT to {
            start(0f, 6f, false)
            act = { n -> if (n == 10) { s.world.ball.pos.set(2.2f, 0.3f, 6f); s.world.ball.vel.set(2f, 0.5f, 0f) }; if (n == 12) s.pressPrimary(me) }
        },
        Clip.HARD_FOUL_WRAP to {
            start(0f, 5f, false)
            act = { n -> if (n == 10) { foe.place(0f, 6.2f); s.handler.give(foe); s.handler.enterHand() }; if (n == 12) s.pressPrimary(me) }
        },
        Clip.BOX_OUT_SEAL to {
            start(0f, 4f, false)
            act = { n -> me.input.body = true; if (n == 5) { guard(0.6f, 4.6f); s.world.ball.pos.set(0f, 4f, 2f); s.world.ball.vel.set(0f, 4f, 0.3f) } }
        },
        Clip.PASS_CHEST_SNAP to { start(0f, 8f, true); act = { n -> if (n == 9) s.players[1].place(3f, 6f); if (n == 10) s.passTo(me, s.players[1]) } },
        Clip.HANDOFF_PITCH to { start(0f, 8f, true); act = { n -> if (n == 9) s.players[1].place(1.2f, 8f); if (n == 10) s.passTo(me, s.players[1]) } },
        Clip.PASS_BOUNCE_LOW to {
            start(0f, 8f, true)
            act = { n ->
                if (n == 9) {
                    s.players[1].place(3.4f, 6f)
                    foe.place(1.7f, 7f)
                }
                if (n == 10) s.passTo(me, s.players[1])
            }
        },
        Clip.PASS_OVERHEAD_LOB to { start(0f, 9f, true, dribbling = true); act = { n -> drive(); if (me.hoopDistance < 4.8f) s.pressLob(me) } },
        Clip.ALLEY_OOP_CATCH_SLAM to {
            start(0f, 9f, true, dribbling = true)
            act = { n ->
                away()
                drive()
                if (s.aerial.lob == null) { if (me.hoopDistance < 4.9f - 0.3f * attempt) s.pressLob(me) } else if (s.aerial.selfOopWindow) s.pressPrimary(me)
            }
        },
        Clip.KNOCKDOWN_NATURAL to {
            start(0f, 7f, true, dribbling = true)
            act = { n -> if (n == 10) { guard(0f, 6f); s.players[3].begin(Move.FOUL) } }
        },
        Clip.PIVOT_PROTECT_HOLD to { start(0f, 6f, true, dribbling = true); act = { n -> shoot(n, 20, 0.06f) } },
        Clip.CELEB_THREE_POINTER to { start(0f, 8.45f, true); foe.place(-3f, 2.5f); act = { n -> away(); shoot(n, 10) } },
        Clip.CELEB_POINT_ASSIST to { start(0f, 6f, true); act = { n -> away(); shoot(n, 10) } },
        Clip.CELEB_DUNK_ROAR to {
            start(0.4f, 7f, true, dribbling = true)
            act = { n -> away(); drive(); if (me.hoopDistance < 1.95f - 0.05f * attempt && !me.shooting && me.move != Move.GATHER) s.pressPrimary(me); shoot(n, -1) }
        },
        Clip.HIGH_FIVE_DAP to { start(0f, 6f, true); act = { n -> away(1.8f); shoot(n, 10) } },
        Clip.CHEST_BUMP to {
            start(0.4f, 7f, true, dribbling = true)
            act = { n -> if (s.match.phase == Phase.LIVE_PLAY) s.players[1].place(2.2f, 3.4f); drive(); if (me.hoopDistance < 1.95f - 0.05f * attempt && !me.shooting && me.move != Move.GATHER) s.pressPrimary(me); shoot(n, -1) }
        },
    )

    /** Hueco entre la palma y la superficie del balón. */
    private fun reach(skeleton: Skeleton18, side: Int, ball: Vector3, out: Vector3): Float {
        val m: Matrix4 = skeleton[Bone.HANDS[side]]
        return abs(out.set(0f, 0.09f, 0f).mul(m).dst(ball) - Court.R_BALL)
    }

    companion object {
        private const val FRAME = 1f / 60f
        private const val SPOTS = 20

        /** Todo lo que exige el catálogo: continuidad, tiro y los 60 clips provocados en juego real. */
        fun all(failures: MutableList<String>) {
            AnimationTest(failures).catalogue()
            AnimationTest(failures).shots()
            val seen = AnimationTest(failures).scenes() + AnimationTest(failures).matches(13..14, 200f)
            val missing = Clip.entries.filter { it !in seen }
            println("Clips vistos en juego real: ${Clip.entries.filter { it in seen }.map { it.number }.toSet().size}/58")
            if (missing.isNotEmpty()) failures.add("Clips que no salen en juego: $missing")
        }

        @JvmStatic
        fun main(args: Array<String>) {
            val failures = ArrayList<String>()
            val test = AnimationTest(failures)
            if (args[0] == "catalogo") test.catalogue() else if (args[0] == "jugadas") test.scenes() else if (args[0] == "tiros") test.shots() else test.matches(args[0].toInt()..args[1].toInt(), args[2].toFloat())
            failures.forEach { println("FALLO: $it") }
        }
    }
}
