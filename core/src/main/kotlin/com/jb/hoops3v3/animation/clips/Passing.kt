package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.Ease
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose

import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

// Pases y reacciones: 40 a 46.

/** Paso al frente, brazos estirados y pulgares hacia abajo. [low] manda el pase al suelo. */
open class PassSnap(private val low: Boolean) : Motion() {
    private val windup = KeyframeCurve(0f, 1f, 0.08f, 0.6f, 0.2f, 0f)

    private fun ClipRig.back() = smooth(0.16f, 0.46f, follow)

    override fun ClipRig.lower() {
        val k = windup.at(p.moveTime)
        locomotion((if (low) 66f else 52f) - 6f * run, 0.4f)
        o.bend(Pose.PELVIS, (if (low) 13f else 7f) * (1f - 0.4f * k))
        if (run > 0.5f) return
        // Paso corto hacia el receptor.
        val a = Pose.LEGS + hand * Pose.LEG
        o.foot(hand, o.v[a], o.v[a + 1], o.v[a + 2] + 0.26f * (1f - 0.5f * k), -5f, 0.2f)
    }

    override fun ClipRig.torso() {
        val k = if (hasBall) windup.at(p.moveTime) else 0f
        val out = 1f - back()
        o.turn(Pose.SPINE, ((if (low) 17f else 11f) - 10f * k) * out)
        o.turn(Pose.CHEST, (6f - 10f * k) * out)
        o.turn(Pose.NECK, (if (low) -18f else -11f) * out)
        shrugBoth(3f, 17f * (1f - k) * out)
    }

    override fun ClipRig.arms() {
        val back = back()
        for (side in 0..1) {
            val s = sign(side)
            if (hasBall) {
                o.wrist(side, ball.x + 0.13f * s, ball.y, ball.z - 0.09f)
                o.fingers(side, -0.3f * s, if (low) -0.3f else 0f, 1f)
                o.palm(side, 90f)
                grip[side] = true
            } else {
                reach(side, -0.07f + 0.17f * back, (if (low) -0.34f else -0.03f) * (1f - back) - 0.35f * back, (if (low) 0.46f else 0.57f) * (1f - back) + 0.24f * back)
                o.fingers(side, 0.35f * s, if (low) -0.8f else -0.35f, 1f)
                o.palm(side, -60f * (1f - back))
            }
            o.elbow(side, 1f * s, -0.4f, -0.4f)
        }
    }

    override fun ClipRig.upperBranch() = if (hasBall) 0 else 1
}

object PassChestSnap : PassSnap(low = false)

object PassBounceLow : PassSnap(low = true)

/** Por encima de la cabeza contra el tablero, de puntillas y con latigazo de muñecas. */
object PassOverheadLob : Motion() {
    private val FLEX = KeyframeCurve(0f, 52f, 0.09f, 76f, 0.20f, 18f)

    override fun ClipRig.lower() {
        o.pelvis(0f, height(FLEX.at(p.moveTime)), 0f)
        o.turn(Pose.PELVIS, 8f)
        plant(0.17f, 0.10f, 0.8f * smooth(0.10f, 0.18f, p.moveTime))
    }

    override fun ClipRig.torso() {
        val out = 1f - smooth(0.30f, 0.55f, follow)
        val whip = if (hasBall) 0f else smooth(0f, 0.12f, follow) * out
        o.turn(Pose.SPINE, (-6f + 14f * whip) * out)
        o.turn(Pose.CHEST, (-9f + 14f * whip) * out)
        o.turn(Pose.NECK, -8f * out)
        o.turn(Pose.HEAD, -13f * out)
        shrugBoth(16f * out, 7f)
    }

    override fun ClipRig.arms() {
        if (hasBall) {
            for (side in 0..1) {
                val s = sign(side)
                o.wrist(side, ball.x + 0.13f * s, ball.y - 0.03f, ball.z - 0.09f)
                o.fingers(side, -0.2f * s, 0.8f, 0.4f)
                o.palm(side, 80f)
                o.elbow(side, 0.8f * s, -0.4f, 0.7f)
                grip[side] = true
            }
            return
        }
        val back = smooth(0.24f, 0.55f, follow)
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.02f + 0.08f * back, 0.48f - 0.90f * back, 0.34f - 0.14f * back)
            o.fingers(side, 0.3f * s, 0.8f - 1.6f * smooth(0f, 0.12f, follow), 0.8f)
            o.elbow(side, 0.9f * s, -0.4f, 0.4f)
        }
    }

    override fun ClipRig.upperBranch() = if (hasBall) 0 else 1
}

