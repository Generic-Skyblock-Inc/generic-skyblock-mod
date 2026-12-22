package dev.gsm.features.general.configimport

import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.SettingKind
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.moves.chatRuleSlotSettings
import dev.gsm.features.settings.ConfigShare
import dev.gsm.features.settings.ConfigShareStore
import dev.gsm.features.general.HotkeyCodec
import dev.gsm.features.general.HotkeyFile
import dev.gsm.features.settings.PortableSetup
import dev.gsm.features.general.configimport.sources.allConfigImportSources
import dev.gsm.features.inventory.InventoryButtonFile
import dev.gsm.features.inventory.InventoryButtonsLogic
import dev.gsm.features.render.WaypointGroupFile
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import java.util.Locale

internal enum class ImportPart(val label: String) {
    SETTINGS("Settings"),
    HUD("HUD Positions"),
    SHORTCUTS("Shortcuts"),
    HOTKEYS("Hotkeys"),
    INVENTORY_BUTTONS("Inventory Buttons"),
    WAYPOINTS("Waypoints"),
}

internal data class ImportSelection(
    val mods: Set<SourceId>,
    val parts: Set<ImportPart> = ImportPart.entries.toSet(),
    val turnOffOldMods: Boolean = false,
)

internal data class ModPreview(
    val id: SourceId,
    val label: String,
    val files: List<String>,
    val version: String?,
    val featureCount: Int,
    val settingCount: Int,
    val hudCount: Int,
    val shortcutCount: Int,
    val hotkeyCount: Int,
    val buttonCount: Int,
    val waypointGroupCount: Int,
    val unmappedPaths: List<String>,
    val problems: List<RuleProblem>,
    val droppedSetups: List<SetupSummary> = emptyList(),
    val failureReason: String? = null,
    val turnOffCount: Int = 0,
    val stayOnCount: Int = 0,
)

internal data class FilteredImport(
    val share: ConfigShare,
    val featureCount: Int,
    val settingCount: Int,
    val hudCount: Int,
    val shortcutCount: Int,
    val hotkeyCount: Int,
    val buttonCount: Int,
    val waypointGroupCount: Int,
    val unmappedCount: Int,
    val problems: List<RuleProblem>,
    val oldModSwitches: PendingSwitchWork? = null,
    val oldModSwitchesWithoutButtons: PendingSwitchWork? = null,
) {
    val isEmpty: Boolean
        get() = share.config.isEmpty() && share.setups.isEmpty()
}

internal data class ImportApplySummary(
    val mods: List<SourceId>,
    val features: Int,
    val settings: Int,
    val huds: Int,
    val shortcutsAdded: Int,
    val shortcutsSkipped: Int,
    val hotkeysAdded: Int,
    val hotkeysSkipped: Int,
    val buttonsAdded: Int,
    val buttonsSkipped: Int,
    val waypointGroupsAdded: Int,
    val waypointGroupsSkipped: Int,
    val touchedSetups: Set<PortableSetup>,
    val scheduledOldModSwitches: Int = 0,
) {
    fun summaryLines(): List<String> {
        val config = listOfNotNull(
            counted(features, "feature", "features"),
            counted(settings, "setting", "settings"),
            counted(huds, "hud position", "hud positions"),
        )
        val setups = listOfNotNull(
            counted(shortcutsAdded, "shortcut", "shortcuts"),
            counted(hotkeysAdded, "hotkey", "hotkeys"),
            counted(buttonsAdded, "button", "buttons"),
            counted(waypointGroupsAdded, "waypoint group", "waypoint groups"),
        )
        val lines = listOf(config, setups).filter { it.isNotEmpty() }.map { it.joinToString(", ") }
        if (lines.isEmpty()) return listOf("nothing changed")
        return listOf("imported ${lines.first()}") + lines.drop(1)
    }

    private fun counted(count: Int, one: String, many: String): String? =
        if (count > 0) "$count ${if (count == 1) one else many}" else null
}

