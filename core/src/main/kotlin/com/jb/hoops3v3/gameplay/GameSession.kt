package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.ai.AiSkill
import com.jb.hoops3v3.ai.TeamAI3v3
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import com.jb.hoops3v3.physics.ScoreDetector
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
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
    val world = PhysicsWorld()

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
    val knockdown = KnockdownSystem(this)
    val hustle = HustleDive(this)
    val fouls = FoulSystem(this)
    val autoSwitch = AutoSwitchController(this)
    private val detector = ScoreDetector()
    private val solver = ShotSolver()
    val ai = TeamAI3v3(this, config.rivalSkill, config.seed)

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
    private var shotValue = 1
    private var shotMove = Move.JUMP_SHOT
    private var takeoffDistance = 0f
    private var shotIsOop = false
    private var hoopHitsSeen = 0
    private var floorHitsSeen = 0
    private var fenceHitsSeen = 0
    private var biteAnnounced = false

    /** Último equipo que tocó el balón: decide de quién es cuando sale. */
    var lastTouch = 0
        private set

    /** Marcador de caída del rebote; visible solo con el balón alto tras tocar aro o tablero. */
    var landingVisible = false
        private set
    var landingX = 0f
        private set
    var landingZ = 0f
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
            val d = q.distanceTo(p) + if (q.prone) 3f else 0f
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
        return if (foe.available) foe.distanceTo(p) else 9f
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
    fun attacking(team: Int): Boolean =
        handler.owner?.let { it.team == team } ?: passes.active?.let { players[it.from].team == team } ?: false

    /** El control del usuario sigue al balón cuando lo tiene su equipo. */
    internal fun onTeamReceived(p: Player) {
        if (controlled != null && p.team == 0) takeControl(p)
    }

    internal fun touched(p: Player) {
        lastTouch = p.team
    }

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
        landingVisible = false
        shooter = null
        detector.reset()
    }

    // ---------------------------------------------------------------- acciones

    private val playing: Boolean get() = match.phase == Phase.LIVE || match.phase == Phase.MADE

    /** TIRO con balón; sin él, SALTO, plancha o falta según contexto y duración. */
    fun pressPrimary(p: Player) {
        if (!p.grounded && hasBall(p)) {
            if (pressClutch(p)) p.pressBase = p.pressClock
            return
        }
        if (!playing || !p.balanced) return
        if (hasBall(p)) {
            val busy = p.move != Move.NONE && p.move != Move.CROSSOVER && p.move != Move.STEP_BACK && p.move != Move.JAB
            if (busy || p.shotCooldown > 0f) return
            handler.hold()
            p.begin(Move.GATHER)
            p.pressClock = 0f
            p.pressBase = 0f
            p.holdTime = -1f
            biteAnnounced = false
        } else if (p.move == Move.NONE) {
            val victim = fouls.victimFor(p)
            when {
                aerial.tryOop(p) -> Unit
                hustle.available(p) -> hustle.start(p)
                // Cerca del atacante la duración decide: toque = salto, mantener = falta dura.
                victim != null && victim.grounded && match.phase == Phase.LIVE -> p.guardPress = 0f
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
            } else {
                p.holdTime = p.pressBase + max(held, 0f)
            }
        }
    }

    /** Segundo toque de TIRO o FINTA en el aire: rectifica (double-clutch). */
    fun pressClutch(p: Player): Boolean {
        if (!playing || !hasBall(p) || !aerial.clutch(p, foeOf(p))) return false
        p.holdTime = -1f
        return true
    }

    /** PASE hacia donde apunta el stick; a menos de 1.9 m es una entrega en mano. */
    fun pressPass(p: Player): Boolean {
        val target = passes.targetFor(p) ?: return false
        return passTo(p, target)
    }

    fun passTo(p: Player, target: Player): Boolean {
        if (!playing || !passes.request(p, target)) return false
        p.aimX = target.pos.x - p.pos.x
        p.aimZ = target.pos.z - p.pos.z
        // La mano que ofrece el balón es la del lado del compañero.
        if (p.move == Move.HANDOFF) p.handSide = if (p.aimX * p.right.x + p.aimZ * p.right.z >= 0f) 1f else -1f
        // El usuario pasa a manejar al receptor desde el propio gesto.
        if (p === controlled) takeControl(target)
        return true
    }

    /** TABLERO: pase contra el cuadro. */
    fun pressLob(p: Player) {
        if (playing) aerial.beginLob(p)
    }

    /** FINTA con balón; ROBO sin él. */
    fun pressSecondary(p: Player) {
        if (!p.grounded) {
            pressClutch(p)
            return
        }
        if (!playing || !p.balanced || p.move != Move.NONE) return
        if (!hasBall(p)) {
            p.begin(Move.STEAL)
            return
        }
        if (p.feintCooldown > 0f) return
        p.feintCooldown = FEINT_COOLDOWN
        if (!p.hasDribbled) {
            p.jabSide = -p.jabSide
            p.begin(Move.JAB)
            return
        }
        val awayX = p.pos.x - Court.HOOP_X
        val awayZ = p.pos.z - Court.HOOP_Z
        val d = max(sqrt(awayX * awayX + awayZ * awayZ), 1e-3f)
        val retreat = (p.input.moveX * awayX + p.input.moveZ * awayZ) / d
        if (retreat > 0.45f) {
            handler.enterHand()
            p.beginBurst(Move.STEP_BACK, awayX, awayZ)
            wrongFoot(p, awayX / d, awayZ / d)
        } else {
            handler.cross()
            // Lateral respecto a la línea al aro: contra la inercia propia o, si no la hay, hacia la mano nueva.
            val lx = awayZ / d
            val lz = -awayX / d
            val drift = p.vel.x * lx + p.vel.z * lz
            val toHand = (p.right.x * lx + p.right.z * lz) * p.handSide
            val side = if (abs(drift) > 0.6f) -sign(drift) else if (toHand < 0f) -1f else 1f
            p.beginBurst(Move.CROSSOVER, lx * side - awayX / d * 0.35f, lz * side - awayZ / d * 0.35f)
            wrongFoot(p, lx * side, lz * side)
        }
    }

    /** Si la inercia del defensor va en contra del cambio, la suela patina; si es extrema, cae. */
    private fun wrongFoot(attacker: Player, dirX: Float, dirZ: Float) {
        val d = foeOf(attacker)
        if (!d.balanced || d.distanceTo(attacker) > 2.4f) return
        val against = -(d.vel.x * dirX + d.vel.z * dirZ)
        if (against < 0.7f || knockdown.ankleBreaker(attacker, d, against)) return
        slide(d)
        if (attacker.team == 0) feedback.show("FINTA", Tone.GOOD)
    }

    private fun slide(d: Player) {
        d.slip = if (d.input.body) 0.30f else 0.40f
        d.lockLost = 0.40f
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
        if (!p.input.lock || match.phase != Phase.LIVE || handler.owner?.team == p.team) return
        val boxingOut = handler.state == BallState.LOOSE && world.ball.pos.y > 1.6f && aerial.lob == null && passes.active == null
        val foe = handler.owner ?: if (boxingOut) foeOf(p) else return
        if (p.lockLost > 0f) {
            p.wishX *= 0.4f
            p.wishZ *= 0.4f
            return
        }
        val hx = Court.HOOP_X - foe.pos.x
        val hz = Court.HOOP_Z - foe.pos.z
        val d = max(sqrt(hx * hx + hz * hz), 0.01f)
        val gap = if (boxingOut) BOX_OUT_GAP else min(LOCK_GAP, d * 0.6f)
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

    fun step(dt: Float) {
        val ball = world.ball
        ball.prevPos.set(ball.pos)
        feedback.step(dt)
        match.step(dt, handler.owner)
        autoSwitch.step(dt)
        ai.step(dt)
        if (!playing) for (p in players) p.input.clear()

        val loose = handler.state == BallState.LOOSE
        for (p in players) {
            if (!p.active) continue
            val mine = hasBall(p)
            steer(p)
            if (p.move == Move.FOUL) fouls.step(p)
            p.step(dt, mine, mine && handler.dribbling, foeOf(p), ball.pos, loose)
        }
        for (i in players.indices) for (j in i + 1 until players.size) resolveBodies(players[i], players[j])
        handler.step(dt, handler.owner?.let { foeOf(it) })
        for (p in players) if (p.active) stepMove(p, dt)
        for (p in players) if (p.active) tryBlock(p)
        for (p in players) if (p.active) {
            if (aerial.stepCatch(p)) finishCatch(p)
            hustle.step(p)
        }
        aerial.step(dt)
        passes.step(dt)
        world.step(dt, handler.ballFree)
        if (handler.state == BallState.LOOSE) stepLooseBall() else landingVisible = false
        stepRules()
    }

    private fun stepMove(p: Player, dt: Float) {
        if (p.guardPress >= 0f) {
            p.guardPress += dt
            if (!p.balanced || p.move != Move.NONE) p.guardPress = -1f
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
                    if (p.team == 0) feedback.show("FINTA", Tone.GOOD)
                }
                if (p.moveTime >= BallHandler.PUMP_TIME) finishWithBall(p)
            }
            Move.JUMP_SHOT, Move.DUNK, Move.CLUTCH, Move.LAYUP, Move.HOOK -> stepAirShot(p, dt)
            Move.LOB -> if (p.moveTime >= AerialMoves.LOB_GESTURE) stepLob(p)
            Move.CROSSOVER -> if (p.moveTime > 0.22f) p.begin(Move.NONE)
            Move.STEP_BACK -> if (p.moveTime > 0.32f) p.begin(Move.NONE)
            Move.JAB -> if (p.moveTime > 0.28f) p.begin(Move.NONE)
            Move.STEAL -> stepSteal(p)
            Move.PASS -> if (!hasBall(p)) p.begin(Move.NONE)
            else -> Unit
        }
    }

    private fun startPumpFake(p: Player) {
        p.begin(Move.PUMP_FAKE)
        p.shotCooldown = PUMP_COOLDOWN
        p.holdTime = -1f
        // El defensor que se abalanzaba con el impulso cambiado también patina.
        val d = foeOf(p)
        val dx = p.pos.x - d.pos.x
        val dz = p.pos.z - d.pos.z
        val gap = max(sqrt(dx * dx + dz * dz), 0.01f)
        if (d.balanced && gap < 2.2f && (d.vel.x * dx + d.vel.z * dz) / gap > 0.8f) slide(d)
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
        if (p.team == 0) feedback.show("TABLERO", Tone.NEUTRAL)
    }

    /** Alguien atrapó el pase en el aire: de ahí directo a la clavada. */
    private fun finishCatch(p: Player) {
        touched(p)
        match.onSecured(p)
        handler.secure(p)
        onTeamReceived(p)
        takeoffDistance = p.hoopDistance
        p.catchToDunk(TAP_TIME)
        landingVisible = false
    }

    private fun finishWithBall(p: Player) {
        p.begin(Move.NONE)
        p.holdTime = -1f
        if (hasBall(p)) handler.resume()
    }

    /** El mismo botón da cuatro tiros: lo decide la situación en el instante del despegue. */
    fun shotKind(p: Player): Move {
        val d = p.hoopDistance
        return when {
            p.canDunk && (p.pos.z - Court.HOOP_Z) > DUNK_FRONT_COS * d && !wallAhead(p) -> Move.DUNK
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
            if (q.team == p.team || !q.available) continue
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
            Move.DUNK -> p.jumpToDunk()
            Move.LAYUP -> p.jumpToLayup()
            Move.HOOK -> p.jumpToHook()
            else -> p.jump(Move.JUMP_SHOT)
        }
    }

    private fun stepAirShot(p: Player, dt: Float) {
        if (p.grounded) {
            finishWithBall(p)
            return
        }
        if (!hasBall(p)) return
        p.pressClock += dt
        val error = p.holdTime - TAP_TIME - p.optimalAir
        // Soltar muy pronto deja un instante para el segundo toque que rectifica en el aire.
        val grace = if (p.move != Move.CLUTCH && !p.clutched && error < -RETAP_ERROR) RETAP_TIME else 0f
        if (p.holdTime >= 0f && p.pressClock >= p.holdTime + grace) {
            if (p.move == Move.DUNK) releaseDunk(p, error) else releaseShot(p, error)
        } else if (p.move == Move.DUNK && p.vel.y < 0f && touchesRim()) {
            // Bajó con el balón en la mano: el aro se lo arranca.
            startShot(p, Move.DUNK)
            shotLive = false
            world.ball.vel.set(p.forward).scl(-1.2f).add(0f, 2.2f, 0f)
        }
    }

    private fun touchesRim(): Boolean {
        val b = world.ball.pos
        val radial = Court.distanceToHoop(b.x, b.z) - Court.R_RIM
        val dy = b.y - Court.HOOP_Y
        val reach = Court.R_BALL + Court.R_TUBE
        return radial * radial + dy * dy < reach * reach
    }

    /** Presión 0..1 del rival que más molesta con las manos arriba. */
    fun contestOn(p: Player): Float {
        var worst = 0f
        for (q in players) {
            if (q.team == p.team || !q.active || q.move != Move.BLOCK || q.grounded) continue
            worst = max(worst, MathUtils.clamp((CONTEST_RANGE - q.distanceTo(p)) / 0.6f, 0f, 1f))
        }
        // El gancho protege el balón con el cuerpo.
        return if (p.move == Move.HOOK) worst * 0.55f else worst
    }

    /** Exigencia del gesto: la bandeja y el gancho perdonan más que el tiro; rectificar, menos. */
    private fun handicap(p: Player) = when (p.move) {
        Move.CLUTCH -> AerialMoves.CLUTCH_DIFFICULTY
        Move.LAYUP -> 0.75f
        Move.HOOK -> 0.90f
        else -> 1f
    } / p.attributes.shotWindow

    /** Media ventana verde del tiro en curso, en segundos. */
    fun greenHalf(p: Player): Float =
        if (p.move == Move.DUNK) DUNK_GREEN else ShotSolver.greenHalf(p.hoopDistance, contestOn(p)) / handicap(p)

    private fun contestSide(p: Player): Float {
        val foe = foeOf(p)
        val dx = Court.HOOP_X - p.pos.x
        val dz = Court.HOOP_Z - p.pos.z
        val lateral = (foe.pos.x - p.pos.x) * -dz + (foe.pos.z - p.pos.z) * dx
        return if (lateral > 0f) -1f else 1f
    }

    private fun releaseShot(p: Player, error: Float) {
        val contest = contestOn(p)
        val green = greenHalf(p)
        val move = p.move
        if (move == Move.JUMP_SHOT) {
            solver.launch(world.ball, p.vel, error, contest, contestSide(p), handicap(p))
        } else {
            // Bandeja, gancho y rectificado: la muñeca cancela la inercia del cuerpo.
            solver.launch(
                world.ball, p.vel, error, contest, contestSide(p), handicap(p) * if (move == Move.CLUTCH) 1f else CLOSE_GAIN,
                drift = 0f, touch = move == Move.LAYUP
            )
        }
        startShot(p, move)
        trail = abs(error) <= green
        if (p === controlled) announceTiming(error, green)
    }

    private fun releaseDunk(p: Player, error: Float) {
        val ball = world.ball
        val dx = Court.HOOP_X - ball.pos.x
        val dz = Court.HOOP_Z - ball.pos.z
        val d = sqrt(dx * dx + dz * dz)
        val above = ball.pos.y - Court.HOOP_Y
        if (above > 0.10f && d < 0.8f) {
            // Hacia abajo con fuerza. La muñeca solo corrige lo que da tiempo: pronto o tarde pega en el aro.
            val oop = aerial.lob?.catcherId == p.index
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
            trail = true
            if (oop) return
        } else {
            solver.launch(ball, p.vel, error * 0.5f, contestOn(p), contestSide(p))
            startShot(p, Move.LAYUP)
        }
        if (p === controlled) announceTiming(error, DUNK_GREEN)
    }

    private fun announceTiming(error: Float, green: Float) {
        val ms = (error * 1000f).roundToInt()
        when {
            abs(error) <= green -> feedback.show("¡PERFECTO!", Tone.GOOD)
            error < 0f -> feedback.show("PRONTO $ms", Tone.NEUTRAL)
            else -> feedback.show("TARDE +$ms", Tone.NEUTRAL)
        }
    }

    private fun startShot(p: Player, kind: Move) {
        releaseBall(p)
        shooter = p
        shotMove = kind
        shotIsOop = false
        shotValue = ScoreDetector.valueFrom(takeoffDistance)
        shotLive = true
        shotPending = true
        p.holdTime = -1f
        p.pickupLock = 0.5f
    }

    // ---------------------------------------------------------------- cuerpos

    private fun bodyRadius(p: Player) =
        if (p.move == Move.DUNK && !p.grounded) Player.BODY_RADIUS * 0.8f else Player.BODY_RADIUS

    private fun bodyWeight(p: Player) = when {
        p.move == Move.DUNK && !p.grounded -> 3f
        p.input.body && hasBall(p) -> 3f
        p.input.body && handler.state == BallState.LOOSE -> 3f
        p.input.body -> 1.8f
        else -> 1f
    } * p.attributes.balance

    /**
     * Cápsulas verticales. Contacto firme y sin rebote: los cuerpos se separan poco a poco, el choque se come la velocidad
     * de avance y la fricción frena el roce lateral. De pie, quien recibe el empujón apenas cede.
     */
    private fun resolveBodies(a: Player, b: Player) {
        if (!a.active || !b.active || a.prone || b.prone || abs(a.pos.y - b.pos.y) > 1.3f) return
        var nx = b.pos.x - a.pos.x
        var nz = b.pos.z - a.pos.z
        val minDist = bodyRadius(a) + bodyRadius(b)
        if (abs(nx) > minDist || abs(nz) > minDist) return
        val d = sqrt(nx * nx + nz * nz)
        if (d >= minDist) return
        if (d > 1e-4f) {
            nx /= d
            nz /= d
        } else {
            nx = 0f
            nz = 1f
        }
        val wa = bodyWeight(a)
        val wb = bodyWeight(b)
        val shareA = wb / (wa + wb)
        val shareB = 1f - shareA
        val overlap = min((minDist - d) * SEPARATION_RATE, MAX_SEPARATION_STEP)
        a.pos.add(-nx * overlap * shareA, 0f, -nz * overlap * shareA)
        b.pos.add(nx * overlap * shareB, 0f, nz * overlap * shareB)

        val alongA = a.vel.x * nx + a.vel.z * nz
        val alongB = b.vel.x * nx + b.vel.z * nz
        val closing = alongA - alongB
        if (closing > 0f) {
            val rivals = a.team != b.team && match.phase == Phase.LIVE
            if (rivals && hasBall(a)) fouls.onBodyContact(b, a, closing)
            else if (rivals && hasBall(b)) fouls.onBodyContact(a, b, closing)
            if (rivals && match.phase == Phase.LIVE && knockdown.aerialCollision(a, b, nx, nz, closing)) return
            // Choque inelástico: ambos acaban a la misma velocidad sobre la línea de contacto.
            var common = alongA * shareB + alongB * shareA
            if (a.grounded && b.grounded) {
                // Los pies plantados hacen de muro: nadie sale despedido por un empujón.
                common = if (common > 0f) min(common, max(alongB, SHOVE_SPEED)) else max(common, min(alongA, -SHOVE_SPEED))
            }
            // El pecho cede: el choque se absorbe en unas centésimas, no de golpe.
            val pushA = (common - alongA) * BODY_ABSORPTION
            val pushB = (common - alongB) * BODY_ABSORPTION
            // Roce lateral de Coulomb, proporcional a la fuerza del choque.
            val slide = (a.vel.x - b.vel.x) * -nz + (a.vel.z - b.vel.z) * nx
            val rub = MathUtils.clamp(slide, -BODY_FRICTION * BODY_ABSORPTION * closing, BODY_FRICTION * BODY_ABSORPTION * closing)
            a.vel.add(nx * pushA + nz * rub * shareA, 0f, nz * pushA - nx * rub * shareA)
            b.vel.add(nx * pushB - nz * rub * shareB, 0f, nz * pushB + nx * rub * shareB)
        }
        a.constrain()
        b.constrain()
    }

    // ---------------------------------------------------------------- defensa

    /** Mano del robo: del hombro hacia el balón, hasta donde llega el brazo. */
    fun stealHand(p: Player, out: Vector3): Vector3 {
        shoulder.set(p.pos).mulAdd(p.forward, 0.18f).add(0f, 1.15f, 0f)
        out.set(world.ball.pos).sub(shoulder)
        val length = out.len()
        if (length > STEAL_REACH) out.scl(STEAL_REACH / length)
        return out.add(shoulder)
    }

    private fun stepSteal(p: Player) {
        val victim = handler.owner
        if (p.moveTime in STEAL_START..STEAL_END && victim != null && stealConnects(p, victim)) {
            val ball = world.ball
            releaseBall(victim)
            touched(p)
            push.set(p.pos).sub(ball.pos)
            push.y = 0f
            push.nor()
            ball.vel.set(push).scl(2.6f).mulAdd(p.vel, 0.6f).add(0f, 1.2f, 0f)
            victim.pickupLock = 0.55f
            if (victim.move == Move.HANDOFF || victim.move == Move.PASS) victim.begin(Move.NONE)
            p.begin(Move.NONE)
            feedback.show("ROBO", toneFor(p.team))
        } else if (p.moveTime > STEAL_DURATION) {
            p.begin(Move.NONE)
            p.recovery = STEAL_RECOVERY
        }
    }

    private fun stealConnects(p: Player, victim: Player): Boolean {
        val open = handler.exposed || victim.move == Move.HANDOFF
        if (victim.team == p.team || !open || match.inboundProtected) return false
        val ball = world.ball.pos
        val toX = ball.x - p.pos.x
        val toZ = ball.z - p.pos.z
        if (toX * p.forward.x + toZ * p.forward.z < 0f) return false
        if (stealHand(p, hand).dst(ball) > Player.HAND_RADIUS + Court.R_BALL) return false
        if (!victim.input.body) return true
        // Protegido: si el cuerpo queda entre la mano y el balón, el manotazo rebota en él.
        val length2 = toX * toX + toZ * toZ
        if (length2 < 1e-4f) return false
        val vx = victim.pos.x - p.pos.x
        val vz = victim.pos.z - p.pos.z
        val t = MathUtils.clamp((vx * toX + vz * toZ) / length2, 0f, 1f)
        val cx = toX * t - vx
        val cz = toZ * t - vz
        return cx * cx + cz * cz > SHIELD_RADIUS * SHIELD_RADIUS
    }

    private fun tryBlock(p: Player) {
        if (p.move != Move.BLOCK || p.grounded) return
        val ball = world.ball
        val owner = handler.owner
        val inHands = owner != null && owner.team != p.team && !owner.grounded && owner.shooting
        val inFlight = handler.state == BallState.LOOSE && shotLive && shooter != null && shooter!!.team != p.team
        if (!inHands && !inFlight) return
        if (inFlight && ball.vel.y < 0f && ball.pos.y > 2.8f &&
            Court.distanceToHoop(ball.pos.x, ball.pos.z) < GOALTEND_RADIUS && shotMove != Move.DUNK
        ) return

        val reach = Player.HAND_RADIUS + Court.R_BALL
        if (p.raisedHand(1f, hand).dst2(ball.pos) > reach * reach &&
            p.raisedHand(-1f, hand).dst2(ball.pos) > reach * reach
        ) return

        // Desvío vectorial: rebote contra la mano más el impulso del cuerpo que salta.
        push.set(ball.pos).sub(hand)
        if (push.len2() < 1e-6f) push.set(p.forward) else push.nor()
        val victim = if (inHands) owner!! else shooter!!
        releaseBall(victim)
        touched(p)
        victim.holdTime = -1f
        victim.contested = true
        ball.vel.scl(0.15f).mulAdd(push, 2.4f).mulAdd(p.forward, 2.6f).mulAdd(p.vel, 0.4f).add(0f, 0.6f, 0f)
        ball.omega.scl(0.3f)
        victim.pickupLock = 0.5f
        p.pickupLock = 0.2f
        feedback.show("TAPÓN", toneFor(p.team))
        feedback.shake()
    }

    // ---------------------------------------------------------------- balón suelto

    private fun stepLooseBall() {
        val ball = world.ball
        val touchedHoop = world.hoopHits != hoopHitsSeen
        val touchedFloor = world.floorHits != floorHitsSeen
        if (touchedHoop || touchedFloor) shotLive = false
        if (touchedFloor) trail = false

        if (detector.step(ball.prevPos, ball.pos) && match.phase == Phase.LIVE) {
            onBasket()
            return
        }
        if (touchedFloor && shotPending) {
            shotPending = false
            if (shooter?.team == 0) feedback.show("LADRILLO", Tone.BAD)
        }
        if (match.phase == Phase.LIVE && leftCourt(touchedFloor)) return
        predictLanding(touchedHoop && !touchedFloor)
        tryPickup(touchedFloor)
    }

    /** Botó más allá de la línea o tocó la reja: saca el otro equipo. */
    private fun leftCourt(touchedFloor: Boolean): Boolean {
        val b = world.ball.pos
        val floored = touchedFloor && b.y < Court.R_BALL + 0.05f && Court.outside(b.x, b.z, Court.R_BALL)
        if (!floored && world.fenceHits == fenceHitsSeen) return false
        feedback.show("FUERA", if (lastTouch == 0) Tone.BAD else Tone.GOOD)
        stopPlay(1 - lastTouch)
        return true
    }

    private fun onBasket() {
        val scorer = match.possession
        val points = match.onBasket(shotValue)
        val clean = shotPending && points > 0
        val label = when {
            points == 0 -> "NO VALE"
            clean && shotIsOop -> "ALLEY-OOP"
            clean && shotMove == Move.DUNK -> "CLAVADA"
            clean && shotMove == Move.LAYUP -> "DEJADA"
            clean && shotMove == Move.HOOK -> "GANCHO"
            points == 2 -> "¡TRIPLE!"
            else -> "CANASTA"
        }
        feedback.show(if (points > 0) "$label +$points" else label, if (points > 0) toneFor(scorer) else Tone.NEUTRAL)
        if (clean && (shotIsOop || shotMove == Move.DUNK)) feedback.shake(if (shotIsOop) 1.7f else 1f)
        shotLive = false
        shotPending = false
        landingVisible = false
        ai.onPossessionChanged()
    }

    private fun predictLanding(rebound: Boolean) {
        val ball = world.ball
        landingVisible = rebound && match.phase == Phase.LIVE && ball.pos.y > 1.8f
        if (!landingVisible) return
        val t = timeToHeight(Court.R_BALL)
        landingX = MathUtils.clamp(ball.pos.x + ball.vel.x * t, -Court.FENCE_X, Court.FENCE_X)
        landingZ = MathUtils.clamp(ball.pos.z + ball.vel.z * t, Court.FENCE_BACK_Z, Court.FENCE_FRONT_Z)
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
        if (fast && pass != null && pass.to != taker.index && nearest > CLEAN_STEAL) {
            deflect(taker)
            return
        }
        secure(taker, touchedFloor, pass)
    }

    /** La mano llega a la línea de pase pero no lo controla. */
    private fun deflect(p: Player) {
        val ball = world.ball
        push.set(ball.pos).sub(p.pos)
        push.y = 0f
        push.nor()
        ball.vel.scl(0.35f).mulAdd(push, 1.6f).add(0f, 1.2f, 0f)
        p.pickupLock = 0.25f
        touched(p)
    }

    private fun secure(p: Player, touchedFloor: Boolean, pass: PassEvent?) {
        val rebound = !touchedFloor && match.phase == Phase.LIVE && shooter != null && !shotLive &&
            world.hoopHits != hoopHitsSeen
        val stolenPass = pass != null && players[pass.from].team != p.team
        if (pass != null && pass.to == p.index) passes.completed++
        touched(p)
        val before = match.possession
        val changed = match.onSecured(p)
        if (rebound && !changed) match.renewClock()
        handler.secure(p)
        clearShot()
        onTeamReceived(p)
        if (before != match.possession) ai.onPossessionChanged()
        if (match.phase == Phase.LIVE && Court.outside(p.pos.x, p.pos.z, 0.25f)) {
            feedback.show("FUERA", if (p.team == 0) Tone.BAD else Tone.GOOD)
            stopPlay(1 - p.team)
            return
        }
        if (rebound) feedback.show("REBOTE", toneFor(p.team))
        else if (stolenPass) feedback.show("INTERCEPCIÓN", toneFor(p.team))
    }

    private fun pickupDistance(p: Player, fast: Boolean, receiver: Boolean): Float {
        if (!match.mayPickUp(p) || p.pickupLock > 0f || p.recovery > 0f || p.prone) return NO_REACH
        val ball = world.ball.pos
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
            fast -> if (ball.y < 2.1f) 0.46f else 0f
            ball.y < 1.5f -> 0.78f
            ball.y < 2.25f -> 0.55f
            else -> 0f
        }
        return if (d < reach) (if (receiver) d * 0.5f else d) else NO_REACH
    }

    // ---------------------------------------------------------------- reglas

    /** Detiene la jugada; tras la pausa saca [team] desde arriba del arco. */
    internal fun stopPlay(team: Int) {
        val owner = handler.owner
        if (owner != null) {
            releaseBall(owner)
            world.ball.vel.set(owner.vel.x * 0.4f, 0.5f, owner.vel.z * 0.4f)
        }
        for (p in players) {
            p.holdTime = -1f
            p.guardPress = -1f
            if (p.grounded && !p.prone) p.begin(Move.NONE)
        }
        clearShot()
        passes.reset()
        aerial.reset()
        match.stop(team)
    }

    private fun stepRules() {
        val owner = handler.owner
        when {
            match.clockExpired && owner != null && owner.grounded -> {
                feedback.show("TIEMPO", if (match.possession == 0) Tone.BAD else Tone.GOOD)
                stopPlay(1 - match.possession)
            }
            match.pickupOverdue -> setupCheck(match.possession)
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
            val k = 1.9f / d
            p.place(
                MathUtils.lerp(target.pos.x, Court.HOOP_X, k) + if (i >= attackers.size) 1.2f * i else 0f,
                MathUtils.lerp(target.pos.z, Court.HOOP_Z, k)
            )
            p.mark = target
        }
        clearShot()
        passes.reset()
        aerial.reset()
        handler.give(attackers[0])
        touched(attackers[0])
        autoSwitch.reset()
        if (team == 0) onTeamReceived(attackers[0]) else if (controlled != null) takeControl(defenders[0])
        ai.reset()
    }

    companion object {
        const val TEAM = 3
        const val TAP_TIME = 0.18f
        const val DUNK_GREEN = 0.075f
        private val CHECK_X = floatArrayOf(0f, -5.4f, 5.4f)
        private val CHECK_Z = floatArrayOf(9.1f, 6.6f, 6.6f)
        private const val PUMP_COOLDOWN = 0.35f
        private const val FEINT_COOLDOWN = 0.5f
        private const val CONTEST_RANGE = 1.3f
        private const val DUNK_FRONT_COS = 0.6f
        /** De cerca el mismo error de muñeca desvía mucho menos el balón: se compensa con más ganancia. */
        private const val CLOSE_GAIN = 2.3f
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
        private const val GOALTEND_RADIUS = 1.2f
        private const val FAST_BALL = 6.5f
        private const val CLEAN_STEAL = 0.26f

        private const val STEAL_START = 0.07f
        private const val STEAL_END = 0.15f
        private const val STEAL_DURATION = 0.22f
        private const val STEAL_RECOVERY = 0.45f
        private const val STEAL_REACH = 0.64f
        private const val SHIELD_RADIUS = 0.42f
        private const val SEPARATION_RATE = 0.20f
        private const val MAX_SEPARATION_STEP = 0.012f
        private const val SHOVE_SPEED = 0.8f
        private const val BODY_ABSORPTION = 0.15f
        private const val BODY_FRICTION = 0.35f

        /** Carrera del receptor hacia el balón que ya viaja, y cuánto la matiza el stick. */
        private const val MEET_GAIN = 0.8f
        private const val MEET_STICK = 0.35f
        private const val NO_REACH = 1e6f
    }
}
