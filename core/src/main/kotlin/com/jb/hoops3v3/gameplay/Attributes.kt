package com.jb.hoops3v3.gameplay

/**
 * Atributos 0..10 de un jugador. Solo escalan parámetros físicos reales; el nivel 3 es neutro.
 */
class Attributes(val shot: Int = 3, val handle: Int = 3, val jump: Int = 3, val defense: Int = 3) {
    /** Cuánto se frena la barra de tiro al llegar arriba: a más nivel, más dura la franja verde. */
    val meterEase: Float get() = 0.36f + 0.028f * shot

    /** Multiplica la aceleración lateral botando y el impulso de las fintas. */
    val agility: Float get() = 0.91f + 0.03f * handle

    /** Multiplica la velocidad vertical de despegue. */
    val spring: Float get() = 0.97f + 0.01f * jump

    /** Peso relativo en los choques de cuerpos. */
    val balance: Float get() = 0.79f + 0.07f * defense

    /** Multiplica velocidad y tracción en postura defensiva. */
    val stance: Float get() = 0.94f + 0.02f * defense

    companion object {
        const val MAX = 10
    }
}
