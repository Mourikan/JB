package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Un clip del catálogo. Escribe por separado lo que mueve la capa base ([lower]: pelvis y piernas) y la superior
 * ([torso] y después [arms], con los hombros ya en su sitio): cada mitad puede sonar con la de otro clip.
 */
abstract class Motion {
    abstract fun ClipRig.lower()
    abstract fun ClipRig.torso()
    abstract fun ClipRig.arms()

    /** Cambian cuando el clip salta a otra rama (lado, fase, mano): obligan a fundir. */
    open fun ClipRig.lowerBranch(): Int = 0
    open fun ClipRig.upperBranch(): Int = hand
}

/** Estado físico que leen los clips y las piezas de cuerpo con las que se escriben. Marco del jugador: derecha, arriba, frente. */
class ClipRig(private val skeleton: Skeleton18) {
    lateinit var session: GameSession
    lateinit var p: Player
    lateinit var o: Pose
    var hasBall = false
    var clock = 0f

    /** 0..1: mate soltado antes de tiempo; el brazo deja la carga y va directo al aro. */
    var rush = 0f

    /** Tiempo desde que se soltó el tiro o el pase. */
    var follow = 9f

    /** Segundos del gesto en curso: sigue corriendo si la acción ya acabó pero el gesto aún se está viendo. */
    var moveClock = 0f

    /** Segundos que lleva sonando el clip de cada capa. */
    var lowerClock = 0f
    var upperClock = 0f

    /** Metros recorridos desde que empezó el clip de las piernas. */
    var travel = 0f

    /** Ritmo de carrera 0..1 y zancada en el marco del jugador. */
    var run = 0f

    /** Soltura de la zancada: plena desde el trote. */
    val stir: Float get() = min(run / JOG_RUN, 1f)

    /** Parte cumplida de la finta: hasta 0.41 engaña, hasta 0.80 quiebra y después sale. */
    val feint: Float get() = moveClock * p.pace / p.dribble.time
    var strideRight = 0f
    var strideFront = 1f
    var cycle = 0f
    var amplitude = 0f
    var duty = 0.6f

    /** Hacia dónde empuja el último corte. */
    var cutRight = 0f
    var cutFront = 1f

    /** Segundos desde el último choque de pecho y hacia dónde empuja. */
    var shock = 9f
    var shockRight = 0f
    var shockFront = 0f

    /** Balón y velocidad relativos a los pies. */
    val ball = Vector3()
    val ballVelocity = Vector3()

    /** Desvío del balón dibujado mientras el brazo lo carga (mates). */
    val load = Vector3()

    /** Contacto de cada mano con el balón. */
    val grip = BooleanArray(2)

    /** Mano que tiene que estar exactamente donde dice la física: tapón, robo y pase cortado. */
    val exact = BooleanArray(2)

    /** Lado del balón para quien defiende: 1 derecha, 0 izquierda. Con histéresis, para no cambiar de guardia en cada bote. */
    var guardSide = 1

    /** Pie apoyado que no debe resbalar. */
    val contact = BooleanArray(2)

    /** Contragiro de la zancada que la capa aditiva lleva a los hombros. */
    var hips = 0f

    private val shoulders = arrayOf(Vector3(), Vector3())
    val t = Vector3()
    private val q = Vector3()

    val hand: Int get() = if (p.handSide > 0f) 1 else 0
    val free: Int get() = 1 - hand
    fun sign(side: Int) = if (side == 0) -1f else 1f
    fun wave(rate: Float, phase: Float = 0f) = sin(clock * rate + phase)
    fun shoulder(side: Int): Vector3 = shoulders[side]

    /** 0 con el balón en lo alto del bote y 1 con el balón en el suelo. */
    val pound: Float get() = MathUtils.clamp(1f - (ball.y - 0.2f) / 0.7f, 0f, 1f)

    /** Bajada del salto, de 0 poco después del ápice a 1 al tocar suelo. */
    val drop: Float get() = smooth(p.apexTime * 1.15f, p.apexTime * 2f, p.airTime)

    /** Actualiza [guardSide] con el balón de este cuadro. */
    fun watch() {
        if (ball.x > 0.16f) guardSide = 1 else if (ball.x < -0.16f) guardSide = 0
    }

    // ---------------------------------------------------------------- piernas

    fun height(flex: Float) = BodyShape.HIP_DROP + BodyShape.ANKLE + legLength(flex)

    fun pelvisUp(up: Float) {
        o.v[Pose.PELVIS_POS + 1] = up
    }

