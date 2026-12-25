package com.jb.hoops3v3.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.math.Vector2
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.min

/**
 * Joystick flotante en la mitad izquierda y botones en arco alrededor del pulgar derecho. Con balón: TIRO, FINTA, PASE,
 * TABLERO y CUERPO; sin él: SALTO/FALTA, ROBO, CAMBIO y MARCA. Los tamaños siguen la densidad física de la pantalla.
 * Coordenadas virtuales con y hacia arriba.
 */
class TouchControls(var session: GameSession, private val onPause: () -> Unit) : InputAdapter() {
    var width = 1280f
        private set
    private var pixelsToVirtual = 1f

    /** Escala física de los controles: 1 en un móvil corriente, menos en una tableta. */
    var size = 1f
        private set
    val stickRadius: Float get() = STICK_RADIUS * size
    val primaryRadius: Float get() = PRIMARY_RADIUS * size
    val secondaryRadius: Float get() = SECONDARY_RADIUS * size
    val pauseRadius: Float get() = PAUSE_RADIUS * size

    /** Posición del joystick en reposo. */
    val stickHome = Vector2()

    val stickOrigin = Vector2()
    val stickKnob = Vector2()

    /** Vector del joystick: x derecha, y adelante, magnitud 0..1. */
    val stick = Vector2()

    val primaryCenter = Vector2()
    val secondaryCenter = Vector2()
    val bodyCenter = Vector2()
    val boardCenter = Vector2()
    val passCenter = Vector2()
    val pauseCenter = Vector2()

    private var stickPointer = NONE
    private var primaryPointer = NONE
    private var secondaryPointer = NONE
    private var bodyPointer = NONE
    private var passPointer = NONE
    private var boardPointer = NONE
    private var primaryDownNanos = 0L

    val stickActive: Boolean get() = stickPointer != NONE
    val primaryPressed: Boolean get() = primaryPointer != NONE
    val secondaryPressed: Boolean get() = secondaryPointer != NONE
    val bodyPressed: Boolean get() = bodyPointer != NONE

    val passPressed: Boolean get() = passPointer != NONE
    val boardPressed: Boolean get() = boardPointer != NONE

    fun resize(pixelWidth: Int, pixelHeight: Int) {
        pixelsToVirtual = HEIGHT / pixelHeight
        width = pixelWidth * pixelsToVirtual
        // Unidades virtuales que ocupa un dp; el diseño está pensado para un móvil de 411 dp de alto.
        val dp = Gdx.graphics.density * pixelsToVirtual
        size = (if (dp > 0f) dp / DESIGN_DP else 1f).coerceIn(0.60f, 1.12f)
        val edge = width - Gdx.graphics.safeInsetRight * pixelsToVirtual
        stickHome.set(Gdx.graphics.safeInsetLeft * pixelsToVirtual + 178f * size, 172f * size)
        // Arco alrededor del pulgar derecho apoyado en la esquina.
        fun place(at: Vector2, fromEdge: Float, up: Float) = at.set(edge - fromEdge * size, up * size)
        place(primaryCenter, 132f, 132f)
        place(secondaryCenter, 324f, 96f)
        place(passCenter, 298f, 250f)
        place(bodyCenter, 116f, 318f)
        place(boardCenter, 462f, 180f)
        pauseCenter.set(edge - 60f * size, HEIGHT - 52f * size)
        releaseAll()
    }

