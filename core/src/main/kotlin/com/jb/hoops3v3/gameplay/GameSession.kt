package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.ai.OneVsOneAI
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import com.jb.hoops3v3.physics.ScoreDetector
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** Duelo 1v1 completo a paso fijo de 240 Hz. No depende de render ni de entrada táctil. */
class GameSession(seed: Int = 1) {
    val world = PhysicsWorld()
    val human = Player(0)
    val rival = Player(1)
    val players = arrayOf(human, rival)
    val handler = BallHandler(world)
    val match = MatchManager()
    val feedback = Feedback()
    private val detector = ScoreDetector()
    private val solver = ShotSolver()
    val aerial = AerialMoves(this, world)
    private val ai = OneVsOneAI(this, rival, human, seed)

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
    private var takeoffDistance = 0f
    private var shotIsDunk = false
    private var shotIsOop = false
    private var hoopHitsSeen = 0
    private var floorHitsSeen = 0
    private var biteAnnounced = false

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

    fun foeOf(p: Player): Player = players[1 - p.index]
    fun hasBall(p: Player) = handler.owner === p

    fun restart() {
        match.restart(0)
        setupCheck(0)
    }

    fun update(frameTime: Float) {
        accumulator += min(max(frameTime, 0f), Court.MAX_FRAME_TIME)
        while (accumulator >= Court.DT) {
            step(Court.DT)
            accumulator -= Court.DT
        }
        alpha = accumulator / Court.DT
    }

    // ---------------------------------------------------------------- acciones

    private val playing: Boolean get() = match.phase == Phase.LIVE || match.phase == Phase.MADE

    /** TIRO con balón; SALTO sin él. */
    fun pressPrimary(p: Player) {
        if (!p.grounded && hasBall(p)) {
            if (pressClutch(p)) p.pressBase = p.pressClock
            return
        }
        if (!playing || !p.balanced) return
        if (hasBall(p)) {
            val busy = p.move == Move.GATHER || p.move == Move.PUMP_FAKE || p.move == Move.LOB
            if (busy || p.shotCooldown > 0f) return
            handler.hold()
            p.begin(Move.GATHER)
            p.pressClock = 0f
            p.pressBase = 0f
            p.holdTime = -1f
            biteAnnounced = false
        } else if (p.move == Move.NONE && !aerial.tryOop(p)) {
            p.jump(Move.BLOCK)
        }
    }

    /** [held]: duración real de la pulsación. Por debajo de [TAP_TIME] es una finta de tiro. */
    fun releasePrimary(p: Player, held: Float) {
        if (!hasBall(p) || p.holdTime >= 0f) return
        when (p.move) {
            Move.GATHER -> p.holdTime = max(held, 0f)
            Move.JUMP_SHOT, Move.DUNK, Move.CLUTCH -> {
                if (held < TAP_TIME && p.airTime < 0.035f && p.move != Move.CLUTCH) {
                    p.abortJump()
                    startPumpFake(p)
                } else {
                    p.holdTime = p.pressBase + max(held, 0f)
                }
            }
            else -> Unit
        }
    }

    /** Segundo toque de TIRO o FINTA en el aire: rectifica (double-clutch). */
    fun pressClutch(p: Player): Boolean {
        if (!playing || !hasBall(p) || !aerial.clutch(p, foeOf(p))) return false
        p.holdTime = -1f
        if (p === human) feedback.show("RECTIFICA", Tone.NEUTRAL)
        return true
    }

    /** TABLERO: autopase contra el cuadro. */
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

