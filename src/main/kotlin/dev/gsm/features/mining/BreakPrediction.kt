package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockOutlineEvent
import dev.gsm.core.event.BlockUpdateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.repo.NeuMiningBlock
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.IslandModes
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.tags.FluidTags
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainer
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.util.concurrent.ConcurrentHashMap

internal object BreakPrediction {
    private data class HiddenBlock(
        val pos: BlockPos,
        val section: LevelChunkSection,
        val packedLocal: Int,
    )

    private val session = BreakPredictionSession()
    private val hiddenEntries = HashMap<MiningPos, HiddenBlock>()
    private val hiddenBySection = ConcurrentHashMap<LevelChunkSection, IntArray>()
    private val hiddenPositions = ConcurrentHashMap.newKeySet<BlockPos>()

    @Volatile
    private var hasHidden = false

    private var clientTickCounter = 0L
    private var cachedRepoBlocks: List<NeuMiningBlock>? = null
    private var catalog: MiningBlockCatalog? = null
    private var registered = false

    fun register() {
        if (registered) return
        registered = true

        GsmMod.events.subscribe<WorldChangeEvent> { event ->
            clear(event.previous)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clear()
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(islandScope = BreakPredictionLogic.allowedIslands) { event ->
            if (!isActive()) return@subscribe
            session.observeTabSpeed(BreakPredictionLogic.parseTabMiningSpeed(event.lines), nowMs())
        }
        GsmMod.events.subscribe<ServerTickEvent>(islandScope = BreakPredictionLogic.allowedIslands) {
            if (isActive() && session.hasSpeed) {
                session.keepSpeedFresh(nowMs())
            }
        }
        GsmMod.events.subscribe<ChatMessageEvent>(islandScope = BreakPredictionLogic.allowedIslands) { event ->
            if (event.actionbar || !isActive()) return@subscribe
            if (BreakPredictionLogic.isSpeedAbilityUsed(event.plain)) {
                session.onSpeedAbilityUsed(nowMs())
            }
        }
        GsmMod.events.subscribe<BlockUpdateEvent>(islandScope = BreakPredictionLogic.allowedIslands) { event ->
            if (!session.hasState && !hasHidden) return@subscribe
            val client = Minecraft.getInstance()
            val level = client.level ?: return@subscribe
            val miningPos = event.pos.toMiningPos()
            val outcome = session.onServerBlockUpdate(miningPos, event.newState.isAir || event.oldState != event.newState, nowMs())
            removeHidden(level, miningPos, rerender = event.oldState == event.newState)
            for (extra in outcome.extraRestored) {
                removeHidden(level, extra, rerender = true)
            }
        }
        GsmMod.events.subscribe<BlockOutlineEvent>(islandScope = BreakPredictionLogic.allowedIslands) { event ->
            if (hasHidden && event.pos in hiddenPositions) {
                event.hide()
            }
        }
        GsmMod.events.subscribe<ClientTickEvent> { event ->
            clientTickCounter += 1
            val level = event.client.level
            if (!isActive() || level == null) {
                if (hasHidden || session.hasState) clear(level)
                return@subscribe
            }
            val now = nowMs()
            val player = event.client.player
            if (player != null) {
                if (!session.hasSpeed) {
                    BreakPredictionLogic.parseTabMiningSpeed(GsmMod.skyBlock.tabLines)?.let {
                        session.observeTabSpeed(it, now)
                    }
                }
                session.observeHeldTool(toolIdentity(player.mainHandItem), now)
            }
            if (hiddenEntries.isNotEmpty()) {
                dropStaleChunks(level)
                val expired = session.tickTimeouts(now)
                for (pos in expired) {
                    removeHidden(level, pos, rerender = true)
                }
            }
        }
    }

    @JvmStatic
    fun onStartMining(pos: BlockPos) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val player = client.player ?: return
        if (player.abilities.instabuild) {
            session.stopDig()
            return
        }
        val state = level.getBlockState(pos)
        if (state.isAir) {
            session.stopDig()
            return
        }
        val now = nowMs()
        if (!session.hasSpeed) {
            BreakPredictionLogic.parseTabMiningSpeed(GsmMod.skyBlock.tabLines)?.let {
                session.observeTabSpeed(it, now)
            }
        }
        val blockId = BuiltInRegistries.BLOCK.getKey(state.block).toString()
        val islandMode = IslandModes.mode(GsmMod.skyBlock.island)
        val spec = currentCatalog()?.lookup(blockId, islandMode)
        val held = player.mainHandItem
        val meta = SkyBlockItemUtil.metadata(held)
        val breakingPower = BreakPredictionLogic.parseBreakingPower(meta.lore)
        val predicted = session.startDig(
            pos = pos.toMiningPos(),
            spec = spec,
            tool = toolIdentity(held, meta),
            heldBreakingPower = breakingPower,
            hasMiningPenalty = hasMiningPenalty(player),
            pingMs = GsmMod.ping.lastPingMs,
            tickId = clientTickCounter,
            nowMs = now,
        )
        if (predicted != null) {
            hidePredicted(level, predicted)
        }
    }

