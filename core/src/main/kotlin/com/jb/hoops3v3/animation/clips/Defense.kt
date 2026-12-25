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

// Defensa y pelea: 30 a 39.

/** Cadera hundida, pies que nunca se cruzan y manos vivas: una al balón y otra a la línea de pase. */
object DefenseStanceSlide : Motion() {
    private const val FLEX = 77f

    override fun ClipRig.lower() {
        val pulse = wave(5.2f, p.index.toFloat())
        val lean = strideRight * run
        locomotion(FLEX, 1f)
        // La cadera no bota al desplazarse: solo se inclina hacia el lado del paso.
        pelvisUp(height(FLEX) + 0.012f * pulse * (1f - run))
        o.v[Pose.PELVIS_POS] = 0.018f * wave(2.6f, p.index * 1.3f) * (1f - run)
        o.bend(Pose.PELVIS, 9f, sign(guardSide) * 5f, 7f * lean)
        // Pies vivos: los talones se turnan sin llegar a salir del suelo.
        if (run < 0.12f) for (side in 0..1) o.v[Pose.LEGS + side * Pose.LEG + 3] += max(0f, pulse * sign(side)) * 9f
        // El pie del lado del balón va medio paso atrás: puede salir hacia él sin cruzar las piernas.
        for (side in 0..1) o.v[Pose.LEGS + side * Pose.LEG + 2] += (if (side == guardSide) -0.10f else 0.10f) * (1f - run)
    }

    override fun ClipRig.torso() {
        val lean = strideRight * run
        val s = sign(guardSide)
        o.turn(Pose.SPINE, 8f, -4f * s, 6f * lean + 4f * s)
        o.turn(Pose.CHEST, 4f, -7f * s, 3f * s)
        o.turn(Pose.NECK, -15f, 6f * s, -5f * s)
        o.shrug(guardSide, -3f, 10f)
        o.shrug(1 - guardSide, 13f, 8f)
    }

    override fun ClipRig.arms() {
        val low = guardSide
        val high = 1 - low
        val hunt = wave(7.3f, p.index.toFloat())
        val shake = wave(5.1f, p.index * 2.1f)
        // Abajo, palma arriba, buscando el bote.
        reach(low, 0.24f + 0.03f * shake, -0.36f + 0.05f * hunt, 0.38f + 0.03f * shake)
        val near = smooth(1.7f, 0.9f, ball.dst(shoulder(low))) * 0.45f
        if (near > 0f) point(low, ball.x, max(ball.y, 0.5f), ball.z, 0.20f, near)
        o.fingers(low, 0.10f * sign(low) + 0.12f * hunt, -0.25f + 0.2f * hunt, 1f)
        o.palm(low, 120f)
        o.elbow(low, 0.75f * sign(low), -0.4f, -0.8f)
        // Arriba, en la línea del tiro y del pase.
        reach(high, 0.24f + 0.04f * hunt, 0.36f + 0.05f * shake, 0.27f)
        o.fingers(high, 0.12f * sign(high) + 0.14f * shake, 1f, 0.25f)
        o.elbow(high, 0.9f * sign(high), -0.5f, 0.25f)
    }

    override fun ClipRig.lowerBranch() = guardSide
    override fun ClipRig.upperBranch() = guardSide
}

/** Muro: base ancha, pecho al frente y brazos en vertical; encaja el golpe sin dar un paso. */
object BodyCheckWall : Motion() {
    private val HIT = KeyframeCurve(0f, 0.2f, 0.06f, 1f, 0.15f, 0.7f, 0.28f, 0f)

    override fun ClipRig.lower() {
        val k = HIT.at(shock)
        // Los pies no ceden: la cadera se va quince centímetros atrás y se hunde.
        locomotion(76f + 8f * k, 0.95f)
        o.v[Pose.PELVIS_POS] += 0.13f * k * shockRight
        o.v[Pose.PELVIS_POS + 2] += 0.15f * k * shockFront
        o.bend(Pose.PELVIS, 9f - 9f * k * shockFront)
    }

