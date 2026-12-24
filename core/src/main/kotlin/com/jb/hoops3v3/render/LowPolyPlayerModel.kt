package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g3d.Environment
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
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

/** Colores y dorsal de un equipo. */
class Kit(val main: Color, val accent: Color, val skin: Color, val sole: Color, val number: Int) {
    companion object {
        val HOME = Kit(Palette.IVORY, Palette.CORAL, Palette.SKIN, Palette.IVORY, 1)
        val AWAY = Kit(Palette.NAVY, Palette.TURQUOISE, Palette.SKIN_RIVAL, Palette.IVORY, 7)
    }
}

/**
 * Jugador articulado. La pose se calcula cada frame en espacio de mundo (articulaciones + IK de dos huesos)
 * y cada segmento rígido se orienta entre sus dos articulaciones.
 */
class LowPolyPlayerModel(kit: Kit) : Disposable {
    private val models = ArrayList<Model>()

    private val torso = instance {
        lit(kit.main) {
            frustum(0f, 0f, 0f, 0.28f, 0.18f, 0.20f, 0.33f, 0.20f)
            frustum(0f, 0.20f, 0f, 0.33f, 0.20f, 0.18f, 0.40f, 0.23f)
            frustum(0f, 0.38f, 0f, 0.40f, 0.23f, 0.12f, 0.23f, 0.14f)
        }
        lit(kit.accent) {
            // Franjas laterales de la camiseta y ribete del cuello.
            for (side in SIDES) {
                frustum(side * 0.146f, 0.0f, 0f, 0.02f, 0.10f, 0.20f, 0.02f, 0.11f)
                frustum(side * 0.176f, 0.17f, 0f, 0.03f, 0.10f, 0.20f, 0.03f, 0.11f)
            }
            prism(0.485f, 0.51f, 0.088f, 0.082f, 6)
            number(kit.number, 0.115f)
            number(kit.number, -0.115f)
        }
        lit(kit.skin) {
            prism(0.48f, 0.60f, 0.062f, 0.055f, 6)
            for (side in SIDES) icosphere(Vector3(side * 0.205f, 0.445f, 0f), Vector3(0.068f, 0.062f, 0.068f), 1)
        }
    }
    private val hips = instance {
        lit(kit.main) { frustum(0f, -0.10f, 0f, 0.36f, 0.23f, 0.15f, 0.29f, 0.19f) }
        lit(kit.accent) { box(0f, 0.045f, 0f, 0.302f, 0.03f, 0.202f) }
    }
    private val head = instance {
        lit(kit.skin) {
            icosphere(Vector3(0f, 0.13f, 0f), Vector3(0.094f, 0.125f, 0.108f), 1)
            frustum(0f, 0.015f, 0.018f, 0.075f, 0.085f, 0.07f, 0.13f, 0.15f)
            box(0f, 0.115f, 0.110f, 0.024f, 0.04f, 0.03f)
            for (side in SIDES) box(side * 0.096f, 0.12f, -0.005f, 0.02f, 0.045f, 0.03f)
        }
        lit(Palette.HAIR) {
            icosphere(Vector3(0f, 0.195f, -0.014f), Vector3(0.100f, 0.078f, 0.110f), 1)
            for (side in SIDES) box(side * 0.036f, 0.142f, 0.101f, 0.022f, 0.012f, 0.012f)
        }
        lit(kit.accent) {
            // Cinta deportiva con nudo atrás.
            prism(0.158f, 0.190f, 0.116f, 0.116f, 8, 1.08f)
            box(0.012f, 0.150f, -0.128f, 0.025f, 0.07f, 0.015f)
        }
    }
    private val upperArms = pair {
        lit(kit.skin) {
            prism(0f, UPPER_ARM * 0.5f, 0.046f, 0.054f, 6)
            prism(UPPER_ARM * 0.5f, UPPER_ARM + 0.01f, 0.054f, 0.040f, 6)
        }
        lit(kit.main) { prism(-0.03f, 0.05f, 0.066f, 0.063f, 6) }
        lit(kit.accent) { prism(0.05f, 0.065f, 0.065f, 0.065f, 6) }
    }
    private val forearms = pair {
        lit(kit.skin) {
            prism(-0.015f, FOREARM * 0.35f, 0.040f, 0.045f, 6)
            prism(FOREARM * 0.35f, FOREARM, 0.045f, 0.028f, 6)
        }
        lit(kit.accent) { prism(FOREARM - 0.075f, FOREARM - 0.02f, 0.040f, 0.037f, 6) }
    }
    private val hands = pair {
        lit(kit.skin) {
            frustum(0f, -0.01f, 0f, 0.055f, 0.035f, 0.09f, 0.085f, 0.03f)
            for (i in 0..2) frustum((i - 1) * 0.029f, 0.078f, 0f, 0.025f, 0.026f, 0.08f, 0.020f, 0.016f)
            frustum(0.048f, 0.02f, 0.008f, 0.024f, 0.024f, 0.065f, 0.018f, 0.018f)
        }
    }
    private val thighs = pair {
        lit(kit.skin) { prism(0.2f, THIGH, 0.076f, 0.056f, 6) }
        lit(kit.main) { prism(-0.05f, 0.33f, 0.100f, 0.112f, 6) }
        lit(kit.accent) {
            prism(0.31f, 0.34f, 0.115f, 0.115f, 6)
            for (side in SIDES) frustum(side * 0.094f, -0.02f, 0f, 0.02f, 0.05f, 0.33f, 0.024f, 0.05f)
        }
    }
    private val shins = pair {
        lit(kit.skin) {
            prism(-0.03f, 0.03f, 0.056f, 0.054f, 6)
            prism(0.03f, SHIN * 0.42f, 0.054f, 0.062f, 6)
            prism(SHIN * 0.42f, SHIN, 0.062f, 0.038f, 6)
        }
        lit(Palette.IVORY) { prism(SHIN - 0.17f, SHIN, 0.056f, 0.048f, 6) }
        lit(kit.accent) { prism(SHIN - 0.15f, SHIN - 0.125f, 0.058f, 0.057f, 6) }
    }
    private val feet = pair {
        lit(kit.accent) {
            // Botín: talón, empeine y puntera.
            frustum(0f, -0.050f, -0.030f, 0.092f, 0.13f, 0.13f, 0.082f, 0.10f)
            frustum(0f, -0.050f, 0.085f, 0.100f, 0.14f, 0.085f, 0.078f, 0.10f)
            frustum(0f, -0.050f, 0.175f, 0.096f, 0.07f, 0.045f, 0.074f, 0.05f)
        }
        lit(kit.main) {
            box(0f, 0.035f, 0.075f, 0.045f, 0.02f, 0.09f)
            for (side in SIDES) box(side * 0.049f, -0.005f, 0.03f, 0.008f, 0.03f, 0.11f)
        }
        lit(kit.sole) { box(0f, -0.065f, 0.058f, 0.108f, 0.032f, 0.31f) }
    }

