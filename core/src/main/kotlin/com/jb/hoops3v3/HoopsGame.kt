package com.jb.hoops3v3

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.ai.AiSkill
import com.jb.hoops3v3.audio.StreetAudio
import com.jb.hoops3v3.career.CareerProgress
import com.jb.hoops3v3.career.CareerStage
import com.jb.hoops3v3.gameplay.Attributes
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.input.TouchControls
import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.render.CourtTheme
import com.jb.hoops3v3.render.WorldRenderer
import com.jb.hoops3v3.ui.MatchResult
import com.jb.hoops3v3.ui.MenuScreen
import com.jb.hoops3v3.ui.StreetHud
import com.jb.hoops3v3.ui.UiCanvas
import com.jb.hoops3v3.ui.UiInput
import kotlin.math.min

/** Flujo de la aplicación: menús sobre una pachanga en vivo, partido, pausa y resultado. */
class HoopsGame : ApplicationAdapter(), MenuScreen.Listener {
    private enum class Mode { MENU, PLAY, PAUSED, RESULT }

    /** Partido en curso, o la pachanga de fondo en los menús. */
    lateinit var session: GameSession
        private set
    lateinit var career: CareerProgress
        private set
    lateinit var menu: MenuScreen
        private set
    lateinit var controls: TouchControls
        private set
    private lateinit var world: WorldRenderer
    private lateinit var ui: UiCanvas
    private lateinit var hud: StreetHud
    private lateinit var audio: StreetAudio
    private val uiInput = UiInput()
    private val move = Vector2()

    private var mode = Mode.MENU
    private var theme = CourtTheme.PARK
    private var stage = -1
    private var target = 11
    private var quickCourt = 0
    private var overTime = 0f

    /** Cortinilla: 1 = pantalla cubierta. */
    private var veil = 1f

    override fun create() {
        career = CareerProgress(Gdx.app.getPreferences(CareerProgress.STORE))
        theme = CareerStage.ALL[career.next].theme
        session = streetBall()
        ui = UiCanvas()
        menu = MenuScreen(ui, uiInput, career)
        controls = TouchControls(session, ::pauseMatch)
        world = WorldRenderer()
        hud = StreetHud(ui)
        audio = StreetAudio()
        world.request(theme)
        quickCourt = seed().mod(CourtTheme.ALL.size)
        Gdx.input.inputProcessor = uiInput
    }

    /** Una sola referencia para todos los cuadros. */
    private val feet: (Int) -> Vector3 = { world.position(it) }

    private fun seed() = System.nanoTime().toInt() or 1

    /** Dos jugadores botando y tirando sin fin detrás de los menús. */
    private fun streetBall() = GameSession(MatchConfig(target = 999, teamSize = 1, userControlled = false, seed = seed()))

    override fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        Gdx.gl.glViewport(0, 0, width, height)
        ui.resize(width, height)
        controls.resize(width, height)
        world.resize(width, height)
    }

    override fun render() {
        val dt = min(Gdx.graphics.deltaTime, Court.MAX_FRAME_TIME)
        val loading = world.loading(session)
        veil = MathUtils.clamp(veil + (if (loading) 6f else -3f) * dt, 0f, 1f)
        if (loading) veil = 1f
        if (!loading) advance(dt)
        // En pausa la imagen se congela entera: ni la grada ni la respiración siguen por detrás del menú.
        world.render(if (mode == Mode.PAUSED) 0f else dt, session, orbiting = mode == Mode.MENU)
        if (loading || mode == Mode.PAUSED) audio.hush() else audio.update(dt, world.cues, if (mode == Mode.PLAY) 1f else 0.30f, world.excitement)

        ui.begin()
        when (mode) {
            Mode.MENU -> menu.render(dt, this)
            Mode.PLAY -> hud.render(session, controls, theme.rivalMain, world.view.camera, feet)
            Mode.PAUSED, Mode.RESULT -> {
                hud.score(session, theme.rivalMain)
                menu.render(dt, this)
            }
        }
        if (veil > 0f) menu.loading(if (mode == Mode.MENU) "STREET HOOPS 3v3" else theme.name.uppercase(), veil)
        ui.end()
    }

    private fun advance(dt: Float) {
        if (mode == Mode.PAUSED) return
        if (mode == Mode.PLAY) {
            session.controlled?.let {
                world.view.toWorld(controls.stick, move)
                it.input.moveX = move.x
                it.input.moveZ = move.y
                controls.apply(it)
            }
        }
        session.update(dt)
        if (mode == Mode.PLAY && session.match.phase == Phase.OVER) {
            overTime += dt
            if (overTime > 1.6f) finish()
        }
    }

    // ---------------------------------------------------------------- transiciones

    private fun startMatch(config: MatchConfig, court: CourtTheme) {
        theme = court
        world.request(court)
        controls.releaseAll()
        session = GameSession(config)
        controls.session = session
        overTime = 0f
        mode = Mode.PLAY
        Gdx.input.inputProcessor = controls
    }

    override fun onQuickMatch(target: Int) {
        this.target = target
        stage = -1
        quickCourt = (quickCourt + 1) % CourtTheme.ALL.size
        startQuick()
    }

    private fun startQuick() = startMatch(
        MatchConfig(
            target = target, hero = Attributes(5, 5, 5, 5), mates = Attributes(4, 4, 4, 4), rivals = Attributes(4, 4, 4, 4),
            rivalSkill = AiSkill(), seed = seed()
        ),
        CourtTheme.ALL[quickCourt]
    )

    override fun onCareerMatch(stage: Int) {
        this.stage = stage
        val item = CareerStage.ALL[stage]
        // Los compañeros crecen con el campeonato, siempre un paso por detrás del rival.
        val mates = 2 + stage
        startMatch(
            MatchConfig(
                target = item.target, hero = career.attributes(), mates = Attributes(mates, mates, mates, mates),
                rivals = item.rivals, rivalSkill = item.skill, seed = seed()
            ),
            item.theme
        )
    }

    private fun finish() {
        val won = session.match.winner == 0
        val champion = career.champion
        val reward = if (won && stage >= 0) career.win(stage) else 0
        mode = Mode.RESULT
        controls.releaseAll()
        Gdx.input.inputProcessor = uiInput
        menu.showResult(
            MatchResult(session.match.score[0], session.match.score[1], won, stage, reward, career.champion && !champion)
        )
    }

    private fun pauseMatch() {
        if (mode != Mode.PLAY || session.match.phase == Phase.OVER) return
        mode = Mode.PAUSED
        controls.releaseAll()
        Gdx.input.inputProcessor = uiInput
        menu.open(MenuScreen.Page.PAUSE)
    }

    override fun onResume() {
        mode = Mode.PLAY
        controls.releaseAll()
        Gdx.input.inputProcessor = controls
    }

    override fun onRematch() = if (stage >= 0) onCareerMatch(stage) else startQuick()

    override fun onQuit() {
        mode = Mode.MENU
        overTime = 0f
        controls.releaseAll()
        session = streetBall()
        controls.session = session
        Gdx.input.inputProcessor = uiInput
        menu.open(if (stage >= 0) MenuScreen.Page.CAREER else MenuScreen.Page.MAIN)
    }

    override fun onExit() = Gdx.app.exit()

    override fun pause() {
        controls.releaseAll()
        pauseMatch()
        audio.hush()
    }

    override fun resume() = world.revive()

    override fun dispose() {
        world.dispose()
        ui.dispose()
        audio.dispose()
    }
}
