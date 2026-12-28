# Project rules: full wording (moved from CLAUDE.md, 2026-12-22, claudemd-condense-1222)

The short live form of each rule is in CLAUDE.md. This file has the details, reasons, dates and his quotes; when the two differ,
CLAUDE.md is newer. Superseded inside: every second PC line, and "never install a test jar there" for `26.3` (preview and latest jars
go there since 11-11).

## Build

```
./gradlew build                     # legit variant  -> build/libs/killer560smod-1.1.0-26.3-legit.jar
./gradlew build -PcheatBuild=true   # cheat variant  -> build/libs/killer560smod-1.1.0-26.3-cheat.jar
./gradlew build -Prelease=true      # official release: compiles dev tooling OUT
./gradlew build [-PcheatBuild=true] -PtestingBuild=true  # killer560's private jar, ...-26.3-<cheat|legit>-testing.jar: Untested and Bugged categories, Mark tested / Mark bugged, /k560tested; lists in testing/; deploy ONLY with --testing-instance-cheat/--testing-instance-legit NAME
python deploy-to-instances.py [--dry-run] [--jars-dir DIR]   # install into every Prism instance; writes minecraft/killer560smod-no-auto-update in each (Auto Update off there)
# every build (not only -Prelease, since jarsize-1104) drops JNA natives for platforms Java 25 cannot run on and rewrites the jar at deflate 9; -PnoJarTrim=true skips that, but the same pass always stamps "firmament:hide_from_modlist" into every nested jar (privacy/FirmamentGuard: beside Firmament the mod starts only if its mod list provably leaves every id of ours out, else it refuses to start; testkit 1214-firmament-modlist, 1214-logic-firmament-audit)
# PNG recompression: oxipng -o max --zopfli --nc --nb --np (without --nc/--nb/--np it turned cape/light.png grayscale and 70 others into palette PNGs; jarsize-1104). Report: killer560s-mod-logs/jarsize-1104.md
# The 4 main menu pictures are lossless WebP (Pillow lossless, method 6, exact), read by mainmenu/WebpPictures with the bundled TwelveMonkeys reader OFF the render thread and drawn once ready (decoding on it took 11-35 s on a loaded PC); a new painted picture goes the same way. GIFs: gifsicle -O3 (C:\Users\Hunter\tools-dl\gifsicle)
python tools/verify-artifact.py JARS_OR_DIRS [--git REPO]    # secret scan; deploy-to-instances.py, release-assets.py, dev-build.yml and killer560s-mod-logs/verify_gate.py all run it and stop on exit 1
# --auto-update-instance NAME: leave NAME to the mod's own Auto Update (no jar, marker removed); none uses it (2026-10-24: all 7 have the marker)
```

**Minecraft versions (killer560, 2026-11-01): 26.3 is the main version, 26.2 the second, 26.1.2 is dropped** (no more builds;
`src/mc26_1` is gone). Every change must build and run on both. The two exact command lines, with any of the flags above added:

```
./gradlew build                                                                                       # 26.3 (gradle.properties)
./gradlew build -Pminecraft_version=26.2 -Pfabric_api_version=0.160.0+26.2 -Pmodmenu_version=20.0.2  # 26.2
```

The Minecraft version is in every jar name, and one gradle run builds one version. The deploy script keeps
each instance on its MC version and installed variant, stages `.jar.pending` for a running one, and prints
each instance's BuildVariant md5; point `--jars-dir` at a folder holding the other version's jars.

Module split (modsplit-1205, in progress; plan killer560s-mod-logs/modsplit-1205/PLAN.md): since branch modsplit-build-1205 the
`jar` task builds through the module assembler (`ModulePack`) with warn-only `modcheck` and `moduleArtifacts`; `-Pmodules=core`
makes a core-only jar. Modules register through `modules/ModModule` (docs/MODULES.md); the assembled full jar must stay byte-identical to the plain one.

Both variants come from the same source. `build.gradle` generates
`com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED` from `-PcheatBuild`, and `DEV_TOOLS` from
`-Prelease`. Because they are `static final boolean`, javac folds every `CHEAT_FEATURES_ENABLED && x` down
to `false` in a legit build and deletes the branch, which is the point.

Versions, all from `gradle.properties` (check there, not here, if something looks off): Minecraft 26.3,
Fabric Loader 0.20.1 (the stable one Fabric meta lists for 26.3; the jar itself still declares `fabricloader >=0.19.3`, which is
also what Fabric API 0.165.0+26.3 needs), Fabric API 0.165.0+26.3, Loom 1.17-SNAPSHOT (resolves 1.17.21, builds 26.3 fine),
Mod Menu 21.0.0 (declares minecraft >=26.3-; 20.0.x stops below 26.3), mod version 1.1.0. 26.2 keeps Fabric API
0.160.0+26.2 and Mod Menu 20.0.2 through the -P overrides above.

Netty is not in `gradle.properties`: `build.gradle`'s `nettyByMinecraft` picks the Jar-in-Jar pair for the Proxy Client
(4.2.16.Final for 26.3, 4.2.15.Final for 26.2, both read off Mojang's version manifests) and the build re-checks it against
Minecraft's own.

`fabric.mod.json` declares `minecraft ~<major.minor>` (filled in from `minecraft_version`: `~26.3` / `~26.2`), `java >=25`, entrypoints `client` and `modmenu`.

- Switching variants needs `build/classes` cleared too, not just the generated `BuildVariant` source. After a
  cheat compile, deleting only `build/generated/sources/buildVariant` and compiling legit produced a wall of
  `error: cannot access Ap3FreezeState` / `Ap3EditScreen` / `Ap3RouteCache` - stale class files, not a real
  break. The same source compiled clean once `build/classes` went too (2026-09-29). A "cannot access <a class
  in this repo>" error is almost always this, not a missing dependency.

- Gradle does NOT always regenerate `BuildVariant` when only `-Prelease`/`-PcheatBuild` changes. After
  building a release jar, a plain `./gradlew build` left the legit jar still carrying `DEV_TOOLS=false`.
  Delete `build/generated/sources/buildVariant` between variants, and check the class hash - **`md5sum` of
  `com/killer560/hub/BuildVariant.class` unzipped from the jar, first 8 hex characters**, which a 2026-09-30
  sweep wasted time on by reaching for CRC32 and finding it did not reproduce:
  `8e95469d`=cheat+dev, `31a271c1`=legit+dev, `9d814aa3`=legit+release, `3a71edd5`=cheat+release (same on 26.3 and 26.2, checked 2026-11-01), `8193ef73`/`84d195e7`=cheat/legit testing
  (since `BuildVariant.TESTING`, 2026-10-07; before it `c7d5d8f5`/`1d821df5`/`f8fc20a1`). `javap -constants` on that class is
  the unambiguous check if a hash ever disagrees - it prints the booleans directly.

- Run gradle through Bash, not PowerShell: PowerShell wraps native stderr in ErrorRecords and splits compiler
  messages mid-line, so error counts and file paths become unreadable. Gradle also prints compiler output
  TWICE, so `grep -c "error:"` is double - the `N errors` line javac prints is the authoritative number.

- Merging branches that each edit `docs/FEATURES.md` left 11 features listed twice, each copy holding a change the other
  lacked (2026-10-24, fixed in 8dcac505). After such a merge, check FEATURES.md for a feature named twice before the Doc regen.

- `.gitignore`'s `secrets/` line also matches the source package `src/main/java/com/killer560/hub/secrets/`, so
  `git add <path>/secrets/X.java` of a tracked file (DungeonState, ...) aborts the WHOLE add with "paths are ignored"
  (2026-11-01). Stage it with `git add -u -- <paths>` or `git add -f` on the tracked file.

- `Set.of` / `Map.of` / `Map.ofEntries` with a duplicate throws at class init, and in a class loaded at boot that crashes the game before the title screen (profshare-1112 preview, 2026-11-12: profshare-1112 and basefail-1111 each added "killer560smod-sim-mob-looks.json" and "killer560smod-carnival-history.json" to `ProfileManager.EXCLUDED_FILES`; the merge was clean text and his 26.3 crashed at boot). After any merge run `python tools/dup-literal-check.py src` (exit 1 on a duplicate literal inside one call), and never install a preview jar into his instance before a boot test of that jar.

## Releases

**Releases.** Every jar carries `killer560smod-build.properties` (commit, minecraft, variant, testing, release) for Auto
Update. The Beta channel is dev-build.yml's "Latest Dev Build" (built `-Prelease=true`, with `SHA256SUMS.txt` and
`commit.txt`). A full release is made by hand: commit everything, build the four jars with `-Prelease=true` (clearing
`build/generated/sources/buildVariant` and `build/classes` between them, as dev-build.yml does) into one folder, run
`python tools/release-assets.py <folder>`, and attach the four jars plus `SHA256SUMS.txt` and `commit.txt` to the
release. Auto Update ignores a release without both files, and every release before 2026-10-11.

