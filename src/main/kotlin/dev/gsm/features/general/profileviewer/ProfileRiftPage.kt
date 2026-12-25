package dev.gsm.features.general.profileviewer

import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import net.minecraft.world.item.ItemStack
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object ProfileRiftPage {
    private const val CHARM_ROW = 38f
    private const val EYE_ROW = 22f
    private val date = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun draw(ctx: ProfilePageContext): Float {
        val rift = ctx.view.data.rift
        if (rift == null || rift.visits == 0 && rift.enigmaSouls == 0 && rift.timecharms.isEmpty()) {
            return ProfilePages.drawEmptyState(ctx.draw, ctx.content, "No Rift data", "this player hasn't entered the rift")
        }
        val top = ctx.content.y - ctx.scrollOffset
        val y = ProfileCards.strip(ctx, top, listOf(
            StripStat("Motes", formatCoins(rift.motes ?: 0.0), MOTES),
            StripStat("Lifetime Motes", formatCoins(rift.lifetimeMotes ?: 0.0)),
            StripStat("Mote Orbs", formatInteger(rift.moteOrbs)),
            StripStat("Rift Visits", formatInteger(rift.visits)),
        ))
        val twoColumns = ctx.content.w >= 560f
        val columnW = if (twoColumns) (ctx.content.w - ProfileCards.GAP) / 2f else ctx.content.w
        val left = CardColumn(ctx.content.x, columnW, y)
        drawTimecharms(ctx, left, rift)
        val right = if (twoColumns) CardColumn(left.x + columnW + ProfileCards.GAP, columnW, y)
        else CardColumn(ctx.content.x, columnW, left.bottom + ProfileCards.GAP)
        ProfileCards.rows(ctx, right, "Progress", listOf(
            progress(ctx, "Enigma Souls", rift.enigmaSouls, RiftStats.ENIGMA_SOULS, "SKYBLOCK_ENIGMA_SOUL"),
            progress(ctx, "Timecharms", rift.timecharms.size, Timecharm.entries.size, "RIFT_TROPHY_WYLDLY_SUPREME"),
            progress(ctx, "Montezuma Soul Pieces", rift.cats, RiftStats.CATS, "FRACTURED_MONTEZUMA_SOUL;3"),
            progress(ctx, "McGrubber's Burgers", rift.burgers, RiftStats.BURGERS, "MCGRUBBER_BURGER"),
        ))
        drawEyes(ctx, right, rift)
        return maxOf(left.bottom, right.bottom) - top + ProfileCards.GAP
    }

    private fun progress(ctx: ProfilePageContext, label: String, found: Int, total: Int, icon: String) = CardRow(
        label, "$found/$total", if (found >= total) ProfileColors.MAXED_GOLD else UiTheme.text,
        ProfileIcons.item(icon, ctx.repo), found.toDouble() / total,
    )

    private fun drawTimecharms(ctx: ProfilePageContext, column: CardColumn, rift: RiftStats) {
        val draw = ctx.draw
        val box = column.place(ProfileCards.HEADER + Timecharm.entries.size * CHARM_ROW + 5f)
        ProfileCards.card(ctx, box, "Timecharms", "${rift.timecharms.size}/${Timecharm.entries.size}")
        Timecharm.entries.forEachIndexed { index, charm ->
            val secured = rift.timecharms[charm]
            val rowY = box.y + ProfileCards.HEADER + index * CHARM_ROW
            val slot = UiRect(box.x + ProfileCards.PAD, rowY + 3f, 30f, 30f)
            val x = slot.right + 10f
            val w = box.right - ProfileCards.PAD - x
            if (secured == null) {
                ProfileDraw.itemSlot(draw, ctx.overlay, slot, ItemStack.EMPTY, ctx.clip)
                draw.text(charm.label, x, slot.cy - 7f, UiTheme.muted, 12f, maxWidth = w)
                draw.text("Not secured", x, slot.cy + 8f, UiTheme.muted, 11f, maxWidth = w)
                return@forEachIndexed
            }
            ProfileDraw.itemSlot(draw, ctx.overlay, slot, ProfileIcons.item("RIFT_TROPHY_${charm.key.uppercase()}", ctx.repo), ctx.clip)
            draw.text(charm.label, x, slot.cy - 7f, UiTheme.text, 12f, maxWidth = w)
            val day = date.format(Instant.ofEpochMilli(secured.securedAt).atZone(ZoneId.systemDefault()))
            draw.text("Secured $day after ${formatInteger(secured.visits)} visits", x, slot.cy + 8f, UiTheme.muted, 11f, maxWidth = w)
        }
    }

    private fun drawEyes(ctx: ProfilePageContext, column: CardColumn, rift: RiftStats) {
        val draw = ctx.draw
        val box = column.place(ProfileCards.HEADER + CagedEye.entries.size * EYE_ROW + 6f)
        ProfileCards.card(ctx, box, "Caged Eyes", "${rift.eyes.size}/${CagedEye.entries.size}")
        CagedEye.entries.forEachIndexed { index, eye ->
            val cy = box.y + ProfileCards.HEADER + index * EYE_ROW + EYE_ROW / 2f
            val unlocked = eye in rift.eyes
            draw.text(eye.label, box.x + ProfileCards.PAD, cy, if (unlocked) UiTheme.text else UiTheme.muted, 12f)
            if (unlocked) draw.icon(UiIcon.CHECK, box.right - ProfileCards.PAD - 6f, cy, ProfileColors.ACTIVE_GREEN, 11f)
            else draw.textRight("Not found", box.right - ProfileCards.PAD, cy, UiTheme.muted, 11f)
        }
    }

    private const val MOTES = 0xFFC792EA.toInt()
}
