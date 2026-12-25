package com.jb.hoops3v3.animation

import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.LayeredPoseBlender.Companion.damp
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt
import com.badlogic.gdx.graphics.g3d.utils.AnimationController as BakedController

/**
 * Anima un `.glb` real en dos capas:
 * 1. Los clips horneados del modelo (espera, andar, trotar, esprintar, saltar, celebrar) con fundido cruzado. La marcha avanza
 *    con los metros recorridos, así el pie apoyado no patina a ninguna velocidad.
 * 2. Los gestos de baloncesto, que dicta [AnimationController] sobre el esqueleto de juego: se trasladan hueso a hueso y se
 *    funden sobre tronco, brazos y, cuando el gesto lo pide, piernas. Al final, IK de pies y de manos al balón.
 *
 * Los cálculos van en el espacio del modelo: pies en el origen, +Z al frente y +X a la izquierda. No crea objetos por cuadro.
 */
class GltfBasketballAnimator(private val body: ModelInstance, private val moves: BakedMoves, private val scale: Float, private val width: Float) {
    /** Capa de baloncesto: decide el gesto y lo resuelve sobre el esqueleto de juego. */
    val play: AnimationController

    /** Desfase del balón dibujado respecto al simulado: cero salvo cuando va en la palma. */
    val ballOffset = Vector3()
    val bones = BoneMapper.of(body.nodes)
    val sockets: Array<HandBallSocket>

    /** Clip horneado que suena y peso de la capa de baloncesto en las piernas. */
    var baked = BakedClip.IDLE
        private set
    var legsWeight = 0f
        private set

    /** Distancia de la palma al balón agarrado en el último cuadro, en metros; 0 si no hay agarre. */
    var gripError = 0f
        private set

    /** Punto del suelo donde pisa cada pie y lo que hay que correrlo respecto al clip para que no se mueva de ahí. */
    private val anchors = Array(2) { Vector3() }
    private val slips = Array(2) { Vector3() }
    private val planted = BooleanArray(2)
    private val spent = BooleanArray(2)

    private val controller = BakedController(body)
    private var previous = BakedClip.IDLE
    private var phase = 0f
    private var strideScale = 1f
    private var gaitMix = 0f
    private var course = 0f
    private var backwards = false
    private var torsoWeight = 0f
    private val armWeights = FloatArray(2)
    private val gripWeights = FloatArray(2)
    private var openHands = 0f
    private val sunk = FloatArray(1)
    private val squat = SecondOrderDynamics(1, 4.6f, 0.72f, 0.9f)

    /** Bajada de la cadera de la marcha horneada en unidades del modelo. */
    private val crouch: Float get() = MathUtils.clamp(sunk[0], 0f, 0.24f) * gaitMix / scale
    private var bakedClock = 0f
    private var first = true

    /** Lo que se desplaza el cuerpo en el aire para que la palma llegue al balón. */
    private val lift = Vector3()

    // Esqueleto: nodos con el padre antes que los hijos.
    private val nodes: List<Node> = BoneMapper.flatten(listOf(topOf(bones[Bone.PELVIS])))
    private val parents = IntArray(nodes.size) { i -> nodes.indexOfFirst { it === nodes[i].parent } }
    private val slot = IntArray(nodes.size) { -1 }
    private val index = IntArray(Bone.entries.size) { b -> nodes.indexOfFirst { it === bones[Bone.entries[b]] } }
    private val restLocal = Array(nodes.size) { Quaternion(nodes[it].rotation).nor() }
    private val offsets = Array(nodes.size) { Vector3() }
    private val local = Array(nodes.size) { Quaternion() }
    private val bakedWorld = Array(nodes.size) { Quaternion() }
    private val pose = Array(nodes.size) { Quaternion() }
    private val at = Array(nodes.size) { Vector3() }

    /** De la orientación canónica de cada articulación de juego a la del hueso del modelo. */
    private val fit = Array(Bone.entries.size) { Quaternion() }
    private val kind = Array(nodes.size) { Kind.LOOSE }
    private val halfway = FloatArray(nodes.size)
    private val pelvisRest = Vector3()
    private val pelvisBaked = Vector3()
    private val ankleRest: Float

