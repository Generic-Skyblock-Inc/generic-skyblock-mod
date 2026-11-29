package dev.gsm.features.farming

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

internal object GreenhouseLogic {
    data class Crop(val id: Int, val name: String, val headKey: String?, val block: String?, val size: Int = 1)

    sealed interface Target {
        data object MutationSpot : Target
        data class Plant(val crop: Crop) : Target
    }

    sealed interface CellState {
        data object Empty : CellState
        data object Unknown : CellState
        data class Planted(val crop: Crop) : CellState
    }

    enum class MarkerKind { PLACE, WRONG, MUTATION_SPOT, MUTATION_BLOCKED }

    data class Marker(val x: Int, val z: Int, val kind: MarkerKind, val crop: Crop?)

    data class Corner(val x: Int, val y: Int, val z: Int)

    class Layout private constructor(private val cells: List<Target?>) {
        operator fun get(x: Int, z: Int): Target? = cells[x * SIZE + z]

        fun rotatedLeft() = transform { x, z -> get(SIZE - 1 - z, x) }

        fun rotatedRight() = transform { x, z -> get(z, SIZE - 1 - x) }

        fun mirrored() = transform { x, z -> get(SIZE - 1 - x, z) }

        val isEmpty: Boolean get() = cells.all { it == null }

        private fun transform(source: (Int, Int) -> Target?) = Layout(List(SIZE * SIZE) { source(it / SIZE, it % SIZE) })

        override fun equals(other: Any?) = other is Layout && other.cells == cells

        override fun hashCode() = cells.hashCode()

        companion object {
            fun of(build: (Int, Int) -> Target?) = Layout(List(SIZE * SIZE) { build(it / SIZE, it % SIZE) })
        }
    }

    enum class Source { SKY_SHARDS, SKY_MUTATIONS, UNKNOWN }

    const val SIZE = 10
    const val FLOOR_Y = 73
    private const val PLOT_SIZE = 96
    private const val GARDEN_HALF = 240
    private const val GREENHOUSE_OFFSET = 43
    private const val MAX_INFLATED_BYTES = 4096
    private const val MUTATIONS = 40

    val crops = listOf(
        Crop(1, "Ashwreath", "ashwreath", null),
        Crop(2, "Choconut", "choconut", null),
        Crop(3, "Dustgrain", "dustgrain", null),
        Crop(4, "Gloomgourd", "gloomgourd", null),
        Crop(5, "Lonelily", "lonelilly", null),
        Crop(6, "Scourroot", "scourroot", null),
        Crop(7, "Shadevine", "shadevine", null),
        Crop(8, "Veilshroom", "veilshroom", null),
        Crop(9, "Witherbloom", "witherbloom", null),
        Crop(10, "Chocoberry", "chocoberry", null),
        Crop(11, "Cindershade", "cindershade", null),
        Crop(12, "Coalroot", "coalroot", null),
        Crop(13, "Creambloom", "creambloom", null),
        Crop(14, "Duskbloom", "duskbloom", null),
        Crop(15, "Thornshade", "thornshade", null),
        Crop(16, "Blastberry", "blastberry", null),
        Crop(17, "Cheesebite", "cheesebite", null),
        Crop(18, "Chloronite", "chloronite", null),
        Crop(19, "Do Not Eat Shroom", "donoteatshroom", null),
        Crop(20, "Fleshtrap", "fleshtrap", null),
        Crop(21, "Magic Jellybean", "magicjellybean", null),
        Crop(22, "Noctilume", "noctilume", null, size = 2),
        Crop(23, "Snoozling", "snoozlingflower", null, size = 3),
        Crop(24, "Soggybud", "soggybud", null),
        Crop(25, "Chorus Fruit", "chorusfruit", null),
        Crop(26, "PlantBoy Advance", "plantboy", null, size = 2),
        Crop(27, "Puffercloud", "puffercloud", null),
        Crop(28, "Shellfruit", "shellfruit", null),
        Crop(29, "Startlevine", "startlevine", null),
        Crop(30, "Stoplight Petal", "stoplightpetal", null),
        Crop(31, "Thunderling", "thunderling", null),
        Crop(32, "Turtlellini", "turtlellini", null),
        Crop(33, "Zombud", "zombud", null),
        Crop(34, "All In Aloe", "allinaloe", null),
        Crop(35, "Devourer", "devourer", null),
        Crop(36, "Glasscorn", "glasscorn", null, size = 2),
        Crop(37, "Godseed", "godseed", null, size = 3),
        Crop(38, "Jerryflower", "jerryseed", null),
        Crop(39, "Phantomleaf", "phantomleaf", null),
        Crop(40, "Timestalk", "timestalk", null),
        Crop(41, "Cocoa Beans", "coco", null),
        Crop(42, "Wild Rose", "wildrose", null),
        Crop(43, "Moonflower", "moonflower", null),
        Crop(44, "Sunflower", "sunflower", null),
        Crop(45, "Cactus", "cactus", null),
        Crop(46, "Melon Seeds", "melon", null),
        Crop(47, "Pumpkin Seeds", "pumpkin", null),
        Crop(48, "Brown Mushroom", "brownmushroom", null),
        Crop(49, "Red Mushroom", "redmushroom", null),
        Crop(50, "Wheat Seeds", "wheat", "wheat"),
        Crop(51, "Carrot", "carrot", "carrots"),
        Crop(52, "Potato", "potato", "potatoes"),
        Crop(53, "Nether Wart", "netherwart", "nether_wart"),
        Crop(54, "Sugar Cane", "sugarcane", "sugar_cane"),
        Crop(55, "Dead Plants", "deadplant", "dead_bush"),
        Crop(56, "Fire", "fire", "fire"),
        Crop(57, "Helianthus", "helianthus", null),
        Crop(58, "Fermento", "fermento", null),
        Crop(59, "Squash", "squash", null),
        Crop(60, "Cropie", "cropie", null),
    )

