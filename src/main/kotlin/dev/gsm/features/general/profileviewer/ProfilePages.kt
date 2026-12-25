package dev.gsm.features.general.profileviewer

import dev.gsm.core.repo.NeuLeveling
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatInteger
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.ItemStack
import java.util.Locale

internal enum class DungeonFloorFilter(val label: String) {
    ALL("All"),
    NORMAL("Normal"),
    MASTER("Master"),
}

internal enum class PetSort(val label: String) {
    RARITY("Rarity"),
    LEVEL("Level"),
    NAME("Name"),
}

internal class ProfilePageContext(
    val draw: UiDraw,
    val overlay: ProfileOverlayQueue,
    val view: ProfileView,
    val repo: NeuRepoIndex?,
    val skin: PlayerSkin,
    val content: UiRect,
    val clip: UiRect,
    val scrollOffset: Float,
    val avatarYaw: Float,
    val showArmor: Boolean,
    val dungeonFilter: DungeonFloorFilter,
    val collectionCategory: String?,
    val inventoryKind: InventoryKind,
    val inventoryPage: Int,
    val petSort: PetSort,
    val itemSearch: UiTextInput,
    val foundItems: List<FoundItem>?,
    val markedItem: ItemLocation?,
    val overview: OverviewLayout,
    val editingOverview: Boolean,
    val addHit: (UiRect, () -> Unit) -> Unit,
    val setAvatarBox: (UiRect) -> Unit,
    val setItemSearchBox: (UiRect) -> Unit,
    val onToggleArmor: () -> Unit,
    val onDungeonFilter: (DungeonFloorFilter) -> Unit,
    val onCollectionCategory: (String?) -> Unit,
    val onInventoryKind: (InventoryKind) -> Unit,
    val onInventoryPage: (Int) -> Unit,
    val onFindItem: (ItemLocation) -> Unit,
    val onPetSort: (PetSort) -> Unit,
    val onOpen: (ProfileDestination) -> Unit,
) {
    val leveling: NeuLeveling? get() = view.leveling

    fun registerHit(box: UiRect, action: () -> Unit) {
        if (box.intersects(clip)) addHit(box, action)
    }

    fun marks(kind: InventoryKind, page: Int, slot: Int): Boolean = markedItem == ItemLocation(kind, page, slot)
}

internal object ProfilePages {
    private const val GAP = 10f
    private const val MAGIC_PINK = 0xFFF472D0.toInt()

    fun summary(page: ProfilePage, view: ProfileView): String {
        val data = view.data
        val leveling = view.leveling
        return when (page) {
            ProfilePage.OVERVIEW -> ""
            ProfilePage.SKILLS -> if (leveling != null && data.skillXp != null) {
                val levels = Skill.entries.filterNot { it.cosmetic }.map { skillProgress(it, data.skillXp[it] ?: 0.0, data, leveling) }
                "Avg ${ProfileText.level(ProfileLeveling.average(levels))}"
            } else ""
            ProfilePage.SLAYERS -> if (data.slayers.isNotEmpty()) "${formatCoins(data.slayers.values.sumOf { it.xp })} XP" else ""
            ProfilePage.DUNGEONS -> if (leveling != null && data.dungeons != null) {
                "Cata ${ProfileText.level(ProfileLeveling.catacombs(data.dungeons.catacombsXp, leveling))}"
            } else ""
            ProfilePage.COLLECTIONS -> if (view.collections.isNotEmpty()) {
                val maxed = view.collections.sumOf { it.maxedCount }
                val total = view.collections.sumOf { it.collections.size }
                "$maxed/$total maxed"
            } else ""
            ProfilePage.INVENTORY -> {
                val total = view.inventoryCounts.values.sum()
                if (total > 0) "$total items" else ""
            }
            ProfilePage.PETS -> if (view.petEntries.isNotEmpty()) "${view.petEntries.size} pets" else ""
            ProfilePage.NETWORTH -> formatCoins(view.networth.total)
            ProfilePage.LOADOUTS -> data.loadouts?.saved?.size?.takeIf { it > 0 }?.let { "$it saved" }.orEmpty()
            ProfilePage.MINING -> if (leveling != null && data.hotmXp != null) {
                "HOTM ${ProfileText.level(ProfileLeveling.hotm(data.hotmXp, leveling))}"
            } else ""
            ProfilePage.GARDEN -> data.farming?.garden?.let { "${formatInteger(it.offersAccepted)} offers" }.orEmpty()
            ProfilePage.RIFT -> data.rift?.motes?.let { "${formatCoins(it)} motes" }.orEmpty()
            ProfilePage.RECENT -> ""
        }
    }

