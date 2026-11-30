package dev.gsm.core.config

import dev.gsm.util.JsonFiles
import net.fabricmc.loader.api.FabricLoader
import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileSystemException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

class GsmPaths(val root: Path) {
    val configFile: Path = root.resolve("config.json")
    val exportFile: Path = root.resolve("config-export.json")
    val presetsDir: Path = root.resolve("presets")
    val userDir: Path = root.resolve("user")
    val localDir: Path = root.resolve("local")
    val stateDir: Path = root.resolve("state")
    val cacheDir: Path = root.resolve("cache")

    val shortcutsFile: Path = userDir.resolve("shortcuts.json")
    val inventoryButtonsFile: Path = userDir.resolve("inventory-buttons.json")
    val itemFavouritesFile: Path = userDir.resolve("item-favourites.json")
    val waypointGroupsFile: Path = userDir.resolve("waypoint-groups.json")
    val dungeonWaypointsFile: Path = userDir.resolve("dungeon-waypoints.json")
    val secretRoutesFile: Path = userDir.resolve("secret-routes.json")

    val localConfigFile: Path = localDir.resolve("local.json")
    val uiLayoutFile: Path = localDir.resolve("ui-layout.json")

    val backupsDir: Path = stateDir.resolve("backups")
    val lockedSlotsFile: Path = stateDir.resolve("locked-slots.json")
    val slotBindingsFile: Path = stateDir.resolve("slot-bindings.json")
    val protectedItemsFile: Path = stateDir.resolve("protected-items.json")
    val craftHelperFile: Path = stateDir.resolve("craft-helper.json")
    val remindersFile: Path = stateDir.resolve("reminders.json")
    val searchHistoryFile: Path = stateDir.resolve("search-history.json")
    val launcherFile: Path = stateDir.resolve("launcher.json")
    val pricePaidFile: Path = stateDir.resolve("price-paid.json")
    val scoreboardMaxwellFile: Path = stateDir.resolve("scoreboard-maxwell.json")
    val petWheelDir: Path = stateDir.resolve("pet-wheel")
    val storageDir: Path = stateDir.resolve("storage")
    val sacksDir: Path = stateDir.resolve("sacks")
    val terminalPbsFile: Path = stateDir.resolve("terminal-pbs.json")
    val puzzlePbsFile: Path = stateDir.resolve("puzzle-pbs.json")
    val termSimPbsFile: Path = stateDir.resolve("termsim-pbs.json")
    val slayerProfitFile: Path = stateDir.resolve("slayer-profit.json")
    val slayerTimesFile: Path = stateDir.resolve("slayer-times.json")
    val slayerCarriesFile: Path = stateDir.resolve("slayer-carries.json")
    val gardenFile: Path = stateDir.resolve("garden.json")
    val miningProfilesFile: Path = stateDir.resolve("mining-profiles.json")
    val mineshaftDir: Path = stateDir.resolve("mineshaft")
    val fishingDataFile: Path = stateDir.resolve("fishing-data.json")
    val trophyFishFile: Path = stateDir.resolve("trophy-fish.json")
    val shardProgressFile: Path = stateDir.resolve("shard-progress.json")
    val honeycombsFile: Path = stateDir.resolve("honeycombs.json")
    val trapperTrackerFile: Path = stateDir.resolve("trapper-tracker.json")
    val riftProgressFile: Path = stateDir.resolve("rift-progress.json")
    val riftRemindersFile: Path = stateDir.resolve("rift-reminders.json")
    val dragonsFile: Path = stateDir.resolve("dragons.json")
    val zealotsFile: Path = stateDir.resolve("zealots.json")
    val fairySoulsDir: Path = stateDir.resolve("fairy-souls")
    val enigmaSoulsDir: Path = stateDir.resolve("enigma-souls")
    val spidersDenRelicsFile: Path = stateDir.resolve("spiders-den-relics.json")
    val treasureHunterFile: Path = stateDir.resolve("treasure-hunter.json")
    val crimsonDailiesDir: Path = stateDir.resolve("crimson-dailies")
    val cakesFile: Path = stateDir.resolve("cakes.json")
    val hoppitySummaryFile: Path = stateDir.resolve("hoppity-summary.json")
    val auctionsFile: Path = stateDir.resolve("auctions.json")
    val bazaarOrdersFile: Path = stateDir.resolve("bazaar_orders.json")
    val accessoriesFile: Path = stateDir.resolve("accessories.json")
    val bingoCardFile: Path = stateDir.resolve("bingo-card.json")

