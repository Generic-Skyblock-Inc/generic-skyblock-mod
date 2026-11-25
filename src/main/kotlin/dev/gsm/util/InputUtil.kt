package dev.gsm.util

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent

object InputUtil {
    fun matchesKey(bindingName: String, keyEvent: KeyEvent): Boolean =
        bindingName.isNotEmpty() && bindingName != InputConstants.UNKNOWN.name &&
            bindingName == InputConstants.getKey(keyEvent).name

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
}
