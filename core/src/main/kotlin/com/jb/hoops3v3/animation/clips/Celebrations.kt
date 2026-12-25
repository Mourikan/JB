package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose
import com.jb.hoops3v3.gameplay.CelebrationDirector
import kotlin.math.max

// Festejos y reacción a la canasta: 46 a 52.

/** El tercero del equipo: puño en alto a golpes mientras vuelve trotando. */
object CelebrationStreet : Motion() {
    private fun ClipRig.pump() = 0.5f + 0.5f * wave(9.5f, p.index.toFloat())
    private fun ClipRig.up() = smooth(0.02f, 0.22f, upperClock)

    override fun ClipRig.lower() {
        locomotion(30f + 12f * pump() * (1f - run), 0.4f)
        o.bend(Pose.PELVIS, 3f)
    }

    override fun ClipRig.torso() {
        val up = up()
        val pump = pump()
        o.turn(Pose.SPINE, -3f + 4f * pump, 7f * up)
        o.turn(Pose.CHEST, -4f * up, 6f * up, -5f * up)
        o.turn(Pose.NECK, -5f * up, -9f * up)
        o.turn(Pose.HEAD, -6f * up)
        o.shrug(1, 20f * up, 4f)
    }

    override fun ClipRig.arms() {
        val up = up()
        val pump = pump()
        reach(1, 0.10f, -0.30f + (0.76f + 0.09f * pump) * up, 0.18f)
        o.fingers(1, 0f, 1f, -0.1f)
        o.elbow(1, 0.9f, -0.5f, 0.2f)
        o.palm(1, 60f)
        reach(0, 0.24f, -0.36f, 0.08f - 0.05f * pump)
        o.fingers(0, -0.2f, -0.6f, 0.7f)
        relaxedElbow(0, 0.9f)
    }

    override fun ClipRig.upperBranch() = 0
}

/** Choque de manos arriba y remate abajo. Las palmas se juntan en el punto medio exacto entre los dos. */
object HighFiveDap : Motion() {
    private val POP = KeyframeCurve(0f, 1f, 0.12f, 0.2f, 0.26f, 1f, 0.45f, 0f)

    private fun ClipRig.since() = session.celebration.contactTime

    /** 0 lejos, 1 a distancia de chocar. */
    private fun ClipRig.near(): Float {
        val mate = session.celebration.mateOf(p) ?: return 0f
        return smooth(2.5f, 1.25f, p.distanceTo(mate))
    }

    override fun ClipRig.lower() {
        val c = since()
        locomotion(30f + if (c >= 0f) 16f * POP.at(c) else 6f * near(), 0.35f)
        o.bend(Pose.PELVIS, 5f)
    }

    override fun ClipRig.torso() {
        val c = since()
        val up = if (c < 0f) near() else 1f - smooth(0.05f, 0.22f, c)
        val low = if (c < 0f) 0f else smooth(0.08f, 0.24f, c) * (1f - smooth(0.42f, 0.62f, c))
        o.turn(Pose.SPINE, 4f + 7f * low, 8f * up)
        o.turn(Pose.CHEST, -3f * up + 4f * low, 12f * up + 9f * low)
        o.turn(Pose.NECK, -4f, -14f * up - 6f * low)
        o.shrug(1, 20f * up, 12f * max(up, low))
        o.shrug(0, 0f, 4f)
    }

    override fun ClipRig.arms() {
        val c = since()
        swingArm(0, run, drive = 0.8f)
        swingArm(1, run, drive = 0.8f)
        val mate = session.celebration.mateOf(p)
        if (mate == null) {
            finish(1f)
            return
        }
        local((p.pos.x + mate.pos.x) / 2f, p.pos.y, (p.pos.z + mate.pos.z) / 2f)
        val x = t.x
        val z = MathUtils.clamp(t.z, 0.30f, 0.62f)
        if (c < 0f) {
            // Brazo armado arriba; se estira al llegar.
            val near = near()
            reach(1, 0.10f, 0.36f, 0.10f)
            val a = Pose.ARMS + Pose.ARM
            val ax = o.v[a]
            val ay = o.v[a + 1]
            val az = o.v[a + 2]
            val hit = smooth(1.45f, CelebrationDirector.CLAP_GAP, p.distanceTo(mate))
            swingArm(1, run, drive = 0.8f)
            pull(1, ax, ay, az, near)
            pull(1, x, CelebrationDirector.HIGH_CLAP - PALM, z - 0.03f, hit)
            o.fingers(1, 0f, -0.8f + 1.8f * near, 0.5f - 0.3f * near)
            o.elbow(1, 0.9f, -0.5f, -0.6f + 0.7f * near)
            o.palm(1, 70f * (1f - near))
            return
        }
        // De arriba abajo dibujando un arco y otra vez palma con palma.
        val down = smooth(0f, CelebrationDirector.DAP_TIME, c)
        val open = MathUtils.sin(MathUtils.PI * down)
        val y = MathUtils.lerp(CelebrationDirector.HIGH_CLAP - PALM, CelebrationDirector.LOW_CLAP, down)
        o.wrist(1, x + 0.20f * open + 0.02f * down, y, z - 0.03f - 0.12f * open - (PALM - 0.03f) * down)
        o.fingers(1, 0f, 1f - down, 0.2f + 0.8f * down)
        o.elbow(1, 0.9f, -0.6f, 0.1f - 0.5f * down)
        o.palm(1, 90f * down)
        finish(smooth(0.42f, 0.62f, c))
    }