    private val all = listOf(torso, hips, head) + upperArms + forearms + hands + thighs + shins + feet

    /** Dorsal geométrico en segmentos, legible desde fuera por ambas caras. */
    private fun FlatMesh.number(value: Int, z: Float) {
        val front = if (z > 0f) 1f else -1f
        fun bar(x: Float, y: Float, w: Float, h: Float) = box(x * front, y, z, w, h, 0.02f)
        if (value == 1) {
            bar(0f, 0.29f, 0.035f, 0.17f)
            bar(-0.028f, 0.355f, 0.03f, 0.03f)
            bar(0f, 0.20f, 0.09f, 0.025f)
        } else {
            bar(0f, 0.36f, 0.12f, 0.032f)
            bar(0.043f, 0.315f, 0.034f, 0.07f)
            bar(0.018f, 0.235f, 0.034f, 0.10f)
        }
    }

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
    private var spread = 0f
    private var followClock = 0f

    fun update(dt: Float, session: GameSession, player: Player, playerPos: Vector3, ballPos: Vector3) {
        val hasBall = session.hasBall(player)
        base.set(playerPos)
        f.set(player.forward)
        r.set(player.right)
        clock += dt
        if (player.move != Move.JUMP_SHOT && player.move != Move.DUNK) followClock = 0f
        else if (!hasBall) followClock += dt

        val speed = player.speed
        val run = min(speed / Player.MAX_SPEED, 1f)
        if (player.grounded) phase = (phase + dt * (2.2f * speed + 2.5f * run)) % MathUtils.PI2
        if (speed > 0.3f) stride.set(player.vel.x, 0f, player.vel.z).nor() else stride.set(f)

        val post = hasBall && player.input.body
        val stance = !hasBall && player.input.body && player.grounded
        val guarding = !hasBall && player.grounded && session.handler.owner != null
        val crouchTarget = when {
            !player.grounded -> 0f
            player.move == Move.PUMP_FAKE -> 0.03f
            player.move == Move.GATHER -> 0.15f
            player.move == Move.CROSSOVER || player.move == Move.JAB -> 0.20f
            post || stance -> 0.21f
            hasBall -> 0.12f - 0.03f * run
            guarding -> 0.13f - 0.05f * run
            else -> 0.05f
        }
        crouch += (crouchTarget - crouch) * blend(if (player.move == Move.GATHER) 20f else 13f, dt)
        spread += ((if (stance) 1f else if (guarding || post) 0.55f else 0f) - spread) * blend(10f, dt)

        // Torso: inclinación por marcha y aceleración, más el gesto de cada movimiento.
        dir.set(stride).scl(0.16f * run).mulAdd(player.accel, 0.010f)
            .mulAdd(f, if (player.grounded) crouch * 0.9f else 0.02f)
        when {
            player.move == Move.JAB -> dir.mulAdd(r, 0.22f * player.jabSide).mulAdd(f, 0.12f)
            player.move == Move.CROSSOVER -> dir.mulAdd(player.burst, 0.28f)
            player.move == Move.STEP_BACK -> dir.mulAdd(player.burst, -0.10f)
            player.move == Move.STEAL -> dir.mulAdd(f, 0.25f)
            player.slip > 0f -> dir.mulAdd(stride, 0.40f)
            player.recovery > 0f -> dir.mulAdd(f, 0.34f)
        }
        smoothLean.lerp(dir, blend(12f, dt))
        spine.set(smoothLean).add(0f, 1f, 0f).nor()

        val bob = abs(sin(phase)) * 0.045f * run
        val breathe = sin(clock * 2.2f) * 0.006f
        pelvis.set(base).add(0f, STAND_HEIGHT - crouch - 0.05f * run + bob, 0f)
        if (player.move == Move.JAB) pelvis.mulAdd(r, 0.07f * player.jabSide)
        neck.set(pelvis).mulAdd(spine, 0.05f + TORSO_HEIGHT + breathe)

        orient(hips, pelvis, axisY.set(0f, 1f, 0f), f)
        orient(torso, dir.set(pelvis).mulAdd(spine, 0.05f), spine, f)
        dir.set(neck).mulAdd(spine, 0.04f)
        axisY.set(spine).add(0f, 1.5f, 0f).nor()
        orient(head, dir, axisY, f)

        for (side in 0..1) {
            updateLeg(side, run, player)
            updateArm(side, dt, run, session, player, hasBall, ballPos)
        }
    }

