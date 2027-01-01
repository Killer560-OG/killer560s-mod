# Test hooks

JVM system properties an automated harness can set to test the mod. Every one is inert when absent: with none
set, the mod behaves exactly as it did before the hooks existed.

## Network (`util/ModNet`)

Every HTTP request, URL download and WebSocket the mod opens resolves its address through `ModNet.url(service,
default)` and goes out through `ModNet.send` / `sendAsync` / `open` / `webSocket`.

- `-Dkiller560.net.<service>=http://127.0.0.1:PORT` points one service at a fake. The scheme, host and port of
  the default URL are replaced and its path and query kept; a path on the override is prepended. A `ws`/`wss`
  default given an `http` override becomes `ws` (and the reverse). Read once, when each feature's URL constants
  initialize, so set it on the command line.
- `-Dkiller560.net.offline=true` refuses every call at once with a `java.net.ConnectException`, the same error a
  dead network gives, so each caller's own failure path runs. Hosts named by a `killer560.net.<service>`
  override are still reachable, so a harness can run offline with only its fakes. Read on every call.

Every request asks for gzip and its body handler gets the unpacked bytes, at most 64 MB of them (packed or not); a fake may
answer plain. Only a request that sets `Accept-Encoding` itself (`AutoUpdater.download`) gets the bytes as they were sent.

