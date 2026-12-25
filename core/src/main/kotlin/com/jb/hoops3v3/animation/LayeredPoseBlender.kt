package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.KeyframeCurve.Companion.smooth
import com.jb.hoops3v3.entities.SpringVector
import com.jb.hoops3v3.gameplay.InteractionContactSystem
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Monta la postura en cuatro capas:
 * 1. Base: pelvis y piernas de un clip, con la carga del despegue y la amortiguación de la caída.
 * 2. Superior: tronco y brazos de otro clip, o del mismo.
 * 3. Aditiva: inclinación por la aceleración, contragiro de hombros, respiración y mirada.
 * 4. IK: pies clavados al suelo, manos al balón y muñecas dentro de sus topes.
 *
 * Cada capa funde por su cuenta sin saltos de ángulo ni de velocidad: el desfase con lo anterior se apaga con una
 * cúbica de Hermite. No crea objetos por cuadro.
 */
class LayeredPoseBlender(private val skeleton: Skeleton18, private val rig: ClipRig) {
    private val raw = Pose()
    private val out = Pose()
    private val base = Layer(Pose.PELVIS_POS, Pose.SPINE, Pose.LEGS, Pose.SIZE)
    private val torso = Layer(Pose.SPINE, Pose.ARMS)
    private val arms = arrayOf(Layer(Pose.ARMS, Pose.ARMS + Pose.ARM), Layer(Pose.ARMS + Pose.ARM, Pose.LEGS))

    // Inercia de segundo orden: la cadera pesa más que el tronco y el tronco más que los brazos.
    private val hipMass = SecondOrderDynamics(Pose.SPINE, 5.0f, 0.78f, 1.1f)
    private val trunkMass = SecondOrderDynamics(Pose.ARMS - Pose.SPINE, 5.6f, 0.72f, 1.0f)
    private val armMass = Array(2) { SecondOrderDynamics(Pose.ARM, 6.5f, 0.68f, 1.2f) }
    private val kneeMass = SecondOrderDynamics(2, 4.6f, 0.80f, 0.8f)
    private val knees = FloatArray(2)
    private var mass = 1f
    private val loose = FloatArray(2) { 1f }

    private val lean = SpringVector(11f, 0.68f)
    private val leanTarget = Vector3()
    private val twist = SpringVector(9f, 0.55f)
    private val twistTarget = Vector3()
    private val look = SpringVector(12f, 0.95f)
    private val lookTarget = Vector3()
    private var hips = 0f

    /** Muelle de las piernas: lo excita la velocidad de caída y rebota hasta pararse. */
    private var squash = 0f
    private var squashSpeed = 0f
    private var airborne = false
    private var fallSpeed = 0f
    private var lastYaw = 0f
    private var cut = true

    private val slips = Array(2) { Vector3() }
    private val locks = Array(2) { Vector3() }
    private val locked = BooleanArray(2)
    private val lifts = FloatArray(2)
    private val places = Array(2) { Vector3() }

    /** Dirección de cada miembro en el cuadro anterior: brazos y piernas. */
    private val swings = Array(4) { Vector3() }
    private val lengths = FloatArray(4)
    private val pitches = FloatArray(2)

    /** Desplazamiento del cuerpo en el aire para que la mano llegue de verdad al balón. */
    private val stretch = Vector3()

    /** Lo que le falta a la muñeca para llegar a donde el clip quería agarrar. */
    val slack = Vector3()

    private val origin = Vector3()
    private val f = Vector3()
    private val r = Vector3()
    private val swing = Vector3()
    private val axis = Vector3()
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val d = Vector3()

