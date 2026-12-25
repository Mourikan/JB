package com.jb.hoops3v3.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Cubemap
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.Texture.TextureFilter
import com.badlogic.gdx.graphics.Texture.TextureWrap
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.ModelBatch
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.Shader
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.g3d.shaders.DefaultShader
import com.badlogic.gdx.graphics.g3d.shaders.DepthShader
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.Disposable
import com.jb.hoops3v3.CrashGuard
import com.jb.hoops3v3.animation.BakedMoves
import com.jb.hoops3v3.animation.GltfBasketballAnimator
import com.jb.hoops3v3.gameplay.GameSession
import com.jb.hoops3v3.gameplay.Player
import net.mgsx.gltf.loaders.glb.GLBLoader
import net.mgsx.gltf.scene3d.attributes.PBRColorAttribute
import net.mgsx.gltf.scene3d.attributes.PBRCubemapAttribute
import net.mgsx.gltf.scene3d.attributes.PBRFloatAttribute
import net.mgsx.gltf.scene3d.attributes.PBRTextureAttribute
import net.mgsx.gltf.scene3d.lights.DirectionalLightEx
import net.mgsx.gltf.scene3d.scene.Scene
import net.mgsx.gltf.scene3d.scene.SceneAsset
import net.mgsx.gltf.scene3d.scene.SceneManager
import net.mgsx.gltf.scene3d.shaders.PBRDepthShaderProvider
import net.mgsx.gltf.scene3d.shaders.PBRShaderConfig
import net.mgsx.gltf.scene3d.shaders.PBRShaderProvider
import net.mgsx.gltf.scene3d.utils.IBLBuilder

/** Un `.glb` cargado: mallas, clips y texturas compartidos por todos los jugadores que lo usan. */
class CharacterModel(gender: Gender) : Disposable {
    val asset: SceneAsset = GLBLoader().load(Gdx.files.internal("$FOLDER/${gender.file}.glb"))
    val moves: BakedMoves
    val mask: KitMask
    private val textures = ArrayList<PaintedTexture>()

    init {
        val materials = asset.scene.model.materials
        // La textura de la equipación es una máscara: cada jugador lleva la suya ya teñida.
        mask = KitMask(image(materials.first { it.id == KIT }))
        val unique = HashMap<Texture, PaintedTexture>()
        for (material in materials) {
            if (material.id == KIT) continue
            val attribute = material.get(PBRTextureAttribute::class.java, PBRTextureAttribute.BaseColorTexture) ?: continue
            val source = attribute.textureDescription.texture
            // Las del cargador se pierden con el contexto GL; estas se vuelven a subir solas.
            val managed = unique.getOrPut(source) { PaintedTexture(copy(image(material)), TextureWrap.Repeat, 2f).also { textures.add(it) } }
            attribute.textureDescription.texture = managed.texture
            attribute.textureDescription.minFilter = TextureFilter.MipMapLinearLinear
        }
        for (texture in asset.textures) texture.dispose()
        asset.textures.clear()
        moves = BakedMoves(asset.scene.model)
    }

    private fun image(material: Material): Pixmap =
        material.get(PBRTextureAttribute::class.java, PBRTextureAttribute.BaseColorTexture).textureDescription.texture.textureData.let {
            if (!it.isPrepared) it.prepare()
            it.consumePixmap()
        }

    private fun copy(source: Pixmap) = Pixmap(source.width, source.height, source.format).apply {
        blending = Pixmap.Blending.None
        drawPixmap(source, 0, 0)
    }

    override fun dispose() {
        textures.forEach { it.dispose() }
        asset.dispose()
    }

    companion object {
        const val FOLDER = "models/characters"
        const val KIT = "Kit"
        const val SKIN = "Skin"
        const val HAIR = "Hair"
        const val SHADOW = "Shadow"
        const val HEADBAND = "Headband"
    }
}

/** Jugador en la cancha: escena propia del `.glb` con sus materiales teñidos, su peinado y su talla. */
class GltfCharacter(model: CharacterModel, look: StreetLook, kit: Pixmap) : Scene(model.asset.scene), Disposable {
    private val texture = PaintedTexture(kit, TextureWrap.ClampToEdge, 4f)
    val animator: GltfBasketballAnimator

    /** Partes que se ven y malla reducida que solo da sombra. */
    private val shown = ArrayList<Node>()
    private val caster: Node

