package com.jb.hoops3v3

import com.badlogic.gdx.ApplicationListener
import com.badlogic.gdx.Files
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Graphics
import com.badlogic.gdx.Input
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
import com.jb.hoops3v3.gameplay.ClutchKind
import com.jb.hoops3v3.gameplay.Dribble
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.input.DefenseSwipeController
import com.jb.hoops3v3.physics.Court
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
    private const val MAX_DRAWS = 60
    private const val MAX_TRIANGLES = 90_000

    /** Tramos pedidos por argumento: partidos, reglas, defensa, menus, gestos, 3v3, balon, gltf, animador, abuso, contacto. Vacío = todos. */
    private var only = emptySet<String>()

    private fun wants(part: String) = only.isEmpty() || part in only

    private val failures = ArrayList<String>()
    private lateinit var game: HoopsGame
    private lateinit var guard: CrashGuard
    private lateinit var profiler: GLProfiler
    private var worstDraws = 0
    private var worstTriangles = 0

    @JvmStatic
    fun main(args: Array<String>) {
        only = args.toSet()
        if (wants("partidos")) {
            MatchAudit.contacts(failures)
            MatchAudit.matches(6, failures)
        }
        if (wants("balon")) TrueBallTest(failures).run()
        if (wants("contacto")) ContactTest.all(failures)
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
                    if (wants("reglas")) RulesTest(failures).run()
                    if (wants("gltf")) GltfAssetTest(failures).run()
                    if (wants("animador")) CleanAnimatorTest(failures).run()
                    if (wants("abuso")) AntiExploitTest(failures).run()
                    if (wants("defensa")) DefenseTest(failures).run()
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
                "getWidth", "getBackBufferWidth" -> if (whole) real.width else WIDTH
                "getHeight", "getBackBufferHeight" -> if (whole) real.height else HEIGHT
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
        // Montar una cancha genera su luz de ambiente de una vez, tras el telón de carga: no es un cuadro de juego.
        val loading = world.loading(game.session)
        guard.render()
        expect(step)
        if (loading) return
        worstDraws = maxOf(worstDraws, profiler.drawCalls)
        worstTriangles = maxOf(worstTriangles, (profiler.vertexCount.total / 3f).toInt())
    }

    private val world by lazy {
        HoopsGame::class.java.getDeclaredField("world").also { it.isAccessible = true }.get(game) as com.jb.hoops3v3.render.WorldRenderer
    }

    private fun frames(count: Int, step: String) = repeat(count) { frame(step) }

    /** Dibuja al tamaño de la ventana de escritorio en vez de al del móvil. */
    private var whole = false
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

    private fun cancel(at: Vector2, finger: Int) {
        val scale = HEIGHT / 720f
        Gdx.input.inputProcessor.touchCancelled((at.x * scale).toInt(), ((720f - at.y) * scale).toInt(), finger, 0)
        expect("touchCancelled")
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
        // No hay cancha hasta que llega la primera entrega del pintor.
        until("arranque", 20_000) { Thread.sleep(2); profiler.drawCalls > 8 }
        mark("arranque")
        if (wants("menus")) menus()
        if (wants("gestos") || wants("3v3") || wants("duelos")) simulateTouchClock()
        if (wants("gestos")) {
            swipes()
            mark("deslizamientos")
        }
        if (wants("3v3")) {
            streetMatch()
            mark("3v3 de 600 cuadros")
        }

        if (wants("duelos")) {
            clutchDuels()
            mark("duelos y 700 cuadros")
        }

        val error = Gdx.gl.glGetError()
        if (error != GL20.GL_NO_ERROR) failures.add("Error GL $error")
        if (worstDraws >= MAX_DRAWS) failures.add("$worstDraws llamadas de dibujo (límite $MAX_DRAWS)")
        if (worstTriangles >= MAX_TRIANGLES) failures.add("$worstTriangles triángulos (límite $MAX_TRIANGLES)")
    }

    private fun menus() {
        val left = CUTOUT * 720f / HEIGHT + 64f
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
        layout()
    }

    private fun live(step: String) = until("$step: saque", 20_000) {
        Thread.sleep(1)
        serve()
        game.session.match.phase == Phase.LIVE_PLAY && !game.session.inbounding
    }

    /** El usuario saca tocando PASE, como pide el cartel. */
    private fun serve() {
        val session = game.session
        val me = session.controlled ?: return
        if (session.match.phase != Phase.INBOUND_CHECK || !session.hasBall(me) || me.move != Move.NONE) return
        down(game.controls.anchorCenter, 3)
        up(game.controls.anchorCenter, 3)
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
        for (i in 0 until 200) {
            when (i) {
                0 -> down(pad.stickHome, 0, 40f, 0f)
                in 1..30 -> drag(pad.stickHome, 0, 90f - i * 6f, i * 3f)
                32 -> down(pad.feintCenter, 1)
                36 -> up(pad.feintCenter, 1)
                44 -> {
                    attack(session, session.controlled!!, 1f, 6.5f)
                    down(pad.actionCenter, 1)
                }
                66 -> up(pad.actionCenter, 1)
                84 -> {
                    attack(session, session.controlled!!, 0.5f, 7f)
                    down(pad.anchorCenter, 1)
                }
                88 -> up(pad.anchorCenter, 1)
                100 -> {
                    val runner = session.controlled!!
                    attack(session, runner, 0f, 5.2f)
                    runner.vel.set(0f, 0f, -4f)
                    down(pad.boardCenter, 1)
                }
                104 -> up(pad.boardCenter, 1)
                120 -> hide()
                130 -> {
                    val rival = session.players[GameSession.TEAM]
                    attack(session, rival, 0f, 6f)
                    session.controlled?.place(0f, 5.1f)
                    down(pad.actionCenter, 1)
                }
                160 -> up(pad.actionCenter, 1)
                165 -> down(pad.anchorCenter, 2)
                172 -> up(pad.anchorCenter, 2)
                180 -> up(pad.stickHome, 0)
            }
            frame("$step, cuadro $i")
        }
        // La falta dura del guion puede haber parado ya el juego.
        live(step)
        val victim = session.players[GameSession.TEAM]
        session.fouls.call(session.players[0], victim)
        frames(30, "$step, falta")
        check(session.players[0].fouls > 0) { "La falta no se anotó" }
    }

    /** Ninguna zona táctil pisa a otra ni se sale de la pantalla. */
    private fun layout() {
        val pad = game.controls
        val slop = 1.12f
        val zones = listOf(
            pad.anchorCenter to pad.anchorRadius * slop, pad.actionCenter to pad.actionRadius * slop,
            pad.feintCenter to pad.satelliteRadius * slop, pad.boardCenter to pad.satelliteRadius * slop,
            pad.pauseCenter to pad.pauseRadius * 1.6f
        )
        for ((i, a) in zones.withIndex()) {
            check(a.first.x + a.second / slop <= pad.width && a.first.y - a.second / slop >= 0f && a.first.x - a.second > pad.width / 2) { "Botón $i fuera de su zona" }
            for (b in zones.drop(i + 1)) check(a.first.dst(b.first) > a.second + b.second) { "Dos zonas táctiles se pisan" }
        }
    }

    private var simulated = 0L

    /** El reloj de los toques avanza con los cuadros simulados: mantener pulsado dura lo mismo que en el móvil. */
    private fun simulateTouchClock() {
        val real = Gdx.input
        Gdx.input = Proxy.newProxyInstance(Input::class.java.classLoader, arrayOf(Input::class.java)) { _, method, arguments ->
            if (method.name == "getCurrentEventTime") simulated else try {
                method.invoke(real, *(arguments ?: emptyArray()))
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as Input
    }

    /** Cuadro con el reloj de los toques en marcha. */
    private fun tick(step: String) {
        frame(step)
        simulated += 16_666_667L
    }

    /** Duelos con los dedos: anillo, botones, mitad derecha, pausa, salida y falta en plena lenta; después, 700 cuadros de 3v3. */
    private fun clutchDuels() {
        game.onQuickMatch(21)
        val pad = game.controls
        val director = game.director
        val ways = arrayOf("anillo", "SALTO", "mitad derecha")
        val asked = IntArray(ways.size)
        val answered = IntArray(ways.size)
        for (way in ways.indices) for (attempt in 0 until 6) {
            if (asked[way] == 3) break
            if (!openBlock()) continue
            asked[way]++
            val session = game.session
            val opened = session.clutch.opened[ClutchKind.BLOCK.ordinal]
            while (session.clutch.shown < 0.30f && session.clutch.open) tick("duelo")
            check(director.timeScale < 0.30f && director.closeUp > 0.95f) { "Duelo sin lenta: ${director.timeScale}, ${director.closeUp}" }
            check(pad.ringRadius > 0f) { "El anillo no se dibuja" }
            while (session.clutch.shown < 0.40f && session.clutch.open) tick("duelo")
            val at = when (way) {
                0 -> Vector2(pad.ringCenter)
                1 -> Vector2(pad.actionCenter)
                else -> Vector2(WIDTH * 720f / HEIGHT * 0.62f, 300f)
            }
            down(at, 1)
            if (!session.clutch.open && session.controlled!!.move == Move.BLOCK) answered[way]++
            tick("duelo")
            up(at, 1)
            repeat(20) { tick("duelo") }
            check(opened == session.clutch.opened[ClutchKind.BLOCK.ordinal]) { "Dos lentas seguidas" }
            check(director.timeScale == 1f) { "La lenta no se va tras el toque: ${director.timeScale}" }
        }
        println("Duelos táctiles: ${ways.indices.joinToString { "${ways[it]} ${answered[it]}/${asked[it]}" }}")
        for (w in ways.indices) if (asked[w] < 2 || answered[w] < asked[w]) failures.add("${ways[w]} no responde al duelo: ${answered[w]}/${asked[w]}")

        // Cortes en plena lenta: nada puede quedarse a medias.
        fun normal(what: String) {
            check(game.session.timeScale == 1f && director.timeScale == 1f && director.closeUp == 0f && !game.session.clutch.open) {
                "$what deja la lenta puesta: ${game.session.timeScale}, zoom ${director.closeUp}"
            }
        }
        val cuts = ArrayList<String>()
        for (cut in listOf("pausa", "salir", "falta", "canasta", "final")) {
            var ready = false
            repeat(4) { if (!ready) ready = openBlock() }
            check(ready) { "No se abre el duelo para cortar con $cut" }
            repeat(12) { tick(cut) }
            check(director.timeScale < 0.5f) { "$cut: aún no iba lento" }
            when (cut) {
                "pausa" -> {
                    hide()
                    normal(cut)
                }
                "salir" -> {
                    game.onQuit()
                    normal(cut)
                    game.onQuickMatch(21)
                    tick(cut)
                    normal(cut)
                }
                "falta" -> {
                    val s = game.session
                    s.fouls.call(s.players[0], s.players[GameSession.TEAM])
                    // El rival puede tener ventaja: se corta la jugada igualmente.
                    s.stopPlay(1)
                    repeat(40) { tick(cut) }
                    normal(cut)
                }
                "canasta" -> {
                    val s = game.session
                    s.handler.owner?.let { s.dropBall(it) }
                    s.world.ball.pos.set(0f, 3.4f, Court.HOOP_Z)
                    s.world.ball.vel.set(0f, -1f, 0f)
                    repeat(70) { tick(cut) }
                    normal(cut)
                }
                else -> {
                    game.session.match.finish(0)
                    repeat(40) { tick(cut) }
                    normal(cut)
                    until("resultado") { game.menu.page == MenuScreen.Page.RESULT }
                    normal(cut)
                    game.onRematch()
                }
            }
            cuts += cut
        }
        println("Cortes en plena lenta: ${cuts.joinToString()}; todos vuelven a 1.0")
        stability()
    }

    /** Un rival tira con el usuario delante; verdadero si se abre el duelo. */
    private fun openBlock(): Boolean {
        val me = duel(1.0f)
        val session = game.session
        val rival = session.players[GameSession.TEAM]
        var left = 170
        // Fuera de la pausa entre lentas y con los dos quietos.
        while ((session.clutch.cooldown > 0f || left > 150) && left-- > 0) {
            rival.place(0.8f, 5f)
            // Lejos mientras tanto: cerca saltarían avisos de robo, que también gastan la pausa.
            me.place(0.6f, 2.4f)
            session.handler.give(rival)
            tick("duelo")
        }
        me.place(0.7f, 4f)
        session.takeControl(me)
        session.ai.shootNow(rival)
        left = 90
        while (!session.clutch.isOpen(ClutchKind.BLOCK) && left-- > 0) tick("duelo")
        return session.clutch.isOpen(ClutchKind.BLOCK)
    }

    /** 700 cuadros de 3v3 con duelos de todas clases, saques, la regla del 21, pausa y vuelta. */
    private fun stability() {
        game.onQuickMatch(21)
        live("estabilidad")
        val session = game.session
        val director = game.director
        val pad = game.controls
        var slowest = 1f
        var slow = 0
        var bust = false
        var forced = false
        var last = -1
        val before = director.sequences
        for (n in 0 until 700) {
            serve()
            if (n == 60 || n == 420) {
                // Un tiro rival en la cara del usuario.
                session.handler.owner?.let { session.dropBall(it) }
                session.passes.reset()
                val rival = session.players[GameSession.TEAM]
                val me = session.players[0]
                if (session.match.phase == Phase.LIVE_PLAY) {
                    rival.place(0f, 9f)
                    session.match.onSecured(rival)
                    attack(session, rival, 0.8f, 5f)
                    me.place(0.7f, 4f)
                    session.takeControl(me)
                    session.ai.shootNow(rival)
                }
            }
            if (n >= 240 && !forced && session.match.phase == Phase.LIVE_PLAY && !session.inbounding) {
                forced = true
                // Canasta de dos con 20 puntos: vuelve a 15.
                val me = session.players[0]
                session.handler.owner?.let { session.dropBall(it) }
                session.passes.reset()
                me.place(0f, 9f)
                session.match.onSecured(me)
                session.match.score[0] = 20
                GameSession::class.java.getDeclaredField("shotValue").also { it.isAccessible = true }.setInt(session, 2)
                session.world.ball.pos.set(0f, 3.4f, Court.HOOP_Z)
                session.world.ball.vel.set(0f, -1f, 0f)
            }
            if (session.match.score[0] == 15) bust = true
            if (n == 500) hide()
            if (session.clutch.open && session.clutch.shown > 0.36f && last != session.clutch.opened.sum()) {
                last = session.clutch.opened.sum()
                down(pad.ringCenter, 1)
                up(pad.ringCenter, 1)
            }
            tick("estabilidad")
            slowest = minOf(slowest, director.timeScale)
            if (director.timeScale < 1f) slow++
            check(director.clutchTimer <= 0.75f) { "Lenta de ${director.clutchTimer} s" }
        }
        var left = 60
        while (director.timeScale != 1f && left-- > 0) tick("estabilidad")
        println(
            "700 cuadros de 3v3: ${director.sequences - before} lentas, $slow cuadros a menos de 1.0, mínimo %.2f, seguro ${director.rescues} veces, 20+2 -> 15 ${if (bust) "sí" else "no"}, final %.1f"
                .format(slowest, director.timeScale)
        )
        if (director.timeScale != 1f || game.session.timeScale != 1f) failures.add("timeScale acaba en ${director.timeScale}")
        if (director.sequences == before) failures.add("Los 700 cuadros no tuvieron ninguna lenta")
        if (director.rescues > 0) failures.add("El seguro de la lenta tuvo que saltar ${director.rescues} veces")
        if (!bust) failures.add("20+2 no vuelve a 15 en los 700 cuadros")
    }

    /** El usuario marca a un rival con balón y nadie más estorba. */
    private fun duel(gap: Float): Player {
        val session = game.session
        game.controls.releaseAll()
        live("duelo")
        session.handler.owner?.let { session.dropBall(it) }
        session.passes.reset()
        tick("duelo")
        val rival = session.players[GameSession.TEAM]
        for (p in session.players) if (p !== rival) p.place(-6f + 2f * p.index, 10.4f)
        // Posesión ya limpia: si no, su única idea sería sacar el balón del arco con un pase.
        rival.place(0f, 9f)
        session.match.onSecured(rival)
        attack(session, rival, 0f, 6f)
        val me = session.players[0]
        me.place(0f, 6f - gap)
        session.takeControl(me)
        return me
    }

    /** MARCA y deslizar, siempre con el joystick en uso con otro dedo. */
    private fun swipes() {
        game.onQuickMatch(21)
        val pad = game.controls
        val reach = pad.anchorRadius * DefenseSwipeController.DEAD_ZONE
        val toBlock = Vector2(pad.actionCenter).sub(pad.anchorCenter).nor()
        val toSteal = Vector2(pad.feintCenter).sub(pad.anchorCenter).nor()
        var exact = 0
        var accidents = 0
        var stolen = 0

        fun sticky(step: String) {
            if (!pad.stickActive || pad.stick.len() < 0.5f) {
                stolen++
                println("  joystick perdido: $step")
            }
        }

        // Dentro de la zona muerta el pulgar puede moverse a gusto.
        for (i in 0 until 16) {
            val me = duel(1.4f)
            val finger = i % 5 + 1
            down(pad.stickHome, 0, 70f, 0f)
            down(pad.anchorCenter, finger)
            val a = i * 0.3927f
            for (k in 1..6) {
                val d = reach * 0.93f * k / 6f
                drag(pad.anchorCenter, finger, kotlin.math.cos(a) * d, kotlin.math.sin(a) * d)
                drag(pad.stickHome, 0, 70f, 10f * k)
                tick("zona muerta $i")
                if (me.move == Move.STEAL || me.move == Move.BLOCK || me.guardPress >= 0f) accidents++
                if (game.session.match.phase == Phase.LIVE_PLAY && game.session.handler.owner?.team == 1 && !pad.guardHeld) accidents++
                sticky("zona muerta")
            }
            up(pad.anchorCenter, finger)
            check(!pad.anchorPressed && !pad.defense.active) { "MARCA pegada tras levantar" }
            up(pad.stickHome, 0)
        }

        // Hacia ROBO, hacia SALTO y hacia SALTO mantenido junto al rival.
        for (i in 0 until 24) {
            // Otro partido: a la quinta falta el usuario se iría expulsado.
            if (i == 12) game.onQuickMatch(21)
            val hold = i % 3 == 2
            val steal = i % 3 == 0
            val me = duel(if (hold) 1.0f else if (steal) 1.3f else 2.0f)
            val dir = if (steal) toSteal else toBlock
            val target = if (steal) pad.feintCenter else pad.actionCenter
            down(pad.stickHome, 0, if (hold) 0f else 70f, if (hold) -70f else 0f)
            down(pad.anchorCenter, 1)
            tick("marca")
            check(pad.guardHeld && me.input.lock) { "MARCA no marca" }
            val fouls = me.fouls
            var fired = Move.NONE
            for (k in 1..10) {
                val d = pad.anchorCenter.dst(target) * k / 10f
                drag(pad.anchorCenter, 1, dir.x * d, dir.y * d)
                drag(pad.stickHome, 0, if (hold) 0f else 70f, if (hold) -70f else 0f)
                if (fired == Move.NONE) fired = me.move
                check(d <= reach == pad.guardHeld || game.session.attacking(0) || game.session.match.phase != Phase.LIVE_PLAY) { "A ${d / pad.anchorRadius} R, MARCA=${pad.guardHeld}" }
            }
            tick("deslizar")
            if (!hold) sticky("deslizar")
            if (hold) repeat(26) {
                tick("mantener")
                if (me.move == Move.FOUL) fired = Move.FOUL
            }
            val wanted = if (hold) Move.FOUL else if (steal) Move.STEAL else Move.BLOCK
            if (fired == wanted || hold && me.fouls > fouls) exact++ else println("  gesto $i: $fired en vez de $wanted")
            when (i % 4) {
                0 -> up(target, 1)
                1 -> cancel(target, 1)
                2 -> {
                    guard.pause()
                    check(!pad.defense.active && !pad.stickActive && game.menu.page == MenuScreen.Page.PAUSE) { "La pausa no suelta los dedos" }
                    guard.resume()
                    game.onResume()
                }
                else -> {
                    game.session.handler.owner?.let { game.session.dropBall(it) }
                    game.session.handler.give(game.session.players[0])
                    game.session.match.onSecured(game.session.players[0])
                    tick("cambio de posesión")
                }
            }
            check(!pad.defense.active && pad.defense.fired == DefenseSwipeController.Gesture.NONE) { "Deslizamiento pegado, caso ${i % 4}" }
            up(target, 1)
            up(pad.stickHome, 0)
            check(!pad.anchorPressed && !pad.stickActive) { "Dedo pegado" }
        }

        // Cada dedo es de su control: cruzar la pantalla no se lo quita a nadie.
        duel(1.4f)
        down(pad.stickHome, 0, 70f, 0f)
        down(pad.anchorCenter, 1)
        val before = Vector2(pad.stick)
        drag(pad.stickHome, 1, -40f, 60f)
        if (pad.stick != before) stolen++
        up(pad.stickHome, 1)
        down(pad.anchorCenter, 2)
        drag(pad.feintCenter, 0, 0f, 0f)
        if (!pad.stickActive || !pad.guardHeld || pad.defense.pointer != 2) stolen++
        up(pad.feintCenter, 0)
        if (!pad.guardHeld || pad.stickActive) stolen++
        up(pad.anchorCenter, 2)

        // Manos torpes: seis dedos al azar durante un partido.
        val random = java.util.Random(7)
        val spots = listOf(pad.stickHome, pad.anchorCenter, pad.actionCenter, pad.feintCenter, pad.boardCenter)
        live("manos torpes")
        repeat(1500) {
            val at = spots[random.nextInt(spots.size)]
            val finger = random.nextInt(6)
            when (random.nextInt(4)) {
                0 -> down(at, finger)
                1 -> drag(at, finger, random.nextFloat() * 120f - 60f, random.nextFloat() * 120f - 60f)
                2 -> up(at, finger)
                else -> cancel(at, finger)
            }
            if (it % 8 == 0) tick("manos torpes")
        }
        for (finger in 0 until 6) up(pad.stickHome, finger)
        check(!pad.stickActive && !pad.anchorPressed && !pad.actionPressed && !pad.feintPressed && !pad.boardPressed) { "Botón pegado tras soltar todos los dedos" }

        println("Deslizamientos: $exact/24 exactos, $accidents disparos en 96 cuadros de zona muerta, $stolen robos de dedo, 1500 toques al azar sin botones pegados")
        if (exact != 24) failures.add("Solo $exact de 24 deslizamientos dieron su acción")
        if (accidents > 0) failures.add("$accidents disparos accidentales en la zona muerta")
        if (stolen > 0) failures.add("$stolen veces un dedo le quitó el control a otro")
        game.onQuit()
        frames(3, "menú")
    }

    /** 3v3 en vivo a base de toques: 200 cuadros atacando y 400 defendiendo, con pausas de Android, cada uno auditado. */
    private fun streetMatch() {
        game.onCareerMatch(2)
        live("3v3")
        val session = game.session
        val audit = MatchAudit(session)
        val pad = game.controls
        val moves = IntArray(Move.entries.size)
        var live = 0
        var rivalPasses = 0
        var broken = 0
        @Suppress("UNCHECKED_CAST")
        val cast = world.javaClass.getDeclaredField("cast").also { it.isAccessible = true }.get(world) as Array<com.jb.hoops3v3.render.GltfCharacter?>
        var rivalPass = false
        var loose = 0
        val was = Array(session.players.size) { Move.NONE }

        fun advance(step: String) {
            frame(step)
            simulated += 16_666_667L
            audit.after(1f / 60f)
            if (session.match.phase == Phase.LIVE_PLAY) live++
            for (c in cast) if (c != null) {
                if (c.modelInstance.nodes.any { n -> n.globalTransform.`val`.any { !it.isFinite() } }) broken++
            }
            for (p in session.players) {
                if (p.move != was[p.index]) moves[p.move.ordinal]++
                was[p.index] = p.move
            }
            val event = session.passes.active
            val theirs = event != null && session.players[event.from].team == 1
            if (theirs && !rivalPass) rivalPasses++
            rivalPass = theirs
            if (session.match.phase == Phase.LIVE_PLAY && session.handler.owner == null && event == null) loose++
        }

        fun tap(at: Vector2, held: Int) {
            down(at, 1)
            repeat(held) { advance("3v3, botón") }
            up(at, 1)
        }

        down(pad.stickHome, 0, 60f, 30f)
        var beat = 0
        while (live < 200) {
            serve()
            val me = session.controlled!!
            drag(pad.stickHome, 0, if (beat / 20 % 2 == 0) 70f else -70f, 45f)
            if (session.hasBall(me) && me.balanced && session.match.phase == Phase.LIVE_PLAY) when (beat % 80) {
                8, 34, 60 -> tap(pad.feintCenter, 3)
                20, 48 -> {
                    val receiver = session.passes.targetFor(me)
                    down(pad.anchorCenter, 1)
                    if (receiver != null && session.passes.receiverOf(me) != null) {
                        check(session.controlled === receiver) { "El control no salta al receptor al lanzar el pase" }
                    }
                    repeat(4) { advance("3v3, pase") }
                    up(pad.anchorCenter, 1)
                }
                79 -> tap(pad.actionCenter, 36)
            }
            advance("3v3, ataque")
            beat++
        }
        session.stopPlay(1)
        do advance("3v3, saque rival") while (session.match.phase != Phase.LIVE_PLAY)
        val served = scripted(session, ::advance)
        val plays = highlights(session, ::advance, ::tap)
        val defending = live
        beat = 0
        down(pad.anchorCenter, 1)
        var hidden = 0
        // Sigue hasta ver al menos un pase rival: es el cambio defensivo sin espera.
        while (live < defending + 400 || rivalPasses == 0 && live < defending + 1100) {
            drag(pad.stickHome, 0, if (beat / 45 % 2 == 0) 60f else -60f, if (beat / 30 % 2 == 0) 50f else -30f)
            serve()
            // Medio partido marcando y medio suelto, con algún salto.
            when (beat % 120) {
                50 -> up(pad.anchorCenter, 1)
                70 -> tap(pad.actionCenter, 4)
                100 -> down(pad.anchorCenter, 1)
            }
            advance("3v3, defensa")
            // Si el usuario recupera el balón, saque rival: esta mitad es para defender.
            if (session.attacking(0) && beat % 60 == 59) {
                session.stopPlay(1)
                do advance("3v3, saque rival") while (session.match.phase != Phase.LIVE_PLAY)
            }
            // Una llamada a mitad de partido: minimizar, perder el contexto GL y volver.
            if (beat == 130 || beat == 260) {
                hide()
                hidden++
                down(pad.stickHome, 0, 60f, 30f)
                down(pad.anchorCenter, 1)
            }
            beat++
        }
        val offender = session.players[1]
        session.fouls.call(offender, session.players[GameSession.TEAM + 1])
        repeat(20) { advance("falta") }
        check(offender.fouls > 0 || session.match.phase != Phase.LIVE_PLAY) { "La falta no se anotó" }
        game.controls.releaseAll()

        println("Pausas con pérdida de contexto: $hidden, faltas pitadas ${session.players.sumOf { it.fouls }}")
        println(plays)
        if (broken > 0) failures.add("$broken cuerpos con matrices rotas en el 3v3")
        println("Saques táctiles tras canasta: $served/4, control siempre en el receptor")
        println(
            "3v3 táctil: $live cuadros en juego, ${session.passes.completed} pases, $rivalPasses pases rivales, ${moves[Move.CROSSOVER.ordinal]} crossovers, " +
                "${moves[Move.JUMP_SHOT.ordinal] + moves[Move.LAYUP.ordinal] + moves[Move.HOOK.ordinal] + moves[Move.DUNK.ordinal]} tiros, $loose cuadros de balón suelto"
        )
        println(
            "Cambios automáticos: ${audit.attackSwitches} en ataque, " +
                "${audit.defenseSwitches} en defensa, ping-pong: ${audit.pingPong}"
        )
        if (audit.pingPong > 0) failures.add("${audit.pingPong} cambios por debajo de la pausa mínima")
        if (audit.worstLag > 1) failures.add("El usuario tardó ${audit.worstLag} cuadros en manejar a quien tenía el balón")
        if (audit.defenseSwitches == 0) failures.add("El cambio automático no actuó en defensa")
        if (audit.attackSwitches == 0) failures.add("El cambio automático no actuó en ataque")
    }

    /** Cuatro canastas seguidas, dos por equipo: festejo, saque del que la encajó y vuelta al juego. */
    private fun scripted(session: GameSession, advance: (String) -> Unit): Int {
        var served = 0
        repeat(4) { round ->
            while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) {
                serve()
                advance("saque previo")
            }
            val team = session.match.possession
            val before = session.baskets
            session.handler.owner?.let { session.dropBall(it) }
            session.passes.reset()
            for (p in session.players) if (p.hoopDistance < 3f) p.place(-5f + 2f * p.index, 7.5f)
            session.world.ball.pos.set(0f, 3.4f, Court.HOOP_Z)
            session.world.ball.vel.set(0f, -1f, 0f)
            var left = 60
            while (session.baskets == before && left-- > 0) advance("canasta $round")
            check(session.baskets == before + 1) { "La canasta forzada $round no cuenta: fase ${session.match.phase}, sacar=${session.match.mustClear}, balón ${session.world.ball.pos}, dueño ${session.handler.owner?.index}, aviso ${session.feedback.text}" }
            check(session.match.phase == Phase.SCORE_CELEBRATION) { "Sin festejo tras la canasta: ${session.match.phase}" }
            left = 100
            while (session.match.phase == Phase.SCORE_CELEBRATION && left-- > 0) advance("festejo $round")
            check(session.match.phase == Phase.INBOUND_CHECK && session.match.possession == 1 - team) { "No saca el equipo que encajó" }
            if (team == 1) {
                // Sin tocar nada el sacador espera con el balón.
                repeat(60) { advance("espera del saque") }
                val me = session.controlled!!
                check(session.match.phase == Phase.INBOUND_CHECK && session.hasBall(me)) { "El saque del usuario no espera a PASE" }
                serve()
                left = 60
                while (session.match.phase == Phase.INBOUND_CHECK && left-- > 0) advance("saque del usuario")
                val receiver = session.passes.active?.let { session.players[it.to] }
                check(receiver != null && session.controlled === receiver) { "El control no pasa al receptor del saque" }
            } else {
                left = 120
                while (session.match.phase == Phase.INBOUND_CHECK && left-- > 0) advance("saque rival")
            }
            check(session.match.phase == Phase.LIVE_PLAY) { "El saque $round no devuelve el balón al juego" }
            left = 180
            while (session.inbounding && left-- > 0) advance("pase de saque")
            check(session.handler.owner?.team == 1 - team) { "El saque $round no llega a un compañero" }
            served++
        }
        return served
    }

    /** Shammgod, mate, tapón y robo provocados con el joystick y los botones en pleno 3v3. */
    private fun highlights(session: GameSession, advance: (String) -> Unit, tap: (Vector2, Int) -> Unit): String {
        val pad = game.controls
        val names = arrayOf("shammgod", "mate", "tapón", "robo", "ajuste")
        val done = IntArray(names.size)
        val rival = session.players[GameSession.TEAM]
        for (kind in names.indices) for (attempt in 0 until 8) {
            if (done[kind] > 0) break
            pad.releaseAll()
            val step = "3v3, ${names[kind]}"
            while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) {
                serve()
                advance(step)
            }
            session.handler.owner?.let { session.dropBall(it) }
            session.passes.reset()
            for (p in session.players) p.place(-6.5f + 2.6f * p.index, 10.4f)
            val me = session.players[0]
            session.takeControl(me)
            if (kind == 4) {
                attack(session, me, 0f, 4.2f)
                session.match.onSecured(me)
                down(pad.actionCenter, 1)
                var left = 60
                while ((me.grounded || me.airTime < 0.14f) && left-- > 0) advance(step)
                down(pad.feintCenter, 2)
                repeat(3) { advance(step) }
                up(pad.feintCenter, 2)
                if (me.clutched && me.move == Move.CLUTCH) done[kind]++
                up(pad.actionCenter, 1)
                repeat(40) { advance(step) }
            } else if (kind < 2) {
                attack(session, me, 0.3f, if (kind == 0) 9f else 7f)
                session.match.onSecured(me)
                session.handler.enterHand()
                down(pad.stickHome, 0, 0f, 90f)
                repeat(16) { advance(step) }
                if (kind == 0) {
                    rival.place(me.pos.x, me.pos.z - 1.8f)
                    tap(pad.feintCenter, 3)
                    if (me.dribble == Dribble.SHAMMGOD) done[kind]++
                } else {
                    var left = 90
                    while (me.hoopDistance > 2.5f && left-- > 0) advance(step)
                    val impacts = session.impacts
                    down(pad.actionCenter, 1)
                    left = 60
                    while (!me.shooting && left-- > 0) advance(step)
                    while (me.shooting && me.airTime < me.optimalAir - 0.02f && session.hasBall(me)) advance(step)
                    up(pad.actionCenter, 1)
                    repeat(20) { advance(step) }
                    if (session.impacts > impacts) done[kind]++
                }
                up(pad.stickHome, 0)
            } else {
                rival.place(0f, 9f)
                session.match.onSecured(rival)
                attack(session, rival, 0f, 5f)
                me.place(0f, if (kind == 2) 4.1f else 3.95f)
                rival.yaw = Math.PI.toFloat()
                me.yaw = 0f
                session.takeControl(me)
                if (kind == 2) {
                    session.pressPrimary(rival)
                    var left = 60
                    while (!rival.shooting && left-- > 0) advance(step)
                    repeat(attempt * 3) { advance(step) }
                    tap(pad.actionCenter, 4)
                    repeat(24) { advance(step) }
                    if (session.blocker === me) done[kind]++
                } else {
                    session.handler.enterHand()
                    val pokes = session.steals.pokes
                    rival.beginDribble(Dribble.CROSSOVER_FRONT, if (attempt % 2 == 0) 1f else -1f, 0f)
                    session.handler.cross()
                    // Primero la carga y después el quiebre: el balón se expone a partir de un cuarto de la finta.
                    repeat(3 + attempt) { advance(step) }
                    session.pressSecondary(me)
                    repeat(20) { advance(step) }
                    if (session.steals.pokes > pokes) done[kind]++
                }
            }
        }
        pad.releaseAll()
        for (k in names.indices) if (done[k] == 0) failures.add("El 3v3 no logra un ${names[k]}")
        session.stopPlay(1)
        do advance("3v3, saque rival") while (session.match.phase != Phase.LIVE_PLAY)
        down(pad.stickHome, 0, 60f, 30f)
        return "Jugadas del 3v3: " + names.indices.joinToString { "${names[it]} ${done[it]}" }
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
        // Un cuadro al tamaño real de la ventana: a tamaño de móvil solo se vería una esquina.
        whole = true
        guard.resize(Gdx.graphics.width, Gdx.graphics.height)
        frame("captura")
        val shot = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.width, Gdx.graphics.height)
        whole = false
        guard.resize(WIDTH, HEIGHT)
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
