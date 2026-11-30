package dev.gsm.ui

import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Feature

internal object UiSearchFilter {
    private val whitespace = Regex("\\s+")

    fun features(features: List<Feature>, query: String): List<Feature> {
        val terms = terms(query)
        if (terms.isEmpty()) return features
        return features.filter { feature ->
            val remaining = settingTerms(feature, terms)
            remaining.isEmpty() || feature.settings.any { settingFields(it).matches(remaining) }
        }
    }

    fun settings(feature: Feature, query: String): List<SettingEntry> {
        val remaining = settingTerms(feature, terms(query))
        return feature.settings.filter { settingFields(it).matches(remaining) }
    }

    fun matchedSettings(feature: Feature, query: String): List<SettingEntry> {
        val remaining = settingTerms(feature, terms(query))
        return if (remaining.isEmpty()) emptyList() else feature.settings.filter { settingFields(it).matches(remaining) }
    }

    private fun settingTerms(feature: Feature, terms: List<String>): List<String> {
        val fields = featureFields(feature)
        return terms.filterNot { term -> fields.any { term in it } }
    }

    private fun terms(query: String) = query.trim().lowercase().split(whitespace).filter(String::isNotEmpty)

    private fun featureFields(feature: Feature) =
        listOf(feature.name.lowercase(), feature.description.lowercase(), feature.category.uiName.lowercase())

    private fun settingFields(setting: SettingEntry) =
        listOf(setting.name.lowercase(), setting.description.lowercase(), setting.group.orEmpty().lowercase())

    private fun List<String>.matches(terms: List<String>) = terms.all { term -> any { term in it } }
}