    @JvmStatic
    fun onContinueMining(pos: BlockPos) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val player = client.player ?: return
        if (player.abilities.instabuild) {
            session.stopDig()
            return
        }
        val predicted = session.continueDig(
            pos = pos.toMiningPos(),
            tool = toolIdentity(player.mainHandItem),
            hasMiningPenalty = hasMiningPenalty(player),
            pingMs = GsmMod.ping.lastPingMs,
            tickId = clientTickCounter,
            nowMs = nowMs(),
        )
        if (predicted != null) {
            hidePredicted(level, predicted)
        }
    }

    @JvmStatic
    fun onStopMining() {
        session.stopDig()
    }

    @JvmStatic
    fun renderedStates(
        section: LevelChunkSection,
        states: PalettedContainer<BlockState>,
    ): PalettedContainer<BlockState> {
        if (!hasHidden || !MiningQol.breakPredictionOn) return states
        val locals = hiddenBySection[section] ?: return states
        if (locals.isEmpty()) return states
        val copy = states.copy()
        val air = Blocks.AIR.defaultBlockState()
        for (packed in locals) {
            copy.set(packed and 15, (packed ushr 4) and 15, (packed ushr 8) and 15, air)
        }
        return copy
    }

    @JvmStatic
    fun filterBreakCracks(states: MutableList<BlockBreakingRenderState>) {
        if (!hasHidden || !MiningQol.breakPredictionOn || states.isEmpty()) return
        states.removeIf { it.blockPos() in hiddenPositions }
    }

    fun clear(level: ClientLevel? = Minecraft.getInstance().level) {
        val toRerender = hiddenEntries.values.map { it.pos }
        hiddenEntries.clear()
        hiddenBySection.clear()
        hiddenPositions.clear()
        hasHidden = false
        session.clearAll()
        cachedRepoBlocks = null
        catalog = null
        if (toRerender.isEmpty() || level == null) return
        val client = Minecraft.getInstance()
        if (client.isSameThread) {
            if (level === client.level) {
                for (pos in toRerender) rerenderIfLoaded(level, pos)
            }
        } else {
            client.execute {
                val activeLevel = client.level
                if (activeLevel != null && activeLevel === level) {
                    for (pos in toRerender) rerenderIfLoaded(activeLevel, pos)
                }
            }
        }
    }

    private fun hidePredicted(level: ClientLevel, miningPos: MiningPos) {
        val pos = BlockPos(miningPos.x, miningPos.y, miningPos.z)
        val section = sectionAt(level, pos)
        if (section == null) {
            session.dropPending(miningPos)
            return
        }
        val packed = (pos.x and 15) or ((pos.y and 15) shl 4) or ((pos.z and 15) shl 8)
        hiddenEntries[miningPos] = HiddenBlock(pos, section, packed)
        rebuildSectionEntry(section)
        hiddenPositions.add(pos)
        hasHidden = true
        rerenderIfLoaded(level, pos)
    }

    private fun removeHidden(level: ClientLevel?, miningPos: MiningPos, rerender: Boolean) {
        val entry = hiddenEntries.remove(miningPos) ?: return
        rebuildSectionEntry(entry.section)
        hiddenPositions.remove(entry.pos)
        hasHidden = hiddenEntries.isNotEmpty()
        if (rerender && level != null && level === Minecraft.getInstance().level) {
            rerenderIfLoaded(level, entry.pos)
        }
    }

    private fun rebuildSectionEntry(section: LevelChunkSection) {
        val locals = ArrayList<Int>()
        for (entry in hiddenEntries.values) {
            if (entry.section === section) locals += entry.packedLocal
        }
        if (locals.isEmpty()) {
            hiddenBySection.remove(section)
        } else {
            hiddenBySection[section] = IntArray(locals.size) { locals[it] }
        }
    }

    private fun dropStaleChunks(level: ClientLevel) {
        val stale = hiddenEntries.entries
            .filter { (_, entry) -> sectionAt(level, entry.pos) !== entry.section }
            .map { it.key }
        for (pos in stale) {
            session.dropPending(pos)
            removeHidden(level, pos, rerender = false)
        }
    }

    private fun rerenderIfLoaded(level: ClientLevel, pos: BlockPos) {
        if (sectionAt(level, pos) == null) return
        val state = level.getBlockState(pos)
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_IMMEDIATE)
    }

    private fun sectionAt(level: ClientLevel, pos: BlockPos): LevelChunkSection? {
        if (level.isOutsideBuildHeight(pos.y)) return null
        val chunk = level.chunkSource.getChunk(
            SectionPos.blockToSectionCoord(pos.x),
            SectionPos.blockToSectionCoord(pos.z),
            ChunkStatus.FULL,
            false,
        ) ?: return null
        val index = level.getSectionIndex(pos.y)
        val sections = chunk.sections
        return if (index in sections.indices) sections[index] else null
    }

    private fun currentCatalog(): MiningBlockCatalog? {
        val blocks = NeuRepo.index?.miningBlocks ?: return null
        if (blocks !== cachedRepoBlocks) {
            cachedRepoBlocks = blocks
            catalog = MiningBlockCatalog(blocks)
        }
        return catalog
    }

    private fun isActive(): Boolean =
        MiningQol.breakPredictionOn && BreakPredictionLogic.isAllowed(GsmMod.skyBlock.inSkyBlock, GsmMod.skyBlock.island)

    private fun toolIdentity(stack: ItemStack, meta: SkyBlockItemUtil.Metadata = SkyBlockItemUtil.metadata(stack)): ToolIdentity {
        val id = meta.id ?: BuiltInRegistries.ITEM.getKey(stack.item).toString()
        return ToolIdentity(id, meta.uuid)
    }

    private fun hasMiningPenalty(player: LocalPlayer): Boolean =
        !player.onGround() || (player.isEyeInFluid(FluidTags.WATER) && !hasAquaAffinity(player))

    private fun hasAquaAffinity(player: LocalPlayer): Boolean {
        if (player.getAttributeValue(Attributes.SUBMERGED_MINING_SPEED) >= 1.0) return true
        val helmet = player.getItemBySlot(EquipmentSlot.HEAD)
        if (helmet.isEmpty) return false
        val level = SkyBlockItemData.tag(helmet)
            ?.getCompound("enchantments")
            ?.orElse(null)
            ?.getInt("aqua_affinity")
            ?.orElse(0)
            ?: 0
        return level > 0
    }

    private fun BlockPos.toMiningPos(): MiningPos = MiningPos(x, y, z)
}