    /** Si la inercia del defensor va en contra del cambio, la suela patina. */
    private fun wrongFoot(attacker: Player, dirX: Float, dirZ: Float) {
        val d = foeOf(attacker)
        if (!d.grounded || d.distanceTo(attacker) > 2.4f) return
        if (d.vel.x * dirX + d.vel.z * dirZ > -0.7f) return
        slide(d)
        if (attacker === human) feedback.show("FINTA", Tone.GOOD)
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
        if (!p.input.lock || hasBall(p) || match.phase != Phase.LIVE) return
        val foe = foeOf(p)
        val boxingOut = handler.state == BallState.LOOSE && world.ball.pos.y > 1.6f && aerial.lob == null
        if (!hasBall(foe) && !boxingOut) return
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
        ai.step(dt)
        if (!playing) for (p in players) p.input.clear()

        val loose = handler.state == BallState.LOOSE
        for (p in players) {
            val mine = hasBall(p)
            steer(p)
            p.step(dt, mine, mine && handler.dribbling, foeOf(p), ball.pos, loose)
        }
        resolveBodies()
        handler.step(dt, handler.owner?.let { foeOf(it) })
        for (p in players) stepMove(p, dt)
        for (p in players) tryBlock(p)
        for (p in players) if (aerial.stepCatch(p)) finishCatch(p)
        aerial.step(dt)
        world.step(dt, handler.ballFree)
        if (handler.state == BallState.LOOSE) stepLooseBall() else landingVisible = false
        stepRules()
    }

