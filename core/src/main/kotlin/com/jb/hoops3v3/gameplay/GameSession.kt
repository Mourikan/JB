package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.ai.AiSkill
import com.jb.hoops3v3.ai.Real3v3Brain
import com.jb.hoops3v3.physics.BreakawayRim
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.TrueBallPhysics240Hz
import com.jb.hoops3v3.physics.ScoreDetector
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Parámetros de un partido. [userControlled] = false deja a la IA jugando sola (fondo de los menús). */
class MatchConfig(
    val target: Int = 11,
    val teamSize: Int = 3,
    val userControlled: Boolean = true,
    val hero: Attributes = Attributes(),
    val mates: Attributes = Attributes(),
    val rivals: Attributes = Attributes(),
    val rivalSkill: AiSkill = AiSkill(),
    val seed: Int = 1
)

/** Partido por equipos a paso fijo de 240 Hz. No depende de render ni de entrada táctil. */
class GameSession(val config: MatchConfig = MatchConfig()) {
    val world = TrueBallPhysics240Hz()

    /** 0..2 equipo del usuario (0 es el protagonista), 3..5 rivales. */
    val players = Array(TEAM * 2) { i ->
        val team = i / TEAM
        Player(i, team, if (i == 0) config.hero else if (team == 0) config.mates else config.rivals)
            .apply { active = i % TEAM < config.teamSize }
    }

    /** Jugador que maneja el usuario; nulo si juega solo la IA. */
    var controlled: Player? = if (config.userControlled) players[0] else null
        private set

    val handler = BallHandler(world)
    val match = MatchManager(config.target)
    val feedback = Feedback()
    val aerial = AerialMoves(this, world)
    val passes = PassSystem(this, world)
    val fouls = FoulSystem(this)
    val steals = StealPhysicsSystem(this)
    val autoSwitch = AutoSwitchController(this)
    val celebration = CelebrationDirector(this)
    val bodies = BodyContactSystem(this)
    val contest = ShotContestSystem(this)
    val finta = FintaSystem(this)
    val contacts = InteractionContactSystem(this)
    val balance = AntiExploitBalancer(this)
    val post = PostUpAndPivotSystem(this)
    val picks = PickAndRollSystem(this, config.seed)
    val signatures = SignatureMoves(this)
    val check = CheckBall(this, world)
    val meter = ShotMeter()
    private val detector = ScoreDetector()
    private val solver = ShotSolver()
    val ai = Real3v3Brain(this, config.rivalSkill, config.seed)

    /** Fracción entre los dos últimos sub-pasos, para interpolar el render. */
    var alpha = 0f
        private set
    private var accumulator = 0f

    /** Tiro en vuelo que aún no ha tocado nada. */
    var shotLive = false
        private set

    /** El tiro salió limpio o es una clavada: dibuja estela hasta que bote. */
    var trail = false
        private set
    private var shotPending = false
    private var shooter: Player? = null

    /** El último tiro salió en la franja verde: estela verde y dorada. */
    var perfectShot = false
        private set

    /** Tiros perfectos del usuario desde el inicio: lo vigila el render. */
    var perfects = 0
        private set

    /** Tapones, mates y manotazos limpios. Contador monótono: ni congela ni frena nada. */
    var impacts = 0
        private set

    /** Último taponador, dónde tocó el balón y cuánto hace. */
    var blocker: Player? = null
        private set
    val blockPoint = Vector3()
    var blockAge = 9f
        private set

    /** Quién celebra la última canasta. */
    var scorer: Player? = null
        private set

    /** Canastas válidas desde el inicio: el marcador puede bajar, esto no. */
    var baskets = 0
        private set
    var basketValue = 0
        private set

    /** Canastas concedidas por interferencia desde el inicio. */
    var goaltends = 0
        private set

    /** Gesto que la metió limpia; [Move.OOP] si fue alley-oop. */
    var basketMove = Move.NONE
        private set

    /** Quién dio el último pase bueno, a quién y hace cuánto. */
    private var feeder: Player? = null
    private var fed: Player? = null
    private var fedAge = 9f

    /** Asistente del tiro en curso o de la última canasta. */
    var assister: Player? = null
        private set

    /** Pase de saque en vuelo: solo puede cogerlo su destinatario. */
    var inbounding = false
        private set
    private var shotValue = 1
    private var shotMove = Move.JUMP_SHOT
    private var shotSignature = Signature.NONE

    /** Jugada de autor con la que se metió la última canasta. */
    var basketSignature = Signature.NONE
        private set
    private var takeoffDistance = 0f
    private var shotIsOop = false
    private var hoopHitsSeen = 0
    private var floorHitsSeen = 0
    private var fenceHitsSeen = 0
    private var bodyHitsSeen = 0
    private var biteAnnounced = false

    /** Último equipo que tocó el balón: decide de quién es cuando sale. */
    var lastTouch = 0
        private set

    private val hand = Vector3()
    private val shoulder = Vector3()
    private val push = Vector3()

    init {
        match.restart(0)
        setupCheck(0)
    }

    // ---------------------------------------------------------------- consultas

    fun hasBall(p: Player) = handler.owner === p

    fun toneFor(team: Int) = if (team == 0) Tone.GOOD else Tone.BAD

    /** Rival activo más cercano. */
    fun foeOf(p: Player): Player {
        var best = players[(1 - p.team) * TEAM]
        var nearest = Float.MAX_VALUE
        for (q in players) {
            if (q.team == p.team || !q.active) continue
            val d = q.distanceTo(p)
            if (d < nearest) {
                nearest = d
                best = q
            }
        }
        return best
    }

    /** Distancia al defensor en pie más próximo. */
    fun openness(p: Player): Float {
        val foe = foeOf(p)
        return if (foe.active) foe.distanceTo(p) else 9f
    }

    fun activeCount(team: Int) = players.count { it.team == team && it.active }

    fun update(frameTime: Float) {
        accumulator += min(max(frameTime, 0f), Court.MAX_FRAME_TIME)
        while (accumulator >= Court.DT) {
            step(Court.DT)
            accumulator -= Court.DT
        }
        alpha = accumulator / Court.DT
    }

    // ---------------------------------------------------------------- control del usuario

    /** El stick sigue en el dedo: su dirección pasa al nuevo jugador sin interrupción. */
    internal fun takeControl(p: Player) {
        val old = controlled ?: return
        if (old === p) return
        p.input.moveX = old.input.moveX
        p.input.moveZ = old.input.moveZ
        old.input.clear()
        old.guardPress = -1f
        if (!hasBall(old) && old.holdTime < 0f && old.move == Move.GATHER) old.begin(Move.NONE)
        controlled = p
        ai.onControlChanged(old)
        ai.onControlChanged(p)
        autoSwitch.onSwitched()
    }

    /** El equipo tiene el balón en las manos o viajando entre dos de los suyos. */
    fun attacking(team: Int): Boolean = if (match.phase == Phase.INBOUND_CHECK) team == match.possession
    else handler.owner?.let { it.team == team } ?: passes.active?.let { players[it.from].team == team } ?: false

