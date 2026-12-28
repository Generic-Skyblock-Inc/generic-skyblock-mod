package dev.gsm.core.config

import dev.gsm.util.JsonFiles
import net.fabricmc.loader.api.FabricLoader
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileSystemException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.attribute.BasicFileAttributes

class GsmPaths(val root: Path) {
    val configFile: Path = root.resolve("config.json")
    val localConfigFile: Path = root.resolve("local.json")
    val dataDir: Path = root.resolve("data")
    val cacheDir: Path = root.resolve("cache")

    val setupsDir: Path = dataDir.resolve("setups")
    val shortcutsFile: Path = setupsDir.resolve("shortcuts.json")
    val hotkeysFile: Path = setupsDir.resolve("hotkeys.json")
    val chatTabsFile: Path = setupsDir.resolve("chat-tabs.json")
    val inventoryButtonsFile: Path = setupsDir.resolve("inventory-buttons.json")
    val itemFavouritesFile: Path = setupsDir.resolve("item-favourites.json")
    val waypointGroupsFile: Path = setupsDir.resolve("waypoint-groups.json")
    val dungeonWaypointsFile: Path = setupsDir.resolve("dungeon-waypoints.json")
    val secretRoutesFile: Path = setupsDir.resolve("secret-routes.json")

    val profilesDir: Path = dataDir.resolve("profiles")

    val dungeonsDir: Path = dataDir.resolve("dungeons")
    val terminalPbsFile: Path = dungeonsDir.resolve("terminal-pbs.json")
    val puzzlePbsFile: Path = dungeonsDir.resolve("puzzle-pbs.json")
    val termSimPbsFile: Path = dungeonsDir.resolve("termsim-pbs.json")
    val relicPbsFile: Path = dungeonsDir.resolve("relic-pbs.json")
    val crystalPbsFile: Path = dungeonsDir.resolve("crystal-pbs.json")
    val bloodCampsFile: Path = dungeonsDir.resolve("blood-camps.json")
    val runSplitsPbsFile: Path = dungeonsDir.resolve("run-splits-pbs.json")
    val dungeonRunsFile: Path = dungeonsDir.resolve("runs.json")
    val readyCheckFile: Path = dungeonsDir.resolve("ready-check.json")
    val secretSpotsFile: Path = dungeonsDir.resolve("secret-spots.json")

    val slayersDir: Path = dataDir.resolve("slayers")
    val slayerProfitFile: Path = slayersDir.resolve("profit.json")
    val slayerTimesFile: Path = slayersDir.resolve("times.json")
    val slayerCarriesFile: Path = slayersDir.resolve("carries.json")

    val economyDir: Path = dataDir.resolve("economy")
    val auctionsFile: Path = economyDir.resolve("auctions.json")
    val bazaarOrdersFile: Path = economyDir.resolve("bazaar-orders.json")
    val accessoriesFile: Path = economyDir.resolve("accessories.json")
    val pricePaidFile: Path = economyDir.resolve("price-paid.json")
    val searchHistoryFile: Path = economyDir.resolve("search-history.json")

    val skillsDir: Path = dataDir.resolve("skills")
    val gardenFile: Path = skillsDir.resolve("garden.json")
    val miningProfilesFile: Path = skillsDir.resolve("mining.json")
    val fishingDataFile: Path = skillsDir.resolve("fishing.json")
    val trophyFishFile: Path = skillsDir.resolve("trophy-fish.json")
    val shardProgressFile: Path = skillsDir.resolve("shards.json")

    val worldDir: Path = dataDir.resolve("world")
    val trapperTrackerFile: Path = worldDir.resolve("trapper.json")
    val riftProgressFile: Path = worldDir.resolve("rift-progress.json")
    val riftRemindersFile: Path = worldDir.resolve("rift-reminders.json")
    val dragonsFile: Path = worldDir.resolve("dragons.json")
    val zealotsFile: Path = worldDir.resolve("zealots.json")
    val spidersDenRelicsFile: Path = worldDir.resolve("spiders-den-relics.json")
    val treasureHunterFile: Path = worldDir.resolve("treasure-hunter.json")
    val cakesFile: Path = worldDir.resolve("cakes.json")
    val hoppitySummaryFile: Path = worldDir.resolve("hoppity.json")
    val bingoCardFile: Path = worldDir.resolve("bingo-card.json")

    val miscDir: Path = dataDir.resolve("misc")
    val lockedSlotsFile: Path = miscDir.resolve("locked-slots.json")
    val slotBindingsFile: Path = miscDir.resolve("slot-bindings.json")
    val protectedItemsFile: Path = miscDir.resolve("protected-items.json")
    val itemLooksFile: Path = miscDir.resolve("item-customization.json")
    val craftHelperFile: Path = miscDir.resolve("craft-helper.json")
    val remindersFile: Path = miscDir.resolve("reminders.json")
    val launcherFile: Path = miscDir.resolve("launcher.json")
    val scoreboardMaxwellFile: Path = miscDir.resolve("maxwell.json")
    val dyesFile: Path = miscDir.resolve("dyes.json")

