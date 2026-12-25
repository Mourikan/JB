package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.g3d.environment.DirectionalShadowLight
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.GLFrameBuffer

/**
 * Sol con mapa de sombras que sobrevive a la pérdida del contexto GL. En libGDX 1.14.2,
 * GLFrameBuffer.invalidateAllFrameBuffers() no termina nunca: cada build() vuelve a apuntar el framebuffer en la misma
 * lista que se está recorriendo. Por eso este no queda en esa lista y se rehace desde [revive].
 */
@Suppress("DEPRECATION")
class SunShadow(private val size: Int, span: Float, far: Float) : DirectionalShadowLight(size, size, span, span, 1f, far) {
    init {
        forget()
    }

    /** Los identificadores del contexto perdido ya no valen: se crea otro sin borrar el anterior. */
    fun revive() {
        if (Gdx.gl.glIsFramebuffer(fbo.framebufferHandle)) return
        fbo = FrameBuffer(Pixmap.Format.RGBA8888, size, size, true)
        forget()
    }

    private fun forget() = GLFrameBuffer.clearAllFrameBuffers(Gdx.app)
}
