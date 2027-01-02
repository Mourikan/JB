package com.jb.hoops3v3.animation

import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.g3d.utils.BaseAnimationController
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Celebration
import com.jb.hoops3v3.gameplay.Cheer
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.OffBall
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.Signature
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Los 29 únicos estados de un jugador en pantalla. */
enum class AnimState {
    IDLE, JOG, SPRINT, DEFENSE_STANCE, DRIBBLE, FINTA_CROSSOVER, JUMP_SHOT, LAYUP, DUNK, PASS, CATCH, BLOCK_JUMP, STEAL_LUNGE, CELEBRATE,

    /** Pantalla plantada: rodillas flexionadas, torso erguido y brazos cruzados sobre el pecho. */
    SCREEN_SET,

    /** De espaldas al defensor, cadera baja, brazo libre abierto y bote fuerte con la otra mano. */
    POST_UP_BACKDOWN,

    /** Un pie clavado, el otro girando a su alrededor y el balón de arriba abajo lejos del defensor. */
    PIVOT_DEAD_DRIBBLE,

    /** Espalda contra el rival, cadera baja y codos abiertos en horizontal. */
    BOX_OUT_SEAL,

    /** Pasitos de freno delante del tirador con un brazo vertical ante su cara, sin saltar. */
    CLOSEOUT_HAND_UP,

    /** Dos pasos laterales con el balón alto antes de la bandeja. */
    GATHER_EURO_STEP,

    /** Rebote a dos manos, balón bajo el mentón y codos fuera. */
    REBOUND_CHIN_PROTECT,

    /** Balón al defensor y vuelta antes del saque. */
    CHECK_BALL_TOSS,

    /** Vuelta entera con el balón recogido al pecho y remate al abrirse. */
    DUNK_360_SPIN,

    /** El brazo extendido traza un círculo completo antes de clavarla. */
    DUNK_WINDMILL_EXTREME,

    /** Rodilla arriba, balón armado detrás de la cabeza y antebrazo libre contra el defensor. */
    DUNK_POSTERIZER,

    /** Giro con el balón al pecho, cambio de mano y dedos que acompañan la bandeja. */
    LAYUP_JELLY_360,

    /** Balón ofrecido lejos con una mano, casi en el suelo, y tirón de la otra. */
    SHAMMGOD_BREAK,

    /** Cuerpo en plancha y brazo entero hacia el balón, contra el tablero. */
    BLOCK_CHASEDOWN_PIN,

    /** Caída hacia atrás equilibrada, pierna adelantada y muñeca sostenida hasta después de caer. */
    STEPBACK_FADE_SIGNATURE
}

/**
 * Único dueño de los huesos del `.glb`. Un estado cada vez, con fundido de [FADE] segundos: la base es siempre un clip propio
 * del modelo (espera, marcha acompasada a la velocidad real, salto o festejo) y encima solo va lo que el estado necesita:
 * altura de cadera, giro de tronco y los brazos que tocan el balón, resueltos con IK de dos huesos y topes anatómicos.
 */
class CleanGltfAnimator(private val body: ModelInstance, private val moves: BakedMoves, private val scale: Float, private val width: Float) {
    var state = AnimState.IDLE
        private set

    /** Lo que se corre el balón agarrado para dibujarse en la palma del hueso real; a cero en cuanto vuela. */
    val ballOffset = Vector3()

    /** Distancia entre el balón simulado y la palma que lo sostiene, en metros. */
    var gripError = 0f
        private set

    /** Deja estela la mano: clavada en el aire o tapón. */
    /** Mano que deja la estela en este cuadro. */
    val streakHand: Bone get() = Bone.HANDS[streakSide]
    private var streakSide = 1
    var streaking = false
        private set

    private val bones = BoneMapper.of(body.nodes)
    val sockets: Array<HandBallSocket>
    private val mixer = ClipMixer(body)

    /** Los clips de esta instancia: los del modelo compartido mueven otros nodos. */
    private val clips = Array(BakedClip.entries.size) { body.getAnimation(moves.id(BakedClip.entries[it])) }

    // Peso de cada estado y de cada clip: suben y bajan a ritmo fijo, así que un cambio a medias nunca salta.
    private val weights = FloatArray(AnimState.entries.size)
    private val clipWeights = FloatArray(BakedClip.entries.size)
    private val clipTimes = FloatArray(BakedClip.entries.size)
    private var stateClock = 0f
    private var first = true
    private var lastYaw = 0f

    // Marcha.
    private var phase = 0f
    private var course = 0f
    private var backwards = false
    private var stride = 1f
    private var gaitMix = 0f

    // Cuerpo.
    private var drop = 0f
    private var lean = 0f
    private var twist = 0f
    private var roll = 0f

    /** Base ancha de quien aguanta un cuerpo o defiende, y codos levantados, 0..1. */
    private var brace = 0f
    private var flare = 0f
    private var sink = 0f
    private var grounded = true
    private var landing = 0f
    private var rise = 0f
    private var lookYaw = 0f
    private var lookPitch = 0f
    private var airborne = false
    private var sinceRelease = 9f
    private var lowPass = false
    private var blockSide = 1

    // Apoyos.
    private val anchors = Array(2) { Vector3() }
    private val slips = Array(2) { Vector3() }
    private val planted = BooleanArray(2)
    private val spent = BooleanArray(2)

    // Brazos: peso, muñeca, dedos y dorso, en el espacio del modelo.
    private val armWeight = FloatArray(2)
    private val armWant = FloatArray(2)

    /** Mano levantada pidiendo el balón, de 0 a 1. */
    var calling = 0f
        private set
    private val wrist = Array(2) { Vector3() }
    private val fingers = Array(2) { Vector3() }
    private val back = Array(2) { Vector3() }
    private val sumWrist = Array(2) { Vector3() }
    private val sumFingers = Array(2) { Vector3() }
    private val sumBack = Array(2) { Vector3() }
    private val elbows = Array(2) { Vector3() }
    private val grips = BooleanArray(2)

    // Esqueleto: nodos con el padre antes que los hijos.
    private val nodes: List<Node> = BoneMapper.flatten(listOf(topOf(bones[Bone.PELVIS])))
    private val parents = IntArray(nodes.size) { i -> nodes.indexOfFirst { it === nodes[i].parent } }
    private val index = IntArray(Bone.entries.size) { b -> nodes.indexOfFirst { it === bones[Bone.entries[b]] } }
    private val offsets = Array(nodes.size) { Vector3() }
    private val local = Array(nodes.size) { Quaternion() }
    private val pose = Array(nodes.size) { Quaternion() }
    private val at = Array(nodes.size) { Vector3() }
    private val shown = Array(nodes.size) { Quaternion() }
    private val restPose = Array(nodes.size) { Quaternion() }
    private val restLocal = Array(nodes.size) { Quaternion(nodes[it].rotation).nor() }

    /** De la orientación canónica (hueso en +Y, frente en +Z) a la del hueso del modelo. */
    private val fit = Array(Bone.entries.size) { Quaternion() }

    /** Parte del giro de tronco que toma cada vértebra; cero en el resto. */
    private val torsoShare = FloatArray(nodes.size)
    private val headShare = FloatArray(nodes.size)
    private val fingerOf = IntArray(nodes.size) { -1 }

    /** Qué dedo es cada falange y su giro local con el puño cerrado. */
    private val knuckleOf = IntArray(nodes.size)
    private val fist = Array(nodes.size) { Quaternion() }
    private val base = Matrix4()
    private val baseTurn = Quaternion()
    private val baseInverse = Matrix4()
    private val rootInverse = Matrix4()
    private val pelvis = Vector3()
    private val ankleRest: Float
    private val hipHalf: Float
    private val legLength: Float
    private val hipRise: Float
    private val pads = Array(2) { Array(2) { Vector3() } }
    private val palmReach: Float
    private val palmDepth = Court.R_BALL / scale + PALM_THICKNESS

    private val q = Quaternion()
    private val q2 = Quaternion()
    private val goal = Vector3()
    private val a = Vector3()
    private val b = Vector3()
    private val c = Vector3()
    private val d = Vector3()
    private val dir = Vector3()
    private val pole = Vector3()
    private val hinge = Vector3()
    private val ball = Vector3()
    private val held = Vector3()