    /** El control del usuario sigue al balón cuando lo tiene su equipo. */
    internal fun onTeamReceived(p: Player) {
        if (controlled != null && p.team == 0) takeControl(p)
    }

    internal fun touched(p: Player) {
        lastTouch = p.team
    }

    /** [to] recibió de [from]: si anota pronto, es asistencia. */
    internal fun onFed(from: Player, to: Player) {
        feeder = from
        fed = to
        fedAge = 0f
    }

    private fun feederOf(p: Player): Player? = feeder?.takeIf { fed === p && it.team == p.team && it !== p && fedAge < ASSIST_TIME }

    internal fun releaseBall(p: Player) {
        touched(p)
        handler.release()
        clearShot()
        hoopHitsSeen = world.hoopHits
        floorHitsSeen = world.floorHits
        fenceHitsSeen = world.fenceHits
    }

    internal fun dropBall(p: Player) {
        releaseBall(p)
        p.holdTime = -1f
        p.pickupLock = 0.8f
    }

    private fun clearShot() {
        shotLive = false
        shotPending = false
        trail = false
        perfectShot = false
        shooter = null
        detector.reset()
    }

    // ---------------------------------------------------------------- acciones

    private val playing: Boolean get() = match.phase == Phase.LIVE_PLAY

    /** TIRO con balón; sin él, SALTO o falta según contexto y duración. */
    fun pressPrimary(p: Player) {
        if (!p.grounded && hasBall(p)) {
            if (pressClutch(p)) p.pressBase = p.pressClock
            return
        }
        if (!playing || !p.balanced) return
        if (hasBall(p)) {
            val busy = p.move != Move.NONE && p.move != Move.CROSSOVER && p.move != Move.HESI && p.move != Move.STEP_BACK && p.move != Move.JAB &&
                p.move != Move.DROP_STEP
            // Recién ganado el balón dentro del arco no hay tiro que valga: primero se saca.
            if (busy || p.shotCooldown > 0f || match.mustClear) return
            val side = if (p.posting || p.posted > 0f) 0f else post.euroSide(p)
            handler.hold()
            p.begin(Move.GATHER)
            if (side != 0f) p.beginEuro(side)
            p.pressClock = 0f
            p.pressBase = 0f
            p.holdTime = -1f
            p.startMeter()
            biteAnnounced = false
        } else if (p.move == Move.NONE) {
            val victim = fouls.victimFor(p)
            when {
                aerial.tryOop(p) -> Unit
                // Cerca del atacante la duración decide: toque = salto, mantener = falta dura.
                // Si ya está armando el tiro no hay nada que decidir: se salta en el acto.
                victim != null && victim.grounded && victim.move != Move.GATHER && victim.move != Move.PUMP_FAKE -> p.guardPress = 0f
                else -> p.jump(Move.BLOCK)
            }
        }
    }

    /** [held]: duración real de la pulsación. Por debajo de [TAP_TIME] es una finta de tiro. */
    fun releasePrimary(p: Player, held: Float) {
        if (p.guardPress >= 0f) {
            p.guardPress = -1f
            if (playing && p.balanced && p.move == Move.NONE) p.jump(Move.BLOCK)
            return
        }
        if (!hasBall(p) || p.holdTime >= 0f) return
        if (p.move == Move.GATHER) {
            p.holdTime = max(held, 0f)
        } else if (p.shooting) {
            if (held < TAP_TIME && p.airTime < 0.035f && p.move != Move.CLUTCH) {
                p.abortJump()
                startPumpFake(p)
            } else if (held < TAP_TIME && p.move == Move.CLUTCH) {
                // Segundo toque corto de TIRO: lo mismo que AJUSTE, la muñeca lo suelta sola.
                finta.soften(p)
            } else {
                p.holdTime = p.pressBase + max(held, 0f)
            }
        }
    }

    /** El dedo desapareció sin levantarse (pausa, gesto del sistema): el tiro sin despegar se anula y el otro sale ya. */
    fun cancelPress(p: Player) {
        p.guardPress = -1f
        if (!hasBall(p) || p.holdTime >= 0f) return
        if (p.move == Move.GATHER) {
            p.begin(Move.NONE)
            handler.resume()
        } else if (p.shooting) p.holdTime = p.pressClock
    }

    /** Segundo toque de TIRO o FINTA en el aire: rectifica (double-clutch). */
    fun pressClutch(p: Player): Boolean {
        val from = p.move
        if (!playing || !hasBall(p) || !aerial.clutch(p, foeOf(p))) return false
        signatures.onClutch(p, from)
        p.holdTime = -1f
        finta.onAdjust(p)
        return true
    }

    /** PASE hacia donde apunta el stick; a menos de 1.9 m es una entrega en mano. */
    fun pressPass(p: Player): Boolean {
        // El check-ball aún va o viene: el saque sale en cuanto vuelva a sus manos.
        if (match.phase == Phase.INBOUND_CHECK && !check.done) {
            check.queued = p === check.giver
            return check.queued
        }
        val target = passes.targetFor(p) ?: return false
        return passTo(p, target)
    }

    fun passTo(p: Player, target: Player): Boolean {
        if (match.phase == Phase.INBOUND_CHECK && !check.done) {
            check.queued = true
            return true
        }
        if (!playing && match.phase != Phase.INBOUND_CHECK || !passes.request(p, target)) return false
        p.aimX = target.pos.x - p.pos.x
        p.aimZ = target.pos.z - p.pos.z
        // La mano que ofrece el balón es la del lado del compañero.
        if (p.move == Move.HANDOFF) p.handSide = if (p.aimX * p.right.x + p.aimZ * p.right.z >= 0f) 1f else -1f
        // El usuario pasa a manejar al receptor desde el propio gesto.
        if (p === controlled) takeControl(target)
        return true
    }

    /** Doble toque de PASE atacando el aro: pase contra el cuadro. */
    fun pressLob(p: Player) {
        if (playing) aerial.beginLob(p)
    }

    /** PANTALLA: sube el compañero más cercano a bloquear. */
    fun pressScreen(p: Player): Boolean = playing && picks.request(p)

    /** FINTA con balón, AJUSTE en el aire y ROBO sin él. */
    fun pressSecondary(p: Player) {
        if (!p.grounded) {
            if (finta.canAdjust(p)) finta.adjust(p)
            return
        }
        if (!playing || !p.balanced || p.move != Move.NONE) return
        if (!hasBall(p)) {
            steals.start(p)
            return
        }
        finta.ground(p)
    }

    /** Llega el quiebre: es ahora, y no al pulsar, cuando el defensor pica o aguanta. */
    private fun sell(p: Player) {
        p.sold = true
        if (signatures.onSell(p)) {
            p.opened = true
            return
        }
        p.opened = if (p.move == Move.HESI) freeze(p) else wrongFoot(p, p.burst.x, p.burst.z)
    }

