package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.NameTagRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.DupeClasses
import dev.gsm.features.dungeons.run.LowHealthWatcher
import dev.gsm.features.dungeons.run.TeammateHealthParser
import dev.gsm.features.settings.ClassColors
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.LegacyText
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.player.Player
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerTeam
import java.util.TreeMap

@GsmFeature
internal object DungeonTeammates : Feature(
    "dungeon_teammates", "Dungeon Teammates", "class colors, teammate alerts, deaths and tank range", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val classBoxes = toggle("class_boxes", "Class Colored Teammate Boxes")
    private val classNameTags = group("Name Tags") { toggle("class_name_tags", "Class Colored Name Tags", true) }
    private val classPrefix = group("Name Tags") { toggle("class_prefix", "Class Letter", visibleWhen = { classNameTags.value }) }
    private val dupeClassAlert = toggle("dupe_class_alert", "Duplicate Class Alert", true)
    private val lowHealthAlert = toggle("low_health_alert", "Low Health Teammate Alert")
    private val deathCounter = toggle("death_counter", "Deaths per Player")
    private val deathHud = hud("death_hud", "Deaths", HudBounds(x = 8f, y = 208f), listOf("Steve: 2", "Alex: 1"), toggle = deathCounter)
    private val tankRange = group("Tank") { toggle("tank_range", "Tank Range Ring") }
    private val tankRangeColor = group("Tank") {
        color("tank_range_color", "Ring Color", 0xFF80C985.toInt(), visibleWhen = { tankRange.value || tankProtectedBoxes.value })
    }
    private val tankProtectedBoxes = group("Tank") { toggle("tank_protected_boxes", "Box Teammates in Tank Range") }
    private val showTankRangeHud = group("Tank") { toggle("show_tank_range_hud", "Tank Range HUD") }
    private val tankRangeHud = group("Tank") {
        hud("tank_range_hud", "Tank Range", HudBounds(x = 8f, y = 208f), listOf("Steve: Alex, Jeb", "Out: Notch"), toggle = showTankRangeHud)
    }
    private val startWarning = toggle("start_confirm", "Warn Before Starting Without a Full Party", true)

    private val lowHealth = LowHealthWatcher()
    private val deathLog = DungeonDeathLog()
    private var tankCoverage = emptyList<TankRange.Coverage>()
    private var protectedTeammates = emptySet<String>()
    private var lastDupes = ""
    private var tagSource: Map<String, DungeonClass>? = null
    private var tagsPrefixed = false
    private var tagColorRevision = -1L
    private var tagClasses: Map<String, DungeonClass> = emptyMap()
    private val tags = HashMap<String, Component>()
    private var tick = 0L
    private var run = -1

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<NameTagRenderEvent>(GsmMod.events, handler = ::rewriteNameTag)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, deathHud, preview = { listOf(DungeonDeathLog.line("Steve", 2), DungeonDeathLog.line("Alex", 1)) }) {
            if (deathCounter.value) deathLog.lines() else emptyList()
        }
        HudManager.registerLineHud(this, tankRangeHud, preview = {
            tankRangeLines(TankRange.Coverage("Steve", listOf("Alex", "Jeb"), listOf("Notch")))
        }) { if (showTankRangeHud.value) tankCoverage.flatMap(::tankRangeLines) else emptyList() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || screen.title.string != ReadyParty.MENU_TITLE) return@register
            ScreenMouseEvents.beforeMouseClick(screen).register { _, _ -> warnAboutPartySize(screen) }
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        lowHealth.clear()
        deathLog.clear()
        tankCoverage = emptyList()
        protectedTeammates = emptySet()
        lastDupes = ""
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun warnAboutPartySize(screen: AbstractContainerScreen<*>) {
        if (!enabled || !startWarning.value || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return
        val player = Minecraft.getInstance().player ?: return
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return
        if (slot.container === player.inventory || slot.item.isEmpty || slot.item.hoverName.string.isBlank()) return
        val partySize = ReadyParty.partySize(GsmMod.skyBlock.tabLines) ?: return
        if (partySize >= ReadyParty.FULL_PARTY) return
        PopupManager.toast("party not full", "$partySize/${ReadyParty.FULL_PARTY}", HudText.YELLOW)
    }

    private fun tankRangeLines(coverage: TankRange.Coverage): List<HudLine> {
        val inside = if (coverage.inside.isEmpty()) {
            HudSpan("Nobody", HudText.MUTED)
        } else {
            HudSpan(coverage.inside.joinToString(", "), HudText.GOOD)
        }
        val tank = HudLine(listOf(HudSpan(coverage.tank, ARGB.opaque(DungeonClass.TANK.color)), HudSpan(": ", HudText.LABEL), inside))
        val outside = coverage.outside.takeIf { it.isNotEmpty() }?.let { HudText.line("Out", it.joinToString(", "), HudText.BAD) }
        return listOfNotNull(tank, outside)
    }

    private fun onTick(event: ClientTickEvent) {
        syncRun()
        tick++
        val progress = DungeonState.progress ?: return
        if (DungeonState.runFinished) return
        if (dupeClassAlert.value && progress.elapsedSeconds == 0) checkDupeClasses()
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (lowHealthAlert.value && tick % HEALTH_SCAN_INTERVAL == 0L) checkTeammateHealth(level, player)
        if (tick % TANK_SCAN_INTERVAL == 0L) updateTankRange(level)
    }

    private fun onChat(line: String) {
        syncRun()
        if (deathCounter.value) Minecraft.getInstance().player?.let { deathLog.observe(line, it.gameProfile.name()) }
    }

    private fun checkDupeClasses() {
        val dupes = DupeClasses.describe(DupeClasses.find(DungeonState.teammates))
        if (dupes == lastDupes) return
        lastDupes = dupes
        if (dupes.isNotEmpty()) PopupManager.banner("duplicate class", dupes, HudText.RED, sound = SoundEvents.NOTE_BLOCK_BASS.value())
    }

    private fun checkTeammateHealth(level: ClientLevel, player: LocalPlayer) {
        val scoreboard = level.scoreboard
        val objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return
        val teammates = scoreboard.listPlayerScores(objective).mapNotNull { score ->
            val line = PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(score.owner()), score.ownerName())
            TeammateHealthParser.parse(LegacyText.of(line, bold = true, emptySegments = false))
        }
        for (teammate in lowHealth.observe(teammates, player.gameProfile.name())) {
            PopupManager.banner("low health", "${teammate.name}, ${teammate.health} hp", HudText.RED, sound = SoundEvents.NOTE_BLOCK_BASS.value(), urgent = true)
        }
    }

    private fun updateTankRange(level: ClientLevel) {
        if (!showTankRangeHud.value && !tankRange.value && !tankProtectedBoxes.value) {
            tankCoverage = emptyList()
            protectedTeammates = emptySet()
            return
        }
        val teammates = DungeonState.teammates
        if (DungeonClass.TANK !in teammates.values) {
            tankCoverage = emptyList()
            protectedTeammates = emptySet()
            return
        }
        val members = teamPlayers(level, teammates).map { player ->
            val name = player.gameProfile.name()
            TankRange.Member(name, teammates[name.lowercase()] == DungeonClass.TANK, player.x, player.y, player.z)
        }
        tankCoverage = if (showTankRangeHud.value) TankRange.coverage(members) else emptyList()
        protectedTeammates = if (tankProtectedBoxes.value) TankRange.protectedNames(members) else emptySet()
    }

    private fun teamPlayers(level: ClientLevel, teammates: Map<String, DungeonClass>): List<Player> =
        level.players().filter { it.isAlive && it.gameProfile.name().lowercase() in teammates }

    private fun rewriteNameTag(event: NameTagRenderEvent) {
        if (!classNameTags.value) return
        val player = event.entity as? Player ?: return
        val teammates = DungeonState.teammates
        if (teammates.isEmpty()) return
        val prefix = classPrefix.value
        val colorRevision = ClassColors.revision
        if (teammates !== tagSource || prefix != tagsPrefixed || colorRevision != tagColorRevision) {
            tagSource = teammates
            tagsPrefixed = prefix
            tagColorRevision = colorRevision
            tagClasses = TeammateTagLogic.byName(teammates)
            tags.clear()
        }
        val name = player.scoreboardName
        val tag = tags[name] ?: tagClasses[name]?.let { TeammateTagLogic.tag(name, it, prefix) }?.also { tags[name] = it }
        tag?.let(event::replace)
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || DungeonState.runFinished) return
        val teammates = if (classBoxes.value) DungeonState.teammates else emptyMap()
        val client = Minecraft.getInstance()
        val self = client.player
        val level = client.level
        val tanks = if (tankRange.value && level != null) {
            teamPlayers(level, DungeonState.teammates).filter { DungeonState.teammates[it.gameProfile.name().lowercase()] == DungeonClass.TANK }
        } else emptyList()
        val firstPerson = client.options.cameraType.isFirstPerson
        val shielded = if (tankProtectedBoxes.value && level != null) {
            teamPlayers(level, DungeonState.teammates).filter {
                it.gameProfile.name() in protectedTeammates && (it !== self || !firstPerson)
            }
        } else emptyList()
        if (teammates.isEmpty() && tanks.isEmpty() && shielded.isEmpty()) return
        val players = if (teammates.isEmpty()) emptyList() else level?.players().orEmpty().filter {
            it !== self && it.isAlive && it.gameProfile.name().lowercase() in teammates
        }
        WorldRenderUtil.drawGizmos(event.context) {
            val ringColor = ARGB.opaque(tankRangeColor.value)
            for (tank in tanks) {
                val feet = tank.getPosition(event.tickDelta)
                WorldRenderUtil.emitCircle(this, feet.x, feet.y + RING_LIFT, feet.z, TankRange.RADIUS, TANK_RING_SEGMENTS, ringColor)
            }
            for (player in shielded) {
                WorldRenderUtil.emitBox(this, player.interpolatedBox(event.tickDelta, inflate = 0.05), ringColor)
            }
            for (player in players) {
                val dungeonClass = teammates[player.gameProfile.name().lowercase()] ?: continue
                val color = ARGB.opaque(dungeonClass.color)
                WorldRenderUtil.emitBox(this, player.interpolatedBox(event.tickDelta, inflate = 0.05), color)
            }
        }
    }

    private const val TANK_SCAN_INTERVAL = 5L
    private const val TANK_RING_SEGMENTS = 96
    private const val RING_LIFT = 0.05
    private const val HEALTH_SCAN_INTERVAL = 10L
}

internal object TeammateTagLogic {
    fun byName(teammates: Map<String, DungeonClass>): Map<String, DungeonClass> =
        TreeMap<String, DungeonClass>(String.CASE_INSENSITIVE_ORDER).apply { putAll(teammates) }

    fun tag(name: String, dungeonClass: DungeonClass, classPrefix: Boolean): Component {
        val text = if (classPrefix) "[${dungeonClass.name.first()}] $name" else name
        return Component.literal(text).withColor(dungeonClass.color)
    }
}