    /** Suelta todo sin disparar (pausa, cambio de superficie). */
    fun releaseAll() {
        stickPointer = NONE
        primaryPointer = NONE
        secondaryPointer = NONE
        bodyPointer = NONE
        passPointer = NONE
        boardPointer = NONE
        stick.setZero()
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (session.match.phase == Phase.OVER) return true
        val x = screenX * pixelsToVirtual
        val y = HEIGHT - screenY * pixelsToVirtual
        if (pauseCenter.dst(x, y) < pauseRadius * 1.6f) {
            onPause()
            return true
        }
        val me = session.controlled ?: return true
        if (x < width * 0.5f) {
            if (stickPointer == NONE) {
                stickPointer = pointer
                // Sobre el joystick en reposo la dirección cuenta desde el primer toque; fuera, el origen va al dedo.
                if (stickHome.dst(x, y) < stickRadius * 1.25f) stickOrigin.set(stickHome) else stickOrigin.set(x, y)
                steer(x, y)
            }
            return true
        }
        val lob = session.hasBall(me)
        if (lob && boardCenter.dst(x, y) < secondaryRadius * TOUCH_SLOP) {
            boardPointer = pointer
            if (session.aerial.canLob(me)) session.pressLob(me)
            return true
        }
        // Gana el botón más cercano en proporción a su radio.
        val p = primaryCenter.dst(x, y) / primaryRadius
        val s = secondaryCenter.dst(x, y) / secondaryRadius
        val b = bodyCenter.dst(x, y) / secondaryRadius
        val k = passCenter.dst(x, y) / secondaryRadius
        val nearest = min(min(p, k), min(s, b))
        if (nearest > TOUCH_SLOP) return true
        if (nearest == p) {
            if (primaryPointer == NONE) {
                primaryPointer = pointer
                primaryDownNanos = Gdx.input.currentEventTime
                session.pressPrimary(me)
            }
        } else if (nearest == s) {
            if (secondaryPointer == NONE) {
                secondaryPointer = pointer
                session.pressSecondary(me)
            }
        } else if (nearest == k) {
            if (passPointer == NONE) {
                passPointer = pointer
                pass(me)
            }
        } else if (bodyPointer == NONE) {
            bodyPointer = pointer
        }
        return true
    }

    /** PASE con balón, PIDE si lo tiene un compañero, CAMBIO de jugador en defensa. */
    private fun pass(me: Player) {
        val owner = session.handler.owner
        when {
            owner === me -> session.pressPass(me)
            owner != null && owner.team == me.team -> session.passTo(owner, me)
            else -> session.switchPlayer()
        }
    }

    override fun keyDown(keycode: Int): Boolean {
        if (keycode != Input.Keys.BACK && keycode != Input.Keys.ESCAPE) return false
        onPause()
        return true
    }

    override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
        if (pointer == stickPointer) steer(screenX * pixelsToVirtual, HEIGHT - screenY * pixelsToVirtual)
        return true
    }

    private fun steer(x: Float, y: Float) {
        val reach = stickRadius
        stickKnob.set(x, y)
        stick.set(stickKnob).sub(stickOrigin)
        val length = stick.len()
        if (length < reach * DEAD_ZONE) {
            stick.setZero()
            return
        }
        // El origen sigue al dedo para que invertir la dirección sea inmediato.
        if (length > reach) stickOrigin.set(stickKnob).mulAdd(stick, -reach / length)
        // A dos tercios del recorrido ya se corre a tope.
        val power = min((length / reach - DEAD_ZONE) / (FULL_SPEED - DEAD_ZONE), 1f)
        stick.scl(power / length)
    }

    override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (pointer == primaryPointer) {
            session.controlled?.let { session.releasePrimary(it, (Gdx.input.currentEventTime - primaryDownNanos) * 1e-9f) }
        }
        lift(pointer)
        return true
    }

    override fun touchCancelled(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        lift(pointer)
        return true
    }

    private fun lift(pointer: Int) {
        when (pointer) {
            stickPointer -> {
                stickPointer = NONE
                stick.setZero()
            }
            primaryPointer -> primaryPointer = NONE
            secondaryPointer -> secondaryPointer = NONE
            bodyPointer -> bodyPointer = NONE
            passPointer -> passPointer = NONE
            boardPointer -> boardPointer = NONE
        }
    }

    companion object {
        const val HEIGHT = 720f
        private const val STICK_RADIUS = 98f
        private const val PRIMARY_RADIUS = 84f
        private const val SECONDARY_RADIUS = 62f
        private const val PAUSE_RADIUS = 30f
        private const val TOUCH_SLOP = 1.25f
        private const val DEAD_ZONE = 0.05f
        private const val FULL_SPEED = 0.68f
        private const val DESIGN_DP = 720f / 411f
        private const val NONE = -1
    }
}
