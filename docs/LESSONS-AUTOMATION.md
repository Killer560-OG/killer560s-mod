# Automation runtime lessons

Split out of [LESSONS.md](LESSONS.md). Same rules: problem, then fix; verified only. This file holds what every auto
shares (GrimAC, right clicks on Hypixel's 1.8 server, ticks and clocks, threads, chests) plus Auto Clear kill speed,
Key rooms, and Blink, Inventory Walk, Zero Ping Etherwarp and Zero Ping Chain (their GrimAC limits). The rest is split by feature:

- [LESSONS-ROUTES.md](LESSONS-ROUTES.md): Auto Routes - chain timing, the Interact Delay, node aims (recorded look, crypt,
  boom, breaker), refused and eaten warps, the click gap, awaits (start lookback, carry, levers, the Redstone Key, key
  spots, bats, Kill Mimic).
- [LESSONS-AUTOCLEAR.md](LESSONS-AUTOCLEAR.md): the Interactive Map's floor graph, planner thread and trips (corrections,
  "already there", arrival settle, `sendNow`, one item use per tick), Auto Secret (room order, last-node wait) and Auto
  Clear (chest rule, bats).
- [LESSONS-AUTOMATION-PUZZLES.md](LESSONS-AUTOMATION-PUZZLES.md): the puzzle autos - FreeCam, TurnFirst, the heard look,
  `AutoPuzzleActivity.ended()`, reward chests, Blaze's VolleyWatch, Tic Tac Toe, Boulder, Three Weirdos, Quiz.

## GrimAC and packet order

- **Auto Routes on GrimAC (2026-10-05, testkit 62-argrim).** Obvious mode sent each use with a rotation the client never
  reported (BadPacketsJ on every etherwarp) - the bug Auto Puzzles fixed on 2026-09-27, and `ClearExecutor.doInteract`
  (every Interactive Map warp and Go To) had it too until 09e2c304 (62-argrim-imwarp/-goto). Digs must carry the face the
  eye sees (an always-UP face is PositionBreakA), an ABORT says DOWN as vanilla does (any other face is PositionBreakB on
  every later dig), and no input packet may say sneak while a container is open (MultiActionsD on its close). Both
  executors turn the body with the camera held through `util/BodyAim`, one instance each. Multi Break's six STARTs on one
  tick, aimed at the first, drew nothing from GrimAC with experimental checks OFF - and MultiBreak + RotationBreak with
  them on (next entry); Multi Break is gone.
- **GrimAC 2.3.74's experimental checks (gridexp-1102, 62-argrim/63-ap3 with `experimental-checks: true`).** Each flag and
  its packet pattern, from Grim's source at tag v2.3.74:
  MultiBreak: a second START_DESTROY_BLOCK on another block or face before the server's next tick packet - Multi Break's
  burst, and a breaker node's six. Fix: one dig a tick everywhere (Breaker Aura, breaker node, linger, re-dig); Multi Break
  came back the same day as "back to back, one a tick" (multibreak-1102, next entry).
  RotationBreak: a dig is traced along the NEXT movement packet's look only if that arrives within 15 ms
  (`handleQueuedBreaks`), else along the look before; after one miss every later dig is judged on arrival by the look
  before ("pre-flying"). Digs sent at START with the body turned in the same tick missed whenever the tick was slow. Fix:
  a dig (breaker, boom tap) goes at once when the look the server already heard strikes the block's cube from where it
  has him (`util/DigAim`); otherwise the body turns and the dig is queued for the head of that tick's `sendPosition`
  (`util/BeforeMove`), right ahead of the movement packet carrying the look - vanilla's own order (dig in handleKeybinds,
  then sendPosition). After each dig the next block's turn rides the same movement packet (Grim also tries the previous
  look), so a run of digs goes one a tick from the firing tick. Turning a tick AHEAD instead (first try) was clean too but
  cost the node its firing tick (96-ar-play's "DUNGEON_BREAKER acted 0 tick").
  PacketOrderE: a `set_carried_item` after a use / block click / interact / attack / release / player command inside one
  server tick (reset by a movement packet, or by `client_tick_end` when no movement packet went that tick; a teleport's
  echo is not a tick packet). Vanilla reads hotbar keys before use keys, so it never sends that order. Cases: Kill Mimic's
  Hyperion use then the slot handed back in the same tick; his lever click (outside the tick) then the breaker node's swap.
  Fix: `HotbarSelect.swapWouldFlag()` (fed by the send tap); the route holds a tick, Kill Mimic waits a tick before its
  swap and hands the slot back the next tick (state RESTORE). Not under a Blink charge (Blink replays the wire).
  DuplicateRotPlace: a `use_item_on` whose preceding yaw turn is over 2 degrees and equal to 0.0001 to the turn before the
  previous block click - automation snapping to 45-degree node yaws did it twice in a row. Fix: `util/PlaceRotationGuard`
  moves the yaw 0.01 for the one send when a turn would repeat (sendPosition head), never in a tick whose movement packet
  must report a `use_item`'s look (moving it there is BadPacketsJ - 11 flags in 62-argrim-1020-acbat on the first try).
  That left HIS right click unguarded (grimsame-1105): in the tick a feature turned, his own `use_item` went out first
  with the turned look, so sendPosition could not move it and the repeated turn reached the next block click
  (1105-same-lights-use, experimental, x2). `PlaceRotationGuard.beforeUse` (head of `MultiPlayerGameMode.useItem`) now
  moves the yaw before the use carries it and keeps it through that tick's sendPosition.
  GrimAC also DROPS a block click it never judges (leverfreeze-tp-1117, 1116-leverfreeze-tp on experimental Grim, 4 of 10):
  a `use_item_on` that reaches the server while a teleport is unanswered (`shouldBlockMovement`) or that a place check
  cancels is never queued, so DuplicateRotPlace keeps the turn of the click before it. Wire: flicks after 180.01, 180.00
  (sent just before a teleport accept, dropped), then a turn the guard steered off 180.00 onto 180.01 = flag x=0.0 y=13.94.
  The guard now keeps the turns of the last clicks and misses all of them back to one surely judged (4 back, older than
  1 s, met no accept), and on 26.3 counts a teleport accept's look as a turn heard (GrimAC runs it through handleFlying).
  Read a server's `[testkit-gap] place ->` lines first: a click with no such line was dropped.
  GrimAC judges ITEM USES (`use_item`) as places too, and a place with a movement packet within 15 ms behind it
  ('lends its rotation') is judged by THAT packet's turn, not the one before. The guard records both: every
  `use_item_on` and `use_item` is a click, and the turn of the move that follows within 50 ms is kept next to it
  (`CLICK_ALT`). Before, two uses in one cycle both got the same nudge (180.03 and 180.03, x=0.0) and
  62-argrim-1127-same-decide-use flagged 5 to 11 times on origin too (decideuse-dup-1203).
  AP3's BLOCK click goes at the head of sendPosition, BEFORE the move that carries its aim, and the guard's nudge rides
  that move: this is by design and clean (ap3blockturn-1117). GrimAC lends the place the move's look (testkit-gap probe:
  "place -> movement packet: 1 ms, lends its rotation"), and every passing 1105-ap3-same-block-* run has the same wire
  order and the same nudge with 0 Grim lines on default and experimental. A RightClick line reading "server look
  -90.00/0.00" on a block-tp click only means his teleport accept had not gone before it; the server then drops the
  click (vanilla skips use_item_on while it awaits an accept). The block-tp / boom failure chain of m1105-r3 (26.2) was
  the CLIENT losing its slab and Superboom stacks while the server held them, which the test's same-stack
  `item replace` never repaired (a no-op server-side sends no slot packet); a forced 10-try drop in the same setup was
  repaired the next tick, so the loss is rare and its cause unseen. Do not reorder the click behind the move for it: the
  click would lose its tick.
