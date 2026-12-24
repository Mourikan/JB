package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Jugador articulado. La pose se calcula cada frame en espacio de mundo (articulaciones + IK de dos huesos)
 * y cada segmento rígido se orienta entre sus dos articulaciones.
 */
class LowPolyPlayerModel : Disposable {
    private val models = ArrayList<Model>()

    private val torso = instance {
        part(FlatMesh.diffuse(Palette.IVORY)) {
            frustum(0f, 0f, 0f, 0.29f, 0.19f, 0.34f, 0.40f, 0.23f)
            frustum(0f, 0.34f, 0f, 0.40f, 0.23f, 0.16f, 0.24f, 0.15f)
        }
        part(FlatMesh.diffuse(Palette.CORAL)) {
            box(0f, 0.10f, 0f, 0.325f, 0.05f, 0.215f)
            box(0f, 0.27f, 0.105f, 0.045f, 0.16f, 0.03f)
            box(0f, 0.27f, -0.105f, 0.045f, 0.16f, 0.03f)
        }
        part(FlatMesh.diffuse(Palette.SKIN)) { prism(0.48f, 0.60f, 0.062f, 0.055f, 6) }
    }
    private val hips = instance {
        part(FlatMesh.diffuse(Palette.IVORY)) { frustum(0f, -0.10f, 0f, 0.36f, 0.23f, 0.15f, 0.30f, 0.20f) }
        part(FlatMesh.diffuse(Palette.CORAL)) { box(0f, 0.045f, 0f, 0.312f, 0.03f, 0.212f) }
    }
    private val head = instance {
        part(FlatMesh.diffuse(Palette.SKIN)) {
            icosphere(Vector3(0f, 0.12f, 0f), Vector3(0.098f, 0.135f, 0.112f), 1)
            box(0f, 0.105f, 0.112f, 0.026f, 0.04f, 0.03f)
        }
        part(FlatMesh.diffuse(Palette.HAIR)) {
            icosphere(Vector3(0f, 0.185f, -0.014f), Vector3(0.104f, 0.082f, 0.112f), 1)
        }
        part(FlatMesh.diffuse(Palette.CORAL)) { prism(0.145f, 0.175f, 0.121f, 0.121f, 8, 1.06f) }
    }
    private val upperArms = pair {
        part(FlatMesh.diffuse(Palette.SKIN)) { prism(0f, UPPER_ARM, 0.052f, 0.042f, 6) }
        part(FlatMesh.diffuse(Palette.IVORY)) { prism(-0.03f, 0.07f, 0.068f, 0.062f, 6) }
    }
    private val forearms = pair {
        part(FlatMesh.diffuse(Palette.SKIN)) { prism(-0.01f, FOREARM, 0.043f, 0.030f, 6) }
        part(FlatMesh.diffuse(Palette.CORAL)) { prism(FOREARM - 0.07f, FOREARM - 0.02f, 0.041f, 0.039f, 6) }
    }
    private val hands = pair {
        part(FlatMesh.diffuse(Palette.SKIN)) {
            frustum(0f, -0.01f, 0f, 0.055f, 0.035f, 0.09f, 0.085f, 0.03f)
            frustum(0f, 0.08f, 0f, 0.085f, 0.03f, 0.085f, 0.065f, 0.018f)
        }
    }
    private val thighs = pair {
        part(FlatMesh.diffuse(Palette.SKIN)) { prism(0.2f, THIGH, 0.074f, 0.056f, 6) }
        part(FlatMesh.diffuse(Palette.IVORY)) { prism(-0.05f, 0.33f, 0.100f, 0.108f, 6) }
        part(FlatMesh.diffuse(Palette.CORAL)) { prism(0.30f, 0.335f, 0.111f, 0.111f, 6) }
    }
    private val shins = pair {
        part(FlatMesh.diffuse(Palette.SKIN)) { prism(-0.01f, SHIN, 0.060f, 0.040f, 6) }
        part(FlatMesh.diffuse(Palette.IVORY)) { prism(SHIN - 0.16f, SHIN, 0.050f, 0.046f, 6) }
    }
    private val feet = pair {
        part(FlatMesh.diffuse(Palette.SHOE)) { frustum(0f, -0.055f, 0.055f, 0.10f, 0.29f, 0.09f, 0.085f, 0.17f) }
        part(FlatMesh.diffuse(Palette.IVORY)) { box(0f, -0.065f, 0.055f, 0.108f, 0.03f, 0.30f) }
    }