internal data class ImportScanSnapshot(
    val files: List<ScannedFile>,
    val inputs: List<SourceInput>,
    val foundMods: List<ModPreview>,
    val missingMods: List<SourceId>,
    val refusedFiles: List<FileStatus>,
    val skippedLarge: Int,
    val skippedLimit: Boolean,
    val errors: List<String>,
    val switchPlans: Map<SourceId, ModSwitchPlan> = emptyMap(),
)

internal object ConfigImportLogic {
    fun analyze(
        files: List<ScannedFile>,
        registry: FeatureRegistry,
        options: ConvertOptions,
        skippedLarge: Int = 0,
        skippedLimit: Boolean = false,
        errors: List<String> = emptyList(),
        sources: List<ConfigSource> = allConfigImportSources,
    ): ImportScanSnapshot {
        val deduped = LinkedHashMap<String, ScannedFile>()
        for (file in files) deduped[file.path.lowercase(Locale.ROOT)] = file
        val scannedFromFolder = deduped.values.filter { !it.fromDrop }.map { UploadedFile(it.path, it.text) }
        for (source in sources) {
            for (path in source.filesNotInUse(scannedFromFolder)) {
                val key = path.lowercase(Locale.ROOT)
                if (deduped[key]?.fromDrop == false) deduped.remove(key)
            }
        }
        val uploaded = deduped.values.map { UploadedFile(it.path, it.text) }
        val read = readFiles(sources, uploaded, registry)
        val byModFiles = LinkedHashMap<SourceId, MutableList<String>>()
        val byModScanned = LinkedHashMap<SourceId, MutableList<ScannedFile>>()
        val byModVersion = LinkedHashMap<SourceId, String>()
        val refused = mutableListOf<FileStatus>()
        for (status in read.statuses) {
            val scanned = deduped[status.path.lowercase(Locale.ROOT)]
            val src = status.source
            if (src != null) {
                byModFiles.getOrPut(src.id) { mutableListOf() }.add(status.path)
                if (scanned != null) byModScanned.getOrPut(src.id) { mutableListOf() }.add(scanned)
                if (status.version != null) byModVersion[src.id] = status.version
            } else if (scanned?.fromDrop == true) {
                refused += status
            }
        }
        val workingInputs = mutableListOf<SourceInput>()
        val switchPlans = LinkedHashMap<SourceId, ModSwitchPlan>()
        val previews = read.inputs.map { input ->
            val modFiles = byModFiles[input.source.id].orEmpty()
            val modScanned = byModScanned[input.source.id].orEmpty()
            val modVersion = byModVersion[input.source.id]
            try {
                val single = convert(listOf(input), registry, options)
                val counts = countConfigEntries(single.config, registry)
                val plan = OldModSwitchPlanner.planForMod(input.source, modScanned, input.values, single, registry)
                switchPlans[input.source.id] = plan
                workingInputs += input
                ModPreview(
                    id = input.source.id,
                    label = input.source.label,
                    files = modFiles,
                    version = modVersion,
                    featureCount = counts.features,
                    settingCount = counts.settings,
                    hudCount = counts.huds,
                    shortcutCount = single.builtSetups.shortcuts.size,
                    hotkeyCount = single.builtSetups.hotkeys.size,
                    buttonCount = single.builtSetups.inventoryButtons.size,
                    waypointGroupCount = single.builtSetups.waypointGroups.size,
                    unmappedPaths = single.unmapped.map { it.path }.sorted(),
                    problems = single.problems,
                    droppedSetups = single.builtSetups.summary.filter { it.dropped > 0 },
                    turnOffCount = plan.turnOffCount,
                    stayOnCount = plan.stayOnCount,
                )
            } catch (error: Exception) {
                ModPreview(
                    id = input.source.id,
                    label = input.source.label,
                    files = modFiles,
                    version = modVersion,
                    featureCount = 0,
                    settingCount = 0,
                    hudCount = 0,
                    shortcutCount = 0,
                    hotkeyCount = 0,
                    buttonCount = 0,
                    waypointGroupCount = 0,
                    unmappedPaths = emptyList(),
                    problems = emptyList(),
                    failureReason = failureReason(error),
                )
            }
        }
        val foundIds = previews.mapTo(HashSet()) { it.id }
        val missing = sources.map { it.id }.filter { it !in foundIds }
        return ImportScanSnapshot(
            files = deduped.values.toList(),
            inputs = workingInputs,
            foundMods = previews,
            missingMods = missing,
            refusedFiles = refused,
            skippedLarge = skippedLarge,
            skippedLimit = skippedLimit,
            errors = errors,
            switchPlans = switchPlans,
        )
    }

