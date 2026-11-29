package dev.gsm.features

import dev.gsm.GsmMod
import dev.gsm.features.crimson.CrimsonHelpers
import dev.gsm.features.crimson.CrimsonIsle
import dev.gsm.features.crimson.DojoHelpers
import dev.gsm.features.crimson.Kuudra
import dev.gsm.features.crimson.KuudraHelpers
import dev.gsm.features.dungeons.BlessingsHud
import dev.gsm.features.dungeons.ChestProfit
import dev.gsm.features.dungeons.DeviceSolvers
import dev.gsm.features.dungeons.DungeonBoss
import dev.gsm.features.dungeons.DungeonHighlights
import dev.gsm.features.dungeons.DungeonItemHelpers
import dev.gsm.features.dungeons.DungeonMap
import dev.gsm.features.dungeons.DungeonQol
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.dungeons.DungeonUtility
import dev.gsm.features.dungeons.DungeonWaypoints
import dev.gsm.features.dungeons.FloorBossSolvers
import dev.gsm.features.dungeons.InvincibilityHud
import dev.gsm.features.dungeons.MimicDetector
import dev.gsm.features.dungeons.PartyFinder
import dev.gsm.features.dungeons.PlayerSecrets
import dev.gsm.features.dungeons.ProfessorHelper
import dev.gsm.features.dungeons.PuzzleSolver
import dev.gsm.features.dungeons.PuzzleTimers
import dev.gsm.features.dungeons.RoomPuzzles
import dev.gsm.features.dungeons.SecretWaypoints
import dev.gsm.features.dungeons.SpiritLeap
import dev.gsm.features.dungeons.TeammateNameTags
import dev.gsm.features.dungeons.TerminalProgressHud
import dev.gsm.features.dungeons.TerminalSolver
import dev.gsm.features.dungeons.TerminalTimes
import dev.gsm.features.dungeons.WitherDragons
import dev.gsm.features.dungeons.WorldPuzzles
import dev.gsm.features.dungeons.score.DungeonScore
import dev.gsm.features.economy.BazaarQuickQuantities
import dev.gsm.features.economy.ChestValue
import dev.gsm.features.economy.FancyAuctionHouse
import dev.gsm.features.economy.ItemValueTooltip
import dev.gsm.features.economy.MarketOverlay
import dev.gsm.features.economy.MuseumOverlay
import dev.gsm.features.economy.SearchOverlay
import dev.gsm.features.events.ChocolateFactoryStats
import dev.gsm.features.events.Diana
import dev.gsm.features.events.Hoppity
import dev.gsm.features.events.SkyBlockEvents
import dev.gsm.features.farming.ContestSummary
import dev.gsm.features.farming.GardenSuite
import dev.gsm.features.farming.Greenhouse
import dev.gsm.features.farming.PestHighlighter
import dev.gsm.features.farming.PestTracker
import dev.gsm.features.farming.PlotsWidget
import dev.gsm.features.farming.VisitorShoppingList
import dev.gsm.features.fishing.BarnTimer
import dev.gsm.features.fishing.FishingCatch
import dev.gsm.features.fishing.FishingHelpers
import dev.gsm.features.fishing.FishingProfit
import dev.gsm.features.fishing.SeaCreatureAlerts
import dev.gsm.features.fishing.SeaCreatureTracker
import dev.gsm.features.foraging.ForagingHelpers
import dev.gsm.features.foraging.HuntingHelpers
import dev.gsm.features.general.ActionbarHud
import dev.gsm.features.general.ArmorHud
import dev.gsm.features.general.ChatFilter
import dev.gsm.features.general.ChatRules
import dev.gsm.features.general.ChatUtils
import dev.gsm.features.general.DiscordPresence
import dev.gsm.features.general.FancyCraftingTable
import dev.gsm.features.general.GsmSettings
import dev.gsm.features.general.HypixelApiSettings
import dev.gsm.features.general.InputCalculator
import dev.gsm.features.general.ItemPickupLog
import dev.gsm.features.general.ItemProtection
import dev.gsm.features.general.PartyCommands
import dev.gsm.features.general.PetHud
import dev.gsm.features.general.PopupAlerts
import dev.gsm.features.general.QuickNav
import dev.gsm.features.general.RareDropPopups
import dev.gsm.features.general.SackDisplay
import dev.gsm.features.general.Shortcuts
import dev.gsm.features.general.SlotLock
import dev.gsm.features.general.StatusBars
import dev.gsm.features.general.StatusHud
import dev.gsm.features.general.WardrobeKeybinds
import dev.gsm.features.general.WikiLookup
import dev.gsm.features.mining.CommissionWaypoints
import dev.gsm.features.mining.CrystalHollows
import dev.gsm.features.mining.FossilSolver
import dev.gsm.features.mining.GlaciteCold
import dev.gsm.features.mining.MetalDetector
import dev.gsm.features.mining.Mineshaft
import dev.gsm.features.mining.MiningSuite
import dev.gsm.features.mining.PickaxeAbility
import dev.gsm.features.mining.PowderChests
import dev.gsm.features.mining.TunnelMaps
import dev.gsm.features.overlay.CustomScoreboard
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.features.overlay.TabHud
import dev.gsm.features.render.AttributeOverlay
import dev.gsm.features.render.CompactDamage
import dev.gsm.features.render.ContainerSearch
import dev.gsm.features.render.ItemBadges
import dev.gsm.features.render.ItemRarity
import dev.gsm.features.render.MobHealthBars
import dev.gsm.features.render.SmoothTeleport
import dev.gsm.features.render.TeleportOverlay
import dev.gsm.features.render.Waypoints
import dev.gsm.features.rift.EndHelpers
import dev.gsm.features.rift.RiftHelpers
import dev.gsm.features.rift.TrapperHelpers
import dev.gsm.features.slayers.SlayerBoss
import dev.gsm.features.slayers.SlayerHelpers
import dev.gsm.features.slayers.SlayerHud
import dev.gsm.features.slayers.SlayerProfit






