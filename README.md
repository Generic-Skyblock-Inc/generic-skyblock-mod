# Generic Skyblock Mod

Open-source Fabric mod for Hypixel SkyBlock on Minecraft 26.2 and 26.3. It adds dungeon solvers, waypoints, HUD widgets, trackers and an in-game profile viewer, and it can import your config from eleven other SkyBlock mods.

[Website](https://genericskyblockmod.com) | [Features](https://genericskyblockmod.com/features) | [FAQ](https://genericskyblockmod.com/faq) | [Discord](https://discord.gg/EnRekTRk8B)

[![downloads](https://img.shields.io/github/downloads/Generic-Skyblock-Inc/generic-skyblock-mod/total?style=for-the-badge&logo=github&label=downloads)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases)
[![latest release](https://img.shields.io/github/v/release/Generic-Skyblock-Inc/generic-skyblock-mod?style=for-the-badge&label=latest)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest)
![minecraft](https://img.shields.io/badge/minecraft-26.2%20%7C%2026.3-62B47A?style=for-the-badge)
[![license](https://img.shields.io/github/license/Generic-Skyblock-Inc/generic-skyblock-mod?style=for-the-badge)](LICENSE)
[![discord](https://img.shields.io/badge/discord-join-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/EnRekTRk8B)

[![download](https://img.shields.io/badge/download-26.2%20%7C%2026.3-4A8CF7?style=for-the-badge&logo=github)](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest)

---

## Features

* **[Dungeons](https://genericskyblockmod.com/features/dungeons):** map, score, puzzle and terminal solvers, secret waypoints, splits and chest profit
* **[Secret routes](https://genericskyblockmod.com/features/secret-routes):** record your own route per room and play it back in any rotation
* **[Waypoints](https://genericskyblockmod.com/features/waypoints):** groups per island, ordered routes, and imports from Skytils, Skyblocker, Coleweight and Firmament
* **[Profile viewer](https://genericskyblockmod.com/features/profile-viewer):** skills, slayers, dungeons, inventories, pets and networth
* **[Item list and storage](https://genericskyblockmod.com/features/item-list):** recipes and usages, storage overlay, wardrobe keys and slot locking
* **[Mining](https://genericskyblockmod.com/features/mining):** Crystal Hollows map, commissions, powder, forge timers, mineshafts and a fossil solver
* **[HUD](https://genericskyblockmod.com/features/hud):** movable widgets, custom scoreboard, status bars and reminders
* **Farming and fishing:** pests, visitors, sea creatures, trophy fish and profit trackers
* **Combat and events:** slayers, Kuudra, bestiary, Diana, Hoppity, Bingo and Carnival
* **Economy and chat:** item value, Bazaar orders, Auction House menu, chat tabs and filters

254 features in total, each with its own toggle, and about half are on by default. The [full list](https://genericskyblockmod.com/features) shows every feature and its default.

## How to install

1. Install **[Fabric Loader](https://fabricmc.net/use/installer/)** 0.19.5 or newer for your Minecraft version.
2. Download the dependencies for your Minecraft version.

   | Minecraft | Fabric API | Fabric Language Kotlin |
   |-----------|------------|------------------------|
   | 26.2 | [0.161.0+26.2 or newer](https://modrinth.com/mod/fabric-api/versions?g=26.2) | [1.13.10+kotlin.2.3.20 or newer](https://modrinth.com/mod/fabric-language-kotlin/versions) |
   | 26.3 | [0.162.0+26.3 or newer](https://modrinth.com/mod/fabric-api/versions?g=26.3) | [1.13.10+kotlin.2.3.20 or newer](https://modrinth.com/mod/fabric-language-kotlin/versions) |

3. Download the mod for your Minecraft version from the **[latest release](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases/latest)**, `gsm-26.2-...jar` or `gsm-26.3-...jar`. Older versions are on the [releases page](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/releases). You can also use **[generic-skyblock-loader](https://github.com/Generic-Skyblock-Inc/generic-skyblock-loader)** to auto update and hot reload in game.
4. Put all the downloaded `.jar` files into your `.minecraft/mods` folder.
5. Launch Minecraft with the **Fabric** profile. Java 25 or newer is required.

Press **Right Shift** or type `/gsm` to open the menu.

## Coming from another mod

`/gsm config import` brings your setup over from SkyHanni, Skyblocker, Odin, NoammAddons, NoFrills, Firmament, SkyOcean, Feesh, SkyblockAddons, SBO and BlackAddons.

* It finds their configs in your instance. You can also drop files, folders or zips from another instance onto the window.
* It carries over settings, HUD positions, shortcuts, hotkeys, inventory buttons and waypoints where the old mod has them.
* Only what was on in the old mod is imported. Your other GSM settings stay as they are.
* It can turn off the features GSM took over in the old mods, but only if you tick that option.
* `/gsm config undo` reverts it in the same session.

The [import page](https://genericskyblockmod.com/import) lists what carries over from each mod.

## Commands and keys

* Right Control opens the launcher, where you can search features, warps and commands.
* Every command is under `/gsm`. `/gsm help` lists them all, and `/gsm help wp` shows one.

| Command | What it does |
|---------|--------------|
| `/gsm nav <npc>` | Draws a path to an NPC |
| `/gsm hud` | Moves HUD widgets, turns them on or off and filters them by world |
| `/gsm pv [name]` | Shows someone's SkyBlock profile |
| `/gsm wp edit` | Opens the waypoint editor with groups, routes, import and export |
| `/gsm remind 1h30m text` | Sets a reminder |
| `/gsm routes` | Records and plays back dungeon secret routes |
| `/gsm config` | Opens config transfer |
| `/gsm config import` | Imports your config from other SkyBlock mods |
| `/gsm config copy` | Copies a share code |
| `/gsm config paste` | Loads a share code or `config.json` from the clipboard |
| `/gsm config folder` | Opens the config folder |
| `/gsm config undo` | Undoes the last import in this session |

### Items

* R and U over an item show recipes and usages, F favorites it, and O toggles the item list. Drag the list's left edge to resize it.
* Recipes open in their own screen. The + on a crafting recipe runs `/viewrecipe`, and the back and forward mouse buttons step through history.
* F1 opens the wiki for the hovered item. Bind market search to look it up in the Bazaar or Auction House.

### Wardrobe and pets

* Bind `/eq` and `/loadout` in command hotkeys.
* 1-9 equip slots in `/wardrobe`, `/eq` and `/loadout`.
* 0, - and = equip slots 10-12 on the current loadout page.
* You can have the wardrobe or loadouts close with Escape after equipping.
* The pet wheel highlights your pick in `/pets`. Click it to summon.

## Building from source

```
./gradlew build
```

The jars end up in `versions/<mc version>/build/libs`.

## Contributing

Contributions are welcome, whether it's a feature idea or a bug you found.

* Open an **[issue](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/issues)** to suggest something or report a bug.
* Open a **[pull request](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod/pulls)** to add or fix something.
* Ask questions or share ideas in the **[Discord](https://discord.gg/EnRekTRk8B)**.

## Credits

* Dungeon rooms and puzzle solutions from [Odin](https://github.com/odtheking/Odin) (BSD 3-Clause)
* Glacite tunnel graph and repo data from [SkyHanni-REPO](https://github.com/hannibal002/SkyHanni-REPO) (MIT)
* Item, recipe and fairy soul data from [NEU-REPO](https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO) (MIT), downloaded at runtime
* Net worth rules from [SkyHelper-Networth](https://github.com/Altpapier/SkyHelper-Networth) (MIT), with [SkyHelper prices](https://github.com/SkyHelperBot/Prices) downloaded at runtime
* UI drawn with [Skija](https://github.com/HumbleUI/Skija) (Apache 2.0). Its native library for your platform is downloaded from Maven Central on first launch into `.minecraft/gsm/natives`
* Icons from [Tabler Icons](https://github.com/tabler/tabler-icons) (MIT)
* Fonts are Adwaita Sans and Mono (OFL)
* License files are next to the assets in `src/main/resources/assets/gsm`

## Repos

* [generic-skyblock-mod](https://github.com/Generic-Skyblock-Inc/generic-skyblock-mod): the Fabric mod for Minecraft 26.2 and 26.3
* [generic-skyblock-loader](https://github.com/Generic-Skyblock-Inc/generic-skyblock-loader): preboot auto update loader JAR
* [generic-skyblock-web](https://github.com/Generic-Skyblock-Inc/generic-skyblock-web): website and API ([genericskyblockmod.com](https://genericskyblockmod.com))
* [generic-skyblock-bot](https://github.com/Generic-Skyblock-Inc/generic-skyblock-bot): Discord bot for SkyBlock stats

## License

This project is licensed under the **[MIT license](LICENSE)**. It isn't affiliated with Hypixel, Mojang or Microsoft.
