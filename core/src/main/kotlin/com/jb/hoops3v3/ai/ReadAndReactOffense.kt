package com.jb.hoops3v3.ai

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.OffBall
import com.jb.hoops3v3.gameplay.PassEvent
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.PickAndRollSystem.Stage
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Lo que hace ahora un atacante sin balón. */
enum class OffAction {
    /** Abierto en el arco, en el hueco con mejor línea de pase. */
    SPACE,

    /** Acaba de pasar: mira a su defensor antes de decidir. */
    READ_PASS,

    /** Corte al aro: pasar y cortar, o puerta atrás. */
    CUT,

    /** Pantalla indirecta para el tercero. */
    AWAY_SCREEN,

    /** Rellena el hueco que ha quedado en el perímetro. */
    FILL,

    /** Penetración: el del lado del balón se desliza a donde el pase de vuelta llegue limpio. */
    DRIFT,

    /** Penetración, lado débil y su defensor se ha ido a ayudar: línea de fondo hasta el poste corto. */
    DUNKER,

    /** Penetración, lado débil y nadie ayuda: a 45 grados, pase de seguridad. */
    LIFT,
    HANDOFF,
    PICK
}

/**
 * Los dos atacantes sin balón, sean compañeros del usuario o rivales. No hay puestos: cada uno lee la última acción de la
 * cancha (un pase, una penetración, una pantalla) y responde a ella; el resto del tiempo busca el hueco con mejor línea.
 */
class ReadAndReactOffense(private val brain: Real3v3Brain) {
    private val session = brain.session
    private val players = session.players
    private val probe = Vector3()

    private var seenPass: PassEvent? = null
    private var handOffs = 0
    private var handler: Player? = null

    /** Quien lleva el balón rompe hacia la pintura, por qué lado y desde cuándo. */
    var driving = false
        private set
    var ballSide = 1f
        private set
    private var driveClock = 0f
    private var calmClock = 0f
    private var driver: Player? = null

    // Telemetría desde el inicio: pases con respuesta, cortes, pantallas indirectas, penetraciones y sus reacciones.
    var reads = 0
        private set
    var cuts = 0
        private set
    var aways = 0
        private set
    var awaysSet = 0
        private set
    var drives = 0
        private set
    var drifts = 0
        private set
    var dunkers = 0
        private set
    var lifts = 0
        private set

    /** Pases de vuelta soltados desde una penetración. */
    var kicks = 0
        private set

    fun reset() {
        seenPass = null
        driving = false
        driver = null
        handler = null
        handOffs = session.passes.handOffs
        for (m in brain.minds) release(m)
    }

    /** Cambia la posesión: nadie sigue con lo de antes. */
    fun onPossessionChanged() {
        driving = false
        driver = null
        for (m in brain.minds) release(m)
    }

    internal fun release(m: Real3v3Brain.Mind) {
        if (m.action == OffAction.AWAY_SCREEN && session.picks.screener !== m.me) m.me.screening = false
        enter(m, OffAction.SPACE)
    }

    internal fun enter(m: Real3v3Brain.Mind, next: OffAction) {
        if (m.action == OffAction.AWAY_SCREEN && next != OffAction.AWAY_SCREEN && session.picks.screener !== m.me) m.me.screening = false
        m.action = next
        m.actionClock = 0f
        m.spotClock = 0f
    }

    // ---------------------------------------------------------------- lo que pasa en la cancha

    fun step(dt: Float) {
        val pass = session.passes.active
        if (pass !== seenPass) {
            seenPass = pass
            if (pass != null) onPass(players[pass.from])
        }
        val owner = session.handler.owner
        if (session.passes.handOffs != handOffs) {
            handOffs = session.passes.handOffs
            handler?.let { if (it !== owner && it.team == owner?.team) onPass(it) }
        }
        if (owner != null) handler = owner
        watchDrive(dt, owner)
    }

