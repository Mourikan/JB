package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose

import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

// Bote y fintas: 8 a 18, el bote protegido, 59, y el choque del atacante, 60.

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

/** Bote en carrera: el balón va un paso por delante y los hombros apenas giran. */
object DribbleCruise : Motion() {
    override fun ClipRig.lower() {
        locomotion(44f - 10f * run, 0.25f * (1f - run), knees = 0.35f * run)
        o.bend(Pose.PELVIS, 4f + 2f * run, sign(free) * 4f)
    }

    override fun ClipRig.torso() {
        val f = sign(free)
        o.turn(Pose.SPINE, 5f + 2f * run + 1.5f * pound, f * 3f)
        o.turn(Pose.CHEST, 3f, f * 3f)
        o.turn(Pose.NECK, -8f - 2f * run, -f * 6f)
        // El hombro que bota sube y baja con el balón.
        o.shrug(hand, 3f - 9f * pound, 8f)
        o.shrug(free, 2f, 6f)
    }

    override fun ClipRig.arms() {
        swingArm(free, run, drive = 0.75f)
        followDribble()
    }
}

/** Pegado al suelo atacando la pintura o a un defensor, con el antebrazo libre por delante. */
object DribbleLowAttack : Motion() {
    override fun ClipRig.lower() {
        locomotion(76f - 14f * run, 0.7f - 0.4f * run)
        o.bend(Pose.PELVIS, 14f, sign(free) * 11f)
    }

    override fun ClipRig.torso() {
        val f = sign(free)
        o.turn(Pose.SPINE, 14f + 3f * pound, f * 9f, -f * 3f)
        o.turn(Pose.CHEST, 4f, f * 8f, -f * 3f)
        o.turn(Pose.NECK, -19f, -f * 15f)
        o.turn(Pose.HEAD, -7f, -f * 6f)
        o.shrug(hand, 1f - 9f * pound, 6f)
        o.shrug(free, 7f, 12f)
    }

    override fun ClipRig.arms() {
        val f = sign(free)
        reach(free, 0.28f, -0.08f, 0.26f)
        o.fingers(free, -0.2f * f, 0.9f, 0.45f)
        o.elbow(free, 1f * f, -0.25f, 0.35f)
        followDribble()
    }
}

/** Hombro y espalda entre el defensor y el balón, que bota corto al otro lado; el brazo libre marca la distancia. */
object ProtectBodyDribble : Motion() {
    override fun ClipRig.lower() {
        locomotion(68f - 12f * run, 0.7f - 0.35f * run)
        o.bend(Pose.PELVIS, 13f, sign(free) * 17f, sign(free) * 2f)
    }

    override fun ClipRig.torso() {
        val f = sign(free)
        o.turn(Pose.SPINE, 12f + 2f * pound, f * 13f, f * 3f)
        o.turn(Pose.CHEST, 4f, f * 9f, f * 2f)
        // La cabeza mira al aro por encima del hombro.
        o.turn(Pose.NECK, -16f, -f * 24f)
        o.turn(Pose.HEAD, -5f, -f * 13f)
        o.shrug(hand, -2f - 5f * pound, 2f)
        o.shrug(free, 11f, 12f)
    }

    override fun ClipRig.arms() {
        val f = sign(free)
        val push = 0.03f * wave(5.5f)
        reach(free, 0.36f + push, -0.05f, 0.18f)
        o.fingers(free, -0.1f * f, 0.95f, 0.4f)
        o.elbow(free, 1f * f, 0.05f, 0.1f)
        followDribble()
    }
}

/** Pecho contra pecho sin perder el bote: el tronco rebota hacia atrás, la rodilla traga y vuelve a cargar. */
object BumpAbsorb : Motion() {
    private val HIT = KeyframeCurve(0f, 0.2f, 0.07f, 1f, 0.16f, 0.7f, 0.28f, 0f)

