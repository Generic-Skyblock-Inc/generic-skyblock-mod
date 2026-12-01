# generic skyblock mod

fabric client mod for hypixel skyblock
works on minecraft 26.2 and 26.3

## install

needs fabric loader, fabric api and fabric language kotlin
drop the jar for your version in the mods folder

## use

right shift or `/gsm` opens the menu
right control opens the launcher, search features, warps and commands
`/gsm hud` lets you move hud widgets and filter them by island
`/gsm pv [name]` shows someones skyblock profile
`/gsm wp` waypoints, groups, import and export
`/gsm config` opens config transfer
`/gsm config copy` copies a share code
`/gsm config paste` loads a share code or `config.json` from the clipboard
`/gsm config folder` opens the config folder
`/gsm config undo` undoes the last import in this session
`/gsm remind 1h30m text` sets a reminder
`/gsm routes` records and plays back dungeon secret routes
r and u over an item show recipes and usages, f favourites, o toggles the item list, drag its left edge to resize
recipes open in their own screen, + on a crafting recipe runs `/viewrecipe`, mouse back and forward buttons step through history
f1 opens the wiki for the hovered item, bind market search to look it up in the bazaar or auction house
bind `/eq` and `/loadout` in command hotkeys
1-9 equip slots in `/wardrobe`, `/eq` and `/loadout`
0, - and = equip slots 10-12 on the current loadout page
close the wardrobe or loadouts with escape after equipping
pet wheel highlights your pick in /pets, click it to summon
most features are off by default

museum overlay, party secrets and the profile viewer need your own hypixel api key, set it in the menu

## build

```
./gradlew build
```

jars end up in `versions/<mc version>/build/libs`

## credits

dungeon rooms and puzzle solutions from [odin](https://github.com/odtheking/Odin) (bsd 3-clause)
glacite tunnel graph and repo data from [skyhanni-repo](https://github.com/hannibal002/SkyHanni-REPO) (mit)
item, recipe and fairy soul data from [neu-repo](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO) (mit), downloaded at runtime
ui drawn with [skija](https://github.com/HumbleUI/Skija) (apache 2.0), its native lib for your platform is downloaded from maven central on first launch into `.minecraft/gsm/natives`
icons from [tabler icons](https://github.com/tabler/tabler-icons) (mit)
fonts are adwaita sans and mono (ofl)
license files are next to the assets in `src/main/resources/assets/gsm`