    init {
        body.calculateTransforms()
        val root = bones[Bone.PELVIS]
        root.parent?.let { base.set(it.globalTransform) }
        base.getRotation(baseTurn, true)
        baseInverse.set(base).inv()
        for (i in nodes.indices) {
            nodes[i].globalTransform.getTranslation(at[i])
            nodes[i].globalTransform.getRotation(pose[i], true)
            restPose[i].set(pose[i])
        }
        for (i in nodes.indices) if (parents[i] >= 0) offsets[i].set(at[i]).sub(at[parents[i]]).mul(q.set(pose[parents[i]]).conjugate())
        for (bone in Bone.entries) {
            canonical(bone)
            fit[bone.ordinal].set(q).conjugate().mul(pose[index[bone.ordinal]])
        }
        val chain = ArrayList<Int>()
        chain.add(index[Bone.SPINE.ordinal])
        for (node in bones.middle) chain.add(nodes.indexOf(node))
        chain.add(index[Bone.CHEST.ordinal])
        for (i in chain) torsoShare[i] = 1f / chain.size
        headShare[index[Bone.NECK.ordinal]] = 0.4f
        headShare[index[Bone.HEAD.ordinal]] = 0.6f
        for (side in 0..1) for (finger in bones.fingers[side]) fingerOf[nodes.indexOf(finger)] = side
        for (i in nodes.indices) {
            val side = fingerOf[i]
            if (side < 0) continue
            val name = nodes[i].id.lowercase()
            knuckleOf[i] = FINGER_NAMES.indexOfFirst { name.contains(it) }.coerceAtLeast(0)
            // En reposo las palmas miran abajo: cerrarse es girar hacia el suelo, y el pulgar, hacia los demás.
            val hand = at[index[Bone.HANDS[side].ordinal]]
            val axis = if (knuckleOf[i] == 0) d.set(0f, if (side == 0) -1f else 1f, 0f) else d.set(at[i]).sub(hand).nor().crs(0f, -1f, 0f).nor()
            axis.mul(q.set(restPose[parents[i]]).conjugate())
            fist[i].setFromAxis(axis, if (knuckleOf[i] == 0) 38f else 82f).mul(restLocal[i]).nor()
        }
        val thigh = at[index[Bone.L_THIGH.ordinal]]
        val shin = at[index[Bone.L_SHIN.ordinal]]
        val foot = at[index[Bone.L_FOOT.ordinal]]
        ankleRest = foot.y
        hipHalf = abs(thigh.x)
        hipRise = thigh.y - at[index[Bone.PELVIS.ordinal]].y
        legLength = thigh.dst(shin) + shin.dst(foot)
        for (side in 0..1) {
            val ankle = at[index[Bone.FEET[side].ordinal]]
            val ballOfFoot = bones.toe[side]?.let { a.set(at[nodes.indexOf(it)]).sub(ankle) } ?: a.set(0f, 0f, 0.14f)
            pads[side][0].set(ballOfFoot.x, -ankleRest, ballOfFoot.z)
            pads[side][1].set(0f, -ankleRest, HEEL)
        }
        val hand = at[index[Bone.L_HAND.ordinal]]
        palmReach = (bones.knuckle[0]?.let { at[nodes.indexOf(it)].dst(hand) } ?: 0.11f) * 0.92f
        sockets = Array(2) { side ->
            HandBallSocket(bones[Bone.HANDS[side]], Vector3(0f, palmReach, -palmDepth).mul(q.set(fit[Bone.HANDS[side].ordinal]).conjugate()))
        }
    }

    private fun topOf(node: Node): Node {
        var top = node
        while (top.parent != null) top = top.parent
        return top
    }

    /** Marco con +Y en [along] y +Z lo más cerca posible de [front]. */
    private fun frame(along: Vector3, front: Vector3, out: Quaternion): Quaternion {
        val y = b.set(along).nor()
        val x = a.set(y).crs(front).nor()
        val z = c.set(x).crs(y)
        return out.setFromAxes(false, x.x, y.x, z.x, x.y, y.y, z.y, x.z, y.z, z.z).nor()
    }

    private fun canonical(bone: Bone) {
        val i = index[bone.ordinal]
        when (bone) {
            in Bone.UPPER_ARMS, in Bone.FOREARMS, in Bone.THIGHS, in Bone.SHINS ->
                frame(d.set(at[index[bone.ordinal + 1]]).sub(at[i]), Vector3.Z, q)
            in Bone.HANDS -> {
                val side = if (bone == Bone.L_HAND) 0 else 1
                val tip = bones.knuckle[side]?.let { at[nodes.indexOf(it)] } ?: goal.set(at[i]).scl(2f).sub(at[index[bone.ordinal - 1]])
                frame(d.set(tip).sub(at[i]), Vector3.Y, q)
            }
            else -> q.idt()
        }
    }

    // ---------------------------------------------------------------- estado

    /** Peso del estado [s] en la mezcla del cuadro. */
    fun weightOf(s: AnimState) = weights[s.ordinal]

    /** El único sitio que decide el estado. Cada rama exige que el jugador esté de verdad en ese papel. */
    private fun choose(session: GameSession, p: Player): AnimState {
        val has = session.hasBall(p)
        val handler = session.handler
        val speed = p.speed
        val shot = has || !p.grounded
        return when {
            p.grounded && session.celebration.roleOf(p) == Celebration.CELEBRATE -> AnimState.CELEBRATE
            session.check.involves(p) -> AnimState.CHECK_BALL_TOSS
            p.signature != Signature.NONE -> starring(p, has)
            p.follow > 0f && !has && p.move == Move.NONE && speed < 1.4f -> AnimState.STEPBACK_FADE_SIGNATURE
            has && p.euro && (p.move == Move.GATHER || p.move == Move.LAYUP && p.moveTime < 0.10f) -> AnimState.GATHER_EURO_STEP
            shot && (p.move == Move.GATHER || p.move == Move.PUMP_FAKE || p.move == Move.JUMP_SHOT) -> AnimState.JUMP_SHOT
            shot && p.move == Move.CLUTCH -> if (p.leapDistance < Player.LAYUP_RANGE) AnimState.LAYUP else AnimState.JUMP_SHOT
            shot && (p.move == Move.LAYUP || p.move == Move.HOOK) -> AnimState.LAYUP
            p.move == Move.DUNK -> AnimState.DUNK
            has && p.chin > 0f && !handler.dribbling && (p.move == Move.NONE || p.move == Move.BLOCK) -> AnimState.REBOUND_CHIN_PROTECT
            p.move == Move.BLOCK || p.move == Move.OOP -> AnimState.BLOCK_JUMP
            p.move == Move.STEAL || p.move == Move.FOUL -> AnimState.STEAL_LUNGE
            has && (p.move == Move.PASS || p.move == Move.HANDOFF || p.move == Move.LOB) -> AnimState.PASS
            !has && state == AnimState.PASS && sinceRelease < PASS_TIME -> AnimState.PASS
            has && (p.move == Move.CROSSOVER || p.move == Move.HESI || p.move == Move.STEP_BACK || p.move == Move.JAB) -> AnimState.FINTA_CROSSOVER
            has && (p.pivoting || p.move == Move.DROP_STEP) -> AnimState.PIVOT_DEAD_DRIBBLE
            has && handler.dribbling -> if (p.posting) AnimState.POST_UP_BACKDOWN else AnimState.DRIBBLE
            has && handler.heldClock < CATCH_TIME || !has && arriving(session, p) -> AnimState.CATCH
            p.screening && p.grounded -> AnimState.SCREEN_SET
            p.sealing && p.grounded && handler.owner == null -> AnimState.BOX_OUT_SEAL
            p.grounded && p.closeout > (if (state == AnimState.CLOSEOUT_HAND_UP) 0.10f else 0.35f) && guarding(session, p) -> AnimState.CLOSEOUT_HAND_UP
            guarding(session, p) && !(running(p, speed)) -> AnimState.DEFENSE_STANCE
            speed > (if (state == AnimState.SPRINT) 2.9f else 3.3f) -> AnimState.SPRINT
            speed > (if (state == AnimState.JOG || state == AnimState.SPRINT) 0.25f else 0.45f) -> AnimState.JOG
            else -> AnimState.IDLE
        }
    }

    /** Estado propio de cada jugada de autor mientras dura su gesto. */
    private fun starring(p: Player, has: Boolean): AnimState = when (p.signature) {
        Signature.DUNK_360_SPIN -> AnimState.DUNK_360_SPIN
        Signature.DUNK_WINDMILL_EXTREME -> AnimState.DUNK_WINDMILL_EXTREME
        Signature.DUNK_POSTERIZER -> AnimState.DUNK_POSTERIZER
        Signature.LAYUP_JELLY_360 -> AnimState.LAYUP_JELLY_360
        Signature.BLOCK_CHASEDOWN_PIN -> AnimState.BLOCK_CHASEDOWN_PIN
        Signature.STEPBACK_FADE_SIGNATURE -> AnimState.STEPBACK_FADE_SIGNATURE
        Signature.SHAMMGOD_BREAK -> if (has) AnimState.SHAMMGOD_BREAK else AnimState.JOG
        Signature.NONE -> AnimState.IDLE
    }

    private fun dunking(s: AnimState) = s == AnimState.DUNK || s == AnimState.DUNK_360_SPIN || s == AnimState.DUNK_WINDMILL_EXTREME || s == AnimState.DUNK_POSTERIZER

    /** Fase del vuelo hasta el ápice, 0..1. */
    private fun rising(p: Player) = MathUtils.clamp(p.airTime / p.apexTime, 0f, 1f)

    private fun ease(x: Float) = MathUtils.clamp(x, 0f, 1f).let { it * it * (3f - 2f * it) }

    /** Un pase para él llega en menos de [CATCH_TIME]. */
    private fun arriving(session: GameSession, p: Player): Boolean {
        val pass = session.passes.active ?: return session.passes.handOff?.to == p.index
        return pass.to == p.index && pass.arrival - pass.time < CATCH_TIME && p.grounded
    }

    /** Le toca defender: el balón lo tiene, lo pasa o lo acaba de tirar el otro equipo. */
    private fun guarding(session: GameSession, p: Player): Boolean {
        if (session.match.phase != Phase.LIVE_PLAY && session.match.phase != Phase.INBOUND_CHECK || !p.grounded) return false
        return !session.attacking(p.team) && (session.handler.owner != null || session.match.possession != p.team)
    }

    /** Corre de frente a recuperar su sitio: ahí la guardia estorba. */
    private fun running(p: Player, speed: Float): Boolean {
        val limit = if (state == AnimState.JOG || state == AnimState.SPRINT) 1.7f else 2.4f
        return speed > limit && !p.input.body && p.vel.dot(p.forward) > 0.72f * speed
    }

    // ---------------------------------------------------------------- un cuadro

