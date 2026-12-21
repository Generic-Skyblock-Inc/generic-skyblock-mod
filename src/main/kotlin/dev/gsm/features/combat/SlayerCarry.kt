package dev.gsm.features.combat

import net.minecraft.commands.SharedSuggestionProvider
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.command.ArgumentSuggestions
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.abs

@GsmFeature
internal object SlayerCarry : Feature(
    "slayer_carry", "Slayer Carries", "counts bosses you kill for others", Category.COMBAT,
) {
    private val carryHud = group("HUD") {
        hud("carry_hud", "Carries", HudBounds(x = -8f, y = 124f, anchor = HudAnchor.TOP_RIGHT),
            listOf("steve: 3/5, 32.1s avg, paid 1.5M/2.5M", "alex: 2 kills, 41.0s avg", "last: steve 28.4s"))
    }
    private val countStrangers = toggle("count_strangers", "Count Bosses of People Not on the List", true)
    private val tradePayments = toggle("trade_payments", "Add Traded Coins as Payment", true)
        .describedAs("coins from a trade with a client count as paid")
    private val doneAlert = toggle("done_alert", "Popup When a Carry Is Done", true)

    private val logger = LoggerFactory.getLogger("GSM Slayer Carries")
    private val store by lazy { SlayerCarryStore(with(GsmPaths.default) { resolveFile(slayerCarriesFile) }) }
    private val watch = CarryBossWatch()
    private var unreadable = false
    private var book: CarryBook? = null
    private var lastTradePartner: String? = null
    private var lastTradeAt = 0L
    private var ticks = 0

    init {
        action("clear", "Clear Carries") {
            loadedBook()?.clear()
            save()
        }
        listen<ClientTickEvent>(GsmMod.events) { onTick(it) }
        listen<ChatMessageEvent>(GsmMod.events) { if (!it.actionbar) onChat(it.plain) }
        GsmMod.events.subscribe<WorldChangeEvent> { leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { leaveWorld() }
        HudManager.registerLineHud(this, carryHud, "carries", preview = ::previewLines) {
            if (!GsmMod.skyBlock.inSkyBlock) emptyList() else loadedBook()?.let(SlayerCarryLogic::lines).orEmpty()
        }
    }

    override fun onDisable() = leaveWorld()

    private fun previewLines(): List<HudLine> = listOf(
        SlayerCarryLogic.clientLine("steve", 3, 5, "32.1s", SlayerCarryLogic.Payment("1.5M/2.5M", paidInFull = false)),
        SlayerCarryLogic.strangerLine("alex", 2, "41.0s"),
        SlayerCarryLogic.lastKillLine("steve", "28.4s"),
    )

    private fun leaveWorld() {
        watch.clear()
        lastTradePartner = null
        lastTradeAt = 0L
        ticks = 0
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (!GsmMod.skyBlock.inSkyBlock || ++ticks % SCAN_TICKS != 0) return
        val playerSpot = CarryBossWatch.Spot(player.x, player.y, player.z)
        val kills = watch.update({ id ->
            level.getEntity(id)?.takeIf { it.isAlive }?.let { CarryBossWatch.Spot(it.x, it.y, it.z) }
        }, playerSpot, nowMs())
        kills.forEach(::recordKill)
        scan(level, player)
    }

    private fun scan(level: ClientLevel, player: LocalPlayer) {
        val area = AABB.ofSize(player.position(), SCAN_RANGE * 2, SCAN_RANGE * 2, SCAN_RANGE * 2)
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.isAlive && it.hasCustomName() }
        val self = player.gameProfile.name()
        for (stand in stands) {
            if (stand.id in watch.tracked) continue
            val owner = SlayerCarryLogic.owner(stand.name.string) ?: continue
            if (owner.equals(self, ignoreCase = true) || !player.hasLineOfSight(stand)) continue
            val label = bossLabel(stand, stands) ?: continue
            watch.seen(stand.id, owner, label, CarryBossWatch.Spot(stand.x, stand.y, stand.z), nowMs())
        }
    }

    private fun bossLabel(owner: ArmorStand, stands: List<ArmorStand>): String? = stands.asSequence()
        .filter { it !== owner && it.position().subtract(owner.position()).horizontalDistanceSqr() <= LABEL_RADIUS_SQ }
        .filter { abs(it.y - owner.y) <= LABEL_HEIGHT }
        .mapNotNull { SlayerBossLogic.nametag(it.name.string) }
        .firstOrNull { !it.mob.miniboss }
        ?.title

    private fun recordKill(kill: CarryKill) {
        val current = loadedBook() ?: return
        val client = current.record(kill, countStrangers.value) ?: return
        save()
        if (client.finished && doneAlert.value) {
            PopupManager.toast("carry done", "${client.name} ${client.done}/${client.requested}", HudText.GREEN)
        }
    }

    private fun onChat(line: String) {
        if (!tradePayments.value) return
        val now = nowMs()
        SlayerCarryLogic.tradePartner(line)?.let {
            lastTradePartner = it
            lastTradeAt = now
            return
        }
        val partner = lastTradePartner ?: return
        if (now - lastTradeAt > TRADE_PAYMENT_WINDOW_MS) {
            lastTradePartner = null
            return
        }
        val coins = SlayerCarryLogic.tradedCoins(line) ?: return
        lastTradePartner = null
        if (loadedBook()?.pay(partner, coins) != null) save()
    }

    private fun loadedBook(): CarryBook? {
        book?.let { return it }
        if (unreadable) return null
        return try {
            CarryBook(store.load()).also { book = it }
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read slayer carries", error)
            unreadable = true
            null
        }
    }

    private fun save() {
        val current = book ?: return
        try {
            store.save(current.clients)
        } catch (error: IOException) {
            logger.warn("Could not save slayer carries", error)
        }
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("carry", "slayer carries, lists who you still owe kills")
        .executes(::list)
        .then(literal("add", "adds carries for a player, with an optional price each like 500k").then(argument("name", StringArgumentType.word())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(ArgumentSuggestions.onlinePlayers(), builder) }
            .then(argument("count", IntegerArgumentType.integer(1, MAX_CARRIES))
                .executes { add(it, null) }
                .then(argument("price", StringArgumentType.word()).executes { context ->
                    val price = SlayerCarryLogic.parseCoins(StringArgumentType.getString(context, "price"))
                        ?: return@executes reply(context, "use a price like 500k or 1.5m", error = true)
                    add(context, price)
                }))))
        .then(literal("paid", "adds coins a player paid you, like 1.5m").then(carriedPlayer()
            .then(argument("coins", StringArgumentType.word()).executes { context ->
                val name = StringArgumentType.getString(context, "name")
                val coins = SlayerCarryLogic.parseCoins(StringArgumentType.getString(context, "coins"))
                    ?: return@executes reply(context, "use an amount like 500k or 1.5m", error = true)
                val client = loadedBook()?.pay(name, coins) ?: return@executes reply(context, "$name isnt on the carry list", error = true)
                save()
                reply(context, "${client.name} paid ${formatCoins(client.paid.toDouble())}")
            })))
        .then(literal("remove", "takes a player off the list").then(carriedPlayer().executes { context ->
            val name = StringArgumentType.getString(context, "name")
            if (loadedBook()?.remove(name) != true) return@executes reply(context, "$name isnt on the carry list", error = true)
            save()
            reply(context, "removed $name")
        }))
        .then(literal("clear", "empties the carry list").executes { context ->
            loadedBook()?.clear()
            save()
            reply(context, "cleared carries")
        })

    private fun carriedPlayer() = argument("name", StringArgumentType.word()).suggests { _, builder ->
        SharedSuggestionProvider.suggest(loadedBook()?.clients.orEmpty().map { it.name }, builder)
    }

    private fun add(context: CommandContext<FabricClientCommandSource>, price: Long?): Int {
        val name = StringArgumentType.getString(context, "name")
        val count = IntegerArgumentType.getInteger(context, "count")
        val current = loadedBook() ?: return reply(context, "carry list couldnt be read", error = true)
        val client = current.add(name, count, price)
        save()
        val cost = if (client.pricePer > 0) ", ${formatCoins(client.pricePer.toDouble())} each" else ""
        return reply(context, "${client.name}: ${client.done}/${client.requested}$cost")
    }

    private fun list(context: CommandContext<FabricClientCommandSource>): Int {
        val lines = loadedBook()?.let(SlayerCarryLogic::lines).orEmpty()
        if (lines.isEmpty()) return reply(context, "no carries, add one with /gsm carry add <name> <count> [price]")
        lines.forEach { context.source.sendFeedback(ClientFeedback.chatMessage(it.text)) }
        return 1
    }

    private fun reply(context: CommandContext<FabricClientCommandSource>, text: String, error: Boolean = false): Int {
        if (error) {
            context.source.sendError(ClientFeedback.chatError(text))
            return 0
        }
        context.source.sendFeedback(ClientFeedback.chatMessage(text))
        return 1
    }

    private const val SCAN_TICKS = 5
    private const val SCAN_RANGE = 32.0
    private const val LABEL_RADIUS_SQ = 0.6 * 0.6
    private const val LABEL_HEIGHT = 3.0
    private const val MAX_CARRIES = 1_000
    private const val TRADE_PAYMENT_WINDOW_MS = 5_000L
}
