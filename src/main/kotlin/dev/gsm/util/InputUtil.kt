package dev.gsm.util

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.events.ContainerEventHandler
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.input.KeyEvent
//? if >=26.3 {
/*import org.lwjgl.sdl.SDLMouse
*///?} else {
import org.lwjgl.glfw.GLFW
//?}

object InputUtil {
    fun matchesKey(bindingName: String, keyEvent: KeyEvent): Boolean =
        bindingName.isNotEmpty() && bindingName != InputConstants.UNKNOWN.name &&
            bindingName == InputConstants.getKey(keyEvent).name

    fun isHeld(bindingName: String): Boolean {
        val input = key(bindingName) ?: return false
        return if (input.type == InputConstants.Type.MOUSE) isMouseButtonDown(input.value) else isKeyDown(input.value)
    }

    fun hasFocusedTextField(root: GuiEventListener?): Boolean {
        var focused = root
        while (focused is ContainerEventHandler) focused = focused.focused
        return focused is EditBox && focused.canConsumeInput()
    }

    fun displayName(bindingName: String): String = key(bindingName)?.displayName?.string ?: "None"

    internal fun canonicalName(bindingName: String): String = key(bindingName)?.name.orEmpty()

    private fun key(bindingName: String): InputConstants.Key? {
        if (bindingName.isEmpty()) return null
        return try {
            InputConstants.getKey(bindingName).takeUnless { it == InputConstants.UNKNOWN }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun isKeyDown(code: Int): Boolean =
        //? if >=26.3 {
        /*InputConstants.isKeyDown(code)
        *///?} else {
        InputConstants.isKeyDown(Minecraft.getInstance().window, code)
        //?}

    private fun isMouseButtonDown(button: Int): Boolean =
        //? if >=26.3 {
        /*(SDLMouse.SDL_GetMouseState(null, null) and (1 shl (button - 1))) != 0
        *///?} else {
        GLFW.glfwGetMouseButton(Minecraft.getInstance().window.handle(), button) == GLFW.GLFW_PRESS
        //?}
}