    val beforeImportFile: Path = backupsDir.resolve("before-import.json")

    val repoDir: Path = cacheDir.resolve("repo")
    val binHistoryFile: Path = cacheDir.resolve("bin-history.bin")

    fun legacyPath(relative: String): Path = root.resolve(relative)

    fun resolveFile(target: Path, legacy: Path = legacyPath(target.fileName.toString())): Path {
        migrateFile(legacy, target)
        return target
    }

    fun resolveDir(target: Path, legacy: Path = legacyPath(target.fileName.toString())): Path {
        migrateDirectory(legacy, target)
        return target
    }

    @Synchronized
    fun migrateFile(legacy: Path, target: Path) {
        if (legacy.toAbsolutePath().normalize() == target.toAbsolutePath().normalize() || Files.notExists(legacy)) return
        try {
            if (!Files.isRegularFile(legacy)) throw FileSystemException(legacy.toString(), null, "expected a legacy file")
            if (Files.exists(target, NOFOLLOW_LINKS) || !copyLegacy(legacy, target)) {
                if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) {
                    throw FileSystemException(target.toString(), null, "expected a migration target file")
                }
                if (legacy.fileName == target.fileName &&
                    Files.isSameFile(legacy.toAbsolutePath().parent, target.toAbsolutePath().parent)
                ) return
                if (Files.mismatch(legacy, target) != -1L) backupLegacy(legacy)
            }
            Files.deleteIfExists(legacy)
        } catch (error: NoSuchFileException) {
            if (!Files.notExists(legacy, NOFOLLOW_LINKS)) throw error
        }
    }

    private fun copyLegacy(legacy: Path, target: Path): Boolean {
        val parent = target.toAbsolutePath().parent
        Files.createDirectories(parent)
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
            deleteBestEffort(temp)
        }
    }

    private fun backupLegacy(legacy: Path) {
        val backups = Files.createDirectories(backupsDir.resolve("legacy"))
        val directory = Files.createTempDirectory(backups, "conflict-")
        val absoluteRoot = root.toAbsolutePath().normalize()
        val absoluteLegacy = legacy.toAbsolutePath().normalize()
        val name = if (absoluteLegacy.startsWith(absoluteRoot)) absoluteRoot.relativize(absoluteLegacy) else legacy.fileName
        val backup = directory.resolve(name.toString())
        try {
            if (!copyLegacy(legacy, backup)) throw IOException("couldnt back up legacy ${legacy.fileName}")
        } catch (error: Exception) {
            deleteBestEffort(directory)
            throw error
        }
    }

    @Synchronized
    fun migrateDirectory(legacyDir: Path, targetDir: Path) {
        val legacyRoot = legacyDir.toAbsolutePath().normalize()
        val targetRoot = targetDir.toAbsolutePath().normalize()
        if (legacyRoot == targetRoot) return
        require(!targetRoot.startsWith(legacyRoot)) { "migration target is inside ${legacyDir.fileName}" }
        val attributes = try {
            Files.readAttributes(legacyDir, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return
        }
        if (!attributes.isDirectory) return
        Files.walkFileTree(legacyDir, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) migrateFile(file, targetDir.resolve(legacyDir.relativize(file)))
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                if (error != null) throw error
                try {
                    Files.deleteIfExists(dir)
                } catch (_: DirectoryNotEmptyException) {
                }
                return FileVisitResult.CONTINUE
            }
        })
    }

    companion object {
        val default: GsmPaths by lazy { GsmPaths(FabricLoader.getInstance().configDir.resolve("gsm")) }

        private fun deleteBestEffort(path: Path) {
            try {
                Files.deleteIfExists(path)
            } catch (_: IOException) {
            } catch (_: SecurityException) {
            }
        }
    }
}
