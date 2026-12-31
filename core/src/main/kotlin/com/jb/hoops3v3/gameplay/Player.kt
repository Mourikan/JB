package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Intención continua de un jugador. La escriben por igual el táctil y la IA. */
class PlayerInput {
    var moveX = 0f
    var moveZ = 0f

    /** Postura baja: defensiva, o protegiendo el balón con el cuerpo. */
    var body = false

    /** MARCA mantenida: el desplazamiento defensivo es automático. */
    var lock = false

    fun clear() {
        moveX = 0f
        moveZ = 0f
        body = false
        lock = false
    }
}

enum class Move {
    NONE,

    /** TIRO pulsado con los pies en el suelo: aún puede ser finta o tiro. */
    GATHER,
    PUMP_FAKE,
    JUMP_SHOT,
    DUNK,

    /** Bandeja en carrera. */
    LAYUP,

    /** Gancho corto sin carrera bajo el aro. */
    HOOK,

    /** Balón recogido en pleno salto para soltarlo en el descenso. */
    CLUTCH,

    /** Gesto de pase al tablero. */
    LOB,

    /** En el aire hacia un pase para rematarlo. */
    OOP,
    PASS,

    /** Ofrece el balón a un compañero que cruza. */
    HANDOFF,

    /** Cambio de mano; el gesto concreto está en [Player.dribble]. */
    CROSSOVER,

    /** Amago de freno: pecho arriba y a arrancar otra vez. */
    HESI,

    STEP_BACK,
    JAB,

    /** De espaldas al aro: un pie clavado y paso largo con el otro hacia el lado libre, con el balón ya recogido. */
    DROP_STEP,
    STEAL,

    /** Salto vertical con brazos arriba: tapón o rebote. */
    BLOCK,

    /** Falta dura: se abraza al rival. */
    FOUL
}

/** Lo que hace un jugador sin balón mientras no ejecuta ninguna acción. Lo escribe la IA; la animación lo muestra. */
enum class OffBall {
    NONE,

    /** En su puesto con línea limpia: pide el balón. */
    CALL,

    /** Amaga a un lado y corta explosivo. */
    V_CUT,

    /** Cambia de puesto sin perder de vista el balón. */
    REPOSITION,

    /** Defensa lejos del balón: cuerpo entre su marca y el pase, brazo en la línea. */
    DENY,

    /** Continúa hacia el aro tras bloquear, con la mano arriba pidiendo el pase. */
    ROLL
}

/**
 * Repertorio del botón FINTA botando. [time]: segundos del gesto entero, en dos tiempos: engaño hacia el lado falso hasta
 * [LOAD] y quiebre al lado real, con el balón ya en la mano nueva desde [EXIT].
 */
enum class Dribble(val time: Float) {
    CROSSOVER_FRONT(0.58f), BETWEEN_THE_LEGS(0.58f), BEHIND_THE_BACK(0.58f), HESI_PULL(0.58f), STEP_BACK(0.58f),

    /** El balón sale empujado hacia fuera como si se perdiera y la otra mano lo arranca al lado contrario. */
    SHAMMGOD(0.62f);

    companion object {
        /** Fracción del gesto en que acaba el engaño, a los 0.24 s, y empieza el quiebre. */
        const val LOAD = 0.414f

        /** Fracción en que el balón ya está en la mano nueva y el cuerpo sale disparado. */
        const val EXIT = 0.80f
    }
}

/** Cinemática y acciones de un jugador. Humano e IA comparten exactamente estas leyes. */
class Player(val index: Int, val team: Int, var attributes: Attributes = Attributes()) {
    /** Falso si no juega este partido o ya fue retirado de la cancha. */
    var active = true
    var fouls = 0
    var ejected = false

    /** Rival asignado en defensa. */
    var mark: Player? = null

    /** Duración de la pulsación de SALTO pendiente de decidir entre salto y falta; -1 = ninguna. */
    var guardPress = -1f

    var offBall = OffBall.NONE

    /** Hacia dónde quiere mirar sin balón; a cero, decide [stepYaw]. */
    val face = Vector3()

    /** Un defensor ya tocó el balón en este tiro: el contacto posterior es limpio. */
    var contested = false

    /** Posición de los pies; `y` es la altura de salto. */
    val pos = Vector3()
    val prevPos = Vector3()
    val vel = Vector3()
    val accel = Vector3()
    val input = PlayerInput()

    var yaw = MathUtils.PI
        internal set
    var grounded = true
        private set
    var airTime = 0f
        private set
    private var jumpSpeed = JUMP_SPEED
    val apexTime: Float get() = jumpSpeed / Court.GRAVITY

    val forward = Vector3(0f, 0f, -1f)
    val right = Vector3(1f, 0f, 0f)

    var move = Move.NONE
        private set
    var moveTime = 0f
        private set

    /** Dirección efectiva de marcha: la del stick o la de la marca automática. */
    var wishX = 0f
    var wishZ = 0f

    /** Marca perdida tras comerse un cambio de dirección o una finta. */
    var lockLost = 0f

    /** Instante óptimo de suelta, medido desde el despegue. */
    var optimalAir = APEX_TIME
        private set
    var clutched = false
        private set
    var clutchSide = 1f
        private set

    /** Mano que bota: +1 derecha, -1 izquierda. */
    var handSide = 1f

    /** Lado del último jab step. */
    var jabSide = 1f

    /** Ya botó en esta posesión: se acabó la triple amenaza. */
    var hasDribbled = false

    /** Tiempo desde que se pulsó TIRO y duración real de la pulsación (-1 = dedo abajo). */
    var pressClock = 0f
    var holdTime = -1f

    /** Instante de [pressClock] en que empezó la pulsación vigente (segundo toque en el aire). */
    var pressBase = 0f

    var shotCooldown = 0f
    var feintCooldown = 0f
    var pickupLock = 0f

    /** Fuera de balance tras fallar un robo. */
    var recovery = 0f

    /** Extensión horizontal del brazo que clava. */
    var armReach = DUNK_BODY_OFFSET
        private set

    /** Tiempo a salvo de otro ankle breaker; sobrevive a los saques. */
    var ankleCooldown = 0f

    /** Suela patinando: el cambio de dirección del rival le pilló a contrapié. */
    var slip = 0f

    /** Vencido por una finta o un paso atrás: hasta que se rehace apenas estorba el tiro. */
    var beaten = 0f

    /** Dónde quedará el balón que bota respecto a él, y en cuántos segundos; cero si no hay bote en el aire. */
    val tether = Vector3()
    var tetherTime = 0f

    /** Radianes por segundo a los que gira su rumbo. */
    var turning = 0f
        private set
    private var lastWishX = 0f
    private var lastWishZ = 0f

    /** El balón de la finta ya está en la palma: hasta entonces el engaño no pasa al quiebre. */
    var armed = true

