package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Juego de espaldas y de pies. Cerca de la pintura, quien empuja contra su defensor se gira y lo va metiendo hacia el aro a
 * base de cuerpo; de ahí sale con gancho, con fadeaway o con un drop step. Y quien ya botó y recoge el balón a dos manos se
 * queda con un pie clavado: pivota, pasa o tira, pero no vuelve a botar.
 */
class PostUpAndPivotSystem(private val session: GameSession) {
    /** Postes jugados, metros ganados empujando, drop steps y botes recogidos desde el inicio (telemetría). */
    var posts = 0
        private set
    var ground = 0f
        private set
    var dropSteps = 0
        private set
    var pickups = 0
        private set

    private var press = 0f

    fun reset() {
        press = 0f
        for (p in session.players) {
            p.posting = false
            p.posted = 0f
            p.pivoting = false
        }
    }

    /** Antes de mover a nadie, con las intenciones ya escritas. */
    fun step(dt: Float) {
        val owner = session.handler.owner
        for (p in session.players) {
            p.posted = max(0f, p.posted - dt)
            if (p !== owner) {
                p.posting = false
                p.pivoting = false
            }
        }
        if (owner == null || session.match.phase != Phase.LIVE_PLAY) {
            press = 0f
            owner?.posting = false
            owner?.pivoting = false
            return
        }
        val still = owner.move == Move.NONE || owner.move == Move.PUMP_FAKE
        owner.pivoting = session.handler.pivoting && owner.grounded && still
        backdown(dt, owner)
    }

    // ---------------------------------------------------------------- de espaldas

    private fun backdown(dt: Float, p: Player) {
        val foe = session.foeOf(p)
        val gap = max(foe.distanceTo(p), 0.01f)
        val d = max(p.hoopDistance, 0.01f)
        val slack = if (p.posting) HYSTERESIS else 0f
        val nx = (foe.pos.x - p.pos.x) / gap
        val nz = (foe.pos.z - p.pos.z) / gap
        val between = (nx * (Court.HOOP_X - p.pos.x) + nz * (Court.HOOP_Z - p.pos.z)) / d > BETWEEN
        val near = foe.active && foe.grounded && gap < FOE_RANGE + slack && d < RANGE + slack && d > UNDER_RIM && between
        if (!near || !p.grounded || !session.handler.dribbling || p.move != Move.NONE || session.match.mustClear) {
            press = 0f
            p.posting = false
            return
        }
        val into = p.input.moveX * nx + p.input.moveZ * nz
        if (!p.posting) {
            // El cuerpo ya de por medio, o empujar un momento contra el pecho del otro sin carrera.
            press = if (into > PUSHING && p.speed < WALKING) press + dt else 0f
            if (!(p.input.body && into > 0.1f) && press < PRESS_TIME) return
            p.posting = true
            posts++
        } else if (into < LEAVING) {
            p.posting = false
            press = 0f
            return
        }
        p.input.body = true
        p.posted = GRACE
        if (gap > CONTACT || into < 0.1f) return
        // Empuje de cadera: se nota más contra uno ligero o erguido que contra otro bien sentado.
        val force = PUSH_ACCEL * p.attributes.balance / foe.attributes.balance * if (foe.input.body) 0.85f else 1.15f
        val along = foe.vel.x * nx + foe.vel.z * nz
        val gain = min(force * dt, max(0f, BACKDOWN_SPEED - along))
        foe.vel.x += nx * gain
        foe.vel.z += nz * gain
        ground += max(0f, along) * dt
    }

