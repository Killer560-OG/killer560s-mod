# Performance lessons

How to measure the mod's frame and tick cost, and the per-call waste that measuring found. Part of the feature lessons:
[LESSONS.md](LESSONS.md). Rendering cost (fills, draw calls, text layout) is in [LESSONS-GUI.md](LESSONS-GUI.md).

## Measuring

- Measure FPS work with the testkit's `95-fps-bench` (sim F7, ON/OFF alternated, frame and tick CPU time, JFR dumps;
  `tools/fps-jfr.py` attributes samples to mod code). Compare the ON-OFF DELTA within one run: absolute numbers
  drifted ~0.06 ms between identical runs, which is larger than most single fixes. 95 is a dungeon; a hub (80-entry
  tab list, ~180 entities, chat, an open chest, an Ender Chest page) is `403-perf-hub` (testkit docs/fps-bench.md).
  Per FEATURE, use `95-perf-features` (the debug-only `perfprobe/PerfProbe` times every mod listener and HUD element)
  and gate a change with `95-perf-gate`.
- On a machine running other work, wall time per callback carries a ~1.5 us per-call floor and +-15 us of noise per key
  between phases, and whole-frame CPU means swing +-0.3 ms, so a single feature's cost is only trustworthy as the mean of
  long ALL ON phases or as ALLOCATION, which is deterministic (the first "each feature alone" table, 2026-10-15, ranked
  switches by noise until it compared only their own keys).
- **PerfProbe cannot see a mixin; JFR can, under the VANILLA class's name.** A handler is merged into its target, so its
  frame is `net.minecraft...handler$abc000$killer560smod$name` and a `com.killer560.` filter misses all of them (the
  testkit's `tools/fps-jfr.py` counts them since 2026-10-15). Per-call cost and allocation of the hooks into vanilla hot
  paths are testkit `95-mixin-bench` (vs a `-NoMod` run) and `95-mixin-fixes`.
- A mixin's `CallbackInfo(Returnable)` is 24 B per call only when the JIT leaves the handler out of line. JFR of real
  frames (hub, menu, 2026-10-15) showed almost none, but the same jar measured 0 or 24 B for `DataComponentHolder.get` in
  two runs of a tight test loop. Keep hot handlers tiny and judge allocation tests with a budget above 24 B.

## What it found

- The mod-wide per-call waste was not in the mixin hooks' own guards but in what they called - a title, name or address
  turned into a String on every call (Storage Overlay 432 B and RNG Meter 184 B per frame in every container, Revert
  Master Stars 920 B per `getHoverName`, the protect star 312 B per slot, Secrets 80 B per `getShape`, Click Sound 80 B
  per sound), and an identity-hash lookup per glyph in `ChromaWave` because the Enchant Colors spec keeps its map
  non-empty.
- **That ~1.5 us per tick handler is real, not the probe.** With every switch off, the testkit's unwrapped
  `harness/EventSpan` (no probe) read START+END ~570-620 us a tick, the same as the probe's total, and a no-probe JFR
  put 14% of render-thread samples under the tick invokers, the trivial handlers' samples landing on static-field loads
  like `XConfig.getInstance`'s `instance == null`: cold cache misses, one handler at a time (fps-idle-1015). A dispatcher
  that skips switched-off features cannot be exact as the code stands: only 2 of 105 method-ref tick handlers begin with
  a bare `if (!cfg.isEnabled()) return;` - the rest reset edge state, watch for a level change or tick a helper first.
- **A switched-off listener can be skipped for one boolean read, if the skip is provably the same** (fps-idle-2-1016):
  `FeatureGuard.start/end(name, bit, handler)` and `FeatureGuard.afterFeatures/afterTerrain(bit, listener)` read a
  `util/FeatureBits` bit whose gate reads only STORED switches (`isEnabledRaw()`, never `SkyblockGate.allows()` or the
  dungeon state), recomputed only after `FeatureBits.changed()`. So every setter of a gated field and the config's
  `load()` (wrapped as `load(){ load0(); changed(); }`, which covers profile apply) must call it; a gated tick wrapper
  still runs the handler once on its first switched-off tick, so an off branch that resets state does so exactly once.
  (`afterFeaturesFlush` does the same for a render listener that clears its last frame: Blood Camp.)
  Gate only a handler whose off branch is a bare return or a reset nothing else writes while off; a handler that ticks a
  helper, watches the world or checks a key first is not gated. A forgotten `changed()` is caught by a 1-in-64 re-check
  that logs ERROR and turns the bit on; testkit 95-perf-bits drives every bit through its setters and `load()`.
- **Every chat line was ~52 KB of garbage with every switch off** (95-perf-idle): each of ~55 ChatObserver subscribers
  and ~20 raw listeners walked the component with `getString()` again and built its own `Matcher`s (Matcher + groups +
  `IntHashSet[]`, ~200 B each, ~60 a line). `ChatObserver.raw`/`strip(Component)` now hand every reader of one delivered
  line the same String (inside a ChatObserver dispatch or between the open/close phases it adds to Fabric's CHAT, GAME
  and MODIFY_GAME), and the always-on handlers test a literal their patterns require before `matcher()`. 15.5 KB a line
  is left, ~14 KB of it vanilla's (ICU Bidi, wrapping). A new chat handler: read the text through ChatObserver, and put
  a `startsWith`/`contains` the pattern needs in front of it.
- **Server-sent text can be memoized by object identity.** A tab entry's display name, a team's prefix/suffix and an
  entry's display are REPLACED with a new `Component` when the server updates them, never edited, so "same object (and
  same `Language`), same string" is exact. `util/TabText` and `DungeonState.readSidebarText` key on that (2026-10-07):
  a dozen tab readers had each re-flattened and regex-stripped all ~80 entries, and the sidebar was rebuilt every tick
  in every world. In a weak-keyed cache never store the key itself as its value (Name Changer stores `NO_MATCH`): a
  strong value that names its key keeps the entry alive forever.
