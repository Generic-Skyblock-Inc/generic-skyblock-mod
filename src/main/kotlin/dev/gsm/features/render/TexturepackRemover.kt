package dev.gsm.features.render

import com.google.common.collect.ImmutableMultimap
import com.google.common.collect.MapMaker
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.CoreShutdown
import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.RepoData
import dev.gsm.core.repo.repoSourceDir
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.features.inventory.itemlist.LegacyItemIds
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.server.packs.PackLocationInfo
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.PackSource
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.ResolvableProfile
import java.util.Locale
import java.util.UUID

@GsmFeature
internal object TexturepackRemover : Feature(
    "texturepack_remover", "Texturepack Remover", "shows skyblock items with vanilla textures", Category.RENDER,
) {
    private const val TEXTURES = "textures"
    const val HYPIXEL_NAMESPACE = "hypixel_skyblock"

    private val blockPack = group("Pack Blocking") {
        toggle("block_pack", "block skyblock resource pack")
            .describedAs("skips hypixel's pack so menus, tooltips and sounds are vanilla too, but its chat and scoreboard icons won't show. applies on rejoin")
    }
    private val cacheHypixelPack = group("Pack Blocking") {
        toggle("cache_hypixel_pack", "cache hypixel pack", true, visibleWhen = { !blockPack.value })
            .describedAs("keeps hypixel pack loaded across reconnects to avoid reloads")
    }
    private val vanillaTooltips = group("Pack Blocking") {
        toggle("vanilla_tooltips", "vanilla tooltips", true, visibleWhen = { !blockPack.value })
    }
    private val vanillaShaders = group("Pack Blocking") {
        toggle("vanilla_shaders", "vanilla color shaders", true, visibleWhen = { !blockPack.value })
            .describedAs("strips hypixel pack shaders while keeping chat and scoreboard icons")
    }
    private val retextureItems = group("Selective Filters") {
        toggle("retexture_items", "retexture items", true, visibleWhen = { !blockPack.value })
    }
    private val filterMode = group("Selective Filters") {
        dropdown("filter_mode", "item filter", TexturepackFilterMode.entries.map(TexturepackFilterMode::label),
            TexturepackFilterMode.ALL.label, visibleWhen = { !blockPack.value && retextureItems.value })
    }
    private val filterIds = group("Selective Filters") {
        text("filter_ids", "filter item ids", "", visibleWhen = {
            !blockPack.value && retextureItems.value && filterMode.value != TexturepackFilterMode.ALL.label
        }).describedAs("comma separated skyblock item ids")
    }

    class Entry(val model: Identifier, val profile: ResolvableProfile?)

    class Items internal constructor(val entries: Map<String, Entry>)

    @Serializable
    private data class RawEntry(val model: String, val texture: String? = null)

    private val data = RepoData("https://data.starred.foo") { repoSourceDir { starredRepoDir } }
    private val items = data.file("items.json", ::parse)

    private val none = Entry(Identifier.withDefaultNamespace("air"), null)
    private val cache = MapMaker().weakKeys().makeMap<CustomData, Entry>()

    @Volatile
    private var cachedFor: Items? = null

    @Volatile
    private var cachedRevision = -1L

    @Volatile
    private var parsedFilterSource = ""

    @Volatile
    private var parsedFilterIds: Set<String> = emptySet()

    @Volatile
    private var packBlocked = false

    @Volatile
    private var cachedPackHash: String? = null

    private val active: Boolean get() = enabled || packBlocked

    init {
        CoreShutdown.onStop(data::close)
        GsmMod.events.subscribe<ServerDisconnectEvent> { packBlocked = false }
        GsmMod.events.subscribe<WorldChangeEvent> { event ->
            if (event.current != null && !GsmMod.skyBlock.onHypixel) {
                packBlocked = false
                if (cachedPackHash != null) {
                    cachedPackHash = null
                    val client: Minecraft? = Minecraft.getInstance()
                    client?.downloadedPackSource?.cleanupAfterDisconnect()
                }
            }
        }
    }

    fun current(): Items? = if (active && (packBlocked || retextureItems.value)) items.value else null

    fun entry(items: Items, id: String): Entry? = items.entries[id.replace(':', '-')]

    fun vanillaLook(id: String): Entry? = items.value?.let { entry(it, id) }

    private fun fallbackEntry(id: String): Entry? {
        val neu = NeuRepo.index?.item(id) ?: return null
        val path = LegacyItemIds.modernPath(neu.minecraftId, neu.damage)
        val model = Identifier.tryParse(path)?.takeIf(BuiltInRegistries.ITEM::containsKey) ?: return null
        if (model.path == "player_head" && neu.skullTexture == null) return null
        return Entry(model, neu.skullTexture?.let(::profile))
    }

    private fun entry(stack: ItemStack): Entry? {
        if (!active || (!packBlocked && !retextureItems.value)) return null
        val loaded = items.value
        val customData = SkyBlockItemData.component(stack) ?: return null
        val rev = configRevision.value
        if (cachedFor !== loaded || cachedRevision != rev) {
            cache.clear()
            cachedFor = loaded
            cachedRevision = rev
        }
        return cache.computeIfAbsent(customData) { custom ->
            val id = SkyBlockItemData.id(SkyBlockItemData.tag(custom)) ?: return@computeIfAbsent none
            if (!packBlocked && !allowsItem(id)) return@computeIfAbsent none
            loaded?.let { entry(it, id) } ?: fallbackEntry(id) ?: none
        }.takeIf { it !== none }
    }

    private fun allowsItem(id: String): Boolean {
        val mode = TexturepackFilterMode.fromLabel(filterMode.value)
        if (mode == TexturepackFilterMode.ALL) return true
        val source = filterIds.value
        if (source != parsedFilterSource) {
            parsedFilterIds = TexturepackRemoverLogic.parseIds(source)
            parsedFilterSource = source
        }
        return TexturepackRemoverLogic.allows(id, mode, parsedFilterIds)
    }

    private fun parse(content: String): Items {
        val raw = JsonFiles.compactJson.decodeFromString<Map<String, RawEntry>>(content)
        val entries = raw.mapNotNull { (id, value) ->
            val model = Identifier.tryParse(value.model)?.takeIf(BuiltInRegistries.ITEM::containsKey) ?: return@mapNotNull null
            if (model.path == "player_head" && value.texture == null) return@mapNotNull null
            id to Entry(model, value.texture?.let(::profile))
        }.toMap()
        require(entries.isNotEmpty()) { "No vanilla item textures" }
        return Items(entries)
    }

    private fun profile(texture: String): ResolvableProfile {
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, texture)))
        return ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(texture.toByteArray()), "", properties))
    }

    @JvmStatic
    fun skipsServerPack(url: String, hash: String): Boolean {
        if (!url.contains("hypixel.net") || !url.contains("SkyBlock")) {
            if (cachedPackHash != null) {
                cachedPackHash = null
                val client: Minecraft? = Minecraft.getInstance()
                client?.downloadedPackSource?.cleanupAfterDisconnect()
            }
            return false
        }
        packBlocked = enabled && blockPack.value
        if (packBlocked) {
            if (cachedPackHash != null) {
                cachedPackHash = null
                val client: Minecraft? = Minecraft.getInstance()
                client?.downloadedPackSource?.cleanupAfterDisconnect()
            }
            return true
        }
        if (enabled && cacheHypixelPack.value && hash.isNotBlank()) {
            if (cachedPackHash == hash) return true
            cachedPackHash = hash
        } else {
            cachedPackHash = null
        }
        return false
    }

    @JvmStatic
    fun keepsPackOnDisconnect(): Boolean = enabled && cacheHypixelPack.value && !blockPack.value && cachedPackHash != null

    @JvmStatic
    fun stripsShaderResource(location: PackLocationInfo, type: PackType, id: Identifier): Boolean {
        if (!enabled || !vanillaShaders.value) return false
        if (type != PackType.CLIENT_RESOURCES || location.source() != PackSource.SERVER) return false
        return TexturepackRemoverLogic.isShaderPath(id.namespace, id.path)
    }

    @JvmStatic
    fun stripsShaderPrefix(location: PackLocationInfo, type: PackType, namespace: String, path: String): Boolean {
        if (!enabled || !vanillaShaders.value) return false
        if (type != PackType.CLIENT_RESOURCES || location.source() != PackSource.SERVER) return false
        return TexturepackRemoverLogic.isShaderPath(namespace, path)
    }

    @JvmStatic
    fun model(stack: ItemStack, model: Identifier?): Identifier? {
        if (model?.namespace != HYPIXEL_NAMESPACE || !active || (!packBlocked && !retextureItems.value)) return model
        val resolved = entry(stack)
        if (resolved != null) return resolved.model
        if (!packBlocked) {
            val id = SkyBlockItemData.id(stack)
            if (id != null && !allowsItem(id)) return model
        }
        return stack.item.components().get(DataComponents.ITEM_MODEL) ?: model
    }

    @JvmStatic
    fun tooltipStyle(style: Identifier?): Identifier? =
        if (style?.namespace == HYPIXEL_NAMESPACE && (packBlocked || (enabled && vanillaTooltips.value))) null else style

    @JvmStatic
    fun profile(stack: ItemStack, profile: ResolvableProfile?): ResolvableProfile? {
        if (profile != null || !active || (!packBlocked && !retextureItems.value)) return profile
        return entry(stack)?.profile
    }
}

internal enum class TexturepackFilterMode(val label: String) {
    ALL("all"),
    WHITELIST("whitelist"),
    BLACKLIST("blacklist");

    companion object {
        fun fromLabel(label: String): TexturepackFilterMode =
            entries.firstOrNull { it.label == label } ?: ALL
    }
}

internal object TexturepackRemoverLogic {
    fun parseIds(raw: String): Set<String> = raw.split(',', '\n', ';')
        .map { normalize(it) }
        .filter(String::isNotEmpty)
        .toSet()

    fun allows(id: String, mode: TexturepackFilterMode, ids: Set<String>): Boolean {
        val normalized = normalize(id)
        return when (mode) {
            TexturepackFilterMode.ALL -> true
            TexturepackFilterMode.WHITELIST -> normalized in ids
            TexturepackFilterMode.BLACKLIST -> normalized !in ids
        }
    }

    fun isShaderPath(namespace: String, path: String): Boolean {
        if (namespace != "minecraft") return false
        val clean = path.trimStart('/')
        return clean == "shaders" || clean.startsWith("shaders/") || clean == "post_effect" || clean.startsWith("post_effect/")
    }

    private fun normalize(id: String): String = id.trim().uppercase(Locale.ROOT).replace(':', '-')
}