    fun update(dt: Float, session: GameSession, player: Player, position: Vector3, ballPos: Vector3) {
        val cut = first || a.set(position).dst2(b.set(body.transform.`val`[12], position.y, body.transform.`val`[14])) > CUT_RANGE * CUT_RANGE ||
            MathUtils.cos(player.yaw - lastYaw) < CUT_TURN
        first = false
        lastYaw = player.yaw
        val has = session.hasBall(player)
        if (has) sinceRelease = 0f else sinceRelease += dt
        if (session.passes.receiverOf(player) != null) lowPass = session.passes.low
        val next = choose(session, player)
        if (next != state) stateClock = 0f else stateClock += dt
        state = next
        streaking = !player.grounded && (dunking(state) && has || session.blocker === player && session.blockAge < 0.30f)
        if (streaking) streakSide = if (dunking(state)) (if (player.handSide > 0f) 1 else 0) else blockSide

        fade(weights, state.ordinal, if (cut) 1f else dt / FADE)
        brace = weightOf(AnimState.DEFENSE_STANCE) + weightOf(AnimState.SCREEN_SET) + weightOf(AnimState.POST_UP_BACKDOWN) +
            weightOf(AnimState.BOX_OUT_SEAL) + weightOf(AnimState.CLOSEOUT_HAND_UP) + 0.6f * weightOf(AnimState.REBOUND_CHIN_PROTECT)
        flare = weightOf(AnimState.BOX_OUT_SEAL) + weightOf(AnimState.SCREEN_SET) + weightOf(AnimState.REBOUND_CHIN_PROTECT)
        march(dt, player, cut)
        play(dt, session, player, cut)

        body.transform.setToRotationRad(Vector3.Y, player.yaw).setTranslation(position)
        body.transform.scale(scale * width, scale, scale)
        rootInverse.set(body.transform).inv()
        held.set(ballPos)
        ball.set(held).mul(rootInverse)

        grounded = player.grounded
        carriage(dt, player, session, cut)
        torso()
        for (side in 0..1) leg(dt, side, player, cut)
        val asks = !has && player.grounded && (player.offBall == OffBall.CALL || player.offBall == OffBall.ROLL)
        calling = if (cut) (if (asks) 1f else 0f) else MathUtils.clamp(calling + (if (asks) dt else -dt) / CALL_FADE, 0f, 1f)
        for (side in 0..1) armWant[side] = 0f
        for (s in STATES) if (weights[s.ordinal] > 0.001f) reachFor(s, weights[s.ordinal], session, player)
        for (side in 0..1) arm(dt, side, cut)
        restrain(dt, cut)
        clench(dt, session, player, cut)
        write()
        body.calculateTransforms()
        holdBall(dt, session, player, cut)
    }

    /** Lleva a 1 el peso [on] y a 0 los demás, todos a [step] por cuadro, y los normaliza. */
    private fun fade(w: FloatArray, on: Int, step: Float) {
        var sum = 0f
        for (i in w.indices) {
            w[i] = MathUtils.clamp(w[i] + if (i == on) step else -step, 0f, 1f)
            sum += w[i]
        }
        if (sum > 1e-4f) for (i in w.indices) w[i] /= sum
    }

    private fun damp(rate: Float, dt: Float) = 1f - exp(-rate * dt)

    /** Fase del paso a partir de la velocidad real: cadencia humana y la zancada justa para que el pie no patine. */
    private fun march(dt: Float, p: Player, cut: Boolean) {
        val speed = p.speed
        if (speed > 0.15f) {
            // Rumbo respecto al frente; de espaldas se camina con el ciclo al revés.
            var angle = atan2(-p.vel.dot(p.right), p.vel.dot(p.forward))
            backwards = abs(angle) > if (backwards) 1.75f else 2.05f
            if (backwards) angle += if (angle > 0f) -MathUtils.PI else MathUtils.PI
            course += (angle - course) * if (cut) 1f else damp(14f, dt)
        } else course -= course * damp(8f, dt)
        var cadence = 0f
        var native = 0f
        var sum = 0f
        for (clip in GAITS) {
            val w = clipWeights[clip.ordinal]
            if (w <= 0f) continue
            val gait = moves.gait(clip) ?: continue
            val beat = when (clip) {
                // En guardia los pasos son cortos y rápidos, sin despegar apenas los pies.
                BakedClip.WALK -> MathUtils.clamp(speed / gait.stride, 0.55f, 1.30f + 0.9f * brace)
                BakedClip.JOG -> MathUtils.clamp(1.22f + 0.13f * (speed - Player.JOG_SPEED), 1.0f, 1.45f)
                else -> MathUtils.clamp(1.42f + 0.12f * (speed - Player.MAX_SPEED), 1.3f, 1.6f)
            }
            cadence += w * beat
            native += w * gait.stride * beat * gait.duty / gait.played(clip == BakedClip.JOG)
            sum += w
        }
        if (sum < 1e-3f) return
        stride = MathUtils.clamp(speed * sum / max(native, 0.05f), 0f, 1.25f)
        phase += dt * cadence / sum * if (backwards) -1f else 1f
        phase -= MathUtils.floor(phase)
    }

    /** Elige el clip de base y mezcla todos los que aún pesan. */
    private fun play(dt: Float, session: GameSession, p: Player, cut: Boolean) {
        var top = BakedClip.IDLE
        for (clip in CLIPS) if (clipWeights[clip.ordinal] > clipWeights[top.ordinal]) top = clip
        val speed = p.speed
        val next = when {
            state == AnimState.CELEBRATE && speed < 0.4f && session.celebration.cheerOf(p) == Cheer.CHEER -> BakedClip.CHEER
            state == AnimState.CELEBRATE && speed < 0.4f && session.celebration.cheerOf(p) == Cheer.ROAR -> BakedClip.ROAR
            !p.grounded -> BakedClip.JUMP
            speed < (if (top.gait) 0.22f else 0.38f) -> BakedClip.IDLE
            state == AnimState.DEFENSE_STANCE || state == AnimState.CLOSEOUT_HAND_UP || state == AnimState.POST_UP_BACKDOWN || state == AnimState.BOX_OUT_SEAL ||
                speed < (if (top == BakedClip.WALK) 1.65f else 1.40f) -> BakedClip.WALK
            speed < (if (top == BakedClip.SPRINT) 3.15f else 3.55f) -> BakedClip.JOG
            else -> BakedClip.SPRINT
        }
        if (clipWeights[next.ordinal] <= 0f) clipTimes[next.ordinal] = 0f
        fade(clipWeights, next.ordinal, if (cut) 1f else dt / FADE)
        gaitMix = 0f
        // Un hueso que el clip no toca se queda en reposo, no donde lo dejó el cuadro anterior.
        for (i in nodes.indices) {
            val node = nodes[i]
            node.isAnimated = false
            node.calculateLocalTransform()
        }
        mixer.open()
        var total = 0f
        for (clip in CLIPS) {
            val w = clipWeights[clip.ordinal]
            if (w <= 0f) continue
            total += w
            val gait = moves.gait(clip)
            val animation = clips[clip.ordinal]
            val time = if (gait != null) {
                gaitMix += w
                gait.time(phase, gait.played(clip == BakedClip.JOG))
            } else {
                clipTimes[clip.ordinal] += dt * if (clip == BakedClip.ROAR) 1.15f else 1f
                clipTimes[clip.ordinal] % animation.duration
            }
            mixer.add(animation, time, w / total)
        }
        mixer.close()
        for (i in nodes.indices) nodes[i].localTransform.getRotation(local[i], true)
        bones[Bone.PELVIS].localTransform.getTranslation(pelvis).mul(base)
    }

