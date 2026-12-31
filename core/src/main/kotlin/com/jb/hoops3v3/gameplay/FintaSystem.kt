package com.jb.hoops3v3.gameplay

import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sqrt

/** Engaño en marcha de un atacante: hacia dónde quiere que se vaya su defensor. */
class FakeCommitSignal {
    var attacker: Player? = null
        internal set

    /** Lado falso, unitario en el mundo. */
    var falseX = 0f
        internal set
    var falseZ = 0f
        internal set

    /** Contador monótono: cada finta es una señal nueva. */
    var id = 0
        internal set

    /** Segundos desde que empezó el engaño. */
    var age = 9f
        internal set

    /** Lo que se le ve venir: 1 fresco, menos encadenando. */
    var sell = 1f
        internal set
}

/**
 * Fintas. En el suelo van en dos tiempos: engaño hasta [Dribble.LOAD], que manda una señal al defensor cercano para que
 * muerda el lado falso, y quiebre hacia el lado real. Quieto en triple amenaza, amago de tiro. En el aire, [adjust].
 */
class FintaSystem(private val session: GameSession) {
    /** Última señal enviada a cada jugador que defiende. */
    private val signals = Array(session.players.size) { FakeCommitSignal() }

    /** Señales emitidas, defensores que mordieron y fintas aéreas desde el inicio. */
    var sent = 0
        private set
    var bites = 0
        private set
    var adjusts = 0
        private set

    fun signalTo(defender: Player) = signals[defender.index]

    fun reset() {
        for (s in signals) {
            s.attacker = null
            s.age = 9f
        }
    }

    fun step(dt: Float) {
        for (s in signals) s.age += dt
    }

    /** El defensor se ha tragado el engaño. */
    internal fun onBite() {
        bites++
    }

    /** FINTA con el balón en las manos y los pies en el suelo. */
    fun ground(p: Player) {
        if (p.feintCooldown > 0f) return
        if (p.posting) {
            p.feintCooldown = COOLDOWN
            session.post.dropStep(p)
            return
        }
        val still = p.input.moveX * p.input.moveX + p.input.moveZ * p.input.moveZ < STILL * STILL
        // Quieto con el balón en las manos, con el bote muerto, o soltando el stick en carrera para frenar y recogerlo.
        val stops = still && session.handler.dribbling && p.speed > STOP_SPEED && p.braking < STOP_TIME
        if (session.handler.state == BallState.HELD && still || session.handler.pivoting || stops) {
            if (p.shotCooldown <= 0f) session.pumpFake(p)
            return
        }
        p.pace = session.balance.onFeint(p)
        p.feintCooldown = COOLDOWN / p.pace
        if (!p.hasDribbled) {
            p.jabSide = -p.jabSide
            p.begin(Move.JAB)
            signal(p, p.right.x * p.jabSide, p.right.z * p.jabSide)
            return
        }
        val awayX = p.pos.x - Court.HOOP_X
        val awayZ = p.pos.z - Court.HOOP_Z
        val d = max(sqrt(awayX * awayX + awayZ * awayZ), 1e-3f)
        val chained = p.comboClock < COMBO_TIME
        val style = choose(p, -awayX / d, -awayZ / d)
        if (style == Dribble.STEP_BACK) {
            p.beginBurst(Move.STEP_BACK, awayX, awayZ)
            session.handler.cross()
            signal(p, -p.burst.x, -p.burst.z)
            return
        }
        if (style == Dribble.HESI_PULL) {
            // Amaga el tiro: el engaño es que el defensor se yergue y sale hacia él.
            p.beginDribble(style, p.forward.x, p.forward.z)
            val foe = session.foeOf(p)
            val gap = max(foe.distanceTo(p), 0.01f)
            signal(p, (p.pos.x - foe.pos.x) / gap, (p.pos.z - foe.pos.z) / gap)
            return
        }
        // Lateral respecto a la línea al aro.
        val lx = awayZ / d
        val lz = -awayX / d
        val drift = p.vel.x * lx + p.vel.z * lz
        val foe = session.foeOf(p)
        val side = when (style) {
            // El cambio por la espalda sale por donde no está el defensor.
            Dribble.BEHIND_THE_BACK -> if ((foe.pos.x - p.pos.x) * lx + (foe.pos.z - p.pos.z) * lz > 0f) -1f else 1f
            // El resto, contra la inercia propia o, si no la hay, hacia la mano nueva.
            else -> if (abs(drift) > 0.45f) -sign(drift) else if ((p.right.x * lx + p.right.z * lz) * p.handSide > 0f) -1f else 1f
        }
        p.beginDribble(style, lx * side - awayX / d * AHEAD, lz * side - awayZ / d * AHEAD)
        session.signatures.onFeint(p, style, chained)
        session.handler.cross()
        signal(p, -lx * side, -lz * side)
    }