- A cache that is never clean costs the whole save every time: `PlayerNameCache.put` treated a newer timestamp as a
  change, so the 500 ms tab-list scan made it dirty on every pass and the whole name file was rewritten every two
  seconds in any lobby (a sighting now refreshes an unchanged name at most once per ten minutes).

- **Never use vanilla's data fixer in the game (datafixer-firstuse-1223).** `DataFixers.getDataFixer().update(...)` from an old
  data version builds the rules of every version since: about a second of CPU on the thread that asks, 800 MB of garbage and
  206 MB kept until the game closes. One 1.8 item name (the Spirit Bow's pre-pack look) froze an F4 boss for 593 ms. Run it
  offline and ship its answers as a table.

## Frame times and stutters (stutter-1026)

- **The FPS line cannot show a stutter.** `Minecraft.getFps()` is frames counted in the last second, so one 300 ms hitch
  in a 120 fps second reads ~85 and is gone the next second. `lagdisplay/FrameStats` times each `Minecraft.runTick`
  (HEAD to HEAD) and its phases; the Frame line and the stutter test use that minus the FPS limiter's sleep (the
  unfocused-window cap is not lag).
- **A frame's wall time splits into the game's phases, the swap and "outside".** Outside every phase the render thread
  runs only small vanilla work (sound, toasts, mouse), so a large outside share with little render-thread CPU means the
  thread was not running: the PC (testkit 1026-stutter-outside sleeps 200 ms in a toast's update and reads "likely your
  PC"). A daemon thread that only sleeps 10 ms tells a whole-PC stall from a busy render thread; it stalls in a GC pause
  too (188 ms of a 193 ms System.gc(), 1026-stutter-gc), so GC is judged first. Windows counts thread CPU in ~15.6 ms
  steps: a CPU figure is only meaningful for frames far longer than that.
- **Cost:** with measuring on, the hooks are ~13 `System.nanoTime()` pairs and three GC counter reads a frame plus a pair
  per FeatureGuard tick handler, no allocation: 95-perf-stutter (2026-10-26) measured frameStart 0.54 us, a phase
  begin+end 0.045 us, a callback add 0.044 us, all 0 B, so 1.1 us a frame + 8.3 us a tick (189 handlers) = 2.3 us a frame at
  144 fps / 20 tps. Its whole-frame ON/OFF rounds swung -68..+504 us with other test clients running, i.e. noise far above
  that; off, each hook is one static boolean.
- In a gametest client quiet frames reached 51.5 ms in 200 ticks (1026-stutter-hooks, 2026-10-26, other clients running),
  so the "nothing fires on quiet frames" check uses a 500 ms threshold.
- **Loading a profile is 1-2 s of file calls, not of parsing** (profile-switch-stall-1223). On a copy of his profiles (290 files, a
  virus-scanned disk) the first open of each file just written took 0.6-2.0 s, the copies 0.3-0.8 s, and re-reading every config into
  memory 0.1-0.15 s. So Load does `applyProfile` on the auto-save thread and only the reload on the game's. A config that saves itself
  meanwhile writes the old profile's values: `putBackLateSaves` finds it by its file time.

## fps-1104 (everything fps tested)

- Predictive Rooms' ray sweep was the largest cost at defaults in a dungeon (95-perf-features: 61 us/frame@144, 220 KB a
  tick; 95-perf-predict alone: 909 us and 227 KB a tick), nearly all inside vanilla `level.clip`. `predict/PredictClip`
  walks the ray as `BlockGetter.traverseBlocks` does (javap: identical on 26.2 and 26.3), skips air, reads each chunk
  once per column and stops once the ray has left the target tiles' box: 579 us and 174 KB a tick, and testkit
  95-perf-predict re-casts every ray with vanilla's clip under `RoomPredictor.VERIFY_CLIP` (115,688 rays, 0 different).
  Any change to PredictClip reruns that check.
