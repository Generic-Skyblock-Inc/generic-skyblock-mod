package dev.gsm.features.combat

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.combat.SlayerBossLogic.Family
import dev.gsm.features.economy.EconomyValue
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatInteger
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import kotlin.math.roundToLong

internal object SlayerRngMeterLogic {
    @Serializable
    data class Goal(val item: String, val marketId: String?, val requiredXp: Long)

    @Serializable
    data class Meter(val storedXp: Long = 0, val xpPerBoss: Long? = null, val goal: Goal? = null, val noDrop: Boolean = false) {
        val percent: Double? get() = goal?.let { (100.0 * storedXp / it.requiredXp).coerceAtMost(100.0) }

        val bossesLeft: Long? get() {
            val required = goal?.requiredXp ?: return null
            val gain = xpPerBoss ?: return null
            val missing = (required - storedXp).coerceAtLeast(0)
            return (missing + gain - 1) / gain + 1
        }

        fun killed(xp: Long, sawPreviousKill: Boolean): Meter {
            val gain = if (xp < storedXp) xp else xp - storedXp
            return copy(storedXp = xp, xpPerBoss = if (sawPreviousKill && gain > 0) gain else xpPerBoss)
        }

        fun selected(item: String): Meter = copy(goal = goal?.takeIf { it.item == item }, noDrop = false)
    }

    data class MenuItem(val name: String, val marketId: String?, val lore: List<String>)

    sealed interface Change {
        val family: Family

        data class Selected(override val family: Family, val item: String) : Change
        data class Dropped(override val family: Family, val item: String) : Change
        data class Cleared(override val family: Family) : Change
    }

    private val page = Regex("""(?:\(\d+/\d+\) )?(.+) RNG Meter""")
    private val dropSet = Regex("""You set your (.+) RNG Meter to drop (.+)!""")
    private val dropCleared = Regex("""You reset your selected drop for your (.+) RNG Meter!""")
    private val reselected = Regex("""RNG METER! Reselected the (.+) for (\w+) Slayer!.*""")
    private val slayerXp = Regex("""Slayer XP: ([\d,.]+[kKmM]?)\s*/\s*([\d,.]+[kKmM]?)""")

    fun pageFamily(title: String): Family? = page.matchEntire(cleanText(title))?.let { bossFamily(it.groupValues[1]) }

    fun change(line: String): Change? {
        val clean = cleanText(line)
        dropSet.matchEntire(clean)?.let { match ->
            return bossFamily(match.groupValues[1])?.let { Change.Selected(it, match.groupValues[2]) }
        }
        dropCleared.matchEntire(clean)?.let { match -> return bossFamily(match.groupValues[1])?.let(Change::Cleared) }
        val (item, mob) = reselected.matchEntire(clean)?.destructured ?: return null
        return Family.entries.firstOrNull { it.rngName == mob }?.let { Change.Dropped(it, item) }
    }

    fun apply(meter: Meter, change: Change): Meter = when (change) {
        is Change.Selected -> meter.selected(change.item)
        is Change.Dropped -> meter.selected(change.item).copy(storedXp = 0)
        is Change.Cleared -> meter.copy(goal = null, noDrop = true)
    }

    fun read(meter: Meter, items: List<MenuItem>): Meter {
        val selectedName = items.firstNotNullOfOrNull { item ->
            val lines = item.lore.map(::cleanText)
            val heading = lines.indexOf("Selected Drop")
            if (heading < 0) null else lines.drop(heading + 1).firstOrNull(String::isNotEmpty)
        }
        for (item in items) {
            val lines = item.lore.map(::cleanText)
            val name = cleanText(item.name)
            if (name != selectedName && lines.none { it.startsWith("SELECTED") }) continue
            val (stored, required) = lines.firstNotNullOfOrNull(slayerXp::find)?.destructured ?: continue
            val requiredXp = xp(required)?.takeIf { it > 0 } ?: continue
            val exactStored = xp(stored)?.takeIf { stored.last().isDigit() } ?: meter.storedXp
            return meter.copy(storedXp = exactStored, goal = Goal(selectedName ?: name, item.marketId, requiredXp), noDrop = false)
        }
        return meter
    }

    private fun xp(text: String): Long? = SkyBlockNumbers.parseCompactNumber(text)?.roundToLong()

    private fun bossFamily(name: String): Family? = SlayerBossLogic.nametag(name)?.mob?.takeIf { it.name == name && !it.miniboss }?.family
}

internal class SlayerRngMeter {
    private val profiles = ProfileScoped.tracked("slayer rng meters") { uuid, profile ->
        val path = GsmPaths.default.profileFile(uuid.toString(), profile, "slayer-rng-meters", "slayer-rng-meters")
        EconomyValue(path, MapSerializer(Family.serializer(), SlayerRngMeterLogic.Meter.serializer()), emptyMap())
    }
    private val seenKills = mutableSetOf<Pair<String?, Family>>()
    private var ticks = 0

    fun chat(plain: String) {
        SlayerRngMeterLogic.change(plain)?.let { change ->
            update(change.family) { SlayerRngMeterLogic.apply(it, change) }
            return
        }
        val reading = SlayerBossLogic.rngMeter(plain) ?: return
        val xp = reading.storedXp ?: return
        val family = reading.family ?: SlayerFight.lastQuestFamily ?: return
        update(family) { it.killed(xp, sawPreviousKill = !seenKills.add(profiles.key to family)) }
    }

    fun tick(client: Minecraft) {
        if (++ticks % MENU_READ_INTERVAL != 0) return
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val family = SlayerRngMeterLogic.pageFamily(screen.title.string) ?: return
        val items = screen.chestSlots().filter { it.hasItem() }.map { slot ->
            val item = SkyBlockItemUtil.metadata(slot.item)
            SlayerRngMeterLogic.MenuItem(item.displayName, item.marketId, item.lore)
        }
        update(family) { SlayerRngMeterLogic.read(it, items) }
    }

    fun forgetKills() = seenKills.clear()

    fun hudLines(family: Family): List<HudLine> = profiles.current?.current?.get(family)?.let(::lines).orEmpty()

    fun lines(meter: SlayerRngMeterLogic.Meter): List<HudLine> = buildList {
        val stored = formatInteger(meter.storedXp)
        val goal = meter.goal
        if (goal == null) {
            add(HudText.line("RNG Meter", "$stored XP", METER_COLOR))
            if (!meter.noDrop) add(HudText.text("open the rng meter menu", HudText.MUTED))
            return@buildList
        }
        val percent = meter.percent?.let { " (${formatDecimal(it, 1)}%)" }.orEmpty()
        add(HudText.line("RNG Meter", "$stored/${formatCoins(goal.requiredXp.toDouble())}$percent", METER_COLOR))
        val left = meter.bossesLeft?.let { if (it == 1L) ": next boss" else ": ${formatInteger(it)} bosses" }
        add(HudItems.line(goal.item, *listOfNotNull(left?.let { HudSpan(it, HudText.VALUE) }).toTypedArray(),
            id = goal.marketId ?: HudItems.idOf(goal.item)))
    }

    private fun update(family: Family, change: (SlayerRngMeterLogic.Meter) -> SlayerRngMeterLogic.Meter) {
        val store = profiles.writable ?: return
        val before = store.current[family] ?: SlayerRngMeterLogic.Meter()
        val after = change(before)
        if (after != before) store.update(store.current + (family to after))
    }

    private companion object {
        const val MENU_READ_INTERVAL = 5
        const val METER_COLOR = 0xFFFF55FF.toInt()
    }
}
