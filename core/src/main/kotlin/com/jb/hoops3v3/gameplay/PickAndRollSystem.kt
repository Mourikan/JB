package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Bloqueo y continuación. Un compañero corre al costado ciego del defensor del balón y se planta: su cuerpo, y nada más que
 * su cuerpo, frena a quien persigue al portador. La defensa cambia de marca, pasa por detrás o pelea por delante, y el
 * bloqueador continúa al aro o se abre al triple según lo hundido que esté su par.
 */
class PickAndRollSystem(private val session: GameSession, seed: Int) {
    enum class Stage {
        IDLE, COMING, SET, ROLL, POP,

        /** La defensa salta antes del contacto: el bloqueador se va al aro sin llegar a bloquear. */
        SLIP
    }

    /** Respuesta de la defensa. */
    enum class Coverage { NONE, SWITCH, UNDER, OVER }

    var stage = Stage.IDLE
        private set
    var clock = 0f
        private set
    var coverage = Coverage.NONE
        private set

    /** Quien lleva el balón, quien bloquea y el defensor que se la come. */
    var carrier: Player? = null
        private set
    var screener: Player? = null
        private set
    var guard: Player? = null
        private set

    /** Destino del bloqueador en cada fase. */
    val spot = Vector3()

    /** Del defensor hacia el bloqueador, unitario: el lado por el que debe salir el portador. */
    val lane = Vector3()

    /** Bloqueos pedidos, plantados, con choque, y continuaciones, desde el inicio (telemetría). */
    var called = 0
        private set
    var sets = 0
        private set
    var hits = 0
        private set
    var rolls = 0
        private set
    var pops = 0
        private set
    var slips = 0
        private set

    /** Pantallas que el portador no quiso: el bloqueador se despega y abre la cancha. */
    var unused = 0
        private set
    val coverages = IntArray(Coverage.entries.size)

    private var side = 1f
    private var perimeter = 0f
    private var pressed = 0f
    private var rest = 0f
    private var struck = false
    private var coverClock = 0f

    /** Segundos en que el reparto de marcas respeta el cambio. */
    var switched = 0f
        private set
    private var random = ((seed xor 0x5F3759DF) * -0x61c88647).let { it xor (it ushr 15) } or 1

    private fun next(): Float {
        random = random xor (random shl 13)
        random = random xor (random ushr 17)
        random = random xor (random shl 5)
        return (random ushr 8) / 16777216f
    }

    fun reset() {
        end(0f)
        perimeter = 0f
        pressed = 0f
        switched = 0f
    }

    private fun end(pause: Float) {
        screener?.screening = false
        stage = Stage.IDLE
        coverage = Coverage.NONE
        carrier = null
        screener = null
        guard = null
        clock = 0f
        rest = pause
    }

    /** [p] puede pedir pantalla ahora mismo: es cuando existe el botón. */
    fun available(p: Player) = stage == Stage.IDLE && eligible(p) && rest < REST - BUTTON_REST && mateFor(p) != null

    private fun eligible(p: Player) = session.match.phase == Phase.LIVE_PLAY && session.hasBall(p) && p.grounded &&
        !session.match.mustClear && !session.handler.pivoting && p.pos.z > PERIMETER_Z

    /** Botón PANTALLA. */
    fun request(p: Player): Boolean = available(p) && call(p)

    /** El compañero que mejor puede subir a bloquear. */
    private fun mateFor(p: Player): Player? {
        var best: Player? = null
        var nearest = Float.MAX_VALUE
        for (m in session.players) {
            if (m === p || m.team != p.team || !m.active || !m.balanced) continue
            // Bloquear es cosa del grande: sube él aunque le pille algo más lejos.
            val d = m.distanceTo(p) - if (m.index % GameSession.TEAM == BIG) BIG_BONUS else 0f
            if (d < nearest) {
                nearest = d
                best = m
            }
        }
        return best
    }

    private fun call(p: Player): Boolean {
        val mate = mateFor(p) ?: return false
        val foe = session.foeOf(p)
        if (!foe.active || foe.distanceTo(p) > GUARDED) return false
        carrier = p
        screener = mate
        guard = foe
        // Por el lado del que viene: el defensor, de cara al balón, no lo ve llegar.
        val nx = foe.pos.x - p.pos.x
        val nz = foe.pos.z - p.pos.z
        side = if ((mate.pos.x - foe.pos.x) * -nz + (mate.pos.z - foe.pos.z) * nx >= 0f) 1f else -1f
        struck = false
        coverage = Coverage.NONE
        called++
        enter(Stage.COMING)
        aim(p, foe)
        return true
    }

    private fun enter(next: Stage) {
        stage = next
        clock = 0f
    }

