package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.AnimationController.Companion.legLength
import com.jb.hoops3v3.animation.AnimationController.Companion.wave
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Las animaciones: cada una escribe una [Pose] completa a partir de su tiempo local y del estado físico. */
class ClipLibrary(private val skeleton: Skeleton18) {
    /** Cambia cuando el mismo clip salta a otra rama (mano, fase, lado): obliga a fundir. */
    var variant = 0
        private set

    /** Desvío lateral del balón mientras se carga el mate. */
    var loadRight = 0f
        private set

    private lateinit var c: ClipContext
    private lateinit var o: Pose
    private val t = Vector3()

    fun evaluate(clip: Clip, context: ClipContext, out: Pose) {
        c = context
        o = out
        out.v.fill(0f)
        variant = if (c.player.handSide > 0f) 0 else 1
        loadRight = 0f
        when (clip) {
            Clip.IDLE_STREET -> idle()
            Clip.RUN -> run()
            Clip.GUARD -> guard()
            Clip.DEFENSE_SLIDE -> defenseSlide()
            Clip.TRIPLE_THREAT -> tripleThreat()
            Clip.SIZE_UP_IDLE -> sizeUp()
            Clip.DRIBBLE_WALK -> dribble(low = false)
            Clip.DRIBBLE_SPRINT -> sprint()
            Clip.DRIBBLE_LOW -> dribble(low = true)
            Clip.CROSSOVER_FRONT -> crossover()
            Clip.BETWEEN_THE_LEGS -> betweenLegs()
            Clip.BEHIND_THE_BACK -> behindBack()
            Clip.HESI_PULL -> hesitation()
            Clip.SPIN_MOVE -> spinMove()
            Clip.STEP_BACK -> stepBack()
            Clip.JAB -> jab()
            Clip.GATHER -> gather()
            Clip.PUMP_FAKE -> pumpFake()
            Clip.JUMP_SHOT -> jumpShot()
            Clip.FOLLOW_THROUGH -> followThrough()
            Clip.LAYUP_FINGER_ROLL -> layup()
            Clip.DOUBLE_CLUTCH -> doubleClutch()
            Clip.DUNK_TOMAHAWK -> dunk(twoHands = false)
            Clip.DUNK_TWO_HAND -> dunk(twoHands = true)
            Clip.STANDING_HOOK -> hook()
            Clip.ALLEY_CATCH -> alleyCatch()
            Clip.BLOCK_JUMP -> block()
            Clip.STEAL_SWIPE -> steal()
            Clip.HARD_FOUL -> hardFoul()
            Clip.STUMBLE -> stumble()
            Clip.PASS -> pass()
            Clip.PASS_FOLLOW -> passFollow()
            Clip.HAND_OFF -> handOff()
            Clip.BOARD_PASS -> boardPass()
            Clip.HUSTLE_DIVE -> hustleDive()
            Clip.KNOCKDOWN_FALL, Clip.GET_UP -> knockdown()
            Clip.CELEBRATE -> celebrate()
        }
    }

    // ---------------------------------------------------------------- piernas

    private fun height(flex: Float) = BodyShape.HIP_DROP + BodyShape.ANKLE + legLength(flex)

    /** Zancada en la dirección real de marcha con caderas y hombros a contratiempo. */
    private fun locomotion(flex: Float, spread: Float = 0f) {
        val run = c.run
        val bob = sin((c.cycle * 2f + 0.1f) * MathUtils.PI2) * 0.020f * run
        o.pelvis(0f, height(flex) - 0.045f * run + bob, 0f)
        val swing = cos(c.cycle * MathUtils.PI2)
        val hips = swing * 11f * run * c.strideFront
        val sway = sin(c.cycle * MathUtils.PI2) * 3.5f * run
        o.turn(Pose.PELVIS, 2f * run, hips, sway)
        o.turn(Pose.SPINE, 2f * run, -hips * 0.9f, -sway * 0.7f)
        o.turn(Pose.CHEST, 1f * run, -hips * 1.2f, -sway * 0.4f)
        o.turn(Pose.NECK, 0f, hips * 0.6f, sway * 0.2f)
        o.turn(Pose.HEAD, 0f, hips * 0.5f)
        for (side in 0..1) step(side, spread)
    }

    private fun step(side: Int, spread: Float) {
        val sign = if (side == 0) -1f else 1f
        val run = c.run
        var u = c.cycle + if (side == 0) 0.5f else 0f
        if (u >= 1f) u -= 1f
        val moving = min(c.amplitude / 0.18f, 1f)
        val along: Float
        val lift: Float
        val pitch: Float
        if (u < c.duty) {
            // Apoyo: retrocede a la velocidad del cuerpo; el talón despega al final.
            val s = u / c.duty
            along = c.amplitude * (1f - 2f * s)
            val push = Pose.smooth(0.55f, 1f, s)
            lift = 0.075f * push * run
            pitch = 40f * push * run - 14f * run * (1f - Pose.smooth(0f, 0.2f, s))
        } else {
            val s = (u - c.duty) / (1f - c.duty)
            val ease = s * s * (3f - 2f * s)
            along = c.amplitude * (2f * ease - 1f)
            val arc = sin(MathUtils.PI * s)
            // El talón sube hacia el glúteo y la rodilla pasa alta.
            lift = arc * (0.05f * moving + 0.27f * run) + 0.075f * run * (1f - s) * (1f - s)
            pitch = run * (58f * arc * (1f - s) + 40f * (1f - s) * (1f - s) - 14f * s * s)
        }
        val lateral = c.strideRight
        // Paso lateral: la pierna que va detrás cruza por delante sin tocar a la otra.
        val crossing = abs(lateral) * MathUtils.clamp(c.amplitude / 0.2f, 0f, 1f) * if (sign * lateral < 0f) 0.13f else -0.07f
        o.foot(
            side, (0.135f - 0.05f * run + 0.14f * spread) * sign + lateral * along, BodyShape.ANKLE + lift,
            c.strideFront * along + crossing, pitch, 0.18f + 0.35f * spread
        )
    }

    /** Pies plantados: separación, adelantamiento del pie derecho y talones levantados. */
    private fun plant(width: Float, rightLead: Float = 0f, heel: Float = 0f) {
        for (side in 0..1) {
            val sign = if (side == 0) -1f else 1f
            o.foot(side, width * sign, BodyShape.ANKLE + heel * 0.10f, rightLead * sign, heel * 34f, 0.25f)
        }
    }

    /** Vuelo: [raise] cuánto sube cada pie desde la suela y [front] hacia dónde se va. */
    private fun air(side: Int, raise: Float, front: Float, pitch: Float, knee: Float = 0.15f) {
        val sign = if (side == 0) -1f else 1f
        o.foot(side, 0.10f * sign, BodyShape.ANKLE + raise, front, pitch, knee)
    }

    // ---------------------------------------------------------------- brazos

    /** Resuelve el tronco del clip y guarda dónde quedan los hombros en el marco del jugador. */
    private fun torso() {
        skeleton.solveTorso(o)
        for (side in 0..1) toLocal(skeleton.joint(Bone.UPPER_ARMS[side], t), c.shoulders[side])
    }

    private fun toLocal(world: Vector3, out: Vector3) {
        val m = skeleton.root.`val`
        val dx = world.x - m[12]
        val dy = world.y - m[13]
        val dz = world.z - m[14]
        out.set(-(dx * m[0] + dy * m[1] + dz * m[2]), dx * m[4] + dy * m[5] + dz * m[6], dx * m[8] + dy * m[9] + dz * m[10])
    }

    /** Muñeca relativa al hombro en los ejes del pecho: el brazo sigue al tronco. */
    private fun reach(side: Int, outward: Float, up: Float, front: Float) {
        val sign = if (side == 0) -1f else 1f
        val m = skeleton[Bone.CHEST].`val`
        val q = skeleton.root.`val`
        val x = -outward * sign
        val wx = m[0] * x + m[4] * up + m[8] * front
        val wy = m[1] * x + m[5] * up + m[9] * front
        val wz = m[2] * x + m[6] * up + m[10] * front
        val s = c.shoulders[side]
        o.wrist(side, s.x - (wx * q[0] + wy * q[1] + wz * q[2]), s.y + wx * q[4] + wy * q[5] + wz * q[6], s.z + wx * q[8] + wy * q[9] + wz * q[10])
    }

