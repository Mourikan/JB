package com.jb.hoops3v3

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.jb.hoops3v3.animation.AnimState
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.gameplay.BallHandler
import com.jb.hoops3v3.gameplay.BallState
import com.jb.hoops3v3.gameplay.Celebration
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Move
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import com.jb.hoops3v3.gameplay.Signature
import com.jb.hoops3v3.physics.Court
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

/** Los 29 estados sobre los `.glb` de verdad: papel, articulaciones, pies, palmas y suavidad en partidos completos. Necesita GL. */
class CleanAnimatorTest(private val failures: MutableList<String>) {
    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    private val where = HashMap<String, Int>()

    private fun blame(kind: String) = where.merge(kind, 1, Int::plus)

    fun run() {
        verify(AnimState.entries.size == 29) { "Hay ${AnimState.entries.size} estados" }
        val sun = SunShadow(1024, 18f, 40f).apply { set(Color.WHITE, Vector3(-0.4f, -1f, -0.35f).nor()) }
        val renderer = GltfCharacterRenderer(sun, true)
        val theme = CourtTheme.ROOFTOP
        val cast = Array(6) {
            val look = if (it < 3) StreetLook.HOME[it] else StreetLook.rivals(theme)[it - 3]
            renderer.create(look, KitPainter.paint(look, it + 1, renderer.mask(look.gender)))
        }
        play(cast, 600, 21)
        play(cast, 60 * 40, 47, director = ::stage)
        play(cast, ACT * 7 * 6, 19, scenes = true)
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
            AnimState.SCREEN_SET -> if (!p.screening || has) "pantalla sin plantarse" else null
            AnimState.POST_UP_BACKDOWN -> if (!has || p.input.body.not()) "poste sin balón ni espalda" else null
            AnimState.PIVOT_DEAD_DRIBBLE -> if (!has || session.handler.dribbling) "pivote botando" else null
            AnimState.BOX_OUT_SEAL -> if (has || session.handler.owner != null) "sellado con dueño del balón" else null
            AnimState.CLOSEOUT_HAND_UP -> if (has || !p.grounded) "closeout imposible" else null
            AnimState.GATHER_EURO_STEP, AnimState.REBOUND_CHIN_PROTECT -> if (!has) "$state sin balón" else null
            AnimState.CHECK_BALL_TOSS -> if (session.match.phase != Phase.INBOUND_CHECK) "check-ball en juego vivo" else null
            AnimState.DRIBBLE, AnimState.FINTA_CROSSOVER -> if (!has) "$state sin balón" else null
            AnimState.JUMP_SHOT -> if (!has && p.grounded) "tiro sin balón" else null
            AnimState.LAYUP, AnimState.DUNK -> if (!has && p.grounded) "$state en el suelo sin balón" else null
            AnimState.DUNK_360_SPIN -> star(p, Signature.DUNK_360_SPIN)
            AnimState.DUNK_WINDMILL_EXTREME -> star(p, Signature.DUNK_WINDMILL_EXTREME)
            AnimState.DUNK_POSTERIZER -> star(p, Signature.DUNK_POSTERIZER)
            AnimState.LAYUP_JELLY_360 -> star(p, Signature.LAYUP_JELLY_360)
            AnimState.SHAMMGOD_BREAK -> if (!has) "shammgod sin balón" else star(p, Signature.SHAMMGOD_BREAK)
            AnimState.BLOCK_CHASEDOWN_PIN -> star(p, Signature.BLOCK_CHASEDOWN_PIN)
            AnimState.STEPBACK_FADE_SIGNATURE -> if (p.signature == Signature.STEPBACK_FADE_SIGNATURE || p.follow > 0f) null else "paso atrás sin tiro"
            AnimState.IDLE -> if (live && p.grounded && !has && session.handler.owner?.let { it.team != p.team } == true) "defensor en IDLE" else null
            AnimState.DEFENSE_STANCE -> if (live && session.handler.owner?.team == p.team) "defensa con el balón en su equipo" else null
            AnimState.CELEBRATE -> if (session.celebration.roleOf(p) != Celebration.CELEBRATE) "festejo sin canasta" else null
            AnimState.STEAL_LUNGE -> if (p.move != Move.STEAL && p.move != Move.FOUL) "manotazo sin robo" else null
            AnimState.BLOCK_JUMP -> if (p.move != Move.BLOCK && p.move != Move.OOP) "tapón sin salto" else null
            else -> null
        }
    }

    private fun star(p: Player, s: Signature) = if (p.signature == s) null else "$s sin jugada"

    /** Las jugadas de fundamentos que la IA hace de vez en cuando, seguidas y con la mano del usuario. Verdadero si acaba de recolocar. */
    private fun stage(session: GameSession, n: Int): Boolean {
        if (session.match.phase != Phase.LIVE_PLAY || session.inbounding) {
            session.controlled?.let { if (session.match.phase == Phase.INBOUND_CHECK && session.hasBall(it)) session.pressPass(it) }
            scene = 0
            return false
        }
        val me = session.players[0]
        val foe = session.players[3]
        session.match.renewClock()
        if (scene == 0) act++
        val kind = act % 4
        if (scene++ == 0) {
            session.passes.reset()
            session.handler.owner?.let { session.dropBall(it) }
            for (p in session.players) p.place(-6f + 2.4f * p.index, 11f)
            me.place(0f, 9.5f)
            session.match.onSecured(me)
            session.handler.give(me)
            session.takeControl(me)
            session.step(Court.DT)
            if (kind < 2) {
                me.place(1.1f, Court.HOOP_Z + 2.8f)
                foe.place(0.9f, Court.HOOP_Z + 1.95f)
            } else me.place(0f, 8.6f)
            if (kind == 3) {
                me.place(0.2f, Court.HOOP_Z + 1.3f)
                foe.place(0.6f, Court.HOOP_Z + 2.4f)
            }
            session.handler.give(me)
            if (kind < 3) session.handler.enterHand() else me.chin = BallHandler.CHIN_TIME
            return true
        }
        val d = me.hoopDistance
        when {
            !session.hasBall(me) -> Unit
            kind < 2 -> {
                me.input.moveX = (Court.HOOP_X - me.pos.x) / d
                me.input.moveZ = (Court.HOOP_Z - me.pos.z) / d
                if (scene == 80) if (kind == 0) session.pressSecondary(me) else session.pressPrimary(me)
            }
            kind == 2 && scene < 40 -> me.input.moveZ = -1f
            kind == 2 && scene == 40 -> {
                me.input.clear()
                session.pressSecondary(me)
            }
            kind == 2 && scene > 80 -> {
                me.input.moveX = kotlin.math.sin(scene * 0.03f)
                me.input.moveZ = kotlin.math.cos(scene * 0.03f)
            }
        }
        if (scene > 200) scene = 0
        return false
    }

    private var scene = 0
    private val total = IntArray(AnimState.entries.size)
    private var act = 0

    private fun play(cast: Array<GltfCharacter>, frames: Int, seed: Int, scenes: Boolean = false, director: ((GameSession, Int) -> Boolean)? = null) {
        var act: SignatureStage? = null
        var session = GameSession(MatchConfig(target = 999, userControlled = director != null, seed = seed))
        val at = Array(6) { Vector3() }
        val ball = Vector3()
        val a = Vector3()
        val b = Vector3()
        val c = Vector3()
        val bones = Array(6) { FloatArray(4) }
        val feet = Array(6) { Array(2) { Vector3() } }
        val hands = Array(6) { Array(2) { Vector3() } }
        val stood = Array(6) { BooleanArray(2) }
        val seen = IntArray(AnimState.entries.size)
        var invalid = 0
        var broken = 0
        var placedAt = -9
        var dislocated = 0
        var elbow = 0f
        var knee = 0f
        var sunk = 0f
        var grips = 0
        var gripSum = 0f
        var gripWorst = 0f
        var worstGrip = ""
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
        var raised = 0
        var high = 0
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
            var moved = director?.invoke(session, n) ?: false
            if (scenes) {
                // Cada jugada de autor, varias veces por cada lado, con los botones del partido.
                if (n % ACT == 0) {
                    act = (1 + n / ACT % 7).let { SignatureStage(Signature.entries[it], n / ACT / 7, tired = it == 2 && n / ACT / 7 > 3) }
                    session = act.session
                    moved = true
                }
                act!!.tick()
            } else session.update(FRAME)
            ball.set(session.world.ball.prevPos).lerp(session.world.ball.pos, session.alpha)
            for (p in session.players) {
                at[p.index].set(p.prevPos).lerp(p.pos, session.alpha)
                cast[p.index].update(FRAME, session, p, at[p.index], ball)
            }
            if (moved) placedAt = n
            val placed = session.match.phaseTime < 0.05f || n < 3 || n - placedAt < 3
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
                    // La que pide el balón la pide él: arriba del todo tiene que verse por encima de la cabeza.
                    if (anim.calling > 0f && side == (if (p.handSide > 0f) 1 else 0)) {
                        if (anim.calling >= 1f) { raised++; if (anim.joint3d(Bone.HANDS[side], b).y - at[p.index].y > 1.75f) high++ }
                        continue
                    }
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
                    if (near > gripWorst) { gripWorst = near; worstGrip = "${anim.state}/${p.move} ${session.match.phase} ${session.handler.heldClock}" }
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
        println("    peor agarre en $worstGrip; $high de $raised cuadros pidiendo el balón con la mano por encima de la cabeza")
        verify(high >= raised * 0.9f) { "Solo $high de $raised manos llegan arriba al pedir el balón" }
        where.entries.sortedByDescending { it.value }.take(8).forEach { println("    ${it.key}: ${it.value}") }
        verify(invalid == 0) { "$invalid estados inválidos" }
        verify(broken == 0) { "$broken cuerpos con NaN" }
        verify(dislocated == 0) { "$dislocated dislocaciones" }
        verify(crosses == 0) { "$crosses brazos en cruz" }
        verify(sunk > -0.012f) { "Pies hundidos $sunk m" }
        verify(gripSum / max(grips, 1) < 0.04f) { "Balón a ${gripSum / grips} m de la palma" }
        verify(snaps <= frames / 300) { "$snaps tirones de mano" }
        for (s in AnimState.entries) total[s.ordinal] += seen[s.ordinal]
        if (frames > 5000 && !scenes) for (s in AnimState.entries) verify(total[s.ordinal] > 0) { "El estado $s no aparece nunca" }
        where.clear()
    }

    private companion object {
        const val FRAME = 1f / 60f

        /** Cuadros de cada jugada de autor. */
        const val ACT = 170
    }
}