    private val all = listOf(torso, hips, head) + upperArms + forearms + hands + thighs + shins + feet

    private val base = Vector3()
    private val f = Vector3()
    private val r = Vector3()
    private val stride = Vector3()
    private val spine = Vector3()
    private val pelvis = Vector3()
    private val neck = Vector3()
    private val shoulder = Vector3()
    private val elbow = Vector3()
    private val hip = Vector3()
    private val knee = Vector3()
    private val foot = Vector3()
    private val pole = Vector3()
    private val end = Vector3()
    private val dir = Vector3()
    private val axisX = Vector3()
    private val axisY = Vector3()
    private val axisZ = Vector3()
    private val smoothLean = Vector3()

    /** Objetivos de muñeca suavizados, relativos a los pies. */
    private val wrist = arrayOf(Vector3(-0.3f, 0.9f, 0f), Vector3(0.3f, 0.9f, 0f))
    private val wristTarget = Vector3()
    private val handDir = arrayOf(Vector3(0f, -1f, 0f), Vector3(0f, -1f, 0f))
    private val handDirTarget = Vector3()

    private var phase = 0f
    private var clock = 0f
    private var crouch = 0f

    fun update(dt: Float, session: GameSession, playerPos: Vector3, ballPos: Vector3) {
        val player = session.player
        base.set(playerPos)
        f.set(player.forward)
        r.set(player.right)
        clock += dt

        val speed = player.speed
        val run = min(speed / Player.MAX_SPEED, 1f)
        if (player.grounded) phase = (phase + dt * (2.2f * speed + 2.5f * run)) % MathUtils.PI2
        if (speed > 0.3f) stride.set(player.vel.x, 0f, player.vel.z).nor() else stride.set(f)

        // Flexión de rodillas: postura de bote, y absorción del aterrizaje vía suavizado.
        val crouchTarget = when {
            !player.grounded -> 0f
            session.handler.hasBall -> 0.10f - 0.03f * run
            else -> 0.05f
        }
        crouch += (crouchTarget - crouch) * blend(12f, dt)

        // Torso inclinado hacia donde empuja la aceleración.
        dir.set(stride).scl(0.16f * run).mulAdd(player.accel, 0.010f).mulAdd(f, if (player.grounded) crouch * 0.9f else 0.02f)
        smoothLean.lerp(dir, blend(10f, dt))
        spine.set(smoothLean).add(0f, 1f, 0f).nor()

        val bob = abs(sin(phase)) * 0.045f * run
        val breathe = sin(clock * 2.2f) * 0.006f
        pelvis.set(base).add(0f, STAND_HEIGHT - crouch - 0.05f * run + bob, 0f)
        neck.set(pelvis).mulAdd(spine, 0.05f + TORSO_HEIGHT + breathe)

        orient(hips, pelvis, axisY.set(0f, 1f, 0f), f)
        orient(torso, dir.set(pelvis).mulAdd(spine, 0.05f), spine, f)
        dir.set(neck).mulAdd(spine, 0.06f)
        axisY.set(spine).add(0f, 1.5f, 0f).nor()
        orient(head, dir, axisY, f)

        for (side in 0..1) {
            updateLeg(side, run, player)
            updateArm(side, dt, run, session, ballPos)
        }
    }

