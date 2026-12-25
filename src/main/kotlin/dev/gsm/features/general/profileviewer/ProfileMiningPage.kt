package dev.gsm.features.general.profileviewer

import dev.gsm.core.repo.NeuConstants
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.features.mining.HotmLogic
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.formatShortDurationToMinutes
import dev.gsm.util.obj
import kotlinx.serialization.json.JsonObject
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore

internal data class HotmNode(val id: String, val name: String, val column: Int, val row: Int, val maxLevel: Int, val ability: Boolean)

internal object HotmLayout {
    const val COLUMNS = 7
    const val CORE = "core_of_the_mountain"
    private val layout = NeuConstants.file("hotmlayout.json", ::parse)

    val nodes: List<HotmNode>? get() = layout.value

    fun parse(content: String): List<HotmNode> {
        val perks = (JsonFiles.compactJson.parseToJsonElement(content) as? JsonObject)?.obj("hotm")?.obj("perks").orEmpty()
        val nodes = perks.mapNotNull { (id, value) ->
            val perk = value as? JsonObject ?: return@mapNotNull null
            HotmNode(
                id = id,
                name = perk.text("name") ?: return@mapNotNull null,
                column = perk.number("x")?.toInt()?.takeIf { it in 0 until COLUMNS } ?: return@mapNotNull null,
                row = perk.number("y")?.toInt()?.takeIf { it in 0..20 } ?: return@mapNotNull null,
                maxLevel = perk.number("maxLevel")?.toInt() ?: 1,
                ability = perk.text("item")?.startsWith("(api") == true,
            )
        }
        require(nodes.isNotEmpty()) { "No HOTM layout" }
        return nodes
    }
}

internal object ProfileMiningPage {
    private const val NODE_GAP = 5f
    private const val FORGE_ROW = 36f
    private const val CRYSTAL_ROW = 26f
    private val nucleusCrystals = setOf("Jade", "Amber", "Amethyst", "Sapphire", "Topaz")

    fun draw(ctx: ProfilePageContext): Float {
        val data = ctx.view.data
        val mining = data.mining
        if (mining == null || mining == MiningStats()) {
            return ProfilePages.drawEmptyState(ctx.draw, ctx.content, "No mining data", "this player hasn't started the heart of the mountain")
        }
        val top = ctx.content.y - ctx.scrollOffset
        val hotm = ctx.leveling?.let { leveling -> data.hotmXp?.let { ProfileLeveling.hotm(it, leveling) } }
        val nucleusRuns = mining.crystals.filter { it.name in nucleusCrystals }.minOfOrNull { it.placed } ?: 0
        val y = ProfileCards.strip(ctx, top, listOf(
            StripStat("HOTM", hotm?.let { ProfileText.level(it) } ?: "-", if (hotm?.maxed == true) ProfileColors.MAXED_GOLD else ProfileColors.MITHRIL),
            StripStat("Tokens Spent", mining.tree?.tokensSpent?.toString() ?: "-"),
            StripStat("Commission Milestone", mining.commissionTier.takeIf { it > 0 }?.let(SkyBlockNumbers::romanLevel) ?: "-"),
            StripStat("Nucleus Runs", formatInteger(nucleusRuns)),
        ))
        val twoColumns = ctx.content.w >= 560f
        val treeW = if (twoColumns) ctx.content.w * 0.55f else ctx.content.w
        val left = CardColumn(ctx.content.x, treeW, y)
        drawTree(ctx, left, mining.tree)
        val right = if (twoColumns) CardColumn(left.x + treeW + ProfileCards.GAP, ctx.content.w - treeW - ProfileCards.GAP, y)
        else CardColumn(ctx.content.x, ctx.content.w, left.bottom + ProfileCards.GAP)
        drawPowder(ctx, right, data.powder, mining.powderLeft)
        drawForge(ctx, right, mining)
        drawCrystals(ctx, right, mining.crystals)
        mining.glacite?.let { ProfileCards.rows(ctx, right, "Glacite Tunnels", glaciteRows(ctx, it)) }
        return maxOf(left.bottom, right.bottom) - top + ProfileCards.GAP
    }