    /** La finta en curso descolocó al defensor: al terminar sale el primer paso explosivo. */
    var opened = false

    /** Ya se comprobó si el defensor picaba en esta finta. */
    var sold = false

    /** Segundos que quedan del primer paso explosivo. */
    var firstStep = 0f
        private set

    /** Primeros pasos dados: la cámara y el polvo los celebran. Contador monótono. */
    var firstSteps = 0
        private set

    /** Botando con un defensor en el costado: hombro y brazo libre por medio, balón en la mano lejana. */
    var shield = false

    /** 0..1: un defensor plantado de frente se come el avance hacia ([wallX], [wallZ]), unitario. */
    var wall = 0f
    var wallX = 0f
    var wallZ = 0f

    /** Segundos que quedan de acusar un choque de cuerpos: absorbiéndolo con el balón o plantado como un muro. */
    var bumped = 0f

    /** Segundos que quedan de perder el control del balón, de recomponerse de un choque en el aire y de pelear el rebote. */
    var jolted = 0f
    var jostled = 0f
    var boxing = 0f

    /** Hombro por el que se intenta rodear al que sella: +1 derecha. */
    var boxSide = 1f

    /** De espaldas a su defensor, metiéndolo hacia el aro; y segundos que le queda esa ventaja al levantarse. */
    var posting = false
    var posted = 0f

    /** Segundos desde que se soltó el stick tras una carrera; lo que manda es el frenazo, no la inercia de una finta. */
    var braking = 9f
        private set
    private var running = 0f

    /** Bote muerto: gira sobre el pie clavado en [pivotFoot]. */
    var pivoting = false
    val pivotFoot = Vector3()

    /** Pie clavado: +1 derecho, -1 izquierdo, 0 si aún está frenando. */
    var pivotSide = 0f
        private set

    /** Plantado haciendo de pantalla: los pies no se mueven. */
    var screening = false

    /** Segundos enganchado en una pantalla rival. */
    var snagged = 0f

    /** Pasándose el balón con su par antes del saque: no le quita la cara. */
    var checking = false

    /** Balón en el aire: sella a su rival con la espalda y la cadera. */
    var sealing = false

    /** Segundos que quedan con el rebote bajo el mentón y los codos fuera. */
    var chin = 0f

    /** Brazo arriba en la cara del tirador, 0..1; con él se frena a pasitos. */
    var closeout = 0f

    /** Entrada en dos pasos laterales, y hacia qué lado sale: +1 a la izquierda de su camino al aro. */
    var euro = false
        private set
    var euroSide = 1f
        private set
    private val euroWay = Vector3()
    private var euroSpeed = 0f

    /** Segundos en que el balón recogido por la finta aérea queda fuera del alcance del taponador. */
    var evading = 0f
        private set

    /** Salto lateral a la línea de un pase. */
    var reaching = false
        private set

    /** Saltó a taponar y le han rectificado en el aire: ese manotazo ya está gastado. */
    var fooled = false
        internal set

    /** Aterrizaje pesado de un tapón: el cuerpo sigue un paso más. */
    var heavy = 0f
        private set

    // Paso de alcance del robo.
    private val lungeWay = Vector3()
    private val lungeCarry = Vector3()
    private var lungeLength = 0f

    /** Hacia dónde empuja ese choque, en el mundo. */
    var bumpX = 0f
    var bumpZ = 0f

    /** Hacia dónde mira al pasar. */
    var aimX = 0f
    var aimZ = 0f

    /** Última finta de bote. */
    var dribble = Dribble.CROSSOVER_FRONT
        private set

    /** Segundos desde la última finta de bote: encadenar no repite gesto. */
    var comboClock = 9f
        private set

    /** Tiro cayendo hacia atrás, lejos del defensor. */
    var fading = false
        private set

    /** Jugada de autor en curso; se apaga con el siguiente gesto. */
    var signature = Signature.NONE
        internal set

    /** Segundos que aguanta la muñeca arriba tras caer del triple de paso atrás. */
    var follow = 0f
        private set

    // Vuelta en el aire: de dónde sale, cuánto gira, en cuánto y desde cuándo.
    private var spinFrom = 0f
    private var spinTurn = 0f
    private var spinTime = 0f
    private var spinStart = 0f

    /** Radianes que ha girado el cuerpo en este paso por la vuelta: el balón gira con él. */
    var twirl = 0f
        private set
    val spinning: Boolean get() = spinTime > 0f

    /** Fracción de la vuelta ya dada. */
    val spun: Float get() = if (spinTime > 0f) MathUtils.clamp((airTime - spinStart) / spinTime, 0f, 1f) else 1f

    /** Bandeja por la línea de fondo que acaba al otro lado del aro. */
    var reverse = false
        private set

    /** Distancia al aro en el último despegue. */
    var leapDistance = 0f
        private set

    // Barra de tiro: el llenado es una parábola del tiempo de pulsación, como la subida del salto.
    private var meterStart = 0f
    private var meterSpan = 1f
    private val meterEase: Float get() = MathUtils.clamp(attributes.meterEase + if (move == Move.LAYUP || move == Move.HOOK) 0.12f else 0f, 0f, 0.8f)

    /** Llenado de la barra con [clock] segundos de pulsación: 1 en el ápice y más allá, sobrecarga. */
    fun fillAt(clock: Float): Float {
        val e = meterEase
        val u = max(0f, (clock - meterStart) / meterSpan)
        return if (u <= 1f) u * (1f + e - e * u) else 1f + (u - 1f) * (1f - e)
    }

    /** Pulsación con la que la barra llega a [fill]. */
    fun clockAt(fill: Float): Float = meterStart + meterSpan * share(fill)

    private fun share(fill: Float): Float {
        val e = meterEase
        return if (fill > 1f) 1f + (fill - 1f) / (1f - e) else (1f + e - sqrt((1f + e) * (1f + e) - 4f * e * fill)) / (2f * e)
    }

    /** Recalibra la barra para llegar a [fill] en [clock] sin que lo ya llenado dé un salto. */
    private fun tuneMeter(clock: Float, fill: Float, now: Float) {
        val from = share(now)
        meterSpan = (clock - pressClock) / max(share(fill) - from, 0.05f)
        meterStart = pressClock - from * meterSpan
    }

    /** Se pulsa TIRO: la barra empieza a cero. */
    fun startMeter() {
        meterStart = 0f
        meterSpan = GameSession.TAP_TIME + APEX_TIME
    }

    /** Dirección del último impulso explosivo. */
    val burst = Vector3()

    val speed: Float get() = sqrt(vel.x * vel.x + vel.z * vel.z)
    val hoopDistance: Float get() = Court.distanceToHoop(pos.x, pos.z)

