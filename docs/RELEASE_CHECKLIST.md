# Release checklist

Steps only a person can do (accounts, a real server, eyes on screenshots). Agents prepared everything else.
Tick a box only after you saw it with your own eyes.

## Build state

- [x] Loom: stable `1.19.4` exists on maven.fabricmc.net (checked 2026-11-16, plugin marker
      `net.fabricmc.fabric-loom` resolves), so `gradle.properties` pins `loom_version=1.19.4`. The build is
      reproducible. If you ever go back to a `-SNAPSHOT`, record "not reproducible until Loom releases" here and in
      `CHANGELOG.md`.
- [x] `distributionSha256Sum` of `gradle-9.8.2-bin.zip` is in `gradle-wrapper.properties` (value from
      `https://services.gradle.org/distributions/gradle-9.8.2-bin.zip.sha256`). Update it with every wrapper bump.
- [x] CI actions are pinned by commit SHA with the version in a comment. SHAs came from `git ls-remote` against the
      official `github.com/actions/*` and `github.com/gradle/actions` repositories (annotated tag peeled with `^{}`).
      To bump: `git ls-remote https://github.com/<owner>/<repo>.git refs/tags/<tag> refs/tags/<tag>^{}` and take the
      `^{}` line when it exists, else the plain one.
- [ ] `./gradlew build`, `./gradlew -p neoforge build`, then `bash scripts/check_jars.sh` is green. The check also
      fails when `.omc/` tool state sits inside `src/**/resources` (it did on 2026-11-16: remove those folders first).
- [ ] Version set to `1.0.0+mc26.3` in `gradle.properties` (last step, after everything else) and the
      `## 1.0.0` section of `CHANGELOG.md` is final.

## Decisions (yours)

- [ ] `LICENSE` name (`Meneleet-official`) vs authors (`meneleet, macronux`). Suggestion:
      `Copyright (c) 2026 meneleet, macronux`. Agents do not touch `LICENSE`.
- [ ] Languages to translate for 1.0 (19 proposed in the plan); the rest stay English.
- [ ] SkinsRestorer on Paper: default `skip` (do not overwrite foreign textures). Confirm.
- [ ] Mojang polling schedule after U2: keep, or thin out to about 1 request per 30-60 s per profile.
- [ ] E-mail to Crafty (`robert@crafty.gg`) before the public release (SPEC, assumption 6).

## U1 - real licensed account (R1)

Use "Copy diagnostics" if anything fails; the log must never contain a token.

- [ ] Apply a skin: "Applied", the skin shows on minecraft.net, restart the game: no duplicate in the library.
- [ ] Same for a cape.
- [ ] Press Apply five times in a row: a wait is visible on 429, the log has no token.

## U2 - live relay, two clients (R0)

Helpers: `scripts/live/paper-server.ps1`, `scripts/live/two-clients.md`.

- [ ] Paper, `online-mode=true`: A has SkinSet, B is vanilla. A applies a skin: B sees it within about 1-3 minutes, A
      gets the `shown` notice.
- [ ] Same on a Fabric server and on a NeoForge server (mod installed on the server).
- [ ] On Paper: does `setPlayerProfile` close SkinSet's open screen for A?
- [ ] Write down the real Mojang delay and whether a 429 happened (it decides `WAIT_SECONDS`).
- [ ] Real account, a server with SkinSet: after each Wear (skin only, cape set, cape removed) read in A's client log
      `Signed profile sent to the server: source join|session, N ms after the upload` (or the `none sent` timeout
      line) and write down the source and the time. Never verified live. Then switch servers right after a Wear: the
      login must not fail with "Failed to verify username". No token, name or UUID in these lines.

## U3 - Velocity

Helper: `scripts/live/velocity.ps1` (proxy and two Paper backends).

- [ ] A Paper backend gets `APPLIED` without `HELLO` and can send the client `REFRESH`.
- [ ] Change skin, move to the other backend: the new skin stays.
- [ ] `skinset.share` works without a permissions plugin.

## U4 - live Paper 26.3 and NeoForge client (R5)

- [ ] Every screen from SPEC opens (one screenshot each); the button, the key K and the channel work on the NeoForge
      client.

## U5 - screenshots (R8)

- [ ] Open the folder prepared from the `sizes` game-test part: windows 640x360 to 2560x1440, GUI scale 1-4,
      languages en, ru, de. Note problem frames here:

## U6 - publishing (R7)

- [ ] First push; the CI run is green (the xvfb steps have never run yet).
- [ ] GitHub: secret `MODRINTH_TOKEN` and variable `MODRINTH_PROJECT_ID` (Settings, Secrets and variables, Actions).
      Without them `release.yml` skips Modrinth and still makes the GitHub Release.
- [ ] Tag: `git tag v1.0.0` then `git push origin v1.0.0`. The tag number must prefix the version (`1.0.0+mc26.3`).
- [ ] Check the Release: four jars and `SHA256SUMS.txt`; `sha256sum -c SHA256SUMS.txt` passes after download.
- [ ] Modrinth page: an honest "what other players see" section and a short GIF; four versions (fabric, neoforge,
      paper, velocity) for 26.3.

## U7 - manual checks for the 2026-11-28 changes

Only a person can see these: native file dialogs, the mod loader's buttons, a real mouse. Nothing here is verified yet.

- [ ] Settings, Backup: "Export library…" opens the native save dialog; the zip holds `skinset-library.json`,
      `skins/` and `capes/`, and no keys or settings.
- [ ] "Restore from file…" opens the native open dialog; the confirm text counts match what is added; after the
      restore, a second restore of the same file adds nothing ("already in your library").
- [ ] Dropping a backup zip on the SkinSet window restores it; dropping a skin pack zip still imports it as a pack.
- [ ] Fabric with Mod Menu: the config button opens SkinSet settings.
- [ ] NeoForge: the config button in the mod list opens SkinSet settings.
- [ ] Scrollbar: drag the thumb in the settings list and in the looks grid; the wheel scrolls both.
- [ ] Context menu: right click, the Menu key and Shift+F10 open it for the selected look; Ctrl+click several looks and
      check the multi-select menu; Esc closes it.
- [ ] Sync folder, two game folders: choose the same folder in both; add a look in one, close the SkinSet window, then
      "Sync now" in the other; the look appears once (no duplicate), `skinset-library.zip` and `.bak` are in the folder.
- [ ] Sync folder in a sandboxed Modrinth App instance with the folder allowed in the launcher's sandbox settings: the
      sandbox hint shows; after a restart the sync at start still works without choosing the folder again. Without the
      folder allowed, after a restart the status names the sandbox as the likely reason and nothing retries in a loop.
- [ ] Sync folder missing: unplug the USB stick (or rename the folder); the status says the folder cannot be found, no
      folder is created, the log has one line for it.
- [ ] Modrinth screenshots re-shot in en_us: run `SKINSET_GAMETEST_LANG=en_us ./gradlew runClientGameTest` (or the parts
      `menu`, `cards`, `backup`, `sizes`) and look at the frames, then replace the Modrinth ones.
