package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.CrimsonIsleParser.BossPhase
import dev.gsm.features.crimson.CrimsonIsleParser.ChatNotice
import dev.gsm.features.crimson.CrimsonIsleParser.Tier
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents

internal object CrimsonIsle : Feature(
    "crimson_isle", "Crimson Isle Suite", "trophy fish and boss trackers", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val VANQUISHER_LIFETIME_MS = 60_000L
    private const val GOLD = 0xFFFFAA00.toInt()

    private val trophyHud = group("HUD") {
        hud("trophy_hud", "Trophy fish", HudBounds(x = 8f, y = 88f), listOf(
            "Session total: 9", "Diamond: 1   Gold: 1", "Silver: 3   Bronze: 4",
            "Last catch: Blobfish (Diamond)", "Unique fish: 5", "Since Golden Fish / Diamond: 0",
        ))
    }
    private val hideEmptyTrophyHud = group("HUD") { toggle("hide_empty_trophy_hud", "Hide when empty", true) }
    private val bossHud = group("HUD") {
        hud("boss_hud", "Bosses and dailies", HudBounds(x = -8f, y = 88f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "Bladesoul: Respawn in ~01:42", "Faction Quests: 2/5", "Heavy Pearls: 1/3", "Volcano: EXPLOSIVE",
        ))
    }
    private val volcanoExplosivity = group("HUD") { toggle("volcano_explosivity", "Volcano explosivity", true) }
    private val trophyFishPopups = group("Alerts") { toggle("trophy_fish_popups", "Gold and diamond alerts", true) }
    private val bossAlerts = group("Alerts") { toggle("boss_alerts", "Boss alerts", true) }
    private val vanquisherAlert = group("Alerts") { toggle("vanquisher_alert", "Vanquisher alert and waypoint", true) }
    private val shareVanquisherCoords = group("Party") {
        toggle("share_vanquisher_coords", "Share coords in party chat", default = false)
    }

    val vanquisherAlertActive: Boolean
        get() = enabled && vanquisherAlert.value && GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE

    private val parser = CrimsonIsleParser()
    private data class VanquisherMarker(val position: BlockPos, val expiresAtMs: Long)

    @Volatile
    private var vanquisherMarker: VanquisherMarker? = null

    @Volatile
    private var volcano: String? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderVanquisher)
        GsmMod.events.subscribe<WorldChangeEvent> {
            parser.clearWorld()
            vanquisherMarker = null
            volcano = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { parser.reset() }
        HudManager.registerTextHud(this, trophyHud, "Trophy Fish", ::trophyLines)
        HudManager.registerTextHud(this, bossHud) {
            val volcanoLine = volcano?.takeIf { volcanoExplosivity.value }?.let { listOf("Volcano: $it") }.orEmpty()
            parser.bossHudLines(nowMs()) + parser.dailyHudLines + volcanoLine
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE) updateTab(GsmMod.skyBlock.tabLines)
    }

    private fun updateTab(lines: List<String>) {
        parser.updateTab(lines)
        volcano = VolcanoStatus.parse(lines)
    }

    override fun onDisable() {
        parser.reset()
        vanquisherMarker = null
        volcano = null
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val now = nowMs()
        when (val notice = parser.observeChat(event.plain, now)) {
            ChatNotice.Vanquisher -> onVanquisher(now)
            is ChatNotice.TrophyCatch -> {
                if (trophyFishPopups.value && (notice.tier == Tier.GOLD || notice.tier == Tier.DIAMOND)) {
                    val subtitle = if (notice.isNew) "${notice.tier.label} · First catch" else notice.tier.label
                    val color = if (notice.tier == Tier.DIAMOND) HudText.AQUA else GOLD
                    PopupManager.toast(notice.name, subtitle, color)
                }
            }
            is ChatNotice.BossUpdate -> {
                if (bossAlerts.value) {
                    val color = if (notice.phase == BossPhase.DEFEATED) HudText.GREEN else HudText.RED
                    PopupManager.banner(notice.boss.label, notice.phase.label, color, tag = "crimson_isle:${notice.boss.name}")
                }
            }
            null -> Unit
        }
    }

    private fun onVanquisher(now: Long) {
        val position = Minecraft.getInstance().player?.blockPosition()
        if (vanquisherAlert.value) {
            PopupManager.banner("Vanquisher", "Spawning nearby", HudText.RED, sound = SoundEvents.PLAYER_LEVELUP,
                tag = "crimson_isle:vanquisher")
            if (position != null) vanquisherMarker = VanquisherMarker(position, now + VANQUISHER_LIFETIME_MS)
        }
        if (shareVanquisherCoords.value && position != null) {
            ClientFeedback.sendPartyChat(ClientFeedback.formatCoords(position.x, position.y, position.z, "Vanquisher!"))
        }
    }

    private fun renderVanquisher(event: WorldRenderEvent) {
        if (!vanquisherAlert.value) return
        val marker = vanquisherMarker ?: return
        if (nowMs() >= marker.expiresAtMs) return
        val pos = marker.position
        val labelHeight = 1.5
        val labelScaleOrigin = WorldRenderUtil.cameraPos(event.context).add(0.0, labelHeight, 0.0)
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, HudText.RED)
            WorldRenderUtil.emitDistanceText(
                this, labelScaleOrigin, pos.x + 0.5, pos.y + 0.5 + labelHeight, pos.z + 0.5, "Vanquisher", HudText.RED,
            )
        }
    }

    private fun trophyLines(): List<String> {
        val total = parser.totalCatches
        if (total == 0 && hideEmptyTrophyHud.value) return emptyList()
        val last = parser.lastCatch?.let { "${it.name} (${it.tier.label})" } ?: "—"
        return listOf(
            "Session total: $total",
            "Diamond: ${parser.catches(Tier.DIAMOND)}   Gold: ${parser.catches(Tier.GOLD)}",
            "Silver: ${parser.catches(Tier.SILVER)}   Bronze: ${parser.catches(Tier.BRONZE)}",
            "Last catch: $last",
            "Unique fish: ${parser.uniqueFish.size}",
            "Since Golden Fish / Diamond: ${parser.catchesSinceGoldenFishOrDiamond}",
        )
    }
}