- Only `HudInGameRenderer` opened the `HudTextCache` scope, so every other mod HUD layer (Hoppity Eggs, Inventory HUD,
  alerts...) ran ICU Bidi over its String lines every frame. `hud/HudLayers` opens it around every layer whose
  class is ours (Hoppity Eggs' HUD: 48 -> 38 us and 32 -> 15 KB a frame). Other mods' layers stay outside it.
- With everything OFF the mod still costs ~200 us/frame@144 in the sim, spread thin: the HUD layer's per-element
  position lookups (`resolvePosition`, ~2.5% of an ALL ON frame), FeatureGuard wrappers, Mining QoL's 14 sub-ticks
  (0.2% in JFR). No single fix there is worth its risk; a per-frame position cache would be the next step.
- `bench.sh` runs need the jar as `C:/Users/...`: run-scenario.ps1 reports "Mod under test not found" for `/c/Users/...`.
- Round 2 (fps-1104): the HUD position path is already memoized end to end (`memoisedClamp`, HudConfig lookups are
  plain map gets); the ~2 us per drawn element left is mostly the dev-only PerfProbe around it, so a further position
  cache bought nothing measurable and was not built. Wrong Armor Alert's `defaultX()` measured its constant text every
  frame (0.35 -> 0.01 KB/frame once cached). An identity memo of the tab list's text in `ScoreboardData.readTab` saved
  nothing in the sim (SimTabList hands out new Components each refresh), so it was dropped; recheck on Hypixel before
  retrying. Read-only Skyblock id helpers now use `ItemNbt.view(CustomData)`, never `copyTag()`.
- Same-run us figures moved +30-50% between two runs on a busy machine (MsMpEng 180%); compare KB per frame, which is
  stable, and treat us as a direction only.

- Memory over a long session (scanleak-1104, 2026-11-04): all ~600 static collections were scanned (`killer560s-mod-logs/leakscan-1104.py`)
  and almost all are capped, cleared on reset, weak/identity-keyed or keyed by finite data. Joining and leaving a full F7 sim 30
  times (testkit `1104-leak-sim-hops`) plateaus at ~+30 MB after GC (vanilla registry/biome reload per world; no mod class and no
  mod collection grows). The one real unbounded map was Auto Routes' `RouteExecutor.lastDugAt` (one entry per breaker dig, never
  removed; 1500 of 1500 kept on the old jar, 60 on the fixed one); `PlayerHeadRenderer` (RESOLVED/FETCH_AT) and
  `PlayerNames.NAME_FAILED_AT` were capped too. A cache keyed by a player or a dug block needs a size check at its put, not only a reset hook.
