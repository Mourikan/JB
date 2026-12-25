package com.jb.hoops3v3.animation.clips

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.animation.ClipRig
import com.jb.hoops3v3.animation.Ease
import com.jb.hoops3v3.animation.KeyframeCurve
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.animation.Motion
import com.jb.hoops3v3.animation.Pose

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// Tiros, bandejas y mates: 19 a 29.

object PumpFakeSell : Motion() {
    // Rodillas que amagan el salto sin que el pie se despegue del suelo.
    private val FLEX = KeyframeCurve(0f, 62f, 0.09f, 86f, 0.20f, 14f, 0.31f, 13f, 0.46f, 68f)
    private val RISE = KeyframeCurve(0f, 0f, 0.07f, 0f, 0.21f, 1f, 0.30f, 1f, 0.46f, 0f)

    override fun ClipRig.lower() {
        val up = RISE.at(moveClock)
        o.pelvis(0f, height(FLEX.at(moveClock)), 0f)
        o.turn(Pose.PELVIS, 11f - 10f * up, 4f)
        plant(0.17f, 0.045f)
    }

    override fun ClipRig.torso() {
        val up = RISE.at(moveClock)
        // Todo el cuerpo se cree el tiro: pecho arriba, hombros altos y los ojos en el aro.
        o.turn(Pose.SPINE, 11f - 17f * up)
        o.turn(Pose.CHEST, -2f - 8f * up)
        o.turn(Pose.NECK, -8f - 8f * up)
        o.turn(Pose.HEAD, -6f - 18f * up)
        shrugBoth(20f * up, 7f * up)
    }

    override fun ClipRig.arms() = shootingHands()
    override fun ClipRig.upperBranch() = 0
}

/** Carga, despegue, suelta alta y cuello de cisne. [fade] tumba el cuerpo hacia atrás con la rodilla arriba. */
open class Jumper(private val fade: Float) : Motion() {
    // La cadera baja 16 cm antes de despegar.
    private val dip = KeyframeCurve(0f, 0f, 0.13f, 1f, 0.235f, 0.35f, 0.42f, 0.2f)

    override fun ClipRig.lower() {
        if (p.grounded) {
            val k = dip.at(moveClock)
            o.pelvis(0f, height(44f) - 0.16f * k, -0.05f * k)
            o.turn(Pose.PELVIS, 7f + 13f * k, 5f)
            plant(0.17f, 0.045f, 0.15f * k)
            return
        }
        val drop = drop
        val hang = smooth(0.08f, 0.26f, p.airTime)
        val back = fade * hang * (1f - drop)
        o.pelvis(0f, height(12f + 24f * drop), 0.10f * back)
        o.turn(Pose.PELVIS, -3f + 8f * drop - 13f * back, 5f)
        for (side in 0..1) {
            val lag = if (side == 0) 1.5f else 0.6f
            air(side, 0.03f * hang + 0.05f * drop, -0.04f - 0.10f * hang * lag * (1f - fade) + 0.10f * drop, 46f - 40f * drop)
        }
        // En el tiro a la caída la rodilla de delante sube a proteger.
        if (fade > 0f) air(1, 0.05f + 0.34f * back, 0.02f + 0.32f * back, 30f - 26f * drop)
    }

    override fun ClipRig.torso() {
        if (p.grounded && hasBall) {
            val k = dip.at(moveClock)
            o.turn(Pose.SPINE, 6f + 7f * k)
            o.turn(Pose.CHEST, -2f, -3f)
            o.turn(Pose.NECK, -11f - 9f * k)
            o.turn(Pose.HEAD, -6f)
            return
        }
        if (p.grounded) {
            o.turn(Pose.NECK, -8f)
            o.turn(Pose.HEAD, -6f)
        } else {
            val drop = drop
            val hang = smooth(0.08f, 0.26f, p.airTime)
            // Balanceo: el pecho se abre y las caderas quedan atrás.
            o.turn(Pose.SPINE, -5f * hang + 7f * drop - 9f * fade * hang * (1f - drop))
            o.turn(Pose.CHEST, -5f, -3f)
            o.turn(Pose.NECK, -5f + 12f * fade * hang)
            o.turn(Pose.HEAD, -9f)
        }
        val settle = 1f - smooth(0.42f, ClipRig.FOLLOW_TIME, follow)
        o.shrug(1, 18f * settle, 6f)
        o.shrug(0, 9f * settle, 4f)
    }

