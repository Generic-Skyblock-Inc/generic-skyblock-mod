# GSM config converter

Turns config files from other Skyblock mods into a Generic Skyblock Mod config: a `GSM1:` share code for
`/gsm config paste` and a `config.json`. Runs as a Discord bot or from the command line.

Reads SkyHanni, Skyblocker, Odin, NoammAddons, NoFrills, Firmament, SkyOcean, Feesh, SkyblockAddons and SBO.
Takes `.json`, `.jsonc`, `.json5` and a `.zip` of a mods config folder.

## Layout

- `convert/engine.ts` reads the files, runs the rules and checks every value against gsm's own settings
- `convert/sources/` has one file per mod: how to recognise its files and which setting goes where
- `convert/setups.ts` builds the shortcuts, hotkeys, inventory buttons and waypoint groups that ride along in the share code
- `convert/share.ts` makes the share code, same format as `ConfigShareCodec` in the mod
- `convert/run.ts` takes uploads, zips included, and returns the share code and `config.json`
- `convert/gsm-catalogue.json` is every gsm feature and setting, dumped from the mod
- `bot/` is the Discord bot: `/convert`, `/help` and files dropped in the convert channel
- `scripts/` has the command line converter, the gradle probe behind `catalogue` and `verify` and the recorder behind `reference`

## Bot

Node 22 or newer.

```
npm install
DISCORD_TOKEN=... CONVERT_CHANNEL_ID=... GUILD_ID=... npm start
```

`WELCOME_CHANNEL_ID` is optional, the bot posts and pins the how to there once. Without `GUILD_ID` the commands are
registered globally and can take a while to show. Dropping files in the channel needs the Message Content intent
switched on in the developer portal.

## Command line

```
npm run convert -- out path/to/odin-config.json path/to/skyblocker.zip --screen "2560x1440 gui 3"
```

Writes the share code, the `config.json` and a list of settings with no gsm match into `out`.

## Keeping it current

gsm's settings change often. After a mod update dump the catalogue again and run the tests, a rule pointing at a
setting that no longer exists fails them.

```
npm run catalogue
npm run reference
npm test
npm run typecheck
```

`npm run reference` writes the rule list and the recorded test cases into `src/test/resources/configimport` of the mod
checkout. The mod's own import is tested against them, so run it after changing a rule or the catalogue.

`npm run verify` imports every share code in `out` through the mod's own import and reports any value that did not
come back the same. Both commands run a gradle test in the mod checkout two folders up, `GSM_MOD_DIR` and
`GSM_MOD_VERSION` change that.

## How it decides

- Only settings whose meaning clearly matches are carried over
- Several mods are merged: a later file wins for the same setting, a gsm feature is on if any mod had it on
- Where gsm folds several features into one, only the parts that were on get switched on
- HUD positions and scale carry over. A HUD still at its mods default spot is skipped so gsm keeps its own placement
- Mods that store positions as a fraction of the screen or in window pixels need the window size, 1920x1080 at gui
  scale 2 unless the `screen` option says otherwise
- Scale is capped at gsm's 0.5 to 3
- Shortcuts, hotkeys, inventory buttons and waypoint groups in the share code replace the ones already in gsm
- `/gsm config paste` replaces the whole gsm config, `/gsm config undo` puts the old one back
