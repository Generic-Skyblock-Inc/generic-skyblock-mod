package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.ChatFormatting
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.chunk.status.ChunkStatus

@GsmFeature
internal object MimicDetector : Feature(
    "mimic_detector", "Mimic and Prince", "shows mimic and prince kills", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val title = toggle("title", "Title Alert", true)
    private val announce = toggle("party_chat", "Announce in Party Chat")
    private val mimicText = text("mimic_text", "Mimic Message", DungeonBonus.MIMIC.label, visibleWhen = { title.value || announce.value })
    private val princeText = text("prince_text", "Prince Message", DungeonBonus.PRINCE.label, visibleWhen = { title.value || announce.value })
    private val batAlerts = toggle("bat_alerts", "Secret Bat Kills Too")
    private val batText = text(
        "bat_text", "Bat Message", DungeonBonus.BAT.label,
        visibleWhen = { batAlerts.value && (title.value || announce.value) },
    )
    private val trappedChests = group("Trapped Chests") {
        toggle("trapped_chests", "Highlight Trapped Chests", true).describedAs("until the mimic is dead")
    }
    private val trappedColor = group("Trapped Chests") { color("trapped_color", "Color", 0xFF5555, visibleWhen = { trappedChests.value }) }

    private const val SCAN_INTERVAL = 10
    private const val SCAN_CHUNK_RADIUS = 3
    private const val FILL_ALPHA = 0x30

    private var ticksUntilScan = 0

    @Volatile
    private var chests = emptyList<BlockPos>()

    init {
        listen<DungeonBonusEvent>(GsmMod.events) { event ->
            if (event.bonus == DungeonBonus.BAT && !batAlerts.value) return@listen
            val label = message(event.bonus)
            if (title.value) ClientFeedback.sendTitle(label, "", ChatFormatting.GOLD)
            if (announce.value && !event.reportedByParty) ClientFeedback.sendPartyChat(label)
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (ticksUntilScan-- > 0) return@listen
            ticksUntilScan = SCAN_INTERVAL - 1
            val level = event.client.level
            val player = event.client.player
            chests = if (level != null && player != null && showsTrappedChests()) {
                trappedChestsNear(level, player.blockPosition())
            } else {
                emptyList()
            }
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            val visible = chests
            if (visible.isEmpty() || !showsTrappedChests()) return@listen
            val stroke = ARGB.opaque(trappedColor.value)
            val fill = ColorUtil.withAlpha(stroke, FILL_ALPHA)
            WorldRenderUtil.drawGizmos(event.context) {
                for (pos in visible) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, stroke, fill)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        chests = emptyList()
        ticksUntilScan = 0
    }

    private fun message(bonus: DungeonBonus): String {
        val custom = when (bonus) {
            DungeonBonus.MIMIC -> mimicText.value
            DungeonBonus.PRINCE -> princeText.value
            DungeonBonus.BAT -> batText.value
        }
        return custom.trim().ifEmpty { bonus.label }
    }

    private fun showsTrappedChests(): Boolean {
        val progress = DungeonState.progress ?: return false
        return trappedChests.value && progress.floor.hasMimic && !progress.mimicKilled && !progress.bossEntered
    }

    private fun trappedChestsNear(level: ClientLevel, origin: BlockPos): List<BlockPos> = buildList {
        val centerX = origin.x shr 4
        val centerZ = origin.z shr 4
        for (chunkX in centerX - SCAN_CHUNK_RADIUS..centerX + SCAN_CHUNK_RADIUS) {
            for (chunkZ in centerZ - SCAN_CHUNK_RADIUS..centerZ + SCAN_CHUNK_RADIUS) {
                val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: continue
                for ((pos, entity) in chunk.blockEntities) {
                    if (entity is ChestBlockEntity && entity.blockState.`is`(Blocks.TRAPPED_CHEST)) add(pos)
                }
            }
        }
    }
}
