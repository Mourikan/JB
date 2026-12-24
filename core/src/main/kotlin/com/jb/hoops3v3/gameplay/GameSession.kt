package com.jb.hoops3v3.gameplay

import com.jb.hoops3v3.physics.Court
import com.jb.hoops3v3.physics.PhysicsWorld
import com.jb.hoops3v3.physics.ScoreDetector
import kotlin.math.max
import kotlin.math.min

/** Simulación completa a paso fijo de 240 Hz. No depende de render ni de entrada táctil. */
class GameSession {
    val world = PhysicsWorld()
    val player = Player()
    val handler = BallHandler(world, player)
    val score = ScoreDetector()
    private val solver = ShotSolver()

    /** Entrada continua: dirección en el mundo, magnitud 0..1. */
    var moveX = 0f
    var moveZ = 0f

    /** Fracción entre los dos últimos sub-pasos, para interpolar el render. */
    var alpha = 0f
        private set
    private var accumulator = 0f

    /** Tiempo de pulsación comunicado al soltar; negativo mientras el dedo sigue abajo. */
    private var holdTime = -1f

    /** Progreso del salto de tiro 0..1 (0.5 = ápice). Se congela al soltar. */
    var meter = 0f
        private set
    var takeoffX = 0f
        private set
    var takeoffZ = 0f
        private set

    /** Error de timing del último tiro en segundos y su limpieza. */
    var lastTiming = 0f
        private set
    var lastCleanliness = 0f
        private set
    var timeSinceRelease = 1e3f
        private set
    var timeSinceScore = 1e3f
        private set
    var lastPoints = 0
        private set
    var attempts = 0
        private set

    val charging: Boolean get() = handler.state == BallState.SHOT
    val distanceToHoop: Float get() = Court.distanceToHoop(player.pos.x, player.pos.z)

    fun update(frameTime: Float) {
        accumulator += min(max(frameTime, 0f), Court.MAX_FRAME_TIME)
        while (accumulator >= Court.DT) {
            step(Court.DT)
            accumulator -= Court.DT
        }
        alpha = accumulator / Court.DT
    }

    fun pressShoot() {
        if (!player.grounded) return
        if (handler.hasBall) {
            handler.beginShot()
            takeoffX = player.pos.x
            takeoffZ = player.pos.z
            holdTime = -1f
            meter = 0f
        }
        player.jump()
    }

    /** [held]: duración real de la pulsación medida con los timestamps táctiles. */
    fun releaseShoot(held: Float) {
        if (charging && holdTime < 0f) holdTime = max(held, 0f)
    }

    fun resetBall() {
        holdTime = -1f
        score.cancel()
        handler.giveToPlayer()
    }

    fun step(dt: Float) {
        val ball = world.ball
        ball.prevPos.set(ball.pos)
        timeSinceRelease += dt
        timeSinceScore += dt

        player.step(
            dt, moveX, moveZ,
            faceHoop = charging || !player.grounded,
            dribbling = handler.hasBall
        )
        handler.step(dt)
        if (charging) stepShot()
        world.step(dt, handler.ballFree)

        if (handler.state == BallState.LOOSE) {
            val points = score.step(ball.prevPos, ball.pos)
            if (points > 0) {
                lastPoints = points
                timeSinceScore = 0f
            }
        }
    }

    private fun stepShot() {
        if (player.grounded) {
            handler.cancelShot()
            holdTime = -1f
            return
        }
        meter = min(player.airTime / Player.FLIGHT_TIME, 1f)
        // El balón no puede salir antes de completar el agarre; el timing se juzga con el dedo.
        if (holdTime < 0f || player.airTime < max(holdTime, BallHandler.GATHER_TIME)) return

        lastTiming = holdTime - Player.APEX_TIME
        meter = min(holdTime / Player.FLIGHT_TIME, 1f)
        solver.launch(world.ball, player.vel, lastTiming)
        lastCleanliness = solver.cleanliness
        handler.release()
        score.beginShot(Court.distanceToHoop(takeoffX, takeoffZ))
        holdTime = -1f
        timeSinceRelease = 0f
        attempts++
    }
}
