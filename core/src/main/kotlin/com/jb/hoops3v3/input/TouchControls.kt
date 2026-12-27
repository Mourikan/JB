package com.jb.hoops3v3.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.utils.TimeUtils
import com.jb.hoops3v3.gameplay.ClutchKind
import com.jb.hoops3v3.gameplay.ClutchWindow
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Phase
import com.jb.hoops3v3.gameplay.Player
import kotlin.math.min

/**
 * Joystick flotante en la mitad izquierda y botones en arco alrededor del pulgar derecho, apoyado en el ancla. En ataque:
 * PASE (ancla), TIRO, FINTA y TABLERO; sin balón: MARCA (ancla), SALTO y ROBO, que también salen deslizando el dedo desde
 * MARCA ([DefenseSwipeController]). Quién se maneja lo decide el juego solo.
 * Los tamaños siguen la densidad física de la pantalla y ninguna zona táctil pisa a otra.
 * Coordenadas virtuales con y hacia arriba.
 */
class TouchControls(var session: GameSession, private val onPause: () -> Unit) : InputAdapter() {
    var width = 1280f
        private set
    private var pixelsToVirtual = 1f

    /** Escala física de los controles: 1 en un móvil corriente, menos en una tableta. */
    var size = 1f
        private set
    val stickRadius: Float get() = STICK_RADIUS * size
    val anchorRadius: Float get() = BASE_RADIUS * 1.25f * size
    val actionRadius: Float get() = BASE_RADIUS * 0.95f * size
    val satelliteRadius: Float get() = BASE_RADIUS * 0.78f * size
    val pauseRadius: Float get() = PAUSE_RADIUS * size

    /** Posición del joystick en reposo. */
    val stickHome = Vector2()

    val stickOrigin = Vector2()
    val stickKnob = Vector2()

    /** Vector del joystick: x derecha, y adelante, magnitud 0..1. */
    val stick = Vector2()

    /** PASE / MARCA. */
    val anchorCenter = Vector2()

    /** TIRO / SALTO. */
    val actionCenter = Vector2()

    /** FINTA / ROBO. */
    val feintCenter = Vector2()

    /** TABLERO: solo existe mientras [boardVisible]. */
    val boardCenter = Vector2()
    val pauseCenter = Vector2()

    private var stickPointer = NONE
    private var anchorPointer = NONE
    private var actionPointer = NONE
    private var feintPointer = NONE
    private var boardPointer = NONE
    private var actionDownNanos = 0L

    /** Segundos reales que el juego no ha vivido (imagen congelada, cámara lenta) y cuántos iban al pulsar. */
    private var skipped = 0f
    private var skippedBefore = 0f

    /** Anillo del duelo tal como se dibuja; radio cero si no hay. Tocarlo vale igual que su botón. */
    val ringCenter = Vector2()
    var ringRadius = 0f

    /** El ancla pulsada como MARCA; un PASE mantenido nunca se convierte en marca. */
    val defense = DefenseSwipeController()

    /** Jugador al que pertenece la pulsación de TIRO / SALTO en curso y la del deslizamiento. */
    private var actionOwner: Player? = null
    private var swipeOwner: Player? = null
    private var swipeNanos = 0L

    private var wasAttacking = false
    private var wasLive = false

    /** TIRO pulsado con el pase aún en el aire: se arma en cuanto el balón llega a las manos. */
    private var catchAndShoot = false

    val stickActive: Boolean get() = stickPointer != NONE
    val anchorPressed: Boolean get() = anchorPointer != NONE || defense.active
    val actionPressed: Boolean get() = actionPointer != NONE
    val feintPressed: Boolean get() = feintPointer != NONE
    val boardPressed: Boolean get() = boardPointer != NONE

    /** El usuario ataca: con balón, o recibiendo un pase que ya viaja. */
    val attacking: Boolean get() = session.controlled?.let { session.attacking(it.team) } ?: false

    /** MARCA mantenida. */
    val guardHeld: Boolean get() = defense.guarding && !attacking

    val boardVisible: Boolean get() = session.controlled?.let { session.aerial.canLob(it) } ?: false

    fun resize(pixelWidth: Int, pixelHeight: Int) {
        pixelsToVirtual = HEIGHT / pixelHeight
        width = pixelWidth * pixelsToVirtual
        // Unidades virtuales que ocupa un dp; el diseño está pensado para un móvil de 411 dp de alto.
        val dp = Gdx.graphics.density * pixelsToVirtual
        size = (if (dp > 0f) dp / DESIGN_DP else 1f).coerceIn(0.60f, 1.12f)
        val edge = width - Gdx.graphics.safeInsetRight * pixelsToVirtual
        stickHome.set(Gdx.graphics.safeInsetLeft * pixelsToVirtual + 178f * size, 172f * size)
        // Arco alrededor del pulgar derecho apoyado en la esquina.
        fun place(at: Vector2, fromEdge: Float, up: Float) = at.set(edge - fromEdge * size, up * size)
        place(anchorCenter, 130f, 124f)
        place(actionCenter, 108f, 318f)
        place(feintCenter, 310f, 100f)
        place(boardCenter, 276f, 242f)
        pauseCenter.set(edge - 60f * size, HEIGHT - 52f * size)
        releaseAll()
    }

