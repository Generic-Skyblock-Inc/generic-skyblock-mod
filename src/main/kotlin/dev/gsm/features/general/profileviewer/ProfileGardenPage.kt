package dev.gsm.features.general.profileviewer

import dev.gsm.features.farming.GardenRepo
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger

internal object ProfileGardenPage {
    private const val PLOTS = 24
    private const val CROP_HEIGHT = 72f
    private val medals = mapOf(
        "bronze" to 0xFFD08A5B.toInt(),
        "silver" to 0xFFC5CDD8.toInt(),
        "gold" to ProfileColors.COIN_GOLD,
        "platinum" to 0xFF4FD1C5.toInt(),
        "diamond" to 0xFF7CC6FE.toInt(),
    )
    private val upgradeNames = mapOf(
        "multi_drop" to "Multi Drop",
        "organic_matter_cap" to "Organic Matter Cap",
        "fuel_cap" to "Fuel Cap",
        "cost_reduction" to "Cost Reduction",
        "speed" to "Composter Speed",
    )

    fun draw(ctx: ProfilePageContext): Float {
        val farming = ctx.view.data.farming
            ?: return ProfilePages.drawEmptyState(ctx.draw, ctx.content, "No garden data", "this player hasn't unlocked the garden")
        val top = ctx.content.y - ctx.scrollOffset
        val garden = farming.garden
        val repo = GardenRepo.data
        val level = garden?.let { stats -> repo?.gardenExp?.takeIf { it.isNotEmpty() }?.let { ProfileLeveling.fromIncrements(stats.experience, it) } }
        var y = ProfileCards.strip(ctx, top, listOf(
            StripStat("Garden Level", level?.let(ProfileText::level) ?: "-", if (level?.maxed == true) ProfileColors.MAXED_GOLD else ProfileColors.ACTIVE_GREEN),
            StripStat("Offers Accepted", garden?.let { formatInteger(it.offersAccepted) } ?: "-"),
            StripStat("Unique Visitors", garden?.let { formatInteger(it.uniqueVisitors) } ?: "-"),
            StripStat("Plots", garden?.let { "${it.plots}/$PLOTS" } ?: "-"),
            StripStat("Copper", farming.copper?.let { formatCoins(it.toDouble()) } ?: "-"),
        ))
        val crops = Crop.entries.filter { crop -> garden != null || farming.jacob?.personalBests?.containsKey(crop) == true }
        val columns = if (ctx.content.w >= 560f) 3 else 2
        val cardW = (ctx.content.w - (columns - 1) * ProfileCards.GAP) / columns
        crops.forEachIndexed { index, crop ->
            val card = UiRect(
                ctx.content.x + index % columns * (cardW + ProfileCards.GAP),
                y + index / columns * (CROP_HEIGHT + ProfileCards.GAP),
                cardW,
                CROP_HEIGHT,
            )
            if (card.intersects(ctx.clip)) drawCrop(ctx, card, crop, garden, farming.jacob, repo?.milestones?.get(crop))
        }
        y += Math.ceilDiv(crops.size, columns) * (CROP_HEIGHT + ProfileCards.GAP)

        val twoColumns = ctx.content.w >= 560f
        val columnW = if (twoColumns) (ctx.content.w - ProfileCards.GAP) / 2f else ctx.content.w
        val left = CardColumn(ctx.content.x, columnW, y)
        farming.jacob?.let { ProfileCards.rows(ctx, left, "Jacob's Contests", jacobRows(ctx, it), "${formatInteger(it.contests)} joined") }
        garden?.composter?.let { ProfileCards.rows(ctx, left, "Composter", composterRows(it)) }
        val right = if (twoColumns) CardColumn(left.x + columnW + ProfileCards.GAP, columnW, y)
        else CardColumn(ctx.content.x, columnW, left.bottom + ProfileCards.GAP)
        ProfileCards.rows(ctx, right, "Garden Chips", farming.chips.entries.sortedByDescending { it.value }.map { (chip, chipLevel) ->
            CardRow(ProfileText.titleCase(chip), "Lvl $chipLevel", icon = ProfileIcons.item("${chip.uppercase()}_GARDEN_CHIP", ctx.repo))
        })
        ProfileCards.rows(ctx, right, "Greenhouse", buildList {
            if (farming.analyzedCrops > 0) add(CardRow("Mutations Analyzed", farming.analyzedCrops.toString()))
            garden?.upgrades.orEmpty().forEach { (upgrade, tier) -> add(CardRow(ProfileText.titleCase(upgrade), "Tier $tier")) }
        })
        return maxOf(left.bottom, right.bottom) - top + ProfileCards.GAP
    }

