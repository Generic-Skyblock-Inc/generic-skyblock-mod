package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature

@GsmFeature
internal object TextReplacer : Feature("text_replacer", "Text Replacer", "swaps words in chat and other text", Category.GENERAL) {
    private val replacements = text("replacements", "Replacements").describedAs("old=new, comma separated")

    @Volatile
    private var parsed = TextReplacerLogic.Parsed("", emptyList())

    @JvmStatic
    fun replace(text: String): String {
        if (!enabled || text.isEmpty()) return text
        return TextReplacerLogic.replace(text, current())
    }

    private fun current(): List<TextReplacerLogic.Replacement> {
        val setting = replacements.value
        val cached = parsed
        if (cached.source == setting) return cached.replacements
        return TextReplacerLogic.Parsed(setting, TextReplacerLogic.parse(setting)).also { parsed = it }.replacements
    }
}

internal object TextReplacerLogic {
    data class Replacement(val from: String, val to: String)

    data class Parsed(val source: String, val replacements: List<Replacement>)

    fun parse(setting: String): List<Replacement> = setting.split(',').mapNotNull { entry ->
        val separator = entry.indexOf('=')
        if (separator < 0) return@mapNotNull null
        val from = entry.substring(0, separator).trim()
        val to = entry.substring(separator + 1).trim()
        Replacement(from, to).takeIf { from.isNotEmpty() && from != to }
    }

    fun replace(text: String, replacements: List<Replacement>): String {
        var result = text
        for (replacement in replacements) {
            if (result.contains(replacement.from)) result = result.replace(replacement.from, replacement.to)
        }
        return result
    }
}
