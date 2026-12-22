package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.features.settings.ConfigShare
import dev.gsm.features.settings.ConfigTransfer
import dev.gsm.features.settings.PortableSetup
import dev.gsm.features.general.configimport.ConfigImportGuide
import dev.gsm.features.general.configimport.ConfigImportLogic
import dev.gsm.features.general.configimport.ConfigImportScanner
import dev.gsm.features.general.configimport.ConvertOptions
import dev.gsm.features.general.configimport.FilteredImport
import dev.gsm.features.general.configimport.ImportApplySummary
import dev.gsm.features.general.configimport.ImportPart
import dev.gsm.features.general.configimport.ImportScanSnapshot
import dev.gsm.features.general.configimport.ImportScope
import dev.gsm.features.general.configimport.ImportScreenSize
import dev.gsm.features.general.configimport.ImportSelection
import dev.gsm.features.general.configimport.ModPreview
import dev.gsm.features.general.configimport.ScanOutcome
import dev.gsm.features.general.configimport.ScannedFile
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTheme
import kotlinx.serialization.json.JsonObject
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

internal data class ConfigImportLayout(
    val header: UiRect,
    val leftPane: UiRect,
    val rightPane: UiRect,
)

internal fun configImportLayout(frame: UiRect): ConfigImportLayout {
    val header = frame.copy(h = IMPORT_HEADER_HEIGHT)
    val body = UiRect(frame.x, header.bottom, frame.w, (frame.h - IMPORT_HEADER_HEIGHT).coerceAtLeast(0f))
    val leftWidth = (body.w * LEFT_PANE_SHARE).coerceIn(minOf(MIN_LEFT_PANE, body.w * 0.55f), MAX_LEFT_PANE)
    val leftPane = UiRect(body.x, body.y, leftWidth, body.h)
    val rightPane = UiRect(leftPane.right, body.y, (body.right - leftPane.right).coerceAtLeast(0f), body.h)
    return ConfigImportLayout(header, leftPane, rightPane)
}

internal fun formatModCounts(mod: ModPreview): String {
    if (mod.failureReason != null) return "failed to convert: ${mod.failureReason}"
    val parts = mutableListOf<String>()
    if (mod.featureCount > 0) parts += "${mod.featureCount} ${if (mod.featureCount == 1) "feature" else "features"}"
    if (mod.settingCount > 0) parts += "${mod.settingCount} ${if (mod.settingCount == 1) "setting" else "settings"}"
    if (mod.hudCount > 0) parts += "${mod.hudCount} ${if (mod.hudCount == 1) "hud position" else "hud positions"}"
    if (mod.shortcutCount > 0) parts += "${mod.shortcutCount} ${if (mod.shortcutCount == 1) "shortcut" else "shortcuts"}"
    if (mod.hotkeyCount > 0) parts += "${mod.hotkeyCount} ${if (mod.hotkeyCount == 1) "hotkey" else "hotkeys"}"
    if (mod.buttonCount > 0) parts += "${mod.buttonCount} ${if (mod.buttonCount == 1) "button" else "buttons"}"
    if (mod.waypointGroupCount > 0) parts += "${mod.waypointGroupCount} ${if (mod.waypointGroupCount == 1) "waypoint group" else "waypoint groups"}"
    return if (parts.isEmpty()) "no settings to carry over" else parts.joinToString(", ")
}

internal fun formatModProblems(mod: ModPreview): List<String> = buildList {
    for (problem in mod.problems) {
        add("${problem.from}: ${problem.reason}")
    }
    for (dropped in mod.droppedSetups) {
        if (dropped.dropped > 0) {
            add("${dropped.dropped} ${setupNoun(dropped.section, dropped.dropped)} could not be imported")
        }
    }
}

private fun setupNoun(section: PortableSetup, count: Int): String = when (section) {
    PortableSetup.SHORTCUTS -> if (count == 1) "shortcut" else "shortcuts"
    PortableSetup.HOTKEYS -> if (count == 1) "hotkey" else "hotkeys"
    PortableSetup.INVENTORY_BUTTONS -> if (count == 1) "button" else "buttons"
    PortableSetup.WAYPOINT_GROUPS -> if (count == 1) "waypoint group" else "waypoint groups"
    else -> if (count == 1) "entry" else "entries"
}

internal fun formatScanWarnings(snapshot: ImportScanSnapshot): List<String> = buildList {
    addAll(snapshot.errors)
    if (snapshot.skippedLarge > 0) {
        add("skipped ${snapshot.skippedLarge} ${if (snapshot.skippedLarge == 1) "file" else "files"} over ${ConfigImportScanner.MAX_FILE_BYTES / (1024 * 1024)} MB")
    }
    if (snapshot.skippedLimit) {
        add("scan limit reached, some files were skipped")
    }
    val shownRefusals = snapshot.refusedFiles.take(MAX_SHOWN_REFUSALS)
    for (refused in shownRefusals) {
        add("${refused.path}: ${refused.refused ?: "not recognised"}")
    }
    val extraRefusals = snapshot.refusedFiles.size - shownRefusals.size
    if (extraRefusals > 0) {
        add("and $extraRefusals more skipped ${if (extraRefusals == 1) "file" else "files"}")
    }
}

internal fun formatFilesSummary(files: List<String>): String = when (files.size) {
    0 -> ""
    1 -> files.first()
    2 -> "${files[0]}, ${files[1]}"
    else -> "${files.size} files (${files.first()} and ${files.size - 1} more)"
}

internal fun formatClashSummary(summary: ImportApplySummary): String? {
    val kept = mutableListOf<String>()
    if (summary.shortcutsSkipped > 0) kept += "${summary.shortcutsSkipped} ${if (summary.shortcutsSkipped == 1) "shortcut" else "shortcuts"}"
    if (summary.hotkeysSkipped > 0) kept += "${summary.hotkeysSkipped} ${if (summary.hotkeysSkipped == 1) "hotkey" else "hotkeys"}"
    if (summary.buttonsSkipped > 0) kept += "${summary.buttonsSkipped} ${if (summary.buttonsSkipped == 1) "button" else "buttons"}"
    if (summary.waypointGroupsSkipped > 0) kept += "${summary.waypointGroupsSkipped} ${if (summary.waypointGroupsSkipped == 1) "waypoint group" else "waypoint groups"}"
    return if (kept.isEmpty()) null else "kept your existing ${kept.joinToString(", ")} on clash"
}

