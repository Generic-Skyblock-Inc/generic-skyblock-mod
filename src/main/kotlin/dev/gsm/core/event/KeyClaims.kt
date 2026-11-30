package dev.gsm.core.event

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent

enum class KeyClaim { NONE, KEY, KEY_AND_TEXT }

class KeyClaims(private val claimPress: (KeyEvent) -> KeyClaim) {
    internal var screenOwnsKey: (KeyEvent) -> Boolean = { false }
    private val claimed = HashMap<InputConstants.Key, KeyClaim>()
    private val repeatHandlers = HashMap<InputConstants.Key, (KeyEvent) -> Unit>()
    private var pressing: KeyEvent? = null
    private var blockText = false

    fun repeatWhileHeld(event: KeyEvent, handler: (KeyEvent) -> Unit) {
        if (event === pressing) repeatHandlers[InputConstants.getKey(event)] = handler
    }

    fun cancelsKey(action: Int, event: KeyEvent): Boolean {
        val key = InputConstants.getKey(event)
        blockText = false
        return when (action) {
            InputConstants.PRESS -> {
                repeatHandlers.remove(key)
                pressing = event
                val claim = try {
                    if (screenOwnsKey(event)) KeyClaim.NONE else claimPress(event)
                } finally {
                    pressing = null
                }
                if (claim == KeyClaim.NONE) claimed.remove(key) else claimed[key] = claim
                blockText = claim == KeyClaim.KEY_AND_TEXT
                claim != KeyClaim.NONE
            }
            InputConstants.REPEAT -> {
                val claim = claimed[key] ?: return false
                blockText = claim == KeyClaim.KEY_AND_TEXT
                repeatHandlers[key]?.invoke(event)
                true
            }
            else -> {
                claimed -= key
                repeatHandlers.remove(key)
                false
            }
        }
    }

    fun cancelsChar(): Boolean = blockText
}
