# Two clients on one server (U2)

You need two accounts: A (SkinSet installed) and B (vanilla, no SkinSet).

1. Start a server: `scripts/live/paper-server.ps1` (Paper) or a Fabric/NeoForge server with the SkinSet jar in `mods/`.
   For Velocity use `scripts/live/velocity.ps1` and join `localhost:25565`.
2. Client A, the dev client: `./gradlew runClient`, signed in with account A. An offline name
   (`./gradlew runClient --args="--username <name>"`) cannot upload to Mojang, so it only tests the relay.
3. Client B, the vanilla one: your normal launcher with a plain 26.3 profile, signed in as account B. Do not put the
   SkinSet jar in B's profile.
4. Both join the same server (`localhost`). Stand so that A and B see each other.
5. In A, open SkinSet and press Apply on a different skin.
   - A sees it at once; players with SkinSet see it within a second.
   - A gets the notice `waiting`, then `shown` (or `gave_up`). Write down how long that took and whether the log shows 429.
   - B sees the new skin in about 1-3 minutes, without rejoining.
6. Repeat on every platform you care about and tick the boxes in `docs/RELEASE_CHECKLIST.md` (U2, U3).

"Copy diagnostics" contains no token and is safe to paste into an issue.