    /** Antes que la IA: ella solo lleva a cada uno a donde dice esta jugada. */
    fun step(dt: Float) {
        clock += dt
        coverClock += dt
        switched = max(0f, switched - dt)
        val owner = session.handler.owner
        if (stage == Stage.IDLE) {
            rest = max(0f, rest - dt)
            watch(dt, owner)
            return
        }
        val p = carrier!!
        val s = screener!!
        val g = guard!!
        val passed = session.passes.active?.to == s.index || owner === s
        if (session.match.phase != Phase.LIVE_PLAY || !s.active || !g.active || owner !== p && !passed && stage < Stage.ROLL ||
            owner != null && owner.team != p.team
        ) {
            end(REST)
            return
        }
        if (passed) {
            end(REST)
            return
        }
        when (stage) {
            Stage.COMING -> coming(p, s, g)
            Stage.SET -> set(p, s, g)
            Stage.ROLL, Stage.POP, Stage.SLIP -> if (clock > CONTINUE_TIME || owner == null && session.passes.active == null) end(REST) else follow(s)
            Stage.IDLE -> Unit
        }
    }

    /** Sin nadie pidiéndolo, el bloqueo llega solo cuando el portador se atasca arriba con su par encima. */
    private fun watch(dt: Float, owner: Player?) {
        if (owner == null || !eligible(owner)) {
            perimeter = 0f
            pressed = 0f
            return
        }
        perimeter += dt
        pressed = if (session.openness(owner) < TIGHT) pressed + dt else 0f
        if (rest > 0f || session.match.shotClock < LATE) return
        if (perimeter > STUCK_TIME || pressed > PRESSED_TIME) if (!call(owner)) rest = RETRY
    }

    // ---------------------------------------------------------------- fases

    /** Al costado del defensor, hombro con hombro y un pelo por detrás de su vista. */
    private fun aim(p: Player, g: Player) {
        val nx = g.pos.x - p.pos.x
        val nz = g.pos.z - p.pos.z
        val d = max(sqrt(nx * nx + nz * nz), 0.05f)
        lane.set(-nz / d * side, 0f, nx / d * side)
        spot.set(g.pos).mulAdd(lane, SHOULDER).add(nx / d * BEHIND + g.vel.x * LEAD, 0f, nz / d * BEHIND + g.vel.z * LEAD)
        spot.y = 0f
    }

    private fun coming(p: Player, s: Player, g: Player) {
        aim(p, g)
        val x = spot.x - s.pos.x
        val z = spot.z - s.pos.z
        if (x * x + z * z < ARRIVED * ARRIVED && s.grounded && s.speed < PLANT_SPEED) {
            s.screening = true
            sets++
            enter(Stage.SET)
            return
        }
        if (clock > SLIP_FROM && x * x + z * z < SLIP_RANGE * SLIP_RANGE && jumped(p, s, g)) {
            slip(s)
            return
        }
        if (clock > COMING_LIMIT || p.pos.z < PERIMETER_Z - 1.2f) end(RETRY)
    }

    private fun set(p: Player, s: Player, g: Player) {
        // Los pies ya no se mueven: la dirección del carril se queda como estaba al plantarse.
        spot.set(s.pos)
        if (!struck && jumped(p, s, g)) {
            slip(s)
            return
        }
        val along = (p.pos.x - s.pos.x) * lane.x + (p.pos.z - s.pos.z) * lane.z
        val coming = p.vel.x * lane.x + p.vel.z * lane.z
        if (coverage == Coverage.NONE && (struck || coming > 0.8f && along > -1.3f)) cover(p, s, g)
        val used = along > -0.15f && p.distanceTo(s) < 1.7f || struck && g.distanceTo(p) > 1.35f
        if (used && clock > 0.15f) release(p, s)
        else if (clock > SCREEN_TIME) {
            // No la ha querido: fuera de ahí, que estorba.
            unused++
            end(REST)
        }
    }

    /** La defensa se adelanta: el del balón ya pelea por encima, o el del bloqueador ha saltado al portador. */
    private fun jumped(p: Player, s: Player, g: Player): Boolean {
        val over = (g.pos.x - s.pos.x) * lane.x + (g.pos.z - s.pos.z) * lane.z
        if (over > OVER_EARLY && g.distanceTo(p) < 1.7f && g.distanceTo(s) < 2.2f) return true
        val big = defenderOf(s) ?: return false
        return big !== g && big.distanceTo(p) < HEDGE && big.distanceTo(s) > 1.1f && big.hoopDistance > s.hoopDistance - 0.3f
    }

    private fun slip(s: Player) {
        s.screening = false
        slips++
        enter(Stage.SLIP)
        follow(s)
    }

    /** Lee la defensa según quién lleva el balón: al tirador se le persigue por encima; al que solo penetra, por detrás; y si el bloqueo ha atrapado de lleno, cambio. */
    private fun cover(p: Player, s: Player, g: Player) {
        val big = defenderOf(s)
        val roll = next()
        val shooter = p.index % GameSession.TEAM == 0 && p.hoopDistance < 7.8f
        coverage = when {
            big != null && big !== g && big.balanced && big.distanceTo(p) < 3.2f && roll < (if (struck && g.snagged > 0f) 0.65f else 0.20f) -> Coverage.SWITCH
            shooter -> Coverage.OVER
            else -> Coverage.UNDER
        }
        coverages[coverage.ordinal]++
        coverClock = 0f
        if (coverage == Coverage.SWITCH) {
            g.mark = s
            big!!.mark = p
            switched = SWITCH_TIME
        }
    }

