package dev.gsm.features.general.configimport

import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.settings.PortableSetup
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal data class ValueDiff(
    val turnedOff: Set<String>,
    val unexpected: Set<String>,
)

internal data class PlannedSwitch(
    val location: List<LocationSegment>,
    val offset: Int,
    val paths: Set<String>,
)

internal data class PlannedFileSwitches(
    val relativePath: String,
    val displayPath: String,
    val switches: List<PlannedSwitch>,
) {
    val locations: List<List<LocationSegment>> get() = switches.map { it.location }
    val offsets: List<Int> get() = switches.map { it.offset }
    val plannedPaths: Set<String> get() = switches.flatMapTo(LinkedHashSet()) { it.paths }
}

internal data class ModSwitchPlan(
    val mod: SourceId,
    val files: List<PlannedFileSwitches>,
    val turnOffCount: Int,
    val stayOnCount: Int,
)

internal object OldModSwitchPlanner {
    fun portedPaths(
        source: ConfigSource,
        values: Map<String, Any?>,
        applied: List<AppliedRule>,
    ): Set<String> {
        val out = LinkedHashSet<String>()
        for (rule in applied) {
            if (rule.mod != source.id || source.staysOnInOldMod(rule.from)) continue
            val primitive = rule.value as? JsonPrimitive ?: continue
            if (primitive.isString || primitive.booleanOrNull != true) continue
            if (values[rule.from] == true) out.add(rule.from)
        }
        return out
    }

    fun diffValues(before: Map<String, Any?>, after: Map<String, Any?>): ValueDiff {
        val turnedOff = LinkedHashSet<String>()
        val unexpected = LinkedHashSet<String>()
        val matchedDormant = HashSet<String>()
        for ((key, beforeVal) in before) {
            if (after.containsKey(key)) {
                val afterVal = after[key]
                if (!JsonPositionParser.deepEquals(beforeVal, afterVal)) {
                    if (beforeVal == true && afterVal == false) {
                        turnedOff.add(key)
                    } else {
                        unexpected.add(key)
                    }
                }
            } else {
                val dormantKey = "off:$key"
                val slash = key.indexOf('/')
                val parent = if (slash > 0) key.substring(0, slash) else null
                if (
                    parent != null &&
                    before[parent] == true &&
                    after[parent] == false &&
                    !before.containsKey(dormantKey) &&
                    after.containsKey(dormantKey)
                ) {
                    matchedDormant.add(dormantKey)
                    val afterVal = after[dormantKey]
                    if (!JsonPositionParser.deepEquals(beforeVal, afterVal)) {
                        if (beforeVal == true && afterVal == false) {
                            turnedOff.add(key)
                        } else {
                            unexpected.add(key)
                        }
                    }
                } else {
                    unexpected.add(key)
                }
            }
        }
        for (key in after.keys) {
            if (!before.containsKey(key) && key !in matchedDormant) {
                unexpected.add(key)
            }
        }
        return ValueDiff(turnedOff, unexpected)
    }

    fun planForMod(
        source: ConfigSource,
        files: List<ScannedFile>,
        mergedValues: Map<String, Any?>,
        conversion: ConversionResult,
        registry: FeatureRegistry,
    ): ModSwitchPlan {
        val unmapped = conversion.unmapped.filter { it.mod == source.id }.map { it.path }
        val ported = portedPaths(source, mergedValues, conversion.applied)
        if (ported.isEmpty()) {
            return ModSwitchPlan(source.id, emptyList(), 0, unmapped.size)
        }
        val plannedFiles = mutableListOf<PlannedFileSwitches>()
        for (file in files) {
            if (file.fromDrop) continue
            val relPath = file.configRelativePath() ?: continue
            planFile(source, file, relPath, ported, registry)?.let(plannedFiles::add)
        }
        val turnOffCount = plannedFiles.sumOf { it.locations.size }
        val plannedPaths = plannedFiles.flatMapTo(HashSet()) { it.plannedPaths }
        val stayOnCount = unmapped.count { path -> source.ownerSwitches(path).none(plannedPaths::contains) }
        return ModSwitchPlan(source.id, plannedFiles, turnOffCount, stayOnCount)
    }

    fun takenOverPaths(
        mod: SourceId, conversion: ConversionResult, registry: FeatureRegistry, lostFeatures: Set<String> = emptySet(),
    ): Set<String> {
        val leftOut = conversion.problems.filter { it.mod == mod && it.to.isEmpty() }.mapTo(HashSet()) { it.from }
        return conversion.applied
            .filter { it.mod == mod && it.value == JsonPrimitive(true) && it.from !in leftOut }
            .groupBy({ it.from }, { it.to })
            .filterValues { targets -> targets.none(lostFeatures::contains) && targets.all { runsInGsm(conversion.config, it, registry) } }
            .keys
    }

    private fun runsInGsm(config: JsonObject, target: String, registry: FeatureRegistry): Boolean {
        val (featureId, setting, entry) = ruleTarget(target)
        val record = config[featureId] as? JsonObject ?: return false
        val value = record[setting ?: "enabled"]
        val on = if (entry == null) value == JsonPrimitive(true) else (value as? JsonArray)?.contains(JsonPrimitive(entry)) == true
        if (!on) return false
        val importedSwitch = record["enabled"] ?: return registry[featureId]?.enabled == true
        return importedSwitch == JsonPrimitive(true)
    }