    /** Zancada en la dirección real de marcha: la cadera sube en vuelo y baja en el apoyo, sin balancearse de lado. */
    fun locomotion(flex: Float, spread: Float = 0f, knees: Float = 0f) {
        val bob = -cos((cycle * 2f - duty) * MathUtils.PI2) * 0.030f * stir
        o.pelvis(0f, height(flex) - 0.035f * run + bob, 0f)
        hips = cos(cycle * MathUtils.PI2) * 8f * stir * strideFront
        o.turn(Pose.PELVIS, 0f, hips)
        for (side in 0..1) step(side, spread, knees)
    }

    private fun step(side: Int, spread: Float, knees: Float) {
        val sign = sign(side)
        var u = cycle + if (side == 0) 0.5f else 0f
        if (u >= 1f) u -= 1f
        val moving = min(amplitude / 0.18f, 1f)
        var along: Float
        val lift: Float
        val pitch: Float
        if (u < duty) {
            // Apoyo: retrocede a la velocidad del cuerpo; al final rueda sobre la puntera sin moverla.
            val s = u / duty
            val push = smooth(0.55f, 1f, s)
            pitch = 40f * push * run - 14f * run * (1f - smooth(0f, 0.2f, s))
            along = amplitude * (1f - 2f * s) + if (pitch > 0f) BodyShape.TOE * (1f - MathUtils.cosDeg(pitch)) else 0f
            lift = 0f
            contact[side] = true
        } else {
            val s = (u - duty) / (1f - duty)
            val ease = s * s * (3f - 2f * s)
            along = amplitude * (2f * ease - 1f)
            val arc = sin(MathUtils.PI * s)
            // El talón se recoge detrás, pasa bajo la cadera y la rodilla sale al frente sin llegar a la horizontal.
            val heel = sin(MathUtils.PI * s.pow(0.42f)).pow(1.35f)
            lift = arc * 0.05f * moving + heel * (0.098f + 0.192f * knees) * stir + 0.10f * run * (1f - s) * (1f - s)
            pitch = run * (62f * arc * (1f - s) + 40f * (1f - s) * (1f - s) - 14f * s * s)
            contact[side] = moving < 0.25f
        }
        // Paso lateral: la pierna que va detrás cruza por delante sin tocar a la otra; en postura abierta no se cruza.
        val crossing = abs(strideRight) * (1f - min(spread, 1f)) * MathUtils.clamp(amplitude / 0.2f, 0f, 1f) *
            if (sign * strideRight < 0f) 0.13f else -0.07f
        o.foot(
            side, (0.135f - 0.05f * run + 0.14f * spread) * sign + strideRight * along, BodyShape.ANKLE + lift,
            strideFront * along + crossing, pitch, 0.18f + 0.35f * spread
        )
    }

    /** Pies plantados: separación, adelantamiento del pie derecho y talones levantados 0..1. */
    fun plant(width: Float, rightLead: Float = 0f, heel: Float = 0f) {
        for (side in 0..1) {
            o.foot(side, width * sign(side), BodyShape.ANKLE, rightLead * sign(side), heel * 34f, 0.25f)
            contact[side] = heel < 0.05f
        }
    }

    /** Vuelo: [raise] cuánto sube el pie desde la suela y [front] hacia dónde se va. */
    fun air(side: Int, raise: Float, front: Float, pitch: Float, knee: Float = 0.15f, width: Float = 0.10f) =
        o.foot(side, width * sign(side), BodyShape.ANKLE + raise, front, pitch, knee)

    // ---------------------------------------------------------------- brazos

    /** Grados que hay que girar el tronco para encarar el balón: con el signo de los canales de giro. */
    fun toBall(limit: Float) = MathUtils.clamp(-atan2(ball.x, max(ball.z, 0.05f)) * MathUtils.radiansToDegrees, -limit, limit)

    /** Punto del mundo en el marco del jugador, en [t]. */
    fun local(x: Float, y: Float, z: Float): Vector3 {
        val dx = x - p.pos.x
        val dz = z - p.pos.z
        return t.set(dx * p.right.x + dz * p.right.z, y - p.pos.y, dx * p.forward.x + dz * p.forward.z)
    }

    /** Guarda dónde han quedado los hombros en el marco del jugador, con el tronco ya resuelto. */
    fun readShoulders() {
        for (side in 0..1) skeleton.joint(Bone.UPPER_ARMS[side], q).let { toLocal(it, shoulders[side]) }
    }

    private fun toLocal(world: Vector3, out: Vector3) {
        val m = skeleton.root.`val`
        val dx = world.x - m[12]
        val dy = world.y - m[13]
        val dz = world.z - m[14]
        out.set(-(dx * m[0] + dy * m[1] + dz * m[2]), dx * m[4] + dy * m[5] + dz * m[6], dx * m[8] + dy * m[9] + dz * m[10])
    }

