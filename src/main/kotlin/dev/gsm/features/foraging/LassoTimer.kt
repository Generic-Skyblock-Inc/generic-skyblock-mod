package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object LassoTimer : Feature(
    "lasso_timer", "Lasso Timer", "shows when to reel your lasso", Category.FORAGING,
    ForagingLogic.skyBlockIslands, defaultEnabled = true,
) {
    private val reelAlert = toggle("lasso_reel_alert", "Reel Alert", true)
    private val showHud = toggle("show_hud", "Lasso Timer HUD", true)
    private val lassoHud = hud("lasso_hud", "Lasso", HudBounds(x = 0f, y = 38f, anchor = HudAnchor.CENTER), listOf("Lasso: wait 45%"), toggle = showHud)

    @Volatile
    private var lassoPercent: Int? = null
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, lassoHud, renderer = ::lassoDisplay)
    }

    override fun onDisable() = clear()

    private fun clear() {
        lassoPercent = null
        ticks = 0
    }

    private fun onForagingIsland(): Boolean = GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island in ForagingLogic.skyBlockIslands

    private fun tick(client: Minecraft) {
        if (!onForagingIsland()) {
            clear()
            return
        }
        if (ticks++ % SCAN_INTERVAL != 0) return
        val previousLasso = lassoPercent
        lassoPercent = readLasso(client)
        if (reelAlert.value && lassoPercent == 0 && previousLasso != 0) {
            ClientFeedback.sendTitle("REEL", "", ChatFormatting.GREEN, fadeIn = 0, stay = 20, fadeOut = 5)
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), pitch = 1f)
        }
    }

    private fun readLasso(client: Minecraft): Int? {
        val player = client.player ?: return null
        val level = client.level ?: return null
        val target = Leashable.leashableLeashedTo(player).firstOrNull() as? Entity ?: return null
        val threshold = HuntingLogic.lassoReelThreshold(SkyBlockItemUtil.metadata(player.mainHandItem).id)
        return level.getEntitiesOfClass(ArmorStand::class.java, target.boundingBox.inflate(LASSO_BAR_RANGE)) { stand ->
            val name = stand.customName
            name != null && name.string == HuntingLogic.LASSO_BAR_NAME && name.siblings.size == 2
        }.firstNotNullOfOrNull { stand ->
            stand.customName?.siblings?.firstOrNull()?.string?.length?.let { HuntingLogic.lassoPercent(it, threshold) }
        }
    }

    private fun lassoDisplay(preview: Boolean): HudContent? {
        if (!preview && (!showHud.value || !onForagingIsland())) return null
        val percent = if (preview) 45 else lassoPercent ?: return null
        return if (percent == 0) HudText.value("Lasso", "Reel", HudText.GOOD)
        else HudText.value("Lasso", "wait $percent%", HudText.WARN)
    }

    private const val SCAN_INTERVAL = 4
    private const val LASSO_BAR_RANGE = 4.0
}
