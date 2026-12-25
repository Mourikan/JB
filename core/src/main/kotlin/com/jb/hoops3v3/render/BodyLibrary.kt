package com.jb.hoops3v3.render

import com.jb.hoops3v3.animation.BodyShape
import com.jb.hoops3v3.animation.Skeleton18
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * Cuerpos ya esculpidos y reducidos. La compilación los guarda como recursos con [main]; el juego los lee en
 * milisegundos. Si falta un recurso, el cuerpo se esculpe en el momento con el mismo resultado.
 */
object BodyLibrary {
    private const val ROOT = "bodies"
    private const val VERSION = 6

    fun shape(look: StreetLook) = if (look.gender == Gender.FEMALE) BodyShape(0.178f, 0.096f) else BodyShape(0.216f, 0.100f)

    fun load(look: StreetLook, bind: Skeleton18): SkinnedMeshBuilder {
        val stored = BodyLibrary::class.java.getResourceAsStream("/$ROOT/${key(look)}")
        if (stored != null) try {
            return DataInputStream(stored.buffered(1 shl 16)).use { input ->
                if (input.readInt() != VERSION) throw IOException("Versión ajena")
                SkinnedMeshBuilder().apply { read(input) }
            }
        } catch (unreadable: IOException) {
            // Recurso dañado: se esculpe de nuevo.
        }
        return sculpt(look, bind)
    }

    fun sculpt(look: StreetLook, bind: Skeleton18) = StylizedCharacterMesh(look, shape(look), bind).sculpt()

    /** La malla solo depende del corte de la ropa, el pelo y el cuerpo; los colores van en la textura. */
    private fun key(look: StreetLook) = "${look.gender}_${look.hair}_${look.top}_${look.bottom}.bin".lowercase()

    /** Uso en la compilación: escribe todos los cuerpos en la carpeta indicada. */
    @JvmStatic
    fun main(args: Array<String>) {
        val folder = File(args[0], ROOT)
        folder.mkdirs()
        for (look in StreetLook.HOME + CourtTheme.ALL.flatMap { StreetLook.rivals(it) }) {
            val target = File(folder, key(look))
            if (target.exists()) continue
            val bind = Skeleton18(shape(look)).also { it.bindPose() }
            DataOutputStream(target.outputStream().buffered()).use {
                it.writeInt(VERSION)
                sculpt(look, bind).write(it)
            }
        }
    }
}
