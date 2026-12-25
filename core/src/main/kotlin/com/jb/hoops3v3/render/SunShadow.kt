package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.GLFrameBuffer
import net.mgsx.gltf.scene3d.lights.DirectionalShadowLight

/**
 * Sol con mapa de sombras que sobrevive a la pérdida del contexto GL. En libGDX 1.14.2,
 * GLFrameBuffer.invalidateAllFrameBuffers() no termina nunca: cada build() vuelve a apuntar el framebuffer en la misma
 * lista que se está recorriendo. Por eso este no queda en esa lista y se rehace desde [revive].
 */
class SunShadow(private val size: Int, span: Float, far: Float) : DirectionalShadowLight(size, size, span, span, 1f, far) {
    /** Devuelve verdadero si el contexto era nuevo: los identificadores anteriores ya no valen y no hay que borrarlos. */
    fun revive(): Boolean {
        if (Gdx.gl.glIsFramebuffer(fbo.framebufferHandle)) return false
        fbo = createFrameBuffer(size, size)
        return true
    }

    override fun createFrameBuffer(width: Int, height: Int): FrameBuffer =
        super.createFrameBuffer(width, height).also { GLFrameBuffer.clearAllFrameBuffers(Gdx.app) }
}
