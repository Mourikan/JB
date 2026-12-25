package com.jb.hoops3v3.animation

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Lo que el juego le pide al cuerpo en este instante, en el marco del jugador: x a la izquierda, z al frente. */
class MotionWish {
    /** Velocidad ahora y prevista a 0,2 y 0,4 s. */
    val now = Vector2()
    val soon = Vector2()
    val later = Vector2()

    /** Giro del frente en rad/s, positivo a la izquierda. */
    var turning = 0f

    /** Altura deseada de las caderas en metros sobre el tobillo apoyado; 0 si da igual. */
    var hips = 0f

    /** Mano que bota: 0 izquierda, 1 derecha, -1 ninguna. */
    var hand = -1

    /** Lo que cuesta usar cada tipo de toma; [NEVER] la descarta. */
    val price = FloatArray(MocapSet.entries.size)

    fun only(vararg sets: MocapSet) {
        price.fill(NEVER)
        for (s in sets) price[s.ordinal] = 0f
    }

    fun allow(set: MocapSet, cost: Float) {
        price[set.ordinal] = cost
    }

    companion object {
        const val NEVER = 1e9f
    }
}

/**
 * Motion matching ligero. Cada [PERIOD] segundos compara lo que pide el juego y la postura actual (dónde están los pies y a qué
 * velocidad van) con todos los cuadros de la captura, también en espejo, y salta al instante exacto que mejor continúa. El
 * salto no se ve: [Inertializer] conserva la inercia de cada articulación.
 *
 * También acepta posturas de fuera ([follow]) y tramos marcados por la acción ([act]), con la misma transición.
 */
class MotionMatchingEngine(private val library: MocapLibrary, stagger: Float = 0f) {
    /** Postura final: giros locales canónicos, caderas y tobillos en longitudes de pierna. */
    val turns = Array(BONES) { Quaternion() }
    val hips = Vector3()
    val feet = Array(2) { Vector3() }

    /** El pie pisa según la captura. */
    val planted = BooleanArray(2)

    /** Velocidad de la toma a su ritmo actual, m/s. */
    val velocity = Vector2()

    var clip: MocapClip = library.clips.first { it.set == MocapSet.IDLE }
        private set
    var time = 0f
        private set
    var mirrored = false
        private set
    var rate = 1f
        private set

    /** Saltos entre tomas y búsquedas hechas. */
    var jumps = 0
        private set
    var searches = 0
        private set

    private var source = Source.NONE
    private var action = -1

    /** Segundos desde el último salto. */
    private var age = 0f
    private var wait = stagger
    private val blend = Inertializer(BONES, 9)
    private val before = Array(BONES) { Quaternion() }
    private val hipsBefore = Vector3()
    private val feetBefore = Array(2) { Vector3() }
    private val raw = Array(BONES) { Quaternion() }
    private val rawHips = Vector3()
    private val rawFeet = Array(2) { Vector3() }
    private val last = Array(BONES) { Quaternion() }
    private val lastHips = Vector3()
    private val lastFeet = Array(2) { Vector3() }
    private val swap = Quaternion()
    private val speed = Vector2()
    private val query = FloatArray(MocapLibrary.FEATURES)
    private var bestFrame = -1
    private var bestCost = 0f
    private var bestMirror = false

    private enum class Source { NONE, MATCH, ACTION, OUTSIDE }

    /** Un cuadro de marcha, bote, defensa o espera. Con [cut] no hay postura anterior que respetar. */
    fun match(dt: Float, wish: MotionWish, cut: Boolean) {
        val fresh = cut || source != Source.MATCH
        advance(dt, wish)
        wait -= dt
        age += dt
        val over = time > clip.frames - 1 - TAIL
        val wrong = wish.price[clip.set.ordinal] >= MotionWish.NEVER
        if (fresh || over || wrong || wait <= 0f) {
            wait = PERIOD
            search(wish, fresh || over || wrong)
            if (bestFrame >= 0) {
                clip = library.clipOf(bestFrame)
                time = (bestFrame - clip.first).toFloat()
                mirrored = bestMirror
                pace(wish)
                jumps++
                age = 0f
                shift(dt, Source.MATCH, cut)
                return
            }
        }
        if (fresh) shift(dt, Source.MATCH, cut) else settle(dt, Source.MATCH)
    }

