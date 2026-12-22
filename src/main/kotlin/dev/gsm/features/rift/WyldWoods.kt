package dev.gsm.features.rift

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.component.DataComponents
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand

@GsmFeature
internal object WyldWoods : Feature(
    "wyld_woods", "Wyld Woods", "larva and odonata highlights and shy crux warning", Category.RIFT,
    setOf(SkyBlockIsland.RIFT), defaultEnabled = true,
) {
    private val larvas = toggle("larva_highlight", "Larva Highlight", true)
    private val odonatas = toggle("odonata_highlight", "Odonata Highlight", true)
    private val shyWarning = toggle("shy_warning", "Shy Crux Warning", true)
    private val wyldColor = color("wyld_color", "Highlight Color", 0xFFFFAA00.toInt(), visibleWhen = { larvas.value || odonatas.value })

    private var shyNearby = false
    private var ticks = 0

    @Volatile
    private var wyldMobs = emptyList<ArmorStand>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clearWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearWorld() }
    }

    override fun onDisable() = clearWorld()

    private fun clearWorld() {
        wyldMobs = emptyList()
        shyNearby = false
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (ticks++ % SCAN_INTERVAL != 0) return
        wyldMobs = scanWyldMobs(level, player)
        checkShy(level, player)
    }

    private fun checkShy(level: ClientLevel, player: LivingEntity) {
        val shy = shyWarning.value && level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(ShyCrux.WARNING_RANGE)) { entity ->
            entity !== player && entity.isAlive && ShyCrux.isShy(entity.name.string) && player.hasLineOfSight(entity)
        }.isNotEmpty()
        if (shy && !shyNearby) {
            PopupManager.banner("Look away!", "shy crux", accentColor = SHY_COLOR, durationMs = 1_500L,
                sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "rift_shy", urgent = true)
        }
        shyNearby = shy
    }

    private fun scanWyldMobs(level: ClientLevel, player: LivingEntity): List<ArmorStand> {
        val held = SkyBlockItemUtil.metadata(player.mainHandItem).id
        val wanted = buildList {
            if (larvas.value && held == LARVA_HOOK) add(LARVA_SKULL to EquipmentSlot.HEAD)
            if (odonatas.value && held == ODONATA_BOTTLE) add(ODONATA_SKULL to EquipmentSlot.MAINHAND)
        }
        if (wanted.isEmpty()) return emptyList()
        val skulls = SkyHanniRepo.skulls.value ?: return emptyList()
        return level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(WYLD_RANGE)) { it.isAlive }.filter { stand ->
            wanted.any { (key, slot) -> skulls.matches(key, skullHash(stand, slot)) }
        }
    }

    private fun skullHash(stand: ArmorStand, slot: EquipmentSlot): String? {
        val profile = stand.getItemBySlot(slot).get(DataComponents.PROFILE)?.partialProfile() ?: return null
        return profile.properties().get("textures").firstNotNullOfOrNull { SkullTextures.textureHash(it.value()) }
    }

    private fun render(event: WorldRenderEvent) {
        val mobs = wyldMobs
        if (mobs.isEmpty()) return
        val color = ARGB.opaque(wyldColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (mob in mobs) {
                if (!mob.isAlive) continue
                WorldRenderUtil.emitBox(this, mob.interpolatedBox(event.tickDelta, inflate = 0.1), color, ColorUtil.withAlpha(color, 0x30))
            }
        }
    }

    private const val LARVA_HOOK = "LARVA_HOOK"
    private const val ODONATA_BOTTLE = "EMPTY_ODONATA_BOTTLE"
    private const val LARVA_SKULL = "RIFT_LARVA"
    private const val ODONATA_SKULL = "MOB_ODONATA"
    private const val WYLD_RANGE = 32.0
    private const val SCAN_INTERVAL = 4
    private const val SHY_COLOR = 0xFFFFFF55.toInt()
}
