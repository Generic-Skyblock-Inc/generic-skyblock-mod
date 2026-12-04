package dev.gsm.features.rift

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor

internal object RiftLogic {
    enum class Area(private val sidebarName: String) {
        MIRRORVERSE("Mirrorverse"),
        STILLGORE_CHATEAU("Stillgore Ch"),
        COLOSSEUM("Colosseum"),
        DREADFARM("Dreadfarm"),
        WEST_VILLAGE("West Village"),
        LIVING_CAVE("Living Cave"),
        LIVING_STILLNESS("Living Stillness");

        companion object {
            fun of(area: String?): Area? {
                val name = area?.trim() ?: return null
                return entries.firstOrNull { name.startsWith(it.sidebarName, ignoreCase = true) }
            }
        }
    }

    enum class EffigyState { STANDING, BROKEN }

    data class TextSegment(val text: String, val rgb: Int?)

    const val BLOBBERCYST_NAME = "Blobbercyst "
    const val MANIA_TAG = "MANIA"
    private const val EFFIGY_HEART = '⧯'
    private const val EFFIGIES_LABEL = "Effigies:"
    private const val STANDING_RGB = 0xAAAAAA
    private const val BROKEN_RGB = 0xFF5555
    private val soulFoundMessages = setOf("SOUL! You unlocked an Enigma Soul!", "You have already found that Enigma Soul!")

    fun isSoulFound(message: String): Boolean = message.trim() in soulFoundMessages

    fun isEffigyLine(plain: String): Boolean = plain.trim().startsWith(EFFIGIES_LABEL)

    fun effigyStates(segments: List<TextSegment>): List<EffigyState>? {
        val labelStart = segments.joinToString("") { it.text }.indexOf(EFFIGIES_LABEL)
        if (labelStart < 0) return null
        val labelEnd = labelStart + EFFIGIES_LABEL.length
        val states = mutableListOf<EffigyState>()
        var offset = 0
        for (segment in segments) {
            segment.text.forEachIndexed { index, char ->
                if (offset + index >= labelEnd && char == EFFIGY_HEART) states += effigyState(segment.rgb) ?: return null
            }
            offset += segment.text.length
        }
        return states.takeIf { it.size == RiftLocations.bloodEffigies.size }
    }

    private fun effigyState(rgb: Int?): EffigyState? = when (rgb) {
        STANDING_RGB -> EffigyState.STANDING
        BROKEN_RGB -> EffigyState.BROKEN
        else -> null
    }

    fun standingEffigies(states: List<EffigyState>): List<Position> =
        RiftLocations.bloodEffigies.filterIndexed { index, _ -> states.getOrNull(index) == EffigyState.STANDING }

    fun needsHealing(health: Float, thresholdHearts: Double): Boolean = health > 0f && health <= thresholdHearts * 2

    object CraftingRoom {
        private const val MIN_X = -117.0
        private const val MAX_X = -108.0
        private const val MIN_Y = 51.0
        private const val MAX_Y = 58.0
        private const val MIN_Z = -128.0
        private const val MAX_Z = -106.0
        private const val MIRROR_Z = -116.5

        fun contains(x: Double, y: Double, z: Double): Boolean =
            x in MIN_X..MAX_X && y in MIN_Y..MAX_Y && z in MIN_Z..MAX_Z

        fun mirroredZ(z: Double): Double? = if (z <= MIRROR_Z) 2 * MIRROR_Z - z else null
    }

    object DanceRoom {
        private const val MIN_X = -267.0
        private const val MAX_X = -260.0
        private const val MIN_Y = 32.0
        private const val MAX_Y = 40.0
        private const val MIN_Z = -110.0
        private const val MAX_Z = -102.0
        private const val TOLERANCE = 0.01f
        private const val SUCCESS_SOUND = "minecraft:block.note_block.bass"
        private const val BURP_SOUND = "minecraft:entity.player.burp"
        private const val LEVEL_UP_SOUND = "minecraft:entity.player.levelup"
        private const val BURP_FAIL_VOLUME = 0.8f
        private const val LEVEL_UP_FAIL_PITCH = 1.8412699f
        private val successPitches = listOf(0.6984127f, 0.52380955f)

        enum class Cue { SUCCESS, FAIL }