    val chatLogsDir: Path = dataDir.resolve("chat-logs")
    val pendingOldModDisableFile: Path = dataDir.resolve("config-import-pending.json")
    val oldModBackupDir: Path = dataDir.resolve("config-import-backups")

    val repoDir: Path = cacheDir.resolve("repo")
    val neuRepoDir: Path = repoDir.resolve("neu")
    val skyHanniRepoDir: Path = repoDir.resolve("skyhanni")
    val hypixelRepoDir: Path = repoDir.resolve("hypixel")
    val skyHelperRepoDir: Path = repoDir.resolve("skyhelper")
    val gsmPriceDir: Path = repoDir.resolve("gsm-prices")
    val wikiRepoDir: Path = repoDir.resolve("wiki")
    val starredRepoDir: Path = repoDir.resolve("starred")
    val binHistoryFile: Path = cacheDir.resolve("bin-history.bin")

    private val legacyRepoDirs = mapOf(
        neuRepoDir.resolve("constants") to repoDir.resolve("neu-constants/constants"),
        skyHanniRepoDir.resolve("constants") to repoDir.resolve("constants"),
    )

    private val absoluteRoot = root.toAbsolutePath().normalize()
    private val resolved = mutableSetOf<Path>()
    private val legacyLocalConfigFile = root.resolve("local/local.json")
    private val legacyFiles = buildMap {
        fun add(target: Path, folder: String, name: String = target.fileName.toString()) {
            put(target.toAbsolutePath().normalize(), listOf(root.resolve(folder).resolve(name), root.resolve(name)))
        }
        for (file in listOf(shortcutsFile, inventoryButtonsFile, itemFavouritesFile, waypointGroupsFile, dungeonWaypointsFile, secretRoutesFile)) {
            add(file, "user")
        }
        put(localConfigFile.toAbsolutePath().normalize(), listOf(legacyLocalConfigFile))
        for (file in listOf(
            terminalPbsFile, puzzlePbsFile, termSimPbsFile, auctionsFile, accessoriesFile, pricePaidFile, searchHistoryFile,
            gardenFile, trophyFishFile, riftProgressFile, riftRemindersFile, dragonsFile, zealotsFile,
            spidersDenRelicsFile, treasureHunterFile, cakesFile, bingoCardFile, lockedSlotsFile, slotBindingsFile,
            protectedItemsFile, craftHelperFile, remindersFile, launcherFile,
        )) {
            add(file, "state")
        }
        add(slayerProfitFile, "state", "slayer-profit.json")
        add(slayerTimesFile, "state", "slayer-times.json")
        add(slayerCarriesFile, "state", "slayer-carries.json")
        add(bazaarOrdersFile, "state", "bazaar_orders.json")
        add(miningProfilesFile, "state", "mining-profiles.json")
        add(fishingDataFile, "state", "fishing-data.json")
        add(shardProgressFile, "state", "shard-progress.json")
        add(trapperTrackerFile, "state", "trapper-tracker.json")
        add(hoppitySummaryFile, "state", "hoppity-summary.json")
        add(scoreboardMaxwellFile, "state", "scoreboard-maxwell.json")
        put(binHistoryFile.toAbsolutePath().normalize(), listOf(root.resolve("bin-history.bin")))
    }

    fun profileFile(uuid: String, profile: String, fileName: String, legacyDirName: String, vararg sharedLegacies: Path): Path {
        val target = profilesDir.resolve(uuid).resolve(profile).resolve("$fileName.json")
        val claimed = sharedLegacies.map { claimShared(it, uuid, profile) }.toTypedArray()
        return resolveFile(target, *profileLegacies(legacyDirName, "$uuid/$profile.json"), *claimed)
    }