    /** Canales de una capa con su propio fundido. */
    private inner class Layer(private val from: Int, private val to: Int, private val from2: Int = 0, private val to2: Int = 0) {
        private val last = FloatArray(Pose.SIZE)
        private val velocity = FloatArray(Pose.SIZE)
        private val offset = FloatArray(Pose.SIZE)
        private val offsetVelocity = FloatArray(Pose.SIZE)
        private var clip: Clip? = null
        private var key = -1
        private var fade = 0.2f
        private var fadeClock = 1f

        /** Segundos con el mismo clip. */
        var clock = 0f
            private set

        fun forget() {
            key = -1
            clip = null
            fadeClock = 1f
            velocity.fill(0f)
        }

        /** Avanza el reloj del clip antes de evaluarlo. */
        fun enter(dt: Float, next: Clip): Float {
            if (next != clip) {
                clip = next
                clock = 0f
            } else clock += dt
            return clock
        }

        fun blend(dt: Float, next: Clip, branch: Int, shortest: Float) {
            val id = next.ordinal * 16 + branch
            val first = key < 0
            val changed = !first && id != key
            key = id
            if (changed) {
                fade = min(next.fade, shortest)
                fadeClock = 0f
            }
            fadeClock += dt
            channels(from, to, dt, first, changed)
            channels(from2, to2, dt, first, changed)
        }

        private fun channels(from: Int, to: Int, dt: Float, first: Boolean, changed: Boolean) {
            val u = if (first) 1f else fadeClock / fade
            for (i in from until to) {
                val goal = raw.v[i]
                if (changed) {
                    offset[i] = last[i] - goal
                    if (i == Pose.PELVIS + 1) offset[i] = wrap(offset[i])
                    offsetVelocity[i] = MathUtils.clamp(velocity[i], -MAX_CHANNEL_SPEED, MAX_CHANNEL_SPEED)
                }
                val value = goal + if (u >= 1f) 0f else KeyframeCurve.hermite(offset[i], offsetVelocity[i] * fade * 0.5f, 0f, 0f, u)
                if (dt > 1e-5f) velocity[i] = if (first) 0f else (value - last[i]) / dt
                last[i] = value
                out.v[i] = value
            }
        }
    }

    fun reset(player: Player) {
        cut = true
        base.forget()
        torso.forget()
        for (side in 0..1) {
            arms[side].forget()
            slips[side].setZero()
            locked[side] = false
            lifts[side] = 0f
        }
        hipMass.reset()
        trunkMass.reset()
        kneeMass.reset()
        for (m in armMass) m.reset()
        mass = if (player.prone) 0f else 1f
        loose.fill(1f)
        stretch.setZero()
        slack.setZero()
        hips = 0f
        squash = 0f
        squashSpeed = 0f
        airborne = !player.grounded
        lastYaw = player.yaw
        lean.snap(Vector3.Zero)
        twist.snap(Vector3.Zero)
        look.snap(Vector3.Zero)
    }

