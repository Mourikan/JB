package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Contactos entre dos cuerpos que hacen reaccionar a los dos a la vez. */
enum class Contact {
    /** Atacante en carrera contra un pecho plantado. */
    BUMP_DUEL,

    /** Dos cuerpos que se encuentran en el aire junto al aro sin tapón limpio. */
    AIR_BODY_CONTACT,

    /** Al atacante le tocan el balón y pierde el control. */
    STEAL_JOLT,

    /** Uno sella la pintura con la espalda y el otro intenta rodearle el hombro. */
    BOX_OUT_CLASH,

    /** El defensor del balón se estampa contra un bloqueo. */
    SCREEN_HIT
}

/** Reacciones físicas emparejadas. Todas mueven a los dos jugadores; el render, el sonido y el polvo salen de [last]. */
class InteractionContactSystem(private val session: GameSession) {
    /** Contactos de cada clase desde el inicio. */
    val counts = IntArray(Contact.entries.size)

    /** Contactos en total: contador monótono que vigila el render. */
    var total = 0
        private set
    var last = Contact.BUMP_DUEL
        private set
    var power = 0f
        private set
    val point = Vector3()

    private val aired = BooleanArray(session.players.size)
    private val clashRest = FloatArray(session.players.size)

    fun count(kind: Contact) = counts[kind.ordinal]

    fun reset() {
        aired.fill(false)
        clashRest.fill(0f)
        for (p in session.players) {
            p.jolted = 0f
            p.jostled = 0f
            p.boxing = 0f
        }
    }

    private fun record(kind: Contact, a: Player, b: Player, strength: Float, height: Float) {
        counts[kind.ordinal]++
        total++
        last = kind
        power = strength.coerceIn(0.2f, 1f)
        point.set(a.pos).add(b.pos).scl(0.5f).add(0f, height, 0f)
    }

    /** Pecho contra pecho: el atacante [p] sale rebotado y el muro [q] encaja con los pies anclados. (nx, nz) va de [p] a [q]. */
    fun bumpDuel(p: Player, q: Player, nx: Float, nz: Float, speed: Float) {
        p.shock(-nx, -nz)
        q.shock(nx, nz)
        p.vel.x -= nx * REBOUND
        p.vel.z -= nz * REBOUND
        record(Contact.BUMP_DUEL, p, q, speed / Player.BALL_SPEED, 1.15f)
    }

    /** Pantalla que funciona: el bloqueador ni se mueve y el otro lo acusa entero. */
    fun screenHit(screener: Player, foe: Player, speed: Float) {
        val dx = foe.pos.x - screener.pos.x
        val dz = foe.pos.z - screener.pos.z
        val d = max(sqrt(dx * dx + dz * dz), 1e-3f)
        foe.shock(dx / d, dz / d)
        screener.shock(-dx / d, -dz / d)
        record(Contact.SCREEN_HIT, screener, foe, speed / Player.BALL_SPEED, 1.15f)
    }

    /** Mate por encima: el que vuela sigue recto y el de abajo se lleva el golpe. */
    fun crash(dunker: Player, foe: Player, nx: Float, nz: Float) {
        foe.shock(nx, nz)
        foe.jostled = JOSTLE_TIME
        aired[dunker.index] = true
        record(Contact.AIR_BODY_CONTACT, dunker, foe, 1f, 1.4f + 0.5f * dunker.pos.y)
    }

    /** Manotazo que conecta: el atacante da un respingo y busca el balón con la mirada. */
    fun stealJolt(thief: Player, victim: Player, clean: Float) {
        victim.jolted = JOLT_TIME
        victim.vel.x += thief.forward.x * JOLT_PUSH
        victim.vel.z += thief.forward.z * JOLT_PUSH
        record(Contact.STEAL_JOLT, thief, victim, 0.5f + 0.5f * clean, 0.9f)
    }