object GsmFeatures {
    fun registerAll() {
        val features = GsmMod.features
        features.register(GsmSettings)
        features.register(HypixelApiSettings)
        features.register(PopupAlerts)
        features.register(Shortcuts)
        features.register(ActionbarHud)
        features.register(PetHud)
        features.register(StatusHud)
        features.register(SlotLock)
        features.register(WardrobeKeybinds)
        features.register(ItemPickupLog)
        features.register(SackDisplay)
        features.register(WikiLookup)
        features.register(InputCalculator)
        features.register(ChatRules)
        features.register(ItemProtection)
        features.register(QuickNav)
        features.register(FancyCraftingTable)
        features.register(StatusBars)
        features.register(DiscordPresence)

        features.register(RareDropPopups)
        features.register(ChatFilter)
        features.register(ChatUtils)
        features.register(PartyCommands)

        DungeonState.register(GsmMod.events, GsmMod.skyBlock)
        features.register(DungeonScore)
        features.register(DungeonMap)
        features.register(InvincibilityHud)
        features.register(DungeonBoss)
        features.register(BlessingsHud)
        features.register(PartyFinder)
        features.register(DungeonHighlights)
        features.register(MimicDetector)
        features.register(SpiritLeap)
        features.register(TerminalSolver)
        features.register(PuzzleSolver)
        features.register(ChestProfit)
        features.register(WitherDragons)
        features.register(FloorBossSolvers)
        features.register(WorldPuzzles)
        features.register(DungeonUtility)
        features.register(SecretWaypoints)
        features.register(DeviceSolvers)
        features.register(RoomPuzzles)
        features.register(TerminalTimes)
        features.register(DungeonQol)
        features.register(TeammateNameTags)
        features.register(DungeonItemHelpers)
        features.register(ProfessorHelper)
        features.register(TerminalProgressHud)
        features.register(PuzzleTimers)
        features.register(DungeonWaypoints)
        features.register(PlayerSecrets)

        features.register(Kuudra)
        features.register(CrimsonIsle)
        features.register(KuudraHelpers)
        features.register(DojoHelpers)
        features.register(CrimsonHelpers)

        FishingCatch.register()
        features.register(SeaCreatureAlerts)
        features.register(BarnTimer)
        features.register(FishingProfit)
        features.register(FishingHelpers)
        features.register(SeaCreatureTracker)

        features.register(GlaciteCold)
        features.register(PickaxeAbility)
        features.register(MiningSuite)
        features.register(CrystalHollows)
        features.register(CommissionWaypoints)
        features.register(FossilSolver)
        features.register(MetalDetector)
        features.register(Mineshaft)
        features.register(PowderChests)
        features.register(TunnelMaps)

        features.register(PestTracker)
        features.register(GardenSuite)
        features.register(VisitorShoppingList)
        features.register(ContestSummary)
        features.register(PlotsWidget)
        features.register(PestHighlighter)
        features.register(Greenhouse)
        features.register(ForagingHelpers)
        features.register(HuntingHelpers)

        features.register(SlayerHud)
        features.register(SlayerBoss)
        features.register(SlayerHelpers)
        features.register(SlayerProfit)

        features.register(ItemValueTooltip)
        features.register(MarketOverlay)
        features.register(ChestValue)
        features.register(BazaarQuickQuantities)
        features.register(SearchOverlay)
        features.register(FancyAuctionHouse)
        features.register(MuseumOverlay)

        features.register(Diana)
        features.register(Hoppity)
        features.register(SkyBlockEvents)
        features.register(RiftHelpers)
        features.register(EndHelpers)
        features.register(TrapperHelpers)
        features.register(ChocolateFactoryStats)

        features.register(ContainerSearch)
        features.register(ArmorHud)
        features.register(Waypoints)
        features.register(ItemRarity)
        features.register(ItemBadges)
        features.register(CompactDamage)
        features.register(MobHealthBars)
        features.register(TeleportOverlay)
        features.register(SmoothTeleport)
        features.register(AttributeOverlay)
        features.register(TabHud)
        features.register(CustomScoreboard)
        features.register(StorageOverlay)
    }
}