    /** Un cuadro: [lower] en las piernas y [upper] en tronco y brazos. [gaze]: a dónde mira. */
    fun play(dt: Float, lower: Clip, upper: Clip, position: Vector3, gaze: Vector3) {
        val p = rig.p
        origin.set(position)
        f.set(p.forward)
        r.set(p.right)
        skeleton.setRoot(origin, f)
        stepSprings(dt, p)

        raw.v.fill(0f)
        rig.o = raw
        rig.hips = 0f
        rig.load.setZero()
        rig.grip.fill(false)
        rig.exact.fill(false)
        rig.contact.fill(false)

        // 1. Base.
        rig.lowerClock = base.enter(dt, lower)
        rig.travel = if (rig.lowerClock == 0f) 0f else rig.travel + p.speed * dt
        with(lower.motion) {
            rig.lower()
            base.blend(dt, lower, rig.lowerBranch(), 9f)
        }
        // Tirado en el suelo manda la curva de la caída, medida contra el asfalto.
        mass += ((if (p.prone) 0f else 1f) - mass) * damp(18f, dt)
        hipMass.step(dt, out.v, Pose.PELVIS_POS, mass, Pose.PELVIS + 1)
        for (side in 0..1) knees[side] = out.v[Pose.LEGS + side * Pose.LEG + 4]
        kneeMass.step(dt, knees, 0, mass)
        for (side in 0..1) out.v[Pose.LEGS + side * Pose.LEG + 4] = knees[side]
        spring(p)
        extend(dt, p)

        // 2. Superior: primero el tronco; los brazos se resuelven con los hombros ya en su sitio.
        rig.upperClock = torso.enter(dt, upper)
        with(upper.motion) {
            rig.torso()
            val branch = rig.upperBranch()
            torso.blend(dt, upper, branch, 9f)
            trunkMass.step(dt, out.v, Pose.SPINE, mass)
            // 3. Aditiva.
            additive(dt, p, gaze)
            skeleton.advance(dt, cut)
            skeleton.solveTorso(out)
            rig.readShoulders()
            rig.arms()
            for (side in 0..1) {
                arms[side].blend(dt, upper, branch, if (rig.grip[side]) GRIP_FADE else 9f)
                // La mano que lleva el balón o va a tocarlo obedece a la física; la libre tiene inercia.
                val free = if (rig.grip[side] || rig.exact[side]) 0f else mass
                loose[side] += (free - loose[side]) * damp(if (free == 0f) 45f else 12f, dt)
                armMass[side].step(dt, out.v, Pose.ARMS + side * Pose.ARM, loose[side])
            }
        }

        // 4. IK.
        for (side in 0..1) solveLeg(dt, side, p)
        solveArms(dt, p)
        cut = false
    }

    private fun toWorld(right: Float, up: Float, front: Float, out: Vector3): Vector3 =
        out.set(origin).mulAdd(r, right).mulAdd(f, front).add(0f, up, 0f)

    private fun toWorldDir(right: Float, up: Float, front: Float, out: Vector3): Vector3 =
        out.setZero().mulAdd(r, right).mulAdd(f, front).add(0f, up, 0f)

    // ---------------------------------------------------------------- muelles

    private fun stepSprings(dt: Float, p: Player) {
        // Hacia delante al arrancar, atrás al frenar y hacia dentro en los giros: sale de la aceleración real.
        leanTarget.set(p.accel).scl(1.05f)
        if (p.prone) leanTarget.setZero()
        lean.step(dt, leanTarget)

        // El tronco llega tarde a los giros: hombros con inercia.
        var delta = p.yaw - lastYaw
        if (delta > MathUtils.PI) delta -= MathUtils.PI2 else if (delta < -MathUtils.PI) delta += MathUtils.PI2
        lastYaw = p.yaw
        val rate = if (dt > 1e-5f) MathUtils.clamp(delta / dt, -10f, 10f) else 0f
        twistTarget.set(-rate * 3.2f, 0f, 0f)
        twist.step(dt, twistTarget)

        if (p.grounded && airborne && !p.prone) squashSpeed = -MathUtils.clamp(fallSpeed, 0f, 5f) * SQUASH_GAIN
        airborne = !p.grounded
        if (airborne) fallSpeed = max(0f, -p.vel.y)
        val h = dt / 3f
        repeat(3) {
            squashSpeed += (-SQUASH_RATE * SQUASH_RATE * squash - 2f * SQUASH_DAMPING * SQUASH_RATE * squashSpeed) * h
            squash += squashSpeed * h
        }
    }

