package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20
import com.badlogic.gdx.utils.Disposable

/**
 * Triángulos sueltos de color para todo lo translúcido del mundo. Usa alfa premultiplicado: las capas normales y las
 * luminosas caben en la misma llamada de dibujo.
 */
class GlazeBatch : Disposable {
    private val renderer = ImmediateModeRenderer20(CAPACITY, false, true, 0)
    private var count = 0

    /** Lo que se dibuja a continuación suma luz en lugar de tapar. */
    var luminous = false

    fun begin(camera: Camera, depth: Boolean) {
        val gl = Gdx.gl
        if (depth) gl.glEnable(GL20.GL_DEPTH_TEST) else gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDepthFunc(GL20.GL_LEQUAL)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_BLEND)
        gl.glBlendFunc(GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA)
        gl.glDepthMask(false)
        count = 0
        luminous = false
        renderer.begin(camera.combined, GL20.GL_TRIANGLES)
    }

    fun vertex(x: Float, y: Float, z: Float, color: Color) {
        // Un triángulo que no cabe entero se descarta: nunca se escribe fuera del búfer.
        if (count - count % 3 + 3 > CAPACITY) return
        count++
        val a = color.a
        renderer.color(color.r * a, color.g * a, color.b * a, if (luminous) 0f else a)
        renderer.vertex(x, y, z)
    }

    fun end() {
        renderer.end()
        val gl = Gdx.gl
        gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        gl.glDisable(GL20.GL_BLEND)
        gl.glDepthMask(true)
    }

    override fun dispose() = renderer.dispose()

    private companion object {
        const val CAPACITY = 6000
    }
}
