# isaacDuo

A Nintendo 3DS-style dual-screen setup for **The Binding of Isaac: Repentance / Repentance+** on the
**Retroid Pocket Duo**, played through **Droid Deck**.

- **Top screen:** the game with its normal HUD. Only the parts that moved to the bottom screen are hidden.
- **Bottom screen (touch):** map, coins/bombs/keys, active item, pocket item and trinkets (tap to use,
  hold to drop), stats and the description of the item you're standing next to.

> **Made with AI.** The code in this project was written by an AI assistant (Claude, by Anthropic),
> directed and tested on real hardware by me.

## Screenshots

| | |
|---|---|
| ![Cellar I boss fight with 2x2, L-room and narrow corridor map](screenshots/cellar-boss.png) | ![Flooded Caves II with L-room, Secret Room and full D6](screenshots/flooded-caves.png) |
| ![Caves I boss fight with Found HUD and Planetarium chance](screenshots/caves-boss.png) | ![Character select and bottom-screen menu mode](screenshots/menu.png) |

## Install

1. Download **`isaacDuo.apk`** from [Releases](../../releases/latest) and install it.
2. Open **isaacDuo**, allow **Overlay** and **Files**, then tap **Install / Update Isaac Mod**.
3. Tap **Copy Launch Option** and paste it into Droid Deck → Steam → Isaac → Properties → **Launch Options**.
4. Start Isaac. The first start shows the REPENTOGON setup once; click **Next** until it finishes.

The bottom screen opens automatically when you start Isaac and closes by itself when you quit. (You can also open or close it manually from **isaacDuo**.)

Optional: install [External Item Descriptions](https://steamcommunity.com/sharedfiles/filedetails/?id=836319872)
for full, colored item descriptions.

## How it works

The Isaac mod (`mod/`) sends what changed over a local network socket to the Android app (`app/`), which draws
the bottom screen. All game art is read from your own game files at runtime; none of it is included here.
Details: [PROTOCOL.md](PROTOCOL.md). Build: `tools/build-apk.sh` (Android SDK, no Gradle).

## Credits

- [REPENTOGON](https://github.com/TeamREPENTOGON/REPENTOGON) and its
  [Launcher](https://github.com/TeamREPENTOGON/Launcher) (GPL-2.0). The launcher is bundled unmodified.
- Archive reading is ported from [Gibbed.Rebirth](https://github.com/gibbed/Gibbed.Rebirth) (zlib license).
- [PixelMplus](https://github.com/itouhiro/PixelMplus) font (M+ FONT LICENSE).

See [THIRD_PARTY.md](THIRD_PARTY.md). isaacDuo itself is MIT licensed. Not affiliated with Nicalis or Edmund McMillen.
