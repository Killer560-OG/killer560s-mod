---
paths:
  - "src/main/java/com/killer560/hub/modchat/**"
  - "src/main/java/com/killer560/hub/relay/**"
  - "src/main/java/com/killer560/hub/proxy/**"
  - "src/main/java/com/killer560/hub/shared/**"
  - "src/main/java/com/killer560/hub/packetguard/**"
  - "src/main/java/com/killer560/hub/crashreport/**"
  - "src/main/java/com/killer560/hub/banreport/**"
  - "src/main/java/com/killer560/hub/profiles/**"
  - "src/main/java/com/killer560/hub/commandprefix/**"
  - "src/main/java/com/killer560/hub/supporters/**"
  - "src/main/java/com/killer560/hub/accounts/**"
  - "src/main/java/com/killer560/hub/sharesite/**"
---

# Code lessons: net (split from code-lessons.md, 2026-11-30)

- A relay challenge and a relay bearer token must never verify with the same key: they did until 2026-10-27, and
  `GET /challenge?uuid=<anyone>` was a two-minute token for that player (relay `security-1027`, test/token-domain.test.mjs).
- The shared record store's account must be read on the client thread: testkit 75 asked from its test thread and got
  no account, so its seed went to `accounts/unknown` and the run list stayed empty (2026-11-01). `SharedRecords.accountId`
  is read at client init and remembered; a testkit case that needs a record's path asks for it in `computeOnClient`.
- The shared store was first at `%APPDATA%\killer560smod\shared`, and the combine run from the Claude desktop app wrote it
  there - but Windows virtualizes a packaged app's writes to a NEW %APPDATA% folder into
  `AppData\Local\Packages\Claude_*\LocalCache\Roaming`, so every tool here saw the store and the real game saw nothing:
  /profit was empty in 26.3 Mod Only Test (2026-11-01). The store moved to `%USERPROFILE%\.killer560smod\shared` (not
  virtualized); the mod folds a real %APPDATA% store into it once. Never put data a game must read under a new %APPDATA% folder
  from an agent tool; existing folders (PrismLauncher) are written in place.
- A party room's id is a hash of public names, so it is no key. `RelayClient.connect` shows the relay the names it hashed
  (header `x-room-names`, party rooms only, `RelayRoom.shownNames`) and the relay lets in only who is on them (relay PROTOCOL.md
  "Who gets into a party room"). A 403, a 426 or close code 4003 means stay out until the party changes, never a retry loop. A
  new kind of room whose id others can work out needs a proof too. testkit 1222-hx-partyroom-*; its FakeRelay skips `connect()`,
  so test a header or a refusal against `FakeWebSocketServer`.
