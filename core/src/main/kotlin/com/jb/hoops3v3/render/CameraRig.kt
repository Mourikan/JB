package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.entities.SpringVector
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Cámara streetball: baja, cerca, elástica, con el aro y un compañero desmarcado siempre dentro del cuadro. */
class CameraRig {
    val camera = PerspectiveCamera(WIDE, 1280f, 720f).apply {
        near = 0.2f
        far = 110f
    }
    val shake = CameraShake()
    private val position = SpringVector(4.6f, 0.95f)
    private val target = SpringVector(8f, 0.95f)
    private val wantedPosition = Vector3()
    private val wantedTarget = Vector3()
    private val focus = Vector3()
    private val away = Vector3()
    private var started = false
    private var pullBack = 0f
    private var follow = 0f
    private var orbitClock = 0f
    private var reach = 0f
    private var outlet = -1
    private val view = Vector3()
    private var watched: GameSession? = null
    private var impacts = 0
    private var bursts = 0

    /** Campo de visión sin el golpe de zoom. */
    private var fov = WIDE

    // Primer plano de los duelos.
    private val closePosition = Vector3()
    private val closeAway = Vector3()
    private var closeAngle = 0f
    private var closeRise = 0f
    private var closing = false

    /** Mirada horizontal del encuadre normal: el joystick no gira aunque el primer plano rodee la jugada. */
    private val heading = Vector2(0f, -1f)

    /** Golpe de zoom de clavadas y tapones e inclinación del primer paso, de 1 a 0. */
    private var punch = 0f
    private var lean = 0f
    private var leanSide = 1f

    fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    /** Olvida la posición anterior: el siguiente encuadre entra directo. */
    fun cut() {
        started = false
        reach = 0f
        outlet = -1
    }

    /** Órbita lenta de los menús alrededor de la jugada, con la acción desplazada hacia la derecha. */
    fun orbit(dt: Float, ballPos: Vector3) {
        orbitClock += dt
        val angle = MathUtils.sin(orbitClock * 0.085f + 0.35f) * 1.35f
        wantedPosition.set(MathUtils.sin(angle) * 7.4f, 2.5f + 0.7f * MathUtils.sin(orbitClock * 0.13f), 3.4f + MathUtils.cos(angle) * 7.4f)
        wantedTarget.set(ballPos.x * 0.35f, 1.55f, 2.4f + ballPos.z * 0.22f)
        away.set(wantedTarget).sub(wantedPosition)
        away.y = 0f
        away.nor()
        // Mira a la izquierda de la acción para dejarla fuera del panel.
        wantedTarget.add(away.z * ORBIT_SHIFT, 0f, -away.x * ORBIT_SHIFT)
        drive(dt)
        fov += (WIDE - fov) * (1f - exp(-4f * dt))
        camera.fieldOfView = fov
        punch = 0f
        lean = 0f
        aim(null)
    }

    private fun accents(dt: Float, session: GameSession, me: Player) {
        if (session !== watched) {
            watched = session
            impacts = session.impacts
            bursts = me.firstSteps
            punch = 0f
            lean = 0f
        }
        punch *= exp(-7f * dt)
        lean *= exp(-4.5f * dt)
        if (session.impacts != impacts) punch = 1f
        impacts = session.impacts
        var total = 0
        for (p in session.players) if (p.team == me.team) total += p.firstSteps
        if (total > bursts && session.hasBall(me)) {
            lean = 1f
            // Hacia el lado por el que arranca, visto desde la cámara.
            leanSide = if (me.forward.x * -camera.direction.z + me.forward.z * camera.direction.x >= 0f) 1f else -1f
        }
        bursts = total
    }

    fun update(dt: Float, session: GameSession, positions: Array<Vector3>, ballPos: Vector3, director: ClutchTimeDirector) {
        val owner = session.handler.owner
        // Durante el festejo la cámara es para quien la metió.
        val me = session.celebration.scorer ?: session.controlled ?: owner ?: session.players[0]
        // Sin balón el encuadre se reparte con la jugada.
        val attached = owner === me
        follow += ((if (attached) 0f else 0.38f) - follow) * (1f - exp(-3f * dt))
        focus.set(positions[me.index])
        away.set(ballPos.x, focus.y, ballPos.z)
        focus.lerp(away, follow)

        // El sesgo en +Z mantiene la cámara dentro de la cancha aunque el jugador esté bajo el aro.
        away.set((focus.x - Court.HOOP_X) * 0.72f, 0f, focus.z - Court.HOOP_Z + 3.4f)
        if (away.z < 1.4f) away.z = 1.4f
        away.nor()

        val me2 = positions[me.index]
        val behind = maxOf(
            (me2.x - focus.x) * away.x + (me2.z - focus.z) * away.z,
            (ballPos.x - focus.x) * away.x + (ballPos.z - focus.z) * away.z
        ).coerceIn(0f, MAX_PULL_BACK)
        pullBack += (behind - pullBack) * (1f - exp(-3f * dt))

        frame(pullBack)
        reach += (outletReach(session, me, positions) - reach) * (1f - exp(-2.2f * dt))
        frame(pullBack + reach)
        if (session.handler.state == BallState.LOOSE && ballPos.y > 1f) wantedTarget.lerp(ballPos, 0.14f)
        accents(dt, session, me)
        drive(dt)

        // Zoom al atacar el aro; se cierra más en clavadas y alley-oops.
        val finishing = session.players.any { it.move == Move.DUNK || it.move == Move.OOP }
        val wanted = when {
            finishing -> TIGHT
            attached && me.drivingToHoop() -> ATTACK
            else -> WIDE
        }
        fov += (wanted - fov) * (1f - exp(-4f * dt))
        camera.fieldOfView = fov - PUNCH_ZOOM * punch
        aim(director, session)
        keepHoopInFrame(1f - director.closeUp)
    }