    private fun relaxedElbow(side: Int, outward: Float = 0.45f) {
        val sign = if (side == 0) -1f else 1f
        o.elbow(side, outward * sign, -0.35f, -1f)
    }

    /** Brazo contrario a la pierna que avanza, con el codo a noventa grados en carrera. */
    private fun swingArm(side: Int, run: Float) {
        val swing = cos((c.cycle + if (side == 1) 0.5f else 0f) * MathUtils.PI2) * run
        reach(side, 0.09f - 0.10f * max(swing, 0f), -0.52f + 0.20f * run + abs(swing) * 0.12f, 0.08f + 0.12f * run + swing * 0.30f)
        val sign = if (side == 0) -1f else 1f
        o.fingers(side, -0.15f * sign, -1f + 1.1f * run, 0.25f + 0.8f * run)
        o.palm(side, 70f)
        relaxedElbow(side)
    }

    /** Las dos manos a los lados del balón. */
    private fun hold(spread: Float = 0.135f) {
        for (side in 0..1) {
            val sign = if (side == 0) -1f else 1f
            o.wrist(side, c.ball.x + spread * sign, c.ball.y - 0.02f, c.ball.z - 0.10f)
            o.fingers(side, -0.25f * sign, 0.15f, 1f)
            o.elbow(side, 0.9f * sign, -1f, -0.2f)
            o.palm(side, 90f)
            c.grip[side] = true
        }
    }

    /** Mano de tiro debajo y detrás del balón, codo al aro; la otra solo guía. */
    private fun shootingHands(guide: Boolean = true) {
        o.wrist(1, c.ball.x + 0.01f, c.ball.y - 0.13f, c.ball.z - 0.125f)
        o.fingers(1, 0f, 1f, 0.22f)
        o.elbow(1, 0.22f, -0.5f, 1f)
        c.grip[1] = true
        if (!guide) return
        o.wrist(0, c.ball.x - 0.145f, c.ball.y - 0.10f, c.ball.z)
        o.fingers(0, 0f, 1f, 0.2f)
        o.elbow(0, -0.55f, -0.5f, 0.8f)
        o.palm(0, 90f)
        c.grip[0] = true
    }

    private fun shrugBoth(lift: Float, reach: Float) {
        o.shrug(0, lift, reach)
        o.shrug(1, lift, reach)
    }

    private val handSide: Int get() = if (c.player.handSide > 0f) 1 else 0
    private val otherSide: Int get() = 1 - handSide
    private fun sign(side: Int) = if (side == 0) -1f else 1f

    // ---------------------------------------------------------------- sin balón

