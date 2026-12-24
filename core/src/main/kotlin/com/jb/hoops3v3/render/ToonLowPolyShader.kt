package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.Shader
import com.badlogic.gdx.graphics.g3d.shaders.DefaultShader
import com.badlogic.gdx.graphics.g3d.utils.DefaultShaderProvider
import com.badlogic.gdx.graphics.g3d.utils.RenderContext

/** Tintes de las tres bandas de luz. Se cambian con la cancha sin recompilar el shader. */
class ToonLight {
    val shade = Color(0.40f, 0.37f, 0.66f, 1f)
    val middle = Color(0.80f, 0.70f, 0.78f, 1f)
    val lit = Color(1.10f, 0.98f, 0.82f, 1f)
    val rim = Color(1f, 0.80f, 0.58f, 1f)
}

/**
 * Cel-shading para mallas low-poly: N·L (con la sombra proyectada dentro) cuantizado en tres bandas suaves, sol cálido
 * contra sombra violeta y contorno Fresnel solo en personajes.
 */
class ToonLowPolyShader(renderable: Renderable, config: Config, private val light: ToonLight) : DefaultShader(renderable, config) {
    private val shade = register(Uniform("u_shade"))
    private val middle = register(Uniform("u_middle"))
    private val lit = register(Uniform("u_lit"))
    private val rim = register(Uniform("u_rim"))

    override fun begin(camera: Camera, context: RenderContext) {
        super.begin(camera, context)
        set(shade, light.shade.r, light.shade.g, light.shade.b)
        set(middle, light.middle.r, light.middle.g, light.middle.b)
        set(lit, light.lit.r, light.lit.g, light.lit.b)
        set(rim, light.rim.r, light.rim.g, light.rim.b)
    }

    class Provider(private val light: ToonLight) : DefaultShaderProvider(
        Config(VERTEX, FRAGMENT).apply {
            numDirectionalLights = 1
            numPointLights = 0
            numSpotLights = 0
            numBones = 0
        }
    ) {
        override fun createShader(renderable: Renderable): Shader = ToonLowPolyShader(renderable, config, light)
    }

    companion object {
        const val VERTEX = """
#ifdef GL_ES
#define HIGH highp
precision highp float;
#else
#define HIGH
#endif

attribute vec3 a_position;
attribute vec3 a_normal;
uniform mat4 u_worldTrans;
uniform mat4 u_projViewTrans;
uniform mat3 u_normalMatrix;
varying HIGH vec3 v_world;
varying vec3 v_normal;

#ifdef colorFlag
attribute vec4 a_color;
varying vec4 v_color;
#endif

#ifdef diffuseTextureFlag
attribute vec2 a_texCoord0;
uniform vec4 u_diffuseUVTransform;
varying HIGH vec2 v_uv;
#endif

#ifdef shadowMapFlag
uniform mat4 u_shadowMapProjViewTrans;
varying HIGH vec3 v_shadowMapUv;
#endif

void main() {
    vec4 world = u_worldTrans * vec4(a_position, 1.0);
    v_world = world.xyz;
    v_normal = u_normalMatrix * a_normal;
#ifdef colorFlag
    v_color = a_color;
#endif
#ifdef diffuseTextureFlag
    v_uv = u_diffuseUVTransform.xy + a_texCoord0 * u_diffuseUVTransform.zw;
#endif
#ifdef shadowMapFlag
    vec4 light = u_shadowMapProjViewTrans * world;
    v_shadowMapUv = (light.xyz / light.w) * 0.5 + 0.5;
    v_shadowMapUv.z = min(v_shadowMapUv.z, 0.998);
#endif
    gl_Position = u_projViewTrans * world;
}
"""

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
uniform vec3 u_shade;
uniform vec3 u_middle;
uniform vec3 u_lit;
uniform vec3 u_rim;

#ifdef colorFlag
varying vec4 v_color;
#endif
#ifdef diffuseColorFlag
uniform vec4 u_diffuseColor;
#endif
#ifdef diffuseTextureFlag
varying HIGH vec2 v_uv;
uniform sampler2D u_diffuseTexture;
#endif
#ifdef emissiveColorFlag
uniform vec4 u_emissiveColor;
#endif
#ifdef blendedFlag
uniform float u_opacity;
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

float litAt(HIGH vec2 offset, HIGH float bias) {
    HIGH vec4 packedDepth = texture2D(u_shadowTexture, v_shadowMapUv.xy + offset);
    HIGH float depth = dot(packedDepth, vec4(1.0, 1.0 / 255.0, 1.0 / 65025.0, 1.0 / 16581375.0));
    return step(v_shadowMapUv.z - bias, depth);
}

float shadow(float facing) {
    HIGH float o = u_shadowPCFOffset * 1.4;
    HIGH float bias = mix(0.0024, 0.0007, facing);
    return 0.25 * (litAt(vec2(o, o * 0.4), bias) + litAt(vec2(-o * 0.4, o), bias)
        + litAt(vec2(-o, -o * 0.4), bias) + litAt(vec2(o * 0.4, -o), bias));
}
#endif

void main() {
    vec4 diffuse = vec4(1.0);
#ifdef diffuseTextureFlag
    diffuse *= texture2D(u_diffuseTexture, v_uv);
#endif
#ifdef diffuseColorFlag
    diffuse *= u_diffuseColor;
#endif
    float character = 0.0;
#ifdef colorFlag
    diffuse.rgb *= v_color.rgb;
    character = v_color.a;
#endif

    HIGH vec3 toEye = u_cameraPosition.xyz - v_world;
    HIGH float range = length(toEye);

#ifdef emissiveColorFlag
    vec3 color = u_emissiveColor.rgb;
#else
    vec3 normal = normalize(v_normal);
    float level = 1.0;
    #ifdef lightingFlag
        level = max(dot(normal, -u_dirLights[0].direction), 0.0);
        #ifdef shadowMapFlag
            level *= shadow(level);
        #endif
    #endif
    // Tres bandas con borde suave en 0.15 y 0.55.
    float low = smoothstep(0.11, 0.19, level);
    float high = smoothstep(0.50, 0.60, level);
    vec3 light = mix(mix(u_shade, u_middle, low), u_lit, high);
    // Las caras que miran abajo se enfrían un punto más: separa volúmenes dentro de la sombra.
    light *= 0.93 + 0.07 * normal.y;
    vec3 color = diffuse.rgb * light;

    vec3 view = vec3(toEye / range);
    float rim = pow(1.0 - max(dot(normal, view), 0.0), 2.8) * 0.45;
    color += u_rim * rim * character * (0.45 + 0.55 * low);
#endif

#ifdef fogFlag
    color = mix(color, u_fogColor.rgb, smoothstep(18.0, 95.0, range) * 0.80);
#endif

#ifdef blendedFlag
    gl_FragColor = vec4(color, diffuse.a * u_opacity);
#else
    gl_FragColor = vec4(color, 1.0);
#endif
}
"""
    }
}