    override fun ClipRig.arms() = if (hasBall) shootingHands() else gooseNeck()
    override fun ClipRig.lowerBranch() = if (p.grounded) 0 else 1
    override fun ClipRig.upperBranch() = (if (hasBall) 0 else 2) + if (p.grounded) 0 else 1
}

object JumperClean : Jumper(0f)

object FadeawayJumper : Jumper(1f)

/** Recogida a dos manos, rodilla del lado del balón arriba y brazo estirado con los dedos debajo. */
object LayupFingerRoll : Motion() {
    override fun ClipRig.lower() {
        if (p.grounded) {
            // Uno, dos: zancada larga y cadera baja.
            locomotion(42f, 0.1f, knees = 0.8f)
            o.bend(Pose.PELVIS, 6f)
            return
        }
        val k = smooth(0.02f, 0.20f, p.airTime)
        val s = sign(hand)
        val drive = k * (1f - drop)
        o.pelvis(0f, height(12f + 22f * drop), 0f)
        o.turn(Pose.PELVIS, 2f + 4f * drop, 11f * s * drive, -6f * s * drive)
        air(hand, 0.10f + 0.44f * drive, 0.10f + 0.26f * drive, 20f)
        air(free, 0.04f + 0.07f * k, -0.10f - 0.24f * drive, 54f - 42f * drop)
    }

    override fun ClipRig.torso() {
        if (p.grounded) {
            o.turn(Pose.SPINE, 9f)
            o.turn(Pose.CHEST, 3f, sign(hand) * 8f)
            o.turn(Pose.NECK, -14f)
            return
        }
        val s = sign(hand)
        val drive = smooth(0.02f, 0.20f, p.airTime) * (1f - drop)
        o.turn(Pose.SPINE, -4f * drive, 8f * s * drive, -6f * s * drive)
        o.turn(Pose.CHEST, -7f * drive, 10f * s * drive, -8f * s * drive)
        o.turn(Pose.NECK, -7f, -13f * s * drive, 9f * s * drive)
        o.turn(Pose.HEAD, -12f * drive)
        o.shrug(hand, 24f * drive, 6f)
    }

    override fun ClipRig.arms() {
        if (p.grounded && hasBall) {
            hold()
            return
        }
        val s = sign(hand)
        if (hasBall) {
            // La palma pasa por debajo mientras sube.
            o.wrist(hand, ball.x, ball.y - 0.145f, ball.z - 0.09f)
            o.fingers(hand, 0f, 0.35f, 1f)
            grip[hand] = true
        } else {
            reach(hand, -0.02f, 0.57f - 0.6f * drop, 0.20f)
            o.fingers(hand, 0f, 0.9f - 1.6f * smooth(0f, 0.16f, follow), 0.7f)
        }
        o.palm(hand, 180f)
        o.elbow(hand, 0.9f * s, -0.4f, 0.5f)
        reach(free, 0.24f, 0.04f - 0.24f * drop, 0.28f)
        o.fingers(free, 0.2f, 1f, 0.3f)
        o.elbow(free, -0.9f * s, -0.4f, 0.1f)
    }

    override fun ClipRig.lowerBranch() = if (p.grounded) 0 else 1
    override fun ClipRig.upperBranch() = hand + (if (hasBall) 0 else 2) + if (p.grounded) 4 else 0
}

/** Pasa por debajo del aro, gira el tronco hacia la cancha y deja el balón con la mano del lado contrario. */
object LayupReverse : Motion() {
    override fun ClipRig.lower() {
        val k = smooth(0.02f, 0.20f, p.airTime)
        val s = sign(hand)
        val drive = k * (1f - drop)
        o.pelvis(0f, height(14f + 22f * drop), 0f)
        o.turn(Pose.PELVIS, -5f * drive, -24f * s * drive, 9f * s * drive)
        air(free, 0.10f + 0.38f * drive, 0.06f + 0.20f * drive, 26f)
        air(hand, 0.05f + 0.10f * k, -0.10f - 0.20f * drive, 50f - 40f * drop)
    }

    override fun ClipRig.torso() {
        val s = sign(hand)
        val drive = smooth(0.02f, 0.20f, p.airTime) * (1f - drop)
        o.turn(Pose.SPINE, -13f * drive, -14f * s * drive, 6f * s * drive)
        o.turn(Pose.CHEST, -14f * drive, -16f * s * drive, 5f * s * drive)
        // La vista busca el tablero por encima del hombro.
        o.turn(Pose.NECK, -12f * drive, 26f * s * drive)
        o.turn(Pose.HEAD, -16f * drive, 18f * s * drive)
        o.shrug(hand, 24f * drive, -6f)
    }