    private fun drawTree(ctx: ProfilePageContext, column: CardColumn, tree: MiningTree?) {
        val nodes = HotmLayout.nodes
        if (tree == null || nodes == null) {
            val box = column.place(ProfileCards.HEADER + 40f)
            ProfileCards.card(ctx, box, "Heart of the Mountain")
            ctx.draw.text(
                if (tree == null) "No perks unlocked" else "Loading the tree layout", box.x + ProfileCards.PAD, box.y + ProfileCards.HEADER + 16f, UiTheme.muted, 12f,
            )
            return
        }
        val rows = nodes.maxOf { it.row } + 1
        val inner = column.w - ProfileCards.PAD * 2f
        val cell = ((inner - (HotmLayout.COLUMNS - 1) * NODE_GAP) / HotmLayout.COLUMNS).coerceAtMost(46f)
        val box = column.place(ProfileCards.HEADER + rows * (cell + NODE_GAP) + 7f)
        val maxed = nodes.count { (tree.levels[it.id] ?: 0) >= it.maxLevel }
        ProfileCards.card(ctx, box, "Heart of the Mountain", "$maxed/${nodes.size} maxed")
        val startX = box.x + (box.w - HotmLayout.COLUMNS * cell - (HotmLayout.COLUMNS - 1) * NODE_GAP) / 2f
        for (node in nodes) {
            val nodeBox = UiRect(startX + node.column * (cell + NODE_GAP), box.y + ProfileCards.HEADER + 2f + node.row * (cell + NODE_GAP), cell, cell)
            if (nodeBox.intersects(ctx.clip)) drawNode(ctx, nodeBox, node, tree)
        }
    }

    private fun drawNode(ctx: ProfilePageContext, box: UiRect, node: HotmNode, tree: MiningTree) {
        val draw = ctx.draw
        val level = tree.levels[node.id] ?: 0
        val maxed = level >= node.maxLevel
        val selected = node.ability && tree.ability == node.id
        val color = when {
            level == 0 -> UiTheme.muted
            node.id in tree.disabled -> ProfileColors.CRIMSON
            maxed -> ProfileColors.MITHRIL
            else -> ProfileColors.ACTIVE_GREEN
        }
        val hovered = ProfileCards.hovered(ctx, box)
        draw.outlined(
            box,
            if (level == 0) (if (hovered) UiTheme.hover else UiTheme.input) else ColorUtil.withAlpha(color, if (hovered) 0x34 else 0x1C),
            if (selected) UiTheme.accent else if (level == 0) UiTheme.divider else ColorUtil.withAlpha(color, if (hovered) 0xC0 else 0x60),
            UiTheme.controlRadius,
        )
        val icon = ItemStack(nodeItem(node, level))
        ctx.overlay.item(icon, UiRect(box.cx - 9f, box.y + 5f, 18f, 18f), iconSize = 18f, clip = ctx.clip)
        val label = if (level == 0) "-" else level.toString()
        draw.centered(label, UiRect(box.x, box.bottom - 17f, box.w, 13f), if (level == 0) UiTheme.muted else UiTheme.text, 10.5f, mono = true, strong = maxed)
        if (hovered) ctx.overlay.hoveredItem = nodeTooltip(icon, node, level, tree)
    }

    private fun nodeItem(node: HotmNode, level: Int): Item = when {
        node.id == HotmLayout.CORE -> Items.REDSTONE_BLOCK
        node.ability -> if (level > 0) Items.EMERALD_BLOCK else Items.COAL_BLOCK
        level == 0 -> Items.COAL
        level >= node.maxLevel -> Items.DIAMOND
        else -> Items.EMERALD
    }

