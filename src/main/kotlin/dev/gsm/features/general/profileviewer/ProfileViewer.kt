package dev.gsm.features.general.profileviewer

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.net.ApiFailure
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.net.then
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.economy.ItemValueRules
import dev.gsm.features.economy.ItemValueTooltip
import dev.gsm.features.economy.MarketPrices
import dev.gsm.features.general.HypixelApiSettings
import dev.gsm.util.InputUtil
import dev.gsm.util.nowMs
import kotlinx.coroutines.Job
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player

internal object ProfileViewer : Feature(
    "profile_viewer", "Profile Viewer", "view profiles with /gsm pv [name]", Category.GENERAL,
    defaultEnabled = true,
) {
    private val lookKey = keybind("look_key", "open for looked at player")
    private val cache = LoadedPlayerCache(MAX_CACHED_PLAYERS, HypixelApi.PROFILE_TTL_MS)
    private var pending: Job? = null

    init {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(literal("gsm").then(command()))
        }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || !InputUtil.matchesKey(lookKey.value, event.key)) return@listen
            val client = Minecraft.getInstance()
            if (client.gui.screen() != null) return@listen
            val target = client.crosshairPickEntity as? Player ?: return@listen
            event.consume()
            open(target.gameProfile.name())
        }
    }

    override fun onDisable() {
        pending?.cancel()
        pending = null
        val screen = Minecraft.getInstance().gui.screen() as? ProfileViewerScreen ?: return
        val loading = screen.load as? ProfileLoad.Loading ?: return
        screen.load = ProfileLoad.Failed(loading.name, "profile viewer is off")
    }

    private fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("pv")
        .executes { context -> openFromCommand(context, context.source.player.gameProfile.name()) }
        .then(argument("name", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(onlineNames(), builder) }
            .executes { context -> openFromCommand(context, StringArgumentType.getString(context, "name")) })

    private fun openFromCommand(context: CommandContext<FabricClientCommandSource>, name: String): Int {
        if (!enabled) {
            context.source.sendError(Component.literal("turn on profile viewer first"))
            return 0
        }
        if (!ProfileNames.valid(name)) {
            context.source.sendError(Component.literal("thats not a valid player name"))
            return 0
        }
        context.source.client.schedule { open(name) }
        return 1
    }

    private fun onlineNames(): List<String> =
        Minecraft.getInstance().connection?.onlinePlayers?.map { it.profile.name() }?.filter(ProfileNames::valid).orEmpty()

    private fun open(name: String) {
        if (!ProfileNames.valid(name)) return
        val client = Minecraft.getInstance()
        pending?.cancel()
        pending = null
        val cached = cache.get(name, nowMs())
        val api = HypixelApiSettings.api
        val initial = if (!enabled) ProfileLoad.Failed(name, "profile viewer is off") else cached?.let(ProfileLoad::Ready) ?: when (api.keyState()) {
            HypixelKey.State.Missing -> ProfileLoad.Failed(name, MISSING_KEY)
            HypixelKey.State.Malformed -> ProfileLoad.Failed(name, "check your key in hypixel api settings")
            is HypixelKey.State.Present -> ProfileLoad.Loading(name)
        }
        val screen = ProfileViewerScreen(initial, GsmMod.prices::currentSnapshot, NeuRepo::index, ItemValueTooltip::currentRules, ::open)
        client.gui.setScreen(screen)
        if (initial !is ProfileLoad.Loading) return
        val request = api.fetch({ loadPlayer(name) }) { result ->
            if (!enabled || client.gui.screen() !== screen) return@fetch
            pending = null
            screen.load = when (result) {
                is ApiResult.Ok -> ProfileLoad.Ready(result.value).also { cache.put(name, result.value, nowMs()) }
                ApiResult.NoKey -> ProfileLoad.Failed(name, MISSING_KEY)
                is ApiResult.Failed -> ProfileLoad.Failed(name, ProfileNames.failureText(result))
            }
        }
        if (request == null) {
            screen.load = ProfileLoad.Failed(name, "hypixel api unavailable")
            return
        }
        pending = request
        ScreenEvents.remove(screen).register {
            if (pending === request) {
                pending = null
                request.cancel()
            }
        }
    }

    private suspend fun HypixelApi.loadPlayer(name: String): ApiResult<LoadedPlayer> =
        mojangProfile(name).then { player ->
            profiles(player.uuid).then { root ->
                val profiles = ProfileParser.profiles(root, player.uuid)
                val collections = if (profiles.any { it.collections != null }) {
                    (skyBlockCollections() as? ApiResult.Ok)?.value?.let(ProfileCollections::definitions).orEmpty()
                } else emptyList()
                ApiResult.Ok(LoadedPlayer(player, profiles, collections))
            }
        }

    private const val MAX_CACHED_PLAYERS = 8
    private const val MISSING_KEY = "set a key in hypixel api settings"
}

internal class ProfileViewCache(private val rules: () -> ItemValueRules) {
    private val views = HashMap<String, ProfileView>()
    private var priceSnapshot: PriceService.Snapshot? = null
    private var repository: NeuRepoIndex? = null

    fun clear() = views.clear()

    fun get(data: ProfileData, collections: List<CollectionDefinition>, prices: PriceService.Snapshot, repo: NeuRepoIndex?): ProfileView {
        if (prices !== priceSnapshot || repo !== repository) {
            priceSnapshot = prices
            repository = repo
            clear()
        }
        return views.getOrPut(data.profileId) {
            ProfileViews.build(data, collections, repo, ProfileNetworth(MarketPrices(prices), repo, rules()))
        }
    }
}

internal object ProfileNames {
    private val shape = Regex("[A-Za-z0-9_]{1,16}")

    fun valid(name: String): Boolean = shape.matches(name)

    fun failureText(failure: ApiResult.Failed): String = when (failure.kind) {
        ApiFailure.RATE_LIMITED -> "rate limited, try again in a minute"
        ApiFailure.KEY_REJECTED -> "hypixel rejected your api key"
        ApiFailure.KEY_MALFORMED -> "your api key looks wrong"
        ApiFailure.REQUEST -> when {
            failure.reason.startsWith("unknown player") -> "player not found"
            failure.reason == "not found" -> "no skyblock profiles"
            else -> failure.reason.lowercase()
        }
    }
}

internal class LoadedPlayerCache(private val capacity: Int, private val ttlMs: Long) {
    private class Entry(val player: LoadedPlayer, val at: Long)

    private val entries = LinkedHashMap<String, Entry>()

    fun get(name: String, now: Long): LoadedPlayer? {
        val key = name.lowercase()
        val entry = entries[key] ?: return null
        if (now - entry.at >= ttlMs) {
            entries.remove(key)
            return null
        }
        return entry.player
    }

    fun put(name: String, player: LoadedPlayer, now: Long) {
        val key = name.lowercase()
        entries.remove(key)
        entries[key] = Entry(player, now)
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }
}