    override fun ClipRig.torso() {
        val k = HIT.at(shock)
        o.turn(Pose.SPINE, 5f + 9f * k * shockFront, 0f, 6f * k * shockRight)
        o.turn(Pose.CHEST, -5f + 4f * k * shockFront)
        o.turn(Pose.NECK, -3f - 8f * k * shockFront)
        shrugBoth(9f, 2f)
    }

    override fun ClipRig.arms() {
        val up = smooth(0f, 0.13f, upperClock)
        val k = HIT.at(shock)
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.20f, -0.10f + 0.42f * up, 0.22f - 0.05f * k)
            o.fingers(side, 0.15f * s, 1f, 0.15f)
            o.elbow(side, 0.9f * s, -0.5f, 0.3f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Llega corriendo, frena a pasitos y levanta el brazo entero a la cara del tirador. */
object CloseoutContest : Motion() {
    override fun ClipRig.lower() {
        locomotion(74f - 14f * run, 0.7f - 0.4f * run)
        o.bend(Pose.PELVIS, 6f - 5f * (1f - run), 8f)
    }

    override fun ClipRig.torso() {
        val up = smooth(0f, 0.14f, upperClock)
        o.turn(Pose.SPINE, 2f - 5f * up, 6f * up)
        o.turn(Pose.CHEST, -5f * up, 8f * up)
        o.turn(Pose.NECK, -4f, -14f * up)
        o.shrug(1, 24f * up, 8f)
        o.shrug(0, 0f, 6f)
    }

    override fun ClipRig.arms() {
        val up = smooth(0f, 0.14f, upperClock)
        val shake = wave(17f)
        reach(1, 0.10f + 0.03f * shake, -0.10f + 0.64f * up, 0.24f - 0.02f * up)
        o.fingers(1, 0.10f * shake, 1f, 0.30f)
        o.elbow(1, 1f, -0.3f, 0.3f)
        reach(0, 0.40f, 0.02f, 0.24f)
        o.fingers(0, -0.7f, 0.7f, 0.4f)
        o.elbow(0, -0.8f, -0.8f, -0.3f)
    }

    override fun ClipRig.upperBranch() = 0
}

/** Piernas de los saltos defensivos: carga de rodillas, estirón y recogida. */
abstract class Leap : Motion() {
    /** Carga en el suelo antes de despegar: 0 a 1. */
    protected fun ClipRig.wind() = if (p.grounded && p.move == Move.BLOCK) smooth(0f, Player.BLOCK_LOAD * 0.9f, p.moveTime) else 0f

    override fun ClipRig.lower() {
        if (p.grounded) {
            val k = wind()
            locomotion(40f + 62f * k, 0.55f)
            o.v[Pose.PELVIS_POS + 2] -= 0.07f * k
            o.bend(Pose.PELVIS, 24f * k)
            plant(0.20f, 0.05f, 0.4f * k)
            return
        }
        val up = smooth(0f, 0.15f, p.airTime) * (1f - drop)
        o.pelvis(0f, height(8f + 40f * drop), 0f)
        o.turn(Pose.PELVIS, 3f - 10f * up + 10f * drop)
        air(0, 0.04f + 0.20f * up, -0.10f - 0.14f * up + 0.14f * drop, 52f - 44f * drop)
        air(1, 0.03f + 0.08f * up, -0.04f - 0.07f * up + 0.10f * drop, 48f - 40f * drop)
    }

    override fun ClipRig.torso() = stretch()

    protected fun ClipRig.stretch() {
        val up = smooth(0f, 0.15f, p.airTime) * (1f - drop)
        o.turn(Pose.SPINE, -6f * up + 6f * drop)
        o.turn(Pose.CHEST, -7f * up)
        o.turn(Pose.NECK, -7f)
        o.turn(Pose.HEAD, -8f)
        shrugBoth(24f * up, 6f)
        load()
    }

    /** Tronco vencido y brazos atrás: el salto se arma. */
    protected fun ClipRig.load() {
        val k = wind()
        if (k <= 0f) return
        o.bend(Pose.SPINE, 14f * k)
        o.bend(Pose.CHEST, 8f * k)
        o.bend(Pose.NECK, -16f * k)
    }

    protected fun ClipRig.armsBack() {
        val k = wind()
        if (k <= 0f) return
        for (side in 0..1) {
            val s = sign(side)
            val h = shoulder(side)
            pull(side, h.x + 0.14f * s, h.y - 0.44f, h.z - 0.26f, k)
            o.fingers(side, 0.2f * s, -0.9f, -0.5f)
        }
    }

    /** Brazo arriba, a la caja de colisión de la mano y, cuando el balón pasa cerca, exactamente a él. */
    protected fun ClipRig.reachUp(side: Int, up: Float, aim: Float) {
        val s = sign(side)
        reach(side, 0.16f, -0.10f, 0.26f)
        val h = raised(side)
        pull(side, h.x, h.y - 0.10f, h.z, up)
        o.fingers(side, 0.08f * s, 1f, 0.22f)
        o.elbow(side, 1f * s, -0.4f, 0.3f)
        exact[side] = p.airTime > 0.10f
        val near = smooth(1.15f, 0.65f, ball.dst(shoulder(side))) * aim
        if (near > 0f) point(side, ball.x, ball.y, ball.z, 0.17f, near)
    }

    override fun ClipRig.lowerBranch() = if (p.grounded) 1 else 0
    override fun ClipRig.upperBranch() = (if (hasBall) 1 else 0) + if (p.grounded) 2 else 0
}

/** Estirón explosivo con la mano armada atrás y manotazo descendente con la muñeca. */
object BlockSwatOneHand : Leap() {
    private val SWAT = KeyframeCurve(Ease.EASE_OUT_SNAP, 0f, 0f, 0.16f, 1f, 0.34f, 1f)

    private val FOLD = KeyframeCurve(0f, 0f, 0.18f, 1f, 0.34f, 1f)
    private val WRIST = KeyframeCurve(0f, 0f, 0.05f, 0.1f, 0.15f, 1f, 0.34f, 1f)

    /** Desde el contacto o, si no lo hay, al empezar a caer. */
    private fun ClipRig.swat(curve: KeyframeCurve = SWAT): Float {
        val touched = session.blocker === p && session.blockAge < 0.7f
        return curve.at(if (touched) session.blockAge else p.airTime - p.apexTime * 1.02f)
    }

    override fun ClipRig.torso() {
        val up = smooth(0f, 0.12f, p.airTime) * (1f - drop)
        val swat = swat(FOLD)
        // Espalda en arco con el hombro de tapar apuntando al balón; al golpear, todo el tronco se pliega detrás del brazo.
        o.turn(Pose.SPINE, -9f * up + 28f * swat, -11f * up + 24f * swat, -8f * up + 14f * swat)
        o.turn(Pose.CHEST, -9f * up + 20f * swat, -15f * up + 32f * swat, -9f * up + 12f * swat)
        o.turn(Pose.NECK, -4f - 14f * swat, 14f * up - 26f * swat, 8f * up - 8f * swat)
        o.turn(Pose.HEAD, -9f)
        o.shrug(1, 32f * up * (1f - swat), 8f + 15f * swat)
        o.shrug(0, -4f * up, 2f)
        load()
    }

    override fun ClipRig.arms() {
        val swat = swat()
        reachUp(1, smooth(0f, 0.11f, p.airTime), 1f - swat)
        // Cruza de arriba abajo por delante del cuerpo, con la palma por delante.
        val s = shoulder(1)
        pull(1, s.x - 0.32f * swat, s.y + 0.56f - 1.02f * swat, s.z + 0.24f + 0.22f * swat * (1f - swat) * 4f, swat)
        // La muñeca restalla la última.
        val wrist = swat(WRIST)
        o.fingers(1, -0.5f * wrist, 1f - 2f * wrist, 0.22f + 0.7f * wrist)
        // El otro brazo, recogido contra el costado; al caer se abre para equilibrar.
        reach(0, 0.14f + 0.26f * drop, -0.24f + 0.10f * drop, 0.20f)
        o.fingers(0, 0.4f, 0.5f, 0.6f)
        o.elbow(0, -0.7f, -0.7f, -0.5f)
        armsBack()
    }
}

/** Persigue la bandeja y aplasta el balón contra el tablero con la palma abierta. */
object BlockPinBackboard : Leap() {
    private fun ClipRig.pinned() = session.blocker === p && session.blockAge < 0.16f

    override fun ClipRig.torso() {
        val up = smooth(0f, 0.12f, p.airTime) * (1f - drop)
        o.turn(Pose.SPINE, -4f * up, 10f * up, 6f * up)
        o.turn(Pose.CHEST, -8f * up, 14f * up, 8f * up)
        o.turn(Pose.NECK, -9f, -16f * up, -8f * up)
        o.turn(Pose.HEAD, -14f * up)
        o.shrug(1, 30f * up, 14f)
        o.shrug(0, -2f, 4f)
        load()
    }

    override fun ClipRig.arms() {
        reachUp(1, smooth(0f, 0.12f, p.airTime), 1f)
        if (pinned()) {
            val b = session.blockPoint
            t.set(b).sub(p.pos)
            point(1, t.dot(p.right), t.y, t.dot(p.forward), 0.15f, 1f - smooth(0.10f, 0.16f, session.blockAge))
        }
        o.fingers(1, 0f, 1f, 0.10f)
        o.palm(1, 0f)
        reach(0, 0.26f, -0.30f, -0.06f)
        o.fingers(0, -0.5f, -0.6f, 0.4f)
        relaxedElbow(0, 0.9f)
        armsBack()
    }
}

/** Zancada a fondo y zarpazo con la palma exacta de la física del robo. */
object StealPokeLunge : Motion() {
    private val STRIKE = KeyframeCurve(0f, 0.15f, 0.05f, 0.9f, 0.10f, 1f, 0.29f, 1f, 0.36f, 0.7f)

    private fun ClipRig.arm() = if (session.steals.armOf(p) > 0f) 1 else 0

    override fun ClipRig.lower() {
        val k = STRIKE.at(moveClock)
        val arm = arm()
        val s = sign(arm)
        locomotion(66f + 22f * k, 0.5f)
        o.bend(Pose.PELVIS, 12f + 10f * k, 15f * s * k, 7f * s * k)
        o.v[Pose.PELVIS_POS] += 0.05f * s * k
        o.v[Pose.PELVIS_POS + 2] += 0.12f * k
        // Zancada con el pie del mismo lado; la otra pierna empuja estirada detrás.
        val a = Pose.LEGS + arm * Pose.LEG
        o.foot(arm, MathUtils.lerp(o.v[a], 0.20f * s, k), MathUtils.lerp(o.v[a + 1], BodyShape.ANKLE, k), MathUtils.lerp(o.v[a + 2], 0.48f, k), MathUtils.lerp(o.v[a + 3], -6f, k), 0.2f)
        val b = Pose.LEGS + (1 - arm) * Pose.LEG
        o.foot(1 - arm, MathUtils.lerp(o.v[b], -0.20f * s, k), MathUtils.lerp(o.v[b + 1], BodyShape.ANKLE + 0.03f, k), MathUtils.lerp(o.v[b + 2], -0.34f, k), MathUtils.lerp(o.v[b + 3], 34f, k), 0.2f)
    }

    override fun ClipRig.torso() {
        val k = STRIKE.at(moveClock)
        val s = sign(arm())
        // El hombro que roba baja y se adelanta.
        o.turn(Pose.SPINE, 11f + 9f * k, 14f * s * k, 9f * s * k)
        o.turn(Pose.CHEST, 3f + 4f * k, 20f * s * k, 9f * s * k)
        o.turn(Pose.NECK, -17f - 5f * k, -24f * s * k, -10f * s * k)
        o.shrug(arm(), -9f * k, 20f * k)
    }

    override fun ClipRig.arms() {
        val k = STRIKE.at(moveClock)
        val arm = arm()
        val s = sign(arm)
        if (p.move == Move.STEAL) {
            session.steals.palm(p, t).sub(p.pos)
            val right = t.dot(p.right)
            val front = t.dot(p.forward)
            val up = t.y
            reach(arm, 0.10f, -0.30f, 0.24f)
            pull(arm, right, up, front, k)
            exact[arm] = true
        } else {
            // Ya tocó el balón: la mano sigue de largo hacia fuera.
            reach(arm, 0.10f + 0.26f * k, -0.30f + 0.10f * k, 0.24f + 0.20f * k)
        }
        o.fingers(arm, -0.4f * s, -0.1f, 1f)
        relaxedElbow(arm, 0.9f)
        reach(1 - arm, 0.30f + 0.08f * k, -0.18f + 0.12f * k, -0.06f - 0.10f * k)
        o.fingers(1 - arm, -0.6f * s, 0.3f, 0.3f)
        relaxedElbow(1 - arm, 0.9f)
    }

    override fun ClipRig.lowerBranch() = arm()
    override fun ClipRig.upperBranch() = (if (p.move == Move.STEAL) 0 else 2) + arm()
}

/** El zarpazo dio en el aire: el cuerpo se va detrás de la mano y tarda en volver a colocarse. */
object StealWhiffRecoil : Motion() {
    private val SPILL = KeyframeCurve(0f, 0.8f, 0.09f, 1f, 0.24f, 0.6f, 0.42f, 0f)

    private fun ClipRig.arm() = if (session.steals.armOf(p) > 0f) 1 else 0

    override fun ClipRig.lower() {
        val k = SPILL.at(lowerClock)
        val s = sign(arm())
        locomotion(60f + 20f * k, 0.7f)
        o.v[Pose.PELVIS_POS] += 0.05f * s * k
        o.v[Pose.PELVIS_POS + 2] += 0.12f * k
        o.bend(Pose.PELVIS, 10f + 15f * k, 20f * s * k, -8f * s * k)
    }

    override fun ClipRig.torso() {
        val k = SPILL.at(upperClock)
        val s = sign(arm())
        o.turn(Pose.SPINE, 10f + 11f * k, 18f * s * k, -8f * s * k)
        o.turn(Pose.CHEST, 3f, 22f * s * k)
        o.turn(Pose.NECK, -15f, -32f * s * k)
    }

    override fun ClipRig.arms() {
        val k = SPILL.at(upperClock)
        val arm = arm()
        val s = sign(arm)
        reach(arm, 0.22f - 0.42f * k, -0.26f, 0.26f + 0.14f * k)
        o.fingers(arm, -0.8f * s * k, -0.3f, 0.7f)
        relaxedElbow(arm, 0.9f)
        reach(1 - arm, 0.30f + 0.16f * k, -0.18f + 0.22f * k, 0.10f - 0.24f * k)
        o.fingers(1 - arm, -1f * s, 0.3f, 0.2f)
        o.elbow(1 - arm, -0.5f * s, -1f, -0.3f)
    }

    override fun ClipRig.lowerBranch() = arm()
    override fun ClipRig.upperBranch() = arm()
}

/** Le han sacado el balón de un manotazo: respingo atrás, manos que lo buscan y la vista detrás de él. */
object StealJolt : Motion() {
    private val SHOCK = KeyframeCurve(0f, 0f, 0.07f, 1f, 0.16f, 0.75f, 0.30f, 0.15f)

    private fun ClipRig.lost() = guardSide

    override fun ClipRig.lower() {
        val k = SHOCK.at(lowerClock)
        val s = sign(lost())
        locomotion(56f + 24f * k, 0.7f)
        o.v[Pose.PELVIS_POS] -= 0.07f * s * k
        o.v[Pose.PELVIS_POS + 2] -= 0.09f * k
        o.bend(Pose.PELVIS, 4f - 9f * k, -10f * s * k, 6f * s * k)
    }

    override fun ClipRig.torso() {
        val k = SHOCK.at(upperClock)
        val s = sign(lost())
        o.turn(Pose.SPINE, 10f - 4f * k, -14f * s * k, 9f * s * k)
        o.turn(Pose.CHEST, 4f + 6f * k, -16f * s * k, 6f * s * k)
        o.turn(Pose.NECK, 4f * k, -20f * s * k)
        o.turn(Pose.HEAD, 7f * k, -14f * s * k)
        shrugBoth(17f * k, 4f)
    }

    override fun ClipRig.arms() {
        val k = SHOCK.at(upperClock)
        for (side in 0..1) {
            val s = sign(side)
            val grab = if (side == lost()) 1f else 0f
            reach(side, 0.24f + 0.10f * k, -0.22f + 0.10f * k * (1f - grab), 0.22f + 0.16f * grab * k)
            o.fingers(side, 0.6f * s * k, 0.2f - 0.6f * grab, 0.8f)
            o.elbow(side, 0.9f * s, -0.3f, -0.6f)
        }
    }

    override fun ClipRig.lowerBranch() = lost()
    override fun ClipRig.upperBranch() = lost()
}

/** Salto de costado con los dos brazos a la línea del pase. */
object PassInterceptLeap : Leap() {
    private fun ClipRig.side() = MathUtils.clamp(ball.x * 1.6f, -1f, 1f)

    override fun ClipRig.lower() {
        val up = smooth(0f, 0.14f, p.airTime) * (1f - drop)
        val s = side()
        o.pelvis(0f, height(12f + 30f * drop), 0f)
        o.turn(Pose.PELVIS, 2f + 6f * drop, 0f, 15f * s * up)
        // La pierna de impulso queda colgando atrás y la otra se recoge.
        o.foot(0, -0.10f - 0.20f * max(s, 0f) * up, BodyShape.ANKLE + 0.06f + 0.24f * up * max(-s, 0f), -0.08f * up, 42f * up, 0.3f)
        o.foot(1, 0.10f - 0.20f * MathUtils.clamp(s, -1f, 0f) * up, BodyShape.ANKLE + 0.06f + 0.24f * up * max(s, 0f), -0.08f * up, 42f * up, 0.3f)
    }

    override fun ClipRig.torso() {
        val up = smooth(0f, 0.14f, p.airTime) * (1f - drop)
        val s = side()
        o.turn(Pose.SPINE, 0f, -6f * s * up, 12f * s * up)
        o.turn(Pose.CHEST, -4f * up, -8f * s * up, 10f * s * up)
        o.turn(Pose.NECK, -7f, 4f * s * up, -18f * s * up)
        shrugBoth(20f * up, 10f)
    }

    override fun ClipRig.arms() {
        if (hasBall) {
            hold(0.125f, elbows = 0.6f)
            return
        }
        val up = smooth(0f, 0.13f, p.airTime)
        for (side in 0..1) {
            reachUp(side, up * 0.7f, 0f)
            exact[side] = true
            point(side, ball.x + 0.10f * sign(side), ball.y, ball.z, 0.12f, up * smooth(2.4f, 1.1f, ball.dst(shoulder(side))))
        }
    }
}

/** De espaldas al rival, cadera baja que empuja y codos abiertos. */
object BoxOutSeal : Motion() {
    override fun ClipRig.lower() {
        val push = wave(4.2f)
        locomotion(86f, 1f)
        o.v[Pose.PELVIS_POS + 2] -= 0.11f + 0.03f * push
        o.bend(Pose.PELVIS, 21f + 3f * push, 0f, 3f * wave(2.9f))
    }

    override fun ClipRig.torso() {
        val sway = wave(2.9f)
        o.turn(Pose.SPINE, 4f, 5f * sway, 4f * sway)
        o.turn(Pose.CHEST, -7f, 4f * sway)
        o.turn(Pose.NECK, -17f)
        o.turn(Pose.HEAD, -14f)
        shrugBoth(9f, -7f)
    }

    override fun ClipRig.arms() {
        val pulse = wave(6f)
        for (side in 0..1) {
            val s = sign(side)
            // Brazos abiertos y atrás: el cuerpo ocupa el doble.
            reach(side, 0.40f, 0.10f + 0.04f * pulse * s, -0.02f)
            o.fingers(side, 0.45f * s, 0.9f, 0.1f)
            o.elbow(side, 1f * s, -0.35f, -0.6f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** El que busca el rebote por fuera: hombro metido y brazo que pasa por encima del que sella. */
object BoxOutSwim : Motion() {
    private fun ClipRig.side() = if (p.boxSide > 0f) 1 else 0

    override fun ClipRig.lower() {
        val s = sign(side())
        val drive = wave(5f)
        locomotion(66f, 0.6f)
        o.v[Pose.PELVIS_POS] += 0.08f * s
        o.v[Pose.PELVIS_POS + 2] += 0.05f + 0.02f * drive
        o.bend(Pose.PELVIS, 13f, 17f * s, 9f * s)
    }

    override fun ClipRig.torso() {
        val s = sign(side())
        o.turn(Pose.SPINE, 9f, 12f * s, 9f * s)
        o.turn(Pose.CHEST, 3f, 14f * s, 5f * s)
        o.turn(Pose.NECK, -16f, -18f * s, -8f * s)
        o.turn(Pose.HEAD, -12f)
        o.shrug(side(), 16f, 14f)
    }

    override fun ClipRig.arms() {
        val over = side()
        val s = sign(over)
        val k = smooth(0f, 0.18f, upperClock)
        // Un brazo nada por encima del hombro del rival y el otro le aguanta la espalda.
        reach(over, 0.16f, -0.10f + 0.48f * k, 0.30f + 0.10f * k)
        o.fingers(over, -0.2f * s, 0.8f, 0.7f)
        o.elbow(over, 0.9f * s, -0.2f, 0.3f)
        reach(1 - over, 0.10f, -0.12f, 0.36f)
        o.fingers(1 - over, 0.3f * s, 0.9f, 0.3f)
        o.elbow(1 - over, -0.9f * s, -0.4f, -0.2f)
    }

    override fun ClipRig.lowerBranch() = side()
    override fun ClipRig.upperBranch() = side()
}

/** Caza el rebote en lo más alto con las dos manos y cae con los codos abiertos. */
object ReboundSnatchTwoHand : Leap() {
    override fun ClipRig.torso() {
        stretch()
        if (!hasBall) return
        val chin = smooth(0f, 0.18f, upperClock)
        o.bend(Pose.SPINE, 11f * chin)
        o.bend(Pose.CHEST, 9f * chin)
        o.bend(Pose.NECK, -8f * chin)
    }

    override fun ClipRig.arms() {
        if (hasBall) {
            // Un tirón seco hacia la barbilla con los codos como alas.
            hold(0.125f, elbows = 1.1f)
            return
        }
        val up = smooth(0f, 0.15f, p.airTime) * (1f - 0.35f * drop)
        for (side in 0..1) {
            reachUp(side, up, 0f)
            point(side, ball.x + 0.12f * sign(side), ball.y, ball.z, 0.08f, up * smooth(1.35f, 0.75f, ball.dst(shoulder(side))))
        }
        armsBack()
    }
}

/** Plancha en horizontal, manos al balón, deslizamiento sobre el pecho y giro sobre el costado para levantarse. */
object HustleDiveLayout : Motion() {
    private val DOWN = KeyframeCurve(0f, 0.35f, 0.15f, 1f, 0.70f, 1f, 0.92f, 0.45f, Player.DIVE_TIME, 0f)
    private val HIPS = KeyframeCurve(0f, 0.80f, 0.12f, 0.50f, 0.26f, 0.19f, 0.70f, 0.19f, 0.92f, 0.52f, Player.DIVE_TIME, 0.99f)
    private val ROLL = KeyframeCurve(0.45f, 0f, 0.74f, 38f, Player.DIVE_TIME, 0f)

    override fun ClipRig.lower() {
        val down = DOWN.at(moveClock)
        val fallFront = p.fallX * p.forward.x + p.fallZ * p.forward.z
        val fallRight = p.fallX * p.right.x + p.fallZ * p.right.z
        val yaw = atan2(-fallRight, fallFront) * MathUtils.radiansToDegrees * smooth(0f, 0.6f, down)
        o.pelvis(0f, HIPS.at(moveClock), 0f)
        o.turn(Pose.PELVIS, 80f * down, yaw, ROLL.at(moveClock))
        for (side in 0..1) {
            val s = sign(side)
            val along = -0.84f + 0.08f * s
            // Los pies quedan al otro lado de la caída y vuelven debajo del cuerpo al levantarse.
            val wide = 0.15f * s
            val x = fallRight * along * down + wide * MathUtils.lerp(1f, fallFront, down)
            val z = fallFront * along * down + wide * MathUtils.lerp(0f, -fallRight, down)
            o.foot(side, x, BodyShape.ANKLE + (0.05f + 0.10f * (0.5f + 0.5f * s) * down) * down, z, 74f * down, 0.25f)
        }
    }

    override fun ClipRig.torso() {
        val down = DOWN.at(moveClock)
        o.turn(Pose.SPINE, -8f * down)
        o.turn(Pose.CHEST, -10f * down)
        o.turn(Pose.NECK, -22f * down)
        o.turn(Pose.HEAD, -20f * down)
    }

    override fun ClipRig.arms() {
        val time = moveClock
        val front = p.fallX * p.forward.x + p.fallZ * p.forward.z
        val right = p.fallX * p.right.x + p.fallZ * p.right.z
        val getUp = smooth(0.62f, 0.80f, time)
        val rest = smooth(0.90f, Player.DIVE_TIME, time)
        val up = MathUtils.lerp(0.20f - 0.13f * smooth(0.24f, 0.4f, time), 0.70f, rest)
        for (side in 0..1) {
            val s = sign(side)
            val ahead = MathUtils.lerp(1.04f, 0.42f, getUp)
            val gap = MathUtils.lerp(0.11f, 0.27f, getUp) * s
            o.wrist(side, right * ahead + gap * front, up, front * ahead - gap * right)
            o.fingers(side, right, 0.05f, front)
            o.elbow(side, front * s, 0.6f, -right * s)
        }
    }

    override fun ClipRig.upperBranch() = 0
}

/** Carga con el pecho y abrazo por el torso. */
object HardFoulWrap : Motion() {
    private val WRAP = KeyframeCurve(0f, 0f, 0.10f, 1f, 0.30f, 0.9f, 0.5f, 0.4f)

    override fun ClipRig.lower() {
        val k = WRAP.at(moveClock)
        locomotion(46f + 18f * k, 0.5f)
        o.v[Pose.PELVIS_POS + 2] += 0.10f * k
        o.bend(Pose.PELVIS, 9f + 11f * k, 9f * k)
    }

    override fun ClipRig.torso() {
        val k = WRAP.at(moveClock)
        o.turn(Pose.SPINE, 8f + 7f * k, 9f * k)
        o.turn(Pose.CHEST, 2f, 7f * k)
        o.turn(Pose.NECK, -13f, -15f * k)
        shrugBoth(6f * k, 20f * k)
    }

    override fun ClipRig.arms() {
        val k = WRAP.at(moveClock)
        for (side in 0..1) {
            val s = sign(side)
            reach(side, 0.24f - 0.32f * k, -0.14f, 0.28f + 0.20f * k)
            o.fingers(side, -1f * s, 0f, 0.55f)
            o.palm(side, 80f)
            o.elbow(side, 1f * s, -0.2f, 0f)
        }
    }

    override fun ClipRig.upperBranch() = 0
}
