package dev.gsm.features.inventory

import dev.gsm.CoreShutdown
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.util.stripFormatting
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.UUID

internal interface ProfileData {
    fun flush()
}

internal class ProfileLink(
    val connection: () -> Int?,
    val level: () -> Int?,
    val read: () -> String?,
    val write: (String) -> Unit,
)

internal class ProfileScoped<S : Any>(
    private val label: String,
    private val account: () -> UUID?,
    private val link: ProfileLink? = null,
    private val open: (UUID, String) -> S,
) {
    private class Opened<S : Any>(val account: UUID, val profile: String, val value: S?)

    private var owner: UUID? = null
    private var profile: String? = null
    private var chatPinned = false
    private var confirmed = false
    private var tabFresh = false
    private var opened: Opened<S>? = null
    private val kept = mutableMapOf<Pair<UUID, String>, S>()
    private var linked: String? = null

    init {
        restore()
    }

    val key: String? get() = profile?.takeIf { owner != null && owner == account() }?.let { "$owner/$it" }

    val current: S? get() = load()

    val writable: S? get() = if (confirmed) load() else null

    fun writableFor(tabLines: List<String>): S? {
        val trusted = StorageProfile.fromTab(tabLines)?.let { it == profile } ?: tabFresh
        return if (trusted) writable else null
    }

    fun chat(line: String) {
        if (transfer.containsMatchIn(stripFormatting(line).trim())) return worldChanged()
        val name = StorageProfile.fromChat(line) ?: return
        follow(account() ?: return)
        chatPinned = true
        tabFresh = false
        confirm(name)
        remember()
    }

    fun tab(lines: List<String>) {
        follow(account() ?: return)
        val name = StorageProfile.fromTab(lines)
        if (name != null && (!chatPinned || name == profile)) confirm(name)
        tabFresh = confirmed && (name == null || name == profile)
        remember()
    }

    fun worldChanged() {
        confirmed = false
        tabFresh = false
        remember()
    }

    fun disconnected() {
        owner = null
        profile = null
        chatPinned = false
        confirmed = false
        tabFresh = false
        opened = opened?.takeIf { it.value != null }
        remember()
    }

    fun flush() {
        (opened?.value as? ProfileData)?.flush()
        kept.values.forEach { (it as ProfileData).flush() }
    }

    private fun follow(uuid: UUID) {
        if (uuid == owner) return
        owner = uuid
        profile = null
        chatPinned = false
        confirmed = false
        tabFresh = false
    }

    private fun confirm(name: String) {
        profile = name
        confirmed = true
        opened = opened?.takeIf { it.value != null }
        load()
    }

    private fun load(): S? {
        val name = profile ?: return null
        val uuid = account()?.takeIf { it == owner } ?: return null
        opened?.takeIf { it.account == uuid && it.profile == name }?.let { return it.value }
        flush()
        opened?.let { old -> if (old.value is ProfileData) kept[old.account to old.profile] = old.value }
        val value = kept.remove(uuid to name) ?: try {
            open(uuid, name)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException && error !is IllegalArgumentException) throw error
            logger.warn("Could not open {} for profile {}", label, name, error)
            null
        }
        opened = Opened(uuid, name, value)
        return value
    }

    private fun restore() {
        val link = link ?: return
        val connection = link.connection() ?: return
        val saved = link.read()?.split('|')?.takeIf { it.size == 6 && it[0] == connection.toString() } ?: return
        owner = saved[2].takeIf(String::isNotEmpty)?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return
        profile = saved[3].takeIf(String::isNotEmpty)
        chatPinned = saved[4].toBoolean()
        confirmed = profile != null && saved[5].toBoolean() && saved[1] == link.level().toString()
        linked = saved.joinToString("|")
    }

    private fun remember() {
        val link = link ?: return
        val connection = link.connection() ?: return
        val state = listOf(connection, link.level(), owner ?: "", profile.orEmpty(), chatPinned, confirmed).joinToString("|")
        if (state == linked) return
        linked = state
        link.write(state)
    }

    companion object {
        private const val PRIORITY = 1_000
        private const val SHARE_KEY = "gsm:profile"
        private val logger = LoggerFactory.getLogger(ProfileScoped::class.java)
        private val transfer = Regex("""^Sending (?:you )?to \S""")
        private val liveLink = ProfileLink(
            connection = { Minecraft.getInstance()?.connection?.let(System::identityHashCode) },
            level = { Minecraft.getInstance()?.level?.let(System::identityHashCode) },
            read = { FabricLoader.getInstance().objectShare.get(SHARE_KEY) as? String },
            write = { FabricLoader.getInstance().objectShare.put(SHARE_KEY, it) },
        )

        fun <S : Any> tracked(label: String, open: (UUID, String) -> S): ProfileScoped<S> {
            val scoped = ProfileScoped(label, { Minecraft.getInstance().player?.uuid }, liveLink, open)
            GsmMod.events.subscribe<ChatMessageEvent>(PRIORITY) { event ->
                if (!event.actionbar && GsmMod.skyBlock.onHypixel) scoped.chat(event.plain)
            }
            GsmMod.events.subscribe<TabListUpdateEvent>(PRIORITY) { scoped.tab(it.lines) }
            GsmMod.events.subscribe<WorldChangeEvent>(PRIORITY) { if (it.previous !== it.current) scoped.worldChanged() }
            GsmMod.events.subscribe<ServerDisconnectEvent>(PRIORITY) { scoped.disconnected() }
            CoreShutdown.onStop(scoped::flush)
            return scoped
        }
    }
}
