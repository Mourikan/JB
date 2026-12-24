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

    fun render(camera: Camera, theme: CourtTheme) {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(false)
        shader.bind()
        shader.setUniformMatrix("u_invProjView", camera.invProjectionView)
        shader.setUniformf("u_horizon", theme.horizon.r, theme.horizon.g, theme.horizon.b)
        shader.setUniformf("u_middle", theme.middle.r, theme.middle.g, theme.middle.b)
        shader.setUniformf("u_zenith", theme.zenith.r, theme.zenith.g, theme.zenith.b)
        shader.setUniformf("u_stars", theme.stars)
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
uniform vec3 u_middle;
uniform vec3 u_zenith;
uniform float u_stars;
out vec4 fragColor;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
    vec3 ray = normalize(v_ray);
    float h = clamp(ray.y / 0.62, 0.0, 1.0);
    vec3 color = mix(u_horizon, u_middle, smoothstep(0.0, 0.34, h));
    color = mix(color, u_zenith, smoothstep(0.26, 1.0, h));

    // Astro bajo en tres discos planos: sol de tarde, luna de noche.
    float d = distance(ray, normalize(vec3(-0.42, 0.20 + 0.10 * u_stars, -1.0)));
    vec3 disc = mix(vec3(1.0, 0.90, 0.66), vec3(0.93, 0.94, 1.0), step(0.9, u_stars));
    color = mix(color, disc, 0.16 * (1.0 - smoothstep(0.200, 0.206, d)));
    color = mix(color, disc, 0.22 * (1.0 - smoothstep(0.140, 0.145, d)));
    color = mix(color, disc, 0.95 * (1.0 - smoothstep(0.082, 0.086, d)));

    // Nubes alargadas de borde recto.
    float along = atan(ray.x, -ray.z) * 3.2;
    float cloud = sin(along * 1.7 + 0.6) + 0.6 * sin(along * 3.9 + 2.0);
    float band = (1.0 - smoothstep(0.012, 0.016, abs(ray.y - 0.17 - 0.012 * cloud))) * step(0.35, cloud);
    band += (1.0 - smoothstep(0.008, 0.011, abs(ray.y - 0.27 - 0.010 * sin(along * 2.3)))) * step(0.55, sin(along * 1.3 + 4.0));
    color = mix(color, mix(u_horizon, vec3(1.0), 0.25), 0.40 * min(band, 1.0));

    vec2 cell = floor(vec2(atan(ray.x, -ray.z) * 90.0, ray.y * 110.0));
    vec2 inner = fract(vec2(atan(ray.x, -ray.z) * 90.0, ray.y * 110.0)) - 0.5;
    float star = step(0.985, hash(cell)) * (1.0 - smoothstep(0.10, 0.28, length(inner)));
    color += vec3(0.9, 0.92, 1.0) * star * u_stars * smoothstep(0.12, 0.40, ray.y);

    // Tramado para evitar bandas en pantallas de 8 bits.
    float noise = hash(gl_FragCoord.xy);
    fragColor = vec4(color + (noise - 0.5) / 255.0, 1.0);
}
"""
    }
}