/** Ofrece el balón bajo y al costado, con el cuerpo de pantalla. */
object HandoffPitch : Motion() {
    private fun ClipRig.offer() = smooth(0f, 0.16f, p.moveTime)

    override fun ClipRig.lower() {
        val s = sign(hand)
        val k = offer()
        locomotion(62f, 0.8f)
        o.bend(Pose.PELVIS, 11f, 13f * s * k, 5f * s * k)
    }

    override fun ClipRig.torso() {
        val s = sign(hand)
        val k = offer()
        o.turn(Pose.SPINE, 11f, 10f * s * k, 7f * s * k)
        o.turn(Pose.CHEST, 2f, 9f * s * k)
        o.turn(Pose.NECK, -12f, -28f * s * k)
        o.shrug(hand, -3f, 16f * k)
    }

    override fun ClipRig.arms() {
        val s = sign(hand)
        o.wrist(hand, ball.x - 0.03f * s, ball.y - 0.13f, ball.z - 0.13f)
        o.fingers(hand, 0.2f * s, 0.10f, 1f)
        o.palm(hand, 180f)
        o.elbow(hand, 0.6f * s, -0.8f, -0.4f)
        o.wrist(free, ball.x - 0.10f * s, ball.y + 0.13f, ball.z - 0.10f)
        o.fingers(free, 0.3f * s, -0.2f, 1f)
        o.elbow(free, -0.9f * s, -0.4f, -0.2f)
        grip[0] = true
        grip[1] = true
    }
}

/** Las manos salen a por el pase, lo amortiguan contra el pecho y acaba en triple amenaza. */
object CatchAbsorb : Motion() {
    private val GIVE = KeyframeCurve(0f, 0.2f, 0.08f, 1f, 0.26f, 0f)

    override fun ClipRig.lower() {
        val k = if (hasBall) GIVE.at(session.handler.heldClock) else 0f
        locomotion(44f + 16f * k, 0.45f)
        o.bend(Pose.PELVIS, 8f - 5f * k)
        o.v[Pose.PELVIS_POS + 2] -= 0.05f * k
    }

    override fun ClipRig.torso() {
        val k = if (hasBall) GIVE.at(session.handler.heldClock) else 0f
        o.turn(Pose.SPINE, 9f - 4f * k)
        o.turn(Pose.CHEST, 3f + 9f * k)
        o.turn(Pose.NECK, -10f + 6f * k)
        shrugBoth(4f + 5f * k, if (hasBall) 2f else 15f)
    }

    override fun ClipRig.arms() {
        if (hasBall) {
            hold(elbows = 0.2f)
            return
        }
        val up = smooth(0f, 0.16f, upperClock)
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.08f, -0.20f, 0.34f)
            o.elbow(side, 0.9f * s, -0.6f, -0.3f)
            point(side, ball.x + 0.13f * s, ball.y, ball.z, 0.06f, up * smooth(4.5f, 1.4f, ball.dst(shoulder(side))))
            o.fingers(side, -0.1f * s, 0.8f, 0.6f)
        }
    }

    override fun ClipRig.upperBranch() = if (hasBall) 1 else 0
}

/** Pierde pie: las suelas patinan y los brazos buscan equilibrio. */
object AnkleBreakerStumble : Motion() {
    override fun ClipRig.lower() {
        val sway = wave(6f)
        locomotion(74f + 5f * sway, 0.8f)
        o.bend(Pose.PELVIS, -9f, 0f, 7f * sway + 14f * strideRight)
        // Un pie se escapa hacia fuera.
        val lost = if (strideRight > 0f) 1 else 0
        o.v[Pose.LEGS + lost * Pose.LEG] += 0.13f * sign(lost) * smooth(0f, 0.12f, lowerClock)
        contact[lost] = false
    }

