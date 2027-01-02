package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.NetPhysics
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Geometría dinámica en el mundo: sombras, anillos, brillo del arco, halos y conos de las farolas, barra de tiro y red. */
class OverlayRenderer(private val batch: GlazeBatch) {
    private val shadowColor = Color(0.16f, 0.08f, 0.05f, Palette.SHADOW_ALPHA)
    private val ink = Color()
    private val a = Vector3()
    private val b = Vector3()
    private val side = Vector3()
    private val axisU = Vector3()
    private val axisV = Vector3()
    private val center = Vector3()
    private var arcGlow = 0f
    private var arcBeat = 0f

    /** [dt]: el brillo del arco late en segundos, no en cuadros. */
    fun render(
        dt: Float, camera: Camera, session: GameSession, theme: CourtTheme, positions: Array<Vector3>, ballPos: Vector3
    ) {
        net(camera, session.world.net)
        for (p in session.players) {
            if (!p.active) continue
            val at = positions[p.index]
            shadow(at.x, at.z, 0.40f, 0.50f, p.yaw, at.y, 0.012f + p.index * 0.0012f)
        }
        shadow(ballPos.x, ballPos.z, Court.R_BALL * 1.7f, Court.R_BALL * 1.7f, 0f, ballPos.y - Court.R_BALL, 0.020f)
        session.controlled?.let { markers(session, it, positions) }
        arc(dt, session)
        batch.luminous = true
        lamps(camera, theme)
        batch.luminous = false
    }

    /** Anillo del jugador controlado, discos de los compañeros y receptor al que iría el pase. */
    private fun markers(session: GameSession, me: Player, positions: Array<Vector3>) {
        val at = positions[me.index]
        // Aro negro con filos blancos: se lee igual sobre parqué claro que sobre la zona.
        ring(at.x, at.z, 0.475f, 0.64f, ink(Palette.LINE, 0.95f))
        ring(at.x, at.z, 0.50f, 0.615f, ink(RING_BLACK, 1f))
        if (session.hasBall(me)) disc(at.x, at.z, 0.27f, ink(Palette.BALL, 0.92f))
        // Al cambiar de jugador una onda se cierra sobre él.
        val fresh = 1f - session.autoSwitch.sinceSwitch / SWITCH_FLASH
        if (fresh > 0f) ring(at.x, at.z, 0.64f + 0.75f * fresh, 0.72f + 0.80f * fresh, ink(RING_BLACK, 0.80f * fresh))
        fatigue(session, me, at)
        // Galones que indican hacia dónde mira: más, cuanto más corre.
        val count = 1 + MathUtils.clamp((Vector2.len(me.vel.x, me.vel.z) / 2.2f).toInt(), 0, 2)
        for (i in 0 until count) {
            chevron(at, me, 0.74f + i * 0.17f, 0.155f, ink(RING_BLACK, 0.95f))
            chevron(at, me, 0.765f + i * 0.17f, 0.105f, ink(Palette.LINE, 1f))
        }
        val receiver = if (session.hasBall(me)) session.passes.targetFor(me) else null
        for (p in session.players) {
            if (p === me || p.team != 0 || !p.active) continue
            val q = positions[p.index]
            if (p === receiver) {
                // Diana partida en cuatro: a quién iría el pase.
                for (k in 0 until 4) {
                    val t = MathUtils.PI2 * (k + 0.5f) / 4f
                    sector(q.x, q.z, 0.425f, 0.615f, t - 0.60f, t + 0.60f, ink(RING_BLACK, 1f))
                    sector(q.x, q.z, 0.450f, 0.590f, t - 0.55f, t + 0.55f, ink(Palette.LINE, 1f))
                }
            } else ring(q.x, q.z, 0.43f, 0.48f, ink(Palette.CORAL, 0.75f))
        }
    }

    /** Arco fino a los pies: el ritmo que queda para fintar. Con todo el ritmo no se dibuja. */
    private fun fatigue(session: GameSession, me: Player, at: Vector3) {
        val left = session.balance.rhythmStamina(me)
        val tired = session.balance.fatigued(me)
        if (left > 0.97f && !tired) return
        val shown = Math.round(FATIGUE_SIDES * left)
        for (i in 0 until FATIGUE_SIDES) {
            ink(if (tired) Palette.BAD else RING_BLACK, if (i < shown) 0.85f else 0.16f)
            // Centrado en la parte de abajo de la pantalla, delante de los pies.
            val t0 = MathUtils.PI * (0.75f - 0.5f * i / FATIGUE_SIDES)
            val t1 = MathUtils.PI * (0.75f - 0.5f * (i + 0.8f) / FATIGUE_SIDES)
            band(at.x, at.z, 0.70f, 0.76f, t1, t0)
        }
    }