    /** Acaba con el puño cerrado a la altura del hombro. */
    private fun ClipRig.finish(w: Float) {
        if (w <= 0f) return
        val a = Pose.ARMS + Pose.ARM
        val x = o.v[a]
        val y = o.v[a + 1]
        val z = o.v[a + 2]
        reach(1, 0.12f, 0.02f + 0.05f * wave(9f), 0.26f)
        pull(1, x, y, z, 1f - w)
        o.fingers(1, 0f, w, 1f - 0.9f * w)
    }

    private const val PALM = 0.09f

    override fun ClipRig.upperBranch() = if (since() < 0f) 0 else 1
}

/** Carrera, salto a la vez y pecho contra pecho en el aire. */
object ChestBump : Motion() {
    override fun ClipRig.lower() {
        if (p.grounded) {
            locomotion(34f + 26f * smooth(2.0f, 1.45f, gap()), 0.3f)
            o.bend(Pose.PELVIS, 6f)
            return
        }
        val t = MathUtils.clamp(p.airTime / (2f * p.apexTime), 0f, 1f)
        val arc = MathUtils.sin(MathUtils.PI * t)
        o.pelvis(0f, height(24f + 10f * arc), 0.03f * arc)
        o.turn(Pose.PELVIS, -9f * arc)
        air(0, 0.10f * arc, -0.16f * arc, 34f * arc)
        air(1, 0.18f * arc, -0.24f * arc, 44f * arc)
    }

    private fun ClipRig.gap() = session.celebration.mateOf(p)?.let { p.distanceTo(it) } ?: 9f

    /** Pecho fuera en el aire y encaje del golpe. */
    private fun ClipRig.puff() = if (p.grounded) 0f else MathUtils.sin(MathUtils.PI * MathUtils.clamp(p.airTime / (2f * p.apexTime), 0f, 1f))

    override fun ClipRig.torso() {
        val puff = puff()
        val after = if (p.grounded && session.celebration.contactTime >= 0f) 1f else 0f
        o.turn(Pose.SPINE, 6f - 17f * puff)
        o.turn(Pose.CHEST, 3f - 19f * puff - 6f * after)
        o.turn(Pose.NECK, -4f + 14f * puff)
        o.turn(Pose.HEAD, -4f * puff - 6f * after)
        shrugBoth(8f * puff + 9f * after, -12f * puff)
    }

    override fun ClipRig.arms() {
        val puff = puff()
        val flex = if (p.grounded && session.celebration.contactTime >= 0f) smooth(0f, 0.18f, session.celebration.contactTime - 0.22f) else 0f
        for (side in 0..1) {
            val s = sign(side)
            swingArm(side, max(run, 0.2f) * (1f - flex), drive = 1.1f)
            val a = Pose.ARMS + side * Pose.ARM
            val x = o.v[a]
            val y = o.v[a + 1]
            val z = o.v[a + 2]
            // Brazos abiertos atrás en el vuelo y bíceps al caer.
            reach(side, 0.38f - 0.10f * flex, -0.16f + 0.28f * flex, -0.12f + 0.24f * flex)
            pull(side, x, y, z, 1f - max(puff, flex))
            o.fingers(side, (0.5f - 0.8f * flex) * s * max(puff, flex), -0.3f + 1.3f * flex, 0.5f)
            o.elbow(side, 1f * s, -0.4f, -0.6f + 0.5f * flex)
        }
    }

    override fun ClipRig.lowerBranch() = if (p.grounded) 0 else 1
    override fun ClipRig.upperBranch() = 0
}

