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

/** Público esculpido fuera del hilo GL. */
class CrowdPaint(theme: CourtTheme) {
    val body = CrowdSculptor(theme).sculpt()
}

/**
 * Público de las dos gradas en una sola malla y una sola llamada de dibujo. Cada escalón reparte a su gente en grupos
 * con ritmo propio; cada grupo mueve cuerpo y brazos.
 */
class CrowdStand(theme: CourtTheme, paint: CrowdPaint) : RenderableProvider, Disposable {
    private val texture = PaintedTexture(CrowdSculptor.palette(theme), Texture.TextureWrap.ClampToEdge, 1f)
    private val material = Material(TextureAttribute.createDiffuse(texture.texture))
    private val total = paint.body.levels[0].count
    private val split = paint.body.firstIndex(CrowdSculptor.GROUPS)
    private val mesh: Mesh = paint.body.upload()
    private val bones = Array(CrowdSculptor.GROUPS * 2) { Matrix4() }
    private val flip = Matrix4().setToRotation(Vector3.Y, 180f).setTranslation(0f, 0f, CrowdSculptor.CENTER_Z * 2f)
    private val back = Matrix4(flip).inv()

    /** Gradas que se dibujan: la que queda entre la cámara y la cancha estorba. */
    var showRight = true
    var showLeft = true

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
        for (g in 0 until CrowdSculptor.GROUPS) {
            val step = g % 3
            val phase = g * 1.7f
            // En reposo se mecen; en la celebración botan con los brazos arriba.
            val sway = sin(clock * 1.5f + phase) * 2.2f * (1f - wild)
            val beat = abs(sin(clock * 8.2f + phase))
            val hop = (0.02f + 0.30f * beat) * wild
            val x = CrowdSculptor.seatX(step)
            val y = CrowdSculptor.seatY(step)
            val body = bones[g * 2]
            val arms = bones[g * 2 + 1]
            body.setToTranslation(x, y + hop, 0f).rotate(Vector3.Z, -7f * wild + 2f * beat * wild).rotate(Vector3.X, sway).translate(-x, -y, 0f)
            val lift = -(138f + 22f * sin(clock * 12f + phase)) * wild
            arms.set(body).translate(x, y + CrowdSculptor.SHOULDER, 0f).rotate(Vector3.Z, lift).translate(-x, -y - CrowdSculptor.SHOULDER, 0f)
            if (g >= CrowdSculptor.GROUPS / 2) {
                body.mulLeft(flip).mul(back)
                arms.mulLeft(flip).mul(back)
            }
        }
    }

    override fun getRenderables(renderables: GdxArray<Renderable>, pool: Pool<Renderable>) {
        val from = if (showRight) 0 else split
        val to = if (showLeft) total else split
        if (to <= from) return
        val r = pool.obtain()
        r.meshPart.set("grada", mesh, from, to - from, GL20.GL_TRIANGLES)
        r.worldTransform.idt()
        r.material = material
        r.bones = bones
        renderables.add(r)
    }

    override fun dispose() {
        mesh.dispose()
        texture.dispose()
    }
}

/** Modela a los espectadores: primero la grada derecha y luego la izquierda, girada. */
class CrowdSculptor(private val theme: CourtTheme) {
    private val out = SkinnedMeshBuilder()

    private fun tone(i: Int) = AtlasRegion(i % 4 * 128 + 62, i / 4 * 128 + 62, 4, 4)

    fun sculpt(): SkinnedMeshBuilder {
        val density = when (theme.scenery) {
            Scenery.PARK -> 0.30f
            Scenery.BRIDGE -> 0.34f
            Scenery.ROOFTOP -> 0.38f
            Scenery.FINAL -> 0.43f
        }
        for (side in 0..1) for (step in 0..2) for (seat in 0 until SEATS) {
            val id = (side * 3 + step) * SEATS + seat
            if (seatHash(id, 11) > density) continue
            val group = side * GROUPS / 2 + step + 3 * (seat % 2)
            person(side, seatX(step), seatY(step), (seat - (SEATS - 1) / 2f) * 0.74f + (seatHash(id, 3) - 0.5f) * 0.2f, group * 2, id)
        }
        // Ya se modela con lo justo: menos de cincuenta triángulos por persona.
        out.finish(Int.MAX_VALUE)
        return out
    }

