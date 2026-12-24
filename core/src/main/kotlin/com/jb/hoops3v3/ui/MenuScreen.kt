package com.jb.hoops3v3.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.math.MathUtils
import com.jb.hoops3v3.career.CareerProgress
import com.jb.hoops3v3.career.CareerStage
import com.jb.hoops3v3.career.Skill
import com.jb.hoops3v3.gameplay.Attributes
import com.jb.hoops3v3.render.Palette

/** Resultado de un partido para la pantalla final. [stage] = -1 en partido rápido. */
class MatchResult(val mine: Int, val theirs: Int, val won: Boolean, val stage: Int, val reward: Int, val champion: Boolean)

/** Menús sobre la cancha en vivo: principal, partido rápido, carrera, pausa y resultado. */
class MenuScreen(private val ui: UiCanvas, private val input: UiInput, private val career: CareerProgress) {
    enum class Page { MAIN, QUICK, CAREER, RESULT, PAUSE }

    interface Listener {
        fun onQuickMatch(target: Int)
        fun onCareerMatch(stage: Int)
        fun onResume()
        fun onQuit()
        fun onRematch()
        fun onExit()
    }

    var page = Page.MAIN
        private set
    var result: MatchResult? = null
        private set
    private var age = 0f
    private var target = 11
    private var stage = career.next

    /** Entrada suave de cada página, 0..1. */
    private var ease = 0f

    fun open(next: Page) {
        page = next
        age = 0f
        ease = 0f
        input.clear()
        if (next == Page.CAREER) stage = career.next
    }

    fun showResult(value: MatchResult) {
        result = value
        open(Page.RESULT)
    }

    fun render(dt: Float, listener: Listener) {
        age += dt
        val t = MathUtils.clamp(age / 0.28f, 0f, 1f)
        ease = 1f - (1f - t) * (1f - t) * (1f - t)
        when (page) {
            Page.MAIN -> main(listener)
            Page.QUICK -> quick(listener)
            Page.CAREER -> career(listener)
            Page.RESULT -> result(listener)
            Page.PAUSE -> pause(listener)
        }
        input.endFrame()
    }

    private val left: Float get() = ui.insetLeft + 64f

    // ---------------------------------------------------------------- páginas

    private fun main(listener: Listener) {
        if (input.back) {
            listener.onExit()
            return
        }
        val x = left - 40f * (1f - ease)
        shadeLeft(640f)
        title(x)
        if (button(x, 322f, 470f, 96f, "PARTIDO RÁPIDO 3v3", "Sin reloj, a los puntos que elijas", Palette.CORAL, Palette.IVORY)) open(Page.QUICK)
        val detail = if (career.champion) "Campeón de la calle" else CareerStage.ALL[career.next].title
        if (button(x, 206f, 470f, 96f, "MODO CARRERA", detail, Palette.SUN_YELLOW, Palette.INK)) open(Page.CAREER)
        ui.text("CAMPEONATO CALLEJERO", x + 6f, 168f, 18f, Palette.IVORY, 0.75f * ease)
        streetPoints(x + 6f, 122f)
    }

    private fun title(x: Float) {
        ui.text("STREET", x + 4f, 606f, 98f, Palette.INK, 0.45f * ease)
        ui.text("STREET", x, 611f, 98f, Palette.IVORY, ease)
        ui.text("HOOPS", x + 4f, 509f, 98f, Palette.INK, 0.45f * ease)
        val w = ui.text("HOOPS", x, 514f, 98f, Palette.CORAL, ease)
        ui.panel(x + w + 18f, 488f, 116f, 54f, 27f, Palette.SUN_YELLOW, ease)
        ui.text("3v3", x + w + 76f, 515f, 38f, Palette.INK, ease, Align.CENTER)
    }