    override fun ClipRig.arms() {
        val s = sign(hand)
        if (hasBall) {
            o.wrist(hand, ball.x + 0.02f * s, ball.y - 0.15f, ball.z - 0.05f)
            grip[hand] = true
        } else reach(hand, 0.02f, 0.57f - 0.6f * drop, 0.05f)
        o.fingers(hand, -0.3f * s, 0.7f - 1.4f * smooth(0f, 0.16f, follow), if (hasBall) 0.5f else -0.4f)
        o.palm(hand, 180f)
        o.elbow(hand, 1f * s, -0.3f, 0.2f)
        reach(free, 0.34f, -0.06f - 0.16f * drop, 0.20f)
        o.fingers(free, -0.6f * s, 0.7f, 0.3f)
        o.elbow(free, -1f * s, -0.4f, 0f)
    }

    override fun ClipRig.upperBranch() = hand + if (hasBall) 0 else 2
}

/** Encogido con el balón al costado, cuelga en el aire y suelta tarde por el otro lado. */
object DoubleClutchJelly : Motion() {
    private fun ClipRig.side() = if (p.clutchSide > 0f) 1 else 0
    private fun ClipRig.tucked() = p.airTime < p.optimalAir - 0.17f && hasBall
    private fun ClipRig.open() = smooth(p.optimalAir - 0.20f, p.optimalAir - 0.02f, p.airTime)

    override fun ClipRig.lower() {
        val open = open()
        val tuck = 1f - open
        val s = p.clutchSide
        // El cuerpo se encoge y se aparta del taponador antes de volver a abrirse.
        o.pelvis(0.07f * s * tuck, height(20f + 34f * tuck), 0f)
        o.turn(Pose.PELVIS, 20f * tuck - 5f * open, -18f * s * tuck + 9f * s * open, 11f * s)
        // Tijera de piernas al abrirse.
        air(0, 0.10f + 0.32f * tuck, 0.02f + 0.14f * tuck - 0.16f * open * s, 30f)
        air(1, 0.14f + 0.26f * tuck, -0.10f - 0.08f * tuck + 0.16f * open * s, 40f)
    }

    override fun ClipRig.torso() {
        val open = open()
        val tuck = 1f - open
        val s = p.clutchSide
        o.turn(Pose.SPINE, 24f * tuck - 9f * open, -14f * s * tuck + 6f * s * open, 11f * s)
        o.turn(Pose.CHEST, 18f * tuck - 10f * open, -9f * s * tuck, 8f * s * open)
        o.turn(Pose.NECK, -27f * tuck - 4f, 16f * s * tuck, -12f * s)
        o.turn(Pose.HEAD, -8f)
        o.shrug(side(), 18f * open, 6f)
    }

    override fun ClipRig.arms() {
        val hand = side()
        val s = p.clutchSide
        if (tucked()) {
            hold(0.13f)
            return
        }
        if (hasBall) {
            o.wrist(hand, ball.x, ball.y - 0.17f, ball.z - 0.06f)
            o.fingers(hand, 0f, 0.7f, 0.6f)
            grip[hand] = true
        } else {
            reach(hand, 0f, 0.56f, 0.20f)
            o.fingers(hand, 0f, 0.7f - 1.7f * smooth(0f, 0.14f, follow), 0.6f)
        }
        o.elbow(hand, 0.45f * s, -0.4f, 0.8f)
        reach(1 - hand, 0.16f, 0.06f, 0.32f)
        o.fingers(1 - hand, 0f, 1f, 0.4f)
        o.elbow(1 - hand, -0.9f * s, -0.4f, 0.1f)
    }

    override fun ClipRig.upperBranch() = side() + (if (tucked()) 2 else 0) + if (hasBall) 0 else 4
}

/** Media vuelta: hombro libre hacia el aro y el brazo que lanza sube por fuera. */
object StandingHook : Motion() {
    private fun ClipRig.open() = smooth(0.0f, 0.18f, p.airTime) * (1f - 0.7f * drop)

    override fun ClipRig.lower() {
        val open = open()
        val s = sign(hand)
        o.pelvis(0f, height(18f + 24f * drop), 0f)
        o.turn(Pose.PELVIS, 2f, -28f * s * open, -5f * s * open)
        air(hand, 0.06f + 0.30f * open, 0.06f + 0.14f * open, 30f)
        air(free, 0.03f, -0.08f, 44f - 34f * drop)
    }