    override fun ClipRig.torso() {
        val sway = wave(6f)
        o.turn(Pose.SPINE, 13f, 0f, -8f * sway)
        o.turn(Pose.CHEST, 7f, 6f * sway)
        o.turn(Pose.NECK, 5f)
        shrugBoth(12f, 0f)
    }

    override fun ClipRig.arms() {
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.44f, 0.02f + 0.18f * wave(12f) * s, 0.12f + 0.12f * wave(12f, 1.4f) * s)
            o.fingers(side, 1f * s, 0.3f, 0.2f)
            o.elbow(side, 0.5f * s, -1f, -0.3f)
        }
    }

    override fun ClipRig.lowerBranch() = if (strideRight > 0f) 1 else 0
    override fun ClipRig.upperBranch() = 0
}

/**
 * Derribo: 0-0.20 s pierde el equilibrio con los brazos abiertos; hasta 0.45 cae sentado sobre cadera y mano; hasta 0.70
 * resbala; después apoya una rodilla y una mano y se levanta empujando.
 */
object KnockdownNatural : Motion() {
    private const val END = Player.FALL_TIME
    private const val STANDING = 0.99f
    private val TURN = KeyframeCurve(0f, 0.2f, 0.24f, 1f, 0.72f, 1f, END, 0f)
    private val TILT = KeyframeCurve(0f, -4f, 0.12f, -17f, 0.20f, -27f, 0.33f, -42f, 0.45f, -46f, 0.70f, -38f, 0.90f, 24f, END, 6f)
    private val HIPS = KeyframeCurve(0f, 0.97f, 0.12f, 0.80f, 0.20f, 0.62f, 0.33f, 0.18f, 0.39f, 0.215f, 0.45f, 0.18f, 0.70f, 0.18f, 0.90f, 0.50f, END, STANDING)
    private val SIDE = KeyframeCurve(0f, 0f, 0.20f, 9f, 0.33f, 15f, 0.70f, 11f, 0.92f, 4f, END, 0f)

    // Al levantarse, la pierna del lado de la mano apoya la rodilla y la otra planta el pie.
    private val KNEEL_FRONT = KeyframeCurve(0f, 0.04f, 0.10f, 0.02f, 0.20f, 0.16f, 0.34f, 0.50f, 0.70f, 0.45f, 0.90f, -0.30f, END, 0.03f)
    private val PLANT_FRONT = KeyframeCurve(0f, 0.04f, 0.10f, 0.16f, 0.20f, 0.34f, 0.34f, 0.60f, 0.70f, 0.55f, 0.90f, 0.24f, END, 0.03f)
    private val KNEEL_LIFT = KeyframeCurve(0f, 0f, 0.12f, 0f, 0.26f, 0.03f, 0.38f, 0f, 0.80f, 0.06f, 0.92f, 0.02f, END, 0f)
    private val PLANT_LIFT = KeyframeCurve(0f, 0f, 0.12f, 0.10f, 0.26f, 0.16f, 0.38f, 0f, 0.80f, 0f, 0.92f, 0.02f, END, 0f)
    private val KNEEL_PITCH = KeyframeCurve(0f, 0f, 0.22f, -12f, 0.36f, -10f, 0.70f, 0f, 0.90f, 62f, END, 0f)
    private val PLANT_PITCH = KeyframeCurve(0f, 0f, 0.22f, -12f, 0.36f, -10f, 0.70f, 0f, END, 0f)

    private fun ClipRig.time() = if (p.grounded) p.moveTime else min(p.moveTime, 0.16f)
    private fun ClipRig.fallRight() = p.fallX * p.right.x + p.fallZ * p.right.z
    private fun ClipRig.fallFront() = p.fallX * p.forward.x + p.fallZ * p.forward.z

    /** Lado que toca primero el suelo. */
    private fun ClipRig.prop() = if (fallRight() >= 0f) 1 else 0

    /** La cadera mira al lado contrario de la caída, sin girar más de lo que da el tronco. */
    private fun ClipRig.yaw(): Float =
        MathUtils.clamp(atan2(fallRight(), -fallFront()) * MathUtils.radiansToDegrees, -70f, 70f) * TURN.at(time())

    private fun rise(time: Float) = smooth(0.70f, 0.88f, time)
    private fun stand(time: Float) = smooth(0.92f, END, time)

