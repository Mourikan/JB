package com.jb.hoops3v3.animation

import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3

/** Centro del balón apoyado en la palma, leído de la transformación del hueso de la mano del `.glb`. */
class HandBallSocket(val hand: Node, private val grip: Vector3) {
    /** [model]: transformación del jugador en el mundo. */
    fun read(model: Matrix4, out: Vector3): Vector3 = out.set(grip).mul(hand.globalTransform).mul(model)
}