    private val byId = crops.associateBy { it.id }
    private val byName = crops.associateBy { it.name.lowercase() }
    private val byHeadKey = crops.filter { it.headKey != null }.sortedByDescending { it.headKey!!.length }
    private val byBlock = crops.filter { it.block != null }.associateBy { it.block!! }
    private val ignoredHeads = setOf("plantboyroots", "godseedpillar")
    private val mushrooms = setOf(48, 49)
    private val skyShardsPalette = listOf(
        "Wheat Seeds", "Potato", "Carrot", "Pumpkin Seeds", "Melon Seeds", "Cocoa Beans", "Sugar Cane", "Cactus",
        "Nether Wart", "Red Mushroom", "Brown Mushroom", "Moonflower", "Sunflower", "Wild Rose", "Fire", "Dead Plants",
        "Fermento",
    ).map { requireNotNull(byName[it.lowercase()]) { it } }
    private val json = Json

    fun crop(id: Int): Crop? = byId[id]

    fun extractCode(text: String): String {
        val trimmed = text.trim()
        val start = listOf("layout=", "/share/").firstNotNullOfOrNull { key ->
            trimmed.indexOf(key).takeIf { it >= 0 }?.plus(key.length)
        } ?: return trimmed
        return trimmed.substring(start).takeWhile { it.isLetterOrDigit() || it in "-_=+" }
    }

    fun source(text: String): Source {
        val host = text.trim().lowercase().substringAfter("://").takeWhile { it !in "/?#" }
        return when {
            "skyshards" in host -> Source.SKY_SHARDS
            "skymutations" in host -> Source.SKY_MUTATIONS
            else -> Source.UNKNOWN
        }
    }

    fun decode(text: String): Layout? {
        val code = extractCode(text)
        if (code.isEmpty()) return null
        return when (source(text)) {
            Source.SKY_SHARDS -> decodeSkyShards(code)
            Source.SKY_MUTATIONS -> decodeSkyMutations(code)
            Source.UNKNOWN -> decodeSkyShards(code) ?: decodeSkyMutations(code)
        }?.takeUnless { it.isEmpty }
    }

    fun decodeSkyShards(code: String): Layout? {
        val text = inflate(code) ?: return null
        val parts = text.split('|')
        if (parts.size != 3) return null
        val inputs = palette(parts[0]) ?: return null
        val targets = palette(parts[1]) ?: return null
        val grid = parts[2]
        val width = when (grid.length) {
            SIZE * SIZE -> 1
            SIZE * SIZE * 2 -> 2
            else -> return null
        }
        val screen = arrayOfNulls<Target>(SIZE * SIZE)
        for (cell in 0 until SIZE * SIZE) {
            val chars = grid.substring(cell * width, (cell + 1) * width)
            val upper = chars.all(Char::isUpperCase)
            if (!upper && !chars.all(Char::isLowerCase)) continue
            val index = chars.fold(0) { acc, char ->
                val letter = char.lowercaseChar()
                if (letter !in 'a'..'z') return@fold -1
                if (acc < 0) acc else acc * 26 + (letter - 'a')
            }
            val crop = (if (upper) targets else inputs).getOrNull(index) ?: continue
            val value = if (upper) Target.MutationSpot else Target.Plant(crop)
            val row = cell / SIZE
            val column = cell % SIZE
            for (dr in 0 until crop.size) for (dc in 0 until crop.size) {
                if (row + dr < SIZE && column + dc < SIZE) screen[(row + dr) * SIZE + column + dc] = value
            }
        }
        return Layout.of { x, z -> screen[z * SIZE + x] }
    }

