package com.jb.hoops3v3

import com.badlogic.gdx.ApplicationListener
import com.badlogic.gdx.Files
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Graphics
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.glutils.GLFrameBuffer
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.graphics.profiling.GLProfiler
import com.badlogic.gdx.math.Vector2
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.ui.MenuScreen
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.system.exitProcess

/**
 * Prueba de humo del juego completo con el mismo recorrido que hace Android: CrashGuard, create(), resize(2400, 1080),
 * menús, partido rápido y carrera jugados a base de toques reales, pausas y vuelta.
 */
object PhoneTest {
    private const val WIDTH = 2400
    private const val HEIGHT = 1080
    private const val DENSITY = 2.625f
    private const val CUTOUT = 90
    private const val MAX_DRAWS = 40
    private const val MAX_TRIANGLES = 15_000

    private val failures = ArrayList<String>()
    private lateinit var game: HoopsGame
    private lateinit var guard: CrashGuard
    private lateinit var profiler: GLProfiler
    private var worstDraws = 0
    private var worstTriangles = 0

    @JvmStatic
    fun main(args: Array<String>) {
        val folder: Path = createTempDirectory("hoops")
        val config = Lwjgl3ApplicationConfiguration().apply {
            setWindowedMode(WIDTH / 5, HEIGHT / 5)
            disableAudio(true)
            setInitialVisible(false)
            setPreferencesConfig(folder.toString(), Files.FileType.Absolute)
        }
        Lwjgl3Application(object : ApplicationListener {
            private var played = false

            override fun create() {
                imitatePhone()
                game = HoopsGame()
                guard = CrashGuard(game)
                guard.create()
                expect("create()")
                guard.resize(WIDTH, HEIGHT)
                expect("resize()")
            }

            override fun render() {
                if (played) return
                played = true
                try {
                    journey()
                } catch (t: Throwable) {
                    failures.add("La prueba se interrumpió: ${t.stackTraceToString()}")
                }
                Gdx.app.exit()
            }

            override fun resize(width: Int, height: Int) = Unit
            override fun pause() = Unit
            override fun resume() = Unit
            override fun dispose() {
                guard.dispose()
                folder.toFile().deleteRecursively()
            }
        }, config)
        println("Peor cuadro: $worstDraws llamadas de dibujo, $worstTriangles triángulos")
        failures.forEach { println("FALLO: $it") }
        println(if (failures.isEmpty()) "PRUEBA SUPERADA: 0 excepciones" else "PRUEBA FALLIDA")
        exitProcess(if (failures.isEmpty()) 0 else 1)
    }