    /** Altura de las articulaciones de la cadera sobre la pelvis. */
    private val hipRise: Float
    private val handOf = IntArray(nodes.size)
    private val palmReach: Float
    private val palmDepth = Court.R_BALL / scale + PALM_THICKNESS

    /** Marco del que cuelga la pelvis. */
    private val base = Matrix4()
    private val baseTurn = Quaternion()
    private val baseInverse = Matrix4()

    private val rootTurn = Quaternion()
    private val rootInverse = Matrix4()
    private val q = Quaternion()
    private val q2 = Quaternion()
    private val middle = Quaternion()
    private val goal = Vector3()
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val d = Vector3()
    private val dir = Vector3()
    private val knee = Vector3()
    private val ball = Vector3()
    private val held = Vector3()

    /** Cómo hereda cada nodo la capa de baloncesto. */
    private enum class Kind { LOOSE, PELVIS, SPINE, HEAD, ARM, LEG, FINGER }

    init {
        body.calculateTransforms()
        val pelvis = bones[Bone.PELVIS]
        pelvis.parent?.let { base.set(it.globalTransform) }
        base.getRotation(baseTurn, true)
        baseInverse.set(base).inv()
        pelvis.globalTransform.getTranslation(pelvisRest)
        for (i in nodes.indices) {
            nodes[i].globalTransform.getTranslation(at[i])
            nodes[i].globalTransform.getRotation(pose[i], true)
        }
        for (i in nodes.indices) if (parents[i] >= 0) offsets[i].set(at[i]).sub(at[parents[i]]).mul(q.set(pose[parents[i]]).conjugate())
        for (bone in Bone.entries) slot[index[bone.ordinal]] = bone.ordinal
        for (bone in Bone.entries) {
            val i = index[bone.ordinal]
            canonical(bone)
            fit[bone.ordinal].set(q).conjugate().mul(pose[i])
            kind[i] = when (bone) {
                Bone.PELVIS -> Kind.PELVIS
                Bone.SPINE, Bone.CHEST -> Kind.SPINE
                Bone.NECK, Bone.HEAD -> Kind.HEAD
                in LEGS -> Kind.LEG
                else -> Kind.ARM
            }
        }
        bones.middle.forEachIndexed { k, node ->
            val i = nodes.indexOf(node)
            kind[i] = Kind.SPINE
            halfway[i] = (k + 1f) / (bones.middle.size + 1f)
        }
        for (side in 0..1) for (finger in bones.fingers[side]) {
            kind[nodes.indexOf(finger)] = Kind.FINGER
            handOf[nodes.indexOf(finger)] = side
        }
        ankleRest = at[index[Bone.L_FOOT.ordinal]].y
        play = AnimationController(BodyShape(at[index[Bone.L_UPPER_ARM.ordinal]].x * scale * width, at[index[Bone.L_THIGH.ordinal]].x * scale * width))
        hipRise = at[index[Bone.L_THIGH.ordinal]].y - pelvisRest.y
        val hand = at[index[Bone.L_HAND.ordinal]]
        palmReach = (bones.knuckle[0]?.let { at[nodes.indexOf(it)].dst(hand) } ?: 0.11f) * 0.92f
        sockets = Array(2) { side ->
            val bone = Bone.HANDS[side].ordinal
            // Del marco canónico de la mano (dedos en +Y, dorso en +Z) al del hueso.
            HandBallSocket(bones[Bone.HANDS[side]], Vector3(0f, palmReach, -palmDepth).mul(q.set(fit[bone]).conjugate()))
        }
        controller.setAnimation(moves.id(BakedClip.IDLE), -1)
    }

    private fun topOf(node: Node): Node {
        var top = node
        while (top.parent != null) top = top.parent
        return top
    }