    fun decodeSkyMutations(code: String): Layout? {
        val text = LzString.decompressFromEncodedUriComponent(code)?.takeIf(String::isNotEmpty) ?: return null
        val cells = arrayOfNulls<Target>(SIZE * SIZE)
        try {
            for (element in json.parseToJsonElement(text).jsonArray) {
                val entry = element.jsonArray
                val x = SIZE - 1 - entry[0].jsonPrimitive.int
                val z = entry[1].jsonPrimitive.int
                if (x !in 0 until SIZE || z !in 0 until SIZE) continue
                val target = if (entry[3].jsonPrimitive.int == 0) Target.MutationSpot
                else byName[entry[2].jsonPrimitive.content.lowercase()]?.let(Target::Plant) ?: continue
                cells[x * SIZE + z] = target
            }
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: IndexOutOfBoundsException) {
            return null
        }
        return Layout.of { x, z -> cells[x * SIZE + z] }
    }

    fun corner(playerX: Double, playerZ: Double): Corner {
        fun plotStart(value: Double) = Math.floorDiv(kotlin.math.floor(value).toInt() + GARDEN_HALF, PLOT_SIZE) * PLOT_SIZE - GARDEN_HALF
        return Corner(plotStart(playerX) + GREENHOUSE_OFFSET, FLOOR_Y, plotStart(playerZ) + GREENHOUSE_OFFSET)
    }

    fun inPlot(corner: Corner, playerX: Double, playerZ: Double): Boolean {
        val start = corner.x - GREENHOUSE_OFFSET
        val startZ = corner.z - GREENHOUSE_OFFSET
        return playerX >= start && playerX < start + PLOT_SIZE && playerZ >= startZ && playerZ < startZ + PLOT_SIZE
    }

    fun headState(name: String): CellState {
        val key = name.lowercase().filterNot(Char::isWhitespace)
        if (key in ignoredHeads) return CellState.Empty
        return byHeadKey.firstOrNull { key.contains(it.headKey!!) }?.let(CellState::Planted) ?: CellState.Unknown
    }

    fun blockState(blockPath: String): CellState = when (blockPath) {
        "air", "cave_air", "void_air" -> CellState.Empty
        else -> byBlock[blockPath]?.let(CellState::Planted) ?: CellState.Unknown
    }

    fun markers(layout: Layout, current: (Int, Int) -> CellState, showMutationSpots: Boolean): List<Marker> {
        val satisfied = satisfiedPlacements(layout, current)
        return buildList {
            for (x in 0 until SIZE) for (z in 0 until SIZE) {
                val state = current(x, z)
                when (val target = layout[x, z]) {
                    null -> Unit
                    Target.MutationSpot -> when (state) {
                        CellState.Empty -> if (showMutationSpots) add(Marker(x, z, MarkerKind.MUTATION_SPOT, null))
                        else -> add(Marker(x, z, MarkerKind.MUTATION_BLOCKED, null))
                    }
                    is Target.Plant -> if (x * SIZE + z !in satisfied) when (state) {
                        CellState.Empty -> add(Marker(x, z, MarkerKind.PLACE, target.crop))
                        CellState.Unknown -> Unit
                        is CellState.Planted -> add(Marker(x, z, MarkerKind.WRONG, target.crop))
                    }
                }
            }
        }
    }

    private fun satisfiedPlacements(layout: Layout, current: (Int, Int) -> CellState): Set<Int> {
        val satisfied = HashSet<Int>()
        val seen = HashSet<Int>()
        for (x in 0 until SIZE) for (z in 0 until SIZE) {
            val target = layout[x, z] as? Target.Plant ?: continue
            if (!seen.add(x * SIZE + z)) continue
            val group = if (target.crop.size > 1) placement(layout, x, z, target.crop) else listOf(x * SIZE + z)
            seen.addAll(group)
            if (group.any { matches(target.crop, current(it / SIZE, it % SIZE)) }) satisfied.addAll(group)
        }
        return satisfied
    }

