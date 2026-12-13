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

- Proxy: a failed server-list status ping falls back to `ServerStatusPinger.pingLegacyServer`, its own Bootstrap that skips `Connection$1`; `proxy/mixin/LegacyPingMixin` cancels it while the proxy is on. Check any new vanilla connect path the same way.