    override fun ClipRig.lower() {
        val k = HIT.at(shock)
        locomotion(58f + 16f * k, 0.55f)
        o.v[Pose.PELVIS_POS] += 0.08f * k * shockRight
        o.v[Pose.PELVIS_POS + 2] += 0.08f * k * shockFront
        o.bend(Pose.PELVIS, 11f + 7f * k * shockFront, sign(free) * 8f, 6f * k * shockRight)
    }

    override fun ClipRig.torso() {
        val k = HIT.at(shock)
        val f = sign(free)
        o.turn(Pose.SPINE, 11f + 13f * k * shockFront, f * (6f + 7f * k), 7f * k * shockRight)
        o.turn(Pose.CHEST, 4f + 8f * k * shockFront, f * (5f + 8f * k), 4f * k * shockRight)
        o.turn(Pose.NECK, -13f - 9f * k * shockFront, -f * (8f + 9f * k))
        o.shrug(hand, 0f, 4f)
        o.shrug(free, 5f + 9f * k, 10f + 6f * k)
    }

    override fun ClipRig.arms() {
        val f = sign(free)
        val k = HIT.at(shock)
        reach(free, 0.26f - 0.08f * k, -0.10f + 0.04f * k, 0.28f - 0.05f * k)
        o.fingers(free, -0.4f * f, 0.85f, 0.4f)
        o.elbow(free, 1f * f, -0.2f, 0.3f)
        followDribble()
    }
}

/** Hombros que venden el lado viejo, cadera que ya va al nuevo y balón estrellado de mano a mano. */
object CrossoverKiller : Motion() {
    private val DIP = KeyframeCurve(0f, 0.30f, 0.30f, 0.9f, 0.58f, 1f, 0.82f, 0.65f, 1f, 0.15f)
    private val SELL = KeyframeCurve(0f, 0f, 0.28f, -1f, 0.41f, -0.9f, 0.68f, 1f, 0.86f, 0.9f, 1f, 0.25f)

    private fun ClipRig.side() = MathUtils.clamp(p.burst.dot(p.right), -1f, 1f)

    override fun ClipRig.lower() {
        val k = DIP.at(feint)
        val s = side() * SELL.at(feint)
        locomotion(50f + 32f * k, 0.8f * k)
        o.v[Pose.PELVIS_POS] = 0.17f * s
        o.bend(Pose.PELVIS, 13f * k, -15f * s, 12f * s)
        // La pierna de fuera se clava abierta en la carga y desde ella sale el quiebre.
        val plant = smooth(0.08f, 0.26f, feint) * (1f - smooth(0.58f, 0.76f, feint))
        val out = if (side() > 0f) 0 else 1
        val a = Pose.LEGS + out * Pose.LEG
        o.foot(
            out, MathUtils.lerp(o.v[a], 0.42f * sign(out), plant), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, plant),
            MathUtils.lerp(o.v[a + 2], 0.10f, plant), MathUtils.lerp(o.v[a + 3], 0f, plant), 0.4f
        )
    }

    override fun ClipRig.torso() {
        val k = DIP.at(feint)
        val s = side() * SELL.at(feint)
        o.turn(Pose.SPINE, 8f + 9f * k, -14f * s, 14f * s)
        o.turn(Pose.CHEST, 4f, -14f * s, 11f * s)
        // En el engaño la cabeza se va también al lado falso; en el quiebre ya mira al aro.
        val lie = max(-SELL.at(feint), 0f)
        o.turn(Pose.NECK, -8f - 10f * k, s * (13f - 27f * lie), -11f * s)
        o.turn(Pose.HEAD, -4f, s * (5f - 17f * lie))
    }

    override fun ClipRig.arms() = swapHands(-0.55f)
}

/** Zancada abierta en el sitio y balón contra el suelo bajo el muslo. */
object BetweenTheLegs : Motion() {
    private val OPEN = KeyframeCurve(0f, 0f, 0.40f, 1f, 0.80f, 1f, 1f, 0.1f)
    private val ROCK = KeyframeCurve(0f, 0f, 0.30f, -1.2f, 0.72f, 1.2f, 1f, 0.1f)

