package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Jugadas de autor. Salen solas cuando la situación las pide, con los botones de siempre y para los dos equipos. */
enum class Signature(val label: String) {
    NONE(""),

    /** Carril limpio: vuelta entera en el aire con el balón al pecho y mate. */
    DUNK_360_SPIN("¡MATE 360!"),

    /** Carril limpio: molino con el brazo extendido. */
    DUNK_WINDMILL_EXTREME("¡MOLINO!"),

    /** A una mano por encima de un defensor plantado en la pintura. */
    DUNK_POSTERIZER("¡POSTERIZADO!"),

    /** AJUSTE en una bandeja punteada: giro, cambio de mano y extensión fina de muñeca. */
    LAYUP_JELLY_360("JELLY 360"),

    /** FINTA encadenada en carrera: saca el balón con una mano y lo arranca con la otra. */
    SHAMMGOD_BREAK("¡SHAMMGOD!"),

    /** Tapón en persecución que estampa el balón contra el tablero. */
    BLOCK_CHASEDOWN_PIN("¡CHASEDOWN!"),

    /** Paso atrás y triple cayendo hacia atrás, con la muñeca sostenida. */
    STEPBACK_FADE_SIGNATURE("STEP-BACK");

    val dunk: Boolean get() = this == DUNK_360_SPIN || this == DUNK_WINDMILL_EXTREME || this == DUNK_POSTERIZER
}

/** Decide cuándo una acción corriente se convierte en jugada de autor. Sin azar: carril, distancias, velocidad y energía. */
class SignatureMoves(private val session: GameSession) {
    /** Veces que ha salido y que ha llegado a puerto cada una desde el inicio (telemetría, y lo que vigila el render). */
    val started = IntArray(Signature.entries.size)
    val finished = IntArray(Signature.entries.size)

    /** Última terminada con éxito y dónde. */
    var last = Signature.NONE
        private set
    val point = Vector3()

    /** Contador monótono de las terminadas. */
    var total = 0
        private set

    /** Defensor sobre el que vuela cada atacante. */
    private val victims = arrayOfNulls<Player>(session.players.size)
    private val bumped = BooleanArray(session.players.size)

    /** Último mate de exhibición de cada uno: no repite dos veces seguidas. */
    private val shown = Array(session.players.size) { Signature.NONE }

    fun reset() {
        victims.fill(null)
        bumped.fill(false)
    }

    private fun begin(p: Player, s: Signature) {
        p.signature = s
        started[s.ordinal]++
    }

    /** La jugada de [p] ha conectado. */
    internal fun complete(p: Player, s: Signature) {
        finished[s.ordinal]++
        last = s
        point.set(session.world.ball.pos)
        total++
        if (s != Signature.STEPBACK_FADE_SIGNATURE) session.feedback.show(s.label, session.toneFor(p.team))
    }

    // ---------------------------------------------------------------- mates

    /** Defensor en pie más cercano por delante, a menos de [FRONT] metros y en el camino al aro. */
    private fun ahead(p: Player): Player? {
        val d = max(p.hoopDistance, 0.01f)
        val hx = (Court.HOOP_X - p.pos.x) / d
        val hz = (Court.HOOP_Z - p.pos.z) / d
        var best: Player? = null
        var nearest = FRONT
        for (q in session.players) {
            if (q.team == p.team || !q.active) continue
            val x = q.pos.x - p.pos.x
            val z = q.pos.z - p.pos.z
            val gap = sqrt(x * x + z * z)
            if (gap < nearest && x * hx + z * hz > 0.35f * gap) {
                nearest = gap
                best = q
            }
        }
        return best
    }

    /**
     * Le gana la ventana alta: llega lanzado y de frente contra un defensor de la pintura que aún tiene los pies en el
     * suelo, o que ya se ha comido una finta.
     */
    fun canPosterize(p: Player): Boolean {
        if (!p.canDunk || p.speed < POWER_SPEED || session.balance.rhythmStamina(p) < POWER_ENERGY) return false
        val foe = ahead(p) ?: return false
        if (foe.hoopDistance > PAINT) return false
        if (foe.beaten > 0f || foe.slip > 0f || foe.fooled) return true
        // Ya sentado y cargando el salto, o en el aire: esa ventana es suya.
        return foe.grounded && foe.move != Move.BLOCK && !foe.sealing
    }