    private fun quick(listener: Listener) {
        if (input.back) {
            open(Page.MAIN)
            return
        }
        val x = left - 40f * (1f - ease)
        shadeLeft(640f)
        header(x, "PARTIDO RÁPIDO 3v3")
        ui.text("LÍMITE DE PUNTOS", x + 4f, 520f, 24f, Palette.IVORY, 0.85f * ease)
        for ((i, value) in TARGETS.withIndex()) {
            val cx = x + i * 118f
            val selected = value == target
            val fill = if (selected) Palette.SUN_YELLOW else Palette.INK
            ui.panel(cx, 388f, 104f, 104f, 30f, fill, (if (selected) 1f else 0.55f) * ease)
            ui.border(cx, 388f, 104f, 104f, 30f, 3f, Palette.IVORY, (if (selected) 1f else 0.45f) * ease)
            ui.text(value.toString(), cx + 52f, 440f, 48f, if (selected) Palette.INK else Palette.IVORY, ease, Align.CENTER)
            if (input.clicked(cx, 388f, 104f, 104f)) target = value
        }
        ui.text("Canasta 1 · Triple 2 · Sin reloj de partido", x + 4f, 350f, 18f, Palette.IVORY, 0.75f * ease)
        if (button(x, 206f, 458f, 104f, "JUGAR", "", Palette.CORAL, Palette.IVORY)) listener.onQuickMatch(target)
        if (ghost(x, 118f, 200f, 62f, "VOLVER")) open(Page.MAIN)
    }

    private fun career(listener: Listener) {
        if (input.back) {
            open(Page.MAIN)
            return
        }
        ui.rect(0f, 0f, ui.width, UiCanvas.HEIGHT, Palette.INK, 0.50f * ease)
        val x = left
        header(x, "CAMPEONATO CALLEJERO")
        val right = ui.width - ui.insetRight - 64f
        streetPoints(right - 190f, 642f)
        val gap = 24f
        val leftWidth = (right - x - gap) * 0.52f
        val rowHeight = 100f
        for ((i, item) in CareerStage.ALL.withIndex()) stageRow(i, item, x, 488f - i * (rowHeight + 12f), leftWidth, rowHeight)

        val px = x + leftWidth + gap
        val pw = right - px
        ui.panel(px, 152f, pw, 436f, 30f, Palette.INK, 0.62f * ease)
        ui.border(px, 152f, pw, 436f, 30f, 2.5f, Palette.IVORY, 0.30f * ease)
        ui.text("TU JUGADOR", px + 28f, 554f, 24f, Palette.SUN_YELLOW, ease)
        for ((i, skill) in Skill.entries.withIndex()) skillRow(skill, px + 28f, 488f - i * 92f, pw - 56f)

        if (ghost(x, 50f, 200f, 70f, "VOLVER")) open(Page.MAIN)
        val label = "JUGAR A ${CareerStage.ALL[stage].target} PTS"
        if (button(right - 420f, 42f, 420f, 86f, label, "", Palette.CORAL, Palette.IVORY)) listener.onCareerMatch(stage)
    }

    private fun stageRow(i: Int, item: CareerStage, x: Float, y: Float, w: Float, h: Float) {
        val open = career.unlocked(i)
        val selected = i == stage
        val won = i < career.cleared
        val held = open && input.held(x, y, w, h)
        ui.panel(x, y, w, h, 28f, if (selected) item.theme.paintA else Palette.INK, (if (selected) 0.95f else if (held) 0.8f else 0.58f) * ease)
        ui.border(x, y, w, h, 28f, if (selected) 3.5f else 2.5f, Palette.IVORY, (if (selected) 1f else 0.28f) * ease)
        val alpha = (if (open) 1f else 0.45f) * ease
        val ink = if (selected && luminance(item.theme.paintA) > 0.55f) Palette.INK else Palette.IVORY
        ui.text(item.title, x + 26f, y + h * 0.64f, 28f, ink, alpha, maxWidth = w - 200f)
        // Muestra de los colores del rival.
        ui.circle(x + 36f, y + h * 0.27f, 9f, item.theme.rivalMain, alpha)
        ui.circle(x + 58f, y + h * 0.27f, 9f, item.theme.rivalAccent, alpha)
        ui.text("A ${item.target} PTS", x + 80f, y + h * 0.27f, 18f, ink, 0.85f * alpha)
        val state = if (won) "GANADA" else if (open) "+${item.reward} SP" else "BLOQUEADA"
        ui.text(state, x + w - 26f, y + h * 0.5f, 22f, if (won && !selected) Palette.GOOD else ink, alpha, Align.RIGHT)
        if (open && input.clicked(x, y, w, h)) stage = i
    }

