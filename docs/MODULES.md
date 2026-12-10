# Modules

Step 1 of the module split: the registration API only. No feature is a module yet; `modules/core.json` and
`modules/legacy.json` (legacy owns every package core does not) describe today's jar. Design and plan live in
killer560s-mod-logs/modsplit-1205 (DESIGN.md, PLAN.md).

A module is a class implementing `modules/ModModule` and listed under the `killer560smod:module` entrypoint of
fabric.mod.json. After every feature's own registration, `Killer560ModClient` calls `Modules.loadEntrypoints()`; each
`register(ModuleContext ctx)` runs inside `FeatureGuard.module`, so one that throws is logged and skipped.
`Modules.add(id, body)` / `Modules.unregister(id)` do the same at runtime (a module added or removed in game; the
menu picks it up at its next build). `Modules.present(id)` answers optional-feature questions.

What `ModuleContext` adds, each next to the old central row (both work): `card(category, supplier)` (MenuCategories),
`config(load)` and `derived(refresh)` (ProfileManager), `tooltip(label, text)` (SettingTooltips), `blurb(tabClass, text)`
(CardBlurbs), `searchAlias`, `searchCommand`, `path(prefix, folder)` (ModPaths; register before the module's config class
loads), `keybindExtra` (ModuleKeybinds), `activity(id, busy, stop)` (`Activities.isRunning/stop/stopAll/anyDriving`) and
`service(type, impl)` (`Services.get`). Commands stay plain Fabric callbacks registered from the module. Core wins a tie
with its own row; a module path row wins only with a longer prefix.

Lessons: a context is closed when `register` returns (later calls are ignored with a WARN); a card supplier runs on every
menu build, so it builds the tab only. Testkit: 1205-modules-registry.

Descriptor fields the site builder reads (killer560s-mod-logs/modsplit-1205/SITE-SPEC.md): `category` (menu category),
`section` (sub-section or group name inside it, e.g. Secrets), and `recommends` (ids that pair well with this module,
for example Autopilot recommends the auto puzzles; a suggestion on the page, never a requirement). core and legacy leave
them empty; the build rejects a feature module whose category is not a menu category, a library or system module
that has one, and a recommends, requires or optional id that names no module.

## The build (modsplit-build-1205)

Every jar is now an assembled one. After the normal compile and the jar task's own packing and trim, the build runs:

- `modcheck` (gradle task, `tools/modcheck/ModCheck.java` through the java source launcher, report in
  `build/modcheck/<mc>-<variant>.txt`): descriptor problems, classes no module owns, owned classes and entry classes
  that do not exist, and every reference from a module to one it does not require (from the constant pools). Warn-only,
  one summary line per module pair, except for a module whose descriptor says `"strict": true`: that fails the build.
  Step 3 (core-invert) brings core's references into legacy to zero and then sets core strict; the count is the
  `core -> legacy` line of the report.
- the split and the assembler (`modules/pack/ModulePack`, run inside the jar task): the jar is cut into
  `build/modules/<mc>-<variant>/<id>.zip` plus `catalog.json` (each module's descriptor fields, its mixin configs, zip
  size and sha256, and a content hash), then put back together from those zips. Entries move as stored bytes
  (`ZipRaw`), so nothing is recompressed and the jar trim (JNA natives, deflate 9) is untouched. The assembler filters
  fabric.mod.json's `mixins` and `jars` to what the chosen modules carry, adds the `killer560smod:module` entrypoints
  of modules with an `entry`, and writes `killer560smod/installed-modules.json` (commit, variant, `full`, module
  content hashes). `gradlew moduleArtifacts` is the same thing by its artifact name.

Who owns what (`modules/pack/ModuleSet`): a class by a descriptor's `owns.classes`, else the longest `owns.packages`
claim (subpackages included), else the `"*"` module; a mixin config by the package its mixins live in; any other file by
a descriptor's `assets` globs or `jars` name prefixes (`"jna"` owns `META-INF/jars/jna-<version>.jar`), else core. So
core holds every asset and bundled library until a feature module claims its own.
`modules/core.json` keeps one `owns` entry per line, sorted: every module move edits that list, and wrapped lines made
two branches that touched different entries conflict on merge.
Core also claims one single class that sits in a feature package, `routes/AsyncFileWriter` (ProfileManager's background save): it names nothing but
core, and a class claim costs no file move. (`ModCallbackTimes`, which FeatureGuard times every callback through, moved to `util`.)

A module whose descriptor says `"always": true` is in every picked jar, asked for or not: Player Cosmetics
(`modules/cosmetics.json`, with the Held Item Transform module and the libraries it requires). The catalog row keeps the
key, so a builder page can show it as required.

Flags: `-Pmodules=core` (or `core,x`) builds a jar of those modules, the `always` ones and what they require, named
`...-<variant>-only-core.jar` so it can never pass for a full jar; `-PnoAssemble=true` keeps the plain jar. The proof
that assembling changes nothing is `python tools/modcheck/compare-jars.py <plain jar> <assembled jar>`: same entry
names, same bytes in every entry, only `installed-modules.json` added. Run it after any change to the packer.

`Modules.installed(id)` says whether a module's code is in this jar (always true in a jar the assembler did not
write). The client entrypoint is `ModBoot` (core): core's first block (paths, profiles, ActionGate, ViewFreeze, config
migrations, render batching), then `Killer560ModClient` (every feature's registration, owned by legacy) only when
legacy is installed, then the module entrypoints. It must stay a separate class: the JVM verifies a whole class when it
loads, and verifying `Killer560ModClient` loads feature classes (a `new XScreen(..)` passed as a Screen), so a jar
without them died before its first line. Core's own later lines in `Killer560ModClient` (ServerLag, HotbarSelect,
BeforeMove, the menu key, Auto Update, crash and ban reports) move up into `ModBoot` as step 3 and Phase C untangle
them; until then a jar without legacy has none of those. Testkit 1205-core-only-boot boots such a jar to the title
screen and SKIPs on a full jar.

Lessons: Loom writes fabric.mod.json with a default `Gson`, so the assembler must too or a full jar's file changes
bytes; Loom adds `META-INF/jars/*` without a directory entry; the bash `java` on this PC is 21, so a build step that
starts Java uses the Gradle daemon's own `java.home`.