    /** FINTA de espaldas: recoge, clava un pie y abre el otro por el lado que el defensor deja libre. */
    fun dropStep(p: Player) {
        val foe = session.foeOf(p)
        val d = max(p.hoopDistance, 0.01f)
        val hx = (Court.HOOP_X - p.pos.x) / d
        val hz = (Court.HOOP_Z - p.pos.z) / d
        val lateral = (foe.pos.x - p.pos.x) * -hz + (foe.pos.z - p.pos.z) * hx
        val stick = p.input.moveX * -hz + p.input.moveZ * hx
        val side = when {
            abs(stick) > 0.35f -> if (stick > 0f) 1f else -1f
            abs(lateral) > 0.04f -> if (lateral > 0f) -1f else 1f
            else -> p.handSide
        }
        dropSteps++
        p.posting = false
        p.posted = 0f
        session.handler.pickUp()
        p.beginDropStep(hx * 0.62f - hz * side * 0.78f, hz * 0.62f + hx * side * 0.78f)
        // Empujaba contra una espalda que de golpe ya no está.
        if (foe.balanced && foe.distanceTo(p) < FOE_RANGE) {
            foe.slip = max(foe.slip, 0.24f)
            foe.lockLost = max(foe.lockLost, 0.40f)
            foe.beaten = max(foe.beaten, 0.65f)
        }
    }

    /** Tiro que sale del poste: gancho hacia el aro, o fadeaway con el stick en contra. Nulo si no viene de ahí. */
    fun shotFrom(p: Player): Move? {
        if (!p.posting && p.posted <= 0f) return null
        val d = max(p.hoopDistance, 0.01f)
        val away = (p.input.moveX * (p.pos.x - Court.HOOP_X) + p.input.moveZ * (p.pos.z - Court.HOOP_Z)) / d
        return if (away > FADE_STICK || p.pos.z < Court.HOOP_Z - 0.5f) Move.JUMP_SHOT else Move.HOOK
    }

    // ---------------------------------------------------------------- bote muerto

    /** El portador deja de botar y agarra el balón a dos manos. */
    fun pickUp() {
        if (session.handler.owner?.hasDribbled != true || session.handler.pivoting) return
        session.handler.pickUp()
        pickups++
    }

    /** Euro-step: entrando a canasta con un defensor de ayuda plantado delante. Devuelve el lado libre, o 0. */
    fun euroSide(p: Player): Float {
        val d = p.hoopDistance
        if (d !in EURO_FROM..EURO_TO || !p.attackingRim()) return 0f
        val hx = (Court.HOOP_X - p.pos.x) / d
        val hz = (Court.HOOP_Z - p.pos.z) / d
        for (q in session.players) {
            if (q.team == p.team || !q.active || !q.grounded) continue
            val x = q.pos.x - p.pos.x
            val z = q.pos.z - p.pos.z
            val along = x * hx + z * hz
            val across = x * -hz + z * hx
            if (along !in EURO_NEAR..EURO_AHEAD || along > d + 0.2f || abs(across) > EURO_LANE) continue
            return if (abs(across) > 0.05f) (if (across > 0f) -1f else 1f) else MathUtils.clamp(p.handSide, -1f, 1f)
        }
        return 0f
    }

    companion object {
        /** Zona de poste: a menos de esto del aro y con el defensor pegado. */
        const val RANGE = 3.6f
        const val FOE_RANGE = 1.1f
        private const val HYSTERESIS = 0.25f
        private const val UNDER_RIM = 0.9f
        private const val BETWEEN = 0.25f
        private const val PUSHING = 0.55f
        private const val LEAVING = -0.30f
        private const val WALKING = 1.6f
        private const val PRESS_TIME = 0.20f

        /** Lo que dura la ventaja de estar de espaldas al levantarse a tirar. */
        private const val GRACE = 0.50f
        private const val CONTACT = 0.84f
        private const val PUSH_ACCEL = 9f
        private const val BACKDOWN_SPEED = 0.95f
        private const val FADE_STICK = 0.45f

        const val DROP_TIME = 0.34f
        private const val EURO_FROM = 1.3f
        private const val EURO_TO = 3.8f
        private const val EURO_NEAR = 0.45f
        private const val EURO_AHEAD = 2.3f
        private const val EURO_LANE = 0.90f
    }
}
