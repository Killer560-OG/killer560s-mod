# AP3 - quirks and lessons

Route nodes, the align planners and their measured physics. Split out of the project `CLAUDE.md` on
2026-09-29 when it passed 300 lines.

- Interaction features must tick on `ClientTickEvents.START_CLIENT_TICK`, not `END_CLIENT_TICK`: END runs
  after the player's own movement packet, and GrimAC flags every resulting interaction as `Post`. Measured
  2026-09-27 — Breaker Aura drew 808 violations on END and zero on START; Secret Triggerbot 17 and 17.
  Fixed for Breaker Aura in `825f319`. Audited properly 2026-09-29: of 111 END registrations, exactly
  **three** reach a block/item/container packet — `Ap3Feature:95`, `AutoRoutesFeature:87` (moved to START
  2026-10-04), `FastLeapFeature:105`
  — and about 17 more send only chat or a server command. The "about twenty" figure counted those. Separately,
  three features click from a RENDER FRAME, which is also after the movement packet: Goldor Triggerbot, Arrow
  Align and Auto I4. `ActionGate` does not help — `tryAct` returns immediately and the caller sends
  synchronously, so it arbitrates who acts and never changes ordering.
- An automated click must aim at a point on the block's real **surface**, from the eye, not at
  `Vec3.atCenterOf(pos)` with a fixed `Direction`. The center is a point *inside* the block and no raycast
  produces it; GrimAC raised `PositionPlace` on every such click even at a distance the server accepted
  (2026-09-28). Use `util/BlockHits.surface`, and prefer skipping a tick to sending an impossible hit. Entity
  clicks are the same: aim at a point on the entity's box, which Arrow Align and Terminal Aura already do.
- AP3's align planners solve the YAW freely, so two entries in an action set differ only by the SIZE of the
  push and what they leave for the next tick (sprint, crouch) - a key pointing elsewhere is the same action at
  another yaw. All eighteen real key combinations produce just five sizes: 0, 0.13377 (non-sprinting straight
  key), 0.13650 (non-sprinting diagonal), 0.17390 (W) and 0.17745 (W+A), and only `fw > 0` sprints. Searching a
  near-duplicate costs |ACTS| to the power of the press count for nothing.
- **Align nodes are designed for 550-600 speed** on the Hypixel scale (killer560, 2026-09-28: "they should
  still align at lower speeds but the time isn't important"). So tune and benchmark at 550-600, and treat low
  speed as a CORRECTNESS check only - it must still land, it may take as long as it likes. This matters because
  every push the planner prices comes off the movement-speed attribute: at 550-600 Fast Align lands 100% of
  cases in 3 or 4 ticks, while at 100-450 it lands 89% with a tail out to 7. A constant tuned at walking pace
  is not tuned. The sim can be set to any Hypixel speed with `TestMap.speed(550)`.
- Align tick counts are bound by STOPPING, not by travel or by the solver. You must arrive under vanilla's 0.003
  zeroing line or the next tick slides you off the point, and friction alone takes ~8 ticks from top speed. A
  floor that charges the stop sits at 4.41 ticks against the planner's 4.52 (measured 2026-09-28), and 3 ticks
  is impossible for 72% of aligns at any tolerance. Tolerance is nearly free: Caleb's 3e-8 costs 0.09 of a tick
  over 1e-4. Do not accept a "make the align faster" task without re-deriving that floor first.
- **A node's angle was being quantized on every save.** `Ap3Store.writeNode` wrote yaw and pitch through
  `round(v, 1)`, so a restart moved every node's angle to the nearest tenth of a degree and the loss compounded
  (killer560, 2026-09-29: "it feels like the angles and stuff gets truncated whenever I close and restart").
  `Ap3EditScreen.fmt` did the same at two decimals, and it is read back on Save, so opening an editor and
  saving damaged the node - as did "Look from me". Store at 5-6 decimals, and print fields at full precision
  with the zeros trimmed.
- `Ap3Store` wrote `useItemId` inside `case LEAP`, so a USE node's recorded item was NEVER saved while the load
  path read it unconditionally. It worked until the game closed and then became "use whatever is in my hand".
  A field shared by several node types belongs outside the type switch.
- A step machine whose every phase sets the next step and RETURNS costs one client tick per phase whether or
  not it had anything to wait for. AP3's USE node spent four ticks before the click, six or seven with a swap
  ("my use item nodes come out like half a second late"). Only two waits are real: the server must see the new
  rotation before the use, and it must have acknowledged a hotbar change. Let the rest fall through in one tick.
- `Ap3Node.copy()` does NOT copy `useItemId` or any Path field (`pathIndex`, start/end, speed window, dir, term).
  It is fine for `replaceNode`'s position probe, but anything that must restore a node whole (undo/redo) uses
  `Ap3Node.snapshot()` / `copyFrom()`, added 2026-10-04 with every field.
- **Anything that turns the camera must turn the VIEW while a view freeze is up.** With the defaults (Camera Planner +
  Freeze View) a held walk freezes the view and `applyHoldRealYaw` snaps the REAL yaw onto the walk every tick, so a
  LOOK that set the real yaw during a run was invisible: testkit 63-ap3-look-walk on main 59412f59 read the view at
  yaw -90 (the walk's) with only the pitch moved. `doLook` now turns `viewYaw`/`viewPitch` in that case, and `tickView`
  holds the freeze for any aim (a USE's aim was glided back under the view before its movement packet went out).
- **A USE must not let go of its aim before the use goes out.** `endAim` ran before `useItem`, so the use packet
  carried the pitch he had before the node (63-ap3-use-walk: node -35, packet 0). GrimAC's BadPacketsJ compares a
  use's yaw/pitch with the NEXT movement packet's rotation (javap, common-2.3.74), so the order that passes is: aim at
  END t, use at START t+1 (`Ap3Executor.tickStart`), aim released at END t+1. AP3 still ticks on END; USE, BLOCK and
  BOOM send from START (BLOCK / BOOM until 2026-10-06 sent at END with a hand-made slot packet: GrimAC Post on held item
  change, block placement and digging, plus BadPacketsA). The old one-tick-early pre-aim is gone - it only existed to
  place at END of the entry tick, which is the Post position. A Block's swap back is just `setSelectedSlot`; the game
  mode's own tick sends it at the next START, once.
- A node's yaw and pitch are FLOATS, so the file's sixth decimal is past what they hold for any angle above ~10 degrees:
  `33.123456` loads as 33.12345504... and is written back `33.123455` (2026-10-06, testkit 387). The angle the game uses
  does not change, so compare angles as floats, never as the file's decimal text.
- Since 2026-10-06 a type saves only what it reads (`Ap3Node.Type.usesYaw/usesPitch/usesItem/usesName`); yaw also laid the
  trigger box out (`boxYaw`), so `clearUnusedFields` swaps width and length for an east/west yaw when it drops the yaw.
  The route planner had always read a Path box as X = width, Z = length whatever its yaw, so a non-square Path box at an
  east/west yaw was planned 90 degrees off its drawn box until then.
- A speed change in the middle of a route: the push it moves is never learned as push scale too (`observePush`; the model reads the
  new speed itself, so it counted twice and planned 23% too fast). The old plan's keys go on until the re-plan lands, a re-plan
  waiting for its step is not asked for again, and one that comes late (or a plan for the old speed) is `stale`: one more is asked
  for, and the route ends only on its last node. The box scan skips a running route's nodes, so `finishLeg` marks the ones
  he stands in as entered: else the end node fires again as a one-tick route and pushes him while he slides (testkit
  63-ap3-path-end*, 63-ap3-path-speed*). A re-plan that runs out of its 300 ms
  unfinished (beam 2000 reaches a few ticks, ran out, and the 4 s first-plan search then stood him 75 ticks) narrows the next
  re-plan's beam to a quarter, floor 100.
- The route planner runs headless: `Ap3RoutePlanner`, `Ap3RouteMath`, `Ap3RouteCollide`, `Ap3DiscretePlanner` and
  `Ap3AlignMath` import nothing from Minecraft and compile with plain `javac`. Only the world snapshot
  (`Ap3RouteRunner.Snap`) needs a `ClientLevel`; a port of it over a room capture's blocks (capture index = route-relative
  + margin 1 for New Trap, captured unturned) replayed the New Trap path pair on 2026-10-20: 15 ticks at speed 400 and 600,
  and a tick-by-tick search of the same model found no walk in 14 (and found 15 when allowed, the control).
- **A turn-first aura moves an AP3 walk along ITS yaw.** `util/TurnFirst` turns the body at START, AP3 picks a held walk's
  keys at the END before, and the move uses the turned yaw: killer560's "nodes 16/17 make me run backwards" (2026-10-26,
  Mod Only Test log 21:00:52 and 21:02:22-30) was Lights Device pre-flicking levers 58,133,142 beside those nodes - the
  measured push pointed at about yaw -30, the lever's yaw (~-75) plus W+D's 45. AP3 then snapped the body back at END, so
  the aura turned it again every tick and only flicked once AP3 stopped. Now: an align or an aimed Boom / Use / Block /
  Look registers as the body's owner (`TurnFirst.registerBodyOwner`) and auras wait; a held walk leaves an aura's turn
  alone and re-picks its keys at the live yaw in the input hook (`Ap3Executor.beforeInputInstall`). The same aura turns
  mid-align were what walked him off the ledge at align #13 (21:09:35, 21:43:23, flicks interleaved with the align trace).
- **Runs and walks may walk off a ledge; only aligns (ALIGN, fast and axis aligns) are guarded** (killer560, 2026-10-27:
  "runs should be able to walk off a ledge, just not aligns or fast aligns"). A held-walk edge stop shipped in eed9bcad
  read a gap his RUN crosses between two same-height floors as "no floor", stopped him and swung A/D at the edge; it is
  off (`Ap3Executor.WALK_EDGE_STOP = false`, f9807f02). Do not bring it back. The pull into a passed align stays.
- **Ledge guard (aligns).** Each align press's predicted position (the planner's own one-step model) needs a collision box
  within 0.5 under the footprint; if not, Sneak goes down with the same keys and vanilla's `maybeBackOffFromEdge` (it
  reads `isShiftKeyDown`, i.e. this tick's input, javap 26.1.2) clips the move at the edge. The edge clip stops the move,
  not the velocity, so a point past the drop settles by holding sneak with no keys until the speed is gone.