- Startup cost (scanboot-1104, 2026-11-04): the client entrypoint takes about 3.2 s in a dev run and its profile is flat; JFR shows it is Mixin/ASM class transformation of ~300 feature classes, not config or asset reads. `util/BootTimer` (dev builds, `-Dkiller560.boottime=true`, add `.exit=true` to quit at the title screen) logs entrypoint start/total and the title-screen time. Run-to-run spread on a loaded PC is seconds, so judge a startup fix by the per-step timer (a temporary mark after each statement of onInitializeClient), not by total time. JFR via JAVA_TOOL_OPTIONS also starts in the Gradle JVMs: give the file `%p` in its name.
- A chat-hider rule written as `(?i).*a.*b.*` with matches() is quadratic: ObjectHider ran two of them on every chat line on the packet path (~0.4 s for 10k chars). Write it as a one-pass indexOf function (single line, ASCII case-insensitive) and compare it with the old regex in a testkit case (scanaudit-1104, 1104-logic-scanaudit). Bound every digit group of a chat pattern that feeds parseInt/parseLong to {1,9}. A static scan for unused assets or tooltip keys reports false positives for names built at run time; do not delete from it alone.
- Derived-structure caches (rushcache-1104): Blood Rush Helper rebuilt its rush path (a link list per room, BFS, sets) every other tick, 1.7 MB/min of garbage per room state on the sim. It now keys on the layout object (DungeonLayout.current returns a new one whenever rooms, names, locks or the player's room change), HeldMap.answersVersion() (map item or sim stand-in version) and its own change counter, compared field by field; hashing the 121 cells or asking HeldMap per cell would itself allocate in the sim stand-in. Testkit 1104-bloodrush-pathcache compares the cached path with a from-scratch one after every room that appears. Measure allocation per call over 20000 calls: getThreadAllocatedBytes moves in TLAB-sized steps (a 600-call loop read 0 or 360000 B at random).
- Per-frame and per-tick garbage (rushalloc-1105): with its path cached, Blood Rush Helper still made 30.5 MB/min standing in an 8-box sim room. Metered inside the mod (`allocMeterForTest`: getCurrentThreadAllocatedBytes around its own tick and render; the on/off difference of the whole client thread swung from 6 to 850 MB/min run to run, and JFR's allocation samples were too sparse to rank sites): render (new box/color arrays, a clone, a Vec3 and a lambda per label, every frame) and the starred-mob scan (`MobEspFeature.starredMobs` reads every stand's name, ~22 KB a call, every other tick) about equally, then build() (~4 MB/min, left: it runs at 10 Hz and its inputs have no single version). Now render rebuilds its arrays and label sequences only when build() hands it a different list (build returns the old list when equal), the scan runs when an armor stand loads (`ClientEntityEvents.ENTITY_LOAD`) or every 20 ticks, and learned-spot boxes are cached per room on `BloodRushSpots.version()`: 30.5 -> 4-14 MB/min (it moves with the frame rate), and testkit 1104-bloodrush-pathcache fails over 20. Cache the ThreadMXBean itself: `ManagementFactory.getThreadMXBean()` allocates on every call, and asking it inside the meter added ~4-5 MB/min to the first readings (34-36).
- A named entity's text (mobespscan-1105): `getName().getString()` builds a new String on every call, and Mob ESP called it for every named armor stand every tick (plus every `MobEspFeature.starredMobs` call from Blood Rush, Auto Clear and BatLog). Memo the text by the IDENTITY of `getCustomName()`: the client keeps the Component a data packet set until the next packet replaces it, so `memo.source != stand.getCustomName()` is an exact, same-tick name-change test (an IdentityHashMap keyed by the stand, pruned of removed stands every 64 ticks, cleared on a world change). In the same pass: box an entity id once per call (`containsKey(id)` twice and `put(id)` were three Integer allocations for any id over 127), read `getEyePosition()` only when the line-of-sight cache misses, share one `Box` spec per kind, and reuse scratch lists. Measured with the existing PerfProbe (`-PperfProbe`; keys `mobesp.MobEspFeature ClientTickEvents.EndTick` / `LevelRenderEvents.CollectSubmits`), no new meter: tick 26.5-28.6 KB -> ~5.5 KB a tick (31.8-34.3 -> 6.5-6.7 MB/min) with 30 starred mobs and 80 decoration stands; testkit 1105-esp-scan counts name reads (`nameReadsForTest`, must stay ~0 while nothing is renamed) and with the probe fails over 12 MB/min. The render's ~1.9 KB a frame is BoxBatch's per-draw snapshot (the callback runs later in the frame), shared by every BoxBatch user.
- BoxBatch snapshot (boxbatch-1105): `McRender.inCameraSpace` runs its callback LATER in the frame on 26.2 and 26.3, so a reused batch must hand the callback a copy of its used boxes; that copy was a new `float[]` per draw (~2 KB a frame, ~7 MB/min at 60 FPS per feature drawing boxes; Mob ESP render 7.30 MB/min). The copy now goes into a pooled `Snap` (max 8 kept) that is the Geometry itself and hands itself back after drawing, so a draw allocates nothing of its own (Mob ESP render 2.75-3.5 MB/min, the rest is `inCameraSpace`/submit nodes). Double-buffering the batch's own array is NOT safe: EspDepthTestHook's shared batch is cleared and refilled several times a frame before the callbacks run. Testkit `1105-esp-scan -PperfProbe` fails above 4.5 MB/min of render.
- Per-ray and per-frame garbage (perfalloc-1105, 26.3 cheat, 95-perf-predict and 95-perf-features ALL ON, JFR `ObjectAllocationSample` at 20000/s attributed by stack with `killer560s-mod-logs/perfalloc-jfr/alloc_sites.py`): Predictive Rooms' tick made 159 KB (alone) / 146 KB (ALL ON) a tick, 90% of it inside vanilla's `clipWithInteractionOverride` (an AABB list per shape, Vec3 per box, a BlockHitResult per block, BitSet clones). `PredictClip` now ports `VoxelShape.clip`/`AABB.clip`/`clipPoint` exactly onto a reused hit (static `HIT_POS` + doubles; boxes cached per VoxelShape, capped 1024, cleared on reset) and falls back to vanilla only when the ray starts inside a shape's bounds: 7.2 KB / 1.5 KB a tick, 460 -> 275 us, and VERIFY_CLIP re-cast 115688 rays both ways with 0 differences. A cancellable HEAD `@Inject` builds a `CallbackInfoReturnable` on EVERY call even when it does nothing: `BlockBehaviourMixin` on `getCollisionShape` (every block's physics lookup) is a `@ModifyReturnValue` now. HUD text: `HudTextCache`'s left-to-right fast path re-ran `StringDecomposer.iterateFormatted` each frame, and vanilla `ChatFormatting.getByCode` clones `values()` for every formatting code; it now replays the decomposed (index, style, code point) arrays: Hoppity 12.9 -> 10.0 KB a frame, Advanced Position 7.9 -> 6.4 KB. What is left in every HUD is vanilla's own per-`text` call cost (a `GlyphInstance` per glyph, `GuiTextRenderState`, `PreparedTextBuilder`, `ScreenRectangle`): fewer draw calls is the only lever. The scoreboard's tick bytes (10 KB) are vanilla's sorted tab list and `getNameForDisplay` copies, which three of our own mixins decorate, so a cache keyed on the display name would go stale.