    /** Velocidad de la finta en curso: 1 fresco, menos encadenando sin parar. */
    var pace = 1f

    /** Fase del gesto de bote en curso, 0..1. */
    val feint: Float get() = moveTime * pace / dribble.time

    /** Vendiendo un cambio de ritmo o de dirección con el balón. */
    val feinting: Boolean
        get() = move == Move.CROSSOVER || move == Move.HESI || move == Move.STEP_BACK || move == Move.JAB
    val balanced: Boolean get() = grounded && recovery <= 0f

    /** Gesto de tiro con el balón ya en el aire o subiendo. */
    val shooting: Boolean
        get() = move == Move.JUMP_SHOT || move == Move.DUNK || move == Move.LAYUP || move == Move.HOOK || move == Move.CLUTCH

    fun distanceTo(other: Player): Float {
        val dx = other.pos.x - pos.x
        val dz = other.pos.z - pos.z
        return sqrt(dx * dx + dz * dz)
    }

    fun place(x: Float, z: Float) {
        pos.set(x, 0f, z)
        prevPos.set(pos)
        vel.setZero()
        accel.setZero()
        input.clear()
        grounded = true
        move = Move.NONE
        moveTime = 0f
        handSide = 1f
        hasDribbled = false
        holdTime = -1f
        shotCooldown = 0f
        feintCooldown = 0f
        pickupLock = 0f
        recovery = 0f
        slip = 0f
        beaten = 0f
        opened = false
        firstStep = 0f
        pace = 1f
        shield = false
        wall = 0f
        bumped = 0f
        jolted = 0f
        jostled = 0f
        boxing = 0f
        evading = 0f
        reaching = false
        heavy = 0f
        posting = false
        posted = 0f
        pivoting = false
        pivotSide = 0f
        screening = false
        snagged = 0f
        sealing = false
        chin = 0f
        closeout = 0f
        signature = Signature.NONE
        follow = 0f
        spinTime = 0f
        twirl = 0f
        fooled = false
        euro = false
        euroSpeed = 0f
        hang = 0f
        fading = false
        reverse = false
        comboClock = 9f
        braking = 9f
        running = 0f
        guardPress = -1f
        contested = false
        airTime = 0f
        pressClock = 0f
        pressBase = 0f
        lockLost = 0f
        clutched = false
        armed = true
        wishX = 0f
        wishZ = 0f
        offBall = OffBall.NONE
        face.setZero()
        yaw = atan2(Court.HOOP_X - x, Court.HOOP_Z - z)
        updateAxes()
    }

    fun begin(next: Move) {
        move = next
        moveTime = 0f
        signature = Signature.NONE
        if (next != Move.LAYUP) stopEuro()
    }

    /** Doble paso lateral mientras se carga la bandeja: primero al lado contrario y luego, más largo, a [side]. */
    fun beginEuro(side: Float) {
        val d = max(hoopDistance, 0.1f)
        euro = true
        euroSide = side
        euroSpeed = 0f
        euroWay.set(-(Court.HOOP_Z - pos.z) / d * side, 0f, (Court.HOOP_X - pos.x) / d * side)
    }

    private fun stopEuro() {
        euro = false
        if (euroSpeed == 0f) return
        vel.mulAdd(euroWay, -euroSpeed)
        euroSpeed = 0f
    }

    /** Drop step hacia ([dx], [dz]). */
    fun beginDropStep(dx: Float, dz: Float) {
        begin(Move.DROP_STEP)
        burst.set(dx, 0f, dz).nor()
    }

    /** Impulso explosivo de crossover o step-back en la dirección dada. */
    fun beginBurst(next: Move, dirX: Float, dirZ: Float) {
        begin(next)
        if (next == Move.STEP_BACK) dribble = Dribble.STEP_BACK
        burst.set(dirX, 0f, dirZ).nor()
        comboClock = 0f
        sold = false
        opened = false
        firstStep = 0f
    }

    fun beginDribble(style: Dribble, dirX: Float, dirZ: Float) {
        beginBurst(if (style == Dribble.HESI_PULL) Move.HESI else Move.CROSSOVER, dirX, dirZ)
        dribble = style
    }

    fun jump(next: Move) {
        begin(next)
        reaching = false
        // El tapón y el rebote se cargan un instante en el suelo; el despegue lo da [step].
        if (next == Move.BLOCK) return
        // La carrera que llevaba al despegar se conserva entera hasta el aterrizaje.
        launch(JUMP_SPEED * attributes.spring)
    }

    /** Se lanza a la línea de un pase con velocidad ([vx], [vz]). */
    fun intercept(vx: Float, vz: Float) {
        begin(Move.BLOCK)
        launch(INTERCEPT_JUMP)
        reaching = true
        vel.x = vx
        vel.z = vz
    }

    /** Paso explosivo del robo: [length] metros hacia ([dx], [dz]), unitario. */
    fun lunge(dx: Float, dz: Float, length: Float) {
        lungeWay.set(dx, 0f, dz)
        lungeCarry.set(vel.x, 0f, vel.z).scl(LUNGE_CARRY)
        lungeLength = length
    }

    /** Acusa un golpe hacia (x, z), unitario. */
    fun shock(x: Float, z: Float) {
        bumped = BodyContactSystem.BUMP_TIME
        bumpX = x
        bumpZ = z
    }

    /** Tiro en suspensión; con [awayX], [awayZ] unitario se deja caer hacia ahí a [drift] m/s. */
    fun jumpToShoot(awayX: Float = 0f, awayZ: Float = 0f, drift: Float = FADE_SPEED) {
        jump(Move.JUMP_SHOT)
        fading = awayX != 0f || awayZ != 0f
        if (!fading) return
        vel.x = vel.x * 0.4f + awayX * drift
        vel.z = vel.z * 0.4f + awayZ * drift
    }

    /** Despega en parábola para que el balón llegue sobre el aro justo en el ápice. */
    fun jumpToDunk(jump: Float = DUNK_JUMP_SPEED) {
        begin(Move.DUNK)
        launch(jump * attributes.spring)
        val d = max(hoopDistance, 1e-3f)
        val k = (d - DUNK_BODY_OFFSET) / d / apexTime
        vel.x = (Court.HOOP_X - pos.x) * k
        vel.z = (Court.HOOP_Z - pos.z) * k
    }

    /** Vuelta entera hacia [side] en [time] segundos de vuelo, que termina de cara al aro. */
    fun spin(side: Float, time: Float) {
        // La carrera es una recta al aro: el rumbo final se conoce desde el despegue.
        var delta = (atan2(Court.HOOP_X - pos.x - vel.x * time, Court.HOOP_Z - pos.z - vel.z * time) - yaw) % MathUtils.PI2
        if (delta > MathUtils.PI) delta -= MathUtils.PI2
        if (delta < -MathUtils.PI) delta += MathUtils.PI2
        spinFrom = yaw
        spinTurn = delta + side * MathUtils.PI2
        spinTime = max(time, 0.1f)
        spinStart = airTime
    }