- **A Boom aims at its block, not at its angle.** Its block is what the node's angle meets from where the node was made
  (point + eye height); from the entry eye (box edge at sprint, or up to 1.5 above while falling in - `BOX_Y_TOLERANCE`)
  the same angle can meet nothing, which failed the node on the spot ("boom #31 isn't looking at a block", five times in
  his 2026-10-26 log). It now turns to the block from wherever he is, waits up to 20 ticks for it to come into reach,
  and re-aims instead of failing when the look at START meets nothing. A LOOK waits while a boom aims.
- **Float angles print through `Float.toString`.** Widening a float yaw to double and printing six decimals turned
  167.9 into 167.899994 (and wrote it to the file). `Ap3Node.savedAngle` gives the shortest decimal that reads back as the
  same float; files holding the noisy value load as the same float and save clean.
- **leapcounter: is a suffix and a gate.** The node is taken off the queue when its turn comes and held (`leapGate`);
  meanwhile nothing fires on entry and only aligns begin; on the count it goes back to the front of the queue. The old
  LEAP_COUNTER type stays in the enum only so old files and the old command load: both become a Stop with the suffix.
  The testkit's fake players have version-3 UUIDs, which the counter skips as NPCs; `setLeapCountAnyPlayerForTest` lifts
  that for 1026-ap3-leapgate.
- **The ledge guard measures from the align's start, inclusive, and does not rely on sneak.** The first cut (2026-10-26)
  probed (feet-0.5, feet) per tick and held Sneak when it found nothing; vanilla's edge back-off
  (`Player.maybeBackOffFromEdge` / `canFallAtLeast`, javap 26.1.2) only clips a drop of `maxUpStep` = 0.6 or more, so a
  half step 0.5 down was "no floor" to the guard and "ground" to vanilla - the move was not clipped (his 23:15:14 and
  23:17:06 Fast Align #34: the sneak-held move landed exactly on the unclipped prediction, then he was airborne and slid
  off the far side of the step, 3 blocks down). Now every predicted position for this press and the coast after it
  (`LEDGE_LOOKAHEAD`) must have a collision box reaching up to at least start - 0.5 (bottom inclusive); a press that
  fails is replaced by no keys + sneak, then the key against his velocity (+ sneak, then without), so a staircase of half
  steps cannot add up past 0.5.