    /** El defensor se queda clavado un instante, sin llegar a caerse. */
    private fun freeze(attacker: Player): Boolean {
        val d = foeOf(attacker)
        if (!d.balanced || d.distanceTo(attacker) > 2.6f) return false
        d.slip = max(d.slip, 0.26f)
        d.lockLost = max(d.lockLost, 0.38f)
        d.beaten = max(d.beaten, 0.7f)
        return true
    }

    /** Si la inercia del defensor va en contra del cambio, la suela patina; si es extrema, se queda clavado. */
    private fun wrongFoot(attacker: Player, dirX: Float, dirZ: Float): Boolean {
        val d = foeOf(attacker)
        if (!d.balanced || d.distanceTo(attacker) > 2.4f) return false
        val against = -(d.vel.x * dirX + d.vel.z * dirZ)
        if (against < WRONG_FOOT) return false
        slide(d)
        if (against > ANKLE_SPEED && d.distanceTo(attacker) < ANKLE_RANGE && d.ankleCooldown <= 0f) {
            // Corría justo en contra y pegado: la suela patina el doble y se queda clavado, de pie.
            d.ankleCooldown = ANKLE_COOLDOWN
            d.slip = 0.65f
            d.lockLost = 0.9f
            d.beaten = 1.2f
            feedback.show("¡TOBILLOS ROTOS!", toneFor(attacker.team))
            return true
        }
        if (attacker.team == 0) feedback.show("FINTA", Tone.GOOD)
        return true
    }

    private fun slide(d: Player) {
        d.slip = if (d.input.body) 0.30f else 0.40f
        d.lockLost = 0.45f
        d.beaten = 0.9f
    }

    /**
     * MARCA: decide hacia dónde quiere ir el defensor; velocidad, inercia y patinazos los pone [Player].
     * El stick sigue sesgando la posición para anticipar.
     */
    private fun steer(p: Player) {
        p.wishX = p.input.moveX
        p.wishZ = p.input.moveZ
        if (p === controlled && passes.meeting(p, push)) {
            val x = (push.x - p.pos.x) * MEET_GAIN + p.input.moveX * MEET_STICK
            val z = (push.z - p.pos.z) * MEET_GAIN + p.input.moveZ * MEET_STICK
            val k = 1f / max(sqrt(x * x + z * z), 1f)
            p.wishX = x * k
            p.wishZ = z * k
            return
        }
        if (!p.input.lock || match.phase != Phase.LIVE_PLAY || handler.owner?.team == p.team) return
        val boxingOut = handler.state == BallState.LOOSE && world.ball.pos.y > 1.6f && aerial.lob == null && passes.active == null
        val foe = handler.owner ?: if (boxingOut) foeOf(p) else return
        // Vendido por un manotazo al aire: ni marca ni carrera hasta recuperar el equilibrio.
        if (p.recovery > 0f) return
        if (p.lockLost > 0f) {
            p.wishX *= 0.4f
            p.wishZ *= 0.4f
            return
        }
        val hx = Court.HOOP_X - foe.pos.x
        val hz = Court.HOOP_Z - foe.pos.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val gap = if (boxingOut) BOX_OUT_GAP else min(LOCK_GAP, d * 0.6f)
        if (p.sealing && p.distanceTo(foe) < SEAL_RANGE) {
            // Ya lo tiene a la espalda: aguanta el sitio y solo se mueve de lado para seguir en medio.
            val side = -hz / d * (foe.pos.x + foe.vel.x * LOCK_LEAD - p.pos.x) + hx / d * (foe.pos.z + foe.vel.z * LOCK_LEAD - p.pos.z)
            val k = MathUtils.clamp(side * LOCK_GAIN / Player.STANCE_SPEED, -1f, 1f)
            p.wishX = MathUtils.clamp(-hz / d * k + p.input.moveX * LOCK_STICK, -1f, 1f)
            p.wishZ = MathUtils.clamp(hx / d * k + p.input.moveZ * LOCK_STICK, -1f, 1f)
            return
        }
        val wx = foe.vel.x + (foe.pos.x + foe.vel.x * LOCK_LEAD + hx / d * gap - p.pos.x) * LOCK_GAIN
        val wz = foe.vel.z + (foe.pos.z + foe.vel.z * LOCK_LEAD + hz / d * gap - p.pos.z) * LOCK_GAIN
        var x = wx / Player.STANCE_SPEED + p.input.moveX * LOCK_STICK
        var z = wz / Player.STANCE_SPEED + p.input.moveZ * LOCK_STICK
        val length = sqrt(x * x + z * z)
        if (length > 1f) {
            x /= length
            z /= length
        }
        p.wishX = if (length < 0.04f) 0f else x
        p.wishZ = if (length < 0.04f) 0f else z
    }

    // ---------------------------------------------------------------- simulación

    /** [brains]: falso deja las entradas de todos en manos de quien llama. */
    fun step(dt: Float, brains: Boolean = true) {
        val ball = world.ball
        ball.prevPos.set(ball.pos)
        feedback.step(dt)
        blockAge += dt
        match.step(dt, handler.owner)
        autoSwitch.step(dt)
        picks.step(dt)
        if (brains) ai.step(dt)
        if (match.phase == Phase.INBOUND_CHECK) stepInbound(dt)
        if (!playing) for (p in players) p.input.clear()
        celebration.step(dt)
        fedAge += dt

        val loose = handler.state == BallState.LOOSE
        post.step(dt)
        for (p in players) if (p.active) {
            p.sealing = seals(p)
            p.checking = check.involves(p)
            steer(p)
        }
        bodies.sense(dt)
        for (p in players) {
            if (!p.active) continue
            val mine = hasBall(p)
            handler.tether(p)
            if (p.move == Move.FOUL) fouls.step(p)
            p.step(dt, mine, mine && handler.dribbling, foeOf(p), ball.pos, loose)
        }
        for (i in players.indices) for (j in i + 1 until players.size) bodies.resolve(players[i], players[j])
        handler.step(dt, handler.owner?.let { foeOf(it) })
        for (p in players) if (p.active) stepMove(p, dt)
        for (p in players) if (p.active) tryBlock(p)
        for (p in players) if (p.active) {
            if (aerial.stepCatch(p)) finishCatch(p)
        }
        aerial.step(dt)
        passes.step(dt)
        if (inbounding && passes.active == null) inbounding = false
        steals.tick(dt)
        balance.step(dt)
        finta.step(dt)
        contacts.step(dt)
        signatures.step()
        contest.step(dt)
        meter.step(dt, this)
        detector.tick(dt)
        embody()
        world.step(dt)
        if (world.bodyHits != bodyHitsSeen) onBodyHit()
        if (handler.state == BallState.LOOSE) stepLooseBall()
        stepRules()
    }

