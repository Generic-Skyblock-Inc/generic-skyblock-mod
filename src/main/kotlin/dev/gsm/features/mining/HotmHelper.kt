package dev.gsm.features.mining

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.mining.HotmLogic.PerkState
import dev.gsm.features.mining.HotmPresetsLogic.Toggle
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object HotmHelper : Feature(
    "hotm_helper", "HOTM", "perk highlights and powder costs in the hotm menu", Category.MINING, defaultEnabled = true,
) {
    private val highlightPerks = toggle("highlight_perks", "Highlight Perks", true)
    private val showLevels = toggle("show_levels", "Show Perk Levels", true)
    private val showMaxedGold = toggle("show_maxed_gold", "Gold Badge on Maxed Perks", true, visibleWhen = { showLevels.value })
    private val highlightTokens = toggle("highlight_tokens", "Highlight Tokens", true)
    private val powderTooltip = toggle("powder_tooltip", "Powder Cost in Tooltip", true)
    private val upgradeReminder = toggle("upgrade_reminder", "Perk Upgrade Reminder", true)
        .describedAs("open /hotm to load upgrade costs")
    private val presetHighlights = group(PRESETS) {
        toggle("preset_highlights", "Preset Highlights", true).describedAs("/gsm hotm save or load a perk layout")
    }

    private val layout = HotmPresetsLogic.Layout()
    private val reminder = HotmReminder()
    private var lastBalances: Map<MiningSuiteLogic.Powder, Long> = emptyMap()
    private var layoutProfile: String? = null

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
        listen<TabListUpdateEvent>(GsmMod.events) { observeTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) MiningProfileStore.observeChat(event.plain)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { MiningProfileStore.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            MiningProfileStore.disconnected()
            reminder.reset()
            lastBalances = emptyMap()
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) observeTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        reminder.reset()
        lastBalances = emptyMap()
        layout.clear()
        layoutProfile = null
    }

    private fun observeTab(lines: List<String>) {
        MiningProfileStore.observeTab(lines)
        val balances = MiningSuiteLogic.powderBalances(lines)
        if (balances.isEmpty()) return
        lastBalances = balances
        if (!upgradeReminder.value) return
        for (ready in reminder.observeBalances(balances)) {
            PopupManager.banner(
                "HOTM perk ready",
                "${ready.name} costs ${formatCoins(ready.cost.toDouble())} ${ready.powder.label.lowercase()}",
                sound = SoundEvents.PLAYER_LEVELUP,
                tag = "mining_hotm_${ready.powder.name}",
            )
        }
    }

    private fun inMenu(screen: Any?) =
        screen is AbstractContainerScreen<*> && screen.title.string.trim() == HotmLogic.MENU_TITLE

    private fun activePreset(): List<String>? {
        if (!presetHighlights.value) return null
        val data = MiningProfileStore.current() ?: return null
        return data.activeHotmPreset?.let(data.hotmPresets::get)
    }

    private fun render(event: ContainerRenderEvent) {
        if (!inMenu(event.screen)) return
        syncLayoutProfile()
        val preset = activePreset()
        val slots = event.screen.chestSlots()
        val tokens = slots.firstNotNullOfOrNull { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            if (metadata.displayName.trim() == HotmLogic.MENU_TITLE) HotmLogic.tokens(metadata.lore)?.let { slot to it } else null
        }
        val tokensLeft = tokens?.second ?: 0
        if (highlightTokens.value && tokens != null && tokensLeft > 0) {
            event.highlightSlot(tokens.first, HudText.AQUA, tokensLeft.toString(), fillAlpha = 0x50)
        }
        val menuUpgrades = mutableListOf<HotmReminder.Upgrade>()
        for (slot in slots) {
            if (slot.item.isEmpty) continue
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val perk = HotmLogic.slot(metadata.lore)
            val state = perk.state ?: continue
            layout.read(metadata.displayName, state)
            val knownPerk = HotmLogic.perk(metadata.displayName)
            if (knownPerk != null && perk.level != null && perk.level < knownPerk.maxLevel && state != PerkState.LOCKED) {
                menuUpgrades += HotmReminder.Upgrade(metadata.displayName, knownPerk.powder, knownPerk.costFor(perk.level + 1))
            }
            val toggle = preset?.let { HotmPresetsLogic.toggle(state, metadata.displayName, it) }
            if (toggle != null) {
                val color = if (toggle == Toggle.TURN_ON) PRESET_ON_COLOR else PRESET_OFF_COLOR
                event.highlightSlot(slot, color, toggle.label, fillAlpha = 0x70)
                continue
            }
            val maxLevel = perk.maxLevel ?: knownPerk?.maxLevel
            val isMaxed = perk.level != null && maxLevel != null && perk.level >= maxLevel
            val level = perk.level?.takeIf { showLevels.value && state != PerkState.LOCKED && (!isMaxed || showMaxedGold.value) }?.toString()
            val color = when (state) {
                PerkState.ENABLED -> HudText.GREEN
                PerkState.DISABLED -> HudText.RED
                PerkState.LOCKED -> LOCKED_COLOR
                PerkState.UNLOCKABLE -> if (highlightTokens.value && tokensLeft > 0) HudText.AQUA else LOCKED_COLOR
            }
            val highlight = if (preset != null) state == PerkState.UNLOCKABLE && highlightTokens.value
            else highlightPerks.value || state == PerkState.UNLOCKABLE && highlightTokens.value
            if (highlight) event.highlightSlot(slot, color)
            if (level != null) {
                drawFittedSlotBadge(
                    event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot),
                    level, if (isMaxed) MAXED_COLOR else HudText.YELLOW,
                )
            }
        }
        if (menuUpgrades.isNotEmpty()) reminder.observeMenu(menuUpgrades, lastBalances)
    }

    private fun syncLayoutProfile() {
        val profile = MiningProfileStore.profileName
        if (profile == layoutProfile) return
        layoutProfile = profile
        layout.clear()
        reminder.reset()
        lastBalances = emptyMap()
    }

    private fun tooltip(event: TooltipEvent) {
        if (!powderTooltip.value || !inMenu(Minecraft.getInstance().gui.screen())) return
        val metadata = SkyBlockItemUtil.metadata(event.stack)
        val perk = HotmLogic.perk(metadata.displayName) ?: return
        val level = HotmLogic.slot(metadata.lore).level ?: return
        val powder = perk.powder.label.lowercase()
        val progress = "%.1f".format(Locale.US, perk.progressPercent(level))
        event.lines.add(line("spent: ${formatInteger(perk.spentAt(level))} $powder ($progress%)"))
        if (level < perk.maxLevel) {
            val nextCost = perk.costFor(level + 1)
            val balance = lastBalances[perk.powder]
            if (balance != null) {
                val affordable = perk.affordableLevels(level, balance)
                val color = if (affordable > 0) ChatFormatting.GREEN else ChatFormatting.RED
                val suffix = if (affordable > 0) " (+$affordable affordable)" else ""
                event.lines.add(
                    Component.literal("next level: ").withStyle(ChatFormatting.GRAY)
                        .append(Component.literal("${formatInteger(nextCost)} $powder$suffix").withStyle(color)),
                )
            } else {
                event.lines.add(line("next level: ${formatInteger(nextCost)} $powder"))
            }
            val steps = minOf(10, perk.maxLevel - level)
            if (steps > 1) {
                event.lines.add(line("next ${steps}x: ${formatInteger(perk.costForMultiple(level, steps))} $powder"))
            }
            event.lines.add(line("to max: ${formatInteger(perk.costToMax(level))} $powder"))
        }
    }

    @GsmCommand
    fun presetCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("hotm", "hotm perk presets, lists the ones you saved")
        .executes { result(listPresets()) }
        .then(literal("save", "saves your enabled perks as a preset, open /hotm first").then(nameArgument(suggestSaved = false).executes { result(savePreset(name(it))) }))
        .then(literal("load", "marks a presets perks in /hotm").then(nameArgument(suggestSaved = true).executes { result(loadPreset(name(it))) }))
        .then(literal("delete", "deletes a preset").then(nameArgument(suggestSaved = true).executes { result(deletePreset(name(it))) }))
        .then(literal("clear", "stops marking the loaded preset").executes { result(clearPreset()) })

    private fun nameArgument(suggestSaved: Boolean): RequiredArgumentBuilder<FabricClientCommandSource, String> {
        val name = argument(NAME_ARGUMENT, StringArgumentType.greedyString())
        if (!suggestSaved) return name
        return name.suggests { _, builder ->
            SharedSuggestionProvider.suggest(MiningProfileStore.current()?.hotmPresets?.keys.orEmpty(), builder)
        }
    }

    private fun name(context: CommandContext<FabricClientCommandSource>): String =
        StringArgumentType.getString(context, NAME_ARGUMENT)

    private fun listPresets(): Boolean {
        val data = MiningProfileStore.current() ?: return fail(NO_PROFILE)
        if (data.hotmPresets.isEmpty()) return fail("no presets yet, open /hotm then /gsm hotm save <name>")
        val names = data.hotmPresets.keys.sorted().joinToString(", ") { if (it == data.activeHotmPreset) "$it (active)" else it }
        message(names)
        return true
    }

    private fun savePreset(raw: String): Boolean {
        val name = HotmPresetsLogic.validName(raw) ?: return fail("use up to 32 letters, numbers, spaces, - or _")
        if (MiningProfileStore.current() == null) return fail(NO_PROFILE)
        syncLayoutProfile()
        if (layout.isEmpty) return fail("open /hotm first so gsm can read your perks")
        val perks = layout.enabled
        if (!MiningProfileStore.update { it.copy(hotmPresets = it.hotmPresets + (name to perks)) }) return fail(NO_PROFILE)
        message("saved $name with ${perks.size} enabled perks")
        return true
    }

    private fun loadPreset(raw: String): Boolean {
        val data = MiningProfileStore.current() ?: return fail(NO_PROFILE)
        val name = raw.trim()
        if (name !in data.hotmPresets) return fail("no preset called $name")
        MiningProfileStore.update { it.copy(activeHotmPreset = name) }
        message("loaded $name, open /hotm and click the marked perks")
        return true
    }

    private fun deletePreset(raw: String): Boolean {
        val data = MiningProfileStore.current() ?: return fail(NO_PROFILE)
        val name = raw.trim()
        if (name !in data.hotmPresets) return fail("no preset called $name")
        MiningProfileStore.update {
            it.copy(hotmPresets = it.hotmPresets - name, activeHotmPreset = it.activeHotmPreset.takeIf { active -> active != name })
        }
        message("deleted $name")
        return true
    }

    private fun clearPreset(): Boolean {
        if (!MiningProfileStore.update { it.copy(activeHotmPreset = null) }) return fail(NO_PROFILE)
        message("preset highlights cleared")
        return true
    }

    private fun result(succeeded: Boolean) = if (succeeded) 1 else 0

    private fun message(text: String) = ClientFeedback.sendClientMessage("hotm presets: $text")

    private fun fail(text: String): Boolean {
        message(text)
        return false
    }

    private fun line(text: String): Component = Component.literal(text).withStyle(ChatFormatting.GRAY)

    private const val PRESETS = "Presets"
    private const val NAME_ARGUMENT = "name"
    private const val NO_PROFILE = "profile not known yet, try again in a moment"
    private const val LOCKED_COLOR = 0xFF555555.toInt()
    private const val MAXED_COLOR = 0xFFFFAA00.toInt()
    private const val PRESET_ON_COLOR = 0xFF55FF55.toInt()
    private const val PRESET_OFF_COLOR = 0xFFFF5555.toInt()
}