    private fun skillRow(skill: Skill, x: Float, y: Float, w: Float) {
        val level = career.level(skill)
        ui.text(skill.label, x, y + 12f, 22f, Palette.IVORY, ease)
        ui.text(skill.effect, x, y - 38f, 16f, Palette.IVORY, 0.6f * ease, maxWidth = w - 100f)
        val barWidth = (w - 100f) / Attributes.MAX
        for (i in 0 until Attributes.MAX) {
            val filled = i < level
            ui.panel(x + i * barWidth, y - 20f, barWidth - 5f, 14f, 6f, if (filled) Palette.CORAL else Palette.IVORY, (if (filled) 1f else 0.18f) * ease)
        }
        val bx = x + w - 78f
        val by = y - 36f
        val active = career.canUpgrade(skill)
        val full = level >= Attributes.MAX
        val held = active && input.held(bx, by, 78f, 62f)
        ui.panel(bx, by, 78f, 62f, 24f, if (active) Palette.SUN_YELLOW else Palette.IVORY, (if (active) (if (held) 0.7f else 1f) else 0.12f) * ease)
        val label = if (full) "MAX" else "+${career.cost(skill)}"
        ui.text(label, bx + 39f, by + 31f, 26f, if (active) Palette.INK else Palette.IVORY, (if (active) 1f else 0.5f) * ease, Align.CENTER)
        if (active && input.clicked(bx, by, 78f, 62f)) career.upgrade(skill)
    }

    private fun result(listener: Listener) {
        val r = result ?: return
        ui.rect(0f, 0f, ui.width, UiCanvas.HEIGHT, Palette.INK, 0.58f * ease)
        val cx = ui.width / 2
        val headline = if (r.won && r.champion) "¡CAMPEÓN!" else if (r.won) "¡GANASTE!" else "PERDISTE"
        ui.text(headline, cx, 560f + 30f * (1f - ease), 98f, if (r.won) Palette.SUN_YELLOW else Palette.IVORY, ease, Align.CENTER)
        ui.text("${r.mine} - ${r.theirs}", cx, 440f, 72f, Palette.IVORY, ease, Align.CENTER)
        val note = when {
            r.stage < 0 -> "PARTIDO RÁPIDO"
            r.won -> "+${r.reward} PUNTOS DE CALLE"
            else -> CareerStage.ALL[r.stage].title.uppercase()
        }
        ui.text(note, cx, 362f, 28f, if (r.reward > 0) Palette.GOOD else Palette.IVORY, 0.9f * ease, Align.CENTER)
        // Breve espera para que un botón de juego aún pulsado no elija por el usuario.
        val ready = age > 0.6f
        val again = button(cx - 390f, 190f, 370f, 96f, "REVANCHA", "", Palette.CORAL, Palette.IVORY)
        val follow = button(cx + 20f, 190f, 370f, 96f, if (r.stage >= 0) "CARRERA" else "MENÚ", "", Palette.SUN_YELLOW, Palette.INK)
        if (!ready) return
        if (again) listener.onRematch() else if (follow || input.back) listener.onQuit()
    }