    /** Despega en persecución con velocidad ([vx], [vz]) y un punto más de salto. */
    fun chase(vx: Float, vz: Float) {
        jumpSpeed = max(jumpSpeed, CHASE_JUMP * attributes.spring)
        vel.x = vx
        vel.z = vz
    }

    /** Bandeja: conserva la carrera y llega en el ápice al costado del aro por el que entra. */
    fun jumpToLayup() {
        begin(Move.LAYUP)
        launch(JUMP_SPEED * attributes.spring)
        val rx = pos.x - Court.HOOP_X
        // Por la línea de fondo se deja con la mano contraria a la de la entrada.
        reverse = pos.z - Court.HOOP_Z < REVERSE_DEPTH && abs(rx) > 0.7f
        if (reverse) handSide = -handSide
        val rz = max(pos.z - Court.HOOP_Z, 0.35f)
        val r = sqrt(rx * rx + rz * rz)
        val gx = Court.HOOP_X + rx / r * LAYUP_RADIUS
        val gz = Court.HOOP_Z + rz / r * LAYUP_RADIUS
        val limit = MathUtils.clamp(speed + 0.6f, 2.2f, 5f)
        val vx = (gx - pos.x) / apexTime
        val vz = (gz - pos.z) / apexTime
        val v = sqrt(vx * vx + vz * vz)
        val k = if (v > limit) limit / v else 1f
        vel.x = vx * k
        vel.z = vz * k
    }

    /** Gancho rápido: salto corto casi vertical. */
    fun jumpToHook() {
        begin(Move.HOOK)
        launch(HOOK_JUMP_SPEED * attributes.spring)
    }

    /** Finta terminada: si el defensor picó y el usuario empuja el stick, sale el primer paso. */
    fun finishDribble() {
        if (opened && wishX * wishX + wishZ * wishZ > 0.09f) {
            firstStep = FIRST_STEP_TIME
            firstSteps++
        }
        opened = false
        begin(Move.NONE)
    }

    /** Despega en carrera hacia un balón que viene del tablero. */
    fun jumpToCatch(vx: Float, vz: Float) {
        begin(Move.OOP)
        launch(DUNK_JUMP_SPEED * attributes.spring)
        vel.x = vx
        vel.z = vz
    }

    /** Balón atrapado en el aire: el cuerpo sigue su inercia y el brazo se estira para clavar al pasar junto al aro. */
    fun catchToDunk(tapTime: Float) {
        begin(Move.DUNK)
        val dx = Court.HOOP_X - pos.x
        val dz = Court.HOOP_Z - pos.z
        val v = max(speed, 0.5f)
        val nearest = (dx * vel.x + dz * vel.z) / (v * v) - DUNK_BODY_OFFSET / v
        val slam = MathUtils.clamp(airTime + nearest, airTime + 0.10f, max(apexTime + 0.06f, airTime + 0.12f))
        val left = slam - airTime
        val ex = dx - vel.x * left
        val ez = dz - vel.z * left
        armReach = MathUtils.clamp(sqrt(ex * ex + ez * ez), 0.20f, MAX_ARM_REACH)
        pressClock = tapTime + airTime
        holdTime = tapTime + slam
        optimalAir = slam
    }

    fun beginClutch(optimal: Float, side: Float) {
        begin(Move.CLUTCH)
        clutched = true
        evading = EVADE_TIME
        hang = HANG_TIME
        optimalAir = optimal
        clutchSide = side
        // El reloj de la barra corre normal mientras el cuerpo se cuelga.
        tuneMeter(GameSession.TAP_TIME + optimal + HANG_TIME * (1f - HANG_PACE), ShotSolver.SWEET, min(fillAt(pressClock), 0.6f))
    }

    /** El dedo se levantó en el mismo instante del despegue: era una finta. */
    fun abortJump() {
        grounded = true
        pos.y = 0f
        vel.y = 0f
    }

    /** Segundos de suspensión extra que quedan. */
    private var hang = 0f

    private fun launch(speed: Float) {
        grounded = false
        hang = 0f
        evading = 0f
        fooled = false
        airTime = 0f
        jumpSpeed = speed
        clutched = false
        fading = false
        spinTime = 0f
        reverse = false
        leapDistance = hoopDistance
        if (move == Move.DUNK) {
            // El mate se suelta con el balón ya sobre el aro.
            tuneMeter(GameSession.TAP_TIME + apexTime, ShotSolver.SWEET, fillAt(pressClock))
        } else if (shooting) tuneMeter(GameSession.TAP_TIME + apexTime, 1f, fillAt(pressClock))
        optimalAir = if (shooting) clockAt(ShotSolver.SWEET) - GameSession.TAP_TIME else apexTime
        armReach = DUNK_BODY_OFFSET
        vel.y = speed
    }

    fun step(dt: Float, hasBall: Boolean, dribbling: Boolean, foe: Player, ball: Vector3, ballLoose: Boolean) {
        prevPos.set(pos)
        curve(dt)
        // El quiebre espera a que el bote llegue a la palma.
        val waits = !armed && (move == Move.CROSSOVER || move == Move.STEP_BACK) &&
            (moveTime + dt) * pace >= dribble.time * if (dribble == Dribble.SHAMMGOD) SHAMMGOD_LOAD else Dribble.LOAD
        if (!waits) moveTime += dt
        comboClock += dt
        shotCooldown = max(0f, shotCooldown - dt)
        feintCooldown = max(0f, feintCooldown - dt)
        pickupLock = max(0f, pickupLock - dt)
        recovery = max(0f, recovery - dt)
        slip = max(0f, slip - dt)
        beaten = max(0f, beaten - dt)
        bumped = max(0f, bumped - dt)
        jolted = max(0f, jolted - dt)
        jostled = max(0f, jostled - dt)
        boxing = max(0f, boxing - dt)
        evading = max(0f, evading - dt)
        follow = if (hasBall || !grounded) 0f else max(0f, follow - dt)
        heavy = max(0f, heavy - dt)
        snagged = max(0f, snagged - dt)
        if (wishX * wishX + wishZ * wishZ > 0.16f) {
            running += dt
            if (running > RUN_UP) braking = 0f
        } else {
            running = 0f
            braking += dt
        }
        if (grounded) chin = if (hasBall) max(0f, chin - dt) else 0f
        if (move == Move.BLOCK && grounded && moveTime >= BLOCK_LOAD) launch(JUMP_SPEED * BLOCK_SPRING * attributes.spring)
        firstStep = if (hasBall && grounded) max(0f, firstStep - dt) else 0f
        lockLost = max(0f, lockLost - dt)
        ankleCooldown = max(0f, ankleCooldown - dt)

        when {
            !grounded -> stepAir(dt)
            else -> {
                val x = vel.x
                val z = vel.z
                stepGround(dt, hasBall, dribbling)
                followBall(dt, x, z)
            }
        }
        stepYaw(dt, hasBall, foe, ball, ballLoose)
        turnOnPivot(dt)
        constrain()
    }