    init {
        for (material in modelInstance.materials) matte(material)
        for (material in modelInstance.materials) when (material.id) {
            CharacterModel.SKIN -> material.set(PBRColorAttribute.createBaseColorFactor(look.skin.linear()))
            CharacterModel.HAIR -> material.set(PBRColorAttribute.createBaseColorFactor(look.hairColor.linear()))
            CharacterModel.KIT -> {
                material.set(PBRColorAttribute.createBaseColorFactor(Color.WHITE))
                material.set(PBRTextureAttribute.createBaseColorTexture(texture.texture))
            }
        }
        var shade: Node? = null
        for (node in modelInstance.nodes) each(node) {
            if (it.parts.size == 0) return@each
            val visible = when {
                it.id == CharacterModel.SHADOW -> false.also { _ -> shade = it }
                it.id == CharacterModel.HEADBAND -> look.headband
                it.id.startsWith(CharacterModel.HAIR) -> it.id == look.hair.node
                else -> true
            }
            show(it, false)
            if (visible) shown.add(it)
        }
        caster = checkNotNull(shade) { "El modelo no trae malla de sombra" }
        // La corpulencia solo ensancha: la estatura es la misma para todos.
        animator = GltfBasketballAnimator(modelInstance, model.moves, StreetLook.STATURE / StreetLook.MODEL_HEIGHT, look.build)
    }

    /** Tela, piel y pelo mates: sin el brillo del plástico. */
    private fun matte(material: Material) {
        val rough = when (material.id) {
            CharacterModel.SKIN -> SKIN_ROUGHNESS
            CharacterModel.HAIR -> HAIR_ROUGHNESS
            else -> CLOTH_ROUGHNESS
        }
        material.set(PBRFloatAttribute.createRoughness(rough))
        material.set(PBRFloatAttribute.createMetallic(0f))
        material.remove(PBRTextureAttribute.MetallicRoughnessTexture)
    }

    private fun each(node: Node, action: (Node) -> Unit) {
        action(node)
        for (child in node.children) each(child, action)
    }

    private fun show(node: Node, visible: Boolean) {
        for (i in 0 until node.parts.size) node.parts[i].enabled = visible
    }

    /** Elige lo que se entrega al siguiente lote: la malla de sombra o el jugador completo. */
    fun pass(shadow: Boolean) {
        show(caster, shadow)
        for (i in 0 until shown.size) show(shown[i], !shadow)
    }

    fun update(dt: Float, session: GameSession, player: Player, at: Vector3, ball: Vector3) = animator.update(dt, session, player, at, ball)

    override fun dispose() = texture.dispose()

    companion object {
        const val SKIN_ROUGHNESS = 0.68f
        const val CLOTH_ROUGHNESS = 0.82f
        const val HAIR_ROUGHNESS = 0.78f
    }
}

/**
 * Dibuja a los jugadores con gdx-gltf: `SceneManager` con PBR, luz de ambiente generada en memoria y el mapa de sombras de
 * [sun], que comparte con la cancha. Si el controlador rechaza el shader PBR sigue con [PlainCharacterShader].
 */
class GltfCharacterRenderer(private val sun: SunShadow, pbr: Boolean = true) : Disposable {
    private val models = Gender.entries.map { CharacterModel(it) }
    private val bones = models.maxOf { it.asset.maxBones }.let { own -> if (uniformVectors() >= ROOMY) max(MAX_BONES, own) else own }
    private val rim = DirectionalLightEx()
    private var casters: ((ModelBatch) -> Unit)? = null
    private val drawn = ArrayList<GltfCharacter>()
    private val manager = Manager(pbr)
    private var ambient: AmbientLight? = null
    private var theme: CourtTheme? = null

    /** Verdadero si algún shader PBR no compiló y se usa la reserva. */
    var degraded = !pbr
        private set

    fun mask(gender: Gender): KitMask = models[gender.ordinal].mask
    fun create(look: StreetLook, kit: Pixmap) = GltfCharacter(models[look.gender.ordinal], look, kit)

    init {
        sun.intensity = SUN_POWER
        sun.updateColor()
        rim.set(Color(0.72f, 0.80f, 1f, 1f), Vector3(0.45f, -0.35f, 0.82f).nor(), RIM_POWER)
        manager.environment.add(sun)
        manager.environment.add(rim)
        manager.environment.set(PBRFloatAttribute(PBRFloatAttribute.ShadowBias, SHADOW_BIAS))
        manager.setAmbientLight(AMBIENT)
    }

    /** Luz de ambiente de la cancha: cielo y suelo de su paleta, sin archivos `.hdr`. */
    fun light(theme: CourtTheme) {
        this.theme = theme
        ambient?.dispose()
        ambient = CrashGuard.shield("luz de ambiente", { AmbientLight(sun, theme) }, { null })
        ambient?.apply(manager)
    }

    /** Rehace lo que Android borró con el contexto GL: las texturas y mallas gestionadas vuelven solas. */
    fun revive() {
        ambient = null
        theme?.let(::light)
    }

    fun begin() {
        drawn.clear()
        manager.renderableProviders.clear()
    }

    fun add(character: GltfCharacter) {
        drawn.add(character)
        manager.addScene(character, false)
    }

