package dev.gsm.command

import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import java.nio.file.Path
import java.util.Locale

internal class ShortcutRegistry(private val path: Path) {
    fun addAlias(name: String, command: String) = replaceAlias(null, name, command)

    @Synchronized
    fun replaceAlias(previousName: String?, name: String, command: String) {
        val key = aliasName(name)
        require(key != GSM_COMMAND) { "gsm is reserved" }
        val clean = requireNotNull(sanitizeCommand(command)) { "enter a command" }
        require(clean.length <= SharedConstants.MAX_USER_INPUT_COMMAND_LENGTH) { "command is too long" }
        val previous = previousName?.let(::aliasName)
        val aliases = readAliases()
        require(previous == null || previous in aliases) { "no alias $previous" }
        require(previous == null || previous == key || key !in aliases) { "alias $key already exists" }
        val kept = if (previous == null) aliases else aliases - previous
        saveAliases(kept + (key to clean))
    }

    @Synchronized
    fun removeAlias(name: String): Boolean {
        val key = aliasName(name)
        val aliases = readAliases()
        if (key !in aliases) return false
        saveAliases(aliases - key)
        return true
    }

    @Synchronized
    fun listAliases(): Map<String, String> = readAliases().toSortedMap()

    @Synchronized
    fun resolveAlias(name: String): String? {
        val key = aliasName(name)
        return if (key == GSM_COMMAND) null else readAliases()[key]
    }

    private fun readAliases(): Map<String, String> =
        JsonFiles.readRecoverable(path) { content, _ -> decodeAliases(content) }.orEmpty()

    private fun saveAliases(aliases: Map<String, String>) {
        val content = aliases.takeIf { it.isNotEmpty() }?.let {
            JsonFiles.prettyJson.encodeToString<Map<String, String>>(it.toSortedMap())
        }
        JsonFiles.writeOrDelete(path, "gsm-shortcuts-", content)
    }

    enum class Group { INSTANCE, WARP, PARTY, MENU }

    enum class AliasProblem { BAD_NAME, NO_COMMAND }

    data class Shortcut(val command: String, val group: Group)

    companion object {
        private const val GSM_COMMAND = "gsm"
        private val aliasPattern = Regex("[a-z0-9_-]+")
        private val activeCommands = ThreadLocal.withInitial { mutableSetOf<String>() }

        val builtIns: Map<String, Shortcut> = buildMap {
            val entrance = Shortcut("joininstance CATACOMBS_ENTRANCE", Group.INSTANCE)
            put("f0", entrance)
            put("entrance", entrance)
            val floors = listOf("ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN")
            floors.forEachIndexed { index, floor ->
                put("f${index + 1}", Shortcut("joininstance CATACOMBS_FLOOR_$floor", Group.INSTANCE))
            }
            floors.forEachIndexed { index, floor ->
                put("m${index + 1}", Shortcut("joininstance MASTER_CATACOMBS_FLOOR_$floor", Group.INSTANCE))
            }
            listOf("NORMAL", "HOT", "BURNING", "FIERY", "INFERNAL").forEachIndexed { index, tier ->
                put("t${index + 1}", Shortcut("joininstance KUUDRA_$tier", Group.INSTANCE))
            }
            put("pt", Shortcut("party transfer", Group.PARTY))
            put("allinv", Shortcut("party settings allinvite", Group.PARTY))
            put("dt", Shortcut("pc !dt", Group.PARTY))

            mapOf(
                "dh" to "dungeon_hub", "cn" to "nucleus", "ch" to "crystals",
                "ci" to "isle", "gd" to "garden", "rf" to "rift", "dw" to "mines",
                "forge" to "forge", "camp" to "camp", "bayou" to "bayou", "galatea" to "galatea",
            ).forEach { (alias, warp) -> put(alias, Shortcut("warp $warp", Group.WARP)) }

            mapOf(
                "wd" to "wardrobe", "eq" to "equipment", "bp" to "storage", "st" to "storage",
                "ec" to "enderchest", "ab" to "abiphone", "sacks" to "sacks",
                "loadouts" to "loadout",
            ).forEach { (alias, command) -> put(alias, Shortcut(command, Group.MENU)) }
        }

        fun normalizeName(name: String): String = name.trim().lowercase(Locale.ROOT)

        fun isValidName(name: String): Boolean = normalizeName(name).matches(aliasPattern)

        private fun aliasName(name: String): String {
            require(isValidName(name)) { "alias names use a-z 0-9 _ -" }
            return normalizeName(name)
        }

        fun decodeAliases(content: String): Map<String, String> {
            val aliases = JsonFiles.prettyJson.decodeFromString<Map<String, String>>(content)
            require(aliases.all { (name, command) -> name == aliasName(name) && command == sanitizeCommand(command) }) {
                "invalid shortcut aliases"
            }
            return aliases
        }

        fun problem(name: String, command: String): AliasProblem? = when {
            !isValidName(name) || normalizeName(name) == GSM_COMMAND -> AliasProblem.BAD_NAME
            sanitizeCommand(command) == null -> AliasProblem.NO_COMMAND
            else -> null
        }

        fun sanitizeCommand(command: String): String? = stripFormatting(command)
            .filterNot { it == '§' || it.isISOControl() }
            .trimStart { it == '/' || it.isWhitespace() }
            .trimEnd()
            .takeIf(String::isNotEmpty)

        fun sendServerCommand(command: String): Boolean {
            val clean = sanitizeCommand(command) ?: return false
            if (clean.length > SharedConstants.MAX_USER_INPUT_COMMAND_LENGTH) return false
            val connection = Minecraft.getInstance().player?.connection ?: return false
            val active = activeCommands.get()
            if (!active.add(clean)) return false
            return try {
                connection.sendCommand(clean)
                true
            } finally {
                active.remove(clean)
                if (active.isEmpty()) activeCommands.remove()
            }
        }
    }
}
