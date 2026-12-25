package dev.gsm.features.general.profileviewer

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.command.ArgumentSuggestions
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.net.ApiFailure
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmApi
import dev.gsm.core.net.GsmPvResponse
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.net.MojangProfile
import dev.gsm.core.net.SkyBlockProfiles
import dev.gsm.core.net.then
import dev.gsm.core.repo.HypixelSkills
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.economy.ItemValueRules
import dev.gsm.features.economy.ItemValueTooltip
import dev.gsm.features.economy.MarketPrices
import dev.gsm.features.render.TexturepackRemover
import dev.gsm.ui.GsmUiInit
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.nowMs
import kotlinx.coroutines.Job
import kotlinx.serialization.json.JsonObject
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.world.entity.player.Player

@GsmFeature
internal object ProfileViewer : Feature(
    "profile_viewer", "Profile Viewer", "view profiles with /gsm pv [name]", Category.GENERAL,
    defaultEnabled = true,
) {
    private val lookKey = keybind("look_key", "Open for Looked at Player")
    private val overviewStats = multiSelect(
        "overview_stats", "Overview Stats", OverviewStat.entries.map(OverviewStat::label),
        OverviewStat.entries.filter(OverviewStat::shownByDefault).mapTo(mutableSetOf(), OverviewStat::label),
    )
    private val overviewCards = multiSelect(
        "overview_cards", "Overview Cards", OverviewCard.entries.map(OverviewCard::label),
        OverviewCard.entries.mapTo(mutableSetOf(), OverviewCard::label),
    )
    internal val overview = OverviewLayout(overviewStats, overviewCards)
    internal val recent by lazy {
        RecentProfiles(RecentProfileStore(GsmPaths.default.miscDir.resolve("recent-profiles.json")), ClientFeedback::sendServerCommand)
    }
    private val cache = LoadedPlayerCache(MAX_CACHED_PLAYERS, HypixelApi.PROFILE_TTL_MS)
    private var pending: Job? = null

    init {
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
        screen.load = ProfileLoad.Failed(loading.name, "Profile viewer is off")
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("pv", "opens a skyblock profile, yours if you give no name")
        .executes { context -> openFromCommand(context, context.source.player.gameProfile.name()) }
        .then(argument("name", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(ArgumentSuggestions.onlinePlayers(), builder) }
            .executes { context -> openFromCommand(context, StringArgumentType.getString(context, "name")) })

    private fun openFromCommand(context: CommandContext<FabricClientCommandSource>, name: String): Int {
        if (!enabled) {
            context.source.sendError(ClientFeedback.chatError("turn on profile viewer first"))
            return 0
        }
        if (!ProfileNames.valid(name)) {
            context.source.sendError(ClientFeedback.chatError("thats not a valid player name"))
            return 0
        }
        context.source.client.schedule { open(name) }
        return 1
    }

    private fun open(name: String) = GsmUiInit.openWhenSkijaReady { open(name, forceRefresh = false) }

    private fun open(name: String, forceRefresh: Boolean) {
        if (!ProfileNames.valid(name)) return
        val client = Minecraft.getInstance()
        pending?.cancel()
        pending = null
        val cached = if (forceRefresh) null else cache.get(name, nowMs())
        val api = GsmApi.api
        val initial = when {
            !enabled -> ProfileLoad.Failed(name, "Profile viewer is off")
            cached != null -> ProfileLoad.Ready(cached)
            else -> ProfileLoad.Loading(name)
        }
        NeuRepo.networthPrices.refreshIfDue()
        NeuRepo.averageListings.refreshIfDue()
        NeuRepo.hypixelItemUpgrades.refreshIfDue()
        NeuRepo.hypixelSkills.refreshIfDue()
        val screen = ProfileViewerScreen(
            initial,
            GsmMod.prices::currentSnapshot,
            NeuRepo::index,
            ItemValueTooltip::currentRules,
            overview,
            recent,
            { target -> open(target, forceRefresh = false) },
            { target -> open(target, forceRefresh = true) },
            ::networthCatalog,
            NeuRepo.hypixelSkills::value,
        )
        client.gui.setScreen(screen)
        cached?.let { remember(client, it.player) }
        if (initial !is ProfileLoad.Loading) return
        val request = api.fetch({ loadPlayer(name) }) { result ->
            if (!enabled || client.gui.screen() !== screen) return@fetch
            pending = null
            screen.load = when (result) {
                is ApiResult.Ok -> ProfileLoad.Ready(result.value).also {
                    cache.put(name, result.value, nowMs())
                    remember(client, result.value.player)
                }
                ApiResult.NoKey -> ProfileLoad.Failed(name, "Profile viewer unavailable")
                is ApiResult.Failed -> ProfileLoad.Failed(name, ProfileNames.failureText(result))
            }
        }
        if (request == null) {
            screen.load = ProfileLoad.Failed(name, "Profile viewer unavailable")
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

    private fun networthCatalog(): NetworthCatalog? {
        val prices = NeuRepo.networthPrices.value ?: return null
        return NeuRepo.hypixelItemUpgrades.value?.let { NetworthCatalog(prices, it, NeuRepo.averageListings.value) }
    }

    private fun remember(client: Minecraft, player: MojangProfile) {
        if (player.uuid == SkyBlockProfiles.memberKey(client.user.profileId.toString())) return
        recent.record(player, System.currentTimeMillis())
    }

    private suspend fun HypixelApi.loadPlayer(name: String): ApiResult<LoadedPlayer> =
        ProfileLoader.load(
            name = name,
            fetchGsm = { GsmApi.pvClient.profile(it) },
            hasPersonalKey = { keyState() is HypixelKey.State.Present },
            fetchPersonal = { target ->
                mojangProfile(target).then { player ->
                    profiles(player.uuid).then { root ->
                        ApiResult.Ok(player to ProfileParser.profiles(root, player.uuid))
                    }
                }
            },
            fetchCollections = { skyBlockCollections() },
        )

    private const val MAX_CACHED_PLAYERS = 8
}

internal object ProfileLoader {
    suspend fun load(
        name: String,
        fetchGsm: suspend (String) -> ApiResult<GsmPvResponse>,
        hasPersonalKey: () -> Boolean,
        fetchPersonal: suspend (String) -> ApiResult<Pair<MojangProfile, List<ProfileData>>>,
        fetchCollections: suspend () -> ApiResult<JsonObject>,
    ): ApiResult<LoadedPlayer> {
        val loaded: ApiResult<Pair<MojangProfile, List<ProfileData>>> = when (val primary = fetchGsm(name)) {
            is ApiResult.Ok -> {
                val root = JsonObject(mapOf("profiles" to primary.value.profiles))
                val profiles = ProfileParser.profiles(root, primary.value.player.uuid)
                ApiResult.Ok(primary.value.player to profiles)
            }
            ApiResult.NoKey -> if (hasPersonalKey()) fetchPersonal(name) else ApiResult.NoKey
            is ApiResult.Failed -> {
                if (shouldFallback(primary) && hasPersonalKey()) fetchPersonal(name) else primary
            }
        }
        return loaded.then { (player, profiles) ->
            val collections = if (profiles.any { it.collections != null }) {
                (fetchCollections() as? ApiResult.Ok)?.value?.let(ProfileCollections::definitions).orEmpty()
            } else emptyList()
            ApiResult.Ok(LoadedPlayer(player, profiles, collections))
        }
    }

    fun shouldFallback(failure: ApiResult.Failed): Boolean =
        failure.kind != ApiFailure.RATE_LIMITED &&
            !failure.reason.startsWith("unknown player") &&
            failure.reason != "invalid name" &&
            failure.reason != "closed"
}

internal class ProfileViewCache(
    private val catalog: () -> NetworthCatalog? = { null },
    private val skills: () -> HypixelSkills? = { null },
    private val rules: () -> ItemValueRules,
) {
    private val views = HashMap<String, ProfileView>()
    private var priceSnapshot: PriceService.Snapshot? = null
    private var repository: NeuRepoIndex? = null
    private var texturepackRemover: TexturepackRemover.Items? = null
    private var networthCatalog: NetworthCatalog? = null
    private var skillLevels: HypixelSkills? = null

    fun clear() = views.clear()

    fun get(data: ProfileData, collections: List<CollectionDefinition>, prices: PriceService.Snapshot, repo: NeuRepoIndex?): ProfileView {
        val vanilla = TexturepackRemover.current()
        val networth = catalog()
        val levels = skills()
        if (prices !== priceSnapshot || repo !== repository || vanilla !== texturepackRemover ||
            networth != networthCatalog || levels !== skillLevels
        ) {
            priceSnapshot = prices
            repository = repo
            texturepackRemover = vanilla
            networthCatalog = networth
            skillLevels = levels
            clear()
        }
        return views.getOrPut(data.profileId) {
            ProfileViews.build(data, collections, repo, ProfileNetworth(MarketPrices(prices), repo, rules(), networth?.withListings(prices)), levels)
        }
    }
}

internal object ProfileNames {
    private val shape = Regex("[A-Za-z0-9_]{1,16}")

    fun valid(name: String): Boolean = shape.matches(name)

    fun failureText(failure: ApiResult.Failed): String = when (failure.kind) {
        ApiFailure.RATE_LIMITED -> "Rate limited, try again in a minute"
        ApiFailure.KEY_REJECTED -> "Hypixel rejected your API key"
        ApiFailure.KEY_MALFORMED -> "Your API key looks wrong"
        ApiFailure.AUTH_FAILED -> failure.reason.replaceFirstChar(Char::titlecase).ifBlank { "Could not verify Minecraft session" }
        ApiFailure.REQUEST -> when {
            failure.reason.startsWith("unknown player") -> "Player not found"
            failure.reason == "not found" -> "No SkyBlock profiles"
            else -> failure.reason.replaceFirstChar(Char::titlecase)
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
