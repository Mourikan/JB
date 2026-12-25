package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.entities.SpringVector
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Animaciones disponibles y duración de su fundido de entrada en segundos. */
enum class Clip(val fade: Float) {
    IDLE_STREET(0.22f), RUN(0.20f), GUARD(0.20f), DEFENSE_SLIDE(0.20f),
    TRIPLE_THREAT(0.18f), SIZE_UP_IDLE(0.22f), DRIBBLE_WALK(0.20f), DRIBBLE_SPRINT(0.20f), DRIBBLE_LOW(0.18f),
    CROSSOVER_FRONT(0.12f), BETWEEN_THE_LEGS(0.12f), BEHIND_THE_BACK(0.12f), HESI_PULL(0.14f), SPIN_MOVE(0.14f), STEP_BACK(0.14f), JAB(0.14f),
    GATHER(0.14f), PUMP_FAKE(0.14f), JUMP_SHOT(0.14f), FOLLOW_THROUGH(0.14f),
    LAYUP_FINGER_ROLL(0.16f), DOUBLE_CLUTCH(0.14f), DUNK_TOMAHAWK(0.16f), DUNK_TWO_HAND(0.16f), STANDING_HOOK(0.16f),
    ALLEY_CATCH(0.16f), BLOCK_JUMP(0.14f), STEAL_SWIPE(0.14f), HARD_FOUL(0.14f), STUMBLE(0.16f),
    PASS(0.14f), PASS_FOLLOW(0.14f), HAND_OFF(0.16f), BOARD_PASS(0.14f), HUSTLE_DIVE(0.16f), KNOCKDOWN_FALL(0.12f), GET_UP(0.10f), CELEBRATE(0.18f)
}

/** Lo que un clip necesita saber del jugador en este cuadro. */
class ClipContext {
    lateinit var session: GameSession
    lateinit var player: Player
    var hasBall = false
    var clock = 0f

    /** Tiempo desde que se soltó el tiro o el pase. */
    var follow = 9f

    /** Ritmo de carrera 0..1 y zancada en el marco del jugador. */
    var run = 0f
    var strideRight = 0f
    var strideFront = 1f
    var cycle = 0f
    var amplitude = 0f
    var duty = 0.6f

    /** Balón relativo a los pies: derecha, arriba y frente. */
    val ball = Vector3()
    val ballVelocity = Vector3()

    /** Contacto de cada mano con el balón: su fundido es el más corto. */
    val grip = BooleanArray(2)

    /** Hombros en el marco del jugador, con el tronco del clip ya colocado. */
    val shoulders = arrayOf(Vector3(), Vector3())
}

/**
 * Selecciona el clip, lo mezcla con el anterior sin saltos de ángulo ni de velocidad (el desfase se apaga con una
 * cúbica de Hermite) y añade lo que depende de la física: inclinación por aceleración, inercia del tronco,
 * impulso de piernas, amortiguación al caer y mirada.
 */
class AnimationController(shape: BodyShape) {
    val skeleton = Skeleton18(shape)

    /** Desfase visual del balón cuando la animación lo carga tras la cabeza. */
    val ballOffset = Vector3()
    var clip = Clip.IDLE_STREET
        private set

    private val ctx = ClipContext()
    private val library = ClipLibrary(skeleton)
    private val raw = Pose()
    private val out = Pose()
    private val last = Pose()
    private val velocity = FloatArray(Pose.SIZE)
    private val offset = FloatArray(Pose.SIZE)
    private val offsetVelocity = FloatArray(Pose.SIZE)
    private var key = -1
    private var fadeClock = 1f
    private var fade = 0.2f

    private val lean = SpringVector(11f, 0.72f)
    private val leanTarget = Vector3()
    private val twist = SpringVector(9f, 0.55f)
    private val twistTarget = Vector3()
    private val look = SpringVector(12f, 0.95f)
    private val lookTarget = Vector3()
    private val stride = Vector3(0f, 0f, 1f)