    private fun onPass(from: Player) {
        if (session.match.phase != Phase.LIVE_PLAY || !from.active || from.team != session.match.possession) return
        if (driving && from === driver) kicks++
        // Sacándola del arco todavía no hay ataque que leer.
        val m = brain.minds[from.index]
        if (session.match.mustClear || from === session.controlled || session.picks.screener === from) {
            enter(m, OffAction.SPACE)
            return
        }
        reads++
        enter(m, OffAction.READ_PASS)
        m.readTime = READ_MIN + (READ_MAX - READ_MIN) * brain.next()
    }

    private fun watchDrive(dt: Float, owner: Player?) {
        if (owner == null || session.match.mustClear || session.match.phase != Phase.LIVE_PLAY) {
            // Con el balón ya en el aire las rutas de la penetración siguen un instante: ahí llega el pase de vuelta.
            calmClock += dt
            if (calmClock > CALM_TIME) driving = false
            return
        }
        val d = max(owner.hoopDistance, 0.1f)
        val toward = (owner.vel.x * (Court.HOOP_X - owner.pos.x) + owner.vel.z * (Court.HOOP_Z - owner.pos.z)) / d
        val attacking = d > 0.6f && toward > DRIVE_SPEED && (d < DRIVE_RANGE || d < DRIVE_EARLY && toward > EARLY_SPEED) && toward > 0.55f * owner.speed
        if (attacking) calmClock = 0f else calmClock += dt
        if (driving && (owner !== driver || calmClock > CALM_TIME)) driving = false
        if (!attacking || driving) {
            driveClock += dt
            return
        }
        driving = true
        driver = owner
        driveClock = 0f
        drives++
        // El lado hacia el que entra, y si va por el centro, el que pisa.
        val lead = owner.pos.x + 0.5f * owner.vel.x
        ballSide = if (lead >= 0f) 1f else -1f
        react(owner)
    }

    /** Primer paso de la reacción en cadena: uno por cada lado. */
    private fun react(owner: Player) {
        var near: Player? = null
        var far: Player? = null
        for (p in players) {
            if (p === owner || p.team != owner.team || !p.active) continue
            if (near == null) near = p else far = p
        }
        val a = near ?: return
        val b = far
        if (b != null && b.pos.x * ballSide > a.pos.x * ballSide) {
            near = b
            far = a
        }
        val strong = near!!
        if (free(strong)) {
            enter(brain.minds[strong.index], OffAction.DRIFT)
            drifts++
        }
        val weak = far ?: return
        if (free(weak)) weakSide(brain.minds[weak.index], owner)
    }

    /** Nadie deja a medias un corte, una pantalla ni una entrega. */
    private fun free(p: Player): Boolean {
        val m = brain.minds[p.index]
        return p !== session.controlled && session.picks.screener !== p && (m.action == OffAction.SPACE || m.action == OffAction.FILL ||
            m.action == OffAction.READ_PASS || m.action == OffAction.AWAY_SCREEN && !p.screening)
    }

    private fun weakSide(m: Real3v3Brain.Mind, owner: Player) {
        if (guardLeft(m.me, owner)) {
            enter(m, OffAction.DUNKER)
            dunkers++
        } else if (m.action != OffAction.LIFT) {
            enter(m, OffAction.LIFT)
            lifts++
        }
    }

    /** Su defensor se ha hundido a por el que penetra. */
    private fun guardLeft(p: Player, owner: Player): Boolean {
        val helper = session.balance.helper
        val guard = brain.guardOf(p) ?: return true
        return guard === helper || guard.hoopDistance < HELP_DEPTH && guard.distanceTo(p) > 2.2f && guard.distanceTo(owner) < 2.9f
    }

    // ---------------------------------------------------------------- cada atacante sin balón

