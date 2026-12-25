package com.jb.hoops3v3.animation

import com.badlogic.gdx.graphics.g3d.Model

/** Papeles que cubren los clips horneados del `.glb`, con los nombres habituales de cada pack por orden de preferencia. */
enum class BakedClip(vararg val names: String) {
    IDLE("Idle_Loop", "Idle"),
    JUMP("Jump_Loop", "Jump_Idle", "Jump"),
    CHEER("Dance_Loop", "Dance", "Cheer", "Wave"),
    ROAR("Chest_Open", "Cheer", "Wave", "ThumbsUp"),
    CONCEDE("Idle_No_Loop", "No", "Defeat", "Idle")
}

/** Lo que comparten todos los jugadores de un mismo `.glb`: nombre real de cada clip. */
class BakedMoves(model: Model) {
    private val ids = Array(BakedClip.entries.size) { i ->
        val clip = BakedClip.entries[i]
        val all = model.animations
        clip.names.firstNotNullOfOrNull { name -> all.firstOrNull { it.id.equals(name, true) || it.id.substringAfterLast('|').equals(name, true) } }?.id
            ?: all.first().id
    }

    fun id(clip: BakedClip): String = ids[clip.ordinal]
}