    /** Rodea la disputa por el ángulo más despejado, baja y cerca, y se cierra sobre ella. */
    private fun closeUp(director: ClutchTimeDirector, session: GameSession) {
        val k = director.closeUp
        if (k <= 0f) {
            closing = false
            return
        }
        if (!closing) {
            closing = true
            var best = Float.MAX_VALUE
            for (angle in CLOSE_ANGLES) for (rise in CLOSE_RISES) {
                closeFrom(director.focus, angle, rise)
                val cost = obstruction(session, director.focus) + 0.1f * rise + 0.03f * abs(closePosition.x)
                if (cost < best) {
                    best = cost
                    closeAngle = angle
                    closeRise = rise
                }
            }
        }
        closeFrom(director.focus, closeAngle, closeRise)
        camera.position.lerp(closePosition, k)
        away.set(target.value).lerp(director.focus, k)
        camera.direction.set(away).sub(camera.position).nor()
        camera.fieldOfView = MathUtils.lerp(camera.fieldOfView, CLOSE_FOV, k)
    }

    /** Punto de vista del primer plano sin salirse de la cancha. */
    private fun closeFrom(focus: Vector3, angle: Float, rise: Float) {
        closeAway.set(-heading.x, 0f, -heading.y).rotate(Vector3.Y, angle)
        closePosition.set(focus).mulAdd(closeAway, CLOSE_DISTANCE)
        closePosition.x = MathUtils.clamp(closePosition.x, -CLOSE_X, CLOSE_X)
        closePosition.z = min(closePosition.z, CLOSE_Z)
        closePosition.y = focus.y + rise
    }

    /** En pleno primer plano, quien no juega el duelo y se cruza pegado a la cámara no se dibuja: taparía la disputa entera. */
    fun blocked(session: GameSession, p: Player, director: ClutchTimeDirector): Boolean {
        val clutch = session.clutch
        if (director.closeUp < 0.10f || p === clutch.attacker || p === clutch.defender || session.hasBall(p)) return false
        val fx = camera.direction.x
        val fz = camera.direction.z
        val length = max(Vector2.len(fx, fz), 0.1f)
        val px = p.pos.x - camera.position.x
        val pz = p.pos.z - camera.position.z
        val along = (px * fx + pz * fz) / length
        return along > -0.6f && along < CLOSE_VEIL && abs(px * fz - pz * fx) / length < BODY + along.coerceAtLeast(0f) * 0.30f
    }

    /** Cuánto tapan la disputa los que no la juegan, vistos desde [closePosition]; pegados a la cámara tapan más. */
    private fun obstruction(session: GameSession, focus: Vector3): Float {
        val dx = focus.x - closePosition.x
        val dz = focus.z - closePosition.z
        val length = max(Vector2.len(dx, dz), 0.1f)
        var sum = 0f
        for (p in session.players) {
            if (p === session.clutch.attacker || p === session.clutch.defender) continue
            val px = p.pos.x - closePosition.x
            val pz = p.pos.z - closePosition.z
            val along = (px * dx + pz * dz) / length
            if (along < -0.4f || along > length - 0.3f) continue
            // Media anchura del encuadre a esa altura más el cuerpo.
            val reach = BODY + along.coerceAtLeast(0f) * CLOSE_SPREAD
            val aside = abs(px * dz - pz * dx) / length
            if (aside < reach) sum += (1f - aside / reach) * (1f + (length - along) / length)
        }
        return sum
    }

    /** Coloca la cámara deseada a [extra] metros más de lo normal por detrás de [focus]. */
    private fun frame(extra: Float) {
        wantedPosition.set(focus.x, HEIGHT + 0.25f * focus.y + 0.16f * extra, focus.z).mulAdd(away, DISTANCE + extra)
        wantedTarget.set(focus.x, 0.95f + 0.4f * focus.y, focus.z).lerp(HOOP, HOOP_WEIGHT)
    }

