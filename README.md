# Generic Skyblock Mod

[![downloads](https://img.shields.io/github/downloads/Generic-Skyblock-Inc/generic-skyblock-mod/total?style=for-the-badge&logo=github&label=downloads)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases)
[![latest release](https://img.shields.io/github/v/release/Generic-Skyblock-Inc/generic-skyblock-mod?style=for-the-badge&label=latest)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest)
![minecraft](https://img.shields.io/badge/minecraft-26.2%20%7C%2026.3-62B47A?style=for-the-badge)
[![license](https://img.shields.io/github/license/Generic-Skyblock-Inc/generic-skyblock-mod?style=for-the-badge)](LICENSE)
[![discord](https://img.shields.io/badge/discord-join-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/EnRekTRk8B)

[![download for 26.2](https://img.shields.io/badge/download-26.2-4A8CF7?style=for-the-badge&logo=github)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest/download/gsm-26.2.jar)
[![download for 26.3](https://img.shields.io/badge/download-26.3-4A8CF7?style=for-the-badge&logo=github)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest/download/gsm-26.3.jar)

---

## how to install

1. install **[fabric loader](https://fabricmc.net/use/installer/)** 0.19.5 or newer for your minecraft version
2. download the dependencies for your minecraft version

   | minecraft | fabric api | fabric language kotlin |
   |-----------|------------|------------------------|
   | 26.2 | [0.161.0+26.2 or newer](https://modrinth.com/mod/fabric-api/versions?g=26.2) | [1.13.10+kotlin.2.3.20 or newer](https://modrinth.com/mod/fabric-language-kotlin/versions) |
   | 26.3 | [0.162.0+26.3 or newer](https://modrinth.com/mod/fabric-api/versions?g=26.3) | [1.13.10+kotlin.2.3.20 or newer](https://modrinth.com/mod/fabric-language-kotlin/versions) |

3. download the mod for your minecraft version, **[26.2](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest/download/gsm-26.2.jar)** or **[26.3](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest/download/gsm-26.3.jar)**, older versions are on the [releases page](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases), or use **[generic-skyblock-loader](https://github.com/Generic-Skyblock-Inc/generic-skyblock-loader)** to auto update and hot reload in-game
4. put all downloaded `.jar` files into your `.minecraft/mods` folder
5. launch minecraft with the **fabric** profile, java 25 or newer is required

* press **right shift** or type `/gsm` to open the menu
* most features are off by default

## coming from another mod

`/gsm config import` brings your setup over from skyhanni, skyblocker, odin, noammaddons, nofrills, firmament, skyocean, feesh, skyblockaddons and sbo

* finds their configs in your instance, or drop files, folders or zips from another instance onto the window
* carries over settings, hud positions, shortcuts, hotkeys, inventory buttons and waypoints where the old mod has them
* only what was on in the old mod is imported, your other gsm settings stay as they are
* can turn off the features gsm took over in the old mods, only if you tick it
* `/gsm config undo` reverts it in the same session

## commands and keys

* right control opens the launcher, search features, warps and commands
* every command is under `/gsm`, `/gsm help` lists them all and `/gsm help wp` shows one
* `/gsm nav <npc>` draws a path to an npc
* `/gsm hud` lets you move hud widgets, turn them on or off and filter them by world
* `/gsm pv [name]` shows someones skyblock profile
* `/gsm wp edit` waypoint editor: groups, routes, import and export
* `/gsm remind 1h30m text` sets a reminder
* `/gsm routes` records and plays back dungeon secret routes
* `/gsm config` opens config transfer
  * `/gsm config import` imports your config from other skyblock mods
  * `/gsm config copy` copies a share code
  * `/gsm config paste` loads a share code or `config.json` from the clipboard
  * `/gsm config folder` opens the config folder
  * `/gsm config undo` undoes the last import in this session

### items

* r and u over an item show recipes and usages, f favourites, o toggles the item list, drag its left edge to resize
* recipes open in their own screen, + on a crafting recipe runs `/viewrecipe`, mouse back and forward buttons step through history
* f1 opens the wiki for the hovered item, bind market search to look it up in the bazaar or auction house

### wardrobe and pets

* bind `/eq` and `/loadout` in command hotkeys
* 1-9 equip slots in `/wardrobe`, `/eq` and `/loadout`
* 0, - and = equip slots 10-12 on the current loadout page
* close the wardrobe or loadouts with escape after equipping
* pet wheel highlights your pick in /pets, click it to summon

## building from source

```
./gradlew build
```

jars end up in `versions/<mc version>/build/libs`

## contributing

contributions are welcome, if you have a feature idea or found a bug

* open an **[issue](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/issues)** to suggest something or report a bug
* open a **[pull request](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/pulls)** to add or fix stuff
* ask questions or share ideas in the **[discord](https://discord.gg/EnRekTRk8B)**

## credits

* dungeon rooms and puzzle solutions from [odin](https://github.com/odtheking/Odin) (bsd 3-clause)
* glacite tunnel graph and repo data from [skyhanni-repo](https://github.com/hannibal002/SkyHanni-REPO) (mit)
* item, recipe and fairy soul data from [neu-repo](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO) (mit), downloaded at runtime
* ui drawn with [skija](https://github.com/HumbleUI/Skija) (apache 2.0), its native lib for your platform is downloaded from maven central on first launch into `.minecraft/gsm/natives`
* icons from [tabler icons](https://github.com/tabler/tabler-icons) (mit)
* fonts are adwaita sans and mono (ofl)
* license files are next to the assets in `src/main/resources/assets/gsm`

## repos

* [generic-skyblock-mod](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod) - minecraft fabric mod for 26.2 and 26.3
* [generic-skyblock-loader](https://github.com/Generic-Skyblock-Inc/generic-skyblock-loader) - preboot auto update loader jar
* [generic-skyblock-web](https://github.com/Generic-Skyblock-Inc/generic-skyblock-web) - website and api ([genericskyblockmod.com](https://genericskyblockmod.com))
* [generic-skyblock-bot](https://github.com/Generic-Skyblock-Inc/generic-skyblock-bot) - discord skyblock stats bot

## license

this project is licensed under the **[mit license](LICENSE)**