    /** MARCA mantenida con el balón en el aire y un rival cerca: espalda, cadera baja y codos fuera. */
    private fun seals(p: Player) = p.input.body && p.grounded && p.move == Move.NONE && handler.state == BallState.LOOSE && playing &&
        passes.active == null && aerial.lob == null && world.ball.pos.y > SEAL_HEIGHT && openness(p) < SEAL_RANGE

    /** Los seis cuerpos y sus manos activas, para el balón libre. */
    private fun embody() {
        for (p in players) {
            val b = world.bodies[p.index]
            b.active = p.active
            b.foot.set(p.pos)
            b.vel.set(p.vel)
            b.dribbler = handler.owner === p
            // El tiro lo decide [tryBlock] con esas mismas manos; aquí cuentan para pases, rebotes y balones sueltos.
            val swat = p.move == Move.BLOCK && !p.grounded && p.pickupLock <= 0f && !shotLive
            for (side in 0..1) {
                b.handOn[side] = swat
                if (!swat) continue
                p.raisedHand(if (side == 1) 1f else -1f, b.hands[side])
                b.handVel[side].set(p.vel)
            }
            if (p.move == Move.STEAL && steals.sweeping(p)) {
                val side = if (steals.armOf(p) > 0f) 1 else 0
                steals.palm(p, b.hands[side])
                b.handOn[side] = true
                b.handVel[side].set(p.vel)
            }
        }
    }

    /** El balón libre pegó en alguien: queda vivo y ese jugador ya lo ha tocado. */
    private fun onBodyHit() {
        bodyHitsSeen = world.bodyHits
        if (match.phase != Phase.LIVE_PLAY || handler.owner != null) return
        val p = players[world.lastBody]
        touched(p)
        p.pickupLock = max(p.pickupLock, REBOUND_LOCK)
    }

    private fun stepMove(p: Player, dt: Float) {
        if (p.guardPress >= 0f) {
            p.guardPress += dt
            val victim = fouls.victimFor(p)
            if (!p.balanced || p.move != Move.NONE) p.guardPress = -1f
            // El rival tira, pasa o se escapa mientras se decidía: ya solo cabe saltar, y la pulsación nunca se pierde.
            else if (victim == null || victim.move == Move.GATHER || victim.shooting) {
                p.guardPress = -1f
                p.jump(Move.BLOCK)
            }
            else if (p.guardPress >= FoulSystem.HOLD_TIME) {
                p.guardPress = -1f
                fouls.startHard(p)
            }
        }
        when (p.move) {
            Move.GATHER -> {
                p.pressClock += dt
                if (!hasBall(p)) p.begin(Move.NONE)
                else if (p.holdTime in 0f..TAP_TIME) startPumpFake(p)
                else if (p.pressClock >= TAP_TIME) takeOff(p)
            }
            Move.PUMP_FAKE -> {
                val foe = foeOf(p)
                if (!biteAnnounced && foe.move == Move.BLOCK && foe.distanceTo(p) < 2.4f) {
                    biteAnnounced = true
                    foe.beaten = 1f
                    if (p.team == 0) feedback.show("FINTA", Tone.GOOD)
                }
                if (p.moveTime >= BallHandler.PUMP_TIME) finishWithBall(p)
            }
            Move.JUMP_SHOT, Move.DUNK, Move.CLUTCH, Move.LAYUP, Move.HOOK -> stepAirShot(p, dt)
            Move.LOB -> if (p.moveTime >= AerialMoves.LOB_GESTURE) stepLob(p)
            Move.CROSSOVER, Move.HESI, Move.STEP_BACK -> {
                if (!p.sold && p.feint >= Dribble.LOAD) sell(p)
                if (p.feint >= 1f) p.finishDribble()
            }
            Move.JAB -> if (p.moveTime > JAB_TIME) p.begin(Move.NONE)
            Move.DROP_STEP -> if (p.moveTime > PostUpAndPivotSystem.DROP_TIME) finishWithBall(p)
            Move.STEAL -> steals.step(p, dt)
            Move.BLOCK -> when {
                p.reaching -> steals.stepIntercept(p)
                !p.grounded && p.airTime <= 1.5f * Court.DT && p.signature == Signature.NONE -> signatures.onLeap(p)
            }
            Move.PASS -> if (!hasBall(p)) p.begin(Move.NONE)
            else -> Unit
        }
    }

    /** Amago de tiro sin pasar por la barra: FINTA en triple amenaza. */
    internal fun pumpFake(p: Player) {
        handler.hold()
        biteAnnounced = false
        startPumpFake(p)
    }

    private fun startPumpFake(p: Player) {
        // Con el bote ya gastado, amagar es recogerlo: queda el pivote.
        post.pickUp()
        p.begin(Move.PUMP_FAKE)
        p.shotCooldown = PUMP_COOLDOWN
        p.holdTime = -1f
        // El defensor que se abalanzaba con el impulso cambiado también patina.
        val d = foeOf(p)
        val dx = p.pos.x - d.pos.x
        val dz = p.pos.z - d.pos.z
        val gap = max(sqrt(dx * dx + dz * dz), 0.01f)
        if (d.balanced && gap < 2.2f && (d.vel.x * dx + d.vel.z * dz) / gap > 0.6f) slide(d)
    }

    private fun stepLob(p: Player) {
        p.begin(Move.NONE)
        if (!hasBall(p)) return
        if (!aerial.throwLob(p)) {
            handler.resume()
            return
        }
        releaseBall(p)
        shotValue = 1
        shotIsOop = false
        trail = true
        p.pickupLock = 0.35f
        if (p.team == 0) feedback.show("ALLEY-OOP", Tone.NEUTRAL)
    }

    /** Alguien atrapó el pase en el aire: de ahí directo a la clavada. */
    private fun finishCatch(p: Player) {
        touched(p)
        match.onSecured(p)
        handler.secure(p)
        aerial.lob?.let { if (it.throwerId != p.index) onFed(players[it.throwerId], p) }
        onTeamReceived(p)
        takeoffDistance = p.hoopDistance
        p.catchToDunk(TAP_TIME)
    }

    private fun finishWithBall(p: Player) {
        p.begin(Move.NONE)
        p.holdTime = -1f
        if (hasBall(p)) handler.resume()
    }

    /** El mismo botón da cuatro tiros: lo decide la situación en el instante del despegue. */
    fun shotKind(p: Player): Move {
        val d = p.hoopDistance
        post.shotFrom(p)?.let { return it }
        return when {
            p.canDunk && (p.pos.z - Court.HOOP_Z) > DUNK_FRONT_COS * d && (!wallAhead(p) || signatures.canPosterize(p)) -> Move.DUNK
            d < Player.LAYUP_RANGE && p.attackingRim() -> Move.LAYUP
            d < Player.HOOK_RANGE && p.pos.z > Court.HOOP_Z - 0.5f -> Move.HOOK
            else -> Move.JUMP_SHOT
        }
    }

