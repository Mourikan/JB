package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g3d.Attributes
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.shaders.BaseShader
import com.badlogic.gdx.graphics.g3d.shaders.DefaultShader
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import net.mgsx.gltf.scene3d.attributes.PBRColorAttribute
import net.mgsx.gltf.scene3d.attributes.PBRTextureAttribute

/**
 * Reserva para los controladores que no compilan el shader PBR: la misma malla con huesos y la misma textura del `.glb`, con una
 * sola luz y GLSL ES 1.00 elemental.
 */
class PlainCharacterShader(renderable: Renderable, config: Config) :
    DefaultShader(renderable, config, ShaderProgram(createPrefix(renderable, config) + VERTEX, createPrefix(renderable, config) + FRAGMENT)) {
    private val texture = register(Uniform("u_baseColor"), object : BaseShader.LocalSetter() {
        override fun set(shader: BaseShader, inputID: Int, renderable: Renderable, combined: Attributes) {
            val attribute = combined.get(PBRTextureAttribute::class.java, PBRTextureAttribute.BaseColorTexture) ?: return
            shader.set(inputID, shader.context.textureBinder.bind(attribute.textureDescription))
        }
    })
    private val factor = register(Uniform("u_factor"), object : BaseShader.LocalSetter() {
        override fun set(shader: BaseShader, inputID: Int, renderable: Renderable, combined: Attributes) {
            shader.set(inputID, (combined.get(PBRColorAttribute.BaseColorFactor) as? PBRColorAttribute)?.color ?: Color.WHITE)
        }
    })

    companion object {
        private const val VERTEX = """
#ifdef GL_ES
precision highp float;
#endif
attribute vec3 a_position;
attribute vec3 a_normal;
attribute vec2 a_texCoord0;
uniform mat4 u_projViewTrans;
uniform mat4 u_worldTrans;
#ifdef boneWeight0Flag
attribute vec2 a_boneWeight0;
#endif
#ifdef boneWeight1Flag
attribute vec2 a_boneWeight1;
#endif
#ifdef boneWeight2Flag
attribute vec2 a_boneWeight2;
#endif
#ifdef boneWeight3Flag
attribute vec2 a_boneWeight3;
#endif
#if defined(numBones) && defined(boneWeight0Flag)
uniform mat4 u_bones[numBones];
#endif
varying vec3 v_normal;
varying vec2 v_uv;

void main() {
    mat4 skin = mat4(1.0);
#if defined(numBones) && defined(boneWeight0Flag)
    skin = u_bones[int(a_boneWeight0.x)] * a_boneWeight0.y;
    #ifdef boneWeight1Flag
    skin += u_bones[int(a_boneWeight1.x)] * a_boneWeight1.y;
    #endif
    #ifdef boneWeight2Flag
    skin += u_bones[int(a_boneWeight2.x)] * a_boneWeight2.y;
    #endif
    #ifdef boneWeight3Flag
    skin += u_bones[int(a_boneWeight3.x)] * a_boneWeight3.y;
    #endif
#endif
    mat4 model = u_worldTrans * skin;
    v_normal = (model * vec4(a_normal, 0.0)).xyz;
    v_uv = a_texCoord0;
    gl_Position = u_projViewTrans * (model * vec4(a_position, 1.0));
}
"""
        private const val FRAGMENT = """
#ifdef GL_ES
precision mediump float;
#endif
varying vec3 v_normal;
varying vec2 v_uv;
uniform sampler2D u_baseColor;
uniform vec4 u_factor;

void main() {
    // El factor llega en luz lineal y la textura en la de pantalla.
    vec3 base = texture2D(u_baseColor, v_uv).rgb * pow(u_factor.rgb, vec3(0.4545));
    float level = dot(normalize(v_normal), vec3(0.537, 0.716, 0.447)) * 0.5 + 0.5;
    gl_FragColor = vec4(base * mix(vec3(0.66, 0.64, 0.80), vec3(1.05, 1.0, 0.94), smoothstep(0.35, 0.75, level)), 1.0);
}
"""
    }
}