    /** Avisa al defensor más cercano del lado falso. */
    private fun signal(p: Player, x: Float, z: Float) {
        val d = session.foeOf(p)
        if (!d.active || d.distanceTo(p) > SIGNAL_RANGE) return
        val s = signals[d.index]
        s.attacker = p
        s.falseX = x
        s.falseZ = z
        s.age = 0f
        s.sell = p.pace
        s.id++
        sent++
    }

    /** Elige la finta por el stick, la carrera y el defensor. (toX, toZ): hacia el aro. */
    private fun choose(p: Player, toX: Float, toZ: Float): Dribble {
        val x = p.input.moveX
        val z = p.input.moveZ
        val advance = x * toX + z * toZ
        val lateral = abs(x * -toZ + z * toX)
        val foe = session.foeOf(p)
        val gap = if (foe.active) foe.distanceTo(p) else 9f
        val fx = foe.pos.x - p.pos.x
        val fz = foe.pos.z - p.pos.z
        val ahead = fx * toX + fz * toZ > 0.3f * gap
        val fleeing = -(x * fx + z * fz) / max(gap, 0.1f)
        // Encadenando, el gesto cambia siempre: repetir es telegrafiar.
        val chained = p.comboClock < COMBO_TIME
        val last = p.dribble
        return when {
            advance < -0.55f && lateral < 0.8f -> Dribble.STEP_BACK
            // Encadenando en carrera contra un defensor: el balón sale con una mano y lo arranca la otra.
            chained && advance > 0.35f && ahead && gap in 0.7f..2.4f && p.speed > 1.2f && last != Dribble.SHAMMGOD -> Dribble.SHAMMGOD
            // Pegado al defensor y con el stick en diagonal, el balón se esconde tras la espalda.
            gap < HIDE_RANGE && ahead && advance > 0.3f && lateral > 0.3f && last != Dribble.BEHIND_THE_BACK -> Dribble.BEHIND_THE_BACK
            advance > 0.45f && ahead && gap in 0.9f..2.6f && p.speed > 1.5f && last != Dribble.SHAMMGOD -> Dribble.SHAMMGOD
            p.speed > 1.8f && gap < 2.4f && (fleeing > 0.3f || lateral > 0.72f) -> Dribble.BEHIND_THE_BACK
            advance > 0.75f && gap in 1.1f..4f && p.speed > 1.15f && !(chained && last == Dribble.HESI_PULL) -> Dribble.HESI_PULL
            chained && last == Dribble.BETWEEN_THE_LEGS -> if (p.speed > 0.9f) Dribble.BEHIND_THE_BACK else Dribble.CROSSOVER_FRONT
            gap < 1.9f && lateral < 0.5f || chained && last == Dribble.CROSSOVER_FRONT -> Dribble.BETWEEN_THE_LEGS
            else -> Dribble.CROSSOVER_FRONT
        }
    }

    // ---------------------------------------------------------------- en el aire

    /** En vuelo con el balón aún en las manos y cerca del aro: FINTA pasa a llamarse AJUSTE. */
    fun canAdjust(p: Player) = !p.grounded && session.hasBall(p) && p.leapDistance < ADJUST_RANGE && session.aerial.canClutch(p)

    /** AJUSTE: recoge el balón, lo cambia de lado y deja que la muñeca lo suelte sola en la caída. */
    fun adjust(p: Player): Boolean {
        if (!session.pressClutch(p)) return false
        soften(p)
        return true
    }

    /** Suelta automática, suave y en plena caída. */
    internal fun soften(p: Player) {
        p.holdTime = p.clockAt(SOFT_FILL)
    }

    internal fun onAdjust(p: Player) {
        adjusts++
        // Quien ya iba lanzado al balón se queda sin él: no puede frenar en el aire.
        for (q in session.players) if (q.team != p.team && q.move == Move.BLOCK && !q.grounded && q.distanceTo(p) < FOOL_RANGE) q.fooled = true
        session.feedback.show(if (p.signature == Signature.LAYUP_JELLY_360) p.signature.label else "¡FINTA AÉREA!", session.toneFor(p.team))
    }

    companion object {
        const val SIGNAL_RANGE = 2.2f

        /** Despegues desde más lejos son tiros en suspensión corrientes. */
        const val ADJUST_RANGE = 5f

        /** La suelta automática es buena, no perfecta: en verde si está abierto o el taponador pasó de largo, y corta si sigue muy tapado. */
        private const val SOFT_FILL = 0.94f

        /** Hasta dónde un taponador en vuelo se traga la rectificación. */
        private const val FOOL_RANGE = 1.7f
        private const val STILL = 0.30f
        private const val STOP_SPEED = 1.2f
        private const val STOP_TIME = 0.40f
        private const val COOLDOWN = 0.60f
        private const val COMBO_TIME = 2.1f
        private const val HIDE_RANGE = 1.5f

        /** Lo que el quiebre lateral avanza hacia el aro. */
        private const val AHEAD = 0.35f
    }
}