    /** Carga y estirón del despegue, cuerpo largo en el ápice y amortiguación de la caída. */
    private fun spring(p: Player) {
        if (p.prone) return
        val v = out.v
        val up = Pose.PELVIS_POS + 1
        v[up] = max(v[up] + squash, 0.50f)
        if (p.grounded) return
        val t = p.airTime
        if (p.jostled > 0f) {
            val k = JOSTLE.at(InteractionContactSystem.JOSTLE_TIME - p.jostled)
            v[Pose.PELVIS_POS] += 0.06f * k * rig.shockRight
            v[Pose.PELVIS_POS + 2] += 0.06f * k * rig.shockFront
            v[Pose.PELVIS + 1] -= 12f * k * rig.shockRight
            v[Pose.PELVIS + 2] += 10f * k * rig.shockRight
        }
        v[up] += 0.04f * smooth(p.apexTime * 0.45f, p.apexTime * 0.9f, t) * (1f - smooth(p.apexTime * 1.1f, p.apexTime * 1.6f, t))
        if (p.move == Move.BLOCK && p.reaching || p.move == Move.OOP) {
            // Sin gesto previo en el suelo, la cadera se hunde mientras las suelas aún empujan.
            v[up] -= (origin.y + 0.16f) * CROUCH.at(t)
        }
        // Los pies siguen pegados al suelo hasta que la pierna se estira del todo.
        val push = 1f - smooth(0.05f, 0.15f, t)
        if (push <= 0f || p.vel.y <= 0f) return
        for (side in 0..1) {
            val k = Pose.LEGS + side * Pose.LEG
            v[k + 1] = MathUtils.lerp(v[k + 1], min(v[k + 1], BodyShape.ANKLE + 0.05f - origin.y), push)
            v[k + 3] = MathUtils.lerp(v[k + 3], 38f, push)
        }
    }

    /** En vuelo con el balón, el cuerpo entero se estira hacia donde a la mano le falta brazo. */
    private fun extend(dt: Float, p: Player) {
        if (!p.grounded && rig.hasBall) {
            val k = damp(26f, dt)
            stretch.add(-slack.dot(r) * k, -slack.y * k, -slack.dot(f) * k).limit(MAX_STRETCH)
        } else stretch.scl(1f - damp(if (p.grounded) 18f else 7f, dt))
        val v = out.v
        v[Pose.PELVIS_POS] += stretch.x
        v[Pose.PELVIS_POS + 1] += stretch.y
        v[Pose.PELVIS_POS + 2] += stretch.z
        if (p.grounded) return
        for (side in 0..1) {
            val k = Pose.LEGS + side * Pose.LEG
            v[k] += stretch.x
            v[k + 1] += stretch.y
            v[k + 2] += stretch.z
        }
    }

    // ---------------------------------------------------------------- capa aditiva

    private fun additive(dt: Float, p: Player, gaze: Vector3) {
        hips += (rig.hips - hips) * damp(30f, dt)
        if (!p.prone) {
            val front = lean.value.dot(f)
            val right = lean.value.dot(r)
            val crouch = -squash * 120f
            out.bend(Pose.PELVIS, front * 0.45f + crouch * 0.5f, 0f, right * 0.55f)
            out.bend(Pose.SPINE, front * 0.40f + crouch * 0.5f, twist.value.x * 0.35f - hips * 0.95f, right * 0.35f)
            out.bend(Pose.CHEST, front * 0.15f, twist.value.x * 0.55f - hips * 1.25f, right * 0.10f)
            out.bend(Pose.NECK, -front * 0.45f - crouch * 0.6f, hips * 0.7f, -right * 0.4f)
            out.bend(Pose.HEAD, 0f, hips * 0.5f)
            // El pecho respira; corriendo o en el aire no se aprecia.
            val calm = if (p.grounded) 1f - rig.run else 0f
            jostle(p)
            val breath = rig.wave(2.1f, p.index.toFloat()) * calm
            out.bend(Pose.SPINE, -0.9f * breath)
            out.bend(Pose.CHEST, -1.8f * breath)
            out.bend(Pose.NECK, 1.3f * breath)
            for (side in 0..1) out.v[Pose.SHRUG + side * 2] += 2.4f * breath
        }
        // La mirada busca el balón, al portador o el aro sin girar más allá del hombro.
        lookTarget.setZero()
        if (!p.prone) {
            val dx = gaze.x - origin.x
            val dz = gaze.z - origin.z
            val x = dx * r.x + dz * r.z
            val z = dx * f.x + dz * f.z
            val flat = sqrt(x * x + z * z)
            if (flat > 0.35f && z > -0.4f * flat) lookTarget.set(
                MathUtils.clamp(-atan2(x, max(z, 0.05f)) * MathUtils.radiansToDegrees, -62f, 62f),
                MathUtils.clamp(-atan2(gaze.y - origin.y - 1.65f, flat) * MathUtils.radiansToDegrees, -34f, 22f), 0f
            )
            if (rig.hasBall) lookTarget.scl(0.45f)
        }
        look.step(dt, lookTarget)
        out.bend(Pose.NECK, look.value.y * 0.35f, look.value.x * 0.40f)
        out.bend(Pose.HEAD, look.value.y * 0.55f, look.value.x * 0.55f)
        limit(Pose.SPINE, -32f, 46f, 42f, 30f)
        limit(Pose.CHEST, -30f, 38f, 46f, 26f)
        limit(Pose.NECK, -42f, 34f, 52f, 30f)
        limit(Pose.HEAD, -38f, 30f, 44f, 24f)
        for (side in 0..1) {
            val k = Pose.SHRUG + side * 2
            out.v[k] = MathUtils.clamp(out.v[k], -14f, 34f)
            out.v[k + 1] = MathUtils.clamp(out.v[k + 1], -16f, 24f)
        }
    }