    /** [owner]: quien lleva el balón o va a recibirlo. */
    internal fun play(m: Real3v3Brain.Mind, owner: Player, dt: Float) {
        val me = m.me
        m.actionClock += dt
        m.spotClock -= dt
        val pending = session.passes.handOff
        if (pending != null && pending.to == me.index) {
            // Cruza por el balón a velocidad, no hacia el cuerpo del compañero.
            val ball = session.world.ball.pos
            m.action = OffAction.HANDOFF
            brain.go(me, ball.x - me.pos.x, ball.z - me.pos.z)
            return
        }
        if (session.picks.screener === me) {
            m.action = OffAction.PICK
            screen(m, owner)
            return
        }
        if (m.action == OffAction.PICK) enter(m, OffAction.FILL)
        change(m, owner, dt)
        when (m.action) {
            OffAction.READ_PASS -> brain.steer(m, me.pos.x * 0.96f, me.pos.z - 0.35f, 0f, 0f, owner, Player.JOG_SPEED)
            OffAction.CUT -> cut(m, owner)
            OffAction.AWAY_SCREEN -> away(m, owner)
            OffAction.HANDOFF -> brain.go(me, owner.pos.x + owner.vel.x * 0.2f - me.pos.x, owner.pos.z + owner.vel.z * 0.2f - me.pos.z)
            OffAction.DUNKER -> {
                brain.steer(m, m.spot.x, m.spot.z, 0f, 0f, null)
                ask(m, owner)
            }
            else -> space(m, owner, dt)
        }
    }

    private fun change(m: Real3v3Brain.Mind, owner: Player, dt: Float) {
        val me = m.me
        when (m.action) {
            OffAction.READ_PASS -> if (m.actionClock >= m.readTime) afterPass(m, owner)
            OffAction.CUT -> if (m.actionClock > CUT_TIME || me.hoopDistance < 1.6f && m.actionClock > 0.4f) {
                // No llegó el pase: fuera por el lado contrario, sin quedarse en la zona.
                enter(m, OffAction.FILL)
                m.cutCooldown = 3f + 2f * brain.next()
            }
            OffAction.AWAY_SCREEN -> if (m.actionClock > AWAY_LIMIT || me.screening && m.plantClock > AWAY_HOLD || m.third?.active != true || m.third === owner) {
                enter(m, OffAction.FILL)
            }
            OffAction.HANDOFF -> if (m.actionClock > 1.6f || session.match.mustClear) {
                enter(m, OffAction.FILL)
                m.cutCooldown = 2f
            }
            OffAction.DRIFT -> if (!driving) enter(m, OffAction.SPACE)
            OffAction.LIFT -> if (!driving) enter(m, OffAction.SPACE) else if (m.spotClock <= 0f && guardLeft(me, owner)) weakSide(m, owner)
            OffAction.DUNKER -> {
                m.spot.set(-ballSide * DUNKER_X, 0f, DUNKER_Z)
                if (!driving && m.actionClock > DUNKER_TIME) enter(m, OffAction.FILL)
            }
            OffAction.FILL -> if (m.actionClock > FILL_TIME) enter(m, OffAction.SPACE)
            OffAction.SPACE -> {
                val gap = me.distanceTo(owner)
                if (wantsHandOff(m, owner, gap, dt)) enter(m, OffAction.HANDOFF)
                else if (wantsCut(m, owner, dt)) startCut(m)
            }
            OffAction.PICK -> Unit
        }
    }

    // ---------------------------------------------------------------- pasar y cortar

    /** Balón fuera de las manos: al aro si su defensor le ha perdido de vista; si no, a liberar al tercero. */
    private fun afterPass(m: Real3v3Brain.Mind, owner: Player) {
        val me = m.me
        val third = thirdMan(me, owner)
        if (third == null || ballWatching(me) && !crowded(me, owner)) {
            startCut(m)
            return
        }
        enter(m, OffAction.AWAY_SCREEN)
        m.third = third
        m.plantClock = 0f
        aways++
    }

    private fun startCut(m: Real3v3Brain.Mind) {
        enter(m, OffAction.CUT)
        cuts++
    }

