package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Polvo, chispas, ondas de choque y estelas del balón y de la mano que remata o tapona. Todo sale de los sucesos de [GameWatcher]. */
class VfxRenderer(private val batch: GlazeBatch) {
    private enum class Shape { DUST, SPARK, RING }

    private class Particle {
        var shape = Shape.DUST
        var age = 0f
        var life = 0f
        var size = 0f
        var alpha = 0f
        var spin = 0f
        val pos = Vector3()
        val vel = Vector3()
        val color = Color()
    }

    private val pool = Array(CAPACITY) { Particle() }
    private var cursor = 0

    // Azar propio del dibujo: la simulación tiene el suyo y sigue siendo determinista.
    private val random = Random(7)
    private val trail = Array(TRAIL) { Vector3() }
    private var trailCount = 0

    /** Estela corta de la mano. */
    private val swipe = Array(SWIPE) { Vector3() }
    private var swipeCount = 0
    private var swipeClock = 0f
    private var trailClock = 0f
    private var trailHue = 0f

    /** Tiro perfecto: la estela va de verde a dorado. */
    private var perfect = false
    private val ink = Color()
    private val u = Vector3()
    private val v = Vector3()
    private val side = Vector3()

    private fun next(shape: Shape, life: Float, size: Float, alpha: Float, color: Color): Particle {
        val p = pool[cursor]
        cursor = (cursor + 1) % CAPACITY
        p.shape = shape
        p.age = 0f
        p.life = life
        p.size = size
        p.alpha = alpha
        p.spin = random.nextFloat() * MathUtils.PI2
        p.color.set(color)
        return p
    }

    private fun spread(range: Float) = (random.nextFloat() - 0.5f) * 2f * range

    fun react(cue: Cue, theme: CourtTheme) {
        when (cue.kind) {
            CueKind.CUT -> dust(cue, theme, 4, 0.10f, 0.9f)
            CueKind.BURST -> dust(cue, theme, 9, 0.13f, 1.5f)
            CueKind.LAND -> dust(cue, theme, (4 * cue.power).toInt() + 2, 0.11f, 1.1f)
            CueKind.DUNK_LAND -> {
                dust(cue, theme, 16, 0.17f, 2.6f)
                ring(cue, 2.7f, 0.50f, 0.55f, Palette.IVORY)
                ring(cue, 1.7f, 0.62f, 0.45f, theme.paintB)
            }
            CueKind.BLOCK -> {
                sparks(cue.pos, 14, 3.8f, Color.WHITE)
                sparks(cue.pos, 8, 2.8f, theme.paintC)
            }
            CueKind.PIN -> {
                sparks(cue.pos, 20, 4.6f, Color.WHITE)
                sparks(cue.pos, 10, 3.0f, Palette.SUN_YELLOW)
                dust(cue, theme, 5, 0.09f, 1.2f)
            }
            CueKind.DUNK -> sparks(cue.pos, 14, 3.8f, Palette.SUN_YELLOW)
            // Ráfaga corta en el aro, encima de la del propio mate.
            CueKind.SHOWTIME -> {
                sparks(cue.pos, 16, 4.6f, Color.WHITE)
                dust(cue, theme, 4, 0.08f, 1.1f)
            }
            CueKind.POSTER -> {
                sparks(cue.pos, 22, 5.0f, Palette.CORAL)
                dust(cue, theme, 6, 0.09f, 1.4f)
            }
            CueKind.CLAP -> sparks(cue.pos, 5, 1.6f, Color.WHITE)
            CueKind.SLAP -> sparks(cue.pos, 5 + (7 * cue.power).toInt(), 2.4f, Color.WHITE)
            CueKind.BODY -> {
                // Un golpe a ras de suelo levanta el polvo de las zapatillas.
                if (cue.pos.y < 1.4f) dust(cue, theme, 5 + (7 * cue.power).toInt(), 0.12f, 1.3f, 0.01f)
                else sparks(cue.pos, 6, 1.8f, theme.lit)
            }
            CueKind.TRIPLE -> sparks(cue.pos, 16, 2.6f, theme.paintC)
            CueKind.PERFECT -> {
                sparks(cue.pos, 8, 1.9f, Palette.GOOD)
                sparks(cue.pos, 6, 1.6f, Palette.SUN_YELLOW)
            }
            else -> Unit
        }
    }

