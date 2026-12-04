# Changelog

Release notes for GitHub Releases are cut from the section whose heading contains the tag's version number
(tag `v1.0.0` uses the section headed `## 1.0.0`).

## 1.1.0

### Added

- Sync folder (Settings, Sync folder): pick any folder (cloud-synced, a USB stick, a folder the Modrinth App sandbox is
  allowed to use) and every game that uses it merges its library with one `skinset-library.zip` there, in the library
  backup format. It runs shortly after start, when the SkinSet window closes after a change, and on "Sync now". Syncing
  only adds, so a deleted look comes back from the other games. Fabric and NeoForge.

### Fixed

- Opening the SkinSet window now selects the look that is worn, not the one clicked last time.
- A cape chosen on the Capes tab no longer comes back after a look brings its own cape: the saved choice is cleared, and
  the old `activeOptifineCape` setting can no longer turn into the worn cape at the next launch.
- "No cape" works on an offline account (it only takes the client-side cape off, instead of failing at Mojang).
- A cape put on by a look no longer stays on the player after that cape is deleted.
- An account cape worn from the wheel is shown even if no cape screen was opened first.
- The cape hook now has a late priority, so the cape chosen in SkinSet is the last word for the local player over other
  mods' default-priority hooks on `PlayerInfo.getSkin`.
- The mannequin is clipped to its stage panel (and to its own slot on the title and pause screens): a resource pack's
  oversized player model can no longer draw over the card grid, the buttons or the background.

### Known issues

- Entity Texture Features can draw its own OptiFine cape layer over the player (its skin editor has a cape setting).
  SkinSet cannot override that layer; set the cape to "Vanilla" in ETF.
- With some resource packs the mannequin may still show oversized or misplaced parts inside its stage. This was not
  reproduced with FA+Player on Entity Model Features 3.3.12 and Entity Texture Features 7.2.6.
- Not verified on live servers, with a real licensed account, or in the Modrinth App sandbox.

## 1.0.1

### Fixed

- The text field on the Import screen was invisible (it was moved above the top of the window), so a name, UUID, link
  or path could not be typed in view. Fabric and NeoForge.

Paper and Velocity plugins are unchanged apart from the version number. Live servers and a real licensed account are
still not verified.

## 1.0.0

Platforms: Fabric and NeoForge (client and server), Paper and Velocity plugins, Minecraft 26.3.

### Summary

- Seamless skin refresh on servers, without reconnect, on Paper, Fabric, NeoForge and Velocity. The protocol gains
  `CAPS` and `REFRESH` frames; old clients and servers keep working.
- Skin refresh without flicker for observers with SkinSet; observers without the mod are updated in per-tick slices,
  always shown the player again, and get the riding links resent (no falling out of boats). Paper restores riding
  after `setPlayerProfile` (reflection, with a Bukkit fallback). Not verified live.
- SkinsRestorer skip/override handling.
- `/skinset hide` and `/skinset show`.
- Refreshing a skin no longer respawns the player for observers with SkinSet (the client swaps the skin in place), and a
  player in a boat or on a mount stays seated for everyone on Fabric and NeoForge (passengers are sent again after the
  re-add for observers without the mod). Paper: `setPlayerProfile` hides and shows the player itself, so a flicker (and,
  for the player himself, leaving a vehicle) may remain; not verified live.
- Permissions `skinset.share` and `skinset.admin`.
- Library file locking and merge; the Crafty key moved out of `config`.
- Stricter PNG validation.
- Keyboard navigation and screen-reader narration.
- Library backup: the whole library (looks, folders, tags, favourites, capes) exports to one zip and restores from it
  (Settings, or drop the zip on the window). A restore only adds.
- Right click on a look opens a context menu (wear, edit, favourite, wheel, duplicate, save PNG, delete), also with the
  Menu key or Shift+F10. Right click no longer opens the editor. Several marked looks get their own menu.
- Config buttons: Mod Menu on Fabric, and the config button in the NeoForge mod list.
- Responsive layout fixes.
- Translations for 19 languages (machine translated).
- Release tooling.

### What other players see

- Players with SkinSet see each other's looks at once (`SHARE` / `REMOTE`).
- After you apply a skin the server asks Mojang for it and shows it to players without SkinSet, with no rejoin and no
  kick. The client says honestly what happened: nobody can update it (`no_server`), only SkinSet players see it now
  (`relay_only`), the server is waiting for Mojang (`waiting`), everyone sees it (`shown`), Mojang has not given it out
  yet (`gave_up`), or the server is offline-mode (`not_possible`).
- Offline-mode servers: players without SkinSet cannot see a new skin (a hard limit, no third-party signing service).
- Server side: Mojang polling goes through one shared gate (1 request per second, longer wait after a 429), the
  cooldown survives a rejoin, a rate-limited SHARE is delivered later instead of dropped, `Png` checks are strict.
  Velocity passes `REFRESH` through and keeps the new profile when a player moves between servers. SkinsRestorer on
  Paper is left alone.