    /** Muñeca relativa al hombro en los ejes del pecho: el brazo sigue al tronco. */
    fun reach(side: Int, outward: Float, up: Float, front: Float) {
        val m = skeleton[Bone.CHEST].`val`
        val r = skeleton.root.`val`
        val x = -outward * sign(side)
        val wx = m[0] * x + m[4] * up + m[8] * front
        val wy = m[1] * x + m[5] * up + m[9] * front
        val wz = m[2] * x + m[6] * up + m[10] * front
        val s = shoulders[side]
        o.wrist(side, s.x - (wx * r[0] + wy * r[1] + wz * r[2]), s.y + wx * r[4] + wy * r[5] + wz * r[6], s.z + wx * r[8] + wy * r[9] + wz * r[10])
    }

    /** Lleva la muñeca ya escrita hacia un punto en el marco del jugador, con peso [w]. */
    fun pull(side: Int, right: Float, up: Float, front: Float, w: Float) {
        val a = Pose.ARMS + side * Pose.ARM
        o.wrist(side, MathUtils.lerp(o.v[a], right, w), MathUtils.lerp(o.v[a + 1], up, w), MathUtils.lerp(o.v[a + 2], front, w))
    }

    /** Estira el brazo hacia un punto dejando la palma a [gap] de él; los dedos lo señalan. */
    fun point(side: Int, right: Float, up: Float, front: Float, gap: Float, w: Float = 1f) {
        val s = shoulders[side]
        q.set(right, up, front).sub(s)
        val d = max(q.len(), 1e-3f)
        val k = min(d - gap, ARM_REACH).coerceAtLeast(0.28f) / d
        pull(side, s.x + q.x * k, s.y + q.y * k, s.z + q.z * k, w)
        o.fingers(side, q.x / d, q.y / d, q.z / d)
    }

    fun relaxedElbow(side: Int, outward: Float = 0.45f) = o.elbow(side, outward * sign(side), -0.35f, -1f)

    /**
     * Brazo contrario a la pierna que avanza: codo a unos 85 grados pegado a las costillas y péndulo desde el hombro, en el
     * plano de la marcha. Andando cae casi estirado.
     */
    fun swingArm(side: Int, run: Float, drive: Float = 1f) {
        val swing = cos((cycle + if (side == 1) 0.5f else 0f) * MathUtils.PI2) * stir
        val upper = -11f * stir + swing * 24f * drive
        val fore = upper + 24f + 71f * stir
        val front = BodyShape.UPPER_ARM * MathUtils.sinDeg(upper) + BodyShape.FOREARM * MathUtils.sinDeg(fore)
        val up = -BodyShape.UPPER_ARM * MathUtils.cosDeg(upper) - BodyShape.FOREARM * MathUtils.cosDeg(fore)
        reach(side, 0.075f - 0.045f * stir - 0.02f * max(swing, 0f), up, front)
        o.fingers(side, -0.10f * sign(side), -MathUtils.cosDeg(fore), 0.25f + MathUtils.sinDeg(fore))
        o.palm(side, 80f)
        o.elbow(side, 0.22f * sign(side), -0.5f, -1f)
    }

    /** Las dos manos a los lados del balón. */
    fun hold(spread: Float = 0.135f, elbows: Float = 0f) {
        for (side in 0..1) {
            val s = sign(side)
            o.wrist(side, ball.x + load.x + spread * s, ball.y + load.y - 0.02f, ball.z + load.z - 0.10f)
            o.fingers(side, -0.25f * s, 0.15f, 1f)
            o.elbow(side, 0.9f * s, -1f + elbows, -0.2f)
            o.palm(side, 90f)
            grip[side] = true
        }
    }

    /** Mano de tiro debajo y detrás del balón, codo al aro; la otra solo guía. */
    fun shootingHands() {
        o.wrist(1, ball.x + 0.01f, ball.y - 0.13f, ball.z - 0.125f)
        o.fingers(1, 0f, 1f, 0.22f)
        o.elbow(1, 0.22f, -0.5f, 1f)
        o.wrist(0, ball.x - 0.145f, ball.y - 0.10f, ball.z)
        o.fingers(0, 0f, 1f, 0.2f)
        o.elbow(0, -0.55f, -0.5f, 0.8f)
        o.palm(0, 90f)
        grip[0] = true
        grip[1] = true
    }

    /** La muñeca queda doblada hacia el aro («cuello de cisne») y se deshace poco a poco. */
    fun gooseNeck() {
        val fade = smooth(0.40f, FOLLOW_TIME, follow)
        val snap = Ease.EASE_OUT_SNAP.shape(MathUtils.clamp(follow / 0.12f, 0f, 1f))
        reach(1, 0f, 0.56f - 0.58f * fade, 0.22f + 0.07f * fade)
        o.fingers(1, -0.1f, 1f - 2.1f * snap, 0.55f + 0.2f * snap)
        o.elbow(1, 0.35f, -0.5f, 0.8f)
        reach(0, -0.02f + 0.10f * fade, 0.34f - 0.50f * fade, 0.32f)
        o.fingers(0, 0.1f, 1f - fade, 0.35f)
        o.elbow(0, -0.6f, -0.5f, 0.6f)
    }