Service keys: `hypixel`, `noamm`, `odin-ws`, `devonian-ws`, `pv-backend`, `mojang`,
`minecraftservices`, `microsoft`, `xboxlive`, `github-raw`, `jsdelivr`, `coflnet`, `hysky`, `github-api`, `relay`,
`pf-relay`, `lfg-relay`, `discordlink-relay`, `sharesite-relay` (Share To Website's `/site/stats`; `sharesite/ShareToWebsite` has `pendingForTest`, `termsForTest`, `sentForTest`, `boardsPendingForTest`, `boardsSentForTest`, `resetForTest`; board uploads go to `/site/leaderboards/mod-entry` on the same fake, and need `mc.hypixel.net` as the server address, the Skyblock gate on and no sim), `shareextra-relay` (Share Extra Data's `/share/wishes`, `/share/upload`, `/share/delete`; `-Dkiller560.shareextra.testPubKey=<base64 SPKI or raw Ed25519 key>` replaces the shipped wish-list key, honored only inside a client gametest; `shareextra/ShareExtra` has `resetForTest`, `fetchNowForTest`, `offerForTest`, `setDayForTest`, `countsForTest`, `gateForTest`, `timeOffersForTest`, `deleteForTest`, `readNamesForTest`), `guild-relay` (the relay's `/hypixel/guild` read for Auto Accept Invites' guild list, read on every call; `GuildListRequest.apiCallsForTest()` counts the reads), `lrclib`, `google-translate`, `mymemory`, `vosk`, `maven-central`, `github-download`, `theme-assets`, `quiz-answers` (the website's Quiz answer list; `puzzlesolvers/QuizAnswers` has `resetForTest`, `updateForTest`). `ModNet`'s javadoc says which host and
feature each one is. `pf-relay` is the relay's `/pf/stats` alone (Party Finder stats) and, unlike the others, is read
on every request, so a case may set it at run time; the testkit points it at its HTTP fake (`/pfrelay`).
Auto Update (`autoupdate/AutoUpdater`) also reads `github-api` and `github-download` on every check, so a case can point
both at an in-process fake at run time. `github-download` is also the only download prefix it accepts
(`<override>/Killer560-OG/killer560s-mod/releases/download/`). `-Dkiller560.test.autoUpdateStallMillis=N` shortens the
download's stall limit (default 60000: it gives up only after that long with no byte arriving); read on every download.
Theme assets (`mainmenu/ThemeAssets`, themedl-1104) read `theme-assets` on every download (the path kept:
`<override>/Killer560-OG/killer560s-mod/releases/download/<release>/<name>`); the testkit's `ui/ThemeAssetFeed` serves
`<modSource>/theme-assets/`. Hooks: `downloadsForTest()`, `rejectedForTest()` (bad sha256 or size), `lastResultForTest()`,
`stateForTest(name)` (READY / PENDING / FAILED / MISSING), `fileForTest(name)`, `namesForTest()`, `resetForTest()` (forgets
states and counters after the queue drains), `awaitIdleForTest()`; `WebpPictures.fullForTest(name)` says the drawn
texture is the downloaded picture, not the in-jar preview.

`ModNet.attemptsForTest()` lists the last 512 targets any helper was asked to reach (`scheme://host[:port]/path`, no query
string), recorded before the network and before any refusal, so offline runs read the same; `clearAttemptsForTest()` empties
it. NoammAddons' socket host (`ws.noamm.org`) and sign-in (`api.noamm.org/hypixel/...`) are refused by `ModNet.forbidden`
whatever the overrides, online or offline; `forbiddenRefusalsForTest()` counts those refusals. `BridgeFeature.
setContextOverrideForTest(BridgeContext)` makes every bridge tick use a made-up context (null goes back to the game's), so a
case can put the bridge in a Hypixel-shaped run (testkit 1101-noamm-never).

## Discord Link (`discordlink/`)

Service key `discordlink-relay` (the relay's `/discord-link/*` alone, read on every call). `relay/RelayCalls.setTokenForTest`
gives every `RelayCalls` caller, and both relay sockets (`RelayClient`, `RelayTap`), a bearer token without a Mojang chat key (only with `fabric.client.gametest` set);
`DiscordLink.resetForTest()` drops the state, code, watcher and any status poll (testkit 1105-discordlink-*).

## Custom Party Finder (`lfg/`)

No property beyond the `lfg-relay` service key (the relay's `/lfg/*` alone, read on every call). `LfgRelay.calls()` lists the
last 50 relay calls attempted ("METHOD /path {body}", recorded before the network, so offline reads the same). Relay answers
are fed with `LfgFeature.onMeForTest(json)`, `onListingsForTest(category, json)`, `onJoinReplyForTest(listingId, json)` and
`onUpsertForTest(json)`; `events()` says what the feature did, `wantedForTest()` is the listing it keeps up, `resetForTest()`
clears it all. `LfgCommandGate.sent()` / `refused()` are every party command let through or refused, `resetForTest()` clears
the limits (testkit 1018-pf-*).

## Price Tooltip (`pricetooltip/`)

No property beyond the `hypixel` and `hysky` service overrides above, which it reads at every fetch. `PriceData.
refreshNow(includeItems)` fetches on the calling thread (never the render thread); `clearForTest()` empties every map;
`markStartedForTest()` keeps the background loop and disk cache out of a case. `MuseumDonations.setDonated(ids)` stands
in for your museum; `PriceTooltipFeature.setShiftForTest(Boolean)` fakes Shift; `obtainedDate(tag)` is the date reader.

## Auto Update (`autoupdate/`)

No property is needed to keep it away from a harness: it never checks unless the mod is a jar directly inside the game
folder's `mods/` (the testkit loads it through `fabric.addMods`). For cases: `AutoUpdater.checkForTest(channel, testing,
gameDir, mc, variant, commit, stagingDir)` runs one check with explicit inputs (gates included) and returns the outcome
as text; `AutoUpdateFeature.spawnHelper(parentPid, oldJar, newJar, stagingDir)` starts the real installer process
against any parent PID; `AutoUpdateFeature.launchGate()` says why this game would not update.
A jar built from a pick of modules: `AutoUpdater.checkPicksForTest(channel, gameDir, mc, variant, commit, stagingDir,
picks, changed, known)` (picks and known comma-separated, known null for this jar's own catalog) returns the outcome
plus ` new=<ids> dropped=<ids>`; `AutoUpdater.stageLocalPick(source, mc, variant, channel, ids, stagingDir)` cuts a pick
from a local jar; `ChangeFeaturesScreen` has `rowsForTest()` (`+id` when ticked), `setForTest(id, on)`, `applyForTest()`,
`statusForTest()`, `shownForTest()` (rows in view order), `stateForTest(id)`, `rowForTest(id)` (scrolls to it, its middle),
`countForTest()`, `canApplyForTest()` and `scrollForTest()`. Testkit 1213-logic-picked-*, 1213-ui-picked-change-features,
1224-ui-feature-page.

## Online Count (`onlinecount/OnlinePresence`)

Off in any client gametest (`fabric.client.gametest` set) unless `-Dkiller560.test.presence=true`; read on every tick, so
a case may set it at run time. It posts only while `OnlinePresence.socket` (set by `roomsim/SimReach`) is not UP;
`-Dkiller560.test.presenceIntervalMs=N` replaces the 5 min between those reports (the first comes after min(8 s, N), with a
socket still trying after N/2 to N). Service key `presence-relay` (the relay's `/presence` alone) is read on every send;
`Scenario.labelServerAs` decides whether the place is a Hypixel one. The relay's question and the answer over the socket:
testkit 1228-usage-*. `OnlinePresence.sentForTest()` lists the bodies handed to the sender
("epochMillis json", recorded before the network), `resultsForTest()` what each ended in ("HTTP 204" or the exception's
name), `warnedForTest()` whether its one WARN was logged, `sessionForTest()`, `clearForTest()`;
`locationFor(onSkyblock, tabArea, floor)` is the location rule on its own (testkit 1102-online-*).

Not routed: the Shorts player's DevTools client (127.0.0.1, a browser the mod launched), Discord RPC (a local
pipe), the Proxy Client (the game connection itself), and anything Minecraft or authlib does on its own
(skins, the reference bridge's `joinServer` session check).

## OS opens (`util/ExternalOpen`)

- `-Dkiller560.test.noExternalOpen=true` makes every "open folder", "open link" and browser launch log
  `[TestHook] would open <target>` (WARN) instead of opening anything. Covers the bug report folder, the
  folder buttons in the AP3, Auto Routes, Breaker Aura, Cringe, Custom Scoreboard, GIF Player and Inventory
  Sorter tabs, the update and Discord buttons on the home tab, and the Shorts player's browser and sign-in
  windows (both of which then do nothing further).

## Accounts and the Universal proxy (`accounts/core/PrismAccountStore`, `proxy/config/ProxyConfig`)

- `-Dprismaccountswitcher.accountsFile=<path>` reads that file instead of Prism's real `accounts.json` (refresh tokens).
- `-Dprismaccountswitcher.universalProxyFile=<path>` reads and writes the Universal proxy there instead of Prism's shared
  `prismaccountswitcher/universal-proxy.json`, which every instance reads; a case that presses Swap Accounts' Universal
  switch needs it (testkit 1851 refuses to press it without). Read once, when `ProxyConfig` loads. Without it a test
  client also CONNECTS through whatever universal proxy is on for real play: on 2026-10-15 that failed every testkit join
  to localhost with a ProxyConnectException, until the testkit set it for every run.

## Interactive Map warp count (`livemap/autoclear/EtherwarpPathfinder`)

- `-Dkiller560.test.checkFewest=true` makes every tile click plan itself a second time without the center
  preference and append `[check] without the center preference: N warp(s), landing D block(s) from the tile center`
  to its `[Path] ... warp(s) (tile)` line, so a harness can check that landing nearer the center never costs a warp
  (testkit 95-sim-map-warp). Costs one more search per click; never set outside the testkit. `, ONE STILL FRAGILE` behind the
  check means that plan has a hop that holds only at its exact aim; the click's own line says `a plan of N warp(s) left out: a
  hop of it holds only at its exact aim` when it flies a longer plan for that reason. Those are the only two ways a click may
  take more warps than its check.

## Name Animation clock (`namechanger/NameAnimation`)

No property. `NameAnimation.freezeClockForTest(epochMs)` fixes the clock Wave/Pulse names are colored from (-1 goes
back to the real one), so two screenshots are exact (testkit 960-965); `coloursNow(sequence)` returns the colors the
Font hook paints for a text at that time. Wave at 1x moves one letter per 250 ms; Pulse at 1x is darkest at 1000 ms.

## Chat listener failures (`util/ChatObserver`)

No property. `ChatObserver.failures()` counts every listener or rewriter throw it has caught since start-up,
`lastFailure()` names the most recent (`<listener class>: <exception>`), and `failuresByListener()` gives the
count per listener. A harness asserts `failures()` did not move across a scenario.

## The sim's old floor layout (`roomsim/SimFloorGen`)

`SimFloorGen.oldLayoutForTest = true` lays every floor out with `SimFloorLayout` and the same draws from the RNG as before
`SimRealFloor`, so a seed recorded on an older jar gives its old floor. The testkit sets it for cases that seed the RNG themselves and
with `TESTKIT_SIMLAYOUT=old`.

## The sim's tab list (`roomsim/SimTabList`)

No property. The dungeon sim's integrated server publishes a Hypixel-shaped tab list (80 fake player-info
entries plus a header/footer packet), so tab-list readers run the same code in the sim as on Hypixel. The
lines and the parser each one feeds are listed in `SimTabList`'s javadoc.

## Shared trails (`trail/RemoteTrails`, `supporters/SupportersAutoShare`)

No property. `SupportersSelfService.lastAttempt()` is "POST <body>" or "DELETE" for the last share push attempted (set
before the network call, so it reads the same offline) and `attempts()` counts them; `SupportersAutoShare.setLinked`
stands in for the relay's linked-supporter answer. The startup check (`tickStartupCheck`, first try 10 s in, retries
30 s doubling to 15 min) reports `startupCheckState()`, and `onStartupMe(MeResult)` feeds it a made-up answer. `RemoteTrails.tracked()`, `lastDrawnTrails()`, `framesDrawn()`,
`ribbonState(uuid)` and `squareCount(uuid)` say what other players' trails were kept and drawn (testkit 1036-1039).

## Peek Chat (`peekchat/PeekChatFeature`)

No property. `keyHeldForTest` (static `Boolean`, null in play) stands in for the Peek Chat key in the tick poll; `isPeeking()` says whether the overlay is up (no screen is ever opened, killer560 2026-11-04), and `open(mc)` / `close(mc)` show and hide it (testkit 1018, 1104-ui-peek-move, 1314).

## Slot Text and Compactor Preview (`slottext/SlotTextFeature`, `compactorpreview/CompactorPreviewFeature`)

No property. Both show only while their key is held in the key modes, and a harness key press never reaches the GLFW poll, so `keyHeldForTest` (static `Boolean`, null in play) on each feature stands in for the key. `SlotTextFeature.textFor(stack, menuTitle, slotIndex, playerSlot)` returns the text a slot would get under the live per-type switches; `CompactorPreviewFeature.contentsOf(stack)` and `augment(components, stack)` read a compactor's slots and add the grid (testkit 960-967).

## Menu animation clock (`gui/MenuAnim`)

- `-Dkiller560.test.menuAnimClock=instant` makes every mod menu animation instant (as Animations: Off) while no case
  drives the clock. The gametest lockstep renders one frame per tick as fast as it can, and many cases read the very
  frame after a click; on the wall clock they would read a fade half done. The testkit sets it for every run.
- `MenuAnim.setClockForTest(ms)` fixes the clock (a negative value goes back to the real one), so a case can step it
  1/30 s or 1/300 s per frame and compare (testkit 1590-1596). `ModScreen.animState()` / `cardAnimState(tab)` read the
  animations; `ModScreen.allocProbe` adds up the bytes the render thread allocates inside each menu frame
  (`allocBytes` / `allocFrames`).
## Callback profiler (`perfprobe/PerfProbe`)
`-Dkiller560.perf.probe=true` on a dev jar (not `-Prelease=true`) wraps every listener a `com.killer560.hub` class
registers on a Fabric event, and every Fabric HUD layer it adds, in a timing proxy, and times each mod HUD element in
`HudElementRegistry.drawAt`, and the open screen's whole draw (`Screen.extractRenderStateWithTooltipAndSubtitles`, key
`screen.<SimpleName> extract`, vanilla's work and every mod mixin inside it): self time and render-thread allocation per
key (`<owner class> <event>` or `<owner> HUD[<id>]`). Read by reflection: `PerfProbe.snapshot()` (TSV: key, kind tick/frame/event/server, calls,
self ns, bytes, max ns), `reset()`, `calibrate(n)` (the probe's own per-call cost), `keyCount()`. Without the property
the probe mixins are not applied at all (`PerfProbeMixinPlugin`), so the release jar and normal runs pay nothing.
The testkit sets it for any `-Pscenario` naming `95-perf` (testkit docs/fps-bench.md).

## Held break resume (`miningqol/HeldBreakResume`, `miningqol/AttackHoldProbe`)

Resume Held Break After Menus needs the left button down both in `util.MouseButtons` (the button events the game saw) and in
the platform's own state (SDL / GLFW), which a test cannot press. `HeldBreakResume.trustTrackedButtonForTest(true)` makes the
tracked events alone count; `resumes()` counts resumes. `AttackHoldProbe.dumps()`, `sentForTest()`, `heardForTest()` read the
container dump and its rings; `resetDumpGapForTest()` lets the next container dump at once (testkit 1103-mining-hold-*).

## Feature bits (`util/FeatureBits`)

- `FeatureBits.snapshot()` returns `name=true|false` per gated listener after a refresh; `count()` how many are
  registered. Testkit 95-perf-bits reads them (and the `ON`/`names` fields directly, to see a bit without refreshing).

## Tick Timer Audit (`util/TickAudit`)

On only when the game folder holds the empty marker file `killer560smod-ticklog` (`TickAudit.MARKER`), read at every world
join; there is no menu row and no system property (ticklog-1105, killer560 2026-11-05: "a logger for all tick related timers for
just my instance"). Ship 8 writes the marker into his `26.3` instance only; never into any other instance. While on, every
server-tick timer logs a prediction / reached-0 line and a TRUE line (offset in server ticks, wall ms, client ticks and game
time) to logger `killer560smod-ticklog` (kept in a release) and to `killer560-ticklog/ticklog-<launch>.log` (newest 10 kept), plus
one world summary. `TickAudit.refresh()` re-reads the marker, `on()` reads the switch, `fileForTest()` drains the writer and
returns this launch's file, `endWorldForTest()` writes the summary. `PerTickServerClock.auditState()` is the clock-state text.
Testkit 1105-logic-ticklog, 1105-logic-ticklog-off.

## Title Screen Switcher (`mainmenu/TitleScreenLooks`)

The switcher exists only in the Prism instance "Title Screen GUI" (killer560, 2026-10-16: it "will never be loaded into a
server - only for testing the main menus"). It is on when the game folder holds the empty marker file
`killer560smod-title-screen-gui` (`TitleScreenLooks.MARKER_FILE`, like Auto Update's `killer560smod-no-auto-update`), or when
`-Dkiller560smod.titleScreenSwitcher=true` is set; both are read once, at the first title screen. With neither, nothing
changes. `TitleScreenLooks.setEnabledForTest(boolean)` turns it on or off for the session (off also drops the picked look);
`looks()`, `currentIndex()`, `apply(look)`, `step(dir)` and `cornerButton()` are what testkit 1574 drives. A pick is a session
override read by `MainMenuLook.current()`, `MainMenuTheme.active()` and `MenuStyle.use()`; it writes no setting.
`MainMenuScenes.setAmberScene` / `setGreenScene` and `GreenTheme.setGradient` are the runtime choices behind it (the
`AMBER_SCENE` / `GREEN_SCENE` / `DEFAULT_GRADIENT` constants stay the defaults).

## First-launch tour (`intro/`)

In a client gametest run (`fabric.client.gametest` set) the tour never opens on its own, so the cases that start from the
title screen are not interrupted; `-Dkiller560.test.intro=show` lets it open as for a player (testkit
1101-ui-intro-first-show). `IntroLauncher.autoShown()` counts how often it opened on its own this session,
`resetSessionForTest()` re-arms it, `replay(parent)` opens it now. On an open `IntroScreen`: `currentScene()`, `sceneList()`, `bubbleText()`, `buttons()` (label
-> widget), `confirmingSkip()`, `settled()`, `bubbleRect()`, `guideBox()`, `skipNoteText()` / `skipNoteBox()` (what a skip turns on, above Skip Guide), `confirmBox()`, `dotsBox()`, `finish()`; `IntroScreen.guideFrames()` counts
frames the 3D guide was submitted and `guideTurn()` is his last body turn. With `killer560.test.menuAnimClock=instant` the
bubble appears at once with all its text; driving `MenuAnim.setClockForTest` gives the real pop-in, typing and walk.

## World render batch (`compat/McRender`, 26.1.2 only - dropped 2026-11-01)
Inside `AFTER_TRANSLUCENT_FEATURES` and `AFTER_TRANSLUCENT_TERRAIN`, `McRender.inCameraSpace` writes into the mod's own
buffer source and draws each render type once after the event's last listener (see `McRender.registerBatching`).
`McRender.batchStats()` returns `{geometry callbacks batched, batches drawn}` since launch (both 0 on 26.2 and 26.3, whose
submit collector groups by type itself; the batching lived only in the 26.1.2 layer, removed 2026-11-01); the probe attributes the batch's draw to `compat.McRender <event>`, not to the
features that filled it. Testkit 95-perf-world reads both, plus its own draw-call counter.

## Dungeon Map draw cache (`livemap/MapDrawCache`)
The Dungeon Map HUD keeps the render-state elements it painted and hands them over again while nothing it is painted
from changed. `-Dkiller560.livemap.verifyCache=true` (or `MapDrawCache.setVerify(true)`) also paints every replayed
frame afresh, unsubmitted, and compares the two element by element; `MapDrawCache.stats()` is {replays, paints,
compared, differed within the paint's own tick, differed after it}, `lastMismatch()` names the last stale element.
Testkit 95-perf-livemap runs it.

## AP3 leap counting (`ap3/Ap3Executor`)

`Ap3Executor.setLeapCountAnyPlayerForTest(boolean)` (static, called by reflection): the leap counter and the
`leapcounter:` gate count a teleporting player whatever its UUID version. The testkit's fake players have name-based
(version 3) UUIDs, which the counter otherwise skips as NPCs. Used by testkit 1026-ap3-leapgate, which sets it back to false.

## Highlight depth hook (espdepth-1103)

`util/EspDepthTestHook.setForced(family, AABB)` draws one green test shape through a shared highlight helper family from
COLLECT_SUBMITS (families: thru-fill, depth-fill, block-fill, waypoint-fill, thru-outline, depth-outline, thru-line,
depth-line, and waypoint-depth: Secret Waypoints' depth-tested fill); `setForced(null, null)` stops it. Testkit
1103-esp-depth-<family> puts water behind, in front of and around it; 1104-zfight-* draws it on a white cube's own faces;
1222-esp-glass-<family> puts stained glass behind a through-walls fill and asserts the glass still shows under it.

## Hidden room (`livemap/RoomStatus.hiddenForTest`)

Set the public static `hiddenForTest` to a room name (for example "Quiz") and `RoomStatus.rooms()` reports that room as "Unknown" with no type and no secrets, as the map shows a room it has not identified yet; set it back to null to reveal it. Used by testkit `1126-sim-ap-quiz-mid-icefill` to make the Quiz appear while Ice Fill is under way. Nothing in the mod sets it.

## Remove-for-2.0 gate (testjar-no-mining-foraging-1126, killer560 2026-11-26)
`util/RemoveFor20.ACTIVE` is `!BuildVariant.TESTING`. Mining (miningqol, powdermining, mining, mineshaft) and Foraging (foraging) are gated on it in every testing jar: no category or card (`MenuCategories`), no registers (`Killer560ModClient`, three blocks), hooks in other packages and the packages' own mixin handlers are no-ops. Config files stay on disk and still load. The gate points are listed in killer560s-mod-logs/testjar-no-mining-foraging-1126-state.md; testkit 1126-ui-testjar-no-mining-foraging asserts absence on a testing jar and presence on a normal jar.

System property `killer560smod.test.clipboardfile=<path>`: Screenshot Copy and the Screenshot Editor's Copy write the PNG to that file instead of the OS clipboard (no PowerShell, no clipboard touched). Testkit 1126-ui-screenshot-edit sets it at run time. `killer560smod.test.trashdir=<folder>`: the Screenshot Editor's Delete and Copy & Delete move the file there instead of the Recycle Bin.

## Auto Clear first trip through the gate (`livemap/autoclear/ClearExecutor`)

`ClearExecutor.testGate(List<BlockPos>)`: the next queue run without a search (a direct one-warp trip) is held as a first
trip through the shut entrance gate is, primed each tick and let go the tick every block is air (testkit
1126-hx-firsttrip-gate-same-*, where the Hx server has no gate).

`ClearExecutor.testLateSearch(boolean)`: while on, every etherwarp search hands its result back 60 ms late, so it misses
the START's 4 ms wait and comes in between ticks (the late hand-back that tl1127-trip-firstuse sends from the next START;
testkit 62-argrim-1127-same-latesearch-*). Switching it either way forgets a hand-back not yet sent, so a search left
over from an earlier case is never counted in the next one. The search ahead of a tile trip (`planTileAhead`) is held as long
(testkit 1226-sim-beams-exit-slowsearch).

`autopuzzles/AutoBeams.testLiveOrder(boolean)`: Melee plays the lit pairs nearest first, as for a room the hit order file has
nothing for (testkit 1226-beams-melee-layouts plays each layout both ways, 1225-sim-beams-exit-* need a last hit in the air).

`ClearExecutor.testColdMiss` (private field, set by reflection): the next etherwarp search that ends while the floor graph is not
warm hands back no plan, as one out of time does; it clears itself (95-sim-map-warming).

`ClearExecutor.testSearchEveryTrip(boolean)`: while on, no one-warp trip skips the planner (`etherDirectFast` declines),
so every Auto Clear trip is searched. 62-argrim-1127-same-latesearch-* turn it on with testLateSearch: their arena's
trips are all one straight warp, so without it no search ran and the late start was never reached (lane1127-1425).

`livemap/autoclear/TripPrice.testTicks(int)`: every etherwarp trip inside a room is priced at that many ticks (0 = off), for a
case that needs Auto Clear to walk, hop or fire a bat instead of warping (62-argrim-*-walk-*, -both-*, 1223-sim-ac-tripcost-walk).
`TripPrice.guess(warps, blocks)` and `route(warps, direct)` are the prices, `learn(warps, direct, ticks)`, `newRun()` and
`seen()` its run-learned part.
`gardenplotmenu/GardenPlotMenu.gardenForTest` (Boolean, null in play) stands in for "the island is the Garden" (testkit 1126-ui-gardenplotmenu); `cellOrigin(screen, row, col)` gives a cell's top left corner.
`runedisabler/RuneDisabler` (testkit 1222-hx-rune-*): `HIDDEN` counts the hidden effects of each rune, by `Rune` ordinal; `LAST` is his last rune of each `Rune.Place`, `need` the `Looks` that may be hidden this tick.
`endernodes/EnderNodes` (testkit 1128-endernode-*): `nodePositions()` (confirmed nodes as BlockPos longs), `trackedCount()` (marked blocks, confirmed or not), `boxFrames()` / `tracerFrames()` (frames the boxes / tracer lines were submitted in), `lastBoxes()`, `lastTracers()`, `lastThroughWalls()` (what the last such frame drew; boxes are always drawn through blocks since endernode-wpstyle-1215) and `tracerPoints()`; styles and colors (testkit 1128-endernode-style): `fillFrames()` / `outlineFrames()`, `lastStyle()` (0 Outline, 1 Fill, 2 Fill + Outline), `lastFillAlpha()`, `lastBoxRgb()` / `lastTracerRgb()` / `lastPathRgb()` (what the last such frame drew with) and `color(key)` (what a color row resolves to); Path Line (testkit 1128-endernode-path): `pathPoints()` (corner points at feet height + 0.05, player end first, empty with no way), `pathFrames()` and `pathSearches()`. It reads The End from the tab list's area like every island feature; a case sends the node's particles with the server's `particle portal|witch x y z 0 0 0 0 1 force`.

`roomsim/puzzles/SimBlazePuzzle.stageLabelsForTest(lateCount, lateTicks)` sends the sim blaze chain's labels again in two parts (all but the `lateCount` blazes due first at once, those `lateTicks` server ticks later), as Hypixel sends a blaze room after a teleport in; the Blaze solver then lists a part of the room first (testkit 93-solve-lowerblaze-latelist).
`SimBlazePuzzle.killLastDueForTest()` kills the blaze due last (the room fails as from a shot out of order); `autopuzzles/PuzzleRestart.restartsForTest()` counts completed Auto Restart Failed Puzzles restarts (testkit 93-solve-lowerblaze-restart).
`autopuzzles/BlazePlan.testProbe()` gives the room plans followed (testkit 93-solve-*-spots).
`SimBlazePuzzle.lingerLabelsForTest(ticks)` keeps a dead blaze's label up that many server ticks, as Hypixel sometimes does (testkit 93-solve-lowerblaze-linger; 0 = off). `roomsim/SimAbilities.setTestDropWarpAfterClick(on)` drops a sneaking AOTV use one server tick or less after a block click, as Hypixel did on 2026-11-30, and `warpsDroppedAfterClick()` counts them (testkit 93-solve-waterboard-afterclick).

## Hidden rotation (`livemap/DungeonLayout.rotationHiddenForTest`)

Set the public static `rotationHiddenForTest` to a room name and `DungeonLayout.clayRotation(room)` returns null for that room, as when one of its tiles is not loaded yet; set it back to null to reveal it. Used by testkit `1203-sim-ap-unknown-rotation`. Nothing in the mod sets it.

## Boulder on a dedicated server (`autopuzzles/AutoBoulder.testRoom`)

Set the public static `testRoom` to `{clay x, clay z, degrees}` and Auto Boulder plays that spot as Boulder with no dungeon map around it; null gives the live map's room back. Used by testkit `1223-grim-boulder-step`, which builds only the roof, the log, the bars and the chest. Nothing in the mod sets it.

## Pearl look (`autoroutes/PearlAim`)

`PearlAim.legacyForTest(Boolean)` (package-private, reached by reflection): TRUE makes the pick fly Hypixel's throw, FALSE a current server's, whatever server the client is on; null goes back to `PerTickServerClock.onHypixel()`. Set and cleared on the client thread by testkit `1222-sim-trap-pearl-margin`, which judges the look thrown by its own copy of Hypixel's flight. Nothing in the mod sets it.
- `autosecret.AutoSecretFeature.doorNextForTest` (BlockPos): one warp made when the door it stands at opens, in place of a decision (a server with no map).
