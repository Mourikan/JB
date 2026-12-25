package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.RenderableProvider
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Array as GdxArray
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.utils.Pool
import com.jb.hoops3v3.physics.Court
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * Público de las dos gradas en una malla por lado. Cada escalón reparte a su gente en cuatro grupos con ritmo propio;
 * cada grupo mueve cuerpo y brazos, así que toda la grada cuesta una sola llamada de dibujo.
 */
class CrowdStand(private val theme: CourtTheme) : Disposable {
    private val tones = arrayOf(
        theme.paintA, theme.paintB, theme.paintC, Palette.IVORY, theme.rivalMain, Color.valueOf("3B3A55"), Palette.INK, Color.valueOf("5A2A22"),
        Color.valueOf("A8683F"), Color.valueOf("E0A37A"), Color.valueOf("6F4331"), Color.valueOf("C98B62")
    )
    private val texture = PaintedTexture(palette(), Texture.TextureWrap.ClampToEdge, 1f)
    private val material = Material(TextureAttribute.createDiffuse(texture.texture))
    private var fineCount = 0
    private val mesh: Mesh = build()
    private val bones = Array(GROUPS * 2) { Matrix4() }
    val right: RenderableProvider = Side(Matrix4())
    val left: RenderableProvider = Side(Matrix4().setToRotation(Vector3.Y, 180f).setTranslation(0f, 0f, CENTER_Z * 2f))

    private var clock = 0f
    private var joy = 0f

    fun react(cue: Cue) {
        when (cue.kind) {
            CueKind.DUNK, CueKind.TRIPLE -> joy = 1f
            CueKind.BASKET -> joy = max(joy, 0.45f)
            else -> Unit
        }
    }

    fun update(dt: Float) {
        clock += dt
        joy = max(0f, joy - dt / 3.2f)
        val wild = MathUtils.clamp(joy * 1.8f, 0f, 1f)
        for (g in 0 until GROUPS) {
            val step = g / PHASES
            val phase = (g % PHASES) * 1.7f + step * 0.9f
            // En reposo se mecen; en la celebración botan con los brazos arriba.
            val sway = sin(clock * 1.5f + phase) * 2.2f * (1f - wild)
            val beat = abs(sin(clock * 8.2f + phase))
            val hop = (0.02f + 0.30f * beat) * wild
            val x = seatX(step)
            val y = seatY(step)
            bones[g * 2].setToTranslation(x, y + hop, 0f).rotate(Vector3.Z, -7f * wild + 2f * beat * wild).rotate(Vector3.X, sway).translate(-x, -y, 0f)
            val lift = -(138f + 22f * sin(clock * 12f + phase)) * wild
            bones[g * 2 + 1].set(bones[g * 2]).translate(x, y + SHOULDER, 0f).rotate(Vector3.Z, lift).translate(-x, -y - SHOULDER, 0f)
        }
    }

    private fun palette(): Pixmap {
        val map = Pixmap(64, 64, Pixmap.Format.RGB888)
        tones.forEachIndexed { i, c ->
            map.setColor(c)
            map.fillRectangle(i % 4 * 16, i / 4 * 16, 16, 16)
        }
        return map
    }

    private fun tone(i: Int) = AtlasRegion(i % 4 * 128 + 62, i / 4 * 128 + 62, 4, 4)

    private fun build(): Mesh {
        val out = SkinnedMeshBuilder()
        val density = when (theme.scenery) {
            Scenery.PARK -> 0.42f
            Scenery.BRIDGE -> 0.52f
            Scenery.ROOFTOP -> 0.58f
            Scenery.FINAL -> 0.95f
        }
        for (step in 0..2) for (seat in 0 until SEATS) {
            val id = step * SEATS + seat
            if (seatHash(id, 11) > density) continue
            val body = (step * PHASES + (seat + step) % PHASES) * 2
            person(out, seatX(step), seatY(step), CENTER_Z + (seat - (SEATS - 1) / 2f) * 0.74f + (seatHash(id, 3) - 0.5f) * 0.2f, body, id)
        }
        return out.build().also { fineCount = out.fineCount }
    }

