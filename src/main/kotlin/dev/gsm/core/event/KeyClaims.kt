package dev.gsm.core.event

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent

enum class KeyClaim { NONE, KEY, KEY_AND_TEXT }

class KeyClaims(private val claimPress: (KeyEvent) -> KeyClaim) {
    private val claimed = HashSet<InputConstants.Key>()
    private var textKey: InputConstants.Key? = null

    fun cancelsKey(action: Int, event: KeyEvent): Boolean {
        val key = InputConstants.getKey(event)
        if (action != InputConstants.REPEAT || key != textKey) textKey = null
        return when (action) {
            InputConstants.PRESS -> {
                val claim = claimPress(event)
                if (claim == KeyClaim.NONE) claimed -= key else claimed += key
                if (claim == KeyClaim.KEY_AND_TEXT) textKey = key
                claim != KeyClaim.NONE
            }
            InputConstants.REPEAT -> key in claimed
            else -> {
                claimed -= key
                false
            }
        }
    }

    fun cancelsChar(): Boolean = textKey != null
}