    fun selectedSwitches(
        plans: Map<SourceId, ModSwitchPlan>,
        selection: ImportSelection,
        conversion: ConversionResult,
        registry: FeatureRegistry,
        keepsOldButtons: Boolean = false,
    ): PendingSwitchWork? {
        if (ImportPart.SETTINGS !in selection.parts) return null
        val lostFeatures = buildSet {
            fun leftBehind(part: ImportPart, section: PortableSetup) = part !in selection.parts && section in conversion.setups
            if (leftBehind(ImportPart.SHORTCUTS, PortableSetup.SHORTCUTS)) add("command_aliases")
            if (leftBehind(ImportPart.HOTKEYS, PortableSetup.HOTKEYS)) add("command_hotkeys")
            if (keepsOldButtons || leftBehind(ImportPart.INVENTORY_BUTTONS, PortableSetup.INVENTORY_BUTTONS)) add("inventory_buttons")
        }
        val byPath = LinkedHashMap<String, LinkedHashSet<List<LocationSegment>>>()
        for (modId in selection.mods) {
            val plan = plans[modId] ?: continue
            val takenOver = takenOverPaths(modId, conversion, registry, lostFeatures)
            for (file in plan.files) {
                val locations = file.switches.filter { takenOver.containsAll(it.paths) }.map { it.location }
                if (locations.isEmpty()) continue
                byPath.getOrPut(file.relativePath) { LinkedHashSet() }.addAll(locations)
            }
        }
        if (byPath.isEmpty()) return null
        val pendingFiles = byPath.entries.map { (path, locs) -> PendingFileSwitches(path, locs.toList()) }
        return PendingSwitchWork(PENDING_SWITCH_VERSION, pendingFiles)
    }

    fun mergePendingWork(existingJson: String?, incoming: PendingSwitchWork): PendingSwitchWork {
        val existing = existingJson?.let(OldModSwitchApplier::decode)
        if (existing == null || existing.files.isEmpty()) return incoming
        val byPath = LinkedHashMap<String, LinkedHashSet<List<LocationSegment>>>()
        for (file in existing.files) {
            byPath.getOrPut(file.path) { LinkedHashSet() }.addAll(file.locations)
        }
        for (file in incoming.files) {
            byPath.getOrPut(file.path) { LinkedHashSet() }.addAll(file.locations)
        }
        val merged = byPath.entries
            .filter { it.value.isNotEmpty() }
            .map { (path, locs) -> PendingFileSwitches(path, locs.toList()) }
        return PendingSwitchWork(PENDING_SWITCH_VERSION, merged)
    }

    private fun planFile(
        source: ConfigSource,
        file: ScannedFile,
        relativePath: String,
        ported: Set<String>,
        registry: FeatureRegistry,
    ): PlannedFileSwitches? {
        val parsed = JsonPositionParser.parse(file.text) ?: return null
        val materialized = JsonPositionParser.materialize(parsed)
        if (materialized.trueLiterals.isEmpty()) return null
        val engineTree = try {
            parseLenient(file.text)
        } catch (_: Exception) {
            return null
        }
        if (!JsonPositionParser.deepEquals(materialized.tree, engineTree)) return null
        val baseReading = try {
            source.read(SourceFile(file.path, engineTree), registry)
        } catch (_: Exception) {
            return null
        } ?: return null
        if (!baseReading.inUse) return null
        val activePorted = baseReading.values.entries
            .filter { (path, value) -> value == true && path in ported }
            .map { it.key }
        if (activePorted.isEmpty()) return null

        val literals = materialized.trueLiterals
        val chosen = mutableListOf<TrueLiteral>()
        val chosenPaths = mutableListOf<Set<String>>()

        fun probeSingle(literal: TrueLiteral) {
            literal.set(false)
            val probed = try {
                source.read(SourceFile(file.path, materialized.tree), registry)
            } catch (_: Exception) {
                null
            }
            literal.set(true)
            if (probed == null) return
            val diff = diffValues(baseReading.values, probed.values)
            if (
                diff.unexpected.isEmpty() &&
                diff.turnedOff.isNotEmpty() &&
                diff.turnedOff.all { it in ported } &&
                JsonPositionParser.resolve(parsed, literal.location) == literal.offset
            ) {
                chosen += literal
                chosenPaths += diff.turnedOff
            }
        }

        fun probeRange(lo: Int, hi: Int) {
            if (hi - lo <= 1) {
                if (lo < hi) probeSingle(literals[lo])
                return
            }
            for (i in lo until hi) literals[i].set(false)
            val probed = try {
                source.read(SourceFile(file.path, materialized.tree), registry)
            } catch (_: Exception) {
                null
            }
            for (i in lo until hi) literals[i].set(true)
            if (probed != null && activePorted.all { path -> probed.values[path] == true }) {
                return
            }
            val mid = (lo + hi) ushr 1
            probeRange(lo, mid)
            probeRange(mid, hi)
        }

        if (literals.size <= 16) {
            for (literal in literals) probeSingle(literal)
        } else {
            probeRange(0, literals.size)
        }
        if (chosen.isEmpty()) return null

        for (literal in chosen) literal.set(false)
        val combined = try {
            source.read(SourceFile(file.path, materialized.tree), registry)
        } catch (_: Exception) {
            null
        }
        for (literal in chosen) literal.set(true)
        if (combined == null) return null

        val combinedDiff = diffValues(baseReading.values, combined.values)
        if (combinedDiff.unexpected.isNotEmpty() || combinedDiff.turnedOff != chosenPaths.flatMapTo(HashSet()) { it }) {
            return null
        }
        return PlannedFileSwitches(
            relativePath = relativePath,
            displayPath = file.path,
            switches = chosen.mapIndexed { index, literal -> PlannedSwitch(literal.location, literal.offset, chosenPaths[index]) },
        )
    }
}
