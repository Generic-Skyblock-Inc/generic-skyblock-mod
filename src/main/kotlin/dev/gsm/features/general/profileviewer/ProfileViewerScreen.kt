package dev.gsm.features.general.profileviewer

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuLeveling
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.economy.ItemValueRules
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import kotlin.math.roundToInt

internal enum class ProfilePage(val label: String) {
    OVERVIEW("overview"),
    SKILLS("skills"),
    SLAYERS("slayers"),
    DUNGEONS("dungeons"),
    COLLECTIONS("collections"),
    INVENTORY("inventory"),
    PETS("pets"),
    NETWORTH("networth"),
}

internal class ProfileViewerScreen(
    load: ProfileLoad,
    private val prices: () -> PriceService.Snapshot,
    private val repository: () -> NeuRepoIndex?,
    rules: () -> ItemValueRules,
    private val lookup: (String) -> Unit,
) : Screen(Component.literal("profile viewer")) {
    private sealed interface Hit {
        data class Page(val page: ProfilePage) : Hit
        data class Inventory(val kind: InventoryKind) : Hit
        data object NextProfile : Hit
        data object Lookup : Hit
        data class TurnPage(val step: Int) : Hit
    }

    private class Button(val hit: Hit, val area: ProfileLayout.Rect, val label: String, val selected: Boolean)

    var load: ProfileLoad = load
        set(value) {
            field = value
            views.clear()
            profileIndex = 0
            inventoryPage = 0
            scroll = 0
            scrollLimit = 0
            buttons = emptyList()
        }

    private lateinit var playerName: EditBox
    private lateinit var lookupArea: ProfileLayout.Rect
    private var nameError: String? = null
    private val views = ProfileViewCache(rules)
    private var profileIndex = 0
    private var page = ProfilePage.OVERVIEW
    private var inventoryKind = InventoryKind.INVENTORY
    private var inventoryPage = 0
    private var inventoryPageCount = 0
    private var scroll = 0
    private var scrollLimit = 0
    private var scrollArea = ProfileLayout.Rect(0, 0, 0, 0)
    private var buttons: List<Button> = emptyList()
    private var panel = ProfileLayout.Rect(0, 0, 0, 0)
    private var tabAreas: List<ProfileLayout.Rect> = emptyList()
    private var body = ProfileLayout.Rect(0, 0, 0, 0)

    override fun init() {
        panel = ProfileLayout.panel(width, height, MARGIN, MAX_WIDTH)
        val inner = (panel.width - 2 * PADDING).coerceAtLeast(0)
        val previous = if (::playerName.isInitialized) playerName.value else load.name
        val lookupWidth = minOf(font.width("lookup") + 10, inner / 3)
        lookupArea = ProfileLayout.Rect(panel.right - PADDING - lookupWidth, panel.y + 23, lookupWidth, BUTTON_HEIGHT)
        playerName = EditBox(font, panel.x + PADDING, lookupArea.y, (inner - lookupWidth - 3).coerceAtLeast(1), BUTTON_HEIGHT, Component.literal("player name")).apply {
            setMaxLength(16)
            value = previous
            setResponder { nameError = null }
        }
        addWidget(playerName)
        tabAreas = ProfileLayout.flow(ProfilePage.entries.map { font.width(it.label) + 8 }, panel.x + PADDING, panel.y + HEADER, inner, BUTTON_HEIGHT, 2)
        val top = (tabAreas.maxOfOrNull { it.bottom } ?: (panel.y + HEADER)) + 6
        body = ProfileLayout.Rect(panel.x + PADDING, top, inner, (panel.bottom - PADDING - top).coerceAtLeast(0))
    }

    override fun setInitialFocus() {
        if (load is ProfileLoad.Failed) setInitialFocus(playerName)
    }

    override fun isPauseScreen(): Boolean = false

    private fun currentView(): ProfileView? {
        val ready = load as? ProfileLoad.Ready ?: return null
        val data = ready.loaded.profiles.getOrNull(profileIndex) ?: return null
        return views.get(data, ready.loaded.collections, prices(), repository())
    }

    private fun leveling() = repository()?.leveling

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        RoundedBoxes.outlined(graphics, panel.x, panel.y, panel.right, panel.bottom, UiTheme.panel, UiTheme.outline)
        scrollLimit = 0
        inventoryPageCount = 0
        scrollArea = body
        val buttons = arrayListOf(Button(Hit.Lookup, lookupArea, if (load is ProfileLoad.Failed && load.name == playerName.value) "retry" else "lookup", false))
        val error = nameError
        if (error != null) {
            drawTitle(graphics, load.name, null)
            drawStatus(graphics, error, UiTheme.error)
        } else when (val state = load) {
            is ProfileLoad.Loading -> {
                drawTitle(graphics, state.name, null)
                drawStatus(graphics, "loading profile", UiTheme.muted)
            }
            is ProfileLoad.Failed -> {
                drawTitle(graphics, state.name, null)
                drawStatus(graphics, state.message, UiTheme.error)
            }
            is ProfileLoad.Ready -> {
                val view = currentView()
                if (view == null) {
                    drawTitle(graphics, state.name, null)
                    drawStatus(graphics, "no skyblock profiles", UiTheme.muted)
                } else {
                    val switcher = if (state.loaded.profiles.size > 1) profileButton() else null
                    drawTitle(graphics, state.name, view.data, switcher?.area?.x ?: panel.right)
                    switcher?.let(buttons::add)
                    buttons += pageTabs()
                    drawBody(graphics, view, buttons, mouseX, mouseY)
                }
            }
        }
        playerName.extractRenderState(graphics, mouseX, mouseY, a)
        this.buttons = buttons.filter { it.area.width > 0 && it.area.bottom <= panel.bottom }
        for (button in this.buttons) drawButton(graphics, button, button.area.contains(mouseX, mouseY))
    }

    private fun drawStatus(graphics: GuiGraphicsExtractor, message: String, color: Int) {
        val shown = fitText(message, panel.width - 2 * PADDING)
        graphics.centeredText(font, shown, panel.x + panel.width / 2, panel.y + (panel.height - font.lineHeight) / 2, color)
    }

    private fun drawTitle(graphics: GuiGraphicsExtractor, name: String, data: ProfileData?, right: Int = panel.right) {
        val title = listOfNotNull(name, data?.label).joinToString(", ")
        val left = panel.x + PADDING
        graphics.text(font, fitText(title, right - left - PADDING), left, panel.y + PADDING + 3, UiTheme.text, false)
    }

    private fun profileButton(): Button {
        val label = "switch profile"
        val width = minOf(font.width(label) + 8, panel.width / 2)
        val area = ProfileLayout.Rect(panel.right - PADDING - width, panel.y + PADDING, width, BUTTON_HEIGHT)
        return Button(Hit.NextProfile, area, label, false)
    }

    private fun pageTabs(): List<Button> = tabAreas.mapIndexed { index, area ->
        val entry = ProfilePage.entries[index]
        Button(Hit.Page(entry), area, entry.label, entry == page)
    }

    private fun drawButton(graphics: GuiGraphicsExtractor, button: Button, hovered: Boolean) {
        val area = button.area
        graphics.roundedFill(area.x, area.y, area.right, area.bottom, when {
            button.selected -> UiTheme.selected
            hovered -> UiTheme.hover
            else -> UiTheme.raised
        }, RoundedBoxes.CONTROL_RADIUS)
        if (button.selected) graphics.fill(area.x + UNDERLINE_INSET, area.bottom - 1, area.right - UNDERLINE_INSET, area.bottom, UiTheme.accent)
        val color = if (button.selected || hovered) UiTheme.text else UiTheme.secondary
        val label = fitText(button.label, area.width - 4)
        graphics.text(font, label, area.x + (area.width - font.width(label)) / 2, area.y + 3, color, false)
    }

    private fun drawBody(graphics: GuiGraphicsExtractor, view: ProfileView, buttons: MutableList<Button>, mouseX: Int, mouseY: Int) {
        if (body.width <= 0 || body.height <= 0) return
        if (page == ProfilePage.INVENTORY) {
            drawInventory(graphics, view, buttons, mouseX, mouseY)
            return
        }
        if (page == ProfilePage.PETS) {
            drawGrid(graphics, view.pets, body, mouseX, mouseY, emptyText = "no pet data")
            return
        }
        val lines = TextPage(body.x, body.y - scroll, body.width)
        when (page) {
            ProfilePage.OVERVIEW -> overview(lines, view)
            ProfilePage.SKILLS -> skills(lines, view.data)
            ProfilePage.SLAYERS -> slayers(lines, view.data)
            ProfilePage.DUNGEONS -> dungeons(lines, view.data)
            ProfilePage.COLLECTIONS -> collections(lines, view)
            ProfilePage.NETWORTH -> networth(lines, view.networth)
            ProfilePage.INVENTORY, ProfilePage.PETS -> Unit
        }
        scrollLimit = (lines.height - body.height).coerceAtLeast(0)
        val oldScroll = scroll
        scroll = scroll.coerceIn(0, scrollLimit)
        graphics.enableScissor(body.x, body.y, body.right, body.bottom)
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(0f, (oldScroll - scroll).toFloat())
            lines.draw(graphics)
        } finally {
            pose.popMatrix()
            graphics.disableScissor()
        }
    }

    private fun overview(lines: TextPage, view: ProfileView) {
        val data = view.data
        val leveling = leveling()
        data.skyBlockLevel?.let { lines.pair("skyblock level", ProfileText.level(it)) }
        data.purse?.let { lines.pair("purse", formatCoins(it)) }
        data.bank?.let { lines.pair("bank", formatCoins(it)) }
        lines.pair("networth", formatCoins(view.networth.total))
        if (leveling != null) {
            data.skillXp?.let { xp ->
                val levels = Skill.entries.filterNot { it.cosmetic }.map { skillLevel(it, xp[it] ?: 0.0, data, leveling) }
                lines.pair("skill average", ProfileText.level(ProfileLeveling.average(levels)))
            } ?: lines.note("skills api off")
            data.dungeons?.let { lines.pair("catacombs", ProfileText.level(ProfileLeveling.catacombs(it.catacombsXp, leveling))) }
            data.hotmXp?.let { lines.pair("heart of the mountain", ProfileText.level(ProfileLeveling.hotm(it, leveling))) }
        } else {
            lines.note("levels need the neu repo, still loading")
        }
        if (data.slayers.isNotEmpty()) lines.pair("slayer xp", formatCoins(data.slayers.values.sumOf { it.xp }))
        data.magicalPower?.let { lines.pair("magical power", it.toString()) }
        data.dungeons?.secrets?.let { lines.pair("secrets", formatCoins(it.toDouble())) }
        lines.pair("pets", data.pets.size.toString())
    }

    private fun skills(lines: TextPage, data: ProfileData) {
        val xp = data.skillXp ?: return lines.note("skills api off")
        val leveling = leveling() ?: return lines.note("levels need the neu repo, still loading")
        for (skill in Skill.entries) lines.bar(skill.label, skillLevel(skill, xp[skill] ?: 0.0, data, leveling))
    }

    private fun skillLevel(skill: Skill, xp: Double, data: ProfileData, leveling: NeuLeveling): LevelProgress {
        val bonus = when (skill) {
            Skill.FARMING -> data.farmingCapBonus
            Skill.TAMING -> data.tamingCapBonus
            else -> 0
        }
        return ProfileLeveling.skill(skill, xp, leveling, bonus)
    }

    private fun slayers(lines: TextPage, data: ProfileData) {
        if (data.slayers.isEmpty()) return lines.note("no slayer data")
        val leveling = leveling()
        for (slayer in Slayer.entries) {
            val stats = data.slayers[slayer] ?: continue
            if (leveling != null) lines.bar(slayer.label, ProfileLeveling.slayer(slayer, stats.xp, leveling))
            else lines.pair(slayer.label, formatCoins(stats.xp))
            lines.note(stats.kills.mapIndexed { tier, kills -> "t${tier + 1} $kills" }.joinToString("  "))
        }
    }

    private fun dungeons(lines: TextPage, data: ProfileData) {
        val dungeons = data.dungeons ?: return lines.note("no dungeon data")
        val leveling = leveling()
        if (leveling != null) {
            lines.bar("catacombs", ProfileLeveling.catacombs(dungeons.catacombsXp, leveling))
            val classLevels = DungeonClass.entries.associateWith { ProfileLeveling.catacombs(dungeons.classXp[it] ?: 0.0, leveling) }
            for ((dungeonClass, level) in classLevels) {
                val label = if (dungeonClass == dungeons.selectedClass) "${dungeonClass.key} *" else dungeonClass.key
                lines.bar(label, level)
            }
            lines.pair("class average", ProfileText.level(ProfileLeveling.average(classLevels.values)))
        }
        dungeons.secrets?.let { lines.pair("secrets", formatCoins(it.toDouble())) }
        if (dungeons.floors.isEmpty()) return lines.note("no floor records")
        lines.gap()
        lines.columns(listOf("floor", "runs", "fastest", "s", "s+"), UiTheme.muted)
        for (floor in dungeons.floors) {
            lines.columns(listOf(floor.label, floor.completions.toString(), time(floor.fastestMs), time(floor.fastestSMs), time(floor.fastestSPlusMs)))
        }
    }

    private fun time(millis: Long?): String = millis?.let(::formatDuration) ?: "-"

    private fun collections(lines: TextPage, view: ProfileView) {
        if (view.data.collections == null) return lines.note("collections api off")
        if (view.collections.isEmpty()) return lines.note("collection tiers unavailable")
        for (category in view.collections) {
            lines.pair(category.name, "${category.maxedCount}/${category.collections.size} maxed")
        }
        for (category in view.collections) {
            lines.gap()
            lines.header(category.name)
            for (entry in category.collections) {
                val tier = if (entry.maxed) "§6${entry.tier}/${entry.maxTier}" else "${entry.tier}/${entry.maxTier}"
                lines.columns(listOf(entry.definition.name.lowercase(), tier, formatCoins(entry.amount.toDouble())))
            }
        }
    }

    private fun networth(lines: TextPage, networth: Networth) {
        lines.pair("total", formatCoins(networth.total))
        lines.gap()
        for (line in networth.lines.sortedByDescending { it.coins }) lines.pair(line.label, formatCoins(line.coins))
        lines.gap()
        lines.note("estimate from current prices, pets priced at their tier")
    }

    private fun drawInventory(graphics: GuiGraphicsExtractor, view: ProfileView, buttons: MutableList<Button>, mouseX: Int, mouseY: Int) {
        val kinds = InventoryKind.entries.filter { it in view.inventories }
        if (kinds.isEmpty()) {
            drawInventoryStatus(graphics, "no inventory data", body.y, UiTheme.muted)
            return
        }
        if (inventoryKind !in kinds) {
            inventoryKind = kinds.first()
            inventoryPage = 0
            scroll = 0
        }
        val kindAreas = ProfileLayout.flow(kinds.map { font.width(it.label) + 8 }, body.x, body.y, body.width, BUTTON_HEIGHT, 2)
        kindAreas.forEachIndexed { index, area ->
            buttons += Button(Hit.Inventory(kinds[index]), area, kinds[index].label, kinds[index] == inventoryKind)
        }
        var gridTop = kindAreas.maxOf { it.bottom } + 6
        when (val inventory = view.inventories.getValue(inventoryKind)) {
            is InventoryView.Unreadable -> drawInventoryStatus(graphics, inventory.reason, gridTop, UiTheme.error)
            is InventoryView.Pages -> {
                inventoryPageCount = inventory.pages.size
                inventoryPage = inventoryPage.coerceIn(0, (inventory.pages.size - 1).coerceAtLeast(0))
                val paginated = inventory.pages.size > 1
                val equipped = view.data.wardrobeEquippedSlot?.takeIf { inventoryKind == InventoryKind.WARDROBE }
                if ((paginated || equipped != null) && gridTop + BUTTON_HEIGHT <= body.bottom) {
                    var detailsRight = body.right
                    if (paginated && body.width >= 2 * BUTTON_HEIGHT + 2) {
                        val label = "${inventoryPage + 1}/${inventory.pages.size}"
                        val left = body.right - 2 * BUTTON_HEIGHT - 2
                        if (inventoryPage < inventory.pages.lastIndex) {
                            buttons += Button(Hit.TurnPage(1), ProfileLayout.Rect(left + BUTTON_HEIGHT + 2, gridTop, BUTTON_HEIGHT, BUTTON_HEIGHT), ">", false)
                        }
                        if (inventoryPage > 0) {
                            buttons += Button(Hit.TurnPage(-1), ProfileLayout.Rect(left, gridTop, BUTTON_HEIGHT, BUTTON_HEIGHT), "<", false)
                        }
                        val labelX = left - 4 - font.width(label)
                        if (labelX >= body.x) {
                            graphics.text(font, label, labelX, gridTop + 3, UiTheme.muted, false)
                            detailsRight = labelX - 4
                        } else detailsRight = left - 4
                    }
                    if (equipped != null) {
                        val label = fitText("equipped slot $equipped", detailsRight - body.x)
                        graphics.text(font, label, body.x, gridTop + 3, UiTheme.muted, false)
                    }
                    gridTop += BUTTON_HEIGHT + 4
                }
                val stacks = inventory.pages.getOrNull(inventoryPage).orEmpty()
                val viewport = ProfileLayout.Rect(body.x, gridTop, body.width, (body.bottom - gridTop).coerceAtLeast(0))
                drawGrid(graphics, stacks, viewport, mouseX, mouseY, emptyText = "empty")
            }
        }
    }

    private fun drawInventoryStatus(graphics: GuiGraphicsExtractor, message: String, y: Int, color: Int) {
        if (y + font.lineHeight <= body.bottom) graphics.text(font, fitText(message, body.width), body.x, y, color, false)
    }

    private fun drawGrid(
        graphics: GuiGraphicsExtractor, stacks: List<ItemStack>, viewport: ProfileLayout.Rect, mouseX: Int, mouseY: Int, emptyText: String,
    ) {
        scrollArea = viewport
        if (stacks.all { it.isEmpty }) {
            drawInventoryStatus(graphics, emptyText, viewport.y, UiTheme.muted)
            return
        }
        if (viewport.height <= 0 || viewport.width < ProfileLayout.SLOT) return
        val columns = ProfileLayout.columns(viewport.width, ProfileLayout.SLOT, INVENTORY_COLUMNS)
        val rows = Math.ceilDiv(stacks.size, columns)
        scrollLimit = (rows * ProfileLayout.SLOT - viewport.height).coerceAtLeast(0)
        scroll = scroll.coerceIn(0, scrollLimit)
        val first = scroll / ProfileLayout.SLOT * columns
        val end = minOf(stacks.size, Math.ceilDiv(scroll + viewport.height, ProfileLayout.SLOT) * columns)
        val mouseInGrid = viewport.contains(mouseX, mouseY)
        var hovered: ItemStack? = null
        graphics.enableScissor(viewport.x, viewport.y, viewport.right, viewport.bottom)
        try {
            for (index in first until end) {
                val stack = stacks[index]
                val cell = ProfileLayout.cell(index, columns, viewport.x, viewport.y - scroll)
                graphics.fill(cell.x, cell.y, cell.right - 1, cell.bottom - 1, UiTheme.input)
                if (stack.isEmpty) continue
                graphics.item(stack, cell.x + 1, cell.y + 1)
                graphics.itemDecorations(font, stack, cell.x + 1, cell.y + 1)
                if (mouseInGrid && cell.contains(mouseX, mouseY)) hovered = stack
            }
        } finally {
            graphics.disableScissor()
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = event.x().toInt()
        val y = event.y().toInt()
        val hit = buttons.firstOrNull { it.area.contains(x, y) }?.hit ?: return super.mouseClicked(event, doubleClick)
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && hit == Hit.NextProfile) {
            cycleProfile(-1)
            return true
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        clearFocus()
        when (hit) {
            Hit.Lookup -> submitName()
            is Hit.Page -> {
                page = hit.page
                scroll = 0
            }
            is Hit.Inventory -> {
                inventoryKind = hit.kind
                inventoryPage = 0
                scroll = 0
            }
            Hit.NextProfile -> cycleProfile(1)
            is Hit.TurnPage -> {
                inventoryPage += hit.step
                scroll = 0
            }
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (scrollY == 0.0 || !scrollArea.contains(mouseX.toInt(), mouseY.toInt())) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        }
        if (page == ProfilePage.INVENTORY && inventoryPageCount > 1 && scrollLimit == 0) {
            inventoryPage = (inventoryPage + if (scrollY > 0) -1 else 1).coerceIn(0, inventoryPageCount - 1)
            return true
        }
        if (scrollLimit == 0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        scroll = (scroll - (scrollY * SCROLL_STEP).roundToInt()).coerceIn(0, scrollLimit)
        return true
    }

    private fun cycleProfile(step: Int) {
        val count = (load as? ProfileLoad.Ready)?.loaded?.profiles?.size ?: return
        profileIndex = ProfileLayout.cycle(profileIndex, step, count)
        inventoryPage = 0
        scroll = 0
    }

    private fun submitName() {
        val name = playerName.value.trim()
        if (ProfileNames.valid(name)) lookup(name) else {
            nameError = "enter a valid player name"
            setFocused(playerName)
        }
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        if (event.hasControlDown() && key == InputConstants.KEY_F) {
            setFocused(playerName)
            playerName.moveCursorToEnd(false)
            playerName.setHighlightPos(0)
            return true
        }
        if (playerName.isFocused) {
            if (event.isConfirmation) submitName() else if (event.isEscape || key == InputConstants.KEY_TAB) clearFocus() else return super.keyPressed(event)
            return true
        }
        if (load is ProfileLoad.Failed && event.isConfirmation) {
            submitName()
            return true
        }
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        if (load is ProfileLoad.Ready) {
            when (key) {
                in InputConstants.KEY_1 until InputConstants.KEY_1 + ProfilePage.entries.size -> {
                    page = ProfilePage.entries[key - InputConstants.KEY_1]
                    scroll = 0
                }
                InputConstants.KEY_TAB -> {
                    page = ProfilePage.entries[ProfileLayout.cycle(page.ordinal, if (event.hasShiftDown()) -1 else 1, ProfilePage.entries.size)]
                    scroll = 0
                }
                InputConstants.KEY_LEFT, InputConstants.KEY_RIGHT -> {
                    val step = if (key == InputConstants.KEY_LEFT) -1 else 1
                    if (page == ProfilePage.INVENTORY && inventoryPageCount > 1 && !event.hasShiftDown()) {
                        inventoryPage = (inventoryPage + step).coerceIn(0, inventoryPageCount - 1)
                        scroll = 0
                    } else cycleProfile(step)
                }
                InputConstants.KEY_UP, InputConstants.KEY_DOWN, InputConstants.KEY_PAGEUP, InputConstants.KEY_PAGEDOWN -> {
                    val amount = if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN) SCROLL_STEP else scrollArea.height
                    val step = if (key == InputConstants.KEY_UP || key == InputConstants.KEY_PAGEUP) -amount else amount
                    scroll = (scroll + step).coerceIn(0, scrollLimit)
                }
                else -> return super.keyPressed(event)
            }
            return true
        }
        return super.keyPressed(event)
    }

    private fun fitText(text: String, width: Int): String = when {
        width <= 0 -> ""
        font.width(text) <= width -> text
        font.width("…") >= width -> font.plainSubstrByWidth(text, width)
        else -> font.plainSubstrByWidth(text, width - font.width("…")) + "…"
    }

    private inner class TextPage(private val x: Int, private val top: Int, private val width: Int) {
        private val draws = ArrayList<(GuiGraphicsExtractor) -> Unit>()
        private var y = top

        val height: Int get() = y - top

        fun pair(label: String, value: String) {
            split(label, value, UiTheme.secondary, UiTheme.text)
            y += LINE
        }

        fun header(text: String) {
            val rowY = y
            draws += { graphics -> graphics.text(font, fitText(text, width), x, rowY, UiTheme.text, false) }
            y += LINE
        }

        fun note(text: String) {
            val rowY = y
            draws += { graphics -> graphics.text(font, fitText(text, width), x, rowY, UiTheme.muted, false) }
            y += LINE
        }

        fun gap() {
            y += LINE / 2
        }

        fun columns(values: List<String>, color: Int = UiTheme.secondary) {
            val rowY = y
            val columnWidth = width / values.size.coerceAtLeast(1)
            draws += { graphics ->
                values.forEachIndexed { index, value ->
                    graphics.text(font, fitText(value, columnWidth - 4), x + index * columnWidth, rowY, color, false)
                }
            }
            y += LINE
        }

        fun bar(label: String, level: LevelProgress) {
            val rowY = y
            val detail = if (level.maxed) "maxed, ${formatCoins(level.xp)}" else
                "${formatCoins(level.xp)}, ${formatCoins(level.xpToNext ?: 0.0)} to next"
            split("$label ${ProfileText.level(level)}", detail, UiTheme.text, UiTheme.muted)
            draws += { graphics ->
                val barY = rowY + LINE
                val filled = if (level.maxed) width else (width * level.progress).roundToInt()
                graphics.roundedFill(x, barY, x + width, barY + BAR, UiTheme.input, RoundedBoxes.CONTROL_RADIUS)
                graphics.roundedFill(x, barY, x + filled, barY + BAR, if (level.maxed) MAXED_COLOR else UiTheme.accent, RoundedBoxes.CONTROL_RADIUS)
            }
            y += LINE + BAR + 4
        }

        private fun split(label: String, value: String, labelColor: Int, valueColor: Int) {
            val rowY = y
            draws += { graphics ->
                val right = fitText(value, width / 2)
                val rightX = x + width - font.width(right)
                val left = fitText(label, rightX - x - 4)
                graphics.text(font, left, x, rowY, labelColor, false)
                graphics.text(font, right, rightX, rowY, valueColor, false)
            }
        }

        fun draw(graphics: GuiGraphicsExtractor) = draws.forEach { it(graphics) }
    }

    private companion object {
        const val MARGIN = 8
        const val MAX_WIDTH = 420
        const val PADDING = 6
        const val HEADER = 41
        const val BUTTON_HEIGHT = 14
        const val LINE = 11
        const val BAR = 3
        const val UNDERLINE_INSET = RoundedBoxes.CONTROL_RADIUS.toInt()
        const val SCROLL_STEP = 22
        const val INVENTORY_COLUMNS = 9
        val MAXED_COLOR = 0xFFE0B341.toInt()
    }
}
