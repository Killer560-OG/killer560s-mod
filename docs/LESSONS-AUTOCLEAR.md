# Interactive Map trips, Auto Secret and Auto Clear lessons

The map's planner and executor (`ClearExecutor`) at run time, Auto Secret's room order and waits, and Auto Clear. Part
of the automation lessons: [LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md) (Auto Clear kill speed and Key rooms are
there); Auto Routes is in [LESSONS-ROUTES.md](LESSONS-ROUTES.md); the sim's side of the path search is in
[SIM-MAP.md](SIM-MAP.md). Problem, then fix; verified only.

## The floor graph and the planner

- **The floor graph (`WarpGraph`) is used only from the Interactive Map's planner thread.** Auto Routes' path planner ran
  `findDungeonPath` on its own thread while the warm-up ran on `killer560smod-etherplanner`; two threads in
  `WarpGraph.node` pushed the node count past its 1024-long arrays without growing them, and every later node threw AIOOBE
  one index higher until the world changed (96-ar). Submit through `ClearExecutor.onPlanner`; `graphFor` throws if called
  elsewhere.
- **Anything else on the planner thread delays every trip.** Auto Secret's room-order trip searches ran in front of a real
  trip: on a cold graph one search took 1197 ms and the trip's first warp went 1865 ms after it was asked for (144).
  `RoomTour` skips its searches while a trip search waits (`ClearExecutor.tripSearchWaiting`) or the graph is not warm
  (`EtherwarpPathfinder.graphWarm`), and a trip whose path is being planned ahead waits for that search instead of
  queueing a second one behind it.
- **Hypixel's dungeon HAS a roof you can land on.** `TeleportUtils.underCover` and the floor graph's landing rule refused
  open-sky landings only in the sim, on the belief that a real floor is solid rock; an F5 Interactive Map path stood him at
  y 100 on the corner of four rooms. The rule applies everywhere since 67ce488a (testkit 363-logic-roof-cover).
- **A door's frame is a low roof** (ac-outside-map-1223, Dragon to Basement). Between two rooms only door frames stand (opening
  y 69-72, top block y 73, open sky above), so the free band up to y 75 let every chooser land on a door's top, in the closed slit
  between the rooms: a ray into the opening that hits the UNDERSIDE of the top block lands on top of it. On a line between tiles
  (`DungeonLayout.betweenTiles`) only the doorway's floor is free now. One rule, `TeleportUtils.covered`, for every chooser: go
  through `standable` / `landable`, `insideTest` for a burst, or the floor graph. Over all 134 captures it loses 0 of 306,257 inside
  landings. A recorded route node is an exact goal and is never asked.
- A way-out check with no answer is not a yes: `exitOut` holds the blocks proved to have one. The way has to lead back to a block an
  etherwarp lands on (`TeleportUtils.standBlock`): on a carpet or slab his feet are in that block's own cell, and the block under it
  is no landing, which switched every check of the run off.
- Outside the rooms no failed trip is its target's fault: the planner refuses with `EtherwarpPathfinder.OUTSIDE`, the clear holds
  and counts nothing, and its skips are forgotten once he is back inside.
  A way in with no plan on to the goal is flown alone (`ClearExecutor.lastTripWayInOnly`): no arrival, nothing counted,
  planned again from inside.
- **The floor graph's warp count is an upper bound, not the fewest.** Its 2x2 buckets, 18 aim points and early-blocked
  refusals missed a route with fewer warps on 21 of 180 bench path pairs. Anything that must be minimal goes through
  `ExactWarpSearch` (via `EtherwarpPathfinder.findOptimalPath`), which proves it - see "Fewest warps, proved" in
  [SIM-MAP.md](SIM-MAP.md).
- **The floor graph's height band must reach under the floor** (his Altar #9 -> #10). Every planner search took landings
  only from floor - 20, and Altar's lower level is 26 below the floor, so the exact search's empty first backward layer read
  as "no route (proved)". The band starts at Hypixel's y 0 (floor - 69, `EtherwarpPathfinder.graphMinY`); testkit 941
  plans 2 warps and flies them.
- **"No route (proved)" was followed by a plan anyway** (testkit 634, Scaffolding #12/#17/#36). The goal sat in a 5x5 floor
  pocket no warp from outside reaches (testkit 947's server-side closure: 24 landings reach the goal, none reachable from
  the start); the exact search proved that, then `planFloor`'s fallbacks (the floor graph's NEAR landing, the room-by-room
  planner's "near") returned a chain ending on a stair 4 blocks up, which `RoutePathPlanner.save` stored as the pair. A
  path node's plan is now checked hop by hop to end ON the block (`planFloor`, `onBlock` only) and refused otherwise, with
  the reason in chat; the map's tile and near clicks are unchanged.
- **Background floor-graph work must use FloorGraphs' own "knows the floor" rule, not `warmedOnce`.** The sim's full graph
  warms once on the ~250 landings of the sealed entrance before GO. TripCache read "full graph warmed once and not warm" as
  "a search would finish a re-warm first" and waited for the whole floor's warm-up: phase 1 ready 7.9-12.2 s after the gate
  opened (147). A press in that state plans on the QUICK graph (`FloorGraphs.KNOWN_RATIO`), so
  `EtherwarpPathfinder.searchReady` asks the same: 2.4-3.7 s on a loaded machine, most of it the quick graph's warm-up.
- **A precomputed trip planned on the quick floor graph is not flown once the full graph is warm** (fps-fix-1016): a press
  in the second after the full graph warmed flew 15 warps where the full graph's fresh plan took 11 (147, 2 of 2 runs).
  `Entry.outgrown()` makes the press search (a few ms on the warm graph) and the cache replan those trips first, outside
  the quiet gate.
- **A check that reads the client's chunks disagrees with a planner that reads LevelEtherGrid** wherever the client has no
  chunk (the sim's server mirror fills those columns for the planner). Far trips at a floor's start hit it: the plan
  validator refused every Ice Fill plan and the recorded-spot check sent the trip to the wrong block (fullclear-1016 runs
  036/038). Both ask the planner's grid when the client has no answer (52d1e614). A trip that never names its `target`
  cannot give up: Ice Fill looped for 480 s on "trip to null" (9a151f5b).
- **A dungeon trip's length is not its straight distance.** Two rooms 45 blocks apart were 13 etherwarps apart by the floor
  graph (the walls send a trip round by the doors), and one 115 blocks away was 4 (145). `RoomTour` uses the planner's own
  warp counts, and its fallback estimate takes the larger of the straight line and 2 warps per room on the map's path.

## Trips

- **A server correction can land between a map path's search and its first warp** (131-sim-auto-clear
  "correction-plan"). The search takes well under a millisecond, so the teleport packet and the search result are drained
  in the same frame; `ClearExecutor` started the queue from the old spot and replanned as an ordinary failure - no chat
  line, no alarm, and a second one in a click would have STOPPED the path. Same for a packet during the arrival settle
  ("ended N blocks from the planned landing"). Both are corrections: reported, and the goal planned again from where he was
  put without counting against `MAX_REPLANS`. Auto Clear ignored every packet during its trips; it now adds
  `ClearExecutor.serverCorrections()` to its own.
- **Another feature's warp landing is not a correction of the map's trip** (88 alarms in one Ice Fill crossing). A trip
  with every landing answered sits in its arrival settle (or waits to plan again) for ~9 ticks; Auto Ice Fill hopped on the
  first tile inside that window, each 1-block hop read "the server moved you off the last landing", and the replan of the
  old goal dragged him back across the room. `ClearExecutor` counts its own uses against `RightClick.usesSent()`; a moving
  packet another feature's use (last ~2 s) accounts for is that feature's landing: in the settle the trip ends as arrived,
  while planning it is not reported. A move with no use behind it still reports (93-solve-icefill-maptrip asserts both).
- **"Already there" is within five blocks, not on the block.** The map planner calls an exact goal within five blocks
  "already there", so a caller that insists on closer asks again for ever: Auto Clear's wither door required 2.5 blocks
  and, standing 3.6 off, logged a trip and an "Already there" every tick without clicking (131); once a trip to the door
  has finished it clicks from where he stands, and says why if the door is out of reach. Auto Clear's fast trip landed 4.9
  off its stand block in Flags and Mines and asked again every other tick for 16 s: a repeat trip to the same block asks
  for the block itself (`etherPathArrive`), and when that ends off it too the mob is skipped (`AutoClearFeature.tripTo` /
  `tripsCannotReach`).
- **The Interactive Map's arrival settle held every route start ~9 ticks.** Auto Routes stays inert while `ClearExecutor`
  is busy (interlock 5), and a trip stayed busy for its whole post-landing settle, so a start node armed 11 ticks after the
  trip's last warp (146, every room). A start-node warp (`ClearExecutor.etherPathArrive`) ends on the tick the server's
  packet confirms its last landing (`finishArrivalEarly`, asked by Auto Routes at the top of its tick): 2 ticks in the sim.
  Two things the settle had hidden: he is still 0.05 above the block on that tick, so a planned-ahead first warp is aimed
  again from where he is ("Failed from ..."), and `canPath`'s on-ground rule held the next trip a tick or two (gone since
  aclt-airstart-1223, below). And the map's body turn must be handed back before the route turns the
  body for its first action that same tick: left to `ClearExecutor`'s own tick, later in START, it undid the route's turn
  and the warp drew GrimAC BadPacketsJ (62-argrim-imwarp-run).
- **A map trip that sends every hop on the tick it is worked out (`ClearExecutor.sendNow`) loses hops under an unpaired
  block click.** With 1015-sim-clickgap's click primer a hop went while the previous landing was still on its way,
  `RightClick` judged it from the planned spot, the server traced it from the spot before and paired it with the click:
  "warp 5 never landed". Every early-sending trip (planned ahead or precomputed) sends a hop early only while
  `RightClick.unpaired()` is false; otherwise it goes the next tick through `doInteract`'s turn-first check
  (1015-sim-clickgap 3 of 3 runs, 0 hops ignored). The other early senders (Auto Routes' landing-tick warp,
  AutoReposition) only send after the landing is known and already go through `RightClick.mustTurnFirst`.