    /** Choque en el aire: el cuerpo gira alejándose del golpe, encoge el costado y se recompone. */
    private fun jostle(p: Player) {
        if (p.jostled <= 0f) return
        val k = JOSTLE.at(InteractionContactSystem.JOSTLE_TIME - p.jostled)
        val side = if (rig.shockRight >= 0f) 1f else -1f
        out.bend(Pose.SPINE, 9f * k * rig.shockFront + 4f * k, -13f * side * k, 11f * k * rig.shockRight)
        out.bend(Pose.CHEST, 6f * k * rig.shockFront, -15f * side * k, 8f * k * rig.shockRight)
        out.bend(Pose.NECK, -7f * k, 14f * side * k, -7f * k * rig.shockRight)
        for (i in 0..1) out.v[Pose.SHRUG + i * 2] += 9f * k
    }

    /** Topes humanos de una vértebra: hacia atrás y delante, giro e inclinación lateral. */
    private fun limit(at: Int, back: Float, front: Float, yaw: Float, roll: Float) {
        out.v[at] = MathUtils.clamp(out.v[at], back, front)
        out.v[at + 1] = MathUtils.clamp(out.v[at + 1], -yaw, yaw)
        out.v[at + 2] = MathUtils.clamp(out.v[at + 2], -roll, roll)
    }

    // ---------------------------------------------------------------- IK

    private fun solveLeg(dt: Float, side: Int, p: Player) {
        val v = out.v
        val sign = if (side == 0) -1f else 1f
        val k = Pose.LEGS + side * Pose.LEG
        toWorld(v[k], v[k + 1], v[k + 2], a)
        step(dt, side, v[k], v[k + 2])
        anchor(dt, side, rig.contact[side] && p.grounded && !p.prone)
        // La rodilla sigue a la pelvis: también tumbado apunta donde debe.
        val m = skeleton[Bone.PELVIS].`val`
        d.set(m[8], m[9], m[10])
        b.set(d).mulAdd(c.set(m[0], m[1], m[2]), -v[k + 4] * sign)
        c.set(f)
        keepClear(skeleton.joint(Bone.THIGHS[side], d), c, a, Skeleton18.MIN_LEG)
        limitSwing(dt, 2 + side, d, a, LEG_RATE)
        // Ni la puntera ni el talón atraviesan el asfalto.
        if (!cut) v[k + 3] = MathUtils.clamp(v[k + 3], pitches[side] - ANKLE_RATE * dt, pitches[side] + ANKLE_RATE * dt)
        pitches[side] = v[k + 3]
        val pitch = v[k + 3] * MathUtils.degreesToRadians
        val sine = sin(pitch)
        a.y = max(a.y, BodyShape.ANKLE * cos(pitch) + if (sine > 0f) BodyShape.TOE * sine else -BodyShape.HEEL * sine)
        tuck(skeleton.joint(Bone.THIGHS[side], d))
        toWorldDir(0f, cos(pitch), sine, c)
        toWorldDir(0.12f * sign, -sine, cos(pitch), d)
        skeleton.solveLeg(side, a, b, c, d)
    }

