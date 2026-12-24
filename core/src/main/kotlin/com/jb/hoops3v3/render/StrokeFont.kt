package com.jb.hoops3v3.render

import com.badlogic.gdx.graphics.glutils.ShapeRenderer

/** Fuente vectorial de trazos sobre una rejilla 4x6: nítida a cualquier resolución y sin texturas. */
object StrokeFont {
    private const val ADVANCE = 5.6f

    /** Cada polilínea es una secuencia de pares de dígitos "xy". */
    private val glyphs: Map<Char, Array<String>> = mapOf(
        '0' to arrayOf("0006464000"), '1' to arrayOf("152620", "1030"), '2' to arrayOf("064643030040"),
        '3' to arrayOf("06464000", "0343"), '4' to arrayOf("060343", "4640"), '5' to arrayOf("460603434000"),
        '6' to arrayOf("460600404303"), '7' to arrayOf("064620"), '8' to arrayOf("0006464000", "0343"),
        '9' to arrayOf("430306464000"), 'A' to arrayOf("0004264440", "0242"), 'B' to arrayOf("00063645443303", "3342413000"),
        'C' to arrayOf("46060040"), 'D' to arrayOf("00062644422000"), 'E' to arrayOf("46060040", "0333"),
        'F' to arrayOf("460600", "0333"), 'G' to arrayOf("460600404323"), 'H' to arrayOf("0006", "4640", "0343"),
        'I' to arrayOf("2620", "1636", "1030"), 'J' to arrayOf("46400002"), 'K' to arrayOf("0006", "460340"), 'L' to arrayOf("060040"), 'M' to arrayOf("0006234640"),
        'N' to arrayOf("00064046"), 'O' to arrayOf("0006464000"), 'P' to arrayOf("0006464303"),
        'R' to arrayOf("0006464303", "2340"), 'S' to arrayOf("460603434000"), 'T' to arrayOf("0646", "2620"),
        'U' to arrayOf("06004046"), 'V' to arrayOf("062046"), 'X' to arrayOf("0640", "4600"),
        'Y' to arrayOf("062346", "2320"), 'Z' to arrayOf("06460040"),
        'Ó' to arrayOf("0006464000", "2738"), 'Ú' to arrayOf("06004046", "2738"),
        '.' to arrayOf("2021"), '-' to arrayOf("1333"), '+' to arrayOf("1333", "2224"), '/' to arrayOf("0046")
    )

    fun width(text: CharSequence, height: Float): Float = (text.length * ADVANCE - (ADVANCE - 4f)) * height / 6f

    /** Requiere [ShapeRenderer] en modo Filled. (x, y) es la esquina inferior izquierda. */
    fun draw(shapes: ShapeRenderer, text: CharSequence, x: Float, y: Float, height: Float, stroke: Float = height * 0.13f) {
        val unit = height / 6f
        for (i in text.indices) {
            val lines = glyphs[text[i]] ?: continue
            val ox = x + i * ADVANCE * unit
            for (line in lines) {
                for (p in 0..line.length - 2 step 2) {
                    val px = ox + (line[p] - '0') * unit
                    val py = y + (line[p + 1] - '0') * unit
                    shapes.circle(px, py, stroke / 2, 8)
                    if (p + 3 < line.length) {
                        shapes.rectLine(px, py, ox + (line[p + 2] - '0') * unit, y + (line[p + 3] - '0') * unit, stroke)
                    }
                }
            }
        }
    }

    fun drawCentered(shapes: ShapeRenderer, text: CharSequence, cx: Float, y: Float, height: Float) =
        draw(shapes, text, cx - width(text, height) / 2, y, height)
}
