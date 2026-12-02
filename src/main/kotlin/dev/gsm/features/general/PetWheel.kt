package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.JsonStore
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

internal class PetWheelStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this({ paths.profileFile(uuid.toString(), profile, "pet-wheel", "pet-wheel") })

    private val data by lazy {
        JsonStore(resolvePath(), "gsm-pet-wheel-", PetWheelFile.serializer(), PetWheelFile(emptyList())) { it.pets.isEmpty() }
    }

    fun load(): List<PetWheelPet> = data.load().pets

    fun save(pets: List<PetWheelPet>) = data.save(PetWheelFile(pets))
}

@GsmFeature
internal object PetWheel : Feature(
    "pet_wheel", "Pet Wheel", "opens pets and highlights the pet you picked", Category.GENERAL,
) {
    private val wheelKey = keybind("wheel_key", "wheel key", "key.keyboard.g")
    private val favouriteKey = keybind("favourite_key", "favourite key", "key.keyboard.f")
        .describedAs("hover a pet in /pets")
    private val highlightFavourites = toggle("highlight_favourites", "highlight favourites in pets menu", true)
    private val logger = LoggerFactory.getLogger(PetWheel::class.java)
    private val petInfoJson = Json { ignoreUnknownKeys = true }
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var loaded: LoadedFavourites? = null
    private var selection: PetPageSearch? = null

    private class LoadedFavourites(val key: String, val store: PetWheelStore, var pets: List<PetWheelPet>, val writable: Boolean)

    private val pageNumber = Regex("""\((\d+)/\d+\)""")

    @Serializable
    private data class PetInfoUuid(val uuid: String? = null)

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { profiles.tab(it.lines)?.let(::changeProfile) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<WorldChangeEvent>(GsmMod.events) {
            profiles.worldChanged()
            selection = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            profile = null
            loaded = null
            selection = null
        }
        listen<KeyPressEvent>(GsmMod.events, priority = 20, handler = ::onKey)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (PetExtrasLogic.isPetsMenu(screen.title.string)) {
                ScreenEvents.remove(screen).register { selection?.leftPage(nowMs()) }
            } else {
                selection = null
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::highlight)
    }

    override fun onDisable() {
        selection = null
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
        client.gui.setScreen(PetWheelScreen(pets, wheelKey.value, ::openPets))
    }

    private fun openPets(pet: PetWheelPet) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return
        selection = PetPageSearch(pet, nowMs())
        ClientFeedback.sendServerCommand("pets")
    }

    private fun toggleHovered(screen: AbstractContainerScreen<*>): Boolean {
        if (!PetExtrasLogic.isPetsMenu(screen.title.string)) return false
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return false
        if (!slot.isActive || slot.container === Minecraft.getInstance().player?.inventory) return false
        val pet = petOf(slot.item)?.copy(page = pageOf(screen.title.string)) ?: return false
        val current = favourites()
        if (current == null) {
            ClientFeedback.sendClientMessage("profile not detected yet")
            return true
        }
        val (pets, outcome) = PetWheelLogic.toggle(current.pets, pet)
        if (outcome != PetWheelToggle.FULL && !save(current, pets)) {
            ClientFeedback.sendClientMessage("couldnt save pet wheel favourites")
            return true
        }
        when (outcome) {
            PetWheelToggle.ADDED -> ClientFeedback.sendClientMessage("added ${pet.name} to pet wheel")
            PetWheelToggle.REMOVED -> ClientFeedback.sendClientMessage("removed ${pet.name} from pet wheel")
            PetWheelToggle.FULL -> ClientFeedback.sendClientMessage("pet wheel is full, max ${PetWheelLogic.MAX_PETS}")
        }
        return true
    }

    private fun pageOf(title: String): Int? = pageNumber.find(stripFormatting(title))?.groupValues?.get(1)?.toIntOrNull()

    private fun highlight(event: ContainerRenderEvent) {
        val title = event.screen.title.string
        if (!PetExtrasLogic.isPetsMenu(title)) return
        val selected = selection
        if (selected != null && !selected.visit(pageOf(title), nowMs())) selection = null
        val target = selection?.pet
        val pets = if (highlightFavourites.value) favourites()?.pets.orEmpty() else emptyList()
        if (target == null && pets.isEmpty()) return
        val arrows = mutableMapOf<String, Slot>()
        var found = false
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val pet = petOf(slot.item)
            if (pet == null) {
                if (target != null) {
                    val label = stripFormatting(slot.item.hoverName.string).trim().lowercase()
                    if (label == "next page" || label == "previous page") arrows[label] = slot
                }
            } else if (target?.sameAs(pet) == true) {
                event.highlightSlot(slot, SELECTED_COLOR)
                found = true
            } else if (pets.any { it.sameAs(pet) }) {
                event.highlightSlot(slot, FAVOURITE_COLOR)
            }
        }
        if (target != null && !found) {
            val direction = selected?.arrow("previous page" in arrows, "next page" in arrows) ?: return
            arrows[direction]?.let { event.highlightSlot(it, SELECTED_COLOR) }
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
        selection = null
    }

    private fun favourites(): LoadedFavourites? {
        val name = profile ?: return null
        val uuid = Minecraft.getInstance().player?.uuid ?: return null
        val key = "$uuid/$name"
        loaded?.takeIf { it.key == key }?.let { return it }
        val store = PetWheelStore(GsmPaths.default, uuid, name)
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

    private fun save(favourites: LoadedFavourites, pets: List<PetWheelPet>): Boolean {
        if (!favourites.writable) return false
        return try {
            favourites.store.save(pets)
            favourites.pets = pets
            true
        } catch (error: IOException) {
            logger.warn("Could not save pet wheel favourites", error)
            false
        }
    }

    private const val PET_ID = "PET"
    private const val TEXTURES = "textures"
    private const val FAVOURITE_COLOR = 0xFFD54F
    private const val SELECTED_COLOR = 0x55FF55
}
