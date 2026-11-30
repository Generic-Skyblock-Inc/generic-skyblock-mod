package dev.gsm.ui.screen

import dev.gsm.core.feature.Category
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path

@Serializable
internal data class ClickGuiPanelPosition(
    val x: Float,
    val y: Float,
    val collapsed: Boolean = false,
    val positioned: Boolean = true,
) {
    init {
        require(x.isFinite() && y.isFinite())
    }
}

internal class ClickGuiLayoutStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)
    private var readFailure: IOException? = null
    private var corrupt = false

    fun load(): Map<Category, ClickGuiPanelPosition> {
        readFailure = null
        corrupt = false
        return try {
            JsonFiles.readRecoverable(path) { content, markCorrupt ->
                val positions = prettyJson.parseToJsonElement(content) as? JsonObject
                    ?: throw SerializationException("ClickGUI layout must be a JSON object")
                buildMap {
                    for ((name, position) in positions) {
                        val category = Category.entries.find { it.name == name } ?: continue
                        try {
                            put(category, prettyJson.decodeFromJsonElement<ClickGuiPanelPosition>(position))
                        } catch (error: IllegalArgumentException) {
                            markCorrupt()
                            corrupt = true
                            logger.warn("Invalid GSM ClickGUI panel $name", error)
                        }
                    }
                }
            }.orEmpty()
        } catch (error: CharacterCodingException) {
            corrupt = true
            logger.warn("Invalid GSM ClickGUI layout encoding", error)
            emptyMap()
        } catch (error: IOException) {
            logger.warn("Could not read GSM ClickGUI layout", error)
            readFailure = error
            emptyMap()
        } catch (error: SecurityException) {
            logger.warn("Could not access GSM ClickGUI layout", error)
            readFailure = IOException("ClickGUI layout is inaccessible", error)
            emptyMap()
        } catch (error: IllegalArgumentException) {
            corrupt = true
            logger.warn("Invalid GSM ClickGUI layout", error)
            emptyMap()
        }
    }

    fun save(panels: Map<Category, ClickGuiPanelPosition>) {
        readFailure?.let { throw IOException("ClickGUI layout could not be recovered", it) }
        if (panels.isEmpty() && corrupt) throw IOException("clickgui layout could not be recovered")
        val positions: Map<String, ClickGuiPanelPosition> = panels.mapKeys { it.key.name }.toSortedMap()
        val content = positions.takeIf { it.isNotEmpty() }?.let { prettyJson.encodeToString(it) }
        JsonFiles.writeOrDelete(path, "gsm-ui-", content)
        corrupt = false
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ClickGuiLayoutStore::class.java)
    }
}