    /** Galón abierto de grosor [thick] cuya punta queda a [reach] más su anchura por delante del jugador. */
    private fun chevron(at: Vector3, me: Player, reach: Float, thick: Float, color: Color) {
        val fx = me.forward.x
        val fz = me.forward.z
        for (s in -1..1 step 2) {
            val sx = -fz * s * CHEVRON
            val sz = fx * s * CHEVRON
            val near = reach - 0.11f
            quad(
                at.x + fx * reach, at.z + fz * reach, at.x + fx * (reach + thick), at.z + fz * (reach + thick),
                at.x + fx * (near + thick) + sx, at.z + fz * (near + thick) + sz, at.x + fx * near + sx, at.z + fz * near + sz, color
            )
        }
    }

    private fun quad(ax: Float, az: Float, bx: Float, bz: Float, cx: Float, cz: Float, dx: Float, dz: Float, color: Color) {
        vertex(ax, RING_Y, az, color)
        vertex(bx, RING_Y, bz, color)
        vertex(cx, RING_Y, cz, color)
        vertex(ax, RING_Y, az, color)
        vertex(cx, RING_Y, cz, color)
        vertex(dx, RING_Y, dz, color)
    }

    private fun sector(x: Float, z: Float, r0: Float, r1: Float, from: Float, to: Float, color: Color) {
        for (i in 0 until SECTOR_SIDES) {
            val t0 = MathUtils.lerp(from, to, i / SECTOR_SIDES.toFloat())
            val t1 = MathUtils.lerp(from, to, (i + 1) / SECTOR_SIDES.toFloat())
            quad(x + cos(t0) * r0, z + sin(t0) * r0, x + cos(t0) * r1, z + sin(t0) * r1, x + cos(t1) * r1, z + sin(t1) * r1, x + cos(t1) * r0, z + sin(t1) * r0, color)
        }
    }

    private fun disc(x: Float, z: Float, r: Float, color: Color) {
        for (i in 0 until RING_SIDES) {
            val t0 = MathUtils.PI2 * i / RING_SIDES
            val t1 = MathUtils.PI2 * (i + 1) / RING_SIDES
            vertex(x, RING_Y, z, color)
            vertex(x + cos(t0) * r, RING_Y, z + sin(t0) * r, color)
            vertex(x + cos(t1) * r, RING_Y, z + sin(t1) * r, color)
        }
    }

