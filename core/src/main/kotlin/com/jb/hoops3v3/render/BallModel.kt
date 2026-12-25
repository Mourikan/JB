package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.attributes.FloatAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.sin

/** Esfera suave con la textura equirrectangular de [ProceduralTextures.ball]. */
object BallModel {
    private const val MERIDIANS = 20
    private const val PARALLELS = 12

    fun build(texture: Texture): Model {
        val builder = ModelBuilder()
        builder.begin()
        val attributes = (Usage.Position or Usage.Normal or Usage.TextureCoordinates).toLong()
        val part = builder.part("ball", GL20.GL_TRIANGLES, attributes, Material(TextureAttribute.createDiffuse(texture), FloatAttribute.createShininess(0.62f)))
        val index = Array(PARALLELS + 1) { j -> ShortArray(MERIDIANS + 1) { i -> part.vertex(vertex(i, j)) } }
        for (j in 0 until PARALLELS) {
            for (i in 0 until MERIDIANS) {
                val a = index[j][i]
                val b = index[j][i + 1]
                val c = index[j + 1][i + 1]
                val d = index[j + 1][i]
                if (j > 0) part.triangle(a, b, c)
                if (j < PARALLELS - 1) part.triangle(a, c, d)
            }
        }
        return builder.end()
    }

    private fun vertex(i: Int, j: Int): MeshPartBuilder.VertexInfo {
        val u = i / MERIDIANS.toFloat()
        val v = j / PARALLELS.toFloat()
        val lon = u * MathUtils.PI2
        val lat = v * MathUtils.PI
        val n = Vector3(sin(lat) * cos(lon), cos(lat), sin(lat) * sin(lon))
        return MeshPartBuilder.VertexInfo().set(Vector3(n).scl(Court.R_BALL), n, null, Vector2(u, v))
    }
}