    fun drawOverview(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val x = ctx.content.x
        val y0 = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w

        val twoCol = w >= 520f
        val heroW = if (twoCol) minOf(248f, w * 0.38f) else w
        val left = OverviewColumn(x, heroW, y0)

        val modelCard = left.place(212f)
        draw.outlined(modelCard, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        draw.gradient(
            modelCard.inset(1f),
            intArrayOf(ColorUtil.withAlpha(UiTheme.accent, 0x14), ColorUtil.withAlpha(UiTheme.frame, 0xCC)),
            vertical = true,
            radius = UiTheme.cardRadius - 1f,
        )

        val sideSlot = ((heroW - 134f) / 2f).coerceIn(30f, 38f)
        val sideGap = 6f
        val sideColH = sideSlot * 4f + sideGap * 3f
        val sideTopY = modelCard.y + (modelCard.h - sideColH) / 2f
        val armorX = modelCard.x + 9f
        val equipX = modelCard.right - 9f - sideSlot
        for (i in 0 until 4) {
            val sy = sideTopY + i * (sideSlot + sideGap)
            ProfileDraw.itemSlot(draw, overlay, UiRect(armorX, sy, sideSlot, sideSlot), ctx.view.armorSlots[i], ctx.clip, emptyIcon = UiIcon.SHIELD)
            ProfileDraw.itemSlot(draw, overlay, UiRect(equipX, sy, sideSlot, sideSlot), ctx.view.equipmentSlots[i], ctx.clip, emptyIcon = UiIcon.SPARKLE)
        }

        val stageLeft = armorX + sideSlot + 5f
        val stageRight = equipX - 5f
        val stageW = (stageRight - stageLeft).coerceAtLeast(48f)
        val armorBtn = UiRect(stageRight - 22f, modelCard.y + 7f, 20f, 20f)
        val armorHover = draw.hovered(armorBtn)
        draw.outlined(
            armorBtn,
            if (ctx.showArmor) ColorUtil.withAlpha(UiTheme.accent, 0x28) else UiTheme.input,
            if (armorHover) UiTheme.edge else if (ctx.showArmor) ColorUtil.withAlpha(UiTheme.accent, 0x80) else UiTheme.outline,
            UiTheme.controlRadius,
        )
        draw.icon(if (ctx.showArmor) UiIcon.EYE else UiIcon.EYE_OFF, armorBtn.cx, armorBtn.cy, if (ctx.showArmor) UiTheme.accent else UiTheme.muted, 11f)
        if (armorHover) overlay.skijaTooltip = if (ctx.showArmor) "Hide armor on model" else "Show armor on model"
        ctx.registerHit(armorBtn, ctx.onToggleArmor)

        val stageCx = stageLeft + stageW / 2f
        val pedestalW = minOf(68f, stageW - 14f)
        val pedestal = UiRect(stageCx - pedestalW / 2f, modelCard.bottom - 21f, pedestalW, 8f)
        draw.fill(pedestal, ColorUtil.withAlpha(UiTheme.accent, 0x26), 4f)
        val avatarBox = UiRect(stageLeft, modelCard.y + 14f, stageW, modelCard.h - 28f)
        ctx.setAvatarBox(avatarBox)
        val heldItem = ctx.view.hotbarSlots.firstOrNull { !it.isEmpty } ?: ItemStack.EMPTY
        overlay.avatar(ctx.skin, ctx.view.armorSlots, heldItem, ctx.showArmor, avatarBox, ctx.clip, ctx.avatarYaw)

        val miningCardH = 122f
        drawOverviewCard(ctx, OverviewCard.ACTIVE_PET, left, 62f) { drawActivePetCard(ctx, it, ctx.view.activePet) }
        drawOverviewCard(ctx, OverviewCard.MINING, left, miningCardH) { drawMiningCard(ctx, it) }

        val right = if (twoCol) OverviewColumn(x + heroW + GAP, w - heroW - GAP, y0) else OverviewColumn(x, w, left.bottom + GAP)
        drawOverviewStats(ctx, right)
        drawOverviewCard(ctx, OverviewCard.HOTBAR, right, 74f) { drawHotbarCard(ctx, it) }
        val crimson = ctx.view.data.crimson
        drawOverviewCard(ctx, OverviewCard.CRIMSON, right, miningCardH, hasData = crimson != null) { box ->
            crimson?.let { drawCrimsonCard(ctx, box, it) }
        }

        return maxOf(left.bottom, right.bottom) - y0 + 8f
    }

    private class OverviewColumn(val x: Float, val w: Float, private val top: Float) {
        var bottom: Float = top
            private set

        fun place(h: Float): UiRect {
            val y = if (bottom > top) bottom + GAP else bottom
            return UiRect(x, y, w, h).also { bottom = it.bottom }
        }
    }

    private fun drawOverviewStats(ctx: ProfilePageContext, column: OverviewColumn) {
        val stats = OverviewStat.entries.filter { ctx.editingOverview || ctx.overview.shows(it) }
        if (stats.isEmpty()) return
        val cols = if (column.w >= 320f) 2 else 1
        val cardW = (column.w - (cols - 1) * GAP) / cols
        val cardH = 61f
        val rows = Math.ceilDiv(stats.size, cols)
        val grid = column.place(rows * cardH + (rows - 1) * GAP)
        stats.forEachIndexed { index, stat ->
            val card = UiRect(grid.x + index % cols * (cardW + GAP), grid.y + index / cols * (cardH + GAP), cardW, cardH)
            val shown = ctx.overview.shows(stat)
            if (shown) {
                val spec = overviewStat(ctx, stat)
                ProfileDraw.kpiCard(
                    ctx.draw, ctx.overlay, card, stat.label, spec.value, spec.subtitle, spec.icon, spec.tint, spec.valueColor, ctx.clip, spec.progress,
                    opensPage = !ctx.editingOverview && stat.destination != null,
                )
            } else {
                drawHiddenStat(ctx, card, stat.label)
            }
            when {
                ctx.editingOverview -> {
                    if (shown) drawShownMarker(ctx, card)
                    ctx.registerHit(card) { ctx.overview.toggle(stat) }
                }
                stat.destination != null -> ctx.registerHit(card) { ctx.onOpen(stat.destination) }
            }
        }
    }

    private fun overviewStat(ctx: ProfilePageContext, stat: OverviewStat): KpiSpec {
        val data = ctx.view.data
        val repo = ctx.repo
        val leveling = ctx.leveling
        return when (stat) {
            OverviewStat.NETWORTH -> {
                val liquid = listOfNotNull(
                    data.purse?.let { "Purse ${formatCoins(it)}" },
                    data.bank?.let { "Bank ${formatCoins(it)}" },
                ).joinToString(", ").ifEmpty { "Estimated value" }
                KpiSpec(formatCoins(ctx.view.networth.total), liquid, ProfileIcons.stat(StatIcon.NETWORTH, repo), ProfileColors.COIN_GOLD, ProfileColors.COIN_GOLD)
            }
            OverviewStat.SKILL_AVERAGE -> {
                val (value, subtitle) = if (leveling != null && data.skillXp != null) {
                    val levels = Skill.entries.filterNot { it.cosmetic }.map { skillProgress(it, data.skillXp[it] ?: 0.0, data, leveling) }
                    ProfileText.level(ProfileLeveling.average(levels)) to "${levels.count { it.maxed }}/${levels.size} maxed"
                } else if (data.skillXp == null) {
                    "Off" to "Skills API off"
                } else {
                    "..." to "Loading NEU repo"
                }
                KpiSpec(value, subtitle, ProfileIcons.stat(StatIcon.SKILL_AVERAGE, repo), ProfileColors.skill(Skill.COMBAT))
            }
            OverviewStat.CATACOMBS -> {
                val (value, subtitle) = if (data.dungeons != null && leveling != null) {
                    val cata = ProfileLeveling.catacombs(data.dungeons.catacombsXp, leveling)
                    val cls = data.dungeons.selectedClass?.label ?: "No class"
                    val sec = data.dungeons.secrets?.let { "${formatCoins(it.toDouble())} secrets" }
                    ProfileText.level(cata) to listOfNotNull(cls, sec).joinToString(", ")
                } else {
                    "-" to if (data.dungeons == null) "No dungeon data" else "Loading NEU repo"
                }
                KpiSpec(value, subtitle, ProfileIcons.stat(StatIcon.CATACOMBS, repo), dungeonTint(data))
            }
            OverviewStat.MAGICAL_POWER -> KpiSpec(
                ctx.view.magicalPower?.toString() ?: "-",
                data.selectedPower?.let { "Power: $it" } ?: "Accessory bag",
                ProfileIcons.stat(StatIcon.MAGICAL_POWER, repo),
                MAGIC_PINK,
            )
            OverviewStat.SLAYER_XP -> {
                val top = if (leveling != null) {
                    data.slayers.entries.maxByOrNull { it.value.xp }?.let { (slayer, stats) ->
                        "${slayer.label} ${ProfileLeveling.slayer(slayer, stats.xp, leveling).level}"
                    }
                } else null
                KpiSpec(
                    if (data.slayers.isNotEmpty()) formatCoins(data.slayers.values.sumOf { it.xp }) else "-",
                    top ?: if (data.slayers.isEmpty()) "No slayer data" else "${data.slayers.size} slayers",
                    ProfileIcons.stat(StatIcon.SLAYER_XP, repo),
                    ProfileColors.slayer(Slayer.SPIDER),
                )
            }
            OverviewStat.COLLECTIONS -> {
                val maxed = ctx.view.collections.sumOf { it.maxedCount }
                val total = ctx.view.collections.sumOf { it.collections.size }
                val icon = ProfileIcons.page(ProfilePage.COLLECTIONS, ctx.view, repo)
                if (total == 0) {
                    KpiSpec("-", "No collection data", icon, UiTheme.accent)
                } else {
                    val allMaxed = maxed == total
                    KpiSpec(
                        "$maxed / $total",
                        data.fairySouls?.let { "$it fairy souls" } ?: "Maxed",
                        icon,
                        if (allMaxed) ProfileColors.MAXED_GOLD else UiTheme.accent,
                        if (allMaxed) ProfileColors.MAXED_GOLD else UiTheme.text,
                        maxed.toDouble() / total,
                    )
                }
            }
            OverviewStat.FAIRY_SOULS -> KpiSpec(
                data.fairySouls?.toString() ?: "-",
                if (data.fairySouls != null) "Collected" else "No fairy soul data",
                ProfileIcons.stat(StatIcon.FAIRY_SOULS, repo),
                MAGIC_PINK,
            )
            OverviewStat.PURSE -> KpiSpec(
                data.purse?.let { formatCoins(it) } ?: "-",
                data.bank?.let { "Bank ${formatCoins(it)}" } ?: "No bank data",
                ProfileIcons.stat(StatIcon.PURSE, repo),
                ProfileColors.COIN_GOLD,
                ProfileColors.COIN_GOLD,
            )
            OverviewStat.PETS -> {
                val active = ctx.view.activePet
                KpiSpec(
                    ctx.view.petEntries.size.toString(),
                    active?.let { ProfileText.titleCase(it.stats.type) } ?: "None equipped",
                    ProfileIcons.stat(StatIcon.PETS, repo),
                    active?.let { ProfileColors.rarityOrDefault(it.stats.shownTier) } ?: UiTheme.accent,
                )
            }
            OverviewStat.HOTM -> {
                val hotm = leveling?.let { table -> data.hotmXp?.let { ProfileLeveling.hotm(it, table) } }
                KpiSpec(
                    hotm?.let { ProfileText.level(it) } ?: "-",
                    when {
                        data.powder != null -> "${formatCoins(data.powder.total.toDouble())} powder"
                        data.hotmXp == null -> "No mining data"
                        else -> "No powder data"
                    },
                    ProfileIcons.stat(StatIcon.HOTM, repo),
                    ProfileColors.MITHRIL,
                    progress = hotm?.progress,
                )
            }
            OverviewStat.SECRETS -> {
                val secrets = data.dungeons?.secrets
                val runs = data.dungeons?.floors.orEmpty().sumOf { it.completions }
                KpiSpec(
                    secrets?.let { formatCoins(it.toDouble()) } ?: "-",
                    when {
                        secrets == null -> "No dungeon data"
                        runs > 0 -> "${String.format(Locale.ROOT, "%.1f", secrets.toDouble() / runs)} per run"
                        else -> "No runs"
                    },
                    ProfileIcons.stat(StatIcon.SECRETS, repo),
                    dungeonTint(data),
                )
            }
            OverviewStat.KUUDRA -> KpiSpec(
                data.crimson?.totalKuudra?.toString() ?: "-",
                data.crimson?.let { "${it.kuudraCompletions[KuudraTier.INFERNAL] ?: 0} infernal" } ?: "No crimson data",
                ProfileIcons.stat(StatIcon.CRIMSON, repo),
                ProfileColors.CRIMSON,
            )
        }
    }

    private fun dungeonTint(data: ProfileData): Int = ProfileColors.dungeonClass(data.dungeons?.selectedClass ?: DungeonClass.MAGE)

    private fun drawOverviewCard(
        ctx: ProfilePageContext,
        card: OverviewCard,
        column: OverviewColumn,
        height: Float,
        hasData: Boolean = true,
        content: (UiRect) -> Unit,
    ) {
        val shown = ctx.overview.shows(card)
        if (!ctx.editingOverview) {
            if (!shown || !hasData) return
            val box = column.place(height)
            content(box)
            card.destination?.let { destination -> ctx.registerHit(box) { ctx.onOpen(destination) } }
            return
        }
        val box = if (shown && hasData) {
            column.place(height).also {
                content(it)
                drawShownMarker(ctx, it)
            }
        } else {
            column.place(30f).also { drawCollapsedCard(ctx, it, card.label, shown) }
        }
        ctx.registerHit(box) { ctx.overview.toggle(card) }
    }

    private fun hoveredInView(ctx: ProfilePageContext, box: UiRect): Boolean =
        ctx.draw.hovered(box) && ctx.clip.contains(ctx.draw.mouseX, ctx.draw.mouseY)

    private fun drawShownMarker(ctx: ProfilePageContext, box: UiRect) {
        val draw = ctx.draw
        draw.border(box, ColorUtil.withAlpha(UiTheme.accent, if (hoveredInView(ctx, box)) 0xE0 else 0x70), UiTheme.cardRadius)
        val chip = UiRect(box.right - 21f, box.y + 5f, 16f, 16f)
        draw.outlined(chip, UiTheme.frame, ColorUtil.withAlpha(UiTheme.accent, 0x80), 5f)
        draw.icon(UiIcon.EYE, chip.cx, chip.cy, UiTheme.accent, 9f)
    }

    private fun drawHiddenStat(ctx: ProfilePageContext, box: UiRect, label: String) {
        val draw = ctx.draw
        draw.outlined(box, UiTheme.input, if (hoveredInView(ctx, box)) UiTheme.edge else UiTheme.divider, UiTheme.cardRadius)
        val badge = UiRect(box.x + 10f, box.cy - 15f, 30f, 30f)
        draw.outlined(badge, UiTheme.raised, UiTheme.divider, 6f)
        draw.icon(UiIcon.EYE_OFF, badge.cx, badge.cy, UiTheme.muted, 13f)
        val textX = badge.right + 9f
        val textW = (box.right - textX - 9f).coerceAtLeast(0f)
        draw.text(label, textX, box.cy - 7f, UiTheme.secondary, 12f, maxWidth = textW, strong = true)
        draw.text("Hidden", textX, box.cy + 9f, UiTheme.muted, 10.5f, maxWidth = textW)
    }

    private fun drawCollapsedCard(ctx: ProfilePageContext, box: UiRect, label: String, shown: Boolean) {
        val draw = ctx.draw
        val hovered = hoveredInView(ctx, box)
        val border = when {
            shown -> ColorUtil.withAlpha(UiTheme.accent, if (hovered) 0xE0 else 0x70)
            hovered -> UiTheme.edge
            else -> UiTheme.divider
        }
        draw.outlined(box, UiTheme.input, border, UiTheme.cardRadius)
        draw.icon(if (shown) UiIcon.EYE else UiIcon.EYE_OFF, box.x + 17f, box.cy, if (shown) UiTheme.accent else UiTheme.muted, 11f)
        val noteLeft = draw.textRight(if (shown) "No data" else "Hidden", box.right - 11f, box.cy, UiTheme.muted, 10.5f)
        draw.text(label, box.x + 31f, box.cy, UiTheme.secondary, 12f, maxWidth = (noteLeft - box.x - 39f).coerceAtLeast(0f), strong = true)
    }

    private fun drawHotbarCard(ctx: ProfilePageContext, box: UiRect) {
        val draw = ctx.draw
        val hovered = !ctx.editingOverview && hoveredInView(ctx, box)
        draw.outlined(box, UiTheme.raised, if (hovered) UiTheme.edge else UiTheme.divider, UiTheme.cardRadius)
        draw.text("Hotbar", box.x + 11f, box.y + 14f, UiTheme.secondary, 11.5f, maxWidth = 120f, strong = true)
        val slotGap = 4f
        val slotSize = ((box.w - 22f - 8 * slotGap) / 9f).coerceIn(24f, 38f)
        val rowW = slotSize * 9f + 8 * slotGap
        val startX = box.x + (box.w - rowW) / 2f
        for (i in 0 until 9) {
            val slot = UiRect(startX + i * (slotSize + slotGap), box.y + 26f, slotSize, slotSize)
            ProfileDraw.itemSlot(draw, ctx.overlay, slot, ctx.view.hotbarSlots[i], ctx.clip, emptyLabel = "${i + 1}")
        }
    }

    private fun drawActivePetCard(ctx: ProfilePageContext, box: UiRect, active: PetEntry?) {
        val draw = ctx.draw
        val overlay = ctx.overlay
        if (active == null) {
            draw.outlined(box, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
            val iconBox = UiRect(box.x + 11f, box.cy - 17f, 34f, 34f)
            ProfileDraw.iconBadge(draw, overlay, iconBox, ProfileIcons.stat(StatIcon.PETS, ctx.repo), UiTheme.muted, ctx.clip, iconSize = 18f)
            draw.text("Active Pet", iconBox.right + 10f, box.y + 22f, UiTheme.muted, 11f, maxWidth = box.right - iconBox.right - 18f)
            draw.text("None equipped", iconBox.right + 10f, box.y + 40f, UiTheme.secondary, 13f, maxWidth = box.right - iconBox.right - 18f)
            return
        }
        val rarityColor = ProfileColors.rarityOrDefault(active.stats.shownTier)
        val hovered = draw.hovered(box) && ctx.clip.contains(draw.mouseX, draw.mouseY)
        draw.outlined(box, if (hovered) UiTheme.hover else UiTheme.raised, if (hovered) ColorUtil.withAlpha(rarityColor, 0xCC) else UiTheme.divider, UiTheme.cardRadius)
        val slot = UiRect(box.x + 11f, box.cy - 19f, 38f, 38f)
        ProfileDraw.itemSlot(draw, overlay, slot, active.stack, ctx.clip, decorations = false)
        val tx = slot.right + 10f
        val tw = (box.right - tx - 10f).coerceAtLeast(0f)
        val lvlText = active.level?.let { "Lvl ${it.level}" } ?: ProfileText.titleCase(active.stats.shownTier)
        draw.text(ProfileText.titleCase(active.stats.type), tx, box.y + 18f, rarityColor, 13f, maxWidth = tw, strong = true)
        val held = active.stats.heldItem?.let { ProfileText.titleCase(it.removePrefix("PET_ITEM_")) }
        draw.text(listOfNotNull(lvlText, held).joinToString(", "), tx, box.y + 34f, UiTheme.muted, 11f, maxWidth = tw)
        active.level?.let { lvl ->
            ProfileDraw.progressBar(draw, UiRect(tx, box.bottom - 13f, tw, 4f), lvl.progress, rarityColor, lvl.maxed)
        }
        if (hovered) overlay.hoveredItem = active.stack
    }

    private fun drawMiningCard(ctx: ProfilePageContext, box: UiRect) {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val data = ctx.view.data
        val hotm = ctx.leveling?.let { lvl -> data.hotmXp?.let { ProfileLeveling.hotm(it, lvl) } }
        draw.outlined(box, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val badge = UiRect(box.x + 11f, box.y + 11f, 28f, 28f)
        ProfileDraw.iconBadge(draw, overlay, badge, ProfileIcons.stat(StatIcon.HOTM, ctx.repo), ProfileColors.MITHRIL, ctx.clip, iconSize = 17f)
        draw.text("Mining & HOTM", badge.right + 9f, badge.cy - 5f, UiTheme.text, 13f, maxWidth = box.right - badge.right - 20f, strong = true)
        val hotmLabel = hotm?.let { "HOTM ${ProfileText.level(it)}" } ?: data.hotmXp?.let { "${formatCoins(it)} XP" } ?: "No mining data"
        draw.text(hotmLabel, badge.right + 9f, badge.cy + 9f, ProfileColors.MITHRIL, 11f, maxWidth = box.right - badge.right - 20f)
        if (hotm != null) {
            ProfileDraw.progressBar(draw, UiRect(box.x + 11f, box.y + 46f, box.w - 22f, 4f), hotm.progress, ProfileColors.MITHRIL, hotm.maxed)
        }
        val powder = data.powder
        val rowY = box.y + 62f
        if (powder != null) {
            drawPowderRow(draw, box.x + 11f, box.right - 11f, rowY, "Mithril", powder.mithril, ProfileColors.MITHRIL)
            drawPowderRow(draw, box.x + 11f, box.right - 11f, rowY + 17f, "Gemstone", powder.gemstone, ProfileColors.GEMSTONE)
            drawPowderRow(draw, box.x + 11f, box.right - 11f, rowY + 34f, "Glacite", powder.glacite, ProfileColors.GLACITE)
        } else {
            draw.text("No powder data", box.x + 11f, rowY + 12f, UiTheme.muted, 11f, maxWidth = box.w - 22f)
        }
    }

    private fun drawPowderRow(draw: UiDraw, x: Float, right: Float, cy: Float, label: String, amount: Long, color: Int) {
        draw.circle(x + 4f, cy, 3f, color)
        draw.text(label, x + 12f, cy, UiTheme.secondary, 11f, maxWidth = (right - x) * 0.5f)
        draw.textRight(formatCoins(amount.toDouble()), right, cy, UiTheme.text, 11f, mono = true)
    }

    private fun drawCrimsonCard(ctx: ProfilePageContext, box: UiRect, crimson: CrimsonStats) {
        val draw = ctx.draw
        val overlay = ctx.overlay
        draw.outlined(box, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val badge = UiRect(box.x + 11f, box.y + 11f, 28f, 28f)
        ProfileDraw.iconBadge(draw, overlay, badge, ProfileIcons.stat(StatIcon.CRIMSON, ctx.repo), ProfileColors.CRIMSON, ctx.clip, iconSize = 17f)
        draw.text("Crimson Isle", badge.right + 9f, badge.cy - 5f, UiTheme.text, 13f, maxWidth = box.right - badge.right - 20f, strong = true)
        val factionText = buildList {
            crimson.faction?.let { add(it) }
            crimson.mageReputation?.let { add("Mage ${formatCoins(it.toDouble())}") }
            crimson.barbarianReputation?.let { add("Barb ${formatCoins(it.toDouble())}") }
        }.joinToString(", ").ifEmpty { "Kuudra" }
        draw.text(factionText, badge.right + 9f, badge.cy + 9f, ProfileColors.CRIMSON, 11f, maxWidth = box.right - badge.right - 20f)

        draw.text("Kuudra Completions", box.x + 11f, box.y + 56f, UiTheme.muted, 11f, maxWidth = box.w - 22f)
        val chipW = (box.w - 22f - 4 * 5f) / 5f
        val chipY = box.y + 68f
        val chipH = 40f
        KuudraTier.entries.forEachIndexed { index, tier ->
            val count = crimson.kuudraCompletions[tier] ?: 0
            val chip = UiRect(box.x + 11f + index * (chipW + 5f), chipY, chipW, chipH)
            draw.outlined(chip, UiTheme.input, if (count > 0) ColorUtil.withAlpha(ProfileColors.CRIMSON, 0x60) else UiTheme.divider, UiTheme.controlRadius)
            draw.centered(tier.label.take(3), UiRect(chip.x, chip.y + 4f, chip.w, 14f), UiTheme.muted, 10f)
            draw.centered(count.toString(), UiRect(chip.x, chip.y + 19f, chip.w, 16f), if (count > 0) UiTheme.text else UiTheme.muted, 11f, mono = true, strong = count > 0)
        }
    }

    fun drawSkills(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val data = ctx.view.data
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        val xpMap = data.skillXp ?: return drawEmptyState(draw, ctx.content, "Skills API off", "this player has skills api disabled")
        val leveling = ctx.leveling ?: return drawEmptyState(draw, ctx.content, "Loading leveling tables", "levels need the neu repo, still loading")

        val progressMap = Skill.entries.associateWith { skillProgress(it, xpMap[it] ?: 0.0, data, leveling) }
        val nonCosmetic = Skill.entries.filterNot { it.cosmetic }.map { progressMap.getValue(it) }
        val avg = ProfileLeveling.average(nonCosmetic)
        val totalXp = nonCosmetic.sumOf { it.xp }
        val maxedCount = nonCosmetic.count { it.maxed }

        val strip = UiRect(x, y, w, 46f)
        draw.outlined(strip, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val quarter = w / 4f
        drawSummaryStat(draw, UiRect(strip.x, strip.y, quarter, strip.h), "Average Without Cosmetic", ProfileText.level(avg), UiTheme.text)
        draw.rule(strip.x + quarter, strip.y + 10f, strip.bottom - 10f)
        drawSummaryStat(draw, UiRect(strip.x + quarter, strip.y, quarter, strip.h), "Average With Cosmetic", ProfileText.level(ProfileLeveling.average(progressMap.values)), UiTheme.text)
        draw.rule(strip.x + quarter * 2f, strip.y + 10f, strip.bottom - 10f)
        drawSummaryStat(draw, UiRect(strip.x + quarter * 2f, strip.y, quarter, strip.h), "Total Skill XP", formatCoins(totalXp), UiTheme.text)
        draw.rule(strip.x + quarter * 3f, strip.y + 10f, strip.bottom - 10f)
        drawSummaryStat(draw, UiRect(strip.x + quarter * 3f, strip.y, quarter, strip.h), "Maxed Skills", "$maxedCount / ${nonCosmetic.size}", if (maxedCount == nonCosmetic.size) ProfileColors.MAXED_GOLD else UiTheme.text)
        y += strip.h + GAP

        val cols = if (w >= 460f) 2 else 1
        val cardW = (w - (cols - 1) * GAP) / cols
        val cardH = 70f
        Skill.entries.forEachIndexed { index, skill ->
            val col = index % cols
            val row = index / cols
            val card = UiRect(x + col * (cardW + GAP), y + row * (cardH + GAP), cardW, cardH)
            val progress = progressMap.getValue(skill)
            val color = ProfileColors.skill(skill)
            val hovered = draw.hovered(card) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                card,
                if (hovered) UiTheme.hover else UiTheme.raised,
                if (progress.maxed) ColorUtil.withAlpha(ProfileColors.MAXED_GOLD, if (hovered) 0xCC else 0x60) else if (hovered) UiTheme.edge else UiTheme.divider,
                UiTheme.cardRadius,
            )
            val badge = UiRect(card.x + 11f, card.cy - 19f, 38f, 38f)
            ProfileDraw.iconBadge(draw, overlay, badge, ProfileIcons.skill(skill, ctx.repo), if (progress.maxed) ProfileColors.MAXED_GOLD else color, ctx.clip, iconSize = 20f)
            val tx = badge.right + 11f
            val rightX = card.right - 12f
            val xpText = formatCoins(progress.xp)
            val xpLeft = draw.textRight(xpText, rightX, card.y + 20f, UiTheme.text, 12f, mono = true)
            val nameW = (xpLeft - tx - 8f).coerceAtLeast(0f)
            draw.text(skill.label, tx, card.y + 20f, UiTheme.text, 13f, maxWidth = nameW, strong = true)
            val nameEnd = tx + minOf(SkijaFonts.measureWidth(skill.label, 13f, strong = true), nameW) + 8f
            val levelColor = if (progress.maxed) ProfileColors.MAXED_GOLD else color
            val pillBox = ProfileDraw.pill(draw, nameEnd, card.y + 20f, "${progress.level}/${progress.maxLevel}", levelColor, size = 10f, mono = true, strong = true)
            if (skill.cosmetic && pillBox.right + 52f < xpLeft) {
                ProfileDraw.pill(draw, pillBox.right + 5f, card.y + 20f, "Cosmetic", UiTheme.muted, bgAlpha = 0x20, borderAlpha = 0x40, size = 9.5f)
            }
            val subRight = when {
                progress.maxed -> "Maxed"
                progress.capped -> "Capped at ${progress.cap}"
                else -> "${ProfileText.percent(progress.progress)}, ${formatCoins(progress.xpToNext ?: 0.0)} to next"
            }
            draw.text(subRight, tx, card.y + 38f, if (progress.maxed) ProfileColors.MAXED_GOLD else UiTheme.muted, 11f, maxWidth = rightX - tx)
            ProfileDraw.progressBar(draw, UiRect(tx, card.bottom - 15f, rightX - tx, 5.5f), progress.progress, color, progress.maxed)
            if (hovered) {
                overlay.skijaTooltip = when {
                    progress.maxed -> "${skill.label} ${progress.level}, maxed, ${formatCoins(progress.xp)} total XP"
                    progress.capped -> "${skill.label} capped at ${progress.cap} of ${progress.maxLevel}, ${formatCoins(progress.xp)} XP"
                    else -> "${skill.label} ${ProfileText.level(progress)}, ${formatCoins(progress.xp)} XP, ${formatCoins(progress.xpToNext ?: 0.0)} to lvl ${progress.level + 1}"
                }
            }
        }
        y += Math.ceilDiv(Skill.entries.size, cols) * (cardH + GAP)
        return y - startY
    }

    fun drawSlayers(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val data = ctx.view.data
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        if (data.slayers.isEmpty()) return drawEmptyState(draw, ctx.content, "No slayer data", "no slayer bosses recorded on this profile")
        val leveling = ctx.leveling
        val totalXp = data.slayers.values.sumOf { it.xp }
        val totalKills = data.slayers.values.sumOf { it.kills.sum() }
        val maxedCount = if (leveling != null) data.slayers.count { (s, st) -> ProfileLeveling.slayer(s, st.xp, leveling).maxed } else 0

        val strip = UiRect(x, y, w, 46f)
        draw.outlined(strip, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val third = w / 3f
        drawSummaryStat(draw, UiRect(strip.x, strip.y, third, strip.h), "Total Slayer XP", formatCoins(totalXp), UiTheme.text)
        draw.rule(strip.x + third, strip.y + 10f, strip.bottom - 10f)
        drawSummaryStat(draw, UiRect(strip.x + third, strip.y, third, strip.h), "Bosses Slain", formatCoins(totalKills.toDouble()), UiTheme.text)
        draw.rule(strip.x + third * 2f, strip.y + 10f, strip.bottom - 10f)
        drawSummaryStat(draw, UiRect(strip.x + third * 2f, strip.y, third, strip.h), "Maxed Slayers", "$maxedCount / ${Slayer.entries.size}", if (maxedCount == Slayer.entries.size) ProfileColors.MAXED_GOLD else UiTheme.text)
        y += strip.h + GAP

        val entries = Slayer.entries.mapNotNull { slayer -> data.slayers[slayer]?.let { slayer to it } }
        val cols = if (w >= 480f) 2 else 1
        val cardW = (w - (cols - 1) * GAP) / cols
        val cardH = 118f
        entries.forEachIndexed { index, (slayer, stats) ->
            val col = index % cols
            val row = index / cols
            val card = UiRect(x + col * (cardW + GAP), y + row * (cardH + GAP), cardW, cardH)
            val color = ProfileColors.slayer(slayer)
            val level = leveling?.let { ProfileLeveling.slayer(slayer, stats.xp, it) }
            val maxed = level?.maxed == true
            val hovered = draw.hovered(card) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                card,
                if (hovered) UiTheme.hover else UiTheme.raised,
                if (maxed) ColorUtil.withAlpha(ProfileColors.MAXED_GOLD, if (hovered) 0xCC else 0x55) else if (hovered) UiTheme.edge else UiTheme.divider,
                UiTheme.cardRadius,
            )
            val badge = UiRect(card.x + 11f, card.y + 12f, 36f, 36f)
            ProfileDraw.iconBadge(draw, overlay, badge, ProfileIcons.slayer(slayer, ctx.repo), color, ctx.clip, iconSize = 20f)
            val tx = badge.right + 10f
            val rightX = card.right - 12f
            val xpLeft = draw.textRight("${formatCoins(stats.xp)} XP", rightX, card.y + 22f, UiTheme.text, 12f, mono = true)
            draw.text(slayer.label, tx, card.y + 22f, UiTheme.text, 14f, maxWidth = (xpLeft - tx - 6f).coerceAtLeast(0f), strong = true)
            if (level != null) {
                val lvlX = tx + SkijaFonts.measureWidth(slayer.label, 14f, strong = true) + 8f
                if (lvlX + 44f < xpLeft) {
                    ProfileDraw.pill(draw, lvlX, card.y + 22f, "Lvl ${level.level}", if (maxed) ProfileColors.MAXED_GOLD else color, size = 10f, mono = true, strong = true)
                }
                val sub = if (maxed) "Maxed" else "${ProfileText.percent(level.progress)}, ${formatCoins(level.xpToNext ?: 0.0)} to lvl ${level.level + 1}"
                draw.text(sub, tx, card.y + 39f, if (maxed) ProfileColors.MAXED_GOLD else UiTheme.muted, 11f, maxWidth = rightX - tx)
                ProfileDraw.progressBar(draw, UiRect(card.x + 11f, card.y + 55f, card.w - 22f, 5f), level.progress, color, maxed)
            }
            val chipCount = stats.kills.size.coerceAtLeast(1)
            val chipGap = 5f
            val chipW = (card.w - 22f - (chipCount - 1) * chipGap) / chipCount
            val chipY = card.y + 68f
            stats.kills.forEachIndexed { tier, kills ->
                val chip = UiRect(card.x + 11f + tier * (chipW + chipGap), chipY, chipW, 38f)
                draw.outlined(chip, UiTheme.input, if (kills > 0) ColorUtil.withAlpha(color, 0x48) else UiTheme.divider, 5f)
                draw.centered("T${tier + 1}", UiRect(chip.x, chip.y + 4f, chip.w, 13f), UiTheme.muted, 9.5f)
                val exact = formatInteger(kills)
                val fits = SkijaFonts.measureWidth(exact, 11f, mono = true, strong = kills > 0) <= chip.w - 8f
                draw.centered(
                    if (fits) exact else formatCoins(kills.toDouble()),
                    UiRect(chip.x, chip.y + 18f, chip.w, 16f),
                    if (kills > 0) UiTheme.text else UiTheme.muted, 11f, mono = true, strong = kills > 0,
                )
            }
        }
        y += Math.ceilDiv(entries.size, cols) * (cardH + GAP)
        return y - startY
    }

    fun drawDungeons(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val dungeons = ctx.view.data.dungeons ?: return drawEmptyState(draw, ctx.content, "No dungeon data", "no catacombs stats recorded on this profile")
        val leveling = ctx.leveling
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        val totalRuns = dungeons.floors.sumOf { it.completions }
        val secretsPerRun = if (totalRuns > 0 && dungeons.secrets != null) dungeons.secrets.toDouble() / totalRuns else null
        val cataProgress = leveling?.let { ProfileLeveling.catacombs(dungeons.catacombsXp, it) }

        val hero = UiRect(x, y, w, 72f)
        draw.outlined(hero, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val cataBadge = UiRect(hero.x + 12f, hero.cy - 21f, 42f, 42f)
        val cataColor = if (cataProgress?.maxed == true) ProfileColors.MAXED_GOLD else ProfileColors.dungeonClass(dungeons.selectedClass ?: DungeonClass.MAGE)
        ProfileDraw.iconBadge(draw, overlay, cataBadge, ProfileIcons.catacombs(ctx.repo), cataColor, ctx.clip, iconSize = 22f)
        val tx = cataBadge.right + 12f
        val cataTitle = cataProgress?.let { "Catacombs ${ProfileText.level(it)}" } ?: "Catacombs ${formatCoins(dungeons.catacombsXp)} XP"
        draw.text(cataTitle, tx, hero.y + 21f, UiTheme.text, 16f, maxWidth = 260f, strong = true)
        val rightMetrics = buildList {
            dungeons.secrets?.let { add("${formatCoins(it.toDouble())} secrets") }
            secretsPerRun?.let { add("${String.format(Locale.ROOT, "%.1f", it)}/run") }
            if (totalRuns > 0) add("$totalRuns runs")
        }.joinToString(", ")
        if (rightMetrics.isNotEmpty()) draw.textRight(rightMetrics, hero.right - 14f, hero.y + 21f, UiTheme.secondary, 12f, mono = true)
        val powerLeft = ctx.view.magicalPower?.let { power ->
            draw.textRight("${formatInteger(power)} magical power", hero.right - 14f, hero.y + 39f, MAGIC_PINK, 11f)
        } ?: (hero.right - 14f)
        if (cataProgress != null) {
            val detail = if (cataProgress.maxed) "Level ${ProfileText.level(ProfileLeveling.catacombsOverflow(cataProgress.xp, leveling))} with overflow, ${formatCoins(cataProgress.xp)} total XP" else "${formatCoins(cataProgress.xp)} XP, ${formatCoins(cataProgress.xpToNext ?: 0.0)} to next"
            draw.text(detail, tx, hero.y + 39f, UiTheme.muted, 11f, maxWidth = (powerLeft - tx - 10f).coerceAtLeast(0f))
            ProfileDraw.progressBar(draw, UiRect(tx, hero.bottom - 16f, hero.right - tx - 14f, 5.5f), cataProgress.progress, cataColor, cataProgress.maxed)
        }
        y += hero.h + GAP + 4f

        if (leveling != null) {
            val classLevels = DungeonClass.entries.associateWith { ProfileLeveling.catacombs(dungeons.classXp[it] ?: 0.0, leveling) }
            val classAvg = ProfileLeveling.average(classLevels.values)
            ProfileDraw.sectionHeader(draw, x, x + w, y, "Classes", "Class average ${ProfileText.level(classAvg)}")
            y += 18f
            val classGap = 8f
            val classW = (w - 4 * classGap) / 5f
            val classH = 74f
            DungeonClass.entries.forEachIndexed { index, cls ->
                val level = classLevels.getValue(cls)
                val selected = cls == dungeons.selectedClass
                val color = ProfileColors.dungeonClass(cls)
                val card = UiRect(x + index * (classW + classGap), y, classW, classH)
                val hovered = draw.hovered(card) && ctx.clip.contains(draw.mouseX, draw.mouseY)
                draw.outlined(
                    card,
                    if (selected) ColorUtil.withAlpha(color, 0x20) else if (hovered) UiTheme.hover else UiTheme.raised,
                    if (selected) color else if (hovered) UiTheme.edge else UiTheme.divider,
                    UiTheme.cardRadius,
                )
                val iconBox = UiRect(card.x + 9f, card.y + 10f, 26f, 26f)
                ProfileDraw.iconBadge(draw, overlay, iconBox, ProfileIcons.dungeonClass(cls), color, ctx.clip, iconSize = 15f, radius = 5f)
                draw.text(cls.label, iconBox.right + 7f, iconBox.cy - 4f, if (selected) UiTheme.text else UiTheme.secondary, 11.5f, maxWidth = card.right - iconBox.right - 22f, strong = selected)
                draw.text(ProfileText.level(level), iconBox.right + 7f, iconBox.cy + 9f, if (level.maxed) ProfileColors.MAXED_GOLD else color, 12f, mono = true, strong = true)
                if (selected) draw.icon(UiIcon.STAR, card.right - 13f, card.y + 14f, color, 11f)
                ProfileDraw.progressBar(draw, UiRect(card.x + 9f, card.bottom - 14f, card.w - 18f, 4.5f), level.progress, color, level.maxed)
                if (hovered) {
                    val shown = if (level.maxed) "${ProfileText.level(ProfileLeveling.catacombsOverflow(level.xp, leveling))} with overflow" else ProfileText.level(level)
                    overlay.skijaTooltip = "${cls.label} $shown, ${formatCoins(level.xp)} XP"
                }
            }
            y += classH + GAP + 6f
        }

        val normalFloors = dungeons.floors.filterNot { it.master }
        val masterFloors = dungeons.floors.filter { it.master }
        val shownFloors = when (ctx.dungeonFilter) {
            DungeonFloorFilter.ALL -> dungeons.floors
            DungeonFloorFilter.NORMAL -> normalFloors
            DungeonFloorFilter.MASTER -> masterFloors
        }
        var filterX = x
        for (filter in DungeonFloorFilter.entries) {
            val count = when (filter) {
                DungeonFloorFilter.ALL -> dungeons.floors.size
                DungeonFloorFilter.NORMAL -> normalFloors.size
                DungeonFloorFilter.MASTER -> masterFloors.size
            }
            val label = "${filter.label} ($count)"
            val btnW = SkijaFonts.measureWidth(label, 12f) + 20f
            val btn = UiRect(filterX, y, btnW, 26f)
            val active = filter == ctx.dungeonFilter
            val hovered = draw.hovered(btn) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                btn,
                if (active) UiTheme.accent(0x28) else if (hovered) UiTheme.hover else UiTheme.raised,
                if (active) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.divider,
                UiTheme.controlRadius,
            )
            draw.centered(label, btn, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary, 12f, strong = active)
            ctx.registerHit(btn) { ctx.onDungeonFilter(filter) }
            filterX += btnW + 6f
        }
        y += 34f

        if (shownFloors.isEmpty()) {
            draw.text("No floor records", x, y + 10f, UiTheme.muted, 12f)
            return y + 26f - startY
        }

        val headerH = 26f
        val rowH = 30f
        val tableH = headerH + shownFloors.size * rowH + 6f
        val table = UiRect(x, y, w, tableH)
        draw.outlined(table, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val colFloor = table.x + 12f
        val colRuns = table.x + w * 0.34f
        val colFast = table.x + w * 0.50f
        val colS = table.x + w * 0.68f
        val colSPlus = table.x + w * 0.85f
        val headerCy = table.y + headerH / 2f
        draw.text("Floor", colFloor, headerCy, UiTheme.muted, 11f, strong = true)
        draw.text("Runs", colRuns, headerCy, UiTheme.muted, 11f, strong = true)
        draw.text("Fastest", colFast, headerCy, UiTheme.muted, 11f, strong = true)
        draw.text("S", colS, headerCy, UiTheme.muted, 11f, strong = true)
        draw.text("S+", colSPlus, headerCy, ProfileColors.MAXED_GOLD, 11f, strong = true)
        draw.divider(table.x + 8f, table.right - 8f, table.y + headerH, UiTheme.divider)

        shownFloors.forEachIndexed { index, floor ->
            val ry = table.y + headerH + 3f + index * rowH
            val rowBox = UiRect(table.x + 4f, ry, table.w - 8f, rowH)
            if (index % 2 == 1) draw.fill(rowBox, ColorUtil.withAlpha(UiTheme.frame, 0x60), 4f)
            val iconBox = UiRect(colFloor, ry + (rowH - 20f) / 2f, 20f, 20f)
            overlay.item(ProfileIcons.floor(floor, ctx.repo), iconBox, iconSize = 15f, clip = ctx.clip)
            val labelColor = if (floor.master) 0xFFF27D72.toInt() else UiTheme.text
            draw.text(floor.label, iconBox.right + 8f, rowBox.cy, labelColor, 12.5f, strong = true)
            draw.text(floor.completions.toString(), colRuns, rowBox.cy, UiTheme.text, 12f, mono = true)
            draw.text(time(floor.fastestMs), colFast, rowBox.cy, UiTheme.secondary, 12f, mono = true)
            draw.text(time(floor.fastestSMs), colS, rowBox.cy, UiTheme.secondary, 12f, mono = true)
            draw.text(time(floor.fastestSPlusMs), colSPlus, rowBox.cy, if (floor.fastestSPlusMs != null) ProfileColors.MAXED_GOLD else UiTheme.muted, 12f, mono = true)
        }
        y += tableH + 8f
        return y - startY
    }

    fun drawCollections(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        if (ctx.view.data.collections == null) return drawEmptyState(draw, ctx.content, "Collections API off", "this player has collections api disabled")
        if (ctx.view.collections.isEmpty()) return drawEmptyState(draw, ctx.content, "Collections unavailable", "collection tier definitions have not loaded yet")

        val categories = ctx.view.collections
        val selectedName = ctx.collectionCategory?.takeIf { name -> categories.any { it.name == name } }
        var pillX = x
        var pillY = y
        val pillH = 28f
        val allMaxed = categories.sumOf { it.maxedCount }
        val allTotal = categories.sumOf { it.collections.size }

        fun drawFilterPill(name: String?, label: String, count: String, icon: ItemStack) {
            val active = name == selectedName
            val textW = SkijaFonts.measureWidth(label, 12f, strong = active) + SkijaFonts.measureWidth(count, 10.5f)
            val pillW = 28f + textW + 18f
            if (pillX > x && pillX + pillW > x + w) {
                pillX = x
                pillY += pillH + 6f
            }
            val box = UiRect(pillX, pillY, pillW, pillH)
            val hovered = draw.hovered(box) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                box,
                if (active) UiTheme.accent(0x28) else if (hovered) UiTheme.hover else UiTheme.raised,
                if (active) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.divider,
                UiTheme.controlRadius,
            )
            overlay.item(icon, UiRect(box.x + 6f, box.cy - 8f, 16f, 16f), iconSize = 14f, clip = ctx.clip)
            draw.text(label, box.x + 26f, box.cy, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary, 12f, strong = active)
            draw.textRight(count, box.right - 8f, box.cy, UiTheme.muted, 10.5f, mono = true)
            ctx.registerHit(box) { ctx.onCollectionCategory(name) }
            pillX += pillW + 6f
        }

        drawFilterPill(null, "All", "$allMaxed/$allTotal", ProfileIcons.page(ProfilePage.COLLECTIONS, ctx.view, ctx.repo))
        for (cat in categories) {
            drawFilterPill(cat.name, cat.name, "${cat.maxedCount}/${cat.collections.size}", ProfileIcons.collectionCategory(cat.name))
        }
        y = pillY + pillH + GAP

        val shownCategories = if (selectedName == null) categories else categories.filter { it.name == selectedName }
        val shownMaxed = shownCategories.sumOf { it.maxedCount }
        val shownTotal = shownCategories.sumOf { it.collections.size }
        val progressCard = UiRect(x, y, w, 36f)
        draw.outlined(progressCard, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val pct = if (shownTotal > 0) shownMaxed.toDouble() / shownTotal else 0.0
        draw.text("${selectedName ?: "All Collections"}", progressCard.x + 12f, progressCard.y + 13f, UiTheme.text, 12f, strong = true)
        draw.textRight("$shownMaxed / $shownTotal maxed", progressCard.right - 12f, progressCard.y + 13f, if (shownMaxed == shownTotal && shownTotal > 0) ProfileColors.MAXED_GOLD else UiTheme.secondary, 11.5f, mono = true)
        ProfileDraw.progressBar(draw, UiRect(progressCard.x + 12f, progressCard.bottom - 11f, progressCard.w - 24f, 4.5f), pct, UiTheme.accent, shownMaxed == shownTotal && shownTotal > 0)
        y += progressCard.h + GAP

        val cols = when {
            w >= 580f -> 3
            w >= 360f -> 2
            else -> 1
        }
        val cardW = (w - (cols - 1) * 8f) / cols
        val cardH = 54f
        for (category in shownCategories) {
            if (selectedName == null) {
                ProfileDraw.sectionHeader(draw, x, x + w, y + 2f, category.name, "${category.maxedCount}/${category.collections.size} maxed")
                y += 18f
            }
            category.collections.forEachIndexed { index, entry ->
                val col = index % cols
                val row = index / cols
                val card = UiRect(x + col * (cardW + 8f), y + row * (cardH + 8f), cardW, cardH)
                val hovered = draw.hovered(card) && ctx.clip.contains(draw.mouseX, draw.mouseY)
                draw.outlined(
                    card,
                    if (hovered) UiTheme.hover else UiTheme.raised,
                    if (entry.maxed) ColorUtil.withAlpha(ProfileColors.MAXED_GOLD, if (hovered) 0xCC else 0x55) else if (hovered) UiTheme.edge else UiTheme.divider,
                    UiTheme.cardRadius,
                )
                val iconBox = UiRect(card.x + 9f, card.cy - 16f, 32f, 32f)
                val tint = if (entry.maxed) ProfileColors.MAXED_GOLD else if (entry.amount > 0) UiTheme.accent else UiTheme.muted
                ProfileDraw.iconBadge(draw, overlay, iconBox, ProfileIcons.collectionItem(entry.definition.id, ctx.repo), tint, ctx.clip, iconSize = 18f, radius = 6f)
                val tx = iconBox.right + 9f
                val rightX = card.right - 9f
                val tierText = "${entry.tier}/${entry.maxTier}"
                val tierLeft = draw.textRight(tierText, rightX, card.y + 17f, if (entry.maxed) ProfileColors.MAXED_GOLD else if (entry.tier > 0) UiTheme.secondary else UiTheme.muted, 11f, mono = true)
                draw.text(entry.definition.name, tx, card.y + 17f, if (entry.amount > 0) UiTheme.text else UiTheme.muted, 12f, maxWidth = (tierLeft - tx - 6f).coerceAtLeast(0f), strong = entry.maxed)
                val amountText = (if (entry.atLeast) "At least " else "") + formatCoins(entry.amount.toDouble())
                draw.text(amountText, tx, card.y + 33f, UiTheme.muted, 11f, maxWidth = rightX - tx, mono = true)
                val nextThreshold = entry.definition.tierAmounts.getOrNull(entry.tier)
                val barProgress = when {
                    entry.maxed -> 1.0
                    nextThreshold != null && nextThreshold > 0 -> (entry.amount.toDouble() / nextThreshold).coerceIn(0.0, 1.0)
                    else -> 0.0
                }
                ProfileDraw.progressBar(draw, UiRect(tx, card.bottom - 10f, rightX - tx, 3.5f), barProgress, UiTheme.accent, entry.maxed)
                if (hovered) {
                    val nextInfo = if (entry.maxed) "maxed" else nextThreshold?.let { "next tier at ${formatCoins(it.toDouble())}" } ?: ""
                    overlay.skijaTooltip = "${entry.definition.name}, tier ${entry.tier}/${entry.maxTier}, ${amountText.replaceFirstChar(Char::lowercase)}${if (nextInfo.isNotEmpty()) ", $nextInfo" else ""}"
                }
            }
            y += Math.ceilDiv(category.collections.size, cols) * (cardH + 8f) + 6f
        }
        return y - startY
    }

    fun drawInventory(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        val hasMain = InventoryKind.INVENTORY in ctx.view.inventories || InventoryKind.ARMOR in ctx.view.inventories || InventoryKind.EQUIPMENT in ctx.view.inventories
        val tabs = buildList {
            if (hasMain) add(InventoryKind.INVENTORY)
            for (kind in InventoryKind.entries) {
                if (kind == InventoryKind.INVENTORY || kind == InventoryKind.ARMOR || kind == InventoryKind.EQUIPMENT) continue
                if (kind in ctx.view.inventories) add(kind)
            }
        }
        if (tabs.isEmpty()) return drawEmptyState(draw, ctx.content, "No inventory data", "this player has inventory api disabled")

        val searchBox = UiRect(x, y, w, 28f)
        ctx.setItemSearchBox(searchBox)
        ctx.itemSearch.draw(draw, searchBox, placeholder = "Search items in every container", icon = true)
        y += searchBox.h + 8f
        ctx.foundItems?.let { found -> return y - startY + ProfileSearchResults.draw(ctx, y, found) }

        val normalizedKind = when (ctx.inventoryKind) {
            InventoryKind.ARMOR, InventoryKind.EQUIPMENT -> InventoryKind.INVENTORY
            else -> ctx.inventoryKind
        }
        val activeKind = if (normalizedKind in tabs) normalizedKind else tabs.first()
        var tabX = x
        var tabY = y
        val tabH = 28f
        for (kind in tabs) {
            val active = kind == activeKind
            val count = if (kind == InventoryKind.INVENTORY) {
                (ctx.view.inventoryCounts[InventoryKind.INVENTORY] ?: 0) +
                    (ctx.view.inventoryCounts[InventoryKind.ARMOR] ?: 0) +
                    (ctx.view.inventoryCounts[InventoryKind.EQUIPMENT] ?: 0)
            } else {
                ctx.view.inventoryCounts[kind] ?: 0
            }
            val countText = if (count > 0) count.toString() else ""
            val labelW = SkijaFonts.measureWidth(kind.label, 12f, strong = active)
            val countW = if (countText.isNotEmpty()) SkijaFonts.measureWidth(countText, 10.5f) + 8f else 0f
            val tabW = 28f + labelW + countW + 10f
            if (tabX > x && tabX + tabW > x + w) {
                tabX = x
                tabY += tabH + 6f
            }
            val box = UiRect(tabX, tabY, tabW, tabH)
            val hovered = draw.hovered(box) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                box,
                if (active) UiTheme.accent(0x28) else if (hovered) UiTheme.hover else UiTheme.raised,
                if (active) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.divider,
                UiTheme.controlRadius,
            )
            overlay.item(ProfileIcons.inventory(kind, ctx.repo), UiRect(box.x + 6f, box.cy - 8f, 16f, 16f), iconSize = 14f, clip = ctx.clip)
            draw.text(kind.label, box.x + 26f, box.cy, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary, 12f, strong = active)
            if (countText.isNotEmpty()) draw.textRight(countText, box.right - 8f, box.cy, UiTheme.muted, 10.5f, mono = true)
            ctx.registerHit(box) { ctx.onInventoryKind(kind) }
            tabX += tabW + 6f
        }
        y = tabY + tabH + GAP

        if (activeKind == InventoryKind.INVENTORY) {
            val combinedValue = (ctx.view.inventoryValues[InventoryKind.INVENTORY] ?: 0.0) +
                (ctx.view.inventoryValues[InventoryKind.ARMOR] ?: 0.0) +
                (ctx.view.inventoryValues[InventoryKind.EQUIPMENT] ?: 0.0)
            val bar = UiRect(x, y, w, 34f)
            draw.outlined(bar, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
            var leftCursor = bar.x + 12f
            draw.text("Armor, Equipment & Inventory", leftCursor, bar.cy, UiTheme.text, 12.5f, strong = true)
            leftCursor += SkijaFonts.measureWidth("Armor, Equipment & Inventory", 12.5f, strong = true) + 10f
            if (combinedValue > 0.0) {
                ProfileDraw.pill(draw, leftCursor, bar.cy, formatCoins(combinedValue), ProfileColors.COIN_GOLD, size = 10.5f, mono = true)
            }
            y += bar.h + GAP
            val invView = ctx.view.inventories[InventoryKind.INVENTORY]
            val invStacks = (invView as? InventoryView.Pages)?.pages?.firstOrNull().orEmpty()
            y += drawUnifiedInventory(ctx, x, y, w, invStacks, (invView as? InventoryView.Unreadable)?.reason)
            return y - startY + 8f
        }

        when (val inv = ctx.view.inventories.getValue(activeKind)) {
            is InventoryView.Unreadable -> {
                draw.text(inv.reason, x, y + 12f, UiTheme.error, 12f)
                return y + 28f - startY
            }
            is InventoryView.Pages -> {
                val pageCount = inv.pages.size
                val pageIndex = ctx.inventoryPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                val tabValue = ctx.view.inventoryValues[activeKind] ?: 0.0
                val equipped = when (activeKind) {
                    InventoryKind.WARDROBE -> ctx.view.data.wardrobeEquippedSlot
                    InventoryKind.EQUIPMENT_SETS -> ctx.view.data.loadouts?.equippedEquipment
                    else -> null
                }
                val title = inv.names.getOrNull(pageIndex) ?: activeKind.label

                val bar = UiRect(x, y, w, 34f)
                draw.outlined(bar, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
                var leftCursor = bar.x + 12f
                draw.text(title, leftCursor, bar.cy, UiTheme.text, 12.5f, strong = true)
                leftCursor += SkijaFonts.measureWidth(title, 12.5f, strong = true) + 10f
                if (equipped != null) {
                    val pill = ProfileDraw.pill(draw, leftCursor, bar.cy, "Equipped slot $equipped", ProfileColors.ACTIVE_GREEN, size = 10.5f, strong = true)
                    leftCursor = pill.right + 8f
                }
                if (activeKind == InventoryKind.ACCESSORIES && ctx.view.magicalPower != null) {
                    val highest = ctx.view.data.magicalPower?.takeIf { it > ctx.view.magicalPower }?.let { "highest $it" }
                    val mpText = listOfNotNull("${ctx.view.magicalPower} MP", highest, ctx.view.data.selectedPower).joinToString(", ")
                    val pill = ProfileDraw.pill(draw, leftCursor, bar.cy, mpText, 0xFFF472D0.toInt(), size = 10.5f, mono = true)
                    leftCursor = pill.right + 8f
                }
                if (tabValue > 0.0) {
                    ProfileDraw.pill(draw, leftCursor, bar.cy, formatCoins(tabValue), ProfileColors.COIN_GOLD, size = 10.5f, mono = true)
                }

                if (pageCount > 1) {
                    var px = bar.right - 10f
                    val btnS = 22f
                    val nextBox = UiRect(px - btnS, bar.cy - btnS / 2f, btnS, btnS)
                    drawPageBtn(ctx, nextBox, ">", enabled = pageIndex < pageCount - 1) { ctx.onInventoryPage(pageIndex + 1) }
                    px = nextBox.x - 4f

                    val maxPills = minOf(pageCount, 7)
                    val windowStart = (pageIndex - maxPills / 2).coerceIn(0, (pageCount - maxPills).coerceAtLeast(0))
                    val windowEnd = (windowStart + maxPills).coerceAtMost(pageCount)
                    for (p in (windowEnd - 1) downTo windowStart) {
                        val pBox = UiRect(px - btnS, bar.cy - btnS / 2f, btnS, btnS)
                        val active = p == pageIndex
                        val hovered = draw.hovered(pBox) && ctx.clip.contains(draw.mouseX, draw.mouseY)
                        draw.outlined(
                            pBox,
                            if (active) UiTheme.accent(0x30) else if (hovered) UiTheme.hover else UiTheme.input,
                            if (active) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.divider,
                            5f,
                        )
                        draw.centered("${p + 1}", pBox, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary, 11f, mono = true, strong = active)
                        ctx.registerHit(pBox) { ctx.onInventoryPage(p) }
                        px = pBox.x - 3f
                    }

                    val prevBox = UiRect(px - btnS - 1f, bar.cy - btnS / 2f, btnS, btnS)
                    drawPageBtn(ctx, prevBox, "<", enabled = pageIndex > 0) { ctx.onInventoryPage(pageIndex - 1) }
                }
                y += bar.h + GAP

                val stacks = inv.pages.getOrNull(pageIndex).orEmpty()
                if (equipped == null && stacks.all { it.isEmpty }) {
                    return drawEmptyState(draw, UiRect(x, y, w, 120f), "Empty", "no items in ${title.lowercase(Locale.ROOT)}") + (y - startY)
                }

                y += when (activeKind) {
                    InventoryKind.WARDROBE -> drawWardrobeGrid(ctx, x, y, w, stacks, activeKind, pageIndex, equipped, ctx.view.armorSlots)
                    InventoryKind.EQUIPMENT_SETS -> drawWardrobeGrid(ctx, x, y, w, stacks, activeKind, pageIndex, equipped, ctx.view.equipmentSlots)
                    else -> drawChestGrid(ctx, x, y, w, stacks, activeKind, pageIndex)
                }
            }
        }
        return y - startY + 8f
    }

    private fun drawPageBtn(ctx: ProfilePageContext, box: UiRect, label: String, enabled: Boolean, action: () -> Unit) {
        val draw = ctx.draw
        val hovered = enabled && draw.hovered(box) && ctx.clip.contains(draw.mouseX, draw.mouseY)
        draw.outlined(box, if (hovered) UiTheme.hover else UiTheme.input, if (hovered) UiTheme.edge else UiTheme.divider, 5f)
        draw.centered(label, box, if (enabled) (if (hovered) UiTheme.text else UiTheme.secondary) else ColorUtil.withAlpha(UiTheme.muted, 0x60), 11f)
        if (enabled) ctx.registerHit(box, action)
    }

    private fun drawUnifiedInventory(
        ctx: ProfilePageContext,
        x: Float,
        y: Float,
        w: Float,
        invStacks: List<ItemStack>,
        invError: String?,
    ): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val gap = 5f
        val colGap = 8f
        val sectionGap = 16f
        val pad = 14f
        val labelH = 18f
        val slotSize = ((w - pad * 2f - colGap - sectionGap - 8f * gap) / 11f).coerceIn(28f, 46f)
        val gridW = slotSize * 2f + colGap + sectionGap + slotSize * 9f + 8f * gap
        val cardW = minOf(w, gridW + pad * 2f)
        val cardX = x + (w - cardW) / 2f
        val startX = cardX + (cardW - gridW) / 2f
        val hotbarGap = 12f
        val invTotalH = 4f * slotSize + 2f * gap + hotbarGap
        val cardH = pad + labelH + invTotalH + pad
        val card = UiRect(cardX, y, cardW, cardH)
        draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)

        val armorX = startX
        val equipX = armorX + slotSize + colGap
        val invX = equipX + slotSize + sectionGap
        val slotsTop = card.y + pad + labelH
        val headerY = card.y + pad + 4f

        draw.centered("Armor", UiRect(armorX, headerY - 6f, slotSize, 14f), UiTheme.muted, 10.5f)
        draw.centered("Equip", UiRect(equipX, headerY - 6f, slotSize, 14f), UiTheme.muted, 10.5f)
        draw.text("Inventory", invX, headerY, UiTheme.muted, 10.5f)
        draw.rule(invX - sectionGap / 2f, slotsTop, slotsTop + invTotalH, UiTheme.divider)

        val sideGap = (invTotalH - 4f * slotSize) / 3f
        for (i in 0 until 4) {
            val sy = slotsTop + i * (slotSize + sideGap)
            ProfileDraw.itemSlot(draw, overlay, UiRect(armorX, sy, slotSize, slotSize), ctx.view.armorSlots[i], ctx.clip, ctx.marks(InventoryKind.ARMOR, 0, i), UiIcon.SHIELD)
            ProfileDraw.itemSlot(draw, overlay, UiRect(equipX, sy, slotSize, slotSize), ctx.view.equipmentSlots[i], ctx.clip, ctx.marks(InventoryKind.EQUIPMENT, 0, i), UiIcon.SPARKLE)
        }

        val invGridW = slotSize * 9f + 8f * gap
        if (invError != null) {
            draw.centered(invError, UiRect(invX, slotsTop, invGridW, invTotalH), UiTheme.error, 12f)
        } else {
            for (i in 0 until 36) {
                val row = i / 9
                val col = i % 9
                val extraY = if (row == 3) hotbarGap - gap else 0f
                val sx = invX + col * (slotSize + gap)
                val sy = slotsTop + row * (slotSize + gap) + extraY
                if (i == 27) draw.divider(invX, invX + invGridW, sy - hotbarGap / 2f, UiTheme.outline)
                val stack = invStacks.getOrNull(i) ?: ItemStack.EMPTY
                ProfileDraw.itemSlot(draw, overlay, UiRect(sx, sy, slotSize, slotSize), stack, ctx.clip, ctx.marks(InventoryKind.INVENTORY, 0, i))
            }
        }
        return cardH + GAP
    }

    private fun drawWardrobeGrid(
        ctx: ProfilePageContext,
        x: Float,
        y: Float,
        w: Float,
        stacks: List<ItemStack>,
        kind: InventoryKind,
        pageIndex: Int,
        equippedSlot: Int?,
        worn: List<ItemStack>,
    ): Float {
        val gap = 5f
        val pad = 14f
        val slotSize = ((w - pad * 2f - 8f * gap) / 9f).coerceIn(30f, 48f)
        val gridW = slotSize * 9f + 8f * gap
        val cardW = minOf(w, gridW + pad * 2f)
        val cardX = x + (w - cardW) / 2f
        val startX = cardX + (cardW - gridW) / 2f
        val labelRow = 22f
        val cardH = 12f + labelRow + 4f * slotSize + 3f * gap + pad
        val card = UiRect(cardX, y, cardW, cardH)
        ctx.draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)

        for (col in 0 until 9) {
            val slotNumber = pageIndex * 9 + col + 1
            val isEquipped = equippedSlot == slotNumber
            val colX = startX + col * (slotSize + gap)
            if (isEquipped) {
                val frame = UiRect(colX - 3f, card.y + 8f, slotSize + 6f, labelRow + 4f * slotSize + 3f * gap + 8f)
                ctx.draw.outlined(frame, ColorUtil.withAlpha(ProfileColors.ACTIVE_GREEN, 0x18), ProfileColors.ACTIVE_GREEN, UiTheme.controlRadius)
            }
            ctx.draw.centered(
                "#$slotNumber",
                UiRect(colX, card.y + 10f, slotSize, labelRow),
                if (isEquipped) ProfileColors.ACTIVE_GREEN else UiTheme.muted,
                11.5f,
                mono = true,
                strong = isEquipped,
            )
            for (row in 0 until 4) {
                val index = row * 9 + col
                val stored = stacks.getOrNull(index) ?: ItemStack.EMPTY
                val stack = if (isEquipped && stored.isEmpty) worn[row] else stored
                val sy = card.y + 12f + labelRow + row * (slotSize + gap)
                ProfileDraw.itemSlot(ctx.draw, ctx.overlay, UiRect(colX, sy, slotSize, slotSize), stack, ctx.clip, isEquipped || ctx.marks(kind, pageIndex, index))
            }
        }
        return cardH + GAP
    }

    private fun drawChestGrid(
        ctx: ProfilePageContext,
        x: Float,
        y: Float,
        w: Float,
        stacks: List<ItemStack>,
        kind: InventoryKind,
        pageIndex: Int,
    ): Float {
        val cols = 9
        val gap = 5f
        val pad = 14f
        val slotSize = ((w - pad * 2f - (cols - 1) * gap) / cols).coerceIn(30f, 48f)
        val gridW = slotSize * cols + (cols - 1) * gap
        val rows = Math.ceilDiv(stacks.size, cols)
        val cardW = minOf(w, gridW + pad * 2f)
        val cardX = x + (w - cardW) / 2f
        val startX = cardX + (cardW - gridW) / 2f
        val cardH = pad + rows * slotSize + (rows - 1).coerceAtLeast(0) * gap + pad
        val card = UiRect(cardX, y, cardW, cardH)
        ctx.draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)

        for (i in stacks.indices) {
            val row = i / cols
            val col = i % cols
            val sx = startX + col * (slotSize + gap)
            val sy = card.y + pad + row * (slotSize + gap)
            ProfileDraw.itemSlot(ctx.draw, ctx.overlay, UiRect(sx, sy, slotSize, slotSize), stacks[i], ctx.clip, ctx.marks(kind, pageIndex, i))
        }
        return cardH + GAP
    }

    fun drawPets(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        val entries = ctx.view.petEntries
        if (entries.isEmpty()) return drawEmptyState(draw, ctx.content, "No pets", "no pets recorded on this profile")

        val bar = UiRect(x, y, w, 38f)
        draw.outlined(bar, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val tierOrder = listOf("MYTHIC", "LEGENDARY", "EPIC", "RARE", "UNCOMMON", "COMMON")
        val countsByTier = entries.groupingBy { it.stats.shownTier.uppercase(Locale.ROOT) }.eachCount()
        var chipX = bar.x + 12f
        val uniqueCount = entries.map { it.stats.type }.distinct().size
        val maxedText = if (entries.any { it.level != null }) ", ${entries.count { it.level?.maxed == true }} maxed" else ""
        val countText = "${entries.size} pets, $uniqueCount unique$maxedText"
        draw.text(countText, chipX, bar.cy, UiTheme.text, 12f, strong = true)
        chipX += SkijaFonts.measureWidth(countText, 12f, strong = true) + 14f

        val sortTotalW = PetSort.entries.sumOf { (SkijaFonts.measureWidth(it.label, 11f) + 18f).toDouble() }.toFloat() + (PetSort.entries.size - 1) * 4f
        val chipsLimit = bar.right - sortTotalW - 22f
        for (tier in tierOrder) {
            val count = countsByTier[tier] ?: continue
            val text = count.toString()
            val cw = 18f + SkijaFonts.measureWidth(text, 11f, mono = true)
            if (chipX + cw > chipsLimit) break
            val color = ProfileColors.rarityOrDefault(tier)
            draw.circle(chipX + 4f, bar.cy, 3.5f, color)
            draw.text(text, chipX + 11f, bar.cy, color, 11f, mono = true, strong = true)
            chipX += cw + 8f
        }

        var sx = bar.right - 10f
        for (sort in PetSort.entries.reversed()) {
            val bw = SkijaFonts.measureWidth(sort.label, 11f) + 16f
            val box = UiRect(sx - bw, bar.cy - 11f, bw, 22f)
            val active = sort == ctx.petSort
            val hovered = draw.hovered(box) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                box,
                if (active) UiTheme.accent(0x28) else if (hovered) UiTheme.hover else UiTheme.input,
                if (active) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.divider,
                5f,
            )
            draw.centered(sort.label, box, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary, 11f, strong = active)
            ctx.registerHit(box) { ctx.onPetSort(sort) }
            sx = box.x - 4f
        }
        y += bar.h + GAP

        val sorted = when (ctx.petSort) {
            PetSort.RARITY -> entries
            PetSort.LEVEL -> entries.sortedWith(compareByDescending<PetEntry> { it.stats.active }.thenByDescending { it.level?.level ?: 0 }.thenByDescending { it.stats.xp })
            PetSort.NAME -> entries.sortedWith(compareByDescending<PetEntry> { it.stats.active }.thenBy { it.stats.type })
        }

        val cols = when {
            w >= 580f -> 3
            w >= 370f -> 2
            else -> 1
        }
        val cardW = (w - (cols - 1) * 8f) / cols
        val cardH = 82f
        sorted.forEachIndexed { index, pet ->
            val col = index % cols
            val row = index / cols
            val card = UiRect(x + col * (cardW + 8f), y + row * (cardH + 8f), cardW, cardH)
            val rarityColor = ProfileColors.rarityOrDefault(pet.stats.shownTier)
            val hovered = draw.hovered(card) && ctx.clip.contains(draw.mouseX, draw.mouseY)
            draw.outlined(
                card,
                if (pet.stats.active) ColorUtil.withAlpha(rarityColor, 0x16) else if (hovered) UiTheme.hover else UiTheme.raised,
                if (pet.stats.active) ColorUtil.withAlpha(rarityColor, 0xAA) else if (hovered) UiTheme.edge else UiTheme.divider,
                UiTheme.cardRadius,
            )
            val slot = UiRect(card.x + 10f, card.cy - 19f, 38f, 38f)
            ProfileDraw.itemSlot(draw, overlay, slot, pet.stack, ctx.clip, decorations = false)
            val tx = slot.right + 10f
            val rightX = card.right - 10f
            val lvlText = pet.level?.let { "Lvl ${it.level}" } ?: ""
            val lvlLeft = if (lvlText.isNotEmpty()) {
                draw.textRight(lvlText, rightX, card.y + 18f, if (pet.level?.maxed == true) ProfileColors.MAXED_GOLD else UiTheme.secondary, 11f, mono = true)
            } else rightX
            draw.text(ProfileText.titleCase(pet.stats.type), tx, card.y + 18f, rarityColor, 12.5f, maxWidth = (lvlLeft - tx - 6f).coerceAtLeast(0f), strong = true)
            val subText = pet.stats.heldItem?.let { ProfileText.titleCase(it.removePrefix("PET_ITEM_")) }
                ?: pet.stats.skin?.let { "Skin: ${ProfileText.titleCase(it)}" }
                ?: ProfileText.titleCase(pet.stats.shownTier)
            val valText = if (pet.value > 0.0) formatCoins(pet.value) else ""
            val valLeft = if (valText.isNotEmpty()) draw.textRight(valText, rightX, card.y + 36f, ProfileColors.COIN_GOLD, 10.5f, mono = true) else rightX
            if (pet.stats.active) {
                val activePill = ProfileDraw.pill(draw, tx, card.y + 36f, "Active", ProfileColors.ACTIVE_GREEN, size = 9.5f, strong = true)
                if (activePill.right + 28f < valLeft) {
                    draw.text(subText, activePill.right + 5f, card.y + 36f, UiTheme.muted, 10.5f, maxWidth = valLeft - activePill.right - 9f)
                }
            } else {
                draw.text(subText, tx, card.y + 36f, UiTheme.muted, 10.5f, maxWidth = (valLeft - tx - 6f).coerceAtLeast(0f))
            }
            pet.level?.let { lvl ->
                val xpLeft = draw.textRight(
                    lvl.xpToMax?.let { "${formatCoins(it)} to max" } ?: "${formatCoins(lvl.xp)} XP",
                    rightX, card.y + 53f, UiTheme.muted, 10f,
                )
                draw.text(
                    lvl.xpToNext?.let { "${formatCoins(it)} to next" } ?: "Maxed",
                    tx, card.y + 53f, if (lvl.maxed) ProfileColors.MAXED_GOLD else UiTheme.secondary, 10f,
                    maxWidth = (xpLeft - tx - 6f).coerceAtLeast(0f),
                )
                ProfileDraw.progressBar(draw, UiRect(tx, card.bottom - 14f, rightX - tx, 4f), lvl.progress, rarityColor, lvl.maxed)
            }
            if (hovered) overlay.hoveredItem = pet.stack
        }
        y += Math.ceilDiv(sorted.size, cols) * (cardH + 8f) + 6f
        return y - startY
    }

    fun drawNetworth(ctx: ProfilePageContext): Float {
        val draw = ctx.draw
        val overlay = ctx.overlay
        val nw = ctx.view.networth
        val x = ctx.content.x
        var y = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val startY = y

        val sortedLines = nw.lines.sortedByDescending { it.coins }
        val total = nw.total
        val liquid = (ctx.view.data.purse ?: 0.0) + (ctx.view.data.bank ?: 0.0)
        val nonLiquid = (total - liquid).coerceAtLeast(0.0)

        val hero = UiRect(x, y, w, 86f)
        draw.outlined(hero, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val badge = UiRect(hero.x + 14f, hero.y + 14f, 40f, 40f)
        ProfileDraw.iconBadge(draw, overlay, badge, ProfileIcons.stat(StatIcon.NETWORTH, ctx.repo), ProfileColors.COIN_GOLD, ctx.clip, iconSize = 22f)
        draw.text("Estimated Networth", badge.right + 12f, hero.y + 23f, UiTheme.muted, 11.5f)
        draw.text(formatCoins(total), badge.right + 12f, hero.y + 44f, ProfileColors.COIN_GOLD, 21f, strong = true)
        draw.textRight("Liquid ${formatCoins(liquid)}   Items & Pets ${formatCoins(nonLiquid)}", hero.right - 14f, hero.y + 26f, UiTheme.secondary, 12f, mono = true)
        draw.textRight("Unsoulbound ${formatCoins(nw.unsoulbound)}   Soulbound ${formatCoins(nw.soulbound)}", hero.right - 14f, hero.y + 44f, UiTheme.muted, 11f, mono = true)

        val segBar = UiRect(hero.x + 14f, hero.bottom - 17f, hero.w - 28f, 7f)
        draw.fill(segBar, UiTheme.input, 3.5f)
        if (total > 0.0) {
            draw.clipped(segBar, 3.5f) {
                var segX = segBar.x
                for (line in sortedLines) {
                    if (line.coins <= 0.0) continue
                    val segW = (segBar.w * (line.coins / total)).toFloat()
                    if (segW < 1f) continue
                    draw.fill(UiRect(segX, segBar.y, segW + 0.5f, segBar.h), ProfileColors.networthCategory(line.label))
                    segX += segW
                }
            }
        }
        y += hero.h + GAP

        val twoCol = w >= 520f && nw.topItems.isNotEmpty()
        val leftW = if (twoCol) w * 0.46f else w
        val rightW = if (twoCol) w - leftW - GAP else w
        val rightX = if (twoCol) x + leftW + GAP else x

        val catRowH = 38f
        val catCardH = 32f + sortedLines.size * catRowH + 8f
        val catCard = UiRect(x, y, leftW, catCardH)
        draw.outlined(catCard, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        draw.text("Breakdown", catCard.x + 12f, catCard.y + 17f, UiTheme.secondary, 12f, strong = true)
        draw.divider(catCard.x + 10f, catCard.right - 10f, catCard.y + 28f, UiTheme.divider)
        var cy = catCard.y + 32f
        for (line in sortedLines) {
            val color = ProfileColors.networthCategory(line.label)
            val share = if (total > 0.0) (line.coins / total).coerceIn(0.0, 1.0) else 0.0
            val iconBox = UiRect(catCard.x + 12f, cy + 5f, 24f, 24f)
            ProfileDraw.iconBadge(draw, overlay, iconBox, ProfileIcons.networthLine(line.label, ctx.repo), color, ctx.clip, iconSize = 14f, radius = 5f)
            val tx = iconBox.right + 9f
            val rx = catCard.right - 12f
            val valLeft = draw.textRight(formatCoins(line.coins), rx, cy + 13f, if (line.coins > 0.0) UiTheme.text else UiTheme.muted, 12f, mono = true)
            val pctText = if (total > 0.0) ProfileText.percent(share) else "0%"
            draw.text(line.label, tx, cy + 13f, UiTheme.text, 12f, maxWidth = (valLeft - tx - 46f).coerceAtLeast(0f))
            draw.textRight(pctText, valLeft - 8f, cy + 13f, UiTheme.muted, 10.5f, mono = true)
            ProfileDraw.progressBar(draw, UiRect(tx, cy + 25f, rx - tx, 4f), share, color)
            if (line.soulboundCoins > 0.0 && draw.hovered(UiRect(catCard.x, cy, catCard.w, catRowH)) && ctx.clip.contains(draw.mouseX, draw.mouseY)) {
                overlay.skijaTooltip = "${formatCoins(line.soulboundCoins)} of ${line.label.lowercase(Locale.ROOT)} is soulbound"
            }
            cy += catRowH
        }

        var bottomY = catCard.bottom
        if (nw.topItems.isNotEmpty()) {
            val topY = if (twoCol) y else catCard.bottom + GAP
            val itemRowH = 38f
            val shownItems = nw.topItems.take(10)
            val topCardH = 32f + shownItems.size * itemRowH + 8f
            val topCard = UiRect(rightX, topY, rightW, topCardH)
            draw.outlined(topCard, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
            draw.text("Most Valuable Items", topCard.x + 12f, topCard.y + 17f, UiTheme.secondary, 12f, strong = true)
            draw.divider(topCard.x + 10f, topCard.right - 10f, topCard.y + 28f, UiTheme.divider)
            var iy = topCard.y + 32f
            for (entry in shownItems) {
                val rowBox = UiRect(topCard.x + 6f, iy, topCard.w - 12f, itemRowH - 2f)
                val hovered = draw.hovered(rowBox) && ctx.clip.contains(draw.mouseX, draw.mouseY)
                if (hovered) draw.fill(rowBox, UiTheme.hover, UiTheme.controlRadius)
                val slot = UiRect(rowBox.x + 4f, rowBox.cy - 14f, 28f, 28f)
                ProfileDraw.itemSlot(draw, overlay, slot, entry.stack, ctx.clip, decorations = false)
                val meta = SkyBlockItemUtil.metadata(entry.stack)
                val color = ProfileColors.rarityOrDefault(meta.rarity)
                val tx = slot.right + 9f
                val rx = rowBox.right - 6f
                val coinLeft = draw.textRight(formatCoins(entry.coins), rx, rowBox.cy, ProfileColors.COIN_GOLD, 12f, mono = true)
                val name = ProfileDraw.cleanDisplayName(meta.displayName.ifBlank { entry.stack.hoverName.string })
                val stars = meta.stars
                val starReserve = if (stars > 0) 34f else 0f
                val maxNameW = (coinLeft - tx - 8f - starReserve).coerceAtLeast(0f)
                draw.text(name, tx, rowBox.cy - 5f, color, 12f, maxWidth = maxNameW, strong = true)
                if (stars > 0) {
                    val shownW = minOf(SkijaFonts.measureWidth(name, 12f, strong = true), maxNameW)
                    ProfileDraw.starBadge(draw, tx + shownW + 6f, rowBox.cy - 5f, stars)
                }
                val source = if (entry.soulbound) "${entry.source}, Soulbound" else entry.source
                draw.text(source, tx, rowBox.cy + 8f, UiTheme.muted, 10.5f, maxWidth = (coinLeft - tx - 8f).coerceAtLeast(0f))
                if (hovered) overlay.hoveredItem = entry.stack
                iy += itemRowH
            }
            bottomY = maxOf(bottomY, topCard.bottom)
        }

        return bottomY + 12f - startY
    }

    fun drawSummaryStat(draw: UiDraw, box: UiRect, label: String, value: String, valueColor: Int) {
        draw.centered(label, UiRect(box.x, box.y + 6f, box.w, 14f), UiTheme.muted, 10.5f)
        draw.centered(value, UiRect(box.x, box.y + 22f, box.w, 18f), valueColor, 14f, mono = true, strong = true)
    }

    fun drawEmptyState(draw: UiDraw, content: UiRect, title: String, subtitle: String): Float {
        val card = UiRect(content.x, content.y + 12f, content.w, 86f)
        draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        draw.centered(title, UiRect(card.x, card.y + 20f, card.w, 22f), UiTheme.text, 15f, strong = true)
        draw.centered(subtitle, UiRect(card.x, card.y + 44f, card.w, 20f), UiTheme.muted, 12f)
        return 110f
    }

    private fun skillProgress(skill: Skill, xp: Double, data: ProfileData, leveling: NeuLeveling): LevelProgress {
        val bonus = when (skill) {
            Skill.FARMING -> data.farmingCapBonus
            Skill.TAMING -> data.tamingCapBonus
            else -> 0
        }
        return ProfileLeveling.skill(skill, xp, leveling, bonus)
    }

    private fun time(millis: Long?): String = millis?.let(::formatDuration) ?: "-"

    private data class KpiSpec(
        val value: String,
        val subtitle: String,
        val icon: ItemStack,
        val tint: Int,
        val valueColor: Int = UiTheme.text,
        val progress: Double? = null,
    )
}