    private fun nodeTooltip(icon: ItemStack, node: HotmNode, level: Int, tree: MiningTree): ItemStack {
        val perk = HotmLogic.perk(node.name)
        val lore = buildList {
            add(if (level == 0) "§cNot unlocked" else "§7Level $level§8/${node.maxLevel}")
            if (perk != null && level > 0) {
                val spent = formatInteger(perk.spentAt(level))
                add("§7Spent §f$spent §7${perk.powder.label} Powder")
                if (level < perk.maxLevel) add("§7Left to max §f${formatInteger(perk.costToMax(level))}")
            }
            if (level > 0 && node.id in tree.disabled) add("§cTurned off")
            if (node.ability && tree.ability == node.id) add("§aSelected pickaxe ability")
        }
        return icon.copy().apply {
            set(DataComponents.CUSTOM_NAME, ProfileItemStacks.legacyComponent((if (level > 0) "§a" else "§c") + node.name))
            set(DataComponents.LORE, ItemLore(lore.map(ProfileItemStacks::legacyComponent)))
        }
    }

    private fun drawPowder(ctx: ProfilePageContext, column: CardColumn, collected: MiningPowder?, left: MiningPowder?) {
        if (collected == null) return
        val draw = ctx.draw
        val box = column.place(ProfileCards.HEADER + 3f * 22f + 24f)
        ProfileCards.card(ctx, box, "Powder")
        val right = box.right - ProfileCards.PAD
        val leftColumn = right - 88f
        val headerY = box.y + ProfileCards.HEADER + 6f
        draw.textRight("Collected", right, headerY, UiTheme.muted, 10.5f)
        draw.textRight("Available", leftColumn, headerY, UiTheme.muted, 10.5f)
        listOf(
            Triple("Mithril", ProfileColors.MITHRIL, MiningPowder::mithril),
            Triple("Gemstone", ProfileColors.GEMSTONE, MiningPowder::gemstone),
            Triple("Glacite", ProfileColors.GLACITE, MiningPowder::glacite),
        ).forEachIndexed { index, (label, color, amount) ->
            val cy = headerY + 21f + index * 22f
            draw.circle(box.x + ProfileCards.PAD + 4f, cy, 3f, color)
            draw.text(label, box.x + ProfileCards.PAD + 14f, cy, UiTheme.text, 12f)
            draw.textRight(formatCoins(amount.get(collected).toDouble()), right, cy, UiTheme.text, 12f, mono = true)
            draw.textRight(formatCoins((left?.let(amount::get) ?: 0L).toDouble()), leftColumn, cy, color, 12f, mono = true)
        }
    }

    private fun drawForge(ctx: ProfilePageContext, column: CardColumn, mining: MiningStats) {
        val draw = ctx.draw
        val items = mining.forge
        val box = column.place(ProfileCards.HEADER + if (items.isEmpty()) 28f else items.size * FORGE_ROW + 5f)
        ProfileCards.card(ctx, box, "Forge", if (items.isEmpty()) "" else "${items.size} in use")
        if (items.isEmpty()) {
            draw.text("Nothing is forging", box.x + ProfileCards.PAD, box.y + ProfileCards.HEADER + 9f, UiTheme.muted, 12f)
            return
        }
        val now = System.currentTimeMillis()
        items.forEachIndexed { index, item ->
            val row = UiRect(box.x + ProfileCards.PAD, box.y + ProfileCards.HEADER + index * FORGE_ROW, box.w - ProfileCards.PAD * 2f, FORGE_ROW - 4f)
            val slot = UiRect(row.x, row.cy - 14f, 28f, 28f)
            val stack = ProfileIcons.item(item.id, ctx.repo)
            ProfileDraw.itemSlot(draw, ctx.overlay, slot, stack, ctx.clip, decorations = false)
            val finish = forgeMillis(ctx, item.id, mining.tree)?.let { item.startedAt + it }
            val name = ctx.repo?.item(item.id)?.displayName?.let(ProfileDraw::cleanDisplayName) ?: ProfileText.titleCase(item.id)
            draw.text(name, slot.right + 9f, row.cy - 7f, UiTheme.text, 12f, maxWidth = row.right - slot.right - 9f)
            val (status, color) = when {
                finish == null -> "Started ${formatShortDurationToMinutes(now - item.startedAt)} ago" to UiTheme.muted
                finish <= now -> "Ready" to ProfileColors.ACTIVE_GREEN
                else -> "${formatShortDurationToMinutes(finish - now)} left" to UiTheme.secondary
            }
            draw.text(status, slot.right + 9f, row.cy + 8f, color, 11f)
            draw.textRight("Slot ${item.slot}", row.right, row.cy + 8f, UiTheme.muted, 10.5f)
        }
    }