    /** Hundimiento de las piernas al tocar suelo: muelle excitado por la velocidad de caída. */
    private var squash = 0f
    private var squashSpeed = 0f
    private var airborne = false
    private var fallSpeed = 0f
    private var lastYaw = 0f
    private var started = false
    private var passed = false
    private var cut = true
    private val slack = Vector3()
    private val swings = Array(2) { Vector3() }
    private val swing = Vector3()
    private val axis = Vector3()

    private val base = Vector3()
    private val f = Vector3()
    private val r = Vector3()
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val d = Vector3()

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        base.set(playerPos)
        f.set(player.forward)
        r.set(player.right)
        val hasBall = session.hasBall(player)
        ctx.session = session
        ctx.player = player
        ctx.clock += dt
        if (player.shooting) {
            if (hasBall) ctx.follow = 0f else ctx.follow += dt
            passed = false
        } else if (hasBall && (player.move == Move.PASS || player.move == Move.LOB || player.move == Move.HANDOFF)) {
            ctx.follow = 0f
            passed = true
        } else ctx.follow += dt
        ctx.hasBall = hasBall
        toLocal(ballPos, ctx.ball)
        val bv = session.world.ball.vel
        ctx.ballVelocity.set(bv.dot(r), bv.y, bv.dot(f))
        if (!started || base.dst2(skeleton.root.getTranslation(a)) > 4f) reset(player)

        stepStride(dt, player)
        stepSprings(dt, player)

        val next = select(session, player, hasBall)
        skeleton.setRoot(base, f)
        ctx.grip.fill(false)
        library.evaluate(next, ctx, raw)
        blend(dt, next)
        clip = next

