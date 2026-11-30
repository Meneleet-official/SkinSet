# SkinSet

A clean in-game skin manager for Minecraft 26.3. No accounts, ads or telemetry.

- **Mod** for Fabric (`skinset-fabric-<version>+mc26.3.jar`) and NeoForge (`skinset-neoforge-<version>+mc26.3.jar`).
- **Servers:** with the mod on the server (Fabric or NeoForge) or the plugin on a Paper server (`skinset-paper-<version>+mc26.3.jar`),
  players who have SkinSet see each other's skins at once. The server component also shows a skin a player has just applied to
  their account to everyone, also players without the mod, within about a minute and without a rejoin (online-mode servers,
  or behind a proxy that forwards Mojang ids). SkinSet never reconnects or kicks anyone to do this.
- **Proxy:** the plugin on a Velocity proxy (`skinset-velocity-<version>+mc26.3.jar`) does the same across every server of
  the network. See [Velocity](#velocity).

## Platforms

| Platform | Artifact | What it does |
|---|---|---|
| Fabric client | `skinset-fabric` | the skin manager; sends and shows looks |
| NeoForge client | `skinset-neoforge` | the same (no 3D Skin Layers or Entity Model Features support yet) |
| Fabric server | `skinset-fabric` (same jar) | relays looks; shows a new account skin to everyone without a rejoin |
| NeoForge server | `skinset-neoforge` (same jar) | the same |
| Paper | `skinset-paper` | the same, through the Paper API |
| Velocity | `skinset-velocity` | relays across the whole network; passes the refresh result on |

| Who sees your new skin, without a rejoin | Online-mode server (or proxy forwarding Mojang ids) | Offline-mode server |
|---|---|---|
| Players with SkinSet | yes, at once (any server with a SkinSet component) | yes, at once |
| Players without the mod | yes, once Mojang hands out the new skin (seconds to about a minute) | no: a vanilla client only draws another player's skin when Mojang has signed it, so it cannot be shown to them |
| Any server without a SkinSet component | no, after a rejoin; the client says so honestly | no, after a rejoin |

None of this has been run on a live server yet; the list of what is not verified is in [docs/SPEC.md](docs/SPEC.md).

The settings screen opens from the config button of Mod Menu (Fabric) or from the config button in the NeoForge mod list.
Right click on a look opens its menu (wear, edit, favourite, quick-switch wheel, duplicate, save PNG, delete); the Menu key
and Shift+F10 do the same for the selected look.

## Library backup

Settings, section Backup: **Export library…** writes the whole library to one zip (`skinset-library.json`, `skins/` and
`capes/`), with the looks, folders, tags, favourites and capes. **Restore from file…**, or dropping the zip on the SkinSet
window, adds what is missing; nothing is deleted or replaced. The zip holds no keys, settings or account state. A restore
puts the saved order back only inside the folders it creates. Details: [docs/SPEC.md](docs/SPEC.md).

## How the seamless refresh works

After you put on a look, the client uploads the skin to your Mojang account and tells the server (`APPLIED`, no data).
Your client then polls your own signed profile from Mojang's session server and, as soon as the skin has changed, sends
it to the server (`SIGNED_TEXTURES`). The server checks the signature against Mojang's public keys, the profile's UUID and
the texture host, then swaps your profile and shows you to everyone again, at once. Until that signed profile arrives,
the server polls Mojang itself on a faster schedule as a fallback. Your own client also resets its cached view of you, so
your own player shows the new skin too. You stay connected the whole time. The server tells your client what it can do
(`CAPS`) and how it ended (`REFRESH`), and SkinSet shows that as a toast. Limits: at most one request to Mojang per second
per server, at least 10 seconds between signed applies, and a cooldown between applies of `applied-cooldown-seconds`
(4 seconds by default; the key is `applied-cooldown-seconds` in the Paper and Velocity configs, and `appliedCooldownSeconds` in `skinset-server.json` for Fabric and NeoForge; the first change is instant). Mojang itself keeps
its answer for about a minute. If Mojang does not hand out the new skin in time ("gave up"), players without the mod see
it after your next rejoin. This is implemented but not yet verified on a live server.

## Permissions and commands

| | Default | |
|---|---|---|
| `skinset.share` | everyone | lets the player share their look through SkinSet (Paper; on Velocity it only counts when not set to false) |
| `skinset.admin` | operators | `/skinset hide <player>` and `/skinset show <player>`: hides a player's look from everyone, or lets it show again |

## SkinsRestorer

SkinsRestorer swaps skins too. On Paper, SkinSet leaves the skins to it by default (`skinsrestorer: skip` in `config.yml`):
it does not replace the player's profile while SkinsRestorer is installed, and SkinSet players still see each other's looks.
Set `skinsrestorer: override` to let SkinSet replace the profile after Mojang hands out the new skin.

Details and what is verified: [docs/SPEC.md](docs/SPEC.md). Where it goes next: [docs/ROADMAP.md](docs/ROADMAP.md).

## Building

```
./gradlew build                  # Fabric mod, Paper and Velocity plugins (tests included)
./gradlew runClientGameTest      # opens every screen and saves screenshots
./gradlew -p neoforge build      # NeoForge mod (a build of its own)
```

Jars land in `build/libs`, `paper/build/libs`, `velocity/build/libs` and `neoforge/build/libs`.
`./gradlew :velocity:build` builds only the Velocity plugin.

## Velocity

Needs Velocity 4.x on Java 25 (Velocity 3.x stops at Minecraft 26.2). Drop `skinset-velocity-<version>.jar`
into the proxy's `plugins` folder and restart it. On first start it writes `plugins/skinset/config.properties`
(`share-looks=true`, `min-interval-seconds=3`, the same defaults as the Paper plugin).

What to install where:

| You want | Proxy | Servers behind it |
|---|---|---|
| SkinSet players see each other's looks on every server, also across servers | `skinset-velocity` | nothing needed |
| ...and a skin just applied to the account shows to players without the mod | `skinset-velocity` | `skinset-paper` (with `refresh-from-mojang: true`, proxy forwarding Mojang ids) |
| Looks only between players of the same server | nothing, or `skinset-velocity` with `share-looks=false` | `skinset-paper` |

No frame is relayed twice. While `share-looks=true` the proxy is the only relay: the `HELLO`, `SHARE` and `STOP` frames
a client sends end at the proxy and never reach the backend, so the Paper plugin (or a SkinSet server mod) there never sees a SkinSet player and
sends them nothing; any look frame a backend sends to a client anyway is dropped. Only `APPLIED` (the player has just
applied a new skin to their account) goes on to the backend, because only the backend can show the player again to
everyone. With `share-looks=false` the proxy does not register the channel and passes everything through untouched.

When a player moves to another server, their client says hello again and the proxy sends them the others' looks again.
Moving between servers: after a new skin was shown to players without the mod, the proxy updates the player's profile
(`setGameProfileProperties`) so the next server does not bring the old skin back. Not verified on a live proxy yet.
Set `refresh-from-mojang=false` to turn the refresh off. `skinset.share` is honored unless set to false; `skinset.admin`
(`/skinset hide|show <player>`) is denied by default.

## Layout

| Folder | |
|---|---|
| `src/` | the mod (Fabric build; `src/client` is client-only code shared with NeoForge) |
| `protocol/` | the server channel, plain Java, shared by all three builds |
| `paper/` | the Paper plugin |
| `velocity/` | the Velocity plugin |
| `neoforge/` | the NeoForge build |

License: ISC.