    /** Orientación que tendría el esqueleto de juego en la postura de reposo del modelo, en [q]. */
    private fun canonical(bone: Bone) {
        val i = index[bone.ordinal]
        fun aim(child: Vector3, front: Vector3) {
            b.set(child).sub(at[i]).nor()
            a.set(b).crs(front).nor()
            c.set(a).crs(b)
            q.setFromAxes(false, a.x, b.x, c.x, a.y, b.y, c.y, a.z, b.z, c.z)
        }
        when (bone) {
            in Bone.UPPER_ARMS -> aim(at[index[bone.ordinal + 1]], Vector3.Z)
            in Bone.FOREARMS -> aim(at[index[bone.ordinal + 1]], Vector3.Z)
            in Bone.HANDS -> {
                val side = if (bone == Bone.L_HAND) 0 else 1
                val tip = bones.knuckle[side]?.let { at[nodes.indexOf(it)] } ?: d.set(at[i]).scl(2f).sub(at[index[bone.ordinal - 1]])
                aim(tip, Vector3.Y)
            }
            in Bone.THIGHS, in Bone.SHINS -> aim(at[index[bone.ordinal + 1]], Vector3.Z)
            else -> q.idt()
        }
    }

    // ---------------------------------------------------------------- un cuadro

    fun update(dt: Float, session: GameSession, player: Player, position: Vector3, ballPos: Vector3) {
        val cuts = play.cuts
        play.update(dt, session, player, position, ballPos)
        val cut = first || play.cuts != cuts
        first = false
        weigh(dt, player, cut)
        march(dt, player, cut)
        sing(dt, player, cut)
        for (i in nodes.indices) nodes[i].localTransform.getRotation(local[i], true)
        bones[Bone.PELVIS].localTransform.getTranslation(pelvisBaked).mul(base)

        play.skeleton.root.getRotation(rootTurn, true)
        body.transform.set(play.skeleton.root)
        body.transform.`val`.let {
            it[12] += lift.x
            it[13] += lift.y
            it[14] += lift.z
        }
        body.transform.scale(scale * width, scale, scale)
        rootInverse.set(body.transform).inv()
        held.set(ballPos).add(play.ballOffset)
        ball.set(held).mul(rootInverse)

        torso()
        for (side in 0..1) leg(dt, side, cut)
        for (side in 0..1) arm(dt, side, cut)
        write()
        body.calculateTransforms()
        holdBall(dt, session, player, cut)
    }

    /** Acerca [from] a [to] frenando al llegar y sin pasar nunca de [most] por cuadro. */
    private fun ease(from: Float, to: Float, rate: Float, most: Float) = from + MathUtils.clamp((to - from) * rate, -most, most)