## Core hooks (modsplit-3a-1205)

Core asks an optional feature through a hook the feature sets, never by naming its class:

- `gui/UiHooks`: font version, glyph generation, Streamer Mode's "hide cheat UI", a previewed title look's colors, Item
  Rarity's box, Inventory Search's keep-above, the container cover, the terminal title test, the Menu Theme box's scene
  chip and Home's Check Updates button and line. Each has a default that draws and hides nothing.
- `GuiOverlays.overlay(path, draw)` (layers added before `GuiOverlays.register` keep their place between the overlay
  message and Dungeon Info) and the marker `GuiOverlays.CountsAsContainer`; `TypingDetector.source(predicate)`;
  `MenuThemedScreen.samplesOwnClock()`; `EspDepthTestHook.waypointDraw`.
- Profit: `ProfitTracker.source(tracker, opener, summary)` (a tracker with no source is not listed),
  `ProfitTracker.installer` (run before the first question, so nothing loads at boot), `ProfitScope.skyblockProfile`,
  `launcherAccounts` and `onRename`.

`LegacyHooks.install()` (legacy, first line of `Killer560ModClient`) sets all of them with lambdas, so no feature class
loads at boot; a feature that becomes a module takes its lines into its own `register`. `gui/profit/ProfitSources`, the
five feature profit screens, `FloorRates` and `gui/CapeDesignerScreen` are feature code and are claimed by legacy as
single classes. The accessors core uses (`BlinkReminderAccessor`, `CustomDataTagAccessor`, `MultiPlayerGameModeInvoker`,
`ZpewKeyMappingAccessor`, `ZpewMinecraftAccessor`) live in `util/mixin` and `killer560smod-util.mixins.json`.

Never core, always their own optional module: Click Sounds, Discord Rich Presence, Auto Update, Menu Theme and Streamer
Mode. `autoupdate` is out of core's packages (core keeps only `autoupdate/BuildInfo`, which also holds the repository
name). Still to invert: the Menu Theme box
inside ModScreen (core must draw Amber without the module), the hud editor's Health and Mana Bars code
(`playerstats`), `bugreport/ReportSnapshot`, `ServerTickClock`.

## Activities (modsplit-3b-1205)

"Is that feature busy" and "stop it" across packages go through `modules/Activities` by id, never the other feature's
executor class: `Activities.isRunning("autoroutes")`, `isDriving("ap3")` (it holds his movement keys this tick),
`label("autopuzzles")` (its name for chat lines), `stop("shortwalk", why)` (always handed on, as the direct call was;
`stop(id)` only stops one that is running). An id nobody registered reads as not running, with an empty label. A call
inside the feature's own package stays a direct call.

Ids (`LegacyActivities`, legacy, called from `LegacyHooks.install()`; each is a lambda, so nothing loads at boot):
`ap3`, `autoroutes`, `autoroutes.rotation`, `autoroutes.mimic`, `autoclear`, `autosecret` (Auto Secret / Secret Aura),
`mapwarps` (Interactive Map's ClearExecutor), `blinkcharge`, `shortwalk`, `bazaarflip`, `autosell`, `storagescan`,
`loadoutswap`, `maskswap`, `leap`, and the auto puzzles: `autopuzzles` (any of them, what Auto Clear and Autopilot wait
on) plus one each, `autopuzzles.beams`, `.blaze`, `.boulder`, `.icefill`, `.icepath`, `.quiz`, `.teleportmaze`,
`.tictactoe`, `.water`, `.weirdos`. Auto Clear, Auto Secret and each auto puzzle stay separate ids so they can become
separate modules. A feature that becomes a module moves its line into `ctx.activity`. Testkit 1205-modules-activities.

`macrostop` (the stop keys and the Emergency Cancel hold, its config and two mixins) is a core package: ActionGate,
ViewAim and every macro register with or ask it. Not routed here on purpose: Auto Sprint's `modDriving` (it needs AP3's
session and input questions too), the bug report snapshot, `RouteExecutor.stopReason`, `cancelForInteractiveMap`, and the
auto puzzles' result questions (`solvedByHim`, `endedSince`...), which are data and become a service with the automation
interfaces (3c).

## Automation hooks (modsplit-3c-1205)

Core's automation plumbing asks optional features through hooks too, set in `LegacyAutoHooks.install()` (legacy, called
from `LegacyHooks.install()`):

- `util/AutoHooks`: `cheatsDisabled` (Streamer Mode's Disable Cheats, asked first by ActionGate), `serverStill` (the
  input and sprint the server last heard are still: ActionGate's terminal click and StillHold), `blink` (a paused shot,
  a No Blink use that carries its own look, an owed look and the wire look: ActionGate and RightClick), `etherRays`
  (the etherwarp ray math RightClick's re-aim needs; null = no re-aim), `bodyTurned` (HandDigAim turned the body: a short
  walk re-keys) and `useSent` (a use-item packet is leaving).
- `ViewAim.engine` (`ViewAim.Engine`, Auto Routes' eased rotation; null = `aim` does nothing).
- `ServerCommands.blocker(predicate)` (Creation Cooldown) and `ServerCommands.localServer` (the sim answers its own
  roots and chat channels: `SimCommandRoots.answers`).
- `BlankProfile.extraSwitch(name, off)` (Auto Trap), `ModuleKeybinds.addExtra` for the four folded toggle keys and
  `ModuleKeybinds.oldBind`, `TurnBank.assets` (the theme-asset store the recorded turns download through), `ReportSnapshot.line(order, label, value)` for a bug report's automation.txt (core's own
  lines sit at 20 and 40; a feature picks its order around them).

Moved into core instead of hooked: the click reach (`TurnFirst.CLICK_REACH` and `clickRange`; CheatUtilsConfig points at them), `ItemNbt.skyblockId` (CheatUtils and ItemIdentity delegate to it), the `ms` text of
`ModCallbackTimes`, AP3's default file name (`SharedContent.AP3_DEFAULT_FILE`), and `witherdragons/ServerTickClock`
as a single claimed class (PerTickServerClock and ServerLag run on it; it names only core). Testkit
1205-modules-autohooks.

