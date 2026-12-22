package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.animal.sniffer.Sniffer
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB

@GsmFeature
internal object FishingAlerts : Feature("fishing_alerts", "Fishing Alerts", "fishing reminders and warnings", Category.FISHING) {
    private val gear = alertList(FishingAlert.Group.GEAR).describedAs("open your bait sack once to sync it")
    private val world = alertList(FishingAlert.Group.WORLD)
    private val dayNightFishingOnly = toggle("day_night_fishing_only", "Only While Fishing", true) { on(FishingAlert.DAY_NIGHT) }
    private val pets = alertList(FishingAlert.Group.PETS)

    private val armorWarning = ArmorWarning()
    private val dayNightWatch = DayNightWatch()
    private val airWatch = AirWatch()
    private val nessieWatch = NessieWatch()
    private val consumableWatch = ConsumableExpiryWatch()
    private var baitSackWarned = false
    private var rodPartWarned = false
    private var noTikiWarned = false
    private var castStartedAt: Long? = null
    private var lastCatchAt: Long = 0L
    private var jawbusAlive = false
    private var jawbusSpawnedAt = 0L
    private var jawbusSeenEntity = false
    private var lastRodId: String? = null
    private var fishedAt: Long? = null
    private var fullBuckets = emptySet<Int>()
    private var ticks = 0
    private val shownAlerts = ShownParts(FishingAlert.entries, ::stop)

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event) }
        listen<FishingCatch>(GsmMod.events) { catch ->
            lastCatchAt = catch.time
            if (on(FishingAlert.JAWBUS) && catch.creature == "Lord Jawbus") {
                jawbusAlive = true
                jawbusSpawnedAt = catch.time
                jawbusSeenEntity = false
                alert("lord jawbus spawned", "invulnerable", ChatFormatting.GOLD)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun chat(event: ChatMessageEvent) {
        val plain = event.plain
        val clean = cleanFishingText(plain)
        if (on(FishingAlert.BAIT_SACK)) BaitSackState.fromChat(plain)?.let(::baitSackChanged)
        if (on(FishingAlert.BOTTLE_CHARGED) && FishingAlertsLogic.isBottleCharged(clean)) alert("bottle charged", color = ChatFormatting.AQUA)
        if (on(FishingAlert.LOOTSHARE)) LootshareChat.parse(event.formatted)?.let(::lootShared)
        if (on(FishingAlert.PLAYER_DEATH) && fishedRecently(nowMs()) && clean.startsWith("☠ ") && clean.contains(" was killed by ")) {
            alert("player died", clean.removePrefix("☠ ").substringBefore(" was killed"), ChatFormatting.RED)
        }
        if (on(FishingAlert.JAWBUS) && jawbusAlive && ':' !in clean && clean.contains("Lord Jawbus") && clean.contains("slain", ignoreCase = true)) {
            jawbusAlive = false
            jawbusSeenEntity = false
            alert("lord jawbus killed", color = ChatFormatting.GOLD)
        }
        if (on(FishingAlert.CHUM_BUCKET_PICKED_UP) && ChumBucketState.pickedUp(plain)) alert("chum bucket picked up", color = ChatFormatting.YELLOW)
        if (on(FishingAlert.SALT_EXPIRED)) SaltAlerts.expiredSalt(plain)?.let { alert("${it.lowercase()} expired", color = ChatFormatting.YELLOW) }
        if (on(FishingAlert.CONSUMABLE_EXPIRING)) consumableWatch.onChat(plain)?.let { alert("${it.lowercase()} expires soon", color = ChatFormatting.YELLOW) }
        if (on(FishingAlert.ANY_REINDRAKE) && GsmMod.skyBlock.island == SkyBlockIsland.JERRYS_WORKSHOP) {
            ReindrakeSummons.parse(plain)?.let { summon ->
                val own = Minecraft.getInstance().player?.gameProfile?.name()
                if (!summon.player.equals(own, ignoreCase = true)) {
                    alert(if (summon.double) "double reindrake" else "reindrake", summon.player, ChatFormatting.AQUA)
                }
            }
        }
        if (on(FishingAlert.PET_MAXED) || on(FishingAlert.MAXED_PET_PRICE)) PetLevels.maxed(plain)?.let { petLevelled(it, event) }
    }

    private fun lootShared(share: LootshareMessage) {
        val lines = listOfNotNull(share.loot, share.player)
        ClientFeedback.sendTitle(share.heading, lines.firstOrNull() ?: Component.empty(), detail = lines.getOrNull(1))
        ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
    }

    private fun petLevelled(maxed: PetLevels.Maxed, event: ChatMessageEvent) {
        if (on(FishingAlert.PET_MAXED)) alert("${maxed.pet.lowercase()} maxed", "level ${maxed.level}", ChatFormatting.GOLD)
        if (!on(FishingAlert.MAXED_PET_PRICE)) return
        val rarity = fishingPetRarity(event.formatted, maxed.pet)
        val levelOne = rarity?.let { SkyBlockItemUtil.petMarketId(PetLevels.petType(maxed.pet), it) }
        val prices = GsmMod.prices.snapshot
        val maxPrice = levelOne?.let { prices.lowestBinQuote(PetLevels.maxedMarketId(it, maxed.level)) }
        if (maxPrice == null) {
            ClientFeedback.sendClientMessage("no price for maxed ${maxed.pet.lowercase()}")
            return
        }
        val gain = prices.lowestBinQuote(levelOne)?.let {
            val change = maxPrice - it
            " (${if (change > 0) "+" else ""}${formatCoins(change)} from level 1)"
        }.orEmpty()
        ClientFeedback.sendClientMessage("maxed ${maxed.pet.lowercase()} sells for ${formatCoins(maxPrice)}$gain")
    }

    private fun tick(client: Minecraft) {
        shownAlerts.update(::on)
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val hook = player.fishing
        val hookInLiquid = OwnBobber.inLiquid(hook)
        if (hook != null && castStartedAt == null) castStartedAt = now
        if (hook == null && castStartedAt != null) {
            val dur = now - (castStartedAt ?: now)
            castStartedAt = null
            if (on(FishingAlert.FAIL_CAST) && GsmMod.skyBlock.inSkyBlock && dur in 50L..450L && now - lastCatchAt > 1_000L &&
                player.mainHandItem.`is`(Items.FISHING_ROD)
            ) {
                ClientFeedback.sendActionbar("fail cast")
                ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.5f, pitch = 0.8f)
            }
        }
        if (hookInLiquid) fishedAt = now
        if (++ticks % CHECK_TICKS != 0) return
        if (on(FishingAlert.MISSING_ROD_PART) && hookInLiquid && player.mainHandItem.`is`(Items.FISHING_ROD)) {
            val meta = SkyBlockItemUtil.metadata(player.mainHandItem)
            if (meta.id != lastRodId) {
                lastRodId = meta.id
                rodPartWarned = false
            }
            if (FishingAlertsLogic.hasMissingRodPart(meta.lore)) {
                if (!rodPartWarned) {
                    rodPartWarned = true
                    alert("missing rod part", color = ChatFormatting.RED)
                }
            } else {
                rodPartWarned = false
            }
        }
        if (on(FishingAlert.NO_TIKI) && hookInLiquid && GsmMod.skyBlock.island == SkyBlockIsland.SPIDERS_DEN) {
            val wornIds = ARMOR_SLOTS.mapNotNull { SkyBlockItemUtil.metadata(player.getItemBySlot(it)).id }
            if (wornIds.none { "TIKI" in it }) {
                if (!noTikiWarned) {
                    noTikiWarned = true
                    alert("no tiki armor", color = ChatFormatting.RED)
                }
            } else {
                noTikiWarned = false
            }
        }
        if (jawbusAlive) checkJawbusAlive(level, player, now)
        if (on(FishingAlert.BAIT_SACK)) {
            readBaitSackMenu(client)
            checkBaitSack(client, player, hookInLiquid)
        }
        if (on(FishingAlert.NO_ARMOR) && armorWarning.observe(armor(player), hookInLiquid, now)) alert("equip fishing armor", color = ChatFormatting.RED)
        if (on(FishingAlert.CHUM_BUCKET_FULL)) checkChumBuckets(level, player)
        if (on(FishingAlert.DAY_NIGHT) && (!dayNightFishingOnly.value || fishedRecently(now))) {
            when (dayNightWatch.update(GsmMod.skyBlock.scoreboardLines)) {
                DayPhase.DAY -> alert("day started", color = ChatFormatting.GOLD)
                DayPhase.NIGHT -> alert("night started", color = ChatFormatting.AQUA)
                null -> Unit
            }
        }
        if (on(FishingAlert.OUT_OF_AIR) && GsmMod.skyBlock.island in AIR_ISLANDS && airWatch.update(player.airSupply, player.maxAirSupply)) {
            ClientFeedback.sendTitle("Out of air soon", "", ChatFormatting.RED)
            ClientFeedback.playSound(SoundEvents.PLAYER_HURT_DROWN)
        }
        if (on(FishingAlert.NESSIE) && GsmMod.skyBlock.island == SkyBlockIsland.GALATEA && fishedRecently(now)) watchNessie(level, player, now)
    }

    private fun readBaitSackMenu(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (BaitSackState.MENU_TITLE !in screen.title.string) return
        val state = screen.menu.slots.asSequence().filter { it.container !is Inventory && it.hasItem() }.firstNotNullOfOrNull { slot ->
            SkyBlockItemUtil.metadata(slot.item).let { BaitSackState.fromMenuItem(it.displayName, it.lore) }
        } ?: return
        baitSackChanged(state)
    }

    private fun baitSackChanged(enabled: Boolean) {
        val data = FishingProfiles.current() ?: return
        if (!enabled) baitSackWarned = false
        if (data.baitSackEnabled == enabled) return
        data.baitSackEnabled = enabled
        FishingProfiles.save()
    }

    private fun checkBaitSack(client: Minecraft, player: LocalPlayer, hookInLiquid: Boolean) {
        if (baitSackWarned || !hookInLiquid || !hasRodInHotbar(player)) return
        if ((client.gui.screen() as? AbstractContainerScreen<*>)?.title?.string?.contains(BaitSackState.MENU_TITLE) == true) return
        if (FishingProfiles.current()?.baitSackEnabled != false) return
        baitSackWarned = true
        alert("bait sack disabled", color = ChatFormatting.RED)
        ClientFeedback.sendClientMessage("baits from your bait sack are disabled")
    }

    private fun armor(player: LocalPlayer): List<FishingArmor.Piece> = ARMOR_SLOTS.map { slot ->
        val stack = player.getItemBySlot(slot)
        if (stack.isEmpty) FishingArmor.Piece(null, emptyList())
        else SkyBlockItemUtil.metadata(stack).let { FishingArmor.Piece(it.id, it.lore) }
    }

    private fun checkChumBuckets(level: ClientLevel, player: LocalPlayer) {
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) {
            it.isAlive && it.hasCustomName() && player.hasLineOfSight(it)
        }.map { ChumBucketState.Stand(it.id, it.customName?.string, it.x, it.z) }
        val full = ChumBucketState.fullOwnBuckets(stands, player.gameProfile.name())
        if ((full - fullBuckets).isNotEmpty()) alert("chum bucket full", color = ChatFormatting.GOLD)
        fullBuckets = full
    }

    private fun watchNessie(level: ClientLevel, player: LocalPlayer, now: Long) {
        nessieWatch.expire(now)
        val area = AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)
        level.getEntitiesOfClass(ArmorStand::class.java, area) { stand ->
            stand.isAlive && stand.hasCustomName() && stand.customName?.string?.let { FishingParsers.creatureName(it, requireHealth = true) } == NESSIE &&
                player.hasLineOfSight(stand)
        }.forEach { stand ->
            level.getEntitiesOfClass(Sniffer::class.java, stand.boundingBox.inflate(NAMEPLATE_RANGE)).forEach { nessieWatch.seen(it.id, now) }
        }
        for (id in nessieWatch.ids.toList()) {
            val sniffer = level.getEntity(id) as? Sniffer ?: continue
            if (!sniffer.isAlive || !player.hasLineOfSight(sniffer)) continue
            val destination = NessieRoutes.destination(sniffer.x, sniffer.y, sniffer.z)
            if (nessieWatch.arrived(id, destination, now)) {
                ClientFeedback.sendTitle("Nessie", "going to $destination", ChatFormatting.AQUA)
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                ClientFeedback.sendClientMessage("nessie is swimming to the $destination cave")
            }
        }
    }

    private fun checkJawbusAlive(level: ClientLevel, player: LocalPlayer, now: Long) {
        val elapsed = now - jawbusSpawnedAt
        if (elapsed > JAWBUS_TIMEOUT_MS) {
            jawbusAlive = false
            jawbusSeenEntity = false
            return
        }
        val area = AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)
        val present = level.getEntitiesOfClass(ArmorStand::class.java, area) { stand ->
            stand.isAlive && stand.hasCustomName() && stand.customName?.string?.contains("Lord Jawbus") == true
        }.isNotEmpty()
        if (present) {
            jawbusSeenEntity = true
        } else if (jawbusSeenEntity && elapsed > JAWBUS_GRACE_MS) {
            jawbusAlive = false
            jawbusSeenEntity = false
            if (on(FishingAlert.JAWBUS)) alert("lord jawbus killed", color = ChatFormatting.GOLD)
        }
    }

    private fun hasRodInHotbar(player: LocalPlayer): Boolean =
        (0 until HOTBAR_SIZE).any { player.inventory.getItem(it).`is`(Items.FISHING_ROD) }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= RECENT_FISHING_MS } == true

    private fun alertList(group: FishingAlert.Group) = FishingAlert.entries.filter { it.group == group }.let { alerts ->
        multiSelect(group.id, group.title, alerts.map { it.label }, alerts.filter { it.shownByDefault }.mapTo(mutableSetOf()) { it.label })
    }

    private fun on(alert: FishingAlert): Boolean = alert.label in when (alert.group) {
        FishingAlert.Group.GEAR -> gear
        FishingAlert.Group.WORLD -> world
        FishingAlert.Group.PETS -> pets
    }.value

    private fun alert(title: String, subtitle: String = "", color: ChatFormatting = ChatFormatting.YELLOW) {
        ClientFeedback.sendTitle(title.replaceFirstChar(Char::uppercaseChar), subtitle, color)
        ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
    }

    private fun stop(alert: FishingAlert) {
        when (alert) {
            FishingAlert.BAIT_SACK -> baitSackWarned = false
            FishingAlert.NO_ARMOR -> armorWarning.clear()
            FishingAlert.MISSING_ROD_PART -> {
                rodPartWarned = false
                lastRodId = null
            }
            FishingAlert.CHUM_BUCKET_FULL -> fullBuckets = emptySet()
            FishingAlert.CONSUMABLE_EXPIRING -> consumableWatch.clear()
            FishingAlert.DAY_NIGHT -> dayNightWatch.clear()
            FishingAlert.OUT_OF_AIR -> airWatch.clear()
            FishingAlert.NESSIE -> nessieWatch.clear()
            FishingAlert.NO_TIKI -> noTikiWarned = false
            FishingAlert.JAWBUS -> {
                jawbusAlive = false
                jawbusSpawnedAt = 0L
                jawbusSeenEntity = false
            }
            FishingAlert.FAIL_CAST, FishingAlert.BOTTLE_CHARGED, FishingAlert.CHUM_BUCKET_PICKED_UP, FishingAlert.SALT_EXPIRED,
            FishingAlert.ANY_REINDRAKE, FishingAlert.PLAYER_DEATH, FishingAlert.LOOTSHARE, FishingAlert.PET_MAXED,
            FishingAlert.MAXED_PET_PRICE -> Unit
        }
    }

    private fun clear() {
        shownAlerts.stopAll()
        castStartedAt = null
        fishedAt = null
        ticks = 0
    }

    private const val CHECK_TICKS = 10
    private const val HOTBAR_SIZE = 9
    private const val SCAN_SIZE = 64.0
    private const val NAMEPLATE_RANGE = 3.0
    private const val RECENT_FISHING_MS = 300_000L
    private const val JAWBUS_GRACE_MS = 3_000L
    private const val JAWBUS_TIMEOUT_MS = 120_000L
    private const val NESSIE = "Nessie"
    private val AIR_ISLANDS = setOf(SkyBlockIsland.GALATEA, SkyBlockIsland.TORRHUS_CANYON)
    private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
}

