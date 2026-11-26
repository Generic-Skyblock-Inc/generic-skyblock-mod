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

internal class ClickGuiLayoutStore(private val path: Path) {
    private var readFailure: IOException? = null

    fun load(): Map<Category, ClickGuiPanelPosition> {
        readFailure = null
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
                            logger.warn("Invalid GSM ClickGUI panel $name", error)
                        }
                    }
                }
            }.orEmpty()
        } catch (error: CharacterCodingException) {
            logger.warn("Invalid GSM ClickGUI layout encoding", error)
            emptyMap()
        } catch (error: IOException) {
            logger.warn("Could not read GSM ClickGUI layout", error)
            readFailure = error
            emptyMap()
        } catch (error: IllegalArgumentException) {
            logger.warn("Invalid GSM ClickGUI layout", error)
            emptyMap()
        }
    }

    fun save(panels: Map<Category, ClickGuiPanelPosition>) {
        readFailure?.let { throw IOException("ClickGUI layout could not be recovered", it) }
        val positions: Map<String, ClickGuiPanelPosition> = panels.mapKeys { it.key.name }.toSortedMap()
        JsonFiles.writeAtomic(path, "gsm-ui-", prettyJson.encodeToString(positions))
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ClickGuiLayoutStore::class.java)
    }
}
