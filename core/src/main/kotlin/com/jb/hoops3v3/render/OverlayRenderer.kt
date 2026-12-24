package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.NetPhysics
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Geometría dinámica en el mundo: sombras, anillos, estela, halos, barra de tiro y red. */
class OverlayRenderer : Disposable {
    private val renderer = ImmediateModeRenderer20(8192, false, true, 0)
    private val shadowColor = Color(0.10f, 0.07f, 0.24f, Palette.SHADOW_ALPHA)
    private val ink = Color()
    private val a = Vector3()
    private val b = Vector3()
    private val side = Vector3()
    private val axisU = Vector3()
    private val axisV = Vector3()
    private val center = Vector3()

    private val trail = Array(TRAIL) { Vector3() }
    private var trailCount = 0
    private var trailClock = 0f

    fun render(
        dt: Float, camera: Camera, session: GameSession, theme: CourtTheme, positions: Array<Vector3>, ballPos: Vector3
    ) {
        updateTrail(dt, session, ballPos)
        val gl = Gdx.gl
        gl.glEnable(GL20.GL_DEPTH_TEST)
        gl.glDepthFunc(GL20.GL_LEQUAL)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_BLEND)
        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        gl.glDepthMask(false)

        renderer.begin(camera.combined, GL20.GL_TRIANGLES)
        for (p in session.players) {
            if (!p.active) continue
            val at = positions[p.index]
            val long = if (p.prone) 0.85f else 0.50f
            shadow(at.x, at.z, 0.40f, long, if (p.prone) atan2(p.fallX, p.fallZ) else p.yaw, at.y, 0.012f + p.index * 0.0012f)
        }
        shadow(ballPos.x, ballPos.z, Court.R_BALL * 1.7f, Court.R_BALL * 1.7f, 0f, ballPos.y - Court.R_BALL, 0.020f)
        session.controlled?.let { markers(session, it, positions) }
        if (session.landingVisible) landingMarker(session)
        trail(camera)
        renderer.end()

        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)
        renderer.begin(camera.combined, GL20.GL_TRIANGLES)
        lamps(camera, theme)
        renderer.end()
        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        gl.glDepthMask(true)

        gl.glDisable(GL20.GL_BLEND)
        renderer.begin(camera.combined, GL20.GL_TRIANGLES)
        net(camera, session.world.net)
        renderer.end()
    }

    /** Anillo del jugador controlado, discos de los compañeros y receptor al que iría el pase. */
    private fun markers(session: GameSession, me: Player, positions: Array<Vector3>) {
        val at = positions[me.index]
        ring(at.x, at.z, 0.46f, 0.54f, ink(Palette.SUN_YELLOW, 0.95f))
        // Punta que indica hacia dónde mira.
        val fx = me.forward.x
        val fz = me.forward.z
        ink(Palette.SUN_YELLOW, 0.95f)
        vertex(at.x + fx * 0.72f, RING_Y, at.z + fz * 0.72f, ink)
        vertex(at.x + fx * 0.56f - fz * 0.13f, RING_Y, at.z + fz * 0.56f + fx * 0.13f, ink)
        vertex(at.x + fx * 0.56f + fz * 0.13f, RING_Y, at.z + fz * 0.56f - fx * 0.13f, ink)
        val receiver = if (session.hasBall(me)) session.passes.targetFor(me) else null
        for (p in session.players) {
            if (p === me || p.team != 0 || !p.active) continue
            val q = positions[p.index]
            if (p === receiver) {
                ring(q.x, q.z, 0.44f, 0.52f, ink(Palette.CORAL, 0.95f))
                ring(q.x, q.z, 0.60f, 0.63f, ink(Palette.CORAL, 0.55f))
            } else ring(q.x, q.z, 0.42f, 0.46f, ink(Palette.CORAL, 0.55f))
        }
    }

    /** Se dibuja lo último, sin prueba de profundidad: siempre legible. */
    fun renderShotBar(camera: Camera, session: GameSession, positions: Array<Vector3>) {
        val p = session.controlled ?: return
        if (!session.hasBall(p) || p.grounded || session.aerial.lob != null) return
        if (!p.shooting) return
        val gl = Gdx.gl
        gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_BLEND)
        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        renderer.begin(camera.combined, GL20.GL_TRIANGLES)

        axisU.set(camera.direction).crs(camera.up).nor()
        axisV.set(axisU).crs(camera.direction).nor()
        center.set(positions[p.index]).add(0f, 1.25f, 0f)
        val flight = 2f * p.apexTime
        val half = session.greenHalf(p) / flight
        val sweet = p.optimalAir / flight
        val progress = MathUtils.clamp((p.pressClock - GameSession.TAP_TIME) / flight, 0f, 1f)
        bar(-0.015f, 1.015f, 0.84f, 1.04f, ink(Palette.INK, 0.75f))
        bar(0f, 1f, 0.88f, 1.00f, ink(GREY, 0.75f))
        bar(sweet - half, sweet + half, 0.86f, 1.02f, ink(Palette.GOOD, 0.95f))
        val inside = abs(progress - sweet) <= half
        bar(progress - 0.012f, progress + 0.012f, 0.82f, 1.07f, ink(if (inside) Color.WHITE else Palette.IVORY, 1f))
        renderer.end()
    }

    /** Tramo del arco de tiro: 0 abajo, 1 arriba, en el plano de la cámara y a la derecha del tirador. */
    private fun bar(from: Float, to: Float, r0: Float, r1: Float, color: Color) {
        val segments = MathUtils.ceil((to - from) * 22f).coerceAtLeast(1)
        for (i in 0 until segments) {
            val t0 = (BAR_START + BAR_SPAN * (from + (to - from) * i / segments)) * MathUtils.degreesToRadians
            val t1 = (BAR_START + BAR_SPAN * (from + (to - from) * (i + 1) / segments)) * MathUtils.degreesToRadians
            billboard(t0, r0, color)
            billboard(t0, r1, color)
            billboard(t1, r1, color)
            billboard(t0, r0, color)
            billboard(t1, r1, color)
            billboard(t1, r0, color)
        }
    }

    private fun billboard(angle: Float, radius: Float, color: Color) {
        val u = cos(angle) * radius
        val v = sin(angle) * radius
        vertex(
            center.x + axisU.x * u + axisV.x * v,
            center.y + axisU.y * u + axisV.y * v,
            center.z + axisU.z * u + axisV.z * v, color
        )
    }

    /** Sombra de contacto difusa que encoge con la altura: su tamaño y separación del objeto dan la profundidad. */
    private fun shadow(x: Float, z: Float, rx: Float, rz: Float, yaw: Float, height: Float, y: Float) {
        val scale = 1f / (1f + 0.28f * height.coerceAtLeast(0f))
        val c = cos(yaw)
        val s = sin(yaw)
        for (i in 0 until SHADOW_SIDES) {
            shadowColor.a = Palette.SHADOW_ALPHA * scale
            vertex(x, y, z, shadowColor)
            shadowColor.a = 0f
            for (k in 0..1) {
                val t = MathUtils.PI2 * (i + k) / SHADOW_SIDES
                val lx = cos(t) * rx * scale
                val lz = sin(t) * rz * scale
                vertex(x + lx * c + lz * s, y, z - lx * s + lz * c, shadowColor)
            }
        }
    }

    private fun ring(x: Float, z: Float, r0: Float, r1: Float, color: Color) {
        for (i in 0 until RING_SIDES) {
            val t0 = MathUtils.PI2 * i / RING_SIDES
            val t1 = MathUtils.PI2 * (i + 1) / RING_SIDES
            vertex(x + cos(t0) * r0, RING_Y, z + sin(t0) * r0, color)
            vertex(x + cos(t0) * r1, RING_Y, z + sin(t0) * r1, color)
            vertex(x + cos(t1) * r1, RING_Y, z + sin(t1) * r1, color)
            vertex(x + cos(t0) * r0, RING_Y, z + sin(t0) * r0, color)
            vertex(x + cos(t1) * r1, RING_Y, z + sin(t1) * r1, color)
            vertex(x + cos(t1) * r0, RING_Y, z + sin(t1) * r0, color)
        }
    }

    /** Círculo de caída del rebote: se cierra conforme baja el balón. */
    private fun landingMarker(session: GameSession) {
        val t = session.timeToHeight(Court.R_BALL)
        val outer = 0.22f + 0.35f * MathUtils.clamp(t, 0f, 1f)
        ring(session.landingX, session.landingZ, outer - 0.035f, outer, ink(Palette.IVORY, 0.55f))
        ring(session.landingX, session.landingZ, 0.02f, 0.07f, ink(Palette.IVORY, 0.55f))
    }

    private fun updateTrail(dt: Float, session: GameSession, ballPos: Vector3) {
        if (!session.trail || session.handler.state != BallState.LOOSE) {
            // Se recoge desde la cola en lugar de desaparecer de golpe.
            if (trailCount > 0) trailCount--
            return
        }
        trailClock += dt
        if (trailClock < TRAIL_INTERVAL && trailCount > 0) return
        trailClock = 0f
        for (i in TRAIL - 1 downTo 1) trail[i].set(trail[i - 1])
        trail[0].set(ballPos)
        if (trailCount < TRAIL) trailCount++
    }

    private fun trail(camera: Camera) {
        for (i in 0 until trailCount - 1) {
            val w0 = Court.R_BALL * 0.8f * (1f - i / TRAIL.toFloat())
            val w1 = Court.R_BALL * 0.8f * (1f - (i + 1) / TRAIL.toFloat())
            ribbon(camera, trail[i], trail[i + 1], w0, w1, ink(Palette.SUN_YELLOW, 0.5f * (1f - i / TRAIL.toFloat())))
        }
    }

    /** Halos y charcos de luz de las farolas (mezcla aditiva). */
    private fun lamps(camera: Camera, theme: CourtTheme) {
        val power = 0.45f + 0.75f * theme.stars
        axisU.set(camera.direction).crs(camera.up).nor()
        axisV.set(axisU).crs(camera.direction).nor()
        for (x in CourtRenderer.LAMP_X) {
            center.set(x * CourtRenderer.LAMP_INSET, CourtRenderer.LAMP_Y - 0.12f, CourtRenderer.LAMP_Z + 0.35f)
            halo(0.45f, 0.75f * power)
            halo(1.7f, 0.30f * power)
            pool(x * 0.80f, 0.9f, 3.4f, 0.17f * power)
        }
    }

    private fun halo(radius: Float, alpha: Float) {
        for (i in 0 until HALO_SIDES) {
            billboard(0f, 0f, ink(Palette.LAMP, alpha))
            ink(Palette.LAMP, 0f)
            billboard(MathUtils.PI2 * i / HALO_SIDES, radius, ink)
            billboard(MathUtils.PI2 * (i + 1) / HALO_SIDES, radius, ink)
        }
    }

    private fun pool(x: Float, z: Float, radius: Float, alpha: Float) {
        for (i in 0 until HALO_SIDES) {
            vertex(x, POOL_Y, z, ink(Palette.LAMP, alpha))
            ink(Palette.LAMP, 0f)
            for (k in 0..1) {
                val t = MathUtils.PI2 * (i + k) / HALO_SIDES
                vertex(x + cos(t) * radius, POOL_Y, z + sin(t) * radius * 0.7f, ink)
            }
        }
    }

    private fun net(camera: Camera, net: NetPhysics) {
        val cords = net.cords
        for (i in cords.indices step 2) cord(camera, net, cords[i], cords[i + 1])
        val last = NetPhysics.NODES - NetPhysics.COLUMNS
        for (c in 0 until NetPhysics.COLUMNS) cord(camera, net, last + c, last + (c + 1) % NetPhysics.COLUMNS)
    }

    private fun cord(camera: Camera, net: NetPhysics, i: Int, j: Int) {
        a.set(net.x[i], net.y[i], net.z[i])
        b.set(net.x[j], net.y[j], net.z[j])
        ribbon(camera, a, b, CORD_HALF_WIDTH, CORD_HALF_WIDTH, Palette.IVORY)
    }

    /** Cinta orientada a cámara entre dos puntos. */
    private fun ribbon(camera: Camera, p: Vector3, q: Vector3, w0: Float, w1: Float, color: Color) {
        side.set(q).sub(p).crs(camera.position.x - p.x, camera.position.y - p.y, camera.position.z - p.z)
        if (side.len2() < 1e-10f) return
        side.nor()
        vertex(p.x + side.x * w0, p.y + side.y * w0, p.z + side.z * w0, color)
        vertex(p.x - side.x * w0, p.y - side.y * w0, p.z - side.z * w0, color)
        vertex(q.x - side.x * w1, q.y - side.y * w1, q.z - side.z * w1, color)
        vertex(p.x + side.x * w0, p.y + side.y * w0, p.z + side.z * w0, color)
        vertex(q.x - side.x * w1, q.y - side.y * w1, q.z - side.z * w1, color)
        vertex(q.x + side.x * w1, q.y + side.y * w1, q.z + side.z * w1, color)
    }

    private fun ink(base: Color, alpha: Float): Color {
        ink.set(base).a = alpha
        return ink
    }

    private fun vertex(x: Float, y: Float, z: Float, color: Color) {
        renderer.color(color.r, color.g, color.b, color.a)
        renderer.vertex(x, y, z)
    }

    override fun dispose() = renderer.dispose()

    private companion object {
        val GREY = Color(0.55f, 0.58f, 0.66f, 1f)
        const val SHADOW_SIDES = 14
        const val RING_SIDES = 28
        const val RING_Y = 0.024f
        const val HALO_SIDES = 16
        const val POOL_Y = 0.008f
        const val CORD_HALF_WIDTH = 0.006f
        const val TRAIL = 14
        const val TRAIL_INTERVAL = 1f / 60f
        const val BAR_START = -42f
        const val BAR_SPAN = 84f
    }
}