    /** Mapa de sombras común: los jugadores y lo que añada [others]. */
    fun shadows(camera: Camera, others: (ModelBatch) -> Unit) {
        manager.camera = camera
        manager.update(0f)
        casters = others
        for (i in 0 until drawn.size) drawn[i].pass(shadow = true)
        manager.renderShadows()
        for (i in 0 until drawn.size) drawn[i].pass(shadow = false)
    }

    fun colors() = manager.renderColors()

    override fun dispose() {
        manager.dispose()
        ambient?.dispose()
        models.forEach { it.dispose() }
    }

    private inner class Manager(pbr: Boolean) : SceneManager(
        Provider(PBRShaderProvider.createDefaultConfig().apply {
            numBones = bones
            numDirectionalLights = 2
            numPointLights = 0
            numSpotLights = 0
        }, pbr),
        Depth(PBRShaderProvider.createDefaultDepthConfig().apply { numBones = bones })
    ) {
        override fun renderDepth(camera: Camera) {
            depthBatch.begin(camera)
            casters?.invoke(depthBatch)
            depthBatch.render(renderableProviders)
            depthBatch.end()
        }
    }

    private inner class Provider(config: PBRShaderConfig, private val pbr: Boolean) : PBRShaderProvider(config) {
        private val plain = DefaultShader.Config().apply {
            numBones = bones
            numBoneWeights = 4
            numDirectionalLights = 0
            numPointLights = 0
            numSpotLights = 0
        }

        /** El juego es OpenGL ES 2.0 estricto: nada de `#version 300 es` aunque el móvil anuncie más. */
        override fun isGL3() = false

        override fun createShader(renderable: Renderable): Shader {
            if (!pbr || degraded) return PlainCharacterShader(renderable, plain)
            return CrashGuard.shield("shader PBR", { compiled(renderable) }) {
                degraded = true
                PlainCharacterShader(renderable, plain)
            }
        }

        private fun compiled(renderable: Renderable): Shader = super.createShader(renderable)
    }

    private inner class Depth(config: DepthShader.Config) : PBRDepthShaderProvider(config) {
        override fun createShader(renderable: Renderable): Shader = CrashGuard.shield("shader de sombras", { compiled(renderable) }) {
            DepthShader(renderable, DepthShader.Config().apply {
                numBones = bones
                numBoneWeights = 4
            })
        }

        private fun compiled(renderable: Renderable): Shader = super.createShader(renderable)
    }

    private companion object {
        const val MAX_BONES = 64

        /** Vectores uniformes que piden 64 huesos y el resto del shader. */
        const val ROOMY = 320
        const val SUN_POWER = 3.0f
        const val RIM_POWER = 1.35f
        const val AMBIENT = 0.68f

        /** Medio metro: oscurecen los cuerpos ajenos y el tablero, no el propio brazo. */
        const val SHADOW_BIAS = 0.010f

        fun max(a: Int, b: Int) = if (a > b) a else b

        fun uniformVectors(): Int {
            val out = BufferUtils.newIntBuffer(16)
            Gdx.gl.glGetIntegerv(GL20.GL_MAX_VERTEX_UNIFORM_VECTORS, out)
            return out.get(0)
        }
    }
}

/** Cielo de la cancha convertido en luz difusa y reflejos. */
private class AmbientLight(sun: DirectionalLightEx, theme: CourtTheme) : Disposable {
    private val diffuse: Cubemap
    private val specular: Cubemap
    private val lookup = Texture(Gdx.files.classpath("net/mgsx/gltf/shaders/brdfLUT.png"))

    init {
        val builder = IBLBuilder.createOutdoor(DirectionalLightEx().set(sun.baseColor, sun.direction, 1f))
        try {
            // El cielo exterior de la biblioteca, llevado un tercio hacia la paleta de la cancha.
            builder.nearSkyColor.lerp(theme.shade.r + 0.2f, theme.shade.g + 0.2f, theme.shade.b + 0.2f, 1f, 0.35f)
            builder.farSkyColor.lerp(theme.horizon, 0.35f)
            builder.farGroundColor.lerp(theme.apron, 0.35f)
            builder.nearGroundColor.lerp(theme.asphalt, 0.35f)
            diffuse = builder.buildIrradianceMap(16)
            specular = builder.buildRadianceMap(6)
        } finally {
            builder.dispose()
        }
        // El cargador deja otro framebuffer y otro tamaño de vista activos.
        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
    }

    fun apply(manager: SceneManager) {
        manager.environment.set(
            PBRCubemapAttribute.createDiffuseEnv(diffuse), PBRCubemapAttribute.createSpecularEnv(specular),
            PBRTextureAttribute(PBRTextureAttribute.BRDFLUTTexture, lookup)
        )
    }

    override fun dispose() {
        diffuse.dispose()
        specular.dispose()
        lookup.dispose()
    }
}