    override fun ClipRig.torso() {
        val open = open()
        val s = sign(hand)
        o.turn(Pose.SPINE, -2f, -15f * s * open, -8f * s * open)
        o.turn(Pose.CHEST, -3f, -13f * s * open, -10f * s * open)
        o.turn(Pose.NECK, -6f, 25f * s * open, 9f * s * open)
        o.turn(Pose.HEAD, -8f, 21f * s * open)
        o.shrug(hand, 24f * open, 0f)
    }

    override fun ClipRig.arms() {
        val s = sign(hand)
        if (hasBall) {
            o.wrist(hand, ball.x + 0.05f * s, ball.y - 0.16f, ball.z - 0.02f)
            o.fingers(hand, -0.25f * s, 0.95f, 0.1f)
            grip[hand] = true
        } else {
            reach(hand, 0.02f, 0.57f - 0.5f * drop, 0.10f)
            o.fingers(hand, -1f * s, 0.6f - 1f * smooth(0f, 0.14f, follow), 0.4f)
        }
        o.palm(hand, 60f)
        o.elbow(hand, 1f * s, -0.2f, -0.1f)
        reach(free, 0.32f, 0.02f - 0.18f * drop, 0.18f)
        o.fingers(free, -0.2f * s, 0.9f, 0.4f)
        o.elbow(free, -1f * s, -0.3f, 0.2f)
    }

    override fun ClipRig.upperBranch() = hand + if (hasBall) 0 else 2
}

/** Tronco común de las clavadas: arqueado al cargar y doblado sobre el aro al machacar. */
abstract class Dunk(private val hands: Int, private val arch: Float) : Motion() {
    /** 1 con el brazo cargado atrás y 0 ya sobre el aro. */
    protected fun ClipRig.wound() = smooth(0.05f, 0.20f, p.airTime) * (1f - smooth(p.optimalAir - 0.19f, p.optimalAir - 0.05f, p.airTime)) * (1f - rush)
    protected fun ClipRig.slam() = smooth(p.apexTime - 0.09f, p.apexTime + 0.05f, p.airTime)
    protected fun ClipRig.curl() = smooth(0.04f, 0.22f, p.airTime) * (1f - 0.7f * slam())

    protected abstract fun ClipRig.wind()

    override fun ClipRig.torso() {
        wind()
        load.scl(1f - rush)
        val curl = curl() * arch
        val slam = slam()
        val turn = if (hands == 2) 0f else wound()
        o.turn(Pose.SPINE, -14f * curl + 18f * slam * (1f - 0.6f * drop), -8f * turn)
        o.turn(Pose.CHEST, -12f * curl + 16f * slam * (1f - 0.6f * drop), -13f * turn)
        o.turn(Pose.NECK, 11f * curl - 17f * slam, 14f * turn)
        o.turn(Pose.HEAD, 6f * curl - 8f * slam)
        shrugBoth(18f * (1f - slam), 4f)
    }

    override fun ClipRig.arms() {
        val slam = slam()
        val down = Ease.EASE_OUT_SNAP.shape(MathUtils.clamp(follow / 0.22f, 0f, 1f))
        for (side in 2 - hands..1) {
            val s = sign(side)
            if (hasBall) {
                val gap = if (hands == 2) 0.12f * s else 0f
                o.wrist(side, ball.x + load.x + gap, ball.y + load.y - 0.02f, ball.z + load.z - 0.13f)
                o.fingers(side, if (hands == 2) -0.3f * s else 0f, 0.75f - 0.35f * slam, 0.45f - 0.9f * wound() + 0.6f * slam)
                o.elbow(side, 0.75f * s, 0.10f + 0.25f * wound(), 0.45f)
                grip[side] = true
            } else {
                // El brazo acaba la bajada por delante del cuerpo.
                reach(side, 0.02f, 0.42f - 0.68f * down, 0.40f - 0.06f * down)
                o.fingers(side, 0f, -1f, 0.7f)
                o.elbow(side, 0.9f * s, 0.1f, 0.1f)
            }
        }
        if (hands == 1) {
            reach(0, 0.30f, 0.12f - 0.34f * slam, 0.24f)
            o.fingers(0, -0.3f, 0.8f, 0.5f)
            o.elbow(0, -1f, -0.2f, -0.2f)
        }
    }

    override fun ClipRig.upperBranch() = if (hasBall) 0 else 1