    private fun stepMove(p: Player, dt: Float) {
        when (p.move) {
            Move.GATHER -> {
                p.pressClock += dt
                if (p.holdTime in 0f..TAP_TIME) startPumpFake(p)
                else if (p.pressClock >= TAP_TIME) takeOff(p)
            }
            Move.PUMP_FAKE -> {
                val foe = foeOf(p)
                if (!biteAnnounced && foe.move == Move.BLOCK && foe.distanceTo(p) < 2.4f) {
                    biteAnnounced = true
                    if (p === human) feedback.show("FINTA", Tone.GOOD)
                }
                if (p.moveTime >= BallHandler.PUMP_TIME) finishWithBall(p)
            }
            Move.JUMP_SHOT, Move.DUNK, Move.CLUTCH -> stepAirShot(p, dt)
            Move.LOB -> if (p.moveTime >= AerialMoves.LOB_GESTURE) stepLob(p)
            Move.CROSSOVER -> if (p.moveTime > 0.22f) p.begin(Move.NONE)
            Move.STEP_BACK -> if (p.moveTime > 0.32f) p.begin(Move.NONE)
            Move.JAB -> if (p.moveTime > 0.28f) p.begin(Move.NONE)
            Move.STEAL -> stepSteal(p)
            Move.NONE, Move.BLOCK, Move.OOP -> Unit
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
        if (d.grounded && gap < 2.2f && (d.vel.x * dx + d.vel.z * dz) / gap > 0.8f) slide(d)
    }

    private fun stepLob(p: Player) {
        p.begin(Move.NONE)
        if (!hasBall(p)) return
        if (!aerial.throwLob(p)) {
            handler.resume()
            return
        }
        handler.release()
        detector.reset()
        shooter = null
        shotValue = 1
        shotIsDunk = false
        shotIsOop = false
        shotLive = false
        shotPending = false
        trail = true
        hoopHitsSeen = world.hoopHits
        floorHitsSeen = world.floorHits
        p.pickupLock = 0.35f
        if (p === human) feedback.show("TABLERO", Tone.NEUTRAL)
    }

    /** Alguien atrapó el pase en el aire: de ahí directo a la clavada. */
    private fun finishCatch(p: Player) {
        if (p.index != match.possession) match.onSecured(p)
        handler.secure(p)
        takeoffDistance = p.hoopDistance
        p.catchToDunk(TAP_TIME)
        landingVisible = false
    }

    private fun finishWithBall(p: Player) {
        p.begin(Move.NONE)
        p.holdTime = -1f
        if (hasBall(p)) handler.resume()
    }

    private fun takeOff(p: Player) {
        takeoffDistance = p.hoopDistance
        if (p.canDunk) p.jumpToDunk() else p.jump(Move.JUMP_SHOT)
    }

    private fun stepAirShot(p: Player, dt: Float) {
        if (p.grounded) {
            finishWithBall(p)
            return
        }
        if (!hasBall(p)) return
        p.pressClock += dt
        val error = p.holdTime - TAP_TIME - (if (p.move == Move.DUNK) p.apexTime else p.optimalAir)
        // Soltar muy pronto deja un instante para el segundo toque que rectifica en el aire.
        val grace = if (p.move != Move.CLUTCH && !p.clutched && error < -RETAP_ERROR) RETAP_TIME else 0f
        if (p.holdTime >= 0f && p.pressClock >= p.holdTime + grace) {
            if (p.move == Move.DUNK) releaseDunk(p, error) else releaseShot(p, error)
        } else if (p.move == Move.DUNK && p.vel.y < 0f && touchesRim()) {
            // Bajó con el balón en la mano: el aro se lo arranca.
            startShot(p, dunk = true)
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

    /** Presión 0..1 del rival si está cerca con las manos arriba. */
    fun contestOn(p: Player): Float {
        val foe = foeOf(p)
        if (foe.move != Move.BLOCK || foe.grounded) return 0f
        val d = foe.distanceTo(p)
        return if (d >= CONTEST_RANGE) 0f else MathUtils.clamp((CONTEST_RANGE - d) / 0.6f, 0f, 1f)
    }

    private fun handicap(p: Player) = if (p.move == Move.CLUTCH) AerialMoves.CLUTCH_DIFFICULTY else 1f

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
        if (p.move == Move.CLUTCH) {
            // El gesto de muñeca cancela la inercia: exige más timing, pero clavado entra siempre.
            solver.launch(world.ball, p.vel, error, contest, contestSide(p), handicap(p), drift = 0f)
        } else {
            solver.launch(world.ball, p.vel, error, contest, contestSide(p))
        }
        startShot(p, dunk = false)
        trail = abs(error) <= green
        if (p === human) announceTiming(error, green)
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
            startShot(p, dunk = true)
            shotIsOop = oop
            trail = true
            if (oop) return
        } else {
            solver.launch(ball, p.vel, error * 0.5f, contestOn(p), contestSide(p))
            startShot(p, dunk = false)
        }
        if (p === human) announceTiming(error, DUNK_GREEN)
    }

    private fun announceTiming(error: Float, green: Float) {
        val ms = (error * 1000f).roundToInt()
        when {
            abs(error) <= green -> feedback.show("PERFECTO", Tone.GOOD)
            error < 0f -> feedback.show("PRONTO $ms MS", Tone.NEUTRAL)
            else -> feedback.show("TARDE +$ms MS", Tone.NEUTRAL)
        }
    }

    private fun startShot(p: Player, dunk: Boolean) {
        handler.release()
        detector.reset()
        shooter = p
        shotValue = ScoreDetector.valueFrom(takeoffDistance)
        shotIsDunk = dunk
        shotIsOop = false
        shotLive = true
        shotPending = true
        trail = false
        hoopHitsSeen = world.hoopHits
        floorHitsSeen = world.floorHits
        p.holdTime = -1f
        p.pickupLock = 0.3f
    }

    // ---------------------------------------------------------------- contacto entre jugadores

    private fun bodyRadius(p: Player) = when {
        p.input.body && hasBall(p) -> 0.42f
        p.input.body && handler.state == BallState.LOOSE -> 0.42f
        else -> Player.BODY_RADIUS
    }

    private fun bodyWeight(p: Player) = when {
        p.move == Move.DUNK && !p.grounded -> 3f
        p.input.body && hasBall(p) -> 3f
        p.input.body && handler.state == BallState.LOOSE -> 3f
        p.input.body -> 1.8f
        else -> 1f
    }

    /** Cápsulas verticales: separa la penetración y absorbe la velocidad de choque según el peso de cada apoyo. */
    private fun resolveBodies() {
        if (abs(human.pos.y - rival.pos.y) > 1.3f) return
        var nx = rival.pos.x - human.pos.x
        var nz = rival.pos.z - human.pos.z
        val d = sqrt(nx * nx + nz * nz)
        val minDist = bodyRadius(human) + bodyRadius(rival)
        if (d >= minDist) return
        if (d > 1e-4f) {
            nx /= d
            nz /= d
        } else {
            nx = 0f
            nz = 1f
        }
        val wh = bodyWeight(human)
        val wr = bodyWeight(rival)
        val shareHuman = wr / (wh + wr)
        val shareRival = 1f - shareHuman
        // Separación progresiva: al caer sobre el rival los cuerpos no se teletransportan.
        val overlap = min(minDist - d, MAX_SEPARATION_STEP)
        human.pos.add(-nx * overlap * shareHuman, 0f, -nz * overlap * shareHuman)
        rival.pos.add(nx * overlap * shareRival, 0f, nz * overlap * shareRival)
        val closing = (human.vel.x - rival.vel.x) * nx + (human.vel.z - rival.vel.z) * nz
        if (closing > 0f) {
            human.vel.add(-nx * closing * shareHuman, 0f, -nz * closing * shareHuman)
            rival.vel.add(nx * closing * shareRival, 0f, nz * closing * shareRival)
        }
        human.constrain()
        rival.constrain()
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
        if (p.moveTime in STEAL_START..STEAL_END && stealConnects(p)) {
            val victim = foeOf(p)
            val ball = world.ball
            handler.release()
            push.set(p.pos).sub(ball.pos)
            push.y = 0f
            push.nor()
            ball.vel.set(push).scl(2.6f).mulAdd(p.vel, 0.6f).add(0f, 1.2f, 0f)
            victim.pickupLock = 0.55f
            p.begin(Move.NONE)
            shotPending = false
            feedback.show("ROBO", if (p === human) Tone.GOOD else Tone.BAD)
        } else if (p.moveTime > STEAL_DURATION) {
            p.begin(Move.NONE)
            p.recovery = STEAL_RECOVERY
        }
    }

    private fun stealConnects(p: Player): Boolean {
        val victim = foeOf(p)
        if (handler.owner !== victim || !handler.exposed || match.inboundProtected) return false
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
        val foe = foeOf(p)
        val ball = world.ball
        val inHands = hasBall(foe) && !foe.grounded && (foe.move == Move.JUMP_SHOT || foe.move == Move.DUNK || foe.move == Move.CLUTCH)
        val inFlight = handler.state == BallState.LOOSE && shotLive && shooter === foe
        if (!inHands && !inFlight) return
        if (inFlight && ball.vel.y < 0f && ball.pos.y > 2.8f &&
            Court.distanceToHoop(ball.pos.x, ball.pos.z) < GOALTEND_RADIUS && !shotIsDunk
        ) return

        val reach = Player.HAND_RADIUS + Court.R_BALL
        if (p.raisedHand(1f, hand).dst2(ball.pos) > reach * reach &&
            p.raisedHand(-1f, hand).dst2(ball.pos) > reach * reach
        ) return

        // Desvío vectorial: rebote contra la mano más el impulso del cuerpo que salta.
        push.set(ball.pos).sub(hand)
        if (push.len2() < 1e-6f) push.set(p.forward) else push.nor()
        if (inHands) {
            handler.release()
            foe.holdTime = -1f
        }
        ball.vel.scl(0.15f).mulAdd(push, 2.4f).mulAdd(p.forward, 2.6f).mulAdd(p.vel, 0.4f).add(0f, 0.6f, 0f)
        ball.omega.scl(0.3f)
        shotLive = false
        shotPending = false
        trail = false
        foe.pickupLock = 0.5f
        p.pickupLock = 0.2f
        feedback.show("TAPÓN", if (p === human) Tone.GOOD else Tone.BAD)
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
            feedback.show("LADRILLO", if (shooter === human) Tone.BAD else Tone.NEUTRAL)
        }
        predictLanding(touchedHoop && !touchedFloor)
        tryPickup(touchedFloor)
    }