- Insta Clear tracker saved its evidence file (pretty Gson + temp-file move) on the client tick every time a room closed; a 291 ms tick showed in the 11-20 stutter log (hitch-instaclear-1120). The snapshot string is built on the tick, the write runs on `shared/SharedWriter`. The one 445 ms stattext_mana first draw that day was a one-off (StatElements already caches every width and fit), left alone.
- A menu click froze the game for as long as the disk hung (7 frames, 3.7 s, inside dungeons in two weeks), because about 280 configs wrote their file on the render thread. `ConfigJson.write` now hands the text to `SharedWriter.writeSettings`: a thread of its own writes it, the game's thread waits for its own file at most 50 ms (a write takes 2 ms, so the file is on the disk when `save()` returns and a crash right after a click loses nothing), any other thread waits until it is written, and exit waits for the rest. So a config never writes its file itself. A file with a password or other players' data hands over its text (`ConfigJson.write(path, text)`), which keeps it out of the bug report's event list. Code that copies, reads or deletes setting files just after a save calls `SharedWriter.drain` first. Testkit runs give the wait 10 s (`killer560.test.settingsWaitMs`); 1223-ui-settings-slow-disk holds a file with a Windows oplock, which blocks exactly like a hanging disk.
- A line of the game's own logger can freeze the game as long as one of ours: every thread that logs takes the lock of latest.log, and a write that hangs keeps it (743 and 1264 ms in one session of his). `util/LogQueue` puts one thread behind the root logger's stream appenders; an ERROR, a crash report and a bug report wait until the lines before them are written. A test that reads latest.log right after a line needs `-Dkiller560.test.logInline=true` or a wait.
- Game freezes of 1-11 s while mining (gamefreeze-1121, his 26.3, 2026-11-21): the logger mod's StallStack dumps showed the render thread blocked at ~0 CPU in tiny file calls (log4j writes, vanilla CommandHistory.save, a Files.exists, a config CreateFile) while test clients with no -Xmx grew to 10-11 GB and Windows Search and Defender scanned the PC's thousands of test folders. Paging was not the only cause (10 s freezes came with 11-21 GB free). So no file call of ours on the render thread at all, not even an exists() at a join (TickAudit.refresh goes to SharedWriter now), and testkit clients run with -Xmx5G (tk build.gradle, -PclientXmx). Two tick spikes in the same log were ours: Dark Stone redrew the whole block atlas (TextureAtlas.uploadInitialContents, 36-71 ms) twice per world change because IslandDetector.islandName() is empty until the new tab Area line comes, so it now holds its state for up to 200 ticks of an unknown island (testkit 1121-mining-dark-join); and a Luck drop announce rebuilt every Luck row (all Croesus claims) for one line, 44-96 ms, now LuckStore.row reads the one key (1121-luck-announce-row).
- A file that a draw or a tick wants current (a picture the player can swap, a file another instance writes) goes through `util/DiskPoll`: the caller answers from memory, another thread looks at the file every second or two. A look every 2 s on the render thread meets every disk stall there is (Swap Accounts froze 1.2 s in one `Files.exists`). Testkit `FileCalls` lists every file call with its thread and stack; `1223-perf-file-calls` prints what still touches a file on the render thread with every bench-safe feature on.
- Predictive Rooms stutter (roompredictor-1123): the 30-106 ms ticks in his 11-23 log were the first look into a tile: buildCandidates re-derived every room's facts (usable = a scan of each capture's columns, L missing quarter per turn, block ids, Water Board's capture turn) on the render thread, 10-17 ms warm and 46 ms cold in the sim walk, plus up to 250k comparisons in the same tick (24 ms). Now per-room facts are cached (`RoomInfo`, warmed on a daemon thread once the room database is in) and a tick's comparisons stop at 5 ms (candidates resume from their cursor). Worst phase in 1018-predict-hypixel: 45.9 ms -> 14 ms, build 10-17 -> under 3 ms. Rule: a per-tile or per-event rebuild over the whole room library is cached once, never rescanned per event.