Lessons: a hook that gates a packet keeps the direct call's place in the method, so the order on the wire is the same;
a new activity id is not free (`Activities.stopAll` and `anyDriving` walk every id), which is why Auto Sprint's
`modDriving` still asks AP3, Auto Routes, the walker and Short Walk directly (it leaves with lib-movement).

Still naming features from core after 3c: the menu tables and `gui/tab` (Phase C), the hud editor and in-game renderer's
Health and Mana Bars layout (`playerstats`, its own interface), `ReportSnapshot`'s sidebar and state files (scoreboard and DungeonState: the libraries), and `ModBoot`'s one
line that runs `Killer560ModClient`.

## Dungeon library (lib-dungeon, libdungeon-1206)

`modules/lib-dungeon.json` (kind `library`, `strict`: a reference from it to any module but core fails the build) claims the
`dungeon`, `roomdatabase` and `dungeonclass` packages and, as single classes, DungeonState, DungeonRun, PartyTracker,
Floor7Tracker, ScoreboardData, ScoreboardPattern, P5State, WitherDragon, TerminalType, DungeonKeys, P3SectionTracker,
ScoreCalculator and IslandDetector. Legacy requires it. What the library asks a feature goes through a hook set in
`LegacyDungeonHooks.install()` (legacy, first line of `LegacyHooks.install()`):

- `dungeon/DungeonModel`: the room and boss questions (`isInBoss`, `currentRoomIndex`, `currentRoomEntry`,
  `currentRoomClayAndRotation`, `resetGeneration`, `roomEntryAt`, `roomWorldBounds`, `identifiedRoomsWithRotation`,
  `hasRoomStates`, `isRoomCleared`, `roomNameAt`, `currentRoomType`, `START_X/START_Z`). Every caller outside `livemap/`
  asks it; the map's scanner answers through `livemap/LiveMapRooms`. Without the map: boss = DungeonState's boss phase, no room.
- `dungeonclass/PartyStore` through `ClassOverrides.install/store()`: class picks, his last class and the last leap order,
  kept in the Leap Order's file (`leapmenu/LeapPartyStore`).
- `PartyTracker.simClasses` (the sim's teammate classes), `P5State.classOverride` and `WitherDragon.typeNames` (Wither
  Dragons' settings), `util/CachedChunks` (core: loaded or held by the Chunk Cache), `DungeonState.simYOffset` (the sim's
  floor height; `SimAltitude` stores it there).