    /** Tramo dirigido: [frame] de la toma [id] lo marca la acción (carga, despegue, suelta, caída). */
    fun act(dt: Float, id: MocapClip, frame: Float, mirror: Boolean, cut: Boolean) {
        val key = id.first * 2 + if (mirror) 1 else 0
        val fresh = cut || source != Source.ACTION || action != key
        action = key
        rate = if (fresh || dt < 1e-5f) 1f else MathUtils.clamp((frame - time) / (dt * MocapLibrary.FPS), 0f, 3f)
        clip = id
        time = frame
        mirrored = mirror
        library.velocity(clip, time, mirrored, velocity)
        if (fresh) shift(dt, Source.ACTION, cut) else settle(dt, Source.ACTION)
    }

    /** Postura que no sale de la captura: la escribe [pose] en giros locales, caderas y tobillos. */
    fun follow(dt: Float, cut: Boolean, changed: Boolean, pose: (Array<Quaternion>, Vector3, Array<Vector3>) -> Unit) {
        val fresh = cut || changed || source != Source.OUTSIDE
        pose(raw, rawHips, rawFeet)
        velocity.setZero()
        planted.fill(false)
        if (fresh) {
            // Sin pasado propio, se supone que venía quieta.
            for (i in 0 until BONES) last[i].set(raw[i])
            lastHips.set(rawHips)
            for (side in 0..1) lastFeet[side].set(rawFeet[side])
            source = Source.OUTSIDE
            start(dt, cut)
        }
        publish(dt)
    }

    // ---------------------------------------------------------------- reproducción

    private fun advance(dt: Float, wish: MotionWish) {
        pace(wish)
        time += dt * MocapLibrary.FPS * rate
    }

    /** El reloj de la toma va al paso del jugador: a más metros por segundo, más cadencia. */
    private fun pace(wish: MotionWish) {
        library.velocity(clip, time, mirrored, speed)
        val captured = speed.len()
        val real = wish.now.len()
        rate = if (captured > SLOW && real > SLOW) MathUtils.clamp(real / captured, SLOWEST, FASTEST) else 1f
        velocity.set(speed).scl(rate)
    }

    private fun read(at: Float, turns: Array<Quaternion>, hips: Vector3, feet: Array<Vector3>) {
        for (i in 0 until BONES) library.turn(clip, at, mirrored, i, turns[i])
        library.hips(clip, at, mirrored, hips)
        for (side in 0..1) library.foot(clip, at, mirrored, side, feet[side])
        if (source != Source.ACTION) return
        // La altura del salto la pone la física: aquí el cuerpo se queda a ras de suelo.
        val lift = max(min(feet[0].y, feet[1].y) - TIPTOE, 0f)
        hips.y -= lift
        for (side in 0..1) feet[side].y -= lift
    }

    private fun shift(dt: Float, to: Source, cut: Boolean) {
        source = to
        read(time, raw, rawHips, rawFeet)
        read(time - dt * MocapLibrary.FPS * rate, last, lastHips, lastFeet)
        touch()
        start(dt, cut)
        publish(dt)
    }

    private fun settle(dt: Float, to: Source) {
        source = to
        read(time, raw, rawHips, rawFeet)
        touch()
        publish(dt)
    }

    private fun touch() {
        for (side in 0..1) planted[side] = library.planted(clip, time, mirrored, side)
    }

    private fun start(dt: Float, cut: Boolean) {
        if (cut || dt < 1e-5f) {
            blend.reset()
            return
        }
        // Cuanto más lejos queda la postura nueva, más despacio se llega.
        var gap = 0f
        for (i in 0 until BONES) gap += 1f - abs(turns[i].dot(raw[i]))
        val span = MathUtils.lerp(Inertializer.SHORTEST, Inertializer.LONGEST, MathUtils.clamp(gap / BONES * 16f, 0f, 1f))
        for (i in 0 until BONES) blend.turn(i, turns[i], before[i], raw[i], last[i], dt, span)
        scalars(0, hips, hipsBefore, rawHips, lastHips, dt, span)
        for (side in 0..1) scalars(3 + 3 * side, feet[side], feetBefore[side], rawFeet[side], lastFeet[side], dt, span)
        blend.begin()
    }

