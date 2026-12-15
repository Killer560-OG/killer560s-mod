# Auto Routes lessons

Auto Routes' runtime: node timing, warp aims, refused warps and awaits. Part of the automation lessons:
[LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md) (GrimAC, right-click pairing, ticks); Interactive Map trips, Auto Secret
and Auto Clear are in [LESSONS-AUTOCLEAR.md](LESSONS-AUTOCLEAR.md). Problem, then fix; verified only.

## Timing: chain timing, settles, completion

- **Auto Routes chain timing (testkit 62-argrim-chain / 96-ar-chain).** An etherwarp chain ran at 4 ticks per warp on the
  dedicated server (5 in the sim): landing seen, interact-delay settle, a tick for the walk step to re-fire. After a
  server-confirmed landing an etherwarp/path node that fires next goes on that same tick: 1.00 tick per warp (Grim clean),
  2.00 in the sim, whose integrated server answers a tick later. Only warp-into-warp skipped the settle: a breaker stacked
  on the landing tile and fired on the landing tick sent its digs and the dedicated server broke nothing (62-argrim-play,
  not traced). A warp fired on the landing tick stands 0.05 above the floor its look was recorded from, which put a
  16-block shallow warp one block long (96-ar-rotate), so a node fired off its own height re-aims from the eye with
  `TeleportUtils.getEtherwarpDirection`, as path hops do.
- **The Interact Delay was a fixed wait on every node transition but warp-into-warp** (494 times, 988 ticks, in his
  2026-10-19 logs). Obvious mode now has none: the next node goes the same tick when nothing acting on the world left this
  tick (`RouteExecutor.quietThisTick`, fed by `RightClickSendMixin`), else the next. What it guarded is checked against the
  server instead: the breaker digs again whatever still stands a round trip on and never moves on past a standing block,
  and a boom sent within 2 ticks of a landing that changed nothing goes once more. 96-ar-1019-nosettle: landing to breaker
  dig 3 -> 0 ticks, breaker to boom 5 -> 2, boom to warp 5 -> 2. Legit mode keeps the delay.
- **62-argrim-chain's 20/s pace is the server's answer time.** The same jar read 1.00 and 1.18-1.55 ticks per warp an hour
  apart on a busy machine, base fcba4045 included, and every slow warp still went on its landing's tick; there was no
  regressing commit. The case judges 20/s against the round trip it measures (testkit fullclear-1016).
- A route completes the tick its last node finishes (`RouteExecutor.finishAction`), not after the interact delay and a
  walk-step tick (that delay is a wait before a NEXT node). A one-node route therefore starts and completes inside
  `RouteExecutor.start()`/`complete()` before any executor tick runs, so nothing ever sees it running: anything that wants
  a route's progress (the Auto Routes Progress HUD, `RouteRunMemory.noteProgress`) must be told at start and at completion
  as well as each tick (102-sim-autosecret), and Auto Secret watches `RouteExecutor.completions()` /
  `lastCompletedRoom()`, not `isRunning()`. The planners' queue for that HUD is `autoroutes/RunPlan`, published by each
  planner at its own pick, never recomputed by the HUD.