    /** Defensor plantado en la línea al aro. */
    private fun wallAhead(p: Player): Boolean {
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val d = max(sqrt(dx * dx + dz * dz), 0.01f)
        for (q in players) {
            if (q.team == p.team || !q.active) continue
            val fx = q.pos.x - p.pos.x
            val fz = q.pos.z - p.pos.z
            val along = (fx * dx + fz * dz) / d
            if (along > 0.25f && along < d + 0.3f && abs(fx * dz - fz * dx) / d < WALL_WIDTH) return true
        }
        return false
    }

    private fun takeOff(p: Player) {
        takeoffDistance = p.hoopDistance
        p.contested = false
        when (shotKind(p)) {
            Move.DUNK -> {
                p.jumpToDunk()
                signatures.onDunk(p)
            }
            Move.LAYUP -> p.jumpToLayup()
            Move.HOOK -> p.jumpToHook()
            else -> takeOffShooting(p)
        }
    }

    /** Presionado y con el stick en contra del aro, el tiro se deja caer hacia atrás. */
    private fun takeOffShooting(p: Player) {
        if (signatures.onJumpShot(p)) return
        val d = max(p.hoopDistance, 0.01f)
        val x = (p.pos.x - Court.HOOP_X) / d
        val z = (p.pos.z - Court.HOOP_Z) / d
        val back = p.input.moveX * x + p.input.moveZ * z
        val pressed = foeOf(p).let { it.active && it.distanceTo(p) < FADE_PRESSURE }
        if (back > 0.45f && pressed) p.jumpToShoot(x, z) else p.jumpToShoot()
    }

    private fun stepAirShot(p: Player, dt: Float) {
        if (p.grounded) {
            finishWithBall(p)
            return
        }
        if (!hasBall(p)) return
        p.pressClock += dt
        // Barra a tope: el tiro sale solo, pasado de fuerza.
        if (p.holdTime < 0f && p.fillAt(p.pressClock) >= ShotSolver.OVERLOAD) p.holdTime = p.clockAt(ShotSolver.OVERLOAD)
        val error = p.holdTime - TAP_TIME - p.optimalAir
        // Soltar muy pronto deja un instante para el segundo toque que rectifica en el aire.
        val grace = if (p.move != Move.CLUTCH && !p.clutched && error < -RETAP_ERROR) RETAP_TIME else 0f
        if (p.holdTime >= 0f && p.pressClock >= p.holdTime + grace && signatures.loaded(p)) {
            if (p.move == Move.DUNK) releaseDunk(p, error) else releaseShot(p)
        } else if (p.move == Move.DUNK && p.vel.y < 0f && touchesRim()) {
            // Bajó con el balón en la mano: el aro se lo arranca y el choque lo resuelve el motor.
            startShot(p, Move.DUNK)
            shotLive = false
        }
    }

    private fun touchesRim(): Boolean {
        val b = world.ball.pos
        val radial = Court.distanceToHoop(b.x, b.z) - Court.R_RIM
        val dy = b.y - Court.HOOP_Y
        val reach = Court.R_BALL + Court.R_TUBE
        return radial * radial + dy * dy < reach * reach
    }

    private fun contestSide(p: Player): Float {
        val foe = foeOf(p)
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val lateral = (foe.pos.x - p.pos.x) * -dz + (foe.pos.z - p.pos.z) * dx
        return if (lateral > 0f) -1f else 1f
    }

    private fun releaseShot(p: Player) {
        val fill = p.fillAt(p.holdTime)
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val sway = (p.vel.z * dx - p.vel.x * dz) / max(sqrt(dx * dx + dz * dz), 0.1f)
        val move = p.move
        val signature = p.signature
        val touch = move == Move.LAYUP || move == Move.CLUTCH && p.hoopDistance < Player.LAYUP_RANGE
        solver.launch(world.ball, fill, contest.level(p), contestSide(p), sway, touch, balance.greenScale(p))
        startShot(p, move)
        finishRelease(p, fill)
        if (signature != Signature.NONE) {
            shotSignature = signature
            signatures.complete(p, signature)
        }
    }

    private fun releaseDunk(p: Player, error: Float) {
        val ball = world.ball
        val fill = p.fillAt(p.holdTime)
        val oop = aerial.lob?.catcherId == p.index
        val signature = p.signature
        val dx = Court.HOOP_X - ball.pos.x
        val dz = Court.HOOP_Z - ball.pos.z
        val d = sqrt(dx * dx + dz * dz)
        val above = ball.pos.y - Court.HOOP_Y
        if (above <= 0.10f || d >= 0.8f) {
            solver.launch(ball, fill, contest.level(p), contestSide(p), touch = true, green = balance.greenScale(p))
            startShot(p, Move.LAYUP)
            finishRelease(p, fill)
            return
        }
        // Hacia abajo con fuerza. La muñeca solo corrige lo que da tiempo: pronto o tarde pega en el aro.
        val slam = if (oop) OOP_DUNK_SPEED else DUNK_SPEED
        val wanted = d * slam / above
        val k = if (d > 1e-4f) min(wanted, DUNK_WRIST_SPEED) / d else 0f
        // Soltada antes de tiempo, el brazo aún no está extendido: se queda corta y pega en el aro.
        val short = if (error < -RETAP_ERROR) EARLY_DUNK_LIFT else 0f
        ball.vel.set(dx * k * (1f - short), -slam * (1f - 0.5f * short), dz * k * (1f - short))
        if (short > 0f) ball.vel.mulAdd(p.forward, -EARLY_DUNK_KICK)
        ball.omega.set(-p.right.x, 0f, -p.right.z).scl(8f)
        startShot(p, Move.DUNK)
        shotIsOop = oop
        if (short == 0f) {
            impact()
            world.rim.dunk(if (signature == Signature.DUNK_POSTERIZER) BreakawayRim.POSTER_FLEX else if (signature.dunk) BreakawayRim.SHOW_FLEX else BreakawayRim.DUNK_FLEX)
        }
        trail = true
        if (!oop) finishRelease(p, fill)
        if (signature.dunk && short == 0f) {
            shotSignature = signature
            signatures.complete(p, signature)
        }
    }

    private fun finishRelease(p: Player, fill: Float) {
        val grade = contest.gradeOf(p)
        val scale = balance.greenScale(p)
        perfectShot = grade.green(fill, scale)
        trail = trail || perfectShot
        if (perfectShot && p === controlled) perfects++
        if (p !== controlled) return
        meter.release(fill, grade, scale)
        when {
            perfectShot -> feedback.show("¡PERFECTO!", Tone.GOOD)
            fill < grade.from(scale) -> feedback.show("PRONTO", Tone.NEUTRAL)
            else -> feedback.show("TARDE", Tone.NEUTRAL)
        }
    }

    private fun startShot(p: Player, kind: Move) {
        contest.released(p)
        releaseBall(p)
        shooter = p
        assister = feederOf(p)
        shotMove = kind
        shotSignature = Signature.NONE
        shotIsOop = false
        shotValue = ScoreDetector.valueFrom(takeoffDistance)
        shotLive = true
        shotPending = true
        if (p === controlled) balance.onUserShot(shotValue)
        p.holdTime = -1f
        p.pickupLock = 0.5f
    }