    private fun drawCrop(ctx: ProfilePageContext, card: UiRect, crop: Crop, garden: GardenStats?, jacob: JacobStats?, milestones: List<Long>?) {
        val draw = ctx.draw
        val collected = garden?.collected?.get(crop) ?: 0L
        val milestone = milestones?.takeIf { garden != null && it.isNotEmpty() }?.let { ProfileLeveling.fromIncrements(collected.toDouble(), it) }
        val hovered = ProfileCards.hovered(ctx, card)
        draw.outlined(card, if (hovered) UiTheme.hover else UiTheme.raised, if (hovered) UiTheme.edge else UiTheme.divider, UiTheme.cardRadius)
        val color = ProfileColors.skill(Skill.FARMING)
        val badge = UiRect(card.x + 10f, card.y + 10f, 28f, 28f)
        ProfileDraw.iconBadge(draw, ctx.overlay, badge, ProfileIcons.collectionItem(collectionId(crop), ctx.repo), color, ctx.clip, iconSize = 18f)
        val x = badge.right + 9f
        val right = card.right - 11f
        val tier = milestone?.let { "Milestone ${it.level}" }.orEmpty()
        val tierLeft = draw.textRight(tier, right, card.y + 17f, if (milestone?.maxed == true) ProfileColors.MAXED_GOLD else UiTheme.secondary, 11f)
        draw.text(crop.displayName, x, card.y + 17f, UiTheme.text, 12.5f, maxWidth = tierLeft - x - 6f, strong = true)
        val best = jacob?.personalBests?.get(crop)
        val bracket = jacob?.brackets?.get(crop)
        val amountLeft = if (garden != null) draw.textRight(formatCoins(collected.toDouble()), right, card.y + 32f, UiTheme.text, 11f, mono = true) else right
        val upgrade = garden?.cropUpgrades?.get(crop)?.takeIf { it > 0 }
        if (upgrade != null) draw.text("Upgrade $upgrade", x, card.y + 32f, UiTheme.muted, 11f, maxWidth = amountLeft - x - 6f)
        if (milestone != null) {
            ProfileDraw.progressBar(draw, UiRect(card.x + 10f, card.y + 45f, card.w - 20f, 4f), milestone.progress, color, milestone.maxed)
        }
        val contest = when {
            best != null -> "Contest best ${formatCoins(best.toDouble())}"
            bracket != null -> "Contest medal"
            else -> "No contest medal"
        }
        draw.text(contest, card.x + 10f, card.y + 60f, UiTheme.muted, 11f)
        if (bracket != null) draw.textRight(ProfileText.titleCase(bracket), right, card.y + 60f, medals[bracket] ?: UiTheme.secondary, 11f)
        if (hovered && milestone != null) {
            ctx.overlay.skijaTooltip = if (milestone.maxed) "Milestone ${milestone.level}, maxed with ${formatInteger(collected)} harvested"
            else "Milestone ${milestone.level} of ${milestone.maxLevel}, ${formatInteger((milestone.xpToNext ?: 0.0).toLong())} to the next"
        }
    }

    private fun collectionId(crop: Crop): String = if (crop == Crop.MUSHROOM) "MUSHROOM_COLLECTION" else crop.marketId

    private fun jacobRows(ctx: ProfilePageContext, jacob: JacobStats): List<CardRow> = buildList {
        for (medal in listOf("gold", "silver", "bronze")) {
            add(CardRow(
                "${ProfileText.titleCase(medal)} Medals", formatInteger(jacob.medals[medal] ?: 0), medals.getValue(medal),
                ProfileIcons.item("SKYBLOCK_${medal.uppercase()}_MEDAL", ctx.repo),
            ))
        }
        jacob.perks["farming_level_cap"]?.let { add(CardRow("Farming Level Cap", "+$it")) }
        jacob.perks["double_drops"]?.let { add(CardRow("Double Drops", "Tier $it")) }
    }

    private fun composterRows(composter: ComposterStats): List<CardRow> = buildList {
        add(CardRow("Organic Matter", formatInteger(composter.organicMatter.toLong())))
        add(CardRow("Fuel", formatInteger(composter.fuel.toLong())))
        add(CardRow("Compost Ready", formatInteger(composter.compost)))
        composter.upgrades.forEach { (upgrade, tier) -> add(CardRow(upgradeNames[upgrade] ?: ProfileText.titleCase(upgrade), "Tier $tier")) }
    }
}