- **Align planning has a wall-clock budget.** Off the ground nothing lands, so Fast Align's solve walks its whole schedule
  space and the coarse look-ahead coasts every leaf: a headless timing of the planner on his 23:15 airborne state took
  61-78 ms a tick against 4-7 ms on the ground (killer560s-mod-logs/ap3-stairs/bench), and his stutter log shows 60-180 ms
  ticks, ten per frame, while an align fought a lava bounce. `Ap3DiscretePlanner.startBudget` gives a tick 10 ms; the
  searches keep the best found; 20 spent ticks in a row end the align. Standing in lava or a hazard ends the align at once
  (logged once); presses into lava, fire, cactus, berry bush, powder snow or onto magma are refused like a drop.

- **Blink Charge / Blink Release nodes (2026-10-26).** AP3 drives Blink Charge through `BlinkCharge.beginFor(owner, n)` /
  `shootFor(owner, n)` / `endFor`, never the Charge key: while an owner is set the key is ignored (logged), `cap()` is the
  node's n, and a shot of k < bank runs k ticks and leaves the rest banked. The shot runs at Blink's START from AP3's input
  of the END before (the mixin installs AP3's keys in every shot tick), so a release fires along the held walk. A shot moves
  him up to 9.5 blocks in a tick, past AP3's 8-block "you leapt" line: `BlinkCharge.shotThisTick()` exempts it, or the
  first long shot would drop the walk and the queue. AP3 stopping hands a charge AP3 started back to the Charge key with
  its bank and AP3's cap (`BlinkCharge.handBack`, blink-keep 2026-10-27); only "AP3 turned off" ends it (`endFor`). A stop
  inside a shot tick ends the shot at its next tick (`shotAbort`), the rest is re-banked, and the hand-back keeps it. A
  release that spends the bank ends the charge, so ping answers go back to live. Testkit 1026-ap3-blink-*, 1026-ui-ap3-blink-nodes.
- **Blink nodes are invisible while Blink is off (killer560, 2026-11-09: "just have that node do nothing").** With Blink off or in a legit build, `Ap3Node.skippedForBlinkOff()` is true: `Ap3Executor.trigger` never queues the node (one INFO line "[AP3] Blink Charge #N skipped: Blink is off", no chat), `keepsHoldNow` is true so it never ends the held walk or owns movement, and a node already running when Blink goes off ends at its next tick through `skipBlinkNode` (no brake, no key or look change). Testkit 1026-ap3-blink-off (Ap3BlinkOff1109Cases): per-tick positions and keys equal the route with the nodes deleted.
- **A Blink shot's ticks are AP3 ticks (2026-10-27).** The first release design ran every shot tick on the keys AP3 chose at
  the END before the shot, so a 20-tick release replayed one frozen input: killer560's S2 blinkrelease #39 (Mod Only Test
  log 00:15:34) went 18.75 blocks straight off the platform (y 132 -> 115, a server correction) because the turns and nodes
  inside the shot never ran. Now `BlinkCharge.addShotTickEndHook(Ap3Feature::tick)` runs AP3's whole END work after each
  shot tick's movement and tick-end, and `addShotGuard(Ap3Executor::shotStopReason)` may end the shot before a tick (the
  rest stays banked). The release node finishes as soon as it asks, so nodes reached inside the shot can begin; its result
  is logged by `tickReleaseWatch`. The 8-block leap line needs no exemption any more: no shot tick moves him 8 blocks.
- **A release is a pure time shift; check a "drift" against every actor in the shot first (blink-release-path-1201).** A Blink release looked 0.04-0.1 block off the plain path in the sim (S3 terminal pair, EE3 wall pair). Per-shot-tick trace rows showed every shot tick equal to the plain run's tick to 17 digits: the drift was the testkit Breaker model (it broke picks only between client ticks, and its server break went through `srv.execute`, which 26.3 runs AFTER the queued move packets, so the server set him back). The one mod gap: Arrow Align ran only on START_CLIENT_TICK, so a release that carried him past the arrows device left it unsolved; it is a `BlinkCharge.addShotTickHook` now and times with `BlinkCharge.nowMs()`, like Lever, Secret and Breaker Aura. Any aura that acts on a route position must be a shot tick hook.
- **Momentum-keeping charge.** A banked tick sends no move and no tick-end, so for the server no game time passes for him;
  `Ap3FreezeMixin` skips `LocalPlayer.aiStep` on exactly those ticks (`Ap3Executor.takeBlinkFreeze`, only when the tick's
  tick-end will bank - `BlinkCharge.canBankNow` - and `noteFrozenTick` makes it bank in mid-air too). Nothing is written:
  velocity, sprint and ground state simply are not ticked. A skipped tick that went out unbanked (an action in it) would
  tell the server he stood still with his velocity unspent; `BlinkCharge.frozenTicksSent` counts those. The node keeps the
  held walk (`Ap3Node.keepsHoldNow`); `stop` restores the old plain stop.
