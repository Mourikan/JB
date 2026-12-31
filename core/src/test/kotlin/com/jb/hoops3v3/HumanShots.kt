package com.jb.hoops3v3

import com.jb.hoops3v3.ai.AiSkill
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.physics.Court
import kotlin.math.cos
import kotlin.math.sin

/** Tiros de la IA con su pulso real, solo o con un defensor que salta a puntear, contados por canasta o fallo. */
object HumanShots {
    class Tally(val made: Int, val shots: Int, val blocked: Int, val rim: Int) {
        val rate: Float get() = made * 100f / shots
    }

    fun shoot(count: Int, distance: Float, contested: Boolean, seed: Int, skill: AiSkill = AiSkill(), shooter: Int = -1, gap: Float = 1.35f, late: Float = 0.08f): Tally {
        var made = 0
        var blocked = 0
        var rim = 0
        for (i in 0 until count) {
            val session = GameSession(MatchConfig(userControlled = false, seed = seed + i * 977, rivalSkill = skill))
            while (session.match.phase != Phase.LIVE_PLAY || session.inbounding) session.step(Court.DT)
            session.handler.owner?.let { session.dropBall(it) }
            session.passes.reset()
            val me = session.players[3 + if (shooter < 0) i % 3 else shooter]
            // Bajo cancha abierta: de los 20 a los 160 grados.
            val angle = 0.35f + (i * 0.618f % 1f) * 2.44f
            // El resto, en la esquina contraria: no molestan ni en el tiro ni en el vuelo.
            val away = if (cos(angle) >= 0f) -1f else 1f
            for (p in session.players) p.place(away * (2.9f + 0.85f * p.index), 10.6f)
            val foe = session.players[me.index - 3]
            val reach = if (contested) distance - gap else 0f
            // Asegurado fuera del arco: la posesión ya está limpia.
            me.place(0f, 9f)
            session.match.onSecured(me)
            session.handler.give(me)
            // Quietos hasta que la memoria de reacción de la IA olvide la escena anterior.
            repeat(90) {
                me.place(cos(angle) * distance, Court.HOOP_Z + sin(angle) * distance)
                // Aún no tira ni pasa: el tiro que se mide es el que se le pide.
                me.begin(Move.NONE)
                if (contested) foe.place(cos(angle) * reach, Court.HOOP_Z + sin(angle) * reach)
                session.step(Court.DT)
            }
            val before = session.baskets
            session.ai.shootNow(me)
            var released = false
            var stopped = false
            var hits = 0
            for (step in 0 until 1100) {
                if (contested && !released && !me.grounded && me.airTime > late && foe.grounded && foe.move != Move.BLOCK) session.pressPrimary(foe)
                session.step(Court.DT)
                if (!released && session.handler.owner == null) {
                    released = true
                    hits = session.world.hoopHits
                    if (!session.shotLive) stopped = true
                }
                if (released && session.feedback.text == "TAPÓN") stopped = true
                if (session.baskets > before || released && (session.world.floorHits > 0 && session.world.ball.pos.y < 0.3f || session.handler.owner != null)) break
            }
            check(released) { "La IA no suelta el tiro $i (${me.move})" }
            if (session.baskets > before) made++
            else if (session.world.hoopHits > hits) rim++
            if (stopped) blocked++
        }
        return Tally(made, count, blocked, rim)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val n = args[0].toInt()
        val skill = AiSkill(pulse = args.getOrNull(1)?.toFloat() ?: 1f)
        for (d in floatArrayOf(1.2f, 4.5f, 6.95f)) for (c in listOf(0f, 1.0f, 1.2f, 1.35f, 1.5f)) {
            val by = (0..2).map { shoot(n, d, c > 0f, 5000 + it, skill, it, c) }
            println("d=$d defensor a $c -> " + by.joinToString { "%.0f%%".format(it.rate) } + " media %.1f%%, tapones ${by.sumOf { it.blocked }}, al aro ${by.sumOf { it.rim }} de ${3 * n}".format(by.map { it.rate }.average()))
        }
    }
}