    private fun updateLeg(side: Int, run: Float, player: Player) {
        val sign = if (side == 0) -1f else 1f
        hip.set(pelvis).mulAdd(r, 0.095f * sign).add(0f, -0.05f, 0f)
        foot.set(base).mulAdd(r, (0.15f - 0.05f * run + 0.14f * spread) * sign)
        var toePitch = 0f
        if (player.grounded) {
            val a = phase + if (side == 0) MathUtils.PI else 0f
            val lift = max(0f, -sin(a))
            foot.mulAdd(stride, cos(a) * 0.40f * run)
            foot.y += ANKLE + lift * 0.30f * run
            toePitch = -lift * 0.9f * run
            if (player.move == Move.JAB && sign == player.jabSide) {
                // El pie libre sale y vuelve; el de pivote no se mueve.
                val t = sin(MathUtils.PI * MathUtils.clamp(player.moveTime / 0.28f, 0f, 1f))
                foot.mulAdd(r, 0.32f * t * sign).mulAdd(f, 0.22f * t)
            }
        } else {
            // En el aire las piernas se estiran al subir y se recogen un poco al bajar.
            val rising = MathUtils.clamp(player.vel.y / Player.JUMP_SPEED, -1f, 1f)
            val tuck = if (player.move == Move.DUNK) 0.20f * (1f + sign) else 0.03f * (1f + sign)
            foot.mulAdd(f, -0.10f - 0.05f * sign + tuck * 0.6f)
            foot.y += ANKLE + 0.06f * (1f - abs(rising)) + tuck
            toePitch = -0.75f * (0.5f + 0.5f * rising)
        }
        pole.set(f).mulAdd(r, (0.15f + 0.35f * spread) * sign)
        solveLimb(hip, foot, THIGH, SHIN, pole, knee, end)
        segment(thighs[side], hip, knee, f)
        segment(shins[side], knee, end, f)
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
        shoulder.set(pelvis).mulAdd(spine, SHOULDER_HEIGHT).mulAdd(r, 0.215f * sign)

        var rate = 16f
        pole.set(0f, -1f, 0f).mulAdd(f, -0.6f).mulAdd(r, 0.45f * sign)
        val shooting = hasBall && (player.move == Move.GATHER || player.move == Move.PUMP_FAKE || player.move == Move.JUMP_SHOT)
        when {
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
                if (rightArm) {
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
                // La palma sigue la parte alta del balón; cuando baja, espera a la altura de la cadera.
                rate = 40f
                session.handler.dribbleOffset(player, wristTarget).add(base)
                val rest = if (player.input.body) 0.78f else 0.90f
                val near = MathUtils.clamp((ballPos.y - base.y - 0.45f) / 0.35f, 0f, 1f)
                wristTarget.x = MathUtils.lerp(wristTarget.x, ballPos.x, near)
                wristTarget.z = MathUtils.lerp(wristTarget.z, ballPos.z, near)
                wristTarget.y = max(ballPos.y + 0.16f, base.y + rest)
                wristTarget.mulAdd(f, -0.09f)
                handDirTarget.set(f).add(0f, -0.35f, 0f)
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
                val swing = cos(phase + if (rightArm) MathUtils.PI else 0f) * run * -1f
                val guard = if (hasBall) 0.16f else 0f
                wristTarget.set(shoulder)
                    .mulAdd(r, (0.10f + guard * 0.8f) * sign)
                    .mulAdd(f, 0.10f + 0.16f * run + swing * 0.30f + guard)
                    .add(0f, -0.50f + 0.17f * run + abs(swing) * 0.10f + guard, 0f)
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
        private val SIDES = floatArrayOf(-1f, 1f)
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
