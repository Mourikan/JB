package com.jb.hoops3v3

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.JsonReader
import com.jb.hoops3v3.animation.Bone
import com.jb.hoops3v3.animation.MocapLibrary
import com.jb.hoops3v3.animation.MocapSet
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.MatchConfig
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.render.CourtTheme
import com.jb.hoops3v3.render.GltfCharacter
import com.jb.hoops3v3.render.GltfCharacterRenderer
import com.jb.hoops3v3.render.KitPainter
import com.jb.hoops3v3.render.StreetLook
import com.jb.hoops3v3.render.SunShadow
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min

/** Captura de movimiento: archivos, traslado al `.glb` y motion matching dentro de un partido. Necesita GL. */
class MocapTest(private val failures: MutableList<String>) {
    private val a = Vector3()
    private val q = Quaternion()

    private fun verify(ok: Boolean, message: () -> String) {
        if (!ok) failures.add(message())
    }

    fun run() {
        val library = files()
        val sun = SunShadow(512, 18f, 40f).apply { set(Color.WHITE, Vector3(-0.4f, -1f, -0.35f).nor()) }
        val renderer = GltfCharacterRenderer(sun, true)
        val cast = Array(6) {
            val look = if (it < 3) StreetLook.HOME[it] else StreetLook.rivals(CourtTheme.ROOFTOP)[it - 3]
            renderer.create(look, KitPainter.paint(look, it + 1, renderer.mask(look.gender)))
        }
        for (c in cast.take(2)) retarget(library, c)
        match(cast)
        cast.forEach { it.dispose() }
        renderer.dispose()
        sun.dispose()
    }

    private fun degrees(x: Quaternion, y: Quaternion) = 2f * acos(min(1f, abs(x.dot(y)))) * 57.29578f

    private fun files(): MocapLibrary {
        val from = System.nanoTime()
        val library = MocapLibrary { Gdx.files.internal("${MocapLibrary.FOLDER}/$it").readBytes() }
        val took = (System.nanoTime() - from) / 1e6
        val license = Gdx.files.internal("mocap/MOCAP_LICENSE.txt").readString()
        val index = JsonReader().parse(Gdx.files.internal("${MocapLibrary.FOLDER}/index.json")).get("clips")
        val before = Quaternion()
        var broken = 0
        var jumps = 0
        var worst = 0f
        var wild = 0
        for (clip in library.clips) {
            verify(clip.frames >= 30) { "${clip.id}: ${clip.frames} cuadros" }
            val line = license.lines().firstOrNull { it.startsWith(clip.id + " ") }
            verify(line != null && line.trim().split(Regex("\\s+"))[1].toInt() >= 60) { "${clip.id} no figura en la licencia con 60 cuadros capturados" }
            for (mirrored in listOf(false, true)) for (bone in 0 until MocapLibrary.BONES) for (n in 0 until clip.frames) {
                library.turn(clip, n.toFloat(), mirrored, bone, q)
                if (!q.x.isFinite() || !q.y.isFinite() || !q.z.isFinite() || !q.w.isFinite() || abs(q.len2() - 1f) > 1e-3f) broken++
                if (n > 0) {
                    val step = degrees(q, before)
                    worst = max(worst, step)
                    if (step > 90f) jumps++
                }
                before.set(q)
                // Codos y rodillas solo doblan hacia su lado.
                val sign = if (bone == Bone.L_FOREARM.ordinal || bone == Bone.R_FOREARM.ordinal) 1f else if (bone == Bone.L_SHIN.ordinal || bone == Bone.R_SHIN.ordinal) -1f else 0f
                if (sign != 0f && q.x * sign * (if (q.w < 0f) -1f else 1f) < -0.05f) wild++
            }
        }
        val finite = library.features.count { !it.isFinite() }
        println(
            "MoCap: ${library.clips.size} tomas, ${library.frames} cuadros a 30 FPS (mínimo ${library.clips.minOf { it.frames }}), carga ${"%.0f".format(took)} ms, " +
                "$broken cuaterniones rotos, $finite rasgos no finitos, $jumps giros de más de 90° por cuadro (máximo ${"%.1f".format(worst)}°), $wild articulaciones al revés"
        )
        println("  " + MocapSet.entries.joinToString { set -> "$set ${library.clips.count { it.set == set }}" })
        verify(index.size == library.clips.size && broken == 0 && finite == 0 && jumps == 0 && wild == 0) { "Capturas dañadas: $broken rotos, $jumps saltos, $wild al revés" }
        verify(took < 1500) { "La captura tarda $took ms en cargar" }
        for (set in MocapSet.entries) verify(library.clips.any { it.set == set }) { "Sin tomas de $set" }
        return library
    }

