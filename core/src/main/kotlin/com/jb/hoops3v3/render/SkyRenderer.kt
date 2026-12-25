package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.utils.Disposable

/** Gradiente de atardecer ligado a la dirección de vista (GLSL ES 1.00). Si el shader no compila queda un fondo liso. */
class SkyRenderer : Disposable {
    private val shader = ShaderProgram(VERTEX, FRAGMENT).takeIfCompiled("cielo")
    private var time = 0f
    private val quad = Mesh(true, 4, 0, VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, -1f, 1f, 0f, 1f, 1f, 0f))
    }

    fun render(dt: Float, camera: Camera, theme: CourtTheme) {
        val shader = shader
        if (shader == null) {
            Gdx.gl.glClearColor(theme.middle.r, theme.middle.g, theme.middle.b, 1f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
            return
        }
        time += dt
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
        shader.setUniformf("u_time", time % 4000f)
        shader.setUniformf("u_cloud", theme.lit.r, theme.lit.g, theme.lit.b)
        quad.render(shader, GL20.GL_TRIANGLE_STRIP)
        Gdx.gl.glDepthMask(true)
    }

    override fun dispose() {
        quad.dispose()
        shader?.dispose()
    }

    private companion object {
        const val VERTEX = """
attribute vec3 a_position;
uniform mat4 u_invProjView;
varying vec3 v_ray;
void main() {
    vec4 near = u_invProjView * vec4(a_position.xy, -1.0, 1.0);
    vec4 far = u_invProjView * vec4(a_position.xy, 1.0, 1.0);
    v_ray = far.xyz / far.w - near.xyz / near.w;
    gl_Position = vec4(a_position.xy, 0.0, 1.0);
}
"""
        const val FRAGMENT = """
#ifdef GL_ES
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
#endif
varying vec3 v_ray;
uniform vec3 u_horizon;
uniform vec3 u_middle;
uniform vec3 u_zenith;
uniform vec3 u_cloud;
uniform float u_stars;
uniform float u_time;

float hash(vec2 p) {
    p = fract(p * vec2(0.1031, 0.1030));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}

// Semiplano facetado: distancia a un polígono regular de n lados.
float polygon(vec2 p, float n, float turn) {
    float a = atan(p.y, p.x) + turn;
    float k = 6.2831853 / n;
    return cos(floor(0.5 + a / k) * k - a) * length(p);
}

// Nube poligonal: tres volúmenes facetados con la base recta. x = cobertura, y = luz.
vec2 cloud(vec2 p, float seed) {
    float a = polygon(p, 7.0, seed) - 0.30;
    float b = polygon(p - vec2(0.34, -0.06), 6.0, seed * 1.7) - 0.20;
    float c = polygon(p + vec2(0.36, 0.08), 6.0, seed * 2.3) - 0.18;
    float d = min(a, min(b, c));
    float inside = (1.0 - smoothstep(0.0, 0.012, d)) * smoothstep(-0.150, -0.138, p.y);
    float facet = step(0.0, p.x * 0.45 + p.y - 0.03) * 0.55 + step(0.0, p.x * -0.6 + p.y - 0.12) * 0.45;
    return vec2(inside, facet);
}

void main() {
    vec3 ray = normalize(v_ray);
    float h = clamp(ray.y / 0.62, 0.0, 1.0);
    vec3 color = mix(u_horizon, u_middle, smoothstep(0.0, 0.34, h));
    color = mix(color, u_zenith, smoothstep(0.26, 1.0, h));

    float around = atan(ray.x, -ray.z);
    vec2 grid = vec2(around * 90.0, ray.y * 110.0);
    float star = step(0.985, hash(floor(grid) + 200.0)) * (1.0 - smoothstep(0.10, 0.28, length(fract(grid) - 0.5)));
    color += vec3(0.9, 0.92, 1.0) * star * u_stars * smoothstep(0.12, 0.40, ray.y);

    // Astro bajo en tres discos planos: sol de tarde, luna de noche.
    float d = distance(ray, normalize(vec3(-0.42, 0.20 + 0.10 * u_stars, -1.0)));
    vec3 disc = mix(vec3(1.0, 0.90, 0.66), vec3(0.93, 0.94, 1.0), step(0.9, u_stars));
    color = mix(color, disc, 0.16 * (1.0 - smoothstep(0.200, 0.206, d)));
    color = mix(color, disc, 0.22 * (1.0 - smoothstep(0.140, 0.145, d)));
    color = mix(color, disc, 0.95 * (1.0 - smoothstep(0.082, 0.086, d)));

    // Dos capas de nubes que derivan a distinta velocidad.
    for (int i = 0; i < 2; i++) {
        float layer = float(i);
        float cells = 9.0 + 5.0 * layer;
        float x = (around / 6.2831853 + 0.5 + u_time * (0.0011 - 0.0004 * layer)) * cells;
        float id = mod(floor(x), cells);
        float r = hash(vec2(id + 11.0, 7.0 + layer * 31.0));
        float size = (0.150 - 0.055 * layer) * (0.75 + 0.6 * r);
        vec2 p = vec2((fract(x) - 0.5) * 6.2831853 / cells, ray.y - (0.20 + 0.15 * layer + 0.10 * hash(vec2(id + 3.0, 19.0)))) / size;
        vec2 c = cloud(p, r * 6.0) * vec2(step(0.28, r), 1.0);
        vec3 shaded = mix(mix(u_middle, u_horizon, 0.55), mix(u_horizon, u_cloud, 0.62), c.y);
        shaded = mix(shaded, u_zenith * 1.6 + 0.05, 0.45 * u_stars);
        color = mix(color, shaded, c.x * (0.88 - 0.22 * layer));
    }

    // Tramado para evitar bandas en pantallas de 8 bits.
    gl_FragColor = vec4(color + (hash(mod(gl_FragCoord.xy, 512.0)) - 0.5) / 255.0, 1.0);
}
"""
    }
}

/** Devuelve el programa solo si es válido; en caso contrario deja constancia y lo libera. */
internal fun ShaderProgram.takeIfCompiled(name: String): ShaderProgram? {
    if (isCompiled) return this
    Gdx.app.error("StreetHoops", "Shader $name: $log")
    dispose()
    return null
}