    /** El cuerpo gira alrededor del pie clavado: el pie no se mueve y el tronco describe el arco. */
    private fun turnOnPivot(dt: Float) {
        if (!pivoting) {
            pivotSide = 0f
            return
        }
        if (pivotSide == 0f) {
            if (speed > PLANT_SPEED) return
            // El contrario a la mano del balón.
            pivotSide = -handSide
            pivotFoot.set(pos).mulAdd(right, PIVOT_HALF * pivotSide)
        }
        val x = pivotFoot.x - right.x * PIVOT_HALF * pivotSide - pos.x
        val z = pivotFoot.z - right.z * PIVOT_HALF * pivotSide - pos.z
        val d = sqrt(x * x + z * z)
        val k = if (d > PIVOT_PACE * dt) PIVOT_PACE * dt / d else 1f
        pos.x += x * k
        pos.z += z * k
        vel.setZero()
    }

    /** Recorta el cambio de velocidad que dejaría el bote fuera del alcance del brazo y, si ya se escapa, va a por él. */
    private fun followBall(dt: Float, fromX: Float, fromZ: Float) {
        if (tetherTime <= 0f) return
        var x = tether.x - (vel.x - fromX) * tetherTime
        var z = tether.z - (vel.z - fromZ) * tetherTime
        var gap = sqrt(x * x + z * z)
        val excess = gap - max(TETHER, tether.len())
        if (excess > 0f) {
            val k = excess / (gap * tetherTime)
            vel.x += x * k
            vel.z += z * k
            x -= x * k * tetherTime
            z -= z * k * tetherTime
            gap -= excess
        }
        if (gap <= TETHER) return
        val need = 2f * (gap - TETHER) / (tetherTime * tetherTime)
        if (need < CHASE_ACCEL) return
        val pull = min(min(need, 2.5f * CHASE_ACCEL) * dt, (gap - TETHER) / tetherTime)
        vel.x += x / gap * pull
        vel.z += z / gap * pull
    }

    /** El cuerpo se dispara hacia [burst]: el quiebre de la finta. En el shammgod llega con el tirón, no con el engaño. */
    private val breaking: Boolean
        get() = (move == Move.CROSSOVER || move == Move.STEP_BACK) && feint < Dribble.EXIT &&
            moveTime * pace >= if (dribble == Dribble.SHAMMGOD) SHAMMGOD_YANK else Dribble.LOAD * dribble.time

    private fun stepGround(dt: Float, hasBall: Boolean, dribbling: Boolean) {
        var wantX = wishX
        var wantZ = wishZ
        var maxSpeed = if (hasBall) BALL_SPEED else MAX_SPEED
        var agility = if (dribbling) attributes.agility else 1f
        when {
            screening || pivoting -> {
                wantX = 0f
                wantZ = 0f
                agility = 1f
            }
            move == Move.GATHER || move == Move.PUMP_FAKE -> {
                // Gather en carrera hacia el aro conserva la inercia (entrada); si no, se planta.
                if (move == Move.GATHER && (euro || attackingRim())) agility = 0f
                wantX = 0f
                wantZ = 0f
            }
            move == Move.JAB || move == Move.STEP_BACK && armed && !breaking -> {
                wantX = 0f
                wantZ = 0f
                agility = 1f
            }
            move == Move.PASS || move == Move.HANDOFF || move == Move.LOB -> maxSpeed *= 0.45f
            // Enganchado en la pantalla: arrastra los pies hasta que la salva.
            snagged > 0f && !hasBall -> {
                maxSpeed *= SNAG_PACE
                agility = SNAG_AGILITY
            }
            move == Move.FOUL -> agility = 1.9f
            heavy > 0f && !hasBall -> agility = HEAVY_AGILITY
            recovery > 0f -> {
                maxSpeed *= 0.35f
                agility = 0.6f
            }
            // Clava el freno, se yergue y solo al final arranca.
            move == Move.HESI -> if (feint < Dribble.EXIT) maxSpeed *= 0.22f
            // Mientras carga la finta el cuerpo se sienta sobre el apoyo.
            move == Move.CROSSOVER -> if (armed && feint < Dribble.LOAD) {
                maxSpeed *= LOAD_PACE
                // Paso amagado de verdad: el cuerpo se va un palmo al lado falso.
                wantX = MathUtils.lerp(wantX, -burst.x, FALSE_STEP)
                wantZ = MathUtils.lerp(wantZ, -burst.z, FALSE_STEP)
            }
            input.body && hasBall -> maxSpeed = POST_SPEED
            shield && hasBall -> maxSpeed *= SHIELD_PACE
            input.body -> {
                maxSpeed = STANCE_SPEED * attributes.stance
                agility = attributes.stance
            }
        }
        // Llega al tirador frenando a pasitos cortos, con el brazo ya arriba.
        if (closeout > 0f && !hasBall) maxSpeed *= 1f - CLOSEOUT_BRAKE * closeout
        if (slip > 0f) agility = min(agility, SLIP_AGILITY)

        accel.setZero()
        if (move == Move.STEAL && moveTime < LUNGE_TIME) {
            val u = moveTime / LUNGE_TIME
            val v = lungeLength * MathUtils.PI / (2f * LUNGE_TIME) * sin(MathUtils.PI * u)
            vel.x = lungeWay.x * v + lungeCarry.x * (1f - u)
            vel.z = lungeWay.z * v + lungeCarry.z * (1f - u)
        } else if (move == Move.DROP_STEP) {
            val gain = min(BURST_ACCEL * dt, max(0f, DROP_SPEED - vel.dot(burst)))
            accel.set(burst).scl(gain / dt)
            vel.mulAdd(burst, gain)
        } else if (breaking) {
            val target = (if (move == Move.STEP_BACK) STEP_BACK_SPEED else CROSS_SPEED) * pace
            val along = vel.dot(burst)
            val gain = min(BURST_ACCEL * attributes.agility * dt, max(0f, target - along))
            accel.set(burst).scl(gain / dt)
            vel.mulAdd(burst, gain)
            if (move == Move.STEP_BACK) {
                // Elimina la deriva lateral para salir limpio hacia atrás.
                val lateral = 1f - 8f * dt
                val keep = vel.dot(burst)
                vel.x = burst.x * keep + (vel.x - burst.x * keep) * lateral
                vel.z = burst.z * keep + (vel.z - burst.z * keep) * lateral
            }
        } else {
            if (firstStep > 0f && move == Move.NONE) {
                maxSpeed = FIRST_STEP_SPEED
                agility = FIRST_STEP_DRIVE
            }
            if (wall > 0f && hasBall) {
                held.set(wantX, 0f, wantZ)
                if (leanOnWall(held)) agility = max(agility, 1f)
                wantX = held.x
                wantZ = held.z
            }
            val dx = wantX * maxSpeed - vel.x
            val dz = wantZ * maxSpeed - vel.z
            val diff = sqrt(dx * dx + dz * dz)
            if (diff > 1e-5f && agility > 0f) {
                val pushing = dx * vel.x + dz * vel.z >= 0f
                val limit = min(diff, (if (pushing) DRIVE_ACCEL else SHOE_FRICTION_ACCEL) * agility * dt)
                val ax = dx / diff * limit
                val az = dz / diff * limit
                vel.x += ax
                vel.z += az
                accel.set(ax / dt, 0f, az / dt)
            }
        }
        if (euro) stepEuro()
        brakeAtBounds(hasBall)
        pos.x += vel.x * dt
        pos.z += vel.z * dt
    }

