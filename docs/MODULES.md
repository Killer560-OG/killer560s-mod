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
Core also claims two single classes that sit in feature packages, `lagdisplay/ModCallbackTimes` (FeatureGuard times
every callback through it) and `routes/AsyncFileWriter` (ProfileManager's background save): both name nothing but
core, and a class claim costs no file move.

Flags: `-Pmodules=core` (or `core,x`) builds a jar of exactly those modules plus what they require, named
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
(`playerstats`), `bugreport/ReportSnapshot`, the relay calls of the crash, ban and bug reports, `ServerTickClock`.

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
Health and Mana Bars layout (`playerstats`, its own interface), the relay calls of the crash, ban and bug reports
(lib-social), `ReportSnapshot`'s sidebar and state files (scoreboard and DungeonState: the libraries), and `ModBoot`'s one
line that runs `Killer560ModClient`.