internal enum class FishingAlert(val group: Group, val label: String, val shownByDefault: Boolean) {
    BAIT_SACK(Group.GEAR, "Bait Sack Disabled", true),
    NO_ARMOR(Group.GEAR, "No Fishing Armor", true),
    FAIL_CAST(Group.GEAR, "Fail Cast", false),
    MISSING_ROD_PART(Group.GEAR, "Missing Rod Part", false),
    BOTTLE_CHARGED(Group.GEAR, "Bottle Charged", true),
    CHUM_BUCKET_FULL(Group.GEAR, "Chum Bucket Full", true),
    CHUM_BUCKET_PICKED_UP(Group.GEAR, "Chum Bucket Picked Up", false),
    SALT_EXPIRED(Group.GEAR, "Salt Expired", true),
    CONSUMABLE_EXPIRING(Group.GEAR, "Consumable Expiring Soon", true),
    DAY_NIGHT(Group.WORLD, "Day and Night Start", false),
    OUT_OF_AIR(Group.WORLD, "Out of Air", true),
    NESSIE(Group.WORLD, "Nessie Destination", true),
    ANY_REINDRAKE(Group.WORLD, "Any Reindrake", false),
    NO_TIKI(Group.WORLD, "No Tiki Armor", false),
    PLAYER_DEATH(Group.WORLD, "Player Death While Fishing", false),
    LOOTSHARE(Group.WORLD, "Lootshare Drop", true),
    JAWBUS(Group.WORLD, "Jawbus Invuln and Death", true),
    PET_MAXED(Group.PETS, "Pet Maxed", true),
    MAXED_PET_PRICE(Group.PETS, "Maxed Pet Price", true),
    ;

