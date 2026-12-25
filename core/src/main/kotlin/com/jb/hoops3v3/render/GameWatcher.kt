package com.jb.hoops3v3.render

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Array as GdxArray
import com.jb.hoops3v3.gameplay.Contact
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court

enum class CueKind {
    /** Tapón limpio. */
    BLOCK,

    /** Manotazo limpio al balón. */
    SLAP,

    /** Cuerpo contra cuerpo: en el suelo, en el aire o cerrando el rebote. */
    BODY,

    /** Choque de manos o de pechos entre compañeros. */
    CLAP,
    BOUNCE, RIM, BOARD, FENCE, SWISH, DUNK, TRIPLE, BASKET, PERFECT, WHISTLE,

    /** Arrancada, frenada o cambio de dirección brusco. */
    CUT,

    /** Primer paso explosivo tras una finta que ha colado. */
    BURST,
    LAND, DUNK_LAND, FALL, DIVE,

    /** Cuerpo resbalando por el asfalto. */
    SLIDE
}

/** Suceso puntual del partido con lugar, intensidad 0..1 y dirección horizontal. */
class Cue {
    var kind = CueKind.BOUNCE
        internal set
    var power = 0f
        internal set
    var dirX = 0f
        internal set
    var dirZ = 0f
        internal set
    val pos = Vector3()
}

/** Deduce los sucesos observando la simulación entre cuadros; nunca la modifica. Alimenta efectos, sonido y público. */
class GameWatcher {
    val cues = GdxArray<Cue>()

    /** Los sucesos se reciclan de un cuadro a otro. */
    private val pool = Array(48) { Cue() }

    private class Seen {
        val vel = Vector3()
        var grounded = true
        var fallSpeed = 0f
        var move = Move.NONE
        var dunked = false
        var cooldown = 0f
        var bursts = 0
    }

    private val seen = Array(GameSession.TEAM * 2) { Seen() }
    private var session: GameSession? = null
    private var floor = 0
    private var hoop = 0
    private var board = 0
    private var fence = 0
    private var score = 0
    private var fouls = 0
    private var claps = 0
    private var contacts = 0
    private var messageAge = 0f
    private var blockAge = 9f
    private var ballSpeed = 0f