    override fun ClipRig.lower() {
        val k = OPEN.at(feint)
        val s = sign(hand)
        locomotion(50f + 18f * k, 0.5f)
        o.v[Pose.PELVIS_POS] = 0.10f * s * ROCK.at(feint)
        o.bend(Pose.PELVIS, 13f * k, -9f * s * ROCK.at(feint), 7f * s * ROCK.at(feint))
        for (side in 0..1) {
            // Delante, la pierna del lado al que llega el balón.
            val a = Pose.LEGS + side * Pose.LEG
            val lead = if (side == hand) 1f else -1f
            o.foot(
                side, MathUtils.lerp(o.v[a], 0.21f * sign(side), k), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, k),
                MathUtils.lerp(o.v[a + 2], 0.38f * lead, k), MathUtils.lerp(o.v[a + 3], if (lead < 0f) 30f else 0f, k), 0.45f
            )
        }
    }

    override fun ClipRig.torso() {
        val k = OPEN.at(feint)
        val s = sign(hand) * ROCK.at(feint)
        o.turn(Pose.SPINE, 8f + 9f * k, -8f * s, 7f * s)
        o.turn(Pose.CHEST, 5f, -7f * s)
        o.turn(Pose.NECK, -9f - 13f * k, 13f * s, -6f * s)
    }

    override fun ClipRig.arms() = swapHands(-0.7f)
}

/** En carrera: la mano rodea la cadera, el balón pica por detrás y el hombro contrario se adelanta. */
object BehindTheBack : Motion() {
    private val SINK = KeyframeCurve(0f, 0.2f, 0.36f, 1f, 0.76f, 0.9f, 1f, 0.1f)
    private val WRAP = KeyframeCurve(0f, 0f, 0.40f, 1f, 0.82f, -0.9f, 1f, 0f)
    private val HOP = KeyframeCurve(0f, 0f, 0.30f, -1f, 0.72f, 1f, 1f, 0.1f)

    override fun ClipRig.lower() {
        val k = SINK.at(feint)
        val s = sign(hand)
        locomotion(46f + 13f * k, 0.3f)
        o.v[Pose.PELVIS_POS + 2] += 0.07f * k
        o.v[Pose.PELVIS_POS] += 0.10f * s * HOP.at(feint)
        o.bend(Pose.PELVIS, 8f * k, 11f * s * WRAP.at(feint), 8f * s * HOP.at(feint))
    }

    override fun ClipRig.torso() {
        val k = SINK.at(feint)
        val w = WRAP.at(feint)
        val s = sign(hand)
        o.turn(Pose.SPINE, 7f + 3f * k, 12f * s * w, 4f * s * k)
        o.turn(Pose.CHEST, 2f, 16f * s * w)
        o.turn(Pose.NECK, -8f - 5f * k, -25f * s * w, -4f * s * k)
    }

    override fun ClipRig.arms() = swapHands(-0.5f, across = 0.8f, front = 0.25f)
}

/**
 * El balón se va lejos con una sola mano, como si se escapara, y la otra cruza todo el cuerpo para arrancarlo al lado
 * contrario. La mano de [Player.handSide] ya es la que lo recupera.
 */
object Shammgod : Motion() {
    private val BAIT = KeyframeCurve(0f, 0f, 0.17f, 1f, 0.27f, 0.95f, 0.43f, -0.8f, 0.62f, 0f)
    private val SINK = KeyframeCurve(0f, 0.3f, 0.17f, 1f, 0.40f, 0.85f, 0.62f, 0.15f)