The room scanner (libscanner-1206) is in the library too: `livemap/LiveMapFeature` is now only the grid (world scan, room
groups, rotation, boss latch), with `DungeonLayout`, `DungeonMapScanner`, `PartyMapIntel`, `DummyLevers`, `partydata/PartyRoomIntel`
and the `chunkcache` package (Chunk Cache, its mixins). The map's drawing stays in legacy (`livemap/LiveMapHudElement`, the
map-click cells in `InteractiveMapFeature`). Its hooks, set in `livemap/MapHooks.install()` from LegacyDungeonHooks:
`LiveMapFeature.addScanConsumer(name, on)` (the world scan runs while any consumer is on; a feature module that reads rooms
adds its own), `onReset`, `dungeonTick`, `simFloor`, `simRoomState`, `realBlock` (Clear Wither Doors), `DungeonState.simActive`,
`DummyLevers.simVersion/simRooms` and `ChunkCacheManager.mapKeepsChunks(Raw)`. `SimState` itself stays in legacy.
The library's trackers keep their old
registration calls (DungeonState and PartyTracker from the client entrypoint, P3SectionTracker from each feature
using it behind its own once-guard, DungeonKeys from Door Keys only: a module that needs keys without Door Keys must
register it, and its `register` has no guard yet). Testkit 1206-modules-libdungeon, 1206-libdungeon-only-boot (`-Pmodules=lib-dungeon`), 1206-modules-libscanner,
1206-libscanner-only-boot.
Not in the library yet: the room scanner (LiveMapFeature's grid and room groups, DungeonMapScanner, PartyMapIntel) and what
is built from it (`DungeonLayout`, `DummyLevers`), `SimState`, and ChunkCacheManager (a feature). A feature that needs the
real room answers needs the map module until the scanner moves into the library. The library's trackers keep their old
registration calls (DungeonState and PartyTracker from the client entrypoint, P3SectionTracker from each feature
using it behind its own once-guard, DungeonKeys from Door Keys only: a module that needs keys without Door Keys must
register it, and its `register` has no guard yet). Testkit 1206-modules-libdungeon, 1206-libdungeon-only-boot (`-Pmodules=lib-dungeon`).

## Item library (lib-items, libitems-1206)

`modules/lib-items.json` (library, strict, requires core and lib-dungeon) owns what many features read about items: item ids
(`ItemIdentity`, `ItemKeys`), the item repository and its stacks, rarity, Bazaar data (`BazaarApi`, `BazaarProduct`,
`BazaarCatalog`, `BazaarOrderLevel`), market and RNG item prices, item looks and icons, Container Cover and Item Protect's
checks, and the settings those read (Price Tooltip, RNG Meter, Item Protect, Item Browser). Two hooks keep it free of
features: the price settings stamp lives in `PriceTooltipConfig` (`PriceTooltipFeature.invalidate` forwards to it), and
`SkyblockItemStackFactory.packsOff` is set by `LegacyItemHooks` from Pack Disabler. Left out on purpose: the Profile
Viewer's data and API (`profileviewer/api`, `profileviewer/data`, `PetIcons`: they go with the social library),
`ItemValueCalc` (it reads the Auction House market) and `DungeonChestValuer` (Croesus and RNG Meter). core still names the
four settings classes from its tabs and `ProfileManager` (Phase C).

## Social library (lib-social, libsocial-1206)

`modules/lib-social.json` (library, strict, requires core, lib-dungeon and lib-items) owns the `relay`, `players`,
`interop`, `modchat`, `profileviewer/api` and `profileviewer/data` packages and, as single classes, PetIcons, the Profile
Viewer's and Party Data's settings, and the accessory data (`accadvisor/AccessoryCatalog`: the item catalog and NEU upgrade
families the Advisor and the Profile Viewer's bag share; `AccessoryRanker`, `AccessoryAdvisorConfig`). Mod Chat is in it
whole: `ModChatFeature` is what keeps the relay connected for every relay user (party data, Song Tag, Crystal Hollows
sharing). Core claims `relay/RelayAuth`, `relay/RelayEndpoint` and `relay/mixin`, so the crash, ban and bug reports reach
the relay with no library. lib-items gained `enchantcolors/EnchantNames` (enchant id to lore name, from
EnchantColorsFeature) and `EnchantColorsDefaults`; `scorecalc/ScoreCalculator` (lib-dungeon) holds the Prince and Bat
bonus lines (`ScoreCalculatorFeature`'s fields point at them).

Hooks, set in `LegacySocialHooks.install()` (legacy, called from `LegacyHooks.install()`), each a no-op without it:
`RelayClient.modUsers` / `modPresence` (Mod Tag's user table and presence), `RelayClient.uuidData` (a data packet that
needs the relay-stamped uuid, Song Tag; true = taken), `RelayTap.hello` / `lobbyEvent` (the lobby socket's hello and its
welcome/join/leave), `HypixelLocation.simGuest`, and in `ModChatFeature`: `partyRoomData` (Team Melody, Party Inner Loop; the lobby room question is core's `MiningHooks.wantsLobbyRoom`),
`songs` (Song Tag wants the relay) and `lineListeners` (Party Commands and Auto
Meow read a Mod Chat line).

Left in legacy on purpose: `partydata` (its payloads name Team Melody, Party Inner Loop and the map's rooms; the Party
Data feature), `Networth` (it prices through the Auction House market: lib-market) with `AccessoryBagView` (the Profile
Viewer's bag page), `interop/ModConflictWarnings` and `interop/SharingDefaults` (they name feature settings).
`Networth.View` is now `profileviewer/data/NetworthView`. Testkit 1206-modules-libsocial, 1206-libsocial-only-boot
(`-Pmodules=lib-social`).

## Movement library (lib-movement, libmovement-1206)

`modules/lib-movement.json` (library, strict, requires core and lib-dungeon) owns the planning and warping engine Auto Clear,
the Interactive Map, Auto Routes, AP3 and the fairy soul walker share: `TeleportUtils` (etherwarp ray math, the hotbar
etherwarp item's reach, `hopRange`, `standYOn`), `EtherwarpPathfinder`, `DungeonMapPathfinder`, `EtherSearch`,
`ExactWarpSearch`, `FloorGraphs`, `LevelEtherGrid`, `WarpGraph`, `WarpPace`, `AirOverride`, Short Walk with its planner and
physics (`ShortWalk`, `LocalPlanner`, `WalkPhysics`, `WalkTerrain`), Zero Ping Etherwarp's engine and settings
(`ZeroPingEtherwarp`, `ZpewSource`, `ZeroPingEtherwarpConfig`), `BlinkCharge` with `BlinkConfig` and `BlinkLog`,
`Ap3RouteCollide` (Blink Charge's collision), and Cheat Utils' shared helpers (`CheatUtils`, `CheatUtilsConfig`).
It is not marked `cheat` yet: legacy (legit) requires it, and its classes are in today's legit jar; it becomes a cheat
module when the features that name it leave legacy.

Left with the features on purpose: `ClearExecutor` (the map's trip runner; it keeps `hopRange`, `onPlanner` and
`clientTick` as its public face), `TripCache`, `AutoClearUtils`, `ClearNode` and `BloodRush` (the executor half), the zpew
mixins (Zero Ping Etherwarp's card, C28), and the Cheat Utils group's ticks (`cheatutils/CheatUtilsFeatures`, from the
client entrypoint). Moved into the library instead of hooked: `TripCache.refusesFirst` (pure, now on EtherwarpPathfinder),
the hotbar etherwarp item read (`EtherwarpHopper.range`/`hotbarItem` forward to `TeleportUtils.etherRange`/`etherItem`),
`EtherwarpOverlayFeature.standYOn` and `ClearExecutor.hopRange` (both forward), and `BlinkFeature.keysReadUnder` (now on
BlinkCharge). Zero Ping Etherwarp's Streamer Mode check asks core's `AutoHooks.cheatsDisabled` (the same answer).

Hooks, all in `pathfinding/MoveHooks`, set in `LegacyMovementHooks.install()` (legacy, from `LegacyHooks.install()`), each
a no-op without it: `ownsMovement` / `driving` (AP3, Auto Routes, the walker and Short Walk; Auto Sprint's
`modOwnsMovement` and `modDriving` ask these now), `clientTick` (ClearExecutor's tick count), `refusedLandings`,
`tripJobWaiting`, `blocksChanged` (TripCache), `plannerRan` (ClearExecutor's planner diagnostics), `blinkHolding` (Blink),
`lastLeapMs` (Fast Leap), `startUseItem` (vanilla's right click through Left Click Etherwarp's invoker), `simCanAct` and
`simGuest` (the sim). Testkit 1206-modules-libmovement, 1206-libmovement-only-boot (`-Pmodules=lib-movement`).
## Dungeon Sim module (sim, sim-1206)

`modules/sim.json` (feature, strict, category Dungeons) owns `roomsim` and `bosssim` (one module: the boss builds into the
floor sim), `gui/tab/SimSettingsTab`, the `sim-boss` assets and its `menu.json` (the Sim Settings tooltips and blurb). It
requires only core and the libraries (simlegacy-1206; before it, legacy). `roomsim/SimModule` registers it; legacy calls `Modules.loadHere("sim")` at the sim's old place in
`Killer560ModClient`, so its event handlers keep their order against every feature registered after it (`loadEntrypoints`
then skips it). Nothing outside the module names a sim class:

- `dungeon/SimHooks` (lib-dungeon): what the features ask the sim (active, can act, guest, generated floor, arrival
  hold, plan-built boss, Terror armor, keys, locked doors, key rooms, boss portal, a miniboss seen for the sim's mob
  looks, sim commands, break rules, run started/armed, theoretical wither doors, room state, room index, puzzle height,
  the sim menu). The sim installs its answers; each default is the answer of a jar without it (no sim world).
- Shared models moved out of the sim into lib-dungeon, the sim delegating: `dungeon/DashModel` (Hyperion/AOTV dash
  landing, Instant Transmission range, Superboom blast point and reach, which Auto Clear, Auto Beams and Auto Superboom
  predict with on Hypixel) and `dungeon/P3Gates` (P3 gate geometry for AP3's boom and Auto Superboom).
- The room captures are library data: `roomsim/RoomLibrary`, `RoomCaptureRotation` (with `clayCorner`), `RoomLShape`,
  `RoomDoors`, `RoomBraziers`, `RoomTileAudit` are claimed by lib-dungeon (the map's room prediction, Auto Routes'
  recorder and the map logger read them); legacy still starts their load after the title screen.
- `dungeon/SimHost` (lib-dungeon), the reverse of SimHooks: what the sim asks of other features (Diorite Glass, the boss
  solvers' restart, etherwarp ray, eye and landing, the etherwarp grid's floor mirror, Secret Waypoints, Auto Puzzles, the
  Quiz, Weirdos and Water solvers, Interactive Map room spots, Architect's Draft, Autopilot's key range, Auto Routes node
  counts, friends for co-op invites, Run Summary lines and names, the map's labels, door colors and type order). Legacy
  answers from `LegacySimHost`; each default is the answer of a jar with the sim but without that feature.
- Hypixel data the sim shares with features is library code: `puzzlesolvers/WaterBoards`, `bloodcamp/BloodCampData`,
  `dungeon/ArrowLayouts`, `dungeonalerts/SpringBootsTable`, `loadoutkeybinds/LoadoutSlots`, `secrets/SecretSkulls`,
  `ScoreCalculator.tabPuzzleName`, `DungeonLayout.sideCells`, the run record and history (`runsummary/RunRecord`,
  `RunHistoryStore`, `RunSummaryConfig`, `RunMapPainter`), `livemap/HeldMap` and `LiveMapReads` (teammates through
  `LiveMapReads.teammatesFrom`, set by MapHooks); WebP decoding is core `util/WebpDecode`.
- The sim module sets the library and core hooks it answers: `PartyTracker.simClasses`, `ServerCommands.localServer`,
  `LiveMapFeature.simFloor/simRoomState`, `DummyLevers.simVersion/simRooms`, two automation.txt lines.
  `DungeonState.simActive` and `HypixelLocation.simGuest` read `SimHooks`.
- The title screen shows its "Dungeon Sim" row only while `SimHooks.installed()`.

Testkit: 1206-modules-sim (menu), 1206-nosim-boot (`-Pmodules=legacy` jar: no sim class, no Dungeon Sim row, no
card, every tab builds), 1206-module-alone on the `-Pmodules=sim` jar.

## Feature modules: Mining, Foraging, Garden Plot Menu (modsplit-mining-1206)

The first feature modules (descriptors `modules/mining.json`, `foraging.json`, `gardenplotmenu.json`, categories Mining, Foraging and
Items, `omitFrom: ["testing"]`, so a testing jar leaves them out and `RemoveFor20.ACTIVE` stays the switch for everything else).
Each module's entry class (`mining/MiningModule`, `foraging/ForagingModule`, `gardenplotmenu/GardenPlotMenuModule`) holds what
`Killer560ModClient`, `ProfileManager`, `MenuCategories`, `ItemsTab` and `LegacyAutoHooks` used to hold for it: the feature
`register()` calls, the config reloads (`ctx.config`), the cards (`ctx.card`; the group and tab lists stay in
`gui/tab/MiningQolTab.cards()` and `ForagingTab.cards()`), the Structure Scanner key (`ctx.keybindExtra`) and Mining's two profit
sources. `MenuCategories` adds the Mining and Foraging category only when a module supplies cards.

- Tab classes in `gui/tab` and the two profit screens are claimed by class name in the descriptor (no file moved);
  `miningqol/BlockScan` is claimed by core (Foraging uses it). Mineshaft and Commission Block Colors are part of Mining.
- Other features reach them through `util/MiningHooks` and `util/ForagingHooks` (no-op defaults, set by the module): Auto Routes'
  treasure chest dig and use, Chat Tidy's tree gift filter and treasure line, Commission Mobs' glow (the Wither glow mixins),
  the particle packets (Wishing Compass, Invisibug), the Powder Break Sound swap in Click Sounds, the Beacon Tuner sound
  packet, Mod Chat's lobby room for Crystal Hollows sharing and the Metal Detector's action bar line. The Fiesta Flask use hook
  (`AutoHooks.useSent`) is set by the Mining module. Shared helpers went to core: `util/NameTagMobs` (the mob under a name tag,
  Golden Goblin and Beeheemoth) and `util/SlotBox` (the green slot box of the commission menu and the compactor preview).
- Hover texts and card blurbs of the tabs only these modules own live in `assets/killer560smod/modules/<id>/menu.json`
  (`{"tooltips": {key: text}, "blurbs": {tab class: text}}`), read the first time a hover is asked (`ctx.menu(resource)`; a
  `ctx.tooltip` call wins over it). Moved by script from `SettingTooltipsData`, `SettingTooltipsMining3` and `CardBlurbsData`.
- The three modules still `require` legacy: modcheck `mining -> legacy` is 50 classes naming 90 (islands, pathfinding, scoreboard,
  rngmeter, auction, dungeonalerts/SecretSound, relay...), `foraging -> legacy` 10/20, `gardenplotmenu -> legacy` 1/2; they fall
  away with the libraries. Nothing in core or legacy names them any more. The config file prefix rows in `ModPaths` and the HUD
  ids in `HudInGameRenderer` stay central (data only; the paths must be known at the early config migration).
- Registration now happens at the end of boot (after every legacy feature), not in the middle of `Killer560ModClient`.
- Testkit 1206-logic-feature-modules (module present = category, hooks and hover text present; absent = none); the jar without
  all three is the testing jar.

## Feature modules (modsplit-leaves-b-1206)

How a small feature becomes a module (done for quiver, realtime, crosshair, position; darkmode, freelook, shorts, zoom and
sessionrecorder follow): `modules/<id>.json` (kind feature, its menu category, `owns` the package plus the tab class that
still sits in `gui/tab`, `requires core`, `entry`), a `<Name>Module` class in the package, and these rows moved into its
`register`: the `X.register()` and `HudElementRegistry.register` lines from `Killer560ModClient`, the config's `load` from
`ProfileManager`, `ctx.card(category, Tab::new)`, `ctx.blurb` and `ctx.tooltip` for the keys only that tab uses. The rows
come out of `MenuCategories`, the folder tab (`HudElementsTab`, `DisplayTab`, `GeneralTab`), `CardBlurbsData` and
`SettingTooltipsData` in the same change. A tooltip key another tab also builds stays in core.

- `ModPaths` rows stay in core: `migrateAll` runs before any module registers, so a module's `ctx.path` would miss the
  first move of an old root file.
- The HUD elements and listeners of a module register after every legacy feature's (the entrypoints run last), so their
  order among independent features changes; none of these reads another's state.
- A legacy class that names a module's class guards the call with `Modules.installed("<id>")` (KitCheckFeature asks
  Quiver Display); a module that names AP3 (Advanced Position, Zoom) guards with `Modules.installed("legacy")` until AP3 is a module.
  `modcheck` still lists these as `legacy -> quiver` / `position -> legacy` lines.
- Not moved yet, on purpose: a feature whose package other legacy code uses without a guard-able call (Motion Blur's
  accessors are used by Held Outline, Window and Window Layout feed ProfileManager's borderless re-apply, Ability
  Cooldowns, Storage Overlay, Health and Mana Bars, Object Hider, Custom Scoreboard, Performance HUD, GIF Player and DVD
  are used by other features or by core).
- `compare-jars.py` accepts a different `fabric.mod.json` only when it equals the plain one without the
  `killer560smod:module` entrypoints. Testkit `1206-module-alone` boots a `-Pmodules=core,<id>` jar and builds its cards
  (SKIP on a full jar).

## Cheat cards with small hooks (modsplit-cheat2b-1207)

Six more cheat cards are modules (all require core + legacy): `mapcycler`, `lightsdevice`, `terminalaura`, and three members
of the Cheat Utils group claimed by class, `autogfs`, `autoult`, `autochocolate` (their feature, module and tab classes; the
group's shared settings stay in `CheatUtilsConfig`).

- Cheat Utils group: a member that is a module calls `CheatUtilsGroup.join(startTick, endTick, chat)`; its start tick
  still runs inside the group's one listener, right after Secret Aura's, so the order of the tick's interactions is unchanged.
- Map Cycler: the `roomcycle` search row (`ctx.searchCommand`) left `LegacyAutoHooks`
  and `SearchCommands`.
- Lights Device: the six lever positions are `dungeon/LightsLevers`, so Secret Aura, Secret Triggerbot and
  Full Block Ignore skip them in every jar. A Lever Aura file from before the split hands its Lights options to
  `LeverAuraConfig.lightsMigration(taker)`; options read before the module registered are kept until it does, and dropped
  without it.
- Terminal Aura: AP3's Term Aura node asks `AutoHooks.termAura` (null = the node finds no terminal);
  `terminalaura/TerminalStands` (stand math, Minecraft classes only) is claimed by core for AP3 and Terminal Triggerbot.
- Still in legacy, and what each needs first: Secret Aura (called by Auto Clear, Auto Secret, Auto Routes, four auto puzzles,
  Secret Triggerbot and Auto Close Chest: a service of about ten questions), Auto Sell with Quick Drop (Inventory Sorter's
  Clean drives six of its methods), Auto Mask (I4 Auto Mask drives `MaskSwapper` and its `Target` enum), Bazaar Flip (AH Flip,
  Bazaar Advisor, Calculator and the profit screens), Dungeon Breaker, Door Helpers and Experiments (5 to 19 outside users).
- Testkit 1206-modules-cheat2.
## The menu without the feature set (modsplit-coremenu-1206)

Core's menu names no feature tab, so a jar without legacy opens it (`-Pmodules=core` shows Home, Profiles and Cosmetics). Ownership:
legacy claims the package `gui/tab` (a longer claim than core's `gui`), and core claims its own tabs there by class name
(`BaseTab`, `FolderTab`, `CategoryTab`, `CollapsibleSection`, `KeyCaptureTab`, `MenuCategories`, `HomeTab`, `HomeMainTab`,
`DescriptionsTab`, `BanReportTab`, `CrashReportTab`, `CorrectionAlarmTab`, `ModulesTab`, `ProfilesTab`). A feature module
still claims its tab class in its own descriptor, which wins over both. A new tab in `gui/tab` is legacy's unless a
descriptor claims it; a core tab that names a feature class shows up as `core -> legacy` in modcheck.

- `MenuCategories.build()` makes Home, then each category that has a card from `MenuCategories.legacyCards` or from a
  module's `ctx.card`, then Profiles. A category nobody fills is left out (in a full jar all are filled).
- `gui/tab/LegacyMenu` (legacy) holds what `MenuCategories` used to: the old folders regrouped into categories
  (`categories`), Home's feature cards (`homeCards`, by position; `HomeTab.buildTabs` lists every position) and the
  feature rows of Home's Mod section (`homeRows` through `HomeMainTab.rows`: Notify Me Of Updates, Themed Main Menu,
  Replay Intro, What's New). `LegacyHooks.install()` sets the three hooks with lambdas. A Home feature that becomes a
  module (Click Sounds, Discord Rich Presence, Auto Update, Menu Theme, Streamer Mode) takes its `homeCards` line along.
- `BaseTab.isMenuThemePage()` replaces ModScreen's `instanceof MenuThemeTab`. The Open Menu key's poll is
  `ModScreen.checkOpenKey`; the feature set calls it from its tick handler as before, and `ModBoot` registers it only in
  a jar without legacy.
- Home shows a Modules card (`ModulesTab`, the module ids in the jar) only when `Modules.full()` is false, so a full
  jar and a testing jar are unchanged.

Still missing in a jar without legacy: the `/killer560` command (Command Prefix is a feature), the Edit HUD key, and
the Menu Theme row of Home (it draws Amber and its buttons need the Menu Theme page). Testkit 1206-core-menu.
## Dungeon automation (cheatauto-1206)

Two feature modules, both requiring core, the four libraries and legacy:

- `autopuzzles` (Auto Puzzles card): the `autopuzzles` package. Nothing outside it names its classes; other features ask
  through `autopuzzles/PuzzleHooks` (busy, which puzzle, the work note, the sim's failed puzzle, the Boulder teleport and
  Creeper Beams sound packets), each "not installed" by default.
- `autoclear` (Dungeons Autopilot card): the `autoclear` and `autosecret` packages, so Auto Clear, Auto Secret and the
  Autopilot that runs them. It requires `autopuzzles`; the Auto Puzzles module never names it (its two reads go through
  `ClearHooks`). Other features ask through `autoclear/ClearHooks` (busy and stop for Activities, the report line, the
  Autopilot switch, Secret Aura's and the Secret Triggerbot's hold, the map trip's queued clicks and stands, the teleport
  packet, the held use pick, Water Board's gap check, Party Inner Loop's four calls, the old toggle key).

Both register at their old place in the boot (`Modules.loadHere("autoclear")` and `("autopuzzles")` in
`Killer560ModClient`), so every tick handler keeps its order; Defend Melee, registered after the auto puzzles' tick on
purpose, goes in through `ClearHooks.lateRegister` at its old line. Kept in legacy as single classes because other features
read them: the three settings classes, `AutoClearTargets`, `KeyRooms`, `ChestClearRule`, `CostSamples`, `WeaponReach`,
`BatLog`, `PartyLoopPlan`, `InstaClearTracker` and `InstaClearStore`, `LeastWarpSearch`, `TourPlanner`, `AutoPuzzleUtil`,
`FreeCam`, `WaterGates`, and two pieces cut out of the features for Auto Routes: `autosecret/SecretSpots` (the chest that
has not spawned yet, the body distance) and `autoclear/HeldUseMiss` (a held use that meets a secret block goes in the air).
The modules' tooltips and blurbs are in their `menu.json`.

Not split yet: Auto Secret from Auto Clear. AutoSecretFeature calls the Autopilot (about 70 calls) and Auto Clear (about
20) and the Autopilot drives both; one card holds the settings of all three. They are one module until that is untangled.
Both modules are `cheat: false` for now, like lib-movement: a cheat module is left out of the legit jar, and the legit jar
still carries these classes. Testkit 1206-modules-cheatauto, 1206-module-alone (`-Pmodules=core,autopuzzles` and
`core,autoclear`).
## Main menu, themes and fonts (mainmenu, menumisc-1206)

`modules/mainmenu.json` (feature, category Cosmetics, no card: it extends Menu Theme) owns `mainmenu`, `menuthemes` and `fonts`
(one module: the themes bring fonts, music and backgrounds the main menu draws, and the fonts read the theme's font) plus
its `menu.json` (the Font, Main Menu and Theme Extras tooltips). It requires legacy (the scenes and chrome use HUD, compat,
the Mods list). `mainmenu/MainMenuModule` registers it; legacy calls `Modules.loadHere("mainmenu")` at the old place in
`Killer560ModClient`. What core and legacy ask of it goes through `gui/UiHooks`, whose defaults are a jar without it:

- `UiHooks.mainMenu` (themed title screen on, background, failure report, the Swap Accounts button, the Themed Main Menu
  switch, the pause-icons setting, the style list the intro offers, picking a style or Minecraft's own screen).
  Callers: `HomeMainTab`, `DisplayOptionsTab`, `IntroScreen`, the accounts title mixin and their screen background.
- `UiHooks.assets` (the on-demand download store: the Profile Viewer's panorama and, as `TurnBank.assets`, the recorded
  turns) and `UiHooks.themeSections` (the Font, Main Menu and Theme Extras sections of the Menu Theme page, which stays
  in legacy because the menu's own colors are core).
- `util/WebpDecode` is the WebP decoder, split off `WebpPictures` so the Profile Viewer and the sim help screen decode
  pictures without the module.
- The module also sets `UiHooks.fontVersion`, `titleColours` and `sceneChip`, and its config loads and refreshers run
  through `ctx.config` / `ctx.derived`.

## Pack Disabler, Object Hider and Hide Players (packdisabler, objecthider, menumisc2-1206)

`modules/packdisabler.json` (Cosmetics) owns the Pack Disabler feature and tab; `ItemLooks` stays in lib-items. The item
library reads `SkyblockItemStackFactory.packsOff()` (Bazaar icons asked Pack Disabler directly before); the module
replaces the hook with one that includes its own switch, legacy's default knows only the other mod's pack disabler.

`modules/objecthider.json` (HUD, two cards) owns `objecthider`, `ObjectHiderTab` and `HidePlayersTab`. Its settings class
`ObjectHiderConfig` stays in legacy (`legacy.json` claims it by class): Health and Mana Bars, the map's text shadow key, the
fire overlay and the Wither glow all read it. Teammates asks the hook `ObjectHiderConfig.hidesEntity`; the grounded-arrow
invoker Auto Blaze reads moved to `autopuzzles/mixin` (its own mixin config).

Not moved, with the reason: (Storage Overlay moved in libinv-1206, below),
Custom Scoreboard (`scoreboard` is read by 23 packages as the scoreboard parser: lib-market's step), Health and Mana Bars
(`hud/BarsSettingsPanel` builds its tab). Testkit: 1206-modules-mainmenu, 1206-modules-hiders, 1206-module-alone on the
`-Pmodules=core,<id>` jars.

## Inventory library and Storage Overlay (lib-inventory, storageoverlay, libinv-1206)

`modules/lib-inventory.json` (library, strict, requires only core) owns what ten packages read about Hypixel's storage
pages, as single classes in `storageoverlay`: `StoragePages` (page and backpack titles, the account and profile cache key,
default labels, the side button drawing and the capture of an opened page, the Storage overview and the Wardrobe into the
cache), `StorageOverlayCache`, `StorageOverlayConfig` (Storage Item Search and the Profile Viewer read its names and
colors), `StoragePageSlots` and `storagesearch/StorageSearchNbtCodec`. Legacy requires it and starts the capture
(`StoragePages.register()`, once-guarded, at Storage Overlay's old place in `Killer560ModClient`), so the cache fills in a
jar without the overlay. `SlotClickInvoker` moved to `util/mixin` (core: the terminal solver uses it too) and
`ItemNbt.lore` / `plainName` are core (`CheatUtils` delegates).

`modules/storageoverlay.json` (feature, strict, HUD, requires core, lib-items and lib-inventory, no legacy) owns the rest of
the package, `StorageOverlayTab`, its mixins and its `menu.json`. `StorageOverlayModule` registers it; legacy calls
`Modules.loadHere("storageoverlay")`. Hooks, all on `StoragePages`, each default the answer of a jar without the other side:

- `overlay()` (`highlightItem`, `setFocus`, `dumpSlot`), set by the module; `overlayOn()` and `overlayHides(title)` are what
  Inventory Theme, Inventory Search and Storage Item Search ask instead of the overlay's switch, false without the module.
- `scan` (Scan All: pages total, done, start) and `searchOpener`, set by Storage Item Search's `register`; the overlay
  draws neither button without them. `sideButtonWidth`, set by Inventory Sorter's Dump Into Chest.
- `itemTooltip` (default: vanilla's tooltip), `searchBarRect` and `gridMarks` (Auto Reclaim), set in
  `LegacyInventoryHooks.install()`.

Lesson: the per-tick re-capture runs while `!overlayOn()`, not while the switch is off, or a jar without the module but
with the switch saved ON would never fill the cache. Testkit: 1206-modules-libinventory, 1206-module-alone on the
`-Pmodules=core,storageoverlay` jar; its cases ask `Mod.storagePages()` for the readers. Custom Scoreboard is still not
moved (lib-market).

## Market library (lib-market, libmarket-1206)

`modules/lib-market.json` (library, legit, strict, requires core, lib-dungeon, lib-items and lib-social) owns the market
core the AH, Bazaar, flipper, chest value, Croesus, Profile Viewer and scoreboard features share: `AuctionHouseApi`,
`AuctionListing`, `AhMarket`, `BoosterCookie`, `BazaarOrderParser`, `BazaarOrders`, `ScoreboardExtraData` (cookie, bits,
powder, mayor), `DungeonChestValuer`, `ItemValueCalc`, `Networth` and `ProfileTracker` (the SkyBlock profile name).
`HypixelMarketPrices.SHARED` (lib-items) is the one price feed; `RngMeterEngine.PRICES` is the same object.

Hooks, all in `auction/MarketHooks`, set in `LegacyMarketHooks.install()` (from `LegacyHooks.install()`), each neutral
without it: `pricesChanged` (Price Tooltip's cache), `chestEssence` and `chestSellOffer` (Croesus's settings),
`mayorShown`, `bitsRaw` and `powder` (the custom scoreboard's Mayor line and sidebar reads), `profileChanged`
(the fairy soul store). Testkit
1206-modules-libmarket, 1206-libmarket-only-boot (`-Pmodules=lib-market`).

## Chat features (ms1209-chat-C2)

Six feature modules in the Chat category, each `requires core, legacy` and registered at its old place in the boot
(`Modules.loadHere`): `autocorrect`, `emotes` (no register of its own, Translate calls into both), `chattidy` (Chat Hider
and Copy Chat, one module because the two name each other), `partycommands`, `automeow` and `cringe` (its `/cringe`
command moved from `Killer560ModClient` into `CringeFeature.registerCommand`). Click Translate and Object Hider require
`chattidy`. Still in legacy: Translate, Spotify, Mod Chat, Image Preview, Mention Alert, Command Prefixes and Chat Keybinds
(they name each other or core command trees). Testkit 1209-modules-chat.

## Chat features, part 2 (ms1209-chat-C3)

`imagepreview` (Image Preview; requires `chattidy`, whose Chat Hider accessor it uses) and `mentionalert` (Chat Mention
Alert, its classes in the shared `qol` package), both `requires core, legacy` and registered at their old place in the boot. `imagepreview/ImageDecoding` stays in legacy
(`legacy.json` owns it): Gif Player's decoder calls it for still pictures, and the two exception types Image Preview throws
now live in it. Left in legacy on purpose: Translate (Leap Message, Score Calculator and a Name Changer mixin call it, and
it calls Mod Chat and Spotify), Mod Chat and Spotify (Translate, Voice to Text, Chat Tabs and the F5 name tag name them),
Command Prefixes (its `/killer560` tree opens the core menu), Chat Keybinds (Insta Clear Warning reads its shortcut list,
and the tooltip table builds rows from it). Testkit 1209-modules-chat3.


## Social features (ms1210-social)

`autoacceptinvites` (Auto Accept Invites), `bestfriends` (Best Friends and its tracker), `friendslist` (`/fl`) and
`profileviewer` (`/pv`), all `requires core, legacy` and registered at their old place in the boot. The two friend
stores, `PlayerLookup` and `PlayerHeadRenderer` are in lib-social (Auto Accept Invites, Party Commands, the sim, the
account list and the leap map read them); `ProfileViewerConfig` was there already. Chat Hider asks
`Modules.installed("autoacceptinvites")` before the guild-list line test, and the Friends List asks it for
`profileviewer` before opening a profile. The Social category has no legacy card left. Testkit 1210-modules-social.

## Items features, part 1 (ms1210-items-c5)

`armorhud`, `inventoryequipment` (requires `armorhud`: it reads that module's equipment cache), `inventoryhud`,
`autoanvil` (card cheat build only), `chestvalue`, `craftcost`, `gyrooverlay`, `hideeffects`, `itemalerts`,
`missingenchants`, `revertmasterstars`, `tooltipscroll`, `slottext` and `compactorpreview`, all `requires core, legacy`.
Those with a `register()` run at their old place in the boot. Inventory Theme's potion-panel mixin asks
`Modules.installed("hideeffects")`, the commission-menu slot mixin asks it for `compactorpreview`, and Slot Text adds its
per-kind hover texts itself. Testkit 1210-modules-items.