    private fun band(x: Float, z: Float, r0: Float, r1: Float, t0: Float, t1: Float) {
        vertex(x + cos(t0) * r0, RING_Y, z + sin(t0) * r0, ink)
        vertex(x + cos(t0) * r1, RING_Y, z + sin(t0) * r1, ink)
        vertex(x + cos(t1) * r1, RING_Y, z + sin(t1) * r1, ink)
        vertex(x + cos(t0) * r0, RING_Y, z + sin(t0) * r0, ink)
        vertex(x + cos(t1) * r1, RING_Y, z + sin(t1) * r1, ink)
        vertex(x + cos(t1) * r0, RING_Y, z + sin(t1) * r0, ink)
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

    /** Con el balón recién ganado, la línea pintada del arco brilla hasta que se cruza hacia fuera. */
    private fun arc(dt: Float, session: GameSession) {
        val on = session.match.mustClear && session.match.phase == Phase.LIVE_PLAY
        arcGlow += ((if (on) 1f else 0f) - arcGlow) * (1f - exp(-dt * if (on) 6.3f else 3.7f))
        if (arcGlow < 0.02f) return
        arcBeat = (arcBeat + 3f * dt) % MathUtils.PI2
        val alpha = arcGlow * (0.74f + 0.20f * sin(arcBeat))
        val color = if (session.match.possession == 0) Palette.CORAL else Palette.STEEL
        val line = Court.THREE_POINT_RADIUS - LINE_HALF
        for (i in 0 until ARC_SIDES) {
            // De esquina a esquina, por dentro de la cancha.
            val t0 = MathUtils.lerp(ARC_FROM, MathUtils.PI - ARC_FROM, i / ARC_SIDES.toFloat())
            val t1 = MathUtils.lerp(ARC_FROM, MathUtils.PI - ARC_FROM, (i + 1) / ARC_SIDES.toFloat())
            strip(t0, t1, line - ARC_SPREAD, line - LINE_HALF, 0f, alpha, color)
            strip(t0, t1, line - LINE_HALF, line + LINE_HALF, alpha, alpha, color)
            strip(t0, t1, line + LINE_HALF, line + ARC_SPREAD, alpha, 0f, color)
        }
    }

    private fun strip(t0: Float, t1: Float, r0: Float, r1: Float, a0: Float, a1: Float, color: Color) {
        spoke(t0, r0, a0, color)
        spoke(t0, r1, a1, color)
        spoke(t1, r1, a1, color)
        spoke(t0, r0, a0, color)
        spoke(t1, r1, a1, color)
        spoke(t1, r0, a0, color)
    }

    private fun spoke(t: Float, r: Float, alpha: Float, color: Color) =
        vertex(Court.HOOP_X + cos(t) * r, ARC_Y, Court.HOOP_Z + sin(t) * r, ink(color, alpha))

    /** Halos y charcos de luz de las farolas (mezcla aditiva). */
    private fun lamps(camera: Camera, theme: CourtTheme) {
        val power = 0.45f + 0.25f * theme.stars
        axisU.set(camera.direction).crs(camera.up).nor()
        axisV.set(axisU).crs(camera.direction).nor()
        for (x in CourtSculptor.LAMP_X) {
            center.set(x * CourtSculptor.LAMP_INSET, CourtSculptor.LAMP_Y - 0.12f, CourtSculptor.LAMP_Z + 0.35f)
            halo(0.45f, 0.75f * power)
            halo(1.7f, 0.30f * power)
            pool(x * 0.80f, 0.9f, 3.4f, 0.17f * power)
            cone(camera, x * 0.80f, 0.9f, 0.07f * power)
        }
    }

    /** Haz volumétrico de la pantalla al suelo: denso en el eje y nulo en los bordes. */
    private fun cone(camera: Camera, footX: Float, footZ: Float, alpha: Float) {
        a.set(center)
        b.set(footX, 0f, footZ).sub(a)
        side.set(b).crs(camera.position.x - a.x, camera.position.y - a.y, camera.position.z - a.z).nor()
        for (i in 0 until CONE_STEPS) {
            val t0 = i / CONE_STEPS.toFloat()
            val t1 = (i + 1) / CONE_STEPS.toFloat()
            for (s in -1..1 step 2) for (core in 0..1) {
                // Dos capas: haz ancho y núcleo estrecho.
                val spread = if (core == 0) 1f else 0.45f
                val w0 = s * spread * (0.20f + 1.95f * t0)
                val w1 = s * spread * (0.20f + 1.95f * t1)
                val a0 = alpha * (1f - t0) * (1f - 0.35f * t0)
                val a1 = alpha * (1f - t1) * (1f - 0.35f * t1)
                beam(t0, 0f, a0)
                beam(t0, w0, 0f)
                beam(t1, w1, 0f)
                beam(t0, 0f, a0)
                beam(t1, w1, 0f)
                beam(t1, 0f, a1)
            }
        }
    }

    private fun beam(t: Float, across: Float, alpha: Float) =
        vertex(a.x + b.x * t + side.x * across, a.y + b.y * t + side.y * across, a.z + b.z * t + side.z * across, ink(Palette.LAMP, alpha))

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
        var i = 0
        while (i + 1 < cords.size) {
            cord(camera, net, cords[i], cords[i + 1])
            i += 2
        }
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

    private fun vertex(x: Float, y: Float, z: Float, color: Color) = batch.vertex(x, y, z, color)

    private companion object {
        const val SHADOW_SIDES = 9
        private const val SWITCH_FLASH = 0.35f
        private const val FATIGUE_SIDES = 12
        const val RING_SIDES = 28
        private const val SECTOR_SIDES = 5

        /** Media anchura del galón, en metros. */
        private const val CHEVRON = 0.19f
        private val RING_BLACK = Color(0.04f, 0.045f, 0.06f, 1f)
        const val RING_Y = 0.024f
        const val HALO_SIDES = 9
        private const val ARC_SIDES = 28

        /** Ángulo en el que el arco sale por el fondo de la cancha. */
        private const val ARC_FROM = -0.22f
        private const val LINE_HALF = 0.03f
        private const val ARC_SPREAD = 0.17f
        private const val ARC_Y = 0.010f
        const val POOL_Y = 0.008f
        const val CONE_STEPS = 3
        const val CORD_HALF_WIDTH = 0.006f
    }
}