    override fun ClipRig.lower() {
        val time = time()
        val prop = prop()
        val yaw = yaw()
        val sin = MathUtils.sinDeg(yaw)
        val cos = MathUtils.cosDeg(yaw)
        val down = smooth(0.16f, 0.33f, time) * (1f - rise(time))
        o.pelvis(0f, HIPS.at(time), 0f)
        o.turn(Pose.PELVIS, TILT.at(time), yaw, SIDE.at(time) * sign(prop))
        for (k in 0..1) {
            val kneeling = k == prop
            val front = (if (kneeling) KNEEL_FRONT else PLANT_FRONT).at(time)
            val lift = (if (kneeling) KNEEL_LIFT else PLANT_LIFT).at(time)
            val pitch = (if (kneeling) KNEEL_PITCH else PLANT_PITCH).at(time)
            val wide = (0.155f + 0.05f * down) * sign(k)
            o.foot(k, wide * cos - front * sin, BodyShape.ANKLE + lift, wide * sin + front * cos, pitch, 0.32f)
        }
    }

    override fun ClipRig.torso() {
        val time = time()
        val tilt = max(-TILT.at(time), 0f)
        val side = SIDE.at(time) * sign(prop())
        val rise = rise(time) * (1f - stand(time))
        val down = smooth(0.16f, 0.33f, time) * (1f - rise(time))
        o.turn(Pose.SPINE, 9f * down + 8f * rise, 0f, -side * 0.35f)
        o.turn(Pose.CHEST, 11f * down, 0f, -side * 0.35f)
        // La nuca nunca va hacia atrás.
        o.turn(Pose.NECK, tilt * 0.42f - 16f * rise, -yaw() * 0.3f, -side * 0.2f)
        o.turn(Pose.HEAD, tilt * 0.26f - 8f * rise)
    }

    override fun ClipRig.arms() {
        val time = time()
        val prop = prop()
        val yaw = yaw()
        val sin = MathUtils.sinDeg(yaw)
        val cos = MathUtils.cosDeg(yaw)
        val rise = rise(time)
        val stand = stand(time)
        val open = smooth(0f, 0.10f, time)
        val flail = wave(15f)
        for (k in 0..1) {
            val q = sign(k)
            // Reflejo: brazos abiertos en cruz buscando equilibrio.
            reach(k, 0.12f + 0.32f * open, -0.42f + 0.40f * open + 0.05f * flail * q, 0.16f)
            if (k == prop) {
                // La mano llega al suelo justo antes que la cadera y luego empuja para ponerse de pie.
                val floor = smooth(0.16f, 0.29f, time) * (1f - smooth(0.90f, 1.06f, time))
                val back = MathUtils.lerp(-0.30f, 0.14f, rise)
                val out = 0.34f * q
                pull(k, out * cos - back * sin, 0.07f, out * sin + back * cos, floor)
                val fx = 0.8f * q
                val fz = -0.4f + rise
                o.fingers(k, fx * cos - fz * sin, MathUtils.lerp(0.5f, 0.02f, floor) - 0.8f * stand, fx * sin + fz * cos)
                o.elbow(k, 0.5f * q * cos + 0.8f * sin, 0.25f - 0.5f * stand, 0.5f * q * sin - 0.8f * cos)
            } else {
                // La otra guarda el equilibrio por delante y se apoya en el muslo al subir.
                val settle = smooth(0.22f, 0.42f, time)
                val lx = 0.20f * q
                val lz = MathUtils.lerp(0.34f, 0.26f, rise)
                pull(k, lx * cos - lz * sin, MathUtils.lerp(0.52f, 0.62f, rise), lx * sin + lz * cos, settle * (1f - stand))
                o.fingers(k, 0.3f * q * cos - 0.8f * sin, MathUtils.lerp(0.5f, -0.3f, settle), 0.3f * q * sin + 0.8f * cos)
                o.elbow(k, 0.9f * q, -0.4f, -0.3f)
            }
            if (stand > 0f) {
                val a = Pose.ARMS + k * Pose.ARM
                val x = o.v[a]
                val y = o.v[a + 1]
                val z = o.v[a + 2]
                reach(k, 0.20f, -0.34f, 0.24f)
                pull(k, x, y, z, 1f - stand)
            }
        }
    }