internal fun formatModSwitches(mod: ModPreview): String? {
    if (mod.failureReason != null || (mod.turnOffCount == 0 && mod.stayOnCount == 0)) return null
    val turnOff = if (mod.turnOffCount > 0) {
        "${mod.turnOffCount} ${if (mod.turnOffCount == 1) "switch turns" else "switches turn"} off"
    } else {
        "0 turn off"
    }
    val stayOn = when (mod.stayOnCount) {
        0 -> "0 stay on"
        1 -> "1 stays on (no gsm match)"
        else -> "${mod.stayOnCount} stay on (no gsm match)"
    }
    return "$turnOff, $stayOn"
}

internal fun formatScheduledSwitches(summary: ImportApplySummary): String? {
    if (summary.scheduledOldModSwitches <= 0) return null
    val word = if (summary.scheduledOldModSwitches == 1) "switch" else "switches"
    return "${summary.scheduledOldModSwitches} $word will turn off at next game start"
}

internal fun partCount(filtered: FilteredImport, part: ImportPart): Int = when (part) {
    ImportPart.SETTINGS -> filtered.featureCount + filtered.settingCount
    ImportPart.HUD -> filtered.hudCount
    ImportPart.SHORTCUTS -> filtered.shortcutCount
    ImportPart.HOTKEYS -> filtered.hotkeyCount
    ImportPart.INVENTORY_BUTTONS -> filtered.buttonCount
    ImportPart.WAYPOINTS -> filtered.waypointGroupCount
}

private const val IMPORT_HEADER_HEIGHT = 50f
private const val LEFT_PANE_SHARE = 0.60f
private const val MIN_LEFT_PANE = 320f
private const val MAX_LEFT_PANE = 600f
private const val MAX_SHOWN_REFUSALS = 6

