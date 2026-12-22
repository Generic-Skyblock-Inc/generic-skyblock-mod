# Firmament -> gsm

Checked against Firmament at 196afd4 (2026-11-21).
Files read: `config/firmament/<feature>.json` (one flat file per feature), `config/firmament/storage/macros.json` and `storage/inventory-buttons.json`.
The layout is unchanged in the current source. Profile data (`profiles/<uuid>/`), `backups/` and the old layout backup `config/firmament-legacy-config-<time>/` are not read. The legacy backup was read before and is now skipped.
181 settings in the current source, 80 feed gsm, 101 have no gsm equivalent.

How Firmament differs from the other mods:
- many features have no on/off switch, they run when a key is bound or a time is above 0 (slot lock, slot bind, peek chat, copy keys, macros, inventory buttons, pristine tracker, chat waypoints). gsm imports them but "Turn Off in Old Mods" can only flip a `true`, so these stay active in Firmament
- a setting that is only a preference of such a feature (`peek-chat-scroll`, `only-inv`, `show-index`) is imported but never flipped in Firmament

## Chat

- Copy Chat (copy-chat.copy-chat): mapped -> chat_tools, chat_tools.copy_right_click
- Chat Links
  - image-enabled: mapped -> chat_tools, chat_tools.image_preview
  - allowed-hosts: mapped -> chat_tools.image_hosts
  - links-enabled: not mapped: gsm doesnt make plain links clickable
  - allow-all-hosts: not mapped: gsm always uses the host list
  - position: not mapped: gsm draws the preview at the cursor
- Auto Completions
  - warp-complete: mapped -> command_completions
  - warp-is: not mapped: gsm doesnt rewrite /warp is
- Quick Commands
  - dh: newly mapped -> shortcuts, shortcuts.warp_commands. off still adds dh to shortcuts.disabled_defaults
  - join: not mapped: gsm has /f7 style shortcuts, no /join <floor>
- Party Commands (enable, cooldown, ignore-own): not mapped: gsm answers !coords but has no !warp, !pt or !allinv, turning it off in Firmament would lose those

## Misc

- Fixes
  - peek-chat: mapped -> chat_tools, chat_tools.peek_key
  - peek-chat-scroll: mapped -> chat_tools.peek_scroll. fixed: not flipped in Firmament
  - hide-mob-effects: mapped -> no_render, no_render.inventory_effects
  - hide-potion-effects-hud: mapped -> no_render, no_render.status_effects
  - disable-hurt-cam: mapped -> no_render, no_render.hurt_cam
  - hide-recipe-book: mapped -> no_render, no_render.recipe_book_button
  - auto-sprint (keybinding, underwater, hud toggle, hud): not mapped: gsm has no auto sprint
  - player-skins, hide-slot-highlights, hide-off-hand: not mapped: no equivalent
- HUD
  - day-count, fps-count, ping-count: mapped -> system_info_hud with show_day, show_fps, show_ping. show_tps, show_coords and show_facing go off, Firmament has no such counter
  - the three hud positions: mapped -> system_info_hud.system_hud, taken from a counter that is on
- Fairy Souls (fairy-souls.show): mapped -> fairy_souls, newly mapped -> fairy_souls.show_found (Firmament outlines found souls too). found soul data is per profile and not carried

## Inventory

- Storage Overlay
  - always-replace: mapped -> storage_overlay
  - rows: mapped -> storage_overlay.columns
  - scroll-speed: mapped -> storage_overlay.scroll_speed
  - inverse-scroll, retain-scroll: fixed -> storage_overlay.invert_scroll, keep_scroll, only carried as on when always-replace is on. before, they were turned off in Firmament with gsm's overlay off
  - outline-active-page (and colour), inactive-page-tooltips, height, padding, margin, block-item-scrolling, highlight-search-results (and colour): not mapped: no matching setting
- Slot Locking
  - lock: mapped -> slot_lock, slot_lock.lock_key
  - bind: mapped -> slot_binding, slot_binding.bind_key (skipped when it is the same key as lock)
  - lock-uuid: mapped -> item_protection.protect_key
  - lock-bind, require-quick-move, bind-render, bind-only-in-inv, multi-bind, hunting-box, drop-in-dungeons, drop-message, drop-sound: not mapped: no matching setting
  - locked slots, bound slots and locked items are per profile and not carried
- Inventory Buttons
  - buttons: carried into gsm's buttons, turns inventory_buttons on. gigantic buttons and SkyBlock id or skull icons are not carried
  - only-inv: mapped -> inventory_buttons.only_inventory. fixed: not flipped in Firmament, that made Firmament's buttons show in every menu
  - hover-text: not mapped: no matching setting
- Wardrobe Keybinds: mapped -> wardrobe_keybinds, equip_1 to equip_9, next_page, previous_page, prevent_unequip (allow-unequipping inverted)
  - change-page: not mapped: no matching setting
- Missing Enchantments
  - enabled: mapped -> tooltip_info, tooltip_info.missing_enchants
  - show-missing-enchantments (key): mapped -> tooltip_info.missing_on_shift, on for shift, off when unbound
  - show-upgradable-enchantments, show-conflicting-enchantments: not mapped: no equivalent
