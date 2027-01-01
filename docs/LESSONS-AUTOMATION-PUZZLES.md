# Auto Puzzles lessons

The puzzle autos at run time (camera, timing, leaving, each puzzle). Part of the automation lessons:
[LESSONS-AUTOMATION.md](LESSONS-AUTOMATION.md). The sim's side of each puzzle is in [SIM-PUZZLES.md](SIM-PUZZLES.md) and
[SIM-AUTOPUZZLES.md](SIM-AUTOPUZZLES.md). Problem, then fix; verified only.

## Camera and turns

- **A `ViewFreeze` lease taken per rotation is not a free camera.** It lapses 400 ms after the last hold, and a Blaze shot
  waits out the arrow's flight plus the cooldown, a reposition up to 2 s for the landing; each lapse showed the turned body
  and the next hold re-captured it, and Auto Blaze's every-tick room-center seed re-took every lapsed lease and threw his
  mouse-steered view back ("snaps my camera around everywhere"). Every auto puzzle that turns him holds an
  `autopuzzles/FreeCam` for the whole run (engage before the first aim, `keep` every tick, `release` turns the body under
  the view, shifting the hand sway by the same whole turns). 93-solve-*blaze's CameraWatch checks it every render frame.
- **`TurnFirst` reads an auto's OWN free camera as somebody else turning him, and waits 10 ticks.** Its `settle` holds a
  turn for up to `FOREIGN_WAIT` (10) ticks whenever `ViewFreeze` is held and it did not turn him itself, and `FreeCam` holds
  the view for the whole run, so every Auto Water click whose lever the reported look did not already meet went 11 ticks
  late (his Hypixel run 2026-10-15, "11 tick(s) late"; 93-solve-waterboard-timing). Auto Water turns its own body onto the
  next lever as soon as he stands where it is in reach. Since puzzles-nowait-1015 the puzzle autos' own `TurnFirst` takes a
  `FreeCam.anyEngaged()` hold as its own and never waits on it (1015-grim-puzzle-nowait: turned the tick after the landing,
  clicked the next, GrimAC clean); Secret Aura's `TurnFirst` still waits on it, so Tic Tac Toe hands its camera back before
  the aura's chest.
- **"Aimed" must mean the look the server HEARD, not the body's look this tick** (Auto Water, killer560 2026-10-18: "failed
  to flick a lever"). Two levers due as he landed were clicked the tick after the landing with the server still holding the
  warp's look; `prepare()` had turned the body earlier that tick, and `aimedAt`/`TurnFirst.readyBlock` read the body. The
  reward chest stayed locked. `AutoPuzzleUtil.gateWorldClick` (block and entity) and Auto Water's own check also require
  `RightClick.heardLook` to meet the target; the click goes the next tick. Both clicks were late (22 and 43 ticks) because
  the warps before them, sent a tick after a lever click, got no landing and `AutoReposition` waited its 40-tick timeout;
  Hypixel drops warps used too soon after a click with the same item (`util/ClickGap`, below). A use
  with no landing is sent again after twice the measured landing time plus 2 ticks (or `RightClick.eatenRetryTicks`,
  whichever is longer) plus any server stall, once per warp, while he has not moved. Testkit 1018-waterboard-lever and
  1018-waterboard-grim (the real auto on a pasted board, GrimAC).
- **A look aimed at a block's center can pass a neighbor's corner by a hair and miss in floats** (Auto Creeper Beams Melee).
  The exact eye-to-center ray met the lantern, the turned body's float yaw/pitch met the next block, and the auto turned
  every tick and never hit. `AutoBeams.visiblePoint` samples face points and keeps one only if looks 0.35 degrees either way
  meet the block too. Half the room's lanterns are set in walls, so center-only sight hid most spots.
