---
paths:
  - "src/**"
  - "build.gradle"
  - "tools/**"
---

# Code lessons (moved from CLAUDE.md, 2026-11-03)

Lessons about the mod's own code: mixins, Minecraft versions, chat and commands, rendering, features, the sim.
They are the same rules as before; only where they live changed.

- A reach check belongs at the one place the interaction is SENT, not in each caller. Simon Says had four
  callers and a check in one of them; three paths sent clicks from up to 30 blocks away for months.
- `"^(?:.*something.*|...)$"` is NOT anchored. The leading `^` buys nothing when the alternative starts with
  `.*`, and the Blood Key split read that way for months. Anchor on the real line shape, with a
  `[A-Za-z0-9_]{1,16}` name group, and check with `matches()`.
- Mixin config uses `defaultRequire: 0`, so a wrong target signature fails **silently** and the feature
  just never runs. Verify targets with `javap` against the mapped jar in `.gradle/loom-cache/` before
  trusting a new mixin. A probe that silently counts nothing reports zeroes that read as findings.
- **Two Minecraft versions, one source tree.** `build.gradle` derives a compat directory from
  `minecraft_version` and puts exactly ONE of `src/mc26_3/java` / `src/mc26_2/java` on the source path (it
  prints "compatibility layer mcXX_Y" every build and throws for a version with no directory). 26.3 is the main version
  and 26.1.2 is dropped (2026-11-01). `src/main/java` is written in 26.3's CLASS names; a class 26.3 moved or renamed
  (the GPU API's `com.mojang.renderpearl.api.*`, `Enderman`, `RedstoneWireBlock`, `ServerboundPunchPacket`, authlib's
  `services.ProfileResult`) is listed in `src/mc26_2/remap.txt`, and a 26.2 build compiles a copy of src/main/java with
  those names rewritten (`remapMainSources`; its errors point into build/generated/sources/remapped/mc26_2/, same path and
  line). Only class names go there; a changed METHOD still goes behind a facade. Version-specific
  API lives in `com.killer560.hub.compat` - `McCompat`, `McBlocks`, `McItems`, `McEntities`, `McRender`, `McPackets`,
  `McInput`, `McWindow`, `McSoundInstance` - and
  **every version's copy must have identical public signatures**, or one version stops compiling. Nothing under
  `src/main/java` may touch an API that differs between versions. Build 26.2 with
  `-Pminecraft_version=26.2 -Pfabric_api_version=0.160.0+26.2 -Pmodmenu_version=20.0.2`.
  A mixin is the one thing the facade cannot cover, because `@Mixin(X.class)` is an annotation constant: a
  mixin whose target **class** moved gets one copy per version directory under the same name (eight do), while
  one where only the **method** name changed just lists both - `method = {"renderFire", "submitFire"}`. Mixin
  accepts a handler taking only `CallbackInfo` for any target (checked in `CallbackInjector$Callback.
  checkDescriptor`: the full descriptor OR `(LCallbackInfo;)V`, all-or-nothing, never a prefix), which is how a
  single mixin survives a target whose argument TYPES changed.
- **26.3 shaders need SPIR-V-ready GLSL** (2026-11-01): explicit `layout(location)` on every in/out, the separate-shader
  extension, `#include` for `#moj_import`, and DynamicTransforms in its new order; one bad shader takes down the whole
  resource reload and the client crashes at the first particle. Shaders live per version in `src/mc26_X/resources`
  (docs/LESSONS-GUI.md "The mod's GLSL shaders on 26.3").
- **26.3 split the arm swing** (2026-11-01): no ServerboundSwingPacket; a left click sends `ServerboundPunchPacket` after the
  animation, a right click sends no swing at all. Swing through `McCompat.swingAttack` (left-click actions) or
  `McCompat.swingUse` (right-click actions), never `player.swing`. Packet getters became record accessors (`McPackets`).
  Details: docs/LESSONS-MINECRAFT.md "Packets, swings and entities on 26.3".
