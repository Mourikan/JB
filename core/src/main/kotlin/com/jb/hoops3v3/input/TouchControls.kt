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
 * Joystick flotante a la izquierda y botones en arco a la derecha: TIRO/SALTO, FINTA/ROBO, CUERPO/MARCA y PASE/CAMBIO,
 * más TABLERO cuando hay carril. Coordenadas virtuales con y hacia arriba.
 */
class TouchControls(var session: GameSession, private val onPause: () -> Unit) : InputAdapter() {
    var width = 1280f
        private set
    private var pixelsToVirtual = 1f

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
    private var primaryDownNanos = 0L

    val stickActive: Boolean get() = stickPointer != NONE
    val primaryPressed: Boolean get() = primaryPointer != NONE
    val secondaryPressed: Boolean get() = secondaryPointer != NONE
    val bodyPressed: Boolean get() = bodyPointer != NONE

    val passPressed: Boolean get() = passPointer != NONE

    fun resize(pixelWidth: Int, pixelHeight: Int) {
        pixelsToVirtual = HEIGHT / pixelHeight
        width = pixelWidth * pixelsToVirtual
        val edge = width - Gdx.graphics.safeInsetRight * pixelsToVirtual
        // Arco alrededor del pulgar derecho apoyado en la esquina.
        primaryCenter.set(edge - 135f, 140f)
        secondaryCenter.set(edge - 312f, 106f)
        passCenter.set(edge - 276f, 252f)
        bodyCenter.set(edge - 118f, 312f)
        boardCenter.set(edge - 424f, 206f)
        pauseCenter.set(edge - 56f, HEIGHT - 50f)
        releaseAll()
    }

    /** Suelta todo sin disparar (pausa, cambio de superficie). */
    fun releaseAll() {
        stickPointer = NONE
        primaryPointer = NONE
        secondaryPointer = NONE
        bodyPointer = NONE
        passPointer = NONE
        stick.setZero()
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (session.match.phase == Phase.OVER) return true
        val x = screenX * pixelsToVirtual
        val y = HEIGHT - screenY * pixelsToVirtual
        if (pauseCenter.dst(x, y) < PAUSE_RADIUS * 1.4f) {
            onPause()
            return true
        }
        val me = session.controlled ?: return true
        if (x < width * 0.5f) {
            if (stickPointer == NONE) {
                stickPointer = pointer
                stickOrigin.set(x, y)
                stickKnob.set(x, y)
                stick.setZero()
            }
            return true
        }
        if (session.aerial.canLob(me) && boardCenter.dst(x, y) < SECONDARY_RADIUS * TOUCH_SLOP) {
            session.pressLob(me)
            return true
        }
        // Gana el botón más cercano en proporción a su radio.
        val p = primaryCenter.dst(x, y) / PRIMARY_RADIUS
        val s = secondaryCenter.dst(x, y) / SECONDARY_RADIUS
        val b = bodyCenter.dst(x, y) / SECONDARY_RADIUS
        val k = passCenter.dst(x, y) / SECONDARY_RADIUS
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
        if (pointer != stickPointer) return true
        stickKnob.set(screenX * pixelsToVirtual, HEIGHT - screenY * pixelsToVirtual)
        stick.set(stickKnob).sub(stickOrigin)
        val length = stick.len()
        if (length > STICK_RADIUS) {
            // El origen sigue al dedo para que invertir la dirección sea inmediato.
            stickOrigin.set(stickKnob).mulAdd(stick, -STICK_RADIUS / length)
        }
        val magnitude = min(length / STICK_RADIUS, 1f)
        if (magnitude < DEAD_ZONE) {
            stick.setZero()
        } else {
            stick.scl((magnitude - DEAD_ZONE) / (1f - DEAD_ZONE) / length)
        }
        return true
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
        }
    }

    companion object {
        const val HEIGHT = 720f
        const val STICK_RADIUS = 95f
        const val PRIMARY_RADIUS = 84f
        const val SECONDARY_RADIUS = 62f
        const val PAUSE_RADIUS = 27f
        private const val TOUCH_SLOP = 1.25f
        private const val DEAD_ZONE = 0.12f
        private const val NONE = -1
    }
}
