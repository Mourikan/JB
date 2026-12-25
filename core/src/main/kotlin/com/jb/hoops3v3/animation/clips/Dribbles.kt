package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.Ease
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose

import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// Bote y fintas: 8 a 18.

/** Parado con el balón vivo: el cuerpo baila sobre el bote y mide al defensor. */
object SizeUpBounce : Motion() {
    private fun ClipRig.roll() = wave(2.2f, p.index * 0.7f)
    private fun ClipRig.beat() = wave(4.4f, p.index * 1.3f)

    override fun ClipRig.lower() {
        val roll = roll()
        locomotion(62f + 7f * abs(roll) + 6f * pound, 0.55f)
        o.v[Pose.PELVIS_POS] = 0.06f * roll
        o.bend(Pose.PELVIS, 11f, sign(free) * 8f + 5f * roll, 4f * roll)
        // La pierna sin peso levanta el talón a compás.
        for (side in 0..1) {
            val light = max(-roll * sign(side), 0f)
            o.foot(side, 0.225f * sign(side), BodyShape.ANKLE, if (side == free) 0.12f else -0.06f, 18f * light, 0.4f)
            contact[side] = true
        }
    }

    override fun ClipRig.torso() {
        val f = sign(free)
        val roll = roll()
        val beat = beat()
        o.turn(Pose.SPINE, 9f + 3f * pound, f * 5f - 4f * roll, -4.5f * roll)
        o.turn(Pose.CHEST, 2f, f * 5f + 8f * beat, -4f * roll)
        o.turn(Pose.NECK, -13f - 3f * pound, -f * 9f - 4f * beat, 2f * roll)
        o.turn(Pose.HEAD, 4f * pound, -f * 4f - 4f * beat, 3f * roll)
        o.shrug(hand, 5f - 12f * pound, 6f)
        o.shrug(free, 3f + 5f * roll * f, 8f)
    }

    override fun ClipRig.arms() {
        reach(free, 0.26f, -0.20f + 0.05f * beat(), 0.28f + 0.03f * roll())
        o.fingers(free, 0.35f * sign(free), 0.5f, 0.75f)
        relaxedElbow(free, 1f)
        followDribble()
    }
}

object DribbleCruise : Motion() {
    override fun ClipRig.lower() {
        locomotion(46f - 10f * run, 0.25f * (1f - run))
        o.bend(Pose.PELVIS, 6f + 3f * run, sign(free) * 5f)
    }

    override fun ClipRig.torso() {
        val f = sign(free)
        o.turn(Pose.SPINE, 6f + 3f * run + 2f * pound, f * 4f, -f * 2.5f)
        o.turn(Pose.CHEST, 3f, f * 4f, -f * 2.5f)
        o.turn(Pose.NECK, -9f - 5f * run, -f * 7f)
        // El hombro que bota sube y baja con el balón.
        o.shrug(hand, 4f - 11f * pound, 8f)
        o.shrug(free, 2f, 8f)
    }

    override fun ClipRig.arms() {
        val f = sign(free)
        val swing = cos((cycle + if (free == 1) 0.5f else 0f) * MathUtils.PI2) * run
        reach(free, 0.18f - 0.06f * run, -0.27f + 0.06f * abs(swing), 0.24f + 0.20f * swing)
        o.fingers(free, 0.2f * f, 0.45f, 0.8f)
        relaxedElbow(free, 0.8f)
        followDribble()
    }
}

/** Pegado al suelo atacando la pintura, con el antebrazo libre por delante del defensor. */
object DribbleLowAttack : Motion() {
    override fun ClipRig.lower() {
        locomotion(80f - 12f * run, 0.75f - 0.35f * run)
        o.bend(Pose.PELVIS, 16f, sign(free) * 13f)
    }

    override fun ClipRig.torso() {
        val f = sign(free)
        o.turn(Pose.SPINE, 15f + 3f * pound, f * 10f, -f * 3f)
        o.turn(Pose.CHEST, 4f, f * 9f, -f * 3f)
        o.turn(Pose.NECK, -20f, -f * 17f)
        o.turn(Pose.HEAD, -8f, -f * 6f)
        o.shrug(hand, 2f - 9f * pound, 6f)
        o.shrug(free, 7f, 12f)
    }

    override fun ClipRig.arms() {
        val f = sign(free)
        reach(free, 0.30f, -0.04f, 0.26f)
        o.fingers(free, -0.2f * f, 0.9f, 0.45f)
        o.elbow(free, 1f * f, -0.25f, 0.35f)
        followDribble(low = true)
    }
}

/** Hombros que venden el lado viejo, cadera que ya va al nuevo y balón a ras de rodilla. */
object CrossoverKiller : Motion() {
    private val DIP = KeyframeCurve(0f, 0.35f, 0.08f, 1f, 0.17f, 0.9f, 0.32f, 0.25f)
    private val SELL = KeyframeCurve(0f, -1f, 0.08f, -0.7f, 0.18f, 1f, 0.32f, 0.6f)