/** Triple: brazo derecho entero al cielo con los tres dedos abiertos y la otra mano señalándolos. */
object CelebThreePointer : Motion() {
    private fun ClipRig.up() = smooth(0f, 0.20f, upperClock)

    override fun ClipRig.lower() {
        val sway = wave(3.6f)
        locomotion(24f + 6f * (0.5f + 0.5f * sway), 0.45f)
        o.bend(Pose.PELVIS, 0f, 0f, 3f * sway)
    }

    override fun ClipRig.torso() {
        val up = up()
        val sway = wave(3.6f)
        o.turn(Pose.SPINE, -5f * up, 0f, -4f * up + 2f * sway)
        o.turn(Pose.CHEST, -6f * up, 5f * up, -5f * up)
        o.turn(Pose.NECK, -3f * up, 0f, 4f * up)
        o.turn(Pose.HEAD, -4f + 5f * wave(7.2f))
        o.shrug(1, 27f * up, 2f)
        o.shrug(0, 2f, 6f)
    }

    override fun ClipRig.arms() {
        val up = up()
        val shake = wave(7.2f)
        reach(1, 0.07f + 0.015f * shake, -0.45f + 1.02f * up, 0.14f)
        o.fingers(1, 0.06f * shake, 1f, 0.05f)
        o.elbow(1, 0.9f, -0.3f, 0.2f)
        o.palm(1, 0f)
        reach(0, 0.18f, -0.44f + 0.14f * up, 0.10f + 0.10f * up)
        o.fingers(0, 0.4f * up, -1f + 1.1f * up, 0.6f)
        o.elbow(0, -1f, -0.4f, -0.4f)
    }

    override fun ClipRig.upperBranch() = 0
}

/** Clavada: dos golpes en el pecho y a sacar los brazos con el rugido. */
object CelebDunkRoar : Motion() {
    private val POUND = KeyframeCurve(0f, 0f, 0.12f, 1f, 0.24f, 0.15f, 0.36f, 1f, 0.50f, 0.2f)

    private fun ClipRig.roar() = smooth(0.42f, 0.62f, upperClock)

    override fun ClipRig.lower() {
        val roar = smooth(0.42f, 0.62f, lowerClock)
        locomotion(40f + 14f * roar + 3f * wave(13f) * roar, 0.9f)
        o.bend(Pose.PELVIS, 7f + 4f * roar)
    }

    override fun ClipRig.torso() {
        val hit = POUND.at(upperClock)
        val roar = roar()
        o.turn(Pose.SPINE, 3f + 6f * hit * (1f - roar) + 5f * roar)
        o.turn(Pose.CHEST, -8f + 10f * hit * (1f - roar) - 6f * roar, 7f * hit * (1f - roar))
        o.turn(Pose.NECK, 2f)
        o.turn(Pose.HEAD, -5f - 11f * roar + 2f * wave(19f) * roar)
        shrugBoth(8f + 12f * roar, -6f)
    }