    fun prepare(
        inputs: List<SourceInput>,
        selection: ImportSelection,
        registry: FeatureRegistry,
        options: ConvertOptions,
        switchPlans: Map<SourceId, ModSwitchPlan> = emptyMap(),
    ): FilteredImport {
        val selectedInputs = inputs.filter { it.source.id in selection.mods }
        if (selectedInputs.isEmpty() || selection.parts.isEmpty()) {
            return FilteredImport(ConfigShare(JsonObject(emptyMap())), 0, 0, 0, 0, 0, 0, 0, 0, emptyList())
        }
        val raw = convert(selectedInputs, registry, options)
        val wantSettings = ImportPart.SETTINGS in selection.parts
        val wantHud = ImportPart.HUD in selection.parts
        val selectedSetups = LinkedHashMap<PortableSetup, JsonElement>()
        if (ImportPart.SHORTCUTS in selection.parts) raw.setups[PortableSetup.SHORTCUTS]?.let { selectedSetups[PortableSetup.SHORTCUTS] = it }
        if (ImportPart.HOTKEYS in selection.parts) raw.setups[PortableSetup.HOTKEYS]?.let { selectedSetups[PortableSetup.HOTKEYS] = it }
        if (ImportPart.INVENTORY_BUTTONS in selection.parts) raw.setups[PortableSetup.INVENTORY_BUTTONS]?.let { selectedSetups[PortableSetup.INVENTORY_BUTTONS] = it }
        if (ImportPart.WAYPOINTS in selection.parts) raw.setups[PortableSetup.WAYPOINT_GROUPS]?.let { selectedSetups[PortableSetup.WAYPOINT_GROUPS] = it }

        val ruleEnabledFeatures = raw.applied.filter { '.' !in it.to }.mapTo(HashSet()) { it.to }
        val filteredConfig = LinkedHashMap<String, JsonElement>()
        for ((featureId, element) in raw.config) {
            val record = element as? JsonObject ?: continue
            val next = LinkedHashMap<String, JsonElement>()
            val hasRuleList = featureId == "chat_ruleset" && "rules" in record
            for ((key, value) in record) {
                if (hasRuleList && key in chatRuleSlotSettings) continue
                if (key == "enabled") {
                    if (wantSettings && featureId in ruleEnabledFeatures) next[key] = value
                } else {
                    val isHud = gsmSetting(registry, "$featureId.$key")?.kind == SettingKind.HUD
                    if (if (isHud) wantHud else wantSettings) next[key] = value
                }
            }
            if (next.isNotEmpty()) filteredConfig[featureId] = JsonObject(next)
        }
        for ((section, featureId) in SETUP_FEATURES) {
            if (section !in selectedSetups) continue
            val currentRecord = (filteredConfig[featureId] as? JsonObject).orEmpty()
            if ("enabled" !in currentRecord && registry[featureId]?.toggleable == true) {
                filteredConfig[featureId] = JsonObject(currentRecord + ("enabled" to JsonPrimitive(true)))
            }
        }

        val configObj = JsonObject(filteredConfig)
        val counts = countConfigEntries(configObj, registry)
        return FilteredImport(
            share = ConfigShare(configObj, selectedSetups),
            featureCount = counts.features,
            settingCount = counts.settings,
            hudCount = counts.huds,
            shortcutCount = if (PortableSetup.SHORTCUTS in selectedSetups) raw.builtSetups.shortcuts.size else 0,
            hotkeyCount = if (PortableSetup.HOTKEYS in selectedSetups) raw.builtSetups.hotkeys.size else 0,
            buttonCount = if (PortableSetup.INVENTORY_BUTTONS in selectedSetups) raw.builtSetups.inventoryButtons.size else 0,
            waypointGroupCount = if (PortableSetup.WAYPOINT_GROUPS in selectedSetups) raw.builtSetups.waypointGroups.size else 0,
            unmappedCount = raw.unmapped.size,
            problems = raw.problems,
            oldModSwitches = OldModSwitchPlanner.selectedSwitches(
                switchPlans, selection, raw, registry, keepsOldButtons = raw.builtSetups.summary.any { it.section == PortableSetup.INVENTORY_BUTTONS && it.dropped > 0 },
            ),
            oldModSwitchesWithoutButtons = OldModSwitchPlanner.selectedSwitches(switchPlans, selection, raw, registry, keepsOldButtons = true),
        )
    }