    /** El reloj real ha corrido [seconds] más que el del juego: una pulsación en curso no los cuenta. */
    fun missed(seconds: Float) {
        skipped += seconds
    }

    private fun heldTime() = (Gdx.input.currentEventTime - actionDownNanos) * 1e-9f - (skipped - skippedBefore)

    /**
     * Toque durante un duelo. Al bloqueo y al rebote se responde con el anillo, SALTO o cualquier punto de la mitad derecha;
     * al robo, solo con el anillo o ROBO: tocar otra cosa no puede hacer picar en una finta.
     */
    private fun duelTap(x: Float, y: Float): Boolean {
        val clutch = session.clutch
        val kind = clutch.kind ?: return false
        if (kind == ClutchKind.PRESSURE) return false
        val onRing = ringRadius > 0f && ringCenter.dst(x, y) < ringRadius * RING_SLOP
        val onButton = if (kind.trap) hits(feintCenter, satelliteRadius, x, y) else hits(actionCenter, actionRadius, x, y)
        val anywhere = !kind.trap && x >= width * 0.5f && clutch.shown > ClutchWindow.REFLEX
        return (onRing || onButton || anywhere) && session.tapClutch()
    }

    /** Suelta todo sin disparar (pausa, cambio de superficie). */
    fun releaseAll() {
        if (actionPressed && !catchAndShoot) actionOwner?.let { session.cancelPress(it) }
        dropSwipe()
        actionOwner = null
        wasAttacking = false
        wasLive = false
        stickPointer = NONE
        anchorPointer = NONE
        actionPointer = NONE
        feintPointer = NONE
        boardPointer = NONE
        catchAndShoot = false
        stick.setZero()
    }