    override fun ClipRig.lower() {
        val k = SINK.at(moveClock)
        val out = -sign(hand) * BAIT.at(moveClock)
        locomotion(50f + 36f * k, 0.5f)
        o.v[Pose.PELVIS_POS] = 0.12f * out
        o.v[Pose.PELVIS_POS + 2] += 0.06f * k
        o.bend(Pose.PELVIS, 17f * k, -9f * out, 10f * out)
        // Zancada larga hacia el lado del engaño.
        val a = Pose.LEGS + free * Pose.LEG
        val w = smooth(0.03f, 0.14f, moveClock) * (1f - smooth(0.30f, 0.44f, moveClock))
        o.foot(
            free, MathUtils.lerp(o.v[a], 0.30f * sign(free), w), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, w),
            MathUtils.lerp(o.v[a + 2], 0.40f, w), MathUtils.lerp(o.v[a + 3], -6f, w), 0.3f
        )
    }

    override fun ClipRig.torso() {
        val k = SINK.at(moveClock)
        val out = -sign(hand) * BAIT.at(moveClock)
        o.turn(Pose.SPINE, 17f * k, -13f * out, 11f * out)
        o.turn(Pose.CHEST, 7f * k, -17f * out, 7f * out)
        o.turn(Pose.NECK, -22f * k, 16f * out, -10f * out)
        o.turn(Pose.HEAD, -7f * k, 8f * out)
        shrugBoth(2f, 16f * k)
    }

    override fun ClipRig.arms() {
        if (feint >= ClipRig.RESUME) {
            followDribble()
            return
        }
        val yank = smooth(Player.SHAMMGOD_YANK - 0.06f, Player.SHAMMGOD_YANK + 0.01f, moveClock)
        val old = free
        reach(old, 0.22f, -0.12f, 0.30f)
        o.elbow(old, 0.8f * sign(old), -0.3f, -0.6f)
        point(old, ball.x, ball.y + 0.05f, ball.z, 0.13f, 1f - yank)
        o.fingers(old, 0.35f * sign(old), -0.25f, 1f)
        grip[old] = yank < 0.5f
        // La otra espera pegada al pecho y sale como un látigo.
        reach(hand, -0.02f, -0.24f, 0.32f)
        o.elbow(hand, 0.8f * sign(hand), -0.1f, -0.6f)
        pull(hand, ball.x + 0.12f * -sign(hand) * (1f - smooth(0.33f, 0.49f, moveClock)), ball.y + 0.08f, ball.z - 0.05f, yank)
        o.fingers(hand, -0.8f * sign(hand), -0.35f, 0.7f)
        grip[hand] = yank >= 0.5f
    }
}

/** Frena, se yergue y mira al aro como si fuera a tirar; luego cae otra vez sobre el bote. */
object HesiStutter : Motion() {
    private val RISE = KeyframeCurve(0f, 0f, 0.15f, 1f, 0.36f, 1f, 0.56f, 0f)

    override fun ClipRig.lower() {
        val up = RISE.at(moveClock)
        locomotion(50f - 30f * up, 0.3f)
        // Pasitos cortos de duda.
        val patter = abs(sin(moveClock / Dribble.HESI_PULL.time * MathUtils.PI * 3f)) * up
        o.v[Pose.LEGS + 1 + (if (sin(moveClock * 26f) > 0f) 0 else Pose.LEG)] += 0.05f * patter
        o.bend(Pose.PELVIS, 10f - 11f * up, sign(free) * 4f)
    }

    override fun ClipRig.torso() {
        val up = RISE.at(moveClock)
        o.turn(Pose.SPINE, 9f - 15f * up)
        o.turn(Pose.CHEST, 2f - 10f * up)
        o.turn(Pose.NECK, -13f + 5f * up)
        o.turn(Pose.HEAD, -17f * up)
        shrugBoth(14f * up, 4f)
    }

    override fun ClipRig.arms() {
        val up = RISE.at(moveClock)
        // La mano libre sube como si fuera a guiar el tiro.
        reach(free, 0.20f - 0.12f * up, -0.24f + 0.26f * up, 0.28f)
        o.fingers(free, 0f, 0.6f + 0.4f * up, 0.7f)
        relaxedElbow(free, 0.9f)
        followDribble()
    }
}

