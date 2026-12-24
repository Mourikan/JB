package com.jb.hoops3v3.entities

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pose procedural en espacio de mundo: postura atlética, inclinación por muelle, zancada sin
 * deslizamiento e IK de dos huesos en brazos y piernas. Produce una matriz por segmento.
 */
class PlayerAnimator(private val shoulderWidth: Float = 0.215f, private val hipWidth: Float = 0.095f) {
    val torso = Matrix4()
    val hips = Matrix4()
    val head = Matrix4()
    val upperArms = arrayOf(Matrix4(), Matrix4())
    val forearms = arrayOf(Matrix4(), Matrix4())
    val hands = arrayOf(Matrix4(), Matrix4())
    val thighs = arrayOf(Matrix4(), Matrix4())
    val shins = arrayOf(Matrix4(), Matrix4())
    val feet = arrayOf(Matrix4(), Matrix4())

    private val base = Vector3()
    private val f = Vector3()
    private val r = Vector3()
    private val stride = Vector3(0f, 0f, 1f)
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

    private val lean = SpringVector(11f, 0.72f)
    private val leanTarget = Vector3()

    /** x: flexión de rodilla en grados, y: apertura de pies 0..1, z: peso de carrera 0..1. */
    private val posture = SpringVector(15f, 0.85f)
    private val postureTarget = Vector3(REST_FLEX, 0f, 0f)

    /** Objetivos de muñeca suavizados, relativos a los pies. */
    private val wrist = arrayOf(Vector3(-0.3f, 0.9f, 0f), Vector3(0.3f, 0.9f, 0f))
    private val wristTarget = Vector3()
    private val handDir = arrayOf(Vector3(0f, -1f, 0f), Vector3(0f, -1f, 0f))
    private val handDirTarget = Vector3()

    /** Ciclo de zancada en vueltas, 0..1. */
    private var cycle = 0f
    private var amplitude = 0f
    private var duty = 0.6f
    private var clock = 0f
    private var followClock = 0f
    private var passClock = 1f

    /** 0 en pie, 1 tendido en el asfalto. */
    private var down = 0f

    /** Hacia dónde mira el pecho: horizontal en pie, al suelo o al cielo tendido. */
    private val front = Vector3()

    init {
        posture.snap(postureTarget)
    }

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        val hasBall = session.hasBall(player)
        base.set(playerPos)
        f.set(player.forward)
        r.set(player.right)
        clock += dt
        if (!player.shooting) followClock = 0f else if (!hasBall) followClock += dt
        if (player.move == Move.PASS || player.move == Move.LOB) passClock = 0f else passClock += dt
        down += (proneAmount(player) - down) * blend(16f, dt)

        stepStride(dt, player)
        stepPosture(dt, session, player, hasBall)
        stepLean(dt, player)

        val run = posture.value.z
        val breathe = sin(clock * 2.2f) * 0.006f
        val bob = sin((cycle * 2f + 0.1f) * MathUtils.PI2) * 0.018f * run
        pelvis.set(base).add(0f, HIP_DROP + ANKLE + legLength(posture.value.x) - 0.045f * run + bob, 0f)
        if (player.move == Move.JAB) pelvis.mulAdd(r, 0.07f * player.jabSide)
        spine.set(lean.value).add(0f, 1f, 0f).nor()
        front.set(f)
        if (down > 0.01f) {
            pelvis.y = MathUtils.lerp(pelvis.y, base.y + 0.19f, down)
            pole.set(player.fallX, 0.10f, player.fallZ)
            spine.lerp(pole, down).nor()
            pole.set(0f, if (f.x * player.fallX + f.z * player.fallZ > 0f) -1f else 1f, 0f)
            front.lerp(pole, down).nor()
        }
        neck.set(pelvis).mulAdd(spine, 0.05f + TORSO_HEIGHT + breathe)

