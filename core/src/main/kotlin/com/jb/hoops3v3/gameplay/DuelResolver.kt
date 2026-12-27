package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.ai.Archetype
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max

enum class DuelResult { BLOCK_CLEAN, CONTEST_HEAVY, SHOT_CLEAN }

/**
 * Tiro contra tapón cuando el usuario es uno de los dos. Humano e IA pasan por las mismas dos cuentas y se comparan en el
 * instante de la suelta, sin azar. El resultado se aplica como impulso sobre el balón del motor de 240 Hz.
 */
class DuelResolver(private val session: GameSession) {
    /** Puntería del toque en el anillo; -1 si el usuario no lo ha tocado en este tiro. */
    private var tapped = -1f
    private var target: Player? = null
    private val aim = Vector3()

    /** Último duelo resuelto. */
    var result: DuelResult? = null
        private set
    var shotQuality = 0f
        private set
    var blockQuality = 0f
        private set
    var blocker: Player? = null
        private set

    /** Distancia de la palma al balón en el último tapón resuelto. */
    var palmGap = 0f
        private set

    /** Resultados de cada clase desde el inicio. */
    val counts = IntArray(DuelResult.entries.size)

    /** Calidades impuestas al próximo duelo por las pruebas; negativas, las de verdad. */
    internal var trialShot = -1f
    internal var trialBlock = -1f

    internal fun reset() {
        tapped = -1f
        target = null
        result = null
        blocker = null
    }

    /** El resultado de [q] contra el tiro en vuelo ya está decidido: su mano no vuelve a contar. */
    internal fun decided(q: Player) = result != null && blocker === q

    /** Con el balón aún en las manos de [p], lo que haga [q] se juzgará en la suelta. */
    internal fun governs(q: Player, p: Player) =
        (p === session.controlled || q === session.controlled) && (tapped >= 0f && target === p || disputes(q, p))

    /** [q] puede estorbar de verdad el tiro de [p]: cerca y entre él y el aro. */
    fun disputes(q: Player, p: Player): Boolean {
        if (!q.active || q.team == p.team) return false
        val d = q.distanceTo(p)
        if (d >= RANGE) return false
        val hoop = p.hoopDistance
        if (d < 0.05f || hoop < UNDER_RIM) return true
        val dx = q.pos.x - p.pos.x
        val dz = q.pos.z - p.pos.z
        return (dx * (Court.HOOP_X - p.pos.x) + dz * (Court.HOOP_Z - p.pos.z)) / (d * hoop) > FRONT_COS
    }

    // ---------------------------------------------------------------- ventana

    internal fun step() {
        val clutch = session.clutch
        val p = session.handler.owner
        val me = session.controlled ?: return
        // Pasado el instante en que aún podía ser un amago, el tiro va en serio.
        val rising = p != null && (p.move == Move.GATHER && p.pressClock > COMMITTED || p.shooting && p.holdTime < 0f)
        if (clutch.isOpen(ClutchKind.BLOCK) || clutch.isOpen(ClutchKind.PRESSURE)) {
            if (!rising || p !== clutch.attacker) clutch.close() else clutch.point.set(session.world.ball.pos)
        } else if (rising && clutch.kind == null && tapped < 0f) {
            if (p!!.team != me.team) {
                if (me.balanced && me.move == Move.NONE && disputes(me, p) && session.ai.untilRelease(p) > LEAST_NOTICE) {
                    clutch.begin(ClutchKind.BLOCK, p, me, session.world.ball.pos)
                }
            } else if (p === me && p.move == Move.GATHER) {
                val q = session.foeOf(p)
                if (disputes(q, p)) clutch.begin(ClutchKind.PRESSURE, p, q, session.world.ball.pos)
            }
        }
        val shooter = target ?: return
        if (p !== shooter || !p.shooting && p.move != Move.GATHER) {
            // Pasó, amagó o la perdió: el salto sigue su curso, la puntería no vale para otro tiro.
            target = null
            tapped = -1f
            return
        }
        chase(me, shooter)
    }

    /** El usuario ha tocado: salta ya, con la puntería de ese instante. */
    internal fun tap() {
        val p = session.clutch.attacker ?: return
        val me = session.clutch.defender ?: return
        tapped = session.clutch.precision()
        target = p
        session.clutch.close()
        me.guardPress = -1f
        me.jump(Move.BLOCK)
        chase(me, p)
    }

    /** Lleva la palma a donde estará el balón en la suelta. */
    private fun chase(me: Player, p: Player) {
        val left = max(session.ai.untilRelease(p), Court.DT)
        aim.set(session.world.ball.pos).mulAdd(p.vel, left)
        aim.y = if (left > 0.10f) RELEASE_HEIGHT else session.world.ball.pos.y
        me.leapFor(aim, left)
    }

    // ---------------------------------------------------------------- resolución