    fun apply(
        inputs: List<SourceInput>,
        selection: ImportSelection,
        registry: FeatureRegistry,
        store: ConfigShareStore,
        options: ConvertOptions,
        beforeApply: (Set<PortableSetup>) -> Unit = {},
        undoSession: Any? = null,
        switchPlans: Map<SourceId, ModSwitchPlan> = emptyMap(),
    ): ImportApplySummary {
        val prepared = prepare(inputs, selection, registry, options, switchPlans)
        val mods = inputs.map { it.source.id }.filter { it in selection.mods }
        if (prepared.isEmpty) {
            return ImportApplySummary(mods, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, emptySet(), 0)
        }
        var pendingWork = prepared.oldModSwitches.takeIf { selection.turnOffOldMods }
        fun withPendingWork(existing: String?): String? =
            pendingWork?.let { OldModSwitchApplier.encode(OldModSwitchPlanner.mergePendingWork(existing, it)) } ?: existing
        var shortcutsAdded = 0
        var shortcutsSkipped = 0
        var hotkeysAdded = 0
        var hotkeysSkipped = 0
        var buttonsAdded = 0
        var buttonsSkipped = 0
        var waypointGroupsAdded = 0
        var waypointGroupsSkipped = 0

        val touched = store.importOverlay(
            overlay = prepared.share,
            mergeSetup = { section, existingText, incoming ->
                when (section) {
                    PortableSetup.SHORTCUTS -> {
                        val existing = existingText?.let(ShortcutRegistry::decodeAliases).orEmpty()
                        val added = ShortcutRegistry.decodeAliases(incoming.toString())
                        val merged = LinkedHashMap(existing)
                        for ((alias, cmd) in added) {
                            if (alias in existing) {
                                shortcutsSkipped++
                            } else {
                                merged[alias] = cmd
                                shortcutsAdded++
                            }
                        }
                        if (merged.isEmpty()) JsonNull else ShortcutRegistry.encodeAliases(merged)
                    }
                    PortableSetup.HOTKEYS -> {
                        val existing = existingText?.let(HotkeyCodec::decode).orEmpty()
                        val added = HotkeyCodec.decode(incoming.toString())
                        val merged = existing.toMutableList()
                        for (hk in added) {
                            val clashes = existing.any {
                                (it.key == hk.key && it.islands.isEmpty()) || (it.key == hk.key && it.command == hk.command)
                            }
                            if (clashes) {
                                hotkeysSkipped++
                            } else {
                                merged += hk
                                hotkeysAdded++
                            }
                        }
                        if (merged.isEmpty()) JsonNull else prettyJson.encodeToJsonElement(HotkeyFile(merged))
                    }
                    PortableSetup.INVENTORY_BUTTONS -> {
                        val existing = existingText?.let { prettyJson.decodeFromString<InventoryButtonFile>(it).buttons }.orEmpty()
                        val added = prettyJson.decodeFromString<InventoryButtonFile>(incoming.toString()).buttons
                        val merged = existing.toMutableList()
                        for (button in added) {
                            val clashes = merged.size >= InventoryButtonsLogic.MAX_BUTTONS ||
                                existing.any { it.anchor == button.anchor && it.x == button.x && it.y == button.y } ||
                                button in existing
                            if (clashes) {
                                if (button !in existing) pendingWork = prepared.oldModSwitchesWithoutButtons.takeIf { selection.turnOffOldMods }
                                buttonsSkipped++
                            } else {
                                merged += button
                                buttonsAdded++
                            }
                        }
                        if (merged.isEmpty()) JsonNull else prettyJson.encodeToJsonElement(InventoryButtonFile(merged))
                    }
                    PortableSetup.WAYPOINT_GROUPS -> {
                        val existing = existingText?.let { prettyJson.decodeFromString<WaypointGroupFile>(it).groups }.orEmpty()
                        val added = prettyJson.decodeFromString<WaypointGroupFile>(incoming.toString()).groups
                        val existingKeys = existing.mapTo(HashSet()) { it.island to it.name.trim().lowercase(Locale.ROOT) }
                        val merged = existing.toMutableList()
                        for (group in added) {
                            val key = group.island to group.name.trim().lowercase(Locale.ROOT)
                            if (key in existingKeys) {
                                waypointGroupsSkipped++
                            } else {
                                merged += group
                                waypointGroupsAdded++
                            }
                        }
                        if (merged.isEmpty()) JsonNull else prettyJson.encodeToJsonElement(WaypointGroupFile(merged))
                    }
                    else -> incoming
                }
            },
            beforeApply = beforeApply,
            undoSession = undoSession,
            pendingSwitches = if (pendingWork == null) null else ::withPendingWork,
        )

        return ImportApplySummary(
            mods = mods,
            features = prepared.featureCount,
            settings = prepared.settingCount,
            huds = prepared.hudCount,
            shortcutsAdded = shortcutsAdded,
            shortcutsSkipped = shortcutsSkipped,
            hotkeysAdded = hotkeysAdded,
            hotkeysSkipped = hotkeysSkipped,
            buttonsAdded = buttonsAdded,
            buttonsSkipped = buttonsSkipped,
            waypointGroupsAdded = waypointGroupsAdded,
            waypointGroupsSkipped = waypointGroupsSkipped,
            touchedSetups = touched,
            scheduledOldModSwitches = pendingWork?.totalSwitches() ?: 0,
        )
    }

    private fun failureReason(error: Exception): String {
        val detail = error.message?.trim()?.takeIf { it.isNotEmpty() }
        return detail ?: error::class.simpleName?.lowercase(Locale.ROOT) ?: "conversion failed"
    }

    private data class ConfigCounts(val features: Int, val settings: Int, val huds: Int)

    private fun countConfigEntries(config: JsonObject, registry: FeatureRegistry): ConfigCounts {
        var features = 0
        var settings = 0
        var huds = 0
        for ((featureId, element) in config) {
            val record = element as? JsonObject ?: continue
            var countedFeature = false
            var featureSettings = 0
            for (key in record.keys) {
                if (key == "enabled") {
                    features++
                    countedFeature = true
                } else if (gsmSetting(registry, "$featureId.$key")?.kind == SettingKind.HUD) {
                    huds++
                } else {
                    settings++
                    featureSettings++
                }
            }
            if (!countedFeature && featureSettings > 0) {
                features++
            }
        }
        return ConfigCounts(features, settings, huds)
    }
}