    private fun ClipRig.side() = MathUtils.clamp(p.burst.dot(p.right), -1f, 1f)

    override fun ClipRig.lower() {
        val k = DIP.at(p.moveTime)
        val side = side()
        locomotion(50f + 38f * k, 0.8f * k)
        o.v[Pose.PELVIS_POS] = 0.12f * side * k
        o.bend(Pose.PELVIS, 13f * k, -10f * side * SELL.at(p.moveTime), 11f * side * k)
    }

    override fun ClipRig.torso() {
        val k = DIP.at(p.moveTime)
        val s = side() * SELL.at(p.moveTime)
        o.turn(Pose.SPINE, 15f * k, -10f * s, 11f * s)
        o.turn(Pose.CHEST, 4f, -9f * s, 8f * s)
        o.turn(Pose.NECK, -17f * k, 13f * s, -11f * s)
        o.turn(Pose.HEAD, -4f, 5f * s)
    }

    override fun ClipRig.arms() = swapHands(smooth(0.02f, 0.15f, p.moveTime), -0.55f)
}

/** Zancada abierta en el sitio y balón por debajo de la cadera. */
object BetweenTheLegs : Motion() {
    private val OPEN = KeyframeCurve(0f, 0.30f, 0.09f, 1f, 0.20f, 1f, 0.31f, 0.2f)

    override fun ClipRig.lower() {
        val k = OPEN.at(p.moveTime)
        val s = sign(hand)
        locomotion(50f + 18f * k, 0.5f)
        o.bend(Pose.PELVIS, 13f * k, -9f * s * k, 5f * s * k)
        for (side in 0..1) {
            // Delante, la pierna del lado al que llega el balón.
            val a = Pose.LEGS + side * Pose.LEG
            val lead = if (side == hand) 1f else -1f
            o.foot(
                side, MathUtils.lerp(o.v[a], 0.20f * sign(side), k), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, k),
                MathUtils.lerp(o.v[a + 2], 0.38f * lead, k), MathUtils.lerp(o.v[a + 3], if (lead < 0f) 30f else 0f, k), 0.45f
            )
        }
    }

    override fun ClipRig.torso() {
        val k = OPEN.at(p.moveTime)
        val s = sign(hand)
        o.turn(Pose.SPINE, 15f * k, -6f * s * k, 6f * s * k)
        o.turn(Pose.CHEST, 5f)
        o.turn(Pose.NECK, -21f * k, 11f * s * k, -6f * s * k)
    }

    override fun ClipRig.arms() = swapHands(smooth(0.07f, 0.20f, p.moveTime), -0.7f)
}

/** En carrera: la mano rodea la cadera y el hombro contrario se adelanta. */
object BehindTheBack : Motion() {
    private val SINK = KeyframeCurve(0f, 0.2f, 0.12f, 1f, 0.22f, 0.9f, 0.34f, 0.1f)
    private val WRAP = KeyframeCurve(0f, 0f, 0.13f, 1f, 0.34f, -0.3f)

    override fun ClipRig.lower() {
        val k = SINK.at(p.moveTime)
        val s = sign(hand)
        locomotion(46f + 13f * k, 0.3f)
        o.bend(Pose.PELVIS, 8f * k, 7f * s * WRAP.at(p.moveTime), 6f * s * k)
    }

    override fun ClipRig.torso() {
        val k = SINK.at(p.moveTime)
        val w = WRAP.at(p.moveTime)
        val s = sign(hand)
        o.turn(Pose.SPINE, 7f * k, 11f * s * w, 4f * s * k)
        o.turn(Pose.CHEST, 2f, 15f * s * w)
        o.turn(Pose.NECK, -12f * k, -24f * s * w, -4f * s * k)
    }

    override fun ClipRig.arms() {
        val u = smooth(0.12f, 0.21f, p.moveTime)
        for (side in 0..1) {
            val s = sign(side)
            val w = if (side == hand) u else 1f - u
            reach(side, 0.24f, -0.34f, 0.16f)
            pull(side, ball.x + 0.10f * s, ball.y + 0.05f, ball.z - 0.08f, w)
            o.fingers(side, -0.8f * s, -0.5f, 0.2f)
            o.elbow(side, 0.9f * s, 0.1f, -0.8f)
            grip[side] = w > 0.5f
        }
    }
}

/**
 * El balón se va lejos con una sola mano, como si se escapara, y la otra cruza todo el cuerpo para arrancarlo al lado
 * contrario. La mano de [Player.handSide] ya es la que lo recupera.
 */
