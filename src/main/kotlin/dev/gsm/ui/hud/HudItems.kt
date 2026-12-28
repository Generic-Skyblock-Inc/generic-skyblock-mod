package dev.gsm.ui.hud

import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.dungeons.tracker.LootLooks
import dev.gsm.util.SkyBlockNumbers
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

internal object HudItems {
    private val looks = LootLooks()
    private var namesFrom: NeuRepoIndex? = null
    private val idsByName = HashMap<String, String>()

    fun idOf(name: String): String? {
        val index = NeuRepo.index ?: return null
        if (index !== namesFrom) {
            namesFrom = index
            idsByName.clear()
        }
        return idsByName.computeIfAbsent(name) {
            SkyBlockNumbers.candidateMarketIds(name).firstOrNull { index.item(it) != null } ?: index.itemsNamed(name).firstOrNull()?.id.orEmpty()
        }.ifEmpty { null }
    }

    fun seaCreatureId(name: String): String = "${SkyBlockNumbers.normalizeItemId(name)}_SC"

    fun icon(id: String?): ItemStack? = looks.icon(id) ?: id?.takeIf { ':' in it }?.let { looks.icon(it.replace(':', '-')) }

    fun color(id: String?, fallback: Int = HudText.LABEL): Int = looks.colorOrNull(id) ?: fallback

    fun line(name: String, vararg after: HudSpan, id: String? = idOf(name), fallback: Int = HudText.LABEL): HudLine =
        HudLine(listOf(HudSpan(name, color(id, fallback))) + after, icon(id))

    fun line(name: String, value: String, valueColor: Int = HudText.VALUE, id: String? = idOf(name)): HudLine =
        line(name, HudSpan(": ", HudText.LABEL), HudSpan(value, valueColor), id = id)

    fun component(name: String, id: String? = idOf(name), fallback: Int = HudText.VALUE): Component =
        Component.literal(name).withColor(color(id, fallback) and 0xFFFFFF)
}