- **An aura may turn him during an AP3 walk only to a walk-keyed yaw (2026-10-27).** GrimAC 2.3.74's RotationPlace
  (javap: `didRayTraceHit`, a ray from the reported yaw/pitch - and lastYaw - against the clicked block's FULL block box)
  covers lever clicks too: measured in testkit 1027-ap3-lever-noturn-*, a no-turn click 0 or 10 degrees off is clean and
  30, 60, 90 or 180 degrees off is one RotationPlace flag and the lever does not toggle. A click-only look cannot exist:
  one rotation per movement packet, and Grim judges the click and the movement by the same one. Movement depends only on
  the yaw, and at the yaws walkYaw + 45 / walkYaw - 45 / walkYaw the keys W+D / W+A / W walk exactly along the walk with
  the sprint kept, so `TurnFirst.registerYawConstraint` (AP3: `Ap3Executor.walkKeyedYaws`) lets an aura turn only to one
  of those, with any pitch whose ray meets the target from the eye after this tick's move; none this tick = no turn, the
  click waits. A/D/back yaws were allowed first and dropped the sprint, which bent the path after the next node by 0.65.
- **While AP3 runs, Arrow Align and Terminal Aura never turn him (ap3auralook-1116).** His S3 run, 7:02:07 PM 11-16
  (logger ticks 4277-4285): Arrow Align's TurnFirst turned the body to -202.5 (walk-keyed for the RUN -157.5 walk), kept it
  out for six ticks re-targeting frames 21, 11, 5 it never reached at a block a tick, while AP3's nodes moved on to RUN
  -112.5 (keys re-picked at -202.5 = D alone, no sprint, ticks 4280-4282), -168.75 and -56.25; then it handed back to
  -101.25 and the route ran off the line. Fixes: (1) an item frame click is never judged by GrimAC 2.3.74 (Reach returns
  NONE for a non-living entity), so while `Ap3Executor.isRunning()` Arrow Align clicks with the look as it is and picks
  the nearest frame needing clicks (testkit 1116-ap3aura-arrows: the walk is the same tick for tick with the Aura on or
  off); (2) Terminal Aura's free BodyAim turn ignored AP3 entirely: on a route it now clicks only a stand the route's own
  look meets (a stand the look misses is Hitboxes) and a route opens terminals with its TERM_AURA node; (3) a walk-keyed
  TurnFirst turn whose walk changed before its click (a different `yawConstraint()` than at the turn) is given back the
  next tick (Lever Aura's offWalk exception was removed in ap3auralook-1116).
  A terminal Terminal Aura opens while AP3 walks no longer stops AP3 ("a screen opened"): `termAuraScreenOpen()` accepts
  a container screen that opens within 1 s of a Terminal Aura click (`TerminalAuraFeature.clickedWithinMs`), so the
  route carries on under it with its keys held (`termAuraByFeature`; a Term Aura node's own terminal still brakes) (testkit 1116-ap3aura-term-beside). By hand, a terminal opening still stops vanilla movement.
  A step-4 (no look) click on a terminal STAND beside the walk draws Hitboxes and is not always taken: in round 6 the
  first such click of a session opened the terminal (1116-ap3aura-term-beside, both configs), while in the next case both
  were cancelled by GrimAC's Reach as "impossible" (testkit `[testkit-atkcancel]`); the stand is then opened by the next
  pitch-only or keyless one-packet look.
  Then (owner, 11-16: "My auras can never affect my movement. If I am running and something is in range it auras without
  changing anything."; on a switch for the last step: "No switch."): an aura never changes his keys, sprint, jump, body
  yaw or the packet yaw of a tick with keys held, in a route or by hand, and never waits for or asks for a key-free tick.
  The click order (util/PacketLook, TurnFirst.aura(), Terminal Aura): (1) the look the server already heard meets the
  target (`struck`); (2) keys held: a PITCH-ONLY look, the packet keeps the walk's own yaw and only the pitch changes
  (`whileMoving`, which predicts the next eye and needs the target in the vertical plane of the walk's yaw), the click
  the tick after; (3) a tick with no keys (a STOP's slide, standing): the full aim in that tick's packet, the click the
  tick after (a stand only when that tick was on the ground or pitch-only, `standSafe`); (4) otherwise the click goes
  with NO look. Step 4 is always on in the cheat build, no setting: its GrimAC RotationPlace (a lever) or Hitboxes (a
  terminal stand) is his accepted exception, and nothing else is (CLAUDE.md safety rules). Frames (Arrow Align) always
  click with no look (a frame is never judged by Reach). `util/PacketLook` writes the aim at the head of `sendPosition`
  (Ap3RotationSendMixin, after AP3's own swaps; never while `TurnFirst.bodyOwned()`, never in a tick his own use_item
  went: BadPacketsJ, never right behind an attack when the packet before it was aimed too: Hitboxes on what was attacked) and the RETURN puts the live look back; the click goes at the next tick's START. Measured (testkit
  1116-movingclick-probe, default and experimental Grim, sprinting): pitch-only clean on the ground and in the air for a
  lever and a stand ahead, and the clicks act; the look the walk already has is clean; a yaw change with keys held is
  Simulation (Grim walks the input along the packet yaw); the references' same-spot PosRot form while sprinting gets the
  interact CANCELLED and draws Simulation and TickTimer (plus BadPacketsV / PacketOrderO on experimental); the no-look
  click ACTS (lever flips, the stand's interact arrives), draws only RotationPlace / Hitboxes and no setback. Pitch-only
  covers only targets about dead ahead (within ~0.3 blocks of the walk line); a lever beside a run gets step 4. The AP3
  finder plans nothing for auras (killer560s-mod-logs/ap3finder-1112/owner-s3-1116/AURA-LOOK-FINDINGS.md sections 3-4).
  By hand the same: TurnFirst never turns the body while a movement key or jump is held; standing with no keys it may.
  Testkit 1116-ap3aura-* and 1115-ap3-leverturn-* / 1116-leverfreeze-* / 1115-ap3-leveralways-* assert the aura-on and
  aura-off walks move the same (positions, keys, sprint commands, yaw on keys ticks) tick for tick, and accept only
  RotationPlace / Hitboxes and only behind a logged no-look click.
- **REMOVED by ap3auralook-1116 (no aura changes the walk; `offWalk` is gone). History:** Lever Aura may bend the walk for a lever beside the run (leverap3-1109). With only the three walk-keyed yaws, an S2
  lever 2-4 blocks to the side of an HEE2 -> EE3 run never got its click: Lever Aura logged "turning body to lever ...
  first" every tick until out of range. `TurnFirst.offWalk()` (Lever Aura only) then tries yaws within 30 degrees of the
  lever, scored by the bend from the nearest whole 45-degree key step (`Ap3Executor.offWalkYaw`, the walk yaw; NaN while a
  jump is due or armed), keeping W on the ground so the sprint stays. The bend lasts the click's two ticks; AP3's held keys
  are re-picked at that yaw (`nearestKey8`). On a jump tick AP3 faces the walk whatever turn is out (the sprint-jump boost
  goes along the facing; a lever turn on the platform jump threw him into the lava), and the click turns again after.
- **SUPERSEDED by ap3auralook-1116 (no turn-only flick any more; an activated lever gets nothing, `turnOnlyThisTick` and
  `turnedThisPass` are gone). History:** An already activated lever still turned the body while AP3 ran (ap3leverturn-1115). A route is planned with both S2
  levers off, so its keys include each lever's turn; on a retry with the lever already on, no turn meant WD+sprint instead
  of SD and the walk drifted off the route. Lever Aura now gives an activated lever on a running AP3 route the same flick
  (gate, cooldown, TurnFirst turn and hand-back) with no use_block, and AP3 reads that tick as a flick tick
  (`LeverAuraFeature.turnOnlyThisTick`). Testkit 1115-ap3-leverturn-states / -same-use compare both lever states on the wire.
  ap3leveralways-1115: the turn is the same for every state of the lever. AP3 has no lever node; the only levers a route flicks
  are the two S2 section levers (Lever Aura). A lever already on because AP3 itself flicked it earlier in the run (a retry
  without a new run) turns again too, once per pass (`turnedThisPass`, emptied when AP3 stops), no click. The Lights device
  levers are the Lights Device's and untouched. Testkit 1115-ap3-leveralways-retry / -retry-same-use.
- **Lever reach, measured (leverbest-1112, testkit 1112-boss-lever-reach-probe, GrimAC 2.3.74 default AND experimental,
  same numbers).** What counts is where the click's look ENTERS the lever's full block, measured from the real eye (feet +
  1.62 standing, 1.27 sneaking), along a ray that really hits the lever's small outline. Hand flicks from feet west of the
  low S2 floor lever 27,124,127 along the best such ray: entry 4.40 / 4.45 / 4.48 / 4.50 / 4.52 / 4.55 / 4.60 clean, 4.70
  two RotationPlace flags (the lever still toggles; the vanilla server only wants the block within 5.5). The outline
  itself was hit 5.1-5.4 away, so the outline distance and the box distance are not the rule. Aiming at the outline's
  middle enters the block about 0.05-0.17 later than the best spot. Lever Aura (`BlockHits.best`) aims at the outline point
  whose ray enters the block soonest and flicks only while that entry is within 4.5 (`blockInteractionRange`), leaving
  ~0.1 of the measured margin for lag. RULE FOR A ROUTE SEARCH: a lever node is flickable when min over outline-hitting
  rays from the true eye of the full-block entry distance is <= 4.5 (no Full Block). With Secrets' Full Block lever shape
  the client's ray hits the cube itself, so eye-to-nearest-cube-point <= 4.5 is enough for a hand click, as long as the
  look the server has is that ray. His sim flick of 13:14:03 (feet 22.87,124.41,129.36, box 4.47) was a Full Block click:
  the real outline's best ray enters at 4.575 there (middle aim 4.734), so Lever Aura holds it; a hand click along that
  ray is clean on Grim (4.575 < 4.60) but no vanilla client can make it without Full Block (outline 5.2+ away, pick range
  4.5). Freeze State's frozen look 60.10/32.36 with that cube hit drew RotationPlace on both configs: the sim's vanilla
  server has no look check, so a sim flick proves nothing about Grim.
- **#34 on main 3011406a (2026-10-27).** (1) The "no stepping down unless the point is lower" rule stranded an align that
  had to cross a stair's low half: his 09:25:55 Fast Align #34 started on the low half, stepped up, then refused every
  press for 50 ticks at rest 0.78 from the point. A press may now cross a lower floor down to start - 0.5 when the fall
  onto it (3 air ticks, velocity x 0.91, no push) stays over floor; at rest with the plan refused, a sneak-held step toward
  the point goes first. (2) RUN #33's line passes 1.4-1.9 blocks beside #34's 1x1 box and never enters it, so the run
  went on to the floor's edge (testkit 1027-ap3-s2ee3-run-* on the shipped jar: every entry fell 56 blocks). A held walk
  that passes within 2.5 of the route's next place (the next walk/align/stop/path/leap/terminal, skipping looks, uses,
  booms and blink nodes) and is getting farther away begins that align (or, since the afternoon, hands the hold to that
  walk / run). The held-walk edge stop that came with it is OFF for good (owner: runs may walk off ledges; see the entry
  above): only aligns keep a ledge rule.
- **The `close` suffix (2026-10-27).** Any node; saved as "termClose" (the old "close" key of the 2026-10-06-removed gate
  stays unread so stale flags do not wake up). Held by the leapcounter: gate (only aligns run, a left click skips) until a
  container whose title `terminals/TerminalType.match` accepts goes from open to closed after the node was reached - a
  terminal finished while he stood in the box before the node's turn counts. While it holds, a terminal screen does not
  stop AP3 (screenAllowed).
- **`sectiondone:<n>` (2026-10-27).** Any node; saved as "sectionDone" (1-4). Held by the leapcounter: gate until
  `leveraura.P3SectionTracker.sectionDone(n)`: the tracker's section is past n, or it is n and its last "(n/m)" line read
  n == m. No position check (his "any section not just the one I am actively standing in"). The tracker clears its count
  on every section change, so a finished S1 count cannot answer for S2; it resets on Goldor's line and a world change, and
  reads only F7/M7 lines whose name group is `[A-Za-z0-9_]{1,16}` (a forged "[VIP] Bob: a activated a terminal! (7/7)"
  does nothing - testkit 1027-ap3-section-s1..s4).
- **`phase` (ap3phasewait-1204, killer560 12-04: "only work after a phase finishes ... any phase").** Any node, default off; saved as "phaseWait" (true only); `/ap3 add <type> phase` (also `afterphase`, `phasewait`); node editor row "After next phase". Held by the leapcounter gate like `sectiondone`: when he reaches the node it records how many phases are finished (`Ap3Executor.phasesFinished()`: P3 sections 1-4 done plus `MaxorCrystalsFeature.phasesDone()`) and holds until that number RISES, any one phase; one already finished before he arrived does not count. Exception (s4broken-1205): a node inside a P3 section box (`P3NavFeature.sectionAt`) whose section has already begun when he reaches it (`P3SectionTracker.section()` >= it) does not wait at all, since the section before it is over (a sim started at S4, or a late arrival, held on his node 197 for good). Aligns still fire while it waits (leapcounter behavior, unlike `crystals:`); a left click skips; test mode skips it. His S4 node 197 (RUN 60.1,116,50.6) carries it. Testkit 1204-ap3-phasewait-*, sim 1204-sim-s4-phasewait.
- **`crystals:<1|2>` (2026-11-09, count changed 11-16).** Any node; saved as "crystalWait". Held by the leapcounter: gate until that many Maxor crystal PHASES are done this run (`MaxorCrystalsFeature.phasesDone()`, one per "2/2 Energy Crystals are now active!" line, anchored; an End Crystal entity near him counts for nothing). (His crystal pad is a Run, 0.5 wide, with the Run nodes #289-#293 behind it; proven by testkit 1204-ap3-crystalgate-292, which fails without the `crystalsOk` guard in `nextToBegin`.) A left click skips. While the wait is unmet NOTHING runs behind it, aligns included (ap3crystalgate-1204: a Fast Align behind it walked him off the pad); his own movement key still drops the gate (stop "you moved").
- **Left click on a wait (2026-10-27).** His 09:22:39 log: leapcounter #37 held, he opened chat, "dropped (a screen
  opened)", and the node - he was standing in its box - could not fire again until he walked off and back on; a click had
  no gate to skip. A screen no longer stops AP3 while the only thing running is a gate (gateOnlyWaiting), and a stop that
  does drop a gate remembers it: a left click while he still stands in its box fires it (takeDroppedGateClick). The click
  is taken at START by consumeClick, so no swing or dig goes out (testkit 1027-ap3-gate-click-repeat).
- **Held walk edge stop (2026-10-27, now OFF).** It looked 2.2 v + 0.35 ahead and exempted jump / edge walks, but it read
  a gap a run crosses as "no floor" and jiggled him at the edge; the owner ruled runs may walk off ledges, so
  `WALK_EDGE_STOP` is false and stays false.
- **Charge, release and run in one block (2026-10-27).** Co-located nodes are ordered by type priority (charge 4, run 6,
  release 7), not by the order they were added, so all six orders behave the same (testkit 1027-ap3-blink-combo-*). The
  charge freezes him the tick after his first END in the box. But it finishes inside tickNode, after that END's
  fireInstant and begin, so the Run and the Release used to wait a whole real tick (he walked 0.28 between the full bank
  and the shot). A charge that finishes now gives the queue a second pass in the same END (chargeDoneThisTick): the Run
  sets the hold, the Release asks for the shot along it, and the shot fires at the next tick start.
- **No step-up on the first moving tick from rest (2026-10-27, GrimAC Simulation on #34's half-low start).** At rest the
  client sends no position packets, so GrimAC checks the first moving tick as a possibly skipped tick (consoledebug
  "t-0.03-t"). It passes on uncertainty, but GrimAC's own guess of that tick neither stepped up nor moved the full press
  (P -0.050 0.0004 -0.414 vs A -0.151 0.5 -0.414), so the next tick starts from the wrong velocity: Simulation 0.43-0.53,
  17 of 24 runs. It was not the sneak (dropping it left 14 of 24). Now, at rest, a press whose first move would hit a
  higher floor (box moved one tick at the same y collides) is swapped for the nearest key whose first move does not;
  the step-up then comes on a tick GrimAC sees whole and predicts exactly (O 1e-15). 24 of 24 clean (1027-ap3-lowrep).
  Get GrimAC's own numbers with `grim consoledebug <player>` from the test server console (toggle; P/A/O per tick in the
  server log) before guessing at a Simulation flag.
- **Only a LEAP pulls him into an align, and nodes fire only from their own boxes** (killer560, 2026-10-27: "only have
  leaps pull me to aligns not the others"; "something you just did changed some of my run nodes and dont do that").
  The pass-beside takeover (a run near the next run/align hands over) and the Blink-release / plain-teleport landing
  pull are OFF (`PASS_BESIDE_TAKEOVER = false`). A leap is Hypixel's "You have teleported to" line or a landing within
  1.5 of another player (p3sim prints no line). The paragraph below is the history.
- **What pulls him into an align (2026-10-27, his 15:11 live #34).** (1) A held walk passing within 2.5 of its route's
  next align (any align type) and moving away begins it; passing beside its next WALK / RUN hands the hold to that node
  (a lead-in that missed RUN #33's 1x1 box ran on past #34). (2) For 5 ticks after a leap, a teleport or the end of a
  Blink release's shot, an align he is beside (2.5, within a block of its height, not in its box, not on its point)
  begins (alignBeside). (3) A BOOM whose use has gone out and is only waiting to see its gate break gives way to a queued
  align: the gate check carries on in the background, is logged and said, and stops nothing. In his log #34 sat queued
  behind boom #39's 40-tick wait, and the boom's "superboom didn't break anything" stopped AP3 and dropped #34
  (15:11:04, 15:11:40). (4) A Blink Charge about to start (no bank, no freeze yet) with an unfinished align beside it, or
  whose box he stands in off its point, sends that align first and queues behind it, once per align per run (owner: "for
  blink make sure the align takes priority over it charging"). Testkit 1027-ap3-live34-*: all six fail on live-blink
  e5d9a683 and pass on 531e0e83.

- **A BOOM beside a P3 gate watches only that gate (ee3boomcheck-1124).** His 11-24 sim EE3 runs: the boom confirmed on any block change in a 5x5x5 cube around its hit, and Breaker Aura's picks (19,125-126,123) sat in that cube, so with gate 2 already down (the sim keeps a blown gate after a /tpto practice teleport, as a teammate's boom does on Hypixel) two tries read "the gate broke" and one waited 40 ticks and stopped AP3 "superboom didn't break anything". Now a boom within 6 blocks of a gate box (`BossGates.near(pos, 6)`) snapshots only that gate's arch (`BossGates.arch`, what the sim's blow and Hypixel's remove) or takes the gate chat line, and a gate already blown (no arch, or the section tracker heard the line in that gate's section) skips the BOOM with one chat line. Other booms keep the cube. Testkit 1124-boss-ee3boom-{gatedown,breakerdig,gateup}.
- **A BOOM's tap that goes out late is still checked (ee3sim-boom-wall-1124).** armAct sets the boom to DO at END and the tap
  goes at the next START only if ActionGate gives it that tick; finishAct (END, before tickNode) then moves it to CONFIRM.
  tickBoom had no DO case (`default -> finishNode()`), so a tap held back one tick or more (a teleport/leap settle, another
  actor's turn) ended the node at the next END, the tap went out afterwards with `node != activeNode`, and the gate was
  never checked: no "the gate broke", no "nothing broke" (testkit 1124-boss-ee3boom-breakerdig/gateup, tap 5 ticks after the
  turn; executor activeNode=null from then on). DO now waits for finishAct (which fails it after SWAP_TIMEOUT).

- **Term Aura stops him; a Stop / Term Aura fires once per entry (2026-11-01, branch ap3-stop-1101).** Owner: "make it so
  a termaura node will make you stop as well just like a stop node" and "if i hit a stop node and stay in it dont have it
  keep overriding other nodes it should fire once then not work again till i reenter it". TERM_AURA is now in
  `keepsHold() == false` (ends the walk, owns the movement like STOP) and, once its click part is over (opened, gave up, or
  nothing in range), it brakes through `tickStop` (`termAuraClickDone`); the click itself goes out unchanged while he
  slows. `Ap3Executor.stopSpent` holds every STOP / TERM_AURA that BEGAN during his current stay in its box: `trigger`
  refuses it from any path (edge detector, a re-arm on arrival, a route hand-over), `tick` drops it the first END he is
  outside the box, and it empties in a new world. In the plain case the edge detector already gave once per entry (the
  base jar passes 1101-ap3-stop-once-reenter too), so the set only closes the re-arm paths; the owner's exact repro was
  not in any log. Testkit 1101-ap3-stop-once-reenter, 1101-ap3-termaura-once-reenter, 1101-boss-ap3-termaura-run; the
  63-ap3-hold-term-aura expectation is now "run ENDED".
- Stopwatch timing (ap3sw-1110, killer560: "stopwatches shouldnt fire while align is working ... running onto one as the end stopwatch it should fire the tick it hits it"): a STOPWATCH node fires in the client tick its box is entered (the scan runs, then `fireInstant`, same tick), also while his movement keys are down (it used to wait in `unfired` until he let go, like any non-align node). If an ALIGN / FAST_ALIGN / AXIS_ALIGN that is active or queued shares its block (either box holds the other's center) it waits in `Ap3Executor.swHeld` and fires in the tick that align finishes (`releaseStopwatches`, called again right after `tickNode`). t0 and the reported time are both wall-clock `System.currentTimeMillis()` read in the firing tick (the same clock as the Stopwatch HUD); no tick counting. A stopwatch is still locked out for 1 s after it fired. Testkit 1110-ap3-stopwatch-align / -touch.
- Edge Jump over a stair's low half (ap3-edge-nojump-0101): a 0.5 deep tread with a drop behind it is crossed in one
  tick at speed, so the half step alone never proves a step: off his own floor, it is the edge when two more moves leave
  nothing within 1.0 below.
- Edge Jump at a full run (ap3strafe-1110): the coyote tick (`leavesGroundNextTick`) can land up to a whole move (1.5
  blocks at the test's speed) past the edge, so the jump's start drifts with the phase of the run. On the EE3 route,
  45 Degree Strafe put him 0.3 further along, and the coyote jump from the stairs at x 40 started at x 38.80. Its jump
  tick ran into the step at x 36, the step-up cancelled the jump, he ran on at y 131, skipped node 22 (a 1x1 box crossed
  at 1.6 blocks a tick) and walked into the lava. `edgeNearerNow` now jumps one tick sooner when half of the next
  move (velocity plus the ground push) already clears the edge, so the jump starts on whichever grounded tick is nearer
  the edge. With strafe off the route still jumps on the coyote tick. AP3 boxes are tested only at end-of-tick
  positions, so a 1x1 box at a run is hit by luck; give a route's run boxes at least the move length.
- Dungeonbreaker charges (owner-confirmed 2026-11-23, killer560 answered "Yes"): 20 charges, one back every 10 ticks while
  below 20 (CORRECTED 2026-12-02 from his own logger sessions: that is the rate ALONE, +2 every 1000 ms; in a party 16-20
  charges are back 2.3-3.4 s after the first dig, about 6 a second, and the sim and planner budgets use that), one charge per block. A route whose picks need more than that is INVALID, not slower: the EE3 route r22m (29
  picks) spent 11 at the start, ran dry at model t67 / live t70 and stood ~14 ticks at 19.3,113,122.3 waiting for a charge,
  then died in lava under a same-tick swap (testkit 1109-boss-ee3route-same-swap, whose fake Breaker budget is right). The
  AP3 finder (killer560s-mod-logs/ap3finder-1112, class folder outR25 since breakercharges-1123) kills a planned state the
  tick a listed pick is in reach with no charge left (death `dryPick`), so no searched route can count on a recharge.
- The Autostep Talisman (step height 1.0, back to 0.6 while sneaking) climbs the one-block walls a route runs along as a
  guide: the S3 lever jump of 12-01 walked up the wall at x2.3 z63.9 and died in lava, and the S4 lava-pit release changes
  too. A route is checked with the finder at `-Dphys.step=1.0` and the sim route job option `autostep 1`; the S3 tail of
  12-12 holds with and without it. The Gravity Talisman (0.2) breaks every lava section until each is searched again.

## Built-in routes

A route bundled with the mod is a JSON in `src/main/resources/assets/killer560smod/ap3-routes/` plus one line (its file name) in `index.txt` there. `Ap3Store.seedBuiltinRoutes` copies each into the AP3 folder once per name: it never overwrites a player file, and the names it has handled are kept in `seeded.txt` in that folder, so a deleted route stays deleted. File names must pass `validateConfigName` (no parentheses, 40 characters), so "S1 to SS optimized.json".
- Held walks that drop or reach an align (leverjump-strafe-1111, EE3 route with 45 Degree Strafe ON): Strafe reaches each
  edge a hair sooner, so its falls landed on a platform's corner or beside it. Now (a) on a jump tick toward a lower next
  node the facing (up to 60 degrees off the walk; the 0.2 sprint boost is the only big push) and in the air the push (up to
  30) is chosen by simulating vanilla's fall and scoring how many of 25 footprint points land on a real collision floor at
  that node's height (`bestSteer`/`fallScore`; the platform is not the node's box); (b) on the ground he walks AT the next
  node when he stands a full step below his own node's level (fell onto a stair's low half) and it is a step up, or when the
  next node is an align point (the walk into it, from wherever he landed); (c) the edge-jump tests treat a floor up to 0.5
  below as ground (`EDGE_DROP`), so a stair half step is not an edge. Do not aim at the next node on every level stretch or
  whenever the floor thins: both broke the route start (wall at t41, lever unpowered). The step aim with a 0.05 gate fired on
  node 19's ordinary stair climb and moved Strafe OFF's node 24 jump 0.2 blocks, short of node 25: any steer must leave the
  recorded line alone when he is on it. Testkit 500-boss-session:,1109-boss-ee3route-grim with KM_EE3_STRAFE45=1/0, default
  and experimental Grim.
- Stale walk-into-align aim (ee3-r35b-earlydig-1125): (b)'s aim is held while the Fast Align's approach search runs, but the
  hold checked only that the search was running, so on the first tick in its reach (the search starts in scanBoxes, before
  the hold) it returned whatever `toAlignAim` an earlier approach had left: r35b's RUN #66 walked at 100.05 (body 145.05,
  W+A) where #67 lay at 155.95, 56 degrees off for two ticks, and fell into the pit at EE3 on every run. It looked like an
  early Breaker dig because the pick 2,108,107 came in reach that same tick; the testkit's Breaker is modeled (the mod sends
  no dig). Now the aim is held only when it was taken for that same align on the tick before. Found by logging yaw, keys,
  holdNode and toAlignAim after each END step; trace 1112-boss-ap3trace against the finder plan, route case
  500-boss-session:,1109-boss-ee3route with KM_EE3_DIR=cs-r35b.
- Term Aura node retry (ap3termdouble-1115): the retry gap after a click was a fixed 2 ticks, so on a slow round trip the second click was armed before the first terminal window arrived (S4 sim trace: clicks at tick 31 and 35, window opens 34 and 36, then "Stopped: a screen opened"); the second open replaced the screen and `termAuraScreenOpen` lost it. The gap is now `termAuraRetryTicks()` (`placedGraceTicks() + 4`; +2 still let the retry turn the body before a 4-tick open landed), kept by a new run started inside the wait (`termAuraSentTick` survives `stop()`). His attack queued while the body is turned to the stand is held (`holdHisHand`) until the body is given back: GrimAC judges the hit by that tick's turned look (Hitboxes). Testkit 500-boss-session:,1115-ap3-termdouble (+ -again/-use/-attack/-swap/-tp/-click), Hx `boss.term.config openDelay` delays the window open. A test that teleports him out of a node box and back in reads as a leap to AP3 (stops "you leapt"); restart a route in place with new node objects instead.
- Queued movers after an align (ap3setback-1116, killer560 2026-11-16: "it put me backwards"): a WALK / RUN queued while an align owns movement is NOT dequeued when he leaves its box, and when the align ends every queued mover fires in order, so the LAST one sets the walk direction. His 11:03:07 run: Fast Align #36 crossed WALK #37 and RUN #38, both queued, and RUN #38 (left behind) drove him from the align point into the wall and a fall. Now a queued WALK / RUN he no longer stands in gives way to a queued, ungated mover he does stand in (`Ap3Executor.moverHeIsIn`, the `firedIn` mover of the same pass), with a "dropped: it waited while you left its box" log line. The other setbacks of that session (RUN #39 at 58.1,138.7 refused 2 of 7 passes, each with a two-dig Burst Multi Break in the same tick; RUN #66 once under a 152 ms stall, once with nothing seen) are not proven ours: private branch ee3live-log-1116 adds ms to SEND move / SERVER POS and a PING line to decide them. Testkit 63-ap3-session:,1116-ap3-mover. Two things the test taught: movers of one priority sit in the queue in ENTRY order, so only a mover entered after the one he ends in can win on the old code; and a Fast Align's planner lands exactly (no overshoot), and of two WALK / RUN boxes he is in, the one he is less centered in waits in `moverDeferred` and is never queued (`edgeFraction`), so a test box must be the more centered one when he enters it. EE3 on Hypixel (same session, Brute Combined nwsj1): with the high lever 23,132,138 already activated, Lever Aura still turns his body while AP3 runs ("same turn, no click"), so the planned SD turn at plan t27-t28 happened exactly and every run without a setback followed show-rsj1's plan to t81 within 0.006 blocks.
- Movers BEFORE the align (ap3-eeend-jitter-1201, killer560 2026-12-01: "it kind of starts throwing me backwards and forwards instead of actually having me aligned"): his EE3 end entered Fast Align #118 through its 2x2 box and crossed RUN #116 during the align; #116 stayed queued, fired when the align landed (no other mover to give way to), and its walk, steered back at the align point by `fallSteer` (toAlign when over 0.5 off), flipped the camera 106.88 / 16.88 and the keys WD / WA every tick, 0.5 blocks back and forth. Now `finishNode` drops every queued WALK / RUN that comes before the finished align in the chain (`dropMoversBefore`, log "dropped: crossed on the way into align"); movers after it still fire. Testkit 63-ap3-session:,1201-ap3-align-end-still,1201-ap3-align-end-s3.
- Aimed Breaker Aura under an AP3 held walk (s3walk-1201, 12-01): BreakerAim put the camera's view yaw (ViewFreeze) on the body every tick and allowed an "urgent" off-walk look, so AP3 re-picked keys for a turned body and the S3 walk bent up to 0.33 blocks sideways past the low lever. While `TurnFirst.yawConstraint()` is set (only AP3's held walk registers it) BreakerAim keeps the walk's yaw and never takes a free look; a pick off the walk waits. Case 1201-sim-s3-realbreaker-autocharge then steers back to side 0.000 but still fails: it needs Auto Charge in the boss, which origin's 6c3fdf8b5 forbids (Auto Charge never charges in a boss), so it must charge with the Charge key instead.
- S3 "runs around at the terminal" (s3walk-1201): the to-and-fro is the route's own RUN nodes 153-161 of Brute Combined (planned by the finder, 9 ticks from the landing to the Term Aura box). The mod follows them tick-exact (his 23:20:12 run: landing T30, box T39, terminal opened T42, 0 ticks off the plan). The finder's own align probe clicks the terminal at T46, so the shuffle is the faster plan; shortening it is finder work, never a hand edit of his file.
- **S3 low lever 2,122,55 missed (s3lowlever-1202, his 12-01 sim runs).** It is in reach for about three ticks (4.18, 4.15, then 4.55 out). Secret Aura's click delay is REAL time (100 ms default, `firstSeenMs`), so it ate two of the three and the click met the next tick's out-of-reach distance. A boss lever clicked while an AP3 route runs now skips both the first-seen delay and the global click cooldown (`SecretAuraFeature`, `ap3Running`); ActionGate (one interaction a tick) and the attempt retry still pace it. Testkit 1202-sim-s3-lowlever (delay 250 ms, fails on the old code). With the buffer up a no-look click is canceled by Grim, so TurnFirst holds it unless a pitch-only look along the walk yaw strikes the lever cube; that look is asked on the first in-range tick and the click goes the tick after, which is why the lost delay ticks matter. When no pitch along the walk's yaw crosses the lever (the walk bears 30+ degrees off) nothing clean exists (an aura never changes yaw): the route has to bear on the lever at that tick.
- **A Leap node waits for a held-back section lever click (s4nodes-1206).** AP3 ticks at END, the lever auras at START. A lever click refused by ActionGate at START (his own queued click, a position packet, a GUI click just before, a yield to a higher actor) left the tick free for the Leap node's PREP at END: the leap went and the lever was never flipped; and once PREP had asked the gate, the aura yielded its next tick to ROUTE as well. Now Secret Aura (boss levers) and Lever Aura call `LeverAuraFeature.noteLeverHeld()` when a lever in reach is refused by the gate or waits for its turn, and `Ap3Executor.tickLeap` PREP stands back without asking the gate while `leverHeld()` is true, at most `LEAP_LEVER_WAIT` (10) ticks per Leap node (log "a section lever click is waiting, it goes first"). No two P3 levers are within one reach (12+ blocks apart), so one lever at a time is all there is to wait for. With No Rotate the order is lever tick N, leap N+1 at the earliest (ROUTE is refused in the lever's own tick). Testkit 500-boss-session:,1222-ap3-leaplever-secret (+ -leveraura, -rotate): his attack click every tick holds the aura (SameTick ATTACK), the leap is armed under it, and the lever click must reach the wire before the leap's use; fails on the old code (the leap's use goes first).