    private fun scalars(at: Int, shown: Vector3, before: Vector3, now: Vector3, previous: Vector3, dt: Float, span: Float) {
        blend.scalar(at, shown.x, before.x, now.x, previous.x, dt, span)
        blend.scalar(at + 1, shown.y, before.y, now.y, previous.y, dt, span)
        blend.scalar(at + 2, shown.z, before.z, now.z, previous.z, dt, span)
    }

    private fun publish(dt: Float) {
        if (dt < 1e-5f && !blend.active) return
        blend.step(dt)
        for (i in 0 until BONES) {
            before[i].set(turns[i])
            blend.apply(i, swap.set(raw[i]))
            turns[i].set(swap)
        }
        hipsBefore.set(hips)
        hips.set(rawHips).add(blend.rest(0), blend.rest(1), blend.rest(2))
        for (side in 0..1) {
            feetBefore[side].set(feet[side])
            val at = 3 + 3 * side
            feet[side].set(rawFeet[side]).add(blend.rest(at), blend.rest(at + 1), blend.rest(at + 2))
        }
    }

    // ---------------------------------------------------------------- búsqueda

    /** Mejor cuadro para seguir, o -1 si lo que suena ya es tan bueno. [forced]: hay que saltar sí o sí. */
    private fun search(wish: MotionWish, forced: Boolean) {
        searches++
        val f = library.features
        val here = (clip.first + MathUtils.clamp(MathUtils.round(time), 0, clip.frames - 1)) * F
        // La postura de partida es la que se ve, no la de la toma: así dos saltos seguidos también encajan.
        val twin = if (mirrored) 1 else 0
        if (source == Source.MATCH || source == Source.ACTION) {
            for (side in 0..1) {
                val from = here + 3 * (side xor twin)
                val sign = if (mirrored) -1f else 1f
                query[3 * side] = f[from] * sign
                query[3 * side + 1] = f[from + 1]
                query[3 * side + 2] = f[from + 2]
                query[6 + 3 * side] = f[from + 6] * sign * rate
                query[7 + 3 * side] = f[from + 7] * rate
                query[8 + 3 * side] = f[from + 8] * rate
            }
        } else for (side in 0..1) {
            feet[side].let {
                query[3 * side] = it.x * MocapLibrary.LEG
                query[3 * side + 1] = it.y * MocapLibrary.LEG
                query[3 * side + 2] = it.z * MocapLibrary.LEG
            }
            for (k in 0..2) query[6 + 3 * side + k] = 0f
        }
        query[12] = wish.hips
        query[13] = wish.now.x
        query[14] = wish.now.y
        query[15] = wish.soon.x
        query[16] = wish.soon.y
        query[17] = wish.turning * 0.2f
        query[18] = wish.later.x
        query[19] = wish.later.y
        query[20] = wish.turning * 0.4f
        bestFrame = -1
        bestCost = Float.MAX_VALUE
        val stay = if (forced) Float.MAX_VALUE else cost(here, mirrored, wish, Float.MAX_VALUE) + price(clip, here / F, mirrored, wish)
        // Cambiar de toma tiene que merecer la pena, y más si se acaba de cambiar: un paso empezado se termina.
        val young = 1f - MathUtils.clamp(age / SETTLED, 0f, 1f)
        bestCost = if (forced) Float.MAX_VALUE else stay * (KEEP - 0.25f * young) - MARGIN - YOUNG * young
        for (c in library.clips) {
            if (wish.price[c.set.ordinal] >= MotionWish.NEVER) continue
            val end = c.first + c.frames - LEAD
            for (mirror in 0..1) {
                val flipped = mirror == 1
                for (frame in c.first + 1 until end) {
                    if (c === clip && flipped == mirrored && abs(frame * F - here) < NEAR * F && !forced) continue
                    val extra = price(c, frame, flipped, wish)
                    if (extra >= bestCost) continue
                    val total = extra + cost(frame * F, flipped, wish, bestCost - extra)
                    if (total < bestCost) {
                        bestCost = total
                        bestFrame = frame
                        bestMirror = flipped
                    }
                }
            }
        }
    }

