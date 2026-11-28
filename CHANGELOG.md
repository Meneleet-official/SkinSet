# Changelog

Release notes for GitHub Releases are cut from the section whose heading contains the tag's version number
(tag `v1.0.0` uses the section headed `## 1.0.0`).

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
- Lower latency: after upload the client polls its own signed profile from the session server and sends it to the
  server as a new `SIGNED_TEXTURES` frame (type 9, capability bit 2). The server checks the Mojang signature, the
  profile id and the texture host, then applies it at once. Server-side Mojang polling stays as a fallback with a
  faster schedule.
- `applied-cooldown-seconds` (default 4) in the Paper, Velocity and Fabric configs; the first change is instant.
- Velocity: signature checks run off the relay lock; unverified signed frames are not forwarded; an older fetch does
  not replace a newer signed pin.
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
- Languages translated for 1.0: see `docs/SPEC.md`; the rest fall back to English.

### Build and release

- Fabric Loom is pinned to the stable `1.19.4` (was `1.19-SNAPSHOT`).
- Gradle wrapper carries `distributionSha256Sum`; CI caches Gradle, pins every action by commit SHA and checks the
  four jars with `scripts/check_jars.sh`.
- Tag `v*` runs `release.yml`: four jars, `SHA256SUMS.txt`, GitHub Release, and Modrinth when `MODRINTH_TOKEN` and
  `MODRINTH_PROJECT_ID` are set.

### Not verified yet

Live runs on a real Paper, Velocity, Fabric and NeoForge server, and an upload with a real licensed account, are done
by hand before release: see `docs/RELEASE_CHECKLIST.md`.

## 1.0.0-alpha.1

First public test build.