- **His own action in the same server tick as a feature's (grimsame-1105, testkit `SameTick`).** Test a feature with him
  clicking, not idle: an idle-after case misses every flag below. His left click after a world aura's interact / use in
  one tick is PacketOrderI (`type=attack, rightClicking=true`) plus MultiInteractA on a second entity (1105-same-termaura-
  attack, experimental). `ActionGate` now refuses WORLD actors while the attack key has a queued click
  (`KeyMapping.clickCount` > 0 at START): his click goes this tick, the aura next. His scroll / hotbar key between ticks
  is sent by `gameMode.tick` AFTER the START actors, so a raw `startPrediction` use_item (Auto Routes, Auto Clear, ZPEW
  Aimed Warps) went out with his OLD item and the slot after it: PacketOrderE (62-argrim-1105-same-chain-swap,
  experimental). Every raw use now calls `ensureHasSentCarriedItem` first, as vanilla `useItem` does.
  That alone left the Interactive Map / Auto Clear hop (queued at one START, sent at the next) going out with HIS new
  slot (empty hand, no warp), and the path's `swapById` then put the AOTV back after that use: PacketOrderE x5
  (62-argrim-1117-same-chain-swap, experimental, ordere-1123). `ClearExecutor.doInteract` now re-checks the queued
  hop's items and selects them BEFORE the use (holding a tick while `swapWouldFlag()`), and `swapById` never swaps
  behind a use in one server tick. Auto Clear's held Hyperion hop had the same hole (its held use repeated with his stick
  and never landed, so it fell back to an etherwarp); it re-selects the Hyperion before each held use. Both send his
  pending slot first (`ClearExecutor.sendHisSlotFirst`: slot, slot, use is an order vanilla sends), so his scroll still
  reaches the server and the tick is clean on both Grim configs. A route case's tick bound must follow Auto Routes' click-gap hold (3 ticks after a
  click with the warp's own item since 82b4f8cf6, 11-19): 62-argrim-1116-ar-ordere kept a fixed 2 and failed on every jar after it. Auto Routes takes
  his left click mid-chain (held for the next await), so no hand dig of his reaches the wire then. Coverage table and open gaps:
  killer560s-mod-logs/grimsame-1105-audit.md. His swap / use during a 20/s route chain and during the boss auras is clean.
  grimgapC-1105 closed the container-click and hotbar/drop gaps with no mod change and no flag on either Grim config:
  Auto Sell and (Block Input off) Auto Terminals share server ticks with his own screen click; Auto Terminals with Block
  Input on and the Inventory Sorter swallow his clicks; Swap To Drill On Pigeon is set at END and sent by vanilla at the
  next tick's start, so his use shares that tick (slot first) while his END attack / scroll hold it a tick
  (`swapWouldFlag`); Auto Ult's START drop goes before his use, and `ActionGate` puts it a tick after his queued attack.
  Test traps: a stick's click on a treasure chest opens its lid and ends the claim; `ChatObserver` drops a repeated line
  inside 250 ms; the server never re-sends the slot after a raw DROP_ITEM, so count drops on the server; a harness END
  click can land on a terminal before its first frame, when the solver has not yet read it (Block Input then misses it;
  a real click comes after the draw).
  BadPacketsH: every START/STOP dig and use must carry the last sequence + 1; AP3's boom START went out with sequence 0
  (the constructor without one). Fix: it goes through `RouteExecutor.sendBoomTap` (vanilla's `startPrediction`).
  grimgapA-1105: AP3's USE / BLOCK / BOOM act sends its hotbar change at the head of `sendPosition`, AFTER his right click
  of that tick: PacketOrderE (+ PacketOrderN for a place), experimental. The act now waits for the next tick while
  `HotbarSelect.swapWouldFlag()` (bounded by SWAP_TIMEOUT, so a click EVERY tick fails the node: tested at 10 cps).
  Charge sent his scroll live while the tick's move was banked and the ping answers ran a second late, so a flying, his
  `set_carried_item`, then an answer reached GrimAC: Post "held item change" (GrimAC Post resets only on a valid answer,
  not on `client_tick_end`). It now waits in `preHeld` for the next move sent, like a sprint command. A tick with a use
  is never banked by design, so Charge cases click only around the shot. Testkit `SameTick.Act.USE` sends at START, BEFORE
  `gameMode.tick` sends a pending slot, which no real click does; `Act.KEYUSE` clicks the use key so `handleKeybinds` sends
  it (AP3 cases). His use / swap / teleport in AP3 nodes, Camera and Sent-Yaw aligns, Charge shots and ZPEW Aimed Warps
  are clean on both configs (1105-ap3-same-*, 1105-blink-charge-same-*, 1105-zpew-aimed-same-*). Two 26.2-only follow-ups:
  a held scroll sent after the shot's (or aimed use's) own fresh slot is a duplicate slot packet (BadPacketsA), so
  `preHeld` flushes as soon as our own sends pass (before them); and at charge off the held answers go out BEFORE the held
  scroll, or a flying + slot + answer is Post again.
- **A bare use, then his block click (argrim-planuse-exp-1125).** GrimAC 2.3.74 PacketOrderN (experimental, read from
  the v2.3.74 source): inside one server tick a `use_item` that no block placement went before sets `usingWithoutPlacing`,
  and every `use_item_on` after it flags until the tick packet. Vanilla never sends it (two clicks in one tick read the same
  pick). Auto Clear's path hop sends its `use_item` at START (often bare: the hop's look meets no block in reach), and his
  right click then goes in handleKeybinds on his crosshair, a block: `use_item(F), use_item_on, use_item, use_item_on` =
  PacketOrderN x2. `ClearExecutor.doInteract` now waits a tick while a use press that is not Auto Clear's own is queued
  (`AutoClearFeature.hisUseClicksQueued`). The old testkit row (SameTick `Act.USE`, a raw `gameMode.useItem` at START LATE,
  before the tick's pick, never a `use_item_on`) flagged on origin only by the test's own bare use; `Act.USE_CLICK`
  (pressed at END, sent at START LATE as vanilla's `startUseItem` on the tick's own pick) is his real click.
  62-argrim-1122-same-plan-use: origin and acoptimal-next-1124 flag, the fix is clean on both configs.
- **His right click after a breaker dig (newtrap-sametick-fix-1127).** GrimAC 2.3.74 PacketOrderI (experimental,
  decompiled from common-2.3.74.jar): inside one server tick a `use_item` / `use_item_on` flags `digging=true` after a
  START on a block vanilla would not break at once (`BlockBreakSpeed` damage < 1, so every Dungeon Breaker block), after
  a STOP at once and after an ABORT too; only the tick packet (movement, or `client_tick_end` with none before it) clears
  it, so a STOP or ABORT after the START only adds a reason. An attack, interact or release after ANY dig packet in the
  tick flags as well. Auto Routes' breaker dug at START_CLIENT_TICK and his right click went in handleKeybinds after
  it: 3 PacketOrderI per fall with right click held. `RouteExecutor.sendBreak` now sends every breaker START and its
  swing at the head of `sendPosition` (`BeforeMove.atMove`), behind his click and in the same server tick (no tick
  added, so the fall's lead is unchanged); his left click still makes it wait a tick (his own dig is MultiBreak). The
  boom tap (`util/BoomTap.atMove`: also AP3, Auto Clear's altar, Pocket Break Out, the wither door tap) and ObsidianDig's START and STOP go at the move head too (digorder-1205); Breaker Aura still waits a tick for his click.
  Testkit 62-argrim-1127-breakerfall-same-* / same0-* assert his use shares the dig's server tick and never follows it.
- **A teleport does not move the client's last-sent look (etherpath-click-1129).** 26.3's `handleMovePlayer` answers a
  teleport with an accept that carries the new look, but leaves `LocalPlayer.yRotLast/xRotLast` at the old values, while
  GrimAC takes the accept's look. Turning back to exactly the old float afterwards sends no rotation, so every `use_item`
  then carries a look Grim never heard, and each one is BadPacketsJ (testkit 1129-hx-beamsexit-same-use drew J x28-32 with
  no feature acting: the test aimed on the client after a yaw 90/pitch 0 teleport; the aim now goes in the teleport).
  A mouse never lands on that float, but code that restores a saved look after a teleport would hit it (open: sync the
  last-sent look on accept).
- **A warp trip gives his slot back (etherpath-click-1129).** An Auto Clear trip that swaps to the AOTV holds it only
  for its own hops: `ClearExecutor.armHandBack` (exact trips, and any trip after `swapAtFirstHop`, the green room warp)
  records his slot at the swap and `tickHandBack` selects it again once a hop has gone and the tick allows a swap
  (`swapWouldFlag`, `inTick`), and his queued click waits for its own hand (`sendFromThisTick` late). Before, an exact
  trip kept the AOTV, and his right clicks rode it (testkit 1129-hx-quizwarp-same-use: 104 AOTV uses on origin).
- **His hand during a body-turning aura (grimgapB-1105).** GrimAC judges his attack by the look of the NEXT movement
  packet, so an attack of his while Breaker Aura (BreakerAim) or a TurnFirst aura (Secret Aura...) has the body turned is
  Hitboxes on the entity under his crosshair. Both now give the body back in the tick his attack click is queued
  (`ActionGate.hisClickQueued`) and never turn in it: a turned click needs a free tick to turn and one to click, so at 10
  CPS of his own clicking the turned picks / levers wait (testkit spaces his clicks 3 ticks). His held left click digging
  another block while the aura digs is MultiBreak: `DigWindow.handDigsThisTick` predicts his START / STOP from the
  destroy delay and progress, and the aura holds that tick. The Wither bot's attack before his right click in one tick
  is PacketOrderJ: `ActionGate.hisUseGoesThisTick` (queued keyUse, or held keyUse with `rightClickDelay` <= 1) holds a
  melee attack. A test of his use must be a real key press (SameTick `USE_KEY`): a raw `gameMode.useItem` at START LATE
  is invisible to the feature and is not what his click does. Testkit 1105-same-{breaker,autoss,goldor,witherbot,thorn}-* and 62-argrim-1105-same-secretaura-*.
  A turn is computed from the yaw the server last HEARD (`yRotLast`), never the live one: TurnFirst's hand-back and the
  next turn in one tick went 90 -> 253.8 from a heard -73.8 (AimModulo360, 422-boss-ss-autosolve-norotate-behind).
  Every body turned under a held view is put on that short way at the send (`PlaceRotationGuard.shortWay`): Auto Clear,
  replanning after a server correction with his view behind it, sent -29 -> -352 (62-argrim-1127-same-decide-use). A
  feature that puts a yaw of its own in a use packet calls it for that yaw, as the use and its move must report the same.
  The Auto SS cases had done nothing since 1a4e48f60 (the Auto Simon Says master switch): every Auto Solve test must turn on
  `AutoSimonSaysEnabled`.
- **One block per server tick is GrimAC's hard limit for digs, from any source (multibreak-1102).** MultiBreak (2.3.74,
  `checks/impl/breaking/MultiBreak.java` 37-65) flags a START or STOP (not ABORT) on another block or face until a tick
  packet clears it; the tick packet is a movement packet, or `client_tick_end` only when no movement packet went that tick
  (`GrimProcessor.isTickPacket` 76-96, `CheckManagerListener` 599-609/781), so exactly one per client tick. Nothing
  faster is clean: insta-break is not treated differently (only ABORT is skipped), an extra movement packet is Timer, and a
  second dig sent AFTER the tick's movement packet (END_CLIENT_TICK, a frame) is the next window but GrimAC Post once a
  transaction answer follows it (`Post.java` 77-102). Multi Break now means every block back to back, one a tick, no
  cooldown between them (6 picks in 6 server ticks, a node's 10 blocks in 10). And the limit is mod-wide: a breaker
  linger dig plus a node that fires, or Breaker Aura beside a route, in one tick is the same flag - `util/DigWindow`
  mirrors MultiBreak from the send tap and every automated dig asks `mayDig` first and waits a tick when the window is
  taken (a dig queued at `BeforeMove` reserves it). His own hand dig after automation in the same tick is not covered.
  Testkit `harness/MultiBreakWatch` replays the check on the packets.
- **DigWindow's "two digs in one server tick" WARN was the owner's Burst, every time (la-digwindow-1126).** His 26.3 logs
  of 11-24..26 held 379 of them, all with Burst Multi Break on (his card since 11-14): 198 Breaker Aura bursts, 180 route
  breaker bursts (node and linger: `breakBurst()` follows the card), 1 his held left click in the tick the aura's burst
  dug (Burst skips `handDigsThisTick` by design); none with no burst sender. Each burst sender now calls
  `DigWindow.burst()` first: a second block on that tick counts in `burstConflicts()` and is not logged, so the WARN (and
  `conflicts()`) mean a real fault again. `ForeignBreakerProbe` labeled every START of the aura's tick "by=ours", his hand
  dig too; `ours()` now covers one START. Classifier: killer560s-mod-logs/la-digwindow-1126-classify.py. Testkit
  62-argrim-1126-digwindow(-burst); 1102-breaker-aura-burst and 1110-...-offlook assert the burst count. Breaker Aura
  beside a route is not a real pairing (the aura digs only in a boss, routes only in a room; the F7 sim override that
  wakes the aura also takes the route's room frame away).
- **A session's first turned dig flags RotationBreak on a fresh server (multibreak-1102).** The first dig a new test server
  processes takes it longer than GrimAC's 15 ms window, so a dig sent at the movement packet's head as the session's first
  draws RotationBreak post-flying and then pre-flying on every later dig (36 lines, 62-argrim-breaker run alone on 26.3);
  the same as RotationPlace's first place (testkit warmPlaces). Not the mod: warm the path with one plain dig first.
- **Breaker Aura's 200 ms re-dig dug air on a busy server (multibreak-1102).** It sent a block's START again 200 ms
  after the first if the client still showed it; with the server's block update ~700 ms late (nine test clients), the
  same snow block was dug twice more after the server had broken it - GrimAC AirLiquidBreak x2 (1102-breaker-aura-
  multibreak-off, 26.2). A re-dig now waits for the server's ack of the first dig's prediction sequence
  (`ChestWindows.acked`, from ClientboundBlockChangedAckPacket) or 1.5 s; 10/10 clean on both versions after.
  Auto Routes' breaker node had the same bug (`RouteExecutor.redigStanding`, a round-trip guess only): Burst re-dug
  four snow blocks the busy server had already broken, AirLiquidBreak x3 on DEFAULT Grim (62-argrim-1118-breakstyle-
  burst-same-swap, 2026-11-19). It now also waits for the dig's ack (`breakerSentSeq`) or 30 ticks.
- **A turned dig that rides the next movement packet's look misses GrimAC's 15 ms lend on a loaded server, and one miss
  poisons the session (rbcause-1102).** Grim lends a dig the next movement packet's look only when it PROCESSES that packet
  within 15 ms of the dig (`handleQueuedBreaks`, server currentTimeMillis); after one miss its buffer judges every later dig
  on arrival by the look before, so every turned dig flags until ten clean ones (64 lines in one 62-argrim run). Probes
  (testkit [testkit-dig] server, [digflush] client) under five parallel sessions: the client wrote the dig, its swing and
  the movement packet within 0.2-0.6 ms; sent as separate flushes the server processed them 28-168 ms apart, and even
  written as ONE flush (BeforeMove now holds the flush like Ap3SendTogetherMixin) the server processed a boom tap's START,
  ABORT and the movement packet 16, 14 and 0 ms apart - its netty thread starved between packets of one read. Not fixable
  from the client. A dig the look the server ALREADY processed strikes passes either way (Breaker Aura, ba-rotation-1102:
  0 flags in 8 loaded runs). killer560 (2026-11-02): "Spend the extra tick." Breaker nodes, boom taps, the linger, the
  re-dig, obsidian starts and Burst Multi Break now dig only on a look the server has processed: turn, dig next tick
  (none spent when the look is already on it; `RouteExecutor.aimTurns` gives up after 3 turns). BeforeMove's one-write
  batching is kept.
- **Burst Multi Break: as many digs a tick as RotationBreak allows (burstmax-1108).** GrimAC 2.3.74's RotationBreak passes a
  dig when the eye column (0.4..1.62 above the feet) stands in the block, or a ray along the heard look strikes it from ANY
  of the three eye heights it always tries (GrimPlayer 313-315, RotationBreak 77-122); default Grim has no per-tick dig
  limit at all. So `DigAim.strikesAnyEye` counts a pick ready on any of the three rays, and `BreakerAim.aimForMost` aims at
  the look that strikes the most picks left (a wall face-on is struck by three parallel rays). Before, the post-dig aim
  could pick a block already dug that tick: 20 boss-sim blocks took 22 ticks (at most 3 a tick); now 6 of 6 in one tick on
  default Grim with 0 lines, and the boss wall in 10 ticks (the 20 charges are the limit). Experimental Grim's MultiBreak
  CANCELS every dig after the first in a tick (MultiBreak.java 36-66), so a burst there only re-dug and left picks standing;
  after 2 refused extras Burst goes one a tick for 100 ticks (not for good: a pick refused for a miscounted charge looks
  the same). The whole-wall "zero tick" digs need no look at all: that is possible
  only on a server without RotationBreak. The "sticks around" report (Burst + Blink Charge): BlinkCharge.deferBlockUpdate
  holds the server's break until its ping answer goes (~1 s) while the break sound is not held; a pending pick is now drawn
  as air through the SectionCompiler hook (`MithrilStone.replace`, remeshed on add/remove, expires at 3 s and on world change).
  His OWN break no longer waits (simbreakdelay-1112, killer560 2026-11-12: "it needs to instantly break when i break the block
  or it is useless having blink held"): a block update near him for a pos he sent START/STOP_DESTROY_BLOCK for (recorded in
  BlinkCharge.onSendLocked, 16 at most, 3 s) that makes it walkable sends every held answer back to back between ticks and
  is applied at once (`BlinkCharge.catchUpForOwnBreak`), with the teleport rule for the bank (`catchUpLocked`: kept as far
  as the oldest answer covers, all 20 after a second of charging). Two batches a tick apart keep only what the second one's
  oldest answer covers (20 -> 2 for a column dug a tick apart), so a break that comes back while another dig of his is
  still on its way, or that Breaker Aura says is coming (`BlinkCharge.ownDigsComing`, set from its picked targets: the
  first update arrives before the second dig is sent), waits for it, at most 250 ms (one batch, bank kept; the gap opens
  when its last block goes anyway). A long wall dug one a tick still batches every 250 ms and keeps about 4 ticks.
  Breaker Aura also yields a tick when his right click goes out (`ActionGate.hisUseGoesThisTick`): experimental GrimAC
  PacketOrderI flags any dig and use_item in one tick, with or without Charge. Testkit 1112-blink-ownbreak-*.
  SUPERSEDED for Breaker Aura by breaker3-1110 (killer560 2026-11-10: "that burst should be the old one that was perfect"):
  Burst Multi Break is now its own row, exclusive with Legit Multi Break, and is the pre-d2da58568 burst exactly - every
  pick in reach on whatever look he has, on the first tick, charges the only limit, no aim (aimForMost, strikesAnyEye and the
  refused-extras fallback are gone), no DigWindow hold, Cooldown after each burst. Default Grim draws nothing from it;
  experimental Grim's MultiBreak (and RotationBreak on an off-look pick) flags it and cancels the extras, which re-dig on a
  later tick. Kept from later work: path ordering, keepChargesForHisPath, vanilla-instant prediction, the PENDING air draw.
  Auto Routes' breaker-node burst (`RouteExecutor.burstBreak`) is unchanged (aimed in obvious mode).
- **An Auto Routes Burst breaker node turns to the look that strikes the most blocks (breakerburst-1202).** It turned to one
  block at a time and counted only his own eye's ray: 38 nodes of a recorded run took 227 ticks from fire to last dig (await
  holds in that count). `DigAim.lookForMost` picks the look whose rays from GrimAC's three eye heights (see burstmax-1108)
  strike the most; by calculation those nodes need 50 looks in all, and 8 of the 38 (blocks round a corner) still need 2 to 4
  (a first count of 47 looks and 6 nodes had no margin and took rays that only graze an edge as hits). An etherwarp landing on the node carries the first look in its own teleport answer
  (`RouteExecutor.breakerLookInAnswer`), so there is no turn tick; a node reached on foot or after an await keeps one, since
  the tick held after a Secret Aura click must keep the click's look (RotationPlace). RotationBreak judges only an any-eye
  ray, so a dig may go that his real eye would not strike. Testkit 96-ar-1202-burst-looks, 62-argrim-1202-burstlooks*.
- **Inventory Walk's held close went out with the route's sneak down (iwcause-1102, GrimAC MultiActionsD).** With Stop To
  Click on, Inventory Walk holds a container close until a still tick, but lets a held close out AHEAD of any use (a
  use may open the next menu). A chest the route's await counted opened and was closed between two ticks, so the route
  never saw a screen (`holdsSneak`/`screenBlocks` only drop the sneak under a visible screen) and kept the etherwarp's
  sneak; the close was held, and the warp's use flushed it with the server's input still sneaking (62-argrim invwalk-play,
  v5, once in ~15 runs). Fix: while `InventoryWalkFeature.heldNow() > 0` the route installs no keys and sends no use
  (etherwarp, USE_ITEM, sceptre); the close goes on its still tick, then the sneak and the use. Testkit
  62-argrim-1102-iwclose reproduces it every time: the route held on its mana hold with the sneak down, the chest window
  hidden on arrival, the close sent at an early END phase (after the tick's sneaking input, before the route acts). Old jar
  MultiActionsD 5/5 per version, fixed 5/5 clean; a close sent at START does not reproduce it, since Inventory Walk then
  makes that tick's input its still tick.
- **His own dig while AP3 holds the camera (ap3digrot-1109).** An AP3 walk freezes his view (Ap3ViewYaw/PitchMixin) and walks
  the body at another yaw, so his crosshair picks a block the look on the wire never strikes: experimental RotationBreak
  post-flying, then pre-flying on every later dig (17 a run in 1109-boss-ee3route-same-dig). One miss is enough: Grim's
  RotationBreak sets its buffer to 1 on a post-flying miss and takes 0.1 off per striking dig, and while the buffer is above 0
  every dig is judged at ARRIVAL with only the heard look ("pre-flying"), so a probe that turned only the digs it could
  turn without bending the walk still drew 14 flags after its first unturned one. EVERY dig must strike. `util/HandDigAim`
  (HEAD of startAttack / a sending continueAttack, cheat build, only while view != body) turns the body to a look that
  strikes his block and holds the dig's flush to this tick's movement packet (`BeforeMove.holdUntilMove`). The look is a
  walk-keyed yaw first (`TurnFirst.walkKeyedLook`; AP3 re-picks its keys for a foreign turn), else the striking yaw whose
  keys bend the walk least (`leastBend`): turning to his VIEW yaw walked him off the EE3 route (second lever clicked
  mid-fall from y 120, then RotationPlace). AP3's held walk is open loop (`holdDir`), so even a small bend grows: Ap3Executor
  shadows the bend with vanilla's own physics (per tick: velocity += push change, position += velocity, velocity *= friction;
  ground push `getSpeed()` and friction 0.6*0.91, air push 0.026 sprinting / 0.02 and friction 0.91, a sprint-jump boost 0.2
  along the facing) and steers it back out on the next free ticks by turning the body up to 30 degrees with the keys
  unchanged (`steerOutDigBend`; never on a dig tick, a jump tick, a TurnFirst/body-owned turn or his use tick). A first try
  in units of a ground push ignored friction and overshot in the air (z drift 0.09 -> 0.36, the route fell). A jump tick no
  longer re-faces the walk over a dig turn. The next START gives the body back unless something wrote it. His digs while an
  aimed Boom / Use / Block held the body (`TurnFirst.bodyOwned`) were first left unturned and drew 7 flags (the wire: the
  boom's aim 20.50/49.52 missed his block); an owner now says whether it yields to his dig
  (`registerBodyOwner(owner, yieldsToHand)`): AP3 yields an aimed node (an act armed for this tick's movement packet waits a
  tick; START aims again from the body HandDigAim gives back), never an align or a tick whose act already went out. While he
  holds dig every tick a Boom cannot go out (it is a dig too, MultiBreak) and AP3 stops after SWAP_TIMEOUT, as before.
- **Breaker Aura aims without steering his walk (ba-rotation-1102).** It dug picks it never looked at: GrimAC RotationBreak
  (experimental) 87 lines in scenario 50 and 73 of 200 digs canceled. Now only a pick the HEARD look strikes is dug
  (util/DigAim; Grim also tries (lastYaw, lastPitch), so the next pick's aim can ride the same tick's movement packet), and
  the look changes only where it cannot move him: pitch freely (horizontal movement uses yaw alone; not in water, lava,
  gliding or riding), the body's yaw kept on his view's yaw every tick so his mouse still steers; yaw only while no
  movement key is down and he is not sprinting, snapped back to his view the tick a key goes down, before travel. Picks
  needing a yaw turn while he walks wait (`dungeonextras/BreakerAim`; since balate-1109 they turn in 45-degree steps with
  his keys turned to match, see the next entry). Scenario 50: 118 blocks cleared, 0 flags (old: 127
  cleared, 200 digs, 87 flags). Also: a vanilla-instant break must be predicted at once (as vanilla's startDestroyBlock and
  Grim's handleDigging do) - kept standing until the server's update, he walked into a block Grim had as air, Simulation
  x17-19 in 51 once the aura dug one a tick right in front of him.
- **Breaker Aura was late while he walked, and snapped his camera on S1 (balate-1109).** Picks off his look waited
  for him to stop (above: no yaw turn while a key is down), so on S1 a wall was reached 3-5 ticks late and a pick he
  walked past never broke; the census called those waits "gate gave the tick away" (now "aiming or waiting on a look").
  Fix: movement is his eight-way keys turned by the body yaw, so the body may turn k x 45 degrees off his view when the
  keys are turned k steps back at the end of `KeyboardInput.tick` (`mixin/BreakerAuraInputMixin`): the push is the same
  to the bit. Only combinations that keep W when his keys have it (sprint starts and stops on `hasForwardImpulse`,
  moveVector.y > 0), none on a sprint jump's take-off tick (the boost goes along the yaw), none while AP3 drives (its
  held walk gives its own allowed yaws, `TurnFirst.yawConstraint`), and never while AP3 owns the body
  (`TurnFirst.bodyOwned`). The camera snap: under AP3's own view freeze the body yaw is not the camera, and the aura held
  ViewFreeze with the BODY's yaw while AP3's mouse hook moved only AP3's view, so the camera fell onto the stale hold
  when AP3 let go. Hold the VIEW (`getViewYRot/XRot`), and AP3's mouse hook turns ViewFreeze's view too. Testkit
  1109-breaker-walkpast-* measure reach -> first dig per pick on the wire and the camera's per-tick step.
  But walk-keeping yaws alone stall on a pick his body clips (balatefix-1109, killer560 2026-11-09: "i still run into
  breaker blocks"): his AP3 run walked at yaw 72 and the picks at 54/55,*,141 sat ~7 degrees off it, so 72 and 72+-45
  missed, the aura waited, and the digs went on the contact tick (160 ticks of waiting with a manual walk). Now a pick
  that is URGENT (in his way: overlapping his body height and under 0.8 sideways ahead, or he is not moving, or it waited
  10 ticks) gets one look off his walk: a yaw within 30 degrees of the pick's center, the one nearest a whole 45-degree
  step off his walk, his keys turned those steps back (walk bent by the remainder for that one tick; 0.83 blocks drift at
  speed 0.6 with the center look, 0.12 with the nearest-step yaw). Never on a sprint-jump take-off or while AP3 drives
  with no held-walk yaws. A wait logs the pick, his feet, the view yaw and the yaws tried. Testkit
  1109-breaker-walkpast-into (speed 0.6 into two picks: 0 ticks against a block, off-walk looks > 0, drift <= 0.25).
- The sim's Dungeonbreaker refused every pick in the boss arena ("does not work in puzzle rooms", 1108-boss-breaker "only
  0 picks broke") when an earlier case's floor index named a puzzle cell nearest the arena: `SimItems.dungeonBreak` skips
  the room checks while `BossFight.running()` (balatefix-1109).
- **A vanilla client removes a block it instabreaks the moment it sends the dig, and GrimAC assumes it did**: on an instant
  START_DESTROY_BLOCK (`BlockBreakSpeed.getBlockDamage >= 1`) it sets the block to air in its own world at once
  (`CheckManagerListener.handleDigging`, 2.3.74). Breaker Aura with Zero Ping off kept standing on a picked floor block
  until the server's update came back, so any movement packet in that gap claimed ground over air: GroundSpoof + 0.0784
  Simulation when the 20-tick position reminder landed there (about half the runs), NoFall every time when turning
  (testkit 60). The block he stands on is always predicted (`BreakerAuraFeature.standsOn`); 0 flags in 84 runs.
- **An Auto Routes breaker block under his feet goes from his world with the dig** (newtrap-fall-1127, killer560
  2026-11-27: "look at the flag in new trap every time it falls"). `RouteExecutor.sendBreak` sent START_DESTROY_BLOCK with
  no client-side removal, so a dug block stayed solid until the server's update a round trip later. In New Trap #6 digs
  the slab under him and he falls 11 blocks onto a 7-high column the linger digs as each block comes into 4.5 reach:
  measured in his 11-27 log, each dig went 2 ticks / ~2.3 blocks before his feet at ~1.2 blocks a tick (eye 81.95 -> 80.81
  -> 79.62, column top at 78), under any real round trip, so he landed on blocks Hypixel had already broken and every move
  there claimed ground over the server's air: corrections at 78.00, 74.09, 71.23, three per fall in all four visits. Reach
  caps the lead (the column is 13 blocks below the node), so digging earlier cannot fix it. Testkit HxGroundWatch
  (`dungeon.groundWatch`) counts the server ticks with ground over the server's air; 62-argrim-1127-breakerfall-lag /
  -stall (150 ms; 100 + 350 ms) reproduce it on origin (2 ticks each, GrimAC silent: it judges against what the client
  acknowledged). TRIED AND NOT SHIPPED: predicting such a block air with the dig (`inFallPath`, vanilla's instant-break
  way) made GrimAC set him back under the same 150 ms (Simulation .07-6.0 x16, GroundSpoof x5, 2 teleports): Grim
  applies a non-vanilla-instant break only at the ping after the server's block update, so a client falling through it
  sooner moves through Grim's solid block. With a dig lead under the round trip, a server that checks its own world and
  GrimAC want opposite things, so the prediction was taken back out (it would only ever come back behind a default-OFF
  "flags GrimAC under lag" switch, his call). Also found and fixed: the linger dug in-reach blocks in the node's list
  order, so a column listed bottom-up dug the block he lands on LAST (69, 70, then 71 after he stood on it); it now sorts
  them nearest first (`tickBreakerLinger`), asserted by the same cases at 0/50/100/150 ms and a stall. The measured
  table (ping vs ground-over-server-air ticks vs GrimAC for origin, nearest-first, nearest-first + early air) is in
  killer560s-mod-logs/newtrap-fall-flag-1127-state.md (FALLTABLE lines in the run logs).
  BUT on Hypixel the Dungeonbreaker breaks in one hit by vanilla's rules in a dungeon (digspeed-1201, his 12-01 log: the
  server updates of his hand mine-down read `was=air`, his client had already removed each block): his New Trap fall took
  about 23 ticks, the route's visit 1 about 34 (landed at 78.00, 75.00, 72.00, a correction each). The 1127 test used a
  shovel, not instant. Two parts, both needed: `startDig` calls `gameMode.destroyBlock` inside the prediction exactly when
  `getDestroyProgress >= 1`, and such a dig goes at the head of `LocalPlayer.tick` (`BeforeMove.beforeTravel`), behind his
  own clicks and AHEAD of the tick's travel as vanilla's does. Sent at sendPosition, the tick's move had already landed on
  the block GrimAC then took out with the dig: GroundSpoof "claimed true" + Simulation .001596 + a setback, on origin too.
  Tried and taken out: turning a tick before the first block comes into reach; not needed for a 7-high column, and
  62-argrim-1201-digspeed-same-useclick drew 9 RotationPlace lines with it, 7 without, the same 7 on origin. Those 7 are
  OPEN (job heldclick-1202): his right clicks land on the wall in his held view while the route's body look is down at the
  column. With the block predicted away, two of three default runs then drew 13: after a canceled click he jumped from 75.4
  back up to 76.97 mid-fall and clicked the wall two ticks more (GrimAC's cancel acknowledges the click's sequence from its
  netty thread, read in its source, not traced), so a dig in a tick his block click went out is not predicted. Each separate left click of his on an entity takes that tick's dig (24 ticks for 13 blocks, not 19). Read FALLTABLE's grim= or cases/<case>.log for Grim lines, never a second-PC
  client.log: it holds them only when the case prints them itself. Testkit 62-argrim-1201-digspeed* (a tool component of
  speed 500).
- **Hotbar swaps go through `util/HotbarSelect.select`, never `setSelectedSlot`.** A swap sent by hand
  (`ServerboundSetCarriedItemPacket` after `setSelectedSlot`) leaves the game mode's `carriedIndex` stale, and its `tick()`
  then sends the same slot again: GrimAC BadPacketsA. Swap through `MultiPlayerGameModeInvoker.invokeEnsureHasSentCarriedItem`
  - **and only inside a tick** (grim-post-autopilot-1016): GrimAC Post flags a held-item change sent after the tick's
  `client_tick_end` (END_CLIENT_TICK, a task or packet handler between ticks, a render frame) whenever a transaction answer
  follows it before the next tick packet - so it flags in some runs only (62-argrim-1016-autosecret-key, trace
  `[client_tick_end, set_carried_item, pong]`: Auto Secret's `decide` runs at END and a precomputed first trip, `ClearExecutor.runPlanned`, swapped
  there). `HotbarSelect.select` outside a tick only sets the slot (vanilla's `gameMode.tick` sends it at the start of the
  next tick, before the movement packet, as for the scroll wheel). The testkit's `PacketTrace.sentOutsideTick()` catches
  the order without waiting for Grim's luck. Since hotbar-select-rest-1016 there is no other slot write in the mod (Breaker
  Aura, Auto i4, MaskSwapper's rod, Secret Triggerbot, Auto Debuff, `AutoPuzzleUtil.swapTo`, the pearl hopper, AP3's slot
  restores, RouteExecutor.select, ClearExecutor.swapById).
- **A swap to an item and back goes through `util/SlotLoan`** (`take`, `owed`, `giveBack`). Any change of the held slot that
  `HotbarSelect.select` did not make is his own pick, and the loan then owes him that slot, not the old one. Ten features
  compared only with the slot they had come from, so his hotbar key while their item was out was undone
  (autoi4stun-keepslot-1223). Auto Superboom, MaskSwapper, Breaker Aura, LeapManager and ClearExecutor have a check of their own.
  A feature that uses its item more than once asks `overruled` before each use too and ends there (Kill Mimic): else the next
  use goes with what he picked.
- **A click sent from a render frame is GrimAC Post, same as one from END_CLIENT_TICK**: the frame runs after the tick's
  movement packet. Goldor Triggerbot, Arrow Align's Trigger Bot and Aura, Simon Says' Trigger Bot and Rotate Mode click, and
  Auto i4's shots all clicked from `LevelRenderEvents` for millisecond timing (testkit 786-788 recorded one Post per
  click). They send at START_CLIENT_TICK now; only camera turns stay per frame. Delays are `ActionGate.delayTicks` (rounded
  UP to 50 ms). Testkit 786-788 and 831-835 require clean. Secret Triggerbot and the Auto Door Opener were already on the
  tick and still time their delay with `System.currentTimeMillis`, so on a slow client their delay is fewer ticks than
  ms/50 while the P3 trigger bots' is exactly that many ticks; the testkit judges each in its own unit (preexisting-1026).
- A use_item at START_CLIENT_TICK followed by his own attack from that tick's handleKeybinds is experimental GrimAC
  PacketOrderI (attack while rightClicking): Auto i4 flagged it on every shot of 1116-same-i4terror-mg-attack once the
  attack really reached an entity (i4terror-1116). Anything that shoots or uses at START waits a tick while
  `ActionGate.hisAttackOrSwapQueued` (vanilla itself never sends an attack or hotbar key after a use in one tick).
- **His inventory or chat key lets go of a held use in the same tick** (testkit 1225-same-autoi4shot-screen): vanilla's `setScreen` runs
  `KeyMapping.releaseAll()` in handleKeybinds, after START_CLIENT_TICK, so an item a feature began to use at the start of that tick is
  released in it (experimental GrimAC PacketOrderI). A feature that sends its use itself and holds the key waits while
  `ActionGate.hisScreenQueued`; one that only presses the use key is safe, its click is dropped with the keys.
- Terror Aim (i4terror-1116): with Hydra Strike's 2 extra arrows at the assumed 5 degrees a lane (about 1.27 blocks at the
  i4 wall from the plate), the Terminator's usual between-column aim (x 65.5/67.5) already reaches all three columns of a
  row, so no aim of its own covers more and `TerrorAim.choose` keeps the usual one; only the Machine Gun Shortbow (3
  arrows) gains. A sim volley count with the same aim on both sides differs by up to 4 of 16 from cadence jitter alone.
  Arrow Align's Trigger Bot has had a CPS range instead of a delay since b4b6e44f (the first click waits one gap).
- **An aura's click is judged against the rotation the movement packets report, not the camera.** A block use the reported
  look misses is GrimAC RotationPlace (and dropped); an entity interact is Hitboxes. Turn the BODY first with
  `util/TurnFirst` (or BodyAim), camera held, and send only after a movement packet has carried the turn: an AP3 Term Aura
  click sent at the START right after an END turn preceded every packet facing the stand, and after an earlier flag GrimAC
  let none through (testkit 416). Digs are not judged this way (54: behind and through a wall, 0 lines).
- **Lever Aura never flipped an S2 lever beside an AP3 run (leverap3-1109).** Three causes, all in the HEE2 -> EE3 sim:
  (1) under a held walk TurnFirst allowed only the walk-keyed yaws, and a lever 2-4 blocks to the side meets none, so it
  deferred every tick (fixed then by `TurnFirst.offWalk()`, removed in ap3auralook-1116: auras never change the walk, docs/AP3.md); (2) TurnFirst aimed from the eye after this tick's move
  with the HORIZONTAL motion only, so in a fall (about a block a tick) the look missed by the drop, the click never went and
  the body was turned again every tick; the prediction now adds `v.y` off the ground; (3) a turn out on a jump tick sent the
  sprint-jump boost along the lever's yaw and threw him into the lava; AP3 faces the walk on every jump tick now. Testkit
  1109-boss-ee3route (sim, levers t31-33 and t49-51, EE3 at t201-202 three of three) and 1109-boss-ee3route-grim /
  -same-use / -same-swap / -same-dig (hx, Grim default and experimental clean; use and swap share GrimAC ticks with the
  lever click on the wire, a queued dig holds it to another tick).
- **AP3 fell into the lava at boom #26 about one run in three (ap3holddig-1110).** Read off the per-tick paths: Lever
  Aura's random dwell (48-55 ms) sometimes takes two ticks, the hand-back then lands on the tick a node changes the walk
  (202 -> 110.5), and it put back the yaw from before the turn, the OLD walk's: the keys re-picked there were A (no W, no
  sprint), the step 0.71 instead of 0.87, and the boom triggered 0.2 blocks late. Fix: TurnFirst's hand-back asks the
  held walk where it faces NOW (`registerHandBack`, AP3's `handBackYaw`; the walk-keyed constraint is null while a Boom
  is armed, so it cannot be used), which matters on a tick his use pins the look; and AP3's `beforeInputInstall` faces
  the walk after any foreign turn with no turn out and no use this tick (`snapToWalk`).
  His held dig (HandDigAim) threw the path three more ways, each found by diffing the DIG run's per-tick path against the
  SWAP run's: (a) a turn for his dig while the boom aimed kept the aim's keys (D), pushing him 50 degrees off for a tick:
  `beforeInputInstall` re-picks the aim keys when the body moved since they were written (`aimKeysYaw`); (b) a "least
  bend" look up to 11 degrees off the walk put 0.15 sideways in one tick: a dig with no walk-keyed look now WAITS
  (`beforeDig` returns false, the mixin cancels it); (c) the walk-keyed yaws themselves: a jump tick's sprint boost goes
  along the facing, and W+A / W+D push 2% harder than W alone (input 1.00 against 0.98, velocity 0.307 vs 0.301), so ten
  ticks of digging on the W+D yaw put him 0.07 ahead and he missed the step. `walkKeyedYaws` now offers only the key set
  the walk itself uses (W alone, or W+A / W+D with 45 Degree Strafe; W on a jump tick). (d) Once the route reached EE3,
  his dig during AP3's align #32 (and on a tick his use_item goes) went with the pinned look and drew experimental
  RotationBreak on every one: a dig whose heard look misses his block now waits while the body is pinned.
- **GrimAC 2.3.74 never judges the look or reach of an interact on a NON-LIVING entity** (javap, aafast-1027): `Reach.
  checkReach` returns NONE unless the target is living or an end crystal, so an item frame (Arrow Align) draws neither
  Hitboxes nor Reach whatever the look. An armor stand IS living (Terminal Aura, 415/418). For a living target the interact
  is queued (`playerAttackQueue`, one entry per entity id) and judged at the NEXT update packet (flying, client_tick_end or
  pong) after that packet's look is applied, against (yaw, pitch), (lastYaw, pitch) and (lastYaw, lastPitch): so a body
  turn written at START before the click, carried by the same tick's movement packet, is the look it is judged by. That
  ordering is javap only; it was measured on item frames, where Grim does not look, so it is unproven for armor stands.
