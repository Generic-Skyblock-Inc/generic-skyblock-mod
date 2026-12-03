package dev.gsm.features.foraging

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.foraging.HuntingLogic.FusionAction
import dev.gsm.features.foraging.HuntingLogic.ParticleShape
import dev.gsm.features.foraging.HuntingLogic.ShardStatus
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.render.ContainerSearch
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.interpolatedBox
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.animal.axolotl.Axolotl
import net.minecraft.world.entity.animal.frog.Tadpole
import net.minecraft.world.entity.animal.parrot.Parrot
import net.minecraft.world.entity.animal.turtle.Turtle
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Shulker
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object HuntingHelpers : Feature(
    "hunting_helpers", "Hunting Helpers", "shard mob highlights, lasso, fusion and hunting menus", Category.HUNTING,
    defaultEnabled = true,
) {
    private val hideonleaf = group("Galatea") { toggle("highlight_hideonleaf", "Highlight Hideonleaf", true) }
    private val hideonleafColor = group("Galatea") { color("hideonleaf_color", "Hideonleaf Color", 0xFFFED83D.toInt()) }
    private val shellwise = group("Galatea") { toggle("highlight_shellwise", "Highlight Shellwise", true) }
    private val shellwiseColor = group("Galatea") { color("shellwise_color", "Shellwise Color", 0xFFF9801D.toInt()) }
    private val coralot = group("Galatea") { toggle("highlight_coralot", "Highlight Coralot", true) }
    private val coralotColor = group("Galatea") { color("coralot_color", "Coralot Color", 0xFF3C44AA.toInt()) }
    private val invisibug = group("Galatea") { toggle("highlight_invisibug", "Highlight Invisibug", true) }
    private val invisibugColor = group("Galatea") { color("invisibug_color", "Invisibug Color", 0xFFFF5555.toInt()) }
    private val birries = group("Galatea") { toggle("highlight_birries", "Highlight Birries", true) }
    private val birriesColor = group("Galatea") { color("birries_color", "Birries Color", 0xFF55FF55.toInt()) }
    private val hideonsun = group("Torrhus Canyon") { toggle("highlight_hideonsun", "Highlight Hideonsun", true) }
    private val hideonsunColor = group("Torrhus Canyon") { color("hideonsun_color", "Hideonsun Color", 0xFF169C9C.toInt()) }
    private val blueJay = group("Torrhus Canyon") { toggle("highlight_blue_jay", "Highlight Blue Jay", true) }
    private val blueJayColor = group("Torrhus Canyon") { color("blue_jay_color", "Blue Jay Color", 0xFF5E7C16.toInt()) }
    private val cinderbat = group("Crimson Isle") { toggle("highlight_cinderbat", "Highlight Cinderbat", true) }
    private val cinderbatColor = group("Crimson Isle") { color("cinderbat_color", "Cinderbat Color", 0xFF00FF00.toInt()) }
    private val lasso = group("Lasso") { toggle("lasso_timer", "Lasso Reel Timer", true) }
    private val lassoReelAlert = group("Lasso") { toggle("lasso_reel_alert", "Reel Alert", true) }
    private val lassoHud = group("Lasso") { hud("lasso_hud", "Lasso", HudBounds(x = 0f, y = 38f, anchor = HudAnchor.CENTER), listOf("Lasso: wait 45%")) }
    private val huntingBox = group("Menus") {
        toggle("hunting_box_helper", "Highlight Upgradable Shards", true)
    }
    private val attributeLevels = group("Menus") { toggle("attribute_levels", "Attribute Menu Levels", true) }
    private val repeatFusionKey = group("Fusion") { keybind("repeat_fusion_key", "Repeat Fusion Key") }
    private val confirmFusionKey = group("Fusion") { keybind("confirm_fusion_key", "Confirm Fusion Key") }
    private val capsuleLabels = group("Labels") { toggle("critter_capsule_labels", "Critter Capsule Labels", true) }
    private val floorDropLabels = group("Labels") { toggle("floor_drop_labels", "Floor Drop Labels", true) }

    private class WorldLabel(val anchor: Entity?, val position: Vec3, val text: String, val color: Int) {
        fun positionAt(tickDelta: Float): Vec3 = anchor?.getPosition(tickDelta)?.add(0.0, anchor.bbHeight + LABEL_LIFT, 0.0) ?: position
    }

    private enum class HuntingMob { HIDEONLEAF, SHELLWISE, CORALOT, BIRRIES, HIDEONSUN, BLUE_JAY, CINDERBAT }

    @Volatile
    private var mobs: Map<LivingEntity, HuntingMob> = emptyMap()

    @Volatile
    private var labels: List<WorldLabel> = emptyList()

    @Volatile
    private var lassoPercent: Int? = null

    @Volatile
    private var invisibugs: List<Vec3> = emptyList()
    private val invisibugIds = mutableSetOf<Int>()
    private val particleTap = ParticlePacketTap(LoggerFactory.getLogger("GSM Hunting Helpers"), "invisibug")
    private var ticks = 0

    private val sunShulkers = setOf(DyeColor.YELLOW, DyeColor.ORANGE, DyeColor.BROWN)
    private val labelIslands = ForagingLogic.skyBlockIslands + SkyBlockIsland.CRITTER_SAFARI
    private val scannedIslands = labelIslands + SkyBlockIsland.CRIMSON_ISLE

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = scannedIslands, enabledCheck = { enabled }, handler = ::render)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderMenus)
        listen<KeyPressEvent>(GsmMod.events, priority = 25, handler = ::onKey)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, lassoHud, ::lassoDisplay)
    }

    override fun onDisable() = clear()

    private fun clear() {
        stopInvisibugs()
        mobs = emptyMap()
        labels = emptyList()
        lassoPercent = null
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in scannedIslands) {
            clear()
            return
        }
        if (ticks++ % SCAN_INTERVAL != 0) return
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            clear()
            return
        }
        val island = ForagingLogic.island(GsmMod.skyBlock.island)
        val onCrimsonIsle = GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE
        mobs = if (island == null && !(onCrimsonIsle && cinderbat.value)) emptyMap() else {
            level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(MOB_RANGE)) { it.isAlive }
                .mapNotNull { entity -> classify(entity, island)?.takeIf { visible(it, entity, player) }?.let { entity to it } }
                .toMap()
        }
        val previousLasso = lassoPercent
        lassoPercent = if (lasso.value && island != null) readLasso(client) else null
        if (invisibug.value && island == ForagingIsland.GALATEA) {
            startInvisibugTap(client, level)
            invisibugs = visibleInvisibugs(level, player)
        } else {
            stopInvisibugs()
        }
        if (lassoReelAlert.value && lassoPercent == 0 && previousLasso != 0) {
            ClientFeedback.sendTitle("reel", fadeIn = 0, stay = 20, fadeOut = 5)
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), pitch = 1f)
        }
        val labelsShown = GsmMod.skyBlock.island in labelIslands && (capsuleLabels.value || floorDropLabels.value)
        labels = if (labelsShown) scanLabels(level, player) else emptyList()
    }

    private fun startInvisibugTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            if (packet.particle.type != ParticleTypes.CRIT) return@attach
            val shape = ParticleShape(packet.count, Triple(packet.xDist, packet.yDist, packet.zDist), packet.alwaysShow())
            if (!HuntingLogic.isInvisibugParticle(shape)) return@attach
            val position = Vec3(packet.x, packet.y, packet.z)
            client.execute {
                if (client.level === level && isCurrent()) markInvisibug(level, position)
            }
        }
    }

    private fun markInvisibug(level: ClientLevel, position: Vec3) {
        val marker = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(position, 1.0, 2.0, 1.0)).singleOrNull() ?: return
        if (marker.isMarker && marker.customName == null && marker.mainHandItem.isEmpty) invisibugIds.add(marker.id)
    }

    private fun visibleInvisibugs(level: ClientLevel, player: LocalPlayer): List<Vec3> = buildList {
        val iterator = invisibugIds.iterator()
        while (iterator.hasNext()) {
            val marker = level.getEntity(iterator.next())
            if (marker == null || marker.isRemoved) {
                iterator.remove()
                continue
            }
            if (marker.distanceToSqr(player) <= INVISIBUG_RANGE * INVISIBUG_RANGE && player.hasLineOfSight(marker)) add(marker.position())
        }
    }

    private fun stopInvisibugs() {
        particleTap.detach()
        invisibugIds.clear()
        invisibugs = emptyList()
    }

    private fun scanLabels(level: ClientLevel, player: LocalPlayer): List<WorldLabel> {
        val area = player.boundingBox.inflate(LABEL_RANGE)
        val displays = level.getEntitiesOfClass(Display.ItemDisplay::class.java, area) { !it.itemStack.isEmpty }
        return buildList {
            if (capsuleLabels.value) {
                for (display in displays) {
                    capsuleLabel(display, display.itemStack, player)?.let(::add)
                }
                for (item in level.getEntitiesOfClass(ItemEntity::class.java, area) { it.isAlive }) {
                    capsuleLabel(item, item.item, player)?.let(::add)
                }
            }
            if (floorDropLabels.value) {
                val strings = displays.filter { it.itemStack.`is`(Items.STRING) }.map { BlockCoord(it.blockX, it.blockY, it.blockZ) to it }
                for (block in HuntingLogic.floorDropBlocks(strings.map { it.first })) {
                    if (strings.none { (coord, display) -> coord == block && player.hasLineOfSight(display) }) continue
                    add(WorldLabel(null, Vec3(block.x + 0.5, block.y + 1.0 + LABEL_LIFT, block.z + 0.5), FLOOR_DROP_LABEL, HudText.YELLOW))
                }
            }
        }
    }

    private fun capsuleLabel(entity: Entity, stack: ItemStack, player: LocalPlayer): WorldLabel? {
        val text = HuntingLogic.capsuleLabel(SkyBlockItemUtil.metadata(stack).id) ?: return null
        if (!player.hasLineOfSight(entity)) return null
        return WorldLabel(entity, entity.position(), text, HudText.AQUA)
    }

    private fun classify(entity: LivingEntity, island: ForagingIsland?): HuntingMob? = when (island) {
        null -> HuntingMob.CINDERBAT.takeIf { entity is Bat && cinderbat.value && HuntingLogic.isCinderbat(entity.health, entity.maxHealth) }
        ForagingIsland.GALATEA -> when {
            entity is Shulker && entity.color == DyeColor.GREEN && hideonleaf.value -> HuntingMob.HIDEONLEAF
            entity is Turtle && shellwise.value -> HuntingMob.SHELLWISE
            entity is Axolotl && coralot.value -> HuntingMob.CORALOT
            entity is Tadpole && birries.value -> HuntingMob.BIRRIES
            else -> null
        }
        ForagingIsland.TORRHUS_CANYON -> when {
            entity is Shulker && entity.color in sunShulkers && hideonsun.value -> HuntingMob.HIDEONSUN
            entity is Parrot && entity.variant == Parrot.Variant.BLUE && blueJay.value -> HuntingMob.BLUE_JAY
            else -> null
        }
    }

    private fun visible(mob: HuntingMob, entity: LivingEntity, player: LocalPlayer): Boolean = when (mob) {
        HuntingMob.BIRRIES -> entity.distanceToSqr(player) <= BIRRIES_RANGE * BIRRIES_RANGE && player.hasLineOfSight(entity)
        HuntingMob.CINDERBAT -> player.hasLineOfSight(entity)
        else -> true
    }

    private fun color(mob: HuntingMob): Int = ARGB.opaque(when (mob) {
        HuntingMob.HIDEONLEAF -> hideonleafColor.value
        HuntingMob.SHELLWISE -> shellwiseColor.value
        HuntingMob.CORALOT -> coralotColor.value
        HuntingMob.BIRRIES -> birriesColor.value
        HuntingMob.HIDEONSUN -> hideonsunColor.value
        HuntingMob.BLUE_JAY -> blueJayColor.value
        HuntingMob.CINDERBAT -> cinderbatColor.value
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
        if (!preview && (!lasso.value || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in ForagingLogic.skyBlockIslands)) return null
        val percent = if (preview) 45 else lassoPercent ?: return null
        return if (percent == 0) HudText.value("lasso", "reel", HudText.GREEN)
        else HudText.value("lasso", "wait $percent%", HudText.YELLOW)
    }

    private fun render(event: WorldRenderEvent) {
        val targets = mobs
        val shown = labels
        val bugs = invisibugs
        if (targets.isEmpty() && shown.isEmpty() && bugs.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for ((entity, mob) in targets) {
                if (!entity.isAlive) continue
                val color = color(mob)
                WorldRenderUtil.emitBox(this, entity.interpolatedBox(event.tickDelta, inflate = 0.05), color, ColorUtil.withAlpha(color, 0x30))
            }
            val bugColor = ARGB.opaque(invisibugColor.value)
            for (bug in bugs) {
                val box = AABB.ofSize(bug.add(0.0, INVISIBUG_LIFT, 0.0), INVISIBUG_SIZE, INVISIBUG_SIZE, INVISIBUG_SIZE)
                WorldRenderUtil.emitBox(this, box, bugColor, ColorUtil.withAlpha(bugColor, 0x50))
            }
            for (label in shown) {
                val at = label.positionAt(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, at.x, at.y, at.z, label.text, label.color)
            }
        }
    }

    private fun onKey(event: KeyPressEvent) {
        if (event.consumed || ContainerSearch.screenTakesText()) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val input = InputConstants.getKey(event.key)
        if (input == InputConstants.UNKNOWN) return
        val action = HuntingLogic.fusionAction(screen.title.string, input.name, repeatFusionKey.value, confirmFusionKey.value) ?: return
        val player = client.player ?: return
        if (screen.menu !== player.containerMenu || !screen.menu.carried.isEmpty) return
        val slot = screen.chestSlots().firstOrNull { it.hasItem() && isFusionButton(it, action) } ?: return
        event.consume()
        ContainerOverlays.clickSlot(screen, slot.index, OverlayButton.LEFT)
    }

    private fun isFusionButton(slot: Slot, action: FusionAction): Boolean = when (action) {
        FusionAction.REPEAT -> HuntingLogic.isRepeatFusionButton(SkyBlockItemUtil.metadata(slot.item).displayName)
        FusionAction.CONFIRM -> slot.item.`is`(Items.DYED_TERRACOTTA.lime())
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
    private const val INVISIBUG_RANGE = 32.0
    private const val BIRRIES_RANGE = 16.0
    private const val INVISIBUG_SIZE = 0.6
    private const val INVISIBUG_LIFT = 0.2
    private const val SCAN_INTERVAL = 4
    private const val MOB_RANGE = 48.0
    private const val LASSO_BAR_RANGE = 4.0
    private const val LABEL_RANGE = 48.0
    private const val LABEL_LIFT = 0.6
    private const val FLOOR_DROP_LABEL = "floor drop"
    private const val READY = 0x55FF55
    private const val NEEDS_UNLOCK = 0xFFFF55
    private const val GOLD = 0xFFFFAA00.toInt()
    private const val CREAM = 0xFFFFF5D6.toInt()
}
