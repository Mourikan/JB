package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.NetPhysics
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Geometría dinámica en el mundo: sombras planas, medidor de tiro y red. */
class OverlayRenderer : Disposable {
    private val renderer = ImmediateModeRenderer20(2048, false, true, 0)
    private val shadowColor = Color(0.03f, 0.04f, 0.09f, Palette.SHADOW_ALPHA)
    private val a = Vector3()
    private val b = Vector3()
    private val side = Vector3()
    private val meterColor = Color()

    fun render(camera: Camera, session: GameSession, playerPos: Vector3, ballPos: Vector3) {
        val gl = Gdx.gl
        gl.glEnable(GL20.GL_DEPTH_TEST)
        gl.glDepthFunc(GL20.GL_LEQUAL)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_BLEND)
        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        gl.glDepthMask(false)
        renderer.begin(camera.combined, GL20.GL_TRIANGLES)
        val yaw = session.player.yaw
        shadow(playerPos.x, playerPos.z, 0.42f, 0.30f, yaw, playerPos.y, 0.016f)
        shadow(ballPos.x, ballPos.z, Court.R_BALL * 1.15f, Court.R_BALL * 1.15f, 0f, ballPos.y - Court.R_BALL, 0.020f)
        meter(session)
        renderer.end()
        gl.glDepthMask(true)

        gl.glDisable(GL20.GL_BLEND)
        renderer.begin(camera.combined, GL20.GL_TRIANGLES)
        net(camera, session.world.net)
        renderer.end()
    }

    /** Polígono plano que encoge con la altura: su tamaño y separación del objeto dan la profundidad. */
    private fun shadow(x: Float, z: Float, rx: Float, rz: Float, yaw: Float, height: Float, y: Float) {
        val scale = 1f / (1f + 0.28f * height.coerceAtLeast(0f))
        val c = cos(yaw)
        val s = sin(yaw)
        for (i in 0 until SHADOW_SIDES) {
            vertex(x, y, z, shadowColor)
            for (k in 0..1) {
                val t = MathUtils.PI2 * (i + k) / SHADOW_SIDES
                val lx = cos(t) * rx * scale
                val lz = sin(t) * rz * scale
                vertex(x + lx * c + lz * s, y, z - lx * s + lz * c, shadowColor)
            }
        }
    }

    /** Anillo en el punto de despegue: arranca detrás del jugador y la marca frontal es el ápice. */
    private fun meter(session: GameSession) {
        val fade = if (session.charging) 1f else 1f - (session.timeSinceRelease - 0.35f) / 0.4f
        if (fade <= 0f || (!session.charging && session.attempts == 0)) return
        val visible = fade.coerceAtMost(1f)
        val x = session.takeoffX
        val z = session.takeoffZ
        val start = MathUtils.atan2(z - Court.HOOP_Z, x - Court.HOOP_X)
        arc(x, z, start, 0f, 1f, 0.57f, 0.61f, meterColor.set(Palette.IVORY).also { it.a = 0.25f * visible })
        val offset = session.meter - 0.5f
        when {
            abs(offset) < PERFECT_HALF -> meterColor.set(Palette.GOOD)
            offset < 0f -> meterColor.set(Palette.IVORY)
            else -> meterColor.set(Palette.LATE)
        }
        meterColor.a = 0.95f * visible
        arc(x, z, start, 0f, session.meter, 0.54f, 0.64f, meterColor)
        meterColor.set(Palette.GOOD).a = visible
        arc(x, z, start, 0.5f - PERFECT_HALF, 0.5f + PERFECT_HALF, 0.67f, 0.74f, meterColor)
    }

    private fun arc(x: Float, z: Float, start: Float, from: Float, to: Float, r0: Float, r1: Float, color: Color) {
        val segments = MathUtils.ceil((to - from) * 48f).coerceAtLeast(1)
        for (i in 0 until segments) {
            val t0 = start + MathUtils.PI2 * (from + (to - from) * i / segments)
            val t1 = start + MathUtils.PI2 * (from + (to - from) * (i + 1) / segments)
            vertex(x + cos(t0) * r0, METER_Y, z + sin(t0) * r0, color)
            vertex(x + cos(t0) * r1, METER_Y, z + sin(t0) * r1, color)
            vertex(x + cos(t1) * r1, METER_Y, z + sin(t1) * r1, color)
            vertex(x + cos(t0) * r0, METER_Y, z + sin(t0) * r0, color)
            vertex(x + cos(t1) * r1, METER_Y, z + sin(t1) * r1, color)
            vertex(x + cos(t1) * r0, METER_Y, z + sin(t1) * r0, color)
        }
    }

    private fun net(camera: Camera, net: NetPhysics) {
        val cords = net.cords
        for (i in cords.indices step 2) cord(camera, net, cords[i], cords[i + 1])
        val last = NetPhysics.NODES - NetPhysics.COLUMNS
        for (c in 0 until NetPhysics.COLUMNS) cord(camera, net, last + c, last + (c + 1) % NetPhysics.COLUMNS)
    }

    /** Cinta orientada a cámara entre dos nodos. */
    private fun cord(camera: Camera, net: NetPhysics, i: Int, j: Int) {
        a.set(net.x[i], net.y[i], net.z[i])
        b.set(net.x[j], net.y[j], net.z[j])
        side.set(b).sub(a).crs(camera.position.x - a.x, camera.position.y - a.y, camera.position.z - a.z)
        if (side.len2() < 1e-10f) return
        side.nor().scl(CORD_HALF_WIDTH)
        vertex(a.x + side.x, a.y + side.y, a.z + side.z, Palette.IVORY)
        vertex(a.x - side.x, a.y - side.y, a.z - side.z, Palette.IVORY)
        vertex(b.x - side.x, b.y - side.y, b.z - side.z, Palette.IVORY)
        vertex(a.x + side.x, a.y + side.y, a.z + side.z, Palette.IVORY)
        vertex(b.x - side.x, b.y - side.y, b.z - side.z, Palette.IVORY)
        vertex(b.x + side.x, b.y + side.y, b.z + side.z, Palette.IVORY)
    }

    private fun vertex(x: Float, y: Float, z: Float, color: Color) {
        renderer.color(color.r, color.g, color.b, color.a)
        renderer.vertex(x, y, z)
    }

    override fun dispose() = renderer.dispose()

    private companion object {
        const val SHADOW_SIDES = 14
        const val METER_Y = 0.024f
        const val CORD_HALF_WIDTH = 0.006f

        /** Media ventana "limpia" en fracción de vuelo (~40 ms). */
        const val PERFECT_HALF = 0.047f
    }
}