    /** Sale el tiro de [p] con la barra en [fill]. Nulo si el usuario no participa o nadie lo disputa. */
    internal fun release(p: Player, fill: Float): DuelResult? {
        result = null
        blocker = null
        val me = session.controlled ?: return null
        val ring = if (target === p) tapped else -1f
        var q: Player? = null
        var block = 0f
        if (p === me) {
            for (r in session.players) if (disputes(r, p)) {
                val b = blockOf(r, p, -1f)
                if (q == null || b > block) {
                    q = r
                    block = b
                }
            }
        } else if (p.team != me.team && (ring >= 0f || disputes(me, p))) {
            q = me
            block = blockOf(me, p, ring)
        }
        target = null
        tapped = -1f
        val rival = q ?: return null
        val resource = if (p.adjusted) ADJUST_BONUS else if (p.clutched || p.fading) RESOURCE_BONUS else 0f
        shotQuality = if (trialShot >= 0f) trialShot else shotQuality(fill, p.distanceTo(rival), resource)
        blockQuality = if (trialBlock >= 0f) trialBlock else block
        trialShot = -1f
        trialBlock = -1f
        blocker = rival
        val ball = session.world.ball.pos
        palmGap = minOf(rival.raisedHand(1f, aim).dst(ball), rival.raisedHand(-1f, aim).dst(ball))
        var outcome = judge(blockQuality, shotQuality)
        // Sin la palma en el balón no hay tapón: se queda en punteo.
        if (outcome == DuelResult.BLOCK_CLEAN && (rival.grounded || palmGap > PALM_REACH)) outcome = DuelResult.CONTEST_HEAVY
        result = outcome
        counts[outcome.ordinal]++
        return outcome
    }

    private fun blockOf(q: Player, p: Player, ring: Float): Float {
        val timing = when {
            ring >= 0f -> ring
            // El balón cambió de sitio con él en el aire, o venía vencido.
            q.fooled || q.beaten > 0f || q.slip > 0f || q.recovery > 0f -> 0f
            q.move == Move.BLOCK && !q.grounded -> 100f * MathUtils.clamp(1f - max(0f, abs(q.airTime - IDEAL_AIR) - 0.02f) / AIR_SPAN, 0f, 1f) *
                if (q === session.controlled) 1f else Archetype.of(q).rim
            else -> if (session.contest.closingOut(q)) HANDS_UP else 0f
        }
        val lift = 0.5f * MathUtils.clamp((q.attributes.spring - 0.97f) / 0.10f, 0f, 1f) + 0.5f * MathUtils.clamp(q.pos.y / FULL_JUMP, 0f, 1f)
        return blockQuality(timing, q.distanceTo(p), lift)
    }

    companion object {
        const val RANGE = 2.1f

        /** Coseno de 65°. */
        const val FRONT_COS = 0.4226f
        const val MARGIN = 12f
        const val PERFECT_FILL = 0.95f
        const val ADJUST_BONUS = 15f
        const val RESOURCE_BONUS = 10f

        /** Barra al tope: soltada aquí y sin tapón, el tiro es exacto. */
        const val GREEN_FROM = 0.92f
        const val GREEN_TO = 0.98f

        /** Del centro de la palma al del balón, lo que aún es tocarlo con la mano estirada. */
        const val PALM_REACH = 0.48f
        private const val UNDER_RIM = 0.9f

        /** Puntos que cuesta cada unidad de barra lejos del punto perfecto. */
        private const val FALL = 320f
        private const val COMMITTED = 0.11f
        private const val LEAST_NOTICE = 0.36f
        private const val RELEASE_HEIGHT = 3.15f
        private const val IDEAL_AIR = 0.30f
        private const val AIR_SPAN = 0.32f
        private const val HANDS_UP = 25f
        private const val FULL_JUMP = 0.85f

        /** Calidad del tiro: barra respecto al punto perfecto, hueco con el defensor y recurso empleado. */
        fun shotQuality(fill: Float, separation: Float, resource: Float): Float {
            val base = max(0f, 100f - FALL * abs(fill - PERFECT_FILL))
            return MathUtils.clamp(base + 15f * MathUtils.clamp((separation - 0.9f) / (RANGE - 0.9f), 0f, 1f) + resource, 0f, 100f)
        }

        /** Calidad del tapón: puntería del salto, cercanía y altura (0..1). */
        fun blockQuality(timing: Float, distance: Float, lift: Float): Float =
            MathUtils.clamp(timing + 15f * MathUtils.clamp(1f - (distance - 0.5f) / (RANGE - 0.5f), 0f, 1f) + 10f * lift, 0f, 100f)

        fun judge(block: Float, shot: Float) = when {
            block >= shot + MARGIN -> DuelResult.BLOCK_CLEAN
            block <= shot - MARGIN -> DuelResult.SHOT_CLEAN
            else -> DuelResult.CONTEST_HEAVY
        }
    }
}
