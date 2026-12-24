package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.utils.Disposable

/** Gradiente de atardecer ligado a la dirección de vista (GLSL ES 3.00). */
class SkyRenderer : Disposable {
    private val shader = ShaderProgram(VERTEX, FRAGMENT).also {
        check(it.isCompiled) { "Shader del cielo: ${it.log}" }
    }
    private val quad = Mesh(true, 4, 0, VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, -1f, 1f, 0f, 1f, 1f, 0f))
    }

    fun render(camera: Camera) {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(false)
        shader.bind()
        shader.setUniformMatrix("u_invProjView", camera.invProjectionView)
        shader.setUniformf("u_horizon", Palette.HORIZON.r, Palette.HORIZON.g, Palette.HORIZON.b)
        shader.setUniformf("u_zenith", Palette.ZENITH.r, Palette.ZENITH.g, Palette.ZENITH.b)
        quad.render(shader, GL20.GL_TRIANGLE_STRIP)
        Gdx.gl.glDepthMask(true)
    }

    override fun dispose() {
        quad.dispose()
        shader.dispose()
    }

    private companion object {
        const val VERTEX = """#version 300 es
in vec3 a_position;
uniform mat4 u_invProjView;
out vec3 v_ray;
void main() {
    vec4 near = u_invProjView * vec4(a_position.xy, -1.0, 1.0);
    vec4 far = u_invProjView * vec4(a_position.xy, 1.0, 1.0);
    v_ray = far.xyz / far.w - near.xyz / near.w;
    gl_Position = vec4(a_position.xy, 0.0, 1.0);
}
"""
        const val FRAGMENT = """#version 300 es
precision highp float;
in vec3 v_ray;
uniform vec3 u_horizon;
uniform vec3 u_zenith;
out vec4 fragColor;
void main() {
    float h = clamp(normalize(v_ray).y / 0.38, 0.0, 1.0);
    vec3 color = mix(u_horizon, u_zenith, smoothstep(0.0, 1.0, pow(h, 0.8)));
    // Tramado para evitar bandas en pantallas de 8 bits.
    float noise = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    fragColor = vec4(color + (noise - 0.5) / 255.0, 1.0);
}
"""
    }
}
