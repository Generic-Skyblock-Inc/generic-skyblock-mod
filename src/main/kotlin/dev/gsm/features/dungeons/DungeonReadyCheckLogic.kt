package dev.gsm.features.dungeons

import dev.gsm.core.skyblock.PetTracker
import dev.gsm.features.hud.QuiverChatUpdate
import dev.gsm.features.hud.QuiverParser
import dev.gsm.features.hud.QuiverWarning
import dev.gsm.util.JsonStore
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import net.minecraft.world.entity.EquipmentSlot
import java.nio.file.Path

internal enum class ReadyCheck(val label: String) {
    PET("Pet"), ARMOR("Armor"), ARROWS("Arrows"), POTION("Dungeon Potion"),
}

@Serializable
internal enum class ReadySlot(val label: String, val slot: EquipmentSlot) {
    HELMET("Helmet", EquipmentSlot.HEAD),
    CHESTPLATE("Chestplate", EquipmentSlot.CHEST),
    LEGGINGS("Leggings", EquipmentSlot.LEGS),
    BOOTS("Boots", EquipmentSlot.FEET),
}

@Serializable
internal data class ReadyPiece(val id: String, val name: String)

@Serializable
internal data class ReadySetup(val pet: String? = null, val armor: Map<ReadySlot, ReadyPiece> = emptyMap())

@Serializable
internal data class ReadyData(val lastClass: DungeonClass? = null, val setups: Map<DungeonClass, ReadySetup> = emptyMap())

internal class ReadyStore(path: Path) :
    JsonStore<ReadyData>(path, "gsm-ready-check-", ReadyData.serializer(), ReadyData(), { it == ReadyData() })

internal data class ReadyProblem(val label: String, val value: String, val want: String?)

internal data class ReadyState(
    val pet: PetTracker.Status?, val armor: Map<ReadySlot, ReadyPiece>, val arrows: Int?, val drankPotion: Boolean,
)

internal object DungeonReadyCheckLogic {
    private const val POTION_LINE = "You can no longer consume or splash any potions during the remainder of this Dungeon run!"
    private val countdown = Regex("""(?:Dungeon starts in|Starting in) [1-4] seconds?\.""")
    private val selectedClass = Regex("""You have selected the (Healer|Tank|Mage|Archer|Berserk) Dungeon Class!""")

    fun drankPotion(line: String): Boolean = line == POTION_LINE

    fun startsSoon(line: String, playerName: String): Boolean = countdown.matches(line) || line == "$playerName is now ready!"

    fun selectedClass(line: String): DungeonClass? =
        selectedClass.matchEntire(line)?.groupValues?.get(1)?.let { DungeonClass.valueOf(it.uppercase()) }

    fun problems(state: ReadyState, setup: ReadySetup?, className: String, checks: Set<ReadyCheck>, minArrows: Int): List<ReadyProblem> =
        listOfNotNull(
            state.pet?.takeIf { ReadyCheck.PET in checks }?.let { petProblem(it.pet?.name, setup?.pet) },
            if (ReadyCheck.ARMOR in checks) armorProblem(state.armor, setup?.armor, className) else null,
            state.arrows?.takeIf { ReadyCheck.ARROWS in checks && it < minArrows }
                ?.let { ReadyProblem("Arrows", "${formatInteger(it)} left", null) },
            ReadyProblem("Dungeon potion", "none", null).takeIf { ReadyCheck.POTION in checks && !state.drankPotion },
        )

    private fun petProblem(pet: String?, want: String?): ReadyProblem? = when {
        pet == null -> ReadyProblem("Pet", "none", want)
        want == null || pet == want -> null
        else -> ReadyProblem("Pet", pet, want)
    }

    private fun armorProblem(worn: Map<ReadySlot, ReadyPiece>, saved: Map<ReadySlot, ReadyPiece>?, className: String): ReadyProblem? {
        val wrong = ReadySlot.entries.filter { slot ->
            if (saved == null) slot !in worn else saved[slot]?.let { it.id != worn[slot]?.id } == true
        }
        return when (wrong.size) {
            0 -> null
            1 -> wrong.single().let { ReadyProblem(it.label, worn[it]?.name ?: "none", saved?.get(it)?.name) }
            else -> ReadyProblem("Armor", if (saved == null) "${wrong.size} empty slots" else "not your $className set", null)
        }
    }
}

internal class ArrowCount {
    var left: Int? = null
        private set

    fun seen(count: Int) {
        left = count
    }

    fun observe(message: String) {
        when (val warning = QuiverParser.warning(message)) {
            QuiverWarning.Empty -> left = 0
            is QuiverWarning.Low -> left = warning.left
            null -> when (val update = QuiverParser.chatUpdate(message)) {
                is QuiverChatUpdate.Swapped -> left = update.count
                QuiverChatUpdate.Cleared -> left = 0
                null -> refill.matchEntire(stripFormatting(message).trim())?.groupValues?.get(1)
                    ?.let(SkyBlockNumbers::parseGroupedInt)?.let { added -> left = left?.plus(added) }
            }
        }
    }

    fun clear() {
        left = null
    }

    private companion object {
        val refill = Regex("""You filled your quiver with ([\d,]+) extra arrows?!""")
    }
}