    fun update(dt: Float, now: GameSession) {
        cues.clear()
        val w = now.world
        val total = now.baskets
        var fouled = 0
        for (p in now.players) fouled += p.fouls
        if (now !== session) {
            session = now
            sync(now, total, fouled)
            return
        }
        val ball = w.ball
        val b = ball.pos
        if (w.floorHits != floor) add(CueKind.BOUNCE, MathUtils.clamp(ball.vel.len() / 7f, 0.15f, 1f), b.x, 0.01f, b.z)
        val boardHit = w.boardHits != board
        if (boardHit) add(CueKind.BOARD, MathUtils.clamp(ballSpeed / 8f, 0.25f, 1f), b.x, b.y, b.z)
        else if (w.hoopHits != hoop) add(CueKind.RIM, MathUtils.clamp(ballSpeed / 7f, 0.25f, 1f), b.x, b.y, b.z)
        if (w.fenceHits != fence) add(CueKind.FENCE, MathUtils.clamp(ballSpeed / 8f, 0.2f, 1f), b.x, b.y, b.z)

        if (now.blockAge < blockAge) now.blockPoint.let { add(CueKind.BLOCK, 1f, it.x, it.y, it.z) }

        if (now.contacts.total != contacts) now.contacts.let {
            add(if (it.last == Contact.STEAL_JOLT) CueKind.SLAP else CueKind.BODY, it.power, it.point.x, it.point.y, it.point.z)
        }

        if (now.celebration.claps != claps) now.celebration.clapPoint.let { add(CueKind.CLAP, 1f, it.x, it.y, it.z) }

        val text = now.feedback.text
        val fresh = now.feedback.age < messageAge
        if (fresh && text.startsWith("¡PERFECTO")) add(CueKind.PERFECT, 1f, b.x, b.y, b.z)
        if (total > score) {
            val alley = now.basketMove == Move.OOP
            val dunk = alley || now.basketMove == Move.DUNK
            val triple = now.basketValue == 2
            add(CueKind.SWISH, if (dunk) 0.6f else 1f, Court.HOOP_X, Court.HOOP_Y - 0.3f, Court.HOOP_Z)
            val kind = if (dunk) CueKind.DUNK else if (triple) CueKind.TRIPLE else CueKind.BASKET
            add(kind, if (alley) 1f else 0.8f, Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
            if (dunk) for (s in seen) if (s.move == Move.DUNK || s.move == Move.OOP) s.dunked = true
        }
        if (fouled > fouls || fresh && (text == "FUERA" || text == "TIEMPO")) add(CueKind.WHISTLE, if (fouled > fouls) 1f else 0.6f, b.x, b.y, b.z)
        for (p in now.players) if (p.active) body(dt, p, seen[p.index])
        sync(now, total, fouled)
    }

    private fun body(dt: Float, p: Player, s: Seen) {
        s.cooldown -= dt
        if (p.grounded && !s.grounded && !p.prone) {
            val power = MathUtils.clamp(s.fallSpeed / 5f, 0.2f, 1f)
            add(if (s.dunked) CueKind.DUNK_LAND else CueKind.LAND, power, p.pos.x, 0.01f, p.pos.z)
            s.dunked = false
        }
        if (p.move != s.move) when (p.move) {
            Move.FALLEN -> add(CueKind.FALL, 1f, p.pos.x, 0.01f, p.pos.z, p.fallX, p.fallZ)
            Move.DIVE -> add(CueKind.DIVE, 1f, p.pos.x, 0.01f, p.pos.z, p.fallX, p.fallZ)
            Move.CROSSOVER, Move.SPIN, Move.HESI, Move.STEP_BACK -> cut(p, s, 1f, p.burst.x, p.burst.z)
            else -> Unit
        }
        if (p.prone && p.grounded && p.moveTime > 0.2f && p.speed > 0.4f && s.cooldown <= 0f) {
            s.cooldown = 0.05f
            add(CueKind.SLIDE, MathUtils.clamp(p.speed / 4f, 0.2f, 1f), p.pos.x, 0.01f, p.pos.z, p.vel.x / p.speed, p.vel.z / p.speed)
        }
        if (p.firstSteps > s.bursts) add(CueKind.BURST, 1f, p.pos.x, 0.01f, p.pos.z, p.forward.x, p.forward.z)
        val dx = p.vel.x - s.vel.x
        val dz = p.vel.z - s.vel.z
        // Cambio de velocidad de un cuadro llevado a aceleración: solo cuentan los apoyos fuertes.
        if (p.grounded && s.grounded && !p.prone && dt > 1e-4f) {
            val a = kotlin.math.sqrt(dx * dx + dz * dz) / dt
            if (a > HARD_CUT && p.speed + s.vel.len() > 2.3f) cut(p, s, MathUtils.clamp(a / 60f, 0.3f, 1f), dx, dz)
        }
    }

    private fun cut(p: Player, s: Seen, power: Float, x: Float, z: Float) {
        if (s.cooldown > 0f) return
        s.cooldown = 0.45f
        val l = kotlin.math.sqrt(x * x + z * z).coerceAtLeast(1e-3f)
        add(CueKind.CUT, power, p.pos.x, 0.01f, p.pos.z, x / l, z / l)
    }

    private fun add(kind: CueKind, power: Float, x: Float, y: Float, z: Float, dirX: Float = 0f, dirZ: Float = 0f) {
        if (cues.size == pool.size) return
        val cue = pool[cues.size]
        cue.kind = kind
        cue.power = power
        cue.pos.set(x, y, z)
        cue.dirX = dirX
        cue.dirZ = dirZ
        cues.add(cue)
    }

    private fun sync(now: GameSession, total: Int, fouled: Int) {
        val w = now.world
        floor = w.floorHits
        hoop = w.hoopHits
        board = w.boardHits
        fence = w.fenceHits
        score = total
        fouls = fouled
        claps = now.celebration.claps
        contacts = now.contacts.total
        messageAge = now.feedback.age
        blockAge = now.blockAge
        ballSpeed = w.ball.vel.len()
        for (p in now.players) {
            val s = seen[p.index]
            if (!p.grounded) s.fallSpeed = -p.vel.y
            s.grounded = p.grounded
            s.vel.set(p.vel.x, 0f, p.vel.z)
            s.move = p.move
            s.bursts = p.firstSteps
        }
    }

    private companion object {
        const val HARD_CUT = 20f
    }
}