    /** Un paso corto al lado falso y otro largo al bueno, sumados a la carrera que ya traía. */
    private fun stepEuro() {
        val u = moveTime / GameSession.TAP_TIME
        val wanted = when {
            move != Move.GATHER || u >= 1f -> 0f
            u < EURO_TURN -> -EURO_FIRST * sin(MathUtils.PI * u / EURO_TURN)
            else -> EURO_SECOND * sin(MathUtils.PI * (u - EURO_TURN) / (1f - EURO_TURN))
        }
        vel.mulAdd(euroWay, wanted - euroSpeed)
        euroSpeed = wanted
    }

    private val held = Vector3()

    /** El pecho del defensor manda: hacia él apenas se avanza y rozándolo no se escurre. */
    private fun leanOnWall(want: Vector3): Boolean {
        val into = want.x * wallX + want.z * wallZ
        if (into <= 0f) return false
        val sx = want.x - wallX * into
        val sz = want.z - wallZ * into
        want.set(wallX * into * (1f - wall) + sx * WALL_GRIP, 0f, wallZ * into * (1f - wall) + sz * WALL_GRIP)
        return true
    }

    /**
     * Lo que el cuerpo se va a apartar de su inercia en los próximos [time] segundos botando, con sus propias leyes de
     * aceleración: es el adelanto con el que la mano empuja el balón para encontrárselo a la vuelta.
     */
    fun predict(time: Float, out: Vector3): Vector3 {
        if ((move == Move.CROSSOVER || move == Move.STEP_BACK) && feint < Dribble.EXIT) {
            val start = if (dribble == Dribble.SHAMMGOD) SHAMMGOD_YANK else Dribble.LOAD * dribble.time
            val gain = max(0f, (if (move == Move.STEP_BACK) STEP_BACK_SPEED else CROSS_SPEED) * pace - vel.dot(burst))
            return out.set(burst).scl(ramp(gain, BURST_ACCEL * attributes.agility, time - max(0f, start - moveTime * pace) / pace))
        }
        val first = firstStep > 0f && move == Move.NONE
        out.set(wishX, 0f, wishZ).rotateRad(Vector3.Y, turning * time * 0.5f)
        if (wall > 0f) leanOnWall(out)
        out.scl(if (first) FIRST_STEP_SPEED else if (input.body) POST_SPEED else if (shield) BALL_SPEED * SHIELD_PACE else BALL_SPEED)
        out.sub(vel.x, 0f, vel.z)
        val gain = out.len()
        if (gain < 1e-3f) return out.setZero()
        val drive = if (out.x * vel.x + out.z * vel.z >= 0f) DRIVE_ACCEL else SHOE_FRICTION_ACCEL
        return out.scl(ramp(gain, drive * attributes.agility * if (first) FIRST_STEP_DRIVE else 1f, time) / gain)
    }

    /** Mide la curva que traza la carrera; un cambio brusco de rumbo no es una curva. */
    private fun curve(dt: Float) {
        val sin = wishZ * lastWishX - wishX * lastWishZ
        val cos = wishX * lastWishX + wishZ * lastWishZ
        lastWishX = wishX
        lastWishZ = wishZ
        val rate = if (cos > 0.05f) -MathUtils.atan2(sin, cos) / dt else 0f
        turning += ((if (abs(rate) < MAX_TURNING) rate else 0f) - turning) * min(12f * dt, 1f)
    }

    /** Metros que se ganan en [time] segundos acelerando a [rate] hasta sumar [gain] m/s. */
    private fun ramp(gain: Float, rate: Float, time: Float): Float {
        if (time <= 0f) return 0f
        val full = gain / rate
        return if (time < full) 0.5f * rate * time * time else gain * (time - 0.5f * full)
    }

    /** Avanza hacia el aro, de frente y a ritmo de entrada. */
    fun drivingToHoop(): Boolean {
        val dx = Court.HOOP_X - pos.x
        val dz = Court.HOOP_Z - pos.z
        val d = sqrt(dx * dx + dz * dz)
        val v = speed
        if (d > DRIVE_RANGE || d < 0.45f || v < DUNK_MIN_SPEED) return false
        // Ángulo frontal: nunca desde detrás del tablero.
        if (-dz / d < DUNK_FRONTAL_COS) return false
        return (vel.x * dx + vel.z * dz) / (d * v) > DUNK_AIM_COS
    }

    /** Llega al aro con la carrera que ya trae y la fuerza de la última zancada. */
    val canDunk: Boolean
        get() = hoopDistance < DUNK_RANGE && drivingToHoop() && (hoopDistance - DUNK_BODY_OFFSET) / DUNK_APEX_TIME < speed + LAST_STRIDE

    /** Se acerca al aro con ritmo desde cualquier ángulo: la carrera se conserva para bandeja o clavada. */
    fun attackingRim(): Boolean {
        val d = hoopDistance
        val v = speed
        if (d > DRIVE_RANGE || v < LAYUP_MIN_SPEED || pos.z < Court.HOOP_Z - 0.3f) return false
        return (vel.x * (Court.HOOP_X - pos.x) + vel.z * (Court.HOOP_Z - pos.z)) / (max(d, 0.01f) * v) > LAYUP_AIM_COS
    }