/** Vuelta completa sobre el pie de pivote: balón pegado a la cadera y codo libre protegiendo. */
object SpinMove360 : Motion() {
    private val SINK = KeyframeCurve(0f, 0.2f, 0.16f, 1f, 0.46f, 1f, 0.64f, 0.2f)

    override fun ClipRig.lower() {
        val k = SINK.at(moveClock)
        locomotion(50f + 22f * k, 0.6f)
        o.bend(Pose.PELVIS, 13f * k, 0f, 7f * sign(hand) * k)
        // Pasos cortos de pivote alrededor del centro.
        val tap = abs(sin(moveClock / Dribble.SPIN_MOVE.time * MathUtils.PI2))
        for (side in 0..1) {
            val lead = if (side == hand) 1f else -1f
            o.foot(side, 0.18f * sign(side), BodyShape.ANKLE + 0.10f * tap * (if (lead > 0f) 1f else 0.1f), 0.14f * lead * k, 14f * tap, 0.4f)
            contact[side] = false
        }
    }

    override fun ClipRig.torso() {
        val k = SINK.at(moveClock)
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
    private val PUSH = KeyframeCurve(0f, 0f, 0.14f, 0f, 0.26f, 1f, 0.44f, 0.7f, 0.58f, 0.1f)

    /** El engaño: amaga que arranca hacia el aro. */
    private val LUNGE = KeyframeCurve(0f, 0f, 0.13f, 1f, 0.20f, 0.9f, 0.30f, 0f)

    override fun ClipRig.lower() {
        val k = PUSH.at(moveClock)
        val go = LUNGE.at(moveClock)
        locomotion(46f + 34f * max(k, go), 0.4f)
        o.v[Pose.PELVIS_POS + 2] += 0.14f * go
        o.bend(Pose.PELVIS, 6f - 19f * k + 11f * go)
        val a = Pose.LEGS + free * Pose.LEG
        o.foot(free, 0.16f * sign(free), BodyShape.ANKLE + 0.10f * smooth(0.24f, 0.36f, moveClock) * k, MathUtils.lerp(o.v[a + 2], 0.46f, max(k, go)), -17f * k, 0.2f)
        contact[free] = false
    }

    override fun ClipRig.torso() {
        val k = PUSH.at(moveClock)
        val go = LUNGE.at(moveClock)
        o.turn(Pose.SPINE, 9f - 6f * k + 13f * go)
        o.turn(Pose.CHEST, 4f + 6f * go, sign(hand) * 8f * k)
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
    private val STAB = KeyframeCurve(0f, 0f, 0.16f, 1f, 0.26f, 0.95f, 0.48f, 0f)

    private fun ClipRig.foot() = if (p.jabSide > 0f) 1 else 0

    override fun ClipRig.lower() {
        val s = p.jabSide
        val k = STAB.at(moveClock)
        locomotion(54f + 22f * k, 0.4f)
        o.v[Pose.PELVIS_POS] = 0.12f * s * k
        o.bend(Pose.PELVIS, 11f + 8f * k, -11f * s * k, 8f * s * k)
        o.foot(foot(), (0.17f + 0.36f * k) * s, BodyShape.ANKLE + 0.14f * k * (1f - k), 0.28f * k, -8f * k, 0.3f)
        contact[foot()] = false
    }

    override fun ClipRig.torso() {
        val s = p.jabSide
        val k = STAB.at(moveClock)
        o.turn(Pose.SPINE, 11f + 8f * k, -8f * s * k, 9f * s * k)
        o.turn(Pose.CHEST, 3f, -8f * s * k, 4f * s * k)
        o.turn(Pose.NECK, -14f - 5f * k, 10f * s * k, -8f * s * k)
    }

    override fun ClipRig.arms() = hold()

    override fun ClipRig.lowerBranch() = foot()
    override fun ClipRig.upperBranch() = foot()
}
