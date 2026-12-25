package dev.gsm.features.general.profileviewer

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.HypixelSkills
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.economy.ItemValueRules
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.MenuCards
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.DropdownPopup
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.world.entity.player.PlayerSkin

internal enum class ProfilePage(val label: String) {
    OVERVIEW("Overview"),
    SKILLS("Skills"),
    SLAYERS("Slayers"),
    DUNGEONS("Dungeons"),
    COLLECTIONS("Collections"),
    INVENTORY("Inventory"),
    PETS("Pets"),
    NETWORTH("Networth"),
    LOADOUTS("Loadouts"),
    MINING("Mining"),
    GARDEN("Garden"),
    RIFT("Rift"),
    RECENT("Recent"),
}

internal class ProfileViewerScreen(
    load: ProfileLoad,
    private val prices: () -> PriceService.Snapshot,
    private val repository: () -> NeuRepoIndex?,
    rules: () -> ItemValueRules,
    private val overview: OverviewLayout,
    private val recent: RecentProfiles,
    private val lookup: (String) -> Unit,
    private val refresh: (String) -> Unit,
    catalog: () -> NetworthCatalog? = { null },
    skills: () -> HypixelSkills? = { null },
) : GsmSkijaScreen("Profile Viewer", null) {
    constructor(
        load: ProfileLoad,
        prices: () -> PriceService.Snapshot,
        repository: () -> NeuRepoIndex?,
        rules: () -> ItemValueRules,
        overview: OverviewLayout,
        lookup: (String) -> Unit,
    ) : this(load, prices, repository, rules, overview, ProfileViewer.recent, lookup, lookup)

    private data class HitTarget(val box: UiRect, val action: () -> Unit)

    var load: ProfileLoad = load
        set(value) {
            field = value
            views.clear()
            profileIndex = 0
            inventoryPage = 0
            collectionCategory = null
            profileDropdown = null
            profileOptionLabels = emptyList()
            avatarYaw = 0f
            editingOverview = false
            itemSearch.replace("")
            markedItem = null
            contentScroll.reset()
            if (!searchInput.active) searchInput.replace(value.name)
            nameError = null
        }

    private val views = ProfileViewCache(catalog, skills, rules)
    private val playerModel = ProfilePlayerModel()
    private val overlay = ProfileOverlayQueue()
    private val searchInput = UiTextInput(load.name)
    private val itemSearch = UiTextInput()
    private val itemFinder = ProfileItemSearch()
    private val contentScroll = UiScroll()
    private val hits = ArrayList<HitTarget>()

    internal var page = ProfilePage.OVERVIEW
        private set
    private var profileIndex = 0
    private var inventoryKind = InventoryKind.INVENTORY
    private var inventoryPage = 0
    private var inventoryPageCount = 0
    private var markedItem: ItemLocation? = null
    private var dungeonFilter = DungeonFloorFilter.ALL
    private var collectionCategory: String? = null
    private var petSort = PetSort.RARITY
    private var showArmor = true
    private var editingOverview = false
    private var avatarYaw = 0f
    private var draggingAvatar = false
    private var lastDragX = 0f
    private var spinnerAngle = 0f
    private var nameError: String? = null

    private var profileDropdown: DropdownPopup? = null
    private var profileOptionLabels: List<String> = emptyList()
    private var dropdownBox = UiRect(0f, 0f, 0f, 0f)
    private var profileBtnBox = UiRect(0f, 0f, 0f, 0f)
    private var searchBox = UiRect(0f, 0f, 0f, 0f)
    private var itemSearchBox = UiRect(0f, 0f, 0f, 0f)
    private var lookupBtnBox = UiRect(0f, 0f, 0f, 0f)
    private var refreshBtnBox = UiRect(0f, 0f, 0f, 0f)
    private var editBtnBox = UiRect(0f, 0f, 0f, 0f)
    private var closeBtnBox = UiRect(0f, 0f, 0f, 0f)
    private var retryCardBtnBox = UiRect(0f, 0f, 0f, 0f)
    private var avatarBox = UiRect(0f, 0f, 0f, 0f)
    private var contentViewport = UiRect(0f, 0f, 0f, 0f)

    override fun uiScale(): Float {
        val fit = minOf(
            (minecraft.window.width - 40f) / FRAME_WIDTH,
            (minecraft.window.height - 40f) / FRAME_HEIGHT,
        )
        return minOf(menuScale() * 1.16f, fit).coerceAtLeast(0.25f)
    }

    override fun init() {
        if (load is ProfileLoad.Failed) searchInput.active = true
    }

    internal fun selectPage(next: ProfilePage) {
        if (page == next) return
        page = next
        editingOverview = false
        itemSearch.active = false
        contentScroll.reset()
    }

    internal fun toggleOverviewEditing() {
        editingOverview = !editingOverview
    }

    internal fun selectInventoryKind(kind: InventoryKind) {
        inventoryKind = kind
        inventoryPage = 0
        markedItem = null
        contentScroll.reset()
    }

    internal fun openItem(at: ItemLocation) {
        selectInventoryKind(at.kind)
        inventoryPage = at.page
        markedItem = at
        itemSearch.active = false
        itemSearch.replace("")
    }

    private fun currentView(): ProfileView? {
        val ready = load as? ProfileLoad.Ready ?: return null
        val data = ready.loaded.profiles.getOrNull(profileIndex) ?: return null
        return views.get(data, ready.loaded.collections, prices(), repository())
    }

    private fun currentSkin(): PlayerSkin {
        val uuid = (load as? ProfileLoad.Ready)?.loaded?.player?.uuid
        return playerModel.skin(uuid, load.name)
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        spinnerAngle = (spinnerAngle + seconds * 270f) % 360f
        overlay.reset()
        hits.clear()
        avatarBox = UiRect(0f, 0f, 0f, 0f)
        retryCardBtnBox = UiRect(0f, 0f, 0f, 0f)
        profileBtnBox = UiRect(0f, 0f, 0f, 0f)
        dropdownBox = UiRect(0f, 0f, 0f, 0f)
        editBtnBox = UiRect(0f, 0f, 0f, 0f)
        itemSearchBox = UiRect(0f, 0f, 0f, 0f)
        inventoryPageCount = 0

        val screen = UiRect(0f, 0f, uiWidth, uiHeight)
        val frameW = minOf(FRAME_WIDTH, screen.w - 16f).coerceAtLeast(0f)
        val frameH = minOf(FRAME_HEIGHT, screen.h - 16f).coerceAtLeast(0f)
        val frame = UiRect((screen.w - frameW) / 2f, (screen.h - frameH) / 2f, frameW, frameH)
        val sidebarW = minOf(SIDEBAR_WIDTH, frame.w * 0.26f).coerceAtLeast(152f)
        val sidebar = UiRect(frame.x, frame.y, sidebarW, frame.h)
        val main = UiRect(sidebar.right, frame.y, (frame.w - sidebarW).coerceAtLeast(0f), frame.h)
        val header = UiRect(main.x, main.y, main.w, HEADER_HEIGHT)
        val bodyArea = UiRect(main.x, header.bottom, main.w, (main.h - header.h).coerceAtLeast(0f))
        contentViewport = bodyArea

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.clipped(frame.inset(draw.hairline), UiTheme.frameRadius - draw.hairline) {
            draw.fill(sidebar, UiTheme.frame)
        }
        draw.rule(sidebar.right, frame.y, frame.bottom, UiTheme.divider)
        draw.divider(main.x, main.right, header.bottom, UiTheme.divider)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        val repo = repository()
        val view = currentView()
        val skin = currentSkin()
        val popupOpen = profileDropdown != null

        draw.withHoverSuppressed(popupOpen) {
            drawSidebar(draw, sidebar, view, repo, skin)
            drawHeader(draw, header, view, repo)
            drawBody(draw, bodyArea, view, repo, skin, seconds)
        }

        val dropdown = profileDropdown
        if (dropdown != null && profileBtnBox.w > 0f) {
            dropdownBox = dropdown.draw(draw, profileBtnBox, screen, minWidth = profileBtnBox.w)
            overlay.occlusions += dropdownBox
        } else {
            overlay.skijaTooltip?.let { tip ->
                draw.tooltip(tip, screen)
                ProfileDraw.tooltipBox(tip, draw.mouseX, draw.mouseY, screen)?.let { overlay.occlusions += it }
            }
        }
    }

    override fun extractOverUi(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, scale: Float) {
        overlay.extract(graphics, playerModel, mouseX, mouseY, scale)
    }

    private fun drawSidebar(draw: UiDraw, sidebar: UiRect, view: ProfileView?, repo: NeuRepoIndex?, skin: PlayerSkin) {
        val pad = 10f
        val innerW = sidebar.w - pad * 2f
        val x = sidebar.x + pad
        var y = sidebar.y + pad

        val sbLevel = view?.data?.skyBlockLevel
        val identityH = if (sbLevel != null) 66f else 60f
        val identity = UiRect(x, y, innerW, identityH)
        draw.outlined(identity, UiTheme.panel, UiTheme.divider, UiTheme.cardRadius)
        val faceSize = 36f
        val faceOuter = UiRect(identity.x + 9f, identity.y + if (sbLevel != null) 11f else 12f, faceSize, faceSize)
        val levelColor = sbLevel?.let(ProfileColors::skyBlockLevel) ?: UiTheme.outline
        draw.outlined(faceOuter, UiTheme.input, ColorUtil.withAlpha(levelColor, 0xAA), 6f)
        overlay.face(skin, faceOuter.inset(2.5f))

        val infoX = faceOuter.right + 9f
        val infoW = (identity.right - infoX - 8f).coerceAtLeast(0f)
        draw.text(load.name, infoX, identity.y + 19f, UiTheme.text, 13.5f, maxWidth = infoW, strong = true)

        var badgeX = infoX
        if (sbLevel != null) {
            val lvlPill = ProfileDraw.pill(draw, badgeX, identity.y + 39f, "Lvl ${ProfileText.level(sbLevel)}", levelColor, size = 9.5f, mono = true, strong = true)
            badgeX = lvlPill.right + 4f
            val frac = sbLevel - kotlin.math.floor(sbLevel)
            ProfileDraw.progressBar(draw, UiRect(identity.x + 9f, identity.bottom - 8f, identity.w - 18f, 3f), frac, levelColor)
        } else {
            val subText = when (load) {
                is ProfileLoad.Loading -> "Loading"
                is ProfileLoad.Failed -> "Unavailable"
                is ProfileLoad.Ready -> "SkyBlock"
            }
            draw.text(subText, infoX, identity.y + 39f, UiTheme.muted, 11f, maxWidth = infoW)
        }
        val modeLabel = view?.data?.gameMode?.let(ProfileParser::gameModeLabel)
        if (modeLabel != null && badgeX + 34f <= identity.right - 6f) {
            val modeColor = ProfileColors.gameMode(view.data.gameMode)
            ProfileDraw.pill(draw, badgeX, identity.y + 39f, modeLabel, modeColor, size = 9f)
        } else if ((view?.data?.coopSize ?: 1) > 1 && badgeX + 36f <= identity.right - 6f) {
            ProfileDraw.pill(draw, badgeX, identity.y + 39f, "Co-op", UiTheme.secondary, bgAlpha = 0x20, borderAlpha = 0x45, size = 9f)
        }
        y += identityH + 8f

        val ready = load as? ProfileLoad.Ready
        if (ready != null && view != null) {
            val profiles = ready.loaded.profiles
            val switcher = UiRect(x, y, innerW, 30f)
            profileBtnBox = switcher
            val canSwitch = profiles.size > 1
            val hovered = canSwitch && draw.hovered(switcher)
            draw.outlined(
                switcher,
                if (hovered) UiTheme.hover else UiTheme.raised,
                if (profileDropdown != null) UiTheme.accent else if (hovered) UiTheme.edge else UiTheme.outline,
                UiTheme.controlRadius,
            )
            val modeIcon = ProfileIcons.gameMode(view.data.gameMode, repo)
            val labelStart = if (modeIcon != null) {
                overlay.item(modeIcon, UiRect(switcher.x + 8f, switcher.cy - 8f, 16f, 16f), iconSize = 14f)
                switcher.x + 28f
            } else {
                draw.icon(UiIcon.USERS, switcher.x + 15f, switcher.cy, UiTheme.secondary, 13f)
                switcher.x + 28f
            }
            val rightReserve = if (canSwitch) 22f else 10f
            draw.text(view.data.label, labelStart, switcher.cy, UiTheme.text, 12f, maxWidth = (switcher.right - labelStart - rightReserve).coerceAtLeast(0f), strong = true)
            if (canSwitch) {
                draw.chevron(switcher.right - 12f, switcher.cy, if (profileDropdown != null) Direction.UP else Direction.DOWN, if (hovered) UiTheme.text else UiTheme.secondary)
            }
            y += switcher.h + 12f
        }

        draw.divider(x, x + innerW, y, UiTheme.divider)
        y += 10f

        val navAvailable = (sidebar.bottom - pad - y).coerceAtLeast(0f)
        val navRowH = minOf(36f, ((navAvailable - (ProfilePage.entries.size - 1) * NAV_GAP) / ProfilePage.entries.size).coerceAtLeast(24f))
        for ((index, entry) in ProfilePage.entries.withIndex()) {
            val navEnabled = view != null || entry == ProfilePage.RECENT
            val row = UiRect(x, y, innerW, navRowH)
            val selected = entry == page && navEnabled
            val hovered = navEnabled && draw.hovered(row)
            when {
                selected -> draw.outlined(row, UiTheme.accent(0x22), ColorUtil.withAlpha(UiTheme.accent, 0x55), UiTheme.controlRadius)
                hovered -> draw.fill(row, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.controlRadius)
            }
            val iconBox = UiRect(row.x + 8f, row.cy - 11f, 22f, 22f)
            draw.fill(
                iconBox,
                if (selected) UiTheme.accent(0x28) else if (hovered) UiTheme.selected else UiTheme.raised,
                5f,
            )
            overlay.item(ProfileIcons.page(entry, view, repo), iconBox, iconSize = 15f)
            val textColor = when {
                !navEnabled -> ColorUtil.withAlpha(UiTheme.muted, 0x80)
                selected -> UiTheme.text
                hovered -> UiTheme.text
                else -> UiTheme.secondary
            }
            draw.text(entry.label, iconBox.right + 8f, row.cy, textColor, 13f, maxWidth = (row.right - iconBox.right - 26f).coerceAtLeast(0f), strong = selected)
            if (index < NUMBER_KEYS) draw.textRight("${index + 1}", row.right - 9f, row.cy, if (selected) UiTheme.accent else ColorUtil.withAlpha(UiTheme.muted, 0x80), 10.5f, mono = true)
            if (navEnabled) hits += HitTarget(row) { selectPage(entry) }
            y += navRowH + NAV_GAP
        }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect, view: ProfileView?, repo: NeuRepoIndex?) {
        val pad = 14f
        val controlH = 28f
        val cy = header.cy
        var right = header.right - pad

        closeBtnBox = UiRect(right - controlH, cy - controlH / 2f, controlH, controlH)
        draw.close(closeBtnBox)
        right = closeBtnBox.x - 6f

        refreshBtnBox = UiRect(right - controlH, cy - controlH / 2f, controlH, controlH)
        val refreshHover = draw.hovered(refreshBtnBox)
        if (refreshHover) draw.fill(refreshBtnBox, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.controlRadius)
        draw.icon(UiIcon.RESET, refreshBtnBox.cx, refreshBtnBox.cy, if (refreshHover) UiTheme.text else UiTheme.secondary, 14f)
        if (refreshHover) overlay.skijaTooltip = "Refresh profile"
        right = refreshBtnBox.x - 6f

        if (page == ProfilePage.OVERVIEW && view != null) {
            editBtnBox = UiRect(right - controlH, cy - controlH / 2f, controlH, controlH)
            val editHover = draw.hovered(editBtnBox)
            when {
                editingOverview -> draw.outlined(editBtnBox, UiTheme.accent(0x28), ColorUtil.withAlpha(UiTheme.accent, 0x80), UiTheme.controlRadius)
                editHover -> draw.fill(editBtnBox, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.controlRadius)
            }
            draw.icon(
                if (editingOverview) UiIcon.CHECK else UiIcon.SETTINGS,
                editBtnBox.cx, editBtnBox.cy,
                if (editingOverview) UiTheme.accent else if (editHover) UiTheme.text else UiTheme.secondary,
                14f,
            )
            if (editHover) overlay.skijaTooltip = if (editingOverview) "Done" else "Edit overview"
            right = editBtnBox.x - 6f
        }

        val lookupLabel = if (load is ProfileLoad.Failed && load.name.equals(searchInput.value.trim(), ignoreCase = true)) "Retry" else "Lookup"
        val lookupW = (SkijaFonts.measureWidth(lookupLabel, 12.5f, strong = true) + 22f).coerceAtLeast(62f)
        lookupBtnBox = UiRect(right - lookupW, cy - controlH / 2f, lookupW, controlH)
        draw.primaryButton(lookupBtnBox, lookupLabel)
        right = lookupBtnBox.x - 6f

        val searchW = minOf(196f, (header.w * 0.34f)).coerceAtLeast(110f)
        searchBox = UiRect(right - searchW, cy - controlH / 2f, searchW, controlH)
        searchInput.draw(draw, searchBox, placeholder = "Player name", icon = true)
        if (nameError != null) draw.border(searchBox, UiTheme.error, UiTheme.controlRadius)

        val titleLeft = header.x + pad
        val titleRight = searchBox.x - 14f
        val summary = if (editingOverview) "click a card to show or hide it" else view?.let { ProfilePages.summary(page, it) }.orEmpty()
        MenuCards.title(draw, page.label, summary, titleLeft, cy, titleRight)
    }

    private fun drawBody(draw: UiDraw, bodyArea: UiRect, view: ProfileView?, repo: NeuRepoIndex?, skin: PlayerSkin, seconds: Float) {
        val error = nameError
        if (error != null) {
            drawCenteredStatus(draw, bodyArea, error, "enter a valid minecraft username (1-16 letters, numbers or _)", isError = true, showRetry = false)
            return
        }
        if (page == ProfilePage.RECENT) {
            drawRecent(draw, bodyArea, seconds)
            return
        }
        when (val state = load) {
            is ProfileLoad.Loading -> {
                val card = UiRect(bodyArea.cx - 160f, bodyArea.cy - 64f, 320f, 128f)
                draw.outlined(card, UiTheme.raised, UiTheme.divider, UiTheme.panelRadius)
                ProfileDraw.spinner(draw, card.cx, card.y + 42f, 16f, spinnerAngle)
                draw.centered("Loading ${state.name}", UiRect(card.x + 12f, card.y + 70f, card.w - 24f, 22f), UiTheme.text, 14f, strong = true)
                draw.centered("fetching skyblock profiles", UiRect(card.x + 12f, card.y + 92f, card.w - 24f, 18f), UiTheme.muted, 11.5f)
            }
            is ProfileLoad.Failed -> {
                drawCenteredStatus(draw, bodyArea, state.message, "could not load profile for ${state.name}", isError = true, showRetry = true)
            }
            is ProfileLoad.Ready -> {
                if (view == null) {
                    drawCenteredStatus(draw, bodyArea, "No SkyBlock profiles", "${state.name} has no public skyblock profiles", isError = false, showRetry = false)
                    return
                }
                if (page == ProfilePage.INVENTORY && itemSearch.value.isBlank()) {
                    val inv = view.inventories[inventoryKind] as? InventoryView.Pages
                    inventoryPageCount = inv?.pages?.size ?: 0
                }
                drawScrolled(draw, bodyArea, seconds) { content, clip ->
                    val ctx = ProfilePageContext(
                        draw = draw,
                        overlay = overlay,
                        view = view,
                        repo = repo,
                        skin = skin,
                        content = content,
                        clip = clip,
                        scrollOffset = contentScroll.offset,
                        avatarYaw = avatarYaw,
                        showArmor = showArmor,
                        dungeonFilter = dungeonFilter,
                        collectionCategory = collectionCategory,
                        inventoryKind = inventoryKind,
                        inventoryPage = inventoryPage,
                        petSort = petSort,
                        itemSearch = itemSearch,
                        foundItems = if (page == ProfilePage.INVENTORY) itemFinder.find(view, itemSearch.value) else null,
                        markedItem = markedItem,
                        overview = overview,
                        editingOverview = editingOverview,
                        addHit = { box, action -> addHit(box, clip, action) },
                        setAvatarBox = { avatarBox = it },
                        setItemSearchBox = { itemSearchBox = visiblePart(it, clip) },
                        onToggleArmor = { showArmor = !showArmor },
                        onDungeonFilter = {
                            dungeonFilter = it
                            contentScroll.reset()
                        },
                        onCollectionCategory = {
                            collectionCategory = it
                            contentScroll.reset()
                        },
                        onInventoryKind = ::selectInventoryKind,
                        onInventoryPage = {
                            inventoryPage = it.coerceAtLeast(0)
                            contentScroll.reset()
                        },
                        onFindItem = ::openItem,
                        onPetSort = {
                            petSort = it
                            contentScroll.reset()
                        },
                        onOpen = { destination ->
                            destination.inventory?.let(::selectInventoryKind)
                            selectPage(destination.page)
                        },
                    )
                    when (page) {
                        ProfilePage.OVERVIEW -> ProfilePages.drawOverview(ctx)
                        ProfilePage.SKILLS -> ProfilePages.drawSkills(ctx)
                        ProfilePage.SLAYERS -> ProfilePages.drawSlayers(ctx)
                        ProfilePage.DUNGEONS -> ProfilePages.drawDungeons(ctx)
                        ProfilePage.COLLECTIONS -> ProfilePages.drawCollections(ctx)
                        ProfilePage.INVENTORY -> ProfilePages.drawInventory(ctx)
                        ProfilePage.PETS -> ProfilePages.drawPets(ctx)
                        ProfilePage.NETWORTH -> ProfilePages.drawNetworth(ctx)
                        ProfilePage.LOADOUTS -> ProfileLoadoutPage.draw(ctx)
                        ProfilePage.MINING -> ProfileMiningPage.draw(ctx)
                        ProfilePage.GARDEN -> ProfileGardenPage.draw(ctx)
                        ProfilePage.RIFT -> ProfileRiftPage.draw(ctx)
                        ProfilePage.RECENT -> 0f
                    }
                }
            }
        }
    }

    private fun drawRecent(draw: UiDraw, bodyArea: UiRect, seconds: Float) = drawScrolled(draw, bodyArea, seconds) { content, clip ->
        ProfileRecentPage.draw(
            RecentPageContext(
                draw = draw,
                overlay = overlay,
                recent = recent,
                now = System.currentTimeMillis(),
                content = content,
                clip = clip,
                scrollOffset = contentScroll.offset,
                skin = { playerModel.skin(it.uuid, it.name) },
                addHit = { box, action -> addHit(box, clip, action) },
                onOpen = lookup,
                onClear = {
                    recent.clear()
                    contentScroll.reset()
                },
            ),
        )
    }

    private fun drawScrolled(draw: UiDraw, bodyArea: UiRect, seconds: Float, page: (content: UiRect, clip: UiRect) -> Float) {
        val padX = 14f
        val padY = 12f
        val content = UiRect(bodyArea.x + padX, bodyArea.y + padY, (bodyArea.w - padX * 2f - UiScroll.CONTENT_GUTTER).coerceAtLeast(0f), (bodyArea.h - padY * 2f).coerceAtLeast(0f))
        val clip = bodyArea.inset(1f)
        var totalHeight = 0f
        draw.clipped(clip) { totalHeight = page(content, clip) }
        contentScroll.layout(bodyArea, totalHeight + padY * 2f, seconds, trackInset = 8f)
        contentScroll.draw(draw)
    }

    private fun addHit(box: UiRect, clip: UiRect, action: () -> Unit) {
        hits += HitTarget(visiblePart(box, clip), action)
    }

    private fun visiblePart(box: UiRect, clip: UiRect): UiRect {
        val left = maxOf(box.x, clip.x)
        val top = maxOf(box.y, clip.y)
        return UiRect(left, top, (minOf(box.right, clip.right) - left).coerceAtLeast(0f), (minOf(box.bottom, clip.bottom) - top).coerceAtLeast(0f))
    }

    private fun drawCenteredStatus(draw: UiDraw, bodyArea: UiRect, title: String, subtitle: String, isError: Boolean, showRetry: Boolean) {
        val h = if (showRetry) 144f else 112f
        val card = UiRect(bodyArea.cx - 180f, bodyArea.cy - h / 2f, 360f, h)
        draw.outlined(card, UiTheme.raised, if (isError) ColorUtil.withAlpha(UiTheme.error, 0x60) else UiTheme.divider, UiTheme.panelRadius)
        val iconCircle = UiRect(card.cx - 16f, card.y + 18f, 32f, 32f)
        val tint = if (isError) UiTheme.error else UiTheme.muted
        draw.outlined(iconCircle, ColorUtil.withAlpha(tint, 0x22), ColorUtil.withAlpha(tint, 0x60), 16f)
        draw.icon(if (isError) UiIcon.CLOSE else UiIcon.USERS, iconCircle.cx, iconCircle.cy, tint, 14f)
        draw.centered(title, UiRect(card.x + 14f, card.y + 58f, card.w - 28f, 22f), if (isError) UiTheme.error else UiTheme.text, 14f, strong = true)
        draw.centered(subtitle, UiRect(card.x + 14f, card.y + 82f, card.w - 28f, 18f), UiTheme.muted, 11.5f)
        if (showRetry) {
            retryCardBtnBox = UiRect(card.cx - 48f, card.bottom - 38f, 96f, 26f)
            draw.primaryButton(retryCardBtnBox, "Retry")
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = toUi(event.x())
        val y = toUi(event.y())
        val button = event.button()

        val dropdown = profileDropdown
        if (dropdown != null) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT && dropdownBox.contains(x, y)) {
                dropdown.optionAt(x, y)?.let { picked ->
                    val index = profileOptionLabels.indexOf(picked)
                    if (index >= 0) selectProfile(index)
                }
                profileDropdown = null
                return true
            }
            profileDropdown = null
            if (profileBtnBox.contains(x, y)) return true
        }

        if (button == InputConstants.MOUSE_BUTTON_RIGHT && profileBtnBox.contains(x, y)) {
            cycleProfile(-1)
            return true
        }
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false

        if (searchBox.contains(x, y)) {
            searchInput.focus(x, UiTextInput.content(searchBox, icon = true))
            itemSearch.active = false
            searchInput.active = true
            return true
        }
        searchInput.active = false
        if (itemSearchBox.contains(x, y)) {
            itemSearch.focus(x, UiTextInput.content(itemSearchBox, icon = true))
            return true
        }
        itemSearch.active = false

        when {
            closeBtnBox.contains(x, y) -> onClose()
            lookupBtnBox.contains(x, y) -> submitName()
            refreshBtnBox.contains(x, y) -> submitRefresh()
            editBtnBox.contains(x, y) -> toggleOverviewEditing()
            retryCardBtnBox.contains(x, y) -> submitRefresh()
            profileBtnBox.contains(x, y) -> toggleProfileDropdown()
            contentScroll.click(x, y) -> Unit
            avatarBox.contains(x, y) -> {
                draggingAvatar = true
                lastDragX = x
            }
            else -> {
                val target = hits.lastOrNull { it.box.contains(x, y) } ?: return false
                target.action()
            }
        }
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (draggingAvatar) {
            avatarYaw += (x - lastDragX) * 1.15f
            lastDragX = x
            return true
        }
        return contentScroll.drag(y)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val wasDragging = draggingAvatar
        draggingAvatar = false
        return wasDragging || contentScroll.release()
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val px = toUi(x)
        val py = toUi(y)
        val dropdown = profileDropdown
        if (dropdown != null && dropdownBox.contains(px, py)) {
            dropdown.scroll(scrollY)
            return true
        }
        if (contentScroll.wheel(px, py, scrollY)) return true
        if (page == ProfilePage.INVENTORY && inventoryPageCount > 1 && contentViewport.contains(px, py) && scrollY != 0.0) {
            inventoryPage = (inventoryPage + if (scrollY > 0) -1 else 1).coerceIn(0, inventoryPageCount - 1)
            return true
        }
        return false
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        val dropdown = profileDropdown
        if (dropdown != null) {
            when {
                event.isEscape -> profileDropdown = null
                key == InputConstants.KEY_UP -> dropdown.move(-1)
                key == InputConstants.KEY_DOWN -> dropdown.move(1)
                event.isConfirmation -> {
                    val idx = profileOptionLabels.indexOf(dropdown.focusedOption)
                    if (idx >= 0) selectProfile(idx)
                    profileDropdown = null
                }
                else -> return false
            }
            return true
        }
        if (event.hasControlDown() && key == InputConstants.KEY_F) {
            val (chosen, other) = if (itemSearchBox.w > 0f) itemSearch to searchInput else searchInput to itemSearch
            other.active = false
            chosen.selectAll()
            return true
        }
        if (itemSearch.active) return itemSearchKey(event)
        if (searchInput.active) {
            when {
                event.isConfirmation -> {
                    searchInput.active = false
                    submitName()
                }
                event.isEscape || key == InputConstants.KEY_TAB -> searchInput.active = false
                else -> {
                    val before = searchInput.value
                    if (searchInput.key(event)) {
                        if (before != searchInput.value) nameError = null
                        return true
                    }
                    return false
                }
            }
            return true
        }
        if (editingOverview && event.isEscape) {
            editingOverview = false
            return true
        }
        if (load is ProfileLoad.Failed && event.isConfirmation) {
            submitRefresh()
            return true
        }
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        if (load is ProfileLoad.Ready) {
            when (key) {
                in InputConstants.KEY_1 until InputConstants.KEY_1 + NUMBER_KEYS -> {
                    selectPage(ProfilePage.entries[key - InputConstants.KEY_1])
                }
                InputConstants.KEY_TAB -> {
                    val next = ProfileLayout.cycle(page.ordinal, if (event.hasShiftDown()) -1 else 1, ProfilePage.entries.size)
                    selectPage(ProfilePage.entries[next])
                }
                InputConstants.KEY_LEFT, InputConstants.KEY_RIGHT -> {
                    val step = if (key == InputConstants.KEY_LEFT) -1 else 1
                    if (page == ProfilePage.INVENTORY && inventoryPageCount > 1 && !event.hasShiftDown()) {
                        inventoryPage = (inventoryPage + step).coerceIn(0, inventoryPageCount - 1)
                        contentScroll.reset()
                    } else cycleProfile(step)
                }
                InputConstants.KEY_UP, InputConstants.KEY_DOWN, InputConstants.KEY_PAGEUP, InputConstants.KEY_PAGEDOWN -> {
                    val amount = if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN) 1.5 else 6.0
                    val dir = if (key == InputConstants.KEY_UP || key == InputConstants.KEY_PAGEUP) amount else -amount
                    contentScroll.wheel(contentViewport.cx, contentViewport.cy, dir)
                }
                else -> return super.keyPressed(event)
            }
            return true
        }
        return super.keyPressed(event)
    }

    private fun itemSearchKey(event: KeyEvent): Boolean {
        when {
            event.isConfirmation || event.key() == InputConstants.KEY_TAB -> itemSearch.active = false
            event.isEscape -> {
                itemSearch.replace("")
                itemSearch.active = false
                contentScroll.reset()
            }
            else -> return editItemSearch { itemSearch.key(event) }
        }
        return true
    }

    private fun editItemSearch(edit: () -> Boolean): Boolean {
        val before = itemSearch.value
        val handled = edit()
        if (before != itemSearch.value) contentScroll.reset()
        return handled
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (itemSearch.active) return editItemSearch { itemSearch.type(event) }
        if (!searchInput.active) return false
        if (searchInput.value.length >= MAX_NAME_LENGTH) return true
        val before = searchInput.value
        if (!searchInput.type(event)) return false
        if (searchInput.value.length > MAX_NAME_LENGTH) searchInput.replace(searchInput.value.take(MAX_NAME_LENGTH))
        if (before != searchInput.value) nameError = null
        return true
    }

    override fun removed() {
        searchInput.active = false
        itemSearch.active = false
        draggingAvatar = false
        contentScroll.release()
        super.removed()
    }

    private fun toggleProfileDropdown() {
        val ready = load as? ProfileLoad.Ready ?: return
        val profiles = ready.loaded.profiles
        if (profiles.size <= 1) return
        if (profileDropdown != null) {
            profileDropdown = null
            return
        }
        val labels = profiles.mapIndexed { index, profile ->
            val lvl = profile.skyBlockLevel?.let { ", Lvl ${ProfileText.level(it)}" }.orEmpty()
            val suffix = if (profiles.count { it.label == profile.label } > 1) " #${index + 1}" else ""
            "${profile.label}$suffix$lvl"
        }
        profileOptionLabels = labels
        profileDropdown = DropdownPopup(labels) { labels.getOrElse(profileIndex) { "" } }
    }

    private fun selectProfile(index: Int) {
        val count = (load as? ProfileLoad.Ready)?.loaded?.profiles?.size ?: return
        if (index !in 0 until count) return
        profileIndex = index
        inventoryPage = 0
        markedItem = null
        collectionCategory = null
        contentScroll.reset()
    }

    private fun cycleProfile(step: Int) {
        val count = (load as? ProfileLoad.Ready)?.loaded?.profiles?.size ?: return
        selectProfile(ProfileLayout.cycle(profileIndex, step, count))
    }

    private fun submitName() {
        val name = searchInput.value.trim()
        if (ProfileNames.valid(name)) {
            nameError = null
            lookup(name)
        } else {
            nameError = "Enter a valid player name"
            searchInput.active = true
        }
    }

    private fun submitRefresh() {
        val name = searchInput.value.trim().ifEmpty { load.name }
        if (ProfileNames.valid(name)) {
            nameError = null
            refresh(name)
        } else {
            nameError = "Enter a valid player name"
            searchInput.active = true
        }
    }

    private companion object {
        const val FRAME_WIDTH = 880f
        const val FRAME_HEIGHT = 532f
        const val HEADER_HEIGHT = 48f
        const val SIDEBAR_WIDTH = 188f
        const val NAV_GAP = 2f
        const val NUMBER_KEYS = 9
        const val MAX_NAME_LENGTH = 16
    }
}