    private fun updateLeg(side: Int, run: Float, player: Player) {
        val sign = if (side == 0) -1f else 1f
        hip.set(pelvis).mulAdd(r, 0.095f * sign).add(0f, -0.05f, 0f)
        foot.set(base).mulAdd(r, (0.15f - 0.05f * run) * sign)
        var toePitch = 0f
        if (player.grounded) {
            val a = phase + if (side == 0) MathUtils.PI else 0f
            val lift = max(0f, -sin(a))
            foot.mulAdd(stride, cos(a) * 0.40f * run)
            foot.y += ANKLE + lift * 0.30f * run
            toePitch = -lift * 0.9f * run
        } else {
            // En el aire las piernas se estiran al subir y se recogen un poco al bajar.
            val rising = MathUtils.clamp(player.vel.y / Player.JUMP_SPEED, -1f, 1f)
            foot.mulAdd(f, -0.10f - 0.05f * sign)
            foot.y += ANKLE + 0.06f * (1f - abs(rising)) + 0.03f * (1f + sign)
            toePitch = -0.75f * (0.5f + 0.5f * rising)
        }
        pole.set(f).mulAdd(r, 0.15f * sign)
        solveLimb(hip, foot, THIGH, SHIN, pole, knee, end)
        segment(thighs[side], hip, knee, f)
        segment(shins[side], knee, end, f)
        axisY.set(0f, cos(toePitch), 0f).mulAdd(f, -sin(toePitch))
        orient(feet[side], end, axisY, f)
    }

