package com.jb.hoops3v3.animation

import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.utils.Array as GdxArray

/** Articulaciones que mueve el juego, cada una tras su padre: la pelvis es la raíz. */
enum class Bone {
    PELVIS, SPINE, CHEST, NECK, HEAD,
    L_SHOULDER, L_UPPER_ARM, L_FOREARM, L_HAND,
    R_SHOULDER, R_UPPER_ARM, R_FOREARM, R_HAND,
    L_THIGH, L_SHIN, L_FOOT,
    R_THIGH, R_SHIN, R_FOOT;

    companion object {
        val SHOULDERS = arrayOf(L_SHOULDER, R_SHOULDER)
        val UPPER_ARMS = arrayOf(L_UPPER_ARM, R_UPPER_ARM)
        val FOREARMS = arrayOf(L_FOREARM, R_FOREARM)
        val HANDS = arrayOf(L_HAND, R_HAND)
        val THIGHS = arrayOf(L_THIGH, R_THIGH)
        val SHINS = arrayOf(L_SHIN, R_SHIN)
        val FEET = arrayOf(L_FOOT, R_FOOT)
    }
}

/**
 * Reconoce los huesos de un humanoide por su nombre: Quaternius y Unreal (`upperarm_l`), Mixamo (`mixamorig:LeftArm`),
 * Rigify (`DEF-upper_arm.L`) o KayKit (`upperarm.l`). Así se puede cambiar el `.glb` sin tocar el código.
 */
class BoneMapper(roots: Iterable<Node>) {
    private val found = arrayOfNulls<Node>(Bone.entries.size)

    /** Vértebras entre la lumbar y el pecho. */
    val middle = ArrayList<Node>()

    /** Dedos de cada mano, todas las falanges. */
    val fingers = arrayOf(ArrayList<Node>(), ArrayList())

    /** Primera falange del dedo medio y puntera de cada lado, si el modelo las trae. */
    val knuckle = arrayOfNulls<Node>(2)
    val toe = arrayOfNulls<Node>(2)

    init {
        val spine = ArrayList<Node>()
        for (node in roots) visit(node, spine)
        found[Bone.SPINE.ordinal] = spine.firstOrNull()
        found[Bone.CHEST.ordinal] = spine.lastOrNull()
        for (i in 1 until spine.size - 1) middle.add(spine[i])
        val missing = Bone.entries.filter { found[it.ordinal] == null }
        require(missing.isEmpty() && spine.size >= 2) { "Al esqueleto le faltan huesos: $missing" }
    }

    operator fun get(bone: Bone): Node = found[bone.ordinal]!!

    private fun visit(node: Node, spine: ArrayList<Node>) {
        classify(node, spine)
        for (child in node.children) visit(child, spine)
    }

    private fun classify(node: Node, spine: ArrayList<Node>) {
        if (node.parts.size > 0) return
        val raw = node.id.substringAfterLast(':').lowercase().removePrefix("def-")
        val side = when {
            raw.startsWith("left") || LEFT.containsMatchIn(raw) -> 0
            raw.startsWith("right") || RIGHT.containsMatchIn(raw) -> 1
            else -> -1
        }
        val name = raw.removePrefix("left").removePrefix("right").replace(LEFT, "").replace(RIGHT, "").filter { it.isLetter() }
        if (name.contains("leaf") || name.endsWith("end") || name.contains("twist") || name.contains("top")) return
        if (side < 0) {
            when {
                name == "pelvis" || name == "hips" || name == "hip" -> put(Bone.PELVIS, node)
                name.startsWith("spine") || name.contains("chest") || name == "torso" || name == "abdomen" -> spine.add(node)
                name == "neck" -> put(Bone.NECK, node)
                name == "head" -> put(Bone.HEAD, node)
            }
            return
        }
        when {
            FINGERS.any { name.contains(it) } -> {
                fingers[side].add(node)
                if (knuckle[side] == null && name.contains("middle")) knuckle[side] = node
            }
            name == "clavicle" || name == "shoulder" -> put(Bone.SHOULDERS[side], node)
            name == "upperarm" || name == "arm" -> put(Bone.UPPER_ARMS[side], node)
            name == "forearm" || name == "lowerarm" -> put(Bone.FOREARMS[side], node)
            name == "hand" || name == "wrist" -> put(Bone.HANDS[side], node)
            name == "thigh" || name == "upleg" || name == "upperleg" -> put(Bone.THIGHS[side], node)
            name == "shin" || name == "calf" || name == "leg" || name == "lowerleg" -> put(Bone.SHINS[side], node)
            name == "foot" || name == "ankle" -> put(Bone.FEET[side], node)
            name == "ball" || name.startsWith("toe") -> if (toe[side] == null) toe[side] = node
        }
    }

    private fun put(bone: Bone, node: Node) {
        if (found[bone.ordinal] == null) found[bone.ordinal] = node
    }

    companion object {
        private val LEFT = Regex("[._ -]l(eft)?$|[._ -]l(?=[._ -])")
        private val RIGHT = Regex("[._ -]r(ight)?$|[._ -]r(?=[._ -])")
        private val FINGERS = arrayOf("thumb", "index", "middle", "ring", "pinky", "little", "finger")

        /** Todos los nodos de [roots] y sus descendientes, cada padre antes que sus hijos. */
        fun flatten(roots: Iterable<Node>): List<Node> = ArrayList<Node>().also { out ->
            fun add(node: Node) {
                out.add(node)
                for (child in node.children) add(child)
            }
            roots.forEach(::add)
        }

        fun of(nodes: GdxArray<Node>) = BoneMapper(nodes)
    }
}
