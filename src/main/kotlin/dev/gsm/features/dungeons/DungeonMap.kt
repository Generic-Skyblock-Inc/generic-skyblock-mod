package dev.gsm.features.dungeons

import dev.gsm.CoreShutdown
import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.score.DungeonScore as DungeonScoreHud
import dev.gsm.features.settings.ClassColors
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLayoutMath
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.SkijaNatives
import dev.gsm.ui.skija.SkijaSurface
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.drawRoundedRect
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import io.github.humbleui.skija.Canvas
import io.github.humbleui.skija.Paint
import io.github.humbleui.skija.PaintMode
import io.github.humbleui.skija.PaintStrokeCap
import io.github.humbleui.types.RRect
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.PlayerFaceExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.component.DataComponents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.Items
import net.minecraft.world.level.saveddata.maps.MapDecoration
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes
import net.minecraft.world.level.saveddata.maps.MapId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@GsmFeature
internal object DungeonMap : Feature(
    "dungeon_map", "Dungeon Map", "live map of the run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val mapHud = hud("map_hud", "Dungeon Map", HudBounds(x = 8f, y = 8f))
    private val mapSize = slider("map_size", "Map Size", 136.0, 96.0..220.0)
    private val showPlayerArrows = toggle("show_player_arrows", "Player Arrows", true)
    private val showRoomLabels = toggle("show_room_labels", "Room Labels", true)
    private val roomText = dropdown(
        "room_text", "Room Text", RoomTextMode.entries.map { it.label }, RoomTextMode.NAME_AND_SECRETS.label,
        visibleWhen = { showRoomLabels.value },
    )
    private val hideInBoss = toggle("hide_in_boss", "Hide in Boss")
    private val bossPeekKey = keybind("boss_peek_key", "Hold to Show in Boss", visibleWhen = { hideInBoss.value })
    private val showCheckmarks = toggle("show_checkmarks", "Checkmarks", true)
    private val checkmarkScale = slider("checkmark_scale", "Checkmark Size", 1.0, 0.5..2.0, visibleWhen = { showCheckmarks.value })
    private val centerCheckmarks = toggle("center_checkmarks", "Center Checkmarks", visibleWhen = { showCheckmarks.value })
        .describedAs("take the place of the room text")
    private val mimicMark = toggle("mimic_mark", "Mark Mimic Room").describedAs("where you saw it die")
    private val roomTextScale = slider("room_text_scale", "Room Text Size", 1.0, 0.5..1.5, visibleWhen = { showRoomLabels.value })
    private val backgroundColor = group(LOOK) { color("background_color", "Background", dungeonMapBackground(0.72)) }
    private val showBorder = group(LOOK) { toggle("show_border", "Border", true) }
    private val borderColor = group(LOOK) { color("border_color", "Border Color", ColorUtil.rgb(UiTheme.outline), visibleWhen = { showBorder.value }) }
    private val borderWidth = group(LOOK) { stepper("border_width", "Border Width", 1.0, 1.0..5.0, 1.0, visibleWhen = { showBorder.value }) }
    private val roomRadius = group(LOOK) { stepper("room_radius", "Room Corner Radius", 0.0, 0.0..6.0, 1.0) }
    private val doorWidth = group(LOOK) { slider("door_width", "Door Width", 0.38, 0.2..0.7) }
    private val showScoreFooter = group(FOOTER) { toggle("show_score_footer", "Score Footer", true) }
    private val footerItems = group(FOOTER) {
        multiSelect(
            "footer_items", "Footer Items", FooterItem.entries.map(FooterItem::label),
            (FooterItem.entries - FooterItem.BONUSES).mapTo(LinkedHashSet(), FooterItem::label),
            visibleWhen = { showScoreFooter.value },
        )
    }
    private val footerSecrets = group(FOOTER) {
        dropdown(
            "footer_secrets", "Secret Count", FooterSecrets.entries.map(FooterSecrets::label), FooterSecrets.TOTAL.label,
            visibleWhen = { showScoreFooter.value && FooterItem.SECRETS.label in footerItems.value },
        ).describedAs("needed is for 300 score")
    }
    private val markerScale = group("Players") { slider("marker_scale", "Marker Size", 1.0, 0.5..2.0) }
    private val playerHeads = group("Players") { toggle("player_heads", "Player Heads", true) }
    private val playerNames = group("Players") {
        dropdown("player_names", "Player Names", PlayerNameMode.entries.map { it.label }, PlayerNameMode.HOLDING_LEAP.label)
    }
    private val nameScale = group("Players") {
        slider("name_scale", "Name Size", 1.0, 0.5..2.0, visibleWhen = { playerNames.value != PlayerNameMode.NEVER.label })
    }
    private val classColoredNames = group("Players") {
        toggle("class_colored_names", "Class Colored Names", visibleWhen = { playerNames.value != PlayerNameMode.NEVER.label })
    }
    private val selfColor = group("Players") { color("self_color", "You", 0xFFFFFF) }
    private val teammateColor = group("Players") { color("teammate_color", "Teammates", 0x9BD9F5) }
    private val roomColors = group("Room Colors") {
        mapOf(
            RoomType.ENTRANCE to color("entrance_color", "Entrance", 0x36784F),
            RoomType.NORMAL to color("normal_color", "Normal", 0x785443),
            RoomType.BLOOD to color("blood_color", "Blood", 0xA12F3A),
            RoomType.FAIRY to color("fairy_color", "Fairy", 0xA95178),
            RoomType.PUZZLE to color("puzzle_color", "Puzzle", 0x76519F),
            RoomType.TRAP to color("trap_color", "Trap", 0x9F612E),
            RoomType.YELLOW to color("yellow_color", "Miniboss", 0x8A702A),
            RoomType.UNEXPLORED to color("unexplored_color", "Unexplored", 0x515761),
        )
    }
    private val doorColors = group("Door Colors") {
        mapOf(
            DoorType.NORMAL to color("normal_door_color", "Normal", 0x8A7567),
            DoorType.WITHER to color("wither_door_color", "Wither", 0x0A0B0E),
            DoorType.BLOOD to color("blood_door_color", "Blood", 0xE84750),
            DoorType.ENTRANCE to color("entrance_door_color", "Entrance", 0x68C87F),
        )
    }
    private val unopenedDoorColor = group("Door Colors") {
        color("unopened_door_color", "Unopened", 0x8A7567).describedAs("same as normal until changed")
    }

    private val surface = SkijaSurface("dungeon-map")
    private val preview by lazy(::previewMap)
    private var run = -1
    private var cachedMap: CachedMap? = null
    private var ticksUntilMapCheck = 0
    private var geometry: DungeonMapSnapshot? = null
    private var displayMap: DungeonMapSnapshot? = null
    private var lastRaster: MapRaster? = null
    private val roomScanner = DungeonMapRoomScanner()
    private val roomSecrets = RoomSecretTracker()
    private var currentRoom: MapRoomIdentity? = null
    private var mimicDiedIn: DungeonMapCell? = null
    private var ticks = 0

    init {
        HudManager.registerCustomHud(this, mapHud, everyFrame = true, renderer = ::prepare)
        listen<ClientTickEvent>(GsmMod.events) { update(it.client) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) ActionbarParser.parse(event.plain).secrets?.let { roomSecrets.observe(it, currentRoom) }
        }
        listen<DungeonBonusEvent>(GsmMod.events) { event ->
            val position = event.seenAt?.takeIf { event.bonus == DungeonBonus.MIMIC } ?: return@listen
            syncRun()
            mimicDiedIn = RoomTile.at(floor(position.x).toInt(), floor(position.z).toInt()).let { DungeonMapCell(it.x, it.z) }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            clearMap()
            clearRooms()
        }
        CoreShutdown.onStop { surface.close() }
    }

    override fun onDisable() {
        clearMap()
        clearRooms()
        surface.close()
    }

    private fun clearRooms() {
        roomScanner.clear()
        roomSecrets.clear()
        currentRoom = null
        mimicDiedIn = null
        ticks = 0
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        clearMap()
        clearRooms()
        run = DungeonState.run
    }

    private fun clearMap() {
        cachedMap = null
        ticksUntilMapCheck = 0
        geometry = null
        displayMap = null
        lastRaster = null
    }

    private fun update(client: Minecraft) {
        syncRun()
        val player = client.player ?: return
        val level = client.level ?: return
        val inBoss = DungeonState.progress?.bossEntered == true
        trackRooms(level, player, inBoss)
        val stack = player.inventory.getItem(MAP_SLOT)
        val id = (if (stack.`is`(Items.FILLED_MAP)) stack.get(DataComponents.MAP_ID) else null) ?: cachedMap?.id
        val map = id?.let(level::getMapData)
        if (id == null || map == null) {
            updatePlayers(emptyList())
            return
        }

        val previous = cachedMap
        if (previous?.id != id || ticksUntilMapCheck-- <= 0) {
            ticksUntilMapCheck = MAP_CHECK_INTERVAL - 1
            if (previous?.id != id || !previous.colors.contentEquals(map.colors)) {
                val colors = map.colors.copyOf()
                cachedMap = CachedMap(id, colors, DungeonMapParser.parse(colors))
            }
        }

        val snapshot = cachedMap?.snapshot
        if (!inBoss || snapshot != null) {
            if (geometry !== snapshot) displayMap = null
            geometry = snapshot
        }
        val layout = snapshot?.layout
        if (layout == null) {
            updatePlayers(emptyList())
            return
        }
        for (room in snapshot.rooms) {
            if (room.checkmark == RoomCheckmark.GREEN) identity(room)?.let(roomSecrets::completed)
        }
        val decorations = map.decorations.mapNotNull(::playerDecoration)
        val self = if (inBoss) null else DungeonMapWorldPosition(player.x, player.z, player.yRot)
        val teammates = DungeonMapTeam.parseTab(GsmMod.skyBlock.tabLines)
        val players = DungeonMapTeam.label(DungeonMapParser.players(layout, decorations, self), teammates, player.gameProfile.name())
            .map { if (inBoss) it else livePosition(level, layout, it, player) }
        updatePlayers(players.sortedBy(DungeonMapPlayer::self))
    }

    private fun trackRooms(level: ClientLevel, player: Player, inBoss: Boolean) {
        if (inBoss) {
            currentRoom = null
            roomSecrets.enter(null)
            return
        }
        if (ticks++ % ROOM_SCAN_INTERVAL == 0) roomScanner.scan(level)
        currentRoom = roomScanner[RoomTile.at(player.blockX, player.blockZ)]
        roomSecrets.enter(currentRoom)
    }

    private fun identity(room: DungeonMapRoom): MapRoomIdentity? =
        room.cells.firstNotNullOfOrNull { roomScanner[RoomTile(it.x, it.y)] }

    private fun livePosition(level: ClientLevel, layout: DungeonMapLayout, marker: DungeonMapPlayer, self: Player): DungeonMapPlayer {
        val entity = if (marker.self) self else marker.name?.let { name -> level.players().firstOrNull { it.gameProfile.name() == name } }
        entity ?: return marker
        val live = DungeonMapParser.worldPlayer(layout, DungeonMapWorldPosition(entity.x, entity.z, entity.yRot), marker.self)
        return live?.copy(name = marker.name, dungeonClass = marker.dungeonClass) ?: marker
    }

    private fun updatePlayers(players: List<DungeonMapPlayer>) {
        if (displayMap?.players == players) return
        displayMap = geometry?.copy(players = players)
    }

    private fun playerDecoration(decoration: MapDecoration): DungeonMapDecoration? {
        val type = decoration.type().value()
        val self = type == MapDecorationTypes.FRAME.value()
        if (!self && type != MapDecorationTypes.PLAYER.value() &&
            type != MapDecorationTypes.RED_MARKER.value() && type != MapDecorationTypes.BLUE_MARKER.value()
        ) return null
        return DungeonMapDecoration(decoration.x(), decoration.y(), decoration.rot(), self)
    }

    private fun prepare(inEditor: Boolean): HudContent? {
        if (!SkijaNatives.isReady) return null
        val map = when {
            inEditor -> preview
            run != DungeonState.run -> return null
            hideInBoss.value && DungeonState.progress?.bossEntered == true && !bossPeekHeld() -> return null
            else -> displayMap ?: return null
        }
        val footer = if (showScoreFooter.value) footer(inEditor) else null
        val side = mapSize.value.toFloat()
        val size = HudSize(side, side + if (footer == null) 0f else FOOTER_HEIGHT)
        val labels = if (inEditor) previewLabels(map) else roomLabels(map)
        val names = PlayerNameMode.fromLabel(playerNames.value).shows(inEditor || holdingLeap())
        val mimicCell = mimicCell(inEditor)
        return HudContent(emptyList(), size) { graphics, rect, scale, dimmed ->
            render(graphics, rect, scale, dimmed, map, size, footer, labels, names, mimicCell)
        }
    }

    internal fun drawOverScreen(graphics: GuiGraphicsExtractor) {
        val placement = screenPlacement(graphics.guiWidth(), graphics.guiHeight()) ?: return
        placement.content.drawCustom?.invoke(graphics, placement.rect, placement.scale, false)
    }

    internal fun teammateAt(viewportWidth: Int, viewportHeight: Int, x: Double, y: Double): String? {
        val placement = screenPlacement(viewportWidth, viewportHeight) ?: return null
        val map = placement.map
        val projection = MapProjection(map.layout, mapArea(placement.size))
        val markers = map.players.mapNotNull { player ->
            val name = player.name?.takeUnless { player.self } ?: return@mapNotNull null
            MapLeapMarker(
                name,
                placement.rect.x + projection.playerX(player.x) * placement.scale,
                placement.rect.y + projection.playerY(player.y) * placement.scale,
            )
        }
        val radius = (headSide(projection, currentStyle(names = false)) / 2 + LEAP_HIT_SLACK) * placement.scale
        return DungeonMapLeap.pick(markers, x.toFloat(), y.toFloat(), radius)
    }

    internal fun teammateRoom(name: String): String? {
        val map = displayMap ?: return null
        val player = map.players.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return null
        val layout = map.layout
        val cx = kotlin.math.floor((player.x * DungeonMapParser.MAP_SIZE - layout.startX) / layout.spacing).toInt()
        val cy = kotlin.math.floor((player.y * DungeonMapParser.MAP_SIZE - layout.startY) / layout.spacing).toInt()
        val cell = DungeonMapCell(cx, cy)
        val room = map.rooms.firstOrNull { cell in it.cells } ?: return null
        return identity(room)?.name ?: room.type.name.lowercase().replaceFirstChar(Char::uppercase).takeIf { room.type != RoomType.NORMAL && room.type != RoomType.UNEXPLORED }
    }

    private fun screenPlacement(viewportWidth: Int, viewportHeight: Int): ScreenPlacement? {
        if (!enabled || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS || DungeonState.progress?.bossEntered == true) return null
        if (viewportWidth <= 0 || viewportHeight <= 0) return null
        val map = displayMap ?: return null
        val content = prepare(inEditor = false) ?: return null
        val size = content.customSize ?: return null
        val viewport = HudSize(viewportWidth.toFloat(), viewportHeight.toFloat())
        val bounds = HudManager.shownBounds(mapHud.bounds.copy(width = size.width, height = size.height), size, viewport)
        return ScreenPlacement(map, content, size, HudLayoutMath.resolve(bounds, size, viewport), bounds.scale)
    }

    private class ScreenPlacement(val map: DungeonMapSnapshot, val content: HudContent, val size: HudSize, val rect: HudRect, val scale: Float)

    private fun roomLabels(map: DungeonMapSnapshot): Map<DungeonMapRoom, RoomLabel> {
        if (!showRoomLabels.value) return emptyMap()
        val mode = RoomTextMode.fromLabel(roomText.value)
        return map.rooms.filter { it.type != RoomType.UNEXPLORED }.mapNotNull { room ->
            val identity = identity(room) ?: return@mapNotNull null
            val found = roomSecrets.found(identity)
            val lines = DungeonMapRoomText.lines(mode, identity, found)
            if (lines.isEmpty()) return@mapNotNull null
            room to RoomLabel(lines, found, identity.maxSecrets)
        }.toMap()
    }

    private fun bossPeekHeld(): Boolean {
        return Minecraft.getInstance().gui.screen() == null && InputUtil.isHeld(bossPeekKey.value)
    }

    private fun holdingLeap(): Boolean {
        val stack = Minecraft.getInstance().player?.mainHandItem ?: return false
        return SkyBlockItemUtil.metadata(stack).id in LEAP_ITEMS
    }

    private fun mimicCell(inEditor: Boolean): DungeonMapCell? = when {
        !mimicMark.value -> null
        inEditor -> PREVIEW_MIMIC_CELL
        else -> mimicDiedIn
    }

    private fun footer(inEditor: Boolean): MapFooter? {
        val needed = footerSecrets.value == FooterSecrets.NEEDED.label
        if (inEditor) return DungeonMapFooter.build(footerItems.value, PREVIEW_FOOTER.copy(secretGoal = PREVIEW_SECRET_GOAL.takeIf { needed }))
        val progress = DungeonState.progress
        val found = DungeonState.secretsFound
        return DungeonMapFooter.build(footerItems.value, FooterState(
            progress, progress?.let(DungeonScoreHud::currentScore)?.total, found, DungeonState.secretsKnown,
            if (needed && progress != null && found != null) DungeonScoreHud.secretGoals(progress, found)?.forSPlus else null,
        ))
    }

    internal fun scoreFooter(progress: DungeonProgress?, secretsFound: Int?, secretsKnown: Boolean): String {
        if (progress == null) return "Score -   S -   C -   D -"
        val score = DungeonScoreHud.currentScore(progress)?.total ?: "-"
        val secrets = secretsFound ?: if (secretsKnown) {
            "${progress.secretsPercent.roundToInt()}%"
        } else {
            "-"
        }
        return "Score $score   S $secrets   C ${progress.crypts}   D ${progress.deaths}"
    }

    private fun render(
        graphics: GuiGraphicsExtractor,
        rect: HudRect,
        scale: Float,
        dimmed: Boolean,
        map: DungeonMapSnapshot,
        size: HudSize,
        footer: MapFooter?,
        labels: Map<DungeonMapRoom, RoomLabel>,
        names: Boolean,
        mimicCell: DungeonMapCell?,
    ) {
        val window = Minecraft.getInstance().window
        val guiScale = window.guiScale
        val pixelsPerUnit = guiScale * scale
        if (pixelsPerUnit <= 0 || !pixelsPerUnit.isFinite() || window.width <= 0 || window.height <= 0) return
        val pixelWidth = ceil(size.width * pixelsPerUnit).toInt().coerceIn(1, window.width)
        val pixelHeight = ceil(size.height * pixelsPerUnit).toInt().coerceIn(1, window.height)
        val style = currentStyle(names)
        val raster = MapRaster(map, size, footer, pixelWidth, pixelHeight, pixelsPerUnit, dimmed, style, labels, mimicCell)
        if (raster != lastRaster) {
            updateRaster(raster)
            lastRaster = raster
        }
        surface.blit(graphics, rect.x, rect.y, guiScale)
        if (style.heads) drawHeads(graphics, rect, scale, map, size, dimmed, style)
    }

    private fun drawHeads(
        graphics: GuiGraphicsExtractor,
        rect: HudRect,
        scale: Float,
        map: DungeonMapSnapshot,
        size: HudSize,
        dimmed: Boolean,
        style: MapStyle,
    ) {
        val projection = MapProjection(map.layout, mapArea(size))
        val headSide = headSide(projection, style)
        val tint = if (dimmed) ARGB.white(0.5f) else ARGB.white(1f)
        val pose = graphics.pose()
        for (player in map.players) {
            val skin = skin(player) ?: continue
            val x = projection.playerX(player.x)
            val y = projection.playerY(player.y)
            if (!projection.area.contains(x, y)) continue
            val border = ColorUtil.scaleAlpha(markerColor(player, style), if (dimmed) 0.5f else 1f)
            pose.pushMatrix()
            try {
                pose.translate(rect.x + x * scale, rect.y + y * scale)
                pose.rotate(Math.toRadians(player.yaw + 180.0).toFloat())
                pose.scale(headSide * scale / FACE_SIZE, headSide * scale / FACE_SIZE)
                graphics.fill(-FACE_SIZE / 2 - 1, -FACE_SIZE / 2 - 1, FACE_SIZE / 2 + 1, FACE_SIZE / 2 + 1, border)
                PlayerFaceExtractor.extractRenderState(graphics, skin, -FACE_SIZE / 2, -FACE_SIZE / 2, FACE_SIZE, tint)
            } finally {
                pose.popMatrix()
            }
        }
    }

    private fun skin(player: DungeonMapPlayer): PlayerSkin? {
        val name = player.name ?: return null
        val client = Minecraft.getInstance()
        val local = client.player?.takeIf { it.gameProfile.name() == name }
        return local?.skin ?: client.connection?.getPlayerInfo(name)?.skin ?: DefaultPlayerSkin.getDefaultSkin()
    }

    private fun markerColor(player: DungeonMapPlayer, style: MapStyle): Int =
        player.dungeonClass?.let { ARGB.opaque(it.color) } ?: if (player.self) style.selfColor else style.teammateColor

    private fun headSide(projection: MapProjection, style: MapStyle): Float =
        (projection.roomSide * 0.42f).coerceIn(5f, 10f) * style.markerScale

    private fun mapArea(size: HudSize) = UiRect(PADDING, PADDING, size.width - 2 * PADDING, size.width - 2 * PADDING)

    private fun currentStyle(names: Boolean) = MapStyle(
        background = backgroundColor.value,
        border = showBorder.value,
        borderColor = ARGB.opaque(borderColor.value),
        borderWidth = borderWidth.value.toFloat(),
        roomRadius = roomRadius.value.toFloat(),
        centerCheckmarks = centerCheckmarks.value,
        labels = showRoomLabels.value,
        checkmarks = showCheckmarks.value,
        arrows = showPlayerArrows.value,
        heads = playerHeads.value,
        names = names,
        markerScale = markerScale.value.toFloat(),
        checkmarkScale = checkmarkScale.value.toFloat(),
        roomTextScale = roomTextScale.value.toFloat(),
        doorWidth = doorWidth.value.toFloat(),
        nameScale = nameScale.value.toFloat(),
        classColoredNames = classColoredNames.value,
        selfColor = ARGB.opaque(selfColor.value),
        teammateColor = ARGB.opaque(teammateColor.value),
        rooms = roomColors.mapValues { ARGB.opaque(it.value.value) },
        doors = doorColors.mapValues { ARGB.opaque(it.value.value) } + (DoorType.UNOPENED to unopenedDoor()),
        classColorRevision = ClassColors.revision,
    )

    private fun unopenedDoor(): Int {
        val changed = unopenedDoorColor.takeIf { it.value != it.defaultValue }
        return ARGB.opaque((changed ?: doorColors.getValue(DoorType.NORMAL)).value)
    }

    private fun updateRaster(raster: MapRaster) =
        surface.update(raster.pixelWidth, raster.pixelHeight) { canvas -> paint(canvas, raster) }

    private fun paint(canvas: Canvas, raster: MapRaster) {
        val (map, size, footer) = raster
        val style = raster.style
        val opacity = if (raster.dimmed) 0.5f else 1f
        canvas.scale(raster.pixelsPerUnit, raster.pixelsPerUnit)
        val draw = UiDraw(canvas, 0f, 0f, pixelsPerUnit = raster.pixelsPerUnit)
        val panel = UiRect(0f, 0f, size.width, size.height)
        draw.fill(panel, ColorUtil.scaleAlpha(style.background, opacity), UiTheme.cardRadius)
        if (style.border) drawBorder(draw, panel, ColorUtil.scaleAlpha(style.borderColor, opacity), style.borderWidth)

        val square = mapArea(size)
        val projection = MapProjection(map.layout, square)
        for (door in map.doors) drawDoor(draw, projection, door, opacity, style)
        for (room in map.rooms) drawRoom(draw, projection, room, opacity, style)
        for (room in map.rooms) {
            val label = raster.labels[room]
            when {
                style.checkmarks && style.centerCheckmarks && room.checkmark != RoomCheckmark.NONE -> {
                    val area = projection.textArea(room)
                    drawCheckmark(draw, area.cx, area.cy, projection, room.checkmark, opacity, style.checkmarkScale)
                }
                label == null -> drawRoomDetails(draw, projection, room, opacity, style)
                else -> drawRoomText(draw, projection, room, label, opacity, style)
            }
        }
        if (raster.mimicCell != null && map.rooms.any { raster.mimicCell in it.cells }) {
            val tile = projection.tile(raster.mimicCell)
            val side = (tile.w * 0.33f).coerceIn(5f, 7f)
            drawMark(draw, FooterMark("M", done = true), UiRect(tile.x + 0.5f, tile.y + 0.5f, side, side), opacity)
        }
        for (player in map.players) {
            if (!style.heads || player.name == null) drawPlayer(draw, projection, player, opacity, style)
            if (style.names && player.name != null) drawPlayerName(draw, projection, player, opacity, style)
        }

        if (footer != null) {
            draw.divider(PADDING, size.width - PADDING, size.width, ColorUtil.scaleAlpha(UiTheme.outline, opacity))
            drawFooter(draw, footer, square.cx, size.width + FOOTER_HEIGHT / 2, square.w, opacity)
        }
    }

    private fun drawBorder(draw: UiDraw, panel: UiRect, color: Int, width: Float) {
        if (width <= 1f) return draw.border(panel, color, UiTheme.cardRadius)
        val edge = panel.inset(width / 2)
        Paint().use { paint ->
            paint.setAntiAlias(true).setColor(color).setMode(PaintMode.STROKE).setStrokeWidth(width)
            draw.canvas.drawRoundedRect(RRect.makeXYWH(edge.x, edge.y, edge.w, edge.h, UiTheme.cardRadius - width / 2), paint)
        }
    }

    private fun drawDoor(draw: UiDraw, projection: MapProjection, door: DungeonMapDoor, opacity: Float, style: MapStyle) {
        val bridge = projection.bridge(door.edge)
        val width = projection.roomSide * style.doorWidth
        val box = if (door.edge.from.y == door.edge.to.y) {
            UiRect(bridge.x - 1f, bridge.cy - width / 2, bridge.w + 2, width)
        } else {
            UiRect(bridge.cx - width / 2, bridge.y - 1f, width, bridge.h + 2)
        }
        val color = style.doors.getValue(door.type)
        if (door.type == DoorType.WITHER) draw.fill(box.inset(-1f), ColorUtil.scaleAlpha(0xFF52535B.toInt(), opacity), 1f)
        draw.fill(box, ColorUtil.scaleAlpha(color, opacity), 1f)
    }

    private fun drawRoom(draw: UiDraw, projection: MapProjection, room: DungeonMapRoom, opacity: Float, style: MapStyle) {
        val color = style.rooms[room.type] ?: 0
        val radius = style.roomRadius.coerceAtMost(projection.roomSide / 2)
        draw.faded(projection.area, opacity) {
            for (cell in room.cells) draw.fill(projection.tile(cell), color, radius)
            for (edge in room.bridges) draw.fill(projection.bridge(edge, overlap = radius), color)
            for (cell in room.cells) {
                val right = DungeonMapCell(cell.x + 1, cell.y)
                val below = DungeonMapCell(cell.x, cell.y + 1)
                val diagonal = DungeonMapCell(cell.x + 1, cell.y + 1)
                if (DungeonMapEdge(cell, right) in room.bridges && DungeonMapEdge(cell, below) in room.bridges &&
                    DungeonMapEdge(right, diagonal) in room.bridges && DungeonMapEdge(below, diagonal) in room.bridges
                ) {
                    val tile = projection.tile(cell)
                    draw.fill(UiRect(tile.right, tile.bottom, projection.gap, projection.gap), color)
                }
            }
        }
    }

    private fun drawRoomDetails(draw: UiDraw, projection: MapProjection, room: DungeonMapRoom, opacity: Float, style: MapStyle) {
        val box = projection.tile(room.markerCell)
        val label = if (style.labels) roomLabel(room.type) else null
        val marked = style.checkmarks && room.checkmark != RoomCheckmark.NONE
        if (marked) {
            val cy = if (label == null) box.cy else box.y + box.h * 0.31f
            drawCheckmark(draw, box.cx, cy, projection, room.checkmark, opacity, style.checkmarkScale)
        }
        if (label != null) {
            val cy = if (!marked) box.cy else box.y + box.h * 0.75f
            centeredText(draw, label, box.cx, cy, box.w - 2, ColorUtil.scaleAlpha(UiTheme.text, opacity), 8f)
        }
    }

    private fun drawCheckmark(
        draw: UiDraw,
        cx: Float,
        cy: Float,
        projection: MapProjection,
        checkmark: RoomCheckmark,
        opacity: Float,
        checkmarkScale: Float,
    ) {
        val markColor = when (checkmark) {
            RoomCheckmark.NONE -> return
            RoomCheckmark.WHITE -> 0xFFF8FAFC.toInt()
            RoomCheckmark.GREEN -> 0xFF9BFFAC.toInt()
            RoomCheckmark.FAILED -> 0xFFFF7474.toInt()
        }
        val extent = (projection.roomSide * 0.22f).coerceIn(2f, 5f) * checkmarkScale
        val color = ColorUtil.scaleAlpha(markColor, opacity)
        if (checkmark == RoomCheckmark.FAILED) {
            draw.line(cx - extent, cy - extent, cx + extent, cy + extent, color, 1.6f, PaintStrokeCap.ROUND)
            draw.line(cx - extent, cy + extent, cx + extent, cy - extent, color, 1.6f, PaintStrokeCap.ROUND)
        } else {
            draw.line(cx - extent, cy, cx - extent * 0.25f, cy + extent * 0.65f, color, 1.6f, PaintStrokeCap.ROUND)
            draw.line(cx - extent * 0.25f, cy + extent * 0.65f, cx + extent, cy - extent * 0.65f,
                color, 1.6f, PaintStrokeCap.ROUND)
        }
    }

    private fun drawRoomText(
        draw: UiDraw,
        projection: MapProjection,
        room: DungeonMapRoom,
        label: RoomLabel,
        opacity: Float,
        style: MapStyle,
    ) {
        val area = projection.textArea(room)
        val lines = label.lines
        val nameColor = if (!style.checkmarks) UiTheme.text else when (room.checkmark) {
            RoomCheckmark.NONE -> 0xFFD0D5DD.toInt()
            RoomCheckmark.WHITE -> 0xFFFFFFFF.toInt()
            RoomCheckmark.GREEN -> 0xFF7CFF8A.toInt()
            RoomCheckmark.FAILED -> 0xFFFF6B6B.toInt()
        }
        val secretsColor = when {
            label.maxSecrets <= 0 -> nameColor
            room.checkmark == RoomCheckmark.GREEN || (label.found != null && label.found >= label.maxSecrets) -> DungeonMapFooter.GREEN
            label.found != null && label.found > 0 -> DungeonMapFooter.YELLOW
            label.found == 0 -> DungeonMapFooter.RED
            else -> nameColor
        }
        val preferred = ROOM_TEXT_SIZE * style.roomTextScale
        val widest = lines.maxOf { SkijaFonts.measureWidth(it, preferred, strong = true) }
        val fitted = minOf(preferred, preferred * (area.w - 2) / widest, (area.h - 2) / (lines.size * LINE_SPACING))
        val textSize = (floor(fitted * 2) / 2).coerceAtLeast(MIN_TEXT_SIZE)
        val lineHeight = textSize * LINE_SPACING
        val top = area.cy - lineHeight * (lines.size - 1) / 2
        for ((index, line) in lines.withIndex()) {
            val isSecretLine = label.maxSecrets > 0 && index == lines.lastIndex && '/' in line
            val color = ColorUtil.scaleAlpha(if (isSecretLine) secretsColor else nameColor, opacity)
            centeredText(draw, line, area.cx, top + index * lineHeight, area.w - 1, color, textSize)
        }
        if (style.checkmarks && room.checkmark != RoomCheckmark.NONE) {
            drawCornerCheckmark(draw, area, projection, room.checkmark, opacity, style.checkmarkScale)
        }
    }

    private fun drawCornerCheckmark(
        draw: UiDraw,
        area: UiRect,
        projection: MapProjection,
        checkmark: RoomCheckmark,
        opacity: Float,
        checkmarkScale: Float,
    ) {
        val markColor = when (checkmark) {
            RoomCheckmark.NONE -> return
            RoomCheckmark.WHITE -> 0xFFFFFFFF.toInt()
            RoomCheckmark.GREEN -> 0xFF55FF55.toInt()
            RoomCheckmark.FAILED -> 0xFFFF5555.toInt()
        }
        val extent = (projection.roomSide * 0.14f).coerceIn(1.8f, 3.6f) * checkmarkScale.coerceIn(0.6f, 1.35f)
        val pad = extent + 1.4f
        val cx = (area.right - pad).coerceAtLeast(area.cx)
        val cy = (area.y + pad).coerceAtMost(area.cy)
        draw.circle(cx, cy, extent + 1.1f, ColorUtil.scaleAlpha(0xB8141820.toInt(), opacity))
        val color = ColorUtil.scaleAlpha(markColor, opacity)
        val stroke = (1.25f * checkmarkScale.coerceIn(0.75f, 1.25f))
        if (checkmark == RoomCheckmark.FAILED) {
            draw.line(cx - extent * 0.7f, cy - extent * 0.7f, cx + extent * 0.7f, cy + extent * 0.7f, color, stroke, PaintStrokeCap.ROUND)
            draw.line(cx - extent * 0.7f, cy + extent * 0.7f, cx + extent * 0.7f, cy - extent * 0.7f, color, stroke, PaintStrokeCap.ROUND)
        } else {
            draw.line(cx - extent * 0.75f, cy, cx - extent * 0.15f, cy + extent * 0.55f, color, stroke, PaintStrokeCap.ROUND)
            draw.line(cx - extent * 0.15f, cy + extent * 0.55f, cx + extent * 0.8f, cy - extent * 0.55f, color, stroke, PaintStrokeCap.ROUND)
        }
    }

    private fun drawFooter(draw: UiDraw, footer: MapFooter, cx: Float, cy: Float, maxWidth: Float, opacity: Float) {
        val fullText = footer.segments.joinToString("") { it.text }
        val lead = if (fullText.isEmpty() || footer.marks.isEmpty()) "" else DungeonMapFooter.SEPARATOR
        fun width(size: Float): Float {
            val marks = if (footer.marks.isEmpty()) 0f else footer.marks.size * size * (MARK_SIDE + MARK_GAP) - size * MARK_GAP
            return SkijaFonts.measureWidth(fullText + lead, size, strong = true) + marks
        }
        val baseSize = 8f
        val fullWidth = width(baseSize)
        val size = if (fullWidth > maxWidth) (floor(baseSize * (maxWidth / fullWidth) * 2) / 2).coerceAtLeast(5f) else baseSize
        var x = cx - width(size) / 2f
        for (segment in footer.segments) {
            draw.text(segment.text, x, cy, ColorUtil.scaleAlpha(segment.color, opacity), size, strong = true)
            x += SkijaFonts.measureWidth(segment.text, size, strong = true)
        }
        x += SkijaFonts.measureWidth(lead, size, strong = true)
        val side = size * MARK_SIDE
        for (mark in footer.marks) {
            drawMark(draw, mark, UiRect(x, cy - side / 2, side, side), opacity)
            x += side + size * MARK_GAP
        }
    }

    private fun drawMark(draw: UiDraw, mark: FooterMark, box: UiRect, opacity: Float) {
        val fill = if (mark.done) DungeonMapFooter.GREEN else UiTheme.pressed
        val ink = if (mark.done) UiTheme.inkOn(fill) else UiTheme.muted
        draw.fill(box, ColorUtil.scaleAlpha(fill, opacity), 2f)
        val size = box.h * 0.75f
        val width = SkijaFonts.measureWidth(mark.letter, size, strong = true)
        draw.text(mark.letter, box.cx - width / 2, box.cy, ColorUtil.scaleAlpha(ink, opacity), size, strong = true)
    }

    private fun drawPlayerName(draw: UiDraw, projection: MapProjection, player: DungeonMapPlayer, opacity: Float, style: MapStyle) {
        val name = player.name ?: return
        val x = projection.playerX(player.x)
        val y = projection.playerY(player.y)
        if (!projection.area.contains(x, y)) return
        val size = NAME_SIZE * style.nameScale
        val width = SkijaFonts.measureWidth(name, size, strong = true)
        val top = y + headSide(projection, style) / 2 + 1.5f
        val pill = UiRect(x - width / 2 - 1.5f, top, width + 3f, size + 2f)
        val color = player.dungeonClass?.takeIf { style.classColoredNames }?.let { ARGB.opaque(it.color) } ?: UiTheme.text
        draw.fill(pill, ColorUtil.scaleAlpha(0xC0141820.toInt(), opacity), 2f)
        draw.text(name, x - width / 2, pill.cy, ColorUtil.scaleAlpha(color, opacity), size, strong = true)
    }

    private fun drawPlayer(draw: UiDraw, projection: MapProjection, player: DungeonMapPlayer, opacity: Float, style: MapStyle) {
        val x = projection.playerX(player.x)
        val y = projection.playerY(player.y)
        if (!projection.area.contains(x, y)) return
        val size = (projection.roomSide * 0.23f).coerceIn(2f, 5f) * style.markerScale
        val color = ColorUtil.scaleAlpha(if (player.self) style.selfColor else style.teammateColor, opacity)
        val outline = ColorUtil.scaleAlpha(0xFF141820.toInt(), opacity)
        if (!style.arrows) {
            draw.circle(x, y, size * 0.75f, outline)
            draw.circle(x, y, size * 0.5f, color)
            return
        }
        val canvas = draw.canvas
        canvas.save()
        try {
            canvas.translate(x, y)
            canvas.rotate(player.yaw + 180f)
            for ((stroke, width) in listOf(outline to 3f * style.markerScale, color to 1.5f * style.markerScale)) {
                draw.line(-size * 0.65f, size * 0.45f, 0f, -size, stroke, width, PaintStrokeCap.ROUND)
                draw.line(0f, -size, size * 0.65f, size * 0.45f, stroke, width, PaintStrokeCap.ROUND)
            }
        } finally {
            canvas.restore()
        }
    }

    private fun centeredText(draw: UiDraw, value: String, x: Float, y: Float, width: Float, color: Int, size: Float) {
        val fullWidth = SkijaFonts.measureWidth(value, size, strong = true)
        val fitted = (floor(size * minOf(1f, width / fullWidth) * 2) / 2).coerceAtLeast(5f)
        val text = SkijaFonts.truncate(value, width, fitted, strong = true)
        draw.text(text, x - SkijaFonts.measureWidth(text, fitted, strong = true) / 2, y, color, fitted, strong = true)
    }

    private fun roomLabel(type: RoomType): String? = when (type) {
        RoomType.PUZZLE -> "Puzzle"
        RoomType.TRAP -> "Trap"
        RoomType.BLOOD -> "Blood"
        RoomType.FAIRY -> "Fairy"
        RoomType.YELLOW -> "Miniboss"
        else -> null
    }

    private data class CachedMap(val id: MapId, val colors: ByteArray, val snapshot: DungeonMapSnapshot?)

    private data class RoomLabel(val lines: List<String>, val found: Int?, val maxSecrets: Int)

    private data class MapRaster(
        val map: DungeonMapSnapshot,
        val size: HudSize,
        val footer: MapFooter?,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val pixelsPerUnit: Float,
        val dimmed: Boolean,
        val style: MapStyle,
        val labels: Map<DungeonMapRoom, RoomLabel>,
        val mimicCell: DungeonMapCell?,
    )

    private data class MapStyle(
        val background: Int,
        val border: Boolean,
        val borderColor: Int,
        val borderWidth: Float,
        val roomRadius: Float,
        val centerCheckmarks: Boolean,
        val labels: Boolean,
        val checkmarks: Boolean,
        val arrows: Boolean,
        val heads: Boolean,
        val names: Boolean,
        val markerScale: Float,
        val checkmarkScale: Float,
        val roomTextScale: Float,
        val doorWidth: Float,
        val nameScale: Float,
        val classColoredNames: Boolean,
        val selfColor: Int,
        val teammateColor: Int,
        val rooms: Map<RoomType, Int>,
        val doors: Map<DoorType, Int>,
        val classColorRevision: Long,
    )

    private class MapProjection(val layout: DungeonMapLayout, val area: UiRect) {
        private val scale = area.w / maxOf(layout.width, layout.height)
        private val left = area.cx - layout.width * scale / 2
        private val top = area.cy - layout.height * scale / 2
        val roomSide = layout.roomSize * scale
        val gap = DungeonMapParser.ROOM_GAP * scale

        fun tile(cell: DungeonMapCell): UiRect =
            UiRect(left + cell.x * layout.spacing * scale, top + cell.y * layout.spacing * scale, roomSide, roomSide)

        fun bridge(edge: DungeonMapEdge, overlap: Float = 0f): UiRect {
            val tile = tile(edge.from)
            return if (edge.from.y == edge.to.y) UiRect(tile.right - overlap, tile.y, gap + 2 * overlap, tile.h)
            else UiRect(tile.x, tile.bottom - overlap, tile.w, gap + 2 * overlap)
        }

        fun textArea(room: DungeonMapRoom): UiRect {
            val minX = room.cells.minOf { it.x }
            val minY = room.cells.minOf { it.y }
            val maxX = room.cells.maxOf { it.x }
            val maxY = room.cells.maxOf { it.y }
            if (room.cells.size != (maxX - minX + 1) * (maxY - minY + 1)) return tile(room.markerCell)
            val first = tile(DungeonMapCell(minX, minY))
            val last = tile(DungeonMapCell(maxX, maxY))
            return UiRect(first.x, first.y, last.right - first.x, last.bottom - first.y)
        }

        fun playerX(x: Float) = left + (x * DungeonMapParser.MAP_SIZE - layout.startX) * scale
        fun playerY(y: Float) = top + (y * DungeonMapParser.MAP_SIZE - layout.startY) * scale
    }

    private fun previewMap(): DungeonMapSnapshot {
        val mapSide = DungeonMapParser.MAP_SIZE
        val colors = ByteArray(mapSide * mapSide)
        val start = 11
        val roomSize = 18
        val pitch = roomSize + DungeonMapParser.ROOM_GAP
        fun fill(x: Int, y: Int, width: Int, height: Int, color: Int) {
            for (row in y until y + height) colors.fill(color.toByte(), row * mapSide + x, row * mapSide + x + width)
        }
        fun room(x: Int, y: Int, type: RoomType, check: Int = type.mapColor) {
            val left = start + x * pitch
            val top = start + y * pitch
            fill(left, top, roomSize, roomSize, type.mapColor)
            fill(left + roomSize / 2, top + roomSize / 2, 1, 1, check)
        }
        fun door(x: Int, y: Int, horizontal: Boolean, color: Int) {
            val left = start + x * pitch
            val top = start + y * pitch
            if (horizontal) fill(left + roomSize, top + roomSize / 2 - 2, 4, 5, color)
            else fill(left + roomSize / 2 - 2, top + roomSize, 5, 4, color)
        }
        fun player(x: Int, y: Int, rotation: Byte, self: Boolean = false) =
            DungeonMapDecoration(
                ((start + x * pitch + 6 - mapSide / 2) * 2).toByte(),
                ((start + y * pitch + 6 - mapSide / 2) * 2).toByte(),
                rotation, self,
            )

        room(2, 4, RoomType.ENTRANCE)
        room(2, 3, RoomType.NORMAL)
        room(0, 2, RoomType.PUZZLE, 18)
        room(1, 3, RoomType.FAIRY)
        room(3, 2, RoomType.YELLOW, 34)
        room(3, 1, RoomType.TRAP)
        room(3, 0, RoomType.NORMAL)
        room(4, 0, RoomType.BLOOD)
        room(4, 1, RoomType.UNEXPLORED)
        fill(start + pitch, start + pitch, pitch + roomSize, pitch + roomSize, RoomType.NORMAL.mapColor)
        fill(start + 2 * pitch + roomSize / 2, start + pitch + roomSize / 2, 1, 1, 30)
        door(2, 3, false, 30)
        door(2, 2, false, 63)
        door(0, 2, true, 66)
        door(1, 2, false, 82)
        door(2, 2, true, 74)
        door(3, 1, false, 119)
        door(3, 0, false, 63)
        door(3, 0, true, 18)
        door(4, 0, false, 85)
        val map = checkNotNull(DungeonMapParser.parse(
            colors, listOf(player(2, 3, 8, self = true), player(3, 2, 12), player(3, 0, 4)),
        ))
        val team = listOf(
            MapTeammate(PREVIEW_SELF, DungeonClass.HEALER, dead = false),
            MapTeammate("Archer", DungeonClass.ARCHER, dead = false),
            MapTeammate("Mage", DungeonClass.MAGE, dead = false),
        )
        return map.copy(players = DungeonMapTeam.label(map.players, team, PREVIEW_SELF).sortedBy(DungeonMapPlayer::self))
    }

    private fun previewLabels(map: DungeonMapSnapshot): Map<DungeonMapRoom, RoomLabel> {
        if (!showRoomLabels.value) return emptyMap()
        val mode = RoomTextMode.fromLabel(roomText.value)
        val rooms = mapOf(
            DungeonMapCell(1, 1) to (MapRoomIdentity("Museum", 5) to 3),
            DungeonMapCell(2, 3) to (MapRoomIdentity("Banners", 1) to null),
            DungeonMapCell(0, 2) to (MapRoomIdentity("Water Board", 0) to null),
            DungeonMapCell(3, 1) to (MapRoomIdentity("Old Trap", 4) to 4),
            DungeonMapCell(3, 0) to (MapRoomIdentity("Basement", 1) to 0),
        )
        return map.rooms.mapNotNull { room ->
            val (identity, found) = room.cells.firstNotNullOfOrNull(rooms::get) ?: return@mapNotNull null
            val lines = DungeonMapRoomText.lines(mode, identity, found)
            if (lines.isEmpty()) return@mapNotNull null
            room to RoomLabel(lines, found, identity.maxSecrets)
        }.toMap()
    }

    private const val MAP_SLOT = 8
    private const val LEAP_HIT_SLACK = 2f
    private const val ROOM_SCAN_INTERVAL = 20
    private const val FACE_SIZE = 8
    private const val ROOM_TEXT_SIZE = 7f
    private const val MIN_TEXT_SIZE = 5f
    private const val LINE_SPACING = 1.1f
    private const val NAME_SIZE = 5.5f
    private const val PREVIEW_SELF = "You"
    private val LEAP_ITEMS = setOf("SPIRIT_LEAP", "INFINITE_SPIRIT_LEAP")
    private const val MAP_CHECK_INTERVAL = 5
    private const val PADDING = 8f
    private const val FOOTER_HEIGHT = 16f
    private const val MARK_SIDE = 1.1f
    private const val MARK_GAP = 0.25f
    private const val LOOK = "Look"
    private const val FOOTER = "Footer"
    private const val PREVIEW_SECRET_GOAL = 28
    private val PREVIEW_MIMIC_CELL = DungeonMapCell(3, 1)
    private val PREVIEW_FOOTER = FooterState(
        DungeonProgress(DungeonFloor.F7, secretsPercent = 80.0, crypts = 5, mimicKilled = true),
        score = 300, secretsFound = 28, secretsKnown = true,
    )
}