- **Interacts on two different entities in one tick are GrimAC MultiInteractA; several on ONE entity are not** (javap +
  testkit 1027-aafast). MultiInteractA flags a second entity id (or a sneak change) before the next tick packet;
  MultiInteractB flags interact-at packets in one tick with different hit vectors. Both are EXPERIMENTAL in 2.3.74 and only
  report with `experimental-checks: true` (the testkit's server has it off). A second "tick" inside a client tick needs an
  extra flying packet, and Grim's Timer counts every tick packet (client_tick_end too, 1.21.2+) with only 120 ms of
  fall-behind (`clockDrift`), so that cannot be banked. Arrow Align Aura therefore does one frame a tick, all its clicks
  (Clicks Per Tick up to 7), and the auras do the same (one frame, every click, then `break`).
- **GrimAC 2.3.74 RotationPlace (vineflower of `RotationPlace.class`) judges a block click by a ray against the block's
  FULL cube, only out to `BLOCK_INTERACTION_RANGE` (4.5), from the server's eye with yaw/pitch/lastYaw/lastPitch mixes.**
  A lever whose outline is hit 4.85-5.0 away can sit within 4.5 by box distance yet have the look enter its cube past 4.5:
  the EE3 v3 route's low S2 lever 27,124,127 drew "post-flying" then "pre-flying" on every later place (leverap3-1109).
  `TurnFirst.readyBlock` (every block-click aura: Secret Aura, Lights Device, Simon Says, door opener, auto puzzles, Lever Aura; grimreach-1110 made it the default, no flag) requires that cube-in-range ray too; re-pitching in the click tick for the next eye
  made it worse (both levers flagged). A lever the route never brings that close is not flicked: fix the route.
  Eye heights are 1.62 / 1.27 / 0.4 (sneaking 1.27 first); only a MISS flags (post-flying flags and arms a buffer,
  pre-flying flags only misses while it is armed, each hit decays it 0.1), so a clean click order does not matter.
  Measured (leverbest-1112): along a ray that hits the lever outline, a cube entry up to 4.60 from the real eye is clean
  and 4.70 flags on both configs; Lever Aura aims at the outline point with the soonest entry (`BlockHits.best`, up to
  0.17 sooner than the middle) and keeps 4.5. docs/AP3.md "Lever reach" has the table and the route-search rule.
- **A turn-first aura must aim along a look that passes its own readiness test, or the turn is held for good**
  (ap-solo293-1122, his F7 Solo at score 293): Secret Aura took a chest 4.40 away by box distance but aimed at its middle,
  whose look enters the cube at 4.56; `readyBlock` refused that look every tick, `settle` re-turned to it and renewed the
  hold, and the route's await node stood 166 ticks with "body turning first" and an unchanging yaw (the yaw WAS the turned
  look). Secret Aura now falls back to `BlockHits.best` when the middle-aim enters past the range (held, nothing turned,
  when even that does), `TurnFirst.settle` never turns to a look its ray test rejects, and Auto Secret leaves a route whose
  await the aura has been stuck on for 2 s (`SecretAuraFeature.stuckTicks`). Testkit 62-argrim-1122-auraturnreach.
- **A use-on-block (block place) has no rotation of its own: GrimAC 2.3.74 lends it the NEXT movement packet's only when
  that packet arrives within 15 ms** (`CheckManagerListener.handleQueuedPlaces`, javap), else judges it by the rotation
  before - RotationPlace "post-flying", then "pre-flying" on every later place (the buffer never drains). AP3 placed at
  START_CLIENT_TICK and a slow tick opened the gap (63-ap3-block-*); its USE / BLOCK / BOOM go out at the head of
  `sendPosition` (`Ap3Executor.beforeSendPosition`). Any snap-aimed place should go out there; testkit
  1018-ap3-block-slow-tick proves it (START-sent: flagged 2 of 2; sendPosition-sent: clean).
  The 15 ms is SERVER time between the two reads, and it includes the server's own processing of the place: a freshly
  started test server took 16-162 ms over its first place under load (testkit `[testkit-gap]` probe, 2026-10-27), so the
  63-ap3 session's first AP3 place flagged on every jar until the session warmed the path with plain places first. Since
  ap3-blockuse-1027 the act's packets are written unflushed (`mixin/Ap3SendTogetherMixin`) and leave in ONE write with the
  movement packet, so no network or wakeup split can come between them (warm gaps 0 ms against 0-2 before). What no
  client can prevent is a slow server; only a look already sent in the packet BEFORE the place survives that, at the cost
  of one tick.
- **Never release a `ViewFreeze` hold you did not take.** It is one global lease; a second owner releasing it drops the
  camera onto a body another auto is still turning (93-solve-blazemiss-lower, -boulder-aura). `ViewFreeze.holdCount()` says
  whether anybody else held it since you did.
- **A look for a click without turning (ap3auralook-1116, GrimAC 2.3.74).** Grim simulates each tick's INPUT along the yaw
  in that tick's movement packet, so on a tick with keys held any look that differs from the yaw walked by is Simulation
  (default check). On a tick with no keys and no jump the yaw moves nothing: put the aim in that packet
  (`util/PacketLook`), put the live look back at RETURN, and send the click at the next tick's START, before its packet;
  Grim judges the click by the aimed packet. Clean on default and experimental for levers while coasting or airborne, for
  stands only from a grounded aimed tick (airborne: Hitboxes). Aim in the click tick's OWN packet is RotationPlace (the
  click is judged by the packet before it). An item frame click needs no look at all (Grim's Reach skips non-living
  entities). Which Grim checks are experimental-only: read `experimental=true` in the class's `@CheckData` (javap on
  common-2.3.74.jar inside the fabric jar); BadPacketsV, PacketOrderO and DuplicateRotPlace are, Simulation, RotationPlace,
  TickTimer, TimerLimit, Hitboxes, GroundSpoof, Post and MultiActionsC are not.
- **A no-look entity click is taken or canceled by Grim's state, not by where it is (ap3auralook-1116, javap of Reach in
  common-2.3.74.jar).** Every attack or interact is queued and then `isKnownInvalid` runs: with `cancelBuffer` 0 it cancels
  only a click out of max reach; with `cancelBuffer` above 0 it re-checks the click against the look it has and cancels a
  miss ("impossible"). Any Hitboxes or Reach fail on a living entity or end crystal (an armor stand is living) sets the
  buffer to 1; each clean checked hit takes 0.25 off; a canceled click is still checked, so misses keep it at 1. So the
  FIRST no-look stand click is taken (and flags Hitboxes once), every later one is canceled until four clicks whose look
  met their entity. `util/GrimHitBuffer` mirrors it from every entity click as it LEAVES the client (the send tap; the mod's own
  `gameMode.interact` fires no Fabric UseEntityCallback on 26.x, so a callback mirror missed Terminal Aura's clicks and
  round 8 still sent two no-look clicks in a row) (heard eye and heard look, reach 3,
  box +0.1); Terminal Aura's no-look click waits while it is not clear. A click on a stand that opens nothing is repeated
  at most 3 times, then once a second (no click spam).
  A test of either path must SET that buffer itself: testkit 1116-ap3aura-term-still tested the held click only because
  term-beside's Hitboxes ran before it, so alone (the lane's recheck, 11-17) the buffer was 0, the first no-look click was
  rightly taken and "aimed" failed; the case now primes it with one real missed click on a spare stand first.
- **A no-look LEVER click has the same rule through RotationPlace (javap, common-2.3.74.jar; trainfix 11-17).** After the
  flying packet a block click whose look misses sets `flagBuffer` to 1, one that strikes takes 0.1 off; before it, a missing
  click while the buffer is above 0 is flagged "pre-flying" and CANCELED (`BlockPlace.resync`). So the first no-look lever
  click after ten clean aimed block clicks flips the lever, every later one is a flag with no effect. The ap3auralook rounds
  read "acts" off the wire and the client; the lane group showed the server never used it after earlier cases' misses.
  A lever test asserts the server's use_block at the lever (testkit `noLookTaken`) and empties the buffer first
  (`clearRotationPlace`, 12 aimed clicks on the floor). `util/GrimHitBuffer` mirrors it from every block click at the send
  tap (miss of the full cube with the heard look = 1, strike -0.1), and TurnFirst holds a no-look block click while it is
  above 0 ("would be canceled (place buffer ...)"), so nothing is sent that Grim drops; the owner's click order is unchanged.
- **That buffer drains only by striking clicks, never by time (leverplace0-1117)**: after one no-look lever click every later
  one is canceled until 11 aimed ones, at any Lever Aura cooldown, so the EE3 route's second lever sat held and walked out of
  range. A held click must find a striking look while he walks: the pitch-only search and the heard-look check judge the FULL
  cube within 4.5 (all RotationPlace tests), not the small lever outline, and a flick the lever does not answer within the
  round trip is sent again (LeverAuraFeature `notTaken`, at most 3). Testkit 1117-leverplace-* prime the buffer first.
  A lever in reach for exactly one tick (the EE3 route's high lever) needs its packet look requested on the APPROACH tick:
  `TurnFirst.preLook`, called from `LeverAuraFeature.preTurn` while AP3 runs or keys are held, so the look rides that tick's packet.
- (ee3-rowfix-1125) Lever Aura's "no packet can carry a look" click went out while RotationPlace's buffer was up, and the
  server canceled it (r34g same-swap: the high lever at box 4.42, the same click taken in the rows without his swap, out of
  reach before the 4-tick retry). With `GrimHitBuffer.placeClear()` false, the lever in reach next tick and no use of his
  this tick or the last (`PlaceRotationGuard.usedLately`), it now asks the look again (the next tick clicks at 4.37 with
  one). Not under his use streak: the mirror read 0.7 where the server took the no-look click (r34a same-use), and a use
  tick carries no look anyway.
- (ee3-rowfix-1125) A JUMP tick of an AP3 held walk snapped the body onto the walk (`snapToWalk`) after his use_item had
  gone at a yaw `PlaceRotationGuard.beforeUse` had nudged 0.01: the move reported 146.25 against the use's 146.24,
  BadPacketsJ x2 on both Grim configs (r34a same-use). `snapToWalk` now keeps a look within 0.1 degree of the walk while
  `PlaceRotationGuard.useSinceMove()`; the jump moves under 0.001 blocks differently. Every "held walk: the body was turned
  from X to X+-0.01" line is such a pre-use nudge (input install runs after handleKeybinds, before sendPosition).
- (ee3-r34f-sim-1125) GrimAC predicts no tick that sends no position: a tick whose keys cancel a real velocity down to a
  move `Entity.move` drops (length^2 <= 1e-7, 0.000316 blocks) leaves him in place, vanilla sends rotation only, and Grim
  carries the old velocity into the next tick: Simulation by its whole size. Fast Align #76's steered tick-exact plan on
  r34f cancelled 0.764 to 0.00013 on its last tick and drew Simulation .764371 on every run (Grim consoledebug: P = the
  residual, A = 0). `Ap3TickAlign.holds` now refuses any plan tick that starts moving and does not move; the plain
  variant's last move (0.0053) was always sent. Any mover that stops "dead" from speed must keep a sent last move.
  Testkit: `KM_GRIM_DEBUG=1` on 1109-boss-ee3route-* puts Grim's P/A/O per movement into the server log.
  Cost: some aligns stop 2 ticks after entering instead of 1 (1110-align12 sprint/walk trials); the plan log then says
  "a 1-tick stop was refused" and the case accepts 2. The align12 cases teleport after each trial, so Grim never saw the
  dropped stop there.
- (ee3-r34f-sim-1125) Fast Align's approach steer search models a flat floor everywhere. With the dropped-stop plan refused,
  r34f's #76 found another steer (+31 then -69 degrees at 0.72 a tick); the ledge guard refused its first press, and the
  brake it pressed instead walked him off the corner into the lava (Simulation .074 decaying x0.91 = the fall). The steer
  now fires only if `ledgeSafe` passes its first press (floor line = his feet) and every planned tick
  (`Ap3TickAlign.prePath`) has a floor within half a block; otherwise his own keys go.

## Right clicks on Hypixel's 1.8 server (`util/RightClick`)

- **Three ticks after a block click, Hypixel takes no use as its second half any more, whatever the heard look meets** (196 logger
  sessions: 109 of 115 teleports sent 3 to 40 ticks after a click fired with the heard look on a block, 95%, against 96% with it on
  nothing). `RightClick.unpaired()` ends at `ClickGap.CLICK_TO_WARP_TICKS`, by tick ends AND client ticks (a Blink burst sends three
  tick ends at once), and with it every turn tick, Dungeon Breaker spend, re-aim and block half made for an older click. Those halves
  lost three alpha warps to a chest or a button (clicks 7, 8 and 85 ticks old). The sim (`SimAbilities.noteTickEnd`) and the
  testkit's `HypixelUseAfterClick` do the same: the losses the older rule came from (Bridges, Cathedral #15, Crypt #5) were our own
  sim, which kept a click for good. Check which SERVER a loss happened on before writing a rule about Hypixel.
- **Which look a warp is cast along: the use's own for a click in the AIR (1118 of 1214), the one the server heard last for a click
  on a BLOCK that leaves it to the item (41 of 45).** `RightClick.castLook` is that rule for Zero Ping Etherwarp's prediction and Ice
  Fill's Etherwarp Protection.
- **A test that forges one block click while looking elsewhere makes every later real click flag**: GrimAC's RotationPlace buffer never
  drains, so 1202-hx-hopclick-use-1 drew 40 "pre-flying" flags behind such a case and none alone. Look at the block first.
- **For the ticks before that, Hypixel's 1.8 server pairs a bare item use with the last unpaired right click on a block** (CraftBukkit 1.8
  `PlayerInteractManager.firedInteract/interactResult`, face-255 branch of `PlayerConnection.a(PacketPlayInBlockPlace)`). A
  block click stores its verdict; a use traces 4.5 blocks along the look the server LAST HEARD in a movement packet (a 1.8
  use carries no rotation; a 26.1 use's own rotation does not count for this trace), and if that ray meets a block while a
  verdict is stored, the use is taken as the click's second half: no ability, no chat line, verdict cleared. A modern
  client's chest/lever/skull click is one packet, so its verdict stays stored. Evidence (Mod Only Test 2026-10-14): all six
  "no landing after 61 ticks" warps came a tick after a chest or lever click with the AOTV held, and their retries landed;
  along the warps' OWN looks Red Blue #5 and #6 meet nothing within 4.5 (raytraced against the room capture), so the server
  traced the look the chest was clicked with - Auto Routes turned the body and sent the use in the same tick. The
  2026-10-15 fix that held every use 4 ticks after a same-item click (`BlockClickGap`) was wrong and is gone: it still sent
  with the old look. Sneak timing was ruled out. `util/RightClick`, for every item-use sender: `mustTurnFirst` (unpaired
  click AND the heard look's ray meets a block AND the use's look not yet heard -> turn the body, send next tick; Auto
  Routes turns on the firing tick while the sneak goes out, so it costs nothing) and `beforeUse`/`beforePlainUse` (the
  use's look meets a block within reach -> send vanilla's click on that block first, so the use pairs with it). A click
  with an empty hand counts as harmless (and replaces an earlier verdict): the one real warp a tick after a click made with
  another item (Grand Library, Dungeon Breaker) landed. The sim models the pairing (`SimAbilities.takenAsClickHalf`, heard
  look from `SimUseLookMixin`) and the testkit's `HypixelUseAfterClick` forces it on any jar (96-ar-1015-warpclick,
  -puzzleclick, 1015-sim-clickgap). Every use and block click logs one `[RightClick]` line (seq, item, slot, rotation,
  heard look, shift, screen, unpaired click, ray); a WARN line ending "takes this use as that click's second half" is the
  failure happening.
  Traps: the Interactive Map sends a hop while the last one is still in flight client-side, so its server ray is traced
  from the planned spot (`mustTurnFirst(.., serverFeet, ..)`), and a waited hop is re-aimed only once he stands within a
  block of its spot (re-aimed from the pre-landing position it flew 38 blocks off the plan); a path hop in flight already
  turns to the next hop's look while a click is unpaired, so the landing tick still sends it; `updateDelays` must not let go
  of the forced sneak while `pendingInteract` waits (Instant Transmission). The testkit pairs a right click's two halves by
  the client's tick-end packet, not by server tick or movement packet (a standing client sends no movement packet). Do not
  test a block click with a lever while sneaking: a sneaking AOTV use-on-block warps in the sim.
