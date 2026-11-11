# SkinSet

A clean in-game skin manager for Minecraft 26.3. No accounts, ads or telemetry.

- **Mod** for Fabric (`skinset-fabric-<version>+mc26.3.jar`) and NeoForge (`skinset-neoforge-<version>+mc26.3.jar`).
- **Servers:** with the mod on the server (Fabric or NeoForge) or the plugin on a Paper server (`skinset-paper-<version>+mc26.3.jar`),
  players who have SkinSet see each other's skins at once. The Paper plugin also shows a skin a player has just applied to
  their account to everyone, also players without the mod (online-mode servers only).

Details and what is verified: [docs/SPEC.md](docs/SPEC.md). Where it goes next: [docs/ROADMAP.md](docs/ROADMAP.md).

## Building

```
./gradlew build                  # Fabric mod and Paper plugin (tests included)
./gradlew runClientGameTest      # opens every screen and saves screenshots
./gradlew -p neoforge build      # NeoForge mod (a build of its own)
```

Jars land in `build/libs`, `paper/build/libs` and `neoforge/build/libs`.

## Layout

| Folder | |
|---|---|
| `src/` | the mod (Fabric build; `src/client` is client-only code shared with NeoForge) |
| `protocol/` | the server channel, plain Java, shared by all three builds |
| `paper/` | the Paper plugin |
| `neoforge/` | the NeoForge build |

License: ISC.