object Shammgod : Motion() {
    private val BAIT = KeyframeCurve(0f, 0f, 0.13f, 1f, 0.20f, 0.9f, 0.32f, -0.7f, 0.46f, 0f)
    private val SINK = KeyframeCurve(0f, 0.3f, 0.14f, 1f, 0.30f, 0.85f, 0.46f, 0.15f)

    override fun ClipRig.lower() {
        val k = SINK.at(p.moveTime)
        val out = -sign(hand) * BAIT.at(p.moveTime)
        locomotion(50f + 36f * k, 0.5f)
        o.v[Pose.PELVIS_POS] = 0.12f * out
        o.v[Pose.PELVIS_POS + 2] += 0.06f * k
        o.bend(Pose.PELVIS, 17f * k, -9f * out, 10f * out)
        // Zancada larga hacia el lado del engaño.
        val a = Pose.LEGS + free * Pose.LEG
        val w = smooth(0.02f, 0.10f, p.moveTime) * (1f - smooth(0.20f, 0.32f, p.moveTime))
        o.foot(
            free, MathUtils.lerp(o.v[a], 0.30f * sign(free), w), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, w),
            MathUtils.lerp(o.v[a + 2], 0.40f, w), MathUtils.lerp(o.v[a + 3], -6f, w), 0.3f
        )
    }

    override fun ClipRig.torso() {
        val k = SINK.at(p.moveTime)
        val out = -sign(hand) * BAIT.at(p.moveTime)
        o.turn(Pose.SPINE, 17f * k, -13f * out, 11f * out)
        o.turn(Pose.CHEST, 7f * k, -17f * out, 7f * out)
        o.turn(Pose.NECK, -22f * k, 16f * out, -10f * out)
        o.turn(Pose.HEAD, -7f * k, 8f * out)
        shrugBoth(2f, 16f * k)
    }

    override fun ClipRig.arms() {
        val yank = smooth(Player.SHAMMGOD_YANK - 0.06f, Player.SHAMMGOD_YANK + 0.01f, p.moveTime)
        val old = free
        reach(old, 0.22f, -0.12f, 0.30f)
        o.elbow(old, 0.8f * sign(old), -0.3f, -0.6f)
        point(old, ball.x, ball.y + 0.05f, ball.z, 0.13f, 1f - yank)
        o.fingers(old, 0.35f * sign(old), -0.25f, 1f)
        grip[old] = yank < 0.5f
        // La otra espera pegada al pecho y sale como un látigo.
        reach(hand, -0.02f, -0.24f, 0.32f)
        o.elbow(hand, 0.8f * sign(hand), -0.1f, -0.6f)
        pull(hand, ball.x + 0.12f * -sign(hand) * (1f - smooth(0.24f, 0.36f, p.moveTime)), ball.y + 0.08f, ball.z - 0.05f, yank)
        o.fingers(hand, -0.8f * sign(hand), -0.35f, 0.7f)
        grip[hand] = yank >= 0.5f
    }
}

/** Frena, se yergue y mira al aro como si fuera a tirar; luego cae otra vez sobre el bote. */
object HesiStutter : Motion() {
    private val RISE = KeyframeCurve(0f, 0f, 0.10f, 1f, 0.22f, 1f, 0.36f, 0f)

    override fun ClipRig.lower() {
        val up = RISE.at(p.moveTime)
        locomotion(50f - 30f * up, 0.3f)
        // Pasitos cortos de duda.
        val patter = abs(sin(p.moveTime / Dribble.HESI_PULL.time * MathUtils.PI * 3f)) * up
        o.v[Pose.LEGS + 1 + (if (sin(p.moveTime * 26f) > 0f) 0 else Pose.LEG)] += 0.05f * patter
        o.bend(Pose.PELVIS, 10f - 11f * up, sign(free) * 4f)
    }

    override fun ClipRig.torso() {
        val up = RISE.at(p.moveTime)
        o.turn(Pose.SPINE, 9f - 15f * up)
        o.turn(Pose.CHEST, 2f - 10f * up)
        o.turn(Pose.NECK, -13f + 5f * up)
        o.turn(Pose.HEAD, -17f * up)
        shrugBoth(14f * up, 4f)
    }

    override fun ClipRig.arms() {
        val up = RISE.at(p.moveTime)
        // La mano libre sube como si fuera a guiar el tiro.
        reach(free, 0.20f - 0.12f * up, -0.24f + 0.26f * up, 0.28f)
        o.fingers(free, 0f, 0.6f + 0.4f * up, 0.7f)
        relaxedElbow(free, 0.9f)
        followDribble()
    }
}

/** Vuelta completa sobre el pie de pivote: balón pegado a la cadera y codo libre protegiendo. */
object SpinMove360 : Motion() {
    private val SINK = KeyframeCurve(0f, 0.2f, 0.10f, 1f, 0.34f, 1f, 0.46f, 0.2f)

