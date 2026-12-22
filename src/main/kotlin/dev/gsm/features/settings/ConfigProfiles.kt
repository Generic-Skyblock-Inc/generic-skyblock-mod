package dev.gsm.features.settings

import dev.gsm.core.config.ConfigManager
import dev.gsm.util.JsonStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path
import java.util.UUID

@Serializable
internal data class ConfigProfile(val id: String, val name: String, val config: JsonObject)

@Serializable
internal data class ConfigProfileFile(val profiles: List<ConfigProfile>)

internal class ConfigProfiles(private val config: ConfigManager, private val shares: ConfigShareStore, path: Path) {
    private val store = object : JsonStore<ConfigProfileFile>(
        path, "gsm-profiles-", ConfigProfileFile.serializer(), ConfigProfileFile(emptyList()), { it.profiles.isEmpty() },
    ) {
        override fun validate(value: ConfigProfileFile) =
            require(value.profiles.distinctBy(ConfigProfile::id).size == value.profiles.size) { "two config profiles share an id" }
    }
    val activeId: String? get() = config.activeProfile

    fun list(): List<ConfigProfile> = synchronized(config) {
        try {
            store.load().profiles
        } catch (error: IllegalArgumentException) {
            startFresh(error)
        } catch (error: CharacterCodingException) {
            startFresh(error)
        }
    }

    fun named(name: String): ConfigProfile {
        val wanted = clean(name)
        val saved = list()
        return requireNotNull(saved.firstOrNull { it.name == wanted } ?: saved.firstOrNull { it.name.equals(wanted, ignoreCase = true) }) {
            "no config profile called $wanted"
        }
    }

    fun create(name: String): ConfigProfile = synchronized(config) {
        val saved = withLiveSettings(list())
        requireRoom(saved)
        val profile = ConfigProfile(newId(saved), freeName(name, saved), liveSettings())
        write(saved + profile)
        activate(profile.id, saved)
        profile
    }

    fun switch(id: String): ConfigProfile = synchronized(config) {
        val saved = list()
        val target = saved.find(id)
        require(id != activeId) { "${target.name} is already active" }
        requireKnown(target)
        write(withLiveSettings(saved))
        shares.switchProfile(id, target.config)
        target
    }

    fun rename(id: String, name: String): ConfigProfile = synchronized(config) {
        val saved = list()
        val renamed = saved.find(id).copy(name = freeName(name, saved.filterNot { it.id == id }))
        write(saved.map { if (it.id == id) renamed else it })
        renamed
    }

    fun duplicate(id: String): ConfigProfile = synchronized(config) {
        val saved = withLiveSettings(list())
        val source = saved.find(id)
        requireRoom(saved)
        val copy = source.copy(id = newId(saved), name = copyName(source.name, saved))
        write(saved.flatMap { if (it.id == id) listOf(it, copy) else listOf(it) })
        copy
    }

    fun delete(id: String): ConfigProfile = synchronized(config) {
        val saved = list()
        val removed = saved.find(id)
        write(saved - removed)
        if (id == activeId) activate(null, saved)
        shares.forgetProfile(id)
        removed
    }

    fun undo(beforeApply: (Set<PortableSetup>) -> Unit = {}): Set<PortableSetup> = synchronized(config) {
        if (shares.undoLeavesProfile) write(withLiveSettings(list()))
        shares.undo(beforeApply)
    }

    private fun requireRoom(profiles: List<ConfigProfile>) =
        require(profiles.size < MAX_PROFILES) { "$MAX_PROFILES config profiles max" }

    private fun write(profiles: List<ConfigProfile>) = store.save(ConfigProfileFile(profiles))

    private fun requireKnown(profile: ConfigProfile) =
        require(!config.isNewer(profile.config)) { "${profile.name} was saved by a newer gsm version, update gsm to use it" }

    private fun activate(id: String?, before: List<ConfigProfile>) {
        val previous = config.activeProfile
        config.activeProfile = id
        if (config.save()) return
        config.activeProfile = previous
        val error = IOException(config.lastSaveError ?: "couldnt save config")
        try {
            write(before)
        } catch (restoreError: IOException) {
            error.addSuppressed(restoreError)
        }
        throw error
    }

    private fun withLiveSettings(profiles: List<ConfigProfile>): List<ConfigProfile> {
        val active = profiles.firstOrNull { it.id == activeId } ?: return profiles
        requireKnown(active)
        val live = active.copy(config = liveSettings())
        return profiles.map { if (it === active) live else it }
    }

    private fun liveSettings(): JsonObject {
        require(!config.loadFailed) { "reload the config before using profiles" }
        return ConfigShareCodec.configObject(config.exportText())
    }

    private fun startFresh(error: Exception): List<ConfigProfile> {
        logger.warn("Config profiles were corrupt, starting fresh", error)
        return emptyList()
    }

    private fun List<ConfigProfile>.find(id: String): ConfigProfile =
        requireNotNull(firstOrNull { it.id == id }) { "that config profile is gone" }

    private fun newId(taken: List<ConfigProfile>): String =
        generateSequence { UUID.randomUUID().toString().take(ID_LENGTH) }.first { id -> id != activeId && taken.none { it.id == id } }

    companion object {
        const val MAX_PROFILES = 20
        const val MAX_NAME_LENGTH = 32
        private const val ID_LENGTH = 8
        private val spaces = Regex("\\s+")
        private val copySuffix = Regex(" copy( \\d+)?$")
        private val logger = LoggerFactory.getLogger(ConfigProfiles::class.java)

        private fun clean(name: String): String = name.replace(spaces, " ").filterNot { it.isISOControl() || it == '§' }.trim()

        private fun freeName(name: String, taken: List<ConfigProfile>): String {
            val wanted = clean(name)
            require(wanted.isNotEmpty()) { "give the config profile a name" }
            require(wanted.codePointCount(0, wanted.length) <= MAX_NAME_LENGTH) { "names can have $MAX_NAME_LENGTH characters at most" }
            require(taken.none { it.name.equals(wanted, ignoreCase = true) }) { "$wanted already exists" }
            return wanted
        }

        private fun copyName(name: String, taken: List<ConfigProfile>): String {
            val base = name.replace(copySuffix, "")
            return generateSequence(1) { it + 1 }.map { number ->
                val suffix = if (number == 1) " copy" else " copy $number"
                val room = minOf(MAX_NAME_LENGTH - suffix.length, base.codePointCount(0, base.length))
                base.substring(0, base.offsetByCodePoints(0, room)).trimEnd() + suffix
            }.first { candidate -> taken.none { it.name.equals(candidate, ignoreCase = true) } }
        }
    }
}
