package dev.gsm

import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.ColorSetting
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingKind
import dev.gsm.core.config.SliderSetting
import dev.gsm.features.settings.ConfigShareCodec
import dev.gsm.features.settings.ConfigShareStore
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.minecraft.SharedConstants
import net.minecraft.server.Bootstrap
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.math.abs
import kotlin.test.assertEquals

class ConverterProbe {
    private val kindNames = mapOf(
        SettingKind.TOGGLE to "toggle", SettingKind.SLIDER to "slider", SettingKind.DROPDOWN to "dropdown",
        SettingKind.COLOR to "color", SettingKind.KEYBIND to "keybind", SettingKind.TEXT to "text",
        SettingKind.MULTI_SELECT to "multi", SettingKind.HUD to "hud",
    )

    @Test
    fun `write catalogue`() {
        val target = System.getProperty("gsm.converter.catalogue")
        assumeTrue(target != null)
        val catalogue = buildJsonObject {
            putJsonArray("features") {
                for (feature in GsmMod.features.features.sortedBy { it.id }) add(buildJsonObject {
                    put("id", feature.id)
                    put("name", feature.name)
                    put("description", feature.description)
                    put("category", feature.category.name)
                    put("defaultEnabled", feature.defaultEnabled)
                    put("toggleable", feature.toggleable)
                    putJsonArray("settings") {
                        for (setting in feature.settings.filterIsInstance<Setting<*>>()) add(buildJsonObject {
                            put("id", setting.id)
                            put("name", setting.name)
                            put("kind", kindNames.getValue(setting.kind))
                            setting.group?.let { put("group", it) }
                            if (setting.description.isNotEmpty()) put("description", setting.description)
                            put("default", setting.encodeDefault(prettyJson))
                            if (setting is SliderSetting) {
                                putJsonArray("range") {
                                    add(setting.range.start)
                                    add(setting.range.endInclusive)
                                }
                                if (setting.step > 0) put("step", setting.step)
                            }
                            if (setting is ChoiceSetting<*>) put("options", buildJsonArray { setting.options.forEach { add(it) } })
                            if (setting is ColorSetting) put("alpha", setting.alpha)
                            if (setting.localOnly) put("local", true)
                        })
                    }
                })
            }
        }
        Files.writeString(Path.of(target), prettyJson.encodeToString(JsonObject.serializer(), catalogue) + "\n")
    }

    @Test
    fun `converted share codes import and every value sticks`() {
        val source = System.getProperty("gsm.converter.verify")
        assumeTrue(source != null)
        val registry = GsmMod.features
        val report = StringBuilder()
        var failures = 0
        val codes = Path.of(source).listDirectoryEntries().filter { it.extension == "txt" }.sortedBy { it.name }
        assumeTrue(codes.isNotEmpty())
        for (file in codes) {
            val text = Files.readString(file)
            val paths = GsmPaths(Files.createTempDirectory("gsm-converter-probe"))
            val config = ConfigManager(registry, paths.configFile, paths.localConfigFile)
            config.load()
            val share = try {
                ConfigShareCodec.decode(text)
            } catch (error: Exception) {
                failures++
                report.appendLine("${file.name}: decode threw ${error::class.simpleName}: ${error.message}")
                continue
            }
            try {
                ConfigShareStore(config, paths).import(text)
            } catch (error: Exception) {
                failures++
                report.appendLine("${file.name}: import threw ${error::class.simpleName}: ${error.message} ${error.cause?.message.orEmpty()}")
                continue
            }
            var checked = 0
            var differing = 0
            for ((featureId, record) in share.config - "_defaults") {
                val feature = registry[featureId]
                if (feature == null) {
                    differing++
                    report.appendLine("${file.name}: no feature $featureId")
                    continue
                }
                for ((key, value) in record.jsonObject) {
                    checked++
                    if (key == "enabled") {
                        if (feature.enabled.toString() != (value as JsonPrimitive).content) {
                            differing++
                            report.appendLine("${file.name}: $featureId.enabled wanted $value got ${feature.enabled}")
                        }
                        continue
                    }
                    val setting = feature.settings.filterIsInstance<Setting<*>>().firstOrNull { it.id == key }
                    if (setting == null) {
                        differing++
                        report.appendLine("${file.name}: no setting $featureId.$key")
                        continue
                    }
                    val actual = setting.encode(prettyJson)
                    if (!same(value, actual)) {
                        differing++
                        report.appendLine("${file.name}: $featureId.$key (${setting.kind}) wanted $value got $actual")
                    }
                }
            }
            val kept = share.setups.filterValues { it != JsonNull }.keys.map { it.id }
            val dropped = share.setups.filterValues { it == JsonNull }.keys.map { it.id }
            for (section in share.setups.keys.filter { it.id in kept }) {
                if (Files.notExists(section.resolve(paths))) {
                    differing++
                    report.appendLine("${file.name}: setup ${section.id} was not written")
                }
            }
            failures += differing
            report.appendLine("${file.name}: imported, $checked values checked, $differing differ, setups kept $kept, emptied $dropped")
            registry.features.forEach(config::resetFeature)
        }
        Files.writeString(Path.of(source).resolve("import-report.log"), report.toString())
        assertEquals(0, failures, report.toString())
    }

    private fun same(expected: JsonElement, actual: JsonElement): Boolean = when (expected) {
        is JsonObject -> actual is JsonObject && expected.all { (key, value) -> actual[key]?.let { same(value, it) } == true }
        is JsonArray -> actual is JsonArray && expected.map { it.toString() }.toSet() == actual.map { it.toString() }.toSet()
        is JsonPrimitive -> actual is JsonPrimitive && expected.isString == actual.isString && run {
            val wanted = expected.doubleOrNull
            val got = actual.doubleOrNull
            if (!expected.isString && wanted != null && got != null) abs(wanted - got) < 1e-4 else expected.content == actual.content
        }
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun registerFeatures() {
            SharedConstants.tryDetectVersion()
            Bootstrap.bootStrap()
            GeneratedGsmRegistry.features().forEach(GsmMod.features::register)
        }
    }
}