    /**
     * Metros que hay que alejarse para que entre en cuadro el compañero más útil: desmarcado y barato de encuadrar.
     * Cambia de compañero solo si otro es claramente mejor, para que la cámara no dude.
     */
    private fun outletReach(session: GameSession, me: Player, positions: Array<Vector3>): Float {
        view.set(wantedTarget).sub(wantedPosition).nor()
        val flat = Vector2.len(view.x, view.z)
        val fx = view.x / flat
        val fz = view.z / flat
        val half = MathUtils.sinDeg(camera.fieldOfView / 2f) / MathUtils.cosDeg(camera.fieldOfView / 2f)
        val wide = half * camera.viewportWidth / camera.viewportHeight * OUTLET_X
        val low = MathUtils.atan2(-view.y, flat) + MathUtils.atan2(half * OUTLET_Y, 1f)
        var best = -1
        var bestScore = -Float.MAX_VALUE
        var bestReach = 0f
        for (p in session.players) {
            if (p === me || p.team != me.team || !p.active) continue
            val dx = positions[p.index].x - wantedPosition.x
            val dz = positions[p.index].z - wantedPosition.z
            val depth = dx * fx + dz * fz
            val across = abs(dx * -fz + dz * fx) + 0.45f
            // Por los lados lo limita el ancho; por abajo, que los pies no se salgan del borde inferior.
            val need = max(across / wide - depth, wantedPosition.y / MathUtils.sin(low) * MathUtils.cos(low) - depth)
            val cost = MathUtils.clamp(need, 0f, MAX_REACH)
            val score = min(session.openness(p), 3f) - 0.8f * cost - (if (need > MAX_REACH) 3f else 0f) + (if (p.index == outlet) 0.9f else 0f)
            if (score > bestScore) {
                bestScore = score
                best = p.index
                bestReach = cost
            }
        }
        outlet = best
        return bestReach
    }

    private fun drive(dt: Float) {
        if (started) {
            position.step(dt, wantedPosition)
            target.step(dt, wantedTarget)
        } else {
            started = true
            position.snap(wantedPosition)
            target.snap(wantedTarget)
        }
        shake.step(dt)
    }

    private fun aim(director: ClutchTimeDirector?, session: GameSession? = null) {
        camera.position.set(position.value)
        camera.up.set(0f, 1f, 0f)
        camera.direction.set(target.value).sub(position.value).nor()
        val flat = Vector2.len(camera.direction.x, camera.direction.z)
        if (flat > 1e-4f) heading.set(camera.direction.x / flat, camera.direction.z / flat)
        if (director != null && session != null) closeUp(director, session)
        shake.apply(camera.position)
        if (lean > 0.004f) camera.up.rotate(camera.direction, LEAN_ANGLE * lean * leanSide)
        camera.update()
    }

    /** Si el aro se acerca al borde, la mira gira lo justo para devolverlo al cuadro. */
    private fun keepHoopInFrame(share: Float) {
        if (share <= 0f) return
        repeat(3) {
            focus.set(HOOP).prj(camera.combined)
            val overX = focus.x - MathUtils.clamp(focus.x, -SAFE_X, SAFE_X)
            val overY = focus.y - MathUtils.clamp(focus.y, SAFE_LOW, SAFE_Y)
            if (overX == 0f && overY == 0f) return
            val halfV = camera.fieldOfView * 0.5f
            camera.direction.rotate(camera.up, -overX * share * halfV * camera.viewportWidth / camera.viewportHeight)
            away.set(camera.direction).crs(camera.up).nor()
            camera.direction.rotate(away, overY * share * halfV)
            camera.update()
        }
    }

    /** Convierte el joystick (x derecha, y adelante) a dirección en el suelo relativa a la vista. */
    fun toWorld(stick: Vector2, out: Vector2): Vector2 {
        val fx = heading.x
        val fz = heading.y
        return out.set(-fz * stick.x + fx * stick.y, fx * stick.x + fz * stick.y)
    }

    private companion object {
        val HOOP = Vector3(Court.HOOP_X, Court.HOOP_Y, Court.HOOP_Z)
        const val DISTANCE = 6.1f
        const val HEIGHT = 3.7f
        const val MAX_PULL_BACK = 6f
        const val ORBIT_SHIFT = 2.1f
        const val HOOP_WEIGHT = 0.36f
        const val WIDE = 50f
        const val ATTACK = 46f
        const val TIGHT = 42f
        const val PUNCH_ZOOM = 2.6f
        const val LEAN_ANGLE = 1.8f

        /** Primer plano: apertura, distancia, giros y alturas entre los que elige y límites para no salirse de la cancha. */
        const val CLOSE_FOV = 32f
        const val CLOSE_DISTANCE = 6.2f
        const val CLOSE_SPREAD = 0.22f
        const val BODY = 0.55f
        const val CLOSE_VEIL = 3.6f
        val CLOSE_ANGLES = floatArrayOf(38f, -38f, 24f, -24f, 56f, -56f)
        val CLOSE_RISES = floatArrayOf(0.25f, 1.1f)
        const val CLOSE_X = 8.2f
        const val CLOSE_Z = 11.9f

        /** Zona de la pantalla reservada al aro: por encima de los botones y por debajo del marcador. */
        const val SAFE_X = 0.72f
        const val SAFE_LOW = 0.16f
        const val SAFE_Y = 0.60f

        /** El compañero de salida se mantiene dentro de esta fracción del cuadro. */
        const val OUTLET_X = 0.90f
        const val OUTLET_Y = 0.92f
        const val MAX_REACH = 4.5f
    }
}
