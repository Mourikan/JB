package com.jb.hoops3v3

import com.badlogic.gdx.ApplicationListener
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputProcessor
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Align
import java.util.Collections

/** Envuelve el juego: cualquier excepción se convierte en una pantalla roja con la traza en lugar de cerrar la aplicación. */
class CrashGuard(private val game: ApplicationListener) : ApplicationListener {
    /** Primer error capturado, si lo hubo. */
    var failure: Throwable? = null
        private set
    private var batch: SpriteBatch? = null
    private var font: BitmapFont? = null
    private var textBroken = false
    private var copied = false
    private val projection = Matrix4()

    override fun create() = guarded { game.create() }
    override fun resize(width: Int, height: Int) = guarded { game.resize(width, height) }
    override fun pause() = guarded { game.pause() }
    override fun resume() = guarded { game.resume() }

    override fun render() {
        guarded { game.render() }
        failure?.let { paint(it) }
    }

    override fun dispose() {
        try {
            game.dispose()
        } catch (t: Throwable) {
            Gdx.app.error(TAG, "Cierre", t)
        }
        batch?.dispose()
        font?.dispose()
    }

    private fun guarded(action: () -> Unit) {
        if (failure != null) return
        try {
            action()
            // Los toques llegan fuera de render(): su receptor también queda protegido.
            val input = Gdx.input.inputProcessor
            if (input != null && input !is GuardedInput) Gdx.input.inputProcessor = GuardedInput(input)
        } catch (t: Throwable) {
            fail(t)
        }
    }

    private fun fail(t: Throwable) {
        failure = t
        Gdx.app.error(TAG, "Error no controlado", t)
        // Un toque en la pantalla roja copia la traza entera, sin líneas perdidas.
        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                copy(t)
                return true
            }
        }
    }

    private fun copy(t: Throwable) {
        try {
            Gdx.app.clipboard.contents = t.stackTraceToString()
            copied = true
        } catch (denied: Throwable) {
            Gdx.app.error(TAG, "Portapapeles no disponible", denied)
        }
    }

    private fun paint(t: Throwable) {
        val gl = Gdx.gl
        gl.glBindFramebuffer(GL20.GL_FRAMEBUFFER, 0)
        gl.glDisable(GL20.GL_SCISSOR_TEST)
        gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glDepthMask(true)
        gl.glColorMask(true, true, true, true)
        gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        gl.glClearColor(0.59f, 0.05f, 0.10f, 1f)
        gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        if (textBroken) return
        try {
            val f = font ?: BitmapFont().also { font = it }
            val b = batch ?: SpriteBatch(200).also { batch = it }
            val w = Gdx.graphics.width.toFloat()
            val h = Gdx.graphics.height.toFloat()
            val margin = h * 0.04f
            f.data.setScale((h / 720f * 1.05f).coerceAtLeast(0.8f))
            b.projectionMatrix = projection.setToOrtho2D(0f, 0f, w, h)
            b.begin()
            f.draw(b, "STREET HOOPS 3v3 - ${if (copied) "traza copiada" else "toca para copiar la traza"}\n${t.stackTraceToString().replace("\t", "    ")}", margin, h - margin, w - 2f * margin, Align.left, true)
            b.end()
        } catch (broken: Throwable) {
            textBroken = true
            Gdx.app.error(TAG, "Sin texto en la pantalla de error", broken)
        }
    }

    private inner class GuardedInput(private val target: InputProcessor) : InputProcessor {
        private inline fun safe(action: () -> Boolean): Boolean = try {
            action()
        } catch (t: Throwable) {
            fail(t)
            true
        }

        override fun keyDown(keycode: Int) = safe { target.keyDown(keycode) }
        override fun keyUp(keycode: Int) = safe { target.keyUp(keycode) }
        override fun keyTyped(character: Char) = safe { target.keyTyped(character) }
        override fun touchDown(x: Int, y: Int, pointer: Int, button: Int) = safe { target.touchDown(x, y, pointer, button) }
        override fun touchUp(x: Int, y: Int, pointer: Int, button: Int) = safe { target.touchUp(x, y, pointer, button) }
        override fun touchCancelled(x: Int, y: Int, pointer: Int, button: Int) = safe { target.touchCancelled(x, y, pointer, button) }
        override fun touchDragged(x: Int, y: Int, pointer: Int) = safe { target.touchDragged(x, y, pointer) }
        override fun mouseMoved(x: Int, y: Int) = safe { target.mouseMoved(x, y) }
        override fun scrolled(amountX: Float, amountY: Float) = safe { target.scrolled(amountX, amountY) }
    }

    companion object {
        private const val TAG = "StreetHoops"

        /** Fallos superados con su plan B, por si hay que consultarlos. */
        val incidents: MutableList<String> = Collections.synchronizedList(ArrayList())

        /** Prueba [risky] y, si el dispositivo no lo admite, apunta el motivo y sigue con [safe]. */
        inline fun <T> shield(what: String, risky: () -> T, safe: () -> T): T = try {
            risky()
        } catch (t: Exception) {
            note(what, t)
            safe()
        }

        fun note(what: String, t: Throwable) {
            incidents.add("$what: ${t.message?.take(400)}")
            Gdx.app.error(TAG, "Plan B para $what", t)
        }
    }
}