        @Serializable
        private data class InstructionsJson(val instructions: List<String>)

        fun parse(content: String): List<String> {
            val instructions = SkyHanniRepo.json.decodeFromString<InstructionsJson>(content).instructions
                .map { it.trim() }.filter { it.isNotEmpty() }
            require(instructions.isNotEmpty()) { "No dance room instructions" }
            return instructions
        }

        fun contains(x: Double, y: Double, z: Double): Boolean =
            x in MIN_X..MAX_X && y in MIN_Y..MAX_Y && z in MIN_Z..MAX_Z

        fun cue(sound: String, pitch: Float, volume: Float): Cue? = when {
            sound == SUCCESS_SOUND && near(volume, 1f) && successPitches.any { near(pitch, it) } -> Cue.SUCCESS
            sound == BURP_SOUND && near(volume, BURP_FAIL_VOLUME) -> Cue.FAIL
            sound == LEVEL_UP_SOUND && near(volume, 1f) && near(pitch, LEVEL_UP_FAIL_PITCH) -> Cue.FAIL
            else -> null
        }

        fun describe(instruction: String): String = instruction.split(' ').filter { it.isNotEmpty() }
            .joinToString(" + ") { word -> word.replaceFirstChar { it.uppercase() } }

        private fun near(value: Float, target: Float): Boolean = abs(value - target) <= TOLERANCE
    }

    object EnigmaSoulMenu {
        private const val TITLE_SUFFIX = "Enigma Souls"
        private const val MISSING_LORE = "✖ Not completed yet!"
        private const val KNOWN_SOUL_RANGE = 5.0
        private val soulName = Regex("""^(?:✔ )?Enigma: (.+)$""")
        private val areaLine = Regex("""^To Rift Guide ➜ (.+)$""")

        data class MenuSoul(val name: String, val found: Boolean)

        fun isMenu(title: String): Boolean = title.trim().endsWith(TITLE_SUFFIX)

        fun area(backButtonLore: List<String>): String? = backButtonLore.firstOrNull()
            ?.let { areaLine.matchEntire(stripFormatting(it).trim()) }?.groupValues?.get(1)?.trim()

        fun soul(name: String, lore: List<String>): MenuSoul? {
            val match = soulName.matchEntire(stripFormatting(name).trim()) ?: return null
            val missing = lore.any { stripFormatting(it).trim() == MISSING_LORE }
            return MenuSoul(match.groupValues[1].trim(), found = !missing)
        }

        fun knownSoul(position: Position, souls: List<Position>): Position? = souls
            .map { it to distanceSquared(it, position) }
            .filter { (_, distance) -> distance <= KNOWN_SOUL_RANGE * KNOWN_SOUL_RANGE }
            .minByOrNull { (_, distance) -> distance }
            ?.first

        private fun distanceSquared(a: Position, b: Position): Double {
            val dx = (a.x - b.x).toDouble()
            val dy = (a.y - b.y).toDouble()
            val dz = (a.z - b.z).toDouble()
            return dx * dx + dy * dy + dz * dz
        }
    }
}

internal class DanceRoomProgress {
    var step = 0
        private set

    fun onCue(cue: RiftLogic.DanceRoom.Cue) {
        step = when (cue) {
            RiftLogic.DanceRoom.Cue.SUCCESS -> step + 1
            RiftLogic.DanceRoom.Cue.FAIL -> 0
        }
    }

    fun reset() {
        step = 0
    }

    enum class Step(val label: String, val color: Int) {
        NOW("Now", HudText.GOOD), NEXT("Next", HudText.WARN), THEN("Then", HudText.MUTED),
    }

    fun lines(instructions: List<String>, shown: Int): List<HudLine> {
        if (step >= instructions.size) return listOf(HudText.line("Dance", "done", HudText.GOOD))
        return instructions.drop(step).take(shown.coerceIn(1, Step.entries.size)).mapIndexed { index, instruction ->
            stepLine(Step.entries[index], RiftLogic.DanceRoom.describe(instruction))
        }
    }

    companion object {
        fun stepLine(step: Step, move: String): HudLine = HudText.line(step.label, move, step.color)
    }
}

internal class EnigmaSoulCatalog private constructor(private val souls: List<Soul>) {
    data class Soul(val area: String, val name: String, val position: Position)