- **Vanilla's answer to a server teleport bypasses the send tap** (his Mod Only Test log, Flags #13/#15/#18).
  `ClientPacketListener.handleMovePlayer` sends the accept and a `PosRot` on `Connection.send` directly (javap, both
  versions), not through `ClientCommonPacketListenerImpl.send`, so `util/RightClick` kept tracing the server's ray from where
  he stood BEFORE a warp: a path hop a tick after the last landing went bare under an unpaired AOTV chest click, the server
  (tracing from the landing) paired and dropped it, "no landing after 62 ticks". `RightClickTeleportMixin` (RETURN of
  `handleMovePlayer`) records it. Separately, the sim fired a warp on a block half and then traced the use half from the
  landing (and from the 1.8 eye, 0.27 above the aim's), missed, and warped AGAIN: the use half of a click whose ability
  fired now always pairs with it - one right click, one ability. Testkit 96-ar-1015-pathland.
- **The server's pairing ray and the client's pick can disagree** (1015-sim-clickgap). The 1.8 server traces a bare use from
  the 1.54 sneaking eye, the client picks from 1.27, so a warp's server ray can meet a block within 4.5 that the client's
  look never reaches: no block half can be sent and the warp is dropped under an unpaired click. Never click a block the
  client cannot see; `RightClick.reaimIfUnpairable` aims at the same block along a look whose rays agree and the warp goes
  one tick later (ClearExecutor hops, Auto Routes warps). Testkit 96-ar-1015-reaim builds the mismatch.
- **A run-time etherwarp aim must HOLD, not just land** (killer560 2026-10-15: path nodes "still taking me to the wrong
  block"). The planner proves every saved hop within `EtherSearch.AIM_MARGIN`; the aims worked out while flying
  (`TeleportUtils.getEtherwarpDirection` for a hop fired 0.05 over its spot, `RightClick.reaimIfUnpairable`) only checked
  the exact float look. From a block-center stand, lines to face points on the tenths/half lattice often pass EXACTLY
  through a block's vertical edge, and the server, reading the running yaw a few bits off, takes the voxel tie the other
  way (his re-aim at -149, 261, -188 stopped in -149, 262, -189 in the sim's cast). Both prefer a look that lands for
  +-AIM_MARGIN, over off-lattice points too. "Etherwarp: landed" used to be any landing within 2 blocks of the planned feet;
  every landing is now judged by its block ("landed OFF its planned block", WARN). Second shape, same 0.05: when no sample
  point lands from the landing-tick eye, `stepOntoWarpSpot` read "back on its spot (0.00 off)" (horizontal check only) and
  fired the SAVED look - planned from the settled eye - 0.05 high; in 1015-sim-pathland it landed 5.4 blocks off
  (Overgrown) or was refused on a slab lip (Quartz Knight). The re-aim tries `exactEtherwarpDirection` (aimExact), and "on
  its spot" includes the height, so the saved look goes the tick he has dropped onto it.
- **Hypixel casts a right click in the AIR along the use packet's own look, and one that also sent a block half along the
  look it HEARD last** (ac-own-hyperion-look-1222, his logger sessions, only casts whose two looks were 12+ degrees apart).
  Wither Impact in the air: 90 of 92 along the use's look; with a `use_item_on`: 19 of 20 along the heard look, none along the
  use's; behind an `interact`: 3 of 3 the use's. Etherwarps in the air: 469 of 485 along the use's look; with a block half only
  2, one each way. So a bare `use_item` may be turned and fired in one tick (`AutoPuzzleUtil.useItemRotated`, the sim's
  `SimAbilities.etherwarp`), a click on a block in reach goes where the last movement packet looked. The older note here (heard
  look for every etherwarp) came from two mid-turn Ice Fill warps on 2026-11-02 (use at 61.66 and 18.18, heard 49.30 and 25.10,
  both landed a tile off along the heard look). Which look Ice Fill's Etherwarp Protection judges a click by has its own entry
  (testkit 1102-pz-icefill-flick, 1222-pz-icefill-airflick).
- **A left click in the air carries no look at all**: whatever it shoots goes along the look the server has, the walk's while a
  feature holds his camera. `HandDigAim.beforeAttack` turns the body onto his view and `owedSwing` sends the swing the next tick,
  once the server has heard it. Not while AP3 holds the walk to its yaw, nor in a tick whose look something else needs: there it
  goes at once, as before. A screen opened while it waits (no handleKeybinds then) sends it from the next tick's START. Which look Hypixel shoots along is not measured: his logs hold no such click.
  both landed a tile off along the heard look). Ice Fill's Etherwarp Protection still judges every click by the heard look
  (`EtherwarpOverlayFeature.resolveTargetAlong` + `RightClick.heardLook/heardFeet`, testkit 1102-pz-icefill-flick).
- **His own Hyperion or Aspect teleport is no server correction**: a feature that reports corrections reads
  `ServerCorrections.lastMoveOwn()` next to `lastMoveDistance()`, plans again and reports nothing. Never ask
  `RightClick.ownTeleport` from a feature: one use excuses one packet, so the first caller takes the answer from the others.
  Auto Clear's and the Interactive Map's trips do not read it: the last use there is the trip's own hop, and a wrong landing of
  that must stay a correction.
- **"warp to X not sent - X+1 is not the next spot" with X one above the ice is a pillar, not a height bug.** Ice Fill's
  obstacles stand at feet height on each floor (the identifier's must-be-solid blocks sit there too), so aiming at one
  resolves to standing on top of it; his 33 refusals at -121 71 -59 (2026-11-02) were that pillar, correctly refused.
- **A real block click on a block that takes the click makes no warp, sneaking or not; a bare use past one still does**
  (zpew-chest-click, his logger sessions 11-16 to 12-13, main and alpha). Sneaking Aspect of the Void right clicks (block
  click + use in one tick) on a chest: 8 of 8 no warp (7 closed ones, which opened, and 1 already open); hopper 3 of 3,
  lever 1 of 1, stone button 1 of 1. So Zero Ping Etherwarp predicts nothing for the use behind such a click
  (`RightClick.takenByBlock`, asked in the one send tap, so it holds for every source and for the mod's own block
  half): the camera used to sit on the false landing for the whole Give Up After. Only the click's own second half
  counts (block click this tick AND the use's server ray meets a block): after an aura's lone click on a chest, a use
  whose ray is in the air is a right click in the air and must stay predicted, or the next chained prediction starts
  from the wrong place. A BARE use whose 4.5 ray meets a chest still fires (alpha 12-04, use seq 437: ray on the opened
  chest 0.47 away, landed), so Aimed Warps, Left Click Etherwarp, Warps Per Tick extras and AP3, which send no block
  half, need nothing.
- **Hypixel fires the ability from the BLOCK half and answers in a fixed order: teleport, resent blocks, ack.** The ack
  (`ClientboundBlockChangedAckPacket`, one a server tick, covering every use up to its sequence) is the proof of a refused
  warp: in his logger sessions no landing ever came after the ack of its own use (0 of 21,348 on main and alpha, 5,002 of
  them with 2+ casts in flight, 921 answered after 300 ms), and 2,148 of 2,157 refused uses on main were acked, 145 ms
  median. Zero Ping Etherwarp drops a prediction by it (`ZeroPingEtherwarp.dropRefused`); Give Up After covers the rest.
  The resent BLOCK proves nothing, though it looks right for lone clicks: with a second click on the same block in flight
  the resend belongs to the older one (53 of 53), a block half that is refused still resends before its use half warps, and
  a left click resends too. The hx test server answers in the same order (`dungeon.answers`: `blockHalf` casts from the
  block half, `refuse` acks without a warp, `lose` does neither).
- **Still open: `sendBlockHalf` and `unpairable` treat a takes-click block as clickable while sneaking** (`!sneaking &&
  opens`). Alpha 12-04 tick 10652: the block half of a path warp went to a closed chest, the chest opened, the warp was
  lost and planned again 7 ticks later. Refusing it moves route and sim timing (the sim's `blockWins` lets a sneaking
  click warp too), so it needs its own job with the route and sim cases. Also measured: `onUse`'s "second half of an
  older click" verdict was wrong for 4 of 6 isolated uses on main (they warped); never drop a use or a prediction on it
  alone.

## Ticks, timing and clocks

- **A ping does not cover the tick boundaries** (testkit 792): an attack sent on a client tick is acted on 0-2 server ticks
  later than the round trip alone predicts, at 1 ms and 200 ms alike - each end only acts on a packet at a tick.
- **A click cap holds at the client, not at the server.** Blood Camp's clicks go exactly the attack-speed cap apart (5 ticks
  at 100 Attack Speed), but the testkit server saw them 4 and 6 ticks apart, alternating (186), mean exactly 5. Assert the
  cap on the client's own click ticks, and at the server only the mean and "never more than a tick under".
- **An Attack Speed the client cannot see is the cap, not 0** (atkspeed-1103, killer560: "fire it as soon as possible").
  `AttackCooldown` read the tab's Attack Speed line, else summed item lore, which misses pets and read 0 (10 ticks): a blood
  mob appearing 5-9 ticks after a click waited for the 10th (nmflake-1103 offspot). Hypixel's window is the HIT mob's
  immunity, so a click too early only wastes itself on that mob; now tab line, else the last tab reading, else 100 (5
  ticks). His real camps (2026-11-02 runs 2, 3) already read 5 ticks from the tab. Testkit 1103-bloodcamp-atkspeed-*.
- **A click RATE is scheduled from the previous click's due time**, fractional, not from when it went out (else 16 CPS
  rounds to 10), **and a turned click counts from its TURN tick.** With "schedule from the previous due tick" alone, a click
  that first needs `TurnFirst` goes out a tick after it was due and the next gap starts from there: Lever Aura measured 4.48
  at 5 CPS and 7.89 at 10 (testkit 846); scheduled from the turn tick, 5.17 / 10.00. On different blocks every click needs a
  turn, so 20 CPS tops out at 10. Arrow Align Aura had the same bug (832: 4.57 / 8.00, now 5.00 / 10.00).
- **Pace a jittered click from when it is SENT, not when it is decided** (Auto E-Table, testkit 289). The solver stamped
  "last click" at the decision while Random Delay held the click back up to its max, so with Click Delay 400 and Random
  Delay 500 two Chronomatron clicks landed 3 ticks (150 ms) apart, and a bigger draw could swap two. Now: one puzzle click
  in flight at a time, stamped at the send; a Click Delay spacing check where every click is sent; Click Delay and First
  Click Delay floor at 150 ms in setter, loader and slider (they went down to 0 before; the old default was 200).
- **Time a trigger from the moment he SEES, not from a second clock.** Blood Camp's Trigger Bot aimed at Hit Lead 3 + the
  1-tick allowance + ping before the countdown's end, while the green box and Kill Sound fire at ping alone, so every click
  went out about four ticks early ("attacking them before the kill timer actually went off"). It clicks on the first tick
  with time left < ping ticks + Trigger Offset, so the delay is exactly -offset ticks (testkit 177, 792). **"The kill
  timer" in his Blood Camp reports is the Kill Popup, not a mob's box** (his log, 2026-10-18: a click "use at 0.8 ticks" on a
  mob's countdown in the same second the popup was armed 100 ticks before KILL). Every Blood Camp attack waits for
  `BloodCampMoveTimer.killTimerAllows(offset)` (no greeting: no wait), and the Trigger Bot also clicks any blood mob off its
  landing spot or past its 20-tick window the first tick his look meets it (1018-bloodtrigger-offset / -next-mob). The Kill
  Sound plays on that same hit tick, not at box green.
  EXCEPT under Never Miss (killer560, 2026-11-03: "if never miss is on then it should just attack the tick after it spawns"):
  there every attack reads `attackOpen = neverMiss || killTimerOpen` and `effectiveTriggerOffsetTicks` is 0, so neither the
  Kill Popup nor Trigger Offset holds a click (testkit 1102-bloodcamp-nevermiss-*).
- **"Clicked once per hit mob" left a live blood mob alone.** Owner camp 3 (2026-11-02 20:25:04): player #481791 was hit once,
  survived, and the floor pass logged "already hit" for six seconds while he looked at it (`FloorClick.hit` skipped it for
  good). Under Never Miss a hit mob still alive is clicked again at the weapon's pace (1102-bloodcamp-nevermiss-rehit).
- **A START handler registered late sees the previous tick's number.** `ClearExecutor` counted `clientTicks` inside its own
  START handler, registered from `LiveMapFeature` after Auto Routes and Auto Secret, so their START code in tick N read N-1.
  The count runs in its own Fabric phase ordered before the default (`ClearExecutor.TICK_COUNT_PHASE`).
- **A wait for the server's answer must not read a server stall as a failure** (killer560, 2026-10-15: "Warp 1 never landed
  - planning again from here" whenever Hypixel lagged). `util/ServerLag` measures stalls from the gaps between Hypixel's
  once-a-tick pings; every such wait takes `ServerLag.mark()` when it starts (or makes progress) and compares against
  `TIMEOUT + ServerLag.ticksSince(mark)` (`serverMsSince` for ms waits), 0 extra with no lag. The sim's server sent no
  per-tick pings until then (`roomsim/SimServerTicks` now does), so in the sim every `ServerTickClock` user had silently
  fallen back to client ticks (testkit 1460-sim-server-lag / 96-ar-1015-serverlag). Measured by wall clock between pings, a
  client that ticks slower than real time (the testkit's lockstep recorder, a hitch, a frame longer than a tick) read every
  tick as server lag and pushed tick-counted waits to the 600-tick cap (a 30 s stand outside Ice Fill, 1915). Tick-counted
  waits count only client ticks that ran with no ping; ms-timed waits keep the wall-clock measure.
- **A command the player triggers must not ask `ActionGate.tryAct`.** Its screen-transition settle fires on ANY screen
  change, the mod's own wheel included, so Pet Wheel's /pets waited 3-4 ticks after a quick flick (testkit 397: 4 ticks /
  200 ms on the old jar, 0 now). Send it at once and call `ActionGate.noteCommand`, which only books the tick for later
  automation. Screen-driven picks belong in the screen's own `keyReleased`/`mouseReleased`, not a tick poll.
- ActionGate's fixed settles (6 ticks after a >4-block jump, 3 after any screen change) held Breaker Aura's first dig after
  every etherwarp and leap (2026-10-22). An actor that re-picks its target each tick from his current position
  (`Actor.freshEachTick`, only BREAKER_AURA) waives both; the WORLD container rule still applies. Testkit 1022-ap3-breaker-*.
- **A held use begun in the tick after a release is forgotten by the client** (testkit 1223-autodebuff-draw-ping-40): the server's
  "not using" for the release arrives behind the new use, and `LocalPlayer.onSyncedDataUpdated` ends it here while the server draws on.
  Until the next answer brings it back keep the slot and the look, hold the key up and drop his clicks; a second use restarts the draw.
- **A flying entity is drawn about 3 ticks plus the ping behind the server** (testkit 1222-boss-autodebuff-five): at the edge of an
  ability's reach measure to `at + (at - lastAt) * (3 + ping / 50)`, not to `position()`, or half of the casts on a moving dragon miss.
- **At Speed 400 a walk tries the coming ticks first instead of steering by the next waypoint** (`pathfinding/RunAhead`, the run mode
  `ShortWalk.jumpEarly()` turns on; testkit 1225-boss-autodebuff-starts). He goes 1.1 blocks a tick, slides on for 2 and jumps 9, so
  steering alone ran into lava beside the way, swung round the end point and stopped at steps. Each tick the run is played on with
  vanilla's travel and collision: go on, jump now, or take the key after which he can still stop clear of lava.
  - Never hand back a tick without keys while he still slides (`YIELD_KEYLESS`): it takes his brake away. Under 0.1 blocks a tick it is fine.
  - With his look held he has only 8 ways to go and one press carries 0.86 blocks: the end needs that much room, and on a corner the wanted
    move goes into the wall for good, so after 4 ticks without progress the key that brings him nearer decides.
  - Do not score the ways by progress: a jump one tick later always looks as good, and he never jumps.

## Threads

- **Never read the integrated server's world from the render thread.** A `ServerLevel.getBlockState` in an unloaded chunk
  loads it synchronously on the CALLER's thread; the sim's `/goto` did that from its command and, in the testkit's lockstep,
  parked the render thread in `ServerChunkCache.getChunk` for good (jstack, 97-sim-goto-loop). Wrap the whole read-then-act
  in `server.execute`; hand results back with `client.execute`. `ModChat.send` is safe from any thread (it hops), but
  `client.player`/screens/the tab list are not - read `client.player` once into a local if a server task must have the UUID.

## Reach, chests and secrets

- **A left click turned into a right click is clean on both Grims when it replaces vanilla's attack at the HEAD of `Minecraft.startAttack` and calls `gameMode.useItemOn` there** (Left Click Opens Secrets, leftsecret-1105): that is the attack's own slot in handleKeybinds, after the hotbar keys, so no `set_carried_item` follows the use in the tick, the use carries the look the server already has, and it goes through `startPrediction`. `continueAttack` must be cancelled too while the button is held on the secret, or the held button sends a dig START the next tick. Testkit 1105-leftsecret-* (empty hand, sword, Dungeon Breaker): one use_item_on, 0 player_action, 0 GrimAC lines on default and experimental checks.
- **Dungeon key pickup range = Key Base Range + 5; the Magnetic Talisman does NOT apply to keys** (confirmed in game by
  killer560, 2026-10-06; the wiki x3 is for items only, keys are armor stands). Default 1.0 + 5 = 6 blocks. The talisman
  setting and the x3 were removed; an old `magneticTalisman` key in the config file is ignored.
- **the reference's aura ranges are eye to block CENTER; ours are ALL eye to the block's EDGE (its full cube).** A center distance is 0.5-0.87 longer than the
  edge distance, so the reference's 4.7 skull range is 3.8-4.2 to the edge. Skull Range was the one center slider; since auraedge-1202
  it is edge too (key `auraSkullEdgeRange`, max and default 4.5; an old `auraSkullRange` is read once: an untouched 4.7 is the new
  default, a lowered value loses 0.5; testkit 1202-logic-skulledge, 842). The 20-tick world-change pause the AuraManager adds was already ActionGate's WORLD_SETTLE_TICKS (841).
- **Secret Aura needs no line of sight**: it picks by standing eye to the block's BOX within Aura Range (capped 4.5) and
  clicks through walls, as the server allows. Grab Secret's landing is chosen by that same rule; in the sim's Tic Tac Toe the
  chest is in a roofed pit no warp or walk reaches, and a landing on the board side of its wall lets the aura take it
  (93-solve-tictactoe-grab, killer560 2026-10-15: "it should aura the secret").
- **With Auto Close Chest on, a chest click never shows a screen** (his setting; "stuck on ice fill after grabbing the
  chest"). The mixin cancels the open-screen packet and answers with a close, so the lid is open a tick at most and
  `getOpenNess(0f)` (the previous tick's value) often reads 0. The reward-chest step read the screen and the lid only:
  three clicks, "did not open", then a ten-second "appear" wait under Autopilot (93-solve-*-chest-autoclose). Anything
  asking "did my chest click work" reads `util/ChestWindows` (fed at the packet hook's HEAD in every build): RewardChest,
  Secret Aura, Auto Boulder, Auto Tic Tac Toe. Do not deduplicate those packets by container id - a server numbers windows
  per player from 1, so every new sim world's first chest repeats the last world's id; the hook's double run (network
  thread, then render thread) is one packet object. Secret Aura re-clicked every such chest after 1 s and Auto Secret's
  wait ran to its limit until `AutoCloseChestFeature.autoClose` told the aura (`noteWindowOpened`, network thread).
- **A Shadow Assassin's leap refuses block clicks CLIENT-side** (killer560, 2026-10-20: a route froze on a chest). Hypixel's
  leap is a `ClientboundInitializeBorderPacket` that leaves him outside the client's border, and `useItemOn` returns FAIL
  before sending anything for a block outside it (javap, both versions; the reference `fixInteract` and the reference `WorldBorderFix` bypass
  that check - this mod does not). Secret Aura booked each FAIL as an attempt and gave the chest up, so an await sat at 0
  for ever. It holds while `util/ShadowAssassinLeap.refuses` (clicks when the border lifts, 5 s ceiling), and an await
  lets go uncounted once a click was refused and none is coming (that route run then does not mark the room fully
  secreted). Sim: `roomsim/SimShadowAssassinLeap`; testkit 96-ar-1020-saleap / -letgo.

## Walking, fairy souls and other autos

- **the island graph positions are the FEET block, and the path points sit half a block above them** (his HUB.json:
  Village nodes at y 70, where a player stands). `AutoWalker` jumped whenever the next path point was 0.6 higher than his
  feet, so every gentle rise was a hop ("jumping the whole time"). Jumps come from the block in front (`WalkTerrain.rise`
  against his real jump height, Jump Boost included); testkit 746 counts 1 take-off for a course with one step. Straight
  under a path point (the foot of a ladder) atan2 of near-zero spun the camera; the walker holds its aim there (747).
- **A strict straight-walk check is not an off-route signal.** Planning a way back whenever no carrot passed
  `WalkTerrain.walkable` for 8 ticks fired at the end of testkit 746's wall (the shoulder check) and planned eight ways back
  in a second, then "no way out". Only fluids, a fall below the route, being pressed against a wall with nothing walkable
  ahead, or no progress (stuck) start one.
- **Auto Fairy Souls (fairy-souls-1017).** A ClearExecutor node that is not a `ClearNode.EtherNode` never gets its sneak:
  every "is this an etherwarp" test in ClearExecutor (forced sneak, eye height, item swap) is an `instanceof EtherNode`, and
  the `EtherwarpHopper` node was a plain `ClearNode`, so no hop ever went out ("the sneak never reached the server",
  1017-fairy-escape-ether, 14 tries, 0 server warps). `EtherNode` is extensible (`items()`, `range()`) and the hopper's node
  is one; 2 server warps, out of the pit, GrimAC clean.
- **`getDeltaMovement()` at START_CLIENT_TICK is the velocity AFTER last tick's friction**, so the next move is that plus this
  tick's push: at Skyblock 600 sprinting it read 0.92 while he moved 1.68 a tick. The walker's key choice plays each
  combination one move ahead from it (`pathfinding/WalkPhysics`); a tie between "too fast" and "too slow" must go to slow,
  or one 0.6-block push too many slid him onto the soul (rest 0.05 from it, aiming for 1.6).
- **Standing on a soul puts his eye inside its stand's box** (a 1.975-tall armor stand, eye 1.62): `AABB.clip` from inside
  returns nothing, so the click never went (1017-fairy-overshoot at 600: 700 ticks, 0 clicks). Inside the box is a hit.
- **The old walker's overshoot was the key rule, not the camera**: W was held at a carrot up to 8 blocks ahead whenever the
  body faced within 70 degrees of it, and released only when the runner said "in reach" (3.0). Measured on the L route
  (1017-fairy-overshoot, before -> after): past the corner at Skyblock 400 +2.28 -> -0.14/+0.08, at 600 +3.47 ->
  +0.10/+0.75, 600 with Jump Boost II +2.63 -> +0.27/+0.24; past the soul at 600 +0.70 -> -1.73 (stopping 1.7 short). Walk,
  sprint and Speed II were never past.
- **A soul's stand is not at its graph node** (doc-fairy-1101). The `constants/fairy_souls.json` ("the soul itself") against
  the `fairy_soul` nodes: Hub offsets 0 to 3.6 blocks, often a block up or down (his 2026-11-01 picture: node
  90,68,-152, soul 87,68,-154). "Arrived" at the node with the stand's box 3.7 from his eye bounced WALKING/COLLECTING every
  tick and he stood there for good (testkit 1101-fairy-ledgesoul and every 1101-fairy-island run on the old jar: stuck on
  the first such soul). The runner now walks to a cell the stand is in reach and in sight from (`APPROACH`).
- **The walker's way back can fail for reasons that are not the terrain** (doc-fairy-1101, 1101-fairy-island-*): planned
  mid-fall (a cell he will never stand in: plan on landing), "0 goals" when the route's points are farther apart than the
  planner's 24-block box (goals now include points every 2 blocks along each segment), and a ladder whose top goes nowhere
  held W on it for minutes because "stuck" was ignored while on a ladder.
- **More walker traps found on the stand-in islands (doc-fairy-1101, 2026-11-02).** Stuck clocks in wall time call a client
  running at half speed stuck twice as fast: they count client ticks now. A way back measured against its END is "stuck"
  while it correctly walks away from the end first (round a wall, to a ladder): progress is a cell reached or getting closer
  to the next cell. A server teleport (warp, correction, the testkit's tp) left the stuck clock on the old distance and the
  walk was called stuck 2.5 s later: any teleport resets it. Standing beside a fence or wall post, the block holding his
  feet is the fence's, so a plan from it went straight through the fence line: plan from the open cell on his side of it.
  A fence or wall top is 1.5 high: no step up onto one his jump does not clear. Way-back goals must cover the stretch from
  him to the route's first point (the reference shortcut drops the node behind him, and the next one can be 35 blocks away).
- **GrimAC and water currents: Grim's, not ours (doc-fairy-1101, settled 2026-11-02).** On a ladder with flowing water
  touching his box, GrimAC 2.3.74 (experimental checks on) reports Simulation .004667/.0070 (= vanilla's current push .014/k)
  for the ticks he is on the ladder in the current, then decaying x0.8. With NO automation - the testkit holding plain W+A (or
  W+A+jump) at the spot - it flags the same way every run (26.3 8 of 8, 26.2 3 of 3; 1101-fairy-island-BAYOU_SPILL with
  -Pfairy.keys); W alone, W+jump, W+D never get him into that state and are clean. The walker flags only when it is in that same
  state. A ladder beside STILL water, or flowing water only over the ladder's top (1102-fairy-grim-flowladder-*, 12 runs per
  version, keys and walker), is clean. Grim's or not, it is a flag, so the walker must never be in that state:
  `AutoWalker.keepLadderOutOfWater` has the last word on the keys while he is on a ladder (water within two columns: no
  key toward it once where his speed carries him is within 0.12, the key away within 0.05), and the ladder centering
  predicts his rest point from his sideways speed (it overshot 0.25 into the pool). Releasing a key is not enough - his
  momentum carried him in at 0.03-0.09 a tick - and a guard that refuses every strafe toward a water side left him 0.31
  off center with his head caught under the next block (m12). Testkit 1102-fairy-spill-ladder asserts zero ticks on a
  ladder in water; m8 had 3-8 such ticks on 4 of 4 runs, m13 none in 36 (18 per version).
- **GrimAC SprintE is a consequence, read it with the Simulation line beside it (doc-fairy-1101 m14, 2026-11-02).** GrimAC
  2.3.74's SprintE (checks/impl/sprint/SprintE.java) flags a tick where the client is still sprinting, did not just start, and
  Grim's OWN prediction of the tick before had a hard horizontal collision. Grim judges hard against soft from its predicted
  vector (MovementTicker.isHorizontalCollisionSoft), so a tick it mispredicted (soul 3's stop on BAYOU_SPILL: Simulation .046
  then x0.546, ground friction) at a glancing wall touch reads "hard" while the client saw it as minor and kept sprinting.
  So the pair flagged BEFORE his stop, not on it, and no release order of W and sprint explains it. On 1.21.2+ Grim also forces
  forward input whenever it believes he sprints (PredictionEngine.loopVectors) and tracks the sprint speed attribute
  separately (MC-69459). The flag could not be reproduced on demand: 0 in 112 flat arrivals with a pillar corner and 0 in 54
  soul-3 runs on m13. So the fix removes the precondition instead: the last 8 blocks of a soul's route, and an approach
  walk, are walked. A running sprint is ended the vanilla way, with one tick with no key on the ground and with no wall
  contact (aiStep stops a sprint without forward impulse and sends STOP_SPRINTING before that move). Testkit
  1102-fairy-arrival asserts he is not sprinting on the last W tick: m13 failed that check in 5 of 7 arrivals, m14 in none.
- **Measure a planner rule on all five islands before keeping it.** "No step up from a ladder's top block" (2026-11-02) read right
  and fixed the one Gold Mines stall it was written for, but the full island run fell from 34/55 to 29/55 (Spider's Den 8 -> 5,
  more "in water, no way back") and it was reverted. Single-island runs also vary by a soul or two between identical jars.
- **A soul whose stand is out of reach must never be clicked anyway**: the pre-doc-fairy jar drew GrimAC Reach 3.02-3.26 on
  the stand-ins (it clicked once the node was within 3); the click now needs eye-to-box <= 2.85 and a clear line.
- **Hypixel's Jump Boost is VI, and a 6-block jump is not a bigger 1-block jump** (fairysouls-1103, his 2026-11-03 log: "Jump
  Boost 6 - jumps 6.13 blocks"). The planner already used the real jump (`getJumpBoostPower`, javap 26.3: 0.1f*(amp+1) on
  0.42); the execution did not: a running jump onto a step flew ~30 ticks and past it, and a way back was thrown away as
  "off the way back" three blocks up its own jump. A jump with >= 0.6 to spare is taken from a walk, never a sprint (a
  sprint jump adds 0.2), and steered in the air onto the cell with `WalkPhysics.ticksToLand` (vanilla y += v, v = (v-0.08)*0.98);
  a cell with a roof 2 up (a raised hole) is entered on the way up instead. While airborne only horizontal distance is "off".
- **A stand in reach mid-jump is not a place to click from, and its graph node is not where the soul is** (1103-fairy-boost6-pillar).
  With JB VI the stand came in reach for a tick on the way up; the runner stopped the walk there and he fell before the click.
  Then, landed on the pillar, COLLECTING measured "too far" from the soul's NODE (5 blocks below) and walked him back off,
  four times. The hand-off waits for the ground, and "too far" is decided by the stand's own reach.
- **Crouch cells**: `LocalPlanner.crouchCell` is a cell with no standing room but 1.5 over the feet (a top slab, an upper
  trapdoor); the walker holds sneak in and next to one (`AutoWalker.wantSneak`, the input mixin ORs it into `shift`) and the
  key model scales the push by SNEAKING_SPEED (`LocalPlayer.modifyInput` scales the input when `isMovingSlowly`). Reach from a
  crouch cell uses eye 1.27. Base jar: 1103-fairy-overhang never got under the slabs; GrimAC (experimental on) clean after.
  OPEN: not checked on Hypixel, whose server may not give a crouching modern client the 1.5-tall box (a setback there).
- **Simulated key presses (Fabric's `TestInput.pressKey`) never reach a key read with `KeyUtil.isKeyDown`** (GLFW's own
  state): the Start/Stop key poll did not see the testkit's K. The key is taken from `KeyboardHandler.keyPress`, the same
  event the "any key stops it" rule reads, so a press is either the toggle or a stop, never both.
- **The Chocolate Factory menu moved** (killer560 2026-10-11, "clicks the cookie but does nothing else"): per the public data repo
  `constants/HoppityEggLocations.json` the Time Tower is 38 (39 is the Rabbit Shrine), the Coach 41, and 42/43/47-51/53 are
  menu buttons. `chocolatefactory/ChocolateFactoryMenu` is the one reader for the auto and the legit helper; check that
  file in his the reference repo copy before changing a slot (testkit 754 puts traps on 39 and 42). At 1x the production lore
  has no "Total Multiplier" line (his 2026-10-18 log): the reader needed it, so no upgrade was a candidate and the helper
  highlighted nothing. A missing line means 1x when "per second" is there (`ChocolateFactoryMenu.read`).

## Automation under the mod's own screens (automation-in-mod-screens-1126)

- killer560, 2026-11-26: "make sure that everything related to automation keeps working in our custom menus ... for every single feature". An automation gate asks `util/ModScreens.automationMayRun(mc)` / `blocksAutomation(mc)`, never `McCompat.screen(mc) == null` / `!= null`: the mod's own screens (a Screen under `com.killer560.hub` that is not a container screen) are client-only, so automation runs under them as with no screen; chat, the pause menu, the inventory and server containers still hold it. Membership is the package because the ~70 screens share no base class. Testkit 1126-logic-modscreens-gates fails on a raw screen test in an automation package unless it is in its ALLOWED list.
- A raw screen test stays only where it reads the PLAYER's own input (takeover keys, his binds, his clicks): under any screen vanilla has released every KeyMapping (`setScreen` -> `KeyMapping.releaseAll`) and sends keys and clicks to the screen, so his typing in a mod text box never reaches the world, and a takeover check must not read the released keys as "he let go".
- `Minecraft.tick` skips `handleKeybinds` under ANY screen, so a feature that drives the use key (Auto Clear's pressed and held uses, Thorn Triggerbot, a crypt node) sent nothing under a mod screen. `autoroutes/mixin/HeldUsePickMixin` steps the use key by vanilla's rules there (queued presses, the held repeat at rightClickDelay 0, releasing an item in use once the key is up). The attack key is not stepped: nothing automatic drives it.
- `KeyboardInput.tick` runs under every screen, so the movement mixins (Auto Routes, AP3, Auto Walk) were never the problem; the per-feature screen gates were. ActionGate's 3-tick screen settle no longer fires for opening or closing a mod screen.
- A mod screen must override `isPauseScreen` to false unless it only shows before a world exists: the default pauses the singleplayer sim under it (1126-logic-modscreens-all checks every Screen class in the jar).
- Features that open a SERVER menu (Fast Leap's auto and queued leaps, Auto Mask's swap) fire under the mod's screens too, and the menu they open takes the mod screen's place (killer560, 2026-11-26: "no they should close the menus"); LeapManager shows the leap menu instead of hiding it then. Queue Leap and the swap key stay on his own right click and key. Route editors (AutoRoutesEditScreen, Ap3EditScreen) still hold their own feature, so a half-edited node never fires.

## Testing automation

- Idle automation cost is invisible to 95-perf-features, which never switches automation on (`PerfBench.NEVER_ON`):
  measure it with testkit 95-perf-autoidle (fps-auto-1015). The biggest find there: Secret Aura's in-range cube asked the
  done-set first, and `done.contains(pos.asLong())` boxes a Long, so every block of the ~2,000-block cube cost 16 B every
  tick (32.9 KB/tick idle in the sim's Entrance) before any block was read. Read the block, drop what `classify` can never
  answer for, then box. The chunk-section palette prefilter alone did not help: a room's sections almost always hold a
  decorative skull.
- **The testkit finds Auto Routes events by log substrings, so a new log line must not reuse their wording.** The first
  `[AutoRoutes] trace` start line said "await secret 1", which is how 96-ar-crypt finds AwaitEvents' count line, and its
  order check failed on a logging-only change. The trace writes "1 secret"; grep the testkit before wording a line.
- **A test's "player click" must be a real click, or experimental Grim flags the test (brksec-1105).** 1018-breaker-secrets-on
  drew NoSwingBreak* and RotationBreak* post-flying on experimental GrimAC: the dig was the TEST calling
  `gameMode.startDestroyBlock` from a client task (after the tick's movement packet, no swing, the look off the block); the
  mod's breaker guard and Zero Ping hook send nothing. A case standing in for the attack key turns the camera onto the block,
  waits two ticks so the server hears the look, checks `mc.hitResult` is the block, then `pressKey(o -> o.keyAttack)`, so
  vanilla's startAttack digs and swings. Before hunting a flag in the mod, check who sent the packet.

## Auto Clear kill speed (autoclear-speed-1020)

Measured with testkit 1020-sim-ac-speed (whole sim floors, the sim's live mobs, Auto Clear alone with the Spirit Sceptre
and AOTV) and the `[AutoClear] room time:` / `trip time:` lines (`autoclear/RoomClock`), which every real run logs too.
- **A trip's price must come from trips.** The straight distance over the 56-block hop range is one warp for any in-room
  trip, so every trip was "~7 ticks (1 warp)"; Hypixel's took 12.7 at 2.1 warps (his study). `warpsTo` (one only when a
  sneaking look lands on the block) and `livemap/autoclear/TripPrice` price them now. Counting a trusted bat
  as its launch alone was wrong: the room's last bats are waited for whole (bat waits 404 vs 206).
- **Plan on the reach that is worth having, not the full reach.** Stand blocks a straight bat reaches from 24 blocks gave
  fewer trips but 20-block flights at 1.02 b/t, slower than a 6-tick trip and the shot down (firing 928, bat waits 532).
  `usefulBatRange()` is the distance a bat covers in a one-warp trip plus the shot: ~10 in the sim, ~17 on Hypixel's trips.
- **A bat aim must hold, and must hit something.** The sim's bats leave the look by up to 0.06 an axis, so a 20-block shot
  at a lone mob passes it and flies on; and an aim that meets nothing within 24 was called a burst "in the air at 24", where
  the sim's bat flies on to ~29.6. `batImpactOrAir` and `batAimHolds` (3 degrees either way) refuse both. A bat that missed
  (tag unchanged) is not "too weak": it no longer throws away the one-bat trust.
- **A fresh press is not bound by the held use's 4 ticks** (`handleKeybinds`: `consumeClick` -> `startUseItem` with no
  `rightClickDelay` check, javap 26.1.2). Presses every 2 ticks: GrimAC clean (62-argrim-1020-acbat, 259 uses in 600 ticks).
- Waits a player does not pay: the body-release tick before a trip, the swap tick after it, the planner for a block one
  look lands on (`ClearExecutor.etherDirectFast`: 3 ticks against 6-8), 30-tick roam looks, standing in a room until the map
  checks it after the last kill, and waiting for trusted bats in flight (standalone runs only). The turn tick before a use
  and the wait for the landing's answer stay.
- Sim floor 1 of `killer560s-mod-logs/acs/codes-stuck.txt` (Tomioka) leaves a stand block with no etherwarp out: the base
  jar gave up 10 rooms there ("no etherwarp path (4 tries)", every one from the same spot); the new plan does not stand there.

## Key rooms (autoclear-keys-1020)

The sim side (`SimKeyRoom`) is in [SIM-SECRETS.md](SIM-SECRETS.md).
- **The room in front of a shut wither door holds its key, and an insta clear loses it** (killer560). The tracker's
  evidence (insta-clear.json, 2026-10-20): etherwarp into an UNDISCOVERED room insta clears 13 of 15, UNOPENED 15 of 74,
  DISCOVERED 1 of 75; the five walk-in "insta" clears flipped 3.6-12.5 s later (kills), every real one in 150-900 ms. So
  `autoclear/KeyRooms` rooms are walked into, never warped into, until entered. Testkit 1020-sim-ac-keyroom (with a
  control that turns the rule off and must lose the key).
- **When "entered" comes from the map** (keyroom-walkin-1228, 118 recorded sessions): the map shows the room behind a wither
  door as discovered 0-11 ticks after the "opened a WITHER door!" line (median 5, all 1,038 opens), about 10 ticks before the
  door's blocks are gone (900 of 901). The Entrance's neighbor shows with the map itself (median 0 ticks, p90 6, 1,405
  runs). Of 1,391 warps into a key room the map showed, 0 were insta cleared within 1.2 s; so on Hypixel he warps in, and
  walked in only 8 times (the map late). The sim had no map state and walked into every key room, about 13 ticks each that he
  never loses: `SimKeyRoom.shown` now answers for the map. A walk in ends the tick the map shows the room. A warp into a room
  the map does not show yet has no key room recording, so it stays forbidden. Testkit 1228-sim-ac-keyroom-shown, -shownwalk.
- A trip that moves him after a door trip finished must clear `doorTripDone`: a key that dropped after he reached the
  door sent him off for it, and back at the door `openDoor` read "arrived" and stopped "out of reach from where the map
  put you".
- In the sim a wither-door click with an ability item in hand went to `SimAbilities` (a Wither Impact into the door) before
  `SimDoors`; the door now takes the click in an earlier phase and the ability skips door blocks.

- Auto Fairy Souls on the REAL hub (fairyhub-1105, testkit 1105-fairy-hub on the owner's private capture): the HUB
  graph has edges no walk can take - a 7-block straight-up edge at 13,80,-64 with nothing to climb (soul 28), a 1.5-block
  step into the Rabbit cave's doorway at 68,62,-6 (soul 7), vines that start 2 blocks over the floor at -68,72,-70 and are
  reached only by jumping from the top slab beside them (soul 26). A failure ON the route (or beside the soul) now skips the
  soul at once: a /warp walked the same route and failed the same way, 30-40 s a soul. Only a fall off the route warps.
  Graph points sit 1.5 over the feet (`NavigationManager.centre` of a node one block above the floor), and a path planned at
  the foot of a climb starts at its top (the shortcut drops the first node): `distanceSqToRoute` counts that leg too.
- Clicking a soul from a ladder (soul 48's hut, 97,70-75,-28): with no key down he slid out of reach while the look turned,
  four approaches in a row, then gave up. The runner holds sneak on a ladder while it clicks (vanilla stops the slide).
- After a /warp the rescue budget starts over: the 8 ways back spent before it failed the walk back 3 s after landing.

## Blink, Inventory Walk, Zero Ping Etherwarp and Zero Ping Chain (blink-1025)
- GrimAC TimerLimit caps a packet hold at about 1.1 s: the timer balance may fall at most ping-abuse-limit-threshold
  (1000 ms) + TimerA drift (120 ms) behind real time, and every held tick the burst brings back is 50 ms. Measured: 22
  ticks clean every time (walking, standing, 100 ms), 23 = one TimerLimit every time. It is a cap, not a pool: the
  release gives it all back, back-to-back 22-tick holds are clean (testkit 1025-blink-sweep-*, 1025-blink-pulse-max).
  Grim TickTimer requires a tick-end before every flying packet, so dropping or reshaping tick-ends is no way round it.
- A sword hit is `ServerboundAttackPacket` since 26.1 (javap 26.1.2 and 26.2: `MultiPlayerGameMode.attack` sends it);
  `ServerboundInteractPacket` is only the entity right click. Code that looks for hits by Interact misses them all - Blink
  did; `autoroutes/mixin/RightClickSendMixin` still counts actions that way (not changed).
- What a held burst breaks on Grim: two hits in one burst = Hitboxes (the server applied the first hit, then judged the
  next); a dig start and finish together = FastBreak (diff), a held finish just before a live next start = FastBreak
  (delay); a bow draw start and release together fire nothing. Blink sends hits, every dig edge and charged-use edges live.
- GrimAC MultiActionsC flags a container click while the server has a movement key in his last input, a sprint or a
  sneak. Inventory Walk holds such a click until a still tick has reached the server (Stop To Click).
- GrimAC 2.3.74's classes that read a container click (javap, doc-invsort-1101): MultiActionsC, PacketOrderA and K,
  BadPacketsP, CrashD/F, Post. PacketOrderA (a pickup and a shift-click in one tick) has `isApplicable` = client version
  1.12.2 or older, so it never judges a 26.x client; none of them counts clicks per tick. The Inventory Sorter's Instant
  sends a whole plan in one tick for that reason, behind the same still-input wait as every click.
- MultiActionsD is the same check on the menu CLOSE packet (javap 2.3.74), and GrimAC 2.3.74 has no InventoryA-D: MultiActions
  C/D and PacketOrder are its inventory checks. Both cancel the packet they flag, so a flagged click is never applied and
  the item snaps back. Until campaign-invwalk-1027 every close made while walking with Inventory Walk drew D, a click the
  frame a menu opened (before the feature's tick saw the screen) and clicks + close in one frame drew C and D, and with a
  Blink hold running every click drew C: Blink sends menu clicks live, so the server judged them on the moving input it
  had before the hold (testkit 1027-iw-*, shipped jar 3011406a). Fix: closes and button clicks are held with the clicks,
  in order; a held packet forces an all-keys-up input that tick (`invwalk/mixin/InventoryWalkInputMixin`, priority 2000,
  after every automation's input mixin); "still" is judged on what LEFT the connection (`InventoryWalkFeature.noteLeft`
  from Blink's send hook); during a hold the clicks join the hold behind the still tick (`BlinkFeature.clicksJoinHold`).
  Test helpers that close a menu with `setScreen(null)` send no close packet at all - `onClose()` does, as Escape does.
- Hypixel's "Bad client inventory move." limbo is movement after a click in his OWN inventory (window 0) with no close of
  window 0 since, worst with an item on the server's cursor (invwalk-1105; his 26.3 log 2026-11-05 23:14:34: a held pick-up
  of slot 40 went out, he walked 3 ticks later carrying it; 23:15:54: two pick-ups and a swap sent standing, then walking with
  the inventory still open). GrimAC does not flag it, so only his log shows it. Fix (vanilla's own shape): in window 0 the
  pick-up stays unsent while he walks carrying the item; the put-down sends one keyless tick, the clicks, then
  `ServerboundContainerClosePacket(0)`, so the server never has a window-0 click unclosed while he moves. Server menus keep the
  plain still-tick hold and are never closed; the SkyBlock Menu star is excluded, and the craft grid must be empty. Testkit
  1105-iw-carry fails on f76d17ccc (the old jar stops him while carrying).
- Carry In Chests (iwbypass-1108, cheat, default OFF) gives server STORAGE menus the same carry: chest, large chest, ender
  chest, barrel by title, and Hypixel Ender Chest pages / backpacks below their top row (buttons). The clicks then take the
  full stop and no close (a close would shut the menu). Every other server menu is buttons and keeps the plain hold. Two
  faults the 1105 carry had: (a) only a CLOSE flushed the waiting pick-up, so a put-down that could not wait (into the craft
  grid, which then is not empty) reached the server AHEAD of its pick-up; now any other click, button or close sends the
  carried clicks first, in order. (b) If the client cursor goes empty while clicks wait (a server resync, a new or closed
  menu), the server has reset it, so the waiting clicks are dropped, never sent later. Vanilla applies a click locally before
  sending it, so `containerMenu.getCarried()` at send time is already the state after the click. Testkit 1108-iw-chestcarry.
  Same-tick (1108-iw-chestcarry-sametick, clean on default and experimental Grim at every latency): his container click and
  hotbar swap with the chest open, and his right click / attack after Escape, each share a server tick with the replayed clicks
  (his click made while the replay is held joins the batch behind it). A use or attack pushed through `gameMode` while a
  container screen is open is not a player action (the screen takes the mouse) and flags by itself (MultiActionsC; Post when
  sent after the move at END), so a screen feature's same-tick rows put his world clicks after the close through vanilla's
  keybinds (SameTick USE_KEY / ATTACK).
- Inventory Walk's Look Key turns the view through `MouseHandler.turnPlayer` from a HEAD inject on `onMove` (26.3
  `(JDDDD)V`, 26.2 `(JDD)V`: read x/y with MixinExtras `@Local(argsOnly = true, ordinal = 0/1)`, which both share), then
  warps the cursor back to `xpos/ypos` so the menu sees no move (26.3 is SDL: `SDL_WarpMouseInWindow`; 26.2 GLFW
  `glfwSetCursorPos`; both in `compat/McWindow.warpCursor`). Reading the cursor from GLFW/SDL instead would miss the
  testkit's synthetic moves. Testkit 1105-iw-look (same-tick shift-click, close, walking click).
- Two item uses in one client tick with DIFFERENT looks are BadPacketsJ: each use must carry a rotation that tick's single
  movement packet reports (javap 2.3.74: a use whose yaw/pitch differs from the tick's previous use flags, and at the tick
  packet the uses' look must equal the movement packet's). Uses at the SAME look are clean in any number: a vanilla client
  sends them itself (`Minecraft.handleKeybinds`: `while (keyUse.consumeClick()) startUseItem()`, two clicks inside 50 ms).
  So differently aimed warps (Auto Routes' nodes) go one per client tick (or several per SERVER tick through Blink The
  Chain), while same-look warps can go N in one tick: ZPEW Warps Per Tick, testkit 1027-zpewmt-* (2, 3, 5, 10 and 20 in a
  tick, 0-300 ms, 26.1.2 and 26.2, GrimAC clean; the server casts each from the previous landing).
- Different looks in ONE real tick (owner 2026-10-27, testkit 1027-zpewlk-*, javap GrimAC 2.3.74): every look needs its own
  tick packet, and only a whole extra client tick will do. BadPacketsJ resets at each tick packet and compares the last
  use's look with that packet's UPDATED look (`canSkipTicks` is false for 1.21.2+ clients, so no lastYaw fallback): the
  order is use, then the tick packet reporting its look. Measured: the shape (n uses at n looks, nothing between) =
  BadPacketsJ; look packet BEFORE each use (a 1.8 server's way) = BadPacketsJ + TickTimer; use then a look-only packet =
  TickTimer (a flying needs a tick-end before it) and Timer/TimerLimit (each tick packet is +50 ms on the timer balance,
  whose floor is the last answered ping - 120 ms, so the headroom is about a ping plus 120 ms and does not come back while
  the client ticks normally). The 1.17 duplicate-packet exemption is for 1.17-1.20 clients only. What works is Blink
  Charge's bank: `BlinkCharge.spendTick` runs a whole tick (use, his movement tick with the body at that look, tick-end)
  per extra look - Auto Routes' Charged Chain and ZPEW Aimed Warps. It needs the campaign-blink-1027 fixes (a teleport's
  confirm held behind its ping answer): on 3011406a the same burst drew AimDuplicateLook, GroundSpoof, Simulation and
  TickTimer at every landing. Spend only while `BlinkCharge.shotCovered()` (a burst right after a kept teleport drew
  TimerLimit), and turn the first look from the yaw that last went ON THE WIRE (Charge keeps turn-only ticks off it, so
  the running yaw can be a whole turn away; a look jump over 320 is AimModulo360). The test's first path, a square
  (+x, +z, -x, -z, +x), spun the client a full 360 between two ticks and drew AimModulo360 with or without the burst.
- Differently aimed warps in one tick WITHOUT the Blink bank cannot be made clean (mwnoblink-1110, testkit 1110-zpewnb-*,
  26.3 cheat, 2026-11-11). Each extra look ran as a whole unbanked tick (use, his movement tick at that look, tick-end;
  `BlinkCharge.runUnbankedTick`), all uses in ONE client tick on the wire. After a 700 ms client freeze (ticks dropped, so
  Timer's floor gives back its allowance) a burst of 2-4 looks was clean on default and experimental Grim, but the
  allowance (about a ping plus 120 ms, 2-3 extra tick packets) does not come back while the client ticks normally: at
  0 ms and 50 ms the 3rd or 4th back-to-back burst drew Timer, TimerLimit and BadPacketsJ (Timer drops the flying, so J
  then sees the wrong look), and experimental Grim flagged a 4-look burst even fresh at 0 ms. At 150 ms every shape was
  clean. So the only room is lag the player already had; a reliable feature needs a bank, which is Blink Charge. Not built.
- A spent tick must put its look on the wire itself when vanilla will not (zpew263-1101, 2026-11-01). Vanilla's
  sendPosition reports a look only when it differs from the last one IT sent, and a banked tick's turn never reached the
  server, so a burst whose first look equals the client's last "sent" look sent USE then the tick-end alone, and GrimAC
  compared the use with the pre-turn look: one BadPacketsJ per burst (wire trace, 1027-zpewlk-0, 2 of 2 runs on 26.2,
  sometimes 26.3). `BlinkCharge.spendTick` now sends a Rot when the wire look (RETURN of Connection.send) differs from his
  look - never when it matches (AimDuplicateLook). On 26.3 the spent tick also needs `McCompat.sendPlayerChanges` (26.3
  sends his move from Minecraft.tick); without it every spent tick after the first flagged (flags = n - 2, W-2).
- RouteExecutor assumed one warp in flight (one `warpLanding`, one `teleportPacketSeen`). Zero Ping Chain keeps a queue
  of predicted landings (`inFlight`), reads `feet(player)` instead of `player.position()` while it is non-empty, and
  matches each server packet against the queue; a packet that matches an older entry confirms it and every older one.
  The in-flight cap must sit inside Blink's 22 ticks or a blinked chain stalls until Blink's own limit releases it.
- A chain under Blink Charge waited about 1 s per warp (mapchain-1110, his 26.3 log: 14 teleport holds of 1027-1088 ms):
  Charge held each confirm and everything after it ~1 s (`tpSegs`) whenever the oldest held answer no longer covered the
  bank. Gone since blinktp-1111 (next entry): no teleport holds anything any more, chain or not.
- Blink at a server teleport (blinktp-1111). Charge: every waiting ping answer goes at once, oldest first, back to back,
  then the confirm, then vanilla's landing move, all live (`BlinkCharge.confirmTeleportLocked`); answers to later pings
  wait their normal delay; no move or click is ever held; the tick of the confirm and the two after a MOVING one are not banked (settle ticks, below). The bank
  is cut to what the batch covers: GrimAC's Timer moves its lag floor only on the FIRST answer after a tick packet
  (Timer.onPrePredictionPacketReceive, `hasGottenMovementAfterTransaction`), so in a back-to-back batch the floor lands on
  the OLDEST answer and the landing move (a tick packet) holds the balance up to it (`limitFallBehind`, 120 ms drift).
  Covered ticks = floor((oldest age + 120) / 50) - 1: a ~1 s charge keeps all 20 and a shot can fire the next tick; warps
  100 ms apart keep ~3, 300 ms apart ~8. Keeping more through a fast chain is not possible: the batch's oldest answer IS the
  time since the last batch, and anything beyond it drew Timer (1027-ap3-blink-leap-route, x31). Hold: at a teleport the
  queue goes out in order (its newest answer is the teleport's ping's), the confirm and landing pass (`passTeleport`), and
  the hold restarts from the landing (Hold Ticks from zero, refusal spot = the landing). With Chat Messages on Charge says
  "teleport kept N of M tick(s)" when a teleport cut the bank. Testkit 1111-blinktp-*.
  The "never shows my blink running out" half: Charged Chain lived only in Auto Routes; the Interactive Map's
  ClearExecutor sent one hop a tick (MAX_LEAD 6). It now spends banked ticks (`spendTick` per hop, lead up to 21, only
  while `shotCovered()`) and honors Blink The Chain. Testkit 62-argrim-1110-mapchain-charged/-nobank/-same-*,
  62-argrim-1110-archain-nohold (wire: uses in one 50 ms window, bank drop, no holds, default and experimental Grim).
- Kept-teleport flags are bugs (blinkkept-1111, killer560 2026-11-11: "if it is flagging i would rather you fix it"). Every
  testkit case that once accepted them (Rows.addKept/KEPT, runExpectingFlags for 1025-blink-charge-warp/-inplace/-rapid,
  1026-blink-setback-shot/-dimension-charge, 1026-ap3-blink-leap, 62-argrim-1025-chargechain, 1027-blink-c-keep-delay rows)
  now fails on any GrimAC line, and since blinkkept-1222 so do the last ones that recorded, hid or filtered one
  (1026-blink-setback-variants, 1027-zpewlk-*, 1102-zpew-ecancel), default and experimental checks. They prove the kept
  teleport on the wire: its confirm right behind a second of held answers, then the whole bank at once. The only flag left
  on blinktp's model was Simulation .10 decaying x8 in 1026-blink-setback-shot: a shot set back while he still had speed,
  banked from the confirm on, so GrimAC's first move after the teleport was the next shot's sprinting one. Two settle ticks
  after a MOVING teleport (they go out, not banked) had fixed exactly this on 2026-11-01 (55a52546d) and blinktp dropped
  them; they are back. Where the bank cannot be kept it is cut, never flagged: warps a tick apart (1025-blink-charge-rapid),
  a second teleport ~150 ms after a leap (1027-ap3-blink-leap-route, the lane's own tp). On 26.3 no landing move follows the
  confirm at once (WireCapture: the next move went 2-100 ms later, when he next moved; in a Hold, none within the case's
  capture), so the 1111-blinktp wire checks judge only that each confirm sits right behind an answer. The testkit's freeze
  watch killed whole runs under load (the lockstep parks the render thread while a case's server starts):
  TESTKIT_HUNG_SECONDS=240 for long Blink runs.
- The testkit's PacketTrace hooks `Connection.send` as Blink does, so with Blink holding it counts a held packet when
  made and again on release; judge blinked runs by the mod's log and the server's counters.
- Grim's lag anchor (Timer/TimerLimit `lastMovementPlayerClock`, javap 2.3.74) is the send time of the last ping the
  client had answered when its next counted tick arrived. Answered live, any tick sent while banking (an action, or a
  normal one once the bank is full) moved it to the present and the bank was gone: Blink Charge's first run flagged
  Timer on every shot. Charge answers every ping a steady 1050 ms late, so the anchor is always a second old and
  TimerLimit's own floor (real time - 1120 ms) binds - a full bank whatever happens meanwhile. Answers must never be
  reordered against a teleport confirm (Grim then drops every move after it) or against a hold's queue
  (TransactionOrder): flush the waiting ones first. Grim counts one tick per client tick (the flying, else the
  tick-end); a flying confirming a teleport is not counted. Nothing else resets the balance (testkit 1025-blink-charge*).
- Rework (blink-rework-1025, 2026-10-26), measured on GrimAC 2.3.74 with nothing released early: one sword hit, two
  swings (only the first did damage: both reach the server in the same tick and the second lands in hurt time), one stone
  block mined start to finish, towering with cobblestone and five bow shots, each inside a 20-tick hold, were all CLEAN
  (testkit 1025-blink-hold-hit-1/-2, -hold-dig, -place, -bow; frozen dummy). The Hitboxes/FastBreak above were with the
  old 22-tick holds and a moving target; re-measure before relying on either.
- A banked Charge tick drops its move, and when that move was a turn of the camera vanilla never reports the look again
  (it counts it as sent). The next shot then ran every tick with the server on the old look: GrimAC Simulation 0.13-0.34
  on all 20 ticks after a 180 turn. `BlinkCharge` now owes the look and puts it on the next move sent (testkit 1025-blink-charge).
- Releasing a hold with its moves and tick-ends dropped (the old refusal and world-change path) leaves a held sprint
  command after his last flying with a ping answer behind it and no flying between: GrimAC Post "entity action" (Post
  flags a post packet followed by a transaction answer while a flying is the last tick packet). Release everything, in order.
- An in-place server teleport while charging (Hypixel's re-sync) keeps the bank by design (killer560, 2026-10-25), but on
  GrimAC its confirm then reaches the server before the answer to the ping GrimAC sent with the teleport (answers wait
  990 ms): GroundSpoof, BadPacketsN, AimDuplicateLook, TickTimer, and the next shot was set back (testkit
  1025-blink-charge-inplace). Answering early resets the lag anchor and the bank with it. OPEN: his call.
- A menu click while the server still has him sneaking or moving is MultiActionsC and GrimAC drops the click. During a
  hold the click goes out live but the input change (stopping the sneak) is held, so stop sneaking before the hold.
- Testkit: a Session class (`62-argrim-session`) runs only if a -Scenario part contains the session's own name; run
  single cases with `-Scenario '62-argrim-session+,<case>,<case>'`.
- Stress pass (blink-stress, 2026-10-26, testkit 1026-blink-*, GrimAC 2.3.74, 26.1.2 and 26.2): every Hold Ticks and Charge
  Ticks 1-20 (both Charge modes), key mashing, both keys at once, switching off mid-hold/charge/armed, chest/chat/pause/
  inventory screens, ice, soul sand, slabs, stairs, water, ladders, cobwebs, sneaking, edges, walls, Speed/Slowness/Jump
  Boost, pearls, AOTV, Hyperion, chained etherwarps, LCEW+ZPEW, eating, bow, place/dig/lever/chest, death, leave/kick and
  rejoin, dimension change, 0-300 ms, a 2.5 s frozen client, 250 back-to-back holds, 120 shots, 10 minutes charging: all
  clean once the fixes below went in.
- A released hold went back through Charge's send hook when Charge was on (holding off = Charge's turn), so its tick-ends
  could be banked and their moves dropped, and its ping answers queued behind newer traffic. The burst is sent by one
  thread with a marker that skips Charge (`BlinkFeature.releasingThread`). Likewise a banked turn's owed look must ride the
  next move whether or not a hold is on (`BlinkCharge.carryOwedLook`, called first in `BlinkFeature.onSend`).
- A Charge shot fired the moment the bank refilled after a moving teleport (~1.04 s after the confirm) drew Simulation
  0.10 decaying over 8 ticks (ground friction) and was set back; 60 ticks later it was clean, and a tp right after a shot is
  clean. Banking now waits the answer delay + 150 ms after a moving confirm. Answering pings live for 250 ms after the
  confirm instead did not fix it and drew Timer on back-to-back warps (reverted, 0c634e76).
- The harness's two-way LagSpike (1.5 s) draws GrimAC TimerLimit with Blink OFF (8 flags, 1026-blink-controls); with a hold
  14, while charging 29 and the next shot is set back. A frozen client (render thread asleep 2.5 s) is clean in all cases.
- A Hold key down when the world goes (leave, kick, death screen) must latch: the no-world tick path reset `keyWasDown`
  and the latch, so a rejoin with the key still down started a hold during the join (1026-blink-disconnect). The login
  packet of the rejoin must not clear that latch either (`onWorldChange` does so only while the key was down in the world
  he leaves over the same connection): it did for eight weeks, and the case read its count after the join, too late to see it.
- A setback right after a shot is told from a warp by where it puts him: back within 0.75 of the shot's start is "SHOT SET
  BACK" (logged and reported); the watch is cleared on a world change, or the next world's join position reads as one.
- OWNER DECISION (killer560, 2026-10-27, final, not a setting): "the blink should always be saved through leaps and
  teleports and stuff like that"; "it should never drop blink if possible except if i release it". Charge keeps its bank
  through every server teleport (answers stay on their steady delay, no flush, no post-teleport pause - the 2026-10-26
  settle pause and the flush on a moving confirm are gone), respawns and dimension changes, configuration phases (answers
  sent first), a hold starting, the Skyblock gate, screens and AP3 stopping. Until campaign-blink-1027 GrimAC flagged and
  ignored everything after a kept teleport; the confirm then waited behind its ping's answer (next entry), and since
  blinktp-1111 the answers go at once with the confirm behind them and the bank is cut to what they cover (above).
  Do not revert. Impossible to keep: a hold's packets across a world change (old-world moves), anything across a disconnect.
- What keeping the bank cost on GrimAC until campaign-blink-1027 (blink-keep-1027, testkit 1026-blink-keep-warp,
  1026-ap3-blink-leap, 1027-blink-c-keep-delay): Simulation = the teleport's distance, GroundSpoof, TickTimer, BadPacketsN and
  AimDuplicateLook (one per kept teleport, 12 for Charged Chain's 12), and then GrimAC IGNORED EVERY MOVE until the next
  teleport - not just the next shot: a walk 20 or 100 ticks after a kept teleport and shots 2-200 ticks after it never moved
  him on the server (client and server 6 blocks apart), in place or moving. Cause (javap SetbackTeleportUtil.checkTeleportQueue,
  2.3.74): GrimAC takes a flying as the teleport only while its last received transaction is EXACTLY the one it sent before
  the teleport; earlier it waits, later it flags BadPacketsN and keeps a setback pending. Charge sent the confirm a second
  before that answer. Fix (campaign-blink-1027, `BlinkCharge.tpSegs`): the confirm and everything after it wait right behind
  that answer (the newest one waiting when the confirm is made; one segment per teleport, so a chain's confirms each follow
  their own answer), menu clicks still go live, and the bank is kept. Result: the teleport, a walk after it and Charged Chain
  (12 warps) are clean, and a shot 40+ ticks after a moving teleport (60+ after an in-place one) lands clean. Inside ~1.5 s
  the shot is partly set back with TimerLimit: the held second plus the bank exceed GrimAC's ~1.1 s lag allowance, and the
  ticks he moved in during the hold are backed again on the next still ticks (`unbacked`). Releasing the confirm behind the
  FIRST answer after it instead (v3 of the campaign) is BadPacketsN on every teleport. Dropping still ticks inside the hold
  (v6) made the early shots worse (Simulation 0.10 decaying, fully set back): reverted.
- A menu click or close during a teleport hold (campaign-blink-1027): live, it reached GrimAC with the moving or sneaking
  input from before the teleport (the new input waits in the hold) and MultiActionsC cancelled it (1025-blink-charge-rapid:
  the first click after three sneaking warps never arrived); held, it would be a second late. Now it goes at once when the
  server already has him still, else every waiting answer and everything held go first, in order (each confirm right behind
  its own answer), then the click; the bank is kept and backed again. Same rule as Inventory Walk's clicks in a Hold
  (campaign-invwalk-1027, `InventoryWalkFeature.serverHasStillInput`).
- A Hold key down across a world change started its new hold on the new world's first tick, holding the spawn teleport's
  confirm: GrimAC Simulation 0.03-0.065 on 19-20 ticks (1026-blink-death (a), on 3011406a too). The new hold now waits for
  the spawn teleport (`BlinkFeature.spawnWaitTicks`, at most 40 ticks) and then for him to stand on the ground: he spawns 0.1
  above it, and a hold over that drop drew Simulation 0.029 decaying in 1 run of 2 on 26.2 (`spawnSettle`, at most 60 ticks).
- A server teleport that lands while he is sprinting draws GrimAC Simulation 0.196 with Blink idle (1027-blink-c-tpsprint,
  Charge off, 26.1.2 3 of 6 rows, 26.2 4 of 6; the same rate with Charge on). GrimAC's, not Blink's; compare against that control.
- A SNEAKING step on the first tick after a server teleport draws GrimAC 2.3.74 Simulation .013062 on 26.3, every time, both
  configs, with plain vanilla keys (62-argrim-1125-tp-walk-control: sneak+W or W+A on tick 0 flags; walking, or sneaking a tick
  later, never). 26.3's accept_teleportation carries the position and no PosRot follows it (javap of handleMovePlayer). Auto
  Routes' step back onto a warp spot hit it when a tp landed while node #1 waited for the sneak (62-argrim-1125-tp-armed), so
  `RouteExecutor.stepOntoWarpSpot` presses no movement key until TP_STEP_WAIT_TICKS after a position packet that moved him.
  The zpew-map / imwarp-run flags on origin came from the cases themselves: a run before them left him ON the route's START
  node, so the route's load fired it and the case's tp broke it off; caseMapWarp now tps him off before writing the route.
- A no-chain spot that recovers to another no-chain spot looped Dungeons Autopilot forever (62-argrim-1016-autosecret-key
  "still running", mostly under load, when the route's pickup was missed): `arrived(RECOVER)` cleared the target's trip
  failures, so MAX_TRIP_FAILURES was never reached. A recovery arrival keeps the count (argrim-origin-fails-1125).
- Charge's answer delay followed the cap (50 x Charge Ticks - 10 ms), so a bank kept when Charge Ticks was lowered (owner:
  the bank is kept) was bigger than what that delay lets GrimAC cover: with Charge Ticks 2 and 17 banked the delay was 90 ms
  and the shot drew Timer however long he stood (1027-blink-c-mixed). The delay now covers max(cap, banked).
- OWNER DECISION (killer560, 2026-10-27, after his p3sim field test "if I teleport to someone up there (a leap) that's when it
  tends to fail"): after a kept teleport fire the kept bank on the first tick the server will accept it, automatically,
  never dropping it. `BlinkCharge.shoot` defers a shot while the bank is not covered (a teleport confirm held behind its
  answer, a Blink hold running, or ticks sent since not backed again) and fires it the tick it is (`covered()`, logged; at
  most 3 s); AP3's Blink Release holds on its node meanwhile and finishes the tick the bank is covered, so the shot runs
  along the next node. Measured on GrimAC 2.3.74 (1027-ap3-blink-leap-now/-10): released at the leap the shot waited 1.95 s,
  10 ticks after it 1.51 s, both landed the full 5.39 blocks, clean; on c9521191 both were set back (TimerLimit). The wait
  needed him still. SUPERSEDED (blink-fastcover-1027): the floor is NOT the teleport's ping. GrimAC's Timer moves its floor
  (`lastMovementPlayerClock`) only on the FIRST transaction answer after a move packet (`Timer.onPrePredictionPacketReceive`,
  `hasGottenMovementAfterTransaction`), to the newest answered ping's send time at that moment. So at a teleport every waiting
  answer up to the teleport's ping goes back to back, the confirm right behind (GrimAC needs exactly that answer last:
  `SetbackTeleportUtil.checkTeleportQueue`), and the floor lands on the OLDEST withheld ping: the cover survives the leap and
  the shot waits one tick (40-54 ms, clean at 0-300 ms, 26.1.2 and 26.2). The cover kept is that oldest answer's age, so a
  second teleport right after the first (only young answers left) cannot keep it: that one takes the old hold. Backing the
  shortfall on still ticks right after the confirm drew Simulation on the shot (fc3). `TimerLimit.limitFallBehind` also caps
  the floor at now - 1000 ms (`limitAbuseOverPing`), which is why a bank is 20 ticks at most. A shot still uncovered after 10 s
  is not fired (bank kept, logged). Tried and reverted: skipping his physics through the hold so its ticks cost nothing (the first ticks
  after still drew Simulation 0.025 decaying, even with input changes carried to the next sent tick).
- p3sim runs GrimAC (it has /grimac; "/grim alerts" works for him) and sends about 4 pings a server tick, so "2 pings" is not
  a server tick there. His alerts on 2026-10-27 16:54 traced to three Charge causes, each reproduced or read in Grim 2.3.74:
  (1) Post "entity action": a sprint action sent in a BANKED tick sat after his last sent move, and the next answer made
  Post flag it (Post.onPacketReceive: a post packet after a flying, then a valid transaction). Actions now wait for the next
  move that is sent. Not reproduced on the testkit (it needs a tick with no due answer at its start). (2) TimerLimit on the
  post-leap shot: the batch's oldest answer was 907 ms, and 20 ticks plus the firing tick need over 930 ms with Grim's
  120 ms drift; answers now wait 1050 ms (50 B + 50). The margin is thin whatever the delay: TimerLimit never lets
  the floor go back more than 1000 ms + drift (1120 ms with Grim's default 120), and a full bank plus its firing tick
  is 1050 ms, so 70 ms of network jitter is all a 20-tick shot can absorb (1150 ms drew TimerLimit twice at 150 ms).
  (3) Simulation 2.07 decaying x4: a superboom's knockback while the answers were held - Grim predicts a push only once the
  ping it sent after the push is answered. That answer and all before it now go at once (BlinkCharge.onServerPush from
  handleExplosion / handleSetEntityMotion over 0.1 blocks a tick); testkit 1027-blink-c-p3sim (b)/(c): GroundSpoof +
  Simulation 0.5-0.75 before, clean after. (4) Simulation .001-.7 where Breaker Aura mined the wall
  he walked through inside a shot: GrimAC predicts air only for a VANILLA-instant dig (CheckManagerListener.handleDigging:
  BlockBreakSpeed.getBlockDamage >= 1); Hypixel's Dungeon Breaker on stone bricks is server-instant, so GrimAC applies the
  break at the ping after the server's block update - a second later with Charge holding answers. While Charge is on:
  no zero-ping air for a non-instant dig; block updates near him that change collision are held on the client until the
  answer to the ping GrimAC sent just BEFORE the block packet goes (BasePacketWorldReader.handleBlockChange: sendTransaction
  then addRealTimeTask(lastTransactionSent)); marking the ping after it left the client a move behind GrimAC (setback to the
  wall, Simulation .0077 decaying). The answer goes only at a tick start and the change is applied before his physics; a shot pauses
  at a wall Breaker Aura dug that is still there (about 1.3 s at 150 ms) and goes on covered; Breaker Aura never re-digs
  a held block (that drew AirLiquidBreak x108). Answering the block's ping early instead cost the bank its cover (Timer on
  the rest of the shot). The testkit's HxAbilities now emulates the Dungeon Breaker (1027-blink-breaker-walk/-leap/-stand).
  (5) blinkbreaker-1110 (his boss sim, AP3 #38, Multi Break off): while a shot was paused at that wall his ticks ran LIVE,
  so his momentum walked him into the wall still solid on the client and off its ledge; the pause then ended because he
  had dropped out of its 1.6-block box, not because the wall was gone, and the rest of the shot fell 8 blocks into the lava.
  A paused shot now freezes him: aiStep is skipped (Ap3FreezeMixin -> BlinkCharge.takePauseFreeze, nothing written) and
  the tick is withheld uncounted like a reback tick, while the position gap allows (BadPacketsR); ActionGate refuses WORLD
  actions for the WHOLE pause (`shotPaused`), also on a tick that goes out live for the position reminder: a dig there rode
  a look a withheld tick had carried and drew experimental RotationBreak once per shot. The rest of the shot goes on from the same spot and velocity.
  With that deny, the old 1.6-block box made a shot pause for each off-lane block in turn (one dig per pause) and run out of
  time mid-wall, so `pendingWallAhead` counts only held blocks in the box his next two ticks sweep (velocity x2, +0.3 sides).
  Testkit 1110-blink-breaker-gap-walk/-leap/-stand (a one-wide trench before the wall).
  Sprinting into a paused shot, vanilla flipped sprint off and on again across withheld ticks; both flips sat in `preHeld`
  and went out before ONE move, and GrimAC 2.3.74's experimental BadPacketsX (javap: a second sprint or sneak entity
  action with no tick packet since the first) flagged x2 in -leap. A held sprint flip now cancels the opposite one still
  held (`sprintFlip`): the server's sprint state is unchanged, so neither goes.
- The same lag allowance is shared by a hold and the bank: a hold while charging sends the waiting answers (TransactionOrder)
  and its own in its burst, so after it GrimAC covers only ~2 ticks of the kept bank. Before campaign-blink-1027 the shot after
  a kept hold drew Timer/TimerLimit and was half set back however long he waited (the bank was full, so nothing re-banked:
  1027-blink-c-interleave 49/60 rows). Now the bank is kept and the next still ticks are withheld uncounted until it is covered
  again (0/60). A shot fired within the same second as the hold, or inside the hold, cannot be covered (interleave-now 12/16,
  order (e)); that is the allowance, not a bug.
- Charge's "a tick is open" flag must move only on the client's own sends. A tick that is not banked sends its kept move
  from inside the tick-end's hook; counted as the client's, that re-send re-opened the tick, so while he moved with Charge
  on no ping answer was ever sent at a tick start (AP3 blinkcharge 3, then running: 18 answers waiting, the oldest 1660 ms
  at a 140 ms delay; standing still hid it because a banked tick drops the move; at a 990 ms delay the oldest reached 2501 ms
  after a short run, and nothing bounded it). Testkit 1026-ap3-blink-* checks the oldest answer while he runs charged (2026-10-26).
- A feature drives Charge through `BlinkCharge.beginFor(owner, n)` / `shootFor(owner, n)` / `endFor` (AP3's Blink nodes):
  the key is ignored while an owner holds it, `cap()` is the owner's n, and a partial shot leaves the rest banked. The shot
  runs at Blink's START with the input a driver installed at the END before, which is how AP3's release fires along its walk.
- Zero Ping Etherwarp's Works For (2026-10-27) knows a warp's sender only by the marker set around its send:
  `ZpewSource prev = ZeroPingEtherwarp.sending(ZpewSource.X); try { send } finally { ZeroPingEtherwarp.done(prev); }`.
  A new feature that sends an etherwarp use without it is counted as Manual Etherwarps. The map's executor
  (`ClearExecutor.hopSource`) picks Pathfinding, Auto Secret, Auto Clear or Interactive Map from who is running.
- When a feature moves from the cheat build to both, grep the OTHER features for `CHEAT_FEATURES_ENABLED && <it>`: ZPEW's
  move (bc3a43d1) left two such gates, so in a legit jar Overlay From Prediction did nothing and Smooth Teleport glided
  every predicted warp from where he was - the camera jumped back up to 8 blocks and slid forward (fixed 41c51fc5;
  testkit 1027-zpewc-overlay, -smoothtp fail on the shipped 3011406a legit jar and pass after).
- ZPEW measured (zpew campaign 2026-10-27, testkit 1027-zpewc-*): packet for packet the same as a ZPEW-off run, and no
  packet ever sent from a zpew frame; against the testkit's etherwarp every shape it models the same way is exact (error
  0.000, 0/50/150/300 ms, tuners 0-4 to the last block in range and not one past it, falling, jumping, walking, chains
  of 5 and two uses on consecutive ticks - the campaign's "two uses in one tick" case pressed the key twice with
  `pressKey`, which holds each press a tick (ZPEW log: predictions at ticks 1991 and 1992); 1027-zpewmt-* has the real
  same-tick case). When the server refuses a use (an ack and no teleport), the camera goes back
  a tick or two after the ack; only a use it never acks waits out Give Up After (1000 ms default); any position packet
  ends it at once.
- Hypixel ARMS an etherwarp from the shift input at once but CASTS it from the server's pose eye, which crouches only on
  its next player tick (zpew-ideas-1122, his 26.3 logs 11-15..11-22 with the logger mod's [MT] input lines): with the
  sneak sent the tick before the use, 13 of 60 warps landed 1-3 blocks further along the look, and casting from the
  standing 1.62 eye reproduces the server's block in all 21 flat-floor cases (the rest were one block higher on a wall,
  same direction); with the sneak 2+ ticks old about 1 in 100, chained warps 2 in 754. ZPEW now also casts the standing
  eye for such a use and counts that landing as a hit, and any hit off the predicted block recasts the chain behind it
  from the real landing (testkit 1122-zpew-standeye, hx `dungeon.standingEye`). The senders (Auto Clear, Auto Secret,
  Pathfinding: every hop through `ClearExecutor.doInteract`) now aim with the sneak still fresh
  (`ZeroPingEtherwarp.sneakFresh()`, the same one-tick window) from a look that lands on the planned block from BOTH the
  crouched and the standing eye (`RightClick.aimForBothEyes`: the planned look if it does, else the nearest look at a point
  of the block that does; no tick spent, routes never wait), and only when no look holds for both does the hop wait the one
  tick for the sneak to age. Flat floor: a block under ~3 blocks away has such a look, one farther never does (the two
  eyes' hits differ by 28% of the distance), so those hops wait one tick (testkit 1123-hx-standeye-senders-*, hx
  `dungeon.standingEye fresh`). Auto Routes (RouteExecutor, standeye-ar-1123) does the same just before its use: on a sneak 2 ticks old or
  less (`sneakFresh(2)`: a 1-tick window still cast standing in 1 of 4 hx runs) the
  look is `aimForBothEyes` or the warp waits one tick (not in legit mode, which turns the camera). It failed on the 8-block
  start-node warp before (landed 2 blocks past), testkit 62-argrim-1123-standeye*.
  `ClearExecutor.doInteract` (Interactive Map, Autopilot, Auto Clear) re-aims for both eyes on `sneakFresh(2)` too since
  autopilot-warp-offaim-1125, but waits only on `sneakFresh()`: a wait two ticks after the sneak cost Auto Clear 28 room
  ticks a floor (1124-sim-ac-presneak 409 -> 437) for a miss about 1 in 100 such hops shows. With 1 tick only, his 11-25 15:32:40 warp 2 (sent 2 ticks after the sneak, crouched-only aim)
  landed exactly one standing-eye block past its aim, and 15:31:09 warp 2 (server stalled ~120 ms, so sneak and both uses
  reached it together) never landed, so warp 3 went from warp 1's spot and put him 26.6 blocks off the plan. The trip
  replans from the corrected spot each time and arrives. Read such misses on the wire with loggerq (`out input [ sneak]`,
  `use_item`, `in pos`, counting `ClientTickEnd` between them). Testkit 1125-hx-standeye-twotick* (hx standingEye `ticks`).
- A correction drops a queue whose later warps are already sent; their landings still come, in order, before any landing
  of the next queue. `ClearExecutor` counts them (`strayWarps`, ~2 s plus any stall) and until autopilot-warp-stray-1125
  honored them only while planning: his 11-25 15:39:11 replan started at once, the dropped queue's warp 3 landed before
  the replan sent anything, and it was reported as a second correction (alarm, chat, Autopilot's line). Now, in a running
  queue with none of its own landings matched yet, such a landing is the dropped queue's: no correction and no count; the
  queue carries on from there when its first warp has not gone yet or went from that spot, else its goal is planned
  again quietly. The first matched landing ends the strays. Testkit 1125-hx-stray-landing.
- A queue's FIRST hop has no landing in flight, so the server casts it from `RightClick.heardFeet` (the last movement
  packet), not from the spot it was planned from. His 11-25 15:40:19 press came while falling 1.3 blocks a tick: planned
  from y 62.75, cast from 60.09 the tick after the sneak, and none of six warps landed (hops 2-6 then went from the ground
  with looks planned from landings that never came). Hypixel does cast airborne etherwarps (287 of 379 that day landed),
  so the fix is the aim's origin: `doInteract` aims the first hop again from the heard feet when they are over 0.01 off
  (no tick spent); with no ray from there a block or more off, it plans the goal again quietly. But a server teleport
  before the first use (an unjudged position packet, no stray due) is a correction: the use waits for that tick's
  checkLandings, or the quiet re-aim swallows it (testkit 131 'correction' failed that way). Testkit 1125-hx-airborne-start*.
- A shot replays banked ticks inside one real tick, so a feature that steers him per tick must run inside it: a 20-tick AP3
  release on the keys chosen at the END before ran him 18.75 blocks straight off S2's platform (Mod Only Test log
  2026-10-27 00:15:34). `BlinkCharge.addShotTickEndHook` runs after each shot tick's movement and tick-end, and
  `addShotGuard` can end a shot before a tick (the rest stays banked). An `endFor` from inside the loop is deferred
  (`pendingEnd`): a reset under the loop would null the connection the loop sends on.
- A banked tick passes no game time for the server, so a driver may skip his physics on exactly those ticks and keep his
  momentum (AP3's Blink Charge, `noteFrozenTick`): measured on GrimAC, sprinting and mid-jump, 10 ticks paused, velocity
  unchanged, and the run afterwards equal tick for tick (0.000000) to the same route without the charge; clean.
- The vanilla server's 10 blocks are per SERVER tick, measured from where that tick began, and include every move
  packet in it - the run before a shot as well as the shot. A server that cannot keep up takes several client ticks in
  one of its own, so a split shot's second part (sent the next client tick) and the run ahead of the first part all
  landed together: "Player0 moved too quickly! -6.66,0,-7.94" (2.2 of run + 8.2 of shot), a vanilla setback, and GrimAC
  saw the 2.17-block jump (Simulation 2.166, GroundSpoof, TickTimer; 1027-ap3-s2ee3-blink-0.5 on 26.2 under load,
  2026-10-27). BlinkCharge now notes his position at each server ping (GrimAC pings every tick): a part's budget is 9.5
  less what he moved since the ping before the latest (while pings come at tick rate), and a split's second part waits
  for two new pings (at most 300 ms). Lowering the cap alone (8.5) did not help. `grim consoledebug <player>` plus the
  server log's "moved too quickly" line told the two apart: GrimAC predicted every shot tick exactly.
- That budget is a MODERN vanilla rule (ServerGamePacketListenerImpl: more than 5 move packets in one server tick count
  as one, so 10 blocks per server tick). Hypixel runs a 1.8 server, whose NetHandlerPlayServer.processPlayer judges
  "moved too quickly" per packet from the last accepted position, with no per-tick count, so on Hypixel the split only
  cost him: his 26.3 log (2026-11-05, "it releases the blink in 3 packets sets") shows 20-tick Speed shots going out
  as 8+8+4, 5+9+6, 10+9+1 about 100 ms apart. blinkone-1105: `BlinkCharge.serverTickBudget` skips the budget on
  hypixel.net (and singleplayer) and keeps it elsewhere. Testkit 1105-blink-oneshot stands in for Hypixel with the
  gamerule `player_movement_check false` and the hook `tickBudgetForTest = FALSE`: one burst of 21 moves, server
  agreeing, GrimAC silent; with the rule on, the same shot still splits. Watchdog itself cannot be tested here.
- The landing box (`BlinkCharge.landingEstimate`) runs his last step through `Ap3RouteCollide.collide`, the exact copy
  of Entity.collide, for every banked tick plus the firing tick (gravity and drag after a vertical miss), once per
  client tick. The old box stopped at the first block in the way, so a half slab or a stair stopped it (killer560
  2026-11-05); testkit 1105-blink-predict-step shoots over a slab, a stair and a raised floor.
- His attack in the shot's tick was lost (blinkone-1106, 1105-blink-oneshot-same-attack "his ticks 0"): the Charge key is
  read before that tick's handleKeybinds, so the shot carried him 10+ blocks past what he clicked and vanilla's queued
  click hit nothing. A key shot now waits while `ActionGate.hisClickQueued(keyAttack)` (at most 250 ms): his click goes
  alone, the shot the tick after. Then his hits drew Hitboxes: GrimAC places an entity at the pings he has ANSWERED, and
  Charge holds answers ~1 s, so an entity moved under his crosshair was somewhere else to Grim. While answers are held,
  moves of entities within 20 blocks (move / teleport / position sync) wait in the held-block queue behind their ping's
  answer (`BlinkCharge.holdEntityMove`), so he sees them where GrimAC has them.

- State that is counted per tick (a wait after a world change, a cooldown) must be counted before a feature's "switched
  off" early return. Blink's spawn settle (5fa141f2) was counted only while Blink was on, so with Blink off at the world
  change it stayed pending, and a hold pressed later mid-jump waited for the landing (testkit 1025-blink-jump: 2.4 of 6.9
  blocks held; ship3-1027). The same shape in AP3: `Ap3Feature.onChat` returned before reading the leap line whenever no
  node was running, so an armed route never knew a landing was a leap (1027-ap3-live34-beside-leap).

- **Etherwarp passability: carpets are solid** (killer560, 2026-11-02, asked about the to-do Doc's "doesnt work right on
  carpets": the trouble was only on the sim). The modern passable tables (ours in EtherwarpOverlayFeature and
  TeleportUtils) are the 1.8 "valid feet" id list carried over block by block with carpet (171) and lily pad (111) dropped;
  doc-routes 419fd24c added carpet back as passable, which made 62-argrim-1020-midas fail 3 of 3 and was reverted
  (65199074) before it shipped. A look at a carpet lands ON the carpet; a carpeted block is no landing. Testkit 1101-ew-carpet
  checks the prediction, 1102-sim-ew-carpet(-room) that the sim's own etherwarp lands where it says. What was wrong on the
  sim was the LOOK, not the table: it cast along `TeleportUtils.getLook` (Math.sin) while the overlay casts along vanilla
  `getLookAngle` (Mth's sine table, ~1e-4 rad apart). A ray at a carpet meets the full-cube carpet voxels a block or more
  before the carpet looked at, grazing voxel corners, so the sim landed one carpet off the box 2 of 23 times in real rooms.
  Any two etherwarp models must share the look formula, not only the block table. Since acwarp-1229 all of them (planner, sim,
  overlay box) use Math.sin, Hypixel's form: in 28,852 recorded casts the two forms land apart in 30, and the clean ones go
  about 8 to 2 to Math.sin.
- What put his Auto Clear warps off their aim (acwarp-1229, 22 corrections of 12-27 replayed against the recorded blocks):
  - A hopper is a full cube to a PLAIN teleport's line of sight on Hypixel (1.8 shape), so the teleport stops before it: 4 of 22.
  - The standing eye right after the sneak: 8 of 22. From two ticks after the sneak a warp with no look for both eyes goes as
    planned. Leave it: of recorded first warps that tell the eyes apart, 2 of 238 at age 2 and 2 of 298 at age 3 were cast
    standing (7 of 310 at age 1). A miss costs about 4 ticks, so a tick waited on every such warp loses far more than it saves.
    Another first landing that both eyes hit and that keeps the warp count was there in 1 to 3 of 35 to 39 sim trips: on a
    flat floor both eyes meet the same block only within about 3 blocks. Built twice (executor, planner) and dropped.
  - A trip pressed in the tick another feature sent a warp is planned from before that warp, whose landing then reads as a
    miss of warp 1: 1 of 22 (Autopilot stopping a route, 00:10:42).
  - A landing's 0.05 of height is not a cause: where it mattered, 105 of 105 took the lower height.
- **Spring Boots charge is countable from sound alone**: `dungeonalerts.SpringBootsOverlay` (the pitch table) counts
  `note_block.pling` notes while crouched in Spring Boots; AP3's Crystal node reads `chargedHeight()` and asks it to
  count with the HUD off (`setCountForAp3`). Its handler is behind the Skyblock gate (DungeonAlertsPackets.guard).
- **Zero Ping Etherwarp's own sends do not pass ActionGate** (Warps Per Tick's `flushExtraWarps` and Aimed Warps' `fireAimed`
  send through `MultiPlayerGameMode.startPrediction` directly), so a gate added to `ActionGate.tryActInternal` misses them:
  the Emergency Cancel hold and Streamer Mode's Disable cheats did until zpew2-1101. Any new ActionGate-wide refusal also
  goes in `ZeroPingEtherwarp.held` (testkit 1102-zpew-ecancel).
- **Blood Camp: a mob near two landing spots belongs to the trip whose timer ran out first** (owner 2026-11-03, "killed before
  the kill timer went off"). Two skulls landed 0.75 blocks apart; the first's stand went (-1.2 left) and its mob appeared, and the
  second trip (4.8 left) accepted it through `nearestMob` and `tagLanding` (radius 2, no ownership), so the click was logged
  at 4.8 ticks and attributed to the wrong stand. `owedElsewhere` now refuses a mob to a trip when another trip took it
  (`CLAIMS`, kept after the trip leaves `LANDED`: a tagged trip is dropped the same tick) or is unclaimed and more due.
  The mob then goes through the next-mob pass. Testkit 1103-bloodcamp-overlap-trips. A claim that lives only in `LANDED` is gone
  the tick it is made: the first version of the fix passed review and failed that case for exactly this.
- **The Watcher holds a shot only inside a projectile's margin** (owner's last mob 2026-11-03: held 10 ticks, first swing at
  6.8 blocks hit=false). `lineOfFireClear` used the 0.6 margin for the Watcher as for anything else; his zombie box grown by
  `WATCHER_LINE_MARGIN` 0.3 (a vanilla arrow's) is what a shot can meet. A melee attack goes by entity id, so only
  beam/arrow clicks (a swing without a melee target, a shortbow) are affected. The hit=false first click was a swing with no
  melee target at 6.8 blocks (a beam), not a melee miss; the log cannot show where the beam went. Testkit
  1103-bloodcamp-watcher-line (a decoy husk stands in for the Watcher; the test Watcher is a stand, which never blocks).
- Terminal Solver reads the SERVER's slots, but a real PICKUP click (Rubix; the other types send CLONE) predicts locally and leaves the slot EMPTY
  until the server answers. A server that rejects or drops the click (Hypixel does not always re-send) never refills it, so the solver saw no
  pane, the Custom GUI drew nothing and the terminal looked finished while open (killer560, 2026-11-03). `TerminalSolverFeature.predictedSlots`
  keeps the pre-click stack and puts it back after max(250 ms, 2 x ping + 150 ms) if still empty; the server's update wins if it arrives
  first. Hx's chest menu always re-sends after a click, which hid this: testkit `menu.terminal` `dropClicks` / `menu.terminal.drop` answer
  nothing, cases 298/299-menu-term-resync-*. His 19:22 log had no failing terminal in it (Rubix 1.68 s, Starts With 25 s, no resend lines).

### Multi Warps acts for automated chains only

His own etherwarps go one per click (Warps Per Tick and Aimed Warps are removed; lessons above that name them are history).

### Split ticks: many warps in one real tick at different looks (mwtick-1111)

GrimAC judges a use's look against the next tick packet, so warps at DIFFERENT looks need a tick each. `BlinkCharge.splitTick`
is `spendTick` (a whole tick by hand: tick, `McCompat.sendPlayerChanges`, the look report, tick end) while Charge has a bank
GrimAC covers, and nothing past it: a Warps Per Tick extra gets a banked tick of its own and
falls back to Burst for the rest (`ZeroPingEtherwarp.splitShort`); the Auto Routes and Interactive Map chains and Aimed Warps
spend the bank the same way. Owner, 2026-11-11: nothing that flags ships ("why would you push it if it
flags?"), so the first version's unbanked ticks were removed.
Burst cannot carry a chain either (burst-noblink-1129, owner 2026-11-29 "burst isnt working to multiwarp me if i have blink off"): GrimAC 2.3.74 `BadPacketsJ` (javap) remembers the last use_item look and flags a use_item with a different yaw or pitch before the next flying packet, so chain warps at different looks in one tick need a tick packet each, which is Timer without the bank (mwnoblink-1110 measured that on the wire). Auto Charge running is therefore right, and the one-warp-a-tick log line says why.
Why no tick past the bank can be clean (GrimAC 2.3.74 `Timer`, javap of ac_grim_grimac_common): every tick packet adds 50 ms
to `timerBalanceRealTime`, a packet whose balance passes `System.nanoTime()` is flagged AND cancelled, and the balance is
only ever raised to `lastMovementPlayerClock - drift` (drift 120 ms). So the slack is at most 120 ms plus his ping, about two
extra ticks once, and it is never paid back while he sends a tick each tick: only ticks he does NOT send (Blink Charge's
withheld ones, the bank) buy it back. Measured on 26.3 cheat, Warps Per Tick 20 with no bank: Timer 29-62 and TimerLimit
1-6 lines per case, default and experimental alike; with a covered bank 0. The measuring jars with 1 and 2 unbanked split
ticks per real tick are in killer560s-mod-logs/mwtick/jarsF1, jarsF2 (results in the handoff line).
A cancelled tick also costs the NEXT use its look: Timer cancels the move before anything else reads it, so a turning
route warp in an unbanked tick drew BadPacketsJ (6 on the 12-node square). Sending the look ahead of the use (look, use,
tick end) is no way out: a use after the tick's move is PacketOrderO (tried, ffc37882a, reverted).
Only looks that change go on the wire: a same-look split reads `U T | U T | ...` with no move packets (vanilla's
sendPosition already skips an unchanged look; `reportLookOnWire` adds one only when the wire look differs).
A hand-run tick's `client_tick_end` must go through `player.connection.send`, not straight on the `Connection`: the send taps
(`RightClickSendMixin`: HotbarSelect, PlaceRotationGuard, DigWindow) sit on the listener, so a tick end that skipped them
never cleared `HotbarSelect.orderConflict`, and the route held each node behind a PacketOrderE "use_item already went out
this server tick" that GrimAC had already closed: the route chain fired 2-3 warps a burst with empty ticks between.
Warps Per Tick's extras leave a `use_item` open in the real tick, so his second click there put its block use
(`use_item_on`) after it: experimental GrimAC PacketOrderN (2.3.74 javap: every `use_item` clears `placing`, one with no
placement before it sets `usingWithoutPlacing`, and a block placement then flags until the tick packet; 6 lines in
1111-mwtick-wpt-double, Burst mode the same). `ZeroPingEtherwarp.beforeClick` (cancellable HEAD of `startUseItem`) closes
that tick with one covered banked tick first; with no bank it holds the click and `replayClicks` sends it at the next
tick's start as a whole click with its own extras. The replay first swaps `mc.hitResult` for a miss when he holds an
etherwarp item: the crosshair still names the block from before the warps and the server has not seen him land, so its
`use_item_on` drew experimental FarPlace x2 + RotationPlace x2 (run11); the warp is the `use_item` alone.
A test that teleports him and fires 3 ticks later can catch the bank uncovered (the teleport is still in `tpSegs`): Tick
Split then goes as Burst by design, so the bank case waits for `shotCovered()` before it fires.

### Lag spikes and TimerLimit (blinklag-1104)

Why a lag spike flags TimerLimit, read off GrimAC 2.3.74 (`TimerLimit.limitFallBehind`, javap of ac_grim_grimac_common):
when the newest ping answer GrimAC has is more than `ping-abuse-limit-threshold` (1000 ms) older than real time, the timer
balance is clamped and the catch-up burst after a stall is flagged tick by tick. A full Charge bank holds its answers 1050 ms
by design (`BlinkCharge.answerDelayMs`), so before the fix ANY stall crossed the limit: 6 flags at 250 ms, 23 at 1100.
Fix (owner, 2026-11-04: keep the whole bank, just do not charge while the server lags): `BlinkCharge.tick` calls the server
stalled when no ping answer was made for `STALL_MS` (150 ms; only once a ping was seen since Charge started, so a server that
never pings is never judged). It then sends the held answers at once (the stall, both ways, delays them like the vanilla
client's, so GrimAC's newest answer is the stall's own start, not 1 s older), pauses banking and re-backing, and the kept bank
is backed again on the next still ticks once pings return (`answersWentEarly`, same machinery as a hold). Nothing is dropped
or invented; the bank and every banked tick stay. Measured on 26.3 cheat with `killer560.test.lagMs` (1026-blink-lag, strict):
Charging rows clean at 250/650/900/1100; at 1500 ms 8 flags, the same as Blink OFF (1026-blink-controls: 8 at 1500, clean at
900 and 1100). The log line "charge: no server ping for N ms - lag; K answer(s) sent now, banking paused" proves it acted.
NOT fixed: a spike in the middle of a Hold (not Charge) still flags from 900 ms (2 flags; 6 at 1100, 14 at 1500, Blink OFF is
clean to 1100). Hold keeps every packet, pongs included, in order for the whole hold (Post/TransactionOrder), so its newest answer
is as old as the hold; sending the pongs ahead would show GrimAC the hold as a Timer burst, and releasing the hold on a stall is
an early release. Needs the owner's call.

A teleport HOLD (a moving teleport's confirm waiting behind the answer to its ping) is the same limit from the other side:
everything held goes out in one burst, and a 1149 ms hold (33 packets) drew TimerLimit in 1027-ap3-blink-leap-route on 26.2
(ap3grp-run5) where 1090 ms ones (29-30) were clean. `TP_HOLD_MAX_MS` was 3000 ("cannot happen"); it is `ANSWER_DELAY_MS`
now, and past it the client tick sends the hold's answer early and flushes (ap3grp2-1110). Holds then read 1051-1096 ms,
26-30 packets, and the 26.2 group ran clean. The flush logs "teleport hold let go after N ms": read it before a TimerLimit.

Before blaming a feature for TimerLimit, line its flag times up with the feature's own start line (acdooronly-proof2-1116):
the one flagged Door Only same-attack run (experimental Grim, 1 of 5, 11-15 22:51) logged TimerLimit x5-x8 at 22:51:33-34,
while "[AutoClear] started: Door Only" came at 22:51:35, and x1-x4 fell before the case's mark: the session's dungeon setup
on a loaded PC stalled the server (the door clicks then waited over 5 ticks for an answer, "answered false"), the same
class as the harness LagSpike control. Door Only sends no movement packet of its own (walking keys and `useItemOn` only),
and its attack-tick yield (PacketOrderI/MultiActionsF, 8b5fbd17c) keeps his attack and its click APART: the same-attack
case now judges `Expect.APART` (both on the wire, never one tick), and SHARED stays 0 by design.
The cap is checked once per client tick, so under load a 26.3 full group still let one run to 1142 ms (TimerLimit); it is
`ANSWER_DELAY_MS - 100` since, two ticks of margin under the ~1120 ms GrimAC allows.

A LOOK's frozen view outlives AP3: after a stop, `tickView` glides the body 30 degrees a tick under it. Until ap3grp2-1110 a
server teleport that set his look did not end that glide, so the body turned away from the server's look right after it
(63-ap3-look-queued walked off its lane: move packets -90, -60, -30, 0, 30, 37.5 after a tp at yaw -90). `onServerLook`
(Ap3PositionPacketMixin) drops the view when a teleport sets the look (absolute yaw or a relative turn) and nothing of AP3 holds it.

### Position reminder and BadPacketsV (ship3fix2-1104)

GrimAC 2.3.74's experimental BadPacketsV (javap) counts tick-end packets since the last position packet and flags a still
position (no teleport, move under the threshold) that arrives fewer than 19 ticks after the previous one. Vanilla's
`LocalPlayer.positionReminder` sends a still player's position every 20 `sendPosition` calls, and a withheld (banked or
re-backed) Charge tick still counted, so the reminder reached Grim early: BadPacketsV on every Blink case once a checkout ran
`experimental-checks: true` (the ship3 gate's config came from tk-ship1103a; earlier blink passes ran with it off).
`BlinkCharge.dropStash` now takes each withheld tick back off the count (`blink/mixin/BlinkReminderAccessor`), and 14 blink
cases on experimental show no BadPacketsV. NOT fixed: under repeated server stalls Charge re-backs 22 still ticks after each
one, so a still player sends no position for 2 s+ and experimental BadPacketsR flags (`time > 2000 ms, positions=0` between two
transaction answers): 46 in 1026-blink-long-charge on a loaded PC (the pre-fix jar: 8 R, 48 V, 48 TimerLimit; default config:
clean). A position sooner would be BadPacketsV again, so this needs a design choice (the owner's).

BadPacketsR exactly (javap 2.3.74): at a valid transaction answer, when both the answered pings' clock and wall time have moved
over 2000 ms since the last such window, it flags if no position/pos-rot packet came in that window, then starts a new one.
The same 22-tick re-back after ONE 2.5 s frozen client (1026-blink-lag "frozen client charging") drew it in 2 of 3 runs ALONE
on experimental (`time=2049-2055ms, lst=3645ms, positions=0`, blinkload-1105): nothing goes while frozen, and right after it
the 22 still ticks are withheld while the re-held answers arrive 1050 ms later. Fix (blinkload-1105): `BlinkCharge.rebackKeepsPositions`
lets re-backing (and banking while unbacked) withhold a still tick only while the next 20-tick reminder still lands within
`POSITION_GAP_MAX_MS` (1800 ms) of the last position on the wire (`onWire`); otherwise the tick goes out, the reminder first,
and re-backing resumes after it. BadPacketsV stays clean (reminders still 20 SENT ticks apart); a re-back now takes about two
reminder cycles instead of 1.1 s, so a shot after a stall waits that much longer for cover. The "backed again" log line says how
many ticks went between ("N sent between them for a position in time").

Charge shots set back on Hypixel (blinkhyp-1111, his 26.3 log 2026-11-11, `2026-11-11-1.log.gz` 08:53-08:55, 14 shots, 5
set back 11-42 blocks, the log said "0 set back"). (1) A SECOND press of the Charge key while a shot waited for cover skipped the
wait (`shoot()` only deferred when `deferredWhy == null`) and fired inside the teleport hold; the shot then left in the hold's
release burst (84-85 packets: the answers, the confirm, ~20 walking ticks held behind it, the 20 shot ticks) and Hypixel put
him back near the teleport's landing (#2, #8, #9; #14 the same with 20 ticks not backed; #5 fired that way and was kept). A
request while a shot waits now joins it. (2) Hypixel answers teleports with re-sync teleports while charging: standing still,
in-place re-syncs came in pairs 224-556 ms apart, each right after a hold let go or a back-to-back answer batch went with a
confirm; #10 fired ~1 s after an etherwarp's confirm and a re-sync already on its way took it 0 ticks later. On hypixel.net
(`PerTickServerClock.onHypixel`, test hook `BlinkCharge.hypixelForTest`) a shot now also waits `HYPIXEL_TP_QUIET_MS` (750)
after the last teleport arrived or hold let go; at `SHOT_WAIT_MAX_MS` a covered shot fires anyway. GrimAC never needed it, so
off Hypixel nothing changed. (3) Hypixel's setback lands where it last accepted him, not at the shot's start, so a setback is
now any teleport within 40 ticks that puts him back in the first half of the shot's path (`undoesShot`). Every shot logs
"shot #N fired under: ..." (teleport and hold timing, unbacked ticks, answers) and 40 ticks later "kept" or "SHOT SET BACK"
with those conditions, so his next Hypixel log shows which conditions still lose shots. Not explained yet: why Hypixel keeps
re-syncing a still player while Charge holds (the loop runs as long as he stands; it costs nothing until he fires).
Testkit 1111-blink-hyp-double (the hold, two presses), 1111-blink-hyp-quiet (forced Hypixel waits 750 ms; Grim does not).
Later the same day (killer560: "when it is on full charge it wont let me release it", a 6248 ms wait; and Auto Routes crawled
with Charge on, every warp behind a ~950 ms teleport hold, nodes 22-63 ticks): on Hypixel his key release now waits at most
`HYPIXEL_KEY_WAIT_MS` (50 ms) and then fires, letting go of any held answers and teleport hold, and the chat line says
"(waited N ms)"; on Hypixel a teleport is never held behind its ping's answer (the batch goes with the confirm and the bank is
re-backed), GrimAC keeps the hold. While Auto Routes or the Interactive Map run a plain route, they call
`BlinkCharge.noteRoute` every tick: held answers and holds go at once and nothing is held while it runs (counter `routeAnswers`);
a charged chain still uses `noteChain`. The stall detector's 150 ms was below a jittery link's normal ping gap, so it sent
answers early on every gap and Charge never banked (1027-blink-c-slowserver/-jitter "did not act" since blinklag-1104): it is
now `clamp(avg + 100 + 3*dev, 150, 400)` over the link's own gaps (average over 16; the swing rises fast and falls over 64, and neither is reset at charge-on: reset, a quiet bank fill dropped it and the first jitter gap read as a stall, jitter base 300 shot 0). Testkit 62-argrim-1111-archarge-route (route
with Charge full: no hold, no bank spent, normal pace), 1111-blink-hyp-quiet rows "hypixel two tps, no hold".

- Terminal machinery on its own switches (cheatbugs-1109, killer560 2026-11-09): `TerminalSolverConfig.isMachineryOn()` (solver || Auto || Hover || Queue) gates tracking and solving, the solver's own drawing stays under `isEnabled()`; Hover Terms no longer needs the solver switch. A feature whose rows sat under another feature's switch gets its own `isMachineryOn` and the other's draw code its own check (Simon Says: `isMachineryRaw`).
- Blood Camp Work Just Outside Blood Room (cheat, default OFF): the room anchor comes from the live map (`LiveMapFeature.bloodRoomCenter`) when the Watcher was never seen, so the overlay draws anywhere; margin `OUTSIDE_MARGIN` 6 blocks outside the room for the Trigger Bot and Aura. Outside-the-room Grim runs are still open (the config and the gate are tested, not a shot from outside).
- Lever Cooldown replaced Lever CPS (Secret Aura boss levers): `LeverAuraConfig.cooldownMs` 50-1000, an old `cps` migrates to 1000/cps; the first-sight dwell is gone, the next flick is due `cooldown` after the last REAL flick, never from backlog. Only two S2 levers exist (LeverAuraFeature.S2_SECTION_LEVERS), 11 blocks apart, so a many-lever pacing test cannot be built from them.
- Cycler to slider: `BaseTab.valueSlider(...)` (snapping, saves on release) replaced the numeric cyclers of Terminal Triggerbot and Wither Boss Triggerbot; use it instead of another per-tab slider helper.
- (History: offWalk was removed in ap3auralook-1116.) Lever Aura under an AP3 held walk (leverkey-1110): the off-walk look (TurnFirst.offWalkLook) took any yaw in the air, so the keys were re-picked as A alone for a tick (W and sprint dropped mid-route); it now keeps only W-keeping yaws (the click waits otherwise). AP3 `offWalkYaw` also returns NaN while a JUMP / EDGE node (or a jump/edge modifier) has his feet in its box: scanBoxes fires it on that tick, after the aura already turned, and the sprint-jump boost followed the aura yaw (1109-boss-ee3route fell into lava on the unfixed code even with 45 Degree Strafe off). Guard tests only the box he stands in: also blocking the next tick's box stopped the strafe-on run clicking the high S2 lever. Testkit 1109-boss-ee3route-* asserts a lever pre-turn ran, no re-pick without W, no A-alone player_input on the wire. leverjump-1111 (EE3 route fell into the lava at t63 on every case, strafe on and off; the old test never asked for EE3): three causes, found by comparing tick paths with the last good run. (1) The W-keeping pre-turn for the high S2 lever on the ground bent the walk 7.3 degrees at 1.5 blocks a tick the tick before node 23's jump, 0.35 short of node 24's landing; air steering cannot win that back (it only adds sideways push). TurnFirst.offWalkLook now allows a W-less look only in the air, so the high lever goes right after the jump. (2) `jumpNodeAtFeet` counted fired nodes and only the box he stood in: it now counts only unfired nodes, and also the box this tick's move enters. (3) ap3strafe's `edgeNearerNow` jumped a tick early on every edge and shortened two landings (t18, t94): it now jumps early only when the coyote-tick jump would run into a block. Also a jump under a turn made on an EARLIER tick faces the walk (the keys were re-picked then, so the yaw looked unchanged). Strafe OFF reaches EE3 at t118 again (all five cases). Strafe ON still falls: it lands from node 18 a tick sooner, reaches node 23's jump with more -x momentum and comes down at the exact corner of node 24's platform (x 25.70 vs edge 25.70, the z face at 129.0 crossed at y 123.08 vs top 123.06); an air steer was tried and cannot help, since every sideways push that gains x costs z there. The cases fail on a lava fall, an "[AP3] Stopped:" log line (not its chat copy) or, on the plain run, no EE3 arrival; the A-alone wire check counts only up to the arrival.
- Inventory Walk closes container 0 after EACH batch of own-inventory clicks it flushes (one keyless tick, clicks, close; the screen stays open client-side), so a test that opens his inventory, makes pick-up/put-down clicks and closes sees several container.close events, not one (argrimiw-1110: 62-argrim-1027-invwalk failed "4 / 3" from invwalkclean-1109 on, test fixed to 1..clicks closes; the mod was right, 0 moving, GrimAC silent on default and experimental, 26.3 and 26.2).
- Server drops a use while a teleport awaits its accept (flake-sameblocktp-1111): vanilla `handleUseItemOn` skips the use (no UseBlockCallback, no reply) while `awaitingPositionFromClient` is set, and a newer /tp re-sets it and makes the older accept mismatch (checked in the 26.3 bytecode). A testkit TP case that teleports every other tick therefore lost the node's use_item_on in 18 of 59 runs ("server saw the node act 0 time(s)", with the accept in the same tick or not); the client cannot know of a teleport still in flight, so it is no mod bug and the TP cases retry the node (up to 6 attempts, testkit 53975535). Any such "act 0" with an accept near it: look for a newer /tp before blaming the mod. 1105-ap3-same-block-swap failed once the same way with no /tp in it: unexplained, the case now logs the server's held/use events.
- Blink lane drop lane1114-0729 (trainfix-blink2-1116): every 62-argrim chain case failed "could not call
  AutoRoutesConfig.setZeroPingChain" because the branch's testkit predated zpewunify-1111 (Zero Ping Chain is the Etherwarp
  tab's Works For: Auto Routes row, testkit `arChain`); a stale testkit, not the mod. And a teleport keeps only what the
  oldest held answer covers, so a confirm the tick the bank first reads 20 keeps 19 when that answer is 895-950 ms old
  (exp Grim, 1027-blink-c-keep-delay "kept 19 ... did not act" while the shot itself landed clean): the case now teleports
  after a full ~1 s charge.

## View aim (from the shelved Carnival autos)

- Under ViewFreeze (Free Camera), `LocalPlayer.getViewYRot/getViewXRot` and so `getViewVector` answer the HELD view (Ap3ViewYawMixin), so a crosshair test that must follow the body (No Rotate never shot, gate 1 of carnival-1110) uses `Vec3.directionFromRotation(player.getXRot(), player.getYRot())`. Testkit: a `/tp` yaw is wrapped by the server, so the client must take the same wrapped value (CarnivalSuite.stand) or GrimAC flags AimModulo360; under SameTick DIG the auto's dig and his are the same packet, so a dig is the auto's only in a client tick `CarnivalInput.taps()` rose.

- Testkit getters are read by reflection (`staticCall`), so the unused-method pass cannot see them: it removed `BlinkCharge.teleportBatches()` and every 62-argrim-1111-mwtick-map case failed "Could not call static ...teleportBatches()" on c263 and c262 (mwtickfix-1114); a method a testkit case calls stays, and a counter only some builds carry is read tolerantly (`chargeNumOr0`).
- **A container close waits for stillness (flaghunt-1110 group C, `util/StillHold`); chat and commands are NEVER held (stillhold-1113).** One hold at the head of `Connection.send` (`StillHoldMixin`) keeps a `ServerboundContainerClosePacket` until the server's last input and sprint are still (`InventoryWalkFeature.serverHasStillInput`; GrimAC MultiActionsD, default config too). Auto Close Chest answers a chest opened on the run with a close and never opens a screen, so vanilla's key release never happens (testkit 1110-c-autoclosechest-moving-*). The first version also held every mod chat line and command (experimental ChatC) and lines came out seconds late while he ran: against chatnow-1112 ("just have it all send when i should send it"), removed. Experimental ChatC may cancel a line sent while moving; that is accepted, not fixed by delaying. One close leaves per 10 ticks, 32 held at most.

## Wither Aimbot (witheraim-1111)

- The Wither Aimbot (Wither Boss Triggerbot tab, cheat) aims through `util/ViewAim`, the entity aim that Carnival autos used (lifted out of `CarnivalInput`, which now delegates): `RouteRotation`'s eased running yaw, pitch clamped, one owner at a time, yields to Auto Routes/AP3 and the Emergency Cancel Key. Any new "turn onto a target" feature calls `ViewAim.aim(owner, ...)` / `release(owner)`; never a second ease. Moving the mouse pauses the aim 10 ticks (`userTookOver`). The triggerbot's own P3 rule moved from `gated()` into the click decision, so Auto Hit clicks in every phase whose boss switch is on while the triggerbot alone keeps its P3 gate.
- The aimbot skips while any screen is open, so a container click can share its tick only on the tick the menu closes; testkit 1111-witheraim-same-click opens and closes the inventory every 6 ticks to hit that tick. The click guard also skips a tick where his own attack is queued (`ActionGate.hisClickQueued`). All eight 1111-witheraim-* cases (turn at 20 CPS, same-tick use/attack/swap/click/teleport accept at 16 CPS, Hold Left Click, a boss switched off) are clean on default and experimental Grim, with the turn and the attacks asserted on the wire.
- Lever camera (leverfreeze-1116, killer560: "the camera should not change for the lever aura"): Lever Aura, and AP3 through it, already turn only the BODY: util/TurnFirst takes a ViewFreeze lease before the turn, renews it while turned, and its hand-back gives the body back and drops the lease it took. Tested on the wire (a look packet at the lever before the use_item_on) with the camera read every tick: testkit 1116-leverfreeze-* (own, his use / attack / swap / container click / teleport, and AP3 walks), default and experimental Grim, 26.3 and 26.2.
- Breaker Aura Auto Swap and his own hotbar change (dropship-small-1117): the settling count (`swapArmedTicks`) only ran down with the breaker in hand, so when his swap undid the aura's swap while it was still settling, the aura waited on a count that could never run and never dug again (feature ticks 0). It now swaps again whenever the breaker is not in hand. A held obsidian dig (`ObsidianDig`) holds its STOP and restart until the look the server heard strikes the dug block, because a server teleport resets his look to 0/0 and RotationBreak cancels a dig sent on it. Testkit 1110-fhb-breaker-autoswap-swap, 1110-fhb-breaker-obs-tp.
- ActionGate's one quiet tick after ANY server position packet (35c61b6b9, from flaghunt-1110 B: Secret Triggerbot's click beside a teleport accept drew RotationPlace) starved Lever Aura under a teleport every tick: "ActionGate refused LEVER_AURA" every round, 1117-leverfreeze-tp-dense sent 0-2 flicks and 1117-leverplace-pitch-tp never flicked (leverflake-1121). The quiet is now its own field (`positionQuietUntilTick`, deny reason "a server position packet this tick") and Lever Aura waives it: it picks its lever from this tick's eye and the accept's own move already carries the body look its click is judged on. A new gate rule that holds an actor on a per-packet event must be run against the teleport-every-tick cases of every aura it holds.
- Queue Leap (queueleap-1119): the pick screen is a client-only `Screen` marked `ActionGate.NoSettleScreen`, so opening and closing it starts no 3-tick screen settle; the real menu is hidden by LeapManager's intercept and clicked from START of the first tick its heads are in. Testkit 1119-queueleap-*: an attack keyed in the tick a screen closes is dropped by vanilla (missTime stays 10000 until a tick with attack up), so a same-tick attack needs the pick earlier; 26.3's attack swing is `ServerboundPunchPacket`; a hotbar swap keyed in the click's tick goes one tick later (PacketOrderE guard); a close sent while he walks waits in `StillHold` until he stands still; any teleport holds the menu click 6 ticks (teleport settle).
- EE3 route lever flags (ee3simflags-1117): the Simulation flags on 1109-boss-ee3route-grim/-same-* were drawn on origin too (the levers never got powered, the route fell short); with Lever Aura clicking on the heard look when no packet can carry a look (the lever is in reach one tick only; `askedPos/askedTick` remembers a look asked for last tick that did not land) both levers power and the only flag is RotationPlace, one per no-look click, on default AND experimental Grim. GrimAC's punishments.yml `RotationPlace: cancelvl: 5` CANCELS placements once the session's violations pass 5, so later cases in one session saw every lever click canceled (levers false/false, 'flick not taken'): the testkit lifts that cancel level for the case (`raiseCancelVl`, punishments.yml + `grim reload`, restored after). Read x-numbers above 5 as the cause before blaming the mod.
- Tick Split looked dead (ticksplit-nowork-1121, 2026-11-21): the owner tested with Blink Charge switched off (log: charge off 22:32:53, 300 later warps had no bank), so every warp was a plain single one and nothing said why. Tick Split needs a covered Blink bank by design (Timer), so the fallback now says it in chat once (`ZeroPingEtherwarp.splitFellBack`, reset by `splitRan` / disconnect). The Auto Routes and path chains always split on the bank. A "did not work" report on a setting: check the log for the precondition (Blink Charge on) before the code. Reported again on 11-26 (multiwarp-ticksplit-broken-1126, Dungeons Autopilot on Hypixel, Warps Per Tick 10, Tick Split): no `[Blink]` line all night, so the path hops went one use_item per tick (logger wire: ticks 116886, 116887, 116889...) and the one fallback line was lost in Autopilot chat; the Multi Warps and Warps Per Tick tooltips and FEATURES.md had promised that chains send up to Warps Per Tick warps a tick with no Blink, which mwtick-1111 took out (Timer). Keep that text saying a chain needs a Blink bank. Fix after his answer (mwautocharge-1126): Multi Warps > Auto Charge (default OFF: killer560 2026-11-26 "do not default on") switches Charge on through BlinkCharge.turnOn exactly as his key does while ZeroPingEtherwarpConfig.wantsAutoCharge holds (in a dungeon, Blink on, Tick Split or a chain switch on), so no second banking path exists; his Toggle/Hold key takes an Auto Charge charge over (autoOn false, bank kept) and switching it off sets autoRefused until he leaves the dungeon. Testkit 62-argrim-1126-autocharge-* (legit rows via cheatOr). Its proof first read as "10 rows FLAGGED, 0 line(s)": a testkit case run through `Scenario.runExpectingFlags` is ALWAYS a FLAGGED row (the body judges the GrimAC lines itself), which a finish script reads as a flag and the ship lane as no verdict; a case that judges its own lines uses `Scenario.runJudgingOwnFlags` (PASS row), and a FLAGGED row is judged by its case log ("GrimAC lines by check {}"), never by the status. Auto Charge still did nothing for him on 11-29 (mw-autocharge-noblink-1129: eight Autopilot runs, no `[Blink]` line, no chain): his Blink card was OFF, and `BlinkFeature.tick` returns at `!cfg.isEnabled()` before `BlinkCharge.tick`, the only caller of `autoCharge` (and resets Charge every tick), so the switch could never act; the tooltip even said "Needs Blink on". A switch that is meant to be the whole consent must be checked from its owner's outermost gate down, with the owner's master switch OFF, in a test of its own (every mwautocharge-1126 case switched Blink on first). Now `BlinkFeature.tick` takes an auto-only path with the card off (only Auto Charge's charge ticks; `BlinkCharge.tick(..., keys=false)` reads no Charge key, no Hold starts, a key or feature charge still ends with the card), the Charge HUD, landing box and "charging" chat line follow his Blink settings, and the log (ModChat.log, not behind Blink's Debug Log) has one line per chain of two or more warps sent in one tick (`ZeroPingEtherwarp.chainSent`: source, warps, bank before -> after) and one per chain that went one warp a tick with `BlinkCharge.noBankReason()` (`chainWentSingle`, said again only after 2 s without one). A charged chain's uses read as "sent outside a tick" to the testkit's PacketTrace (each warp is a banked tick of its own: use, move, tick end, inside one real tick); that check lets only use_item through for a chain case and GrimAC judges the rest. The testkit's BadPacketsJ replay (`UseRotationWatch`) reads packets at `Connection.send`; one experimental run failed it under Blink Charge (two uses, different looks, no tick packet seen between) while GrimAC said nothing, cause not pinned, so the watch now also replays the order written to the channel (`wireViolations()`) and a Charge chain case judges by that: a wire fault there is a real mod bug, a send-order-only one is the harness. A finish script reads a case's verdict from its summary.md row: Blink cases print no `[name] PASS` line, and 1026-blink-both ends FLAGGED "flags expected" when clean (the first finish script called four green rows red).
- **ViewFreeze lasts eight client ticks as well as 400 ms** (leverquar-1122): the lease was wall-clock only, so one frame that stalled past 400 ms between an aura's body turn and its hand-back lapsed it, TurnFirst re-held with the TURNED yaw and the camera followed the body 180 degrees (1117-leverfreeze-tp-dense failed under load; testkit 1122-leverfreeze-stall sleeps 450 ms per tick and failed on origin).
- **Every end of a ViewFreeze hold puts the body under the view his mouse steered** (viewback-1201, killer560 12-01: "my head won't face the way my mouse is looking" after AP3 / Auto Routes). Three gaps: (1) a lease nobody renewed simply lapsed and the camera fell onto the turned body (an owner that stopped mid-turn, `AutoPuzzleUtil.rotateCamera`/`useItemRotated`, an owner TurnFirst that gave up because someone held since); now `isHeld` stays true until `ViewFreeze.startTick` (START, after ActionGate) finds the lapse and calls `giveBackBody` first. (2) A TurnFirst that JOINED a BodyAim hold (Auto Routes, Auto Clear) handed back to `prevYaw`, the BodyAim's aim, after the BodyAim had already given back and released; it now hands back to `ViewFreeze.lastViewYaw/Pitch` when the joined hold has ended. (3) AP3's view freeze seeded from `player.getYRot()` while an aura's hold had the body turned, so AP3 showed and kept the aura's aim; seeds now read the held view (`seenYaw`), and `ViewFreeze.hold` seeds from what is on screen (AP3's layer) or, in the tick another lease ended, from that lease's view. A new owner hands back through `ViewFreeze.giveBackBody` (also sets yRotO/xRotO and the hand sway). Testkit 1201-viewback-* (lapse, tf, ap3; same-tick use/attack/swap/click/tp); the private logger's `view take/release/lapse/ap3release` lines show it in his sessions.
- A same-tick TP case must keep teleporting past the hand-back and keep ticking the owner (viewback-1202-fix3): 1201-viewback-lapse-tp renewed its 8-tick lease on ticks 0, 6 and 12, so the only hand-back (tick 20) came after its last teleport (17) and SHARED was 0 in 6 of 6 rounds; -tf-tp asked the aura every tick (each hand-back was followed by a new turn in the same tick), stopped ticking the TurnFirst mid-turn and looked 3 ticks later, inside the lease, which read as "the camera is still held". Measured on the branch: a hold lasts 8-9 ticks, and one whose owner is gone mid-turn ends after 8 ticks with teleports going on (a teleport does not extend it). `ViewBackTp1202Run` drives the owners at START_CLIENT_TICK, teleports every tick until two hand-backs shared a server tick with an accept, and counts only a look-only packet that comes onto his view from off it, so a teleport's echo can never pass as the hand-back.
- Crystal leap speed (crystalleap-fast-1124, killer560 2026-11-24 "leaping as fast as possible" and "still work if I already had the menu open"): the Crystal leap is Fast Leap's P1 group on Auto: `FastLeapFeature.onChat` matches his own "X picked up an Energy Crystal!" line and calls `leapToConfigured(P1)`. The line is a system chat packet handled before the tick in the same frame, so the leap acts at the FIRST tick START after it (gate tick +1; a slot or entity packet of the same server tick arrives together with it, nothing earlier is reliable). A leap not in hand took swap on tick N and use on N+1 (one automated action a tick); the swap then use is vanilla's own order (hotbar key, then use; PacketOrderE is only use THEN swap), so `ActionGate` now lets a WORLD actor of the same flow take the tick a HOTBAR actor claimed and `LeapManager.stepSwap` calls `stepUse` at once: leap not held goes from use at +2 to +1. The click is already minimal: the hidden menu is clicked from the START of the tick it is seen open (click minus menu seen = 0). With the exact Spirit Leap menu already open `startLeap` runs `doLeap(preOpened)` and clicks in the trigger's own tick, no use, no swap; another container open queues the leap ("Queued leap") and never closes his screen; a menu he opens between the use and the answer is adopted by `interceptLeapScreen`. Testkit CrystalLeap1124Cases (1124-crystalleap-*) reads the arrival, swap, use, menu-seen and click ticks from a real server line (`LeapManager.stepLog` plus a GAME and START hook).
- A flow's own steps cost a tick each through `ActionGate.shouldYield` (crystalleap-lane-fix-1124): an actor yields one tick when any LOWER-ordinal actor asked the tick before, its own flow included, so LEAP_MENU waited a tick behind its own LEAP_USE whenever the menu came back within one tick (origin: use +1, menu there +2, click +3; swap case swap +1, use +3, click +5). Fix: a SCREEN actor never yields to its own flow; the click now goes in the first START its menu is there (held +2, swap +2 with swap and use in one tick, menu already open +1). Testkit: read a START hook's gate tick in an earlier phase than ActionGate's (default) as tick + 1, and split WireCapture by packet class (`Sent.className`), never `text()`, which is the toString (`ServerboundClientTickEndPacket[]`): the text split put every packet in tick 0 and made the 1112 same-tick checks vacuous.

- Leap after his attack (i3leap-same-attack-1124): a Fast/Auto Leap use that lands in the tick of his own attack click goes ONE tick later on purpose: `ActionGate.tryAct` denies WORLD actors (LEAP_USE) while `hisClickQueued(keyAttack)` (PacketOrderI/J). A same-tick attack case asserts attack tick N, leap use tick N+1 (testkit 1124-same-i3leap-attack, clean on default and experimental Grim), never "same tick"; the use-key, swap and click cases do share the tick.

- Automation never closes his mod screen (menuclose-1129, killer560 2026-11-29: "something keeps closing my menus while auto clear is working"). Two holes: (1) every `closeContainer()` and server close ends in `LocalPlayer.clientSideCloseContainer` -> `setScreen(null)`, which closed the Interactive Map or settings menu when no container was behind it (a headless leap menu's close, a stray server close); `util/mixin/ScreenRestoreCloseMixin` redirects that call to `ScreenRestore.closeContainerScreen`, which leaves a mod screen alone. (2) A container that automation opens over a mod screen (mask or pet menu, reward chest) replaced it for good; `ScreenRestoreOpenMixin` (Gui.setScreen head) stashes the mod screen when `ActionGate.automationActedWithin(100)`, and the close puts the SAME object back. His own Escape or inventory key on that window (a `ScreenKeyboardEvents.allowKeyPress` hook added on init) drops the stash; a container the server opens with no recent automation action is never stashed. Fast Leap's menu now stays headless over a mod screen too (`LeapManager.interceptLeapScreen`). The logger mod's `[ScreenChange]` lines (scr kind, `mod=` the first six com.killer560.hub frames) name any closer left. Testkit 1129-rewardchest-keeps-*, 1129-menu-menuclose-mask-escape, 1126-modscreen-leap-*, 1126-menu-automask-modscreen*.
- Auto Charge made routes SLOWER than Multi Warps off (multiwarp-1130, owner logs 11-26/27/30): a banked Charge holds every ping answer about 1 s, and `deferBlockUpdate` / `holdEntityMove` hold near block changes and mob moves until their ping's answer goes, so a BOOM node finished 25.2 ticks after its await with Auto Charge on against 3.6 off (crypts 11.5 vs 7.8, awaits 5.8 vs 3.4); about 780 ticks lost against 241 saved by chains over two runs. Fix: `BlinkCharge.catchUpForAuto()` sends the held answers (the catch-up path, bank kept as far as the oldest answer covers) whenever a near block change or mob move would be held while Auto Charge is on. A Charge KEY bank still holds the world on purpose. Testkit 62-argrim-1130-autocatch-*.
- (leveraura-allp3-1130, killer560 2026-11-30: "Yes, all P3 levers") Lever Aura flicks all eight P3 levers (`LeverAuraFeature.P3_LEVERS`: S1 (106,124,113)/(94,124,113), S2 (27,124,127)/(23,132,138), S3 (2,122,55)/(14,122,55), S4 (84,121,34)/(86,128,46), = bosssim/BossStations) while P3 Levers is on, never waiting on `P3SectionTracker`: the sim starts mid-P3 with no section chat, so the tracker sat on section 1 and a section gate would have skipped S3/S4. Only S2 has an "early" flick (S2 Levers Early, tracker section under 2). A lever whose "Not Activated" stand is gone is never clicked; no sneak gate. `owns(pos)` makes Secret Aura leave all eight to it while P3 Levers is on (`SecretAuraFeature` reuses `isP3Lever`, no second list). Testkit 1130-boss-leverall(-secret), 1130-leverall-grim, 1130-leverall-same-*.
- **Block-click reach on GrimAC (leverreach-1130 / leverreach-rest-1202, default AND experimental identical, measured eye to the block's
  full cube, normal look): clean to 4.48 with the lever level with or above the eye, to 4.50 below it; RotationPlace flags at exactly 4.50
  level/above; FarPlace from 4.52-4.55 (cancels from the 5th); a look 15 or more degrees off the block flags RotationPlace even inside
  range. So `CheatUtilsConfig.CLICK_REACH` = MEASURED_MAX_REACH - 0.02 = 4.48 is where Secret Aura, Lever Aura and every
  `TurnFirst.readyBlock` aura SEND a click (the sliders still end at 4.5; Auto Routes and AP3 planning keep MEASURED_MAX_REACH). The
  real Secret Aura on a lever, chest and essence skull, 4.30-4.60: killer560s-mod-logs/leverreach-rest-1202-results (testkit
  1202-leverreach-aura, same-tick 1202-leverreach-auraact-*). The vanilla server's own refusal (Grim off) is `ServerGamePacketListenerImpl.
  handleUseItemOn`: hit location within 1.0000001 of the block's center per axis, then the player's eye strictly under
  blockInteractionRange + 1.0 = 5.5 from the block's full cube; that is vanilla, NOT a Hypixel measurement (Hypixel's own reach is
  unmeasured). Lever Aura and AP3 never write a held key: the aim rides one movement packet (util/PacketLook, pitch-only while a key is held)
  and keys come only from Ap3Executor's own drive and Ap3InputMixin (testkit 1115-ap3-leverturn-states, 1117-leverplace-held).
- Auto Routes PATH hops chain like bare etherwarp nodes (RouteExecutor.chargedChainReady), testkit 62-argrim-1201-blinkpath.
- "Sending packets too fast!" on Hypixel main (mw-main-toofast-1225, 2026-12-25): extra client tick ends count against a
  limiter. Against 148 recorded main connections that were never kicked (record 321 in 15 s, 621 in 30 s), 349 and 649
  were kicked: it looks like a bucket draining about 20-22 a second that holds somewhere between 21 and 45. One kick
  only. Never send a tick end that was not banked; `harness/PacketPace` has the safe windows.
- A full 20-tick Charge bank is pulled back on Hypixel (blinkbreak-1205, owner log 2026-12-05, F7 P3): with 20 ticks banked
  his moves are a full second behind, and each time the bank reached 20 Hypixel sent an in-place re-sync teleport 100-400 ms
  later (77 in 2.5 minutes; each confirm cut the bank, it refilled, and the next came). All 4 key shots of 20 ticks and all 3
  releases of a 20-tick AP3 charge node were set back; shots of 18, 16, 15 and 9 ticks landed. It had never shown before
  because until blinkone-1105 a Hypixel shot was split into parts of 12, and every shot from 12-01 to 12-05 was in the sim.
  `BlinkCharge.limit` caps every bank at `HYPIXEL_MAX_TICKS` (19 since blink20b-1206, was 18) on hypixel.net only; GrimAC accepts 20, so the testkit and
  the sim still bank 20 and no Grim case can show the pullback itself. Why 19 (blink20b-1206): "20 packets" in other mods is the move burst, and a 19 bank plus the firing tick is 20 moves. What
  Hypixel pulls back is a bank SITTING a full second behind: his 12-01 Hold 20 (released the tick the 20th was held) landed in
  about half its tries, while a 20 bank, held at 20 until fired, drew an in-place re-sync 61-131 ms after it filled every time.
  A 19 bank sits 950 ms behind; not yet measured in play. Extra shot ticks past the bank are a GrimAC Timer flag (its balance may
  never pass real time; the 120 ms drift only lowers the floor). A new bank size goes through
  `limit`, and anything that waits for a bank (AP3's charge node) compares with the limited number or it never finishes.
  Testkit 1205-blink-hypcap-same-* and 1205-ap3-blink-hypcap-20/-max (Hypixel forced by `hypixelForTest`).
- A test that compares a sent yaw with the asked one allows `PlaceRotationGuard`'s nudge (up to nine 0.01 steps): whether it
  fires depends on the clicks of the cases run before, so 63-ap3-use-swap passed alone and failed after 63-ap3-use-walk.
- A crouched right click on a chest, lever or essence skull is taken by the block on Hypixel (logger sessions 12-23,
  AOTV and Dungeonbreaker; he tested it). Secret Aura clicks through our own automation's sneak; vanilla would not.

- A Hyperion (Wither Impact) right click teleports crouched as on his feet (his recordings 12-02, three 10-block casts with sneak held), so Auto Clear leaves the kept sneak down for a cast whose dash lands the same from eye 1.62, 1.54 and 1.27 (`AutoClearFeature.standsFor`, sneakchurn-1225).
## Mana between two action bar figures (mana-count-1223, his 12-23 F7 runs)

- The server gives mana back in one pulse every 20 ticks, a share of the maximum the HELD item gives (his: 2.2% of ~9,300 with
  the Aspect of the Void, ~40% more with the Hyperion in hand). The hand counts at ONE moment, about 630 ms before the action bar
  line that shows the pulse at a 40 ms ping (logger sessions 12-26 and 12-27, pure pulses: a hold told 560 ms ahead counted 1 in
  6, 600 ms 2 in 5, 680 ms or more 4 in 4; the earlier 550 ms figure was too late). The bar is only cut to the warp item's
  maximum on the way back (0 of 60 full figures were above it), never scaled, so above ~97.8% nothing is gained. The last line
  that rose by a pulse is the clock, good for the whole run.
- While something warps or plays a puzzle for him, `ManaHand.idle` tells ONLY the server the sword's slot for that moment,
  whatever he holds (`HotbarSelect.tellServerOnly`); the client keeps its item, and that slot goes ahead of the next hand packet
  in the same tick. A new hand packet type goes into `HotbarSelect.needsHand`, or it is made with the sword. One
  `[ManaHand] this clear:` log line counts pulses with and without the sword, by reason.
- NOT ENOUGH MANA hides the figure for 40 ticks, two pulses. `PlayerStatsFeature` counts 2% of the maximum back for each
  full server second of it, so a held warp goes after one pulse instead of at the next figure.
- A figure does not hold a use sent under a round trip before it (55 ms at his 40 ms ping). Wiping the count at every figure let one
  more warp of a chain go than the mana covered: a refused use, a broken chain, and another 40 hidden ticks.
- A warp held for mana waits with the hotbar's highest-Intelligence sword in hand (`playerstats/ManaHand`), and the warp item goes
  back in the tick its use goes: slot, then use. Any new place that holds a warp for mana asks `ManaHand.waits`, not
  `manaTooLowForAotv` with the hand's item, or it judges the sword.
