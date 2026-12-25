package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Articulaciones en orden de evaluación: la pelvis es la raíz y de ella cuelgan 18 huesos. */
enum class Bone(val parent: Bone?) {
    PELVIS(null), SPINE(PELVIS), CHEST(SPINE), NECK(CHEST), HEAD(NECK),
    L_SHOULDER(CHEST), L_UPPER_ARM(L_SHOULDER), L_FOREARM(L_UPPER_ARM), L_HAND(L_FOREARM),
    R_SHOULDER(CHEST), R_UPPER_ARM(R_SHOULDER), R_FOREARM(R_UPPER_ARM), R_HAND(R_FOREARM),
    L_THIGH(PELVIS), L_SHIN(L_THIGH), L_FOOT(L_SHIN),
    R_THIGH(PELVIS), R_SHIN(R_THIGH), R_FOOT(R_SHIN);

    companion object {
        val SHOULDERS = arrayOf(L_SHOULDER, R_SHOULDER)
        val UPPER_ARMS = arrayOf(L_UPPER_ARM, R_UPPER_ARM)
        val FOREARMS = arrayOf(L_FOREARM, R_FOREARM)
        val HANDS = arrayOf(L_HAND, R_HAND)
        val THIGHS = arrayOf(L_THIGH, R_THIGH)
        val SHINS = arrayOf(L_SHIN, R_SHIN)
        val FEET = arrayOf(L_FOOT, R_FOOT)
    }
}

/** Longitudes del cuerpo en metros (altura total ≈ 1.94 m, 52 % de pierna). */
class BodyShape(val shoulderWidth: Float, val hipWidth: Float) {
    companion object {
        const val UPPER_ARM = 0.32f
        const val FOREARM = 0.29f
        const val THIGH = 0.475f
        const val SHIN = 0.465f
        const val ANKLE = 0.08f
        const val HIP_DROP = 0.05f

        /** Del tobillo a la puntera y al talón. */
        const val TOE = 0.21f
        const val HEEL = 0.105f

        /** Alturas sobre la pelvis. */
        const val SPINE_Y = 0.08f
        const val CHEST_Y = 0.25f
        const val NECK_Y = 0.505f
        const val HEAD_Y = 0.558f
        const val CLAVICLE_X = 0.045f
        const val CLAVICLE_Y = 0.43f
        const val SHOULDER_Y = 0.435f
    }
}

/**
 * Esqueleto jerárquico. El tronco se resuelve con cinemática directa y las extremidades con IK analítica de dos huesos
 * sobre las articulaciones que deja el tronco. Convenio local: +Y a lo largo del hueso, +Z al frente, +X a la izquierda.
 */
class Skeleton18(val shape: BodyShape) {
    /** Transformación de mundo de cada articulación. */
    val world = Array(Bone.entries.size) { Matrix4() }

    /** Raíz: pies del jugador y orientación. */
    val root = Matrix4()

    /** Plano de flexión de cada miembro y giro de cada mano en el cuadro anterior, en el marco del jugador. */
    private val bends = Array(4) { Vector3() }
    private val dirs = Array(4) { Vector3() }
    private val carried = Quaternion()
    private val hands = Array(2) { Quaternion() }
    private val settled = Array(Bone.entries.size) { Quaternion() }
    private var whip = 360f
    private var turnLimit = 360f
    private val rootTurn = Quaternion()
    private val turn = Quaternion()
    private val before = Vector3()
    private val before4 = Quaternion()

    private val local = Matrix4()
    private val x = Vector3()
    private val y = Vector3()
    private val z = Vector3()
    private val a = Vector3()
    private val mid = Vector3()
    private val end = Vector3()
    private val dir = Vector3()
    private val bend = Vector3()

    operator fun get(bone: Bone): Matrix4 = world[bone.ordinal]

    fun joint(bone: Bone, out: Vector3): Vector3 = world[bone.ordinal].getTranslation(out)

    fun setRoot(base: Vector3, forward: Vector3) {
        // X = Y × Z: la izquierda del jugador.
        val m = root.idt().`val`
        m[0] = forward.z
        m[2] = -forward.x
        m[8] = forward.x
        m[10] = forward.z
        m[12] = base.x
        m[13] = base.y
        m[14] = base.z
    }