    private fun onBasket() {
        val scorer = match.possession
        val points = match.onBasket(shotValue)
        val tone = if (scorer == human.index) Tone.GOOD else Tone.BAD
        shotLive = false
        when {
            points == 0 -> feedback.show("NO VALE", Tone.NEUTRAL)
            shotIsOop && shotPending -> {
                feedback.show("ALLEY-OOP +$points", tone)
                feedback.shake(1.7f)
            }
            shotIsDunk && shotPending -> {
                feedback.show("CLAVADA +$points", tone)
                feedback.shake()
            }
            else -> feedback.show("CANASTA +$points", tone)
        }
        shotPending = false
        for (p in players) if (p.index != match.possession) p.input.body = false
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
        if (handler.looseTime < 0.08f || ball.vel.len2() > 100f) return
        if (shotLive && !(ball.vel.y < 0f && ball.pos.y < 2.6f)) return
        // Nadie toca el balón dentro del cilindro.
        if (ball.pos.y > 2.6f && Court.distanceToHoop(ball.pos.x, ball.pos.z) < Court.R_RIM + Court.R_BALL) return
        val a = pickupDistance(human)
        val b = pickupDistance(rival)
        if (a == NO_REACH && b == NO_REACH) return
        val p = if (a <= b) human else rival

        val rebound = !touchedFloor && match.phase == Phase.LIVE && shooter != null && !shotLive &&
            world.hoopHits != hoopHitsSeen
        val changed = match.onSecured(p)
        handler.secure(p)
        shotPending = false
        trail = false
        landingVisible = false
        shooter = null
        if (rebound) feedback.show("REBOTE", if (p === human) Tone.GOOD else Tone.BAD)
        else if (changed && p === human && feedback.age > 0.8f) feedback.show("TU BALÓN", Tone.GOOD)
    }