    private fun placement(layout: Layout, x: Int, z: Int, crop: Crop): List<Int> {
        val found = linkedSetOf(x * SIZE + z)
        val queue = ArrayDeque(found)
        while (queue.isNotEmpty()) {
            val cell = queue.removeFirst()
            val cx = cell / SIZE
            val cz = cell % SIZE
            for ((nx, nz) in listOf(cx - 1 to cz, cx + 1 to cz, cx to cz - 1, cx to cz + 1)) {
                if (nx !in 0 until SIZE || nz !in 0 until SIZE) continue
                val neighbour = layout[nx, nz] as? Target.Plant ?: continue
                if (neighbour.crop == crop && found.add(nx * SIZE + nz)) queue.addLast(nx * SIZE + nz)
            }
        }
        return found.toList()
    }

    private fun matches(crop: Crop, state: CellState): Boolean {
        val planted = (state as? CellState.Planted)?.crop ?: return false
        return planted == crop || (planted.id in mushrooms && crop.id in mushrooms)
    }

    private fun palette(text: String): List<Crop>? {
        if (text.isEmpty()) return emptyList()
        return text.split(',').map { part ->
            val index = part.toIntOrNull(36) ?: return null
            when (index) {
                in skyShardsPalette.indices -> skyShardsPalette[index]
                in skyShardsPalette.size until skyShardsPalette.size + MUTATIONS -> byId.getValue(index - skyShardsPalette.size + 1)
                else -> return null
            }
        }
    }

    private fun inflate(code: String): String? {
        val bytes = try {
            Base64.getUrlDecoder().decode(code)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val inflater = Inflater(true)
        return try {
            InflaterInputStream(ByteArrayInputStream(bytes), inflater).use { input ->
                val data = input.readNBytes(MAX_INFLATED_BYTES)
                if (input.read() != -1) null else data.decodeToString()
            }
        } catch (_: java.io.IOException) {
            null
        } finally {
            inflater.end()
        }
    }
}

internal object LzString {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+-$"
    private const val BITS_PER_CHAR = 6
    const val MAX_INPUT_CHARS = 8_192
    const val MAX_OUTPUT_CHARS = 16_384

    fun decompressFromEncodedUriComponent(input: String): String? {
        if (input.isEmpty()) return ""
        if (input.length > MAX_INPUT_CHARS) return null
        val text = input.replace(' ', '+')
        val values = IntArray(text.length) { ALPHABET.indexOf(text[it]).takeIf { value -> value >= 0 } ?: return null }
        return BitReader(values).decompress()
    }

    private class BitReader(private val values: IntArray) {
        private val reset = 1 shl (BITS_PER_CHAR - 1)
        private var value = next(0)
        private var position = reset
        private var index = 1

        private fun next(at: Int) = if (at < values.size) values[at] else 0

        fun read(bits: Int): Int {
            var result = 0
            for (bit in 0 until bits) {
                val set = value and position
                position = position shr 1
                if (position == 0) {
                    position = reset
                    value = next(index++)
                }
                if (set != 0) result = result or (1 shl bit)
            }
            return result
        }

        fun decompress(): String? {
            val dictionary = HashMap<Int, String>()
            var enlargeIn = 4
            var size = 4
            var bits = 3
            val first = when (read(2)) {
                0 -> read(8).toChar().toString()
                1 -> read(16).toChar().toString()
                2 -> return ""
                else -> return null
            }
            dictionary[3] = first
            var previous = first
            val result = StringBuilder(first)
            while (true) {
                if (index > values.size) return ""
                var code = read(bits)
                when (code) {
                    0, 1 -> {
                        dictionary[size] = read(if (code == 0) 8 else 16).toChar().toString()
                        code = size++
                        enlargeIn--
                    }
                    2 -> return result.toString()
                }
                if (enlargeIn == 0) {
                    enlargeIn = 1 shl bits
                    bits++
                }
                val entry = dictionary[code] ?: if (code == size) previous + previous[0] else return null
                if (result.length + entry.length > MAX_OUTPUT_CHARS) return null
                result.append(entry)
                dictionary[size++] = previous + entry[0]
                enlargeIn--
                previous = entry
                if (enlargeIn == 0) {
                    enlargeIn = 1 shl bits
                    bits++
                }
            }
        }
    }
}