    private fun defenderOf(s: Player): Player? {
        for (q in session.players) if (q.team != s.team && q.active && q.mark === s) return q
        return null
    }

    private fun release(p: Player, s: Player) {
        s.screening = false
        val big = defenderOf(s)
        val sunk = big == null || big.hoopDistance < s.hoopDistance - SUNK || big.distanceTo(p) < 1.2f && big.distanceTo(s) > 2f
        // Con cambio de marca, o con el defensor atrapado en el bloqueo, hay dos contra uno hacia el aro: se continúa.
        val pop = sunk && !(coverage == Coverage.OVER && guard!!.snagged > 0f) && coverage != Coverage.SWITCH && s.hoopDistance > 4f
        if (pop) pops++ else rolls++
        enter(if (pop) Stage.POP else Stage.ROLL)
        follow(s)
    }

    private fun follow(s: Player) {
        if (stage != Stage.POP) spot.set(MathUtils.clamp(s.pos.x * 0.25f, -0.9f, 0.9f), 0f, Court.HOOP_Z + 1.1f)
        else {
            val d = max(s.hoopDistance, 0.5f)
            val out = Court.THREE_POINT_RADIUS + 0.45f
            // Hacia fuera y apartándose del portador.
            spot.set(
                MathUtils.clamp(Court.HOOP_X + (s.pos.x - Court.HOOP_X) / d * out - lane.x * 0.4f, -6.9f, 6.9f), 0f,
                MathUtils.clamp(Court.HOOP_Z + (s.pos.z - Court.HOOP_Z) / d * out - lane.z * 0.4f, 1f, Court.LENGTH - 0.8f)
            )
        }
    }

    // ---------------------------------------------------------------- choque y defensa

    /** Un rival se ha estampado contra la pantalla de [s]: el cuerpo lo para y lo deja enganchado un momento. */
    internal fun onContact(s: Player, foe: Player, closing: Float) {
        if (s !== screener) {
            session.ai.offense.onScreen(s, foe)
            return
        }
        if (stage != Stage.SET) return
        foe.snagged = SNAG_TIME
        if (struck) return
        struck = true
        hits++
        session.contacts.screenHit(s, foe, closing)
    }

    /** Camino de [q] para salvar la pantalla, en [out]. Falso si no está en ella. */
    fun route(q: Player, out: Vector3): Boolean {
        if (q !== guard || coverClock > ROUTE_TIME || coverage != Coverage.UNDER && coverage != Coverage.OVER) return false
        val p = carrier ?: return false
        val s = screener ?: return false
        if (coverage == Coverage.UNDER) {
            // Por detrás del bloqueador, del lado del aro, y a esperar al portador a la salida.
            val d = max(s.hoopDistance, 0.5f)
            out.set(s.pos.x + (Court.HOOP_X - s.pos.x) / d * PASS_GAP, 0f, s.pos.z + (Court.HOOP_Z - s.pos.z) / d * PASS_GAP)
            val beyond = (q.pos.x - s.pos.x) * lane.x + (q.pos.z - s.pos.z) * lane.z
            if (beyond > -0.1f) out.mulAdd(lane, 0.9f)
        } else {
            // Entre los dos, pegado a la espalda del portador.
            val x = p.pos.x - s.pos.x
            val z = p.pos.z - s.pos.z
            val d = max(sqrt(x * x + z * z), 0.05f)
            out.set(s.pos.x + x / d * PASS_GAP, 0f, s.pos.z + z / d * PASS_GAP).mulAdd(lane, 0.3f)
        }
        return true
    }

    companion object {
        /** Más arriba de aquí es perímetro. */
        const val PERIMETER_Z = 4.8f

        /** Con el balón arriba este tiempo, o con el defensor pegado este otro, sube un compañero. */
        const val STUCK_TIME = 1.4f
        private const val PRESSED_TIME = 0.7f
        private const val TIGHT = 1.25f

        /** Lo que aguanta plantado. */
        const val SCREEN_TIME = 1.5f

        /** Entre una pantalla y la siguiente. */
        const val REST = 6.5f
        private const val BUTTON_REST = 1.0f
        private const val RETRY = 1.2f
        private const val LATE = 4.5f
        private const val GUARDED = 2.9f
        private const val BIG = 2
        private const val BIG_BONUS = 2.5f
        private const val SLIP_FROM = 0.35f
        private const val SLIP_RANGE = 1.5f
        private const val OVER_EARLY = -0.45f
        private const val HEDGE = 2f
        private const val SHOULDER = 0.80f
        private const val BEHIND = 0.10f
        private const val LEAD = 0.12f
        private const val ARRIVED = 0.22f

        /** Llega frenado: nadie se planta patinando. */
        private const val PLANT_SPEED = 0.8f
        private const val COMING_LIMIT = 2.8f
        private const val CONTINUE_TIME = 1.9f
        private const val SWITCH_TIME = 3f
        private const val SUNK = 0.45f
        private const val SNAG_TIME = 0.38f
        private const val ROUTE_TIME = 1.0f
        private const val PASS_GAP = 0.86f
    }
}
