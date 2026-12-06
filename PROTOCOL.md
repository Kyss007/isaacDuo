# isaacDuo protocol (game ↔ app)

One TCP connection from the mod (client) to the app (server) on `127.0.0.1:19832`.
UTF-8, one message per line, fields separated by TAB. String fields never contain TAB or newlines.
The mod only sends a message when its fields changed. After every (re)connect or new run it re-sends everything.

When Isaac's process exits the OS closes the socket. The app treats a disconnect that isn't followed
by a reconnect within 4 s as "Isaac was closed" and shuts the bottom screen and itself down.

## Game → app

| Message | Fields | Notes |
|---|---|---|
| `HELLO` | protocol version (`2`) | first line after connecting |
| `RGON` | `1` \| `0` | whether REPENTOGON is running (needed to hide the HUD's active item/trinket icons) |
| `MODE` | `game` \| `menu` | `menu` on exit to the main menu |
| `SEED` | start seed string | |
| `PAUSE` | `0` \| `1` | |
| `FLOOR` | name, curse bitmask | `LevelCurse` bits |
| `TIME` | run time in seconds | sent once a second |
| `PICK` | coins, bombs, keys, goldenKey 0/1, goldenBomb 0/1 | |
| `STAT` | speed, tears/s, damage, range, shot speed, luck, devil %, angel %, planetarium % | 2 decimals; planetarium −1 without REPENTOGON |
| `ACT` | active item id, charge, battery charge | primary active slot |
| `ACT2` | active item id, charge, battery charge | Schoolbag (secondary) slot, id 0 = none |
| `POCK` | kind `card`\|`pill`\|`active`\|`none`, id, name | pocket slot 0 (`active` = pocket active item) |
| `TRNK` | trinket 0, trinket 1 | raw ids (golden flag `0x8000` kept) |
| `DEFC` | id, name, gfx file, quality, max charges, is-active 0/1 | collectible definition, sent once per id per connection |
| `DEFT` | id, name, gfx file | trinket definition (id without golden flag) |
| `MAP` | lost 0/1, current SafeGridIndex, rooms | rooms: `idx:shape:type:displayFlags:visited` joined by `,` |
| `DESC` | kind `c`\|`t`\|`k`\|`p`, id, name, source (`eid` or empty), quality (−1 = none), text | nearest describable pickup; `DESC none` when there isn't one. Text uses EID markup (`#` = new bullet, `{{...}}` tokens) |
| `EIDCOL` | `Name=RRGGBB` joined by `,` | EID's inline colors (sent on connect when EID is installed) |
| `EIDICO` | `Name=anim:frame:w:h:left:top` joined by `,` | EID inline icons drawn from `eid_inline_icons.anm2` |
| `ITEMS` | collectible ids joined by `,` | owned passives in pickup order |

## App → game

`use_active`, `swap_active` (Schoolbag), `use_pocket`, `drop_pocket`, `drop_trinket`, `drop_trinket1`, each on its own line. They're ignored while the game is paused.
"Use" presses the real button (`ACTION_ITEM` / `ACTION_PILLCARD`) for one game tick, so the game applies its own
rules (charges, special items, pocket actives). "Drop" calls `DropPocketItem` / `DropTrinket`.

## Dev builds only

With `DEV = true` in `mod/main.lua`, a `LUA<TAB>code` line runs `code` in the game and answers `LUARES<TAB>result`.
`tools/deploy-dev.sh` pushes such a build. `tools/devconsole.py` is the host side, used with
`adb reverse tcp:19832 tcp:19832` while the app is stopped. Never ship a DEV build. `tools/build-apk.sh` refuses to.