    override fun ClipRig.lowerBranch() = prop()
    override fun ClipRig.upperBranch() = prop()
}

/** Tres versiones automáticas: brazos y dedos al cielo tras un triple, golpes en el pecho tras un mate y puño en alto con el resto. */
object CelebrationStreet : Motion() {
    private val PUMP = KeyframeCurve(0f, 0f, 0.16f, 1f, 0.32f, 0.2f, 0.48f, 1f, 0.66f, 0.3f, 0.85f, 1f, 1.05f, 0.5f)

    const val TRIPLE = 0
    const val DUNK = 1
    const val FIST = 2

    fun ClipRig.kind() = when {
        session.basketMove == Move.DUNK || session.basketMove == Move.OOP -> DUNK
        session.basketValue == 2 -> TRIPLE
        else -> FIST
    }

    private fun ClipRig.pump() = PUMP.at(session.match.phaseTime)
    private fun ClipRig.up() = smooth(0.02f, 0.22f, session.match.phaseTime)

    override fun ClipRig.lower() {
        val pump = pump()
        val kind = kind()
        locomotion((if (kind == DUNK) 48f else 30f) + 16f * pump, if (kind == DUNK) 0.9f else 0.4f)
        o.bend(Pose.PELVIS, if (kind == DUNK) 9f else 2f + 5f * pump, if (kind == FIST) -8f * pump else 0f)
    }

    override fun ClipRig.torso() {
        val up = up()
        val pump = pump()
        when (kind()) {
            TRIPLE -> {
                o.turn(Pose.SPINE, -8f * up)
                o.turn(Pose.CHEST, -7f * up, 0f, 4f * wave(5f))
                o.turn(Pose.NECK, -8f * up)
                o.turn(Pose.HEAD, -8f * up + 6f * pump)
                shrugBoth(16f * up, 4f)
            }
            DUNK -> {
                o.turn(Pose.SPINE, 6f * pump)
                o.turn(Pose.CHEST, -9f * up + 9f * pump, 6f * (pump - 0.5f))
                o.turn(Pose.NECK, 3f + 6f * pump)
                o.turn(Pose.HEAD, -12f * up + 8f * pump)
                shrugBoth(10f * up, -8f + 10f * pump)
            }
            else -> {
                o.turn(Pose.SPINE, -3f + 5f * pump, 10f * up)
                o.turn(Pose.CHEST, -4f * up, 9f * up, -6f * up)
                o.turn(Pose.NECK, -7f * up, -12f * up)
                o.turn(Pose.HEAD, -9f * up)
                o.shrug(1, 20f * up, 4f)
            }
        }
    }

    override fun ClipRig.arms() {
        val up = up()
        val pump = pump()
        val kind = kind()
        for (side in 0..1) {
            val s = sign(side)
            when {
                kind == TRIPLE -> {
                    reach(side, 0.12f + 0.12f * up, -0.45f + (0.88f + 0.07f * pump) * up, 0.16f)
                    o.fingers(side, 0.1f * s, 1f, 0.1f)
                    o.elbow(side, 0.9f * s, -0.5f, 0.1f)
                }
                kind == DUNK -> {
                    // Alterna los puños contra el pecho.
                    val hit = if (side == 1) pump else 1f - pump
                    reach(side, 0.18f - 0.30f * hit * up, -0.30f + 0.12f * hit * up, 0.40f - 0.20f * hit * up)
                    o.fingers(side, -1f * s, 0.2f, 0.1f)
                    o.palm(side, 90f)
                    o.elbow(side, 1f * s, -0.1f, 0.1f)
                }
                side == 1 -> {
                    reach(1, 0.10f, -0.30f + (0.78f + 0.08f * pump) * up, 0.16f)
                    o.fingers(1, 0f, 1f, -0.1f)
                    o.elbow(1, 0.9f, -0.5f, 0.2f)
                    o.palm(1, 60f)
                }
                else -> {
                    reach(0, 0.26f, -0.36f, 0.04f - 0.06f * pump)
                    o.fingers(0, -0.2f, -0.6f, 0.7f)
                    relaxedElbow(0, 0.9f)
                }
            }
        }
    }

    override fun ClipRig.lowerBranch() = kind()
    override fun ClipRig.upperBranch() = kind()
}
