package com.jb.hoops3v3.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.math.Vector2
import com.jb.hoops3v3.gameplay.GameSession
import kotlin.math.min

/** Joystick flotante a la izquierda y botones TIRO / RESET a la derecha. Coordenadas virtuales con y hacia arriba. */
class TouchControls(private val session: GameSession) : InputAdapter() {
    var width = 1280f
        private set
    private var pixelsToVirtual = 1f
    private var insetRight = 0f

    val stickOrigin = Vector2()
    val stickKnob = Vector2()

    /** Vector del joystick: x derecha, y adelante, magnitud 0..1. */
    val stick = Vector2()

    val shootCenter = Vector2()
    val resetCenter = Vector2()

    private var stickPointer = NONE
    private var shootPointer = NONE
    private var resetPointer = NONE
    private var shootDownNanos = 0L

    val stickActive: Boolean get() = stickPointer != NONE
    val shootPressed: Boolean get() = shootPointer != NONE
    val resetPressed: Boolean get() = resetPointer != NONE

    fun resize(pixelWidth: Int, pixelHeight: Int) {
        pixelsToVirtual = HEIGHT / pixelHeight
        width = pixelWidth * pixelsToVirtual
        insetRight = Gdx.graphics.safeInsetRight * pixelsToVirtual
        shootCenter.set(width - insetRight - 150f, 155f)
        resetCenter.set(width - insetRight - 315f, 95f)
        releaseAll()
    }

    /** Suelta todo sin disparar (pausa, cambio de superficie). */
    fun releaseAll() {
        stickPointer = NONE
        shootPointer = NONE
        resetPointer = NONE
        stick.setZero()
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        val x = screenX * pixelsToVirtual
        val y = HEIGHT - screenY * pixelsToVirtual
        if (x < width * 0.5f) {
            if (stickPointer == NONE) {
                stickPointer = pointer
                stickOrigin.set(x, y)
                stickKnob.set(x, y)
                stick.setZero()
            }
        } else if (resetPointer == NONE && resetCenter.dst(x, y) < RESET_RADIUS * TOUCH_SLOP) {
            resetPointer = pointer
            session.resetBall()
        } else if (shootPointer == NONE && shootCenter.dst(x, y) < SHOOT_RADIUS * TOUCH_SLOP) {
            shootPointer = pointer
            shootDownNanos = Gdx.input.currentEventTime
            session.pressShoot()
        }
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
        when (pointer) {
            stickPointer -> {
                stickPointer = NONE
                stick.setZero()
            }
            shootPointer -> {
                shootPointer = NONE
                session.releaseShoot((Gdx.input.currentEventTime - shootDownNanos) * 1e-9f)
            }
            resetPointer -> resetPointer = NONE
        }
        return true
    }

    override fun touchCancelled(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        when (pointer) {
            stickPointer -> {
                stickPointer = NONE
                stick.setZero()
            }
            shootPointer -> shootPointer = NONE
            resetPointer -> resetPointer = NONE
        }
        return true
    }

    companion object {
        const val HEIGHT = 720f
        const val STICK_RADIUS = 95f
        const val SHOOT_RADIUS = 88f
        const val RESET_RADIUS = 48f
        private const val TOUCH_SLOP = 1.2f
        private const val DEAD_ZONE = 0.12f
        private const val NONE = -1
    }
}