internal class ConfigImportScreen(
    parent: Screen?,
    private val configDir: Path = FabricLoader.getInstance().configDir,
) : GsmSkijaScreen("Import Config", parent) {
    private data class Hit(val bounds: UiRect, val onClick: () -> Unit)

    private val importSession = Any()
    private val leftScroll = UiScroll()
    private val rightScroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val leftHits = mutableListOf<Hit>()
    private val rightHits = mutableListOf<Hit>()

    private val selectedMods = linkedSetOf<SourceId>()
    private val selectedParts = ImportPart.entries.toMutableSet()
    private val expandedProblems = hashSetOf<SourceId>()
    private val expandedUnmapped = hashSetOf<SourceId>()
    private var showMissingMods = true
    private var turnOffOldMods = false

    private var baseScanEpoch = 0
    private var analysisGeneration = 0
    private var pendingTasks = 0
    private var scanning = true
    private var baseOutcome: ScanOutcome? = null
    private var droppedFiles: List<ScannedFile> = emptyList()
    private var droppedSkippedLarge = 0
    private var droppedSkippedLimit = false
    private var droppedErrors: List<String> = emptyList()

    private var snapshot: ImportScanSnapshot? = null
    private var cachedSelection: ImportSelection? = null
    private var cachedFiltered: FilteredImport? = null
    private var lastAppliedSnapshot: ImportScanSnapshot? = null
    private var lastAppliedSelection: ImportSelection? = null
    private var applySummary: ImportApplySummary? = null
    private var scanError: String? = null
    private var errorMessage: String? = null
    private var dropNotice: String? = null
    private var tooltip: String? = null

    private var closeBox = UiRect(0f, 0f, 0f, 0f)
    private var leftViewport = closeBox
    private var rightViewport = closeBox

    init {
        startConfigDirScan()
    }

    override fun uiScale() = framedMenuScale()

    private fun currentConvertOptions(): ConvertOptions {
        val window = Minecraft.getInstance().window
        val scale = window.guiScale.coerceAtLeast(1).toDouble()
        val width = window.guiScaledWidth.coerceAtLeast(1).toDouble()
        val height = window.guiScaledHeight.coerceAtLeast(1).toDouble()
        return ConvertOptions(ImportScreenSize(width, height), scale, ImportScope.ENABLED_ONLY)
    }

    private fun startConfigDirScan() {
        val epoch = ++baseScanEpoch
        val gen = ++analysisGeneration
        pendingTasks = 1
        scanning = true
        baseOutcome = null
        droppedFiles = emptyList()
        droppedSkippedLarge = 0
        droppedSkippedLimit = false
        droppedErrors = emptyList()
        applySummary = null
        lastAppliedSnapshot = null
        lastAppliedSelection = null
        scanError = null
        errorMessage = null
        dropNotice = null
        val dir = configDir
        val options = currentConvertOptions()
        val registry = GsmMod.features
        CompletableFuture.supplyAsync {
            val outcome = ConfigImportScanner.scanConfigDirectory(dir)
            val analyzed = ConfigImportLogic.analyze(
                files = outcome.files,
                registry = registry,
                options = options,
                skippedLarge = outcome.skippedLarge,
                skippedLimit = outcome.skippedLimit,
                errors = outcome.errors,
            )
            outcome to analyzed
        }.whenComplete { pair, error ->
            Minecraft.getInstance().execute {
                if (baseScanEpoch != epoch) return@execute
                pendingTasks = (pendingTasks - 1).coerceAtLeast(0)
                if (error != null || pair == null) {
                    logger.warn("Config import scan failed", error)
                    scanError = "couldnt scan the config folder"
                    scanning = pendingTasks > 0
                    return@execute
                }
                val (outcome, analyzed) = pair
                baseOutcome = outcome
                val hasDrops = droppedFiles.isNotEmpty() || droppedErrors.isNotEmpty() || droppedSkippedLarge > 0 || droppedSkippedLimit
                if (!hasDrops && analysisGeneration == gen) {
                    applySnapshot(analyzed, selectAll = true, previousFound = emptySet())
                    scanning = pendingTasks > 0
                } else {
                    reanalyzeCombined(epoch, selectAll = snapshot == null, droppedCountForNotice = null)
                }
            }
        }
    }

    override fun onFilesDrop(files: List<Path>) {
        if (files.isEmpty()) return
        val epoch = baseScanEpoch
        val pathsCopy = files.toList()
        pendingTasks++
        scanning = true
        applySummary = null
        errorMessage = null
        CompletableFuture.supplyAsync {
            ConfigImportScanner.scanDroppedPaths(pathsCopy)
        }.whenComplete { dropped, error ->
            Minecraft.getInstance().execute {
                if (baseScanEpoch != epoch) return@execute
                pendingTasks = (pendingTasks - 1).coerceAtLeast(0)
                if (error != null || dropped == null) {
                    logger.warn("Dropped config scan failed", error)
                    errorMessage = "couldnt read dropped files"
                    scanning = pendingTasks > 0
                    return@execute
                }
                droppedFiles = droppedFiles + dropped.files
                droppedSkippedLarge += dropped.skippedLarge
                droppedSkippedLimit = droppedSkippedLimit || dropped.skippedLimit
                droppedErrors = droppedErrors + dropped.errors
                reanalyzeCombined(epoch, selectAll = snapshot == null, droppedCountForNotice = dropped.files.size)
            }
        }
    }

    private fun reanalyzeCombined(epoch: Int, selectAll: Boolean, droppedCountForNotice: Int?) {
        val gen = ++analysisGeneration
        val combinedFiles = (baseOutcome?.files.orEmpty() + droppedFiles).toList()
        val totalSkippedLarge = (baseOutcome?.skippedLarge ?: 0) + droppedSkippedLarge
        val totalSkippedLimit = (baseOutcome?.skippedLimit == true) || droppedSkippedLimit
        val totalErrors = (baseOutcome?.errors.orEmpty() + droppedErrors).toList()
        val options = currentConvertOptions()
        val registry = GsmMod.features
        pendingTasks++
        scanning = true
        CompletableFuture.supplyAsync {
            ConfigImportLogic.analyze(
                files = combinedFiles,
                registry = registry,
                options = options,
                skippedLarge = totalSkippedLarge,
                skippedLimit = totalSkippedLimit,
                errors = totalErrors,
            )
        }.whenComplete { result, error ->
            Minecraft.getInstance().execute {
                if (baseScanEpoch != epoch) return@execute
                pendingTasks = (pendingTasks - 1).coerceAtLeast(0)
                scanning = pendingTasks > 0
                if (analysisGeneration != gen) return@execute
                if (error != null || result == null) {
                    logger.warn("Config import analysis failed", error)
                    if (snapshot == null) scanError = "couldnt read config files" else errorMessage = "couldnt read config files"
                    return@execute
                }
                val previousFound = snapshot?.foundMods?.filter { it.failureReason == null }?.mapTo(HashSet()) { it.id }.orEmpty()
                applySnapshot(result, selectAll = selectAll, previousFound = previousFound)
                if (droppedCountForNotice != null) {
                    val newMods = result.foundMods.count { it.failureReason == null && it.id !in previousFound }
                    dropNotice = when {
                        droppedCountForNotice == 0 -> "no json or zip config files found in drop"
                        newMods > 0 -> "added $droppedCountForNotice ${if (droppedCountForNotice == 1) "file" else "files"}, found $newMods new ${if (newMods == 1) "mod" else "mods"}"
                        result.refusedFiles.isNotEmpty() -> "read $droppedCountForNotice ${if (droppedCountForNotice == 1) "file" else "files"}, ${result.refusedFiles.size} not recognised"
                        else -> "added $droppedCountForNotice ${if (droppedCountForNotice == 1) "file" else "files"}"
                    }
                }
            }
        }
    }

    private fun applySnapshot(result: ImportScanSnapshot, selectAll: Boolean, previousFound: Set<SourceId>) {
        snapshot = result
        scanError = null
        val selectableIds = result.foundMods.filter { it.failureReason == null }.map { it.id }
        if (selectAll) {
            selectedMods.clear()
            selectedMods.addAll(selectableIds)
        } else {
            selectedMods.retainAll(selectableIds.toSet())
            for (id in selectableIds) {
                if (id !in previousFound) selectedMods.add(id)
            }
        }
        invalidatePreview()
    }

    private fun invalidatePreview() {
        cachedSelection = null
        cachedFiltered = null
    }

    private fun currentSelection(): ImportSelection = ImportSelection(
        mods = selectedMods.toSet(),
        parts = selectedParts.toSet(),
        turnOffOldMods = turnOffOldMods && ImportPart.SETTINGS in selectedParts,
    )

    private fun isAlreadyApplied(current: ImportScanSnapshot?, selection: ImportSelection): Boolean =
        current != null && lastAppliedSnapshot === current && lastAppliedSelection == selection

    private fun currentPreview(): FilteredImport {
        val current = snapshot ?: return FilteredImport(ConfigShare(JsonObject(emptyMap())), 0, 0, 0, 0, 0, 0, 0, 0, emptyList())
        val selection = ImportSelection(selectedMods.toSet(), selectedParts.toSet())
        if (cachedSelection == selection && cachedFiltered != null) return cachedFiltered!!
        val filtered = ConfigImportLogic.prepare(current.inputs, selection, GsmMod.features, currentConvertOptions(), current.switchPlans)
        cachedSelection = selection
        cachedFiltered = filtered
        return filtered
    }

    private fun confirmImport() {
        val current = snapshot ?: return
        val selection = currentSelection()
        if (isAlreadyApplied(current, selection)) return
        errorMessage = null
        try {
            val summary = ConfigTransfer.applyModImport(
                inputs = current.inputs,
                selection = selection,
                options = currentConvertOptions(),
                undoSession = importSession,
                switchPlans = current.switchPlans,
            )
            applySummary = summary
            lastAppliedSnapshot = current
            lastAppliedSelection = selection
        } catch (error: IllegalArgumentException) {
            errorMessage = error.message ?: "couldnt apply imported config"
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Config import apply failed", error)
            errorMessage = "couldnt save imported config"
        }
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        val screen = UiRect(0f, 0f, uiWidth, uiHeight)
        val frame = MenuCards.frame(screen)
        val layout = configImportLayout(frame)

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.clipped(frame.inset(draw.hairline), UiTheme.frameRadius - draw.hairline) {
            draw.fill(layout.rightPane, UiTheme.frame)
        }
        draw.divider(frame.x, frame.right, layout.header.bottom)
        draw.rule(layout.rightPane.x, layout.rightPane.y, layout.rightPane.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        leftHits.clear()
        rightHits.clear()
        tooltip = null

        drawHeader(draw, layout.header)
        draw.clipped(layout.leftPane) { drawLeftPane(draw, layout.leftPane, seconds) }
        draw.clipped(layout.rightPane) { drawRightPane(draw, layout.rightPane, seconds) }
        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect) {
        val left = header.x + PAD
        closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        MenuCards.title(
            draw = draw,
            label = "Import Config",
            summary = "reads other mod configs locally, edits them only if opted in",
            left = left,
            cy = header.cy,
            right = closeBox.x - 10f,
        )
    }

    private fun drawLeftPane(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val right = pane.right - maxOf(PAD, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)

        val dropBar = UiRect(left, pane.y + TOP_PAD, width, DROP_BAR_HEIGHT)
        draw.outlined(dropBar, UiTheme.frame, UiTheme.divider, UiTheme.cardRadius)
        val rescanW = 68f
        val rescanBox = UiRect(dropBar.right - 8f - rescanW, dropBar.cy - 12f, rescanW, 24f)
        draw.button(rescanBox, "Rescan")
        pinnedHits += Hit(rescanBox) { if (!scanning) startConfigDirScan() }
        val dropTextWidth = (rescanBox.x - dropBar.x - 20f).coerceAtLeast(0f)
        draw.text(
            "drop config files, folders or zips here to add mods from another instance",
            dropBar.x + 10f,
            dropBar.cy,
            UiTheme.secondary,
            11.5f,
            dropTextWidth,
        )

        val listTop = dropBar.bottom + 10f
        leftViewport = UiRect(pane.x, listTop, pane.w, (pane.bottom - 10f - listTop).coerceAtLeast(0f))
        val current = snapshot
        val contentHeight = leftContentHeight(current) + 8f
        val origin = listTop - leftScroll.layout(leftViewport, contentHeight, seconds, trackInset = 4f)

        draw.clipped(leftViewport) {
            var y = origin
            if (current == null) {
                if (scanning) {
                    draw.text("scanning config folder", left + 4f, y + 14f, UiTheme.secondary, UiTheme.bodySize, width)
                } else {
                    val msg = scanError ?: errorMessage ?: "couldnt scan the config folder"
                    val box = UiRect(left, y, width, EMPTY_CARD_H)
                    draw.outlined(box, ERROR_TINT, UiTheme.error, UiTheme.cardRadius)
                    draw.text(msg, box.x + 12f, box.y + 18f, UiTheme.error, UiTheme.smallSize, box.w - 24f)
                    draw.text("click Rescan or drop config files onto this window", box.x + 12f, box.y + 35f, UiTheme.secondary, 11f, box.w - 24f)
                }
                return@clipped
            }
            val notice = dropNotice
            if (notice != null) {
                val box = UiRect(left, y, width, NOTICE_HEIGHT)
                draw.outlined(box, UiTheme.raised, UiTheme.accent(0x66), UiTheme.controlRadius)
                draw.text(notice, box.x + 10f, box.cy, UiTheme.secondary, 11.5f, box.w - 20f)
                y += NOTICE_HEIGHT + CARD_GAP
            }
            val warnings = formatScanWarnings(current)
            if (warnings.isNotEmpty()) {
                val boxH = WARNING_PAD_Y * 2f + warnings.size * WARNING_LINE_H
                val box = UiRect(left, y, width, boxH)
                draw.outlined(box, ERROR_TINT, UiTheme.error, UiTheme.controlRadius)
                var wy = box.y + WARNING_PAD_Y + WARNING_LINE_H / 2f
                for (line in warnings) {
                    val lineBox = UiRect(box.x + 10f, wy - WARNING_LINE_H / 2f, box.w - 20f, WARNING_LINE_H)
                    draw.text(line, lineBox.x, wy, UiTheme.error, 11f, lineBox.w)
                    if (draw.hovered(lineBox)) tooltip = line
                    wy += WARNING_LINE_H
                }
                y += boxH + CARD_GAP
            }

            draw.text("Found Mods", left + 2f, y + SECTION_HEAD_H / 2f, UiTheme.secondary, UiTheme.smallSize, width - 80f, strong = true)
            val statusText = if (scanning) "scanning" else "${current.foundMods.size} found"
            draw.textRight(statusText, left + width - 2f, y + SECTION_HEAD_H / 2f, UiTheme.muted, 11f, mono = true)
            y += SECTION_HEAD_H + 6f

            if (current.foundMods.isEmpty()) {
                val emptyBox = UiRect(left, y, width, EMPTY_CARD_H)
                draw.outlined(emptyBox, UiTheme.frame, UiTheme.divider, UiTheme.cardRadius)
                draw.text("no supported mod configs found in this instance", emptyBox.x + 12f, emptyBox.y + 18f, UiTheme.secondary, UiTheme.smallSize, emptyBox.w - 24f)
                draw.text("drop files or folders from another instance onto this window", emptyBox.x + 12f, emptyBox.y + 35f, UiTheme.muted, 11f, emptyBox.w - 24f)
                y += EMPTY_CARD_H + SECTION_GAP
            } else {
                for (mod in current.foundMods) {
                    val h = foundModCardHeight(mod)
                    val card = UiRect(left, y, width, h)
                    if (leftViewport.intersects(card)) drawFoundModCard(draw, mod, card)
                    y += h + CARD_GAP
                }
                y += SECTION_GAP - CARD_GAP
            }

            if (current.missingMods.isNotEmpty()) {
                val headBox = UiRect(left, y, width, SECTION_HEAD_H)
                if (leftViewport.intersects(headBox)) {
                    draw.rowHover(headBox)
                    draw.chevron(headBox.x + 8f, headBox.cy, if (showMissingMods) Direction.DOWN else Direction.RIGHT, UiTheme.muted)
                    draw.text("Not Found", headBox.x + 20f, headBox.cy, UiTheme.secondary, UiTheme.smallSize, width - 100f, strong = true)
                    val missingCount = current.missingMods.size
                    draw.textRight("$missingCount ${if (missingCount == 1) "mod" else "mods"}", headBox.right - 4f, headBox.cy, UiTheme.muted, 11f, mono = true)
                    leftHit(headBox) { showMissingMods = !showMissingMods }
                }
                y += SECTION_HEAD_H + 6f
                if (showMissingMods) {
                    for (id in current.missingMods) {
                        val h = missingModCardHeight(id)
                        val card = UiRect(left, y, width, h)
                        if (leftViewport.intersects(card)) drawMissingModCard(draw, id, card)
                        y += h + CARD_GAP
                    }
                }
            }
        }
        leftScroll.draw(draw)
    }

    private fun drawFoundModCard(draw: UiDraw, mod: ModPreview, card: UiRect) {
        val failed = mod.failureReason != null
        val checked = !failed && mod.id in selectedMods
        val outline = when {
            failed -> UiTheme.error
            checked -> UiTheme.accent(0x88)
            else -> UiTheme.divider
        }
        val fill = if (failed) ERROR_TINT else UiTheme.raised
        draw.outlined(card, fill, outline, UiTheme.cardRadius)

        val switchesText = formatModSwitches(mod)
        val mainHeight = if (switchesText != null) FOUND_MAIN_H + FOUND_SWITCH_LINE_H else FOUND_MAIN_H

        val textLeft: Float
        if (failed) {
            textLeft = card.x + 12f
        } else {
            val headRect = UiRect(card.x, card.y, card.w, mainHeight)
            val checkbox = UiRect(card.x + 12f, card.y + 13f, 14f, 14f)
            draw.checkbox(checkbox, checked)
            leftHit(headRect) {
                if (!selectedMods.add(mod.id)) selectedMods.remove(mod.id)
                applySummary = null
                invalidatePreview()
            }
            textLeft = checkbox.right + 10f
        }

        val textWidth = (card.right - 12f - textLeft).coerceAtLeast(0f)
        val title = if (mod.version != null) "${mod.label}  v${mod.version}" else mod.label
        val titleColor = when {
            failed -> UiTheme.error
            checked -> UiTheme.text
            else -> UiTheme.secondary
        }
        draw.text(title, textLeft, card.y + 20f, titleColor, UiTheme.bodySize, textWidth, strong = true)

        val filesText = formatFilesSummary(mod.files)
        draw.text(filesText, textLeft, card.y + 37f, UiTheme.muted, 10.5f, textWidth, mono = true)
        if (mod.files.size > 1 && draw.hovered(UiRect(textLeft, card.y + 29f, textWidth, 16f))) {
            tooltip = mod.files.joinToString(", ")
        }

        val countsText = formatModCounts(mod)
        draw.text(countsText, textLeft, card.y + 53f, if (failed) UiTheme.error else UiTheme.secondary, 11.5f, textWidth)
        if (failed && draw.hovered(UiRect(textLeft, card.y + 45f, textWidth, 16f))) {
            tooltip = countsText
        }

        if (switchesText != null) {
            draw.text(switchesText, textLeft, card.y + 69f, UiTheme.muted, 11f, textWidth)
        }

        var subY = card.y + mainHeight
        val problemLines = formatModProblems(mod)
        if (problemLines.isNotEmpty()) {
            val expanded = mod.id in expandedProblems
            val toggleRow = UiRect(card.x + 8f, subY, card.w - 16f, EXPAND_HEADER_H)
            draw.divider(card.x + 10f, card.right - 10f, toggleRow.y)
            draw.rowHover(toggleRow)
            draw.chevron(toggleRow.x + 8f, toggleRow.cy, if (expanded) Direction.DOWN else Direction.RIGHT, UiTheme.error)
            val label = "${problemLines.size} ${if (problemLines.size == 1) "value" else "values"} could not be used"
            draw.text(label, toggleRow.x + 20f, toggleRow.cy, UiTheme.error, 11f, toggleRow.w - 24f)
            leftHit(toggleRow) {
                if (!expandedProblems.add(mod.id)) expandedProblems.remove(mod.id)
            }
            subY = if (expanded) {
                var py = toggleRow.bottom + 3f
                val shown = problemLines.take(MAX_SHOWN_DETAILS)
                for (line in shown) {
                    val lineRect = UiRect(card.x + 28f, py, card.w - 40f, EXPAND_LINE_H)
                    draw.text(line, lineRect.x, py + EXPAND_LINE_H / 2f, UiTheme.secondary, 10.5f, lineRect.w)
                    if (draw.hovered(lineRect)) tooltip = line
                    py += EXPAND_LINE_H
                }
                val extra = problemLines.size - shown.size
                if (extra > 0) {
                    draw.text("and $extra more", card.x + 28f, py + EXPAND_LINE_H / 2f, UiTheme.muted, 10.5f, card.w - 40f)
                    py += EXPAND_LINE_H
                }
                py + 6f
            } else {
                toggleRow.bottom + 4f
            }
        }

        if (mod.unmappedPaths.isNotEmpty()) {
            val expanded = mod.id in expandedUnmapped
            val toggleRow = UiRect(card.x + 8f, subY, card.w - 16f, EXPAND_HEADER_H)
            draw.divider(card.x + 10f, card.right - 10f, toggleRow.y)
            draw.rowHover(toggleRow)
            draw.chevron(toggleRow.x + 8f, toggleRow.cy, if (expanded) Direction.DOWN else Direction.RIGHT, UiTheme.muted)
            val label = "${mod.unmappedPaths.size} ${if (mod.unmappedPaths.size == 1) "setting" else "settings"} with no gsm match"
            draw.text(label, toggleRow.x + 20f, toggleRow.cy, UiTheme.muted, 11f, toggleRow.w - 24f)
            leftHit(toggleRow) {
                if (!expandedUnmapped.add(mod.id)) expandedUnmapped.remove(mod.id)
            }
            if (expanded) {
                var py = toggleRow.bottom + 3f
                val shown = mod.unmappedPaths.take(MAX_SHOWN_DETAILS)
                for (path in shown) {
                    draw.text(path, card.x + 28f, py + EXPAND_LINE_H / 2f, UiTheme.muted, 10.5f, card.w - 40f, mono = true)
                    py += EXPAND_LINE_H
                }
                val extra = mod.unmappedPaths.size - shown.size
                if (extra > 0) {
                    draw.text("and $extra more", card.x + 28f, py + EXPAND_LINE_H / 2f, UiTheme.muted, 10.5f, card.w - 40f)
                }
            }
        }
    }

    private fun drawMissingModCard(draw: UiDraw, id: SourceId, card: UiRect) {
        val guide = ConfigImportGuide.guideFor(id)
        draw.outlined(card, UiTheme.frame, UiTheme.divider, UiTheme.cardRadius)
        val left = card.x + 12f
        val width = (card.w - 24f).coerceAtLeast(0f)
        draw.text(id.label, left, card.y + 16f, UiTheme.secondary, UiTheme.smallSize, width, strong = true)
        draw.textRight(guide.expectedLocation(), card.right - 12f, card.y + 16f, UiTheme.muted, 10.5f, mono = true)
        draw.text(guide.carriesSummary(), left, card.y + 33f, UiTheme.muted, 11f, width)
        if (guide.note != null) {
            draw.text(guide.note, left, card.y + 48f, UiTheme.muted, 10.5f, width)
        }
        val allLocations = guide.allLocations()
        if (allLocations.size > 1 && draw.hovered(card)) {
            tooltip = allLocations.joinToString(", ")
        }
    }

    private fun drawRightPane(draw: UiDraw, pane: UiRect, seconds: Float) {
        val pad = RIGHT_PAD
        val left = pane.x + pad
        val right = pane.right - maxOf(pad, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)

        val footerHeight = 52f
        val footerTop = pane.bottom - footerHeight
        rightViewport = UiRect(pane.x, pane.y, pane.w, (footerTop - pane.y).coerceAtLeast(0f))

        val preview = currentPreview()
        val selection = currentSelection()
        val settingsSelected = ImportPart.SETTINGS in selectedParts
        val plannedCount = preview.oldModSwitches?.totalSwitches() ?: 0
        val contentHeight = rightContentHeight(preview, plannedCount) + 12f
        val origin = pane.y + TOP_PAD - rightScroll.layout(rightViewport, contentHeight, seconds, trackInset = 4f)

        draw.clipped(rightViewport) {
            var y = origin
            draw.text("What to Import", left + 2f, y + SECTION_HEAD_H / 2f, UiTheme.secondary, UiTheme.smallSize, width, strong = true)
            y += SECTION_HEAD_H + 6f

            val partsCardH = ImportPart.entries.size * PART_ROW_H + 10f
            val partsCard = UiRect(left, y, width, partsCardH)
            draw.outlined(partsCard, UiTheme.panel, UiTheme.divider, UiTheme.cardRadius)
            var py = partsCard.y + 5f
            for (part in ImportPart.entries) {
                val row = UiRect(partsCard.x + 6f, py, partsCard.w - 12f, PART_ROW_H)
                val checked = part in selectedParts
                draw.rowHover(row)
                draw.checkbox(UiRect(row.x + 6f, row.cy - 7f, 14f, 14f), checked)
                draw.text(part.label, row.x + 28f, row.cy, if (checked) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, row.w - 72f)
                val count = partCount(preview, part)
                draw.textRight(count.toString(), row.right - 8f, row.cy, if (count > 0 && checked) UiTheme.secondary else UiTheme.muted, 11f, mono = true)
                rightHit(row) {
                    if (!selectedParts.add(part)) selectedParts.remove(part)
                    applySummary = null
                    invalidatePreview()
                }
                py += PART_ROW_H
            }
            y = partsCard.bottom + 8f

            val oldModActive = turnOffOldMods && settingsSelected
            val oldModCard = UiRect(left, y, width, OLD_MOD_CARD_H)
            draw.outlined(oldModCard, UiTheme.panel, if (oldModActive) UiTheme.accent(0x88) else UiTheme.divider, UiTheme.cardRadius)
            val oldModRow = UiRect(oldModCard.x + 6f, oldModCard.y + 5f, oldModCard.w - 12f, PART_ROW_H)
            if (settingsSelected) draw.rowHover(oldModCard)
            draw.checkbox(UiRect(oldModRow.x + 6f, oldModRow.cy - 7f, 14f, 14f), oldModActive)
            draw.text(
                "Turn Off in Old Mods",
                oldModRow.x + 28f,
                oldModRow.cy,
                if (oldModActive) UiTheme.text else if (settingsSelected) UiTheme.secondary else UiTheme.muted,
                UiTheme.smallSize,
                oldModRow.w - 72f,
            )
            draw.textRight(
                plannedCount.toString(),
                oldModRow.right - 8f,
                oldModRow.cy,
                if (plannedCount > 0 && oldModActive) UiTheme.secondary else UiTheme.muted,
                11f,
                mono = true,
            )
            val oldModNote = when {
                !settingsSelected -> "needs Settings selected"
                plannedCount > 0 -> "only what gsm took over, at next game start"
                else -> "no local switches to turn off"
            }
            draw.text(oldModNote, oldModRow.x + 28f, oldModCard.y + 34f, UiTheme.muted, 10.5f, oldModRow.w - 34f)
            if (settingsSelected) {
                rightHit(oldModCard) {
                    turnOffOldMods = !turnOffOldMods
                    applySummary = null
                }
            }
            y = oldModCard.bottom + 14f

            draw.text("Summary", left + 2f, y + SECTION_HEAD_H / 2f, UiTheme.secondary, UiTheme.smallSize, width, strong = true)
            y += SECTION_HEAD_H + 6f

            val summaryLines = buildSummaryLines(preview, plannedCount)
            val summaryBoxH = 14f + summaryLines.size * 16f
            val summaryBox = UiRect(left, y, width, summaryBoxH)
            draw.outlined(summaryBox, UiTheme.panel, UiTheme.divider, UiTheme.cardRadius)
            var sy = summaryBox.y + 15f
            for ((index, line) in summaryLines.withIndex()) {
                draw.text(line, summaryBox.x + 10f, sy, if (index == 0) UiTheme.text else UiTheme.secondary, 11.5f, summaryBox.w - 20f, strong = index == 0)
                sy += 16f
            }
            y = summaryBox.bottom + 14f

            val result = applySummary
            if (result == null) {
                draw.text("Before You Import", left + 2f, y + SECTION_HEAD_H / 2f, UiTheme.secondary, UiTheme.smallSize, width, strong = true)
                y += SECTION_HEAD_H + 6f
                for (line in EXPLANATION_LINES) {
                    draw.text(line, left + 4f, y + 7f, UiTheme.muted, 11f, width - 8f)
                    y += 16f
                }
            } else {
                val clash = formatClashSummary(result)
                val scheduled = formatScheduledSwitches(result)
                val lines = buildList {
                    addAll(result.summaryLines())
                    if (clash != null) add(clash)
                    if (scheduled != null) add(scheduled)
                    add("undo this session with /gsm config undo")
                }
                val boxH = 14f + lines.size * 16f
                val box = UiRect(left, y, width, boxH)
                draw.outlined(box, UiTheme.accent(0x22), UiTheme.accent, UiTheme.cardRadius)
                var ry = box.y + 15f
                for ((i, line) in lines.withIndex()) {
                    draw.text(line, box.x + 10f, ry, if (i == 0) UiTheme.text else UiTheme.secondary, 11.5f, box.w - 20f, strong = i == 0)
                    ry += 16f
                }
                y = box.bottom
            }

            val err = errorMessage
            if (err != null) {
                y += 10f
                val box = UiRect(left, y, width, 34f)
                draw.outlined(box, ERROR_TINT, UiTheme.error, UiTheme.cardRadius)
                draw.text(err, box.x + 10f, box.cy, UiTheme.error, 11.5f, box.w - 20f)
            }
        }
        rightScroll.draw(draw)

        draw.divider(pane.x, pane.right, footerTop)
        val alreadyApplied = isAlreadyApplied(snapshot, selection)
        val canImport = !scanning && !preview.isEmpty && !alreadyApplied
        val buttonBox = UiRect(left, footerTop + 10f, width, 32f)
        if (canImport) {
            draw.primaryButton(buttonBox, "Import Selected")
            pinnedHits += Hit(buttonBox) { confirmImport() }
        } else {
            draw.outlined(buttonBox, UiTheme.raised, UiTheme.divider, UiTheme.controlRadius)
            val label = when {
                scanning -> "Scanning"
                alreadyApplied -> "Imported"
                else -> "Nothing Selected"
            }
            draw.centered(label, buttonBox, UiTheme.muted, UiTheme.bodySize, strong = true)
        }
    }

    private fun buildSummaryLines(preview: FilteredImport, plannedCount: Int): List<String> {
        val modCount = selectedMods.size
        if (modCount == 0 || preview.isEmpty) return listOf("pick at least one mod and part to import")
        val lines = mutableListOf("$modCount ${if (modCount == 1) "mod" else "mods"} selected")
        val cfg = mutableListOf<String>()
        if (preview.featureCount > 0) cfg += "${preview.featureCount} ${if (preview.featureCount == 1) "feature" else "features"}"
        if (preview.settingCount > 0) cfg += "${preview.settingCount} ${if (preview.settingCount == 1) "setting" else "settings"}"
        if (preview.hudCount > 0) cfg += "${preview.hudCount} ${if (preview.hudCount == 1) "hud position" else "hud positions"}"
        if (cfg.isNotEmpty()) lines += cfg.joinToString(", ")
        val setups = mutableListOf<String>()
        if (preview.shortcutCount > 0) setups += "${preview.shortcutCount} ${if (preview.shortcutCount == 1) "shortcut" else "shortcuts"}"
        if (preview.hotkeyCount > 0) setups += "${preview.hotkeyCount} ${if (preview.hotkeyCount == 1) "hotkey" else "hotkeys"}"
        if (preview.buttonCount > 0) setups += "${preview.buttonCount} ${if (preview.buttonCount == 1) "button" else "buttons"}"
        if (preview.waypointGroupCount > 0) setups += "${preview.waypointGroupCount} ${if (preview.waypointGroupCount == 1) "waypoint group" else "waypoint groups"}"
        if (setups.isNotEmpty()) lines += setups.joinToString(", ")
        if (turnOffOldMods && ImportPart.SETTINGS in selectedParts && plannedCount > 0) {
            lines += "$plannedCount old mod ${if (plannedCount == 1) "switch" else "switches"} will turn off next start"
        }
        if (preview.problems.isNotEmpty()) lines += "${preview.problems.size} ${if (preview.problems.size == 1) "value" else "values"} could not be used"
        if (preview.unmappedCount > 0) lines += "${preview.unmappedCount} with no gsm match"
        return lines
    }

    private fun leftContentHeight(current: ImportScanSnapshot?): Float {
        if (current == null) return if (scanning) 32f else EMPTY_CARD_H + CARD_GAP
        var h = 0f
        if (dropNotice != null) h += NOTICE_HEIGHT + CARD_GAP
        val warnings = formatScanWarnings(current)
        if (warnings.isNotEmpty()) h += WARNING_PAD_Y * 2f + warnings.size * WARNING_LINE_H + CARD_GAP
        h += SECTION_HEAD_H + 6f
        h += if (current.foundMods.isEmpty()) {
            EMPTY_CARD_H + SECTION_GAP
        } else {
            current.foundMods.sumOf { (foundModCardHeight(it) + CARD_GAP).toDouble() }.toFloat() + SECTION_GAP - CARD_GAP
        }
        if (current.missingMods.isNotEmpty()) {
            h += SECTION_HEAD_H + 6f
            if (showMissingMods) {
                h += current.missingMods.sumOf { (missingModCardHeight(it) + CARD_GAP).toDouble() }.toFloat()
            }
        }
        return h
    }

    private fun expandableSectionHeight(itemCount: Int, expanded: Boolean): Float {
        if (itemCount == 0) return 0f
        if (!expanded) return EXPAND_HEADER_H + 4f
        val shown = minOf(itemCount, MAX_SHOWN_DETAILS)
        val extraRow = if (itemCount > MAX_SHOWN_DETAILS) 1 else 0
        return EXPAND_HEADER_H + 3f + (shown + extraRow) * EXPAND_LINE_H + 6f
    }

    private fun foundModCardHeight(mod: ModPreview): Float {
        var h = if (formatModSwitches(mod) != null) FOUND_MAIN_H + FOUND_SWITCH_LINE_H else FOUND_MAIN_H
        h += expandableSectionHeight(formatModProblems(mod).size, mod.id in expandedProblems)
        h += expandableSectionHeight(mod.unmappedPaths.size, mod.id in expandedUnmapped)
        return h
    }

    private fun missingModCardHeight(id: SourceId): Float =
        if (ConfigImportGuide.guideFor(id).note != null) MISSING_CARD_NOTE_H else MISSING_CARD_H

    private fun rightContentHeight(preview: FilteredImport, plannedCount: Int): Float {
        var h = SECTION_HEAD_H + 6f + ImportPart.entries.size * PART_ROW_H + 10f + 8f + OLD_MOD_CARD_H + 14f
        h += SECTION_HEAD_H + 6f + 14f + buildSummaryLines(preview, plannedCount).size * 16f + 14f
        val result = applySummary
        if (result == null) {
            h += SECTION_HEAD_H + 6f + EXPLANATION_LINES.size * 16f
        } else {
            val rows = result.summaryLines().size + 1 +
                (if (formatClashSummary(result) != null) 1 else 0) +
                (if (formatScheduledSwitches(result) != null) 1 else 0)
            h += 14f + rows * 16f
        }
        if (errorMessage != null) h += 10f + 34f
        return h
    }

    private fun leftHit(box: UiRect, onClick: () -> Unit) {
        if (leftViewport.intersects(box)) leftHits += Hit(box, onClick)
    }

    private fun rightHit(box: UiRect, onClick: () -> Unit) {
        if (rightViewport.intersects(box)) rightHits += Hit(box, onClick)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (closeBox.contains(x, y)) {
            onClose()
            return true
        }
        if (leftScroll.click(x, y) || rightScroll.click(x, y)) return true
        val hit = pinnedHits.lastOrNull { it.bounds.contains(x, y) }
            ?: (if (leftViewport.contains(x, y)) leftHits.lastOrNull { it.bounds.contains(x, y) } else null)
            ?: (if (rightViewport.contains(x, y)) rightHits.lastOrNull { it.bounds.contains(x, y) } else null)
        if (hit == null) return false
        hit.onClick()
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val px = toUi(x)
        val py = toUi(y)
        return leftScroll.wheel(px, py, scrollY) || rightScroll.wheel(px, py, scrollY)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val y = toUi(event.y())
        return leftScroll.drag(y) || rightScroll.drag(y)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val left = leftScroll.release()
        val right = rightScroll.release()
        return left || right
    }

    override fun removed() {
        baseScanEpoch++
        analysisGeneration++
        leftScroll.release()
        rightScroll.release()
        super.removed()
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ConfigImportScreen::class.java)
        val ERROR_TINT = 0x12F2938C
        const val PAD = 18f
        const val RIGHT_PAD = 16f
        const val TOP_PAD = 12f
        const val DROP_BAR_HEIGHT = 36f
        const val NOTICE_HEIGHT = 28f
        const val WARNING_PAD_Y = 7f
        const val WARNING_LINE_H = 15f
        const val SECTION_HEAD_H = 20f
        const val SECTION_GAP = 14f
        const val CARD_GAP = 8f
        const val EMPTY_CARD_H = 52f
        const val FOUND_MAIN_H = 66f
        const val FOUND_SWITCH_LINE_H = 16f
        const val EXPAND_HEADER_H = 24f
        const val EXPAND_LINE_H = 14f
        const val MAX_SHOWN_DETAILS = 24
        const val MISSING_CARD_H = 44f
        const val MISSING_CARD_NOTE_H = 58f
        const val PART_ROW_H = 26f
        const val OLD_MOD_CARD_H = 44f
        val EXPLANATION_LINES = listOf(
            "only what was on in the old mod is imported",
            "other gsm settings stay as they are",
            "existing shortcuts, hotkeys, buttons and waypoints stay",
            "if an imported item clashes with yours, yours wins",
            "/gsm config undo reverts the last import this session",
        )
    }
}