- **An auto's own aim and the click gate's must pass the same test, or they turn the body back and forth forever**
  (Auto Creeper Beams Melee, beams-hold-loop-1126, his 11-26 4:06 PM run: 155 ticks on one lantern). `visiblePoint` took a
  seen point whose look met the lantern up to 5.5 away; `AutoPuzzleUtil.gateWorldClick` -> `TurnFirst.readyBlock` wants the
  cube entered within 4.5 and turned the body to its own aim (the center ray's entry, 4.36 but behind another block); the
  next tick the auto's first-block test failed and it turned back. Every look the auto keeps must land within 4.45
  (`HIT_MAX`), and a counter that resets on any passing tick never ends an alternation: `hitNow` counts held ticks per
  lantern and standing block (6, then that spot is failed and the next is warped to). Testkit 1126-beams-melee-hold.

## Timing and leaving

- **"Click, then warp" costs one tick, not seven.** Auto Water's warp after a lever went 7 ticks late: a 200 ms gate, the
  2-tick sneak wait, and `RightClick.mustTurnFirst`'s turn tick. `AutoReposition` in next-tick mode puts the sneak down AND
  turns the body in the tick it starts (that tick's input and movement packets carry both, after the click), and the use
  goes the next tick; on the landing it ends at once, re-waiving the gate's teleport settle (a Hypixel landing comes a round
  trip after the use, past the 3-tick waiver taken then). Clean on GrimAC (1015-grim-water-clickwarp).
- **Every bow puzzle's shot after a landing waited the gate's 6-tick teleport settle.** `AutoReposition` waived it for 3
  ticks at the USE, the sim lands 2 ticks after the use, and the landing starts its own 6-tick settle, so Blaze, Beams and
  Ice Path shot exactly 6 ticks after each landing (93-solve-*-timing). The landing re-waives the whole settle for bow warps
  too, and a trip a puzzle auto asks the Interactive Map for (`AutoPuzzleUtil.pathIfMapOn`) waives it for its landings.
  the 2-tick sneak wait and 2-tick wait after a landing are gone with the next-tick mode for every auto.
- **the `at(spot)` reads an etherwarp's landing tick as "not there yet".** He lands 0.05 over the block and gravity sets
  him on it the tick after; `ceil(y - 1)` is then the block above, so every reposition saw its own arrival a tick late.
  `AutoPuzzleUtil.at` accepts up to 0.08 over the top; a look aimed on that tick is aimed from the settled standing eye
  (`settledEye`), or a small target's edge is passed by once he drops 0.05. Auto Water's own floor check asked for exactly
  59.0 and walked to the start area after every landing on the lever floor: 7 to 17 ticks a visit, and levers late after a gap.
- **An auto puzzle's last step must call `AutoPuzzleActivity.ended()`**, or Auto Secret, Autopilot and Auto Routes wait out
  the 40-tick grace (`AutoPuzzleActivity.isWorking` stays true 40 ticks after the last mark). What Auto Secret waits on after a puzzle is the activity spell, not the puzzle (killer560, 2026-10-16:
  "it registers them a lot later than it is actually done"): solve to resume was Creeper Beams 44, Three Weirdos 41, Quiz
  23, Tic Tac Toe 12 ticks (93-solve-*-resume); each now ends its spell on its own last step (the fourth pair, the right
  chest, Oruo's final-answer line, the game over): 3, 0, 0, 3. Boulder's finish and Blaze's done do too, and so must an auto
  that leaves its room as its last step (Auto Teleport Maze's end pad sends him out and the leave-reset never did: 2 s in
  the rerun, 64 s on one floor of acplan-1020, cause of the extra length not found). On Hypixel PUZZLE_WAIT (and Autopilot's
  `puzzleFinished`) also read the map or the tab list, a refresh behind; Hypixel's `PUZZLE SOLVED! <name> ... ! Good job!`
  line, anchored with a real name group, counts the tick it arrives (`AutoPuzzleActivity.solvedByHim`). Hypixel says it for
  Tic Tac Toe ("tied Tic Tac Toe") and Three Weirdos ("wasn't fooled by <NPC>") ONLY (his logs: 233 and 230 lines, none for any
  other puzzle), so the sim sends it for those two alone (`roomsim/SimPuzzleSolvedLine`), and Oruo's final-answer line.
- **An auto that stops for good says so too: `AutoPuzzleActivity.gaveUp(ROOM)`** (puzzle-ended-room-1223, his 12-23 run: Boulder
  gave up, walked out, and Autopilot stood outside until he pressed a key; its timeout was 75 s). Boulder's end was filed
  under the room he stood in by then, and the give-ups of Teleport Maze, Ice Fill, Three Weirdos and Water Board told nobody. An
  auto whose last step is the walk out of its room names the room itself (`ended(ROOM)`). Autopilot leaves in that tick and
  does not count the puzzle as done. Testkit `1223-sim-puzzle-ended`. Tell it only where he can leave from: no ability works
  in the Teleport Maze, so a run that was told in there stood on, every warp refused (sim, 12-24). Its auto walks him to the
  door first (`AutoTeleportMaze.giveUp`), from the center cell over the end pad; from any other cell only a pad leads on.
- **Leave a puzzle on its auto's `AutoPuzzleActivity.ended()`, not the map's check.** Hypixel's check for Higher Blaze came
  7 s after the auto ended. (Until 2026-11-26 the sim sent a Blaze "PUZZLE SOLVED!" line a tick before the auto ended, so
  93-solve-higherblaze-leave left at 0 ticks on main too; Hypixel sends none, so the sim no longer does.) Holding the sim's check back from the test thread races the packet.
- `AutoPuzzleActivity`'s name was the LAST mark of a tick, and one tick of a chest step marks three ("Ice Path", "Ice Path
  chest", "Puzzles"), so every "say it once per change" reader said it every tick (Autopilot's "Waiting for ..." twenty
  times a second). The name holds for the working spell; Auto Secret says each reason once per room (102-sim-autosecret).
- **A fallback that hands over to another mode inherits that mode's preconditions** (Creeper Beams Melee). Melee ran out of
  on-foot pairs and handed the room to Shoot mode, whose first step is an etherwarp onto the center platform; from deep in
  the room there was no line onto it, AutoReposition refused once, and the auto sat there (1018-beams-melee-after). Melee
  reaches each lantern itself (spot, AOTV, shot).
- **A teleport has landed when the server sends a position, wherever it put him** (Creeper Beams Melee, creeperbeams-1118).
  Hypixel cuts an AOTV short with "There are blocks in the way!" (the line first, then the position, then tp_accept) at
  spots our dash model does not predict; the auto took only a landing within 1 block of the plan, so it let him fall and
  waited 20 ticks each time (134 of his 296 ticks on 11-18). Count server positions (`AutoPuzzleUtil.serverPositions`, fed
  by PuzzlePacketMixin) and judge reach from where he actually is. Hide Useless Messages had also dropped that line in
  ALLOW_GAME, so the refusal reader never ran: it is hidden in `ChatTidy.shouldHide` now. A dropped etherwarp used while
  falling is resent too (same x/z, no rise, no server position since the use). Testkit 1118-beams-melee-replay replays his
  room with `SimAbilities.setTestDashShort`.
- **A puzzle auto's dig waits a tick when his right click goes in that tick** (Creeper Beams Melee, creeperbeams-1118): a
  dig before his use_item in one tick is experimental GrimAC PacketOrderI (`type=place/use, digging=true`); `meleeClick`
  checks `ActionGate.hisUseGoesThisTick` like Breaker Aura. A same-tick test must press his key BEFORE calling the auto in
  START_CLIENT_TICK (his input lands between frames); pressing it after hid this flag from the guard and the test alike.
  Testkit 1018-beams-melee-grim rounds 7-10 (use, attack, swap, move) check the wire.
- A puzzle's exit waited on the server and on the ground (beams-exit-1129, his 11-29 run: 6-19 ticks from the last Creeper Beams hit to the exit warp). AutoSecret left on the auto's own ended() signal, but Beams called it only after the pair-joined sound (2-3 ticks) and the solver's list (1), the leave ran at END so the trip's sneak missed that tick's input, and decide() waited for canPath's onGround while he fell from a mid-air hit (13). Fix: AutoBeams ends the run on the SENT last hit (AutoPuzzleActivity.endedPending with a confirm check and a 12-tick + lag window that revokes it), ended() fires a listener inside the same START, AutoSecret leaves and decides there, in the air too (every trip may start in the air), so ClearExecutor's START presses the sneak in that tick and the use goes at N+1 (N+2 while the sneak is fresh; never N: dig + use in one tick is experimental PacketOrderI). A revoked end sends AutoSecret back (goBackIfStepMissed). Every auto's ended() now leaves in its own START; only Beams' melee ends early. Testkit 1129-sim-beams-exit(-miss), 1129-hx-beamsexit-same-*.
- A trip out of a puzzle must be let off the ground at EVERY gate, not just the first (trap-beams-again-1129): after an AOTV last hit at y 82 the decision went, then `pathToRoom`, then Auto Clear's `travelToRoom` each asked for the ground again and the 0.9 s fall was waited out. No trip asks for the ground now (aclt-airstart-1223, docs/LESSONS-AUTOCLEAR.md). A DECIDE held through the puzzle's run (`holdForPuzzle`, not PUZZLE_WAIT) must decide in the tick the hold ends. Testkit 1129-sim-beams-exit-air (Long Hall next door) and 1129-sim-beams-exit-far (Fairy next door, a jump inside the last-hit tick through LogTap.onModLine).
- A puzzle's exit waited on the server and on the ground (beams-exit-1129, his 11-29 run: 6-19 ticks from the last Creeper Beams hit to the exit warp). AutoSecret left on the auto's own ended() signal, but Beams called it only after the pair-joined sound (2-3 ticks) and the solver's list (1), the leave ran at END so the trip's sneak missed that tick's input, and decide() waited for canPath's onGround while he fell from a mid-air hit (13). Fix: AutoBeams ends the run on the SENT last hit (AutoPuzzleActivity.endedPending with a confirm check and a 12-tick + lag window that revokes it), ended() fires a listener inside the same START, AutoSecret leaves and decides there with an air start (AutoClearUtils.roomAllowsPath), so ClearExecutor's START presses the sneak in that tick and the use goes at N+1 (N+2 while the sneak is fresh; never N: dig + use in one tick is experimental PacketOrderI). A revoked end sends AutoSecret back (goBackIfStepMissed). Every auto's ended() now leaves in its own START; only Beams' melee ends early. Testkit 1129-sim-beams-exit(-miss), 1129-hx-beamsexit-same-*.
- An air start must reach every gate on the trip, not just the first (trap-beams-again-1129, his 11-29 ~11:40 PM run): after the same AOTV last hit at y 82 the autopilot picked a clear TWO rooms away, and AutoSecret.pathToRoom -> AutoClearUtils.pathToRoom checked canPath (on the ground) again, so the trip failed at once and SETTLE waited out the 0.9 s fall. pathToRoom now takes the air start (`pathToRoom(..., air)`). Still ground-gated: a clear of the room NEXT door goes to Auto Clear, whose travelToRoom waits "to land" (open item). Testkit 1129-sim-beams-exit-far (Fairy next door, a jump inside the last-hit tick through LogTap.onModLine).
- An air start must reach every gate on the trip, not just the first (trap-beams-again-1129, his 11-29 ~11:40 PM run): after the same AOTV last hit at y 82 the autopilot picked a clear TWO rooms away, and AutoSecret.pathToRoom -> AutoClearUtils.pathToRoom checked canPath (on the ground) again, so the trip failed at once and SETTLE waited out the 0.9 s fall. pathToRoom now takes the air start (`pathToRoom(..., air)`). A clear of the room NEXT door goes to Auto Clear, so `clearRoom(room, air, ...)` carries the flag into travelToRoom too (roomAllowsPath instead of canPath while the player is still in the air; cleared once it lands or the trip starts). A DECIDE held through the puzzle's run (holdForPuzzle, not PUZZLE_WAIT, so onPuzzleEnded never ran) also takes the air start when the hold ends: without it the exit went 4 ticks after the last hit, not 2. Testkit 1129-sim-beams-exit-air (Long Hall next door) and 1129-sim-beams-exit-far (Fairy next door, a jump inside the last-hit tick through LogTap.onModLine).
- **A Beams melee lantern costs one round trip, not two** (puzzlespeed-beams-1223, his 12-23 11:35 AM run: 62 to 81 ticks from the
  door to the last hit). It waited for each hit's sound before it moved on, hit the tick after the landing, and the first warp
  sat out the 6-tick settle of the trip in. Now only the next HIT waits for the answer: the sneak and the look for the next
  lantern go in the hit's own tick and the warp the tick after (dig and use in one tick is PacketOrderI), the hit goes in the
  landing tick (the teleport's accept already reports the look), and the first warp waives the settle (only a warp, only while
  no trip is under way; never a hit or a shot). A hit with no answer in 12 ticks sends him back to that lantern. Not proven on
  Hypixel is a hit in the landing tick itself, so the first one that goes unanswered turns them off for the session
  (`AutoBeams.landingHitMissed`). The server sends his own pose back to him, often with the landing itself, so he reads as
  crouched for the start of that tick and a look made for the standing eye missed the two nearest lanterns (a tick each): the
  pose is set to standing first, as vanilla does at the end of the tick. Testkit 1223-beams-melee-speed, 1223-beams-melee-miss, 1223-hx-beamsmelee-same-*.
- **A sneak let go before a landing flags his next step on GrimAC** (Simulation 0.0686, read from its bytecode): it slows a step by
  the sneak it had seen at the last move with a position, and neither a look nor a teleport is one. So a W pressed in the landing
  tick, at full pace, was judged as a sneaking one. `MoveHold.keysUp` keeps his walking keys up through the tick after the landing.

## Chests

- **Nothing ever opened Water Board, Ice Path or Ice Fill's reward chest.** Secret Aura skips Ice Path and Ice Fill
  outright (`SKIP_ROOMS`) and in Water Board waited for the tab list or the map to say the puzzle is over, which Hypixel
  says only once that chest is opened: it reads the gates now (`WaterGates.open`) when Auto Water Board is not playing. The
  autos open it themselves (`autopuzzles/RewardChest`), Secret Aura or not; testkit 93-solve-*-claim run with Secret Aura off.
- **A chest is not a block to etherwarp onto.** Tic Tac Toe's chest trip asked the Interactive Map for the chest itself
  ("is not etherwarpable ... Nothing searched") and the secret was never taken. Trips to a block go to a standable block
  that has it in reach (`AutoPuzzleUtil.reachSpots`), as Auto Blaze's already did.
- Sim Ice Fill's two reward chests sat on coordinates read off one capture; Mod Only Test's holds gray wool there, so no
  chest stood until it searched for the torch-lit pedestals by the iron bars.
- **A held container close must die when the server opens a window** (termclose-1115, killer560 2026-11-15: "Why is it
  closing terminals sometimes", 7 of 66 terminals shut the second they opened). `util/StillHold` holds every
  `ServerboundContainerClosePacket` while the server has him moving, sprinting or sneaking, and sent it later with no
  check. Fast Leap's hidden-menu close went out mid-sprint, was held, and was released the tick the terminal screen
  released his keys; Hypixel closes whatever window is open on any close, so the terminal shut. Five of the seven had his
  own Fast Leap 2-5 s before. `StillHold.onServerOpen()` (render thread, HEAD of handleOpenScreen via AutoCloseChestMixin)
  now drops every held close. Testkit 1115-termclose-stillhold (boss session) fails on 03e527b54.
  That was not enough (termclose-1118, his 11-18 runs: 3 of 125 terminals and several /stats menus still shut): the held
  close often left as he STOPPED, before the terminal's open packet was handled, and the server had already closed that
  leap window itself after the teleport (97 of 99 StillHold releases that day). Hypixel answers a close for a window it
  already shut with a close of its own, and vanilla `handleContainerClose` shuts whatever screen is open, whatever the id.
  `StillHold.onServerClose(id)` (HEAD of handleContainerClose, InventoryWalkCloseMixin) drops a held close for the window
  the server just closed. Testkit 1118-termclose-serverclosed (boss session) fails on dbceac2df.

- **Water Board's chest unlocks the tick the last walkway layer pulls back** (waterboard-chest-timed-click-1126,
  killer560 2026-11-26: "click the second that the bars in the middle move out of the way"). His logger sessions of
  11-18..11-26 (10 boards, killer560s-mod-logs/wbchest-1126-analyze.py): every click before the third layer's middle
  piston (relative (15,54,z)) retracted got "That chest is locked!" 2-3 ticks later, every click after it opened the chest,
  one only 1 tick after. The old step probed every 20 ticks and clicked every 4 once the tab said solved, so it opened
  1-16 ticks (mean ~10) late, and on 11-25 it spent its 5 probes before the gate and never clicked again.
  `autopuzzles/WaterGates` re-reads the five cells (15,56,15..19) only when a block, section or block-event packet touched
  them (PuzzlePacketMixin), and `RewardChest`'s gated mode clicks the tick they read clear and again only on the locked
  line (`ChestWindows.lockedSince`) or an overdue answer.
- **A reward chest is clicked and left.** On Hypixel the whole answer to a puzzle's reward chest is its lid, 3 to 6 ticks after the
  click, with no window; no click in his recorder logs of December was lost, and two chests clicked two ticks apart both opened (8 of
  8). With Auto Secret running `RewardChest` sends the end with the last chest's click (`AutoPuzzleActivity.endedPending`) and goes
  back only for a chest that does not answer within `AutoPuzzleUtil.answerWindow`. A test of it needs lid-only chests
  (`level.blockEvent(pos, block, 1, 1)`): the sim's own open a window.
- **The first warp out goes two ticks after a puzzle's last click, never sooner.** Hypixel drops many warps sent one or two ticks after
  a block click with the same item, so that gap is three; two ticks after a chest or skull clicked with ANOTHER item it took 261 of 262, and
  one tick after is not known (`ClickGap.tooSoon`). `AutoPuzzleUtil.handForLastClick` takes an empty slot before that
  click (only its click leaves no unpaired half, which costs the second warp a tick too), else the Dungeon Breaker, else the AOTV. The wait
  carries the swap back to the AOTV, the sneak (`ClearExecutor.primeNextWarp`) and the turn to the warp's look, which an unpaired click needs
  heard first (`RightClick.mustTurnFirst`). Never click with the dungeon map in hand: that opens the SkyBlock menu.
- **Tic Tac Toe's "PUZZLE SOLVED!" line comes about 62 ticks after his last move**: that move is made at seven marks
  (`TicTacToeSolverFeature.isLastMove`) and the computer fills the ninth square by itself, with him rooms away. Filed under the room he
  stood in, it named a wrong room 14 times out of 14, three of them puzzles still to do; `AutoPuzzleActivity.solvedRoom` reads the
  room out of the line.
- **Higher/Lower's secret chest does not exist until the last blaze is dead**: on Hypixel it comes 6 to 11 ticks after the last shot, he is
  there 4 to 11 ticks after it. `AutoBlaze.aimAtChest` turns the body to the box the chest will fill before it is there, so the click goes
  the tick it appears; the way there is searched while the bow cools down for the last volley (`ClearExecutor.planAhead`), and the trip is
  over on its confirmed landing (`etherPathArrive`, `finishArrivalEarly`) instead of after the ~9-tick settle. The sim's Blaze chest stands
  from the start: a test of this has to take it away until the last kill (1223-exit-higherblaze, -lowerblaze).
  Because it only appears with the kill, a visit between shots cannot work. `BlazePlan` prices the LAST shot to the chest click
  (`max(flight, 1 + walk)`, `walk` = the table's planner warps to the chest stand, testkit 1230-sim-blazewalk). Priced over the whole
  room instead, earlier ties picked warps that cost ticks in the real client (blaze-lastspot-1230), so only the last blaze is, and
  only in Lower (8 ticks shot to chest against 9-10; Higher stayed 10-12 whatever the spot). A spot is checked from the arrival eye
  (feet at block + 1.05): 0.05 lower passed lines that failed on arrival and cost a second warp.

## Per puzzle

- **Blaze: the ten blazes come in over 4 to 9 ticks after he enters**, and the solver read the room every fifth tick: about 3 ticks lost per
  room. `BlazeSolverFeature.scanNow` reads it at Auto Blaze's own START every tick until the list is settled (for `LOOK_TICKS` at most in a
  room that shows none), after the guard's own look at the list, so an old list still never starts a room.

- **A shot that kills at once is no refused shot** (blaze-deadshot-1225). The arrow is added and removed in one tick, so a look at
  the world each tick never saw it: 16 of 16 "shot made no arrow" verdicts in the recordings were shots the server had answered,
  and each one slowed the bow by a tick (Higher Blaze at 18 to 19 ticks a shot for a 14 tick cooldown). `AttackCooldown.arrowAdded`
  hears the arrow as it is added. The computed interval is exact on Hypixel, nothing on top. Testkit 1225-shotcd-samekill.
- **Simon Says: a frozen client lost lantern steps** (flake-ss-auto-only-1120). The wall was polled once per client tick, but
  after a freeze the client applies the whole packet backlog before its next tick, so a step that lit and went dark inside
  it was never seen (Auto Solve waited forever for it) and two steps of one backlog were recorded in grid order (a wrong
  press broke the device). `SimonSaysGridMixin` (HEAD of `ClientLevel.setServerVerifiedBlockState`) queues every server
  change on the wall and button grid while the device is watched, and `detectGridChanges` replays it in arrival order,
  buttons and the grid-reset edge included (`buttonSeen` keeps the reset edge, as a reset clears `lastGridStates`); the poll
  stays as a net. Testkit 1120-boss-ss-auto-freeze (2 s freezes at rounds 2 and 3) fails on the old jar.
- **Blaze: a miss waited a fixed "arrow flight + 4 ticks".** A volley that killed already ended the wait (the target's label
  stand removed), but a miss held the next volley the simulated flight plus 4 ticks (93-solve-blazemiss-*-timing: 5 to 6
  ticks after the arrows had ended; the chest after a missed final volley up to 16). `AutoBlaze.VolleyWatch` takes the
  volley's arrows as they appear by his eye and calls the result when none can still reach the target: removed by the
  server, stuck (`AbstractArrowInGroundAccessor`), or moving away from it (velocity against the direction to it - a
  Terminator's side arrows). A removed arrow waits for the server's next update unless the target's label already changed.
  The solver's list holds a blaze for a tick after its kill (it re-reads after the autos), so the order is filtered of
  removed entities - aiming at the dead one sends the volley through its spot at the next one up. Result: 0 or less in
  every volley; no kill out of order in 93 kills.
- **Blaze: "the list stayed empty 30 ticks" is not the only way to know the room is done.** When the list goes from one to
  none with the last target's stand gone and an arrow of the volley at it struck, Auto Blaze calls it done that tick (main:
  30-31 ticks after the last kill, then the grace). The volley's arrows must be picked up every tick of the wait, including
  under the secret trip and a warp, or the kill cannot be told from a chain rebuild.
- Auto Blaze started its own reposition while an Interactive Map trip it had asked for was still moving him; the warp never
  saw its landing and timed out 40 ticks later (blazemiss-lower). `cyclePosition` waits while `ClearExecutor.isBusy()`.
- **The sim's Terminator spawned its arrows from where the server player was when the spawn TASK ran, not when the use was
  answered**: an etherwarp sent the next tick was often handled first, and the volley flew from the landing with the old
  aim (93-solve-lowerblaze-speed: shots lost, a 170-warp ping-pong). Arrows start at the answered eye - 0.1, as vanilla's
  owner constructor does.
- **Tic Tac Toe: "no move for him" is not "the game is over".** Hypixel's computer answers a second or two after his click,
  and the board in between has no move for him either; Walk Out read that gap as finished and warped him out after the
  FIRST click, then walked him back in. The sim painted both marks in one server tick, so it never showed. The walk-out
  waits for `TicTacToeSolverFeature.isGameOver` (or the tab list), and the sim's computer replies
  `SimTicTacToePuzzle.REPLY_TICKS` later (an estimate: his real clicks came 3 s apart against the auto's 0.5 s gap).
- **The sim decided a Tic Tac Toe click on the CLIENT and took the square's button away in a server task queued before the
  click's own packet**, so the server saw air and fired an AOTV's Instant Transmission into the board (4.2 blocks,
  93-solve-tictactoe-grab). On Hypixel a board click never moves him; `SimAbilities.blockWins` lets a square win.
- **Boulder started at the doorway only on ClearExecutor's arrival counter**, which moves only when a map path ends within
  1.5 of its planned landing - never for his own etherwarp, nor a map trip that ended off its plan. Standing on the doorway
  spot (filed by the live map under the tile next door) it never started; walking in did. Any server teleport that leaves
  him there starts it (`ClearExecutor.positionPackets`); 93-solve-boulder-doorwarp (a real map press, -mapwarp, passes on
  both). Its walks also only sprinted on long straights.
- **Boulder: a path follower tuned at a vanilla sprint swings off the line at his sim speed** (killer560, 2026-10-16: "the
  boulder pathfinder broke going out"). At speed 600 a sprint covers ~1.7 blocks a tick; the 1.2-block pursuit carrot was
  under a tick ahead and each tick's turn an eased fraction of what was left, so the yaw swung -175, -192, -142, -246 on a
  straight 29-block roof run until "more than 1.6 off the segment" called it "pushed off the path"
  (93-solve-boulder-speed-aura: 4 of 4 runs, 2 gave up). Where open floor at his height reaches the way out, the exit is one
  straight run aimed at a point past the doorway (`AutoBoulder.runOut`). The button mode's walks at that speed slid past
  corners, fell off the one-wide stairs and pressed into their wall; letting go of W cannot brake them (one tick of W alone
  carries ~1.7 blocks), so a fast path walk is a sneaking walk (~0.4 a tick), corners are turned mostly standing, a stair
  point is only passed by standing on it, and the cell path is pulled tight first. A sprint-the-straights variant failed 2
  of 4 (a 2.5-block fall, a re-plan).
- **Boulder: the Autostep Talisman turns the log under the bars into a step up** (killer560, 2026-12-23: "the step up
  talisman stepping up by the chest"). The Secret Aura run held forward into the log at relative z 27. At step height 1.0
  that is a full-block climb in one tick: the chest went from 4.29 to 4.98 away and the auto gave the room up. Now
  `pathfinding/StopShort` stops him between the first spot in reach (relative z 26.36) and the log (26.70) with whole
  presses of W, sprint and S, and from on top of the log he backs off it. Crouching at the log works too (0 climbs in his
  session's sneaked contacts, 16 unsneaked), but the step height follows the key 2-3 ticks later at his 40 ms and Secret
  Aura pauses while sneaking: 3 to 5 ticks behind, the planned stop 0 to 2. Any walk that pushes into a wall on purpose has
  to ask `player.maxUpStep()` first.
- **Boulder looks at the chest before it is in reach**: Secret Aura's click goes at once along a look the server has heard,
  and waited up to 10 ticks for the turn when the look came down only at the bars.
- **Boulder's Secret Aura run has no wait of its own left** (boulder-speed-1225; it spent 15 to 17 ticks a room on them). The
  body turns whole in one tick: the camera is held, so nothing is seen of it (his "really choppy" of 10-06 was his real look,
  which the Buttons mode still turns at a hand's pace). The aura's Click Delay is skipped for this one chest
  (`PuzzleHooks.awaitsChest`). He runs out on the tick after the click, not after its answer: of 959 chest clicks in his logs of
  12-20 to 12-24 none was lost and 957 were answered within 9 ticks, so after 10 he goes back for it (`AutoBoulder.clickLost`).
  No turn in the click's own tick: GrimAC's RotationPlace judges the click by that tick's look too. The window now arrives on the
  run, and `util/StillHold` keeps Auto Close Chest's close until he is still, so one tick goes with no key down.
- **Hypixel refuses warps INTO Boulder as well as out of it** ("You cannot do that in this room!" for warps aimed at it from
  outside: 11-11 9:42:20 PM, 11-15 8:25:45 PM, 12-03 11:38:51 PM, 12-04 1:39:06 PM, 12-10 12:25:39 PM), so the run down the
  roof and back, about 30 ticks each way at his speed of 350, is forced.
- **Boulder's fast walk (Buttons mode, over speed 200) keeps the sneak down while his slide would take him off a stair, and
  all the way with the talisman**: the first tick of W after a new sneak press is not slowed (0.76 of a block at 600, 1.65
  with the slide), which is quick on the flat but carried him off the stair's side once the sneak was let go for the turn.
  With the talisman the server uses step height 0.6 from the press on and he uses 1.0 for 2-3 ticks more, so a one-block
  drop walked in between was a server correction.
- **A button is in reach when the crosshair ray reaches its outline, not its block**: 4.0 from the block's box can be 4.9
  from a button on its far face. The auto turned on such a spot for 60 ticks and gave the room up.
- **Three Weirdos: the auto never moved, and the reach is why it never had to** (killer560, 2026-10-15: "it cannot reach
  the right person"). The reference clicked every CLICK stand within 5.48 feet to feet, which from the room's middle covers all
  three; ours is the measured 3.0 eye to box (an entity interaction), and from the Interactive Map's spot (relative 15, 68,
  22) the far weirdo is 3.26 off in every rotation (93-solve-weirdos-reach). `AutoWeirdos` moves onto the spot reaching the
  most weirdos left (then their chests) by its own next-tick etherwarp (a first hop, a walk or an Interactive Map trip when
  no line reaches one; from the doorway the weirdos are ~21 blocks off, past the 16-block scan it first had), and talks one
  a tick with the body turned onto the next in the same tick. Its "waiting" log alternated two reasons every tick (781
  lines in 20 s) because the talk and the solver each logged their own; one owner per tick now. The talked-to set follows
  the stands, not the RoomEntry: a rebuilt room or the sim's new round reuses the entry, and the second round found "all
  three talked to" and never spoke.
- **Quiz: a question can be asked while he is in another room** (Oruo's lines reach the whole dungeon), and Quiz Solver
  reset its answers on every room change, so a question asked while Auto Secret was doing another room was gone when he
  walked back in. While `QuizState.inProgress()` a room change only drops the pillar positions.
- **The Quiz starts when a player walks into the room, not on a click on Oruo** (killer560, 2026-10-18). His logs put the
  intro 0-1 s after his own room entry in all 47 runs where he walked in, so Auto Quiz no longer walks to a guessed "CLICK"
  stand to talk. The sim starts Oruo on the footprint, and Oruo's intro can reach the client a tick or two BEFORE the live
  map names the room, so anything pairing the two must allow either order ([QuizLog] does).

## Terminals

- **Burst mode (termburstonly-1116).** `checkPendingClicks` used to drop any pending click whose slot was no longer
  highlighted, and Numbers highlights only the next 2-3 panes, so a whole-board Numbers burst lost track of its later clicks
  at once and the next burst re-sent them; a Numbers pending click now stays up to 1500 ms while its slot is unchanged, and
  Numbers bursts again only once every answer is in. A Rubix pane clicked n times in one burst is ONE pending entry with
  `left = n`, counted down on each slot change, so a later burst never clicks it again before all n answers land. Burst
  mode is gated before Stream Safe in `tickAutoClick`, and Stream Safe's hand then applies to Melody only (`streamSafeHand`).
  Bursts keep at least 75 ms apart even at Delay 0 (`MIN_BURST_GAP_MS`, termburstgap-1117): under load the client runs catch-up ticks 6-25 ms
  apart and two bursts landed in one server tick (Panes at 5 arrived as 9); even 40 ms and 50 ms floors still let a late server tick take two
  bursts (Panes at 1: 15 bursts on 14 server ticks). The proof is server-side, not a wall-clock gap: testkit 1116-term-bmode-* and
  1117-term-bmode-catchup-* deal the server's container.click events (stamped with the server tick) to the wire bursts and fail if any
  server tick carries clicks of two bursts.
  Test notes: Block Input While Auto Clicking (default ON) swallows his real screen clicks, so a same-tick screen-click
  case turns it off; a test attack must go at START_CLIENT_TICK like vanilla's, or it lands after the move and GrimAC Post
  flags the TEST. Whole-terminal bursts (size over 5) are clean on Grim but unproven on Hypixel.
- **Burst Finish (termburst-1111).** Up to 5 container clicks in one client tick, all under one `ActionGate` grant, are
  clean on GrimAC default and experimental for every terminal type, including a Rubix pane clicked twice in the same tick
  and his own click plus a hotbar swap in that tick (testkit 1111-menu-term-burst-*). The burst waits only for the server
  to answer the clicks already sent (no `pendingClicks` entry younger than the retry timeout), not for the per-click delay;
  a dropped click stays pending and goes again in the next burst. Numbers counts its red panes from the items, since
  `currentHighlights` holds only the next two or three. Any container click sent while movement input is held draws
  MultiActionsC on DEFAULT Grim and the server drops the click, burst or not; with a screen open he moves only through
  Inventory Walk, whose Stop To Click holds clicks until he stands still.
- The loaded gate below tracks ONLY the window its open packet named (clickorder-1116): it first followed any container id, so a
  window-0 inventory packet between the board's updates reset it, the board read "not loaded" until 3 s after the open, the
  highlights froze on pane 1 and Auto Terminals re-clicked pane 1 ("Wrong number!", Click in Order, his 11-16 log). The
  testkit hx terminal option `invSync` sends that window-0 update before every board change (1116-term-invsync-*).
- Terminal loaded gate, stall net and Burst Size (termplus-1112). A board counts as loaded only once every window slot has
  been described: `TerminalBoardLoadMixin` (TAIL of handleOpenScreen / handleContainerContent / handleContainerSetSlot)
  keeps a BitSet per container id; an open or contents packet that carries any item marks every slot, an all-empty one marks
  none, a slot packet marks its slot. A container no packet was seen for, or one still incomplete after 3 s, passes. The stall
  net (`stallNet`, after the First Click Delay gate) fires when 2.5 s pass with no click sent while clicks remain and drops
  `nextAutoClickAllowedAtMs`, `pendingClicks`, `predictedSlots`, the sticky slot and Melody's scheduled clicks. Burst Size 1-21 was
  swept at 5, 8, 10, 13, 16 and 21 on a 24-target Select board, with the player's use, swing, hotbar swap and container click in
  the burst tick, on default and experimental Grim: the wire shows exactly Burst Size clicks in one client tick (+1 with his own
  click) and the server answers every one. Testkit: hx `parts`/`partGap` open an EMPTY window and send the slots in parts
  (1112-term-parts fails on the termburst jar: a click at tick 275 before the last part at 301), `dropClicks` drops a reply
  (1112-term-stall-*; the case wedges the pacing so only the net can recover), 1112-term-burst-size-N[-sametick].
- Terminal "thought it was done" (termdone-1112, owner on real Hypixel F7, 2026-11-12: closed and reopened one): his 6 MB log at 13:42-13:54 holds NO stuck terminal (every terminal solved in 0.9-2.3 s, no "[AutoTerms]" warning, no "settled with nothing" line), so the cause is NOT proven. Ruled out by reading: predicted-pickup latch (only Rubix PICKUPs predict; restored by `resyncPredictedSlots`), stale Rubix target (reset in `beginTerminal`), `stickySlot`/`pendingClicks` (time out), `foreignClickFailed` (logs ERROR). Open suspects: a natively glinting board item (Starts With / Select skip every `hasFoil` item except Golden Apple) and a Hypixel window that never fills. `noteEmptySolve` now also fires when a stabilized board stays empty 2.5 s while open, with a board dump (item, count, foil, name): grep "[AutoTerms]" "nothing to click" in the next report and fix from that dump.
- **A mod chat line in flight as a terminal opens gets the terminal closed** (termclose-1111, killer560 2026-11-11: "something
  keeps closing my terminals"). His 26.3 logs of 11-11 (killer560s-mod-logs/termclose-1111-scan.py, -flight.py): 75 real F7
  terminal opens; every one Hypixel closed unsolved had one to four of our /pc lines (Leaping To, Cringe, Posmsg) sent and
  not yet echoed at the open, while all 41 opens with none in flight were solved. chatnow-1112 (2026-11-12) replaced the
  near/click/settle holds with his rule "nothing goes off in a terminal": `util/OutgoingChat` holds every mod-originated line
  while a terminal GUI is open (`HudVisibility.isTerminalMenu`) and sends it on the first tick none is open (dropped if over
  30 s old); his own commands never wait. The log says `[OutgoingChat] holding ...`. Testkit 1112-hx-chatnow-terminal.
- **Hypixel's terminal click limit (friendterms-1119).** A terminal takes at most 5 clicks in 10 server ticks and drops the
  rest with no answer (measured; `bosssim/BossTerminals.onClick` does the same). A friend's Min Delay 90 ms with Burst Finish
  lost 12 clicks on 4 sim boards (each a 600 ms retry; 3 Panes re-sends) while the owner's 100-130 ms stayed just under it.
  `TerminalSolverFeature.clickBudget` keeps the last 5 click times (550 ms window: 10 ticks plus one of jitter): paced, Stream
  Safe, Hover, Hold and Queue clicks wait for room and Burst Finish waits until its burst (up to 5) fits; Burst Mode and a
  Burst Size over 5 are the owner's and stay unpaced. Testkit 1119-boss-term-click-limit (`500-boss-session:,` prefix).
- **Sim terminals must send slot packets, as Hypixel does (friendterms2-1119).** Auto Terminals clicks through
  `screen.slotClicked`, so every other mod's slotClicked hook runs first. Odin's Terminal Solver (odtheking/Odin
  `AbstractContainerScreenMixin` HEAD of slotClicked, `TerminalSolver` GuiEvent.SlotClick) cancels EVERY click while a terminal
  is open and re-sends only the one its own solution allows; that solution is built only in `AbstractContainerMenu.setItem`
  (a slot packet), which a whole-window contents packet never calls (`initializeContents` uses `Slot.set`, javap 26.3).
  Hypixel opens an empty window and sends each slot as its own packet, so it works there; the sim sent contents packets only
  (`openMenu`, `broadcastFullState`), Odin's solution stayed empty and a friend's sim Numbers never got one click through.
  `BossTerminals.Menu.sendSlots` now sends every window slot as a slot packet after the open and after each click. A sim screen
  that another mod must read as Hypixel's describes its slots the same way. Testkit 1119-boss-term-friend-numbers.
  Why ONLY Click in Order failed for him (orderonly-1119, reproduced with test-side stand-ins of both filters, testkit
  `ForeignTermFilter`): Odin's filter would have blocked every type but Melody (Melody's redraw is the one sim path that
  sent slot packets), so his Odin Terminal Solver was off ("New terminal: NUMBERS" is Odin's TerminalUtils, which logs with
  the solver off). NoFrills' Terminal Solvers has a switch per type, all off by default; with only In Order on, it cancels
  every click on a "Click in order!" board while its slot-packet-built solution is missing, and leaves the other types
  alone. On the pre-fix sim that gave exactly his report (Numbers 0 clicks through, the rest solved); with `sendSlots`
  every type solves under both filters. Testkit 1119-boss-term-odin-filter, -nofrills-order, -nofrills-all.
- **A click another mod swallows must not wait for an answer (zeeks-simterm-1120).** After the slot-packet fix the friend's
  sim Rubix still sat 4 s unsolved (his 11-20 report). NoFrills' Colors solver cancels a click for 10 ping-ticks after the
  open, for 1 tick after a click it passed (so 4 of a 5-click burst), and on a pane at the board's most common color; each
  cancel left Auto Terminals waiting the 600 ms retry timeout for a click that never went out (stand-in: Rubix 3.6-6.0 s, 11-15
  cancels), and its sticky pane (a Rubix pane needing 2) could sit at the most common color and be refused for good. Now
  `TerminalClickSentMixin` counts `MultiPlayerGameMode.handleContainerInput` calls: a slotClicked that reaches none was
  swallowed, the caller treats it as never sent (next try after the normal delay, not counted in the 5-in-10-ticks budget),
  and the paced clicker skips that slot for 300 ms when another is free (Rubix 1.7-2.0 s, no stall). Odin's own re-send goes
  through handleContainerInput, so it counts as sent. The sim's terminal menus answered every click with a full contents
  packet (all slots); Hypixel sends only the changed slots, and Odin's Starts With drops every slot a packet names after a
  click attempt, so the full re-send stalled Starts With once clicks stopped waiting. `BossTerminals.Menu` now answers through
  vanilla's `broadcastChanges` only (`broadcastFullState` is routed there too). That solver also never moves a Rubix pane at
  the board's most common color, so a cheapest target that is not the most common color could stall for good (lane
  1119-boss-term-nofrills-all, 123 cancels): a refusal no timing gate explains (600 ms after the open, 150 ms after the last
  click out) on a pane whose color outnumbers the target switches the target to that color (`noteRefused`); Odin keeps our
  target, so the timing guard keeps its first-click protection from switching it. `List.of(...).indexOf(null)` throws: the
  first version crashed the client on an empty slot. Testkit 1120-boss-term-zeeks-seq(-nf, -odin): twelve boards one after
  another, each but Melody solved within 3.0 s (the stand-in's gates alone need 2.0-2.5 s for a 10-click Rubix); cheat only.
- **Auto Ice Fill on Hypixel (icefillbugs-1118, his 2026-11-18 run, table killer560s-mod-logs/icefillbugs-1118.md).** Hypixel
  judges where he stands ONCE PER SERVER TICK: two hops handled in one of its ticks are one two-tile move ("Don't move
  diagonally! Bad!", pos ids 11 and 12 in one tick). With Delay 1 / Adaptive off the old auto hopped every tick whatever he
  stood on, so any server stall bunched hops and broke the section; a hop now goes only from the point he stands on, after
  the last one LANDED (the stair step too), and the delay counts from the landing. The sim judged every landing and passed
  that run; it now judges once per server tick and fails a same-level diagonal (`SimIceFillPuzzle.judgeNow` is the
  testkit's immediate judge). Hypixel's etherwarp eye varies: the same look from the same spot landed on the start tile
  and, 4 s later, on its neighbor (fits 1.27 vs 1.54), so a recovery warp takes a look that lands on its block from 1.27,
  1.54 and 1.62 (`AutoIceFill.firmAim`; else the stair step, else the old aim) and a landing on another block ends the warp
  at once instead of after the 40-tick arrival wait. A point counts as stood on up to 0.06 over it (an etherwarp landing
  is 0.05 over), or the recovery fired a second straight-down warp. A give-up releases the free camera. Testkit
  93-solve-icefill-1118-bunched/-recovery/-sweep, 1118-same-icefill-* (Grim).
- **Auto Ice Fill speed (icefill-start-1225, 58 complete recorded fills; numbers and scripts in killer560s-mod-logs/icefill-start-1225-state.md).**
  One tile a server tick is the ceiling: two landings in one tick break the section even in a straight line, and no tick ever
  filled two tiles. First hop to last tile is then 3.25 s (66 tiles) to 3.85 s (78). The auto takes about 10.4 s because each
  hop waits for the last one to land: the round trip, then the server's next tick, then up to 50 ms until the client's next
  tick. The Delay setting adds nothing at 60 ms ping or more.
  - Never pace hops by the clock. Two packets sent 50 ms apart were handled in the same server tick 16% of the time, 75 ms 9%,
    100 ms 6.7%, 150 ms 2.6%, at every send phase. A break costs about 4.7 s, so sending ahead pays only under about 1% a hop.
    The Zero Ping Etherwarp chaining (`AutoIceFill.chainsHops`) carries this risk.
  - The stand at the start is Hypixel turning the room on, 0 to 15 server ticks after he arrives (about 6.6 on average). A hop
    before that leaves the first tile unfilled. About 40 ms of the stand is ours.
  - The first tiles of sections 2 and 3 DO turn to packed ice, in every complete fill; comments saying they never do are wrong.
  - A broken section grows back after about 60 ticks. `SimIceFillPuzzle` uses 40 and turns the room on at once.
- Tic Tac Toe walkout (killer560, 2026-11-20: "you dont need ttt walkout since you can etherwarp inside of the ttt room"): the Walk Out When Done setting is gone for good; never bring a walkout back. 93-solve-tictactoe-resume failed once at 18 ticks (bound 5) in a loaded run and passed alone on this branch jar (remerge3a-1120): a load flake, so the bound stays.

- Puzzle autos under Auto Clear (acpuzzles-1121, measured 11-21 on 26.3 cheat). Ice Fill: a hop whose server position
  packet arrives after the 3-tick teleport waiver ran out sets the gate's 1-tick settle and denies the next hop, so a
  late landing cost about 3 ticks; the landing wait now renews `ActionGate.expectSelfTeleport(PUZZLE_WORLD, 2)` each
  tick. With 150 ms server stalls on every hop the case 1121-sim-acpuzzles-icefill solves in 462 ticks on origin and
  384 on this change (bound 420); with no stalls the sim lands a hop in 1 tick and both are the same, so the gain is
  only under real latency. Teleport Maze: an etherwarp onto the pad never landed in the sim (no landing 11 ticks after
  the use, then a timed-out reposition, then the walk anyway), about 50 ticks per hop, so that try was reverted and the
  walk stays at 186 ticks; mazes differ per run, so tick counts between two runs of that case are noisy. Ice Path
  (229-251 ticks in 93-solve-icepath*): the ticks are the silverfish slide (8 blocks about 12 ticks, 16 blocks about 27,
  one 16-block slide 61) plus about 4 per stop (2-tick etherwarp landing, the solver's rest check, one swap tick) and
  about 7 at the start; the shot goes the tick the solver reports rest, so no timer is left to remove. Beams and Lower
  Blaze are slide or latency paced the same way; no removable timer was found.
- Teleport Maze and Ice Fill ticks from his real run (acpuzzles2-1121, untested-latest-1121.log 11:07 and 11:09). The
  maze etherwarp did not land because the sim refuses every ability but Superboom in the maze (`SimAbilities.trapLocked`,
  his rule of 2026-10-01, Hypixel's "You cannot use abilities in this room!"), so walking is the only legal move. His 186
  ticks: 34 walking 14 blocks to the start pad, six hops of 13-19 ticks (5-7 blocks each; the next pad is picked the tick
  a teleport lands, no fixed wait; the count is exploring random pad links), 47 finishing (chest click about 10, end pad,
  walk out). The walk held forward only, at walking pace (his toggleSprint is off), so every maze leg now holds sprint
  with forward (`AutoTeleportMaze.forward`, discrete keys, as Auto Boulder): about 30% off the ~140 walking ticks. Testkit
  1121-sim-acpuzzles-teleportmaze fails unless most walking ticks sprint. Ice Fill's 239 ticks were 75 AOTV hops (223
  ticks: 26 at 2 ticks, 39 at 3, 9 at 5-7) plus about 13 claiming the two chests; it hands back the tick it is done. The
  "9 s walk with no use" was the landing-wait lines read as walking: no leg walked. A hop goes only after the last landed
  (icefillbugs-1118), so it is bound by the round trip (about 2.5 ticks a hop at his ping); the ~30 ticks of the ten
  "held back by the action gate" hops are the late-landing denials acpuzzles-1121's waiver renewal removes. The Quiz
  waited behind Ice Fill because Auto Clear's route finished Ice Fill first: that is the Auto Clear core, not a puzzle auto.
- Ice Fill's hand-offs under the Autopilot (reledger-fixes-d-1128, his 11-27 11:18 PM run, 229 ticks in Ice Fill). 204
  of them are the hop-to-landing round trips (hops are sent only after the last landing; chaining them is his decision,
  branch icefill-chain-1127pm). The rest that was ours: hop 0 waited 6 ticks behind `ActionGate`'s teleport settle, because
  the map trip that brought him to the start is a position jump (hop 0, and only hop 0, now names itself with
  `ActionGate.expectSelfTeleport(PUZZLE_WORLD, 1)`, as every later hop's own landing already was); the reward chest step
  started the tick after "done" (now the same tick); and Auto Secret did not add "Ice Fill" to `puzzlesDone`, so the
  Autopilot picked the puzzle again and stood 3 ticks in PUZZLE_WAIT until the map showed its check. Still server time:
  4-5 ticks per reward chest for the window answer. Testkit 1128-sim-icefill-handoff reads the ticks off the log lines.
- Testkit 1118-same-icefill-move sent 0 hops whenever it ran right after the other same-tick Ice Fill cases (on the
  pre-waiver origin jar too, acpuzzles2-1121): each lap's tp starts ActionGate's 6-tick teleport settle and the case's hook
  retries only from the tile's middle, which the held walk leaves in one tick. A test that drives a feature from an exact
  spot while keys are held waits out the settle (and the item's slot update) before pressing them (tk 44741fb91).
- Auto Melody's Harp timing (harpmiss-1121): a note shows quartz in the click row for one step (250 ms in the testkit), so every tick before the click counts. Waiting a settle tick after EVERY step (to dodge a step whose click row arrives a tick after its rows) put the shipped jar's latest click 193-241 ms into the step and missed notes under load. What is in the click row is `HarpBoard`'s to say since harp-not-100-1222 (below), and nothing waits. HxHarp click events carry "ms" into their step to see the margin.
- Auto Melody's Harp early clicks (harpmiss-1122): timing an early click by client ticks (a settle tick + 45 ms, TICK_LAG_MS
  100) made its landing swing with the client's tick phase, from before the note's step (wrong) to its very end (late), and
  a 150 ms trip stayed at 0 rows. An early click is now due at the netty arrival of the step's first changed slot packet
  + k*step - lead + 50 ms, sent on the first frame after that (tick ends alone put clicks ~40 ms late in 50 ms quanta),
  and the row count keeps every wait under 180 ms (k = ceil((lead - 140) / step)), so a 320 ms trip clicks the moment its
  board arrives instead of waiting near a whole step and running past the next board (origin: 14/17 with 3 wrong).
  Auto Detect Lag's step is the mean of the last 8 gaps without stalls: the fake server shows steps 100 or 150 ms late by
  tick phase, and a median of 5 swung 47 ms between them. `handleContainerSetSlot`'s HEAD runs TWICE per packet (netty thread, which re-queues and
  throws, then the render thread; measured 845/845), so a HEAD hook must tell the threads apart (`isSameThread`) and
  match the two calls by packet identity, never count calls (rounds 3-4 counted every step twice).
- Auto Melody's Harp misses (autoharp-misses-1124, his 11-24 1:48 AM Pachelbel, 96%, logger packet log). Problem: the lead
  was the pong median, which read 150-201 ms while his clicks were answered in 70-190 ms (median 115), so notes 42-43 went a
  row early and were handled a server tick before their note reached the click row (their plings came back before the client
  even saw the quartz). How Hypixel's harp works (from the per-tick transaction pings, one per server tick): a step every 5
  server ticks, every quartz in the click row exactly 5 ticks, EVERY click answered with a pling in the tick that handled it
  (hit or not), and a note counts when its click is handled inside its 5 ticks; that model gives 5-6 lost notes = 96%. His
  other misses were single clicks whose own trip spiked to 286-430 ms (the board's timing never moved: the spikes were on the
  click's way) and one board that came 221 ms late. Fix: lead = min(pong, shortest click-to-pling trip of the last 8 clicks)
  + offset. Do NOT make a longer answer raise the lead (fix 1-4 did: max of the last two, the age of an unanswered click):
  his spikes were single clicks, so the next clicks went early, and a server freeze (1121-autoharp-burst) delays answers too.
  Replay of his 141 notes (killer560s-mod-logs/ahm1124-policy.py): at once 134, follow the last answer 125, max of the last
  two 110, min of recent answers 136. Do not click blind on a schedule when a board is late: it saves a late board but clicks
  too early in a server freeze. Only a ping request tells the two apart (a frozen server still answers it, a stalled
  connection does not), and the ping tracker's one a second is too few to know in time. The fake harp's pingSteps take [step, rtt, downMs]
  to spike only the click's way, as Hypixel's did (testkit 1124-autoharp-spike).
- Auto Melody's Harp 97% runs (harp-not-100-1222, his 150 scored songs of 12-22, logger packet log: 132 at 100%). Problem: a
  step's slot packets do not arrive together. About 1.5 times a song the first changed slot comes alone and the rest 20-165 ms
  later; the menu then still shows the note just played, the "board held still for a tick" rule took it for a new one and
  clicked it again, and a wrong click costs as much as a missed note (4 of his 5 runs at 97%). Fix: `HarpBoard` reads the slot
  packets in order (Hypixel sends a step's slots in slot order, 10,597 of 10,599 server ticks) and takes the first packet of a
  step as the whole step: the board is the last whole one moved down a row, with its clicked marks. Replayed over those songs:
  no second click on a note, and the click goes 1 ms after the step's first packet instead of 9 (worst 16 for 127). Never
  decide from the half-updated menu. His other lost notes were connection stalls and server freezes that left the note on the
  server for under 120 ms, and one slow click; one 97% was his own right click inside the harp window (a click outside it costs
  nothing). A note that came and went before the client could look gets no click at all: it was a second miss (94% for 97%).
  Testkit 1222-autoharp-split, -rush (HxHarp `splits`, a freeze's own burst).
- Auto Melody's Harp after a song (harp-repeat-1222, harp-restart-on-miss-1222; from his 161 logged songs of 12-22). A Personal
  Harp is several invisible armor stands within 1.5 blocks; a use opens the list "Melody ♫" (9x5, songs are books in slots 10-16
  and 19-25, there 250-350 ms after the window), a left click on a song says "[Harp] Selected song: X" and opens "Harp - X" 50-200
  ms later, and the server closes a finished song and says "[Harp] You scored 97% on X!". Closing it earlier says "[Harp] Song
  cancelled! (19%)" and the song's lore stays as it was: no completion; the harp can be used again 150 ms later. A missed note is
  marked with wool under its column (slots 46-52) for one step, and a late click that still counted takes the mark back within 82
  ms (7 of 7), so a mark that stands 170 ms or into the next step is a miss: that finds all 13 scored songs with a missed note and
  none of the 137 at 100%. A wrong click leaves no mark, only the score tells. With the game out of focus the pause menu opens
  500 ms after the harp closes, so the next press closes that first. Unknown until the logger has the list's lore: the wording of
  best score and completions (`HarpRepeat`'s patterns are tolerant). Testkit HxPersonalHarp (menu.pharp), HarpRepeatCases.
- Auto Melody's Harp writes nothing in chat (harp-no-chat-1222, his ask): its start and stop go to `ModChat.log` like each
  click, an exception to "automation chat says that it started or stopped". Testkit 1222-autoharp-no-chat.
- Melody stalls (runreview-melodystall-1123, owner's real F7 log 11-23 16:47-17:10, 7 solves of 5.2-7.3 s): Hypixel shows the next row about 400 ms after the click that finished a row (rows showed ~450-500 ms after the click at 75-120 ms ping) and takes only the current row's button, so Lookahead clicks sent 50-100 ms after the live click were ignored (0 of 6 won; earlier 0 of 8). The "no click for 2.5 s: pacing dropped" line that followed was only the stall net timing out while the mod waited for the pane to come round to the new row's target (a bounce is 8 steps, about 4 s): no click was lost to it and the reset changed nothing, so solve times are bounded by the pane. Now `stallNet` skips Melody, and `melodyRowShowDelayMs` (how long after a live click the next row first showed, learned per game, logged "row N showed X ms after...") switches the lookahead off while it exceeds the ping by 250 ms (`queueMelodyLookaheadClicks`); the first board of a game, before it is learned, still gambles once. A sentinel of -1 for 'no live click row' matched row 0 on every frame (`melodyLiveClickRow + 1`): guard with >= 0. The sim has `rowDelay` (ticks, HxTerminals) for the real row delay; testkit 1123-menu-term-melody-rowdelay (a warm-up board first): origin 10 ignored clicks and 3 stall resets over 5 boards, fixed 0 and 0, 504 vs 503 ticks (the solve time does not change: the wait is the pane). On the second PC 275/276/277/292 fail in LONG case lists on origin too and pass alone (order flake); run them alone. The party lines "Melody 1/3" and "2/3" are held until the terminal closes ON PURPOSE (`OutgoingChat`: Hypixel closes a terminal when a line goes out in it, his 11-11 logs); do not send them per row.  CORRECTED by melody-edge-skip-1128 (the lesson further down): the "0 of N early clicks taken" counts in this entry were survivorship bias (only a FAILED early click leaves a "missed" line), early clicks are taken when the next row's target repeats, and the burst is back.
- Stream Safe human pace (streamsafe-terms-human-1126, logger mod sessions 11-24/25): the two tells were TIMING, not the drawn path. Every first click came 305-311 ms after the open (the hand pre-aims during the First Click Delay, so it was always ready and fired at the delay), and gaps went down to 48-64 ms (a moving hand took no reaction and pressed on entry). His own hand (5 Select boards, by=vanilla in the logger click lines) bunches just above a floor: gaps 464-773 ms, p50 533, shortest 0.87 of the median, first click 642-1827 ms. FakeCursor.paceAtMs now draws a first look at the first ready() of a non-quick aim and a floor after every non-repeat click (never under 100 ms); aimQuick (Melody) is exempt. Measure such cases on the wire (WireCapture nanos of ContainerClick) and judge the SHAPE (min/median, first-click spread), since his Reaction Time/Cursor Speed make the hand faster than his own by choice. tickHumanAutoClick also lacked the clickedThisWireTick() check the Min/Max path had.
- Melody edge rows in a row (melody-edges-missed-1126, his logger sessions 11-23..25 and the boss sim 11-25): Hypixel starts the next row only at the pane's next step (~480 ms after the click) with the pane already one column on, so a row whose target is the edge just clicked (5 of 27 real boards) waits a full bounce (~3.5 s) for ANY hand; the mod clicked every real row 1-8 ms after its pane arrived, and lookahead clicks before a row starts were taken 0 of 16. The boss sim (bosssim/BossTerminals) starts the next row at once, never repeats a target and FREEZES the pane 2 steps on any click off the active row or target, so every Edges lookahead click there cost ~1 s; worse, `fireDueMelodyLookaheadClicks` ran BEFORE the frame's board scan and judged a row that had just changed by the old row's target (sim log: clicks +1..+3 ms after a row showed with pane 0, target 4). Now a lookahead row fires only after the scan, only on the row shown active and on target. The testkit sim has `rowAtStep` (Hypixel's row start) and `onTargetLags` (ticks from the pane arriving to the click, per row); cases 1126-menu-term-melody-edges-p*, 1126-same-melody-edges(-ss). Lanes 1126-0122 and 1126-0314 then failed 275-277 (26.3 and 26.2, loaded PC only). It was NOT a client stall (the first guess, a 200 ms lookahead window, failed the next lane): all six wrong clicks carry the sim's prevStepGapMs -1, i.e. they landed right after the board's FIRST pane step. The opening position has stood since the SERVER opened the board, but the mod dated it from its own first scan, which runs only after the board settles and the First Click Delay (150 ms) passes ("pane there 29 ms of a 301 ms step" when it had stood ~250 ms); 275-277 open with the pane on the target, so the live click, the burst and the next row all rode a stay that was nearly over, and load (slower settling) tipped the third click past the step. Fix (melody-edges-missed-1126c): the first position is dated from the open packet's arrival (netty-thread HEAD of handleOpenScreen) and starts the stay clock (melodyLastStepAtMs), which runs on across row changes as after a seen step; before, each new row before the first step was timed from its own first scan ("pane there 2 ms"), so melodyTooLate now sees the real age. 275-277 now burst from target 5 (after seen steps) and 1126-menu-term-melody-opening covers a board that opens on its target.  CORRECTED by melody-edge-skip-1128 (the lesson further down): the "0 of N early clicks taken" counts in this entry were survivorship bias (only a FAILED early click leaves a "missed" line), early clicks are taken when the next row's target repeats, and the burst is back.

- Simon Says false "Device broke." (ssbroke-1123, owner's F7 runs 11-23, 2 of 6): the break check arms on any lit lantern, including the ones a TEAMMATE's play lights while this player stands at the device clicking nothing; when the teammate finishes, the grid goes blank and 30 ticks later the mod "broke" (log: round 1, 0 of 0 steps clicked, 5 s after "completed a device!"). The completed line now sets `doneByOthers` (only when this player made no click this attempt) which disarms the check until the grid has gone blank; a real break (blank grid, no completed line) is still announced. Testkit 1123-boss-ss-teammate-done-no-broke and 1123-boss-ss-real-break-announced.

- Auto Dialogue (autodialogue-1122/1123): real Hypixel lines (logger chatclick, 11-23): the Trapper's question is `Accept the trapper's task to hunt the animal?\nClick an option: [YES] - [NO]` with `run_command /chatprompt <uuid> YES|NO` on each option, nested under plain siblings and NOT prefixed "Select an option:"; Vincent's `[GIVE ITEM]` is a `custom` click (`skyblock:dialogue_response`, payload npcId/responseKey), not a run_command. So match the command shape (allow rule), never "any first click event".
- Melody test misses with no mod log line (melody-edges-missed-1126d, lane-style runs mel1126c c263c p137 and c262c p0): a pass over the target that the mod neither clicked nor let go was a starved test JVM, not a silent return. The client sent no movement packet for 9 s (testkit `[digflush]` prints one per movement packet, at least one a second) while the server ticked on, and on 26.2 a click logged at 32 ms of a stay reached the server after the step inside a 1 s client stall. Before hunting a mod exit, check the `[digflush]` rhythm and the board's longest client tick gap; the mod now logs every hold of a live match (`[Melody] row N on target at column C not clicked: <why>`), and the 1126 edges case plays a board with a problem and a measured stall (client tick gap >= 200 ms, server step gap >= 700 ms) once more.

- Reward chest step waited on its own window (rewardchest-screen-stall-1126, sim floor B of 1126-sim-acquiz-before-icefill, 6 min stall after Ice Fill): with Auto Close Chest OFF the chest window the step opened itself stays up, and `RewardChest.tick` read it as "a screen is open - waiting" for good (Ice Fill claims 2 chests, so the first window stopped the second). A step must never wait on a window it opened: it sets `ownWindow` when its click's window shows, and the next tick closes it with `ChestWindows.closeOwn` (the Escape path, a chest menu only) and carries on; after the last chest it finishes only after that close. A screen the player opened is still waited on. Auto Boulder and Auto Tic Tac Toe (the chest Secret Aura opens for them) close theirs the same way. The testkit sim harness closes every container each tick "as a player would", which hid this: `SolveExtra.keepsWindows()` turns that off (93-solve-icefill-chest-noclose); Grim same-tick cases are 1126-same-rewardchest-close-* (hx).

- Puzzle reposition warps from a fresh sneak (playtest-1127am-beamseye, 11-27): Hypixel casts a use sent the tick after the sneak from the standing eye, so AutoReposition's USE aims for both eyes while `ZeroPingEtherwarp.sneakFresh(2)` (or waits one tick). A test that starts AutoReposition from `runOnClient` runs it BETWEEN ticks: the use then goes in the sneak's own tick before the sneak's input packet, `sneakFresh` reads false and the fix never acts (62-argrim-1127-beamseye failed the same on origin and branch). Start it at START_CLIENT_TICK, where the autos do; the sim's FreshSneakEye needs `ticks = 2` for the tick-after case.
- **Blaze: the bars on the middle pole do not stop an arrow, whatever the client's shape says.** Hypixel sends the lone bars
  as full crosses (all four sides true), so the check of a volley's arrows ended a side arrow on the pole; the server let it
  by 0.28 from the post and it killed the last blaze out of turn. `AutoPuzzleUtil.surelyStops` leaves bars and the pole's
  chest out when it asks what an arrow can still reach; reaching the target still needs a line clear of the full shape. The
  room captures hold the bars as thin posts, so the sim never showed it (testkit 1231-sim-blazepole).
- **Blaze: a list that is still arriving is not the kill order.** After a teleport into Lower Blaze Hypixel sent the room's
  blazes over several ticks (killer560's run, 2026-11-27 11:19 PM): the solver listed 6, Auto Blaze shot "1 of 6", a scan
  later the list was 10 and that blaze was 5th: PUZZLE FAIL. The stands were also sent again a tick after the shot, which
  read as "the volley at the last blaze killed it". `BlazeSolverFeature.isListSettled()`: ten listed, or no listed stand
  younger than 10 ticks (`Entity.tickCount`, plus server lag); it scans every tick while unsettled, so a fresh room costs
  0 ticks and a room entered again mid-solve by teleport at most 10. "Our kill" ends the room only when the list went from
  one to none. Testkit 93-solve-lowerblaze-latelist (`SimBlazePuzzle.stageLabelsForTest`).
- **A failed puzzle is not a done puzzle.** `AutoPuzzleActivity.failedByHim(room)` is set by Hypixel's fail line naming
  him (or the sim's `reportFail`) and cleared by a reset or a solve; Auto Blaze hands back on it without "done", and Auto
  Secret closes the Autopilot action as failed. `autopuzzles/PuzzleRestart` (Auto Restart Failed Puzzles, Architect tab,
  off by default) then holds a draft, uses it and waits for the stack to shrink; the autos are re-armed AT THE FAIL (the
  blazes are gone then, so the guard sees the solver empty), never at the reset (the new blazes are already listed).
  Only Blaze is proven end to end (93-solve-lowerblaze-restart); another puzzle's auto runs again only if its solver
  empties and fills again after the reset. In a sim dungeon room a failed blaze chain now stays gone until a draft, as
  on Hypixel (the standalone arena still starts a new chain).
- Melody edge skip is REAL and was removed by mistake (melody-edge-skip-1128; his 11-28 1:22 PM board, three first-column targets, took 8.25 s; killer560: "you can insta do it on those first 3 you have to click all 3 rows I have done it before. if it is ever on edge then it should click all 3"). KNOWN from his 26.3 logs: Hypixel makes the next row active AT the click that finishes a row and draws its target then; the board only SHOWS the new row at the pane's next step (307-572 ms later, pane already one column on; an edge stay is ONE step, the pane does not rest twice at the turn). A click on the next row's button sent in the same stay is taken when that row's target is the same column: 11-18 15:20:48 live row 0 at column 4, early rows 1 and 2 at 69 and 113 ms into the stay, "activated a terminal" the same second, solved in 2.26 s; early last-row clicks taken 11-10 22:03:09, 11-15 19:50:40, 11-15 20:11:49, 11-18 15:27:45, 11-18 22:43:58, 11-19 20:28:47. Only three early clicks whose row truly had the same target were not taken (11-15 20:31:21, 11-18 23:21:48, 11-25 12:14:44 at 185 ms ping). ASSUMED, not known: why those three were lost (two clicks in one server tick, or the pane had stepped), and that a failed early click costs nothing (rows after one were clicked at normal bounce times at 1 s log resolution). THE MISTAKE: melodystall-1123 and melody-edges-missed-1126 counted "0 of 16 / 0 of 8 early clicks taken" from "missed" lines, but only a failed early click writes one; a taken one left no line at all. Count successes and failures from separate evidence before calling a server rule. FIX: after a proper click the burst's following rows are clicked one a tick through ActionGate (middle click, as always) while the pane is still seen on that column and the click still reaches it (Skip Mode Edges: only on the first/last column, Lookahead rows; All: every row); the log says "burst after row", each click with slot, ms into the stay, ping and EARLY, then "burst result: ... TAKEN / NOT taken" per row. The boss sim takes the burst the same way (advance at the click, draw at the step); `-Dkiller560.bosssim.melodyModel=strict` gives the old "nothing before the step, wrong click holds the pane" board. Testkit 1128-boss-melody-row-at-step, Hx option `rowBlind`. The sim cannot prove Hypixel's rule: his live run with the new log lines does.

- Quiz answers drift with Hypixel updates (quizminions-1129, 2026-11-29): the 11-18 patch added 5 minions, so 'How many unique minions are there?' offered 71/64/68 and the bundled 61 matched none; the solver sat silent and a click on 71 failed the run. The right value is 64 or 68 (71 failed); it is left out of quiz-answers.json until proven (64 = the 2024 forum answer 59 + the 5 new minions). An option set that matches no answer now reads 'No known answer', the Autopilot leaves the Quiz to the player (QuizPlan.giveUp), and when Oruo calls the clicked option correct it is stored in killer560smod-quizsolver-learned.txt (profile-excluded) and wins over the bundled table. Fairy Soul numbers checked against NotEnoughUpdates-REPO constants/fairy_souls.json on 11-29: all match.
- **The minion count is Hypixel's own item list** (quiz-learn-1223; that 11-29 round was on alpha): `/v2/resources/skyblock/items` has one
  `<NAME>_GENERATOR_1` per unique minion. Every cached copy from 10-11 to 11-29 has 61 and main's Quiz offered 61 in all 95 rounds of that
  time; since SkyBlock v0.28 it has 69, offered in the one round since (64 / 66 / 69). Main only: alpha runs other builds (on
  11-27 Oruo called 68 right there with 69 among the options), so alpha's table says `["?"]` until its own Quiz proves a number.
- **Who pressed what in the Quiz**: Oruo's line names the player, never the option. A press leaves no trace for the others: the button's block
  update goes back only to the one who pressed, and the success sounds play at each player's own spot. Only a teammate's position and look tell.
- Hypixel's three option lines are clickable in chat (`/guessanswer <id> <0..2>`), so a press can also come from chat; no feature uses it.
- **Timed puzzle clicks run on the SERVER clock** (waterboard-fail-1129, his 26.3 run 11-29 22:25, board 1 / 014): a
  1.85 s Hypixel stall between two Water Board levers paused the water while the solver's client-tick countdown ran on,
  so the last two levers went ~37 water ticks early and the board never finished. The solver now counts
  `PerTickServerClock` ticks (a `Step` in its tick wrapper). In the client gametest the integrated server runs in
  lockstep, so a server sleep stalls nothing: `PerTickServerClock.holdForTest` is the stall.
- **The sim's water runs in the server's own tick** (water-secondloss-1223-b, 2026-12-24): stepped by the client's count of
  pings it came a round trip behind that count, so with 300 ms of latency on a busy PC the water the solver read was off
  its clock by several ticks (`93-solve-waterboard-lag1222`: 2 of 12 looks at the water model missed). Anything of the sim
  that a client times by the server's ticks has to happen in those ticks.
- **A piston cell mid-move is `moving_piston`, not air**: the Water Board wool read counted it as out. It waits now.
- **Hypixel can leave a dead blaze's name tag up for 23-26 ticks** (5 of 42 kills on 2026-11-30; normally 3-6). Reading
  "stand removed" as the kill drew 2-3 shots at a dead blaze and a "trying another spot" warp each time (216 ticks, 29
  shots that day). `BlazeSolverFeature.isDead` also counts the stand's Blaze mob (about 2 blocks under it) once it is
  dying, but only a mob first seen alive (puzzle-audit-1130, sim hook `SimBlazePuzzle.lingerLabelsForTest`).
- **A warp used fewer than three ticks after a lever or button click with the same AOTV is often dropped on Hypixel**
  (water-refusedwarps-1223, his logs 11-15 to 12-23): one tick after Auto Water's lever click 69 of 118, two ticks after 23 of
  105, five or more 0 of 123; Tic Tac Toe's button the same. Each resend landed, 7 ticks later. Not the aim, sneak, distance or a
  block. The puzzle autos' `AutoReposition` keeps `util/ClickGap` (three client tick ends, as Auto Routes and Auto Clear do) and
  turns meanwhile. Testkit 93-solve-waterboard-warpgap1223, 93-solve-tictactoe-warpgap1223, 62-argrim-1223-leverwarp; the older
  one-tick model is `SimAbilities.setTestDropWarpAfterClick`.
- **Auto Water's lever click is a plain, unsneaked one.** The landing lets the sneak go and the click's own tick presses it
  again for the next warp, three ticks before its use. An unshift, the click and a reshift in one tick are two player_input
  packets (GrimAC experimental BadPacketsZ, every click). `AutoPuzzleUtil.swapTo` holds a swap behind a use, click or attack of the
  same tick (PacketOrderE), so a caller asks again next tick.
- **A check on his exact height drops a landing's own tick** (feet 59.05, and `onGround` still true from the old spot): Auto Water's
  turn onto the lever, and so its click, went a tick late after every warp. `AutoPuzzleUtil.settledFeet`.
- **Toggle Sneak**: the sneak key is a `ToggleKeyMapping`, where every `setDown(true)` flips it and `setDown(false)` does nothing.
  Press it only while it is up and let go of it with `AutoReposition.holdSneak` / `sneakUp`, or a warp that waits goes out unsneaked.
- **How to audit puzzle ticks from his logger**: acruns `ac-*.log` T lines carry room, position and action letters per
  tick; session `seg-*.log(.gz)` carry every packet with its tick. The scripts are in killer560s-mod-logs
  (`pa1130-seg.py` rooms and idle gaps, `pa1130-drop.py` warp landing rate by gap after a click, `pa1130-blazedeath.py`
  death sound vs tag removal, `pa1130-bowcd.py` bow shots that fired). A slow puzzle is only a loss when nothing else
  useful runs meanwhile (killer560 2026-11-30: Quiz's timer filled with clearing is free).
- **Hypixel blocks teleports in Teleport Maze** (killer560 2026-11-30: "you cannot tp in teleport maze"), so pads are always walked: a maze saving has to come from walking (tighter paths, sprinting, no stops between pads), never an etherwarp.
- **Teleport Maze's pads fire on the server's own clock** (400 pad hops in his recorder logs, 2026-12-23): every 250 ms counted
  from the last teleport, if his feet block is the pad's block then (y 69.x; not on the 70.0-high block behind the end pad), also
  for somebody standing still in it, never for somebody beside it. So a hop takes 10 or 15 ticks and walking faster only counts
  when it reaches an earlier check: that day 38 of 39 hops took 15, and at about 300% speed an adjacent pad comes to 10.
- **Keys go down in a landing's own tick** (Auto Teleport Maze): a teleport leaves the client's `onGround` as it was, so that tick
  still pushes off the ground, and the same key a tick later only gets the air's 0.026.
- **GrimAC refuses a step up in the first position packet after any teleport** (`Collisions.disallowStepping`, `ticksComplete == 1`),
  then sets him back and refuses the next one too, on and on while a key is held. Standing a tick with no key down does not spend it when
  the teleport left him where his last position packet had him: vanilla sends no position at rest. So until one has gone out
  (`RightClick.positionsSent`) `AutoTeleportMaze.afterServerMove` walks along the step instead of onto it. A relative teleport that keeps his speed right before a
  step flags with any keys, with no mod too: a testkit correction is `tp @s @s`, not `tp @s ~ ~ ~`.
- **A walk that turns back to its own look after a teleport kept that look from the server**: vanilla compares with the last look it
  sent, not with the teleport's answer, so the same yaw as the tick before was not sent and GrimAC moved him by the answer's (Simulation
  0.03-0.6, by the angle between the two). `RightClick.lookLostToTeleport` in `Ap3RotationSendMixin` sends it, for every automation.
- **Teleport Maze's last cell** (25 ticks on Hypixel, 10 at best): the chest is clicked the tick after the landing (the maze's own
  teleport, so `ActionGate.expectSelfTeleport` waives the settle, not the quiet landing tick), he waits right beside the end pad's
  block (`AutoTeleportMaze.steer` holds the keys whose coast ends nearest that spot) and steps in when the chest has answered. The
  pad sends him out for good, so before the answer no key may let him coast into its block.
- **Braking onto a maze pad**: the start pad has open floor on three sides, so forward held at its middle ran over it and back from
  about 400% speed on, off it at check after check until the walk timed out. `steer` rests him on it. Count the ticks a key's coast
  spends on the block, not only where it rests: one push is 0.65 to 1.4 blocks there, and a rest 0.02 beside the block (or on a
  block he had to leave) was the nearest one, for good. The pads between lie in corners, where the walls hold him on them.
- **The 6-tick teleport settle after a room entry cannot be waived for puzzle clicks** (it held Tic Tac Toe 5-7 ticks
  after an Auto Clear warp on 2026-11-30). Waiving it for PUZZLE_WORLD lost clicks sent right after a teleport:
  1015-grim-puzzle-nowait flipped 4 of 5 levers (puzzle-audit-1130b, reverted). Any saving there needs a click that
  survives the teleport, not a shorter settle.
- **The 6-tick teleport settle after a room entry is waived per click, not for PUZZLE_WORLD as a whole** (that attempt,
  puzzle-audit-1130b, was reverted after 1015-grim-puzzle-nowait flipped 4 of 5 levers). A click whose target the auto
  reads again every tick asks as `AutoPuzzleUtil.freshClick()`: Tic Tac Toe's square, Teleport Maze's finishing chest,
  Three Weirdos' talks and chest. While the settle would hold PUZZLE_WORLD it goes as QUIZ_PRESS, which keeps the one
  quiet tick after the server moved him; the turn follows, then the click. The 93-solve-*-1223-* cases check that no
  click is lost to the teleport.
- **Ice Fill Adaptive cannot go under 3 ticks a hop**: the landing comes back 2 ticks after the hop, and hopping on the
  landing tick + 1 measured 2.97 ticks a hop in the sim, the same as the packed-ice wait (puzzle-audit-1130b, reverted).
- **Boulder cannot strafe while it turns**: the auto's own side or back keys trip its user-input stop ("you pressed
  back"), and its own chest click needs line of sight, which the bars in front of the chest block (Secret Aura clicks
  through them). Both tried and reverted in puzzle-audit-1130b.
- **Tic Tac Toe's secret chest stands in one of two places, and only the room's blocks say which** (tttlever-1225, 90 recorded rooms).
  Room-relative: at (9,69,25) behind brick, where the client sees AIR until he is some 7 blocks away; or at (15,70,29) behind an oak door
  (14..16,69..73,25..26) with (9,69,25) solid stone bricks. The second one's lever is (7,69,13) beside the board: lever up, the chest only says
  "That chest is locked!"; lever down, it opens at once and the door is gone about 25 ticks later. The first layout's lever, (13,73,25), is
  behind bars and not needed. The reward chest comes at (2,70,16) with the PUZZLE SOLVED line, sealed behind the board (no air path out in the room data). All of it is in `secrets/TicTacToeSecret`.
- **A lever still reads up until the server answers** (the client never flips one itself), so whoever looks next, Secret Aura, Secret
  Triggerbot or a new feature, clicks it a second time and puts it back: 2 of 8 rounds on a busy PC, more with ping. Ask
  `RightClick.leverAnswerDue` before a lever click; it knows every click that left the client, his own too. Testkit
  1225-same-tttlever-both.
- **A solver's answer outlives its puzzle**: Three Weirdos, Ice Fill, Teleport Maze and Tic Tac Toe kept drawing after the solve, and an empty
  Tic Tac Toe board (the frames are gone when he walks in again) read as a game in play. `PuzzleOver.in(room)` gates the drawing.
- **A secret block with no chest on it is skipped** by Auto Tic Tac Toe (it clicked stone bricks 3 times, 12 ticks apart,
  in the sim on 11-30: the sim's Tic Tac Toe room had lost the secret's chest). 93-solve-tictactoe-1130-nochest. Ice Path
  calls the silverfish at rest after one still tick on the stop the solved path names next.
- **The sim's warp-drop model must record only unsneaked lever and button clicks, cleared when it is armed**: a click kept
  from an earlier case's world (higher server tick) made the gap negative and dropped every warp; an etherwarp is itself a use_item_on, so
  recording every block click dropped every warp (puzzle-audit-1130 first gate).
- **Blaze walk reposition (blazewalk-1204): a "walk" that only stands him up from his sneak misses.** The shot is judged from the standing eye (1.62), but the server still has the sneaking eye (1.27) the tick the sneak release goes out, so the arrow flew from another height and missed (sim: blaze 3 twice). `AutoBlaze.walkToShot` returns false when the standing eye already sees the blaze; a real walk has moved him at least a tick after the release, and the shot is judged again from where he stands when it ends.
- Auto Quiz pressed 7-16 ticks after he entered the room (quiz-fast-click-1129, his 11-29 run): it waited for the answer holograms (an ArmorStand named with the circled c within 20 blocks), a gate from the original port with no measured Hypixel reason; the pillar is already known from the clay origin, rotation and chat. The gate is gone: the press goes the first tick in reach (the body turn costs one tick). Question 1 entering 75 ticks after it opened was the Autopilot taking its deliberate least-late Quiz-gap route (Old Trap, 84 late) instead of standing 46 ticks (quiz-early-1126); unchanged. Testkit 1129-sim-quiz-fast-click (holograms removed, press within 2 ticks of entry; fails on origin), 1129-same-quizpress-*. Case traps (11-30): Answer Delay defaults to 250 ms (set 0 to measure the press itself); a test TELEPORT into the room starts ActionGate's 6-tick settle and reads as a late press, so the case walks in; his queued attack makes TurnFirst give a turn back and ActionGate hold the press, so a turn-first press needs two free ticks between his clicks (a dig every 2nd tick holds it for good, by design for every aura; the dig case clicks every 3rd tick).

- Water Board failed three runs in a row on the same clicks (acruns-1205, 12-05, board 2 / wool 234, no stalls or lag in the log): the clicks
  bundled then left one lever 2 ticks of room, and Auto Water Board comes 0 to 4 ticks late. Every set has the room of its step now (below).
- A warp held because no look lands on its block (`RouteExecutor.aimHoldTicks`) stood 10 s in the Pit until Route Stall (acruns-1205); Auto Secret now ends the route after 60 ticks of it. The real cause (a go-back etherwarp node whose spot the planner cannot land on) is not fixed.

- **Hypixel's Water Board runs by vanilla 1.8.9's water rules, not by today's** (water-slowdown-1223, his "our waterboard solutions ... have
  slowed down a dramatic amount"). `WaterFlowModel` is those rules: a cell runs 5 ticks after something beside it changed, an ore needs 2 more to
  be out of the way, water looks for the nearest drop four cells to each side, and the server's random ticks now and then run a flowing cell early (the
  only thing no plan can know). Checked on 64 boards of his logs, which hold every change of the water plane by server tick: 94 percent
  of 29,108 reads exact, against 64 to 69 with today's rules. With those the solver had turned down the bundled clicks of 22 of the 40 boards since
  12-14 (`7b583324c9` shows them only when the model finishes with them) and searched for 3 s with nothing to click, and on board 1 wool 124 it
  called its own right plan wrong twice. **The gates of one lever move in the order of world x, then y, then z, whichever way the room is
  turned**, and the water beside them runs in that order: a set can finish in three rotations and not in the fourth, so each is checked in all four.
  The sim runs the same model (`SimWaterPuzzle.runWater`) and so can never show it wrong; only recordings of Hypixel can (testkit
  1223-logic-water-boards, whose `water-1223-boards.txt` also has Hypixel's four mazes; each maze carries its own marker, the face of a gate that is in).
- A read shows the water, not which cells still have to run, and two flows that meet go by who runs first. `WaterPlane.take` keeps each cell's next
  run by going through the cells that were due in the server's own order: water due later in the same tick is not told again, and what a cell did
  counts from the tick it was due, not from the one it was seen in. Before that a third of the boards restored from a read ran another way within 40
  ticks. A model check in game that is off now and then comes from there or from a client that stood still, not from the water rules; the exact
  check is in 1223-logic-water-boards ("boards restored from a read").
- **Every Water Board has bundled clicks at every Timing Precision step** (`t8` to `t0` in water-solutions.json; a step no faster than the wider one
  is not in the file). Worked out offline on the four mazes with the solver's own classes: each set finishes in all four rotations with each of its
  timed clicks, all of them or every other one off by up to the step, and with nearly all random mixes. The scan runs the model once (well under
  a millisecond) and shows them at once when the board finishes with them, with one more click first for each lever that stands the other way than the
  maze starts. Only a board they do not finish (water still in it, a maze no one has seen) is solved live: the first plan shows after
  0.4 s, and a second search of 2.5 s runs while he sets the levers of that one, its plan taken only when it is 10 ticks faster. Room for late clicks costs
  time: the sets take 229 ticks on average at 8 ticks (levers before the water counted), 220 at 4, 207 at 0. Water is not monotone: a plan that works
  8 ticks off can fail at 5, so a set has to finish at every smaller shift as well. And a board that finishes with a click a few ticks late can finish
  50 to 100 ticks later than planned: Auto Water's timed clicks land 0 to 4 ticks late, so a set is chosen by its mean time with clicks that late, not by
  its time with every click on the tick.
- **Water that is at an outlet for only 5 ticks moves no door** (waterboard-fastest-1227, 12-28): when the cell above an outlet dries in the
  tick the water gets there, Hypixel leaves that color alone; every recorded visit of 9.8 ticks or more moved it, 6 to 9 were never seen, so no
  bundled set may need one under 10. A quarter of the `t0` to `t4` sets did, and Timing Precision 1 lost board 0 wool 014 with every click on time.
- **Auto Water Board's clicks are not within a tick on Hypixel**: over 73 boards the gates moved 6 early to 7 late. A set is chosen by its time
  INCLUDING lost boards (300 ticks or more each) under those recorded errors, never by its time when it works. The `auto` table (made for its
  warps) is searched that way; without Etherwarp Reposition it plays `t5`.
- **A warp used two ticks after the sneak can be cast from the standing eye** and land blocks past its spot: AutoReposition takes any landing
  as the end of that warp and goes on from there.
- Water Board never resets (water-good-recovery-1214, his rule: "you can never reset a board every time you just resolve"). One
  planner (`WaterReplanner.plan`) makes every re-solve from the live board: doors shut now, gates as
  they stand, water where it is. It looks first for plans whose timed clicks may each be 4+ ticks off (tiers 8/6/4/2) and
  gives a tighter whole plan before none. The answer is always a whole plan or `NONE`, which is searched again at once and
  longer: there is no wait-for-the-water state, no single step and no untimed mode. That mode (three missed times on one
  board) was why he got one click per settle: every later search on running water returned at once ("search 0 clicks, done
  in -1 ticks"). What finds a plan in 0.4 s from any water: `clicksLeft`, a table of what each lever does to the doors once
  the water has settled, from every setting of the levers (896 runs of the model, 5 to 17 ms), gives the clicks left from
  every state, and partial plans go by that instead of by doors still shut. Also needed: the lever-setting prefixes whenever the water lever is
  shut, also while it still drains; no pruning by a plan a person cannot click (one tick-perfect find pruned every other plan); the
  first click centered no earlier than the lead; a stale check that stops a search when a click starts the next one (one
  planner thread); and no later click times tried once the water is at rest. When the clicks were all made and no door moved,
  the same board gives the same plan again: `fresh` shuts the water and lets it in anew. A gate moves when the server has the
  click, which on a slow connection or a server that lags is long after it: a gate that moves throws away a plan searched from before it moved.
  Never add a click-back path.
  His Replan Reaction Time is part of the lead (search time + 1 tick + the setting), so the planner runs the water that far
  on before its first click; a search that ends too late for it is thrown away and run again 5 ticks further on. Auto Water
  Board keeps 15 ticks whatever the slider says (`PuzzleHooks.autoWater`).
  Timing Precision (water-precision-slider-1222) is the ticks T a timed click may be off, 8 to 0. Under 8 the
  walk between levers is counted quicker too, and `polish` anneals the beam's plan, because a beam cannot trade the time of
  one click against the ones after it. `centered` moves the first timed click to as little as 1 tick after the one before it
  at 8; under 8 it leaves that walk its time as well.
  The way of a click to the server and back counts at these steps: `gateLag`,
  measured from a click to its gate moving, is taken off every shown time of a plan for running water. A click on time here
  can still reach the server too late, and nothing showed it until the water had settled,
  5 to 10 s on: `lost` looks every 5 ticks, at every step, whether the clicks left finish the board from the live read, and five looks in a
  row that say no have it solved again while the water runs. One look is not enough: a read can be a tick old, and an outlet
  that just got wet has a door still to move (`steady`); 7 of 2,974 single looks at boards he finished say no, never five in a row. With the
  same doors shut as the last time they look again once he has made one of the new clicks (water-secondloss-1223). Doors that
  do not follow the water would have the board solved again without end, so the water has to settle first once it has come to
  an outlet with no door moving (`outletWetAt`), and after three such plans in a row. The sim capture `rooms/Water_Board.json` decodes in y,x,z
  order and is mirrored in x (rel x = 30 - x); it is board 0. The sim calls the board solved the moment all doors are open, so a case must also read
  the doors 10 s later.
- Auto SS Timer Target has a floor (autoss-overshoot-1215): the completion line's split time counts from Goldor's line, and in the sim's S1 fight with a 3-click skip and Rotate the device itself takes about 8.0 s of that (first start click 0.68 s after the line, burst plus first show 1.85 s, shows 2.1 and 2.5 s, completion 6 ticks after the last press), so 8.1 s came out 9.46-9.49 s with every click already scheduled at the 50 ms minimum. A target under the floor is not a miss: the done message says it was out of reach. Rotate hops cost 245-354 ms because the next turn began only after the last click's server confirmation; when the plan has no time to spare the turn now starts at the click (`rotatePreAim`: camera only, the fire still waits for `tickRotateClick`). Testkit 1215-sim-ss-target-fight.
- Auto Ice Fill hops ahead of its landings only by a setting (icefill-chain-1127pm, killer560 2026-11-27: "ice fill depends on the setting"): `AutoIceFill.chainsHops` is true only with Zero Ping Etherwarp on and its Works For Auto Puzzles switch on. A hop was always aimed from its own path point, so chaining is just not waiting for the landing: Ice Fill Delay still spaces the hops, a section's first tile and Adaptive still wait for the server, at most four hops are out, and none goes ahead while `ServerLag` reports a stall. The risk stays the one icefillbugs-1118 fixed: two uses handled in one server tick are a two-tile move and Hypixel breaks the section, which is why the default (switch off) still waits for every landing. Testkit 93-solve-icefill-1127-chain / -chain-off.
- Auto Ice Path hits the silverfish instead of shooting it (puzzlespeed-icepath-1223), read off 137 slides that a hit started in recordings
  from main and alpha. Any item works but a bow: a hit with one in hand moves nothing. It slides along the board axis nearest the look of the last movement packet before the attack (up to 36
  degrees off still counted), wherever he stands, so the turn has to go out a tick before the hit. The next hit on it counts after the mob's
  immunity, `round(10 / (1 + AS/100))` ticks and one more (`AttackCooldown.sameMobTicks`); a hit sooner does nothing and does not start the
  immunity over; a hit while it slides answers "You cannot hit the silverfish while it's moving!". The reward chest stands at room-relative 15, 67, 28 from the
  tick the silverfish is gone, so the body is on that place before (`RewardChest.aimAhead`). `DefendMelee` leaves this silverfish alone: its
  hits used to shove it off the path. Shots straight down at it make no arrow the client ever sees, so they must not feed
  `AttackCooldown.shotFired`.
- Ice Path's next hit goes the tick the silverfish reaches its stop on the server (icepath-sword-1225). It slides 0.4 blocks a tick, but Hypixel
  sends its place only every third tick, so the stop is counted from its last heard place (`IcePathSolverFeature.restsAt`), and in that tick
  the client still draws it 1.2 blocks short, 0.4 less each tick after. GrimAC judges a hit by where the client draws the mob, so he must stand
  where both places lie along the next slide: a spot behind the stop (the ice, the top of a wall), found with `AutoIcePath.spotBy` during the
  slide. In 11 rooms recorded with the bow it stood 13 to 34 ticks waiting for the bow (15 ticks a shot at 10 Attack Speed, 10 between hits),
  and a shot's slide shows 5.6 ticks after the click, a hit's 3. Not known: whether an arrow counts inside the immunity of a hit.
- A landing still sneaking cost a second tick before a single click (quiz-onetick-1227, his 12-27 run): the sneak hold returned before the body turned, so the turn had a tick of its own. Turn onto the block while the sneak goes up; both are heard in the same movement packet. After an AOTV click the first warp still waits 3 ticks (util/ClickGap).
- **Water Board's wool set is not in the world before he enters.** On 81 Hypixel visits every door was open at entry; the three doors shut
  0 to 0.6 s later (even spread, the server looks every 10 ticks), unrelated to the layout, which is in the chunk from its first load. The top wool
  (15, 57, z) of all three comes in ONE update, the pistons settle about 3 ticks after it, and a door that opens loses that top wool first. So exactly three top wools are the
  whole set: `WaterSolverFeature.scan` reads them at once (3.5 ticks sooner on average). Nobody has clicked a lever before the doors stood, so whether
  Hypixel takes one is unknown and Auto Water Board waits (`doorsMoving`). Testkit 93-solve-waterboard-woolwarp1227 and -woolhold1227.
- A crouched landing: talk and chest go crouched (no release, no swap). The crouch is re-held each tick but never under an open screen: a held sneak under a menu flags MultiActionsC on his window click.
- Leaving the Quiz on the press (quiz-onetick2-1227): a "likely" answer to a question that is not a count counts as known. His logs: 30 likely presses, 0 wrong (15 counts, 15 others); alpha's table has only ever differed in counts; a wrong press fails the puzzle whether he waits or not. Counts and real guesses still wait for Oruo. Going back early for question 3 costs nothing: the press is on the opening tick.