    @Synchronized
    fun claimShared(shared: Path, uuid: String, profile: String): Path {
        val claimed = profilesDir.resolve(uuid).resolve(profile).resolve("shared-${shared.fileName}")
        val tagged = shared.resolveSibling("${shared.fileName}.$uuid.$profile")
        if (Files.exists(tagged, NOFOLLOW_LINKS)) return tagged
        if (Files.exists(claimed, NOFOLLOW_LINKS) || !Files.isRegularFile(shared, NOFOLLOW_LINKS)) return claimed
        Files.createDirectories(claimed.toAbsolutePath().parent)
        val moved = try {
            Files.move(shared, claimed, ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(shared, tagged, ATOMIC_MOVE)
        }
        pruneEmptyParents(shared.toAbsolutePath().normalize().parent)
        return moved
    }

    fun profileDir(uuid: String, profile: String, dirName: String, legacyDirName: String = dirName): Path {
        val target = profilesDir.resolve(uuid).resolve(profile).resolve(dirName)
        return resolveDir(target, *profileLegacies(legacyDirName, "$uuid/$profile"))
    }

    fun accountFile(uuid: String, fileName: String, legacyDirName: String = fileName): Path {
        val target = profilesDir.resolve(uuid).resolve("$fileName.json")
        return resolveFile(target, *profileLegacies(legacyDirName, "$uuid.json"))
    }

    private fun profileLegacies(dirName: String, relative: String): Array<Path> = arrayOf(
        root.resolve("state").resolve(dirName).resolve(relative),
        root.resolve(dirName).resolve(relative),
    )

    private fun legacyCandidates(target: Path): List<Path> = legacyFiles[target].orEmpty()

    internal fun hasLegacyLocalConfig(target: Path): Boolean =
        target.toAbsolutePath().normalize() == absoluteRoot.resolve("local.json") &&
            !Files.notExists(legacyLocalConfigFile, NOFOLLOW_LINKS)

    @Synchronized
    fun resolveFile(target: Path, vararg extraLegacies: Path): Path {
        val key = target.toAbsolutePath().normalize()
        if (key in resolved) return target
        for (legacy in legacyCandidates(key) + extraLegacies) {
            if (migrateFile(legacy, target)) pruneEmptyParents(legacy.toAbsolutePath().normalize().parent)
        }
        resolved.add(key)
        return target
    }

    fun resolveRepoSource(source: Path): Path {
        resolveDir(repoDir)
        for ((target, legacy) in legacyRepoDirs) if (target.startsWith(source)) resolveDir(target, legacy)
        return source
    }

    @Synchronized
    fun resolveDir(target: Path, vararg extraLegacies: Path): Path {
        val key = target.toAbsolutePath().normalize()
        if (key in resolved) return target
        val legacies = if (extraLegacies.isEmpty()) arrayOf(root.resolve(target.fileName)) else extraLegacies
        for (legacy in legacies) migrateDirectory(legacy, target)
        resolved.add(key)
        return target
    }

    private fun migrateFile(legacy: Path, target: Path): Boolean {
        if (legacy.toAbsolutePath().normalize() == target.toAbsolutePath().normalize() || Files.notExists(legacy, NOFOLLOW_LINKS)) {
            return false
        }
        try {
            if (!Files.isRegularFile(legacy, NOFOLLOW_LINKS)) {
                throw FileSystemException(legacy.toString(), null, "expected a legacy file")
            }
            if (Files.notExists(target, NOFOLLOW_LINKS) && copyLegacy(legacy, target)) {
                return Files.deleteIfExists(legacy)
            }
            if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) {
                throw FileSystemException(target.toString(), null, "expected a migration target file")
            }
            if (legacy.fileName == target.fileName && Files.isSameFile(legacy.toAbsolutePath().parent, target.toAbsolutePath().parent)) {
                return false
            }
            return Files.mismatch(legacy, target) == -1L && Files.deleteIfExists(legacy)
        } catch (error: NoSuchFileException) {
            if (Files.notExists(legacy, NOFOLLOW_LINKS)) return false
            throw error
        }
    }

    private fun copyLegacy(legacy: Path, target: Path): Boolean {
        val parent = Files.createDirectories(target.toAbsolutePath().parent)
        val temp = Files.createTempFile(parent, "gsm-migrate-", ".tmp")
        try {
            val modified = Files.getLastModifiedTime(legacy)
            Files.newInputStream(legacy).use { input ->
                Files.newOutputStream(temp).use { output -> input.copyTo(output) }
            }
            if (Files.mismatch(legacy, temp) != -1L) throw IOException("migration copy differs from ${legacy.fileName}")
            Files.setLastModifiedTime(temp, modified)
            return JsonFiles.publishNewFile(temp, target)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun migrateDirectory(legacy: Path, target: Path) {
        val source = legacy.toAbsolutePath().normalize()
        val destination = target.toAbsolutePath().normalize()
        if (source == destination) return
        val attributes = try {
            Files.readAttributes(legacy, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return
        }
        if (!attributes.isDirectory) return
        require(!destination.startsWith(source)) { "migration target is inside ${legacy.fileName}" }
        Files.walkFileTree(legacy, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) migrateFile(file, target.resolve(legacy.relativize(file)))
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                if (error != null) throw error
                deleteEmptyDirectory(dir.toAbsolutePath().normalize())
                return FileVisitResult.CONTINUE
            }
        })
        pruneEmptyParents(source.parent)
    }

    private fun pruneEmptyParents(start: Path?) {
        var directory = start
        while (directory != null && deleteEmptyDirectory(directory)) directory = directory.parent
    }

    private fun deleteEmptyDirectory(directory: Path): Boolean {
        if (directory == absoluteRoot || !directory.startsWith(absoluteRoot) || !Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            return false
        }
        return try {
            Files.deleteIfExists(directory)
        } catch (_: DirectoryNotEmptyException) {
            false
        }
    }

    companion object {
        val default: GsmPaths by lazy { GsmPaths(FabricLoader.getInstance().configDir.resolve("gsm")) }
    }
}
