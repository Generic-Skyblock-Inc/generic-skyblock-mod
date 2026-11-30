package dev.gsm.features.general.profileviewer

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.repo.NeuLeveling
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import net.minecraft.client.gui.GuiGraphicsExtractor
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
    private val buildView: (ProfileData, List<CollectionDefinition>) -> ProfileView,
    private val leveling: () -> NeuLeveling?,
) : Screen(Component.literal("profile viewer")) {
    private sealed interface Hit {
        data class Page(val page: ProfilePage) : Hit
        data class Inventory(val kind: InventoryKind) : Hit
        data object NextProfile : Hit
        data class TurnPage(val step: Int) : Hit
    }

    private class Button(val hit: Hit, val area: ProfileLayout.Rect, val label: String, val selected: Boolean)

    var load: ProfileLoad = load
        set(value) {
            field = value
            views.clear()
            profileIndex = 0
            scroll = 0
        }

    private val views = HashMap<String, ProfileView>()
    private var profileIndex = 0
    private var page = ProfilePage.OVERVIEW
    private var inventoryKind = InventoryKind.INVENTORY
    private var inventoryPage = 0
    private var scroll = 0
    private var contentHeight = 0
    private var buttons: List<Button> = emptyList()
    private var panel = ProfileLayout.Rect(0, 0, 0, 0)
    private var tabAreas: List<ProfileLayout.Rect> = emptyList()
    private var body = ProfileLayout.Rect(0, 0, 0, 0)

    override fun init() {
        panel = ProfileLayout.panel(width, height, MARGIN, MAX_WIDTH)
        val inner = panel.width - 2 * PADDING
        tabAreas = ProfileLayout.flow(ProfilePage.entries.map { font.width(it.label) + 8 }, panel.x + PADDING, panel.y + HEADER, inner, BUTTON_HEIGHT, 2)
        val top = (tabAreas.maxOfOrNull { it.bottom } ?: (panel.y + HEADER)) + 6
        body = ProfileLayout.Rect(panel.x + PADDING, top, inner, (panel.bottom - PADDING - top).coerceAtLeast(0))
    }

    override fun isPauseScreen(): Boolean = false

    private fun currentView(): ProfileView? {
        val ready = load as? ProfileLoad.Ready ?: return null
        val data = ready.loaded.profiles.getOrNull(profileIndex) ?: return null
        return views.getOrPut(data.profileId) { buildView(data, ready.loaded.collections) }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        graphics.fill(panel.x, panel.y, panel.right, panel.bottom, UiTheme.panel)
        graphics.outline(panel.x, panel.y, panel.width, panel.height, UiTheme.outline)
        val buttons = ArrayList<Button>()
        when (val state = load) {
            is ProfileLoad.Loading -> {
                drawTitle(graphics, state.name, null)
                graphics.centeredText(font, "loading ${state.name}", panel.x + panel.width / 2, body.y + body.height / 2, UiTheme.muted)
            }
            is ProfileLoad.Failed -> {
                drawTitle(graphics, state.name, null)
                graphics.centeredText(font, state.message, panel.x + panel.width / 2, body.y + body.height / 2, UiTheme.error)
            }
            is ProfileLoad.Ready -> {
                val view = currentView()
                if (view == null) {
                    drawTitle(graphics, state.name, null)
                    graphics.centeredText(font, "no skyblock profiles", panel.x + panel.width / 2, body.y + body.height / 2, UiTheme.muted)
                } else {
                    drawTitle(graphics, state.name, view.data)
                    if (state.loaded.profiles.size > 1) buttons += profileButton()
                    buttons += pageTabs()
                    drawBody(graphics, view, buttons, mouseX, mouseY)
                }
            }
        }
        this.buttons = buttons
        for (button in buttons) drawButton(graphics, button, button.area.contains(mouseX, mouseY))
    }

    private fun drawTitle(graphics: GuiGraphicsExtractor, name: String, data: ProfileData?) {
        val title = listOfNotNull(name, data?.label).joinToString(" · ")
        graphics.text(font, title, panel.x + PADDING, panel.y + PADDING + 3, UiTheme.text, false)
    }

    private fun profileButton(): Button {
        val label = "switch profile"
        val width = font.width(label) + 8
        val area = ProfileLayout.Rect(panel.right - PADDING - width, panel.y + PADDING, width, BUTTON_HEIGHT)
        return Button(Hit.NextProfile, area, label, false)
    }

    private fun pageTabs(): List<Button> = tabAreas.mapIndexed { index, area ->
        val entry = ProfilePage.entries[index]
        Button(Hit.Page(entry), area, entry.label, entry == page)
    }

    private fun drawButton(graphics: GuiGraphicsExtractor, button: Button, hovered: Boolean) {
        val area = button.area
        graphics.fill(area.x, area.y, area.right, area.bottom, when {
            button.selected -> UiTheme.selected
            hovered -> UiTheme.hover
            else -> UiTheme.raised
        })
        if (button.selected) graphics.fill(area.x, area.bottom - 1, area.right, area.bottom, UiTheme.accent)
        val color = if (button.selected || hovered) UiTheme.text else UiTheme.secondary
        graphics.text(font, button.label, area.x + (area.width - font.width(button.label)) / 2, area.y + 3, color, false)
    }

    private fun drawBody(graphics: GuiGraphicsExtractor, view: ProfileView, buttons: MutableList<Button>, mouseX: Int, mouseY: Int) {
        if (page == ProfilePage.INVENTORY) {
            drawInventory(graphics, view, buttons, mouseX, mouseY)
            return
        }
        if (page == ProfilePage.PETS) {
            drawGrid(graphics, view.pets, body.x, body.y, mouseX, mouseY, emptyText = "no pets or pets api off")
            return
        }
        graphics.enableScissor(body.x, body.y, body.right, body.bottom)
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
        lines.draw(graphics)
        graphics.disableScissor()
        contentHeight = lines.height
        scroll = scroll.coerceIn(0, (contentHeight - body.height).coerceAtLeast(0))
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
        lines.pair("slayer xp", formatCoins(data.slayers.values.sumOf { it.xp }))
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
            graphics.text(font, "inventory api off", body.x, body.y, UiTheme.muted, false)
            return
        }
        if (inventoryKind !in kinds) inventoryKind = kinds.first()
        val pagerWidth = 2 * BUTTON_HEIGHT + 40
        val kindAreas = ProfileLayout.flow(kinds.map { font.width(it.label) + 8 }, body.x, body.y, body.width - pagerWidth, BUTTON_HEIGHT, 2)
        kindAreas.forEachIndexed { index, area ->
            buttons += Button(Hit.Inventory(kinds[index]), area, kinds[index].label, kinds[index] == inventoryKind)
        }
        val gridTop = kindAreas.maxOf { it.bottom } + 6
        when (val inventory = view.inventories.getValue(inventoryKind)) {
            is InventoryView.Unreadable -> graphics.text(font, "could not read ${inventoryKind.label}: ${inventory.reason}", body.x, gridTop, UiTheme.error, false)
            is InventoryView.Pages -> {
                inventoryPage = inventoryPage.coerceIn(0, (inventory.pages.size - 1).coerceAtLeast(0))
                if (inventory.pages.size > 1) {
                    val label = "${inventoryPage + 1}/${inventory.pages.size}"
                    val right = body.right
                    buttons += Button(Hit.TurnPage(1), ProfileLayout.Rect(right - BUTTON_HEIGHT, body.y, BUTTON_HEIGHT, BUTTON_HEIGHT), ">", false)
                    buttons += Button(Hit.TurnPage(-1), ProfileLayout.Rect(right - 2 * BUTTON_HEIGHT - 2, body.y, BUTTON_HEIGHT, BUTTON_HEIGHT), "<", false)
                    graphics.text(font, label, right - 2 * BUTTON_HEIGHT - 6 - font.width(label), body.y + 3, UiTheme.muted, false)
                }
                val stacks = inventory.pages.getOrNull(inventoryPage).orEmpty()
                if (inventoryKind == InventoryKind.WARDROBE && view.data.wardrobeEquippedSlot != null) {
                    graphics.text(font, "equipped slot ${view.data.wardrobeEquippedSlot}", body.x, body.bottom - 10, UiTheme.muted, false)
                }
                drawGrid(graphics, stacks, body.x, gridTop, mouseX, mouseY, emptyText = "empty")
            }
        }
    }

    private fun drawGrid(
        graphics: GuiGraphicsExtractor, stacks: List<ItemStack>, x: Int, y: Int, mouseX: Int, mouseY: Int, emptyText: String,
    ) {
        if (stacks.isEmpty()) {
            graphics.text(font, emptyText, x, y, UiTheme.muted, false)
            return
        }
        val columns = ProfileLayout.columns(body.width, ProfileLayout.SLOT, INVENTORY_COLUMNS)
        var hovered: ItemStack? = null
        stacks.forEachIndexed { index, stack ->
            val cell = ProfileLayout.cell(index, columns, x, y)
            if (cell.bottom > body.bottom) return@forEachIndexed
            graphics.fill(cell.x, cell.y, cell.right - 1, cell.bottom - 1, UiTheme.input)
            if (stack.isEmpty) return@forEachIndexed
            graphics.item(stack, cell.x + 1, cell.y + 1)
            graphics.itemDecorations(font, stack, cell.x + 1, cell.y + 1)
            if (cell.contains(mouseX, mouseY)) hovered = stack
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick)
        val x = event.x().roundToInt()
        val y = event.y().roundToInt()
        val hit = buttons.firstOrNull { it.area.contains(x, y) }?.hit ?: return super.mouseClicked(event, doubleClick)
        when (hit) {
            is Hit.Page -> {
                page = hit.page
                scroll = 0
            }
            is Hit.Inventory -> {
                inventoryKind = hit.kind
                inventoryPage = 0
            }
            Hit.NextProfile -> {
                val profiles = (load as? ProfileLoad.Ready)?.loaded?.profiles.orEmpty()
                if (profiles.isNotEmpty()) profileIndex = (profileIndex + 1) % profiles.size
                scroll = 0
                inventoryPage = 0
            }
            is Hit.TurnPage -> inventoryPage += hit.step
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (scrollY == 0.0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        if (page == ProfilePage.INVENTORY) {
            inventoryPage += if (scrollY > 0) -1 else 1
            return true
        }
        scroll = (scroll - (scrollY * SCROLL_STEP).roundToInt()).coerceIn(0, (contentHeight - body.height).coerceAtLeast(0))
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    private inner class TextPage(private val x: Int, private val top: Int, private val width: Int) {
        private val draws = ArrayList<(GuiGraphicsExtractor) -> Unit>()
        private var y = top

        val height: Int get() = y - top

        fun pair(label: String, value: String) {
            val rowY = y
            draws += { graphics ->
                graphics.text(font, label, x, rowY, UiTheme.secondary, false)
                graphics.text(font, value, x + width - font.width(value), rowY, UiTheme.text, false)
            }
            y += LINE
        }

        fun header(text: String) {
            val rowY = y
            draws += { graphics -> graphics.text(font, text, x, rowY, UiTheme.text, false) }
            y += LINE
        }

        fun note(text: String) {
            val rowY = y
            draws += { graphics -> graphics.text(font, text, x, rowY, UiTheme.muted, false) }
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
                    graphics.text(font, font.plainSubstrByWidth(value, columnWidth - 4), x + index * columnWidth, rowY, color, false)
                }
            }
            y += LINE
        }

        fun bar(label: String, level: LevelProgress) {
            val rowY = y
            val detail = if (level.maxed) "maxed · ${formatCoins(level.xp)}" else
                "${formatCoins(level.xp)} · ${formatCoins(level.xpToNext ?: 0.0)} to next"
            draws += { graphics ->
                val title = "$label ${ProfileText.level(level)}"
                graphics.text(font, title, x, rowY, UiTheme.text, false)
                graphics.text(font, detail, x + width - font.width(detail), rowY, UiTheme.muted, false)
                val barY = rowY + LINE
                val filled = if (level.maxed) width else (width * level.progress).roundToInt()
                graphics.fill(x, barY, x + width, barY + BAR, UiTheme.input)
                graphics.fill(x, barY, x + filled, barY + BAR, if (level.maxed) MAXED_COLOR else UiTheme.accent)
            }
            y += LINE + BAR + 4
        }

        fun draw(graphics: GuiGraphicsExtractor) = draws.forEach { it(graphics) }
    }

    private companion object {
        const val MARGIN = 8
        const val MAX_WIDTH = 420
        const val PADDING = 6
        const val HEADER = 22
        const val BUTTON_HEIGHT = 14
        const val LINE = 11
        const val BAR = 3
        const val SCROLL_STEP = 22
        const val INVENTORY_COLUMNS = 9
        val MAXED_COLOR = 0xFFE0B341.toInt()
    }
}
