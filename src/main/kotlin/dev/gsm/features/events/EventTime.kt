package dev.gsm.features.events

import dev.gsm.util.formatShortDuration

internal fun formatRemaining(millis: Long): String {
    if (millis <= 0) return "now"
    return formatShortDuration((millis + 999) / 1000)
}