- Auto Clear's way-out guard (acpocket-perf-1124): the dead-pocket chain search (25 ms cap, ~40 ms with overrun) ran inside one frame the first time a block was judged. `EtherSearch.resumeLeg` now keeps its heap on a deadline stop, `EtherwarpPathfinder.ChainProbe.step(2 ms)` carries it on, and `AutoClearFeature.exitProbeTick` runs one slice a tick (same 25 ms total, then "unknown = a way out"); until a block's verdict is in, `noExit` answers false like an unknown landing, and the verdict lands in `noExitStands` (cleared with the room and on a world change). Testkit 1123-sim-ac-pocket reads the "N slice(s), longest X ms" log line and `exitMaxSliceMs()`.
- HUD Text Shadow / Background lookups (perf-origin-1124): `HudTextStyle.shadow/background` were `synchronized` and read from every HUD element's draw every frame (drawBackground in `HudElementRegistry.drawAt` for ALL elements, shadow() in nine HUD renders), which 95-perf-gate showed as puzzlehud 0 to 6-8 us. A per-frame lookup reads a volatile snapshot (replaced whole on a change) and a no-HUD-has-one case returns before any map access. 95-perf-gate rows with no baseline entry are judged against 0 plus the 5 us floor: add the row by hand to the testkit's perf/perf-baseline.properties from clean runs (-PperfGateWrite rewrites every row).
- 95-perf-gate red on a busy PC (perf-origin-1124, 11-24): runs made while other builds and lanes used 7+ cores read hud 38-49 us, allon.total 549-709 and a spread of other rows over their limits on origin AND on the fixed jar; the same jar on a quiet PC read hud 16.8-17.6, allon.total 344-372, defaults.total 189-218, everything green. A red gate is believed only when the same row is red in two runs with no heavy java/Gradle process beside it (watch with a per-20-s CPU sampler); the hud row is the HudInGameRenderer loop over ~100 elements (OFF alone costs ~15 us), so it swings most with load. 95-perf-features -PperfOnly=hud lists each HUD element's own us/frame (live_map 41, hoppity_eggs 29, advanced_position 21, split_timers 18: their own rows, not hud).