        finishLegs(player)
        finishTorso(dt, session, player, hasBall, ballPos)
        solve(dt, player)
        stepBallOffset(dt, player, hasBall)
    }

    private fun reset(player: Player) {
        started = true
        cut = true
        key = -1
        velocity.fill(0f)
        offset.fill(0f)
        offsetVelocity.fill(0f)
        fadeClock = 1f
        squash = 0f
        squashSpeed = 0f
        airborne = !player.grounded
        lastYaw = player.yaw
        ballOffset.setZero()
        lean.snap(Vector3.Zero)
        twist.snap(Vector3.Zero)
        look.snap(Vector3.Zero)
    }

    private fun toLocal(p: Vector3, out: Vector3) {
        val dx = p.x - base.x
        val dz = p.z - base.z
        out.set(dx * r.x + dz * r.z, p.y - base.y, dx * f.x + dz * f.z)
    }

    private fun toWorld(right: Float, up: Float, front: Float, out: Vector3): Vector3 =
        out.set(base).mulAdd(r, right).mulAdd(f, front).add(0f, up, 0f)

    private fun toWorldDir(right: Float, up: Float, front: Float, out: Vector3): Vector3 =
        out.setZero().mulAdd(r, right).mulAdd(f, front).add(0f, up, 0f)

    // ---------------------------------------------------------------- estado de locomoción

    /** Cadencia y amplitud tales que el pie apoyado queda quieto en el suelo a la velocidad real. */
    private fun stepStride(dt: Float, player: Player) {
        val speed = player.speed
        if (speed > 0.15f) {
            a.set(player.vel.x, 0f, player.vel.z).scl(1f / speed)
            stride.lerp(a, damp(14f, dt))
            if (stride.len2() < 0.05f) stride.set(a) else stride.nor()
        }
        ctx.strideRight = stride.dot(r)
        ctx.strideFront = stride.dot(f)
        val pace = min(speed / Player.MAX_SPEED, 1f)
        // De lado los pasos son más cortos y vivos.
        val reach = min(speed / 0.8f, 1f) * (0.21f + 0.038f * speed) * (1f - 0.38f * abs(ctx.strideRight))
        ctx.amplitude += (reach - ctx.amplitude) * damp(18f, dt)
        ctx.duty = 0.58f - 0.22f * pace
        val run = if (player.grounded && !player.prone) pace else 0f
        ctx.run += (run - ctx.run) * damp(10f, dt)
        if (player.grounded && speed > 0.05f) {
            val rate = ctx.duty * speed / max(2f * ctx.amplitude, 0.05f)
            ctx.cycle += dt * min(rate, MAX_CADENCE)
            ctx.cycle -= MathUtils.floor(ctx.cycle)
        }
    }

    private fun stepSprings(dt: Float, player: Player) {
        // Hacia delante al arrancar, atrás al frenar y hacia dentro en los giros: sale de la aceleración real.
        leanTarget.set(player.accel).scl(0.95f)
        if (player.grounded) leanTarget.mulAdd(stride, 5.5f * min(player.speed / Player.MAX_SPEED, 1f))
        if (player.prone) leanTarget.setZero()
        lean.step(dt, leanTarget)

        // El tronco llega tarde a los giros: hombros con inercia.
        var delta = player.yaw - lastYaw
        if (delta > MathUtils.PI) delta -= MathUtils.PI2 else if (delta < -MathUtils.PI) delta += MathUtils.PI2
        lastYaw = player.yaw
        val rate = if (dt > 1e-5f) MathUtils.clamp(delta / dt, -10f, 10f) else 0f
        twistTarget.set(-rate * 3.2f, 0f, 0f)
        twist.step(dt, twistTarget)

        if (player.grounded && airborne && !player.prone) squashSpeed = -MathUtils.clamp(fallSpeed, 0f, 5f) * 0.62f
        airborne = !player.grounded
        if (airborne) fallSpeed = max(0f, -player.vel.y)
        val steps = 3
        val h = dt / steps
        repeat(steps) {
            squashSpeed += (-SQUASH_RATE * SQUASH_RATE * squash - 2f * 0.62f * SQUASH_RATE * squashSpeed) * h
            squash += squashSpeed * h
        }
    }

    // ---------------------------------------------------------------- selección y fundido

    private fun select(session: GameSession, p: Player, hasBall: Boolean): Clip = when (p.move) {
        Move.FALLEN -> if (p.moveTime < ClipLibrary.SLIDE_END) Clip.KNOCKDOWN_FALL else Clip.GET_UP
        Move.DIVE -> Clip.HUSTLE_DIVE
        Move.GATHER -> if (p.attackingRim()) Clip.DRIBBLE_SPRINT else Clip.GATHER
        Move.PUMP_FAKE -> Clip.PUMP_FAKE
        Move.JUMP_SHOT -> if (hasBall) Clip.JUMP_SHOT else Clip.FOLLOW_THROUGH
        Move.LAYUP -> if (hasBall || !p.grounded) Clip.LAYUP_FINGER_ROLL else Clip.FOLLOW_THROUGH
        Move.CLUTCH -> if (hasBall || !p.grounded) Clip.DOUBLE_CLUTCH else Clip.FOLLOW_THROUGH
        Move.HOOK -> if (hasBall || !p.grounded) Clip.STANDING_HOOK else Clip.FOLLOW_THROUGH
        Move.DUNK -> if (p.index % 2 == 1 || session.aerial.lob?.catcherId == p.index) Clip.DUNK_TWO_HAND else Clip.DUNK_TOMAHAWK
        Move.OOP -> Clip.ALLEY_CATCH
        Move.BLOCK -> Clip.BLOCK_JUMP
        Move.LOB -> Clip.BOARD_PASS
        Move.PASS -> if (hasBall) Clip.PASS else Clip.PASS_FOLLOW
        Move.HANDOFF -> Clip.HAND_OFF
        Move.CROSSOVER -> when (p.dribble) {
            Dribble.BETWEEN_THE_LEGS -> Clip.BETWEEN_THE_LEGS
            Dribble.BEHIND_THE_BACK -> Clip.BEHIND_THE_BACK
            else -> Clip.CROSSOVER_FRONT
        }
        Move.HESI -> Clip.HESI_PULL
        Move.SPIN -> Clip.SPIN_MOVE
        Move.STEP_BACK -> Clip.STEP_BACK
        Move.JAB -> Clip.JAB
        Move.STEAL -> Clip.STEAL_SWIPE
        Move.FOUL -> Clip.HARD_FOUL
        Move.NONE -> when {
            p.slip > 0f || p.recovery > 0f -> Clip.STUMBLE
            session.match.phase == Phase.SCORE_CELEBRATION && session.scorer === p -> Clip.CELEBRATE
            hasBall && !session.handler.dribbling -> Clip.TRIPLE_THREAT
            hasBall -> if (p.input.body) Clip.DRIBBLE_LOW else pace(p.speed)
            ctx.follow < FOLLOW_TIME -> if (passed) Clip.PASS_FOLLOW else Clip.FOLLOW_THROUGH
            p.input.body -> Clip.DEFENSE_SLIDE
            session.handler.owner != null && session.handler.owner?.team != p.team -> Clip.GUARD
            p.speed > 0.4f -> Clip.RUN
            else -> Clip.IDLE_STREET
        }
    }

    /** Marchas del bote, con histéresis para no saltar de una a otra en el límite. */
    private fun pace(speed: Float): Clip = when {
        speed > if (clip == Clip.DRIBBLE_SPRINT) 3.0f else 3.5f -> Clip.DRIBBLE_SPRINT
        speed > if (clip == Clip.SIZE_UP_IDLE) 0.7f else 0.4f -> Clip.DRIBBLE_WALK
        else -> Clip.SIZE_UP_IDLE
    }

    private fun blend(dt: Float, next: Clip) {
        val variant = library.variant
        val id = next.ordinal * 16 + variant
        if (key < 0) {
            key = id
            out.set(raw)
            last.set(raw)
            return
        }
        if (id != key) {
            key = id
            for (i in 0 until Pose.SIZE) {
                offset[i] = last.v[i] - raw.v[i]
                offsetVelocity[i] = MathUtils.clamp(velocity[i], -MAX_CHANNEL_SPEED, MAX_CHANNEL_SPEED)
            }
            for (at in intArrayOf(Pose.PELVIS + 1)) offset[at] = wrap(offset[at])
            fade = next.fade
            fadeClock = 0f
        }
        fadeClock += dt
        for (i in 0 until Pose.SIZE) {
            val span = if (i in Pose.ARMS until Pose.LEGS && ctx.grip[(i - Pose.ARMS) / Pose.ARM]) GRIP_FADE else fade
            val u = fadeClock / span
            out.v[i] = raw.v[i] + if (u >= 1f) 0f else Pose.hermite(offset[i], offsetVelocity[i] * span * 0.5f, 0f, 0f, u)
            if (dt > 1e-5f) velocity[i] = (out.v[i] - last.v[i]) / dt
            last.v[i] = out.v[i]
        }
    }

    private fun wrap(degrees: Float): Float = if (degrees > 180f) degrees - 360f else if (degrees < -180f) degrees + 360f else degrees

    // ---------------------------------------------------------------- capas físicas

    /** Impulso del despegue y amortiguación de la caída. */
    private fun finishLegs(player: Player) {
        val v = out.v
        val height = Pose.PELVIS_POS + 1
        if (!player.prone) v[height] = max(v[height] + squash, 0.52f)
        if (player.grounded || player.prone) return
        // Los pies siguen pegados al suelo hasta que la pierna se estira del todo.
        val push = 1f - Pose.smooth(0.05f, 0.15f, player.airTime)
        if (push <= 0f || player.vel.y <= 0f) return
        for (side in 0..1) {
            val k = Pose.LEGS + side * Pose.LEG
            val floor = BodyShape.ANKLE + 0.05f - base.y
            v[k + 1] = MathUtils.lerp(v[k + 1], min(v[k + 1], floor), push)
            v[k + 3] = MathUtils.lerp(v[k + 3], 38f, push)
        }
    }

    private fun finishTorso(dt: Float, session: GameSession, player: Player, hasBall: Boolean, ballPos: Vector3) {
        if (!player.prone) {
            val front = lean.value.dot(f)
            val right = lean.value.dot(r)
            val crouch = -squash * 110f
            out.bend(Pose.PELVIS, front * 0.45f + crouch * 0.5f, 0f, right * 0.55f)
            out.bend(Pose.SPINE, front * 0.40f + crouch * 0.5f, twist.value.x * 0.35f, right * 0.35f)
            out.bend(Pose.CHEST, front * 0.15f, twist.value.x * 0.55f, right * 0.10f)
            out.bend(Pose.NECK, -front * 0.45f - crouch * 0.6f, 0f, -right * 0.4f)
        }
        // La mirada busca el balón o al portador sin girar más allá del hombro.
        val carrier = session.handler.owner
        if (hasBall || player.prone) lookTarget.setZero() else {
            if (carrier != null && carrier !== player) a.set(carrier.pos.x, carrier.pos.y + 1.5f, carrier.pos.z) else a.set(ballPos)
            toLocal(a, b)
            val flat = sqrt(b.x * b.x + b.z * b.z)
            if (flat < 0.35f || b.z < -0.4f * flat) lookTarget.setZero()
            else lookTarget.set(MathUtils.clamp(-atan2(b.x, max(b.z, 0.05f)) * MathUtils.radiansToDegrees, -62f, 62f),
                MathUtils.clamp(-atan2(b.y - 1.65f, flat) * MathUtils.radiansToDegrees, -34f, 22f), 0f)
        }
        look.step(dt, lookTarget)
        out.bend(Pose.NECK, look.value.y * 0.35f, look.value.x * 0.40f)
        out.bend(Pose.HEAD, look.value.y * 0.55f, look.value.x * 0.55f)
    }

    private fun solve(dt: Float, player: Player) {
        val fresh = cut
        skeleton.advance(dt, cut)
        cut = false
        skeleton.solveTorso(out)
        val v = out.v
        for (side in 0..1) {
            val sign = if (side == 0) -1f else 1f
            val k = Pose.LEGS + side * Pose.LEG
            toWorld(v[k], v[k + 1], v[k + 2], a)
            if (a.y < BodyShape.ANKLE * 0.8f) a.y = BodyShape.ANKLE * 0.8f
            // La rodilla sigue a la pelvis: también tumbado apunta donde debe.
            val m = skeleton[Bone.PELVIS].`val`
            b.set(m[8], m[9], m[10]).mulAdd(c.set(m[0], m[1], m[2]), -v[k + 4] * sign)
            val pitch = v[k + 3] * MathUtils.degreesToRadians
            toWorldDir(0f, cos(pitch), sin(pitch), c)
            toWorldDir(0.12f * sign, -sin(pitch), cos(pitch), d)
            skeleton.solveLeg(side, a, b, c, d)
        }
        val m = skeleton[Bone.CHEST].`val`
        var gripping = 0
        slack.setZero()
        for (side in 0..1) {
            val k = Pose.ARMS + side * Pose.ARM
            toWorld(v[k], v[k + 1], v[k + 2], a)
            if (a.y < 0.05f) a.y = 0.05f
            d.set(m[8], m[9], m[10])
            keepClear(skeleton.joint(Bone.UPPER_ARMS[side], b), d, a)
            limitSwing(dt, side, b, a, fresh)
            toWorldDir(v[k + 6], v[k + 7], v[k + 8], b)
            toWorldDir(v[k + 3], v[k + 4], v[k + 5], c)
            skeleton.solveArm(side, a, b, c, if (player.prone) d else f, v[k + 9])
            if (ctx.grip[side]) {
                // Lo que le falta a la muñeca para llegar a donde el clip quería agarrar.
                gripping++
                toWorld(raw.v[k], raw.v[k + 1], raw.v[k + 2], a)
                slack.add(skeleton.joint(Bone.HANDS[side], b)).sub(a)
            }
        }
        if (gripping > 0) slack.scl(1f / gripping).limit(0.32f)
    }

    /** El brazo entero tampoco barre más deprisa que el de un jugador real. */
    private fun limitSwing(dt: Float, side: Int, shoulder: Vector3, wrist: Vector3, fresh: Boolean) {
        val before = swings[side]
        val x = wrist.x - shoulder.x
        val y = wrist.y - shoulder.y
        val z = wrist.z - shoulder.z
        swing.set(x * r.x + z * r.z, y, x * f.x + z * f.z)
        val length = swing.len().coerceAtLeast(1e-3f)
        swing.scl(1f / length)
        val angle = MathUtils.acos(MathUtils.clamp(swing.dot(before), -1f, 1f)) * MathUtils.radiansToDegrees
        val limit = SWING_RATE * dt
        if (!fresh && angle > limit) {
            axis.set(before).crs(swing)
            // Sentidos opuestos: pasa por delante del cuerpo.
            if (axis.len2() < 1e-4f) axis.set(before).crs(Vector3.Z)
            if (axis.len2() < 1e-4f) axis.set(Vector3.X)
            swing.set(before).rotate(axis.nor(), limit)
        }
        before.set(swing)
        wrist.set(shoulder).mulAdd(r, swing.x * length).mulAdd(f, swing.z * length).add(0f, swing.y * length, 0f)
    }

    /** Entre dos posturas la muñeca rodea el hombro por delante en vez de atravesarlo. */
    private fun keepClear(shoulder: Vector3, front: Vector3, wrist: Vector3) {
        val x = wrist.x - shoulder.x
        val y = wrist.y - shoulder.y
        val z = wrist.z - shoulder.z
        val missing = ELBOW_ROOM * ELBOW_ROOM - (x * x + y * y + z * z)
        if (missing <= 0f) return
        val along = x * front.x + y * front.y + z * front.z
        wrist.mulAdd(front, sqrt(along * along + missing) - along)
    }

    /**
     * El balón agarrado se dibuja en la mano aunque el brazo aún esté llegando; al cargar el mate acompaña a la mano
     * por detrás de la cabeza. Al soltarlo vuelve enseguida a la trayectoria simulada.
     */
    private fun stepBallOffset(dt: Float, player: Player, hasBall: Boolean) {
        val held = hasBall && ctx.session.handler.state == BallState.HELD
        if (held && player.move == Move.DUNK) {
            val load = ClipLibrary.dunkLoad(player, clip == Clip.DUNK_TWO_HAND)
            toWorldDir(library.loadRight, load * 0.06f, -load * 0.52f, a)
            ballOffset.lerp(a.add(slack), damp(45f, dt))
        } else if (held) ballOffset.lerp(slack, damp(45f, dt)) else ballOffset.lerp(Vector3.Zero, damp(30f, dt))
    }

    private fun damp(rate: Float, dt: Float) = 1f - exp(-rate * dt)

    companion object {
        const val FOLLOW_TIME = 0.62f
        private const val ELBOW_ROOM = 0.27f
        private const val SWING_RATE = 1700f
        private const val GRIP_FADE = 0.14f
        private const val MAX_CADENCE = 3.4f
        private const val SQUASH_RATE = 15f
        private const val MAX_CHANNEL_SPEED = 900f

        /** Longitud cadera-tobillo con la rodilla flexionada [flex] grados. */
        fun legLength(flex: Float): Float {
            val t = BodyShape.THIGH
            val s = BodyShape.SHIN
            return sqrt(t * t + s * s + 2f * t * s * MathUtils.cosDeg(MathUtils.clamp(flex, 5f, 112f)))
        }

        fun wave(clock: Float, rate: Float, phase: Float = 0f) = sin(clock * rate + phase)
    }
}
