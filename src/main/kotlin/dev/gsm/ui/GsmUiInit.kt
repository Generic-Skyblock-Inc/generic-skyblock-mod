package dev.gsm.ui

import dev.gsm.ui.hud.GsmHudEditorScreen
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.screen.AliasEditorScreen
import dev.gsm.ui.screen.ChatTabsEditorScreen
import dev.gsm.ui.screen.ConfigImportScreen
import dev.gsm.ui.screen.GsmConfigScreen
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.HotkeyEditorScreen
import dev.gsm.ui.screen.LauncherScreen
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcons
import dev.gsm.ui.skija.gpu.SkijaGpu
import dev.gsm.util.ClientFeedback
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.client.Minecraft

internal object GsmUiInit {
    fun register() {
        GsmUiBridge.mainMenu = {
            openWhenSkijaReady { it.gui.setScreen(GsmConfigScreen(it.gui.screen())) }
        }
        GsmUiBridge.hudEditor = {
            openWhenSkijaReady { it.gui.setScreen(GsmHudEditorScreen(it.gui.screen())) }
        }
        GsmUiBridge.aliasEditor = {
            openWhenSkijaReady { it.gui.setScreen(AliasEditorScreen(it.gui.screen())) }
        }
        GsmUiBridge.hotkeyEditor = {
            openWhenSkijaReady { it.gui.setScreen(HotkeyEditorScreen(it.gui.screen())) }
        }
        GsmUiBridge.chatTabsEditor = { tabId ->
            openWhenSkijaReady { it.gui.setScreen(ChatTabsEditorScreen(it.gui.screen(), tabId)) }
        }
        GsmUiBridge.configImport = {
            openWhenSkijaReady { it.gui.setScreen(ConfigImportScreen(it.gui.screen())) }
        }
        GsmUiBridge.launcher = {
            openWhenSkijaReady { it.gui.setScreen(LauncherScreen(it.gui.screen())) }
        }
        GsmUiBridge.feature = { feature, query ->
            openWhenSkijaReady { it.gui.setScreen(GsmConfigScreen(it.gui.screen(), feature, query)) }
        }
        HudManager.register()
        ClientLifecycleEvents.CLIENT_STOPPING.register {
            HudManager.close()
            GsmSkijaScreen.closeSurface()
            SkijaGpu.close()
            UiDraw.closePaint()
            UiIcons.close()
            SkijaFonts.close()
        }
    }

    private fun openWhenSkijaReady(open: (Minecraft) -> Unit) {
        when (SkijaNatives.state) {
            SkijaNatives.State.Ready -> open(Minecraft.getInstance())
            SkijaNatives.State.Pending -> ClientFeedback.sendClientMessage("menu still loading, try again in a moment")
            is SkijaNatives.State.Unavailable -> ClientFeedback.sendClientError("menu unavailable, skija natives failed to load")
        }
    }
}
