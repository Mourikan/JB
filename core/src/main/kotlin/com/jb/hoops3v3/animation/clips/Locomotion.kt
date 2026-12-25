package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.Ease
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

// Locomoción: 1 a 7, y el pivote con el bote muerto, 53.

object IdleAthleticBreathe : Motion() {
    private fun ClipRig.shift() = wave(0.95f, p.index * 1.7f)

    override fun ClipRig.lower() {
        // El peso viaja de una pierna a otra; la libre descansa adelantada y con la rodilla floja.
        val shift = shift()
        o.pelvis(0.05f * shift, height(24f + 5f * abs(shift)), 0f)
        o.turn(Pose.PELVIS, 3f, 4f * shift, -3.4f * shift)
        for (side in 0..1) {
            val s = sign(side)
            val free = max(-shift * s, 0f)
            o.foot(side, 0.165f * s, BodyShape.ANKLE, 0.03f, 7f * free, 0.35f)
            contact[side] = true
        }
    }

    override fun ClipRig.torso() {
        val shift = shift()
        o.turn(Pose.SPINE, 2f, -2f * shift, 2.6f * shift)
        o.turn(Pose.CHEST, 1f, -3f * shift, 1.6f * shift)
        o.turn(Pose.NECK, 1f, 0f, -0.8f * shift)
        o.turn(Pose.HEAD, 0f, 5f * wave(0.55f))
    }