    /** Todas las tomas, del derecho y en espejo, sobre el esqueleto real del `.glb`. */
    private fun retarget(library: MocapLibrary, character: GltfCharacter) {
        val body = character.animator
        val origin = Vector3()
        val before = Array(Bone.entries.size) { Quaternion() }
        var frames = 0
        var lowest = 9f
        var worst = 0f
        var dislocated = 0
        var broken = 0
        var crossed = 0
        var bent = 0f
        val left = Vector3()
        val right = Vector3()
        for (clip in library.clips) for (mirrored in listOf(false, true)) for (n in 0 until clip.frames) {
            body.showcase(1f / 30f, clip, n.toFloat(), mirrored, origin, n == 0)
            frames++
            for (side in 0..1) lowest = min(lowest, body.sole(side))
            for (bone in Bone.entries) {
                val m = body.bones[bone].globalTransform
                if (m.`val`.any { !it.isFinite() }) broken++
                m.getRotation(q, true)
                if (n > 0) {
                    val step = degrees(q, before[bone.ordinal])
                    worst = max(worst, step)
                    if (step > 90f) dislocated++
                }
                before[bone.ordinal].set(q)
            }
            // Muslos: la cadera izquierda sigue a la izquierda de la derecha según la pelvis.
            body.joint3d(Bone.L_THIGH, left)
            body.joint3d(Bone.R_THIGH, right)
            body.bones[Bone.PELVIS].globalTransform.getRotation(q, true)
            body.joint3d(Bone.L_UPPER_ARM, a).sub(body.joint3d(Bone.R_UPPER_ARM, Vector3()))
            if (a.dot(left.sub(right)) < 0f) crossed++
            body.joint3d(Bone.HEAD, a)
            bent = max(bent, 1.85f - a.y)
        }
        println(
            "Retargeting ${body.bones[Bone.PELVIS].id}: $frames cuadros en el .glb, $broken matrices rotas, $dislocated dislocaciones (máximo ${"%.1f".format(worst)}° por cuadro), " +
                "hombros cruzados con la cadera $crossed, suela más baja ${"%.3f".format(lowest)} m, sockets de balón ${body.sockets.size}"
        )
        verify(broken == 0 && dislocated == 0 && crossed == 0) { "Retargeting: $broken rotas, $dislocated dislocaciones, $crossed cruzados" }
        verify(lowest >= -0.02f) { "Los pies atraviesan el suelo: $lowest m" }
        verify(body.sockets.size == 2 && body.sockets.all { it.hand.id.isNotEmpty() }) { "HandBallSocket sin mano" }
    }