    /**
     * Prepara un cuadro de [dt] segundos: codos, rodillas y muñecas no giran más rápido que un cuerpo real, así una
     * postura casi alineada nunca voltea la articulación de golpe. Con [cut] se parte de cero.
     */
    fun advance(dt: Float, cut: Boolean) {
        turnLimit = if (cut) 360f else TURN_RATE * dt
        whip = if (cut) 360f else WHIP_RATE * dt
        root.getRotation(rootTurn)
    }

    /** Cadena pelvis → cabeza y clavículas a partir de los canales de [pose]. */
    fun solveTorso(pose: Pose) {
        val v = pose.v
        local.setFromEulerAnglesRad(0f, 0f, 0f)
        rotate(Bone.PELVIS, root, -v[Pose.PELVIS_POS], v[Pose.PELVIS_POS + 1], v[Pose.PELVIS_POS + 2], v, Pose.PELVIS)
        child(Bone.SPINE, 0f, BodyShape.SPINE_Y, v, Pose.SPINE)
        child(Bone.CHEST, 0f, BodyShape.CHEST_Y - BodyShape.SPINE_Y, v, Pose.CHEST)
        child(Bone.NECK, 0f, BodyShape.NECK_Y - BodyShape.CHEST_Y, v, Pose.NECK)
        child(Bone.HEAD, 0f, BodyShape.HEAD_Y - BodyShape.NECK_Y, v, Pose.HEAD)
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            val bone = Bone.SHOULDERS[side]
            val lift = v[Pose.SHRUG + side * 2]
            val reach = v[Pose.SHRUG + side * 2 + 1]
            local.setToTranslation(sign * BodyShape.CLAVICLE_X, BodyShape.CLAVICLE_Y - BodyShape.CHEST_Y, 0f)
                .rotate(Vector3.Z, sign * lift).rotate(Vector3.Y, -sign * reach)
            world[bone.ordinal].set(world[bone.parent!!.ordinal]).mul(local)
            settle(bone, joint(bone, mid))
            // El hombro cuelga del extremo de la clavícula.
            local.setToTranslation(sign * (shape.shoulderWidth - BodyShape.CLAVICLE_X), BodyShape.SHOULDER_Y - BodyShape.CLAVICLE_Y, 0f)
            world[Bone.UPPER_ARMS[side].ordinal].set(world[bone.ordinal]).mul(local)
            local.setToTranslation(sign * shape.hipWidth, -BodyShape.HIP_DROP, 0f)
            world[Bone.THIGHS[side].ordinal].set(world[Bone.PELVIS.ordinal]).mul(local)
        }
    }

    private fun rotate(bone: Bone, parent: Matrix4, px: Float, py: Float, pz: Float, v: FloatArray, at: Int) {
        // Giro vertical, después inclinación al frente y por último lateral.
        local.setToTranslation(px, py, pz).rotate(Vector3.Y, v[at + 1]).rotate(Vector3.X, v[at]).rotate(Vector3.Z, v[at + 2])
        world[bone.ordinal].set(parent).mul(local)
        settle(bone, joint(bone, mid))
    }

    private fun child(bone: Bone, px: Float, py: Float, v: FloatArray, at: Int) =
        rotate(bone, world[bone.parent!!.ordinal], px, py, 0f, v, at)

    /** Brazo hasta la muñeca [target]; [pole] señala hacia dónde apunta el codo y [handDir] los dedos. */
    fun solveArm(side: Int, target: Vector3, pole: Vector3, handDir: Vector3, front: Vector3, palm: Float) {
        limb(side, Bone.UPPER_ARMS[side], Bone.FOREARMS[side], target, BodyShape.UPPER_ARM, BodyShape.FOREARM, MIN_ARM, pole, -1f)
        before.set(end).sub(mid).nor()
        y.set(handDir)
        if (y.len2() < 1e-4f) y.set(before)
        y.nor()
        // La muñeca se dobla como mucho WRIST grados respecto al antebrazo.
        val straight = y.dot(before)
        if (straight < WRIST_COS) {
            y.mulAdd(before, -straight)
            if (y.len2() < 1e-4f) y.set(front).mulAdd(before, -front.dot(before))
            y.nor().scl(WRIST_SIN).mulAdd(before, WRIST_COS)
        }
        // Dorso de la mano: arriba con los dedos al frente, atrás con los dedos arriba y al frente con los dedos abajo.
        z.set(front).scl(-y.y).add(0f, 1f - abs(y.y), 0f)
        place(Bone.HANDS[side], end, y, z)
        val m = world[Bone.HANDS[side].ordinal].rotate(Vector3.Y, palm)
        m.getRotation(turn, true)
        turn.mulLeft(before4.set(rootTurn).conjugate())
        val previous = hands[side]
        val angle = 2f * acos(min(1f, abs(turn.dot(previous)))) * MathUtils.radiansToDegrees
        if (angle > turnLimit) turn.set(before4.set(previous).slerp(turn, turnLimit / angle)).nor()
        previous.set(turn)
        turn.mulLeft(rootTurn)
        m.set(end, turn)
    }

    /** Pierna hasta el tobillo [target]; la rodilla se dobla hacia [pole]. */
    fun solveLeg(side: Int, target: Vector3, pole: Vector3, footUp: Vector3, footFront: Vector3) {
        limb(2 + side, Bone.THIGHS[side], Bone.SHINS[side], target, BodyShape.THIGH, BodyShape.SHIN, MIN_LEG, pole, 1f)
        y.set(footUp)
        z.set(footFront)
        place(Bone.FEET[side], end, y, z)
    }

    /**
     * IK de dos huesos. Los dos segmentos comparten el eje de la bisagra, así la malla se dobla sin retorcerse.
     * [shortest]: distancia con la articulación en su tope de flexión. [facing] = 1 si la articulación apunta al frente del hueso (rodilla) y -1 si apunta detrás (codo).
     */
    private fun limb(index: Int, upper: Bone, lower: Bone, target: Vector3, l1: Float, l2: Float, shortest: Float, pole: Vector3, facing: Float) {
        joint(upper, a)
        dir.set(target).sub(a)
        val raw = dir.len()
        if (raw < 1e-4f) dir.set(0f, -1f, 0f) else dir.scl(1f / raw)
        val d = MathUtils.clamp(raw, shortest, l1 + l2 - 0.003f)
        val along = (l1 * l1 - l2 * l2 + d * d) / (2f * d)
        val height = sqrt(max(0f, l1 * l1 - along * along))
        bend.set(pole).mulAdd(dir, -pole.dot(dir))
        if (bend.len2() < 1e-5f) {
            root.getTranslation(bend)
            bend.set(root.`val`[8], 0f, root.`val`[10]).scl(facing).mulAdd(dir, -dir.dot(bend))
        }
        if (bend.len2() < 1e-5f) bend.set(dir.y, -dir.x, 0f)
        bend.nor()
        follow(index)
        joint(upper, a)
        mid.set(a).mulAdd(dir, along).mulAdd(bend, height)
        end.set(a).mulAdd(dir, d)
        val m = bend.scl(facing)
        y.set(mid).sub(a).nor()
        z.set(m)
        place(upper, a, y, z)
        settle(upper, a)
        // La cadena se rehace desde donde quedó el hueso superior.
        end.sub(mid)
        mid.set(world[upper.ordinal].`val`.let { x.set(it[4], it[5], it[6]) }).scl(l1).add(a)
        end.add(mid)
        y.set(end).sub(mid).nor()
        z.set(m)
        place(lower, mid, y, z)
        settle(lower, mid)
        end.set(world[lower.ordinal].`val`.let { x.set(it[4], it[5], it[6]) }).scl(l2).add(mid)
    }

    /** Última garantía: ningún hueso gira más de [whip] grados en un cuadro, venga de donde venga. */
    private fun settle(bone: Bone, origin: Vector3) {
        world[bone.ordinal].getRotation(turn, true)
        val previous = settled[bone.ordinal]
        val angle = 2f * acos(min(1f, abs(turn.dot(previous)))) * MathUtils.radiansToDegrees
        if (angle > whip) {
            turn.set(before4.set(previous).slerp(turn, whip / angle)).nor()
            world[bone.ordinal].set(origin, turn)
        }
        previous.set(turn)
    }

    /**
     * Lleva el plano de flexión anterior hacia [bend] sin superar el giro permitido alrededor del miembro. El plano viaja
     * con el hueso cuando este cambia de dirección, así nunca queda indefinido.
     */
    private fun follow(index: Int) {
        val stored = bends[index]
        val from = dirs[index]
        if (turnLimit < 360f && from.len2() > 0.5f) {
            rootTurn.transform(a.set(from))
            rootTurn.transform(before.set(stored))
            carried.setFromCross(a, dir).transform(before)
            before.mulAdd(dir, -before.dot(dir)).nor()
            val angle = acos(MathUtils.clamp(before.dot(bend), -1f, 1f)) * MathUtils.radiansToDegrees
            if (angle > turnLimit) {
                x.set(before).crs(bend)
                bend.set(before).rotate(dir, if (x.dot(dir) < 0f) -turnLimit else turnLimit)
            }
        }
        before4.set(rootTurn).conjugate()
        before4.transform(stored.set(bend))
        before4.transform(from.set(dir))
    }

    /** +Y local = [up] y +Z local lo más cerca posible de [front]. */
    private fun place(bone: Bone, origin: Vector3, up: Vector3, front: Vector3) {
        x.set(up).crs(front)
        if (x.len2() < 1e-6f) x.set(root.`val`[0], root.`val`[1], root.`val`[2])
        x.nor()
        val zx = x.y * up.z - x.z * up.y
        val zy = x.z * up.x - x.x * up.z
        val zz = x.x * up.y - x.y * up.x
        val m = world[bone.ordinal].`val`
        m[0] = x.x; m[1] = x.y; m[2] = x.z; m[3] = 0f
        m[4] = up.x; m[5] = up.y; m[6] = up.z; m[7] = 0f
        m[8] = zx; m[9] = zy; m[10] = zz; m[11] = 0f
        m[12] = origin.x; m[13] = origin.y; m[14] = origin.z; m[15] = 1f
    }

    /** Postura de referencia de la malla: erguido, con brazos y piernas rectos hacia abajo. */
    fun bindPose() {
        root.idt()
        val pose = Pose()
        pose.v[Pose.PELVIS_POS + 1] = 1f
        solveTorso(pose)
        val down = Vector3(0f, -1f, 0f)
        for (side in 0..1) {
            joint(Bone.UPPER_ARMS[side], a)
            straight(Bone.UPPER_ARMS[side], a, 0f, down)
            straight(Bone.FOREARMS[side], a, BodyShape.UPPER_ARM, down)
            straight(Bone.HANDS[side], a, BodyShape.UPPER_ARM + BodyShape.FOREARM, down)
            joint(Bone.THIGHS[side], a)
            straight(Bone.THIGHS[side], a, 0f, down)
            straight(Bone.SHINS[side], a, BodyShape.THIGH, down)
            straight(Bone.FEET[side], a, BodyShape.THIGH + BodyShape.SHIN, Vector3(0f, 1f, 0f))
        }
    }

    private fun straight(bone: Bone, from: Vector3, drop: Float, up: Vector3) {
        end.set(from.x, from.y - drop, from.z)
        place(bone, end, up, z.set(0f, 0f, 1f).cpy())
    }

    companion object {
        /** Tope de flexión de codos y rodillas en grados; por el otro lado nunca pasan de rectos. */
        const val MAX_FLEX = 138f

        /** Grados por segundo. */
        private const val TURN_RATE = 800f
        private const val WHIP_RATE = 2500f
        private const val WRIST = 86f
        private val WRIST_COS = MathUtils.cosDeg(WRIST)
        private val WRIST_SIN = MathUtils.sinDeg(WRIST)
        val MIN_ARM = folded(BodyShape.UPPER_ARM, BodyShape.FOREARM)
        val MIN_LEG = folded(BodyShape.THIGH, BodyShape.SHIN)

        private fun folded(a: Float, b: Float) = sqrt(a * a + b * b + 2f * a * b * MathUtils.cosDeg(MAX_FLEX))
    }
}