    private fun thirdMan(me: Player, owner: Player): Player? {
        for (p in players) if (p !== me && p !== owner && p.team == me.team && p.active && p !== session.controlled && session.picks.screener !== p) return p
        return null
    }

    /** Ya hay otro de los suyos dentro o yendo hacia dentro. */
    private fun crowded(me: Player, owner: Player): Boolean {
        for (p in players) {
            if (p === me || p.team != me.team || !p.active) continue
            if (p.hoopDistance < 3f && p !== owner || brain.minds[p.index].action == OffAction.CUT && p !== owner) return true
        }
        return owner.hoopDistance < 3.2f
    }

    /** El defensor de [me] le da la espalda por mirar el balón, o se ha despegado de él. */
    fun ballWatching(me: Player): Boolean {
        val guard = brain.guardOf(me) ?: return true
        val x = me.pos.x - guard.pos.x
        val z = me.pos.z - guard.pos.z
        val gap = max(sqrt(x * x + z * z), 0.05f)
        return gap > LOOSE_GUARD || guard.forward.x * x + guard.forward.z * z < BACK_TURNED * gap
    }

    /** Explosivo por delante del defensor, o por su espalda, hasta la puerta del aro. */
    private fun cut(m: Real3v3Brain.Mind, owner: Player) {
        val me = m.me
        val side = if (me.pos.x > 0.6f) 1f else if (me.pos.x < -0.6f) -1f else if (owner.pos.x >= 0f) -1f else 1f
        brain.steer(m, side * 0.75f, Court.HOOP_Z + 0.75f, 0f, 0f, null)
        dodge(me)
        ask(m, owner)
    }

    /** La mano arriba solo mientras hay línea limpia. */
    private fun ask(m: Real3v3Brain.Mind, owner: Player) {
        m.me.offBall = if (session.passes.laneClearance(owner, m.me) > CALL_LANE && session.openness(m.me) > 0.9f) OffBall.ROLL else OffBall.V_CUT
        brain.look(m.me, owner.pos.x, owner.pos.z)
        // De espaldas no se corre: mira el balón cuando ya llega.
        if (m.me.speed > 2.2f) m.me.face.setZero()
    }

    /** Rodea a quien le corta el paso, rival o compañero, en vez de estrellarse contra él. */
    private fun dodge(me: Player) {
        val wx = me.input.moveX
        val wz = me.input.moveZ
        for (q in players) {
            if (q === me || !q.active || q.screening) continue
            val x = q.pos.x - me.pos.x
            val z = q.pos.z - me.pos.z
            val d = sqrt(x * x + z * z)
            if (d > (if (q.team == me.team) MATE_ROOM else 1.3f) || d < 0.05f || x * wx + z * wz < 0.6f * d) continue
            val turn = if (x * -wz + z * wx > 0f) -1f else 1f
            me.input.moveX = 0.6f * wx - wz * turn * 0.8f
            me.input.moveZ = 0.6f * wz + wx * turn * 0.8f
            return
        }
    }

    // ---------------------------------------------------------------- pantalla indirecta

