package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
//? if >=26.3 {
/*import com.mojang.blaze3d.Blaze3D
*///?} else {
import net.minecraft.util.Util
//?}
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal object WikiLookup : Feature(
    "wiki_lookup", "Wiki Lookup", "opens the wiki page of the hovered item", Category.GENERAL, defaultEnabled = true,
) {
    private val key = keybind("key", "Lookup key", "key.keyboard.f1")
    private val wiki = dropdown("wiki", "Wiki", WikiLookupLogic.Wiki.entries.map { it.label }, WikiLookupLogic.Wiki.OFFICIAL.label)

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 20) { event ->
            if (event.consumed || !InputUtil.matchesKey(key.value, event.key) || ContainerSearch.screenTakesText()) return@listen
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return@listen
            if (!slot.hasItem()) return@listen
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val query = WikiLookupLogic.query(metadata.id, metadata.marketId, metadata.displayName) ?: return@listen
            event.consume()
            val selected = WikiLookupLogic.Wiki.entries.first { it.label == wiki.value }
            val url = WikiLookupLogic.url(selected, query)
            //? if >=26.3 {
            /*Blaze3D.openUri(url)
            *///?} else {
            Util.getPlatform().openUri(url)
            //?}
            ClientFeedback.sendClientMessage("opening ${selected.label.lowercase()} wiki: $query")
        }
    }
}

internal object WikiLookupLogic {
    enum class Wiki(val label: String, val searchUrl: String) {
        OFFICIAL("Official", "https://wiki.hypixel.net/index.php?search="),
        COMMUNITY("Community", "https://hypixelskyblock.minecraft.wiki/index.php?search="),
    }

    private val levelPrefix = Regex("""^\[Lvl \d+]\s*""")
    private val decorations = Regex("""[✪⚚➊➋➌➍➎✦]""")
    private val whitespace = Regex("""\s+""")

    fun url(wiki: Wiki, query: String): URI =
        URI.create(wiki.searchUrl + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&go=Go")

    fun query(id: String?, marketId: String?, displayName: String): String? {
        val name = decorations.replace(stripFormatting(displayName), "").trim().replace(whitespace, " ")
        return when (id) {
            null, "" -> null
            "PET" -> levelPrefix.replaceFirst(name, "").takeIf(String::isNotEmpty)?.let { "$it Pet" }
            "ENCHANTED_BOOK" -> marketId?.removePrefix("ENCHANTMENT_")?.substringBeforeLast('_')?.let(::words)
                ?: name.takeIf(String::isNotEmpty)
            else -> nameMatchingId(id, name) ?: words(id)
        }
    }

    private fun nameMatchingId(id: String, name: String): String? {
        val parts = id.split('_').filter(String::isNotEmpty)
        if (parts.isEmpty()) return null
        val pattern = Regex(parts.joinToString("""[\s'’-]+""") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
        return pattern.find(name)?.value
    }

    private fun words(id: String): String = id.split('_').filter(String::isNotEmpty)
        .joinToString(" ") { part -> part.lowercase().replaceFirstChar(Char::uppercaseChar) }
}
