package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose
import kotlin.math.abs
import kotlin.math.max

// Sin balón: 55 a 58.

/** Solo en su puesto: rodillas vivas, manos de blanco para el pase y una que se levanta a pedirlo. */
object CallForPass : Motion() {
    private fun ClipRig.beat() = wave(4.6f, p.index * 1.9f)

    /** Cada poco levanta la mano entera para que lo vean. */
    private fun ClipRig.hail() = smooth(0.15f, 0.75f, wave(1.7f, p.index * 2.1f))

    override fun ClipRig.lower() {
        val beat = beat()
        locomotion(48f + 6f * beat * (1f - run), 0.55f)
        o.bend(Pose.PELVIS, 9f, 0f, 2.5f * wave(2.3f, p.index * 0.9f) * (1f - run))
    }

    override fun ClipRig.torso() {
        val hail = hail()
        val yaw = toBall(40f)
        o.turn(Pose.SPINE, 8f - 4f * hail, yaw * 0.30f)
        o.turn(Pose.CHEST, 2f - 3f * hail, yaw * 0.30f, -3f * hail)
        o.turn(Pose.NECK, -9f + 3f * hail)
        o.shrug(1, 4f + 14f * hail, 12f)
        o.shrug(0, 4f, 13f)
    }

    override fun ClipRig.arms() {
        val beat = beat()
        val hail = hail()
        for (side in 0..1) {
            val s = sign(side)
            val up = if (side == 1) hail else 0f
            reach(side, 0.03f + 0.10f * up, -0.10f + 0.03f * beat + 0.50f * up, 0.40f - 0.20f * up + 0.02f * beat)
            o.fingers(side, (-0.1f + 0.25f * beat * up) * s, 1f, 0.35f - 0.2f * up)
            o.palm(side, 0f)
            o.elbow(side, 0.9f * s, -0.7f, -0.2f + 0.3f * up)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Vende un paso con los hombros, clava el pie y sale lanzado con la mano de fuera arriba. */
object OffballVCut : Motion() {
    private val SELL = KeyframeCurve(0f, 0f, 0.10f, 1f, 0.22f, 0.9f, 0.36f, 0f)

    /** El brazo que levanta es el más lejano al balón. */
    private fun ClipRig.outside() = if (ball.x > 0f) 0 else 1

    override fun ClipRig.lower() {
        val k = SELL.at(lowerClock)
        locomotion(40f + 22f * k, 0.45f * k, knees = 0.8f * (1f - k))
        o.v[Pose.PELVIS_POS] += 0.07f * k * strideRight
        o.bend(Pose.PELVIS, 6f + 6f * run * (1f - k), 0f, 9f * k * strideRight)
    }

    override fun ClipRig.torso() {
        val k = SELL.at(upperClock)
        val yaw = toBall(45f) * smooth(0.25f, 0.5f, upperClock)
        o.turn(Pose.SPINE, 9f, -12f * k * strideRight + yaw * 0.25f, 8f * k * strideRight)
        o.turn(Pose.CHEST, 4f, -14f * k * strideRight + yaw * 0.25f, 6f * k * strideRight)
        o.turn(Pose.NECK, -13f, 12f * k * strideRight, -8f * k * strideRight)
        o.shrug(outside(), 12f * (1f - k), 10f)
        o.shrug(1 - outside(), 3f, 6f)
    }

    override fun ClipRig.arms() {
        val k = SELL.at(upperClock)
        val raise = smooth(0.20f, 0.38f, upperClock)
        val high = outside()
        for (side in 0..1) {
            val s = sign(side)
            swingArm(side, max(run, 0.35f), drive = 1.15f)
            if (side != high) continue
            val a = Pose.ARMS + side * Pose.ARM
            val x = o.v[a]
            val y = o.v[a + 1]
            val z = o.v[a + 2]
            reach(side, 0.16f + 0.08f * k, 0.40f, 0.26f)
            pull(side, x, y, z, 1f - raise)
            o.fingers(side, 0.1f * s, -0.4f + 1.4f * raise, 0.45f)
            o.palm(side, 40f * (1f - raise))
            o.elbow(side, 0.9f * s, -0.6f, -0.4f + 0.5f * raise)
        }
    }

    override fun ClipRig.upperBranch() = outside()
}

/** Cambia de puesto con el pecho y la cabeza vueltos hacia el balón. */
object OffballRepositionJog : Motion() {
    override fun ClipRig.lower() {
        locomotion(30f + 9f * run, 0.15f, knees = 0.25f)
        o.bend(Pose.PELVIS, 2f + 4f * run)
    }

    override fun ClipRig.torso() {
        val yaw = toBall(75f)
        o.turn(Pose.SPINE, 4f + 3f * run, yaw * 0.38f)
        o.turn(Pose.CHEST, 2f, yaw * 0.42f)
        o.turn(Pose.NECK, -5f, yaw * 0.15f)
        shrugBoth(2f, 6f)
    }

    override fun ClipRig.arms() {
        for (side in 0..1) {
            swingArm(side, max(run, 0.25f), drive = 0.7f)
            // Manos por encima de la cintura: listas para recibir.
            val a = Pose.ARMS + side * Pose.ARM
            o.v[a + 1] += 0.07f
            o.v[a + 2] += 0.05f
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Balón, tú y hombre: abierto a los dos, un brazo metido en la línea de pase y el otro tanteando a su marca. */
object OffballDenyStance : Motion() {
    private fun ClipRig.lane() = if (ball.x >= 0f) 1 else 0

    override fun ClipRig.lower() {
        val pulse = wave(4.8f, p.index.toFloat())
        locomotion(66f - 8f * run, 0.9f)
        pelvisUp(height(66f - 8f * run) + 0.012f * pulse * (1f - run))
        o.bend(Pose.PELVIS, 12f, 0f, 6f * strideRight * run)
    }

    override fun ClipRig.torso() {
        val s = sign(lane())
        o.turn(Pose.SPINE, 10f, -7f * s, 4f * strideRight * run)
        o.turn(Pose.CHEST, 2f, -8f * s)
        o.turn(Pose.NECK, -14f)
        o.shrug(lane(), 9f, 12f)
        o.shrug(1 - lane(), 2f, 4f)
    }

    override fun ClipRig.arms() {
        val pulse = wave(4.8f, p.index.toFloat())
        val lane = lane()
        for (side in 0..1) {
            val s = sign(side)
            if (side == lane) {
                // Mano en la línea de pase, pulgar abajo.
                reach(side, 0.36f, 0.06f + 0.05f * pulse, 0.34f)
                o.fingers(side, 0.75f * s, 0.35f + 0.15f * pulse, 0.65f)
                o.palm(side, -50f)
                o.elbow(side, 0.5f * s, -0.9f, -0.3f)
            } else {
                reach(side, 0.32f, -0.24f - 0.03f * pulse, 0.26f)
                o.fingers(side, 0.6f * s, 0.2f, 0.7f)
                o.elbow(side, 0.7f * s, -0.7f, -0.5f)
            }
        }
    }

    override fun ClipRig.upperBranch() = lane()
}
