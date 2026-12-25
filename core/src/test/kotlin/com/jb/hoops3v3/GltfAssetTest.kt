package com.jb.hoops3v3

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.BoneMapper
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Los `.glb` de verdad: archivo, esqueleto, clips, seis instancias dibujadas y un partido entero animado. Necesita GL. */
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
        if (pbr) motion(session, cast, at, ball) { frame(false) }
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

    /** Dos minutos de partido: el balón en la palma, el pie apoyado quieto y ningún hueso a saltos. */
    private fun motion(session: GameSession, cast: Array<GltfCharacter>, at: Array<Vector3>, ball: Vector3, step: () -> Unit) {
        val palm = Vector3()
        val drawn = Vector3()
        val foot = Vector3()
        val before = Array(6) { Array(2) { Vector3() } }
        val hands = Array(6) { Array(2) { Vector3() } }
        val stood = Array(6) { BooleanArray(2) }
        var strides = 0
        var grips = 0
        var gripSum = 0f
        var gripWorst = 0f
        var loose = 0
        var slideSum = 0f
        var travel = 0f
        var steps = 0
        var skids = 0
        var snaps = 0
        var fastest = 0f
        var dunkReach = 9f
        var dunks = 0
        val slides = ArrayList<Float>()
        val where = HashMap<String, Int>()
        for (n in 0 until 60 * 120) {
            step()
            for (p in session.players) {
                val c = cast[p.index]
                val anim = c.animator
                val state = session.handler.state
                if (session.hasBall(p) && (state == BallState.HELD || state == BallState.HAND)) {
                    drawn.set(ball).add(anim.ballOffset)
                    var near = 9f
                    for (s in anim.sockets) near = min(near, s.read(c.modelInstance.transform, palm).dst(drawn))
                    grips++
                    gripSum += near
                    gripWorst = max(gripWorst, near)
                    if (near > 0.12f) {
                        loose++
                        where.merge("${state}/${p.move}/${anim.play.upper}", 1, Int::plus)
                    }
                    if (p.move == Move.DUNK && !p.grounded && ball.y > Court.HOOP_Y) {
                        dunks++
                        dunkReach = min(dunkReach, Court.distanceToHoop(drawn.x, drawn.z))
                    }
                }
                for (side in 0..1) {
                    anim.joint3d(Bone.FEET[side], foot)
                    val stands = anim.stands(side)
                    if (p.grounded && !p.prone && anim.legsWeight < 0.02f && anim.baked.gait && p.speed > 0.5f) {
                        strides++
                        if (stands && stood[p.index][side]) {
                            val dx = foot.x - before[p.index][side].x
                            val dz = foot.z - before[p.index][side].z
                            val v = sqrt(dx * dx + dz * dz) / FRAME
                            slideSum += v
                            travel += p.speed
                            steps++
                            slides.add(v)
                            if (v > 1.2f) skids++
                        }
                    }
                    stood[p.index][side] = stands
                    before[p.index][side].set(foot)
                    // Manos respecto a los pies del jugador: un salto de cuadro a cuadro es un tirón.
                    anim.joint3d(Bone.HANDS[side], foot).sub(at[p.index])
                    val v = foot.dst(hands[p.index][side]) / FRAME
                    if (n > 5 && session.match.phaseTime > 0.1f) {
                        fastest = max(fastest, v)
                        if (v > 17f) {
                            snaps++
                            where.merge("tirón ${p.move}/${anim.play.upper}", 1, Int::plus)
                        }
                    }
                    hands[p.index][side].set(foot)
                }
            }
        }
        slides.sort()
        println(
            "Agarre en 2 min de partido: palma-balón media %.3f m, peor %.3f m, %.2f %% de cuadros a más de 12 cm; mate: balón a %.2f m del centro del aro (%d cuadros)".format(
                gripSum / grips, gripWorst, 100f * loose / grips, dunkReach, dunks
            )
        )
        println(
            "Pie de apoyo: desliza %.2f m/s con el cuerpo a %.2f m/s (mediana %.2f, p90 %.2f), %d de %d cuadros por encima de 1.2 m/s, apoyado el %.0f %% del tiempo".format(
                slideSum / steps, travel / steps, slides[steps / 2], slides[steps * 9 / 10], skids, steps, 100f * steps / strides
            )
        )
        println("Tirones de mano: $snaps cuadros por encima de 17 m/s, máximo %.1f m/s".format(fastest))
        where.entries.sortedByDescending { it.value }.take(5).forEach { println("    ${it.key}: ${it.value}") }
        verify(gripSum / grips < 0.03f && 100f * loose / grips < 3f) { "El balón se separa de la palma en ${100f * loose / grips} % de los cuadros" }
        verify(slideSum / travel < 0.05f) { "Los pies patinan un ${100 * slideSum / travel} % de la velocidad" }
        verify(snaps < 30) { "$snaps tirones de mano" }
    }

    private companion object {
        const val FRAME = 1f / 60f
    }
}
