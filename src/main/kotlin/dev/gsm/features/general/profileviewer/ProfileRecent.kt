package dev.gsm.features.general.profileviewer

import dev.gsm.core.net.MojangProfile
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.JsonStore
import dev.gsm.util.formatShortDurationToMinutes
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import net.minecraft.world.entity.player.PlayerSkin
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@Serializable
internal data class RecentProfile(val name: String, val uuid: String, val viewedAt: Long)

internal class RecentProfileStore(path: Path) : JsonStore<List<RecentProfile>>(
    path, "gsm-recent-profiles-", ListSerializer(RecentProfile.serializer()), emptyList(), List<*>::isEmpty,
)

internal class RecentProfiles(private val store: RecentProfileStore, private val sendCommand: (String) -> Unit) {
    private val logger = LoggerFactory.getLogger(RecentProfiles::class.java)
    private var loaded: List<RecentProfile>? = null
    private var lastInvite: Pair<String, Long>? = null

    val entries: List<RecentProfile> get() = loaded ?: load().also { loaded = it }

    fun record(player: MojangProfile, now: Long) {
        if (!ProfileNames.valid(player.name)) return
        val others = entries.filter { it.uuid != player.uuid && !it.name.equals(player.name, ignoreCase = true) }
        update((listOf(RecentProfile(player.name, player.uuid, now)) + others).take(MAX_ENTRIES))
    }

    fun clear() = update(emptyList())

    fun invited(entry: RecentProfile, now: Long): Boolean =
        lastInvite?.let { (uuid, at) -> uuid == entry.uuid && now - at in 0 until INVITE_COOLDOWN_MS } == true

    fun invite(entry: RecentProfile, now: Long) {
        if (invited(entry, now)) return
        lastInvite = entry.uuid to now
        sendCommand("p invite ${entry.name}")
    }

    private fun load(): List<RecentProfile> = try {
        store.load().filter { ProfileNames.valid(it.name) }.take(MAX_ENTRIES)
    } catch (error: Exception) {
        if (error !is IOException && error !is IllegalArgumentException) throw error
        logger.warn("Could not read recent profiles", error)
        emptyList()
    }

    private fun update(next: List<RecentProfile>) {
        loaded = next
        try {
            store.save(next)
        } catch (error: IOException) {
            logger.warn("Could not save recent profiles", error)
        }
    }

    companion object {
        const val MAX_ENTRIES = 30
        private const val INVITE_COOLDOWN_MS = 3_000L
    }
}

internal class RecentPageContext(
    val draw: UiDraw,
    val overlay: ProfileOverlayQueue,
    val recent: RecentProfiles,
    val now: Long,
    val content: UiRect,
    val clip: UiRect,
    val scrollOffset: Float,
    val skin: (RecentProfile) -> PlayerSkin,
    val addHit: (UiRect, () -> Unit) -> Unit,
    val onOpen: (String) -> Unit,
    val onClear: () -> Unit,
)

internal object ProfileRecentPage {
    private const val BAR_HEIGHT = 38f
    private const val ROW_HEIGHT = 46f
    private const val GAP = 6f
    private const val BUTTON_HEIGHT = 26f
    private const val BUTTON_PADDING = 24f

    fun draw(ctx: RecentPageContext): Float {
        val draw = ctx.draw
        val entries = ctx.recent.entries
        if (entries.isEmpty()) {
            return ProfilePages.drawEmptyState(draw, ctx.content, "No Recent Players", "players you look up are listed here")
        }
        val x = ctx.content.x
        val top = ctx.content.y - ctx.scrollOffset
        val w = ctx.content.w
        val bar = UiRect(x, top, w, BAR_HEIGHT)
        draw.outlined(bar, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        draw.text("Recently Viewed", bar.x + 12f, bar.cy, UiTheme.text, 12.5f, strong = true)
        button(ctx, bar.right - 6f, bar.cy, "Clear", action = ctx.onClear)

        var y = bar.bottom + GAP + 2f
        for (entry in entries) {
            val row = UiRect(x, y, w, ROW_HEIGHT)
            if (row.intersects(ctx.clip)) drawRow(ctx, row, entry)
            y += ROW_HEIGHT + GAP
        }
        return y - top
    }

    private fun drawRow(ctx: RecentPageContext, row: UiRect, entry: RecentProfile) {
        val draw = ctx.draw
        draw.outlined(row, UiTheme.raised, UiTheme.divider, UiTheme.cardRadius)
        val face = UiRect(row.x + 10f, row.cy - 14f, 28f, 28f)
        draw.fill(face, UiTheme.input, UiTheme.markRadius)
        ctx.overlay.face(ctx.skin(entry), face, ctx.clip)

        val invited = ctx.recent.invited(entry, ctx.now)
        val invite = button(ctx, row.right - 10f, row.cy, if (invited) "Invited" else "Party Invite", "Party Invite", !invited) {
            ctx.recent.invite(entry, ctx.now)
        }
        val open = button(ctx, invite.x - GAP, row.cy, "Open Profile") { ctx.onOpen(entry.name) }

        val textX = face.right + 11f
        val textW = (open.x - textX - 10f).coerceAtLeast(0f)
        draw.text(entry.name, textX, row.cy - 7f, UiTheme.text, 13f, maxWidth = textW, strong = true)
        val ago = formatShortDurationToMinutes(ctx.now - entry.viewedAt)
        draw.text("Viewed $ago ago", textX, row.cy + 9f, UiTheme.muted, 11f, maxWidth = textW)
    }

    private fun button(
        ctx: RecentPageContext, right: Float, cy: Float, label: String, widest: String = label, enabled: Boolean = true, action: () -> Unit,
    ): UiRect {
        val width = SkijaFonts.measureWidth(widest, UiTheme.bodySize) + BUTTON_PADDING
        val box = UiRect(right - width, cy - BUTTON_HEIGHT / 2f, width, BUTTON_HEIGHT)
        val reachable = enabled && ctx.clip.contains(ctx.draw.mouseX, ctx.draw.mouseY)
        ctx.draw.withHoverSuppressed(!reachable) { ctx.draw.button(box, label) }
        if (enabled && box.intersects(ctx.clip)) ctx.addHit(box, action)
        return box
    }
}
