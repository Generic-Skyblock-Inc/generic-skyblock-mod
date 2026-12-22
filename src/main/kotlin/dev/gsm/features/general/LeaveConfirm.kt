package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.network.chat.Component
import java.util.Locale

@GsmFeature
internal object LeaveConfirm : Feature(
    "leave_confirm", "Leave Confirmation", "makes you type guild leave and coop commands twice", Category.GENERAL,
    defaultEnabled = true,
) {
    private val guarded = multiSelect("guarded", "Guarded Commands", LeaveConfirmLogic.Guard.entries.map { it.label },
        LeaveConfirmLogic.Guard.entries.mapTo(mutableSetOf()) { it.label })
    private val confirmDisconnect =
        toggle("confirm_disconnect", "Confirm Disconnect").describedAs("disconnect button needs two clicks on servers")
    private val confirmations = RepeatConfirmation(CONFIRM_WINDOW_MS)
    private val disconnects = RepeatConfirmation(DISCONNECT_WINDOW_MS)
    internal val pauseKeys = HeldKeys()
    private var armed: ArmedButton? = null

    private class ArmedButton(val button: Button, val label: Component)

    init {
        listen<ClientTickEvent>(GsmMod.events) { if (armed != null && !disconnects.waiting(nowMs())) disarm() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ -> if (screen is PauseScreen) watchKeys(screen) }
    }

    fun blocks(command: String, now: Long): Boolean {
        if (!enabled || !GsmMod.skyBlock.onHypixel) return false
        val guard = LeaveConfirmLogic.guard(command) ?: return false
        if (guard.label !in guarded.value) return false
        if (confirmations.confirm(LeaveConfirmLogic.normalize(command), now)) return false
        ClientFeedback.sendClientMessage("stopped /${LeaveConfirmLogic.normalize(command)}, run it again within 10s to confirm")
        return true
    }

    @JvmStatic
    fun guardDisconnect(press: Button.OnPress) = Button.OnPress { button -> if (allowsDisconnect(button)) press.onPress(button) }

    private fun watchKeys(screen: PauseScreen) {
        pauseKeys.clear()
        ScreenKeyboardEvents.beforeKeyPress(screen).register { _, key -> pauseKeys.press(InputUtil.input(key)) }
        ScreenKeyboardEvents.afterKeyPress(screen).register { _, _ -> pauseKeys.handled() }
        ScreenKeyboardEvents.afterKeyRelease(screen).register { _, key -> pauseKeys.release(InputUtil.input(key)) }
    }

    private fun allowsDisconnect(button: Button): Boolean {
        if (!enabled || !confirmDisconnect.value || Minecraft.getInstance().isLocalServer) return true
        if (pauseKeys.repeating) return false
        if (armed?.button !== button) disarm()
        if (disconnects.confirm(DISCONNECT, nowMs())) {
            disarm()
            return true
        }
        armed = ArmedButton(button, button.message)
        button.message = Component.literal("Click Again to Disconnect")
        return false
    }

    private fun disarm() {
        armed?.let { it.button.message = it.label }
        armed = null
        disconnects.reset()
    }

    override fun onDisable() {
        confirmations.reset()
        disarm()
    }

    private const val CONFIRM_WINDOW_MS = 10_000L
    private const val DISCONNECT_WINDOW_MS = 4_000L
    private const val DISCONNECT = "disconnect"
}

internal object LeaveConfirmLogic {
    enum class Guard(val label: String, val commands: Set<String>, val needsTarget: Boolean) {
        GUILD_LEAVE("guild leave", setOf("g leave", "guild leave"), false),
        GUILD_DISBAND("guild disband", setOf("g disband", "guild disband"), false),
        COOP_KICK("coop kick", setOf("coopkick"), true),
        COOP_ADD("coop add", setOf("coopadd"), true),
    }

    private val spaces = Regex("""\s+""")

    fun normalize(command: String): String = command.trim().removePrefix("/").trim().replace(spaces, " ").lowercase(Locale.ROOT)

    fun guard(command: String): Guard? {
        val clean = normalize(command)
        return Guard.entries.firstOrNull { guard ->
            guard.commands.any { name ->
                if (guard.needsTarget) clean.startsWith("$name ") else clean == name || clean.startsWith("$name ")
            }
        }
    }
}

internal class HeldKeys {
    private val held = HashSet<InputConstants.Key>()
    var repeating = false
        private set

    fun press(key: InputConstants.Key): Boolean {
        repeating = !held.add(key)
        return !repeating
    }

    fun handled() {
        repeating = false
    }

    fun release(key: InputConstants.Key) {
        held -= key
    }

    fun clear() {
        held.clear()
        repeating = false
    }
}

internal class RepeatConfirmation(private val windowMs: Long) {
    private var pending: String? = null
    private var expiresAt = 0L

    fun confirm(key: String, now: Long): Boolean {
        if (pending == key && now <= expiresAt) {
            reset()
            return true
        }
        pending = key
        expiresAt = now + windowMs
        return false
    }

    fun waiting(now: Long): Boolean = pending != null && now <= expiresAt

    fun reset() {
        pending = null
        expiresAt = 0L
    }
}
