package dev.gsm.ui

import dev.gsm.core.config.ChoiceSetting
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
        feature.settings.filter { settingFields(it).matches(terms) }

    private fun settingTerms(feature: Feature, terms: List<String>): List<String> {
        if (terms.isEmpty()) return emptyList()
        val fields = featureFields(feature)
        return terms.filterNot { term -> fields.any { term in it } }
    }

    fun terms(query: String) = query.trim().lowercase().split(whitespace).filter(String::isNotEmpty)

    private fun featureFields(feature: Feature) =
        listOfNotNull(feature.name.lowercase(), feature.description.lowercase(), feature.category.uiName.lowercase(), feature.category.searchAlias) +
            feature.islands.map { it.displayName.lowercase() } +
            featureAliases[feature.id].orEmpty()

    private fun settingFields(setting: SettingEntry): List<String> {
        val base = listOf(setting.name.lowercase(), setting.description.lowercase(), setting.group.orEmpty().lowercase())
        return if (setting is ChoiceSetting<*>) base + setting.options.map { it.lowercase() } else base
    }

    private fun List<String>.matches(terms: List<String>) = terms.all { term -> any { term in it } }

    private val featureAliases = mapOf(
        "pickaxe_ability" to listOf("mining speed boost", "msb", "pickobulus", "maniac miner", "vein seeker", "gemstone infusion", "sheer force", "anomalous desire", "tunnel vision", "drill fuel"),
        "item_value_tooltip" to listOf("lbin", "lowest bin", "networth", "nw", "bz", "ah", "bazaar", "auction"),
        "bazaar_order_tracker" to listOf("bz", "bazaar orders", "undercut", "outbid"),
        "bazaar_quick_quantities" to listOf("bz", "bazaar"),
        "auction_helpers" to listOf("ah", "auction house", "bin", "undercut", "outbid"),
        "market_overlay" to listOf("bz", "ah", "flip", "deals", "bazaar", "auction"),
        "search_overlay" to listOf("bz", "ah", "bazaar", "auction"),
        "slayer" to listOf("eman", "voidgloom", "enderman", "blaze", "inferno", "vamp", "vampire", "riftstalker", "tara", "tarantula", "rev", "revenant", "sven"),
        "slayer_profit" to listOf("eman", "blaze", "vamp", "tara", "rev", "sven"),
        "commission_waypoints" to listOf("comms", "commissions", "dwarven", "glacite"),
        "invincibility_hud" to listOf("bonzo", "bonzo mask", "phoenix", "spirit mask", "invincibility"),
        "item_cooldowns" to listOf("hype", "hyperion", "wither impact", "gyro", "rag", "ragnarock", "tac", "tactical insertion", "ability cooldown"),
        "fullbright" to listOf("gamma", "brightness", "night vision"),
        "diana" to listOf("mythological", "burrows", "griffin", "inquisitor", "spade"),
        "storage_overlay" to listOf("echest", "enderchest", "ender chest", "backpack", "backpacks"),
        "container_preview" to listOf("echest", "enderchest", "backpack", "backpacks"),
        "accessory_helper" to listOf("accessory", "accessories", "talisman", "talismans", "mp", "magical power", "recomb", "recombobulator"),
        "party_finder" to listOf("pf", "party finder", "cata"),
        "teleport_overlay" to listOf("etherwarp", "aotv", "aote", "warp"),
        "wither_dragons" to listOf("m7", "f7", "dragons", "p5"),
        "floor_boss_solvers" to listOf("f7", "m7", "goldor", "necron", "storm", "maxor", "livid", "sadan", "terracotta"),
        "king_relics" to listOf("m7", "relics", "p5"),
        "terminal_solvers" to listOf("f7", "m7", "p3", "terms", "terminals"),
        "terminal_middle_click" to listOf("f7", "m7", "p3", "terms", "terminals"),
        "terminal_progress_hud" to listOf("f7", "m7", "p3", "terms", "terminals"),
        "terminal_times" to listOf("f7", "m7", "p3", "terms", "melody"),
        "device_solvers" to listOf("f7", "m7", "p3", "simon says", "ss", "arrow align"),
        "crystal_hollows" to listOf("ch", "crystal hollows", "nucleus", "wishing compass"),
        "reminders" to listOf("god pot", "godpot", "booster cookie", "cookie", "century cakes", "new year cake"),
        "vanquisher_alert" to listOf("vanq", "vanquisher"),
        "winter_island" to listOf("jerry", "jerry workshop", "jyrre"),
        "gyrokinetic_wand" to listOf("gyro", "gyrokinetic"),
        "ragnarock" to listOf("rag", "ragnarock", "rag axe"),
        "arrow_trajectory" to listOf("bow", "terminator", "shortbow", "f7", "m7", "storm", "p2"),
        "tactical_insertion" to listOf("tac", "tactical insertion"),
        "blood_camp" to listOf("blood", "watcher", "camp"),
        "dungeon_map" to listOf("map", "minimap"),
        "dungeon_score" to listOf("score", "270", "300", "s+"),
        "no_render" to listOf("hide players", "hide particles", "blindness", "fire", "fog"),
        "viewmodel" to listOf("hand", "swing", "sword block", "1.8"),
        "custom_wardrobe" to listOf("wd", "wardrobe"),
        "wardrobe_keybinds" to listOf("wd", "wardrobe"),
        "mineshaft" to listOf("shaft", "corpse", "vanguard", "umber", "tungsten", "lapis"),
        "client_tweaks" to listOf("aotv", "aote", "etherwarp", "predictive"),
        "abiphone_helper" to listOf("redial", "bad signal", "mismyla", "royal pigeon", "commissions"),
        "npc_prompt_confirm" to listOf("chatprompt", "yes", "npc", "confirm"),
        "reparty" to listOf("rp", "party", "disband", "reinvite"),
        "item_protection" to listOf("evolving", "aging", "jyrre", "truffle", "discrite", "moby duck", "rosewater", "moldy bread"),
        "item_badges" to listOf("tuning", "power stone", "thaumaturgy", "essence shop", "garden upgrades"),
        "equipment_slots" to listOf("eq", "necklace", "cloak", "belt", "gloves", "bracelet"),
        "rancher_presets" to listOf("ranchers boots", "speed cap", "farming speed"),
        "mining_qol" to listOf("mining fixes", "break reset", "gemstone desync", "high heat", "break prediction", "ping"),
        "rift_info" to listOf("vampire", "vamp", "motes", "crux", "ubik"),
        "leave_confirm" to listOf("disconnect"),
        "stillgore_chateau" to listOf("vampire", "vamp", "effigies", "mania"),
    )
}