    /** Altura de cadera, inclinación y giro de tronco que pide la mezcla de estados. */
    private fun carriage(dt: Float, p: Player, session: GameSession, cut: Boolean) {
        var low = 0f
        var tilt = 0f
        var turn = 0f
        var side = 0f
        val right = if (p.handSide > 0f) -1f else 1f
        for (s in STATES) {
            val w = weights[s.ordinal]
            if (w <= 0f) continue
            when (s) {
                AnimState.DEFENSE_STANCE -> { low += w * STANCE_DROP; tilt += w * STANCE_TILT }
                AnimState.DRIBBLE -> {
                    val under = p.input.body || p.shield || session.handler.style.height < 0.7f
                    low += w * if (under) 0.14f else 0.05f * (1f - 0.5f * gaitMix)
                    tilt += w * if (under) 0.44f else MathUtils.lerp(0.42f, 0.20f, gaitMix)
                    // El hombro libre por delante cuando protege.
                    turn += w * if (p.shield || p.input.body) 0.30f * right else 0.06f * right
                }
                AnimState.FINTA_CROSSOVER -> {
                    // Dos tiempos: hombros y cadera hacia el lado falso y, en el quiebre, hacia el real.
                    val way = if (p.move == Move.JAB) p.jabSide else p.burst.dot(p.right)
                    val u = if (p.move == Move.JAB) 0.2f else MathUtils.clamp((p.feint - Dribble.LOAD) / 0.22f, 0f, 1f)
                    val k = if (p.move == Move.JAB) 0.32f * way else 0.34f * MathUtils.lerp(way, -way, u * u * (3f - 2f * u))
                    turn += w * if (p.move == Move.HESI) 0f else k
                    low += w * if (p.move == Move.HESI) 0.04f else 0.16f
                    tilt += w * if (p.move == Move.HESI) 0.02f else 0.40f
                }
                AnimState.DUNK_360_SPIN -> tilt += w * if (session.hasBall(p)) 0.10f - 0.14f * ease((rising(p) - 0.55f) / 0.4f) else 0.20f
                AnimState.DUNK_WINDMILL_EXTREME -> {
                    // Se arquea mientras el balón pasa por detrás y se pliega al rematar.
                    val u = rising(p)
                    tilt += w * if (session.hasBall(p)) 0.12f - 0.28f * sin(MathUtils.PI * u) else 0.24f
                    turn += w * -0.40f * right * sin(MathUtils.PI * u)
                }
                AnimState.DUNK_POSTERIZER -> {
                    val k = ease((rising(p) - 0.60f) / 0.35f)
                    tilt += w * if (session.hasBall(p)) MathUtils.lerp(-0.14f, 0.10f, k) else 0.28f
                    turn += w * -0.42f * right * (1f - k)
                }
                AnimState.LAYUP_JELLY_360 -> { tilt += w * 0.04f; turn += w * -0.20f * right; side += w * 0.08f * right }
                AnimState.SHAMMGOD_BREAK -> {
                    // Se vuelca entero sobre el balón que ofrece y sale disparado al otro lado.
                    val way = p.burst.dot(p.right)
                    val u = ease((p.feint - 0.46f) / 0.20f)
                    val k = MathUtils.lerp(way, -way, u)
                    low += w * 0.24f
                    tilt += w * 0.38f
                    turn += w * 0.44f * k
                    side += w * 0.20f * k
                }
                AnimState.BLOCK_CHASEDOWN_PIN -> if (p.grounded) low += w * 0.14f else tilt += w * 0.22f
                AnimState.STEPBACK_FADE_SIGNATURE -> if (p.grounded) low += w * 0.05f else tilt -= w * 0.15f
                AnimState.JUMP_SHOT -> if (p.grounded) {
                    low += w * 0.13f * min(p.moveTime / 0.12f, 1f)
                    tilt += w * 0.08f
                } else tilt -= w * 0.03f
                AnimState.LAYUP -> { tilt += w * 0.05f; turn += w * -0.14f * right }
                AnimState.DUNK -> tilt += w * if (session.hasBall(p)) -0.05f else 0.20f
                AnimState.PASS -> { low += w * 0.05f; tilt += w * 0.14f }
                AnimState.CATCH -> { low += w * 0.05f; tilt += w * 0.22f }
                AnimState.BLOCK_JUMP -> if (p.grounded) low += w * 0.14f
                AnimState.STEAL_LUNGE -> {
                    low += w * 0.15f
                    tilt += w * 0.26f
                    turn += w * 0.22f * if (session.steals.armOf(p) > 0f) 1f else -1f
                }
                AnimState.SCREEN_SET -> { low += w * 0.13f; tilt += w * 0.02f }
                AnimState.POST_UP_BACKDOWN -> {
                    // Se apoya en el defensor: el hombro que empuja, atrás.
                    low += w * 0.20f
                    tilt += w * 0.17f
                    turn += w * 0.26f * right
                }
                AnimState.PIVOT_DEAD_DRIBBLE -> { low += w * 0.13f; tilt += w * 0.20f }
                AnimState.BOX_OUT_SEAL -> { low += w * 0.21f; tilt += w * 0.12f }
                AnimState.CLOSEOUT_HAND_UP -> { low += w * 0.09f; tilt -= w * 0.02f }
                AnimState.GATHER_EURO_STEP -> {
                    // Se vence hacia el paso que está dando: primero al lado falso, luego al bueno.
                    val u = MathUtils.clamp(p.moveTime / GameSession.TAP_TIME, 0f, 1f)
                    val way = p.euroSide * if (p.move == Move.LAYUP || u > 0.36f) 1f else -1f
                    low += w * if (p.grounded) 0.09f else 0f
                    tilt += w * 0.12f
                    turn += w * 0.16f * way
                    side += w * 0.15f * way
                }
                AnimState.REBOUND_CHIN_PROTECT -> { low += w * 0.17f; tilt += w * 0.13f }
                AnimState.CHECK_BALL_TOSS -> { low += w * 0.03f; tilt += w * 0.06f }
                AnimState.SPRINT -> tilt += w * 0.06f
                // Triple amenaza: con el balón agarrado se vence sobre él.
                AnimState.IDLE -> if (session.hasBall(p)) { low += w * 0.04f; tilt += w * 0.50f }
                AnimState.JOG, AnimState.CELEBRATE -> Unit
            }
        }
        // Caída controlada: las rodillas se comen el golpe.
        if (airborne && p.grounded) landing = LANDING
        airborne = !p.grounded
        landing = max(0f, landing - dt)
        low += 0.12f * sin(MathUtils.PI * landing / LANDING)
        if (!p.grounded) low = 0f
        // Un choque de cuerpos se acusa con el tronco.
        if (p.bumped > 0f) tilt -= 0.16f * (p.bumpX * -p.forward.x + p.bumpZ * -p.forward.z) * sin(MathUtils.PI * MathUtils.clamp(p.bumped / 0.28f, 0f, 1f))
        val k = if (cut) 1f else damp(20f, dt)
        drop += (low - drop) * k
        lean += (tilt - lean) * k
        twist += (turn - twist) * k
        roll += (side - roll) * k

        // La mirada sigue al balón, o al aro si lo tiene él.
        a.set(if (session.hasBall(p)) b.set(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z) else b.set(held)).mul(rootInverse).sub(0f, HEAD_HEIGHT, 0f)
        val flat = sqrt(a.x * a.x + a.z * a.z)
        val yaw = if (state == AnimState.CELEBRATE || flat < 0.3f) 0f else atan2(a.x, a.z)
        val wanted = if (abs(yaw) > 2.2f) 0f else MathUtils.clamp(yaw, -LOOK_YAW, LOOK_YAW)
        val pitch = if (state == AnimState.CELEBRATE) 0f else MathUtils.clamp(-atan2(a.y, max(flat, 0.5f)), -LOOK_PITCH, LOOK_PITCH)
        val g = if (cut) 1f else damp(9f, dt)
        lookYaw += (wanted - lookYaw) * g
        lookPitch += (pitch - lookPitch) * g
    }

    /** Cadera, columna y cabeza; de paso, toda la jerarquía con lo que trae el clip. */
    private fun torso() {
        val hips = MathUtils.clamp(course * HIP_FOLLOW, -MAX_HIP_TURN, MAX_HIP_TURN) * gaitMix
        val p = index[Bone.PELVIS.ordinal]
        pelvis.x = MathUtils.clamp(pelvis.x, -MAX_SWAY, MAX_SWAY)
        pelvis.z = MathUtils.clamp(pelvis.z, -MAX_SWAY, MAX_SWAY) - 0.45f * drop
        // Con la zancada recogida la cadera no se hunde como en la del clip.
        sink = (ankleRest + legLength - hipRise - pelvis.y) * MathUtils.clamp(1f - stride, 0f, 0.8f) * gaitMix
        if (sink < 0f || !grounded) sink = 0f
        pelvis.y += rise - drop / scale + sink
        for (i in nodes.indices) {
            val up = parents[i]
            if (up < 0) {
                pose[i].set(local[i])
                nodes[i].localTransform.getTranslation(at[i])
                continue
            }
            pose[i].set(pose[up]).mul(local[i])
            if (i == p) {
                pose[i].mulLeft(q.setFromAxisRad(Vector3.Y, hips + 0.5f * twist)).nor()
                at[i].set(pelvis)
                continue
            }
            val share = torsoShare[i]
            if (share > 0f) {
                // El tronco deshace el rumbo de la cadera: el pecho mira siempre al frente del jugador.
                pose[i].mulLeft(q.setFromAxisRad(Vector3.Y, (0.5f * twist - hips) * share))
                pose[i].mulLeft(q.setFromAxisRad(Vector3.X, lean * share))
                // Vencerse a la izquierda del jugador, que en el modelo es +X.
                pose[i].mulLeft(q.setFromAxisRad(Vector3.Z, -roll * share)).nor()
            }
            val look = headShare[i]
            if (look > 0f) {
                pose[i].mulLeft(q.setFromAxisRad(Vector3.Y, (lookYaw - twist) * look))
                pose[i].mulLeft(q.setFromAxisRad(Vector3.X, (lookPitch - lean * 0.8f) * look)).nor()
            }
            at[i].set(offsets[i]).mul(pose[up]).add(at[up])
        }
    }

    // ---------------------------------------------------------------- piernas

