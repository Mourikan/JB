package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.shaders.DefaultShader
import com.badlogic.gdx.graphics.g3d.utils.RenderContext
import com.badlogic.gdx.graphics.glutils.ShaderProgram

/**
 * Sombreado limpio de jugadores y balón: dos tonos con paso suave (sol cálido y ambiente azul lavanda), borde Fresnel
 * blanco dorado y ni una línea negra. Las normales llegan interpoladas por vértice.
 *
 * La sombra del mapa solo cuenta si la proyecta algo lejano: un brazo no ensucia el pecho de su dueño, pero pasar por
 * detrás de otro jugador o del tablero sí oscurece.
 */
class CleanStylizedCharacterShader(renderable: Renderable, config: Config, private val light: ToonLight, program: ShaderProgram) :
    DefaultShader(renderable, config, program) {
    private val ambient = register(Uniform("u_ambient"))
    private val sun = register(Uniform("u_sun"))

    override fun begin(camera: Camera, context: RenderContext) {
        super.begin(camera, context)
        set(ambient, light.ambient.r, light.ambient.g, light.ambient.b)
        set(sun, light.sun.r, light.sun.g, light.sun.b)
    }

    companion object {
        const val FRAGMENT = """
#ifdef GL_ES
#define HIGH highp
precision mediump float;
#else
#define HIGH
#endif

varying HIGH vec3 v_world;
varying vec3 v_normal;
uniform HIGH vec4 u_cameraPosition;
uniform vec3 u_ambient;
uniform vec3 u_sun;
#ifdef shininessFlag
uniform float u_shininess;
#endif
#ifdef diffuseTextureFlag
varying HIGH vec2 v_uv;
uniform sampler2D u_diffuseTexture;
#endif
#ifdef fogFlag
uniform vec4 u_fogColor;
#endif

#ifdef lightingFlag
struct DirectionalLight {
    vec3 color;
    vec3 direction;
};
uniform DirectionalLight u_dirLights[1];
#endif

#ifdef shadowMapFlag
uniform HIGH sampler2D u_shadowTexture;
uniform HIGH float u_shadowPCFOffset;
varying HIGH vec3 v_shadowMapUv;

float litAt(HIGH vec2 offset) {
    HIGH vec4 packedDepth = texture2D(u_shadowTexture, v_shadowMapUv.xy + offset);
    HIGH float depth = dot(packedDepth, vec4(1.0, 1.0 / 255.0, 1.0 / 65025.0, 1.0 / 16581375.0));
    // Medio metro de margen y borde difuso: solo cuentan los cuerpos ajenos.
    return smoothstep(0.010, 0.022, v_shadowMapUv.z - depth);
}

float shade() {
    HIGH float o = u_shadowPCFOffset * 3.0;
    return 0.25 * (litAt(vec2(o, o * 0.4)) + litAt(vec2(-o * 0.4, o)) + litAt(vec2(-o, -o * 0.4)) + litAt(vec2(o * 0.4, -o)));
}
#endif

void main() {
    vec4 diffuse = vec4(1.0);
#ifdef diffuseTextureFlag
    diffuse = texture2D(u_diffuseTexture, v_uv);
#endif
    HIGH vec3 toEye = u_cameraPosition.xyz - v_world;
    HIGH float range = length(toEye);
    vec3 view = vec3(toEye / range);
    vec3 normal = normalize(v_normal);
    float open = 1.0;
    float level = 1.0;
#ifdef lightingFlag
    level = dot(normal, -u_dirLights[0].direction) * 0.5 + 0.5;
    #ifdef shadowMapFlag
        open = 1.0 - shade();
    #endif
#endif
    // Dos tonos con paso ancho y suave; el ambiente recibe algo más de cielo por arriba.
    float lit = smoothstep(0.40, 0.70, level) * open;
    vec3 sky = u_ambient * (0.94 + 0.10 * normal.y);
    vec3 color = diffuse.rgb * mix(sky, u_sun, lit);
    float facing = clamp(dot(normal, view), 0.0, 1.0);
#ifdef lightingFlag
#ifdef shininessFlag
    // Brillo ancho y discreto de tela técnica, piel y goma según el alfa de la textura.
    float spot = max(dot(normal, normalize(view - u_dirLights[0].direction)), 0.0);
    color += u_sun * smoothstep(0.88, 1.0, spot) * diffuse.a * u_shininess * 0.20 * lit;
#endif
#endif
    // Contraluz Fresnel blanco dorado: aclara el borde, nunca lo oscurece.
    float edge = 1.0 - facing;
    float rim = edge * edge * edge * (0.55 + 0.45 * normal.y);
    color += vec3(1.0, 0.93, 0.76) * max(rim, 0.0) * 0.25 * (0.45 + 0.55 * open);
#ifdef fogFlag
    color = mix(color, u_fogColor.rgb, smoothstep(18.0, 95.0, range) * 0.80);
#endif
    gl_FragColor = vec4(color, 1.0);
}
"""
    }
}
