package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.mining.MiningWaypointRender
import dev.gsm.features.mining.MiningWaypointRender.Mark
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.features.rift.TrapperLogic.Animal
import dev.gsm.features.rift.TrapperQuest.Status
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.chicken.Chicken
import net.minecraft.world.entity.animal.cow.Cow
import net.minecraft.world.entity.animal.equine.Horse
import net.minecraft.world.entity.animal.pig.Pig
import net.minecraft.world.entity.animal.rabbit.Rabbit
import net.minecraft.world.entity.animal.sheep.Sheep
import kotlin.math.ceil

internal object TrapperHelpers : Feature(
    "trapper_helpers", "Trapper Helpers", "finds trevors animal and times the cooldown", Category.FARMING,
    setOf(SkyBlockIsland.FARMING_ISLANDS),
) {
    private val highlight = toggle("highlight_animal", "Highlight animal", true)
    private val animalColor = color("animal_color", "Animal color", 0xFF55FF55.toInt())
    private val areaWaypoint = toggle("area_waypoint", "Area waypoint", true).describedAs("marks the area trevor names")
    private val acceptPrompt = toggle("accept_prompt", "Accept prompt", true).describedAs("sends a clickable message to accept the quest")
    private val callTrevor = toggle("call_trevor", "Call trevor prompt", true).describedAs("sends a clickable /call trevor after a kill")
    private val display = hud("trapper_hud", "Trapper", HudBounds(x = 8f, y = 320f), listOf(
        "Trapper: active", "Animal: TRACKABLE", "Area: Desert Mountain 85m NE", "Height: y 92",
    ))

    private data class Destination(val label: String, val x: Double, val z: Double)

    private val quest = TrapperQuest()
    private var ticks = 0

    @Volatile
    private var target: LivingEntity? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event) }
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { target = null }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerTextHud(this, display, ::hudLines)
    }

    override fun onDisable() = clear()

    private fun clear() {
        quest.reset()
        target = null
        ticks = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (acceptPrompt.value && TrapperLogic.isAcceptPrompt(event.plain)) {
            TrapperLogic.acceptCommand(clickCommands(event.formatted))?.let { sendClickable("Click to accept the trapper quest", it) }
            return
        }
        val parsed = TrapperLogic.chat(event.plain) ?: return
        val playerY = Minecraft.getInstance().player?.blockY ?: 0
        quest.apply(parsed, nowMs(), playerY)
        if (!quest.isActive) target = null
        if (parsed == TrapperLogic.ChatEvent.AnimalDied && callTrevor.value) {
            sendClickable("Click to call trevor", TrapperLogic.CALL_TREVOR_COMMAND)
        }
    }

    private fun clickCommands(component: Component): List<String> = buildList {
        fun visit(node: Component) {
            (node.style.clickEvent as? ClickEvent.RunCommand)?.let { add(it.command) }
            node.siblings.forEach(::visit)
        }
        visit(component)
    }

    private fun sendClickable(text: String, command: String) {
        val client = Minecraft.getInstance()
        client.execute {
            val message = Component.literal("GSM · ").withStyle(ChatFormatting.GRAY).append(
                Component.literal(text).withStyle { it.withColor(ChatFormatting.AQUA).withClickEvent(ClickEvent.RunCommand(command)) },
            )
            client.player?.sendSystemMessage(message)
        }
    }

    private fun tick(client: Minecraft) {
        if (ticks++ % SCAN_INTERVAL != 0) return
        val level = client.level ?: return
        val player = client.player ?: return
        if (!quest.isActive || !highlight.value) {
            target = null
            return
        }
        val previous = target
        val found = level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(SCAN_RANGE)) { entity ->
            entity.isAlive && animal(entity) != null &&
                TrapperLogic.isTrapperHealth(entity.getAttributeBaseValue(Attributes.MAX_HEALTH).toInt())
        }.minByOrNull { it.distanceToSqr(player) }
        target = found
        if (found != null && previous == null) {
            PopupManager.banner("Saw ${animal(found)?.label}!", quest.rarity.orEmpty(), accentColor = ARGB.opaque(animalColor.value),
                sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "trapper_animal")
        }
    }

    private fun animal(entity: LivingEntity): Animal? = when (entity) {
        is Cow -> Animal.COW
        is Horse -> Animal.HORSE
        is Sheep -> Animal.SHEEP
        is Pig -> Animal.PIG
        is Rabbit -> Animal.RABBIT
        is Chicken -> Animal.CHICKEN
        else -> null
    }

    private fun hudLines(): List<String> {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island != SkyBlockIsland.FARMING_ISLANDS) return emptyList()
        val now = nowMs()
        val player = Minecraft.getInstance().player
        return buildList {
            add(when (quest.status(now)) {
                Status.ACTIVE -> "Trapper: active"
                Status.WAITING -> "Trapper: ${ceil(quest.cooldownLeftMs(now) / 1_000.0).toInt()}s"
                Status.READY -> "Trapper: ready"
            })
            if (!quest.isActive) return@buildList
            quest.rarity?.let { add("Animal: $it") }
            val destination = target?.let { Destination("Found", it.x, it.z) }
                ?: quest.area?.let { Destination("Area: ${it.label}", it.x + 0.5, it.z + 0.5) }
            if (player != null && destination != null) {
                val dx = destination.x - player.x
                val dz = destination.z - player.z
                add("${destination.label} ${TrapperLogic.horizontalDistance(dx, dz)}m ${TrapperLogic.heading(dx, dz)}")
            } else {
                quest.areaName?.let { add("Area: $it") }
            }
            quest.targetY?.let { add("Height: y $it") }
        }
    }

    private fun render(event: WorldRenderEvent) {
        if (!quest.isActive) return
        val color = ARGB.opaque(animalColor.value)
        val found = target
        if (found != null && found.isAlive) {
            WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
                val box = found.interpolatedBox(event.tickDelta, inflate = 0.1)
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x40))
                WorldRenderUtil.emitBeacon(this, box.center.x, box.maxY, box.center.z, color, height = 48.0, lineWidth = 1.5f)
            }
            return
        }
        val area = quest.area ?: return
        if (!areaWaypoint.value) return
        val mark = Mark(Position(area.x, quest.targetY ?: area.y, area.z), "Trapper: ${area.label}", color)
        MiningWaypointRender.render(event, listOf(mark), MiningWaypointRender.Style.LABEL, beacon = true)
    }

    private const val SCAN_INTERVAL = 10
    private const val SCAN_RANGE = 96.0
}
