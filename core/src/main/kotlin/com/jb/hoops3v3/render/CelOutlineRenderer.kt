package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.RenderableProvider
import com.badlogic.gdx.graphics.g3d.Shader
import com.badlogic.gdx.graphics.g3d.shaders.DefaultShader
import com.badlogic.gdx.graphics.g3d.utils.DefaultShaderProvider
import com.badlogic.gdx.graphics.g3d.utils.RenderContext
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.utils.Disposable

/**
 * Primera pasada del cómic: dibuja las caras traseras de personajes y balón infladas a lo largo de la normal, en tinta.
 * La segunda pasada pinta encima el modelo y solo queda visible el trazo de la silueta.
 */
class CelOutlineRenderer : Disposable {
    private var broken = false
    private val batch = ModelBatch(object : DefaultShaderProvider(
        DefaultShader.Config(VERTEX, FRAGMENT).apply {
            numDirectionalLights = 0
            numPointLights = 0
            numSpotLights = 0
            numBones = StylizedCharacter.BONES
            numBoneWeights = 2
            defaultCullFace = GL20.GL_FRONT
        }
    ) {
        override fun createShader(renderable: Renderable): Shader {
            val prefix = DefaultShader.createPrefix(renderable, config)
            val program = ShaderProgram(prefix + VERTEX, prefix + FRAGMENT).takeIfCompiled("contorno")
            if (program != null) return InkShader(renderable, config, program)
            broken = true
            return DefaultShader(renderable, DefaultShader.Config().apply {
                numBones = StylizedCharacter.BONES
                numBoneWeights = 2
            })
        }
    })

    fun begin(camera: Camera) {
        if (!broken) batch.begin(camera)
    }

    fun render(model: RenderableProvider) {
        if (!broken) batch.render(model)
    }

    fun end() {
        // Si el shader falla en su primer uso, la pasada termina y no vuelve a empezar.
        if (batch.camera != null) batch.end()
    }

    override fun dispose() = batch.dispose()

    private class InkShader(renderable: Renderable, config: Config, program: ShaderProgram) : DefaultShader(renderable, config, program) {
        private val ink = register(Uniform("u_ink"))

        override fun begin(camera: Camera, context: RenderContext) {
            super.begin(camera, context)
            set(ink, INK.r, INK.g, INK.b)
        }
    }

    companion object {
        val INK: Color = Color.valueOf("161224")

        const val VERTEX = """
#ifdef GL_ES
precision highp float;
#endif
attribute vec3 a_position;
attribute vec3 a_normal;
uniform mat4 u_worldTrans;
uniform mat4 u_projViewTrans;
uniform vec4 u_cameraPosition;
#ifdef boneWeight0Flag
attribute vec2 a_boneWeight0;
attribute vec2 a_boneWeight1;
uniform mat4 u_bones[numBones];
#endif

void main() {
#ifdef boneWeight0Flag
    mat4 skin = u_bones[int(a_boneWeight0.x)] * a_boneWeight0.y + u_bones[int(a_boneWeight1.x)] * a_boneWeight1.y;
#else
    mat4 skin = mat4(1.0);
#endif
    // 0.012 m a media distancia: engorda lejos y afina en primer plano para que el trazo mantenga su peso.
    vec4 world = u_worldTrans * (skin * vec4(a_position, 1.0));
    float width = 0.012 * clamp(distance(world.xyz, u_cameraPosition.xyz) / 11.0, 0.45, 1.5);
    vec3 normal = normalize((u_worldTrans * (skin * vec4(a_normal, 0.0))).xyz);
    world.xyz += normal * width;
    gl_Position = u_projViewTrans * world;
}
"""

        const val FRAGMENT = """
#ifdef GL_ES
precision mediump float;
#endif
uniform vec3 u_ink;
void main() {
    gl_FragColor = vec4(u_ink, 1.0);
}
"""
    }
}