    /** En el instante del despegue de un mate. */
    internal fun onDunk(p: Player) {
        val foe = ahead(p)
        victims[p.index] = null
        bumped[p.index] = false
        if (foe != null) {
            if (!canPosterize(p)) return
            victims[p.index] = foe
            p.jumpToDunk(POSTER_JUMP)
            // Quien ataca el aro con la posición ganada no comete falta ni la recibe por ese choque.
            p.contested = true
            begin(p, Signature.DUNK_POSTERIZER)
            return
        }
        if (session.balance.rhythmStamina(p) <= SHOW_ENERGY) return
        // De costado, la carrera ya trae media vuelta; de frente, el molino.
        val angled = abs(p.pos.x - Court.HOOP_X) > 0.45f * p.hoopDistance
        var kind = if (angled) Signature.DUNK_360_SPIN else Signature.DUNK_WINDMILL_EXTREME
        if (shown[p.index] == kind) kind = if (angled) Signature.DUNK_WINDMILL_EXTREME else Signature.DUNK_360_SPIN
        shown[p.index] = kind
        p.jumpToDunk(SHOW_JUMP)
        begin(p, kind)
        if (kind == Signature.DUNK_360_SPIN) p.spin(if (p.pos.x >= Court.HOOP_X) 1f else -1f, p.apexTime * SPIN_SHARE)
    }

    /** El brazo ya está arriba y de cara al aro: antes no hay mate que soltar. */
    internal fun loaded(p: Player) = !p.signature.dunk || p.airTime >= p.apexTime * READY_SHARE

    // ---------------------------------------------------------------- en el aire

    /** AJUSTE sobre una bandeja con el defensor encima. */
    internal fun onClutch(p: Player, from: Move) {
        if (from != Move.LAYUP || session.foeOf(p).distanceTo(p) > JELLY_RANGE) return
        val left = p.optimalAir - p.airTime + Player.HANG_EXTRA
        begin(p, Signature.LAYUP_JELLY_360)
        // La mano que suelta es la contraria al defensor.
        p.handSide = p.clutchSide
        if (left > FULL_TURN_TIME) p.spin(p.clutchSide, left - JELLY_REACH)
    }

    // ---------------------------------------------------------------- bote

    /** Encadenada, en carrera y con ritmo para venderla. */
    internal fun onFeint(p: Player, style: Dribble, chained: Boolean) {
        if (style == Dribble.SHAMMGOD && chained && p.pace >= 1f) begin(p, Signature.SHAMMGOD_BREAK)
    }

    /** Llega el tirón: el defensor se va físicamente al lado por el que se escapaba el balón. */
    internal fun onSell(p: Player): Boolean {
        if (p.signature != Signature.SHAMMGOD_BREAK) return false
        val d = session.foeOf(p)
        if (!d.active || !d.balanced || d.distanceTo(p) > BREAK_RANGE) return false
        d.vel.x -= p.burst.x * BREAK_PUSH
        d.vel.z -= p.burst.z * BREAK_PUSH
        d.slip = max(d.slip, 0.48f)
        d.lockLost = max(d.lockLost, 0.65f)
        d.beaten = max(d.beaten, 1f)
        complete(p, Signature.SHAMMGOD_BREAK)
        return true
    }

    // ---------------------------------------------------------------- tiro

    /** Paso atrás recién dado, con los pies fuera del arco. */
    fun canStepFade(p: Player) = p.dribble == Dribble.STEP_BACK && p.comboClock < STEP_WINDOW && p.hoopDistance > Court.THREE_POINT_RADIUS

    internal fun onJumpShot(p: Player): Boolean {
        if (!canStepFade(p)) return false
        val d = max(p.hoopDistance, 0.01f)
        p.jumpToShoot((p.pos.x - Court.HOOP_X) / d, (p.pos.z - Court.HOOP_Z) / d, DRIFT)
        begin(p, Signature.STEPBACK_FADE_SIGNATURE)
        return true
    }

    // ---------------------------------------------------------------- persecución

    private val meet = Vector3()

    /** Acaba de despegar a taponar: si viene lanzado por detrás contra una bandeja, va a cazarla al tablero. */
    internal fun onLeap(p: Player) {
        val owner = session.handler.owner ?: return
        if (owner.team == p.team || owner.move != Move.LAYUP && owner.move != Move.CLUTCH && !(owner.move == Move.GATHER && owner.attackingRim())) return
        if (owner.hoopDistance > CHASE_HOOP || p.speed < CHASE_SPEED || p.distanceTo(owner) > CHASE_RANGE) return
        // Por detrás o por el costado: si está entre él y el aro es un tapón corriente.
        val d = max(owner.hoopDistance, 0.01f)
        val x = p.pos.x - owner.pos.x
        val z = p.pos.z - owner.pos.z
        if (x * (Court.HOOP_X - owner.pos.x) + z * (Court.HOOP_Z - owner.pos.z) > 0.45f * d * p.distanceTo(owner)) return
        val left = if (owner.grounded) 0.25f + Player.APEX_TIME else owner.optimalAir - owner.airTime
        val time = MathUtils.clamp(left, 0.16f, 0.46f)
        // Donde estará la mano que deja el balón, menos el brazo extendido del perseguidor.
        meet.set(owner.pos).mulAdd(owner.vel, time).mulAdd(owner.forward, 0.30f)
        var tx = meet.x - p.pos.x
        var tz = meet.z - p.pos.z
        val far = max(sqrt(tx * tx + tz * tz), 0.01f)
        val run = max(far - Player.CHASE_ARM, 0f) / time
        tx /= far
        tz /= far
        if (tx * p.vel.x + tz * p.vel.z < 0.3f * p.speed) return
        val v = minOf(run, p.speed + CHASE_BOOST)
        p.chase(tx * v, tz * v)
        begin(p, Signature.BLOCK_CHASEDOWN_PIN)
    }