    // ---------------------------------------------------------------- defensa

    /** Balón tocado por un manotazo: queda vivo y lo pelean todos. */
    internal fun onPoke(p: Player) {
        feedback.show("¡DESVÍO!", toneFor(p.team))
        if (p === controlled) autoSwitch.hold()
    }

    private fun tryBlock(p: Player) {
        if (p.move != Move.BLOCK || p.grounded || p.reaching || p.fooled) return
        val ball = world.ball
        val owner = handler.owner
        val inHands = owner != null && owner.team != p.team && !owner.grounded && owner.shooting
        val inFlight = handler.state == BallState.LOOSE && shotLive && shooter != null && shooter!!.team != p.team
        if (!inHands && !inFlight || inHands && owner!!.evading > 0f) return
        // Cápsula de verdad, del codo a la punta de los dedos, en el brazo que pase más cerca.
        val side = if (forearmGap(p, 1f, ball.pos) <= forearmGap(p, -1f, ball.pos)) 1f else -1f
        val gap = forearmGap(p, side, ball.pos)
        if (inFlight && ball.vel.y < 0f && ball.pos.y > GOALTEND_HEIGHT &&
            Court.distanceToHoop(ball.pos.x, ball.pos.z) < GOALTEND_RADIUS && shotMove != Move.DUNK
        ) {
            // En la bajada basta con rozarlo.
            if (gap < BLOCK_RADIUS + Court.R_BALL) goaltend(p)
            return
        }
        // La cápsula corta la cáscara del balón; en bandejas y ganchos el cuerpo va por medio y hay que llegar al centro.
        val kind = if (inHands) owner!!.move else shotMove
        val reach = when {
            // En persecución llega con el brazo entero y la palma abierta por detrás del balón.
            p.signature == Signature.BLOCK_CHASEDOWN_PIN -> BLOCK_RADIUS + 0.75f * Court.R_BALL
            kind == Move.LAYUP || kind == Move.CLUTCH || kind == Move.HOOK -> BLOCK_RADIUS
            else -> BLOCK_RADIUS + Court.R_BALL
        }
        if (gap > reach) return

        // Choque contra una mano que sube con el cuerpo y cierra hacia el balón: se resuelve en el marco de la mano.
        push.set(ball.pos).sub(hand)
        if (push.len2() < 1e-6f) push.set(p.forward) else push.nor()
        val victim = if (inHands) owner!! else shooter!!
        balance.settleShot(false)
        releaseBall(victim)
        touched(p)
        victim.holdTime = -1f
        victim.contested = true
        swat(ball.vel, p)
        ball.omega.scl(0.3f)
        victim.pickupLock = 0.5f
        p.pickupLock = 0.2f
        feedback.show("TAPÓN", toneFor(p.team))
        blocker = p
        blockPoint.set(ball.pos)
        val pinned = signatures.pin(p)
        // Pegado al cristal: la palma lo aplasta contra el tablero y cae muerto.
        if (ball.pos.y > PIN_HEIGHT && ball.pos.z in Court.BOARD_Z..Court.BOARD_Z + PIN_DEPTH && abs(ball.pos.x) < 0.95f && !pinned) {
            ball.vel.set(ball.vel.x * 0.25f, -0.6f, -2.4f)
        }
        blockAge = 0f
        trail = true
        impact()
    }

    /** Del centro del balón al eje del antebrazo [side], de codo a dedos; deja en [hand] el punto más cercano. */
    private fun forearmGap(p: Player, side: Float, at: Vector3): Float {
        p.raisedHand(side, hand)
        shoulder.set(hand).add(-p.forward.x * 0.12f, -FOREARM, -p.forward.z * 0.12f)
        push.set(hand).sub(shoulder)
        val t = MathUtils.clamp((at.x - shoulder.x) * push.x + (at.y - shoulder.y) * push.y + (at.z - shoulder.z) * push.z, 0f, push.len2()) / push.len2()
        hand.set(shoulder).mulAdd(push, t)
        return hand.dst(at)
    }

    /** Impulso de la mano de [p] sobre un balón con velocidad [v]; la normal del contacto está en [push]. */
    private fun swat(v: Vector3, p: Player) {
        shoulder.set(p.forward).scl(SWAT_SPEED).add(p.vel.x, max(p.vel.y, 0f) * 0.35f + 0.5f, p.vel.z)
        v.sub(shoulder)
        val closing = v.dot(push)
        // Lo que venía contra la palma rebota; lo que se deslizaba por ella casi se para.
        v.mulAdd(push, -closing).scl(PALM_SLIDE).mulAdd(push, abs(closing) * PALM_E).add(shoulder)
    }

    /** Balón tocado en su bajada dentro del cilindro: la canasta sube igual. */
    private fun goaltend(p: Player) {
        val ball = world.ball
        push.set(ball.pos).sub(hand).nor()
        swat(ball.vel, p)
        touched(p)
        goaltends++
        onBasket(goaltended = true)
    }

    internal fun impact() {
        impacts++
    }

    /** Robo directo: el balón pasa a la mano del ladrón desde donde está. */
    internal fun strip(p: Player) = secure(p, false, null)

    /** Pase cazado al vuelo. */
    internal fun intercept(p: Player, pass: PassEvent) = secure(p, false, pass)

    // ---------------------------------------------------------------- balón suelto

    private fun stepLooseBall() {
        val ball = world.ball
        val touchedHoop = world.hoopHits != hoopHitsSeen
        val touchedFloor = world.floorHits != floorHitsSeen
        if (touchedHoop || touchedFloor) shotLive = false
        if (touchedFloor) trail = false

        if (detector.step(ball.prevPos, ball.pos) && match.phase == Phase.LIVE_PLAY) {
            onBasket()
            return
        }
        if (touchedFloor && shotPending) {
            shotPending = false
            balance.settleShot(false)
            if (shooter?.team == 0) feedback.show("LADRILLO", Tone.BAD)
        }
        if (match.phase == Phase.LIVE_PLAY && leftCourt(touchedFloor)) return
        tryPickup(touchedFloor)
    }

    /** Botó más allá de la línea o tocó la reja: saca el otro equipo. */
    private fun leftCourt(touchedFloor: Boolean): Boolean {
        val b = world.ball.pos
        val floored = touchedFloor && b.y < Court.R_BALL + 0.05f && Court.outside(b.x, b.z, Court.R_BALL)
        if (!floored && !Court.lost(b.x, b.z) && world.fenceHits == fenceHitsSeen) return false
        feedback.show("FUERA", if (lastTouch == 0) Tone.BAD else Tone.GOOD)
        stopPlay(1 - lastTouch)
        return true
    }