    /** Se planta en el camino del defensor del tercero, por el lado por el que este quiere salir hacia el balón. */
    private fun away(m: Real3v3Brain.Mind, owner: Player) {
        val me = m.me
        val third = m.third ?: return
        if (me.screening) {
            brain.stop(me)
            m.plantClock += Court.DT
            return
        }
        val guard = brain.guardOf(third)
        val on = guard ?: third
        // Del defensor hacia el balón: por ahí perseguirá al que sale.
        val x = owner.pos.x - on.pos.x
        val z = owner.pos.z - on.pos.z
        val d = max(sqrt(x * x + z * z), 0.1f)
        m.spot.set(on.pos.x + x / d * AWAY_GAP, 0f, on.pos.z + z / d * AWAY_GAP)
        brain.steer(m, m.spot.x, m.spot.z, on.vel.x * 0.5f, on.vel.z * 0.5f, null)
        val sx = m.spot.x - me.pos.x
        val sz = m.spot.z - me.pos.z
        if (sx * sx + sz * sz > AWAY_ARRIVED * AWAY_ARRIVED || !me.grounded || !me.balanced) return
        me.screening = true
        me.face.set(-x, 0f, -z)
        m.plantClock = 0f
        awaysSet++
        // El liberado sale por encima de la pantalla: al aro si lo han perdido de vista; si no, a por el balón.
        val t = brain.minds[third.index]
        if (third !== session.controlled && (t.action == OffAction.SPACE || t.action == OffAction.FILL)) {
            if (ballWatching(third) && owner.hoopDistance > 4f) startCut(t) else enter(t, OffAction.FILL)
        }
    }

    /** Un rival se ha estampado contra una pantalla indirecta. */
    internal fun onScreen(s: Player, foe: Player): Boolean {
        val m = brain.minds[s.index]
        if (m.action != OffAction.AWAY_SCREEN || !s.screening) return false
        foe.snagged = max(foe.snagged, AWAY_SNAG)
        return true
    }

    // ---------------------------------------------------------------- pantalla directa

    /** Sube a bloquear, aguanta plantado y continúa. */
    private fun screen(m: Real3v3Brain.Mind, owner: Player) {
        val me = m.me
        val picks = session.picks
        m.cutCooldown = max(m.cutCooldown, 2f)
        when (picks.stage) {
            Stage.COMING -> {
                // El último medio metro, frenando.
                val g = picks.guard
                val lead = if (g == null || brain.flat(me, picks.spot.x, picks.spot.z) < 0.5f) 0f else 1f
                brain.steer(m, picks.spot.x, picks.spot.z, (g?.vel?.x ?: 0f) * lead, (g?.vel?.z ?: 0f) * lead, null)
            }
            Stage.SET -> {
                brain.stop(me)
                // De frente a quien se va a estrellar.
                me.face.set(-picks.lane.x, 0f, -picks.lane.z)
            }
            Stage.ROLL, Stage.SLIP -> {
                brain.steer(m, picks.spot.x, picks.spot.z, 0f, 0f, null)
                ask(m, owner)
            }
            Stage.POP -> {
                brain.steer(m, picks.spot.x, picks.spot.z, 0f, 0f, null)
                brain.call(me, owner)
            }
            Stage.IDLE -> Unit
        }
    }

    // ---------------------------------------------------------------- espaciado

    /** Busca el hueco y, ya en él, lo pide si está solo o se lo gana si está tapado. */
    private fun space(m: Real3v3Brain.Mind, owner: Player, dt: Float) {
        val me = m.me
        if (m.spotClock <= 0f) {
            m.spotClock = if (driving) 0.5f * SPOT_PERIOD else SPOT_PERIOD
            pickSpot(m, owner)
        }
        val away = brain.flat(me, m.spot.x, m.spot.z)
        // Encima del que lleva el balón estorba: sale de ahí a la carrera.
        val hurry = me.distanceTo(owner) < CROWDING || m.action == OffAction.DRIFT || m.action == OffAction.LIFT || m.action == OffAction.FILL
        val pace = if (hurry) Player.MAX_SPEED else MathUtils.clamp(Player.JOG_SPEED + (away - 4f) * 0.5f, Player.JOG_SPEED, Player.MAX_SPEED)
        // Pequeño vaivén para mantener ocupada a su marca.
        m.wander += dt
        val sway = if (hurry) 0f else MathUtils.sin(m.wander * 0.9f + me.index) * 0.30f
        brain.steer(m, m.spot.x, m.spot.z + sway, 0f, 0f, owner, pace)
        val open = session.passes.laneClearance(owner, me) > CALL_LANE && session.openness(me) > CALL_SPACE
        m.guardedClock = if (open || away > 1.6f || hurry) 0f else m.guardedClock + dt
        when {
            open && (me.speed < 1.7f || away < 1.1f) -> brain.call(me, owner)
            away > 0.9f || me.speed > 0.9f -> me.offBall = OffBall.REPOSITION
            m.guardedClock > V_CUT_WAIT -> {
                // Paso seco hacia el aro y vuelta: gana el metro que le faltaba.
                val t = m.guardedClock - V_CUT_WAIT
                me.offBall = OffBall.V_CUT
                val k = if (t < V_CUT_IN) 1f else -1f
                brain.go(me, (Court.HOOP_X - me.pos.x) * k, (Court.HOOP_Z - me.pos.z) * k)
                if (t > V_CUT_IN + V_CUT_OUT) m.guardedClock = -1.2f * brain.next()
            }
            else -> brain.look(me, owner.pos.x, owner.pos.z)
        }
    }