    fun shrugBoth(lift: Float, reach: Float) {
        o.shrug(0, lift, reach)
        o.shrug(1, lift, reach)
    }

    /**
     * IK del bote: la palma recibe el balón en lo alto, lo acompaña y lo empuja. Mientras está lejos espera sobre su
     * vertical. La muñeca se flexiona al empujar y se aplana al recibir.
     */
    fun followDribble() {
        val side = hand
        val top = ball.y + PALM_GAP
        val hover = MathUtils.clamp(session.handler.crest + 0.08f, 0.74f, 1.05f)
        val near = smooth(0.30f, 0.80f, ball.y)
        session.handler.dribbleOffset(p, t)
        val x = MathUtils.lerp(t.dot(p.right), ball.x, near)
        val z = MathUtils.lerp(t.dot(p.forward), ball.z, near)
        o.wrist(side, x, max(top, MathUtils.lerp(hover, max(top, hover - 0.10f), near)), z - 0.085f)
        val falling = MathUtils.clamp(-ballVelocity.y / 5f, 0f, 1f) * near
        val rising = MathUtils.clamp(ballVelocity.y / 5f, 0f, 1f) * near
        o.fingers(side, 0f, 0.10f - 1.0f * falling + 0.45f * rising, 1f)
        o.elbow(side, 0.55f * sign(side), -0.25f, -0.9f)
        // Un balón a ras de suelo sube solo del bote: la mano lo espera arriba.
        grip[side] = session.handler.state != BallState.BOUNCE && ball.y > 0.42f
        // Con el balón aún al otro lado, la mano que lo tenía lo acompaña hasta el relevo.
        val s = sign(free)
        val late = smooth(0f, 0.12f, ball.x * s)
        if (late <= 0f) return
        pull(free, ball.x + 0.03f * s, ball.y + PALM_GAP, ball.z - 0.085f, late)
        o.fingers(free, -0.3f * s, -0.2f, 1f)
        if (late > 0.5f && grip[side]) {
            grip[free] = true
            grip[side] = false
        }
    }

    /**
     * Cambio de mano: la vieja carga el balón y lo estrella contra el suelo, la nueva baja a recogerlo a la subida y sigue
     * botando. [across]: cuánto rodean el cuerpo los dedos; [down]: hacia dónde apuntan.
     */
    fun swapHands(down: Float, across: Float = 0.7f, front: Float = 0.6f) {
        val u = feint
        if (u >= RESUME) {
            followDribble()
            return
        }
        val settle = smooth(Dribble.EXIT - 0.04f, RESUME, u)
        for (k in 0..1) {
            val s = sign(k)
            val mine = k == hand
            val w = if (mine) smooth(0.57f, 0.76f, u) else 1f - smooth(Dribble.LOAD + 0.02f, 0.60f, u)
            reach(k, 0.18f, -0.38f, 0.28f)
            pull(k, ball.x + 0.12f * s * (1f - settle), ball.y + MathUtils.lerp(0.07f, PALM_GAP, settle), ball.z - 0.075f, w)
            o.fingers(k, -across * s * (1f - settle), MathUtils.lerp(down, 0f, settle), front)
            o.elbow(k, 0.8f * s, -0.2f, -0.9f)
            grip[k] = if (mine) u > 0.76f else u < Dribble.LOAD
        }
    }

    /** Manos de la caja de colisión del salto, tal como las usa la física. */
    fun raised(side: Int): Vector3 {
        p.raisedHand(sign(side), t).sub(p.pos)
        return t.set(t.dot(p.right), t.y, t.dot(p.forward))
    }

    companion object {
        const val FOLLOW_TIME = 0.62f
        const val PALM_GAP = 0.145f

        /** Ritmo de carrera del trote. */
        const val JOG_RUN = Player.JOG_SPEED / Player.MAX_SPEED

        /** Parte de la finta en la que la mano nueva ya bota con normalidad. */
        const val RESUME = 0.91f
        private const val ARM_REACH = 0.595f

        /** Longitud cadera-tobillo con la rodilla flexionada [flex] grados. */
        fun legLength(flex: Float): Float {
            val t = BodyShape.THIGH
            val s = BodyShape.SHIN
            return sqrt(t * t + s * s + 2f * t * s * MathUtils.cosDeg(MathUtils.clamp(flex, 5f, 112f)))
        }
    }
}