    /** Con la cadera a ras de suelo, el pie que no cabe debajo del muslo sale hacia fuera y no hacia abajo. */
    private fun tuck(hip: Vector3) {
        val y = a.y - hip.y
        val room = Skeleton18.MIN_LEG * Skeleton18.MIN_LEG - y * y
        val x = a.x - hip.x
        val z = a.z - hip.z
        val near = x * x + z * z
        if (near >= room) return
        val k = if (near > 1e-4f) sqrt(room / near) else 0f
        a.x = hip.x + if (k > 0f) x * k else f.x * sqrt(room)
        a.z = hip.z + if (k > 0f) z * k else f.z * sqrt(room)
    }

    /** Un pie que cambia de sitio bajo el cuerpo se levanta: nunca barre el suelo. */
    private fun step(dt: Float, side: Int, right: Float, front: Float) {
        val from = places[side]
        val dx = right - from.x
        val dz = front - from.z
        from.set(right, 0f, front)
        if (dt < 1e-5f) return
        val speed = if (cut || locked[side]) 0f else sqrt(dx * dx + dz * dz) / dt
        lifts[side] += (min(max(speed - 0.6f, 0f) * 0.05f, STEP_LIFT) - lifts[side]) * damp(30f, dt)
        clear(lifts[side])
    }

    /** El pie pasa al menos a [height] del suelo; si el paso ya lo lleva más alto no se toca. */
    private fun clear(height: Float) {
        a.y = max(a.y, origin.y + BodyShape.ANKLE + height)
    }

    /**
     * El pie apoyado no se mueve del sitio donde cayó. Si el cuerpo se aleja demasiado se suelta y da un paso; al
     * levantarse, el desfase se apaga en el aire.
     */
    private fun anchor(dt: Float, side: Int, contact: Boolean) {
        val slip = slips[side]
        val lock = locks[side]
        if (locked[side]) slip.set(lock.x - a.x, 0f, lock.z - a.z)
        val settled = slip.len2() < SETTLED * SETTLED && lifts[side] < 0.012f
        locked[side] = contact && if (locked[side]) slip.len2() < MAX_SLIP * MAX_SLIP else settled
        if (locked[side]) lock.set(a.x + slip.x, 0f, a.z + slip.z) else {
            // Vuelve a su sitio con un arco.
            clear(min(slip.len() * 0.45f, STEP_LIFT))
            slip.limit(MAX_SLIP).scl(exp(-14f * dt))
        }
        a.add(slip)
    }

    private fun solveArms(dt: Float, p: Player) {
        val v = out.v
        val m = skeleton[Bone.CHEST].`val`
        var gripping = 0
        slack.setZero()
        for (side in 0..1) {
            val k = Pose.ARMS + side * Pose.ARM
            toWorld(v[k], v[k + 1], v[k + 2], a)
            if (a.y < 0.05f) a.y = 0.05f
            d.set(m[8], m[9], m[10])
            keepClear(skeleton.joint(Bone.UPPER_ARMS[side], b), d, a, ELBOW_ROOM)
            limitSwing(dt, side, b, a, ARM_RATE)
            toWorldDir(v[k + 6], v[k + 7], v[k + 8], b)
            toWorldDir(v[k + 3], v[k + 4], v[k + 5], c)
            skeleton.solveArm(side, a, b, c, if (p.prone) d else f, v[k + 9])
            if (rig.grip[side]) {
                gripping++
                toWorld(raw.v[k], raw.v[k + 1], raw.v[k + 2], a)
                slack.add(skeleton.joint(Bone.HANDS[side], b)).sub(a)
            }
        }
        if (gripping > 0) slack.scl(1f / gripping)
    }