    /** Espectador sentado mirando a la cancha (-X). */
    private fun person(out: SkinnedMeshBuilder, x: Float, y: Float, z: Float, body: Int, id: Int) {
        val shirt = tone((seatHash(id, 7) * 4.99f).toInt())
        val skin = tone(8 + (seatHash(id, 5) * 3.99f).toInt())
        val pants = tone(5 + (seatHash(id, 9) * 1.4f).toInt())
        val hair = tone(6 + (seatHash(id, 13) * 1.99f).toInt())
        val k = 0.94f + 0.12f * seatHash(id, 17)
        fun ring(h: Float, w: Float, d: Float, dx: Float = 0f) = Section(Vector3(x + dx, y + h * k, z), w * k, d * k, d * k, 0.5f, body)
        out.loft(shirt, 8, listOf(ring(-0.02f, 0.10f, 0.10f), ring(0.02f, 0.165f, 0.13f), ring(0.20f, 0.165f, 0.125f), ring(0.36f, 0.200f, 0.120f), ring(0.44f, 0.165f, 0.09f), ring(0.50f, 0.065f, 0.06f), ring(0.51f, 0.01f, 0.01f)), Vector3.Z, Vector3.X)
        out.loft(skin, 6, listOf(ring(0.48f, 0.045f, 0.045f), ring(0.56f, 0.045f, 0.045f)), Vector3.Z, Vector3.X)
        out.ellipsoid(Vector3(x - 0.01f, y + 0.635f * k, z), Vector3(0.092f, 0.112f, 0.085f).scl(k), body, 8, 6) { _, _ -> skin.u(0.5f, 0.5f) to skin.v(0.5f, 0.5f) }
        val cap = seatHash(id, 19) > 0.6f
        val top = if (cap) tone((seatHash(id, 21) * 4.99f).toInt()) else hair
        out.ellipsoid(Vector3(x + 0.012f, y + 0.675f * k, z), Vector3(0.100f, 0.090f, 0.094f).scl(k), body, 8, 4) { _, _ -> top.u(0.5f, 0.5f) to top.v(0.5f, 0.5f) }
        for (s in -1..1 step 2) {
            val hip = Vector3(x - 0.02f, y + 0.07f, z + s * 0.085f)
            val knee = Vector3(x - 0.40f, y + 0.09f, z + s * 0.12f)
            val foot = Vector3(x - 0.42f, y - 0.32f, z + s * 0.12f)
            tube(out, pants, body, 0.075f, 0.066f, hip, knee)
            tube(out, pants, body, 0.062f, 0.046f, Vector3(knee).add(0f, 0.03f, 0f), foot)
            out.ellipsoid(Vector3(foot).add(-0.05f, -0.03f, 0f), Vector3(0.105f, 0.045f, 0.05f), body, 6, 4) { _, _ -> tone(3).u(0.5f, 0.5f) to tone(3).v(0.5f, 0.5f) }
            val shoulder = Vector3(x, y + SHOULDER, z + s * 0.20f)
            val elbow = Vector3(x - 0.09f, y + 0.16f, z + s * 0.235f)
            val wrist = Vector3(x - 0.27f, y + 0.17f, z + s * 0.13f)
            tube(out, shirt, body + 1, 0.056f, 0.042f, shoulder, elbow)
            tube(out, skin, body + 1, 0.036f, 0.030f, elbow, wrist)
            out.ellipsoid(wrist, Vector3(0.042f, 0.036f, 0.036f), body + 1, 6, 4) { _, _ -> skin.u(0.5f, 0.5f) to skin.v(0.5f, 0.5f) }
        }
    }

    /** Miembro cónico con las puntas redondeadas. */
    private fun tube(out: SkinnedMeshBuilder, tone: AtlasRegion, bone: Int, r0: Float, r1: Float, a: Vector3, b: Vector3) {
        val axis = Vector3(b).sub(a).nor()
        val side = Vector3(axis).crs(if (abs(axis.z) > 0.8f) Vector3.Y else Vector3.Z).nor()
        val front = Vector3(axis).crs(side).nor()
        fun at(t: Float, over: Float, r: Float) = Section(Vector3(a).lerp(b, t).mulAdd(axis, over), r, r, r, 0.5f, bone)
        out.loft(tone, 6, listOf(at(0f, -r0 * 0.9f, r0 * 0.15f), at(0f, -r0 * 0.5f, r0 * 0.8f), at(0f, 0f, r0), at(1f, 0f, r1), at(1f, r1 * 0.5f, r1 * 0.8f), at(1f, r1 * 0.9f, r1 * 0.15f)), side, front)
    }

    private fun seatHash(i: Int, seed: Int): Float {
        var h = i * 374761393 + seed * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    private fun seatX(step: Int) = Court.FENCE_X + 0.80f + step * 0.7f
    private fun seatY(step: Int) = 0.42f * (step + 1) + 0.05f

    private inner class Side(private val transform: Matrix4) : RenderableProvider {
        override fun getRenderables(renderables: GdxArray<Renderable>, pool: Pool<Renderable>) {
            if (fineCount == 0) return
            val r = pool.obtain()
            r.meshPart.set("grada", mesh, 0, fineCount, GL20.GL_TRIANGLES)
            r.worldTransform.set(transform)
            r.material = material
            r.bones = bones
            renderables.add(r)
        }
    }

    override fun dispose() {
        mesh.dispose()
        texture.dispose()
    }

    private companion object {
        const val SEATS = 10
        const val PHASES = 4
        const val GROUPS = 3 * PHASES
        const val SHOULDER = 0.40f
        const val CENTER_Z = (Court.FENCE_BACK_Z + Court.FENCE_FRONT_Z) / 2f
    }
}
