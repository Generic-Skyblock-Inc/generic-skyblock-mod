package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.IslandHelpersLogic.HikerRequest
import dev.gsm.features.rift.TrapperLogic
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.JsonFiles
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.InteractionResult
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal object IslandHelpers : Feature(
    "island_helpers", "island helpers", "farming islands npc solvers and dicer titles", Category.FARMING,
    setOf(SkyBlockIsland.FARMING_ISLANDS, SkyBlockIsland.GARDEN),
) {
    private val hikerSolver = group("farming islands") { toggle("hungry_hiker", "hungry hiker solver", true) }
    private val treasureSolver = group("farming islands") {
        toggle("treasure_hunter", "treasure hunter waypoint", true).describedAs("learns each clue the first time you dig it up")
    }
    private val theodolite = group("farming islands") {
        toggle("theodolite", "theodolite height range", true).describedAs("narrows trevors animal height over readings")
    }
    private val hideDicerTitles = group("garden") { toggle("hide_dicer_titles", "hide dicer drop titles") }

    private val logger = LoggerFactory.getLogger("GSM Island Helpers")
    private val treasureFile by lazy { TreasureSpotFile(FabricLoader.getInstance().configDir.resolve("gsm/treasure-hunter.json")) }
    private val heights = TheodoliteRange()
    private var unreadable = false
    private var hunt: TreasureHunt? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { heights.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            heights.reset()
            hunt?.forgetClue()
        }
        AttackBlockCallback.EVENT.register { _, level, _, pos, _ ->
            if (level is ClientLevel && onFarmingIslands() && treasureSolver.value && hunt?.clue != null) {
                hunt?.dug(TreasureSpot(pos.x, pos.y, pos.z), nowMs())
            }
            InteractionResult.PASS
        }
    }

    @JvmStatic
    fun hidesTitle(title: String): Boolean {
        if (!enabled || !hideDicerTitles.value || GsmMod.skyBlock.island != SkyBlockIsland.GARDEN) return false
        val client = Minecraft.getInstance()
        val held = client.player?.mainHandItem?.let { SkyBlockItemUtil.metadata(it).id }
        if (!IslandHelpersLogic.isDicerDropTitle(title, held)) return false
        client.execute { client.gui.hud.clearTitles() }
        return true
    }

    private fun onFarmingIslands() = enabled && GsmMod.skyBlock.island == SkyBlockIsland.FARMING_ISLANDS

    private fun onChat(line: String) {
        if (GsmMod.skyBlock.island != SkyBlockIsland.FARMING_ISLANDS) return
        if (hikerSolver.value) IslandHelpersLogic.hikerRequest(line)?.let(::answerHiker)
        if (treasureSolver.value) observeTreasure(line)
        if (theodolite.value) TrapperLogic.chat(line)?.let(::observeTrapper)
    }

    private fun answerHiker(request: HikerRequest) {
        val text = when (request) {
            is HikerRequest.Known -> "hungry hiker wants ${request.food}"
            is HikerRequest.Unknown -> "hungry hiker wants food that is ${request.description.lowercase()}"
        }
        ClientFeedback.sendClientMessage(text)
    }

    private fun observeTreasure(line: String) {
        val current = loadedHunt() ?: return
        IslandHelpersLogic.treasureClue(line)?.let { clue ->
            current.clue(clue)
            val target = current.target
            ClientFeedback.sendClientMessage(
                if (target != null) "treasure at ${target.x}, ${target.y}, ${target.z}"
                else "new treasure clue, gsm saves the spot once you dig it up",
            )
            return
        }
        if (!IslandHelpersLogic.isTreasureFound(line)) return
        val learned = current.found(nowMs()) ?: return
        save(current)
        ClientFeedback.sendClientMessage("saved treasure spot ${learned.x}, ${learned.y}, ${learned.z}")
    }

    private fun observeTrapper(event: TrapperLogic.ChatEvent) {
        val y = Minecraft.getInstance().player?.blockY ?: return
        val range = when (event) {
            is TrapperLogic.ChatEvent.QuestStarted -> {
                heights.reset()
                return
            }
            is TrapperLogic.ChatEvent.Height -> heights.reading(y, event.offset)
            TrapperLogic.ChatEvent.ExactHeight -> heights.exact(y)
            else -> return
        }
        ClientFeedback.sendClientMessage(TheodoliteRange.format(range))
    }

    private fun render(event: WorldRenderEvent) {
        if (!onFarmingIslands() || !treasureSolver.value) return
        val target = hunt?.target ?: return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, target.x, target.y, target.z, TREASURE_COLOR, ColorUtil.withAlpha(TREASURE_COLOR, 0x40))
            WorldRenderUtil.emitDistanceText(this, camera, target.x + 0.5, target.y + 1.5, target.z + 0.5, "treasure", TREASURE_COLOR)
        }
    }

    private fun loadedHunt(): TreasureHunt? {
        hunt?.let { return it }
        if (unreadable) return null
        return try {
            TreasureHunt(treasureFile.load()).also { hunt = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read treasure hunter spots", error)
            unreadable = true
            null
        }
    }

    private fun save(current: TreasureHunt) {
        try {
            treasureFile.save(current.learned)
        } catch (error: IOException) {
            logger.warn("Could not save treasure hunter spots", error)
        }
    }

    private const val TREASURE_COLOR = 0xFF02FA27.toInt()
}

internal class TreasureSpotFile(private val path: Path) {
    fun load(): Map<String, TreasureSpot> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, TreasureSpot>>(content)
    }.orEmpty()

    fun save(spots: Map<String, TreasureSpot>) {
        JsonFiles.writeAtomic(path, "gsm-treasure-hunter-", JsonFiles.prettyJson.encodeToString<Map<String, TreasureSpot>>(spots.toSortedMap()))
    }
}