    /** Tobillo del clip llevado al rumbo y a la zancada reales, con los pies nunca cruzados, y clavado si apoya. */
    private fun leg(dt: Float, side: Int, p: Player, cut: Boolean) {
        val foot = index[Bone.FEET[side].ordinal]
        val out = if (side == 0) 1f else -1f
        // Posición del pie en el clip, sin el hundimiento de cadera ni el giro que le hemos añadido.
        goal.set(at[foot]).sub(pelvis)
        val hips = MathUtils.clamp(course * HIP_FOLLOW, -MAX_HIP_TURN, MAX_HIP_TURN) * gaitMix + 0.5f * twist
        goal.rotateRad(Vector3.Y, -hips).add(pelvis)
        goal.y -= rise - drop / scale + sink
        goal.z += 0.45f * drop
        val swing = goal.z
        val lateral = goal.x
        val stance = brace
        val wide = max(max(abs(lateral), hipHalf * 0.9f), hipHalf + (0.18f * stance + 0.35f * drop) / scale)
        if (gaitMix > 0f) {
            val x = wide * out + swing * stride * sin(course)
            val z = swing * stride * cos(course)
            goal.x += (x - goal.x) * gaitMix
            goal.z += (z - goal.z) * gaitMix
            val lift = goal.y - ankleRest
            if (lift > 0f) goal.y -= lift * gaitMix * (1f - min(stride, 1f)) * 0.6f + lift * gaitMix * stance * 0.45f
        }
        goal.x += (max(goal.x * out, wide) * out - goal.x) * (1f - gaitMix) * (if (p.grounded) 1f else 0f)
        // Las rodillas no se cruzan aunque el paso sea lateral.
        if (goal.x * out < FEET_GAP) goal.x = FEET_GAP * out
        if (!p.grounded) {
            val lead = (side == 0) == (p.handSide > 0f)
            // Entrada a canasta: sube la rodilla contraria a la mano.
            if (lead) kick(AnimState.LAYUP, 0.24f, 0.20f)
            // Mates: las rodillas recogidas al girar, de zancada en el molino y por delante en el póster.
            kick(AnimState.DUNK_360_SPIN, if (lead) 0.24f else 0.16f, if (lead) 0.06f else -0.12f)
            kick(AnimState.DUNK_WINDMILL_EXTREME, if (lead) 0.28f else 0.08f, if (lead) 0.16f else -0.18f)
            kick(AnimState.DUNK_POSTERIZER, if (lead) 0.34f else 0.05f, if (lead) 0.24f else -0.16f)
            kick(AnimState.LAYUP_JELLY_360, if (lead) 0.24f else 0.10f, if (lead) 0.18f else -0.10f)
            kick(AnimState.BLOCK_CHASEDOWN_PIN, if (lead) 0.10f else 0.05f, if (lead) 0.08f else -0.24f)
            kick(AnimState.STEPBACK_FADE_SIGNATURE, if (lead) 0.02f else 0f, if (lead) 0.20f else 0.04f)
            goal.y += rise
        }
        plant(dt, side, p, cut)
        val pin = weights[AnimState.PIVOT_DEAD_DRIBBLE.ordinal]
        if (pin > 0f && p.pivotSide != 0f && (p.pivotSide > 0f) == (side == 1)) {
            // El pie pivote no se levanta ni se arrastra: gira sobre su sitio.
            a.set(p.pivotFoot).mul(rootInverse)
            goal.x += (a.x - goal.x) * pin
            goal.z += (a.z - goal.z) * pin
            goal.y += (ankleRest - goal.y) * pin
        }
        val turn = q2.setFromAxisRad(Vector3.Y, course * 0.35f * gaitMix - hips * 0.5f + out * 0.18f * stance)
        pose[foot].mulLeft(turn).nor()
        // Ni la bola del pie ni el talón pasan del asfalto.
        q.set(pose[foot]).mul(q2.set(fit[Bone.FEET[side].ordinal]).conjugate())
        var under = 0f
        for (pad in pads[side]) under = max(under, -(b.set(pad).mul(q).add(goal).y + body.transform.`val`[13] / scale))
        goal.y += under
        hinge.set(out * (0.12f + 0.25f * stance), 0f, 1f).rotateRad(Vector3.Y, hips * 0.6f)
        bend(Bone.THIGHS[side], Bone.SHINS[side], Bone.FEET[side], goal, hinge, 1f, 1f)
    }

    /** En el aire, lleva el pie de este lado [up] metros arriba y [ahead] adelante según pese el estado [s]. */
    private fun kick(s: AnimState, up: Float, ahead: Float) {
        val w = weights[s.ordinal]
        goal.y += up * w
        goal.z += ahead * w
    }

