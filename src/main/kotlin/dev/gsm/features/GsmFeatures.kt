package dev.gsm.features

import dev.gsm.features.slayers.SlayerCarry
import dev.gsm.features.general.CommandAliases
import dev.gsm.features.general.CommandHotkeys
import dev.gsm.features.general.LeaveConfirm
import dev.gsm.features.general.PowerOrbLock
import dev.gsm.features.general.PetItemLock
import dev.gsm.features.general.BitsShop
import dev.gsm.features.general.PricePaid
import dev.gsm.features.general.DupeTracker
import dev.gsm.features.general.IslandHelpers
import dev.gsm.features.general.SpidersDen
import dev.gsm.features.dungeons.pathfinding.SecretPathfinding
import dev.gsm.features.general.ChatImagePreview
import dev.gsm.features.general.Launcher
import dev.gsm.features.general.PetWheel
import dev.gsm.features.dungeons.routes.SecretRoutes
import dev.gsm.features.mining.MiningBlockInfo
import dev.gsm.features.general.ChatNameMenu
import dev.gsm.features.general.CommandCompletions
import dev.gsm.features.general.ChatFade
import dev.gsm.features.farming.GlowingMushrooms
import dev.gsm.features.general.ItemDataCopy
import dev.gsm.features.general.CameraTweaks
import dev.gsm.features.dungeons.DungeonTimers
import dev.gsm.features.dungeons.DungeonRunStats
import dev.gsm.features.fishing.FishingAlerts
import dev.gsm.features.fishing.FishingItems
import dev.gsm.features.fishing.FishingTrackers
import dev.gsm.features.fishing.FishingStats
import dev.gsm.features.fishing.ArchfiendDice
import dev.gsm.features.farming.WateringHelper
import dev.gsm.features.slayers.CrimsonArmorStacks
import dev.gsm.features.slayers.HealingCircle
import dev.gsm.features.general.ChatMentions
import dev.gsm.features.general.BestiaryTracker
import dev.gsm.features.general.Deployables
import dev.gsm.features.general.PlayerChatFormat
import dev.gsm.features.general.ChatTabs
import dev.gsm.features.general.GamblingHelper
import dev.gsm.features.general.LagMeter
import dev.gsm.features.general.TextReplacer
import dev.gsm.features.general.ServerCooldowns
import dev.gsm.features.general.SoundBlocker
import dev.gsm.features.general.EffectTimers
import dev.gsm.features.general.ItemCharges
import dev.gsm.features.general.PiggyBankHelper
import dev.gsm.features.general.QuiverHud
import dev.gsm.features.general.SlotBinding
import dev.gsm.features.general.InventoryAlerts
import dev.gsm.features.general.WeatherAlert
import dev.gsm.features.general.Zoom
import dev.gsm.features.general.LoreExtras
import dev.gsm.features.general.crafthelper.CraftHelper
import dev.gsm.features.foraging.RainTimer
import dev.gsm.features.foraging.HoneycombTimer
import dev.gsm.features.fishing.LavaReplacement
import dev.gsm.features.fishing.ThunderSparks
import dev.gsm.features.fishing.FishedItemNames
import dev.gsm.features.fishing.LootshareRange
import dev.gsm.features.mining.KingTalisman
import dev.gsm.features.mining.FlowstateHelper
import dev.gsm.features.mining.GemstoneTracker
import dev.gsm.features.mining.DeepCavernsGuide
import dev.gsm.features.farming.PestProfitTracker
import dev.gsm.features.farming.GardenLevel
import dev.gsm.features.farming.FarmingWeight
import dev.gsm.features.farming.CropMoneyDisplay
import dev.gsm.features.farming.CropStartLocation
import dev.gsm.features.general.PetExtras
import dev.gsm.features.general.FairySouls
import dev.gsm.features.general.PreviousServers
import dev.gsm.features.general.CustomWardrobe
import dev.gsm.features.general.ConfigTransfer
import dev.gsm.features.general.InputTweaks
import dev.gsm.features.general.InventoryButtons
import dev.gsm.features.general.profileviewer.ProfileViewer
import dev.gsm.features.events.ChocolateShopPrice
import dev.gsm.features.events.BingoCard
import dev.gsm.features.rift.RiftAreaHelpers
import dev.gsm.features.mining.Scatha
import dev.gsm.features.mining.HotmHelper
import dev.gsm.features.foraging.HuntingTracker
import dev.gsm.features.foraging.ForagingTracker
import dev.gsm.features.general.itemlist.ItemList
import dev.gsm.features.farming.FarmingStats
import dev.gsm.features.farming.FarmingMouseLock
import dev.gsm.features.farming.GardenPlots
import dev.gsm.features.farming.GardenVisitors
import dev.gsm.features.farming.Composter
import dev.gsm.features.farming.GardenMenus
import dev.gsm.features.events.Mayor
import dev.gsm.features.events.SeasonalEvents
import dev.gsm.features.events.Carnival
import dev.gsm.features.economy.BazaarOrderTracker
import dev.gsm.features.economy.AuctionHelpers
import dev.gsm.features.economy.AnvilHelper
import dev.gsm.features.economy.SackValue
import dev.gsm.features.economy.AccessoryHelper
import dev.gsm.features.economy.MinionHelper
import dev.gsm.features.general.NoRender
import dev.gsm.features.general.Fullbright
import dev.gsm.features.general.Viewmodel
import dev.gsm.features.general.ChatTools
import dev.gsm.features.general.SkillProgress
import dev.gsm.features.general.Reminders
import dev.gsm.features.general.ItemCooldowns
import dev.gsm.features.general.ContainerPreview
import dev.gsm.features.general.UpdateChecker
import dev.gsm.features.general.StreamerMode
import dev.gsm.GsmMod
import dev.gsm.features.crimson.CrimsonBosses
import dev.gsm.features.crimson.CrimsonHelpers
import dev.gsm.features.crimson.DojoHelpers
import dev.gsm.features.crimson.KuudraChestProfitOverlay
import dev.gsm.features.crimson.KuudraHelpers
import dev.gsm.features.crimson.KuudraRunState
import dev.gsm.features.crimson.KuudraSplits
import dev.gsm.features.crimson.KuudraWaypoints
import dev.gsm.features.crimson.TrophyFishSession
import dev.gsm.features.crimson.VanquisherAlert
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
import dev.gsm.features.dungeons.run.DungeonCleanup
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
import dev.gsm.features.farming.GardenAlerts
import dev.gsm.features.farming.GardenHud
import dev.gsm.features.farming.Greenhouse
import dev.gsm.features.farming.PestHighlighter
import dev.gsm.features.farming.PestTracker
import dev.gsm.features.farming.PlotsWidget
import dev.gsm.features.farming.VisitorPrices
import dev.gsm.features.farming.VisitorShoppingList
import dev.gsm.features.fishing.BarnTimer
import dev.gsm.features.fishing.FishingCatch
import dev.gsm.features.fishing.FishingHelpers
import dev.gsm.features.fishing.FishingProfit
import dev.gsm.features.fishing.SeaCreatureAlerts
import dev.gsm.features.fishing.SeaCreatureTracker
import dev.gsm.features.fishing.FishingSpots
import dev.gsm.features.fishing.TrophyFish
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
import dev.gsm.features.mining.CrystalNucleus
import dev.gsm.features.mining.DarkMonolith
import dev.gsm.features.mining.DwarvenSolvers
import dev.gsm.features.mining.ForgeTracker
import dev.gsm.features.mining.FossilSolver
import dev.gsm.features.mining.GlaciteCold
import dev.gsm.features.mining.MetalDetector
import dev.gsm.features.mining.Mineshaft
import dev.gsm.features.mining.MiningEvents
import dev.gsm.features.mining.MiningQol
import dev.gsm.features.mining.PickaxeAbility
import dev.gsm.features.mining.PowderChests
import dev.gsm.features.mining.PowderSession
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
        features.register(CommandHotkeys)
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
        features.register(NoRender)
        features.register(Fullbright)
        features.register(Viewmodel)
        features.register(ChatTools)
        features.register(SkillProgress)
        features.register(Reminders)
        features.register(ItemCooldowns)
        features.register(ContainerPreview)
        features.register(UpdateChecker)
        features.register(StreamerMode)
        features.register(ItemList)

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
        features.register(DungeonCleanup)

        KuudraRunState.register()
        features.register(KuudraSplits)
        features.register(KuudraWaypoints)
        features.register(KuudraChestProfitOverlay)
        features.register(TrophyFishSession)
        features.register(CrimsonBosses)
        features.register(VanquisherAlert)
        features.register(KuudraHelpers)
        features.register(DojoHelpers)
        features.register(CrimsonHelpers)

        FishingCatch.register()
        features.register(SeaCreatureAlerts)
        features.register(BarnTimer)
        features.register(FishingProfit)
        features.register(FishingHelpers)
        features.register(SeaCreatureTracker)
        features.register(FishingSpots)
        features.register(TrophyFish)

        features.register(GlaciteCold)
        features.register(PickaxeAbility)
        features.register(ForgeTracker)
        features.register(CrystalNucleus)
        features.register(PowderSession)
        features.register(MiningEvents)
        features.register(DwarvenSolvers)
        features.register(DarkMonolith)
        features.register(MiningQol)
        features.register(CrystalHollows)
        features.register(CommissionWaypoints)
        features.register(FossilSolver)
        features.register(MetalDetector)
        features.register(Mineshaft)
        features.register(PowderChests)
        features.register(TunnelMaps)
        features.register(Scatha)
        features.register(HotmHelper)

        features.register(PestTracker)
        features.register(GardenHud)
        features.register(GardenAlerts)
        features.register(VisitorPrices)
        features.register(VisitorShoppingList)
        features.register(ContestSummary)
        features.register(PlotsWidget)
        features.register(PestHighlighter)
        features.register(Greenhouse)
        features.register(FarmingStats)
        features.register(FarmingMouseLock)
        features.register(GardenPlots)
        features.register(GardenVisitors)
        features.register(Composter)
        features.register(GardenMenus)
        features.register(ForagingHelpers)
        features.register(HuntingHelpers)
        features.register(HuntingTracker)
        features.register(ForagingTracker)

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
        features.register(BazaarOrderTracker)
        features.register(AuctionHelpers)
        features.register(AnvilHelper)
        features.register(SackValue)
        features.register(AccessoryHelper)
        features.register(MinionHelper)

        features.register(Diana)
        features.register(Hoppity)
        features.register(SkyBlockEvents)
        features.register(RiftHelpers)
        features.register(EndHelpers)
        features.register(TrapperHelpers)
        features.register(ChocolateFactoryStats)
        features.register(Mayor)
        features.register(SeasonalEvents)
        features.register(Carnival)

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

        features.register(RiftAreaHelpers)
        features.register(KingTalisman)
        features.register(FlowstateHelper)
        features.register(GemstoneTracker)
        features.register(DeepCavernsGuide)
        features.register(PestProfitTracker)
        features.register(CropMoneyDisplay)
        features.register(FarmingWeight)
        features.register(GardenLevel)
        features.register(CropStartLocation)
        features.register(LavaReplacement)
        features.register(ThunderSparks)
        features.register(FishedItemNames)
        features.register(LootshareRange)
        features.register(BingoCard)
        features.register(ChocolateShopPrice)
        features.register(PetExtras)
        features.register(ProfileViewer)
        features.register(CustomWardrobe)
        features.register(InventoryButtons)
        features.register(FairySouls)
        features.register(InputTweaks)
        features.register(PreviousServers)
        features.register(ConfigTransfer)

        features.register(FishingAlerts)
        features.register(FishingItems)
        features.register(FishingTrackers)
        features.register(FishingStats)
        features.register(ArchfiendDice)
        features.register(Zoom)
        features.register(WeatherAlert)
        features.register(LoreExtras)
        features.register(InventoryAlerts)
        features.register(QuiverHud)
        features.register(LagMeter)
        features.register(ServerCooldowns)
        features.register(EffectTimers)
        features.register(PiggyBankHelper)
        features.register(CraftHelper)
        features.register(DungeonTimers)
        features.register(DungeonRunStats)
        features.register(CrimsonArmorStacks)
        features.register(HealingCircle)
        features.register(RainTimer)
        features.register(HoneycombTimer)
        features.register(WateringHelper)
        features.register(BestiaryTracker)
        features.register(Deployables)
        features.register(GamblingHelper)
        features.register(ItemCharges)
        features.register(ChatTabs)
        features.register(ChatMentions)
        features.register(PlayerChatFormat)
        features.register(TextReplacer)
        features.register(SoundBlocker)
        features.register(SlotBinding)

        features.register(ItemDataCopy)
        features.register(CameraTweaks)
        features.register(GlowingMushrooms)

        features.register(SecretRoutes)
        features.register(ChatNameMenu)
        features.register(CommandCompletions)
        features.register(ChatFade)
        features.register(MiningBlockInfo)

        features.register(PetWheel)
        features.register(Launcher)
        features.register(SecretPathfinding)
        features.register(ChatImagePreview)

        features.register(CommandAliases)
        features.register(LeaveConfirm)
        features.register(PowerOrbLock)
        features.register(PetItemLock)
        features.register(BitsShop)
        features.register(PricePaid)
        features.register(DupeTracker)
        features.register(SlayerCarry)
        features.register(IslandHelpers)
        features.register(SpidersDen)
    }
}