    override fun ClipRig.arms() {
        val shift = shift()
        val breath = wave(2.1f, p.index.toFloat())
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.10f + 0.012f * breath, -0.52f + 0.02f * breath, 0.14f + 0.04f * shift * s)
            o.fingers(side, -0.18f * s, -1f, 0.38f)
            o.palm(side, 65f)
            relaxedElbow(side, 0.5f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Balón a la cadera, cuerpo cargado y la cabeza leyendo aro y compañeros. */
object TripleThreatStance : Motion() {
    override fun ClipRig.lower() {
        locomotion(54f, 0.5f)
        o.bend(Pose.PELVIS, 13f, sign(hand) * -9f)
    }

    override fun ClipRig.torso() {
        val scan = wave(1.3f, p.index.toFloat())
        o.turn(Pose.SPINE, 11f, -sign(hand) * 5f)
        o.turn(Pose.CHEST, 3f, -sign(hand) * 6f)
        o.turn(Pose.NECK, -13f, sign(hand) * 10f + 9f * scan)
        o.turn(Pose.HEAD, -4f, sign(hand) * 8f + 11f * scan)
    }

    override fun ClipRig.arms() = hold(elbows = 0.35f)
}

/** Bote muerto: un pie clavado, el otro busca sitio y el balón va de cadera a cadera entre dos brazos firmes. */
object PivotProtectHold : Motion() {
    override fun ClipRig.lower() {
        val turn = wave(2.3f)
        o.pelvis(0f, height(58f), 0f)
        o.turn(Pose.PELVIS, 15f, -13f * turn)
        val roam = 1 - free
        val moving = abs(cos(clock * 2.3f))
        o.foot(free, 0.20f * sign(free), BodyShape.ANKLE, -0.02f, 0f, 0.4f)
        o.foot(roam, 0.25f * sign(roam), BodyShape.ANKLE + 0.045f * moving, 0.24f * turn, 14f * moving, 0.4f)
        contact[free] = true
    }

    override fun ClipRig.torso() {
        val side = MathUtils.clamp(ball.x / 0.27f, -1f, 1f)
        o.turn(Pose.SPINE, 14f, -9f * side, 3f * side)
        o.turn(Pose.CHEST, 5f, -13f * side)
        o.turn(Pose.NECK, -16f, 15f * side)
        shrugBoth(7f, 9f)
    }

    override fun ClipRig.arms() = hold(spread = 0.14f, elbows = 0.75f)
}

/** Trote suelto: diez grados de tronco, rodilla baja y brazos junto a las costillas. */
object JogOffball : Motion() {
    override fun ClipRig.lower() {
        locomotion(27f + 5f * run)
        o.bend(Pose.PELVIS, 3f * stir)
    }

    override fun ClipRig.torso() {
        o.turn(Pose.SPINE, 5f * stir)
        o.turn(Pose.CHEST, 2f * stir)
        o.turn(Pose.NECK, -6f * stir)
    }

    override fun ClipRig.arms() {
        for (side in 0..1) swingArm(side, run)
    }

    override fun ClipRig.upperBranch() = 0
}

/** Carrera a tope: tronco a 18 grados en línea con la pierna que empuja y zancada larga. */
object SprintLean : Motion() {
    override fun ClipRig.lower() {
        locomotion(33f + 4f * (1f - run), knees = 1f)
        o.bend(Pose.PELVIS, 6f)
    }

    override fun ClipRig.torso() {
        o.turn(Pose.SPINE, 8f)
        o.turn(Pose.CHEST, 4f)
        o.turn(Pose.NECK, -11f)
        o.turn(Pose.HEAD, -3f)
        shrugBoth(1f, 3f)
    }

    override fun ClipRig.arms() {
        for (side in 0..1) swingArm(side, run, drive = 1.35f)
    }

    override fun ClipRig.upperBranch() = 0
}

/** Clava el talón por delante, hunde la cadera atrás y abre los brazos. */
object HardBrakePlant : Motion() {
    private val SINK = KeyframeCurve(0f, 0.25f, 0.07f, 1f, 0.17f, 0.85f, 0.34f, 0.2f)

    private fun ClipRig.lead() = if (cycle < 0.5f) 1 else 0

    override fun ClipRig.lower() {
        val k = SINK.at(lowerClock)
        val lead = if (strideRight > 0.35f) 1 else if (strideRight < -0.35f) 0 else free
        locomotion(40f + 34f * k, 0.6f)
        o.v[Pose.PELVIS_POS] -= 0.12f * k * strideRight
        o.v[Pose.PELVIS_POS + 2] -= 0.12f * k * strideFront
        o.bend(Pose.PELVIS, -8f * k * strideFront, 0f, -9f * k * strideRight)
        for (side in 0..1) {
            val a = Pose.LEGS + side * Pose.LEG
            // El cuerpo pasa por encima del pie clavado; el otro roza de puntera.
            val along = if (side == lead) max(0.42f - travel, -0.14f) else -0.16f
            val heel = if (side == lead) -17f * (1f - smooth(0.06f, 0.14f, lowerClock)) else 24f
            o.foot(
                side, MathUtils.lerp(o.v[a], 0.17f * sign(side) + along * strideRight, k), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE + if (side == lead) 0f else 0.03f, k),
                MathUtils.lerp(o.v[a + 2], along * strideFront, k), MathUtils.lerp(o.v[a + 3], heel * strideFront, k), 0.35f
            )
            contact[side] = side == lead && lowerClock > 0.05f
        }
    }

    override fun ClipRig.torso() {
        val k = SINK.at(upperClock)
        o.turn(Pose.SPINE, 12f * k, 0f, -5f * k * strideRight)
        o.turn(Pose.CHEST, 6f * k)
        o.turn(Pose.NECK, -8f * k)
        shrugBoth(6f * k, 3f)
    }

    override fun ClipRig.arms() {
        val k = SINK.at(upperClock)
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.12f + 0.34f * k, -0.40f + 0.22f * k, 0.16f + (if (side == lead()) 0.10f else -0.14f) * k)
            o.fingers(side, 0.8f * k * s, -0.6f + 0.7f * k, 0.6f)
            o.elbow(side, 0.6f * s, -0.7f, -0.7f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Paso seco: la pierna de fuera empuja y todo el cuerpo se vuelca hacia la nueva dirección. */
object CutExplosive : Motion() {
    private val DRIVE = KeyframeCurve(Ease.EASE_OUT_SNAP, 0f, 0.1f, 0.10f, 1f, 0.20f, 0.8f, 0.32f, 0.1f)

    override fun ClipRig.lower() {
        val k = DRIVE.at(lowerClock)
        locomotion(38f + 30f * k, 0.5f * k, knees = 0.6f)
        o.v[Pose.PELVIS_POS] += 0.10f * k * cutRight
        o.v[Pose.PELVIS_POS + 2] += 0.08f * k * cutFront
        o.bend(Pose.PELVIS, 10f * k * cutFront, 0f, 15f * k * cutRight)
        val outside = if (cutRight > 0f) 0 else 1
        val a = Pose.LEGS + outside * Pose.LEG
        val w = 0.85f * k
        o.foot(
            outside, MathUtils.lerp(o.v[a], 0.16f * sign(outside) - 0.34f * cutRight, w), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, w),
            MathUtils.lerp(o.v[a + 2], -0.30f * cutFront, w), MathUtils.lerp(o.v[a + 3], 24f, w), 0.3f
        )
        contact[outside] = lowerClock > 0.05f && lowerClock < 0.20f
    }

    override fun ClipRig.torso() {
        val k = DRIVE.at(upperClock)
        o.turn(Pose.SPINE, 8f * k, -8f * k * cutRight, 10f * k * cutRight)
        o.turn(Pose.CHEST, 3f, -9f * k * cutRight, 6f * k * cutRight)
        o.turn(Pose.NECK, -10f * k, 8f * k * cutRight, -12f * k * cutRight)
        shrugBoth(4f * k, 4f)
    }

    override fun ClipRig.arms() {
        val k = DRIVE.at(upperClock)
        for (side in 0..1) {
            swingArm(side, run, drive = 1.2f)
            val s = sign(side)
            val a = Pose.ARMS + side * Pose.ARM
            val x = shoulder(side).x + 0.24f * s
            pull(side, MathUtils.lerp(o.v[a], x, 0.6f * k), o.v[a + 1] + 0.10f * k, o.v[a + 2], 1f)
        }
    }

    override fun ClipRig.lowerBranch() = if (cutRight > 0f) 1 else 0
    override fun ClipRig.upperBranch() = 0
}

/** Rodillas y cadera absorben el golpe mientras los brazos bajan y rebotan. */
object LandingSquash : Motion() {
    private val SINK = KeyframeCurve(0f, 0.5f, 0.07f, 1f, 0.18f, 0.55f, 0.36f, 0f)

    override fun ClipRig.lower() {
        val k = SINK.at(lowerClock)
        // De un tapón se cae con todo: sentadilla honda y un paso más de inercia.
        val deep = weight()
        locomotion(30f + (26f + 30f * deep) * k, 0.45f + 0.25f * deep)
        o.bend(Pose.PELVIS, (9f + 9f * deep) * k)
    }

    private fun ClipRig.weight() = min(p.heavy / 0.12f, 1f)

    override fun ClipRig.torso() {
        val k = SINK.at(upperClock)
        o.turn(Pose.SPINE, 12f * k)
        o.turn(Pose.CHEST, 6f * k)
        o.turn(Pose.NECK, -13f * k)
        shrugBoth(-4f * k, 4f)
    }

    override fun ClipRig.arms() {
        val k = SINK.at(upperClock)
        for (side in 0..1) {
            val s = sign(side)
            val wide = weight() * k
            reach(side, 0.12f + 0.24f * k + 0.08f * wide, -0.44f + 0.10f * (1f - k) + 0.26f * wide, 0.16f + 0.10f * k)
            o.fingers(side, 0.5f * k * s, -0.5f, 0.7f)
            relaxedElbow(side, 0.9f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}