    /** Clava en el suelo el pie que apoya aunque el jugador gire o derrape; al despegar vuelve suave al clip. */
    private fun plant(dt: Float, side: Int, p: Player, cut: Boolean) {
        val slip = slips[side]
        if (cut) slip.setZero()
        val u = phase + if (side == 0) 0f else 0.5f
        val beat = u - MathUtils.floor(u)
        val down = !cut && p.grounded && (gaitMix < 0.5f || beat < STANCE_SHARE)
        if (!down || slip.len2() < 0.0004f) spent[side] = false
        if (!down || spent[side]) {
            planted[side] = false
            slip.scl(1f - damp(if (p.grounded) 16f else 30f, dt))
            // Un paso corto levantando el pie, no un arrastre.
            if (p.grounded) goal.y += slip.len() * STEP_LIFT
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
        if (slip.len2() > 1e-8f) goal.add(a.set(slip).rot(rootInverse))
    }

    // ---------------------------------------------------------------- brazos

    /** Suma al brazo [side] una muñeca en [to] (metros desde los pies del jugador), con los dedos hacia [tips] y el dorso hacia [out]. */
    private fun ask(side: Int, w: Float, to: Vector3, tips: Vector3, out: Vector3) {
        if (armWant[side] <= 0f) {
            sumWrist[side].setZero()
            sumFingers[side].setZero()
            sumBack[side].setZero()
        }
        armWant[side] += w
        sumWrist[side].mulAdd(to, w)
        sumFingers[side].mulAdd(tips, w)
        sumBack[side].mulAdd(out, w)
    }

    private val to = Vector3()
    private val tips = Vector3()
    private val dorsal = Vector3()

    /** Muñeca en un punto del cuerpo: metros a su lado, de altura y por delante. */
    private fun pointAt(side: Int, w: Float, aside: Float, height: Float, ahead: Float) {
        val out = if (side == 0) 1f else -1f
        to.set(out * aside / (scale * width), (height - drop) / scale + rise, ahead / scale)
        ask(side, w, to, tips, dorsal)
    }

    /** Muñeca que deja el centro del balón [on] justo en la palma con la orientación de [tips] y [dorsal]. */
    private fun gripAt(side: Int, w: Float, on: Vector3) {
        tips.nor()
        dorsal.mulAdd(tips, -dorsal.dot(tips)).nor()
        to.set(on).mulAdd(tips, -palmReach).mulAdd(dorsal, palmDepth)
        ask(side, w, to, tips, dorsal)
    }

    /** Lo que cada estado pide a los brazos. Lo que no pide, lo pone el clip del modelo. */
    private fun reachFor(s: AnimState, w: Float, session: GameSession, p: Player) {
        val has = session.hasBall(p)
        val holding = has && session.handler.state == BallState.HELD
        val main = if (p.handSide > 0f) 1 else 0
        when (s) {
            AnimState.IDLE, AnimState.JOG, AnimState.SPRINT -> if (holding) bothHands(w) else if (calling > 0.01f) {
                // Abierto: una mano arriba, a la vista del que lleva el balón.
                // Sube por delante del cuerpo, de la cadera a la cabeza, no en cruz.
                val lift = ease(calling)
                tips.set(0f, MathUtils.lerp(-0.2f, 0.96f, lift), MathUtils.lerp(0.98f, 0.28f, lift))
                dorsal.set(0f, MathUtils.lerp(0.98f, 0.28f, lift), MathUtils.lerp(0.2f, -0.96f, lift))
                pointAt(main, w * min(calling * 4f, 1f), 0.24f, MathUtils.lerp(0.98f, 1.96f, lift), 0.20f + 0.18f * MathUtils.sin(lift * MathUtils.PI))
            }
            AnimState.CATCH -> if (holding) bothHands(w) else for (side in 0..1) {
                // Los brazos salen al encuentro del balón que llega.
                tips.set(0f, 0.75f, 0.65f)
                dorsal.set(0f, 0.6f, -0.8f)
                pointAt(side, w, 0.14f, 1.28f, 0.46f)
            }
            AnimState.DRIBBLE, AnimState.FINTA_CROSSOVER -> if (holding) bothHands(w) else if (has) palmDown(main, w, session)
            AnimState.JUMP_SHOT, AnimState.STEPBACK_FADE_SIGNATURE -> when {
                holding -> {
                    val high = MathUtils.clamp((ball.y * scale - 1.25f) / 0.45f, 0f, 1f)
                    // La que tira entra por detrás y debajo; la guía, por el costado.
                    shooting(main, w, high)
                    beside(1 - main, w)
                }
                else -> {
                    // Muñeca caída tras soltar.
                    tips.set(0f, -0.35f, 0.94f)
                    dorsal.set(0f, 0.94f, 0.35f)
                    pointAt(main, w, 0.13f, 2.06f, 0.34f)
                    dorsal.set(if (main == 1) 1f else -1f, 0f, 0f)
                    if (s == AnimState.STEPBACK_FADE_SIGNATURE) {
                        // La guía se abre y baja: compensa la caída y deja sola a la que ha tirado.
                        tips.set(0f, 0.45f, 0.9f)
                        pointAt(1 - main, w, 0.34f, 1.46f, 0.34f)
                    } else {
                        tips.set(0f, 0.95f, 0.3f)
                        pointAt(1 - main, w, 0.17f, 1.92f, 0.26f)
                    }
                }
            }
            AnimState.DUNK_360_SPIN -> if (holding) {
                val open = ease((rising(p) - 0.50f) / 0.25f)
                if (open < 1f) bothHands(w * (1f - open))
                if (open > 0f) overhand(main, w * open)
            } else slam(main, w)
            AnimState.DUNK_WINDMILL_EXTREME -> {
                if (holding) overhand(main, w) else slam(main, w)
                // El otro brazo equilibra, abierto y bajo.
                tips.set(if (main == 1) 0.7f else -0.7f, -0.2f, 0.7f)
                dorsal.set(0f, 1f, 0.1f)
                pointAt(1 - main, w, 0.46f, 1.12f, 0.16f)
            }
            AnimState.DUNK_POSTERIZER -> {
                if (holding) overhand(main, w) else slam(main, w)
                // Antebrazo libre por delante del pecho: por ahí llega el contacto.
                tips.set(if (main == 1) -0.35f else 0.35f, 0.55f, 0.75f)
                dorsal.set(0f, 0.75f, -0.60f)
                pointAt(1 - main, w, 0.24f, 1.22f, 0.36f)
            }
            AnimState.LAYUP_JELLY_360 -> if (holding) {
                val open = ease((p.airTime - p.optimalAir + 0.22f) / 0.12f)
                if (open < 1f) bothHands(w * (1f - open))
                if (open > 0f) {
                    // Los dedos por debajo: el balón rueda por ellos.
                    tips.set(0f, 0.45f, 0.90f)
                    dorsal.set(0f, -0.90f, 0.45f)
                    gripAt(main, w * open, ball)
                }
            } else {
                // La muñeca acompaña hacia arriba y se queda.
                tips.set(0f, 0.92f, 0.40f)
                dorsal.set(0f, -0.40f, 0.92f)
                pointAt(main, w, 0.18f, 2.14f, 0.36f)
            }
            AnimState.SHAMMGOD_BREAK -> if (holding) bothHands(w) else if (has) {
                palmDown(main, w, session)
                // La libre sale lejos: contrapesa el engaño y mide el tirón.
                tips.set(if (main == 1) 0.8f else -0.8f, -0.1f, 0.6f)
                dorsal.set(0f, 1f, 0.1f)
                pointAt(1 - main, w * 0.9f, 0.44f, 1.02f, 0.18f)
            }
            AnimState.BLOCK_CHASEDOWN_PIN -> if (holding) bothHands(w) else {
                if (s == state && stateClock <= 0f) blockSide = if (ball.x > 0f) 0 else 1
                for (side in 0..1) if (side == blockSide && !p.grounded) {
                    // Brazo entero hacia el balón; ya estampado, la palma sigue contra el cristal.
                    a.set(at[index[Bone.UPPER_ARMS[side].ordinal]])
                    d.set(ball).sub(a)
                    if (d.z < 0.12f || d.len() * scale > 1.15f) d.set(0f, 0.72f, 0.60f)
                    d.nor()
                    tips.set(d.x * 0.5f, d.y, d.z).nor()
                    dorsal.set(0f, d.z, -d.y)
                    to.set(a).mulAdd(d, ARM_LENGTH / scale)
                    ask(side, w, to, tips, dorsal)
                } else {
                    tips.set(0f, 0.2f, 0.95f)
                    dorsal.set(0f, 0.95f, -0.2f)
                    pointAt(side, w, 0.36f, if (p.grounded) 1.05f else 1.12f, if (p.grounded) 0.24f else -0.06f)
                }
            }
            AnimState.LAYUP -> if (holding) {
                if (p.move == Move.CLUTCH && p.airTime < p.optimalAir - 0.17f) bothHands(w) else {
                    // Bandeja: palma debajo del balón, brazo estirado hacia el aro.
                    tips.set(0f, 0.35f, 0.94f)
                    dorsal.set(0f, -0.94f, 0.35f)
                    gripAt(main, w, ball)
                }
            } else {
                tips.set(0f, 0.6f, 0.8f)
                dorsal.set(0f, -0.8f, 0.6f)
                pointAt(main, w * 0.9f, 0.14f, 2.10f, 0.38f)
            }
            AnimState.DUNK -> if (holding) {
                // Brazo arriba extendido con el balón por delante de la palma.
                tips.set(0f, 0.86f, 0.5f)
                dorsal.set(0f, 0.5f, -0.86f)
                gripAt(main, w, ball)
            } else slam(main, w)
            AnimState.PASS -> if (holding) bothHands(w) else for (side in 0..1) {
                // Empuje con las dos manos hacia el compañero: al pecho o al suelo.
                tips.set(0f, if (lowPass) -0.5f else 0.15f, 1f)
                dorsal.set(if (side == 0) -0.5f else 0.5f, 0.85f, 0f)
                pointAt(side, w, 0.11f, if (lowPass) 1.00f else 1.32f, 0.58f)
            }
            AnimState.DEFENSE_STANCE -> for (side in 0..1) {
                // Guardia abierta: brazos caídos hacia fuera, codos sueltos y palmas al frente, una mano un poco más alta.
                val out = if (side == 0) 1f else -1f
                tips.set(out * 0.35f, -0.35f, 0.87f)
                dorsal.set(out * 0.45f, 0.80f, 0.14f)
                pointAt(side, w, 0.47f, if (side == 0) 0.64f else 0.74f, 0.38f)
            }
            // Lo cazó en pleno salto: baja con él entre las manos.
            AnimState.BLOCK_JUMP -> if (holding) bothHands(w) else {
                val loose = session.handler.state == BallState.LOOSE && !session.shotLive || p.move == Move.OOP
                if (stateClock <= 0f) blockSide = if (ball.x > 0f) 0 else 1
                for (side in 0..1) {
                    val up = side == blockSide || loose
                    tips.set(0f, 0.97f, 0.2f)
                    dorsal.set(0f, 0.2f, -0.97f)
                    if (p.grounded) pointAt(side, w, 0.26f, 1.05f, 0.24f)
                    else if (up) pointAt(side, w, 0.17f, 2.12f, 0.28f)
                    else pointAt(side, w, 0.32f, 1.35f, 0.30f)
                }
            }
            AnimState.STEAL_LUNGE -> if (p.move == Move.STEAL) {
                val side = if (session.steals.armOf(p) > 0f) 1 else 0
                session.steals.palm(p, d).mul(rootInverse)
                tips.set(d.x * 0.5f, -0.25f, 1f).nor()
                dorsal.set(0f, 0.97f, 0.25f)
                to.set(d).mulAdd(tips, -palmReach)
                ask(side, w, to, tips, dorsal)
                tips.set(0f, 0.6f, 0.8f)
                dorsal.set(0f, 0.8f, -0.6f)
                pointAt(1 - side, w, 0.34f, 1.08f, 0.26f)
            } else for (side in 0..1) {
                tips.set(if (side == 0) -0.3f else 0.3f, 0f, 1f)
                dorsal.set(if (side == 0) 0.7f else -0.7f, 0.7f, 0f)
                pointAt(side, w, 0.24f, 1.22f, 0.50f)
            }
            AnimState.SCREEN_SET -> for (side in 0..1) {
                // Antebrazos cruzados contra el pecho, cada puño en el hombro contrario.
                val out = if (side == 0) 1f else -1f
                tips.set(-out * 0.80f, 0.55f, 0.10f)
                dorsal.set(0f, 0.15f, 1f)
                pointAt(side, w, -0.07f, if (side == 0) 1.20f else 1.29f, if (side == 0) 0.25f else 0.31f)
            }
            AnimState.POST_UP_BACKDOWN -> {
                if (has && !holding) palmDown(main, w, session) else if (holding) beside(main, w)
                // La libre, abierta, mide al defensor y pide sitio.
                val out = if (main == 1) 1f else -1f
                tips.set(out, 0.35f, 0.1f)
                dorsal.set(0f, 0.5f, 0.85f)
                pointAt(1 - main, w, 0.60f, 1.10f, 0.02f)
            }
            AnimState.PIVOT_DEAD_DRIBBLE, AnimState.GATHER_EURO_STEP, AnimState.REBOUND_CHIN_PROTECT -> if (holding) bothHands(w)
            AnimState.BOX_OUT_SEAL -> for (side in 0..1) {
                val out = if (side == 0) 1f else -1f
                tips.set(-out * 0.25f, 0.85f, 0.45f)
                dorsal.set(0f, 0.4f, -0.9f)
                pointAt(side, w, 0.36f, 1.36f, 0.24f)
            }
            AnimState.CLOSEOUT_HAND_UP -> {
                if (s == state && stateClock <= 0f) blockSide = if (ball.x > 0f) 0 else 1
                for (side in 0..1) if (side == blockSide) {
                    tips.set(0f, 0.98f, 0.15f)
                    dorsal.set(0f, 0.15f, -0.98f)
                    // El brazo sube a la vez que se planta, no de un tirón.
                    pointAt(side, w, 0.17f, MathUtils.lerp(1.15f, 2.10f, MathUtils.clamp((p.closeout - 0.2f) / 0.7f, 0f, 1f)), 0.24f)
                } else {
                    tips.set(0f, 0.55f, 0.80f)
                    dorsal.set(0f, 0.7f, -0.7f)
                    pointAt(side, w, 0.40f, 1.12f, 0.30f)
                }
            }
            AnimState.CHECK_BALL_TOSS -> if (holding) bothHands(w) else for (side in 0..1) {
                if (sinceRelease < PASS_TIME * 0.6f) {
                    tips.set(0f, 0.15f, 1f)
                    dorsal.set(if (side == 0) -0.5f else 0.5f, 0.85f, 0f)
                    pointAt(side, w, 0.11f, 1.26f, 0.54f)
                } else {
                    tips.set(0f, 0.75f, 0.65f)
                    dorsal.set(0f, 0.6f, -0.8f)
                    pointAt(side, w, 0.14f, 1.24f, 0.46f)
                }
            }
            AnimState.CELEBRATE -> party(w, session, p)
        }
    }

    /** Golpe hacia abajo: de lo alto del aro al pecho. */
    private fun slam(side: Int, w: Float) {
        val k = MathUtils.clamp(sinceRelease / 0.16f, 0f, 1f)
        tips.set(0f, -0.2f - 0.4f * k, 0.95f)
        dorsal.set(0f, 0.95f, 0.2f)
        pointAt(side, w, 0.12f, 2.06f - 0.62f * k, 0.44f)
    }

    /** Balón en una mano a cualquier altura del círculo: los dedos hacia fuera desde el hombro y la palma hacia donde va. */
    private fun overhand(side: Int, w: Float) {
        d.set(ball).sub(at[index[Bone.UPPER_ARMS[side].ordinal]])
        tips.set(d.x * 0.35f, d.y, d.z)
        if (tips.len2() < 1e-4f) tips.set(0f, 1f, 0f) else tips.nor()
        dorsal.set(0f, tips.z, -tips.y)
        gripAt(side, w, ball)
    }

    /** Los brazos de cada festejo; los que no piden nada los lleva el clip. */
    private fun party(w: Float, session: GameSession, p: Player) {
        when (session.celebration.cheerOf(p)) {
            Cheer.CHEER, Cheer.ROAR -> Unit
            Cheer.THREE_FINGERS -> {
                tips.set(-0.12f, 1f, 0.05f)
                dorsal.set(0f, 0.05f, -1f)
                pointAt(1, w, 0.26f, 2.02f, 0.14f)
            }
            Cheer.CHEST_POUND -> {
                // Dos golpes secos del puño contra el pecho.
                val beat = abs(sin(session.celebration.time * 9.5f))
                tips.set(0.85f, 0.35f, 0.05f)
                dorsal.set(0f, 0.10f, 1f)
                pointAt(1, w, 0.04f, 1.27f, 0.23f + 0.15f * beat)
            }
            Cheer.HIGH_FIVE -> {
                val near = ease((1.55f - session.celebration.duoGap) / 0.45f)
                tips.set(0f, 0.97f, 0.22f)
                dorsal.set(0f, 0.22f, -0.97f)
                pointAt(1, w, MathUtils.lerp(0.26f, 0.05f, near), MathUtils.lerp(1.62f, 1.84f, near), MathUtils.lerp(0.18f, 0.42f, near))
            }
            Cheer.CHEST_BUMP -> for (side in 0..1) {
                tips.set(if (side == 0) 0.45f else -0.45f, -0.35f, 0.75f)
                dorsal.set(0f, 0.9f, 0.4f)
                pointAt(side, w, 0.44f, 1.02f, 0.04f)
            }
        }
    }

    /** Dedos que se cierran por encima de lo que trae el clip, en los nudillos de cada mano, 0..1. */
    private val curls = Array(2) { FloatArray(FINGER_NAMES.size) }

    private fun clench(dt: Float, session: GameSession, p: Player, cut: Boolean) {
        val cheer = if (state == AnimState.CELEBRATE) session.celebration.cheerOf(p) else Cheer.CHEER
        for (side in 0..1) for (k in FINGER_NAMES.indices) {
            val closed = side == 1 && (cheer == Cheer.CHEST_POUND || cheer == Cheer.THREE_FINGERS && k < 2)
            val c = curls[side][k]
            curls[side][k] = if (cut) 0f else c + ((if (closed) 1f else 0f) - c) * damp(16f, dt)
        }
    }

    /** Balón agarrado entre las dos palmas. */
    private fun bothHands(w: Float) = repeat(2) { beside(it, w) }

    private fun beside(side: Int, w: Float) {
        val out = if (side == 0) 1f else -1f
        tips.set(0f, 0.55f, 0.84f)
        dorsal.set(out, -0.25f, -0.35f)
        gripAt(side, w, ball)
    }

    /** Mano de tiro: del costado del balón a debajo y detrás según sube. */
    private fun shooting(side: Int, w: Float, high: Float) {
        val out = if (side == 0) 1f else -1f
        tips.set(0f, MathUtils.lerp(0.55f, 0.80f, high), MathUtils.lerp(0.84f, -0.10f, high))
        dorsal.set(out * MathUtils.lerp(1f, 0.15f, high), MathUtils.lerp(-0.25f, -0.35f, high), MathUtils.lerp(-0.35f, -0.94f, high))
        gripAt(side, w, ball)
    }

    /**
     * Brazo que bota: la palma, hacia abajo, va a la altura real del balón físico. Lo recibe arriba, lo empuja y, cuando cae
     * más allá de lo que alcanza, lo espera.
     */
    private fun palmDown(side: Int, w: Float, session: GameSession) {
        val rest = (session.handler.style.height - if (state == AnimState.FINTA_CROSSOVER || state == AnimState.SHAMMGOD_BREAK) 0.26f else 0.10f) / scale
        d.set(ball)
        if (session.handler.state == BallState.BOUNCE) d.y = max(d.y, rest)
        // Dentro de lo que da el brazo desde su hombro.
        a.set(at[index[Bone.UPPER_ARMS[side].ordinal]])
        val x = d.x - a.x
        val z = d.z - a.z
        val far = sqrt(x * x + z * z)
        if (far > DRIBBLE_REACH) {
            d.x = a.x + x / far * DRIBBLE_REACH
            d.z = a.z + z / far * DRIBBLE_REACH
        }
        tips.set(MathUtils.clamp(d.x - a.x, -0.4f, 0.4f), -0.25f, 1f)
        dorsal.set(0f, 1f, 0.25f)
        gripAt(side, w, d)
    }

    /** Lleva el brazo [side] a lo que pide la mezcla, por encima de lo que traiga el clip. */
    private fun arm(dt: Float, side: Int, cut: Boolean) {
        val want = armWant[side]
        if (want > 0f) {
            sumWrist[side].scl(1f / want)
            sumFingers[side].nor()
            sumBack[side].nor()
            if (cut || armWeight[side] < 0.01f) {
                wrist[side].set(sumWrist[side])
                fingers[side].set(sumFingers[side])
                back[side].set(sumBack[side])
            } else {
                // La muñeca se mueve deprisa, pero se mueve: nunca aparece en otro sitio.
                a.set(sumWrist[side]).sub(wrist[side]).limit(WRIST_SPEED / scale * dt)
                wrist[side].add(a)
                val k = damp(30f, dt)
                fingers[side].lerp(sumFingers[side], k).nor()
                back[side].lerp(sumBack[side], k).nor()
            }
        }
        val step = dt / FADE
        armWeight[side] = if (cut) min(want, 1f) else MathUtils.clamp(min(want, 1f), armWeight[side] - step * LET_GO, armWeight[side] + step)
        val w = armWeight[side]
        if (w < 0.004f) {
            elbows[side].setZero()
            return
        }
        val i = index[Bone.UPPER_ARMS[side].ordinal]
        val out = if (side == 0) 1f else -1f
        dir.set(wrist[side]).sub(at[i]).nor()
        // Codo abajo y atrás; con el brazo en alto, hacia fuera y adelante.
        val up = MathUtils.clamp(dir.y * 1.4f, 0f, 1f)
        hinge.set(out * MathUtils.lerp(0.45f, 0.75f, up), MathUtils.lerp(-0.85f, -0.25f, up), MathUtils.lerp(-0.45f, 0.55f, up))
        // Codos fuera, a la altura del hombro, para proteger o sellar.
        if (flare > 0f) hinge.lerp(goalFront.set(out, 0.05f, 0.05f), flare)
        hinge.mulAdd(dir, -hinge.dot(dir)).nor()
        val last = elbows[side]
        if (!cut && !last.isZero) {
            // El codo gira alrededor del brazo a velocidad humana, no salta al otro lado.
            last.mulAdd(dir, -last.dot(dir))
            if (last.len2() > 0.04f) {
                last.nor()
                val swing = MathUtils.atan2(a.set(last).crs(hinge).dot(dir), last.dot(hinge))
                val most = ELBOW_RATE * dt
                if (abs(swing) > most) hinge.set(last).rotateRad(dir, if (swing > 0f) most else -most)
            }
        }
        last.set(hinge)
        bend(Bone.UPPER_ARMS[side], Bone.FOREARMS[side], Bone.HANDS[side], wrist[side], hinge, -1f, w)
        // La mano, sin doblar la muñeca más de lo que da.
        val hand = index[Bone.HANDS[side].ordinal]
        val lower = index[Bone.FOREARMS[side].ordinal]
        d.set(at[hand]).sub(at[lower]).nor()
        val angle = MathUtils.acos(MathUtils.clamp(d.dot(fingers[side]), -1f, 1f))
        goal.set(fingers[side])
        if (angle > MAX_WRIST) goal.lerp(d, 1f - MAX_WRIST / angle).nor()
        frame(goal, back[side], q).mul(fit[Bone.HANDS[side].ordinal])
        pose[hand].set(q2.set(pose[lower]).mul(local[hand])).slerp(q, w).nor()
    }

    /**
     * IK de dos huesos hacia [target] con la articulación en el plano de [toward] y flexión entre 0 y [MAX_FLEX] grados.
     * [front]: +1 si el frente del hueso mira hacia la articulación (rodilla), -1 si le da la espalda (codo).
     */
    private fun bend(upper: Bone, lower: Bone, end: Bone, target: Vector3, toward: Vector3, front: Float, w: Float) {
        val i = index[upper.ordinal]
        val j = index[lower.ordinal]
        val k = index[end.ordinal]
        val l1 = at[i].dst(at[j])
        val l2 = at[j].dst(at[k])
        dir.set(target).sub(at[i])
        val raw = dir.len()
        if (raw < 1e-4f) return
        dir.scl(1f / raw)
        val length = MathUtils.clamp(raw, sqrt(l1 * l1 + l2 * l2 + 2f * l1 * l2 * FOLDED), (l1 + l2) * 0.9985f)
        val along = (l1 * l1 - l2 * l2 + length * length) / (2f * length)
        val height = sqrt(max(0f, l1 * l1 - along * along))
        pole.set(toward).mulAdd(dir, -toward.dot(dir))
        if (pole.len2() < 1e-6f) pole.set(dir.y, -dir.x, 0.1f).mulAdd(dir, -pole.dot(dir))
        pole.nor()
        val joint = d.set(dir).scl(along).mulAdd(pole, height)
        q.set(pose[i])
        frame(joint, goalFront.set(pole).scl(front), pose[i]).mul(fit[upper.ordinal])
        pose[i].set(q.slerp(pose[i], w)).nor()
        joint.scl(-1f).mulAdd(dir, length)
        q.set(pose[j])
        if (w < 1f) q.set(pose[i]).mul(local[j])
        frame(joint, goalFront, pose[j]).mul(fit[lower.ordinal])
        pose[j].set(q.slerp(pose[j], w)).nor()
        at[j].set(offsets[j]).mul(pose[i]).add(at[i])
        at[k].set(offsets[k]).mul(pose[j]).add(at[j])
    }

    private val goalFront = Vector3()

    /** Ningún hueso del brazo gira más deprisa de lo que aguanta una articulación. */
    private fun restrain(dt: Float, cut: Boolean) {
        val most = MAX_SPIN * MathUtils.clamp(dt, 1f / 240f, 1f / 60f)
        for (bone in ARMS) {
            val i = index[bone.ordinal]
            if (!cut) {
                val near = MathUtils.clamp(abs(shown[i].dot(pose[i])), 0f, 1f)
                val angle = 2f * MathUtils.acos(near)
                if (angle > most) pose[i].set(q.set(shown[i]).slerp(pose[i], most / angle)).nor()
            }
            shown[i].set(pose[i])
        }
        // Tope del codo, venga la postura del clip, de la IK o de su mezcla.
        for (side in 0..1) {
            val i = index[Bone.UPPER_ARMS[side].ordinal]
            val j = index[Bone.FOREARMS[side].ordinal]
            a.set(offsets[j]).mul(pose[i]).nor()
            b.set(offsets[index[Bone.HANDS[side].ordinal]]).mul(pose[j]).nor()
            val excess = MathUtils.acos(MathUtils.clamp(a.dot(b), -1f, 1f)) - (MAX_FLEX - 1f) * MathUtils.degreesToRadians
            if (excess <= 0f) continue
            c.set(b).crs(a).nor()
            pose[j].mulLeft(q.setFromAxisRad(c, excess)).nor()
            shown[j].set(pose[j])
        }
    }

    /** Vuelca la postura en los nodos: este es el único punto del juego que escribe matrices de huesos. */
    private fun write() {
        for (i in nodes.indices) {
            val node = nodes[i]
            val up = parents[i]
            if (up < 0) continue
            val side = fingerOf[i]
            if (i == index[Bone.PELVIS.ordinal]) {
                q.set(baseTurn).conjugate().mul(pose[i]).nor()
                a.set(at[i]).mul(baseInverse)
                node.localTransform.set(a, q, node.scale)
            } else {
                if (side >= 0) {
                    q.set(local[i]).slerp(restLocal[i], OPEN * armWeight[side]).nor()
                    val c = curls[side][knuckleOf[i]]
                    if (c > 0.01f) q.slerp(fist[i], c).nor()
                }
                else if (solved[i]) q.set(pose[up]).conjugate().mul(pose[i]).nor()
                else q.set(local[i])
                node.localTransform.set(node.translation, q, node.scale)
            }
            node.isAnimated = true
        }
    }

    /** Nodos cuya orientación resuelve el juego; los demás heredan la del clip. */
    private val solved = BooleanArray(nodes.size).also { out ->
        for (bone in Bone.entries) out[index[bone.ordinal]] = true
        for (node in bones.middle) out[nodes.indexOf(node)] = true
    }

    /**
     * El balón agarrado se dibuja en la palma del hueso real ([HandBallSocket]); si en el aire al brazo le faltan unos
     * centímetros, el tronco se estira. Al soltarlo, el desfase desaparece en unas centésimas y manda la simulación.
     */
    private fun holdBall(dt: Float, session: GameSession, p: Player, cut: Boolean) {
        val pound = session.hasBall(p) && session.handler.state == BallState.HAND
        val mine = pound || session.hasBall(p) && session.handler.state == BallState.HELD
        val main = if (p.handSide > 0f) 1 else 0
        grips[main] = mine
        grips[1 - main] = mine && !pound && !oneHanded(p)
        d.setZero()
        var hands = 0
        for (side in 0..1) if (grips[side] && armWeight[side] > 0.95f) {
            d.add(sockets[side].read(body.transform, a))
            hands++
        }
        if (hands > 0) {
            d.scl(1f / hands).sub(held)
            gripError = d.len()
            if (!p.grounded) rise = MathUtils.clamp(rise - d.y / scale * damp(24f, dt), 0f, MAX_RISE)
            ballOffset.lerp(d.limit(if (pound) 0.09f else MAX_OFFSET), if (cut) 1f else damp(60f, dt))
        } else {
            gripError = 0f
            ballOffset.scl(1f - damp(40f, dt))
        }
        if (p.grounded || !mine) rise -= rise * damp(12f, dt)
        if (cut) rise = 0f
    }

    /** Bandejas y mates van en una sola mano; el 360 y la jelly, solo cuando el brazo ya se ha abierto. */
    private fun oneHanded(p: Player) = when (state) {
        AnimState.LAYUP, AnimState.DUNK, AnimState.DUNK_WINDMILL_EXTREME, AnimState.DUNK_POSTERIZER -> true
        AnimState.DUNK_360_SPIN -> rising(p) > 0.50f
        AnimState.LAYUP_JELLY_360 -> p.airTime > p.optimalAir - 0.16f
        else -> false
    }

    /** Posición de mundo de la articulación [bone] tal como se dibuja. */
    fun joint3d(bone: Bone, out: Vector3): Vector3 = bones[bone].globalTransform.getTranslation(out).mul(body.transform)

    /** El pie [side] está apoyado y no debe moverse. */
    fun stands(side: Int) = planted[side]

    /** Altura sobre el suelo del punto más bajo de la suela [side]. */
    fun sole(side: Int): Float {
        val node = bones[Bone.FEET[side]]
        node.globalTransform.getRotation(q, true).mul(q2.set(fit[Bone.FEET[side].ordinal]).conjugate())
        var low = 9f
        for (pad in pads[side]) {
            node.globalTransform.getTranslation(a).add(b.set(pad).mul(q)).mul(body.transform)
            low = min(low, a.y)
        }
        return low
    }

    /** Mezcla ponderada de clips con el mezclador de libGDX, sin sus transiciones: los pesos los lleva este animador. */
    private class ClipMixer(target: ModelInstance) : BaseAnimationController(target) {
        fun open() = begin()
        fun add(clip: com.badlogic.gdx.graphics.g3d.model.Animation, time: Float, weight: Float) = apply(clip, time, weight)
        fun close() = end()
    }

    companion object {
        /** Copias en array: recorrer `entries` crea un iterador por vuelta, y esto corre para los seis en cada cuadro. */
        private val STATES = AnimState.entries.toTypedArray()
        private val CLIPS = BakedClip.entries.toTypedArray()

        /** Fundido entre estados y entre clips. */
        const val FADE = 0.14f

        /** Bajada de cadera de la guardia. */
        const val STANCE_DROP = 0.10f

        /** Tronco volcado de la guardia, en radianes sobre el del clip. */
        const val STANCE_TILT = 0.95f
        const val PASS_TIME = 0.28f
        const val CATCH_TIME = 0.24f

        /** Tope de flexión de codos y rodillas, en grados. */
        const val MAX_FLEX = 135f

        /** Radianes por segundo de un hueso del brazo: 46 grados por cuadro a 60 FPS. */
        const val MAX_SPIN = 48f
        private val FOLDED = MathUtils.cosDeg(MAX_FLEX - 1f)
        private val GAITS = arrayOf(BakedClip.WALK, BakedClip.JOG, BakedClip.SPRINT)
        private val ARMS = arrayOf(Bone.L_UPPER_ARM, Bone.L_FOREARM, Bone.L_HAND, Bone.R_UPPER_ARM, Bone.R_FOREARM, Bone.R_HAND)

        /** Más lejos en un cuadro es un corte de escena. */
        private const val CUT_RANGE = 1f

        /** Coseno de un giro imposible en un cuadro: también es recolocación. */
        private const val CUT_TURN = 0.2f
        private const val HIP_FOLLOW = 0.45f
        private const val MAX_HIP_TURN = 0.55f
        private const val MAX_SWAY = 0.10f
        private const val LANDING = 0.26f
        private const val HEAD_HEIGHT = 1.62f
        private const val LOOK_YAW = 0.85f
        private const val LOOK_PITCH = 0.45f

        /** Parte del ciclo en que cada pie apoya y no puede moverse. */
        private const val STANCE_SHARE = 0.30f
        private const val CALL_FADE = 0.38f
        private const val MAX_SLIP = 0.26f
        private const val STEP_LIFT = 0.3f
        private const val FEET_GAP = 0.05f
        private const val HEEL = -0.055f
        private const val PALM_THICKNESS = 0.022f
        /** Del hombro a la muñeca con el brazo casi recto, en metros. */
        private const val ARM_LENGTH = 0.50f
        private val FINGER_NAMES = arrayOf("thumb", "index", "middle", "ring", "pinky")
        private const val DRIBBLE_REACH = 0.50f
        private const val WRIST_SPEED = 12f

        /** El brazo se suelta más despacio de lo que se agarra: cae, no se desploma. */
        private const val LET_GO = 0.82f
        private const val MAX_WRIST = 1.25f
        private const val ELBOW_RATE = 26f
        private const val OPEN = 0.7f
        private const val MAX_RISE = 0.28f
        private const val MAX_OFFSET = 0.14f
    }
}
