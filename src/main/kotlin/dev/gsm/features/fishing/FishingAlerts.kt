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
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.animal.sniffer.Sniffer
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB

@GsmFeature
internal object FishingAlerts : Feature("fishing_alerts", "Fishing Alerts", "fishing reminders and warnings", Category.FISHING) {
    private val baitSack = group("Gear") {
        toggle("bait_sack_disabled", "Bait Sack Disabled", true).describedAs("open your bait sack once to sync")
    }
    private val noArmor = group("Gear") { toggle("no_fishing_armor", "No Fishing Armor", true) }
    private val chumReady = group("Gear") { toggle("chum_bucket_ready", "Chum Bucket Full", true) }
    private val chumPickedUp = group("Gear") { toggle("chum_bucket_picked_up", "Chum Bucket Picked Up") }
    private val saltExpired = group("Gear") { toggle("salt_expired", "Salt Expired", true) }
    private val dayNight = group("World") { toggle("day_night", "Day and Night Start") }
    private val dayNightFishingOnly = group("World") { toggle("day_night_fishing_only", "Only While Fishing", true) }
    private val outOfAir = group("World") { toggle("out_of_air", "Out of Air", true) }
    private val nessie = group("World") { toggle("nessie_destination", "Nessie Destination", true) }
    private val reindrake = group("World") { toggle("any_reindrake", "Any Reindrake") }
    private val petMaxed = group("Pets") { toggle("pet_maxed", "Pet Maxed", true) }
    private val petPrice = group("Pets") { toggle("pet_maxed_price", "Maxed Pet Price", true) }

    private val armorWarning = ArmorWarning()
    private val dayNightWatch = DayNightWatch()
    private val airWatch = AirWatch()
    private val nessieWatch = NessieWatch()
    private var baitSackWarned = false
    private var fishedAt: Long? = null
    private var fullBuckets = emptySet<Int>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) chat(event) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun chat(event: ChatMessageEvent) {
        val plain = event.plain
        if (baitSack.value) BaitSackState.fromChat(plain)?.let(::baitSackChanged)
        if (chumPickedUp.value && ChumBucketState.pickedUp(plain)) alert("chum bucket picked up")
        if (saltExpired.value) SaltAlerts.expiredSalt(plain)?.let { alert("${it.lowercase()} expired") }
        if (reindrake.value && GsmMod.skyBlock.island == SkyBlockIsland.JERRYS_WORKSHOP) {
            ReindrakeSummons.parse(plain)?.let { summon ->
                val own = Minecraft.getInstance().player?.gameProfile?.name()
                if (!summon.player.equals(own, ignoreCase = true)) {
                    alert(if (summon.double) "double reindrake" else "reindrake", summon.player)
                }
            }
        }
        if (petMaxed.value || petPrice.value) PetLevels.maxed(plain)?.let { petLevelled(it, event) }
    }

    private fun petLevelled(maxed: PetLevels.Maxed, event: ChatMessageEvent) {
        if (petMaxed.value) alert("${maxed.pet.lowercase()} maxed", "level ${maxed.level}")
        if (!petPrice.value) return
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
        val player = client.player ?: return
        val level = client.level ?: return
        val now = nowMs()
        val hookInLiquid = OwnBobber.inLiquid(player.fishing)
        if (hookInLiquid) fishedAt = now
        if (++ticks % CHECK_TICKS != 0) return
        if (baitSack.value) {
            readBaitSackMenu(client)
            checkBaitSack(client, player, hookInLiquid)
        }
        if (noArmor.value && armorWarning.observe(armor(player), hookInLiquid, now)) alert("equip fishing armor")
        if (chumReady.value) checkChumBuckets(level, player)
        if (dayNight.value && (!dayNightFishingOnly.value || fishedRecently(now))) {
            when (dayNightWatch.update(GsmMod.skyBlock.scoreboardLines)) {
                DayPhase.DAY -> alert("day started")
                DayPhase.NIGHT -> alert("night started")
                null -> Unit
            }
        }
        if (outOfAir.value && GsmMod.skyBlock.island in AIR_ISLANDS && airWatch.update(player.airSupply, player.maxAirSupply)) {
            ClientFeedback.sendTitle("out of air soon")
            ClientFeedback.playSound(SoundEvents.PLAYER_HURT_DROWN)
        }
        if (nessie.value && GsmMod.skyBlock.island == SkyBlockIsland.GALATEA && fishedRecently(now)) watchNessie(level, player, now)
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
        alert("bait sack disabled")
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
        if ((full - fullBuckets).isNotEmpty()) alert("chum bucket full")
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
                ClientFeedback.sendTitle("", "nessie is going to $destination")
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
                ClientFeedback.sendClientMessage("nessie is swimming to the $destination cave")
            }
        }
    }

    private fun hasRodInHotbar(player: LocalPlayer): Boolean =
        (0 until HOTBAR_SIZE).any { player.inventory.getItem(it).`is`(Items.FISHING_ROD) }

    private fun fishedRecently(now: Long): Boolean = fishedAt?.let { now - it <= RECENT_FISHING_MS } == true

    private fun alert(title: String, subtitle: String = "") {
        ClientFeedback.sendTitle(title, subtitle)
        ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
    }

    private fun clear() {
        armorWarning.clear()
        dayNightWatch.clear()
        airWatch.clear()
        nessieWatch.clear()
        baitSackWarned = false
        fishedAt = null
        fullBuckets = emptySet()
        ticks = 0
    }

    private const val CHECK_TICKS = 10
    private const val HOTBAR_SIZE = 9
    private const val SCAN_SIZE = 64.0
    private const val NAMEPLATE_RANGE = 3.0
    private const val RECENT_FISHING_MS = 300_000L
    private const val NESSIE = "Nessie"
    private val AIR_ISLANDS = setOf(SkyBlockIsland.GALATEA, SkyBlockIsland.TORRHUS_CANYON)
    private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
}