    /** Con balón nadie pisa la línea; sin él se puede salir a salvar un balón hasta la reja. */
    private fun brakeAtBounds(hasBall: Boolean) {
        val maxAbsX = if (hasBall) Court.HALF_WIDTH - LINE_MARGIN else MAX_X
        val minZ = if (hasBall) LINE_MARGIN else MIN_Z
        val maxAbsZ = if (hasBall) Court.LENGTH - LINE_MARGIN else MAX_Z
        val exitX = if (vel.x > 0f) maxAbsX - pos.x else maxAbsX + pos.x
        val exitZ = if (vel.z > 0f) maxAbsZ - pos.z else pos.z - minZ
        val maxX = sqrt(2f * BOUNDS_BRAKING * exitX.coerceAtLeast(0f))
        val maxZ = sqrt(2f * BOUNDS_BRAKING * exitZ.coerceAtLeast(0f))
        vel.x = MathUtils.clamp(vel.x, -maxX, maxX)
        vel.z = MathUtils.clamp(vel.z, -maxZ, maxZ)
    }

    private fun stepAir(dt: Float) {
        accel.setZero()
        var dt = dt
        if (hang > 0f) {
            // La finta aérea se cuelga: el arco es el mismo, recorrido más despacio.
            hang -= dt
            dt *= HANG_PACE
        }
        airTime += dt
        if (move == Move.DUNK && airTime > apexTime) {
            // Las manos en el aro frenan el cuerpo.
            val v = speed
            val k = if (v > 1e-4f) max(0f, 1f - RIM_GRIP * dt / v) else 0f
            vel.x *= k
            vel.z *= k
        }
        pos.x += vel.x * dt
        pos.z += vel.z * dt
        pos.y = jumpSpeed * airTime - 0.5f * Court.GRAVITY * airTime * airTime
        vel.y = jumpSpeed - Court.GRAVITY * airTime
        if (pos.y <= 0f && airTime > 0.05f) {
            pos.y = 0f
            vel.y = 0f
            grounded = true
            spinTime = 0f
            if (signature == Signature.STEPBACK_FADE_SIGNATURE) follow = FOLLOW_TIME
            if (move == Move.BLOCK && !reaching) heavy = HEAVY_TIME
            if (jostled > 0f) heavy = HEAVY_TIME
            reaching = false
            fooled = false
            if (move == Move.BLOCK || move == Move.OOP) begin(Move.NONE)
        }
    }

    private fun stepYaw(dt: Float, hasBall: Boolean, foe: Player, ball: Vector3, ballLoose: Boolean) {
        val moving = wishX * wishX + wishZ * wishZ > 0.01f
        var tx = Court.HOOP_X - pos.x
        var tz = Court.HOOP_Z - pos.z
        var rate = 9f
        twirl = 0f
        if (spinning && !grounded) {
            // Arranca y frena suave: es el cuerpo entero el que gira.
            val u = spun
            val next = spinFrom + spinTurn * (0.35f * u + 0.65f * u * u * (3f - 2f * u))
            twirl = next - yaw
            if (abs(twirl) > MathUtils.PI) twirl -= MathUtils.PI2 * sign(twirl)
            yaw = next
            if (u >= 1f) spinTime = 0f
            updateAxes()
            return
        }
        when {
            move == Move.CROSSOVER || move == Move.HANDOFF -> return
            move == Move.LAYUP -> rate = 6f
            move == Move.PASS && aimX * aimX + aimZ * aimZ > 0.01f -> {
                tx = aimX
                tz = aimZ
                rate = 16f
            }
            move == Move.FOUL -> {
                tx = ball.x - pos.x
                tz = ball.z - pos.z
                rate = 16f
            }
            move == Move.JUMP_SHOT || move == Move.HOOK || move == Move.DUNK || move == Move.CLUTCH || move == Move.LOB ||
                move == Move.OOP || move == Move.GATHER ||
                move == Move.PUMP_FAKE || move == Move.STEP_BACK || move == Move.DROP_STEP -> rate = if (posted > 0f) 9f else 14f
            checking -> {
                tx = foe.pos.x - pos.x
                tz = foe.pos.z - pos.z
                rate = 14f
            }
            !hasBall && face.len2() > 0.01f -> {
                tx = face.x
                tz = face.z
                rate = 11f
            }
            pivoting && moving -> {
                // El stick lleva el tronco: el balón queda al otro lado del cuerpo.
                tx = wishX
                tz = wishZ
                rate = PIVOT_TURN
            }
            sealing -> {
                // Giro seco: la espalda y la cadera contra el rival.
                tx = pos.x - foe.pos.x
                tz = pos.z - foe.pos.z
                rate = 13f
            }
            hasBall && input.body -> {
                // Espalda contra el defensor.
                tx = pos.x - foe.pos.x
                tz = pos.z - foe.pos.z
            }
            hasBall && shield && moving && grounded -> {
                // Avanza de costado, con el hombro entre el defensor y el balón.
                val gap = max(distanceTo(foe), 0.01f)
                tx = wishX - (foe.pos.x - pos.x) / gap * SHIELD_TURN
                tz = wishZ - (foe.pos.z - pos.z) / gap * SHIELD_TURN
                rate = 7f
            }
            hasBall && moving && grounded -> {
                tx = wishX
                tz = wishZ
                rate = 8f
            }
            hasBall -> rate = 5f
            ballLoose -> {
                tx = ball.x - pos.x
                tz = ball.z - pos.z
            }
            !input.body && moving && speed > 2f && sqrt((ball.x - pos.x).let { it * it } + (ball.z - pos.z).let { it * it }) > 3.2f -> {
                tx = wishX
                tz = wishZ
            }
            else -> {
                tx = ball.x - pos.x
                tz = ball.z - pos.z
            }
        }
        if (tx * tx + tz * tz < 1e-4f) return
        var delta = (atan2(tx, tz) - yaw) % MathUtils.PI2
        if (delta > MathUtils.PI) delta -= MathUtils.PI2
        if (delta < -MathUtils.PI) delta += MathUtils.PI2
        yaw += MathUtils.clamp(delta, -rate * dt, rate * dt)
        if (abs(yaw) > MathUtils.PI2) yaw %= MathUtils.PI2
        updateAxes()
    }

    /** De frente a [other], sin esperar al giro. */
    fun lookAt(other: Player) {
        yaw = MathUtils.atan2(other.pos.x - pos.x, other.pos.z - pos.z)
        updateAxes()
    }

    private fun updateAxes() {
        forward.set(sin(yaw), 0f, cos(yaw))
        right.set(-forward.z, 0f, forward.x)
    }

    /** Límites de la reja y poste del aro. También se llama tras empujones entre cuerpos. */
    fun constrain() {
        if (abs(pos.x) > MAX_X) {
            pos.x = MathUtils.clamp(pos.x, -MAX_X, MAX_X)
            vel.x = 0f
        }
        if (pos.z < MIN_Z || pos.z > MAX_Z) {
            pos.z = MathUtils.clamp(pos.z, MIN_Z, MAX_Z)
            vel.z = 0f
        }
        val dx = pos.x
        val dz = pos.z - Court.POLE_Z
        val d = sqrt(dx * dx + dz * dz)
        val minDist = Court.POLE_RADIUS + BODY_RADIUS
        if (d < minDist) {
            val nx = if (d > 1e-4f) dx / d else 0f
            val nz = if (d > 1e-4f) dz / d else 1f
            pos.x = nx * minDist
            pos.z = Court.POLE_Z + nz * minDist
            val vn = vel.x * nx + vel.z * nz
            if (vn < 0f) {
                vel.x -= vn * nx
                vel.z -= vn * nz
            }
        }
    }

