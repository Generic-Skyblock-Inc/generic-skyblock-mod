package dev.gsm.features.dungeons

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.PetTracker
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.hud.QuiverHud
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object DungeonReadyCheck : Feature(
    "dungeon_ready_check", "Dungeon Ready Check", "shows what you forgot before a run starts", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val checks = multiSelect(
        "checks", "Check", ReadyCheck.entries.map(ReadyCheck::label), ReadyCheck.entries.mapTo(LinkedHashSet(), ReadyCheck::label),
    )
    private val minArrows = slider(
        "min_arrows", "Low Arrows Below", 300.0, 1.0..2_000.0, visibleWhen = { ReadyCheck.ARROWS.label in checks.value },
    )
    private val alert = toggle("alert", "Alert When You Ready Up", true)
    private val display = hud("hud", "Ready Check", HudBounds(x = 0f, y = 60f, anchor = HudAnchor.TOP_CENTER))

    private val store by lazy { ReadyStore(GsmPaths.default.run { resolveFile(readyCheckFile) }) }
    private var loaded: ReadyData? = null
    private val pets = PetTracker()
    private val arrows = ArrowCount()
    private var quiverStack: ItemStack? = null
    private var drankPotion = false
    private var problems = emptyList<ReadyProblem>()
    private var alerted = emptyList<ReadyProblem>()
    private val hinted = mutableSetOf<DungeonClass>()
    private var ticks = 0

    init {
        action("save_setup", "Save Current Setup", ::saveSetup).describedAs("your pet and armor for the class you play")
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.inSkyBlock) onChat(event.plain)
        }
        GsmMod.events.subscribe<TabListUpdateEvent>(enabledCheck = { enabled }) { event ->
            if (GsmMod.skyBlock.inSkyBlock) pets.updateTab(event.lines)
        }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { event ->
            if (++ticks % SCAN_TICKS != 0) return@subscribe
            val player = event.client.player
            if (player != null && GsmMod.skyBlock.inSkyBlock) scan(player) else problems = emptyList()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearRun() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { onDisable() }
        HudManager.registerLineHud(this, display, preview = { hudLines(PREVIEW, HudText.title("Ready Check")) }) {
            hudLines(problems, if (alerted.isEmpty()) HudText.title("Ready Check") else HudText.title("Not Ready", HudText.BAD))
        }
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) pets.updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() {
        clearRun()
        pets.reset()
        arrows.clear()
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> =
        literal("ready", "saves your pet and armor for the dungeon ready check").executes {
            saveSetup()
            1
        }

    private fun clearRun() {
        quiverStack = null
        drankPotion = false
        problems = emptyList()
        alerted = emptyList()
    }

    private fun onChat(message: String) {
        pets.updateChat(message)
        arrows.observe(message)
        val line = stripFormatting(message).trim()
        DungeonReadyCheckLogic.selectedClass(line)?.let(::rememberClass)
        if (GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return
        if (DungeonReadyCheckLogic.drankPotion(line)) drankPotion = true
        val player = Minecraft.getInstance().player ?: return
        if (!DungeonReadyCheckLogic.startsSoon(line, player.gameProfile.name())) return
        scan(player)
        if (!alert.value || problems.isEmpty() || problems == alerted) return
        alerted = problems
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value())
    }

    private fun scan(player: LocalPlayer) {
        val stack = player.inventory.getItem(QuiverHud.QUIVER_SLOT)
        if (stack !== quiverStack) {
            quiverStack = stack
            QuiverHud.stackContents(stack)?.let { arrows.seen(it.count) }
        }
        val waiting = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && DungeonState.progress != null &&
            (DungeonState.realElapsedMs() ?: 0L) < SHOWN_AFTER_START_MS
        if (!waiting) {
            problems = emptyList()
            return
        }
        DungeonState.teammates[player.gameProfile.name().lowercase()]?.let(::rememberClass)
        val data = data()
        val setup = data.setups[data.lastClass]
        val picked = ReadyCheck.entries.filterTo(HashSet()) { it.label in checks.value }
        if (setup == null) data.lastClass?.let { offerSave(it, picked) }
        problems = DungeonReadyCheckLogic.problems(
            ReadyState(pets.status, wornArmor(player), arrows.left, drankPotion),
            setup, className(data.lastClass), picked, minArrows.value.toInt(),
        )
    }

    private fun offerSave(dungeonClass: DungeonClass, picked: Set<ReadyCheck>) {
        if (ReadyCheck.PET !in picked && ReadyCheck.ARMOR !in picked || !hinted.add(dungeonClass)) return
        ClientFeedback.sendClickable("ready check: no ${className(dungeonClass)} setup yet, click to save the pet and armor you have on", "/gsm ready")
    }

    private fun wornArmor(player: LocalPlayer): Map<ReadySlot, ReadyPiece> = buildMap {
        for (slot in ReadySlot.entries) {
            val item = SkyBlockItemUtil.metadata(player.getItemBySlot(slot.slot))
            put(slot, ReadyPiece(item.id ?: continue, stripFormatting(item.displayName)))
        }
    }

    private fun saveSetup() {
        val player = Minecraft.getInstance().player
        if (player == null || !GsmMod.skyBlock.inSkyBlock) return ClientFeedback.sendClientMessage("ready check: join skyblock to save a setup")
        if (!enabled) return ClientFeedback.sendClientMessage("ready check: turn on dungeon ready check first")
        DungeonState.teammates[player.gameProfile.name().lowercase()]?.let(::rememberClass)
        val data = data()
        val dungeonClass = data.lastClass
            ?: return ClientFeedback.sendClientMessage("ready check: class not known yet, save it inside a dungeon")
        val setup = ReadySetup(pets.status?.pet?.name, wornArmor(player))
        if (!save(data.copy(setups = data.setups + (dungeonClass to setup)))) return
        val pet = setup.pet ?: "no pet seen yet"
        ClientFeedback.sendClientMessage("ready check: saved your ${className(dungeonClass)} setup, $pet and ${setup.armor.size} armor pieces")
    }

    private fun rememberClass(dungeonClass: DungeonClass) {
        val data = data()
        if (data.lastClass != dungeonClass) save(data.copy(lastClass = dungeonClass))
    }

    private fun data(): ReadyData = loaded ?: runCatching(store::load).getOrDefault(ReadyData()).also { loaded = it }

    private fun save(data: ReadyData): Boolean {
        loaded = data
        return runCatching { store.save(data) }
            .onFailure { ClientFeedback.sendClientError("ready check: couldnt save your setup") }.isSuccess
    }

    private fun className(dungeonClass: DungeonClass?): String = dungeonClass?.name?.lowercase() ?: "dungeon"

    private fun hudLines(problems: List<ReadyProblem>, title: HudLine): List<HudLine> =
        if (problems.isEmpty()) emptyList() else listOf(title) + problems.map(::problemLine)

    private fun problemLine(problem: ReadyProblem): HudLine = HudLine(listOfNotNull(
        HudSpan("${problem.label}: ", HudText.LABEL),
        HudSpan(problem.value, HudText.BAD),
        problem.want?.let { HudSpan(", want $it", HudText.VALUE) },
    ))

    private val PREVIEW = listOf(
        ReadyProblem("Pet", "Sheep", "Golden Dragon"),
        ReadyProblem("Arrows", "120 left", null),
        ReadyProblem("Dungeon potion", "None", null),
    )
    private const val SCAN_TICKS = 10
    private const val SHOWN_AFTER_START_MS = 10_000L
}