    /** El mejor punto del arco ahora mismo: línea limpia, lejos de los suyos, cerca de donde está. */
    private fun pickSpot(m: Real3v3Brain.Mind, owner: Player) {
        val me = m.me
        val type = m.type
        var other: Real3v3Brain.Mind? = null
        for (p in players) if (p !== me && p !== owner && p.team == me.team && p.active) other = brain.minds[p.index]
        var best = -Float.MAX_VALUE
        for (i in 0 until SPOTS) {
            val angle = MathUtils.PI * (EDGE + (1f - 2f * EDGE) * i / (SPOTS - 1))
            val x = Court.HOOP_X + ARC * MathUtils.cos(angle)
            val z = Court.HOOP_Z + ARC * MathUtils.sin(angle)
            // En una penetración cada lado tiene el suyo.
            if (m.action == OffAction.DRIFT && x * ballSide < 2.2f || m.action == OffAction.LIFT && (x * ballSide > -3.6f || z < 4.4f)) continue
            var score = (if (driving) -0.16f else -0.28f) * brain.flat(me, x, z)
            if (abs(m.spot.x - x) + abs(m.spot.z - z) < 0.2f) score += STICKY
            val px = owner.pos.x + owner.vel.x * 0.35f
            val pz = owner.pos.z + owner.vel.z * 0.35f
            val d = sqrt((x - px) * (x - px) + (z - pz) * (z - pz))
            if (d < NEAR_BALL) score -= (NEAR_BALL - d) * 1.6f
            if (d > FAR_BALL) score -= (d - FAR_BALL) * 0.4f
            val lane = session.passes.laneClearance(owner, x, z)
            score += min(lane, 1.6f) * if (driving) 3f else 0.8f
            if (other != null) {
                val busy = other.action == OffAction.SPACE || other.action == OffAction.FILL || other.action == OffAction.DRIFT || other.action == OffAction.LIFT
                // Los dos huecos no se pisan nunca: cuenta a dónde va el otro, no solo dónde está.
                val ox = if (busy) other.spot.x else other.me.pos.x
                val oz = if (busy) other.spot.z else other.me.pos.z
                val apart = sqrt((x - ox) * (x - ox) + (z - oz) * (z - oz))
                score += min(apart, 9f) * 0.12f
                if (apart < NEAR_MATE) score -= (NEAR_MATE - apart) * 1.6f
            }
            var room = 3f
            for (q in players) if (q.team != me.team && q.active) room = min(room, brain.flat(q, x, z))
            score += room * 0.18f
            when (type) {
                Archetype.SHOOTER -> if (z < 6.8f) score += 0.30f
                Archetype.BIG_SCREEN -> if (z < 4.2f) score += 0.35f
                Archetype.SLASHER -> if (z > 4.2f) score += 0.15f
            }
            if (score > best) {
                best = score
                probe.set(x, 0f, z)
            }
        }
        if (best > -Float.MAX_VALUE) m.spot.set(probe)
    }

    // ---------------------------------------------------------------- iniciativa propia