    enum class Group(val id: String, val title: String) { GEAR("gear", "Gear"), WORLD("world", "World"), PETS("pets", "Pets") }
}

internal object FishingAlertsLogic {
    private val missingPartPatterns = listOf(
        Regex("""\b(?:Hook|Line|Sinker)\s+NONE\b""", RegexOption.IGNORE_CASE),
        Regex("""\bNo\s+(?:Hook|Line|Sinker)\b""", RegexOption.IGNORE_CASE),
    )

    private val bottleChargedPatterns = listOf(
        Regex("""bottle of (?:thunder|storm|hurricane) has fully charged""", RegexOption.IGNORE_CASE),
        Regex("""(?:thunder|storm in a|hurricane in a) bottle is now full""", RegexOption.IGNORE_CASE),
    )

    fun hasMissingRodPart(lore: List<String>): Boolean = lore.any { raw ->
        val clean = cleanFishingText(raw)
        missingPartPatterns.any { it.containsMatchIn(clean) }
    }

    fun isBottleCharged(clean: String): Boolean {
        if (':' in clean) return false
        return bottleChargedPatterns.any { it.containsMatchIn(clean) }
    }
}

internal class ConsumableExpiryWatch {
    private var alerted = false

    fun onChat(raw: String): String? {
        val clean = cleanFishingText(raw)
        if (clean == EXPIRED_MESSAGE || clean == CONSUMED_MESSAGE) {
            alerted = false
            return null
        }
        val match = expiringPattern.matchEntire(clean) ?: return null
        val remaining = match.groupValues[1].toIntOrNull() ?: return null
        if (remaining > ALERT_THRESHOLD_SECONDS) {
            alerted = false
            return null
        }
        if (remaining <= 0 || alerted) return null
        alerted = true
        return "Moby-Duck"
    }

    fun clear() {
        alerted = false
    }

    companion object {
        const val ALERT_THRESHOLD_SECONDS = 10
        const val EXPIRED_MESSAGE = "Moby-Duck has expired!"
        const val CONSUMED_MESSAGE = "You consumed a Moby-Duck: Collector's Edition and gained +30☯ Fishing Wisdom for 60m!"
        private val expiringPattern = Regex("""^Moby-Duck expires in (\d+)s$""")
    }
}
