package dev.gsm.features.render

import com.google.common.collect.ImmutableMultimap
import com.google.common.collect.MapMaker
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.RepoData
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.repo.repoCacheDir
import kotlinx.serialization.Serializable
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.ResolvableProfile
import java.util.UUID

@GsmFeature
internal object TexturepackRemover : Feature(
    "texturepack_remover", "Texturepack Remover", "shows skyblock items with vanilla textures", Category.RENDER,
) {
    private const val TEXTURES = "textures"
    const val HYPIXEL_NAMESPACE = "hypixel_skyblock"

    private val blockPack = toggle("block_pack", "block skyblock resource pack")
        .describedAs("skips hypixel's pack so menus, tooltips and sounds are vanilla too, but its chat and scoreboard icons won't show. applies on rejoin")

    class Entry(val model: Identifier, val profile: ResolvableProfile?)

    class Items internal constructor(val entries: Map<String, Entry>)

    @Serializable
    private data class RawEntry(val model: String, val texture: String? = null)

    private val data = RepoData("https://data.starred.foo") { repoCacheDir.resolve("starred") }
    private val items = data.file("items.json", ::parse)

    private val none = Entry(Identifier.withDefaultNamespace("air"), null)
    private val cache = MapMaker().weakKeys().makeMap<CustomData, Entry>()

    @Volatile
    private var cachedFor: Items? = null

    @Volatile
    private var packBlocked = false

    private val active: Boolean get() = enabled || packBlocked

    fun current(): Items? = if (active) items.value else null

    fun entry(items: Items, id: String): Entry? = items.entries[id.replace(':', '-')]

    private fun entry(stack: ItemStack): Entry? {
        val loaded = current() ?: return null
        val data = stack.get(DataComponents.CUSTOM_DATA) ?: return null
        if (cachedFor !== loaded) {
            cache.clear()
            cachedFor = loaded
        }
        return cache.computeIfAbsent(data) { custom ->
            custom.copyTag().getString("id").orElse(null)?.takeIf(String::isNotBlank)?.let { entry(loaded, it) } ?: none
        }.takeIf { it !== none }
    }

    private fun parse(content: String): Items {
        val raw = SkyHanniRepo.json.decodeFromString<Map<String, RawEntry>>(content)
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
    fun blocksPack(url: String): Boolean {
        if (!url.contains("hypixel.net") || !url.contains("SkyBlock")) return false
        packBlocked = enabled && blockPack.value
        return packBlocked
    }

    @JvmStatic
    fun model(stack: ItemStack, model: Identifier?): Identifier? {
        if (model?.namespace != HYPIXEL_NAMESPACE || !active) return model
        return entry(stack)?.model ?: stack.item.components().get(DataComponents.ITEM_MODEL) ?: model
    }

    @JvmStatic
    fun tooltipStyle(style: Identifier?): Identifier? =
        if (style?.namespace == HYPIXEL_NAMESPACE && active) null else style

    @JvmStatic
    fun profile(stack: ItemStack, profile: ResolvableProfile?): ResolvableProfile? {
        if (profile != null || !active) return profile
        return entry(stack)?.profile
    }
}