- **A jump takes him out of every node's ring** (0.1 high by default), and standing in no node clears the latch,
  `justFinished` and `stoppedByUser`, so a finished JUMP node armed again the moment he landed back on it ("falls right back
  onto the node", killer560 2026-10-14). A finished jump node holds its tile for 3 s of real time
  (`RouteExecutor.jumpCooldownLeft`, gate line "jump cooldown N.Ns left"), then the latch rules apply; testkit
  96-ar-1014-jumpcd / 62-argrim-1014-jumpcd measure 3.04-3.10 s between fires, and a jump -> etherwarp route goes on at once.

- **A path arrival on a stack tile must fire before the nodes that move him** (pre1026-ar, 2026-10-26). It was ranked as an
  etherwarp, so on his Bridges route the stack "#3 ETHERWARP, #16 PATH" warped him away first and the arrival then ran 7 blocks
  off its tile; since 60920921 that stops the route ("not at path #16"): 96-ar-1017-bridges failed on the batch jar
  (batch1026-c-ar-1, unreported) and on bad234a8. `Route.fireRank` puts an arrival (second PATH of a pair) after every
  standing-still node and before etherwarp, path, jump and walk; every other node keeps its place.
- **A trap-room walk must stop ON the next node's point, not on its ring** (newtrap-route7, New Trap's bundled route
  stalled at #7 in the sim on every rotation): the held WALK fired the next node at the first touch of its 1x1 ring, up to
  0.8 short of the point, so breaker #6 broke the blocks over a 1x1 hole he was not standing over and the drop never came.
  `RouteExecutor.walkAlignOnto` now aligns onto the point with `Ap3TrapWalk.beginAlign` (discrete keys, body turn) before a
  non-WALK node fires, unless he already rests with his whole box in the ring; a refused align fires it anyway. Testkit
  1121-sim-trap-routes (blocks broken at #6, a drop of 10+, last node reached) and 62-argrim-1122-trapwalkalign(-same-*).
  The align gives the body back and holds no key on a tick his attack is queued; an attack queued EVERY tick held it for
  good (trapawait-1122): vanilla queues a mouse click only on the press, but `KeyboardHandler` calls `KeyMapping.click`
  on every key REPEAT too, so a keyboard-bound attack held down (or a 20 CPS clicker) is queued each tick. After 40
  given-back ticks the node now fires from where he stands (62-argrim-1123-trapwalkalign-attack-every-tick).
- **A trap walk whose node lies against a wall runs into the wall instead of aligning** (newtrap-corner-1129, killer560
  2026-11-29: "instead of having it align up high can it just run fully into the corner by the chest? that way it isnt as
  slow"). New Trap #6 sits in a 1-wide pocket beside the chest (room x 27, z 14, y 90; the chest's box ends at x 26.9375);
  the align onto its mid-pocket point took 10-24 ticks and twice stalled 101 ticks 0.2-0.6 off on 11-29. Its point is now
  27.5 / 14.3 against the pocket's north wall and #5's walk yaw -173.1 (0.12 east a block: less snags the 1-block nook at
  x 28 z 18 from a pearl landing at x 27.1, more misses the hole from x 26.3). `RouteExecutor.walkAlignOnto` keeps the held
  walk while a box at the node's point, 0.05 further along the walk's main axis, collides (`wallAhead`); he slides into the
  NE corner (27.7 / 14.3, whole box over the 1x1 hole) and the node fires once he is still inside it, else the align runs
  as before. Sim #4 -> #6: 46-48 ticks before, 41-42 after, no align (1121-sim-trap-routes asserts the spot and no align;
  1129-sim-trap-pearl-spread's 12 landings all fired within 0.18 of the corner). The capture in `rooms/New_Trap.json` is
  stored turned: route (x, z) is capture (z, 30 - x).
  A bundled route edit never reaches a player with his OWN Auto Routes route for the room (AutoTrap.overlayFor hands the
  bundled one over only while he has none): his 26.3 kept #6 at 27.5 / 14.5 (0.2 short of the wall) and the 0.05 probe
  from that point aligned him there for 67 ticks (trap-beams-again-1129). `wallAhead` now probes from the point by the room
  his box has inside the node's ring plus 0.05, and a still stop fires the node only against the wall and inside it.
  The probe box sits on HIS line across the walk, not the point's: in r0 the corner wall lies beside the point's line
  (he slides to x 27.7), and a probe on the point's x aligned 0.775 off once. Testkit 1129-sim-trap-ownroute installs
  his values as his own route.
- **An await in a bundled trap route waits for HIS secret; the sim case must take one** (trapawait-1122): New Trap's #6
  awaits 1 secret (his route, 4a639361c). In the sim nobody takes it, so 1121-sim-trap-routes on the old case sat at #6 on
  every rotation: the await was right, the case was wrong. The case now checks #6 holds 80 ticks, then counts a lever click
  through `AwaitEvents.onLocalBlockClick` and the route digs within 3 ticks. Separately, node #3's ender pearl lands up to
  ~0.6 off (vanilla's server-side throw spread; same look and spot every run) and about 1 rotation in 9 drops him into the pit
  beside #4 (y -25), where the walk to #6 hits a wall and the route idles: not the await.
- **"Waiting for his walk" must not count while the route itself is still moving him** (acrev-trap-1122, his New Trap run
  2026-11-22 09:15): Dungeons Autopilot's walk-wait guard (10 still ticks on `RouteExecutor.awaitingWalk`) gave the route up
  10 t into #3's pearl flight, and in a trap room that stop is final. `awaitingWalk` is now false while a pearl the route
  threw has not teleported him (any position packet ends it, at most 100 t), a held walk or a trap align runs.
- **A saved trap walk is never replaced by a fresh plan** (same run): the first fresh plan from 0.62 off the start overwrote
  the bundled walk (his own), and every later start from the real spot then missed the 0.5 reuse window and planned 4.1 s
  standing still. A fresh plan is saved only for a pair with no valid saved walk. Testkit 1122-sim-trapstart.
- **A trap walk is planned AHEAD, never on the node** (ar-trapplan-eaten-1126, his New Trap 2026-11-26 01:02: #7 -> #8 had no
  saved walk and AP3's full first search, scaled to 4-4.4 s by the 16-block span, stood him on #7 for 50-61 ticks; he moved
  and the route stopped, three times). Two causes: his own New Trap route wins over the bundled one and its #7 -> #8 pair had
  never been walked (the bundled route has WALK nodes there, and bundled Old Trap #4 -> #5 has no saved walk either), and a
  saved walk that does not fit where he starts (0.88 off at speed 0.31) fell to the same full search although its answer is
  never kept. Fix: `RouteExecutor.prePlanTrapWalks` (every Auto Routes tick, returns at once outside a trap room) runs
  `Ap3TrapWalk.prePlan` for each PATH pair with no saved walk - the full search from the first node at rest, on one
  low-priority thread, the world read on the client thread - and saves it as a first plan; a start within 4 blocks of a
  saved at-rest walk's start that does not fit it aligns onto that start (camera-method align, ~10 ticks) and plays it. A
  quick 300 ms search is no answer: it finds 1-2 ticks of a 20-block walk, and driving those left him stuck (0-tick
  re-plans, "no progress"); waiting for it to complete stood him 5.7 s. Testkit
  62-argrim-1126-trapplan(-same-use/-swap).
- **A path hop held on a breaker block is bounded** (Spider run 7, 78 t until his click on a block its breaker skipped):
  after 10 t the rest of the pair is planned round the standing block (`RoutePathPlanner.planFrom` with `standingSolid`),
  and after 30 t the warp goes as his click would send it; a block that goes sooner still warps on that tick. Testkit 637.

## Aiming a node

- **One etherwarp pass-through list: `TeleportUtils.flagsOf` (PASSABLE / BLOCKS_FEET)** (etherwarp-vines-1125). The
  Etherwarp Overlay and AutoPuzzleUtil kept their own copies; the overlay's lacked BigDripleafStemBlock and CandleBlock, so
  the box stopped at Galatea's hanging mangrove "vines" (big_dripleaf_stem, placed by the server with each regrown tree)
  while the server warped past them (4 of his logged AOTV warps, 11-24). Both now read the table; the overlay alone also
  treats a vine as blocking the feet. A new pass-through block goes in `TeleportUtils.buildFlags` only (testkit
  1125-ew-dripleaf-stem).

- **An etherwarp node's recorded look is right from the node's own spot and nowhere else** (his Museum #10 armed 0.6 off
  center and 0.27 up mid-jump, fired the recorded look, landed a block wide of #11). The ring is up to 0.8 wide either
  side, and only a height difference used to trigger the re-aim. `RouteExecutor.reaimIfMoved` re-aims at the recorded
  landing block from wherever he is, by any axis, at set-up AND on the tick the use goes out (sent at the start of a tick,
  so the server has exactly the client's position). Where no ray from his spot reaches the block (a pillar hides it from
  one corner of #10's ring), `stepOntoWarpSpot` walks him back toward the node with sneak-held discrete keys until one
  does, or onto the spot, then fires. Testkit 96-ar-398-offnode (old jar lands at his exact (-79.5, -105.5)). The aim must
  also HOLD, not just land: see "A run-time etherwarp aim must HOLD" in [LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md).
- **In obvious mode `Minecraft.pick` uses the HELD camera, not the body.** `Ap3ViewYawMixin` makes `getViewYRot/XRot`
  return `ViewFreeze`'s view, and the crosshair pick reads those, so a vanilla key press while the body is turned acts on the
  block the CAMERA looks at. The crypt node holds the real use key (vanilla `handleKeybinds`: held + `rightClickDelay == 0` ->
  `startUseItem`, every 4 ticks, javap 26.1.2 and 26.2) and `autoroutes/mixin/HeldUsePickMixin` re-picks along the body at
  the end of `pick` while it holds. Vanilla's held use with a sword on a floor sends `use_item_on`, `use_item`,
  `use_item_on` (both hands), which 62-argrim-crypt compares against a harness-held key.
- **A held key does nothing under a screen.** `Minecraft.tick` runs `handleKeybinds` only while `overlay == null && screen
  == null` (javap 26.1.2 and 26.2), so the crypt node's held use key sent no use with the Interactive Map open (Run While
  Map Open) and timed out (96-ar-405-crypt-mapopen: 0 uses / 101 ticks against 3 uses / 9 ticks). `HeldUsePickMixin` runs
  vanilla's held-use step itself after the tick's `pick` while `RouteExecutor.heldUseUnderScreen` (key down,
  `rightClickDelay == 0`, not using; the delay counts down whatever the screen). Every other node sends its packets
  directly or through the input mixin, which run under screens.
- **A use-on-block packet carries no rotation** - the server uses whatever the last movement packet reported, and vanilla
  sends a tick's held use BEFORE that tick's movement packet. A crypt node turning straight down and holding use the same
  tick sent its first use at the look he armed with (30.0, or 89.85-89.96 in legit; testkit 96-ar-653). It now holds use
  only after two ticks reading pitch 90.0. RouteRotation's ease also never reached its target exactly (a decaying arc
  tail kept it thousandths off), so its last 0.01 degree now lands exactly and the arc stops there (hype-down).
- **The sim's ability hook ended vanilla's right click after its block half** (96-ar-chain after 96-ar-awaitskip: every
  corner warp waited a tick, `[0, 0, 1, ...]`). `SimAbilities.onClientUse` answers a block click with an ability item
  SUCCESS (no prediction for a reskinned block item), and `Minecraft.startUseItem` stops at a Success; on Hypixel the same
  click PASSes (stone with a sword or shovel) and the use half follows in the tick, pairing it. So `util/RightClick` held a
  crypt node's Hyperion floor click unpaired for good. `roomsim/mixin/SimUseHalfMixin` turns that Success into PASS inside
  `startUseItem` only, so vanilla sends the use half; the sim's server pairs it. 96-ar-awaitskip asserts nothing is left
  unpaired.
- **A sceptre crypt node's reach check must not stop at its own bat.** `WeaponReach.batImpact` ends at the first living
  entity on the line, and the node's sceptre bat in flight is one, so the mob it had just shot read "out of reach" for a
  tick and the node turned to the next mob between a mob's two uses (96-ar-1015-cryptaim "2 mobs": 14, 13, 14).
  `cryptMobOwed` traces blocks only (crypt-aim-2-1016): A, A, B, B, C, C. Crypt mobs are told by Hypixel's whole name tag
  (`autoroutes/CryptMobs.TAG`, "Crypt Undead" or "Prince" with its health), never by "appeared near me", since entering a
  room brings every mob into tracking range at once.
- **A boom node stores only a look, and the look was cast from the live eye.** With the previous warp's sneak still held
  (0.35 lower) a shallow look met the floor a block short of the block it was recorded on, and Hypixel blows only what is
  within 3 of the dug block: his Museum #11 (27 degrees down) dug -167, 68, -163 and changed nothing; fired standing it dug
  -166 and blew 30. `RouteExecutor.planBoom` casts the look from the node's standing eye once (`/ar add` is typed
  standing) and every send aims at that block from wherever the eye is. Testkit 96-ar-1020-boomsneak and
  62-argrim-1020-boomsneak (main blows nothing, fixed blows both, GrimAC clean). A boom that blew this run is remembered
  (`RouteRunMemory.boomed`, keyed with its look: a stack's booms share a tile) and a re-run of its stack completes it at
  once (main re-sent it and waited 13 ticks per re-run of a two-boom stack).
- A Superboom does not break the block it lands on: it blows the crypt or wall NEAR it. The boom node watched only the hit
  block and its six neighbors, so a boom that opened a crypt a block over read as "superboom didn't break anything" and
  stopped the route (his Museum stack, 2026-10-06). It watches a radius-3 cube, and a boom that changes nothing within a
  round trip completes (nothing left to blow) instead of stopping; 96-ar-museum plays his exact route.
- **A breaker node fired with the sneak still at the server measures from the 1.27 eye.** His Wizard #1 (start node, right
  after the map's sneaking warp) left its third block at 4.71; the stacked #2 etherwarp put the sneak back, the block never
  came in reach and #2's landing stayed shut. A non-sneaking breaker node waits (one tick in the sim) while a block is in
  reach only from the standing eye (`RouteExecutor.breakerStandTicks`; testkit 62-argrim-1020-breakerstand).
- **`/ar edit db` measured reach from the NODE, not from him** (killer560, 2026-10-09: "it says they are too far for my
  breaker"). Picks are measured eye-to-box at 4.5 (a plain dig - the wiki gives the Dungeon Breaker no range), and a pick
  far from the node is only noted in chat, since playback digs from wherever the route has him (96-ar-658-dbreach).
- **A rule that fires on "blocks standing" cannot tell a regrow from an edit.** The breaker re-fire (2026-10-12) breaks a
  latched breaker node's standing blocks while he stands on it; `/ar edit db` picks add standing blocks to exactly that
  node, so the tick edit mode closed it broke both picks (96-ar-add: 2 digs). The picks themselves never sent a packet.
  Closing edit mode now puts the room's breaker nodes in the re-fire's `refired` set.

## Refused and dropped warps

- **No planner may stop inside a trap room on the way in** (newtrap-1121, his 26.3 log 2026-11-21 23:00:37, 23:00:59,
  23:02:06): every bad New Trap entry was the start-node warp falling back to `EtherwarpPathfinder.legacyDungeonPath`
  ("the floor graph only lands near ... - room by room: N warp(s)"). Its door leg counted ANY landing inside the next room
  as done, so a hop landed inside New Trap and the next had to go from there: "You cannot use abilities in this room!",
  "not warping from inside New Trap", the trip stopped. The floor graph and the exact search already refused dead-end
  rooms (`deadEnds`: trap, Teleport Maze, Boulder); the room-by-room planner now does too (only the trip's last landing
  may lie in one). Any new planner leg must take `deadEnds`. Testkit 1121-sim-trap-routes calls the legacy planner from
  five spots next to each trap, all four rotations, and fails on a firing spot inside the trap.
  Two more leaks (newtrap-1121-fix): `EtherSearch` let a leg's GOAL BLOCK skip `landingOk` and the blacklist even when the
  leg's own `isGoal` refused it (the door leg's door-minus-one block can lie in the trap); the exemption now holds only
  when `isGoal` takes the goal. And `deadEnds` tested the block's corner, so the doorway block (the map's room edge splits
  it) passed while the server counts it as the trap (its edge lies half a block past the map's, like AutoTrap's
  LEAVE_MARGIN): the sim refused the warp from (-120.5,-40,-136.5). `deadEnds` now probes the block's center and half a
  block either way on each axis. Reading a path: every `EtherwarpPathfinder.Node` is a FIRING spot (the block he stands on
  and the aim used from it); `smooth` leaves the final landing out, so the last landing is the last node's warp cast
  (`TeleportUtils.getEtherPos`), never the last node's `pos`.

- **Hypixel acks block clicks but not a bare item use** (Mod Only Test log 2026-10-19): the refused-warp retry gated on
  `ChestWindows.acked(warpUseSeq)` fired only when one of HIS later block clicks brought an ack in, and never in six Slime
  #9 refusals, each of which sat the 60-tick timeout and re-fired #5's whole stack from the same spot. The retry now also
  counts a use as handled after `NO_ACK_ROUND_TRIPS`; an unlanded warp from an unmoved spot holds its node
  (`refireHoldAt`) until he left-clicks or moves; and a resend re-selects the etherwarp item (two resends went out with
  BAT_WAND / ITEM_SPIRIT_BOW after he changed slots while it waited).
- **A warp the server will take as an unpaired click's second half is sent again, not waited out** (fullclear-1016; his
  Cathedral #15 and Crypt #5, every time a chest opened with the AOTV by the hop's spot). The 1.8 server's ray (1.54 eye)
  met oak leaves the client's 1.27 look never reaches, `RightClick.reaimIfUnpairable` found no look with agreeing rays,
  and the use was dropped: Auto Routes sat out its 61-tick landing timeout until Route Stall stopped the route; the
  Interactive Map chained four more hops from the landing that never came. The dropped use clears the server's stored
  click whatever happens, so when `barePairedUses()` rose on a warp both executors send it again after
  `RightClick.eatenRetryTicks()` (1.5x the measured round trip + 2 ticks, at least 3; 300 ms before the first pong) with no
  landing, and ClearExecutor queues nothing behind it meanwhile. If the judgment was wrong the landing arrives inside that
  and nothing is resent. Testkit 96-ar-1016-eaten (main: timed out; fixed: resent 4 ticks after, landed).
- **An unpaired click outlives the warp after it and eats a later one** (his Bridges, 2026-10-17: "after the second dungeon
  breaker I cannot get it to make that etherwarp ... if it stalls out then it works"). Secret Aura flipped #1's lever with
  the AOTV in hand; #1's warp was a right click in the air, so the lever's verdict stayed stored through #2's breaker. The
  warp down the hole the breaker opened passes under the rim from the 1.27 eye while the 1.54 ray meets Stone Bricks at
  -83, -51, -118 2.8 out, and no other look onto the landing had agreeing rays: the use paired with the 10-tick-old lever
  click and was dropped, every run. The stall "worked" because the dropped use had paired the click.
  `RouteExecutor.spendStaleClickFirst` pairs the click with a bare Dungeon Breaker use at the heard look the tick before
  (`RightClick.spendStoredClick`: only when `unpairable` holds, i.e. the client's look reaches no block, so one bare use is
  what a vanilla right click sends) and the warp goes the next tick. Testkit 96-ar-1017-bridges (his route, exact),
  62-argrim-1017-breakerwarp.
- **A spend clears the click, whatever the eyes say** (autoroutes-stuck-1126, killer560 2026-11-26: "my auto routes keep
  getting stuck"): aa0f8f5ee (11-25) made `RightClick.onUse` clear `unpaired` only when EVERY server eye's ray meets a block.
  At a block corner the 1.54 ray met it and the 1.27 one missed, so after `spendStoredClick`'s breaker use the click still
  read unpaired, the next tick spent again, and so on: one breaker use and two hotbar swaps every tick, the warp never sent
  (his Banners #5 154 ticks, Mines #6 120, Cathedral #3 63, Purple Flags #12 84; 7 stalls in 40 minutes, ~1,100 loop ticks
  on 11-25). A spend now clears it: sending the same packet again cannot pair anything more, and a warp still eaten falls
  to the refused-warp retry. The spend's packet carries the WARP's look, not the heard one: `heard()` allows 0.05 degrees,
  and when his attack had left the heard look 0.01 off, the warp's turn the next tick made the spend's use BadPacketsJ
  (GrimAC compares a use's look with the next tick packet's). Testkit 1126-arstuck-spendloop, 62-argrim-1126-spendsame-*.
- **A warp the server refused is sent once more, not waited out** (fullclear-1016 run 019, his Doors #13 hop 3: the
  server's ray stopped at a jungle log - the shut way described under "His routes count a secret bat's APPEARANCE"; the
  retry is a guard, not Doors' fix). With no landing a round trip on and him not moved, `RouteExecutor.retryAim` aims at
  the same block with a look that holds within `EtherSearch.AIM_MARGIN`; a saved hop fired from its own spot is re-aimed
  first when its look only lands for its exact floats (`TeleportUtils.holdsOn`). Testkit 96-ar-1016-refused. Since
  2026-10-19: on Hypixel the first warp a tick after a Secret Aura lever or chest click went unanswered in 6 of 8 cases
  (cause NOT found: server ray met nothing, the same look landed on the resend), and the retry, gated on 3 round trips
  because Hypixel never acks a bare use, came 13-22 ticks later while every landing took 2-4. It now goes past
  `RouteExecutor.refusedRetryTicks()` (2x the slowest of the last 5 landings + 2, or `eatenRetryTicks`), up to twice per
  warp, and `retryAim` resends the same look when no other holds (it used to send nothing: Pedestal #3 waited for his left
  click). Each secret await logs "secret gap: ..." when the next node fires. Risk on Hypixel: a landing slower than the
  retry (plus measured server lag) would be followed by a second warp; ServerLag covers stalls, not a single late packet.
- **On Hypixel a use one client tick after a block click made with the SAME item gets no teleport about two times in
  three** (ar-1019, every AOTV warp with an unpaired AOTV click before it in his 2026-10-19 logs): 1 tick after, 45 of 69
  refused; 2 ticks, 1 of 7; 3+, 0 of ~250; after a Dungeon Breaker or Superboom click, 3 of 3 landed one tick on. Every
  K=1 case had a fresh sneak, but 19 of 19 fresh-sneak warps with no click landed, and the server ray met nothing in every
  refusal, so it is neither the sneak nor the 1.8 pairing; the cause is NOT known. The reference (`interactDelay = 2`) and the reference
  (`lastBlockC08 = 2`) both resume at N+2. `RouteExecutor.clickGapHolds` sends the warp two client tick ends after such a
  click (counted from `client_tick_end` packets, the server's own clock); the testkit's `HypixelClickThenUse` plays the
  rule (96-ar-1019-clickgap: main ignored the warp and retried, 7 ticks; fixed 3). `ar1019-refusals.py` in
  killer560s-mod-logs rebuilds the table from any log.
- **Auto Secret's held first warp is no foreign camera hold for Secret Aura** (lastsecret-cap-1125, testkit 147 Flags and
  Rails): the held warp's BodyAim keeps ViewFreeze held, so Secret Aura's TurnFirst waited out FOREIGN_WAIT (10 ticks)
  before turning to the room's last chest, and its click went on the 20-tick cap's own tick (chosen 1781, clicked 1792, cap
  1793). Its TURN now passes `ClearExecutor::heldAtStart` as ownHold. The click itself was never lost: it goes out before
  the warp on the same connection and the sim counts it a tick later.

## Awaits

- Awaits never read the "x/y Secrets" bar (since 2026-10-05): it is the ROOM's count, so a teammate's secret raised it,
  and levers never touch it. `autoroutes/AwaitEvents` counts only his own clicks/pickups/nearby bat spawns/mimic kill,
  from the previous node's finish. The sim still sends the bar (`roomsim/SimActionBar`) for the map.
- An await met by the chest CLICK lets the route warp before the chest's window arrives, which is right - Hypixel credits
  the chest on the click - but the late window then stopped the route ("a screen opened"). A container screen within 2 s
  of our own chest click is waited under (98b457be; 96-ar-play emulates the late window). In the sim the window arrives
  1-2 ticks after the click, so whether it lands before the use is the client/server tick phase, which drifts through a
  session; when it does, the action starts over under it ("window arrived after the await was met", logged) and acts a
  tick or two later. 96-ar-1015-reaim's control read 2 for 1 in session runs; it reruns a side the window landed in.
- **The start node's lookback.** Secret Aura and Auto Routes are released on the same tick after an Interactive Map warp,
  and the aura ticks first (CheatUtils registers before Auto Routes), so its click on the start node's secret came one
  tick before `AwaitEvents.begin` and #1's await sat at 0/1 (Museum, three runs of four, 2026-10-07). `begin` counts his
  own secret clicks and pickups from the last `START_LOOKBACK` (10) ticks (96-ar-398-startawait). But Secret Aura also
  takes the LAST room's secret as the map's warp leaves it, inside those 10 ticks, and that met Museum #1's await from 50
  blocks away (fullclear-1016 run 010), so a pre-start secret counts only within `RouteRunMemory.NEAR_NODE` of where he
  stands when the route starts (96-ar-1016-farstart).
- **`tickAwait` uses the same `step` field as the action**: an etherwarp node waiting on its await is in `Step.CONFIRM`
  before its PREP has set `warpLanding`. `checkCorrections` read that as the warp's confirm and measured a 1-block server
  move from a stale landing ("47.4 from its landing"), let the start node go, and the route stood still (his 1 in 5 "map
  warp put me off the node"). It now requires `awaitPhaseDone`, and `beginAction` clears the warp fields. What moved him
  that block in his sim is NOT found: 20 map warps with his mimic, slot, speed 600 and the map open never moved him
  (96-ar-405-startwarp), so the case injects the move.
- **On Hypixel the item he warps onto is taken in the same batch as the landing** (killer560, 2026-10-14: "it picks them
  up faster than it knows it grabs them"). The take packet is handled before the route's tick sees the landing, so it was
  counted in the previous node's window and wiped by `window()`; an integrated server picks up a server tick later, so the
  sim never showed it. A secret got while the previous node was acting, in its last `AwaitEvents.CARRY_TICKS` (10), within
  6 blocks and unclaimed, counts for the next node; the sim picks up on the teleport step
  (`SimSecretItems.pickupOnLanding`), and the testkit's `HypixelOrder` forces that order on any jar (96-ar-1015-landpickup).
- **A secret got under a node with no await belongs to the next await, however many await-less nodes come between**
  (fullclear-1016 run 004, his Double Diamond #4 PATH / #5 breaker / #6 etherwarp, #7 awaiting the item the breaker opened:
  the Magnetic Talisman range picked it up while #4/#5 acted and #7 waited 20 s). `finishAction` keeps the carry a node
  began with when it has no await (`nodeCarry`). Testkit 96-ar-1016-carry.
- **A left click only skips while the node is ALREADY waiting** - one made while the warp onto it was in flight went to
  vanilla as a swing a tick before the await opened, and one while Kill Mimic held the hands was never read (that branch
  of `tick` returned before `tickAction`). Both are taken now: held `EARLY_SKIP_TICKS` (10) for the next await, and Kill
  Mimic is stopped by the skip (96-ar-1015-earlyskip, -mimicskip).
- **A lever is not one of a room's secrets.** Awaits count his lever flips (a route records one to wait on), but Auto
  Secret's room count reused that memory ("Museum: every secret counted (5/5: map 4/5)" with the lever as the fifth,
  fullclear-1016 runs 002-004). `RouteRunMemory.secretsSince` / `secretsWhatSince` leave levers out; awaits still count them.
- **The Redstone Key.** Hypixel credits the PLACING ("rewards 1 secret", wiki): the node click counts (at once with a key
  known found on an open face, else on the server's answer); Secret Aura has always placed it (no hotbar swap: not an item
  since 0.18.4) (aura-skull-place-1016, testkit 1415, 96-ar-1016-key*, 848). His routes also count the key's PICKUP as an
  await event (his Redstone Crypt #1, await 2: its chest and the key, stood 20 s on every floor once only the placing
  counted, ce2cc26b), so the pickup counts again once the skull goes (`AwaitEvents.countPickup`) and the run memory files
  it like a lever, so Auto Secret's room count still has only Hypixel's secrets (96-ar-1016-keyawait/-keyaura).
- **An await beside a Redstone Key spot the key never spawned at starts one secret on** (killer560, 2026-10-18: a room
  with two key spots needs an await at each, and the empty one waited until he clicked). `autoroutes/KeySpots` reads the
  room's key spots from the room database; a node with a SECRET await whose eye (feet + 1.62) is within 4.5 of a spot's
  block box gets one remembered secret per spot that is loaded, holds no player head, and never held a key this run (each
  spot is looked at every tick in the room, and his click on a key marks it), only in a room with two or more spots
  (Redstone Key). Any player head counts as not empty, so a head whose profile has not reached the client yet is never
  read as "no key". Testkit 1018-ar-keyspot-empty.
- **Secret Aura clicks nothing while a route runs unless the node waits for secrets** (killer560, 2026-10-16: a WALK route
  sprinting past a lever had the aura flip it mid-walk and miss its chest; 96-ar-1016-auranoawait). The one gate is
  `RouteExecutor.secretAuraMayClick()`, asked in `SecretAuraFeature.tick` before the body turn, the ActionGate and the
  attempt booking, and in `scanTaking`, so a held-back secret is just picked again later. It is true with no route
  running, and in a run only while the active node waits on a SECRET await it has not met. A warp in flight, the settle
  between nodes, a DELAY await, a crypt/bat node and an await already met all say no. So a secret passed mid-route is
  taken only if an await node has it in reach (Kill Mimic's trapped chest and the Redstone Key's pickup and placing too);
  item pickups are untouched (96-ar-1016-auraawait, 62-argrim-1016-auraawait).
- **His routes count a secret bat's APPEARANCE toward the node waiting when it appears, BAT node or not** (the rule).
  Deathmite #11 breaker awaits 2, a chest and the bat that #12 BAT then kills, on one tile; taking the appearance away from
  #11 while a BAT node was ahead stalled it 20 s (fullclear-1016 run 034), so that change was reverted. The same rule is
  why his Doors fails under aura-await-only: #7 awaits 2, the bat appears 8.6 blocks off and meets one, the second lever
  is left to Secret Aura mid-route, and the way it opens stays shut, so #13's hop 3 is refused at that jungle log. Route
  data ("needs await node"), not code.
- **A sceptre BAT node counts its uses from the OUTGOING use packets** (`BlockClickGapSendMixin`:
  `ServerboundUseItemOnPacket` and `ServerboundUseItemPacket`), one per tick. The game-mode calls (`useItem` HEAD,
  `useItemOn` RETURN) are not seen in the sim: Fabric's UseBlockCallback answers an ability item at the head, so the first
  version never left its two downward uses (96-ar-1015-batseek). Past two it lets go of the held key and sends plain item
  uses at the nearest secret bat. Run memory carries between cases: call `forgetRunMemory` first or the node says "its bat
  was already killed". No real Hypixel BAT-node run exists in his logs yet (every `Node #N BAT` line in Mod Only Test is a
  sim run), so "a bat already alive on arrival is never killed" is NOT reproduced (96-ar-1015-batpresent passes on main).
- **A Spirit Sceptre fired straight down never reaches a mimic six blocks up** (his Chains: the trapped chest at y -43 over
  his feet at -49, 51 uses at pitch 90.0, then "did not die in 5 s"). The blast is 6 from where the bat hits the floor.
  Kill Mimic sends two uses down and aims the rest at the mimic (a new baby zombie by the chest, `AwaitEvents.liveMimic`)
  while `RouteExecutor.sceptreReaches` says its bat gets there, in every room (killer560, 2026-10-17); obvious mode uses
  only once the server has heard the look. Testkit 96-ar-1017-mimicaim (main: 51 down, no kill; branch: 2 down, 3 aimed,
  killed), 62-argrim-1017-mimicaim.
- **Auto Routes lost one tick when Secret Aura handed the body back on a warp's firing tick** (arhandback-1115). `RightClick.mustTurnFirst` judged only the look the server last HEARD, the aura's click look. Secret Aura's range is measured to the lever's FULL cube (4.30) but it aims at a point on the outline up to 4.8 away, so that look's 4.5-block server ray met nothing and the AIM step did not turn early; the hand-back look (his view, the floor) that this tick's movement packet then reported did meet a block, so the use had to wait a tick for the turn (click to use 3 ticks, Altar node 9). The AIM step's early turn now asks `mustTurnFirst(..., early=true)`, which also judges the look about to be reported (only while an unpaired block click is open and the body differs from the sent look): 2 ticks. Reproduce it with a lever whose click look meets nothing, a floor lever on a stone at 4.3 cube distance: one 2 blocks off lets the click look meet it, and the old jar takes 2 ticks too. Testkit 62-argrim-1116-ar-handback / -ordere (old jar 3, fixed 2).
- **The PacketOrderE whole-step hold costs no tick after a Secret Aura click** (arhandback3-1116): the hold falls in the click's own tick, where the aura still owns the body and hands it back only next tick, so a swap-only hold (tried as e125471af, kept on branch arhandback2-1116-itemB) measured the same 2 ticks as the whole-step hold on both the swap (stick) and no-swap (AOTV) case. Run 12's Grand Library hold was its last hold line, not its failure (chest-click artifact, arfinder STATE.md).
- **The PacketOrderE whole-step hold costs no tick after a Secret Aura click** (arhandback3-1116): the hold falls in the click's own tick, where the aura still owns the body and hands it back only next tick, so a swap-only hold (tried as e125471af, kept on branch arhandback2-1116-itemB) measured the same 2 ticks as the whole-step hold on both the swap (stick) and no-swap (AOTV) case. Run 12's Grand Library hold was its last hold line, not its failure (chest-click artifact, arfinder STATE.md). arsneak-1116 tried sending the sneak (and the turn) in the click's own tick: the sneak went, the use still came 2 ticks after the click on 26.2 and 26.3. The floor is the TURN, not the sneak: the click's tick must report the click's look (GrimAC RotationPlace post-flying, util/TurnFirst) and the click is unpaired, so the server must hear the warp's look before the use (util/RightClick.mustTurnFirst): turn at t+1, use at t+2. Only a click made with an empty hand (nothing unpaired) could go faster; not worth the code. Testkit 62-argrim-1116-ar-ordere / -same-ordere-second pin at most 2.
- A stack is only a run of CONSECUTIVE same-tile nodes in path order (arstack-1115, route finder, Altar room: #14 was stacked with #12 and the bat and warp between them skipped, #15 could not aim). `Route.stackOf` used to take every node on the tile, so a route that comes back to a tile it visited earlier fired the later node with the earlier stack; a later return is now a new stack that fires in order. Testkit 96-ar-1115-stack-return (A,B,C,D warps in order, plus a boom+warp control that still stacks). A path ARRIVAL (second PATH of a pair) is transparent: it breaks no run and always joins its own tile's stack, since it fires nothing and is only real where he stands (the first version broke 96-ar-path and 96-ar-1017-bridges by treating it as an ordinary node).
- The consecutive-run rule left a node stranded (autoroutes-node-number-skip-1126, his Raccoon and Supertall 11-26: "if i make a node nubmer 7 but the node that goes onto it is 4 then it just wont fire number 7"): a node on the tile he is left on but not adjacent in number was in no stack, and steppedOntoOther skips the last-fired node's tile, so the route sat idle ("trace idle 60 tick(s)"). Same after an out-of-order landing: the nodes it went past never fired, even when he later stood on one. Fix: `Route.stackWithSkipped` (path-less routes, through `RouteExecutor.stackFor`) adds unfired same-tile nodes numbered between the run's first node and the trigger, and, only when nothing in the stack moves him off the tile, later unfired ones too; a moving stack keeps them for the return (the arstack-1115 rule). Testkit 1126-ar-node-number-jump-later/-skipped/-control.
- Auto Routes await chest clicks (arawait-1116): `AwaitEvents.notASecretItem` treats an item made near a chest click as that chest's loot, but only within `CHEST_DROP_WINDOW_MS` (2 s) of the click; before, up to 64 clicks lived forever, so in the sim (every room at one world spot) or beside any old chest an item secret was never counted and the route stalled. A hx session mixing a new case with 1101-dhud-chestdrop hung once on both versions before any test line (Fabric test-thread phase deadlock) and passed on rerun. Testkit 1116-ar-await-*.
- **Auto Routes' etherwarp sneak and his own actions in the same tick** (arsneak-1116): a menu click (or close) while the route's sneak is at the server is GrimAC MultiActionsC/D, so `InventoryWalkFeature.holdsMenuPackets` holds his clicks while a route runs and the last sent input has shift, Inventory Walk on or off (they go in the first keyless tick). His left click goes out in handleKeybinds aimed by his VIEW, while a warp's body turn is held by BodyAim: a use with a turned body in his attack's tick drew Hitboxes, so the warp gives the body back (`BodyAim.giveBack`) and waits a tick when `ActionGate.hisClickQueued(keyAttack)` (not while a missing block or pick holds the warp: there his click sends it). Testkit: his vanilla swap must start before the aura (SameTick `armedBy`), or the route's PREP select overwrites it before vanilla sends it; a server teleport answered before the aura's click makes the server drop that click, so TP cases teleport in the warp's ticks.
- **A warp two ticks after a click with the same AOTV is still refused one time in five** (arwrong-1118, his 2026-11-18 routes): 15 of 74 Auto Routes warps two ticks after a Secret Aura chest/lever click with the AOTV got no teleport (all November logs 25 of 143), three or more ticks after 30 of 30 landed. `RouteExecutor.CLICK_TO_WARP_TICKS` is 3 (also the Interactive Map / Auto Clear gap through `clickGapPending`); a refusal costs 8-12 ticks plus the resend. Testkit 96-ar-1015-warpclick, 62-argrim-1015-clickwarp.
- **A use whose sneak goes out in its own tick is cast from the STANDING eye** (arwrong-1118): Hypixel sets the sneak at once but crouches him (eye 1.62 -> 1.27) only on its next player tick. All 7 wrong landings of his 2026-11-18 routes were first path hops fired that way (6 of 133 such uses, 0 of 475 with an older sneak); in 6 the crouched ray meets the planned block and the standing ray exactly the block he landed on (killer560s-mod-logs/arwrong-1118-off.py). A check that the look lands from both eyes is on the unshipped branch arwrong-1118-sneak: the gametest's lockstep never sends a use in its sneak's own tick (the sneak always reaches the server a tick earlier), so testkit 96-ar-1118-freshsneak (and harness `FreshSneakEye`, which lifts the server player 0.35) could not reach it. Proof must come from his own routes: a fresh-sneak use in his log that lands right with the check on.
- **An await met by a secret click: the warp's sneak goes in the click's own tick** (tl1127-await-confirm, his 11-27 runs). Chest, lever and essence awaits are met by our own click packet in its own tick (AwaitEvents.onLocalBlockClick; a locked-chest message takes it back), so "confirm after the secret action" is no server wait: it is the click tick, which must report the click's look (RotationPlace) and is 3 ticks from the earliest warp Hypixel takes with the same item (CLICK_TO_WARP_TICKS). But the await keeps the sneak up (a sneaking click uses the item), so the sneak went out a tick after the click and on click+3 it was still fresh (sneakFresh(2)): with no look landing from both eyes, 42 of 124 click-met warps went on click+4. The PacketOrderE hold now presses the sneak when that click meets an etherwarp node's await (`sneakAheadOfMetAwait`): it goes behind the click on the wire, the server takes the click unsneaked, the use goes on click+3. Items count on his take_item_entity (the server's own credit) and bats on appearance or on death after his weapon use: no earlier signal is proof. Testkit 62-argrim-1127-ar-await-sneak.
- **An etherwarp node chain turns in the landing's teleport answer too** (arwrong-1118): 11 of 32 bare node-to-node chains after a Secret Aura click sat a tick "waiting for the server to hear the look first"; `beforeTeleportAnswer` now does for an ETHERWARP node whose next node is a bare etherwarp (landing in its ring) what it did for path hops. Testkit 96-ar-1118-nodechain.
- **A secret bat already there counts** (batnode-spawned-1121, killer560 2026-11-21: "sometimes the bat is already spawned but it doesnt detect that for a bat node"): `AwaitEvents.window()` primed `seenBats` with every live Bat and `tick` marked a bat seen even when it was out of range, so a secret bat that existed before the route or window began, or spawned over 10 blocks off and was then approached, never counted for an await or the node's appearance secret. Now only a non-secret bat is ignored for good; a secret bat is judged each tick (beyond `BAT_SPAWN_RANGE` it waits in `farBats`, logged once) and counted the first tick it is in range unless `RouteRunMemory` already holds `bat <id>` (a bat killed or counted earlier this run stays skipped). The Spirit Sceptre BAT node still sends its `BAT_DOWN_USES` straight down first even with the bat already in sight (his 2026-10-15 rule, 96-ar-1015-batseek); a first fix that skipped them broke that case and was reverted. Clear bats between await rows in a test (`clearSecretBats`), and take the LogTap mark BEFORE arming: an already-there bat meets the await on the route's first tick, before a mark taken after `arm` (the first proof run failed on that). Grim server commands: `attribute` takes ONE entity, so `@e[tag=x]` needs `limit=1` (else "Only one entity is allowed" and the bat keeps 6 health). Testkit 96-ar-await ("a bat already there" expects met; fails on origin), 62-argrim-1121-batpresent[-same-use|-same-swap].
- **A held path hop's replan flies the floor graph's plan at once** (arholds-1123, his 2026-11-22 runs): `RouteExecutor.replanHops` (a saved hop with a block now in its line) planned through `findOptimalPath` with `PATH_EXACT_NANOS`, so the floor graph's 5 warps, found in 1.6 ms, waited for an 842 ms exact proof that they were already the fewest (Slime #7 hop 1, 20 ticks from firing). `RoutePathPlanner.planFrom` now passes `EtherwarpPathfinder.HOLD_EXACT_NANOS` (negative: the exact search runs only when the graph has no plan, e.g. with Breaker picks gone). Saved pairs are still proved. The other late first hops in those logs are not planner holds: a lever-opened wall ("You hear the sound of something opening..." 1-3 ticks after the click) leaves the client's blocks in the saved line for ~20-25 more ticks, which is the server's door timing (the replan finds no way, the saved look goes the tick the line clears; proved on the wire by ptam-pathhop-replan, his 11-27 Supertall: the wall turns to barrier on the flip tick and to air exactly 24 ticks later, and hop 2's use went out in that same tick; Deathmite 24 ticks too); a warp 3 ticks after an AOTV lever click refused by Hypixel and resent after the refusal wait. Testkit 1123-arholds-graphfirst (fails on origin: "[Path] exact:" logged), 62-argrim-1123-holdreplan[-same-use|-same-swap].
- **Every route edit and every route draw must read the same route** (newtrap-pathnodes-1123, killer560 2026-11-23: "I am adding path nodes in new trap but they arent shoing up yet chat recognizes it"): with Auto Trap on, `RouteStore.forRoom` (draw, arm, play, delete) answered with the BUNDLED trap route while `/ar add` (`forRoomOrCreate`) wrote his own route, so each node was saved to the file and never drawn ("Added node not fired: the route changed before the chat closed" in the log is the tell), and his deletes changed only the in-memory bundled copy. Now Auto Trap offers its bundled route only for a room with no own route (`AutoTrap.overlayFor`; captures still win), and a first add in a room showing the bundled route seeds his own route with a copy of it. Testkit 1123-sim-trap-addnodes.
- **A held warp must never hold his keys or eat his click** (arstuck-1125, killer560 2026-11-25: "my auto routes continuously get stuck ... freezing and it wont let me move"): a warp held with no limit (no look lands on its block after both replans found no way, a block in its line, a missing landing block, a pick, or no landing a round trip after the use = `warpClickReleases()`) kept the node `acting`, so `onInputTick` overrode every fresh movement key ("overridden for its action", 26 s on his Pressure Plates #24), re-selected the AOTV whenever he changed slot, and the AIM step's "your attack goes out this tick" hand-back gave his left click to vanilla as a Dungeon Breaker dig because only a missing block or a pick were exempt (15 "Left click to send it anyway" notes, 0 releases). Now a fresh key during such a hold stops the route ("you moved"), and during an aim or line hold his click is taken first and sends the warp as it is. Testkit 1125-arstuck-hold, 62-argrim-1125-heldclick.
- **A path pair on one block is not a dead end** (la-warpmiss-1126, his Pressure Plates #26 -> #28, 2026-11-25 15:36:52): the planner plans a pair from its first node, so two path nodes on one block answer `RoutePathPlanner.SAME_BLOCK` and the route stopped even though his own warp during the BOOM stacked before it had put him 8 blocks off. `RouteExecutor.sameBlockPair` finishes it when he stands on it and otherwise flies `planFrom` from his feet (counted in `hopReplans`, not saved). Testkit 1126-ar-sameblock-pair.
- **A boom that changed nothing while its cracked wall still stands is not "nothing left to blow"** (sarcophagus-boom-nochange-1126, his Sarcophagus 2026-11-26 15:57:09): #2 BOOM went 5 ticks after #1 (which blew 37 blocks), watched 343 blocks, saw none change, read "nothing left to blow" and moved on; the cracked brick at -153, 69, -128 (within 3 of its dig) stood, #4 ETHERWARP waited 7 s for it until he left clicked, and after a restart the same #2 blew it. Whether Hypixel drops a Superboom 5 ticks after another is NOT in the log. `RouteExecutor.tickBoom` CONFIRM now asks `crackedStandsInBlast` (cracked or infested cracked stone brick still standing in the watched cube): if so it sends again (back to PREP, so the slot is checked) once `BOOM_RETRY_GAP_TICKS` (16, the smallest gap between two sends that both blew in that log) have passed since the last send, at most `BOOM_MAX_RETRIES` (2, the landing-tick resend counts as one); with nothing cracked standing it completes as before. Testkit 96-ar-1126-boomdrop / -boomgone (the sim drops a boom within 12 ticks of the last: dev hook `SimItems.testBoomGap`) and 62-argrim-1126-boomretry(-same-use/-attack/-swap) (Hx `dungeon.boomGap`).
  The resent boom is a dig, so it follows the dig rules: when his right click goes out in that tick (`ActionGate.hisUseGoesThisTick`) the AIM step waits a tick AND gives the body back to his view (`BODY.giveBack`), or his place carries the turned body (experimental GrimAC RotationPlace pre-flying, AirLiquidBreak on the dig after it) and a dig before his use_item is PacketOrderI. A same-tick test uses `Act.USE_CLICK` (the queued press the guard can see), never `USE`, and puts a mob into his view for ATTACK (zombies ~1.2 on all four sides; `^` is rotated by the pitch and missed the crosshair). The same hold covers his queued attack (dig before attack is PacketOrderI + MultiActionsF), and a resend rechecks `crackedStandsInBlast` when it finally goes: his own boom during the hold can have blown the wall, and a dig at air is AirLiquidBreak. Testkit 62-argrim-1126-boomretry[-same-use/-attack/-swap], 96-ar-1126-boomdrop/-boomgone.
- Bat/crypt "no kill in 1.5 s" (bat-crypt-reroute-1126, his 11-26 PM log): none of the ten was a missed aim ("There are blocks in the way!" comes with EVERY straight-down Hyperion cast, successful ones too). Causes: a crypt node had no run memory (it re-attacked its dead crypt after Autopilot off/on or a revisit; now `RouteRunMemory.met` like a bat node), secret bat deaths were watched only while a route ran (Auto Clear's kills were never remembered; `AwaitEvents` now records them in a dungeon with no route, `RouteRunMemory.batDied`), and a route's "await 2" on a bat node in a 1-bat room (Pirate) waited for a bat that does not exist (goal capped at `RoomEntry.secretCoords.bat`). A dying bat is judged once per run, so the "bat died N blocks away" lines after a warp were the same counted bat seen again. Testkit 96-ar-1126-cryptmem, -batdead, -batgoal.
- Autopilot revisits (same log): Deathmite, Staircase and Melon were run again because the route ended one secret short while that secret was still being taken (`leaveWaitRoom`) and the endgame's `goBackForMissed` of the same tick picked that room; it now skips the room under the last-node wait. Testkit 1126-sim-ap-noback-taking.
- **A dig stamp is only good in the world that made it** (painting-breaker-nodig-1127, his Painting, live Hypixel 11-27 10:59-11:00): RouteExecutor's `lastDugAt` (block -> game tick of its last dig, "dug within 4 ticks, still on its way") kept a 10:44 dig of the same Painting blocks from an earlier dungeon whose clock had run further (each dungeon's clock restarts near 0), so `now - t` was negative and read as "just dug": the breaker node logged 6 blocks standing in reach, dropped them all silently, said "nothing in range to break", and the stacked etherwarp held on the closed line until this world's clock passed the old stamp (40 s later it dug all 6). `dugRecently` now ignores a stamp from the future, and a block that really was just dug (the linger's) is waited for in CONFIRM (re-dug there) instead of finishing the node with it standing. Testkit 62-argrim-1127-staledig*.
- **A breaker node's dig yields a tick to his click** (painting-breaker-nodig-1127): a dig START before his use_item or attack in one server tick is experimental GrimAC PacketOrderI (`digging=true`); the node's DO step, its re-dig and its linger now wait a tick while `ActionGate.hisUseGoesThisTick` or his queued attack click says his click goes out after us, as Breaker Aura does. 62-argrim-1126-spendsame-attack drew it once his first attack landed in the dig's tick (a timing race; origin passed it only when the attack started a tick later).

- Trap walk re-plans starve on a slow PC (trap-routes-oldtrap-1127, 11-27): Old Trap's bundled saved walks are 5-tick stubs that end 4.3 blocks short of the node, so every run re-plans, and `Ap3TrapWalk` gave each re-plan a fixed 300 ms clock. On a loaded second PC the search often finished 0-1 ticks ("INCOMPLETE - time budget"), the walk stalled at the same spot until the 400-tick AP3 timeout or a 0.8-off align refusal, on a different rotation each run (1121-sim-trap-routes Old Trap r270 / r90 on origin). Fix: each incomplete or empty re-plan in a row doubles the next one's budget (300, 600, 1200, capped by the AP3 route budget); a complete re-plan resets it. The case was green 3 of 3 afterwards on the second PC; the bundled route data was not touched.
- Nodes in the Entrance for a second at a new run (entrance-flash-1127, 11-27): between the world change and "Dungeon entered" the live map still holds the LAST run's grid (a held run keeps it for a rejoin) while `DungeonState.isInDungeon()` is false, and the new spawn sits in one of those cells, so `RouteCoords.Frame.current()` gave that old room and the renderer drew its nodes (his log: `[AutoRoutes] Reset (world change)` 01:30:34, `Arming: not in a dungeon clear`, `[LiveMap] Dungeon entered - grid reset` 01:30:35). The tick never armed anything (`inClear` false) but the render path asked the map alone. `Frame.current()` now returns null outside a dungeon, so every reader (render, HUD, recorder, planner) waits for the new dungeon's own room. Testkit 1127-sim-entranceflash.
- **A floor graph "no way" from a nook is not a proof** (imap-nopath-1127, his Pirate mast top at y 84, 2026-11-27 1:39 AM): the 32 landings his first warp reaches there join nothing else of the 2x2-bucket graph, so the warm graph "proved" no way and every press OUT of the room failed in 3-15 ms (the room click refused at once, the start-node press fell to room by room, whose first leg failed too); `finePlan` only ran for his own or an open neighboring room. `EtherwarpPathfinder.escapePlan` now takes the graph's reach from his landings (`WarpGraph.lastStartReach`), searches every landing of his room onto the nearest graph node outside it (2x `FINE_NANOS`), and flies the graph from there. Testkit 1127-sim-imap-nook rebuilds his floor around Pirate (fails on origin with his exact log lines, start 32/30 landings).
- A trap-room walk whose re-plans ran out of time on a loaded PC can end 0.9 off its node with a block between; the align finish steers a straight line and knows no blocks, so it sat pressed on the face ("0.8000 blocks off after 101 ticks", horizontalCollision true) and the route stopped (acflakes-1126, Old Trap r90, 2 of 4 under testkit TESTKIT_CPU_BURN on origin). Ap3TrapWalk now plans the walk again from there when the align has not come 0.01 closer in 10 ticks while a block holds him (twice at most).
- Auto Routes' etherwarp chain is ALWAYS on (routes-chain-always-1127pm, killer560 2026-11-27: "the etherwarp shoudnt rely on zero ping it should always be 1 tick"). `RouteExecutor.zeroPingChainNow` no longer asks Zero Ping Etherwarp (`AutoRoutesConfig.isZeroPingChain` is gone; the switch only draws the view ahead), and it also chains the saved hops INSIDE a PATH pair: his real routes are PATH pairs (one run: 70 later-hop uses, 31 first-hop uses, 20 etherwarp-node uses), so ungating the node chain alone changed almost nothing. A warp is taken as landed on its predicted landing a tick after its use and the next is aimed from `feet()`; the character is never moved, the server's position packets are matched against the in-flight queue (oldest exact match first). Anything read from where he stands while hops are in flight must use `feet(player)`, never `player.position()` (replanHops, newBlockInLine and pickStillStanding did and would have re-planned every chained hop). A correction or a hop that never lands mid-pair: reported, `chainHoldUntil` holds one round trip so the stale landings drain, then the pair is flown on from `nearestHopOrigin`; never a stop. Still waiting for a landing: a pair's LAST hop (the arrival node and the next node read his real position). After an unpaired block click the chain goes on too (arwarp20-1202; before, it waited for every landing: 97 of his 99 slow hop gaps on 12-02, 206 ticks): `RightClick` judges each hop's second half from the PREDICTED feet (`sendFrom`, `flightFeet`), so a hop waits only when the look the server last heard meets a block within 4.5 from there, and no block half is ever sent toward a block he has not landed by. Measured on the wire at 150 ms (62-argrim-1127-chainalways-*): gaps 1,1,1,1,1,4,1,1,1,1,1 over two six-hop pairs, where origin waits a round trip on each; clean on default and experimental GrimAC with his use, swap, teleport accept, attack and inventory click in the chain's ticks. An opened inventory drops sneak, so no etherwarp can share that tick.
- **A route's secret await does not sit out Secret Aura's Click Cooldown in range** (ar-confirm-1129, his 16 Auto Clear runs of 2026-11-29: 1,812 nodes, steps waited a mean 4.3 ticks; by kind PATH 947 nodes / 5,659 ticks, ETHERWARP 306 / 1,712, DUNGEON_BREAKER 203 / 1,030, BOOM 158 / 819, CRYPT 93 / 592, BAT 66 / 501). Almost every one of those ticks is a server answer and stays: the warp's teleport (2 ticks in 949 of 1,308), the 3-tick click gap, the blocks gone after a break or a boom, the kill of a crypt or bat. The one fixed count was Secret Aura's first-click wait: a block must be in range for Click Cooldown (his 100 ms = 2 ticks) before the first click, so 330 of 436 await clicks went 3-4 ticks after the landing. While a node of a running obvious-mode route stands on a secret await (`RouteExecutor.awaitsSecretClick`) the aura skips that wait; the cooldown BETWEEN two clicks, the body turn and the click gap stay, and legit mode keeps it. Also: a secret bat killed with no route running (Auto Clear's Implosion on the way in) is now remembered as a got secret (`AwaitEvents.tick`), or an "await 2" on lever + bat stood at 1/2 until the nothing-in-reach let-go (his Water, 51 ticks, twice). NOT the same thing: a start node whose chest is outside the client's world border (Dino Site, Melon, Skull: the aura holds 0.8-1.2 s until the border lifts; vanilla refuses that click and we do not send it), and a BAT node whose attack time runs out with no kill (Spider, 30 ticks). Testkit 62-argrim-1129-await-click (+ same-tick rows), 96-ar-await's "killed before the route" row.

- **Route use vs his attack (ar-useitem-attack-order-1129).** A use_item (USE_ITEM/hand-click node, bat or crypt sceptre) sent in the tick his attack click is queued drew experimental PacketOrderI (his attack runs after us in handleKeybinds). `RouteExecutor.useYieldsToHisAttack` sends nothing that tick, the use goes next tick (max WALK_ALIGN_YIELD_MAX). Testkit 62-argrim-1129-usenode, -usenode-same-attack, -handnode-same-attack (fail on origin on experimental). In ONE 62-argrim session the batpresent cases flag BadPacketsJ after earlier cases (also on origin); alone they pass.

- **An await's item secret counts only while it can still be picked up from the stand** (ap-item-await-1130, his 11-29 Autopilot runs). Archway #9's item lay 2-3 blocks below the stand, out of vanilla pickup reach (body box inflated 1, 0.5, 1), and the old "no item within 6.0" rule held the await 52 and 133 ticks for his left click; an await never moves him, so an item lying still out of reach never comes. Quartz Knight #14's item was not on the client at all for 40 ticks: the one the go-back took has entity id 224795, issued about 15:18:06 (bat ids 224649 at 15:17:47, 224820 at 15:18:08), so Hypixel spawned it only on the second visit; an entity id dates when the server made the entity. RouteExecutor.itemLetGo: a room-database item spot by the stand lying out of reach lets go at once, one within 3 blocks that never appeared after AutoSecretFeature.ITEM_APPEAR_TICKS (15). Fetching the out-of-reach item mid-await (a trip out and back onto the stand) was judged not small or safe; the go-back takes it. Testkit 1130-ar-item-below, 1130-ar-item-absent.
- **A secret bat Hypixel removes alive is the kill, and a counted bat that is gone needs no bat node** (batnode-nobat-1129, his run 5 at 22:29: Diagonal #3 and Pipes #23 held 1.5 s each and were "given up" although the server had counted both secrets). The logger's BatRec lines showed the secret bat (100 health) removed with its health still 100, one tick after a sceptre use and no death state (action bar Diagonal 1 -> 2/4 the same second); `AwaitEvents` only counted `isDeadOrDying`. `tickVanished` now counts a secret bat near him last tick and gone now, within 4 ticks of a use of his that was not an etherwarp item and with no jump of his own (a warp untracks every bat). A BAT node whose room bat was already counted this run (`RouteRunMemory.batsGotNear`) and has none alive within range skips like a dead one. Testkit 96-ar-1129-batvanish, -batgone.
- **Trap walks: a saved walk that pins him is dropped and planned again that tick; never adopt a re-plan made from where he no longer is** (trap-runs-1130, his New Trap of 11-30 07:13: #7 to #8 took 89 ticks against its saved 23). The saved walk pinned him on the stairs; two re-plans asked mid-coast arrived 9-13 ticks later and were played from step 0 (3 blocks of overshoot each way), so `Ap3TrapWalk.movedSince` asks again. A pre-check that simulated the saved walk from the begin() snapshot was tried and removed: the snapshot keeps one surface per column, so it rejected the good New Trap #1 to #2 walk that climbs 6 blocks (ended 5.98 off, 1122-sim-trapstart). Pin rule: PIN_TICKS (3) ticks of horizontal collision with keys pushing and under 0.02 moved drop the plan and plan from the current state at once.
- **A start warp that lands short inside a trap room is walked, not stopped** (trap-runs-1130, his Old Trap of 11-30 07:11:58: the start etherwarp landed 3.6 short inside the room, no warp works there, Autopilot's trip failed and Auto Secret stopped). Auto Secret's decide now walks onto the trap route's start node (within 12 flat, 1.5 up or down) through `RouteExecutor.startByWalk` (testkit 1130-sim-trap-startwalk).
- **Trap pairs walk from a bundled per-speed table, and New Trap's pit exit runs out the door** (trap-preplan-1130, killer560 2026-11-30: "pre-plan them for speeds from 100 to 700 at each increments"): `autotrap/TrapPrePlans` reads `assets/killer560smod/autotrap/preplans.bin` (KTP1: deflate, varint, one flag byte per step and a float only when the yaw changes, identical plans stored once) off the client thread on the first trap tick, and `RouteExecutor.tickPath` plays the walk for `TrapPrePlans.speedOf(player)` (attribute without the sprint modifier, x1000) with no search (a played walk pinned on a block is re-planned from there, trap-runs-1130). A pair whose second node is past the room's edge (`TrapPrePlans.isWayOut`) is a pass-through: `Ap3TrapWalk.begin(..., passThrough)` needs no floor under the gate, keeps full speed across it and never aligns, and Auto Trap ends the route as he leaves. A trap has ONE door, in the room's own NORTH wall (rel z -1) in both traps: Old Trap's route starts by it, New Trap's starts at the far south end (reached by the start-node warp) and its way out is rel (15.5, 69, -4) past that north door (autotrap-exit-1215). From 12-11 to 12-15 the bundled #8 was rel (15.5, 69, 35) "past the south door": the testkit's trap floor carved the door on the start node's side, so the sim had a south door Hypixel never has, and on Hypixel the walk ran back along the y69 walkway through live crushers toward the start node. A sim floor's door side must come from Hypixel evidence (his logger sessions), never from the route. A pit exit from y65 cannot be searched in one go: the snapshot keeps one surface per column judged against the nearest anchor (start or goal), so the y69 walkway over the y64 pit read as pit floor near the start and the search ran at a wall; the generator and the live walk (any first plan or re-plan from below the crossing, e.g. after a pin in the pit) search it in two legs through the stair top (`TrapPrePlans.via`, `Ap3TrapWalk.planVia`), each with its own snapshot, the live re-plan playing on with the bundled walk past the crossing when that walk, replayed through the real blocks, still reaches it (whatever pinned him usually stops it: then the leg on from the crossing tries the quick re-plan search first, 0.9 s against 7.5 s for the full one on a loaded PC, same 34 ticks; 1130-sim-trap-pitrepin puts a post on the pit stairs), and sets `Options.wallCost` (0 elsewhere) so a walk clear of the walls wins (New #1->#2 went from 483 of 601 wall-touching to 0 at the same ticks). Regenerate with `tools/trap-preplans/regen.sh` (testkit 1130-sim-trap-preplan-gen, dev tool `ap3/Ap3TrapPrePlanGen`) after any change to a trap route's PATH nodes, the captures or the walk physics; 1130-sim-trap-preplan proves no search runs.
# Auto Routes lessons

Auto Routes' runtime: node timing, warp aims, refused warps and awaits. Part of the automation lessons:
[LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md) (GrimAC, right-click pairing, ticks); Interactive Map trips, Auto Secret
and Auto Clear are in [LESSONS-AUTOCLEAR.md](LESSONS-AUTOCLEAR.md). Problem, then fix; verified only.

## Timing: chain timing, settles, completion

- **Auto Routes chain timing (testkit 62-argrim-chain / 96-ar-chain).** An etherwarp chain ran at 4 ticks per warp on the
  dedicated server (5 in the sim): landing seen, interact-delay settle, a tick for the walk step to re-fire. After a
  server-confirmed landing an etherwarp/path node that fires next goes on that same tick: 1.00 tick per warp (Grim clean),
  2.00 in the sim, whose integrated server answers a tick later. Only warp-into-warp skipped the settle: a breaker stacked
  on the landing tile and fired on the landing tick sent its digs and the dedicated server broke nothing (62-argrim-play,
  not traced). A warp fired on the landing tick stands 0.05 above the floor its look was recorded from, which put a
  16-block shallow warp one block long (96-ar-rotate), so a node fired off its own height re-aims from the eye with
  `TeleportUtils.getEtherwarpDirection`, as path hops do.
- **The Interact Delay was a fixed wait on every node transition but warp-into-warp** (494 times, 988 ticks, in his
  2026-10-19 logs). Obvious mode now has none: the next node goes the same tick when nothing acting on the world left this
  tick (`RouteExecutor.quietThisTick`, fed by `RightClickSendMixin`), else the next. What it guarded is checked against the
  server instead: the breaker digs again whatever still stands a round trip on and never moves on past a standing block,
  and a boom sent within 2 ticks of a landing that changed nothing goes once more. 96-ar-1019-nosettle: landing to breaker
  dig 3 -> 0 ticks, breaker to boom 5 -> 2, boom to warp 5 -> 2. Legit mode keeps the delay.
- **62-argrim-chain's 20/s pace is the server's answer time.** The same jar read 1.00 and 1.18-1.55 ticks per warp an hour
  apart on a busy machine, base fcba4045 included, and every slow warp still went on its landing's tick; there was no
  regressing commit. The case judges 20/s against the round trip it measures (testkit fullclear-1016).
- A route completes the tick its last node finishes (`RouteExecutor.finishAction`), not after the interact delay and a
  walk-step tick (that delay is a wait before a NEXT node). A one-node route therefore starts and completes inside
  `RouteExecutor.start()`/`complete()` before any executor tick runs, so nothing ever sees it running: anything that wants
  a route's progress (the Auto Routes Progress HUD, `RouteRunMemory.noteProgress`) must be told at start and at completion
  as well as each tick (102-sim-autosecret), and Auto Secret watches `RouteExecutor.completions()` /
  `lastCompletedRoom()`, not `isRunning()`. The planners' queue for that HUD is `autoroutes/RunPlan`, published by each
  planner at its own pick, never recomputed by the HUD.
- **A jump takes him out of every node's ring** (0.1 high by default), and standing in no node clears the latch,
  `justFinished` and `stoppedByUser`, so a finished JUMP node armed again the moment he landed back on it ("falls right back
  onto the node", killer560 2026-10-14). A finished jump node holds its tile for 3 s of real time
  (`RouteExecutor.jumpCooldownLeft`, gate line "jump cooldown N.Ns left"), then the latch rules apply; testkit
  96-ar-1014-jumpcd / 62-argrim-1014-jumpcd measure 3.04-3.10 s between fires, and a jump -> etherwarp route goes on at once.

- **A path arrival on a stack tile must fire before the nodes that move him** (pre1026-ar, 2026-10-26). It was ranked as an
  etherwarp, so on his Bridges route the stack "#3 ETHERWARP, #16 PATH" warped him away first and the arrival then ran 7 blocks
  off its tile; since 60920921 that stops the route ("not at path #16"): 96-ar-1017-bridges failed on the batch jar
  (batch1026-c-ar-1, unreported) and on bad234a8. `Route.fireRank` puts an arrival (second PATH of a pair) after every
  standing-still node and before etherwarp, path, jump and walk; every other node keeps its place.
- **A trap-room walk must stop ON the next node's point, not on its ring** (newtrap-route7, New Trap's bundled route
  stalled at #7 in the sim on every rotation): the held WALK fired the next node at the first touch of its 1x1 ring, up to
  0.8 short of the point, so breaker #6 broke the blocks over a 1x1 hole he was not standing over and the drop never came.
  `RouteExecutor.walkAlignOnto` now aligns onto the point with `Ap3TrapWalk.beginAlign` (discrete keys, body turn) before a
  non-WALK node fires, unless he already rests with his whole box in the ring; a refused align fires it anyway. Testkit
  1121-sim-trap-routes (blocks broken at #6, a drop of 10+, last node reached) and 62-argrim-1122-trapwalkalign(-same-*).
  The align gives the body back and holds no key on a tick his attack is queued; an attack queued EVERY tick held it for
  good (trapawait-1122): vanilla queues a mouse click only on the press, but `KeyboardHandler` calls `KeyMapping.click`
  on every key REPEAT too, so a keyboard-bound attack held down (or a 20 CPS clicker) is queued each tick. After 40
  given-back ticks the node now fires from where he stands (62-argrim-1123-trapwalkalign-attack-every-tick).
- **An await in a bundled trap route waits for HIS secret; the sim case must take one** (trapawait-1122): New Trap's #6
  awaits 1 secret (his route, 4a639361c). In the sim nobody takes it, so 1121-sim-trap-routes on the old case sat at #6 on
  every rotation: the await was right, the case was wrong. The case now checks #6 holds 80 ticks, then counts a lever click
  through `AwaitEvents.onLocalBlockClick` and the route digs within 3 ticks. Separately, node #3's ender pearl lands up to
  ~0.6 off (vanilla's server-side throw spread; same look and spot every run) and about 1 rotation in 9 drops him into the pit
  beside #4 (y -25), where the walk to #6 hits a wall and the route idles: not the await.
- **"Waiting for his walk" must not count while the route itself is still moving him** (acrev-trap-1122, his New Trap run
  2026-11-22 09:15): Dungeons Autopilot's walk-wait guard (10 still ticks on `RouteExecutor.awaitingWalk`) gave the route up
  10 t into #3's pearl flight, and in a trap room that stop is final. `awaitingWalk` is now false while a pearl the route
  threw has not teleported him (any position packet ends it, at most 100 t), a held walk or a trap align runs.
- **A saved trap walk is never replaced by a fresh plan** (same run): the first fresh plan from 0.62 off the start overwrote
  the bundled walk (his own), and every later start from the real spot then missed the 0.5 reuse window and planned 4.1 s
  standing still. A fresh plan is saved only for a pair with no valid saved walk. Testkit 1122-sim-trapstart.
- **A trap walk is planned AHEAD, never on the node** (ar-trapplan-eaten-1126, his New Trap 2026-11-26 01:02: #7 -> #8 had no
  saved walk and AP3's full first search, scaled to 4-4.4 s by the 16-block span, stood him on #7 for 50-61 ticks; he moved
  and the route stopped, three times). Two causes: his own New Trap route wins over the bundled one and its #7 -> #8 pair had
  never been walked (the bundled route has WALK nodes there, and bundled Old Trap #4 -> #5 has no saved walk either), and a
  saved walk that does not fit where he starts (0.88 off at speed 0.31) fell to the same full search although its answer is
  never kept. Fix: `RouteExecutor.prePlanTrapWalks` (every Auto Routes tick, returns at once outside a trap room) runs
  `Ap3TrapWalk.prePlan` for each PATH pair with no saved walk - the full search from the first node at rest, on one
  low-priority thread, the world read on the client thread - and saves it as a first plan; a start within 4 blocks of a
  saved at-rest walk's start that does not fit it aligns onto that start (camera-method align, ~10 ticks) and plays it. A
  quick 300 ms search is no answer: it finds 1-2 ticks of a 20-block walk, and driving those left him stuck (0-tick
  re-plans, "no progress"); waiting for it to complete stood him 5.7 s. Testkit
  62-argrim-1126-trapplan(-same-use/-swap).
- **A path hop held on a breaker block is bounded** (Spider run 7, 78 t until his click on a block its breaker skipped):
  after 10 t the rest of the pair is planned round the standing block (`RoutePathPlanner.planFrom` with `standingSolid`),
  and after 30 t the warp goes as his click would send it; a block that goes sooner still warps on that tick. Testkit 637.

## Aiming a node

- **One etherwarp pass-through list: `TeleportUtils.flagsOf` (PASSABLE / BLOCKS_FEET)** (etherwarp-vines-1125). The
  Etherwarp Overlay and AutoPuzzleUtil kept their own copies; the overlay's lacked BigDripleafStemBlock and CandleBlock, so
  the box stopped at Galatea's hanging mangrove "vines" (big_dripleaf_stem, placed by the server with each regrown tree)
  while the server warped past them (4 of his logged AOTV warps, 11-24). Both now read the table; the overlay alone also
  treats a vine as blocking the feet. A new pass-through block goes in `TeleportUtils.buildFlags` only (testkit
  1125-ew-dripleaf-stem).

- **An etherwarp node's recorded look is right from the node's own spot and nowhere else** (his Museum #10 armed 0.6 off
  center and 0.27 up mid-jump, fired the recorded look, landed a block wide of #11). The ring is up to 0.8 wide either
  side, and only a height difference used to trigger the re-aim. `RouteExecutor.reaimIfMoved` re-aims at the recorded
  landing block from wherever he is, by any axis, at set-up AND on the tick the use goes out (sent at the start of a tick,
  so the server has exactly the client's position). Where no ray from his spot reaches the block (a pillar hides it from
  one corner of #10's ring), `stepOntoWarpSpot` walks him back toward the node with sneak-held discrete keys until one
  does, or onto the spot, then fires. Testkit 96-ar-398-offnode (old jar lands at his exact (-79.5, -105.5)). The aim must
  also HOLD, not just land: see "A run-time etherwarp aim must HOLD" in [LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md).
- **In obvious mode `Minecraft.pick` uses the HELD camera, not the body.** `Ap3ViewYawMixin` makes `getViewYRot/XRot`
  return `ViewFreeze`'s view, and the crosshair pick reads those, so a vanilla key press while the body is turned acts on the
  block the CAMERA looks at. The crypt node holds the real use key (vanilla `handleKeybinds`: held + `rightClickDelay == 0` ->
  `startUseItem`, every 4 ticks, javap 26.1.2 and 26.2) and `autoroutes/mixin/HeldUsePickMixin` re-picks along the body at
  the end of `pick` while it holds. Vanilla's held use with a sword on a floor sends `use_item_on`, `use_item`,
  `use_item_on` (both hands), which 62-argrim-crypt compares against a harness-held key.
- **A held key does nothing under a screen.** `Minecraft.tick` runs `handleKeybinds` only while `overlay == null && screen
  == null` (javap 26.1.2 and 26.2), so the crypt node's held use key sent no use with the Interactive Map open (Run While
  Map Open) and timed out (96-ar-405-crypt-mapopen: 0 uses / 101 ticks against 3 uses / 9 ticks). `HeldUsePickMixin` runs
  vanilla's held-use step itself after the tick's `pick` while `RouteExecutor.heldUseUnderScreen` (key down,
  `rightClickDelay == 0`, not using; the delay counts down whatever the screen). Every other node sends its packets
  directly or through the input mixin, which run under screens.
- **A use-on-block packet carries no rotation** - the server uses whatever the last movement packet reported, and vanilla
  sends a tick's held use BEFORE that tick's movement packet. A crypt node turning straight down and holding use the same
  tick sent its first use at the look he armed with (30.0, or 89.85-89.96 in legit; testkit 96-ar-653). It now holds use
  only after two ticks reading pitch 90.0. RouteRotation's ease also never reached its target exactly (a decaying arc
  tail kept it thousandths off), so its last 0.01 degree now lands exactly and the arc stops there (hype-down).
- **The sim's ability hook ended vanilla's right click after its block half** (96-ar-chain after 96-ar-awaitskip: every
  corner warp waited a tick, `[0, 0, 1, ...]`). `SimAbilities.onClientUse` answers a block click with an ability item
  SUCCESS (no prediction for a reskinned block item), and `Minecraft.startUseItem` stops at a Success; on Hypixel the same
  click PASSes (stone with a sword or shovel) and the use half follows in the tick, pairing it. So `util/RightClick` held a
  crypt node's Hyperion floor click unpaired for good. `roomsim/mixin/SimUseHalfMixin` turns that Success into PASS inside
  `startUseItem` only, so vanilla sends the use half; the sim's server pairs it. 96-ar-awaitskip asserts nothing is left
  unpaired.
- **A sceptre crypt node's reach check must not stop at its own bat.** `WeaponReach.batImpact` ends at the first living
  entity on the line, and the node's sceptre bat in flight is one, so the mob it had just shot read "out of reach" for a
  tick and the node turned to the next mob between a mob's two uses (96-ar-1015-cryptaim "2 mobs": 14, 13, 14).
  `cryptMobOwed` traces blocks only (crypt-aim-2-1016): A, A, B, B, C, C. Crypt mobs are told by Hypixel's whole name tag
  (`autoroutes/CryptMobs.TAG`, "Crypt Undead" or "Prince" with its health), never by "appeared near me", since entering a
  room brings every mob into tracking range at once.
- **A boom node stores only a look, and the look was cast from the live eye.** With the previous warp's sneak still held
  (0.35 lower) a shallow look met the floor a block short of the block it was recorded on, and Hypixel blows only what is
  within 3 of the dug block: his Museum #11 (27 degrees down) dug -167, 68, -163 and changed nothing; fired standing it dug
  -166 and blew 30. `RouteExecutor.planBoom` casts the look from the node's standing eye once (`/ar add` is typed
  standing) and every send aims at that block from wherever the eye is. Testkit 96-ar-1020-boomsneak and
  62-argrim-1020-boomsneak (main blows nothing, fixed blows both, GrimAC clean). A boom that blew this run is remembered
  (`RouteRunMemory.boomed`, keyed with its look: a stack's booms share a tile) and a re-run of its stack completes it at
  once (main re-sent it and waited 13 ticks per re-run of a two-boom stack).
- A Superboom does not break the block it lands on: it blows the crypt or wall NEAR it. The boom node watched only the hit
  block and its six neighbors, so a boom that opened a crypt a block over read as "superboom didn't break anything" and
  stopped the route (his Museum stack, 2026-10-06). It watches a radius-3 cube, and a boom that changes nothing within a
  round trip completes (nothing left to blow) instead of stopping; 96-ar-museum plays his exact route.
- **A breaker node fired with the sneak still at the server measures from the 1.27 eye.** His Wizard #1 (start node, right
  after the map's sneaking warp) left its third block at 4.71; the stacked #2 etherwarp put the sneak back, the block never
  came in reach and #2's landing stayed shut. A non-sneaking breaker node waits (one tick in the sim) while a block is in
  reach only from the standing eye (`RouteExecutor.breakerStandTicks`; testkit 62-argrim-1020-breakerstand).
- **`/ar edit db` measured reach from the NODE, not from him** (killer560, 2026-10-09: "it says they are too far for my
  breaker"). Picks are measured eye-to-box at 4.5 (a plain dig - the wiki gives the Dungeon Breaker no range), and a pick
  far from the node is only noted in chat, since playback digs from wherever the route has him (96-ar-658-dbreach).
- **A rule that fires on "blocks standing" cannot tell a regrow from an edit.** The breaker re-fire (2026-10-12) breaks a
  latched breaker node's standing blocks while he stands on it; `/ar edit db` picks add standing blocks to exactly that
  node, so the tick edit mode closed it broke both picks (96-ar-add: 2 digs). The picks themselves never sent a packet.
  Closing edit mode now puts the room's breaker nodes in the re-fire's `refired` set.

## Refused and dropped warps

- **No planner may stop inside a trap room on the way in** (newtrap-1121, his 26.3 log 2026-11-21 23:00:37, 23:00:59,
  23:02:06): every bad New Trap entry was the start-node warp falling back to `EtherwarpPathfinder.legacyDungeonPath`
  ("the floor graph only lands near ... - room by room: N warp(s)"). Its door leg counted ANY landing inside the next room
  as done, so a hop landed inside New Trap and the next had to go from there: "You cannot use abilities in this room!",
  "not warping from inside New Trap", the trip stopped. The floor graph and the exact search already refused dead-end
  rooms (`deadEnds`: trap, Teleport Maze, Boulder); the room-by-room planner now does too (only the trip's last landing
  may lie in one). Any new planner leg must take `deadEnds`. Testkit 1121-sim-trap-routes calls the legacy planner from
  five spots next to each trap, all four rotations, and fails on a firing spot inside the trap.
  Two more leaks (newtrap-1121-fix): `EtherSearch` let a leg's GOAL BLOCK skip `landingOk` and the blacklist even when the
  leg's own `isGoal` refused it (the door leg's door-minus-one block can lie in the trap); the exemption now holds only
  when `isGoal` takes the goal. And `deadEnds` tested the block's corner, so the doorway block (the map's room edge splits
  it) passed while the server counts it as the trap (its edge lies half a block past the map's, like AutoTrap's
  LEAVE_MARGIN): the sim refused the warp from (-120.5,-40,-136.5). `deadEnds` now probes the block's center and half a
  block either way on each axis. Reading a path: every `EtherwarpPathfinder.Node` is a FIRING spot (the block he stands on
  and the aim used from it); `smooth` leaves the final landing out, so the last landing is the last node's warp cast
  (`TeleportUtils.getEtherPos`), never the last node's `pos`.

- **Hypixel acks block clicks but not a bare item use** (Mod Only Test log 2026-10-19): the refused-warp retry gated on
  `ChestWindows.acked(warpUseSeq)` fired only when one of HIS later block clicks brought an ack in, and never in six Slime
  #9 refusals, each of which sat the 60-tick timeout and re-fired #5's whole stack from the same spot. The retry now also
  counts a use as handled after `NO_ACK_ROUND_TRIPS`; an unlanded warp from an unmoved spot holds its node
  (`refireHoldAt`) until he left-clicks or moves; and a resend re-selects the etherwarp item (two resends went out with
  BAT_WAND / ITEM_SPIRIT_BOW after he changed slots while it waited).
- **A warp the server will take as an unpaired click's second half is sent again, not waited out** (fullclear-1016; his
  Cathedral #15 and Crypt #5, every time a chest opened with the AOTV by the hop's spot). The 1.8 server's ray (1.54 eye)
  met oak leaves the client's 1.27 look never reaches, `RightClick.reaimIfUnpairable` found no look with agreeing rays,
  and the use was dropped: Auto Routes sat out its 61-tick landing timeout until Route Stall stopped the route; the
  Interactive Map chained four more hops from the landing that never came. The dropped use clears the server's stored
  click whatever happens, so when `barePairedUses()` rose on a warp both executors send it again after
  `RightClick.eatenRetryTicks()` (1.5x the measured round trip + 2 ticks, at least 3; 300 ms before the first pong) with no
  landing, and ClearExecutor queues nothing behind it meanwhile. If the judgment was wrong the landing arrives inside that
  and nothing is resent. Testkit 96-ar-1016-eaten (main: timed out; fixed: resent 4 ticks after, landed).
- **An unpaired click outlives the warp after it and eats a later one** (his Bridges, 2026-10-17: "after the second dungeon
  breaker I cannot get it to make that etherwarp ... if it stalls out then it works"). Secret Aura flipped #1's lever with
  the AOTV in hand; #1's warp was a right click in the air, so the lever's verdict stayed stored through #2's breaker. The
  warp down the hole the breaker opened passes under the rim from the 1.27 eye while the 1.54 ray meets Stone Bricks at
  -83, -51, -118 2.8 out, and no other look onto the landing had agreeing rays: the use paired with the 10-tick-old lever
  click and was dropped, every run. The stall "worked" because the dropped use had paired the click.
  `RouteExecutor.spendStaleClickFirst` pairs the click with a bare Dungeon Breaker use at the heard look the tick before
  (`RightClick.spendStoredClick`: only when `unpairable` holds, i.e. the client's look reaches no block, so one bare use is
  what a vanilla right click sends) and the warp goes the next tick. Testkit 96-ar-1017-bridges (his route, exact),
  62-argrim-1017-breakerwarp.
- **A spend clears the click, whatever the eyes say** (autoroutes-stuck-1126, killer560 2026-11-26: "my auto routes keep
  getting stuck"): aa0f8f5ee (11-25) made `RightClick.onUse` clear `unpaired` only when EVERY server eye's ray meets a block.
  At a block corner the 1.54 ray met it and the 1.27 one missed, so after `spendStoredClick`'s breaker use the click still
  read unpaired, the next tick spent again, and so on: one breaker use and two hotbar swaps every tick, the warp never sent
  (his Banners #5 154 ticks, Mines #6 120, Cathedral #3 63, Purple Flags #12 84; 7 stalls in 40 minutes, ~1,100 loop ticks
  on 11-25). A spend now clears it: sending the same packet again cannot pair anything more, and a warp still eaten falls
  to the refused-warp retry. The spend's packet carries the WARP's look, not the heard one: `heard()` allows 0.05 degrees,
  and when his attack had left the heard look 0.01 off, the warp's turn the next tick made the spend's use BadPacketsJ
  (GrimAC compares a use's look with the next tick packet's). Testkit 1126-arstuck-spendloop, 62-argrim-1126-spendsame-*.
- **A warp the server refused is sent once more, not waited out** (fullclear-1016 run 019, his Doors #13 hop 3: the
  server's ray stopped at a jungle log - the shut way described under "His routes count a secret bat's APPEARANCE"; the
  retry is a guard, not Doors' fix). With no landing a round trip on and him not moved, `RouteExecutor.retryAim` aims at
  the same block with a look that holds within `EtherSearch.AIM_MARGIN`; a saved hop fired from its own spot is re-aimed
  first when its look only lands for its exact floats (`TeleportUtils.holdsOn`). Testkit 96-ar-1016-refused. Since
  2026-10-19: on Hypixel the first warp a tick after a Secret Aura lever or chest click went unanswered in 6 of 8 cases
  (cause NOT found: server ray met nothing, the same look landed on the resend), and the retry, gated on 3 round trips
  because Hypixel never acks a bare use, came 13-22 ticks later while every landing took 2-4. It now goes past
  `RouteExecutor.refusedRetryTicks()` (2x the slowest of the last 5 landings + 2, or `eatenRetryTicks`), up to twice per
  warp, and `retryAim` resends the same look when no other holds (it used to send nothing: Pedestal #3 waited for his left
  click). Each secret await logs "secret gap: ..." when the next node fires. Risk on Hypixel: a landing slower than the
  retry (plus measured server lag) would be followed by a second warp; ServerLag covers stalls, not a single late packet.
- **On Hypixel a use one client tick after a block click made with the SAME item gets no teleport about two times in
  three** (ar-1019, every AOTV warp with an unpaired AOTV click before it in his 2026-10-19 logs): 1 tick after, 45 of 69
  refused; 2 ticks, 1 of 7; 3+, 0 of ~250; after a Dungeon Breaker or Superboom click, 3 of 3 landed one tick on. Every
  K=1 case had a fresh sneak, but 19 of 19 fresh-sneak warps with no click landed, and the server ray met nothing in every
  refusal, so it is neither the sneak nor the 1.8 pairing; the cause is NOT known. The reference (`interactDelay = 2`) and the reference
  (`lastBlockC08 = 2`) both resume at N+2. `RouteExecutor.clickGapHolds` sends the warp two client tick ends after such a
  click (counted from `client_tick_end` packets, the server's own clock); the testkit's `HypixelClickThenUse` plays the
  rule (96-ar-1019-clickgap: main ignored the warp and retried, 7 ticks; fixed 3). `ar1019-refusals.py` in
  killer560s-mod-logs rebuilds the table from any log.
- **Auto Secret's held first warp is no foreign camera hold for Secret Aura** (lastsecret-cap-1125, testkit 147 Flags and
  Rails): the held warp's BodyAim keeps ViewFreeze held, so Secret Aura's TurnFirst waited out FOREIGN_WAIT (10 ticks)
  before turning to the room's last chest, and its click went on the 20-tick cap's own tick (chosen 1781, clicked 1792, cap
  1793). Its TURN now passes `ClearExecutor::heldAtStart` as ownHold. The click itself was never lost: it goes out before
  the warp on the same connection and the sim counts it a tick later.

## Awaits

- Awaits never read the "x/y Secrets" bar (since 2026-10-05): it is the ROOM's count, so a teammate's secret raised it,
  and levers never touch it. `autoroutes/AwaitEvents` counts only his own clicks/pickups/nearby bat spawns/mimic kill,
  from the previous node's finish. The sim still sends the bar (`roomsim/SimActionBar`) for the map.
- An await met by the chest CLICK lets the route warp before the chest's window arrives, which is right - Hypixel credits
  the chest on the click - but the late window then stopped the route ("a screen opened"). A container screen within 2 s
  of our own chest click is waited under (98b457be; 96-ar-play emulates the late window). In the sim the window arrives
  1-2 ticks after the click, so whether it lands before the use is the client/server tick phase, which drifts through a
  session; when it does, the action starts over under it ("window arrived after the await was met", logged) and acts a
  tick or two later. 96-ar-1015-reaim's control read 2 for 1 in session runs; it reruns a side the window landed in.
- **The start node's lookback.** Secret Aura and Auto Routes are released on the same tick after an Interactive Map warp,
  and the aura ticks first (CheatUtils registers before Auto Routes), so its click on the start node's secret came one
  tick before `AwaitEvents.begin` and #1's await sat at 0/1 (Museum, three runs of four, 2026-10-07). `begin` counts his
  own secret clicks and pickups from the last `START_LOOKBACK` (10) ticks (96-ar-398-startawait). But Secret Aura also
  takes the LAST room's secret as the map's warp leaves it, inside those 10 ticks, and that met Museum #1's await from 50
  blocks away (fullclear-1016 run 010), so a pre-start secret counts only within `RouteRunMemory.NEAR_NODE` of where he
  stands when the route starts (96-ar-1016-farstart).
- **`tickAwait` uses the same `step` field as the action**: an etherwarp node waiting on its await is in `Step.CONFIRM`
  before its PREP has set `warpLanding`. `checkCorrections` read that as the warp's confirm and measured a 1-block server
  move from a stale landing ("47.4 from its landing"), let the start node go, and the route stood still (his 1 in 5 "map
  warp put me off the node"). It now requires `awaitPhaseDone`, and `beginAction` clears the warp fields. What moved him
  that block in his sim is NOT found: 20 map warps with his mimic, slot, speed 600 and the map open never moved him
  (96-ar-405-startwarp), so the case injects the move.
- **On Hypixel the item he warps onto is taken in the same batch as the landing** (killer560, 2026-10-14: "it picks them
  up faster than it knows it grabs them"). The take packet is handled before the route's tick sees the landing, so it was
  counted in the previous node's window and wiped by `window()`; an integrated server picks up a server tick later, so the
  sim never showed it. A secret got while the previous node was acting, in its last `AwaitEvents.CARRY_TICKS` (10), within
  6 blocks and unclaimed, counts for the next node; the sim picks up on the teleport step
  (`SimSecretItems.pickupOnLanding`), and the testkit's `HypixelOrder` forces that order on any jar (96-ar-1015-landpickup).
- **Hypixel MAIN runs only the first etherwarp use of a client tick; ALPHA runs them all** (mwbreak-1205: his 12-05 7:02 PM wire, 3 or 10 `use_item` in one tick, one teleport; every earlier No Blink chain had been on alpha). An alpha result is not proof for main. A No Blink chain whose only answer was its first use sets `ZeroPingEtherwarp.oneUsePerTick` (until disconnect): `chainMax()` is 1 and the hop is not banned in TripCache. Blink mode chains (a move and tick end per warp) are unproven on main. Testkit 1205-sim-mw-oneuse-noblink (`WarpDrop.onePerTick`).
- **A secret got under a node with no await belongs to the next await, however many await-less nodes come between**
  (fullclear-1016 run 004, his Double Diamond #4 PATH / #5 breaker / #6 etherwarp, #7 awaiting the item the breaker opened:
  the Magnetic Talisman range picked it up while #4/#5 acted and #7 waited 20 s). `finishAction` keeps the carry a node
  began with when it has no await (`nodeCarry`). Testkit 96-ar-1016-carry.
- **A left click only skips while the node is ALREADY waiting** - one made while the warp onto it was in flight went to
  vanilla as a swing a tick before the await opened, and one while Kill Mimic held the hands was never read (that branch
  of `tick` returned before `tickAction`). Both are taken now: held `EARLY_SKIP_TICKS` (10) for the next await, and Kill
  Mimic is stopped by the skip (96-ar-1015-earlyskip, -mimicskip).
- **A lever is not one of a room's secrets.** Awaits count his lever flips (a route records one to wait on), but Auto
  Secret's room count reused that memory ("Museum: every secret counted (5/5: map 4/5)" with the lever as the fifth,
  fullclear-1016 runs 002-004). `RouteRunMemory.secretsSince` / `secretsWhatSince` leave levers out; awaits still count them.
- **The Redstone Key.** Hypixel credits the PLACING ("rewards 1 secret", wiki): the node click counts (at once with a key
  known found on an open face, else on the server's answer); Secret Aura has always placed it (no hotbar swap: not an item
  since 0.18.4) (aura-skull-place-1016, testkit 1415, 96-ar-1016-key*, 848). His routes also count the key's PICKUP as an
  await event (his Redstone Crypt #1, await 2: its chest and the key, stood 20 s on every floor once only the placing
  counted, ce2cc26b), so the pickup counts again once the skull goes (`AwaitEvents.countPickup`) and the run memory files
  it like a lever, so Auto Secret's room count still has only Hypixel's secrets (96-ar-1016-keyawait/-keyaura).
- **An await beside a Redstone Key spot the key never spawned at starts one secret on** (killer560, 2026-10-18: a room
  with two key spots needs an await at each, and the empty one waited until he clicked). `autoroutes/KeySpots` reads the
  room's key spots from the room database; a node with a SECRET await whose eye (feet + 1.62) is within 4.5 of a spot's
  block box gets one remembered secret per spot that is loaded, holds no player head, and never held a key this run (each
  spot is looked at every tick in the room, and his click on a key marks it), only in a room with two or more spots
  (Redstone Key). Any player head counts as not empty, so a head whose profile has not reached the client yet is never
  read as "no key". Testkit 1018-ar-keyspot-empty.
- **Secret Aura clicks nothing while a route runs unless the node waits for secrets** (killer560, 2026-10-16: a WALK route
  sprinting past a lever had the aura flip it mid-walk and miss its chest; 96-ar-1016-auranoawait). The one gate is
  `RouteExecutor.secretAuraMayClick()`, asked in `SecretAuraFeature.tick` before the body turn, the ActionGate and the
  attempt booking, and in `scanTaking`, so a held-back secret is just picked again later. It is true with no route
  running, and in a run only while the active node waits on a SECRET await it has not met. A warp in flight, the settle
  between nodes, a DELAY await, a crypt/bat node and an await already met all say no. So a secret passed mid-route is
  taken only if an await node has it in reach (Kill Mimic's trapped chest and the Redstone Key's pickup and placing too);
  item pickups are untouched (96-ar-1016-auraawait, 62-argrim-1016-auraawait).
- **His routes count a secret bat's APPEARANCE toward the node waiting when it appears, BAT node or not** (the rule).
  Deathmite #11 breaker awaits 2, a chest and the bat that #12 BAT then kills, on one tile; taking the appearance away from
  #11 while a BAT node was ahead stalled it 20 s (fullclear-1016 run 034), so that change was reverted. The same rule is
  why his Doors fails under aura-await-only: #7 awaits 2, the bat appears 8.6 blocks off and meets one, the second lever
  is left to Secret Aura mid-route, and the way it opens stays shut, so #13's hop 3 is refused at that jungle log. Route
  data ("needs await node"), not code.
- **A sceptre BAT node counts its uses from the OUTGOING use packets** (`BlockClickGapSendMixin`:
  `ServerboundUseItemOnPacket` and `ServerboundUseItemPacket`), one per tick. The game-mode calls (`useItem` HEAD,
  `useItemOn` RETURN) are not seen in the sim: Fabric's UseBlockCallback answers an ability item at the head, so the first
  version never left its two downward uses (96-ar-1015-batseek). Past two it lets go of the held key and sends plain item
  uses at the nearest secret bat. Run memory carries between cases: call `forgetRunMemory` first or the node says "its bat
  was already killed". No real Hypixel BAT-node run exists in his logs yet (every `Node #N BAT` line in Mod Only Test is a
  sim run), so "a bat already alive on arrival is never killed" is NOT reproduced (96-ar-1015-batpresent passes on main).
- **A Spirit Sceptre fired straight down never reaches a mimic six blocks up** (his Chains: the trapped chest at y -43 over
  his feet at -49, 51 uses at pitch 90.0, then "did not die in 5 s"). The blast is 6 from where the bat hits the floor.
  Kill Mimic sends two uses down and aims the rest at the mimic (a new baby zombie by the chest, `AwaitEvents.liveMimic`)
  while `RouteExecutor.sceptreReaches` says its bat gets there, in every room (killer560, 2026-10-17); obvious mode uses
  only once the server has heard the look. Testkit 96-ar-1017-mimicaim (main: 51 down, no kill; branch: 2 down, 3 aimed,
  killed), 62-argrim-1017-mimicaim.
- **Auto Routes lost one tick when Secret Aura handed the body back on a warp's firing tick** (arhandback-1115). `RightClick.mustTurnFirst` judged only the look the server last HEARD, the aura's click look. Secret Aura's range is measured to the lever's FULL cube (4.30) but it aims at a point on the outline up to 4.8 away, so that look's 4.5-block server ray met nothing and the AIM step did not turn early; the hand-back look (his view, the floor) that this tick's movement packet then reported did meet a block, so the use had to wait a tick for the turn (click to use 3 ticks, Altar node 9). The AIM step's early turn now asks `mustTurnFirst(..., early=true)`, which also judges the look about to be reported (only while an unpaired block click is open and the body differs from the sent look): 2 ticks. Reproduce it with a lever whose click look meets nothing, a floor lever on a stone at 4.3 cube distance: one 2 blocks off lets the click look meet it, and the old jar takes 2 ticks too. Testkit 62-argrim-1116-ar-handback / -ordere (old jar 3, fixed 2).
- **The PacketOrderE whole-step hold costs no tick after a Secret Aura click** (arhandback3-1116): the hold falls in the click's own tick, where the aura still owns the body and hands it back only next tick, so a swap-only hold (tried as e125471af, kept on branch arhandback2-1116-itemB) measured the same 2 ticks as the whole-step hold on both the swap (stick) and no-swap (AOTV) case. Run 12's Grand Library hold was its last hold line, not its failure (chest-click artifact, arfinder STATE.md).
- **The PacketOrderE whole-step hold costs no tick after a Secret Aura click** (arhandback3-1116): the hold falls in the click's own tick, where the aura still owns the body and hands it back only next tick, so a swap-only hold (tried as e125471af, kept on branch arhandback2-1116-itemB) measured the same 2 ticks as the whole-step hold on both the swap (stick) and no-swap (AOTV) case. Run 12's Grand Library hold was its last hold line, not its failure (chest-click artifact, arfinder STATE.md). arsneak-1116 tried sending the sneak (and the turn) in the click's own tick: the sneak went, the use still came 2 ticks after the click on 26.2 and 26.3. The floor is the TURN, not the sneak: the click's tick must report the click's look (GrimAC RotationPlace post-flying, util/TurnFirst) and the click is unpaired, so the server must hear the warp's look before the use (util/RightClick.mustTurnFirst): turn at t+1, use at t+2. Only a click made with an empty hand (nothing unpaired) could go faster; not worth the code. Testkit 62-argrim-1116-ar-ordere / -same-ordere-second pin at most 2.
- A stack is only a run of CONSECUTIVE same-tile nodes in path order (arstack-1115, route finder, Altar room: #14 was stacked with #12 and the bat and warp between them skipped, #15 could not aim). `Route.stackOf` used to take every node on the tile, so a route that comes back to a tile it visited earlier fired the later node with the earlier stack; a later return is now a new stack that fires in order. Testkit 96-ar-1115-stack-return (A,B,C,D warps in order, plus a boom+warp control that still stacks). A path ARRIVAL (second PATH of a pair) is transparent: it breaks no run and always joins its own tile's stack, since it fires nothing and is only real where he stands (the first version broke 96-ar-path and 96-ar-1017-bridges by treating it as an ordinary node).
- The consecutive-run rule left a node stranded (autoroutes-node-number-skip-1126, his Raccoon and Supertall 11-26: "if i make a node nubmer 7 but the node that goes onto it is 4 then it just wont fire number 7"): a node on the tile he is left on but not adjacent in number was in no stack, and steppedOntoOther skips the last-fired node's tile, so the route sat idle ("trace idle 60 tick(s)"). Same after an out-of-order landing: the nodes it went past never fired, even when he later stood on one. Fix: `Route.stackWithSkipped` (path-less routes, through `RouteExecutor.stackFor`) adds unfired same-tile nodes numbered between the run's first node and the trigger, and, only when nothing in the stack moves him off the tile, later unfired ones too; a moving stack keeps them for the return (the arstack-1115 rule). Testkit 1126-ar-node-number-jump-later/-skipped/-control.
- Auto Routes await chest clicks (arawait-1116): `AwaitEvents.notASecretItem` treats an item made near a chest click as that chest's loot, but only within `CHEST_DROP_WINDOW_MS` (2 s) of the click; before, up to 64 clicks lived forever, so in the sim (every room at one world spot) or beside any old chest an item secret was never counted and the route stalled. A hx session mixing a new case with 1101-dhud-chestdrop hung once on both versions before any test line (Fabric test-thread phase deadlock) and passed on rerun. Testkit 1116-ar-await-*.
- **Auto Routes' etherwarp sneak and his own actions in the same tick** (arsneak-1116): a menu click (or close) while the route's sneak is at the server is GrimAC MultiActionsC/D, so `InventoryWalkFeature.holdsMenuPackets` holds his clicks while a route runs and the last sent input has shift, Inventory Walk on or off (they go in the first keyless tick). His left click goes out in handleKeybinds aimed by his VIEW, while a warp's body turn is held by BodyAim: a use with a turned body in his attack's tick drew Hitboxes, so the warp gives the body back (`BodyAim.giveBack`) and waits a tick when `ActionGate.hisClickQueued(keyAttack)` (not while a missing block or pick holds the warp: there his click sends it). Testkit: his vanilla swap must start before the aura (SameTick `armedBy`), or the route's PREP select overwrites it before vanilla sends it; a server teleport answered before the aura's click makes the server drop that click, so TP cases teleport in the warp's ticks.
- **A warp two ticks after a click with the same AOTV is still refused one time in five** (arwrong-1118, his 2026-11-18 routes): 15 of 74 Auto Routes warps two ticks after a Secret Aura chest/lever click with the AOTV got no teleport (all November logs 25 of 143), three or more ticks after 30 of 30 landed. `RouteExecutor.CLICK_TO_WARP_TICKS` is 3 (also the Interactive Map / Auto Clear gap through `clickGapPending`); a refusal costs 8-12 ticks plus the resend. Testkit 96-ar-1015-warpclick, 62-argrim-1015-clickwarp.
- **A use whose sneak goes out in its own tick is cast from the STANDING eye** (arwrong-1118): Hypixel sets the sneak at once but crouches him (eye 1.62 -> 1.27) only on its next player tick. All 7 wrong landings of his 2026-11-18 routes were first path hops fired that way (6 of 133 such uses, 0 of 475 with an older sneak); in 6 the crouched ray meets the planned block and the standing ray exactly the block he landed on (killer560s-mod-logs/arwrong-1118-off.py). A check that the look lands from both eyes is on the unshipped branch arwrong-1118-sneak: the gametest's lockstep never sends a use in its sneak's own tick (the sneak always reaches the server a tick earlier), so testkit 96-ar-1118-freshsneak (and harness `FreshSneakEye`, which lifts the server player 0.35) could not reach it. Proof must come from his own routes: a fresh-sneak use in his log that lands right with the check on.
- **An await met by a secret click: the warp's sneak goes in the click's own tick** (tl1127-await-confirm, his 11-27 runs). Chest, lever and essence awaits are met by our own click packet in its own tick (AwaitEvents.onLocalBlockClick; a locked-chest message takes it back), so "confirm after the secret action" is no server wait: it is the click tick, which must report the click's look (RotationPlace) and is 3 ticks from the earliest warp Hypixel takes with the same item (CLICK_TO_WARP_TICKS). But the await keeps the sneak up (a sneaking click uses the item), so the sneak went out a tick after the click and on click+3 it was still fresh (sneakFresh(2)): with no look landing from both eyes, 42 of 124 click-met warps went on click+4. The PacketOrderE hold now presses the sneak when that click meets an etherwarp node's await (`sneakAheadOfMetAwait`): it goes behind the click on the wire, the server takes the click unsneaked, the use goes on click+3. Items count on his take_item_entity (the server's own credit) and bats on appearance or on death after his weapon use: no earlier signal is proof. Testkit 62-argrim-1127-ar-await-sneak.
- **An etherwarp node chain turns in the landing's teleport answer too** (arwrong-1118): 11 of 32 bare node-to-node chains after a Secret Aura click sat a tick "waiting for the server to hear the look first"; `beforeTeleportAnswer` now does for an ETHERWARP node whose next node is a bare etherwarp (landing in its ring) what it did for path hops. Testkit 96-ar-1118-nodechain.
- **A secret bat already there counts** (batnode-spawned-1121, killer560 2026-11-21: "sometimes the bat is already spawned but it doesnt detect that for a bat node"): `AwaitEvents.window()` primed `seenBats` with every live Bat and `tick` marked a bat seen even when it was out of range, so a secret bat that existed before the route or window began, or spawned over 10 blocks off and was then approached, never counted for an await or the node's appearance secret. Now only a non-secret bat is ignored for good; a secret bat is judged each tick (beyond `BAT_SPAWN_RANGE` it waits in `farBats`, logged once) and counted the first tick it is in range unless `RouteRunMemory` already holds `bat <id>` (a bat killed or counted earlier this run stays skipped). The Spirit Sceptre BAT node still sends its `BAT_DOWN_USES` straight down first even with the bat already in sight (his 2026-10-15 rule, 96-ar-1015-batseek); a first fix that skipped them broke that case and was reverted. Clear bats between await rows in a test (`clearSecretBats`), and take the LogTap mark BEFORE arming: an already-there bat meets the await on the route's first tick, before a mark taken after `arm` (the first proof run failed on that). Grim server commands: `attribute` takes ONE entity, so `@e[tag=x]` needs `limit=1` (else "Only one entity is allowed" and the bat keeps 6 health). Testkit 96-ar-await ("a bat already there" expects met; fails on origin), 62-argrim-1121-batpresent[-same-use|-same-swap].
- **A held path hop's replan flies the floor graph's plan at once** (arholds-1123, his 2026-11-22 runs): `RouteExecutor.replanHops` (a saved hop with a block now in its line) planned through `findOptimalPath` with `PATH_EXACT_NANOS`, so the floor graph's 5 warps, found in 1.6 ms, waited for an 842 ms exact proof that they were already the fewest (Slime #7 hop 1, 20 ticks from firing). `RoutePathPlanner.planFrom` now passes `EtherwarpPathfinder.HOLD_EXACT_NANOS` (negative: the exact search runs only when the graph has no plan, e.g. with Breaker picks gone). Saved pairs are still proved. The other late first hops in those logs are not planner holds: a lever-opened wall ("You hear the sound of something opening..." 1-3 ticks after the click) leaves the client's blocks in the saved line for ~20-25 more ticks, which is the server's door timing (the replan finds no way, the saved look goes the tick the line clears; proved on the wire by ptam-pathhop-replan, his 11-27 Supertall: the wall turns to barrier on the flip tick and to air exactly 24 ticks later, and hop 2's use went out in that same tick; Deathmite 24 ticks too); a warp 3 ticks after an AOTV lever click refused by Hypixel and resent after the refusal wait. Testkit 1123-arholds-graphfirst (fails on origin: "[Path] exact:" logged), 62-argrim-1123-holdreplan[-same-use|-same-swap].
- **Every route edit and every route draw must read the same route** (newtrap-pathnodes-1123, killer560 2026-11-23: "I am adding path nodes in new trap but they arent shoing up yet chat recognizes it"): with Auto Trap on, `RouteStore.forRoom` (draw, arm, play, delete) answered with the BUNDLED trap route while `/ar add` (`forRoomOrCreate`) wrote his own route, so each node was saved to the file and never drawn ("Added node not fired: the route changed before the chat closed" in the log is the tell), and his deletes changed only the in-memory bundled copy. Now Auto Trap offers its bundled route only for a room with no own route (`AutoTrap.overlayFor`; captures still win), and a first add in a room showing the bundled route seeds his own route with a copy of it. Testkit 1123-sim-trap-addnodes.
- **A held warp must never hold his keys or eat his click** (arstuck-1125, killer560 2026-11-25: "my auto routes continuously get stuck ... freezing and it wont let me move"): a warp held with no limit (no look lands on its block after both replans found no way, a block in its line, a missing landing block, a pick, or no landing a round trip after the use = `warpClickReleases()`) kept the node `acting`, so `onInputTick` overrode every fresh movement key ("overridden for its action", 26 s on his Pressure Plates #24), re-selected the AOTV whenever he changed slot, and the AIM step's "your attack goes out this tick" hand-back gave his left click to vanilla as a Dungeon Breaker dig because only a missing block or a pick were exempt (15 "Left click to send it anyway" notes, 0 releases). Now a fresh key during such a hold stops the route ("you moved"), and during an aim or line hold his click is taken first and sends the warp as it is. Testkit 1125-arstuck-hold, 62-argrim-1125-heldclick.
- **A path pair on one block is not a dead end** (la-warpmiss-1126, his Pressure Plates #26 -> #28, 2026-11-25 15:36:52): the planner plans a pair from its first node, so two path nodes on one block answer `RoutePathPlanner.SAME_BLOCK` and the route stopped even though his own warp during the BOOM stacked before it had put him 8 blocks off. `RouteExecutor.sameBlockPair` finishes it when he stands on it and otherwise flies `planFrom` from his feet (counted in `hopReplans`, not saved). Testkit 1126-ar-sameblock-pair.
- **A boom that changed nothing while its cracked wall still stands is not "nothing left to blow"** (sarcophagus-boom-nochange-1126, his Sarcophagus 2026-11-26 15:57:09): #2 BOOM went 5 ticks after #1 (which blew 37 blocks), watched 343 blocks, saw none change, read "nothing left to blow" and moved on; the cracked brick at -153, 69, -128 (within 3 of its dig) stood, #4 ETHERWARP waited 7 s for it until he left clicked, and after a restart the same #2 blew it. Whether Hypixel drops a Superboom 5 ticks after another is NOT in the log. `RouteExecutor.tickBoom` CONFIRM now asks `crackedStandsInBlast` (cracked or infested cracked stone brick still standing in the watched cube): if so it sends again (back to PREP, so the slot is checked) once `BOOM_RETRY_GAP_TICKS` (16, the smallest gap between two sends that both blew in that log) have passed since the last send, at most `BOOM_MAX_RETRIES` (2, the landing-tick resend counts as one); with nothing cracked standing it completes as before. Testkit 96-ar-1126-boomdrop / -boomgone (the sim drops a boom within 12 ticks of the last: dev hook `SimItems.testBoomGap`) and 62-argrim-1126-boomretry(-same-use/-attack/-swap) (Hx `dungeon.boomGap`).
  The resent boom is a dig, so it follows the dig rules: when his right click goes out in that tick (`ActionGate.hisUseGoesThisTick`) the AIM step waits a tick AND gives the body back to his view (`BODY.giveBack`), or his place carries the turned body (experimental GrimAC RotationPlace pre-flying, AirLiquidBreak on the dig after it) and a dig before his use_item is PacketOrderI. A same-tick test uses `Act.USE_CLICK` (the queued press the guard can see), never `USE`, and puts a mob into his view for ATTACK (zombies ~1.2 on all four sides; `^` is rotated by the pitch and missed the crosshair). The same hold covers his queued attack (dig before attack is PacketOrderI + MultiActionsF), and a resend rechecks `crackedStandsInBlast` when it finally goes: his own boom during the hold can have blown the wall, and a dig at air is AirLiquidBreak. Testkit 62-argrim-1126-boomretry[-same-use/-attack/-swap], 96-ar-1126-boomdrop/-boomgone.
- Bat/crypt "no kill in 1.5 s" (bat-crypt-reroute-1126, his 11-26 PM log): none of the ten was a missed aim ("There are blocks in the way!" comes with EVERY straight-down Hyperion cast, successful ones too). Causes: a crypt node had no run memory (it re-attacked its dead crypt after Autopilot off/on or a revisit; now `RouteRunMemory.met` like a bat node), secret bat deaths were watched only while a route ran (Auto Clear's kills were never remembered; `AwaitEvents` now records them in a dungeon with no route, `RouteRunMemory.batDied`), and a route's "await 2" on a bat node in a 1-bat room (Pirate) waited for a bat that does not exist (goal capped at `RoomEntry.secretCoords.bat`). A dying bat is judged once per run, so the "bat died N blocks away" lines after a warp were the same counted bat seen again. Testkit 96-ar-1126-cryptmem, -batdead, -batgoal.
- Autopilot revisits (same log): Deathmite, Staircase and Melon were run again because the route ended one secret short while that secret was still being taken (`leaveWaitRoom`) and the endgame's `goBackForMissed` of the same tick picked that room; it now skips the room under the last-node wait. Testkit 1126-sim-ap-noback-taking.
- **A dig stamp is only good in the world that made it** (painting-breaker-nodig-1127, his Painting, live Hypixel 11-27 10:59-11:00): RouteExecutor's `lastDugAt` (block -> game tick of its last dig, "dug within 4 ticks, still on its way") kept a 10:44 dig of the same Painting blocks from an earlier dungeon whose clock had run further (each dungeon's clock restarts near 0), so `now - t` was negative and read as "just dug": the breaker node logged 6 blocks standing in reach, dropped them all silently, said "nothing in range to break", and the stacked etherwarp held on the closed line until this world's clock passed the old stamp (40 s later it dug all 6). `dugRecently` now ignores a stamp from the future, and a block that really was just dug (the linger's) is waited for in CONFIRM (re-dug there) instead of finishing the node with it standing. Testkit 62-argrim-1127-staledig*.
- **A breaker node's dig yields a tick to his click** (painting-breaker-nodig-1127): a dig START before his use_item or attack in one server tick is experimental GrimAC PacketOrderI (`digging=true`); the node's DO step, its re-dig and its linger now wait a tick while `ActionGate.hisUseGoesThisTick` or his queued attack click says his click goes out after us, as Breaker Aura does. 62-argrim-1126-spendsame-attack drew it once his first attack landed in the dig's tick (a timing race; origin passed it only when the attack started a tick later).

- Trap walk re-plans starve on a slow PC (trap-routes-oldtrap-1127, 11-27): Old Trap's bundled saved walks are 5-tick stubs that end 4.3 blocks short of the node, so every run re-plans, and `Ap3TrapWalk` gave each re-plan a fixed 300 ms clock. On a loaded second PC the search often finished 0-1 ticks ("INCOMPLETE - time budget"), the walk stalled at the same spot until the 400-tick AP3 timeout or a 0.8-off align refusal, on a different rotation each run (1121-sim-trap-routes Old Trap r270 / r90 on origin). Fix: each incomplete or empty re-plan in a row doubles the next one's budget (300, 600, 1200, capped by the AP3 route budget); a complete re-plan resets it. The case was green 3 of 3 afterwards on the second PC; the bundled route data was not touched.
- Nodes in the Entrance for a second at a new run (entrance-flash-1127, 11-27): between the world change and "Dungeon entered" the live map still holds the LAST run's grid (a held run keeps it for a rejoin) while `DungeonState.isInDungeon()` is false, and the new spawn sits in one of those cells, so `RouteCoords.Frame.current()` gave that old room and the renderer drew its nodes (his log: `[AutoRoutes] Reset (world change)` 01:30:34, `Arming: not in a dungeon clear`, `[LiveMap] Dungeon entered - grid reset` 01:30:35). The tick never armed anything (`inClear` false) but the render path asked the map alone. `Frame.current()` now returns null outside a dungeon, so every reader (render, HUD, recorder, planner) waits for the new dungeon's own room. Testkit 1127-sim-entranceflash.
- **A floor graph "no way" from a nook is not a proof** (imap-nopath-1127, his Pirate mast top at y 84, 2026-11-27 1:39 AM): the 32 landings his first warp reaches there join nothing else of the 2x2-bucket graph, so the warm graph "proved" no way and every press OUT of the room failed in 3-15 ms (the room click refused at once, the start-node press fell to room by room, whose first leg failed too); `finePlan` only ran for his own or an open neighboring room. `EtherwarpPathfinder.escapePlan` now takes the graph's reach from his landings (`WarpGraph.lastStartReach`), searches every landing of his room onto the nearest graph node outside it (2x `FINE_NANOS`), and flies the graph from there. Testkit 1127-sim-imap-nook rebuilds his floor around Pirate (fails on origin with his exact log lines, start 32/30 landings).
- A trap-room walk whose re-plans ran out of time on a loaded PC can end 0.9 off its node with a block between; the align finish steers a straight line and knows no blocks, so it sat pressed on the face ("0.8000 blocks off after 101 ticks", horizontalCollision true) and the route stopped (acflakes-1126, Old Trap r90, 2 of 4 under testkit TESTKIT_CPU_BURN on origin). Ap3TrapWalk now plans the walk again from there when the align has not come 0.01 closer in 10 ticks while a block holds him (twice at most).
- Auto Routes' etherwarp chain is ALWAYS on (routes-chain-always-1127pm, killer560 2026-11-27: "the etherwarp shoudnt rely on zero ping it should always be 1 tick"). `RouteExecutor.zeroPingChainNow` no longer asks Zero Ping Etherwarp (`AutoRoutesConfig.isZeroPingChain` is gone; the switch only draws the view ahead), and it also chains the saved hops INSIDE a PATH pair: his real routes are PATH pairs (one run: 70 later-hop uses, 31 first-hop uses, 20 etherwarp-node uses), so ungating the node chain alone changed almost nothing. A warp is taken as landed on its predicted landing a tick after its use and the next is aimed from `feet()`; the character is never moved, the server's position packets are matched against the in-flight queue (oldest exact match first). Anything read from where he stands while hops are in flight must use `feet(player)`, never `player.position()` (replanHops, newBlockInLine and pickStillStanding did and would have re-planned every chained hop). A correction or a hop that never lands mid-pair: reported, `chainHoldUntil` holds one round trip so the stale landings drain, then the pair is flown on from `nearestHopOrigin`; never a stop. Still waiting for a landing: a pair's LAST hop (the arrival node and the next node read his real position). After an unpaired block click the chain goes on too (arwarp20-1202; before, it waited for every landing: 97 of his 99 slow hop gaps on 12-02, 206 ticks): `RightClick` judges each hop's second half from the PREDICTED feet (`sendFrom`, `flightFeet`), so a hop waits only when the look the server last heard meets a block within 4.5 from there, and no block half is ever sent toward a block he has not landed by. Measured on the wire at 150 ms (62-argrim-1127-chainalways-*): gaps 1,1,1,1,1,4,1,1,1,1,1 over two six-hop pairs, where origin waits a round trip on each; clean on default and experimental GrimAC with his use, swap, teleport accept, attack and inventory click in the chain's ticks. An opened inventory drops sneak, so no etherwarp can share that tick.
- **A route's secret await does not sit out Secret Aura's Click Cooldown in range** (ar-confirm-1129, his 16 Auto Clear runs of 2026-11-29: 1,812 nodes, steps waited a mean 4.3 ticks; by kind PATH 947 nodes / 5,659 ticks, ETHERWARP 306 / 1,712, DUNGEON_BREAKER 203 / 1,030, BOOM 158 / 819, CRYPT 93 / 592, BAT 66 / 501). Almost every one of those ticks is a server answer and stays: the warp's teleport (2 ticks in 949 of 1,308), the 3-tick click gap, the blocks gone after a break or a boom, the kill of a crypt or bat. The one fixed count was Secret Aura's first-click wait: a block must be in range for Click Cooldown (his 100 ms = 2 ticks) before the first click, so 330 of 436 await clicks went 3-4 ticks after the landing. While a node of a running obvious-mode route stands on a secret await (`RouteExecutor.awaitsSecretClick`) the aura skips that wait; the cooldown BETWEEN two clicks, the body turn and the click gap stay, and legit mode keeps it. Also: a secret bat killed with no route running (Auto Clear's Implosion on the way in) is now remembered as a got secret (`AwaitEvents.tick`), or an "await 2" on lever + bat stood at 1/2 until the nothing-in-reach let-go (his Water, 51 ticks, twice). NOT the same thing: a start node whose chest is outside the client's world border (Dino Site, Melon, Skull: the aura holds 0.8-1.2 s until the border lifts; vanilla refuses that click and we do not send it), and a BAT node whose attack time runs out with no kill (Spider, 30 ticks). Testkit 62-argrim-1129-await-click (+ same-tick rows), 96-ar-await's "killed before the route" row.

- **Route use vs his attack (ar-useitem-attack-order-1129).** A use_item (USE_ITEM/hand-click node, bat or crypt sceptre) sent in the tick his attack click is queued drew experimental PacketOrderI (his attack runs after us in handleKeybinds). `RouteExecutor.useYieldsToHisAttack` sends nothing that tick, the use goes next tick (max WALK_ALIGN_YIELD_MAX). Testkit 62-argrim-1129-usenode, -usenode-same-attack, -handnode-same-attack (fail on origin on experimental). In ONE 62-argrim session the batpresent cases flag BadPacketsJ after earlier cases (also on origin); alone they pass.
- Auto Routes path pairs are saved ids, not numbers (arpathedit-1129, killer560 11-29: "if i delete a path they all replan"): pairing by position among PATH nodes made one delete shift every later pair, so each failed `RoutePathPlanner.valid` and `refreshStale` planned them all again. `RouteNode.pairId` + `pathEnd` (JSON `pair`/`pairEnd`) now say which pair and role; `Route.assignPairs` gives an unnumbered node (old file, new node) the missing half of the lowest incomplete pair, else a new pair, so old files keep 1+2, 3+4. A deleted half leaves the survivor "missing a path" (label, editor heading); testkit 1129-logic-arpathedit.

- Map/Auto Clear path warps and no mana (pipesnoland-1202, 12-01 23:00 Pipes): `ClearExecutor` holds a queued hop unsent while `PlayerStatsFeature.manaTooLowForAotv()`, but its stall clock kept counting and called the held hop "never landed" nine ticks later; `TripCache.refuseHop` banned it and four replans from the same spot ended in "no etherwarp path". The clock now stands still while a hop is held for mana, and a hop the server refused for mana is not banned. Testkit 1202-hx-mana-hold. A log line "never landed" with no `use_item` out beside it is a held hop, not a lost warp.
- Etherwarp mana gate (manacost-1202, 2026-12-02): an Aspect of the Void costs what its lore says (his: Mana Cost 90 under the SNEAK RIGHT CLICK ability, 23 for the plain one), not a fixed 50, and the action bar lags ~10 ticks behind a use, so three warps in a row went out on one stale 204 and the third drew NOT ENOUGH MANA (Auto Clear, 2026-12-01). `PlayerStatsFeature.manaTooLowForAotv(held)` reads the cost from the held lore and subtracts the mana our own uses spent since the bar last printed a figure (`onUseSent`, called from RightClickSendMixin for every sent use; counted for 2 s only). Testkit 1202-logic-mana-lore-cost.
- **Trap walks: a saved walk that pins him is dropped and planned again that tick; never adopt a re-plan made from where he no longer is** (trap-runs-1130, his New Trap of 11-30 07:13: #7 to #8 took 89 ticks against its saved 23). The saved walk pinned him on the stairs; two re-plans asked mid-coast arrived 9-13 ticks later and were played from step 0 (3 blocks of overshoot each way), so `Ap3TrapWalk.movedSince` asks again. A pre-check that simulated the saved walk from the begin() snapshot was tried and removed: the snapshot keeps one surface per column, so it rejected the good New Trap #1 to #2 walk that climbs 6 blocks (ended 5.98 off, 1122-sim-trapstart). Pin rule: PIN_TICKS (3) ticks of horizontal collision with keys pushing and under 0.02 moved drop the plan and plan from the current state at once.
- **A start warp that lands short inside a trap room is walked, not stopped** (trap-runs-1130, his Old Trap of 11-30 07:11:58: the start etherwarp landed 3.6 short inside the room, no warp works there, Autopilot's trip failed and Auto Secret stopped). Auto Secret's decide now walks onto the trap route's start node (within 12 flat, 1.5 up or down) through `RouteExecutor.startByWalk` (testkit 1130-sim-trap-startwalk).
- **A go-back whose node takes no warp starts at the stack before it** (pitwarp-1205, his Pit of 12-05 08:53: 10 s on "no look from here lands on"). Pit #8 stands in a pocket that #6 (Dungeon Breaker) digs and #7 warps into; dug blocks are back after ~10 s, so the go-back plan could only land "near", 5 blocks off and 2 above, #8 fired from there (near-fire), no ray reached its target and the sneaking step back onto its spot stopped at the ledge. A node reached only through an earlier node cannot be a go-back's goal: `AutoRoutesFeature.leadIn` (from `walkGapWarp`, go-backs only) on a landing more than 2 blocks off and outside the node's ring adds the stack before it in route order to the go-back and warps onto that, up to 3 stacks back; the near trip itself is still spent (the planner only says "near" after the search). Testkit 1205-sim-ap-goback-sealed.
- **An await never lets go while a database chest in Secret Aura's reach is still air** (pitmiss-1205, his Pit #8 of 12-05: let go 1 tick after the landing with the chest 3.1 blocks away, the chest clicked only on the next pass). Hypixel spawns a secret chest in once he has been near it a moment, so for the first ~15 ticks the aura has nothing to see; `AutoSecretFeature.chestNotThereYet` (shared with the last-node wait) holds the await. Testkit 1205-ar-pit-chest-await.
- **Trap walks: a saved walk planned at another speed ends short** (trapwall-1203, his New Trap exit PATH #7 -> #8 of 12-02/12-03: 64-94 ticks from the last action, 8-13 ticks pressed on a wall; Old Trap 26-37 ticks, 0 wall ticks). `replay()` marks the walk complete without checking where it ends, and a saved walk is only right at the movement speed it was planned at (his 23 steps covered about 6 of 16.2 blocks). It "ran out", he stood still, and a live re-plan walked the rest in pieces. `Ap3TrapWalk.endsShort` re-steps a saved walk on flat ground at the player's current speed; `RouteExecutor.saveWalkIfNone` and `prePlanTrapWalks` plan a short one again ahead of time. Never trust a saved walk's reach without that check. Testkit 1203-sim-trap-exit-wall; 1202-sim-trap-exit-run read the hole as he drops (it regrows during a slow exit).
- **Trap walks: a saved walk played from 0.2 off its start is pinned on a corner** (newtrap-1205, his New Trap exit #7 -> #8 at speed 175). The pre-plan starts on the node's center; after the fall he stands 0.20 off it, and every step of the replay lands 0.20 off, so a 34-tick plan that passed a corner by less was "pinned at step 17" (45-67 ticks, 1-6 live re-plans) while 36-tick plans happened to have the room. A per-tick log of real against predicted positions showed the planner's collision matches the client exactly; a wall clearance in the search made it worse (23 wall ticks). Fix: `strays` runs the saved steps through the world from where he stands and from the walk's own start, and over his offset + 0.2 apart the walk is not played blind: he aligns onto its start (about 10 ticks, once) and a walk planned from his own spot replaces it for later runs (33-36 ticks, no wall, no stand). Three traps on the way: the lead-in's replay took a stale sneak flag into its prediction and called a good walk lost; the flat-ground `endsShort` called the new walk short (it jumps up steps, and on flat ground a jump stays in the air), so a walk now keeps its speed and that decides; and a search that ends after the world is gone converted its height with the wrong sim shift. The sim trap cases are singleplayer, so a default and an experimental Grim run of them differ only by which plan the timed search happened to return.
 Trap walk end aligns (part 5): the align knows no blocks and uses full taps, so at a corner node it can bounce between walls and at high speed circle or rest a hair off. The walk now ends at rest in the node when no key gets closer (5 ticks) or after letting go of a circling align, and only a block-held align walks again. The generator refuses a wall graze within 0.25 degrees of the sprint-stop angle and has an AVOID mode (TESTKIT_PREPLAN_AVOID) to replace a bundled walk that fails live.