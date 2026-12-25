package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Player

/**
 * Un salto capturado con sus instantes marcados, en cuadros de la toma: empieza a cargar, despega, llega arriba, cae y se
 * recompone. La física manda en el tiempo: cada tramo se estira o encoge para coincidir con el salto del partido.
 */
class MocapAction(val clip: MocapClip, private val load: Float, private val takeoff: Float, private val apex: Float, private val land: Float, private val end: Float) {
    /** Cuadro para el momento de [p]; [fallen] son los segundos que lleva en el suelo después de caer. */
    fun frame(p: Player, fallen: Float): Float = when {
        !p.grounded -> {
            val u = p.airTime / p.apexTime
            if (u < 1f) MathUtils.lerp(takeoff, apex, u) else MathUtils.lerp(apex, land, MathUtils.clamp(u - 1f, 0f, 1f))
        }
        p.move == Move.GATHER -> MathUtils.lerp(load, takeoff - 0.5f, MathUtils.clamp(p.moveTime / GameSession.TAP_TIME, 0f, 1f))
        else -> MathUtils.clamp(land + fallen * MocapLibrary.FPS, land, end)
    }
}