- Lore Timers
  - show: mapped -> tooltip_info, tooltip_info.countdown_ends
  - show-creation: fixed -> item_value_tooltip.obtained_date, only carried as on when the price tooltip is on too
  - format: not mapped: no matching setting
- Price Data
  - enable-always: mapped -> item_value_tooltip
  - enable-keybind: mapped -> item_value_tooltip.only_on_shift
  - avg-lowest-bin-days: mapped -> item_value_tooltip.avg_bin
  - stack-size-keybind: newly mapped -> item_value_tooltip.stack_total off when unbound. a bound key stays at gsm's default, gsm has no hold key for it
  - bz-price-type: not mapped: no matching setting
- Save Cursor Position: mapped -> input_tweaks, input_tweaks.save_cursor, input_tweaks.cursor_window
- Item Rarity Cosmetics
  - background: mapped -> item_rarity
  - background-hotbar: fixed -> item_rarity.hotbar, only carried as on when background is on
- Item Hotkeys (global-trade-interface): mapped -> search_overlay.market_lookup_key, newly mapped -> search_overlay on with auction_house and bazaar sign search off. before, the key was set on a feature that stayed off
- Pets
  - highlight-pet: mapped -> pet_extras.active_highlight, fixed: also turns pet_extras on
  - pet-overlay: mapped -> pet_hud
  - pet-overlay-hud: mapped -> pet_hud.hud
  - pet-overlay-hud-style: not mapped: no matching setting
- Junk Highlighter (regex, highlight): not mapped: no equivalent

## Items

- Etherwarp Overlay
  - etherwarp-overlay: mapped -> teleport_overlay
  - cube, wireframe: mapped -> teleport_overlay.box_style
  - cube-colour: mapped -> teleport_overlay.color, teleport_overlay.fill_alpha
  - cube-colour-fail: mapped -> teleport_overlay.fail_color
  - only-show-while-sneaking, cube-colour-tooclose, cube-colour-toofar, failure-text: not mapped: no matching setting
- Block Zapper Overlay: not mapped: no equivalent
- Bonemerang Overlay: not mapped: no equivalent

## Mining

- Commissions (highlight-completed): mapped -> commission_waypoints.highlight_done, fixed: turns commission_waypoints on with the waypoints and the in progress highlight off. before, it was turned off in Firmament with the gsm feature off
- Pickaxe Info
  - ability-cooldown: mapped -> pickaxe_ability, pickaxe_ability.crosshair_cooldown
  - ability-cooldown-toast: mapped -> pickaxe_ability, pickaxe_ability.ready_alert
  - fuel-bar: mapped -> pickaxe_ability, pickaxe_ability.fuel_bar
  - ability-colour: mapped -> pickaxe_ability.crosshair_color
  - disable-in-dungeons, show-on-tools, ability-scale: not mapped: no matching setting
- Pristine Profit
  - timeout above 0: mapped -> gemstone_tracker
  - fine-gemstones: mapped -> gemstone_tracker.sell_as
  - position: mapped -> gemstone_tracker.gemstone_hud
- Waypoints
  - temp-waypoint-duration above 0: mapped -> waypoints, waypoints.read_chat, waypoints.chat_lifetime
  - show-index: mapped -> waypoints.number_points. fixed: not flipped in Firmament
  - skip-to-nearest, reset-order-on-swap: not mapped: no matching setting
  - saved waypoint sets: not carried: they have no island and some are relative to the player

## Garden

- Composter (no-more-noises): mapped -> composter_menu.mute_composter_sounds, fixed: turns composter_menu on with the price overlay off. before, it was turned off in Firmament with the gsm feature off

## Events

- Diana
  - ancestral-spade: mapped -> diana, diana.spade_guess
  - nearby-waypoints: mapped -> diana, diana.burrow_waypoints
  - ancestral-teleport: mapped -> diana.warp_key
- Carnival
  - bombs-solver: mapped -> carnival.fruit_solver, fixed: also turns carnival on
  - tutorials: not mapped: no equivalent
- Century Raffle (highlight-cake-players): not mapped: gsm highlights raffle tasks, not players
- Anniversary (shiny-pigs, pig-hud): not mapped: no equivalent

## Integrations, meta and dev

- Custom SkyBlock Textures (11 settings): not mapped: gsm is not a texture pack loader
- Jade Integration, Developer Capes: not mapped: no equivalent
- Power User
  - show-item-id: mapped -> item_data_copy, item_data_copy.id_in_tooltip
  - copy-item-id, copy-lore, copy-nbt-data, copy-skull-texture: mapped -> item_data_copy with copy_id_key, copy_lore_key, copy_data_key, copy_skull_key
  - the other 11 (exports, entity data, slot numbers, copy title and so on): not mapped: no equivalent
- configconfig, developer, repo: ignored, they are Firmament's own menu, dev and repo settings

## Storage files

- macros.json: single key command actions -> gsm command hotkeys, turns command_hotkeys on. key sequences, modifier combos and wheels are not carried
- inventory-buttons.json: see Inventory Buttons
- waypoints.json: not carried, see Waypoints

## Importing with other mods

- the three "one part of a gsm feature" mappings (composter, commissions, item hotkey) write the other parts of that feature as off. when another mod in the same import also maps those parts, the mod read last wins. if that leaves a part off, the other mod's switch is not turned off, so nothing is lost