    /** Tamaño, densidad, recorte y ritmo de un móvil de 20:9 sobre la ventana de escritorio. */
    private fun imitatePhone() {
        val real = Gdx.graphics
        Gdx.graphics = Proxy.newProxyInstance(Graphics::class.java.classLoader, arrayOf(Graphics::class.java)) { _, method, arguments ->
            when (method.name) {
                "getDensity" -> DENSITY
                "getSafeInsetLeft" -> CUTOUT
                "getDeltaTime" -> 1f / 60f
                // La ventana real es menor para que el dibujo por software sea rápido; el juego trabaja a tamaño de móvil.
                "getWidth", "getBackBufferWidth" -> WIDTH
                "getHeight", "getBackBufferHeight" -> HEIGHT
                else -> try {
                    method.invoke(real, *(arguments ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            }
        } as Graphics
    }

    private fun expect(step: String) {
        val failure = guard.failure ?: return
        error("CrashGuard capturó en $step: ${failure.stackTraceToString()}")
    }

    private fun frame(step: String) {
        profiler.reset()
        guard.render()
        expect(step)
        worstDraws = maxOf(worstDraws, profiler.drawCalls)
        worstTriangles = maxOf(worstTriangles, (profiler.vertexCount.total / 3f).toInt())
    }

    private fun frames(count: Int, step: String) = repeat(count) { frame(step) }

    private var clock = System.nanoTime()

    private fun mark(step: String) {
        println("%-28s %5d ms".format(step, (System.nanoTime() - clock) / 1_000_000))
        clock = System.nanoTime()
    }

    private fun until(step: String, limit: Int = 3000, done: () -> Boolean) {
        var left = limit
        while (!done()) {
            check(left-- > 0) { "Se agotó la espera: $step" }
            frame(step)
        }
    }

    private fun down(at: Vector2, finger: Int, dx: Float = 0f, dy: Float = 0f) {
        val scale = HEIGHT / 720f
        Gdx.input.inputProcessor.touchDown(((at.x + dx) * scale).toInt(), ((720f - at.y - dy) * scale).toInt(), finger, 0)
        expect("touchDown")
    }

    private fun drag(at: Vector2, finger: Int, dx: Float, dy: Float) {
        val scale = HEIGHT / 720f
        Gdx.input.inputProcessor.touchDragged(((at.x + dx) * scale).toInt(), ((720f - at.y - dy) * scale).toInt(), finger)
        expect("touchDragged")
    }

    private fun up(at: Vector2, finger: Int) {
        val scale = HEIGHT / 720f
        Gdx.input.inputProcessor.touchUp((at.x * scale).toInt(), ((720f - at.y) * scale).toInt(), finger, 0)
        expect("touchUp")
    }

    private fun tap(x: Float, y: Float) {
        val at = Vector2(x, y)
        down(at, 0)
        frame("toque de menú")
        up(at, 0)
        frame("toque de menú")
    }

    private fun journey() {
        profiler = GLProfiler(Gdx.graphics).apply { enable() }
        val left = CUTOUT * 720f / HEIGHT + 64f
        // No hay cancha hasta que llega la primera entrega del pintor.
        until("arranque", 20_000) { Thread.sleep(2); profiler.drawCalls > 8 }
        mark("arranque")
        frames(120, "menú")
        mark("menú, 120 cuadros")
        tap(left + 100f, 370f)
        check(game.menu.page == MenuScreen.Page.QUICK) { "PARTIDO RÁPIDO no abre" }
        frames(20, "partido rápido")
        tap(left + 50f, 440f)
        tap(left + 200f, 250f)
        check(game.session.match.target == 7) { "El límite de puntos elegido no se aplica" }
        play("partido rápido")
        mark("partido rápido, 200 cuadros")
        ending("partido rápido", MenuScreen.Page.MAIN)
        mark("victoria, revancha, derrota")

        game.menu.open(MenuScreen.Page.MAIN)
        frames(20, "menú")
        tap(left + 100f, 254f)
        check(game.menu.page == MenuScreen.Page.CAREER) { "MODO CARRERA no abre" }
        frames(20, "carrera")
        tap(WIDTH * 720f / HEIGHT - 64f - 200f, 85f)
        play("carrera")
        mark("carrera, 200 cuadros")
        ending("carrera", MenuScreen.Page.CAREER)
        mark("victoria, revancha, derrota")
        for (stage in 1..3) {
            game.onCareerMatch(stage)
            live("cancha $stage")
            frames(60, "cancha $stage")
        }
        game.onQuit()
        frames(10, "menú final")
        mark("resto de canchas")

        val error = Gdx.gl.glGetError()
        if (error != GL20.GL_NO_ERROR) failures.add("Error GL $error")
        if (worstDraws >= MAX_DRAWS) failures.add("$worstDraws llamadas de dibujo (límite $MAX_DRAWS)")
        if (worstTriangles >= MAX_TRIANGLES) failures.add("$worstTriangles triángulos (límite $MAX_TRIANGLES)")
    }

    private fun live(step: String) = until("$step: saque", 20_000) {
        Thread.sleep(1)
        game.session.match.phase == Phase.LIVE
    }

    private fun attack(session: GameSession, me: Player, x: Float, z: Float) {
        me.place(x, z)
        session.handler.give(me)
    }

    /** Doscientos cuadros con todos los botones, una falta dura, minimizar y volver. */
    private fun play(step: String) {
        live(step)
        val session = game.session
        val pad = game.controls
        val me = checkNotNull(session.controlled)
        for (i in 0 until 200) {
            when (i) {
                0 -> down(pad.stickHome, 0, 40f, 0f)
                in 1..30 -> drag(pad.stickHome, 0, 90f - i * 6f, i * 3f)
                32 -> down(pad.secondaryCenter, 1)
                36 -> up(pad.secondaryCenter, 1)
                44 -> {
                    attack(session, me, 1f, 6.5f)
                    down(pad.primaryCenter, 1)
                }
                66 -> up(pad.primaryCenter, 1)
                84 -> {
                    attack(session, me, 0.5f, 7f)
                    down(pad.passCenter, 1)
                }
                88 -> up(pad.passCenter, 1)
                100 -> {
                    attack(session, me, 0f, 5.2f)
                    me.vel.set(0f, 0f, -4f)
                    down(pad.boardCenter, 1)
                }
                104 -> up(pad.boardCenter, 1)
                120 -> hide()
                130 -> {
                    val rival = session.players[GameSession.TEAM]
                    attack(session, rival, 0f, 6f)
                    session.controlled?.place(0f, 5.1f)
                    down(pad.primaryCenter, 1)
                }
                160 -> up(pad.primaryCenter, 1)
                165 -> down(pad.bodyCenter, 2)
                172 -> up(pad.bodyCenter, 2)
                180 -> up(pad.stickHome, 0)
            }
            frame("$step, cuadro $i")
        }
        val victim = session.players[GameSession.TEAM]
        session.fouls.call(session.players[0], victim)
        frames(30, "$step, falta")
        check(session.players[0].fouls > 0) { "La falta no se anotó" }
    }

    /** Lo que hace Android al minimizar y volver. */
    private fun hide() {
        val before = shades("antes")
        guard.pause()
        expect("pause()")
        // Peor caso: Android destruyó el contexto GL y hay que volver a subirlo todo, igual que en onSurfaceCreated().
        loseContext()
        Mesh.invalidateAllMeshes(Gdx.app)
        Texture.invalidateAllTextures(Gdx.app)
        ShaderProgram.invalidateAllShaderPrograms(Gdx.app)
        GLFrameBuffer.invalidateAllFrameBuffers(Gdx.app)
        guard.resume()
        expect("resume()")
        guard.resize(WIDTH, HEIGHT)
        expect("resize() al volver")
        frames(20, "pausa")
        check(game.menu.page == MenuScreen.Page.PAUSE) { "Al minimizar no se abre PAUSA" }
        tap(WIDTH * 360f / HEIGHT, 388f)
        frame("vuelta al juego")
        val after = shades("despues")
        check(after > before * 0.6f) { "Tras perder el contexto GL la imagen no se recupera: $after tonos frente a $before" }
        println("Tonos antes y después de perder el contexto GL: $before / $after")
    }

    /** Borra todo lo que vive en la GPU. */
    private fun loseContext() {
        val gl = Gdx.gl
        for (id in 1..4096) {
            if (gl.glIsTexture(id)) gl.glDeleteTexture(id)
            if (gl.glIsBuffer(id)) gl.glDeleteBuffer(id)
            if (gl.glIsFramebuffer(id)) gl.glDeleteFramebuffer(id)
            if (gl.glIsRenderbuffer(id)) gl.glDeleteRenderbuffer(id)
            if (gl.glIsProgram(id)) gl.glDeleteProgram(id)
        }
        // Los identificadores nuevos no deben coincidir con los viejos o la prueba no vería un recurso sin rehacer.
        repeat(512) {
            gl.glBindTexture(GL20.GL_TEXTURE_2D, gl.glGenTexture())
            gl.glBindBuffer(GL20.GL_ARRAY_BUFFER, gl.glGenBuffer())
            gl.glCreateShader(GL20.GL_VERTEX_SHADER)
        }
        while (gl.glGetError() != GL20.GL_NO_ERROR) Unit
    }

    /** Cantidad de tonos distintos en pantalla: una textura o una malla perdida deja el cuadro casi liso. */
    private fun shades(name: String): Int {
        val shot = Pixmap.createFromFrameBuffer(0, 0, WIDTH / 5, HEIGHT / 5)
        val seen = HashSet<Int>()
        for (y in 0 until shot.height) for (x in 0 until shot.width) seen.add(shot.getPixel(x, y) ushr 11)
        PixmapIO.writePNG(Gdx.files.absolute("${System.getProperty("shots")}/$name.png"), shot, 6, true)
        shot.dispose()
        return seen.size
    }

    private fun ending(step: String, home: MenuScreen.Page) {
        val center = WIDTH * 360f / HEIGHT
        val first = game.session
        first.match.finish(0)
        until("$step: resultado") { game.menu.page == MenuScreen.Page.RESULT }
        frames(45, "$step: resultado")
        tap(center - 200f, 238f)
        check(game.session !== first) { "REVANCHA no empieza otro partido" }
        live("$step: revancha")
        game.session.match.finish(1)
        until("$step: segundo resultado") { game.menu.page == MenuScreen.Page.RESULT && game.menu.result?.won == false }
        frames(45, "$step: segundo resultado")
        tap(center + 200f, 238f)
        check(game.menu.page == home) { "MENÚ lleva a ${game.menu.page}" }
    }
}
