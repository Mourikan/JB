package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.g3d.shaders.DefaultShader
import com.badlogic.gdx.graphics.g3d.utils.DefaultShaderProvider

/**
 * Sombreado estilizado sobre el pipeline de libGDX: sol con mapa de sombras, luz hemisférica,
 * contorno Fresnel cálido y niebla atmosférica, todo por píxel.
 */
class StylizedShaderProvider : DefaultShaderProvider(
    DefaultShader.Config(VERTEX, FRAGMENT).apply {
        numDirectionalLights = 1
        numPointLights = 0
        numSpotLights = 0
        numBones = 0
    }
) {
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
#ifdef colorFlag
    diffuse *= v_color;
#endif

    HIGH vec3 toEye = u_cameraPosition.xyz - v_world;
    HIGH float range = length(toEye);

#ifdef emissiveColorFlag
    vec3 color = u_emissiveColor.rgb;
#else
    vec3 normal = normalize(v_normal);

    // Hemisferio: cielo cálido arriba, rebote frío abajo.
    vec3 sky = vec3(1.0, 0.88, 0.74);
    vec3 ground = vec3(0.22, 0.28, 0.45);
    vec3 light = mix(ground, sky, normal.y * 0.5 + 0.5) * 0.62;

    #ifdef lightingFlag
        float facing = max(dot(normal, -u_dirLights[0].direction), 0.0);
        #ifdef shadowMapFlag
            light += u_dirLights[0].color * facing * shadow(facing);
        #else
            light += u_dirLights[0].color * facing;
        #endif
    #endif
    vec3 color = diffuse.rgb * light;

    // Contorno Fresnel; el suelo queda fuera para que no brille a ras de vista.
    vec3 view = vec3(toEye / range);
    float rim = pow(1.0 - max(dot(normal, view), 0.0), 3.0) * 0.35;
    color += vec3(1.0, 0.78, 0.56) * rim * (1.0 - smoothstep(0.85, 1.0, normal.y));
#endif

#ifdef fogFlag
    color = mix(color, u_fogColor.rgb, smoothstep(18.0, 95.0, range) * 0.85);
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