    private fun onBasket(goaltended: Boolean = false) {
        val team = match.possession
        val points = match.onBasket(shotValue)
        balance.settleShot(points > 0)
        val clean = shotPending && points > 0 && !goaltended
        val label = when {
            points == 0 -> "NO VALE"
            clean && shotIsOop -> "ALLEY-OOP"
            clean && shotSignature != Signature.NONE -> shotSignature.label
            clean && shotMove == Move.DUNK -> "CLAVADA"
            clean && shotMove == Move.LAYUP -> "DEJADA"
            clean && shotMove == Move.HOOK -> "GANCHO"
            points == 2 -> "¡TRIPLE!"
            else -> "CANASTA"
        }
        when {
            match.busted && team == 0 -> feedback.show("¡TE PASASTE DE 21! BAJAS A 15", Tone.BAD, BUST_NOTICE)
            match.busted -> feedback.show("¡EL RIVAL SE PASÓ DE 21! BAJA A 15", Tone.GOOD, BUST_NOTICE)
            goaltended -> feedback.show("INTERFERENCIA (GOALTENDING)", toneFor(team), RULE_NOTICE)
            points > 0 -> feedback.show("$label +$points", toneFor(team))
            else -> feedback.show(label, Tone.NEUTRAL)
        }
        if (points > 0) {
            baskets++
            basketValue = points
            basketMove = if (clean && shotIsOop) Move.OOP else if (clean) shotMove else Move.NONE
            scorer = shooter?.takeIf { it.team == team }
            basketSignature = if (clean) shotSignature else Signature.NONE
            celebration.begin(scorer, team, match.busted)
        }
        shotLive = false
        shotPending = false
        for (p in players) {
            p.guardPress = -1f
            if (p.move == Move.GATHER || p.move == Move.PUMP_FAKE) p.begin(Move.NONE)
        }
    }

    /** Tiempo balístico hasta que el balón cae a la altura [y]. */
    fun timeToHeight(y: Float): Float {
        val ball = world.ball
        val disc = ball.vel.y * ball.vel.y + 2f * Court.GRAVITY * (ball.pos.y - y)
        return if (disc <= 0f) 0f else max(0f, (ball.vel.y + sqrt(disc)) / Court.GRAVITY)
    }

    private fun tryPickup(touchedFloor: Boolean) {
        val ball = world.ball
        if (handler.looseTime < 0.08f) return
        if (shotLive && !(ball.vel.y < 0f && ball.pos.y < 2.6f)) return
        if (aerial.lob != null) return
        // Nadie toca el balón dentro del cilindro.
        if (ball.pos.y > 2.6f && Court.distanceToHoop(ball.pos.x, ball.pos.z) < Court.R_RIM + Court.R_BALL) return
        val pass = passes.active
        val fast = ball.vel.len2() > FAST_BALL * FAST_BALL
        var p: Player? = null
        var nearest = NO_REACH
        for (q in players) {
            if (!q.active) continue
            val d = pickupDistance(q, fast, pass != null && pass.to == q.index)
            if (d < nearest) {
                nearest = d
                p = q
            }
        }
        val taker = p ?: return
        secure(taker, touchedFloor, pass)
    }

    private fun secure(p: Player, touchedFloor: Boolean, pass: PassEvent?) {
        val missed = match.phase == Phase.LIVE_PLAY && shooter != null && !shotLive && world.hoopHits != hoopHitsSeen
        val rebound = missed && !touchedFloor
        val stolenPass = pass != null && players[pass.from].team != p.team
        val received = pass != null && pass.to == p.index
        if (received) passes.completed++
        if (pass != null && !stolenPass) onFed(players[pass.from], p)
        touched(p)
        balance.settleShot(false)
        val before = match.possession
        val changed = match.onSecured(p)
        if (rebound && !changed) match.renewClock()
        handler.secure(p, received)
        // También el que se recoge del suelo entre rivales se protege antes de jugarlo.
        if (rebound || missed && openness(p) < CROWDED) p.chin = BallHandler.CHIN_TIME
        clearShot()
        onTeamReceived(p)
        if (before != match.possession) ai.onPossessionChanged()
        if (match.phase == Phase.LIVE_PLAY && Court.outside(p.pos.x, p.pos.z, 0.25f)) {
            feedback.show("FUERA", if (p.team == 0) Tone.BAD else Tone.GOOD)
            stopPlay(1 - p.team)
            return
        }
        val robbed = steals.onSecured(p)
        if (robbed) feedback.show("¡ROBO!", toneFor(p.team))
        else if (rebound) feedback.show("REBOTE", toneFor(p.team))
        else if (stolenPass) feedback.show("INTERCEPCIÓN", toneFor(p.team))
    }

    private fun pickupDistance(p: Player, fast: Boolean, receiver: Boolean): Float {
        if (match.phase != Phase.LIVE_PLAY || inbounding && passes.active?.to != p.index || p.pickupLock > 0f || p.recovery > 0f) return NO_REACH
        val ball = world.ball.pos
        if (p.reaching) return NO_REACH
        if (p.move == Move.BLOCK && !p.grounded) {
            val d = min(p.raisedHand(1f, hand).dst(ball), p.raisedHand(-1f, hand).dst(ball))
            return if (d < Player.HAND_RADIUS + Court.R_BALL + 0.06f) d else NO_REACH
        }
        if (!p.grounded || p.move != Move.NONE) return NO_REACH
        val dx = ball.x - p.pos.x
        val dz = ball.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        val reach = when {
            receiver -> if (ball.y < 2.4f) 0.85f else 0f
            // Demasiado rápido para atraparlo sin ser el destinatario: le pega en el cuerpo.
            fast -> 0f
            ball.y < 1.5f -> 0.78f
            ball.y < 2.25f -> 0.55f
            else -> 0f
        }
        return if (d < reach) (if (receiver) d * 0.5f else d) else NO_REACH
    }

    // ---------------------------------------------------------------- reglas

    /** Saque: el sacador aguanta el balón hasta el pase. La IA lo da sola; el usuario también puede arrancar botando. */
    private fun stepInbound(dt: Float) {
        if (passes.active != null) {
            inbounding = true
            match.goLive()
            return
        }
        if (check.step(dt)) return
        val owner = handler.owner
        if (owner == null) {
            setupCheck(match.possession)
            return
        }
        if (owner.move != Move.NONE || passes.receiverOf(owner) != null) return
        val target = passes.targetFor(owner)
        val user = owner === controlled
        if (user && check.queued) {
            check.queued = false
            if (pressPass(owner)) return
        }
        if (target == null) {
            // Sin compañeros en pie no hay a quién sacar.
            if (match.phaseTime > INBOUND_AI_DELAY) match.goLive()
        } else if (!user) {
            if (match.phaseTime > INBOUND_AI_DELAY) passTo(owner, target)
        } else if (match.phaseTime > INBOUND_WALK_DELAY && owner.input.moveX * owner.input.moveX + owner.input.moveZ * owner.input.moveZ > 0.1f) {
            match.goLive()
        }
    }

