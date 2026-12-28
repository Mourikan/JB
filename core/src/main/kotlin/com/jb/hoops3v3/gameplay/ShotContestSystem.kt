package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Lo tapado que sale un tiro y la franja verde que le toca. */
enum class Contest(val label: String, val greenFrom: Float, val greenTo: Float) {
    OPEN("ABIERTO", 0.87f, 0.99f), CONTESTED("PUNTEADO", 0.93f, 0.98f), SMOTHERED("OBSTACULIZADO", 0.96f, 0.98f);

    /** Bordes de la franja cuando el cansancio la deja en [scale] de su ancho, siempre en torno al punto dulce. */
    fun from(scale: Float) = ShotSolver.SWEET - (ShotSolver.SWEET - greenFrom) * scale

    fun to(scale: Float) = ShotSolver.SWEET + (greenTo - ShotSolver.SWEET) * scale

    fun green(fill: Float, scale: Float = 1f) = fill in from(scale)..to(scale)

    companion object {
        fun of(level: Float) = if (level < 0.20f) OPEN else if (level < 0.65f) CONTESTED else SMOTHERED
    }
}

/**
 * Punteo de 0 a 1 de cada tirador: distancia, sitio y manos del defensor que más estorba. Se sigue de forma continua desde
 * que se pulsa TIRO hasta que sale el balón, así la franja que ve el usuario es exactamente la que cuenta.
 */
class ShotContestSystem(private val session: GameSession) {
    private val levels = FloatArray(session.players.size)
    private val loading = BooleanArray(session.players.size)

    /** Brazo arriba de cada defensor, 0 abajo y 1 en la cara del tirador. */
    private val arms = FloatArray(session.players.size)

    /** Último tiro que salió: quién, cómo de tapado y hace cuánto. */
    var shooter: Player? = null
        private set
    var grade = Contest.OPEN
        private set
    var age = 9f
        private set

    fun reset() {
        shooter = null
        age = 9f
        loading.fill(false)
        arms.fill(0f)
    }

    fun level(p: Player): Float = if (loading[p.index]) levels[p.index] else measure(p)

    fun gradeOf(p: Player): Contest = Contest.of(level(p))

    /** El defensor tiene el brazo extendido hacia el tirador. */
    fun closingOut(q: Player): Boolean = arms[q.index] > 0f

    internal fun released(p: Player) {
        shooter = p
        grade = gradeOf(p)
        age = 0f
    }

    fun step(dt: Float) {
        age += dt
        val owner = session.handler.owner
        val aiming = owner != null && (owner.move == Move.GATHER || owner.move == Move.PUMP_FAKE || owner.shooting)
        for (q in session.players) {
            val up = aiming && owner!!.team != q.team && raises(q, owner)
            arms[q.index] = MathUtils.clamp(arms[q.index] + dt * if (up) ARM_RATE else -ARM_RATE, 0f, 1f)
            q.closeout = arms[q.index]
        }
        for (p in session.players) {
            val i = p.index
            if (p !== owner || !aiming) {
                loading[i] = false
                continue
            }
            val now = measure(p)
            levels[i] = if (loading[i]) levels[i] + MathUtils.clamp(now - levels[i], -LEVEL_RATE * dt, LEVEL_RATE * dt) else now
            loading[i] = true
        }
    }

    /** Sube la mano quien marca de verdad: la IA o el usuario con MARCA, cerca, de pie y mirándolo. */
    private fun raises(q: Player, p: Player): Boolean {
        if (!q.active || !q.grounded || q.move != Move.NONE || beaten(q)) return false
        if (q === session.controlled && !q.input.body && !q.input.lock) return false
        val d = q.distanceTo(p)
        return d < ARM_RANGE && (p.pos.x - q.pos.x) * q.forward.x + (p.pos.z - q.pos.z) * q.forward.z > 0.4f * d
    }

    private fun beaten(q: Player) = q.beaten > 0f || q.slip > 0f || q.recovery > 0f || q.lockLost > 0f

    private fun measure(p: Player): Float {
        var worst = 0f
        for (q in session.players) if (q.team != p.team && q.active) worst = max(worst, by(q, p))
        // El gancho mete el cuerpo entre el defensor y el balón.
        if (p.move == Move.HOOK) worst *= HOOK_COVER
        // El golpe en el aire descoloca la muñeca.
        return if (p.jostled > 0f) min(worst + InteractionContactSystem.AIR_CONTEST, 1f) else worst
    }

    private fun by(q: Player, p: Player): Float {
        val dx = q.pos.x - p.pos.x
        val dz = q.pos.z - p.pos.z
        val d = sqrt(dx * dx + dz * dz)
        if (d >= FREE) return 0f
        val near = when {
            d <= TIGHT -> 1f
            d <= TIGHT + 0.1f -> MathUtils.lerp(1f, MIDDLE, (d - TIGHT) / 0.1f)
            d <= FAR -> MathUtils.lerp(MIDDLE, EDGE, (d - TIGHT - 0.1f) / (FAR - TIGHT - 0.1f))
            else -> MathUtils.lerp(EDGE, 0f, (d - FAR) / (FREE - FAR))
        }
        val hoop = max(p.hoopDistance, 0.05f)
        val ahead = (dx * (Court.HOOP_X - p.pos.x) + dz * (Court.HOOP_Z - p.pos.z)) / (max(d, 0.05f) * hoop)
        val place = if (beaten(q)) BEHIND else if (q.fooled) FOOLED else MathUtils.lerp(BEHIND, 1f, MathUtils.clamp((ahead + 0.25f) / 0.85f, 0f, 1f))
        val hands = if (q.move == Move.BLOCK && !q.grounded) 1f else arms[q.index]
        val reach = MathUtils.clamp((FREE - d) / 0.4f, 0f, 1f)
        return MathUtils.clamp(near + HANDS * hands * reach, 0f, 1f) * place
    }

    companion object {
        private const val TIGHT = 0.9f
        private const val FAR = 2.1f
        private const val FREE = 2.3f
        private const val MIDDLE = 0.62f
        private const val EDGE = 0.22f

        /** Lo que pesa un defensor detrás o vencido. */
        private const val BEHIND = 0.15f

        /** Pasó de largo en el aire, pero su cuerpo sigue delante. */
        private const val FOOLED = 0.62f
        const val HANDS = 0.35f
        private const val HOOK_COVER = 0.7f
        private const val ARM_RANGE = 1.75f
        private const val ARM_RATE = 3.6f
        private const val LEVEL_RATE = 5f
    }
}