    fun find(area: String?, name: String): Soul? {
        val named = souls.filter { it.name.equals(name, ignoreCase = true) }
        return named.firstOrNull { area != null && it.area.equals(area, ignoreCase = true) } ?: named.singleOrNull()
    }

    @Serializable
    private data class SoulJson(val name: String, val position: String)

    @Serializable
    private data class SoulsJson(val areas: Map<String, List<SoulJson>>)

    companion object {
        fun parse(content: String): EnigmaSoulCatalog {
            val areas = SkyHanniRepo.json.decodeFromString<SoulsJson>(content).areas
            val souls = areas.flatMap { (area, entries) -> entries.map { Soul(area, it.name.trim(), position(it.position)) } }
            require(souls.isNotEmpty()) { "No enigma souls" }
            return EnigmaSoulCatalog(souls)
        }

        private fun position(text: String): Position {
            val parts = text.split(':').map { it.trim().toDouble() }
            require(parts.size == 3 && parts.all { it.isFinite() }) { "Bad enigma soul position: $text" }
            return Position(floor(parts[0]).toInt(), floor(parts[1]).toInt(), floor(parts[2]).toInt())
        }
    }
}

internal class EnigmaSoulTracker(private val souls: List<Position>) {
    private val found = LinkedHashSet<Position>()

    val foundSouls: Set<Position> get() = found.toSet()
    val total: Int get() = souls.size

    fun isFound(soul: Position): Boolean = soul in found

    fun all(): List<Position> = souls

    fun restore(saved: Collection<Position>) {
        found.clear()
        found.addAll(saved.filter { it in souls })
    }

    fun closest(x: Double, y: Double, z: Double, wantFound: Boolean): Position? = souls.asSequence()
        .filter { isFound(it) == wantFound }
        .map { it to distanceSquared(it, x, y, z) }
        .filter { (_, distance) -> distance <= MARK_RADIUS * MARK_RADIUS }
        .minByOrNull { (_, distance) -> distance }
        ?.first

    fun mark(soul: Position, asFound: Boolean): Boolean {
        if (soul !in souls) return false
        return if (asFound) found.add(soul) else found.remove(soul)
    }

    fun markAll(asFound: Boolean): Boolean {
        val before = found.size
        if (asFound) found.addAll(souls) else found.clear()
        return before != found.size
    }

    private fun distanceSquared(soul: Position, x: Double, y: Double, z: Double): Double {
        val dx = soul.x + 0.5 - x
        val dy = soul.y + 0.5 - y
        val dz = soul.z + 0.5 - z
        return dx * dx + dy * dy + dz * dz
    }

    private companion object {
        const val MARK_RADIUS = 4.0
    }
}

internal class EnigmaSoulStore(path: () -> Path) {
    constructor(path: Path) : this({ path })
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this({ paths.profileFile(uuid.toString(), profile, "enigma-souls", "enigma-souls") })

    private val file by lazy(path)

    fun load(): Set<Position> = JsonFiles.readRecoverable(file) { content, markCorrupt ->
        JsonFiles.prettyJson.decodeFromString<List<List<Int>>>(content).mapNotNull { coordinates ->
            if (coordinates.size == 3) Position(coordinates[0], coordinates[1], coordinates[2]) else null.also { markCorrupt() }
        }.toSet()
    }.orEmpty()

    fun save(found: Set<Position>) {
        val sorted = found.sortedWith(compareBy(Position::x, Position::y, Position::z)).map { listOf(it.x, it.y, it.z) }
        val content = sorted.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(it) }
        JsonFiles.writeOrDelete(file, "gsm-enigma-souls-", content)
    }
}

internal class EnigmaSoulProfile(private val store: EnigmaSoulStore, souls: List<Position>) {
    val tracker = EnigmaSoulTracker(souls)
    var readable = false
        private set

    fun load(): Exception? {
        if (readable) return null
        val saved = try {
            store.load()
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            tracker.restore(emptyList())
            readable = true
            return corrupt
        }
        tracker.restore(saved)
        readable = true
        return null
    }

    fun save(): Boolean {
        if (!readable) return false
        store.save(tracker.foundSouls)
        return true
    }
}
