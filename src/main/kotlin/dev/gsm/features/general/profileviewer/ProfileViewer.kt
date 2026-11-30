package dev.gsm.features.general.profileviewer

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.net.ApiFailure
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.then
import dev.gsm.core.repo.NeuRepo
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
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Player

internal object ProfileViewer : Feature(
    "profile_viewer", "Profile Viewer", "/gsm pv [name] shows a players skyblock profile", Category.GENERAL,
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
        val client = Minecraft.getInstance()
        pending?.cancel()
        val cached = cache.get(name, nowMs())
        val screen = ProfileViewerScreen(cached?.let(ProfileLoad::Ready) ?: ProfileLoad.Loading(name), ::buildView) { NeuRepo.index?.leveling }
        client.gui.setScreen(screen)
        if (cached != null) return
        pending = HypixelApiSettings.api.fetch({ loadPlayer(name) }) { result ->
            val load = when (result) {
                is ApiResult.Ok -> ProfileLoad.Ready(result.value).also { cache.put(name, result.value, nowMs()) }
                ApiResult.NoKey -> ProfileLoad.Failed(name, "no hypixel api key, set one in gsm settings")
                is ApiResult.Failed -> ProfileLoad.Failed(name, ProfileNames.failureText(result))
            }
            if (client.gui.screen() === screen) screen.load = load
        }
    }

    private suspend fun HypixelApi.loadPlayer(name: String): ApiResult<LoadedPlayer> =
        mojangProfile(name).then { player ->
            profiles(player.uuid).then { root ->
                val collections = (skyBlockCollections() as? ApiResult.Ok)?.value?.let(ProfileCollections::definitions).orEmpty()
                ApiResult.Ok(LoadedPlayer(player, ProfileParser.profiles(root, player.uuid), collections))
            }
        }

    private fun buildView(data: ProfileData, collections: List<CollectionDefinition>): ProfileView {
        val repo = NeuRepo.index
        val networth = ProfileNetworth(MarketPrices(GsmMod.prices.currentSnapshot()), repo, ItemValueTooltip.currentRules())
        return ProfileViews.build(data, collections, repo, networth)
    }

    private const val MAX_CACHED_PLAYERS = 8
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