    /** Un minuto y medio de 3v3: qué tomas suenan, cuánto cuesta buscarlas y si algún hueso da un salto. */
    private fun match(cast: Array<GltfCharacter>) {
        val session = GameSession(MatchConfig(target = 999, userControlled = false, seed = 44))
        val at = Array(6) { Vector3() }
        val ball = Vector3()
        val before = Array(6) { Array(Bone.entries.size) { Quaternion() } }
        val cuts = IntArray(6)
        val seen = HashMap<String, Int>()
        val sets = HashMap<MocapSet, Int>()
        val where = HashMap<String, Int>()
        var dislocated = 0
        var broken = 0
        var worst = 0f
        var lowest = 9f
        var captured = 0
        var bodies = 0
        var guard = 0f
        var guards = 0
        var spent = 0L
        val total = 5400
        for (n in 0 until total) {
            session.update(FRAME)
            ball.set(session.world.ball.prevPos).lerp(session.world.ball.pos, session.alpha)
            for (p in session.players) at[p.index].set(p.prevPos).lerp(p.pos, session.alpha)
            val from = System.nanoTime()
            for (p in session.players) cast[p.index].update(FRAME, session, p, at[p.index], ball)
            spent += System.nanoTime() - from
            for (p in session.players) {
                val body = cast[p.index].animator
                bodies++
                if (body.captured) {
                    captured++
                    seen.merge(body.motion.clip.id, 1, Int::plus)
                    sets.merge(body.motion.clip.set, 1, Int::plus)
                }
                val same = cuts[p.index] == body.play.cuts && n > 0
                cuts[p.index] = body.play.cuts
                for (bone in Bone.entries) {
                    val m = body.bones[bone].globalTransform
                    if (m.`val`.any { !it.isFinite() }) broken++
                    m.getRotation(q, true)
                    val step = degrees(q, before[p.index][bone.ordinal])
                    if (same) {
                        worst = max(worst, step)
                        if (step > 90f) {
                            dislocated++
                            where.merge("$bone ${p.move}/${body.play.upper}/${body.play.lower}", 1, Int::plus)
                        }
                    }
                    before[p.index][bone.ordinal].set(q)
                }
                if (p.grounded && !p.prone) for (side in 0..1) {
                    val sole = body.sole(side)
                    lowest = min(lowest, sole)
                    if (sole < -0.02f) where.merge("pie $side ${p.move}/${body.play.upper}/${body.play.lower}", 1, Int::plus)
                }
                if (p.input.body && p.grounded && body.captured && body.legsWeight < 0.05f && body.play.lower.name == "DEFENSE_STANCE_SLIDE" && p.moveTime > 0.4f) {
                    guard += body.joint3d(Bone.L_THIGH, a).y + body.joint3d(Bone.R_THIGH, a).y
                    guards += 2
                }
            }
        }
        val leaps = cast.sumOf { it.animator.motion.jumps }
        println(
            "Motion matching: $total cuadros de 3v3, captura en pantalla ${100 * captured / bodies} %, ${seen.size} tomas distintas, $leaps cambios (uno cada ${"%.2f".format(total / 60f * 6 / leaps)} s por jugador), " +
                "animar a los seis ${"%.2f".format(spent / 1e6 / total)} ms por cuadro"
        )
        println("  " + sets.entries.sortedByDescending { it.value }.joinToString { "${it.key} ${100 * it.value / captured} %" })
        println(
            "  $broken matrices rotas, $dislocated giros de más de 90° (máximo ${"%.1f".format(worst)}°), suela más baja ${"%.3f".format(lowest)} m, " +
                "caderas en MARCA a ${"%.2f".format(if (guards > 0) guard / guards else 0f)} m"
        )
        where.entries.sortedByDescending { it.value }.take(6).forEach { println("    ${it.key}: ${it.value}") }
        verify(broken == 0 && dislocated == 0) { "Partido: $broken matrices rotas y $dislocated dislocaciones" }
        verify(lowest >= -0.02f) { "En el partido un pie baja a $lowest m" }
        verify(100 * captured / bodies >= 75) { "La captura solo mueve el ${100 * captured / bodies} % de los cuadros" }
        verify(seen.size >= 30) { "Solo se usan ${seen.size} tomas" }
        verify(session.match.phase != Phase.OVER) { "El partido se acabó" }
    }

    private companion object {
        const val FRAME = 1f / 60f
    }
}
