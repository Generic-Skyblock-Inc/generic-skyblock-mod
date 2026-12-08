package dev.gsm.ui

import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Feature

internal object UiSearchFilter {
    data class Candidate(val feature: Feature, val matchedSettings: List<SettingEntry>) {
        val visible get() = matchedSettings.isEmpty() || matchedSettings.any { it.visibleWhen() }
    }

    private val whitespace = Regex("\\s+")
    private val wordBoundary = Regex("[^a-z0-9]+")

    fun candidates(features: List<Feature>, terms: List<String>): List<Candidate> {
        val matched = features.mapNotNull { feature ->
            val remaining = settingTerms(feature, terms)
            if (remaining.isEmpty()) return@mapNotNull Candidate(feature, emptyList())
            val matches = matchingSettings(feature, remaining)
            if (matches.isEmpty()) null else Candidate(feature, matches)
        }
        return if (terms.isEmpty()) matched else matched.sortedBy { rank(it.feature, terms, it.matchedSettings) }
    }

    fun features(features: List<Feature>, query: String): List<Feature> {
        val terms = terms(query)
        if (terms.isEmpty()) return features
        return candidates(features, terms).map(Candidate::feature)
    }

    fun settings(feature: Feature, query: String): List<SettingEntry> = settings(feature, terms(query))

    fun settings(feature: Feature, terms: List<String>): List<SettingEntry> =
        matchingSettings(feature, settingTerms(feature, terms))

    fun matchedSettings(feature: Feature, query: String): List<SettingEntry> {
        val remaining = settingTerms(feature, terms(query))
        return if (remaining.isEmpty()) emptyList() else matchingSettings(feature, remaining)
    }

    private fun rank(feature: Feature, terms: List<String>, matchedSettings: List<SettingEntry>): Int {
        val name = feature.name.lowercase()
        val query = terms.joinToString(" ")
        if (name == query) return 0
        if (name.startsWith(query)) return 1
        val words = name.split(wordBoundary).filter(String::isNotEmpty)
        if (terms.all { term -> words.any { it.startsWith(term) } }) return 2
        if (terms.all { it in name }) return 3
        if (matchedSettings.isNotEmpty()) {
            val settingPrefix = matchedSettings.any { setting ->
                val settingName = setting.name.lowercase()
                settingName.startsWith(query) || terms.all { term ->
                    settingName.split(wordBoundary).any { it.isNotEmpty() && it.startsWith(term) }
                }
            }
            return if (settingPrefix) 4 else 5
        }
        val description = feature.description.lowercase()
        if (terms.all { it in description }) return 6
        return 7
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
        listOfNotNull(feature.name.lowercase(), feature.description.lowercase(), feature.category.uiName.lowercase(), feature.category.searchAlias) +
            feature.islands.map { it.displayName.lowercase() }

    private fun settingFields(setting: SettingEntry) =
        listOf(setting.name.lowercase(), setting.description.lowercase(), setting.group.orEmpty().lowercase())

    private fun List<String>.matches(terms: List<String>) = terms.all { term -> any { term in it } }
}