    private fun pickupDistance(p: Player): Float {
        if (!match.mayPickUp(p.index) || p.pickupLock > 0f || p.recovery > 0f) return NO_REACH
        val ball = world.ball.pos
        if (p.move == Move.BLOCK && !p.grounded) {
            val d = min(p.raisedHand(1f, hand).dst(ball), p.raisedHand(-1f, hand).dst(ball))
            return if (d < Player.HAND_RADIUS + Court.R_BALL + 0.06f) d else NO_REACH
        }
        if (!p.grounded || p.move != Move.NONE) return NO_REACH
        val dx = ball.x - p.pos.x
        val dz = ball.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        val reach = if (ball.y < 1.5f) 0.78f else if (ball.y < 2.25f) 0.55f else 0f
        return if (d < reach) d else NO_REACH
    }

    // ---------------------------------------------------------------- reglas

    private fun stepRules() {
        val owner = handler.owner
        if (match.clockExpired && owner != null) {
            feedback.show("VIOLACIÓN 12 S", if (owner === human) Tone.BAD else Tone.GOOD)
            setupCheck(1 - match.possession)
        } else if (match.pickupOverdue) {
            setupCheck(match.possession)
        }
    }

    /** Saque arriba: atacante fuera del arco, defensor entre él y el aro. */
    private fun setupCheck(attacker: Int) {
        match.startCheck(attacker)
        players[attacker].place(0f, 9.1f)
        players[1 - attacker].place(0f, 7.3f)
        handler.give(players[attacker])
        shooter = null
        shotLive = false
        shotPending = false
        trail = false
        landingVisible = false
        aerial.reset()
        ai.reset()
    }

    companion object {
        const val TAP_TIME = 0.18f
        const val DUNK_GREEN = 0.075f
        private const val PUMP_COOLDOWN = 0.35f
        private const val FEINT_COOLDOWN = 0.5f
        private const val CONTEST_RANGE = 1.3f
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
        private const val BOX_OUT_GAP = 0.70f
        private const val DUNK_WRIST_SPEED = 3.0f
        private const val GOALTEND_RADIUS = 1.2f

        private const val STEAL_START = 0.07f
        private const val STEAL_END = 0.15f
        private const val STEAL_DURATION = 0.22f
        private const val STEAL_RECOVERY = 0.45f
        private const val STEAL_REACH = 0.64f
        private const val SHIELD_RADIUS = 0.42f
        private const val MAX_SEPARATION_STEP = 0.025f
        private const val NO_REACH = 1e6f
    }
}