    /** Cuánto manda la capa de baloncesto en cada parte del cuerpo. */
    private fun weigh(dt: Float, p: Player, cut: Boolean) {
        val lower = play.lower
        val upper = play.upper
        val moving = p.speed > (if (legsWeight < 0.5f) 0.35f else 0.8f)
        val legs = when (lower) {
            Clip.IDLE_ATHLETIC_BREATHE, Clip.JOG_OFFBALL, Clip.SPRINT_LEAN, Clip.OFFBALL_REPOSITION_JOG, Clip.CUT_EXPLOSIVE,
            Clip.HARD_BRAKE_PLANT, Clip.REACT_CONCEDED, Clip.CELEBRATION_STREET, Clip.CELEB_DUNK_ROAR -> 0f
            Clip.LANDING_SQUASH -> if (moving && p.heavy <= 0f) 0f else 1f
            Clip.SIZE_UP_BOUNCE, Clip.DRIBBLE_CRUISE, Clip.DRIBBLE_LOW_ATTACK, Clip.PROTECT_BODY_DRIBBLE, Clip.TRIPLE_THREAT_STANCE,
            Clip.PIVOT_PROTECT_HOLD, Clip.CATCH_ABSORB, Clip.CATCH_PREPARE, Clip.CALL_FOR_PASS, Clip.OFFBALL_V_CUT,
            Clip.PASS_CHEST_SNAP, Clip.PASS_BOUNCE_LOW, Clip.HANDOFF_PITCH, Clip.CELEB_THREE_POINTER, Clip.CELEB_POINT_ASSIST -> if (moving) 0f else 1f
            // De lado y de cara a su marca, la defensa se desliza; corriendo tras ella, corre agachada.
            Clip.DEFENSE_STANCE_SLIDE, Clip.CLOSEOUT_CONTEST -> if (p.speed > 1.9f && abs(course) < 0.5f) 0f else 1f
            else -> 1f
        }
        // Lo que la marcha horneada, erguida, tiene que bajar la cadera para jugar con las rodillas.
        val low = when (lower) {
            Clip.DEFENSE_STANCE_SLIDE, Clip.BODY_CHECK_WALL, Clip.BOX_OUT_SEAL -> 0.17f
            Clip.CLOSEOUT_CONTEST, Clip.PROTECT_BODY_DRIBBLE, Clip.DRIBBLE_LOW_ATTACK, Clip.CUT_EXPLOSIVE, Clip.HARD_BRAKE_PLANT -> 0.12f
            Clip.LANDING_SQUASH -> 0.10f
            Clip.DRIBBLE_CRUISE, Clip.SIZE_UP_BOUNCE, Clip.OFFBALL_V_CUT, Clip.TRIPLE_THREAT_STANCE, Clip.CATCH_ABSORB -> 0.07f
            Clip.SPRINT_LEAN, Clip.OFFBALL_REPOSITION_JOG, Clip.JOG_OFFBALL -> 0.03f
            else -> 0f
        }
        val running = upper == Clip.IDLE_ATHLETIC_BREATHE || upper == Clip.JOG_OFFBALL || upper == Clip.SPRINT_LEAN ||
            upper == Clip.OFFBALL_REPOSITION_JOG || upper == Clip.CUT_EXPLOSIVE || upper == Clip.HARD_BRAKE_PLANT || upper == Clip.REACT_CONCEDED
        val arms = if (running) 0f else 1f
        val torso = when {
            running -> 0f
            upper == Clip.CELEB_DUNK_ROAR || upper == Clip.CELEBRATION_STREET -> 0.4f
            upper == Clip.DRIBBLE_CRUISE && moving -> 0.45f
            else -> 1f
        }
        val hand = if (p.handSide > 0f) 1 else 0
        val rate = if (cut) 1f else damp(if (p.prone || !p.grounded) 26f else 15f, dt)
        legsWeight += (legs - legsWeight) * rate
        torsoWeight += (torso - torsoWeight) * rate
        for (side in 0..1) {
            // Corriendo con el balón, el brazo libre bracea como en el clip.
            val want = if (upper == Clip.DRIBBLE_CRUISE && side != hand && moving) 0.15f else arms
            armWeights[side] = ease(armWeights[side], want, rate, if (cut) 1f else dt * if (p.grounded) 7f else 14f)
        }
        // Baja y sube como el resto del cuerpo: con peso y un punto de rebote.
        if (cut) squat.reset()
        sunk[0] = low
        squat.step(dt, sunk, 0, 1f)
        openHands += ((if (running) 0f else 0.8f) - openHands) * rate
        if (legsWeight > 0.999f) legsWeight = 1f
        if (legsWeight < 0.001f) legsWeight = 0f
    }

    /** Fase del paso a partir de la velocidad real: cadencia humana y la zancada que hace falta para no patinar. */
    private fun march(dt: Float, p: Player, cut: Boolean) {
        val speed = p.speed
        if (speed > 0.15f) {
            // Rumbo respecto al frente del cuerpo; hacia atrás se camina con el clip al revés.
            var angle = atan2(p.vel.x * p.right.x + p.vel.z * p.right.z, p.vel.x * p.forward.x + p.vel.z * p.forward.z)
            backwards = abs(angle) > if (backwards) 1.75f else 2.05f
            if (backwards) angle += if (angle > 0f) -MathUtils.PI else MathUtils.PI
            angle = MathUtils.clamp(angle, -MAX_COURSE, MAX_COURSE)
            course += (angle - course) * if (cut) 1f else damp(12f, dt)
        } else course -= course * damp(8f, dt)
        val gait = moves.gait(baked) ?: return
        val played = gait.played(baked == BakedClip.JOG)
        val cadence = when (baked) {
            BakedClip.WALK -> MathUtils.clamp(speed / gait.stride, 0.35f, 1.15f)
            BakedClip.JOG -> MathUtils.clamp(1.22f + 0.13f * (speed - Player.JOG_SPEED), 1.0f, 1.45f)
            else -> MathUtils.clamp(1.42f + 0.12f * (speed - Player.MAX_SPEED), 1.3f, 1.6f)
        }
        // Velocidad del pie apoyado con la zancada entera del clip.
        val native = gait.stride * cadence * gait.duty / played
        strideScale = MathUtils.clamp(speed / native, 0f, 1.25f)
        phase += dt * cadence * if (backwards) -1f else 1f
        phase -= MathUtils.floor(phase)
    }