    private fun idle() {
        // El peso viaja de una pierna a otra y el pecho respira.
        val shift = wave(c.clock, 0.95f, c.player.index * 1.7f)
        val breath = wave(c.clock, 2.1f, c.player.index.toFloat())
        o.pelvis(0.045f * shift, height(20f + 5f * abs(shift)), 0f)
        o.turn(Pose.PELVIS, 2f, 4f * shift, -3.2f * shift)
        o.turn(Pose.SPINE, 1f - breath, -2f * shift, 2.6f * shift)
        o.turn(Pose.CHEST, 1f - 1.6f * breath, -3f * shift, 1.6f * shift)
        o.turn(Pose.NECK, 1f + breath, 0f, -0.8f * shift)
        o.turn(Pose.HEAD, 0.6f * breath, 5f * wave(c.clock, 0.55f))
        shrugBoth(2.2f * breath, 1.5f * breath)
        for (side in 0..1) {
            val s = sign(side)
            // La pierna libre descansa adelantada y con la rodilla floja.
            val free = max(-shift * s, 0f)
            o.foot(side, (0.155f + 0.02f * free) * s, BodyShape.ANKLE + 0.012f * free, 0.03f + 0.09f * free, 8f * free, 0.35f)
        }
        torso()
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.075f + 0.01f * breath, -0.545f + 0.02f * breath, 0.10f + 0.03f * shift * s)
            o.fingers(side, -0.18f * s, -1f, 0.28f)
            o.palm(side, 65f)
            relaxedElbow(side, 0.35f)
        }
    }

    private fun run() {
        locomotion(24f + 8f * c.run)
        torso()
        for (side in 0..1) swingArm(side, c.run)
    }

    private fun guard() {
        // Atento sin balón: semiflexionado, manos vivas a media altura.
        val alert = 1f - c.run
        val pulse = wave(c.clock, 3.1f, c.player.index.toFloat())
        locomotion(48f - 14f * c.run, 0.55f * alert)
        o.bend(Pose.PELVIS, 9f * alert)
        o.bend(Pose.SPINE, 8f * alert)
        o.bend(Pose.NECK, -10f * alert)
        torso()
        for (side in 0..1) {
            val s = sign(side)
            if (c.run > 0.6f) swingArm(side, c.run) else {
                reach(side, 0.20f + 0.10f * alert, -0.24f + 0.05f * pulse * s + 0.08f * s * alert, 0.30f)
                o.fingers(side, 0.35f * s, 0.75f, 0.6f)
                relaxedElbow(side, 0.9f)
            }
        }
        if (c.run > 0.6f) variant += 2
    }

    private fun defenseSlide() {
        val pulse = wave(c.clock, 5.2f)
        val lean = c.strideRight * c.run
        locomotion(76f - 6f * c.run, 1f)
        // La cadera no bota al desplazarse: solo se inclina hacia el lado del paso.
        o.v[Pose.PELVIS_POS + 1] = height(76f - 6f * c.run) + 0.010f * pulse * (1f - c.run)
        o.bend(Pose.PELVIS, 14f, 0f, 5f * lean)
        o.bend(Pose.SPINE, 12f, 0f, 4f * lean)
        o.bend(Pose.CHEST, 2f)
        o.bend(Pose.NECK, -18f)
        torso()
        for (side in 0..1) {
            val s = sign(side)
            // Una mano al balón y otra a la línea de pase, siempre en movimiento.
            val high = if (side == handSide) 1f else -1f
            reach(side, 0.38f + 0.03f * pulse, 0.02f + 0.12f * high + 0.05f * pulse * s, 0.27f + 0.05f * high)
            o.fingers(side, 0.55f * s, 0.85f, 0.45f)
            o.elbow(side, 0.8f * s, -0.8f, -0.4f)
        }
    }

    // ---------------------------------------------------------------- con balón en el suelo

    private fun tripleThreat() {
        val breath = wave(c.clock, 2.4f)
        locomotion(46f, 0.45f)
        o.bend(Pose.PELVIS, 9f, -8f)
        o.bend(Pose.SPINE, 9f - breath)
        o.bend(Pose.CHEST, 2f - breath, 4f)
        o.bend(Pose.NECK, -13f)
        torso()
        hold()
    }

    /** Bote en carrera o protegido: tronco girado hacia el balón y brazo libre cerrando el paso. */
    private fun dribble(low: Boolean) {
        val free = sign(otherSide)
        locomotion(if (low) 74f else 46f - 10f * c.run, if (low) 0.8f else 0.25f * (1f - c.run))
        val pound = MathUtils.clamp(1f - (c.ball.y - 0.2f) / 0.7f, 0f, 1f)
        o.bend(Pose.PELVIS, if (low) 13f else 6f + 3f * c.run, free * (if (low) 12f else 5f))
        o.bend(Pose.SPINE, (if (low) 13f else 6f) + 1.5f * pound, free * (if (low) 9f else 4f), -free * 2.5f)
        o.bend(Pose.CHEST, 2f, free * (if (low) 8f else 4f), -free * 2.5f)
        o.bend(Pose.NECK, if (low) -20f else -9f, -free * (if (low) 16f else 7f))
        // El hombro que bota sube y baja con el balón.
        o.shrug(handSide, 4f - 9f * pound, 6f)
        o.shrug(otherSide, 2f, 8f)
        torso()
        followDribble(low)
        val side = otherSide
        if (low) {
            reach(side, 0.32f, -0.06f, 0.20f)
            o.fingers(side, 0.5f * free, 0.9f, 0.2f)
            o.elbow(side, 1f * free, -0.35f, 0.2f)
        } else {
            val swing = cos((c.cycle + if (side == 1) 0.5f else 0f) * MathUtils.PI2) * c.run
            reach(side, 0.20f, -0.26f + 0.04f * abs(swing), 0.26f + 0.12f * swing)
            o.fingers(side, 0.25f * free, 0.45f, 0.8f)
            relaxedElbow(side, 0.9f)
        }
    }

    /**
     * IK del bote: la palma recibe el balón en lo alto, lo acompaña y lo empuja. Mientras está lejos espera sobre su
     * vertical a la altura del siguiente contacto. La muñeca se flexiona al empujar y se aplana al recibir.
     */
    private fun followDribble(low: Boolean) {
        val side = handSide
        val b = c.ball
        val top = b.y + PALM_GAP
        val hover = if (low) 0.80f else 0.93f
        val near = Pose.smooth(0.30f, 0.80f, b.y)
        val p = c.player
        c.session.handler.dribbleOffset(p, t)
        val restRight = t.dot(p.right)
        val restFront = t.dot(p.forward)
        val x = MathUtils.lerp(restRight, b.x, near)
        val z = MathUtils.lerp(restFront, b.z, near)
        o.wrist(side, x, max(top, MathUtils.lerp(hover, max(top, hover - 0.10f), near)), z - 0.085f)
        val falling = MathUtils.clamp(-c.ballVelocity.y / 5f, 0f, 1f) * near
        o.fingers(side, 0f, 0.10f - 1.0f * falling, 1f)
        o.elbow(side, 0.55f * sign(side), -0.25f, -0.9f)
        c.grip[side] = c.session.handler.state != BallState.BOUNCE
    }

    private fun crossover() {
        val time = c.player.moveTime
        val dip = Pose.curve(time, 0f, 0.35f, 0.08f, 1f, 0.17f, 0.9f, 0.32f, 0.25f)
        val side = c.player.burst.dot(c.player.right)
        locomotion(50f + 34f * dip, 0.7f * dip)
        // Hombros que venden el lado viejo y cadera que ya va al nuevo.
        val sell = Pose.curve(time, 0f, -1f, 0.09f, -0.4f, 0.2f, 1f, 0.32f, 0.6f)
        o.v[Pose.PELVIS_POS] = 0.09f * side * dip
        o.bend(Pose.PELVIS, 13f * dip, -9f * side * sell, 10f * side * dip)
        o.bend(Pose.SPINE, 13f * dip, -8f * side * sell, 9f * side * sell)
        o.bend(Pose.CHEST, 3f, -7f * side * sell, 6f * side * sell)
        o.bend(Pose.NECK, -16f * dip, 10f * side * sell, -9f * side * sell)
        torso()
        swapHands(Pose.smooth(0.02f, 0.15f, time), -0.55f)
    }

    /** La mano que manda el balón lo sigue hasta media distancia; la otra lo espera al otro lado. */
    private fun swapHands(u: Float, down: Float) {
        val b = c.ball
        for (k in 0..1) {
            val s = sign(k)
            val follow = if (k == handSide) u else 1f - u
            reach(k, 0.10f, -0.50f, 0.26f)
            val a = Pose.ARMS + k * Pose.ARM
            o.wrist(
                k, MathUtils.lerp(o.v[a], b.x + 0.12f * s, follow), MathUtils.lerp(o.v[a + 1], b.y + 0.06f, follow),
                MathUtils.lerp(o.v[a + 2], b.z - 0.07f, follow)
            )
            o.fingers(k, -0.7f * s, down, 0.6f)
            o.elbow(k, 0.7f * s, -0.2f, -0.9f)
            c.grip[k] = true
        }
    }

    /** Parado con el balón vivo: el cuerpo baila sobre el bote y mide al defensor. */
    private fun sizeUp() {
        val free = sign(otherSide)
        val beat = wave(c.clock, 4.4f, c.player.index * 1.3f)
        val roll = wave(c.clock, 2.2f, c.player.index * 0.7f)
        val pound = MathUtils.clamp(1f - (c.ball.y - 0.2f) / 0.7f, 0f, 1f)
        locomotion(56f + 6f * abs(roll) + 5f * pound, 0.55f)
        o.v[Pose.PELVIS_POS] = 0.055f * roll
        o.bend(Pose.PELVIS, 9f, free * 7f + 5f * roll, 3.5f * roll)
        o.bend(Pose.SPINE, 8f + 2f * pound, free * 4f - 4f * roll, -4f * roll)
        o.bend(Pose.CHEST, 2f, free * 4f + 7f * beat, -3.5f * roll)
        o.bend(Pose.NECK, -13f - 2f * pound, -free * 7f - 4f * beat, 2f * roll)
        o.bend(Pose.HEAD, 3f * pound, -3f * beat, 3f * roll)
        o.shrug(handSide, 5f - 11f * pound, 6f)
        o.shrug(otherSide, 3f + 5f * roll * free, 8f)
        // La pierna sin peso levanta el talón a compás.
        for (side in 0..1) {
            val s = sign(side)
            val light = max(-roll * s, 0f)
            o.foot(side, 0.215f * s, BodyShape.ANKLE + 0.03f * light, (if (side == otherSide) 0.10f else -0.05f) + 0.03f * light, 16f * light, 0.4f)
        }
        torso()
        followDribble(low = false)
        reach(otherSide, 0.25f, -0.22f + 0.04f * beat, 0.27f + 0.03f * roll)
        o.fingers(otherSide, 0.35f * free, 0.5f, 0.75f)
        relaxedElbow(otherSide, 1f)
    }

    /** Balón empujado por delante, tronco volcado y zancada larga. */
    private fun sprint() {
        val free = sign(otherSide)
        locomotion(34f + 6f * (1f - c.run))
        val pound = MathUtils.clamp(1f - (c.ball.y - 0.2f) / 0.7f, 0f, 1f)
        o.bend(Pose.PELVIS, 11f * c.run + 3f, free * 4f)
        o.bend(Pose.SPINE, 9f + 2f * pound, free * 3f, -free * 2f)
        o.bend(Pose.CHEST, 3f, free * 3f, -free * 2f)
        o.bend(Pose.NECK, -17f, -free * 6f)
        o.shrug(handSide, 2f - 8f * pound, 12f)
        o.shrug(otherSide, 2f, 6f)
        torso()
        followDribble(low = false)
        swingArm(otherSide, c.run)
    }

    /** Zancada abierta en el sitio y balón por debajo de la cadera. */
    private fun betweenLegs() {
        val time = c.player.moveTime
        val k = Pose.curve(time, 0f, 0.30f, 0.09f, 1f, 0.20f, 1f, 0.31f, 0.2f)
        val s = sign(handSide)
        locomotion(50f + 16f * k, 0.5f)
        o.bend(Pose.PELVIS, 13f * k, -8f * s * k, 4f * s * k)
        o.bend(Pose.SPINE, 13f * k, -5f * s * k, 5f * s * k)
        o.bend(Pose.CHEST, 4f)
        o.bend(Pose.NECK, -20f * k, 10f * s * k, -5f * s * k)
        for (side in 0..1) {
            // Delante, la pierna del lado al que llega el balón.
            val q = Pose.LEGS + side * Pose.LEG
            val lead = if (side == handSide) 1f else -1f
            o.foot(
                side, MathUtils.lerp(o.v[q], 0.19f * sign(side), k), MathUtils.lerp(o.v[q + 1], BodyShape.ANKLE + if (lead < 0f) 0.05f else 0f, k),
                MathUtils.lerp(o.v[q + 2], 0.36f * lead, k), MathUtils.lerp(o.v[q + 3], if (lead < 0f) 30f else 0f, k), 0.45f
            )
        }
        torso()
        swapHands(Pose.smooth(0.07f, 0.20f, time), -0.7f)
    }

    /** En carrera: la mano rodea la cadera y el hombro contrario se adelanta. */
    private fun behindBack() {
        val time = c.player.moveTime
        val k = Pose.curve(time, 0f, 0.2f, 0.12f, 1f, 0.22f, 0.9f, 0.34f, 0.1f)
        val s = sign(handSide)
        locomotion(46f + 10f * k, 0.3f)
        val wrap = Pose.curve(time, 0f, 0f, 0.13f, 1f, 0.34f, -0.3f)
        o.bend(Pose.PELVIS, 8f * k, 6f * s * wrap, 5f * s * k)
        o.bend(Pose.SPINE, 7f * k, 9f * s * wrap, 3f * s * k)
        o.bend(Pose.CHEST, 2f, 12f * s * wrap)
        o.bend(Pose.NECK, -12f * k, -20f * s * wrap, -4f * s * k)
        torso()
        val b = c.ball
        val u = Pose.smooth(0.12f, 0.21f, time)
        for (side in 0..1) {
            val q = sign(side)
            val follow = if (side == handSide) u else 1f - u
            reach(side, 0.24f, -0.34f, 0.16f)
            val a = Pose.ARMS + side * Pose.ARM
            o.wrist(
                side, MathUtils.lerp(o.v[a], b.x + 0.10f * q, follow), MathUtils.lerp(o.v[a + 1], b.y + 0.05f, follow),
                MathUtils.lerp(o.v[a + 2], b.z - 0.08f, follow)
            )
            o.fingers(side, -0.8f * q, -0.5f, 0.2f)
            o.elbow(side, 0.9f * q, 0.1f, -0.8f)
            c.grip[side] = follow > 0.5f
        }
    }

    /** Frena, se yergue y mira al aro como si fuera a tirar; luego vuelve a caer sobre el bote. */
    private fun hesitation() {
        val time = c.player.moveTime
        val up = Pose.curve(time, 0f, 0f, 0.10f, 1f, 0.22f, 1f, 0.36f, 0f)
        val free = sign(otherSide)
        locomotion(46f - 24f * up, 0.3f)
        o.bend(Pose.PELVIS, 9f - 10f * up, free * 4f)
        o.bend(Pose.SPINE, 8f - 13f * up)
        o.bend(Pose.CHEST, 2f - 9f * up)
        o.bend(Pose.NECK, -13f + 5f * up)
        o.bend(Pose.HEAD, -16f * up)
        shrugBoth(11f * up, 4f)
        torso()
        followDribble(low = false)
        // La mano libre sube como si fuera a guiar el tiro.
        reach(otherSide, 0.20f - 0.10f * up, -0.24f + 0.16f * up, 0.28f)
        o.fingers(otherSide, 0f, 0.6f + 0.4f * up, 0.7f)
        relaxedElbow(otherSide, 0.9f)
    }

    /** Vuelta completa sobre el pie de pivote: balón pegado a la cadera y codo libre protegiendo. */
    private fun spinMove() {
        val time = c.player.moveTime
        val k = Pose.curve(time, 0f, 0.2f, 0.10f, 1f, 0.34f, 1f, 0.46f, 0.2f)
        val s = sign(handSide)
        locomotion(50f + 18f * k, 0.6f)
        o.bend(Pose.PELVIS, 12f * k, 0f, 5f * s * k)
        o.bend(Pose.SPINE, 12f * k, 0f, 4f * s * k)
        o.bend(Pose.CHEST, 6f * k)
        o.bend(Pose.NECK, -17f * k)
        // Pasos cortos de pivote alrededor del centro.
        val tap = abs(sin(time / 0.46f * MathUtils.PI2))
        for (side in 0..1) {
            val lead = if (side == handSide) 1f else -1f
            o.foot(side, 0.18f * sign(side), BodyShape.ANKLE + 0.09f * tap * (if (lead > 0f) 1f else 0.25f), 0.13f * lead * k, 14f * tap, 0.4f)
        }
        torso()
        o.wrist(handSide, c.ball.x + 0.09f * s, c.ball.y + 0.08f, c.ball.z + 0.02f)
        o.fingers(handSide, -0.7f * s, -0.5f, 0.6f)
        o.elbow(handSide, 0.9f * s, 0.1f, -0.7f)
        c.grip[handSide] = true
        reach(otherSide, 0.10f, -0.20f, 0.36f)
        o.fingers(otherSide, 0.8f * s, 0.1f, 0.5f)
        o.elbow(otherSide, -1f * s, 0.05f, 0.2f)
    }

    private fun stepBack() {
        val time = c.player.moveTime
        val push = Pose.curve(time, 0f, 0.4f, 0.08f, 1f, 0.2f, 0.65f, 0.36f, 0.15f)
        locomotion(46f + 30f * push, 0.4f)
        // El pecho queda atrás un instante: la pierna adelantada empuja el suelo.
        o.bend(Pose.PELVIS, 6f - 16f * push)
        o.bend(Pose.SPINE, 9f - 6f * push)
        o.bend(Pose.CHEST, 2f)
        o.bend(Pose.NECK, -8f + 8f * push)
        val lead = otherSide
        o.foot(lead, 0.16f * sign(lead), BodyShape.ANKLE + 0.05f * push * (1f - push), 0.18f + 0.26f * push, -16f * push, 0.2f)
        torso()
        followDribble(low = false)
        reach(lead, 0.24f, -0.16f, 0.30f)
        o.fingers(lead, 0.4f * sign(lead), 0.7f, 0.6f)
        relaxedElbow(lead, 1f)
    }

    private fun jab() {
        val s = c.player.jabSide
        val foot = if (s > 0f) 1 else 0
        val k = Pose.curve(c.player.moveTime, 0f, 0f, 0.11f, 1f, 0.16f, 0.95f, 0.30f, 0f)
        variant = foot
        locomotion(50f + 20f * k, 0.4f)
        o.v[Pose.PELVIS_POS] = 0.09f * s * k
        o.bend(Pose.PELVIS, 9f + 6f * k, -10f * s * k, 6f * s * k)
        o.bend(Pose.SPINE, 9f + 6f * k, -6f * s * k, 6f * s * k)
        o.bend(Pose.NECK, -14f - 4f * k, 8f * s * k, -6f * s * k)
        o.foot(foot, (0.17f + 0.32f * k) * s, BodyShape.ANKLE + 0.09f * k * (1f - k) * 4f * 0.4f, 0.24f * k, -8f * k, 0.3f)
        torso()
        hold()
    }

    // ---------------------------------------------------------------- tiro

    /** Fase de carga: bajan cadera y rodillas y el balón pasa por el bolsillo de tiro. */
    private fun gather() {
        val flex = Pose.curve(c.player.moveTime, 0f, 48f, 0.10f, 82f, 0.20f, 58f, 0.40f, 52f)
        val dip = MathUtils.clamp((flex - 45f) / 37f, 0f, 1f)
        o.pelvis(0f, height(flex), -0.04f * dip)
        o.turn(Pose.PELVIS, 7f + 11f * dip, 5f)
        o.turn(Pose.SPINE, 6f + 5f * dip)
        o.turn(Pose.CHEST, -2f, -3f)
        o.turn(Pose.NECK, -11f - 9f * dip)
        o.turn(Pose.HEAD, -6f)
        plant(0.17f, 0.045f, 0.15f * dip)
        torso()
        shootingHands()
    }

    private fun pumpFake() {
        val time = c.player.moveTime
        // Rodillas que amagan el salto sin que el pie se despegue del suelo.
        val flex = Pose.curve(time, 0f, 70f, 0.10f, 26f, 0.17f, 24f, 0.32f, 62f)
        val rise = Pose.curve(time, 0f, 0f, 0.10f, 1f, 0.18f, 1f, 0.32f, 0f)
        o.pelvis(0f, height(flex), 0f)
        o.turn(Pose.PELVIS, 10f - 9f * rise, 4f)
        o.turn(Pose.SPINE, 7f - 9f * rise)
        o.turn(Pose.CHEST, -2f - 5f * rise)
        o.turn(Pose.NECK, -8f - 6f * rise)
        o.turn(Pose.HEAD, -6f - 14f * rise)
        shrugBoth(10f * rise, 5f * rise)
        plant(0.17f, 0.045f, 0f)
        torso()
        shootingHands()
    }

    /** Vuelo común de los tiros en suspensión: extensión completa y leve recogida al bajar. */
    private fun suspended() {
        val p = c.player
        val drop = Pose.smooth(p.apexTime * 0.8f, p.apexTime * 2f, p.airTime)
        o.pelvis(0f, height(12f + 26f * drop), 0f)
        o.turn(Pose.PELVIS, -3f + 8f * drop, 5f)
        o.turn(Pose.SPINE, -4f + 6f * drop)
        o.turn(Pose.CHEST, -4f, -3f)
        o.turn(Pose.NECK, -5f)
        o.turn(Pose.HEAD, -9f)
        o.shrug(1, 16f, 5f)
        o.shrug(0, 9f, 4f)
        val hang = Pose.smooth(0.10f, 0.26f, p.airTime)
        for (side in 0..1) air(side, 0.03f * hang + 0.05f * drop, -0.05f - 0.07f * hang * (if (side == 0) 1.4f else 0.6f) + 0.10f * drop, 46f - 40f * drop)
    }

    private fun jumpShot() {
        suspended()
        torso()
        shootingHands()
    }

    /** La muñeca queda doblada hacia el aro («cuello de cisne») hasta tocar el suelo. */
    private fun followThrough() {
        val p = c.player
        if (p.grounded) {
            locomotion(34f)
            o.bend(Pose.PELVIS, 3f)
            o.bend(Pose.NECK, -8f)
            o.bend(Pose.HEAD, -6f)
            variant += 2
        } else suspended()
        val fade = Pose.smooth(0.42f, AnimationController.FOLLOW_TIME, c.follow)
        o.shrug(1, 16f * (1f - fade), 6f)
        torso()
        reach(1, 0f, 0.55f - 0.55f * fade, 0.24f + 0.05f * fade)
        o.fingers(1, -0.1f, -1f, 0.75f)
        o.elbow(1, 0.35f, -0.5f, 0.8f)
        reach(0, -0.02f + 0.10f * fade, 0.36f - 0.50f * fade, 0.30f)
        o.fingers(0, 0.1f, 1f - fade, 0.35f)
        o.elbow(0, -0.6f, -0.5f, 0.6f)
    }

    /** Dedos bajo el balón, rodilla del mismo lado arriba y pierna de batida estirada atrás. */
    private fun layup() {
        val p = c.player
        val k = Pose.smooth(0.03f, 0.22f, p.airTime)
        val drop = Pose.smooth(p.apexTime, p.apexTime * 1.9f, p.airTime)
        val s = sign(handSide)
        val drive = k * (1f - drop)
        o.pelvis(0f, height(14f + 20f * drop), 0f)
        o.turn(Pose.PELVIS, 2f + 4f * drop, 10f * s * drive, -5f * s * drive)
        o.turn(Pose.SPINE, -3f, 7f * s * drive, -5f * s * drive)
        o.turn(Pose.CHEST, -6f * drive, 9f * s * drive, -7f * s * drive)
        o.turn(Pose.NECK, -7f, -12f * s * drive, 8f * s * drive)
        o.turn(Pose.HEAD, -12f * drive)
        o.shrug(handSide, 20f * drive, 6f)
        air(handSide, 0.10f + 0.40f * drive, 0.10f + 0.20f * drive, 24f)
        air(otherSide, 0.04f + 0.07f * k, -0.10f - 0.20f * drive, 52f - 40f * drop)
        torso()
        if (c.hasBall) {
            val b = c.ball
            o.wrist(handSide, b.x, b.y - 0.145f, b.z - 0.09f)
            o.fingers(handSide, 0f, 0.35f, 1f)
            o.palm(handSide, 180f)
            c.grip[handSide] = true
        } else {
            variant += 2
            reach(handSide, -0.02f, 0.56f - 0.5f * drop, 0.22f)
            o.fingers(handSide, 0f, 0.6f - 1.2f * drop, 0.8f)
        }
        o.elbow(handSide, 0.9f * s, -0.4f, 0.5f)
        reach(otherSide, 0.22f, 0.02f - 0.22f * drop, 0.28f)
        o.fingers(otherSide, 0.2f, 1f, 0.3f)
        o.elbow(otherSide, -0.9f * s, -0.4f, 0.1f)
    }

    /** Balón recogido al costado con el cuerpo encogido y, al final, extensión tardía de la mano libre. */
    private fun doubleClutch() {
        val p = c.player
        val s = p.clutchSide
        val hand = if (s > 0f) 1 else 0
        val tucked = p.airTime < p.optimalAir - 0.17f && c.hasBall
        val open = Pose.smooth(p.optimalAir - 0.20f, p.optimalAir - 0.02f, p.airTime)
        variant = hand + (if (tucked) 2 else 0) + if (c.hasBall) 0 else 4
        val tuck = 1f - open
        o.pelvis(0f, height(20f + 24f * tuck), 0f)
        o.turn(Pose.PELVIS, 14f * tuck - 3f * open, -10f * s * tuck, 7f * s)
        o.turn(Pose.SPINE, 15f * tuck - 5f * open, -8f * s * tuck, 7f * s)
        o.turn(Pose.CHEST, 11f * tuck - 6f * open, 0f, 5f * s * open)
        o.turn(Pose.NECK, -18f * tuck - 4f, 8f * s * tuck, -8f * s)
        o.turn(Pose.HEAD, -8f)
        o.shrug(hand, 14f * open, 6f)
        air(0, 0.10f + 0.28f * tuck, 0.02f + 0.10f * tuck, 30f)
        air(1, 0.14f + 0.24f * tuck, -0.10f - 0.08f * tuck, 40f)
        torso()
        when {
            tucked -> hold(0.13f)
            c.hasBall -> {
                o.wrist(hand, c.ball.x, c.ball.y - 0.18f, c.ball.z - 0.06f)
                o.fingers(hand, 0f, 0.9f, 0.4f)
                o.elbow(hand, 0.45f * s, -0.4f, 0.8f)
                c.grip[hand] = true
            }
            else -> {
                reach(hand, 0f, 0.55f, 0.22f)
                o.fingers(hand, 0f, -1f, 0.7f)
                o.elbow(hand, 0.45f * s, -0.4f, 0.8f)
            }
        }
        if (!tucked) {
            reach(1 - hand, 0.12f, 0.06f, 0.32f)
            o.fingers(1 - hand, 0f, 1f, 0.4f)
            o.elbow(1 - hand, -0.9f * s, -0.4f, 0.1f)
        }
    }

    /** Piernas dobladas atrás, brazo cargado detrás de la cabeza y bajada violenta sobre el aro. */
    private fun dunk(twoHands: Boolean) {
        val p = c.player
        val load = dunkLoad(p, twoHands)
        val slam = Pose.smooth(p.apexTime - 0.10f, p.apexTime + 0.06f, p.airTime)
        val curl = Pose.smooth(0.05f, 0.24f, p.airTime) * (1f - 0.7f * slam)
        val drop = Pose.smooth(p.apexTime * 1.25f, p.apexTime * 2f, p.airTime)
        loadRight = if (twoHands) 0f else 0.10f * load
        o.pelvis(0f, height(16f + 22f * drop), 0f)
        o.turn(Pose.PELVIS, -13f * curl + 12f * slam * (1f - drop), if (twoHands) 0f else -10f * load)
        o.turn(Pose.SPINE, -13f * curl + 15f * slam * (1f - 0.6f * drop), if (twoHands) 0f else -8f * load)
        o.turn(Pose.CHEST, -11f * curl + 13f * slam * (1f - 0.6f * drop), if (twoHands) 0f else -12f * load)
        o.turn(Pose.NECK, 11f * curl - 14f * slam, if (twoHands) 0f else 14f * load)
        o.turn(Pose.HEAD, 6f * curl - 8f * slam)
        shrugBoth(16f * (1f - slam), 4f)
        air(0, 0.06f + 0.46f * curl, -0.10f - 0.24f * curl + 0.26f * slam * (1f - drop), 30f + 30f * curl - 24f * slam)
        air(1, 0.06f + 0.34f * curl + 0.10f * slam * (1f - drop), -0.06f - 0.16f * curl + 0.32f * slam * (1f - drop), 28f + 26f * curl - 20f * slam)
        torso()
        val arms = if (twoHands) 0..1 else 1..1
        if (c.hasBall) {
            for (side in arms) {
                val s = sign(side)
                val off = if (twoHands) 0.12f * s else 0f
                o.wrist(side, c.ball.x + loadRight + off, c.ball.y - 0.02f + 0.04f * load, c.ball.z - 0.13f - 0.48f * load)
                o.fingers(side, if (twoHands) -0.3f * s else 0f, 0.75f - 0.35f * slam, 0.45f - 0.9f * load + 0.6f * slam)
                o.elbow(side, 0.75f * s, 0.10f + 0.25f * load, 0.45f)
                c.grip[side] = true
            }
        } else {
            variant += 2
            // El brazo acaba la bajada por delante del cuerpo.
            val down = Pose.smooth(0f, 0.20f, c.follow)
            for (side in arms) {
                val s = sign(side)
                reach(side, 0.02f, 0.40f - 0.62f * down, 0.40f - 0.06f * down)
                o.fingers(side, 0f, -1f, 0.7f)
                o.elbow(side, 0.9f * s, 0.1f, 0.1f)
            }
        }
        if (!twoHands) {
            reach(0, 0.26f, 0.10f - 0.30f * slam, 0.26f)
            o.fingers(0, -0.3f, 0.8f, 0.5f)
            o.elbow(0, -1f, -0.2f, -0.2f)
        }
    }

    /** Media vuelta: hombro libre hacia el aro y el brazo que lanza sube por fuera. */
    private fun hook() {
        val p = c.player
        val k = Pose.smooth(0.0f, 0.18f, p.airTime)
        val drop = Pose.smooth(p.apexTime, p.apexTime * 2f, p.airTime)
        val s = sign(handSide)
        val open = k * (1f - 0.7f * drop)
        o.pelvis(0f, height(18f + 24f * drop), 0f)
        o.turn(Pose.PELVIS, 2f, -26f * s * open, -4f * s * open)
        o.turn(Pose.SPINE, -2f, -14f * s * open, -7f * s * open)
        o.turn(Pose.CHEST, -3f, -12f * s * open, -8f * s * open)
        o.turn(Pose.NECK, -6f, 24f * s * open, 8f * s * open)
        o.turn(Pose.HEAD, -8f, 20f * s * open)
        o.shrug(handSide, 22f * open, 0f)
        air(handSide, 0.06f + 0.26f * open, 0.06f + 0.12f * open, 30f)
        air(otherSide, 0.03f, -0.08f, 44f - 34f * drop)
        torso()
        if (c.hasBall) {
            o.wrist(handSide, c.ball.x + 0.05f * s, c.ball.y - 0.18f, c.ball.z - 0.02f)
            o.fingers(handSide, -0.25f * s, 0.95f, 0.1f)
            o.palm(handSide, 60f)
            c.grip[handSide] = true
        } else {
            variant += 2
            reach(handSide, 0.02f, 0.57f - 0.5f * drop, 0.10f)
            o.fingers(handSide, -1f * s, -0.4f, 0.4f)
        }
        o.elbow(handSide, 1f * s, -0.2f, -0.1f)
        reach(otherSide, 0.30f, 0.0f - 0.16f * drop, 0.18f)
        o.fingers(otherSide, -0.2f * s, 0.9f, 0.4f)
        o.elbow(otherSide, -1f * s, -0.3f, 0.2f)
    }

    // ---------------------------------------------------------------- defensa y juego aéreo

    private fun reachUp(sideGap: Float, raise: Float) {
        val p = c.player
        for (side in 0..1) {
            val s = sign(side)
            p.raisedHand(s, t).sub(p.pos)
            o.wrist(side, t.dot(p.right) * sideGap, (t.y - 0.10f) * raise + c.shoulders[side].y * (1f - raise), t.dot(p.forward))
            o.fingers(side, 0.08f * s, 1f, 0.22f)
            o.elbow(side, 1f * s, -0.4f, 0.3f)
        }
    }

    private fun alleyCatch() {
        val p = c.player
        val curl = Pose.smooth(0.06f, 0.28f, p.airTime)
        o.pelvis(0f, height(16f), 0f)
        o.turn(Pose.PELVIS, -9f * curl)
        o.turn(Pose.SPINE, -9f * curl)
        o.turn(Pose.CHEST, -8f * curl)
        o.turn(Pose.NECK, -4f)
        o.turn(Pose.HEAD, -12f)
        shrugBoth(18f, 5f)
        air(0, 0.06f + 0.34f * curl, -0.10f - 0.20f * curl, 48f)
        air(1, 0.10f + 0.24f * curl, 0.04f, 34f)
        torso()
        reachUp(0.8f, Pose.smooth(0f, 0.16f, p.airTime))
    }

    /** Tapón: del hombro a la punta de los dedos, todo estirado. */
    private fun block() {
        val p = c.player
        val up = Pose.smooth(0f, 0.15f, p.airTime)
        val drop = Pose.smooth(p.apexTime * 1.2f, p.apexTime * 2f, p.airTime)
        o.pelvis(0f, height(12f + 30f * drop), 0f)
        o.turn(Pose.PELVIS, 3f - 7f * up + 8f * drop)
        o.turn(Pose.SPINE, -5f * up + 6f * drop)
        o.turn(Pose.CHEST, -6f * up)
        o.turn(Pose.NECK, -7f)
        o.turn(Pose.HEAD, -8f)
        shrugBoth(24f * up * (1f - 0.6f * drop), 6f)
        air(0, 0.04f + 0.16f * up * (1f - drop), -0.10f - 0.12f * up + 0.14f * drop, 50f - 42f * drop)
        air(1, 0.03f + 0.07f * up * (1f - drop), -0.04f - 0.06f * up + 0.10f * drop, 46f - 38f * drop)
        torso()
        if (c.hasBall) {
            // Rebote cazado en el aire: las dos manos lo aseguran.
            variant += 2
            hold(0.125f)
        } else reachUp(1f, up * (1f - 0.35f * drop))
    }

    /** Zarpazo con giro de hombro y zancada corta. */
    private fun steal() {
        val time = c.player.moveTime
        val strike = Pose.curve(time, 0f, 0f, 0.05f, 0.9f, 0.10f, 1f, 0.20f, 1f, 0.26f, 0.7f)
        locomotion(60f + 12f * strike, 0.5f)
        o.bend(Pose.PELVIS, 13f + 6f * strike, 12f * strike)
        o.bend(Pose.SPINE, 11f + 6f * strike, 12f * strike)
        o.bend(Pose.CHEST, 3f, 16f * strike)
        o.bend(Pose.NECK, -17f, -20f * strike)
        o.shrug(1, -4f, 16f * strike)
        o.foot(1, 0.15f, BodyShape.ANKLE + 0.02f, 0.12f + 0.24f * strike, 0f, 0.2f)
        torso()
        c.session.steals.palm(c.player, t).sub(c.player.pos)
        reach(1, 0.10f, -0.30f, 0.24f)
        val a = Pose.ARMS + Pose.ARM
        o.wrist(
            1, MathUtils.lerp(o.v[a], t.dot(c.player.right), strike), MathUtils.lerp(o.v[a + 1], t.y, strike),
            MathUtils.lerp(o.v[a + 2], t.dot(c.player.forward), strike)
        )
        o.fingers(1, -0.4f, -0.1f, 1f)
        relaxedElbow(1, 0.9f)
        reach(0, 0.26f, -0.22f, 0.04f)
        o.fingers(0, -0.4f, 0.4f, 0.4f)
        relaxedElbow(0, 0.9f)
    }

    /** Carga con el pecho y abrazo por el torso. */
    private fun hardFoul() {
        val k = Pose.curve(c.player.moveTime, 0f, 0f, 0.10f, 1f, 0.30f, 0.9f, 0.5f, 0.4f)
        locomotion(46f + 14f * k, 0.5f)
        o.v[Pose.PELVIS_POS + 2] = 0.08f * k
        o.bend(Pose.PELVIS, 9f + 10f * k, 8f * k)
        o.bend(Pose.SPINE, 8f + 6f * k, 8f * k)
        o.bend(Pose.CHEST, 2f, 6f * k)
        o.bend(Pose.NECK, -13f, -14f * k)
        shrugBoth(6f * k, 18f * k)
        torso()
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.16f - 0.24f * k, -0.14f, 0.30f + 0.18f * k)
            o.fingers(side, -1f * s, 0f, 0.55f)
            o.palm(side, 80f)
            o.elbow(side, 1f * s, -0.2f, 0f)
        }
    }

    /** Pierde pie: brazos que buscan equilibrio. */
    private fun stumble() {
        val p = c.player
        val slipping = p.slip > 0f
        variant = if (slipping) 1 else 0
        val flail = wave(c.clock, 13f)
        locomotion(if (slipping) 66f else 56f, 0.7f)
        o.bend(Pose.PELVIS, if (slipping) -6f else 16f, 0f, 6f * wave(c.clock, 6f) + if (slipping) 12f * c.strideRight else 0f)
        o.bend(Pose.SPINE, if (slipping) 6f else 14f, 0f, -5f * wave(c.clock, 6f))
        o.bend(Pose.NECK, if (slipping) 4f else -14f)
        torso()
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.42f, -0.06f + 0.16f * flail * s, 0.12f + 0.10f * wave(c.clock, 13f, 1.4f) * s)
            o.fingers(side, 1f * s, 0.3f, 0.2f)
            o.elbow(side, 0.5f * s, -1f, -0.3f)
        }
    }

    // ---------------------------------------------------------------- pases

    private fun pass() {
        val load = Pose.curve(c.player.moveTime, 0f, 1f, 0.08f, 0.6f, 0.2f, 0f)
        locomotion(50f, 0.4f)
        o.bend(Pose.PELVIS, 6f)
        o.bend(Pose.SPINE, 9f - 8f * load)
        o.bend(Pose.CHEST, 5f - 8f * load)
        o.bend(Pose.NECK, -10f)
        shrugBoth(3f, 14f * (1f - load))
        torso()
        for (side in 0..1) {
            val s = sign(side)
            o.wrist(side, c.ball.x + 0.13f * s, c.ball.y, c.ball.z - 0.09f)
            o.fingers(side, -0.3f * s, 0f, 1f)
            o.palm(side, 90f)
            o.elbow(side, 1f * s, -0.5f, -0.3f)
            c.grip[side] = true
        }
    }

    /** Brazos estirados hacia el receptor con los pulgares abajo y vuelta suave. */
    private fun passFollow() {
        val back = Pose.smooth(0.16f, 0.46f, c.follow)
        locomotion(42f - 10f * c.run, 0.3f)
        o.bend(Pose.PELVIS, 7f * (1f - back))
        o.bend(Pose.SPINE, 9f * (1f - back))
        o.bend(Pose.NECK, -9f * (1f - back))
        shrugBoth(3f, 16f * (1f - back))
        torso()
        for (side in 0..1) {
            val s = sign(side)
            reach(side, -0.07f + 0.17f * back, -0.05f - 0.30f * back, 0.55f - 0.30f * back)
            o.fingers(side, 0.35f * s, -0.35f, 1f)
            o.elbow(side, 1f * s, -0.4f, -0.4f)
        }
    }

    /** Ofrece el balón bajo y al costado, con el cuerpo de pantalla. */
    private fun handOff() {
        val s = sign(handSide)
        val k = Pose.smooth(0f, 0.16f, c.player.moveTime)
        locomotion(56f, 0.7f)
        o.bend(Pose.PELVIS, 9f, 12f * s * k, 4f * s * k)
        o.bend(Pose.SPINE, 9f, 9f * s * k, 6f * s * k)
        o.bend(Pose.CHEST, 2f, 8f * s * k)
        o.bend(Pose.NECK, -12f, -26f * s * k)
        o.shrug(handSide, -3f, 14f * k)
        torso()
        o.wrist(handSide, c.ball.x - 0.03f * s, c.ball.y - 0.13f, c.ball.z - 0.13f)
        o.fingers(handSide, 0.2f * s, 0.10f, 1f)
        o.palm(handSide, 180f)
        o.elbow(handSide, 0.6f * s, -0.8f, -0.4f)
        o.wrist(otherSide, c.ball.x - 0.10f * s, c.ball.y + 0.13f, c.ball.z - 0.10f)
        o.fingers(otherSide, 0.3f * s, -0.2f, 1f)
        o.elbow(otherSide, -0.9f * s, -0.4f, -0.2f)
        c.grip[0] = true
        c.grip[1] = true
    }

    private fun boardPass() {
        val time = c.player.moveTime
        val flex = Pose.curve(time, 0f, 52f, 0.10f, 72f, 0.24f, 26f)
        o.pelvis(0f, height(flex), 0f)
        o.turn(Pose.PELVIS, 8f)
        o.turn(Pose.SPINE, 0f)
        o.turn(Pose.CHEST, -6f)
        o.turn(Pose.NECK, -8f)
        o.turn(Pose.HEAD, -12f)
        shrugBoth(12f, 6f)
        plant(0.17f, 0.08f, 0.3f)
        torso()
        shootingHands()
    }

    // ---------------------------------------------------------------- en el asfalto

    /** Tumba el cuerpo boca abajo a lo largo de la plancha. [down] 0 en pie y 1 tendido; [hips] altura de la pelvis. */
    private fun lay(down: Float, hips: Float, roll: Float, trail: Float) {
        val p = c.player
        val fallFront = p.fallX * p.forward.x + p.fallZ * p.forward.z
        val fallRight = p.fallX * p.right.x + p.fallZ * p.right.z
        val yaw = atan2(-fallRight, fallFront) * MathUtils.radiansToDegrees * Pose.smooth(0f, 0.6f, down)
        o.pelvis(0f, hips, 0f)
        o.turn(Pose.PELVIS, 80f * down, yaw, roll)
        o.turn(Pose.SPINE, -7f * down)
        o.turn(Pose.CHEST, -9f * down)
        o.turn(Pose.NECK, -22f * down)
        o.turn(Pose.HEAD, -20f * down)
        for (side in 0..1) {
            val s = sign(side)
            val along = -trail + 0.08f * s
            // Los pies quedan al otro lado de la caída y vuelven debajo del cuerpo al levantarse.
            val wide = 0.15f * s
            val x = fallRight * along * down + wide * MathUtils.lerp(1f, fallFront, down)
            val z = fallFront * along * down + wide * MathUtils.lerp(0f, -fallRight, down)
            o.foot(side, x, BodyShape.ANKLE + (0.05f + 0.10f * (0.5f + 0.5f * s) * down) * down, z, 74f * down, 0.25f)
        }
        torso()
    }

    /** Plancha horizontal con los brazos al balón, deslizamiento y giro sobre el costado para levantarse. */
    private fun hustleDive() {
        val p = c.player
        val time = p.moveTime
        val down = Pose.curve(time, 0f, 0.35f, 0.15f, 1f, 0.70f, 1f, 0.92f, 0.45f, Player.DIVE_TIME, 0f)
        val hips = Pose.curve(time, 0f, 0.80f, 0.12f, 0.50f, 0.26f, 0.19f, 0.70f, 0.19f, 0.92f, 0.52f, Player.DIVE_TIME, height(30f))
        val roll = Pose.curve(time, 0.45f, 0f, 0.74f, 34f, Player.DIVE_TIME, 0f)
        lay(down, hips, roll, trail = 0.84f)
        val front = p.fallX * p.forward.x + p.fallZ * p.forward.z
        val right = p.fallX * p.right.x + p.fallZ * p.right.z
        val getUp = Pose.smooth(0.62f, 0.80f, time)
        for (side in 0..1) {
            val s = sign(side)
            val ahead = MathUtils.lerp(1.02f, 0.42f, getUp)
            val gap = MathUtils.lerp(0.11f, 0.27f, getUp) * s
            val rest = Pose.smooth(0.90f, Player.DIVE_TIME, time)
            o.wrist(side, right * ahead + gap * front, MathUtils.lerp(0.20f - 0.13f * Pose.smooth(0.24f, 0.4f, time), 0.70f, rest), front * ahead - gap * right)
            o.fingers(side, right, 0.05f, front)
            o.elbow(side, (front * s), 0.6f, -right * s)
        }
    }

    /**
     * Derribo: 0-0.20 s pierde el equilibrio con los brazos abiertos; hasta 0.45 cae sentado sobre cadera y mano, con las
     * rodillas flexionadas y la barbilla recogida; hasta 0.70 resbala; después apoya una rodilla y una mano y se levanta.
     */
    private fun knockdown() {
        val p = c.player
        val fallFront = p.fallX * p.forward.x + p.fallZ * p.forward.z
        val fallRight = p.fallX * p.right.x + p.fallZ * p.right.z
        val time = if (p.grounded) p.moveTime else min(p.moveTime, 0.16f)
        val end = Player.FALL_TIME
        // Lado que toca primero el suelo.
        val prop = if (fallRight >= 0f) 1 else 0
        val s = sign(prop)
        variant = prop
        // La cadera mira al lado contrario de la caída, sin girar más de lo que da el tronco.
        val turn = Pose.curve(time, 0f, 0.2f, 0.24f, 1f, 0.72f, 1f, end, 0f)
        val yaw = MathUtils.clamp(atan2(fallRight, -fallFront) * MathUtils.radiansToDegrees, -70f, 70f) * turn
        val sin = MathUtils.sinDeg(yaw)
        val cos = MathUtils.cosDeg(yaw)
        fun x(right: Float, front: Float) = right * cos - front * sin
        fun z(right: Float, front: Float) = right * sin + front * cos

        val tilt = Pose.curve(time, 0f, -4f, 0.12f, -17f, 0.20f, -27f, 0.33f, -42f, 0.45f, -46f, 0.70f, -38f, 0.90f, 24f, end, 6f)
        val hips = Pose.curve(time, 0f, height(38f), 0.12f, 0.80f, 0.20f, 0.62f, 0.33f, 0.18f, 0.39f, 0.215f, 0.45f, 0.18f, 0.70f, 0.18f, 0.90f, 0.50f, end, height(30f))
        val side = Pose.curve(time, 0f, 0f, 0.20f, 9f, 0.33f, 15f, 0.70f, 11f, 0.92f, 4f, end, 0f) * s
        val rise = Pose.smooth(0.70f, 0.88f, time)
        val stand = Pose.smooth(0.92f, end, time)
        val down = Pose.smooth(0.16f, 0.33f, time) * (1f - rise)
        o.pelvis(0f, hips, 0f)
        o.turn(Pose.PELVIS, tilt, yaw, side)
        o.turn(Pose.SPINE, 9f * down + 8f * rise * (1f - stand), 0f, -side * 0.35f)
        o.turn(Pose.CHEST, 11f * down, 0f, -side * 0.35f)
        // La nuca nunca va hacia atrás.
        o.turn(Pose.NECK, max(-tilt, 0f) * 0.42f - 16f * rise * (1f - stand), -yaw * 0.3f, -side * 0.2f)
        o.turn(Pose.HEAD, max(-tilt, 0f) * 0.26f - 8f * rise * (1f - stand))

        for (k in 0..1) {
            val q = sign(k)
            // Al levantarse, la pierna del lado de la mano apoya la rodilla y la otra planta el pie.
            val kneeling = k == prop
            val seat = if (kneeling) 0.50f else 0.60f
            val front = Pose.curve(
                time, 0f, 0.04f, 0.10f, if (kneeling) 0.02f else 0.16f, 0.20f, if (kneeling) 0.16f else 0.34f, 0.34f, seat, 0.70f, seat - 0.05f,
                0.90f, if (kneeling) -0.30f else 0.24f, end, 0.03f
            )
            val lift = Pose.curve(time, 0f, 0f, 0.12f, if (kneeling) 0f else 0.10f, 0.26f, if (kneeling) 0.03f else 0.16f, 0.38f, 0f, 0.80f, if (kneeling) 0.06f else 0f, 0.92f, 0.02f, end, 0f)
            val pitch = Pose.curve(time, 0f, 0f, 0.22f, -12f, 0.36f, -10f, 0.70f, 0f, 0.90f, if (kneeling) 62f else 0f, end, 0f)
            val wide = (0.155f + 0.05f * down) * q
            o.foot(k, x(wide, front), BodyShape.ANKLE + lift, z(wide, front), pitch, 0.32f)
        }
        torso()

        val open = Pose.smooth(0f, 0.10f, time)
        val flail = wave(c.clock, 15f)
        for (k in 0..1) {
            val q = sign(k)
            // Reflejo: brazos abiertos en cruz buscando equilibrio.
            reach(k, 0.12f + 0.32f * open, -0.42f + 0.40f * open + 0.05f * flail * q, 0.16f)
            val a = Pose.ARMS + k * Pose.ARM
            if (k == prop) {
                // La mano llega al suelo justo antes que la cadera y luego empuja para ponerse de pie.
                val floor = Pose.smooth(0.16f, 0.29f, time) * (1f - Pose.smooth(0.90f, 1.06f, time))
                val back = MathUtils.lerp(-0.30f, 0.14f, rise)
                val out = 0.34f * q
                o.wrist(k, MathUtils.lerp(o.v[a], x(out, back), floor), MathUtils.lerp(o.v[a + 1], 0.07f, floor), MathUtils.lerp(o.v[a + 2], z(out, back), floor))
                o.fingers(k, x(0.8f * q, -0.4f + rise), MathUtils.lerp(0.5f, 0.02f, floor) - 0.8f * stand, z(0.8f * q, -0.4f + rise))
                o.elbow(k, x(0.5f * q, -0.8f), 0.25f - 0.5f * stand, z(0.5f * q, -0.8f))
            } else {
                // La otra guarda el equilibrio por delante y se apoya en el muslo al subir.
                val settle = Pose.smooth(0.22f, 0.42f, time)
                val lapX = x(0.20f * q, MathUtils.lerp(0.34f, 0.26f, rise))
                val lapZ = z(0.20f * q, MathUtils.lerp(0.34f, 0.26f, rise))
                val lapY = MathUtils.lerp(0.52f, 0.62f, rise)
                val keep = settle * (1f - stand)
                o.wrist(k, MathUtils.lerp(o.v[a], lapX, keep), MathUtils.lerp(o.v[a + 1], lapY, keep), MathUtils.lerp(o.v[a + 2], lapZ, keep))
                o.fingers(k, x(0.3f * q, 0.8f), MathUtils.lerp(0.5f, -0.3f, settle), z(0.3f * q, 0.8f))
                o.elbow(k, 0.9f * q, -0.4f, -0.3f)
            }
            if (stand > 0f) {
                val wx = o.v[a]
                val wy = o.v[a + 1]
                val wz = o.v[a + 2]
                reach(k, 0.20f, -0.34f, 0.24f)
                o.wrist(k, MathUtils.lerp(wx, o.v[a], stand), MathUtils.lerp(wy, o.v[a + 1], stand), MathUtils.lerp(wz, o.v[a + 2], stand))
            }
        }
    }

    /** Puño apretado y grito; con un triple, los dos brazos arriba. */
    private fun celebrate() {
        val time = c.session.match.phaseTime
        val triple = c.session.basketValue == 2
        val up = Pose.smooth(0.02f, 0.20f, time)
        val pump = Pose.curve(time, 0f, 0f, 0.16f, 1f, 0.32f, 0.2f, 0.48f, 1f, 0.66f, 0.3f, 0.85f, 0.7f)
        variant = if (triple) 1 else 0
        locomotion(30f + 18f * pump, 0.4f)
        o.bend(Pose.PELVIS, 2f + 5f * pump, 0f)
        o.bend(Pose.SPINE, if (triple) -7f * up else 4f + 5f * pump, if (triple) 0f else 9f * pump)
        o.bend(Pose.CHEST, if (triple) -6f * up else 2f, if (triple) 0f else 7f * pump)
        o.bend(Pose.NECK, -7f * up, if (triple) 0f else -10f * pump)
        o.bend(Pose.HEAD, -6f * up + 6f * pump)
        shrugBoth(if (triple) 14f * up else 5f * pump, 4f)
        torso()
        for (side in 0..1) {
            val s = sign(side)
            if (triple) {
                reach(side, 0.12f + 0.10f * up, -0.45f + (0.86f + 0.07f * pump) * up, 0.18f)
                o.fingers(side, 0.1f * s, 1f, 0.1f)
                o.elbow(side, 0.9f * s, -0.5f, 0.1f)
            } else if (side == 1) {
                reach(1, 0.10f, -0.05f - 0.24f * pump, 0.30f - 0.06f * pump)
                o.fingers(1, -0.3f, 0.9f, 0.4f)
                o.elbow(1, 0.6f, -1f, -0.5f)
                o.palm(1, 120f)
            } else {
                reach(0, 0.24f, -0.36f, 0.06f - 0.06f * pump)
                o.fingers(0, -0.2f, -0.6f, 0.7f)
                relaxedElbow(0, 0.9f)
            }
        }
    }

    companion object {
        /** Fin del resbalón de un derribo y comienzo de la incorporación. */
        const val SLIDE_END = 0.70f
        private const val PALM_GAP = 0.145f

        /** Carga del mate: 1 con el balón tras la cabeza y 0 ya sobre el aro. */
        fun dunkLoad(p: Player, twoHands: Boolean): Float =
            Pose.smooth(0.05f, 0.22f, p.airTime) * (1f - Pose.smooth(p.apexTime - 0.17f, p.apexTime - 0.03f, p.airTime)) *
                if (twoHands) 0.62f else 1f
    }
}