    override fun ClipRig.lower() {
        val k = SINK.at(p.moveTime)
        locomotion(50f + 22f * k, 0.6f)
        o.bend(Pose.PELVIS, 13f * k, 0f, 7f * sign(hand) * k)
        // Pasos cortos de pivote alrededor del centro.
        val tap = abs(sin(p.moveTime / Dribble.SPIN_MOVE.time * MathUtils.PI2))
        for (side in 0..1) {
            val lead = if (side == hand) 1f else -1f
            o.foot(side, 0.18f * sign(side), BodyShape.ANKLE + 0.10f * tap * (if (lead > 0f) 1f else 0.1f), 0.14f * lead * k, 14f * tap, 0.4f)
            contact[side] = false
        }
    }

    override fun ClipRig.torso() {
        val k = SINK.at(p.moveTime)
        val s = sign(hand)
        o.turn(Pose.SPINE, 14f * k, 0f, 6f * s * k)
        o.turn(Pose.CHEST, 7f * k, -6f * s * k)
        // La cabeza se adelanta al giro.
        o.turn(Pose.NECK, -17f * k, 14f * s * k)
        o.turn(Pose.HEAD, 0f, 12f * s * k)
    }

    override fun ClipRig.arms() {
        val s = sign(hand)
        o.wrist(hand, ball.x + 0.09f * s, ball.y + 0.08f, ball.z + 0.02f)
        o.fingers(hand, -0.7f * s, -0.5f, 0.6f)
        o.elbow(hand, 0.9f * s, 0.1f, -0.7f)
        grip[hand] = true
        reach(free, 0.12f, -0.16f, 0.38f)
        o.fingers(free, 0.8f * s, 0.1f, 0.5f)
        o.elbow(free, -1f * s, 0.05f, 0.2f)
    }
}

/** La pierna adelantada empuja el suelo, el cuerpo sale despedido atrás y el balón vuelve pegado a la mano. */
object StepBackSnatch : Motion() {
    private val PUSH = KeyframeCurve(0f, 0.4f, 0.08f, 1f, 0.2f, 0.65f, 0.36f, 0.15f)

    override fun ClipRig.lower() {
        val k = PUSH.at(p.moveTime)
        locomotion(46f + 34f * k, 0.4f)
        o.bend(Pose.PELVIS, 6f - 19f * k)
        val a = Pose.LEGS + free * Pose.LEG
        o.foot(free, 0.16f * sign(free), BodyShape.ANKLE + 0.10f * smooth(0.10f, 0.20f, p.moveTime) * k, MathUtils.lerp(o.v[a + 2], 0.46f, k), -17f * k, 0.2f)
        contact[free] = false
    }

    override fun ClipRig.torso() {
        val k = PUSH.at(p.moveTime)
        o.turn(Pose.SPINE, 9f - 6f * k)
        o.turn(Pose.CHEST, 2f, sign(free) * 9f * k)
        o.turn(Pose.NECK, -8f + 9f * k)
        o.turn(Pose.HEAD, -4f * k)
        shrugBoth(6f * k, 4f)
    }

    override fun ClipRig.arms() {
        reach(free, 0.26f, -0.12f, 0.32f)
        o.fingers(free, 0.4f * sign(free), 0.7f, 0.6f)
        relaxedElbow(free, 1f)
        followDribble()
    }
}

/** Zarpazo de pie y hombro que obliga al defensor a responder. */
object JabStepFake : Motion() {
    private val STAB = KeyframeCurve(0f, 0f, 0.11f, 1f, 0.16f, 0.95f, 0.30f, 0f)

    private fun ClipRig.foot() = if (p.jabSide > 0f) 1 else 0

    override fun ClipRig.lower() {
        val s = p.jabSide
        val k = STAB.at(p.moveTime)
        locomotion(54f + 22f * k, 0.4f)
        o.v[Pose.PELVIS_POS] = 0.12f * s * k
        o.bend(Pose.PELVIS, 11f + 8f * k, -11f * s * k, 8f * s * k)
        o.foot(foot(), (0.17f + 0.36f * k) * s, BodyShape.ANKLE + 0.14f * k * (1f - k), 0.28f * k, -8f * k, 0.3f)
        contact[foot()] = false
    }

    override fun ClipRig.torso() {
        val s = p.jabSide
        val k = STAB.at(p.moveTime)
        o.turn(Pose.SPINE, 11f + 8f * k, -8f * s * k, 9f * s * k)
        o.turn(Pose.CHEST, 3f, -8f * s * k, 4f * s * k)
        o.turn(Pose.NECK, -14f - 5f * k, 10f * s * k, -8f * s * k)
    }

    override fun ClipRig.arms() = hold()

    override fun ClipRig.lowerBranch() = foot()
    override fun ClipRig.upperBranch() = foot()
}