    /** Elige el clip horneado y lo hace sonar con fundido cruzado. */
    private fun sing(dt: Float, p: Player, cut: Boolean) {
        bakedClock += dt
        val speed = p.speed
        val next = when {
            play.upper == Clip.REACT_CONCEDED -> BakedClip.CONCEDE
            play.lower == Clip.CELEBRATION_STREET -> BakedClip.CHEER
            play.lower == Clip.CELEB_DUNK_ROAR -> BakedClip.ROAR
            !p.grounded -> BakedClip.JUMP
            (baked == BakedClip.JUMP || baked == BakedClip.LAND && bakedClock < 0.32f) && speed < 0.6f -> BakedClip.LAND
            speed < (if (baked.gait) 0.22f else 0.38f) -> BakedClip.IDLE
            speed < (if (baked == BakedClip.WALK) 1.65f else 1.40f) -> BakedClip.WALK
            speed < (if (baked == BakedClip.SPRINT) 3.15f else 3.55f) -> BakedClip.JOG
            else -> BakedClip.SPRINT
        }
        if (next != baked || cut) {
            previous = baked
            baked = next
            bakedClock = 0f
            val fade = if (cut) 0f else if (next == BakedClip.JUMP || next == BakedClip.LAND) 0.10f else if (next.gait && previous.gait) 0.22f else FADE
            val id = moves.id(next)
            if (cut) controller.setAnimation(id, -1) else controller.animate(id, -1, 1f, null, fade)
            if (next == BakedClip.LAND) controller.current.time = 0.12f
        }
        val now = controller.current
        moves.gait(baked)?.let {
            now.speed = 0f
            now.time = it.time(phase, it.played(baked == BakedClip.JOG))
        } ?: run { now.speed = if (baked == BakedClip.LAND) 1.9f else if (baked == BakedClip.ROAR) 1.15f else 1f }
        controller.previous?.let { old ->
            // Dos marchas se funden pisando a la vez.
            moves.gait(previous)?.let {
                old.speed = 0f
                old.time = it.time(phase, it.played(previous == BakedClip.JOG))
            }
        }
        gaitMix += ((if (baked.gait) 1f else 0f) - gaitMix) * if (cut) 1f else damp(16f, dt)
        // Los huesos que un clip no mueve parten de su reposo, no de lo que dejó el cuadro anterior.
        for (node in nodes) node.localTransform.set(node.translation, node.rotation, node.scale)
        controller.update(dt)
    }

    // ---------------------------------------------------------------- composición

    /** Orientación de la articulación de juego [bone] llevada al hueso del modelo. */
    private fun target(bone: Int, out: Quaternion): Quaternion {
        play.skeleton.world[bone].getRotation(out, true)
        return out.mulLeft(q2.set(rootTurn).conjugate()).mul(fit[bone])
    }

    /** Articulación de juego en el espacio del modelo. */
    private fun joint(bone: Bone, out: Vector3): Vector3 =
        play.skeleton.joint(bone, out).sub(play.skeleton.root.`val`[12], play.skeleton.root.`val`[13], play.skeleton.root.`val`[14]).mul(q2.set(rootTurn).conjugate()).scl(1f / (scale * width), 1f / scale, 1f / scale)

    private fun place(i: Int) {
        val up = parents[i]
        at[i].set(offsets[i]).mul(pose[up]).add(at[up])
    }

