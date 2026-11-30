# generic skyblock mod

its a very cool mod

fabric client mod for hypixel skyblock
works on minecraft 26.2 and 26.3

## install

needs fabric loader, fabric api and fabric language kotlin
drop the jar for your version in the mods folder

## use

right shift or `/gsm` opens the menu
`/gsm hud` lets you move hud stuff around
`/gsm pv [name]` shows someones skyblock profile
`/gsm wp` waypoints, groups, import and export
`/gsm config` copy, paste and presets for your config
`/gsm remind 1h30m text` sets a reminder
`/gsm routes` records and plays back dungeon secret routes
**R** and **U** over an item show recipes and usages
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
