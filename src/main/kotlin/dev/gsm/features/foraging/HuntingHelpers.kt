package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.HuntingLogic.ShardStatus
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.axolotl.Axolotl
import net.minecraft.world.entity.animal.parrot.Parrot
import net.minecraft.world.entity.animal.turtle.Turtle
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Shulker
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Items

internal object HuntingHelpers : Feature(
    "hunting_helpers", "Hunting Helpers", "small hunting helpers", Category.FARMING,
    defaultEnabled = true,
) {
    private val hideonleaf = group("Galatea") { toggle("highlight_hideonleaf", "Highlight Hideonleaf", true) }
    private val hideonleafColor = group("Galatea") { color("hideonleaf_color", "Hideonleaf color", 0xFFFED83D.toInt()) }
    private val shellwise = group("Galatea") { toggle("highlight_shellwise", "Highlight Shellwise", true) }
    private val shellwiseColor = group("Galatea") { color("shellwise_color", "Shellwise color", 0xFFF9801D.toInt()) }
    private val coralot = group("Galatea") { toggle("highlight_coralot", "Highlight Coralot", true) }
    private val coralotColor = group("Galatea") { color("coralot_color", "Coralot color", 0xFF3C44AA.toInt()) }
    private val hideonsun = group("Torrhus Canyon") { toggle("highlight_hideonsun", "Highlight Hideonsun", true) }
    private val hideonsunColor = group("Torrhus Canyon") { color("hideonsun_color", "Hideonsun color", 0xFF169C9C.toInt()) }
    private val blueJay = group("Torrhus Canyon") { toggle("highlight_blue_jay", "Highlight Blue Jay", true) }
    private val blueJayColor = group("Torrhus Canyon") { color("blue_jay_color", "Blue Jay color", 0xFF5E7C16.toInt()) }
    private val lasso = group("Lasso") { toggle("lasso_timer", "Lasso reel timer", true) }
    private val lassoHud = group("Lasso") { hud("lasso_hud", "Lasso", HudBounds(x = 8f, y = 240f), listOf("Lasso: wait 45%")) }
    private val huntingBox = group("Menus") {
        toggle("hunting_box_helper", "Hunting Box helper", true).describedAs("marks shards you have enough of to level up")
    }
    private val attributeLevels = group("Menus") { toggle("attribute_levels", "Attribute menu levels", true) }

    private enum class HuntingMob { HIDEONLEAF, SHELLWISE, CORALOT, HIDEONSUN, BLUE_JAY }

    @Volatile
    private var mobs: Map<LivingEntity, HuntingMob> = emptyMap()

    @Volatile
    private var lassoPercent: Int? = null
    private var ticks = 0

    private val sunShulkers = setOf(DyeColor.YELLOW, DyeColor.ORANGE, DyeColor.BROWN)

    init {
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = ForagingLogic.skyBlockIslands, enabledCheck = { enabled }) {
            tick(it.client)
        }
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = ForagingLogic.skyBlockIslands, enabledCheck = { enabled }, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenus)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, lassoHud, ::lassoDisplay)
    }

    override fun onDisable() = clear()

    private fun clear() {
        mobs = emptyMap()
        lassoPercent = null
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val island = ForagingLogic.island(GsmMod.skyBlock.island)
        if (island == null) {
            clear()
            return
        }
        if (ticks++ % SCAN_INTERVAL != 0) return
        val level = client.level ?: return
        val player = client.player ?: return
        mobs = level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(MOB_RANGE)) { it.isAlive }
            .mapNotNull { entity -> classify(entity, island)?.let { entity to it } }
            .toMap()
        lassoPercent = if (lasso.value) readLasso(client) else null
    }

    private fun classify(entity: LivingEntity, island: ForagingIsland): HuntingMob? = when (island) {
        ForagingIsland.GALATEA -> when {
            entity is Shulker && entity.color == DyeColor.GREEN && hideonleaf.value -> HuntingMob.HIDEONLEAF
            entity is Turtle && shellwise.value -> HuntingMob.SHELLWISE
            entity is Axolotl && coralot.value -> HuntingMob.CORALOT
            else -> null
        }
        ForagingIsland.TORRHUS_CANYON -> when {
            entity is Shulker && entity.color in sunShulkers && hideonsun.value -> HuntingMob.HIDEONSUN
            entity is Parrot && entity.variant == Parrot.Variant.BLUE && blueJay.value -> HuntingMob.BLUE_JAY
            else -> null
        }
    }

    private fun color(mob: HuntingMob): Int = ARGB.opaque(when (mob) {
        HuntingMob.HIDEONLEAF -> hideonleafColor.value
        HuntingMob.SHELLWISE -> shellwiseColor.value
        HuntingMob.CORALOT -> coralotColor.value
        HuntingMob.HIDEONSUN -> hideonsunColor.value
        HuntingMob.BLUE_JAY -> blueJayColor.value
    })

    private fun readLasso(client: Minecraft): Int? {
        val player = client.player ?: return null
        val level = client.level ?: return null
        val target = Leashable.leashableLeashedTo(player).firstOrNull() as? Entity ?: return null
        val threshold = HuntingLogic.lassoReelThreshold(SkyBlockItemUtil.metadata(player.mainHandItem).id)
        return level.getEntitiesOfClass(ArmorStand::class.java, target.boundingBox.inflate(LASSO_BAR_RANGE)) { stand ->
            val name = stand.customName
            name != null && name.string == HuntingLogic.LASSO_BAR_NAME && name.siblings.size == 2
        }.firstNotNullOfOrNull { stand ->
            stand.customName?.siblings?.firstOrNull()?.string?.length?.let { HuntingLogic.lassoPercent(it, threshold) }
        }
    }

    private fun lassoDisplay(preview: Boolean): HudContent? {
        val percent = if (preview) 45 else lassoPercent?.takeIf { lasso.value } ?: return null
        return if (percent == 0) HudText.value("Lasso", "REEL", HudText.GREEN)
        else HudText.value("Lasso", "wait $percent%", HudText.YELLOW)
    }

    private fun render(event: WorldRenderEvent) {
        val targets = mobs
        if (targets.isEmpty()) return
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for ((entity, mob) in targets) {
                if (!entity.isAlive) continue
                val color = color(mob)
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.05), color, ColorUtil.withAlpha(color, 0x30))
            }
        }
    }

    private fun renderMenus(event: ContainerRenderEvent) {
        val title = event.screen.title.string
        when {
            huntingBox.value && HuntingLogic.huntingBoxTitle.matches(title) -> renderHuntingBox(event)
            attributeLevels.value && HuntingLogic.attributeMenuTitle.matches(title) -> renderAttributeLevels(event)
        }
    }

    private fun renderHuntingBox(event: ContainerRenderEvent) {
        val slots = event.screen.chestSlots()
        val rows = slots.size / ROW
        for ((index, slot) in slots.withIndex()) {
            if (isEdge(index, rows) || !slot.isActive || slot.item.isEmpty) continue
            val status = HuntingLogic.shardStatus(SkyBlockItemUtil.metadata(slot.item).lore) ?: continue
            event.highlightSlot(slot, if (status == ShardStatus.READY) READY else NEEDS_UNLOCK)
        }
    }

    private fun renderAttributeLevels(event: ContainerRenderEvent) {
        val slots = event.screen.chestSlots()
        for ((index, slot) in slots.withIndex()) {
            if (index <= ROW || index >= slots.size - ROW || !slot.isActive) continue
            val stack = slot.item
            if (stack.isEmpty || stack.`is`(Items.STAINED_GLASS_PANE.black())) continue
            val level = HuntingLogic.attributeLevel(stack.customName?.string ?: continue) ?: continue
            val color = if (level == HuntingLogic.MAX_ATTRIBUTE_LEVEL) GOLD else CREAM
            drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), level.toString(), color, topLeft = false)
        }
    }

    private fun isEdge(index: Int, rows: Int): Boolean {
        val row = index / ROW
        val column = index % ROW
        return row == 0 || row == rows - 1 || column == 0 || column == ROW - 1
    }

    private const val ROW = 9
    private const val SCAN_INTERVAL = 4
    private const val MOB_RANGE = 48.0
    private const val LASSO_BAR_RANGE = 4.0
    private const val READY = 0x55FF55
    private const val NEEDS_UNLOCK = 0xFFFF55
    private const val GOLD = 0xFFFFAA00.toInt()
    private const val CREAM = 0xFFFFF5D6.toInt()
}
