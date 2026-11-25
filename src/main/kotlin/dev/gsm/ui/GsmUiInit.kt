package dev.gsm.ui

import dev.gsm.ui.hud.GsmHudEditorScreen
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.screen.GsmClickGuiScreen
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcons
import dev.gsm.ui.skija.gpu.SkijaGpu
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.minecraft.client.Minecraft

internal object GsmUiInit {
    fun register() {
        GsmUiBridge.mainMenu = {
            Minecraft.getInstance().gui.let { it.setScreen(GsmSkijaScreen.menuScreen(it.screen())) }
        }
        GsmUiBridge.clickGui = {
            Minecraft.getInstance().gui.let { it.setScreen(GsmClickGuiScreen(it.screen())) }
        }
        GsmUiBridge.hudEditor = {
            Minecraft.getInstance().gui.let { it.setScreen(GsmHudEditorScreen(it.screen())) }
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
}
