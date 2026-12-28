package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.PlayerTabOverlayAccess
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import java.util.EnumMap
import java.util.Optional

@GsmFeature
internal object TabHud : Feature(
    "tab_hud", "Tab HUD", "show tab sections as hud widgets", Category.HUD,
) {
    private const val ALWAYS = "Always"
    private const val WHILE_HELD = "While holding Tab"

    private val previewEntries = listOf(
        "Players (3)", "§8[§6312§8] §bSteve", "§8[§5287§8] §aAlex", "§8[§b150§8] §6Notch", "Info",
        "§b§lArea: §7Hub", " Server: §8mini12AB",
        "§e§lSkills: §aFarming 50: §322.5%", " §aCombat 60: §c§lMAX", " §aMining 45: §381.2%",
        "§e§lStats:", " Strength: §c❁412", " Crit Chance: §9☣67", " Speed: §f✦400",
        "§e§lPet:", " §7[Lvl 100] §6Golden Dragon", " §b§lMAX LEVEL",
        "§e§lProfile: §aApple", " SB Level: §8[§6312§8]", " Bank: §61.2B", " Interest in: §612h",
        "§e§lCollection:", " Wheat XII: §e92%",
        "§e§lEvent: §6Spooky Festival", " Starts In: §e2d 4h",
        "§e§lElection:", " §2Diana", " Ends In: §e1d 3h",
    ).map { line -> listOf(HudSpan(line, HudText.WHITE)) }

    private val shownWidgets = multiSelect("widgets", "Widgets", TabCategory.entries.map { it.label },
        TabCategory.entries.filter { it != TabCategory.PLAYERS }.mapTo(linkedSetOf()) { it.label })
    private val visibility = dropdown("visibility", "Show", listOf(ALWAYS, WHILE_HELD), ALWAYS)
    private val hideVanilla = toggle("hide_vanilla", "Hide Vanilla Tab List", true)

    private val widgets = TabCategory.entries.associateWithTo(EnumMap(TabCategory::class.java)) { category ->
        group("Widgets") { hud(category.name.lowercase(), category.label, defaultBounds(category), option = shownWidgets to category.label) }
    }
    private val contents = EnumMap<TabCategory, HudContent>(TabCategory::class.java)
    private val previews = TabCategory.entries.associateWithTo(EnumMap(TabCategory::class.java)) { category ->
        checkNotNull(TabListParser.content(TabListParser.parse(previewEntries), category))
    }

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { refresh() }
        GsmMod.events.subscribe<WorldChangeEvent> { contents.clear() }
        for ((category, setting) in widgets) {
            HudManager.registerCustomHud(this, setting, everyFrame = true) { preview ->
                if (preview) previews[category] else contents[category]?.takeIf { visible(category) }
            }
        }
        HudElementRegistry.replaceElement(VanillaHudElements.PLAYER_LIST) { vanilla ->
            HudElement { graphics, delta -> if (!hidesVanilla()) vanilla.extractRenderState(graphics, delta) }
        }
    }

    override fun onEnable() = refresh()

    override fun onDisable() = contents.clear()

    private fun hidesVanilla(): Boolean = enabled && hideVanilla.value && contents.keys.any(::visible)

    private fun visible(category: TabCategory): Boolean {
        if (!GsmMod.skyBlock.inSkyBlock || category.label !in shownWidgets.value) return false
        return visibility.value == ALWAYS || Minecraft.getInstance().options.keyPlayerList.isDown
    }

    private fun refresh() {
        contents.clear()
        if (!GsmMod.skyBlock.inSkyBlock) return
        val overlay = Minecraft.getInstance().gui.hud.tabList
        val entries = (overlay as PlayerTabOverlayAccess).`gsm$getOrderedPlayers`().map { spans(overlay.getNameForDisplay(it)) }
        val sections = TabListParser.parse(entries)
        for (category in TabCategory.entries) {
            TabListParser.content(sections, category)?.let { contents[category] = it }
        }
    }

    private fun spans(component: Component): List<HudSpan> {
        val spans = mutableListOf<HudSpan>()
        component.visit({ style, text ->
            if (text.isNotEmpty()) spans.add(HudSpan(if (style.isBold) "§l$text" else text, style.color?.value?.or(0xFF shl 24) ?: HudText.WHITE))
            Optional.empty<Unit>()
        }, Style.EMPTY)
        return spans
    }

    private fun defaultBounds(category: TabCategory): HudBounds = when (category) {
        TabCategory.SKILLS -> HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT)
        TabCategory.STATS -> HudBounds(x = -8f, y = 94f, anchor = HudAnchor.TOP_RIGHT)
        TabCategory.PET -> HudBounds(x = -8f, y = 142f, anchor = HudAnchor.TOP_RIGHT)
        TabCategory.ISLAND -> HudBounds(x = -8f, y = 180f, anchor = HudAnchor.TOP_RIGHT)
        TabCategory.PROFILE -> HudBounds(x = 8f, y = 8f)
        TabCategory.COLLECTION -> HudBounds(x = 8f, y = 56f)
        TabCategory.EVENTS -> HudBounds(x = 8f, y = 84f)
        TabCategory.PLAYERS -> HudBounds(x = 8f, y = 40f, anchor = HudAnchor.CENTER_LEFT)
    }
}