    private fun mateBusy(me: Player): Boolean {
        if (session.picks.stage != Stage.IDLE || driving) return true
        for (p in players) {
            if (p === me || p.team != me.team || !p.active || p === session.controlled) continue
            val a = brain.minds[p.index].action
            if (a == OffAction.CUT || a == OffAction.AWAY_SCREEN || a == OffAction.HANDOFF || a == OffAction.DUNKER || a == OffAction.READ_PASS) return true
        }
        return false
    }

    /** Puerta atrás: su defensor mira al balón o se ha despegado. */
    private fun wantsCut(m: Real3v3Brain.Mind, owner: Player, dt: Float): Boolean {
        val me = m.me
        if (m.cutCooldown > 0f || session.match.mustClear || me.hoopDistance < 4.5f || owner.hoopDistance < 4.2f || mateBusy(me)) return false
        return ballWatching(me) && brain.chance((if (m.type == Archetype.SLASHER) 1.1f else 0.55f) * dt)
    }

    /** Va a por la entrega en mano si el portador bota hacia él o, de vez en cuando, por iniciativa propia. */
    private fun wantsHandOff(m: Real3v3Brain.Mind, owner: Player, gap: Float, dt: Float): Boolean {
        if (session.match.mustClear || owner.move != com.jb.hoops3v3.gameplay.Move.NONE || mateBusy(m.me) || gap > 4.6f || gap < 1f) return false
        val dx = m.me.pos.x - owner.pos.x
        val dz = m.me.pos.z - owner.pos.z
        val toward = (owner.vel.x * dx + owner.vel.z * dz) / gap
        if (owner === session.controlled) return toward > 1.05f && gap < 3.4f && toward > owner.speed * 0.85f
        return m.cutCooldown <= 0f && owner.hoopDistance > 5f && brain.chance(0.18f * dt)
    }

    companion object {
        /** Lo que tarda en leer a su defensor tras soltar el pase. */
        const val READ_MIN = 0.12f
        const val READ_MAX = 0.30f
        private const val BACK_TURNED = 0.55f
        private const val LOOSE_GUARD = 2.1f
        private const val CUT_TIME = 1.9f
        private const val FILL_TIME = 1.4f

        /** Dónde empieza una penetración y a qué velocidad hacia el aro. */
        const val DRIVE_RANGE = 4.5f
        /** Lanzado de verdad, la reacción empieza metro y medio antes: los de fuera tardan más en llegar que él. */
        private const val DRIVE_EARLY = 6.2f
        private const val EARLY_SPEED = 2.1f
        private const val DRIVE_SPEED = 1.35f
        private const val CALM_TIME = 0.45f
        private const val HELP_DEPTH = 3.6f
        const val DUNKER_X = 2.1f
        const val DUNKER_Z = 1.4f
        private const val DUNKER_TIME = 1.8f

        private const val AWAY_GAP = 0.85f
        private const val AWAY_ARRIVED = 0.50f
        private const val AWAY_HOLD = 0.70f
        private const val AWAY_LIMIT = 2.4f
        private const val AWAY_SNAG = 0.32f

        /** Puntos del arco que compara y con qué separación mínima trabaja. */
        private const val SPOTS = 13
        private const val EDGE = 0.03f
        private const val ARC = Court.THREE_POINT_RADIUS + 0.30f
        private const val SPOT_PERIOD = 0.25f
        private const val STICKY = 0.7f
        private const val NEAR_BALL = 4.3f
        private const val FAR_BALL = 9.5f
        private const val NEAR_MATE = 4.6f
        private const val CROWDING = 2.7f
        private const val MATE_ROOM = 2.6f
        private const val CALL_LANE = 0.75f
        private const val CALL_SPACE = 1.35f
        private const val V_CUT_WAIT = 0.9f
        private const val V_CUT_IN = 0.32f
        private const val V_CUT_OUT = 0.50f
    }
}