    private fun dust(cue: Cue, theme: CourtTheme, count: Int, size: Float, speed: Float, height: Float = cue.pos.y) {
        repeat(count) {
            val p = next(Shape.DUST, 0.38f + 0.40f * random.nextFloat(), size * (0.7f + 0.7f * random.nextFloat()), 0.34f, theme.lit)
            p.color.lerp(theme.apron, 0.34f)
            val a = random.nextFloat() * MathUtils.PI2
            // El polvo sale despedido en contra del impulso.
            p.vel.set(cos(a) * 0.6f - cue.dirX * 0.7f, 0.35f + 0.5f * random.nextFloat(), sin(a) * 0.6f - cue.dirZ * 0.7f).scl(speed * (0.5f + 0.6f * random.nextFloat()))
            p.pos.set(cue.pos.x + spread(0.12f), height + 0.04f, cue.pos.z + spread(0.12f))
        }
    }

    private fun sparks(from: Vector3, count: Int, speed: Float, color: Color) {
        repeat(count) {
            val p = next(Shape.SPARK, 0.30f + 0.40f * random.nextFloat(), 0.014f + 0.012f * random.nextFloat(), 1f, color)
            val a = random.nextFloat() * MathUtils.PI2
            p.vel.set(cos(a), 0.25f + spread(0.7f), sin(a)).nor().scl(speed * (0.45f + 0.75f * random.nextFloat()))
            p.pos.set(from).mulAdd(p.vel, 0.03f)
        }
    }

    private fun ring(cue: Cue, radius: Float, life: Float, alpha: Float, color: Color) {
        val p = next(Shape.RING, life, radius, alpha, color)
        p.pos.set(cue.pos.x, 0.030f, cue.pos.z)
        p.vel.setZero()
    }

    /** Mano lanzada en este instante o nulo si no hay ninguna. La estela mide tiempo, no cuadros: igual a 60 que a 120 Hz. */
    fun swing(dt: Float, hand: Vector3?) {
        swipeClock += dt
        if (hand != null && swipeCount == 0) {
            swipe[0].set(hand)
            swipeCount = 1
            swipeClock = 0f
        }
        while (swipeClock >= TRAIL_INTERVAL) {
            swipeClock -= TRAIL_INTERVAL
            if (hand == null) {
                if (swipeCount > 0) swipeCount--
                continue
            }
            for (i in SWIPE - 1 downTo 1) swipe[i].set(swipe[i - 1])
            swipe[0].set(hand)
            if (swipeCount < SWIPE) swipeCount++
        }
    }

    fun update(dt: Float, session: GameSession, ballPos: Vector3) {
        for (p in pool) {
            if (p.age >= p.life) continue
            p.age += dt
            when (p.shape) {
                Shape.DUST -> p.vel.scl(1f - (3.2f * dt).coerceAtMost(1f))
                Shape.SPARK -> p.vel.y -= Court.GRAVITY * 0.9f * dt
                Shape.RING -> Unit
            }
            p.pos.mulAdd(p.vel, dt)
            if (p.shape == Shape.SPARK && p.pos.y < 0.02f) {
                p.pos.y = 0.02f
                p.vel.y *= -0.4f
            }
        }
        trailHue += dt
        if (!session.trail || session.handler.state != BallState.LOOSE) {
            // Se recoge desde la cola en lugar de desaparecer de golpe.
            trailClock += dt
            while (trailClock >= TRAIL_INTERVAL) {
                trailClock -= TRAIL_INTERVAL
                if (trailCount > 0) trailCount--
            }
            return
        }
        perfect = session.perfectShot
        trailClock += dt
        if (trailClock < TRAIL_INTERVAL && trailCount > 0) return
        trailClock = 0f
        for (i in TRAIL - 1 downTo 1) trail[i].set(trail[i - 1])
        trail[0].set(ballPos)
        if (trailCount < TRAIL) trailCount++
    }

    fun render(camera: Camera, theme: CourtTheme, ballPos: Vector3) {
        u.set(camera.direction).crs(camera.up).nor()
        v.set(u).crs(camera.direction).nor()
        for (p in pool) if (p.age < p.life) when (p.shape) {
            Shape.DUST -> puff(p)
            Shape.RING -> shock(p)
            Shape.SPARK -> Unit
        }
        if (trailCount > 1) {
            // Color de la cancha más el brillo del balón.
            ribbonTrail(camera, ballPos, trail, trailCount, 0.92f, if (perfect) Palette.GOOD else Palette.SUN_YELLOW, if (perfect) Palette.SUN_YELLOW else theme.paintC, 0.92f)
        }
        if (swipeCount > 1) ribbonTrail(camera, swipe[0], swipe, swipeCount, 0.70f, Color.WHITE, theme.paintC, 0.60f)
        batch.luminous = true
        for (p in pool) if (p.age < p.life && p.shape == Shape.SPARK) streak(camera, p)
        if (trailCount > 1) glow(ballPos, 0.42f + 0.05f * sin(trailHue * 22f), ink(if (perfect) Palette.GOOD else Palette.SUN_YELLOW, 0.50f))
        batch.luminous = false
    }

