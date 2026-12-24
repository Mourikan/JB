package com.jb.hoops3v3.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter

/** Toques de los menús en coordenadas virtuales: un control se activa si el dedo baja y sube dentro de él. */
class UiInput : InputAdapter() {
    private var downX = 0f
    private var downY = 0f
    private var x = 0f
    private var y = 0f
    private var pressed = false
    private var released = false

    /** Tecla Atrás pulsada desde el último cuadro. */
    var back = false
        private set

    private fun toVirtual(pixel: Int) = pixel * UiCanvas.HEIGHT / Gdx.graphics.height

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (pointer != 0) return true
        downX = toVirtual(screenX)
        downY = UiCanvas.HEIGHT - toVirtual(screenY)
        x = downX
        y = downY
        pressed = true
        released = false
        return true
    }

    override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
        if (pointer != 0) return true
        x = toVirtual(screenX)
        y = UiCanvas.HEIGHT - toVirtual(screenY)
        return true
    }

    override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (pointer != 0 || !pressed) return true
        x = toVirtual(screenX)
        y = UiCanvas.HEIGHT - toVirtual(screenY)
        pressed = false
        released = true
        return true
    }

    override fun touchCancelled(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        pressed = false
        released = false
        return true
    }

    override fun keyDown(keycode: Int): Boolean {
        if (keycode != Input.Keys.BACK && keycode != Input.Keys.ESCAPE) return false
        back = true
        return true
    }

    fun held(left: Float, bottom: Float, w: Float, h: Float) =
        pressed && inside(downX, downY, left, bottom, w, h) && inside(x, y, left, bottom, w, h)

    fun clicked(left: Float, bottom: Float, w: Float, h: Float): Boolean {
        if (!released || !inside(downX, downY, left, bottom, w, h) || !inside(x, y, left, bottom, w, h)) return false
        released = false
        return true
    }

    private fun inside(px: Float, py: Float, left: Float, bottom: Float, w: Float, h: Float) =
        px >= left && px <= left + w && py >= bottom && py <= bottom + h

    /** Al terminar el cuadro: lo que nadie recogió se descarta. */
    fun endFrame() {
        released = false
        back = false
    }

    fun clear() {
        pressed = false
        endFrame()
    }
}