- **26.3 key and mouse codes are SDL, stored codes stay GLFW** (2026-11-01). On 26.3 `KeyEvent.key()`, `KeyMapping`
  values and `InputConstants.KEY_*` are SDL scancodes and mouse buttons are 1-based (left 1, right 3), and wrong numbers
  still compile. Configs keep GLFW numbers (`util/Keys`); read keys with `McInput.key(event)`, buttons with
  `McInput.button(event)`, poll stored codes with `KeyUtil`, window/cursor/display work through `McWindow`. A key capture
  stores `McInput.key(event)` too (Inventory Sorter's stored the scancode, saved as "none", UI 584). Full rules
  in docs/LESSONS-MINECRAFT.md "Input and window on 26.3".
- **26.3 sends typed characters only while SDL text input is on** (invsearchclick-1105). Vanilla starts it only for a
  focused EditBox, so a home-made text field (Inventory Search bar, Bazaar/AH search) or "type anywhere" screen lit up on
  click and got no `charTyped` ("cannot click into the search bar and type"). Call `McInput.textInput(owner, on)` where it
  gains/loses focus, or `McInput.textInputWhileOpen(this)` in init. Testkit `typeChars` bypasses SDL: assert the state too.
  A focused EditBox OWNS text input and stops it when it loses focus, so a type-anywhere screen went deaf after its box
  was focused once: `textInputWhileOpen` re-claims it after every click and key press (Fabric screen events, no tick work).
- **Never write a Minecraft API call from memory - grep for a call site in this repo first.** Method names and some
  block/sound constants differ between 26.1.2 and 26.2 (`snapTo` not `moveTo`, `McBlocks.RED_WOOL`, holder vs plain
  `SoundEvent`); copy the shape of an existing use. Examples, and the cloud-session `javac` filter that catches
  structural errors without the Minecraft jar: [docs/COMPILING.md](docs/COMPILING.md).
- **A mixin that compiles on 26.2 can still crash 26.2 at startup.** Mixin descriptors are only checked when the
  game loads, so `@Inject(method = "extractRenderState")` on `Gui` with 26.1.2's `(GuiGraphicsExtractor, DeltaTracker)`
  built fine and crashed every 26.2 launch (26.2's is `(DeltaTracker, boolean, boolean)`). Seven overlays did it until
  2026-10-04; they are now Fabric HUD layers in `hud/GuiOverlays`. A 26.2 change is not done until a 26.2 boot ran:
  the testkit's `run-scenario.ps1 -Scenario smoke -Minecraft 26.2` does it unattended.
- 26.3 removed `ItemInHandRenderer` (now `FirstPersonHandsAndItemsRenderer` + `FirstPersonHandsAndItems`), the
  `RenderSystem.output*TextureOverride` fields and `precompilePipeline`; the hand mixins have one copy per version dir
  and the GPU differences sit behind `McRender` (drawHandMask, pipelineCompiles, swingProgress, copySwing). Details and
  the replacement call sequences: docs/LESSONS-GUI.md "First-person hands and the GPU API on 26.3".
- remap.txt does not touch mixin STRINGS: a slash descriptor naming a moved class (RenderPipeline, GpuSurface) needs both
  versions' forms listed, and a handler whose arguments changed crashes at load whatever `require` says. Run
  `tools/mixin-descriptor-check.py` and `tools/mixin-handler-check.py` against each version after a port (LESSONS-GUI).
- A mixin class that is not listed in its `*.mixins.json` compiles, ships in the jar and never runs - no warning at all.
  On 2026-10-26 a Bash heredoc that should have added six FrameStats mixins to `killer560smod-lagdisplay.mixins.json` aborted
  on a quoting error and the jar measured nothing; testkit 1026-stutter-hooks caught it by asserting every hook fired.
  After adding a mixin, check the json in the built jar (`unzip -p <jar> <name>.mixins.json`) or a test that it acted.
- A class placed inside a mixin-owned package throws `IllegalClassLoadError` and crashes the game at boot.
  Keep helper classes out of `mixin` packages.
- **No `@Redirect`, `@Overwrite` or `@ModifyConstant` in this mod unless nothing else can do it** (killer560, 2026-11-01:
  "fix this cause it seems like a universal problem"). They take a call, method or constant for ONE mod: a second mod
  hooking the same spot either loses silently or, if its injector is require 1, crashes the game at boot. Use the forms
  that chain: `@WrapOperation` (call `original.call(...)` to keep the vanilla call), `@ModifyExpressionValue` (a call's
  result or a CONSTANT), `@ModifyReturnValue`, `@WrapWithCondition`, plain `@Inject`. Seen: Lunar Client's own chat mod
  `@Redirect`s ChatScreen's input-bar fill (require 1, priority 200) and our Peek Chat redirect won, so Lunar aborted with
  "Lunar Client Startup Error" (`Critical injection failure: Redirector lunar$chatMod$render$fill`; reproduced on Lunar 26.3
  as Guest, fixed by WrapOperation); Unlimited Chat History, Better Chat History and other chat mods hook ChatComponent's history
  constant 100 with require-1 `@ModifyConstant`s, and our `@ModifyConstant` there was the "chat history crash" (the
  first-applied one takes the constant, the later one is skipped: "@ModifyConstant conflict. Skipping ..."). All 32 were
  converted on branch mixincompat-1101. Lunar specifics: real Fabric Loader 0.19.5 inside Lunar's "Genesis/Ichor" launcher;
  `tools/lunar/lunar-mixin-scan.py` + `lunar-redirect-collide.py` list Lunar's redirects that collide with ours (jars in
  `%USERPROFILE%\.lunarclient\offline\multiver`). Lunar game log: `%USERPROFILE%\.lunarclient\profiles\<major>\logs\latest.log`
  and `ichor-boot.log`; launcher log `%USERPROFILE%\.lunarclient\logs\launcher\main.log`. Lunar boots as Guest (no login).
- Forwarding a self-registered client command name to the server recurses through Fabric's command API and
  StackOverflows. Send below the dispatcher via `util/ServerCommands.toServer`.
- A chat line the mod sends by itself (`pc`, `ac`, `msg` ...) goes through `util/OutgoingChat.command` (plain chat:
  `OutgoingChat.chat`), never straight to `sendCommand`/`toServer`, and it leaves THE MOMENT it is requested: no queue, no gap
  between lines, no wait for an echo, no yielding to Chat Keybinds (killer560, 2026-11-12: "do away with the timing stuff. just
  have it all send when i should send it"; chatnow-1112 removed the 250 ms gap, the one-party-line-in-flight rule, the
  refused-line resend, Translate's reserved places and Party Commands' Reply Delay setting; an old `replyDelayMs` key in a file
  is ignored). Two rules stay: nothing while not connected, and nothing mod-originated while a terminal GUI is open ("nothing
  goes off in a terminal", same day): the line is held (at most 16) and goes on the first tick no terminal is open, or is dropped
  if then over 30 s old. His own commands never wait. Hypixel may answer "Woah slow down" to two lines in one tick (2026-11-02):
  that is accepted. Testkit 1112-hx-chatnow-burst / -terminal.
- When sweeping for features that tick on the wrong event, resolve the **called classes**, not per-file: a
  feature is often ticked from a lambda in another class entirely (`CheatUtils` ticks Secret Aura, Auto Ult and
  Chocolate Factory; `PathfindingFeature` ticks the soul runner and pearl hopper). A per-file grep missed seven
  of them and the gap only surfaced as `Post` violations in a later test.
- Reach must be measured to the block's **box**, not its center — the center reads up to half a block
  further and makes a module look out of range when it is not.
- **A throw in a RAW chat listener disconnects him from Hypixel.** `ClientReceiveMessageEvents` runs on the
  packet path, and `ClientCommonPacketListenerImpl.onPacketError` logs "Failed to handle packet, disconnecting"
  and drops the connection. `util/ChatObserver` catches per listener; the raw events do not. On 2026-09-29 the
  Simon Says party tracker matched `SS (\d+)/(\d+)` with unbounded digits straight into `Integer.parseInt`, so
  ANY player typing `SS 99999999999/5` in party, guild or all chat ended his run - and that tracker is on by
  default. Reproduced and fixed, with scenario 86 as the control: on the broken jar it disconnects with
  "Network Protocol Error"; on the fixed one it survives. Bound every quantifier that parses another player's
  text, and wrap the parse anyway.
  Since 2026-11-02 (noammcrash-1102) `packetguard/PacketGuard` is the backstop: `onPacketError` skips the disconnect when
  the root cause's first non-JDK/library frame is ours (`com.killer560.` or a `killer560smod$` mixin handler), logs each
  site once, and lets a flood (>40 in 10 s) through; testkit 996 proves it. Only `Exception` reaches `onPacketError`
  (`PacketProcessor$ListenerAndPacket.handle` catches nothing else, javap 26.1.2/26.2/26.3): an `Error` out of a packet
  hook still crashes the game. That disconnect also writes a disconnection report listing every mixin on the classes in
  the trace (ours and NoammAddons' on `ClientPacketListener`), so "the log names a killer560smod mixin" does not mean we
  threw. NoammAddons wraps `Packet.handle` inside that same try (`MixinPacketProcessorListener`, WrapOperation) and can
  cancel a packet before any of our hooks see it, both on the main thread (Pre event) and on netty (`channelRead0`).
- A block scan over a room's volume is almost always a chunk-section scan in disguise. Secret Waypoints read
  44,649 blocks for a 1x1 room (173,000 for a 1x4) every second looking for levers; asking each section's
  palette first (`section.maybeHas(...)`, plus `hasOnlyAir()`) does the same job in 0.7% of the reads -
  10,240 against 1,527,209 over a whole floor, verified equivalent by scenario 77 which runs BOTH algorithms
  and requires identical results. Also hoist `isLoaded`/`getChunk` out of the y loop: they depend only on x,z.
- An early-out that reads "not enabled AND no key bound" is not an early-out when the key has a DEFAULT
  binding. Breaker Aura's render callback ran in every world, including the lobby, because its select key
  defaults to semicolon. Gate on the state the feature needs (in a dungeon), not on whether it is configured.
- **Anchor every chat pattern that gates an ACTION.** Other players' messages arrive on the same listeners as
  the server's. An unanchored `find()` on Maxor's opening line let anyone set the boss phase for a whole run
  (2026-09-29), and `contains("has obtained Wither Key")` let anyone make the client right-click a door. Even
  an anchored `^(.{1,16}) completed a terminal!` is forgeable, because `[VIP] Bob: a` is sixteen characters -
  a name group must be `[A-Za-z0-9_]{1,16}`, which no chat prefix can be.
- `/f7`, `/m7` and the rest are THIS MOD'S client-side shortcuts, not Hypixel commands - they expand to
  `/joininstance catacombs_floor_seven` etc. in `CommandShortcutsFeature.Shortcut`. So automation must send the
  `joininstance` form: `ServerCommands.toServer` deliberately sends below the client dispatcher, so it hands
  Hypixel the literal "/f7" and nothing is queued (found 2026-09-28).
  `/dh` and `/skyblock` ARE real Hypixel commands. Read the id off the enum rather than writing it out again.
- An "any key stops it" guard must ignore keys while `client.screen != null`. Otherwise the Return that submits
  the command starting the feature, and the Escape that closes the settings tab starting it, each stop it
  immediately - which reads as "I turn it on and it auto turns off". Name the key in the stop message too; "key
  pressed" cannot tell a walk from the feature killing itself.
  Since 2026-11-01 (killer560) no macro stops on "any key": every macro registers with `macrostop/MacroStop` (click
  macros: Escape or the Emergency Cancel Key; movement macros: also W/A/S/D/jump or the chat key, no screen open), which
  owns the one raw key/mouse hook. A new macro registers there; it does not get a key mixin of its own. The Emergency
  Cancel Key stops EVERYTHING automatic (killer560, 2026-11-01): automation with its own stop rules registers as
  `Kind.EMERGENCY`, and anything that acts by itself is held by `MacroStop.emergencyHeld()` (checked in `ActionGate`,
  the puzzle dispatcher, Auto Routes/AP3 starts, Auto I4). New automation must honor one of the two.
- **A fix applied to one of a set is the thing to go looking for.** The 2026-09-30 audit found four, all of
  the same shape: the Wither Key line was anchored and the Blood Key line beside it left on `contains()`;
  `Floor7Tracker` and `LeverAura` got the `[A-Za-z0-9_]{1,16}` name group and `Ap3Feature`'s copy of the same
  line kept `(.{1,16})`; three reach CONSTANTS were tightened to 4.5/3.0 and the MEASURES under them left on
  center/feet (the javadoc describing the fault sat directly above the code still doing it); the cooldown
  setter above. When fixing one instance, grep the sibling call sites and fix the set, and update the comment
  that claims they match - two of these said "the same regex as X" after they had stopped being that.
  Again 2026-11-01: the terminal Custom GUI's "hidden slots never hover" fix was never given to the Storage Overlay, so
  a click on blank overlay space picked his Spirit Sceptre out of the hidden slot under it. Any GUI drawn over a
  container now registers with `containercover.ContainerCover` (full screen or a per-frame panel rect); docs/LESSONS-GUI.md.
- **Fabric's `ClientPlayConnectionEvents.DISCONNECT` runs on the NETTY thread** (`Connection.channelInactive`, both
  Fabric API versions), concurrently with the render thread's `clearLevel`, where Fabric walks every loaded chunk's
  block-entity map. The Chunk Cache released chunks from that listener and crashed 26.2 on leaving the sim (NPE "this.wrapped
  is null" in fastutil's iterator, about one full sim run in two). Anything a DISCONNECT listener does to the world or
  client state goes to the render thread (fixed 2026-10-05, 3f3fa8ad). But a `client.execute` task from DISCONNECT can be
  DROPPED: a pause-menu leave closes the channel, then `Minecraft.disconnect` begins with `dropAllTasks()` (javap 26.1.2).
  SimWorld leaves a flag its END_CLIENT_TICK drains (5a1afa62; 97-sim-leave-build lost 5 of 5 resets to the task alone).
- 26.3's `RenderPipelines.LINES_SNIPPET` has no color target, so a mod pipeline built from it crashed the game on its first
  draw (Secret Waypoints, 2026-11-01). Build it as `McRender.linesColorTarget(RenderPipeline.builder(LINES_SNIPPET))`.
- ChatObserver drops a line equal to (or a 12+ character prefix of) one seen in the last 250 ms, so a Hypixel message that
  opens and closes with the same ▬ bar never hands its closing bar to subscribers. How Lucky Are You's Nucleus reader also
  ends the block 1.5 s after its header (luck2-1101, testkit 1102-luck-nucleus); any block parser keyed on a repeated
  closing line needs the same.
- A reference mod's feature can already be here under another name: one's "Secret Hitboxes" is this mod's Full Block
  (Secrets folder, cheat build, testkit 62-full-block-reach / 1025-fullblock-*), though reference-mods-1018 said "no
  equivalent" and a duplicate was half built on 2026-10-25. Grep docs/FEATURES.md for the behavior, not the name, first.
- `ModPaths.config()` made the parent folder on every lookup, and most features look up from a static initializer, so
  each boot made ~85 empty folders (cheat ones in legit instances). Since layout-fixes-1026 only a write makes a folder;
  a new writer must create its parent, and an "Open Folder" button gets it from `ExternalOpen.path` (testkit 1026-layout-empty).
- `DisconnectedScreen`'s constructors chain into each other, so a mixin on each of them (accounts/DisconnectedScreenMixin)
  runs up to three times for ONE screen (testkit 4101, 2026-11-01). Anything that must act once per screen keys on the
  screen object (`BanReportFeature.onDisconnectScreen(this, ...)`), not on the call.
- 26.3's move-entity packet can carry a position with a zero step (`McPackets.moveEntityMoves` is only `hasPosition()`
  there; 26.2's checks xa/ya/za). Blood Camp took those as moves and restarted trips (UI 392/552); it now drops a zero
  `moveEntityDelta`. Any other move-packet reader must do the same.
- The Modrinth App starts the game through `com.modrinth.theseus.MinecraftLaunch` (so `sun.java.command` names it) and keeps
  its signed-in accounts in `%APPDATA%\ModrinthApp\app.db`, SQLite in WAL mode: table `minecraft_users` (uuid, active,
  username, access_token, refresh_token, expires in Unix seconds), recent rows often only in `app.db-wal`. Its refresh token
  is bound to the app's Xbox device key, so the mod uses the app's current token (`accounts/core/LauncherAccounts`,
  `SqliteReader`, read only; 2026-11-01). Inspect a COPY of app.db, never the live file, and never print a token.
- A Brigadier node with children and no `.executes` answers the bare command with "Unknown or incomplete command", which
  reads to him as "unknown command": `/killer560 ew` and `/killer560 profile` were registered fine, they only needed a
  word after them (2026-11-01, both removed). A command meant to be typed bare needs its own `.executes`.
- Command removals (killer560, 2026-11-01, mod cmdclean-1101): no `/class`, `/log`, `/k560search`, `/lag`, `/k560textures`,
  `/autoclear`, `/autosecret`, `/blink`, `/freezestate`, `/rewind`, `/test`, and (cmdtrim2-1105) no `/k560path`, `/hypixelah`,
  `/hypixelbz`, `/flhypixel`, `/ahmenudump`, `/simbosscapture`, and no `/killer560 class|ew|mapdump|profile|sim`.
  What they reached stays reachable from a key or the menu: Dungeons Autopilot's Toggle Keybind (apmenu-1121, 2026-11-22: one card
  replaced Dungeon Autopilot, Auto Secret, Auto Clear and Auto Blood Rush; the Auto Blood Rush card is gone), the Freeze
  State keys, Blink's keys, the Profiles tab, `/runlog`, `/search`, `/ew`. The Bat Test (/test) was dropped entirely and
  the Insta Clear readout/mark/threshold/window have no UI (his call: "why do i need a bat test? autosecret had its own
  keybind already"); do not add menu rows for them. Testkit 1101-cmdclean-gone fails if any command comes back.
- A testkit `hx` case runs only through its session filter, `100-hx-session:,2843-,2852-`; a bare `2843-hx-spotify-f5` in the scenario list runs nothing and the gate still prints "N passed" from the other entries (2026-11-03, the first f5lyrics gate never ran the Spotify cases). Check the case names appear in `build/testkit-report/summary.md`.
- World export was removed (cmdtrim-1105): `/k560worldexport`, `/killer560 record|stop record`, `worldexport/`, `compat/McChunkExport` and ChunkCacheManager's forced mode are gone (restore from 45d991134); docs/SIM.md "World export" says what still reads existing captures. Testkit 1101-cmdclean-gone fails if a command comes back.
- A line hidden in Fabric's ALLOW_GAME and put back with `LocalPlayer.sendSystemMessage` comes through ALLOW_GAME AGAIN (it goes through the ChatListener), so a hold-and-release filter re-held its own line forever (powdergrind-1103, testkit 1103-powdergrind-loot). Set a reentrancy flag around the re-add. `ChatComponent.addMessage(Component)` does not exist on 26.3 (only the 4-argument form). A hidden line also never reaches ChatObserver subscribers: parse it in the same ALLOW_GAME listener.
- A mixin class may hold NO non-private static method: `public static install(...)` in `ChannelInitializerMixin` gave `InvalidMixinException ... non-private static method` and every client failed to connect (small-1111, train t1112-0813), while its EmbeddedChannel test passed because that never loads the mixin. Put shared helpers in a plain class (`proxy/ProxyInstall`) and keep only the injector in the mixin. A mixin change needs a real client boot (testkit smoke, with the feature on) on every Minecraft version before it is ready; a unit test of the code is not that.
- Never add a netty `ProxyHandler` and remove it later: its handlerAdded puts the SOCKS codec (Socks5InitialResponseDecoder and its encoder) in the pipeline and removing only the handler leaves them eating the stream, so the join hung (small-1111, found with a connect-result log). `ProxyInstall` adds the handler only when connect() meets a public address.
### Config load() sets fields
- A config's load() sets FIELDS on the new object, never its setters (crashfix-colltrack-1116, 2026-11-16): CollectionTrackerConfig.load called setRecentSeconds before instance was stored, the setter called CollectionTracker.selectionChanged, which asked getInstance, which loaded again: StackOverflowError on the first read whenever the file existed (his game crashed on opening the menu and on typing). Tests that call load() while an instance exists never see it; null the instance first (testkit 1116-colltrack-firstload). killer560s-mod-logs/setter-in-load-scan-1116.py lists setters that load calls and that call other classes.
- A mixin `"<init>"` target with no descriptor hits only ONE constructor; and the build's fingerprint check rejects non-literal translation keys (fpscramble-1208). On 26.2 the sign editor reads lines through a `Component::getString` lambda, so hook `lambda$new$0(ZI)` there as well as the 26.3 method.

- Block-click prediction sequences restart at 1 in every new level: a kept `ChestWindows` ack watermark read the first click after a server switch as already acked (window never closed, drops-2000 12-12). `ChestWindows.newLevel()` resets it from the login/respawn hook. Testkit: a case that drives a mod tick step itself must check the mod's own handler did not do it first (blazechest-twice never sent its second click and passed on the first).
- Auto SS did not start the device on the first S1 of a game start (autoss-start-1215, his sim run 12-15 11:57 AM): Goldor's line armed the Auto Start burst while he was out of the device's 30 blocks, and the first read of the blank grid on walking up (`SimonSaysFeature.gridResetEdge` -> `resetSolveState`) cleared it; later runs worked only because the static `wasGridReset` was already true. A reset that fires on FIRST SIGHT of a state must not clear work a chat line armed, and a case for such a bug sets the static back to its game-start value (testkit 1215-sim-ss-autostart-late sets `wasGridReset` false), or it passes on origin in any client that ran another Simon Says case first (1214-sim-ss-autostart did).
- A new class or package must be listed in its module's `modules/<module>.json` (`owns.packages` / `owns.classes`), or the `:jar` task (ModulePack) fails with an InvocationTargetException at build.gradle while `compileJava` passes (fliphub-1216, 12-16: `fliphub/`, `gui/tab/FlipperTab` in trading.json). A run script must check the jar file exists, not only that gradle returned.
- Two menu macros that take turns (Bazaar Flipper, AH Auto Relist) go through `fliphub/FlipHub` (`ask`, `myTurn`, Priority setting) and `BazaarFlipFeature.lendMenus()`: `MacroStop.otherRunning(self, partner)` must name the partner, or the waiting one never starts; a Bazaar step whose first command is still held (`waitingTurn`) counts as between steps, or the autopilot stops on the AH menu as an unknown menu (fliphub-1216).
- One HTTP client (stab-boot-1222): send with `ModNet.send(request, handler)` / `sendAsync`, open a socket from `ModNet.client().newWebSocketBuilder()`, and never build an `HttpClient` (33 classes did; each is a network thread, a pool and its own connections; testkit 1222-logic-stabboot-http fails on a new one). `ModNet.redirecting()` only for a public file or lookup, never with a token or key in the request. Every request sets `.timeout(..)`; Java 25 ends that once the headers are in, so ModNet limits a body read into memory to 3 minutes, and a stream needs its own stall limit.
- A catch that goes on without a part (a drawing, a chat reader) calls `FeatureGuard.caught(what, t)`, never nothing: a broken HUD element was hidden for good with no log line. A new core step in `ModBoot` goes in `part(name, () -> call())`, or one throw there keeps the game from starting. Before wrapping any call in a guard, read it for a throw that is meant to stop the game: the privacy start-up check refuses to start, and a guard around it would let servers read the mod's name.

## Moved from CLAUDE.md, 2026-12-22 (claudemd-condense-1222)

- Hypixel lists a NICKED player under a VERSION-1 (time-based) UUID, no Mojang account has one (denicker-strangers-1214: 17 nick names in the name caches, none v4); v2/v3 are NPCs and fake tab rows. A `version() == 4` "real player" test misses nicked players (the Denicker skipped every nick until then); use `util/PlayerKind.isPersonId`. ~20 features still test `== 4` (WORKQUEUE nickteam-v1-1214).

## Added on origin by workers, merged 2026-12-22 (docs-ready-1222)

- Sound Disabler volumes (sounddisabler-menu-1118, killer560 2026-11-18): the engine clamps one sound instance's gain to 0..1 BEFORE the category volume (SoundEngine.calculateVolume, javap), so 'above 100%' cannot be one louder instance: SoundDisabler.adjust sets the volume in place (SoundVolumeAccessor, an @Accessor on AbstractSoundInstance.volume, same on 26.2) and above 100% plays a second SimpleSoundInstance copy at eff-1 (200% = two full copies, about +6 dB at most, still scaled by Master/category; looping sounds are not doubled; a delayed sound's copy gets the same delay via ClickSounds.replace(in, delay)). The copy is played under SoundDisabler.layering so the hook skips it. Changed sounds only are stored (SoundDisablerConfig.sounds, id -> muted + percent); the old Custom Sound IDs string migrates to muted entries (a * prefix expands over the registry only). Testkit: SoundProbe.volume(id) sums the volumes that reached the engine; 1118-sound-volume, 1118-sound-migrate, 1118-ui-sounddisabler-tab/-screen.
- Dungeon Mob Highlight (espname-1118, killer560 2026-11-18: "esp makes it sound like a cheat even for the legit version"): the cheat card formerly "Dungeon ESP" (class MobEspTab, config killer560smod-mobesp.json, all keys and ids unchanged; the legit card is still "Starred Mob Hitboxes"). Its tooltip keys are "dungeon mob highlight/<row>" beside the legit "starred mob hitboxes/<row>". A mob type's Color row, Style, Room Scoped / Range (Bats only) and the wither Style, Tracer and boss rows are built only while their switch is ON or in a search scan, and the saved values are kept. The cheat ESP is two switches, Mob ESP (config mobEsp, through walls for mobs) and Wither ESP (witherEsp, getWithersRaw); an old "esp" key loads into both, the card toggle key still flips every switch (both are in masterToggles). Wither Boss Highlight has a per-boss switch (bossMaxor/bossStorm/bossGoldor/bossNecron, default ON) keyed by the boss phase from Ap3Feature.currentPhase (P1-P4; an unknown phase counts as ON). Testkit 1118-ui-esp-rows, 682, 1052.
- Profile Viewer Networth page (pvnetworth-1118, killer560 2026-11-18): `Priced at` (Est. Item Value / Instant Sell / Average BIN / NPC Sell) and `Showing` (All Value / Non-Cosmetic / Non-Soulbound) are cycling buttons stored as `networthPricing` / `networthView` in ProfileViewerConfig (the old `nonCosmeticNetworth` key migrates; the Profile Viewer tab switch is now "view is Non-Cosmetic"). The pricing is a THREAD-LOCAL in `PriceData.usePricing` set only while `Networth.calculate` runs on the PV executor, so the Price Tooltip is untouched; every `PriceData.unitPrice` reads it. Non-Soulbound = items with Soulbound / Co-op Soulbound lore or `donated_museum`, plus the whole Museum category, left out; coins, sacks, essence and pets stay. A cached result per profile must be dropped when its inputs change: `ExtraPages.networthState` kept returning the OLD settled total after a pricing click because the priced-map already matched (testkit 1118-hx-pv-networth-buttons caught it); the recompute branch now removes `networthSettled`. A cycling button on a PV page uses `ProfileViewerScreen.button(..., action, back)` (right click = back).
- "One action per tick" through `ActionGate` is per CLIENT tick (counted at START_CLIENT_TICK), but the server and WireCapture count a tick as the packets between two client tick-end packets: a render-frame sender that acts after the tick-end still holds the old tick's grant, so two grants land in one wire tick (Auto Terminals burst 5 went out as 7 clicks with his own, termship-tf2-1115). A per-frame sender also checks `RouteExecutor.tickEndsSent()` against the value at its last send.
- Collection Tracker rate and gains (colltrack-rate-1116, killer560 2026-11-16: "not always 100% accurate as to how fast I am gaining"): the per-hour rate was the whole-session average. Each Track now keeps a ring of per-second buckets (`RING` = `CollectionTrackerConfig.RECENT_MAX`) and the rate is the gain inside the window (Only Recent's seconds, else 5 min) over the time since the first gain (min 30 s, max the window), 0 once a whole window has no gain; the session total is unchanged. The inventory scan no longer skips while a screen is open: it tallies the inventory in base units plus, in a container screen, every non-inventory slot and the cursor, and a gain is dInv + min(dCont, 0), so a take-out or a menu filling counts nothing. Compacted forms (`form(id)`: ENCHANTED_X = 160, ENCHANTED_X_BLOCK = 25,600 of the picked base, trying X, X_INGOT, X_ORE, X_ITEM) count at base value in both the inventory tally and [Sacks] lines, so compacting in place nets 0. Sack lines still pair with a recent inventory loss for 60 s. Unconfirmed on Hypixel (read his log): whether a compaction sack line pairs a "+1 Enchanted X" with a "-160 X" in one message (would count once more than it should), whether menu display items carry skyblock ids, and the 160 ratios for every item (Lapis, Cocoa use INK_SACK ids). The existing 1104-colltrack-sacks expected the Enchanted line to be ignored; it now expects it counted. Testkit 1116-colltrack-rate/-screen/-enchanted/-once (real clock). A test that opens a client ChestMenu must keep its own container: `mc.player.containerMenu` is not that menu.
- Blood Rush shared table (brboxes-dev-1116, killer560 2026-11-16): boxes and the role split of every room a shared table covers come from `bloodrush/BloodRushData` (bundled snapshot `assets/killer560smod/bloodrush/br-data.json`, 68 KB, version 2026-11-03; boxes are [x1,y1,z1,x2,y2,z2] room-relative, a box's number is its place in the room's list, a world box is min..max+1; plans are keyed room, entry door, team size, master plans first). The ONE method an API will fill is `BloodRushData.load()` (TODO(shared api)); nothing contacts a server. The rules are the table's, not ours: nearest door by Manhattan distance and only within 3 blocks (no fallback), door runner minimizes entry + wither distance, look = own list Mine, own stack Stack, any role's list Theirs, a CLAIM line is `Party > [rank] name: !Nbr R` (R 1-4 or d), a count different from the computed one clears the taken roles but not the door claim. ONLY BOXES SOURCE (brboxes-only-1117, killer560 11-17): `BloodRushData.boxes(room)` / `worldBoxes(room, frame)` serve Blood Rush Helper, the sim's starred mobs (`SimLiveMobs`, one spot mid-box) and Auto Clear: per room the shared table wins, else the jar's static `fallback-boxes.json` (the miniboss rooms the table lists as `mini` without a box, the yellow rooms and Rare Overgrown, built from the logger sessions by `tools/bloodrush/build-fallback-boxes.py`; plain, numbered, no plan, except that a `mini` room's box is every role's; `isShared(room)` says which), else none; never mixed in one room. Our spot learning, `BloodRushSpots`, the learn switch, `build-spots.py` and spawn-spots.json are deleted (old keys ignored, `killer560smod-bloodrush-spots.json` is in RETIRED_NAMES). When the shared API arrives only the shared part of `load()` changes: fill `Data.boxes/normal/master/doorer/doorerMaster/mini/version` from it (snapshot as offline fallback), leave `fallback()` alone, and a room the API lacks still falls back. Regenerate the data with `tools/bloodrush/build-br-data.py`, and the testkit's pinned fixture with `tools/bloodrush/gen-br-fixture.py BOXES.json PLANS.json out.txt.gz` (an independent implementation of the rules; it skips equal-distance probes because the tie-break is undefined). No player-visible text, doc or identifier names another mod. Testkit 1116-logic-bloodrush-table (every box and plan against the fixture), 1116-bloodrush-claims, 1103-sim-bloodrush. A hook the test calls through `ModUnderTest.staticCall` must be PUBLIC (it uses getMethod).
- Collection Tracker counted a sack's compaction as a gain (collcap-1117, killer560 2026-11-17: doubted the Collections HUD's gold rate; a logger recording of a Maniac Miner gold session settled it): Hypixel auto-compacts sack contents and prints BOTH sides in one [Sacks] message ("+94 Enchanted Gold Block, +106 Enchanted Gold Ingot, +1,696 Gold Ingot, -15,040 Enchanted Gold Ingot, -16,800 Gold Ingot"), and the tracker added every + line at base value but only a take-out that an inventory gain explained, so 1,856 real gold read as +2.4M and the HUD showed 300M/h while the net of all 16 recorded messages was 6.77M (the menu total later pulled the tracker's 54.2M back to 32.9M). `onChat` now nets per base item within one message: what a message adds minus its unexplained take-outs, never below 0. Testkit 1117-colltrack-compact-replay replays the 16 recorded messages. The API baseline and the menu's "Total Collected" are the only absolute numbers; a menu read pulls the tracker to it, so a big jump at a menu open means the running gain was off.
- Milestone Display never counted (milestonezero-1118, killer560 11-18 screenshot): the pattern allowed a 6-character prefix before "Milestone", but Hypixel prints the class word first ("Archer Milestone ❶: You have dealt 750,000 Ranged Damage so far! 07s", logger session 02:18 PM; the tab shows " Your Milestone: ☄❶"), so Archer (7), Healer (7) and Berserk (8) lines never matched; only Mage and Tank fit. The prefix is now the optional class word and nothing else (player chat keeps a colon or bracket before it). The HUD also drew nothing at 0; it now draws 0 in any dungeon run. Read the raw line from the logger (km-scripts/loggerq.py --kind in --grep) before writing a chat pattern, and replay it in the test. Testkit 1108-hx-milestone-hud.
- Missing Enchants (missingench-1118): the conflict groups live in assets/killer560smod/skyblock/missing-enchants.json ("pools", "never" holds Knockback), built from the public item-data enchants file and then cut to the groups the current SkyBlock wiki pages still state; Sharpness / Smite / Bane of Arthropods are compatible and must stay listed. Unconfirmed and dropped (so they list as missing): Depth Strider / Frost Walker, the Turbo-crop group. Ultimates are removed from the type lists; ultimate_one_for_all pools stay so an item holding it hides the enchants it excludes. The first tooltip after boot returns unchanged while the data loads on a worker thread (tests call loadNow). Hypixel prints some ids under other names (Drain = syphon, Gravity = dragon_hunter): names come from EnchantColorsFeature.loreName, capitalized after spaces AND hyphens.
- A packet the mod HOLDS and sends later must be dropped once the server makes it stale (termclose-1118): Hypixel answers a container close for a window it already shut with a close of its own, and vanilla `handleContainerClose` shuts whatever screen is open regardless of the id, so StillHold's late close of an old Fast Leap window shut his terminal or /stats 2-5 s later. StillHold drops a held close on the server's close of that window (`onServerClose`) and all of them on any open (`onServerOpen`); docs/LESSONS-AUTOMATION-PUZZLES.md, testkit 1118-termclose-serverclosed.
- Console children (powershell, ffmpeg, reg.exe) started from the game (javaw has no console) each get a NEW console that flashes as a window under Windows Terminal, and `-WindowStyle Hidden` still flashes first (modconwin-1119). Start every console child through `util/HiddenProcess`: `run(cmd, env, logFile, timeoutMs)` for a result (conhost --headless drops stdout and the exit code, so it runs a temp .cmd that writes both to files), `headless(cmd)` for a caller with its own channel (Spotify's reader talks over two named pipes the script creates; the plain stdio launch stays when conhost.exe is missing). Testkit 1119-logic-hidden-process.
- NO DISK WRITE ON THE CLIENT THREAD (freezefix-1120, 2026-11-20): `ScoreboardExtraData.save()` wrote its file from the tick and one stalled disk write froze his game 22 s (Limbo kick). A tick, chat or event handler builds its JSON string, then `SharedWriter.writeFile(path, text)` (ordered, drained at exit and before a profile copy); a read-merge-write goes in `SharedWriter.submit`. Never `Files.write*`/`ConfigJson.write`/`SharedRecords.save` straight from a tick or event.
- Two packet times compared against each other must be taken on the same thread: Auto Harp timed the board on the netty thread (HEAD inject, which runs there before ensureRunningOnSameThread re-queues) but the pling that answers a click on the render thread, so every round trip read up to a frame long and the lead sent clicks a row early (autoharp-misses-1124 fix10). Stamp both at the HEAD netty call and look the time up by packet identity on the render thread (AutoHarpFeature.NetStamps).
- A Melody's Harp score under 100% is pinned from the private logger's packet log (every set_slot, out click, pling with pitch, per-tick server ping), not guessed: Hypixel answers every click with a pling whose pitch is the song's note, and a missed note's pling is a different pitch, so diff the pling pitches against a 100% run of the same song (campfire-99-1125: one 0.571 where the 100% runs had 0.937 = note 179, whose click's round trip was 365 ms against ~100; its uplink was held as long as the note's whole 250 ms window, which no send time survives). Same-column repeats send no click-row slot packet (the quartz just stays); only the moved rows mark that step. Scripts: killer560s-mod-logs/campfire-99-1125-an.py, -steps.py.
- Hypixel renamed the four mana enchants to Vitality in lore (Strong Vitality X) while NBT ids stay *_mana: Enchant Colors keeps each level under both names (vitality-max-1130); any lore-name lookup must accept both.
- A per-run reset that reads another feature's run state on its first tick reads the LAST run's value when its tick is registered first (portaltint3-1130, 2026-11-30): ScoreCalculatorFeature (registered before LiveMapFeature) reset on a dropped held run and latched LiveMap's old boss latch for the whole next run, so Color Portal never drew and the Mimic went uncounted. Read such state only after a settle (runTicks >= 40) or after the owner has reset (testkit 1130-preboss-portal-held).
- Accessory power (accadvisor-1202, 2026-12-02): read an owned accessory's power from its "Accessory Power: +N" lore (his 130 sum to the bag's own 1,550; rarity alone gets Abicase wrong) and its recombobulation from `rarity_upgrades` (Pulse Ring, Relic of Power, Runebook rise on their own). Compare a buy with what it ends as (recomb kept by a craft, bag slot, recipe from the owned tier), never base rarity against a recombobulated one. `accadvisor/AccessoryRecipes` reads `assets/killer560smod/accessories/recipes.json`: rerun `tools/accessories/recipes.py` after a SkyBlock update with new accessories. `PriceData.Accessory` now carries soulbound, can_recombobulate, obtainment and needs; a new field there also goes in `toRaw` and the old-cache check.
- A file replaced by a temp file and a rename can be all zero bytes after a power loss, at its full size: Windows stores the rename at once and the bytes seconds later (four room files in two test instances after hard shutdowns). So data goes through `SharedWriter.writeFile` or `SharedFile.writeAtomically`, which flush before the rename, and settings through `ConfigJson.write`, which the settings writer flushes 250 ms later. A flush takes 3 to 20 ms, never on the game's thread. While a program holds the target open Windows refuses the rename and the file is written in place. `SharedFile` stays free of Minecraft and of the mod's other classes (`tools/shared-records` compiles it alone).
