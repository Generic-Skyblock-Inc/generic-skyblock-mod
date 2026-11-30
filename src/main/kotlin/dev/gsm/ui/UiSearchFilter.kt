package dev.gsm.ui

import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Feature

internal object UiSearchFilter {
    data class Candidate(val feature: Feature, val matchedSettings: List<SettingEntry>) {
        val visible get() = matchedSettings.isEmpty() || matchedSettings.any { it.visibleWhen() }
    }

    private val whitespace = Regex("\\s+")

    fun candidates(features: List<Feature>, terms: List<String>): List<Candidate> =
        features.mapNotNull { feature ->
            val remaining = settingTerms(feature, terms)
            if (remaining.isEmpty()) return@mapNotNull Candidate(feature, emptyList())
            val matches = matchingSettings(feature, remaining)
            if (matches.isEmpty()) null else Candidate(feature, matches)
        }

    fun features(features: List<Feature>, query: String): List<Feature> {
        val terms = terms(query)
        if (terms.isEmpty()) return features
        return features.filter { feature ->
            val remaining = settingTerms(feature, terms)
            remaining.isEmpty() || feature.settings.any { settingFields(it).matches(remaining) }
        }
    }

    fun settings(feature: Feature, query: String): List<SettingEntry> = settings(feature, terms(query))

    fun settings(feature: Feature, terms: List<String>): List<SettingEntry> =
        matchingSettings(feature, settingTerms(feature, terms))

    fun matchedSettings(feature: Feature, query: String): List<SettingEntry> {
        val remaining = settingTerms(feature, terms(query))
        return if (remaining.isEmpty()) emptyList() else matchingSettings(feature, remaining)
    }

    private fun matchingSettings(feature: Feature, terms: List<String>): List<SettingEntry> =
        if (terms.isEmpty()) feature.settings.toList() else feature.settings.filter { settingFields(it).matches(terms) }

    private fun settingTerms(feature: Feature, terms: List<String>): List<String> {
        if (terms.isEmpty()) return emptyList()
        val fields = featureFields(feature)
        return terms.filterNot { term -> fields.any { term in it } }
    }

    fun terms(query: String) = query.trim().lowercase().split(whitespace).filter(String::isNotEmpty)

    private fun featureFields(feature: Feature) =
        listOf(feature.name.lowercase(), feature.description.lowercase(), feature.category.uiName.lowercase())

    private fun settingFields(setting: SettingEntry) =
        listOf(setting.name.lowercase(), setting.description.lowercase(), setting.group.orEmpty().lowercase())

    private fun List<String>.matches(terms: List<String>) = terms.all { term -> any { term in it } }
}