    private fun torso() {
        val sway = 1f - 0.55f * gaitMix
        val gait = moves.gait(baked)
        for (i in nodes.indices) {
            val up = parents[i]
            if (up < 0) bakedWorld[i].set(local[i]) else bakedWorld[i].set(bakedWorld[up]).mul(local[i])
            when (kind[i]) {
                Kind.PELVIS -> {
                    pose[i].set(bakedWorld[i])
                    turned(pose[i], course * gaitMix)
                    if (legsWeight > 0f) pose[i].slerp(target(slot[i], q), legsWeight)
                    a.set(pelvisBaked)
                    a.y = pelvisRest.y * STAND + (a.y - pelvisRest.y * STAND) * sway - (gait?.sink ?: 0f) * gaitMix - crouch
                    if (legsWeight > 0f) {
                        // Las caderas, no la pelvis, son las que han de coincidir en los dos esqueletos.
                        joint(Bone.PELVIS, b)
                        play.skeleton[Bone.PELVIS].getRotation(q, true)
                        q.mulLeft(q2.set(rootTurn).conjugate())
                        b.add(c.set(0f, -BodyShape.HIP_DROP / scale - hipRise, 0f).mul(q))
                        a.lerp(b, legsWeight)
                    }
                    at[i].set(a)
                }
                Kind.SPINE -> {
                    pose[i].set(bakedWorld[i])
                    // El tronco deshace poco a poco el rumbo de la cadera: el pecho sigue mirando al frente.
                    val keep = if (slot[i] == Bone.SPINE.ordinal) 0.6f else if (slot[i] < 0) 0.6f * (1f - halfway[i]) else 0f
                    turned(pose[i], course * gaitMix * keep)
                    if (torsoWeight > 0f) {
                        if (slot[i] >= 0) target(slot[i], q)
                        else target(Bone.SPINE.ordinal, q).slerp(target(Bone.CHEST.ordinal, middle), halfway[i])
                        pose[i].slerp(q, torsoWeight)
                    }
                    place(i)
                }
                Kind.HEAD -> {
                    pose[i].set(pose[up]).mul(local[i])
                    // La mirada siempre es de juego.
                    val weight = if (play.upper == Clip.REACT_CONCEDED) 0.15f else 0.75f
                    pose[i].slerp(target(slot[i], q), max(torsoWeight, weight))
                    place(i)
                }
                Kind.LEG -> {
                    pose[i].set(bakedWorld[i])
                    turned(pose[i], course * gaitMix)
                    if (legsWeight > 0f) pose[i].slerp(target(slot[i], q), legsWeight)
                    place(i)
                }
                Kind.ARM -> {
                    pose[i].set(pose[up]).mul(local[i])
                    val weight = armWeights[if (slot[i] < Bone.R_SHOULDER.ordinal) 0 else 1]
                    if (weight > 0f) pose[i].slerp(target(slot[i], q), weight)
                    place(i)
                }
                Kind.LOOSE, Kind.FINGER -> {
                    if (up < 0) {
                        pose[i].set(local[i])
                        nodes[i].localTransform.getTranslation(at[i])
                    } else {
                        pose[i].set(pose[up]).mul(local[i])
                        place(i)
                    }
                }
            }
        }
    }

    private fun turned(rotation: Quaternion, angle: Float) {
        if (abs(angle) > 1e-4f) rotation.mulLeft(q2.set(Vector3.Y, -angle * MathUtils.radiansToDegrees))
    }

    /** Pie apoyado quieto en la marcha y pies del gesto en su sitio exacto. */
    private fun leg(dt: Float, side: Int, cut: Boolean) {
        val foot = index[Bone.FEET[side].ordinal]
        // La cadera baja; los pies se quedan donde los pisa el clip.
        goal.set(at[foot])
        goal.y += crouch * (1f - legsWeight)
        val mix = gaitMix * (1f - legsWeight)
        if (mix > 0f) {
            val sink = moves.gait(baked)?.sink ?: 0f
            dir.set(-MathUtils.sin(course), 0f, MathUtils.cos(course))
            val along = goal.dot(dir) - HEEL_BIAS
            goal.mulAdd(dir, along * (strideScale - 1f) * mix)
            val lift = MathUtils.clamp(0.45f + 0.55f * strideScale, 0.5f, 1f)
            goal.y = MathUtils.lerp(goal.y, ankleRest + max(goal.y - ankleRest - sink, -0.01f) * lift, mix)
        }
        plant(dt, side, mix, cut)
        if (legsWeight > 0f) {
            joint(Bone.FEET[side], b)
            b.y += ankleRest - BodyShape.ANKLE / scale
            goal.lerp(b, legsWeight)
        }
        reach(Bone.THIGHS[side], Bone.SHINS[side], Bone.FEET[side], goal, 1f)
    }