    /** Centro del hitbox de cada mano con los brazos arriba. [side]: -1 izquierda, +1 derecha. */
    fun raisedHand(side: Float, out: Vector3): Vector3 =
        if (signature == Signature.BLOCK_CHASEDOWN_PIN) out.set(pos).mulAdd(forward, CHASE_ARM).mulAdd(right, 0.10f * side).add(0f, CHASE_REACH_Y, 0f)
        else out.set(pos).mulAdd(forward, HAND_FORWARD).mulAdd(right, 0.17f * side).add(0f, HAND_REACH_Y, 0f)

    companion object {
        const val JUMP_SPEED = 4.2f

        /** Carga del tapón con los pies en el suelo. */
        const val BLOCK_LOAD = 0.08f

        /** Lo que la carga añade al despegue. */
        private const val BLOCK_SPRING = 1.02f
        private const val INTERCEPT_JUMP = 2.7f

        /** Paso de alcance: dura esto y conserva parte de la carrera que traía. */
        const val LUNGE_TIME = 0.20f
        private const val LUNGE_CARRY = 0.35f

        /** Finta aérea: balón fuera de alcance, suspensión extra y a qué ritmo corre el arco mientras tanto. */
        const val EVADE_TIME = 0.22f
        private const val HANG_TIME = 0.26f
        private const val HANG_PACE = 0.70f

        /** Segundos de reloj que la suspensión añade al vuelo. */
        const val HANG_EXTRA = HANG_TIME * (1f - HANG_PACE)

        /** Persecución: despegue y brazo extendido hacia delante. */
        private const val CHASE_JUMP = 4.6f
        const val CHASE_ARM = 0.56f
        private const val CHASE_REACH_Y = 2.24f
        private const val FOLLOW_TIME = 0.45f

        /** Paso extra con el que se cae de un tapón. */
        private const val HEAVY_TIME = 0.26f
        private const val HEAVY_AGILITY = 0.55f

        /** Cuánto del rumbo se va al lado falso mientras se vende la finta. */
        private const val FALSE_STEP = 0.55f
        const val DUNK_JUMP_SPEED = 4.6f
        const val APEX_TIME = JUMP_SPEED / Court.GRAVITY
        const val DUNK_APEX_TIME = DUNK_JUMP_SPEED / Court.GRAVITY
        /** Sprint libre, trote sin balón, carrera botando y desplazamiento defensivo, en m/s. */
        const val MAX_SPEED = 4.05f
        const val JOG_SPEED = 2.55f
        const val BALL_SPEED = 3.30f
        const val STANCE_SPEED = 2.95f

        /** Primer paso tras una finta que descoloca. */
        const val FIRST_STEP_SPEED = 4.45f
        const val FIRST_STEP_TIME = 0.38f
        private const val FIRST_STEP_DRIVE = 2.2f
        const val BODY_RADIUS = 0.36f
        const val HAND_RADIUS = 0.24f
        const val HAND_REACH_Y = 2.34f

        /** Distancia horizontal cuerpo-aro en el ápice de la clavada. */
        const val DUNK_BODY_OFFSET = 0.36f
        const val DUNK_RANGE = 2.4f
        private const val DRIVE_RANGE = 3.5f
        private const val DUNK_MIN_SPEED = 1.8f
        private const val DUNK_FRONTAL_COS = 0.10f
        private const val DUNK_AIM_COS = 0.80f

        /** Alcance de la bandeja y del gancho, medidos en el despegue. */
        const val LAYUP_RANGE = 2.9f
        const val HOOK_RANGE = 1.85f
        private const val LAYUP_MIN_SPEED = 1.15f
        private const val LAYUP_AIM_COS = 0.45f
        private const val LAYUP_RADIUS = 0.78f
        private const val REVERSE_DEPTH = 0.75f
        private const val HOOK_JUMP_SPEED = 3.5f
        const val LAST_STRIDE = 1.2f

        /** Pivote: media anchura de apoyos, giro del tronco en rad/s y lo rápido que puede seguirle el cuerpo. */
        const val PIVOT_HALF = 0.15f
        private const val PIVOT_TURN = 5.2f
        private const val PIVOT_PACE = 1.6f
        private const val RUN_UP = 0.25f
        private const val PLANT_SPEED = 0.30f
        private const val DROP_SPEED = 3.1f

        /** Euro-step: velocidades laterales de cada paso y cuándo cambia de uno a otro. */
        private const val EURO_FIRST = 1.9f
        private const val EURO_SECOND = 3.3f
        private const val EURO_TURN = 0.36f
        private const val CLOSEOUT_BRAKE = 0.50f
        private const val SNAG_PACE = 0.45f
        private const val SNAG_AGILITY = 0.60f
        private const val RIM_GRIP = 22f
        private const val MAX_ARM_REACH = 0.72f
        private const val LINE_MARGIN = 0.25f

        /** Lo que queda del avance: cargando la finta y tapando el balón con el cuerpo. */
        private const val LOAD_PACE = 0.70f
        private const val SHIELD_PACE = 0.90f
        private const val SHIELD_TURN = 0.75f

        /** Lo que se desliza de costado quien empuja contra un muro. */
        private const val WALL_GRIP = 0.40f

        /** Instante en que la segunda mano arranca el balón. */
        const val SHAMMGOD_YANK = 0.29f
        /** Lo que el brazo estira para alcanzar un bote que se va. */
        private const val TETHER = 0.66f
        private const val CHASE_ACCEL = 9f
        private const val MAX_TURNING = 6f
        const val SHAMMGOD_LOAD = 0.16f
        private const val FADE_SPEED = 1.7f
        private const val BURST_ACCEL = 15f
        private const val CROSS_SPEED = 2.7f
        private const val STEP_BACK_SPEED = 3.1f

        private const val POST_SPEED = 1.45f
        const val DRIVE_ACCEL = 6.8f
        const val SHOE_FRICTION_ACCEL = 9f
        private const val SLIP_AGILITY = 0.55f
        private const val HAND_FORWARD = 0.34f

        private const val BOUNDS_BRAKING = 6f
        private const val MAX_X = Court.FENCE_X - 0.4f
        private const val MIN_Z = Court.FENCE_BACK_Z + 0.4f
        private const val MAX_Z = Court.FENCE_FRONT_Z - 0.4f
    }
}