- **Never gate on a distance equal to the thing measured.** A held hop was aimed again only when he stood `> 0.05` from its
  planned spot, and the settle after a landing IS 0.05: at block tops such as 69, -8 or -40 the double reads 0.0499999, so
  those hops kept the look planned 0.05 higher and landed a block off ("warp N put you 1.0 blocks from where it was aimed",
  1015-sim-clickgap on 26.2 2 runs of 3 on origin; not 26.2-only, 26.3's sim floors just sat at -18). Now `> 0.01`, Auto
  Routes' `REAIM_EPSILON` (clickgap-262-1125).
- **One item use per tick.** `ClearExecutor.onTickStart` has two hop slots, the held hop's (`doInteract` first thing) and a
  precomputed/planned-ahead queue's `sendNow` slot after `handleQueue`. A first hop held behind an unpaired block click
  went from the first slot with its block half, which paired the click, so the `!unpaired()` guard on the second slot let
  the next hop out in the same tick: two `use_item` with two looks before one movement packet, GrimAC BadPacketsJ, and two
  teleports answered together (62-argrim-autopilot, about one run in seven). Bisected to 04dfc9c5 (the unpaired guard).
  `doInteract` holds a hop while `RightClick.itemUsesSent()` moved since the tick began. Testkit 62-argrim-1016-oneuse
  reproduces it every run. The "Simulation 5.99" in that session's console is the positive control's own flag.
- A trap route that ends at the trap room's edge is not out of it for the next warp. Auto Trap stopped the route the moment
  `roomAtWorld` left the trap, about a block and a half out; Auto Secret's planned-ahead warp went at once and the sim's
  server answered "No abilities in a trap room" (142's trap case). Auto Trap counts him out 2.5 blocks past the edge
  (`AutoTrap.LEAVE_MARGIN`); the route's walk carries him there.
- Auto Clear logged "etherwarp toward" before `startTrip`, which only turns the body back on that tick (Phase.RELEASE) and
  comes through again the next, so one trip was logged twice (131 case 9). It logs once the trip is really under way.

## Auto Secret

- **Auto Secret's room order** is the least travel through every room (`LeastWarpSearch`, one place for the choice and the
  plan-ahead); there is no setting for it. The value-weighted `TourPlanner.plan` is Dungeon Autopilot's alone. The room on the near side
  of the blood door (`AutoSecretFeature.preBloodRoom`: the door cell's two neighbors, the one that is not the blood room) is,
  with Save Room Before Blood on (`savedRoom`), held out of every order while any other room with secrets is left, open or behind a
  door; the endgame takes it just before it would wait on a teammate's door. Dungeon Autopilot holds it for clears, puzzles and
  traps too (`Autopilot.otherWork`) and takes it (`goHeldBack`) before it waits at a door with no key in reach. Off, no order knows
  the room. Testkit 1018-logic-room-order, 1018-sim-autosecret-preblood.
- **The last-node wait** (killer560, 2026-10-15: "it will leave a room before a secret is grabbed and registered"; his Gold,
  Basement and Scaffolding cases). The wait holds the next trip as a queued `ClearExecutor` path, and Secret Aura stood down
  while `ClearExecutor.isBusy()`; the hold also kept the sneak down, and a sneaking right click with the AOTV in hand is the
  AOTV's (`SimAbilities.blockWins`, as Hypixel's 1.8 server). Now the aura acts while the trip is `heldAtStart`, the hold
  lets the sneak up only while an aura click is due (`SecretAuraFeature.clickDue`) and turns the body to the first warp's
  look once it has gone, and a secret the aura has in reach and has not seen taken (or a database item secret by his feet)
  holds the warp until it registers, bounded by `TAKE_TIMEOUT_TICKS` (testkit 147-sim-autosecret-lastsecret). His rule
  (2026-10-20): wait at most 20 ticks, only when a secret is close, else leave at once - the cap is 20 and the old flat
  6-tick wait is gone. That 6-tick wait had hidden that secret chests spawn in only after he has been near them a moment
  (like bats), so at a route's end the aura's scan can see air where the chest will be; `takingHere` also counts a database
  chest in the aura's reach that is not there yet (up to `ITEM_APPEAR_TICKS`, as an item).
- The last-node wait must hold EVERY next step, not only a map trip (acleave-early-1125, killer560 11-25: "it keeps going
  out of rooms before it can finish the route grabbing all the secrets"). Autopilot's clear of the room he is in or one
  next door goes straight to `handToAutoClear`, and a running Auto Clear makes `AutoClearFeature.holdsSecretClicks()` true:
  Secret Aura stops clicking AND `takingHere` reads nothing close, so the wait ended "none close any more" a tick later
  and the clear walked him out (his Carpets, Slime, Slabs, Small Waterfall). Now the clear waits in `clearAfterWait` and
  starts from `tickLeaveWait` the tick the wait lets go. A new step that starts something which gates Secret Aura must
  check `leaveWaitRoom` the same way. Testkit 1125-sim-acleave-clearwait.
- A start node on a block no etherwarp lands on exactly is skipped ("landed, but its start node did not arm"): the
  start-node warp asks for the block itself, the planner logs "the block itself cannot be reached" and flies its NEAR
  landing (up to ~5 blocks off), and the node arms only inside its ring. Seen in testkit 147 when its stand was under a sim
  chest that had not spawned yet (2026-10-26); a recorded route's start, etherwarped onto, does not hit it. Not changed in
  the mod: walking from a near landing onto the node would be a new behavior for him to decide. Since ap-startnode-arm-1129
  the skip comes at once ("landed off its start node - skipped", `AutoRoutesFeature.inStartNodeRing`), not after 40 ticks.
- **A start-node chain that stops bare in the room is not an arrival** (ap-startnode-arm-1129, his Well 11-29 21:53:01): a
  hop whose ray failed from the chain's planned spot ("Failed from ...") ends in `ClearExecutor.cancel()` with
  `lastPathFailed` false and no arrival callback, and the room check called it arrived: 40 ticks, "did not arm", a go-back,
  5.4 s. Auto Secret now judges a START_NODE trip by the start node's ring: off it after a chain with no landing is a failed
  trip, tried again from where he stands. The runorder audit's "go-back / start node not armed" sum also counts go-backs
  after an item-secret await let go (his Quartz Knight and Archway that day); those are not start-node faults.
  Testkit 1130-sim-ap-startnode-short / -off.
- **Deciding the next trip inside the wait overwrote the wait's own count.** `onRouteDone` calls `decide`, which sets
  `routeStartClock`/`routeFoundAtStart` for the NEXT room, and the wait then counted the room it was leaving from that
  room's found count ("every secret counted after 1 tick" with the room still 4/5). The wait keeps the leaving room's own
  (`leaveStartClock`/`leaveFoundAtStart`).
- Auto Clear waits while ANY route runs. A route Auto Secret stopped for stalling re-armed on the node under him a tick
  later, and the clear it had just handed over waited 13 minutes. Every hand-over to Auto Clear goes through
  `AutoRoutesFeature.cancelForInteractiveMap` first, as a map trip does.
- The "every secret found" stop ended runs on the trip to the last uncleared room (the last secret tends to come in then)
  and, before that, at 100% with up to 17 rooms never cleared. It waits for a clear under way and for every mob room, and
  carries on while a puzzle is left (`unfinishedPuzzleLeft`). Older base-jar sim times on such floors are not comparable:
  they skipped the clears.
- Kill Mimic runs outside routes too (Secret Aura's trapped-chest click under Auto Clear), and Auto Secret warped away under
  it; it then fired 51 sceptre uses straight down in the next room. Auto Secret holds for it (`holdForMimic`), and it ends
  once he is 16 blocks from the chest, or when the chest's window has come and no new baby zombie is by it 4 ticks later
  (plus server lag) - Dueces' trapped chest opened as a plain chest and Kill Mimic had fired its whole 5 s timeout at nothing.
- Route data, not code (left as recorded): Redstone Key has no await node within click reach of its key spot (19,66,7)
  (#8 waits for 2: the item and the placing, and the key is never taken under the aura's await-only rule); Golden Oasis
  #1 (start) waits for 1 at the entrance with no secret in reach; Supertall #13 CRYPT sits 1.41 off #20's landing, a step
  he walks by hand. Quiz cadence (waiting at Oruo for the next question) is the 4-12 s "TRAVEL" still at floor start.

## Auto Clear

- Hypixel drops a Spirit Sceptre cast that comes 2-3 ticks after the last use (autopilot-sceptre-run-1127, his 11-27 11:05
  run on the logger's wire record: 4+ ticks apart 41 of 41 drew a bat, 2-3 apart 61 of 142, no cast sound for a dropped
  one, mana never short). Auto Clear's 2-tick fresh presses (made for the Hyperion) wasted 81 of 183 sceptre uses, and 14
  of 46 one-tap trusts went to a cast that never flew. A sceptre press now waits `SCEPTRE_REPEAT_TICKS` = 4, and the sim
  drops a cast under 4 ticks after the caster's last one (`SimSpiritSceptre.droppedCasts`). Count bats on the wire
  (spawn packets), not BatLog's "seen" lines: with several bats in the air it matches bats to the wrong use. Testkit
  1127-sim-acsceptre-pace.
- Learned Room Costs (idea-roomcosts-1124): `RoomClock.end("cleared")` records the room's seconds into `RoomCosts` (shared record `room-costs.json`, last 9 per room name, median read at 3+ clears; 1 s to 300 s only; given-up and left rooms are never recorded). Readers: `estimateSeconds` before the run's first clear and Dungeons Autopilot's CLEAR candidate (its running mean is the fallback). Hop and landing code is untouched. Testkit 1124-logic-roomcosts.
- Generated sim floors have no mobs and clear every room on entry, so an Auto Clear comparison there measures nothing.
  Testkit 1016-sim-fullclear `-PfullclearMobs=N` places starred mobs (seeded by map code) and turns clear-on-entry off;
  `-PfullclearNoTraps=true` keeps trap rooms out (his trap routes do not work yet).
- `AutoClearFeature.estimateClear` prices a clear by its cover count far more than by where he starts (the AOTV range makes
  most first trips one warp), so clear-first vs route-first is nearly always a tie: route first. The time Fastest Total
  saves is the re-entry trips and settles, about 12 s a floor in the sim (8 floors, 2026-10-20).
- **Chest rule** (killer560): `autoclear/ChestClearRule`, fed by `RouteRunMemory.gotSecret`. A mob room's chest grabbed
  under Auto Clear or Auto Secret counts it cleared 3 s on, unless a starred mob is known alive in it (in view then, or in
  view at the chest once he has left: state MOBS_ALIVE, the room stays the uncleared one the map shows); not cleared on the
  map 30 s on, it is returned once (Auto Secret drops it from `clearsDone`). Why the mobs count (ac-ttt-leave-1223): over 237
  logs (11-01 to 12-23) the rule counted 58 rooms the map did not show cleared and 1 of them cleared by itself; on 12-23 Layers
  counted with 26 stars and 9 kills. Testkit 1020-sim-chestclear, 1223-sim-tttgaps-last.
- A held sceptre use sends a bat every 4 ticks, so a second bat is nearly always in the air when the first hits (sim
  flights 5-12 ticks). Counting only mobs that got exactly one bat learned nothing in 131e; a death before the second bat
  could land counts as a one-bat kill (`BatLog.secondLands`).
- The wiki's Guided Bat "follows your aim" (Spirit Sceptre page); the sim's bat flies straight. One-Tap Warp At Once turns
  away while the bat flies, so the sim cannot tell whether it misses on Hypixel; After Impact keeps the aim on the mob
  until the bat is due.
- A room Auto Clear leaves at its last death (`pendingClears`) is out of the next pick's order until the map's clear
  comes in, so the Progress HUD header must count it as done: counting it nowhere read "0% (0/1)" after the first of two
  rooms (testkit 131 hud, 2026-10-25). `publishPlan` adds the pending rooms not still in the order.
- Kill speed and key rooms: see "Auto Clear kill speed" and "Key rooms" in [LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md).
- A sleeping Fel is a starred tag over an INVISIBLE enderman (Hypixel's, per recorded notes; the sim's `SimMobFloor` floors
  copy it): `MobEspFeature.starredMobs` resolves it like any mob, and shooting it does nothing until a player is within 9
  blocks. `AutoClearFeature.approachFel` (2026-11-01) leaves sleepers out of the targets while awake mobs remain, then
  etherwarps inside 7.5 blocks of the nearest and waits for it to show (testkit 1101-sim-mobfloor).
- Waiting at a shut wither door with no key, Auto Clear only looked for keys within 40 blocks (`KEY_SEARCH_RANGE`): the
  key it needed dropped 50 blocks away the tick it set off for the door, and it waited 12 minutes. `keyAnyRange` (2026-11-01)
  takes a Wither Key anywhere in view while a door waits on one (testkit 1101-sim-mobfloor).
- Pockets the etherwarp graph cannot land in or leave (Banners' ledge in the sim, 2026-11-01): a key or a sleeping Fel there
  was left for good after one failed trip, and from inside it the door trip failed four times. Now: up to 3 stands for a key,
  then one forced walk (`walkInsteadOfTrip(..., force)`, up to 32 blocks, whatever the etherwarp estimate); a Fel trip that
  ended out of range walks; a door after a failed trip walks; and at a door with no key a key left earlier gets one more go.
- A key room's single-room clear ends on "room cleared" in the tick its last mob dies, before the key's stand reaches the
  client, so Auto Clear hands back with the key lying there (simmobs2-1101, 1016-sim-fullclear on a mob floor: Multicolored's
  key, then Auto Secret waited at the door it opens for 12 minutes). Auto Secret now picks up a reachable lying Wither Key
  before it waits at a shut wither door, and when none lies anywhere and the door's key room counted as cleared only for its
  chest (ChestClearRule), the come-back falls due at once (`ChestClearRule.returnNow`) so the room is cleared for its key.
- On the Grim arena (62-argrim) the Auto Clear cases leave starred mobs alive (acbat's: the server has no bat). A later case
  that counts on its own mobs only must kill the leftovers first: 62-argrim-1102-acfel saw 5 starred mobs and its Fel was
  woken by a hop kill beside it, so no Fel trip ran (2026-11-02).
- Insta Clear Warning's key rooms are KeyRooms.guards: the room BESIDE a shut door. The sim keys the room before Fairy for
  the wither door after Fairy (Museum > Fairy > Mines), which the map rule never calls a key room, so its insta clear is not
  warned (1102-sim-instaclear, 2026-11-02). Which room holds that key on Hypixel is unknown; left for the owner.
- The sim reports the floor as M7 (`DungeonState.getFloor`, on purpose), so Insta Clear Warning's requeue in the sim is
  /joininstance master_catacombs_floor_seven.
- Dungeon Mob Highlight's Fel Skulls took only a player head or a plain skull; the sim's sleeping Fels wear a wither skeleton skull
  (his "black fel skulls"), so none was drawn. It takes all three now (1102-sim-felskulls).
- Hyperion casts across (achype-1117, killer560: "it only hyped straight down never across to other boxes"): a Wither Impact is planned once per plan key over a fan of looks (`WeaponReach.hyperionBest`, 24 yaws x 6 pitches, each landing predicted like the sim's dash, blast radius 6 less a 1 block margin) and the landing that reaches the target and the most other live mobs wins; unseen known spawn spots (`BloodRushData.worldBoxes`, each box's bottom center; the shared table, else the jar's fallback boxes) only break ties. An across cast must be held as Phase.HOP (ATTACK presses again every 2 ticks and would dash twice). Where a straight-down cast already reaches the target, the across one is used only when its mob set is a superset with strictly more mobs, so it never costs a kill the old plan had. A chain cast replaces only a TRIP (swap, etherwarp, swap): the old hop still goes first where it keeps the plan, a chain link must land in reach of the target with every live mob of the plan's block for it in the blast, and it is taken only when its measured time beats the trip: 1 turn tick + the cast as timed on this run (use tick to standing again, less the predicted fall; EMA, prior 3) + the fall (`WeaponReach.fallTicks`, vanilla gravity under the box corners) <= trip + 2 (a tie goes to the chain: the trip price leaves out its swap ticks, and a tied 1-warp trip cleared at last death 9 where the chain did at 7). A flat ~2 tick link price (new5) ignored the turn, the cast and the fall and lost 1124 -> 1283 ticks; between casts reaching the same mobs, the one that falls least wins. Measured on two replayed floors (31 rooms, -PacsCodes): chains placed before hops, or with no plan rule, left the tour (Museum 6 -> 11 warp uses, Crypt 65 -> 90 ticks, the floor 1124 -> 1206 ticks); one per-room tick difference of under ~10% is load noise (Bridges 81 -> 91 with every decision line identical). The final rule, A/B alternating on one checkout under load: origin 1077 and 1079 ticks, new 1142 and 1045 (the 1142 run made every decision the origin did; its trips alone ran slower), 0 chains on those floors, every room cleared. In the owner's layout (1117-ac-hype-chain) origin casts, swaps, etherwarps, swaps, casts; the new rule casts twice with no hotbar change. A test that counts hotbar changes "between casts" must count one only once a later cast lands (the swap back after the room is not between casts). A room with neither shared nor fallback boxes (the mob rooms Buttons, Cathedral, Museum, Well and others, 2026-11-17) has no spot weighting: its casts plan on live mobs only.
- Auto Clear alone (Quiz First, no Auto Secret) used to stand at the Quiz through all three locks (220, then 100 ticks). acquiz-1117: `quizGapPick` runs at each pick and, with the Quiz as the goal (on the way there too, once the answer spot is known), once per question waited for and number of keys held (`quizGapState()`), never per tick; it prices a room with `estimateClear` (mobs in sight only, its trips included) plus `etherTicks` back onto Auto Quiz's answer spot. The owner allows a late return while work remains ("It doesn't need to be back tick perfect"), so a room up to `QUIZ_GAP_LATE_TICKS` (100) late is taken when none fits
(SUPERSEDED 11-21 ~11:00 PM, his newest words: back "the second that it's ready for me to come back", never LATE; a late
pick is now cut when only the trip back is left, see "Quiz return" below); it stops starting gaps once the trip back alone fills what is left. Testkit 1117-sim-acquiz-gap / -wait (a mob F7 with the Quiz pinned; -PmobfloorCode replays it).
- Landing pre-aim and stale trip state (achype6-1117): while the last etherwarp of a trip is in flight Auto Clear already swaps to the Hyperion and looks down (`aimForLanding`, "Hyperion ready for the landing"), so the first cast goes the tick he stands. Two statics survived from one clear to the next and made rows order-dependent: `lastTripGoal`/`sameGoalTrips` (a goal the last clear reached counted as a repeat, so the next clear skipped a starred mob "no trip lands on" and left it alive; now cleared in `begin` and when a trip lands on its goal) and the learned chain link time `linkMean` (kept on purpose; the testkit puts it back to 3.0 per case). On the local test server the last landing confirms within one tick of the last warp, which leaves the pre-aim no tick: same-tick rows run with 100 ms latency. The room-time "kills" count and the run total count only the targeted mob and doomed bat flights, not splash/chain deaths: compare runs on the "every starred mob seen here is dead (N deaths)" lines (killer560s-mod-logs/achype/a6-deaths.py), which matched per room on origin and branch.
- acquiz2-1118 (his 11-18 Hypixel run, Untested Cheat): the Quiz gap above is Auto Clear ALONE. With Auto Secret driving (Auto Clear Rooms) `AutoSecretFeature.decideQuiz` fills a countdown only with SECRET rooms whose round trip fits; with none (no route, or too long: 176/138/138 ticks left each time) it went back and stood 405 ticks while Multicolored (a 25-tick clear next door) and Chains were uncleared. Real countdowns: question 1 answerable 220 ticks after Oruo's intro, 2 and 3 exactly 100 after the previous question line (about 140 after the answer click), so the sim's 220/100 is right. Both gap pickers priced a room only from starred mobs IN SIGHT (`estimateClear`, null otherwise), so a room not seen yet was never a candidate: `estimateClearOrGuess` prices it as the trip to its middle plus `UNSEEN_CLEAR_TICKS` (60). New `quizGapMobClear` in Auto Secret chains mob-only rooms the same way (longest that is back in time, else least late within 100). Testkit 1118-sim-acquiz-secret.
- Blood First detoured after every key room (acbloodfirst-1118, his 11-18 runs): Hypixel redraws the sidebar Keys line about once
  a second, 0.05-1.0 s AFTER the "has obtained Wither Key!" / "opened a WITHER door!" chat line, and `DungeonKeys.witherKeys()`
  preferred the sidebar, so the decision taken the same tick read 0 keys and went to a puzzle or room (Ice Path 14 s, Tic Tac
  Toe 11 s) before the door. A chat change now overrides the sidebar value it was seen on until that value changes or 2 s
  pass (blood key too). The logger mod's "in team team_7" lines show the redraw times. The sim has no Keys line (his 10-04
  wish), so testkit 1118-sim-acbloodfirst draws one every 20 ticks. Same job: under Blood First no puzzle (Quiz First, Ice Fill
  First, Autopilot PUZZLE picks, endgame puzzles) starts before the blood door is open (`AutoSecretFeature.rushFirst`).
  A second cause showed in the sim: the room is "done" when its last mob dies, but its key reaches the team 0.3-0.6 s later, so
  the decision of that tick planned another room (Gold, Buttons, Overgrown). After a clear, while the next door wants a key it
  lacks, `Autopilot.awaitKeyAfterClear` now waits up to 1.5 s (SETTLE) for it. A testkit case that reads a long run's log must
  collect it as it goes (`LogTap.between`): the 4000-line ring had dropped the early keys and the case judged only the tail.
- Flaky sim door cases (acdoorflake-1121): 1115-ac-dooronly-sim failed on some random floors with "no block to stand on at the wither door" (or an endless "not etherwarpable" trip). The testkit client's view distance is 5 chunks (80 blocks); the Blood door's approach can be 160 blocks from the first door, its chunk is not loaded, the client reads air there, and TeleportUtils.landable / nearestEtherwarpable find nothing: the case was wrong, not the mod. Any sim case that sends Auto Clear to a far door sets renderDistance 16 first (as 1118/1117 do) and restores it; the case logs its floor seed (`-PdoorPin=SEED:RD` pins it, RD 0 = old distance). Auto Clear is cheat-only, so 1020-sim-ac-keyroom is in Scenario.CHEAT_ONLY (it failed "no use-item packet" on every legit jar: nothing automated to watch).

- Insta Clear's `testUseFile` must drain SharedWriter AFTER `ensureLoaded()` too: loading a v1 file migrates it and saves on SharedWriter asynchronously, so testkit 361-logic-insta-clear-v2 read the file before the v2 write landed ("the file itself is now version 2") on a loaded PC, in the run and the alone recheck (acpuzzles2-1121 lane, 2026-11-21; origin passed only by timing).
- A run held for a rejoin (secrets.DungeonRun.holding) keeps LiveMap's grid AND the calibrated map item past the world
  change, so in the next dungeon `WitherDoorsFeature.runStarted()` read the OLD map as "the run has started" until
  DungeonRun dropped the hold and LiveMap reset (his 26.3 log 2026-11-22 09:04:14: Dungeons Autopilot armed, then started
  ~7 s before the gate). Fixed at the source (acstart-1122): `DungeonMapScanner` stamps the world it calibrated in and
  `LiveMapReads.mapItemCalibrated()` counts it only in that world or on `DungeonRun.resumed()`; Mort's line is a world stamp
  too (`mortLevel`), so no tick order can read a stale flag. Testkit 1122-hx-runstart-heldmap.
- Door Only at GO from the Entrance spawn of a seeded sim F7 logged "only a wither door (67) stands before Blood" and then
  stood still: the door was 157 blocks off, its chunks were not loaded, `nearestEtherwarpable(approach)` read air, and
  openDoor waited silently ("no block to stand on") for chunks that only come once he moves. Now the stand is read
  through the planner's view (`TeleportUtils.nearestEtherwarpablePlanned`, the sim's server mirror), else a trip goes into
  the farthest room on the map's way there whose chunk he has (its door is planned again on landing), and every openDoor
  wait is logged once (`doorWait`). Testkit 1122-sim-ac-dooronly-start.


## Slowdowns from his 11-21 Untested runs (acslow-1121)

- A wither/blood door is open when its center column (y+0..2) is air, and the client sees that the tick the server sends
  the block change: `DungeonLayout.doorShut(idx, blood)` reads the blocks (map lock only for an unloaded chunk). Waiting for
  the map tile to flip plus a fixed 10-tick SETTLE cost about 1 s a door; DOOR now leaves straight to DECIDE.
- A CLEAR trip to a room next door walked to the door before handing off to Auto Clear; a room at most one step away (or
  the current one, or a key room on the way) is handed off at once, so Auto Clear starts on the mobs it can already see.
- Auto Clear treats Blood Rush spawn boxes (`BloodRushData`, the starred mobs' default spots) as known mobs ("spawn spot",
  lostId -2), so with nothing seen it roams after 5 ticks instead of 40 and visits real sightings first, then the spots;
  a visited spot goes into `spotsSeen`.
- Started in the green room, Auto Clear, Auto Secret and Autopilot only ARM (`autosecret/ArmedStart`, one slot): nothing
  plans or gives up on a room before `WitherDoorsFeature.runStarted()`; the same key, Escape or the Emergency Cancel Key
  disarm it, a world change drops it. Testkit 1121-sim-acslow-{green-queue,door,firstmob,unseen} (one Autopilot run on a
  fixed floor; bounds from the origin vs branch run, see killer560s-mod-logs/acslow-1121-state.md).

## Remaining idle gaps (acgaps2-1121)

- Hypixel takes a Wither Essence 1093-1247 ms after the click (all four aura clicks in his 11-21 log), so the end-of-route
  wait for "secrets still being taken" (20 ticks) held for every clicked essence and gained nothing: it now skips a
  clicked essence (`SecretAuraFeature.takingBeforeLeaving`). The sim took essences the same tick and hid this; it now
  takes them `SimSecrets.ESSENCE_TAKE_TICKS` (22) after the click. Since leaveclick-1223 a clicked chest or lever counts
  as taken there too (648 of 648 first clicks taken, 3.7 ticks a wait); unanswered past the re-try time it holds again,
  and one refused after he left is taken off the count by `AwaitEvents` 60 ticks on (testkit 147 and 1125 ping rows).
- Blood First waited up to 1500 ms after every CLEAR for "the cleared room's key", also in rooms with no key (King Midas):
  it waits only when the room is a key room (`KeyRooms.guardOf`), the same rule the sim uses to place keys.
- A room handed over to Auto Clear finished only when the map's checkmark came (~4 ticks after the last death); it now
  finishes on the last death when no known mob (spawn spots included) is left, as standalone runs already did. A mob not
  yet seen comes back: a room still not cleared on the map 60 ticks (+ server lag) later goes back into Auto Secret's to-do
  list (`AutoClearFeature.drainHandBackReturns`). Key rooms and King Midas still wait for the checkmark.
- A path warp Hypixel never answers (door 81: use seq 15, no teleport) idled the full 20-tick stall deadline before the
  replan. Now a hop in flight with no answer is judged like Auto Routes' refused warp (`RouteExecutor.refusedRetryTicks()`,
  fed by Auto Clear's own landing times through `noteLandingTicks`), plus server lag; testkit 1121-sim-acgaps2-warp-lost
  drops one use on the sim server. Not code faults: a server stall (door 71, PerTickServerClock 15 behind; the deadline
  grows by ServerLag, so the retry went 0-2 ticks after recovery) and puzzle work before the blood door (door 109); the
  room order runs on the etherplanner thread in slices. Testkit 1121-sim-acgaps2-{lastdeath,keywait,essence}.
  That deadline (2 x slowest landing + 2, then the eaten-use floor) still read 14 ticks after a 2-tick flight: with no
  ping measured `RightClick.eatenRetryTicks` guesses 300 ms (11 ticks). `RouteExecutor.lostWarpTicks()` (Auto Clear only)
  is now the slowest of the last 5 landings + 3 ticks: one round trip has passed, so no double warp (origin 23, now 10).
- A door that used up its 12 clicks while the key count read -1 (unknown, so the clicks were also the probe) waited there
  until the 360 s cap once the key came (acslow-door's 99-tick rows, origin too): `doorClicks` survives `beginDoor`. A key
  count above the one at the last click now starts a new round (`doorClickKeys`). Testkit 1121-sim-acslow-door.
- A mid-run rejoin hears no Mort line, so ArmedStart armed Auto Clear / Auto Secret until the held map was read:
  `WitherDoorsFeature.runStarted()` also counts `DungeonRun.resumed()`. Testkit 1121-hx-rejoin-runstarted.
- Solo 300 planning (acplan-1121): Dungeon Autopilot planned clears and secrets as two passes, so a room was often
  visited twice (once to clear, once for secrets). `AutopilotPlanner.chooseFastest` picks per room the one visit the
  score still needs, least travel first, priced with the persisted per-room times (S1). `clearsLeft` counts CLEAR only;
  the clears phase takes CLEAR+KEY candidates. `clearsFirst() = isClearFirst() || getMode() == CLEAR_THEN_SECRET` is the
  one gate for the planner's clears phase (mob clears only; puzzles keep their own toggles). Testkit 1121-logic-acplan-fastest,
  1121-sim-acplan-*.
- Quiz gap filler (acplan-1121 S3): `quizGapMobClear` refused every route room, so with no whole route fitting in the
  Quiz countdown the gap was idle. A route room's clear is allowed when no whole route fits (solo, or Clear Room Before
  Secreting in a party). Testkit 1121-sim-acquiz-routes, 1118-sim-acquiz-secret.
- Quiz return (acplan2-1121, his 11-21 "come back ... the second that it's ready for me to come back, not a minute
  earlier"): `tickQuiz` decided again only on an answer, so a wait begun on ESTIMATES (the RoomTour searches it had just
  asked for land a second later) stood out the whole countdown. It now re-decides every 40 ticks, or 10 ticks after
  `RoomTour.finished()` changes, while more than 48 ticks are left. A gap route needs the same 20-tick spare as a gap
  clear. Clear estimates miss by seconds both ways (sim: a clear priced "back in time" came back 120 ticks late; refusing
  late picks left 95 idle ticks a countdown), so a Quiz-gap clear is CUT when only the trip back (+10) is left
  (`quizGapCutDue` in the AUTO_CLEAR phase, `runId++` so the cut clear's callbacks are ignored, `clearsDone` dropped so it
  is planned again); a clear that does not fit whole may start while 100+ ticks are left.
  Testkit 1121-sim-acquiz-return / -return-party (per-countdown idle from `quizIdleByQuestion()`).
- A trip search that found no way was cached as 2000 ticks for the whole run (audit S2), which ruled out every room whose
  trip back to the Quiz spot failed once. `RoomTour` now stores the estimate for it and searches it again on the next
  requests, up to 3 tries (`FAILS`); `UNREACHABLE_TICKS` is gone.
- Audit items that were not planner bugs (acplan2-1121): S5 "Gravel cleared twice" in 224231 was one TRAVEL/CLEAR stuck
  175 ticks at -191.5,69.3,-115.5 in Three Weirdos (never reached Gravel; trip failed, `clearsDone` dropped it, cleared
  later) - a travel problem. S8: Solo already values secrets past the S+ need at 0 (`usefulSecrets`) and drops zero-gain
  candidates, so it stops secreting once the need is met. S7 (blood last): the documented design; Blood First opens it early.
- Clear First touring for clears without secrets (acplan2-1121 round 3): with every reachable mob room cleared but more
  behind a closed wither door, `clearsLeft` went false and Clear First / Clear Then Secret secreted this side first; Party
  with no route left on this side cleared rooms while routes waited behind a door. `Autopilot.wantsBehindDoor()` now says
  which work the decide still wants, and decidePilot opens a door with that work behind it (`decideWitherDoor(.., want)`)
  before the other phase, with no key in hand needed (round 4: that guard let the key room's key, dropping just after its
  clear, slip by, and it secreted first), and drops the set-aside order (`Autopilot.dropCurrent`), or it was counted done.
  Round 5: Party picked a clear because of Clear Room Before Secreting (secrets still on this side) and was sent to a
  keyless door, re-picking forever; Party now goes for a door only with no secret candidate left, and with no key in hand
  or lying, a key room still standing on this side is cleared first (its key opens that door). The party-secrets case
  allows a wither key room's clear before routes (no teammate opens the door in the sim).
  Round 7: diverting AFTER Autopilot.decide left a "pick SECRET X" line for a pick never done (the case counted it, the
  sim credited its secrets). The pick is now held back unbegun (Order type DOOR_FIRST, `Autopilot.beginDeferred()` when no
  door goes first), and with no key a held-back CLEAR runs (its room may drop the key; Party looped 83 picks at a keyless
  door while the pick was the key room's clear).
  Round 8: a keyless held-back CLEAR now logs "no Wither Key for the door to the ... left - <pick> first"; the
  party-secrets case allows exactly those clears before routes (the key room by the map heuristic, Gold, is not always
  the sim's listed key room).

## Wait cuts (acwaits-1121)

- A wither or blood door opens on a LEFT click with any held item, not only the right click with the key (killer560
  2026-11-21). `WitherDoorOpener` taps it (START through the block prediction, ABORT, `McCompat.swingAttack`, gated by
  `DigWindow`) with no hotbar swap, in the tick Auto Secret reaches the door when the heard look already strikes it, else
  turn then click the next tick (was click at door start + 3). The sim answers an attack on a door like a use
  (`SimDoors`, AttackBlockCallback). Testkit 1121-sim-acwaits-doorclick, 1121-hx-acdoor-left-same-* (default and
  experimental Grim).
- AWAIT_ROUTE's 41 ticks were the route arming and stopping in the same tick (e.g. "BAT_WAND is not in the hotbar"), so
  the 40-tick arm timeout ran out: `RouteExecutor.starts()` tells it a route started, and it moves on at once.
- The 112-tick START_NODE stall was a path-less route waiting for him to walk to its next etherwarp node: Auto Secret now
  stops it after 10 still, grounded ticks (`RouteExecutor.awaitingWalk()`).
- (apfix-1123) Giving such a route up put the room in `secreted` for the run: his 11-22 F7 Autopilot stopped at 289 with 13
  needed secrets in Atlas, Archway, Bridges and Market, whose routes all had a walk gap. Now the 10 still ticks end in a
  warp onto the waited node (`AutoRoutesFeature.warpOntoWalkNode`, Trip.WALK_NODE, fired on landing through the
  added-node path so Start From Start Node Only does not block it); finishPilot also runs goBackForMissed while
  `usefulSecrets > 0`. Testkit 1123-sim-ap-walkgap.
- (apfix-1123) A "no etherwarp path" trip failure is about the block he stands on, not the room: his Hall was tried 3x in
  2 s from one Dome block and skipped for the run, while Museum's trip from there worked. The Autopilot now leaves such
  targets out while he stands on that block (`AutoSecretFeature.noPathFromHere`, kept when nothing else is left). A failed
  trip logs `[Autopilot] trip failed: ...`, never `done`. Testkit 1123-sim-ap-nopath-hold.
- (ac-pocketloop-1224) A pocket warps lead into and none out of has more than one block, so a "no way" memory of the last
  block only ping-ponged between two (949 times each way). Every dead block since the last real arrival is kept
  (`deadBlocks`), never backed onto (dig out instead), failed targets add up across them, and a go-back room is not dropped
  for it. A recovery landing is not a real arrival. Testkit 1224-sim-pocket-two, -notool.
- A finished pilot puzzle went through a 10-tick SETTLE; it goes to DECIDE now.
- Kept, with cause: DOOR to open 20 t (blood 42 t) is the server's open delay (sim `SimDoors.OPEN_DELAY_TICKS`); QUIZ 100 t
  is Oruo's cooldowns; SETTLE after a failed START_NODE or CLEAR is the backoff; long ROUTE stands were his own keys or a
  puzzle auto's run time.

## Standing after landings (acwaits2-1121)

- Every Auto Secret door, room and secret-spot trip stood ~8 ticks after its last landing (his 11-21 alpha recording
  224531: landing 19791, DOOR 19799; landing 19837, AUTO_CLEAR 19845): ClearExecutor's arrival settle (`syncDelay` 2..10
  in `onTickEnd`), which only the fast goals (`etherPathArrive`/`Fast`) skip through `finishArrivalEarly`. Auto Secret's
  `beginTravel` now calls `ClearExecutor.endOnLanding()` and `tickTravel` asks `finishArrivalEarly` each tick, so the trip
  ends on the server's confirmed landing. `AutoClearUtils.pathToDoor/pathToRoom` are shared with the map's own clicks and
  stay unchanged. Testkit 1121-sim-acwaits2-settle (median from last landing to next step <= 2, was ~9).
- Cutting that settle uncovered the next hold: ActionGate's 6-tick teleport settle (`TELEPORT_SETTLE_TICKS`) held the
  door's left click (median 6 ticks from reaching the door, 1121-sim-acwaits-doorclick). The left click now goes through
  `Actor.DOOR_TAP` (freshEachTick, like Breaker Aura: it re-reads the door from his eye on the tick it clicks); the right
  click keeps `DOOR_OPENER` and its quiet tick after a server position. A wait you remove can unmask the one behind it:
  rerun every timing case of the flow, not only the new one.
- His 11-21 "sim" recordings (223131, 223204, 224231, 224531) were made on alpha.hypixel.net (latest.log "Connecting to
  alpha.hypixel.net"), not the sim: read their stands as real server behavior.
- Open: on Hypixel a Charged Chain burst of a map path often lands its first warp somewhere else ("off the plan: warp 1
  put you N blocks", 52 of 75 off-plan lines that night): at 22:32:43 the first landing matched the THIRD hop's look from
  the start spot, so the server judged that use with a later look. Each correction then replans behind the planner thread
  (queued 300-800 ms behind RoomTour's room-order search). Not fixed here (Charged Chain / Blink and planner code).

## Green room start (acgreenstart-1122)

- From the Entrance spawn every first trip spent two etherwarps reaching the spot 4 blocks in from the Entrance door (his
  11-22 runs, spawn -56.5,72,-188.5: warp 1 to -57.5,73.1,-183.5, warp 2 to -56.5,69.1,-172.5, warp 3 through). The
  Entrance has ONE door, so that spot is right for every first trip and is known from the world scan before the map.
  `autosecret/GreenRoomStart` walks there (ShortWalk) while Dungeons Autopilot or an armed Auto Clear / Auto Secret waits.
  His movement, jump, attack or use key ends it until the next arm; a screen pauses it; the run start ends it. Testkit
  1122-sim-ac-greenstart(-keys) (switch off), 1122-hx-greenstart-same-*.
- Hypixel DOES answer an etherwarp in the green room before the start (autopilot-greenroom-warp-1126, logger sessions 11-23
  tick 68421 and 11-25 tick 207712: an AOTV sneak use there got its position packet 2 ticks later on the Entrance floor).
  So with Warp to Door Before Start on (off by default) and an etherwarp item in the hotbar GreenRoomStart warps once
  (ClearExecutor.etherDirectFast, no search) onto the first stand 1..4 blocks in from the door block that one sneaking look
  lands on, nearest the gate first; walking is the fallback. Do not route this through ClearExecutor.etherPath: before the
  start closedEntranceGate() makes EVERY plan a gate hold, so a trip inside the Entrance would wait for the gate.
  A direct hop that is not answered is re-planned by offPath (three tries, 2.6 s in hx 1126-hx-greenwarp-same-attack),
  and that re-plan is a planned path again: GreenRoomStart cancels the executor after 12 busy ticks and walks.
  Testkit SameTick at every=1 (his attack or swap EVERY tick) let no hop land at all; the cases use every=2.
  On Hypixel the gate (3 wide, 4 tall, one block in from the door block) turns into falling blocks 1 tick after Mort's line.
  The time lost at the start is NOT the standing spot: the first warp after the gate went 22-106 ticks late in his 11-26
  runs (decide + room-order search). Testkit 1126-sim-ac-greenwarp(-noether), 1126-hx-greenwarp-same-*.
- The pre-start window on Hypixel is "X is now ready!" then "Starting in 4..1 seconds"; Mort's line, the map and the gate
  opening come together at the end. runStarted() once read true at entry from the previous run's calibrated map item
  (09:04:14, before "map scanner reset"), so the autopilot started 7 s early; ClearExecutor's gate hold covered it.
- A Charged Chain burst of a map path landed its first warp off the plan on Hypixel ("off the plan: warp 1 put you N
  blocks", 52 of 75 off-plan lines on 11-21). The cause was the sneak, not the look: the burst sent the sneak in the same
  flush as its uses, so the server had not heard it when use 1 was judged. Use 1 became an Instant Transmission, and every
  landing after it slid one hop (so landing 1 looked like hop 3's look). Fix (acwaits3-1122): while a bank waits, `chainInOneTick` sets
  `active` so the sneak goes down in ticks of its own (no use), holds the hop, and fires the burst only once the sent input
  has carried the sneak for 3 ticks (`SNEAK_HEARD_TICKS`). A one-tick gate failed the sneak-lag case about 1 run in 2 on
  default Grim; holding the hop without pressing the sneak deadlocked the path (the sneak was pressed only by a pending
  hop, in `handleQueue`). The testkit's `dungeon.sneakLag` knob counts a
  sneak only once it was seen at a server tick end (case 62-argrim-1122-mapchain-sneaklag).
- A trip that went wrong from a spot was handed out again from that spot (five times in one room), because the planner
  stored the same trip again after each `TripCache.reject`. TripCache now keeps a REFUSED goal|from set (at most 256,
  cleared on world change) that `find` skips (logic case 1122-logic-tripcache-refused). Open: a fresh plan may still pick
  the same failing first hop, and each correction's replan still waits 300-800 ms behind RoomTour's room-order search on
  the planner thread (B).

## Correction replans and refused hops (acwaits4-1122)

- A correction's replan queued 300-900 ms on the one planner thread behind RoomTour's room-order search: a single graph
  search on a re-warming graph ran 300-430 ms (the 670 ms timeout), then the fine and room-by-room fallbacks, and the
  tour only yields between searches. RoomTour now searches through `EtherwarpPathfinder.tourWarps` (floor graph only,
  PRECOMPUTE mode, 25 ms budget; an unknown answer is an estimate, never stored) and plans its next trip with
  `planForCache` in the same budget, so a replan waits at most one short search (sim case 1122-sim-tour-replan, queued
  <= 40 ms). `tripSearchWaiting` reads `ClearExecutor.tripQueued` (submit to search end); reading `pathPending`, which
  stays true until the client thread takes the plan, made the tour spin 17,216 empty slices.
- A warp that never landed is a refused HOP (spot + landing block, its ray kept) in `TripCache.REFUSED_HOPS` (256 max,
  cleared on world change, dropped when `blocksChanged` touches its ray). `WarpGraph.Goal.refusedFirst` keeps it off a
  plan's first hop; `find` and `runPlanned` skip trips that start with it (logic case 1122-logic-refused-hop). The
  fine and room-by-room fallbacks do not check it yet.
- A trip's refused warp is known at the server's ack of the last use sent (`ClearExecutor.hopRefused`, warpack-1223), not at
  `WarpPace.lostWarpTicks`; that stays for a use the server never acks. A refused warp may be planned again 4 times instead of
  2: each try now takes half as long, and what refused it can outlast the round trip (docs/LESSONS-ROUTES.md).

## Warm-up slices (acwaits5-1122)

- A correction's replan still queued 656 ms (acwaits4 fixsim6 trial 2) and ran right after "floor graph warm": tickWarm
  checks clickWaiting only between 10 ms slices, but a slice was not 10 ms. `WarpGraph.warm` ran its last step, the
  field build (reverse edges + 72 backward BFS over ~1.9M edges), in one go, and a worker batch (8 nodes per worker)
  ran to its end. Now both stop at the slice's end (at least one node or field per worker; the rest are re-queued or
  built next call). The fields, reverse edges and `warmComplete` are published together, so a search between steps sees
  a not-warm graph, never half-built fields; a block change or `reseed` drops a pending build. tickWarm's clickWaiting
  also reads `tripQueued`. Logic case 1122-logic-warm-yield (field build 323 ms, longest trip queue 14 ms on the fix; a
  trip waits 308 ms on acwaits4 aa3dacc3e). 1122-sim-tour-replan once ran 0 of 5 trials (the sim refused the first warp
  from the spot, so the set-back moved nothing) and failed only on "fewer than 2 measured": it now sets him back only
  after the first warp landed, tries the next room when it did not, and needs all 5 trials measured.

## Last death in a long room, refused direct trips, off reasons (acrev-clear-1122, his 11-22 live clears)

- Long Hall (four tiles) was left at its last death with a starred mob unseen at the far end (5.7 s plus an uncleared room);
  the room has more mobs than the 2 spawn boxes the table holds, and a mob beyond the client's entity range says nothing by
  being absent. `moveOnAtLastDeath` now leaves only when every tile center of the room is within
  `LAST_DEATH_SIGHT` (48) of him (`roomInSight`); otherwise only the map's clear (or the roam/give-up ladder) ends the room.
  The 48 is a judgment (edge = 64 blocks), not a measured entity range. Logic case 1122-logic-acrev-lastdeath.
- The direct one-warp trip already met `refusesFirst` in `runPlanned`, after `etherDirectFast` had changed the goal state;
  `ClearExecutor.directRefused` now refuses it first, so the planner (which plans around the refused hop) takes the trip.
  Logic case 1122-logic-acrev-refused-direct.
- Dungeon Autopilot's "off:" line used to say "the secrets are done" for every Auto Secret stop; it now logs
  `AutoSecretFeature.lastStopReason()` (no key, his keys, trap stop). Logic case 1122-logic-acrev-offreason.
## Wither doors into a room the map does not show yet (ap-witherkey-1122)

- Problem (his 26.3 run, 11-22 9:00-9:12 AM): keys lost on the way to Blood. Auto Secret etherwarped to a wither door and
  clicked it ~110 ms after landing, but Hypixel puts the room he stands in on the map 392-756 ms late, so the room BEHIND
  the door was still undiscovered; a door opened into an undiscovered room makes Hypixel count it cleared at once (map
  lines `undiscovered->cleared` at five door opens, sidebar +3/+4 tiles at the click), its mobs stand and its key never
  drops. Every good open showed `unopened->discovered`. First fix (replaced, see CAUSE): `KeyRooms.unseenBehind(door)` - Auto Secret's `tickDoor` and
  Auto Clear's `openDoor` hold the first click on a wither door while a side room reads UNDISCOVERED, at most
  `UNSEEN_WAIT_TICKS` (40), then click anyway. In the sim (no map item) `SimKeyRoom.unseen` answers: a key room armed with
  its door in counts as shown after `SEEN_TICKS` (8) server ticks in the room before it, and that door opening sooner
  insta clears it. Testkit 1122-sim-ac-witherkey-unseen / 1122-sim-ap-witherkey-unseen.
- CAUSE (keyroom-insta-1202; replaces the map reading above and the open question below): Hypixel checks every 10 server
  ticks which map TILE each player stands in and makes the mobs of the rooms next to that tile. A wither door opened before
  the first check after someone entered the tile in front of it finds no mob: the room counts cleared, its key is lost and
  its mobs appear 1-5 ticks later (Mural, 12-02: tile entered 288 ms before the click, mob entity ids above the door's own).
  Logger, 1,188 wither doors: no loss over 500 ms in the tile, none with a mob of the room seen before the click; Supertall
  (open 3.4 s in, changed 2 s later) is the one unexplained. What the map shows is no proxy (he had been in other tiles of
  Buttons for 72 s). Fix: `KeyRooms.unmadeBehind(door)` replaces `unseenBehind`: the first click goes the tick a mob is
  loaded behind, or after 11 lag-free ticks in the tile in front (`BlockInstaClear.stood`), at once when that was earlier
  in the run; blood, fairy, puzzle and cleared rooms never wait. The sim makes an armed room's mobs 1-11 ticks after he
  enters that tile (`SimKeyRoom.made`). Testkit 1202-sim-ap-keyroom-unmade, 1202-sim-ac-keyroom-unmade.
- History: a SHOWN key room could still be insta cleared at its door's open (ac-keyroom-1129; his 16 runs of
  11-29, 46 wither door opens): twice (run 7 Criss Cross, run 11 Pedestal) the map took the never-entered room behind the
  door from `unopened` straight to `cleared` in the map update of the Autopilot's own open, 3 ticks after the click; the
  mobs stood, the key never dropped, and the Autopilot then stood at the next wither door "No wither key" until he stopped
  it. It was not the clear next door afterward and not a pass-through hop. The other 44 opens had the same click timing
  (18 ticks at the door, barriers from tick 4) and went `unopened->discovered`. Compared and rejected as the difference:
  ticks in the door's cell before the click (losses 11-12, good opens as low as 2), seconds since the room first showed
  unopened (6-7 s against 0-87 s), trip length and warps, Blink Charge held packets (one loss used none), earlier nearness
  to the room behind, mob name lines. So no preventive guard was built. What was: `KeyRooms.noteDoorClick(door)` watches
  the unentered side rooms for 60 ticks and records one that reads cleared with nobody in it (`lostAtDoor()`, log line
  "[AutoClear] key room: X went straight to cleared on the map"), and `AutoSecretFeature.witherKeyGone`: with no key held
  or lying, not Party, the team's count 0 and every reachable mob room cleared on the map, `decideWitherDoor` says once
  "No wither key and none left to get" and returns false (callers carry on with what is left; `finishPilot` stops at once).
  A reachable mob room not yet cleared still counts as a key to come. Not tried on Hypixel: whether killing the insta
  cleared room's standing mobs still drops the key. The sim flips a shown room only on a test's request
  (`SimKeyRoom.flipAtClickForTest`). Testkit 1129-sim-ap-keylost-stop, 1129-sim-ap-keylost-atdoor.
- Key race (ap-keyrace-1122, 11-22): a key room's last mob dies and its key stand reaches the client 1-2 ticks later, so a
  "nothing left" (FINISH) decision in that tick went to the blood door and left the key (Autopilot.holdFinishForKey now holds it
  at most 500 ms, ended early by `finishHoldOver` when a stand shows). A blood door wait also decides again when a BLOOD key
  appears (the at-door check compares the stand's kind with the door's kind). Testkit cases 1122-sim-ap-keyrace and 1122-sim-ap-bloodkey-late.
- The wither door decision waits on the same hold (sim-autopilot-red-1223): `witherKeyGone` alone said "none left to get"
  in the tick the key room's last mob died, so Clear Then Secret began secrets with clears left behind the door (Party
  Secrets and Auto Secret alone take the same path). And `Autopilot.bloodNow` wants `bloodKey() == 1` in every mode, never
  "not 0": -1 is a count nobody has read (the sim until its first key line), and it stood clicking the shut blood door.


## Standing at an opening wither door (acrev-door-1122)

- Those 14 ticks are only waited for when the next work is BEHIND the door (doorwait-1225): in the tick the barriers show,
  `AutoSecretFeature.leaveOpeningDoor` picks again with the rooms behind the falling door as ordinary candidates, their trip
  dearer by `Autopilot.doorFallLeft`. A pick on this side goes at once and the door stands open for later; a pick behind it
  keeps him at the door and is made again as the blocks go. A second shut door on the way (his Boulder behind 71 AND 69) leaves
  the room in `later`, so the door opened for it no longer holds him. Auto Clear alone and Blood Rush open a door only when
  nothing else is reachable, so they still wait. Testkit 1225-sim-ap-doorleave (and -far), 1225-hx-witherdoor-same-*.
- Problem (his 26.3 runs, 11-22 morning: 22 doors at 18-23 ticks each): the time at a door is mostly Hypixel's. From his
  logger session (Skull door, client ticks): our left click t2117, "opened a WITHER door!" and every door block turned
  to BARRIER t2120 (the 3-tick round trip), the barriers turned to AIR t2134 (Hypixel's 14-tick opening, the same on the
  blood door: 7555 / 7558 / 7572). Those 17 ticks cannot be saved: barriers are solid to walking and to an etherwarp's
  ray. What was ours: `tickDoor` saw the air at t2135, set DECIDE, decided on t2136, then the trip spent t2137 on the
  sneak and the AOTV swap and sent the first use at t2138; a key still read as held could also click the door again
  while it stood as barriers. Fix: barrier on the lock block after our click = Hypixel took it: no second click, and
  `ClearExecutor.primeNextWarp()` every tick (AOTV in hand, sneak down; not under a screen or with a Secret Aura click
  due); the tick the blocks read air, `decide()` runs at once. The first warp then goes the next tick (the plan is
  searched on the planner thread, so one tick stays). Its floors are random, so the first use's time is the planner's
  (branch 2, 3 and 6 ticks after the air, origin 4; the 6 was Auto Clear's first warp queued behind a 291 ms room-order
  search): testkit 1122-sim-ap-door-go judges the door part instead, the trip decided in the tick the door reads open
  (origin: the tick after) and the sneak already heard as the blocks go, and
  1122-hx-doorprime-same-* run the prime with his own action in its ticks on GrimAC. The primed sneak is never held
  under an open screen: his container click while the server hears sneaking is GrimAC MultiActionsC (56 flags in the
  first run of the click row).

## Room kill plan from spawn spots (ackilllogic-1122)

- A plan built from sightings came too late and planned against half a room; KillPlanner plans from the room's spawn
  boxes (BloodRushData.worldBoxes, the same spots the sim fills), off-thread, asked for where an old-path move will END
  so it is ready on landing. Sightings only take a spot (first sight inside a box inflated 1.5) or add an off-spot mob.
- "Never slower" needs the old path priced by the SAME cost model as the plan, and that model must be faithful: a greedy
  stand-in priced Museum at 65 ticks against a real 47 and let worse plans through. oldChoice copies the real order
  (cast while anything is in the blast, RepositionPlanner's cover tour re-planned after each death, the one-warp swap,
  then hop / chain cast / trip). The plan is taken only when it beats that by max(3, old/12).
- A plan taken but left at once costs a re-plan each time: k10's Golden Oasis left its plan three times 1.6-1.8 blocks
  from an etherwarp step's start (+17 ticks). An etherwarp step now accepts 3 blocks; a cast keeps 1.5, and the cast
  is checked again with nudged looks before it is sent (5 of 29 planned casts missed without the nudges).
- Ignoring the plan while a held in-place cast was on (useHeld && ATTACK) sent the following trip down the old path and
  left 59 of 65 plans (k7). The plan applies whenever it has a step; the guided bat is off while a plan stand is set.
- Room times are coupled: where one room ends changes the next room's time, so a per-room after table splits rooms
  where a plan was taken from the rest (planrooms.py); judge the plan by the first group.
- Measured (1020-sim-ac-speed, Hyperion, 6 floors / 91 rooms, second PC, deterministic base 3216 = 3216): plans 3216 ->
  3086 ticks (-4.0%), no floor slower (F1 -9, F2 -30, F3 -26.5, F4 -7, F5 -0.5, F6 -57; 6/Steps -45). The four rooms
  slower than the 4-tick base spread (2/Blue Skulls +9, 5/Banners +8, 5/Waterfall +7, 4/Overgrown +5) all ENTER from a
  different spot than base (the room before ended elsewhere, usually faster), and each nets <= +3 with that room.
  Carry-in, not a plan choice: compare entries (trip line + first decision) before blaming a room's own plan.
- Pricing must be honest on BOTH sides or neither: pricing the old hop at its measured cost (link+1, the next decision
  comes 4-5 ticks after a hop, not the link+fall 9-12 the model said) while plan casts kept link+fall, and plans waited
  to land, cut taken plans from ~36 to 16 and the total got worse (3181 vs 3086). Price plan casts the same measured
  way before changing the old hop's price.
- Grim (62-argrim-1122-same-plan-openclick): his container click while the path's etherwarp sneak is heard is
  MultiActionsC (GrimAC sets isSneaking from player_input at once). Inventory Walk sends a stand-up input just before
  his packet, and the path YIELDS its sneak through the next tick's input (ClearExecutor.menuStoodUp): re-sending it
  at once toggled the sneak every tick, two inputs in one client tick (BadPacketsZ, experimental) and one MultiActionsC
  left. Under an open container screen the path never sneaks; its warp waits for the sneak to be heard again.
  The path's hop goes at START, before handleKeybinds, so his queued attack went right after its use_item in one tick
  (PacketOrderI, experimental, 62-argrim-1122-same-plan-attack): the hop now waits a tick while his attack is queued.
  Same-tick rows for a yielding feature give his action every third tick, or the feature never gets a tick to act.
- Room order (acroomorder-1122, 1020-sim-ac-speed Hyperion, the six fixed floors, second PC): the same jar twice gave run
  totals 3408 and 3474 (room clocks swing with the entry side), so a run-tick delta under ~70 is noise; the entry-leg sum
  (first trip of each room, legs.py) repeated within 6 (758/764) and is the order metric to trust. A least-tile tour that
  keeps the off-path-first rule did not beat the old order (legs 739-770, run 3442-3454); the same tour without the rule
  gave legs 655/646 and run 3304 twice with no floor slower. He answered 2026-11-22 (Blood Rush Split off "should be able to clear whatever is fastest"): Full Clear now uses that tour with nothing forced first; Split ON keeps its rush order. The ONE_TOUR switch is gone. Testkit 131 case 6 asserts the tour costs no more than the plain order.
- Pricing the plan's casts at link+1 like the old hop (ackillprice-1122, with k14-pricing.patch) made the old order slower
  (room ticks 3173 vs 3048/3119, run 3544): not shipped; patch kept at C:\kmtest\jars\acroomorder-1122\pricing-P.patch.

## Quiz countdowns and Ice Fill First under the Autopilot (ap-quizfill-1122, his 11-22 F7 runs)

- A Quiz gap took only a route whose round trip plus the 20-tick spare fit; with none (and no clear or door) it went straight back and stood out
  the countdown: 83 and 73 ticks for answers 2 and 3 while Steps (79 of 94 left) and Duncan (95 of 86) were "(too long)". Now `quizGapPick`
  takes, after the clear and door options, the longest route that keeps `QUIZ_GAP_LOOSE_SPARE_TICKS` (10) in hand; never one
  over the countdown (an exact 95-of-95 fit came back 22 ticks late in 1017-sim-quiz-autosecret: the trip estimate runs short). Testkit
  1122-logic-quizgap-pick holds his numbers.
- `decidePilot` never called `decideIceFill`: Ice Fill First only ran inside the Quiz's first cooldown, so a floor with no Quiz, or an Ice
  Fill found later, waited for its turn in the tour (found 20:09:01, done 83 s later). It now runs right after the Quiz step, gated on Do
  Puzzles. Testkit 1122-sim-icefill-first-pilot.
- Quiz First and Ice Fill First only USED a wither key (`Autopilot.doorToward`: one held, or one lying in reach); nothing went to get
  it. On his 12-25 10:02 AM floor the Quiz was behind doors 29 and 27, Well next to the Entrance held the first key, and the tour took
  Well after seven other rooms: the Quiz began 52 s in. `AutoSecretFeature.openWay` now clears the room that holds the key of the first shut
  door on the way (`KeyRooms.roomFor`: the last uncleared mob room from the Entrance to that door), then opens the door, door after
  door; Auto Clear alone does the same in `quizKeyPick`. A room that gave no key, was given up or was never reached in three tries is
  left out, so the rest goes on. Testkit 1225-sim-quizkey-*, 1225-logic-quizkey-room.
- A Tic Tac Toe gap was decided before the Quiz step, so a key its room gave waited for the board (his 10:03:03 key, door 29 at 10:03:13). The
  board waits as long as it has to, so `decidePilot` asks Quiz First and Ice Fill First before a gap goes on (1225-sim-quizkey-board).
- The tracker's rooms and time left are published by `Autopilot.decide` only. A trip taken before it (Quiz First, Ice Fill First) leaves them
  blank: a new one that lasts calls `Autopilot.showPlan` (1126-sim-ap-tracker-alldoors, 1225-sim-quizkey-chain).
- A Quiz-gap route whose way runs through an unentered key room is not timed by its round trip: `goSecret` clears the key room first
  (1121-sim-acquiz-return, 11-22: Purple Flags 93 of 138, Mossy cleared first, question 2 answered 73 ticks late). `quizGapRoom` now
  leaves such rooms out (`keyRoomFirst`, shared with goSecret); the key room can still come as a timed gap clear.
- Autopilot clear estimate (ap-clearest-1122, his 11-22 F7 runs): Auto Clear room times of 2-4x "estimated" (Stairs 6.3 s vs 2.5,
  Chambers 7.5 vs 4.0, Crypt 7.1 vs 3.1) were not corrections or waits: the `room time:` lines show the time follows the starred
  mob count (Chambers 10 kills 148 ticks, Wizard 9 kills 124, Crypt 13 kills 124; a room with nothing left 1 s), and the 77 clears
  split into about 1 s and 6-11 s. Corrections happened but Stairs had 0. The estimate was a rate-0.4 average of the last two or
  three rooms, so it swung 0.5..6.5 s; it is now a running mean (`Autopilot.learnClear`, weight 1/(n+2), floor 0.12). Testkit
  1123-logic-apclearest. Not fixed, kill logic (ackilllogic-1122): Stairs spent 60 of 122 ticks turning; Steps 214 ticks (87 roam
  trips, 40 looking); King Midas twice 128/63 ticks firing 34/18 uses for 0-1 kills; Mirror and Beams gave up "no starred mob is
  visible" after 9 roam trips.
- Chasing mobs and the first-seen home room (acreview-1123, his 11-23 F7 runs): `homeRooms` pinned a starred mob to the room
  Auto Clear FIRST saw it in, and mobs chase the player. Drop's Zombie Soldier and Super Tank Zombie followed him into
  Sarcophagus, already cleared; Auto Clear first saw them there, so Drop's clear roamed three times (84/63/76 ticks, one give-up,
  he pressed W twice) with both 1.4-1.5 blocks from him and Drop's mob list empty. Sloth's tank was first seen from the Quiz and
  pinned to a puzzle room. Only an uncleared mob room (`homeable`: NORMAL/RARE/CHAMPION, not cleared on the map) is a home now;
  otherwise the mob counts where it stands until it is seen in one, and a home that turns cleared is dropped. Testkit
  1123-sim-ac-chaser. Read the logger's acruns K lines (`m=` is the room's starred list) against the session recorder's
  `world entities` positions to find a mob next to him that the room did not list.
- A mob that wandered out before the clear began (wandered-mob-1126, his 11-26 4:00 PM F7): Leaves' Speedy Zombie Knight walked
  through the Quiz door while Auto Secret ran (no Auto Clear, so nothing homed it) and stood at -103,71,-182, two blocks past
  Leaves' edge in the Quiz, from 15:59:05 to the give-up at 15:59:23 (logger `world entities`); the run first saw it in the Quiz, a
  puzzle, so it counted there and Leaves' `m=` stayed empty. Now `adoptStrays`: with none of the room's mobs in sight, a seen mob
  within 16 blocks of one of the room's open doors in a neighbor that is cleared on the map or no mob room, with no home in another
  uncleared room and no other uncleared mob room's door into that neighbor nearer it, is homed to the room; an uncleared
  neighbor's own mobs are never taken (nor, since starsearch-1223, those of a neighbor cleared with them alive). Door-side roam spots (4 inside each open door) come on top of the 4 quadrant spots, and the
  give-up line ends "a mob may have left the room". Testkit 1126-sim-ac-wandered (cleared / known / guard).
- Back at the Quiz early (same runs, 5 of 12 countdowns with 68-111 ticks left, 2.4-4.1 s standing): every one was "none fits"
  - no secret route fitted there + route + back, and a cut-short mob clear needs `QUIZ_GAP_PART_MIN_LEFT` (100) ticks left. At
  13:21:21 (68 left) Small Stairs next door cost 22 there + 18 back + the 20-tick spare, 8 ticks of work; at 12:59:55 (90 left)
  Prison Cell's route came to 100. The log does not say which mob rooms were weighed (quizGapMobClear logs nothing when it picks
  none), so whether a cut-short clear would have paid is unproven; filling such gaps means a shorter spare or arriving late,
  his call. Not changed.

- Quiz gap finishes what it started (acquizlate-1123, killer560 11-23 4:14 PM: "I would rather it get back a second late than a second early ... no time limit on how late it gets back just as soon as it finishes what it set out to do"). The acplan2-1121 cut (`quizGapCutDue`, cancel Auto Clear at countdown <= trip back + 20) is gone: it was why 5 of 12 returns in his 11-23 log were early. A gap clear or route runs to its end, then `decideQuiz` goes back at once (left <= 0 starts nothing new). Starting is unchanged (fits with the 20-tick spare, or up to 100 late, `QUIZ_GAP_PART_MIN_LEFT`). Side effect seen in sim: a far room (Dragon, 6 rooms away) cleared to its end can leave no etherwarp path back ("Room hop failed ... no warp chain") and Auto Secret stopped "nothing left it can reach" (1121-sim-acquiz-return-party, one floor of two); the case now fails on any "cutting the clear of" line.

- Stranded on a block with no warp chain out (acquizlate2-1123, found by acquizlate-1123's 1121-sim-acquiz-return-party on 26.3 and 26.2): a Quiz-gap clear in the Dragon room ended on -63,-22,-175, where the planner finds no chain to any door ("Room hop 1 of 6 failed"); every trip failed from that block, the rooms were dropped one by one and Autopilot stopped "nothing left it can reach" with 0 of 3 answers. Auto Clear itself got in by single hops (`tripTo`), which the planner does not reverse. Fix: `AutoClearFeature` keeps the last 8 blocks its trips left from (`noteStand`); on a no-path trip failure Auto Secret warps back one hop to the newest of them (onto the block UNDER the stand: the stands are feet blocks, and the first version aimed at the feet block itself, which the planner refuses as "not solid", so it could never act), then plans again; one recovery per block, so a failed one ends as before. `ClearExecutor.sendHop` notes each hop's origin, so a chain's middle landings are there too. FOUND 11-23 (acquizlate2-1123, probes in the pinned case): the Dragon pocket -63,-22,-175 cannot be left at all in the sim: no ShortWalk plan (stone-brick stair under barrier blocks on one side, solid walls, ceiling 12 up; a slit one block high in the south wall is all that joins it), and no warp chain even back to the hop origin -59,-23,-182 that put him there (the entry ray skims the slit low, the reverse ray from the 1.54 eye cannot). Nothing on foot or by warp helps there; only not landing there would. Before the cut was removed the cancel usually fired earlier, with him still outside such a pocket, but origin had no recovery either: a clear that ends on such a block (or a hand-placed player there) stopped it the same way (pre-existing, only more likely without the cut). Testkit: 1123-sim-acquiz-party-pinned replays the failing floor by map code and puts him on that block after answer 1 (the sim's timing differs run to run, so the floor alone does not repeat it); it fails on the acquizlate-1123 jar and still fails with the recovery (sealed pocket, see above). (Since acquizlate3-1123 it no longer puts him there by hand: it fails if the clear itself ends in the pocket.)
- A fence post blinds the warp grid (ap-blood-melon-1129, his Melon 11-29): standing beside a spruce fence post with his feet and eye in its BLOCK (off its box), the planner reads the block as a wall, so "start 0 landing(s)", every trip and the recovery warp failed from there (~16 re-decides) until he pressed A, walked 1.3 blocks and a 4-warp chain went at once. `autosecret/WalkOut`: on a no-path trip failure with a collision box in his feet or eye block, ShortWalk to the nearest open block within 2, let go of the keys there and decide once he has stopped (a warp aimed while he still slid never landed and, with his attacks, drew default-Grim Simulation). Testkit 62-argrim-1129-walkout and -same-walkout-use/attack/swap/second (default and experimental Grim).
- A trip that fails before it begins is booked to the trip before it (ap-blood-melon-1129, his 11-29 Tomioka): `goClear` marks the room in clearsDone, then `pathToRoom` failed before `beginTravel` set `trip`, so `tripFailed0` read Creeper Beams' PUZZLE trip and took the wrong room out of puzzlesDone; Tomioka stayed "done", was never a candidate again and blood opened at 293. `pathToRoom` now sets `trip` first. Testkit 1129-logic-ap-blood-melon.
- A room's mob deep in a solved neighbor (ap-blood-melon-1129, his Basement 11-29: its Zombie Commander stood in a solved Ice Fill): `adoptStrays` took a stray only within 16 blocks of the door, and roam gave up after one spot because three looks left every other spot under 8 blocks off. A stray now counts anywhere in a neighbor done on the map (an unsolved Ice Fill is never done, so its floor is never crossed for it), and while fewer than 4 spots were tried a spot 4 or more blocks off is taken (`roamPick`). Testkit 1129-sim-ac-stray-solved, 1129-logic-ap-blood-melon.
- Never land where no way leads back out (acquizlate3-1123): the 11-23 hop into the Dragon pocket was not a miss: two bats from -70,-24,-181 hit the cobblestone wall, the cover plan then picked -63,-23,-175 as the block reaching that Zombie and a 3-warp trip landed exactly on it. The Dragon capture holds 551 barrier blocks recorded from Hypixel, so the pocket is real. `AutoClearFeature.noExit` judges a block once per room (bounded 256, plan time only): a direct warp, a `ShortWalk.walkExists` walk or an `EtherwarpPathfinder.chainExists` chain (25 ms; out of time counts as a way out) back to the room's ANCHOR (the block of its first check), else the block goes in `noExitStands` and the cover plan, kill plan, sceptre stands, roam spots and Hyperion hops leave it out. Two holes found by the first fixed jar: judging the way back to where he stands NOW passed a block inside the pocket (a walk back to the pocket's corridor, which he was already in), and a roam-spot trip whose block "cannot be reached" was planned NEAR it and landed in the corridor, which only the asked block had been judged for. Hence the anchor and `ClearExecutor.etherPathFast(to, complete, nearVeto)`: a plan ending near its block is refused (the trip fails as no path) when its real stand fails the veto. Testkit 1123-sim-ac-pocket (Hyperion only, hops off, a starred zombie at -62,-22,-173 inside the pocket); the setups with bats reached the mob from outside and proved nothing.
- A sliced way-out check must hold the trip until it answers (acquiz-two-fails-1127): since acpocket-perf-1124 the chain search runs 2 ms a tick and a block counted as having a way out until its verdict, so under main-PC load (first slice unanswered) the mob trip onto -61,-23,-176 left at once and landed in the Dragon pocket 0.5 s in, while an idle PC answered in one slice and passed (same jar, 3 of 4 lane runs failed, 11-27). `AutoClearFeature.exitPending` now holds mob trips, roam spots and roam-to-known trips (Hyperion hops already were) and moves that block's search to the front; a verdict that lands while held replans as "found just now". The case forces 0.2 ms slices (`exitSliceNsForTest`) and asserts "waits for its way-out check", so it no longer passes by PC speed.
- A held trip must never wait for slices of a search that will run out of time (ptam-wayout-budget, his 11-27 Mage clear on the acquiz-two-fails-1127 preview): Mage's chain searches back to the room's anchor always used their whole 25 ms ("unknown (search out of time)", 12 slices), so each held trip stood 12 ticks for a verdict that let it go anyway, and searches queued one after another (47+29+12 idle ticks at 10:45:21). The search now runs its 25 ms on the `killer560smod-wayout` pool (2 daemon threads, own grid, like the planner's) and the verdict is read the next tick, or at once by `exitPending`; the log line says "answered N tick(s) after it was asked". Hook `exitDelayMsForTest` holds each search back so 1123-sim-ac-pocket still exercises the wait; testkit 1127-sim-ac-wayout-nowait (full speed, longest trip wait <= 2 ticks) fails on the sliced jar.
- The 96-tick stand before answer 3 (1121-sim-acquiz-return, 11-23) was not an early return: a route trip failed ("could not warp to its start node") and only a 116-tick round trip was left against 97 ticks, marked "(too long)". The case no longer bounds idle ticks; it fails only when a round trip NOT marked too long is passed over for "none fits, waiting at the Quiz". Mob-room clears that quizGapMobClear weighs are not logged, so they are not judged; whether to start a slightly-too-long task (owner: late over early) is still his call.

- Back at the Quiz early again (quiz-early-1126, his 11-26 3:56-3:58 PM runs, logs killer560s-mod-logs/acrun-1126-pm-latest-1559.log): 3 of 6 countdowns went back with 94-121 ticks left and stood 45-95 ticks. Not the day's ships (no Quiz code changed). Every one was decided on the tick a route ended while its last secret was still registering (`leaveWaitRoom` set), and `quizGapClearHere` / `quizGapMobClear` returned false in that wait (gates from before `handToAutoClear` could hold a clear behind the last-node wait, 73421edb1), so no clear was weighed; every route was "(too long)" (Mural 102 of 110 failed the 10-tick spare). Fix: both gates gone (the wait holds the clear's first warp as before), and `quizGapPick(loose)` falls back to the least late route, which `decideQuiz` takes while the countdown is over the trip back + 20 (`quizTripBackTicks`). The "back to the Quiz" line now says the trip back and whether work was left. Testkit 1126-sim-acquiz-early (14-node routes, Auto Clear Rooms off once Oruo begins) and 1122-logic-quizgap-pick (his 11-26 numbers). Same visit: Auto Quiz pressed nothing on "How many total Fairy Souls are there?" (ours 289; options 285/293/291) and his own click failed the Quiz: alpha-server numbers like 11-23's Hub question, which he said to ignore (quiz-answers.json unchanged).

## A name tag that trails its mob (dropaudit-acstarred, Small Stairs 13:21 on 11-23)
- `MobEspFeature.resolveMob` tied a starred tag to its mob by id - 1, else by a box one block under the tag. A tag that is a NEW stand
  (no body at its id - 1) next to a fast mob (Speedy Skeleton Soldier, tag 1+ blocks off) matched nothing, so Auto Clear's mob list
  dropped to 0 while the starred mob stood beside him and it gave up "no starred mob is visible". Now a second, wider search (2 blocks
  sideways, 3 below) takes the nearest mob no other tag has claimed (`nearestFreeMob`). The real tag/body ids were not logged that day
  (the logger's TG lines came later), so the sim case 1123-sim-ac-taglag swaps a zombie's tag for a later-id stand 1.8 blocks aside; it
  gives up on origin and kills the zombie on the fix.
- That wider search also stole neighbors (highlight-random-mobs-1125, killer560 11-25: the highlight marks "random mobs"): a tag
  whose mapped mob was gone was matched AGAIN, so a plain mob within 2 blocks of a starred one that died under a lingering tag became
  starred, highlighted and kept in KNOWN_STARRED (and Auto Clear's list) until it died. Now a tag keeps its first mob for good (gone
  = no mob), and the search skips a mob whose id + 1 stand is a plain heart tag: his logger census (11-24/25, about 1,300 starred
  tags) put every starred tag at its mob's id + 1 (Withermancer + 3), so that stand is the mob's own unstarred Hypixel tag. Testkit
  1125-esp-starred-death-neighbor and -plain-tag-neighbor fail on origin. Whether a real Hypixel tag outlives its mob is not yet
  seen: the logger's `hl orphantag` line records it.
- A tag can be on the client BEFORE its own mob, beside another starred one (the sim tracks stands 160 blocks and mobs 128; on
  Hypixel 13 tags in 27 logged runs, after a warp). The position search gave it that neighbor for good, so its own mob never had a
  star: not a target, not highlighted, the room given up with "no starred mob is visible" (3 wrong pairs in those runs, 2 for good).
  Now the mob one id below (three for a Withermancer) replaces a match by position as soon as it is there, and the search skips
  every mob with a tag of its own, starred too. Testkit 1225-esp-starred-tag-first fails on origin.
- Tombstone 13:02 (give-up with m=0 and the room not green) is NOT this: its starred mobs were dead and three unstarred "[Lv173] Undead
  Skeleton 360k" stands were in the room; whether those keep the room open is unproven (needs the TG/GS logger lines of a real visit).
- A "wrong Quiz answer" at 13:00:06 was his own click: Hypixel changed "How many Fairy Souls are there in Hub?" (options 83/81/85, ours
  says 80), so Auto Quiz pressed nothing. quiz-answers.json waits for the real number (83 or 81).

## Kill to first warp (acoptimal-next-1124, 2026-11-25)
- AutoClearFeature.tick runs BEFORE ClearExecutor.onTickStart in the same START (both default phase, Auto Clear registered
  first), so a trip Auto Clear starts is already seen by that tick's onTickStart; no extra "send now" hook is needed.
- Three things held a one-warp trip's warp a tick after the kill was seen: (1) the sneak was pressed only once the trip
  existed; (2) runPlanned's Hyperion->AOTV swap made `hasSwappedThisTick` true and onTickStart's sendNow slot refused a use on a
  swap tick (now allowed when the swap went out at once inside the tick, `swappedInTickOn`: slot then use, vanilla's order);
  (3) a sneak sent one tick before is "fresh" (ZeroPingEtherwarp.sneakFresh) and doInteract waits a tick unless one look lands
  from both eyes. Fix: primeWarpAfterCast holds the sneak from the in-place cast's own tick (its use leaves in handleKeybinds,
  ahead of that tick's input packet, so it still goes unsneaked). Testkit 1124-sim-ac-presneak: gap 0 trips 0 -> 11 of 16
  rooms, room ticks 510 -> 465. Diagnose such holds by logging `waitReason` right after onTickStart's doInteract.

## Held hops, edge looks and the menu unsneak (acclick3-1125, 2026-11-25)
- A hop held behind a block click goes from the SETTLED eye (+1.0), but graph edges are aimed from the +1.05 landing. An edge
  that clears leaves or grass by about 0.05 drops onto them once he settles, and replanning took the same edge again (stored
  trips too) more than 300 times. Fix: when the held re-aim finds no ray, `TripCache.dropSettledMiss` bans that stand->landing
  edge in every plan for the floor (`WarpGraph.SETTLED_MISSES`, capped at 64) and drops the stored trips that use it. This is
  geometric, so it happens on Hypixel at any height (1015-sim-clickgap).
- The mod's `look()` uses Math.sin, while the server (and 1.8 Hypixel) uses a sine table. They differ by about 1e-4 rad, and on a
  look through a block's exact edge or corner that decides whether the ray hits. `RightClick.serverRay` traces every look model,
  and a use that would pair with an unpaired click (`unpairable`) is nudged off the edge first (`RightClick.nudgeIfUnpairable`,
  used by Auto Clear's bat/aim-and-hold use).
- A menu click (setScreen releaseAll, Inventory Walk's menuStoodTick) sends player_input shift=false in that tick. An
  etherwarp use behind it is then a transmission: a real Instant Transmission on Hypixel, and a silent no-op at y 69 pitch down
  in the testkit ("never landed", 62-argrim-1122-same-plan-openclick). ClearExecutor.doInteract waits until the server has
  heard the sneak again.

## Searched trips a tick late (acoptimal-next2-1125, 2026-11-25)
- A trip whose path is SEARCHED (ClearExecutor.plan, the planner thread) handed its result back through `client.execute`, which
  runs only after the tick that started it has ended, and startQueue then left `sendNow` false: every multi-warp trip after a
  kill left a tick late even when the search took 1 ms (137 of 251 kill-to-warp gaps on 1020-sim-ac-speed's 6 floors; all
  gap-0 warps were "no search, direct" trips). Fix: plan keeps the Future and a run-once hand-back; onTickStart (after Auto
  Clear's START) waits up to SEARCH_WAIT_NANOS (4 ms) for it, runs the hand-back there and sends the queue as a cached trip
  does (sendFromThisTick). A slower search falls back to the old hand-back. Testkit 1125-sim-ac-searchtick.
- The remaining late searched trips mostly waited in the planner's QUEUE (5-10 ms behind a warm-up or TripCache slice), not
  in the search itself; the classify/show scripts in C:/kmtest/jars/acoptimal-next2-1125 split gaps by source.

## His menu click while Auto Clear walks (acoptimal-next2-1125b, 2026-11-25)
- After failed etherwarp trips Auto Clear walks (ShortWalk, sprinting), and his container click then went right behind the
  tick's sprint input: GrimAC MultiActionsC (lane1125-0321 on trip-openclick; origin draws it too once it walks). A raw
  STOP_SPRINTING after the tick's movement packet is GrimAC Post, so InventoryWalkFeature.holdForWalk holds his menu packets one
  tick: the walk yields that tick's keys and sprint (ShortWalk.YIELD_KEYLESS), vanilla tells the server before its movement
  packet, and the packets go at the next tick's start. Testkit 62-argrim-1125-walk-openclick (every trip priced out).
- The sneak stand-up's raw input after a tick's end was followed by a short walk's first input in the next tick: two inputs in
  one GrimAC tick (BadPacketsZ, experimental). standUpForMenu now has the walk repeat the input just sent (YIELD_REPEAT).

## Searched trips queued behind the warm-up (acoptimal-next3-1125, 2026-11-25)
- The full floor graph warms for 12-20 s of every sim floor (19,000 landings), in 10 ms slices on the planner thread that
  checked "a click is waiting" only between slices, so a searched trip queued 5-15 ms behind one (37 of 213 on 1020-sim-ac-speed's
  6 floors) and missed the 4 ms in-tick wait. Fix: `WarpGraph.warm(..., yieldTo)` (only the background tickWarm passes it; a
  click's own finishWarm never yields) also stops after the node in hand per worker and after the field in hand. Queued >= 5 ms
  45/223 and 39/208 -> 3/211 and 4/210, plan wait 63/57 -> 19/20 ticks, room ticks 2719/2676 -> 2604/2601 (-3.5%). Testkit 1125-sim-ac-warmyield reads the "queued X ms" of every [Path] running line.

## Sneak primed while any mob is left (acoptimal-next4-1125, 2026-11-25)
- After acoptimal-next3, 59 of the 67 one-tick-late warps on 1020-sim-ac-speed's 6 floors followed an in-place Wither Impact
  whose primeWarpAfterCast DECLINED: a mob the blast missed stood within a cast across (16 blocks), so the sneak went down only
  on the kill's tick and the warp waited at ClearNode.doTeleport (`getLastSentInput().shift()`) for it to be heard. Fix: prime
  whenever any unhit mob is left. ClearExecutor.primeSneak now holds only the input of the tick it is asked on (castPrimedTick;
  primeNextWarp's END-handler prime still lasts through the next tick), so on a kill tick that leads to a cast across, a hop or
  a walk nothing asks again and that input goes unsneaked.
- The hop then turned twice: on the kill tick the client still crouches (the pose follows the last input), and
  WeaponReach.hyperionHop aimed from `player.getEyeHeight()`, ~1.3 degrees off the standing look it got the next tick (12 hops
  2 ticks late instead of 1). Hyperion casts and hops are aimed from WeaponReach.STANDING_EYE (KillPlanner's aimed looks too).
  Classify warp gaps with C:/kmtest/jars/acoptimal-next4-1125/g1.py-g3.py (g3 reads a probe jar's prime verdicts).
- His right click in the tick Auto Clear TURNS for a cast (aimAndHold) went out in that tick's handleKeybinds with the new,
  unheard look: his own Wither Impact flew the cast's way and killed its mob first, so 62-argrim-1122-same-plan-use saw plan
  casts 0 whenever that mob was the plan's only cast (2 of 3 on the merged jar; the same ride shows on every jar before it,
  only by chance on a mob the plan needed). aimAndHold now puts the turn off a tick while hisUseClicksQueued > 0 (never two
  ticks running); the row asserts no Hyperion use goes on a look the server had not heard. Path warps' AOTV clicks still ride
  the path's look (his etherwarp lands on the planned block; Grim clean).

## Moved off the kill plan by the server (acoptimal-next4-1125-fix2, 2026-11-25)
- His own Hyperion click (or any correction) mid-room teleports him off the plan's next step; the plan was then left and a new one
  had to beat the old choice by the full margin again, so the plan often stopped acting (62-argrim-1122-same-plan-use 2 of 5 on
  default Grim, "left the kill plan at step 4 ... plan casts 0"). Now `leavePlan` checks `corrections` against the count when the
  plan was taken: a move the server made gets a plan from where he stands with no margin (`KillPlanner.Job.keep`, best = old + 1),
  and the old choice sends nothing for up to 2 ticks while it comes (`waitingForKeptPlan`), at most 3 times a room. A move during a
  plan etherwarp is the trip's own to plan again (Path), so it never reaches this. Testkit 62-argrim-1125-plan-moved shoves him on
  the plan etherwarp's landing.
- 62-argrim-1117-achype's "no Wither Impact across" (11-25) was the row, not the mod: since the kill plan (3453a2b86) takes that
  layout, its cast across logs "Wither Impact (room plan) ... 2 mob(s) in its blast" instead of "Wither Impact across"; the row
  counts both. No lane had run it since 11-19.
- 62-argrim-1122-planprobe run AFTER the plan rows in one session draws one Simulation (.089) after a 2-warp path landing on the
  merged base without this fix too (m0 exp-rows); alone it is clean (m0 and fix, def). Fixed in acnohype-1125, see below.
- (acnohype-1125) A Hyperion that vanished from the hotbar mid-clear (same-plan-use, default Grim) was GrimAC 2.3.74's answer to
  a block click it refused while a teleport was pending: CheckManagerListener resyncs the held slot from lastSlotSelected plus
  the item in hand read off the server thread, so a swap-and-turn in the same tick as his queued right click, with an etherwarp
  landing in flight, wrote the AOTV into the Hyperion's slot. Fix: aimForLanding does nothing while hisUseClicksQueued > 0, and
  aimAndHold waits up to WEAPON_WAIT_TICKS (10) for a missing weapon before it stops. Testkit 62-argrim-1125-hype-resync puts a
  stick (not an AOTV: the server still holds the Hyperion, so an AOTV picked for etherwarps casts Wither Impact server-side)
  in the slot until the mod reaches for the Hyperion; an origin jar stops "no Hyperion in the hotbar".
- (acnohype-1125) The planprobe Simulation 0.089 after walk-openclick was a walk whose first keys and turn went out in the very
  tick the client answered its own Wither Impact's teleport (accept_tp, then a sprint start to a new yaw); the later accept_tps
  were Grim's setbacks. ShortWalk now holds a walk's first keys for the tick a server teleport is answered (hook in
  LiveMapPacketListenerMixin, counter teleportHolds). Origin flagged 2 of 2 (def, exp); fixed clean 4 of 4 with 3-5 holds.
- **A refused plan says why, once** (la-warpmiss-1126, his 2026-11-25 15:34-15:40: five bare "Failed after Nms"): `EtherwarpPathfinder.lastRefusal` is set at each refusal (nothing to stand on, no warp chain from here, every door locked, block unreachable) and `ClearExecutor` puts it in the chat line and `lastFailReason()`; while Auto Secret runs the line is only logged and Auto Secret's own "Couldn't get to" carries the reason. A start-node or walk-node go-to with no path is a FAILED trip (recovery warp, retry count), never "arrived" because he is in the node's room: it used to wait 40 ticks and say "did not arm". Testkit 1126-im-failreason.

## The entrance gate's barrier window, overhung doorways and the Hyperion's own drop (autopilot-clears-1126, his 11-26 clears)

- Hypixel's gate does not go straight from bricks to air: the infested bricks turn to BARRIER one tick after Mort's
  line and to air 15-16 ticks later (every run of logger session 20261125-232944-36672). With the map in hand
  `ClearExecutor.closedEntranceGate` saw no bricks and called the gate open, so trips planned in that window met the
  barriers ("Room hop 2 of 5 failed") and the first warp went 20-90 ticks late, and the key room walk failed its 4
  tries in 4 ticks and gave the room up. Barriers in the doorway now count as the gate (`entranceGateShut()`), and the
  key room walk waits on a shut gate instead of spending a try. Testkit 1126-sim-ac-gatebarrier.
- An Entrance whose roof overhangs its doorway (roof 98 over the gap, 01:08 and 01:18) read as a connector in the world
  scan, so before the map the Entrance had no door and Dungeons Autopilot saw nothing to reach. The gate's bricks at
  y 69 make the gap a door whatever the roof (`LiveMapFeature.doorGap`); a door next to the ENTRANCE room counts as
  the entrance door even when the map types it as normal. Testkit 1126-logic-acclears-doorgap.
- An etherwarp onto a carpet lands 1.05 above its block; a Hyperion cast in place (pitch 90) while falling is moved to
  the floor by Wither Impact itself, 2 ticks after the use. A position packet within 6 ticks of Auto Clear's own use
  press and on its look is the cast's teleport, not a correction (`castOwnTeleport`). Testkit
  1126-logic-acclears-castteleport.
- Not pinned: a first warp judged 5-8 blocks off (01:01:29, 01:07:15). Once, uses 1 and 2 of a one-per-tick chain got
  no answer and use 3 was judged from the start; once a stray use with the server's old look went out the tick Secret
  Aura opened a chest. The logger's `req by=` named only the `@Invoker` frame; it now names the mod caller (logger
  c11678c), so the next such clear shows who sent it.

- A door's stand is never across the door (entrance-noroute-1126): Door Only's trip to Blood's door 41 on a sim F7 had
  its approach (-57,253,-139) in a chunk the client lacked while Blood's side was loaded, so nearestEtherwarpable took
  -57,253,-128 INSIDE Blood; the planner found no room route there ("No ROOM route from room 16 to room 17", every
  tick) and he never left the Entrance. Not the entrance gate change of c6d2fd790 (doorStand predates it). Fix: doorStand
  and both nearestEtherwarpable searches keep only the approach's side of the lock block (TeleportUtils.sameSide); the
  approach chunk missing on the client then falls to the planner's view, which finds the approach. Testkit
  1126-sim-ac-entrance-exit (4 floors; floor 2 is the one).

## A trip's item swap ahead of his own right click (greenroom-fix-1126, 2026-11-26)
ClearExecutor swapped to the warp item at START (a trip started from a START handler, `sendFromThisTick` / `swapById`) while
his right click sat queued for that tick's `handleKeybinds`; `doInteract` then held the hop for his click, but the slot
was already the AOTV, so his stick click went out as a 12-block Instant Transmission (1126-hx-greenwarp-same-use, about half
the runs). `swapById` now holds while `AutoClearFeature.hisUseClicksQueued` is above 0; `doInteract`'s own item check swaps
the next tick. Test his click with `SameTick.Act.USE_CLICK` (queued, visible at START like every real click), not `Act.USE`
(a bare use_item sent after every START handler, which no START actor can see and no player sends).
That hold alone made it worse (greenroom-fix2-1126, read off the wire with the case's WIRE dump): `ClearNode.doTeleport`
took swapById's `false` for "no item" and cancelled the trip, so every leg asked in a tick his click was queued ended with
no swap, no use and no word (11 of 12 legs "warp missed", then a walk). A held swap now sets `swapHeldThisTick()` and the
node waits; only a missing item cancels. And with the AOTV already in hand while a hop waits (sneak, turn), his click still
rode it (wire: t194 carried 2, t195 HIS use_item with the diamond shovel, t196 the hop): `doInteract`'s his-click hold now
gives his slot back first (`handBefore`, the slot before the queue's first trip-item swap; -1 when he held it himself), so
vanilla sends slot then his use, and the hop's own swap goes with the hop next tick. 1126-hx-greenwarp-same-use 6/6 on
default and experimental Grim after; it now also fails on any use with the AOTV in hand on his level look.
The gate hold had the same fault for its whole length (gatehold-aotv-click-1126): `tickGate` primed the held first warp as
Auto Secret's hold does (`primeFirstWarp`: AOTV swapped in, body turned), so every right click of his while the gate was
shut went as an AOTV use (1126-hx-firsttrip-gate-same-use, experimental Grim: 39 uses; origin's tickGate and primeFirstWarp
are the same code, so it predates the prerun work). The gate hold now keeps only the sneak (`primeFirstWarp(.., inHand=false)`); the
swap goes in the release tick's START from `ClearNode.doTeleport` (`swappedInTickOn`) and the turn and use follow it in the
same START (`doInteract`), so no tick is added. Only when a block click is unpaired at release does the turn cost the one
tick every hop pays then (`RightClick.mustTurnFirst`). Auto Secret's last-node hold (`tickHold`) still primes in hand.

## The green room spawn ledge hides the gate floor (greenroom-fix-1126, 2026-11-26)
In the sim Entrance he spawns on a ledge 3 blocks up, behind a stone brick slab at his feet level, and that slab is the first block
on every straight line from his eye to the floor by the gate, so a one-warp look onto any stand there does not exist. GreenRoomStart
then plans warps (`ClearExecutor.etherPathArriveInRoom`). That trip stays in the green room, so it must not get the shut-gate hold
every pre-start plan gets (`closedEntranceGate`); with the hold it waited for the start. Once the warp is out, GreenRoomStart gives
his hotbar slot back (never behind a use in one server tick), or his next right clicks ride the AOTV as Instant Transmissions.
## A trip starts, and is planned again, from the air (aclt-airstart-1223, 2026-12-23)
- Hypixel takes an etherwarp from the air (37 of 41 uses in a real fall on his 19 runs of 12-23 were answered by a landing),
  so `AutoClearUtils.canPath` asks only about the room, never the ground. `ClearExecutor` aims the first warp from where he
  is as it goes (`aimedFrom`: at START, for a plan handed back while he fell, in `doInteract`); with no line from there a
  block down, the goal is planned again. A search from the air that finds nothing says nothing about the block he comes
  down on: it is planned once more when he stands (`replanStanding`), so a failed trip is always judged standing.
- A WALK still needs the ground: `AutoClearFeature.landingFirst` spends the tick where only a walk helps (a Fel's second
  try, the Wither Key walk, a spot no warp lands on, the walk into a key room). Without it a key walk asked on an etherwarp
  landing (0.05 up) failed for good.
- With the room's mobs already in sight a clear starts in `attack()`, never in `travelToRoom`: that path had its own
  ground rule and its own plan (beamsair-1225, his 12-25 10:38 AM Creeper Beams: last hit in the air at y 82, Pipes next with
  its mobs in view, 17 ticks of falling before the first warp; the kill plan was dropped twice at 3 blocks below its start).
  Now a trip leaves from any height, a hop or chain cast waits to stand only where fall + cast cost no more than the trip
  (`down` in `attack`, `Search.down` in `KillPlanner`: a cast from the air starts on the ground under it), and off the ground
  a plan's start is compared by level distance only (`startsHere`).
- What comes after a puzzle is planned BEFORE its last step (`AutoPuzzleActivity.lastStepFrom`, from the AOTV landing Auto
  Beams already knows, or from a last click's spot while its answer is out): `AutoSecretFeature.planFromLastStep` takes the
  tour's next entry, a clear gets its kill plan (`AutoClearFeature.planAhead`, kept by the `begin` of that room), anything else
  its path (`RoomTour.request` with that one site). A kill plan takes 5-40 ms, so asked for in the clear's own first tick it
  was always too late for the first trip.
- `ClearExecutor`'s START reads the landings BEFORE the hop it still holds, then plans a kept goal and sends its first warp
  in the same tick. After a wrong landing the warps sent behind it still move him: the new plan waits for that many position
  packets, or as many ticks as lay between their sends and one (a Multi Warp burst leaves in one tick).
## Settling onto a slab, and the turn before the deaths (acoptimal-1126, 2026-11-26)
- Every kill-to-warp gap of 3-4 ticks on 1020-sim-ac-speed's 6 floors (25 of ~270) was a FALL: an etherwarp lands 1.05 above
  its block, so onto a slab or carpet he still drops 0.5-1 block (3-4 ticks), and a Wither Impact in place there leaves him
  in the air too. AutoClearFeature.attack waited for `onGround` before any move. A TRIP now goes while he is coming down onto
  a block within 1.25 below and not rising (any height now, see "from the air" below): ClearExecutor.doInteract already aims a queue's
  first warp again from `RightClick.heardFeet`, and Hypixel casts airborne etherwarps. A hop or chain cast is aimed where it
  is chosen and turns a tick first, so those still wait to stand. Counter `settlingTrips`; testkit 1126-sim-ac-settletrip.
- A room plan's cast across after its cast in place turned on the deaths' tick and cast the tick after (24-27 a run): the
  deaths come back 2 ticks after the use (338 of 382 casts) and the use repeats only every FAST_REPEAT_TICKS (2), so the tick
  between carries nothing. `preTurnNextCast` turns there to the next CAST step from the same spot (no sneak prime that tick),
  and the cast goes on the deaths' own tick. Counter `preTurns`; testkit 1126-sim-ac-preturn.
- Diagnose kill-to-use gaps with C:/kmtest/jars/acoptimal-1126/k1.py (gap by kind: AOTV, planned cast, hop) and show.py (the
  lines between a death and the use, each with its tick offset; one `[digflush]` line is one tick).
- Trip retry limit (ac-retry-limit-1126, 2026-11-26): Door Only has no room, so giveUpRoom after MAX_PATH_FAILURES (4) did nothing and a trip that could not route was asked again every tick ("failed (90 of 4)", one "No ROOM route" line each, ~7 a second). Now giveUpTrip: with no room it records blockedDoor and the room he stands in, says why once and leaves that door until he is in another room or its lock changes (nothing else of Auto Clear stops); "No ROOM route" logs once per (rooms, locked doors). Testkit 1126-sim-ac-trip-retry-limit walls him in with stone (no warp can start) and counts 4 failed tries, one give-up line, still running.

## The first trip on the start's own tick (autopilot-prerun-1126, 2026-11-26)

- On the tick the run starts the held map is in hand while the gate's infested bricks still stand (the barriers come a tick
  later). closedEntranceGate ignored bricks once the map was in hand, so the first trip was planned in the shut world, found
  nothing ("fewest-warps graph found nothing ... Room hop 2 of 3 failed") and was searched again: first warp 11 ticks after
  the gate was air. Bricks in the doorway itself now count as the gate; the trip plans through it in 1-50 ms inside the
  15-tick barrier window and goes 1 tick after the client sees air (the harness floor, testkit 1126-sim-ac-firsttrip-prerun).
- Planning it before the start (TripCache entries through the gate) was built and dropped: the Autopilot's first goal is
  Auto Clear's stand block, which TripCache does not plan, and the wants that failed through the gate were searched ~2,300
  times in 100 ticks. Measure what the start's own plan costs before adding pre-start work.
- 1126-sim-ac-gatebarrier flaked on 26.2 from three test races, not the mod: the map's current room trails a fast chain, a
  slow search could run past the 15 barrier ticks, and a room's route start can be its doorway column (New Trap).

## Tiles seen during the visit, the hop before the deaths, and hop counts from the landing (acoptimal-1126b, 2026-11-26)
- The "looking" ticks after a room's last death (88 a run on 1020-sim-ac-speed's 6 floors, main PC) were nearly all one rule:
  `moveOnAtLastDeath` left only when EVERY tile center of the room was within LAST_DEATH_SIGHT (48) of him at the death, so in
  2x2 and long rooms (Mossy, Wizard, Waterfall, Crypt, Flags) he stood until the map's checkmark. A mob in a tile that came
  within sight at any tick of the visit was loaded then and is remembered (`seenMobs`, "lost" while out of view), so the room
  now ends when every tile has been in sight during the visit (`roomSightMask`, counter `sightSeenLeaves`). Each refusal to
  leave after a death now logs "not left at a death yet - <why>" once per reason, so the looking ticks name their cause.
  Testkit 1126-sim-ac-sightleave (after-last-death on its floor 7 -> 1 tick, no room gone back into).
- A hop toward a mob walking ACROSS his line never went (reledger-fixes-d-1128, his 11-27 11:18 PM run, Double Diamond
  ticks 7143-7159: 17 Room Clock "turning" ticks, no use). `WeaponReach.hyperionHop` aims at the box center, a Skeleton
  7.5 blocks off walking 0.13 blocks a tick moves that aim about one degree a tick, and `aimAndHold` turns again whenever
  the aim is over 0.5 degrees from the look, so every tick was a turn. A hop needs no exact aim, only a landing whose
  blast reaches the mob: the tick after a hop turn, the look that turn sent is kept while a dash along it still lands the
  mob in the blast (`hopAlong`, the check `preTurnedHop` already used), and the use goes. Counter `heardHopUses`;
  testkit 1128-sim-ac-hop-walker (the harness walks a starred zombie across his line; a standing sim mob never showed it,
  which is why 1127-sim-ac-hop-refused could not reproduce the wait).
- An old-choice Hyperion hop after a cast in place turned on the deaths' tick and went the tick after (13 a run).
  `preTurnForHop` turns, the tick between the cast and its deaths, to the one-hop hop toward the mob `pickTarget` takes once the
  blast's mobs are gone; `preTurnedHop` keeps that look on the deaths' tick while it still lands the mob in the blast. A cast
  on an etherwarp landing goes 0.05 above the block (not on the ground yet): the hop is worked out from the block top
  (`settledFeet`), or the turn never happened (first try: 0 turns). Counters `preHopTurns`/`preHopUses`; testkit 1126-sim-ac-prehop.
- Coming down onto a slab after a kill, `cachedHops` was counted from the AIR: the dash from there lands elsewhere, so a hop
  was chosen, the hop waited 3 ticks to stand, and on landing the count from the block was another and the trip went then
  (the 3-tick AOTV gaps, 5 a run). The count now comes from `settledFeet`; counter `settledHopCounts`; testkit 1126-sim-ac-settlehop.
- Speed runs on the main PC when the second PC is unreachable: baseline and after on the SAME PC, interleaved (base, fix,
  base, fix). A testkit class that throws on its first case skips the rest, so each origin-must-fail case runs alone.
## Going back for missed secrets, and the green room walk off its path (acrun-1126-noon, his F7 11-26)
- At "nothing left it can reach" `finishPilot` asks `goBackForMissed` BEFORE the wither door. On his run it sent him back to
  New Trap (its Just Cleared route had run; 2 secrets "missed", 9.5 s) and then to Ritual, whose route had stopped for a
  BAT_WAND he does not carry and stopped the same way again (3.5 s), before the door to 6 rooms. `worthGoingBack` now
  refuses a TRAP room always and a room whose route stopped "X is not in the hotbar" while X is still not there
  (`missingItem`, cleared at each start). Testkit 1126-sim-ap-noback-trap calls goBackForMissed with one room at a time.
- Autopilot logged "done SECRET New Trap" at 11:35:27 after the key-room detour without ever visiting the trap: the pick
  stays a candidate (it was visited at 11:36:31), only the log line misleads.
- GreenRoomStart's walk met a block 4 blocks in (logger hcoll at z -181.30) and ShortWalk's off-line check (2.5 from the
  current segment) ended it in its 7th tick; nothing planned again. OFF_ROUTE or STUCK now re-plans from where he stands,
  up to 3 times (his keys still end it). Testkit 1126-sim-ac-greenstart-replan: the server puts him back on the spawn mid-walk.
- Slow last mobs (Mural, Big Red Flag): with no remembered spot the first roam waits ROAM_AFTER_TICKS (40) + lag
  ("looking 42/45" in room time); finding in acslow-1121-state.md, for the in-run timing owner.
- Planner blind to rooms behind wither doors (autopilot-tracker-quiz-1126, his 8:56 PM F7): `Autopilot.candidates` skipped every room not in `dist`, so the plan HUD left them out and a known puzzle behind a wither door waited for "Nothing left on this side" though a key was held. Rooms behind shut wither doors now go in `laterWork` (listed and timed, never picked), and `puzzleDoor` picks the door for a known puzzle when a key is held (Quiz first). Testkit 1126-sim-ap-tracker-alldoors, 1126-sim-ap-witherdoor-puzzle.
- Quiz shown mid Ice Fill: the hard "Quiz before Ice Fill" rule only blocks STARTING Ice Fill; once begun, Auto Secret asks `AutoPuzzlesFeature.holdIceFillAfterSection` every 5 ticks, Auto Ice Fill stops on a finished section's last tile, Auto Secret leaves for the Quiz (`iceFillYieldedToQuiz` fronts it in the Autopilot), and Auto Ice Fill resumes by etherwarping onto the next section's first tile (`resumeSection`). A sim room hidden until revealed: `RoomStatus.hiddenForTest`. Testkit 1126-sim-ap-quiz-mid-icefill.
- `AutoSecretFeature.tick` returns on `holdForPuzzle()` while ANY auto puzzle works, and Auto Ice Fill's free-camera lease keeps it working all fill long, so no phase handler (tickIceFill, tickPuzzleWait) runs during a puzzle and `phaseTicks` stands still: the first Quiz-mid-Ice-Fill build asked its yield there and it never fired (aptq1126-fix). A check that must act DURING a puzzle goes in `tick()` before `holdForPuzzle`, with its own clock; a held puzzle auto releases its camera and calls `AutoPuzzleActivity.ended()` so the trip it yields to is not held too.
- Testkit 1122-sim-ac-greenstart counted warps from per-tick position samples (trainfix gatehold-aotv-click-1126, 26.2): the route's own first hop lands in the doorway and the next hop one tick later, and a sample falling between the two server teleports read the doorway hop as a start-spot warp "inside the Entrance" (failed 3 of 3 on the branch, passed on origin and once on the branch with a trace: same use_item packets, same landings). Warps are now the position packets after a teleport accept (wire), inside = landing short of the door plane, the doorway hop (0..1) allowed. Never judge a hop chain from per-tick samples.
- Insta Clear First's from-room (acplan-insta-warptile-fix-1126): the warp goes over the wall, so decideInstaClear takes a
  known entry from ANY reachable room on its warp tile (`entryKeyFor(layout, room, landing, fromRoomId)`, unnamed rooms count),
  never only a room 1-2 door steps off, and the TARGET room needs no door path (it is usually behind a closed door;
  `dist` had dropped it silently, no log line); a room is retried until an entry matches. Testkit 1121-sim-acplan-insta-warptile
  (seeds a target 8 door steps from its warp room) failed on origin for days because this fix (674df3c46, acplan-1121) never
  reached a ready line, and the case never turned Auto Routes on, which plain Auto Secret needs to start ("Turn Auto Routes on
  first"). A "pre-existing" sim failure may be a case whose partner commit was dropped: check `git branch --contains` first.

- A failed Auto Clear trip while the floor graph is still warming (GO just opened the gate; a loaded PC) is no proof: the planner ran out of time ("not a proof of no way ... timedOut true ... warm false"), and each retry also pauses the warm-up. Four such failures in 2 s gave the wither door up for good (acflakes-1126, entrance-exit floor 1). They are not counted (6 per run) and the next trip waits for EtherwarpPathfinder.searchReady() (the QUICK graph warm), 10 ticks at most; testkit 1126-sim-ac-coldtrip. The first version waited up to 40 ticks for fullWarm(): the full graph was never warm within 40 ticks of GO under load, so every cold failure cost the whole wait and he left the Entrance at tick 54-56 (1126-sim-ac-entrance-exit's limit is 40; lane1126-2333, acdrops-1127); the retry that then worked planned on the quick graph. Wait for the graph the next search will use, not the best one.
- Insta clear room value (autopilot-instaclear-roomcost-1126, killer560 2026-11-26: "insta-clearing is going to 100% of
  the time be faster than clearing a room itself ... don't just go based off of room size ... Slime is awful ... Cathedral
  is very simple"): the planner had one flat clear guess for every room, so a heavy room's insta clear was worth no more
  than a light one's and lost to small detours. `autoclear/RoomClearTable` (bundled `autopilot/room-clear-cost.json`, from
  `tools/autopilot/build-room-clear-cost.py`: Blood Rush pack boxes per room, the walk through them, height spread and
  miniboss, least-squares fitted to his shared room-costs.json) shapes the guess per room; a room's own learned median
  still wins. Fit 11-26: 0.64 + 0.06/pack + 0.40 per 10 blocks of walk + 0.25 per 10 blocks of height + 1.14 miniboss;
  top Crypt 8.3, Pit 7.6, Waterfall 6.8, Slime 5.5; Cathedral 1.8; bottom 0.8 (Scaffolding, Spikes). Rerun the script
  after br-data.json changes. Testkit 1126-logic-roomcost.
- Only normal and yellow (miniboss) rooms can be insta cleared (killer560 2026-11-26: "it is impossible to insta-clear
  trap or any puzzles. You can insta-clear normal rooms and yellow room"): `AutopilotPlanner.instaType` = NORMAL, RARE,
  CHAMPION; never PUZZLE, TRAP, FAIRY, BLOOD, ENTRANCE. Before this, CLEAR candidates already existed only for those
  three types (AutoClearTargets.isMobRoom), so nothing else was ever credited; the rule is now explicit in instaSavings.
- A trip shows every room on its door path and each of their neighbours, not only the target's neighbours (killer560
  2026-11-26: "I don't want it to jump through the room before quiz if that room is something that it should
  insta-clear"): `AutopilotPlanner.instaBefore(at, .., from)` checks the whole path; Quiz First's walk-in and Ice Fill
  First (Auto Secret's own trips, outside the planner) ask `Autopilot.instaOnTheWay` first, Blood First's rush pick goes
  through `instaNextDoor` too (rush rooms themselves are never credited). Testkit 1126-sim-instacost-quiz/-icefill/-bloodfirst.
- An "insta clear X first" swap must cost what its own trip shows (instaclear-pick-1127, killer560 2026-11-27: "it isnt
  choosing good rooms yet to insta clear"): `instaBefore`/`instaNextDoor` took a 1-star room whose way went THROUGH the
  credited 53-62 star pick (Slime), which was then only passed through and later killed in 4.8 s. `AutopilotPlanner.instaNet`
  now subtracts the credited rooms the swap trip goes THROUGH (and the pick when the swap room is next to it), never rooms
  merely next to that way (instapick-fix-1127: counting those too refused "Gravel first: the way to Flags would show it"
  on 1126-sim-instacost-all, Flags' visit showed Gravel, and 3-4 of 8 armed rooms insta cleared where origin did 6).
  Subtracting the neighbors of the swap room itself was tried again on 2026-12-02 and broke 1127-logic-instapick; instead a
  credited room BEHIND the swap room goes first when its own net is bigger (instapick-1202: standing in Overgrown Chains
  showed Mines). Testkit 1202-logic-ap-instapick.
  Testkit lesson from the same job: 1118-sim-acbloodfirst draws a sidebar "Keys: ... 0x" line on the sim board; left there,
  every later case of the run read 0 keys once DungeonKeys' 2 s chat lead ran out and stalled at its next slow wither door
  ("no wither key"), which looked like a pick regression in 1127-sim-instapick-big and 1126-sim-instacost-quiz. A case that
  puts something on the shared sim board takes it off in its finally. InstaClearStore counts a KILLED/NO_CLEAR visit
  as a failed entry only when the room was not already shown (before unopened/discovered/failed = a kill visit, not an
  insta try; read time only, the saved file is untouched), and Auto Secret's known-entry warp skips rooms the map shows.
  What the fixed floor of 1126-sim-instacost-all can give (instapick-fix-1127, 11 runs on five jars): Gravel, Three
  Floors, Hallway and King Midas every run; Gold (first pick, next to the Entrance) only when the sim's 8-15 tick reveal
  draw is over about 12, since the start takes that long to land its first warp; Buttons and Overgrown never (a room next
  to the one he just insta cleared is shown before the next trip lands: the insta'd room's clear takes ~14 ticks to end
  and the map path search ~8 more). Origin's extra Multicolored came from a trip that hopped THROUGH Hallway: `SimKeyRoom`
  clears a room on any first teleport in, Hypixel does not clear one he only hops through (his Slime), so the sim is too
  kind there (open: make the sim clear only when he is still inside at the reveal). Judge a swap in a sim case by what
  happened to the bigger room (never insta cleared, or cleared before the swap room), never by the swap's order.
  Known entries never steer Autopilot (it credits by unshown map + clear cost). Testkit 1127-logic-instapick,
  1127-logic-insta-killvisit, 1127-sim-instapick-big.
- (141-autopilot-blooddoor-fix, 11-27) The blood door is LEFT-clicked now (WitherDoorOpener logs "left-clicked the blood door"; the wither door and old path still log "right-clicked"). Testkit 141-sim-autopilot matched only "right-clicked the blood door" and failed on origin with "clicked false, air true" while the Autopilot opened the door fine; it matches "-clicked the blood door" now. A test that greps a log line must follow the line's wording when the mod's action changes.
- A route entered at a late start node ran only to the last number (diagonal-short-1127, his Diagonal 11-27: start #12 of 14, #14 lands on #1's block, #1-#11 held 3 of 4 secrets): `RouteExecutor.start` built the run's order from path order with the start's place as the first index, so lower numbers were never reached, and the endgame go-back reran the same three nodes. A node's number means nothing (killer560: "the number for the node does not matter"): `Route.runOrder` wraps past the last node for a run from the route's own start node (or one that carries an earlier run across a walk-gap warp, `RouteExecutor.carryOnNextStart`), `stackWithSkipped` judges "skipped" by the run's order, a walk gap goes to the nearest unfired stretch head, and `goBackForMissed` skips a room whose every node already fired (`RouteRunMemory.everyNodeFired`): in his 11-27 log four of six whole-route go-backs (Pirate, Diagonal, Temple, Rails) found nothing new, and Rails had run all 19 nodes with every await met: rerunning a route that ran in full cannot find the secret it does not take. Testkit 1127-sim-ap-start-below / -start-gap-above.
- A go-back reran the WHOLE route for one missing secret (goback-partial-1127, killer560 11-27: "itll miss a secret and redo the whole room wasting a bunch of time"; Rails 8/9 reran all 19 nodes). `RouteRunMemory.missedNodes` names what can be redone: nodes never fired this run and fired nodes whose secret wait was never met; `AutoRoutesFeature.warpOntoMissed` warps onto the nearest of them and `RouteExecutor.carryAllBut` makes the run that starts there count every other node as fired, so only those run. Nothing named = no go-back (logged). Testkit 1127-sim-ap-goback-partial.
- A go-back was an endgame-only nearest-first pick, so a far room missing one secret was gone back to while cheaper score waited, or after the need was already covered elsewhere (goback-weigh-1127, killer560 11-27). It is now a planner candidate (`AutopilotPlanner.goBack`, `Candidate.goBack`): seconds = trip + 1 + per-node x the MISSED nodes (`AutoSecretFeature.goBackNodes`, the one eligibility check both paths use), gain = `secretGain` of the missing count, offered only while `usefulSecrets` > 0; `chooseFastest` drops go-backs once the need is covered (Party spares too) and `chooseOrdered` holds them until no fresh route is left. Order type `GO_BACK` runs `goMissed`. Auto Secret's own endgame picks the best secrets-per-second go-back, not the nearest. Testkit 1127-logic-goback-expensive/-cheap/-enough. Two base bugs found with it: a go-back from ANOTHER room never ran its node, because the landing's queued node (`addedToFire`, set by `finishArrivalEarly` on the landing tick) was cleared by the room-change branch seen that same tick (now kept when it belongs to the entered room's route); and Auto Secret's endgame without Auto Clear went to the last uncleared room (which hands back) before any go-back, so the go-back was unreachable (now first). 1126-sim-ap-noback-* give their rooms a route: a room with no route has no node to go back for.
- A Quiz countdown opened a wither door only with a key HELD, so once its own room clears dropped the key on the ground it stood at the Quiz for Q2 and Q3 (quiz-tracker-combined-1127, sim 1123-sim-acquiz-return-pinned after goback-weigh changed the early order). `AutoSecretFeature.quizGapDoor` now picks up a lying Wither Key (`lyingWitherKey`) when a door is worth opening and the round trip fits.
- Auto Clear alone had the same hole (quizgap-door-1223, his 12-23 2:50 PM run: 420 ticks at the answer spot, a key in hand, the wither door 5 ticks away): its `quizGapPick` dropped every room behind a door. It now takes one behind a single shut wither door when none on this side will do. A gap that opens a door holds its room by NAME (the map can number its rooms anew while a door opens) and gives the door up when the key is gone or the answer opens (`quizGapLost`); once the door is clicked a falling key count is the server taking the key, not a lost one. Oruo's next countdown is known from the answer on (`QuizState.ticksUntilAnswerable`), 40 ticks before his line: a gap asked only from the line stood those out. Testkit 1223-sim-quizgap-door / -keygone.
- A crypt opened with no Crypt Weapon in the hotbar ended the whole run ("no Hyperion in the hotbar"), and a run stopped in the middle of a prince hunt left the next one on the Crypt Weapon (`princeHunt` was never reset). The Clear Weapon kills it now, `begin()` clears the flag (1223-sim-crypt-noweapon).
- Green room start (greenroom-late-1127, his 11-27 F7 runs: "sometimes it doesnt warp to the door in green room either till after the run starts"): `GreenRoomStart.tick` ended its arm for good (done = true) while `DungeonState.isInDungeon()` was still false, so a key pressed in the join second (before the sidebar names the floor) never warped, and a key pressed in the last second (RunSummary's "Run started" is the "Starting in 1 second." line, Mort speaks a second later) began a warp inside the start. It now WAITS while the dungeon is unidentified (the arming feature ends on a world change), begins nothing once "Starting in 1 second." was said in this world, polls every 4 ticks (was 20) for the door, the ground and the warp runner, and logs each wait or end reason once (`[GreenRoomStart] not acting yet: ...`, `ended: ...`). Testkit 1127-sim-ac-greenlate-loading/-countdown/-lastsecond/-after.
- Ice Fill with the solver off (autopilot-icefill-solver-off-1127, 11-27): Auto Ice Fill only waits ("waiting: Ice Fill Solver is off") when the Ice Fill Solver is off, yet the Autopilot still planned the trip (Ice Fill first, the tour PUZZLE pick, the puzzle-room stand, 60 s + 73 s of waiting). `Autopilot.iceFillAuto()` (auto AND solver on) now gates all three, as `QuizPlan.wanted()` already did for the Quiz. A testkit case that wants the Ice Fill trip turns the solver on itself (it defaults OFF); 1126-sim-instacost-icefill and 1118-sim-acbloodfirst fail the same way on origin (11-27, second PC), unrelated.
- A searched trip whose result missed the START's 4 ms wait stood 3 ticks before its first warp (tl1127-trip-firstuse, his 11-27 ledger: 404 dead ticks before Auto Clear trips' first warps): the planner's hand-back ran between ticks, so the sneak went down only on the next tick, and with `sendNow` off the hop it then worked out waited for the START after. The sneak now goes down while an etherwarp search is pending (`forceSneakNow`, not for a search through the shut gate) and a late hand-back's queue is sent from the next START as an in-tick search is (`lateSearchStart`). Sim floor 0.80 -> 0.54 ticks a trip from start to first warp (testkit 1127-sim-ac-tripfirstuse, which tallies every such tick by the executor's wait state). What is left there is forced by Hypixel: the server must have heard the sneak before an etherwarp use, and in the first tick after it casts from the standing eye, so with no look that lands from both eyes the use waits one tick (`aimForBothEyes`); a swap asked between ticks or from an END handler goes with the next tick, and no use follows it in that tick. Trips after an unprimed Wither Impact in place, a hop or a walk still pay the sneak tick (2 ticks each).
- A late-search Grim case that tested nothing (tripfirstuse-lanefail-1127): 62-argrim-1127-same-latesearch-swap/tp/second failed in the ship lane with GrimAC silent and 0 late starts. Their arena's trips are all one straight warp (`etherDirectFast`, "no search, direct, one warp"), which never reaches the planner, so `testLateSearch` delayed nothing; the worker's green 1s were a stale `handedBackLate` from the case before. The cases now also turn on `testSearchEveryTrip` (every trip searched), and switching `testLateSearch` clears a hand-back not yet sent. A counter read as "the feature acted" must be reset per case, and a hook that slows one code path must be checked to reach that path in the case's arena.
- A landing nothing warps back out of strands the Autopilot (strand-cages-1126, 2026-11-27): the block at Cages' main
  tile center sits inside an iron-bar cage under a cobblestone lid. The planner flew a 5-17 warp trip onto it (how the
  last hop gets in was not traced; the server's own walk from inside lands only on the block itself), then every plan
  out failed (graph, fine search, room by room, recovery) until "nothing left it can reach". It was a real pocket, not a
  cold-graph miss. `TeleportUtils.hasWayOut` (a ray fan, coarse then every 3 degrees) now gates `etherwarpableInTile`
  (next nearest), the planner's tile region and exact goals (refused with `EtherwarpPathfinder.NO_WAY_OUT`), and Auto
  Secret leaves such a target out at once with no recovery warp. Testkit 1127-sim-strand-cages.
- Blood First key wait on a quick rush clear (icefill1127-fix-instacost, 2026-11-27): `Autopilot.clearHoldsKey` was set at the START of a clear from `KeyRooms.guardOf`, which is null while the map has not yet shown the door the room's key opens; a one-mob rush room (Duncan) cleared in 1.6 s, no "waiting up to 1500 ms" followed and Gold was planned before the key came (1118-sim-acbloodfirst). A Blood First rush room that `mayHoldKey` now counts too; the wait itself still only runs while the next door wants a key the team lacks.
- A jar built in a worktree can lack `assets/killer560smod/rooms|puzzles|sounds` (the 11-27 icefill worker's jars had 0 room entries): the sim then says "No bundled room library" and "Quiz was NOT armed" and Quiz / insta cases fail for the jar, not the mod. Check `unzip -l <jar> | grep -c assets/killer560smod/rooms` (136 on a good jar) before calling a failure pre-existing on origin. The Autopilot plans no Ice Fill trip with the Ice Fill Solver off, so a sim run that expects Ice Fill solved turns `IceFillSolverConfig` on.
- Dead ticks before a trip's first warp that only waited for the sneak to be heard (tl1127-sneak-after-impact, his 11-27 "lots of dead ticks waiting on thing"; sim floor on an origin jar: 55 trips, 55 such ticks): a sneak is heard only from the NEXT tick's input, so whatever tick knows a trip is coming must press it then. Now pressed (`AutoClearFeature.primeTrip`) during the room's last in-place Wither Impact (6 trips/11 ticks), while a trip waits on its way-out check (16 trips/26 ticks, the biggest bucket) and two ticks before a roam; never while a Secret Aura click is due (a sneaking right click on a chest uses the held item) and never under a held use of another weapon. Auto Secret set DECIDE in one END handler and decided on the next END (8 per sim floor, all the Auto Clear hand-back landing after Auto Secret's END): it now decides in the same END, or in the next START. Forced and left alone: a Hyperion hop (the HOP phase holds use; vanilla repeats a held use every 4 ticks and a repeat after a sneak casts from the crouched eye, while the next hop aims from STANDING_EYE) and a walk (1 trip a floor; a sneaked walk is slower and the next action is unknown until arrival). Testkit 1127-sim-ac-sneakafter, 1127-sim-ap-decidetick, Grim 62-argrim-1127-same-lastcast-* / -same-decide-*.
- Grim same-tick rows on the achype arena with hops on never cast in place: every cast is a room plan HOP, so a counter of in-place casts stays 0 and the row is vacuous; use the trip row (`caseAutoClearHype(..., true, "[AutoClear] etherwarp toward")`, hops off). Auto Secret's start() in the Grim arena is only ARMED (ArmedStart, no Mort) unless the case calls `runStartedForTest(true)`; 62-argrim-1020-clearhere failed "refused to start" for that.
- A trip searched from the air and handed back late stood off its first spot (tl1127-sneak-after-impact, 1127-sim-ac-tripfirstuse on the second PC: a 14 tick trip priced 3): Auto Clear leaves "while he settles onto the block below", so `ClearExecutor.plan` searches from his mid-air feet. A result taken in the tick still fits (`ClearNode.inside` is 0.32 blocks), but an etherwarp onto a bottom slab lands 0.55 above it, and a result two ticks late (the client thread busy, or `testLateSearch`) finds him 0.4 below the first spot: the queue waited `OFF_START_TICKS`, then replanned as a failed try. The hand-back now sees it (`fellWhilePlanning`: straight down from the search's start and out of the spot's reach) and plans again from where he lands, not counted against `MAX_REPLANS` (`fellReplans`). Not this branch's sneak change and not the stale `handedBackLate` flag of tripfirstuse-lanefail-1127: an older fault the changed kill order reached (the Mines landing at -19, -17, -29 on floor seed ffa2770e). The case now also fails on any tick a trip stands off its first spot past its second tick. 1127-sim-ap-decidetick counted a DECIDE that Auto Secret's END left even when the next START decided it before that tick's input; the case, not the mod, was wrong there (it reads `endTicks` / `decideEnd` now).

## The tick ledger, and Secret Aura's teleport settle (tickledger-1127, his 11-27 morning runs)

- `killer560s-mod-logs/tickledger-1127.py` puts every tick of an Autopilot run (from "[DungeonsAutopilot] on" to off) in one
  class: acting (a packet went out), travel, server-forced (teleport answer, sneak reaching the server, click-gap hold, door
  animation, start countdown), puzzle auto, dead by cause, or unknown. It reads the logger mod's acruns T lines and places the
  game log's tick-stamped lines (AutoRoutes, SecretAura, puzzles) by a per-run offset fitted to the clock. 11-27: 19,131 ticks,
  dead 26%, unknown 6.8%. Rerun it on any later log; the logger's rx= (route step), rc= (Room Clock bucket) and gd=
  (ActionGate denials) columns, added the same day, turn most of the unknown ticks into named ones.
- ActionGate's 6-tick teleport settle held Secret Aura on every route await after a landing (379 ticks in 9 runs, 2-3 a click:
  chosen 2025, refused 2025-2027, body turn 2028, click 2029 after a landing at 2023). The aura re-picks its secret, face and
  turn from each tick's eye, so it waives that settle like Breaker Aura and Door Tap, but keeps the quiet tick after a server
  position (its block click beside a teleport accept is RotationPlace). Testkit 1127-tl-secaura-tpjump (-use, -swap).
- 47 Auto Clear trips etherwarped although their own estimate put hops lower ("~4 ticks vs hops ~2"); handed to
  autoclear-hype-hops-more-1127 (tickledger-1127-hops.py).
- A refused Hyperion hop was held to its timeout (rlf1127-hopblock, 11-28; his 11-27 run, Double Diamond, 14 ticks): the server answers a Wither Impact it will not teleport with "There are blocks in the way!" (the Implosion still goes off), and Auto Clear's HOP phase only watched for a landing. It now reads that line through Auto Beams' matcher (`AutoBeams.isBlocksInTheWay`), ends the hop that tick and etherwarps to the target if it lives (`hopsOffFor`); when a use went out up to 6 ticks before the hop, a line in the hop's first tick is the answer to that earlier use and is not counted. The sim says the line for a dash that goes nowhere (`SimAbilities.setTestRefuseWitherDashes` refuses them for the testkit). Auto Clear logs "hold: idle N tick(s) on <action> - <bucket>" at 3 idle ticks and every 20: the 17 idle ticks after that hop had no line, and the guess that a turn every tick at a walking mob held the use back did not reproduce in the sim (the hop went at once), so it was not built. Testkit 1127-sim-ac-hop-refused.
- First warp cast from a lower spot than it was planned from (rlf1127-swallow, 11-28; his 11-27 run, 30 dead ticks): a trip planned on the landing tick stands 0.05 over the block, and by the time its first warp goes he has settled. `ClearNode.doTeleport` casts the planned look from where he stands, and from 0.05 lower the ray clipped the chest in his own feet block, so the client itself issued a warp onto the chest, the server agreed, `checkLandings` counted it answered and the queue sat "not on any spot of the path" for STALL_TICKS. `ClearExecutor.firstHopOffPlan` now compares the two casts before a queue's first etherwarp and plans the goal again from where he stands when they differ (nothing sent), and the 5-tick off-start rule also holds once every sent warp has landed. A "1 of 1 answered" line is not proof the landing was the planned one. Testkit 1127-sim-pathopt-firsthop-clip.

## Trip prices by warps and distance; the plan hop that never won (hype-hops-1127 fix2, 2026-11-27)

- A trip was learned under the uses it SENT and priced under the warps `warpsTo` PLANNED (1 when one line lands, else 2+),
  so a planned-two trip whose path needed 4-5 uses (55 blocks) was priced 4.2 and took 6.5: 16-23% under on the sim, 27% on
  Hypixel. The per-cell means that fixed it are gone since ac-tripcost-1223 (next section).
- A room plan step that one Wither Impact dash plus the cast from its landing does instead of a trip (KillPlanner hop
  swap after the search, mod 53309c366, not shipped) never fired on 7 sim floors: a dash and a cast cost a turn, a use and
  a fall each (4-5 ticks), a one-warp trip and its cast 3-5. Offered inside the search (1127b/c) it made plans worse even
  where none was taken. The dash that pays is the one whose own blast kills (KillPlanner.CAST, already there).
- A give-up with a mob alive after "no trip lands" skips is not proof of a planner bug (acgiveup-supertall-1127, 2026-11-28): in Supertall the skips were TRUE, the sim had placed the mob in a walled-in shaft (docs/LESSONS-SIM.md, walk check). A second round and replans only stretched the give-up from ~355 to ~1,700 ticks. Before changing a verdict, flood-fill air from the room's doorway to the mob (1127-sim-ac-giveup-sealed does) and fix the placement if it is cut off. Spirit Sceptre's item id is `BAT_WAND`; Auto Clear does not know "SPIRIT_SCEPTRE". Auto Clear does not flip room levers to reach a mob behind a lever gate (not built; his decision).
- A crypt node behind a boom that opened nothing has nothing to kill (reledger-1127pm item 8). His Pipes node #10 BOOM (click on the block under him, pitch 78) is decided by the room's rotation in 7 runs of 7 (11-15 to 11-27): look yaw -137.98 blew blocks and the crypt kill came in 11-22 ticks (4 of 4); look yaw 132.02 changed nothing and node #11 CRYPT held use 32-35 ticks for 0 kills (3 of 3). Booms #7 and #9 of the same route work in both rotations. Why the blast differs is not known, so the aim is unchanged; `RouteExecutor.tickCrypt` now ends at once when every boom fired from that block this visit changed nothing (`boomEmptyAt`; a stack's earlier boom that opened something, or one remembered as blown this run, keeps the old behavior) and `CryptMobs.near` is empty. Testkit 96-ar-1128-cryptnokill.

## What a trip costs: one price, recorded, not learned from scratch (ac-tripcost-1223, 2026-12-23)

- He asked why it ran in Waterfall: a 2 warp trip was priced 25 against a 17 tick walk (it takes about 6; the walk took 19).
  The price was the run's first sample: 27 ticks for "etherwarp to the prince's tomb", really two trips (`RoomClock` never
  closed a trip whose successor started in the same tick) with a 309 ms search between them. Every run began with no
  prices, so its first trip, whatever it was, priced all others.
- `livemap/autoclear/TripPrice` is the only price now, fitted to ~2,100 recorded trips inside rooms: 2.1 ticks + 1.05 a warp
  when one look lands on the block, 3.0 + 1.05 a warp when the route is searched. A guess of 2+ warps takes w + 0.2 + 0.027 a
  block. Between rooms: 4 + 1.6 a warp, 1.1 + 0.066 warps a block, at least 2 warps a room (it was 14 + 2 a warp + 4 a room).
- A run only shifts it: the last 9 clean trips' ticks past the recorded price, each cut to 3, summed over n + 4, so one trip
  moves the price at most 0.6. A median or mean per warp count started empty and was off by more than 3 ticks on 30% of a
  run's first five trips (3.6% now; 18% and 5% over whole runs). Clean = a priced trip to a mob that flew the one route
  planned for it, not failed, no hop held (`ClearExecutor.queueSeq`, `hopsHeld`). Price by `ClearExecutor.queueWarps()`, not
  by the uses sent: those count the cast ahead and refused warps.
- A Wither Impact hop is priced as measured too: a turn tick and `linkMean`, not 2 ticks and then 4 a hop, else every cheaper
  trip price would lose to a hop that never took 2.
- `ShortWalk` ended that walk OFF_ROUTE 4 blocks short although he was on his way: it runs straight at a carrot up to 6 points
  ahead and passes the points between wide, but a point only counts as passed within 0.55, so "off the line" was measured
  from a stretch he had left behind. `next` now moves on to the nearest stretch up to last tick's carrot. A drop of more than
  a step costs 3 ticks in its estimate (he lands and speeds up again).
- A walk to a mob could also stand on its last block for 16 ticks until STUCK (two of his runs in November, and the sim's
  replay of this walk): its reach was tested against the mob's box of the decision, and to the hundredth of a block, so a mob
  that had moved, or his stopping 0.03 off the block's middle, failed it. It now tests the box of that tick, counts him in the
  middle within a quarter block (`standing`), and a walk on its end block whose keys do nothing more ends STUCK once he is at
  rest. Not sooner: at 0.05 blocks a tick he still slides up to 0.1, and an Auto Blaze walk was given up while it slid into place.

## The cast after a trip goes ahead of the landing (ac-cast-ahead-1128, 2026-11-28)

- The ledger's "2-3 ticks after a trip" (his 11-27 run: 99 ticks over 37 Auto Clear trips) was never between a trip's own
  warps: `ClearExecutor` already sends those one a tick from predicted landings (111 of 142 pairs 1 tick). It was the
  Wither Impact in place after the LAST warp, which waited for that warp's landing answer. `AutoClearFeature.castAhead`
  now sends it the tick after the last warp's use, from the predicted landing (`ClearExecutor.landingAhead()`, the last
  issued landing while it is still unanswered; `useAhead` is a bare use_item at pitch 90 through startPrediction, so
  nothing is aimed from where the player is not and nothing moves him). Only when the blast reaches the target from that
  landing, once per landing, never with his own click, attack or hotbar key queued. No switch: the trip's warps never
  had one either.
- A wrong landing needs no new code: `checkLandings` -> `offPath` reports it (`ServerCorrections.report`) and plans again
  from where the server put him; the early cast is simply spent there. Testkit 1128-sim-ac-castahead-blocked puts a stone
  on the last warp's line on the server (UseItemCallback, early phase) after the cast went: 3 trials, 2 with a cast on the
  wrong landing, none with a second correction.
- Second PC, same floor: origin 53 trips at 2 ticks (52) or 3 (1) from last warp to cast, room ticks 394; fix 55 trips all
  at 1 tick, room ticks 365; six floors of 1020-sim-ac-speed 2134 ticks against 2381, every floor faster.
- The RotationPlace x2 the use row drew (62-argrim-1128-same-castahead-use, both GrimAC configs) was NOT the early cast
  sharing a tick with his click, and `hisUseClicksQueued` was never wrong. Read the wire by tick, not the log by second:
  hop at tick A+1, turn down + early cast at A+2 (no click queued), his block click at A+3 on his CAMERA's block while
  the body was still held at pitch 90 for the landing, and that tick sent no movement packet with another look, so no
  look the server heard struck the block (post-flying, one flag per hand half). The hold is `aimForLanding`'s
  (achype4-1117), so the hole was in origin too: origin c6fbc69ec drew the same RotationPlace x2 on this row in one of
  three runs (default GrimAC; his click at "server look 90.00/90.00" right after a kill). There the turn comes about a
  tick before the answer, so the meeting is rare; with the cast ahead the turn goes the tick after the last warp, so
  under a 150 ms connection the look stays down for ticks and his click meets it almost every run. Fix: `aimForLanding` gives the look back
  (`BODY.giveBack`, counter `turnsHandedBack`) on a tick his use click is queued while the look is held down; his click
  goes on his own view, that tick's movement packet reports it, and the next free tick turns down again. Rule: any look
  held over several ticks for something that has not happened yet must be handed back for his queued block click.
- The first jar's other failure (62-argrim-1127-same-lastcast-* "never held the sneak": the early cast replaced the cast
  that primed the next trip's sneak) is fixed by `primeWarpAfterCast(land)` in `castAhead`.
- A same-tick row whose collision depends on chance (his click every third tick against a hold of a few ticks) proved
  the fix in under half its runs: the use row now also clicks in the tick after every cast ahead
  (`SameTick.forceWhen`) and fails unless `turnsHandedBack` moved.
- After the merge of origin/26.3 c6fbc69ec, second PC: all eight 62-argrim-1128-*castahead* rows and the
  62-argrim-1127-same-lastcast-attack/swap/tp/second rows pass with no GrimAC line on default and experimental; six
  floors of 1020-sim-ac-speed QUIET 2097 ticks against origin's 2377 (91 rooms cleared in both).
  62-argrim-1127-same-lastcast-openclick passes on experimental and fails on default "the sneak was primed under his
  open container" (its own counter, no GrimAC line) on this branch AND on origin c6fbc69ec (primed 2): not from the
  cast ahead, open as its own fix.
- Not built: starting the next Autopilot route ahead of the landing (the other 55 ticks of that ledger item); it needs
  `RouteExecutor` to accept a start from `zpFeet` on a trip's last landing.
- Two pc2-simrun submissions at once for the SAME new testkit commit poisoned that PC's Gradle build cache
  (`compileGametestJava FROM-CACHE` with 459 of 622 classes: every run died in 30 s with ClassNotFoundException and no
  summary). Submit one at a time; the way out was a new testkit commit (a new cache key), not deleting the checkout.
## Where the 11-27 "looking" and "before the first action" ticks went (tl1127-roam-looking, his 11-27 session)
- A starred mob still loaded on his client but with no star tag it can read (Hypixel drops tag stands nearer than the mobs: a Redstone Warrior zombie 28 blocks off) stayed in `seenMobs` as not lost, so `knownMobs` left it out and the room looked 40 ticks before a blind roam (Redstone Warrior 41, Mage 43/56, Atlas, Ritual, Withermancer, Layers). It is now a known mob at its current position (`TAGLESS`), gone to at once, or after 2 ticks when it stands within 24 blocks (its tag may only be late), once a visit. Testkit 1127-sim-ac-tagless.
- A Blood Rush spawn spot was spent only by a seen mob within 3 blocks or by standing by it, so empty spots in plain entity range held the leave at the last death ("a mob of the room is still known", 7 rooms) and drew roams in rooms already done (6). A spot within 40 blocks with no living mob within 3 is now spent (`checkEmptySpot`) once the room's mobs are made and it has been in range for `SENT_TICKS`, counted from before the look; until then it is not a roam target and holds the leave. Testkit 1127-sim-ac-spotspent.
- The rest of the ledger's "before the first action" ticks were not Auto Clear's: Auto Secret's last-secret waits labeled AUTO_CLEAR (~46), way-out search holds (~75), the Entrance gate (~54, forced), the server not having sent a room's mobs after the landing (~40, forced), and 21 one-tick rows that are only Auto Clear ticking at START and Auto Secret at END of the client tick.
## The 11-29 ledger: where 16 Autopilot runs spent 29,691 ticks (ac-ledger-1129)
- Read a run from the logger's per-tick records (`~/.killer560smod/logger/acruns/ac-*.log`, one T line a tick with the Auto Secret phase, Auto Clear state, route step and his position), not from the game log: `killer560s-mod-logs/acledger1129/tickbudget.py` and `analysis2.py` bucket every tick, list every stand of 5+ ticks with its game-log line, and split route steps, puzzle visits and map trips. Measured shares: route steps waiting to confirm 24.9% (1,677 steps, mean 4.31 ticks), puzzles 21.1%, travel between actions 11.6%, doors 4.6%.
- A pearl node cannot trust its saved look (ac-trap-1129): the server adds a random spread to every throw, and New Trap's node #3 look struck the hole's lip in his 01:33:09 run (he fell into the pit and the route idled). With the spread left on, the sim fails 6 of 24 New Trap runs on the origin jar (testkit 1129-sim-trap-pearl-spread; 1121-sim-trap-routes removes the spread and so never saw it). `autoroutes/PearlAim` picks the look at throw time (how it picks and the measured corridor: LESSONS-ROUTES.md "A pearl look is picked by its clearance"). Its first version scored the center throw and 26 directions at 1 to 3 sigma on both servers' flights at once; on Hypixel that look passed the slab ring by 1.9 sigma and 4 of his 25 first throws missed. No look from that spot is safe in the sim: the best of that version still missed 2 of 24, landing him 0.49 beside the node on the block 3.5 above it. So a miss is recovered, not prevented: `AutoTrap.tick` sees the trap route stand 6 ticks for a walk (under Dungeon Autopilot's 10-tick walk-wait guard, which 1122-sim-trapstart holds it to) and calls `RouteExecutor.walkGapInTrapRoom`, which walks him into the node (24 of 24 with one recovery walk in the run). The first PearlAim's score moved with where he stood (21 or 29 of 34) because it read his CURRENT eye height, crouched after an align's sneak taps, while the throw waits for shift up: the aim always uses the standing eye. His route is his own capture, so a fix in the bundled routes.json would not have reached him.
- Nothing warps in a trap room, and that includes the recovery from a walk gap (ac-trap-nowarp-1129): in his run 9 the walk-onto align gave up 0.61 beside New Trap's #6, #6 fired beside its hole, and Auto Secret's `warpOntoWalkNode` aimed at #7 at the bottom of the shaft was refused and ended the run. `AutoSecretFeature.tickRoute` now calls `RouteExecutor.walkGapInTrapRoom` when `AutoTrap.isTrapRoom(runningRoom)`: AP3's align when the node is within 1.5 flat (also down a drop), AP3's walk planner otherwise, the same discrete keys and body turn as every trap walk. A gap walk fires the node the moment his feet are in it on the ground: an align carried down the drop stood 0.28 off at the bottom for the whole 5 s timeout in 2 of 4 rotations before that. Testkit 1129-sim-trap-nowarp puts him on his run 9 spot and 62-argrim-1129-trapgap* / pearlnode* are the same-tick rows.
- NOT solved, ac-trapalign-1128: why the walk-onto align held 0.61 off (run 9, pressed on a block face, speed 0.0001) and 0.2 off (run 6, speed 0.13) is not known; the sim put on the same spot aligned in 13 ticks every time, so it is not the spot alone. Walk-onto aligns now pass rewalk on (`Ap3TrapWalk.beginAlign(..., true)`: held by a block 10 ticks, the walk planner takes over, twice at most) and the give-up line logs body yaw, sneak and the closest tick; that is a fallback, not a proven cure. NOT done, ac-trapwalk-speed-1129: `Ap3TrapWalk.replay` checks only the start offset and start velocity, and a SavedWalk carries no movement speed; the fix to try is to fly the saved steps through `Ap3RouteMath.step` with the current model in `replay` and mark the plan incomplete when its end is outside the gate, so the re-plan runs while he walks.
- A wait is only a saving if something bounds it: the two key-room insta clears (runs 7 and 11) and the trap align give-up (0.6082 off for the full 101 ticks at the same spot twice) each ended a run, and each then stood until he pressed a key.
- A plan that fails at once must not cost a fixed wait (reledger-1127pm item 7, his Dome 11-27 11:20 PM: 47 ticks). `AutoSecretFeature.tickTravel` waited 10 ticks before believing a search that had come back empty in 20 ms (an answer inside one tick never shows as busy), SETTLE added 10 more, and a trip that failed while the room's lever was still being taken counted against its target, so Rails was left out and went last. Now `ClearExecutor.failSeq()` shows the empty answer the tick it comes back, a no-way settle ends the tick a block changes near him (`LevelEtherGrid.watch`, fed by the block update packets it already gets) or the last-node wait ends, with the failed targets given back, and a trip that fails during the last-node wait is not counted. Nothing is polled: the watch is one distance check per block update while armed. Testkit 1128-sim-as-dome-noway.
- Hypixel opens a lever gate in two steps (dome-ledge-nochain-1129, his 11-29 logger session): its blocks turn to BARRIER 3 ticks after the click (falling blocks drawn over them) and to air 25 ticks later (21 lever gates, 24-26 ticks); doors take 13-14. Sealed behind one (his Dome ledge, y 77), every plan in those 25 ticks rightly found no way, and each failure moved the Autopilot to its next pick: a clear handed to Auto Clear burned its 4 tries in 11 ticks and stopped. A no-way failure while a barrier gate is within 32 blocks (`LevelEtherGrid.gateDropping`, fed by the block update packets) is not counted, takes no go-back, and holds the settle until the gate opens. The sim does the same now (SimRoomLevers barrier 25 ticks, SimDoors 14). Read gate timings off the logger session (`in blocks ... =barrier<oak_log`, then `=air<barrier`), not off the mod log. Testkit 1129-sim-ap-dome-gate.

## Clear Weapon Both (ac-weapon-both-1129, killer560 11-29: "choose whatever it thinks is best for the scenario")
- Clear Weapon Hyperion already fired a Spirit Sceptre bat when one was in the hotbar and the bat was strictly cheaper than the trip and cast and the hops (`hyperionBatWins`). Both keeps the room planned for the Hyperion and uses the same prices with two rules of its own (`autoclear/WeaponChoice`): a bat only for a mob alone at its block (a group is one cast), and only when it is 2 ticks or more ahead (`SWAP_MARGIN_TICKS`, about the swap there and back), or ahead at all once the mob's hop was refused. Kill paths read the field `weaponNow` (never BOTH), set at start and at most every 20 ticks at the room decision, never under a held use; with one of the two in the hotbar Both is that weapon.
- On the six sim floors Both never chose the bat (103 choices, all Hyperion): trips there cost 3-5 ticks and hops 2, mobs stand in groups and an untrusted bat pays its whole flight. Measured on the second PC: Hyperion 2076 ticks, Both 2081, Spirit Sceptre 4793, the same rooms cleared. The bat side is proven on the GrimAC arena rows (62-argrim-1129-acboth and its same-tick rows) and in 1129-logic-acboth, so a sim case must not ask for bat choices.
- A Grim row that spawns starred mobs kills leftover zombies first: three rows in one session stacked 4, 8, then 12 mobs on the same spots, no mob stood alone and Both chose no bat ("nothing was measured"). An open container or an attack held on the player's own box refuses the trip the Hyperion needs, so those two rows judge the choice and not a Hyperion use.
- A new standalone gametest class runs 0 cases until it is listed in the testkit's `src/gametest/resources/fabric.mod.json` (a 37 s "pass" with no case line was the only sign).
## Dungeons Autopilot estimates vs what actions really took (ac-estimate-1129, his 11-29 F7 Solo runs)
- Measured over 370 finished actions (killer560s-mod-logs/acest1129/ESTIMATES.md, measure.py reads the `done ... in X s (estimated Y s, travel ~Z s)` lines): the estimates summed to 1.78x the real time (clears 1.5x, routes 1.6x, puzzles 2.5x, Boulder 4.8x, Three Weirdos 6x), mean absolute error 3.2 s on actions of 3.4 s, and the first "estimated time to finish" of a run was 1.1-2.4x the real time. The planner ranks by value / seconds, so this ranked rooms wrong, not only the display.
- Causes: the 5.0 s clear start was stale (real clear work is about 1 s since cast-ahead; it took a whole run to wear off, every session); the route's seconds a node was an average of each route's seconds / nodes at rate 0.4, which put the route's fixed second into every node (counted twice) and swung 0.19..4.98 on one slow 1-node route (real fit: 1.1 s + 0.26 s a node); the puzzle seconds were worst-case guesses never learned; Learned Room Costs medians are RoomClock's whole-room time, about 1.4x what a clear costs the Autopilot (Pit 6.8 s vs 3.3 s); and a clear's work was floored at 0.5 s although 44 of 170 clears ended inside their trip's estimate.
- Fix: `autosecret/AutopilotEstimates`. Starting figures from those runs (clear 1.0 s, route 1.0 s + 0.26 s a node, a table per puzzle), the seconds a node as an aged ratio of sums (`learnRoute`), and a correction factor per "KIND:room" (median of real work / estimated work over its last 9 actions, drawn toward 1 while few), applied to every candidate in ONE place at the end of `Autopilot.candidates` so the pick, the tour, the plan's time, the insta clear saving and the `done` line read the same number. The factors are a shared record (`RecordCatalog.AUTOPILOT_COSTS`, autopilot-costs.json, through `autoclear/CostSamples`, which RoomCosts now also is): one session sees most rooms once, so session-only factors would never apply. Nothing runs per tick; it learns only when an action ends, and never from a failed trip, a go-back or a route with no node count.
- `Autopilot.puzzleSeconds` is now only the base of the puzzle TIMEOUT (unchanged values); the estimate is `AutopilotEstimates.puzzleSeconds`. Do not lower the old table to fix an estimate: it shortens how long the Autopilot stands in a puzzle.
- The `done` line keeps its format and ends ` | estimate x1.23 of real`. Testkit 1129-logic-apestimate-replay replays the 370 actions in order (estimate first, then learn): about 1.2 s mean absolute error from nothing and about 0.8 s with stored factors (3.2 s as logged that night). Still open: the trip estimate itself is not checked (a clear overlaps its trip; routes with a trip ran longer than trip + work), and the wither door seconds in the plan's time are unmeasured.
- Route estimates follow the ROUTE, not the room (ap-adaptive-estimates-1129, killer560 11-29: estimates must adapt when a route changes, also for players not on his routes). A factor kept per "SECRET:room" carried the old route's speed onto his 21:54 Cages edit (old 5-node route ~1.49 s, the edited 4-node route still x0.69 of its content). Now `autoroutes/RouteTimes` prices a route from its nodes: a cost per node kind (PATH source/arrival, with or without an await, ETHERWARP, BREAKER, BOOM, CRYPT, BAT; start table from 350 runs of 11-29) plus 1.66 ticks per saved warp and DELAY ms / 50, learned from EVERY finished route run (RouteExecutor's beginAction/complete hooks; each node's sample is the ticks until the next node began, minus its warps and delay), shared record route-times.json. A room's own route is priced by its last 9 whole runs, see the next entry. Travel adds 0.3 s for the warp to the start node when the player stands more than 1.5 blocks off it. Measured: replay of 167 actions 1.06 s mean abs error as logged -> 0.79 s (0.86 s with no route factor); rooms the model never saw (two-fold) 0.86 s, median 23.9%, x1.02 (testkit 1129-logic-apestimate-untimed, bound 30%). Hashing costs as much as estimating, so neither is cached and both run only when the Autopilot decides, never per tick.
- A room's route is priced by its own whole runs (ap-roomtimes-1223): the median of the run ticks of its last 9 (`RouteTimes` RUNS, shared record route-runs.json, tagged with the route's hash so an edit starts over from the nodes), the nodes' price weighing as one more run. Only the room's own route from its start node to its end counts (`RouteExecutor.wholeRun`; a trap route's end is leaving the trap room, `noteRouteEnd`): no go-back, no carried run, nothing cut short. The factor on the whole action that did this before was wrong three ways. The room's CLEAR candidate is corrected after its SECRET one and overwrote the tag and factor the run was then learned under (31 rooms held untagged samples, each read back through a conversion meant for older ones). A route left early (300 reached, no Superboom) taught its short time as the whole route's (0.10 to 0.28 stored for Chains, Altar, Dip, Pirate and more). And the trip estimate's error landed in the room. Over his 412 whole runs since 11-30, each priced only from the runs before it: mean error 0.71 s as logged (83 off by over 1 s), 0.64 s nodes alone (74), 0.62 s own runs (66). Before trusting a room's time from a log, check that the run was whole: a route stopped by chat and started again from the middle reads as one long one.
- A trip that stands on its path search (rlfe-searchtime-1128, then rlfe-searchtime-door-warm): the floor graph only
  held what warps reach, so an opened door added a whole region (sim: 2,784 to 3,248 and 3,423 to 6,326 landings) and
  the first trip through it finished that region's warm-up inside the click (FloorGraphs.plan, 88 to 600 ms, 46-50
  standing ticks a blood rush on the second PC; planner queue and block-change reading are under 2 ms). A short search
  of the graph as it stands before that finish did not help: a 12 ms try ran out of time on exactly those trips
  (56-66 ticks, two attempts, not shipped). Fix: do the work before the door opens. `WarpGraph.warmAhead` is a second
  breadth-first pass, in the background warm-up only and only once the reach pass is complete, from the landings at
  both ends of every doorway the grid can hold (`setAheadSeeds`, 3 blocks either side of each seam): it works out the
  TRUE edges of what a closed door still cuts off, and the door's block change then joins the two with the re-check it
  always did (a re-checked edge into a node the reach pass has not taken is pushed, so the pass walks on into it and
  `startCovered` stays right). Two things found on the way: with the Interactive Map off the background warm-up never
  ran at all, so Auto Clear and Auto Secret paid every warm-up inside a search (tickWarm now runs for them too); and a
  join that only adds edges to EXISTING nodes pushed nothing, so the first version left the far side unwalked and a
  failed search there ran again without the fields (384 ms). Second PC, three runs each: 46, 50, 50 standing ticks
  (longest 14-15, searched trips 2,145-2,268 ms) to 20, 23, 25 (longest 7, 789-907 ms); run length 1188-1248
  to 1095-1222. What is left is one 3-warp trip the warm full graph plans "near" after six fragile-hop replans
  (317-385 ms, `planFirm`), not a warm-up. Testkit 1128-sim-ac-searchwait counts the standing ticks.
  The ahead passes also give way to the trip cache's batches (`FloorGraphs.aheadYield`, `TripCache.jobWaiting`): run
  in 250 ms tasks like the reach pass they held 147-sim-map-precompute's phase 2 to 4.1-4.6 s after the gate opened
  (0.8-1.8 s before, 0.6-1.1 s with the yield). New background planner work is measured against 147's phase times.
  A search run ahead of time (trip cache, room order) gives way too, at every landing it takes up (`WarpGraph.giveWay`,
  planner-giveway-1225). From behind a closed door it has no distance fields and finds nothing until its 670 ms are
  over, and his trips stood behind it: 41 waits, 6.2 s, 589 ms at worst in his 12-24 and 12-25 logs. On his own floors
  the wait after a trip is asked for went from 620 ms to the landing in hand (1-3 ms). Testkit 1225-logic-ac-cachewait.
- A hop chain's price must include the falls between its hops (reledger-fixes-b-1128, his 11-27 11:18 PM run: Pipes 30
  ticks and Dragon 13 "landing" between two hops priced "2 hop(s) ~6 ticks vs etherwarp ~5"). `WeaponReach.hyperionHopChain`
  walks the chain from where each fall leaves him standing (`groundUnder`), adds `fallTicks` for every hop but the last,
  and gives no chain when a hop ends over nothing within 24 blocks; `hypeTicks` adds that fall. The last hop's fall is
  free: the blast goes at arrival. Testkit 1128-sim-ac-hop-fall (a 6-deep pit between him and the mob).

## Insta clears need the map read first; the Quiz answer spot; 300 mid-step (ac-instaclear-quiz-1129, his 11-29 F7 runs)

- An insta clear is credited only to a room the dungeon map still shows as undiscovered (`Autopilot.unshown`, from
  `LiveMapFeature.mapStateAt`, -1 before the map is calibrated). In three of his six 11-29 Autopilot starts the first
  decision ran before "Dungeon map calibrated", so no room read as unshown and the 17:05 Quiz First trip went through Pit
  (26 stars, PASS_THROUGH) without insta clearing it; the 17:08 start, map read first, picked "insta clear Default first".
  `Autopilot.waitForMap` now holds the first decision until `LiveMapFeature.hasRoomStates()` (at most 60 decide calls,
  ~3 s; only with Allow Insta Clearing on). Sim: `SimKeyRoom.holdMapForTest`. Testkit 1129-sim-instacost-quiz-mapwait.
- Walking into the Quiz does not always start Oruo on Hypixel: at 17:05 the trip (answer spot unknown at the decision, so
  `pathToRoom`) ended 2.5 blocks inside the room's edge and Oruo began only 218 ticks later after he moved; the retry
  ("0 room(s) away") waited again in place. `tickQuiz` now warps onto `AutoPuzzlesFeature.quizAnswerSpot()` after 20
  ticks off it with Oruo not begun (twice at most). Testkit 1129-sim-acquiz-offspot (the sim's walk-in area shrunk).
- 300 ends nothing (killer560 12-02: "once it has 300 score, it should continue working"): the route or clear that
  crosses it runs to its end, then `AutopilotScore.sweeping()` counts every secret and room left and the run ends at
  "nothing left it can reach". The `finishAt300` of 11-29, which cut the step short, is gone since b70249973a. Testkit
  1129-sim-autopilot-300-midstep.
- The usual overshoot comes before 300 shows: mid-run the calculator reads under 300 (blood, a puzzle, clears
  still to come) while the secrets are already enough, so the last secret route ran on and took 3-6 spare secrets (his
  11-26..29 Solo runs: every 303-306 finish, e.g. Spider 9 taken for 6 useful -> 303). `AutoSecretFeature.stopAtSecretNeed`
  stops a running secret route the tick `AutopilotScore.routeDoneAtNeed` holds (useful secrets 0, no crypt node left the
  bonus pays; never a trap route or Party), checked only when the found count or the route's actions move. SECRET_MARGIN
  stays 1 (under a point on F7). Testkit 1129-logic-autopilot-score-overshoot, 1129-sim-autopilot-secret-need.
## Partial room visits lose; Tic Tac Toe's reply is the one puzzle gap worth leaving for (ac-partial-rooms-1129, 2026-11-29)

Splitting a room (kill part, do a side room, come back) was measured on his 11-29 1 AM and 3 PM F7 runs: of 99 multi-cell
clears, 93 went straight on to that room's own route, and the 6 that left saved at most 12.8 ticks summed (max 6.5) over
leaving from the room's nearest cell, straight line. Clear A, then B, then A's route was shorter in 17 of 74 visits, 43
ticks summed (~1.7 a run). A split pays one more trip (~6.9 ticks mean) and one more clear start (p10 0.8 s), so it never
wins; the tour's "B first, through A" order already covers the rest. Not built.
Puzzles, left mid-way: Tic Tac Toe's computer replies about 62 ticks after each square on Hypixel (18 replies, 64-67
click to click), the server keeps the board and moves while you are away (his 10-20 log: left at 6 marks, back at 7 and
his turn), and nothing times your move, so Leave Rooms Early spends those windows on a near room (~54-86 ticks a visit).
Water Board's lever waits are long but a late flip fails the puzzle; Ice Path stands are shorter than a round trip;
the Quiz already has its gaps. The sim's reply was 30 ticks, an estimate; it is 62 now.

### What a puzzle's wait may be spent on (ac-ttt-leave-1223, 2026-12-23)

His 2:45 PM run stood all three Tic Tac Toe waits (8.7 s) with Layers next door uncleared and New Trap still to do: a gap took
only a room that needed a mob clear, and the chest rule counted Layers as cleared. Now a gap takes whatever the last decision's
tour still has (`Autopilot.inTour`): a clear, a route alone, a trap (`chooseForRun` with the planned mode), another puzzle, or a
room only the chest rule holds (released with `returnNow` as the gap leaves). Water Board's lever gaps are timed, so they never
take a trap or a puzzle (neither can be cut short); a Water Board reached inside a Tic Tac Toe gap is played at once
(`gapAway` held Auto Water still there). The Quiz's gaps take held rooms and, with no secret left worth score, traps.
Simulator over 120-150 shuffled floors, whole run: gaps on against off 1.6-1.8 s; any kind of work instead of clears only
0.02-0.11 s on average (other clears are usually left; about 5-6 s in a run like his). Not built, for what they gave: room
after room in one wait 0.02-0.03 s, a big room split over several waits at most the 1.1-1.3 s a game still stands, a better
place for the board in the tour 0.08-0.09 s. In the sim a floor cannot hold Layers (no L-shaped room is generated); Bridges
stands in for it in 1223-sim-tttgaps-last.

## Leaving Water Board mid-way needs the solver to keep its board (ac-puzzle-interleave-1129, 2026-11-29)

WaterSolverFeature reset everything (lever click counts, the water-open tick, the pattern) on ANY room change, so leaving
Water Board for a gap and coming back started the solver from zero clicks with the levers already flipped: the puzzle was
lost, which is why the 11-29 TTT gap job left it out. Leave Rooms Early calls `WaterSolverFeature.keepBoardWhileAway()`
before it leaves; the board then survives the change away and the one back (its clock runs on in the dungeon). The wait
is exact (`AutoWater.leverDueIn()`: opened + time*20 - now), so the gap is strict: visit + trip back + 20 ticks must fit,
and `gapRecall` cuts a visit that runs long (`stopStep`) so the lever is never late.
and `gapRecall` cuts a visit that runs long (stopStep, shared with Solo's 300 stop) so the lever is never late.

  finish the same tick. Testkit 1129-sim-autopilot-300-midstep.
## Melee when right clicks are refused or a puzzle waits (ac-defend-1129, his 11-29 F7 runs)
- A Shadow Assassin's leap moves the CLIENT's world border off him, and vanilla `useItemOn` then returns FAIL for every
  block outside it, so Auto Clear's Hyperion casts did nothing for ~2 s (11-29 Flags 17:13:05, 51 ticks; Pit 17:00:56,
  Flags 17:01:15, Hallway 17:08:11: "[AwaitEvents] block click ... refused client-side (FAIL)"). `autoclear/DefendMelee`
  melees the Shadow Assassin in reach while `ShadowAssassinLeap.refuses` holds; Auto Clear skips its step (outside a
  travel, hop or walk) and carries on once the border lifts. Testkit 1129-sim-ac-saleap-melee.
- The puzzle-wait fight ticks on START after AutoPuzzlesFeature (registered after it), so a puzzle's gate claim comes
  first; it turns and hits in ONE tick (GrimAC judges an attack by that tick's movement packet look) and Auto Clear's
  START tick, which runs before the puzzles', puts the body back first, so the puzzle's look is what it would have been.
  It never runs while Tic Tac Toe's best move or the Quiz answer is known, a TurnFirst turn is out, anything moves him or
  his own click, use or hotbar key goes this tick (PacketOrderJ / E). Hits on him are not in chat and nothing records
  damage, so no real case was measured. Testkit 1129-sim-ttt-defend (gaps and hit ticks), 1129-grim-acdefend (same tick).
- Hide When Low's wait is the third user: the nearest mob in reach is hit (hurt or not) only in a tick the wait leaves
  free, `HideWhenLow.quietForMelee`. The wait's Wither Impact takes three ticks (END n turns the body down, END n+1
  queues the use, n+2 sends it at the head of the movement packet): a hit at START n makes Auto Clear's hand-back undo
  that turn at START n+1 (the cast goes a tick late), and a hit in n+2 changes the pitch the queued use checks, so the
  cast is dropped. So the hit also skips the tick whose END will turn or send Healing Circle, which is why the due
  checks are read one tick ahead. Testkit 1222-hx-hidelow-defend-* (hits on the wire, cast gaps, same-tick Grim).
- Key counts from chat (`doorkeys/DungeonKeys`) are forgotten on a new world only, and a sim run reuses the world: a key picked up
  in the case before stayed counted and the Autopilot walked to a wither door it could not open (keylost-stop-flake-1129,
  a flake only after other rows in one session). `SimRun.begin` now calls `DungeonKeys.newRun()`.
Chest rule at the end (chestrule-blood-1129, his 11-29 22:30 log): Red Green's chest was taken with 17 starred mobs alive; the rule counted it cleared 3 s on and its 30 s come-back never fell due, because the Autopilot ran out of other work 25 s after the chest and went straight to the blood door. When nothing else is left (the Autopilot's last pick, Auto Clear's candidate list) every room the rule holds that the map does not show cleared is released at once (ChestClearRule.releaseHeld, once a run) and the pick is planned again. A test that keeps such a room uncleared must hold the rule's clock at 3.5 s after the chest every tick (the 30 s would hand it back on its own); testkit 1129-sim-chestblood and 1129-sim-autopilot-chestblood.
## Walk or Wither Impact to a mob (acwalk-vs-hype-1126, his 11-26 F7 with the Hyperion)
- He asked whether walking is "almost always less optimal than just facing that way and hyping". Measured on his run
  (logger session 20261126-154937): 9 walks of ~170 moves, 2-5 ticks each, 31 of 3,005 room ticks; every walk pressed
  W+sprint from its first input tick and was sprinting the next (sprint drops only for the last 1.5 blocks, braking, and
  the one tick a walk waits after answering a teleport). Walking is not the cost; trips (35%), firing (25%, minibosses
  take 11-13 casts) and looking/roaming in rooms handed back are. Table and ranked gaps: killer560s-mod-logs/acwalk-vs-hype-1126-state.md.
- WeaponReach.hyperionHop refused every landing that was not 2 blocks closer than now, so a mob under 2 blocks outside
  the blast had landings that DO reach it refused (hops "none" or a 4-hop chain, then a walk). The old pick still goes
  first (a first version that took the first landing in range picked shallow ones that missed the plan block's other
  mobs: Steps 21 -> 24 ticks, 7 actions, 1122-sim-ac-killplan failed); only when it finds none does a landing that just
  reaches the mob count, then steep looks (30/45/60 down, the dash stops on the floor short).
- A hop chain of 2+ was always refused where the plan block reaches several mobs (hopKeepsPlan passed a null landing).
  The chain's last predicted landing (WeaponReach.hyperionChain) is now checked like a single hop's.
- A walk to a mob ended with the Aspect of the Void in hand, then swapped and turned: the cast went 2-3 ticks after
  arriving. The walk now holds the Hyperion and looks straight down (it steers by yaw only), so the cast goes on arrival;
  never on a tick a use/click/attack went out (swapWouldFlag) or while his use click waits.
- Each walk to a mob logs why no Wither Impact went ("walking to X: no Wither Impact instead - ..."); the ShortWalk
  start/end lines say whether he was sprinting and "sprinted N of M tick(s)". Testkit 1126-sim-ac-walkhype,
  62-argrim-1126-walk-{use,attack,swap,tp,second}.
## The 11-29 ledger: where 16 Autopilot runs spent 29,691 ticks (ac-ledger-1129)
- Read a run from the logger's per-tick records (`~/.killer560smod/logger/acruns/ac-*.log`, one T line a tick with the Auto Secret phase, Auto Clear state, route step and his position), not from the game log: `killer560s-mod-logs/acledger1129/tickbudget.py` and `analysis2.py` bucket every tick, list every stand of 5+ ticks with its game-log line, and split route steps, puzzle visits and map trips. Measured shares: route steps waiting to confirm 24.9% (1,677 steps, mean 4.31 ticks), puzzles 21.1%, travel between actions 11.6%, doors 4.6%.
- A pearl node cannot trust its saved look (ac-trap-1129): the server adds a random spread to every throw, and New Trap's node #3 look struck the hole's lip in his 01:33:09 run (he fell into the pit and the route idled). With the spread left on, the sim fails 6 of 24 New Trap runs on the origin jar (testkit 1129-sim-trap-pearl-spread; 1121-sim-trap-routes removes the spread and so never saw it). `autoroutes/PearlAim` picks the look at throw time (how it picks and the measured corridor: LESSONS-ROUTES.md "A pearl look is picked by its clearance"). Its first version scored the center throw and 26 directions at 1 to 3 sigma on both servers' flights at once; on Hypixel that look passed the slab ring by 1.9 sigma and 4 of his 25 first throws missed. No look from that spot is safe in the sim: the best of that version still missed 2 of 24, landing him 0.49 beside the node on the block 3.5 above it. So a miss is recovered, not prevented: `AutoTrap.tick` sees the trap route stand 6 ticks for a walk (under Dungeon Autopilot's 10-tick walk-wait guard, which 1122-sim-trapstart holds it to) and calls `RouteExecutor.walkGapInTrapRoom`, which walks him into the node (24 of 24 with one recovery walk in the run). The first PearlAim's score moved with where he stood (21 or 29 of 34) because it read his CURRENT eye height, crouched after an align's sneak taps, while the throw waits for shift up: the aim always uses the standing eye. His route is his own capture, so a fix in the bundled routes.json would not have reached him.
- Nothing warps in a trap room, and that includes the recovery from a walk gap (ac-trap-nowarp-1129): in his run 9 the walk-onto align gave up 0.61 beside New Trap's #6, #6 fired beside its hole, and Auto Secret's `warpOntoWalkNode` aimed at #7 at the bottom of the shaft was refused and ended the run. `AutoSecretFeature.tickRoute` now calls `RouteExecutor.walkGapInTrapRoom` when `AutoTrap.isTrapRoom(runningRoom)`: AP3's align when the node is within 1.5 flat (also down a drop), AP3's walk planner otherwise, the same discrete keys and body turn as every trap walk. A gap walk fires the node the moment his feet are in it on the ground: an align carried down the drop stood 0.28 off at the bottom for the whole 5 s timeout in 2 of 4 rotations before that. Testkit 1129-sim-trap-nowarp puts him on his run 9 spot and 62-argrim-1129-trapgap* / pearlnode* are the same-tick rows.
- NOT solved, ac-trapalign-1128: why the walk-onto align held 0.61 off (run 9, pressed on a block face, speed 0.0001) and 0.2 off (run 6, speed 0.13) is not known; the sim put on the same spot aligned in 13 ticks every time, so it is not the spot alone. Walk-onto aligns now pass rewalk on (`Ap3TrapWalk.beginAlign(..., true)`: held by a block 10 ticks, the walk planner takes over, twice at most) and the give-up line logs body yaw, sneak and the closest tick; that is a fallback, not a proven cure. NOT done, ac-trapwalk-speed-1129: `Ap3TrapWalk.replay` checks only the start offset and start velocity, and a SavedWalk carries no movement speed; the fix to try is to fly the saved steps through `Ap3RouteMath.step` with the current model in `replay` and mark the plan incomplete when its end is outside the gate, so the re-plan runs while he walks.
- A wait is only a saving if something bounds it: the two key-room insta clears (runs 7 and 11) and the trap align give-up (0.6082 off for the full 101 ticks at the same spot twice) each ended a run, and each then stood until he pressed a key.
- A closed hall is a pocket too (buttons-strand-1202): his Buttons route's last PATH warps enter an upper hall (603 cells, 87 stands) through the underside of its floor, which no warp reverses, and `PocketBreakOut` refused anything over 300 cells and looked only at walls in reach of where he stood, so the run stood there. It now floods up to 4000 cells, takes the shell blocks at most 3 thick, and from the nearest stands looks for a sneaking look that, with up to 3 blocks gone (`TeleportUtils.landingWithout`), lands outside the pocket; it warps onto that stand (`moveTo`) and opens the blocks in turn. A full fan of looks cost 225 ms on the client thread on the second PC; looks aimed only at the thin blocks replaced it, 3 ms a tick, every stand for one block before any for two, and a hole only one look goes through is the last choice (stopping at the first hole after 5 ms picked 2 and 3 block holes the planner could not use, 3 of 4 turns; the log line "a closed pocket of" prints the ms). Two more the Grim attack case found: held attacks delay the stand warp past its "never landed" limit, and the recovery then warped him back away from the stand (it now digs from where he is), and a room left out because every chain failed from inside the pocket stayed left out after it opened (`shutIn` / `shutInLeft` give it back). Testkit 1202-sim-buttons-strand, 62-argrim-1202-hall and -same-hall-*.
- A hop held back for his right click starts its landing wait when it is SENT, not at the first hold: `ClearExecutor.doInteract` zeroes `ticksSinceProgress` when `pendingHeldTicks` was over 0. Before, a hop held N ticks read "warp never landed" 1-2 ticks after it finally left and a second warp went out (Start On Predicted Landing on experimental Grim: "did not reach the start node"). The No Blink burst and the tick's first hop both stop at `warpCapReached()` (`HotbarSelect.usesInWireTick()` against `ZeroPingEtherwarpConfig.warpCap()`), so uses another feature or the player already sent this wire tick count against the mode's cap. Testkit 62-argrim-1201-landstart and -same-landstart-*, 62-argrim-1203-nbpath-whole-same-attack.
- Auto Crypt (Dungeons Autopilot switch): a crypt trip planned as one more candidate among the reachable ones ran before the first wither door, because routes behind a closed door are not candidates yet and the crypts they give could not be counted. CRYPT candidates (one a room, `Autopilot.cryptCandidates`) are made only when every room but Blood is reachable and go last in the tour; `AutopilotPlanner.chooseFastest(..., cryptsLeft)` takes the chosen routes' crypt nodes off the crypts the bonus still pays and cuts crypt trips over that. There is no bundled crypt position data: a tomb is known only once `CryptScanner` read it this run (`AutoCrypt`). The trip itself is Auto Clear's own tomb step (`AutoClearFeature.princeNow` + a CLEAR order), one tomb a visit; a room is dropped after two trips that opened nothing.
- The Prince is a stop of every plan with Auto Crypt on (`Kind.PRINCE`), not a crypt trip: he is cheapest in his own room's visit. A crypt node of that room's route takes him (`AutoCrypt.routeOpens`), else the tomb step at the end of its clear (`AutoCrypt.princeWaits`), else a trip. His point, and the crypt he also counts as while the tab has under five, is in `Autopilot.state` from the moment there is a way to him until the score shows it: `currentInputs` is up to 10 ticks old, and without that the plan wanted one secret more for half a second after his death. Tombs are remembered by room KEY: `DungeonLayout` renumbers its rooms as the map grows.
- A Prince's chamber (Flags, Leaves) is a closed pocket behind a wall of cracked stone bricks two thick: no warp lands in it, the planner lands
  on the wall top and says "Already there" from then on. The tomb step asks `livemap/autoclear/CrackedWall` once before its first trip and Superbooms that wall
  first (`readTombWall`); `PocketBreakOut` uses the same helper for a route's start node.
- A Tic Tac Toe gap is weighed by the work it takes off the tour, so the Prince killed in a room's clear counts with it: without him Leaves, a clear of
  under 10 ticks, was "no room near enough" and he stood at the board, then went there after the game.
- A Wither Impact cast in place looks straight down: on a block that takes the click (Crafting Table, anvil) nothing is cast, so `castDownClicksBlock` makes that cast a move instead (`RightClick.takesClick`).
- An Auto Clear hop that lands in a route node's ring would start that route mid-clear: `AutoRoutesFeature` latches the node while `AutoClearFeature.isBusy()`; a start-node trip clears the latch.
- A handed-over key room whose own key was picked up must hand back at once: the key drops at its last starred death, so a remembered mob or spawn spot of it is stale (flake1020-1208; 6eaa588389 exempted only the spawn-spot hold and 1020-sim-ac-keyroom handover-far still waited 8-36 ticks on "a mob of the room is still known").
- A key pickup belongs to the room he stood in when its chat line came (`DungeonKeys.ownPickupAt`), not to the room he is in when `decide()` next runs: nothing is decided on a trip, so the last room's key, coming with the trip to the next room under way, was taken for that room's own and the room left with all its mobs. Not judged by deaths: on Hypixel a room is rightly left with 0 counted deaths, its last mob dying in the tick the key is picked up (8 of his 167 pickups).
- Hypixel takes a key's stand away 1 to 3 ticks AFTER the pickup line, a teammate's too, and the stand and the line mostly come in
  the same tick. A reader of the stands alone goes for the key again: in his logs Auto Clear 411 times (675 ticks) and the
  Autopilot 9 times (12 ticks each), and a teammate's pickup out of view stayed as a key still lying there. So
  `DungeonKeys.dropped` and `known` leave out every stand of that kind for 20 ticks after a pickup line (two of a kind never lie at
  once: none in 527 drops); what times the drop itself reads `stands`. The sim keeps the stand that tick too (`SimKeys`).
- `TripCache` corridors hold a landing as feet height, the block's y + 1. `dropSettledMiss` compared the block's y and never dropped a trip.
- `KeyRooms` counts a room entered only while he STANDS in it: a map trip that hops through an unentered key room in the air is not an entry (the sim, like Hypixel, insta clears it on the next teleport in), and counting it let Auto Clear etherwarp in and lose the key (1020-sim-ac-keyroom "nothing ran").
## Looking for starred mobs where there are none (starsearch-1223, his 19 runs of 12-23)
- 401 "looking" ticks in 120 looks: 52 after a landing (213 ticks), 59 after a death (164), 9 others (24). The list and the
  scripts that made it: C:/kmtest/jars/starsearch-1223 (`ctx.py` the list, `made.py` and `burst.py` when mobs are made, `range.py`
  how far they are sent, `adopt.py` the false strays, `roams.py` every roam and what it found).
- When mobs come, from the packets: Hypixel makes a room's mobs at a check every 10 server ticks once a player stands in one of its
  tiles or a tile next to one (175 of 190 rooms), all in one burst 0-570 ms after the landing. Their entity ids are newer than
  anything sent before it, so before the burst there is nothing to hit or to see from anywhere. A mob that exists is sent at most
  3 ticks after his teleport packet (median 35-40 ms, p99 150 ms), within 48 blocks; the star tag of one that already stood there
  only within about 24. Both are counted from the server's own packet, so his ping adds nothing.
- So: no roam to a spot or an unseen tile before the room is made (`KeyRooms.made`, `BlockInstaClear.stood`): 11 roams left 1-6
  ticks before the mobs came. Once made, a mob known out of sight is gone to with no look (20 looks, 56 ticks; within 4 ticks of a
  landing only once a mob has died there, and not while a lost one may still come into sight from there), and an empty spot
  is spent at once when it has been in range long enough (11 holds, 40 ticks: the old 8-tick count began only at the look).
- The largest cause, about 200 ticks: `adoptStrays` took the living mobs of a neighbor that was insta cleared (cleared on the map
  with every mob alive) as this room's own, 36 times, 2 of them right. A mob whose own room was cleared with it alive, or first
  seen standing in a cleared mob room nobody fought in (`foughtRooms`), is `outlived`: it is never taken (ac-neighbor-mobs-1228, his 12-28 run: the visit after the map did not clear Overgrown took all
  of the insta cleared Layers' 18 leftovers, 10.7 s for a 2.7 s room; the last resort this note used to describe is gone). A
  mob really of the room is found by its home (seen there first). An adopted stray's `Seen` record moves to the room in the same
  tick: without a star tag in view it was never re-observed, so the room was left as done with it alive.
- King Midas is left at his own death (17 ticks), a stray is taken in the tick of the last death instead of the next one, and the
  chest rule's come-back never falls inside the wait for the map after a last death (`awaitsClear`: two rooms were handed back
  2-5 ticks before their checkmark).
- `seenMobs` is kept over hand-overs and kept up while a secret route runs (every other tick), so a mob passed on the route is known
  when its room is handed over. A gap of more than 2 ticks forgets them all: any of them may have died meanwhile.
- No leave at a last death in these runs was wrong, so the holds that stay are the proven ones only: a known mob, a spot not yet
  judged, a tile never in sight, a key room, the prince.
- Gone from the client is not dead: `observeMobs` took a mob last seen with its tag within 20 blocks for killed, also when his own
  warp had put it out of range, and left the room with it alive. The death event goes out in the tick of the kill, before any
  removal, so the entity as it was last says which it is; over 40 blocks off with no death it is remembered and gone back to.
- Testkit 1223-sim-ac-outlived, 1223-sim-ac-unmade, 1223-sim-ac-watch, 1223-sim-ac-warpedoff, 1020-sim-chestclear,
  1127-sim-ac-spotspent, 1127-sim-ac-tagless, 131-sim-midas-1020, 1206-sim-ac-stray-neighbor, 1223-hx-roam-same-*.

## A Wither Impact in place waits for the answer to the one before (mana-nohit-1223, his 12-23 F7 runs)

- 13 runs, 880 casts, 371 hit nothing. 323 were repeats on one spot; 227 of those left before the server had answered the
  last cast and 183 of them hit nothing, 120 mana each. A repeat every `FAST_REPEAT_TICKS` is right only for a mob one cast
  does not end. `ImpactAnswer` holds a repeat while every mob it would reach should be dead from the cast on its way:
  tag health at most half the damage per mob of the last "Your Implosion hit N enemies for D damage." line. Minibosses
  (their tag health is not what a cast takes) and a mob hurt but alive are cast at as before.
- The answer to look for is the use's own block-changed ack (`RightClick.lastUseSequence()`), read with
  `ChestWindows.ran`, not `acked`: the network thread notes the ack before the client thread has applied the hit line and
  the deaths sent ahead of it. In 47 of 47 lone casts the hit line came before it, and about 85% of the deaths show by the
  first START after it, the rest one tick later. An ack with no hit line means the cast hit nothing: the next goes at once.
- A look already turned for the cast after this one (`preTurnNextCast`, `preTurnForHop`) stays through the wait. Given
  back and turned again it cost a tick each time (17 in the 13 runs).
- The sim says Hypixel's hit line for a Wither Impact since then; before, only its log did.
- Two days later (mana-spend-1225, his runs of 12-24 and 12-25) 119 of 227 repeats on one spot still hit nothing. A miniboss's
  damage line (about 2M) was taken as what every mob takes, so the next mobs were not trusted to be dead, and a mob with no
  health read counted as one that takes more. Both wait now. At a miniboss a cast still goes every two ticks (55 of 86 were
  needed), except with little mana left: on an empty bar the mana of a wasted one takes 6 to 9 ticks to come back. Little is
  under 1000 (roomkill-worst-1228; it was a quarter of the maximum): of the casts 3 to 8 ticks apart in his 12-27 and 12-28 clears
  16 of 43 under 1000 had an empty bar within 400 ticks, 5 of 98 above it, and each wait cost about 2 ticks at a miniboss.
  A miniboss's tag does not tell when it dies: a Shadow Assassin's read 10M through 26.6M of damage, a Lost Adventurer's rose.
- Where the mana of a run goes (his seven F7 runs of 12-25, about 35k each): trips between rooms 39%, route warps 26%, trips
  inside a room 11%, Wither Impacts that hit 13% and that hit nothing 5%. One pulse every 20 ticks gives 2.2% of the maximum the
  bar shows, which is 1.39 times as high with the Hyperion in hand as with the AOTV (a swap counts 5 or 6 ticks later). On an
  empty bar a warp costs 4 to 5 ticks and a cast 6 to 9, so the order of the rooms and the item in an idle hand decide the wait.

## A block click does not stop the last cast ahead (roomkill-worst-1228)

- About 100 trips of his 12-27 and 12-28 runs waited for their landing (2 to 3 ticks each) because a secret, door or
  puzzle click was still waiting for its second half: `ClearExecutor.landingAhead` refused on any stored click. A use whose ray
  (4.5 blocks from the landing, along the look last heard, the last warp's) meets nothing goes off with one stored: 655 of 655
  warps and 27 of 30 casts in those recordings. Only a ray that may meet a block refuses now (`RightClick.mayPairFrom`).
- Only where no mob of the room is left after it (`AutoClearFeature.moreAfter`): that cast leaves the click stored and the look heard
  straight down, so every later trip of the room waits for its landing. Without the rule the 26-floor rush bench lost a quarter of
  its trips from a landing in flight (416 to 309 log lines) and 8 ticks a floor; the cast on the landing uses the click up instead.

## What kept the next trip from leaving with the landing in flight (roomkill-worst-1228)

- Over 26 rush floors the warp after a cast ahead went a tick later 138 times and waited 318 ticks in all otherwise. 76 of them: the
  room's kill plan had a cast across next, which waits for the landing and a turn (5 ticks). One warp onto a block that kills
  the same mobs goes instead (`goOnAhead`, testkit `1228-sim-ac-goonahead`).
- 24 of them: the path searched ahead was thrown away and searched again, because an ahead search is for the exact block and a
  mob trip takes a near landing too. A path to the exact block now serves both (`ClearExecutor.adoptPreplan`).

## What a Wither Impact should have killed is left to it (castleave-1223, his 12-23 F7 runs)

- After a cast that killed everything in reach he stood 1 to 3 ticks until the client saw the deaths, about 30 ticks a run
  over 18 runs. At the first decision after a cast in place, or the landing it went ahead of, `leaveToCast` puts every mob
  the hit line trusts (the rule above; no miniboss, none that lived through one) into `doomed` with `bats() == 0`: the next
  mob, or the way out of the room, is taken in that tick.
- On his recording 282 casts with a hit line left no such mob alive; 4 of the 31 without one did, three of them casts ahead
  that his mana did not cover. So only a cast that is `castSure` counts: the mana is there and a floor is right under his
  feet. In the air the server may set him down before it runs the use (5 of 267 casts).
- `ImpactAnswer.judged` names the mobs of a cast once it is answered: at its ack without a hit line, 3 ticks after it with
  one (all deaths but 2 had shown by then). One that still stands is a target again and is not left to a cast a second time.
  A room already left is come back to by the 60 tick rule, as for a mob never seen.
- The kills are counted when the room is left, since their deaths show after its clear has ended.

## Whose "There are blocks in the way!" it is (ac-hoprefusal-1223)

- A Wither Impact straight down gets that line too, every one that goes off: in his 12-23 runs all 537 lone casts that hit
  something had it, just before their hit line and their ack, and the 156 without it hit nothing. A hop was told apart by
  ticks alone, wrong both ways. A cast answered 4 or more ticks late (11 of 860) ended the hop after it: he planned an
  etherwarp from the old spot and the hop landed all the same ("Server correction: moved you 10.05 blocks"). And a hop's own
  refusal in its first 2 ticks was dropped when a press went out just before, so it was held for the line of its repeat, 4
  ticks later. Two of three answers come within a tick.
- So the line is the hop's only when every cast straight down before it is answered (`ImpactAnswer.unanswered`, by the ack
  of its use). When the server runs the cast and the hop in one tick, one ack answers both and the hop's repeat tells.
- The room is not left while such a mob still stands in a tick after its cast's answer (`ImpactAnswer.overdue`): with two casts 2 ticks
  apart the second one's kills show a tick before the first cast is judged, and the room ended with the first one's survivor alive.
- The tomb step (tombstep-1223, his 19 runs of 12-23): a tomb's mob comes 0 to 3 ticks after the blast (82 of 84 in four days) and
  stands at the tomb, so the step takes the mobs it let out by their place and age (`CryptMobs.outOfTomb`; one blast can open two
  crypts) and is over when THOSE are dead. The tag cannot be relied on: a prince reads `Prince Alexander 60,000❤`, the Admin room's crypts carry a staff member's name,
  and three opened tombs in three had their mob left standing (36 ticks each, no point). One tomb often stands beside up to four
  rooms, so it is finished with for the whole run, not per room. `Autopilot.holdTombs` runs at the head of every decision: set only in
  `Autopilot.decide`, a Quiz First run opened every tomb on its way (about 180 ticks).
- A tomb's mob leaves the mob list at its death SOUND (`CryptMobs.heardDead`), one or more ticks before its body dies, so
  `AutoClearFeature.alive` has to read the sound too: a target that left the list while it still read alive was dropped without
  its kill, and with no dungeon map a room without a counted kill is given up instead of cleared.

## Room order for the whole floor, and Water Board's last wait (ap-order-1223, his 12-23 11:51 run)

- A candidate's seconds and the travel the planner takes off them (`tourTravel().fromHere`) must hold the same parts. The shut
  wither door's 1.5 s was in the travel only, so every room behind a door looked 1.5 s quicker than it is, and the secrets of
  the room he stood in (Museum) lost to it and came back as a trip 46 s later.
- What the run still needs (`AutopilotPlanner.workPlan`) is counted over the WHOLE floor: rooms behind shut doors too, and rooms
  not seen yet (the tab's total less the known ones, before the first secret `Autopilot.UNSEEN_SECRETS` a map tile). Counted
  over the reachable rooms alone the need grows as rooms are found, and secrets walked past become needed later.
- Hypixel's Completed Rooms counts map TILES (`AutopilotScore.MAP_TILES`, 36 on a 6x6 map), a 2x2 room four times. The sim's tab
  still counts rooms, so its score runs a little apart from Hypixel's.
- Water Board's water runs on with nobody in the room: two recorded Hypixel runs changed water 31 to 63 ticks after he had left,
  him 5 to 10 blocks outside. Not proven: further away, and the gates and the chest themselves (the logger keeps no block
  change over 24 blocks away). So the way back reads the gates live and never counts on them.
- The wait from the last lever to the last gate took 19 to 159 ticks on 58 real boards, median 47. Planning with the median
  (`WATER_WAIT_SECONDS`) did as well as with the exact time. The gaps between levers are too short for a puzzle (longest one of
  a board: median 94, at most 219 ticks; Ice Fill takes 256 and starts over when it is left).
- Hypixel checks Water Board off when its chest is OPENED, not at the last gate (66 recorded stays), so a run that leaves after
  the last lever has to come back.
- Blood Rush means ONLY the rush until the Blood door opens (his 12-23 runs: King Midas and Dragon off the path while a wither key was held, 23 s at the Quiz mid-rush). Two causes: `AutoClearTargets.choose` takes any room behind OPEN doors before it opens a wither door, so one room outside the path in the split's pool always wins; and the rush is an Auto Clear run of its own, before the Autopilot, so its tests (`Autopilot.bloodOpened`) never saw it. The one test is `AutoSecretFeature.rushFirst(layout)`: every new detour or priority trip asks it first. Clear Yellow Room is never in the split's pool; it runs after the door (`DungeonsAutopilot.rushDone`, `Autopilot.decide` for Party Secrets).
- A rush that cannot go on (no key to get, a door out of reach or that stays shut) must not stand: `AutoClearFeature.heldUp` ends the rush run after 3 s in one spot, `Autopilot.rushStuckAt` lets the rest run, and `rushAgain` takes the rush up before any other trip once a door fell or its next one can be gone for. Party Secrets waits at the door (a teammate brings the key), and so does Disable After Blood Rush (nothing comes after it). The 3 s start anew when he comes back to the door from anything longer than a second: the split goes back for a room's last mob, and the old count ended both runs in the tick that mob's key dropped (1223-sim-rushfirst-clear).
- The Door run stood at the Blood door for ever with the Blood Key lying in the room just cleared (Party Secrets, Disable After Blood Rush; 3 s in the other modes): Auto Clear's key search knew Wither Keys only. `openDoor` fetches the key its door wants, by kind, before the trip to the door (1223-sim-rushfirst-yellow, -party).
- `KeyRooms.guards` names the room BESIDE a shut door, so for the door after the Fairy room it names nothing, though the key drops in a room before Fairy. A rush waiting on a key (`Autopilot.decide`) therefore takes any uncleared room on the way too (1223-sim-rushfirst-door).
- Which rooms' secrets the plan takes is weighed over the whole way (`FinishPlan`, from `AutopilotPlanner.workPlan`), not room by room: the run ends inside its last route, so what that route has to spare is free, and a room with a few secrets is taken while he stands in it (`STAY_SECONDS`) instead of on a trip of its own. In a floor simulator over 1500 shuffled floors (routes that miss secrets included) that is 0.09 s (+-0.07) faster to 300, 1.10 s (+-0.13) faster to the last secret and 0.49 (+-0.06) fewer single rooms left; his 11 recorded floors came out 0.2 s slower to 300, too few to tell. Planning for spare secrets (a need one or two higher) was slower. Judge a planner change on shuffles it was not tuned on: about 20 variants on one set of 300 differed by less than its noise.
- Auto Crypt goes on from 300 until the tab counts five (`reached300` in `Autopilot.decide`, `princeNeeded` in Auto Clear): before, it stopped at 300 although the rest of the floor was still swept. Crypt trips do not make 300 come sooner while a tomb costs about 2 s (Superboom, wait, kill): in the simulator they gain 0.5 s only below about 1 s a tomb.
- The score's crypt count runs up to a second behind the tab, so a crypt trip can end at once with nothing to open and be picked again: a room whose last crypt trip opened no tomb gets no second one unless a tomb not known before is seen there (`AutoCrypt.nothingOpened`).
- A held use key repeats only 4 ticks after the last use, so a Hyperion hop or cast across that was ready 1-3 ticks after a cast
  in place stood until then (his ten runs of 12-03 to 12-05: 34 of 47 such hops, 59 ticks). `hopUse` presses it afresh and keeps
  the key down for the dash (`1223-sim-ac-hoppress`, `62-argrim-1223-hoppress`).
- Selling in the middle of a run (ac-autosell-full-1223): `/trades` opens the Trades menu inside a running dungeon (4 of 4 in his 12-23 runs, 1 to 6 ticks after the command) and sells there with the Cookie Buff; without it slot 49 is a Close barrier and nothing sells. His own visits took 16 ticks for 2 stacks, 64 for 14 and about 91 for 25: 3.3 ticks a stack at his 1-3 tick pace. `autosecret/SellWhenFull` is asked at the top of `AutoSecretFeature.decide()`, the one place between two steps, and by `DungeonsAutopilot` while it is armed (a green room sale costs the run nothing). Whatever sells or tidies by itself asks `autosell/SellSpace` how many slots are free and how many stacks are on his list; no second count. Not every `decide()` stands between two steps: `leaveForChest` asks it in the middle of Water Board (`AutoWater.chestLeft()` is set then), so whatever holds a step there checks that too, and `rushFirst`. A menu closed before its last click is answered leaves a sold stack in the inventory: the client drops a slot update for a menu that is not open (`handleContainerSetSlot`), and Auto Sell can be through a tick early (it takes the answer to the click before for the last one's), so `answerDue` waits for it. Whatever needs him standing joins `AutoSecretFeature.standDue`: the path's sneak is otherwise kept up to 8 ticks.

## Trips behind block-change work on the planner thread
- A door re-checks 5,000 to 10,000 nodes and rebuilds the fields (100 to 700 ms). Trips go first (`ClearExecutor.TRIPS`), and
  right after a change a trip searches at once with `WarpGraph.planNow`, which re-checks only the nodes it looks at (20 ms,
  then the whole re-check). The rest is done in batches of 256 that stop for a waiting trip.
- `WarpGraph.stale` means some edges are from before a change: `warmDone()` and the fields do not hold until it clears, and any
  read of a node's edges goes through `edges(node)`. A background plan that gave way (`gaveWay`) has no answer: ask again,
  never store its null as "no way".
- A block click with no second half yet makes the next warp that block click's second half when the warp's ray meets a block. A
  chest, hopper or lever keeps such a use even crouched, so a first warp aimed at one in reach is lost (Slime: he lands in the
  cell of its upper chest and the shortest way out starts on the lid). `ClearExecutor.firstHopKept` plans around it unsent,
  already during the last-node hold. A bare use with nothing to pair warps past chests, levers, buttons and heads.
- The trip to a far room's spawn spots stood two ticks for its way-out check and then asked for the same kill plan again (aclt-spawnexit-1223, his 12-23 runs: 43 of 69 such trips, 1-2 ticks for the check and 1-2 for the second plan): the plan's job was forgotten before the check was looked at. Now a trip of two or more warps leaves without the answer and holds only its warps into that room (`holdLastWarps`, as a trip to a mob already did), and a one-warp trip that must wait keeps its plan. The trip to a mob's last known spot does the same.

## The room order is planned with mana (ac-roomorder-1225, Dungeons Autopilot at Solo 300)
- Measured on 17 of his runs: the bar gives back 2.2% of max a second; a clear spends about 33 mana a tick, a route 17, a puzzle 2, a trap or
  the Quiz none. Under 600 mana a trip takes about 5 times as long, and 11 of the 17 runs were there for 400 to 1,270 ticks. So `RunPlan`
  prices every trip and every room's work with the bar as a stock that refills, and a wait for mana is time like any other.
- The order that ends soonest is not enough: orders within a second of each other are common, and least travel leaves a sure puzzle next
  door for last. `RunPlan.cost` adds 0.1 s for each second the points come later on average and 0.3 of the time the mana spent takes to
  refill. Both weights come from replays on shuffled floors: 0.2 and up lose end time, 0 leaves the points 3 s later.
- What a puzzle's wait goes to (the Quiz's countdown, Tic Tac Toe's replies) is the first room of the whole plan with the board's own steps
  in it (`AutopilotPlanner.inWait`), whatever it is: a clear, a route, a trap or a short puzzle. A list per kind of work misses the kinds
  nobody listed (a countdown never took a puzzle), and a trip judged by "it fits" goes to far rooms that lie on a later way anyway.
- Breaker charges are a second stock of the same kind (`RunPlan.Stock`): 20 at most, one a block, 2 back a second solo (one pulse every 20
  ticks) and about 6 in a party or the sim. The count is read off the breaker's own lore in the hotbar, which the server rewrites with any item
  in hand. The order is first planned with charges never short; one that waits for them is planned again and changed only for more than 1 s
  (`RunPlan.WORTH`), since the wait is a guess from estimated route times. Replayed on 72 recorded runs: 4 faster (3.4, 1.7, 0.4 and 0.1 s),
  1 slower (0.3 s), 67 the same; with no margin more runs came out slower and none faster.
- A room not open now (a shut door) comes after the board's first step in that plan, or he stands idle for a room he cannot enter.
- A trap spends no mana and fills the bar while its secrets' worth in routes costs about 3,300 of it: with mana priced it is done on the way
  instead of last. The other modes keep the older order and gap rules.
- A plan that is a hair quicker without the room he stands in is no plan to leave it: in 7 of his runs 22 of the 24 rooms he left with secrets
  open were gone back to, 1.3 s a trip. `STAY_SECONDS` takes that off the price of its route, below nothing too: with a floor there every
  route that costs next to nothing won the tie (1225-logic-ap-stay, 1223-sim-ap-secretshere).
- A key picked up on the way into a room is the last room's. Auto Clear took it for the key of the room it had just begun, called that room
  done with every mob alive and came back 20 s later: `keyTakenRoom` is the room the key lay in (`keyRoom`), not the one being cleared.
- After a frozen frame the client runs up to ten ticks in one frame with no packet handled between them. A wait for a landing
  counted in client ticks ran out inside that frame, about 60 ms after the warp went, and the warp was banned and sent again.
  `ClearExecutor.catchUpTick` leaves those ticks out of the count. The gametest draws one frame per tick, so a case runs the
  START handlers several times in one client task instead (1225-sim-ac-hitchlanding).
- The trip to a far room's spawn spots stood two ticks for its way-out check and then asked for the same kill plan again (aclt-spawnexit-1223, his 12-23 runs: 43 of 69 such trips, 1-2 ticks for the check and 1-2 for the second plan): the plan's job was forgotten before the check was looked at. Now a trip of two or more warps leaves without the answer and holds only its warps into that room (`holdLastWarps`, as a trip to a mob already did), and a one-warp trip that must wait keeps its plan. The trip to a mob's last known spot does the same.

## A trip is priced by how it will really go (ac-tripprice-1227)
- `WarpPace.chain()` said "burst" whenever Multi Warps' Auto Charge was wanted, but that rests while an automation runs on Hypixel
  (since 407a8c7793), so no Autopilot trip ever burst. Every room read 0.43 s and 3 warps of mana away; his real trips took 8 to 16
  warps, one a tick. The room order was blind to distance and a Tic Tac Toe wait went 5 rooms off with 1,451 mana: 23.6 s held for mana
  in that clear. Replayed with real prices that choice is 65 to 70 s of work left instead of 77 to 85.
- `RunPlan.tripMana` turns seconds back into warps, so it is only right while a warp costs time: with a real burst it still reads low.
- The tell in a recording: `ac mana plan` lines with the same `trip=` for every room, and `went one warp a tick` in his log.

## A room behind a wither door comes after the room with its key (ac-roomorder2-1227)
- The plan knew a room was behind a shut door but not that the door opens only once `KeyRooms.guards`' room for it is cleared, so it planned
  such rooms first, could not go, took the first one open to him and was planned anew: 106 of 2,176 plans in his runs of 12-23 to 12-26
  started with one. Now that stop waits on its key room's (`ManaTravel.keyRoom`), a chain of doors one after the other.
- One nearest-neighbour start left the search in orders no single change betters; it starts from four stops with the same tries. The order under
  way (`ManaTravel.underWay`) stays unless another saves 0.5 s: 2.5 changes of mind a floor became 0.6.
- Model, 74 recorded floors x 12 shuffles: 54.84 to 54.25 s, 547 faster, 117 slower; 20 floors recorded later: 64.16 to 63.19. Floors as recorded
  gain 0.2 to 0.3 s. Slower floors stay about 200 with perfect estimates too, so estimates are not what makes them slower.
- A shut wither door was priced on every trip through it (1.5 s), so an order that came back out paid it again and rooms by the door were
  finished first at any detour. A door is opened once in any order: no trip holds it now (dropped from the trips from here too; from between
  rooms alone it was 0.5 s WORSE). Same 74 floors: 54.25 to 54.08 s, the 20 later ones 62.76 to 62.29.
- The Quiz was one 25 s block of work, so the rooms by it were done first and its waits (11, 7 and 7 s) had nothing left: its steps are
  stops of the plan now, as Tic Tac Toe's are. Recorded floors: 0.30 to 0.99 s sooner on average.
- The plain order (no key rooms, no Quiz waits) stands unless the new one saves 0.3 s by the plan's own prices: it stands in three of four
  decisions, and recorded floors that end later than by the old planner went from 12 to 6 of 94 (one by over a second).
- All of it, against the planner of 12-26: 54.84 to 54.05 s and 63.67 to 62.24 s, no floor slower on average beyond noise. Single shuffles are,
  104 of 888, 18 by over 1 s: the old planner against ITSELF with trip prices off by 2% gives 227 and 56, so that is what replanning costs.
- The 0.3 s was picked on the floors it was judged on; picked on half of them and judged on the other half (200 splits), the gain is the same
  0.94 s: any margin from 0 to 1 s does about as well.
- Pick Up Missed Secrets on: the old order runs (`AutopilotPlanner.wideOrder`). There the new one is sooner on average (1.0 s over 94 floors,
  40 draws of what the routes leave), but 11.9% of runs lose over a second, against 8.6% for the old planner with prices off by 2%. It is not
  go-backs dropped near at hand: coming back for those costs 0.05 s a run. Most of the worst floors part at the first pick.
- With Pick Up Missed Secrets the simulation first drew misses at a GUESSED 35% a route, and the new order lost over a second in 11.9% of runs (8.6%
  by chance), so it was kept off there. His logs show go-backs after 49 of 677 routes up to 12-25 (7.2%) and 14 of 398 since (3.5%), about 2 s
  each, and not in the same rooms twice (Chains 6 of 7, then 0 of 7); only misses he went back for are counted. Runs over a second later than
  the planner of 12-27, new order against chance (prices off by 2%): at 7.2% 1.7 against 4.8 to 5.6% on 22 floors of 12-26 (two sessions),
  4.6 against 4.0 to 4.9% on all 94; from 10% up it is over chance on all 94, within the noise. So the order is the same with the setting on or off.
- `[Autopilot] order:` in his log names both prices whenever the two orders differ: judge the 0.3 s and the real gain by those lines.
- Pricing a likely miss into the room choice gains nothing: the new order went from 0.83 s sooner to 0.76, and to 0.82 when told the true rates.
- Compare planners with the door price each one really uses, and against the planner origin has NOW, not the one the work began from.
- Quiz wait (quiz-idle-1227): mana's standing price (`SPARE`) kept him at the board through 7 s waits, though the run ended later for it. `fill` moves one room whose round trip is within 0.8 of the wait to the head when the run ends 0.3 s sooner. With no fit limit more simulated runs end later than sooner.
- A wait with little mana left (quizwait-1230, his alpha clear at 482 mana stood 7.3 s at the Quiz): Mana Hand holds the sword while he waits, so mana comes back at the sword's maximum (330/s), not the held item's (238/s). Priced at the held item's rate every visit looked slower than standing. `RunPlan.resting` gives waits the sword's rate and work 60% of the way to it; `fill` judges by the run's end alone.

- Tic Tac Toe planned last (ttt-start-early-1228): its four squares and 3.1 s waits were stops of the plan already, but the computer's reply to the
  LAST square (3 s until "PUZZLE SOLVED") was not, so an order ending at the board looked 3 s cheaper than it is. That stop has a `tail` now: its
  points count then, wherever he is. Model, 336 runs of 42 recorded floors with a board: 0.58 s sooner, 139 faster and 52 slower; floors where another
  puzzle was made a board 0.44 s; floors without one identical. Padding the tail, more search tries or a wider `FILL` add nothing.
- Quiz has no tail (solved at its last answer) and Three Weirdos no wait worth a stop. Water Board as two stops (levers, then its chest 2.35 s later)
  is noise in the same model (+0.07 s of 280 runs), so it stays one stop with `waterOrder` after the search.

## King Midas never insta clears; a mob alive at the flip is not proof (midas-noinsta-1227)

- His mob only exists once the altar is boomed. All logged automated flips of King Midas (12-27 stores, 84 entries) had the boom; its "INSTA" entries were our own kills: the flip arrives while the dead mob's name stand still shows health (stars 1, kills 0, alive 1). `InstaClearStore.excludedRoom` keeps it out of the store's answers, the planner and Bad Rooms.
- The same lag touched other rooms (148 of 1128 logged INSTA lines on his PC had our death line in that second): INSTA now needs a starred stand still up 1.5 s after the flip. Entries already saved cannot be told apart and were left as they are.

## A route that counted nothing once is run again (tworaces-1229)

- `SecretCoverage` learned "0 secrets" from one run and the Autopilot then valued the room at nothing in every later run ("1 candidate(s), none
  worth score"), so nothing ever measured it again. `worth` keeps it at one secret until three runs counted nothing; the go-back in the
  same run still goes by `reachable`. The route hash leaves out saved landings, so the coverage cache keys on the route's points too.
- A room so tall that its way down is 13 or more warps was searched from cold after its last lever moved the gates (0.2-0.8 s standing).
  `TallExit` holds ways worked out offline from the capture, per door, each hop aimed and cast on the live blocks before it is used; what
  comes after the door is searched while he falls. Another tall room is one more entry in `TallExit.WAYS`.
- A dig between two warps costs 3 ticks (landing and turn, dig, warp) and pays only when it saves more warps than that. Two traps: turning the
  body for the dig in the tick a warp went out is BadPacketsJ (that tick's movement packet must carry the warp's look), and a block vanilla
  would not break in one hit stays in the client's world until the server answers, two more ticks: predict it gone with the dig
  (`RouteExecutor.digOut`).

## Wither Impact goes every second server tick, no faster (midasread-1229, alpha 12-29) - do not retest

- Alpha, no mobs: casts 1 client tick apart gave 30 implosions from 60 casts (16 of 16 arriving 1 server tick after an accepted one refused); 2 ticks apart 55 of 60
  (every miss a 1-server-tick arrival); 2 or more server ticks apart 51 of 51. A refused cast costs no mana (108 an implosion at his gear either way), so damage per mana is the same.
- His 230 logger sessions on main: a second implosion heard 25% of 12 pairs 1 tick apart, 74.5% of 420 pairs 2 apart, 87.9% of 911 pairs 4 apart (the sound itself is missed in ~12%).
- Pressing every tick could only win back jitter refusals: about 1 tick on 7-15% of repeat casts (422 such in 349 recorded room clears, at most ~0.1 s a floor), at twice the use
  packets and with `ImpactAnswer` counting refused casts. Left at `FAST_REPEAT_TICKS = 2`. The sim has no such cooldown and takes every cast.
- A puzzle's wait may open the wither door the plan goes through next (`AutoSecretFeature.gapDoor`). Price the trip by its mana too: the warps, and what standing at the board and in front of the falling door would have brought back. Without that, runs short on mana lost up to 6 s later on. `Playout.doorSaves` plays the plan to its end both ways and lets waiting win on doubt, by the situations that made runs slower: mana that lasts only by the rooms' estimates, a late answer with another one behind it (he stands for that one should the rooms between go quicker), a trip that fits the wait only just, and a room on this side that fills the door's fall anyway. planbench: `-Dgapdoor=true` with `-Ddoors=1 -Dttt4=true -Dboth=true`; a control with the door for free (`-Dgapfree=true`) tells the trip's cost from a plan that merely went another way.
- The path planned while a route runs goes to the plan's next room (`Autopilot.nextAfter`), not RoomTour's own pick: that one was wrong for 57 of 60 trips. A CLEAR goes to the stand of the first kill, not the room's tile (`tripAhead`).