## Pathfinding on long trips (pathfind-bench-1126)

- Measure with `tools/bench/long.sh` (24 seeded sim-floor trips 10-14 doors apart, floor graph against ExactWarpSearch's
  proved best or proved lower bound, `-Dexact=false` skips the 60 s proofs) and `tools/bench/island.sh <graph dir>` (the 19
  island graphs: Dijkstra against Bellman-Ford, Fairy Soul order against Held-Karp). Compare origin and now inside ONE
  plan (`WarpGraph.shortcutSaved`): firmUp's edge bans persist, so two plans of one trip on one graph can differ.
  The shortcut also undoes a tie the search settled: a tile click's "nearest the tile center" landing was picked among equal
  warp counts BEFORE the exact re-aims, which then saved a warp on the way to another landing and none on the way to this one,
  so about 1 tile click in 45 flew a warp more than it had to (measured on real sim floors, `FloorBench` never sets a
  preference and did not see it). `WarpGraph.plan` now compares the two plans after the shortcut. Compare finished plans, never
  a count taken before a later stage changes it.
- The floor graph picks the right doors but its 18-point aims miss far, half-hidden landings (a bucket-1 graph and extra
  aim points gave the same warps). Re-aiming the plan's own stops with exact aims (`EtherSearch.shortcut`, DP, 6 ms cap)
  took 430 -> 418 warps (median gap to best 13.8% -> 7.4%) for under 1 ms median. It must not use firmUp's `bannedEdges`
  (those ban fragile 18-point aims; an exact aim holds by construction), only SETTLED_MISSES and refusedFirst.