    override fun ClipRig.arms() {
        val hit = POUND.at(upperClock)
        val roar = roar()
        for (side in 0..1) {
            val s = sign(side)
            // Puño derecho al esternón; el izquierdo, tenso junto a la cadera.
            if (side == 1) reach(1, 0.16f - 0.31f * hit, -0.22f + 0.04f * hit, 0.40f - 0.19f * hit)
            else reach(0, 0.26f, -0.42f, 0.10f)
            val a = Pose.ARMS + side * Pose.ARM
            val x = o.v[a]
            val y = o.v[a + 1]
            val z = o.v[a + 2]
            // Los dos bíceps fuera.
            reach(side, 0.27f, 0.20f + 0.015f * wave(19f), 0.16f)
            pull(side, x, y, z, 1f - roar)
            o.fingers(side, MathUtils.lerp(if (side == 1) -1f else -0.1f, -0.55f * s, roar), MathUtils.lerp(if (side == 1) 0.2f else -0.9f, 0.85f, roar), 0.2f)
            o.palm(side, 90f * (1f - roar))
            o.elbow(side, 1f * s, -0.3f, 0.05f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Puño abajo con rabia y dedo al que dio la asistencia; sin asistente, al cielo. */
object CelebPointAssist : Motion() {
    private val PUMP = KeyframeCurve(0f, 0f, 0.10f, -0.35f, 0.24f, 1f, 0.42f, 0.8f, 0.56f, 0f)

    private fun ClipRig.aim() = smooth(0.42f, 0.60f, upperClock)

    override fun ClipRig.lower() {
        val k = max(PUMP.at(lowerClock), 0f)
        locomotion(28f + 26f * k, 0.55f)
        o.bend(Pose.PELVIS, 4f + 8f * k)
    }

    override fun ClipRig.torso() {
        val pump = PUMP.at(upperClock)
        val aim = aim()
        o.turn(Pose.SPINE, 2f + 11f * pump, -5f * pump + 6f * aim)
        o.turn(Pose.CHEST, -2f + 5f * pump, -7f * pump + 9f * aim)
        o.turn(Pose.NECK, -4f * pump, -12f * aim)
        o.turn(Pose.HEAD, -4f + 4f * wave(8f) * aim)
        o.shrug(1, 4f + 10f * aim, 16f * aim)
        o.shrug(0, 2f, 4f)
    }

    override fun ClipRig.arms() {
        val pump = PUMP.at(upperClock)
        val aim = aim()
        reach(1, 0.10f, 0.02f - 0.36f * pump, 0.30f - 0.12f * pump)
        val a = Pose.ARMS + Pose.ARM
        val x = o.v[a]
        val y = o.v[a + 1]
        val z = o.v[a + 2]
        val assisted = session.celebration.assister != null
        if (assisted) reach(1, 0f, 0.06f, 0.54f) else reach(1, 0.06f, 0.54f, 0.16f)
        pull(1, x, y, z, 1f - aim)
        o.fingers(1, 0f, if (assisted) 0.7f * (1f - aim) + 0.05f else 1f, if (assisted) 0.3f + 0.7f * aim else 0.3f)
        o.elbow(1, 0.8f, -0.7f, -0.3f)
        o.palm(1, 60f * (1f - aim))
        reach(0, 0.20f, -0.40f, 0.12f)
        o.fingers(0, -0.1f, -0.7f, 0.6f)
        relaxedElbow(0, 0.8f)
    }

    override fun ClipRig.upperBranch() = 0
}

/** Los que la encajaron: hombros caídos y manos a la cintura, a la cabeza o abiertas, volviendo a su sitio. */
object ReactConceded : Motion() {
    private fun ClipRig.kind() = p.index % 3
    private fun ClipRig.down() = smooth(0.05f, 0.35f, upperClock)

    override fun ClipRig.lower() {
        locomotion(20f + 6f * run, 0.2f)
        o.bend(Pose.PELVIS, 2f, 0f, 2.5f * wave(1.6f) * (1f - run))
    }

    override fun ClipRig.torso() {
        val down = down()
        val kind = kind()
        val shake = wave(5.4f) * smooth(0.25f, 0.5f, upperClock) * (1f - smooth(0.95f, 1.25f, upperClock))
        o.turn(Pose.SPINE, (if (kind == 1) -3f else 9f) * down)
        o.turn(Pose.CHEST, (if (kind == 1) -5f else 8f) * down)
        o.turn(Pose.NECK, (if (kind == 1) -2f else 8f) * down, 7f * shake)
        o.turn(Pose.HEAD, (if (kind == 1) -6f else 13f) * down, 9f * shake)
        shrugBoth(if (kind == 1) 22f * down else -9f * down, 3f)
    }

    override fun ClipRig.arms() {
        val down = down()
        val kind = kind()
        for (side in 0..1) {
            val s = sign(side)
            swingArm(side, run * 0.5f, drive = 0.6f)
            val a = Pose.ARMS + side * Pose.ARM
            val x = o.v[a]
            val y = o.v[a + 1]
            val z = o.v[a + 2]
            when (kind) {
                // A la cintura, codos fuera.
                0 -> {
                    reach(side, 0.00f, -0.40f, 0.07f)
                    o.fingers(side, -0.8f * s, -0.5f, 0.35f)
                    o.elbow(side, 1f * s, -0.1f, -0.45f)
                }
                // A la cabeza.
                1 -> {
                    reach(side, 0.00f, 0.26f, 0.05f)
                    o.fingers(side, -1f * s, 0.45f, -0.1f)
                    o.elbow(side, 1f * s, 0.35f, 0.25f)
                }
                // Palmas abiertas: ¿quién lo marcaba?
                else -> {
                    val ask = 1f - smooth(0.75f, 1.05f, upperClock)
                    reach(side, 0.12f + 0.16f * ask, -0.50f + 0.18f * ask, 0.12f + 0.16f * ask)
                    o.fingers(side, 0.6f * s * ask, -1f + 1.1f * ask, 0.7f)
                    o.palm(side, 150f * ask)
                    relaxedElbow(side, 0.6f)
                }
            }
            pull(side, x, y, z, 1f - down)
        }
    }

    override fun ClipRig.upperBranch() = kind()
}
