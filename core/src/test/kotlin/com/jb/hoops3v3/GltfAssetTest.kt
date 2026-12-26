package com.jb.hoops3v3

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.BoneMapper
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.render.CharacterModel
import com.jb.hoops3v3.render.CourtTheme
import com.jb.hoops3v3.render.Gender
import com.jb.hoops3v3.render.GltfCharacter
import com.jb.hoops3v3.render.GltfCharacterRenderer
import com.jb.hoops3v3.render.KitPainter
import com.jb.hoops3v3.render.StreetLook
import com.jb.hoops3v3.render.SunShadow
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Los `.glb` de verdad: archivo, esqueleto, clips, seis instancias dibujadas. Necesita GL. */
class GltfAssetTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        for (gender in Gender.entries) file(gender)
        for (pbr in listOf(true, false)) render(pbr)
    }

    private fun file(gender: Gender) {
        val handle = Gdx.files.internal("${CharacterModel.FOLDER}/${gender.file}.glb")
        val bytes = handle.readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        verify(header.getInt(0) == 0x46546C67 && header.getInt(4) == 2 && header.getInt(8) == bytes.size) { "${gender.file}: cabecera glTF inválida" }
        verify(bytes.size < 8 * 1024 * 1024) { "${gender.file}: ${bytes.size} bytes" }
        val model = CharacterModel(gender)
        val names = model.asset.animations.map { it.id }
        val bones = model.asset.maxBones
        println("${gender.file}.glb: ${bytes.size / 1024} KB, $bones huesos, ${names.size} animaciones: ${names.joinToString()}")
        verify(bones >= 15) { "${gender.file}: $bones huesos" }
        for (needed in listOf("Idle", "Walk", "Jog", "Sprint", "Jump", "Dance")) verify(names.any { it.startsWith(needed) }) { "${gender.file}: falta $needed" }
        val mapper = BoneMapper.of(model.asset.scene.model.nodes)
        for (bone in Bone.entries) verify(mapper[bone].id.isNotEmpty()) { "${gender.file}: $bone sin hueso" }
        model.dispose()
    }

    private fun render(pbr: Boolean) {
        val sun = SunShadow(1024, 18f, 40f).apply { set(Color.WHITE, Vector3(-0.4f, -1f, -0.35f).nor()) }
        val renderer = GltfCharacterRenderer(sun, pbr)
        val theme = CourtTheme.ROOFTOP
        val cast = Array(6) {
            val look = if (it < 3) StreetLook.HOME[it] else StreetLook.rivals(theme)[it - 3]
            renderer.create(look, KitPainter.paint(look, it + 1, renderer.mask(look.gender)))
        }
        renderer.light(theme)
        val camera = PerspectiveCamera(50f, 640f, 360f).apply {
            position.set(0f, 6f, 16f)
            lookAt(0f, 1f, 4f)
            near = 0.5f
            far = 80f
            update()
        }
        val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = if (pbr) 71 else 72))
        val at = Array(6) { Vector3() }
        val ball = Vector3()
        fun frame(draw: Boolean) {
            session.update(FRAME)
            ball.set(session.world.ball.prevPos).lerp(session.world.ball.pos, session.alpha)
            for (p in session.players) {
                at[p.index].set(p.prevPos).lerp(p.pos, session.alpha)
                cast[p.index].update(FRAME, session, p, at[p.index], ball)
            }
            if (!draw) return
            renderer.begin()
            for (c in cast) renderer.add(c)
            renderer.shadows(camera) {}
            // El mapa de sombras devuelve el área de dibujo al tamaño del móvil imitado, mayor que la ventana real.
            Gdx.gl.glViewport(0, 0, 480, 216)
            Gdx.gl.glClearColor(0f, 0f, 0f, 1f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
            renderer.colors()
        }
        for (c in cast) verify(c.animator.sockets.size == 2 && c.animator.sockets.all { it.hand.id.isNotEmpty() }) { "HandBallSocket sin mano" }
        repeat(12) { frame(true) }
        val bright = luminance()
        renderer.revive()
        repeat(4) { frame(true) }
        val error = Gdx.gl.glGetError()
        println("Seis instancias con SceneManager (${if (pbr) "PBR" else "reserva"}): degradado=${renderer.degraded}, luz media ${bright / 100f}, error GL $error")
        verify(renderer.degraded == !pbr) { "El shader PBR no compiló" }
        verify(error == GL20.GL_NO_ERROR) { "Error GL $error" }
        verify(bright > 2) { "No se dibuja a nadie" }
        cast.forEach { it.dispose() }
        renderer.dispose()
        sun.dispose()
    }

    private fun luminance(): Int {
        val p = com.badlogic.gdx.graphics.Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.width.coerceAtMost(400), 200)
        var sum = 0L
        for (y in 0 until p.height) for (x in 0 until p.width) sum += (p.getPixel(x, y) ushr 24) and 0xff
        val n = p.width * p.height
        p.dispose()
        return (sum * 100 / n).toInt()
    }

    private companion object {
        const val FRAME = 1f / 60f
    }
}
