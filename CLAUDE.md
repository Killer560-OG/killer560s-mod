# killer560s-mod

A Fabric client mod for Hypixel Skyblock, mostly Catacombs dungeons: solvers, HUDs, timers, a dungeon map, and (in one of the
two build variants) automation. Personal toolkit that friends also use.

Rules here are in short form (condensed 2026-12-22). Read on demand, all in the main checkout `C:\Users\Hunter\killer560s-mod`:
- `docs/LESSONS-PROJECT.md`: full wording, his quotes and details behind the conventions, settings, menu, safety, instance and 2.0
  rules below. Read the matching section before adding a setting, tab, record type, shared folder or theme asset.
- `docs/LESSONS-SHIP.md`: read before running or debugging a ship lane, gate, preview or testkit run.
- `.claude/rules/code-lessons.md` (loads for any `src/` file) and `code-lessons-<area>.md` (routes, sim, mining, music, inventory,
  grim, gui, dungeon, timers, tools, bazaar, net; each loads for its own packages). Read your area's file before editing source.
- `docs/SIM.md` before touching `roomsim/`, `docs/AP3.md` before touching AP3. Topic lessons: `docs/LESSONS.md`,
  `LESSONS-AUTOMATION.md` and `LESSONS-GUI.md` (indexes), `LESSONS-{AUTOCLEAR,ROUTES,AUTOMATION-PUZZLES,DUNGEONS,HUD,MENU,MINECRAFT,PERF,SIM}.md`.
- `LOGS\LANES.md`: how the pipeline works today. A new lesson goes in the file for its topic; only a live rule comes here.