- The exact proof takes 8-60 s on a long trip, so the map's 1.5 s improver never lands there; a corridor exact search
  (landings within 5 blocks of the plan's line) reached the best on 5 of 6 floor-0 trips in 0.2-2.9 s.
- The planner thread waits for the warming threads in every step (`WarpGraph.drain`, `stepFields`, `recheckBatch`), so their
  priority decides how long a click stands behind a 10 ms step: at the lowest one, on a PC with every core busy, up to 2.6 s
  (115 such waits in 20 hours of test logs). They run at normal priority from the press until the plan is in
  (`EtherwarpPathfinder.hurryHelpers`) and at the lowest otherwise. Testkit 1225-logic-planner-helpers.
- In flight a trip goes one warp a tick, so a search has only the ticks until he reaches the first warp it replaces.
  `ExactWarpSearch.inFlight` looks for the next 8 planned warps in fewer, inside that corridor, starting as many ticks
  ahead of him as the window before took. `tools/bench/long.sh -Dexact=false -Dthreads=6 -Dwarpms=50` (24 trips of 12-23
  warps): 421 -> 416 warps on a PC full of test clients (1,500 aim points a ms); with the clock slowed to 150 and 400 ms
  a warp, 418 -> 410 and 408. His game works through 3,370 a ms (median of his 26.3 logs' `exact (background)` lines),
  between the first two: about one trip in four takes one warp less, none more. The whole rest, or windows from the very
  next warp on, save 0-1 warps at those speeds; a second swap on the same trip at most 3 more. Only trips of 10+ warps
  flown one a tick gain (193 of his 4,958 trips in 10 days of play): a Blink bank sends the whole plan in one tick.
- Island Dijkstra is exact and under 1.1 ms. The old Fairy Soul order (greedy + 2-opt) was exact on only 21 of 60 13-soul
  sets and 16-18% long on Hub, Farming and Deep Caverns; Held-Karp up to 12 stops plus Or-opt and 24 seeded restarts
  made it exact on 60 of 60 and Hub 8200 (was 9690), at most 60 ms on ROUTE_POOL.
- First use hangs a frame (firstuse-1223): in every session of killer560's logs the first world tick, first dungeon tick, first map draw and first HUD clock took 10 to 37 ms each, once, because a big class is read and passed through the mixin transformer by the thread that first uses it, and the JDK loads its date text the same way. A feature whose first tick or draw uses big classes names them in `AfterStartup.load(() -> List.of(X.class, ..))`, other warm-up goes in `AfterStartup.background`; both run on the game's background threads at the title screen (never at a lowered priority: the mixin pass holds one lock, and a starved thread holding it would stop the client thread). Loaded and verified, not initialized: static code run off the client thread can deadlock two class initializers. `AfterStartup.loadPackage("bloodrush")` does a whole package. A bundled table parsed in a tick is the same hang (the 440 KB drop table: 25 to 35 ms and 25 MB in every session): `AfterStartup.background(X::table)`, or, when only one server needs it, a `ready()` that starts the read in the background and answers null until it is in (`luck/DropTable`). `XTab::new` in a card list already loads and verifies that tab at boot. An automation is the same at its first START: its package, the packages it walks and plans with, and a data file of the player's it opens then (his 387 KB routes file: 63 ms) are read ahead (`AfterStartup.background(RouteStore::getInstance)`, the first read under a lock so a tick that asks meanwhile waits for it instead of reading it twice). A path search asks first whether its goal can be reached at all (inside its box, chunk there): Auto Livid's start looked through 190,000 blocks for a goal outside the box, and again every 20 ticks. Testkit 1223-ui-firstuse-warm, 1223-ui-firstuse-packages, 1223-hx-firstuse-ticks, 1223-ui-firstuse-automations, 1223-logic-walkplan-far-goal. Lambdas and text joins are linked only by running the code, on the client thread: `ModScreen.warmUp` reads every menu card at the title screen, 4 ms a tick, and draws the menu once into a throwaway `GuiRenderState` (the menu's first frame and first look at each page: 48 MB and 1430 classes down to 5 MB and 24). Testkit 1223-ui-firstuse-warm, 1223-ui-firstuse-packages, 1223-ui-menu-first-look, 1223-hx-firstuse-ticks.

## Thread priority (relay-1225)

- A thread somebody waits for stays at `NORM_PRIORITY`. When every core is busy Windows gives a ready thread of a lower priority
  no core at all until its own rescue 2 to 4 s later: with 40 or 64 busy threads on 32 cores a `MIN_PRIORITY` single-thread
  executor started its task 2.4 to 2.9 s late each time, a normal one mostly within 1 ms. The relay's thread was one of them, so
  what the party shares went out seconds late on a busy PC. `MIN_PRIORITY` is for work nothing waits for: a warm-up, a log, a
  proof that may replace a route already in use. Set the priority in every thread factory: a new thread takes its creator's, and
  the render thread runs at 10.