        // La cadera bascula con la zancada y el torso la compensa.
        val twist = sin(cycle * MathUtils.PI2) * 0.16f * run * stride.dot(f)
        dir.set(front).mulAdd(r, twist)
        axisY.set(lean.value).scl(0.35f).add(0f, 1f, 0f).nor().lerp(spine, down).nor()
        orient(hips, pelvis, axisY, dir)
        dir.set(front).mulAdd(r, -twist * 0.8f)
        pole.set(dir)
        dir.set(pelvis).mulAdd(spine, 0.05f)
        orient(torso, dir, spine, pole)

        // La cabeza se mantiene erguida y mira al balón o al rival.
        lookTarget(session, player, hasBall, ballPos)
        dir.set(neck).mulAdd(spine, 0.04f)
        axisY.set(spine).add(0f, 1.6f * (1f - 0.75f * down), 0f).nor()
        if (down > 0.3f) pole.set(front)
        orient(head, dir, axisY, pole)

        for (side in 0..1) {
            updateLeg(side, run, player)
            updateArm(side, dt, run, session, player, hasBall, ballPos)
        }
    }

    /** Cae rápido, resbala tendido y se incorpora al final. */
    private fun proneAmount(p: Player): Float {
        val t = p.moveTime
        return when (p.move) {
            Move.FALLEN -> if (!p.grounded) 0.5f else min(MathUtils.clamp(0.4f + t / 0.15f, 0f, 1f), MathUtils.clamp((Player.FALL_TIME - t) / 0.42f, 0f, 1f))
            Move.DIVE -> MathUtils.clamp((Player.DIVE_TIME - t) / 0.42f, 0f, 1f)
            else -> 0f
        }
    }

    private fun lookTarget(session: GameSession, player: Player, hasBall: Boolean, ballPos: Vector3) {
        pole.set(f)
        if (hasBall) return
        val carrier = session.handler.owner
        if (carrier != null) dir.set(carrier.pos).sub(base) else dir.set(ballPos).sub(base)
        dir.y = 0f
        if (dir.len2() < 0.2f) return
        dir.nor()
        // El cuello no gira más allá del hombro.
        if (dir.dot(f) > 0.1f) pole.lerp(dir, 0.7f).nor()
    }

    /** Cadencia y amplitud tales que el pie apoyado queda quieto en el suelo a la velocidad real. */
    private fun stepStride(dt: Float, player: Player) {
        val speed = player.speed
        if (speed > 0.15f) {
            dir.set(player.vel.x, 0f, player.vel.z).scl(1f / speed)
            stride.lerp(dir, blend(14f, dt))
            if (stride.len2() < 0.05f) stride.set(dir) else stride.nor()
        }
        val lateral = abs(stride.dot(r))
        val pace = min(speed / Player.MAX_SPEED, 1f)
        var reach = min(speed / 0.8f, 1f) * (0.20f + 0.036f * speed)
        // De lado los pasos son más cortos y vivos.
        reach *= 1f - 0.38f * lateral
        amplitude = reach
        duty = 0.58f - 0.22f * pace
        if (player.grounded && speed > 0.05f) {
            val rate = duty * speed / max(2f * reach, 0.05f)
            cycle += dt * min(rate, MAX_CADENCE)
            cycle -= MathUtils.floor(cycle)
        }
    }

    private fun stepPosture(dt: Float, session: GameSession, player: Player, hasBall: Boolean) {
        val pace = min(player.speed / Player.MAX_SPEED, 1f)
        val post = hasBall && player.input.body
        val stance = !hasBall && player.input.body && player.grounded
        val guarding = !hasBall && player.grounded && session.handler.owner != null
        val flex = when {
            !player.grounded -> 12f
            player.move == Move.PUMP_FAKE -> 26f
            player.move == Move.GATHER || player.move == Move.LOB -> 62f
            player.move == Move.PASS || player.move == Move.HANDOFF -> 46f
            player.move == Move.FOUL -> 40f
            player.move == Move.CROSSOVER || player.move == Move.JAB || player.move == Move.STEP_BACK -> 70f
            post || stance -> 74f
            hasBall && session.handler.dribbling -> 48f - 12f * pace
            hasBall -> 42f
            guarding -> 50f - 16f * pace
            else -> REST_FLEX + 3f * pace
        }
        postureTarget.set(flex, if (stance) 1f else if (guarding || post) 0.55f else 0f, if (player.grounded) pace else 0f)
        posture.step(dt, postureTarget)
    }

    /** Hacia delante al arrancar y hacia dentro en los giros: sale de la aceleración real, filtrada por muelle. */
    private fun stepLean(dt: Float, player: Player) {
        val pace = min(player.speed / Player.MAX_SPEED, 1f)
        leanTarget.set(player.accel).scl(0.017f)
        leanTarget.mulAdd(stride, 0.13f * pace)
        leanTarget.mulAdd(f, if (player.grounded) 0.04f + (posture.value.x - REST_FLEX) * 0.0036f else 0.02f)
        when {
            player.move == Move.JAB -> leanTarget.mulAdd(r, 0.22f * player.jabSide).mulAdd(f, 0.12f)
            player.move == Move.CROSSOVER -> leanTarget.mulAdd(player.burst, 0.16f)
            player.move == Move.STEP_BACK -> leanTarget.mulAdd(player.burst, -0.22f)
            player.move == Move.HOOK -> leanTarget.mulAdd(r, -0.16f * player.handSide)
            player.move == Move.LAYUP -> leanTarget.mulAdd(r, 0.10f * player.handSide)
            player.move == Move.HANDOFF -> leanTarget.mulAdd(r, 0.12f * player.handSide).mulAdd(f, 0.10f)
            player.move == Move.PASS || player.move == Move.FOUL -> leanTarget.mulAdd(f, 0.22f)
            player.move == Move.STEAL -> leanTarget.mulAdd(f, 0.25f)
            player.move == Move.CLUTCH -> leanTarget.mulAdd(r, 0.16f * player.clutchSide).mulAdd(f, 0.10f)
            player.slip > 0f -> leanTarget.mulAdd(stride, 0.40f)
            player.recovery > 0f -> leanTarget.mulAdd(f, 0.34f)
        }
        lean.step(dt, leanTarget)
    }

    private fun legLength(flexDegrees: Float): Float =
        sqrt(THIGH * THIGH + SHIN * SHIN + 2f * THIGH * SHIN * MathUtils.cosDeg(MathUtils.clamp(flexDegrees, 5f, 110f)))

    private fun updateLeg(side: Int, run: Float, player: Player) {
        val sign = if (side == 0) -1f else 1f
        val spread = posture.value.y
        hip.set(pelvis).mulAdd(r, hipWidth * sign).mulAdd(spine, -HIP_DROP)
        foot.set(base).mulAdd(r, (0.145f - 0.05f * run + 0.14f * spread) * sign)
        var toePitch = 0f
        if (player.grounded) {
            var u = cycle + if (side == 0) 0.5f else 0f
            if (u >= 1f) u -= 1f
            val moving = min(amplitude / 0.18f, 1f)
            var along: Float
            var lift = 0f
            if (u < duty) {
                // Apoyo: retrocede a la velocidad del cuerpo; el talón despega al final.
                val s = u / duty
                along = amplitude * (1f - 2f * s)
                val push = MathUtils.clamp((s - 0.65f) / 0.35f, 0f, 1f)
                lift = 0.07f * push * push * run
                toePitch = -0.65f * push * push * run
            } else {
                val s = (u - duty) / (1f - duty)
                val ease = s * s * (3f - 2f * s)
                along = amplitude * (2f * ease - 1f)
                val arc = sin(MathUtils.PI * s)
                lift = arc * (0.05f * moving + 0.25f * run) + 0.07f * run * (1f - s) * (1f - s)
                toePitch = -0.95f * run * arc * (1f - s) - 0.65f * run * (1f - s) * (1f - s) + 0.30f * run * s * s
            }
            foot.mulAdd(stride, along)
            foot.y += ANKLE + lift

            // Paso lateral: la pierna que va detrás cruza por delante sin tocar a la otra.
            val lateral = stride.dot(r)
            val crossing = abs(lateral) * MathUtils.clamp(amplitude / 0.2f, 0f, 1f)
            foot.mulAdd(f, crossing * if (sign * lateral < 0f) 0.13f else -0.07f)

            if (player.move == Move.JAB && sign == player.jabSide) {
                // El pie libre sale y vuelve; el de pivote no se mueve.
                val t = sin(MathUtils.PI * MathUtils.clamp(player.moveTime / 0.28f, 0f, 1f))
                foot.mulAdd(r, 0.32f * t * sign).mulAdd(f, 0.22f * t)
            }
        } else {
            // En el aire las piernas se estiran al subir y se recogen un poco al bajar.
            val rising = MathUtils.clamp(player.vel.y / Player.JUMP_SPEED, -1f, 1f)
            val flying = player.move == Move.DUNK || player.move == Move.LAYUP || player.move == Move.OOP || player.move == Move.CLUTCH
            val tuck = (if (flying) 0.20f else 0.03f) * (1f + sign) * MathUtils.clamp(player.airTime * 6f, 0f, 1f)
            foot.mulAdd(f, -0.10f - 0.05f * sign + tuck * 0.6f)
            foot.y += ANKLE + 0.06f * (1f - abs(rising)) + tuck
            toePitch = -0.75f * (0.5f + 0.5f * rising)
        }
        if (down > 0.01f) {
            // Piernas estiradas detrás del cuerpo, una algo más recogida.
            pole.set(player.fallX, 0f, player.fallZ).scl(-0.80f + 0.10f * sign).add(pelvis).mulAdd(r, 0.17f * sign)
            pole.y = base.y + ANKLE + 0.03f
            foot.lerp(pole, down)
            toePitch *= 1f - down
        }
        pole.set(front).mulAdd(r, (0.12f + 0.35f * spread) * sign).add(0f, 0.5f * down, 0f)
        solveLimb(hip, foot, THIGH, SHIN, pole, knee, end)
        segment(thighs[side], hip, knee, front)
        segment(shins[side], knee, end, front)
        axisY.set(0f, cos(toePitch), 0f).mulAdd(f, -sin(toePitch))
        orient(feet[side], end, axisY, f)
    }

    private fun updateArm(
        side: Int, dt: Float, run: Float, session: GameSession, player: Player, hasBall: Boolean, ballPos: Vector3
    ) {
        val sign = if (side == 0) -1f else 1f
        val rightArm = side == 1
        val dribbling = hasBall && session.handler.dribbling
        val dribbleArm = sign == player.handSide
        val spread = posture.value.y
        val twoHanded = session.aerial.lob?.catcherId == player.index
        shoulder.set(pelvis).mulAdd(spine, SHOULDER_HEIGHT).mulAdd(r, shoulderWidth * sign)

        var rate = 16f
        pole.set(0f, -1f, 0f).mulAdd(f, -0.6f).mulAdd(r, 0.45f * sign)
        val shooting = hasBall && (player.move == Move.GATHER || player.move == Move.PUMP_FAKE ||
            player.move == Move.JUMP_SHOT || player.move == Move.LOB)
        when {
            down > 0.35f -> {
                rate = 26f
                if (player.move == Move.DIVE) {
                    session.hustle.hands(player, wristTarget).sub(player.pos).add(base).mulAdd(r, 0.13f * sign)
                    handDirTarget.set(player.fallX, 0.05f, player.fallZ)
                } else {
                    // Los brazos frenan la caída a los lados.
                    wristTarget.set(shoulder).mulAdd(r, 0.36f * sign).add(0f, -0.4f, 0f)
                    wristTarget.y = base.y + 0.07f
                    handDirTarget.set(r).scl(sign)
                }
                pole.set(0f, 1f, 0f)
            }
            player.move == Move.FOUL -> {
                // Abrazo por el torso.
                rate = 30f
                wristTarget.set(shoulder).mulAdd(f, 0.46f).mulAdd(r, -0.10f * sign).add(0f, -0.16f, 0f)
                handDirTarget.set(r).scl(-sign).mulAdd(f, 0.5f)
                pole.set(r).scl(sign).add(0f, -0.2f, 0f)
            }
            hasBall && (player.move == Move.LAYUP || player.move == Move.HOOK || player.move == Move.HANDOFF) -> {
                rate = 45f
                if (sign == player.handSide) {
                    // Bandeja y entrega con la palma debajo; el gancho empuja desde abajo y por fuera.
                    if (player.move == Move.HANDOFF) {
                        wristTarget.set(ballPos).mulAdd(f, -0.15f).add(0f, -0.09f, 0f)
                    } else {
                        wristTarget.set(ballPos).mulAdd(r, if (player.move == Move.HOOK) 0.05f * sign else 0f).add(0f, -0.19f, 0f)
                    }
                    handDirTarget.set(ballPos).sub(wristTarget)
                    pole.set(r).scl(sign).add(0f, -0.4f, 0f).mulAdd(f, 0.4f)
                } else {
                    // El otro brazo protege.
                    wristTarget.set(shoulder).mulAdd(f, 0.26f).mulAdd(r, 0.20f * sign).add(0f, 0.10f, 0f)
                    handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.4f)
                }
            }
            hasBall && player.move == Move.PASS -> {
                rate = 45f
                wristTarget.set(ballPos).mulAdd(r, 0.13f * sign).mulAdd(f, -0.09f)
                handDirTarget.set(f).mulAdd(r, -0.3f * sign)
                pole.set(r).scl(sign).add(0f, -0.5f, 0f)
            }
            !hasBall && passClock < PASS_FOLLOW && player.grounded -> {
                // Brazos estirados hacia el receptor, pulgares abajo.
                rate = 34f
                wristTarget.set(shoulder).mulAdd(f, 0.54f).mulAdd(r, -0.08f * sign).add(0f, -0.04f, 0f)
                handDirTarget.set(f).mulAdd(r, 0.4f * sign).add(0f, -0.3f, 0f)
            }
            shooting -> {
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
            }
            hasBall && player.move == Move.CLUTCH -> {
                rate = 45f
                val tucked = player.airTime < player.optimalAir - 0.17f
                if (tucked) {
                    // Balón recogido contra el costado con las dos manos.
                    wristTarget.set(ballPos).mulAdd(r, 0.13f * sign).mulAdd(f, -0.08f)
                    handDirTarget.set(f).mulAdd(r, -0.4f * sign)
                    pole.set(0f, -1f, 0f).mulAdd(r, 0.9f * sign)
                } else if (sign == player.clutchSide) {
                    // Suelta de muñeca con la mano del lado libre.
                    wristTarget.set(ballPos).mulAdd(f, -0.06f).add(0f, -0.18f, 0f)
                    handDirTarget.set(ballPos).sub(wristTarget)
                    pole.set(f).mulAdd(r, 0.35f * sign).add(0f, -0.4f, 0f)
                } else {
                    wristTarget.set(shoulder).mulAdd(f, 0.34f).mulAdd(r, 0.10f * sign).add(0f, 0.08f, 0f)
                    handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.5f)
                }
            }
            hasBall && player.move == Move.DUNK && twoHanded -> {
                rate = 45f
                wristTarget.set(ballPos).mulAdd(r, 0.12f * sign).mulAdd(f, -0.10f)
                handDirTarget.set(f).mulAdd(r, -0.25f * sign).add(0f, 0.6f, 0f)
                pole.set(r).scl(sign).add(0f, -0.3f, 0f)
            }
            player.move == Move.OOP && !player.grounded -> {
                // Dos manos al encuentro del balón que sale del tablero.
                rate = 26f
                player.raisedHand(sign * 0.75f, wristTarget).sub(player.pos).add(base).add(0f, -0.10f, 0f)
                handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.35f)
                pole.set(r).scl(sign).add(0f, -0.3f, 0f)
            }
            hasBall && player.move == Move.DUNK -> {
                rate = 45f
                if (rightArm) {
                    wristTarget.set(ballPos).mulAdd(f, -0.14f).add(0f, 0.02f, 0f)
                    handDirTarget.set(f).add(0f, 0.5f, 0f)
                } else {
                    wristTarget.set(shoulder).mulAdd(f, 0.30f).mulAdd(r, -0.12f)
                    handDirTarget.set(f).add(0f, 0.4f, 0f)
                }
                pole.set(r).scl(sign).add(0f, -0.3f, 0f)
            }
            !hasBall && followClock > 0f && followClock < FOLLOW_TIME -> {
                rate = 30f
                val dunk = player.move == Move.DUNK
                val oneHand = player.move == Move.LAYUP || player.move == Move.HOOK
                if (if (oneHand) sign == player.handSide else rightArm) {
                    wristTarget.set(shoulder).mulAdd(f, if (dunk) 0.42f else 0.26f).add(0f, if (dunk) 0.36f else 0.53f, 0f)
                    handDirTarget.set(f).add(0f, -0.9f, 0f)
                } else {
                    wristTarget.set(shoulder).mulAdd(f, 0.30f).mulAdd(r, 0.04f).add(0f, if (dunk) 0f else 0.34f, 0f)
                    handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.3f)
                }
                pole.set(f).mulAdd(r, 0.35f * sign).add(0f, -0.4f, 0f)
            }
            player.move == Move.BLOCK && !player.grounded -> {
                // Las manos dibujadas coinciden con los hitboxes de tapón y rebote.
                rate = 30f
                player.raisedHand(sign, wristTarget).sub(player.pos).add(base).add(0f, -0.10f, 0f)
                handDirTarget.set(0f, 1f, 0f).mulAdd(f, 0.25f)
                pole.set(r).scl(sign).add(0f, -0.3f, 0f)
            }
            player.move == Move.STEAL && rightArm -> {
                rate = 38f
                session.stealHand(player, wristTarget)
                handDirTarget.set(f).add(0f, -0.2f, 0f)
            }
            hasBall && !dribbling -> {
                // Triple amenaza o rebote asegurado: dos manos sobre el balón.
                rate = 40f
                wristTarget.set(ballPos).mulAdd(r, 0.135f * sign).mulAdd(f, -0.10f).add(0f, -0.02f, 0f)
                handDirTarget.set(f).mulAdd(r, -0.25f * sign)
                pole.set(0f, -1f, 0f).mulAdd(r, 0.9f * sign)
            }
            dribbling && dribbleArm -> {
                followDribble(session, player, ballPos)
                rate = if (session.handler.state == BallState.BOUNCE) 32f else 70f
                pole.set(f).scl(-0.9f).mulAdd(r, 0.55f * sign).add(0f, -0.25f, 0f)
            }
            hasBall && player.input.body -> {
                // Antebrazo de protección hacia el defensor, que queda a la espalda.
                wristTarget.set(shoulder).mulAdd(r, 0.34f * sign).mulAdd(f, -0.16f).add(0f, -0.20f, 0f)
                handDirTarget.set(0f, 1f, 0f).mulAdd(r, 0.4f * sign)
            }
            player.slip > 0f || player.recovery > 0f -> {
                val wave = sin(clock * 16f + sign) * 0.08f
                wristTarget.set(shoulder).mulAdd(r, 0.42f * sign).mulAdd(f, 0.12f).add(0f, 0.02f + wave * sign, 0f)
                handDirTarget.set(r).scl(sign)
            }
            !hasBall && player.grounded && spread > 0.3f -> {
                // Postura defensiva: brazos abiertos tapando líneas.
                val high = if (rightArm) 0.10f else -0.12f
                wristTarget.set(shoulder).mulAdd(r, (0.26f + 0.12f * spread) * sign).mulAdd(f, 0.24f).add(0f, high - 0.06f, 0f)
                handDirTarget.set(f).scl(0.5f).mulAdd(r, 0.5f * sign).add(0f, 0.6f, 0f)
            }
            else -> {
                // Brazo contrario a la pierna que avanza.
                val swing = cos((cycle + if (rightArm) 0.5f else 0f) * MathUtils.PI2) * run
                val guard = if (hasBall) 0.16f else 0f
                wristTarget.set(shoulder)
                    .mulAdd(r, (0.10f + guard * 0.8f) * sign)
                    .mulAdd(f, 0.10f + 0.08f * run + swing * 0.24f + guard)
                    .add(0f, -0.50f + 0.13f * run + abs(swing) * 0.10f + guard * 0.8f, 0f)
                handDirTarget.set(f).scl(0.4f + run).add(0f, -0.8f + run * 0.6f, 0f)
            }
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

    /**
     * Hand-follow: la palma recibe el balón en lo alto de su subida, lo acompaña y lo empuja hacia abajo.
     * Mientras el balón está lejos, espera sobre su vertical a la altura del siguiente contacto.
     */
    private fun followDribble(session: GameSession, player: Player, ballPos: Vector3) {
        val top = ballPos.y + PALM_GAP
        val low = player.input.body
        val hover = base.y + if (low) 0.80f else 0.94f
        val near = MathUtils.clamp((ballPos.y - base.y - 0.35f) / 0.40f, 0f, 1f)
        session.handler.dribbleOffset(player, wristTarget).add(base)
        wristTarget.x = MathUtils.lerp(wristTarget.x, ballPos.x, near)
        wristTarget.z = MathUtils.lerp(wristTarget.z, ballPos.z, near)
        // Tras el empuje la mano acompaña unos centímetros y vuelve a subir.
        wristTarget.y = max(top, MathUtils.lerp(hover, max(top, hover - 0.10f), near))
        wristTarget.mulAdd(f, -0.085f)
        // Muñeca flexionada al empujar, plana al recibir.
        val falling = MathUtils.clamp(-session.world.ball.vel.y / 5f, 0f, 1f)
        handDirTarget.set(f).add(0f, -0.15f - 0.65f * falling, 0f)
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

    private fun segment(bone: Matrix4, from: Vector3, to: Vector3, front: Vector3) {
        axisY.set(to).sub(from).nor()
        orient(bone, from, axisY, front)
    }

    /** Coloca [bone] en [origin] con +Y local = [up] y +Z local lo más cercano posible a [front]. */
    private fun orient(bone: Matrix4, origin: Vector3, up: Vector3, front: Vector3) {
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
        val m = bone.`val`
        m[0] = axisX.x; m[1] = axisX.y; m[2] = axisX.z; m[3] = 0f
        m[4] = upX; m[5] = upY; m[6] = upZ; m[7] = 0f
        m[8] = axisZ.x; m[9] = axisZ.y; m[10] = axisZ.z; m[11] = 0f
        m[12] = origin.x; m[13] = origin.y; m[14] = origin.z; m[15] = 1f
    }

    private fun blend(rate: Float, dt: Float) = 1f - exp(-rate * dt)

    private companion object {
        const val REST_FLEX = 22f
        const val HIP_DROP = 0.05f
        const val PALM_GAP = 0.145f
        const val MAX_CADENCE = 3.4f
        const val UPPER_ARM = PlayerProportions.UPPER_ARM
        const val FOREARM = PlayerProportions.FOREARM
        const val THIGH = PlayerProportions.THIGH
        const val SHIN = PlayerProportions.SHIN
        const val ANKLE = 0.08f
        const val TORSO_HEIGHT = 0.52f
        const val SHOULDER_HEIGHT = 0.47f
        const val FOLLOW_TIME = 0.65f
        const val PASS_FOLLOW = 0.26f
    }
}

/** Longitudes de segmento compartidas entre la pose y la malla (altura total ≈ 1.92 m). */
object PlayerProportions {
    const val UPPER_ARM = 0.32f
    const val FOREARM = 0.29f
    const val THIGH = 0.46f
    const val SHIN = 0.45f
}