    /** Bocanada de cómic: polígono de cinco lados que crece, gira y se deshace. */
    private fun puff(p: Particle) {
        val t = p.age / p.life
        val r = p.size * (0.55f + 1.35f * t * (2f - t))
        val alpha = p.alpha * (1f - t) * (1f - t * 0.4f)
        for (i in 0 until 5) {
            corner(p.pos, 0f, 0f, ink(p.color, alpha))
            for (k in 0..1) {
                val a = p.spin + t * 0.8f + MathUtils.PI2 * (i + k) / 5f
                corner(p.pos, cos(a) * r, sin(a) * r, ink(p.color, alpha * 0.55f))
            }
        }
    }

    private fun shock(p: Particle) {
        val t = p.age / p.life
        val ease = 1f - (1f - t) * (1f - t)
        val outer = 0.25f + p.size * ease
        val inner = outer - 0.30f * (1f - t) - 0.03f
        val alpha = p.alpha * (1f - t)
        for (i in 0 until 20) {
            val a = MathUtils.PI2 * i / 20f
            val b = MathUtils.PI2 * (i + 1) / 20f
            flat(p.pos, a, inner, ink(p.color, 0f))
            flat(p.pos, a, outer, ink(p.color, alpha))
            flat(p.pos, b, outer, ink(p.color, alpha))
            flat(p.pos, a, inner, ink(p.color, 0f))
            flat(p.pos, b, outer, ink(p.color, alpha))
            flat(p.pos, b, inner, ink(p.color, 0f))
        }
    }

    private fun streak(camera: Camera, p: Particle) {
        val t = p.age / p.life
        side.set(p.vel).crs(camera.position.x - p.pos.x, camera.position.y - p.pos.y, camera.position.z - p.pos.z)
        if (side.len2() < 1e-8f) return
        side.nor().scl(p.size * (1f - 0.5f * t))
        val tail = 0.045f
        ink(p.color, p.alpha * (1f - t * t))
        vertex(p.pos.x + side.x, p.pos.y + side.y, p.pos.z + side.z, ink)
        vertex(p.pos.x - side.x, p.pos.y - side.y, p.pos.z - side.z, ink)
        ink.a = 0f
        vertex(p.pos.x - p.vel.x * tail, p.pos.y - p.vel.y * tail, p.pos.z - p.vel.z * tail, ink)
    }

    private fun glow(center: Vector3, r: Float, color: Color) {
        val alpha = color.a
        for (i in 0 until 9) {
            ink.a = alpha
            corner(center, 0f, 0f, ink)
            ink.a = 0f
            for (k in 0..1) {
                val a = MathUtils.PI2 * (i + k) / 9f
                corner(center, cos(a) * r, sin(a) * r, ink)
            }
        }
    }

    private fun ribbonTrail(camera: Camera, front: Vector3, points: Array<Vector3>, count: Int, width: Float, head: Color, tail: Color, alpha: Float) {
        for (i in 0 until count - 1) {
            val p = if (i == 0) front else points[i]
            val q = points[i + 1]
            side.set(q).sub(p).crs(camera.position.x - p.x, camera.position.y - p.y, camera.position.z - p.z)
            if (side.len2() < 1e-10f) continue
            side.nor()
            val t0 = i / (points.size - 1f)
            val t1 = (i + 1) / (points.size - 1f)
            val w0 = Court.R_BALL * width * (1f - t0)
            val w1 = Court.R_BALL * width * (1f - t1)
            point(p, w0, t0, head, tail, alpha)
            point(p, -w0, t0, head, tail, alpha)
            point(q, -w1, t1, head, tail, alpha)
            point(p, w0, t0, head, tail, alpha)
            point(q, -w1, t1, head, tail, alpha)
            point(q, w1, t1, head, tail, alpha)
        }
    }

    private fun point(at: Vector3, w: Float, t: Float, head: Color, tail: Color, alpha: Float) {
        ink.set(head).lerp(tail, t).a = alpha * (1f - t)
        vertex(at.x + side.x * w, at.y + side.y * w, at.z + side.z * w, ink)
    }

    private fun ink(base: Color, alpha: Float): Color {
        ink.set(base).a = alpha
        return ink
    }

    private fun corner(c: Vector3, x: Float, y: Float, color: Color) =
        vertex(c.x + u.x * x + v.x * y, c.y + u.y * x + v.y * y, c.z + u.z * x + v.z * y, color)

    private fun flat(c: Vector3, angle: Float, r: Float, color: Color) = vertex(c.x + cos(angle) * r, c.y, c.z + sin(angle) * r, color)

    private fun vertex(x: Float, y: Float, z: Float, color: Color) = batch.vertex(x, y, z, color)

    private companion object {
        const val CAPACITY = 96
        const val TRAIL = 14
        const val SWIPE = 8
        const val TRAIL_INTERVAL = 1f / 60f
    }
}
