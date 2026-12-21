package dev.gsm.features.dungeons

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerOverlay
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.InputUtil
import dev.gsm.util.OverlayButton
import dev.gsm.util.OverlayClick
import dev.gsm.util.OverlayTarget
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

internal fun leapDetail(entry: LeapTarget, opener: String?, compact: Boolean): String {
    val role = entry.dungeonClass?.name?.lowercase() ?: "unknown class"
    return when (entry.status) {
        LeapStatus.DEAD -> "dead"
        LeapStatus.UNAVAILABLE -> "unavailable"
        LeapStatus.READY -> when {
            entry.name.equals(opener, ignoreCase = true) -> if (compact) "opened door" else "$role, opened door"
            compact -> ""
            else -> role
        }
    }
}

@GsmFeature
internal object SpiritLeap : Feature(
    "spirit_leap", "Spirit Leap", "custom leap menu with keybinds", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
), ContainerOverlay {
    private const val UNAVAILABLE_COLOR = 0xA15757
    private const val UNAVAILABLE_TINT = 0x90000000.toInt()
    private const val STRIPE_WIDTH = 3
    private const val BADGE_SIZE = 12

    private val announce = toggle("party_chat", "Announce in Party Chat")
    private val announceMessage = text("party_message", "Party Message", SpiritLeapLogic.DEFAULT_LEAP_MESSAGE, visibleWhen = { announce.value })
        .describedAs("{name} is the player")
    private val keepVanilla = toggle("vanilla_menu", "Keep Vanilla Menu")
    private val showDoorOpener = toggle("door_opener", "Mark Last Door Opener", true, visibleWhen = { !keepVanilla.value })
    private val showRoomName = toggle("show_room_name", "Show Teammate Room", true, visibleWhen = { !keepVanilla.value })
    private val showLeapCounter = toggle("show_leap_counter", "Leap Counter HUD", true)
    private val leapCounterHud = hud("leap_counter_hud", "Leap Counter", HudBounds(x = 8f, y = 290f), listOf("Leaps: 6"), toggle = showLeapCounter)
    private val mapLeap = toggle("map_leap", "Click Teammates on the Map to Leap", true)
    private val layoutMode = dropdown("layout", "Layout", LeapLayout.entries.map { it.label }, LeapLayout.GRID.label, visibleWhen = { !keepVanilla.value })
    private val sortMode = dropdown("sort", "Sort Order", LeapSort.entries.map { it.label }, LeapSort.CLASS.label)
    private val customOrder = text("custom_order", "Custom Order", "a b m h t", visibleWhen = { sortMode.value == LeapSort.CUSTOM.label })
        .describedAs("player names or classes in order")
    private val slotKeys = (1..4).map { slot ->
        group("Keybinds") { keybind("slot_$slot", "Slot $slot", "key.keyboard.$slot") }
    }
    private val classKeys = DungeonClass.entries.associateWith { dungeonClass ->
        group("Keybinds") {
            keybind("class_${dungeonClass.name.lowercase()}", dungeonClass.name.lowercase().replaceFirstChar { it.uppercaseChar() })
        }
    }
    private val target = OverlayTarget()
    private var currentScreen: AbstractContainerScreen<*>? = null
    private val heads = DungeonSlotAnalysis { stack -> readHead(stack) }
    private var doorOpener: String? = null
    private var leapsThisRun = 0
    private var run = -1

    init {
        ContainerOverlays.register(this)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && SpiritLeapLogic.isLeapMenu(screen.title.string)) bind(screen)
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (!SpiritLeapLogic.isLeapMenu(event.screen.title.string)) return@listen
            for (entry in sortedTargets(event.screen)) {
                val slot = entry.slot?.let { event.screen.menu.slots.getOrNull(it) } ?: continue
                val color = if (entry.canLeap) entry.dungeonClass?.color ?: continue else UNAVAILABLE_COLOR
                event.highlightSlot(slot, color, fillAlpha = 0x58, borderAlpha = 0xA0)
            }
        }
        listen<KeyPressEvent>(GsmMod.events, priority = 25) { event -> onKey(event) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (run != DungeonState.run) {
                run = DungeonState.run
                doorOpener = null
                leapsThisRun = 0
            }
            SpiritLeapLogic.doorOpener(event.plain)?.let { doorOpener = it }
            val leap = DungeonBossParser.parse(event.plain) as? DungeonBossMessage.Leap ?: return@listen
            leapsThisRun++
            if (announce.value) ClientFeedback.sendPartyChat(SpiritLeapLogic.leapMessage(announceMessage.value, leap.player))
        }
        GsmMod.events.subscribe<WorldChangeEvent> { onDisable() }
        HudManager.registerLineHud(this, leapCounterHud, preview = { listOf(HudText.line("Leaps", "6", HudText.AQUA)) }) {
            if (leapsThisRun > 0) listOf(HudText.line("Leaps", leapsThisRun.toString(), HudText.AQUA)) else emptyList()
        }
    }

    override fun onDisable() {
        target.clear()
        currentScreen = null
        heads.clear()
        doorOpener = null
        leapsThisRun = 0
    }

    fun announcesLeaps(): Boolean = enabled && announce.value

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && !keepVanilla.value && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && target.shows(screen) &&
            SpiritLeapLogic.isLeapMenu(screen.title.string)

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        val targets = sortedTargets(screen)
        val marker = if (mapLeapActive(screen)) DungeonMap.teammateAt(screen.width, screen.height, mouseX.toDouble(), mouseY.toDouble()) else null
        val entry = if (marker != null) targets.firstOrNull { it.name.equals(marker, ignoreCase = true) }
        else SpiritLeapLogic.tileAt(tiles(screen, targets.size), mouseX, mouseY)?.let(targets::getOrNull)
        return entry?.slot?.let { screen.menu.slots.getOrNull(it)?.item }
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        if (!enabled) return
        target.bind(screen)
        bindMapLeap(screen)
        ContainerOverlays.captureInput(screen, this, { click(screen, it) }) {}
    }

    private fun bindMapLeap(screen: AbstractContainerScreen<*>) {
        ScreenEvents.afterExtract(screen).register { _, graphics, _, _, _ ->
            if (mapLeapActive(screen)) DungeonMap.drawOverScreen(graphics)
        }
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            if (!mapLeapActive(screen) || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return@register true
            val name = DungeonMap.teammateAt(screen.width, screen.height, event.x(), event.y()) ?: return@register true
            leapTo(screen, name)
            false
        }
    }

    private fun mapLeapActive(screen: AbstractContainerScreen<*>): Boolean =
        enabled && mapLeap.value && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && SpiritLeapLogic.isLeapMenu(screen.title.string)

    private fun leapTo(screen: AbstractContainerScreen<*>, name: String) {
        val entry = sortedTargets(screen).firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: LeapTarget(name, null, null, LeapStatus.UNAVAILABLE)
        leap(screen, entry)
    }

    private fun readHead(stack: ItemStack): LeapHead? {
        if (!stack.`is`(Items.PLAYER_HEAD)) return null
        val lore = SkyBlockItemUtil.metadata(stack).lore.map(::stripFormatting)
        return SpiritLeapLogic.readHead(stripFormatting(stack.hoverName.string), lore)
    }

    private fun sortedTargets(screen: AbstractContainerScreen<*>): List<LeapTarget> {
        if (screen !== currentScreen) {
            currentScreen = screen
            heads.clear()
        }
        val found = screen.chestSlots().asSequence().filter { it.isActive }
            .mapNotNull { slot -> heads.forSlot(slot)?.let { slot.index to it } }.toMap()
        val self = Minecraft.getInstance().player?.gameProfile?.name()
        val targets = SpiritLeapLogic.targets(found, DungeonState.teammates, self)
        return SpiritLeapLogic.sort(targets, LeapSort.fromLabel(sortMode.value), customOrder.value)
    }

    private fun tiles(screen: AbstractContainerScreen<*>, count: Int): List<LeapTile> {
        val top = ContainerOverlays.MARGIN
        val area = LeapArea(0, top, screen.width, screen.height - top)
        return SpiritLeapLogic.layout(count, LeapLayout.fromLabel(layoutMode.value), area)
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        ContainerOverlays.drawBackdrop(graphics, screen)
        val targets = sortedTargets(screen)
        if (targets.isEmpty()) {
            graphics.centeredText(Minecraft.getInstance().font, "no teammates", screen.width / 2, screen.height / 2, UiTheme.muted)
            return
        }
        val tiles = tiles(screen, targets.size)
        val compact = LeapLayout.fromLabel(layoutMode.value) == LeapLayout.LIST
        targets.forEachIndexed { index, entry ->
            val stack = entry.slot?.let { screen.menu.slots.getOrNull(it)?.item } ?: ItemStack.EMPTY
            drawTile(graphics, tiles[index], entry, stack, slotKeys.getOrNull(index)?.value, tiles[index].contains(mouseX, mouseY), compact)
        }
    }

    private fun drawTile(
        graphics: GuiGraphicsExtractor, tile: LeapTile, entry: LeapTarget, head: ItemStack, key: String?, hovered: Boolean, compact: Boolean,
    ) {
        val font = Minecraft.getInstance().font
        val classColor = (entry.dungeonClass?.color ?: 0x7D828B) or 0xFF000000.toInt()
        val right = tile.x + tile.width
        val bottom = tile.y + tile.height
        graphics.roundedFill(tile.x, tile.y, right, bottom, if (hovered && entry.canLeap) UiTheme.hover else UiTheme.raised)
        graphics.roundedFill(tile.x, tile.y, tile.x + STRIPE_WIDTH, bottom, classColor)
        graphics.roundedOutline(tile.x, tile.y, tile.width, tile.height, if (hovered && entry.canLeap) classColor else UiTheme.outline)

        val headX = tile.x + STRIPE_WIDTH + 5
        val headY = tile.y + (tile.height - 16) / 2
        if (!head.isEmpty) graphics.item(head, headX, headY)

        val badgeX = headX + 20
        val textX = badgeX + BADGE_SIZE + 5
        val nameY = if (compact) tile.y + (tile.height - 8) / 2 else tile.y + 10
        val badgeY = nameY - 2
        graphics.roundedFill(badgeX, badgeY, badgeX + BADGE_SIZE, badgeY + BADGE_SIZE, classColor, RoundedBoxes.CONTROL_RADIUS)
        val letter = SpiritLeapLogic.classLetter(entry.dungeonClass)
        graphics.text(font, letter, badgeX + (BADGE_SIZE - font.width(letter) + 1) / 2, badgeY + 2, UiTheme.inkOn(classColor), false)

        val keyLabel = key?.takeIf(String::isNotEmpty)?.let(InputUtil::displayName).orEmpty()
        val keyWidth = if (keyLabel.isEmpty()) 0 else font.width(keyLabel) + 6
        val baseDetail = leapDetail(entry, doorOpener.takeIf { showDoorOpener.value }, compact)
        val roomName = if (showRoomName.value && entry.canLeap) DungeonMap.teammateRoom(entry.name) else null
        val detail = when {
            roomName == null -> baseDetail
            baseDetail.isEmpty() -> roomName
            else -> "$baseDetail, $roomName"
        }
        val detailWidth = if (compact && detail.isNotEmpty()) font.width(detail) + 6 else 0
        val nameWidth = (right - 6 - keyWidth - detailWidth - textX).coerceAtLeast(0)
        graphics.text(font, font.plainSubstrByWidth(entry.name, nameWidth), textX, nameY, if (entry.canLeap) UiTheme.text else UiTheme.muted, false)
        if (keyLabel.isNotEmpty()) graphics.text(font, keyLabel, right - 4 - font.width(keyLabel), nameY, UiTheme.muted, false)

        if (!entry.canLeap) graphics.roundedFill(tile.x + 1, tile.y + 1, right - 1, bottom - 1, UNAVAILABLE_TINT, RoundedBoxes.CONTROL_RADIUS)
        val detailColor = if (entry.canLeap) UiTheme.secondary else UiTheme.error
        if (compact && detail.isNotEmpty()) {
            graphics.text(font, detail, right - 4 - keyWidth - font.width(detail), nameY, detailColor, false)
        } else if (!compact) {
            val shownDetail = font.plainSubstrByWidth(detail, (right - textX - 6).coerceAtLeast(0))
            graphics.text(font, shownDetail, textX, nameY + 13, detailColor, false)
        }
    }

    private fun click(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (click.button != OverlayButton.LEFT) return
        val targets = sortedTargets(screen)
        val index = SpiritLeapLogic.tileAt(tiles(screen, targets.size), click.x, click.y) ?: return
        leap(screen, targets[index])
    }

    private fun onKey(event: KeyPressEvent) {
        if (event.consumed || ContainerSearch.screenTakesText()) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!SpiritLeapLogic.isLeapMenu(screen.title.string) || screen.chestSlots().isEmpty()) return
        val pressed = InputConstants.getKey(event.key).takeUnless { it == InputConstants.UNKNOWN }?.name ?: return
        val index = SpiritLeapLogic.keyIndex(slotKeys.map { it.value }, pressed)
        if (index != null) {
            event.consume()
            sortedTargets(screen).getOrNull(index)?.let { leap(screen, it) }
            return
        }
        val dungeonClass = SpiritLeapLogic.classForKey(classKeys.mapValues { it.value.value }, pressed) ?: return
        event.consume()
        val entry = SpiritLeapLogic.classTarget(sortedTargets(screen), dungeonClass)
        if (entry == null) ClientFeedback.sendActionbar("no ${dungeonClass.name.lowercase()} to leap to") else leap(screen, entry)
    }

    private fun leap(screen: AbstractContainerScreen<*>, entry: LeapTarget) {
        val slot = entry.slot
        if (slot == null || !entry.canLeap) {
            ClientFeedback.sendActionbar("cant leap to ${entry.name}")
            return
        }
        if (screen.menu !== Minecraft.getInstance().player?.containerMenu) return
        val head = screen.chestSlots().getOrNull(slot)?.takeIf { it.isActive }?.let(heads::forSlot) ?: return
        if (head.status != LeapStatus.READY || !head.name.equals(entry.name, ignoreCase = true)) return
        ContainerOverlays.middleClickSlot(screen, slot)
    }
}