    /** Clava en el suelo el pie que apoya aunque el jugador gire, derrape o vaya de lado; al despegar, vuelve suave al clip. */
    private fun plant(dt: Float, side: Int, mix: Float, cut: Boolean) {
        val gait = moves.gait(baked)
        var u = phase + 0.5f * side
        u -= MathUtils.floor(u)
        val slip = slips[side]
        if (cut) slip.setZero()
        val down = gait != null && mix >= 0.5f && !cut && u <= gait.played(baked == BakedClip.JOG) + PUSH_OFF
        if (!down) spent[side] = false
        if (!down || spent[side]) {
            planted[side] = false
            slip.scl(1f - damp(15f, dt))
            // Un paso corto levantando el pie, no un arrastre.
            goal.y += slip.len() * STEP_LIFT
        } else {
            a.set(goal).mul(body.transform)
            if (!planted[side]) {
                planted[side] = true
                anchors[side].set(a).add(slip)
            }
            slip.set(anchors[side]).sub(a)
            slip.y = 0f
            if (slip.len2() > MAX_SLIP * MAX_SLIP) {
                spent[side] = true
                planted[side] = false
            }
        }
        if (slip.len2() < 1e-8f) return
        goal.add(a.set(slip).rot(rootInverse))
    }

    /** El pie [side] está apoyado y no debe moverse. */
    fun stands(side: Int) = planted[side] && legsWeight < 0.02f

    private fun arm(dt: Float, side: Int, cut: Boolean) {
        val gripping = play.grips(side)
        gripWeights[side] = ease(gripWeights[side], if (gripping) 1f else 0f, if (cut) 1f else damp(if (gripping) 32f else 22f, dt), if (cut) 1f else dt * 13f)
        val hand = index[Bone.HANDS[side].ordinal]
        val weight = max(armWeights[side], gripWeights[side])
        if (weight < 0.01f) return
        joint(Bone.HANDS[side], goal)
        if (gripWeights[side] > 0.01f) {
            // Muñeca que deja el balón justo en la palma con la orientación que trae la mano.
            target(Bone.HANDS[side].ordinal, q)
            pose[hand].slerp(q, gripWeights[side])
            a.set(0f, palmReach, -palmDepth).mul(q.set(fit[Bone.HANDS[side].ordinal]).conjugate()).mul(pose[hand])
            goal.lerp(b.set(ball).sub(a), gripWeights[side])
        }
        goal.sub(at[hand]).scl(weight).add(at[hand])
        reach(Bone.UPPER_ARMS[side], Bone.FOREARMS[side], Bone.HANDS[side], goal, -1f)
    }

    /** IK de dos huesos que conserva el plano de flexión que ya trae el miembro y la orientación del extremo. */
    private fun reach(upper: Bone, lower: Bone, end: Bone, to: Vector3, front: Float) {
        val i = index[upper.ordinal]
        val j = index[lower.ordinal]
        val k = index[end.ordinal]
        val l1 = at[i].dst(at[j])
        val l2 = at[j].dst(at[k])
        dir.set(to).sub(at[i])
        val raw = dir.len()
        if (raw < 1e-4f) return
        dir.scl(1f / raw)
        val length = MathUtils.clamp(raw, sqrt(l1 * l1 + l2 * l2 + 2f * l1 * l2 * FOLDED), (l1 + l2) * 0.9985f)
        val along = (l1 * l1 - l2 * l2 + length * length) / (2f * length)
        val height = sqrt(max(0f, l1 * l1 - along * along))
        // Plano de flexión: el de la postura; con el miembro recto, el natural de la articulación.
        knee.set(at[j]).sub(at[i])
        c.set(at[k]).sub(at[i])
        val straight = c.len2()
        if (straight > 1e-6f) knee.mulAdd(c, -knee.dot(c) / straight)
        val bent = MathUtils.clamp(knee.len() / 0.05f, 0f, 1f)
        if (bent > 0f) knee.nor()
        // Z canónico del hueso superior: hacia donde apunta la rodilla o la cara interna del codo.
        d.set(Vector3.Z).mul(q.set(fit[upper.ordinal]).conjugate()).mul(pose[i]).scl(front)
        knee.scl(bent).mulAdd(d, 1f - bent)
        knee.mulAdd(dir, -knee.dot(dir))
        if (knee.len2() < 1e-6f) knee.set(d).mulAdd(dir, -d.dot(dir))
        if (knee.len2() < 1e-6f) return
        knee.nor()
        b.set(at[i]).mulAdd(dir, along).mulAdd(knee, height)
        a.set(at[j]).sub(at[i]).nor()
        c.set(b).sub(at[i]).nor()
        q.setFromCross(a, c)
        pose[i].mulLeft(q)
        pose[j].mulLeft(q)
        a.set(at[k]).sub(at[j]).mul(q).nor()
        at[j].set(b)
        at[k].set(at[i]).mulAdd(dir, length)
        c.set(at[k]).sub(at[j]).nor()
        pose[j].mulLeft(q.setFromCross(a, c))
    }