Signed updates (answers-autoupdate-sign-1212, once shipped): a jar with that change installs a release only with a valid
`SHA256SUMS.txt.sig` (Ed25519 over SHA256SUMS.txt + "commit <sha>\n"). Sign on this PC only, never in CI:
`node tools/sign-release.mjs <folder>` for a full release (key `~/.claude/secrets/autoupdate-signing-key.txt`; never
print or copy it). Older jars ignore the .sig. Beta (dev-latest) is signed by `km-scripts/signwatch-1212.mjs`, run by
every heartbeat (hb-all-1206.sh): it signs only a commit this PC pushed whose assets its CI run uploaded, verifies the
public download, and prints a PROBLEM line otherwise. A new CI build stays "not signed yet" until the next heartbeat.

## Theme assets

Theme assets on demand (themedl-1104): the full main menu pictures and the theme music loops live in `theme-assets/` at the
repo root, never in the jar. `python tools/theme-assets.py` writes the in-jar previews (a quarter size; Amber's full size at
medium quality) and the manifest `assets/killer560smod/theme-assets.json` (name, sha256, size) and copies the files to
`build/theme-assets/`; after changing a file, bump its `RELEASE` and upload those files to that GitHub release as a
PRE-RELEASE (never marked latest, or Auto Update's /releases/latest stops finding the mod). `mainmenu/ThemeAssets`
downloads through ModNet service `theme-assets` into the shared store's `theme-assets/`, never with the custom title
screen off, and never deletes on its own.

## Instances

Boot-test only in the Prism instance **26.3 Mod Only Test** (26.1.2 (Mod Only Test) until 2026-11-01), and close the game afterwards. The
instance **26.3** (26.1.2 (Dungeons) until 2026-11-01) is him actually playing — never install a test jar there, never boot it, and
never draw a conclusion from its log. A finished, tested batch does go there with every other instance
(`deploy-to-instances.py`, killer560 2026-09-27).

**Never use `prismlauncher.exe --launch`.** On 2026-09-30 it was given a folder a running Prism had not rescanned
and silently started one of his play instances instead. Boot-test through the testkit (it starts its own client), or
ask him. Never swap a jar over a running game; stage it as `.jar.pending`. Never blanket `taskkill javaw` - kill only
the PID you launched, and leave a client whose log shows a server join (he took the window).

**Instances** (remade 2026-11-01 when 26.3 became the main version; enumerate the directory, never trust this list - it
has been wrong before). Only our mod and Fabric API in each, no other mods (killer560, 2026-11-01). `26.3` (his play
instance, cheat: Minecraft options only, no mod settings), `26.3 Default` (cheat, Minecraft options only and no mod config,
to see what the mod turns on from first download), `26.3 Mod Only Test` / `26.2 Mod Only Test` (cheat; 26.3's carries all of
26.1.2 Mod Only Test's mod config, 26.2's that of `26.2 Cheat`), `26.3 Legit` / `26.2 Legit` (settings from 26.1.2 Legit), and
the private `26.3 Untested Cheat` / `26.3 Untested Legit`, which take only `-PtestingBuild` jars. No SIM recording instance.
Records (profit, run history, stats) are in the shared store, not in any instance. Of the old instances only
`26.1.2 (Dungeons)` and `26.1.2 (Mod Only Test)` (retired, 26.1.2 jar 67b77105 - never deploy to or boot them) and `26.2 Cheat`
(deployed like the others) still exist (checked 2026-11-02); delete the 26.1.2 ones only with his OK. Their mod config is
backed up in `killer560s-mod-logs/instance-backups-1101/`. The handoff file lists every instance with its deployed commit. `Title Screen GUI` (the main-menu preview instance, marker `killer560smod-title-screen-gui`, docs/TESTING-HOOKS.md) was
retired on 2026-10-16; it and eight older retired instances were deleted on 2026-10-26 (PC cleanup). Every
`options.txt` is a copy of Dungeons'. Mod Only Test
does not reach the instance he plays on: after work lands, check every instance by md5 and promote or delete any
leftover `.jar.pending` (on 2026-09-29 four were two builds behind). A new instance is invisible to a running Prism
until it rescans. 26.2 instances get the 26.2 jar (killer560, 2026-09-30); every jar name carries its MC version, and
each jar declares its own `minecraft` range on purpose - not a bug to widen away.

There is an anticheat harness at `C:\Users\Hunter\killer560s-mod-testkit` that runs features against a real
GrimAC on a real dedicated server. See its own `CLAUDE.md`. Harness system properties (network fakes/offline, no OS opens) are in **[docs/TESTING-HOOKS.md](docs/TESTING-HOOKS.md)**.

- A finished, tested main batch is deployed to EVERY instance, his play instance included (he said yes, 2026-10-26; that
  is `26.3` since 2026-11-01). Test or testing jars still never go into it, and it is never booted by us.

## Layout

Source under `src/main/java/com/killer560/hub/`, one package per feature area (`ap3`, `dungeonextras`,
`secrets`, `livemap`, `autopuzzles`, `terminals`, `leveraura`, `gui/tab`, `util`, …). Mixins live in a
`mixin` subpackage of the feature that owns them. Docs: `docs/FEATURES.md` holds the full text for every
feature; `README.md` holds the name list. Mining ships on main (killer560, 2026-11-04): `miningqol/`, `powdermining/` and `mining/` (pulled from staging-mining-3; its macros Auto Nucleus Run and Lobby Swapper stay there), all in the menu's Mining category (`MiningQolTab` groups); docs/CRYSTAL-HOLLOWS.md and docs/MINING-PLAN.md came back from the old shelf. The rest of
the post-2.0 staging work stays unpushed.

Shared pieces worth knowing: `util/ActionGate` is the mod-wide one-automated-interaction-per-tick arbiter
with actor priority; `util/SkyblockGate` is the "Skyblock Only" gate; `secrets/DungeonState` owns floor and
boss-phase detection; `util/ViewFreeze` holds the camera still while something rotates the real player.

Duplicate helpers (unify-1108): a HUD element with a constant id, name and default position extends `hud/BasicHud` (`super(id, name, x, y)`), not `implements HudElement` with four one-line methods; `bazaarflip/autopilot/FlipAction` has default `productId()`, `name()` and `order()`, so a record that carries no order overrides nothing. A config's plain on/off switches go in a `util/BoolFields` table, its file reads and writes through `ConfigJson.read/write` (never `JsonParser.parseString(Files.readString(..))` or a private pretty Gson), and box/line vertices through `util/BoxVerts` (`lineBox`, `filledBox`, `lineStrip`).

Main menu pictures: he (or a theme's designer) paints them and we only animate them (killer560, 2026-10-16) -
`mainmenu/PictureScene` is the pipeline (texture, patches, ripples, overlays); `TargetScene` and `MilkyWayTexScene` are specs.

Automation gates use `util/ModScreens.automationMayRun` / `blocksAutomation`, never `McCompat.screen(mc) == null` / `!= null` (killer560, 2026-11-26: automation keeps working in the mod's own menus; a raw screen test is only for the player's own keys and clicks, testkit 1126-logic-modscreens-gates; docs/LESSONS-AUTOMATION.md).

## Build standards

- BUILD STANDARDS for every feature and fix (killer560, 2026-11-04: what the size/FPS/scan passes of 11-04 enforced, now
  the default for all new code). FPS: nothing per frame or per tick that can be cached, event-driven or gated on the state
  it needs (in a dungeon, screen open); no allocation, stream or regex compile in render/tick paths; block scans ask section
  palettes first; disk, network and big parsing never on the render thread (saves on release or throttled, shared-store
  writes on `shared/SharedWriter`). Boot: nothing heavy in static init or the client entrypoint; load lazily. Size: fewest
  lines that stay clear; grep for an existing helper before writing one and never add a second copy (the dup passes merged
  dozens); delete dead code you touch; no large asset in the jar (big theme assets download on demand, previews only).
  Leaks: every listener, cache and map is bounded or cleared on world change. Mixins: chaining forms only (see below),
  targets verified. Render or tick changes run the perf gate; docs/LESSONS-PERF.md has the measured rules.

- COMMENTS ARE SHORT (killer560, 2026-12-04, on the 2,213-line experiments solver, 739 lines of it comments: "There is no
  reason stuff like that should be there"). A comment says in a line or two what the code cannot: why it is this way, a
  trap. No history (dates, "per killer560", his quotes, what a log once showed, what an older version did, which agent or
  branch): that goes in the commit message or a docs/LESSONS file. No comment that repeats the code. Pass trim-1204 cut
  the existing ones; `tools/comment-only-check.py <base>` proves a comment edit changed no code.

- Every failure found gets fixed, even in the middle of a size, perf or other pass (killer560, 2026-11-04: "If you find a
  failure fix it even during these changes/optimizations"). "Pre-existing" is a finding, not a reason to leave it: start a
  fix job (mod or test, whichever is wrong) and put it in WORKQUEUE.

SAME CHANGE EVERYWHERE (killer560, 2026-12-08: "anytime I ask you to change something you look at everything else using similar logic and change it. For instance the outline waypoint for etherwarp overlay that change should go to all waypoint style things"): a fix or style change he asks for is applied to every feature that shares that logic or look, not only the one he named (every waypoint-style outline, every HUD of that kind, every solver with the same bug). Before building, grep for the other users of the same helper, pattern or drawing code, change them together, and say in the ready line and the report which ones were included. If the change would alter something he plainly set apart, leave it and name it.

- `LOGGER.debug` never reaches his log. Minecraft's root log4j2 level is INFO, and a real client log
  (`26.1.2 (Dungeons)`, 29,596 lines, 2026-09-29) contains zero DEBUG lines. So a `.debug` call is not the
  spam and deleting one buys nothing; when hunting log noise, hunt `.info`. That is where it all was: the
  2026-09-29 trim cut INFO call sites from 783 to 273 and left WARN (276) and ERROR (86) alone.

- (killer560 2026-11-26: "If i ever ask you for a feature make sure you scan for the features you built a long time ago but are not in the mod": this scan now runs for EVERY feature request, and the worker brief states its result.) Before building ANY non-dungeon feature, look for it on the staging-* branches (staging-mining-3 holds most mining) and in shelved/: on 2026-11-03 powder chest/tracker/loot-filter features were rebuilt from scratch while staging-mining-3 already had them (killer560: "some of this is already built and you just need to pull it"). git ls-tree -r --name-only staging-<x> -- src/main/java | grep -i <topic>.

- DELETE MEANS DELETE (killer560, 2026-12-09: "If i ask you to delete a feature then make sure you arent shipping out its old dead code as well"): removing a feature deletes its code, mixins, config fields, helpers, resources, tooltips, blurbs, docs and tests, not only its menu card; the report lists the built jar's entries for it (zero left) and anything it alone used. Only the Remove-for-2.0 list keeps code on purpose.

- LOGGER MOD (loggermod-1116, killer560 2026-11-16: "never ask me about adding a logger ... lets not have it in my normal mod anymore ... make a second mod that is a logger only mod"): diagnostic logging for our own investigations lives ONLY in the separate private mod at C:\Users\Hunter\killer560s-logger (a second jar in his 26.3 mods folder, never pushed, never shipped). This repo gets no logger-only code and no private *-log-* branch goes into his jar (killer560s-mod-logs/latest-extra.txt). Never ask him before adding logging: add it to the logger mod, install it, and tell him only when a restart is needed.

- LOGGER SCOPE (killer560 2026-11-16 ~4:25 PM: "The majority of loggers do not need to be in every single game instance. There should however be some, mainly ... crash reports and ban reports ... my personal instance should have all types of loggers so you can see baisically what i am seeing"): the full logger mod goes ONLY in his personal instance 26.3, every recorder on, and since 2026-11-18 also in `26.3 Untested Cheat` ("put the logger thing into it and keep that logger updated"): every logger rebuild is copied to both. Every instance keeps only the main mod's own crash/ban reporting (crashreport/, Auto Report Bans + SessionLogTap, PacketGuard); new always-on diagnostics for everyone must be of that kind, anything else goes in the logger mod.

- A bug report must hold everything needed to fix the bug (killer560, 2026-12-05: "If someone sends you a bug report there is 0 reason for it to not have enough info to fix a bug"): when a report lacks something (zeeks's lacked his AP3 route), add it to the report zip in the same session instead of asking the player (branch bugrepfiles-1205), and fix from what is there meanwhile.

## Settings, files, profiles and records

Loggers come from `util/ModLog.get("killer560smod-…")`, never from `LoggerFactory` directly. In a dev or
cheat build that hands back the real SLF4J logger; in a release (`-Prelease=true`, `DEV_TOOLS == false`) it
hands back one that drops TRACE/DEBUG/INFO/WARN and forwards only ERROR, so a release jar is quiet without
a thousand call sites being guarded. `roomsim/` and `bazaarflip/` were the last two packages still calling
`LoggerFactory` directly, and so the last two still logging in a release; both went through `ModLog` on
2026-09-30, so a release jar is now quiet everywhere. Since 2026-11-01 every `ModLog` logger is wrapped (`RecordingLogger`) so Auto Report Bans'
`util/SessionLogTap` can keep the session's INFO+ lines in memory while that opt-in switch is on (also in a release); a logger
whose lines quote other players (chat, Mod Chat, party, friends) must be added to `SessionLogTap.SKIP`.

RECORDS are not settings (shared-stats-1101, killer560 2026-11-01: profit and stats "combinable" across instances): the
Croesus claim log and run memory, RNG Meter item log, Experiments and Bazaar Flip profit, NPC sale count, run history,
best friends and egg hunts live in ONE store for every instance on the PC, `%USERPROFILE%\.killer560smod\shared\`
(`accounts/<uuid>/` for one player's own), listed in `shared/RecordCatalog`. Read and write a record only through
`SharedRecords.file(kind)` + `SharedRecords.load/save`: a save takes an OS file lock and three-way merges onto the disk
(counters add, keyed entries union, what this instance removed stays removed), so two games never overwrite each other. A
new record type gets a `RecordCatalog.Kind` with its merge policy (which numbers are COUNTERs, how array entries are keyed).
An instance's old file is folded in on first use (a byte-identical copy never twice) and moved to
`<game dir>/killer560smod-records-moved/`. A testkit client gets a sandbox store in its game folder, emptied at start.
`tools/shared-records/run-test.sh` tests the merge and two JVMs at once; `combine.sh` folds Prism instances in by hand.
SNAPSHOT BEFORE THE READ (sharedloss-1222): the merge takes an entry that is in the base (what this game last read) and not in
the save as removed here. Four stores queued their read on `SharedWriter` but built a save from what they held before that read
was in, so the first save of a game could delete all it had not seen: `sim-mob-looks.json` went from 189 entries to 1 on
2026-11-24 (wiped 11 times by 12-22) and `route-times.json` lost its history. Such a store changes its record on the writer,
through `SharedRecords.update(file, copy or null, change)`; a store that reads synchronously before its snapshot is safe. A
throttled save also needs a flush at `CLIENT_STOPPING`. A save that drops over half of a file keeps the old one beside it as
`<name>.shrunk-<ms>`, a file that is no JSON object is kept as `.corrupt-<ms>` (newest 3 of each); after a player's own reset
the copy is expected, any other one is a bug to look into. Testkit 1222-menu-moblooks-keep, 1222-logic-costsamples-early,
1222-logic-practice-early, 1222-logic-sharedfile-holes, 1222-logic-chocolate-exit.

SHARED FOLDERS (univfolders-1104, killer560 2026-11-04): imported menu backgrounds (`ThemeBackgrounds.folder()`) and the GIF / audio folder (`GifPlayerFeature.folder()`) are ONE folder for every instance, `shared/backgrounds/` and `shared/gifs/` under the record store root (a testkit client: its sandbox), through `shared/SharedFolders.folder(name, legacyConfigFolder)`; the first use moves the old per-instance folder in (same bytes once, different bytes kept as `name-2`). They are user files, not records, and are in `ProfileData.EXCLUDED_NAMES` ("gifs", "menu-themebackgrounds"): a profile keeps which GIFs are on, never the files. The converted-audio cache stays per instance (`GifPlayerFeature.CACHE_FOLDER`). Testkit 1104-ui-univfolders.

ONE ACCOUNT, ONE FILE (carrytracker-account-1223): the in-game account switcher moves `SharedRecords.file(kind)` to the new
account's file in the middle of a game, and the merge takes whatever is saved there as that account's own. Carry Tracker had no
listener, so the second account's file took in every carry of the first. An `accounts/<uuid>/` store therefore keeps the
`SharedFile` its memory was read from and saves to that one, names the file when a change is made (on the writer another account
may be signed in already), and reads the new account's file on `SharedRecords.onAccountChange`. Never start a counter over at 0
for the switch: on the way back the merge takes the drop as this game's own change. Testkit 1223-logic-*-account.

Every config path goes through `util/ModPaths.config("killer560smod-<name>")`, never `FabricLoader.getConfigDir()`
directly: files live in `config/killer560/<category>/<feature>/` under their unchanged names, and the folder is
picked from the prefix table in `ModPaths` (add a row for a new feature, or it lands in `other/`). Code that lists
setting files uses `ModPaths.settingFiles()`. The client entrypoint's `ModPaths.migrateAll()` moves old root files in. `ModPaths.config()` does NOT
create the folder (since 2026-10-26): a save creates its parent first (`Files.createDirectories(path.getParent())` or
`ModPaths.forWrite(path)`), and a folder lister treats a missing folder as empty. `migrateAll` also moves
`ModPaths.RETIRED_NAMES` (removed features' files) into `retired/` (never deleted, never in a profile), sweeps
`FORMER_FOLDERS` (now including `other/`), puts a leftover beside the copy in use into `retired/` too (one that is newer
than the copy in use stays, with a WARN), and removes empty category and feature folders. `MapLogger` keeps the newest 20 map logs.

Every setting must survive a restart: add the field, load it, save it, and expose a getter and setter. A new config
class's `load` also goes in `ProfileManager.reloadAllConfigs`, or applying a profile is undone by its next save (testkit
320 names the class; Pack Disabler missed it, 2026-10-07). That includes a class that is not a `*Config` singleton: one that
reads its file once behind a `loaded` flag needs a public `reload()` that puts the defaults back first and then reads (a
profile without the file deletes it). Streamer Mode, Legit GFS, the sim loadout, Cape and the sim filters were missing until
2026-11-02; 320's name audit now reads every class in the jar and fails on any that names a profile setting file without
ProfileManager naming the class (`ProfileReloadCases.NAME_ALLOWED` holds the few reasoned exceptions).
Every key is read with a `ConfigJson` getter (check an array entry with `isJsonPrimitive` first) and every save goes
through `ConfigJson.write`, so a damaged value costs only itself and a crash cannot leave half a file; testkit
1222-ui-config-badvalue and 1222-ui-config-atomic-save sweep every config. A setting that moves to another file, or a
default that would switch off what a player already had on, gets a row in `configversion/ConfigMigrations` (run for every
version older than the row's); testkit 1222-ui-release110 starts on release 1.1.0's own files. Release "26.1.2 (final)" has
1.1.0's number too: its row runs for a stamp without `minecraft` where the tour was never shown; testkit 1223-ui-release2612
starts on its files, and a setting removed or renamed on purpose goes on the "gone" list of `release2612.json`. An entry of a
cache or a player's list is read the same way, one by one (1223-ui-cache-badentry).

Any other file or folder a feature keeps under `config/killer560/` (named `killer560smod-*`) stays out of profiles unless
`profiles/ProfileData` names it (since 2026-12-23; before, it rode along by default): one that belongs in a profile needs a row in
`CARRIED_NAMES` and its files in `CARRIED_FILE`, and, when the feature holds it in memory, its re-read in
`ProfileManager.refreshDerivedState`; a secret, cache, download, log or history still goes in `ProfileData.EXCLUDED_NAMES`. Content the player BUILDS (AP3 routes, Auto Routes, Auto Trap captures, Waypoint Routes, etherwarp waypoints, Breaker Aura configs, Inventory
Sorter layouts, the Posmsg list, Cringe lines, imported check marks/fonts/click sounds/theme music) is SHARED by every profile on the instance (profshare-1112,
killer560 2026-11-12): it goes in `ProfileData.SHARED_NAMES`, which no profile saves, replaces or resets (a plain `.json` there
is not a setting file either); which file is SELECTED stays a per-profile setting,
and its store re-reads on apply only when the selection changed (`reloadIfSwitched`), never a shared store whose file did not
change (Auto Routes' reload stopped a running route and discarded a recording on every apply). `profiles/SharedContent` folded
every profile's old copy in once (marker `shared-content-merged-v1.txt` in the profiles folder; only files missing live are
copied; a live file always wins and nothing is written beside it: the first version wrote "<name> - Semi Legit.json"
copies into his 26.3 AP3/Breaker folders on 11-12 23:54 and he wants only his own files there). Testkit 1112-ui-profile-shared-routes.

A plain `killer560smod-*.json` file is a SETTING file to the profile code whatever it holds, so a data `.json` (orders, caches,
records) goes in `ProfileManager.EXCLUDED_FILES`, or a profile apply copies an old copy in or deletes it; until 2026-11-02 the
`.json` names in `ProfileData.EXCLUDED_NAMES` did nothing (ProfileData only judges data entries; `isProfileSettingFile` honors them now).

Quiz answers (quiz-answers-remote-1214): the jar's `assets/killer560smod/puzzles/quiz-answers*.json` are overlaid by
`killer560s-site/site/quiz-answers.json` (`version` must rise above `QuizAnswers.BUNDLED_VERSION`; an empty list withdraws
an answer; never publish a guess). `game_version` ("SkyBlock v0.28", as main's join message names it) is the update every count was
checked for: until it equals the update main names, the solver shows counts as guesses. `km-scripts/quizupdate-1214.py` checks the file
(every patch scan and daily); `km-scripts/quizledger-1223.py` lists per server what Oruo proved since the last update and what is still
unproved, and `--site` makes the corrected file (dry run; it never deploys). A change to the bundled files bumps BUNDLED_VERSION and
BUNDLED_FOR and goes into the hosted file too.

## Menu, tabs, search and text boxes

Every mod text box is a `gui/CommitEditBox` (`ThemedEditBox` extends it), never a bare `EditBox`. NO SET BUTTONS
(killer560, 2026-12-14: "remove the set button across every single feature in the mod. i shouldnt need to set the value it
should just be there once i finish typing"; replaces the 11-01 rule that added them): what is typed applies and saves by
itself once he finishes (typing pause, Enter, leaving the box, closing the menu). Buttons that create something (Add, a new
name) stay. Search boxes / live filters, chat inputs and sign screens stay unwired. Testkit 1101-ui-textbox-enter covers
every reachable box.

Every settings box in a card has a visible label (killer560, 2026-12-09, RNG Meter's bare "10": "needs a label ... to show what you are actually setting"): `BaseTab.boxLabel` (left of the box) or `boxLabelAbove`, the box message the same text (one tooltip key), a number box beside a slider `exactLabel`; testkit 1209-ui-textbox-labels.

A setting that steps through values is built with `SettingsButtonWidget.cycling(label, (btn, dir) -> ...)` and its
`step` helpers: left click forward, right click back, wrapping (killer560, 2026-10-11); testkit 806 finds them by `isCycling()`,
which since 2026-10-20 is true only for `cycling(...)`: a plain `builder(...).secondaryPress(...)` (Door Keys' colour rows,
right click = Auto) is not a cycler, and 806 treating it as one opened the colour picker and failed every row after it.

A tooltip key is its label, and labels are also built outside gui/ (config enum labels such as
`TerminalSolverConfig.OverlayColor`, `ScoreboardEditorScreen`, `InventoryCustomizeScreen`): rename both together, or the
hover vanishes (1c10b812 renamed the keys to British and missed those). Testkit 513 compares every hover with its fixture
plus `menu-layout-merged.json`, and 511 every tab: an intended change goes in that file the same day.

Menu placement (killer560, 2026-10-07): every feature is its own tab (a card in the Option A menu, 2026-10-12) in its
category - no combined folders (only Secrets and Puzzle Solvers group tabs, at his request). Cheat-only tabs go in one
block at the BOTTOM of their category (the menu draws it under a red "Cheat" header), never directly under the legit tab
they go with, and cheat-only settings go at the bottom of their tab under a red `SectionHeaders` header. The categories
are put together in `gui/tab/MenuCategories`; a new tab still goes in its old folder class (`DungeonTab`, `ItemsTab`...).

Order (killer560, 2026-10-14: "sort them alphabetically or something of your choosing"): inside a category the legit cards
are alphabetical by display name ignoring case, then the cheat block alphabetical too (`MenuCategories.cheatLast` does it,
so a new tab needs no position); Secrets and Puzzle Solvers sort their own sections the same way (Solver Highlights, once first, was removed 2026-10-18; each solver has its own highlight rows).

Menu search (killer560, 2026-11-02: "i keep searching for things we have and I cant find them"): `gui/MenuSearch` reads each tab
once per search through `BaseTab.searchScanWidgets()` with `BaseTab.isSearchScan()` true. A tab that leaves its rows out while
its switch is off writes the gate as `if (!cfg.isEnabled() && !isSearchScan()) { return widgets; }` (96 gates did on
2026-11-02), or its settings cannot be found while it is off; a tab with collapsed sections builds them open in the scan (Ap3Tab's
pattern). Never put a network call or a side effect in buildWidgets: the search builds every tab. Common words a player types go in
`MenuSearch.SYNONYMS`, phrases in `SearchAliases`; spacing is ignored ("auto pilot" = "autopilot") and, only when no card matched, words off by a typo (1 edit for 4-8 letters, 2 for 9+) are listed after every exact hit; testkit 1102-ui-search-queries holds 100 real queries. A new client command
gets its owner card in `gui/SearchCommands` (by name, by the handler's class or package) or a reason in `NO_CARD`: testkit
1102-ui-search-commands walks the live dispatcher and fails on any mod command with neither (killer560, 2026-11-02: "i search
invsort and the inventory sorter doesnt show up even tho it is the command"). A README name that is not a card name gets a
`SearchAliases` entry (1102-ui-search-readme searches every one).

Inside a tab the feature's on/off switch is still BUILT as the first row (search, card and tests read it), but the drawer no longer SHOWS it (offbanner-1209, killer560 12-09: "I want an option on the setting card to toggle like there is in the top right, but inside the card i want a better way of someone realizing if they didnt actually turn a setting on or off"): `ModScreen.buildContent` drops a single master row and, while the feature is OFF, puts a red "OFF: these settings do nothing" banner with a Turn on button on top and draws the rows dimmed (still usable); the drawer's top-right switch is the one switch. A tab that is really several features side by side (Dungeon Queue)
has no switch over the whole: each feature keeps its own, and the tab lists them in `BaseTab.masterToggles` so the card
(`gui/MasterSwitch`) is ON while any is on and OFF only when all are; never add a "X as a whole" row that gates independent
switches (the 2026-10-13 ones were removed 2026-10-14, files with the old key OFF load with every part OFF). Testkit 515-518.
Testkit 511-514 check it on cheat, legit and testing jars.

A feature that can be off has a real ON/OFF switch (`onOffButton`), never an Off/None value in a selector (killer560,
2026-11-02, Chat History's card had no switch: "this needs an actual toggle"): the switch is the first row, the selector
after it has no Off value and shows only while ON, and the value is kept while OFF so OFF then ON restores it; a saved file
from the selector era migrates Off to the switch off. Chat History and the Cape section were fixed (realswitch-1102);
Menu Theme is a pure settings page (no switch). Testkit 530 steps every selector on every card without a switch.

A feature folded into another tab (Secret Triggerbot into Secret Aura) keeps its own toggle key through
`ModuleKeybinds` EXTRAS under its old card id, so a saved bind carries over; its row sits in the host tab. The one
exception is Thorn Triggerbot (killer560, 2026-12-23: "remove the triggerbot keybind option"): no key, no row, and
`ModuleKeybinds.load` drops a bind saved before (testkit 527).

A row whose feature runs on its own flag (not gated by the tab's first switch) is an independent feature and goes in
`masterToggles`, and it must be built even while the first switch is off (an early `return` hides it from `switchRows`);
otherwise the card reads OFF while it runs (Architect's First Draft and 11 more, menufix-1102). A row the tab only shows
under a parent switch must not run without it (Simon Says Party Tracker, Send Melody Progress now follow theirs). Testkit
525 switches every listed row on alone on every card and pins the 1102 tabs' lists.

- A cheat-only feature's README name goes in the `**Cheat Build Only**` line, never a category line with "(cheat)": testkit 1102-ui-search-readme skips only that line on a legit jar, so Swap To Drill On Pigeon failed it on legit (ship-1104b, 2026-11-04). Its new tab goes in 511's `newCheatLeaves`.

## Text, names, docs, Discord

Automation chat (killer560, 2026-10-16): a running auto says only that it started or stopped, a server correction and
a real failure; every progress line goes through `ModChat.log` (same words, logger `killer560smod-chat`, testkit LogTap
tag "(chat)"). The sim says only what Hypixel says, at Hypixel's pace.

A new feature gets its name in the README list and its full text in `docs/FEATURES.md`, then the website's
features page is regenerated (`C:\Users\Hunter\killer560s-site\build-features-1126.py`, deployed by the website worker; the features Google Doc was retired and trashed on 2026-11-26, killer560: "we will fully use the website from here on out"). Sharing and receiving settings default ON. The GUI is orange-themed by default (Amber), but EVERY part of the mod follows the chosen menu theme (killer560, 2026-11-04: "all parts of my mod should match the theme of the mod. so if someone has the green theme and has my crystal hollows map the border shouldnt be orange it should be green"): screens, HUDs, maps and borders take their accent/border colors from the active theme, never a hardcoded orange (a color the player set for that one element stays); fixed amber chrome goes through `gui/ThemeAccent` (docs/LESSONS-MENU.md, testkit 1104-ui-themematch-audit). Never carry
his typos into a command, label or alias.

Spelling is AMERICAN in everything the mod shows or writes (labels, tooltips, chat, HUD, logs, testkit matches,
the Discord posts and the website): color, center, gray, armor, defense, canceled, optimized.
Game and Hypixel text stays as the game writes it, and so do config keys, saved-file names and anything the code
matches (killer560, 2026-10-24: "should be american not british").

Every aura reach slider is measured from the eye to the EDGE of the block (an entity: its hitbox edge), never to its center
(killer560, 2026-12-02: "I want all to be to the edge that way it's very easy to understand as a user"); branch auraedge-1202.

Cringe lines update with the mod (`cringe/CringeLines.java`): `cringe-lines.txt` carries `#k560` lines, a hash stamp of the
built-in list and the hash of every built-in line ever offered, so a new built-in line is added on the next load and one
the player deleted never comes back. Edit the built-in list freely; there is no counter to bump.

Croesus run memory (`croesus/CroesusRunMemory.java`) never guesses: a run it cannot place reads "not looked at", never
hidden and never another run's state. A run moves later only by as many joins as the time since it was seen allows, it
crosses into a later page only behind a join that page's own runs show, and a head at the front of page 1 that fits no
remembered run is a new run (testkit 888, 906-908).

Never track a `HANDOFF.md` in the repo; handoff notes live only in
`C:\Users\Hunter\.claude\killer560s-mod-HANDOFF-PRIVATE.txt`. The Discord bot token lives at
`C:\Users\Hunter\.claude\secrets\killer560smod-discord-bot-token.txt` and is never printed or committed.

The features Google Doc is retired (trashed 2026-11-26); never link it. Feature text for players is https://killer560smod.pages.dev/features.

A Discord update covers three places: #changelog (mod), #roadmap (edit the pinned message), and
#testkit-updates (1553951359810670692) for testkit changes - the last was missed for a week until 2026-10-05.

@Claude_Bot answers only Staff-or-higher members (and the owner), in any channel of killer560's server; it answers mod questions, runs mute/unmute/purge/warn itself after its own rank checks, answers a staff reply's original message, and logs work requests to killer560s-mod-logs/DISCORD-INBOX.md (owner-triggered = "owner-approved"), looks up live Skyblock stats (networth estimate, skills, cata, slayers, money, status, auctions) and Bazaar/BIN/firesale data itself through sblookup.py (the Hypixel key never leaves it), and saves the crash reports the relay posts as it into killer560s-mod-logs/crash-inbox/ with a "crash" inbox entry, never acting on them (devbot-1105, C:\Users\Hunter\killer560s-devbot; start.sh/stop.sh, status file status.json, last_alive_epoch).

## Safety rules for automation

These are his, they are about getting banned, and they are not negotiable. Never write position or velocity
directly (`setPos`, `setDeltaMovement`) and never use fractional movement input — discrete key presses only.
A server correction is always honored (never fought) but never stops anything: see the first lesson below. Never clamp or wrap simulated yaw at 0-360; Hypixel treats an uncapped
running rotation value as the normal signal. Pitch is always kept within -90..+90. Anticheat *deception*
features: on 2026-10-25 he asked for Blink, Inventory Walk and Zero Ping Etherwarp and had them built and shipped
(cheat build only, off by default; blink-1025). Zero Ping Etherwarp stays CAMERA ONLY (his decision 2026-10-25; in both builds 2026-10-26 to 2026-11-02, cheat-only again since: "all zero ping etherwarp stuff should be cheat only nothing in legit"): the
character is never moved client-side ahead of the server, so the setPos rule above stands. Blink AP3 is not built.

BLINK ON HYPIXEL MAIN = WATCHDOG BAN (2026-12-01 4:10 PM, 30-day ban #01B46791 on his account): a test I gave him (Blink Hold,
Hold Ticks 20, while sprinting in a menu, for Inventory Walk on main) ran 27 holds in under 2 minutes, each releasing ~20 moves /
~5 blocks at once with 5-block server pullbacks; Watchdog banned him 2 s after the last. Never ask him to test Blink Hold or Charge
on Hypixel main, and never give him a repeated-trial test of any deception feature there; such tests go to alpha or the Grim testkit
only. (The holds kept the SkyBlock Menu open 20-30 ticks against 8-13 without, still closing; no Inventory Walk fix on main.)
CHANGED 2026-12-02 ~12:30 AM (killer560: "no i will test them on main that is important. i tested on a free account worth
nothing it was 0 loss to me."): the banned account was a free throwaway. Deception tests on Hypixel main ARE allowed. Which
account he uses is his call: the "throwaway account only / never on his own main account" wording was the coordinator's own and he
struck it the same day ("You can strike the warning because I know what and what not to test on my main account"). Keep tests short.

INVENTORY WALK POSITION WRITES (killer560, 2026-12-02, asked about the menu-walk method that puts him slightly off vanilla movement:
"You can write my position if you would like so long as it does not flag grim."): for Inventory Walk only (cheat, default off) a method
may write position, and only with zero Grim flags on default AND experimental. Every other feature keeps the no-setPos rule above.

SAME-TICK GRIM CASES (killer560, 2026-11-05: "that is unacceptable for something like that to have not been thought of
and tested", after the old Leap Takes Target's Look (removed 2026-11-18) was shipped tested only with an idle tick after its turn). Any feature that
turns the look, swaps the hotbar, sends a click/use/attack or answers a teleport is tested on default AND experimental
Grim with the player's own likely actions landing IN THE SAME TICK as the feature's: a right-click use (use_item carries a
look), a container click, an attack, a hotbar swap, a teleport accept, and a second run of the feature itself. Assert on
the wire (WireCapture) that both went out in that tick before trusting a clean Grim result. An idle-after test is not a
Grim test.

A setting that flags is not shipped with that value (killer560, 2026-10-27: "if a setting is flagging then it shouldnt be
pushed with that setting. SImple as that."). Test every new cheat setting at its HIGHEST value on GrimAC's default config
AND with `experimental-checks: true` (testkit: a checkout whose `run/testserver/config/GrimAC/config.yml` says so); a value
that flags is capped below or the setting removed (Arrow Align Frames Per Tick was dropped for MultiInteractA/B,
2026-10-27). Kept-teleport Blink is not an exception: it must not flag (killer560, 2026-11-11: "if it is flagging i would rather you fix it"). A short server hitch (~130 ms) mid-shot that draws TimerLimit on a full 20-tick Blink bank is accepted too (killer560, 2026-12-05: "Leave it as is"; no margin tick). A lag spike of 900 ms or more mid-Hold that draws TimerLimit is accepted too (killer560, 2026-11-04: "Keep holding"); Charge never flags under lag (it sends held answers after 150 ms without a ping, keeping the bank). Long Charge under a server that keeps stalling sends no position for over 2 s and draws experimental BadPacketsR: accepted too (killer560, 2026-11-04: "Accept it, like TimerLimit"; a sooner position brings BadPacketsV back). Burst Multi Break is an owner exception too
(killer560, 2026-11-02): Breaker Aura's "Burst Multi Break (flags newest Grim)" switch (default OFF, only with Multi Break on)
brings back the pre-d2da5856 burst that GrimAC's experimental MultiBreak flags; its label says it flags, and tests accept
MultiBreak* only while it is on. Also accepted under it (killer560, 2026-12-04: "that is fine"): experimental GroundSpoof while he stands on a pick Burst dug and the server refused.

(Added 2026-10-20: the working rules that now apply. Each is in the handoff file too, which is the fuller record.)

(Added 2026-10-26, killer560:)

- **Nothing in this mod ever stops, pauses or disables on a server correction** (killer560, 2026-10-06): it calls
  `util/ServerCorrections.report` (chat line + `ModSounds.playCorrectionAlarm()`) and carries on from the corrected position.

## Secrets and other servers

- **Never open or sign into another mod's own server unless its owner is fine with it.** NoammAddons' owner asked us to
  stop authenticating into `ws.noamm.org` (2026-11-01); the NoammAddons bridge was removed and `util/ModNet.forbidden` refuses
  `ws.noamm.org` and `api.noamm.org/hypixel/*` (testkit 1101-noamm-never). Read a co-installed mod's state in-process
  (`interop/LocalModBridge`) instead. The room database download from `api.noamm.org/na/data` (public, no auth) stays.

- **No secret ever goes in this repo or a jar** (security audit 2026-10-27, `killer560s-mod-logs/security-audit-1027.md`).
  v1.0.0/v1.1.0 shipped a Hypixel key XOR'd in `HypixelApiKeyProvider` - obfuscation is not protection, and it is public
  forever in those jars and in history. A key the mod needs goes in the relay as a Worker secret behind an endpoint, or is
  the player's own, stored in its own non-`.json` file listed in `ProfileData.EXCLUDED_NAMES` (or a `SECRET_FIELDS` field).
  `tools/verify-artifact.py` (shapes, the owner's secrets by sha256 from `~/.claude/secrets` + `~/.claude/secret-fingerprints.json`,
  embedded-key code, user paths) gates every deploy and release; CI also runs gitleaks with `.gitleaks.toml` and fails on a hit
  (a reviewed false positive goes in `.gitleaksignore` by fingerprint). A ship runs the same scan locally before pushing:
  `C:/Users/Hunter/tools-dl/gitleaks/gitleaks.exe git --config .gitleaks.toml --redact --no-banner --exit-code 1 --log-opts="<origin tip>..HEAD" .`
  (ship 7's CI scan failed on the folder name "leftclicksecrets" in ModPaths, 2026-11-05; fixed in 4e54b164b). Native libraries inside Jar-in-Jar jars carry their
  own builders' paths (JNA): reported as warnings only.

## Remove for 2.0 and staging work

- After-2.0 (staging) features are NEVER shipped - not to main, a jar, an instance or GitHub - until 2.0 is pushed.
  "Under no circumstances." Only dungeon/main work ships before 2.0.

(killer560, 2026-11-26: "there are quite a few features that I want removed once we release 2.0 and do not want in any test
jars. make this section called the remove for 2.0. make sure you have a list of all features there.") A feature listed here
ships normally to every instance before 2.0, is taken OUT for the 2.0 push and put back right after it, and is never in a
testing jar (`-PtestingBuild`, the two Untested instances): gate its registration out when `BuildVariant.TESTING`. Build each
one as its own package with ONE registration point, and write its removal and restore steps in the handoff file's 2.0
checklist. Every feature he names for this goes on the list the same turn, and every worker brief for one says so.

CHANGED 2026-12-01 (killer560: "Go ahead and remove things from the mod that will be removed for 2.0"): the listed features are now
OFF in every build (`util/RemoveFor20.ACTIVE` false; branch remove20-now-1201), code kept for a one-line restore after 2.0;
the removed README/FEATURES text is in docs/REMOVED-FOR-2.0.md. Audits scan only what ships in 2.0.

The list is NOT posted in Discord (killer560, 2026-12-11: "you shouldnt need the list for remove for 2.0 because they should already be removed"). They had not been: remove20-now-1201 sat unshipped until 12-11.

The list (keep it complete; add the date and his words):

- ALL Mining features (the menu's Mining category: `miningqol/`, `powdermining/`, `mining/`; the README's Mining line names
  them, 39 on 11-26).

- ALL Foraging features (the menu's Foraging category, `foraging/`; 9 on 11-26).

- ALL Farming / Garden features (none on main before 11-26).

- Garden Plot Menu (garden-plot-menu-1126; asked by AGreenMan, killer560 11-26: "it goes into every instance before 2.0 just
  it will be removed when i push 2.0 and added right back after it. dont have it in the untested cheat jar though").

NOT on the list: Ender Nodes (endernode-1128) is a Misc card that stays in every build and in testing jars (killer560 11-28:
"no put it in misc. not on th remove for 2.0").

- Drill Fuel Bar (moved out of Health and Mana Bars 12-09, drillfuel-1209; killer560: "The drill fuel bar should not be part of health and mana and bars. That should be its own setting for mining only, so it will not be in the mod yet."): a Mining General card (`miningqol/DrillFuel`, `gui/tab/MiningDrillFuelTab`, `MiningQolConfig` drillFuel* fields), registered by the Mining module so it follows the Mining gate. Health and Mana Bars now offers only Health, Mana, Defense, Vitality and XP bars (statbars-only-five).

- Anti Macro Check (antimacro-hold, 12-13; killer560: "do not have it in the mod yet since we dont really have a macro yet", "save it for post 2.0"): out of every build until after 2.0, and cheat only when it returns.

- Look Command (lookcmd-1128; killer560 11-28: "add a /look command toggle option. it will be its own setting in farming for
  the removed before 2.0 thing ... make it cheat only"): cheat-only Farming card, typed yaw and pitch to 5 decimals, a hotkey
  and `/look` that smooth-turn to the exact angle.

- Auto Debuff is OFF this list again (killer560 12-22: "add in all that m7 stuff again i have a way of testing it now"); it was held 12-14 to 12-22. Cheat builds only, default off, testing jars too (Untested).

- Waypoint Routes (killer560 12-13: "do not have waypoint routes yet in the mod save that for post 2.0"): the card and its
  commands are out of every build until after 2.0; code kept.

- Emotes and cosmetics (answers-1212; killer560 12-12, "Are Emotes part of 2.0?": "no"): the planned animated emote wheel and
  wearable cosmetics from the roadmap. Not built on origin, so nothing to gate; the roadmap lists them After 2.0. The shipped
  Chat Emotes card (`emotes/`) is NOT on this list (killer560 12-12, asked whether it comes out too: "no keep it").

- Post-2.0 staging (2026-10-25): farming, mining, slayer, rift, fishing and island work lives on unpushed `staging-*` branches Carnival (the whole event feature set) was added to this shelf on 2026-11-18: `staging-carnival` / `staging-carnival-tk`, see the CARNIVAL IS SHELVED entry in the lessons below.
  (`staging-combined` merges them). Automation is cheat-block only, default OFF. `ModPaths.settingFiles()` also lists `other/`,
  and import keeps the locked update and sharing keys (testkit 981).

- CARNIVAL IS SHELVED (carnivalshelve-1118, killer560 2026-11-18: "for everything related to carnival remove them from the testing jar they will not be shipped for 2.0 since it isnt carnival for me to keep testing. save them just like the mining things"): the whole `carnival/` package, its tabs (CarnivalGroup, Tracker, Fruit Digging, Zombie Shootout, Catch a Fish, the cheat autos and triggerbots, Auto Shovel Swap), `SettingTooltipsCarnival`, `tools/fruitsim`, the Carnival Games row of Auto Dialogue, the HUD ids, ActionGate CARNIVAL_HOTBAR/WORLD, the DungeonAlertsPackets shovel sound hook, card blurbs, search aliases and docs are out of origin/26.3 and every jar. The full working code is kept on LOCAL, never-pushed branches `staging-carnival` (mod, cut from origin/26.3 eb29d1370) and `staging-carnival-tk` (testkit, from origin/master bc499dd6: Carnival1110/1111/1114/1114b cases, CarnivalSuite, CarnivalUiCases 3760-3776). Data kept so it survives the return: the `carnival` row in `ModPaths` (config files killer560smod-carnival-*.json stay in skyblock/carnival, not in other/), `RecordCatalog.CARNIVAL` and its `ProfileManager.EXCLUDED_FILES` entry (the shared carnival-history record is never deleted, moved or turned into a profile setting), the scoreboard Carnival patterns/event, PackDisabler's CARNIVAL_SHOVEL model map, ReforgeTable's CARNIVAL_MASK, and Auto Dialogue's rule that it never answers 'Carnival ...' NPCs; none of those needs Carnival code. An old saved toggle key or HUD entry for a removed id is ignored. To bring it back after 2.0: merge staging-carnival (rebase onto the new tip first) and staging-carnival-tk, then re-add what the shelving removed from lists: menu-layout-merged.json (newLeaves, newCheatLeaves), UiSuite's 3760-3776 block and CarnivalUiCases.CASES skips, ThemeMatchCases' carnival.Fruit allowance, fabric.mod.json's CarnivalSuite, the pattern catalog (regenerate), README/FEATURES text, and the lessons deleted from code-lessons.md and LESSONS-AUTOMATION.md (still in git history of origin/26.3 before this commit). Carnival lessons that mattered: the autos stop only on Escape or the Emergency Cancel Key, the shovel mode is read from the item model, a clue counts only the neighbors unknown when it was dug.

- POST-2.0 WORK IS THEORY ONLY (killer560, 2026-12-06: "I don't want any of it really tested ... all the testing for each section after 2.0 releases"): staging-area module splits and other post-2.0 work get compile, modcheck and jar-identity checks only, never a testkit, clientslot or second-PC run.

## Where the docs are

Two topics have their own files, because they had grown to half this one:
**[docs/SIM.md](docs/SIM.md)** for the dungeon sim (`roomsim/`) - room captures, floor generation,
secret placement, doors and altitude - and **[docs/AP3.md](docs/AP3.md)** for AP3's nodes and align
physics. Read the relevant one before touching either area. Feature-specific lessons (Bazaar, HUD
elements, Superpairs, Instant Transmission, item identity, gametest, `AttackBlockCallback` per tick, slider clamps) are in
**[docs/LESSONS.md](docs/LESSONS.md)**; automation runtime ones (Auto Routes on GrimAC, chain timing, ViewFreeze, key
range) in **[docs/LESSONS-AUTOMATION.md](docs/LESSONS-AUTOMATION.md)**. GUI, HUD and rendering ones are in **[docs/LESSONS-GUI.md](docs/LESSONS-GUI.md)**. Sim lessons (the sim answers as the server, solver scans, heights, room answers, sim RNG) are in **[docs/LESSONS-SIM.md](docs/LESSONS-SIM.md)**. The Room Recorder was removed on 2026-10-04 and lives at git tag
`room-recorder-last`; the last section of docs/SIM.md says how to restore it.

- **Code lessons live in `.claude/rules/code-lessons*.md`** (split out 2026-11-03 to save tokens, split by area 2026-11-30): `code-lessons.md` holds the general ones
  (mixins, versions, chat patterns, config; loads for any `src/` file) and `code-lessons-<area>.md` (routes, sim, mining, music, inventory, grim, gui, dungeon, timers, tools, bazaar, net) each load only for their own packages. A new lesson goes in the file for its area (general only if it applies to all code). Before editing source without having read one, read the file for that area.

- Docs are split by topic since docs-condense (2026-10-25): LESSONS.md, LESSONS-AUTOMATION.md, LESSONS-GUI.md and SIM.md are
  indexes to LESSONS-{AUTOCLEAR,ROUTES,AUTOMATION-PUZZLES,DUNGEONS,HUD,MENU,MINECRAFT,PERF}.md and SIM-*.md. Add a lesson to the
  topic file; a branch that appends to an old monolith conflicts on merge.

- Feature-package notes (Crypt census, Chat Hider, Inventory Sorter loadout, tick timers and ping pacing, Defaults-off, Structure Scanner, Ghost mobs, Untested pass, Look Key, Fast Leap guard, Breaker Aura Burst, Friends List, Sim starred mobs, Shutdown guard, Zero Ping Dungeon Breaker, Proxy Client bypass, Carnival fold, Charge stall, config load()) are in the `.claude/rules/code-lessons-<area>.md` file for their package (moved there 2026-11-30; originally "Moved from CLAUDE.md 2026-11-19").
