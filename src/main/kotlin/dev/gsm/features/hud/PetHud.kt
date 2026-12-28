package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.PetTracker
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object PetHud : Feature(
    "pet_hud", "Pet HUD", "shows your equipped pet", Category.HUD, defaultEnabled = true,
) {
    private val showHud = toggle("show_hud", "Pet HUD", true)
    private val display = hud("hud", "Pet", HudBounds(x = -8f, y = -8f, anchor = HudAnchor.BOTTOM_RIGHT),
        listOf("Pet: [Lvl 100] Golden Dragon"), toggle = showHud)
    private val showLevel = group("Display") { toggle("show_level", "Show Level", true) }
    private val showAutopetTag = group("Display") { toggle("show_autopet_tag", "Show Autopet Tag", true) }
    private val warnNoPet = group("Display") { toggle("warn_no_pet", "Warn When No Pet Is Equipped", true) }
    private val swapSound = group("Sound") { toggle("swap_sound", "Pet Swap Sound") }
    private val swapVolume = group("Sound") {
        slider("swap_volume", "Swap Volume", 0.7, 0.0..2.0, visibleWhen = { swapSound.value })
    }
    private val swapPitch = group("Sound") {
        slider("swap_pitch", "Swap Pitch", 1.2, 0.5..2.0, visibleWhen = { swapSound.value })
    }
    private val tracker = PetTracker()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock && !event.actionbar) {
                val before = tracker.status?.pet?.name
                tracker.updateChat(event.plain) { event.formatted.colorAt(it) }
                val after = tracker.status?.pet?.name
                if (swapSound.value && after != null && after != before) {
                    Minecraft.getInstance().player?.playSound(
                        SoundEvents.EXPERIENCE_ORB_PICKUP,
                        swapVolume.value.toFloat(),
                        swapPitch.value.toFloat(),
                    )
                }
            }
        }
        listen<TabListUpdateEvent>(GsmMod.events) {
            if (GsmMod.skyBlock.inSkyBlock) tracker.updateTab(it.styledLines)
        }
        listen<ScoreboardUpdateEvent>(GsmMod.events) {
            if (!GsmMod.skyBlock.inSkyBlock) tracker.reset()
            else if (tracker.status == null) tracker.updateTab(GsmMod.skyBlock.styledTabLines)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.reset() }

        HudManager.registerCustomHud(this, display) { preview ->
            if (preview) return@registerCustomHud render(previewStatus)
            if (!GsmMod.skyBlock.inSkyBlock) return@registerCustomHud null
            tracker.status?.let(::render)
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) tracker.updateTab(GsmMod.skyBlock.styledTabLines)
    }

    override fun onDisable() = tracker.reset()

    private fun render(status: PetTracker.Status): HudContent? {
        val pet = status.pet ?: return if (warnNoPet.value) {
            HudText.row(listOf(HudSpan("No Pet Equipped", HudText.BAD)))
        } else null
        val spans = buildList {
            add(HudSpan("Pet: ", HudText.LABEL))
            if (showLevel.value && pet.level != null) add(HudSpan("[Lvl ${pet.level}] ", HudText.LABEL))
            add(HudSpan(pet.name, pet.color ?: HudText.VALUE))
            if (showAutopetTag.value && status.source == PetTracker.SwapSource.AUTOPET) {
                add(HudSpan(" (Autopet)", HudText.MUTED))
            }
        }
        return HudContent(listOf(HudLine(spans)))
    }

    private fun Component.colorAt(index: Int): Int? {
        var offset = 0
        for (part in toFlatList()) {
            offset += stripFormatting(part.string).length
            if (index < offset) return part.style.color?.value?.or(0xFF shl 24)
        }
        return null
    }

    private val previewStatus = PetTracker.Status(
        PetTracker.Pet("Golden Dragon", 100, 0xFFFFAA00.toInt()), PetTracker.SwapSource.TAB,
    )
}
