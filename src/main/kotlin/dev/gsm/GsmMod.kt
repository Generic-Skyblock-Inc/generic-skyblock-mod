package dev.gsm

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.command.GsmCommands
import dev.gsm.core.audio.GsmAudio
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ClientEvents
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ContainerSlotDisplayEvent
import dev.gsm.core.event.EventBus
import dev.gsm.core.event.KeyClaim
import dev.gsm.core.event.KeyClaims
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.core.net.PingTracker
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockState
import dev.gsm.features.crimson.KuudraRunState
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.fishing.FishingCatch
import dev.gsm.features.inventory.StorageStore
import dev.gsm.features.moves.featureMoves
import dev.gsm.features.general.AliasSlotMigration
import dev.gsm.features.chat.ChatTabs
import dev.gsm.features.chat.ChatTabsMigration
import dev.gsm.features.general.CommandAliases
import dev.gsm.features.general.CommandHotkeys
import dev.gsm.features.general.HotkeySlotMigration
import dev.gsm.features.inventory.InventoryButtons
import dev.gsm.features.inventory.QuickNavMigration
import dev.gsm.features.settings.PopupAlerts
import dev.gsm.features.hud.RareDropPopups
import dev.gsm.ui.GsmUiBridge
import dev.gsm.ui.GsmUiInit
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.SkijaNatives
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.resources.Identifier
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

class GsmMod : ClientModInitializer {
    override fun onInitializeClient() {
        SkijaNatives.start()
        DungeonState.register(events, skyBlock)
        KuudraRunState.register()
        FishingCatch.register()
        StorageStore.register()
        ping.register(events)
        GeneratedGsmRegistry.features().forEach(features::register)
        loadConfig()
        GsmUiInit.register()
        PopupManager.register()
        features.start()
        ClientEvents(events, skyBlock).register()
        CoreShutdown.onStop(GsmAudio::close)
        CoreShutdown.onStop(config::saveIfDirty)
        CoreShutdown.onStop(PopupManager::close)
        CoreShutdown.onStop(prices::close)
        CoreShutdown.onStop(SkyHanniRepo.data::close)
        CoreShutdown.onStop(dev.gsm.core.repo.NeuRepo::close)

        val controls = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("gsm", "controls"))
        val menuKey = KeyMappingHelper.registerKeyMapping(KeyMapping("key.gsm.menu", InputConstants.KEY_RSHIFT, controls))
        var ticksSinceConfigSave = 0
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            if (++ticksSinceConfigSave >= CONFIG_SAVE_INTERVAL_TICKS) {
                ticksSinceConfigSave = 0
                config.saveIfDirty()
            }
            if (skyBlock.inSkyBlock) prices.refreshIfDue()
            ping.tick(client)
            while (menuKey.consumeClick()) {
                if (client.gui.screen() == null) GsmUiBridge.openMain()
            }
        }

        GsmCommands.register(::loadConfig)
    }

    private fun loadConfig(): Exception? = try {
        config.load {
            config.migrateRetiredSettings(listOf(
                AliasSlotMigration.migration { CommandAliases.aliases },
                HotkeySlotMigration.migration { CommandHotkeys.store },
                ChatTabsMigration.migration { ChatTabs.store },
                PopupAlerts.retiredPositions,
                QuickNavMigration.migration(InventoryButtons::buttons, InventoryButtons::update),
            ))
        }
        CommandHotkeys.reloadHotkeys()
        ChatTabs.reloadTabs()
        null
    } catch (error: Exception) {
        if (error !is IOException && error !is IllegalArgumentException && error !is SecurityException) throw error
        val message = "Could not load GSM config. Saving is paused until the config loads successfully."
        if (error is IllegalArgumentException) logger.warn(message) else logger.warn(message, error)
        error
    }

    companion object {
        private const val CONFIG_SAVE_INTERVAL_TICKS = 100
        private val logger = LoggerFactory.getLogger(GsmMod::class.java)
        val skyBlock = SkyBlockState()
        val events = EventBus { skyBlock.island.takeIf { skyBlock.inSkyBlock } }
        val features = FeatureRegistry()
        val config by lazy {
            val paths = GsmPaths.default
            ConfigManager(features, paths.configFile, paths.localConfigFile, featureMoves)
        }
        val prices = PriceService()
        val ping = PingTracker()

        @JvmStatic
        fun beforeContainerSlots(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, x: Int, y: Int) {
            if (!events.hasSubscribers<ContainerRenderEvent.BeforeSlots>()) return
            val delta = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
            events.post(ContainerRenderEvent.BeforeSlots(screen, graphics, x, y, delta))
        }

        @JvmStatic
        fun afterContainerContents(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, x: Int, y: Int, delta: Float) {
            if (!events.hasSubscribers<ContainerRenderEvent>()) return
            graphics.nextStratum()
            events.post(ContainerRenderEvent(screen, graphics, x, y, delta))
        }

        @JvmStatic
        fun containerSlotDisplay(screen: AbstractContainerScreen<*>, slot: Slot, stack: ItemStack): ItemStack {
            if (!events.hasSubscribers<ContainerSlotDisplayEvent>()) return stack
            val event = ContainerSlotDisplayEvent(screen, slot, stack)
            events.post(event)
            return event.display
        }

        @JvmField
        val keyClaims = KeyClaims(::claimKeyPress)

        private fun claimKeyPress(key: KeyEvent): KeyClaim {
            if (!events.hasSubscribers<KeyPressEvent>()) return KeyClaim.NONE
            val event = KeyPressEvent(key)
            events.post(event)
            return event.claim
        }
    }
}