    private fun forgeMillis(ctx: ProfilePageContext, id: String, tree: MiningTree?): Long? {
        val recipe = ctx.repo?.recipesFor(id)?.firstNotNullOfOrNull { it as? NeuRecipe.Forge } ?: return null
        return forgeMillis(recipe.durationSeconds, tree?.levels?.get("quick_forge") ?: 0)
    }

    fun forgeMillis(seconds: Long, quickForge: Int): Long {
        val saved = when {
            quickForge <= 0 -> 0.0
            quickForge >= 20 -> 0.3
            else -> 0.1 + quickForge * 0.005
        }
        return (seconds * 1_000 * (1 - saved)).toLong()
    }

    private fun drawCrystals(ctx: ProfilePageContext, column: CardColumn, crystals: List<CrystalStats>) {
        if (crystals.isEmpty()) return
        val draw = ctx.draw
        val columns = 3
        val box = column.place(ProfileCards.HEADER + Math.ceilDiv(crystals.size, columns) * CRYSTAL_ROW + 5f)
        ProfileCards.card(ctx, box, "Crystals", "${crystals.count { it.found > 0 }}/${crystals.size} found")
        val cellW = (box.w - ProfileCards.PAD * 2f) / columns
        crystals.forEachIndexed { index, crystal ->
            val cell = UiRect(box.x + ProfileCards.PAD + index % columns * cellW, box.y + ProfileCards.HEADER + index / columns * CRYSTAL_ROW, cellW, CRYSTAL_ROW)
            val color = when (crystal.state) {
                CrystalState.PLACED -> ProfileColors.ACTIVE_GREEN
                CrystalState.FOUND -> ProfileColors.COIN_GOLD
                CrystalState.MISSING -> UiTheme.muted
            }
            ctx.overlay.item(ProfileIcons.item("${crystal.name.uppercase()}_CRYSTAL", ctx.repo), UiRect(cell.x, cell.cy - 7f, 14f, 14f), iconSize = 14f, clip = ctx.clip)
            draw.text(crystal.name, cell.x + 18f, cell.cy, color, 11f, maxWidth = cellW - 22f)
            if (ProfileCards.hovered(ctx, cell)) {
                val state = when (crystal.state) {
                    CrystalState.PLACED -> "placed"
                    CrystalState.FOUND -> "in inventory"
                    CrystalState.MISSING -> "not held"
                }
                ctx.overlay.skijaTooltip = "${crystal.name} Crystal: $state, found ${formatInteger(crystal.found)} times"
            }
        }
    }

    private fun glaciteRows(ctx: ProfilePageContext, glacite: GlaciteStats): List<CardRow> = buildList {
        add(CardRow("Mineshafts Entered", formatInteger(glacite.mineshafts)))
        add(CardRow("Fossils Donated", glacite.fossils.size.toString(), tooltip = glacite.fossils.joinToString(", ").ifEmpty { null }))
        add(CardRow("Fossil Dust", formatInteger(glacite.fossilDust)))
        for ((corpse, count) in glacite.corpses.entries.sortedByDescending { it.value }) {
            add(CardRow("${ProfileText.titleCase(corpse)} Corpses", formatInteger(count)))
        }
    }
}
