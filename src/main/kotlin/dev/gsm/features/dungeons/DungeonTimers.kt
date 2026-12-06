package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SoundEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.score.DungeonScore as ScoreHud
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import java.util.Locale

@GsmFeature
internal object DungeonTimers : Feature(
    "dungeon_timers", "Dungeon Timers", "class cooldowns, key, run and requeue timers", Category.DUNGEONS,
) {
    private val abilities = group("Class Abilities") { toggle("ability_cooldowns", "Class Ability Cooldowns", true) }
    private val abilityHud = group("Class Abilities") {
        hud("ability_hud", "Class Abilities", HudBounds(x = 0f, y = -78f, anchor = HudAnchor.BOTTOM_CENTER), listOf("guided sheep: 12.4s"))
    }
    private val springBoots = group("Spring Boots") { toggle("spring_boots", "Spring Boots Charge", true) }
    private val springHud = group("Spring Boots") {
        hud("spring_hud", "Spring Boots", HudBounds(x = 0f, y = 24f, anchor = HudAnchor.CENTER), listOf("spring: 54% (33 blocks)"))
    }
    private val keyTimer = group("Keys") { toggle("key_timer", "Key Held Timer", true) }
    private val keyHud = group("Keys") {
        hud("key_hud", "Key Timer", HudBounds(x = -8f, y = 120f, anchor = HudAnchor.TOP_RIGHT), listOf("wither key: 14s"))
    }
    private val runTimer = group("Run Timer") { toggle("run_timer", "Real and in Game Time", true) }
    private val runHud = group("Run Timer") {
        hud("run_hud", "Run Timer", HudBounds(x = 8f, y = 160f),
            listOf("real: 5:12.3", "in game: 5:08", "lag: 3.3s", "solo 300: 4:55.1"))
    }
    private val requeue = group("Requeue") { toggle("requeue_cooldown", "Requeue Cooldown", true) }
    private val requeueHud = group("Requeue") {
        hud("requeue_hud", "Requeue Cooldown", HudBounds(x = 0f, y = 76f, anchor = HudAnchor.TOP_CENTER), listOf("requeue: 24s"))
    }

    private val catacombs = setOf(SkyBlockIsland.CATACOMBS)
    private val classAbilities = ClassAbilityCooldowns()
    private val spring = SpringBootsCharge()
    private val keys = DungeonKeyTracker()
    private val keyHold = KeyHoldTimer()
    private val requeueCooldown = RequeueCooldown()
    private val solo = SoloClearTimer()
    private val plingSound = SoundEvents.NOTE_BLOCK_PLING.value().location()
    private val fireworkSound = SoundEvents.FIREWORK_ROCKET_LAUNCH.location()
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<SoundEvent>(GsmMod.events, handler = ::onSound)
        GsmMod.events.subscribe<WorldChangeEvent> { clearRun() }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearRun()
            requeueCooldown.clear()
        }
        HudManager.registerLineHud(this, abilityHud, everyFrame = true, islands = catacombs, preview = {
            listOf(abilityLine(ClassAbility.GUIDED_SHEEP, 12_400))
        }) {
            if (!abilities.value || !inCatacombs()) return@registerLineHud emptyList()
            classAbilities.active(nowMs()).map { (ability, remaining) -> abilityLine(ability, remaining) }
        }
        HudManager.registerLineHud(this, springHud, preview = { listOf(springLine(54, 33f)) }) {
            if (!springBoots.value || spring.blocks <= 0f) return@registerLineHud emptyList()
            listOf(springLine(spring.percent.toInt(), spring.blocks))
        }
        HudManager.registerLineHud(this, keyHud, islands = catacombs, preview = { listOf(keyLine(DoorKind.WITHER, 14_000)) }) {
            if (!keyTimer.value || !inCatacombs()) return@registerLineHud emptyList()
            keyHold.held(nowMs()).map { (kind, held) -> keyLine(kind, held) }
        }
        HudManager.registerLineHud(this, runHud, everyFrame = true, islands = catacombs, preview = ::runPreview, lines = ::runLines)
        HudManager.registerLineHud(this, requeueHud, preview = { listOf(requeueLine(24_000)) }) {
            val remaining = requeueCooldown.remaining(nowMs())?.takeIf { requeue.value && GsmMod.skyBlock.inSkyBlock }
                ?: return@registerLineHud emptyList()
            listOf(requeueLine(remaining))
        }
    }

    override fun onDisable() {
        clearRun()
        requeueCooldown.clear()
    }

    internal fun requeueRemainingMs(now: Long): Long? = requeueCooldown.remaining(now)

    private fun clearRun() {
        classAbilities.clear()
        spring.reset()
        keys.clear()
        keyHold.clear()
        solo.clear()
    }

    private fun inCatacombs(): Boolean = GsmMod.skyBlock.inSkyBlock && GsmMod.skyBlock.island in catacombs

    private fun onChat(line: String) {
        val now = nowMs()
        Minecraft.getInstance().player?.let { requeueCooldown.observe(line, it.gameProfile.name(), now) }
        if (!inCatacombs()) return
        classAbilities.observe(line, now)
        keys.observe(line)
        keyHold.update(keys, now)
    }

    private fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            clearRun()
        }
        val player = event.client.player
        if (player == null || !wearingSpringBoots(player) || !player.isShiftKeyDown || !player.onGround()) spring.reset()
        if (inCatacombs()) {
            solo.observe(DungeonState.teammates.size == 1, ScoreHud.currentScore()?.total, DungeonState.realElapsedMs())
        }
    }

    private fun onSound(event: SoundEvent) {
        if (!springBoots.value || !GsmMod.skyBlock.inSkyBlock) return
        val player = Minecraft.getInstance().player ?: return
        val sound = event.sound
        if (player.distanceToSqr(sound.x, sound.y, sound.z) > OWN_SOUND_RANGE_SQ) return
        when (sound.identifier) {
            plingSound -> if (wearingSpringBoots(player) && player.isShiftKeyDown && player.onGround()) spring.onPling(sound.pitch)
            fireworkSound -> spring.onFirework(sound.pitch)
        }
    }

    private fun wearingSpringBoots(player: LocalPlayer): Boolean =
        SkyBlockItemUtil.metadata(player.getItemBySlot(EquipmentSlot.FEET)).id == SPRING_BOOTS

    private fun runLines(): List<HudLine> {
        if (!runTimer.value || !inCatacombs() || DungeonState.progress == null) return emptyList()
        val real = DungeonState.realElapsedMs() ?: return emptyList()
        val scoreboard = DungeonState.scoreboardSeconds
        return listOfNotNull(
            realLine(real),
            inGameLine(scoreboard),
            RunClock.lagMs(real, scoreboard)?.let(::lagLine),
            solo.clearedAtMs?.let(::soloLine),
        )
    }

    private fun runPreview(): List<HudLine> =
        listOf(realLine(312_300), inGameLine(308), lagLine(3_300), soloLine(295_100))

    private fun abilityLine(ability: ClassAbility, remainingMs: Long): HudLine =
        HudText.line(ability.label.lowercase(Locale.ROOT), RunClock.formatSeconds(remainingMs), HudText.WARN)

    private fun springLine(percent: Int, blocks: Float): HudLine = HudLine(listOf(
        HudSpan("spring: ", HudText.LABEL),
        HudSpan("$percent%", chargeColor(percent)),
        HudSpan(" (${blocks.toString().removeSuffix(".0")} blocks)", HudText.MUTED),
    ))

    private fun chargeColor(percent: Int): Int = when {
        percent >= FULL_CHARGE_PERCENT -> HudText.GOOD
        percent >= HALF_CHARGE_PERCENT -> HudText.WARN
        else -> HudText.BAD
    }

    private fun keyLine(kind: DoorKind, heldMs: Long): HudLine = HudLine(listOf(
        HudSpan("${kind.name.lowercase()} key", keyColor(kind)),
        HudSpan(": ", HudText.LABEL),
        HudSpan("${heldMs / 1000}s", HudText.AQUA),
    ))

    private fun keyColor(kind: DoorKind): Int = when (kind) {
        DoorKind.WITHER -> WITHER_KEY_COLOR
        DoorKind.BLOOD -> BLOOD_KEY_COLOR
    }

    private fun requeueLine(remainingMs: Long): HudLine = HudText.line("requeue", "${(remainingMs + 999) / 1000}s", HudText.WARN)

    private fun realLine(realMs: Long): HudLine = HudText.line("real", RunClock.format(realMs), HudText.AQUA)

    private fun inGameLine(seconds: Int): HudLine =
        HudText.line("in game", "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}")

    private fun lagLine(lagMs: Long): HudLine = HudText.line("lag", RunClock.formatSeconds(lagMs), HudText.WARN)

    private fun soloLine(clearedMs: Long): HudLine = HudText.line("solo 300", RunClock.format(clearedMs), HudText.GOOD)

    private const val SPRING_BOOTS = "SPRING_BOOTS"
    private const val FULL_CHARGE_PERCENT = 100
    private const val HALF_CHARGE_PERCENT = 50
    private const val WITHER_KEY_COLOR = 0xFF555555.toInt()
    private const val BLOOD_KEY_COLOR = 0xFFFF5555.toInt()
    private const val OWN_SOUND_RANGE_SQ = 9.0
}