    /** Tapón logrado: si es de persecución, la palma estampa el balón contra el cristal. */
    internal fun pin(p: Player): Boolean {
        if (p.signature != Signature.BLOCK_CHASEDOWN_PIN) return false
        val ball = session.world.ball
        if (ball.pos.z < Court.BOARD_Z || ball.pos.z > Court.BOARD_Z + PIN_REACH || abs(ball.pos.x) > PIN_SIDE) return false
        // Punto del cristal al que lo empuja: dentro de la tabla y por encima de su canto de abajo.
        val depth = max(ball.pos.z - Court.BOARD_Z - Court.R_BALL, 0.02f)
        val time = depth / PIN_SPEED
        val x = MathUtils.clamp(ball.pos.x, -PIN_EDGE, PIN_EDGE)
        val y = MathUtils.clamp(ball.pos.y, Court.BOARD_MIN_Y + 0.14f, Court.BOARD_MAX_Y - 0.2f)
        ball.vel.set((x - ball.pos.x) / time, (y - ball.pos.y) / time, 0f).limit(PIN_SPEED)
        ball.vel.z = -PIN_SPEED
        ball.omega.setZero()
        complete(p, Signature.BLOCK_CHASEDOWN_PIN)
        return true
    }

    // ---------------------------------------------------------------- contacto

    /** El cuerpo del que clava se lleva por delante al que está debajo. */
    fun step() {
        val owner = session.handler.owner
        for (p in session.players) {
            if (p.signature != Signature.DUNK_POSTERIZER || p.grounded || bumped[p.index]) continue
            val q = victims[p.index] ?: continue
            if (p.airTime < 0.08f || q.distanceTo(p) > CRASH || owner !== p && p.airTime < 0.2f) continue
            bumped[p.index] = true
            val gap = max(q.distanceTo(p), 0.05f)
            val v = max(p.speed, 0.1f)
            // Sale despedido hacia un lado del camino, no debajo del aro.
            val side = if ((q.pos.x - p.pos.x) * p.vel.z - (q.pos.z - p.pos.z) * p.vel.x >= 0f) 1f else -1f
            val nx = (0.55f * p.vel.x + side * p.vel.z) / (1.14f * v)
            val nz = (0.55f * p.vel.z - side * p.vel.x) / (1.14f * v)
            q.vel.x += nx * CRASH_PUSH
            q.vel.z += nz * CRASH_PUSH
            q.beaten = max(q.beaten, 1f)
            q.slip = max(q.slip, 0.35f)
            if (!q.grounded) q.fooled = true
            session.contacts.crash(p, q, (q.pos.x - p.pos.x) / gap, (q.pos.z - p.pos.z) / gap)
        }
    }

    /** Atacante y defensor de un mate por encima: ese choque no lo desvía. */
    internal fun over(p: Player, q: Player) = p.signature == Signature.DUNK_POSTERIZER && !p.grounded && victims[p.index] === q

    companion object {
        /** Un defensor de frente a menos de esto cierra el carril, o acaba en el póster. */
        const val FRONT = 1.3f
        const val SHOW_ENERGY = 0.65f
        private const val POWER_ENERGY = 0.30f
        private const val POWER_SPEED = 2.35f
        private const val PAINT = 3.4f

        /** Despegue, en m/s: los mates de autor suben un poco más y duran lo que dura el gesto. */
        private const val SHOW_JUMP = 4.95f
        private const val POSTER_JUMP = 4.85f
        private const val SPIN_SHARE = 0.92f
        private const val READY_SHARE = 0.86f

        private const val JELLY_RANGE = 2.0f
        private const val FULL_TURN_TIME = 0.34f
        private const val JELLY_REACH = 0.15f

        private const val BREAK_RANGE = 2.2f
        private const val BREAK_PUSH = 2.1f

        private const val STEP_WINDOW = 1.45f
        private const val DRIFT = 0.95f

        private const val CHASE_HOOP = 3.0f
        private const val CHASE_SPEED = 2.0f
        private const val CHASE_RANGE = 2.6f
        private const val CHASE_BOOST = 1.9f
        private const val PIN_REACH = 1.0f
        private const val PIN_SIDE = 1.05f
        private const val PIN_EDGE = Court.BOARD_HALF_WIDTH - 0.10f
        const val PIN_SPEED = 7f

        private const val CRASH = 0.86f
        private const val CRASH_PUSH = 1.7f
    }
}