    private fun updateArm(side: Int, dt: Float, run: Float, session: GameSession, ballPos: Vector3) {
        val sign = if (side == 0) -1f else 1f
        val rightArm = side == 1
        val state = session.handler.state
        shoulder.set(pelvis).mulAdd(spine, SHOULDER_HEIGHT).mulAdd(r, 0.215f * sign)

        var rate = 16f
        pole.set(0f, -1f, 0f).mulAdd(f, -0.6f).mulAdd(r, 0.45f * sign)
        val followThrough = state == BallState.LOOSE && session.timeSinceRelease < FOLLOW_TIME
        if (state == BallState.SHOT) {
            rate = 45f
            if (rightArm) {
                // Mano de tiro bajo y detrás del balón.
                wristTarget.set(ballPos).mulAdd(f, -0.10f).add(0f, -0.17f, 0f)
                handDirTarget.set(ballPos).sub(wristTarget)
            } else {
                wristTarget.set(ballPos).mulAdd(r, -0.145f).add(0f, -0.10f, 0f)
                handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.2f)
            }
            pole.set(f).mulAdd(r, 0.35f * sign).add(0f, -0.4f, 0f)
        } else if (followThrough) {
            rate = 30f
            if (rightArm) {
                wristTarget.set(shoulder).mulAdd(f, 0.26f).add(0f, 0.53f, 0f)
                handDirTarget.set(f).add(0f, -0.9f, 0f)
            } else {
                wristTarget.set(shoulder).mulAdd(f, 0.30f).mulAdd(r, 0.04f).add(0f, 0.34f, 0f)
                handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.3f)
            }
            pole.set(f).mulAdd(r, 0.35f * sign).add(0f, -0.4f, 0f)
        } else if (rightArm && session.handler.hasBall) {
            // La palma sigue la parte alta del balón; cuando baja, espera a la altura de la cadera.
            rate = 40f
            session.handler.dribbleOffset(wristTarget).add(base)
            val near = MathUtils.clamp((ballPos.y - base.y - 0.45f) / 0.35f, 0f, 1f)
            wristTarget.x = MathUtils.lerp(wristTarget.x, ballPos.x, near)
            wristTarget.z = MathUtils.lerp(wristTarget.z, ballPos.z, near)
            wristTarget.y = max(ballPos.y + 0.16f, base.y + 0.90f)
            wristTarget.mulAdd(f, -0.09f)
            handDirTarget.set(f).add(0f, -0.35f, 0f)
        } else {
            val swing = cos(phase + if (rightArm) MathUtils.PI else 0f) * run * -1f
            val guard = if (session.handler.hasBall) 0.16f else 0f
            wristTarget.set(shoulder)
                .mulAdd(r, (0.10f + guard * 0.8f) * sign)
                .mulAdd(f, 0.10f + 0.16f * run + swing * 0.30f + guard)
                .add(0f, -0.50f + 0.17f * run + abs(swing) * 0.10f + guard, 0f)
            handDirTarget.set(f).scl(0.4f + run).add(0f, -0.8f + run * 0.6f, 0f)
        }

        val k = blend(rate, dt)
        val smooth = wrist[side].lerp(wristTarget.sub(base), k)
        handDir[side].lerp(handDirTarget.nor(), k)
        foot.set(smooth).add(base)
        solveLimb(shoulder, foot, UPPER_ARM, FOREARM, pole, elbow, end)
        segment(upperArms[side], shoulder, elbow, f)
        segment(forearms[side], elbow, end, f)
        axisY.set(handDir[side])
        if (axisY.len2() < 1e-4f) axisY.set(0f, -1f, 0f) else axisY.nor()
        // Con la mano hacia delante la palma mira al suelo; hacia arriba, mira al frente.
        axisZ.set(f).scl(abs(axisY.y)).add(0f, 1f - abs(axisY.y), 0f)
        orient(hands[side], end, axisY, axisZ)
    }

    /** IK analítica de dos huesos. [pole] indica hacia dónde se dobla la articulación. */
    private fun solveLimb(a: Vector3, target: Vector3, l1: Float, l2: Float, pole: Vector3, mid: Vector3, out: Vector3) {
        dir.set(target).sub(a)
        val raw = dir.len()
        if (raw < 1e-4f) dir.set(0f, -1f, 0f) else dir.scl(1f / raw)
        val d = MathUtils.clamp(raw, abs(l1 - l2) + 0.02f, l1 + l2 - 0.002f)
        val along = (l1 * l1 - l2 * l2 + d * d) / (2f * d)
        val height = sqrt(max(0f, l1 * l1 - along * along))
        axisX.set(pole).mulAdd(dir, -pole.dot(dir))
        if (axisX.len2() < 1e-6f) axisX.set(f).mulAdd(dir, -f.dot(dir))
        axisX.nor()
        mid.set(a).mulAdd(dir, along).mulAdd(axisX, height)
        out.set(a).mulAdd(dir, d)
    }

    private fun segment(part: ModelInstance, from: Vector3, to: Vector3, front: Vector3) {
        axisY.set(to).sub(from).nor()
        orient(part, from, axisY, front)
    }

    /** Coloca [part] en [origin] con +Y local = [up] y +Z local lo más cercano posible a [front]. */
    private fun orient(part: ModelInstance, origin: Vector3, up: Vector3, front: Vector3) {
        val frontX = front.x
        val frontY = front.y
        val frontZ = front.z
        val upX = up.x
        val upY = up.y
        val upZ = up.z
        axisX.set(upY * frontZ - upZ * frontY, upZ * frontX - upX * frontZ, upX * frontY - upY * frontX)
        if (axisX.len2() < 1e-6f) axisX.set(-r.x, -r.y, -r.z)
        axisX.nor()
        axisZ.set(axisX).crs(upX, upY, upZ).nor()
        val m = part.transform.`val`
        m[0] = axisX.x; m[1] = axisX.y; m[2] = axisX.z; m[3] = 0f
        m[4] = upX; m[5] = upY; m[6] = upZ; m[7] = 0f
        m[8] = axisZ.x; m[9] = axisZ.y; m[10] = axisZ.z; m[11] = 0f
        m[12] = origin.x; m[13] = origin.y; m[14] = origin.z; m[15] = 1f
    }

    private fun blend(rate: Float, dt: Float) = 1f - exp(-rate * dt)

    fun render(batch: ModelBatch, environment: Environment) {
        for (i in all.indices) batch.render(all[i], environment)
    }

    override fun dispose() = models.forEach { it.dispose() }

    private fun instance(define: FlatModel.() -> Unit): ModelInstance {
        val model = FlatModel().apply(define).end()
        models.add(model)
        return ModelInstance(model)
    }

    private fun pair(define: FlatModel.() -> Unit): Array<ModelInstance> {
        val first = instance(define)
        return arrayOf(first, ModelInstance(first.model))
    }

    companion object {
        private const val UPPER_ARM = 0.32f
        private const val FOREARM = 0.29f
        private const val THIGH = 0.46f
        private const val SHIN = 0.45f
        private const val ANKLE = 0.08f
        private const val STAND_HEIGHT = 1.03f
        private const val TORSO_HEIGHT = 0.52f
        private const val SHOULDER_HEIGHT = 0.47f
        private const val FOLLOW_TIME = 0.65f
    }
}