    /** Espectador sentado mirando a la cancha (-X); [side] 1 lo pasa a la grada de enfrente. */
    private fun person(side: Int, x: Float, y: Float, z: Float, body: Int, id: Int) {
        val sign = if (side == 0) 1f else -1f
        val shirt = tone((seatHash(id, 7) * 4.99f).toInt())
        val skin = tone(8 + (seatHash(id, 5) * 3.99f).toInt())
        val pants = tone(5 + (seatHash(id, 9) * 1.4f).toInt())
        val hair = if (seatHash(id, 19) > 0.6f) tone((seatHash(id, 21) * 4.99f).toInt()) else tone(6 + (seatHash(id, 13) * 1.99f).toInt())
        val k = 0.94f + 0.12f * seatHash(id, 17)
        fun at(dx: Float, h: Float, dz: Float) = Vector3(sign * (x + dx), y + h * k, CENTER_Z + sign * (z + dz))
        fun ring(h: Float, w: Float, d: Float) = Section(at(0f, h, 0f), w * k, d * k, d * k, 0.5f, body)
        out.loft(shirt, 4, listOf(ring(-0.02f, 0.21f, 0.16f), ring(0.38f, 0.29f, 0.17f), ring(0.54f, 0f, 0f)), Vector3.Z, Vector3.X)
        // Cabeza de dos pirámides con otra mayor encima a modo de pelo o gorra.
        out.loft(skin, 4, listOf(ring(0.46f, 0.03f, 0.03f), ring(0.66f, 0.12f, 0.13f), ring(0.80f, 0f, 0f)), Vector3.Z, Vector3.X)
        out.loft(hair, 4, listOf(ring(0.67f, 0.145f, 0.155f), ring(0.82f, 0.05f, 0.05f)), Vector3.Z, Vector3.X)
        // Piernas juntas en dos piezas: muslos y pantorrillas.
        out.loft(pants, 3, listOf(
            Section(at(0.02f, 0.06f, 0f), 0.22f, 0.13f, 0.13f, 0.5f, body), Section(at(-0.46f, 0.08f, 0f), 0.23f, 0.12f, 0.12f, 0.5f, body)
        ), Vector3.Z, Vector3.Y)
        out.loft(pants, 3, listOf(
            Section(at(-0.42f, 0.14f, 0f), 0.22f, 0.12f * sign, 0.12f * sign, 0.5f, body), Section(at(-0.44f, -0.36f, 0f), 0.16f, 0.09f * sign, 0.09f * sign, 0.5f, body)
        ), Vector3.Z, Vector3.X)
        for (s in -1..1 step 2) arm(if (seatHash(id, 23) > 0.5f) skin else shirt, body + 1, at(0f, SHOULDER, s * 0.22f), at(-0.30f, 0.17f, s * 0.14f))
    }

    private fun arm(tone: AtlasRegion, bone: Int, a: Vector3, b: Vector3) {
        val axis = Vector3(b).sub(a).nor()
        val side = Vector3(axis).crs(Vector3.Z).nor()
        val front = Vector3(axis).crs(side).nor()
        out.loft(tone, 3, listOf(Section(a, 0.075f, 0.075f, 0.075f, 0.5f, bone), Section(b, 0.055f, 0.055f, 0.055f, 0.5f, bone)), side, front)
    }

    private fun seatHash(i: Int, seed: Int): Float {
        var h = i * 374761393 + seed * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    companion object {
        private const val SEATS = 10

        /** Tres escalones por dos ritmos en cada una de las dos gradas; cada grupo usa dos huesos. */
        const val GROUPS = 12
        const val SHOULDER = 0.40f
        const val CENTER_Z = (Court.FENCE_BACK_Z + Court.FENCE_FRONT_Z) / 2f

        fun seatX(step: Int) = Court.FENCE_X + 0.80f + step * 0.7f
        fun seatY(step: Int) = 0.42f * (step + 1) + 0.05f

        fun palette(theme: CourtTheme): Pixmap {
            val tones = arrayOf(
                theme.paintA, theme.paintB, theme.paintC, Palette.IVORY, theme.rivalMain, Color.valueOf("3B3A55"), Palette.INK, Color.valueOf("5A2A22"),
                Color.valueOf("A8683F"), Color.valueOf("E0A37A"), Color.valueOf("6F4331"), Color.valueOf("C98B62")
            )
            val map = Pixmap(64, 64, Pixmap.Format.RGB888)
            tones.forEachIndexed { i, c ->
                map.setColor(c)
                map.fillRectangle(i % 4 * 16, i / 4 * 16, 16, 16)
            }
            return map
        }
    }
}