    /** Ningún miembro barre más deprisa que el de un jugador real, tampoco al pasar de una postura a otra. */
    private fun limitSwing(dt: Float, index: Int, shoulder: Vector3, wrist: Vector3, rate: Float) {
        val before = swings[index]
        val x = wrist.x - shoulder.x
        val y = wrist.y - shoulder.y
        val z = wrist.z - shoulder.z
        swing.set(x * r.x + z * r.z, y, x * f.x + z * f.z)
        var length = swing.len().coerceAtLeast(1e-3f)
        swing.scl(1f / length)
        // Tampoco se estira ni se encoge de golpe: eso voltearía el codo o la rodilla.
        if (!cut) length = MathUtils.clamp(length, lengths[index] - STRETCH_RATE * dt, lengths[index] + STRETCH_RATE * dt)
        lengths[index] = min(length, LONGEST)
        val angle = MathUtils.acos(MathUtils.clamp(swing.dot(before), -1f, 1f)) * MathUtils.radiansToDegrees
        val limit = rate * dt
        if (!cut && angle > limit) {
            axis.set(before).crs(swing)
            // Sentidos opuestos: pasa por delante del cuerpo.
            if (axis.len2() < 1e-4f) axis.set(before).crs(Vector3.Z)
            if (axis.len2() < 1e-4f) axis.set(Vector3.X)
            swing.set(before).rotate(axis.nor(), limit)
        }
        before.set(swing)
        wrist.set(shoulder).mulAdd(r, swing.x * length).mulAdd(f, swing.z * length).add(0f, swing.y * length, 0f)
    }

    /** El extremo rodea la articulación por delante en vez de atravesarla o doblarla más de lo que puede. */
    private fun keepClear(joint: Vector3, front: Vector3, end: Vector3, room: Float) {
        val x = end.x - joint.x
        val y = end.y - joint.y
        val z = end.z - joint.z
        val missing = room * room - (x * x + y * y + z * z)
        if (missing <= 0f) return
        val along = x * front.x + y * front.y + z * front.z
        end.mulAdd(front, sqrt(along * along + missing) - along)
    }

    companion object {
        private val CROUCH = KeyframeCurve(0f, 0f, 0.045f, 1f, 0.15f, 0f)
        private val JOSTLE = KeyframeCurve(0f, 0f, 0.07f, 1f, 0.20f, 0.7f, InteractionContactSystem.JOSTLE_TIME, 0f)
        private const val ELBOW_ROOM = 0.27f
        private const val MAX_STRETCH = 0.34f
        private const val ARM_RATE = 1500f
        private const val STRETCH_RATE = 3.8f
        private const val ANKLE_RATE = 1100f
        private const val LONGEST = 0.92f
        private const val LEG_RATE = 1450f
        private const val GRIP_FADE = 0.07f
        private const val MAX_SLIP = 0.17f
        private const val SETTLED = 0.05f
        private const val STEP_LIFT = 0.08f
        private const val SQUASH_RATE = 15f
        private const val SQUASH_DAMPING = 0.45f

        /** La caída de un salto normal comprime las piernas 12 cm. */
        private const val SQUASH_GAIN = 0.73f
        private const val MAX_CHANNEL_SPEED = 900f

        fun damp(rate: Float, dt: Float) = 1f - exp(-rate * dt)
        private fun wrap(degrees: Float) = if (degrees > 180f) degrees - 360f else if (degrees < -180f) degrees + 360f else degrees
    }
}