- Whether the relay connects, and to which room, is decided in ONE place, `ModChatFeature.onTick`. A feature that sends or
  reads relay `data` must be named there, or nothing connects for it: Song Tag never was, so no song was ever shared with
  Mod Chat off and no party (fixed 2026-11-01, lobby room; testkit 2866/2867). Testing the receiver by feeding it packets
  does not prove the socket opens.
  It still never connected for him (2026-11-04): Mod Chat is ON in Party mode by default, and that branch won over Song
  Tag's lobby room, so with no party the room was null and the socket stayed shut (both logs: no `[Relay] Connected` until a
  Crystal Hollows warp forced the lobby). Now Song Tag takes the lobby then and `chatHeld` stops Mod Chat sending or showing
  there (songtag-1104; 2866/2867 run with Mod Chat at its default). Test a relay feature with Mod Chat at its DEFAULT, not off.
  A socket is in ONE relay room, so a partied player saw no song from his lobby (killer560 2026-11-06: "anyone in the same
  lobby should be able to see it"). `relay/RelayTap` is a second socket, songs only, in the lobby room while the main one is
  in a party room (never in a dungeon). Every gate that asks "connected?" or "mod user?" must count it: the render-time gate
  `RemoteSongs.live` still asked RelayClient/ModUsers only, so accepted lobby songs drew nothing (spotshare-1105, testkit 1106).
- A second instance on a supporter's account must never clear his supporter entry (songfix-1106, killer560 2026-11-06: "the
  sharing still didnt work", "that account doesnt even see my name as orange"). Prism boots every instance as Killer560, so
  26.3 Default's startup check found him linked and pushed its EMPTY cosmetics, which was `DELETE /supporters/me`: he left
  the relay list (v301), and every viewer then dropped his song ("not a supporter") and drew his plain name. Now an empty
  push sends nothing unless this session shared something (or Reset Cosmetics asked), a fetched list without his own entry
  re-pushes it, the self-service token is keyed by account and the account switcher resets the linked state
  (`SupportersAutoShare.accountChanged`). Bold Name is shared as `&l` (`sharedPlainName`). No viewer gate exists: a
  non-supporter at default settings sees a supporter's song and style (testkit 1106-hx-songfix-viewer/-sender/-noclear).
  When "nobody sees X", fetch the live relay list (`/supporters`) before reading code.
- A relay socket's FIRST message can reach its listener before `buildAsync(...).whenComplete` stored the socket: the relay
  sends its welcome the moment it accepts, so `RelayClient`/`RelayTap` answered it with a hello on a null socket and the
  hello was lost - on a local wrangler relay 8 connects of 8 (spotreal-1106, testkit 2870). Nobody was then listed as a mod
  user, and viewers dropped every song "not a mod user" (killer560's autoballz account, 2026-11-06). Every socket now holds
  its messages behind a `live` future completed after the socket is stored, and a viewer no longer needs a mod-user listing
  (the SENDER decides whether to share). testkit's FakeRelay calls `handle` directly and never saw it: test a relay socket
  against a real relay (wrangler dev, TOKEN_SECRET song-e2e-secret-not-real, `-PnetOverride=relay=http://127.0.0.1:8811`).
- Command Prefixes (cmdprefix-1109): the main command tree is built per name (`Killer560ModClient` passes a `name -> builder` to `CommandPrefixFeature.register`), in a late phase so another mod's root is already in the dispatcher; a root with a different owner is skipped with a WARN. `/k` is Legit GFS's root (`/k gfs`), so ours merges into a root whose only child is `gfs`, and every part of the tree then carries its own `requires(on(name))` and the bare executes throws `dispatcherUnknownCommand` while off (a merged root keeps the old node's requirement). SearchCommands.BY_COMMAND already had `k` (LegitGfsTab): a duplicate key in `Map.ofEntries` kills the class init and fails 511/1102-ui-search with NoClassDefFound, not a message about the key. The alternate prefix hooks `ClientSendMessageEvents.ALLOW_CHAT` and runs `dispatcher.execute` only when the first word is a root usable now. Three testkit runs of one checkout in parallel overwrite each other's summary.md: run them one after another per checkout.
- Mod presence (nofingerprint-1115, killer560 2026-11-15: "ensure the server can never know that someone is using our mod", enforced "so something in the future doesnt accidentally add a way to do this back in"). A server can place a translatable or keybind component on a sign, an anvil item name or a book and read the resolved string back (sign_update, rename_item); Fabric answers a select_known_packs probe with every mod that has a `data/` folder (`ModNioPackResources` builds `KnownPack("vanilla", <mod id>, <version>)`), and every GLOBAL client payload receiver is listed in `minecraft:register` to every server. So: no `assets/*/lang/` file and no `data/` folder in our resources (the puzzle tables moved to `assets/killer560smod/puzzles/`), every label is literal text, no `Component.translatable`/`keybind`/`I18n` with a non-vanilla key, no `ClientPlayNetworking.registerGlobalReceiver`, and payload/channel code only in roomsim's co-op files (SimGuest registers per connection, only with a join ticket, a LAN world, or a private IP literal typed AND a private remote: a public name over a VPN or proxy route is refused). Two guards cover what slips through: `privacy/mixin/ClientLanguageMixin` drops our own pack (id `killer560smod`, `killer560smod_*`) from every `ClientLanguage.loadFrom` stack (a server resource pack still loads), and `KeyMappingPresenceMixin` makes `KeyMapping.createNameSupplier` (the keybind resolver's only lookup) treat a mapping our code constructed (StackWalker at construction) as absent; the Controls screen still names it. Enforced: build.gradle `checkNoFingerprint` (jar depends on it, every variant, reads vanilla en_us.json from the Minecraft jar), `tools/verify-artifact.py` PRESENCE checks on the built jar (constant-pool method refs), testkit 65-smoke-join-fingerprint (+ -public) in every lane's smoke set: live keys and mappings, both guards made to act, known packs, byte scan and the no-mod baseline. Not hideable: the Fabric loader and Fabric API's own channels and packs (same with or without this mod), and behavior (automation timing, /locraw from Mod Chat lobby mode, Bazaar typing).

### Proxy Client bypass
- Proxy Client bypass (proxyloopback-1111): `proxy/ProxyInstall.install` (called by `ChannelInitializerMixin`) puts a one-shot gate handler behind the SOCKS handler; on connect() it removes the proxy handler for localhost, loopback, link-local and private-range (10/8, 172.16/12, 192.168/16, fc00::/7) targets, so a local test server joins directly. Proven with an EmbeddedChannel (8 addresses). A README name of a removed feature (Room Preview, roompreviewdel-1109) fails 1102-ui-search-readme only in a checkout older than that merge; check the README of origin/26.3 first. Run javac for ad-hoc tests with JAVA_HOME's JDK (the PATH one reads Java 25 class files as bad).

## Added on origin by workers, merged 2026-12-22 (docs-ready-1222)

- One jar for Prism and Modrinth (onejar-1117, killer560 2026-11-17: Account Swapper, its ban status and the Proxy Client must work on Modrinth exactly as on Prism): launcher detection already existed (`accounts/core/LauncherAccounts.detect`: Modrinth launch class or <app>/profiles/<name> beside app.db, else Prism; accounts come from app.db). `LauncherAccounts.sharedDir()` is the one place ban-status.json and universal-proxy.json live: <Prism data dir>/prismaccountswitcher as always, and only a Modrinth game on a PC with no Prism data folder keeps them beside app.db. The 2026-10-20 draft (a26169/0d8b3d342) that deleted the shared ban status, moved the Universal proxy to a new shared file and changed the deploy target was NOT used. Testkit 1117-logic-onejar (temp folders built to Modrinth's real layout; the real Modrinth app was not run).
- Swap Accounts sort/filter (acctswap-1117, killer560 2026-11-17): the screen has a Sort cycling button (Default = the launcher's own order, Name A-Z, Name Z-A, Recently Played, Most Playtime) and a Proxy filter (All / With Proxy / No Proxy, by the account's OWN saved proxy; Universal does not count), saved in `accounts/AccountViewPrefs` (`killer560smod-account-swapper-view.json`, in ProfileManager.EXCLUDED_FILES: a view preference, not a profile setting). Playtime and last-used come from `accounts/AccountActivity`, which only the mod can know (Prism stores neither): a shared record (`RecordCatalog.ACCOUNT_ACTIVITY`, per undashed UUID, playMs COUNTER, lastMs MAX, never a token) written off the client thread via SharedWriter on account change, leaving a world and every 5 min. The "Playing as" chip is sized with `MenuStyle.font()` (the old chip used `this.font` plus an ellipsis and cut names) and the vanilla title screen's Swap Accounts button drops to "Swap Accounts" with the whole name in its tooltip when the name does not fit. DEV_TOOLS-only test hook: system property `killer560smod.test.playerName` replaces the name the chip shows. Testkit 1117-ui-acctswap-sort-filter / -badge.
- Mojang session budget (mojang429-1112, killer560 2026-11-12: first Hypixel join after launch "Failed to log in: Status: 429"): sessionserver's join/profile limit is per account and IP and vanilla's own server join draws on it. CollectionTracker and Price Tooltip's museum read called `ProfileViewerApi.fetchProfiles` from a tick at the title screen, which fetched the keyless backend token with `joinServer` at every launch (the 11-12 launch log shows `killer560smod-profileviewer-1` doing it). Now `util/MojangBudget` gates every mod session call (token join, Devonian socket, PlayerNames lookups): none within 30 s of `ConnectScreen.startConnecting` and none for 60 s+ after a 429; those two background readers need a key or a fresh token (`ProfileViewerApi.quietOk`); the token is saved in `killer560smod-profileviewer-token.txt` (profile-excluded) and reused for 23 h across restarts. Never read `client.gui.screen()` from a non-render thread (threw an empty-stack IllegalStateException). Testkit 1112-mojang-budget (`ModNet.noteSessionJoin` puts joins in `attemptsForTest`). Since mojang429b-1112 the Profile Viewer reads through the relay's shared Hypixel key first (`Attempt.RELAY`: own key, RELAY, BACKEND; relay `GET /hypixel/<v2 route>?id=`, bearer token, no Mojang join, 429/503 fall through), and background readers (Collection Tracker, museum) pass `quiet=true` so BACKEND (the Mojang join) is out of their order unless a token is still valid. A testkit case points the relay at a stub with `-Dkiller560.net.profileviewer-relay` and `RelayCalls.setTokenForTest`; the stub-served run must show zero joins and the stub must have seen the call. Testkit 1112-mojang-relay.
- Proxy: a failed server-list status ping falls back to `ServerStatusPinger.pingLegacyServer`, its own Bootstrap that skips `Connection$1`; `proxy/mixin/LegacyPingMixin` cancels it while the proxy is on. Check any new vanilla connect path the same way.
- A relay call goes out under the token of the account signed in NOW (`RelayCalls.call`) and the relay credits that account.
  Anything kept for a later try (an upload, a delete) keeps `SharedRecords.accountId()` beside it and is sent only while that
  account is signed in: `sharesite/ShareToWebsite.Waiting`, testkit 1223-logic-boardtimes-account and its two neighbors.