- Protocol version stays 1: only new frame types (`CAPS`, `REFRESH`), old clients and servers keep working together.

### Seamless refresh: own player and latency

- Own player: the client resets its cached view of itself when the server sends a player info update or remove for
  it, and on `REFRESH SHOWN`, so your own skin changes at once (`skinset.client.refresh.mixins.json`, optional mixins).
- Lower latency: after upload the client fetches its own signed profile from Mojang and sends it to the
  server as a new `SIGNED_TEXTURES` frame (type 9, capability bit 2). The server checks the Mojang signature, the
  profile id and the texture host, then applies it at once. Server-side Mojang polling stays as a fallback with a
  faster schedule.
- The client reads the expected skin, model and cape from the answer to the upload (and to a cape change) and takes
  the first signed profile that shows them, without fetching the profile before the upload. If the answer cannot be
  read, it waits for the profile to change instead.
- Besides the session server it asks through the game's own join check (`join` and `hasJoined`, at most twice per
  Wear, only on a SkinSet server that takes signed textures or has not answered yet). The access token goes to
  Mojang only.
- The log gets one line with the source (`join` or `session`) and the milliseconds since the upload, or one line on
  timeout. How much faster this is has not been measured: not verified with a real account.
- `applied-cooldown-seconds` (default 4) in the Paper and Velocity configs, and `appliedCooldownSeconds` in
  `skinset-server.json` on Fabric and NeoForge; the first change is instant.
- Velocity: signature checks run off the relay lock; unverified signed frames are not forwarded; an older fetch does
  not replace a newer signed pin.
- HELLO is sent even with "share looks" off, so the server can answer with CAPS and take APPLIED and the signed profile.
  Looks are not sent, and looks received from others are dropped.
- The library and the cape list are never written without their file lock: the change stays pending, is retried while
  the game runs and on exit, and a restore reports that it could not write instead of claiming success.
- A repeated HELLO gets the other players' looks again from the server, with growing waits per player (10, 30, then
  60 seconds, reset after a quiet minute or a rejoin). The Velocity proxy no longer resends them on its own.
- After APPLIED the client waits for REFRESH for at most 405 seconds; a later answer is ignored.
- Mojang fetches are bounded: the session profile request has 15 seconds for the whole transfer, no redirects and a
  64 KiB body cap; the public keys request has 10 seconds. After three failed key fetches in a row the log gets one
  warning, and signed profiles are refused until the keys load.
- Not verified on a live server yet: session server latency and cache, rate limits for client polling, Paper's own
  player update, Velocity profile across server switches, the real key endpoint format.

### Reliability

- The library survives two running games, a corrupt index and a missing PNG; writes are atomic with a `.bak`.
- Upload retries wait for `Retry-After` and are bounded; a second "Apply" during an upload is no longer lost.
- Cape downloads follow redirects only to known hosts; the Crafty key moved out of `config`.
- Mixins fail soft on a Minecraft patch instead of crashing the launch.

### Interface

- Keyboard navigation and screen-reader narration for the grid, menus, pickers, sliders and the accent picker.
- Copy diagnostics button (versions, session status, last error, no token).
- Card polish: a card lifts on hover, a green tick marks the worn look (on wide enough cards), the wheel badge is faint unless the card is
  hovered or selected, and a first-run line explains double click and right click. The footer has "Import…".
- Who will see it: the Wear button tooltip says who will see the look (everyone, SkinSet players only, after a rejoin).
- Layout fixes on small and large windows: one section bar on list screens, search in the top bar, the folder path in
  the section row, cards and rows stretch with the window.
- Languages translated for 1.0: see `docs/SPEC.md`; the rest fall back to English.

### Build and release

- Game test parts `menu`, `cards` and `backup` run alone with `SKINSET_GAMETEST_ONLY`. `SKINSET_GAMETEST_LANG` picks the
  language of the screenshots (default `ru_ru`).
- Fabric Loom is pinned to the stable `1.19.4` (was `1.19-SNAPSHOT`).
- Gradle wrapper carries `distributionSha256Sum`; CI caches Gradle, pins every action by commit SHA and checks the
  four jars with `scripts/check_jars.sh`.
- Tag `v*` runs `release.yml`: four jars, `SHA256SUMS.txt`, GitHub Release, and Modrinth when `MODRINTH_TOKEN` and
  `MODRINTH_PROJECT_ID` are set.

### Not verified yet

Live runs on a real Paper, Velocity, Fabric and NeoForge server, and an upload with a real licensed account, are done
by hand before release: see `docs/RELEASE_CHECKLIST.md`. The library export and restore, the context menu, and the
Mod Menu and NeoForge config buttons are checked by hand there too (native file dialogs, the buttons, the screenshots).

## 1.0.0-alpha.1

First public test build.