    override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (session.match.phase == Phase.OVER) return true
        // Un identificador que se repite sin haberse levantado: la suelta anterior se perdió.
        if (owns(pointer)) touchCancelled(screenX, screenY, pointer, button)
        val x = screenX * pixelsToVirtual
        val y = HEIGHT - screenY * pixelsToVirtual
        if (pauseCenter.dst(x, y) < pauseRadius * 1.6f) {
            onPause()
            return true
        }
        // Al día antes de leer el toque: si no, el primer MARCA tras un cambio de posesión se perdería.
        watchPossession()
        val me = session.controlled ?: return true
        if (duelTap(x, y)) return true
        if (x < width * 0.5f) {
            if (stickPointer == NONE) {
                stickPointer = pointer
                // Sobre el joystick en reposo la dirección cuenta desde el primer toque; fuera, el origen va al dedo.
                if (stickHome.dst(x, y) < stickRadius * 1.25f) stickOrigin.set(stickHome) else stickOrigin.set(x, y)
                steer(x, y)
            }
            return true
        }
        when {
            hits(anchorCenter, anchorRadius, x, y) -> if (!anchorPressed) {
                if (attacking) {
                    anchorPointer = pointer
                    if (session.hasBall(me)) session.pressPass(me)
                } else defense.begin(pointer, x, y, anchorCenter, anchorRadius, actionCenter, feintCenter)
            }
            hits(actionCenter, actionRadius, x, y) -> if (actionPointer == NONE) {
                actionPointer = pointer
                actionDownNanos = Gdx.input.currentEventTime
                skippedBefore = skipped
                catchAndShoot = attacking && !session.hasBall(me)
                actionOwner = me
                if (!catchAndShoot) session.pressPrimary(me)
            }
            hits(feintCenter, satelliteRadius, x, y) -> if (feintPointer == NONE) {
                feintPointer = pointer
                if (session.hasBall(me) || !attacking) session.pressSecondary(me)
            }
            boardVisible && hits(boardCenter, satelliteRadius, x, y) -> {
                boardPointer = pointer
                session.pressLob(me)
            }
        }
        return true
    }

    private fun hits(center: Vector2, radius: Float, x: Float, y: Float) = center.dst(x, y) < radius * TOUCH_SLOP

    /** Cada cuadro, antes de simular: traslada lo que sigue pulsado al jugador que se maneja ahora. */
    fun apply(me: Player) {
        watchPossession()
        val guard = guardHeld
        // Botando casi parado con un rival encima, el cuerpo protege el balón sin necesidad de otro botón.
        val shielding = session.hasBall(me) && me.hasDribbled && stick.len2() < SHIELD_STICK * SHIELD_STICK &&
            session.openness(me) < SHIELD_RANGE
        me.input.lock = guard
        me.input.body = guard || shielding
        if (!catchAndShoot) return
        if (session.hasBall(me) && me.balanced) {
            catchAndShoot = false
            actionDownNanos = TimeUtils.nanoTime()
            skippedBefore = skipped
            actionOwner = me
            session.pressPrimary(me)
        } else if (!attacking) catchAndShoot = false
    }

    private fun owns(pointer: Int) = pointer == stickPointer || pointer == anchorPointer || pointer == defense.pointer ||
        pointer == actionPointer || pointer == feintPointer || pointer == boardPointer

    /** Robo, saque, canasta o falta: el gesto a medias pertenecía a la jugada anterior. */
    private fun watchPossession() {
        val now = attacking
        val live = session.match.phase == Phase.LIVE_PLAY
        if (now && !wasAttacking || wasLive && !live) dropSwipe()
        wasAttacking = now
        wasLive = live
    }

    private fun swipe(pointer: Int, x: Float, y: Float) {
        val before = defense.fired
        val gesture = defense.drag(pointer, x, y)
        // De vuelta en MARCA antes de tiempo: ni salto ni falta.
        if (before == DefenseSwipeController.Gesture.BLOCK && defense.fired == DefenseSwipeController.Gesture.NONE) {
            swipeOwner?.guardPress = -1f
        }
        val me = session.controlled ?: return
        if (attacking) return
        when (gesture) {
            DefenseSwipeController.Gesture.BLOCK -> {
                swipeOwner = me
                swipeNanos = Gdx.input.currentEventTime
                me.input.lock = false
                me.input.body = false
                session.pressPrimary(me)
            }
            DefenseSwipeController.Gesture.STEAL -> {
                me.input.lock = false
                me.input.body = false
                session.pressSecondary(me)
            }
            DefenseSwipeController.Gesture.NONE -> Unit
        }
    }

    private fun endSwipe() {
        val owner = swipeOwner
        if (owner != null && defense.fired == DefenseSwipeController.Gesture.BLOCK && owner.guardPress >= 0f) {
            session.releasePrimary(owner, (Gdx.input.currentEventTime - swipeNanos) * 1e-9f)
        }
        swipeOwner = null
        defense.reset()
    }

    private fun dropSwipe() {
        swipeOwner?.guardPress = -1f
        swipeOwner = null
        defense.reset()
    }

    override fun keyDown(keycode: Int): Boolean {
        if (keycode != Input.Keys.BACK && keycode != Input.Keys.ESCAPE) return false
        onPause()
        return true
    }

    override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
        val x = screenX * pixelsToVirtual
        val y = HEIGHT - screenY * pixelsToVirtual
        if (pointer == stickPointer) steer(x, y)
        else if (pointer == defense.pointer) swipe(pointer, x, y)
        return true
    }

    private fun steer(x: Float, y: Float) {
        val reach = stickRadius
        stickKnob.set(x, y)
        stick.set(stickKnob).sub(stickOrigin)
        val length = stick.len()
        if (length < reach * DEAD_ZONE) {
            stick.setZero()
            return
        }
        // El origen sigue al dedo para que invertir la dirección sea inmediato.
        if (length > reach) stickOrigin.set(stickKnob).mulAdd(stick, -reach / length)
        // A dos tercios del recorrido ya se corre a tope.
        val power = min((length / reach - DEAD_ZONE) / (FULL_SPEED - DEAD_ZONE), 1f)
        stick.scl(power / length)
    }

    override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        if (pointer == actionPointer && !catchAndShoot) {
            actionOwner?.let { session.releasePrimary(it, heldTime()) }
        }
        lift(pointer)
        return true
    }

    override fun touchCancelled(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
        // El sistema se quedó con el dedo: no hubo suelta, así que el tiro no puede quedarse cargando.
        if (pointer == actionPointer && !catchAndShoot) actionOwner?.let { session.cancelPress(it) }
        if (pointer == defense.pointer) dropSwipe()
        lift(pointer)
        return true
    }

    private fun lift(pointer: Int) {
        when (pointer) {
            stickPointer -> {
                stickPointer = NONE
                stick.setZero()
            }
            anchorPointer -> anchorPointer = NONE
            defense.pointer -> endSwipe()
            actionPointer -> {
                actionPointer = NONE
                actionOwner = null
                catchAndShoot = false
            }
            feintPointer -> feintPointer = NONE
            boardPointer -> boardPointer = NONE
        }
    }

    companion object {
        const val HEIGHT = 720f
        private const val STICK_RADIUS = 98f
        private const val BASE_RADIUS = 76f
        private const val PAUSE_RADIUS = 30f
        private const val TOUCH_SLOP = 1.12f
        private const val RING_SLOP = 1.35f
        private const val SHIELD_STICK = 0.35f
        private const val SHIELD_RANGE = 1.2f
        private const val DEAD_ZONE = 0.05f
        private const val FULL_SPEED = 0.68f
        private const val DESIGN_DP = 720f / 411f
        private const val NONE = -1
    }
}
