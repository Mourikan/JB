package com.jb.hoops3v3.gameplay

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Juego de cuerpos. Un defensor plantado de frente es un muro que obliga a cambiar de dirección, fintar o rodearlo; un
 * defensor en el costado hace que el atacante meta el hombro y se lleve el balón a la otra mano. Nadie se atraviesa y nadie
 * se queda pegado: el muro solo frena lo que va hacia él.
 */
class BodyContactSystem(private val session: GameSession) {
    /** Choques de pecho y segundos protegiendo el balón desde el inicio (telemetría de las pruebas). */
    var bumps = 0
        private set
    var shielded = 0f
        private set

    private val cooldown = FloatArray(session.players.size)

    /** Cuánto lleva un defensor apretando en el costado; negativo, cuánto lleva sin hacerlo. */
    private val pressed = FloatArray(session.players.size)

    /** Defensor que hace de muro a cada atacante. */
    private val blocker = IntArray(session.players.size) { NOBODY }

    fun reset() {
        cooldown.fill(0f)
        pressed.fill(0f)
        blocker.fill(NOBODY)
        for (p in session.players) {
            p.wall = 0f
            p.shield = false
        }
    }

    /** Antes de mover a nadie: qué defensores hacen de muro y quién tiene que protegerse. */
    fun sense(dt: Float) {
        for (p in session.players) {
            val i = p.index
            cooldown[i] = max(0f, cooldown[i] - dt)
            p.wall = 0f
            blocker[i] = NOBODY
            if (!p.active || !p.grounded || !session.hasBall(p) || session.match.phase != Phase.LIVE_PLAY) {
                pressed[i] = 0f
                p.shield = false
                continue
            }
            // De espaldas no hay muro que valga: se empuja con la cadera.
            if (!p.posting) face(dt, p)
            shield(dt, p)
            if (p.shield) shielded += dt
        }
    }

    /** Lo planta quien marca: la IA siempre; el usuario, con MARCA. */
    private fun anchored(q: Player) = q.active && q.balanced && q.slip <= 0f && q.lockLost <= 0f &&
        (q.move == Move.NONE || q.move == Move.BLOCK) && (q !== session.controlled || q.input.body || q.input.lock)

    // ---------------------------------------------------------------- de frente

    private fun face(dt: Float, p: Player) {
        val wish = sqrt(p.wishX * p.wishX + p.wishZ * p.wishZ)
        val v = p.speed
        // Sin stick manda la inercia: también el que frena tarde se lo encuentra.
        val dx = if (wish > 0.1f) p.wishX / wish else if (v > 0.3f) p.vel.x / v else return
        val dz = if (wish > 0.1f) p.wishZ / wish else p.vel.z / v
        for (q in session.players) {
            if (q.team == p.team || !anchored(q)) continue
            val d = max(q.distanceTo(p), 1e-3f)
            if (d >= WALL_RANGE) continue
            val nx = (q.pos.x - p.pos.x) / d
            val nz = (q.pos.z - p.pos.z) / d
            val frontal = dx * nx + dz * nz
            if (frontal < WALL_COS) continue
            // De espaldas o retirándose a la carrera no tapa nada.
            if (-(q.forward.x * nx + q.forward.z * nz) < FACING || q.vel.x * nx + q.vel.z * nz > RETREAT) continue
            val k = MathUtils.lerp(WALL_MIN, WALL_MAX, (frontal - WALL_COS) / (1f - WALL_COS))
            if (k <= p.wall) continue
            p.wall = k
            p.wallX = nx
            p.wallZ = nz
            blocker[p.index] = q.index
        }
        if (p.wall <= 0f) return
        val q = session.players[blocker[p.index]]
        val into = p.vel.x * p.wallX + p.vel.z * p.wallZ
        if (q.distanceTo(p) > CHEST_RANGE) return
        if (into > BUMP_SPEED && cooldown[p.index] <= 0f) bump(p, q)
        val limit = (1f - p.wall) * Player.BALL_SPEED
        // Pecho contra pecho el muro cede terreno a ese mismo paso: frena, no clava.
        if (wish > 0.1f && q.distanceTo(p) < PUSH_RANGE) {
            val pushed = min(into, limit)
            val along = q.vel.x * p.wallX + q.vel.z * p.wallZ
            if (along < pushed) {
                val gain = min(pushed - along, YIELD_ACCEL * dt)
                q.vel.x += p.wallX * gain
                q.vel.z += p.wallZ * gain
            }
        }
        if (into <= limit) return
        // El pecho absorbe la carrera en un palmo, sin rebote ni frenazo seco.
        val loss = min(into - limit, WALL_ABSORB * dt)
        p.vel.x -= p.wallX * loss
        p.vel.z -= p.wallZ * loss
    }

    private fun bump(p: Player, q: Player) {
        cooldown[p.index] = BUMP_COOLDOWN
        bumps++
        session.contacts.bumpDuel(p, q, p.wallX, p.wallZ, p.vel.x * p.wallX + p.vel.z * p.wallZ)
    }

    // ---------------------------------------------------------------- de costado

    private fun shield(dt: Float, p: Player) {
        val clock = pressed[p.index]
        val pressing = session.handler.dribbling && p.move == Move.NONE && p.firstStep <= 0f && !p.input.body && pressedFrom(p, clock > 0f)
        pressed[p.index] = when {
            pressing -> max(clock, 0f) + dt
            p.shield -> min(clock, 0f) - dt
            else -> 0f
        }
        p.shield = if (p.shield) pressed[p.index] > -SHIELD_LET_GO else pressed[p.index] > SHIELD_REACT
    }