    private fun pause(listener: Listener) {
        ui.rect(0f, 0f, ui.width, UiCanvas.HEIGHT, Palette.INK, 0.60f * ease)
        val cx = ui.width / 2
        ui.text("PAUSA", cx, 530f, 84f, Palette.IVORY, ease, Align.CENTER)
        val resume = button(cx - 210f, 340f, 420f, 96f, "SEGUIR", "", Palette.CORAL, Palette.IVORY)
        val quit = ghost(cx - 210f, 224f, 420f, 84f, "ABANDONAR")
        if (resume || input.back) listener.onResume() else if (quit) listener.onQuit()
    }

    fun loading(label: String, alpha: Float) {
        ui.rect(0f, 0f, ui.width, UiCanvas.HEIGHT, Palette.INK, alpha)
        if (alpha < 0.6f) return
        ui.text(label, ui.width / 2, 380f, 44f, Palette.IVORY, alpha, Align.CENTER)
        ui.text("Pintando la cancha", ui.width / 2, 326f, 20f, Palette.SUN_YELLOW, alpha, Align.CENTER)
    }

    // ---------------------------------------------------------------- piezas

    /** Degradado lateral en franjas para asegurar contraste sin tapar la cancha. */
    private fun shadeLeft(width: Float) {
        val n = 32
        for (i in 0 until n) {
            val t = i / n.toFloat()
            ui.rect(width * t, 0f, width / n, UiCanvas.HEIGHT, Palette.INK, 0.62f * (1f - t) * (1f - t * 0.4f) * ease)
        }
    }

    private fun header(x: Float, title: String) {
        ui.text(title, x + 2f, 640f, 46f, Palette.IVORY, ease)
        ui.panel(x + 2f, 602f, 96f, 7f, 3.5f, Palette.CORAL, ease)
    }

    private fun streetPoints(x: Float, y: Float) {
        ui.circle(x + 18f, y, 18f, Palette.SUN_YELLOW, ease)
        ui.text("SP", x + 18f, y, 18f, Palette.INK, ease, Align.CENTER)
        ui.text("${career.points} PUNTOS", x + 48f, y, 24f, Palette.IVORY, ease)
    }

    private fun button(x: Float, y: Float, w: Float, h: Float, label: String, detail: String, fill: Color, ink: Color): Boolean {
        val held = input.held(x, y, w, h)
        val drop = if (held) 2f else 7f
        val top = y + if (held) 0f else 5f
        // Canto inferior a modo de relieve y borde claro.
        ui.panel(x, top - drop, w, h, 34f, Palette.INK, 0.50f * ease)
        ui.panel(x, top, w, h, 34f, fill, ease)
        ui.border(x, top, w, h, 34f, 3f, Palette.IVORY, 0.9f * ease)
        val cx = x + w / 2
        if (detail.isEmpty()) {
            ui.text(label, cx, top + h / 2, 40f, ink, ease, Align.CENTER, maxWidth = w - 60f)
        } else {
            ui.text(label, cx, top + h * 0.62f, 34f, ink, ease, Align.CENTER, maxWidth = w - 60f)
            ui.text(detail, cx, top + h * 0.27f, 18f, ink, 0.85f * ease, Align.CENTER, maxWidth = w - 60f)
        }
        return input.clicked(x, y, w, h + 6f)
    }

    private fun ghost(x: Float, y: Float, w: Float, h: Float, label: String): Boolean {
        val held = input.held(x, y, w, h)
        ui.panel(x, y, w, h, 28f, Palette.INK, (if (held) 0.85f else 0.45f) * ease)
        ui.border(x, y, w, h, 28f, 2.5f, Palette.IVORY, 0.7f * ease)
        ui.text(label, x + w / 2, y + h / 2, 26f, Palette.IVORY, ease, Align.CENTER)
        return input.clicked(x, y, w, h)
    }

    private fun luminance(c: Color) = 0.30f * c.r + 0.59f * c.g + 0.11f * c.b

    private companion object {
        val TARGETS = intArrayOf(7, 11, 15, 21)
    }
}
