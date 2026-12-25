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
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt
import com.badlogic.gdx.graphics.g3d.utils.AnimationController as BakedController

/**
 * Anima un `.glb` real en dos capas:
 * 1. Captura de movimiento real elegida por [MotionMatchingEngine]: espera, marcha, bote, defensa, giro, tiro y bandeja. El
 *    ritmo y la zancada siguen a la velocidad real y el pie que apoya se clava en el suelo. Solo el vuelo sin tiro y tres
 *    festejos salen de los clips del propio modelo.
 * 2. Los gestos de baloncesto, que dicta [AnimationController] sobre el esqueleto de juego: se trasladan hueso a hueso y se
 *    funden sobre tronco, brazos y, cuando el gesto lo pide, piernas. Al final, IK de pies y de manos al balón.
 *
 * Los cálculos van en el espacio del modelo: pies en el origen, +Z al frente y +X a la izquierda. No crea objetos por cuadro.
 */
class GltfBasketballAnimator(
    private val body: ModelInstance, private val moves: BakedMoves, private val scale: Float, private val width: Float,
    library: MocapLibrary = MocapLibrary.shared, stagger: Float = 0f
) {
    /** Capa de baloncesto: decide el gesto y lo resuelve sobre el esqueleto de juego. */
    val play: AnimationController

    /** Desfase del balón dibujado respecto al simulado: cero salvo cuando va en la palma. */
    val ballOffset = Vector3()
    val bones = BoneMapper.of(body.nodes)
    val sockets: Array<HandBallSocket>

    /** Captura de movimiento que mueve el cuerpo. */
    val motion = MotionMatchingEngine(library, stagger)

    /** El cuerpo lo lleva la captura; si no, el clip del modelo [baked]. */
    var captured = false
        private set
    var baked = BakedClip.IDLE
        private set

    /** Peso de la capa de baloncesto en las piernas. */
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
    private val wish = MotionWish()
    private val shots = arrayOf(
        MocapAction(library.clip("124_05"), 85f, 95.5f, 103f, 111.5f, 124f), MocapAction(library.clip("06_15"), 70f, 82.5f, 87.5f, 93.5f, 104f)
    )
    private val layup = MocapAction(library.clip("124_06"), 84f, 92.5f, 102.5f, 113f, 122f)
    private var acting: MocapAction? = null
    private var fallen = 0f
    private var heading = 0f
    private var turning = 0f
    private var sag = 0f
    private var strideScale = 1f
    private var gaitMix = 0f
    private var course = 0f
    private var torsoWeight = 0f
    private val armWeights = FloatArray(2)
    private val gripWeights = FloatArray(2)
    private var openHands = 0f

    /** Hacia dónde apuntaba cada codo en el cuadro anterior. */
    private val elbows = Array(2) { Vector3() }
    private var lookWeight = LOOK
    private val sunk = FloatArray(1)
    private val squat = SecondOrderDynamics(1, 4.6f, 0.72f, 0.9f)

    /** Bajada de caderas que pide el gesto, en unidades del modelo. */
    private val crouch: Float get() = MathUtils.clamp(sunk[0], 0f, 0.24f) / scale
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

    /** Dedos relajados, los de la espera del modelo. */
    private val relaxed = Array(nodes.size) { Quaternion() }

    /** Orientación con la que se dibujó cada hueso del brazo en el cuadro anterior. */
    private val shown = Array(nodes.size) { Quaternion() }

    /** Orientación de cada articulación canónica en la capa base. */
    private val canon = Array(Bone.entries.size) { Quaternion() }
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

    /** Del nodo de la pelvis al centro de las dos caderas, longitud de pierna y medio ancho de cadera del modelo. */
    private val hipCentre = Vector3()
    private val legLength: Float
    private val hipHalf: Float

    /** Apoyos de cada suela respecto al tobillo con el pie plano: bola y talón. */
    private val pads = Array(2) { Array(2) { Vector3() } }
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
        val thigh = at[index[Bone.L_THIGH.ordinal]]
        hipHalf = thigh.x
        hipCentre.set(0f, hipRise, thigh.z - pelvisRest.z)
        legLength = thigh.dst(at[index[Bone.L_SHIN.ordinal]]) + at[index[Bone.L_SHIN.ordinal]].dst(at[index[Bone.L_FOOT.ordinal]])
        for (side in 0..1) {
            val ankle = at[index[Bone.FEET[side].ordinal]]
            val ballOfFoot = bones.toe[side]?.let { a.set(at[nodes.indexOf(it)]).sub(ankle) } ?: a.set(0f, 0f, 0.14f)
            pads[side][0].set(ballOfFoot.x, -ankleRest, ballOfFoot.z)
            pads[side][1].set(0f, -ankleRest, HEEL)
        }
        val hand = at[index[Bone.L_HAND.ordinal]]
        palmReach = (bones.knuckle[0]?.let { at[nodes.indexOf(it)].dst(hand) } ?: 0.11f) * 0.92f
        sockets = Array(2) { side ->
            val bone = Bone.HANDS[side].ordinal
            // Del marco canónico de la mano (dedos en +Y, dorso en +Z) al del hueso.
            HandBallSocket(bones[Bone.HANDS[side]], Vector3(0f, palmReach, -palmDepth).mul(q.set(fit[bone]).conjugate()))
        }
        controller.setAnimation(moves.id(BakedClip.IDLE), -1)
        controller.update(0f)
        for (i in nodes.indices) nodes[i].localTransform.getRotation(relaxed[i], true)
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
        capture(dt, session, player, cut)
        spread()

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

        stand(dt, cut)
        torso()
        for (side in 0..1) leg(dt, side, cut)
        for (side in 0..1) arm(dt, side, cut)
        restrain(dt, cut)
        write()
        body.calculateTransforms()
        holdBall(dt, session, player, cut)
    }

    /** Solo la captura, sin gestos ni balón: cuadro [frame] de [clip] con los pies en [position], mirando a +Z. */
    internal fun showcase(dt: Float, clip: MocapClip, frame: Float, mirrored: Boolean, position: Vector3, cut: Boolean) {
        motion.act(dt, clip, frame, mirrored, cut)
        for (i in nodes.indices) local[i].set(if (kind[i] == Kind.FINGER) relaxed[i] else restLocal[i])
        captured = true
        gaitMix = 1f
        legsWeight = 0f
        torsoWeight = 0f
        armWeights.fill(0f)
        gripWeights.fill(0f)
        sunk[0] = 0f
        course = 0f
        strideScale = 1f
        wish.now.setZero()
        lookWeight = 0f
        spread()
        body.transform.setToTranslation(position).scale(scale * width, scale, scale)
        rootInverse.set(body.transform).inv()
        stand(dt, cut)
        torso()
        for (side in 0..1) leg(dt, side, true)
        write()
        body.calculateTransforms()
        lookWeight = LOOK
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
            Clip.SIZE_UP_BOUNCE, Clip.DRIBBLE_CRUISE, Clip.DRIBBLE_LOW_ATTACK, Clip.PROTECT_BODY_DRIBBLE, Clip.TRIPLE_THREAT_STANCE,
            Clip.PIVOT_PROTECT_HOLD, Clip.CATCH_ABSORB, Clip.CATCH_PREPARE, Clip.CALL_FOR_PASS, Clip.OFFBALL_V_CUT, Clip.OFFBALL_DENY_STANCE,
            Clip.DEFENSE_STANCE_SLIDE, Clip.CLOSEOUT_CONTEST, Clip.HESI_STUTTER -> 0f
            Clip.LANDING_SQUASH -> if (acting != null || moving && p.heavy <= 0f) 0f else 1f
            Clip.JUMPER_CLEAN, Clip.LAYUP_FINGER_ROLL -> if (acting != null) 0f else 1f
            // Con los pies en marcha las piernas son de la captura y el gesto queda en tronco y brazos.
            Clip.PASS_CHEST_SNAP, Clip.PASS_BOUNCE_LOW, Clip.HANDOFF_PITCH, Clip.CELEB_THREE_POINTER, Clip.CELEB_POINT_ASSIST,
            Clip.CROSSOVER_KILLER, Clip.BEHIND_THE_BACK, Clip.SPIN_MOVE_360 -> if (moving) 0f else 1f
            else -> 1f
        }
        // Lo mínimo que tienen que bajar las caderas; si la captura ya va más baja, no se añade nada.
        val low = when (lower) {
            Clip.DEFENSE_STANCE_SLIDE, Clip.BODY_CHECK_WALL, Clip.BOX_OUT_SEAL -> 0.19f
            Clip.CLOSEOUT_CONTEST, Clip.PROTECT_BODY_DRIBBLE, Clip.DRIBBLE_LOW_ATTACK, Clip.OFFBALL_DENY_STANCE -> 0.13f
            Clip.CUT_EXPLOSIVE, Clip.HARD_BRAKE_PLANT, Clip.CROSSOVER_KILLER, Clip.BEHIND_THE_BACK, Clip.SPIN_MOVE_360 -> 0.11f
            Clip.LANDING_SQUASH -> 0.10f
            Clip.SIZE_UP_BOUNCE, Clip.OFFBALL_V_CUT, Clip.TRIPLE_THREAT_STANCE, Clip.CATCH_ABSORB, Clip.HESI_STUTTER -> 0.08f
            Clip.DRIBBLE_CRUISE -> 0.05f
            else -> 0f
        }
        val running = upper == Clip.IDLE_ATHLETIC_BREATHE || upper == Clip.JOG_OFFBALL || upper == Clip.SPRINT_LEAN ||
            upper == Clip.OFFBALL_REPOSITION_JOG || upper == Clip.CUT_EXPLOSIVE || upper == Clip.HARD_BRAKE_PLANT || upper == Clip.REACT_CONCEDED
        val arms = if (running) 0f else 1f
        val bouncing = upper == Clip.DRIBBLE_CRUISE || upper == Clip.SIZE_UP_BOUNCE || upper == Clip.DRIBBLE_LOW_ATTACK
        val torso = when {
            running -> 0f
            upper == Clip.CELEB_DUNK_ROAR || upper == Clip.CELEBRATION_STREET -> 0.4f
            bouncing -> 0.25f
            upper == Clip.DEFENSE_STANCE_SLIDE || upper == Clip.OFFBALL_DENY_STANCE -> 0.3f
            acting != null -> 0.45f
            else -> 1f
        }
        val hand = if (p.handSide > 0f) 1 else 0
        val rate = if (cut) 1f else damp(if (p.prone || !p.grounded) 26f else 15f, dt)
        legsWeight += (legs - legsWeight) * rate
        torsoWeight += (torso - torsoWeight) * rate
        for (side in 0..1) {
            // Botando, el brazo libre es el de la persona capturada; en defensa manda el suyo con la guardia encima.
            val want = if (bouncing && side != hand) 0f else if (upper == Clip.DEFENSE_STANCE_SLIDE) 0.95f else arms
            armWeights[side] = ease(armWeights[side], want, rate, if (cut) 1f else dt * if (p.grounded) 7f else 14f)
        }
        // Baja y sube como el resto del cuerpo: con peso y un punto de rebote.
        if (cut) squat.reset()
        sunk[0] = low
        squat.step(dt, sunk, 0, 1f)
        if (!p.grounded) fallen = 0f else fallen += dt
        openHands += ((if (running) 0f else 0.8f) - openHands) * rate
        if (legsWeight > 0.999f) legsWeight = 1f
        if (legsWeight < 0.001f) legsWeight = 0f
    }

    /** Decide de dónde sale el cuerpo en este cuadro y lo deja en [motion]. */
    private fun capture(dt: Float, session: GameSession, p: Player, cut: Boolean) {
        ask(dt, session, p, cut)
        val before = acting
        acting = actionFor(p, before)
        val action = acting
        val next = when {
            action != null -> null
            play.upper == Clip.REACT_CONCEDED -> BakedClip.CONCEDE
            play.lower == Clip.CELEBRATION_STREET -> BakedClip.CHEER
            play.lower == Clip.CELEB_DUNK_ROAR -> BakedClip.ROAR
            !p.grounded -> BakedClip.JUMP
            else -> null
        }
        captured = next == null
        if (next != null) {
            val changed = next != baked || controller.current == null || !sounding
            if (changed) controller.setAnimation(moves.id(next), -1)
            baked = next
            sounding = true
            // Los huesos que un clip no mueve parten de su reposo, no de lo que dejó el cuadro anterior.
            for (node in nodes) node.localTransform.set(node.translation, node.rotation, node.scale)
            controller.current.speed = if (next == BakedClip.ROAR) 1.15f else 1f
            controller.update(dt)
            for (i in nodes.indices) nodes[i].localTransform.getRotation(local[i], true)
            bones[Bone.PELVIS].localTransform.getTranslation(pelvisBaked).mul(base)
            motion.follow(dt, cut, changed, outside)
        } else {
            sounding = false
            for (i in nodes.indices) local[i].set(if (kind[i] == Kind.FINGER) relaxed[i] else restLocal[i])
            if (action != null) motion.act(dt, action.clip, action.frame(p, fallen), p.handSide < 0f, cut) else motion.match(dt, wish, cut)
        }
        val moving = captured && action == null
        gaitMix += ((if (captured) 1f else 0f) - gaitMix) * if (cut) 1f else damp(16f, dt)
        val off = if (moving) MathUtils.clamp(-motion.drift(wish), -MAX_COURSE, MAX_COURSE) else 0f
        course += (off - course) * if (cut) 1f else damp(12f, dt)
        strideScale += ((if (moving) motion.stretch(wish) else 1f) - strideScale) * if (cut) 1f else damp(14f, dt)
    }

    private var sounding = false

    /** Tiro en suspensión o bandeja: del dedo en el botón a la caída, el cuerpo es el de la persona capturada. */
    private fun actionFor(p: Player, before: MocapAction?): MocapAction? = when {
        p.prone -> null
        play.lower == Clip.JUMPER_CLEAN && (p.move == Move.GATHER || p.move == Move.JUMP_SHOT) -> if (before in shots) before else shots[p.index % 2]
        p.move == Move.LAYUP && !p.reverse -> layup
        // La caída se termina salvo que haya que salir corriendo.
        before != null && (!p.grounded || fallen < LANDING && p.speed < 1.2f) && (p.move == Move.NONE || p.move == Move.JUMP_SHOT) -> before
        else -> null
    }

    /** Traduce el momento del partido a lo que busca el motor. */
    private fun ask(dt: Float, session: GameSession, p: Player, cut: Boolean) {
        val f = p.forward
        val now = atan2(f.x, f.z)
        var delta = now - heading
        if (delta > MathUtils.PI) delta -= MathUtils.PI2 else if (delta < -MathUtils.PI) delta += MathUtils.PI2
        heading = now
        if (dt > 1e-5f) turning += ((if (cut) 0f else MathUtils.clamp(delta / dt, -9f, 9f)) - turning) * damp(18f, dt)
        wish.turning = turning
        // El jugador mide X a la derecha; la captura, a la izquierda.
        wish.now.set(-p.vel.dot(p.right), p.vel.dot(p.forward))
        if (wish.now.len2() < 0.0225f) wish.now.setZero()
        a.set(p.accel).limit(9f)
        val ax = -a.dot(p.right)
        val az = a.dot(p.forward)
        wish.soon.set(wish.now).add(ax * 0.10f, az * 0.10f).limit(TOP_SPEED)
        wish.later.set(wish.now).add(ax * 0.15f, az * 0.15f).limit(TOP_SPEED)
        wish.hand = -1
        wish.hips = 0f
        val speed = wish.now.len()
        val lower = play.lower
        when {
            session.hasBall(p) && session.handler.dribbling -> {
                wish.only(MocapSet.DRIBBLE)
                wish.allow(MocapSet.SPIN, if (p.move == Move.SPIN) 0f else 0.5f)
                wish.hand = if (p.handSide > 0f) 1 else 0
                if (lower == Clip.DRIBBLE_LOW_ATTACK || lower == Clip.PROTECT_BODY_DRIBBLE || p.move == Move.CROSSOVER) wish.hips = LOW_HIPS
            }
            session.hasBall(p) -> {
                wish.only(MocapSet.HOLD)
                wish.allow(MocapSet.IDLE, 0.3f)
                if (speed > 0.5f) wish.allow(MocapSet.MOVE, 0.4f)
            }
            lower == Clip.DEFENSE_STANCE_SLIDE || lower == Clip.CLOSEOUT_CONTEST || lower == Clip.OFFBALL_DENY_STANCE || lower == Clip.BOX_OUT_SEAL ||
                lower == Clip.BODY_CHECK_WALL -> {
                wish.only(MocapSet.DEFENSE)
                if (speed > 2.2f) wish.allow(MocapSet.MOVE, 1.2f)
                wish.hips = if (lower == Clip.OFFBALL_DENY_STANCE) LOW_HIPS else GUARD_HIPS
            }
            else -> {
                wish.only(MocapSet.MOVE)
                if (speed < 0.8f) wish.allow(MocapSet.IDLE, 0f)
            }
        }
    }

    /** Clip del modelo pasado al marco canónico, para que el cambio con la captura también lleve inercia. */
    private val outside = { turns: Array<Quaternion>, hips: Vector3, feet: Array<Vector3> ->
        for (i in nodes.indices) {
            val up = parents[i]
            if (up < 0) {
                bakedWorld[i].set(local[i])
                nodes[i].localTransform.getTranslation(at[i])
            } else {
                bakedWorld[i].set(bakedWorld[up]).mul(local[i])
                if (kind[i] == Kind.PELVIS) at[i].set(pelvisBaked) else at[i].set(offsets[i]).mul(bakedWorld[up]).add(at[up])
            }
        }
        for (bone in Bone.entries) canon[bone.ordinal].set(bakedWorld[index[bone.ordinal]]).mul(q.set(fit[bone.ordinal]).conjugate())
        for (bone in Bone.entries) {
            val up = bone.parent
            if (up == null) turns[bone.ordinal].set(canon[bone.ordinal]) else turns[bone.ordinal].set(canon[up.ordinal]).conjugate().mul(canon[bone.ordinal])
        }
        hips.set(hipCentre).mul(canon[0]).add(pelvisBaked).sub(0f, ankleRest, 0f).scl(1f / legLength)
        for (side in 0..1) feet[side].set(at[index[Bone.FEET[side].ordinal]]).sub(0f, ankleRest, 0f).scl(1f / legLength)
    }

    /** De los giros canónicos de [motion] a los huesos del modelo. */
    private fun spread() {
        for (bone in Bone.entries) {
            val up = bone.parent
            val out = canon[bone.ordinal]
            if (up == null) out.set(motion.turns[bone.ordinal]) else out.set(canon[up.ordinal]).mul(motion.turns[bone.ordinal])
        }
        for (i in nodes.indices) {
            val up = parents[i]
            when {
                slot[i] >= 0 -> bakedWorld[i].set(canon[slot[i]]).mul(fit[slot[i]])
                kind[i] == Kind.SPINE -> {
                    q.set(canon[Bone.SPINE.ordinal]).mul(fit[Bone.SPINE.ordinal])
                    bakedWorld[i].set(canon[Bone.CHEST.ordinal]).mul(fit[Bone.CHEST.ordinal])
                    bakedWorld[i].set(q.slerp(bakedWorld[i], halfway[i]).nor())
                }
                up < 0 -> bakedWorld[i].set(local[i])
                else -> {
                    bakedWorld[i].set(bakedWorld[up]).mul(local[i])
                    continue
                }
            }
            if (up >= 0) local[i].set(bakedWorld[up]).conjugate().mul(bakedWorld[i])
        }
    }

    /** Dónde van las caderas: las de la captura, hundidas si el gesto lo pide y nunca más lejos del suelo de lo que da la pierna. */
    private fun stand(dt: Float, cut: Boolean) {
        val h = motion.hips
        val sway = MAX_SWAY / legLength
        pelvisBaked.set(MathUtils.clamp(h.x, -sway, sway), h.y, MathUtils.clamp(h.z, -sway, sway)).scl(legLength).add(0f, ankleRest, 0f)
        val missing = crouch - (ankleRest + STAND * legLength - pelvisBaked.y)
        if (captured) pelvisBaked.y -= max(missing, 0f) * gaitMix
        var most = 9f
        if (captured && acting == null) for (side in 0..1) if (motion.planted[side]) {
            step(side, goal)
            val x = goal.x - pelvisBaked.x - if (side == 0) hipHalf else -hipHalf
            val z = goal.z - pelvisBaked.z
            most = minOf(most, goal.y + sqrt(max(0f, legLength * legLength * TAUT * TAUT - x * x - z * z)))
        }
        val want = max(pelvisBaked.y - most, 0f)
        sag += (want - sag) * if (cut) 1f else damp(18f, dt)
        pelvisBaked.y -= sag
    }

    /** Tobillo de la captura con la zancada y el rumbo del jugador, en el espacio del modelo. */
    private fun step(side: Int, out: Vector3): Vector3 {
        out.set(motion.feet[side]).scl(legLength)
        if (abs(course) > 1e-4f) out.rotateRad(Vector3.Y, -course)
        val speed = wish.now.len()
        if (speed > 0.2f && abs(strideScale - 1f) > 1e-3f) {
            dir.set(wish.now.x / speed, 0f, wish.now.y / speed)
            out.mulAdd(dir, out.dot(dir) * (strideScale - 1f))
        }
        out.y += ankleRest
        return out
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
        for (i in nodes.indices) {
            val up = parents[i]
            when (kind[i]) {
                Kind.PELVIS -> {
                    pose[i].set(bakedWorld[i])
                    turned(pose[i], course * gaitMix)
                    // Lo que coincide es el centro de las caderas; la pelvis cuelga de él.
                    a.set(hipCentre).mul(q.set(pose[i]).mul(q2.set(fit[slot[i]]).conjugate())).scl(-1f).add(pelvisBaked)
                    if (legsWeight > 0f) {
                        // Las caderas, no la pelvis, son las que han de coincidir en los dos esqueletos.
                        joint(Bone.PELVIS, b)
                        play.skeleton[Bone.PELVIS].getRotation(q, true)
                        q.mulLeft(q2.set(rootTurn).conjugate())
                        b.add(c.set(0f, -BodyShape.HIP_DROP / scale - hipRise, 0f).mul(q))
                        a.lerp(b, legsWeight)
                        pose[i].slerp(target(slot[i], q), legsWeight).nor()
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
                        else target(Bone.SPINE.ordinal, q).slerp(target(Bone.CHEST.ordinal, middle), halfway[i]).nor()
                        pose[i].slerp(q, torsoWeight).nor()
                    }
                    place(i)
                }
                Kind.HEAD -> {
                    pose[i].set(pose[up]).mul(local[i])
                    // La mirada siempre es de juego.
                    val weight = if (play.upper == Clip.REACT_CONCEDED) 0.15f else lookWeight
                    pose[i].slerp(target(slot[i], q), max(torsoWeight, weight)).nor()
                    place(i)
                }
                Kind.LEG -> {
                    pose[i].set(bakedWorld[i])
                    turned(pose[i], course * gaitMix)
                    if (legsWeight > 0f) pose[i].slerp(target(slot[i], q), legsWeight).nor()
                    place(i)
                }
                Kind.ARM -> {
                    pose[i].set(pose[up]).mul(local[i])
                    val weight = armWeights[if (slot[i] < Bone.R_SHOULDER.ordinal) 0 else 1]
                    if (weight > 0f) pose[i].slerp(target(slot[i], q), weight).nor()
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
        val mix = if (captured) 1f - legsWeight else 0f
        // Los pies van a donde los pisa la captura, no a donde los deja la cadera.
        step(side, goal)
        if (acting != null || !captured) goal.y = max(goal.y, 0f)
        plant(dt, side, mix, cut)
        if (legsWeight > 0f) {
            joint(Bone.FEET[side], b)
            b.y += ankleRest - BodyShape.ANKLE / scale
            goal.lerp(b, legsWeight)
        }
        // Ni la bola del pie ni el talón pasan del asfalto.
        if (body.transform.`val`[13] < 0.02f) {
            q.set(pose[foot]).mul(q2.set(fit[Bone.FEET[side].ordinal]).conjugate())
            var under = 0f
            for (pad in pads[side]) under = max(under, -b.set(pad).mul(q).add(goal).mul(body.transform).y / scale)
            goal.y += under
        }
        reach(Bone.THIGHS[side], Bone.SHINS[side], Bone.FEET[side], goal, 1f)
    }

    /** Clava en el suelo el pie que apoya aunque el jugador gire, derrape o vaya de lado; al despegar, vuelve suave al clip. */
    private fun plant(dt: Float, side: Int, mix: Float, cut: Boolean) {
        val slip = slips[side]
        if (cut) slip.setZero()
        val down = mix >= 0.5f && !cut && acting == null && motion.planted[side]
        if (!down || slip.len2() < 0.0004f) spent[side] = false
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
        if (weight < 0.01f) {
            elbows[side].setZero()
            return
        }
        joint(Bone.HANDS[side], goal)
        if (play.upper == Clip.DEFENSE_STANCE_SLIDE || play.upper == Clip.OFFBALL_DENY_STANCE) {
            // Las manos de la guardia, abiertas y lejos de la cara propia.
            a.set(goal).sub(b.set(at[index[Bone.HEAD.ordinal]]).add(0f, 0.08f, 0f))
            val near = a.len()
            if (near < CLEAR_FACE) goal.add(a.set(if (side == 0) 0.9f else -0.9f, 0.1f, 0.4f).scl(CLEAR_FACE - near))
        }
        if (gripWeights[side] > 0.01f) {
            // Muñeca que deja el balón justo en la palma con la orientación que trae la mano.
            target(Bone.HANDS[side].ordinal, q)
            pose[hand].slerp(q, gripWeights[side]).nor()
            a.set(0f, palmReach, -palmDepth).mul(q.set(fit[Bone.HANDS[side].ordinal]).conjugate()).mul(pose[hand])
            goal.lerp(b.set(ball).sub(a), gripWeights[side])
        }
        goal.sub(at[hand]).scl(weight).add(at[hand])
        reach(Bone.UPPER_ARMS[side], Bone.FOREARMS[side], Bone.HANDS[side], goal, -1f, elbows[side], if (cut) 0f else dt)
    }

    /** IK de dos huesos que conserva el plano de flexión que ya trae el miembro y la orientación del extremo. */
    private fun reach(upper: Bone, lower: Bone, end: Bone, to: Vector3, front: Float, pole: Vector3? = null, dt: Float = 0f) {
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
        if (pole != null) {
            // El codo gira alrededor del brazo, no salta al otro lado.
            if (dt > 0f && !pole.isZero) {
                pole.mulAdd(dir, -pole.dot(dir))
                if (pole.len2() > 0.04f) {
                    pole.nor()
                    val swing = MathUtils.atan2(a.set(pole).crs(knee).dot(dir), pole.dot(knee))
                    val most = ELBOW_RATE * dt
                    if (abs(swing) > most) knee.set(pole).rotateRad(dir, if (swing > 0f) most else -most)
                }
            }
            pole.set(knee)
        }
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

    /** Ningún hueso del brazo gira más deprisa de lo que aguanta una articulación. */
    private fun restrain(dt: Float, cut: Boolean) {
        val most = MAX_SPIN * MathUtils.clamp(dt, 1f / 240f, 1f / 60f)
        for (i in nodes.indices) if (kind[i] == Kind.ARM) {
            if (!cut) {
                val near = MathUtils.clamp(abs(shown[i].dot(pose[i])), 0f, 1f)
                val angle = 2f * MathUtils.acos(near)
                if (angle > most) pose[i].set(q.set(shown[i]).slerp(pose[i], most / angle).nor())
            }
            shown[i].set(pose[i])
        }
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

    /** Altura sobre el suelo del punto más bajo de la suela [side]. */
    fun sole(side: Int): Float {
        val node = bones[Bone.FEET[side]]
        node.globalTransform.getRotation(q, true).mul(q2.set(fit[Bone.FEET[side].ordinal]).conjugate())
        var low = 9f
        for (pad in pads[side]) {
            node.globalTransform.getTranslation(a).add(b.set(pad).mul(q)).mul(body.transform)
            low = minOf(low, a.y)
        }
        return low
    }

    private companion object {
        /** Altura de las caderas de alguien firme, en piernas, y lo que se deja estirar una pierna apoyada. */
        const val STAND = 0.985f
        const val TAUT = 0.992f

        /** Metros que las caderas pueden apartarse del centro del jugador. */
        const val MAX_SWAY = 0.13f

        /** Lo más que se gira la zancada capturada para seguir el rumbo real. */
        const val MAX_COURSE = 0.8f
        const val TOP_SPEED = 4.6f

        /** Caderas sobre el tobillo, en metros: guardia y bote bajo. */
        const val GUARD_HIPS = 0.74f
        const val LOW_HIPS = 0.80f

        /** Segundos de caída que siguen a un tiro. */
        const val LANDING = 0.34f
        const val HEEL = -0.055f

        /** Lo más que se corrige un pie. */
        const val MAX_SLIP = 0.28f
        const val STEP_LIFT = 0.3f
        const val PALM_THICKNESS = 0.022f
        const val OPEN = 0.8f

        /** Metros que la mano de la guardia deja libres alrededor de la cabeza. */
        const val CLEAR_FACE = 0.62f

        /** Radianes por segundo de un hueso del brazo: 80 grados por cuadro a 60 FPS. */
        const val MAX_SPIN = 84f

        /** Radianes por segundo que un codo puede rodar alrededor del brazo. */
        const val ELBOW_RATE = 26f

        /** Cuánto manda la mirada del juego sobre la cabeza capturada. */
        const val LOOK = 0.75f
        const val MAX_LIFT = 0.30f

        /** Coseno del ángulo al que se pliega del todo un codo o una rodilla. */
        val FOLDED = MathUtils.cosDeg(Skeleton18.MAX_FLEX)
        val LEGS = setOf(Bone.L_THIGH, Bone.L_SHIN, Bone.L_FOOT, Bone.R_THIGH, Bone.R_SHIN, Bone.R_FOOT)
    }
}