`LOGS` means `C:\Users\Hunter\killer560s-mod-logs`, `km-scripts/` means `C:\Users\Hunter\km-scripts\`.

## Build and run

Java 25 and a JDK on `JAVA_HOME`; Gradle wrapper, Fabric Loom. Run gradle through Bash, not PowerShell (it prints compiler
output twice; trust javac's `N errors` line).

```
./gradlew build                     # legit -> build/libs/killer560smod-1.1.0-26.3-legit.jar
./gradlew build -PcheatBuild=true   # cheat
./gradlew build -Prelease=true      # official release: dev tooling compiled OUT
./gradlew build [-PcheatBuild=true] -PtestingBuild=true   # testing jar (Untested/Bugged categories, /k560tested)
./gradlew build -Pminecraft_version=26.2 -Pfabric_api_version=0.160.0+26.2 -Pmodmenu_version=20.0.2   # 26.2, any flag above added
python deploy-to-instances.py [--dry-run] [--jars-dir DIR] [--testing-instance-cheat NAME] [--testing-instance-legit NAME]
python tools/verify-artifact.py JARS_OR_DIRS [--git REPO]   # secret scan; gates every deploy and release
```

- 26.3 is the main Minecraft version, 26.2 the second; 26.1.2 is dropped. Every change must compile on both. Versions live in
  `gradle.properties` (check there, never from memory); Netty for the Proxy Client in `build.gradle`'s `nettyByMinecraft`.
  Each jar declares its own `minecraft` range on purpose; do not widen it.
- Cheat and legit come from one source: `BuildVariant.CHEAT_FEATURES_ENABLED` / `DEV_TOOLS` / `TESTING` are `static final`, so
  javac deletes the dead branch. Gate cheat code with `CHEAT_FEATURES_ENABLED && ...`.
- Switching variants: delete `build/generated/sources/buildVariant` AND `build/classes` first ("cannot access <class in this repo>"
  is stale classes). Check a jar with `javap -constants` on its `BuildVariant.class`.
- Before trusting a deployed jar, read the commit in its `killer560smod-build.properties`.
- Assets: PNGs through `oxipng -o max --zopfli --nc --nb --np`, big painted pictures as lossless WebP through
  `mainmenu/WebpPictures` (decoded off the render thread), GIFs through `gifsicle -O3`. Full menu pictures and theme music are
  downloaded on demand from `theme-assets/`, never put in the jar (`tools/theme-assets.py`; its release is a PRE-RELEASE).
- A full release is made by hand (four `-Prelease=true` jars, `tools/release-assets.py`, `SHA256SUMS.txt`, `commit.txt`, signed on
  this PC only with `node tools/sign-release.mjs`). Never print or copy the signing key, never sign in CI. Steps:
  docs/LESSONS-PROJECT.md "Releases".
- Modules register through `modules/ModModule` (docs/MODULES.md); the assembled full jar must stay byte-identical to the plain one.
- `Set.of`/`Map.of`/`Map.ofEntries` with a duplicate crashes at class init: run `python tools/dup-literal-check.py src` after any merge.
- After merging branches that edit `docs/FEATURES.md`, check no feature is listed twice.
- `.gitignore`'s `secrets/` also matches the package `hub/secrets/`: stage those files with `git add -u -- <paths>`.

## Instances

- We boot nothing in Prism ourselves. Tests run through the testkit, which starts its own client; the one Prism instance for a boot
  test is `26.3 Mod Only Test`, and it is closed after. Never use `prismlauncher.exe --launch` (it started a play instance).
- `26.3` and `26.3 Untested Cheat` are where he plays: never boot them. Read both logs and configs when a report does not match.
- A finished, tested batch goes to EVERY instance, his included. `26.3` also gets the newest work automatically
  (`km-scripts/latestjar-loop.sh`, plus `LOGS\latest-extra.txt`); preview jars go into `26.3` only, after a boot test of that jar.
  The two Untested instances take only `-PtestingBuild` jars, with every push until 2.0; testing jars go nowhere else.
- Never swap a jar over a running game: stage it as `.jar.pending`. After work lands, check every instance by md5.
- The set (2026-12): `26.3`, `26.3 Default`, `26.3 Legit`, `26.3 Mod Only Test`, `26.3 Untested Cheat`, `26.3 Untested Legit`, `26.2 Cheat`, `26.2 Legit`,
  `26.2 Mod Only Test`. 26.2 instances get the 26.2 jar.
- Only our mod and Fabric API in each instance. Never deploy to or boot the retired `26.1.2 (...)` ones; deleting them needs his OK.
  Enumerate the instances folder, never trust a list. A client whose log shows a server join is his: leave it.

## Layout

- Source: `src/main/java/com/killer560/hub/`, one package per feature; mixins in the feature's `mixin` subpackage. `docs/FEATURES.md`
  holds each feature's text, `README.md` the name list.
- Shared pieces: `util/ActionGate` (one automated interaction per tick, by priority), `util/SkyblockGate`, `secrets/DungeonState`
  (floor and boss phase), `util/ViewFreeze` (camera still while the real player turns), `util/ServerCorrections`, `util/ModPaths`,
  `shared/SharedRecords`. Automation gates use `util/ModScreens.automationMayRun` / `blocksAutomation`, never a raw
  `McCompat.screen(mc) == null` test (automation keeps working in the mod's own menus).
- Reuse before writing: a fixed HUD element extends `hud/BasicHud`; on/off switches go in a `util/BoolFields` table; config files go
  through `ConfigJson.read/write`; box and line vertices through `util/BoxVerts`.
- He or a theme's designer paints menu pictures; we only animate them (`mainmenu/PictureScene`).
- The anticheat harness is `C:\Users\Hunter\killer560s-mod-testkit` (own `CLAUDE.md`); hooks in docs/TESTING-HOOKS.md.

## Build standards for every feature and fix

- FPS: nothing per frame or tick that can be cached, event-driven or gated on the state it needs; no allocation, stream or regex
  compile in render or tick paths; block scans ask section palettes first; disk, network and big parsing never on the render thread
  (shared-store writes on `shared/SharedWriter`). Render or tick changes run the perf gate (docs/LESSONS-PERF.md).
- Boot: nothing heavy in static init or the client entrypoint. Leaks: every listener, cache and map is bounded or cleared on world change.
- Size: fewest clear lines, grep for an existing helper first, never a second copy, delete dead code you touch, no large asset in the jar.
- Mixins: chaining forms only, targets verified with `javap`.
- Comments: a line or two on why, or a trap. No history, dates, quotes or branch names, nothing that repeats the code
  (`tools/comment-only-check.py <base>` proves a comment edit changed no code).
- Loggers come from `util/ModLog.get("killer560smod-...")`, never `LoggerFactory`. A logger that quotes other players goes in
  `SessionLogTap.SKIP`. `.debug` never reaches his log; hunt noise in `.info`.
- Every failure found gets fixed, even in the middle of other work; "pre-existing" starts a fix job, it is not a reason to leave it.
- SAME CHANGE EVERYWHERE: a fix or style he asks for goes to every feature sharing that logic or look. Grep for the other users of the
  helper or pattern first, and name them in the ready line and report. Leave alone, and name, what he plainly set apart.
- DELETE MEANS DELETE: code, mixins, config fields, helpers, resources, tooltips, docs and tests all go; report zero jar entries left.
  Only the Remove for 2.0 list keeps code on purpose.
- Any feature request: first look for an old build (`git ls-tree -r --name-only staging-<x> -- src/main/java | grep -i <topic>`,
  `shelved/`, tags) and state the result in the worker brief.
- Diagnostics for our own investigations go ONLY in the private logger mod `C:\Users\Hunter\killer560s-logger` (never pushed or shipped),
  installed in `26.3` and `26.3 Untested Cheat`, both kept updated. Never ask before adding logging; tell him only when a restart is
  needed. The main mod keeps only crash and ban reporting.
- A bug report must carry everything needed to fix the bug. If something is missing, add it to the report zip in the same session
  instead of asking the player, and fix from what is there.
- A nicked player has a VERSION-1 UUID: test for a real player with `util/PlayerKind.isPersonId`, never `version() == 4`.

## Settings, files and records

- Every setting survives a restart: field, load, save, getter and setter; and its config class's `load` (or a public `reload()` that
  resets the defaults first) goes in `ProfileManager.reloadAllConfigs` (testkit 320).
- New features and switches default OFF unless he says otherwise. Sharing and receiving settings default ON.
- Paths: `util/ModPaths.config("killer560smod-<name>")`, never `FabricLoader.getConfigDir()`; add a row to its prefix table for a new
  feature; it does not create the folder, a save does (`ModPaths.forWrite`). Removed features' files go in `RETIRED_NAMES`.
- Profiles: any other file a feature keeps rides in profiles by default. A secret, cache, download, log or history goes in
  `ProfileData.EXCLUDED_NAMES`; a data `.json` in `ProfileManager.EXCLUDED_FILES`; content the player BUILDS (routes, waypoints, layouts,
  imports) in `ProfileData.SHARED_NAMES`; what a feature holds in memory is re-read in `ProfileManager.refreshDerivedState`.
- RECORDS (profit, logs, run history, stats) are not settings: one store for all instances, `%USERPROFILE%\.killer560smod\shared\`, only
  through `SharedRecords.file/load/save`; a new type gets a `RecordCatalog.Kind` with its merge policy. A store that reads its file on
  `SharedWriter` changes the record there too, through `SharedRecords.update`: a snapshot taken before that read is in deletes every entry
  it lacks. User media folders shared by all instances go through `shared/SharedFolders.folder`.
- Croesus run memory never guesses: a run it cannot place reads "not looked at". Built-in cringe lines can be edited freely.
- A renamed command, label, enum label or config key: rename its tooltip key with it (hovers are keyed by label).
- Quiz answers: the bundled `puzzles/quiz-answers*.json` are overlaid by the hosted `killer560s-site/site/quiz-answers.json`; a change to the
  bundled files bumps `QuizAnswers.BUNDLED_VERSION` and goes into the hosted file too. Never publish a guess (`km-scripts/quizupdate-1214.py` checks).

## Menu and text

- Every feature is its own card in its category (`gui/tab/MenuCategories`), no combined folders except Secrets and Puzzle Solvers. The
  cards sort alphabetically, then the cheat block at the BOTTOM under a red "Cheat" header; cheat-only settings go at the bottom of a tab
  under a red `SectionHeaders` header.
- The feature's on/off switch is the first row: a real `onOffButton`, never an Off value in a selector. A selector shows only while ON and
  keeps its value while OFF. The drawer hides a single master row (it is still built first: search, cards and tests read it): its
  top-right switch is the one switch, and while OFF a red banner with a Turn on button sits over the dimmed rows (`ModScreen.buildContent`).
- A tab of several independent features has no master row: each keeps its own switch and is listed in `BaseTab.masterToggles`, and is built
  even while the first switch is off. A row shown only under a parent switch must not run without it. A feature folded into another tab
  keeps its toggle key through `ModuleKeybinds` EXTRAS.
- Values that step use `SettingsButtonWidget.cycling(...)` (left forward, right back, wrapping).
- Every text box is a `gui/CommitEditBox` with NO Set button: what is typed saves by itself on a pause, Enter, leaving or closing. Buttons
  that create something stay. Search boxes, chat inputs and sign screens stay unwired. Every settings box in a card has a visible label
  (`BaseTab.boxLabel` or `boxLabelAbove`, the box message the same text).
- Search: gate hidden rows with `if (!cfg.isEnabled() && !isSearchScan())`; no network call or side effect in `buildWidgets`. Common words players type go in `MenuSearch.SYNONYMS`, phrases
  in `SearchAliases`. A new client command gets an owner card in `gui/SearchCommands` or a reason in `NO_CARD`; a README name that is no card name gets a `SearchAliases` entry.
- An intended layout or tooltip change goes in the testkit fixtures (511, 513, `menu-layout-merged.json`) the same day; a new cheat tab
  goes in 511's `newCheatLeaves`.
- Every part of the mod follows the chosen menu theme (default Amber): take colors from the theme through `gui/ThemeAccent`, never a
  hardcoded orange. A color the player set stays.
- Text is AMERICAN English (color, center, gray, armor, canceled). Game and Hypixel text, config keys and saved-file names stay as they
  are. Never carry his typos into a command, label or alias.
- Aura reach is measured from the eye to the EDGE of the block or hitbox, never the center.
- Automation chat says only that it started or stopped, a server correction, and a real failure; progress goes through `ModChat.log`. The
  sim says only what Hypixel says, at Hypixel's pace.
- A new feature gets its README name and its FEATURES.md text (cheat-only ones in the `**Cheat Build Only**` line), then the website
  features page is regenerated. Feature text for players: https://killer560smod.pages.dev/features.
- Shipped text, commits and changelogs never name a mod we studied, and name any other mod only where the player meets it
  (interop, an import format, an option he picks, a data source or license credit). Before a ready line
  `python -I tools/studied-names-check.py --range origin/26.3..HEAD` must print 0 hits (`--text <file>` checks a changelog
  line); the lane refuses a hit. The names and the kept places are in `km-scripts/studied-names.txt`, never in this repo.

## Safety rules for automation (about getting banned, not negotiable)

- Never write position or velocity (`setPos`, `setDeltaMovement`) and never use fractional movement input: discrete key presses only. Only
  exception: Inventory Walk (cheat, default off) may write position, with zero Grim flags on default AND experimental.
- A server correction is always honored, never fought, and never stops, pauses or disables anything: call `util/ServerCorrections.report`
  and carry on from the corrected position.
- Never clamp or wrap simulated yaw at 0-360 (Hypixel treats the uncapped running value as normal). Pitch stays within -90..+90.
- Blink, Inventory Walk and Zero Ping Etherwarp are cheat only, off by default. Zero Ping Etherwarp is CAMERA ONLY: the character never moves
  client-side ahead of the server.
- Blink Hold repeated on Hypixel main got a 30-day Watchdog ban (12-01). Deception tests on main are allowed since 12-02 and the account is
  his call; keep them short, never a long repeated-trial run.
- A setting value that flags is not shipped. Test every new cheat setting at its HIGHEST value on GrimAC default AND
  `experimental-checks: true`; cap or remove what flags.
- Accepted exceptions, only these: TimerLimit from a ~130 ms hitch on a full 20-tick Blink bank or a 900 ms+ spike in
  Hold; BadPacketsR on long Charge under a stalling server; Burst Multi Break (default OFF, labeled as flagging): MultiBreak* and
  experimental GroundSpoof only while it is on.
- SAME-TICK GRIM CASES: a feature that turns, swaps the hotbar, clicks, uses, attacks or answers a teleport is tested on default AND
  experimental Grim with the player's own use, container click, attack, swap, teleport accept, and a second run of the feature, IN THE SAME
  TICK. Assert on the wire (WireCapture) that both went out in that tick.
- GrimAC experimental basics: never two digs in a tick, a dig needs a look the server already heard (`util/DigAim`, `util/BeforeMove`), no hotbar
  swap in the tick of a use, click or attack (`HotbarSelect.swapWouldFlag()`), block uses through `startPrediction`. Details:
  code-lessons-grim.md, docs/LESSONS-AUTOMATION.md.

## Secrets and other people's servers

- No secret ever goes in this repo or a jar; obfuscation is not protection. A key the mod needs is a relay Worker secret behind an endpoint,
  or the player's own in a non-`.json` file listed in `ProfileData.EXCLUDED_NAMES`. The Discord bot token is at
  `C:\Users\Hunter\.claude\secrets\killer560smod-discord-bot-token.txt`: never print or commit it.
- Before a push run gitleaks: `C:/Users/Hunter/tools-dl/gitleaks/gitleaks.exe git --config .gitleaks.toml --redact --no-banner --exit-code 1
  --log-opts="<origin tip>..HEAD" .` A reviewed false positive goes in `.gitleaksignore` by fingerprint.
- Never open or sign into another mod's own server unless its owner is fine with it. `ws.noamm.org` and `api.noamm.org/hypixel/*` are refused
  (`util/ModNet.forbidden`); the public room data from `api.noamm.org/na/data` stays. Read a co-installed mod in-process (`interop/LocalModBridge`).
- Never track a `HANDOFF.md` in the repo.

## Working on a branch

- Base new worktrees on fresh origin: mod `origin/26.3`, testkit `origin/master` after a fetch, under `C:\kmtest\wt\` (test checkouts, jars and
  scratch under `C:\kmtest` too, never `C:\Users\Hunter\tk-*` or `worktrees\`). A brief names both bases.
- GitHub's branches are `26.3` and `26.2`; there is no `main` to push to.
- Commit by file name in your own worktree. Agents never push and never ship. Rebase an old branch before handing it on.
- When done and your cases pass, append ONE line to `LOGS\train-ready.txt` (format in `LOGS\LANES.md` and `worker.md`; check it with
  `km-scripts/caseindex.py`). Never edit an old line: a line with a `DROPPED` field never starts, so cut that field when you refile. Drop a line
  by hand with its own field ` | DROPPED <why>`, then `python -I km-scripts/train.py lanes --dry-run`.
- A lane tests the line on 26.3 cheat; green lines are pushed together, deployed everywhere and announced by the pipeline. Pushing while his
  game runs is allowed; the jar is staged `.jar.pending`. Jobs that fix a flake have "flake" in the name.
- HE IS WAITING = FAST PATH: a fix he waits on runs its own cases first on 26.3 cheat with KM_SHIP=1 and goes into his jar (a
  `LOGS\latest-extra.txt` line above "# ALPHA BATCH") the moment they pass; the rest of the proof follows before the ready line. Never behind
  audit or backlog work, and never so many backlog runs that the clientslot queue passes about 20 tickets.

## Testing

- TEST ONCE: a worker runs only its new or changed cases plus those its diff can break, once, on 26.3 cheat, plus same-tick cases on default and
  experimental Grim when it clicks, turns, swaps or moves. 26.2 and legit must COMPILE; no per-change runtime test on either (`train.py`
  boots them every 6 hours). Text-only changes: the menu cases that read the text. 26.2 feature cases only for a version-split change.
- Related small requests in one area go to one worker, one branch per request.
- Every testkit run first calls `bash /c/Users/Hunter/km-scripts/clientslot.sh <clients> <honest minutes>` from its own subshell.
  `KM_CLIENT_CAP=1` asks to run alone (timing cases). `KM_SHIP=1` only for the ship gate, runs a pending push waits on, and a fix he waits on;
  audit, search and backlog runs use `KM_YIELD=1`. Never kill another run's waiter or rewrite a ticket to get past the gate.
- Judge a run with `km-scripts/judge-cases.py <summary.md> <cases> --since <start epoch>`, never by "0 failed" or a grep.
- A menu, boss or hx case needs its session part first (`-Scenario '200-menu-session:,2783-menu-...'`), else 0 cases run.
- Before blaming a branch for a timing or planning case, run the origin jar 3 times next to it.
- Never compile in a testkit checkout one of whose runs is queued or booting. Never pipe a run through `| tr ... > file`; redirect to the file.
- Set `TESTKIT_MOD_SOURCE=<your mod worktree>` for 1102-ui-search-readme. Leave `system/proxy/proxyclient.json` out of a `-PseedConfig`.
- Synthetic clicks use `InputConstants.MOUSE_BUTTON_LEFT`; count 26.3 melee hits from WireCapture, not `PacketWatch.entityInteracts()`.
- A sim case that marks rooms cleared turns `SimMobFloor` and `SimLiveMobs` off at its start and end.
- LOAD PRESETS: `km-scripts/testpreset.sh low|medium|high` (2, 4 or 6 clients), applied at once when he names one. Never lower the cap on your own.
- Second PC: retired 12-12. No pc2 runs, checks or syncs; every pc2 line in any file is dead.

## Pipeline upkeep (main session)

- `LOGS\LANES.md` is the reference. Loops: `km-scripts/train-loop2.sh` through `train-loop-start.ps1`, `queuemgr-loop.sh` (pid in
  `LOGS\queuemgr.pid`), `latestjar-loop.sh`; a new session restarts a dead one.
- Rank: `queuemgr.top`, then every lane run, then worker runs, his open requests first within each; nightly, preview and audit worker runs last.
- After a PC restart or a hand-killed lane run `python -I km-scripts/train.py lanerecover <lane id>` on each dead lane, else it holds its slot;
  then `train.py lanes --dry-run`.
- A new waiting loop must not fork a child per poll (100 waiters froze the Claude app).
- A Discord update covers #changelog, #roadmap (edit the pinned message) and #testkit-updates (1553951359810670692) for testkit changes. Delete
  test posts. @Claude_Bot obeys only Staff or higher; its work requests land in `LOGS\DISCORD-INBOX.md` (devbot: `C:\Users\Hunter\killer560s-devbot`).
- WEBSITE FOLLOWS EVERY PUSH: when `sitewatch-1211.py` prints a PROBLEM line, a site worker regenerates the features page
  (`C:\Users\Hunter\killer560s-site\build-features-1126.py`), What's New and the builder preview, deploys (`killer560s-site/CLAUDE.md`), and writes
  the synced commit time to `LOGS\site-synced.txt`.
- BUGGED THEN CHANGED = UNTESTED: a Bugged feature that is changed moves to Untested in the Untested instances
  (`km-scripts/untestmarks.py`; check it moved). Give each Bugged tab a line in `LOGS\bugged-notes.txt` naming its request the turn he marks it.
  Full-mod sweeps and text changes move no marks: their commits carry a body line `Marks: none`, and briefs say so.

## Remove for 2.0

A feature listed here is OFF in every build now (`util/RemoveFor20.ACTIVE` false), its code kept for a one-line restore right after 2.0, and never in a
testing jar. Build each as its own package with ONE registration point; removal and restore steps go in the handoff's 2.0 checklist, removed docs text
in docs/REMOVED-FOR-2.0.md. When he names a new one, add it the same turn and say so in worker briefs. The list is not posted in Discord. Audits scan only
what ships in 2.0. The list (keep it complete):
- ALL Mining features (`miningqol/`, `powdermining/`, `mining/`), incl. Drill Fuel Bar (`miningqol/DrillFuel`; Health and Mana Bars offers only Health,
  Mana, Defense, Vitality and XP).
- ALL Foraging features (`foraging/`).
- ALL Farming and Garden features, incl. Garden Plot Menu and Look Command (cheat only: `/look`, typed yaw and pitch).
- Anti Macro Check (cheat only when it returns).
- Waypoint Routes: card and commands.
- Emotes and cosmetics (the planned emote wheel and wearables; not built).
NOT on the list, they stay: Ender Nodes (a Misc card, testing jars too), the shipped Chat Emotes card (`emotes/`) and Auto Debuff (back since 12-22).

After-2.0 staging work (`staging-*` branches: mining, slayer, rift, fishing, islands, Carnival, module splits) is NEVER shipped to main, a jar, an instance or
GitHub until 2.0 is out, under no circumstances. It gets compile, modcheck and jar-identity checks only: no testkit or clientslot runs.