    fun step(dt: Float) {
        val live = session.match.phase == Phase.LIVE_PLAY
        for (p in session.players) {
            clashRest[p.index] = max(0f, clashRest[p.index] - dt)
            if (p.grounded) aired[p.index] = false
        }
        if (!live) return
        for (p in session.players) if (p.active && !p.grounded && !aired[p.index]) airContact(p)
        if (session.handler.state == BallState.LOOSE && session.passes.active == null && session.world.ball.pos.y > 1f) boxOut(dt)
    }

    /** El defensor salta pegado a la bandeja o al mate y no llega al balón. */
    private fun airContact(p: Player) {
        if (p.move != Move.LAYUP && p.move != Move.DUNK && p.move != Move.CLUTCH) return
        for (q in session.players) {
            if (q.team == p.team || !q.active || q.grounded || q.move != Move.BLOCK || session.blocker === q && session.blockAge < 0.4f) continue
            val dx = q.pos.x - p.pos.x
            val dz = q.pos.z - p.pos.z
            val d = max(sqrt(dx * dx + dz * dz), 1e-3f)
            if (d >= AIR_RANGE || abs(p.pos.y - q.pos.y) > 0.6f || p.airTime < 0.08f || q.airTime < 0.05f) continue
            aired[p.index] = true
            val nx = dx / d
            val nz = dz / d
            val closing = max((p.vel.x - q.vel.x) * nx + (p.vel.z - q.vel.z) * nz, 0f)
            // Los dos absorben: se reparten lo que se encontraban y salen un poco despedidos.
            val give = 0.35f * closing + 0.15f
            p.vel.x -= nx * give * 0.5f
            p.vel.z -= nz * give * 0.5f
            q.vel.x += nx * give
            q.vel.z += nz * give
            p.jostled = JOSTLE_TIME
            q.jostled = JOSTLE_TIME
            p.shock(-nx, -nz)
            q.shock(nx, nz)
            record(Contact.AIR_BODY_CONTACT, p, q, 0.4f + 0.2f * closing, 1.5f + 0.5f * (p.pos.y + q.pos.y))
            return
        }
    }

    /** Rebote en el aire: el que sella y el que busca el hombro libre. */
    private fun boxOut(dt: Float) {
        for (q in session.players) {
            if (!q.active || !q.balanced || !q.input.body || q.hoopDistance > PAINT) continue
            for (p in session.players) {
                if (p.team == q.team || !p.active || !p.balanced || p.input.body || p.move != Move.NONE) continue
                val dx = q.pos.x - p.pos.x
                val dz = q.pos.z - p.pos.z
                val d = max(sqrt(dx * dx + dz * dz), 1e-3f)
                if (d > CLASH_RANGE) continue
                val nx = dx / d
                val nz = dz / d
                // Solo hay pelea si el otro quiere pasar.
                if (p.wishX * nx + p.wishZ * nz < 0.15f) continue
                val ball = session.world.ball.pos
                val side = if ((ball.x - q.pos.x) * -nz + (ball.z - q.pos.z) * nx >= 0f) 1f else -1f
                p.vel.x += -nz * side * SWIM * dt
                p.vel.z += nx * side * SWIM * dt
                p.boxing = CLASH_TIME
                p.boxSide = if (-nz * side * p.right.x + nx * side * p.right.z >= 0f) 1f else -1f
                if (clashRest[p.index] <= 0f) record(Contact.BOX_OUT_CLASH, p, q, 0.45f, 1f)
                clashRest[p.index] = CLASH_REST
            }
        }
    }

    companion object {
        const val JOLT_TIME = 0.30f
        const val JOSTLE_TIME = 0.42f
        const val AIR_RANGE = 0.75f

        /** Lo que el contacto en el aire suma al punteo del tiro. */
        const val AIR_CONTEST = 0.12f
        private const val REBOUND = 0.55f
        private const val JOLT_PUSH = 0.35f
        private const val PAINT = 4.6f
        private const val CLASH_RANGE = 0.86f
        private const val CLASH_TIME = 0.18f
        private const val CLASH_REST = 0.8f
        private const val SWIM = 1.8f
    }
}
