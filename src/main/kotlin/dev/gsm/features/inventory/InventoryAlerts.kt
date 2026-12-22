package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object InventoryAlerts : Feature(
    "inventory_alerts", "Inventory Alerts", "full inventory and minion warnings", Category.INVENTORY,
) {
    private val fullInventory = toggle("full_inventory", "Full Inventory Warning", true)
    private val repeatFull = toggle("repeat_full", "Repeat While Full", visibleWhen = { fullInventory.value })
    private val minionFull = toggle("minion_full", "Minion Full Warning", true)
    private val minionStopped = toggle("minion_stopped", "Minion Stopped Warning", true)
    private val inventoryWatch = FullInventoryWatch()
    private val minionWatch = MinionHologramWatch()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (++ticks % SCAN_INTERVAL_TICKS != 0) return@listen
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
            checkInventory(player)
            checkMinions(level, player)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { minionWatch.reset() }
    }

    override fun onDisable() {
        inventoryWatch.reset()
        minionWatch.reset()
    }

    private fun checkInventory(player: LocalPlayer) {
        if (!fullInventory.value) return
        val inventory = player.inventory
        val full = (0 until MAIN_INVENTORY_SIZE).all { it == SKYBLOCK_MENU_SLOT || !inventory.getItem(it).isEmpty }
        if (inventoryWatch.update(full, repeatFull.value, nowMs())) {
            PopupManager.banner("inventory full", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "inventory_alerts:full")
        }
    }

    private fun checkMinions(level: ClientLevel, player: LocalPlayer) {
        if (GsmMod.skyBlock.island != SkyBlockIsland.PRIVATE_ISLAND || (!minionFull.value && !minionStopped.value)) return
        val holograms = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(MINION_RANGE)) {
            it.hasCustomName()
        }.mapNotNull { stand ->
            MinionHologramParser.parse(stand.customName?.string.orEmpty())?.let { stand to it }
        }
        val visible = holograms.filter { (stand, _) -> player.hasLineOfSight(stand) }.associate { (stand, status) -> stand.id to status }
        for (status in minionWatch.newlySeen(visible, holograms.mapTo(mutableSetOf()) { it.first.id })) {
            when (status) {
                MinionStatus.Full -> if (minionFull.value) {
                    PopupManager.banner("minion full", sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "inventory_alerts:minion")
                }
                is MinionStatus.Stopped -> if (minionStopped.value) {
                    PopupManager.banner("minion stopped", status.reason, sound = SoundEvents.EXPERIENCE_ORB_PICKUP,
                        tag = "inventory_alerts:minion")
                }
            }
        }
    }

    private const val SCAN_INTERVAL_TICKS = 10
    private const val MAIN_INVENTORY_SIZE = 36
    private const val SKYBLOCK_MENU_SLOT = 8
    private const val MINION_RANGE = 16.0
}

internal class FullInventoryWatch {
    private var fullSince: Long? = null
    private var lastAlertAt = 0L

    fun update(full: Boolean, repeat: Boolean, now: Long): Boolean {
        if (!full) {
            fullSince = null
            return false
        }
        if (fullSince == null) {
            fullSince = now
            lastAlertAt = now
            return true
        }
        if (repeat && now - lastAlertAt >= REPEAT_MS) {
            lastAlertAt = now
            return true
        }
        return false
    }

    fun reset() {
        fullSince = null
        lastAlertAt = 0L
    }

    private companion object {
        const val REPEAT_MS = 10_000L
    }
}

internal sealed interface MinionStatus {
    data object Full : MinionStatus
    data class Stopped(val reason: String) : MinionStatus
}

internal object MinionHologramParser {
    private const val STORAGE_FULL = "My storage is full! :("
    private val cantReach = Regex("""^I can't reach any (\w+)$""")

    fun parse(name: String): MinionStatus? {
        val text = stripFormatting(name).trim()
        if (text == STORAGE_FULL) return MinionStatus.Full
        return cantReach.matchEntire(text)?.let { MinionStatus.Stopped("cant reach any ${it.groupValues[1].lowercase()}") }
    }
}

internal class MinionHologramWatch {
    private val alerted = mutableMapOf<Int, MinionStatus>()

    fun newlySeen(visible: Map<Int, MinionStatus>, present: Set<Int>): List<MinionStatus> {
        alerted.keys.retainAll(present)
        return visible.filter { (id, status) -> alerted.put(id, status) != status }.values.toList()
    }

    fun reset() = alerted.clear()
}
