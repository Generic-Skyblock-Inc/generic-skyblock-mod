package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.JsonFiles
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class PetWheelStore(private val path: Path) {
    fun load(): List<PetWheelPet> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<PetWheelFile>(content).pets
    }.orEmpty()

    fun save(pets: List<PetWheelPet>) {
        JsonFiles.writeAtomic(path, "gsm-pet-wheel-", JsonFiles.prettyJson.encodeToString(PetWheelFile(pets)))
    }
}

internal object PetWheel : Feature(
    "pet_wheel", "Pet Wheel", "hold a key to pick one of your favourite pets", Category.GENERAL,
) {
    private val wheelKey = keybind("wheel_key", "wheel key", "key.keyboard.g")
    private val favouriteKey = keybind("favourite_key", "favourite key", "key.keyboard.f")
        .describedAs("press over a pet in the pets menu")
    private val highlightFavourites = toggle("highlight_favourites", "highlight favourites in pets menu", true)
    private val logger = LoggerFactory.getLogger(PetWheel::class.java)
    private val petInfoJson = Json { ignoreUnknownKeys = true }
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var loaded: LoadedFavourites? = null
    private var request: SummonRequest? = null

    private class LoadedFavourites(val key: String, val store: PetWheelStore, var pets: List<PetWheelPet>, val writable: Boolean)

    private data class SummonRequest(val pet: PetWheelPet, val sentAt: Long)

    @Serializable
    private data class PetInfoUuid(val uuid: String? = null)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { profiles.tab(it.lines)?.let(::changeProfile) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<WorldChangeEvent>(GsmMod.events) {
            profiles.worldChanged()
            request = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            loaded = null
            request = null
        }
        listen<KeyPressEvent>(GsmMod.events, priority = 20, handler = ::onKey)
        listen<ClientTickEvent>(GsmMod.events) { finishRequest(it.client) }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::highlight)
    }

    override fun onDisable() {
        request = null
    }

    private fun onKey(event: KeyPressEvent) {
        if (event.consumed || !GsmMod.skyBlock.inSkyBlock) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen()
        when {
            screen == null && InputUtil.matchesKey(wheelKey.value, event.key) -> {
                openWheel(client)
                event.consume()
            }
            screen is AbstractContainerScreen<*> && !ContainerSearch.screenTakesText() && InputUtil.matchesKey(favouriteKey.value, event.key) -> {
                if (toggleHovered(screen)) event.consume()
            }
        }
    }

    private fun openWheel(client: Minecraft) {
        val pets = favourites()?.pets
        if (pets == null) return ClientFeedback.sendClientMessage("profile not detected yet")
        if (pets.isEmpty()) {
            return ClientFeedback.sendClientMessage("no favourite pets, press ${InputUtil.displayName(favouriteKey.value)} on a pet in /pets")
        }
        client.gui.setScreen(PetWheelScreen(pets, wheelKey.value, ::summon))
    }

    private fun summon(pet: PetWheelPet) {
        request = SummonRequest(pet, nowMs())
        ClientFeedback.sendServerCommand("pets")
    }

    private fun toggleHovered(screen: AbstractContainerScreen<*>): Boolean {
        if (!PetExtrasLogic.isPetsMenu(screen.title.string)) return false
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return false
        if (slot.container === Minecraft.getInstance().player?.inventory) return false
        val pet = petOf(slot.item) ?: return false
        val current = favourites()
        if (current == null) {
            ClientFeedback.sendClientMessage("profile not detected yet")
            return true
        }
        val (pets, outcome) = PetWheelLogic.toggle(current.pets, pet)
        when (outcome) {
            PetWheelToggle.ADDED -> ClientFeedback.sendClientMessage("added ${pet.name} to pet wheel")
            PetWheelToggle.REMOVED -> ClientFeedback.sendClientMessage("removed ${pet.name} from pet wheel")
            PetWheelToggle.FULL -> ClientFeedback.sendClientMessage("pet wheel is full, max ${PetWheelLogic.MAX_PETS}")
        }
        if (outcome != PetWheelToggle.FULL) save(current, pets)
        return true
    }

    private fun finishRequest(client: Minecraft) {
        val pending = request ?: return
        if (nowMs() - pending.sentAt > REQUEST_TIMEOUT_MS) {
            request = null
            return
        }
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        val player = client.player ?: return
        if (!PetExtrasLogic.isPetsMenu(screen.title.string) || screen.menu !== player.containerMenu) return
        if (!screen.menu.carried.isEmpty) return
        when (val match = PetWheelLogic.match(pending.pet, petSlots(screen))) {
            PetMenuMatch.Loading -> return
            PetMenuMatch.Missing -> ClientFeedback.sendClientMessage("${pending.pet.name} isnt on this pets page")
            PetMenuMatch.AlreadyActive -> ClientFeedback.sendClientMessage("${pending.pet.name} is already summoned")
            is PetMenuMatch.Click -> ContainerOverlays.clickSlot(screen, match.index, OverlayButton.LEFT)
        }
        request = null
    }

    private fun petSlots(screen: AbstractContainerScreen<*>): List<PetMenuSlot> =
        screen.chestSlots().withIndex().mapNotNull { (index, slot) ->
            val pet = petOf(slot.item) ?: return@mapNotNull null
            PetMenuSlot(index, pet, PetExtrasLogic.isActivePet(SkyBlockItemUtil.metadata(slot.item).lore))
        }

    private fun highlight(event: ContainerRenderEvent) {
        if (!highlightFavourites.value || !PetExtrasLogic.isPetsMenu(event.screen.title.string)) return
        val pets = favourites()?.pets.orEmpty()
        if (pets.isEmpty()) return
        for (slot in event.screen.chestSlots()) {
            val pet = petOf(slot.item) ?: continue
            if (pets.any { it.sameAs(pet) }) event.highlightSlot(slot, FAVOURITE_COLOR)
        }
    }

    private fun petOf(stack: ItemStack): PetWheelPet? {
        val item = SkyBlockItemUtil.metadata(stack)
        if (item.id != PET_ID) return null
        val name = PetWheelLogic.petName(item.displayName).ifEmpty { return null }
        return PetWheelPet(item.uuid ?: petInfoUuid(stack), name, item.rarity, texture(stack))
    }

    private fun petInfoUuid(stack: ItemStack): String? {
        val raw = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString("petInfo")?.orElse(null) ?: return null
        return try {
            petInfoJson.decodeFromString<PetInfoUuid>(raw).uuid?.takeIf(String::isNotBlank)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun texture(stack: ItemStack): String? =
        stack.get(DataComponents.PROFILE)?.partialProfile()?.properties()?.get(TEXTURES)?.firstOrNull()?.value()

    private fun changeProfile(name: String) {
        if (profile == name) return
        profile = name
        loaded = null
    }

    private fun favourites(): LoadedFavourites? {
        val name = profile ?: return null
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        val key = "$uuid/$name"
        loaded?.takeIf { it.key == key }?.let { return it }
        val store = PetWheelStore(FabricLoader.getInstance().configDir.resolve("gsm/pet-wheel").resolve(uuid.toString()).resolve("$name.json"))
        val favourites = try {
            LoadedFavourites(key, store, store.load(), writable = true)
        } catch (error: IOException) {
            logger.warn("Could not read pet wheel favourites, not saving them until they load", error)
            LoadedFavourites(key, store, emptyList(), writable = false)
        } catch (error: IllegalArgumentException) {
            logger.warn("Pet wheel favourites were corrupt, starting fresh", error)
            LoadedFavourites(key, store, emptyList(), writable = true)
        }
        loaded = favourites
        return favourites
    }

    private fun save(favourites: LoadedFavourites, pets: List<PetWheelPet>) {
        favourites.pets = pets
        if (!favourites.writable) return
        try {
            favourites.store.save(pets)
        } catch (error: IOException) {
            logger.warn("Could not save pet wheel favourites", error)
        }
    }

    private const val PET_ID = "PET"
    private const val TEXTURES = "textures"
    private const val FAVOURITE_COLOR = 0xFFD54F
    private const val REQUEST_TIMEOUT_MS = 5_000L
}