    private fun price(c: MocapClip, frame: Int, flipped: Boolean, wish: MotionWish): Float {
        var p = wish.price[c.set.ordinal]
        if (wish.hand >= 0) {
            val bounce = library.marks(frame) shr 2 and 3
            val wanted = 1 shl (if (flipped) 1 - wish.hand else wish.hand)
            p += if (bounce and wanted != 0) 0f else if (bounce == 0) NO_HAND else WRONG_HAND
        }
        return p
    }

    /** Distancia al cuadrado entre lo pedido y el cuadro que empieza en [at]; deja de sumar al pasar de [most]. */
    private fun cost(at: Int, flipped: Boolean, wish: MotionWish, most: Float): Float {
        val f = library.features
        val s = if (flipped) -1f else 1f
        var sum = 0f
        var d = f[at + 13] * s - query[13]
        sum += V_NOW * d * d
        d = f[at + 14] - query[14]
        sum += V_NOW * d * d
        d = f[at + 15] * s - query[15]
        sum += V_SOON * d * d
        d = f[at + 16] - query[16]
        sum += V_SOON * d * d
        if (sum >= most) return sum
        d = f[at + 18] * s - query[18]
        sum += V_LATER * d * d
        d = f[at + 19] - query[19]
        sum += V_LATER * d * d
        d = f[at + 17] * s - query[17]
        sum += YAW_SOON * d * d
        d = f[at + 20] * s - query[20]
        sum += YAW_LATER * d * d
        if (wish.hips > 0f) {
            d = f[at + 12] - query[12]
            sum += HEIGHT * d * d
        }
        if (sum >= most) return sum
        for (side in 0..1) {
            val from = at + 3 * (if (flipped) 1 - side else side)
            val q = 3 * side
            d = f[from] * s - query[q]
            sum += FOOT * d * d
            d = f[from + 1] - query[q + 1]
            sum += FOOT * d * d
            d = f[from + 2] - query[q + 2]
            sum += FOOT * d * d
            d = f[from + 6] * s - query[q + 6]
            sum += FOOT_V * d * d
            d = f[from + 7] - query[q + 7]
            sum += FOOT_V * d * d
            d = f[from + 8] - query[q + 8]
            sum += FOOT_V * d * d
        }
        return sum
    }

    /** Lo que se aleja la velocidad de la toma de la pedida: ángulo en radianes, positivo si hay que ir más a la izquierda. */
    fun drift(wish: MotionWish): Float {
        if (velocity.len2() < 0.16f || wish.now.len2() < 0.16f) return 0f
        val cross = velocity.y * wish.now.x - velocity.x * wish.now.y
        return MathUtils.atan2(cross, velocity.dot(wish.now))
    }

    /** Zancada que falta o sobra después de ajustar la cadencia. */
    fun stretch(wish: MotionWish): Float {
        val v = sqrt(velocity.len2())
        return if (v < SLOW || wish.now.len2() < SLOW * SLOW) 1f else MathUtils.clamp(wish.now.len() / v, 0.55f, 1.45f)
    }

    companion object {
        /** Segundos entre búsquedas. */
        const val PERIOD = 0.08f
        private val BONES = MocapLibrary.BONES
        private const val F = MocapLibrary.FEATURES

        /** Cuadros finales que no se tocan y mínimo que ha de quedar por delante al entrar. */
        private const val TAIL = 2
        private const val LEAD = 9
        private const val NEAR = 6
        private const val KEEP = 0.75f
        private const val MARGIN = 0.10f

        /** Lo que tarda una toma en poder cambiarse por poca cosa y lo que se le perdona recién empezada. */
        private const val SETTLED = 0.45f
        private const val YOUNG = 0.45f

        /** Altura del tobillo, en piernas, con el pie de puntillas en el suelo. */
        private const val TIPTOE = 0.10f
        private const val SLOW = 0.3f
        private const val SLOWEST = 0.75f
        private const val FASTEST = 1.3f

        private const val V_NOW = 1.0f
        private const val V_SOON = 1.2f
        private const val V_LATER = 0.6f
        private const val YAW_SOON = 1.5f
        private const val YAW_LATER = 1.0f
        private const val HEIGHT = 12f
        private const val FOOT = 3.5f
        private const val FOOT_V = 0.05f
        private const val NO_HAND = 0.35f
        private const val WRONG_HAND = 1.6f
    }
}