    /** Vuelca la postura en los nodos del modelo. */
    private fun write() {
        for (i in nodes.indices) {
            val node = nodes[i]
            val up = parents[i]
            when {
                kind[i] == Kind.PELVIS -> {
                    q.set(baseTurn).conjugate().mul(pose[i]).nor()
                    a.set(at[i]).mul(baseInverse)
                    node.localTransform.set(a, q, node.scale)
                }
                up < 0 -> Unit
                kind[i] == Kind.FINGER -> {
                    val side = handOf[i]
                    val open = max(openHands * armWeights[side], gripWeights[side]) * OPEN
                    q.set(local[i]).slerp(restLocal[i], open)
                    node.localTransform.set(node.translation, q, node.scale)
                }
                kind[i] == Kind.LOOSE -> node.localTransform.set(node.translation, local[i], node.scale)
                else -> {
                    q.set(pose[up]).conjugate().mul(pose[i]).nor()
                    node.localTransform.set(node.translation, q, node.scale)
                }
            }
            node.isAnimated = true
        }
    }

    /**
     * El balón agarrado se dibuja en la palma del hueso real; si al brazo le falta longitud en el aire, es el cuerpo el que se
     * estira hacia él. Al soltarlo vuelve enseguida a su trayectoria.
     */
    private fun holdBall(dt: Float, session: GameSession, p: Player, cut: Boolean) {
        val state = session.handler.state
        val mine = session.hasBall(p) && (state == BallState.HELD || state == BallState.HAND || state == BallState.CROSS)
        var hands = 0
        d.setZero()
        for (side in 0..1) if (mine && play.grips(side)) {
            d.add(sockets[side].read(body.transform, a))
            hands++
        }
        if (hands > 0) {
            d.scl(1f / hands).sub(held)
            gripError = d.len()
            if (!p.grounded) lift.mulAdd(d, -damp(24f, dt)).limit(MAX_LIFT) else lift.scl(1f - damp(16f, dt))
            // La palma manda en cuanto la mano ha llegado.
            d.scl(gripWeights[if (play.grips(1)) 1 else 0]).add(play.ballOffset)
            ballOffset.lerp(d, if (cut) 1f else damp(70f, dt))
        } else {
            gripError = 0f
            lift.scl(1f - damp(9f, dt))
            ballOffset.lerp(play.ballOffset, if (cut) 1f else damp(16f, dt))
        }
    }

    /** Posición de mundo de la articulación [bone] tal como se dibuja. */
    fun joint3d(bone: Bone, out: Vector3): Vector3 = bones[bone].globalTransform.getTranslation(out).mul(body.transform)

    private companion object {
        const val FADE = 0.18f

        /** Altura de la pelvis en juego respecto a estar firme. */
        const val STAND = 0.955f
        const val MAX_COURSE = 1.45f

        /** Parte del paso que la puntera sigue en el suelo después del apoyo y lo más que se corrige un pie. */
        const val PUSH_OFF = 0.05f
        const val MAX_SLIP = 0.28f
        const val STEP_LIFT = 0.3f
        const val PALM_THICKNESS = 0.022f
        const val HEEL_BIAS = -0.02f
        const val OPEN = 0.8f
        const val MAX_LIFT = 0.30f

        /** Coseno del ángulo al que se pliega del todo un codo o una rodilla. */
        val FOLDED = MathUtils.cosDeg(Skeleton18.MAX_FLEX)
        val LEGS = setOf(Bone.L_THIGH, Bone.L_SHIN, Bone.L_FOOT, Bone.R_THIGH, Bone.R_SHIN, Bone.R_FOOT)
    }
}