    protected fun ClipRig.body(pitch: Float, yaw: Float) {
        val slam = slam()
        o.pelvis(0f, height(14f + 24f * drop), 0f)
        o.turn(Pose.PELVIS, -14f * curl() * pitch + 13f * slam * (1f - drop), yaw * wound())
    }
}

/** Batida a un pie y balón muy por detrás de la cabeza. */
object DunkTomahawkOneHand : Dunk(1, 1f) {
    override fun ClipRig.wind() {
        val k = wound()
        load.set(0.10f * k, 0.05f * k, -0.56f * k)
    }

    override fun ClipRig.lower() {
        body(1f, -10f)
        val curl = curl()
        val slam = slam() * (1f - drop)
        air(0, 0.06f + 0.34f * curl, 0.06f + 0.16f * curl, 24f)
        air(1, 0.06f + 0.30f * curl + 0.06f * slam, -0.12f - 0.32f * curl + 0.36f * slam, 46f - 24f * slam())
    }
}

/** Vuelo largo: el brazo baja por la cadera, pasa por detrás y vuelve por arriba en un círculo completo. */
object DunkWindmill : Dunk(1, 0.8f) {
    override fun ClipRig.wind() {
        val from = 0.06f
        val to = p.optimalAir - 0.05f
        val u = MathUtils.clamp((p.airTime - from) / (to - from), 0f, 1f)
        val w = smooth(0.02f, 0.14f, p.airTime) * (1f - smooth(to - 0.09f, to, p.airTime))
        // Del pecho hacia abajo, atrás y arriba alrededor del hombro derecho.
        val angle = MathUtils.PI * (0.35f - 1.95f * u * u * (3f - 2f * u))
        val x = 0.30f - ball.x
        val y = 1.50f + 0.66f * sin(angle) - ball.y
        val z = 0.10f + 0.62f * cos(angle) - ball.z
        load.set(x * w, y * w, z * w)
    }

    override fun ClipRig.lower() {
        body(0.7f, -16f)
        val curl = curl()
        val slam = slam() * (1f - drop)
        air(0, 0.10f + 0.40f * curl, 0.10f + 0.24f * curl, 16f)
        air(1, 0.06f + 0.16f * curl, -0.14f - 0.34f * curl + 0.38f * slam, 50f - 26f * slam())
    }
}

/** Batida a dos pies, rodillas recogidas y las dos manos arrancando el aro. */
object DunkTwoHandPower : Dunk(2, 0.9f) {
    override fun ClipRig.wind() {
        val k = wound()
        load.set(0f, 0.04f * k, -0.34f * k)
    }

    override fun ClipRig.lower() {
        body(1f, 0f)
        val curl = curl()
        val slam = slam() * (1f - drop)
        for (side in 0..1) air(side, 0.06f + 0.44f * curl, -0.06f - 0.22f * curl + 0.40f * slam, 34f + 20f * curl - 26f * slam(), 0.45f, 0.14f)
    }
}

/** Caza el balón arriba con las dos manos y lo hunde en el mismo gesto. */
object AlleyOopCatchSlam : Dunk(2, 1f) {
    override fun ClipRig.wind() {
        load.setZero()
    }

    override fun ClipRig.lower() {
        body(1f, 0f)
        val curl = curl()
        val slam = slam() * (1f - drop)
        air(0, 0.06f + 0.40f * curl, -0.10f - 0.22f * curl + 0.34f * slam, 48f - 20f * slam())
        air(1, 0.10f + 0.30f * curl, 0.04f + 0.10f * curl, 32f)
    }

    override fun ClipRig.arms() {
        if (hasBall || follow < 0.5f) {
            with(DunkTwoHandPower) { arms() }
            return
        }
        val up = smooth(0f, 0.15f, p.airTime)
        for (side in 0..1) {
            val s = sign(side)
            val h = raised(side)
            reach(side, 0.10f, 0.20f, 0.30f)
            pull(side, h.x * 0.8f, h.y - 0.10f, h.z, up)
            o.fingers(side, 0.08f * s, 1f, 0.22f)
            o.elbow(side, 1f * s, -0.4f, 0.3f)
            // Las manos salen al encuentro exacto del balón.
            val near = smooth(1.3f, 0.5f, max(ball.dst(shoulder(side)), 0f))
            if (near > 0f) point(side, ball.x + 0.12f * s, ball.y, ball.z, 0.10f, near)
        }
    }

    override fun ClipRig.upperBranch() = if (hasBall) 0 else if (follow < 0.5f) 1 else 2
}