    /** El defensor más cercano aprieta desde el costado respecto a la marcha o, parado, respecto al aro. */
    private fun pressedFrom(p: Player, already: Boolean): Boolean {
        val q = session.foeOf(p)
        if (!q.active) return false
        val d = max(q.distanceTo(p), 1e-3f)
        if (d > if (already) SHIELD_RANGE + 0.15f else SHIELD_RANGE) return false
        val wish = sqrt(p.wishX * p.wishX + p.wishZ * p.wishZ)
        val hoop = max(p.hoopDistance, 0.1f)
        val dx = if (wish > 0.2f) p.wishX / wish else (Court.HOOP_X - p.pos.x) / hoop
        val dz = if (wish > 0.2f) p.wishZ / wish else (Court.HOOP_Z - p.pos.z) / hoop
        return ((q.pos.x - p.pos.x) * dx + (q.pos.z - p.pos.z) * dz) / d in SIDE_BACK..WALL_COS
    }

    // ---------------------------------------------------------------- choque

    private fun radius(p: Player) =
        if (!p.grounded && (p.move == Move.DUNK || p.signature == Signature.BLOCK_CHASEDOWN_PIN)) Player.BODY_RADIUS * 0.8f else if (p.sealing) Player.BODY_RADIUS + HIPS else Player.BODY_RADIUS

    private fun weight(p: Player, other: Player) = when {
        session.signatures.over(p, other) -> 60f
        p.move == Move.DUNK && !p.grounded -> 3f
        // Los pies clavados de una pantalla no ceden, y los de quien ya ganó la posición, casi nada.
        p.screening -> 14f
        p.sealing -> 5f
        p.move == Move.DROP_STEP || p.pivoting -> 3f
        blocker[other.index] == p.index -> 3f
        session.hasBall(p) && (p.input.body || p.shield) -> 3f
        p.input.body && session.handler.state == BallState.LOOSE -> 3f
        p.input.body -> 1.8f
        else -> 1f
    } * p.attributes.balance

    /**
     * Cápsulas verticales. Contacto firme y sin rebote: los cuerpos se separan poco a poco, el choque se come la velocidad
     * de avance y la fricción frena el roce lateral. De pie, quien recibe el empujón apenas cede.
     */
    fun resolve(a: Player, b: Player) {
        if (!a.active || !b.active || abs(a.pos.y - b.pos.y) > 1.3f) return
        var nx = b.pos.x - a.pos.x
        var nz = b.pos.z - a.pos.z
        val minDist = radius(a) + radius(b)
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
        val wa = weight(a, b)
        val wb = weight(b, a)
        val shareA = wb / (wa + wb)
        val shareB = 1f - shareA
        val overlap = min((minDist - d) * SEPARATION_RATE, MAX_SEPARATION_STEP)
        a.pos.add(-nx * overlap * shareA, 0f, -nz * overlap * shareA)
        b.pos.add(nx * overlap * shareB, 0f, nz * overlap * shareB)

        val alongA = a.vel.x * nx + a.vel.z * nz
        val alongB = b.vel.x * nx + b.vel.z * nz
        val closing = alongA - alongB
        if (closing > 0f) {
            val rivals = a.team != b.team && session.match.phase == Phase.LIVE_PLAY
            if (rivals && a.screening) session.picks.onContact(a, b, closing)
            else if (rivals && b.screening) session.picks.onContact(b, a, closing)
            if (rivals && session.hasBall(a)) session.fouls.onBodyContact(b, a, closing)
            else if (rivals && session.hasBall(b)) session.fouls.onBodyContact(a, b, closing)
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
            // La espalda de quien sella engancha: el otro no la rodea resbalando.
            val grip = BODY_ABSORPTION * closing * if (rivals && (a.sealing || b.sealing)) SEAL_FRICTION else BODY_FRICTION
            val rub = MathUtils.clamp(slide, -grip, grip)
            a.vel.add(nx * pushA + nz * rub * shareA, 0f, nz * pushA - nx * rub * shareA)
            b.vel.add(nx * pushB - nz * rub * shareB, 0f, nz * pushB + nx * rub * shareB)
        }
        a.constrain()
        b.constrain()
    }

    companion object {
        const val WALL_RANGE = 1.05f

        /** Lo que ensancha la cadera de quien sella el rebote. */
        private const val HIPS = 0.07f
        private const val SEAL_FRICTION = 1.1f

        /** Semiángulo frontal del muro: 55 grados. */
        private const val WALL_COS = 0.5736f

        /** Lo que se come del avance rozándolo de refilón y de lleno. */
        const val WALL_MIN = 0.55f
        const val WALL_MAX = 0.68f

        /** A esta distancia los pechos ya se tocan. */
        private const val PUSH_RANGE = 2f * Player.BODY_RADIUS + 0.05f
        private const val YIELD_ACCEL = 26f
        private const val FACING = 0.25f
        private const val RETREAT = 1.7f
        private const val CHEST_RANGE = 0.92f
        private const val WALL_ABSORB = 22f
        private const val BUMP_SPEED = 1.3f
        private const val BUMP_COOLDOWN = 0.9f

        /** Duración de BUMP_ABSORB y BODY_CHECK_WALL. */
        const val BUMP_TIME = 0.28f

        const val SHIELD_RANGE = 1.25f
        private const val SIDE_BACK = -0.75f
        private const val SHIELD_REACT = 0.07f
        private const val SHIELD_LET_GO = 0.22f

        private const val SEPARATION_RATE = 0.20f
        private const val MAX_SEPARATION_STEP = 0.012f
        private const val SHOVE_SPEED = 0.6f
        private const val BODY_ABSORPTION = 0.15f
        private const val BODY_FRICTION = 0.35f
        private const val NOBODY = -1
    }
}