    /** Detiene la jugada; tras la pausa saca [team] desde arriba del arco. */
    internal fun stopPlay(team: Int) {
        val owner = handler.owner
        if (owner != null) {
            releaseBall(owner)
        }
        for (p in players) {
            p.holdTime = -1f
            p.guardPress = -1f
            if (p.grounded) p.begin(Move.NONE)
        }
        clearShot()
        passes.reset()
        aerial.reset()
        balance.settleShot(false)
        match.stop(team)
    }

    private fun stepRules() {
        val owner = handler.owner
        when {
            match.clockExpired && owner != null && owner.grounded -> {
                feedback.show("TIEMPO", if (match.possession == 0) Tone.BAD else Tone.GOOD)
                stopPlay(1 - match.possession)
            }
            match.celebrationOver -> setupCheck(match.possession)
            match.deadOver -> resumeAfterStop()
        }
    }

    /** Retira a los expulsados y, si a un equipo no le queda nadie, termina el partido. */
    private fun resumeAfterStop() {
        for (p in players) if (p.ejected) p.active = false
        for (team in 0..1) if (activeCount(team) == 0) {
            match.finish(1 - team)
            return
        }
        controlled?.let { current ->
            if (!current.active) takeControl(players.first { it.team == 0 && it.active })
        }
        setupCheck(match.nextAttack)
    }

    /** Sitio que ocupará [p] en el próximo saque de [team], en [out]. */
    fun checkSpot(p: Player, team: Int, out: Vector3): Boolean {
        var i = 0
        for (q in players) {
            if (q === p) break
            if (q.team == p.team && q.active) i++
        }
        if (!p.active || i >= CHECK_X.size) return false
        out.set(CHECK_X[i], 0f, CHECK_Z[i])
        if (p.team != team) {
            val d = Court.distanceToHoop(out.x, out.z)
            out.set(MathUtils.lerp(out.x, Court.HOOP_X, CHECK_GAP / d), 0f, MathUtils.lerp(out.z, Court.HOOP_Z, CHECK_GAP / d))
        }
        return true
    }

    /** Saque arriba: atacantes abiertos fuera del arco y cada defensor entre su par y el aro. */
    private fun setupCheck(team: Int) {
        match.startCheck(team)
        val attackers = players.filter { it.team == team && it.active }
        val defenders = players.filter { it.team != team && it.active }
        for ((i, p) in attackers.withIndex()) {
            p.place(CHECK_X[i], CHECK_Z[i])
            p.mark = null
        }
        for ((i, p) in defenders.withIndex()) {
            val target = attackers[min(i, attackers.size - 1)]
            val d = max(target.hoopDistance, 0.1f)
            val k = CHECK_GAP / d
            p.place(
                MathUtils.lerp(target.pos.x, Court.HOOP_X, k) + if (i >= attackers.size) 1.6f * i else 0f,
                MathUtils.lerp(target.pos.z, Court.HOOP_Z, k)
            )
            p.mark = target
        }
        clearShot()
        passes.reset()
        aerial.reset()
        steals.reset()
        balance.reset()
        post.reset()
        picks.reset()
        finta.reset()
        contacts.reset()
        bodies.reset()
        contest.reset()
        signatures.reset()
        inbounding = false
        scorer = null
        assister = null
        feeder = null
        fed = null
        celebration.reset()
        meter.clear()
        handler.give(attackers[0])
        val guard = defenders.firstOrNull()
        guard?.lookAt(attackers[0])
        check.reset(attackers[0], guard)
        touched(attackers[0])
        autoSwitch.reset()
        if (team == 0) onTeamReceived(attackers[0]) else if (controlled != null) takeControl(defenders[0])
        ai.reset()
    }

    companion object {
        const val TEAM = 3

        private const val FADE_PRESSURE = 1.9f
        private const val PIN_HEIGHT = 2.75f
        private const val PIN_DEPTH = 0.62f
        /** Carga del tiro con los pies en el suelo; con la subida hasta el ápice la barra se llena en 0.68 s. */
        const val TAP_TIME = 0.252f

        /** Un jab entero. */
        const val JAB_TIME = 0.48f

        /** Inercia contraria al cambio desde la que la suela del defensor patina, en m/s. */
        private const val WRONG_FOOT = 0.5f
        private const val ANKLE_SPEED = 2.5f
        private const val ANKLE_RANGE = 1.5f
        private const val ANKLE_COOLDOWN = 7f
        /** El sacador, a 7.4 m del aro: detrás del arco. Los otros dos, abiertos en las alas. */
        private val CHECK_X = floatArrayOf(0f, -5.4f, 5.4f)
        private val CHECK_Z = floatArrayOf(Court.HOOP_Z + 7.4f, 6.6f, 6.6f)
        private const val CHECK_GAP = 1.9f

        /** Entre recibir y tirar para que cuente como asistencia. */
        private const val ASSIST_TIME = 4f
        private const val BUST_NOTICE = 2.6f
        private const val INBOUND_AI_DELAY = 0.62f
        private const val INBOUND_WALK_DELAY = 2.5f
        private const val PUMP_COOLDOWN = 0.50f
        /** Radio de la mano y el antebrazo que taponan, y largo del antebrazo hasta los dedos. */
        const val BLOCK_RADIUS = 0.24f
        private const val FOREARM = 0.30f
        private const val SWAT_SPEED = 3.0f
        private const val PALM_E = 0.55f
        private const val PALM_SLIDE = 0.30f
        private const val RULE_NOTICE = 2.2f
        private const val DUNK_FRONT_COS = 0.6f
        private const val WALL_WIDTH = 0.42f
        private const val DUNK_SPEED = 6.5f
        private const val EARLY_DUNK_LIFT = 0.8f
        private const val EARLY_DUNK_KICK = 2.6f
        private const val RETAP_ERROR = 0.12f
        private const val RETAP_TIME = 0.14f
        private const val OOP_DUNK_SPEED = 8.0f
        private const val LOCK_GAP = 1.15f
        private const val LOCK_LEAD = 0.10f
        private const val LOCK_GAIN = 5f
        private const val LOCK_STICK = 0.35f
        private const val BOX_OUT_GAP = 0.78f
        private const val DUNK_WRIST_SPEED = 3.0f

        /** Cilindro del aro en el que un tiro que ya baja es intocable. */
        const val GOALTEND_RADIUS = 0.65f
        const val GOALTEND_HEIGHT = 2.95f
        private const val FAST_BALL = 6.5f
        private const val SEAL_HEIGHT = 1.2f
        private const val SEAL_RANGE = 1.5f
        private const val CROWDED = 1.6f

        /** Quien se come un balonazo tarda esto en poder cogerlo. */
        private const val REBOUND_LOCK = 0.16f

        /** Carrera del receptor hacia el balón que ya viaja, y cuánto la matiza el stick. */
        private const val MEET_GAIN = 0.8f
        private const val MEET_STICK = 0.35f
        private const val NO_REACH = 1e6f
    }
}
