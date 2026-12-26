package com.jb.hoops3v3

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.AnimState
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Celebration
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.render.CourtTheme
import com.jb.hoops3v3.render.GltfCharacter
import com.jb.hoops3v3.render.GltfCharacterRenderer
import com.jb.hoops3v3.render.KitPainter
import com.jb.hoops3v3.render.StreetLook
import com.jb.hoops3v3.render.SunShadow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Los 14 estados sobre los `.glb` de verdad: papel, articulaciones, pies, palmas y suavidad en partidos completos. Necesita GL. */
class CleanAnimatorTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    private val where = HashMap<String, Int>()

    private fun blame(kind: String) = where.merge(kind, 1, Int::plus)

    fun run() {
        verify(AnimState.entries.size == 14) { "Hay ${AnimState.entries.size} estados" }
        val sun = SunShadow(1024, 18f, 40f).apply { set(Color.WHITE, Vector3(-0.4f, -1f, -0.35f).nor()) }
        val renderer = GltfCharacterRenderer(sun, true)
        val theme = CourtTheme.ROOFTOP
        val cast = Array(6) {
            val look = if (it < 3) StreetLook.HOME[it] else StreetLook.rivals(theme)[it - 3]
            renderer.create(look, KitPainter.paint(look, it + 1, renderer.mask(look.gender)))
        }
        play(cast, 600, 21)
        play(cast, 60 * 150, 33)
        cast.forEach { it.dispose() }
        renderer.dispose()
        sun.dispose()
    }

    /** Estado imposible para lo que ese jugador está haciendo de verdad; nulo si es válido. */
    private fun wrong(session: GameSession, p: Player, state: AnimState): String? {
        val has = session.hasBall(p)
        val live = session.match.phase == Phase.LIVE_PLAY
        return when (state) {
            AnimState.DRIBBLE, AnimState.FINTA_CROSSOVER -> if (!has) "$state sin balón" else null
            AnimState.JUMP_SHOT -> if (!has && p.grounded) "tiro sin balón" else null
            AnimState.LAYUP, AnimState.DUNK -> if (!has && p.grounded) "$state en el suelo sin balón" else null
            AnimState.IDLE -> if (live && p.grounded && !has && session.handler.owner?.let { it.team != p.team } == true) "defensor en IDLE" else null
            AnimState.DEFENSE_STANCE -> if (session.handler.owner?.team == p.team) "defensa con el balón en su equipo" else null
            AnimState.CELEBRATE -> if (session.celebration.roleOf(p) != Celebration.CELEBRATE) "festejo sin canasta" else null
            AnimState.STEAL_LUNGE -> if (p.move != Move.STEAL && p.move != Move.FOUL) "manotazo sin robo" else null
            AnimState.BLOCK_JUMP -> if (p.move != Move.BLOCK && p.move != Move.OOP) "tapón sin salto" else null
            else -> null
        }
    }

    private fun play(cast: Array<GltfCharacter>, frames: Int, seed: Int) {
        val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = seed))
        val at = Array(6) { Vector3() }
        val ball = Vector3()
        val a = Vector3()
        val b = Vector3()
        val c = Vector3()
        val bones = Array(6) { FloatArray(4) }
        val feet = Array(6) { Array(2) { Vector3() } }
        val hands = Array(6) { Array(2) { Vector3() } }
        val stood = Array(6) { BooleanArray(2) }
        val seen = IntArray(14)
        var invalid = 0
        var broken = 0
        var dislocated = 0
        var elbow = 0f
        var knee = 0f
        var sunk = 0f
        var grips = 0
        var gripSum = 0f
        var gripWorst = 0f
        val gaps = ArrayList<Float>()
        var snaps = 0
        var fastest = 0f
        var slide = 0f
        var travel = 0f
        var guardHip = 0f
        var guards = 0
        var idleHip = 0f
        var idles = 0
        var open = 0f
        var squat = 0f
        var runs = 0
        var crosses = 0

        fun flex(c0: GltfCharacter, x: Bone, y: Bone, z: Bone): Float {
            c0.animator.joint3d(x, a)
            c0.animator.joint3d(y, b)
            c0.animator.joint3d(z, c)
            a.sub(b).nor()
            c.sub(b).nor()
            return 180f - MathUtils.acos(MathUtils.clamp(a.dot(c), -1f, 1f)) * MathUtils.radiansToDegrees
        }
        for (n in 0 until frames) {
            session.update(FRAME)
            ball.set(session.world.ball.prevPos).lerp(session.world.ball.pos, session.alpha)
            for (p in session.players) {
                at[p.index].set(p.prevPos).lerp(p.pos, session.alpha)
                cast[p.index].update(FRAME, session, p, at[p.index], ball)
            }
            val placed = session.match.phaseTime < 0.05f || n < 3
            for (p in session.players) {
                val body = cast[p.index]
                val anim = body.animator
                seen[anim.state.ordinal]++
                wrong(session, p, anim.state)?.let { invalid++; blame(it) }
                if (Bone.entries.any { bone -> anim.joint3d(bone, a); !a.x.isFinite() || !a.y.isFinite() || !a.z.isFinite() }) {
                    broken++
                    continue
                }
                for (side in 0..1) {
                    val e = flex(body, Bone.UPPER_ARMS[side], Bone.FOREARMS[side], Bone.HANDS[side])
                    val k = flex(body, Bone.THIGHS[side], Bone.SHINS[side], Bone.FEET[side])
                    elbow = max(elbow, e)
                    knee = max(knee, k)
                    if (anim.weightOf(AnimState.JOG) + anim.weightOf(AnimState.SPRINT) > 0.99f) { squat += k; runs++ }
                    if (e > 136f || k > 136f) { dislocated++; blame("flexión $e/$k en ${anim.state}") }
                    // La rodilla dobla hacia delante; hacia atrás está rota.
                    anim.joint3d(Bone.THIGHS[side], a)
                    anim.joint3d(Bone.SHINS[side], b)
                    anim.joint3d(Bone.FEET[side], c)
                    val ahead = (b.x - (a.x + c.x) / 2f) * p.forward.x + (b.z - (a.z + c.z) / 2f) * p.forward.z
                    if (k > 25f && ahead < -0.03f) { dislocated++; blame("rodilla invertida en ${anim.state}") }
                    // Los huesos no se estiran ni encogen.
                    val thigh = a.dst(b)
                    val fore = anim.joint3d(Bone.FOREARMS[side], a).dst(anim.joint3d(Bone.HANDS[side], b))
                    val was = bones[p.index]
                    if (n > 0 && (abs(thigh - was[side]) > 0.03f || abs(fore - was[2 + side]) > 0.03f)) { dislocated++; blame("hueso elástico en ${anim.state}") }
                    was[side] = thigh
                    was[2 + side] = fore
                    val sole = anim.sole(side)
                    sunk = min(sunk, sole)
                    // Mano respecto al cuerpo: más de 17 m/s es un tirón.
                    b.sub(at[p.index])
                    val v = b.dst(hands[p.index][side]) / FRAME
                    if (!placed) {
                        fastest = max(fastest, v)
                        if (v > 17f) { snaps++; blame("tirón de mano en ${anim.state}/${p.move}") }
                    }
                    hands[p.index][side].set(b)
                    anim.joint3d(Bone.FEET[side], a)
                    val stands = anim.stands(side)
                    if (stands && stood[p.index][side] && p.speed > 0.5f && !placed) {
                        slide += sqrt((a.x - feet[p.index][side].x).let { it * it } + (a.z - feet[p.index][side].z).let { it * it })
                        travel += p.speed * FRAME
                    }
                    stood[p.index][side] = stands
                    feet[p.index][side].set(a)
                }
                // Brazos en cruz: muñeca a la altura del hombro y separada del cuerpo sin que nadie lo pida.
                if (anim.weightOf(AnimState.IDLE) + anim.weightOf(AnimState.JOG) + anim.weightOf(AnimState.SPRINT) > 0.999f && !session.hasBall(p)) for (side in 0..1) {
                    anim.joint3d(Bone.UPPER_ARMS[side], a)
                    anim.joint3d(Bone.HANDS[side], b)
                    if (b.y > a.y - 0.15f && sqrt((a.x - b.x).let { it * it } + (a.z - b.z).let { it * it }) > 0.35f) { crosses++; blame("brazo en cruz en ${anim.state}") }
                }
                val hip = anim.joint3d(Bone.PELVIS, a).y - at[p.index].y
                if (anim.weightOf(AnimState.IDLE) > 0.999f && p.speed < 0.2f && !session.hasBall(p)) { idleHip += hip; idles++ }
                if (anim.weightOf(AnimState.DEFENSE_STANCE) > 0.999f && p.speed < 0.3f && p.bumped <= 0f) {
                    guardHip += hip
                    guards++
                    // Ni en cruz ni con las manos caídas.
                    for (side in 0..1) open = max(open, abs((hands[p.index][side].x) * p.right.x + hands[p.index][side].z * p.right.z))
                }
                val main = if (p.handSide > 0f) 1 else 0
                val transform = body.modelInstance.transform
                if (session.hasBall(p) && session.handler.state == BallState.HELD && session.handler.heldClock > 0.2f) {
                    var near = 9f
                    for (s in anim.sockets) near = min(near, s.read(transform, a).dst(b.set(ball).add(anim.ballOffset)))
                    grips++
                    gripSum += near
                    if (near > gripWorst) gripWorst = near
                    if (near > 0.12f) blame("balón fuera de la palma en ${anim.state}/${p.move}")
                } else if (session.hasBall(p) && session.handler.state == BallState.HAND && anim.state == AnimState.DRIBBLE) {
                    gaps.add(anim.sockets[main].read(transform, a).dst(b.set(ball).add(anim.ballOffset)))
                }
            }
        }
        println("ANIMADOR (%d cuadros de 3v3 x 6 jugadores): %d estados inválidos, %d NaN, %d dislocaciones, %d brazos en cruz, codo hasta %.0f°, rodilla hasta %.0f°, suela mínima %.3f m".format(
            frames, invalid, broken, dislocated, crosses, elbow, knee, sunk))
        println("    agarre medio %.3f m (peor %.3f), palma-balón en la cresta del bote %.3f m (mediana), pie apoyado desliza %.1f %% de la carrera, %d tirones de mano (máximo %.1f m/s), guardia %.3f m respecto a la espera, manos a %.2f m del eje, rodilla media corriendo %.0f°".format(
            gripSum / max(grips, 1), gripWorst, gaps.sorted().getOrElse(gaps.size / 2) { 0f }, 100f * slide / max(travel, 0.01f), snaps, fastest,
            if (idles > 0 && guards > 0) guardHip / guards - idleHip / idles else 0f, open, squat / max(runs, 1)))
        println("    " + AnimState.entries.joinToString { "$it ${seen[it.ordinal]}" })
        where.entries.sortedByDescending { it.value }.take(8).forEach { println("    ${it.key}: ${it.value}") }
        verify(invalid == 0) { "$invalid estados inválidos" }
        verify(broken == 0) { "$broken cuerpos con NaN" }
        verify(dislocated == 0) { "$dislocated dislocaciones" }
        verify(crosses == 0) { "$crosses brazos en cruz" }
        verify(sunk > -0.012f) { "Pies hundidos $sunk m" }
        verify(gripSum / max(grips, 1) < 0.04f) { "Balón a ${gripSum / grips} m de la palma" }
        verify(snaps <= frames / 300) { "$snaps tirones de mano" }
        if (frames > 5000) for (s in AnimState.entries) verify(seen[s.ordinal] > 0) { "El estado $s no aparece nunca" }
        where.clear()
    }

    private companion object {
        const val FRAME = 1f / 60f
    }
}
